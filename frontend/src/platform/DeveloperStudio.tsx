import { useCallback, useEffect, useMemo, useState } from "react";
import type { FormEvent, ReactNode } from "react";
import { post, request } from "../api";
import type { Row } from "../api";
import {
  NAV_GROUPS,
  STEPS,
  classifyHint,
  evidenceLabel,
  evidenceTone,
  fingerprintShort,
  progressPercent,
  stepLabel,
  stepTone,
  toolById,
} from "./developer-studio-model";
import type { NavTab, ToolStudioDefinition } from "./developer-studio-model";
import "./DeveloperStudio.css";

/**
 * Developer Studio — story-centric delivery workspace.
 *
 * Honesty rules baked into this UI:
 * - Nothing is presented as live unless it came back from the API in this
 *   session. Failed loads show an error banner; empty lists show empty
 *   states; sample text appears only in placeholders labelled "Example:".
 * - Evidence kinds (VERIFIED / USER_CONFIRMED / UNVERIFIED) are rendered
 *   with distinct badges and are never upgraded by the client.
 * - Unconfigured connectors are labelled as such; this UI never collects
 *   connector secrets in the browser.
 *
 * `request` prefixes "/api" automatically, so every path below starts
 * with "/developer-studio/...".
 */

/**
 * Navigation is grouped (see NAV_GROUPS in the model): the unified Story
 * Workspace first, then each individual tool studio under
 * Plan / Build / Verify / Operate / System. Tab is the union of all
 * group tab labels, derived from the registry so nav and studios
 * cannot drift apart.
 */
type Tab = NavTab;

const TRANSITIONS = ["start", "complete", "block", "fail", "skip", "resume"] as const;
type Transition = (typeof TRANSITIONS)[number];

const EVIDENCE_KINDS = ["VERIFIED", "USER_CONFIRMED", "UNVERIFIED"] as const;

/* ------------------------------------------------------------------ */
/* Unknown-response helpers (API payloads are treated as untrusted)    */
/* ------------------------------------------------------------------ */

function asRecord(value: unknown): Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : {};
}

function asRows(value: unknown): Row[] {
  if (Array.isArray(value)) {
    return value.filter(
      (item): item is Row => typeof item === "object" && item !== null,
    );
  }
  const record = asRecord(value);
  for (const key of ["items", "data", "results", "stories", "components", "runs", "approvals", "connectors", "toolRuns", "tool-runs"]) {
    const nested = record[key];
    if (Array.isArray(nested)) return asRows(nested);
  }
  return [];
}

function field(row: Row, ...keys: string[]): string {
  const record = row as unknown as Record<string, unknown>;
  for (const key of keys) {
    const value = record[key];
    if (typeof value === "string" && value.trim() !== "") return value;
    if (typeof value === "number" || typeof value === "boolean") return String(value);
  }
  return "";
}

function rowId(row: Row): string {
  return field(row, "id", "key", "storyKey", "name");
}

function errorMessage(error: unknown): string {
  if (error instanceof Error && error.message) return error.message;
  return String(error);
}

function prettyResult(value: unknown): string {
  if (typeof value === "string") return value;
  try {
    return JSON.stringify(value, null, 2) ?? String(value);
  } catch {
    return String(value);
  }
}

/** Parse JSON when the user pasted JSON; otherwise send the raw text. */
function parseJsonOrRaw(text: string): unknown {
  try {
    return JSON.parse(text) as unknown;
  } catch {
    return text;
  }
}

/** Extract a string list from an untrusted result object, by candidate keys. */
function stringListFromResult(raw: string, keys: string[]): string[] {
  if (!raw) return [];
  let parsed: unknown;
  try {
    parsed = JSON.parse(raw) as unknown;
  } catch {
    return [];
  }
  const record = asRecord(parsed);
  for (const key of keys) {
    const value = record[key];
    if (Array.isArray(value)) {
      const items = value.map((item) => (typeof item === "string" ? item : prettyResult(item))).filter((item) => item.trim() !== "");
      if (items.length > 0) return items;
    }
    if (typeof value === "string" && value.trim() !== "") {
      return value.split("\n").map((line) => line.trim()).filter(Boolean);
    }
  }
  return [];
}

/** Honest configured check for a connector row returned by the backend. */
function connectorConfigured(connector: Row): boolean {
  const status = field(connector, "status", "state");
  return (
    asRecord(connector)["configured"] === true ||
    ["configured", "connected", "ready", "active"].includes(status.toLowerCase())
  );
}

/** Name fragments used to match a tool studio to a backend connector row. */
const CONNECTOR_TOKENS: Record<string, string[]> = {
  jira: ["jira"],
  swagger: ["swagger", "openapi"],
  postman: ["postman"],
  stylus: ["stylus"],
  "coding-agent": ["devin", "copilot", "coding"],
  github: ["github"],
  junit: ["junit", "ci", "build"],
  bdd: ["bdd"],
  deployment: ["deploy", "ci"],
  splunk: ["splunk"],
  connections: [],
};

/* ------------------------------------------------------------------ */
/* Small presentational helpers                                        */
/* ------------------------------------------------------------------ */

function Badge({ tone, children }: { tone: string; children: ReactNode }) {
  return <span className={`ds-badge ds-badge-${tone}`}>{children}</span>;
}

function StateBadge({ state }: { state: string }) {
  const label = state.trim() === "" ? "unknown state" : state.replace(/_/g, " ");
  return <Badge tone={stepTone(state)}>{label}</Badge>;
}

function EvidenceBadge({ evidence }: { evidence: string }) {
  const kind = evidence.trim().toUpperCase();
  const known = (EVIDENCE_KINDS as readonly string[]).includes(kind);
  return (
    <span
      className={`ds-badge ${known ? `ds-evidence-${kind}` : `ds-badge-${evidenceTone(evidence)}`}`}
      title={evidenceLabel(evidence)}
    >
      {known ? kind : "NO EVIDENCE RECORDED"}
    </span>
  );
}

interface FieldProps {
  id: string;
  label: string;
  value: string;
  onChange: (value: string) => void;
  placeholder?: string;
  hint?: string;
  textarea?: boolean;
  mono?: boolean;
  required?: boolean;
}

function Field({ id, label, value, onChange, placeholder, hint, textarea, mono, required }: FieldProps) {
  return (
    <div className="ds-field">
      <label htmlFor={id}>
        {label}
        {required ? " *" : ""}
      </label>
      {textarea ? (
        <textarea
          id={id}
          className={`ds-textarea${mono ? " ds-textarea-mono" : ""}`}
          value={value}
          placeholder={placeholder}
          required={required}
          onChange={(event) => onChange(event.target.value)}
        />
      ) : (
        <input
          id={id}
          className={`ds-input${mono ? " ds-mono" : ""}`}
          value={value}
          placeholder={placeholder}
          required={required}
          onChange={(event) => onChange(event.target.value)}
        />
      )}
      {hint ? <small>{hint}</small> : null}
    </div>
  );
}

function EmptyState({ children }: { children: ReactNode }) {
  return <div className="ds-empty">{children}</div>;
}

interface ToolPanelProps {
  title: string;
  description: string;
  buttonLabel: string;
  busy: boolean;
  result: string;
  error: string;
  onRun: () => void;
  children: ReactNode;
}

function ToolPanel({ title, description, buttonLabel, busy, result, error, onRun, children }: ToolPanelProps) {
  return (
    <section className="ds-card">
      <h2>{title}</h2>
      <p>{description}</p>
      <div className="ds-form">{children}</div>
      <div className="ds-row" style={{ marginTop: 12 }}>
        <button type="button" className="ds-btn" disabled={busy} onClick={onRun}>
          {busy ? "Working…" : buttonLabel}
        </button>
      </div>
      {error ? (
        <div className="ds-banner" role="alert" style={{ marginTop: 12, marginBottom: 0 }}>
          <strong>Request failed.</strong> {error} Nothing was changed by this attempt.
        </div>
      ) : null}
      {result ? (
        <pre className="ds-result" aria-label={`${title} result`}>
          {result}
        </pre>
      ) : null}
    </section>
  );
}

/* ------------------------------------------------------------------ */
/* Main component                                                      */
/* ------------------------------------------------------------------ */

