import { useEffect, useState } from "react";
import { Check, Copy, HeartPulse, Link2, PlugZap, RefreshCw, Trash2, Unplug } from "lucide-react";
import { del, post, request, pretty, type Row } from "./api";
import { Badge, Field, Panel } from "./components";
import { AuditView } from "./AuditView";

/** Copy a NON-SECRET value (§29). Rendered only where the Clipboard API exists. */
function CopyButton({ value, label }: { value: string; label: string }) {
  const [copied, setCopied] = useState(false);
  if (typeof navigator === "undefined" || !navigator.clipboard) return null;
  return (
    <button type="button" title={"Copy " + label} aria-label={"Copy " + label}
      onClick={() => {
        void navigator.clipboard.writeText(value).then(() => {
          setCopied(true);
          setTimeout(() => setCopied(false), 1500);
        });
      }}>
      {copied ? <><Check size={14} /> Copied</> : <><Copy size={14} /> Copy</>}
    </button>
  );
}

const providers = [
  "jira", "confluence", "github", "github-copilot", "copilot", "devin", "stylus", "custom",
];

const CONNECT_STEPS = ["Select provider", "Configure", "Authenticate"] as const;

export function PersonalConnections({
  connections = [],
  onChange,
  providerFilter,
  setPage,
}: {
  connections?: Row[];
  onChange?: () => void;
  providerFilter?: string;
  /** Optional: when the parent passes it, the health summary links to Connection Health. */
  setPage?: (page: string) => void;
}) {
  const [provider, setProvider] = useState(providerFilter || "jira");
  const [name, setName] = useState("");
  const [baseUrl, setBaseUrl] = useState("");
  const [authType, setAuthType] = useState("BEARER");
  const [jiraEmail, setJiraEmail] = useState("");
  const [credential, setCredential] = useState("");
  const [selected, setSelected] = useState("");
  const [discoveryUrl, setDiscoveryUrl] = useState("");
  const [interactive, setInteractive] = useState(false);
  const [session, setSession] = useState<Row>();
  const [saved, setSaved] = useState<Row[]>([]);
  const [replay, setReplay] = useState<Row>();
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [busy, setBusy] = useState("");
  const [step, setStep] = useState(1);
  const [maxStep, setMaxStep] = useState(1);
  const [filter, setFilter] = useState("");
  const mine = connections.filter(item => !providerFilter || item.provider === providerFilter);
  const active = mine.find(item => item.id === selected) || mine[0];
  const filtered = mine.filter(item => {
    const q = filter.trim().toLowerCase();
    if (!q) return true;
    return [item.name, item.provider, item.verifiedIdentity || "", item.siteHost || "", item.baseUrl || ""]
      .join(" ").toLowerCase().includes(q);
  });

  useEffect(() => {
    request("/discovery/requests").then(setSaved).catch(() => setSaved([]));
  }, [connections]);

  async function run(label: string, work: () => Promise<void>) {
    setBusy(label);
    setError("");
    setNotice("");
    try {
      await work();
      onChange?.();
    } catch (failure) {
      setError(String(failure));
    } finally {
      setBusy("");
    }
  }

  function goTo(next: number) {
    setStep(next);
    setMaxStep(m => Math.max(m, next));
  }

  // §6 dedupe: counts by state only — Connection Health is the canonical
  // health presentation; this card links there, it is not a health table.
  const connected = mine.filter(c => c.state === "CONNECTED").length;
  const attention = mine.filter(c => c.state === "ERROR" || c.state === "RECONNECT_REQUIRED").length;
  const notConnected = mine.length - connected - attention;

  return (
    <section className="personal-connections" aria-label="Personal connections">
      {mine.length > 0 && (
        <Panel title="Connection health — summary" action={
          setPage
            ? <button onClick={() => setPage("Connection Health")}><HeartPulse size={14} /> Open Connection Health</button>
            : undefined
        }>
          <div className="stat-grid usage-summary" role="group" aria-label="Connections by state">
            <div><small>Connected</small><strong>{connected}</strong></div>
            <div><small>Needs attention</small><strong>{attention}</strong></div>
            <div><small>Not connected</small><strong>{notConnected}</strong></div>
            <div><small>Total</small><strong>{mine.length}</strong></div>
          </div>
          <p className="muted">Live status, last-tested time and re-test live on the Connection Health page.</p>
        </Panel>
      )}
      <Panel title="My provider connections" action={<Badge tone="blue">PER-USER</Badge>}>
        <p className="muted">Each person connects their own Jira, GitHub, Copilot, Devin, Stylus or custom account. Shared admin definitions never substitute for your credentials.</p>
        <ol className="studio-stepper" aria-label="Connect steps">
          {CONNECT_STEPS.map((label, index) => {
            const n = index + 1;
            return (
              <li key={label} className={n < step ? "done" : n === step ? "current" : ""}>
                <button type="button" disabled={n > maxStep} onClick={() => setStep(n)}
                  aria-current={n === step ? "step" : undefined}>
                  {n}. {label}
                </button>
              </li>
            );
          })}
        </ol>

        <div style={step === 1 ? undefined : { display: "none" }}>
          <p className="section-label">STEP 1 · SELECT PROVIDER</p>
          <div className="toolbar">
            {!providerFilter && <Field label="Provider"><select value={provider} onChange={e => setProvider(e.target.value)}>
              {providers.map(item => <option key={item} value={item}>{item}</option>)}
            </select></Field>}
            {providerFilter && <span className="muted">Provider: <strong>{providerFilter}</strong></span>}
            <Field label="Display name"><input value={name} onChange={e => setName(e.target.value)} placeholder="My Jira" /></Field>
          </div>
          <div className="toolbar">
            <button className="primary" onClick={() => goTo(2)}>Continue</button>
          </div>
        </div>

        <div style={step === 2 ? undefined : { display: "none" }}>
          <p className="section-label">STEP 2 · CONFIGURE</p>
          <div className="toolbar">
            <Field label="Base URL"><input value={baseUrl} onChange={e => setBaseUrl(e.target.value)} placeholder="https://example.atlassian.net" /></Field>
            <Field label="Auth"><select value={authType} onChange={e => setAuthType(e.target.value)}>
              <option value="BEARER">BEARER</option>
              <option value="JIRA_TOKEN">JIRA_TOKEN</option>
              <option value="AUTHORIZATION">AUTHORIZATION</option>
              <option value="API_KEY">API_KEY</option>
              <option value="NONE">NONE</option>
            </select></Field>
            {authType === "JIRA_TOKEN" && <Field label="Atlassian email"><input value={jiraEmail} onChange={e => setJiraEmail(e.target.value)} /></Field>}
          </div>
          <div className="toolbar">
            <button onClick={() => setStep(1)}>Back</button>
            <button className="primary" disabled={!baseUrl.trim()} onClick={() => goTo(3)}>Continue</button>
          </div>
          {!baseUrl.trim() && <p className="muted">Enter the base URL to continue.</p>}
        </div>

        <div style={step === 3 ? undefined : { display: "none" }}>
          <p className="section-label">STEP 3 · AUTHENTICATE</p>
          <div className="toolbar">
            <Field label="Credential"><input type="password" value={credential} onChange={e => setCredential(e.target.value)} placeholder="PAT or token" /></Field>
            <button className="primary" disabled={!!busy || !baseUrl} onClick={() => void run("connect", async () => {
              const savedConn = await post("/connections", {
                provider: providerFilter || provider, name, baseUrl, authType, jiraEmail,
                jiraDeployment: authType === "JIRA_TOKEN" ? "cloud" : undefined, credential,
              });
              setSelected(savedConn.id);
              setCredential("");
            })}><PlugZap size={15} /> Connect</button>
          </div>
          <div className="toolbar">
            <button onClick={() => setStep(2)}>Back</button>
          </div>
        </div>
        <div className="toolbar">
          <button disabled={!!busy || !mine.length} onClick={() => void run("dedupe", async () => {
            const result = await post("/connections/dedupe", {});
            const removed = Array.isArray(result?.removed) ? result.removed.length : 0;
            setNotice(removed
              ? `Removed ${removed} duplicate connection${removed === 1 ? "" : "s"}.`
              : "No duplicate connections found.");
          })}>Clean up duplicates</button>
        </div>
        {notice && <p className="muted" role="status">{notice}</p>}
        <Field label="Filter connections">
          <input value={filter} onChange={e => setFilter(e.target.value)}
            placeholder="Filter by name, provider or account" />
        </Field>
        <RecordsStates rows={filtered} selected={active?.id} onSelect={setSelected} busy={busy}
          filter={filter} total={mine.length}
          onTest={id => void run("test", async () => { await post("/connections/" + id + "/test", { confirmSyntheticPrompt: true }); })}
          onReconnect={id => void run("reconnect", async () => {
            await post("/connections/" + id + "/reconnect", { credential, baseUrl: baseUrl || undefined, authType });
            setCredential("");
          })}
          onDisconnect={id => void run("disconnect", async () => { await del("/connections/" + id); })}
          onDelete={id => {
            if (!window.confirm("Delete this connection? Its saved credential is removed and this cannot be undone.")) return;
            void run("delete", async () => {
              const result = await post("/connections/" + id + "/delete", {});
              setNotice(`Deleted connection ${result?.deleted || id}.`);
              if (selected === id) setSelected("");
            });
          }}
        />
      </Panel>
      {active && <Panel title="Browser discovery and HTTP replay" action={<Badge>Playwright + direct HTTP</Badge>}>
        <p className="muted">Discovery may launch Chromium. Interactive mode is for local Windows SSO/MFA pairing. Normal replay uses direct HTTP and does not start a browser.</p>
        <p className="section-label">STEP 1 · DISCOVER</p>
        <div className="toolbar">
          <Field label="Target URL"><input value={discoveryUrl} onChange={e => setDiscoveryUrl(e.target.value)} placeholder="https://approved-host.example/app" /></Field>
          <label><input type="checkbox" checked={interactive} onChange={e => setInteractive(e.target.checked)} /> Interactive sign-in</label>
          <button className="primary" disabled={!!busy || !discoveryUrl} onClick={() => void run("discover", async () => {
            setSession(await post("/discovery/sessions", { connectionId: active.id, url: discoveryUrl, interactive }));
          })}><Link2 size={15} /> Discover</button>
        </div>
        {session?.captures && <div className="ai-review-detail">
          <strong>Session {session.status}</strong>
          <pre className="code output">{pretty(session.captures)}</pre>
          <p className="section-label">STEP 2 · SAVE &amp; REPLAY</p>
          <button disabled={!!busy || !session.captures?.length} onClick={() => void run("save", async () => {
            await post("/discovery/sessions/" + session.id + "/save", { indexes: session.captures.map((_: unknown, index: number) => index) });
            setSaved(await request("/discovery/requests"));
          })}>Save captured requests</button>
        </div>}
        <RecordsReplay rows={saved.filter(item => item.connectionId === active.id)} busy={busy}
          onReplay={(id, confirm) => void run("replay", async () => {
            setReplay(await post("/discovery/requests/" + id + "/replay", { confirmNonIdempotent: confirm }));
          })} />
        {replay && <pre className="code output">{pretty(replay)}</pre>}
      </Panel>}
      <AuditView />
      {error && <p role="alert" className="error">{error}</p>}
    </section>
  );
}

