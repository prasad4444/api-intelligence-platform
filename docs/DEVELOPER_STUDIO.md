# Developer Studio — Unified Story Lifecycle

Developer Studio is a story-centric workspace that takes one work item from
intake to production observation without losing context between tools. Jira,
GitHub, Swagger/OpenAPI, Postman, Stylus, Devin, Copilot, JUnit, BDD,
Jenkins/Azure, and Splunk remain the systems of record for their own domains;
Developer Studio is the orchestrator, the state machine, and the audit trail
that binds them together around a single story.

> **Honesty note up front:** this document describes the intended
> architecture and the state that is actually verified. See
> [Verified vs. not verified](#verified-vs-not-verified) and
> `docs/DEVELOPER_STUDIO_STATUS.md`. Nothing in this document should be read
> as a claim that a live connector, a build, or a deployment has been
> exercised unless that section says so explicitly.

---

## 1. Architecture

### 1.1 Principles

1. **Story-centric.** Every run, step, approval, artifact, deployment, and
   audit entry hangs off a story (`ds_stories`). Tools come and go; the story
   is the durable unit of work, traceability, and reporting. A story may map
   to one primary component and, where needed, secondary components.
2. **Modular monolith.** One deployable application, internally split into
   modules with explicit boundaries (see §1.3). No microservices until a
   module has an independent scaling, ownership, or release-cadence need that
   a module boundary cannot satisfy. This keeps local development, testing,
   and the MongoDB-backed developer profile simple.
3. **State machine, not free-form status strings.** Story, run, and step
   lifecycles are explicit state machines (§1.4). Illegal transitions are
   rejected in the domain layer, not merely hidden in the UI.
4. **Approval binding.** An approval is bound to the exact thing approved —
   artifact hash, commit SHA, contract version, and run/step identity — not
   to a vague "looks good" (§1.5). If the bound content changes, the approval
   is stale and must be re-earned.
5. **Connector capability framework.** Every external tool is integrated
   through a declared capability with a preferred mode and fallbacks:
   API-first, then browser-assisted, then manual (§1.6).
6. **Never bypass MFA, SSO, or cookies.** Developer Studio never circumvents
   multi-factor authentication, single sign-on, session cookies, CAPTCHAs, or
   any other access control of a connected system. Browser-assisted flows run
   in the user's own authenticated session, with the user present for any
   sign-in challenge. Connector credentials are saved only as AES-256-GCM
   encrypted fields in the MongoDB `ds_connections` collection (§7), never
   pasted into stories, artifacts, or logs, and never returned by any API.
7. **Representation honesty.** Verified, unverified, pending, failed, and
   manual states must look different in the UI and in reports. An unconfirmed
   connector result never renders as confirmed.
8. **No fake integrations.** A connector that has not been exercised against
   the real system with real credentials is labelled *not verified*, however
   complete its code looks.

### 1.2 System context

```text
                        ┌────────────────────────────────────────────┐
   Developer / Lead ───▶│              Developer Studio               │
   Reviewer / Approver  │  UI ── API ── Domain (state machines)       │
   Auditor (read-only)  │        │        │                           │
                        │        │        ├─ Component registry       │
                        │        │        ├─ Run / step engine        │
                        │        │        ├─ Approval binding         │
                        │        │        ├─ Artifact store (refs)    │
                        │        │        └─ Audit log                │
                        │        └─ Connector capability framework    │
                        └───────┬────────────────────────────────────┘
                                │ API-first / browser-assisted / manual
        ┌──────────────┬────────┼────────┬──────────────┬──────────────┐
        ▼              ▼        ▼        ▼              ▼              ▼
      Jira          GitHub   Swagger  Postman        Stylus       Devin /
     (stories)     (code/PR) (contract)(API tests)   (UI/CSS)     Copilot
                                                              (implementation)
        ┌──────────────┬────────┬──────────────┐
        ▼              ▼        ▼              ▼
      JUnit           BDD   Jenkins/Azure    Splunk
    (unit tests)  (acceptance)(CI/deploy)  (observability)
```

Persistence is MongoDB only (see §7). Every Developer Studio entity —
components, stories, runs, steps, approvals, artifacts, deployments, audit
entries, and connection credentials — is a document in a `ds_*` collection,
accessed through Spring Data `MongoTemplate`. IDs are UUID strings stored as
`_id` and timestamps are ISO-8601 UTC strings. There is no relational schema
and no separate credential service for Developer Studio: connector
credentials live as encrypted fields in MongoDB (§7).

### 1.3 Modules (modular monolith)

| Module | Responsibility | Must not |
| --- | --- | --- |
| `stories` | Story intake, acceptance criteria, story state machine | Talk to external tools directly |
| `components` | Component registry: repos, services, owners, defaults | Store secrets in component config |
| `runs` | Run/step engine, 12-step pipeline orchestration, retries | Skip a gated step without an approval record |
| `approvals` | Approval requests, binding hashes, expiry, decisions | Approve content that changed after the request |
| `artifacts` | Artifact references (PRs, reports, contracts, logs), content hashes | Inline large binaries in the database |
| `deployments` | Environment promotion records, rollback references | Deploy without a green, bound CI result |
| `connectors` | Capability declarations and adapters per tool (§1.6, §5) | Bypass MFA/SSO/cookies; invent results on failure |
| `audit` | Append-only audit entries for every state change and decision | Allow update/delete of audit rows via the API |
| `identity` | Authentication, RBAC, session handling (§4) | Roll its own password store if SSO is available |
| `ui` | Navigation and screens (§3) | Enforce business rules that the API does not |

Module boundaries are enforced by package structure and by depending on
published in-process interfaces/events, not on another module's collections.
Cross-module reads go through the owning module's service.

### 1.4 State machines

**Story**

```text
DRAFT ──▶ READY ──▶ IN_PROGRESS ──▶ IN_REVIEW ──▶ APPROVED ──▶ DEPLOYING
  │          │            │              │            │            │
  └──────────┴────────────┴──────────────┴────────────┴──▶ BLOCKED ┘
                                                                 │
                              DEPLOYING ──▶ OBSERVING ──▶ DONE   │
                              DEPLOYING ──▶ FAILED ──▶ IN_PROGRESS (retry)
                              any non-terminal ──▶ CANCELLED
```

**Run** (one execution of the pipeline for a story; a story may have many runs)

```text
PENDING ──▶ RUNNING ──▶ WAITING_APPROVAL ──▶ RUNNING ──▶ SUCCEEDED
               │               │                            │
               │               └──▶ REJECTED                └──▶ (story advances)
               ├──▶ FAILED ──▶ PENDING (new run or retry of failed step)
               └──▶ CANCELLED
```

**Step** (one of the 12 pipeline steps within a run)

```text
PENDING ──▶ RUNNING ──▶ PASSED
               ├──▶ FAILED ──▶ PENDING (retry, new attempt recorded)
               ├──▶ WAITING_APPROVAL ──▶ PASSED / REJECTED
               ├──▶ SKIPPED (only where the step definition allows it,
               │             with a recorded reason and approver)
               └──▶ MANUAL (connector unavailable; human performs the
                            work and attaches evidence as an artifact)
```

Rules:

- Transitions are validated server-side; the UI only offers legal next actions.
- Every transition writes a `ds_audit` document (actor, action, entity, timestamp).
- `BLOCKED`, `FAILED`, and `REJECTED` always carry a human-readable reason.
- A step may not enter `PASSED` from `WAITING_APPROVAL` without a matching,
  unexpired, correctly bound approval (§1.5).
- Retries create a new attempt; they never rewrite the failed attempt's record.

### 1.5 Approval binding

An approval record (`ds_approvals`) binds together:

- `run_id`, `step_id`, and `story_id` — *where* the approval applies;
- `approval_type` — e.g. `DESIGN`, `CONTRACT`, `CODE_REVIEW`, `DEPLOY_PROD`;
- `bound_hash` — SHA-256 (or the source system's equivalent) of the exact
  artifact, diff, contract, or plan being approved;
- `bound_version` — commit SHA, contract version, build number, or other
  human-meaningful version string;
- `requested_by`, `approved_by`, `decision`, `reason`, `expires_at`,
  `decided_at`.

Consequences:

- If the artifact changes after approval (new commit, edited contract,
  regenerated plan), its hash no longer matches `bound_hash`; the approval is
  stale, the step returns to `WAITING_APPROVAL`, and a fresh approval is
  required. The stale approval is kept for audit, never deleted.
- Approvals expire (`expires_at`). An expired approval cannot gate a step.
- Self-approval is prohibited for gated types (at minimum `CODE_REVIEW` and
  `DEPLOY_PROD`): `approved_by` must differ from `requested_by`.
- Rejection requires a `reason`; the reason is shown on the story timeline.

### 1.6 Connector capability framework

Each connector declares capabilities, not just endpoints. A capability is a
unit of work the pipeline needs, e.g. `jira.fetch_story`,
`github.open_pull_request`, `postman.run_collection`,
`splunk.query_errors`. Every capability declares:

| Field | Meaning |
| --- | --- |
| `capability` | Stable identifier, e.g. `github.open_pull_request` |
| `mode` | `API`, `BROWSER_ASSISTED`, or `MANUAL` (preferred first, fallbacks after) |
| `required_credentials` | Connection ids whose credentials are stored encrypted in MongoDB `ds_connections` — never the secret values |
| `idempotency` | How a retry avoids duplicate side effects (key, lookup-before-create, or "not idempotent — ask first") |
| `evidence` | What artifact is recorded on success (URL, ID, report, screenshot reference) |
| `failure_behaviour` | Retry, fall back to next mode, mark step `MANUAL`, or fail the step |

Mode rules:

1. **API-first.** If the tool offers a supported API, use it, with least-privilege
   tokens/scopes, respecting rate limits (a 429 or an automation block is a
   hard stop for that provider in that run — record it, do not hammer).
2. **Browser-assisted.** Only where no suitable API exists or the API cannot
   complete the task. The flow runs in the user's own browser session; the
   user performs sign-in, MFA, SSO, and any CAPTCHA themselves.
   Developer Studio never extracts, replays, or bypasses session cookies,
   never automates around MFA/SSO, and never stores browser credentials.
3. **Manual.** The step is presented as a checklist with deep links; the human
   does the work in the tool and attaches evidence (link, ID, or file) which
   is recorded as an artifact before the step can pass.

A capability whose preferred mode is unconfigured degrades to its fallback
and the UI says so plainly ("Jira API not configured — manual mode"). It
never silently pretends the API call happened.

---

## 2. The 12-step pipeline

One run executes these steps in order. Gated steps (🔒) require a bound
approval (§1.5) before the run proceeds.

| # | Step (`step_key`) | Purpose | Primary tools | Gate / exit criteria |
| --- | --- | --- | --- | --- |
| 1 | `INTAKE` | Create/import the story; capture title, description, source link | Jira (import) or manual entry | Story exists with a component assigned |
| 2 | `CLARIFY` | Acceptance criteria, scope, non-goals, open questions resolved | Jira, manual | 🔒 `ACCEPTANCE` approval; criteria are testable |
| 3 | `CONTRACT` | API/design contract: OpenAPI changes, data model, UI sketch | Swagger/OpenAPI, Stylus (UI/CSS) | 🔒 `DESIGN`/`CONTRACT` approval bound to contract hash |
| 4 | `PLAN` | Implementation plan: components touched, tasks, risks, test strategy | Manual / Devin / Copilot assist | Plan artifact recorded; estimate noted |
| 5 | `BRANCH` | Create feature branch and workspace from the component's default branch | GitHub | Branch name recorded; base commit SHA bound |
| 6 | `IMPLEMENT` | Write the code (human, Devin, Copilot, or a mix) | Devin, Copilot, GitHub | Commits pushed; diff artifact linked |
| 7 | `UNIT_TEST` | Unit tests written and passing | JUnit | Test report artifact; coverage noted, failures = step failed |
| 8 | `BDD` | Acceptance/BDD scenarios from step 2 criteria, executed | BDD (e.g. Cucumber), Postman for API scenarios | Scenario report artifact; every criterion mapped or explicitly waived |
| 9 | `REVIEW` | Pull request opened, reviewed, checks green | GitHub | 🔒 `CODE_REVIEW` approval bound to head commit SHA |
| 10 | `CI_BUILD` | CI build, packaging, artifact versioning | Jenkins or Azure DevOps | Build artifact + version recorded; build bound to reviewed SHA |
| 11 | `DEPLOY` | Promote to target environment(s), smoke checks | Jenkins/Azure, Postman smoke collection | 🔒 `DEPLOY_*` approval per environment (prod always gated); deployment record + rollback ref |
| 12 | `OBSERVE_CLOSE` | Watch logs/metrics, confirm no regression, close the story | Splunk, Jira | Observation window noted; Jira transitioned; story `DONE` or reopened with reason |

Notes:

- Steps 7–8 may iterate with step 6; each iteration is a new attempt, and
  step 9's approval binds to the final head SHA only.
- A story that needs no API change marks step 3 `SKIPPED` with reason and
  approver; likewise a docs-only change may skip 7–8 under the same rule.
  Skipping is a recorded decision, never a silent omission.
- Any step can fall back to `MANUAL` mode per §1.6; the evidence requirement
  does not change.

---

## 3. Component registry

The registry (`ds_components`) is the catalogue of things stories can change.
A component is a service, library, UI app, or infrastructure unit with a
known repository, owner, and defaults, so a run never has to guess where code
lives or which branch to start from.

### 3.1 Example

```yaml
# Illustrative example — values are placeholders, not real systems.
components:
  - id: "cmp_orders_api"            # string id (_id), stable, never reused
    name: "orders-api"
    component_type: "SERVICE"       # SERVICE | LIBRARY | UI | INFRA | OTHER
    description: "Order capture and fulfilment API"
    repo_url: "https://github.com/example-org/orders-api"
    default_branch: "main"
    owner: "orders-team"
    status: "ACTIVE"                # ACTIVE | DEPRECATED | ARCHIVED
    config:
      jira_project: "ORD"
      openapi_path: "api/openapi.yaml"
      postman_collection_id: "00000000-0000-0000-0000-000000000000"
      ci:
        provider: "jenkins"         # jenkins | azure
        job: "orders-api/main"
      deploy:
        environments: ["dev", "staging", "prod"]
      observability:
        splunk_index: "orders"
        splunk_service: "orders-api"
      test:
        unit: "junit"
        bdd: "cucumber"
```

Rules:

- Component configuration holds non-secret configuration only. Credentials
  are never embedded in it; they are saved separately as encrypted fields in
  the MongoDB `ds_connections` collection (§7).
- Archiving a component does not delete its stories, runs, or audit history.
- Registry changes are audited like any other state change.

---

## 4. UI navigation — unified workspace + individual tool studios

Developer Studio has two ways in, sharing the same MongoDB data, connectors,
approvals and audit. The **unified Story Workspace** runs one story through
the 12-step pipeline. Each **individual tool studio** is also usable on its
own, without a story; linking a story/run is optional and simply attaches
the tool run to that story's evidence.

```text
Developer Studio
├── Unified Story Workspace
│   ├── Overview         Counts, selected-run progress, tool directory
│   ├── My Work          Stories, acceptance criteria, start pipeline run
│   └── Pipelines        12-step run view, transitions, evidence
├── Plan
│   └── Jira Studio      Story lookup/analysis, acceptance criteria, missing info
├── Build
│   ├── Swagger Studio   Contract view, diff, breaking-change detection
│   ├── Postman Studio   Collection merge preview preserving auth/scripts
│   ├── Stylus Studio    Context package, implementation plan/prompt
│   ├── Devin/Copilot    Coding-agent prompt + approval gate (honest
│   │                    unconfigured state; no fake live agent call)
│   └── GitHub Studio    Component/repo, branch resolution, PR title/target,
│                        never auto-merge
├── Verify
│   ├── JUnit Studio     Repo-native test plan/command/results recording
│   └── BDD Studio       Feature/step reuse in the separate BDD repo
├── Operate
│   ├── Deployment       Environment/version, evidence VERIFIED /
│   │                    USER_CONFIRMED / UNVERIFIED (never conflated)
│   └── Splunk Studio    Baseline comparison, new error signatures
└── System
    ├── Connections      Each connector separate: capability, configured
    │                    status, setup guidance; credentials encrypted in
    │                    MongoDB `ds_connections`, no vault, secrets never
    │                    collected in the browser or returned by any API
    ├── Approvals        Fingerprint-bound approval inbox
    └── Admin            Component registry
```

Every individual studio page shows, in one shell: purpose, inputs,
outputs/artifacts, approvals needed, live connection status (unconfigured
is labelled honestly — no live call is claimed), an optional story/run
link, and recent runs of that tool. Tool executions are recorded in
MongoDB `ds_tool_runs` with summary + SHA-256 input/output hashes only
(raw input/output and secrets are never stored), and audited. The tool
catalog is served by `GET /api/developer-studio/tools`
(`ToolRegistry`); standalone runs can be recorded with
`POST /api/developer-studio/tools/{toolId}/runs`, and deployments can be
recorded without a pipeline run via
`POST /api/developer-studio/tools/deployment/record`.

UI rules:

- The story detail page always answers, at a glance: *where are we, what is
  blocking, who acts next, and what evidence exists?*
- Connector mode and verification state are visible wherever a result is
  shown (API / browser-assisted / manual; verified / not verified).
- Approval screens show the bound hash/version and a diff/link to the exact
  content being approved — never just a title.
- Destructive or gated actions require confirmation naming the exact target.
- An individual studio must never present a manual/unconfigured step as a
  completed live integration.

---

## 5. Security, RBAC, and audit

### 5.1 Authentication

- Prefer organisational SSO (OIDC/SAML) where available. Developer Studio
  never collects or replays credentials for connected tools (§1.6).
- Connector credentials are stored only as AES-256-GCM encrypted fields
  (ciphertext + IV + salt) in the MongoDB `ds_connections` collection,
  encrypted with the key from `developer-studio.encryption-key` /
  `DEVELOPER_STUDIO_ENCRYPTION_KEY` (§7). They are least-privilege per
  capability and rotatable by re-saving. Saving fails closed when no valid
  encryption key is configured. Secret values never appear in stories,
  artifacts, audit details, logs, error messages, or API responses.
- Sessions expire; gated approvals (`DEPLOY_PROD`) may require step-up
  authentication where the identity provider supports it.

### 5.2 RBAC

| Role | Can | Cannot |
| --- | --- | --- |
| `VIEWER` | Read stories, runs, components, deployments | Change state, approve |
| `DEVELOPER` | Create/edit stories, start runs, execute steps, request approvals | Approve own gated work, manage connectors/roles |
| `REVIEWER` | Everything `DEVELOPER` can, plus approve `ACCEPTANCE`/`DESIGN`/`CONTRACT`/`CODE_REVIEW` | Approve own requests; deploy to prod |
| `RELEASER` | Approve `DEPLOY_*`, execute/rollback deployments | Approve own deploy request |
| `ADMIN` | Manage components, connectors, roles, settings | Bypass approval binding or edit audit history |
| `AUDITOR` | Read everything including audit log and approval history | Any write |

- Authorisation is enforced in the API/domain layer; hiding a button is not
  a control.
- Role grants and connector configuration changes are audited.

### 5.3 Audit

`ds_audit` is append-only. Every state transition, approval decision,
connector invocation (capability, mode, target, outcome — never secret
values), deployment, and administrative change writes one document with
actor, action, entity type/id, optional run/story linkage, a details
payload, and a UTC timestamp. Audit documents are never updated or deleted
through the application; retention/archival is an operations policy decision
recorded outside the app.

### 5.4 Other security rules

- Input from connectors (Jira text, PR titles, log lines) is untrusted data:
  render escaped, never execute, never treat as instructions to the system.
- Outbound connector calls are allow-listed per connector configuration;
  no arbitrary URL fetching from story content.
- Rate-limit and automation-block responses from a provider stop further
  calls to that provider for the run and are surfaced, not retried blindly.

---

## 6. Connector setup

Preferred mode is API-first wherever a supported API exists (§1.6).
"Credentials needed" names what must be saved (encrypted in the MongoDB
`ds_connections` collection, §7) before the preferred mode can be used;
until then the capability runs in its fallback mode and is labelled not
verified.

| Tool | Used for (steps) | Preferred | Fallback | Credentials needed (saved encrypted in MongoDB `ds_connections`) |
| --- | --- | --- | --- | --- |
| Jira | Story import/sync, close-out (1, 2, 12) | REST API: fetch issue, transition, comment with run link | Browser-assisted issue view; manual: paste issue key/URL, attach evidence | Jira base URL + API token (or OAuth app) with browse/transition/comment on the project; service account preferred |
| GitHub | Branches, commits, PRs, reviews, checks (5, 6, 9) | REST/GraphQL API via GitHub App or fine-grained PAT scoped to the component repos | Browser-assisted PR review; manual: paste PR URL + head SHA | GitHub App installation (preferred) or fine-grained PAT: contents + pull requests + checks, per-repo least privilege |
| Swagger / OpenAPI | Contract authoring/validation, diff (3) | Local OpenAPI files in repo + validator; SwaggerHub API if used | Browser-assisted Swagger UI/Editor; manual: attach contract file + hash | None for in-repo files; SwaggerHub API key if SwaggerHub is the contract home |
| Postman | API scenario/smoke collections (8, 11) | Postman API + collection runs (Newman/CI runner) | Browser-assisted Postman web run; manual: attach run report | Postman API key; collection/environment IDs per component (config, not secret) |
| Stylus | UI/CSS work for web components (3, 6) | No general API assumed: treat as browser-assisted by design | Manual: attach stylesheet diff/screenshots as artifacts | None in Developer Studio; user signs in themselves if the Stylus surface requires it — never bypassed |
| Devin | Delegated implementation sessions (4, 6) | Devin API/session integration if available on the plan | Browser-assisted session handoff; manual: paste session link + resulting PR | Devin API key / workspace access if API mode is used; repo access granted to Devin separately |
| Copilot | In-IDE implementation assist (4, 6) | No server API assumed: human-in-the-loop in the IDE | Manual: developer records that Copilot assisted; evidence is the resulting diff/PR | None in Developer Studio; Copilot licence is per-developer in their IDE/GitHub account |
| JUnit | Unit test execution and reports (7) | Local/CI test run producing JUnit XML reports, ingested as artifacts | Manual: attach report file + command run | None (runs in the component's build environment) |
| BDD | Acceptance scenarios (8) | BDD runner (e.g. Cucumber) in CI/local, report ingested as artifact | Manual: attach scenario report; map criteria by hand | None beyond the component's build environment; test-data credentials stay in that environment |
| Jenkins / Azure DevOps | CI build, packaging, deploy (10, 11) | Jenkins REST API / Azure DevOps REST API: trigger, poll, fetch artifacts/logs | Browser-assisted job view; manual: paste build URL + version | Jenkins API token (service account, job-scoped) **or** Azure DevOps PAT (build/release scopes), per provider actually in use |
| Splunk | Post-deploy observation, error queries (12) | Splunk REST API: saved searches / search jobs over the component index | Browser-assisted Splunk Web search; manual: paste query + result summary/screenshot | Splunk token/service account with search access to the component index only |

Setup order recommendation: GitHub and Jira first (they anchor steps 1, 5, 9),
then CI (Jenkins/Azure), then Postman/Splunk, then Devin. Stylus, Copilot,
JUnit, and BDD need no Developer Studio credentials and can start in
browser-assisted/manual/local mode immediately.

For every connector, "configured" means: credentials saved encrypted in MongoDB, capability
exercised once against the real system on a non-production target where
possible, evidence artifact recorded, and the UI badge flipped from
*not verified* to *verified* with the date. Anything less stays
*not verified*.

---

## 7. Data model (MongoDB collections)

All Developer Studio data is stored in MongoDB. There are no relational
tables and no schema migration files for Developer Studio; the service
(`DeveloperStudioService`, Spring Data `MongoTemplate`) ensures the indexes
below at startup and stores one document per entity with the domain id as
`_id`, camelCase fields matching the domain records, ISO-8601 UTC timestamp
strings, and native booleans.

| Collection | Holds | Indexes ensured at startup |
| --- | --- | --- |
| `ds_components` | Component registry (§3) | `name` |
| `ds_stories` | Stories, acceptance criteria, classification | `createdAt` (desc) |
| `ds_runs` | Pipeline runs per story/component | `storyId`, `createdAt` (desc) |
| `ds_steps` | The 12 steps per run | `runId` + `stepKey` (unique) |
| `ds_approvals` | Approval requests/decisions with binding fingerprint (§1.5) | `runId` + `createdAt` |
| `ds_artifacts` | Evidence references: PRs, reports, contracts, logs, hashes | `runId` |
| `ds_deployments` | Environment deployments, versions, evidence level | `runId` |
| `ds_audit` | Append-only audit log (§5.3) | `createdAt` |
| `ds_connections` | Connector credentials, encrypted fields only (below) | `tool` |
| `ds_tool_runs` | Individual tool-studio runs (standalone or story/run-linked): tool, action, status, summary, input/output SHA-256 hashes only | `toolId` + `createdAt` (desc), `storyId`, `runId` |

### 7.1 Connection credentials (encrypted in MongoDB)

Connector credentials are stored in `ds_connections` as AES-256-GCM
encrypted fields only: `ciphertext` (including the GCM authentication tag),
`iv`, and `salt`, plus `tool`, `username`, `algorithm`, `keyVersion`, and
created/updated metadata. A per-credential key is derived from the master
key with HKDF-SHA256 using the stored salt. The plaintext secret is never
stored, returned, logged, or written to the audit log; list responses carry
metadata only (`connectionId`, `tool`, `username`, `hasCredential`,
timestamps), and the listing query projection excludes the encrypted fields.

- Save: `POST /api/developer-studio/connections/{id}/credential`
  (`WORKSPACE_WRITE`), body `{tool, username, secret}` — write-only.
- List: `GET /api/developer-studio/connections` (`WORKSPACE_READ`) —
  metadata only.
- **Fail closed:** if the encryption key is missing or invalid, saving a
  credential throws and nothing is written. There is no plaintext fallback.

### 7.2 Configuration

```yaml
spring:
  data:
    mongodb:
      uri: ${DEVELOPER_STUDIO_MONGODB_URI:mongodb://localhost:27017/developer_studio}
      database: ${DEVELOPER_STUDIO_MONGODB_DATABASE:developer_studio}
developer-studio:
  # Base64-encoded 32-byte AES-256 key (openssl rand -base64 32).
  # Required to save connector credentials; keep it out of source control.
  encryption-key: ${DEVELOPER_STUDIO_ENCRYPTION_KEY:}
```

An example ships as
`src/main/resources/application-developer-studio.example.yml`. Losing or
rotating the encryption key makes previously saved credentials undecryptable
until they are re-saved, so back the key up with the rest of the deployment
configuration.

---

## 8. Verified vs. not verified

This section is deliberately blunt. It records what is known, what is
assumed, and what nobody has checked yet.

### Verified / established facts

- The work branch is `feat/developer-studio-unified-lifecycle`, created from
  `feat/enterprise-platform-modernization` at `c05a471`, which itself contains
  `main` at `5444a2b`.
- This delivery consists of documentation plus the MongoDB persistence code
  (`DeveloperStudioService` on `MongoTemplate`, `CredentialCrypto`, and the
  connection endpoints). The previous relational schema files for Developer
  Studio have been removed. The code has not been compiled or run in this
  staging conversion (see "Not verified").
- `verify.yml` triggers on `main` and on pull requests only. Therefore the
  feature branch gets **no CI run** until either the branch is added to the
  workflow triggers or a pull request is opened — and per current instruction
  there is **no PR and no merge** (see status doc).

### Not verified

- **Main build state is unverified.** Whether `main` at `5444a2b` (or the
  `c05a471` base) builds and passes its tests has not been established by a CI
  run on this branch. Do not describe the base as green.
- **No branch CI has run** for `feat/developer-studio-unified-lifecycle`
  (see trigger limitation above). Any compile/test breakage on the branch —
  including anything a future CI run surfaces in files such as `pages.tsx` —
  is currently unknown, not known-good.
- **Live connectors need credentials.** No Jira, GitHub, Postman, Devin,
  Jenkins/Azure, or Splunk integration has been exercised against a real
  system from this work. Every connector in §6 is *not verified* until its
  credentials are saved and the capability is run for real (§6,
  final paragraph).
- **MongoDB persistence has not been exercised.** No build, test run, or
  live MongoDB check (index creation, document round-trips, credential
  save/list) has been run for this conversion yet, and no data
  migration/backfill from any earlier store has been tested. The
  `CredentialCrypto` unit tests are authored but not yet run.
- **UI, state-machine, and approval-binding behaviour** described here is
  specification. Where implementation code exists on the branch, its
  conformance to this spec is unverified until tests/CI run against it.

### What would change this

1. Enable branch CI (add the branch to `verify.yml` triggers, or grant
   workflows permission so the workflow can be updated) and get a green run —
   fixing whatever it surfaces, e.g. in `pages.tsx`, if it surfaces anything.
2. Save connector credentials encrypted in MongoDB (§6/§7) and exercise each capability once
   against its real system, recording evidence.
3. Run the build/test suite, then exercise the service against a scratch
   MongoDB: startup index creation, component/story/run round-trips, and a
   credential save (with `DEVELOPER_STUDIO_ENCRYPTION_KEY` set) followed by
   a metadata-only list; also confirm saving fails closed with the key
   unset.
4. Only then, with explicit user approval, push/PR/merge — none of which is
   authorised yet.

---

## 9. Roadmap phases 0–7

Mapping is honest about this delivery: phases describe the intended build
order; the "code exists" column reflects only what this delivery adds plus
what is known to be on the base branch, and marks everything else
unverified rather than assuming it.

| Phase | Scope | Code exists? |
| --- | --- | --- |
| 0 — Foundations | This document, status doc, MongoDB collections + encrypted credential storage, branch hygiene, CI trigger fix | **This delivery:** docs + MongoDB persistence code (not yet compiled/run). CI trigger fix: not done (manual step, §10) |
| 1 — Core domain | Stories/components/runs/steps state machines, audit writes, RBAC skeleton | Not in this delivery; any branch code is unverified until CI runs |
| 2 — Registry & UI shell | Component registry CRUD, navigation (§4), story/run/step screens | Not in this delivery; unverified |
| 3 — Read connectors | Jira story import, GitHub repo/PR reads, connector health + not-verified badges | Not verified; needs Jira/GitHub credentials (§6) |
| 4 — Implementation assist | Branch creation, Devin/Copilot handoff records, diff artifacts | Not verified; Devin needs credentials/plan access |
| 5 — Test evidence | JUnit/BDD/Postman report ingestion, criteria-to-scenario mapping | Not in this delivery; report formats to be confirmed against real runs |
| 6 — CI & deploy | Jenkins/Azure triggers, deployment records, gated prod approval, rollback refs | Not verified; needs Jenkins/Azure credentials |
| 7 — Observe & close | Splunk queries, observation window, Jira close-out, reporting | Not verified; needs Splunk credentials |

Each phase is done only when: its tests pass in CI, its connectors (if any)
have been exercised live or are explicitly still labelled not verified, and
the status doc checklist is updated. A phase with code but no CI and no live
connector check is *built, unverified* — and must be described that way.

---

## 10. Remaining manual steps

These need a human (credentials, permissions, or explicit approval) and
cannot be completed by documentation or schema work alone:

1. **Enable branch CI.** Either add `feat/developer-studio-unified-lifecycle`
   to the `verify.yml` triggers, or grant workflows permission so the
   workflow file can be updated. Until then the branch has no CI signal.
2. **Fix whatever CI surfaces** — including `pages.tsx` if CI flags it — and
   re-run until green. (Nothing is known to be broken there today; it is
   simply unchecked.)
3. **Set the encryption key and save connector credentials** per §6/§7:
   configure `DEVELOPER_STUDIO_ENCRYPTION_KEY` (Base64 32-byte key), then
   save each credential through the write-only endpoint so it lands as
   encrypted fields in MongoDB `ds_connections`, starting with GitHub and
   Jira, then Jenkins/Azure, Postman, Splunk, and Devin. Use service
   accounts / least-privilege scopes. Never paste secret values into
   stories, docs, or chat.
4. **Exercise each connector once** against its real system (non-production
   target where possible), record evidence, and only then mark it verified.
5. **Exercise MongoDB persistence on a scratch database** before any shared
   environment: set `spring.data.mongodb.uri`/`database` and the encryption
   key, run the test suite, verify startup indexes, document round-trips,
   credential save + metadata-only list, and fail-closed save with the key
   unset.
6. **Confirm identity/RBAC source** (SSO provider, role membership) and seed
   initial `ADMIN`/`AUDITOR` assignments.
7. **Seed the component registry** with real components (replace the §3
   example) and confirm owners/default branches with the owning teams.
8. **User approval for push / PR / merge.** Per current instruction there is
   no PR and no merge. Pushing the branch, opening a PR, and merging each
   require explicit user go-ahead, in that order, after CI is green.

See `docs/DEVELOPER_STUDIO_STATUS.md` for the live checklist and blockers.
