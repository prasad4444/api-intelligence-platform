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
export const STEPS: readonly StepDef[] = [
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
] as const;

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
