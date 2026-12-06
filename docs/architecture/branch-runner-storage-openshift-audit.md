# Branch test runner, MongoDB/OpenShift, and multi-user architecture audit

Audit date: 2026-12-06  
Branch: `feat/branch-test-runner-mongo-openshift`  
Base: `origin/main` at `4bbe1cf` (includes the merged calm-enterprise UX work)

## Executive finding

The requested program is not one safe pull request. It changes the trust boundary, execution model, persistence engine, deployment topology, connector authorization model, and team workflow surface. Implementing all six phases as a single sweeping patch would create a high risk of broken SQLite upgrades, privilege escalation, unsafe branch-code execution, and irreversible data migration behavior.

The correct implementation sequence is a series of small, independently reviewable PRs:

1. Repository-source domain model and authorization hardening.
2. Repository-backed run queue and runner abstraction with local fixture executor first.
3. Kubernetes Job executor and artifact/log access controls.
4. Storage-domain interfaces plus SQLite adapter contract tests.
5. MongoDB adapter and validated migration tooling.
6. OpenShift multi-replica deployment and restart/recovery evidence.
7. Utilities-browser native integration and Windows Integrated Authentication hardening.
8. PR verification, release evidence, regression comparison, Jira reproduction, and onboarding templates.

This audit maps the current system and proposes concrete interfaces and verification gates for those slices.

## Current implementation facts

### Repository browsing and source selection

Relevant files:

- `frontend/src/pages.tsx` — GitHub workspace, repository browser, pull request/write workflows, mode switch between GitHub API and local checkout.
- `frontend/src/GitHubPostman.tsx` — GitHub/local source selection for Postman export and diagrams.
- `frontend/src/LocalGitHub.tsx` — local checkout browser, branch selector, history, file preview, Postman generation.
- `src/main/java/com/apiintel/workspace/GitHubCollectionController.java` — `/api/utilities/github-postman`, `/api/utilities/local-git*` endpoints.
- `src/main/java/com/apiintel/workspace/LocalGitRepository.java` — local Git process adapter.
- `src/main/java/com/apiintel/connectors/GithubService.java` — GitHub connector behavior.
- `src/main/java/com/apiintel/integrations/IntegrationService.java` — connection authorization and provider invocation.

Current behavior:

- Local mode is controlled by one server-wide `GITHUB_LOCAL_REPOSITORY` setting.
- Local Git endpoints are currently admin-only.
- Local refs are constrained to `refs/heads/*` and `refs/remotes/origin/*` and are resolved to object IDs before reads.
- Git arguments are mostly constrained and use `--literal-pathspecs`; reads use `git cat-file`, `ls-tree`, `log`, and `show-ref` rather than checkout.
- A branch-drift guard exists for export through `expectedCommit`.
- Local fetch mutates remote-tracking refs only; it does not checkout or alter the working tree.
- GitHub repository input is manually entered as `owner/repository` in several places rather than consistently discovered through a user/organization-scoped picker.
- GitHub write workflows are still present in the GitHub workspace and must remain separate from read/run source selection.

Gaps:

- No workspace-scoped repository root registry.
- No per-user/per-workspace authorization model for local roots.
- No canonical repository-source API shared by GitHub browser, Postman export, diagrams, and test execution.
- No registered local-agent abstraction for remote deployments.
- No snapshot mode for a folder without `.git` metadata.
- No organization/resource-discovery cache keyed by host/user/connection/org.
- No revocation-aware resource-discovery invalidation contract.

### Test Library execution and run records

Relevant files:

- `src/main/java/com/apiintel/tests/TestService.java`
- `src/main/java/com/apiintel/tests/TestController.java`
- `src/main/java/com/apiintel/network/RequestService.java`
- `frontend/src/pages.tsx` and test-library UI sections.

Current behavior:

