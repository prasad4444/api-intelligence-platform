# Internal AI Connectors

**Status:** Phase 1, chunk 4 — templates, fixtures, validation, and docs only.
**Branch:** `feat/internal-ai-connectors` (base `main` @ `adc69206`).
**Prompt refs:** §§10, 13, 18, 62 (scenarios A and B).

This document is the operator's guide to the five internal AI connectors. The
machine-readable source of truth is the template registry:
`src/main/resources/internal-ai-templates/*.json`, loaded and validated by
`com.apiintel.connectors.InternalAiConnectorTemplates`. If this document and a
template disagree, the template (plus its tests) wins — fix this document.

## What exists

Five declarative connector templates, one per internal AI tool. No new adapter
class was written for any of them, and none is needed: routing already derives
from the connection's provider (`ChatAdapters`), and template-path providers
run through the existing `TemplateChatAdapter` + `AiChat` validation path.

| Template | Provider | Strategy | Auth | Adapter (existing) | Status |
|---|---|---|---|---|---|
| `friday-ai` | `friday` | `BROWSER_UI` | Enterprise SSO (browser session) | `browser-replay` | **PILOT** — template + fixtures only; live session blocked on the user |
| `stylus` | `stylus` | `TEMPLATE_HTTP` | API key (`AUTHORIZATION`, Vault) | `template` | TEMPLATE — fixture-verified only |
| `microsoft-copilot` | `copilot` | `OFFICIAL_API` | OAuth 2.0, delegated Entra app | `m365-copilot` | TEMPLATE — not live-verified |
| `github-copilot` | `github-copilot` | `OFFICIAL_API` | Bearer token, GitHub Models | `openai-compatible` | TEMPLATE — not live-verified |
| `devin` | `devin` | `OFFICIAL_API` | API key (Bearer, Vault) | `devin` (v1) | TEMPLATE — not live-verified |

Every template declares the prompt §13 conceptual schema: `id` / `name` /
`version` / `category: AI_PROVIDER` / `execution` (strategy +
`requiresCorporateNetwork` + `requiresInteractiveLogin`) / `authentication`
(type + `owner: CURRENT_USER` + `expirationAction:
REQUEST_REAUTHENTICATION`) / `operations` (capability + input + output
`NORMALIZED_AI_RESPONSE`) / `security` (`approvedHosts` +
`redactSensitiveFields: true` + `approvalRequired`) — plus `capabilities`
(`AI_CHAT` at minimum), `network`, `policies` (retry / timeout / approval /
rate limit), `requiredPermissions`, `dataClassification`, and the declarative
`connection` block the platform executes.

## The two hard rules

1. **No fabricated endpoints, hosts, or credentials.** A template never names
   a real internal host. Approved hosts are CONFIGURABLE placeholders
   (`${FRIDAY_AI_HOST}`, `${STYLUS_HOST}`) that an administrator resolves at
   apply time with the host recorded on the workstation. The only concrete
   hosts any template may name are the public provider endpoints the existing
   adapters already use: `graph.microsoft.com`, `models.github.ai`,
   `api.devin.ai`. The registry enforces this mechanically
   (`InternalAiConnectorTemplates.validate` + the secret/host scan): a
   template containing a credential value, a bearer token, a private host, or
   any other concrete internal host fails validation and cannot load.
2. **No silently unauthorized strategy.** A template never falls back to
   another auth method, another host, or a different execution strategy when
   its declared one fails. A 401 / expired session maps to
   `RECONNECT_REQUIRED` (re-authenticate legitimately, scenario C); a 403
   stops the operation (scenario N). Enterprise SSO/MFA and corporate network
   policies are never bypassed, and TLS verification is never disabled.

## How a template becomes a connection

1. **Pick** a template: `GET /api/internal-ai-connectors/templates` (summaries)
   or `GET /api/internal-ai-connectors/templates/{id}` (full document).
2. **Resolve** it: `InternalAiConnectorTemplates.toConnectionDefinition(id,
   baseUrl, recorded)` — `baseUrl` is the approved base URL for the
   deployment (the recorded host, or the public provider base URL); `recorded`
   is the recording-derived overrides (chat path, response pointer, request
   template, steps). The call refuses to produce a definition while any
   `${...}` placeholder is unresolved, rejects base URLs that carry
   credentials / query strings / fragments, requires HTTPS except for a
   loopback fixture URL, and runs the same `AiChat.request` check
   `IntegrationService.save` runs for AI connections.
