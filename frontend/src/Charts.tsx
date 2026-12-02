import type { CSSProperties, ReactNode } from "react";
import type { MetricRow, ResolvedWindow } from "./monitoring-api";
import { Badge } from "./components";
import type { Row } from "./api";

/**
 * Charts — v2 §24 (DESIGN_SYSTEM.md) + UI_MASTER_PROMPT.md §24.
 *
 * Encoding (never color alone — every encoding also has a line style,
 * a marker, or a text label, and the legend under each chart spells it out):
 *   current period  — SOLID blue: var(--accent) (#2563EB light / #60A5FA dark)
 *   previous period — DASHED slate: var(--chart-previous, #64748B)
 *   anomaly         — LABELED amber (warning) / red (error): var(--warning) /
 *                     var(--error), ring marker + "Anomaly" text label
 *   threshold       — LABELED reference line: dashed muted line + "Threshold …" text
 *   missing data    — a GAP in the line (never drawn as zero) + a dashed
 *                     tick at the missing bucket + a legend/footnote entry
 *
 * Colors resolve through CSS variables with v2 fallbacks, so the same file is
 * right in light and dark themes. No new dependencies, no chart library —
 * the existing hand-rolled SVG charts are kept, restyled (ECharts/Recharts
 * evaluated: not adopted this round; see the PR body).
 * Presentation only: data flows, labels, props and behavior are unchanged.
 * New props (anomalies / threshold) are optional and additive — when the
 * snapshot carries no anomaly/threshold data, nothing extra is drawn.
 */

type Point = { x: number; y: number };
type Series = {
  name: string;
  points: number[];
  color?: string;
  /** "current" = solid blue, "previous" = dashed slate. Defaults by position. */
  kind?: "current" | "previous";
  dashed?: boolean;
};

/** One flagged bucket. `index` is the bucket position (0-based, left→right). */
export type ChartAnomaly = {
  index: number;
  label?: string;
  severity?: "warning" | "error";
};

/** One labeled reference line. */
export type ChartThreshold = { value: number; label?: string };

const W = 560;
const H = 160;
const PAD = 28;

/* Token-backed strokes (fallbacks are the v2 light-theme values). */
const CURRENT_STROKE = "var(--accent, #2563eb)";
const PREVIOUS_STROKE = "var(--chart-previous, #64748b)";
const ANOMALY_STROKE = "var(--warning, #d97706)";
const ANOMALY_ERROR_STROKE = "var(--error, #dc2626)";
const THRESHOLD_STROKE = "var(--muted, #64748b)";
const GRID_STROKE = "var(--border, #e2e8f0)";
const TEXT_FILL = "var(--text-2, #475569)";
const BAR_FILL = "var(--accent, #2563eb)";

function scale(
  points: number[],
  extra: number[] = [],
): { min: number; max: number; y: (v: number) => number } {
  const nums = [...points, ...extra].filter(v => Number.isFinite(v));
  const min = nums.length ? Math.min(...nums) : 0;
  const max = nums.length ? Math.max(...nums) : 1;
  const lo = min === max ? min - 1 : min;
  const hi = min === max ? max + 1 : max;
  return { min: lo, max: hi, y: v => H - PAD - ((v - lo) / (hi - lo)) * (H - 2 * PAD) };
}

function xAt(i: number, n: number): number {
  const step = n > 1 ? (W - 2 * PAD) / (n - 1) : 0;
  return PAD + i * step;
}

/**
 * Split a series into drawable runs. Non-finite buckets (null / missing) break
 * the line: missing data is a visible gap, never interpolated and never zero.
 * A lone finite sample between gaps is kept as a dot so it is not lost.
 */
function runs(points: number[], y: (v: number) => number): { d: string[]; dots: Point[] } {
  const d: string[] = [];
  const dots: Point[] = [];
  let run: Point[] = [];
  const flush = () => {
    if (run.length > 1) {
      d.push(run.map((p, i) => (i === 0 ? "M" : "L") + p.x.toFixed(1) + "," + p.y.toFixed(1)).join(" "));
    } else if (run.length === 1) {
      dots.push(run[0]);
    }
    run = [];
  };
  points.forEach((v, i) => {
    if (Number.isFinite(v)) run.push({ x: xAt(i, points.length), y: y(v) });
    else flush();
  });
  flush();
  return { d, dots };
}

