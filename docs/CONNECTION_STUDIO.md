# Connection Studio and unified AI chat

One workspace for connecting your own apps (Jira, GitHub, Microsoft 365 Copilot, GitHub Models, Devin, Stylus, custom web apps) and chatting with them in a single owner-scoped conversation UI. Open **Connection Studio** from the left navigation to add or pair apps, then use **AI Tools → Chat** to talk to any validated provider.

## Why a separate Chromium window

Providers block framing — `X-Frame-Options` and CSP `frame-ancestors` — and browsers isolate cross-origin sessions, so the provider page cannot be embedded in this app. Instead, the local Spring Boot process launches a **controlled headed Chromium window via Playwright** using a persistent per-user, per-connection profile under `data\browser-profiles\{ownerId}\{connectionId}`. Connection Studio shows the session's live status over SSE (`/api/studio/sessions/{id}/events` plus `/api/studio/timeline`). When you confirm sign-in, the browser's storage state is encrypted into the vault. Normal chat traffic afterwards uses **direct HTTP replay** — the browser-backed adapter is used only when validation detects signed or device-bound requests that plain HTTP cannot reproduce.

## Connect Jira

### Running inside a company network

**Recommended: skip the Playwright Chromium download entirely and use the Chrome already installed on the machine.** Set `BROWSER_EXECUTABLE_PATH` to the full path of the installed `chrome.exe` — on Windows usually `C:\Program Files\Google\Chrome\Application\chrome.exe` (older 32-bit installs: `C:\Program Files (x86)\Google\Chrome\Application\chrome.exe`; per-user installs: `%LOCALAPPDATA%\Google\Chrome\Application\chrome.exe`) — or set `BROWSER_CHANNEL=chrome`. If Chrome lives elsewhere, find the exact path at `chrome://version` (**Executable Path**), from the Chrome shortcut's **Properties → Target**, or with `where chrome`. With either setting the platform launches the installed Chrome directly and **never attempts the Playwright Chromium download**.

**Confirmed failure this replaces (2026-12-01, Windows, Playwright for Java):** Playwright tried to download Chromium 131.0.6778.33 (playwright build v1148, `chromium-win64.zip`) and failed on **every** mirror (`playwright.azureedge.net`, `playwright-akamai.azureedge.net`, `playwright-verizon.azureedge.net`) with `Error: self-signed certificate in certificate chain`, code `SELF_SIGNED_CERT_IN_CHAIN`, at `TLSSocket.onConnectSecure` — ending in `Failed to install browsers / Download failure, code=1`. Cause: the company network does TLS interception — its proxy re-signs TLS with a corporate CA that Node.js does not trust. This is a download problem, not a sandbox, headless, or display problem.

**Secondary alternative — fix the download itself (only if installed Chrome is not an option):** trust the corporate CA by pointing `NODE_EXTRA_CA_CERTS` at the company's root CA `.pem` file, set `HTTPS_PROXY` / `HTTP_PROXY` (and `NO_PROXY` for internal hosts) in the terminal, then re-run the Playwright install; or point at a shared browser cache with `PLAYWRIGHT_BROWSERS_PATH` (default cache: `~/.cache/ms-playwright`). Never disable TLS verification to work around this.

Other company-network issues, in order:

1. If there is no display for the headed sign-in window, run where a desktop exists, or force headless with `BROWSER_HEADLESS=true` (interactive sign-in then has no visible window).
2. On Linux, install the OS libraries with `npx playwright install --with-deps chromium`.
3. If the sandbox is blocked, add `--no-sandbox` with `BROWSER_ARGS=--no-sandbox` — only when policy blocks the sandbox.

These are `platform.browser.*` settings (`executable-path`, `channel`, `args`, `headless` in `application.yml`). When a launch fails, the session error names the likely cause and the setting to change.

- **Jira Cloud — OAuth 2.0 (3LO):** register an OAuth app at https://developer.atlassian.com/console/myapps with callback `http://localhost:8080/api/oauth/callback` and scopes `read:jira-work write:jira-work read:jira-user` plus `offline_access`. Then **Connection Studio → Add app → Jira Cloud → OAuth 2.0 (3LO)**, enter the client id/secret, **Connect**, sign in, and select a Jira site. API traffic routes through `api.atlassian.com/ex/jira/{cloudId}/rest/api/3`.
- **Jira Cloud — email + API token:** create a token at https://id.atlassian.com/manage-profile/security/api-tokens and use the **email + API token** method; requests go to `{site}/rest/api/3`.
- **Jira Data Center:** choose **Jira Data Center** with a PAT; requests go to `{site}/rest/api/2`.

