# Developer Platform

An engineering workspace for API contracts, requests, reusable tests, delivery planning and AI integrations. A Java 17 / Spring Boot 3 monolith serves a React + TypeScript + Tailwind UI from one executable jar. Flyway manages an embedded SQLite database by default.

See the [platform guide](docs/PLATFORM_GUIDE.md) for the feature map, step-by-step provider setup, and GitHub branch selection, Postman exports, and Mermaid diagrams.

## Run locally as one Spring Boot application

The production build runs the backend and React UI together from **one executable Spring Boot JAR**. You do not need a separate frontend server, Node process or external database at runtime.

For the initial build, install **Java 17**, **Maven 3.9+**, **Node 22+**, and npm. Extract the source ZIP and open a terminal inside the `api-intelligence-platform` folder. On Windows, use **PowerShell** (below) or Git Bash.

### Windows PowerShell quick start

Requires **JDK 17** (not JRE 8). Point `JAVA_HOME` at a JDK 17 install before Maven:

```powershell
git clone https://github.com/prasad4444/api-intelligence-platform.git
cd api-intelligence-platform
git checkout main

# Java 17 only — example Temurin path; adjust if yours differs
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-17.0.21.9-hotspot'
$env:Path = "$env:JAVA_HOME\bin;" + $env:Path
java -version   # should report 17.x

# Generate VAULT_KEY once, persist it, and reuse it (do not regenerate on each start)
$bytes = New-Object byte[] 32
[System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
$env:VAULT_KEY = [Convert]::ToBase64String($bytes)
[Environment]::SetEnvironmentVariable('VAULT_KEY', $env:VAULT_KEY, 'User')

$env:ADMIN_PASSWORD = 'choose-a-long-unique-password'
$env:DATABASE_URL = 'jdbc:sqlite:./data/platform.sqlite'   # optional — this is the default; SQLite only
$env:PUBLIC_URL = 'http://localhost:8080'                 # OAuth redirect base for /api/oauth/callback

mvn clean install
java -jar target\api-intelligence-platform-1.0.0-SNAPSHOT.jar
```

Open http://localhost:8080 and sign in as `admin`. Provision individual users under **Admin**, then each person connects their own Jira/GitHub/AI accounts in **Connection Studio**. SQLite persists at `./data/platform.sqlite`. Keep the same `VAULT_KEY` so encrypted credentials remain readable. See [Connection Studio and unified AI chat](docs/CONNECTION_STUDIO.md) and [Personal connections, discovery and replay](docs/PERSONAL_CONNECTIONS.md).

#### Connect Jira

- **Jira Cloud — OAuth 2.0 (3LO):** register an OAuth app at https://developer.atlassian.com/console/myapps with callback `http://localhost:8080/api/oauth/callback` and scopes `read:jira-work write:jira-work read:jira-user` plus `offline_access`. Then in the app: **Connection Studio → Add app → Jira Cloud → OAuth 2.0 (3LO)**, enter the client id/secret, **Connect**, sign in, and pick a Jira site.
- **Jira Cloud — email + API token:** create a token at https://id.atlassian.com/manage-profile/security/api-tokens, then choose **email + API token** as the method.
- **Jira Data Center:** choose **Jira Data Center** and connect with a PAT.

#### Pair an AI application

**Connection Studio → Add app → URL → Open browser.** The provider opens in a separate controlled Chromium window on this machine (providers block embedding). Sign in — including MFA — then **I've signed in** → enter a demo prompt → **Start recording** → send that prompt in the provider page → **Stop recording** → **Infer connector** → review → **Validate & activate**. The connector then appears in **AI Tools → Chat**.

CLI equivalent (same studio recorder path):

```powershell
mvn -q exec:java "-Dexec.mainClass=com.apiintel.integrations.DiscoveryCommand" "-Dexec.args=https://host --interactive --user alice --connection <id>"
```

### Git Bash / macOS / Linux

Generate a vault encryption key **once**:

```bash
openssl rand -base64 32
```

Save that output securely. Paste the same saved key into `VAULT_KEY` below; do not generate a new key on each startup.

