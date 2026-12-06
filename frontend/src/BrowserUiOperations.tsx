import { useEffect, useState } from "react";
import { Play, Plus } from "lucide-react";
import { api } from "./monitoring-api";
import type { Row } from "./api";
import { Badge, Field, JsonView, Panel } from "./components";

const KINDS = [
  "navigate", "wait", "locate", "enter", "click", "waitFor", "extract", "download",
  "requestUserInteraction",
];

const DEFAULT_STEPS = `[
  {"kind": "navigate", "url": ""},
  {"kind": "extract", "selector": "main", "outputName": "pageText"}
]`;

/**
 * Browser UI operations (§12): declarative navigate/wait/locate/enter/click/
 * wait/extract steps that drive a connector's web UI beyond replay — with
 * stable selectors, dry runs, timeouts, cancellation and execution history.
 *
 * Values the user types into fields are never persisted: the run record keeps
 * only a value length, so a password or token typed during a run cannot be
 * read back from history.
 */
export function BrowserUiOperations({ connection }: { connection: Row }) {
  const [operations, setOperations] = useState<Row[]>([]);
  const [runs, setRuns] = useState<Row[]>([]);
  const [selected, setSelected] = useState<Row | null>(null);
  const [name, setName] = useState("");
  const [description, setDescription] = useState("");
  const [steps, setSteps] = useState(DEFAULT_STEPS);
  const [dryRun, setDryRun] = useState(true);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [lastResult, setLastResult] = useState<Row | null>(null);

  const load = () =>
    api.uiOperations(connection.id).then(setOperations).catch(e => setError(String(e)));
  useEffect(() => { void load(); }, [connection.id]);
  useEffect(() => {
    if (selected) api.uiOperationRuns(selected.id).then(setRuns).catch(() => {});
  }, [selected]);

  async function save() {
    setError("");
    let parsed: unknown;
    try {
      parsed = JSON.parse(steps);
    } catch {
      setError("Steps are not valid JSON");
      return;
    }
    setBusy(true);
    try {
      const saved = await api.saveUiOperation({
        connectionId: connection.id, name, description, steps: parsed,
      });
      setSelected(saved);
      setName("");
      setDescription("");
      setSteps(DEFAULT_STEPS);
      await load();
    } catch (e) {
      setError(String(e));
    } finally {
      setBusy(false);
    }
  }

  async function run() {
    if (!selected) return;
    setError("");
    setLastResult(null);
    setBusy(true);
    try {
      const result = await api.runUiOperation(selected.id, { dryRun });
      setLastResult(result);
      setRuns(await api.uiOperationRuns(selected.id));
    } catch (e) {
      setError(String(e));
    } finally {
      setBusy(false);
    }
  }

  return (
    <Panel title="Browser UI operations" action={<Badge tone="purple">UI STEPS</Badge>}>
      <p className="muted">
        Declarative steps that drive the connector&apos;s web UI: navigate, wait, locate, enter,
        click, wait for a selector, extract text, or download a file. Selectors must be stable
        (role=, label=, text=, [data-testid=], #id) — XPath and page scripts are rejected.
        A dry run skips every mutating step and reports what it would do.
      </p>
      <div className="toolbar">
        <Field label="Operation name">
          <input value={name} onChange={e => setName(e.target.value)} placeholder="e.g. Export this month's report" />
        </Field>
        <Field label="Description">
          <input value={description} onChange={e => setDescription(e.target.value)} placeholder="What this operation does" />
        </Field>
      </div>
      <Field label={`Steps (JSON array of ${KINDS.join(", ")})`}>
        <textarea
          className="code tall"
          rows={8}
          value={steps}
          onChange={e => setSteps(e.target.value)}
          aria-label="UI operation steps"
        />
      </Field>
      <div className="toolbar">
        <button onClick={save} disabled={busy || !name.trim()}><Plus size={13} /> Save operation</button>
        <label><input type="checkbox" checked={dryRun} onChange={e => setDryRun(e.target.checked)} /> Dry run</label>
        <button onClick={run} disabled={busy || !selected}><Play size={13} /> Run selected{dryRun ? " (dry run)" : ""}</button>
      </div>
      {error && <p role="alert" className="error">{error}</p>}
      {lastResult && (
        <div className="operation-result">
          Run <code>{lastResult.id}</code>: <Badge tone={lastResult.status === "SUCCEEDED" ? "green" : lastResult.status === "WAITING_FOR_USER" ? "amber" : "red"}>{lastResult.status}</Badge>{" "}
          {lastResult.status === "WAITING_FOR_USER" && (
            <>The run is paused at a human step — it cannot resume; start a new run after completing the step in the browser.</>
          )}
          {lastResult.extracted && <JsonView value={lastResult.extracted} />}
          {lastResult.skipped && lastResult.skipped.length > 0 && (
            <span className="muted"> Skipped in dry run: {lastResult.skipped.join(", ")}.</span>
          )}
        </div>
      )}
      <table className="capture-table">
        <thead><tr><th>Operation</th><th>Steps</th><th></th></tr></thead>
        <tbody>
          {operations.map(op => (
            <tr key={op.id} className={selected?.id === op.id ? "selected" : ""}>
              <td>{op.name}{op.description ? <div className="muted">{op.description}</div> : null}</td>
              <td>{(op.steps || []).length} steps</td>
              <td className="row-actions">
                <button onClick={async () => {
                  setSelected(op);
                  setRuns(await api.uiOperationRuns(op.id).catch(() => []));
                }}>Select</button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      {selected && (
        <>
          <h4>Execution history — {selected.name}</h4>
          {runs.length === 0 ? (
            <p className="muted">No runs yet.</p>
          ) : (
            <table className="capture-table">
              <thead><tr><th>Run</th><th>Status</th><th>Started</th><th>Steps</th><th></th></tr></thead>
              <tbody>
                {runs.map(run => (
                  <tr key={run.id}>
                    <td><code>{run.id.slice(0, 8)}</code></td>
                    <td><Badge tone={run.status === "SUCCEEDED" ? "green" : run.status === "FAILED" ? "red" : "amber"}>{run.status}</Badge></td>
                    <td>{run.startedAt}</td>
                    <td>{(run.stepResults || []).length} steps</td>
                    <td className="row-actions">
                      {(run.status === "RUNNING" || run.status === "WAITING_FOR_USER") && (
                        <button onClick={() => api.cancelUiRun(run.id).then(() => api.uiOperationRuns(selected.id).then(setRuns))}>Cancel</button>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </>
      )}
    </Panel>
  );
}
