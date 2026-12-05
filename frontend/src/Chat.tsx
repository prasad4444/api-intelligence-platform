import { useCallback, useEffect, useRef, useState, type ReactNode } from "react";
import {
  AlertTriangle, Brain, Check, CheckCircle2, Copy, Download,
  ExternalLink, ListChecks, Loader2, Maximize2, MessageSquare,
  MessageSquarePlus, Pencil, Paperclip, Search, Send, Sparkles, Square,
  Pin, PinOff,
  ThumbsDown, ThumbsUp, Trash2, X, XCircle,
} from "lucide-react";
import {
  post, request, del, streamSse, pretty, download,
  type ChatConversation, type ChatMessage, type ChatPreview, type ChatProvider,
  type ChatStreamEvent, type JiraSearchResult, type Row,
} from "./api";
import { Badge, Field, Panel, Skeleton, TypingDots } from "./components";
import { listOperations } from "./endpoint-model";
import { api as monitoringApi } from "./monitoring-api";

type ContextForm = {
  scope: string;
  operation: string;
  runIds: string[];
  jiraConnectionId: string;
  jql: string;
  issueKeys: string[];
  githubConnectionId: string;
  repo: string;
  path: string;
  captureId: string;
};

const emptyContext: ContextForm = {
  scope: "none", operation: "", runIds: [], jiraConnectionId: "", jql: "",
  issueKeys: [], githubConnectionId: "", repo: "", path: "", captureId: "",
};

/**
 * Provider status per UI master prompt §16. Derived ONLY from the data the
 * backend actually returns — never invented. Unknown states are shown
 * verbatim with a neutral tone so an unrecognised state is visible, not
 * silently re-labelled.
 *   Connected / Connecting / Authentication Required / Unavailable /
 *   Rate Limited / Error
 */
export function chatProviderStatus(
  state: string | undefined,
  loading = false,
): { label: string; tone: string } {
  if (loading) return { label: "Connecting", tone: "blue" };
  switch ((state || "").toUpperCase()) {
    case "CONNECTED": return { label: "Connected", tone: "green" };
    case "ERROR": return { label: "Error", tone: "red" };
    case "AUTH_REQUIRED":
    case "UNAUTHENTICATED":
    case "AUTHENTICATION_REQUIRED": return { label: "Authentication Required", tone: "amber" };
    case "UNAVAILABLE": return { label: "Unavailable", tone: "amber" };
    case "RATE_LIMITED": return { label: "Rate Limited", tone: "amber" };
    case "CONNECTING": return { label: "Connecting", tone: "blue" };
    default: return { label: state || "Unknown", tone: "neutral" };
  }
}

function metaOf(message: ChatMessage): Row {
  if (!message.meta) return {};
  if (typeof message.meta === "string") {
    try { return JSON.parse(message.meta); } catch { return {}; }
  }
  return message.meta as Row;
}

/** Tone for a task-provider task status — never a grey mystery badge. */
function taskTone(status: unknown): string {
  const value = String(status || "").toLowerCase();
  if (["complete", "completed", "done", "success", "succeeded"].includes(value)) return "green";
  if (["failed", "failure", "error", "cancelled", "canceled"].includes(value)) return "red";
  if (["running", "in_progress", "in-progress", "pending", "started"].includes(value)) return "blue";
  return "amber";
}

function taskToneIcon(status: unknown) {
  const tone = taskTone(status);
  if (tone === "green") return <CheckCircle2 size={15} />;
  if (tone === "red") return <XCircle size={15} />;
  return <ListChecks size={15} />;
}

async function copyText(text: string): Promise<boolean> {
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch {
    try {
      const area = document.createElement("textarea");
      area.value = text;
      document.body.appendChild(area);
      area.select();
      document.execCommand("copy");
      document.body.removeChild(area);
      return true;
    } catch { return false; }
  }
}

const FEEDBACK_KEY = "ai-chat-feedback";

function loadFeedback(): Record<string, string> {
  try { return JSON.parse(localStorage.getItem(FEEDBACK_KEY) || "{}") as Record<string, string>; }
  catch { return {}; }
}

/* ---------------------------------------------------------------
   Safe Markdown for assistant replies (§16): headings, bold/italic,
   inline code, links, lists, blockquotes, tables, fenced code with
   copy, and Mermaid diagrams. No new dependency and no raw HTML:
   user/provider text is rendered as React text nodes, so markup in
   a reply can never execute. (Syntax highlighting is intentionally
   NOT faked — code blocks use JetBrains Mono + language label + copy;
   a real highlighter needs a new dependency + CSP check, noted in the
   PR body as an evaluation item.)
   --------------------------------------------------------------- */