Issue create/update are proposed into the Approval queue bound to the connection and its revision, then approved and executed once — same as other writes.

## Pair an AI application

**Connection Studio → Add app → URL → Open browser.** Sign in (MFA included) in the separate Chromium window → **I've signed in** → enter a demo prompt → **Start recording** → send that prompt in the provider page → **Stop recording** → **Infer connector** → review the inferred request template, pointers, format and replay mode → **Validate & activate**. The provider then appears in **AI Tools → Chat** with a `browserBacked` capability flag when required.

CLI equivalent — drives the same studio recorder path:

```powershell
mvn -q exec:java "-Dexec.mainClass=com.apiintel.integrations.DiscoveryCommand" "-Dexec.args=https://host --interactive --user alice --connection <id>"
```

## Capture sanitization (no secrets in SQLite, the UI, or logs)

Recordings never persist a live secret. One shared sanitizer
(`com.apiintel.security.CaptureSanitizer`, rules reused from `HarImport`)
runs on every capture path — the studio browser, headless discovery, HAR
import, and inference — so a secret cannot leak through one path while
another path scrubs it. See `docs/NETWORK_INTELLIGENCE.md` for the full
contract; the short version:

- **At capture time** the raw request body and cookie header are
  encrypted into the vault (`capture-body-<uuid>` /
  `capture-cookie-<uuid>`, owner- + connection-scoped). The
  `discovery-sessions` row keeps only the vault reference plus a
  scrubbed preview. `sensitiveBody` and `cookieHeader` are never stored.
  The vaulted body is the faithful original, so replay keeps working.
- **Headers:** `Authorization`, `Cookie`, `Set-Cookie`, API-key/token
  headers and `sec-*`/`proxy-*` are dropped. CSRF header *names* are
  kept (inference needs them to detect browser-backed replay); only
  their values are replaced with `REDACTED`.
- **URLs, bodies, previews:** query strings carrying tokens are
  redacted (`access_token=REDACTED`); JSON and form-encoded bodies lose
  secret-named fields and secret-looking values; response previews are
  scrubbed the same way. HAR import reports the extra removals under
  `removed.queryParams` and `removed.responseFields`.
- **Inferred templates** are scrubbed before they are stored or
  returned, and `validate()` rejects any config that still contains
  credential material **before** saving anything — previously the only
  guard ran after save and only matched exact credential field names.
  Credentials belong in the connection credential / vault session, not
  the template. What was removed is listed under
  `sanitized.removedFields` in the inference result so the review step
  shows it.
- **Reads** (`getSaved`, `listSaved`, studio session reads) return
  redacted views; `getSaved` additionally heals pre-fix rows on read by
  moving any surviving `sensitiveBody`/`cookieHeader` into the vault.
  The standalone `DiscoveryCommand` CLI prints sanitized captures only.
- **Known limit:** query-token authentication is not replayed — the
  token is scrubbed from the stored URL and replay re-derives auth from
  the vault credential/session.

## Capability matrix

| Provider | Connection method | Chat / task operations | Session persistence | Refresh | External prerequisite |
|---|---|---|---|---|---|
| Microsoft 365 Copilot | Entra ID OAuth (auth code + PKCE, delegated) → Graph beta `/copilot/conversations` ; or browser pairing | Multi-turn chat, SSE streaming (`chatOverStream`) | Refresh token in vault; conversation id per chat | OAuth refresh, single-flight; else Reconnect | M365 Copilot add-on license; Entra app registration with delegated Sites.Read.All, Mail.Read, People.Read.All, OnlineMeetingTranscript.Read.All, Chat.Read, ChannelMessage.Read.All, ExternalItem.Read.All (admin consent typically); work/school accounts only; beta API |
| GitHub Copilot | GitHub Models API (`models.github.ai/inference/chat/completions`) with PAT | Chat completions, SSE streaming, multi-turn | PAT in vault | None (re-enter PAT) | Fine-grained PAT needs `models:read`; free tier rate-limited, paid usage opt-in. A Copilot subscription itself has no public chat API |
| Devin | Devin API v1 (`api.devin.ai/v1/sessions`) with personal/service API key | Task mode: session create, follow-up messages, polled status/progress, session link | Session id per conversation | None (re-enter key) | Devin plan with API access; usage consumes ACUs billed to the org |
| Stylus / company AI gateways | Configured endpoint (JSON template, JSON/SSE mapping, multipart) or browser pairing | Chat; streaming when SSE | Credential or encrypted browser session | OAuth client refresh or one session refresh; else Reconnect | Endpoint host approval (auto on save); company auth method |
| Custom web apps (paired) | Connection Studio recording → inferred connector | Chat via HTTP replay; browser-backed adapter when required; multi-step adapter | Encrypted storage state + profile | One coordinated refresh; MFA/CAPTCHA → User action required | User must be able to sign in interactively; site terms permitting automation |
| Jira Cloud | OAuth 2.0 (3LO) or email + API token | JQL search (`/rest/api/3/search/jql`), issue details, context attach, approved create/update | Rotating refresh token in vault | Single-flight refresh, persist rotated token | Atlassian developer console OAuth app (for 3LO) |
| Jira Data Center | PAT / existing auth | Search (`/rest/api/2/search`), issue, approved writes | Credential in vault | n/a | Network reachability, host approval |
| GitHub | PAT | Repo browsing, file context, approved writes | PAT in vault | n/a | PAT scopes for target repos |

