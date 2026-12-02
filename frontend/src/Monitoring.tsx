import { useCallback, useEffect, useRef, useState } from "react";
import {
  Download, FlaskConical, LayoutList, Maximize2, Play, Plus, RefreshCw, Search,
  Siren, SquareKanban, Table2, Workflow, X,
} from "lucide-react";
import { pretty, request, type Row } from "./api";
import { api, CHART_TYPES, CONDITION_TYPES, METRIC_CHOICES, PRESETS,
  type MetricRow, type Snapshot, type SplunkValidation } from "./monitoring-api";
import {
  Badge, EmptyState, ErrorState, Field, JsonView, PageHeader, Panel,
  SearchField, Skeleton, Stat, Tabs, VirtualList,
} from "./components";
import { ChartByType, MetricTable, WindowsView } from "./Charts";
import type { PageProps } from "./App";

const TABS = ["Reports", "Schedules", "Alerts", "Notifications", "Investigations", "Knowledge", "Ops"] as const;
type TabName = (typeof TABS)[number];

type Density = "compact" | "standard" | "comfortable";

function readDensity(): Density {
  try {
    const saved = localStorage.getItem("monitoring-density");
    if (saved === "compact" || saved === "standard" || saved === "comfortable") return saved;
  } catch { /* storage unavailable — fall through to the default */ }
  return "standard";
}

export function Monitoring({ data, setPage }: PageProps) {
  const [tab, setTab] = useState<TabName>("Reports");
  const [unread, setUnread] = useState(0);
  const connections = (data.connections || []);
  const splunk = connections.filter(c => c.provider === "splunk");
  // Global time range (§24): one comparison selector for the whole dashboard.
  // It drives the report designer's preset; the designer select stays in sync.
  const [preset, setPreset] = useState("LAST_1H");
  // Table density (§23): 32 / 40 / 48px rows. Local only — stored on this
  // device, not synced to the server.
  const [density, setDensity] = useState<Density>(readDensity);

  useEffect(() => {
    try { localStorage.setItem("monitoring-density", density); } catch { /* ignore */ }
  }, [density]);

  useEffect(() => {
    api.notifications().then(rows => setUnread(rows.filter((r: Row) => !r.readAt).length)).catch(() => {});
  }, []);

  return (
    <section aria-label="Monitoring" className={"density-" + density} data-density={density}>
      <PageHeader
        eyebrow="Operations Studio"
        title="Monitoring"
        description="Reports, schedules, alerts, notifications, investigations, knowledge, and ops — in one place."
        actions={unread > 0 ? (
          <button onClick={() => setTab("Notifications")}>
            <Badge tone="red">{unread} unread</Badge> Notifications
          </button>
        ) : undefined}
      />
      <div className="dashboard-toolbar" role="group" aria-label="Dashboard controls">
        <Field label="Time range / comparison"><select value={preset} aria-label="Global time range and comparison period"
          onChange={e => setPreset(e.target.value)}>
          {PRESETS.map(p => <option key={p.id} value={p.id}>{p.label}</option>)}
        </select></Field>
        <Field label="Table density"><select value={density} aria-label="Table density"
          title="Density is stored locally on this device — not synced"
          onChange={e => setDensity(e.target.value as Density)}>
          <option value="compact">Compact — 32px rows</option>
          <option value="standard">Standard — 40px rows</option>
          <option value="comfortable">Comfortable — 48px rows</option>
        </select></Field>
        <span className="muted">Density is stored locally on this device — not synced.</span>
      </div>
      <Tabs
        tabs={TABS.map(t => ({ id: t, label: t }))}
        active={tab}
        onChange={t => setTab(t as TabName)}
      />
      {tab === "Reports" && <ReportsTab splunk={splunk} preset={preset} onPresetChange={setPreset} />}
      {tab === "Schedules" && <SchedulesTab />}
      {tab === "Alerts" && <AlertsTab />}
      {tab === "Notifications" && <NotificationsTab onRead={() => setUnread(u => Math.max(0, u - 1))} />}
      {tab === "Investigations" && <InvestigationsTab connections={connections} />}
      {tab === "Knowledge" && <KnowledgeTab />}
      {tab === "Ops" && <OpsTab connections={connections} setPage={setPage} />}
    </section>
  );
}

