import { useEffect, useState, type ReactNode } from "react";
import {
  AlertTriangle, Bot, CheckCircle2, Circle, Info, Loader2,
  MessageSquare, PlugZap, Send, Settings2, XCircle,
} from "lucide-react";
import { post, request, pretty, type Row } from "./api";
import { Badge, Field, Panel, Skeleton, handleTablistKeyDown } from "./components";
import { listOperations } from "./endpoint-model";
import { supportsChat } from "./AiDraftReview";
import { PersonalConnections } from "./PersonalConnections";
import { ChatPanel, chatProviderStatus } from "./Chat";
import type { PageProps } from "./App";

const providers = [
  ["copilot", "Microsoft Copilot"],
  ["devin", "Devin"],
  ["github-copilot", "GitHub Copilot"],
  ["stylus", "Stylus"],
] as const;

/** Badge tone for a provider connection state — §16 labels via the shared
 *  chat status helper, so Chat and AI Tools can never disagree. */
function connectionStateTone(state: string): string {
  if (state === "Connected") return chatProviderStatus("CONNECTED").tone;
  if (state === "Error") return chatProviderStatus("ERROR").tone;
  if (state === "Configured, untested") return "amber";
  return "neutral";
}

export default function AiTools({ data, spec, roles, renderEditor, reload, setPage, mode: controlledMode, onModeChange }: Pick<PageProps, "data" | "spec" | "roles" | "reload"> & {
  // Optional until the pages chunk passes setPage through (pages.tsx renders
  // AiTools without it today); PersonalConnections degrades to counts-only
  // when it is absent, so nothing breaks either way.
  setPage?: PageProps["setPage"];
  renderEditor: (connection: Row, onClose: () => void, onSaved: (saved: Row) => void) => ReactNode;
  mode?: "chat" | "configure";
  onModeChange?: (mode: "chat" | "configure") => void;
}) {
  const [internalMode, setInternalMode] = useState<"chat" | "configure">("chat");
  const mode = controlledMode || internalMode;
  const setMode = (next: "chat" | "configure") => {
    setInternalMode(next);
    onModeChange?.(next);
  };
  const [active, setActive] = useState<string>(providers[0][0]);
  const [selected, setSelected] = useState<Record<string, string>>({});
  const [editor, setEditor] = useState<Row>();
  const all = [...(data.connections || []), ...(data.integrations || [])];
  const tabs = [...providers.map(([id, name]) => ({ id, name })), ...Array.from(new Map(
    all.filter(item => supportsChat(item) && !providers.some(([id]) => id === item.provider))
      .map(item => [String(item.provider), {id: String(item.provider), name: String(item.provider)}]),
  ).values())];
  const tab = tabs.find(item => item.id === active) || tabs[0];
  const personal = (data.connections || []).filter(item => item.provider === tab.id);
  const shared = (data.integrations || []).filter(item => item.provider === tab.id);
  const connections = [...personal, ...shared];
  const connection = connections.find(item => item.id === selected[tab.id])
    || personal.find(item => item.state === "CONNECTED")
    || connections.find(item => item.enabled)
    || connections[0];
  const canEdit = roles?.includes("ROLE_ADMIN");
  const newConnection = () => setEditor({
    provider: tab.id, name: tab.name + " company connection", baseUrl: "", enabled: true,
    authType: "AUTHORIZATION", secretRef: "", allowedRoles: ["ADMIN"], aiChatEnabled: true, aiRequiresApproval: tab.id === "devin",
    aiMethod: "POST", aiHeaders: {}, aiResponseFormat: "json",
  });
  /** True when this provider has at least one live connection — shown on its tab. */
  const hasLiveConnection = (providerId: string) =>
    all.some(item => item.provider === providerId && item.state === "CONNECTED");
  return <section className="ai-tools" aria-label="AI Tools">
    <div
      className="ai-provider-tabs"
      role="tablist"
      aria-label="AI workspace"
      onKeyDown={(event) => handleTablistKeyDown(event, ["chat", "configure"], mode, (id) => setMode(id as "chat" | "configure"))}
    >
      <button type="button" role="tab" aria-selected={mode === "chat"} tabIndex={mode === "chat" ? 0 : -1} onClick={() => setMode("chat")}><MessageSquare size={16} /> Chat</button>
      <button type="button" role="tab" aria-selected={mode === "configure"} tabIndex={mode === "configure" ? 0 : -1} onClick={() => setMode("configure")}><Settings2 size={16} /> Configure &amp; test</button>
    </div>
    {mode === "chat" ? <>
      <PersonalConnections connections={personal} providerFilter={tab.id} onChange={() => void reload?.(["connections"])} setPage={setPage} />
      <ChatPanel spec={spec} />
    </> : <>
    <PersonalConnections connections={personal} providerFilter={tab.id} onChange={() => void reload?.(["connections"])} setPage={setPage} />
    <Panel title="AI Tools" action={<Badge tone="purple">COMPANY + PERSONAL</Badge>}>
      <div className="ai-provider-tabs" role="tablist" aria-label="AI providers"
        onKeyDown={event => {
          const index = tabs.findIndex(item => item.id === tab.id);
          const next = event.key === "ArrowRight" ? (index + 1) % tabs.length :
            event.key === "ArrowLeft" ? (index + tabs.length - 1) % tabs.length :
            event.key === "Home" ? 0 : event.key === "End" ? tabs.length - 1 : -1;
          if (next < 0) return;
          event.preventDefault();
          setActive(tabs[next].id);
          document.getElementById("ai-provider-" + tabs[next].id)?.focus();
        }}>
        {tabs.map(item => <button type="button" role="tab" key={item.id} id={"ai-provider-" + item.id}
          tabIndex={item.id === tab.id ? 0 : -1} aria-controls="ai-provider-panel" aria-selected={item.id === tab.id}
          onClick={() => setActive(item.id)}>
          <Bot size={16} />{item.name}
          {hasLiveConnection(item.id) && <Badge tone="green">Connected</Badge>}
        </button>)}
      </div>
      <div role="tabpanel" id="ai-provider-panel" aria-labelledby={"ai-provider-" + tab.id} className="ai-provider-panel">
        <div className="toolbar ai-provider-actions">
          {connections.length > 0 && <Field label="Company connection"><select value={connection?.id || ""}
            onChange={event => setSelected(old => ({ ...old, [tab.id]: event.target.value }))}>
            {connections.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}
          </select></Field>}
          {canEdit && connection && <button onClick={() => setEditor(supportsChat(connection) ? { ...connection, aiChatEnabled: true } : {
            ...connection, baseUrl: "", chatPath: "", aiChatEnabled: true, aiRequiresApproval: tab.id === "devin",
          })}><PlugZap size={15} /> Configure</button>}
          {canEdit && connection && <button onClick={newConnection}>Add another connection</button>}
        </div>
        <ProviderWorkspace key={tab.id + ":" + connection?.id + ":" + connection?.revision}
          connection={connection} spec={spec} runs={data.runs || []} label={tab.name}
          canEdit={!!canEdit} onConfigure={newConnection} />
      </div>
    </Panel>
    {editor && renderEditor(editor, () => setEditor(undefined), saved => {
      setSelected(old => ({ ...old, [String(saved.provider)]: saved.id }));
    })}
    </>}
  </section>;
}

