# Session Management

How the platform tracks connection sessions, what happens when a session
or credential expires, and how paused work resumes. Covers §14
(authentication and session intelligence) and the §47 human states as
implemented in Phase 1.

## Connection states (§14)

Every personal connection carries one of fifteen states
(`ConnectionState`, `com.apiintel.integrations`). The states are written
by `ConnectionService.verify()` and the `mark*` helpers, and surfaced in
Connection Health (`GET /api/connections/health`).

| State | Meaning | Health |
|---|---|---|
| `NOT_CONFIGURED` | Saved but never given a credential | never tested / attention |
| `CONFIGURING` | A connect is in progress (reserved) | attention |
| `AUTHENTICATION_REQUIRED` | No usable credential for the configured auth type | attention |
| `CONNECTING` | A verify is in flight (reserved) | attention |
| `CONNECTED` | Verified identity with a live provider call | healthy |
| `DEGRADED` | Connected, but responses drifted or a probe partially failed | attention |
| `SESSION_EXPIRED` | Credential/session expired (401, refresh failure, token expiry) | attention |
| `NETWORK_UNAVAILABLE` | Provider host could not be reached | attention |
| `PERMISSION_DENIED` | Credential works but the account lacks access (403) | attention |
| `RATE_LIMITED` | Provider rate-limited the call (429) | attention |
| `SCHEMA_CHANGED` | Provider response shape changed (drift) | attention |
| `RECORDING_REQUIRED` | Connector needs a fresh browser recording | attention |
| `USER_ACTION_REQUIRED` | A human step is needed (MFA, consent, sign-in) | attention |
| `DISABLED` | Explicitly disconnected/disabled by the owner | disabled |
| `ERROR` | Anything else; provider message in `lastError` | error |

Only an unclassified provider failure is `error`. Every named,
human-fixable condition is `attention`, and an explicitly disabled
connection is `disabled` — it is not an error, the owner turned it off.

### How verify classifies failures

`ConnectionState.classifyFailure` maps the provider error text to the
most specific state. The provider error text produced by
`IntegrationService` always starts with `Provider returned HTTP <status>`,
so the status token is the reliable signal; word markers cover providers
that surface the failure without a status (Splunk `SPLUNK_AUTH`, refresh
failures, raw transport errors). Order matters: the 401 advice also
mentions permissions, so the HTTP status is checked first and a 401 never
lands in `PERMISSION_DENIED`.

### Legacy states

Before this change the model had four states (`NOT_CONNECTED`,
`CONNECTED`, `RECONNECT_REQUIRED`, `ERROR`). Those names are never
written any more, but rows written before the change still carry them.
`ConnectionState.fromStored` maps them forward on read
(`NOT_CONNECTED` → `NOT_CONFIGURED`, `RECONNECT_REQUIRED` →
`SESSION_EXPIRED`) so Health, approval guards, and the UI never have to
special-case history. Stored rows are not rewritten.

`ConnectionService.markReconnect` is kept as a deprecated alias for
`markSessionExpired` so the replay, discovery, and report callers that
used the old name keep compiling. New code calls `markSessionExpired`
(for 401/refresh failures) or `markPermissionDenied` (for 403)
directly. Chat splits the two the same way: a 401 in a chat send marks
the connection `SESSION_EXPIRED`, a 403 marks it `PERMISSION_DENIED`.

### Where the states are enforced

- **Calls:** `ConnectionService.runtimeConfig` accepts the
  `USABLE_FOR_CALLS` set — a connection with a stored credential in any
  of those states may still be called; the call itself decides whether
  the provider accepts it. `NOT_CONFIGURED` and `DISABLED` fail fast.
- **Approvals:** `IntegrationService.assertApprovalBinding` blocks
  executing an approved write against `BLOCKS_APPROVAL_EXECUTION`
  states (missing/expired/disabled credentials, revoked permission).
  `ERROR` is deliberately not in the set — a past provider error does
  not by itself prove the credential is bad, and execution re-checks
  liveness at call time. `JiraService.execute` additionally requires
  `CONNECTED`.
- **Chat:** only `CONNECTED` connections are listed as chat providers.
  A 401/403 during a send marks the connection (above) and the error
  event carries the `RECONNECT` action.

## Session-expiry intelligence (scenario C)

When a session or credential expires mid-flight, the platform pauses
the dependent work instead of failing it:

1. **Pause.** `SchedulerEngine.execute()` detects a credential failure
   (`SPLUNK_AUTH` → `CREDENTIALS_EXPIRED`, `SPLUNK_PERMISSION` →
   `ACCESS_REVOKED`, or a 401/expired/reconnect message from any other
   provider inside the report run). The run finishes as
   `WAITING_FOR_LOGIN` — never `DEAD` — with no retry budget burned,
   and the owner is notified once (same dedupe key as before:
   `schedule-credential|<scheduleId>`). A deadline expiry is still
   `DEAD`: running out of time is not a credential problem.
2. **Re-authenticate.** The owner reconnects legitimately — a fresh
   token in Connection Studio, an interactive browser sign-in, an OAuth
   re-consent. Nothing in the platform re-authenticates on the owner's
   behalf, and no credential is ever extracted from a browser profile
   into a Java HTTP client unless that integration mechanism is
   authorized.