function RecordsStates({ rows, selected, onSelect, onTest, onReconnect, onDisconnect, onDelete, busy, filter, total }: {
  rows: Row[]; selected?: string; onSelect: (id: string) => void;
  onTest: (id: string) => void; onReconnect: (id: string) => void; onDisconnect: (id: string) => void; onDelete: (id: string) => void; busy: string;
  filter?: string; total?: number;
}) {
  if (!rows.length) {
    return filter?.trim()
      ? <p className="muted">No connections match “{filter}” — clear the filter to see all {total ?? 0}.</p>
      : <p className="muted">No personal connections yet — connect your first account with the steps above.</p>;
  }
  return <div className="records">
    {rows.map(row => <div key={row.id} className={"record" + (row.id === selected ? " selected" : "")}>
      <button type="button" className="linkish" onClick={() => onSelect(row.id)}>
        <strong>{row.name}</strong> · {row.provider} · {row.siteHost || row.baseUrl}
      </button>
      <Badge tone={row.state === "CONNECTED" ? "green" : row.state === "ERROR" ? "red" : "amber"}>{row.state || "NOT_CONNECTED"}</Badge>
      {row.verifiedIdentity && <span className="muted">{row.verifiedIdentity}</span>}
      {(row.state === "ERROR" ||
        row.state === "SESSION_EXPIRED" ||
        row.state === "PERMISSION_DENIED" ||
        row.state === "RECONNECT_REQUIRED") &&
        row.lastError && (
        <p className="error">{row.lastError}</p>
      )}
      {(row.state === "ERROR" || row.state === "RECONNECT_REQUIRED") && (
        <p className="muted">Suggested fix: press Reconnect to retry with the stored credential. If it still fails, enter a fresh credential in step 3 above, then reconnect.</p>
      )}
      <CopyButton value={String(row.siteHost || row.baseUrl || "")} label="connection URL" />
      {row.lastTestedAt && (
        <span className="muted">Last tested {new Date(row.lastTestedAt).toLocaleString()}{row.lastTestedStatus ? ` · ${row.lastTestedStatus}` : ""}</span>
      )}
      {row.provider === "github" && row.verifiedScopes && (
        <span className="muted">Scopes: {Array.isArray(row.verifiedScopes) ? row.verifiedScopes.join(", ") : String(row.verifiedScopes)}</span>
      )}
      <div className="toolbar">
        <button disabled={!!busy} onClick={() => onTest(row.id)}>Test</button>
        <button disabled={!!busy} onClick={() => onReconnect(row.id)}><RefreshCw size={14} /> Reconnect</button>
        <button disabled={!!busy} onClick={() => onDisconnect(row.id)}><Unplug size={14} /> Disconnect</button>
        <button disabled={!!busy} onClick={() => onDelete(row.id)}><Trash2 size={14} /> Delete</button>
      </div>
    </div>)}
  </div>;
}

