import { useCallback, useEffect, useRef, useState } from "react";
import {
  Activity, CheckCircle2, Chrome, HeartPulse, Info, Loader2, MousePointerClick, Play, Plus,
  RefreshCw, ShieldAlert, Square, Unplug, Wand2, X,
} from "lucide-react";
import {
  del, post, request, pretty,
  type ActivityEvent, type OAuthStart, type Row, type StudioSession,
} from "./api";
import { Badge, Field, Panel, Skeleton } from "./components";
import { CodegenPanel, ImportPanel, InferenceReview, SplunkPanel, VersionsPanel } from "./ConnectorBuilder";
import { BrowserDiagnostics } from "./BrowserDiagnostics";
import { BrowserUiOperations } from "./BrowserUiOperations";
import type { PageProps } from "./App";

const PROVIDERS = [
  ["jira", "Jira Cloud / Data Center"],
  ["github", "GitHub"],
  ["github-copilot", "GitHub Copilot (GitHub Models)"],
  ["copilot", "Microsoft 365 Copilot"],
  ["devin", "Devin"],
  ["stylus", "Stylus"],
  ["splunk", "Splunk"],
  ["custom", "Custom web app"],
] as const;

const METHODS: Record<string, { id: string; label: string }[]> = {
  jira: [
    { id: "oauth", label: "OAuth 2.0 (3LO) · Jira Cloud" },
    { id: "jira-token", label: "Email + API token · Jira Cloud" },
    { id: "pat-dc", label: "Personal access token · Data Center" },
    { id: "browser", label: "Browser pairing" },
  ],
  github: [{ id: "pat", label: "Personal access token" }],
  "github-copilot": [
    { id: "models-pat", label: "GitHub PAT with models:read · GitHub Models" },
    { id: "browser", label: "Browser pairing" },
  ],
  copilot: [
    { id: "entra", label: "Entra OAuth (delegated work/school)" },
    { id: "browser", label: "Browser pairing" },
  ],
  devin: [{ id: "api-key", label: "API key" }],
  stylus: [
    { id: "bearer", label: "Endpoint configuration + credential" },
    { id: "browser", label: "Browser pairing" },
  ],
  splunk: [
    { id: "splunk-token", label: "Authentication token (Bearer)" },
    { id: "splunk-basic", label: "Username + password (Basic)" },
    { id: "splunk-session", label: "Session login (auth/login)" },
  ],
  custom: [
    { id: "bearer", label: "Endpoint configuration + credential" },
    { id: "browser", label: "Browser pairing" },
  ],
};

const STEPS = ["OPENING", "WAITING_FOR_SIGN_IN", "READY", "RECORDING", "REVIEW", "VALIDATED"];

/** §28 wizard: provider → method → configure → authenticate → discover → validate → activate. */
const WIZARD_STEPS = ["Provider", "Method", "Configure", "Authenticate", "Discover", "Validate", "Activate"] as const;

/** Short plain-language hint for each pairing step, shown under the stepper. */
const STEP_HINTS: Record<string, string> = {
  OPENING: "Opening the provider in the controlled browser window…",
  WAITING_FOR_SIGN_IN: "Sign in to the provider in the controlled browser window, then press “I’ve signed in”.",
  READY: "You’re signed in. Type the demo prompt into the provider chat, then start recording.",
  RECORDING: "Recording is running — send the demo prompt in the provider chat, then stop recording.",
  REVIEW: "Review the captured requests, infer the connector, then validate it to activate.",
  VALIDATED: "Connector validated — it is now available in AI chat providers.",
};

const EVENT_TONES: Record<string, string> = {
  BROWSER_OPENED: "blue", WAITING_FOR_SIGN_IN: "amber", IDENTITY_VERIFIED: "green",
  RECORDING_STARTED: "blue", REQUEST_CAPTURED: "purple", CONNECTOR_INFERRED: "purple",
  CONNECTOR_VALIDATED: "green", REFRESH_ATTEMPTED: "amber", REFRESH_SUCCEEDED: "green",
  USER_ACTION_REQUIRED: "amber", CANCELLED: "amber", ERROR: "red", DISCONNECTED: "red",
};

/** Feed-style relative time ("just now", "5m ago"); unparseable values pass through unchanged. */
export function timeAgo(value: string): string {
  const then = Date.parse(value);
  if (Number.isNaN(then)) return value;
  const seconds = Math.max(0, Math.floor((Date.now() - then) / 1000));
  if (seconds < 60) return "just now";
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return minutes + "m ago";
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return hours + "h ago";
  const days = Math.floor(hours / 24);
  if (days < 7) return days + "d ago";
  return new Date(then).toLocaleDateString();
}

