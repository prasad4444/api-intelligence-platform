# Developer Studio — Status

Companion to `docs/DEVELOPER_STUDIO.md`. This file is the live checklist:
what is done, what is blocked, and the exact next steps. Update it whenever
a checkbox changes state; do not mark anything verified without the evidence
named in the architecture doc.

## Snapshot

| Item | State |
| --- | --- |
| Branch | `feat/developer-studio-unified-lifecycle` |
| Base | `feat/enterprise-platform-modernization` at `c05a471` (contains `main` at `5444a2b`) |
| This delivery | Individual tool studios (Jira/Swagger/Postman/Stylus/Devin-Copilot/GitHub/JUnit/BDD/Deployment/Splunk/Connections) organized Plan/Build/Verify/Operate/System alongside the unified Story Workspace; `ToolRegistry` + `ds_tool_runs` (summary + hashes only), standalone deployment recording; docs updated. Build/tests not run (no JDK/deps in authoring env; esbuild parse + model assertions passed) |
| Persistence | **MongoDB only** — `ds_components`, `ds_stories`, `ds_runs`, `ds_steps`, `ds_approvals`, `ds_artifacts`, `ds_deployments`, `ds_audit`, `ds_connections`, `ds_tool_runs` (indexes ensured at startup) |
| Credential storage | AES-256-GCM encrypted fields in MongoDB `ds_connections`; key from `developer-studio.encryption-key` / `DEVELOPER_STUDIO_ENCRYPTION_KEY`; save fails closed without a valid key; secrets never returned/logged/audited |
| Build / tests / live MongoDB | **Not run** for this conversion — authored only, unverified |
| Main build state | **Unverified** — no CI evidence on this branch |
| Branch CI | **Not running** — `verify.yml` triggers on `main` / PR only |
| Live connectors | **None verified** — credentials not saved |
| PR / merge | **No PR, no merge** — per instruction; requires explicit user approval |

---

## Checklist by phase

Legend: `[x]` done with evidence · `[ ]` not done · `[~]` built/started but
unverified (no CI and/or no live check — must be described that way).

### Phase 0 — Foundations

- [x] Architecture doc: `docs/DEVELOPER_STUDIO.md` (story-centric modular
      monolith, state machines, approval binding, connector capability
      framework, 12-step pipeline, registry example, UI navigation,
      security/RBAC/audit, connector setup table, verified vs. not verified,
      roadmap, manual steps)
- [x] Status doc: this file
- [x] MongoDB persistence authored: `DeveloperStudioService` on Spring Data
      `MongoTemplate` (`ds_components`, `ds_stories`, `ds_runs`, `ds_steps`,
      `ds_approvals`, `ds_artifacts`, `ds_deployments`, `ds_audit`,
      `ds_connections`; `_id` = domain id; indexes ensured in `init()`)
- [x] Encrypted credential storage authored: `CredentialCrypto`
      (AES-256-GCM, HKDF-SHA256 per-credential key, fail closed without a
      valid `developer-studio.encryption-key` /
      `DEVELOPER_STUDIO_ENCRYPTION_KEY`) + write-only
      `POST /connections/{id}/credential` and metadata-only
      `GET /connections` endpoints; unit tests authored in
      `DeveloperStudioLogicTest`
- [x] Previous relational schema files for Developer Studio deleted
- [x] Config example: `application-developer-studio.example.yml`
      (`spring.data.mongodb.uri`/`database`, `developer-studio.encryption-key`)
- [ ] Build and test suite run (including the new crypto tests)
- [ ] Exercised against a scratch MongoDB: startup indexes, document
      round-trips, credential save + metadata-only list, fail-closed save
      with the encryption key unset
