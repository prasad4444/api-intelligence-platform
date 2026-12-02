# Restricted Environment Mode (§55, F-55-01)

> Status: Phase 1 first cut. The nine modes are defined and visible; four
> are backend-enforced (below). Full enforcement of the remaining five lands
> in Phase 3 with the §54 resource-permission work. Nothing in this document
> describes button-hiding: a mode refuses the operation server-side with
> HTTP 403 naming the mode.

## The nine modes

| Mode | Meaning | Enforced in Phase 1 |
|---|---|---|
| `LOCAL_ONLY` | No network access outside this machine. | No — Phase 3 |
| `INTERNAL_NETWORK_ONLY` | Only hosts on the internal / corporate network may be reached. | No — Phase 3 |
| `NO_EXTERNAL_AI` | AI provider calls go only to local providers (Ollama on localhost). | **Yes** |
| `NO_BROWSER_AUTOMATION` | No browser may be launched. | **Yes** |
| `READ_ONLY` | No state-changing API requests. | **Yes** |
| `MANUAL_APPROVAL_REQUIRED` | Every AI send goes through a human approval step. | **Yes** |
| `NO_PERSISTENT_AI_STORAGE` | AI prompts and responses are never persisted. | No — Phase 3 |
| `NO_EXTERNAL_EXPORT` | No data may be exported outside the platform. | No — Phase 3 |
| `APPROVED_CONNECTORS_ONLY` | Only connectors on the approved list may be used. | No — Phase 3 |

## Configuration

Modes are startup configuration only. Set them in `application.yml`
(`platform.policy.modes`) or with the `POLICY_MODES` environment variable
as a comma-separated list, e.g.:

```sh
POLICY_MODES=NO_EXTERNAL_AI,NO_BROWSER_AUTOMATION
```

Empty (the default) means no modes active. An unknown mode name fails
fast at startup instead of being silently ignored — a policy the operator
thought was on must never be off by typo. Modes cannot be changed through
the API: a mode that an API call could switch off would not be a policy.

## Visibility

`GET /api/policy/modes` (authenticated) returns the active modes plus the
full catalog with each mode's description and whether Phase 1 enforces it.
The Network Diagnostics page shows the same list, so the operator sees
both what is blocked and what the policy says in one place.

## Enforcement points (Phase 1)

All refusals are `PolicyViolationException` (HTTP 403) with the message
`Blocked by policy mode <MODE>: <plain-language reason>`.

| Mode | Enforcement point | Behaviour |
|---|---|---|
| `NO_BROWSER_AUTOMATION` | `StudioService.start` | Studio launch refused before any session is created. |
| `NO_BROWSER_AUTOMATION` | `DiscoveryService.start` | Discovery recording refused before any session is created. |
| `NO_BROWSER_AUTOMATION` | `ChatService.send` (`browser-replay` adapter) | Browser-backed send refused before any message is written. |
| `NO_EXTERNAL_AI` | `ChatService.send` | Refused before any context build, grant consumption, or message write. |
| `NO_EXTERNAL_AI` | `IntegrationService.chat` / `testAi` | Choke point for AI Tools sends, AI drafts, and the template chat adapter. A provider test is still a provider call. |
| `READ_ONLY` | `PolicyModeInterceptor` (`/api/**`) | Every non-GET API call refused. Safe methods (GET/HEAD/OPTIONS) pass; sign-in, sign-out, and CSRF token fetch are allowlisted so a read-only deployment can still be signed into. |
| `MANUAL_APPROVAL_REQUIRED` | `AiToolsController.send` + `IntegrationService.proposeAi` | The send goes through the pending-proposal path even for endpoints that do not set `aiRequiresApproval`. Chat sends already require a preview-then-confirm grant (`ConfirmationGrants`), so the mode is satisfied there with no code change. |

### What counts as a local AI provider

A connector is local when its `baseUrl` (falling back to `siteHost`) is a
loopback host (`localhost`, `127.0.0.1`, `::1`); with no host configured,
provider `ollama` counts as local because Ollama defaults to localhost. A
provider name alone is not enough — an Ollama behind a remote host is an
external call and is refused. An internal company AI gateway on a
non-loopback host also counts as external for now; an allowlist for
internal gateways is a Phase 3 refinement, not silently assumed here.

### READ_ONLY details

Password reset (`/api/auth/forgot-password`, `/api/auth/reset-password`)
is refused under `READ_ONLY` because changing a password is a mutation.
Admin-assisted reset remains the path while the mode is active. The
diagnostics (`GET /api/diagnostics/network`) and policy
(`GET /api/policy/modes`) endpoints are GETs and stay available.

## Degraded-mode operation (what still works)

The modes remove surfaces; they do not remove the platform:

- With `NO_EXTERNAL_AI`: local Ollama keeps working; knowledge search,
  contracts, tests, and utilities are unaffected. Anything that needs an
  external provider is refused with the reason, not hidden.
- With `NO_BROWSER_AUTOMATION`: recorded connectors, official APIs, HAR /
  cURL import, and manual handoff keep working; only live browser
  launching and recording are refused.
- With `READ_ONLY`: every read surface works; the platform is a viewer.
- With `MANUAL_APPROVAL_REQUIRED`: nothing is refused outright — every AI
  send waits for a human instead. Note that proposing requires role
  `ADMIN`, `DEVELOPER`, or `TESTER`; a `REVIEWER` send under this mode is
  refused at the proposal step.

## What is NOT enforced yet (Phase 3)

`LOCAL_ONLY`, `INTERNAL_NETWORK_ONLY`, `NO_PERSISTENT_AI_STORAGE`,
`NO_EXTERNAL_EXPORT`, and `APPROVED_CONNECTORS_ONLY` are defined in
`PolicyMode` and visible via `GET /api/policy/modes` with
`"enforced": false`, but no code path checks them yet. Phase 3 enforces
them together with the §54 resource-level permissions; until then, do not
rely on them — the endpoint says so explicitly.

## Verification

- `PolicyServiceTest` — parsing, locality rules, every `require*` refusal.
- `PolicyModeInterceptorTest` — READ_ONLY allow/deny matrix.
- `PolicyControllerTest` — modes payload.
- `StudioServicePolicyTest` / `DiscoveryServicePolicyTest` — browser
  automation refused before collaborators are touched.
- `IntegrationServicePolicyTest` — `chat` / `testAi` refusals, local
  provider passes the gate, policy-forced proposals.
- `ChatServicePolicyTest` — chat sends refused before any message is
  written; local provider passes the gate.
- `AiToolsControllerPolicyTest` — manual-approval mode routes the send to
  a pending proposal instead of executing it.

Backend tests are not runnable in this environment (no Java/Maven here);
`mvn verify` on the user's machine is required before merge.