/** Missing bucket positions (0-based) across all series, de-duplicated by x. */
function missingBuckets(series: Series[]): { index: number; x: number }[] {
  const seen = new Set<number>();
  const out: { index: number; x: number }[] = [];
  series.forEach(s => {
    s.points.forEach((v, i) => {
      if (!Number.isFinite(v)) {
        const x = Math.round(xAt(i, s.points.length));
        if (!seen.has(x)) {
          seen.add(x);
          out.push({ index: i, x });
        }
      }
    });
  });
  return out.sort((a, b) => a.x - b.x);
}

type LineStyle = { stroke: string; dashed: boolean; width: number; swatch: string };

function lineStyle(s: Series, index: number): LineStyle {
  const dashed = s.dashed ?? s.kind === "previous" ?? index > 0;
  const isPrevious = s.kind === "previous" || (s.kind !== "current" && index > 0);
  if (s.color) {
    return { stroke: s.color, dashed, width: isPrevious ? 1.8 : 2.2, swatch: dashed ? "dashed line" : "solid line" };
  }
  return isPrevious
    ? { stroke: PREVIOUS_STROKE, dashed: true, width: 1.8, swatch: "dashed slate" }
    : { stroke: CURRENT_STROKE, dashed: false, width: 2.2, swatch: "solid blue" };
}

/* ---------------------------------------------------------------- legend */

function LegendSwatch({ style }: { style: LineStyle }) {
  return (
    <span
      aria-hidden="true"
      style={{
        display: "inline-block",
        width: 22,
        borderTop: `${style.width}px ${style.dashed ? "dashed" : "solid"} ${style.stroke}`,
        verticalAlign: "middle",
      }}
    />
  );
}

function LegendDot({ color }: { color: string }) {
  return (
    <span
      aria-hidden="true"
      style={{
        display: "inline-block",
        width: 10,
        height: 10,
        borderRadius: "50%",
        border: `2px solid ${color}`,
        background: "transparent",
        verticalAlign: "middle",
      }}
    />
  );
}

function LegendGap() {
  return (
    <span
      aria-hidden="true"
      style={{
        display: "inline-block",
        width: 0,
        height: 12,
        borderLeft: `2px dashed ${THRESHOLD_STROKE}`,
        verticalAlign: "middle",
      }}
    />
  );
}

const legendStyle: CSSProperties = {
  display: "flex",
  flexWrap: "wrap",
  gap: "6px 18px",
  listStyle: "none",
  margin: "8px 0 0",
  padding: 0,
  fontSize: 12,
  color: TEXT_FILL,
};

const legendItemStyle: CSSProperties = {
  display: "inline-flex",
  alignItems: "center",
  gap: 6,
  whiteSpace: "nowrap",
};

/** Text legend: line style + words, never color alone. */
function ChartLegend({
  series,
  anomalies,
  threshold,
  missingCount,
}: {
  series: Series[];
  anomalies?: ChartAnomaly[];
  threshold?: ChartThreshold;
  missingCount: number;
}) {
  const anomalyList = anomalies || [];
  const hasAnomalyError = anomalyList.some(a => a.severity === "error");
  return (
    <ul className="chart-legend" aria-label="Chart legend" style={legendStyle}>
      {series.map((s, i) => {
        const st = lineStyle(s, i);
        return (
          <li key={i} style={legendItemStyle}>
            <LegendSwatch style={st} />
            <span>
              {s.name} — {st.swatch}
            </span>
          </li>
        );
      })}
      {anomalyList.length > 0 && (
        <li style={legendItemStyle}>
          <LegendDot color={hasAnomalyError ? ANOMALY_ERROR_STROKE : ANOMALY_STROKE} />
          <span>
            Anomaly{anomalyList.length > 1 ? ` (${anomalyList.length})` : ""} — labeled{" "}
            {hasAnomalyError ? "red" : "amber"}
          </span>
        </li>
      )}
      {threshold && (
        <li style={legendItemStyle}>
          <LegendSwatch style={{ stroke: THRESHOLD_STROKE, dashed: true, width: 1.5, swatch: "dashed line" }} />
          <span>Threshold: {threshold.label || formatNum(threshold.value)} — labeled line</span>
        </li>
      )}
      {missingCount > 0 && (
        <li style={legendItemStyle}>
          <LegendGap />
          <span>
            Missing data ({missingCount} bucket{missingCount > 1 ? "s" : ""}) — gap, not zero
          </span>
        </li>
      )}
    </ul>
  );
}

/* ------------------------------------------------------------ time series */