const INLINE_PATTERN = /(\*\*[^*\n]+\*\*|\*[^*\n]+\*|`[^`\n]+`|\[[^\]\n]+\]\((?:https?:\/\/|\/)[^)\s]+\))/g;

function renderInline(text: string, keyPrefix: string): ReactNode[] {
  return text.split(INLINE_PATTERN).map((part, i) => {
    const key = keyPrefix + "-" + i;
    if (part.startsWith("**") && part.endsWith("**")) return <strong key={key}>{part.slice(2, -2)}</strong>;
    if (part.startsWith("*") && part.endsWith("*") && part.length > 2) return <em key={key}>{part.slice(1, -1)}</em>;
    if (part.startsWith("`") && part.endsWith("`")) return <code key={key}>{part.slice(1, -1)}</code>;
    const link = /^\[([^\]\n]+)\]\(((?:https?:\/\/|\/)[^)\s]+)\)$/.exec(part);
    if (link) return <a key={key} href={link[2]} target="_blank" rel="noreferrer">{link[1]}</a>;
    return <span key={key}>{part}</span>;
  });
}

function splitTableRow(line: string): string[] {
  return line.replace(/^\||\|$/g, "").split("|").map(cell => cell.trim());
}

function CodeBlock({ lang, code }: { lang: string; code: string }) {
  const [copied, setCopied] = useState(false);
  return (
    <div className="chat-code">
      <div className="chat-code-head">
        <span>{lang || "code"}</span>
        <button
          type="button"
          aria-label="Copy code"
          onClick={() => void copyText(code).then(ok => {
            if (ok) { setCopied(true); window.setTimeout(() => setCopied(false), 1500); }
          })}
        >
          {copied ? <><Check size={13} /> Copied</> : <><Copy size={13} /> Copy</>}
        </button>
      </div>
      <pre><code>{code}</code></pre>
    </div>
  );
}

let mermaidSeq = 0;

function MermaidBlock({ source }: { source: string }) {
  const [svg, setSvg] = useState("");
  const [failed, setFailed] = useState(false);
  const idRef = useRef("ai-chat-mermaid-" + ++mermaidSeq);
  useEffect(() => {
    if (!/^(flowchart|graph|sequenceDiagram|classDiagram)\b/.test(source)
      || /%%\{|<|javascript:/i.test(source)) { setFailed(true); return; }
    let alive = true;
    setFailed(false);
    setSvg("");
    const timer = window.setTimeout(async () => {
      try {
        const { default: mermaid } = await import("mermaid");
        mermaid.initialize({ startOnLoad: false, securityLevel: "strict", theme: "neutral" });
        const { svg: rendered } = await mermaid.render(idRef.current + "-" + Date.now(), source);
        if (alive) setSvg(rendered);
      } catch { if (alive) setFailed(true); }
    }, 60);
    return () => { alive = false; window.clearTimeout(timer); };
  }, [source]);
  if (failed) return <pre className="code output">{source}</pre>;
  if (!svg) return <div className="chat-mermaid-loading"><TypingDots /></div>;
  return <div className="diagram" aria-label="Diagram preview" dangerouslySetInnerHTML={{ __html: svg }} />;
}

/** Render assistant Markdown. Plain text (no Markdown markers) renders unchanged. */
export function ChatMarkdown({ text }: { text: string }) {
  const lines = text.split("\n");
  const blocks: ReactNode[] = [];
  let i = 0;
  while (i < lines.length) {
    const line = lines[i];
    if (!line.trim()) { i++; continue; }
    const fence = /^```(\S*)\s*$/.exec(line);
    if (fence) {
      const lang = fence[1];
      const codeLines: string[] = [];
      i++;
      while (i < lines.length && !lines[i].startsWith("```")) { codeLines.push(lines[i]); i++; }
      if (i < lines.length) i++; // consume closing fence
      const code = codeLines.join("\n");
      blocks.push(lang === "mermaid"
        ? <MermaidBlock key={blocks.length} source={code} />
        : <CodeBlock key={blocks.length} lang={lang} code={code} />);
      continue;
    }
    const heading = /^(#{1,4})\s+(.*)$/.exec(line);
    if (heading) {
      const Tag = heading[1].length <= 2 ? "h4" : "h5";
      blocks.push(<Tag key={blocks.length}>{renderInline(heading[2], "h" + blocks.length)}</Tag>);
      i++;
      continue;
    }
    if (/^---\s*$/.test(line)) { blocks.push(<hr key={blocks.length} />); i++; continue; }
    // Pipe table: header row + separator row + body rows.
    if (line.trim().startsWith("|") && i + 1 < lines.length
      && /^\|?[\s:|-]+\|?$/.test(lines[i + 1]) && lines[i + 1].includes("-")) {
      const head = splitTableRow(line);
      i += 2;
      const rows: string[][] = [];
      while (i < lines.length && lines[i].trim().startsWith("|")) { rows.push(splitTableRow(lines[i])); i++; }
      blocks.push(
        <div key={blocks.length} className="chat-md-table-wrap">
          <table className="chat-md-table">
            <thead><tr>{head.map((cell, c) => <th key={c}>{renderInline(cell, "th" + c)}</th>)}</tr></thead>
            <tbody>{rows.map((row, r) => (
              <tr key={r}>{row.map((cell, c) => <td key={c}>{renderInline(cell, "td" + r + "-" + c)}</td>)}</tr>
            ))}</tbody>
          </table>
        </div>,
      );
      continue;
    }
    if (/^[-*]\s+/.test(line)) {
      const items: string[] = [];
      while (i < lines.length && /^[-*]\s+/.test(lines[i])) { items.push(lines[i].replace(/^[-*]\s+/, "")); i++; }
      blocks.push(<ul key={blocks.length}>{items.map((item, k) => (
        <li key={k}>{renderInline(item, "li" + blocks.length + "-" + k)}</li>
      ))}</ul>);
      continue;
    }
    if (/^\d+\.\s+/.test(line)) {
      const items: string[] = [];
      while (i < lines.length && /^\d+\.\s+/.test(lines[i])) { items.push(lines[i].replace(/^\d+\.\s+/, "")); i++; }
      blocks.push(<ol key={blocks.length}>{items.map((item, k) => (
        <li key={k}>{renderInline(item, "oli" + blocks.length + "-" + k)}</li>
      ))}</ol>);
      continue;
    }
    if (/^>\s?/.test(line)) {
      const quote: string[] = [];
      while (i < lines.length && /^>\s?/.test(lines[i])) { quote.push(lines[i].replace(/^>\s?/, "")); i++; }
      blocks.push(<blockquote key={blocks.length}>{renderInline(quote.join(" "), "q" + blocks.length)}</blockquote>);
      continue;
    }
    const para: string[] = [];
    while (i < lines.length && lines[i].trim()
      && !lines[i].startsWith("```") && !/^(#{1,4})\s/.test(lines[i])
      && !/^---\s*$/.test(lines[i]) && !/^[-*]\s+/.test(lines[i])
      && !/^\d+\.\s+/.test(lines[i]) && !/^>\s?/.test(lines[i])) {
      para.push(lines[i]);
      i++;
    }
    blocks.push(
      <p key={blocks.length}>
        {para.map((paraLine, k) => (
          <span key={k}>{k > 0 && <br />}{renderInline(paraLine, "p" + blocks.length + "-" + k)}</span>
        ))}
      </p>,
    );
  }
  return <div className="chat-markdown">{blocks}</div>;
}

