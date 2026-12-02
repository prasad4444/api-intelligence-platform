# Security Architecture

**Status:** current as of Phase 1 Chunk 1 (`feat/enterprise-integration-reliability`).
**Supersedes:** the pre-Phase-1 behaviour documented in the Phase 0 audit
(F-SEC-01, F-SEC-02, D1/D13/D14). Details of the private-host decision live
in `docs/adr/ADR-01-private-host-approval.md`.

## 1. Outbound calls and SSRF (F-SEC-01 — fixed)

Every outbound call the platform makes goes through one of these gates:

| Path | Gate |
|---|---|
| Generic Request Studio send | `NetworkGuard.validate` directly |
| Connector / provider calls (`IntegrationService.call`) | `ApprovedHosts.validateConnectorBase` + `checkConnectedAddress` (connected-peer check, always runs) |
| Discovery navigation / replay / Splunk / webhooks | `ApprovedHosts.enforce` (host must equal the connection site or an approved host) |
| Discovery subrequests | `ApprovedHosts.checkSubrequest` (D14: approved private host, else `NetworkGuard`) |
| OAuth token / resources fetches | `ApprovedHosts.validateOutboundUrl` |
| Windows auth transport | `WindowsAuthTransport` pinned-address check (its own policy; see §2) |

`NetworkGuard` rejects non-HTTP(S) URLs, credentials/fragments, unresolvable
hosts, loopback, any-local, link-local, site-local, multicast, `0/8`, CGNAT
`100.64/10`, `≥224`, `198.18/15`, IPv6 ULA and 6to4/documentation prefixes.
Reactor Netty clients use `followRedirect(false)`, a 30s timeout and a 2 MB
cap.

### Private hosts (ADR-01)

A private host is reachable only if it is:

- listed in the operator bootstrap env (`INTEGRATION_HOSTS` /
  `INTEGRATION_PRIVATE_HOSTS`), or
- approved by an administrator through `POST /api/admin/private-hosts`
  (`{"host", "reason"}`; reason required), persisted in the
  `private-host-approvals` record kind and audited in the V7
  `connection_audit` table (`private-host:approve` / `private-host:revoke`).

Saving a connector or connecting a personal account **never** approves its
host, and `ApprovedHosts.refresh()` **never** promotes stored connections
into the approved set. Approval covers private-unicast (RFC 1918 / ULA)
only: link-local (cloud metadata), loopback, CGNAT and other reserved
ranges stay blocked even for approved hosts, and the connected-peer check
runs regardless of approval state.

Two well-known public OAuth token hosts (`auth.atlassian.com`,
`login.microsoftonline.com`) are allowlisted as fixed provider presets, not
user input, so token refresh keeps working. A custom token host is not in
that set.

The Friday daemon keeps its exact-match local exemption (`friday` provider
+ configured `FRIDAY_URL`, default `http://localhost:18080`).

## 2. Windows auth carve-out

