# Layout and UX audit — application shell

Audit date: 2026-12-05  
Runtime evidence: `docs/layout-audit/before/layout-audit.json` plus desktop/tablet/mobile captures in the same directory.  
Viewports sampled: 1440×900, 768×900, 390×844 across 18 modules (54 samples).

## Confirmed overlap, clipping, and collision root causes

### 1. Fixed status bar overlaps the sidebar and page content

Runtime geometry at 1440px shows:

- `.sidebar`: `0..900px` vertically, z-index 30
- `.status-bar`: `874..900px`, full viewport width, z-index 40
- `main` extends behind both elements because the shell does not reserve bottom space

The audit found `.sidebar ↔ .status-bar` and `main ↔ .status-bar` intersections on every sampled module. Content collisions were visible on dashboard cards, tables, forms, and monitoring panels.

Root causes:

- `.status-bar` is `position: fixed` but `.main` / `.workspace-body` do not include bottom padding for its 26px height.
- `.sidebar` uses `inset: 0 auto 0 0`, so it also extends behind the status bar.
- Status-bar items are not allowed to shrink. At 390px the version text and AI Assistant button overflow the viewport by themselves (document width 438px on Admin).

### 2. Floating AI launcher duplicates the status-bar launcher and covers content

The product already has a compact **AI Assistant** action in the status bar. `AIAssistant` also renders a separate fixed circular launcher at `bottom: 38px; right/left: 16px`, z-index 45.

The audit found `main ↔ .ai-launcher` intersections and content collisions on most modules at all three viewports, including dashboard quick actions, cards, request panels, and forms.

Root causes:

- Two AI entry points are rendered simultaneously.
- The circular launcher is outside the layout flow and no safe inset is reserved for it.
- Right/bottom docked assistant modes are also fixed overlays; they do not reduce the workspace layout width/height.

### 3. Mobile uses a permanent icon rail instead of a drawer

At 768px and 390px the sidebar is forced to 64px and remains fixed. The main region is offset by 64px, permanently reducing a 390px viewport to 326px before page padding.

The mobile capture shows clipped application controls, half-visible form labels, selects spilling out of the rail, and navigation groups reduced to ambiguous icons. This is not a usable mobile navigation pattern.

Root causes:

- The responsive rule changes widths but keeps the desktop fixed-sidebar model.
- There is no slide-over drawer state, scrim, Escape dismissal, or mobile-specific topbar menu behavior.
- Sidebar utility forms are not removed or relocated in collapsed/mobile mode.

### 4. Topbar contains two merged generations of controls

At 1440px the runtime audit measured **16 visible topbar controls**, including:

- duplicate `Search knowledge` buttons
- duplicate user avatars (`AD` twice)
- duplicate project/environment/context selects
- two separate command/search buttons
- API version, environment, theme, density, integration health, notifications, intelligence-panel toggle, and logout all competing in one row

The first search control measured off-canvas (`right: -167px`) because the row cannot fit. At 390px the visible row is dominated by theme and density selects while the actual page context disappears.

Root causes:

- Legacy toolbar controls and newer shell controls were concatenated rather than consolidated.
- `.top-actions` is a single non-wrapping flex row with too many fixed-width controls.
- There is no priority model for primary global actions versus secondary workspace/user settings.

### 5. Sidebar spends critical navigation space on non-navigation forms

Below the navigation groups, the sidebar renders application filters, saved-workspace management, a workspace-name input, high-contrast mode, density selection, and security copy. On desktop this pushes most navigation below the fold. On tablet/mobile the same controls become clipped inside the 64px rail.

Root causes:

- Navigation, workspace configuration, and appearance settings share one vertical container.
- Several controls duplicate topbar settings; others are local-only preferences that do not need permanent navigation real estate.

### 6. Z-index values are ad hoc and cross layering boundaries

Current values include z-index `1, 8, 10, 12, 15, 20, 30, 40, 45, 46, 50, 55, 60, 65, 100, 800, 10000` spread across `style.css`, `design-system.css`, `request-studio.css`, and `contract-compare.css`.

Examples:

- modal backdrop: 50
- notification center: 55
- full AI dock: 60
- contract-compare backdrop: 65
- toast stack: 100
- notification popover: 800
- skip link: 10000

Root cause: there is no tokenized layering scale. Toasts/popovers can outrank modals, while feature-specific overlays define competing local values.

### 7. Shell CSS is duplicated across two files

`.app`, `.sidebar`, `.main`, `.topbar`, `.modal-backdrop`, sidebar navigation, responsive shell rules, and shared primitives are defined in both `frontend/src/style.css` and `frontend/src/design-system.css` with different values. `design-system.css` currently wins in many places only because it is imported later.