export type ChatVariant = "full" | "compact";

/**
 * AI Copilot chat. Works standalone (AI Copilot page, `variant="full"`) AND
 * docked (the foundation's AI assistant dock/launcher embeds it with
 * `variant="compact"` + `onClose`/`onExpand`). The exported API is stable:
 * existing callers render `<ChatPanel spec={spec} />` unchanged.
 */
export function ChatPanel({ spec, variant = "full", onClose, onExpand }: {
  spec?: Row;
  variant?: ChatVariant;
  onClose?: () => void;
  onExpand?: () => void;
}) {
  const compact = variant === "compact";
  const [providers, setProviders] = useState<ChatProvider[]>([]);
  const [conversations, setConversations] = useState<ChatConversation[]>([]);
  const [activeId, setActiveId] = useState("");
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [connectionId, setConnectionId] = useState("");
  const [model, setModel] = useState("");
  const [prompt, setPrompt] = useState("");
  const [context, setContext] = useState<ContextForm>(emptyContext);
  const [attachOpen, setAttachOpen] = useState(false);
  const [preview, setPreview] = useState<ChatPreview>();
  const [pendingBody, setPendingBody] = useState<Row>();
  const [transfer, setTransfer] = useState<{ preview: ChatPreview; body: Row }>();
  const [streaming, setStreaming] = useState<{ text: string; task?: Row; messageId?: string; provider?: string; account?: string }>();
  const [streamError, setStreamError] = useState<{ code: string; message: string; action: string; upstreamStatus?: number }>();
  const [renaming, setRenaming] = useState("");
  const [renameText, setRenameText] = useState("");
  const [conversationSearch, setConversationSearch] = useState("");
  const [pinnedIds, setPinnedIds] = useState<string[]>(() => {
    try { return JSON.parse(localStorage.getItem("chat-pinned-conversations") || "[]"); } catch { return []; }
  });
  const [error, setError] = useState("");
  const [busy, setBusy] = useState("");
  const [connections, setConnections] = useState<Row[]>([]);
  const [captures, setCaptures] = useState<Row[]>([]);
  const [related, setRelated] = useState<Row[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadingMessages, setLoadingMessages] = useState(false);
  const [query, setQuery] = useState("");
  const [copiedId, setCopiedId] = useState("");
  const [feedback, setFeedback] = useState<Record<string, string>>(loadFeedback);
  const abort = useRef<AbortController | undefined>(undefined);
  const threadRef = useRef<HTMLDivElement>(null);
  const composerRef = useRef<HTMLTextAreaElement>(null);

  const conversation = conversations.find(item => item.id === activeId);
  const selected = providers.find(item => item.connectionId === connectionId);
  const boundConnectionId = String(conversation?.connection_id || "");
  const switching = !!activeId && !!boundConnectionId && !!connectionId && boundConnectionId !== connectionId;
  // Model selection exists only where the provider advertises models (§16:
  // "Model selection where available"). No provider exposes models today,
  // so no selector is rendered — a model dropdown with no backing data
  // would be a dead control. When a provider returns `models: string[]`
  // the selector appears and the choice is sent with preview/send.
  const models = Array.isArray((selected as unknown as Row)?.models)
    ? ((selected as unknown as Row).models as unknown[]).map(String) : [];
  const providerStatus = chatProviderStatus(selected?.state, loading);

  const reloadConversations = useCallback(async () => {
    setConversations(await request("/chat/conversations"));
  }, []);

  useEffect(() => {
    let alive = true;
    Promise.allSettled([
      request("/chat/providers").then((rows: ChatProvider[]) => {
        if (!alive) return;
        setProviders(rows);
        if (!connectionId && rows.length) setConnectionId(rows[0].connectionId);
      }).catch(failure => { if (alive) setError(String(failure)); }),
      reloadConversations().catch(failure => { if (alive) setError(String(failure)); }),
    ]).then(() => { if (alive) setLoading(false); });
    request("/connections").then(setConnections).catch(() => setConnections([]));
    request("/discovery/requests").then(setCaptures).catch(() => setCaptures([]));
    return () => { alive = false; };
  }, []);

  useEffect(() => { setModel(""); }, [connectionId]);

  useEffect(() => {
    if (!activeId) { setMessages([]); setLoadingMessages(false); return; }
    let alive = true;
    setLoadingMessages(true);
    request("/chat/conversations/" + activeId + "/messages")
      .then(rows => { if (alive) setMessages(rows); })
      .catch(() => {})
      .finally(() => { if (alive) setLoadingMessages(false); });
    const bound = conversations.find(item => item.id === activeId)?.connection_id;
    if (bound) setConnectionId(String(bound));
    return () => { alive = false; };
  }, [activeId]);

  // Keep the thread pinned to the newest message while streaming or when a
  // reply lands — but never yank the view while the user is reading history.
  useEffect(() => {
    const thread = threadRef.current;
    if (!thread) return;
    const distanceFromBottom = thread.scrollHeight - thread.scrollTop - thread.clientHeight;
    if (distanceFromBottom < 240) {
      // jsdom has no Element.scrollTo; the fallback keeps unit tests green.
      if (typeof thread.scrollTo === "function") thread.scrollTo({ top: thread.scrollHeight, behavior: "smooth" });
      else thread.scrollTop = thread.scrollHeight;
    }
  }, [messages, streaming?.text]);

  // Esc closes the transfer dialog and cancels an open send preview.
  useEffect(() => {
    if (!transfer && !preview) return;
    const onKey = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        if (transfer) setTransfer(undefined);
        else { setPreview(undefined); setPendingBody(undefined); }
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [transfer, preview]);

  function contextBody(): Row {
    const body: Row = { scope: context.scope };
    if (context.scope === "operation") body.operation = context.operation;
    if (context.scope === "tests") body.runIds = context.runIds;
    if (context.scope === "jira") {
      body.jiraConnectionId = context.jiraConnectionId;
      body.issueKeys = context.issueKeys;
    }
    if (context.scope === "github") {
      body.githubConnectionId = context.githubConnectionId;
      body.repo = context.repo;
      body.path = context.path;
    }
    if (context.scope === "replay") body.captureId = context.captureId;
    return body;
  }

  function vote(messageId: string, value: string) {
    // No feedback endpoint exists on the backend, so votes are kept on this
    // device only and labelled as such — never presented as sent anywhere.
    setFeedback(old => {
      const next = { ...old, [messageId]: old[messageId] === value ? "" : value };
      try { localStorage.setItem(FEEDBACK_KEY, JSON.stringify(next)); } catch {}
      return next;
    });
  }

  function exportConversation() {
    if (!messages.length) return;
    const title = conversation?.title || "AI chat";
    const lines = [
      "# " + title,
      "",
      "Provider: " + (selected?.name || "") + (selected?.account ? " · " + selected.account : ""),
      "Exported: " + new Date().toISOString(),
      "",
      ...messages.flatMap(message => [
        "## " + message.role,
        "",
        message.content,
        "",
      ]),
    ];
    download("chat-" + (activeId || "export") + ".md", lines.join("\n"), "text/markdown");
  }

  /** Suggested follow-ups (§15/§16) — shortcuts that fill the composer; they
   *  never auto-send and are not presented as AI-generated. */
  const followUps = spec
    ? ["Explain this API", "Identify breaking changes", "Generate tests for this API"]
    : context.scope === "jira"
      ? ["Explain this story", "Generate an implementation plan"]
      : ["Summarize this conversation"];

  async function startConversation(): Promise<string> {
    setError("");
    try {
      const created = await post("/chat/conversations", { connectionId, title: "New chat" });
      await reloadConversations();
      setActiveId(created.id);
      setPreview(undefined); setStreamError(undefined);
      return created.id;
    } catch (failure) { setError(String(failure)); return ""; }
  }

  async function doPreview(transferHistory?: boolean) {
    setBusy("preview"); setError(""); setStreamError(undefined);
    monitoringApi.knowledgeSearch(prompt, "INCIDENT_RESOLUTION,INVESTIGATION")
      .then(setRelated).catch(() => {});
    try {
      const target = activeId || await startConversation();
      if (!target) return;
      const body = {
        prompt, connectionId, ...contextBody(),
        ...(models.length && model ? { model } : {}),
        ...(transferHistory ? { transferHistory: true } : {}),
      };
      const result: ChatPreview = await post("/chat/conversations/" + target + "/preview", body);
      if (result.historyTransfer?.length && !transferHistory) {
        setTransfer({ preview: result, body });
        return;
      }
      setPreview(result);
      setPendingBody(body);
    } catch (failure) { setError(String(failure)); }
    finally { setBusy(""); }
  }

  function handleEvent(event: ChatStreamEvent) {
    if (event.type === "meta") {
      setStreaming(current => ({
        text: current?.text || "", task: current?.task, messageId: event.data.messageId,
        provider: event.data.provider, account: event.data.account,
      }));
    } else if (event.type === "delta") {
      setStreaming(current => ({ text: (current?.text || "") + event.data.text, task: current?.task, messageId: current?.messageId, provider: current?.provider, account: current?.account }));
    } else if (event.type === "task") {
      setStreaming(current => ({ text: current?.text || "", task: event.data, messageId: current?.messageId, provider: current?.provider, account: current?.account }));
    } else if (event.type === "error") {
      setStreamError(event.data);
    }
  }

  async function doSend(previewData: ChatPreview, body: Row) {
    setBusy("send"); setError(""); setStreamError(undefined);
    setStreaming({ text: "" });
    const controller = new AbortController();
    abort.current = controller;
    try {
      await streamSse("/chat/conversations/" + activeId + "/send",
        { ...body, confirmationId: previewData.confirmationId },
        controller.signal, handleEvent);
      const reloaded = await request("/chat/conversations/" + activeId + "/messages");
      setMessages(reloaded);
      reloadConversations();
    } catch (failure) {
      if (!controller.signal.aborted) setStreamError({ code: "REQUEST_FAILED", message: String(failure), action: "RETRY" });
      try { setMessages(await request("/chat/conversations/" + activeId + "/messages")); } catch {}
    } finally {
      setStreaming(undefined);
      setPreview(undefined);
      setPendingBody(undefined);
      setBusy("");
      abort.current = undefined;
    }
  }

  async function stop() {
    abort.current?.abort();
    try { await post("/chat/conversations/" + activeId + "/cancel"); } catch {}
    try { setMessages(await request("/chat/conversations/" + activeId + "/messages")); } catch {}
    setStreaming(undefined);
  }

  async function rename(id: string) {
    if (!renameText.trim()) { setRenaming(""); return; }
    try {
      await request("/chat/conversations/" + id, { method: "PATCH", body: JSON.stringify({ title: renameText }) });
      await reloadConversations();
    } catch (failure) { setError(String(failure)); }
    setRenaming("");
  }

  async function remove(id: string) {
    if (!window.confirm("Delete this conversation and its messages?")) return;
    try {
      await del("/chat/conversations/" + id);
      if (activeId === id) setActiveId("");
      await reloadConversations();
    } catch (failure) { setError(String(failure)); }
  }

  const visibleConversations = conversations
    .filter(item => (item.title || "New chat").toLowerCase().includes(conversationSearch.trim().toLowerCase()))
    .sort((left, right) => Number(pinnedIds.includes(right.id)) - Number(pinnedIds.includes(left.id)));
  function togglePin(id: string) {
    setPinnedIds(current => {
      const next = current.includes(id) ? current.filter(item => item !== id) : [id, ...current];
      localStorage.setItem("chat-pinned-conversations", JSON.stringify(next));
      return next;
    });
  }
  async function copyMessage(content: string) {
    try { await navigator.clipboard.writeText(content); } catch { setError("Copy is unavailable in this browser context."); }
  }
  function exportConversation() {
    if (!conversation) return;
    const transcript = messages.map(message => "[" + message.role + "] " + message.content).join("\n\n");
    const blob = new Blob([transcript], { type: "text/markdown" });
    const url = URL.createObjectURL(blob);
    const anchor = document.createElement("a");
    anchor.href = url;
    anchor.download = (conversation.title || "developer-platform-chat") + ".md";
    anchor.click();
    URL.revokeObjectURL(url);
  }
  const jiraConnections = connections.filter(item => item.provider === "jira");
  const githubConnections = connections.filter(item => item.provider === "github");
  const grouped = providers.reduce<Record<string, ChatProvider[]>>((all, item) => {
    (all[item.provider] ||= []).push(item);
    return all;
  }, {});
  const filteredConversations = conversations.filter(item =>
    !query.trim() || (item.title || "New chat").toLowerCase().includes(query.trim().toLowerCase()));
  // Stream-error status in §16 terms, from the data the backend returned.
  const streamStatus = streamError?.upstreamStatus === 429 || streamError?.code === "RATE_LIMITED"
    ? chatProviderStatus("RATE_LIMITED")
    : streamError?.upstreamStatus === 401 || streamError?.upstreamStatus === 403
      ? chatProviderStatus("AUTH_REQUIRED")
      : null;

  const sidebar = (
    <aside className="chat-sidebar" aria-label="Conversations">
      <button className="primary" onClick={() => void startConversation()} disabled={!connectionId || loading}>
        <MessageSquarePlus size={15} /> New chat
      </button>
      <div className="chat-search" role="search">
        <Search size={14} aria-hidden="true" />
        <input value={query} aria-label="Search conversations" placeholder="Search conversations"
          onChange={e => setQuery(e.target.value)} />
        {query && <button aria-label="Clear search" onClick={() => setQuery("")}><X size={13} /></button>}
      </div>
      <div className="chat-conversation-list">
        {loading ? <>
          <Skeleton style={{ height: 34 }} /><Skeleton style={{ height: 34 }} /><Skeleton style={{ height: 34 }} />
        </> : filteredConversations.map(item => (
          <div key={item.id} className={"chat-conversation" + (item.id === activeId ? " active" : "")}>
            {renaming === item.id ? (
              <input autoFocus value={renameText} aria-label="Rename conversation"
                onChange={e => setRenameText(e.target.value)}
                onKeyDown={e => { if (e.key === "Enter") void rename(item.id); if (e.key === "Escape") setRenaming(""); }}
                onBlur={() => void rename(item.id)} />
            ) : (
              <button type="button" className="linkish" title={item.title || "New chat"}
                onClick={() => { setActiveId(item.id); setPreview(undefined); setStreamError(undefined); }}>
                {item.title || "New chat"}
              </button>
            )}
            <button aria-label="Pin" title="Pin conversation" onClick={() => void togglePin(item)}>{item.pinned ? <PinOff size={13} /> : <Pin size={13} />}</button>
          <button aria-label="Rename" title="Rename conversation" onClick={() => { setRenaming(item.id); setRenameText(item.title || ""); }}><Pencil size={13} /></button>
            <button aria-label="Delete" title="Delete conversation" onClick={() => void remove(item.id)}><Trash2 size={13} /></button>
          </div>
        ))}
        {!loading && !conversations.length && (
          <div className="empty">
            <MessageSquare size={24} />
            <p>No conversations yet.</p>
            <small className="muted">Start a new chat — your first message goes to the selected provider.</small>
          </div>
        )}
        {!loading && !!conversations.length && !filteredConversations.length && (
          <div className="empty">
            <Search size={24} />
            <p>No conversations match “{query}”.</p>
            <button onClick={() => setQuery("")}>Clear search</button>
          </div>
        )}
      </div>
      {!loading && !!conversations.length && (
        <small className="muted">{filteredConversations.length} of {conversations.length} conversation{conversations.length === 1 ? "" : "s"}</small>
      )}
    </aside>
  );

  return (
    <div className={"chat-layout" + (compact ? " chat-compact" : "")}>
      {!compact && sidebar}
      <div className="chat-main">
        {compact && (
          <div className="chat-dock-head">
            <span className="chat-dock-title"><Sparkles size={16} /> AI Assistant</span>
            {selected && <Badge tone={providerStatus.tone}>{providerStatus.label}</Badge>}
            <span className="chat-dock-actions">
              <button aria-label="New chat" title="New chat" onClick={() => void startConversation()} disabled={!connectionId || loading}><MessageSquarePlus size={15} /></button>
              {onExpand && <button aria-label="Expand to full screen" title="Expand to full screen" onClick={onExpand}><Maximize2 size={15} /></button>}
              {onClose && <button aria-label="Close assistant" title="Close assistant" onClick={onClose}><X size={15} /></button>}
            </span>
          </div>
        )}
        <div className="chat-provider-bar">
          <Field label="Provider">
            <select value={connectionId} onChange={e => setConnectionId(e.target.value)} aria-label="Chat provider">
              {Object.entries(grouped).map(([provider, items]) => (
                <optgroup key={provider} label={provider}>
                  {items.map(item => (
                    <option key={item.connectionId} value={item.connectionId}>
                      {item.name}{item.account ? " · " + item.account : ""} · {item.host}
                    </option>
                  ))}
                </optgroup>
              ))}
            </select>
          </Field>
          {conversation && <button type="button" aria-label="Export conversation" title="Export conversation" onClick={exportConversation}><Download size={15} /></button>}
          {models.length > 0 && (
            <Field label="Model">
              <select value={model} onChange={e => setModel(e.target.value)} aria-label="Model">
                <option value="">Provider default</option>
                {models.map(name => <option key={name} value={name}>{name}</option>)}
              </select>
            </Field>
          )}
          {loading && <Skeleton style={{ width: 120, height: 22 }} />}
          {!loading && !providers.length && (
            <span className="info-box"><AlertTriangle size={15} /> No chat provider is connected yet. Connect one in Connection Studio first.</span>
          )}
          {selected && <>
            <Badge tone={providerStatus.tone}>{providerStatus.label}</Badge>
            <span className="capability-chips">
              <Badge>{selected.capabilities.mode === "task" ? "Task" : "Chat"}</Badge>
              {selected.capabilities.streaming && <Badge tone="blue">Streaming</Badge>}
              {selected.capabilities.browserBacked && <Badge tone="purple">Browser-backed</Badge>}
            </span>
          </>}
          {switching && <Badge tone="amber">Switching provider — history transfer needs confirmation</Badge>}
        </div>

        <div className="chat-thread" aria-live="polite" ref={threadRef} aria-label="Conversation">
          {!messages.length && !streaming && (
            <div className="empty chat-empty-state">
              <MessageSquarePlus size={22} />
              <p>Start a focused engineering conversation. Attach an API, test run, Jira issue, GitHub file or captured request before sending.</p>
            </div>
          )}
          {messages.map(message => {
            const meta = metaOf(message);
            const isBrain = meta.source === "brain" || !!meta.brain;
            return (
              <div key={message.id} className={"chat-message " + message.role}>
                <div className="chat-bubble">
                  {message.role === "assistant" && <button type="button" className="chat-copy" aria-label="Copy response" title="Copy response" onClick={() => void copyMessage(message.content)}><Copy size={13} /></button>}
                  {message.role === "assistant" ? <ChatMarkdown text={message.content} /> : message.content}
                  {meta.task && <div className="chat-task-card">
                    {taskToneIcon(meta.task.status)}
                    <span>Task <Badge tone={taskTone(meta.task.status)}>{String(meta.task.status)}</Badge></span>
                    {meta.task.url && <a href={meta.task.url} target="_blank" rel="noreferrer">Open session <ExternalLink size={12} /></a>}
                  </div>}
                </div>
                {message.role === "assistant" && <>
                  <small className="muted">
                    {isBrain && <><Badge tone="purple"><Brain size={12} /> Brain</Badge> </>}
                    {meta.provider || message.provider}{meta.account || message.account ? " · " + (meta.account || message.account) : ""}
                    {message.status && message.status !== "complete" ? <> · <Badge tone={message.status === "error" ? "red" : "amber"}>{message.status}</Badge></> : ""}
                  </small>
                  {isBrain && <small className="muted">Retrieved from the Engineering Brain — not generated by AI.</small>}
                  <div className="toolbar chat-message-actions">
                    <button aria-label="Copy response" title="Copy response"
                      onClick={() => void copyText(message.content).then(ok => {
                        if (ok) { setCopiedId(message.id); window.setTimeout(() => setCopiedId(""), 1500); }
                      })}>
                      {copiedId === message.id ? <><Check size={13} /> Copied</> : <><Copy size={13} /> Copy</>}
                    </button>
                    <button aria-label="Mark response helpful" title="Feedback is stored on this device only — not sent to the provider"
                      aria-pressed={feedback[message.id] === "up"}
                      onClick={() => vote(message.id, "up")}><ThumbsUp size={13} /></button>
                    <button aria-label="Mark response not helpful" title="Feedback is stored on this device only — not sent to the provider"
                      aria-pressed={feedback[message.id] === "down"}
                      onClick={() => vote(message.id, "down")}><ThumbsDown size={13} /></button>
                    {message.status === "error" && (
                      <button onClick={() => void doPreview()}>Retry</button>
                    )}
                  </div>
                </>}
              </div>
            );
          })}
          {streaming && (
            <div className="chat-message assistant">
              <div className="chat-bubble">
                {streaming.text ? <ChatMarkdown text={streaming.text} /> : <TypingDots />}
                {streaming.task && <div className="chat-task-card">
                  {taskToneIcon(streaming.task.status)}
                  <span>Task <Badge tone={taskTone(streaming.task.status)}>{String(streaming.task.status)}</Badge></span>
                  {streaming.task.url && <a href={streaming.task.url} target="_blank" rel="noreferrer">Open session <ExternalLink size={12} /></a>}
                </div>}
              </div>
              <small className="muted">{streaming.provider || selected?.provider} · {streaming.account || selected?.account} · streaming</small>
            </div>
          )}
          {!loadingMessages && !streaming && !messages.length && !activeId && (
            <div className="empty">
              <MessageSquare size={24} />
              <p>No conversation selected.</p>
              <small className="muted">Pick a conversation on the left, or start a new one to ask the provider anything.</small>
              <button className="primary" onClick={() => void startConversation()} disabled={!connectionId}>
                <MessageSquarePlus size={15} /> New chat
              </button>
            </div>
          )}
          {!loadingMessages && !streaming && !messages.length && !!activeId && (
            <div className="empty">
              <MessageSquare size={24} />
              <p>No messages yet.</p>
              <small className="muted">Ask anything below — attach contract, Jira, GitHub or a captured request for context.</small>
            </div>
          )}
        </div>

        {!streaming && !preview && messages.length > 0 && (
          <div className="chat-followups" aria-label="Suggested follow-ups">
            <small className="muted">Suggested follow-ups</small>
            {followUps.map(item => (
              <button key={item} type="button" onClick={() => { setPrompt(item); composerRef.current?.focus(); }}>
                {item}
              </button>
            ))}
          </div>
        )}

        {streamError && <div className="chat-error" role="alert">
          <AlertTriangle size={16} />
          <div>
            <strong>{streamError.code}</strong>{" "}
            <span>{streamError.message}</span>
            {streamStatus && <> <Badge tone={streamStatus.tone}>{streamStatus.label}</Badge></>}
          </div>
          {streamError.action === "RECONNECT" && <a href="#connection-studio">Reconnect in Connection Studio</a>}
          {streamError.action === "FIX_CONFIG" && <span className="muted">Review the connector configuration.</span>}
          {streamError.action === "RETRY" && <button onClick={() => void doPreview()}>Retry</button>}
          <button aria-label="Dismiss error" onClick={() => setStreamError(undefined)}><X size={14} /></button>
        </div>}
        {error && <p role="alert" className="error">{error}</p>}

        {preview && !transfer && (
          <div className="ai-review-detail chat-confirm" role="dialog" aria-label="Confirm send">
            <span className="section-label">Review before sending</span>
            <strong>Send to {preview.destination}</strong>
            <small className="muted">{preview.provider}{preview.account ? " · " + preview.account : ""}{model ? " · model " + model : ""}</small>
            <small className="muted">Context that will be sent: {context.scope === "none" ? "none — prompt only" : context.scope}</small>
            <Field label="Prompt"><pre className="code output">{preview.prompt}</pre></Field>
            {preview.context != null && <Field label="Context"><pre className="code output">{pretty(preview.context)}</pre></Field>}
            <div className="toolbar">
              <button onClick={() => { setPreview(undefined); setPendingBody(undefined); }}>Cancel preview</button>
              <button className="primary" disabled={busy === "send"} onClick={() => void doSend(preview, pendingBody || {})}>
                {busy === "send" ? <><Loader2 size={15} className="spin" /> Sending…</> : <><Send size={15} /> Confirm and send</>}
              </button>
            </div>
          </div>
        )}

        <div className="chat-composer">
          <div className="toolbar">
            <button aria-label="Attach context" aria-expanded={attachOpen} onClick={() => setAttachOpen(open => !open)}><Paperclip size={15} /> Context</button>
            {context.scope !== "none" && <>
              <Badge tone="blue">{context.scope} attached</Badge>
              <button aria-label="Remove attached context" title="Remove attached context"
                onClick={() => setContext(emptyContext)}><X size={13} /></button>
            </>}
            <small className="muted chat-composer-hint">Ctrl+Enter to send</small>
          </div>
          {attachOpen && (
            <div className="ai-context-card">
              <Field label="Attach">
                <select value={context.scope} onChange={e => setContext({ ...emptyContext, scope: e.target.value })}>
                  <option value="none">Nothing</option>
                  <option value="contract" disabled={!spec}>Current OpenAPI revision</option>
                  <option value="operation" disabled={!spec}>Selected endpoint</option>
                  <option value="tests" disabled={!spec}>Selected test summaries</option>
                  <option value="jira">Jira issues</option>
                  <option value="github">GitHub file</option>
                  <option value="replay" disabled={!captures.length}>Captured API result</option>
                </select>
              </Field>
              {context.scope === "operation" && (
                <Field label="Endpoint"><select value={context.operation} onChange={e => setContext({ ...context, operation: e.target.value })}>
                  <option value="">Choose an endpoint</option>
                  {listOperations(spec?.document).map(item => <option key={item.key}>{item.key}</option>)}
                </select></Field>
              )}
              {context.scope === "tests" && (
                <Field label="Test run ids"><input value={context.runIds.join(",")} placeholder="comma separated run ids"
                  onChange={e => setContext({ ...context, runIds: e.target.value.split(",").map(v => v.trim()).filter(Boolean) })} /></Field>
              )}
              {context.scope === "jira" && <JiraPicker
                connections={jiraConnections}
                context={context}
                onChange={next => setContext(next)} />}
              {context.scope === "github" && <>
                <Field label="GitHub connection"><select value={context.githubConnectionId}
                  onChange={e => setContext({ ...context, githubConnectionId: e.target.value })}>
                  <option value="">Choose a connection</option>
                  {githubConnections.map(item => <option key={item.id} value={item.id}>{item.name}{item.verifiedIdentity ? " · " + item.verifiedIdentity : ""}</option>)}
                </select></Field>
                <Field label="Repository"><input value={context.repo} placeholder="owner/repo" onChange={e => setContext({ ...context, repo: e.target.value })} /></Field>
                <Field label="Path"><input value={context.path} placeholder="src/file.ts" onChange={e => setContext({ ...context, path: e.target.value })} /></Field>
              </>}
              {context.scope === "replay" && (
                <Field label="Captured request"><select value={context.captureId} onChange={e => setContext({ ...context, captureId: e.target.value })}>
                  <option value="">Choose a capture</option>
                  {captures.map(item => <option key={item.id} value={item.id}>{item.method} {item.url}</option>)}
                </select></Field>
              )}
            </div>
          )}
          <div className="chat-input-row">
            <textarea ref={composerRef} rows={3} maxLength={12000} value={prompt} aria-label="Message"
              placeholder={activeId ? "Message " + (selected?.name || "the provider") : "Start a conversation…"}
              onChange={e => setPrompt(e.target.value)}
              onKeyDown={e => { if (e.key === "Enter" && (e.ctrlKey || e.metaKey)) void doPreview(); }} />
            {streaming ? (
              <button aria-label="Stop" onClick={() => void stop()}><Square size={15} /> Stop</button>
            ) : (
              <button className="primary" disabled={!!busy || !prompt.trim() || !connectionId}
                onClick={() => void doPreview()}>
                {busy === "preview" ? <><Loader2 size={15} className="spin" /> Preparing…</> : <><Send size={15} /> Send</>}
              </button>
            )}
          </div>
          <small className="muted">{prompt.length.toLocaleString()} / 12,000 characters{!activeId ? " — sending starts a new conversation" : ""}</small>
        </div>
      </div>

      {!compact && related.length > 0 && (
        <aside className="related-incidents" aria-label="Related earlier incidents">
          <Panel title="Related earlier incidents" action={<Badge tone="purple"><Brain size={12} /> Brain</Badge>}>
            <p className="muted">Retrieved from the Engineering Brain — not generated by AI.</p>
            <ul className="action-list">
              {related.slice(0, 8).map((item, i) => {
                const it = item.item || item;
                return (
                  <li key={it.id || i}>
                    <Badge tone={it.kind === "INCIDENT_RESOLUTION" ? "green" : "purple"}>
                      {String(it.kind || "").replace(/_/g, " ")}
                    </Badge>
                    <b>{it.title}</b>
                    {it.stale || item.stale ? <Badge tone="amber">stale</Badge> : null}
                    {it.body && <small className="muted">{String(it.body).slice(0, 120)}</small>}
                  </li>
                );
              })}
            </ul>
          </Panel>
        </aside>
      )}

      {transfer && (
        <div className="modal-backdrop" onClick={() => setTransfer(undefined)}>
          <div className="modal" role="dialog" aria-label="Transfer history"
            onClick={e => e.stopPropagation()}>
            <header>
              <h2>Send conversation history to {transfer.preview.provider}?</h2>
              <button aria-label="Close" onClick={() => setTransfer(undefined)}><X size={16} /></button>
            </header>
            <p className="muted">This conversation belongs to a different provider. The messages below would be shared with {transfer.preview.provider}{transfer.preview.account ? " · " + transfer.preview.account : ""}.</p>
            <div className="chat-transfer-list">
              {(transfer.preview.historyTransfer || []).map((turn, index) => (
                <div key={index} className={"chat-message " + turn.role}>
                  <div className="chat-bubble"><small>{turn.role}</small> {turn.content}</div>
                </div>
              ))}
            </div>
            <footer>
              <button onClick={() => setTransfer(undefined)}><X size={14} /> Cancel</button>
              <button onClick={() => { setTransfer(undefined); void startConversation(); }}>Start new conversation</button>
              <button className="primary" onClick={() => {
                const confirmed = transfer;
                setTransfer(undefined);
                void (async () => {
                  setBusy("preview");
                  try {
                    const body = { ...confirmed.body, transferHistory: true };
                    const result = await post("/chat/conversations/" + activeId + "/preview", body);
                    await doSend(result, body);
                  } catch (failure) { setError(String(failure)); }
                  finally { setBusy(""); }
                })();
              }}>Send history to {transfer.preview.provider}</button>
            </footer>
          </div>
        </div>
      )}
    </div>
  );
}

function JiraPicker({ connections, context, onChange }: {
  connections: Row[];
  context: ContextForm;
  onChange: (next: ContextForm) => void;
}) {
  const [results, setResults] = useState<JiraSearchResult["issues"]>([]);
  const [nextPageToken, setNextPageToken] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [searched, setSearched] = useState(false);

  async function search(token?: string) {
    if (!context.jiraConnectionId || !context.jql.trim()) return;
    setBusy(true); setError("");
    try {
      const result: JiraSearchResult = await request(
        "/jira/" + context.jiraConnectionId + "/search?jql=" + encodeURIComponent(context.jql)
          + (token ? "&nextPageToken=" + encodeURIComponent(token) : ""));
      setResults(token ? [...results, ...(result.issues || [])] : result.issues || []);
      setNextPageToken(result.nextPageToken || "");
      setSearched(true);
    } catch (failure) { setError(String(failure)); }
    finally { setBusy(false); }
  }

  return <>
    <Field label="Jira connection">
      <select value={context.jiraConnectionId} onChange={e => onChange({ ...context, jiraConnectionId: e.target.value, issueKeys: [] })}>
        <option value="">Choose a connection</option>
        {connections.map(item => <option key={item.id} value={item.id}>{item.name}{item.verifiedIdentity ? " · " + item.verifiedIdentity : ""}</option>)}
      </select>
    </Field>
    <Field label="JQL">
      <input value={context.jql} placeholder="project = ABC" onChange={e => onChange({ ...context, jql: e.target.value })} />
    </Field>
    <div className="toolbar">
      <button disabled={busy || !context.jiraConnectionId || !context.jql.trim()} onClick={() => void search()}>
        {busy ? <><Loader2 size={15} className="spin" /> Searching…</> : "Search"}
      </button>
      {nextPageToken && <button disabled={busy} onClick={() => void search(nextPageToken)}>Load more</button>}
      {context.issueKeys.length > 0 && <Badge tone="blue">{context.issueKeys.length} issue{context.issueKeys.length === 1 ? "" : "s"} selected</Badge>}
    </div>
    {error && <p className="error" role="alert">{error}</p>}
    {searched && !busy && !results.length && !error && (
      <p className="muted">No issues matched that JQL. Check the project key and query, then search again.</p>
    )}
    <div className="jira-issue-picker">
      {results.map(issue => (
        <label key={issue.key} className="jira-issue">
          <input type="checkbox" checked={context.issueKeys.includes(issue.key)}
            onChange={e => onChange({
              ...context,
              issueKeys: e.target.checked
                ? [...context.issueKeys, issue.key]
                : context.issueKeys.filter(key => key !== issue.key),
            })} />
          <strong>{issue.key}</strong> <span className="muted">{issue.summary || ""}</span>
        </label>
      ))}
    </div>
  </>;
}