## Connection health dashboard

**Connection Health** in the left navigation shows every connection's live status in one place instead of hunting red ERROR badges across pages: `GET /api/connections/health` returns summary counts (healthy / needs attention / error / never tested / not testable / disabled) plus one card per connection with its detailed §14 state, last-tested time, last error in plain words, and a suggested next step (for example, an expired Jira token points at a fresh API token; a 403 points at the account lacking access). Test and Reconnect on each card reuse the same endpoints as Connection Studio.

Health is derived from the stored verify results (`lastTestedAt`, `lastTestedStatus`, `lastError`), so the dashboard never tests anything itself and never sees a credential. Providers whose verify performs no live provider call (AI providers with neither chat enabled nor a request method configured) are reported as "not testable" rather than "healthy". Splunk is no longer in that group: verify probes `GET /services/server/info` and records the Splunk version as the identity, so a Splunk connection that answers the probe is testable and healthy, and one that 401s is `SESSION_EXPIRED`.

Connections carry one of the fifteen §14 states (`ConnectionState`): `NOT_CONFIGURED`, `CONFIGURING`, `AUTHENTICATION_REQUIRED`, `CONNECTING`, `CONNECTED`, `DEGRADED`, `SESSION_EXPIRED`, `NETWORK_UNAVAILABLE`, `PERMISSION_DENIED`, `RATE_LIMITED`, `SCHEMA_CHANGED`, `RECORDING_REQUIRED`, `USER_ACTION_REQUIRED`, `DISABLED`, `ERROR`. Only an unclassified provider failure renders as `error`; every named, human-fixable condition renders as `needs attention`, and an explicitly disconnected connection renders as `disabled`. Rows written before the §14 states (`NOT_CONNECTED`, `RECONNECT_REQUIRED`) are mapped forward on read, so history never renders as unknown. See `docs/SESSION_MANAGEMENT.md` for the full state table and the failure classifier.

The health response also carries an `outlook` block — `{configured, detail}` from `OutlookGraphMailService.configured()` — so an unconfigured Outlook Graph (missing `OUTLOOK_CLIENT_ID` / `OUTLOOK_CLIENT_SECRET` / `OUTLOOK_REFRESH_TOKEN`) is visible on the dashboard instead of failing password-reset and Graph mail silently.

When a scheduled run's credentials expire, the run pauses as `WAITING_FOR_LOGIN` instead of going `DEAD` (scenario C). Paused runs are listed at `GET /api/sessions/waiting` and resumed after reconnecting with `POST /api/sessions/waiting/{runId}/resume` — see `docs/SESSION_MANAGEMENT.md`.

## Verification status

Fixture-verified by automated tests:

- `UnifiedJourneyE2ETest` — file-backed SQLite, real Flyway, two-context restart, full journey (provisioning, pairing via fake browser launcher, chat SSE, replay, ownership isolation, secret redaction).
- `UnifiedChatStudioTest` — adapters, approvals, OAuth refresh, replay, ownership.
- `CaptureSanitizerTest` / `HarImportTest` / `CaptureRedactionTest` — capture sanitization: shared sanitizer rules, HAR query/form/preview scrubbing, and service-level proof that a capture carrying an Authorization header, a session cookie and a password field leaves no secret value in any stored row while the originals stay recoverable from the vault under their references; `validate()` rejects a secret template before saving.
- `MigrationV4Test` — V1–V3 data survives the V4 migration on file-backed SQLite.
- Vitest — 68 frontend tests (SSE parser, chat streaming/stop, transfer modal, provider chips, studio tabs/timeline, Jira picker paging).
- Playwright e2e — 15 tests against the built JAR.

Not live-verified against real providers in this change: Microsoft Graph Copilot, GitHub Models, Devin API, Atlassian OAuth, Stylus — adapters follow official docs and are tested against local fixtures.