function methodOf(connection: Row): string {
  if (connection.authType === "OAUTH") return "oauth";
  if (connection.authType === "JIRA_TOKEN") return "jira-token";
  if (connection.jiraDeployment === "data-center") return "pat-dc";
  if (connection.provider === "devin") return "api-key";
  if (connection.provider === "github-copilot") return "models-pat";
  if (connection.provider === "copilot" && connection.cloudId === undefined && !connection.hasCredential) return "entra";
  if (connection.hasSession || connection.replayMode === "browser") return "browser";
  return "bearer";
}

function stateTone(state?: string): string {
  return state === "CONNECTED" ? "green" : state === "ERROR" ? "red" : "amber";
}

/**
 * Local rendering of the shared StepIndicator pattern (DESIGN_SYSTEM v2 §8):
 * numbered steps with done / current / upcoming states. The foundation's
 * shared StepIndicator does not exist in this clone yet, so this page-local
 * helper renders the same structure with the existing stepper classes until
 * the foundation lands — it is NOT a shared component definition.
 */
function WizardSteps({ steps, current, onSelect, maxSelectable }: {
  steps: readonly string[];
  current: number;
  onSelect?: (step: number) => void;
  maxSelectable?: number;
}) {
  return (
    <ol className="studio-stepper" aria-label="Setup progress">
      {steps.map((label, index) => {
        const n = index + 1;
        const selectable = onSelect && n <= (maxSelectable ?? n);
        return (
          <li key={label} className={n < current ? "done" : n === current ? "current" : ""}
            aria-current={n === current ? "step" : undefined}>
            {selectable ? (
              <button type="button" onClick={() => onSelect(n)}>{n}. {label}</button>
            ) : (
              <>{n}. {label}</>
            )}
          </li>
        );
      })}
    </ol>
  );
}

/**
 * Compact health summary (§6 dedupe): counts by state only. Connection
 * Health is the canonical health presentation — this card links there and
 * never renders its own health table.
 */
function HealthSummary({ connections, setPage }: { connections: Row[]; setPage: (s: string) => void }) {
  if (!connections.length) return null;
  const connected = connections.filter(c => c.state === "CONNECTED").length;
  const attention = connections.filter(c => c.state === "ERROR" || c.state === "RECONNECT_REQUIRED").length;
  const notConnected = connections.length - connected - attention;
  return (
    <Panel title="Connection health — summary" action={
      <button onClick={() => setPage("Connection Health")}><HeartPulse size={14} /> Open Connection Health</button>
    }>
      <div className="stat-grid usage-summary" role="group" aria-label="Connections by state">
        <div><small>Connected</small><strong>{connected}</strong></div>
        <div><small>Needs attention</small><strong>{attention}</strong></div>
        <div><small>Not connected</small><strong>{notConnected}</strong></div>
        <div><small>Total apps</small><strong>{connections.length}</strong></div>
      </div>
      <p className="muted">Live status, last-tested time and re-test live on the Connection Health page.</p>
    </Panel>
  );
}

export function ConnectionStudio({ data, reload, spec, setPage }: PageProps) {
  const connections = data.connections || [];
  const [tab, setTab] = useState("");
  const active = connections.find(item => item.id === tab) || connections[0];
  const refresh = useCallback(() => void reload?.(["connections"]), [reload]);

  useEffect(() => {
    const match = window.location.hash.match(/connected=([0-9a-f-]+)/i);
    if (match) setTab(match[1]);
  }, []);

  return (
    <section className="connection-studio" aria-label="Connection Studio">
      <div className="page-head page-heading">
        <div>
          <p className="eyebrow">INTEGRATIONS · CONNECTION STUDIO</p>
          <h1>Connection Studio</h1>
          <p>Pair apps, record how they talk, and turn the recording into a connector.</p>
        </div>
        <button className="primary" onClick={() => setTab("add")}><Plus size={15} /> Connect a new app</button>
      </div>
      <HealthSummary connections={connections} setPage={setPage} />
      <div className="ai-provider-tabs" role="tablist" aria-label="Your apps">
        {connections.map(item => (
          <button key={item.id} type="button" role="tab" aria-selected={active?.id === item.id}
            onClick={() => setTab(item.id)}>
            <Chrome size={15} /> {item.name}
            <Badge tone={stateTone(item.state)}>
              {item.state || "NOT_CONNECTED"}
            </Badge>
          </button>
        ))}
        <button type="button" role="tab" aria-selected={!active || tab === "add"} onClick={() => setTab("add")}>
          <Plus size={15} /> Add app
        </button>
      </div>
      {(!active || tab === "add") ? (
        <AddApp onCreated={id => { setTab(id); refresh(); }} />
      ) : (
        <StudioTab key={active.id + ":" + active.revision} connection={active} onChange={refresh}
          spec={spec} environments={data.environments || []}
          githubConnections={connections.filter((c: Row) => c.provider === "github")} />
      )}
    </section>
  );
}