`WindowsAuthTransport` targets intranet hosts by design (curl SSPI with the
user's Windows account). It pins the resolved address and rejects
loopback/link-local/metadata itself, and never went through
`validateConnectorBase`. A WINDOWS connection to an RFC 1918 host remains
allowed by that transport's own policy. This is deliberate, not a bypass:
the call runs as the user on their workstation with a pinned address.

## 3. Record access (F-SEC-02 — fixed)

Generic record endpoints (`GET /api/records/{kind}`, `GET
/api/records/{kind}/{id}`, `GET …/versions`) are owner-scoped:

- `RecordStore.save` stamps the creator as `owner` (username) on every
  record unless the caller already stamped `owner`/`ownerId`, so records
  are owner-scoped from creation whatever path saved them (generic
  endpoint, workspace import, scheduler, AI drafts).
- A non-ADMIN caller sees only rows they own (`owner` username,
  `requester`, or `ownerId` user id). Rows without any owner (created
  before this change) are ADMIN-only until re-saved. A cross-user single
  read returns 404, not 403, so existence is not leaked.
- ADMIN sees everything (unchanged from before for admins).
- `events` additionally shows PENDING rows to REVIEWERs, so the approvals
  queue keeps working. Other event states stay owner-scoped.
- Shared kinds: `rules` (ADMIN-written lint policy, no secrets) and
  `governance-runs` (evaluation snapshot) are readable by any authenticated
  user; governance-run scores are filtered to the caller's own specs, with
  the aggregate recomputed.
- `integrations` is served as the redacted public view (same projection as
  `GET /api/connections/definitions`), never the raw row; revision payloads
  for it are ADMIN-only.
- `environments` is ADMIN-only through the generic endpoints; other roles
  use the dedicated `/api/environments` endpoint (redacted values).
- Blocked from the generic endpoints entirely (dedicated endpoints exist):
  `ai-drafts`, `ai-checks`, `connections`, `captured-requests`,
  `discovery-sessions`, `private-host-approvals`.
- POST stays role-gated (ADMIN/DEVELOPER/TESTER); DELETE stays ADMIN-only;
  restore is ADMIN/TESTER and ownership-checked for TESTERs.

Dedicated endpoints that already enforced ownership (`/api/connections`,
`/api/discovery/requests`, `/api/audit/mine`, notify destinations, knowledge
search) are unchanged. Project/resource/environment authorization (full
§54) is still Phase 3 work — this fix is owner-scoping, not a permission
model.

## 4. OAuth (D1/D13 — fixed)

- `ConnectionService.verify()` routes OAuth Jira/Confluence connections
  through `JiraService` / `ConfluenceService.oauthRuntime()` (public since
  this chunk), which runs `TokenRefresher.ensureFresh` and calls the
  provider identity endpoint on the `api.atlassian.com` route with the
  stored credential as `Authorization`. The old unauthenticated site-URL
  `/myself` call is gone for OAuth connections.
- `OAuthService.callback()` verifies the fresh token before marking
  CONNECTED for Jira (`/ex/jira/{cloudId}/rest/api/3/myself`) and
  Confluence (`/ex/confluence/{cloudId}/wiki/rest/api/user/current`). A
  failed verification marks RECONNECT_REQUIRED; no selected site leaves the
  connection NOT_CONNECTED until a site is chosen and the connection is
  tested.
- **Known gap:** Copilot and custom presets have no identity probe
  available with the granted scopes (the Entra app has no `User.Read`), so
  their callbacks still mark CONNECTED without verification. A Graph `/me`
  probe needs a scope decision; recorded here, not silently fixed.

## 5. Audit

- V1 `audit` (platform-wide, ADMIN-only `GET /api/audit`) and V7
  `connection_audit` (per-user, `GET /api/audit/mine`; actor = principal).
- Connection connect/test/reconnect/disconnect/delete/dedupe, OAuth
  connect, and private-host approve/revoke all write `connection_audit`
  rows. Audit writes are catch-and-log and never break the operation.
- Reasons must never contain credentials or tokens (callers are
  responsible; `AuditService` stores exactly what it is given).

## 6. Credentials and Vault

- AES-256-GCM Vault, fresh 96-bit IV per value, AAD binds name (or
  owner|connection|name). No plaintext credential egress; secrets are
  scoped per owner + connection; `deleteConnection` wipes them.
- OAuth tokens live in the vault (`credential` = `Bearer <token>`,
  `refresh_token`, `token_expiry`, `client_secret`); refresh is
  single-flight so rotating refresh tokens are used once.
- `aiBodyFormat` (Chunk 4): `ConnectionService.copyIfPresent` /
  `mergeDefinition` now carry it on connect, so a Stylus multipart
  template keeps `aiBodyFormat=multipart` on the stored connection row
  instead of silently dropping to JSON.

## 7. What is still open (not fixed by this chunk)

- Captures persist secrets in plaintext SQLite (D2) and related
  sanitization gaps (D4/D10/D18) — Phase 1 Chunk 2 (sanitization).
- Self-approval is still allowed and approvals never expire (P1-6).
- Audit reasons are unredacted (P1-7); `connection_audit` has no
  retention (D17); no global rate limiting; no SSO; no credential
  rotation views.
- No live verification exists anywhere yet: the WireMock fixture tests in
  this chunk prove the OAuth routing, not a real Atlassian tenant. Live
  Jira OAuth + Confluence OAuth (`/wiki` route, D15) verification is a
  user-side step.