/** Line chart over bucketed samples (current window, left→right in time). */
export function TimeSeries({
  series,
  label,
  anomalies,
  threshold,
}: {
  series: Series[];
  label?: string;
  anomalies?: ChartAnomaly[];
  threshold?: ChartThreshold;
}) {
  const all = series.flatMap(s => s.points);
  const { min, max, y } = scale(all, threshold ? [threshold.value] : []);
  const gaps = missingBuckets(series);
  const missingCount = gaps.length;
  const totalBuckets = Math.max(0, ...series.map(s => s.points.length));
  const described =
    (label || "Time series") +
    ": " +
    series.map(s => s.name).join(", ") +
    (threshold ? `; threshold ${threshold.label || formatNum(threshold.value)}` : "") +
    (anomalies?.length ? `; ${anomalies.length} anomal${anomalies.length > 1 ? "ies" : "y"}` : "") +
    (missingCount > 0 ? `; ${missingCount} of ${totalBuckets} buckets have no data (shown as gaps, not zero)` : "");
  return (
    <figure className="chart" aria-label={described}>
      <svg viewBox={"0 0 " + W + " " + H} role="img" aria-label={described}>
        {[0, 0.5, 1].map(t => {
          const v = min + (max - min) * t;
          const yy = y(v);
          return (
            <g key={t}>
              <line x1={PAD} x2={W - PAD} y1={yy} y2={yy} stroke={GRID_STROKE} strokeWidth={1} />
              <text x={2} y={yy + 4} className="chart-label">
                {formatNum(v)}
              </text>
            </g>
          );
        })}
        {/* Missing buckets: dashed tick spanning the plot — a gap, never zero. */}
        {gaps.map(g => (
          <line
            key={"gap-" + g.x}
            x1={g.x}
            x2={g.x}
            y1={PAD}
            y2={H - PAD}
            stroke={THRESHOLD_STROKE}
            strokeWidth={1}
            strokeDasharray="2 3"
            opacity={0.6}
          />
        ))}
        {/* Threshold: labeled dashed reference line, drawn under the series. */}
        {threshold && (
          <g>
            <line
              x1={PAD}
              x2={W - PAD}
              y1={y(threshold.value)}
              y2={y(threshold.value)}
              stroke={THRESHOLD_STROKE}
              strokeWidth={1.5}
              strokeDasharray="4 4"
            />
            <text
              x={W - PAD}
              y={Math.min(Math.max(y(threshold.value) - 5, PAD - 2), H - PAD - 2)}
              textAnchor="end"
              style={{ fontSize: 11, fontWeight: 600, fill: TEXT_FILL }}
            >
              Threshold: {threshold.label || formatNum(threshold.value)}
            </text>
          </g>
        )}
        {series.map((s, i) => {
          const st = lineStyle(s, i);
          const { d, dots } = runs(s.points, y);
          return (
            <g key={i}>
              {d.map((seg, j) => (
                <path
                  key={j}
                  d={seg}
                  fill="none"
                  stroke={st.stroke}
                  strokeWidth={st.width}
                  strokeLinejoin="round"
                  strokeLinecap="round"
                  strokeDasharray={st.dashed ? "7 5" : undefined}
                />
              ))}
              {dots.map((p, j) => (
                <circle key={"dot-" + j} cx={p.x} cy={p.y} r={3} fill={st.stroke} />
              ))}
            </g>
          );
        })}
        {/* Anomalies: ring marker + text label (never color alone). */}
        {(anomalies || []).map((a, k) => {
          const s = series[0];
          if (!s || a.index < 0 || a.index >= s.points.length) return null;
          const v = s.points[a.index];
          if (!Number.isFinite(v)) return null;
          const cx = xAt(a.index, s.points.length);
          const cy = y(v);
          const color = a.severity === "error" ? ANOMALY_ERROR_STROKE : ANOMALY_STROKE;
          const labelBelow = cy < PAD + 16;
          return (
            <g key={"anom-" + k}>
              <circle cx={cx} cy={cy} r={4.5} fill="var(--panel, #ffffff)" stroke={color} strokeWidth={2} />
              <text
                x={Math.min(Math.max(cx, 44), W - 44)}
                y={labelBelow ? cy + 18 : cy - 9}
                textAnchor="middle"
                style={{ fontSize: 11, fontWeight: 600, fill: color }}
              >
                {a.label || "Anomaly"}
              </text>
            </g>
          );
        })}
      </svg>
      <ChartLegend series={series} anomalies={anomalies} threshold={threshold} missingCount={missingCount} />
      {missingCount > 0 && (
        <p className="muted" style={{ margin: "4px 0 0", fontSize: 12 }}>
          {missingCount} of {totalBuckets} buckets have no data — shown as gaps, never as zero.
        </p>
      )}
      {label && <figcaption className="muted">{label}</figcaption>}
    </figure>
  );
}