- [ ] Branch CI enabled (see Blockers #1) and first green run recorded
- [ ] Main/base build state verified by that CI run

### Phase 1 — Core domain

- [~] Story / run / step state machines implemented with server-side
      transition validation (staging code, not compiled/run yet)
- [~] Approval binding (fingerprint over action/artifact/repo/commit/
      destination/connection/step) enforced in the service (unverified)
- [~] Append-only audit writes (`ds_audit` documents) on every
      transition/decision (unverified)
- [~] Permission checks (`WORKSPACE_*` / `PIPELINE_*`) in the controller
      (unverified)
- [ ] Unit tests for transitions, binding staleness, and RBAC — passing in CI

_Phase 1 code exists in the staging tree but is `[~]` unverified until the
build, tests, and a live MongoDB check run._

### Phase 2 — Registry & UI shell

- [ ] Component registry CRUD (config contains no secrets)
- [ ] UI navigation per architecture doc §4 (Dashboard, Stories, Runs,
      Approvals, Components, Deployments, Connectors, Audit, Settings)
- [ ] Story detail answers: where are we / what blocks / who acts next /
      what evidence exists
- [ ] Connector mode + verified/not-verified badges visible wherever a
      connector result is shown
- [ ] Real components seeded (replacing the illustrative example) with
      owners/default branches confirmed

### Phase 3 — Read connectors (Jira, GitHub)

- [ ] Jira credentials saved encrypted in MongoDB `ds_connections` (base URL + API token
      or OAuth; service account preferred)
- [ ] GitHub credentials saved encrypted in MongoDB `ds_connections` (GitHub App preferred, or fine-grained
      PAT scoped to component repos)
- [ ] `jira.fetch_story` exercised live, evidence artifact recorded
- [ ] GitHub repo/PR read capabilities exercised live, evidence recorded
- [ ] Connector health screen reflects real configured/manual state
- [ ] Fallback modes (browser-assisted/manual) work and are labelled as such;
      no MFA/SSO/cookie bypass anywhere

### Phase 4 — Implementation assist (Devin, Copilot, Stylus)

- [ ] Branch creation via GitHub capability, base SHA bound to the run
- [ ] Devin access confirmed (plan/API) and credentials saved encrypted in MongoDB if API
      mode is used; otherwise browser-assisted/manual handoff recorded
- [ ] Copilot recorded as human-in-the-loop assist; evidence = resulting diff
- [ ] Stylus work recorded via artifacts (stylesheet diff/screenshots);
      browser-assisted only, user signs in themselves

### Phase 5 — Test evidence (JUnit, BDD, Postman)

- [ ] JUnit XML report ingestion as step artifacts
- [ ] BDD report ingestion; acceptance criteria mapped to scenarios or
      explicitly waived with approver
- [ ] Postman API key saved encrypted in MongoDB; collection run capability exercised live
- [ ] Failed test evidence fails the step (never renders as passed)

### Phase 6 — CI & deploy (Jenkins / Azure DevOps)

- [ ] Provider confirmed (Jenkins **or** Azure DevOps) per component
- [ ] Credentials saved encrypted in MongoDB (Jenkins API token, job-scoped, **or** Azure
      DevOps PAT with build/release scopes)
- [ ] Build trigger/poll/artifact fetch exercised live; build bound to the
      reviewed commit SHA
- [ ] Deployment records with environment, version, rollback reference
- [ ] `DEPLOY_PROD` gate enforced with bound approval; no self-approval

### Phase 7 — Observe & close (Splunk, Jira)

- [ ] Splunk credentials saved encrypted in MongoDB (token/service account, component index
      only)
- [ ] Error/observation query exercised live; observation window recorded
- [ ] Jira close-out transition + run link comment exercised live
- [ ] Story reaches `DONE` only after observation, or is reopened with reason

### Release gates (all phases)

- [ ] CI green on the branch (after Blockers #1 is resolved)
- [ ] Anything CI surfaces fixed — including `pages.tsx` if CI flags it
      (currently unchecked, not known-broken)
- [ ] Every connector either verified live with evidence or explicitly
      labelled not verified in UI and docs
- [ ] Explicit user approval obtained for push
- [ ] Explicit user approval obtained for opening a PR
- [ ] Explicit user approval obtained for merge
      (**no PR / no merge until then, per instruction**)

---

## Blockers

1. **No branch CI.** `verify.yml` triggers on `main` and pull requests only,
   so `feat/developer-studio-unified-lifecycle` gets no CI run. Fix is one
   of: (a) add the branch to the `verify.yml` triggers, or (b) grant
   workflows permission so the workflow file can be updated. Until this is
   done, build/test state of both `main` (`5444a2b`) and the branch base
   (`c05a471`) remains **unverified**, and defects CI would catch (for
   example anything in `pages.tsx`) remain unknown.
2. **Encryption key and connector credentials not set.** Jira, GitHub,
   Postman, Devin, Jenkins/Azure, and Splunk live modes cannot be exercised
   — and must not be claimed — until `DEVELOPER_STUDIO_ENCRYPTION_KEY` is
   configured and credentials are saved as encrypted fields in MongoDB
   `ds_connections` (architecture doc §6/§7). Saving fails closed until the
   key exists. Stylus/Copilot/JUnit/BDD need no Developer Studio
   credentials.
3. **No PR / no merge without user approval.** Current instruction forbids
   both. This also means the PR-triggered CI path is unavailable as a
   workaround for Blocker #1 unless the user explicitly approves opening a PR.
4. **MongoDB persistence not yet exercised.** The conversion is authored
   only: no build/test run and no scratch or shared MongoDB has run it yet,
   indexes and credential round-trips are unverified, and no backfill from
   any earlier store has been tested.
5. **Identity/RBAC source unconfirmed.** SSO provider and initial
   `ADMIN`/`AUDITOR` membership are not yet decided, so Phase 1 RBAC cannot
   be verified end-to-end.

---

## Exact next steps (in order)

1. **Enable branch CI** — add `feat/developer-studio-unified-lifecycle` to
   the `verify.yml` triggers, **or** grant workflows permission so the
   workflow can be updated. Do not open a PR just to trigger CI unless the
   user explicitly approves a PR.
2. **Run CI and read the result.** Record pass/fail here with the run link.
   This is the first evidence about the main/base build state — update the
   Snapshot table either way.
3. **Fix what CI surfaces.** If CI flags `pages.tsx` (or anything else), fix
   it on the branch and re-run until green. If CI is green first time,
   record that plainly; do not invent fixes.
4. **Exercise MongoDB persistence on a scratch database**: set
   `spring.data.mongodb.uri`/`database` and
   `DEVELOPER_STUDIO_ENCRYPTION_KEY`, run the build/test suite, and verify
   startup indexes, component/story/run round-trips, credential save +
   metadata-only list, and fail-closed save with the key unset.
5. **Configure connectors**, in this order, saving credentials only as
   encrypted fields in MongoDB `ds_connections` via the write-only endpoint
   (never in docs/stories/chat):
   1. GitHub (App or fine-grained PAT) and Jira (API token/OAuth) — Phase 3
   2. Jenkins **or** Azure DevOps, whichever the components actually use —
      Phase 6
   3. Postman API key — Phase 5; Splunk token — Phase 7
   4. Devin, if plan/API access exists — Phase 4
   For each: exercise one capability live on a non-production target where
   possible, record the evidence artifact, then flip its status to verified
   here and in the UI. Until then it stays **not verified**.
6. **Confirm SSO/RBAC** and seed initial `ADMIN`/`AUDITOR` assignments;
   seed the component registry with real components and confirmed owners.
7. **Work Phases 1–7** per the checklist, updating this file as each item
   gains evidence. Keep `[~]` for anything built but not CI-/live-verified.
8. **Ask for user approval** — separately — to push, then to open a PR, then
   to merge. **No PR and no merge per current instruction**; approval for one
   step does not imply approval for the next.

## Reporting rule

Status reports derived from this file must keep the distinctions intact:
*authored* ≠ *applied*, *built* ≠ *verified*, *configured* ≠ *exercised
live*, and *no CI signal* ≠ *green*. If a step above has not happened, say
so in those words.