function RecordsReplay({ rows, onReplay, busy }: { rows: Row[]; onReplay: (id: string, confirm: boolean) => void; busy: string }) {
  if (!rows.length) return <p className="muted">No saved discovery requests for this connection — discover a session above, then save its captured requests.</p>;
  return <div className="records">
    {rows.map(row => <div key={row.id} className="record">
      <code>{row.method}</code> {row.url}
      <div className="toolbar">
        <button disabled={!!busy} onClick={() => onReplay(row.id, false)}>Replay</button>
        {!row.idempotent && <button disabled={!!busy} onClick={() => onReplay(row.id, true)}>Confirm non-idempotent replay</button>}
      </div>
    </div>)}
  </div>;
}

export function AdminUsers() {
  const [users, setUsers] = useState<Row[]>([]);
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [role, setRole] = useState("DEVELOPER");
  const [error, setError] = useState("");
  const reload = () => request("/users").then(setUsers).catch(failure => setError(String(failure)));
  useEffect(() => { reload(); }, []);
  return <Panel title="Platform accounts">
    <p className="muted">Admin provisions individual users. Provider connections remain owned by the person who connects them.</p>
    <p className="section-label">NEW ACCOUNT</p>
    <div className="toolbar">
      <Field label="Username"><input value={username} onChange={e => setUsername(e.target.value)} /></Field>
      <Field label="Display name"><input value={displayName} onChange={e => setDisplayName(e.target.value)} /></Field>
      <Field label="Password"><input type="password" value={password} onChange={e => setPassword(e.target.value)} /></Field>
      <Field label="Role"><select value={role} onChange={e => setRole(e.target.value)}>
        <option>DEVELOPER</option><option>TESTER</option><option>REVIEWER</option><option>ADMIN</option>
      </select></Field>
      <button className="primary" onClick={() => void post("/users", { username, password, displayName, roles: [role] }).then(() => {
        setUsername(""); setPassword(""); setDisplayName(""); reload();
      }).catch(failure => setError(String(failure)))}>Provision user</button>
    </div>
    {error && <p className="error">{error}</p>}
    <p className="section-label">ACCOUNTS</p>
    {!users.length
      ? <p className="muted">No platform accounts yet — provision the first one above.</p>
      : <pre className="code output">{pretty(users)}</pre>}
  </Panel>;
}
