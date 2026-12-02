import { useCallback, useEffect, useState } from "react";
import { RefreshCw } from "lucide-react";
import { request, type Row } from "./api";
import { Badge, Empty, Panel } from "./components";
import type { PageProps } from "./App";

const STATUS_LABELS: Record<string, { label: string; tone: string }> = {
  ok: { label: "OK", tone: "green" },
  warning: { label: "Needs attention", tone: "amber" },
  error: { label: "Blocked", tone: "red" },
};

/**
 * Network diagnostics: checkable state for the corporate network instead of
 * a paragraph of hints. Read-only view over GET /diagnostics/network, plus
 * the active policy modes from GET /policy/modes so the operator can see
 * both what is blocked and what the policy says in one place.
 */
export function NetworkDiagnostics({ setPage }: PageProps) {
  const [report, setReport] = useState<Row | null>(null);
  const [modes, setModes] = useState<Row | null>(null);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    setError("");
    try {
      const [diagnostics, policy] = await Promise.all([
        request("/diagnostics/network"),
        request("/policy/modes"),
      ]);
      setReport(diagnostics);
      setModes(policy);
    } catch (failure) {
      setError(String(failure));
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  async function refresh() {
    setBusy(true);
    setError("");
    try {
      await load();
    } catch (failure) {
      setError(String(failure));
    } finally {
      setBusy(false);
    }
  }

  const summary = report?.summary || {};
  const checks: Row[] = report?.checks || [];
  const activeModes: string[] = modes?.modes || [];
  const allModes: Row[] = modes?.allModes || [];

  return (
    <section aria-label="Network diagnostics">
      <Panel title="Network diagnostics" action={<Badge tone="blue">READ-ONLY</Badge>}>
        <p className="muted">
          Checkable state for this machine&apos;s corporate network: installed browser, proxy,
          corporate CA, Playwright download, and reachability of the providers the platform
          talks to. Each check says what to fix — nothing here changes network settings,
          disables TLS verification, or bypasses a proxy.
        </p>
        <div className="toolbar">
          <button disabled={busy} onClick={() => void refresh()}>
            <RefreshCw size={14} /> Run diagnostics again
          </button>
          <button onClick={() => setPage("Connection Health")}>Open Connection Health</button>
        </div>
        {report && (
          <p className="muted">
            {checks.length} check{checks.length === 1 ? "" : "s"} ·{" "}
            <strong>{summary.ok || 0} OK</strong> · {summary.warning || 0} need attention ·{" "}
            {summary.error || 0} blocked
            {report.generatedAt ? ` · checked ${new Date(report.generatedAt).toLocaleString()}` : ""}
          </p>
        )}
      </Panel>
      {error && (
        <p role="alert" className="error">
          {error}
        </p>
      )}
      {!report ? (
        <p className="muted">Running network diagnostics…</p>
      ) : !checks.length ? (
        <Empty text="No diagnostics checks returned. Run diagnostics again." />
      ) : (
        <div className="records">
          {checks.map((row) => {
            const info = STATUS_LABELS[row.status] || { label: row.status, tone: "neutral" };
            return (
              <div key={row.id} className="record">
                <strong>{row.label}</strong> <Badge tone={info.tone}>{info.label}</Badge>
                {row.detail && <p className="muted">{row.detail}</p>}
                {row.remediation && <p>{row.remediation}</p>}
              </div>
            );
          })}
        </div>
      )}
      <Panel title="Active policy modes">
        <p className="muted">
          Policy modes are startup configuration, not something this page can change. A mode
          that is enforced refuses the operation server-side with a plain-language reason.
        </p>
        {modes === null ? (
          <p className="muted">Loading policy modes…</p>
        ) : !allModes.length ? (
          <Empty text="No policy modes reported." />
        ) : activeModes.length === 0 ? (
          <p className="muted">
            No policy modes active — the platform runs unrestricted. The modes below can be
            enabled with the POLICY_MODES environment variable.
          </p>
        ) : (
          <div className="records">
            {allModes
              .filter((mode) => activeModes.includes(String(mode.mode)))
              .map((mode) => (
                <div key={mode.mode} className="record">
                  <strong>{mode.mode}</strong>{" "}
                  <Badge tone={mode.enforced ? "amber" : "blue"}>
                    {mode.enforced ? "Enforced" : "Defined for Phase 3"}
                  </Badge>
                  <p className="muted">{mode.description}</p>
                </div>
              ))}
          </div>
        )}
      </Panel>
    </section>
  );
}
