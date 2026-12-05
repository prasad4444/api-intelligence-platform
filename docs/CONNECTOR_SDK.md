# Connector SDK — declarative connectors

**Status:** Phase 1, chunk 4. This document is NEW in this chunk — no
`docs/CONNECTOR_SDK.md` existed at `main` @ `adc69206`. It is the §65 target
doc for the declarative connector system.
**Prompt refs:** §§10, 13, 17, 18, 53, 62.

This SDK describes how to add an internal application or AI provider to the
platform **without modifying core Java code**, by writing a declarative
connector definition. It covers the schema, the template registry, validation,
versioning, drift, and testing. It does not cover writing a new Java adapter —
that is the last resort, not the default.

## The rule

> If a declarative configuration is sufficient, do not write Java. A new
> provider is a new JSON template (plus its recording and credentials), never
> a new adapter class, unless the provider's protocol cannot be expressed in
> the schema below. When Java is unavoidable, the change is one adapter plus
> one routing case in `ChatAdapters` — never a second registry, vault,
> approval engine, or scheduler.

## The declarative schema (prompt §13, extended)

A connector template is a JSON document. The conceptual schema from the
prompt, with the fields this platform actually enforces:

```json
{
  "id": "internal-ai-provider",
  "name": "Internal AI Provider",
  "version": "1.0.0",
  "category": "AI_PROVIDER",
  "provider": "internal-ai-provider",
  "status": "TEMPLATE",
  "capabilities": ["AI_CHAT"],
  "execution": {
    "strategy": "BROWSER_UI",
    "requiresCorporateNetwork": true,
    "requiresInteractiveLogin": true,
    "backgroundExecutionSupported": false,
    "multiTurn": true,
    "supportsStreaming": false
  },
  "authentication": {
    "type": "ENTERPRISE_SSO",
    "owner": "CURRENT_USER",
    "expirationAction": "REQUEST_REAUTHENTICATION",
    "interactiveAuthRequired": true,
    "mfaRequired": false
  },
  "operations": [
    {
      "id": "chat",
      "capability": "AI_CHAT",
      "method": "POST",
      "input": { "prompt": { "type": "string", "required": true, "maxLength": 20000 } },
      "output": { "format": "NORMALIZED_AI_RESPONSE" },
      "approvalRequired": true
    }
  ],
  "security": {
    "approvedHosts": ["${INTERNAL_AI_HOST}"],
    "redactSensitiveFields": true,
    "approvalRequired": true,
    "dataClassification": "INTERNAL",
    "allowedData": ["engineering prompts"],
    "forbiddenData": ["credentials", "session cookies", "MFA codes"]
  },
  "network": { "requiredNetwork": "CORPORATE", "allowedHosts": ["${INTERNAL_AI_HOST}"] },
  "policies": {
    "retry": { "maxAttempts": 2, "backoff": "exponential" },
    "timeoutMs": 30000,
    "approvalRequired": true,
    "rateLimit": { "maxConcurrentSendsPerConversation": 1 }
  },
  "requiredPermissions": ["An approved account for the engineer"],
  "connection": {
    "provider": "internal-ai-provider",
    "authType": "NONE",
    "aiChatEnabled": true,
    "aiMethod": "POST",
    "chatPath": "${RECORDED_CHAT_PATH}",
    "aiResponseFormat": "json",
    "aiResponsePointer": "",
    "aiRequestTemplate": { "message": "{{prompt}}" },
    "aiRequiresApproval": true,
    "replayMode": "browser"
  },
  "verification": {
    "strategy": "RECORDING",
    "fixtureResponse": { "answer": "fixture" },
    "expectedText": "fixture",
    "steps": ["Record", "Generate", "Validate with safe test data", "Activate after approval"]
  }
}
```

### Field rules (enforced by `InternalAiConnectorTemplates.validate`)

- `id`: lowercase letters, digits, hyphens. `version`: semver `x.y.z`.
  `category`: `AI_PROVIDER` for AI tools.
- `capabilities`: non-empty array, must include `AI_CHAT`.
- `execution.strategy`: one of `BROWSER_UI`, `OFFICIAL_API`,
  `TEMPLATE_HTTP`, `MANUAL_HANDOFF`. `requiresCorporateNetwork` and
  `requiresInteractiveLogin` are mandatory booleans.
- `authentication.type`: one of `ENTERPRISE_SSO`, `OAUTH2_CLIENT`,
  `API_KEY`, `BEARER_TOKEN`, `NONE`. `owner` must be `CURRENT_USER`
  (scenario D: a second engineer imports the template and establishes their
  own session — credentials are never shared through a template).
  `expirationAction`: `REQUEST_REAUTHENTICATION` (default), `REFRESH_TOKEN`,
  or `FAIL_CLOSED`.
