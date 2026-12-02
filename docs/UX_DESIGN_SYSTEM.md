# UI Redesign — Design System v2 (RECONCILED with UI_MASTER_PROMPT.md)

Governing spec: `~/workspace/api-intel-work/platform-2.0/UI_MASTER_PROMPT.md`
(1,789 lines, §§1–46 + layout concept + tech table + acceptance weights).
This note ADOPTS that spec verbatim where it gives exact values and
SUPERSEDES the earlier v1 redesign brief. Branch: `feat/ui-deep-polish`
(from main `adc69206`). Frontend-only. All UI work stays on this ONE branch;
push repeatedly; one review PR opens at the Phases 1–2 boundary, never merge.

Signature identity: dark navy navigation, clean white workspace, blue primary
actions, subtle purple AI assistant, equally polished dark theme.
Direction: sharp, clean, crisp, modern, professional, elegant, minimal but
functional, information-rich without clutter, fast, consistent, comfortable
for 8+ hour days. Linear sharpness + Vercel minimalism + Postman workspaces +
IntelliJ productivity + Datadog operational intelligence + ChatGPT conversation.

AVOID (§4): excessively rounded cards, huge headings, excessive whitespace,
gradients, neon, decorative shadows, glassmorphism, excessive animation,
oversized buttons, random icon colors, multiple competing accents, excessive
nested cards, generic dashboard templates, decorative illustrations, large
welcome banners, inconsistent sizing, unnecessary badges, unreadable small
text, horizontal overflow, blurry icons, low-contrast text. Every visual
element must have a functional purpose.

## 1. Tokens (verbatim from UI master prompt §§6–7; centralized, §5)

```css
/* LIGHT */
--bg: #F8FAFC;            /* app background */
--panel: #FFFFFF;         /* primary surface */
--panel-2: #F1F5F9;       /* secondary surface */
--nav-bg: #0F172A;        /* navigation (dark navy, both themes) */
--text: #0F172A;          /* primary text */
--text-2: #475569;        /* secondary text */
--muted: #64748B;         /* muted text */
--border: #E2E8F0;
--accent: #2563EB;        /* primary action */
--accent-hover: #1D4ED8;
--selected: #EFF6FF;      /* selected background */
--success: #059669; --warning: #D97706; --error: #DC2626; --info: #0284C7;
--ai: #7C3AED;            /* AI accent */
/* DARK */
--bg: #0B1120;
--panel: #111827;
--panel-2: #1E293B;       /* secondary + elevated surface */
--nav-bg: #0F172A;
--text: #F1F5F9; --text-2: #CBD5E1; --muted: #94A3B8;
--border: #334155;
--accent: #60A5FA; --accent-hover: #7FB3FB;
--selected: #16233A;
--success: #34D399; --warning: #FBBF24; --error: #F87171; --info: #38BDF8;
--ai: #A78BFA;
/* BOTH THEMES */
--radius-sm: 6px;   /* buttons, inputs, small controls (4–6px) */
--radius-md: 8px;   /* panels, cards */
--radius-lg: 12px;  /* dialogs (10–12px) */
--shadow-sm: 0 1px 2px rgba(16, 24, 40, 0.06);
--shadow-md: 0 4px 16px rgba(16, 24, 40, 0.10);   /* menus, dialogs, floating panels ONLY */
--space: 4px base — 4 / 8 / 12 / 16 / 20 / 24 / 32 / 40 / 48;
--method-get: #2563EB; --method-post: #059669; --method-put: #D97706;
--method-patch: #7C3AED; --method-delete: #DC2626;
--method-head: #64748B; --method-options: #64748B;  /* always with method TEXT, never color alone */
--chart-current: #2563EB;   /* solid blue */
--chart-previous: #64748B;  /* dashed slate */
--chart-anomaly: #D97706;   /* labeled amber/red */
```

