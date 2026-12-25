# Enterprise Platform Modernization — Phase 1 (foundation)

Branch: `feat/enterprise-platform-modernization` (from main 5444a2b). No PR, no merge.

## Implemented (real code, additive — no existing file modified)
- Connector SDK: `PlatformConnector`, typed metadata/capabilities/support levels/mechanisms,
  `ConnectorRegistry` (duplicate-id rejection, sorted catalog, unknown-connector failure),
  `GET /api/platform/connectors` metadata-only catalog. Playwright = fallback mechanism only.
- Vault cipher: `AesGcmCipher` AES-256-GCM, 12-byte random nonce, versioned `v1:` format,
  32-byte base64 key validation, masking. Existing `com.apiintel.security.Vault` stays
  authoritative until a planned migration; this does not replace it silently.
- RBAC scaffolding: granular `Permission` + role bundles (Super Admin/Admin/Lead/Developer/QA/Viewer),
  least-privilege defaults (only Super Admin has ADMIN_VAULT; Viewer cannot execute connectors).
- Frontend navigation model + admin gating + Vitest tests (not yet wired into App.tsx).
- JUnit tests: registry, vault round-trip/tamper/key validation, RBAC.

## Honestly NOT done / not faked
- No new live connectors (Devin/OpenAI/etc.) — catalog is empty until real adapters register.
  Existing Jira/GitHub/Splunk integrations are not yet adapted to PlatformConnector.
- RBAC not yet enforced in SecurityConfig / existing controllers; UI shell not rewired.
- Pipeline designer, JUnit/BDD studios, marketplace UI, MCP server: later phases.
- Main build status: not verified here (no Java/Maven in this environment); CI on the branch
  is the verification gate. Frontend tests not run here for the same reason (no repo checkout).

## Next phases
1. Adapt existing GitHub/Jira/Splunk services to PlatformConnector; enforce permissions server-side.
2. Wire navigation shell into App.tsx; connector marketplace UI on the catalog endpoint.
3. Pipeline engine; then repository-aware JUnit/BDD studios (sections 25-40).