/** Overlay chart: baseline series shifted onto current-window offsets. */
export function OverlayChart({
  current,
  baselines,
  label,
  anomalies,
  threshold,
}: {
  current: number[];
  baselines: number[][];
  label?: string;
  anomalies?: ChartAnomaly[];
  threshold?: ChartThreshold;
}) {
  const series: Series[] = [
    { name: "current", points: current, kind: "current" },
    ...baselines.map((points, i) => ({ name: "baseline " + (i + 1), points, kind: "previous" as const })),
  ];
  return <TimeSeries series={series} label={label} anomalies={anomalies} threshold={threshold} />;
}

function formatNum(v: number | null | undefined): string {
  if (v == null || !Number.isFinite(v)) return "—";
  if (Math.abs(v) >= 1000) return v.toLocaleString(undefined, { maximumFractionDigits: 0 });
  if (Number.isInteger(v)) return String(v);
  return v.toLocaleString(undefined, { maximumFractionDigits: 3 });
}
export { formatNum };

/** Metric comparison table with MISSING/PARTIAL badges and provenance popover. */
export function MetricTable({ metrics }: { metrics: MetricRow[] }) {
  return (
    <table className="capture-table metric-table">
      <thead><tr>
        <th>Metric</th><th>Current</th><th>Baseline</th><th>Δ abs</th><th>Δ rel</th><th>Δ pp</th><th>Rate/min</th><th>Status</th><th></th>
      </tr></thead>
      <tbody>
        {metrics.map((m, i) => {
          const name = String(m.label || m.name || m.metric || "M" + (i + 1));
          const status = m.status || "MEASURED";
          const prov = m.provenance || {};
          const drill = m.drilldownUrl || m.splunkWebUrl;
          return (
            <tr key={i}>
              <td>
                {m.id && <Badge tone="purple">{m.id}</Badge>} {name}
                {prov != null && <details className="provenance">
                  <summary aria-label={"Provenance for " + name}>ⓘ</summary>
                  <pre className="code output">{JSON.stringify(prov, null, 2)}</pre>
                </details>}
              </td>
              <td>{status === "MISSING" ? <Badge tone="amber">missing</Badge> : formatNum(m.current as number)}</td>
              <td>{m.baseline == null ? <Badge tone="amber">baseline missing</Badge>
                : (m.baseline === 0 ? "0" : formatNum(m.baseline))}</td>
              <td>{formatNum(m.absoluteChange as number)}</td>
              <td>{m.relativeChange == null ? <span className="muted">n/a</span>
                : formatNum((m.relativeChange as number) * 100) + "%"}</td>
              <td>{m.ppChange == null ? "—" : formatNum(m.ppChange as number)}</td>
              <td>{formatNum(m.ratePerMinute as number)}</td>
              <td><Badge tone={status === "MEASURED" ? "green" : status === "PARTIAL" ? "amber" : "red"}>{status}</Badge></td>
              <td>{drill ? <a href={String(drill)} target="_blank" rel="noreferrer">Splunk ↗</a> : null}</td>
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}

/** Horizontal bar chart of top exception signatures. */
export function TopErrors({ items }: { items: { name: string; count: number }[] }) {
  const max = Math.max(1, ...items.map(i => i.count));
  if (!items.length) return <p className="muted">No error signatures in this snapshot.</p>;
  return (
    <figure className="chart" aria-label="Top errors">
      <svg viewBox={"0 0 " + W + " " + Math.max(30, items.length * 22)} role="img">
        {items.map((item, i) => (
          <g key={i}>
            <title>{item.name}: {item.count}</title>
            <rect
              x={0}
              y={i * 22}
              width={(item.count / max) * (W - 200)}
              height={16}
              fill={BAR_FILL}
              opacity={0.85}
            />
            <text
              x={(item.count / max) * (W - 200) + 6}
              y={i * 22 + 12}
              className="chart-label"
              style={{ fontVariantNumeric: "tabular-nums", fill: TEXT_FILL }}
            >
              {item.count}
            </text>
            <text x={W - 180} y={i * 22 + 12} className="chart-label chart-name">
              {item.name}
            </text>
          </g>
        ))}
      </svg>
      <figcaption className="muted">Top error signatures by count</figcaption>
    </figure>
  );
}

/** Resolved comparison windows (local + UTC + duration + notes). */
export function WindowsView({ resolved }: { resolved?: { current?: ResolvedWindow; baselines?: ResolvedWindow[]; notes?: string[] } & Row }) {
  if (!resolved?.current) return null;
  const row = (label: string, w: ResolvedWindow) => (
    <tr key={label}>
      <td>{label}{w.partial ? " (partial)" : ""}</td>
      <td>{w.localStart} → {w.localEnd}</td>
      <td>{w.start} → {w.end}</td>
      <td>{(w.durationSeconds / 3600).toFixed(2)}h</td>
      <td>{w.zone}</td>
    </tr>
  );
  return (
    <div className="windows-view">
      <table className="capture-table">
        <thead><tr><th>Window</th><th>Local</th><th>UTC</th><th>Duration</th><th>Zone</th></tr></thead>
        <tbody>
          {row("current", resolved.current)}
          {(resolved.baselines || []).map((w, i) => row("baseline " + (i + 1), w))}
        </tbody>
      </table>
      {(resolved.notes || []).length > 0 && (
        <ul className="muted">
          {resolved.notes!.map((n, i) => <li key={i}>{n}</li>)}
        </ul>
      )}
    </div>
  );
}

/** Optional anomaly/threshold payloads carried on a snapshot's series block. */
function asAnomalies(v: unknown): ChartAnomaly[] {
  if (!Array.isArray(v)) return [];
  return v.flatMap((item, i): ChartAnomaly[] => {
    if (typeof item === "number" && Number.isFinite(item)) return [{ index: item }];
    if (typeof item === "object" && item !== null) {
      const r = item as Row;
      const idx = Number(r.index ?? r.bucket ?? i);
      if (!Number.isFinite(idx)) return [];
      return [{
        index: idx,
        label: typeof r.label === "string" ? r.label : undefined,
        severity: r.severity === "error" ? "error" : "warning",
      }];
    }
    return [];
  });
}

function asThreshold(v: unknown): ChartThreshold | undefined {
  if (typeof v === "number" && Number.isFinite(v)) return { value: v };
  if (typeof v === "object" && v !== null) {
    const r = v as Row;
    const val = Number(r.value ?? r.threshold);
    if (!Number.isFinite(val)) return undefined;
    return { value: val, label: typeof r.label === "string" ? r.label : undefined };
  }
  return undefined;
}

export function ChartByType({ type, snapshot }: { type: string; snapshot: Row }): ReactNode {
  const series = (snapshot.series || {}) as Row;
  const metrics = (snapshot.metrics || []) as MetricRow[];
  if (type === "TIMESERIES" || type === "OVERLAY") {
    const current = asNumArray(series.current || series.currentSeries);
    const baselines = Array.isArray(series.baselines) ? series.baselines.map(asNumArray) : [];
    // Optional §24 overlays: only drawn when the snapshot actually carries them.
    const anomalies = asAnomalies(series.anomalies);
    const threshold = asThreshold(series.threshold ?? snapshot.threshold);
    return type === "OVERLAY"
      ? <OverlayChart current={current} baselines={baselines} label="Current vs baseline (aligned)" anomalies={anomalies} threshold={threshold} />
      : <TimeSeries series={[{ name: "current", points: current, kind: "current" }]} label="Current window" anomalies={anomalies} threshold={threshold} />;
  }
  if (type === "TOP_ERRORS") {
    const items = ((series.topExceptions || series.top_errors || []) as Row[]).map(e => ({
      name: String(e.name || e.signature || e.exception || "error"),
      count: Number(e.count || e.total || 0),
    }));
    if (!items.length) {
      const metric = metrics.find(m => /exception|error/i.test(String(m.metric || m.name || "")));
      if (metric && Array.isArray(metric.top)) {
        return <TopErrors items={(metric.top as Row[]).map(e => ({
          name: String(e.name || e.signature), count: Number(e.count || 0) }))} />;
      }
      return <p className="muted">No error signatures in this snapshot.</p>;
    }
    return <TopErrors items={items} />;
  }
  return <MetricTable metrics={metrics} />;
}

/**
 * Keep bucket positions intact: non-numeric / null buckets become NaN so the
 * chart renders them as missing-data gaps. (Previously NaN was filtered out,
 * which silently shortened the series and interpolated across the gap.)
 */
function asNumArray(v: unknown): number[] {
  if (!Array.isArray(v)) return [];
  return v.map(item => (typeof item === "number" ? item
    : typeof item === "object" && item !== null ? Number((item as Row).value ?? (item as Row).count ?? NaN)
    : NaN));
}
