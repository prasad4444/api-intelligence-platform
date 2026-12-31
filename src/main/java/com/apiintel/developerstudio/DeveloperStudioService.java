package com.apiintel.developerstudio;

import com.apiintel.developerstudio.Models.Approval;
import com.apiintel.developerstudio.Models.ApprovalStatus;
import com.apiintel.developerstudio.Models.Artifact;
import com.apiintel.developerstudio.Models.Component;
import com.apiintel.developerstudio.Models.Deployment;
import com.apiintel.developerstudio.Models.DeploymentEvidence;
import com.apiintel.developerstudio.Models.Run;
import com.apiintel.developerstudio.Models.Step;
import com.apiintel.developerstudio.Models.StepKey;
import com.apiintel.developerstudio.Models.StepState;
import com.apiintel.developerstudio.Models.Story;
import com.apiintel.developerstudio.Models.ToolRun;
import jakarta.annotation.PostConstruct;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence and run lifecycle for Developer Studio.
 *
 * <p>All Developer Studio data lives in MongoDB, accessed through
 * {@link MongoTemplate}. Documents use the domain id as {@code _id}, camelCase
 * field names matching the {@link Models} records, ISO-8601 instant strings
 * for timestamps, and native booleans. Collections: {@code ds_components},
 * {@code ds_stories}, {@code ds_runs}, {@code ds_steps},
 * {@code ds_approvals}, {@code ds_artifacts}, {@code ds_deployments},
 * {@code ds_tool_runs} for individual-tool use (standalone or linked to a
 * story/run), {@code ds_audit}, and {@code ds_connections} for connector
 * credentials.</p>
 *
 * <p>Connector credentials are stored only as AES-256-GCM encrypted fields in
 * {@code ds_connections} (see {@link CredentialCrypto}); plaintext secrets are
 * never stored, returned, logged, or audited. Saving a credential fails
 * closed when no encryption key is configured.</p>
 *
 * <p>No external system is called from here: connectors are described by
 * {@link ConnectorCapabilities} and stay unconfigured until connected through
 * the approved flow.</p>
 */
@Service
public class DeveloperStudioService {

    static final String COMPONENTS = "ds_components";
    static final String STORIES = "ds_stories";
    static final String RUNS = "ds_runs";
    static final String STEPS = "ds_steps";
    static final String APPROVALS = "ds_approvals";
    static final String ARTIFACTS = "ds_artifacts";
    static final String DEPLOYMENTS = "ds_deployments";
    static final String AUDIT = "ds_audit";
    static final String CONNECTIONS = "ds_connections";
    static final String TOOL_RUNS = "ds_tool_runs";

    private final MongoTemplate mongo;
    private final CredentialCrypto credentialCrypto;

    public DeveloperStudioService(MongoTemplate mongo, CredentialCrypto credentialCrypto) {
        this.mongo = mongo;
        this.credentialCrypto = credentialCrypto;
    }

    /** A run together with its steps, in pipeline order. */
    public record RunDetail(Run run, List<Step> steps, int progressPercent) {
    }

    /**
     * Connection metadata safe to return to clients: never contains the
     * secret or its ciphertext/IV/salt.
     */
    public record ConnectionInfo(String connectionId, String tool, String username,
                                 boolean hasCredential, String createdAt, String updatedAt) {
    }

    /** Ensure the indexes the query patterns below rely on. */
    @PostConstruct
    public void init() {
        mongo.indexOps(COMPONENTS).createIndex(
                new Index().on("name", Sort.Direction.ASC));
        mongo.indexOps(STORIES).createIndex(
                new Index().on("createdAt", Sort.Direction.DESC));
        mongo.indexOps(RUNS).createIndex(
                new Index().on("storyId", Sort.Direction.ASC));
        mongo.indexOps(RUNS).createIndex(
                new Index().on("createdAt", Sort.Direction.DESC));
        // One document per step within a run.
        mongo.indexOps(STEPS).createIndex(
                new Index().on("runId", Sort.Direction.ASC)
                        .on("stepKey", Sort.Direction.ASC).unique());
        mongo.indexOps(APPROVALS).createIndex(
                new Index().on("runId", Sort.Direction.ASC)
                        .on("createdAt", Sort.Direction.ASC));
        mongo.indexOps(ARTIFACTS).createIndex(
                new Index().on("runId", Sort.Direction.ASC));
        mongo.indexOps(DEPLOYMENTS).createIndex(
                new Index().on("runId", Sort.Direction.ASC));
        mongo.indexOps(AUDIT).createIndex(
                new Index().on("createdAt", Sort.Direction.ASC));
        mongo.indexOps(CONNECTIONS).createIndex(
                new Index().on("tool", Sort.Direction.ASC));
        mongo.indexOps(TOOL_RUNS).createIndex(
                new Index().on("toolId", Sort.Direction.ASC)
                        .on("createdAt", Sort.Direction.DESC));
        mongo.indexOps(TOOL_RUNS).createIndex(
                new Index().on("storyId", Sort.Direction.ASC));
        mongo.indexOps(TOOL_RUNS).createIndex(
                new Index().on("runId", Sort.Direction.ASC));
        mongo.indexOps(DEPLOYMENTS).createIndex(
                new Index().on("createdAt", Sort.Direction.DESC));
    }

