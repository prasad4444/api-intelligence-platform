import {
  Fragment,
  useEffect,
  useMemo,
  useRef,
  useState,
  type CSSProperties,
  type KeyboardEvent as ReactKeyboardEvent,
  type ReactNode,
} from "react";
import {
  X,
  Plus,
  ChevronRight,
  ChevronDown,
  Search,
  Star,
  LoaderCircle,
  Sparkles,
  PanelRight,
  PanelBottom,
  Maximize2,
  Minimize2,
  Copy,
  Check,
  Bell,
  ArrowUpDown,
  ArrowUp,
  ArrowDown,
  Columns3,
  Download,
  Save,
  Trash2,
  GripVertical,
} from "lucide-react";
import { pretty, type Row } from "./api";

/** Relative time ("5m ago") for feeds and lists. Unparseable values pass
 * through unchanged so a bad timestamp never renders as a blank. */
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

function statusTone(value: unknown): string {
  if (["APPROVED", "PASS", "Done", "CONNECTED", "Healthy", "healthy"].includes(String(value))) return "green";
  if (["FAIL", "High", "REJECTED", "ERROR", "Error", "error"].includes(String(value))) return "red";
  if (["WARNING", "RECONNECT_REQUIRED"].includes(String(value))) return "amber";
  return "neutral";
}

