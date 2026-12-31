package com.apiintel.developerstudio;

/**
 * Core Developer Studio domain model.
 *
 * <p>All timestamps are ISO-8601 {@link java.time.Instant} strings and all
 * identifiers are UUID strings, stored as MongoDB documents with the id as
 * {@code _id}; JSON rendering stays trivial.</p>
 */
public final class Models {

    private Models() {
    }

    /** The twelve ordered pipeline steps, in execution order. */
    public enum StepKey {
        JIRA_ANALYSIS,
        COMPONENT_DISCOVERY,
        SWAGGER_CHANGE,
        POSTMAN_SYNC,
        STYLUS_PLAN,
        CODING_AGENT,
        JUNIT_VALIDATION,
        GITHUB_PR,
        BDD_REPO,
        DEPLOYMENT,
        BDD_RUN,
        SPLUNK_VERIFICATION
    }

    public enum StepState {
        PENDING,
        RUNNING,
        WAITING_FOR_INPUT,
        WAITING_FOR_APPROVAL,
        COMPLETED,
        FAILED,
        BLOCKED,
        SKIPPED,
        CANCELLED
    }

    public enum ApprovalStatus {
        PENDING,
        APPROVED,
        REJECTED,
        INVALIDATED,
        EXPIRED
    }

    /**
     * How a deployment claim is backed. {@code VERIFIED} means an integrated
     * system confirmed it, {@code USER_CONFIRMED} means a person asserted it,
     * and {@code UNVERIFIED} means nobody has confirmed it yet. The three must
     * never be presented as equivalent.
     */
    public enum DeploymentEvidence {
        VERIFIED,
        USER_CONFIRMED,
        UNVERIFIED
    }

    /** How a connector is reached; see {@link ConnectorCapabilities}. */
    public enum ConnectorMode {
        NATIVE_API,
        SSO_DELEGATED,
        LOCAL_EXECUTION,
        BROWSER_ASSISTED,
        MANUAL_HANDOFF,
        NOT_SUPPORTED
    }

    public record Component(
            String id,
            String name,
            String repoUrl,
            String defaultBranch,
            String releaseBranchPattern,
            String swaggerPath,
            String postmanCollectionId,
            String deploymentJob,
            String bddRepoUrl,
            String bddFeatureDir,
            String environments,
            String splunkIndex,
            String ownerTeam,
            String createdAt,
            String updatedAt) {
    }

    public record Story(
            String id,
            String key,
            String title,
            String description,
            String acceptanceCriteria,
            String fixVersion,
            String componentId,
            String classification,
            String createdAt,
            String updatedAt) {
    }

    public record Run(
            String id,
            String storyId,
            String componentId,
            String status,
            boolean noApiChange,
            String currentStep,
            String createdBy,
            String createdAt,
            String updatedAt) {
    }

    public record Step(
            String id,
            String runId,
            StepKey stepKey,
            StepState state,
            String detail,
            String startedAt,
            String completedAt,
            String updatedAt) {
    }

    public record Approval(
            String id,
            String runId,
            StepKey stepKey,
            String action,
            ApprovalStatus status,
            String fingerprint,
            String artifactHash,
            String repo,
            String commitSha,
            String destination,
            String connectionId,
            String requestedBy,
            String decidedBy,
            String decidedAt,
            String createdAt) {
    }

    public record Artifact(
            String id,
            String runId,
            StepKey stepKey,
            String kind,
            String name,
            String contentHash,
            String uri,
            String createdAt) {
    }

    public record Deployment(
            String id,
            String runId,
            String environment,
            String version,
            DeploymentEvidence evidence,
            String detail,
            String recordedBy,
            String createdAt) {
    }

    /**
     * One use of an individual tool (see {@link ToolRegistry}), stored in the
     * MongoDB {@code ds_tool_runs} collection. {@code storyId}, {@code runId}
     * and {@code componentId} link the tool use back to the unified Story
     * Workspace when it happened there, and are {@code null} for standalone
     * use. Only the SHA-256 hashes of the input/output material are stored —
     * never the raw input, output, or any secret they may contain.
     */
    public record ToolRun(
            String id,
            String toolId,
            String action,
            String status,
            String storyId,
            String runId,
            String componentId,
            String summary,
            String inputHash,
            String outputHash,
            String actor,
            String createdAt) {
    }
}
