# ADR-01 — Private-host approval is a separate admin-only, audited action

- **Status:** Accepted (approved by the user 2026-12-01 23:12 CST, with the Phase 1 plan)
- **Date:** 2026-12-02
- **Deciders:** user (Phase 1 approval), Phase 1 Chunk 1 builder
- **Fixes:** F-SEC-01 (SSRF guard bypass via auto-approve), D14 (discovery-subrequest check)
- **Branch:** `feat/enterprise-integration-reliability`

## Context

`NetworkGuard` genuinely protects only the generic Request Studio path. Three
independent paths defeated it for connector traffic:

1. `ConnectionService.connectBody` called `approved.approve(baseUrl)`
   unconditionally before saving and before verify — any ADMIN/DEVELOPER/
   TESTER connecting any provider (including `custom`) approved that host.
2. `ApprovedHosts.refresh()` rebuilt the approved set from stored
   `integrations` + `connections` rows and added any host whose DNS resolved
   private into `dynamicPrivate`. `privateApproved(host)` calls `refresh()`,
   so by the time `validateConnectorBase` ran its private-host branch, the
   just-saved connection had already made `privateApproved(host) == true`
   and the guard was skipped entirely. The private-host branch was dead code
   for any stored connection. The same promotion defeated the
   `doOnConnected` peer check.
3. `IntegrationService.save` (ADMIN) also auto-approved, and
   `OAuthService.start` approved preset authorize/token hosts silently.

Net effect: any authenticated user with connect rights could point a
`custom` (or `splunk`, `ollama`, …) connection at
`http://169.254.169.254/` (cloud metadata), `http://localhost:18080/`
(Friday daemon), or any internal service, and the platform would call it
**with the user's stored credential attached**.

A fourth, smaller hole lived in `ApprovedHosts.enforce()`: it returned early
for any private-looking host, so an unapproved private site passed
`enforce()` on its own (this mattered for paths that only call `enforce()`,
e.g. SplunkClient, ReplayService, StudioService, NotifyService webhooks, and
DiscoveryService navigation — including legacy rows saved before this fix).
And `DiscoveryService.approveSubrequest` checked `allows()` only, with no
`NetworkGuard` check at all (D14).

## Decision

A private host is reachable only through one of these, and never as a side
effect of connecting:

1. **Operator bootstrap** — `INTEGRATION_HOSTS` /
   `INTEGRATION_PRIVATE_HOSTS` env lists (unchanged).
2. **Explicit admin-only, audited approval** — `POST
   /api/admin/private-hosts` (`{"host", "reason"}`; reason required),
   `DELETE /api/admin/private-hosts?host=…`, `GET
   /api/admin/private-hosts`. One row per host in the
   `private-host-approvals` record kind (id `private-host:<host>`), plus a
   row in the V7 `connection_audit` table (`action`
   `private-host:approve` / `private-host:revoke`, provider
   `private-host`, subject = the host). The endpoints are
   `@PreAuthorize("hasRole('ADMIN')")`; the kind is blocked from the generic
   record endpoints.
3. **Two well-known public OAuth token hosts** — `auth.atlassian.com` and
   `login.microsoftonline.com`. These are fixed provider presets, not user
   input, so listing them cannot smuggle an attacker host past the guard.
   They exist only so token refresh keeps working now that
   `OAuthService.start()` no longer approves hosts. A custom token host is
   NOT in this set.

Supporting changes:

- `ApprovedHosts.refresh()` reads **only** the persisted approvals. Stored
  `integrations` / `connections` rows never promote a host.
- `ApprovedHosts.approve()` is narrowed to public hosts only (it is kept
  for `NotifyService.enableDestination`'s explicit public-webhook opt-in
  after preview + `confirm:true`). A private host passed to it is ignored.
- `ApprovedHosts.validateConnectorBase()` rejects a private host that is
  not approved, with a message pointing at the admin endpoint. For an
  approved host it still resolves every address and runs the guard on any
  address outside private-unicast (RFC 1918 / ULA): **approval covers
  private-unicast only — link-local (cloud metadata), loopback, CGNAT,
  multicast and other reserved ranges stay blocked even for approved
  hosts.**
- `ApprovedHosts.checkConnectedAddress()` always runs: an approved private
  host is allowed only when the peer actually connected is a
  private-unicast address; every other peer goes through the guard.
- `ApprovedHosts.enforce()` no longer auto-approves the connection base,
  and no longer returns early for a private-looking host. A private host
  must be approved even when it equals the connection site (this closes
  the legacy-row hole for enforce-only paths).