export function DeveloperStudio() {
  const [tab, setTab] = useState<Tab>("Overview");
  const [loading, setLoading] = useState<boolean>(true);
  const [loadError, setLoadError] = useState<string>("");
  const [secondaryError, setSecondaryError] = useState<string>("");
  const [notice, setNotice] = useState<string>("");
  const [busy, setBusy] = useState<string>("");

  const [stories, setStories] = useState<Row[]>([]);
  const [components, setComponents] = useState<Row[]>([]);
  const [runs, setRuns] = useState<Row[]>([]);
  const [approvals, setApprovals] = useState<Row[]>([]);
  const [connectors, setConnectors] = useState<Row[]>([]);
  const [toolRuns, setToolRuns] = useState<Row[]>([]);
  const [toolRunsError, setToolRunsError] = useState<string>("");

  const [selectedStoryId, setSelectedStoryId] = useState<string>("");
  const [selectedRunId, setSelectedRunId] = useState<string>("");

  const [componentForm, setComponentForm] = useState<Record<string, string>>({});
  const [storyForm, setStoryForm] = useState<Record<string, string>>({});
  const [runForm, setRunForm] = useState<Record<string, string>>({});
  const [approvalForm, setApprovalForm] = useState<Record<string, string>>({});
  const [deployForm, setDeployForm] = useState<Record<string, string>>({ evidence: "UNVERIFIED" });
  const [toolInputs, setToolInputs] = useState<Record<string, string>>({});
  const [toolResults, setToolResults] = useState<Record<string, string>>({});
  const [toolErrors, setToolErrors] = useState<Record<string, string>>({});

  const setField =
    (setter: (update: (prev: Record<string, string>) => Record<string, string>) => void, key: string) =>
    (value: string) =>
      setter((prev) => ({ ...prev, [key]: value }));

  const load = useCallback(async () => {
    setLoading(true);
    const core: Array<[string, string, (rows: Row[]) => void]> = [
      ["stories", "/developer-studio/stories", setStories],
      ["components", "/developer-studio/components", setComponents],
      ["runs", "/developer-studio/runs", setRuns],
    ];
    const coreResults = await Promise.allSettled(
      core.map(([, path]) => request(path) as Promise<unknown>),
    );
    const failures: string[] = [];
    coreResults.forEach((result, index) => {
      const entry = core[index];
      if (!entry) return;
      if (result.status === "fulfilled") entry[2](asRows(result.value));
      else failures.push(`${entry[0]} (${errorMessage(result.reason)})`);
    });
    setLoadError(
      failures.length > 0
        ? `Could not load ${failures.join(", ")}. Lists below may be empty or stale — they are not live data. Check the backend and use Refresh.`
        : "",
    );

    const secondary: Array<[string, string, (rows: Row[]) => void]> = [
      ["approvals", "/developer-studio/approvals", setApprovals],
      ["connectors", "/developer-studio/connectors", setConnectors],
      ["tool-runs", "/developer-studio/tool-runs", setToolRuns],
    ];
    const secondaryResults = await Promise.allSettled(
      secondary.map(([, path]) => request(path) as Promise<unknown>),
    );
    const secondaryFailures: string[] = [];
    secondaryResults.forEach((result, index) => {
      const entry = secondary[index];
      if (!entry) return;
      if (result.status === "fulfilled") entry[2](asRows(result.value));
      else secondaryFailures.push(`${entry[0]} (${errorMessage(result.reason)})`);
    });
    const toolRunFailure = secondaryFailures.find((failure) => failure.startsWith("tool-runs"));
    setToolRunsError(toolRunFailure ?? "");
    setSecondaryError(
      secondaryFailures.length > 0
        ? `Could not load ${secondaryFailures.join(", ")}. Those panels show empty states, not live data.`
        : "",
    );
    setLoading(false);
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const selectedStory = useMemo(
    () => stories.find((story) => rowId(story) === selectedStoryId),
    [stories, selectedStoryId],
  );
  const selectedRun = useMemo(
    () => runs.find((run) => rowId(run) === selectedRunId) ?? runs[0],
    [runs, selectedRunId],
  );

  /** Step states for the selected run, merged onto the canonical 12 steps. */
  const runSteps = useMemo(() => {
    const raw = selectedRun ? asRecord(selectedRun)["steps"] : undefined;
    const returned = Array.isArray(raw) ? asRows(raw) : [];
    const byKey = new Map<string, Row>();
    for (const step of returned) {
      const key = field(step, "key", "stepKey", "name", "step");
      if (key) byKey.set(key, step);
    }
    return {
      hasBackendStates: returned.length > 0,
      steps: STEPS.map((definition) => {
        const row = byKey.get(definition.key);
        return {
          ...definition,
          state: row ? field(row, "state", "status") || "pending" : "pending",
          detail: row ? field(row, "detail", "note", "message", "updatedAt") : "",
        };
      }),
    };
  }, [selectedRun]);

  const runProgress = progressPercent(runSteps.steps);

  async function submit(
    busyKey: string,
    action: () => Promise<unknown>,
    successMessage: string,
  ): Promise<boolean> {
    setBusy(busyKey);
    setNotice("");
    try {
      await action();
      setNotice(successMessage);
      await load();
      return true;
    } catch (error) {
      setNotice(`Failed: ${errorMessage(error)}. Nothing was saved by this attempt.`);
      return false;
    } finally {
      setBusy("");
    }
  }

  /** Append the explicitly selected story/run so the backend can record the tool run against them. */
  function withToolContext(path: string): string {
    const params = new URLSearchParams();
    if (selectedStoryId) params.set("storyId", selectedStoryId);
    if (selectedRunId) params.set("runId", selectedRunId);
    const query = params.toString();
    return query ? `${path}${path.includes("?") ? "&" : "?"}${query}` : path;
  }

  async function refreshToolRuns() {
    try {
      setToolRuns(asRows((await request("/developer-studio/tool-runs")) as unknown));
      setToolRunsError("");
    } catch (error) {
      setToolRunsError(`tool-runs (${errorMessage(error)})`);
    }
  }

  async function runTool(key: string, path: string, payload: Record<string, unknown>, withContext = true) {
    setBusy(key);
    setToolErrors((prev) => ({ ...prev, [key]: "" }));
    try {
      const result = (await post(withContext ? withToolContext(path) : path, payload)) as unknown;
      setToolResults((prev) => ({ ...prev, [key]: prettyResult(result) }));
      void refreshToolRuns();
    } catch (error) {
      setToolErrors((prev) => ({ ...prev, [key]: errorMessage(error) }));
      setToolResults((prev) => ({ ...prev, [key]: "" }));
    } finally {
      setBusy("");
    }
  }

  const toolField = (key: string) => toolInputs[key] ?? "";
  const setToolField = (key: string) => (value: string) =>
    setToolInputs((prev) => ({ ...prev, [key]: value }));

  /* ------------------------------ forms ------------------------------ */

  async function onCreateComponent(event: FormEvent) {
    event.preventDefault();
    const environments = (componentForm["environments"] ?? "")
      .split(",")
      .map((item) => item.trim())
      .filter((item) => item !== "");
    const ok = await submit(
      "create-component",
      () =>
        post("/developer-studio/components", {
          name: componentForm["name"] ?? "",
          repoUrl: componentForm["repo"] ?? "",
          swaggerPath: componentForm["swaggerPath"] ?? "",
          bddRepoUrl: componentForm["bddRepo"] ?? "",
          bddFeatureDir: componentForm["bddFeatureDir"] ?? "",
          releaseBranchPattern: componentForm["releaseBranchPattern"] ?? "",
          postmanCollectionId: componentForm["postmanCollection"] ?? "",
          splunkIndex: componentForm["splunkIndex"] ?? "",
          environments: environments.join(","),
        }) as Promise<unknown>,
      "Component created and lists refreshed.",
    );
    if (ok) setComponentForm({});
  }

  async function onCreateStory(event: FormEvent) {
    event.preventDefault();
    const ok = await submit(
      "create-story",
      () =>
        post("/developer-studio/stories", {
          key: storyForm["key"] ?? "",
          title: storyForm["title"] ?? "",
          description: storyForm["description"] ?? "",
          acceptanceCriteria: storyForm["acceptanceCriteria"] ?? "",
          fixVersion: storyForm["fixVersion"] ?? "",
          componentId: storyForm["componentId"] ?? "",
        }) as Promise<unknown>,
      "Story created and lists refreshed.",
    );
    if (ok) setStoryForm({});
  }

  async function startRun(storyId: string, componentId: string) {
    await submit(
      "start-run",
      () =>
        post("/developer-studio/runs", { storyId, componentId }) as Promise<unknown>,
      "Pipeline run started and lists refreshed.",
    );
    setTab("Pipelines");
  }

  async function onStartRun(event: FormEvent) {
    event.preventDefault();
    await startRun(runForm["storyId"] ?? selectedStoryId, runForm["componentId"] ?? "");
  }

  async function transition(stepKey: string, action: Transition) {
    if (!selectedRun) return;
    const runId = rowId(selectedRun);
    await submit(
      `transition-${stepKey}-${action}`,
      () =>
        post(`/developer-studio/runs/${encodeURIComponent(runId)}/steps/${encodeURIComponent(stepKey)}/transition`, {
          state: { start: "RUNNING", complete: "COMPLETED", block: "BLOCKED", fail: "FAILED", skip: "SKIPPED", resume: "RUNNING" }[action],
          detail: action,
        }) as Promise<unknown>,
      `Step "${stepKey}" transition "${action}" recorded.`,
    );
  }

  async function onRequestApproval(event: FormEvent) {
    event.preventDefault();
    const runId = approvalForm["runId"] ?? (selectedRun ? rowId(selectedRun) : "");
    await submit(
      "request-approval",
      () =>
        post(`/developer-studio/runs/${encodeURIComponent(runId)}/approvals`, {
          step: approvalForm["stepKey"] ?? "SWAGGER_CHANGE",
          action: approvalForm["reason"] ?? "approve",
        }) as Promise<unknown>,
      "Approval requested. An approver must check the fingerprint before deciding.",
    );
  }

  async function decideApproval(approval: Row, decision: "approved" | "rejected") {
    const id = rowId(approval);
    await submit(
      `decide-${id}-${decision}`,
      () =>
        post(`/developer-studio/approvals/${encodeURIComponent(id)}/decide`, {
          approved: decision === "approved",
          currentFingerprint: field(approval, "fingerprint") || undefined,
        }) as Promise<unknown>,
      `Approval ${decision} and lists refreshed.`,
    );
  }

  async function onRecordDeployment(event: FormEvent) {
    event.preventDefault();
    const ok = await submit(
      "record-deployment",
      () =>
        post("/developer-studio/tools/deployment/record", {
          environment: deployForm["environment"] ?? "",
          version: deployForm["version"] ?? "",
          evidence: deployForm["evidence"] ?? "UNVERIFIED",
          detail: deployForm["evidenceDetail"] ?? "",
          // Standalone: a pipeline run and story link are both optional.
          runId: (deployForm["runId"] ?? selectedRunId) || undefined,
          storyId: selectedStoryId || undefined,
        }) as Promise<unknown>,
      "Deployment recorded with the evidence kind you selected.",
    );
    if (ok) setDeployForm({ evidence: "UNVERIFIED" });
  }

  /* --------------------------- tab panels ---------------------------- */

  const componentOptions = (
    <>
      <option value="">Select a component…</option>
      {components.map((component) => (
        <option key={rowId(component)} value={rowId(component)}>
          {field(component, "name") || rowId(component)}
        </option>
      ))}
    </>
  );

  const storyOptions = (
    <>
      <option value="">Select a story…</option>
      {stories.map((story) => (
        <option key={rowId(story)} value={rowId(story)}>
          {field(story, "key")} {field(story, "title")}
        </option>
      ))}
    </>
  );

  const runOptions = (
    <>
      <option value="">Select a run…</option>
      {runs.map((run) => (
        <option key={rowId(run)} value={rowId(run)}>
          {rowId(run)} — {field(run, "storyKey", "storyId", "title")} ({field(run, "state", "status") || "state unknown"})
        </option>
      ))}
    </>
  );

  function renderOverview() {
    return (
      <>
        <div className="ds-grid">
          <section className="ds-card">
            <div className="ds-stat">{loading ? "…" : stories.length}</div>
            <div className="ds-stat-label">Stories loaded</div>
            <p>Counts reflect only what the API returned in this session.</p>
            <button type="button" className="ds-btn ds-btn-secondary" onClick={() => setTab("My Work")}>
              Open My Work
            </button>
          </section>
          <section className="ds-card">
            <div className="ds-stat">{loading ? "…" : components.length}</div>
            <div className="ds-stat-label">Components loaded</div>
            <p>Repos, contracts, BDD and observability settings per component.</p>
            <button type="button" className="ds-btn ds-btn-secondary" onClick={() => setTab("Admin")}>
              Manage components
            </button>
          </section>
          <section className="ds-card">
            <div className="ds-stat">{loading ? "…" : runs.length}</div>
            <div className="ds-stat-label">Pipeline runs loaded</div>
            <p>
              {selectedRun
                ? `Selected run progress: ${runProgress}% of 12 steps finished.`
                : "No run selected yet — start one from a story."}
            </p>
            <div className="ds-progress" aria-hidden="true">
              <div className="ds-progress-bar" style={{ width: `${runProgress}%` }} />
            </div>
            <div className="ds-row" style={{ marginTop: 12 }}>
              <button type="button" className="ds-btn ds-btn-secondary" onClick={() => setTab("Pipelines")}>
                Open Pipelines
              </button>
              <button type="button" className="ds-btn ds-btn-secondary" onClick={() => setTab("Approvals")}>
                Open Approvals
              </button>
            </div>
          </section>
        </div>
        <section className="ds-card" style={{ marginTop: 16 }}>
          <h2>How this workspace works</h2>
          <p>
            Work is story-centric: create a component once, create stories against it, then run each
            story through the 12-step pipeline (intake → release). Approvals are bound to a
            fingerprint of what was reviewed, and deployment evidence is labelled VERIFIED,
            USER_CONFIRMED or UNVERIFIED — never silently upgraded.
          </p>
          {selectedStory ? (
            <p>
              Selected story hint:{" "}
              <Badge tone="info">
                {classifyHint(`${field(selectedStory, "title")} ${field(selectedStory, "description")}`)}
              </Badge>{" "}
              (keyword hint only, not a classification verdict)
            </p>
          ) : (
            <p>Select a story in My Work to see routing hints and start a run.</p>
          )}
        </section>
        <section className="ds-card" style={{ marginTop: 16 }}>
          <h2>Individual tool studios</h2>
          <p>
            The unified Story Workspace above runs a story end to end. Each tool also has its own
            separate studio below — use one on its own, optionally linked to the selected story/run,
            without starting a pipeline.
          </p>
          <div className="ds-tool-directory">
            {NAV_GROUPS.filter((group) => group.label !== "Unified Story Workspace").map((group) => (
              <div key={group.label} className="ds-tool-directory-group">
                <h3>{group.label}</h3>
                <div className="ds-row">
                  {group.tabs.map((name) => (
                    <button
                      key={name}
                      type="button"
                      className="ds-btn ds-btn-secondary ds-btn-small"
                      onClick={() => setTab(name)}
                    >
                      {name}
                    </button>
                  ))}
                </div>
              </div>
            ))}
          </div>
        </section>
      </>
    );
  }

  function renderMyWork() {
    const set = (key: string) => setField(setStoryForm, key);
    return (
      <div className="ds-grid-wide">
        <section className="ds-card">
          <h2>Create story</h2>
          <p>Acceptance criteria drive the BDD plan and quality gates later in the pipeline.</p>
          <form className="ds-form" onSubmit={(event) => void onCreateStory(event)}>
            <Field id="story-key" label="Story key" required value={storyForm["key"] ?? ""} onChange={set("key")} placeholder="Example: PAY-1234" mono />
            <Field id="story-title" label="Title" required value={storyForm["title"] ?? ""} onChange={set("title")} placeholder="Example: Add idempotency key to payment creation" />
            <Field id="story-description" label="Description" textarea value={storyForm["description"] ?? ""} onChange={set("description")} placeholder="Example: Clients retrying a timed-out request must not create duplicate payments." />
            <Field id="story-criteria" label="Acceptance criteria" textarea value={storyForm["acceptanceCriteria"] ?? ""} onChange={set("acceptanceCriteria")} placeholder="Example: Given a repeated idempotency key, when the request is retried, then the original payment is returned." />
            <Field id="story-fix-version" label="Fix version" value={storyForm["fixVersion"] ?? ""} onChange={set("fixVersion")} placeholder="Example: 2026.02" mono />
            <div className="ds-field">
              <label htmlFor="story-component">Component</label>
              <select
                id="story-component"
                className="ds-select"
                value={storyForm["componentId"] ?? ""}
                onChange={(event) => set("componentId")(event.target.value)}
              >
                {componentOptions}
              </select>
              {components.length === 0 ? <small>No components loaded — create one in Admin first.</small> : null}
            </div>
            <button type="submit" className="ds-btn" disabled={busy === "create-story"}>
              {busy === "create-story" ? "Creating…" : "Create story"}
            </button>
          </form>
        </section>
        <section>
          <h2 className="ds-section-title">Stories</h2>
          {stories.length === 0 ? (
            <EmptyState>
              No stories returned by the API. {loadError ? "The load failed (see banner above), so this may not mean none exist." : "Create the first story with the form."}
            </EmptyState>
          ) : (
            <ul className="ds-list">
              {stories.map((story) => {
                const id = rowId(story);
                const hint = classifyHint(`${field(story, "title")} ${field(story, "description")}`);
                return (
                  <li key={id} className={`ds-list-item${id === selectedStoryId ? " ds-list-item-selected" : ""}`}>
                    <div className="ds-row-between">
                      <span className="ds-item-title">
                        <span className="ds-mono">{field(story, "key") || id}</span> — {field(story, "title") || "(untitled)"}
                      </span>
                      <span className="ds-row">
                        <Badge tone="info">{hint} hint</Badge>
                        {field(story, "state", "status") ? <StateBadge state={field(story, "state", "status")} /> : null}
                      </span>
                    </div>
                    <div className="ds-item-meta">
                      {field(story, "description") || "No description returned."}
                      {field(story, "fixVersion") ? <> · Fix version <span className="ds-mono">{field(story, "fixVersion")}</span></> : null}
                      {field(story, "componentId", "component") ? <> · Component {field(story, "componentId", "component")}</> : null}
                    </div>
                    <div className="ds-row" style={{ marginTop: 10 }}>
                      <button type="button" className="ds-btn ds-btn-secondary ds-btn-small" onClick={() => setSelectedStoryId(id)}>
                        Select
                      </button>
                      <button
                        type="button"
                        className="ds-btn ds-btn-small"
                        disabled={busy === "start-run"}
                        onClick={() => void startRun(id, field(story, "componentId"))}
                      >
                        Start pipeline run
                      </button>
                    </div>
                  </li>
                );
              })}
            </ul>
          )}
        </section>
      </div>
    );
  }

  function renderPipelines() {
    const set = (key: string) => setField(setRunForm, key);
    return (
      <>
        <div className="ds-grid-wide">
          <section className="ds-card">
            <h2>Start a run</h2>
            <p>A run tracks one story through all 12 steps for one component.</p>
            <form className="ds-form" onSubmit={(event) => void onStartRun(event)}>
              <div className="ds-field">
                <label htmlFor="run-story">Story</label>
                <select id="run-story" className="ds-select" required value={runForm["storyId"] ?? selectedStoryId} onChange={(event) => set("storyId")(event.target.value)}>
                  {storyOptions}
                </select>
              </div>
              <div className="ds-field">
                <label htmlFor="run-component">Component</label>
                <select id="run-component" className="ds-select" value={runForm["componentId"] ?? ""} onChange={(event) => set("componentId")(event.target.value)}>
                  {componentOptions}
                </select>
              </div>
              <button type="submit" className="ds-btn" disabled={busy === "start-run" || stories.length === 0}>
                {busy === "start-run" ? "Starting…" : "Start run"}
              </button>
              {stories.length === 0 ? <small>No stories loaded, so a run cannot be started from here yet.</small> : null}
            </form>
          </section>
          <section>
            <h2 className="ds-section-title">Runs</h2>
            {runs.length === 0 ? (
              <EmptyState>
                No runs returned by the API. {loadError ? "The load failed (see banner above), so this may not mean none exist." : "Start a run from a story."}
              </EmptyState>
            ) : (
              <ul className="ds-list">
                {runs.map((run) => {
                  const id = rowId(run);
                  return (
                    <li key={id} className={`ds-list-item${selectedRun && id === rowId(selectedRun) ? " ds-list-item-selected" : ""}`}>
                      <div className="ds-row-between">
                        <span className="ds-item-title ds-mono">{id}</span>
                        {field(run, "state", "status") ? <StateBadge state={field(run, "state", "status")} /> : <Badge tone="muted">state not returned</Badge>}
                      </div>
                      <div className="ds-item-meta">
                        Story {field(run, "storyKey", "storyId") || "not returned"} · Component{" "}
                        {field(run, "componentId", "component") || "not returned"}
                        {field(run, "createdAt") ? <> · Created {field(run, "createdAt")}</> : null}
                      </div>
                      <div className="ds-row" style={{ marginTop: 10 }}>
                        <button type="button" className="ds-btn ds-btn-secondary ds-btn-small" onClick={() => setSelectedRunId(id)}>
                          View 12 steps
                        </button>
                      </div>
                    </li>
                  );
                })}
              </ul>
            )}
          </section>
        </div>

        <section className="ds-card" style={{ marginTop: 16 }}>
          <div className="ds-row-between">
            <h2>12-step pipeline{selectedRun ? <> — <span className="ds-mono">{rowId(selectedRun)}</span></> : null}</h2>
            <Badge tone={runProgress === 100 ? "success" : "info"}>{runProgress}% finished</Badge>
          </div>
          <div className="ds-progress" role="progressbar" aria-valuenow={runProgress} aria-valuemin={0} aria-valuemax={100} aria-label="Pipeline progress">
            <div className="ds-progress-bar" style={{ width: `${runProgress}%` }} />
          </div>
          {!selectedRun ? (
            <p style={{ marginTop: 12 }}>No run is loaded, so step states cannot be shown. The canonical step order is listed below as pending — that is a template, not live progress.</p>
          ) : !runSteps.hasBackendStates ? (
            <div className="ds-notice" role="note" style={{ marginTop: 12 }}>
              The backend did not return per-step states for this run. Steps below show the canonical
              order as <strong>pending</strong>; do not read that as actual progress.
            </div>
          ) : null}
          <ol className="ds-steps" style={{ marginTop: 12 }}>
            {runSteps.steps.map((step, index) => (
              <li key={step.key} className={`ds-step ds-step-${stepTone(step.state)}`}>
                <span className="ds-step-index" aria-hidden="true">{index + 1}</span>
                <span>
                  <span className="ds-step-name">{step.label}</span>{" "}
                  <StateBadge state={step.state} />
                  <span className="ds-step-desc" style={{ display: "block" }}>
                    {step.description}
                    {step.detail ? <> · {step.detail}</> : null}
                  </span>
                </span>
                <span className="ds-step-actions">
                  {TRANSITIONS.map((action) => (
                    <button
                      key={action}
                      type="button"
                      className={`ds-btn ds-btn-small ${action === "fail" ? "ds-btn-danger" : "ds-btn-secondary"}`}
                      disabled={!selectedRun || busy !== ""}
                      onClick={() => void transition(step.key, action)}
                    >
                      {action}
                    </button>
                  ))}
                </span>
              </li>
            ))}
          </ol>
          <p style={{ marginTop: 12 }}>
            Transitions are sent to the backend and the lists refresh afterwards; if a transition is
            rejected (for example, completing a step that was never started), the error is shown above
            and the displayed state is unchanged.
          </p>
        </section>
      </>
    );
  }

  function renderApprovals() {
    const set = (key: string) => setField(setApprovalForm, key);
    return (
      <div className="ds-grid-wide">
        <section className="ds-card">
          <h2>Request approval</h2>
          <p>
            The backend should bind the request to a fingerprint of the change under review. Approvers
            must compare that fingerprint with what they actually reviewed — if the change moves, the
            fingerprint must change and approval must be requested again.
          </p>
          <form className="ds-form" onSubmit={(event) => void onRequestApproval(event)}>
            <div className="ds-field">
              <label htmlFor="approval-run">Run</label>
              <select id="approval-run" className="ds-select" required value={approvalForm["runId"] ?? (selectedRun ? rowId(selectedRun) : "")} onChange={(event) => set("runId")(event.target.value)}>
                {runOptions}
              </select>
              {runs.length === 0 ? <small>No runs loaded — approval cannot be requested yet.</small> : null}
            </div>
            <div className="ds-field">
              <label htmlFor="approval-step">Step</label>
              <select id="approval-step" className="ds-select" value={approvalForm["stepKey"] ?? "SWAGGER_CHANGE"} onChange={(event) => set("stepKey")(event.target.value)}>
                {STEPS.map((step) => (
                  <option key={step.key} value={step.key}>{step.label}</option>
                ))}
              </select>
            </div>
            <Field id="approval-reason" label="Reason / what changed" textarea value={approvalForm["reason"] ?? ""} onChange={set("reason")} placeholder="Example: Contract v3 adds optional field; BDD suite green; requesting production approval." />
            <button type="submit" className="ds-btn" disabled={busy === "request-approval" || runs.length === 0}>
              {busy === "request-approval" ? "Requesting…" : "Request approval"}
            </button>
          </form>
        </section>
        <section>
          <h2 className="ds-section-title">Approval requests</h2>
          {approvals.length === 0 ? (
            <EmptyState>
              No approval requests returned by the API. {secondaryError ? "The approvals load failed, so this may not mean none exist." : "Request one for a run that has reached the approval step."}
            </EmptyState>
          ) : (
            <ul className="ds-list">
              {approvals.map((approval) => {
                const id = rowId(approval);
                const fingerprint = field(approval, "fingerprint");
                const state = field(approval, "state", "status", "decision");
                const decided = ["approved", "rejected"].includes(state.toLowerCase());
                return (
                  <li key={id} className="ds-list-item">
                    <div className="ds-row-between">
                      <span className="ds-item-title ds-mono">{id}</span>
                      {state ? <StateBadge state={state} /> : <Badge tone="warning">awaiting decision</Badge>}
                    </div>
                    <dl className="ds-kv">
                      <dt>Run</dt>
                      <dd className="ds-mono">{field(approval, "runId") || "not returned"}</dd>
                      <dt>Step</dt>
                      <dd>{field(approval, "stepKey", "step") || "not returned"}</dd>
                      <dt>Requested by</dt>
                      <dd>{field(approval, "requestedBy", "requester") || "not returned"}</dd>
                      <dt>Fingerprint</dt>
                      <dd className="ds-mono ds-fingerprint" title={fingerprint || undefined}>
                        {fingerprint ? (
                          <>{fingerprintShort(fingerprint)}<br /><small>{fingerprint}</small></>
                        ) : (
                          "No fingerprint returned — do not approve blind; ask the backend to supply one."
                        )}
                      </dd>
                      {field(approval, "reason") ? (
                        <>
                          <dt>Reason</dt>
                          <dd>{field(approval, "reason")}</dd>
                        </>
                      ) : null}
                    </dl>
                    {!decided ? (
                      <div className="ds-row">
                        <button type="button" className="ds-btn ds-btn-approve ds-btn-small" disabled={busy !== ""} onClick={() => void decideApproval(approval, "approved")}>
                          Approve fingerprint {fingerprintShort(fingerprint)}
                        </button>
                        <button type="button" className="ds-btn ds-btn-danger ds-btn-small" disabled={busy !== ""} onClick={() => void decideApproval(approval, "rejected")}>
                          Reject
                        </button>
                      </div>
                    ) : (
                      <p className="ds-item-meta">Decision recorded by the backend; this UI does not allow re-deciding here.</p>
                    )}
                  </li>
                );
              })}
            </ul>
          )}
        </section>
      </div>
    );
  }

  function contractDiffPanel() {
    return (
      <ToolPanel
        title="Contract diff"
        description="Paste the old and new Swagger/OpenAPI documents. The backend reports added, removed and changed operations — breaking changes should block the contract step until reviewed."
        buttonLabel="Diff contracts"
        busy={busy === "contract-diff"}
        result={toolResults["contract-diff"] ?? ""}
        error={toolErrors["contract-diff"] ?? ""}
        onRun={() =>
          void runTool("contract-diff", "/developer-studio/tools/contract-diff", {
            oldText: toolField("contractOld"),
            newText: toolField("contractNew"),
          })
        }
      >
        <Field id="contract-old" label="Old contract" textarea mono value={toolField("contractOld")} onChange={setToolField("contractOld")} placeholder="Example: paste the previous swagger.yaml / openapi.json here" />
        <Field id="contract-new" label="New contract" textarea mono value={toolField("contractNew")} onChange={setToolField("contractNew")} placeholder="Example: paste the proposed swagger.yaml / openapi.json here" />
      </ToolPanel>
    );
  }

  function postmanMergePanel() {
    return (
      <ToolPanel
        title="Postman merge"
        description="Merge a generated Postman collection into the existing one. Existing hand-written requests and tests should be preserved; review the merged output before committing it."
        buttonLabel="Merge collections"
        busy={busy === "postman-merge"}
        result={toolResults["postman-merge"] ?? ""}
        error={toolErrors["postman-merge"] ?? ""}
        onRun={() =>
          void runTool("postman-merge", "/developer-studio/tools/postman-merge", {
            existingJson: toolField("postmanExisting"),
            generatedJson: toolField("postmanGenerated"),
          })
        }
      >
        <Field id="postman-existing" label="Existing collection JSON" textarea mono value={toolField("postmanExisting")} onChange={setToolField("postmanExisting")} placeholder='Example: {"info": {"name": "Payments"}, "item": []}' />
        <Field id="postman-generated" label="Generated collection JSON" textarea mono value={toolField("postmanGenerated")} onChange={setToolField("postmanGenerated")} placeholder='Example: {"info": {"name": "Payments (generated)"}, "item": []}' />
      </ToolPanel>
    );
  }

  function branchResolverPanel(idPrefix: string) {
    return (
      <ToolPanel
        title="Branch resolver"
        description="Resolve the release branch for a fix version from the component's branch pattern, instead of guessing branch names by hand."
        buttonLabel="Resolve branch"
        busy={busy === "resolve-branch"}
        result={toolResults["resolve-branch"] ?? ""}
        error={toolErrors["resolve-branch"] ?? ""}
        onRun={() =>
          void runTool("resolve-branch", "/developer-studio/tools/resolve-branch", {
            fixVersion: toolField("branchFixVersion"),
            pattern: toolField("branchPattern") || "release/{fixVersion}",
            existingBranches: [],
          })
        }
      >
        <Field id={`${idPrefix}-fix-version`} label="Fix version" mono value={toolField("branchFixVersion")} onChange={setToolField("branchFixVersion")} placeholder="Example: 2026.02" />
        <Field id={`${idPrefix}-pattern`} label="Release branch pattern" mono value={toolField("branchPattern")} onChange={setToolField("branchPattern")} placeholder="Example: release/{fixVersion}" hint="Leave blank to use the selected component's stored pattern, if the backend supports it." />
        <div className="ds-field">
          <label htmlFor={`${idPrefix}-component`}>Component (optional)</label>
          <select id={`${idPrefix}-component`} className="ds-select" value={toolField("branchComponentId")} onChange={(event) => setToolField("branchComponentId")(event.target.value)}>
            {componentOptions}
          </select>
        </div>
      </ToolPanel>
    );
  }

  /**
   * Shared prompt builder, parameterised per studio so Stylus and
   * Devin/Copilot keep separate inputs/results instead of sharing state.
   */
  function promptPanel(
    idPrefix: string,
    variant: { keyPrefix: string; title: string; description: string; contextLabel: string; contextPlaceholder: string },
  ) {
    const k = variant.keyPrefix;
    return (
      <ToolPanel
        title={variant.title}
        description={variant.description}
        buttonLabel="Build prompt"
        busy={busy === `${k}-prompt`}
        result={toolResults[`${k}-prompt`] ?? ""}
        error={toolErrors[`${k}-prompt`] ?? ""}
        onRun={() =>
          void runTool(`${k}-prompt`, "/developer-studio/tools/prompt", {
            storyKey: toolField(`${k}StoryKey`) || (selectedStory ? field(selectedStory, "key") : ""),
            title: toolField(`${k}Task`),
            description: toolField(`${k}Context`),
            acceptanceCriteria: (selectedStory ? field(selectedStory, "acceptanceCriteria") : "").split("\n").filter(Boolean),
          })
        }
      >
        <Field id={`${idPrefix}-story-key`} label="Story key" mono value={toolField(`${k}StoryKey`)} onChange={setToolField(`${k}StoryKey`)} placeholder="Example: PAY-1234" hint={selectedStory ? `Selected story: ${field(selectedStory, "key")} — its acceptance criteria are included automatically.` : "Link a story above to include its acceptance criteria automatically."} />
        <Field id={`${idPrefix}-task`} label="Task" textarea value={toolField(`${k}Task`)} onChange={setToolField(`${k}Task`)} placeholder="Example: Implement the idempotency-key check in the payment creation endpoint." />
        <Field id={`${idPrefix}-context`} label={variant.contextLabel} textarea value={toolField(`${k}Context`)} onChange={setToolField(`${k}Context`)} placeholder={variant.contextPlaceholder} />
      </ToolPanel>
    );
  }

  /* --------------------- individual tool studios --------------------- */

  /** Match a tool to a backend connector row by name fragments; undefined = not returned. */
  function connectorFor(tool: ToolStudioDefinition): Row | undefined {
    const tokens = CONNECTOR_TOKENS[tool.id] ?? [];
    if (tokens.length === 0) return undefined;
    return connectors.find((connector) => {
      const haystack = [field(connector, "name"), field(connector, "id"), field(connector, "key"), field(connector, "type")]
        .join(" ")
        .toLowerCase();
      return tokens.some((token) => haystack.includes(token));
    });
  }

  function recentToolRuns(tool: ToolStudioDefinition): Row[] {
    return toolRuns
      .filter((run) => {
        const name = field(run, "tool", "toolId", "toolName", "name").toLowerCase();
        return name === tool.id || name === tool.label.toLowerCase() || name.includes(tool.id);
      })
      .slice(0, 5);
  }

  /**
   * Shared shell for every individual studio: purpose, inputs, outputs,
   * approvals, honest connection status, optional story/run link, the
   * studio's own panels, then its recent standalone tool runs.
   * Invoked as a plain function (not JSX) so child inputs never remount.
   */
  function ToolStudioShell(tool: ToolStudioDefinition, children: ReactNode) {
    const connector = connectorFor(tool);
    const configured = connector ? connectorConfigured(connector) : false;
    const recent = recentToolRuns(tool);
    return (
      <>
        <section className="ds-card ds-tool-shell">
          <div className="ds-row-between">
            <h2>{tool.label}</h2>
            <span className="ds-row">
              <Badge tone="info">{tool.group}</Badge>
              {tool.stepKey ? <Badge tone="muted">Pipeline: {stepLabel(tool.stepKey)}</Badge> : null}
              {tool.id === "connections" ? (
                <Badge tone={connectors.length > 0 ? "info" : "warning"}>
                  {connectors.length} connector{connectors.length === 1 ? "" : "s"} returned
                </Badge>
              ) : connector ? (
                configured ? <Badge tone="success">connector configured</Badge> : <Badge tone="warning">connector not configured</Badge>
              ) : (
                <Badge tone="warning">connector not returned / unconfigured</Badge>
              )}
            </span>
          </div>
          <p>{tool.purpose}</p>
          <div className="ds-tool-meta">
            <div>
              <h3>Inputs</h3>
              <ul className="ds-tool-meta-list">
                {tool.inputs.map((input) => <li key={input}>{input}</li>)}
              </ul>
            </div>
            <div>
              <h3>Outputs / artifacts</h3>
              <ul className="ds-tool-meta-list">
                {tool.outputs.map((output) => <li key={output}>{output}</li>)}
              </ul>
            </div>
            <div>
              <h3>Approvals needed</h3>
              <p>{tool.approval}</p>
            </div>
            <div>
              <h3>Connection status</h3>
              <p>
                {tool.id === "connections"
                  ? connectors.length > 0
                    ? "Each connector is listed separately below with its own state, exactly as returned by the backend."
                    : "No connectors were returned by the backend, so none can be shown as configured."
                  : connector
                    ? `${field(connector, "name", "id", "key")} — ${configured ? "configured" : "not configured"}${field(connector, "status", "state") ? ` (status: ${field(connector, "status", "state")})` : ""}, as returned by the backend.`
                    : `No ${tool.connector} connector was returned by the backend, so treat it as unconfigured — this studio does not claim a live connection.`}
              </p>
            </div>
          </div>
          <div className="ds-grid ds-tool-link">
            <div className="ds-field">
              <label htmlFor={`${tool.id}-link-story`}>Link to story (optional)</label>
              <select
                id={`${tool.id}-link-story`}
                className="ds-select"
                value={selectedStoryId}
                onChange={(event) => setSelectedStoryId(event.target.value)}
              >
                {storyOptions}
              </select>
              <small>Shared across studios and the unified workspace; tool calls carry it so runs are recorded against the story.</small>
            </div>
            <div className="ds-field">
              <label htmlFor={`${tool.id}-link-run`}>Link to pipeline run (optional)</label>
              <select
                id={`${tool.id}-link-run`}
                className="ds-select"
                value={selectedRunId}
                onChange={(event) => setSelectedRunId(event.target.value)}
              >
                {runOptions}
              </select>
              <small>Leave empty to use this tool standalone, outside any pipeline run.</small>
            </div>
          </div>
        </section>

        <div style={{ marginTop: 16 }}>{children}</div>

        <section className="ds-card" style={{ marginTop: 16 }}>
          <h2>Recent {tool.label} runs</h2>
          {toolRunsError ? (
            <p>Tool runs could not be loaded ({toolRunsError}), so recent runs cannot be shown — this does not mean none exist.</p>
          ) : recent.length === 0 ? (
            <p>No recent tool runs for this tool were returned by the backend.</p>
          ) : (
            <ul className="ds-list">
              {recent.map((run) => (
                <li key={rowId(run)} className="ds-list-item">
                  <div className="ds-row-between">
                    <span className="ds-item-title">{field(run, "action") || "tool run"}</span>
                    {field(run, "state", "status") ? <StateBadge state={field(run, "state", "status")} /> : <Badge tone="muted">state not returned</Badge>}
                  </div>
                  <div className="ds-item-meta">
                    {field(run, "summary", "detail") || "No summary returned."}
                    {field(run, "storyId", "storyKey") ? <> · Story {field(run, "storyId", "storyKey")}</> : null}
                    {field(run, "runId") ? <> · Run <span className="ds-mono">{field(run, "runId")}</span></> : null}
                    {field(run, "createdAt") ? <> · {field(run, "createdAt")}</> : null}
                  </div>
                </li>
              ))}
            </ul>
          )}
        </section>
      </>
    );
  }

  function studio(id: string, children: ReactNode) {
    const tool = toolById(id);
    // Registry is static and ids above are checked against it in tests;
    // fall back to bare panels rather than crashing if it ever drifts.
    return tool ? ToolStudioShell(tool, children) : <>{children}</>;
  }

  function renderJiraStudio() {
    const raw = toolResults["jira-analyze"] ?? "";
    const criteria = stringListFromResult(raw, ["acceptanceCriteria", "criteria", "acceptance_criteria"]);
    const missing = stringListFromResult(raw, ["missingInfo", "missingInformation", "missing", "gaps", "questions"]);
    return studio(
      "jira",
      <section className="ds-card">
        <h2>Analyse story</h2>
        <p>
          Analyse the linked story on its own — acceptance criteria and missing information — without
          starting a pipeline run. Need a new story first? Create it in the unified workspace, then
          come back here.
        </p>
        <div className="ds-row">
          <button
            type="button"
            className="ds-btn"
            disabled={!selectedStoryId || busy === "jira-analyze"}
            onClick={() =>
              void runTool("jira-analyze", `/developer-studio/stories/${encodeURIComponent(selectedStoryId)}/analyze`, {}, false)
            }
          >
            {busy === "jira-analyze" ? "Analysing…" : "Analyze selected story"}
          </button>
          <button type="button" className="ds-btn ds-btn-secondary" onClick={() => setTab("My Work")}>
            Create story in My Work
          </button>
        </div>
        {!selectedStoryId ? <p style={{ marginTop: 10 }}>Link a story above to enable analysis. No story is selected, so nothing can be analysed yet.</p> : null}
        {selectedStory && field(selectedStory, "acceptanceCriteria") ? (
          <>
            <h3>Acceptance criteria on the story</h3>
            <p>{field(selectedStory, "acceptanceCriteria")}</p>
          </>
        ) : null}
        {toolErrors["jira-analyze"] ? (
          <div className="ds-banner" role="alert" style={{ marginTop: 12, marginBottom: 0 }}>
            <strong>Analysis failed.</strong> {toolErrors["jira-analyze"]} Nothing was changed by this attempt.
          </div>
        ) : null}
        {raw ? (
          <>
            <h3>Acceptance criteria from analysis</h3>
            {criteria.length > 0 ? (
              <ul className="ds-tool-meta-list">{criteria.map((item) => <li key={item}>{item}</li>)}</ul>
            ) : (
              <p>The analysis result did not return a separate acceptance-criteria list; see the full result below.</p>
            )}
            <h3>Missing information</h3>
            {missing.length > 0 ? (
              <ul className="ds-tool-meta-list">{missing.map((item) => <li key={item}>{item}</li>)}</ul>
            ) : (
              <p>No missing-information items were returned — that is the backend's answer, not a guarantee the story is complete.</p>
            )}
            <pre className="ds-result" aria-label="Jira analysis result">{raw}</pre>
          </>
        ) : null}
      </section>,
    );
  }

  function renderSwaggerStudio() {
    return studio("swagger", contractDiffPanel());
  }

  function renderPostmanStudio() {
    return studio("postman", postmanMergePanel());
  }

  function renderStylusStudio() {
    return studio(
      "stylus",
      promptPanel("stylus-prompt", {
        keyPrefix: "stylus",
        title: "Stylus prompt builder",
        description: "Build the Stylus implementation plan/prompt from the story and its acceptance criteria, with Stylus context. The output is a draft for review — not proof any code was written or tested.",
        contextLabel: "Stylus context / constraints",
        contextPlaceholder: "Example: Stylus component conventions, tokens to reuse, screens in scope; do not change the public contract.",
      }),
    );
  }

  function renderCodingAgentStudio() {
    const tool = toolById("coding-agent");
    const connector = tool ? connectorFor(tool) : undefined;
    const configured = connector ? connectorConfigured(connector) : false;
    return studio(
      "coding-agent",
      <>
        {promptPanel("agent-prompt", {
          keyPrefix: "agent",
          title: "Coding-agent prompt builder",
          description: "Prepare the prompt a Devin/Copilot session would receive, from the story and its acceptance criteria. Preparing a prompt here does not start any agent.",
          contextLabel: "Context / constraints",
          contextPlaceholder: "Example: Java 21, Spring Boot; isolated worktree; do not change the public contract; add BDD scenarios.",
        })}
        <section className="ds-card" style={{ marginTop: 16 }}>
          <h2>Approval gate &amp; honest connection state</h2>
          <p>
            <strong>Approval gate:</strong> a human approves the prepared prompt before any agent run
            is started, and the agent's changes still need normal PR review — never auto-merge.
          </p>
          <p>
            {configured
              ? "A Devin/Copilot connector was returned as configured, but this studio still only prepares and records prompts; it does not start a live agent session."
              : "No configured Devin/Copilot connector was returned by the backend, so no live agent call is possible from here — and none is faked. Prepare the prompt, record it below, and run the agent through its own approved route."}
          </p>
          <div className="ds-form">
            <Field
              id="agent-record-summary"
              label="Run summary"
              value={toolField("agentRecordSummary")}
              onChange={setToolField("agentRecordSummary")}
              placeholder="Example: Prompt prepared for PAY-1234 idempotency work; awaiting approval to start agent."
              hint="Blank uses the prompt task text above."
            />
          </div>
          <div className="ds-row" style={{ marginTop: 12 }}>
            <button
              type="button"
              className="ds-btn"
              disabled={busy === "coding-agent-record"}
              onClick={() =>
                void runTool("coding-agent-record", "/developer-studio/tools/coding-agent/runs", {
                  action: "prompt-prepared",
                  summary: toolField("agentRecordSummary") || toolField("agentTask") || "Coding-agent prompt prepared",
                  storyId: selectedStoryId || undefined,
                }, false)
              }
            >
              {busy === "coding-agent-record" ? "Recording…" : "Record standalone tool run (prompt prepared)"}
            </button>
          </div>
          {toolErrors["coding-agent-record"] ? (
            <div className="ds-banner" role="alert" style={{ marginTop: 12, marginBottom: 0 }}>
              <strong>Recording failed.</strong> {toolErrors["coding-agent-record"]}
            </div>
          ) : null}
          {toolResults["coding-agent-record"] ? (
            <pre className="ds-result" aria-label="Coding-agent tool run result">{toolResults["coding-agent-record"]}</pre>
          ) : null}
        </section>
      </>,
    );
  }

  function componentRepositories() {
    return (
      <section className="ds-card">
        <h2>Component repositories</h2>
        {components.length === 0 ? (
          <p>No components loaded, so no repositories can be listed. Create a component in Admin.</p>
        ) : (
          <ul className="ds-list">
            {components.map((component) => (
              <li key={rowId(component)} className="ds-list-item">
                <span className="ds-item-title">{field(component, "name") || rowId(component)}</span>
                <div className="ds-item-meta ds-mono">
                  repo: {field(component, "repoUrl") || "not returned"} · swagger: {field(component, "swaggerPath") || "not returned"} ·
                  branch pattern: {field(component, "releaseBranchPattern") || "not returned"}
                </div>
              </li>
            ))}
          </ul>
        )}
      </section>
    );
  }

  function renderGithubStudio() {
    return studio(
      "github",
      <>
        <div className="ds-grid-wide">
          {branchResolverPanel("github-branch")}
          <section className="ds-card">
            <h2>PR title &amp; target guidance</h2>
            <p>
              Open the PR against the resolved <strong>release branch</strong> for the fix version —
              not against a guessed branch or straight to the default branch, unless your team's
              process explicitly says so.
            </p>
            <ul className="ds-tool-meta-list">
              <li>Title: <span className="ds-mono">[PAY-1234] Short imperative summary</span> — story key first, so the PR traces back to the story.</li>
              <li>Target: the branch from the resolver (for example <span className="ds-mono">release/2026.02</span>).</li>
              <li>Body: acceptance criteria covered, contract/BDD impact, and test evidence with its honest kind.</li>
              <li><strong>Never auto-merge.</strong> A human reviewer approves and merges; this studio does not merge anything.</li>
            </ul>
          </section>
        </div>
        <div style={{ marginTop: 16 }}>{componentRepositories()}</div>
      </>,
    );
  }

  function renderJunitStudio() {
    const tool = toolById("junit");
    const connector = tool ? connectorFor(tool) : undefined;
    const configured = connector ? connectorConfigured(connector) : false;
    return studio(
      "junit",
      <section className="ds-card">
        <h2>Repo-native test plan &amp; results</h2>
        <p>
          Record the component's own test command and the results you actually got.{" "}
          {configured
            ? "A CI/build connector was returned as configured; results recorded here are still exactly what you paste — check the connector's own run for live status."
            : "No configured CI/build connector was returned, so this studio does not run tests itself — run the command in the repo/CI and paste the real output."}
        </p>
        <div className="ds-form">
          <div className="ds-field">
            <label htmlFor="junit-component">Component</label>
            <select id="junit-component" className="ds-select" value={toolField("junitComponentId")} onChange={(event) => setToolField("junitComponentId")(event.target.value)}>
              {componentOptions}
            </select>
          </div>
          <Field id="junit-command" label="Test command" mono value={toolField("junitCommand")} onChange={setToolField("junitCommand")} placeholder="Example: ./mvnw -pl payments-api test -Dtest=PaymentServiceTest" />
          <Field id="junit-results" label="Test results (paste real output)" textarea mono value={toolField("junitResults")} onChange={setToolField("junitResults")} placeholder="Example: Tests run: 42, Failures: 0, Errors: 0, Skipped: 1" hint="Paste what the run actually printed. Empty or invented results make the quality gate meaningless." />
          <Field id="junit-summary" label="Summary" value={toolField("junitSummary")} onChange={setToolField("junitSummary")} placeholder="Example: PaymentServiceTest suite green on release/2026.02." />
        </div>
        <div className="ds-row" style={{ marginTop: 12 }}>
          <button
            type="button"
            className="ds-btn"
            disabled={busy === "junit-record"}
            onClick={() =>
              void runTool("junit-record", "/developer-studio/tools/junit/runs", {
                action: "results-recorded",
                summary: toolField("junitSummary") || toolField("junitCommand") || "JUnit results recorded",
                storyId: selectedStoryId || undefined,
                componentId: toolField("junitComponentId") || undefined,
                command: toolField("junitCommand"),
                results: toolField("junitResults"),
              }, false)
            }
          >
            {busy === "junit-record" ? "Recording…" : "Record standalone tool run"}
          </button>
        </div>
        {toolErrors["junit-record"] ? (
          <div className="ds-banner" role="alert" style={{ marginTop: 12, marginBottom: 0 }}>
            <strong>Recording failed.</strong> {toolErrors["junit-record"]}
          </div>
        ) : null}
        {toolResults["junit-record"] ? (
          <pre className="ds-result" aria-label="JUnit tool run result">{toolResults["junit-record"]}</pre>
        ) : null}
      </section>,
    );
  }

  function bddPlanPanel() {
    return (
      <ToolPanel
        title="BDD plan"
        description="Turn acceptance criteria into a Gherkin scenario plan for the component's BDD repo, reusing existing features and step definitions where they fit. A plan is not a passing test run — scenarios still have to be implemented and executed."
        buttonLabel="Plan BDD scenarios"
        busy={busy === "bdd-plan"}
        result={toolResults["bdd-plan"] ?? ""}
        error={toolErrors["bdd-plan"] ?? ""}
        onRun={() =>
          void runTool("bdd-plan", "/developer-studio/tools/bdd-plan", {
            scenarioSteps: (toolField("bddCriteria") || (selectedStory ? field(selectedStory, "acceptanceCriteria") : "")).split("\n").map((s) => s.trim()).filter(Boolean),
            featureContent: toolField("bddFeatureContent"),
            stepDefinitionContent: toolField("bddStepDefinitionContent"),
          })
        }
      >
        <Field id="bdd-story-key" label="Story key" mono value={toolField("bddStoryKey")} onChange={setToolField("bddStoryKey")} placeholder="Example: PAY-1234" />
        <Field id="bdd-criteria" label="Acceptance criteria" textarea value={toolField("bddCriteria")} onChange={setToolField("bddCriteria")} placeholder="Example: Given a repeated idempotency key, then the original payment is returned." hint={selectedStory ? "Blank uses the selected story's acceptance criteria." : undefined} />
        <Field id="bdd-feature-content" label="Existing feature content (for reuse)" textarea mono value={toolField("bddFeatureContent")} onChange={setToolField("bddFeatureContent")} placeholder="Example: paste the existing .feature file so scenarios can be reused instead of duplicated." />
        <Field id="bdd-step-definitions" label="Existing step-definition content (for reuse)" textarea mono value={toolField("bddStepDefinitionContent")} onChange={setToolField("bddStepDefinitionContent")} placeholder="Example: paste existing step definitions so the plan reuses steps that already exist." />
        <div className="ds-field">
          <label htmlFor="bdd-component">Component (optional)</label>
          <select id="bdd-component" className="ds-select" value={toolField("bddComponentId")} onChange={(event) => setToolField("bddComponentId")(event.target.value)}>
            {componentOptions}
          </select>
        </div>
      </ToolPanel>
    );
  }

  function renderBddStudio() {
    return studio("bdd", bddPlanPanel());
  }

  function deploymentPanel() {
    const set = (key: string) => setField(setDeployForm, key);
    const evidence = deployForm["evidence"] ?? "UNVERIFIED";
    return (
      <section className="ds-card">
        <h2>Record deployment</h2>
        <p>
          Record what was deployed and how strong the evidence is — standalone, with a pipeline run
          and story link both optional. The three evidence kinds are deliberately distinct; pick
          the weakest one that is still true.
        </p>
        <div className="ds-row" style={{ marginBottom: 12 }}>
          {EVIDENCE_KINDS.map((kind) => (
            <span key={kind} className="ds-row" style={{ gap: 6 }}>
              <EvidenceBadge evidence={kind} />
              <small>{evidenceLabel(kind)}</small>
            </span>
          ))}
        </div>
        <form className="ds-form" onSubmit={(event) => void onRecordDeployment(event)}>
          <div className="ds-field">
            <label htmlFor="deploy-run">Run (optional)</label>
            <select id="deploy-run" className="ds-select" value={deployForm["runId"] ?? selectedRunId} onChange={(event) => set("runId")(event.target.value)}>
              {runOptions}
            </select>
            <small>Leave empty to record this deployment standalone, outside any pipeline run.</small>
          </div>
          <Field id="deploy-environment" label="Environment" required value={deployForm["environment"] ?? ""} onChange={set("environment")} placeholder="Example: production" />
          <Field id="deploy-version" label="Version / build" required mono value={deployForm["version"] ?? ""} onChange={set("version")} placeholder="Example: 2026.02.1 (build 4821)" />
          <div className="ds-field">
            <label htmlFor="deploy-evidence">Evidence kind</label>
            <select id="deploy-evidence" className="ds-select" value={evidence} onChange={(event) => set("evidence")(event.target.value)}>
              {EVIDENCE_KINDS.map((kind) => (
                <option key={kind} value={kind}>
                  {kind} — {evidenceLabel(kind)}
                </option>
              ))}
            </select>
            <small>
              Selected: <EvidenceBadge evidence={evidence} /> {evidenceLabel(evidence)}.
              {evidence === "VERIFIED"
                ? " Only choose this when a check (pipeline, smoke test, log query) actually verified the deployment."
                : evidence === "USER_CONFIRMED"
                  ? " A person confirmed it, but no independent check was run."
                  : " Nothing has been checked yet — this is the honest default."}
            </small>
          </div>
          <Field id="deploy-evidence-detail" label="Evidence detail" textarea value={deployForm["evidenceDetail"] ?? ""} onChange={set("evidenceDetail")} placeholder="Example: Smoke suite run #4821 passed; Splunk error rate unchanged for 30 minutes." hint="Link or describe the check. Required in spirit for VERIFIED — without detail, treat it as unverified." />
          <button type="submit" className="ds-btn" disabled={busy === "record-deployment"}>
            {busy === "record-deployment" ? "Recording…" : "Record deployment"}
          </button>
        </form>
      </section>
    );
  }

  function renderDeploymentStudio() {
    return studio("deployment", deploymentPanel());
  }

  function splunkComparePanel() {
    return (
      <ToolPanel
        title="Splunk compare"
        description="Compare log volume/errors between a baseline window and a candidate window (for example before vs after a deployment) in the component's Splunk index."
        buttonLabel="Compare in Splunk"
        busy={busy === "splunk-compare"}
        result={toolResults["splunk-compare"] ?? ""}
        error={toolErrors["splunk-compare"] ?? ""}
        onRun={() =>
          void runTool("splunk-compare", "/developer-studio/tools/splunk-compare", {
            baseline: parseJsonOrRaw(toolField("splunkBaseline")),
            current: parseJsonOrRaw(toolField("splunkCandidate")),
          })
        }
      >
        <Field id="splunk-index" label="Splunk index" mono value={toolField("splunkIndex")} onChange={setToolField("splunkIndex")} placeholder="Example: payments_prod" />
        <Field id="splunk-baseline" label="Baseline snapshot JSON (errorRate %, p95Ms, volume, signatures)" textarea mono value={toolField("splunkBaseline")} onChange={setToolField("splunkBaseline")} placeholder='Example: {"errorRate":0.5,"p95Ms":300,"volume":10000,"signatures":[]}' />
        <Field id="splunk-candidate" label="Current snapshot JSON" textarea mono value={toolField("splunkCandidate")} onChange={setToolField("splunkCandidate")} placeholder='Example: {"errorRate":0.6,"p95Ms":320,"volume":10200,"signatures":[]}' />
      </ToolPanel>
    );
  }

  function renderSplunkStudio() {
    return studio("splunk", splunkComparePanel());
  }

  function renderConnectionsStudio() {
    return studio("connections", renderConnections());
  }

  function renderConnections() {
    return (
      <>
        <div className="ds-notice" role="note">
          Connectors are configured on the backend, never by pasting secrets into this page:
          credentials are stored encrypted in Mongo on the backend, there is no vault, and this UI
          never collects secrets in the browser. A connector listed as unconfigured cannot be used
          by pipeline steps or tools until an administrator completes its setup — treat any step
          depending on it as blocked, not done.
        </div>
        {connectors.length === 0 ? (
          <EmptyState>
            No connectors returned by the API. {secondaryError ? "The connectors load failed, so this may not mean none are configured." : "An administrator needs to configure connectors on the backend (for example source control, issue tracker, CI, Postman and Splunk) before they appear here."}
          </EmptyState>
        ) : (
          <div className="ds-grid">
            {connectors.map((connector) => {
              const name = field(connector, "name", "id", "key") || "(unnamed connector)";
              const mode = field(connector, "mode", "type");
              const status = field(connector, "status", "state");
              const configured = connectorConfigured(connector);
              const guidance = field(connector, "setup", "setupGuidance", "guidance", "instructions", "description");
              return (
                <section key={rowId(connector) || name} className="ds-card">
                  <div className="ds-row-between">
                    <h2>{name}</h2>
                    {configured ? (
                      <Badge tone="success">configured</Badge>
                    ) : (
                      <Badge tone="warning">not configured</Badge>
                    )}
                  </div>
                  <dl className="ds-kv">
                    <dt>Mode</dt>
                    <dd>{mode || "not returned by backend"}</dd>
                    <dt>Status</dt>
                    <dd>{status || "not returned by backend"}</dd>
                  </dl>
                  {guidance ? (
                    <p>{guidance}</p>
                  ) : (
                    <p>
                      No setup guidance returned for this connector. Follow the backend deployment
                      documentation for it; do not enter credentials in the browser.
                    </p>
                  )}
                  {!configured ? (
                    <p>
                      <strong>Honest state:</strong> this connector is not usable yet. Steps or tools
                      that need it will fail or must be done manually and recorded as USER_CONFIRMED
                      or UNVERIFIED evidence, as appropriate.
                    </p>
                  ) : null}
                </section>
              );
            })}
          </div>
        )}
      </>
    );
  }

  function renderAdmin() {
    const set = (key: string) => setField(setComponentForm, key);
    return (
      <div className="ds-grid-wide">
        <section className="ds-card">
          <h2>Create component</h2>
          <p>
            A component ties a service repo to its contract, BDD suite, Postman collection and Splunk
            index so every story run uses the same sources of truth.
          </p>
          <form className="ds-form" onSubmit={(event) => void onCreateComponent(event)}>
            <Field id="component-name" label="Name" required value={componentForm["name"] ?? ""} onChange={set("name")} placeholder="Example: payments-api" />
            <Field id="component-repo" label="Repository" required mono value={componentForm["repo"] ?? ""} onChange={set("repo")} placeholder="Example: org/payments-api" />
            <Field id="component-swagger" label="Swagger / OpenAPI path" mono value={componentForm["swaggerPath"] ?? ""} onChange={set("swaggerPath")} placeholder="Example: src/main/resources/openapi.yaml" />
            <Field id="component-bdd-repo" label="BDD repository" mono value={componentForm["bddRepo"] ?? ""} onChange={set("bddRepo")} placeholder="Example: org/payments-bdd" />
            <Field id="component-bdd-dir" label="BDD feature directory" mono value={componentForm["bddFeatureDir"] ?? ""} onChange={set("bddFeatureDir")} placeholder="Example: src/test/resources/features" />
            <Field id="component-branch-pattern" label="Release branch pattern" mono value={componentForm["releaseBranchPattern"] ?? ""} onChange={set("releaseBranchPattern")} placeholder="Example: release/{fixVersion}" />
            <Field id="component-postman" label="Postman collection" value={componentForm["postmanCollection"] ?? ""} onChange={set("postmanCollection")} placeholder="Example: Payments API (collection id or name)" />
            <Field id="component-splunk" label="Splunk index" mono value={componentForm["splunkIndex"] ?? ""} onChange={set("splunkIndex")} placeholder="Example: payments_prod" />
            <Field id="component-environments" label="Environments" value={componentForm["environments"] ?? ""} onChange={set("environments")} placeholder="Example: dev, staging, production" hint="Comma-separated; sent to the API as a list." />
            <button type="submit" className="ds-btn" disabled={busy === "create-component"}>
              {busy === "create-component" ? "Creating…" : "Create component"}
            </button>
          </form>
        </section>
        <section>
          <h2 className="ds-section-title">Components</h2>
          {components.length === 0 ? (
            <EmptyState>
              No components returned by the API. {loadError ? "The load failed (see banner above), so this may not mean none exist." : "Create the first component with the form."}
            </EmptyState>
          ) : (
            <ul className="ds-list">
              {components.map((component) => (
                <li key={rowId(component)} className="ds-list-item">
                  <span className="ds-item-title">{field(component, "name") || rowId(component)}</span>
                  <dl className="ds-kv">
                    <dt>Repo</dt><dd className="ds-mono">{field(component, "repoUrl") || "not returned"}</dd>
                    <dt>Swagger</dt><dd className="ds-mono">{field(component, "swaggerPath") || "not returned"}</dd>
                    <dt>BDD</dt>
                    <dd className="ds-mono">
                      {field(component, "bddRepoUrl") || "not returned"}
                      {field(component, "bddFeatureDir") ? ` · ${field(component, "bddFeatureDir")}` : ""}
                    </dd>
                    <dt>Branch pattern</dt><dd className="ds-mono">{field(component, "releaseBranchPattern") || "not returned"}</dd>
                    <dt>Postman</dt><dd>{field(component, "postmanCollectionId") || "not returned"}</dd>
                    <dt>Splunk index</dt><dd className="ds-mono">{field(component, "splunkIndex") || "not returned"}</dd>
                    <dt>Environments</dt>
                    <dd>
                      {(() => {
                        const envs = asRecord(component)["environments"];
                        if (Array.isArray(envs)) return envs.map((item) => String(item)).join(", ") || "none returned";
                        return field(component, "environments") || "not returned";
                      })()}
                    </dd>
                  </dl>
                </li>
              ))}
            </ul>
          )}
        </section>
      </div>
    );
  }

  /* ------------------------------ shell ------------------------------ */

  return (
    <div className="ds-root">
      <header className="ds-header">
        <h1>Developer Studio</h1>
        <p>
          Unified Story Workspace for end-to-end delivery, plus each tool as its own separate
          studio (Plan / Build / Verify / Operate / System) — fingerprint-bound approvals, and
          evidence that says exactly how strong it is.
        </p>
        <nav className="ds-nav-groups" aria-label="Developer Studio sections">
          {NAV_GROUPS.map((group) => (
            <div key={group.label} className="ds-nav-group">
              <span className="ds-nav-group-label">{group.label}</span>
              <div className="ds-tabs" role="tablist" aria-label={group.label}>
                {group.tabs.map((name) => (
                  <button
                    key={name}
                    type="button"
                    role="tab"
                    aria-selected={tab === name}
                    className="ds-tab"
                    onClick={() => setTab(name)}
                  >
                    {name}
                  </button>
                ))}
              </div>
            </div>
          ))}
        </nav>
      </header>

      <main className="ds-main">
        <div className="ds-row-between" style={{ marginBottom: 14 }}>
          <span className="ds-item-meta" aria-live="polite">
            {loading
              ? "Loading stories, components and runs from the API…"
              : `${stories.length} stories · ${components.length} components · ${runs.length} runs · ${approvals.length} approvals · ${connectors.length} connectors · ${toolRuns.length} tool runs (as returned by the API)`}
          </span>
          <button type="button" className="ds-btn ds-btn-secondary ds-btn-small" disabled={loading} onClick={() => void load()}>
            Refresh
          </button>
        </div>

        {loadError ? (
          <div className="ds-banner" role="alert">
            <strong>Data could not be loaded.</strong> {loadError}
          </div>
        ) : null}
        {secondaryError ? (
          <div className="ds-banner" role="alert">
            <strong>Some panels could not be loaded.</strong> {secondaryError}
          </div>
        ) : null}
        {notice ? (
          <div className={notice.startsWith("Failed:") ? "ds-banner" : "ds-notice"} role="status">
            {notice}
          </div>
        ) : null}

        {tab === "Overview" ? renderOverview() : null}
        {tab === "My Work" ? renderMyWork() : null}
        {tab === "Pipelines" ? renderPipelines() : null}
        {tab === "Jira Studio" ? renderJiraStudio() : null}
        {tab === "Swagger Studio" ? renderSwaggerStudio() : null}
        {tab === "Postman Studio" ? renderPostmanStudio() : null}
        {tab === "Stylus Studio" ? renderStylusStudio() : null}
        {tab === "Devin/Copilot Studio" ? renderCodingAgentStudio() : null}
        {tab === "GitHub Studio" ? renderGithubStudio() : null}
        {tab === "JUnit Studio" ? renderJunitStudio() : null}
        {tab === "BDD Studio" ? renderBddStudio() : null}
        {tab === "Deployment Studio" ? renderDeploymentStudio() : null}
        {tab === "Splunk Studio" ? renderSplunkStudio() : null}
        {tab === "Connections Studio" ? renderConnectionsStudio() : null}
        {tab === "Approvals" ? renderApprovals() : null}
        {tab === "Admin" ? renderAdmin() : null}
      </main>
    </div>
  );
}

export default DeveloperStudio;
