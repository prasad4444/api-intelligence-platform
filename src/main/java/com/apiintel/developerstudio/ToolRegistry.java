package com.apiintel.developerstudio;

import java.util.List;
import java.util.Optional;

/**
 * Catalog of the eleven individual Developer Studio tools.
 *
 * <p>Each tool is a standalone studio in its own right: it can be opened and
 * used on its own, with no story or unified run required. When a tool is used
 * from inside the unified Story Workspace, its work is linked back to that
 * story/run through {@code ds_tool_runs} (see
 * {@link DeveloperStudioService#recordToolRun}); {@link Tool#stepKey()} names
 * the pipeline step the tool corresponds to in that unified flow, and is
 * {@code null} for tools that are not a pipeline step (Connections).</p>
 *
 * <p>This catalog is descriptive only. It performs no live external call;
 * {@link Tool#connectorName()} names the matching entry in
 * {@link ConnectorCapabilities}, which stays unconfigured until connected
 * through the approved flow.</p>
 */
public final class ToolRegistry {

    /**
     * One individual studio.
     *
     * @param id                  stable slug used in URLs and {@code ds_tool_runs}
     * @param label               display name
     * @param group               one of Plan, Build, Verify, Operate, System
     * @param purpose             what the tool is for, in one sentence
     * @param inputs              what the user supplies to use it
     * @param outputs             what it produces
     * @param approvalRequirement when a human approval is required before acting
     * @param connectorName       matching {@link ConnectorCapabilities} entry name
     * @param stepKey             unified-pipeline step name, or {@code null}
     * @param standalone          usable without a story/run (true for every tool)
     */
    public record Tool(
            String id,
            String label,
            String group,
            String purpose,
            List<String> inputs,
            List<String> outputs,
            String approvalRequirement,
            String connectorName,
            String stepKey,
            boolean standalone) {

        public Tool {
            inputs = inputs == null ? List.of() : List.copyOf(inputs);
            outputs = outputs == null ? List.of() : List.copyOf(outputs);
        }
    }

    /** Ordered group names, in display order. */
    private static final List<String> GROUPS =
            List.of("Plan", "Build", "Verify", "Operate", "System");