```bash
export ADMIN_PASSWORD='choose-a-long-unique-password'
export VAULT_KEY='paste-your-saved-base64-32-byte-key-here'
# Optional separate accounts:
export DEVELOPER_PASSWORD='choose-a-different-password'
export REVIEWER_PASSWORD='choose-another-password'
mvn clean install
java -jar target/api-intelligence-platform-1.0.0-SNAPSHOT.jar
```

Open http://localhost:8080 and sign in as `admin`. Optional accounts are `developer` and `reviewer`. There is no checked-in default password. Keep `VAULT_KEY` stable between restarts so saved credentials remain decryptable. The app binds to localhost by default and seeds a generic Commerce API, team, sprint, stories, collection, diagram and disabled connector catalog.

The admin password is the value you assigned to `ADMIN_PASSWORD`. SQLite creates `data/platform.sqlite` in the working directory of the JAR. Existing SQLite files are upgraded with Flyway forward migrations (`V3__personal_connections.sql`). The application does not migrate existing H2 records into SQLite.

### Chromium inside a company network

Connection Studio and browser discovery need a Chromium binary. **The recommended setup on a company network is to skip the Playwright Chromium download entirely and use the Chrome already installed on the machine.** With either setting below, the platform launches the installed Chrome directly and never attempts the Playwright Chromium download — so the download failure in the next paragraph cannot happen.

**Use installed Chrome (Windows):**

```powershell
# PowerShell, in the terminal that starts the app:
$env:BROWSER_EXECUTABLE_PATH = "C:\Program Files\Google\Chrome\Application\chrome.exe"
# — or, equivalently —
$env:BROWSER_CHANNEL = "chrome"
```