- Direct structured API tests execute synchronously in the application process.
- `TestService.run` sends one request and stores one `runs` record through `RecordStore`.
- Suite/plan execution loops cases synchronously.
- Case/spec revisions are partially copied into run records.
- There is no queue, lease, worker identity, cancellation state, timeout policy, artifact model, or build/startup distinction.

Required new model:

- `RepositorySource`: `{type: github|local|snapshot, connectionId?, repository?, serverPathId?, organization?, workspaceId}`
- `ResolvedRevision`: `{source, requestedRef, resolvedSha, resolvedAt, resolverUser}`
- `RunnerProfile`: immutable/versioned `{id, version, executor, buildSteps, startSteps, healthCheck, resources, egressPolicy, timeout, cucumberEnabled}`
- `BranchRun`: durable state machine `QUEUED -> CLAIMED -> BUILDING -> STARTING -> RUNNING -> PASS|FAIL|BUILD_FAILED|STARTUP_FAILED|CONFIG_FAILED|INFRA_FAILED|CANCELLED|TIMEOUT`
- `RunArtifact`: typed artifact metadata plus access-controlled object-storage reference.
- `RunLease`: `{runId, workerId, claimedAt, leaseExpiresAt, attempt}` with atomic claim/update semantics.

### Persistence and JDBC coupling

Relevant files:

- `src/main/java/com/apiintel/config/WorkspaceDatabase.java`
- `src/main/resources/application.yml`
- `src/main/resources/db/sqlite/V1__platform.sql` through `V7__atlassian_connections_audit.sql`
- `src/main/resources/db/migration/V1__platform.sql` through `V7__atlassian_connections_audit.sql`
- `src/main/java/com/apiintel/store/RecordStore.java`

Direct `JdbcTemplate` consumers currently include at least:

- `activity/ActivityLog.java`
- `alerts/AlertService.java`
- `audit/AuditService.java`
- `chat/ChatService.java`
- `connectors/ConnectorService.java`
- `diagnostics/UsageStore.java`
- `investigate/InvestigateService.java`
- `knowledge/KnowledgeService.java`
- `notify/NotifyService.java`
- `reports/ReportService.java`
- `schedule/ScheduleService.java`
- `schedule/SchedulerEngine.java`

Additional JDBC coupling exists through `RecordStore`, security/user persistence, sessions, OAuth state, vault metadata, observability, and connector state. This means adding MongoDB is not a matter of adding a driver: persistence must first be moved behind domain interfaces.

Current facts:

- SQLite is the default through `DATABASE_URL=jdbc:sqlite:./data/platform.sqlite`.
- Flyway migrations exist in both SQLite-specific and generic migration trees.
- No MongoDB driver or Spring Data MongoDB dependency exists in `pom.xml`.
- `APP_STORAGE` does not currently exist.
- Startup currently always creates JDBC infrastructure.

Required storage domains:

- `RecordRepository` — records, revisions, ownership, ordering, uniqueness.
- `UserRepository` — users, roles, workspace membership, access control.
- `CredentialRepository` — encrypted secret metadata and vault references.
- `SessionRepository` — shared session state for multi-replica deployments.
- `RunRepository` — run records, state transitions, artifacts, logs.
- `JobQueueRepository` — atomic claim, lease renewal, retry, cancellation.
- `AuditRepository` — immutable audit events.
- `NotificationRepository` — notifications and delivery state.
- `DiscoveryCacheRepository` — provider/host/user/org-scoped discovery cache and revocation invalidation.

Contract tests must run against both adapters and verify IDs, ownership, revisions, ordering, uniqueness, atomic transitions, lease expiry, and restart recovery.

### Docker and deployment

Relevant files:

- `Dockerfile`
- `compose.yml`
- `.github/` workflows

Current behavior:

- Single application container build.
- Non-root fixed `platform` user in Docker.
- `/app/data` volume for SQLite/local state.
- No worker deployment.
- No Kubernetes/OpenShift manifests or Helm values.
- No network policy, shared artifact storage, MongoDB secret injection, or arbitrary-UID specific validation.