- `operations`: non-empty. Every operation has an `id`, a `capability`, a
  string `prompt` (or `sessionId`) input, and output format
  `NORMALIZED_AI_RESPONSE`. Multiple operations, multi-step workflows, and
  response transformations are supported through `connection.steps[]`
  (`{method, path, template?|body?, capture?: {name: json-pointer}}` with
  `{{prompt}}`, `{{conversationId}}`, `{{name}}` substitution).
- `security.approvedHosts`: non-empty. Entries must be configurable
  placeholders (`${..._HOST}`) or one of the public provider hosts already
  used by existing adapters (`graph.microsoft.com`, `models.github.ai`,
  `api.devin.ai`). `redactSensitiveFields` must be `true`.
- `policies.timeoutMs`: 1000–300000. `policies.retry.maxAttempts`: 0–5.
- `connection.provider` must equal the template `provider`.
- **No secrets, no real internal hosts, anywhere in the document.** The
  validator scans every string value and rejects credential assignments
  (`password: …`, `api_key= …`, bearer tokens), URLs with userinfo, and any
  concrete host that is not a public provider host. A template that fails
  validation cannot load.
- **Template-path providers** (`connection.aiChatEnabled: true`) must pass
  `AiChat.request` at validation time: the request template must be a JSON
  object (≤ 32,000 chars) containing `{{prompt}}`, must not contain
  credential-named fields, and the chat path must not carry credential-named
  query parameters.

### The `connection` block — what the platform executes

The `connection` block is the declarative connector definition the platform
runs. Its fields are the ones `ConnectionService` accepts on a connection
row: `provider`, `baseUrl` (set at apply time, never in the template),
`authType`, `chatPath`, `aiChatEnabled`, `aiMethod`, `aiProbePath`,
`aiResponseFormat`, `aiResponsePointer`, `aiRequiresApproval`,
`aiRequestTemplate`, `aiBodyFormat`, `steps`, `replayMode`, `model`,
`pollIntervalMs`, `maxPolls`, `copilotStream`, `organizationId`,
`workspaceId`. Notes for humans go in a `notes` field — it is stripped from
the executable definition at apply time.

Execution routing (existing, unchanged by this chunk):

| Connection shape | Adapter |
|---|---|
| `replayMode: browser` | `browser-replay` |
| `steps[]` present | `multi-step` |
| provider `github-copilot` | `openai-compatible` |
| provider `copilot` | `m365-copilot` |
| provider `devin` | `devin` |
| anything else | `template` (`TemplateChatAdapter` + `AiChat`) |

`aiRequestTemplate` is the JSON body with `{{prompt}}` in the field that
receives the message; `aiResponsePointer` is the JSON pointer to the answer
(empty = the whole response); `aiResponseFormat: sse` switches on SSE parsing.
Custom headers must be `{{vault:reference}}` values
(`AiEndpointSettings`); `Authorization` / `Cookie` / `Host` and other
transport headers are blocked as custom headers. Only `GET`/`POST` are
allowed for AI Tools; other methods go through the approval queue.

## The template registry

- **Location:** `src/main/resources/internal-ai-templates/*.json` (one file
  per provider), loaded by
  `com.apiintel.connectors.InternalAiConnectorTemplates`.
- **API:**
  - `all()` / `get(id)` / `summaries()` — load (and validate) templates.
  - `validate(template)` — structural + secret validation; throws
    `IllegalArgumentException` naming the problem.
  - `toConnectionDefinition(id, baseUrl, recorded)` — resolve a template
    into an executable connection definition. Refuses unresolved `${...}`
    placeholders (by name), malformed base URLs, URLs carrying credentials /
    query strings / fragments, and non-HTTPS base URLs except loopback
    fixtures. Recorded overrides may only touch recording-derived fields
    (chat path, response pointer, request template, steps, method, body
    format, probe path, approval flag, name, model, poll intervals) — a
    recording can never change the provider, auth type, or base URL.
  - `validateRecorded(id, baseUrl, recorded, fixtureResponse, safePrompt)`
    — the recording validation path: resolve the template, prove the request
    template and response pointer against a safe fixture response, return the
    extracted text. Never calls the live provider. Adapter-routed providers
    (Copilot / GitHub Copilot / Devin) validate through the live provider
    verify probe instead.
- **HTTP:** `GET /api/internal-ai-connectors/templates`,
  `GET /api/internal-ai-connectors/templates/{id}`, and
  `POST /api/internal-ai-connectors/templates/{id}/validate-recorded`
  (`InternalAiConnectorController`). The controller creates nothing and stores
  nothing — applying a template is the existing connect flow, and activation
  is the existing Studio flow.

## Adding a new provider (no Java)

1. Record the provider's operation (Connection Studio) or import its cURL /
   HAR, and decide the strategy: official API, template HTTP, browser UI, or
   manual handoff.
2. Copy the nearest existing template, change `id` / `name` / `provider` /
   `connection`, and set `approvedHosts` to a `${..._HOST}` placeholder.
   Never paste a real host, endpoint, or credential into the file.