- `ApprovedHosts.checkSubrequest()` (D14) replaces the allows()-only
  discovery check: an explicitly approved private host passes, everything
  else must pass the `NetworkGuard` as a public URL.
- `OAuthService.start()` validates the token URL with
  `validateOutboundUrl()` instead of approving hosts. The authorize URL is
  browser-side only (the server never fetches it) and is not validated.
  `OAuthService.post()` / `get()` run the same check on every server-side
  fetch. The callback verifies the fresh token before marking CONNECTED
  (D13, see below).
- `IntegrationService.save()` and the WINDOWS branch of `target()` no
  longer approve. (WINDOWS auth keeps its own pinned-address policy —
  site-local allowed, loopback/link-local/metadata rejected — because that
  transport targets intranet hosts by design; see Consequences.)
- `ConnectionService.connectBody()` no longer approves. A private base URL
  can still be saved without a credential, but no call is ever made until
  verify/call passes `validateConnectorBase`.

## What approval does NOT do

- It does not disable the guard: approved hosts are still subject to the
  connected-peer check and to the private-unicast-only rule.
- It does not approve a port, path, or scheme — approvals are host-only.
- It does not cover the Friday daemon exemption: `friday` + the configured
  `FRIDAY_URL` keeps its exact-match local exemption (unchanged).
- It does not persist public-host approvals: `approve()` stays in-memory
  only (pre-existing behaviour — a restart drops it until the destination
  is re-enabled).

## Consequences

- **Legacy private connections break loudly, not silently.** A connection
  saved before this fix that points at a private host now fails verify /
  test with "Private host '…' is not approved. An administrator must
  approve it first (POST /api/admin/private-hosts) with a reason." The
  admin approves it once and the connection works again. This is
  intentional: the old behaviour was the vulnerability.
- **Private webhook destinations** (`NotifyService.enableDestination`)
  can no longer be enabled for a private host until an admin approves it;
  the enable call fails with the approval guidance. Public webhook hosts
  are unaffected.
- **Multi-host recordings / replay:** a replay target whose host differs
  from the connection site now needs that host approved (bootstrap or
  admin action). Previously any host belonging to any stored connection
  passed `enforce()` via `refresh()`.
- **Custom OAuth token hosts:** the built-in presets keep working
  (well-known hosts). A custom `tokenUrl` host must be a public host (and,
  for refresh, listed in `INTEGRATION_HOSTS`) or an admin-approved
  private host, or `TokenRefresher` will fail at `enforce()`. The failure
  message points at the approval endpoint.
- **WINDOWS auth carve-out:** `WindowsAuthTransport` pins the resolved
  address and rejects loopback/link-local/metadata itself; it never went
  through `validateConnectorBase`, and this ADR does not change that.
  A WINDOWS connection to an RFC 1918 host remains allowed by the
  transport's own policy.
- **Audit:** every approval/revocation is in `connection_audit`
  (per-user view at `GET /api/audit/mine`). Approvals have no expiry and
  no retention yet (see Remaining work).

## Alternatives considered

- **Env-only allowlist (no admin endpoint).** Rejected: no audit trail, no
  per-host reason, changes require a restart/redeploy, and operators
  cannot approve a host discovered at runtime (e.g. during pairing).
- **Per-connection approval by the connecting user.** Rejected: that is
  self-approval by the requester — the same party that chose the host.
  Private-host trust is an administrator decision.
- **Approving at connect time with an explicit checkbox.** Rejected for
  the same reason: the connecting user is not the administrator, and a
  checkbox on the connect form would reintroduce the bypass with one
  click.

## Related

- F-SEC-02 (generic record GETs) is fixed in the same chunk by
  owner-scoping in `PlatformController` + owner-stamping in
  `RecordStore.save`; see `docs/SECURITY_ARCHITECTURE.md`.
- D1/D13 (OAuth verify / callback) are fixed in the same chunk:
  `ConnectionService.verify()` routes OAuth Jira/Confluence through
  `JiraService` / `ConfluenceService.oauthRuntime()` (incl. `ensureFresh`
  refresh), and `OAuthService.callback()` calls `/myself` (Jira) or
  `/user/current` (Confluence) on the OAuth route before marking
  CONNECTED. Copilot/custom presets have no identity probe available with
  the granted scopes and keep the previous callback behaviour; that gap is
  recorded in `docs/SECURITY_ARCHITECTURE.md`.

## Remaining work

- Approval expiry / periodic re-approval and retention for
  `private-host-approvals` and `connection_audit` (D17 covers the audit
  table generally).
- An Admin-page UI for the approvals list (backend only in this chunk).
- Consider a `GET /api/admin/private-hosts` consumer in Connection Health
  so a blocked private host shows its approval state, not just the error.