Required deployment additions:

- Stateless application Deployment with at least two replicas.
- Separate worker
 Deployment or Kubernetes Job executor service account.
- MongoDB secret reference (`MONGODB_URI` or equivalent) mounted through environment variables.
- Shared artifact storage configuration.
- NetworkPolicies limiting ingress/egress.
- readiness/liveness probes.
- CPU/memory limits and run concurrency settings.
- OpenShift `restricted-v2` compatible security context; no fixed UID assumption.
- SQLite explicitly documented as single-replica local/small-install mode.

### Utilities browser and Windows Integrated Authentication

Relevant files:

- `frontend/src/utility-browser*`
- `frontend/src/pages.tsx` utilities surfaces
- `src/main/java/com/apiintel/integrations/WindowsAuthTransport.java`
- `src/main/java/com/apiintel/integrations/ConnectionService.java`
- `src/main/java/com/apiintel/integrations/ConnectorService.java`
- `src/main/resources/application.yml`

Current behavior:

- The Utilities Browser is iframe/browser-preview oriented and therefore inherits framing, third-party cookie, SSO redirect, DNS, TLS, and proxy constraints.
- `WindowsAuthTransport` already exists and uses Windows `curl.exe` SSPI with exact `WINDOWS_AUTH_HOSTS` allowlisting.
- It enforces HTTPS, rejects URL credentials, supports `NEGOTIATE`/`NTLM`, pins DNS resolution, limits response size/time, and redacts outbound details.
- It supports the current process identity or a configured identity in the process host context.
- It is a connector transport, not a user-facing browser identity solution.

Gaps:

- No managed WebView2/native companion implementation.
- No per-user browser tab persistence model with credential/token stripping.
- No reproducibility matrix for Friday.ai, internal Jira, internal GitHub, embedding-denied fixtures, managed Edge/Chrome, and iframe behavior.
- Linux/OpenShift cannot impersonate a developer's Windows identity; that requires an approved Windows runner/gateway or enterprise sign-in integration.
- Windows connector runtime support and identity mode must be surfaced explicitly before test/save.

## Proposed implementation interfaces

### Repository access

```java
public interface RepositoryAccessService {
  List<RepositorySourceDescriptor> listSources(WorkspaceScope scope, UserIdentity user);
  ResolvedRevision resolve(ResolveRepositoryRequest request, UserIdentity user);
  RepositoryTree browse(ResolvedRevision revision, String path, UserIdentity user);
  RepositoryFile read(ResolvedRevision revision, String path, int maxBytes, UserIdentity user);
  List<RepositoryCommit> history(ResolvedRevision revision, String path, int limit, UserIdentity user);
}
```

Implementation adapters:

- `GitHubRepositoryAdapter` — approved user connection and host/org/repo/ref discovery.
- `LocalCheckoutRepositoryAdapter` — registered canonical root, branch/ref resolution, read-only object access.
- `LocalAgentRepositoryAdapter` — remote agent with signed, expiring instructions and no raw platform credential exposure.
- Optional `SnapshotRepositoryAdapter` — immutable folder snapshot, explicitly not branch-capable.

Every adapter method receives the authenticated user/workspace context and must reauthorize on every operation.

### Branch runs

```java
public interface BranchRunService {
  BranchRun submit(SubmitBranchRunRequest request, UserIdentity user, String idempotencyKey);
  BranchRun cancel(String runId, UserIdentity user);
  BranchRun get(String runId, UserIdentity user);
  Page<BranchRun> list(RunQuery query, UserIdentity user);
}

public interface RunExecutor {
  ExecutorCapabilities capabilities();
  ExecutionHandle start(PreparedRun run, RunnerProfile profile, ShortLivedSecrets secrets);
  void cancel(ExecutionHandle handle);
  ExecutionStatus poll(ExecutionHandle handle);
}
```

