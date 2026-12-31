import { Component, lazy, Suspense, useEffect, useState, useCallback, useRef, useMemo, Fragment, type ComponentType, type ReactNode } from "react";
import {
  Activity,
  LayoutDashboard,
  Braces,
  Github,
  Send,
  Columns3,
  Users,
  FlaskConical,
  ShieldCheck,
  Network,
  Sparkles,
  Wrench,
  Settings,
  Search,
  LogOut,
  PlugZap,
  ArrowUpRight,
  Command,
  RefreshCw,
  MonitorSmartphone,
  Gauge,
  HeartPulse,
  Stethoscope,
  Bell,
  BookOpen,
  ChevronDown,
  ChevronRight,
  PanelLeftClose,
  PanelLeftOpen,
  PanelRightClose,
  PanelRightOpen,
  Star,
  Clock,
  PanelLeft,
  X,
  AlertTriangle,
  CheckCircle2,
  GitPullRequest,
  History,
  LoaderCircle,
} from "lucide-react";
import { request, post, save, resetCsrf, type Row } from "./api";
import { api as monitoringApi } from "./monitoring-api";
import { listOperations } from "./endpoint-model";
import { Badge, Panel, Editor, Records, Field } from "./components";
const Workspace = lazy(() => import("./pages").then(module => ({ default: module.Workspace })));
const Client = lazy(() => import("./pages").then(module => ({ default: module.Client })));
const TestLibrary = lazy(() => import("./pages").then(module => ({ default: module.TestLibrary })));
const Capacity = lazy(() => import("./pages").then(module => ({ default: module.Capacity })));
const Jira = lazy(() => import("./pages").then(module => ({ default: module.Jira })));
const Architecture = lazy(() => import("./pages").then(module => ({ default: module.Architecture })));
const Copilot = lazy(() => import("./pages").then(module => ({ default: module.Copilot })));
const Utilities = lazy(() => import("./pages").then(module => ({ default: module.Utilities })));
const Integrations = lazy(() => import("./pages").then(module => ({ default: module.Integrations })));
const GitHubPage = lazy(() => import("./pages").then(module => ({ default: module.GitHubPage })));
const Admin = lazy(() => import("./pages").then(module => ({ default: module.Admin })));
const ConnectionStudio = lazy(() => import("./ConnectionStudio").then(module => ({ default: module.ConnectionStudio })));
const KnowledgeTab = lazy(() => import("./Monitoring").then(module => ({ default: module.KnowledgeTab })));
const PipelineDesigner = lazy(() => import("./platform/EnterprisePages").then(m => ({ default: m.PipelineDesigner })));
const JUnitStudio = lazy(() => import("./platform/EnterprisePages").then(m => ({ default: m.JUnitStudio })));
const BddStudio = lazy(() => import("./platform/EnterprisePages").then(m => ({ default: m.BddStudio })));
const PlatformAdmin = lazy(() => import("./platform/EnterprisePages").then(m => ({ default: m.PlatformAdmin })));
const DeveloperStudio = lazy(() => import("./platform/DeveloperStudio").then(m => ({ default: m.DeveloperStudio })));
const Monitoring = lazy(() => import("./Monitoring").then(module => ({ default: module.Monitoring })));
class ModuleErrorBoundary extends Component<{ children: ReactNode; resetKey: string }, { error?: Error }> {
  state: { error?: Error } = {};
  static getDerivedStateFromError(error: Error) { return { error }; }
  componentDidUpdate(previous: { resetKey: string }) {
    if (previous.resetKey !== this.props.resetKey && this.state.error) this.setState({ error: undefined });
  }
  render() {
    if (!this.state.error) return this.props.children;
    return (
      <div className="module-error" role="alert">
        <ShieldCheck size={24} />
        <h2>This module could not be displayed.</h2>
        <p>The rest of Developer Platform is still available. Try reloading the module or navigating to another workspace area.</p>
        <details><summary>Technical details</summary><pre>{String(this.state.error.message || this.state.error)}</pre></details>
        <button type="button" className="primary" onClick={() => this.setState({ error: undefined })}>Retry module</button>
      </div>
    );
  }
}
import { supportsChat } from "./AiDraftReview";
import {
  Skeleton,
  PageHeader,
  Stat,
  EmptyState,
  DataTable,
  AIAssistant,
  StatusBar,
  NotificationCenter,
  Toasts,
  timeAgo,
  type AIAssistantMode,
  type AIContextItem,
  type AIProviderStatus,
  type NotificationItem,
  type ToastItem,
}  from "./components"
;
import { ConnectionHealth } from "./ConnectionHealth";
import { NetworkDiagnostics } from "./NetworkDiagnostics";
import { ChatPanel } from "./Chat";

/* ------------------------------------------------------------------ */
/* Local persistence helpers (preferences only — never live data).     */
/* ------------------------------------------------------------------ */
function loadJSON<T>(key: string, fallback: T): T {
  try {
    const raw = localStorage.getItem(key);
    return raw ? (JSON.parse(raw) as T) : fallback;
  } catch {
    return fallback;
  }
}
function saveJSON(key: string, value: unknown) {
  try {
    localStorage.setItem(key, JSON.stringify(value));
  } catch {
    /* storage unavailable — preferences simply do not persist */
  }
}

/* ------------------------------------------------------------------ */
/* Themes (§8): Light / Dark / System + optional High Contrast +
 * Compact / Standard / Comfortable density, persisted per user.
 * Applied at module scope (before first paint) so the theme never
 * flashes on startup; kept in sync by the effect in App. A one-line
 * inline script in index.html would remove even the pre-JS blank
 * flash — index.html is not owned by this chunk (see PR body).        */
/* ------------------------------------------------------------------ */
export type ThemePref = "light" | "dark" | "system";
export type DensityPref = "compact" | "standard" | "comfortable";
function applyThemeClasses(theme: ThemePref, density: DensityPref, hc: boolean) {
  if (typeof document === "undefined") return;
  const prefersDark =
    typeof window !== "undefined" &&
    typeof window.matchMedia === "function" &&
    window.matchMedia("(prefers-color-scheme: dark)").matches;
  const dark = theme === "dark" || (theme === "system" && prefersDark);
  document.documentElement.classList.toggle("dark", dark);
  document.documentElement.classList.toggle("density-compact", density === "compact");
  document.documentElement.classList.toggle("density-standard", density === "standard");
  document.documentElement.classList.toggle("density-comfortable", density === "comfortable");
  document.documentElement.classList.toggle("hc", hc);
}
const storedTheme = loadJSON<ThemePref>("aip.theme", "system");
const storedDensity = loadJSON<DensityPref>("aip.density", "standard");
const storedHc = loadJSON<boolean>("aip.high-contrast", false);
applyThemeClasses(storedTheme, storedDensity, storedHc);

/* ------------------------------------------------------------------ */
/* Navigation map v2 (§12 — existing pages ONLY, no placeholders).    */
/* Page keys are the `page` state strings — DO NOT rename them.       */
/* Data / Automation groups have no pages yet and are NOT rendered.   */
/* ------------------------------------------------------------------ */
type IconType = ComponentType<{ size?: number | string; className?: string }>;
const NAV_GROUPS: { studio: string; pages: { key: string; Icon: IconType }[] }[] = [
  { studio: "Home", pages: [{ key: "Dashboard", Icon: LayoutDashboard }] },
  { studio: "Developer Studio", pages: [{ key: "Story Workspace", Icon: LayoutDashboard }] },
  {
    studio: "Development",
    pages: [
      { key: "API Workspace", Icon: Braces },
      { key: "Request Studio", Icon: Send },
      { key: "GitHub", Icon: Github },
      { key: "Jira", Icon: Columns3 },
      { key: "Team Capacity", Icon: Users },
      { key: "Dev Utilities", Icon: Wrench },
    ],
  },
  { studio: "Quality", pages: [{ key: "Test Library", Icon: FlaskConical }, { key: "JUnit Studio", Icon: FlaskConical }, { key: "BDD Studio", Icon: FlaskConical }] },
  { studio: "Pipelines", pages: [{ key: "Pipeline Designer", Icon: Network }] },
  {
    studio: "System Design",
    pages: [
      { key: "Architecture", Icon: Network },
      { key: "Governance", Icon: ShieldCheck },
    ],
  },
  { studio: "Operations", pages: [{ key: "Monitoring", Icon: Gauge }] },
  {
    studio: "Intelligence",
    pages: [
      { key: "AI Copilot", Icon: Sparkles },
      { key: "Knowledge", Icon: BookOpen },
    ],
  },
  {
    studio: "Integrations",
    pages: [
      { key: "Connection Studio", Icon: MonitorSmartphone },
      { key: "Integration Hub", Icon: PlugZap },
      { key: "Connection Health", Icon: HeartPulse },
      { key: "Network Diagnostics", Icon: Stethoscope },
    ],
  },
  { studio: "Administration", pages: [{ key: "Admin", Icon: Settings }, { key: "Platform Admin", Icon: ShieldCheck }] },
];
const FLAT_NAV = NAV_GROUPS.flatMap((g) =>
  g.pages.map((p) => ({ ...p, studio: g.studio })),
);
const STUDIO_OF: Record<string, string> = Object.fromEntries(
  FLAT_NAV.map((p) => [p.key, p.studio]),
);
const ICON_OF: Record<string, IconType> = Object.fromEntries(
  FLAT_NAV.map((p) => [p.key, p.Icon]),
);
/* g + letter quick navigation (§35 + §12 keyboard navigation). */
const QUICK_NAV: Record<string, string> = {
  d: "Dashboard",
  w: "API Workspace",
  r: "Request Studio",
  g: "GitHub",
  j: "Jira",
  y: "Team Capacity",
  u: "Dev Utilities",
  t: "Test Library",
  a: "Architecture",
  v: "Governance",
  m: "Monitoring",
  c: "AI Copilot",
  k: "Knowledge",
  s: "Connection Studio",
  i: "Integration Hub",
  h: "Connection Health",
  n: "Admin",
};
const descriptions: Record<string, string> = {
  Dashboard: "Engineering Home — your delivery health, connected.",
  "Story Workspace": "One story, one workspace, one delivery pipeline.",
  "API Workspace": "Design, review and evolve your API contracts.",
  "Request Studio": "Build requests. Validate behavior. Ship with confidence.",
  "Test Library": "Reusable cases with version history and execution evidence.",
  GitHub: "Explore repositories and approve changes before they run.",
  Jira: "Turn delivery signals into a focused sprint.",
  "Team Capacity": "Plan with real availability across regions and roles.",
  Governance: "Keep every contract measurable and reviewable.",
  Architecture: "Make the system visible, one diagram at a time.",
  "AI Copilot": "Bring your own intelligence. Keep your context.",
  "Dev Utilities": "The small tools that keep engineering moving.",
  "Integration Hub":
    "One control plane for your tools, credentials and agents.",
  "Connection Studio":
    "Pair your own apps, record flows and activate chat connectors.",
  "Connection Health": "Every connection's live status, in one place.",
  "Network Diagnostics":
    "What is actually blocked on this network — browser, proxy, CA, reachability — and which policy modes are active.",
  Monitoring:
    "Compare over time, schedule reports, alert on what matters, investigate with AI.",
  Knowledge: "Search past resolutions, incidents and chats — with sources.",
  Admin: "Access policies, encrypted secrets and traceable changes.",
  "Pipeline Designer": "Visual DAG pipelines with approval and quality gates.",
  "JUnit Studio": "Repository-aware JUnit generation for the application repo.",
  "BDD Studio": "Executable BDD generation for the separate BDD repo.",
  "Platform Admin": "Multi-user access grants and connector OAuth.",
};
const pageKinds: Record<string, string[]> = {
  Dashboard: ["tests", "runs", "stories", "integrations", "events", "connections", "ai-drafts", "report-definitions", "investigations", "alert-rules", "environments"],
  "API Workspace": ["environments", "collections", "tests", "runs"],
  "Request Studio": ["environments", "collections", "history"],
  "Test Library": ["environments", "tests", "suites", "plans", "runs", "integrations", "connections"],
  "Team Capacity": ["team", "sprints", "leaves", "holidays", "stories"],
  Jira: ["stories", "runs", "integrations", "connections"],
  Governance: ["rules", "governance-runs"],
  Architecture: ["diagrams"],
  "AI Copilot": ["integrations", "ai-drafts", "runs", "connections"],
  "Integration Hub": ["integrations", "events", "connections"],
  "Connection Studio": ["connections", "environments", "specs"],
  "Connection Health": ["connections"],
  "Network Diagnostics": [],
  Monitoring: ["connections"],
  GitHub: ["integrations", "connections"],
  Knowledge: [],
  Admin: [],
  "Pipeline Designer": [],
  "JUnit Studio": [],
  "BDD Studio": [],
  "Platform Admin": [],
};
export type WorkContext = {
  project: string;
  application: string;
  environment: string;
};
export type PageProps = {
  data: Record<string, Row[]>;
  reload: (kinds?: string[]) => Promise<void>;
  run: (fn: () => Promise<unknown>, kinds?: string[]) => Promise<any>;
  edit: (kind: string, row: Row) => void;
  spec: Row | undefined;
  setPage: (s: string) => void;
  selectSpec?: (id: string) => void;
  roles?: string[];
  explorerFocus?: {operation: string};
  /** Engineering Home extras (Dashboard only). */
  user?: Row | null;
  context?: WorkContext;
  favorites?: string[];
  recents?: string[];
  onToggleFavorite?: (page: string) => void;
  hiddenWidgets?: string[];
  onHideWidget?: (id: string) => void;
  onShowWidget?: (id: string) => void;
};