export function Badge({
  children,
  tone = "neutral",
}: {
  children: ReactNode;
  tone?: string;
}) {
  return <span className={"badge " + tone}>{children}</span>;
}
export function Panel({
  title,
  action,
  children,
  className = "",
}: {
  title?: string;
  action?: ReactNode;
  children: ReactNode;
  className?: string;
}) {
  return (
    <section className={"panel" + (className ? " " + className : "")}>
      {title && (
        <div className="panel-title">
          <h3>{title}</h3>
          {action}
        </div>
      )}
      {children}
    </section>
  );
}
export function Empty({
  text = "No records yet. Create one to get started.",
}: {
  text?: string;
}) {
  return (
    <div className="empty">
      <Plus size={24} />
      <p>{text}</p>
    </div>
  );
}
export function JsonView({ value }: { value: unknown }) {
  return (
    <pre className="code output">
      {typeof value === "string" ? value : pretty(value)}
    </pre>
  );
}
export function Editor({
  title,
  value,
  onClose,
  onSave,
}: {
  title: string;
  value: Row;
  onClose: () => void;
  onSave: (value: Row) => Promise<unknown>;
}) {
  const [text, setText] = useState(pretty(value));
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const saveRef = useRef<() => Promise<void>>(async () => {});
  saveRef.current = async () => {
    if (busy) return;
    setBusy(true);
    try {
      await onSave(JSON.parse(text));
      onClose();
    } catch (e) {
      setError(String(e));
    } finally {
      setBusy(false);
    }
  };
  useEffect(() => {
    const key = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
      // Ctrl/Cmd+S saves the artifact being edited (§35).
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "s") {
        e.preventDefault();
        void saveRef.current();
      }
    };
    window.addEventListener("keydown", key);
    return () => window.removeEventListener("keydown", key);
  }, [onClose]);
  return (
    <div className="modal-backdrop" onClick={onClose}>
      <section
        className="modal"
        role="dialog"
        aria-modal="true"
        aria-label={title}
        onClick={(e) => e.stopPropagation()}
      >
        <header>
          <h2>{title}</h2>
          <button onClick={onClose} aria-label="Close">
            <X />
          </button>
        </header>
        <p className="muted">
          Edit the record. Save checks its revision to prevent overwriting newer
          changes.
        </p>
        <textarea
          aria-label="Record JSON"
          className="code tall"
          value={text}
          onChange={(e) => setText(e.target.value)}
        />
        {error && (
          <p role="alert" className="error">
            {error}
          </p>
        )}
        <footer>
          <button onClick={onClose}>Cancel</button>
          <button
            className="primary"
            disabled={busy}
            onClick={() => void saveRef.current()}
          >
            {busy && <LoaderCircle size={15} className="spin" aria-hidden="true" />}
            Save record
          </button>
        </footer>
      </section>
    </div>
  );
}
export function Records({
  rows,
  columns,
  onEdit,
  onAdd,
  actions,
}: {
  rows: Row[];
  columns: string[];
  onEdit?: (r: Row) => void;
  onAdd?: () => void;
  actions?: (r: Row) => ReactNode;
}) {
  return (
    <>
      <div className="table-tools">
        <span className="muted">{rows.length} records</span>
        {onAdd && (
          <button onClick={onAdd}>
            <Plus size={15} /> Add record
          </button>
        )}
      </div>
      {!rows.length ? (
        <Empty />
      ) : (
        <div className="table-scroll">
          <table className="data-table">
            <thead>
              <tr>
                {columns.map((c) => (
                  <th key={c}>{c.replace(/([A-Z])/g, " $1")}</th>
                ))}
                {(onEdit || actions) && <th>Actions</th>}
              </tr>
            </thead>
            <tbody>
              {rows.map((r, i) => (
                <tr key={r.id || i}>
                  {columns.map((c) => (
                    <td key={c}>
                      {[
                        "status",
                        "priority",
                        "type",
                        "region",
                        "role",
                      ].includes(c) ? (
                        <Badge tone={statusTone(r[c])}>
                          {String(r[c] ?? "—")}
                        </Badge>
                      ) : typeof r[c] === "object" ? (
                        pretty(r[c])
                      ) : (
                        String(r[c] ?? "—")
                      )}
                    </td>
                  ))}
                  {(onEdit || actions) && (
                    <td>
                      <div className="row-actions">
                        {actions?.(r)}
                        {onEdit && (
                          <button
                            className="icon-button"
                            title="Edit record"
                            onClick={() => onEdit(r)}
                          >
                            <ChevronRight size={16} />
                          </button>
                        )}
                      </div>
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </>
  );
}
export function Field({
  label,
  children,
}: {
  label: string;
  children: ReactNode;
}) {
  return (
    <label className="field">
      <span>{label}</span>
      {children}
    </label>
  );
}
/** Shimmering stand-in shown while content loads, instead of a blank wait. */
export function Skeleton({
  className = "",
  style,
}: {
  className?: string;
  style?: CSSProperties;
}) {
  return (
    <div className={"skeleton " + className} style={style} aria-hidden="true" />
  );
}
/** Three bouncing dots shown while the assistant is thinking/streaming. */
export function TypingDots() {
  return (
    <span className="typing-dots" aria-label="Thinking">
      <i />
      <i />
      <i />
    </span>
  );
}

/* ------------------------------------------------------------------ */
/* Design-system v2 shared components. Page builders USE these; they  */
/* never redefine their own page head, stat, tab, empty, error, list, */
/* filter input, table, stepper, assistant, status bar, or inbox.     */
/* ------------------------------------------------------------------ */

/** The one page-head pattern: eyebrow (workspace / section) + title +
 * one-line description + right-aligned actions. Every page renders this. */
export function PageHeader({
  eyebrow,
  title,
  description,
  actions,
  favorite,
  onToggleFavorite,
}: {
  eyebrow: string;
  title: string;
  description?: string;
  actions?: ReactNode;
  favorite?: boolean;
  onToggleFavorite?: () => void;
}) {
  return (
    <div className="page-head">
      <div className="page-head-text">
        <div className="eyebrow">{eyebrow}</div>
        <h1>{title}</h1>
        {description && <p>{description}</p>}
      </div>
      <div className="page-head-actions">
        {onToggleFavorite && (
          <button
            type="button"
            className="icon-button favorite-toggle"
            aria-label={
              favorite ? "Remove this page from favorites" : "Add this page to favorites"
            }
            aria-pressed={favorite}
            title={favorite ? "Remove from favorites" : "Add to favorites"}
            onClick={onToggleFavorite}
          >
            <Star size={16} fill={favorite ? "currentColor" : "none"} />
          </button>
        )}
        {actions}
      </div>
    </div>
  );
}

/** Stat card. Values use tabular numerals so they never jitter. A stat
 * with onClick renders as a button that navigates to its source. */
export function Stat({
  label,
  value,
  delta,
  tone = "neutral",
  icon,
  hint,
  onClick,
}: {
  label: string;
  value: ReactNode;
  delta?: string;
  tone?: "neutral" | "green" | "red" | "amber" | "blue" | "purple";
  icon?: ReactNode;
  hint?: string;
  onClick?: () => void;
}) {
  const inner = (
    <>
      <div className="stat-card-top">
        <span className="stat-card-label">{label}</span>
        {icon && <span className="stat-card-icon">{icon}</span>}
      </div>
      <div className="stat-card-value">{value}</div>
      {delta && <div className={"stat-card-delta tone-" + tone}>{delta}</div>}
      {hint && <small className="muted">{hint}</small>}
    </>
  );
  if (onClick) {
    return (
      <button type="button" className="stat-card stat-card-button" onClick={onClick} aria-label={label + ": " + String(value)}>
        {inner}
      </button>
    );
  }
  return <div className="stat-card">{inner}</div>;
}


/** Shared roving-tab keyboard behavior: Arrow keys move within the tablist,
 * Home/End jump to the edges, and focus follows the selected tab. */
export function handleTablistKeyDown(
  event: ReactKeyboardEvent<HTMLElement>,
  ids: string[],
  active: string,
  onChange: (id: string) => void,
) {
  const current = Math.max(0, ids.indexOf(active));
  let next = -1;
  if (event.key === "ArrowRight" || event.key === "ArrowDown") next = (current + 1) % ids.length;
  else if (event.key === "ArrowLeft" || event.key === "ArrowUp") next = (current + ids.length - 1) % ids.length;
  else if (event.key === "Home") next = 0;
  else if (event.key === "End") next = ids.length - 1;
  if (next < 0 || !ids.length) return;
  event.preventDefault();
  const list = event.currentTarget;
  onChange(ids[next]);
  window.requestAnimationFrame(() => {
    list.querySelectorAll<HTMLElement>('[role="tab"]')[next]?.focus();
  });
}

/** The one tab language for all pages. Canonical API (shared with the
 * api-explorer chunk): tabs are { id, label, count? }[]; active is the
 * selected tab id; onChange receives the id. Renders role="tablist"
 * with role="tab" buttons, aria-selected, and a count pill. */
export function Tabs({
  tabs,
  active,
  onChange,
  ariaLabel,
}: {
  tabs: { id: string; label: string; count?: number }[];
  active: string;
  onChange: (id: string) => void;
  ariaLabel?: string;
}) {
  return (
    <div
      className="tabs"
      role="tablist"
      aria-label={ariaLabel || "Sections"}
      onKeyDown={(event) => handleTablistKeyDown(event, tabs.map((t) => t.id), active, onChange)}
    >
      {tabs.map((t) => (
        <button
          key={t.id}
          type="button"
          role="tab"
          aria-selected={active === t.id}
          tabIndex={active === t.id ? 0 : -1}
          className={active === t.id ? "selected" : ""}
          onClick={() => onChange(t.id)}
        >
          {t.label}
          {t.count !== undefined && <span className="tab-count">{t.count}</span>}
        </button>
      ))}
    </div>
  );
}

/** Real empty states: always say what is empty and what to do next.
 * Never a misleading placeholder. */
export function EmptyState({
  icon,
  title,
  body,
  action,
}: {
  icon?: ReactNode;
  title: string;
  body?: string;
  action?: ReactNode;
}) {
  return (
    <div className="empty-state" role="status">
      {icon && <div className="empty-state-icon">{icon}</div>}
      <h3>{title}</h3>
      {body && <p className="muted">{body}</p>}
      {action && <div className="empty-state-action">{action}</div>}
    </div>
  );
}

/** Understandable, actionable errors: a plain-language title, the detail,
 * an optional correlation ID for troubleshooting, and a retry — never a
 * raw stack trace or a bare "Error". */
export function ErrorState({
  title,
  detail,
  retry,
  correlationId,
}: {
  title: string;
  detail?: string;
  retry?: () => void;
  correlationId?: string;
}) {
  return (
    <div className="error-state" role="alert">
      <h3>{title}</h3>
      {detail && <p className="muted">{detail}</p>}
      {correlationId && (
        <p className="muted">
          Reference: <code>{correlationId}</code>
        </p>
      )}
      {retry && (
        <button type="button" onClick={retry}>
          Try again
        </button>
      )}
    </div>
  );
}

/** Simple windowing for long lists: only the visible window renders,
 * inside a spacer of the full height. FIXED rowHeight ONLY — every row
 * must be exactly rowHeight tall; variable-height lists must not use
 * this component. Use for history / event / log lists with 100+ rows. */
export function VirtualList<T>({
  items,
  rowHeight,
  renderRow,
  overscan = 5,
  height = 400,
  ariaLabel,
}: {
  items: T[];
  rowHeight: number;
  renderRow: (item: T, index: number) => ReactNode;
  overscan?: number;
  height?: number;
  ariaLabel?: string;
}) {
  const [scrollTop, setScrollTop] = useState(0);
  const start = Math.max(0, Math.floor(scrollTop / rowHeight) - overscan);
  const visibleCount = Math.ceil(height / rowHeight) + overscan * 2;
  const end = Math.min(items.length, start + visibleCount);
  return (
    <div
      className="virtual-list"
      style={{ height }}
      role="list"
      aria-label={ariaLabel || "List"}
      onScroll={(e) => setScrollTop(e.currentTarget.scrollTop)}
    >
      <div
        className="virtual-list-spacer"
        style={{ height: items.length * rowHeight }}
      >
        {items.slice(start, end).map((item, i) => (
          <div
            key={start + i}
            className="virtual-list-row"
            role="listitem"
            style={{
              top: (start + i) * rowHeight,
              height: rowHeight,
            }}
          >
            {renderRow(item, start + i)}
          </div>
        ))}
      </div>
    </div>
  );
}

/** Filter input with a search icon and a clear button. Canonical API
 * (shared with the api-explorer chunk): onChange receives the string
 * value; the "aria-label" prop is passed through verbatim to the
 * input — tests query by labels such as "Search endpoints" and
 * "Filter Swagger operations", so it must never be dropped or
 * replaced by the placeholder. `ariaLabel` is accepted as an alias. */
export function SearchField({
  value,
  onChange,
  placeholder,
  "aria-label": ariaLabelProp,
  ariaLabel,
}: {
  value: string;
  onChange: (value: string) => void;
  placeholder?: string;
  "aria-label"?: string;
  ariaLabel?: string;
}) {
  return (
    <div className="search-field">
      <Search size={15} aria-hidden="true" />
      <input
        type="search"
        value={value}
        onChange={(e) => onChange(e.target.value)}
        placeholder={placeholder || "Filter…"}
        aria-label={ariaLabelProp ?? ariaLabel ?? placeholder ?? "Filter"}
      />
      {value && (
        <button
          type="button"
          className="icon-button"
          aria-label="Clear filter"
          onClick={() => onChange("")}
        >
          <X size={14} />
        </button>
      )}
    </div>
  );
}

/** Guided-wizard step indicator (§28): provider → method → configure →
 * authenticate → discover → validate → activate. Steps are clickable
 * only when onStep is provided. */
export function StepIndicator({
  steps,
  current,
  onStep,
}: {
  steps: { key: string; label: string; description?: string }[];
  current: number;
  onStep?: (index: number) => void;
}) {
  return (
    <ol className="step-indicator" aria-label="Progress">
      {steps.map((step, i) => {
        const state = i < current ? "done" : i === current ? "current" : "upcoming";
        const inner = (
          <>
            <span className="step-dot" aria-hidden="true">
              {i < current ? <Check size={13} /> : i + 1}
            </span>
            <span className="step-text">
              <span className="step-label">{step.label}</span>
              {step.description && (
                <span className="step-description">{step.description}</span>
              )}
            </span>
          </>
        );
        return (
          <li key={step.key} className={"step-" + state} aria-current={i === current ? "step" : undefined}>
            {onStep ? (
              <button type="button" onClick={() => onStep(i)} aria-label={"Go to step: " + step.label}>
                {inner}
              </button>
            ) : (
              inner
            )}
          </li>
        );
      })}
    </ol>
  );
}

/* ------------------------------------------------------------------ */
/* DataTable — the ONE enterprise table (§23). Thin wrapper over the  */
/* existing Records table: no new table library. TanStack Table was   */
/* evaluated first (see PR body): v9 is a breaking store-based        */
/* redesign and v8 is superseded, so the wrapper was chosen instead.  */
/* Sorting, filtering, column visibility, pagination, selection +     */
/* bulk actions, sticky header, expandable rows, CSV export, saved    */
/* views, column resize, pin-left, windowed (virtual) mode.           */
/* ------------------------------------------------------------------ */

export type DataTableColumn<T extends Row = Row> = {
  key: string;
  header?: string;
  /** Custom cell rendering. Defaults to the raw value (badged for
   * status-like columns, like Records). */
  render?: (row: T) => ReactNode;
  sortable?: boolean;
  sortValue?: (row: T) => string | number;
  align?: "left" | "right";
  width?: number;
  /** Pinned to the left edge (sticky). */
  pin?: "left";
  /** False hides the column from the visibility menu (always shown). */
  hideable?: boolean;
};

export type DataTableBulkAction<T extends Row = Row> = {
  label: string;
  onAction: (rows: T[]) => void | Promise<void>;
  danger?: boolean;
  disabled?: (rows: T[]) => boolean;
};

type SavedView = {
  name: string;
  sortKey: string;
  sortDir: "asc" | "desc";
  filter: string;
  hidden: string[];
  pageSize: number;
};

function cellText<T extends Row>(row: T, col: DataTableColumn<T>): string {
  const v = row[col.key];
  if (v === null || v === undefined) return "";
  if (typeof v === "object") return pretty(v);
  return String(v);
}

function toCsv(rows: Row[], cols: DataTableColumn<Row>[]): string {
  const esc = (s: string) =>
    /[",\n]/.test(s) ? '"' + s.replace(/"/g, '""') + '"' : s;
  const head = cols.map((c) => esc(c.header || c.key)).join(",");
  const body = rows
    .map((r) => cols.map((c) => esc(cellText(r, c))).join(","))
    .join("\n");
  return head + "\n" + body;
}

export function DataTable<T extends Row = Row>({
  rows,
  columns,
  rowKey,
  onEdit,
  onAdd,
  actions,
  renderExpanded,
  bulkActions,
  viewKey,
  pageSize: initialPageSize = 25,
  virtual = false,
  rowHeight = 40,
  emptyTitle = "No records yet",
  emptyBody = "There is nothing here yet. Create one to get started.",
  emptyAction,
}: {
  rows: T[];
  columns: DataTableColumn<T>[];
  rowKey?: (row: T) => string;
  onEdit?: (r: T) => void;
  onAdd?: () => void;
  actions?: (r: T) => ReactNode;
  renderExpanded?: (row: T) => ReactNode;
  bulkActions?: DataTableBulkAction<T>[];
  /** Enables saved views, persisted locally under this key. */
  viewKey?: string;
  pageSize?: number;
  /** Windowed rendering for very long lists (disables expansion). */
  virtual?: boolean;
  rowHeight?: number;
  emptyTitle?: string;
  emptyBody?: string;
  emptyAction?: ReactNode;
}) {
  const [sortKey, setSortKey] = useState("");
  const [sortDir, setSortDir] = useState<"asc" | "desc">("asc");
  const [filter, setFilter] = useState("");
  const [hidden, setHidden] = useState<string[]>([]);
  const [page, setPage] = useState(0);
  const [pageSize, setPageSize] = useState(initialPageSize);
  const [selected, setSelected] = useState<Set<string>>(new Set());
  const [expanded, setExpanded] = useState<Set<string>>(new Set());
  const [widths, setWidths] = useState<Record<string, number>>({});
  const [menuOpen, setMenuOpen] = useState<"columns" | "views" | null>(null);
  const [viewName, setViewName] = useState("");
  const [views, setViews] = useState<SavedView[]>(() => {
    if (!viewKey) return [];
    try {
      return JSON.parse(localStorage.getItem("aip.datatable.views." + viewKey) || "[]");
    } catch {
      return [];
    }
  });
  const [scrollTop, setScrollTop] = useState(0);
  const keyOf = (row: T, i: number) => (rowKey ? rowKey(row) : String(row.id ?? i));

  const visibleCols = columns.filter((c) => !hidden.includes(c.key));
  const filtered = useMemo(() => {
    const q = filter.trim().toLowerCase();
    let out = q
      ? rows.filter((r) =>
          columns.some((c) => cellText(r, c).toLowerCase().includes(q)),
        )
      : [...rows];
    if (sortKey) {
      const col = columns.find((c) => c.key === sortKey);
      const dir = sortDir === "asc" ? 1 : -1;
      out = [...out].sort((a, b) => {
        const av = col?.sortValue ? col.sortValue(a) : a[sortKey];
        const bv = col?.sortValue ? col.sortValue(b) : b[sortKey];
        if (typeof av === "number" && typeof bv === "number") return (av - bv) * dir;
        return String(av ?? "").localeCompare(String(bv ?? "")) * dir;
      });
    }
    return out;
  }, [rows, columns, filter, sortKey, sortDir]);

  const pageCount = Math.max(1, Math.ceil(filtered.length / pageSize));
  const safePage = Math.min(page, pageCount - 1);
  const pageRows = filtered.slice(safePage * pageSize, safePage * pageSize + pageSize);

  // Windowed (virtual) rendering: only the visible slice of the page rows.
  const useVirtual = virtual && filtered.length > 100;
  const visStart = useVirtual
    ? Math.max(0, Math.floor(scrollTop / rowHeight) - 5)
    : 0;
  const visEnd = useVirtual
    ? Math.min(pageRows.length, visStart + Math.ceil(420 / rowHeight) + 10)
    : pageRows.length;
  const shownRows = pageRows.slice(visStart, visEnd);

  const selectedOnPage = pageRows.filter((r, i) => selected.has(keyOf(r, safePage * pageSize + i)));
  const allSelected = pageRows.length > 0 && selectedOnPage.length === pageRows.length;
  const toggleSelect = (row: T, i: number) => {
    const k = keyOf(row, safePage * pageSize + i);
    setSelected((prev) => {
      const next = new Set(prev);
      if (next.has(k)) next.delete(k);
      else next.add(k);
      return next;
    });
  };
  const toggleSelectAll = () => {
    setSelected((prev) => {
      const next = new Set(prev);
      if (allSelected) pageRows.forEach((r, i) => next.delete(keyOf(r, safePage * pageSize + i)));
      else pageRows.forEach((r, i) => next.add(keyOf(r, safePage * pageSize + i)));
      return next;
    });
  };
  const toggleSort = (col: DataTableColumn<T>) => {
    if (col.sortable === false) return;
    if (sortKey !== col.key) {
      setSortKey(col.key);
      setSortDir("asc");
    } else if (sortDir === "asc") setSortDir("desc");
    else setSortKey("");
    setPage(0);
  };
  const pinOffset = (col: DataTableColumn<T>): number => {
    if (col.pin !== "left") return 0;
    let offset = bulkActions ? 36 : 0;
    if (renderExpanded && !useVirtual) offset += 36;
    for (const c of columns) {
      if (c === col) break;
      if (c.pin === "left" && !hidden.includes(c.key)) offset += widths[c.key] || c.width || 140;
    }
    return offset;
  };
  const persistViews = (next: SavedView[]) => {
    setViews(next);
    if (viewKey) localStorage.setItem("aip.datatable.views." + viewKey, JSON.stringify(next));
  };
  const saveView = () => {
    const name = viewName.trim();
    if (!name) return;
    persistViews([
      ...views.filter((v) => v.name !== name),
      { name, sortKey, sortDir, filter, hidden, pageSize },
    ]);
    setViewName("");
    setMenuOpen(null);
  };
  const applyView = (v: SavedView) => {
    setSortKey(v.sortKey);
    setSortDir(v.sortDir);
    setFilter(v.filter);
    setHidden(v.hidden);
    setPageSize(v.pageSize);
    setPage(0);
    setMenuOpen(null);
  };
  const exportCsv = () => {
    const blob = new Blob([toCsv(filtered as Row[], visibleCols as DataTableColumn<Row>[])], {
      type: "text/csv",
    });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = (viewKey || "table") + "-export.csv";
    a.click();
    URL.revokeObjectURL(url);
  };
  const startResize = (e: React.PointerEvent, col: DataTableColumn<T>) => {
    e.preventDefault();
    e.stopPropagation();
    const startX = e.clientX;
    const startW = widths[col.key] || col.width || 140;
    const move = (ev: PointerEvent) => {
      setWidths((w) => ({ ...w, [col.key]: Math.max(64, startW + ev.clientX - startX) }));
    };
    const up = () => {
      window.removeEventListener("pointermove", move);
      window.removeEventListener("pointerup", up);
    };
    window.addEventListener("pointermove", move);
    window.addEventListener("pointerup", up);
  };
  const renderCell = (row: T, col: DataTableColumn<T>) => {
    if (col.render) return col.render(row);
    const v = row[col.key];
    if (["status", "priority", "type", "region", "role"].includes(col.key)) {
      return <Badge tone={statusTone(v)}>{String(v ?? "—")}</Badge>;
    }
    if (typeof v === "object" && v !== null) return pretty(v);
    return String(v ?? "—");
  };

  return (
    <div className="data-table-wrap">
      <div className="toolbar data-table-toolbar">
        <SearchField value={filter} onChange={(v) => { setFilter(v); setPage(0); }} placeholder="Filter rows…" ariaLabel="Filter table rows" />
        <span className="muted data-table-count" aria-live="polite">
          {filtered.length} of {rows.length} rows
        </span>
        <span className="data-table-spacer" />
        {onAdd && (
          <button type="button" onClick={onAdd}>
            <Plus size={15} /> Add record
          </button>
        )}
        <button type="button" onClick={exportCsv} disabled={!filtered.length}>
          <Download size={15} /> Export CSV
        </button>
        <button
          type="button"
          aria-expanded={menuOpen === "columns"}
          onClick={() => setMenuOpen(menuOpen === "columns" ? null : "columns")}
        >
          <Columns3 size={15} /> Columns
        </button>
        {viewKey && (
          <button
            type="button"
            aria-expanded={menuOpen === "views"}
            onClick={() => setMenuOpen(menuOpen === "views" ? null : "views")}
          >
            <Save size={15} /> Views
          </button>
        )}
      </div>
      {menuOpen === "columns" && (
        <div className="data-table-menu" role="group" aria-label="Column visibility">
          {columns.filter((c) => c.hideable !== false).map((c) => (
            <label key={c.key}>
              <input
                type="checkbox"
                checked={!hidden.includes(c.key)}
                onChange={() =>
                  setHidden((h) =>
                    h.includes(c.key) ? h.filter((k) => k !== c.key) : [...h, c.key],
                  )
                }
              />
              {c.header || c.key}
            </label>
          ))}
          <button type="button" className="ghost" onClick={() => setMenuOpen(null)}>
            Done
          </button>
        </div>
      )}
      {menuOpen === "views" && viewKey && (
        <div className="data-table-menu" role="group" aria-label="Saved views">
          {views.length === 0 && <p className="muted">No saved views yet.</p>}
          {views.map((v) => (
            <div key={v.name} className="data-table-view-row">
              <button type="button" className="ghost" onClick={() => applyView(v)}>
                {v.name}
              </button>
              <button
                type="button"
                className="icon-button"
                aria-label={"Delete view " + v.name}
                onClick={() => persistViews(views.filter((x) => x.name !== v.name))}
              >
                <Trash2 size={14} />
              </button>
            </div>
          ))}
          <div className="data-table-view-save">
            <input
              value={viewName}
              onChange={(e) => setViewName(e.target.value)}
              placeholder="View name"
              aria-label="Saved view name"
            />
            <button type="button" className="primary" disabled={!viewName.trim()} onClick={saveView}>
              Save current view
            </button>
          </div>
        </div>
      )}
      {bulkActions && selected.size > 0 && (
        <div className="data-table-bulk" role="status">
          <span>
            <b>{selected.size}</b> selected
          </span>
          {bulkActions.map((a) => {
            const selRows = rows.filter((r, i) => selected.has(keyOf(r, i)));
            return (
              <button
                key={a.label}
                type="button"
                className={a.danger ? "danger" : ""}
                disabled={a.disabled?.(selRows)}
                onClick={async () => {
                  await a.onAction(selRows);
                  setSelected(new Set());
                }}
              >
                {a.label}
              </button>
            );
          })}
          <button type="button" className="ghost" onClick={() => setSelected(new Set())}>
            Clear selection
          </button>
        </div>
      )}
      {!filtered.length ? (
        <EmptyState
          title={emptyTitle}
          body={filter ? "No rows match this filter. Clear it to see everything." : emptyBody}
          action={
            filter ? (
              <button type="button" onClick={() => setFilter("")}>
                Clear filter
              </button>
            ) : (
              emptyAction
            )
          }
        />
      ) : (
        <div
          className="table-scroll data-table-scroll"
          onScroll={useVirtual ? (e) => setScrollTop(e.currentTarget.scrollTop) : undefined}
        >
          <table className="data-table">
            <thead>
              <tr>
                {bulkActions && (
                  <th className="data-table-check" aria-label="Select all rows">
                    <input
                      type="checkbox"
                      checked={allSelected}
                      onChange={toggleSelectAll}
                      aria-label="Select all rows on this page"
                    />
                  </th>
                )}
                {renderExpanded && !useVirtual && <th className="data-table-check" aria-label="Expand" />}
                {visibleCols.map((c) => (
                  <th
                    key={c.key}
                    scope="col"
                    aria-sort={
                      sortKey === c.key ? (sortDir === "asc" ? "ascending" : "descending") : "none"
                    }
                    style={{
                      width: widths[c.key] || c.width,
                      textAlign: c.align === "right" ? "right" : undefined,
                      ...(c.pin === "left"
                        ? { position: "sticky", left: pinOffset(c), zIndex: 2, background: "var(--bg-sunken)" }
                        : {}),
                    }}
                  >
                    <button
                      type="button"
                      className="data-table-sort"
                      onClick={() => toggleSort(c)}
                      title={c.sortable === false ? c.header || c.key : "Sort by " + (c.header || c.key)}
                    >
                      {c.header || c.key}
                      {sortKey === c.key ? (
                        sortDir === "asc" ? <ArrowUp size={13} /> : <ArrowDown size={13} />
                      ) : (
                        <ArrowUpDown size={13} className="data-table-sort-hint" />
                      )}
                    </button>
                    <span
                      className="data-table-resizer"
                      role="separator"
                      aria-orientation="vertical"
                      aria-label={"Resize column " + (c.header || c.key)}
                      onPointerDown={(e) => startResize(e, c)}
                    >
                      <GripVertical size={12} />
                    </span>
                  </th>
                ))}
                {(onEdit || actions) && <th scope="col">Actions</th>}
              </tr>
            </thead>
            <tbody>
              {useVirtual && visStart > 0 && (
                <tr className="data-table-spacer-row" aria-hidden="true">
                  <td colSpan={visibleCols.length + 2} style={{ height: visStart * rowHeight, padding: 0, border: 0 }} />
                </tr>
              )}
              {shownRows.map((row, i) => {
                const idx = safePage * pageSize + visStart + i;
                const k = keyOf(row, idx);
                const isOpen = expanded.has(k);
                return (
                  <Fragment key={k}>
                    <tr className={selected.has(k) ? "data-table-selected" : ""}>
                      {bulkActions && (
                        <td className="data-table-check">
                          <input
                            type="checkbox"
                            checked={selected.has(k)}
                            onChange={() => toggleSelect(row, idx)}
                            aria-label={"Select row " + (idx + 1)}
                          />
                        </td>
                      )}
                      {renderExpanded && !useVirtual && (
                        <td className="data-table-check">
                          <button
                            type="button"
                            className="icon-button"
                            aria-label={isOpen ? "Collapse row" : "Expand row"}
                            aria-expanded={isOpen}
                            onClick={() =>
                              setExpanded((prev) => {
                                const next = new Set(prev);
                                if (next.has(k)) next.delete(k);
                                else next.add(k);
                                return next;
                              })
                            }
                          >
                            <ChevronDown size={15} style={{ transform: isOpen ? "rotate(180deg)" : undefined }} />
                          </button>
                        </td>
                      )}
                      {visibleCols.map((c) => (
                        <td
                          key={c.key}
                          title={cellText(row, c)}
                          style={{
                            textAlign: c.align === "right" ? "right" : undefined,
                            ...(c.pin === "left"
                              ? { position: "sticky", left: pinOffset(c), zIndex: 1, background: "var(--panel)" }
                              : {}),
                          }}
                        >
                          {renderCell(row, c)}
                        </td>
                      ))}
                      {(onEdit || actions) && (
                        <td>
                          <div className="row-actions">
                            {actions?.(row)}
                            {onEdit && (
                              <button
                                className="icon-button"
                                title="Edit record"
                                onClick={() => onEdit(row)}
                              >
                                <ChevronRight size={16} />
                              </button>
                            )}
                          </div>
                        </td>
                      )}
                    </tr>
                    {isOpen && renderExpanded && (
                      <tr key={k + "-expanded"} className="data-table-expanded">
                        <td colSpan={visibleCols.length + (bulkActions ? 1 : 0) + 1 + ((onEdit || actions) ? 1 : 0)}>
                          {renderExpanded(row)}
                        </td>
                      </tr>
                    )}
                  </Fragment>
                );
              })}
              {useVirtual && visEnd < pageRows.length && (
                <tr className="data-table-spacer-row" aria-hidden="true">
                  <td colSpan={visibleCols.length + 2} style={{ height: (pageRows.length - visEnd) * rowHeight, padding: 0, border: 0 }} />
                </tr>
              )}
            </tbody>
          </table>
        </div>
      )}
      <div className="data-table-footer">
        <span className="muted">
          Page {safePage + 1} of {pageCount} · {filtered.length} rows
        </span>
        <span className="data-table-spacer" />
        <label>
          Rows per page
          <select
            value={pageSize}
            onChange={(e) => { setPageSize(Number(e.target.value)); setPage(0); }}
            aria-label="Rows per page"
          >
            {[10, 25, 50, 100].map((n) => (
              <option key={n} value={n}>{n}</option>
            ))}
          </select>
        </label>
        <button type="button" disabled={safePage === 0} onClick={() => setPage(0)}>
          First
        </button>
        <button type="button" disabled={safePage === 0} onClick={() => setPage(safePage - 1)}>
          Previous
        </button>
        <button type="button" disabled={safePage >= pageCount - 1} onClick={() => setPage(safePage + 1)}>
          Next
        </button>
      </div>
    </div>
  );
}

/* ------------------------------------------------------------------ */
/* Status bar (§5, 26px) + NotificationCenter (§17/§32) + Toasts.     */
/* ------------------------------------------------------------------ */

export function StatusBar({
  connected,
  connectionLabel,
  environment,
  environmentDetail,
  busy,
  jobsLabel,
  onOpenAssistant,
  assistantOpen,
  version,
}: {
  connected: boolean;
  connectionLabel: string;
  environment: string;
  environmentDetail?: string;
  busy: boolean;
  jobsLabel: string;
  onOpenAssistant: () => void;
  assistantOpen: boolean;
  version?: string;
}) {
  const envSlug = environment.toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "");
  const isProd = envSlug === "prod" || envSlug === "production";
  return (
    <footer className="status-bar" role="contentinfo" aria-label="Status bar">
      <span className="status-bar-item" title={connectionLabel}>
        <span className={"status-dot " + (connected ? "ok" : "bad")} aria-hidden="true" />
        {connectionLabel}
      </span>
      <span className="status-bar-sep" aria-hidden="true">|</span>
      <span
        className={"status-bar-item env-indicator env-" + envSlug + (isProd ? " env-prod" : "")}
        title={environmentDetail || "Active environment: " + environment}
      >
        <span className="env-icon" aria-hidden="true">{isProd ? "▲" : "●"}</span>
        <span className="env-label">{environment}</span>
      </span>
      <span className="status-bar-sep" aria-hidden="true">|</span>
      <span className="status-bar-item" title={jobsLabel}>
        {busy ? <LoaderCircle size={12} className="spin" aria-hidden="true" /> : <Check size={12} aria-hidden="true" />}
        {busy ? "Working…" : jobsLabel}
      </span>
      <span className="status-bar-spacer" />
      {version && <span className="status-bar-item muted">{version}</span>}
      <button
        type="button"
        className="status-bar-ai"
        onClick={onOpenAssistant}
        aria-expanded={assistantOpen}
        title="AI assistant (Ctrl+Shift+A)"
      >
        <Sparkles size={13} /> AI Assistant
      </button>
    </footer>
  );
}

export type NotificationItem = {
  id: string;
  title: string;
  body?: string;
  time?: string;
  read?: boolean;
  kind?: string;
};

export function NotificationCenter({
  open,
  notifications,
  onClose,
  onMarkRead,
  onMarkAllRead,
  onOpenMonitoring,
}: {
  open: boolean;
  notifications: NotificationItem[];
  onClose: () => void;
  onMarkRead: (id: string) => void;
  onMarkAllRead: () => void;
  onOpenMonitoring: () => void;
}) {
  const unread = notifications.filter((n) => !n.read).length;
  useEffect(() => {
    if (!open) return;
    const key = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    window.addEventListener("keydown", key);
    return () => window.removeEventListener("keydown", key);
  }, [open, onClose]);
  if (!open) return null;
  return (
    <div
      className="notification-center"
      role="dialog"
      aria-label="Notifications"
      aria-modal="false"
    >
      <div className="notification-center-head">
        <h2>
          <Bell size={16} /> Notifications
          {unread > 0 && <Badge tone="blue">{unread} unread</Badge>}
        </h2>
        <div>
          <button type="button" className="ghost" disabled={unread === 0} onClick={onMarkAllRead}>
            Mark all read
          </button>
          <button type="button" className="icon-button" aria-label="Close notifications" onClick={onClose}>
            <X size={15} />
          </button>
        </div>
      </div>
      {notifications.length === 0 ? (
        <EmptyState
          icon={<Bell size={20} />}
          title="No notifications"
          body="Failed builds, pending approvals, expired connections and other actionable events will appear here — not as popups."
        />
      ) : (
        <ul className="notification-list">
          {notifications.map((n) => (
            <li key={n.id} className={n.read ? "" : "unread"}>
              <button
                type="button"
                className="notification-item"
                onClick={() => onMarkRead(n.id)}
                aria-label={(n.read ? "" : "Unread: ") + n.title}
              >
                <span className="notification-title">{n.title}</span>
                {n.body && <span className="notification-body">{n.body}</span>}
                <span className="notification-meta">
                  {n.kind && <span>{n.kind}</span>}
                  {n.time && <time dateTime={n.time}>{timeAgo(n.time)}</time>}
                </span>
              </button>
            </li>
          ))}
        </ul>
      )}
      <div className="notification-center-foot">
        <button type="button" onClick={onOpenMonitoring}>
          View all in Monitoring <ChevronRight size={14} />
        </button>
      </div>
    </div>
  );
}

/** Brief, non-critical confirmations. Critical failures NEVER live only
 * here — they use the persistent notice banner in App. */
export type ToastItem = { id: string; message: string; tone?: "success" | "error" | "info" };
export function Toasts({ toasts }: { toasts: ToastItem[] }) {
  if (!toasts.length) return null;
  return (
    <div className="toast-stack" role="status" aria-live="polite">
      {toasts.map((t) => (
        <div key={t.id} className={"toast " + (t.tone || "info")}>
          {t.tone === "error" ? <X size={14} /> : <Check size={14} />}
          {t.message}
        </div>
      ))}
    </div>
  );
}

/* ------------------------------------------------------------------ */
/* AIAssistant — MANDATORY persistent bottom assistant (§§14–17).     */
/* Foundation owns launcher / dock / shell + context plumbing. The   */
/* chat itself is `children` (ChatPanel today); the ai-workspace      */
/* builder redesigns Chat.tsx to work standalone AND docked. The      */
/* assistant NEVER auto-pops up; position + size persist locally.     */
/* ------------------------------------------------------------------ */

export type AIAssistantMode = "closed" | "panel" | "right" | "bottom" | "full";
export type AIContextItem = { id: string; label: string; detail?: string };
export type AISuggestion = { label: string };
export type AIProviderStatus =
  | "Connected"
  | "Connecting"
  | "Authentication Required"
  | "Unavailable"
  | "Rate Limited"
  | "Error"
  | "Fallback";

const PROVIDER_TONE: Record<AIProviderStatus, string> = {
  Connected: "green",
  Connecting: "amber",
  "Authentication Required": "amber",
  Unavailable: "red",
  "Rate Limited": "amber",
  Error: "red",
  Fallback: "neutral",
};

export function AIAssistant({
  mode,
  onModeChange,
  side,
  onSideChange,
  context,
  onRemoveContext,
  suggestions,
  onSuggestion,
  pendingPrompt,
  onCopyPendingPrompt,
  onDismissPendingPrompt,
  providerName,
  providerStatus,
  onOpenWorkspace,
  unreadCount = 0,
  children,
}: {
  mode: AIAssistantMode;
  onModeChange: (mode: AIAssistantMode) => void;
  side: "right" | "left";
  onSideChange: (side: "right" | "left") => void;
  context: AIContextItem[];
  onRemoveContext: (id: string) => void;
  suggestions: AISuggestion[];
  onSuggestion: (label: string) => void;
  pendingPrompt: string;
  onCopyPendingPrompt: () => void;
  onDismissPendingPrompt: () => void;
  providerName: string;
  providerStatus: AIProviderStatus;
  onOpenWorkspace: () => void;
  unreadCount?: number;
  children?: ReactNode;
}) {
  const [panelSize, setPanelSize] = useState<{ w: number; h: number }>(() => {
    try {
      const saved = JSON.parse(localStorage.getItem("aip.ai-dock.size") || "null");
      if (saved && typeof saved.w === "number" && typeof saved.h === "number") return saved;
    } catch {
      /* fall through to defaults */
    }
    return { w: 400, h: 520 };
  });
  const [rightWidth, setRightWidth] = useState(() => {
    try {
      return Number(localStorage.getItem("aip.ai-dock.rightWidth") || 420);
    } catch {
      return 420;
    }
  });
  const [bottomHeight, setBottomHeight] = useState(() => {
    try {
      return Number(localStorage.getItem("aip.ai-dock.bottomHeight") || 320);
    } catch {
      return 320;
    }
  });
  useEffect(() => {
    document.documentElement.style.setProperty("--ai-dock-right-width", rightWidth + "px");
  }, [rightWidth]);
  useEffect(() => {
    document.documentElement.style.setProperty("--ai-dock-bottom-height", bottomHeight + "px");
  }, [bottomHeight]);

  const persistSize = (w: number, h: number) =>
    localStorage.setItem("aip.ai-dock.size", JSON.stringify({ w, h }));
  const startDragResize = (
    e: React.PointerEvent,
    kind: "panel" | "right" | "bottom",
  ) => {
    e.preventDefault();
    const startX = e.clientX;
    const startY = e.clientY;
    const startW = kind === "panel" ? panelSize.w : rightWidth;
    const startH = kind === "panel" ? panelSize.h : bottomHeight;
    const move = (ev: PointerEvent) => {
      if (kind === "panel") {
        const w = Math.min(720, Math.max(320, startW + (side === "right" ? startX - ev.clientX : ev.clientX - startX)));
        const h = Math.min(window.innerHeight - 120, Math.max(320, startH + (startY - ev.clientY)));
        setPanelSize({ w, h });
        persistSize(w, h);
      } else if (kind === "right") {
        const w = Math.min(640, Math.max(320, startW + (side === "right" ? startX - ev.clientX : ev.clientX - startX)));
        setRightWidth(w);
        localStorage.setItem("aip.ai-dock.rightWidth", String(w));
      } else {
        const h = Math.min(window.innerHeight - 160, Math.max(200, startH + (startY - ev.clientY)));
        setBottomHeight(h);
        localStorage.setItem("aip.ai-dock.bottomHeight", String(h));
      }
    };
    const up = () => {
      window.removeEventListener("pointermove", move);
      window.removeEventListener("pointerup", up);
    };
    window.addEventListener("pointermove", move);
    window.addEventListener("pointerup", up);
  };

  const header = (
    <div className="ai-dock-head">
      <span className="ai-dock-title">
        <Sparkles size={16} /> AI Assistant
        <Badge tone="purple">AI</Badge>
      </span>
      <span className="ai-dock-provider" title={"Provider: " + providerName}>
        {providerName} · <Badge tone={PROVIDER_TONE[providerStatus]}>{providerStatus}</Badge>
      </span>
      <span className="ai-dock-spacer" />
      <button
        type="button"
        className="icon-button"
        aria-label="Dock to the other side"
        title={"Dock " + (side === "right" ? "left" : "right")}
        onClick={() => onSideChange(side === "right" ? "left" : "right")}
      >
        <PanelRight size={15} style={{ transform: side === "left" ? "scaleX(-1)" : undefined }} />
      </button>
      {mode !== "right" && (
        <button
          type="button"
          className="icon-button"
          aria-label="Dock as right-side assistant"
          title="Dock right"
          onClick={() => onModeChange("right")}
        >
          <PanelRight size={15} />
        </button>
      )}
      {mode !== "bottom" && (
        <button
          type="button"
          className="icon-button"
          aria-label="Dock to the bottom"
          title="Dock bottom"
          onClick={() => onModeChange("bottom")}
        >
          <PanelBottom size={15} />
        </button>
      )}
      {mode !== "full" && (
        <button
          type="button"
          className="icon-button"
          aria-label="Open full-screen AI workspace"
          title="Full screen"
          onClick={() => onModeChange("full")}
        >
          <Maximize2 size={15} />
        </button>
      )}
      {mode !== "panel" && (
        <button
          type="button"
          className="icon-button"
          aria-label="Minimize to compact panel"
          title="Compact panel"
          onClick={() => onModeChange("panel")}
        >
          <Minimize2 size={15} />
        </button>
      )}
      <button
        type="button"
        className="icon-button"
        aria-label="Close AI assistant"
        title="Close (Esc)"
        onClick={() => onModeChange("closed")}
      >
        <X size={15} />
      </button>
    </div>
  );

  const contextBlock = (
    <div className="ai-context">
      <div className="ai-context-label">
        Context that will be sent — remove anything you do not want shared.
        Credentials are never sent.
      </div>
      <div className="ai-context-chips">
        {context.length === 0 && <span className="muted">No context attached.</span>}
        {context.map((c) => (
          <span key={c.id} className="chip ai-context-chip">
            {c.label}
            {c.detail ? ": " + c.detail : ""}
            <button
              type="button"
              aria-label={"Remove context " + c.label}
              onClick={() => onRemoveContext(c.id)}
            >
              <X size={12} />
            </button>
          </span>
        ))}
      </div>
      {suggestions.length > 0 && (
        <div className="ai-suggestions">
          {suggestions.map((s) => (
            <button key={s.label} type="button" className="chip" onClick={() => onSuggestion(s.label)}>
              {s.label}
            </button>
          ))}
        </div>
      )}
      {pendingPrompt && (
        <div className="ai-pending-prompt" role="status">
          <span>{pendingPrompt}</span>
          <button type="button" onClick={onCopyPendingPrompt}>
            <Copy size={13} /> Copy prompt
          </button>
          <button type="button" className="ghost" onClick={onDismissPendingPrompt}>
            Dismiss
          </button>
        </div>
      )}
    </div>
  );

  const body = (
    <div className="ai-dock-body">
      {children}
    </div>
  );

  return (
    <>
      {mode === "panel" && (
        <section
          className={"ai-dock ai-dock-panel ai-dock-" + side}
          role="dialog"
          aria-label="AI assistant"
          style={{ width: panelSize.w, height: panelSize.h }}
        >
          <div
            className="ai-resize-handle ai-resize-panel"
            role="separator"
            aria-orientation="vertical"
            aria-label="Resize assistant panel"
            onPointerDown={(e) => startDragResize(e, "panel")}
          />
          {header}
          {contextBlock}
          {body}
          <div className="ai-dock-foot">
            <button type="button" className="ghost" onClick={onOpenWorkspace}>
              Open full AI workspace <ChevronRight size={14} />
            </button>
          </div>
        </section>
      )}
      {mode === "right" && (
        <section
          className={"ai-dock ai-dock-right ai-dock-" + side}
          role="dialog"
          aria-label="AI assistant"
          style={{ width: rightWidth }}
        >
          <div
            className="ai-resize-handle ai-resize-right"
            role="separator"
            aria-orientation="vertical"
            aria-label="Resize assistant panel"
            onPointerDown={(e) => startDragResize(e, "right")}
          />
          {header}
          {contextBlock}
          {body}
          <div className="ai-dock-foot">
            <button type="button" className="ghost" onClick={onOpenWorkspace}>
              Open full AI workspace <ChevronRight size={14} />
            </button>
          </div>
        </section>
      )}
      {mode === "bottom" && (
        <section
          className="ai-dock ai-dock-bottom"
          role="dialog"
          aria-label="AI assistant"
          style={{ height: bottomHeight }}
        >
          <div
            className="ai-resize-handle ai-resize-bottom"
            role="separator"
            aria-orientation="horizontal"
            aria-label="Resize assistant panel"
            onPointerDown={(e) => startDragResize(e, "bottom")}
          />
          {header}
          {contextBlock}
          {body}
        </section>
      )}
      {mode === "full" && (
        <section className="ai-dock ai-dock-full" role="dialog" aria-label="AI assistant">
          {header}
          {contextBlock}
          {body}
          <div className="ai-dock-foot">
            <button type="button" className="ghost" onClick={onOpenWorkspace}>
              Open as AI Copilot page <ChevronRight size={14} />
            </button>
          </div>
        </section>
      )}
    </>
  );
}
