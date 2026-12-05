import { useEffect, useState } from "react";
import { request, type Row } from "./api";
import { Badge, Field, Panel } from "./components";

/** Per-user connection audit history (GET /api/audit/mine). Rendered inside
 *  PersonalConnections so it appears wherever connections are shown. */
export function AuditView() {
  const [rows, setRows] = useState<Row[]>([]);
  const [provider, setProvider] = useState("all");
  const [error, setError] = useState("");
  const [loaded, setLoaded] = useState(false);

  function load() {
    setLoaded(false);
    setError("");
    request("/audit/mine")
      .then(data => {
        setRows(Array.isArray(data) ? data : []);
        setLoaded(true);
      })
      .catch(failure => {
        setError(String(failure));
        setLoaded(true);
      });
  }

  useEffect(() => {
    load();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const providers = [...new Set(rows.map(row => row.provider).filter(Boolean))];
  const visible = provider === "all" ? rows : rows.filter(row => row.provider === provider);

  function formatTime(value: unknown) {
    if (!value) return "—";
    const date = new Date(String(value));
    return Number.isNaN(date.getTime()) ? String(value) : date.toLocaleString();
  }

  return (
    <Panel title="My audit history" action={<Badge tone="blue">PER-USER</Badge>}>
      <p className="muted">Connection events and searches recorded for your account only. Credentials are never stored here.</p>
      <div className="toolbar">
        <Field label="Provider"><select value={provider} onChange={e => setProvider(e.target.value)}>
          <option value="all">All providers</option>
          {providers.map(item => <option key={item} value={item}>{item}</option>)}
        </select></Field>
        <button disabled={!loaded} onClick={load}>Refresh</button>
      </div>
      {error && <p role="alert" className="error">{error}</p>}
      {!loaded ? <p className="muted">Loading…</p> : !visible.length ? (
        <p className="muted">No audit entries yet.</p>
      ) : (
        <div className="table-scroll">
          <table>
            <thead>
              <tr>
                <th>Time</th>
                <th>Action</th>
                <th>Provider</th>
                <th>Connection</th>
                <th>Outcome</th>
                <th>Detail</th>
              </tr>
            </thead>
            <tbody>
              {visible.map(row => <tr key={row.id}>
                <td>{formatTime(row.created_at)}</td>
                <td>{row.action || "—"}</td>
                <td>{row.provider || "—"}</td>
                <td>{row.connection_id || "—"}</td>
                <td>{row.outcome
                  ? <Badge tone={row.outcome === "SUCCESS" ? "green" : row.outcome === "FAILURE" ? "red" : "neutral"}>{row.outcome}</Badge>
                  : "—"}</td>
                <td>
                  {row.reason ? <span>{row.reason}</span> : null}
                  {row.query ? <span>{row.reason ? " · " : ""}Query: {row.query}{row.result_count != null ? ` (${row.result_count} result${row.result_count === 1 ? "" : "s"})` : ""}</span> : null}
                  {!row.reason && !row.query ? "—" : null}
                </td>
              </tr>)}
            </tbody>
          </table>
        </div>
      )}
    </Panel>
  );
}