Shadows are subtle and only for elevated components (menus, dialogs, floating
panels). Prefer crisp 1px borders + surface differentiation. No pure black
backgrounds in dark theme. Badge tones (all with light + dark styles, never
silent grey): `green` → success, `red` → error, `amber` → warning,
`blue` → info, `purple` → AI, `neutral` → muted.

## 2. Typography (Inter + JetBrains Mono, BUNDLED LOCALLY, never a CDN)

Install `@fontsource/inter` + `@fontsource/jetbrains-mono` (npm — local
bundle via Vite; no runtime CDN, no CSP change). System fonts as fallback.
- Page title 22–26px / 700; section heading 16–18px / 650;
  panel heading 14–16px / 650; body 13–14px; table text 12–13px;
  metadata 11–12px; code 13–14px (JetBrains Mono); KPI numbers 24–32px.
- Tabular numerals for metrics/monitoring. Avoid excessive bold.
- Fonts: Inter for UI, JetBrains Mono for code. No other font families.

## 3. Shell dimensions (§11) and layout

- Top toolbar 54px. Left nav 232px expanded / 56px collapsed.
  Bottom status bar 26px. Context panel resizable 320–480px.
- Content: max-width 1200px for single-column pages; ultrawide uses
  multi-panel layouts — NEVER stretch text/forms across the whole screen.
- Page head (every page): eyebrow (workspace / section) + title + one-line
  description + primary actions right-aligned. No large welcome banners.
- Panels/cards: `--panel` bg, 1px `--border`, radius 8, shadow-sm only on
  hover for clickable cards. No excessive nested cards.
- Tables: density compact 32px / standard 40px / comfortable 48px rows;
  sticky header, left-aligned text, right-aligned numbers, consistent
  timestamps, subtle hover, truncation with accessible full-value tooltips.
  Never wrap every cell in a badge.
- Forms: label above input, 6px radius, inline validation, error with
  `role="alert"`, masked credentials, copy nonsecret values, unsaved-change
  indicators, progressive disclosure for advanced settings.
- Modals/dialogs: radius 12, shadow-md, header + close, footer Cancel (left)
  + primary (right); backdrop + Esc dismiss.
- Buttons: primary / secondary / outline / ghost / destructive / icon-only.
  One dominant primary per functional region. Hover/focus/loading/disabled/
  success/error states. No unexplained disabled buttons — tooltip the reason.
- Icons: Lucide only (already used). Small 14, standard 16, nav 18,
  large 20–24. Consistent stroke. No emoji as nav icons. Accessible labels
  on icon-only buttons.
- Motion (§37): hover 80–120ms, panel/dialog 150–200ms. Restrained only.
  Respect `prefers-reduced-motion`. No bouncing cards, no decorative motion.
- Themes (§8): Enterprise Light, Professional Dark, System Default,
  optional High Contrast, Compact/Comfortable density — persist per user,
  apply immediately everywhere (incl. charts, editors, menus, AI assistant),
  no flash on startup. Optional configurable accent; semantic colors stay.

## 4. Navigation map v2 (§12 — existing pages ONLY, no placeholders)

Page keys are the `page` state strings in App.tsx — DO NOT rename them.
Groups are expandable/collapsible; expansion persists; collapsed mode shows
tooltips; nav is searchable; keyboard navigable. Groups with no existing
pages yet (Data, Automation) are NOT rendered — no empty groups, no
"coming soon". Favorites + Recent Activity are sidebar sections under Home,
not pages. Connector Builder is reached from inside Connection Studio /
Integration Hub (as today) — no separate nav entry unless it is already a
top-level view (verify; do not invent one).

- Home — Engineering Home (Dashboard)
- Development — API Workspace, Request Studio, GitHub, Jira, Team Capacity,
  Dev Utilities
- Quality — Test Library
- Architecture — Architecture, Governance
- Operations — Monitoring
- Intelligence — AI Workspace (AI Copilot), Knowledge Search (Knowledge)
- Integrations — Connection Studio, Integration Hub, Connection Health
  (SHELL ONLY — `ConnectionHealth.tsx` internals belong to Phase 1)
