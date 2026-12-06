# Developer Platform guide

Developer Platform is an engineering workspace for API contracts, requests, tests, delivery planning, provider integrations, and monitoring. The React frontend and Spring Boot API run from one executable JAR with SQLite as the default database. The guide covers local setup, user-facing workflows, connector configuration, and the code that implements them.

## Run locally

1. Install JDK 17, Maven 3.9 or later, and Node.js 22 or later with npm. Clone `prasad4444/api-intelligence-platform` and open the checkout.
2. Set `ADMIN_PASSWORD` and a persistent `VAULT_KEY` containing 32 random bytes encoded as Base64. Generate the key once with `openssl rand -base64 32` or the PowerShell recipe in the README. Store the key securely and reuse it with the same database.
3. Run `mvn clean install`. Maven builds the frontend, embeds it in the JAR, runs backend tests, and checks backend coverage. Run `npm test` in `frontend` for its unit suite.
4. Start `java -jar target/api-intelligence-platform-1.0.0-SNAPSHOT.jar` from the repository root. In IntelliJ, open the root Maven project and use a JAR Application configuration pointed at that artifact with the repository root as its working directory. Set the same environment variables in the run configuration.
5. Open `http://localhost:8080` and sign in as `admin`. The optional `PORT` changes the bind port. Set `PUBLIC_URL` to the URL users and OAuth providers actually use to reach the app.
6. For browser pairing, set `BROWSER_CHANNEL=chrome`, `msedge`, or `chromium`, or use `BROWSER_EXECUTABLE_PATH` for the approved binary. Installed-browser mode skips Playwright's browser download. Keep a graphical desktop available for interactive sign-in.

