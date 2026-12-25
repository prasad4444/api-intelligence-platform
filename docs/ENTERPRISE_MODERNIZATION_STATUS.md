# Enterprise Platform Modernization — Status (sections 1-40)

Branch: `feat/enterprise-platform-modernization`. No PR, no merge.

## Implemented (real code, additive modules under `com.apiintel.platform`)
- Phase 1 (`10ee3d8`): connector SDK/registry, AES-256-GCM vault cipher, RBAC model, navigation model.
- Phase 2 (`899851b`): real HTTP connectors — GitHub, Jira, Splunk (health), OpenAI, generic REST —
  with SSRF guard, permission-enforced execute/health endpoints, audit log, design tokens + Shell.
  Credentials are transient per request (from vault by caller), never stored/logged here.
- Phase 3-4 (`042466d`): DAG pipeline engine (levels, conditions, retries, approval + quality gates,
  cancellation, history; unknown handlers fail honestly), repository analyzer, JUnit plan/skeleton
  generator, BDD Gherkin generator + duplicate-step detection, JaCoCo parser, failure classification.
- Phase 5: honest marketplace capability matrix + custom-connector validation, MCP-style JSON-RPC
  tools endpoint (read/validate only), platform health/audit endpoints, secret redaction, webhook
  HMAC verification, rate limiter, Flyway V8 tables (audit/connections/pipelines/repo mappings/test jobs).

## Honestly NOT done / blockers
- Live connector verification: needs user credentials (GitHub/Jira/Splunk/OpenAI tokens). Unit tests
  use fake transport — mocked, labeled. Existing Jira/GitHub/Splunk services not yet re-routed through
  PlatformConnector (adapters are parallel, additive).
- UI: Shell/navigation/design system exist as components; not yet wired into existing App.tsx routes.
  Pipeline designer is model+validation, not drag-and-drop canvas. JUnit/BDD studios are backend core +
  endpoints, not full studio UIs. Generated tests are proposals requiring assertion completion,
  compile/execute, and approval before any repo commit — never auto-committed, no auto-PR.
- RBAC enforced on new platform endpoints; existing controllers/SecurityConfig unchanged.
  Multi-user admin UI, OAuth flows, Devin adapter, Splunk search jobs, AI orchestration streaming:
  not implemented. Playwright remains fallback only; no browser automation added.
- Build/tests NOT run in the authoring environment (no Java/Maven, no full checkout).
  Branch CI (`.github/workflows/verify.yml`) is the verification gate. JaCoCo 80% gate in pom.xml
  may fail until coverage is measured on CI.
- H2 still present in pom.xml (pre-existing); removal needs CI-verified change, not done blind.

## Phase 6 (continued)
- CI: verify.yml now also triggers on feat/enterprise-platform-modernization (previously main/PR only,
  so this branch had NO CI). Branch CI is the build/test gate; no Java/Maven in authoring env.
- UI wired into App.tsx nav/routing: Pipeline Designer (drag-drop canvas, validate/run via API),
  JUnit Studio, BDD Studio, Platform Admin (access grants UI).
- Devin adapter: official api.devin.ai/v1 sessions API, honest unconfigured failure, approval-gated writes.
- OAuth scaffolding: authorization-code + PKCE, single-use state, SSRF-guarded provider URLs,
  token returned once for vault storage, never logged.
- Multi-user admin API + V9 platform_access_grants (SQLite/JdbcTemplate), ADMIN_USERS enforced.
- Still not live-verified: Devin/OAuth/connectors need user credentials; generated tests remain
  proposals until compile/execute/approve; existing auth accounts unchanged (grants complement them).
