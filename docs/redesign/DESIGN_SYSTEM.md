# Developer Platform design system

## Product identity

Developer Platform is an enterprise engineering workspace for API design, request execution, testing, delivery coordination, AI assistance, integrations and operational investigation. The interface is optimized for dense technical work, long daily usage, keyboard-driven navigation and restricted enterprise deployment.

The redesign intentionally avoids copying proprietary product branding or source. It applies original implementations of common high-quality developer-tool patterns: calm grouped navigation, precise typography, compact controls, contextual actions, resilient empty states and operationally meaningful status color.

## Foundations

### Color tokens

Tokens are defined in `frontend/src/design-system.css` using CSS custom properties.

Light theme:

- Application background: `#F8FAFC`
- Primary surface: `#FFFFFF`
- Secondary surface: `#F1F5F9`
- Navigation sidebar: `#0F172A`
- Primary action: `#2563EB`
- Primary text: `#0F172A`
- Secondary text: `#64748B`
- Border: `#E2E8F0`
- AI accent: `#7C3AED`

Dark theme:

- Application background: `#09090B`
- Primary surface: `#18181B`
- Secondary surface: `#202024`
- Navigation sidebar: `#101014`
- Primary action: `#60A5FA`
- Primary text: `#FAFAFA`
- Secondary text: `#A1A1AA`
- Border: `#27272A`
- AI accent: `#A78BFA`

Semantic tones are independently adjusted for light and dark themes:

- Success: green
- Warning: amber
- Error: red
- Information: blue
- AI-generated or AI-assisted content: violet
- Disabled or unavailable: neutral gray

Legacy variables used by pre-existing feature modules are aliased to the centralized tokens so older components participate in the same system without losing functionality.

### Typography

The interface uses the local system UI font stack with Inter as the preferred first choice when already available on the machine. No public CDN font dependency was introduced, preserving restricted-network deployment. Monospace technical content uses JetBrains Mono when locally available and otherwise falls back to approved system monospace fonts.

Scale:

- Page titles: 24–28px
- Section headings: 18–20px
- Card headings: 14–16px
- Standard body: 14px
- Dense tables and controls: 12–13px
- Metadata: 10–12px

### Spacing, shape and elevation

- Spacing follows a 4px base scale.
- Small controls use 6px radius; panels use 8–10px radius.
- Borders are preferred over heavy shadows.
- Raised surfaces use restrained shadows only for modal or menu layering.
- Decorative illustration and large empty hero surfaces were removed from the primary workspace.

## Themes and density

The application supports light, dark and system-default themes. Preference is persisted locally.

Workspace density supports:

- Compact: dense operational use
- Comfortable: default balance
- Spacious: lower-density reading and presentation use

Density is applied through `body[data-density]` and persisted locally.

## Application shell

### Sidebar

- Approximately 240px expanded and 64px collapsed
- Collapsible with persistent preference
- Searchable module filter
- Logical groups: Workspace, API Engineering, Engineering Operations, AI Intelligence, Architecture and Utilities, Administration
- Favorites and recent modules
- Expandable groups with persistent state
- Active-page indicators
- Icon-only collapsed mode with accessible labels/tooltips

### Top bar

- Breadcrumbs
- API contract/context selector
- Environment selector
- Global search and command palette
- Knowledge search
- Integration health summary
- Notification center with unread count, recent items, mark-read action and operational-inbox navigation
- Theme selector
- Density selector
- Intelligence panel toggle
- User identity and sign-out

### Main workspace

- Uses available horizontal space rather than narrow generic admin containers
- Supports wide technical pages
- Request Studio uses a full-height workbench layout
- Module-level lazy loading uses route-level fallback skeletons
- Module error boundaries prevent one feature from blanking the entire application

### Contextual intelligence panel

Optional right-side panel with:

- Contextual next actions
- Failing runs and pending reviews
- Related API contracts
- Workspace signals

The panel is collapsible, persistent and hidden on smaller screens so it does not obstruct the primary workspace.

## Component inventory

Core shared primitives:

- `Panel`
- `Badge`
- `Records` table renderer
- `JsonView`
- `Field`
- `Empty`
- `Editor` modal
- Tabs and filter toolbars
- Loading skeleton
- Module error boundary
- Empty-state and error-state patterns

Feature-specific reusable experiences:

- Swagger/OpenAPI operation explorer
- Endpoint details and schema viewer
- Contract comparison and revision evidence
- Request Studio collections, tabs, editors and response panes
- Test generation and execution evidence
- Chat provider selector, conversation list, context attachments, confirmation preview and streaming states
- Integration cards, connector editor and approval workflow
- Monitoring query/report designer, schedules, alerts and investigations
- GitHub repository rows, pull-request cards and decoded file previews
- Architecture zoomable diagram canvas and dependency inventory
- Developer utility input/output panels

## Interaction standards

- Primary buttons are blue and reserved for forward actions.
- Destructive or high-impact operations require explicit confirmation where already implemented by the backend/workflow.
- AI requests show provider identity and require preview/confirmation before workspace context is sent.
- Empty states explain what is missing and provide a next action where meaningful.
- Loading states use skeletons or explicit progress indicators.
- Errors include a user-readable explanation and technical details where appropriate.
- Keyboard focus is visible.
- Reduced-motion preferences disable nonessential animation.

## Accessibility standards

Target: WCAG 2.2 AA.

Implemented patterns include:

- Semantic navigation, headings, dialogs, tab roles and status regions
- Skip link for direct keyboard access to the main workspace
- Keyboard-operable command palette
- Visible focus rings
- Accessible names for icon-only controls
- Color-independent state text
- Theme-specific contrast tokens
- Reduced-motion handling

Automated browser screenshots were captured for light, dark and mobile viewports. Manual assistive-technology testing is still required before claiming full WCAG conformance.

## Performance standards

- Heavy feature modules are lazy-loaded.
- Monitoring and Connection Studio are separate lazy chunks.
- Mermaid/diagram dependencies remain split from the initial bundle.
- Request Studio retains its dense local workspace model.
- No public runtime CDN dependencies were introduced.

Production build comparison on this branch:

- Initial JavaScript before route lazy-loading work: approximately 645 kB minified / 188 kB gzip
- Initial JavaScript after route lazy-loading work: approximately 282 kB minified / 87 kB gzip
- Feature page chunk: approximately 271 kB minified / 79 kB gzip
- Monitoring chunk: approximately 51 kB minified / 13 kB gzip
- Connection Studio chunk: approximately 35 kB minified / 10 kB gzip

The remaining large chunks are primarily diagram/editor dependencies and shared feature code. Further splitting inside `pages.tsx` is a maintainability opportunity but was not required to preserve existing behavior.