    // ------------------------------------------------------------------
    // Components
    // ------------------------------------------------------------------

    public Component createComponent(Component input) {
        ComponentRegistry.requireValid(input);
        String now = now();
        Component component = new Component(
                idOrNew(input.id()), input.name().trim(), input.repoUrl().trim(),
                trimOrDefault(input.defaultBranch(), "main"),
                trimOrDefault(input.releaseBranchPattern(), ComponentRegistry.DEFAULT_RELEASE_PATTERN),
                trimToNull(input.swaggerPath()), trimToNull(input.postmanCollectionId()),
                trimToNull(input.deploymentJob()), trimToNull(input.bddRepoUrl()),
                trimToNull(input.bddFeatureDir()), trimToNull(input.environments()),
                trimToNull(input.splunkIndex()), trimToNull(input.ownerTeam()), now, now);
        mongo.insert(toDocument(component), COMPONENTS);
        return component;
    }

    public List<Component> listComponents() {
        Query query = new Query().with(Sort.by(Sort.Direction.ASC, "name"));
        return mongo.find(query, Document.class, COMPONENTS).stream()
                .map(DeveloperStudioService::toComponent).toList();
    }

    public Optional<Component> getComponent(String id) {
        return Optional.ofNullable(mongo.findOne(byId(id), Document.class, COMPONENTS))
                .map(DeveloperStudioService::toComponent);
    }

    // ------------------------------------------------------------------
    // Stories
    // ------------------------------------------------------------------

    public Story createStory(Story input) {
        if (input == null || isBlank(input.title())) {
            throw new IllegalArgumentException("title is required");
        }
        String now = now();
        String classification = isBlank(input.classification())
                ? StoryIntelligence.classify(input.title(), input.description()).name()
                : input.classification().trim();
        Story story = new Story(
                idOrNew(input.id()), trimToNull(input.key()), input.title().trim(),
                trimToNull(input.description()), trimToNull(input.acceptanceCriteria()),
                trimToNull(input.fixVersion()), trimToNull(input.componentId()),
                classification, now, now);
        mongo.insert(toDocument(story), STORIES);
        return story;
    }

    public List<Story> listStories() {
        Query query = new Query().with(Sort.by(Sort.Direction.DESC, "createdAt"));
        return mongo.find(query, Document.class, STORIES).stream()
                .map(DeveloperStudioService::toStory).toList();
    }

    public Optional<Story> getStory(String id) {
        return Optional.ofNullable(mongo.findOne(byId(id), Document.class, STORIES))
                .map(DeveloperStudioService::toStory);
    }

    // ------------------------------------------------------------------
    // Runs and steps
    // ------------------------------------------------------------------

    /**
     * Create a run and seed its twelve steps. When {@code noApiChange} is
     * true, the swagger/postman contract steps start SKIPPED.
     */
    public RunDetail createRun(String storyId, String componentId, boolean noApiChange,
                               String createdBy) {
        if (isBlank(storyId)) {
            throw new IllegalArgumentException("storyId is required");
        }
        if (isBlank(componentId)) {
            throw new IllegalArgumentException("componentId is required");
        }
        getStory(storyId).orElseThrow(
                () -> new IllegalArgumentException("story not found: " + storyId));
        getComponent(componentId).orElseThrow(
                () -> new IllegalArgumentException("component not found: " + componentId));

        String now = now();
        Map<StepKey, StepState> initial = WorkflowStateMachine.initialStates(noApiChange);
        String currentStep = WorkflowStateMachine.nextPending(initial)
                .map(StepKey::name).orElse(null);
        Run run = new Run(UUID.randomUUID().toString(), storyId, componentId,
                StepState.PENDING.name(), noApiChange, currentStep, createdBy, now, now);
        mongo.insert(toDocument(run), RUNS);
        for (StepKey stepKey : WorkflowStateMachine.ORDER) {
            Step step = new Step(UUID.randomUUID().toString(), run.id(), stepKey,
                    initial.get(stepKey),
                    initial.get(stepKey) == StepState.SKIPPED
                            ? "Skipped: no API change" : null,
                    null, null, now);
            mongo.insert(toDocument(step), STEPS);
        }
        audit(createdBy, "RUN_CREATED", "run:" + run.id(), "SUCCESS");
        return getRunDetail(run.id()).orElseThrow();
    }