3. **Recordings may only fill recording-derived fields** (`chatPath`,
   `aiResponsePointer`, `aiResponseFormat`, `aiRequestTemplate`, `steps`,
   `aiMethod`, `aiBodyFormat`, `aiProbePath`, `aiRequiresApproval`, `name`,
   `model`, `pollIntervalMs`, `maxPolls`). A recording can never change the
   provider, the auth type, or the base URL — those come from the template and
   the administrator.
4. **Approve the host.** A private host is approved only through the separate
   admin-only audited private-host action (F-SEC-01 fix, Phase 1 chunk 1).
   Connecting a template never auto-approves its host.
5. **Connect** through the existing flow (`POST /api/connections` with the
   definition; credentials supplied in the Vault, never in the template), then
   **validate and activate** through the existing Studio flow
   (`markValidated` → `activate`; versions are `DRAFT` → `VALIDATED` →
   `ACTIVE`, previous `ACTIVE` → `SUPERSEDED`).
6. **Verify** with `ConnectionService.verify()` / the Connection Health page.
   For template-path providers the verify path runs a synthetic probe or the
   configured `aiProbePath`; a probe must never send production data or
   credentials in the prompt.

## Per-provider setup

### Friday.ai (pilot)

- **Strategy:** `BROWSER_UI`. Friday.ai exposes no programmable chat API this
  platform may call directly, so the connector runs the engineer's own
  browser session: `replayMode: browser`, auth `ENTERPRISE_SSO`, no stored
  API credential (`authType: NONE` in the connection block — authentication is
  the SSO browser session, vault-scoped per owner, deleted on disconnect).
- **Do not confuse** this with the existing Friday *signals* integration
  (`FridayEvents` / `FRIDAY_URL`, loopback daemon by design), which queues
  approval proposals for spec approval, PR creation, failed tests, and
  over-capacity. That path is not an AI chat connector, and its local daemon
  URL must never be used as this connector's host.
- **Known limit (D6):** browser-backed replay fetches the recorded `chatPath`
  on a page that must first be navigated to the provider origin. The live
  send on the workstation is the proof that this works for Friday.ai — see
  the wizard below.
- **Setup:** follow the Friday.ai wizard. Nothing else is needed: no API key,
  no OAuth app, no host invented in advance.

### Stylus

- **Strategy:** `TEMPLATE_HTTP` through `TemplateChatAdapter` + `AiChat`.
  Multipart form posts (`aiBodyFormat: multipart`); each top-level template
  field becomes one form part. Request template `{"message": "{{prompt}}",
  "meta": {"source": "platform"}}`; answer read at `/answer`.
- **Auth:** `AUTHORIZATION` — the credential lives in the Vault under a
  scoped secret reference and is sent as the `Authorization` header. Custom
  headers must be `{{vault:reference}}` values (`AiEndpointSettings`);
  `Authorization` / `Cookie` / `Host` and other transport headers are blocked
  as custom headers.
- **Setup:** apply the template with the recorded host and chat path (from a
  recording or a cURL/HAR import), store the engineer's Stylus credential in
  the Vault, validate with safe test data, activate after approval where the
  deployment requires it.
- **Known gap:** `ConnectionService.copyIfPresent` / `mergeDefinition` do not
  copy `aiBodyFormat` on connect, so the apply step must preserve it on the
  stored connection row until that one-line field-list fix lands. The template
  declares it; the registry test asserts it is present in the definition.

### Microsoft Copilot

- **Strategy:** `OFFICIAL_API` via the Graph **beta** Copilot API
  (`M365CopilotAdapter`): `POST /beta/copilot/conversations`, conversation id
  kept in `provider_state`, then `chatOverStream` (SSE) or `/chat`.
- **Auth:** delegated OAuth 2.0 through an Entra app registration (delegated
  permissions, admin consent). Without a configured `clientId` the adapter
  surfaces `ENTRA_APP_REGISTRATION` and offers the browser-backed studio
  alternative.
- **Requires:** a Microsoft 365 Copilot add-on license; work / school accounts
  only. **Consumer Copilot interfaces are NOT supported** — do not point this
  connector at a consumer Copilot URL.
