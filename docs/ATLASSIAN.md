# Atlassian + GitHub connections

Design and plan for the Jira, Confluence, and GitHub provider integrations
in this branch (`feat/atlassian-connections`, base `main @ c17a4f44ca95`).
Jira behavior is unchanged — no edits to `JiraService`.

## Providers and auth modes

| Provider | Auth modes | How it authenticates | Where the credential lives |
|---|---|---|---|
| Jira Cloud | Email + API token (`JIRA_TOKEN`); OAuth 2.0 3LO (`OAUTH`) | Token: Basic `email:token` via `IntegrationService.auth()` (`JIRA_TOKEN` case). OAuth: `Authorization: Bearer <access token>` via `AUTHORIZATION` runtime against `api.atlassian.com` | Vault scoped secret `credential` (token) / `refresh_token` (OAuth) |
| Jira Data Center | PAT (`JIRA_TOKEN`, `jiraDeployment=data-center`) | Same Basic path, `/rest/api/2` | Vault scoped secret |
| Confluence Cloud | Email + API token (`JIRA_TOKEN`); OAuth 2.0 3LO (`OAUTH`) | **Same Atlassian API token as Jira** — one token works for both Jira and Confluence Cloud on the same site. Token: Basic `email:token` against `{site}/rest/api/...`. OAuth: Bearer against `api.atlassian.com/ex/confluence/{cloudId}/wiki/rest/api/...` | Vault scoped secret (same token as the Jira connection) |
| GitHub | Classic PAT (`BEARER`) | `Authorization: Bearer <pat>` via `IntegrationService.auth()` (`BEARER` case) | Vault scoped secret `credential` |

Token paths route through the connection's stored `baseUrl`
(`ApprovedHosts.join` = base + relative path, host must not change).
OAuth paths override the base to `https://api.atlassian.com` and refresh
via `TokenRefresher.ensureFresh` (single-flight, rotating refresh tokens).

## How search routes

- **Jira:** `POST /rest/api/3/search/jql` with `{jql, maxResults: 25}`
  (Cloud; the legacy `/search` endpoint is removed from Jira Cloud).
  Data Center: `POST /rest/api/2/search` with `startAt`. Endpoints:
  `GET /api/jira/{connectionId}/search?jql=...`,
  `GET /api/jira/{connectionId}/issue/{key}`.
- **Confluence:** `GET /rest/api/content/search?cql=<CQL>&limit=25`,
  `GET /rest/api/content/{id}?expand=body.view,version`,
  `GET /rest/api/space?limit=25`. Endpoints:
  `GET /api/confluence/{connectionId}/search?q=...` (plain text, wrapped
  as `text ~ "q"`) or `?cql=...` (raw CQL wins when both are given),
  `GET /api/confluence/{connectionId}/content/{id}`,
  `GET /api/confluence/{connectionId}/spaces`.
- **Unified:** `POST /api/atlassian/search`
  `{jiraConnectionId?, confluenceConnectionId?, query}`. The one `query`
  string is used as JQL for Jira and as CQL for Confluence. Plain text is
  wrapped as `text ~ "query"` for both; text already containing `~` or
  `=` passes through unchanged as raw JQL/CQL. Response is per-provider
  sections, each with its own `results`, `total`, and `error`:
  `{query, jira?: {connectionId, results, total, error},
  confluence?: {connectionId, results, total, error}}`.
  One provider failing never fails the whole search — its section carries
  the error and the other provider's results are still returned. Either
  connection id may be omitted; at least one is required. The unified
  search lives in its own `AtlassianSearchController` (not inside
  `ConfluenceController`) because it owns no provider of its own — it
  composes Jira + Confluence — and that keeps each provider controller
  one-provider, one-surface.

## GitHub classic PATs — verified end to end (code-traced, not live-run)

The user has GitHub Personal Access Tokens, **classic** kind. Classic PATs
authenticate with `Authorization: Bearer <token>` (GitHub also accepts
`token <token>`) and work for `GET /user`, contents reads, and the Git
Data API. Every step below was traced in code on `main @ c17a4f44ca95`.

### The path, step by step — what works

1. **Connect form** — `frontend/src/PersonalConnections.tsx:72-76` posts
   `{provider, name, baseUrl, authType, jiraEmail, credential}` to
   `POST /connections`. The credential is stored in the vault as a scoped
   secret (`ConnectionService.connect`, `vault.putScoped(ownerId,
   connectionId, "credential", ...)`, `secretRef = "scoped:credential"`).