function ProviderWorkspace({ connection, spec, runs, label, canEdit, onConfigure }: {
  connection?: Row; spec?: Row; runs: Row[]; label: string;
  canEdit?: boolean; onConfigure?: () => void;
}) {
  const [status, setStatus] = useState<Row>();
  const [statusLoading, setStatusLoading] = useState(false);
  const [prompt, setPrompt] = useState("");
  const [scope, setScope] = useState("none");
  const [operation, setOperation] = useState("");
  const [runIds, setRunIds] = useState<string[]>([]);
  const [preview, setPreview] = useState<Row>();
  const [result, setResult] = useState<Row>();
  const [error, setError] = useState("");
  const [busy, setBusy] = useState("");
  const [confirmTest, setConfirmTest] = useState(false);
  const configured = !!connection && !!supportsChat(connection);
  const enabled = configured && !!connection?.enabled;
  const readOnly = connection?.aiChatEnabled && connection.aiMethod === "GET";
  const needsProbe = connection?.aiRequiresApproval && !connection.aiProbePath;
  const path = "/ai-tools/" + encodeURIComponent(connection?.id || "");
  const state = !configured ? "Not configured" : !enabled ? "Disabled" :
    status?.state === "CONNECTED" ? "Connected" : status?.state === "ERROR" ? "Error" : "Configured, untested";
  const identity = JSON.stringify([connection?.revision, spec?.id, spec?.revision, prompt, scope, operation, runIds]);
  const candidates = runs.filter(run => run.specId === spec?.id).slice(0, 30);
  const requestData = {
    connectionRevision: connection?.revision, specId: spec?.id, specRevision: spec?.revision,
    prompt, scope: readOnly ? "none" : scope, operation, runIds,
  };

  useEffect(() => {
    if (!enabled) return;
    let current = true;
    setStatusLoading(true);
    request(path + "/status").then(value => { if (current) setStatus(value); })
      .catch(failure => { if (current) setError(String(failure)); })
      .finally(() => { if (current) setStatusLoading(false); });
    return () => { current = false; };
  }, [enabled, path]);

  async function perform(action: "test" | "preview" | "send") {
    setBusy(action);
    setError("");
    try {
      if (action === "test") {
        const check = await post(path + "/test", { connectionRevision: connection?.revision, confirmSyntheticPrompt: confirmTest });
        setStatus(check);
        setConfirmTest(false);
      } else if (action === "preview") {
        setPreview({ ...await post(path + "/preview", requestData), identity });
      } else {
        const confirmationId = preview?.confirmationId;
        setPreview(undefined);
        setResult(await post(path + "/send", { ...requestData, confirmationId }));
      }
    } catch (failure) {
      setError(String(failure));
    } finally {
      setBusy("");
    }
  }

  return <>
    <div className="ai-connection-status" role="status">
      {statusLoading ? <Skeleton style={{ width: 220, height: 22 }} /> : <>
        {state === "Connected" ? <CheckCircle2 size={17} /> : state === "Error" ? <XCircle size={17} /> : <Circle size={15} />}
        <Badge tone={connectionStateTone(state)}>{state}</Badge>
        {connection?.baseUrl && <code>{connection.baseUrl}</code>}
        {status?.testedAt && <span>Last tested {new Date(status.testedAt).toLocaleString()}</span>}
      </>}
    </div>
    {!connection && <div className="empty">
      <Bot size={24} />
      <p>No {label} connection yet.</p>
      <small className="muted">Configure the {label} endpoint your company provides to test prompts here. Nothing is sent to the provider until you confirm a preview.</small>
      {canEdit
        ? <button className="primary" onClick={onConfigure}><PlugZap size={15} /> Configure {label}</button>
        : <small className="muted">Ask an admin to configure this provider.</small>}
    </div>}
    {configured && !enabled && <div className="info-box">
      <Info size={15} />
      <span>This connection is disabled. Enable it in its configuration before testing or sending prompts.</span>
      {canEdit && <button onClick={onConfigure}><PlugZap size={15} /> Configure</button>}
    </div>}
    {enabled && <>
      <div className="toolbar">
        {!connection?.aiProbePath && !readOnly && !needsProbe && <label>
          <input type="checkbox" checked={confirmTest} onChange={event => setConfirmTest(event.target.checked)} /> Send a synthetic test prompt
        </label>}
        <button disabled={!!busy || !!needsProbe || (!connection?.aiProbePath && !readOnly && !confirmTest)} onClick={() => void perform("test")}>
          {busy === "test" ? <><Loader2 size={15} className="spin" /> Testing…</> : "Test connection"}
        </button>
      </div>
      {needsProbe && <div className="info-box">
        <Info size={15} />
        <span>Set a read-only test path to check this task connection.</span>
      </div>}
      {status?.message && <p className={status.state === "ERROR" ? "error" : "muted"} role={status.state === "ERROR" ? "alert" : undefined}>{status.message}
        {status.requestId && status.requestId !== "-" && <> · Request ID <code>{status.requestId}</code></>}
      </p>}
      <div className="ai-context-card">
        {!readOnly && <>
          <Field label="Workspace context"><select value={scope} onChange={event => setScope(event.target.value)}>
            <option value="none">Prompt only</option>
            <option value="contract" disabled={!spec}>Current OpenAPI revision</option>
            <option value="operation" disabled={!spec}>Selected endpoint</option>
            <option value="tests" disabled={!spec}>Selected test summaries</option>
          </select></Field>
          {scope === "operation" && <Field label="Endpoint to send"><select value={operation} onChange={event => setOperation(event.target.value)}>
            <option value="">Choose an endpoint</option>
            {listOperations(spec?.document).map(item => <option key={item.key}>{item.key}</option>)}
          </select></Field>}
          {scope === "tests" && <Field label="Test runs to send"><select multiple value={runIds} onChange={event => setRunIds(Array.from(event.target.selectedOptions, option => option.value).slice(0, 10))}>
            {candidates.map(item => <option key={item.id} value={item.id}>{item.status} · {item.caseId} · {item.updatedAt || item.id}</option>)}
          </select></Field>}
          <Field label={label + " prompt"}><textarea rows={4} maxLength={12000} value={prompt} onChange={event => setPrompt(event.target.value)} /></Field>
          <small className="muted">{prompt.length.toLocaleString()} / 12,000 characters</small>
        </>}
        {readOnly && <p className="muted">This GET endpoint retrieves its configured response without workspace context.</p>}
        <button disabled={!!busy || (!readOnly && (!prompt.trim() || (scope === "operation" && !operation) || (scope === "tests" && !runIds.length)))} onClick={() => void perform("preview")}>
          {busy === "preview" ? <><Loader2 size={15} className="spin" /> Preparing…</> : "Preview request"}
        </button>
      </div>
      {preview && preview.identity === identity && <div className="ai-review-detail">
        <span className="section-label">Review before sending</span>
        <strong>Review data before sending to {preview.destination}</strong>
        {!readOnly && <pre className="code output">{preview.prompt}</pre>}
        <div className="toolbar">
          <button onClick={() => setPreview(undefined)}>Cancel preview</button>
          <button className="primary" disabled={!!busy} onClick={() => void perform("send")}>
            {busy === "send" ? <><Loader2 size={15} className="spin" /> Sending…</> : <><Send size={15} /> Confirm and send</>}
          </button>
        </div>
      </div>}
    </>}
    {error && <p role="alert" className="error"><AlertTriangle size={14} /> {error}</p>}
    {result && <div className="ai-review-detail">
      <h3>Provider response <Badge tone="green">Received</Badge></h3>
      <small>Request ID <code>{result.requestId}</code></small>
      {result.proposalId ? <div className="info-box">
        <Info size={15} />
        <span>Task queued for approval in Integration Hub. Proposal <code>{result.proposalId}</code></span>
      </div>
        : <pre className="code output">{typeof result.result?.response === "string" ? result.result.response
        : result.result?.choices?.[0]?.message?.content || pretty(result.result?.response ?? result.result)}</pre>}
    </div>}
  </>;
}