Queue requirements:

- Idempotency key unique per workspace/user.
- Atomic claim with lease expiry.
- Bounded retries with backoff.
- Crash recovery through expired lease reclaim.
- Per-user and per-workspace concurrency limits.
- Immutable source/case/profile/input snapshot.
- Separate build, startup, test, infrastructure, cancellation, and timeout outcomes.

### Storage

```java
public interface StorageBackend {
  StorageKind kind();
  RecordRepository records();
  UserRepository users();
  CredentialRepository credentials();
  SessionRepository sessions();
  RunRepository runs();
  JobQueueRepository jobs();
  AuditRepository audit();
  NotificationRepository notifications();
  DiscoveryCacheRepository discoveryCache();
}
```

`APP_STORAGE` startup behavior:

- unset/empty or `sqlite` => SQLite local mode.
- `mongo` => MongoDB mode; requires `MONGODB_URI` through secret configuration.
- any other value => fail startup with a clear error.
- mode is fixed for the process lifetime; changing it requires restart/rollout.

MongoDB-specific requirements:

- scoped indexes per workspace/user/provider/host/org.
- unique idempotency keys.
- atomic job claim via `findOneAndUpdate` with lease predicate.
- transactions only where necessary and documented as replica-set dependent.
- migration tool with checkpoint/resume, counts, ownership, revision validation, and rollback/cutover documentation.

## Phase-by-phase verification gates

### Phase 1 gate

- Two users with different repository visibility.
- Revoked grant denies new browse/export/run operations.
- Manual repository ID cannot bypass access.
- Path traversal and symlink escape fixtures denied.
- Local branch and remote-tracking branch labeled distinctly.
- Resolved SHA recorded before every read/export/run.
- GitHub write/pull-request approval flow unchanged.

### Phase 2 gate

- Failed build, failed startup, failed assertion, cancellation, timeout, worker crash, and restart recovery fixtures.
- Concurrent atomic claim test proves exactly one owner.
- Logs/artifacts redacted and access-controlled.
- Branch drift after submission does not mutate immutable run input.

### Phase 3 gate

- Shared storage contract suite passes for SQLite and MongoDB.
- App starts with MongoDB without SQLite/JDBC-backed state.
- Invalid `APP_STORAGE` and missing Mongo settings fail fast.
- Migration is resumable and validates counts/ownership/revisions.
- Two application replicas pass concurrent-run and restart-recovery smoke tests.

### Phase 4 gate

- Reproduction matrix records observed causes, not guesses.
- Friday.ai regression passes.
- Embedding-denied fixture shows redacted diagnostics and browser fallback.
- Multi-tab persistence survives restart and strips token-bearing parameters.
- Separate users cannot see each other's tabs or browser state.
- Kerberos/NTLM live results are reported separately from fixture results.

### Phase 5 gate

- Permissions matrix enforced server-side across repository reads, jobs, runs, logs, artifacts, secrets, and worker configuration.
- Cross-workspace access fixtures denied.
- Writes/runs attributed to authenticated users.

### Phase 6 gate

- PR suggestions explain changed operations.
- New head commit marks old verification stale.
- Release evidence retains exact commit/environment/case revisions.
- Regression comparisons use identical inputs/profile and flag non-comparable setup/configuration failures.
- Jira writes use existing approval flow.
- Onboarding templates never share browser sessions or credentials.

## Immediate recommendation

Do not implement MongoDB and runner execution in the same PR. The first production-safe implementation slice should be:

1. Introduce `RepositoryAccessService` and immutable `ResolvedRevision`.
2. Move existing `LocalGitRepository` behind the local adapter without changing current routes.
3. Add a shared frontend source selector component using the existing GitHub/local modes.
4. Add authorization fixtures for root registration, canonical paths, ref constraints, branch drift, and cross-user denial.
5. Preserve every existing route and write approval.

That creates the foundation needed by branch runs without destabilizing the current product.