2. **Verify** — `ConnectionService.verify()` github branch calls
   `GET /user` via `integrations.call(runtime, ...)` where `runtime` is
   `runtimeConfig(connection)`. `IntegrationService.auth()` `BEARER` case
   sets `Authorization: Bearer <pat>` from the vault scoped credential.
   `GET /user` needs **no scope** on a classic PAT.
3. **Prove it works (test, not just reading):**
   `src/test/java/com/apiintel/PersonalConnectionsTest.java` connects a
   GitHub `BEARER` connection against a WireMock server stubbing
   `GET /user` → `{"login": "alice-gh"}` and asserts state `CONNECTED`,
   `verifiedIdentity = "alice-gh"`, and that the token is stored only as
   a scoped secret. So the `BEARER` + `GET /user` verify path is
   fixture-verified working.
4. **Contents / PR browsing** — `frontend/src/pages.tsx` (`GitHubPage`,
   ~lines 1539-1568) posts to `/integrations/{id}/read` with relative
   paths `/repos/{repo}/contents/{path}`,
   `/repos/{repo}/pulls?state=open`, `/repos/{repo}/git/ref/heads/main`.
   `IntegrationController.read` → `service.call(service.config(id),
   "GET", path)` → `checkedTarget` → `ApprovedHosts.join`, i.e. stored
   `baseUrl` + path, with the same `BEARER` auth. `pages.tsx` itself is
   **not broken** — it passes correct relative paths; nothing in it needs
   fixing. The write-side propose buttons (`PUT /repos/.../contents/...`,
   `POST /repos/.../git/refs`, `POST /repos/.../pulls`) go through the
   same stored base URL via the generic approvals path.
5. **PR execution** — `GithubService.execute` replays the Git Data API
   sequence (`GET /repos/{repo}/git/ref/heads/{base}` →
   `POST /repos/{repo}/git/blobs` → `POST /repos/{repo}/git/trees` →
   `POST /repos/{repo}/git/commits` → `POST /repos/{repo}/git/refs` →
   `POST /repos/{repo}/pulls`) on `runtimeConfig(connection)`, again with
   `BEARER` auth. All of these go to the stored `baseUrl` + path.

### The confirmed failure: three duplicate ERROR rows (screenshot 2026-12-01 20:57 CST)

The screenshot shows three duplicate `Github · github · github.com`
rows, all `ERROR`, with the connect form showing Base URL
`https://github.com` and Auth `API_KEY`. Two independent defects in those
stored rows, both confirmed in code:

**Defect 1 — wrong host (the mechanism behind the ERROR state).**
`ApprovedHosts.join` (`ApprovedHosts.java:67-88`) is plain string
concatenation: `URI.create(base.replaceAll("/$", "") + path)`. With the
stored `baseUrl = https://github.com`, verify's `GET /user` becomes
`https://github.com/user` — the GitHub *website*, not the API. The
WebClient is built with `followRedirect(false)`, and `call()` treats any
3xx as an error (`onStatus(HttpStatusCode::is3xxRedirection,
ClientResponse::createException)`), throwing
`Provider returned HTTP 302. use the final API URL and verify the
credential`. `verify()` only maps a failure to `RECONNECT_REQUIRED`
when the message contains `401`, `expired`, or `reconnect`
(case-insensitive); a 302 message contains none of those, so the row
lands in `ERROR` — exactly what the screenshot shows, with no 401
anywhere. The same wrong host breaks everything else GitHub too, since
every call is stored-base + path: contents browsing would request
`https://github.com/repos/.../contents/...`, PR reads
`https://github.com/repos/.../pulls`, and the `GithubService` Git Data
API sequence likewise. Fix: reconnect with base URL
`https://api.github.com`. (Runtime healing of already-stored
`github.com` rows on next verify/reconnect is worker 1's
`ConnectionService` change, not this branch's files.)

**Defect 2 — wrong auth header (would surface next, once the host is fixed).**
`IntegrationService.auth()` `API_KEY` case sets the PAT as an `X-API-Key`
header (header name from the record, default `X-API-Key`) and **never**
sets an `Authorization` header. GitHub does not accept `X-API-Key` — a
classic PAT must arrive as `Authorization: Bearer <pat>`. With the host
fixed but `API_KEY` kept, the call would reach `api.github.com` and come
back 401 → `RECONNECT_REQUIRED`, not `ERROR`. Fix: auth type `BEARER`.

**The bad defaults did NOT come from the seed.** The seeded GitHub
definition in `DemoData.java` is already correct — `baseUrl
https://api.github.com`, `authType BEARER` — and a repo-wide search for
`github.com` + `API_KEY` finds only that seed and `docs/INTEGRATIONS.md`
(which also correctly says `api.github.com` + Bearer). No code path in
the repo seeds `github.com` / `API_KEY`. The three rows were created
through the connect form with those values typed/selected manually
(`PersonalConnections.tsx` posts `baseUrl` and `authType` exactly as
entered; its defaults are an empty base URL and `BEARER`). So no
definition fix was needed for GitHub, and none was made. The duplicates
themselves are stale-row cleanup (another worker's dedupe work), not a
code bug — nothing in `connect()` dedupes by provider.

### Classic PAT scopes required (mapped to the calls the code actually makes)

| Call the code makes | Scope needed on a classic PAT |
|---|---|
| `GET /user` (verify) | none |
| `GET /repos/{repo}/contents/{path}` (browse) | `repo` (private repos) — public repos need no scope, but `repo` is the safe default |
| `GET /repos/{repo}/pulls`, `GET /repos/{repo}/git/ref/heads/{base}` (read) | `repo` (private repos) |
| Git Data API writes: `POST .../git/blobs`, `.../git/trees`, `.../git/commits`, `.../git/refs`, and `POST .../pulls` (PR execution) | `repo` |
| `PUT /repos/{repo}/contents/{path}` (proposed commit from the GitHub page) | `repo` |
| Profile email (`read:user`) | only if profile email is ever read — no call in this codebase reads it today; `read:user` is **not** required for anything built here |

Summary for the user: a classic PAT with the **`repo`** scope covers
everything this codebase does; `GET /user` verify works with no scope at
all. Fine-grained PATs would instead need Contents read/write + Pull
requests read/write + Metadata read on the target repositories.

## Audit hooks

`AuditService` (`com.apiintel.audit.AuditService`,
`recordSearch(String actor, String provider, String connectionId,
String query, int resultCount, String outcome, String reason)`) is
injected as a **required** constructor arg in `ConfluenceService` and
`AtlassianSearchController` (the class itself is built by another worker
in this branch with exactly this signature). Outcome is `SUCCESS` or
`FAILURE`; tokens are never logged. Call sites:

- `ConfluenceService.search` — every search, success and failure.
- `AtlassianSearchController` — once per provider queried: Jira is
  audited here (JiraService has no audit hook of its own and is
  untouched); Confluence is audited inside `ConfluenceService.search`,
  so the unified controller deliberately does **not** re-audit it —
  exactly one audit record per provider per unified search.
- GitHub browse/read calls go through the generic `IntegrationService.call`,
  which already writes `store.audit(actor, "integration:GET", id)` — no
  extra hook was added for them.

## What is built in this branch vs roadmap

Built (this worker's files):

- `ConfluenceService` — token + OAuth 3LO read paths, `search` (CQL),
  `getContent`, `listSpaces`, audit on search.
- `ConfluenceController` — `GET /api/confluence/{id}/search|content/{id}|spaces`.
- `AtlassianSearchController` — `POST /api/atlassian/search` (Jira +
  Confluence, per-provider sections, failure isolation, query mapping).
- `DemoData` — Confluence definition added (`provider confluence`,
  base `https://<site>.atlassian.net` placeholder, `authType JIRA_TOKEN`).
  GitHub definition verified already correct (`https://api.github.com` +
  `BEARER`) — no change.
- `docs/ATLASSIAN.md` (this file).
- Tests: `ConfluenceServiceTest`, `AtlassianSearchTest` (WireMock +
  mocked services; see Verification below).
- Docs: `README.md` + `docs/CONNECTION_STUDIO.md` — "Chromium inside a
  company network" rewritten per the 2026-12-01 decision (installed
  Chrome is the primary path; confirmed `SELF_SIGNED_CERT_IN_CHAIN`
  diagnosis on record; corporate-CA download fix secondary only).

Roadmap (not built):

- **Confluence OAuth 3LO live verification** — the 3LO route
  (`/ex/confluence/{cloudId}/wiki/rest/api/...`, note the `/wiki`
  segment) is implemented from Atlassian's documented route but has not
  been exercised against a live tenant here. First live OAuth Confluence
  call should confirm it. A Confluence OAuth connection also needs a
  `cloudId` already on the record (today from the Jira site picker);
  there is no Confluence-only site picker yet.
- **Confluence writes via approvals** — no propose/execute path yet;
  when added it follows `JiraService.proposeIssue` + a
  `PersonalConnectionExecutor` implementation.
- **Jira/Confluence cross-linking** — e.g. attaching Confluence pages to
  Jira issues and vice versa in search results.
- **Confluence Data Center / Server** — different REST shape, out of scope.

## Changes needed in files this worker does not own (reported, not made)

1. **`ConnectionService.PROVIDERS`** (worker 1) must gain `"confluence"`,
   and `verify()` must gain a `confluence` case calling
   `GET /rest/api/user/current`. Until then, `connect()` rejects a
   Confluence provider as "Unsupported provider" and verify has no
   Confluence branch.
2. **`IntegrationService.save()` JIRA_TOKEN gate**
   (`IntegrationService.java`, in `save()`: `type.equals("JIRA_TOKEN") &&
   (!c.path("provider").asText().equals("jira") ||
   c.path("jiraEmail").asText().isBlank())` → throws "Enter the Atlassian
   account email for a Jira Cloud API token"). A Confluence definition
   saved through the admin API with `JIRA_TOKEN` would be rejected
   because the check only allows provider `jira`. It must allow
   `confluence` too. Note: `connect()` (personal connections) and
   `DemoData` seed via `store.save` directly, so neither is blocked by
   this gate — it only bites the admin definition-save path. The runtime
   `auth()` `JIRA_TOKEN` case itself is provider-agnostic (Basic
   `jiraEmail:token`) and works for Confluence unchanged.
3. **`PersonalConnections.tsx` provider list** (connections frontend,
   another worker) — `const providers = ["jira", "github",
   "github-copilot", "copilot", "devin", "stylus", "custom"]` has no
   `"confluence"`, so the form cannot create a Confluence connection
   until it is added. The form already posts `jiraEmail` and sets
   `jiraDeployment: "cloud"` for `JIRA_TOKEN`, which is exactly what a
   Confluence connection needs — no other form change is required.
4. **Stale duplicate connections** (dedupe/cleanup, another worker) —
   the three duplicate GitHub ERROR rows (and the three duplicate Jira
   rows) need deleting; nothing in `connect()` dedupes by provider.

## Verification (honest)

- **Re-verified against `main @ c17a4f44ca95`** by reading the files:
  `JiraService` (pattern), `ConnectionService` (`connect`/`verify`/
  `runtimeConfig`/`getOwned`), `IntegrationService` (`auth` switch,
  `call` 3xx handling, `save` JIRA_TOKEN gate), `ApprovedHosts.join`,
  `IntegrationController` (`/read`, `/jira/search`), `GithubService`
  (Git Data API sequence), `PersonalConnections.tsx` (form posts),
  `pages.tsx` (`GitHubPage` browse/propose calls),
  `PersonalConnectionsTest` (WireMock GitHub `BEARER` + `GET /user`
  fixture), `TokenRefresher.ensureFresh`, `DemoData` (seed values),
  `BrowserLaunchSettings` + `application.yml` (browser env vars),
  `docs/CONNECTION_STUDIO.md` + `README.md` (Chromium section).
- **New tests written** (`ConfluenceServiceTest` with WireMock stubs for
  the token path, `AtlassianSearchTest` for the query mapping and
  failure isolation) — **not run**: no Java/Maven in this environment
  (`java: command not found`, `mvn: command not found`). `mvn verify`
  must run before merging; the tests also depend on the other worker's
  `AuditService` class existing with the exact spec signature above,
  and `ConfluenceServiceTest` seeds its connection record directly via
  `store.save` (not `connect()`) so it does not depend on worker 1's
  `PROVIDERS` change.
- **Not live-verified**: no real Atlassian tenant, no real GitHub PAT,
  and no live Confluence Cloud call was made from here. The Confluence
  REST paths (`/rest/api/content/search?cql=`, `/rest/api/content/{id}`,
  `/rest/api/space`, `/rest/api/user/current`) are Atlassian's documented
  Cloud paths; the OAuth `/wiki` segment and the `github.com/user` →
  302-to-login step are the two items that most need a live check.
