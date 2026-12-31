/**
 * Pure helpers for Developer Studio.
 *
 * No I/O, no React, no fabricated data: every function derives its output
 * solely from its arguments so it can be unit-tested in isolation.
 */

export type StepState =
  | "pending"
  | "ready"
  | "running"
  | "in_progress"
  | "blocked"
  | "failed"
  | "completed"
  | "skipped"
  | "awaiting_approval"
  | "approved"
  | "rejected";

export type StepTone = "success" | "warning" | "error" | "info" | "muted";

export type EvidenceKind = "VERIFIED" | "USER_CONFIRMED" | "UNVERIFIED";

export interface PipelineStepDefinition {
  readonly key: string;
  readonly label: string;
  readonly description: string;
}

/** The canonical 12-step, story-centric delivery pipeline, in order. */
export const STEPS = [
  { key: "JIRA_ANALYSIS", label: "Jira Analysis", description: "Story and acceptance criteria read." },
  { key: "COMPONENT_DISCOVERY", label: "Component Discovery", description: "Repo, Swagger, BDD and release branch resolved." },
  { key: "SWAGGER_CHANGE", label: "Swagger Change", description: "Contract diff reviewed and approved." },
  { key: "POSTMAN_SYNC", label: "Postman Sync", description: "Collection merged preserving auth/scripts." },
  { key: "STYLUS_PLAN", label: "Stylus Plan", description: "Implementation plan and prompt generated." },
  { key: "CODING_AGENT", label: "Coding Agent", description: "Devin/Copilot in isolated worktree." },
  { key: "JUNIT_VALIDATION", label: "JUnit Validation", description: "Repo-native tests, build and coverage." },
  { key: "GITHUB_PR", label: "GitHub PR", description: "Branch pushed, PR to release branch, never auto-merge." },
  { key: "BDD_REPO", label: "BDD Repo", description: "Feature/step reuse in separate BDD repo." },
  { key: "DEPLOYMENT", label: "Deployment", description: "Environment and deployed revision confirmed." },
  { key: "BDD_RUN", label: "BDD Run", description: "Functional verification against environment." },
  { key: "SPLUNK_VERIFICATION", label: "Splunk Verification", description: "Baseline comparison and delivery report." },
] as const satisfies readonly PipelineStepDefinition[];

export type StepKey = (typeof STEPS)[number]["key"];

export interface StepLike {
  readonly state?: string;
  readonly status?: string;
}

function stateOf(step: StepLike | string): string {
  const raw = typeof step === "string" ? step : (step.state ?? step.status ?? "");
  return raw.trim().toLowerCase();
}

/**
 * Percentage of steps that are finished (completed, approved or skipped).
 * Returns 0 for an empty list rather than NaN, and clamps to 0–100.
 */
export function progressPercent(steps: readonly (StepLike | string)[]): number {
  if (steps.length === 0) return 0;
  const done = steps.filter((step) => {
    const state = stateOf(step);
    return state === "completed" || state === "complete" || state === "approved" || state === "skipped" || state === "done";
  }).length;
  return Math.min(100, Math.max(0, Math.round((done / steps.length) * 100)));
}

/** Map a step/run state string to a visual tone. Unknown states are muted. */
export function stepTone(state: string | null | undefined): StepTone {
  switch ((state ?? "").trim().toLowerCase()) {
    case "completed":
    case "complete":
    case "done":
    case "approved":
    case "passed":
    case "success":
      return "success";
    case "blocked":
    case "awaiting_approval":
    case "awaiting-approval":
    case "pending_approval":
    case "warning":
      return "warning";
    case "failed":
    case "failure":
    case "error":
    case "rejected":
      return "error";
    case "running":
    case "in_progress":
    case "in-progress":
    case "ready":
    case "active":
      return "info";
    case "pending":
    case "skipped":
    case "not_started":
    case "not-started":
    default:
      return "muted";
  }
}

/**
 * Human label for deployment evidence. The three kinds must never be
 * conflated: only VERIFIED means independently checked evidence exists.
 */
export function evidenceLabel(evidence: string | null | undefined): string {
  switch ((evidence ?? "").trim().toUpperCase()) {
    case "VERIFIED":
      return "Verified evidence";
    case "USER_CONFIRMED":
      return "User-confirmed (not independently verified)";
    case "UNVERIFIED":
      return "Unverified — no evidence checked";
    default:
      return "Evidence not recorded";
  }
}

/** CSS-friendly suffix for an evidence kind, e.g. for badge classes. */
export function evidenceTone(evidence: string | null | undefined): StepTone {
  switch ((evidence ?? "").trim().toUpperCase()) {
    case "VERIFIED":
      return "success";
    case "USER_CONFIRMED":
      return "warning";
    case "UNVERIFIED":
      return "error";
    default:
      return "muted";
  }
}

/**
 * Short display form of an approval fingerprint: first 8 and last 4
 * characters joined by an ellipsis. Short/empty values pass through safely.
 * The full fingerprint should still be shown (e.g. in a title/tooltip)
 * wherever an approver is asked to decide.
 */