- `BROWSER_EXECUTABLE_PATH` is the full path to the installed `chrome.exe`. Standard 64-bit installs use `C:\Program Files\Google\Chrome\Application\chrome.exe`; older 32-bit installs use `C:\Program Files (x86)\Google\Chrome\Application\chrome.exe`, and per-user installs live under `%LOCALAPPDATA%\Google\Chrome\Application\chrome.exe`.
- If Chrome is installed elsewhere, find the exact path in Chrome itself at `chrome://version` (read the **Executable Path** line), or right-click the Chrome shortcut → **Properties** → **Target**, or run `where chrome` in Command Prompt.
- `BROWSER_CHANNEL=chrome` is the shorter alternative: it tells Playwright to launch the installed Google Chrome by channel name instead of a file path. Use it when the exact path varies between machines.
- These map to `platform.browser.*` settings in `application.yml` (`executable-path`, `channel`); see [Connection Studio](docs/CONNECTION_STUDIO.md#running-inside-a-company-network).

**Confirmed failure this replaces (2026-12-01, Windows, Playwright for Java):** Playwright tried to download Chromium 131.0.6778.33 (playwright build v1148, `chromium-win64.zip`) and failed on **every** mirror (`playwright.azureedge.net`, `playwright-akamai.azureedge.net`, `playwright-verizon.azureedge.net`) with `Error: self-signed certificate in certificate chain`, code `SELF_SIGNED_CERT_IN_CHAIN`, at `TLSSocket.onConnectSecure` — ending in `Failed to install browsers / Download failure, code=1`. Cause: the company network does TLS interception — its proxy re-signs TLS with a corporate CA that Node.js does not trust. This is a download problem, not a sandbox, headless, or display problem.

**Secondary alternative — fix the download itself (only if installed Chrome is not an option):** trust the corporate CA for the download by pointing `NODE_EXTRA_CA_CERTS` at the company's root CA `.pem` file, set `HTTPS_PROXY` / `HTTP_PROXY` (and `NO_PROXY` for internal hosts) in the terminal, then re-run the install (`mvn -q exec:java -Dexec.mainClass=com.microsoft.playwright.CLI -Dexec.args="install chromium"`). If browsers are cached centrally, point Playwright at the shared cache with `PLAYWRIGHT_BROWSERS_PATH`. Never disable TLS verification to work around this.

Other company-network issues, in order:

1. **No display for the headed sign-in window** — Connection Studio opens a visible Chromium window. Run on a machine with a desktop, or force headless with `BROWSER_HEADLESS=true` (interactive sign-in then has no visible window; use headless discovery instead).
2. **Linux: missing OS libraries** — the Java-side install has no `--with-deps` equivalent; install the system libraries with `npx playwright install --with-deps chromium` where Node is available.
3. **Sandbox blocked by policy** — add `--no-sandbox` with `BROWSER_ARGS=--no-sandbox`. Only use this when company policy blocks the sandbox; it weakens Chromium's isolation.

These map to `platform.browser.*` settings in `application.yml` (`executable-path`, `channel`, `args`, `headless`); see [Connection Studio](docs/CONNECTION_STUDIO.md#running-inside-a-company-network). When a launch fails, the session error names the likely cause and the setting to change.

### Run in IntelliJ IDEA

Open the root `pom.xml` as a Maven project and select JDK 17 or newer. Run
`mvn clean install` first to build the React assets and run the backend tests.
For a source run, create an Application configuration for
`com.apiintel.PlatformApplication` with the project root as its working
directory. Run Maven's `process-resources` goal before launch so IntelliJ has
the built frontend resources. Alternatively, use a JAR Application configuration
pointing to `target/api-intelligence-platform-1.0.0-SNAPSHOT.jar`.

Set `ADMIN_PASSWORD` and your persistent `VAULT_KEY` under **Environment
variables** in the run configuration. To use an organization-approved browser,
set `BROWSER_EXECUTABLE_PATH` to its full executable path or select
`BROWSER_CHANNEL=chrome`, `msedge`, or `chromium`. For a nonstandard Chromium
install, use the executable path. Keep the default headed mode if you need to
sign in through the Connection Studio browser window.

### Start again after building

Only Java is required to run an already-built JAR. Set your password and **the same vault key** in each new terminal, then start the application:

```bash
export ADMIN_PASSWORD='choose-a-long-unique-password'
export VAULT_KEY='paste-the-same-saved-key-here'
java -jar target/api-intelligence-platform-1.0.0-SNAPSHOT.jar
```

Stop it with **Ctrl+C**. Rebuild with `mvn clean verify` after changing source code. Use a consistent working directory to keep using the same `data/` database. Maven and Node/npm are build tools; they do not need to keep running after the JAR starts.

`mvn verify` installs/builds the UI, runs backend tests and enforces **80% backend line coverage**. For frontend tests:

```bash
cd frontend
npm ci
npm test
npx playwright install --with-deps chromium
npm run e2e
```

Browser tests start the packaged jar using an isolated in-memory database. Evidence is written to `frontend/test-results/screenshots` and `frontend/playwright-report`; CI uploads it with coverage reports and the jar.

The separate Vite server is optional and is only for frontend development: run the backend and `cd frontend && npm run dev`. Vite proxies `/api` to the backend. Normal local use requires only the packaged Spring Boot JAR described above.

## Unified contract workflow

One YAML/JSON upload now prepares the API endpoint browser, a linked Request Studio collection, and built-in test cases, suites and a plan. Review actions use saved revisions and role checks. Compare complete files in a colored side-by-side dialog, and rename, duplicate and delete collections, and move folders/requests within a collection. See [Unified workspace workflow](docs/UNIFIED_WORKSPACE.md).

## Request Studio update

The Postman-style workbench now includes request tabs, nested collections, parameter/header tables, auth/body editors, assertions, a collection runner, response inspection, and encrypted variable profiles. Test Library generates linked cases, suites and plans from the selected saved OpenAPI contract, with an optional reviewed AI-gateway flow. See [Request Studio features, configuration and limits](docs/REQUEST_STUDIO.md).

## Workspace

| Module | Available workflows |
| --- | --- |
| Dashboard | Contract, test, execution and integration KPIs; sprint delivery pulse |
| API Workspace | OpenAPI 3 JSON/YAML import, Swagger-style operation explorer, guarded Try it out, lint, full-file comparison, review/approval, collection generation |
| Request Studio | HTTP methods, headers, JSON/XML/text/form bodies, ephemeral auth, environments, nested collections, v2.1 import/export, runner, history, curl snippet |
| Test Library | Generated editable positive/negative/boundary/security drafts based on schema examples and bounded values; manual cases, search, type filter, clone, revisions, restore, selected-case and suite/plan runs, recorded results; JSON/CSV/Excel/Postman/JUnit/Cucumber exports |
| GitHub | PAT via central vault, contents and PR browser; separately approved branch, file commit and PR actions; Jira key links |
| Jira | Live JQL connector, local sprint board, bulk local status updates, validated CSV import/export, local stories from failed executions |
| Team Capacity | Dev/Test and USA/India availability, dates, allocation, leave, holidays, configurable hours/point, commitment matrix, heatmap, CSV and styled XLSX template/import/export |
| Governance | Configurable lint rules, contract scores, actionable findings and persisted score trends |
| Architecture | Live Mermaid preview, API-derived diagrams, saved sources, Mermaid and draw.io import/export with basic flowchart shapes and preserved source |
| AI Copilot | OpenAI-compatible, Azure, Ollama and Anthropic adapters; assistants; explicit rule-based fallback; Friday space listing, SSE chat and approved streaming workflow signals |
 | Dev Utilities | Browser preview, searchable local JSON/YAML/XML formatting, text/JSON diff, Base64, JWT decode, SHA-256, regex, AES-GCM with PBKDF2, Postman and Mermaid generation from GitHub OpenAPI and Spring MVC files, plus timestamp, UUID, cron and HTTP-status utilities |
| Integration Hub | Provider catalog, custom HTTP connectors, encrypted credential rotation, Bearer/Basic/API-key/OAuth2 client-credentials auth, per-connector roles, single-use action approvals |
| Admin | Workspace role matrix, operational settings and audit trail |

Use **Ctrl+K / Cmd+K** to jump between modules. Theme preference persists locally. API/version selection scopes workspace operations and test generation.


## Developer Platform design system

The frontend uses a centralized light/dark design token system, grouped workspace navigation, contextual intelligence panel, command palette, density preferences, lazy-loaded modules and module error boundaries. Design tokens, accessibility expectations, component inventory, page status, verification evidence and remaining limitations are documented in [docs/redesign/DESIGN_SYSTEM.md](docs/redesign/DESIGN_SYSTEM.md) and [docs/redesign/IMPLEMENTATION_REPORT.md](docs/redesign/IMPLEMENTATION_REPORT.md). Before-and-after visual evidence is under `docs/redesign/before` and `docs/redesign/after`.

## Central integrations and credentials

Configure tools under **Integration Hub → Manage connection**. Credentials are encrypted in the vault and referenced by name; the application never offers an endpoint to retrieve their plaintext. For Basic authentication store `username:password`; for Bearer/PAT/API-key authentication store the token itself. Supplying a new credential rotates it.

Private destinations require separate administrator approval or a matching entry in `INTEGRATION_PRIVATE_HOSTS`. Use `INTEGRATION_HOSTS` for optional bootstrap allowlisting. Generic Request Studio calls block private destinations. The Friday daemon continues to use the exact server-configured `FRIDAY_URL`. The server checks DNS answers and the connected peer, refuses redirect following, caps buffered responses at 2 MB and applies timeouts.

For Jira Cloud sites reached through an organization-approved shared IPv4 route (`100.64.0.0/10`), set `JIRA_SHARED_ADDRESS_HOSTS` in the server process environment to the exact site hostname, such as `example.atlassian.net`. Separate multiple exact hostnames with commas. In IntelliJ, open **Run → Edit Configurations**, add the variable under **Environment variables** for the Spring Boot run configuration, and restart the app. Then open **Connection Studio → My Jira**, select **Email + API token**, use the site's HTTPS base URL, and click **Test**. The setting is empty by default and applies only to Jira Cloud API token requests on HTTPS port 443. The server still validates all resolved addresses and the connected peer.


**Writes:** propose the exact method/path/body → inspect it in Approval queue → reviewer approves → authorized operator executes once. A changed connector revision invalidates its earlier approvals. Failure consumes the approval to avoid accidental duplicate writes; inspect provider state before proposing a retry. AI chat requests can incur provider charges and are initiated directly by the user.

See [integration recipes](docs/INTEGRATIONS.md) for GitHub, Devin, Jira, Friday and custom tools.

## Observability and monitoring

Connect **Splunk** under Connection Studio (token, Basic or session auth; Enterprise ≥9.0.1 / Cloud ≥9.0.2208 uses the v2 search endpoints, older uses v1), then use the **Monitoring** workspace to:

- Build comparison **reports** (rolling/calendar windows, DST-aware baselines, lag, half-open windows; missing data is distinct from measured zero), preview resolved windows and metrics, save snapshots, and export CSV/PDF with an optional labeled AI summary.
- Create durable **schedules** (interval/daily/weekly/cron, missed-run policy, retries/backoff/deadline) — in-process, SQLite-leased, dedup-safe across restarts; runs happen only while the app runs.
- Define deduplicated **alert rules** evaluated per snapshot (absolute, rate change, baseline deviation, new error signatures, missing traffic, connector/report failure), backtest against history, and get one notification per episode.
- Configure **notification destinations** (in-app, email, Slack/Teams, webhook) — created disabled; preview → recipient authorization → enable; transactional outbox with retries, backoff and webhook `Idempotency-Key`.
- Run **investigations** that bundle bounded evidence (metrics, windows, redacted events, correlation IDs, related Jira/GitHub items, similar incidents) into AI chat with `[E#]` citations, then draft a **Jira incident** through the same propose → approve → execute reviewed-write pipeline.
- **Knowledge search** covers reports, incidents, investigations and AI chat history, with stale-source flags and owner scoping.

Prerequisites (management port 8089 reachable; Splunk Cloud REST access + IP allowlisting; role must allow search on approved indexes and REST access; token auth requires tokens enabled), notification setup (`SPRING_MAIL_*` env vars, `platform.notify.allowed-email-domains`), retention/cost controls and a fixture-vs-live verification table are in [Observability](docs/OBSERVABILITY.md).

## Security and operations

- Local accounts use BCrypt; workspace RBAC is enforced on the backend. Accounts/passwords are deployment configuration, not a multi-tenant identity directory.
- Session authentication uses HttpOnly/SameSite=Strict cookies and CSRF-protected writes. No credentials are persisted in browser localStorage.
- All connector use is checked against its `allowedRoles`; administrators have an override. Vault and connector changes are admin-only. Reviewers can approve actions.
- Vault values use AES-256-GCM, fresh 96-bit IVs and secret-name authenticated data. The master key is external configuration, never saved in the database.
- H2 console is disabled. API Workspace renders uploaded contracts with the platform's own Swagger-style explorer. The platform's OpenAPI JSON remains available at `/v3/api-docs` after sign-in.
- Database defaults to `./data/platform.sqlite`. Stop the application cleanly before copying the database, and preserve its vault key. Existing H2 installations can explicitly set `DATABASE_URL=jdbc:h2:file:./data/platform;DB_CLOSE_ON_EXIT=FALSE` to reopen their old workspace.
- Admin **Request and integration usage** stores redacted request outcomes and offers request-ID search. Correlation IDs in browser responses match the IntelliJ console. See [401 and 403 diagnostics](docs/INTEGRATIONS.md#diagnosing-http-401-and-403).
- When exposing beyond localhost, terminate HTTPS at a trusted reverse proxy and enable secure cookies with `SERVER_SERVLET_SESSION_COOKIE_SECURE=true`. Use a managed secret store to inject deployment credentials.
- Direct Request Studio credentials are ephemeral. Saved variable profiles encrypt their values in the vault; secret values are masked and resolved by the backend. Use Integration Hub for durable connector credentials. Avoid putting secrets in URL query strings, request bodies, test fixtures or versioned JSON records.

## Docker

```bash
export ADMIN_PASSWORD='choose-a-long-unique-password'
export VAULT_KEY="$(openssl rand -base64 32)"
docker compose up --build
```

The image runs as a non-root user and stores data in a named volume. `localhost` inside Docker refers to the container; set `FRIDAY_URL` to the daemon address reachable from that container. Do not expose the daemon publicly.

## Scope and extension points

This is a runnable single-team product implementation, not a feature-complete replacement for the named vendor products. Generated tests need human review and operation-specific examples; Cucumber exports require step definitions and JUnit exports require a RestAssured test project. Collection execution supports declarative HTTP requests, not arbitrary Postman JavaScript sandboxes. The draw.io adapter preserves Mermaid source, exports basic flowchart shapes and imports native nodes/edges; complex styling is not preserved. Interactive OAuth authorization-code/PKCE, SSO provisioning, Zephyr-specific APIs, arbitrary Jira CSV field mappings are future extensions; explicit API actions are supported through the connector console. Friday signals can be queued from spec approvals, PR creation, failed individual tests and an explicit over-capacity check; queued actions still require approval. External services require your credentials and have not been exercised against paid production accounts.

Package boundaries: `workspace`, `tests`, `capacity`, `integrations`, `security`, `network`, `store`, and `api`. Records use optimistic revisions and retain history. Extend connectors with provider adapters or configured JSON actions; extend deployment identity independently of stored provider credentials.

See the [verification report and page screenshots](docs/VERIFICATION.md).


## Provider capabilities

| Provider | Connection method | Chat / task operations | Session persistence | Refresh | External prerequisite |
|---|---|---|---|---|---|
| Microsoft 365 Copilot | Entra ID OAuth (auth code + PKCE, delegated) → Graph beta `/copilot/conversations` ; or browser pairing | Multi-turn chat, SSE streaming (`chatOverStream`) | Refresh token in vault; conversation id per chat | OAuth refresh, single-flight; else Reconnect | M365 Copilot add-on license; Entra app registration with delegated Sites.Read.All, Mail.Read, People.Read.All, OnlineMeetingTranscript.Read.All, Chat.Read, ChannelMessage.Read.All, ExternalItem.Read.All (admin consent typically); work/school accounts only; beta API |
| GitHub Copilot | GitHub Models API (`models.github.ai/inference/chat/completions`) with PAT | Chat completions, SSE streaming, multi-turn | PAT in vault | None (re-enter PAT) | Fine-grained PAT needs `models:read`; free tier rate-limited, paid usage opt-in. A Copilot subscription itself has no public chat API |
| Devin | Devin API v1 (`api.devin.ai/v1/sessions`) with personal/service API key | Task mode: session create, follow-up messages, polled status/progress, session link | Session id per conversation | None (re-enter key) | Devin plan with API access; usage consumes ACUs billed to the org |
| Stylus / company AI gateways | Configured endpoint (JSON template, JSON/SSE mapping, multipart) or browser pairing | Chat; streaming when SSE | Credential or encrypted browser session | OAuth client refresh or one session refresh; else Reconnect | Approved endpoint host; company auth method |
| Custom web apps (paired) | Connection Studio recording → inferred connector | Chat via HTTP replay; browser-backed adapter when required; multi-step adapter | Encrypted storage state + profile | One coordinated refresh; MFA/CAPTCHA → User action required | User must be able to sign in interactively; site terms permitting automation |
| Jira Cloud | OAuth 2.0 (3LO) or email + API token | JQL search (`/rest/api/3/search/jql`), issue details, context attach, approved create/update | Rotating refresh token in vault | Single-flight refresh, persist rotated token | Atlassian developer console OAuth app (for 3LO) |
| Jira Data Center | PAT / existing auth | Search (`/rest/api/2/search`), issue, approved writes | Credential in vault | n/a | Network reachability, host approval |
| GitHub | PAT | Repo browsing, file context, approved writes | PAT in vault | n/a | PAT scopes for target repos |
| Splunk | Token / Basic / session login on mgmt port 8089 | Jobs, saved searches, mapping preview, monitoring reports/alerts | Session key cached in vault | Re-login once on 401 | Mgmt port reachable; Cloud: REST access + IP allowlist; role allows search on approved indexes |

See [Connection Studio](docs/CONNECTION_STUDIO.md) for architecture and verification status.
