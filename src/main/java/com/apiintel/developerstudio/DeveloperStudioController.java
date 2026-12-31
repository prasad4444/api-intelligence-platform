package com.apiintel.developerstudio;

import com.apiintel.developerstudio.Models.Approval;
import com.apiintel.developerstudio.Models.Artifact;
import com.apiintel.developerstudio.Models.Component;
import com.apiintel.developerstudio.Models.Deployment;
import com.apiintel.developerstudio.Models.DeploymentEvidence;
import com.apiintel.developerstudio.Models.Run;
import com.apiintel.developerstudio.Models.StepKey;
import com.apiintel.developerstudio.Models.StepState;
import com.apiintel.developerstudio.Models.Story;
import com.apiintel.platform.audit.AuditLog;
import com.apiintel.platform.security.PermissionGuard;
import com.apiintel.platform.security.PlatformAccess;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * REST API for Developer Studio under {@code /api/developer-studio}.
 *
 * <p>Permission mapping: reads {@code WORKSPACE_READ}/{@code PIPELINE_READ},
 * registry/story writes {@code WORKSPACE_WRITE}, run lifecycle
 * {@code PIPELINE_EXECUTE}, approval decisions {@code PIPELINE_APPROVE}.
 * Writes are recorded through {@link AuditLog} (and the service's own
 * {@code ds_audit} MongoDB collection). No endpoint performs a live external
 * call; connector entries report {@code configured=false} honestly.
 * Connection credentials are write-only: they are stored as AES-256-GCM
 * encrypted fields in the MongoDB {@code ds_connections} collection and are
 * never returned, logged, or audited.</p>
 */
@RestController
@RequestMapping("/api/developer-studio")
public class DeveloperStudioController {

    private final DeveloperStudioService service;
    private final PermissionGuard guard;
    private final AuditLog audit;

    public DeveloperStudioController(DeveloperStudioService service, PermissionGuard guard, AuditLog audit) {
        this.service = service;
        this.guard = guard;
        this.audit = audit;
    }

    // ------------------------------------------------------------------
    // Request records
    // ------------------------------------------------------------------

    public record ComponentRequest(String name, String repoUrl, String defaultBranch,
                                   String releaseBranchPattern, String swaggerPath,
                                   String postmanCollectionId, String deploymentJob,
                                   String bddRepoUrl, String bddFeatureDir, String environments,
                                   String splunkIndex, String ownerTeam) {
    }

    public record StoryRequest(String key, String title, String description,
                               String acceptanceCriteria, String fixVersion, String componentId) {
    }

    public record RunRequest(String storyId, String componentId, Boolean noApiChange) {
    }

    public record TransitionRequest(String state, String detail) {
    }

    public record ApprovalRequest(String step, String action, String artifactHash, String repo,
                                  String commitSha, String destination, String connectionId) {
    }

    /**
     * Decide an approval. Supply {@code currentFingerprint} directly, or the
     * current artifact/repo/commit/destination/connection fields and the
     * fingerprint is recomputed from them; when neither is supplied the stored
     * fingerprint is used (no change asserted).
     */
    public record DecideRequest(Boolean approved, String currentFingerprint, String artifactHash,
                                String repo, String commitSha, String destination,
                                String connectionId) {
    }

    public record ArtifactRequest(String step, String kind, String name, String content,
                                  String uri) {
    }

    public record DeploymentRequest(String environment, String version, String evidence,
                                    String detail) {
    }

    public record ContractDiffRequest(String oldText, String newText) {
    }

    public record PostmanMergeRequest(String existingJson, String generatedJson) {
    }

    public record BddPlanRequest(List<String> scenarioSteps, String featureContent,
                                 String stepDefinitionContent) {
    }

    public record SplunkCompareRequest(SplunkComparison.Snapshot baseline,
                                       SplunkComparison.Snapshot current) {
    }

    public record PromptRequest(String storyKey, String title, String description,
                                List<String> acceptanceCriteria, String componentName,
                                String repoUrl, String featureBranch, String contractSummary,
                                String standards) {
    }

    public record PromptResponse(String stylusContext, String codingAgentPrompt) {
    }

    public record ResolveBranchRequest(String pattern, String fixVersion,
                                       Set<String> existingBranches) {
    }

    /** Write-only credential submission; the secret is never echoed back. */
    public record CredentialRequest(String tool, String username, String secret) {
    }

    // ------------------------------------------------------------------
    // Connectors
    // ------------------------------------------------------------------

    @GetMapping("/connectors")
    public List<ConnectorCapabilities.Capability> connectors(Authentication auth) {
        guard.require(auth, PlatformAccess.Permission.WORKSPACE_READ);
        return ConnectorCapabilities.catalog();
    }