- Administration — Admin

## 5. Top toolbar (§13) and status bar (§11)

Toolbar: product identity, global search, command-palette shortcut (⌘K),
active project, active repository (where relevant), active environment,
notifications, background-task indicator, theme selector, user profile.
Environment indicator: production visually distinct from DEV/QA/UAT, NOT by
color alone (label + icon + pattern/position).
Status bar (26px): connection status, environment, background jobs, AI
assistant launcher (compact). Never obstructs primary actions.

## 6. MANDATORY persistent bottom AI assistant (§§14–17)

Launcher bottom-right by default (dockable bottom-left or compact status-bar
launcher). Collapsed: small professional AI icon, subtle AI accent, optional
unread indicator, tooltip, keyboard shortcut. Expanded: (1) compact chat
panel, (2) resizable right-side assistant, (3) bottom-docked assistant,
(4) full-screen AI workspace. Minimize / maximize / resize / dock / undock /
close / continue / new conversation. Persist position + size. NEVER auto-pop-up.
Context-aware per workspace (§15): show suggested actions for the current
page (API Workspace, Request Studio, Jira, GitHub, Splunk, Database,
Connection Studio); show which context will be sent; user can remove context
items; NEVER send credentials or unauthorized confidential info.
Chat (§16): provider + model selection, streaming, markdown, syntax-highlighted
code, tables, Mermaid, citations, attachments, history, search/rename
conversations, copy response/code, stop, retry, export, feedback, suggested
follow-ups. Provider status: Connected / Connecting / Authentication Required /
Unavailable / Rate Limited / Error. Show the ACTUAL provider used; label
Brain-retrieved answers as Brain, not AI-generated. Proactive (§17): notification
inbox, dedupe, category/frequency controls, clear next actions, no repetitive
popups. Ownership: foundation builds launcher/dock/shell + context plumbing;
AI-workspace builder redesigns Chat.tsx to work standalone AND docked.

## 7. Command palette (§18)

Ctrl/Cmd+K (Cmd on macOS). Navigate to any module; search assets/APIs/Jira/
repos/code/knowledge; create request; import OpenAPI; open AI assistant; run
authorized workflows; switch project/environment; open recent items.
Keyboard-first, shortcuts displayed, recent + frequent commands first.
Destructive/external writes still need confirmation + approval.

## 8. Shared components (`components.tsx`) — foundation MUST implement

Existing (keep, restyle to v2 tokens): Badge, Panel, Empty, JsonView, Editor,
Records, Field, Skeleton, TypingDots, `timeAgo()`.
New (foundation implements; page builders USE, never redefine):
- `PageHeader({ eyebrow, title, description, actions })`
- `Stat({ label, value, delta?, tone?, icon? })` — tabular value
- `Tabs({ tabs, active, onChange })` — one tab language everywhere
- `EmptyState({ icon?, title, body, action? })` — says what is empty + next step
- `ErrorState({ title, detail, retry?, correlationId? })` — actionable, never raw stacks
- `VirtualList({ items, rowHeight, renderRow, overscan? })` — simple windowing
- `SearchField({ value, onChange, placeholder })`
- `DataTable` — enterprise table per §23 (sorting, filtering, column resize/
  visibility/pinning, pagination, selection, bulk actions, sticky header,
  expandable rows, search, saved views, export, virtual scrolling). Evaluate
  TanStack Table FIRST — adopt only if it fits without new heavyweight deps
  or CSP changes; otherwise build the thin wrapper on the existing Records
  table. One table solution only.
- `StepIndicator({ steps, current })` — Connection Studio wizard (§28)
- `AIAssistant` dock + launcher (§6), `StatusBar` (§5), `NotificationCenter`
  (§17/§32: inbox + toasts; critical failures NEVER only in disappearing toasts)
Shared CSS classes (foundation implements): `.page-head`, `.stat-grid`,
`.stat-card`, `.toolbar`, `.data-table`, `.chip`, `.kbd`, `.section-label`.

