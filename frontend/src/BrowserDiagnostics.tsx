import { useCallback, useEffect, useState } from "react";
import { RefreshCw } from "lucide-react";
import { api } from "./monitoring-api";
import type { Row } from "./api";
import { Badge, Panel } from "./components";

/**
 * Browser compatibility diagnostics (§10, D16): checkable state for the
 * installed browsers instead of a paragraph of launch-failure hints.
 * Read-only view over GET /api/studio/browser/diagnostics, plus a
 * classify box that runs POST /api/studio/browser/diagnose over a pasted
 * launch-failure message.
 */
export function BrowserDiagnostics() {
  const [report, setReport] = useState<Row | null>(null);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [pastFailure, setPastFailure] = useState("");
  const [diagnosis, setDiagnosis] = useState<Row | null>(null);

  const load = useCallback(async () => {
    setError("");
    try {
      setReport(await api.browserDiagnostics());
    } catch (failure) {
      setError(String(failure));
    }
  }, []);

  useEffect(() => { void load(); }, [load]);

  async function refresh() {
    setBusy(true);
    try { await load(); } finally { setBusy(false); }
  }

  async function diagnose() {
    setError("");
    setDiagnosis(null);
    try {
      setDiagnosis(await api.diagnoseBrowserError(pastFailure));
    } catch (failure) {
      setError(String(failure));
    }
  }

  const checks: Row[] = report?.checks || [];
  const discovered: Row[] = report?.discoveredBrowsers || [];
  const channels: Row[] = report?.channels || [];

  return (
    <Panel title="Browser diagnostics" action={<Badge tone="purple">INSTALLED CHROME / EDGE</Badge>}>
      <div className="toolbar">
        <button onClick={refresh} disabled={busy}><RefreshCw size={13} /> {busy ? "Checking…" : "Re-check"}</button>
        <span className="muted">
          {report
            ? `Channel ${report.settings?.channel || "chrome"} · headless ${String(report.settings?.headless ?? true)} · download ${report.settings?.downloadSkipped ? "skipped (installed browser)" : "allowed"}`
            : "Loading browser settings…"}
        </span>
      </div>
      {error && <p role="alert" className="error">{error}</p>}
      {report && (
        <>
          <table className="capture-table">
            <thead><tr><th>Check</th><th>Status</th><th>Detail</th></tr></thead>
            <tbody>
              {checks.map(c => (
                <tr key={c.id}>
                  <td>{c.id}</td>
                  <td><Badge tone={c.status === "ok" ? "green" : "red"}>{c.status}</Badge></td>
                  <td>{c.detail}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <h4>Installed browsers discovered</h4>
          {discovered.length === 0 ? (
            <p className="muted">
              No installed Chrome, Edge or Chromium was found at the usual install paths.
              Set BROWSER_CHANNEL=chrome or msedge after installing one, or install the
              Playwright Chromium — the platform never downloads a browser on its own
              when an installed browser is configured.
            </p>
          ) : (
            <ul>
              {discovered.map(b => (
                <li key={b.channel}>
                  {b.displayName} — <code>{b.executablePath}</code>
                  {b.version ? ` (${b.version})` : ""}
                </li>
              ))}
            </ul>
          )}
          <p className="muted">
            Supported channels: {channels.map(c => c.channel).join(", ") || "chrome, msedge, chromium"}.
            {report.configuredExecutablePresent === false && (
              <> Configured executable problem: {report.configuredExecutableProblem}</>
            )}
            {report.configuredChannelProblem && (
              <> Configured channel problem: {report.configuredChannelProblem}</>
            )}
            {!report.policy?.browserAutomationAllowed && (
              <> Browser automation is currently forbidden by policy mode NO_BROWSER_AUTOMATION.</>
            )}
          </p>
        </>
      )}
      <h4>Classify a launch failure</h4>
      <p className="muted">
        Paste the error text of a failed browser launch to get its diagnostic code and remediation.
      </p>
      <textarea
        rows={3}
        value={pastFailure}
        onChange={e => setPastFailure(e.target.value)}
        placeholder="e.g. SELF_SIGNED_CERT_IN_CHAIN: self-signed certificate in certificate chain"
        aria-label="Launch failure text"
      />
      <div className="toolbar">
        <button onClick={diagnose} disabled={!pastFailure.trim()}>Classify failure</button>
      </div>
      {diagnosis && (
        <p>
          <Badge tone="amber">{diagnosis.code}</Badge> <strong>{diagnosis.title}</strong>
          <br />{diagnosis.remediation}
        </p>
      )}
    </Panel>
  );
}