The database defaults to `./data/platform.sqlite` and browser profiles to `./data/browser-profiles`. Back up the database and retain its vault key. The Docker recipe builds the same application into a non-root container. Browser-based pairing requires a desktop where the application runs. [Local setup](../README.md#run-locally-as-one-spring-boot-application) · [Browser compatibility](BROWSER_CONNECTOR_STUDIO.md) · [Deployment setup](../README.md#docker)

## Feature map

| Area | What you can do |
| --- | --- |
| Dashboard | See integration health, open stories, failed tests, pending approvals, and sprint delivery. Customize widgets and jump to the underlying workflows. |
| API Workspace | Import OpenAPI 3 JSON/YAML, browse operations and schemas, lint definitions, compare files and revisions, request review, and try approved destinations. An import prepares a linked collection and test artifacts. |
| Request Studio | Build requests with headers, parameters, authentication, and different body formats. Manage collections, folders, tabs, encrypted variable profiles, assertions, history, and collection runs. Import and export Postman v2.1. |
| Test Library | Generate editable positive, negative, boundary, and security cases from an API contract. Organize cases into suites and plans, run them, inspect evidence and revisions, and export to JSON, CSV, Excel, Postman, JUnit, or Cucumber as offered by the UI. |
| GitHub | Browse repository contents, branches, commits, and pull requests. Propose branch, file, and PR changes through approvals. Link PRs to Jira story keys. |
| Jira | Search issues using JQL, inspect issue details, and propose issue changes. Manage local stories and sprint status and import/export CSV. |
| Team Capacity | Model available Dev/Test capacity, leave, holidays, allocation, and hours per point. Compare capacity with commitment and move data through CSV/XLSX. |
| Architecture | Create API-derived and manual diagrams. Edit Mermaid, save sources, and exchange supported diagrams with draw.io. |
| Governance | Configure contract rules, evaluate and track scores, and use revision-based review and approval. |
| Monitoring | Query Splunk, compare report windows, export snapshots, schedule reports, evaluate alerts, deliver notifications, and investigate with contextual evidence. |
| AI Copilot and AI Tools | Select an enabled provider, preview outgoing context, and confirm sends. Use provider chat and tasks, review generated tests/contracts/diagrams/Jira story drafts, and track output in conversation history. |
| Knowledge | Search owner-scoped evidence such as reports, incidents, investigations, and chat. Jira and Confluence have a separate combined search API. |
| Dev Utilities | Preview embeddable websites, format and compare JSON/YAML/XML/text, use Base64 or JWT decoding, SHA-256, guarded regex, and AES-GCM, and download a Postman collection and Mermaid diagrams from a GitHub file. JWT decoding displays its content without verifying the signature. |
| Connection Studio | Configure personal connections, diagnose browser launch, pair supported web apps, record authorized requests, infer and review connectors, and inspect connector versions and browser operations. |
| Integration Hub and Admin | Maintain shared connector definitions and vault references. Manage users, roles, destination approvals, request diagnostics, connector action approvals, and audit records. |
| Connection Health and Session Management | Inspect connection state and recovery guidance, retest or reconnect, and resume eligible work after authentication. |

[Unified workspace](UNIFIED_WORKSPACE.md) · [Request Studio](REQUEST_STUDIO.md) · [Observability](OBSERVABILITY.md) · [Session states](SESSION_MANAGEMENT.md) · [Existing screenshots](VERIFICATION.md)

## Connection setup

### Choose the connection type

1. Sign in with your own platform account. Provider credentials are separate from the platform password.
2. Use **Connection Studio → Connect a new app**, the **GitHub** or **Jira** page, or the personal connection form in **Integration Hub** for an individual provider account. For a reusable definition, an admin uses **Integration Hub → Manage connection** and chooses roles, destination, and authentication.
3. Enter the provider's API base URL for HTTP connections. Enter its user-facing sign-in URL for browser pairing.
4. Obtain a credential with the permissions relevant to the intended operations. Enter it in the connection's credential field. The server encrypts it in the vault.
5. Use **Test connection** or the provider's validation view. Inspect **Connection Health** after a failed test. A successful identity test does not establish that the credential can read every repository, site, or index.

Private destinations require explicit admin approval through the private-host API or the `INTEGRATION_PRIVATE_HOSTS` deployment setting. The app distinguishes public hosts, private destinations, and the server-configured Friday daemon. Environment policy can restrict outbound requests and browser automation. [Credentials and host rules](SECURITY_ARCHITECTURE.md) · [Policies](RESTRICTED_ENVIRONMENT_MODE.md)

### GitHub repositories

1. In GitHub, create a PAT permitted to read the intended repository. For a fine-grained token select the repository and grant **Contents → Read-only** for collection generation. For a classic PAT use the scope required by the repository, commonly `repo` for private repositories, and authorize organization SSO if required.
2. In **GitHub → My provider connections** or Connection Studio, choose **GitHub** and a personal access token. Use `https://api.github.com` as the GitHub.com API base and enter the PAT as Bearer credentials.
3. Connect, verify the GitHub identity, and open a repository and file from the GitHub page to confirm access.
4. To write from the platform, obtain the needed GitHub permissions, propose the operation, have it reviewed, and execute from the approval queue. A read-only token is sufficient for GitHub-to-Postman.

[GitHub request and PAT details](ATLASSIAN.md) · [Integration recipes](INTEGRATIONS.md#github)

### GitHub to Postman and diagrams

1. After connecting GitHub, open **Dev Utilities → GitHub to Postman and diagrams**.
2. Pick a GitHub connection and enter the repository as `owner/repository`.
3. Select **Load branches**, then choose a branch from the list. Use **Load more branches** for additional results. You can also keep the repository default branch or enter a tag or commit SHA in **Tag or commit override**. Use a commit SHA for repeatable output.
4. Enter the exact repository-relative path, such as `docs/openapi.yaml` or `src/main/java/com/example/OrdersController.java`.
5. Select **Generate collection and diagrams**, then **Download Postman collection**. Import the downloaded v2.1 JSON into Postman or Request Studio.
6. Under **API diagrams**, select an operation and choose **Flowchart** or **Sequence diagram**. Preview it, then download the Mermaid source. Open the source in Architecture or another Mermaid editor. OpenAPI diagrams include documented HTTP status codes. For Spring controller sources, the diagrams show the HTTP request and a generic response. Runtime behavior and internal service calls require separate evidence.
7. Check `baseUrl`, path variables, authentication, examples, and request bodies before sending a request. Spring exports leave `baseUrl` and `path_…` variable values empty. OpenAPI exports use the contract's server and examples where supplied.

The utility reads one regular file up to 256 KiB through GitHub's Contents API using the chosen connection and the existing server-side authorization and destination checks. The Spring parser recognizes literal `@GetMapping`, `@PostMapping`, `@PutMapping`, `@PatchMapping`, `@DeleteMapping`, and explicit HTTP methods in `@RequestMapping` on methods in annotated controller classes. It combines literal class and method mappings and recognizes simple `{name}` path variables. The Spring result contains methods and URLs. Use OpenAPI to export documented payload examples, parameters, and response metadata. Constants, custom composed annotations, framework configuration, regex/path wildcards, inherited mappings, and other frameworks require an OpenAPI file or manual completion. Collection generation reads source and returns data. It does not compile or run repository code, call the generated endpoints, or pass the GitHub credential to Postman.

### Use a local Git checkout

1. Clone the repository once using your approved Git CLI or GitHub Desktop setup. Verify that `git --version` works in the IntelliJ terminal and that the clone's `origin` is the intended remote. The app uses Git on PATH and runs under the account that starts the JAR.
2. Administrators can constrain where non-administrator checkouts may live by setting `REPOSITORY_LOCAL_ROOTS` to a comma-separated list of approved parent folders, such as `C:\work,C:\services`. Do not use a broader parent folder than the deployment can safely expose. Without this setting, only administrators can register additional checkout paths.
3. Open **GitHub** and select **Local Git checkout**. Use **Browse folders** on a non-headless local installation to open the desktop folder picker, or enter a checkout/parent folder path and select **Discover Git checkouts**. Discovery accepts a checkout or parent folder, is depth- and size-bounded, skips symlinked folders, deduplicates canonical paths, and recognizes linked Git worktrees. Choose the discovered checkout explicitly to register it for your account.
4. The selector shows the machine running the application next to the registered path. On a local Windows installation that is the workstation running the JAR. On a remote or OpenShift host it is the container/host filesystem, not the browser workstation; use an explicitly approved mounted root or a future workstation agent rather than assuming a client path exists in the pod.
5. Choose a branch. Local branches are labeled `(local)` and remote-tracking branches use their `origin/…` name. The platform resolves the ref to a commit SHA before browsing or exporting. Reads use Git object access and do not checkout, switch branches, or mutate the working tree. Open an OpenAPI file or Spring controller to generate exports in place. You can also use **Dev Utilities → GitHub to Postman and diagrams** if you already know the file path.
6. Developers and administrators can use **Local working tree actions** for explicit writes. Review the shown branch, exact changed files, staged diff summary, commit message, remote, and destination branch before selecting **Stage selected files**, **Commit staged files**, or **Push HEAD to destination**. Native Git uses the checkout's configured identity, hooks, remotes, credential helper, and SSH agent. The platform never auto-commits, never force-pushes, does not export credentials, and does not change branches. Missing upstreams require an exact remote and branch. Rejected pushes must be resolved in Git.
7. The legacy server-wide `GITHUB_LOCAL_REPOSITORY` mode remains available to administrators for compatibility. Configure `GITHUB_LOCAL_FETCH_INTERVAL_MS` to change the five-minute default, or set `GITHUB_LOCAL_AUTO_FETCH=false` to use only refs already available in that clone.

Registered checkout records are owner-scoped. Administrators can access registered roots for support, while non-administrator registration and use must stay inside `REPOSITORY_LOCAL_ROOTS`. Generic record APIs cannot be used to alter checkout registrations. Fetch in legacy mode updates remote-tracking refs while preserving the checked-out branch and working files. The Java process must already have approved, noninteractive Git access for background fetches and pushes. If fetch fails, existing local and previously fetched branches remain available. Use **GitHub API** for pull requests, reviews, and approval-gated writes when the GitHub connection can reach its approved API endpoint.

### Run tests against a repository branch

1. Open **Test Library**, select one or more cases, and use **Run against branch** inside the Cases tab.
2. Choose a registered **Local Git checkout** and branch. The platform resolves the branch to an immutable commit SHA before the run is accepted; the checkout is never modified. GitHub repository sources are planned for a later phase.
3. Select **Queue run**. Submission is idempotent per browser action, so a retried click does not duplicate the run. Runs are durable: they survive application restarts, are claimed atomically by one worker, and carry a bounded timeout. Each developer can have at most two active runs (`BRANCH_RUN_MAX_ACTIVE_PER_USER`).
4. Follow the run through queued, building, starting, running, and terminal states. **Cancel** stops a queued run immediately and asks a running execution to stop at the next case boundary.
5. Open **Details** for per-case results with expected and observed statuses and the redacted, paginated log. A test failure (wrong status or body) is shown distinctly from build, startup, configuration, and infrastructure failures.

Direct API execution runs the cases against the configured base URL without building the repository. Build profiles with explicit build, start, and health-check commands materialize the resolved commit in an isolated temporary clone — never in the developer's checkout — run the service in that isolated workspace, and clean up afterwards. Commands execute as the application process identity; kernel-level isolation, bounded resources, and restricted egress are planned with the Kubernetes Job executor phase. Environment variable values and authorization headers are redacted from logs. Run records, results, and logs are owner-scoped; other developers cannot see or cancel your runs.

### GitHub organization, repository, and branch discovery

1. Connect GitHub in **Connection Studio** first. Discovery then walks **organization → repository → branch** in the GitHub export workflow using only your own connection grant. Visibility never exceeds what your account can access; manually entered repositories are validated server-side through the same grant.
2. Discovery results are cached briefly per connection, user, and organization. Reconnecting, disconnecting, or revoking access invalidates cached discovery; a revoked token evicts it on the next provider call.
3. Failure states are distinct: pending organization single sign-on authorization, expired credentials (reconnect in Connection Studio), insufficient permissions, and an unreachable enterprise host.

### Pull request verification preview

**POST /api/tests/pr-verification/preview** compares a pull request head with its base revision, lists changed files, and suggests linked test cases. Every suggestion includes its reason (the changed file matching the case operation) so reviewers can adjust the selection before running. Results are tied to the exact head SHA; **POST /api/tests/pr-verification/stale** reports whether new commits have made a prior result stale. Executing the suggested selection uses **Run against branch** on a checkout containing the head commit.

### Jira Cloud with an API token

1. Create an Atlassian API token for your account and confirm it can access the Jira site. Use the site base for the unscoped-token setup or the applicable Atlassian API gateway URL for a scoped token.
2. Open **Connection Studio → Connect a new app → Jira Cloud / Data Center → Email + API token**. Enter the Jira base URL, Atlassian email, and token.
3. Connect, then test the connection on the **Jira** page. Run a narrow query such as `project = DEMO ORDER BY updated DESC`, using a project you can read.
4. Open an issue to verify details. Use the approval queue for provider issue writes.

[Jira endpoints and configuration](INTEGRATIONS.md#jira)

### Jira Cloud with OAuth

1. Register an Atlassian 3LO app and add `PUBLIC_URL/api/oauth/callback` as its redirect URI. Configure `read:jira-work`, `read:jira-user`, `offline_access`, and `write:jira-work` if needed.
2. Create a personal `jira` connection with `jiraDeployment: "cloud"`, `authType: "NONE"`, `clientId`, and `clientSecret` where required using the authenticated, CSRF-protected `POST /api/connections` endpoint. Supply the site's base URL and a name. The endpoint accepts the secret in the request and stores it in the scoped vault.
3. Call `GET /api/oauth/{connectionId}/start` while signed in to the platform. Open the returned `authorizeUrl`, consent, and allow the callback to return to the platform.
4. Select an accessible Jira site and test JQL search.

The current Connection Studio OAuth wizard sends POST to the start endpoint, which accepts GET. If the wizard fails at that step, use the authenticated GET flow above or the token recipe. [OAuth implementation](../src/main/java/com/apiintel/oauth/OAuthController.java) · [Atlassian permissions and API paths](ATLASSIAN.md)

### Jira Data Center

1. Obtain a Jira Data Center PAT and confirm the server is reachable from the platform. Arrange private-host approval if needed.
2. Choose **Jira Cloud / Data Center → Personal access token · Data Center** in Connection Studio. Supply the full site base URL, including any deployment context path, and the PAT.
3. Connect and test, then run a JQL search on the **Jira** page. This deployment uses Jira REST API v2. [Data Center setup](INTEGRATIONS.md#jira)

### Confluence Cloud

1. Obtain an Atlassian API token and the Confluence wiki URL, typically `https://your-site.atlassian.net/wiki`.
2. In **Integration Hub → My provider connections**, select **confluence**, enter the wiki base URL, and choose **JIRA_TOKEN**. Provide the Atlassian email and API token.
3. Connect and verify. Call `GET /api/confluence/{connectionId}/spaces` to confirm access. Search with `GET /api/confluence/{connectionId}/search?q=...` or open a page through the content endpoint using an account authorized for that space.
4. For a configured OAuth deployment, supply the Atlassian authorization URL, token URL, scope, client ID and secret through connection configuration. Use the authenticated GET start flow. List available sites with `GET /api/confluence/{connectionId}/sites` and select one using `POST /api/confluence/{connectionId}/site` with `{"cloudId":"your-cloud-id"}`. Use the API token recipe if the deployment lacks Confluence OAuth setup.

[Confluence and unified search routes](ATLASSIAN.md)

### GitHub Models

1. Obtain a token accepted by GitHub Models with `models:read`. Confirm the model is enabled for the account or organization.
2. In Connection Studio choose **GitHub Copilot (GitHub Models)** and the Models PAT option. Enter `https://models.github.ai/inference` and the token.
3. Connect and select the connection in AI Copilot. Preview and confirm a short test prompt. The template defaults to `openai/gpt-4.1`; availability is controlled by GitHub Models. This connection uses the Models API. Browser pairing is a separate method shown for authorized sessions. [GitHub Models setup](INTERNAL_AI_CONNECTORS.md#github-copilot-via-github-models)

### Microsoft 365 Copilot

1. Use a licensed work or school account. Register an Entra app with the platform callback URI and the delegated permissions and consent required for the Graph beta Copilot API.
2. Configure a `copilot` personal connection with the tenant, client ID, and `https://graph.microsoft.com`. Use `authType: "NONE"` before authorization. Save a client secret only when required by the app registration.
3. Use the authenticated OAuth GET start flow described under Jira OAuth, authorize with the work account, and return to the platform.
4. Select the connected account in AI Copilot and send a short approved test prompt. For deployments that permit interactive browser pairing, use the separate browser method.

[Microsoft Copilot permissions and limitations](INTERNAL_AI_CONNECTORS.md#microsoft-copilot)

### Devin

1. Obtain an API key for a Devin environment that supports the v1 sessions API.
2. In Connection Studio select **Devin → API key**. Enter `https://api.devin.ai` and the key. Connect.
3. Select Devin in AI Copilot and preview a task using test data. Confirm only when ready to incur provider usage. The adapter creates a v1 session, polls it, and keeps its ID for follow-ups. A v3-only account needs an adapter update.

[Devin v1 decision](adr/ADR-02-devin-api-version.md) · [Devin setup](INTEGRATIONS.md#devin)

### OpenAI-compatible, Azure, Anthropic, and Ollama

1. In **Integration Hub**, choose the provider preset or a custom definition and enter the exact endpoint base URL. For an internal or local service, configure an approved destination before testing.
2. Configure the request as follows and store credentials in the vault where required.

| Provider | Request and credentials |
| --- | --- |
| OpenAI or compatible gateway | Use the gateway base URL, model, and Bearer credential. Match the deployed chat-completions path, generally `/v1/chat/completions` when the base has no version suffix. |
| Azure OpenAI | Use the resource endpoint, deployment-specific chat path and API version, and the `api-key` header. |
| Anthropic | Use the Messages endpoint, model, `x-api-key`, and the supported `anthropic-version` header. |
| Ollama | Use the reachable server base URL, locally installed model, and the `/api/generate` request expected by the adapter. Configure credentials only if required by the approved gateway. |

3. Enable the connection, run the saved connection test, and select it in AI Copilot or the supported Test Library AI flow. Inspect and confirm the context before sending. [Provider recipes](INTEGRATIONS.md#openai-compatible--azure--anthropic--ollama)

### Stylus, internal AI endpoints, and custom HTTP services

1. Obtain the approved API URL, method, authentication scheme, sample payload, and expected response shape from the service owner.
2. Open **Integration Hub**, manage a connection, select the appropriate provider or **custom**, set allowed roles and the base URL, and choose auth. For a full authorization header value, choose **AUTHORIZATION** and put the value in the credential field. A simple Bearer token uses **BEARER**.
3. For chat, enable the configurable AI request. Enter the method and path, replace sample user text with `{{prompt}}`, and enter the reply pointer. Use the correct JSON, SSE, or multipart settings where supported. Stylus commonly uses multipart with a message part and a reply at `/answer`. Verify the saved connection retained multipart settings.
4. Save and enable. Test with a safe request, then select the provider. For a non-AI HTTP service use the connection read console with a relative path. Send proposed writes through the approval queue.

The cURL importer parses a copied HTTP request into a template and credential fields. Review the template and replace sensitive values before saving. For client-credentials OAuth, configure `tokenPath`, client ID, scoped secret reference, and scope. The token path shares the API host. Windows Negotiate or NTLM needs the Windows SSPI configuration and a server-side host allowlist. [Custom HTTP and AI recipes](INTEGRATIONS.md#configurable-ai-request) · [Windows authentication](WINDOWS_AUTH.md) · [Adding connector templates](CONNECTOR_SDK.md)

### Browser pairing and Friday.ai

1. Configure an approved Chrome, Edge, or Chromium executable on the machine running the JAR.
2. In Connection Studio add a supported provider or **Custom web app**. Choose **Browser pairing**, enter the approved sign-in URL, and save.
3. Open the controlled browser and sign in yourself, including MFA when prompted. In the platform select **I’ve signed in**.
4. Enter a distinct demo prompt. Start recording, submit the prompt in the controlled window, then stop recording.
5. Inspect captures and infer the connector. Review selected requests, variable substitutions, and response mapping. Validate using test data and activate when validation passes.
6. Test the provider from AI Copilot and reconnect when the session expires. Friday.ai can use its organization-approved browser session through a custom/browser connector. The separate Friday daemon uses the exact server-set `FRIDAY_URL`. For that daemon, enable a Friday definition, test `/api/workspaces`, and route workflow signals through approvals.

[Controlled browser workflow](CONNECTION_STUDIO.md) · [Friday.ai pilot](INTERNAL_AI_CONNECTORS.md#fridayai-pilot--on-workstation-verification-wizard) · [Friday daemon](INTEGRATIONS.md#friday)

### Splunk

1. Obtain the Splunk management REST URL, commonly HTTPS on port 8089, and authorize REST reachability. For Splunk Cloud, arrange API access and source-IP allowlisting. Ask for a role that can search the approved indexes.
2. Choose **Connection Studio → Splunk**, select token, Basic, or session login, and enter the management URL and credentials. For username/password modes enter the combined credential in the format shown by the form.
3. Configure enterprise versus cloud, approved indexes, timezone, search app, and timestamp/service/status/duration mappings in the Splunk connection. Validate authentication, search, and retrieval.
4. Open **Monitoring**. Preview a report with a small time window, then configure a schedule, alert conditions, and notification destinations. Keep the app running for scheduled processing.

[Splunk prerequisites and reports](OBSERVABILITY.md#splunk-prerequisites)

### Notifications and password reset

1. In Monitoring, add an in-app, email, Slack, Teams, or webhook destination. Choose in-app for platform delivery. For report email, configure `SPRING_MAIL_HOST`, the SMTP credentials and allowed recipient domains, then enter the recipient address. For Slack or Teams, create an incoming webhook for the intended channel and use its URL as the destination credential. For a generic webhook, enter the approved endpoint and its signing secret when required.
2. Preview the destination, authorize the recipient or endpoint, and enable it. Attach it to an alert or schedule and inspect outbox delivery.
3. To enable platform password reset email separately, configure the Outlook Graph application credentials and refresh token using `OUTLOOK_CLIENT_ID`, `OUTLOOK_CLIENT_SECRET`, and `OUTLOOK_REFRESH_TOKEN`. Set the user's email in Admin. Verify the **Forgot password?** flow with a test user.

[Notification configuration](OBSERVABILITY.md#notifications) · [Password reset and Outlook implementation](../src/main/java/com/apiintel/security/PasswordResetService.java)

## Codebase map

| Location | Responsibility |
| --- | --- |
| `pom.xml`, `frontend/package.json` | Maven builds and packages the React UI, runs tests, and applies coverage. Vite builds the frontend assets. |
| `frontend/src/App.tsx`, `pages.tsx`, and page modules | Navigation, authenticated workspace shell, and user-facing feature workflows. `api.ts` handles HTTP, CSRF, SSE, and downloads. |
| `workspace`, `tests`, `compare`, `environments`, `capacity` | Contract import/lint/diff, collection and test generation, execution and evidence, environment profiles, and capacity. |
| `integrations`, `oauth`, `jira`, `confluence`, `atlassian`, `network` | Connector definitions and personal accounts, destination validation, provider clients, identity verification, OAuth, and approvals. |
| `studio`, `connectors`, `chat`, `session` | Browser launch and capture, inference and replay, connector templates and versions, AI adapters and conversation state, and recovery. |
| `splunk`, `reports`, `schedule`, `alerts`, `notify`, `investigate`, `knowledge` | Search jobs, snapshots, durable scheduling and leases, alerts and outbox, and evidence retrieval. |
| `api`, `config`, `diagnostics`, `security`, `policy`, `audit`, `activity`, `store` | HTTP and application configuration, diagnostics, platform roles and sessions, vault handling, policy checks, auditing, and persistence. |
| `src/main/resources`, `src/test`, `frontend/e2e` | Runtime configuration, Flyway migrations, connector templates, backend tests and fixtures, and UI end-to-end scenarios. |
| `GitHubCollectionController`, `SpringPostmanCollection`, `GitHubPostman.tsx` | Authorize and read the GitHub file, statically extract supported Spring routes or reuse the OpenAPI exporter, and download the resulting collection. `GitHubApiDiagrams.tsx` previews and exports Mermaid for a selected operation. |

## Common workflows

### Browser preview

Open **Dev Utilities → Browser**, enter an HTTP or HTTPS address, and select **Go**. Back and Forward track addresses entered in the utility. Sites that block embedding or require a top-level sign-in can be opened with **Open in tab**. The preview uses the browser already running Developer Platform and needs no controlled Chromium installation.

### Turn an API contract into requests and tests

1. In API Workspace, import an OpenAPI 3 JSON or YAML document. Select its saved version in the workspace.
2. Inspect endpoints and lint findings. Use the revision explorer for previous versions or compare two complete files.
3. Open the linked Request Studio collection. Set the environment, configure credentials or a variable profile, and review the target before using **Send** or the collection runner.
4. Open Test Library, review generated cases and their expectations, then select individual cases, a suite, or a plan to run. Use saved executions for evidence and use the export action for downstream tools.
5. Ask a reviewer to approve the intended contract revision. Later changes create a draft and require a new review.

### Operate a deployment

- Use Admin to provision accounts with the roles they need. Use separate reviewer and operator accounts where the approval process requires them.
- Keep environment credentials external, rotate provider tokens through the connection UI, and retain the same vault key across restarts. Restrict application access to the intended audience.
- Configure `DATABASE_URL`, `BROWSER_PROFILES`, `PUBLIC_URL`, and approved hosts for the actual environment. For HTTPS behind a trusted reverse proxy enable secure session cookies. Keep the application running where report schedules or notifications are required.
- Review `POLICY_MODES` before rollout. A restricted deployment may disable browser sessions, external AI, or write workflows. Review browser/network diagnostics and correlate a request ID with the application logs when provider calls fail.
- Read the platform's runtime OpenAPI description at `/v3/api-docs` after signing in. Use the source controllers for required roles, request fields, and provider-specific routes.

[Contract workflow](UNIFIED_WORKSPACE.md) · [Operations and security](../README.md#security-and-operations) · [Configuration defaults](../src/main/resources/application.yml)

## Troubleshooting

| Symptom | Check |
| --- | --- |
| GitHub connects but generation returns 404 | Confirm the connection can open that repository and exact ref/file. GitHub can return 404 for inaccessible private content. Check organization SSO and PAT permissions. |
| Generator returns no HTTP operations | Check that the path is the contract or controller itself. OpenAPI must be v3. Spring paths must use the supported literal annotations and explicit verbs. |
| Provider responds 401 | Check the credential in the scoped vault, auth mode, expiry, and provider API base URL. Reconnect or rotate the token. |
| Provider responds 403 or a private host is blocked | Check provider scopes, org authorization and the connection's roles. Check the admin-approved destination and deployment policy. |
| Chromium never opens | Set an approved installed browser in the IntelliJ environment, open browser diagnostics, and check display availability. Managed browser policy may require IT approval. |
| Application will not start | Check JDK version, `ADMIN_PASSWORD`, persistent `VAULT_KEY`, port availability, and write access to the database directory. |
| A notification or report never runs | Check scheduler enablement, application uptime, provider connection state, destination authorization, and outbox or run history. |
| A workflow stalls after sign-in expires | Reconnect the provider, then use Session Management to resume eligible runs. Review recorded actions before retrying a write. |

[Diagnostics and request IDs](INTEGRATIONS.md#diagnosing-http-401-and-403) · [Corporate networking](CORPORATE_NETWORKING.md) · [Session recovery](SESSION_MANAGEMENT.md)