- **Notes:** the beta endpoint is subject to change — treat a beta breaking
  change as connector drift (scenario Q). The adapter hard-codes the UTC
  timezone in `locationHint` (known adapter limitation).

### GitHub Copilot (via GitHub Models)

- **Strategy:** `OFFICIAL_API` via OpenAI-compatible chat completions
  (`OpenAiCompatibleAdapter`): `POST /chat/completions` with `stream: true`,
  SSE delta at `/choices/0/delta/content`, model `openai/gpt-4.1` by default.
- **Distinguish the two GitHub offerings:** GitHub Models is a programmable
  OpenAI-compatible API — this connector. A GitHub Copilot subscription
  itself exposes **no public chat API** and must not be pointed at this
  template; subscription-only use stays a browser / manual-handoff case.
- **Auth:** Bearer token — a GitHub personal access token (classic) with
  `models:read`, or an equivalent GitHub Models token, stored in the Vault.
- **Notes:** GitHub Models runs on a free tier plus paid usage. Per-call
  token-usage accounting is not implemented (F-18-01 gap); record usage in the
  cost-limits records if the deployment needs it.

### Devin

- **Strategy:** `OFFICIAL_API`, task mode (`DevinAdapter`): start a session
  (`POST /v1/sessions`), keep the session id in `provider_state` for
  follow-ups (`POST /v1/sessions/{id}/message`), poll `GET /v1/session/{id}`
  until a terminal state (`finished` / `blocked` / `stopped` / `expired`).
  Poll cadence is tunable per connection (`pollIntervalMs` default 5000,
  `maxPolls` default 120). Cancelling a send stops polling; it does not cancel
  the remote Devin session.
- **Auth:** Bearer Devin API key, stored in the Vault. ACU usage is billed to
  the Devin org — keep `approvalRequired: true` (`aiRequiresApproval`) on the
  connection unless the deployment explicitly opts out.
- **KNOWN DRIFT (D12):** the in-repo adapter implements the Devin **v1** API
  (`/v1/sessions`) while `docs/INTEGRATIONS.md` documents the **v3** API
  (`/v3/organizations/{org}/sessions`) and states legacy v1 keys/endpoints
  are not interchangeable with v3. This template pins the v1 adapter as
  implemented; a Devin v3 account will fail against it. Aligning the adapter
  (or the doc) to one version is a Phase 1 decision owned by the coordinator
  — do not silently switch the template to v3 paths. If the decision lands on
  v3, the template and the adapter change together, with a new template
  version.
- **Never** let a Devin session auto-merge, auto-deploy, or bypass
  auth/MFA/policies; Devin writes go through the platform's approval-gated
  write path.

## The §10 13-step flow (how any internal app becomes a connector)

The prompt §10 flow, with where each step lives in this platform:

1. Select Add Internal Application — Connection Studio.
2. Enter the application name and approved URL — the approved URL is the
   recorded host; for Friday.ai/Stylus it comes from the session, not from a
   guess.
3. Select the available integration method — official API, template HTTP,
   browser UI, or manual handoff (per template `execution.strategy`).
4. Launch an approved browser — installed Chrome / Edge / approved Chromium
   (`BROWSER_EXECUTABLE_PATH` / `BROWSER_CHANNEL` / `BROWSER_HEADLESS`);
   never download Chromium when an installed browser is available.
5. Authenticate normally through corporate SSO and MFA — in the browser, by
   the engineer. The platform never handles the password or MFA code.
6. Start an explicit recording — Connection Studio recording window (max 200
   captures, one app).
7. Perform a sample operation — one permitted AI operation with safe test
   data (e.g. "Connectivity check. Reply with OK.").
8. Stop recording.
9. Review sanitized observations — captures are sanitized before storage
   (HAR sanitizer pattern); inferred templates are scrubbed before
   `validate()` saves them. Raw `Authorization` headers, cookie headers, and
   sensitive bodies must never be persisted (D2/D4).
10. Generate a reusable connector — `ConnectorInference` from the captures,
    or `toConnectionDefinition` from the matching template with the recorded
    values filled in.
11. Validate the connector using safe test data — `StudioService.validate`
    (LOW-confidence fields must be confirmed; non-GET steps need explicit
    authorization; validation itself stays read-only GET) or, for
    template-path connectors, `POST
    /api/internal-ai-connectors/templates/{id}/validate-recorded` with a
    fixture response (see `InternalAiConnectorTemplates.validateRecorded`).