/** Required information for each step of the new-app wizard. */
const ADD_STEP_INFO: Record<number, string> = {
  1: "Required: the provider you want to connect.",
  2: "Required: how this app authenticates — OAuth, token, API key, or browser pairing.",
  3: "Required: a display name and the provider URL.",
  4: "Required: a credential for the chosen method. Browser pairing needs none — you sign in in the controlled browser instead.",
  5: "Discovery runs in the studio after connecting: browser pairing records real requests, or import a HAR file.",
  6: "Validation runs in the studio: test the connection, review inference evidence, then validate.",
  7: "A validated connector is available in AI chat providers.",
};

function AddApp({ onCreated }: { onCreated: (id: string) => void }) {
  const [provider, setProvider] = useState<string>("jira");
  const [method, setMethod] = useState("oauth");
  const [name, setName] = useState("");
  const [baseUrl, setBaseUrl] = useState("");
  const [credential, setCredential] = useState("");
  const [jiraEmail, setJiraEmail] = useState("");
  const [clientId, setClientId] = useState("");
  const [tenant, setTenant] = useState("common");
  const [requirement, setRequirement] = useState<OAuthStart["requirement"]>();
  const [authorizeUrl, setAuthorizeUrl] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [step, setStep] = useState(1);
  const [maxStep, setMaxStep] = useState(1);

  const methods = METHODS[provider] || METHODS.custom;
  useEffect(() => { setMethod((METHODS[provider] || METHODS.custom)[0].id); setRequirement(undefined); }, [provider]);

  function goTo(next: number) {
    setStep(next);
    setMaxStep(m => Math.max(m, next));
  }

  function payload(): Row {
    const body: Row = { provider, name, baseUrl };
    switch (method) {
      case "oauth":
        return { ...body, authType: "NONE", jiraDeployment: "cloud", clientId };
      case "jira-token":
        return { ...body, authType: "JIRA_TOKEN", jiraDeployment: "cloud", jiraEmail, credential };
      case "pat-dc":
        return { ...body, authType: "BEARER", jiraDeployment: "data-center", credential };
      case "models-pat":
        return { ...body, authType: "BEARER", credential, modelsBaseUrl: "https://models.github.ai/inference" };
      case "entra":
        return { ...body, authType: "NONE", clientId, tenant };
      case "api-key":
        return { ...body, authType: "BEARER", credential };
      case "splunk-token":
        return { ...body, authType: "SPLUNK_TOKEN", credential, deployment: "ENTERPRISE" };
      case "splunk-basic":
        return { ...body, authType: "BASIC", credential, deployment: "ENTERPRISE" };
      case "splunk-session":
        return { ...body, authType: "SESSION", credential, deployment: "ENTERPRISE" };
      case "browser":
        return { ...body, authType: "NONE" };
      default:
        return { ...body, authType: "BEARER", credential };
    }
  }

  async function connect() {
    setBusy(true); setError(""); setRequirement(undefined); setAuthorizeUrl("");
    try {
      const saved = await post("/connections", payload());
      if (method === "oauth" || method === "entra") {
        const start: OAuthStart = await post("/oauth/" + saved.id + "/start");
        if (start.requirement) {
          setRequirement(start.requirement);
          goTo(4);
          return;
        } else if (start.authorizeUrl) {
          setAuthorizeUrl(start.authorizeUrl);
          goTo(4);
        }
      }
      onCreated(saved.id);
    } catch (failure) { setError(String(failure)); goTo(4); }
    finally { setBusy(false); }
  }

  return (
    <Panel title="Connect a new app" action={<Badge tone="blue">PER-USER</Badge>}>
      <div className="info-box"><Info size={15} />
        Browser pairing opens the provider in a separate, controlled Chromium window on this machine —
        providers block embedding in other pages, so the studio drives a real browser with its own profile.
      </div>
      <WizardSteps steps={WIZARD_STEPS} current={step} onSelect={setStep} maxSelectable={maxStep} />
      <p className="muted" role="status">Step {step} of 7 · {WIZARD_STEPS[step - 1]} — {ADD_STEP_INFO[step]}</p>

      <div style={step === 1 ? undefined : { display: "none" }}>
        <p className="section-label">STEP 1 · SELECT PROVIDER</p>
        <div className="toolbar">
          <Field label="Provider">
            <select value={provider} onChange={e => setProvider(e.target.value)}>
              {PROVIDERS.map(([id, label]) => <option key={id} value={id}>{label}</option>)}
            </select>
          </Field>
        </div>
        <div className="toolbar">
          <button className="primary" onClick={() => goTo(2)}>Continue</button>
        </div>
      </div>

      <div style={step === 2 ? undefined : { display: "none" }}>
        <p className="section-label">STEP 2 · CHOOSE INTEGRATION METHOD</p>
        <div className="toolbar">
          <Field label="Method">
            <select value={method} onChange={e => setMethod(e.target.value)}>
              {methods.map(item => <option key={item.id} value={item.id}>{item.label}</option>)}
            </select>
          </Field>
        </div>
        <div className="toolbar">
          <button onClick={() => setStep(1)}>Back</button>
          <button className="primary" onClick={() => goTo(3)}>Continue</button>
        </div>
      </div>

      <div style={step === 3 ? undefined : { display: "none" }}>
        <p className="section-label">STEP 3 · CONFIGURE CONNECTION</p>
        <div className="toolbar">
          <Field label="Display name"><input value={name} onChange={e => setName(e.target.value)} placeholder="My account" /></Field>
          <Field label="URL"><input value={baseUrl} onChange={e => setBaseUrl(e.target.value)} placeholder="https://provider.example" /></Field>
        </div>
        <div className="toolbar">
          <button onClick={() => setStep(2)}>Back</button>
          <button className="primary" disabled={!baseUrl.trim()} onClick={() => goTo(4)}>Continue</button>
        </div>
        {!baseUrl.trim() && <p className="muted">Enter the provider URL to continue.</p>}
      </div>

      <div style={step === 4 ? undefined : { display: "none" }}>
        <p className="section-label">STEP 4 · AUTHENTICATE</p>
        <div className="toolbar">
          {method === "jira-token" && <Field label="Atlassian email"><input value={jiraEmail} onChange={e => setJiraEmail(e.target.value)} /></Field>}
          {(method === "oauth" || method === "entra") && <>
            <Field label="OAuth client id"><input value={clientId} onChange={e => setClientId(e.target.value)} placeholder="Registered app client id" /></Field>
            {method === "entra" && <Field label="Tenant"><input value={tenant} onChange={e => setTenant(e.target.value)} /></Field>}
          </>}
          {!["oauth", "entra", "browser"].includes(method) &&
            <Field label="Credential"><input type="password" value={credential} onChange={e => setCredential(e.target.value)} placeholder="Token or API key" /></Field>}
          {method === "browser" && <p className="muted">No credential needed — you’ll sign in in the controlled browser after connecting.</p>}
        </div>
        <div className="toolbar">
          <button onClick={() => setStep(3)}>Back</button>
          <button className="primary" disabled={busy || !baseUrl} onClick={() => void connect()}>
            {busy ? <><Loader2 size={15} className="spin" /> Connecting…</> : "Connect"}
          </button>
        </div>
        {requirement && (
          <div className="requirement-card" role="alert">
            <ShieldAlert size={17} />
            <div>
              <strong>{requirement.code}</strong>
              <p>{requirement.message}</p>
              {(requirement.alternatives || []).includes("JIRA_TOKEN") &&
                <button onClick={() => { setRequirement(undefined); setMethod("jira-token"); goTo(4); }}>Use email + API token instead</button>}
              {(requirement.alternatives || []).includes("CONNECTION_STUDIO") &&
                <button onClick={() => { setRequirement(undefined); setMethod("browser"); goTo(4); }}>Use browser pairing instead</button>}
            </div>
          </div>
        )}
        {authorizeUrl && <p>Complete sign-in: <a href={authorizeUrl} target="_blank" rel="noreferrer">Authorize in the provider window</a></p>}
        {error && <p role="alert" className="error">{error}</p>}
      </div>

      {[5, 6, 7].map(n => (
        <div key={n} style={step === n ? undefined : { display: "none" }}>
          <p className="section-label">STEP {n} · {WIZARD_STEPS[n - 1].toUpperCase()}</p>
          <p className="muted">{ADD_STEP_INFO[n]}</p>
          <div className="toolbar">
            <button onClick={() => setStep(n - 1)}>Back</button>
            {n < 7 && <button className="primary" onClick={() => goTo(n + 1)}>Continue</button>}
          </div>
        </div>
      ))}
    </Panel>
  );
}