Root cause: the redesign layered a new shell over the old shell instead of making one canonical implementation. This makes cascade order, not intent, determine layout.

### 8. Mobile horizontal overflow remains in Monitoring and Admin

Runtime measurements at 390px:

- Monitoring document width: **426px**
- Admin document width: **438px**

Root causes:

- Monitoring uses `.studio-grid { grid-template-columns: 1fr 300px }` without a mobile single-column override.
- Its 300px aside cannot fit inside the 326px content column after the permanent icon rail and page padding.
- Status-bar content itself overflows by up to 48px because items do not shrink or hide selectively.

### 9. Font assets violate the runtime CSP

The browser console reports multiple blocked `data:font/...` resources because the CSP is `default-src 'self'` and Vite inlines small font files as data URIs. This prevents some bundled Inter/JetBrains Mono subsets from loading and violates the zero-console-error requirement.

Root cause: font assets are bundled locally, but small assets are inlined as `data:` without an explicit CSP/font-asset strategy.

### 10. Tab semantics exist but keyboard behavior is inconsistent

The shared `Tabs` component renders `role="tablist"` and `role="tab"`, but it does not implement roving tabindex or ArrowLeft/ArrowRight/Home/End navigation. Request Studio uses several custom tab lists with the same gap. Some custom tab-like controls (for example utility selectors) lack complete tab semantics.

Root cause: tab behavior is implemented per surface instead of through one accessible tab primitive.

## Phase remediation plan

### Phase 1 — layout shell, z-index scale, zero-overlap foundation

- Introduce one tokenized z-index scale and apply it to sidebar, topbar, status bar, assistant, popovers, modals, toasts, and skip link.
- Reserve bottom space for the status bar; end the sidebar above it.
- Remove the duplicate floating AI launcher in favor of the compact status-bar launcher.
- Make right/left/bottom assistant dock modes layout-aware so they do not cover the workspace.
- Fix mobile document overflow in `.studio-grid` and the status bar.
- Prevent Vite font inlining so bundled fonts load from same-origin files under the existing CSP.

### Phase 2 — header, sidebar, drawer, and tabs

- Replace the permanent mobile rail with a 256px slide-over drawer, scrim, Escape close, and mobile menu button.
- Consolidate the topbar to breadcrumbs/page context, one global search/command action, health, notifications, intelligence toggle, and a single user/menu control.
- Move workspace context, workspace save/restore, application filter, density, theme, and high contrast into focused menus instead of permanent sidebar/topbar clutter.
- Keep sidebar groups to existing pages only, with 18px icons, single-line labels, and a calm active pill.
- Add keyboard-accessible roving-tab behavior to the shared tab primitive and key custom tab bars.

### Phase 3 - calm visual system and polish

- Adopt the requested calm palette: app canvas `#F8FAFC`, white elevated surfaces, deep slate text, indigo `#4F46E5`, and muted semantic status colors.
- Normalize typography around Inter, 22-24px page titles, 14-15px body, 12px labels, and tabular numerals for metrics/tables.
- Normalize radius: 8px controls, 12px cards, 16px modals.
- Use 150-200ms `cubic-bezier(0.16, 1, 0.3, 1)` transitions and preserve reduced-motion behavior.
- Verify 1440px, 768px, and 390px for overlap, drawer/tab interaction, focus visibility, horizontal overflow, and console errors.


## Implemented remediation and final verification

Implementation date: 2026-12-05  
Final runtime evidence: `docs/layout-audit/final/layout-audit.json` plus the desktop/tablet/mobile captures in `docs/layout-audit/final/`.

### Phase 1 — layout shell, z-index scale, and zero-overlap foundation

Implemented:

- Replaced ad hoc z-index values with a canonical shell scale for navigation, topbar, status bar, assistant, navigation scrim, popovers, modals, toasts, and skip link.
- Constrained the shell to viewport height: sidebar ends above the 26px status bar, `.main` is height-constrained, and `main` is the single vertical scroll container.
- Removed the duplicate floating AI launcher. The compact status-bar AI action is now the single entry point.
- Made right/left/bottom AI dock modes layout-aware by resizing the workspace instead of covering it.
- Made the intelligence panel a static flex panel inside `.workspace-body` rather than an overlay.
- Added mobile single-column overrides for studio/monitoring grids and shrinkable status-bar items.
- Disabled Vite asset inlining for fonts (`assetsInlineLimit: 0`) so the strict same-origin CSP does not block bundled font data URIs.
- Added `/favicon.svg` as a public static asset and permitted it in Spring Security.
- Added a public `/api/session` bootstrap endpoint so the unauthenticated shell no longer generates a noisy 401 from `/api/me`.