## 9. Per-area notes (presentation only — keep data flows, labels, APIs)

- Engineering Home (§19): compact personalized header, action-required
  summary, assigned stories, pending PRs, failed builds/tests, production +
  integration health, recent activity, upcoming schedules, pending approvals,
  AI recommendations, quick actions. Customizable widgets (hide irrelevant).
  NO fake data; unconfigured provider → meaningful connection state.
- API Workspace (§20): 3-panel (left collections/versions/search/tags/tree;
  center details/editor/docs/schemas/validation/diff; right governance/tests/
  Jira/code/AI/monitoring). Resizable panels, full-screen editor, YAML/JSON
  switch, syntax highlighting, inline validation, side-by-side diff,
  expandable schema trees, method badges per §1, sticky action toolbar.
- Request Studio (§21): Postman-style — left collections/folders/history/
  favorites/environments; center tabs/method/URL/send/params/auth/headers/
  body/tests/settings; bottom/right response (status/time/size/headers/body/
  cookies/test results/comparison). Horizontal + vertical splits, resizable,
  clean editor, useful empty states pre-send.
- Editors (§22): evaluate Monaco (lazy-loaded, NO CDN). Evaluate ONLY this
  round — do not install without a note in the PR body + CSP check.
- Monitoring (§24): Grafana/Datadog-style; time-series, bars, error dist,
  latency percentiles, throughput, success/failure, heatmaps, comparisons,
  deployment overlays, incident annotations; global time-range, env/service/
  endpoint filters, auto-refresh, comparison selector, export, drill-down,
  full-screen chart. Current = solid blue, previous = dashed slate, anomaly =
  labeled amber/red, threshold = labeled line; never color alone; missing
  data ≠ zero (visually distinct); consistent chart colors.
- Jira/GitHub (§25): compact tables, search, filters, story detail drawer,
  acceptance criteria, related code/APIs/tests, AI analysis; GitHub: repo
  tree, branch selector, file browser, code viewer, commit history, PR list,
  diff viewer, review status, related Jira. Side panels for details.
- Knowledge Graph (§26): evaluate React Flow / Cytoscape — evaluate ONLY
  this round. Progressive expansion; verified vs inferred via labels + line
  styles. (No Knowledge Graph page exists yet — do not invent one.)
- Workflow Studio (§27): no page exists yet — do not invent one; nav stays
  out until Phase 8 of the 2.0 program.
- Connection Studio (§28): guided wizard (provider → method → configure →
  authenticate → discover → validate → activate) with step, required info,
  status, permissions, last test/failure, remediation; browser selection,
  diagnostics, pairing progress, recording controls, sanitized preview,
  inference + validation results. No sensitive session data. Actionable errors.
- Dedupe (§6 of v1, kept): Connection Health is the canonical health
  presentation. Integration Hub, Connection Studio, Monitoring OpsTab show
  only a compact summary card linking to it. Presentation only.
- Test Library: cases/suites/plans as cards + tables with real execution
  evidence (never mark unrun tests passed). Admin: settings-style sections.
  Dev Utilities: tool grid, one tool-page pattern.

## 10. Hard rules

- Frontend-only. No backend Java. No new heavy dependencies (Monaco, TanStack
  Table/Query, React Flow, ECharts — EVALUATE ONLY, note in PR body; fonts
  via @fontsource are REQUIRED by §9/§41, not optional).
- Bundle everything locally: no external font/icon/JS/CSS CDNs, no public
  image hosting, no mandatory analytics. Preserve CSP — never weaken it.
- Every button works; every error understandable + actionable; no dead
  controls; no misleading placeholders; no grey mystery badges.
- No fake live data. Local-only preferences labelled as such.
- Light AND dark both right on every page. WCAG 2.2 AA target (§36):
  contrast, semantic HTML, keyboard nav, visible focus, screen-reader
  labels, accessible dialogs/tables/forms, reduced motion, non-color status,
  logical headings.