export function fingerprintShort(fingerprint: string | null | undefined): string {
  const value = (fingerprint ?? "").trim();
  if (value.length === 0) return "no fingerprint";
  if (value.length <= 12) return value;
  return `${value.slice(0, 8)}…${value.slice(-4)}`;
}

export type HintKind = "bug" | "feature" | "contract" | "deployment" | "quality" | "question" | "general";

/**
 * Classify free text (story title/description) into a coarse hint kind so
 * the UI can suggest the most relevant panel. Keyword based and honest:
 * it is a hint, never a verdict, and falls back to "general".
 */
export function classifyHint(text: string | null | undefined): HintKind {
  const value = (text ?? "").toLowerCase();
  if (value.trim().length === 0) return "general";
  if (/\b(bug|defect|broken|regression|incident|error|failure|fix)\b/.test(value)) return "bug";
  if (/\b(swagger|openapi|contract|endpoint|schema|postman|api)\b/.test(value)) return "contract";
  if (/\b(deploy|deployment|release|rollback|environment|prod|production|splunk)\b/.test(value)) return "deployment";
  if (/\b(test|bdd|gherkin|coverage|quality|scenario)\b/.test(value)) return "quality";
  if (value.includes("?") || /\b(how|why|what|when|should we)\b/.test(value)) return "question";
  if (/\b(add|build|create|implement|feature|enhance|support|new)\b/.test(value)) return "feature";
  return "general";
}

/** Label for a step key, falling back to the key itself when unknown. */
export function stepLabel(key: string): string {
  return STEPS.find((step) => step.key === key)?.label ?? key;
}

/* ------------------------------------------------------------------ */
/* Individual tool studios                                             */
/*                                                                     */
/* The unified Story Workspace (Overview / My Work / Pipelines) stays  */
/* the story-centric flow. Each tool below also has its own separate,  */
/* organized studio so it can be used standalone, optionally linked   */
/* to a story/run. Registry entries are descriptive only: they never   */
/* claim a connector is configured — that comes from the backend.     */
/* ------------------------------------------------------------------ */

export type ToolGroup = "Plan" | "Build" | "Verify" | "Operate" | "System";

export type ToolId =
  | "jira"
  | "swagger"
  | "postman"
  | "stylus"
  | "coding-agent"
  | "github"
  | "junit"
  | "bdd"
  | "deployment"
  | "splunk"
  | "connections";

export interface ToolStudioDefinition {
  readonly id: ToolId;
  readonly label: string;
  readonly group: ToolGroup;
  readonly purpose: string;
  readonly inputs: readonly string[];
  readonly outputs: readonly string[];
  /** Approval gate for this tool, in plain language. */
  readonly approval: string;
  /** Connector name to match against the backend connectors list. */
  readonly connector: string;
  /** Pipeline step this tool feeds, when it maps to one. */
  readonly stepKey?: StepKey;
}