    /** Connection metadata only; never includes a secret or ciphertext. */
    @GetMapping("/connections")
    public List<DeveloperStudioService.ConnectionInfo> listConnections(Authentication auth) {
        guard.require(auth, PlatformAccess.Permission.WORKSPACE_READ);
        return service.listConnections();
    }

    /**
     * Save a connector credential, encrypted at rest in MongoDB. Fails closed
     * (409 via the IllegalStateException handler) when no encryption key is
     * configured. The secret never appears in the response or audit record.
     */
    @PostMapping("/connections/{id}/credential")
    public DeveloperStudioService.ConnectionInfo saveConnectionCredential(
            Authentication auth, @PathVariable String id,
            @RequestBody CredentialRequest request) {
        guard.require(auth, PlatformAccess.Permission.WORKSPACE_WRITE);
        require(request != null, "request body is required");
        DeveloperStudioService.ConnectionInfo saved = service.saveConnectionCredential(
                id, request.tool(), request.username(), request.secret(), actor(auth));
        audit.record(actor(auth), "CONNECTION_CREDENTIAL_SAVED",
                "connection:" + saved.connectionId(), saved.tool());
        return saved;
    }

    // ------------------------------------------------------------------
    // Components and stories
    // ------------------------------------------------------------------

    @GetMapping("/components")
    public List<Component> listComponents(Authentication auth) {
        guard.require(auth, PlatformAccess.Permission.WORKSPACE_READ);
        return service.listComponents();
    }