- Keyboard (§35): ⌘/Ctrl+K palette, ⌘/Ctrl+S save, ⌘/Ctrl+Enter execute,
  ⌘/Ctrl+Shift+F global search, ⌘/Ctrl+B toggle nav, Esc close.
- Responsive (§34): 1366×768, 1920×1080, 2560×1440, 4K, 34" + 49" ultrawide,
  tablets, mobile (essential monitoring/approvals). Test at real sizes.
- Do not disable tests or lower coverage. Keep `npm run build` green.
- No live-browser visual check is possible HERE unless Playwright Chromium
  installs — the coordinator is attempting that; if it fails, every PR body
  lists exactly what the user must check live. NEVER claim visual verification
  without inspected screenshots.
- UI quality matrix (§42): every page classified NOT_REVIEWED /
  REQUIRES_REDESIGN / PARTIALLY_UPDATED / DESIGN_SYSTEM_COMPLIANT /
  VISUALLY_VERIFIED / FULLY_VERIFIED. Never mark complete merely because it
  compiles. Matrix lives at `~/workspace/api-intel-work/ui-polish/UI_QUALITY_MATRIX.md`
  (coordinator maintains it).

## 11. Roadmap phases (§44) → chunks and PR order

- Phase 1 (audit, identity, tokens, components, themes) + Phase 2 (shell,
  nav, toolbar, palette, status bar, AI assistant) = FOUNDATION chunk.
  Review PR opens at the Phases 1–2 boundary (single PR from
  `feat/ui-deep-polish` → main; it stays open and grows as later phases land).
- Phase 3: Engineering Home (Dashboard), API Workspace, Request Studio,
  Test Library.
- Phase 4: Jira, GitHub, Architecture, Knowledge Search.
- Phase 5: Splunk/Monitoring, Reports, Alerts, Investigations.
- Phase 6: Connection Studio, Integration Hub, Connector Builder,
  Connection Health (shell only).
- Phase 7: AI Workspace, Workflow Studio (n/a — no page), Developer
  Toolbox, Administration.
- Phase 8: accessibility, responsive, ultrawide, performance, visual
  regression, final consistency audit.
- Chunk → phase map: foundation = P1+P2; request-studio = P3;
  api-explorer + pages(Workspace, TestLibrary) = P3; pages(Jira, GitHub,
  Architecture) + monitoring(Knowledge) = P4; monitoring(Splunk/Reports/
  Alerts/Investigations/Ops) = P5; connection-surfaces + pages(Integrations)
  = P6; ai-workspace + pages(Copilot, Admin, Utilities) = P7; coordinator
  runs P8 (a11y/responsive/ultrawide/perf/visual regression/final audit).
- Acceptance weights: sharpness 20%, productivity 20%, completeness 20%,
  performance 15%, AI 10%, accessibility 10%, responsive 5%.

## 12. Branch / PR / verify contract (coordinator pushes; builders do NOT push)

- ONE branch: `feat/ui-deep-polish` (base `main`). Push repeatedly to it.
  One review PR opens at the Phases 1–2 boundary; never merge.
- Builders deliver finished files under
  `~/workspace/api-intel-work/ui-polish/<chunk>/` mirroring
  `frontend/src/...` paths, plus `<chunk>-PR-BODY.md` (§64 format) and a
  visual-check list for the user.
- Verify in a local clone: copy `repo-main`, overlay the §1 token block
  into `style.css` ONLY for local verification (never deliver `style.css`
  unless you own it), `npm ci`, `npm run build`, `npm test`. Report ACTUAL
  results. `mvn verify` is N/A (frontend-only).
- Rendered verification (coordinator): vite preview + Playwright Chromium
  screenshots at light/dark, nav expanded/collapsed, AI collapsed/expanded,
  tables, dialogs, forms, editors, empty/error states, desktop + ultrawide;
  screenshots INSPECTED, defects fixed, console errors checked. If Chromium
  cannot install here, say so plainly with the error and fall back to
  build + unit tests + the user's live check-list.