function useAsync<T>(fn: () => Promise<T>, deps: unknown[] = []) {
  const [value, setValue] = useState<T | undefined>();
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(true);
  const reload = useCallback(() => {
    setLoading(true);
    setError("");
    fn()
      .then(v => { setValue(v); setLoading(false); })
      .catch(e => { setError(String(e)); setLoading(false); });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, deps);
  useEffect(reload, [reload]);
  return { value, error, loading, reload, setValue };
}

function ErrorNote({ error }: { error: string }) {
  return error ? <p role="alert" className="error">{error}</p> : null;
}

/** Loading placeholder for a table-sized area. */
function TableSkeleton() {
  return (
    <div aria-label="Loading" aria-busy="true">
      <Skeleton style={{ height: 18, marginBottom: 8 }} />
      <Skeleton style={{ height: 18, marginBottom: 8 }} />
      <Skeleton style={{ height: 18, width: "70%" }} />
    </div>
  );
}

// ---------------------------------------------------------------- Reports

function ReportsTab({ splunk, preset, onPresetChange }: {
  splunk: Row[]; preset?: string; onPresetChange?: (p: string) => void;
}) {
  const reports = useAsync(() => api.reports());
  const [def, setDef] = useState<Row>({
    name: "", connectionIds: [], templateId: "", savedSearch: "",
    filters: {}, metrics: ["requests", "error_rate"], charts: ["TABLE"],
    policy: { preset: "LAST_1H", mode: "ROLLING", zone: "UTC", bucketSeconds: 300,
      lagSeconds: 120, completedBucketsOnly: true, weeks: 1 },
  });
  const [templates, setTemplates] = useState<Row[]>([]);
  const [savedSearches, setSavedSearches] = useState<Row[]>([]);
  const [preview, setPreview] = useState<Snapshot>();
  const [snapshot, setSnapshot] = useState<Snapshot>();
  const [history, setHistory] = useState<Row[]>([]);
  const [busy, setBusy] = useState("");
  const [error, setError] = useState("");
  const [editing, setEditing] = useState<Row>();
  const [filter, setFilter] = useState("");
  // §24 dashboard: endpoint/metric filter, auto-refresh + status, full-screen.
  const [metricFilter, setMetricFilter] = useState("");
  const [autoRefresh, setAutoRefresh] = useState(false);
  const [lastUpdated, setLastUpdated] = useState("");
  const [expanded, setExpanded] = useState(false);

  // Global time-range selector (page toolbar) drives the designer preset.
  useEffect(() => {
    if (preset) setDef(d => (d.policy?.preset === preset ? d : { ...d, policy: { ...d.policy, preset } }));
  }, [preset]);

  function refreshNow() {
    reports.reload();
    setLastUpdated(new Date().toLocaleTimeString());
  }
  useEffect(() => {
    if (!autoRefresh) return;
    const id = window.setInterval(refreshNow, 60000);
    return () => window.clearInterval(id);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [autoRefresh]);

  useEffect(() => { api.splunkTemplates().then(setTemplates).catch(() => {}); }, []);
  useEffect(() => {
    const first = def.connectionIds?.[0];
    if (first) api.savedSearches(first).then(setSavedSearches).catch(() => setSavedSearches([]));
  }, [def.connectionIds?.join?.(",")]);

  function patchPolicy(key: string, value: unknown) {
    setDef(d => ({ ...d, policy: { ...d.policy, [key]: value } }));
  }
  function toggle(list: string[], value: string, apply: (next: string[]) => void) {
    apply(list.includes(value) ? list.filter(v => v !== value) : [...list, value]);
  }

  async function doPreview() {
    setBusy("preview"); setError("");
    try { setPreview(await api.previewReport(def)); }
    catch (e) { setError(String(e)); setPreview(undefined); }
    finally { setBusy(""); }
  }
  async function doSave() {
    setBusy("save"); setError("");
    try {
      const saved = await api.saveReport(def);
      setDef(d => ({ ...d, id: saved.id }));
      reports.reload();
    } catch (e) { setError(String(e)); }
    finally { setBusy(""); }
  }
  async function doRun(id: string) {
    setBusy("run" + id); setError("");
    try {
      await api.runReport(id);
      setHistory(await api.reportSnapshots(id));
    } catch (e) { setError(String(e)); }
    finally { setBusy(""); }
  }

  const metrics = (preview?.metrics || snapshot?.metrics || []) as MetricRow[];
  const shown = preview || snapshot;
  const savedReports = (reports.value || []).filter(r =>
    !filter.trim() || String(r.name || "").toLowerCase().includes(filter.trim().toLowerCase()));
  // Endpoint filter (§24): narrows the preview metrics by metric name.
  const filteredMetrics = metricFilter.trim()
    ? metrics.filter(m => String(m.label || m.name || m.metric || "")
        .toLowerCase().includes(metricFilter.trim().toLowerCase()))
    : metrics;

  // Drill-down (§24): load a saved report into the designer to inspect/edit it.
  function loadIntoDesigner(r: Row) {
    setDef(d => ({
      ...d, ...r,
      policy: { ...d.policy, ...(r.policy || {}) },
      metrics: r.metrics || d.metrics,
      charts: r.charts || d.charts,
      connectionIds: r.connectionIds || d.connectionIds,
    }));
    setPreview(undefined);
    setSnapshot(undefined);
  }

  return (
    <div className="studio-grid">
      <div className="studio-main">
        <Panel title="Report designer" action={<Badge tone="blue">HALF-OPEN WINDOWS</Badge>}>
          <div className="toolbar">
            <Field label="Name"><input value={def.name || ""} aria-label="Report name"
              onChange={e => setDef({ ...def, name: e.target.value })} placeholder="Service health" /></Field>
            <Field label="Splunk connection(s)">
              <select multiple size={Math.min(3, Math.max(1, splunk.length))}
                value={def.connectionIds || []}
                aria-label="Splunk connections"
                onChange={e => setDef({ ...def,
                  connectionIds: [...e.target.selectedOptions].map(o => o.value) })}>
                {splunk.map(c => <option key={c.id} value={c.id}>{c.name}</option>)}
              </select>
            </Field>
            <Field label="Template"><select value={def.templateId || ""} aria-label="Query template"
              onChange={e => setDef({ ...def, templateId: e.target.value })}>
              <option value="">None</option>
              {templates.map(t => <option key={t.id} value={t.id}>{t.name}</option>)}
            </select></Field>
            <Field label="Saved search"><select value={def.savedSearch || ""} aria-label="Saved search"
              onChange={e => setDef({ ...def, savedSearch: e.target.value })}>
              <option value="">None</option>
              {savedSearches.map(s => <option key={s.name} value={s.name}>{s.name}</option>)}
            </select></Field>
          </div>
          <div className="toolbar">
            <Field label="Preset"><select value={def.policy?.preset || "LAST_1H"} aria-label="Comparison preset"
              onChange={e => { patchPolicy("preset", e.target.value); onPresetChange?.(e.target.value); }}>
              {PRESETS.map(p => <option key={p.id} value={p.id}>{p.label}</option>)}
            </select></Field>
            <Field label="Mode"><select value={def.policy?.mode || "ROLLING"} aria-label="Window mode"
              onChange={e => patchPolicy("mode", e.target.value)}>
              <option value="ROLLING">Rolling</option><option value="CALENDAR">Calendar</option>
            </select></Field>
            <Field label="Timezone"><input value={def.policy?.zone || "UTC"} aria-label="Timezone"
              onChange={e => patchPolicy("zone", e.target.value)} placeholder="America/New_York" /></Field>
            <Field label="Bucket (s)"><input type="number" value={def.policy?.bucketSeconds ?? 300}
              aria-label="Bucket seconds"
              onChange={e => patchPolicy("bucketSeconds", Number(e.target.value))} /></Field>
            <Field label="Lag (s)"><input type="number" value={def.policy?.lagSeconds ?? 120}
              aria-label="Lag seconds"
              onChange={e => patchPolicy("lagSeconds", Number(e.target.value))} /></Field>
            {def.policy?.preset === "MULTI_WEEK" && (
              <Field label="Weeks"><input type="number" min={1} value={def.policy?.weeks ?? 1}
                aria-label="Baseline weeks"
                onChange={e => patchPolicy("weeks", Number(e.target.value))} /></Field>)}
            <Field label="Complete buckets">
              <input type="checkbox" checked={def.policy?.completedBucketsOnly !== false}
                aria-label="Completed buckets only"
                onChange={e => patchPolicy("completedBucketsOnly", e.target.checked)} />
            </Field>
          </div>
          <div className="toolbar">
            <Field label="Metrics">
              <span className="capability-chips">
                {METRIC_CHOICES.map(m => (
                  <button key={m} type="button" className="chip"
                    aria-pressed={(def.metrics || []).includes(m)}
                    onClick={() => toggle(def.metrics || [], m, next => setDef({ ...def, metrics: next }))}>
                    {m}
                  </button>
                ))}
              </span>
            </Field>
            <Field label="Charts">
              <span className="capability-chips">
                {CHART_TYPES.map(c => (
                  <button key={c} type="button" className="chip"
                    aria-pressed={(def.charts || []).includes(c)}
                    onClick={() => toggle(def.charts || [], c, next => setDef({ ...def, charts: next }))}>
                    {c}
                  </button>
                ))}
              </span>
            </Field>
          </div>
          <div className="toolbar">
            <button disabled={!!busy} onClick={() => void doPreview()}>
              {busy === "preview" ? "Evaluating…" : "Preview"}
            </button>
            <button className="primary" disabled={!!busy || !def.name || !(def.connectionIds || []).length}
              onClick={() => void doSave()}>
              {busy === "save" ? "Saving…" : "Save report"}
            </button>
          </div>
          <ErrorNote error={error || reports.error || ""} />
        </Panel>

        {preview && (
          <Panel title="Preview" action={<><Badge tone={preview.completeness === "COMPLETE" ? "green" : "amber"}>{preview.completeness || "—"}</Badge>
            <button onClick={() => setExpanded(true)}><Maximize2 size={14} /> Full screen</button></>}>
            <p className="chart-legend" aria-label="Chart legend">
              <span><span className="swatch" /> Current period — solid blue</span>
              <span><span className="swatch prev" /> Previous period — dashed slate</span>
              <span><span className="swatch anomaly" /> Anomaly — labeled amber/red</span>
              <span>Missing data — amber “missing” badge, never shown as 0</span>
            </p>
            <p className="muted">
              Missing data means no events arrived in the window — it is not the same
              as a measured 0. A measured 0 is shown as a number.
            </p>
            <div className="toolbar">
              <SearchField value={metricFilter} onChange={setMetricFilter} placeholder="Filter metrics by name" />
              {metricFilter.trim() && <span className="muted">{filteredMetrics.length} of {metrics.length} metrics</span>}
            </div>
            <WindowsView resolved={preview.resolvedWindows} />
            <MetricTable metrics={filteredMetrics} />
            {(def.charts || []).map((type: string) => <ChartByType key={type} type={type} snapshot={{ ...preview, metrics: filteredMetrics }} />)}
          </Panel>
        )}
        {expanded && preview && (
          <div className="modal-backdrop" onClick={() => setExpanded(false)}>
            <section className="modal" role="dialog" aria-modal="true" aria-label="Preview full screen" onClick={e => e.stopPropagation()}>
              <header><h2>Preview — full screen</h2><button onClick={() => setExpanded(false)} aria-label="Close"><X /></button></header>
              <p className="chart-legend" aria-label="Chart legend">
                <span><span className="swatch" /> Current period — solid blue</span>
                <span><span className="swatch prev" /> Previous period — dashed slate</span>
                <span><span className="swatch anomaly" /> Anomaly — labeled amber/red</span>
                <span>Missing data — amber “missing” badge, never shown as 0</span>
              </p>
              <WindowsView resolved={preview.resolvedWindows} />
              <MetricTable metrics={filteredMetrics} />
              {(def.charts || []).map((type: string) => <ChartByType key={type} type={type} snapshot={{ ...preview, metrics: filteredMetrics }} />)}
              <footer>
                <button onClick={() => setExpanded(false)}>Close</button>
              </footer>
            </section>
          </div>
        )}
        {snapshot && <SnapshotView snapshot={snapshot} onClose={() => setSnapshot(undefined)} />}

        <Panel title="Saved reports">
          <div className="toolbar">
            <SearchField value={filter} onChange={setFilter} placeholder="Filter reports by service or name" />
            <span className="muted">{savedReports.length} of {(reports.value || []).length} reports</span>
            <button onClick={refreshNow}><RefreshCw size={13} /> Refresh</button>
            <button aria-pressed={autoRefresh} title={autoRefresh ? "Auto-refresh on — reloads every 60 seconds" : "Auto-refresh off"}
              onClick={() => setAutoRefresh(a => !a)}>
              Auto-refresh {autoRefresh ? "on" : "off"}
            </button>
            <span className="muted" role="status">
              {lastUpdated ? "Updated " + lastUpdated : "Not refreshed yet"}{autoRefresh ? " · every 60s" : ""}
            </span>
          </div>
          {reports.loading ? <TableSkeleton />
          : reports.error ? (
            <ErrorState title="Could not load saved reports" detail={reports.error} retry={reports.reload} />
          ) : savedReports.length === 0 ? (
            <EmptyState
              title={(reports.value || []).length === 0 ? "No reports yet" : "No reports match that filter"}
              body={(reports.value || []).length === 0
                ? "Design and save a report above — pick a Splunk connection, a preset, and the metrics to compare."
                : "Try a different name, or clear the filter to see every saved report."}
            />
          ) : (
            <table className="data-table">
              <thead><tr><th>Name</th><th>Preset</th><th>Version</th><th></th></tr></thead>
              <tbody>
                {savedReports.map(r => (
                  <tr key={r.id}>
                    <td><button className="linkish" title="Load into designer" onClick={() => loadIntoDesigner(r)}>{r.name}</button></td>
                    <td><code>{r.policy?.preset}</code> {r.policy?.mode === "CALENDAR" ? "calendar" : "rolling"}</td>
                    <td className="num">v{r.revision || r.version || 1}</td>
                    <td className="row-actions">
                      <button onClick={() => setEditing(r)}>Edit</button>
                      <button disabled={busy === "run" + r.id} onClick={async () => {
                        await doRun(r.id);
                      }}><Play size={13} /> Run now</button>
                      <button onClick={async () => setHistory(await api.reportSnapshots(r.id).catch(() => []))}>
                        <LayoutList size={13} /> Snapshots</button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          {editing && (
            <ReportEditor report={editing} onClose={() => setEditing(undefined)} onSaved={() => {
              setEditing(undefined); reports.reload();
            }} />
          )}
          {history.length > 0 && (
            <>
              <h4>Snapshot history</h4>
              <table className="data-table">
                <thead><tr><th>Evaluated</th><th>Version</th><th>Completeness</th><th></th></tr></thead>
                <tbody>
                  {history.map(s => (
                    <tr key={s.id}>
                      <td>{s.evaluated_at || s.evaluatedAt || s.created_at}</td>
                      <td className="num">v{s.report_version || s.reportVersion}</td>
                      <td><Badge tone={s.completeness === "COMPLETE" ? "green" : "amber"}>{s.completeness}</Badge></td>
                      <td className="row-actions">
                        <button onClick={async () => setSnapshot(await api.snapshot(s.id))}>Open</button>
                        <a href={"/api/reports/snapshots/" + s.id + ".csv"} download><Download size={13} /> CSV</a>
                        <a href={"/api/reports/snapshots/" + s.id + ".pdf"} download><Download size={13} /> PDF</a>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </>
          )}
        </Panel>
      </div>
      <aside className="studio-timeline">
        <SplunkTemplates />
      </aside>
    </div>
  );
}

function SplunkTemplates() {
  const templates = useAsync(() => api.splunkTemplates());
  const [form, setForm] = useState<Row>({ name: "", spl: "", connectionId: "" });
  const [error, setError] = useState("");
  return (
    <Panel title="Query templates">
      <Field label="Name"><input value={form.name} aria-label="Template name"
        onChange={e => setForm({ ...form, name: e.target.value })} /></Field>
      <Field label="SPL (&#123;&#123;param&#125;&#125; placeholders)">
        <textarea rows={3} value={form.spl} aria-label="SPL template"
          onChange={e => setForm({ ...form, spl: e.target.value })}
          placeholder="search index={{index}} status>={{status}} | stats count" />
      </Field>
      <button onClick={async () => {
        setError("");
        try { await api.saveSplunkTemplate(form); templates.reload(); setForm({ name: "", spl: "" }); }
        catch (e) { setError(String(e)); }
      }}><Plus size={13} /> Save template</button>
      <ErrorNote error={error} />
      {templates.loading ? <TableSkeleton />
      : templates.error ? (
        <ErrorState title="Could not load templates" detail={templates.error} retry={templates.reload} />
      ) : (templates.value || []).length === 0 ? (
        <EmptyState title="No query templates" body="Save a reusable SPL template above and it will appear here." />
      ) : (
        <ul className="action-list">
          {(templates.value || []).map(t => (
            <li key={t.id}>{t.name} <code>{t.spl}</code>
              <button className="icon-button" aria-label="Delete template"
                onClick={() => void api.deleteSplunkTemplate(t.id).then(templates.reload)}><X size={13} /></button>
            </li>
          ))}
        </ul>
      )}
    </Panel>
  );
}

function ReportEditor({ report, onClose, onSaved }: {
  report: Row; onClose: () => void; onSaved: () => void;
}) {
  const [text, setText] = useState(pretty(report));
  const [error, setError] = useState("");
  return (
    <div className="modal-backdrop" onClick={onClose}>
      <section className="modal" role="dialog" aria-label="Edit report" onClick={e => e.stopPropagation()}>
        <header><h2>Edit report</h2><button onClick={onClose} aria-label="Close"><X /></button></header>
        <textarea className="code tall" value={text} aria-label="Report JSON" onChange={e => setText(e.target.value)} />
        {error && <p role="alert" className="error">{error}</p>}
        <footer>
          <button onClick={onClose}>Cancel</button>
          <button className="primary" onClick={async () => {
            try { await api.saveReport(JSON.parse(text)); onSaved(); }
            catch (e) { setError(String(e)); }
          }}>Save</button>
        </footer>
      </section>
    </div>
  );
}

export function SnapshotView({ snapshot, onClose }: { snapshot: Snapshot; onClose?: () => void }) {
  return (
    <Panel title={"Snapshot " + snapshot.id?.slice(0, 8)}
      action={<Badge tone={snapshot.completeness === "COMPLETE" ? "green" : "amber"}>
        {snapshot.completeness || "—"} · immutable v{snapshot.reportVersion}
      </Badge>}>
      <div className="studio-facts">
        <span><b>Evaluated</b> {snapshot.evaluatedAt}</span>
        <span><b>Planned</b> {snapshot.plannedAt}</span>
        {snapshot.freshness?.currentLatest && <span><b>Latest event</b> {String(snapshot.freshness.currentLatest)}</span>}
      </div>
      <div className="toolbar">
        <a href={"/api/reports/snapshots/" + snapshot.id + ".csv"} download><Download size={13} /> Export CSV</a>
        <a href={"/api/reports/snapshots/" + snapshot.id + ".pdf"} download><Download size={13} /> Export PDF</a>
      </div>
      <WindowsView resolved={snapshot.resolvedWindows} />
      <MetricTable metrics={(snapshot.metrics || []) as MetricRow[]} />
      {(snapshot.errors || []).length > 0 && <JsonView value={snapshot.errors} />}
      {snapshot.aiSummary && (
        <div className="ai-review-detail">
          <Badge tone="purple">AI-GENERATED — CITES [M#]</Badge>
          <p>{snapshot.aiSummary}</p>
        </div>
      )}
      {onClose && <button onClick={onClose}>Close</button>}
    </Panel>
  );
}

// ---------------------------------------------------------------- Schedules

function SchedulesTab() {
  const schedules = useAsync(() => api.schedules());
  const reports = useAsync(() => api.reports());
  const [form, setForm] = useState<Row>({ reportId: "", kind: "DAILY", expr: "09:00", zone: "UTC",
    missedPolicy: "RUN_ONCE", maxCatchup: 5, retryLimit: 3, backoffBaseS: 30, deadlineS: 600 });
  const [upcoming, setUpcoming] = useState<string[]>([]);
  const [runs, setRuns] = useState<Row[]>([]);
  const [error, setError] = useState("");
  const [filter, setFilter] = useState("");

  useEffect(() => {
    api.schedulePreview(form.kind, form.expr, form.zone).then(setUpcoming).catch(() => setUpcoming([]));
  }, [form.kind, form.expr, form.zone]);

  const list = schedules.value || [];
  const activeCount = list.filter(s => s.status === "ACTIVE").length;
  const shown = list.filter(s => {
    if (!filter.trim()) return true;
    const name = (reports.value || []).find(r => r.id === s.report_id || r.id === s.reportId)?.name || s.report_id || s.reportId;
    return String(name || "").toLowerCase().includes(filter.trim().toLowerCase());
  });

  return (
    <div className="studio-grid">
      <div className="studio-main">
        <div className="stat-grid">
          <Stat label="Schedules" value={String(list.length)} />
          <Stat label="Active" value={String(activeCount)} tone="green" />
          <Stat label="Paused / other" value={String(list.length - activeCount)} tone="amber" />
        </div>
        <Panel title="New schedule">
          <div className="toolbar">
            <Field label="Report"><select value={form.reportId} aria-label="Report"
              onChange={e => setForm({ ...form, reportId: e.target.value })}>
              <option value="">Choose a report</option>
              {(reports.value || []).map(r => <option key={r.id} value={r.id}>{r.name}</option>)}
            </select></Field>
            <Field label="Kind"><select value={form.kind} aria-label="Schedule kind"
              onChange={e => setForm({ ...form, kind: e.target.value })}>
              {["INTERVAL", "DAILY", "WEEKLY", "CRON"].map(k => <option key={k}>{k}</option>)}
            </select></Field>
            <Field label={form.kind === "CRON" ? "Cron expression" : form.kind === "INTERVAL" ? "Interval (e.g. PT30M)" : "Time (HH:mm)"}>
              <input value={form.expr} aria-label="Schedule expression"
                onChange={e => setForm({ ...form, expr: e.target.value })} />
            </Field>
            <Field label="Timezone"><input value={form.zone} aria-label="Schedule timezone"
              onChange={e => setForm({ ...form, zone: e.target.value })} /></Field>
            <Field label="Missed policy"><select value={form.missedPolicy} aria-label="Missed run policy"
              onChange={e => setForm({ ...form, missedPolicy: e.target.value })}>
              {["SKIP", "RUN_ONCE", "RUN_ALL_CAPPED"].map(v => <option key={v}>{v}</option>)}
            </select></Field>
            <Field label="Retries"><input type="number" value={form.retryLimit} aria-label="Retry limit"
              onChange={e => setForm({ ...form, retryLimit: Number(e.target.value) })} /></Field>
            <Field label="Backoff (s)"><input type="number" value={form.backoffBaseS} aria-label="Backoff base seconds"
              onChange={e => setForm({ ...form, backoffBaseS: Number(e.target.value) })} /></Field>
            <Field label="Deadline (s)"><input type="number" value={form.deadlineS} aria-label="Deadline seconds"
              onChange={e => setForm({ ...form, deadlineS: Number(e.target.value) })} /></Field>
          </div>
          {upcoming.length > 0 && (
            <p className="muted">Upcoming: {upcoming.slice(0, 5).join(" · ")}</p>
          )}
          <button className="primary" disabled={!form.reportId} onClick={async () => {
            setError("");
            try { await api.saveSchedule(form); schedules.reload(); }
            catch (e) { setError(String(e)); }
          }}><Plus size={14} /> Save schedule</button>
          <ErrorNote error={error} />
        </Panel>

        <Panel title="Schedules">
          <div className="toolbar">
            <SearchField value={filter} onChange={setFilter} placeholder="Filter schedules by report" />
            <span className="muted">{shown.length} of {list.length} schedules</span>
          </div>
          {schedules.loading ? <TableSkeleton />
          : schedules.error ? (
            <ErrorState title="Could not load schedules" detail={schedules.error} retry={schedules.reload} />
          ) : shown.length === 0 ? (
            <EmptyState
              title={list.length === 0 ? "No schedules yet" : "No schedules match that filter"}
              body={list.length === 0
                ? "Create a schedule above — pick a report, a kind, and when it should run."
                : "Try a different report name, or clear the filter to see every schedule."}
            />
          ) : (
            <table className="data-table">
              <thead><tr><th>Report</th><th>Kind</th><th>Expr</th><th>Status</th><th>Next run</th><th>Last success</th><th>Last error</th><th></th></tr></thead>
              <tbody>
                {shown.map(s => (
                  <tr key={s.id}>
                    <td>{(reports.value || []).find(r => r.id === s.report_id || r.id === s.reportId)?.name || s.report_id || s.reportId}</td>
                    <td>{s.kind}</td>
                    <td><code>{s.expr}</code> <small>{s.zone}</small></td>
                    <td><Badge tone={s.status === "ACTIVE" ? "green" : "amber"}>{s.status}</Badge></td>
                    <td>{s.next_run_at || s.nextRunAt}</td>
                    <td>{s.last_success_at || s.lastSuccessAt || "—"}</td>
                    <td className="error">{s.last_error || s.lastError || ""}</td>
                    <td className="row-actions">
                      {s.status === "ACTIVE"
                        ? <button onClick={() => api.pauseSchedule(s.id).then(schedules.reload)}>Pause</button>
                        : <button onClick={() => api.resumeSchedule(s.id).then(schedules.reload)}>Resume</button>}
                      <button onClick={() => api.runNow(s.id).then(schedules.reload)}><Play size={13} /> Run now</button>
                      <button onClick={async () => setRuns(await api.scheduleRuns(s.id))}><Table2 size={13} /> History</button>
                      <button onClick={() => { if (window.confirm("Delete schedule?")) api.deleteSchedule(s.id).then(schedules.reload); }}>Delete</button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          {runs.length > 0 && (
            <>
              <h4>Run history</h4>
              <table className="data-table">
                <thead><tr><th>Planned</th><th>Attempt</th><th>Status</th><th>Error</th><th></th></tr></thead>
                <tbody>
                  {runs.map(r => (
                    <tr key={r.id}>
                      <td>{r.planned_at || r.plannedAt}</td>
                      <td className="num">{r.attempt}</td>
                      <td><Badge tone={r.status === "SUCCEEDED" ? "green" : r.status === "DEAD" || r.status === "FAILED" ? "red" : "amber"}>{r.status}</Badge></td>
                      <td>{r.error}</td>
                      <td>{["QUEUED", "LEASED"].includes(r.status)
                        && <button onClick={() => api.cancelRun(r.id).then(() => api.scheduleRuns(r.schedule_id || r.scheduleId).then(setRuns))}>Cancel</button>}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </>
          )}
        </Panel>
      </div>
      <aside className="studio-timeline">
        <Panel title="How scheduling works">
          <p className="muted">In-process durable scheduler on SQLite leases. Runs only while the app is up;
            missed runs follow the policy on restart. Execution keys dedupe across instances.</p>
        </Panel>
      </aside>
    </div>
  );
}

// ---------------------------------------------------------------- Alerts

function AlertsTab() {
  const rules = useAsync(() => api.alertRules());
  const incidents = useAsync(() => api.incidents());
  const reports = useAsync(() => api.reports());
  const destinations = useAsync(() => api.destinations());
  const [rule, setRule] = useState<Row>({ name: "", reportId: "", metric: "error_rate", groupBy: "none",
    conditions: [{ type: "ABSOLUTE", metric: "error_rate", op: ">", value: 0.05 }],
    minSamples: 1, consecutive: 1, severity: "HIGH", cooldownMinutes: 60,
    notifyRecovery: true, destinations: [] });
  const [backtest, setBacktest] = useState<{ id: string; rows: Row[] }>();
  const [error, setError] = useState("");
  const [investigateId, setInvestigateId] = useState("");
  const [filter, setFilter] = useState("");

  function patchCond(index: number, key: string, value: unknown) {
    const conditions = (rule.conditions || []).map((c: Row, i: number) =>
      i === index ? { ...c, [key]: value } : c);
    setRule({ ...rule, conditions });
  }

  const ruleList = rules.value || [];
  const incidentList = incidents.value || [];
  const firing = incidentList.filter(i => i.state === "FIRING").length;
  const shownRules = ruleList.filter(r =>
    !filter.trim() || String(r.name || "").toLowerCase().includes(filter.trim().toLowerCase()));

  return (
    <div className="studio-grid">
      <div className="studio-main">
        <div className="stat-grid">
          <Stat label="Alert rules" value={String(ruleList.length)} />
          <Stat label="Open incidents" value={String(incidentList.filter(i => i.state !== "RESOLVED").length)} tone={firing > 0 ? "red" : "green"} />
          <Stat label="Firing now" value={String(firing)} tone={firing > 0 ? "red" : "green"} />
        </div>
        <Panel title="Rule builder">
          <div className="toolbar">
            <Field label="Name"><input value={rule.name} aria-label="Rule name"
              onChange={e => setRule({ ...rule, name: e.target.value })} /></Field>
            <Field label="Report"><select value={rule.reportId} aria-label="Report for rule"
              onChange={e => setRule({ ...rule, reportId: e.target.value })}>
              <option value="">Choose a report</option>
              {(reports.value || []).map(r => <option key={r.id} value={r.id}>{r.name}</option>)}
            </select></Field>
            <Field label="Metric"><input value={rule.metric} aria-label="Metric"
              onChange={e => setRule({ ...rule, metric: e.target.value })} /></Field>
            <Field label="Group by"><select value={rule.groupBy} aria-label="Group by"
              onChange={e => setRule({ ...rule, groupBy: e.target.value })}>
              {["none", "service", "environment"].map(v => <option key={v}>{v}</option>)}
            </select></Field>
            <Field label="Severity"><select value={rule.severity} aria-label="Severity"
              onChange={e => setRule({ ...rule, severity: e.target.value })}>
              {["LOW", "MEDIUM", "HIGH", "CRITICAL"].map(v => <option key={v}>{v}</option>)}
            </select></Field>
            <Field label="Consecutive"><input type="number" min={1} value={rule.consecutive}
              aria-label="Consecutive breaches"
              onChange={e => setRule({ ...rule, consecutive: Number(e.target.value) })} /></Field>
            <Field label="Min samples"><input type="number" min={1} value={rule.minSamples}
              aria-label="Minimum samples"
              onChange={e => setRule({ ...rule, minSamples: Number(e.target.value) })} /></Field>
            <Field label="Cooldown (min)"><input type="number" value={rule.cooldownMinutes}
              aria-label="Cooldown minutes"
              onChange={e => setRule({ ...rule, cooldownMinutes: Number(e.target.value) })} /></Field>
            <Field label="Recovery notify"><input type="checkbox" checked={!!rule.notifyRecovery}
              aria-label="Notify on recovery"
              onChange={e => setRule({ ...rule, notifyRecovery: e.target.checked })} /></Field>
          </div>
          <h4>Conditions (all must match)</h4>
          {(rule.conditions || []).map((c: Row, i: number) => (
            <div className="toolbar" key={i}>
              <Field label="Type"><select value={c.type} aria-label={"Condition type " + i}
                onChange={e => patchCond(i, "type", e.target.value)}>
                {CONDITION_TYPES.map(t => <option key={t}>{t}</option>)}
              </select></Field>
              <Field label="Metric"><input value={c.metric || ""} aria-label={"Condition metric " + i}
                onChange={e => patchCond(i, "metric", e.target.value)} /></Field>
              {["ABSOLUTE", "RATE_CHANGE", "BASELINE_DEVIATION"].includes(c.type) && <>
                <Field label="Op"><select value={c.op || ">"} aria-label={"Operator " + i}
                  onChange={e => patchCond(i, "op", e.target.value)}>
                  {[">", ">=", "<", "<=", "==", "!="].map(o => <option key={o}>{o}</option>)}
                </select></Field>
                <Field label="Value"><input type="number" step="any" value={c.value ?? ""}
                  aria-label={"Condition value " + i}
                  onChange={e => patchCond(i, "value", Number(e.target.value))} /></Field>
              </>}
              {c.type === "MISSING_TRAFFIC" && (
                <Field label="Min expected"><input type="number" value={c.minExpected ?? ""}
                  aria-label={"Min expected " + i}
                  onChange={e => patchCond(i, "minExpected", Number(e.target.value))} /></Field>)}
              <button className="icon-button" aria-label="Remove condition" onClick={() =>
                setRule({ ...rule, conditions: (rule.conditions || []).filter((_: Row, j: number) => j !== i) })}>
                <X size={14} /></button>
            </div>
          ))}
          <div className="toolbar">
            <button onClick={() => setRule({ ...rule,
              conditions: [...(rule.conditions || []), { type: "ABSOLUTE", metric: "requests", op: ">=", value: 200 }] })}>
              <Plus size={13} /> Add condition</button>
            <Field label="Destinations">
              <select multiple size={Math.min(3, Math.max(1, (destinations.value || []).length))}
                value={rule.destinations || []} aria-label="Alert destinations"
                onChange={e => setRule({ ...rule,
                  destinations: [...e.target.selectedOptions].map(o => o.value) })}>
                {(destinations.value || []).map(d =>
                  <option key={d.id} value={d.id}>{d.name || d.type}{d.enabled ? "" : " (disabled)"}</option>)}
              </select>
            </Field>
            <button className="primary" disabled={!rule.name || !rule.reportId} onClick={async () => {
              setError("");
              try { await api.saveAlertRule(rule); rules.reload(); }
              catch (e) { setError(String(e)); }
            }}>Save rule</button>
          </div>
          <ErrorNote error={error} />
        </Panel>

        <Panel title="Rules">
          <div className="toolbar">
            <SearchField value={filter} onChange={setFilter} placeholder="Filter rules by name" />
            <span className="muted">{shownRules.length} of {ruleList.length} rules</span>
          </div>
          {rules.loading ? <TableSkeleton />
          : rules.error ? (
            <ErrorState title="Could not load alert rules" detail={rules.error} retry={rules.reload} />
          ) : shownRules.length === 0 ? (
            <EmptyState
              title={ruleList.length === 0 ? "No alert rules yet" : "No rules match that filter"}
              body={ruleList.length === 0
                ? "Build a rule above — pick a report and a condition, and it will fire when the metric breaches it."
                : "Try a different name, or clear the filter to see every rule."}
            />
          ) : (
            <table className="data-table">
              <thead><tr><th>Name</th><th>Metric</th><th>Conditions</th><th>Severity</th><th></th></tr></thead>
              <tbody>
                {shownRules.map(r => (
                  <tr key={r.id}>
                    <td>{r.name}</td>
                    <td>{r.metric}</td>
                    <td><code>{(r.conditions || []).map((c: Row) => c.type + (c.op ? c.op + c.value : "")).join(" & ")}</code></td>
                    <td><Badge tone={r.severity === "CRITICAL" || r.severity === "HIGH" ? "red" : "amber"}>{r.severity}</Badge></td>
                    <td className="row-actions">
                      <button onClick={async () => setBacktest({ id: r.id, rows: await api.backtestRule(r.id).catch(() => []) })}>
                        <FlaskConical size={13} /> Backtest</button>
                      <button onClick={() => { if (window.confirm("Delete rule?")) api.deleteAlertRule(r.id).then(rules.reload); }}>Delete</button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          {backtest && (
            <>
              <h4>Backtest — evaluates stored snapshots, sends nothing</h4>
              {backtest.rows.length === 0 ? <p className="muted">No matching evaluations.</p> : (
                <table className="data-table">
                  <thead><tr><th>Snapshot</th><th>Entity</th><th>Result</th><th>Detail</th></tr></thead>
                  <tbody>
                    {backtest.rows.map((r, i) => (
                      <tr key={i}>
                        <td>{r.snapshotId || r.evaluatedAt}</td>
                        <td>{r.entityKey}</td>
                        <td><Badge tone={r.breach || r.fires ? "red" : "green"}>{r.breach || r.fires ? "BREACH" : "OK"}</Badge></td>
                        <td>{r.reason || r.value}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              )}
            </>
          )}
        </Panel>

        <Panel title="Incidents">
          {incidents.loading ? <TableSkeleton />
          : incidents.error ? (
            <ErrorState title="Could not load incidents" detail={incidents.error} retry={incidents.reload} />
          ) : incidentList.length === 0 ? (
            <EmptyState
              title="No incidents"
              body="Rules evaluate after each snapshot. When one fires, its incident will appear here."
            />
          ) : (
            <table className="data-table">
              <thead><tr><th>Entity</th><th>Kind</th><th>State</th><th>Episode</th><th>Opened</th><th></th></tr></thead>
              <tbody>
                {incidentList.map(i => (
                  <tr key={i.id}>
                    <td>{i.entity_key || i.entityKey}</td>
                    <td><Badge tone={i.kind === "MISSING_DATA" ? "amber" : "red"}>{i.kind}</Badge></td>
                    <td><Badge tone={i.state === "FIRING" ? "red" : i.state === "RESOLVED" ? "green" : "amber"}>{i.state}</Badge></td>
                    <td>{i.episode}</td>
                    <td>{i.opened_at || i.openedAt}</td>
                    <td className="row-actions">
                      <button onClick={async () => {
                        const inv = await api.createInvestigation({ incidentId: i.id });
                        setInvestigateId(inv.id);
                      }}><Siren size={13} /> Investigate in AI</button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          {investigateId && <p className="muted">Investigation {investigateId.slice(0, 8)} created — open the Investigations tab.</p>}
        </Panel>
      </div>
      <aside className="studio-timeline">
        <Panel title="Dedup model">
          <p className="muted">One notification per episode (rule · entity · episode). Cooldown applies after
            resolve; consecutive breaches required before firing; maintenance windows suppress.</p>
        </Panel>
      </aside>
    </div>
  );
}

// ---------------------------------------------------------------- Notifications

function NotificationsTab({ onRead }: { onRead?: () => void }) {
  const destinations = useAsync(() => api.destinations());
  const outbox = useAsync(() => api.outbox());
  const inbox = useAsync(() => api.notifications());
  const [dest, setDest] = useState<Row>({ type: "WEBHOOK", name: "", url: "", recipients: "" });
  const [previews, setPreviews] = useState<Record<string, Row>>({});
  const [error, setError] = useState("");

  const destList = destinations.value || [];
  const inboxList = inbox.value || [];
  const outboxList = outbox.value || [];
  const unreadCount = inboxList.filter((n: Row) => !(n.readAt || n.read_at)).length;

  return (
    <div className="studio-grid">
      <div className="studio-main">
        <div className="stat-grid">
          <Stat label="Unread" value={String(unreadCount)} tone={unreadCount > 0 ? "red" : "green"} />
          <Stat label="Destinations" value={String(destList.length)} />
          <Stat label="Enabled" value={String(destList.filter(d => d.enabled).length)} tone="green" />
          <Stat label="Deliveries" value={String(outboxList.length)} />
        </div>
        <Panel title="Destinations">
          <div className="toolbar">
            <Field label="Type"><select value={dest.type} aria-label="Destination type"
              onChange={e => setDest({ ...dest, type: e.target.value })}>
              {["IN_APP", "EMAIL", "SLACK", "TEAMS", "WEBHOOK"].map(t => <option key={t}>{t}</option>)}
            </select></Field>
            <Field label="Name"><input value={dest.name} aria-label="Destination name"
              onChange={e => setDest({ ...dest, name: e.target.value })} /></Field>
            {["WEBHOOK", "SLACK", "TEAMS"].includes(dest.type) && (
              <Field label="Webhook URL"><input value={dest.url} type="password" aria-label="Webhook URL"
                placeholder="Stored in the vault, never returned"
                onChange={e => setDest({ ...dest, url: e.target.value })} /></Field>)}
            {dest.type === "EMAIL" && (
              <Field label="Recipients"><input value={dest.recipients} aria-label="Email recipients"
                placeholder="comma-separated emails"
                onChange={e => setDest({ ...dest, recipients: e.target.value })} /></Field>)}
            <button className="primary" disabled={!dest.name} onClick={async () => {
              setError("");
              try {
                await api.saveDestination({ ...dest,
                  recipients: String(dest.recipients || "").split(",").map(s => s.trim()).filter(Boolean) });
                destinations.reload(); setDest({ type: dest.type, name: "", url: "", recipients: "" });
              } catch (e) { setError(String(e)); }
            }}><Plus size={13} /> Add destination</button>
          </div>
          <ErrorNote error={error} />
          {destinations.loading ? <TableSkeleton />
          : destinations.error ? (
            <ErrorState title="Could not load destinations" detail={destinations.error} retry={destinations.reload} />
          ) : destList.length === 0 ? (
            <EmptyState
              title="No destinations yet"
              body="Add a destination above — in-app, email, Slack, Teams, or a webhook — so alert notifications have somewhere to go."
            />
          ) : (
            <table className="data-table">
              <thead><tr><th>Name</th><th>Type</th><th>Enabled</th><th>Verified</th><th></th></tr></thead>
              <tbody>
                {destList.map(d => (
                  <tr key={d.id}>
                    <td>{d.name || d.id}</td>
                    <td>{d.type}{d.hasUrl ? " 🔒" : ""}</td>
                    <td><Badge tone={d.enabled ? "green" : "amber"}>{d.enabled ? "enabled" : "disabled"}</Badge></td>
                    <td>{d.verifiedAt || "—"}</td>
                    <td className="row-actions">
                      <button onClick={async () =>
                        setPreviews({ ...previews, [d.id]: await api.previewDestination(d.id).catch(e => ({ error: String(e) })) })}>
                        Preview</button>
                      {!d.enabled
                        ? <button disabled={!previews[d.id]} title="Preview first, then enable"
                            onClick={() => api.enableDestination(d.id).then(destinations.reload)}>Enable</button>
                        : <button onClick={() => api.disableDestination(d.id).then(destinations.reload)}>Disable</button>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          {Object.entries(previews).map(([id, p]) => (
            <div key={id} className="ai-review-detail">
              <strong>Payload preview</strong>
              {p.error ? <p className="error">{p.error}</p> : <JsonView value={p} />}
              <small className="muted">Enabling approves this destination's host for outbound delivery.</small>
            </div>
          ))}
        </Panel>

        <Panel title="Outbox delivery history">
          {outbox.loading ? <TableSkeleton />
          : outbox.error ? (
            <ErrorState title="Could not load delivery history" detail={outbox.error} retry={outbox.reload} />
          ) : outboxList.length === 0 ? (
            <EmptyState title="Nothing sent yet" body="Deliveries will appear here once an alert notification goes out." />
          ) : (
            <VirtualList
              items={outboxList}
              rowHeight={44}
              renderRow={o => (
                <div className="studio-facts">
                  <span>{o.created_at || o.createdAt}</span>
                  <span className="muted">{o.destination_type || o.type || o.destination_id}</span>
                  <Badge tone={o.status === "SENT" ? "green" : o.status === "DEAD" ? "red" : "amber"}>{o.status}</Badge>
                  <span className="muted">{o.attempts} attempts</span>
                  <span className="error">{o.last_error || o.lastError || ""}</span>
                </div>
              )}
            />
          )}
        </Panel>
      </div>
      <aside className="studio-timeline">
        <Panel title="In-app notifications">
          {inbox.loading ? <TableSkeleton />
          : inbox.error ? (
            <ErrorState title="Could not load notifications" detail={inbox.error} retry={inbox.reload} />
          ) : inboxList.length === 0 ? (
            <EmptyState title="No notifications" body="Alert notifications delivered in-app will show up here." />
          ) : (
            <ul className="action-list">
              {inboxList.map((n, i) => (
                <li key={n.id || i} className={n.readAt || n.read_at ? "" : "unread"}>
                  <b>{n.title}</b> <span>{n.body}</span>
                  <small className="muted">{n.created_at || n.createdAt}</small>
                  {!(n.readAt || n.read_at) && (
                    <button onClick={() => { api.markRead(String(n.id)).then(() => { inbox.reload(); onRead?.(); }); }}>Mark read</button>
                  )}
                </li>
              ))}
            </ul>
          )}
        </Panel>
      </aside>
    </div>
  );
}

// ---------------------------------------------------------------- Investigations

function InvestigationsTab({ connections }: { connections: Row[] }) {
  const list = useAsync(() => api.investigations());
  const [active, setActive] = useState<Row>();
  const [providers, setProviders] = useState<Row[]>([]);
  const [playbooks, setPlaybooks] = useState<Row[]>([]);
  const [filter, setFilter] = useState("");

  useEffect(() => {
    request("/chat/providers").then(setProviders).catch(() => {});
    api.playbooks().then(setPlaybooks).catch(() => {});
  }, []);

  const invList = list.value || [];
  const openCount = invList.filter(i => i.status !== "RESOLVED").length;
  const shown = invList.filter(i =>
    !filter.trim() || String(i.service || "").toLowerCase().includes(filter.trim().toLowerCase()));

  return (
    <div className="studio-grid">
      <div className="studio-main">
        <div className="stat-grid">
          <Stat label="Investigations" value={String(invList.length)} />
          <Stat label="Open" value={String(openCount)} tone={openCount > 0 ? "amber" : "green"} />
          <Stat label="Resolved" value={String(invList.length - openCount)} tone="green" />
        </div>
        <Panel title="Investigations"
          action={<button className="primary" onClick={async () => setActive(await api.createInvestigation({}))}><Plus size={13} /> New</button>}>
          <div className="toolbar">
            <SearchField value={filter} onChange={setFilter} placeholder="Filter investigations by service" />
            <span className="muted">{shown.length} of {invList.length} investigations</span>
          </div>
          {list.loading ? <TableSkeleton />
          : list.error ? (
            <ErrorState title="Could not load investigations" detail={list.error} retry={list.reload} />
          ) : shown.length === 0 ? (
            <EmptyState
              title={invList.length === 0 ? "No investigations" : "No investigations match that filter"}
              body={invList.length === 0
                ? "Open one from an incident or a snapshot, or start a blank one with New."
                : "Try a different service name, or clear the filter to see every investigation."}
            />
          ) : (
            <table className="data-table">
              <thead><tr><th>Service</th><th>Evidence</th><th>Status</th><th>Created</th><th></th></tr></thead>
              <tbody>
                {shown.map(i => (
                  <tr key={i.id}>
                    <td>{i.service || "—"}</td>
                    <td>{(i.evidence || []).length} items · {i.evidenceBytes}B</td>
                    <td><Badge tone={i.status === "RESOLVED" ? "green" : "amber"}>{i.status}</Badge></td>
                    <td>{i.createdAt}</td>
                    <td><button onClick={async () => setActive(await api.investigation(i.id))}>Open</button></td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </Panel>
        {active && (
          <InvestigationView investigation={active} providers={providers}
            playbooks={playbooks} onReload={async () => {
              const fresh = await api.investigation(active.id);
              setActive(fresh); list.reload();
            }} onClose={() => setActive(undefined)} />
        )}
      </div>
      <aside className="studio-timeline">
        <Panel title="Evidence protocol">
          <p className="muted">Evidence is bounded and redacted. The AI must answer in
            Observations / Possible causes / Verification steps and cite [E#];
            uncited claims are flagged after send.</p>
        </Panel>
      </aside>
    </div>
  );
}

function InvestigationView({ investigation, providers, playbooks, onReload, onClose }: {
  investigation: Row; providers: Row[]; playbooks: Row[];
  onReload: () => Promise<void>; onClose: () => void;
}) {
  const inv = investigation;
  const [connectionId, setConnectionId] = useState(providers[0]?.connectionId || "");
  const [preview, setPreview] = useState<Row>();
  const [streamText, setStreamText] = useState("");
  const [streamDone, setStreamDone] = useState(false);
  const [jiraProposal, setJiraProposal] = useState<Row>();
  const [resolution, setResolution] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState("");
  const abort = useRef<AbortController | undefined>(undefined);
  const evidence: Row[] = inv.evidence || [];
  const check = inv.citationCheck;

  async function doSend() {
    setError(""); setStreamText(""); setStreamDone(false);
    const controller = new AbortController();
    abort.current = controller;
    try {
      const { streamSse } = await import("./api");
      await streamSse("/investigations/" + inv.id + "/send", {
        connectionId, confirmationId: preview?.confirmationId,
      }, controller.signal, event => {
        if (event.type === "delta") setStreamText(t => t + event.data.text);
        if (event.type === "error") setError(event.data.message);
      });
      setStreamDone(true);
      await onReload();
    } catch (e) { setError(String(e)); }
  }

  const cited = (text: string) => text.split(/(\[E\d+\])/g).map((part, i) =>
    /^\[E\d+\]$/.test(part)
      ? <button key={i} className="cite" title={evidence.find(e => e.id === part.slice(1, -1))?.summary || part}>{part}</button>
      : <span key={i}>{part}</span>);

  return (
    <Panel title={"Investigation " + inv.id.slice(0, 8)}
      action={<Badge tone={inv.status === "RESOLVED" ? "green" : "amber"}>{inv.status || "OPEN"}</Badge>}>
      <h4>Evidence ({evidence.length})</h4>
      {evidence.length === 0 ? (
        <EmptyState title="No evidence attached" body="Evidence is collected when the investigation is created from an incident or snapshot." />
      ) : (
        <table className="data-table">
          <thead><tr><th>Id</th><th>Type</th><th>Summary</th></tr></thead>
          <tbody>
            {evidence.map(e => (
              <tr key={e.id}>
                <td><Badge tone="purple">{e.id}</Badge></td>
                <td>{e.type}{e.stale ? " ⚠stale" : ""}</td>
                <td>{e.summary}<details><summary>data</summary><JsonView value={e.data} /></details></td>
              </tr>
            ))}
          </tbody>
        </table>
      )}

      {playbooks.length > 0 && (
        <div className="toolbar">
          <Field label="Run playbook"><select id="pb" aria-label="Run playbook" defaultValue="">
            <option value="">Choose…</option>
            {playbooks.map(p => <option key={p.id} value={p.id}>{p.name}</option>)}
          </select></Field>
          <button disabled={busy === "playbook"} onClick={async () => {
            const el = document.getElementById("pb") as HTMLSelectElement;
            if (!el?.value) return;
            setBusy("playbook");
            try { await api.runPlaybook(inv.id, el.value); await onReload(); }
            catch (e) { setError(String(e)); }
            finally { setBusy(""); }
          }}><Workflow size={13} /> Run</button>
        </div>
      )}

      <h4>AI analysis</h4>
      <div className="toolbar">
        <Field label="AI provider"><select value={connectionId} aria-label="Investigation provider"
          onChange={e => setConnectionId(e.target.value)}>
          {providers.map(p => <option key={p.connectionId} value={p.connectionId}>{p.name} · {p.host}</option>)}
        </select></Field>
        <button disabled={!!busy || !connectionId} onClick={async () => {
          setBusy("preview"); setError("");
          try { setPreview(await api.previewInvestigation(inv.id, connectionId)); }
          catch (e) { setError(String(e)); }
          finally { setBusy(""); }
        }}>Preview context</button>
      </div>
      {preview && (
        <div className="ai-review-detail chat-confirm" role="dialog" aria-label="Confirm investigation send">
          <strong>Send {preview.evidenceCount} evidence items to {preview.destination || preview.provider}?</strong>
          <pre className="code output">{preview.prompt}</pre>
          <div className="toolbar">
            <button className="primary" onClick={() => void doSend()}>Confirm and send</button>
            <button onClick={() => setPreview(undefined)}>Cancel</button>
          </div>
        </div>
      )}
      {(streamText || streamDone) && (
        <div className="ai-review-detail">
          <strong>Analysis</strong>
          <p>{cited(streamText)}</p>
        </div>
      )}
      {check && (
        <div className={"notice " + (check.ok ? "" : "error")}>
          {check.ok
            ? "Citation check passed — every claim cites existing evidence."
            : <>
                {(check.unknownCitations || []).length > 0 &&
                  <p>Unknown citations: {check.unknownCitations.join(", ")}</p>}
                {(check.uncitedObservationSentences || []).length > 0 &&
                  <p>Uncited observation sentences: {check.uncitedObservationSentences.join(" · ")}</p>}
              </>}
        </div>
      )}
      <ErrorNote error={error} />

      <div className="toolbar">
        <button disabled={!!busy} onClick={async () => {
          setBusy("jira"); setError("");
          try { setJiraProposal(await api.jiraDraft(inv.id, {})); }
          catch (e) { setError(String(e)); }
          finally { setBusy(""); }
        }}><SquareKanban size={14} /> Draft Jira incident</button>
        <Field label="Resolution"><input value={resolution} aria-label="Resolution"
          onChange={e => setResolution(e.target.value)} placeholder="What fixed it — saved to knowledge" /></Field>
        <button disabled={!resolution.trim()} onClick={async () => {
          try { await api.resolveInvestigation(inv.id, resolution); await onReload(); }
          catch (e) { setError(String(e)); }
        }}>Mark resolved</button>
        <button onClick={onClose}>Close</button>
      </div>
      {jiraProposal && (
        <div className="ai-review-detail">
          <strong>Jira draft — pending approval</strong>
          <p className="muted">Proposal {jiraProposal.id} ({jiraProposal.status}) created through the reviewed
            write workflow — approve it under the integrations/events approvals before it executes.</p>
          <JsonView value={jiraProposal.action?.body?.fields || jiraProposal.action} />
        </div>
      )}
    </Panel>
  );
}

// ---------------------------------------------------------------- Knowledge

export function KnowledgeTab({ initialQuery = "", onOpenConversation }: {
  initialQuery?: string; onOpenConversation?: (id: string) => void;
}) {
  const [q, setQ] = useState(initialQuery);
  const [kinds, setKinds] = useState("");
  const [results, setResults] = useState<Row[]>();
  const [error, setError] = useState("");
  const [searching, setSearching] = useState(false);

  useEffect(() => { if (initialQuery) void search(); }, []);
  async function search() {
    setError("");
    setSearching(true);
    try { setResults(await api.knowledgeSearch(q, kinds)); }
    catch (e) { setError(String(e)); }
    finally { setSearching(false); }
  }

  const isPermissionError = /403|forbidden|permission|unauthori[sz]ed|access denied/i.test(error);

  return (
    <Panel title="Knowledge search" action={<Badge tone="blue">FTS5</Badge>}>
      <p className="muted">
        Search past reports, incident resolutions, investigations, and chat history.
        Only sources you have access to are shown.
      </p>
      <div className="toolbar">
        <Field label="Search"><input value={q} aria-label="Knowledge query"
          onChange={e => setQ(e.target.value)}
          onKeyDown={e => { if (e.key === "Enter") void search(); }}
          placeholder="error signature, service, resolution, chat history…" /></Field>
        <Field label="Kinds"><select value={kinds} aria-label="Knowledge kinds"
          onChange={e => setKinds(e.target.value)}>
          <option value="">All</option>
          {["REPORT_SUMMARY", "INCIDENT_RESOLUTION", "INVESTIGATION", "CHAT_MESSAGE"].map(k =>
            <option key={k} value={k}>{k.replace(/_/g, " ")}</option>)}
        </select></Field>
        <button className="primary" disabled={searching} onClick={() => void search()}>
          <Search size={14} /> {searching ? "Searching…" : "Search"}
        </button>
      </div>
      {error ? (
        isPermissionError ? (
          <ErrorState
            title="Some knowledge sources are not available to you"
            detail="Your account does not have access to one or more of the sources this search covers. Results from sources you can access are shown when available — ask an admin for access to the rest."
            retry={() => void search()}
          />
        ) : (
          <ErrorState title="Knowledge search failed" detail={error} retry={() => void search()} />
        )
      ) : searching ? (
        <TableSkeleton />
      ) : !results ? (
        <EmptyState
          title="Search the knowledge base"
          body="Type a query above — an error signature, a service name, or words from a past resolution — and pick a kind to narrow it down."
        />
      ) : results.length === 0 ? (
        <EmptyState
          title="No knowledge matched"
          body="Nothing matched that query. Try fewer words, a different kind, or check that you have access to the source connection the answer would come from."
        />
      ) : (
        <ul className="action-list">
          {results.map((r, i) => {
            const item = r.item || r;
            const refs = (item.sourceRefs || item.source_refs || []) as Row[];
            const chatRef = refs.find?.((s: Row) => s.type === "CHAT" || s.type === "CHAT_MESSAGE" || s.type === "CONVERSATION");
            const stale = r.stale || item.stale;
            return (
              <li key={item.id || i}>
                <div className="toolbar">
                  <Badge tone={item.kind === "CHAT_MESSAGE" ? "blue" : "purple"}>{String(item.kind || "").replace(/_/g, " ")}</Badge>
                  {stale
                    ? <Badge tone="amber">stale{r.reason ? " · " + r.reason : ""}</Badge>
                    : <Badge tone="green">fresh</Badge>}
                </div>
                <h3>
                  {chatRef && onOpenConversation
                    ? <button className="linkish" onClick={() => onOpenConversation(String(chatRef.id))}>{item.title}</button>
                    : item.title}
                </h3>
                {item.body && <p className="muted">{String(item.body).slice(0, 300)}</p>}
                {refs.length > 0 && (
                  <p className="muted">
                    Sources: {refs.map((s: Row) => s.type + ":" + String(s.id || "").slice(0, 8)).join(", ")}
                  </p>
                )}
              </li>
            );
          })}
        </ul>
      )}
    </Panel>
  );
}

// ---------------------------------------------------------------- Ops

function OpsTab({ connections, setPage }: { connections: Row[]; setPage?: (s: string) => void }) {
  const health = useAsync(() => api.connectorHealth());
  const catalog = useAsync(() => api.connectorCatalog());
  const limits = useAsync(() => api.costLimits());
  const playbooks = useAsync(() => api.playbooks());
  const [pb, setPb] = useState<Row>({ name: "", stepsText: "" });
  const [service, setService] = useState("");
  const [dash, setDash] = useState<Row>();
  const [corrId, setCorrId] = useState("");
  const [corr, setCorr] = useState<Row>();
  const [limit, setLimit] = useState<Row>({ scope: "user", targetId: "",
    limits: { maxWindowHours: "", maxConcurrentJobs: "", maxResults: "", retentionDays: "", aiContextBytes: "" } });
  const [error, setError] = useState("");

  // Dedupe (§6): Connection Health is the canonical health presentation.
  // Ops shows only a compact summary by state and links out — no competing table.
  const healthList = health.value || [];
  const okCount = healthList.filter(h => h.health === "OK").length;
  const attentionCount = healthList.length - okCount;
  const driftCount = healthList.filter(h => h.driftDetected).length;

  return (
    <div className="studio-grid">
      <div className="studio-main">
        <Panel title="Connection health — summary" action={<Badge tone="blue">CANONICAL: CONNECTION HEALTH</Badge>}>
          <p className="muted">
            Live status lives on the Connection Health page. This is only a summary —
            open it for per-connection status, last-tested times, and re-test / reconnect.
          </p>
          {health.loading ? <TableSkeleton />
          : health.error ? (
            <ErrorState title="Could not load the health summary" detail={health.error} retry={health.reload} />
          ) : healthList.length === 0 ? (
            <EmptyState title="No connectors yet" body="Connect a service first — its health will be summarized here." />
          ) : (
            <div className="stat-grid">
              <Stat label="Healthy" value={String(okCount)} tone="green" />
              <Stat label="Needs attention" value={String(attentionCount)} tone={attentionCount > 0 ? "red" : "green"} />
              <Stat label="Drift detected" value={String(driftCount)} tone={driftCount > 0 ? "amber" : "green"} />
              <Stat label="Total connections" value={String(healthList.length)} />
            </div>
          )}
          <div className="toolbar">
            <button className="primary" onClick={() => setPage?.("Connection Health")}>Open Connection Health</button>
          </div>
        </Panel>

        <Panel title="Service dashboard">
          <div className="toolbar">
            <Field label="Service"><input value={service} aria-label="Service name"
              onChange={e => setService(e.target.value)} placeholder="checkout" /></Field>
            <button onClick={() => api.connectorDashboard(service).then(setDash).catch(e => setError(String(e)))}>Load</button>
          </div>
          {dash && <JsonView value={dash} />}
        </Panel>

        <Panel title="Correlation ID search">
          <div className="toolbar">
            <Field label="Correlation id"><input value={corrId} aria-label="Correlation id"
              onChange={e => setCorrId(e.target.value)} /></Field>
            <button onClick={() => api.correlation(corrId).then(setCorr).catch(e => setError(String(e)))}>
              <Search size={13} /> Search connectors</button>
          </div>
          {corr && <JsonView value={corr} />}
        </Panel>

        <Panel title="New playbook" action={<Badge tone="blue">ORDERED EVIDENCE STEPS</Badge>}>
          <div className="toolbar">
            <Field label="Name"><input value={pb.name} aria-label="Playbook name"
              onChange={e => setPb({ ...pb, name: e.target.value })} placeholder="Triage p95 latency" /></Field>
          </div>
          <Field label="Steps (JSON — types: RUN_TEMPLATE, FETCH_EVENTS, JIRA_JQL, GITHUB_COMMITS)">
            <textarea className="code" rows={5} value={pb.stepsText} aria-label="Playbook steps"
              onChange={e => setPb({ ...pb, stepsText: e.target.value })}
              placeholder={'[{"type":"RUN_TEMPLATE","templateId":"…","connectionId":"…"},'
                + '\n {"type":"FETCH_EVENTS","connectionId":"…","correlationField":"correlationId"},'
                + '\n {"type":"JIRA_JQL","connectionId":"…","jql":"project = OPS"}]'} />
          </Field>
          <button className="primary" disabled={!pb.name} onClick={async () => {
            setError("");
            try {
              const steps = JSON.parse(pb.stepsText || "[]");
              await api.savePlaybook({ name: pb.name, steps });
              setPb({ name: "", stepsText: "" });
              playbooks.reload();
            } catch (e) { setError(String(e)); }
          }}>Save playbook</button>
          {(playbooks.value || []).map(p => (
            <div key={p.id} className="ai-review-detail">
              <b>{p.name}</b> <small className="muted">{(p.steps || []).length} steps</small>
              <JsonView value={p.steps} />
            </div>
          ))}
        </Panel>

        <Panel title="Cost limits (server-enforced)">
          <div className="toolbar">
            <Field label="Scope"><select value={limit.scope} aria-label="Limit scope"
              onChange={e => setLimit({ ...limit, scope: e.target.value })}>
              <option value="user">This user</option><option value="connection">Connection</option>
            </select></Field>
            {limit.scope === "connection" && (
              <Field label="Connection"><select value={limit.targetId} aria-label="Limit connection"
                onChange={e => setLimit({ ...limit, targetId: e.target.value })}>
                <option value="">Choose…</option>
                {connections.map(c => <option key={c.id} value={c.id}>{c.name}</option>)}
              </select></Field>)}
            {["maxWindowHours", "maxConcurrentJobs", "maxResults", "retentionDays", "aiContextBytes"].map(key => (
              <Field key={key} label={key}><input type="number" value={(limit.limits || {})[key] ?? ""}
                aria-label={key}
                onChange={e => setLimit({ ...limit,
                  limits: { ...limit.limits, [key]: e.target.value === "" ? "" : Number(e.target.value) } })} /></Field>
            ))}
            <button className="primary" onClick={async () => {
              setError("");
              try {
                const clean = Object.fromEntries(Object.entries(limit.limits || {})
                  .filter(([, v]) => v !== "" && v != null));
                await api.saveCostLimit({ scope: limit.scope, targetId: limit.targetId, limits: clean });
                limits.reload();
              } catch (e) { setError(String(e)); }
            }}>Save limit</button>
          </div>
          <ErrorNote error={error} />
          {(limits.value || []).map(l => (
            <div key={l.id} className="ai-review-detail">
              <code>{l.scope}:{l.targetId || "user"}</code> <JsonView value={l.limits} />
              <button onClick={() => api.deleteCostLimit(l.id).then(limits.reload)}>Delete</button>
            </div>
          ))}
        </Panel>
      </div>
      <aside className="studio-timeline">
        <Panel title="Template catalog">
          {catalog.loading ? <TableSkeleton />
          : catalog.error ? (
            <ErrorState title="Could not load the catalog" detail={catalog.error} retry={catalog.reload} />
          ) : (catalog.value || []).length === 0 ? (
            <EmptyState title="No templates in the catalog" body="Catalog templates will appear here when available." />
          ) : (catalog.value || []).map(t => (
            <div key={t.id} className="ai-review-detail">
              <b>{t.name}</b><p className="muted">{t.description}</p>
              <button onClick={async () => { await api.applyCatalog(t.id, {}); }}>Apply</button>
            </div>
          ))}
        </Panel>
      </aside>
    </div>
  );
}