12. Activate it after required approval — `markValidated` → `activate`.
13. Access the application from the Engineering Platform — unified Chat /
    AI Tools, with the answer returned as a normalized response (§18).

## Friday.ai pilot — on-workstation verification wizard

**Blocked on:** the user (the live Friday.ai session can only happen on the
engineer's workstation, signed in as the engineer). Everything up to the live
session is built: template, fixtures, validation, normalized response. Do not
attempt this wizard from any other machine, and do not record it with a
different engineer's credentials.

**Before you start:** an approved Friday.ai account (enterprise SSO); an
installed approved browser (Chrome or Edge) with `BROWSER_EXECUTABLE_PATH` /
`BROWSER_CHANNEL` configured, or the platform's installed-Chrome path;
Connection Studio reachable; a safe test prompt (no production data, no
credentials, no customer data in the prompt).

1. **Open Connection Studio** and select **Add Internal Application**.
   Name: `Friday.ai`. Approved URL: leave the host blank until the session
   records it — do not type a Friday.ai host from memory.
2. **Launch the approved browser** from Studio (headed). If the launch fails,
   read the failure: it names the likely cause (browser not installed,
   executable unavailable, corporate certificate / proxy issue, automation
   disabled by policy, missing graphical desktop). Fix the named cause; do not
   disable TLS verification or browser security controls.
3. **Authenticate normally** through corporate SSO and MFA, in the browser, as
   yourself. Complete any MFA challenge in the browser. Do not paste
   credentials or MFA codes anywhere in the platform.
4. **Start an explicit recording** in Studio. Confirm the recording indicator
   is on before you do anything else.
5. **Perform one permitted AI operation:** send a safe test prompt to
   Friday.ai (for example: "Connectivity check. Reply with OK."). Do one
   operation only, and wait for Friday.ai's reply to finish.
6. **Stop recording.** Review the sanitized observations in Studio: confirm
   no `Authorization` header, cookie header, or credential value is visible
   in the captures. If anything sensitive is visible, stop and report it —
   do not save the connector.
7. **Generate the connector** from the recording. Studio infers the chat path
   and response pointer; confirm both against what you observed (the request
   that carried your prompt; the field that carried Friday.ai's reply).
   LOW-confidence fields must be confirmed explicitly.
8. **Apply the Friday.ai template** with the recorded values: the recorded
   host becomes the base URL, the recorded chat path fills
   `${RECORDED_CHAT_PATH}`, the recorded pointer fills the response pointer.
   The registry rejects the definition while any placeholder is unresolved —
   that rejection is the safety check working.
9. **Validate with safe test data:** run Studio's Validate step (read-only
   GET where the protocol allows; non-GET steps need your explicit
   authorization), or call `POST
   /api/internal-ai-connectors/templates/friday-ai/validate-recorded` with the
   recorded definition and a fixture response. Confirm the extracted text
   matches Friday.ai's reply.
10. **Activate after approval.** `markValidated` → `activate` (required
    approval first). The previous `ACTIVE` version, if any, becomes
    `SUPERSEDED`.
11. **Confirm the normalized response (scenario A):** send the same safe
    prompt from unified Chat through the Friday.ai connection and confirm the
    reply arrives as a normalized response — provider `friday`, response text,
    completion state `COMPLETED`, conversation/request ids recorded. A 401 at
    this point means re-authenticate legitimately (scenario C): sign in again
    in the browser, do not work around it.
12. **Record the live verification:** tenant (your Friday.ai account),
    date/time, the prompt used, and the normalized response received. Until
    that record exists, the pilot stays `IMPLEMENTED_AND_FIXTURE_VERIFIED`,
    never `IMPLEMENTED_AND_LIVE_VERIFIED`.

**If Friday.ai has no web UI you can record, or the recording cannot capture
a chat operation:** stop at step 6, keep the template as-is, and report the
blocker with what you observed. Do not invent a chat path or host to get past
it — the pilot stays blocked-with-reason, which is a valid Phase 1 outcome.

## Normalized AI response (§18)

Every provider answer is reported in the same shape
(`com.apiintel.chat.NormalizedAiResponse`): provider, model (when available),
conversation identifier, request identifier, response text, markdown,
structured output, citations, attachments, streaming state, completion state,
error classification, duration, and source metadata (template id + version,
execution strategy, response pointer, whether the response came from a
fixture). Text extraction reuses the existing `AiChat.response` pointer logic
(JSON pointer, plus SSE event parsing when the connection declares
`aiResponseFormat: sse`), so a template's declared pointer is the single
source of truth for where the answer lives. Failure responses carry no text,
completion state `FAILED`, and an error classification the UI can act on
(`RECONNECT_REQUIRED` → reconnect, `BAD_CONFIG` → fix config, anything else →
retry). Confidential data is never fanned out to multiple providers
automatically.

## Scenario acceptance

### Scenario A — Friday.ai integration (acceptance)

An engineer launches an approved installed browser, authenticates normally,
records a permitted AI operation, generates a connector, validates it and
receives a normalized response.

- **Fixture proof (this chunk):** `InternalAiConnectorTemplatesTest`
  — the Friday.ai template loads and validates; `validateRecorded` proves
  the request template and response pointer against a safe fixture;
  `toConnectionDefinition` proves the recorded values resolve; existing
  adapter routing proves the `browser-replay` adapter handles the pilot.
- **Live proof (still owed):** the wizard above, on the user's workstation,
  with tenant/date/evidence recorded. Until then the pilot is fixture-verified
  only.

### Scenario B — Five internal AI tools (acceptance)

An engineer configures multiple internal AI providers through supported
integration strategies without changing core Java code for every provider.

- **Fixture proof (this chunk):** all five templates load, validate, declare
  `AI_CHAT`, and resolve to executable connection definitions through the one
  registry; `existingAdapterRoutingCoversAllFiveTemplates` proves the
  existing `ChatAdapters` routing handles all five providers (template,
  openai-compatible, m365-copilot, devin, browser-replay) with no new adapter
  class; the mocked Stylus chat send proves a template connector returns a
  normalized response end to end (WireMock stub, no live provider).
- **Live proof (still owed):** one live verify + one live chat send per
  provider, each recorded with tenant/date/evidence: Stylus (template HTTP),
  Microsoft Copilot (Graph beta), GitHub Copilot (GitHub Models), Devin
  (v1 session start + poll). See "Live verification status" below.

## Live verification status

| Provider | Fixture | Live |
|---|---|---|
| Friday.ai | Template + recording validation + routing (this chunk) | NOT DONE — blocked on the user's on-workstation session (wizard above) |
| Stylus | Mocked chat send → normalized response (WireMock) | NOT DONE — no live Stylus tenant exercised |
| Microsoft Copilot | Template loads/validates; routing to `m365-copilot` | NOT DONE — needs Entra app + Copilot license + live Graph beta call |
| GitHub Copilot | Template loads/validates; routing to `openai-compatible` | NOT DONE — needs GitHub token (models:read) + live `/chat/completions` call |
| Devin | Template loads/validates; routing to `devin`; v1 pinned + D12 documented | NOT DONE — needs Devin API key + live session start + poll |

## Known limitations

- **No live provider has been exercised from this environment.** All five
  providers are fixture-verified only. Nothing in this chunk claims a live
  verification.
- **`aiBodyFormat` is dropped by the connect path** (Stylus multipart): see
  "Stylus" above. One-line field-list fix in `ConnectionService`, owned by the
  coordinator (not this chunk, to avoid editing a file the P0 chunk owns).
- **Devin v1 vs v3 (D12)** is unresolved by design — see "Devin" above.
- **Drift hash domain (D5)** is unchanged by this chunk: `saveVersion` hashes
  the schema document while `DriftMonitor` hashes live responses, and the UI
  never sends a `responseSchema`, so drift monitoring stays dormant for these
  templates until the Phase 1 drift chunk lands. Template versions still give
  you rollback-by-reactivation (re-save → validate → activate).
- **No per-call token-usage accounting** (F-18-01) and no model fallback.
  Cost limits are enforced through the existing `cost-limits` records only.
- **No UI for the template list yet.** The registry is reachable at
  `GET /api/internal-ai-connectors/templates`; a Connection Studio picker that
  lists templates is follow-up work.
- **Connection Health** marks template AI providers without a probe as
  `not_testable` (D9 family); that is honest — a saved template is not a
  verified connection until `verify()` runs against the live provider.
- The Friday.ai pilot depends on the D6 browser-replay origin behaviour; if
  the live send fails, the fix belongs to the browser-connector chunk, not to
  this template.
