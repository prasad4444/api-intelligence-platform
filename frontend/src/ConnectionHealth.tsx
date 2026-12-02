import { useCallback, useEffect, useState } from "react";
import { RefreshCw } from "lucide-react";
import { post, request, type Row } from "./api";
import { Badge, Empty, Panel } from "./components";
import type { PageProps } from "./App";

const HEALTH_LABELS: Record<string, { label: string; tone: string }> = {
  healthy: { label: "Healthy", tone: "green" },
  attention: { label: "Needs attention", tone: "amber" },
  error: { label: "Error", tone: "red" },
  never_tested: { label: "Never tested", tone: "blue" },
  not_testable: { label: "Not testable", tone: "neutral" },
  disabled: { label: "Disabled", tone: "neutral" },
};

// §14 detailed connection states, for the per-row state note. The health
// badge says how urgent it is; the state says what is actually wrong
// (expired credential vs revoked permission vs unreachable host).
const STATE_LABELS: Record<string, string> = {
  NOT_CONFIGURED: "Not configured",
  CONFIGURING: "Configuring",
  AUTHENTICATION_REQUIRED: "Authentication required",
  CONNECTING: "Connecting",
  CONNECTED: "Connected",
  DEGRADED: "Degraded",
  SESSION_EXPIRED: "Session expired",
  NETWORK_UNAVAILABLE: "Network unavailable",
  PERMISSION_DENIED: "Permission denied",
  RATE_LIMITED: "Rate limited",
  SCHEMA_CHANGED: "Schema changed",
  RECORDING_REQUIRED: "Recording required",
  USER_ACTION_REQUIRED: "Action required",
  DISABLED: "Disabled",
  ERROR: "Error",
  // Legacy rows written before the §14 states.
  NOT_CONNECTED: "Not connected",
  RECONNECT_REQUIRED: "Session expired",
};

function relativeTime(iso: string): string {
  if (!iso) return "Never";
  const ms = Date.now() - new Date(iso).getTime();
  if (Number.isNaN(ms) || ms < 0) return new Date(iso).toLocaleString();
  const minutes = Math.floor(ms / 60000);
  if (minutes < 1) return "Just now";
  if (minutes < 60) return `${minutes} min ago`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours} h ago`;
  const days = Math.floor(hours / 24);
  if (days < 30) return `${days} d ago`;
  return new Date(iso).toLocaleString();
}

/**
 * Connection Health dashboard: one page for the live status of every
 * connection. Read-only view over GET /connections/health; Test and
 * Reconnect reuse the same endpoints as Connection Studio.
 */
export function ConnectionHealth({ setPage }: PageProps) {
  const [health, setHealth] = useState<Row | null>(null);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState("");
  const [reconnectId, setReconnectId] = useState("");
  const [credential, setCredential] = useState("");

  const load = useCallback(async () => {
    setError("");
    try {
      setHealth(await request("/connections/health"));
    } catch (failure) {
      setError(String(failure));
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  async function run(label: string, work: () => Promise<void>) {
    setBusy(label);
    setError("");
    try {
      await work();
      await load();
    } catch (failure) {
      setError(String(failure));
    } finally {
      setBusy("");
    }
  }

  const summary = health?.summary || {};
  const total = summary.total || 0;
  const rows: Row[] = health?.connections || [];
  const outlook = health?.outlook as Row | undefined;

  return (
    <section aria-label="Connection health">
      <Panel title="Connection health" action={<Badge tone="blue">READ-ONLY</Badge>}>
        <p className="muted">
          Live status of every connection, in one place. Testing and reconnecting reuse the same
          checks as Connection Studio — nothing here changes how connections work.
        </p>
        {outlook && (
          <p className={outlook.configured ? "muted" : "error"} role={outlook.configured ? undefined : "alert"}>
            Outlook Graph mail: {outlook.configured ? "configured" : "not configured"} —{" "}
            {outlook.detail}
          </p>
        )}
        <div className="toolbar">
          <button disabled={!!busy} onClick={() => void run("refresh", async () => {})}>
            <RefreshCw size={14} /> Refresh all
          </button>
          <button onClick={() => setPage("Connection Studio")}>Open Connection Studio</button>
        </div>
        {health && (
          <p className="muted">
            {total} connection{total === 1 ? "" : "s"} ·{" "}
            <strong>{summary.healthy || 0} healthy</strong> · {summary.attention || 0} need
            attention · {summary.error || 0} in error · {summary.neverTested || 0} never tested ·{" "}
            {summary.notTestable || 0} not testable
            {summary.disabled ? ` · ${summary.disabled} disabled` : ""}
          </p>
        )}
      </Panel>
      {error && (
        <p role="alert" className="error">
          {error}
        </p>
      )}
      {!health ? (
        <p className="muted">Loading connection health…</p>
      ) : !rows.length ? (
        <Empty text="No connections yet. Connect one in Connection Studio to see its health here." />
      ) : (
        <div className="records">
          {rows.map((row) => {
            const info = HEALTH_LABELS[row.health] || HEALTH_LABELS.not_testable;
            return (
              <div key={row.id} className="record">
                <strong>{row.name}</strong> · {row.provider} · {row.siteHost}{" "}
                <Badge tone={info.tone}>{info.label}</Badge>
                {row.state && row.state !== "CONNECTED" && (
                  <span className="muted">
                    State: {STATE_LABELS[row.state] || row.state}
                  </span>
                )}
                {row.verifiedIdentity && (
                  <span className="muted">{row.verifiedIdentity}</span>
                )}
                {row.provider === "github" && row.verifiedScopes && (
                  <span className="muted">
                    Scopes:{" "}
                    {Array.isArray(row.verifiedScopes)
                      ? row.verifiedScopes.join(", ")
                      : String(row.verifiedScopes)}
                  </span>
                )}
                <span className="muted">
                  Last tested {relativeTime(row.lastTestedAt)}
                  {row.lastTestedStatus ? ` · ${row.lastTestedStatus}` : ""}
                </span>
                {row.lastError && <p className="error">{row.lastError}</p>}
                {row.suggestion && <p className="muted">{row.suggestion}</p>}
                <div className="toolbar">
                  <button
                    disabled={!!busy}
                    onClick={() =>
                      void run("test:" + row.id, async () => {
                        await post("/connections/" + row.id + "/test", {
                          confirmSyntheticPrompt: true,
                        });
                      })
                    }
                  >
                    Test
                  </button>
                  <button
                    disabled={!!busy}
                    onClick={() => {
                      setReconnectId(row.id);
                      setCredential("");
                    }}
                  >
                    Reconnect
                  </button>
                </div>
                {reconnectId === row.id && (
                  <div className="toolbar">
                    <label className="field">
                      <span>Fresh credential</span>
                      <input
                        type="password"
                        value={credential}
                        onChange={(e) => setCredential(e.target.value)}
                        placeholder="PAT or token"
                      />
                    </label>
                    <button
                      disabled={!!busy || !credential}
                      onClick={() =>
                        void run("reconnect:" + row.id, async () => {
                          await post("/connections/" + row.id + "/reconnect", {
                            credential,
                          });
                          setCredential("");
                          setReconnectId("");
                        })
                      }
                    >
                      Reconnect with this credential
                    </button>
                    <button
                      disabled={!!busy}
                      onClick={() => {
                        setReconnectId("");
                        setCredential("");
                      }}
                    >
                      Cancel
                    </button>
                  </div>
                )}
              </div>
            );
          })}
        </div>
      )}
    </section>
  );
}