export const TOOL_STUDIOS: readonly ToolStudioDefinition[] = [
  {
    id: "jira",
    label: "Jira Studio",
    group: "Plan",
    purpose: "Analyse a story on its own: acceptance criteria, missing information and readiness before any code work starts.",
    inputs: ["Selected story", "Story description and acceptance criteria"],
    outputs: ["Analysis result", "Acceptance criteria summary", "Missing-information list"],
    approval: "No approval to analyse. Creating or changing stories stays a human action in My Work / Jira.",
    connector: "Jira",
    stepKey: "JIRA_ANALYSIS",
  },
  {
    id: "swagger",
    label: "Swagger Studio",
    group: "Build",
    purpose: "Diff the old and new Swagger/OpenAPI contract and surface breaking changes before they reach consumers.",
    inputs: ["Old contract text", "New contract text"],
    outputs: ["Contract diff", "Breaking-change findings"],
    approval: "Breaking changes need reviewer approval in Approvals before the contract step can complete.",
    connector: "Swagger / OpenAPI",
    stepKey: "SWAGGER_CHANGE",
  },
  {
    id: "postman",
    label: "Postman Studio",
    group: "Build",
    purpose: "Merge a generated Postman collection into the existing one, preserving hand-written requests, auth and scripts.",
    inputs: ["Existing collection JSON", "Generated collection JSON"],
    outputs: ["Merged collection JSON for review"],
    approval: "Review the merged output before committing; no approval is recorded by the merge itself.",
    connector: "Postman",
    stepKey: "POSTMAN_SYNC",
  },
  {
    id: "stylus",
    label: "Stylus Studio",
    group: "Build",
    purpose: "Build the Stylus implementation plan/prompt from the story, its acceptance criteria and Stylus context.",
    inputs: ["Story key and task", "Stylus context / constraints", "Acceptance criteria"],
    outputs: ["Structured Stylus prompt (draft for review)"],
    approval: "A human reviews the prompt before it is used; a prompt is not proof code was written.",
    connector: "Stylus",
    stepKey: "STYLUS_PLAN",
  },
  {
    id: "coding-agent",
    label: "Devin/Copilot Studio",
    group: "Build",
    purpose: "Prepare a coding-agent prompt and record that preparation. This studio never fakes a live Devin/Copilot call.",
    inputs: ["Story key and task", "Context / constraints", "Acceptance criteria"],
    outputs: ["Prepared prompt", "Recorded standalone tool run"],
    approval: "Approval gate: a human must approve before any agent run is started elsewhere, and again before its changes merge.",
    connector: "Devin / Copilot",
    stepKey: "CODING_AGENT",
  },
  {
    id: "github",
    label: "GitHub Studio",
    group: "Build",
    purpose: "Resolve the release branch, see component repositories, and prepare a PR against the right target branch.",
    inputs: ["Fix version", "Release branch pattern", "Component"],
    outputs: ["Resolved branch name", "PR title/target guidance"],
    approval: "PRs are reviewed and merged by humans — never auto-merge.",
    connector: "GitHub",
    stepKey: "GITHUB_PR",
  },
  {
    id: "junit",
    label: "JUnit Studio",
    group: "Verify",
    purpose: "Plan repo-native JUnit validation and record the command and results. It does not run tests itself unless a CI/build connector is configured.",
    inputs: ["Component", "Test command", "Pasted test results"],
    outputs: ["Recorded standalone tool run with command and results"],
    approval: "No approval to record results; failing or missing results block the quality gate honestly.",
    connector: "CI / build",
    stepKey: "JUNIT_VALIDATION",
  },
  {
    id: "bdd",
    label: "BDD Studio",
    group: "Verify",
    purpose: "Turn acceptance criteria into a Gherkin scenario plan for the separate BDD repo, reusing existing features and step definitions.",
    inputs: ["Acceptance criteria", "Existing feature content", "Existing step-definition content"],
    outputs: ["BDD scenario plan", "Reuse / new-step findings"],
    approval: "A plan is not a passing run; scenarios must be implemented and executed before the BDD steps complete.",
    connector: "BDD repo",
    stepKey: "BDD_REPO",
  },
  {
    id: "deployment",
    label: "Deployment Studio",
    group: "Operate",
    purpose: "Record a deployment standalone (pipeline run optional) with an honest evidence kind: VERIFIED, USER_CONFIRMED or UNVERIFIED.",
    inputs: ["Environment", "Version / build", "Evidence kind and detail"],
    outputs: ["Deployment record with distinct evidence badge"],
    approval: "Production deployments follow the Approvals gate; recording evidence never upgrades its kind.",
    connector: "Deployment / CI",
    stepKey: "DEPLOYMENT",
  },
  {
    id: "splunk",
    label: "Splunk Studio",
    group: "Operate",
    purpose: "Compare baseline vs current Splunk snapshots (error rate, latency, volume, signatures) around a deployment.",
    inputs: ["Splunk index", "Baseline snapshot JSON", "Current snapshot JSON"],
    outputs: ["Baseline comparison result"],
    approval: "No approval to compare; a regression finding should block release sign-off until reviewed.",
    connector: "Splunk",
    stepKey: "SPLUNK_VERIFICATION",
  },
  {
    id: "connections",
    label: "Connections Studio",
    group: "System",
    purpose: "See every connector separately with its honest configured/unconfigured state. Credentials live encrypted in Mongo on the backend — there is no vault and secrets are never collected in the browser.",
    inputs: ["Backend connector list (read-only here)"],
    outputs: ["Per-connector status cards", "Setup guidance returned by the backend"],
    approval: "Connector setup is an administrator/backend action; this studio never accepts secret input.",
    connector: "All connectors",
  },
] as const satisfies readonly ToolStudioDefinition[];

export interface NavGroupDefinition {
  readonly label: string;
  readonly tabs: readonly string[];
}

/**
 * Grouped navigation: the unified Story Workspace first, then each
 * individual tool studio under Plan / Build / Verify / Operate / System.
 * Every TOOL_STUDIOS label appears exactly once here.
 */
export const NAV_GROUPS = [
  { label: "Unified Story Workspace", tabs: ["Overview", "My Work", "Pipelines"] },
  { label: "Plan", tabs: ["Jira Studio"] },
  {
    label: "Build",
    tabs: ["Swagger Studio", "Postman Studio", "Stylus Studio", "Devin/Copilot Studio", "GitHub Studio"],
  },
  { label: "Verify", tabs: ["JUnit Studio", "BDD Studio"] },
  { label: "Operate", tabs: ["Deployment Studio", "Splunk Studio"] },
  { label: "System", tabs: ["Connections Studio", "Approvals", "Admin"] },
] as const satisfies readonly NavGroupDefinition[];

/** Union of every navigation tab label, derived from NAV_GROUPS. */
export type NavTab = (typeof NAV_GROUPS)[number]["tabs"][number];

/** Look up a tool studio by id; undefined for unknown ids. */
export function toolById(id: string): ToolStudioDefinition | undefined {
  return TOOL_STUDIOS.find((tool) => tool.id === id);
}

/** Tool studios in one group, in registry order. */
export function toolsInGroup(group: ToolGroup): ToolStudioDefinition[] {
  return TOOL_STUDIOS.filter((tool) => tool.group === group);
}