    private static final List<Tool> TOOLS = List.of(
            new Tool(
                    "jira",
                    "Jira",
                    "Plan",
                    "Analyse a story: classify it, extract acceptance criteria and "
                            + "affected endpoints, and surface missing information.",
                    List.of("Story title", "Description", "Acceptance criteria",
                            "Fix version", "Component"),
                    List.of("Classification", "Acceptance criteria",
                            "Affected endpoints", "Missing-information questions"),
                    "None for read-only analysis; creating or editing Jira issues "
                            + "requires approval and a configured Jira connection.",
                    "Jira",
                    Models.StepKey.JIRA_ANALYSIS.name(),
                    true),
            new Tool(
                    "swagger",
                    "Swagger",
                    "Build",
                    "Diff two OpenAPI/Swagger contract versions and flag breaking "
                            + "and non-breaking changes.",
                    List.of("Current contract text", "Proposed contract text"),
                    List.of("Breaking-change list", "Non-breaking-change list",
                            "Diff summary"),
                    "None for a local diff; committing a contract change requires "
                            + "approval bound to the exact diff.",
                    "Swagger (repo)",
                    Models.StepKey.SWAGGER_CHANGE.name(),
                    true),
            new Tool(
                    "postman",
                    "Postman",
                    "Build",
                    "Merge a generated Postman collection into the existing one, "
                            + "preserving auth, variables, scripts and existing items.",
                    List.of("Existing collection JSON", "Generated collection JSON"),
                    List.of("Merged collection JSON", "Added/updated/preserved counts"),
                    "None for a local merge; syncing the merged collection to "
                            + "Postman requires approval.",
                    "Postman",
                    Models.StepKey.POSTMAN_SYNC.name(),
                    true),
            new Tool(
                    "stylus",
                    "Stylus",
                    "Build",
                    "Build the planning context package handed to Stylus for a story "
                            + "and component.",
                    List.of("Story key and title", "Description",
                            "Acceptance criteria", "Component and repo",
                            "Feature branch", "Contract summary", "Standards"),
                    List.of("Stylus planning context package"),
                    "None to generate the context package; handing it to Stylus "
                            + "under your SSO identity is a manual step you perform.",
                    "Stylus",
                    Models.StepKey.STYLUS_PLAN.name(),
                    true),
            new Tool(
                    "coding-agent",
                    "Coding Agent (Devin/Copilot)",
                    "Build",
                    "Build the guarded coding prompt handed to Devin or Copilot, "
                            + "with definition of done and no-secrets guardrails.",
                    List.of("Story key and title", "Description",
                            "Acceptance criteria", "Component and repo",
                            "Feature branch", "Contract summary", "Standards"),
                    List.of("Coding-agent prompt with definition of done"),
                    "Approval is required before a coding agent runs or changes "
                            + "code; the approval is bound to the exact prompt/artifact.",
                    "Devin/Copilot",
                    Models.StepKey.CODING_AGENT.name(),
                    true),
            new Tool(
                    "github",
                    "GitHub",
                    "Build",
                    "Resolve the release branch for a fix version and prepare "
                            + "branch/PR naming for the component repository.",
                    List.of("Release-branch pattern", "Fix version",
                            "Existing branch names"),
                    List.of("Resolved release branch", "Existence check",
                            "Fallback suggestion"),
                    "Approval is required before pushing commits or opening a pull "
                            + "request; merging is never automatic and always requires "
                            + "explicit human approval.",
                    "GitHub",
                    Models.StepKey.GITHUB_PR.name(),
                    true),
            new Tool(
                    "junit",
                    "JUnit",
                    "Verify",
                    "Record and review unit-test validation for a change, run "
                            + "locally or in CI by the repository's own test task.",
                    List.of("Test command or CI run", "Test results"),
                    List.of("Pass/fail summary", "Recorded validation evidence"),
                    "None to run or record tests; a failing suite blocks progress "
                            + "until fixed or explicitly waived with approval.",
                    "JUnit",
                    Models.StepKey.JUNIT_VALIDATION.name(),
                    true),
            new Tool(
                    "bdd",
                    "BDD",
                    "Verify",
                    "Plan BDD scenario steps against the existing feature files and "
                            + "step definitions to maximise reuse and find duplicates.",
                    List.of("Proposed scenario steps", "Feature-file content",
                            "Step-definition content"),
                    List.of("Reused/new step plan", "Duplicate steps"),
                    "None for a local reuse plan; writing to the BDD repository "
                            + "requires approval.",
                    "BDD",
                    Models.StepKey.BDD_REPO.name(),
                    true),
            new Tool(
                    "deployment",
                    "Deployment",
                    "Operate",
                    "Record a deployment of a version to an environment, with "
                            + "honest evidence of how it is backed.",
                    List.of("Environment", "Version", "Evidence level",
                            "Detail", "Run (optional)"),
                    List.of("Deployment record with evidence level"),
                    "Approval is required before triggering a deployment; recording "
                            + "one must state VERIFIED, USER_CONFIRMED or UNVERIFIED "
                            + "evidence and never present them as equivalent.",
                    "Jenkins/Azure",
                    Models.StepKey.DEPLOYMENT.name(),
                    true),
            new Tool(
                    "splunk",
                    "Splunk",
                    "Operate",
                    "Compare baseline and current error rate, latency, volume and "
                            + "error signatures to verify a release in production.",
                    List.of("Baseline snapshot", "Current snapshot"),
                    List.of("Healthy/degraded/critical verdict",
                            "New error signatures", "Reasons"),
                    "None for a read-only comparison of supplied snapshots; live "
                            + "Splunk searches require a configured connection.",
                    "Splunk",
                    Models.StepKey.SPLUNK_VERIFICATION.name(),
                    true),
            new Tool(
                    "connections",
                    "Connections",
                    "System",
                    "Manage connector credentials and see which external systems "
                            + "are configured; secrets are write-only and encrypted "
                            + "at rest in MongoDB.",
                    List.of("Connection id", "Tool", "Username", "Secret (write-only)"),
                    List.of("Connection metadata (never the secret)",
                            "Configured/unconfigured status"),
                    "Saving a credential requires workspace-write permission; "
                            + "secrets are never returned, logged or audited.",
                    "Connections",
                    null,
                    true));

    private ToolRegistry() {
    }

    /** All eleven tools, in group order (Plan, Build, Verify, Operate, System). */
    public static List<Tool> catalog() {
        return TOOLS;
    }

    /** Ordered group names: Plan, Build, Verify, Operate, System. */
    public static List<String> groups() {
        return GROUPS;
    }

    /** Find a tool by id, case-insensitively; empty for null/blank/unknown. */
    public static Optional<Tool> find(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        String wanted = id.trim();
        return TOOLS.stream()
                .filter(tool -> tool.id().equalsIgnoreCase(wanted))
                .findFirst();
    }
}
