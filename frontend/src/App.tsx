import { Component, lazy, Suspense, useEffect, useState, useCallback, useRef, type ReactNode } from "react";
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
  Sun,
  Moon,
  LogOut,
  PlugZap,
  ArrowUpRight,
  Command,
  RefreshCw,
  MonitorSmartphone,
  Gauge,
  Bell,
  BookOpen,
  ChevronDown,
  ChevronRight,
  PanelLeftClose,
  PanelLeftOpen,
  PanelRightClose,
  PanelRightOpen,
  Star,
} from "lucide-react";
import { request, post, save, resetCsrf, pretty, type Row } from "./api";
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
const navigationGroups = [
  {
    label: "Workspace",
    items: [["Dashboard", LayoutDashboard]],
  },
  {
    label: "API Engineering",
    items: [
      ["API Workspace", Braces],
      ["Request Studio", Send],
      ["Test Library", FlaskConical],
      ["Governance", ShieldCheck],
    ],
  },
  {
    label: "Engineering Operations",
    items: [
      ["GitHub", Github],
      ["Jira", Columns3],
      ["Monitoring", Gauge],
      ["Team Capacity", Users],
    ],
  },
  {
    label: "AI Intelligence",
    items: [["AI Copilot", Sparkles]],
  },
  {
    label: "Architecture and Utilities",
    items: [
      ["Architecture", Network],
      ["Dev Utilities", Wrench],
      ["Connection Studio", MonitorSmartphone],
      ["Integration Hub", PlugZap],
    ],
  },
  {
    label: "Administration",
    items: [["Admin", Settings]],
  },
] as const;
const nav = navigationGroups.flatMap((group) =>
  group.items.map(([label, Icon]) => ({ label, Icon, group: group.label })),
);
const descriptions: Record<string, string> = {
  Dashboard: "Your delivery health, connected.",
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
  Monitoring:
    "Compare over time, schedule reports, alert on what matters, investigate with AI.",
  Admin: "Access policies, encrypted secrets and traceable changes.",
};
const pageKinds: Record<string, string[]> = {
  Dashboard: ["tests", "runs", "stories", "integrations", "events", "connections", "environments"],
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
  Monitoring: ["connections"],
  GitHub: ["integrations", "connections"],
  Admin: [],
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
    [theme, setTheme] = useState(localStorage.getItem("theme") || "system"),
    [density, setDensity] = useState(localStorage.getItem("workspace-density") || "comfortable"),
    [explorerFocus, setExplorerFocus] = useState<{operation: string}>(),
    [notice, setNotice] = useState(""),
    [busy, setBusy] = useState(false),
    [editor, setEditor] = useState<{ kind: string; row: Row } | null>(null),
    [palette, setPalette] = useState(false),
    [knowledgeOpen, setKnowledgeOpen] = useState(false),
    [unread, setUnread] = useState(0),
    [notifications, setNotifications] = useState<Row[]>([]),
    [notificationsOpen, setNotificationsOpen] = useState(false),
    [query, setQuery] = useState("");
  const [sidebarCollapsed, setSidebarCollapsed] = useState(localStorage.getItem("sidebar-collapsed") === "true"),
    [navQuery, setNavQuery] = useState(""),
    [favoritePages, setFavoritePages] = useState<string[]>(() => readList("favorite-pages")),
    [recentPages, setRecentPages] = useState<string[]>(() => readList("recent-pages")),
    [openGroups, setOpenGroups] = useState<Record<string, boolean>>(() => {
      try { return JSON.parse(localStorage.getItem("navigation-groups") || "{}"); } catch { return {}; }
    }),
    [intelligenceOpen, setIntelligenceOpen] = useState(localStorage.getItem("intelligence-panel") === "open"),
    [environmentId, setEnvironmentId] = useState(localStorage.getItem("studio-environment-id") || ""),
    [commandIndex, setCommandIndex] = useState(0);
  useEffect(() => { setNotice(""); }, [page]);
  useEffect(() => {
    request("/me")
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
    const prefersDark = window.matchMedia("(prefers-color-scheme: dark)");
    const update = () => document.documentElement.classList.toggle("dark", theme === "dark" || theme === "system" && prefersDark.matches);
    update();
    prefersDark.addEventListener("change", update);
    localStorage.setItem("theme", theme);
    return () => prefersDark.removeEventListener("change", update);
  }, [theme]);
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
    const key = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.key === "k") {
        e.preventDefault();
        setPalette((p) => !p);
      }
      if (e.key === "Escape") setPalette(false);
    };
    window.addEventListener("keydown", key);
    return () => window.removeEventListener("keydown", key);
  }, []);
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
  if (checking)
    return (
      <div className="login">
        <Activity className="spin" /> Loading workspace…
      </div>
    );
  if (!user) return <Login onLogin={setUser} />;
  const spec =
    (data.specs || []).find((s) => s.id === specId) || (data.specs || [])[0];
  const props: PageProps = {
    data,
    reload,
    run,
    edit: (kind, row) => setEditor({ kind, row }),
    spec,
    setPage,
    selectSpec: setSpecId,
    explorerFocus,
    roles: (user.roles||[]).map((r: Row|string)=>typeof r==="string"?r:r.authority),
  };
  const find = query.trim().toLowerCase();
  const commands = [
    ...nav.map(({label, Icon, group}) => ({
      key: "page-" + label, label, group: "Navigate · " + group, Icon,
      go: () => setPage(label),
    })),
    ...listOperations(spec?.document).map(operation => ({
      key: "operation-" + operation.key, label: operation.key + " · " + (operation.operation.summary || "API operation"), group: "API operations", Icon: Braces,
      go: () => {setExplorerFocus({operation: operation.key});setPage("API Workspace");},
    })),
    ...(data.tests || []).map(record => ({
      key: "test-" + record.id, label: (record.title || record.id) + " · Test case", group: "Test cases", Icon: FlaskConical,
      go: () => {setPage("Test Library");setEditor({kind: "tests", row: record});},
    })),
    ...(data.stories || []).map(record => ({
      key: "story-" + record.id, label: (record.key || record.id) + " · " + (record.summary || "Work item"), group: "Work items", Icon: Columns3,
      go: () => setPage("Jira"),
    })),
    ...(data.integrations || []).map(record => ({
      key: "integration-" + record.id, label: (record.name || record.id) + " · Integration", group: "Integrations", Icon: PlugZap,
      go: () => setPage("Integration Hub"),
    })),
    {
      key: "ask-ai", label: "Ask AI about " + page, group: "Contextual actions", Icon: Sparkles,
      go: () => setPage("AI Copilot"),
    },
    {
      key: "knowledge-search", label: "Search knowledge base", group: "Contextual actions", Icon: BookOpen,
      go: () => setKnowledgeOpen(true),
    },
    {
      key: "theme-dark", label: "Switch to dark theme", group: "Preferences", Icon: Moon,
      go: () => setTheme("dark"),
    },
    {
      key: "theme-light", label: "Switch to light theme", group: "Preferences", Icon: Sun,
      go: () => setTheme("light"),
    },
  ];
  const visibleCommands = commands
    .filter(command => command.label.toLowerCase().includes(find))
    .slice(0, 32);
  const commandSections = visibleCommands.reduce((groups, command) => {
    (groups[command.group] ||= []).push(command);
    return groups;
  }, {} as Record<string, typeof visibleCommands>);
  const openCommand = (go: () => void) => {go();setPalette(false);setQuery("");setCommandIndex(0);};
  const currentGroup = nav.find(item => item.label === page)?.group || "Workspace";
  const environmentProfiles = (data.environments || []).filter(profile => profile.scope === "environment");
  const integrationRows = data.integrations || [];
  const enabledIntegrations = integrationRows.filter(record => record.enabled).length;
  const reviewItems = (data.specs || []).filter(record => record.status === "IN_REVIEW");
  const failedRuns = (data.runs || []).filter(record => record.status === "FAIL");
  const navigationMatches = (label: string) => label.toLowerCase().includes(navQuery.trim().toLowerCase());
  const toggleFavorite = (label: string) => {
    setFavoritePages(current => {
      const next = current.includes(label) ? current.filter(item => item !== label) : [label, ...current];
      writeList("favorite-pages", next);
      return next;
    });
  };
  const renderNavItem = ({label, Icon}: Pick<(typeof nav)[number], "label" | "Icon">, context = "") => {
    const favorite = favoritePages.includes(label);
    return (
      <div className="nav-item-row" key={context + label}>
        <button
          type="button"
          aria-label={context ? context + " " + label : label}
          title={label}
          aria-current={page === label ? "page" : undefined}
          className={"nav-item" + (page === label ? " active" : "")}
          onClick={() => setPage(label)}
        >
          <Icon size={17} aria-hidden="true" />
          <span>{label}</span>
        </button>
        {!sidebarCollapsed && (
          <button
            type="button"
            className={"nav-favorite" + (favorite ? " active" : "")}
            aria-label={(favorite ? "Remove " : "Add ") + label + (favorite ? " from" : " to") + " favorites"}
            title={favorite ? "Remove favorite" : "Favorite"}
            onClick={() => toggleFavorite(label)}
          >
            <Star size={13} fill={favorite ? "currentColor" : "none"} />
          </button>
        )}
      </div>
    );
  };
  return (
    <div className={"app" + (sidebarCollapsed ? " nav-collapsed" : "") + (intelligenceOpen ? " intelligence-open" : "")}>
      <a className="skip-link" href="#main-content">Skip to main content</a>
      <aside className="sidebar" aria-label="Primary sidebar">
        <div className="sidebar-top">
          <a className="brand" href="#" onClick={(event) => {event.preventDefault();setPage("Dashboard");}}>
            <span className="brand-mark">
              <Activity size={21} />
            </span>
            <span className="brand-copy">
              Developer Platform<small>ENGINEERING WORKSPACE</small>
            </span>
          </a>
          <button
            type="button"
            className="sidebar-collapse"
            aria-label={sidebarCollapsed ? "Expand navigation" : "Collapse navigation"}
            title={sidebarCollapsed ? "Expand navigation" : "Collapse navigation"}
            onClick={() => setSidebarCollapsed(!sidebarCollapsed)}
          >
            {sidebarCollapsed ? <PanelLeftOpen size={17} /> : <PanelLeftClose size={17} />}
          </button>
        </div>
        {!sidebarCollapsed && (
          <>
            <div className="workspace-pill">
              <span className="avatar">DP</span>
              <div>
                Platform workspace<small>Local · persistent database</small>
              </div>
              <Badge tone="green">LIVE</Badge>
            </div>
            <label className="nav-search">
              <Search size={14} aria-hidden="true" />
              <input
                aria-label="Filter navigation"
                placeholder="Filter modules"
                value={navQuery}
                onChange={event => setNavQuery(event.target.value)}
              />
            </label>
          </>
        )}
        <nav aria-label="Primary navigation">
          {favoritePages.length > 0 && !navQuery && (
            <div className="nav-group">
              <div className="nav-label">FAVORITES</div>
              {favoritePages
                .map(label => nav.find(item => item.label === label))
                .filter((item): item is (typeof nav)[number] => !!item)
                .map(item => renderNavItem(item, "Favorite"))}
            </div>
          )}
          {recentPages.length > 0 && !navQuery && (
            <div className="nav-group">
              <div className="nav-label">RECENT</div>
              {recentPages
                .map(label => nav.find(item => item.label === label))
                .filter((item): item is (typeof nav)[number] => !!item)
                .slice(0, 3)
                .map(item => renderNavItem(item, "Recent"))}
            </div>
          )}
          {navigationGroups.map(group => {
            const items = group.items
              .map(([label, Icon]) => ({label, Icon, group: group.label}))
              .filter(item => navigationMatches(item.label));
            if (!items.length) return null;
            const expanded = !!navQuery || openGroups[group.label] !== false;
            return (
              <div className="nav-group" key={group.label}>
                {!sidebarCollapsed ? (
                  <button
                    type="button"
                    className="nav-group-heading"
                    aria-expanded={expanded}
                    onClick={() => setOpenGroups(current => ({...current, [group.label]: !expanded}))}
                  >
                    <span>{group.label}</span>
                    {expanded ? <ChevronDown size={14} /> : <ChevronRight size={14} />}
                  </button>
                ) : <div className="nav-group-separator" aria-hidden="true" />}
                {expanded && items.map(item => renderNavItem(item))}
              </div>
            );
          })}
        </nav>
        <div className="sidebar-bottom">
          <ShieldCheck size={16} />
          <div>
            Credentials stay encrypted<small>AES-256-GCM vault</small>
          </div>
        </div>
      </aside>
      <div className="main">
        <header className="topbar">
          <div className="breadcrumb" aria-label="Breadcrumb">
            <span className="breadcrumb-root">Developer Platform</span> <span>/</span> <span className="breadcrumb-group">{currentGroup}</span> <span>/</span> <b>{page}</b>
          </div>
          <div className="top-actions">
            <select
              aria-label="API version"
              value={spec?.id || ""}
              onChange={(e) => setSpecId(e.target.value)}
            >
              {(data.specs || []).map((s) => (
                <option key={s.id} value={s.id}>
                  {s.name} · {s.version}
                </option>
              ))}
            </select>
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
            <button type="button" className="search-button global-search" onClick={() => {setPalette(true);setCommandIndex(0);}}>
              <Search size={15} /> Search or command <kbd>⌘ K</kbd>
            </button>
            <button type="button" className="search-button" aria-label="Search knowledge"
              onClick={() => setKnowledgeOpen(true)}>
              <BookOpen size={15} /> Knowledge
            </button>
            <button type="button" className="search-button" aria-label="Integration health"
              title={`${enabledIntegrations} of ${integrationRows.length} integrations enabled`}
              onClick={() => setPage("Integration Hub")}>
              <Gauge size={15} /> <span>{enabledIntegrations}/{integrationRows.length}</span>
            </button>
            <button type="button" className="search-button" aria-label="Notifications" aria-expanded={notificationsOpen}
              onClick={() => setNotificationsOpen(open => !open)}>
              <Bell size={15} /> {unread > 0 && <span className="unread-count">{unread}</span>}
            </button>
            {notificationsOpen && (
              <div className="notification-popover" role="dialog" aria-label="Notifications">
                <div className="notification-popover-header">
                  <div><b>Notifications</b><small>{unread} unread</small></div>
                  <button type="button" onClick={() => {setNotificationsOpen(false);setPage("Monitoring");}}>Open inbox</button>
                </div>
                {notifications.length ? (
                  <div className="notification-list">
                    {notifications.slice(0, 8).map((notification, index) => {
                      const read = notification.readAt || notification.read_at;
                      return <div className={"notification-item" + (!read ? " unread" : "")} key={notification.id || index}>
                        <div>
                          <b>{notification.title || "Workspace notification"}</b>
                          <p>{notification.body || "Open Monitoring for delivery details."}</p>
                          <small>{notification.created_at || notification.createdAt || ""}</small>
                        </div>
                        {!read && <button type="button" onClick={() => {
                          void post("/notifications/" + notification.id + "/read", {}).then(() => {
                            setNotifications(current => current.map(item => item.id === notification.id ? {...item, read_at: new Date().toISOString()} : item));
                            setUnread(count => Math.max(0, count - 1));
                          });
                        }}>Mark read</button>}
                      </div>;
                    })}
                  </div>
                ) : <div className="empty compact-empty"><Bell size={20} /><p>No notifications yet. Scheduled reports and alert episodes will appear here.</p></div>}
              </div>
            )}
            <select className="theme-select" aria-label="Theme" value={theme} onChange={event => setTheme(event.target.value)}>
              <option value="system">System</option><option value="light">Light</option><option value="dark">Dark</option>
            </select>
            <select className="density-select" aria-label="Workspace density" value={density} onChange={event => setDensity(event.target.value)}>
              <option value="compact">Compact</option><option value="comfortable">Comfortable</option><option value="spacious">Spacious</option>
            </select>
            <button
              type="button"
              className="search-button"
              aria-label={intelligenceOpen ? "Hide intelligence panel" : "Show intelligence panel"}
              title={intelligenceOpen ? "Hide intelligence panel" : "Show intelligence panel"}
              onClick={() => setIntelligenceOpen(!intelligenceOpen)}
            >
              {intelligenceOpen ? <PanelRightClose size={15} /> : <PanelRightOpen size={15} />}
            </button>
            <span className="avatar small" title={user.name}>
              {user.name.slice(0, 2).toUpperCase()}
            </span>
            <button
              type="button"
              aria-label="Log out"
              onClick={async () => {
                await post("/logout");
                resetCsrf();
                sessionSequence.current++;
                setData({});
                setUser(null);
              }}
            >
              <LogOut size={16} />
            </button>
          </div>
        </header>
        <div className="workspace-body">
          <main id="main-content" tabIndex={-1} className={page === "Request Studio" ? "request-studio-page" : undefined}>
            <div className="page-heading">
              <div>
                <div className="eyebrow">{currentGroup.toUpperCase()}</div>
                <h1>{page}</h1>
                <p>{descriptions[page]}</p>
              </div>
              <button type="button" onClick={() => run(() => reload(), [])}>
                <RefreshCw size={15} className={busy ? "spin" : ""} /> Refresh
              </button>
            </div>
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
              <Utilities />
            ) : page === "Integration Hub" ? (
              <Integrations {...props} />
            ) : page === "GitHub" ? (
              <GitHubPage {...props} />
            ) : page === "Connection Studio" ? (
              <ConnectionStudio {...props} />
            ) : page === "Monitoring" ? (
              <Monitoring {...props} />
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
                placeholder="Find a page, operation or test…"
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
    [error, setError] = useState("");
  return (
    <div className="login">
      <div className="login-brand">
        <Activity size={34} /> Developer Platform
      </div>
      <form
        className="login-card"
        onSubmit={async (e) => {
          e.preventDefault();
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
            onLogin(await request("/me"));
          } catch (error) {
            setError(error instanceof Error ? error.message : "Sign-in failed.");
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
        <button className="primary" type="submit">
          Sign in <ArrowUpRight size={18} />
        </button>
        <small>
          Use the account configured by your platform administrator.
        </small>
      </form>
    </div>
  );
}
function Dashboard({ data, setPage, selectSpec, roles }: PageProps) {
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
function Governance({ run, data }: PageProps) {
  const [rows, setRows] = useState<Row[]>([]),
    [rule, setRule] = useState<Row | null>(null);
  useEffect(() => {
    request("/workspace/governance").then(setRows);
  }, [data.rules]);
  return (
    <>
      <div className="info-banner">
        <ShieldCheck /> Governance evaluates operation IDs, version metadata,
        response declarations and security requirements.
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
            <div className="score">
              {r.score}
              <small>/100</small>
            </div>
            <Records
              rows={r.findings}
              columns={["severity", "path", "message"]}
            />
          </Panel>
        ))}
      </div>
      <Panel title="Configured checks">
        <Records
          rows={data.rules || []}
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
                <i style={{ height: Math.max(r.score, 2) + "%" }} />
                <span>{r.score}</span>
              </div>
            ))}
        </div>
        <Records
          rows={data["governance-runs"] || []}
          columns={["score", "updatedAt"]}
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