    public List<Run> listRuns() {
        Query query = new Query().with(Sort.by(Sort.Direction.DESC, "createdAt"));
        return mongo.find(query, Document.class, RUNS).stream()
                .map(DeveloperStudioService::toRun).toList();
    }

    public Optional<Run> getRun(String id) {
        return Optional.ofNullable(mongo.findOne(byId(id), Document.class, RUNS))
                .map(DeveloperStudioService::toRun);
    }

    public List<Step> getSteps(String runId) {
        List<Step> steps = new java.util.ArrayList<>(
                mongo.find(byRunId(runId), Document.class, STEPS).stream()
                        .map(DeveloperStudioService::toStep).toList());
        steps.sort((a, b) -> Integer.compare(
                WorkflowStateMachine.ORDER.indexOf(a.stepKey()),
                WorkflowStateMachine.ORDER.indexOf(b.stepKey())));
        return steps;
    }

    public Optional<RunDetail> getRunDetail(String runId) {
        return getRun(runId).map(run -> {
            List<Step> steps = getSteps(runId);
            return new RunDetail(run, steps, WorkflowStateMachine.progressPercent(steps));
        });
    }

    /**
     * Move one step to a new state, enforcing the state machine, and refresh
     * the run's status/current step from the resulting step states.
     */
    public RunDetail transitionStep(String runId, StepKey stepKey, StepState newState,
                                    String detail, String actor) {
        if (stepKey == null || newState == null) {
            throw new IllegalArgumentException("step and state are required");
        }
        getRun(runId).orElseThrow(
                () -> new IllegalArgumentException("run not found: " + runId));
        Step step = getSteps(runId).stream()
                .filter(s -> s.stepKey() == stepKey)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("step not found: " + stepKey));
        WorkflowStateMachine.requireTransition(stepKey, step.state(), newState);

        String now = now();
        String startedAt = newState == StepState.RUNNING && step.startedAt() == null
                ? now : step.startedAt();
        String completedAt = WorkflowStateMachine.isTerminal(newState) ? now : step.completedAt();
        mongo.updateFirst(byId(step.id()),
                new Update().set("state", newState.name()).set("detail", detail)
                        .set("startedAt", startedAt).set("completedAt", completedAt)
                        .set("updatedAt", now),
                STEPS);