Trade-offs and edge cases:

- `/api/session` is intentionally public but exposes only whether an authenticated session exists and minimal user identity when present; it does not expose secrets or workspace data.
- The right/bottom assistant dock consumes workspace space while open. This is deliberate: it preserves zero overlap but reduces available content width/height.
- Font files are emitted as separate static assets instead of inline data URIs. This adds requests but preserves the strict CSP and single-JAR deployment model.

### Phase 2 — top header, sidebar, drawer, and tabs

Implemented:

- Rebuilt the topbar around breadcrumbs/page context, one global search entry, workspace controls, notifications, intelligence toggle, and one user menu.
- Moved API version, environment, project, application, workspace save/restore, density, theme, and high-contrast controls into focused workspace/user menus.
- Replaced the permanent tablet/mobile icon rail with a 260px slide-over drawer, scrim, Escape close, and automatic close after navigation.
- Restored access to Knowledge, Connection Health, and Network Diagnostics through the canonical navigation model instead of leaving them as hidden keyboard-only surfaces.
- Removed the dead duplicate navigation model from `App.tsx`; `NAV_GROUPS` is now the single source used by navigation, breadcrumbs, and command metadata.
- Renamed the navigation group formerly called `Architecture` to `System Design` so the group and the `Architecture` page no longer share the same accessible name.
- Kept navigation groups within the requested 1–6 item range, with 18px stroke icons, single-line labels, collapsible groups, and a quiet active pill.
- Added roving tabindex plus ArrowLeft/ArrowRight/Home/End behavior to shared and custom tab bars.
- Consolidated the Developer Utilities tools into one visible, labelled `tablist` while retaining compact group headings.
- Restyled tabs as segmented controls with horizontal scrolling at narrow widths rather than clipping or wrapping unpredictably.

Trade-offs and edge cases:

- All 18 modules remain visible in the sidebar. This makes the drawer/sidebar scroll at short viewport heights, but avoids hiding product capability behind undocumented shortcuts.
- Group collapse state and sidebar collapse state remain local preferences only; no server-side state or routing contract was introduced.
- The application remains state-driven rather than introducing a new router in this remediation. No route/data-fetching contracts were rewritten.

### Phase 3 — calm visual system and polish

Implemented:

- Adopted the calm light palette: `#F8FAFC` canvas, white elevated surfaces, `#E2E8F0` hairlines, deep slate text, muted secondary text, and deep indigo `#4F46E5` as the primary accent.
- Muted semantic status colors and soft status backgrounds for success, warning, danger, info, and AI states.
- Normalized typography around bundled Inter and JetBrains Mono, 22–24px page titles, 14–15px body copy, 12px labels, and tabular numerals for metrics/tables/badges.
- Normalized radii and spacing: 8px controls, 12px cards, 16px modal/large surfaces, 24px desktop page padding, and 16px mobile padding.
- Standardized calm 150–200ms `cubic-bezier(0.16, 1, 0.3, 1)` motion and retained reduced-motion behavior.
- Strengthened visible focus states and preserved keyboard access across navigation, tabs, menus, dialogs, and the assistant.

### Final automated audit result

Final audit coverage: 18 modules × 3 viewports = 54 runtime samples.

| Check | Result |
| --- | ---: |
| Console errors | 0 |
| Shell overlaps | 0 |
| Content collisions | 0 |
| Duplicate topbar controls | 0 |
| Clipped topbar controls | 0 |
| Horizontal overflow samples | 0 |
| Navigation mismatches | 0 |
| Invalid tablists | 0 |
| Mobile drawer opens | Pass |
| Mobile drawer closes with Escape | Pass |
| Tab ArrowRight advances selection | Pass |
| Tab focus follows selection | Pass |
| AI dock is layout-aware and clear of status bar | Pass |

### Verification commands completed

- `npm run build` — TypeScript and production Vite build pass.
- `npm test` — 23/23 frontend test files, 143/143 tests pass.
- `mvn surefire:test` — 428 backend tests, 0 failures, 0 errors, 1 skipped.
- `mvn package -DskipTests -Dexec.skip=true` — single executable JAR build passes.
- `node scripts/layout-audit.mjs docs/layout-audit/final` — 54/54 samples collected with zero failed checks.

### Pre-existing backend defects fixed during verification

These failures existed before the UX branch but blocked a clean full-backend verification on Windows:

- `NetworkDiagnosticsService.wellKnownBrowserLocations()` now filters null/blank PATH entries before path resolution.
- `BrowserChannelTest.versionProbeRunsTheBinary` is now platform-aware instead of attempting to execute a Unix shell script as a Windows binary.