3. Add the id to `InternalAiConnectorTemplates.IDS` (one line — the only Java
   touched by a new provider) and a test in
   `InternalAiConnectorTemplatesTest` proving it loads, validates, declares
   `AI_CHAT`, and resolves to a definition.
4. Add a fixture response to the template's `verification` block and a
   `validateRecorded` test proving the pointer selects the expected text.
5. Document the provider in `docs/INTERNAL_AI_CONNECTORS.md` (setup, auth,
   known limits, live-verification status) and update the scenario-B table.
6. Get the live verification done on the workstation / tenant and record it
   with tenant/date/evidence. Until then the provider is fixture-verified
   only — say so.

## When Java IS needed

- The provider's protocol cannot be expressed as a request template + pointer
  + steps (e.g. it needs a multi-call session lifecycle like Devin's
  start/poll, or SSE with conversation state like M365 Copilot). Then write
  one `ChatAdapter`, one routing case in `ChatAdapters`, and WireMock tests
  for the adapter. The template still describes the provider; the adapter is
  the execution detail.
- A brand-new auth mechanism (not `NONE` / `BEARER` / `BASIC` /
  `AUTHORIZATION` / `JIRA_TOKEN` / `API_KEY` / `OAUTH2_CLIENT` / `WINDOWS`).
  That is a security decision — raise it with the coordinator first (§69).

## Versions, rollback, drift

- Connector versions are the existing `ConnectorService` mechanism:
  `POST /api/connectors/{id}/versions` saves a `DRAFT` (with a `schemaHash`),
  `POST /api/connectors/versions/{v}/validate` marks it `VALIDATED`,
  `POST /api/connectors/versions/{v}/activate` activates it and supersedes
  the previous `ACTIVE` version; activation propagates the config onto the
  connection for drift checks. Template changes are new versions — bump the
  template `version` and record the change in the template's `notes`.
- **Rollback:** re-activate a prior version. Note the current gap (D7):
  `activate()` requires `VALIDATED`, so a `SUPERSEDED` version cannot be
  re-activated directly — re-save its config as a new version, mark it
  validated, and activate it. One-click re-activation is Phase 1 drift-chunk
  work, not this chunk's.
- **Drift (D5, unchanged by this chunk):** `DriftMonitor` hashes the shape
  of live responses and compares it with the stored `schemaHash`; on mismatch
  it marks the connector `DEGRADED`. The stored hash is currently derived
  from the schema document by `saveVersion`, while the monitor hashes live
  responses, and the UI never sends a `responseSchema` — so drift monitoring
  is effectively dormant until the Phase 1 drift chunk defines one hash
  domain (sample response) and wires the UI to send it. Template authors:
  keep a `verification.fixtureResponse` in the template so the drift chunk
  has a sample response to hash.

## Normalized responses

All provider answers are reported as a normalized response (§18,
`com.apiintel.chat.NormalizedAiResponse`): provider, model, conversation id,
request id, text, markdown, structured output, citations, attachments,
streaming state, completion state, error classification, duration, source
metadata. Text extraction reuses `AiChat.response`, so the template's declared
pointer is the single source of truth. Failure responses carry no text,
completion `FAILED`, and a classification (`RECONNECT_REQUIRED`,
`BAD_CONFIG`, `PROVIDER_ERROR`, `UPSTREAM_<status>`).

## Testing

- `InternalAiConnectorTemplatesTest` is the fixture suite for this SDK:
  all templates load and validate; every template declares `AI_CHAT` and the
  required shape; no template contains secrets or real internal hosts;
  tampered templates fail validation; placeholders must resolve before
  apply; recordings cannot override provider/auth/base URL; recorded
  credential smuggling is rejected; a mocked (WireMock) chat send through the
  Stylus template returns a normalized response; existing adapter routing
  covers all five providers.
- Run with `mvn verify` (backend gate, 80% line coverage). These tests are
  **unrun in this environment** (no Java/Maven here) — the first green run is
  a user-side step before merge, like every other Phase 1 chunk.
- Never claim live verification from a fixture test. Live verification is a
  separate record (tenant/date/evidence) in
  `docs/INTERNAL_AI_CONNECTORS.md`.

## Security rules (non-negotiable)

- Never persist raw session cookies, passwords, MFA codes, or tokens in
  captures, HAR files, connectors, or logs (D2/D4). Captures are sanitized
  before storage; inferred templates are scrubbed before `validate()` saves
  them.
- Never bypass enterprise auth / MFA / network / data-handling policies, and
  never silently fall back to an unauthorized strategy. A 403 stops the
  operation.
- Never auto-approve a host — private-host approval is a separate admin-only
  audited action (F-SEC-01).
- Never disable TLS verification to make a corporate-network call work.
- Credentials live in the Vault under scoped secret references, per owner,
  per connection. Templates contain no credentials and no credential
  references to real secrets.
- Approvals: `aiRequiresApproval` on any operation that can mutate provider
  state (Devin session start, multi-step non-GET steps). Chat-only reads stay
  approval-free.