        refreshRun(runId, now);
        audit(actor, "STEP_TRANSITION", "run:" + runId + "/" + stepKey,
                step.state() + "->" + newState);
        return getRunDetail(runId).orElseThrow();
    }

    private void refreshRun(String runId, String now) {
        Map<StepKey, StepState> states = WorkflowStateMachine.toStateMap(getSteps(runId));
        boolean anyFailed = states.containsValue(StepState.FAILED);
        boolean anyRunning = states.containsValue(StepState.RUNNING);
        boolean allTerminal = WorkflowStateMachine.ORDER.stream()
                .allMatch(k -> WorkflowStateMachine.isTerminal(states.get(k)));
        String status;
        if (allTerminal) {
            status = states.containsValue(StepState.CANCELLED)
                    ? StepState.CANCELLED.name() : StepState.COMPLETED.name();
        } else if (anyFailed) {
            status = StepState.FAILED.name();
        } else if (anyRunning) {
            status = StepState.RUNNING.name();
        } else {
            status = StepState.PENDING.name();
        }
        String currentStep = WorkflowStateMachine.resumePoint(states)
                .map(StepKey::name).orElse(null);
        mongo.updateFirst(byId(runId),
                new Update().set("status", status).set("currentStep", currentStep)
                        .set("updatedAt", now),
                RUNS);
    }

    // ------------------------------------------------------------------
    // Approvals
    // ------------------------------------------------------------------

    /**
     * Request an approval bound to the fingerprint of the exact action,
     * artifact, repo, commit, destination, connection, and step.
     */
    public Approval requestApproval(String runId, StepKey stepKey, String action,
                                    String artifactHash, String repo, String commitSha,
                                    String destination, String connectionId, String requestedBy) {
        if (isBlank(action)) {
            throw new IllegalArgumentException("action is required");
        }
        getRun(runId).orElseThrow(
                () -> new IllegalArgumentException("run not found: " + runId));
        String fingerprint = ApprovalEngine.fingerprint(
                action, artifactHash, repo, commitSha, destination, connectionId, stepKey);
        Approval approval = new Approval(
                UUID.randomUUID().toString(), runId, stepKey, action.trim(),
                ApprovalStatus.PENDING, fingerprint, trimToNull(artifactHash), trimToNull(repo),
                trimToNull(commitSha), trimToNull(destination), trimToNull(connectionId),
                requestedBy, null, null, now());
        mongo.insert(toDocument(approval), APPROVALS);
        audit(requestedBy, "APPROVAL_REQUESTED", "approval:" + approval.id(), action.trim());
        return approval;
    }

    public List<Approval> listApprovals(String runId) {
        Query query = byRunId(runId).with(Sort.by(Sort.Direction.ASC, "createdAt"));
        return mongo.find(query, Document.class, APPROVALS).stream()
                .map(DeveloperStudioService::toApproval).toList();
    }

    public List<Approval> listAllApprovals() {
        Query query = new Query().with(Sort.by(Sort.Direction.DESC, "createdAt"));
        return mongo.find(query, Document.class, APPROVALS).stream()
                .map(DeveloperStudioService::toApproval).toList();
    }

    public Optional<Approval> getApproval(String id) {
        return Optional.ofNullable(mongo.findOne(byId(id), Document.class, APPROVALS))
                .map(DeveloperStudioService::toApproval);
    }

    /**
     * Decide a pending approval. Approving requires the current fingerprint to
     * still match the one that was requested; a mismatch invalidates the
     * approval (the thing being approved changed) and throws.
     */
    public Approval decideApproval(String approvalId, boolean approved, String decidedBy,
                                   String currentFingerprint) {
        Approval approval = getApproval(approvalId).orElseThrow(
                () -> new IllegalArgumentException("approval not found: " + approvalId));
        if (approval.status() != ApprovalStatus.PENDING) {
            throw new IllegalStateException(
                    "approval " + approvalId + " is already " + approval.status());
        }
        String now = now();
        if (approved && !ApprovalEngine.isValid(approval.fingerprint(), currentFingerprint)) {
            updateApprovalDecision(approvalId, ApprovalStatus.INVALIDATED, decidedBy, now);
            audit(decidedBy, "APPROVAL_INVALIDATED", "approval:" + approvalId,
                    "fingerprint mismatch");
            throw new IllegalStateException(
                    "Approval fingerprint no longer matches the current action/artifact/commit; "
                            + "the approval has been invalidated and must be requested again.");
        }
        ApprovalStatus status = approved ? ApprovalStatus.APPROVED : ApprovalStatus.REJECTED;
        updateApprovalDecision(approvalId, status, decidedBy, now);
        audit(decidedBy, "APPROVAL_" + status.name(), "approval:" + approvalId, approval.action());
        return getApproval(approvalId).orElseThrow();
    }

    private void updateApprovalDecision(String approvalId, ApprovalStatus status,
                                        String decidedBy, String now) {
        mongo.updateFirst(byId(approvalId),
                new Update().set("status", status.name()).set("decidedBy", decidedBy)
                        .set("decidedAt", now),
                APPROVALS);
    }

    // ------------------------------------------------------------------
    // Artifacts and deployments
    // ------------------------------------------------------------------

    /**
     * Record an artifact. Only its SHA-256 hash (of {@code content} when
     * supplied, otherwise of the URI/name) is stored — never the content.
     */
    public Artifact addArtifact(String runId, StepKey stepKey, String kind, String name,
                                String content, String uri, String actor) {
        if (isBlank(kind) || isBlank(name)) {
            throw new IllegalArgumentException("kind and name are required");
        }
        getRun(runId).orElseThrow(
                () -> new IllegalArgumentException("run not found: " + runId));
        String hashMaterial = !isBlank(content) ? content
                : !isBlank(uri) ? uri : name.trim();
        Artifact artifact = new Artifact(
                UUID.randomUUID().toString(), runId, stepKey, kind.trim(), name.trim(),
                ApprovalEngine.sha256Hex(hashMaterial), trimToNull(uri), now());
        mongo.insert(toDocument(artifact), ARTIFACTS);
        audit(actor, "ARTIFACT_ADDED", "run:" + runId, kind.trim() + ":" + name.trim());
        return artifact;
    }

    public List<Artifact> listArtifacts(String runId) {
        Query query = byRunId(runId).with(Sort.by(Sort.Direction.ASC, "createdAt"));
        return mongo.find(query, Document.class, ARTIFACTS).stream()
                .map(DeveloperStudioService::toArtifact).toList();
    }

    /**
     * Record a deployment. A blank/null {@code runId} records a standalone
     * deployment (stored with a null runId) from the individual Deployment
     * studio; a non-blank runId must name an existing unified run.
     */
    public Deployment recordDeployment(String runId, String environment, String version,
                                       DeploymentEvidence evidence, String detail,
                                       String recordedBy) {
        if (isBlank(environment)) {
            throw new IllegalArgumentException("environment is required");
        }
        if (evidence == null) {
            throw new IllegalArgumentException(
                    "evidence is required (VERIFIED, USER_CONFIRMED, or UNVERIFIED)");
        }
        String linkedRunId = trimToNull(runId);
        if (linkedRunId != null) {
            getRun(linkedRunId).orElseThrow(
                    () -> new IllegalArgumentException("run not found: " + linkedRunId));
        }
        Deployment deployment = new Deployment(
                UUID.randomUUID().toString(), linkedRunId, environment.trim(),
                trimToNull(version), evidence, trimToNull(detail), recordedBy, now());
        mongo.insert(toDocument(deployment), DEPLOYMENTS);
        audit(recordedBy, "DEPLOYMENT_RECORDED",
                linkedRunId == null ? "deployment:standalone" : "run:" + linkedRunId,
                environment.trim() + ":" + evidence.name());
        return deployment;
    }

    /**
     * Deployments for one run, oldest first. A null/blank runId returns all
     * recent deployments (see {@link #listAllDeployments()}), which is what
     * the standalone Deployment studio lists.
     */
    public List<Deployment> listDeployments(String runId) {
        if (isBlank(runId)) {
            return listAllDeployments();
        }
        Query query = byRunId(runId.trim()).with(Sort.by(Sort.Direction.ASC, "createdAt"));
        return mongo.find(query, Document.class, DEPLOYMENTS).stream()
                .map(DeveloperStudioService::toDeployment).toList();
    }

    /** All deployments (standalone and run-linked), most recent first. */
    public List<Deployment> listAllDeployments() {
        Query query = new Query().with(Sort.by(Sort.Direction.DESC, "createdAt"));
        return mongo.find(query, Document.class, DEPLOYMENTS).stream()
                .map(DeveloperStudioService::toDeployment).toList();
    }

    // ------------------------------------------------------------------
    // Individual tool runs (standalone or linked to a story/run)
    // ------------------------------------------------------------------

    /**
     * Record one use of an individual tool in {@code ds_tool_runs}. The tool
     * must exist in {@link ToolRegistry} and {@code action} is required;
     * {@code storyId}/{@code runId}/{@code componentId} are optional links
     * back to the unified Story Workspace and stay null for standalone use.
     * The summary is truncated to 500 characters. Only the SHA-256 hashes of
     * {@code inputMaterial}/{@code outputMaterial} are stored (null when no
     * material is supplied) — the raw material, which may contain secrets,
     * is never stored, returned, or audited. A blank status defaults to
     * {@code COMPLETED}.
     */
    public ToolRun recordToolRun(String toolId, String action, String status,
                                 String storyId, String runId, String componentId,
                                 String summary, String inputMaterial,
                                 String outputMaterial, String actor) {
        ToolRegistry.Tool tool = ToolRegistry.find(toolId).orElseThrow(
                () -> new IllegalArgumentException("unknown tool: " + toolId));
        if (isBlank(action)) {
            throw new IllegalArgumentException("action is required");
        }
        String trimmedSummary = trimToNull(summary);
        if (trimmedSummary != null && trimmedSummary.length() > 500) {
            trimmedSummary = trimmedSummary.substring(0, 500);
        }
        ToolRun toolRun = new ToolRun(
                UUID.randomUUID().toString(), tool.id(), action.trim(),
                isBlank(status) ? "COMPLETED" : status.trim().toUpperCase(Locale.ROOT),
                trimToNull(storyId), trimToNull(runId), trimToNull(componentId),
                trimmedSummary,
                isBlank(inputMaterial) ? null : ApprovalEngine.sha256Hex(inputMaterial),
                isBlank(outputMaterial) ? null : ApprovalEngine.sha256Hex(outputMaterial),
                actor, now());
        mongo.insert(toDocument(toolRun), TOOL_RUNS);
        audit(actor, "TOOL_RUN_RECORDED", "tool:" + tool.id(),
                toolRun.action() + ":" + toolRun.status());
        return toolRun;
    }

    /**
     * Tool runs, most recent first, optionally filtered to one tool (blank
     * means all tools). {@code limit} is clamped to 1..200.
     */
    public List<ToolRun> listToolRuns(String toolIdOrNull, int limit) {
        int clamped = Math.max(1, Math.min(200, limit));
        Query query;
        if (isBlank(toolIdOrNull)) {
            query = new Query();
        } else {
            ToolRegistry.Tool tool = ToolRegistry.find(toolIdOrNull).orElseThrow(
                    () -> new IllegalArgumentException("unknown tool: " + toolIdOrNull));
            query = new Query(Criteria.where("toolId").is(tool.id()));
        }
        query.with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(clamped);
        return mongo.find(query, Document.class, TOOL_RUNS).stream()
                .map(DeveloperStudioService::toToolRun).toList();
    }

    // ------------------------------------------------------------------
    // Connection credentials (encrypted in MongoDB, write-only)
    // ------------------------------------------------------------------

    /**
     * Save (or replace) a connector credential. Only the AES-256-GCM
     * ciphertext, IV, and salt are stored in {@code ds_connections}; the
     * plaintext secret is never stored, returned, logged, or audited. Fails
     * closed with {@link IllegalStateException} when no encryption key is
     * configured, before anything is written.
     */
    public ConnectionInfo saveConnectionCredential(String connectionId, String tool,
                                                   String username, String secret,
                                                   String actor) {
        if (isBlank(connectionId)) {
            throw new IllegalArgumentException("connectionId is required");
        }
        if (isBlank(tool)) {
            throw new IllegalArgumentException("tool is required");
        }
        if (isBlank(secret)) {
            throw new IllegalArgumentException("secret is required");
        }
        // Encrypt first: a missing/invalid key throws before any write.
        CredentialCrypto.Encrypted encrypted = credentialCrypto.encrypt(secret);
        String id = connectionId.trim();
        String now = now();
        Update update = new Update()
                .set("tool", tool.trim())
                .set("username", trimToNull(username))
                .set("ciphertext", encrypted.ciphertext())
                .set("iv", encrypted.iv())
                .set("salt", encrypted.salt())
                .set("algorithm", encrypted.algorithm())
                .set("keyVersion", encrypted.keyVersion())
                .set("updatedBy", actor)
                .set("updatedAt", now)
                .setOnInsert("createdBy", actor)
                .setOnInsert("createdAt", now);
        mongo.upsert(byId(id), update, CONNECTIONS);
        audit(actor, "CONNECTION_CREDENTIAL_SAVED", "connection:" + id, tool.trim());
        Query query = byId(id);
        query.fields().exclude("ciphertext", "iv", "salt");
        Document saved = mongo.findOne(query, Document.class, CONNECTIONS);
        if (saved == null) {
            throw new IllegalStateException(
                    "connection credential was not persisted: " + id);
        }
        return toConnectionInfo(saved, true);
    }

    /**
     * Connection metadata only. The query projection excludes the encrypted
     * fields, so neither the secret nor its ciphertext can leak through here.
     */
    public List<ConnectionInfo> listConnections() {
        Query query = new Query()
                .with(Sort.by(Sort.Direction.ASC, "tool", "_id"));
        query.fields().exclude("ciphertext", "iv", "salt");
        // Presence of a credential is checked with an _id-only projection,
        // so encrypted fields are never loaded for a metadata listing.
        Query credentialIds = new Query(credentialPresentCriteria());
        credentialIds.fields().include("_id");
        Set<String> withCredential = mongo.find(credentialIds, Document.class, CONNECTIONS)
                .stream().map(doc -> str(doc, "_id")).collect(Collectors.toSet());
        return mongo.find(query, Document.class, CONNECTIONS).stream()
                .map(doc -> toConnectionInfo(doc, withCredential.contains(str(doc, "_id"))))
                .toList();
    }

    /** True when an encrypted credential is stored for this connection. */
    public boolean hasCredential(String connectionId) {
        if (isBlank(connectionId)) {
            return false;
        }
        Query query = new Query(new Criteria().andOperator(
                Criteria.where("_id").is(connectionId.trim()),
                credentialPresentCriteria()));
        return mongo.exists(query, CONNECTIONS);
    }

    private static Criteria credentialPresentCriteria() {
        return new Criteria().andOperator(
                Criteria.where("ciphertext").exists(true),
                Criteria.where("ciphertext").ne(null),
                Criteria.where("ciphertext").ne(""));
    }

    private static ConnectionInfo toConnectionInfo(Document doc, boolean hasCredential) {
        return new ConnectionInfo(
                str(doc, "_id"), str(doc, "tool"), str(doc, "username"),
                hasCredential, str(doc, "createdAt"), str(doc, "updatedAt"));
    }

    // ------------------------------------------------------------------
    // Audit
    // ------------------------------------------------------------------

    public void audit(String actor, String action, String resource, String outcome) {
        Document document = new Document("_id", UUID.randomUUID().toString())
                .append("actor", actor)
                .append("action", action)
                .append("resource", resource)
                .append("outcome", outcome)
                .append("createdAt", now());
        mongo.insert(document, AUDIT);
    }

    // ------------------------------------------------------------------
    // Document mapping and helpers
    // ------------------------------------------------------------------

    private static Query byId(String id) {
        return new Query(Criteria.where("_id").is(id));
    }

    private static Query byRunId(String runId) {
        return new Query(Criteria.where("runId").is(runId));
    }

    private static Document toDocument(Component c) {
        return new Document("_id", c.id())
                .append("name", c.name())
                .append("repoUrl", c.repoUrl())
                .append("defaultBranch", c.defaultBranch())
                .append("releaseBranchPattern", c.releaseBranchPattern())
                .append("swaggerPath", c.swaggerPath())
                .append("postmanCollectionId", c.postmanCollectionId())
                .append("deploymentJob", c.deploymentJob())
                .append("bddRepoUrl", c.bddRepoUrl())
                .append("bddFeatureDir", c.bddFeatureDir())
                .append("environments", c.environments())
                .append("splunkIndex", c.splunkIndex())
                .append("ownerTeam", c.ownerTeam())
                .append("createdAt", c.createdAt())
                .append("updatedAt", c.updatedAt());
    }

    private static Component toComponent(Document doc) {
        return new Component(
                str(doc, "_id"), str(doc, "name"), str(doc, "repoUrl"),
                str(doc, "defaultBranch"), str(doc, "releaseBranchPattern"),
                str(doc, "swaggerPath"), str(doc, "postmanCollectionId"),
                str(doc, "deploymentJob"), str(doc, "bddRepoUrl"),
                str(doc, "bddFeatureDir"), str(doc, "environments"),
                str(doc, "splunkIndex"), str(doc, "ownerTeam"),
                str(doc, "createdAt"), str(doc, "updatedAt"));
    }

    private static Document toDocument(Story s) {
        return new Document("_id", s.id())
                .append("key", s.key())
                .append("title", s.title())
                .append("description", s.description())
                .append("acceptanceCriteria", s.acceptanceCriteria())
                .append("fixVersion", s.fixVersion())
                .append("componentId", s.componentId())
                .append("classification", s.classification())
                .append("createdAt", s.createdAt())
                .append("updatedAt", s.updatedAt());
    }

    private static Story toStory(Document doc) {
        return new Story(
                str(doc, "_id"), str(doc, "key"), str(doc, "title"),
                str(doc, "description"), str(doc, "acceptanceCriteria"),
                str(doc, "fixVersion"), str(doc, "componentId"),
                str(doc, "classification"), str(doc, "createdAt"),
                str(doc, "updatedAt"));
    }

    private static Document toDocument(Run r) {
        return new Document("_id", r.id())
                .append("storyId", r.storyId())
                .append("componentId", r.componentId())
                .append("status", r.status())
                .append("noApiChange", r.noApiChange())
                .append("currentStep", r.currentStep())
                .append("createdBy", r.createdBy())
                .append("createdAt", r.createdAt())
                .append("updatedAt", r.updatedAt());
    }

    private static Run toRun(Document doc) {
        return new Run(
                str(doc, "_id"), str(doc, "storyId"), str(doc, "componentId"),
                str(doc, "status"), Boolean.TRUE.equals(doc.getBoolean("noApiChange")),
                str(doc, "currentStep"), str(doc, "createdBy"),
                str(doc, "createdAt"), str(doc, "updatedAt"));
    }

    private static Document toDocument(Step s) {
        return new Document("_id", s.id())
                .append("runId", s.runId())
                .append("stepKey", s.stepKey().name())
                .append("state", s.state().name())
                .append("detail", s.detail())
                .append("startedAt", s.startedAt())
                .append("completedAt", s.completedAt())
                .append("updatedAt", s.updatedAt());
    }

    private static Step toStep(Document doc) {
        return new Step(
                str(doc, "_id"), str(doc, "runId"),
                StepKey.valueOf(str(doc, "stepKey")),
                StepState.valueOf(str(doc, "state")), str(doc, "detail"),
                str(doc, "startedAt"), str(doc, "completedAt"),
                str(doc, "updatedAt"));
    }

    private static Document toDocument(Approval a) {
        return new Document("_id", a.id())
                .append("runId", a.runId())
                .append("stepKey", a.stepKey() == null ? null : a.stepKey().name())
                .append("action", a.action())
                .append("status", a.status().name())
                .append("fingerprint", a.fingerprint())
                .append("artifactHash", a.artifactHash())
                .append("repo", a.repo())
                .append("commitSha", a.commitSha())
                .append("destination", a.destination())
                .append("connectionId", a.connectionId())
                .append("requestedBy", a.requestedBy())
                .append("decidedBy", a.decidedBy())
                .append("decidedAt", a.decidedAt())
                .append("createdAt", a.createdAt());
    }

    private static Approval toApproval(Document doc) {
        return new Approval(
                str(doc, "_id"), str(doc, "runId"),
                enumOrNull(StepKey.class, str(doc, "stepKey")), str(doc, "action"),
                ApprovalStatus.valueOf(str(doc, "status")), str(doc, "fingerprint"),
                str(doc, "artifactHash"), str(doc, "repo"), str(doc, "commitSha"),
                str(doc, "destination"), str(doc, "connectionId"),
                str(doc, "requestedBy"), str(doc, "decidedBy"),
                str(doc, "decidedAt"), str(doc, "createdAt"));
    }

    private static Document toDocument(Artifact a) {
        return new Document("_id", a.id())
                .append("runId", a.runId())
                .append("stepKey", a.stepKey() == null ? null : a.stepKey().name())
                .append("kind", a.kind())
                .append("name", a.name())
                .append("contentHash", a.contentHash())
                .append("uri", a.uri())
                .append("createdAt", a.createdAt());
    }

    private static Artifact toArtifact(Document doc) {
        return new Artifact(
                str(doc, "_id"), str(doc, "runId"),
                enumOrNull(StepKey.class, str(doc, "stepKey")), str(doc, "kind"),
                str(doc, "name"), str(doc, "contentHash"), str(doc, "uri"),
                str(doc, "createdAt"));
    }

    private static Document toDocument(Deployment d) {
        return new Document("_id", d.id())
                .append("runId", d.runId())
                .append("environment", d.environment())
                .append("version", d.version())
                .append("evidence", d.evidence().name())
                .append("detail", d.detail())
                .append("recordedBy", d.recordedBy())
                .append("createdAt", d.createdAt());
    }

    private static Deployment toDeployment(Document doc) {
        return new Deployment(
                str(doc, "_id"), str(doc, "runId"), str(doc, "environment"),
                str(doc, "version"),
                DeploymentEvidence.valueOf(str(doc, "evidence")),
                str(doc, "detail"), str(doc, "recordedBy"), str(doc, "createdAt"));
    }

    private static Document toDocument(ToolRun t) {
        return new Document("_id", t.id())
                .append("toolId", t.toolId())
                .append("action", t.action())
                .append("status", t.status())
                .append("storyId", t.storyId())
                .append("runId", t.runId())
                .append("componentId", t.componentId())
                .append("summary", t.summary())
                .append("inputHash", t.inputHash())
                .append("outputHash", t.outputHash())
                .append("actor", t.actor())
                .append("createdAt", t.createdAt());
    }

    private static ToolRun toToolRun(Document doc) {
        return new ToolRun(
                str(doc, "_id"), str(doc, "toolId"), str(doc, "action"),
                str(doc, "status"), str(doc, "storyId"), str(doc, "runId"),
                str(doc, "componentId"), str(doc, "summary"),
                str(doc, "inputHash"), str(doc, "outputHash"),
                str(doc, "actor"), str(doc, "createdAt"));
    }

    private static String str(Document doc, String field) {
        Object value = doc.get(field);
        return value == null ? null : value.toString();
    }

    private static <E extends Enum<E>> E enumOrNull(Class<E> type, String value) {
        return value == null || value.isBlank() ? null : Enum.valueOf(type, value);
    }

    private static String now() {
        return Instant.now().toString();
    }

    private static String idOrNew(String id) {
        return isBlank(id) ? UUID.randomUUID().toString() : id.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String trimToNull(String value) {
        return isBlank(value) ? null : value.trim();
    }

    private static String trimOrDefault(String value, String fallback) {
        return isBlank(value) ? fallback : value.trim();
    }
}