    @PostMapping("/components")
    public ResponseEntity<Component> createComponent(Authentication auth,
                                                     @RequestBody ComponentRequest request) {
        guard.require(auth, PlatformAccess.Permission.WORKSPACE_WRITE);
        require(request != null, "request body is required");
        Component created = service.createComponent(new Component(
                null, request.name(), request.repoUrl(), request.defaultBranch(),
                request.releaseBranchPattern(), request.swaggerPath(),
                request.postmanCollectionId(), request.deploymentJob(), request.bddRepoUrl(),
                request.bddFeatureDir(), request.environments(), request.splunkIndex(), request.ownerTeam(), null, null));
        audit.record(actor(auth), "COMPONENT_CREATED", "component:" + created.id(), "SUCCESS");
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/stories")
    public List<Story> listStories(Authentication auth) {
        guard.require(auth, PlatformAccess.Permission.WORKSPACE_READ);
        return service.listStories();
    }

    @PostMapping("/stories")
    public ResponseEntity<Story> createStory(Authentication auth,
                                             @RequestBody StoryRequest request) {
        guard.require(auth, PlatformAccess.Permission.WORKSPACE_WRITE);
        require(request != null, "request body is required");
        Story created = service.createStory(new Story(
                null, request.key(), request.title(), request.description(),
                request.acceptanceCriteria(), request.fixVersion(), request.componentId(),
                null, null, null));
        audit.record(actor(auth), "STORY_CREATED", "story:" + created.id(), "SUCCESS");
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    /** Pure heuristic analysis of a stored story; nothing is persisted. */
    @PostMapping("/stories/{id}/analyze")
    public StoryIntelligence.Analysis analyzeStory(Authentication auth, @PathVariable String id) {
        guard.require(auth, PlatformAccess.Permission.PIPELINE_READ);
        Story story = service.getStory(id)
                .orElseThrow(() -> new IllegalArgumentException("story not found: " + id));
        return StoryIntelligence.analyze(story.title(), story.description(),
                story.acceptanceCriteria(), story.fixVersion(), story.componentId());
    }

    // ------------------------------------------------------------------
    // Runs, steps, approvals, artifacts, deployments
    // ------------------------------------------------------------------

    @PostMapping("/runs")
    public ResponseEntity<DeveloperStudioService.RunDetail> createRun(
            Authentication auth, @RequestBody RunRequest request) {
        guard.require(auth, PlatformAccess.Permission.PIPELINE_EXECUTE);
        require(request != null, "request body is required");
        DeveloperStudioService.RunDetail detail = service.createRun(
                request.storyId(), request.componentId(),
                Boolean.TRUE.equals(request.noApiChange()), actor(auth));
        audit.record(actor(auth), "RUN_CREATED", "run:" + detail.run().id(), "SUCCESS");
        return ResponseEntity.status(HttpStatus.CREATED).body(detail);
    }

    @GetMapping("/runs")
    public List<Run> listRuns(Authentication auth) {
        guard.require(auth, PlatformAccess.Permission.PIPELINE_READ);
        return service.listRuns();
    }

    @GetMapping("/runs/{id}")
    public DeveloperStudioService.RunDetail getRun(Authentication auth, @PathVariable String id) {
        guard.require(auth, PlatformAccess.Permission.PIPELINE_READ);
        return service.getRunDetail(id)
                .orElseThrow(() -> new IllegalArgumentException("run not found: " + id));
    }

    @PostMapping("/runs/{id}/steps/{step}/transition")
    public DeveloperStudioService.RunDetail transitionStep(
            Authentication auth, @PathVariable String id, @PathVariable String step,
            @RequestBody TransitionRequest request) {
        guard.require(auth, PlatformAccess.Permission.PIPELINE_EXECUTE);
        require(request != null, "request body is required");
        StepKey stepKey = parseEnum(StepKey.class, step, "step");
        StepState newState = parseEnum(StepState.class, request.state(), "state");
        DeveloperStudioService.RunDetail detail =
                service.transitionStep(id, stepKey, newState, request.detail(), actor(auth));
        audit.record(actor(auth), "STEP_TRANSITION", "run:" + id + "/" + stepKey,
                newState.name());
        return detail;
    }

    @PostMapping("/runs/{id}/approvals")
    public ResponseEntity<Approval> requestApproval(
            Authentication auth, @PathVariable String id, @RequestBody ApprovalRequest request) {
        guard.require(auth, PlatformAccess.Permission.PIPELINE_EXECUTE);
        require(request != null, "request body is required");
        StepKey stepKey = request.step() == null || request.step().isBlank()
                ? null : parseEnum(StepKey.class, request.step(), "step");
        Approval approval = service.requestApproval(
                id, stepKey, request.action(), request.artifactHash(), request.repo(),
                request.commitSha(), request.destination(), request.connectionId(), actor(auth));
        audit.record(actor(auth), "APPROVAL_REQUESTED", "approval:" + approval.id(),
                approval.action());
        return ResponseEntity.status(HttpStatus.CREATED).body(approval);
    }

    @GetMapping("/runs/{id}/approvals")
    public List<Approval> listApprovals(Authentication auth, @PathVariable String id) {
        guard.require(auth, PlatformAccess.Permission.PIPELINE_READ);
        return service.listApprovals(id);
    }

    @GetMapping("/approvals")
    public List<Approval> allApprovals(Authentication auth) {
        guard.require(auth, PlatformAccess.Permission.PIPELINE_READ);
        return service.listAllApprovals();
    }

    @PostMapping("/approvals/{id}/decide")
    public Approval decideApproval(Authentication auth, @PathVariable String id,
                                   @RequestBody DecideRequest request) {
        guard.require(auth, PlatformAccess.Permission.PIPELINE_APPROVE);
        require(request != null && request.approved() != null, "approved is required");
        Approval existing = service.getApproval(id)
                .orElseThrow(() -> new IllegalArgumentException("approval not found: " + id));
        String currentFingerprint = request.currentFingerprint();
        if (currentFingerprint == null || currentFingerprint.isBlank()) {
            boolean anyCurrentField = request.artifactHash() != null || request.repo() != null
                    || request.commitSha() != null || request.destination() != null
                    || request.connectionId() != null;
            currentFingerprint = anyCurrentField
                    ? ApprovalEngine.fingerprint(existing.action(),
                            firstNonNull(request.artifactHash(), existing.artifactHash()),
                            firstNonNull(request.repo(), existing.repo()),
                            firstNonNull(request.commitSha(), existing.commitSha()),
                            firstNonNull(request.destination(), existing.destination()),
                            firstNonNull(request.connectionId(), existing.connectionId()),
                            existing.stepKey())
                    : existing.fingerprint();
        }
        Approval decided = service.decideApproval(
                id, request.approved(), actor(auth), currentFingerprint);
        audit.record(actor(auth), "APPROVAL_" + decided.status().name(),
                "approval:" + id, decided.action());
        return decided;
    }

    @PostMapping("/runs/{id}/artifacts")
    public ResponseEntity<Artifact> addArtifact(
            Authentication auth, @PathVariable String id, @RequestBody ArtifactRequest request) {
        guard.require(auth, PlatformAccess.Permission.PIPELINE_EXECUTE);
        require(request != null, "request body is required");
        StepKey stepKey = request.step() == null || request.step().isBlank()
                ? null : parseEnum(StepKey.class, request.step(), "step");
        Artifact artifact = service.addArtifact(id, stepKey, request.kind(), request.name(),
                request.content(), request.uri(), actor(auth));
        audit.record(actor(auth), "ARTIFACT_ADDED", "run:" + id,
                artifact.kind() + ":" + artifact.name());
        return ResponseEntity.status(HttpStatus.CREATED).body(artifact);
    }

    @GetMapping("/runs/{id}/artifacts")
    public List<Artifact> listArtifacts(Authentication auth, @PathVariable String id) {
        guard.require(auth, PlatformAccess.Permission.PIPELINE_READ);
        return service.listArtifacts(id);
    }

    @PostMapping("/runs/{id}/deployment")
    public ResponseEntity<Deployment> recordDeployment(
            Authentication auth, @PathVariable String id,
            @RequestBody DeploymentRequest request) {
        guard.require(auth, PlatformAccess.Permission.PIPELINE_EXECUTE);
        require(request != null, "request body is required");
        DeploymentEvidence evidence = request.evidence() == null || request.evidence().isBlank()
                ? DeploymentEvidence.UNVERIFIED
                : parseEnum(DeploymentEvidence.class, request.evidence(), "evidence");
        Deployment deployment = service.recordDeployment(id, request.environment(),
                request.version(), evidence, request.detail(), actor(auth));
        audit.record(actor(auth), "DEPLOYMENT_RECORDED", "run:" + id,
                deployment.environment() + ":" + deployment.evidence().name());
        return ResponseEntity.status(HttpStatus.CREATED).body(deployment);
    }

    @GetMapping("/runs/{id}/deployments")
    public List<Deployment> listDeployments(Authentication auth, @PathVariable String id) {
        guard.require(auth, PlatformAccess.Permission.PIPELINE_READ);
        return service.listDeployments(id);
    }

    // ------------------------------------------------------------------
    // Pure tools (no persistence, no external calls)
    // ------------------------------------------------------------------

    @PostMapping("/tools/contract-diff")
    public ContractDiff.DiffResult contractDiff(Authentication auth,
                                                @RequestBody ContractDiffRequest request) {
        guard.require(auth, PlatformAccess.Permission.PIPELINE_READ);
        require(request != null, "request body is required");
        return ContractDiff.compare(request.oldText(), request.newText());
    }

    @PostMapping("/tools/postman-merge")
    public PostmanSync.MergeResult postmanMerge(Authentication auth,
                                                @RequestBody PostmanMergeRequest request) {
        guard.require(auth, PlatformAccess.Permission.PIPELINE_READ);
        require(request != null, "request body is required");
        return PostmanSync.merge(request.existingJson(), request.generatedJson());
    }

    @PostMapping("/tools/bdd-plan")
    public BddReuse.Plan bddPlan(Authentication auth, @RequestBody BddPlanRequest request) {
        guard.require(auth, PlatformAccess.Permission.PIPELINE_READ);
        require(request != null, "request body is required");
        List<String> steps = request.scenarioSteps() == null ? List.of() : request.scenarioSteps();
        return BddReuse.plan(steps, request.featureContent(), request.stepDefinitionContent());
    }

    @PostMapping("/tools/splunk-compare")
    public SplunkComparison.Result splunkCompare(Authentication auth,
                                                 @RequestBody SplunkCompareRequest request) {
        guard.require(auth, PlatformAccess.Permission.PIPELINE_READ);
        require(request != null, "request body is required");
        return SplunkComparison.compare(request.baseline(), request.current());
    }

    @PostMapping("/tools/prompt")
    public PromptResponse prompt(Authentication auth, @RequestBody PromptRequest request) {
        guard.require(auth, PlatformAccess.Permission.WORKSPACE_READ);
        require(request != null, "request body is required");
        PromptBuilder.Context context = new PromptBuilder.Context(
                request.storyKey(), request.title(), request.description(),
                request.acceptanceCriteria(), request.componentName(), request.repoUrl(),
                request.featureBranch(), request.contractSummary(), request.standards());
        return new PromptResponse(
                PromptBuilder.buildStylusContext(context),
                PromptBuilder.buildCodingAgentPrompt(context));
    }

    @PostMapping("/tools/resolve-branch")
    public ComponentRegistry.BranchResolution resolveBranch(
            Authentication auth, @RequestBody ResolveBranchRequest request) {
        guard.require(auth, PlatformAccess.Permission.PIPELINE_READ);
        require(request != null, "request body is required");
        return ComponentRegistry.resolveReleaseBranch(
                request.pattern(), request.fixVersion(), request.existingBranches());
    }

    // ------------------------------------------------------------------
    // Errors and helpers
    // ------------------------------------------------------------------

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleIllegalArgument(IllegalArgumentException ex) {
        return ResponseEntity.badRequest().body(Map.of("error", String.valueOf(ex.getMessage())));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> handleIllegalState(IllegalStateException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of("error", String.valueOf(ex.getMessage())));
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        try {
            return Enum.valueOf(type, value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown " + field + ": " + value);
        }
    }

    private static String firstNonNull(String preferred, String fallback) {
        return preferred != null ? preferred : fallback;
    }

    private static String actor(Authentication auth) {
        return auth == null ? "anonymous" : auth.getName();
    }
}