/** Map a connection + pairing session onto the §28 wizard step (1–7). */
function wizardStepFor(connection: Row, session: StudioSession | undefined, hasConfig: boolean): number {
  if (session) {
    switch (session.status) {
      case "VALIDATED": return 7;
      case "REVIEW": return 6;
      case "READY": case "RECORDING": return 5;
      case "OPENING": case "WAITING_FOR_SIGN_IN": return 4;
      default: return 4;
    }
  }
  if (hasConfig) return 6;
  if (connection.state === "CONNECTED") return 5;
  return 4;
}

function StudioTab({ connection, onChange, spec, environments, githubConnections }: {
  connection: Row; onChange: () => void; spec?: Row; environments: Row[];
  githubConnections: Row[];
}) {
  const [session, setSession] = useState<StudioSession>();
  const [marker, setMarker] = useState("");
  const [inferred, setInferred] = useState<Row>();
  const [config, setConfig] = useState<Row>();
  const [extras, setExtras] = useState<{ confirmedFields: string[]; authorizedOperations: Row[]; environmentId: string }>
    ({ confirmedFields: [], authorizedOperations: [], environmentId: "" });
  const [timeline, setTimeline] = useState<ActivityEvent[]>([]);
  const [timelineLoading, setTimelineLoading] = useState(true);
  const [captureFilter, setCaptureFilter] = useState("");
  const [sites, setSites] = useState<Row[]>(connection.jiraSites || []);
  const [cloudId, setCloudId] = useState(connection.cloudId || "");
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [busy, setBusy] = useState("");
  const [expanded, setExpanded] = useState<number | undefined>(undefined);
  const [captureQuery, setCaptureQuery] = useState("");
  const [captureMethod, setCaptureMethod] = useState("");
  const [captureStatus, setCaptureStatus] = useState("");
  const poll = useRef<ReturnType<typeof setInterval> | undefined>(undefined);
  const method = methodOf(connection);
  const isConnector = ["custom", "stylus"].includes(connection.provider);

  const refreshTimeline = useCallback(() => {
    request("/studio/timeline?connectionId=" + connection.id)
      .then(events => { setTimeline(events); setTimelineLoading(false); })
      .catch(() => setTimelineLoading(false));
  }, [connection.id]);

  useEffect(() => {
    refreshTimeline();
    return () => { if (poll.current) clearInterval(poll.current); };
  }, [connection.id]);

  function watch(id: string) {
    if (poll.current) clearInterval(poll.current);
    poll.current = setInterval(async () => {
      try {
        const state: StudioSession = await request("/studio/sessions/" + id);
        setSession(state);
        refreshTimeline();
        if (["VALIDATED", "CANCELLED", "ERROR"].includes(state.status) && poll.current) {
          clearInterval(poll.current);
          poll.current = undefined;
        }
      } catch { /* session gone */ }
    }, 1200);
  }

  async function act(label: string, work: () => Promise<unknown>) {
    setBusy(label); setError(""); setNotice("");
    try {
      await work();
      onChange();
    } catch (failure) { setError(String(failure)); }
    finally { setBusy(""); }
  }

  const status = session?.status || "";
  const captures = session?.captures || [];
  const captureMethods = Array.from(new Set(captures.map(capture => String(capture.method || "")).filter(Boolean))).sort();
  const captureStatuses = Array.from(new Set(captures.map(capture => String(capture.status || "")).filter(Boolean))).sort();
  const filteredCaptures = captures.filter(capture =>
    (!captureMethod || String(capture.method) === captureMethod) &&
    (!captureStatus || String(capture.status) === captureStatus) &&
    (!captureQuery.trim() || String(capture.url || "").toLowerCase().includes(captureQuery.trim().toLowerCase())));
  const stepIndex = STEPS.indexOf(status === "CANCELLED" || status === "ERROR" ? "VALIDATED" : status);
  const wizardStep = wizardStepFor(connection, session, Boolean(config));
  const needsAttention = connection.state === "ERROR" || connection.state === "RECONNECT_REQUIRED";
  const permissions = connection.verifiedScopes
    ? (Array.isArray(connection.verifiedScopes) ? connection.verifiedScopes.join(", ") : String(connection.verifiedScopes))
    : "—";
  const captures = (session?.captures || []).filter(c => {
    const q = captureFilter.trim().toLowerCase();
    if (!q) return true;
    return [c.method, c.url, String(c.status ?? ""), c.contentType || ""]
      .join(" ").toLowerCase().includes(q);
  });

  return (
    <div className="studio-grid">
      <div className="studio-main">
        <Panel title={connection.name} action={
          <Badge tone={stateTone(connection.state)}>
            {connection.state || "NOT_CONNECTED"}
          </Badge>}>
          <WizardSteps steps={WIZARD_STEPS} current={wizardStep} />
          <p className="muted" role="status">
            Step {wizardStep} of 7 · {WIZARD_STEPS[wizardStep - 1]}
            {wizardStep === 7 ? " — this connector is active." : wizardStep >= 5 ? " — pair in the browser below to continue." : " — authentication needs attention."}
          </p>
          <div className="stat-grid usage-summary" role="group" aria-label="Connection status">
            <div><small>Connection status</small><strong>{connection.state || "NOT_CONNECTED"}</strong></div>
            <div><small>Permissions</small><span className="muted">{permissions}</span></div>
            <div><small>Last successful test</small><span className="muted">{connection.lastTestedAt
              ? new Date(connection.lastTestedAt).toLocaleString() + (connection.lastTestedStatus ? " · " + connection.lastTestedStatus : "")
              : "Never tested"}</span></div>
            <div><small>Last failure</small><span className="muted">{connection.lastError || "None"}</span></div>
          </div>
          {needsAttention && (
            <p className="error" role="alert">
              Suggested fix: press Reconnect below to retry with the stored credential.
              If it still fails, disconnect and reconnect with a fresh credential.
            </p>
          )}
          {connection.driftDetected && (
            <p className="error" role="alert">
              Suggested fix: schema drift detected — re-record the connector in browser pairing to refresh it.
            </p>
          )}
          <div className="studio-facts">
            <span><b>Account</b> {connection.verifiedIdentity || "—"}</span>
            <span><b>Host</b> <code>{connection.siteHost || connection.baseUrl}</code></span>
            <span><b>Method</b> {(METHODS[connection.provider] || []).find(item => item.id === method)?.label || method}</span>
            {connection.provider === "splunk" && connection.apiVersion &&
              <span><b>Search API</b> {connection.apiVersion} (v{connection.version || "?"})</span>}
            {connection.driftDetected && <Badge tone="red">Schema drift — DEGRADED</Badge>}
            {connection.health && connection.health !== "OK" && <Badge tone="amber">{connection.health}</Badge>}
          </div>
          <div className="toolbar">
            <button disabled={!!busy} onClick={() => act("test", async () => {
              const result = await post("/connections/" + connection.id + "/test", { confirmSyntheticPrompt: true });
              setNotice("Test: " + (result.state || "done") + (result.lastError ? " · " + result.lastError : ""));
            })}><Play size={14} /> Test</button>
            <button disabled={!!busy} onClick={() => act("reconnect", async () => {
              await post("/connections/" + connection.id + "/reconnect", { id: connection.id });
            })}><RefreshCw size={14} /> Reconnect</button>
            <button disabled={!!busy} onClick={() => {
              if (window.confirm("Disconnect " + connection.name + "? Stored credentials, sessions and captures are deleted.")) {
                void act("disconnect", async () => { await del("/connections/" + connection.id); setSession(undefined); });
              }
            }}><Unplug size={14} /> Disconnect</button>
          </div>
          {connection.provider === "jira" && connection.authType === "OAUTH" && sites.length > 0 && (
            <div className="toolbar">
              <Field label="Jira site">
                <select value={cloudId} onChange={e => setCloudId(e.target.value)}>
                  <option value="">Choose a site</option>
                  {sites.map((site: Row) => <option key={site.id} value={site.id}>{site.name || site.url}</option>)}
                </select>
              </Field>
              <button disabled={!!busy || !cloudId} onClick={() => act("site", async () => {
                await post("/connections/" + connection.id + "/jira-site", { cloudId });
                setNotice("Jira site selected");
              })}>Select site</button>
            </div>
          )}
          {notice && <p className="muted">{notice}</p>}
          {connection.lastError && <p className="error">{connection.lastError}</p>}
        </Panel>

        {connection.provider === "splunk" && (
          <SplunkPanel connection={connection} onSaved={onChange} act={act} busy={busy} />
        )}

        {isConnector && (
          <ImportPanel spec={spec} act={act} busy={busy}
            onInferred={result => { setInferred(result); setConfig(result); }} />
        )}

        <Panel title="Browser pairing" action={<Badge tone="purple">CONTROLLED CHROMIUM</Badge>}>
          <div className="info-box"><Info size={15} />
            The provider page opens in a separate, controlled Chromium window on this machine —
            providers block embedding, so pairing happens in a real browser profile that stays yours.
          </div>
          {session && (
            <div className="stat-grid usage-summary" role="group" aria-label="Pairing diagnostics">
              <div><small>Browser</small><strong>Controlled Chromium</strong></div>
              <div><small>Session status</small><strong>{session.status}</strong></div>
              <div><small>Requests captured</small><strong>{(session.captures || []).length}</strong></div>
              <div><small>Recorded actions</small><strong>{(session.actions || []).length}</strong></div>
            </div>
          )}
          {!session && (
            <button className="primary" disabled={!!busy} onClick={() => act("open", async () => {
              const started: StudioSession = await post("/studio/sessions", {
                connectionId: connection.id, url: connection.baseUrl,
              });
              setSession(started);
              watch(started.id);
            })}><Chrome size={15} /> Open browser</button>
          )}
          {session && <>
            <ol className="studio-stepper" aria-label="Pairing progress">
              {STEPS.map((step, index) => (
                <li key={step} className={index < stepIndex ? "done" : index === stepIndex ? "current" : ""}
                  aria-current={index === stepIndex ? "step" : undefined}>
                  {index + 1}. {step.replace(/_/g, " ")}
                </li>
              ))}
            </ol>
            {status && STEP_HINTS[status] && <p className="muted">{STEP_HINTS[status]}</p>}
            {session.error && <p role="alert" className="error">{session.error}</p>}
            <div className="toolbar">
              {status === "WAITING_FOR_SIGN_IN" && (
                <button className="primary" disabled={!!busy} onClick={() => act("signed-in", async () => {
                  setSession(await post("/studio/sessions/" + session.id + "/signed-in"));
                })}>I've signed in</button>
              )}
              {status === "READY" && <>
                <Field label="Demo prompt">
                  <input value={marker} onChange={e => setMarker(e.target.value)}
                    placeholder="Type this into the provider chat, e.g. studio-probe-123" />
                </Field>
                <button disabled={!!busy || !marker.trim()} onClick={() => act("record", async () => {
                  setSession(await post("/studio/sessions/" + session.id + "/record/start", { promptMarker: marker }));
                })}><MousePointerClick size={14} /> Start recording</button>
              </>}
              {status === "RECORDING" && (
                <button disabled={!!busy} onClick={() => act("stop", async () => {
                  setSession(await post("/studio/sessions/" + session.id + "/record/stop"));
                })}><Square size={14} /> Stop recording</button>
              )}
              {status === "REVIEW" && !inferred && (
                <button className="primary" disabled={!!busy} onClick={() => act("infer", async () => {
                  const result = await post("/studio/sessions/" + session.id + "/infer", { promptMarker: marker });
                  setInferred(result);
                  setConfig(result);
                })}><Wand2 size={15} /> Infer connector</button>
              )}
              {status !== "VALIDATED" && (
                <button disabled={!!busy} onClick={() => act("cancel", async () => {
                  setSession(await post("/studio/sessions/" + session.id + "/cancel"));
                })}>Cancel</button>
              )}
            </div>

            {captures.length > 0 && (
              <div className="capture-workspace">
              <div className="capture-filters" aria-label="Captured request filters">
                <label><span>Search</span><input value={captureQuery} placeholder="Filter by host or path" onChange={event => setCaptureQuery(event.target.value)} /></label>
                <label><span>Method</span><select value={captureMethod} onChange={event => setCaptureMethod(event.target.value)}>
                  <option value="">All methods</option>{captureMethods.map(method => <option key={method}>{method}</option>)}
                </select></label>
                <label><span>Status</span><select value={captureStatus} onChange={event => setCaptureStatus(event.target.value)}>
                  <option value="">All statuses</option>{captureStatuses.map(statusValue => <option key={statusValue}>{statusValue}</option>)}
                </select></label>
                <span className="muted">{filteredCaptures.length}/{captures.length} requests</span>
              </div>
              <table className="capture-table">
                <thead><tr><th>Method</th><th>Host / path</th><th>Status</th><th>Type</th></tr></thead>
                <tbody>
                  {filteredCaptures.map((capture, index) => (
                    <tr key={index} onClick={() => setExpanded(expanded === index ? undefined : index)}>
                      <td><code>{capture.method}</code></td>
                      <td>
                        {capture.url}
                        {expanded === index && <pre className="code output">{pretty({ body: capture.body, response: capture.responsePreview?.slice(0, 2000) })}</pre>}
                      </td>
                      <td><Badge tone={capture.status >= 400 ? "bad" : "good"}>{capture.status}</Badge></td>
                      <td>{capture.contentType}{capture.sse ? " · SSE" : ""}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
              {!filteredCaptures.length && <div className="empty"><p>No captured requests match the active filters.</p></div>}
              </div>
            )}
            {session.actions?.length > 0 && (
              <ul className="action-list">
                {session.actions.map((action, index) => (
                  <li key={index}>{action.description} {action.locator && <code>{action.locator}</code>}
                    {action.valueLength != null && <span className="muted"> ({action.valueLength} chars)</span>}</li>
                ))}
              </ul>
            )}

            {inferred?.evidence && (
              <InferenceReview inferred={inferred} config={config || inferred}
                environments={environments}
                onChange={(_, next) => setExtras(next)} />
            )}
            {config && <ConnectorReview config={config} onChange={setConfig}
              onValidate={() => act("validate", async () => {
                await post("/studio/sessions/" + session.id + "/validate", {
                  config,
                  confirmedFields: extras.confirmedFields,
                  authorizedOperations: extras.authorizedOperations,
                  environmentId: extras.environmentId,
                });
                setSession(await request("/studio/sessions/" + session.id));
                setNotice("Connector validated — it is now available in AI chat providers.");
              })} busy={busy} />}
          </>}
          {!session && config && <>
            {inferred?.evidence && (
              <InferenceReview inferred={inferred} config={config}
                environments={environments}
                onChange={(_, next) => setExtras(next)} />
            )}
            <ConnectorReview config={config} onChange={setConfig}
              onValidate={() => act("validate", async () => {
                setError("Validation executes against the provider inside a pairing session — open the controlled browser first.");
              })} busy={busy} />
          </>}
        </Panel>

        {isConnector && <>
          <VersionsPanel connection={connection} />
          <BrowserUiOperations connection={connection} />
          <CodegenPanel connection={connection} githubConnections={githubConnections}
            act={act} busy={busy} />
        </>}
        <BrowserDiagnostics />
      </div>
      <aside className="studio-timeline">
        <Panel title="Activity" action={<Badge tone="blue"><Activity size={13} /> {timeline.length}</Badge>}>
          {timelineLoading ? (
            <div aria-label="Loading activity">
              <Skeleton style={{ height: 56 }} />
              <Skeleton style={{ height: 56, marginTop: 8 }} />
              <Skeleton style={{ height: 56, marginTop: 8 }} />
            </div>
          ) : (
            <ol className="timeline">
              {timeline.map(event => (
                <li key={event.id} className={"tone-" + (EVENT_TONES[event.type] || "blue")}>
                  <Badge tone={EVENT_TONES[event.type] || "blue"}>{event.type.replace(/_/g, " ")}</Badge>
                  <span>{event.message}</span>
                  <time title={event.created_at}>{timeAgo(event.created_at)}</time>
                </li>
              ))}
              {!timeline.length && (
                <li className="tone-blue">
                  <strong>No activity yet</strong>
                  <span className="muted">Open the browser and sign in to start pairing — pairing and recording events will appear here.</span>
                </li>
              )}
            </ol>
          )}
        </Panel>
      </aside>
      {error && <p role="alert" className="error">{error}</p>}
    </div>
  );
}

function ConnectorReview({ config, onChange, onValidate, busy }: {
  config: Row; onChange: (next: Row) => void; onValidate: () => void; busy: string;
}) {
  const set = (key: string, value: unknown) => onChange({ ...config, [key]: value });
  const template = typeof config.aiRequestTemplate === "string"
    ? config.aiRequestTemplate : pretty(config.aiRequestTemplate || {});
  const steps = typeof config.steps === "string" ? config.steps : pretty(config.steps || []);
  return (
    <div className="ai-review-detail connector-review">
      <strong>Review the inferred connector</strong>
      <p className="section-label">STEP 1 · REQUEST</p>
      <div className="toolbar">
        <Field label="Request path"><input value={config.chatPath || ""} onChange={e => set("chatPath", e.target.value)} /></Field>
        <Field label="Method"><select value={config.aiMethod || "POST"} onChange={e => set("aiMethod", e.target.value)}>
          <option>POST</option><option>GET</option>
        </select></Field>
        <Field label="Response format"><select value={config.aiResponseFormat || "json"} onChange={e => set("aiResponseFormat", e.target.value)}>
          <option value="json">JSON</option><option value="sse">SSE</option>
        </select></Field>
        <Field label="Response pointer"><input value={config.aiResponsePointer || ""} onChange={e => set("aiResponsePointer", e.target.value)} placeholder="/choices/0/delta/content" /></Field>
        <Field label="Replay mode"><select value={config.replayMode || "http"} onChange={e => set("replayMode", e.target.value)}>
          <option value="http">HTTP</option><option value="browser">Browser</option>
        </select></Field>
      </div>
      <p className="section-label">STEP 2 · TEMPLATES &amp; STEPS</p>
      <Field label="Request template ({{prompt}} and {{conversationId}} placeholders)">
        <textarea rows={6} value={template} onChange={e => {
          try { set("aiRequestTemplate", JSON.parse(e.target.value)); }
          catch { set("aiRequestTemplate", e.target.value); }
        }} />
      </Field>
      <Field label="Steps (multi-request protocols)">
        <textarea rows={4} value={steps} onChange={e => {
          try { set("steps", JSON.parse(e.target.value)); }
          catch { set("steps", e.target.value); }
        }} />
      </Field>
      <button className="primary" disabled={!!busy} onClick={onValidate}><CheckCircle2 size={15} /> Validate & activate</button>
    </div>
  );
}