3. **Resume.** `POST /api/sessions/waiting/{runId}/resume` (or
   `POST /api/sessions/waiting/resume-all`) re-queues the paused run.
   `SessionManager` revalidates first: the run must still be
   `WAITING_FOR_LOGIN`, its schedule must be `ACTIVE` and owned by the
   caller. A run on a paused schedule stays waiting — resume the
   schedule first. `GET /api/sessions/waiting` lists the caller's
   paused runs.
4. **Revalidate at execution.** Resume never executes anything. When
   the scheduler picks the re-queued run up,
   `SchedulerEngine.execute()` revalidates owner + connection state
   (via `ReportService.run`, which re-probes the Splunk connection
   before collecting stats). A run resumed against a still-broken
   connection pauses again instead of running against dead credentials
   or duplicating an external action.

`WAITING_FOR_LOGIN` is the first §47 human state to exist in the
codebase. The rest of the vocabulary (`WAITING_FOR_APPROVAL`,
`WAITING_FOR_USER_ACTION`, `WAITING_FOR_NETWORK`, `PAUSED`) arrives
with the workflow/human-assisted work in Phase 2/8 — `SessionManager`
is the seam they plug into. Human-assisted work is never classified as
a failure: a paused run is not a failed run, and it does not consume
the schedule's retry budget.

`schedule_runs.status` is a free `VARCHAR(32)` with no CHECK
constraint, so `WAITING_FOR_LOGIN` needs no migration. Paused runs are
not claimable (`claimable()` only selects `QUEUED`/`LEASED`), deleting
a schedule cancels its waiting runs, and a waiting run can be cancelled
directly (`POST /api/schedules/runs/{runId}/cancel`).

## Connection Health improvements (Phase 1)

- **Splunk probe (D9).** `ConnectionService.verify()` now probes
  `GET /services/server/info` for Splunk connections (via the existing
  `SplunkService.detectVersion`, the same call report runs already
  make) and records the version as the identity (`Splunk 9.2.1`) plus
  the resolved `apiVersion`. A Splunk configuration that cannot answer
  the probe is `SESSION_EXPIRED` (401) or `ERROR`, never a green
  `CONNECTED` badge. Health treats Splunk as testable.
- **Outlook health indicator.** `GET /api/connections/health` carries
  an `outlook` block: `{configured, detail}` from
  `OutlookGraphMailService.configured()` (client id + secret + refresh
  token present). An unconfigured Graph is reported explicitly — the
  PIN-reset path used to dead-end silently with no signal anywhere.
- **Devin version (D12).** The adapter implements the Devin **v1** API
  (`/v1/sessions`); the docs documented v3. Decision recorded in
  `docs/adr/ADR-02-devin-api-version.md`: the platform pins v1
  (adapter + template + docs aligned), and a v3 migration is a
  follow-up gated on a live Devin v3 account.
- **Confluence OAuth `/wiki` live check (D15).** The 3LO route
  (`/ex/confluence/{cloudId}/wiki/rest/api/...`) is pinned by a
  WireMock fixture test (`ConfluenceWikiRouteTest`, plus the security
  branch's `OAuthVerifyTest.oauthConfluenceVerifyUsesWikiRoute`) so a
  regression cannot silently move it. Live-tenant confirmation is
  still outstanding — the first live OAuth Confluence call should
  confirm the segment. There is no Confluence-only site picker: the
  OAuth callback stores the account's accessible-resources sites as
  `jiraSites`, and Confluence reuses that list
  (`GET /api/confluence/{id}/sites`,
  `POST /api/confluence/{id}/site`) — Jira and Confluence share one
  Atlassian account and one site list, so a second fetch would
  duplicate the callback's work. The dependency is documented in
  `ConfluenceService`.

## Browser sessions

Browser-managed sessions stay under browser control: dedicated browser
contexts, one profile per owner + connection
(`./data/browser-profiles/{ownerId}/{connectionId}`, `rwx------` on
POSIX), storage state encrypted into the vault, explicit disconnect
deletes the profile + vault session + cancels studio sessions. Session
expiry in a browser profile surfaces the same way as any other expiry:
the next call fails with 401, the connection is marked
`SESSION_EXPIRED`, and dependent scheduled work pauses for
re-authentication (scenario C). The platform never copies
authentication from unrelated browser profiles, never shares employee
sessions, and never extracts passwords or MFA codes.

## What is not here yet

- No scheduled/periodic re-test: Health is only as fresh as the last
  manual test, and there is no history/trend beyond the last-tested
  values.
- No `WAITING_FOR_NETWORK` / resume-after-VPN handling for scheduled
  runs (Phase 2, durable execution).
- The `DEGRADED` / `SCHEMA_CHANGED` states are written by no
  production path yet — drift sets connector health, not connection
  state (Phase 1 drift work defines the `schemaHash` source of truth).
- The remaining §47 states and the approval-queue page land with the
  workflow/human-assisted work (Phase 2/8).
- Live verification is still outstanding for: Confluence OAuth
  (`/wiki` against a real tenant), the Splunk probe against a real
  Splunk tenant, and a real end-to-end scenario-C run (expire a
  credential, watch the run pause, reconnect, resume).