/* Suggested AI actions per workspace (§15). */
const AI_SUGGESTIONS: Record<string, string[]> = {
  "API Workspace": ["Explain this API", "Generate tests", "Identify breaking changes", "Review this contract"],
  "Request Studio": ["Explain this response", "Investigate this 401", "Generate assertions", "Compare responses"],
  Jira: ["Explain this story", "Generate an implementation plan", "Identify affected components", "Generate acceptance tests"],
  GitHub: ["Review this pull request", "Explain these changes", "Identify regression risks", "Recommend tests"],
  Monitoring: ["Explain this error", "Compare metrics with last week", "Investigate this anomaly", "Generate an incident summary"],
  "Connection Studio": ["Explain why the connection failed", "Guide me through authentication", "Diagnose browser startup", "Help configure this connector"],
};

function readList(key: string): string[] {
  try {
    const value = JSON.parse(localStorage.getItem(key) || "[]");
    return Array.isArray(value) ? value.filter(item => typeof item === "string") : [];
  } catch {
    return [];
  }
}
function writeList(key: string, value: string[]) {
  localStorage.setItem(key, JSON.stringify(value.slice(0, 12)));
}
export default function App() {
  const [user, setUser] = useState<Row | null>(null),
    [checking, setChecking] = useState(true),
    [page, setPage] = useState("Dashboard"),
    [data, setData] = useState<Record<string, Row[]>>({}),
    [specId, setSpecId] = useState(""),
    [theme, setTheme] = useState<ThemePref>(storedTheme),
    [density, setDensity] = useState<DensityPref>(storedDensity),
    [highContrast, setHighContrast] = useState(storedHc),
    [navCollapsed, setNavCollapsed] = useState(() => loadJSON<boolean>("aip.nav-collapsed", false)),
    [mobileNavOpen, setMobileNavOpen] = useState(false),
    [workspaceMenuOpen, setWorkspaceMenuOpen] = useState(false),
    [userMenuOpen, setUserMenuOpen] = useState(false),
    [collapsedGroups, setCollapsedGroups] = useState<string[]>(() => loadJSON<string[]>("aip.nav-groups.collapsed", [])),
    [favorites, setFavorites] = useState<string[]>(() => loadJSON<string[]>("aip.favorites", [])),
    [recents, setRecents] = useState<string[]>(() => loadJSON<string[]>("aip.recents", [])),
    [workspaces, setWorkspaces] = useState<{ name: string; page: string; context: WorkContext }[]>(() => loadJSON("aip.workspaces", [])),
    [workspaceName, setWorkspaceName] = useState(""),
    [context, setContext] = useState<WorkContext>(() => loadJSON<WorkContext>("aip.context", { project: "", application: "", environment: "" })),
    [explorerFocus, setExplorerFocus] = useState<{operation: string}>(),
    [notice, setNotice] = useState(""),
    [busy, setBusy] = useState(false),
    [editor, setEditor] = useState<{ kind: string; row: Row } | null>(null),
    [palette, setPalette] = useState(false),
    [knowledgeOpen, setKnowledgeOpen] = useState(false),
    [unread, setUnread] = useState(0),
    [notifications, setNotifications] = useState<Row[]>([]),
    [notificationsOpen, setNotificationsOpen] = useState(false),
    [sidebarCollapsed, setSidebarCollapsed] = useState(localStorage.getItem("sidebar-collapsed") === "true"),
    [navQuery, setNavQuery] = useState(""),
    [favoritePages, setFavoritePages] = useState<string[]>(() => readList("favorite-pages")),
    [recentPages, setRecentPages] = useState<string[]>(() => readList("recent-pages")),
    [openGroups, setOpenGroups] = useState<Record<string, boolean>>(() => {
      try { return JSON.parse(localStorage.getItem("navigation-groups") || "{}"); } catch { return {}; }
    }),
    [intelligenceOpen, setIntelligenceOpen] = useState(localStorage.getItem("intelligence-panel") === "open"),
    [environmentId, setEnvironmentId] = useState(localStorage.getItem("studio-environment-id") || ""),
    [commandIndex, setCommandIndex] = useState(0);
    const [paletteIndex, setPaletteIndex] = useState(0),
    [toasts, setToasts] = useState<ToastItem[]>([]),
    [aiMode, setAiMode] = useState<AIAssistantMode>(() => loadJSON<AIAssistantMode>("aip.ai-dock.mode", "closed")),
    [aiSide, setAiSide] = useState<"right" | "left">(() => loadJSON<"right" | "left">("aip.ai-dock.side", "right")),
    [pendingPrompt, setPendingPrompt] = useState(""),
    [removedContext, setRemovedContext] = useState<Set<string>>(new Set()),
    [showShortcuts, setShowShortcuts] = useState(false),
    [hiddenWidgets, setHiddenWidgets] = useState<string[]>(() => loadJSON<string[]>("aip.home-widgets", [])),
    [query, setQuery] = useState("");
  const toastId = useRef(0);
  const gPending = useRef<{ timer: number | null }>({ timer: null });

  const pushToast = useCallback((message: string, tone: ToastItem["tone"] = "success") => {
    const id = String(++toastId.current);
    setToasts((t) => [...t, { id, message, tone }]);
    setTimeout(() => setToasts((t) => t.filter((x) => x.id !== id)), 4000);
  }, []);

  const goTo = useCallback((next: string) => {
    setPage(next);
    setPalette(false);
    setQuery("");
    setNotificationsOpen(false);
    setMobileNavOpen(false);
    setWorkspaceMenuOpen(false);
    setUserMenuOpen(false);
    setRemovedContext(new Set());
    setRecents((prev) => {
      const nextList = [next, ...prev.filter((p) => p !== next)].slice(0, 8);
      saveJSON("aip.recents", nextList);
      return nextList;
    });
  }, []);

const toggleFavorite  
  = useCallback((key: string) => {
    setFavorites((prev) => {
      const next = prev.includes(key) ? prev.filter((p) => p !== key) : [...prev, key];
      saveJSON("aip.favorites", next);
      return next;
    });
  }, []);

  const updateContext = useCallback((patch: Partial<WorkContext>) => {
    setContext((prev) => {
      const next = { ...prev, ...patch };
      saveJSON("aip.context", next);
      return next;
    });
  }, []);

  useEffect(() => { setNotice(""); }, [page]);
  useEffect(() => {
    request("/session")
      .then(setUser)
      .catch(() => {})
      .finally(() => setChecking(false));
  }, []);
  useEffect(() => {
    // OAuth redirect lands on /#connection-studio?connected=<id>.
    const match = window.location.hash.match(/^#connection-studio(?:\?connected=([0-9a-f-]+))?/i);
    if (!match) return;
    setPage("Connection Studio");
    if (match[1]) setTimeout(() => setNotice("Connected successfully — finish setup in Connection Studio."), 0);
    history.replaceState(null, "", window.location.pathname + window.location.search);
  }, [user]);
  useEffect(() => {
    applyThemeClasses(theme, density, highContrast);
    saveJSON("aip.theme", theme);
    saveJSON("aip.density", density);
    saveJSON("aip.high-contrast", highContrast);
    if (theme !== "system") return;
    if (typeof window.matchMedia !== "function") return;
    const prefersDark = window.matchMedia("(prefers-color-scheme: dark)");
    const update = () => applyThemeClasses(theme, density, highContrast);
    prefersDark.addEventListener("change", update);
    return () => prefersDark.removeEventListener("change", update);
  }, [theme, density, highContrast]);
  useEffect(() => { saveJSON("aip.nav-collapsed", navCollapsed); }, [navCollapsed]);
  useEffect(() => { saveJSON("aip.nav-groups.collapsed", collapsedGroups); }, [collapsedGroups]);
  useEffect(() => { saveJSON("aip.ai-dock.mode", aiMode); }, [aiMode]);
  useEffect(() => { saveJSON("aip.ai-dock.side", aiSide); }, [aiSide]);

  /* Global keyboard shortcuts (§35): ⌘/Ctrl+K palette, ⌘/Ctrl+Shift+F
   * global search, ⌘/Ctrl+B toggle nav, ⌘/Ctrl+Shift+A AI assistant,
   * ⌘/Ctrl+Enter refresh current page, Esc closes topmost layer,
   * g + letter quick-nav, ? shortcuts dialog. ⌘/Ctrl+S is handled by
   * the Editor when one is open (save the artifact being edited). */
  useEffect(() => {
    document.body.dataset.density = density;
    localStorage.setItem("workspace-density", density);
  }, [density]);
  useEffect(() => {
    localStorage.setItem("sidebar-collapsed", String(sidebarCollapsed));
  }, [sidebarCollapsed]);
  useEffect(() => {
    localStorage.setItem("intelligence-panel", intelligenceOpen ? "open" : "closed");
  }, [intelligenceOpen]);
  useEffect(() => {
    localStorage.setItem("navigation-groups", JSON.stringify(openGroups));
  }, [openGroups]);
  useEffect(() => {
    if (!user) return;
    setRecentPages(current => {
      const next = [page, ...current.filter(item => item !== page)].slice(0, 5);
      writeList("recent-pages", next);
      return next;
    });
  }, [page, user]);
  useEffect(() => {
    if (environmentId) localStorage.setItem("studio-environment-id", environmentId);
    else localStorage.removeItem("studio-environment-id");
  }, [environmentId]);
  useEffect(() => {
    const media = window.matchMedia("(max-width: 900px)");
    const closeForDesktop = () => { if (!media.matches) setMobileNavOpen(false); };
    media.addEventListener("change", closeForDesktop);
    return () => media.removeEventListener("change", closeForDesktop);
  }, []);
  useEffect(() => {
    const closeMenus = (event: MouseEvent) => {
      const target = event.target as Element | null;
      if (!target?.closest?.(".top-actions")) {
        setWorkspaceMenuOpen(false);
        setUserMenuOpen(false);
      }
    };
    document.addEventListener("mousedown", closeMenus);
    return () => document.removeEventListener("mousedown", closeMenus);
  }, []);
  useEffect(() => {
    const isTyping = () => {
      const el = document.activeElement as HTMLElement | null;
      return !!el && (el.tagName === "INPUT" || el.tagName === "TEXTAREA" || el.tagName === "SELECT" || el.isContentEditable);
    };
    const key = (e: KeyboardEvent) => {
      const mod = e.ctrlKey || e.metaKey;
      if (mod && e.key.toLowerCase() === "k") {
        e.preventDefault();
        setPalette((p) => !p);
        setPaletteIndex(0);
        return;
      }
      if (mod && e.shiftKey && e.key.toLowerCase() === "f") {
        e.preventDefault();
        setPalette(true);
        setPaletteIndex(0);
        return;
      }
      if (mod && e.key.toLowerCase() === "b") {
        e.preventDefault();
        setNavCollapsed((c) => !c);
        return;
      }
      if (mod && e.shiftKey && e.key.toLowerCase() === "a") {
        e.preventDefault();
        setAiMode((m) => (m === "closed" ? "right" : "closed"));
        return;
      }
      if (mod && e.key === "Enter") {
        if (editor || palette) return;
        e.preventDefault();
        void reloadRef.current();
        return;
      }
      if (e.key === "Escape") {
        if (palette) { setPalette(false); return; }
        if (notificationsOpen) { setNotificationsOpen(false); return; }
        if (workspaceMenuOpen) { setWorkspaceMenuOpen(false); return; }
        if (userMenuOpen) { setUserMenuOpen(false); return; }
        if (mobileNavOpen) { setMobileNavOpen(false); return; }
        if (showShortcuts) { setShowShortcuts(false); return; }
        if (aiMode !== "closed") { setAiMode("closed"); return; }
        return;
      }
      if (isTyping() || mod || e.altKey) return;
      if (e.key === "?") {
        e.preventDefault();
        setShowShortcuts((s) => !s);
        return;
      }
      if (palette) return;
      if (e.key.toLowerCase() === "g") {
        if (gPending.current.timer) window.clearTimeout(gPending.current.timer);
        gPending.current.timer = window.setTimeout(() => { gPending.current.timer = null; }, 1200);
        return;
      }
      if (gPending.current.timer) {
        const target = QUICK_NAV[e.key.toLowerCase()];
        window.clearTimeout(gPending.current.timer);
        gPending.current.timer = null;
        if (target) {
          e.preventDefault();
          goTo(target);
        }
      }
    };
    window.addEventListener("keydown", key);
    return () => window.removeEventListener("keydown", key);
  }, [palette, notificationsOpen, workspaceMenuOpen, userMenuOpen, mobileNavOpen, showShortcuts, aiMode, editor, goTo]);

  const fetchSequence = useRef<Record<string, number>>({});
  const sessionSequence = useRef(0);
  const reload = useCallback(async (kinds = ["specs", ...(pageKinds[page] || [])]) => {
    const session = sessionSequence.current;
    const entries = await Promise.all([...new Set(kinds)].map(async kind => {
      const sequence = (fetchSequence.current[kind] || 0) + 1;
      fetchSequence.current[kind] = sequence;
      const rows = await request(
        kind === "environments" || kind === "ai-drafts" ? "/" + kind
          : kind === "connections" ? "/connections"
          : "/records/" + kind
      );
      return {kind, sequence, rows};
    }));
    if (session !== sessionSequence.current) return;
    setData(current => ({
      ...current,
      ...Object.fromEntries(entries.filter(entry => fetchSequence.current[entry.kind] === entry.sequence)
        .map(entry => [entry.kind, entry.rows])),
    }));
  }, [page]);
  const reloadRef = useRef(reload);
  reloadRef.current = reload;
  useEffect(() => {
    if (user) reload().catch(e => setNotice(String(e)));
  }, [user, reload]);
  useEffect(() => {
    if (!user) return;
    const poll = () => request("/notifications")
      .then((rows: Row[]) => {
        setNotifications(rows);
        setUnread(rows.filter(r => !r.readAt && !r.read_at).length);
      })
      .catch(() => {});
    poll();
    const timer = setInterval(poll, 30000);
    return () => clearInterval(timer);
  }, [user, page]);
  async function run(fn: () => Promise<unknown>, kinds?: string[]) {
    setBusy(true);
    setNotice("");
    try {
      const result = await fn();
      if (kinds?.length !== 0) await reload(kinds);
      setNotice("Saved successfully");
      return result;
    } catch (e) {
      setNotice(String(e));
      return undefined;
    } finally {
      setBusy(false);
    }
  }
  /* Derived working-context options (real data only): projects from
   * Jira story key prefixes, applications from spec names,
   * environments from environment records. These hooks must run
   * before the early returns below (Rules of Hooks). */
  const projectOptions = useMemo(() => {
    const s = new Set<string>();
    (data.stories || []).forEach((st) => {
      const m = String(st.key || "").match(/^([A-Z][A-Z0-9]+)-/);
      if (m) s.add(m[1]);
    });
    return [...s].sort();
  }, [data.stories]);
  const applicationOptions = useMemo(
    () => [...new Set((data.specs || []).map((s) => String(s.name || "")).filter(Boolean))].sort(),
    [data.specs],
  );
  const environmentOptions = useMemo(
    () => [...new Set((data.environments || []).map((e) => String(e.name || e.id || "")).filter(Boolean))].sort(),
    [data.environments],
  );
  const selectOptions = (options: string[], current: string) =>
    current && !options.includes(current) ? [current, ...options] : options;
  if (checking)
    return (
      <div className="loading-shell" role="status" aria-label="Loading workspace">
        <div className="loading-sidebar" aria-hidden="true">
          <Skeleton />
          <Skeleton />
          <Skeleton />
          <Skeleton />
          <Skeleton />
          <Skeleton />
        </div>
        <div className="loading-main">
          <Skeleton className="loading-topbar" />
          <div className="loading-page">
            <Skeleton className="loading-title" />
            <Skeleton className="loading-hero" />
            <div className="loading-stats" aria-hidden="true">
              <Skeleton className="loading-stat" />
              <Skeleton className="loading-stat" />
              <Skeleton className="loading-stat" />
              <Skeleton className="loading-stat" />
            </div>
          </div>
          <p className="muted loading-caption">
            <Activity className="spin" size={14} /> Loading workspace…
          </p>
        </div>
      </div>
    );
  if (!user) return <Login onLogin={setUser} />;
  const spec =
    (data.specs || []).find((s) => s.id === specId) || (data.specs || [])[0];
  const environmentProfiles = data.environments || [];
  const integrationRows = data.integrations || [];
  const enabledIntegrations = integrationRows.filter(row => row.enabled).length;
  const reviewItems = (data.specs || []).filter(row => row.status === "IN_REVIEW");
  const failedRuns = (data.runs || []).filter(row => row.status === "FAIL");
  const props: PageProps = {
    data,
    reload,
    run,
    edit: (kind, row) => setEditor({ kind, row }),
    spec,
    setPage: goTo,
    selectSpec: setSpecId,
    explorerFocus,
    roles: (user.roles||[]).map((r: Row|string)=>typeof r==="string"?r:r.authority),
    user,
    context,
    favorites,
    recents,
    onToggleFavorite: toggleFavorite,
    hiddenWidgets,
    onHideWidget: (id) => setHiddenWidgets((h) => { const n = [...h, id]; saveJSON("aip.home-widgets", n); return n; }),
    onShowWidget: (id) => setHiddenWidgets((h) => { const n = h.filter((x) => x !== id); saveJSON("aip.home-widgets", n); return n; }),
  };

  /* Notifications (§17 inbox). */
  const notificationItems: NotificationItem[] = notifications.map((r, i) => ({
    id: String(r.id || i),
    title: String(r.title || r.message || "Notification"),
    body: r.title ? String(r.message || r.body || "") : undefined,
    time: String(r.createdAt || r.created_at || r.updatedAt || ""),
    read: !!(r.readAt || r.read_at),
    kind: String(r.kind || r.type || ""),
  }));
  const markNotificationRead = async (id: string) => {
    try { await monitoringApi.markRead(id); } catch { /* inbox state still updates */ }
    setNotifications((rows) => rows.map((r) => (String(r.id) === id ? { ...r, readAt: new Date().toISOString() } : r)));
  };
  const markAllNotificationsRead = async () => {
    const ids = notifications.filter((r) => !r.readAt && !r.read_at).map((r) => String(r.id));
    await Promise.all(ids.map((id) => monitoringApi.markRead(id).catch(() => {})));
    setNotifications((rows) => rows.map((r) => ({ ...r, readAt: r.readAt || r.read_at || new Date().toISOString() })));
  };

  /* AI assistant (§§14–17): provider status from real integrations. */
  const chatIntegrations = (data.integrations || []).filter((c) => {
    try { return supportsChat(c); } catch { return false; }
  });
  const activeProvider = chatIntegrations.find((c) => c.enabled);
  const providerName = activeProvider ? String(activeProvider.name || activeProvider.provider) : "Rule-based fallback";
  const providerStatus: AIProviderStatus = activeProvider
    ? "Connected"
    : chatIntegrations.length > 0
      ? "Unavailable"
      : "Fallback";
  const aiContext: AIContextItem[] = [
    { id: "page", label: "Page", detail: page },
    ...(spec ? [{ id: "spec", label: "Spec", detail: String(spec.name || "") + " " + String(spec.version || "") }] : []),
    ...(context.project ? [{ id: "project", label: "Project", detail: context.project }] : []),
    ...(context.environment ? [{ id: "environment", label: "Environment", detail: context.environment }] : []),
  ].filter((c) => !removedContext.has(c.id));
  const aiSuggestions = (AI_SUGGESTIONS[page] || ["Summarize this page", "What needs attention here?", "Draft a status update"]).map((label) => ({ label }));
  const openAssistant = () => setAiMode((m) => (m === "closed" ? "right" : m));

  /* Command palette (§18): navigate, search assets, create request,
   * import OpenAPI, open AI assistant, switch project/environment,
   * open recent items. Recent + favorites first when unfiltered. */
  type Command = { key: string; label: string; hint?: string; section: string; Icon: IconType; go: () => void };
  const allCommands: Command[] = [
    ...recents.map((p) => ({
      key: "recent-" + p, label: p, hint: STUDIO_OF[p] || "", section: "Recent",
      Icon: ICON_OF[p] || History, go: () => goTo(p),
    })),
    ...FLAT_NAV.map((p) => ({
      key: "page-" + p.key, label: p.key, hint: p.studio, section: "Pages",
      Icon: p.Icon, go: () => goTo(p.key),
    })),
    ...listOperations(spec?.document).map((operation) => ({
      key: operation.key, label: operation.key + " · " + (operation.operation.summary || "API operation"),
      hint: "API Workspace", section: "APIs", Icon: Braces as IconType,
      go: () => { setExplorerFocus({ operation: operation.key }); goTo("API Workspace"); },
    })),
    ...(data.tests || []).map((record) => ({
      key: "test-" + record.id, label: (record.title || record.id) + " · Test case",
      hint: "Test Library", section: "Tests", Icon: FlaskConical as IconType,
      go: () => { goTo("Test Library"); setEditor({ kind: "tests", row: record }); },
    })),
    { key: "ai-open", label: "Open AI assistant", hint: "Ctrl+Shift+A", section: "Actions", Icon: Sparkles, go: () => { setAiMode("right"); setPalette(false); } },
    { key: "ai-workspace", label: "Open full AI workspace", hint: "AI Copilot", section: "Actions", Icon: Sparkles, go: () => goTo("AI Copilot") },
    { key: "create-request", label: "Create request", hint: "Request Studio", section: "Actions", Icon: Send, go: () => goTo("Request Studio") },
    { key: "import-openapi", label: "Import OpenAPI", hint: "API Workspace", section: "Actions", Icon: Braces, go: () => goTo("API Workspace") },
    { key: "search-knowledge", label: "Search knowledge", hint: "Knowledge", section: "Actions", Icon: BookOpen, go: () => goTo("Knowledge") },
    { key: "toggle-nav", label: navCollapsed ? "Expand navigation" : "Collapse navigation", hint: "Ctrl+B", section: "Actions", Icon: PanelLeft, go: () => setNavCollapsed((c) => !c) },
    { key: "toggle-theme", label: theme === "dark" ? "Switch to light theme" : "Switch to dark theme", hint: "Theme", section: "Actions", Icon: Activity, go: () => setTheme(theme === "dark" ? "light" : "dark") },
    { key: "toggle-contrast", label: highContrast ? "Turn off high contrast" : "Turn on high contrast", hint: "Accessibility", section: "Actions", Icon: Activity, go: () => setHighContrast((h) => !h) },
    { key: "toggle-density", label: density === "compact" ? "Switch to standard density" : density === "standard" ? "Switch to comfortable density" : "Switch to compact density", hint: "Density", section: "Actions", Icon: Activity, go: () => setDensity(density === "compact" ? "standard" : density === "standard" ? "comfortable" : "compact") },
    { key: "shortcuts", label: "View keyboard shortcuts", hint: "?", section: "Actions", Icon: Command, go: () => { setPalette(false); setShowShortcuts(true); } },
    ...selectOptions(projectOptions, context.project).map((p) => ({
      key: "project-" + (p || "all"), label: p ? "Switch project to " + p : "Switch project to All projects",
      hint: "Project", section: "Switch", Icon: LayoutDashboard as IconType,
      go: () => updateContext({ project: p }),
    })),
    ...selectOptions(environmentOptions, context.environment).map((e) => ({
      key: "env-" + (e || "all"), label: e ? "Switch environment to " + e : "Switch environment to All environments",
      hint: "Environment", section: "Switch", Icon: Gauge as IconType,
      go: () => updateContext({ environment: e }),
    })),
  ];
  const find = query.trim().toLowerCase();
  const visibleCommands = (find
    ? allCommands.filter((c) => (c.label + " " + c.hint + " " + c.section).toLowerCase().includes(find))
    : allCommands
  ).slice(0, 24);
  const commandSections = visibleCommands.reduce<Record<string, Command[]>>((sections, command) => { (sections[command.section] ??= []).push(command); return sections; }, {});
  const openCommand = (go: () => void) => { go(); setPalette(false); setQuery(""); setPaletteIndex(0); };

  const studio = STUDIO_OF[page] || "Workspace";
  const firstPageOfStudio = NAV_GROUPS.find((g) => g.studio === studio)?.pages[0]?.key || "Dashboard";
  const isGroupCollapsed = (s: string) => collapsedGroups.includes(s) && s !== studio;
  const toggleGroup = (s: string) =>
    setCollapsedGroups((g) => (g.includes(s) ? g.filter((x) => x !== s) : [...g, s]));

  const saveWorkspace = () => {
    const name = workspaceName.trim();
    if (!name) return;
    const next = [...workspaces.filter((w) => w.name !== name), { name, page, context }];
    setWorkspaces(next);
    saveJSON("aip.workspaces", next);
    setWorkspaceName("");
    pushToast("Workspace \"" + name + "\" saved (local only).");
  };
  const applyWorkspace = (w: { name: string; page: string; context: WorkContext }) => {
    updateContext(w.context);
    goTo(w.page);
    pushToast("Workspace \"" + w.name + "\" restored.");
  };

  const logout = async () => {
    await post("/logout");
    resetCsrf();
    sessionSequence.current++;
    setData({});
    setUser(null);
  };

  return (
    <div className={"app" + (navCollapsed ? " nav-collapsed" : "") + (mobileNavOpen ? " nav-open" : "") + (aiMode === "right" ? " ai-dock-" + aiSide + "-open" : "") + (aiMode === "bottom" ? " ai-dock-bottom-open" : "")}>
      <aside className="sidebar" aria-label="Primary navigation">
        <a className="brand" href="#" onClick={(e) => { e.preventDefault(); goTo("Dashboard"); }}>
          <span className="brand-mark">
            <Activity size={18} />
          </span>
          <span className="brand-copy">
            Developer Platform<small>ENGINEERING WORKSPACE</small>
          </span>
        </a>
        <nav>
          {NAV_GROUPS.map((group) => (
            <div key={group.studio} className={"nav-group" + (isGroupCollapsed(group.studio) ? " collapsed" : "")}>
              <button
                type="button"
                className="nav-group-toggle"
                aria-expanded={!isGroupCollapsed(group.studio)}
                onClick={() => toggleGroup(group.studio)}
              >
                {group.pages.length > 1 && <ChevronDown size={13} />}
                <span>{group.studio}</span>
              </button>
              <div className="nav-group-items">
                {group.pages.map(({ key, Icon }) => (
                  <button
                    key={key}
                    aria-label={key}
                    title={key}
                    className={"nav-item" + (page === key ? " active" : "")}
                    onClick={() => goTo(key)}
                  >
                    <Icon size={18} />
                    <span>{key}</span>
                  </button>
                ))}
              </div>
            </div>
          ))}
        </nav>
        <div className="sidebar-bottom">
          <ShieldCheck size={16} />
          <div>
            Credentials stay encrypted<small>AES-256-GCM vault</small>
          </div>
        </div>
      </aside>
      {mobileNavOpen && (
        <button
          type="button"
          className="nav-scrim"
          aria-label="Close navigation"
          onClick={() => setMobileNavOpen(false)}
        />
      )}
      <div className="main">
        <header className="topbar">
          <button
            type="button"
            className="icon-button"
            aria-label="Toggle navigation"
            title="Toggle navigation (Ctrl+B)"
            onClick={() => {
              if (window.matchMedia("(max-width: 900px)").matches) setMobileNavOpen(open => !open);
              else setNavCollapsed((c) => !c);
            }}
          >
            <PanelLeft size={16} />
          </button>
          <div className="breadcrumb">
            <button onClick={() => goTo(firstPageOfStudio)}>{studio}</button>
            <span className="breadcrumb-sep">/</span>
            <b>{page}</b>
          </div>
          <div className="top-actions">
            <button
              type="button"
              className="search-button global-search"
              onClick={() => { setPalette(true); setPaletteIndex(0); setCommandIndex(0); }}
              aria-label="Search workspace"
            >
              <Search size={15} /> <span className="toolbar-search-text">Search</span> <kbd>⌘ K</kbd>
            </button>
            <div className="top-menu">
              <button
                type="button"
                className="search-button"
                aria-haspopup="dialog"
                aria-expanded={workspaceMenuOpen}
                onClick={() => { setWorkspaceMenuOpen(open => !open); setUserMenuOpen(false); }}
              >
                <Settings size={15} /> <span className="top-action-label">Workspace</span> <ChevronDown size={13} />
              </button>
              {workspaceMenuOpen && (
                <div className="top-menu-popover workspace-menu" role="dialog" aria-label="Workspace controls">
                  <div className="menu-section">
                    <h3>Working context</h3>
                    <label className="menu-field">
                      <span>API version</span>
                      <select
                        aria-label="API version"
                        value={spec?.id || ""}
                        onChange={(e) => setSpecId(e.target.value)}
                      >
                        <option value="">No API selected</option>
                        {(data.specs || []).map((s) => (
                          <option key={s.id} value={s.id}>
                            {s.name} · {s.version}
                          </option>
                        ))}
                      </select>
                    </label>
                    <label className="menu-field">
                      <span>Session environment</span>
                      <select
                        aria-label="Environment"
                        value={environmentId}
                        onChange={(event) => setEnvironmentId(event.target.value)}
                      >
                        <option value="">Session environment</option>
                        {environmentProfiles.map(profile => (
                          <option key={profile.id} value={profile.id}>{profile.name}</option>
                        ))}
                      </select>
                    </label>
                    <label className="menu-field">
                      <span>Project</span>
                      <select
                        id="ctx-project"
                        value={context.project}
                        onChange={(e) => updateContext({ project: e.target.value })}
                        title="Working context — stored locally only, not synced"
                      >
                        <option value="">All projects</option>
                        {selectOptions(projectOptions, context.project).map((p) => (
                          <option key={p || "all"} value={p}>{p || "All projects"}</option>
                        ))}
                      </select>
                    </label>
                    <label className="menu-field">
                      <span>Environment</span>
                      <select
                        id="ctx-env"
                        value={context.environment}
                        onChange={(e) => updateContext({ environment: e.target.value })}
                        title="Working context — stored locally only, not synced"
                      >
                        <option value="">All environments</option>
                        {selectOptions(environmentOptions, context.environment).map((e) => (
                          <option key={e || "all"} value={e}>{e || "All environments"}</option>
                        ))}
                      </select>
                    </label>
                    <label className="menu-field">
                      <span>Application</span>
                      <select
                        aria-label="Application"
                        value={context.application}
                        onChange={(e) => updateContext({ application: e.target.value })}
                      >
                        <option value="">All applications</option>
                        {selectOptions(applicationOptions, context.application).map((a) => (
                          <option key={a || "all"} value={a}>{a || "All applications"}</option>
                        ))}
                      </select>
                    </label>
                    <p className="menu-note">Stored locally only — never synced or sent to providers.</p>
                  </div>
                  <div className="menu-section">
                    <h3>Saved workspaces</h3>
                    {workspaces.length > 0 ? (
                      <div className="workspace-menu-list">
                        {workspaces.map((w) => (
                          <div key={w.name} className="workspace-menu-row">
                            <button type="button" onClick={() => { applyWorkspace(w); setWorkspaceMenuOpen(false); }}>
                              <LayoutDashboard size={14} /> <span>{w.name}</span>
                            </button>
                            <button
                              type="button"
                              className="icon-button"
                              aria-label={"Delete workspace " + w.name}
                              onClick={() => {
                                const next = workspaces.filter((x) => x.name !== w.name);
                                setWorkspaces(next);
                                saveJSON("aip.workspaces", next);
                              }}
                            >
                              <X size={12} />
                            </button>
                          </div>
                        ))}
                      </div>
                    ) : <p className="menu-note">No saved workspaces yet.</p>}
                    <div className="workspace-save-inline">
                      <input
                        value={workspaceName}
                        onChange={(e) => setWorkspaceName(e.target.value)}
                        placeholder="Workspace name"
                        aria-label="Workspace name"
                        onKeyDown={(e) => { if (e.key === "Enter") saveWorkspace(); }}
                      />
                      <button type="button" onClick={saveWorkspace} disabled={!workspaceName.trim()}>
                        Save
                      </button>
                    </div>
                  </div>
                </div>
              )}
            </div>
            <button
              type="button"
              className="search-button icon-action"
              aria-label="Integration health"
              title={`${enabledIntegrations} of ${integrationRows.length} integrations enabled`}
              onClick={() => goTo("Integration Hub")}
            >
              <Gauge size={15} /> <span className="top-action-label">{enabledIntegrations}/{integrationRows.length}</span>
            </button>
            <button
              type="button"
              className="search-button icon-action"
              aria-label="Notifications"
              aria-expanded={notificationsOpen}
              onClick={() => setNotificationsOpen(open => !open)}
            >
              <Bell size={15} /> {unread > 0 && <span className="unread-count">{unread}</span>}
            </button>
            <button
              type="button"
              className="search-button icon-action"
              aria-label={intelligenceOpen ? "Hide intelligence panel" : "Show intelligence panel"}
              title={intelligenceOpen ? "Hide intelligence panel" : "Show intelligence panel"}
              onClick={() => setIntelligenceOpen(!intelligenceOpen)}
            >
              {intelligenceOpen ? <PanelRightClose size={15} /> : <PanelRightOpen size={15} />}
            </button>
            <div className="top-menu">
              <button
                type="button"
                className="user-menu-button"
                aria-haspopup="dialog"
                aria-expanded={userMenuOpen}
                onClick={() => { setUserMenuOpen(open => !open); setWorkspaceMenuOpen(false); }}
              >
                <span className="avatar small">{user.name.slice(0, 2).toUpperCase()}</span>
                <span className="toolbar-user-name">{user.name}</span>
                <ChevronDown size={13} />
              </button>
              {userMenuOpen && (
                <div className="top-menu-popover user-menu" role="dialog" aria-label="User and appearance controls">
                  <div className="menu-section">
                    <h3>{user.name}</h3>
                    <label className="menu-field">
                      <span>Theme</span>
                      <select className="theme-select" aria-label="Theme" value={theme} onChange={event => setTheme(event.target.value as ThemePref)}>
                        <option value="system">System</option><option value="light">Light</option><option value="dark">Dark</option>
                      </select>
                    </label>
                    <label className="menu-field">
                      <span>Density</span>
                      <select className="density-select" aria-label="Workspace density" value={density} onChange={event => setDensity(event.target.value as DensityPref)}>
                        <option value="compact">Compact</option><option value="standard">Standard</option><option value="comfortable">Comfortable</option>
                      </select>
                    </label>
                    <label className="menu-check">
                      <input
                        type="checkbox"
                        checked={highContrast}
                        onChange={(e) => setHighContrast(e.target.checked)}
                      />
                      High contrast
                    </label>
                  </div>
                  <div className="menu-section menu-section-last">
                    <button type="button" className="menu-logout" onClick={logout}>
                      <LogOut size={15} /> Log out
                    </button>
                  </div>
                </div>
              )}
            </div>
          </div>
        </header>
        <div className="workspace-body">
          <main className={page === "Request Studio" ? "request-studio-page" : undefined}>
          <PageHeader
            eyebrow={studio}
            title={page}
            description={descriptions[page]}
            favorite={favorites.includes(page)}
            onToggleFavorite={() => toggleFavorite(page)}
            actions={
              <button onClick={() => run(() => reload(), [])}>
                <RefreshCw size={15} className={busy ? "spin" : ""} /> Refresh
              </button>
            }
          />
            {notice && (
              <div
                className={
                  "notice " + (notice.startsWith("Error") ? "error" : "")
                }
                role="status"
              >
                {notice}
                <button type="button" onClick={() => setNotice("")}>Dismiss</button>
              </div>
            )}
            <ModuleErrorBoundary resetKey={page}>
            <Suspense fallback={<div className="route-loading" role="status"><span className="skeleton" /><span>Loading workspace module…</span></div>}>
            {page === "Dashboard" ? (
              <Dashboard {...props} />
            ) : page === "API Workspace" ? (
              <Workspace {...props} />
            ) : page === "Request Studio" ? (
              <Client {...props} />
            ) : page === "Test Library" ? (
              <TestLibrary {...props} />
            ) : page === "Team Capacity" ? (
              <Capacity {...props} />
            ) : page === "Jira" ? (
              <Jira {...props} />
            ) : page === "Governance" ? (
              <Governance {...props} />
            ) : page === "Architecture" ? (
              <Architecture {...props} />
            ) : page === "AI Copilot" ? (
              <Copilot {...props} />
            ) : page === "Dev Utilities" ? (
              <Utilities {...props} />
            ) : page === "Integration Hub" ? (
              <Integrations {...props} />
            ) : page === "GitHub" ? (
              <GitHubPage {...props} />
            ) : page === "Connection Studio" ? (
              <ConnectionStudio {...props} />
            ) : page === "Monitoring" ? (
              <Monitoring {...props} />
                ) : page === "Connection Health" ? (
                <ConnectionHealth {...props} />
                ) : page === "Network Diagnostics" ? (
                <NetworkDiagnostics {...props} />
                ) : page === "Knowledge" ? (
                <KnowledgeTab onOpenConversation={() => goTo("AI Copilot")} />
            ) : page === "Story Workspace" ? (
              <DeveloperStudio />
            ) : page === "Pipeline Designer" ? (
              <PipelineDesigner />
            ) : page === "JUnit Studio" ? (
              <JUnitStudio />
            ) : page === "BDD Studio" ? (
              <BddStudio />
            ) : page === "Platform Admin" ? (
              <PlatformAdmin />
            ) : (
              <Admin {...props} />
            )}
            </Suspense>
            </ModuleErrorBoundary>
            <footer className="page-footer">
              <span>
                <span className="status-dot" /> Workspace connected
              </span>
              <span>Developer Platform · v1.0</span>
            </footer>
          </main>
          {intelligenceOpen && (
            <aside className="intelligence-panel" aria-label="Contextual intelligence panel">
              <div className="intelligence-header">
                <div>
                  <small className="eyebrow">CONTEXT</small>
                  <h2>Intelligence</h2>
                </div>
                <button type="button" aria-label="Close intelligence panel" onClick={() => setIntelligenceOpen(false)}>
                  <PanelRightClose size={15} />
                </button>
              </div>
              <section className="intelligence-section">
                <h3>Next actions</h3>
                <button type="button" onClick={() => setPage("AI Copilot")}>
                  <Sparkles size={15} /> Ask AI about {page}
                </button>
                <button type="button" onClick={() => setKnowledgeOpen(true)}>
                  <BookOpen size={15} /> Search related knowledge
                </button>
              </section>
              <section className="intelligence-section">
                <h3>Requires attention</h3>
                {reviewItems.slice(0, 2).map(record => (
                  <button type="button" key={"review-" + record.id} onClick={() => {setSpecId(record.id);setPage("API Workspace");}}>
                    <Badge tone="purple">Review</Badge> {record.name}
                  </button>
                ))}
                {failedRuns.slice(0, 2).map(record => (
                  <button type="button" key={"failed-" + record.id} onClick={() => setPage("Test Library")}>
                    <Badge tone="red">Failed run</Badge> {record.caseId || record.id}
                  </button>
                ))}
                {!reviewItems.length && !failedRuns.length && <p className="muted">No failing runs or pending contract reviews in the loaded workspace data.</p>}
              </section>
              <section className="intelligence-section">
                <h3>Related APIs</h3>
                {(data.specs || []).slice(0, 4).map(record => (
                  <button type="button" key={record.id} onClick={() => {setSpecId(record.id);setPage("API Workspace");}}>
                    <Braces size={14} /> {record.name} <small>{record.version}</small>
                  </button>
                ))}
                {!(data.specs || []).length && <p className="muted">No API contracts are available yet.</p>}
              </section>
              <section className="intelligence-section">
                <h3>Workspace signals</h3>
                <div className="signal-row"><span>Integrations</span><b>{enabledIntegrations}/{integrationRows.length} enabled</b></div>
                <div className="signal-row"><span>Test executions</span><b>{(data.runs || []).length} recorded</b></div>
                <div className="signal-row"><span>Work items</span><b>{(data.stories || []).length} tracked</b></div>
              </section>
            </aside>
          )}
        </div>
      </div>
      <StatusBar
        connected={!!user}
        connectionLabel={user ? "Workspace connected" : "Workspace disconnected"}
        environment={context.environment || "No environment"}
        environmentDetail={context.environment ? "Active environment: " + context.environment : "No environment selected — pick one in the toolbar"}
        busy={busy}
        jobsLabel="Ready"
        onOpenAssistant={openAssistant}
        assistantOpen={aiMode !== "closed"}
        version="Developer Platform · v1.0"
      />
      <AIAssistant
        mode={aiMode}
        onModeChange={setAiMode}
        side={aiSide}
        onSideChange={setAiSide}
        context={aiContext}
        onRemoveContext={(id) => setRemovedContext((prev) => new Set(prev).add(id))}
        suggestions={aiSuggestions}
        onSuggestion={(label) => {
          setPendingPrompt(label);
          if (aiMode === "closed") setAiMode("panel");
        }}
        pendingPrompt={pendingPrompt}
        onCopyPendingPrompt={async () => {
          try {
            await navigator.clipboard.writeText(pendingPrompt);
            pushToast("Prompt copied to clipboard.");
          } catch {
            pushToast("Copy failed — select the prompt text manually.", "error");
          }
        }}
        onDismissPendingPrompt={() => setPendingPrompt("")}
        providerName={providerName}
        providerStatus={providerStatus}
        onOpenWorkspace={() => { setAiMode("closed"); goTo("AI Copilot"); }}
      >
        {aiMode !== "closed" && <ChatPanel spec={spec} />}
      </AIAssistant>
      <NotificationCenter
        open={notificationsOpen}
        notifications={notificationItems}
        onClose={() => setNotificationsOpen(false)}
        onMarkRead={(id) => void markNotificationRead(id)}
        onMarkAllRead={() => void markAllNotificationsRead()}
        onOpenMonitoring={() => goTo("Monitoring")}
      />
      <Toasts toasts={toasts} />
      {editor && (
        <Editor
          title={"Edit " + editor.kind}
          value={editor.row}
          onClose={() => setEditor(null)}
          onSave={async (row) => {
            await save(editor.kind, row);
            await reload();
          }}
        />
      )}
      {knowledgeOpen && (
        <div className="modal-backdrop" onClick={() => setKnowledgeOpen(false)}>
          <div className="command-palette knowledge-modal" role="dialog" aria-label="Knowledge search"
            onClick={e => e.stopPropagation()}>
            <Suspense fallback={<div className="route-loading" role="status">Loading knowledge…</div>}>
              <KnowledgeTab onOpenConversation={() => { setKnowledgeOpen(false); setPage("AI Copilot"); }} />
            </Suspense>
                  </div>
                  </div>
                )}
      {showShortcuts && (
        <div className="modal-backdrop" onClick={() => setShowShortcuts(false)}>
          <div className="modal" role="dialog" aria-label="Keyboard shortcuts"
            onClick={(e) => e.stopPropagation()}>
            <header>
              <h2>Keyboard shortcuts</h2>
              <button onClick={() => setShowShortcuts(false)} aria-label="Close">
                <X size={16} />
              </button>
            </header>
            <div className="shortcuts-list">
              <div><span>Global command palette</span><span className="keys"><span className="kbd">⌘/Ctrl</span><span className="kbd">K</span></span></div>
              <div><span>Global search</span><span className="keys"><span className="kbd">⌘/Ctrl</span><span className="kbd">Shift</span><span className="kbd">F</span></span></div>
              <div><span>Toggle navigation</span><span className="keys"><span className="kbd">⌘/Ctrl</span><span className="kbd">B</span></span></div>
              <div><span>Toggle AI assistant</span><span className="keys"><span className="kbd">⌘/Ctrl</span><span className="kbd">Shift</span><span className="kbd">A</span></span></div>
              <div><span>Refresh current page</span><span className="keys"><span className="kbd">⌘/Ctrl</span><span className="kbd">Enter</span></span></div>
              <div><span>Save (while editing a record)</span><span className="keys"><span className="kbd">⌘/Ctrl</span><span className="kbd">S</span></span></div>
              <div><span>Close dialog, palette, or panel</span><span className="keys"><span className="kbd">Esc</span></span></div>
              <div><span>Show this dialog</span><span className="keys"><span className="kbd">?</span></span></div>
              <div><span>Quick navigation (press g, then a letter)</span><span className="keys"><span className="kbd">g</span><span className="kbd">d</span></span></div>
            </div>
            <p className="muted">
              Quick-nav letters: d Dashboard · w API Workspace · r Request Studio ·
              g GitHub · j Jira · y Team Capacity · u Dev Utilities · t Test Library ·
              a Architecture · v Governance · m Monitoring · c AI Copilot ·
              k Knowledge · s Connection Studio · i Integration Hub ·
              h Connection Health · n Admin.
            </p>
            <footer>
              <span />
              <button className="primary" onClick={() => setShowShortcuts(false)}>Done</button>
            </footer>
          </div>
        </div>
      )}
      {palette && (
        <div className="modal-backdrop" onClick={() => setPalette(false)}>
          <div
            className="command-palette"
            role="dialog"
            aria-label="Command palette"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="command-input">
              <Command size={20} />
              <input
                autoFocus
                placeholder="Find a page, operation, test, or action…"
                aria-label="Find a workspace item"
                onKeyDown={event => {
                  if (event.key === "ArrowDown") {
                    event.preventDefault();
                    setCommandIndex(index => Math.min(index + 1, Math.max(visibleCommands.length - 1, 0)));
                  }
                  if (event.key === "ArrowUp") {
                    event.preventDefault();
                    setCommandIndex(index => Math.max(index - 1, 0));
                  }
                  if (event.key === "Enter") {
                    const selected = visibleCommands[Math.min(commandIndex, visibleCommands.length - 1)] || visibleCommands[0];
                    if (selected) openCommand(selected.go);
                  }
                }}
                value={query}
                onChange={(e) => {setQuery(e.target.value);setCommandIndex(0);}}
              />
              <kbd>ESC</kbd>
            </div>
            <div className="command-results" role="listbox" aria-label="Command results">
              {Object.entries(commandSections).map(([section, sectionCommands]) => (
                <div className="command-section" key={section}>
                  <div className="command-section-label">{section}</div>
                  {sectionCommands.map(({key, label, Icon, go}) => {
                    const index = visibleCommands.findIndex(command => command.key === key);
                    return (
                      <button
                        type="button"
                        role="option"
                        aria-selected={index === commandIndex}
                        className={index === commandIndex ? "active" : ""}
                        key={key}
                        onMouseEnter={() => setCommandIndex(index)}
                        onClick={() => openCommand(go)}
                      >
                        <Icon size={17} /><span>{label}</span><ArrowUpRight size={15} />
                      </button>
                    );
                  })}
                </div>
              ))}
              {!visibleCommands.length && (
                <div className="empty command-empty">
                  <Search size={22} />
                  <p>No matching workspace items. Try an API, test, integration or module name.</p>
                </div>
              )}
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
function Login({ onLogin }: { onLogin: (u: Row) => void }) {
  const [name, setName] = useState("admin"),
    [password, setPassword] = useState(""),
    [error, setError] = useState(""),
    [info, setInfo] = useState(""),
    [view, setView] = useState<"login" | "forgot" | "reset">("login"),
    [identifier, setIdentifier] = useState(""),
    [pin, setPin] = useState(""),
    [newPassword, setNewPassword] = useState(""),
    [confirmPassword, setConfirmPassword] = useState(""),
    [sending, setSending] = useState(false);
  const forgotSent =
    "If an account exists for that username or email, a reset PIN has been sent. It expires in 10 minutes.";
  const showLogin = (message = "") => {
    setView("login");
    setError("");
    setInfo(message);
    setPin("");
    setNewPassword("");
    setConfirmPassword("");
  };
  const showForgot = () => {
    setView("forgot");
    setError("");
    setInfo("");
    setIdentifier(name);
  };
  return (
    <div className="login">
      <div className="login-brand">
        <Activity size={34} /> Developer Platform
      </div>
      {view === "login" && (
        <form
          className="login-card"
          onSubmit={async (e) => {
            e.preventDefault();
            setError("");
            setSending(true);
            try {
              await request("/login", {
                method: "POST",
                headers: { "Content-Type": "application/x-www-form-urlencoded" },
                body: new URLSearchParams({
                  username: name,
                  password,
                }).toString(),
              });
              resetCsrf();
              onLogin(await request("/session"));
            } catch (error) {
              setError(error instanceof Error ? error.message : "Sign-in failed. Check your username and password and try again.");
            } finally {
              setSending(false);
            }
          }}
        >
          <Badge tone="green">YOUR ENGINEERING CONTROL PLANE</Badge>
          <h1>Welcome to your workspace.</h1>
          <p className="muted">
            Contracts, tests, delivery and AI agents. Connected.
          </p>
          <Field label="Username">
            <input
              autoComplete="username"
              value={name}
              onChange={(e) => setName(e.target.value)}
            />
          </Field>
          <Field label="Password">
            <input
              type="password"
              autoComplete="current-password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
            />
          </Field>
          {error && (
            <p className="error" role="alert">
              {error}
            </p>
          )}
          {info && <p role="status">{info}</p>}
          <button className="primary" type="submit" disabled={sending}>
            {sending && <LoaderCircle size={16} className="spin" aria-hidden="true" />}
            Sign in <ArrowUpRight size={18} />
          </button>
          <button
            type="button"
            className="login-link"
            onClick={showForgot}
          >
            Forgot password?
          </button>
          <small>
            Use the account configured by your platform administrator.
          </small>
        </form>
      )}
      {view === "forgot" && (
        <form
          className="login-card"
          onSubmit={async (e) => {
            e.preventDefault();
            setError("");
            setSending(true);
            try {
              await post("/auth/forgot-password", { identifier });
              setInfo(forgotSent);
              setView("reset");
            } catch (error) {
              setError(
                error instanceof Error ? error.message : "Could not send a reset PIN.",
              );
            } finally {
              setSending(false);
            }
          }}
        >
          <Badge tone="green">YOUR ENGINEERING CONTROL PLANE</Badge>
          <h1>Reset your password.</h1>
          <p className="muted">
            Enter your username or the email your administrator set for your
            account. If it matches an account, a 6-digit PIN will be sent to
            that email.
          </p>
          <Field label="Username or email">
            <input
              autoComplete="username"
              value={identifier}
              onChange={(e) => setIdentifier(e.target.value)}
            />
          </Field>
          {error && (
            <p className="error" role="alert">
              {error}
            </p>
          )}
          <button className="primary" type="submit" disabled={sending || !identifier.trim()}>
            {sending && <LoaderCircle size={16} className="spin" aria-hidden="true" />}
            Send reset PIN <ArrowUpRight size={18} />
          </button>
          <button
            type="button"
            className="login-link"
            onClick={() => showLogin()}
          >
            Back to sign in
          </button>
        </form>
      )}
      {view === "reset" && (
        <form
          className="login-card"
          onSubmit={async (e) => {
            e.preventDefault();
            setError("");
            if (newPassword !== confirmPassword) {
              setError("The new passwords do not match.");
              return;
            }
            if (newPassword.length < 10) {
              setError("The new password must be at least 10 characters.");
              return;
            }
            setSending(true);
            try {
              await post("/auth/reset-password", {
                identifier,
                pin,
                newPassword,
              });
              showLogin("Password updated. Sign in with your new password.");
            } catch (error) {
              setError(
                error instanceof Error ? error.message : "Could not reset the password.",
              );
            } finally {
              setSending(false);
            }
          }}
        >
          <Badge tone="green">YOUR ENGINEERING CONTROL PLANE</Badge>
          <h1>Enter your reset PIN.</h1>
          <p className="muted">
            {info || "The 6-digit PIN was sent to your email. It expires in 10 minutes and can be used once."}
          </p>
          <Field label="Username or email">
            <input
              autoComplete="username"
              value={identifier}
              onChange={(e) => setIdentifier(e.target.value)}
            />
          </Field>
          <Field label="6-digit PIN">
            <input
              inputMode="numeric"
              autoComplete="one-time-code"
              maxLength={6}
              value={pin}
              onChange={(e) => setPin(e.target.value.replace(/[^0-9]/g, ""))}
            />
          </Field>
          <Field label="New password">
            <input
              type="password"
              autoComplete="new-password"
              value={newPassword}
              onChange={(e) => setNewPassword(e.target.value)}
            />
          </Field>
          <Field label="Confirm new password">
            <input
              type="password"
              autoComplete="new-password"
              value={confirmPassword}
              onChange={(e) => setConfirmPassword(e.target.value)}
            />
          </Field>
          {error && (
            <p className="error" role="alert">
              {error}
            </p>
          )}
          <button
            className="primary"
            type="submit"
            disabled={sending || pin.length !== 6 || !newPassword}
          >
            {sending && <LoaderCircle size={16} className="spin" aria-hidden="true" />}
            Reset password <ArrowUpRight size={18} />
          </button>
          <button
            type="button"
            className="login-link"
            onClick={showForgot}
          >
            Resend PIN
          </button>
          <button
            type="button"
            className="login-link"
            onClick={() => showLogin()}
          >
            Back to sign in
          </button>
          <small>
            The PIN expires in 10 minutes and stops working after 5 wrong
            attempts.
          </small>
        </form>
      )}
    </div>
  );
}

/* ------------------------------------------------------------------ */
/* Engineering Home (§19): compact personalized header (the shared   */
/* PageHeader above), action-required summary, assigned stories,      */
/* pending PRs, failed runs, production + integration health, recent  */
/* activity, upcoming schedules, pending approvals, AI                */
/* recommendations, quick actions. Every item links to its source.   */
/* No fake data: a section with no source data says so and says what  */
/* to do. Widgets can be hidden (Customize) and restored.            */
/* ------------------------------------------------------------------ */
const HOME_WIDGET_TITLES: Record<string, string> = {
  attention: "Needs attention",
  delivery: "Delivery pulse",
  assigned: "Assigned work",
  health: "Connection health",
  ai: "Recent AI tasks",
  reports: "Scheduled reports",
  incidents: "Production signals",
  prs: "Pending pull requests",
  favorites: "Favorites & recent",
  actions: "Recommended next actions",
  portfolio: "API portfolio",
};
function Dashboard({ data, setPage, selectSpec, user, context, favorites = [], recents = [], roles }: PageProps) {
  const [customize, setCustomize] = useState(false);
  const specs = data.specs || [],
    tests = data.tests || [],
    runs = data.runs || [],
    stories = data.stories || [],
            integrations = data.integrations || [],
    personalConnections = data.connections || [],
    events = data.events || [];
  const done = stories.filter((s) => s.status === "Done").length;
  const pass = runs.filter((r) => r.status === "PASS").length;
  const passRate = runs.length ? Math.round((pass / runs.length) * 100) + "%" : "—";
  const enabled = integrations.filter((c) => c.enabled).length;
  const reviewSpecs = specs.filter((record) => record.status === "IN_REVIEW");
  const failedRuns = runs.filter((record) => record.status === "FAIL");
  const reconnectConnections = personalConnections.filter((record) =>
    ["RECONNECT_REQUIRED", "ERROR", "EXPIRED"].includes(String(record.state || "")),
  );
  const roleLabel = (roles || []).includes("ROLE_ADMIN")
    ? "Administrator"
    : (roles || []).includes("ROLE_REVIEWER")
      ? "Reviewer"
      : (roles || []).includes("ROLE_TESTER")
        ? "Quality engineer"
        : "Developer";
  const defaultWidgets = ["attention", "metrics", "delivery", "portfolio", "integrations", "activity"];
  const widgetNames: Record<string, string> = {
    attention: "Needs attention",
    metrics: "Engineering metrics",
    actions: "Quick actions",
    delivery: "Delivery pulse",
    portfolio: "API portfolio",
    integrations: "Integration health",
    activity: "Recent activity",
  };
  const [widgetOrder, setWidgetOrder] = useState(() => {
    const saved = readList("dashboard-widget-order").filter(id => defaultWidgets.includes(id));
    return [...saved, ...defaultWidgets.filter(id => !saved.includes(id))];
  });
  const [hiddenWidgets, setHiddenWidgets] = useState(() => readList("dashboard-hidden-widgets"));
  const persistWidgets = (order: string[], hidden: string[]) => {
    writeList("dashboard-widget-order", order);
    writeList("dashboard-hidden-widgets", hidden);
  };
  const moveWidget = (id: string, direction: -1 | 1) => {
    setWidgetOrder(current => {
      const index = current.indexOf(id);
      const target = index + direction;
      if (index < 0 || target < 0 || target >= current.length) return current;
      const next = [...current];
      [next[index], next[target]] = [next[target], next[index]];
      persistWidgets(next, hiddenWidgets);
      return next;
    });
  };
  const toggleWidget = (id: string) => {
    setHiddenWidgets(current => {
      const next = current.includes(id) ? current.filter(item => item !== id) : [...current, id];
      persistWidgets(widgetOrder, next);
      return next;
    });
  };
  const quickActions = [
    ["Create API", "Import or author a contract", "API Workspace", Braces],
    ["Send request", "Open the request workbench", "Request Studio", Send],
    ["Generate tests", "Create cases from the selected API", "Test Library", FlaskConical],
    ["Analyze logs", "Open observability investigations", "Monitoring", Gauge],
    ["Ask AI", "Use approved providers with context", "AI Copilot", Sparkles],
    ["Capture network", "Record authorized browser traffic", "Connection Studio", MonitorSmartphone],
    ["Compare versions", "Review contract differences", "API Workspace", Columns3],
    ["Create report", "Schedule operational evidence", "Monitoring", BookOpen],
  ] as const;
  const metricCards = [
    [specs.length, "API contracts", Braces, `${reviewSpecs.length} awaiting review`],
    [tests.length, "Saved test cases", FlaskConical, `${runs.length} recorded executions`],
    [passRate, "Test pass rate", ShieldCheck, runs.length ? `${pass}/${runs.length} passing` : "No executions recorded"],
    [enabled + "/" + integrations.length, "Integrations enabled", PlugZap, `${personalConnections.length} personal connections`],
  ] as const;
  const attentionRows = [
    ...reviewSpecs.map(record => ({
      id: "review-" + record.id,
      type: "Contract review",
      label: record.name || "API contract",
      detail: "Awaiting review or approval",
      action: () => { selectSpec?.(record.id); setPage("API Workspace"); },
      tone: "purple",
    })),
    ...failedRuns.map(record => ({
      id: "failed-" + record.id,
      type: "Failed test run",
      label: tests.find(test => test.id === record.caseId)?.title || record.caseId || "API test",
      detail: record.updatedAt ? "Last execution " + record.updatedAt : "Execution evidence available",
      action: () => setPage("Test Library"),
      tone: "red",
    })),
    ...reconnectConnections.map(record => ({
      id: "connection-" + record.id,
      type: "Connection",
      label: record.name || record.provider || "Personal connection",
      detail: "Authentication or renewal required",
      action: () => setPage("Connection Studio"),
      tone: "amber",
    })),
  ].slice(0, 8);
  const renderWidget = (id: string) => {
    if (id === "attention") return (
      <Panel title="Needs attention" key={id} action={<Badge tone={attentionRows.length ? "amber" : "green"}>{attentionRows.length ? attentionRows.length + " open" : "CLEAR"}</Badge>}>
        <div className="attention-list">
          {attentionRows.map(row => (
            <button type="button" key={row.id} onClick={row.action}>
              <Badge tone={row.tone}>{row.type}</Badge>
              <span><b>{row.label}</b><small>{row.detail}</small></span>
              <ArrowUpRight size={15} />
            </button>
          ))}
          {!attentionRows.length && (
            <div className="empty">
              <ShieldCheck size={22} />
              <p>No pending contract reviews, failed test runs or expired personal connections are currently loaded.</p>
            </div>
          )}
        </div>
      </Panel>
    );
    if (id === "metrics") return (
      <div className="stats-grid" key={id}>
        {metricCards.map(([value, label, Icon, sub]) => (
          <Panel key={String(label)}>
            <div className="stat-icon"><Icon size={18} /></div>
            <div className="stat-value">{String(value)}</div>
            <h3>{String(label)}</h3>
            <small className="muted">{String(sub)}</small>
          </Panel>
        ))}
      </div>
    );
    if (id === "actions") return (
      <Panel title="Quick actions" key={id}>
        <div className="quick-actions">
          {quickActions.map(([title, detail, target, Icon]) => (
            <button type="button" className="quick-action" key={title} onClick={() => setPage(target)}>
              <Icon size={17} />
              <span><b>{title}</b><small>{detail}</small></span>
            </button>
          ))}
        </div>
      </Panel>
    );
    if (id === "delivery") return (
      <Panel title="Delivery pulse" key={id} action={<Badge tone="blue">{roleLabel}</Badge>}>
        <div className="progress-heading">
          <span>Sprint completion</span>
          <b>{done}/{stories.length} stories</b>
        </div>
        <div className="progress"><i style={{ width: `${stories.length ? (done / stories.length) * 100 : 0}%` }} /></div>
        <div className="delivery-columns">
          {["To Do", "In Progress", "Done"].map(status => (
            <div key={status}><span className="muted">{status}</span><strong>{stories.filter(row => row.status === status).length}</strong></div>
          ))}
        </div>
        <Records rows={stories.slice(0, 4)} columns={["key", "summary", "status"]} />
      </Panel>
    );
    if (id === "portfolio") return (
      <Panel title="API portfolio" key={id}>
        <Records rows={specs} columns={["name", "version", "status", "updatedAt"]} />
      </Panel>
    );
    if (id === "integrations") return (
      <Panel title="Integration health" key={id} action={<button type="button" onClick={() => setPage("Integration Hub")}>Manage<ArrowUpRight size={14} /></button>}>
        <div className="stats-grid">
          <Panel><small className="muted">Shared enabled</small><div className="stat-value">{enabled}/{integrations.length}</div></Panel>
          <Panel><small className="muted">Personal connected</small><div className="stat-value">{personalConnections.filter(c => c.state === "CONNECTED").length}/{personalConnections.length}</div></Panel>
        </div>
        <Records rows={integrations.slice(0, 6)} columns={["name", "provider", "enabled"]} />
      </Panel>
    );
    if (id === "activity") return (
      <Panel title="Recent activity" key={id}>
        {events.length ? <Records rows={events.slice(0, 8)} columns={["type", "message", "updatedAt"]} /> : (
          <div className="empty">
            <Activity size={22} />
            <p>No workspace events are available yet. Activity appears here as integrations, tests and reviews are used.</p>
          </div>
        )}
      </Panel>
    );
    return null;
  };
  return (
    <>
      <section className="command-center" aria-labelledby="dashboard-title">
        <div className="command-center-header">
          <div>
            <Badge tone="blue">ENGINEERING COMMAND CENTER</Badge>
            <h2 id="dashboard-title">Focus on the work that needs you now.</h2>
            <p>
              Live workspace signals across contracts, tests, delivery, integrations and operations.
              No sample metrics are shown; empty states mean the underlying workspace has no records yet.
            </p>
          </div>
          <Badge tone="purple">{roleLabel}</Badge>
        </div>
        <div className="quick-actions">
          {quickActions.slice(0, 4).map(([title, detail, target, Icon]) => (
            <button type="button" className="quick-action" key={title} onClick={() => setPage(target)}>
              <Icon size={17} />
              <span><b>{title}</b><small>{detail}</small></span>
            </button>
          ))}
        </div>
      </section>
      <div className="dashboard-widget-controls">
        <details>
          <summary>Customize dashboard</summary>
          <div className="widget-menu" role="menu" aria-label="Dashboard widgets">
            {widgetOrder.map(id => (
              <div className="widget-menu-row" key={id}>
                <input
                  id={"widget-" + id}
                  type="checkbox"
                  checked={!hiddenWidgets.includes(id)}
                  onChange={() => toggleWidget(id)}
                />
                <label htmlFor={"widget-" + id}><span>{widgetNames[id]}</span></label>
                <button type="button" aria-label={"Move " + widgetNames[id] + " up"} onClick={() => moveWidget(id, -1)}>↑</button>
                <button type="button" aria-label={"Move " + widgetNames[id] + " down"} onClick={() => moveWidget(id, 1)}>↓</button>
              </div>
            ))}
          </div>
        </details>
      </div>
      {widgetOrder.filter(id => !hiddenWidgets.includes(id)).map(renderWidget)}
    </>
  );
}

/* ------------------------------------------------------------------ */
/* Governance: rules + runs with pass/fail that cannot be misread.    */
/* Presentation rule (documented in the PR body): an evaluation      */
/* FAILs when any finding has severity ERROR (backend-validated       */
/* severities are ERROR / WARNING); a run scores Pass at >= 80.       */
/* ------------------------------------------------------------------ */
function Governance({ run, data }: PageProps) {
  const [rows, setRows] = useState<Row[]>([]),
    [rule, setRule] = useState<Row | null>(null);
  useEffect(() => {
    request("/workspace/governance").then(setRows);
  }, [data.rules]);
  const failing = rows.filter((r) => (r.findings || []).some((f: Row) => f.severity === "ERROR"));
  const avgScore = rows.length
    ? Math.round(rows.reduce((a, r) => a + (Number(r.score) || 0), 0) / rows.length)
    : 0;
  const scoreTone = (s: number) => (s >= 80 ? "green" : s >= 50 ? "amber" : "red") as "green" | "amber" | "red";
  const evalPass = (r: Row) => !(r.findings || []).some((f: Row) => f.severity === "ERROR");
  return (
    <>
      <div className="info-banner">
        <ShieldCheck /> Governance evaluates operation IDs, version metadata,
        response declarations and security requirements.
      </div>
      <div className="stat-grid">
        <Stat label="Rules configured" value={(data.rules || []).length} hint="Configured checks" icon={<ShieldCheck size={16} />} />
        <Stat label="Evaluations" value={rows.length} hint="Latest evaluations" icon={<CheckCircle2 size={16} />} />
        <Stat
          label="Failing evaluations"
          value={failing.length}
          delta={failing.length ? failing.length + " have ERROR findings" : rows.length ? "No ERROR findings" : "No evaluations yet"}
          tone={failing.length ? "red" : "green"}
          icon={<AlertTriangle size={16} />}
        />
        <Stat label="Average score" value={avgScore + " / 100"} delta={rows.length ? "Across " + rows.length + " evaluation" + (rows.length === 1 ? "" : "s") : "No evaluations yet"} tone={scoreTone(avgScore)} icon={<Gauge size={16} />} />
      </div>
      <div className="toolbar">
        <button
          className="primary"
          onClick={() =>
            run(async () => {
              await post("/governance/evaluate");
              setRows(await request("/workspace/governance"));
            })
          }
        >
          Record evaluation
        </button>
        <button
          onClick={() =>
            setRule({
              name: "Security declaration",
              check: "security",
              severity: "WARNING",
              enabled: true,
            })
          }
        >
          Configure rule
        </button>
      </div>
      <div className="cards-grid">
        {rows.map((r) => (
          <Panel title={r.name} key={r.id}>
            <div className="gov-verdict">
              <Badge tone={evalPass(r) ? "green" : "red"}>{evalPass(r) ? "PASS" : "FAIL"}</Badge>
              <span className={"gov-score tone-" + scoreTone(Number(r.score) || 0)}>
                {r.score}
                <small>/100</small>
              </span>
              <span className="muted">
                {evalPass(r) ? "No ERROR findings." : (r.findings || []).filter((f: Row) => f.severity === "ERROR").length + " ERROR finding(s)."}
              </span>
            </div>
            {(r.findings || []).length === 0 ? (
              <EmptyState title="No findings" body="This evaluation reported no findings." />
            ) : (
              <div className="table-scroll">
                <table className="data-table">
                  <thead>
                    <tr><th>Severity</th><th>Path</th><th>Message</th></tr>
                  </thead>
                  <tbody>
                    {(r.findings || []).map((f: Row, i: number) => (
                      <tr key={i}>
                        <td>
                          <Badge tone={f.severity === "ERROR" ? "red" : f.severity === "WARNING" ? "amber" : "blue"}>
                            {String(f.severity || "")}
                          </Badge>
                        </td>
                        <td><code>{String(f.path || "")}</code></td>
                        <td>{String(f.message || "")}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </Panel>
        ))}
      </div>
      {rows.length === 0 && (
        <EmptyState
          title="No evaluations yet"
          body="Run your first evaluation to see per-contract scores and findings here."
          action={
            <button
              type="button"
              className="primary"
              onClick={() =>
                run(async () => {
                  await post("/governance/evaluate");
                  setRows(await request("/workspace/governance"));
                })
              }
            >
              Record evaluation
            </button>
          }
        />
      )}
      <Panel title="Configured checks">
        <Records
          rows={(data.rules || []).map((r) => ({ ...r, enabled: r.enabled ? "Enabled" : "Disabled" }))}
          columns={["name", "check", "severity", "enabled"]}
          onEdit={setRule}
        />
      </Panel>
      <Panel title="Governance trend">
        <div className="trend-chart">
          {(data["governance-runs"] || [])
            .slice(0, 20)
            .reverse()
            .map((r) => (
              <div key={r.id} title={r.updatedAt}>
                <i style={{ height: Math.max(Number(r.score) || 0, 2) + "%" }} />
                <span>{r.score}</span>
              </div>
            ))}
        </div>
        <DataTable
          rows={data["governance-runs"] || []}
          viewKey="governance-runs"
          pageSize={10}
          emptyTitle="No governance runs yet"
          emptyBody="Record an evaluation and its runs will appear here with a Pass / Needs attention result."
          columns={[
            { key: "score", header: "Score", align: "right", sortValue: (r) => Number(r.score) || 0 },
            {
              key: "result",
              header: "Result",
              render: (r) => (
                <Badge tone={Number(r.score) >= 80 ? "green" : "amber"}>
                  {Number(r.score) >= 80 ? "Pass" : "Needs attention"}
                </Badge>
              ),
            },
            { key: "updatedAt", header: "Evaluated", render: (r) => timeAgo(String(r.updatedAt || "")) },
          ]}
        />
      </Panel>
      {rule && (
        <Editor
          title="Governance rule"
          value={rule}
          onClose={() => setRule(null)}
          onSave={async (r) => {
            await post("/governance/rules", r);
            await run(async () => {});
          }}
        />
      )}
    </>
  );
}
