import { describe, expect, it } from "vitest";
import {
  NAV_GROUPS,
  STEPS,
  TOOL_STUDIOS,
  classifyHint,
  evidenceLabel,
  evidenceTone,
  fingerprintShort,
  progressPercent,
  stepLabel,
  stepTone,
  toolById,
  toolsInGroup,
} from "./developer-studio-model";

describe("STEPS", () => {
  it("has exactly 12 steps with unique keys and non-empty labels", () => {
    expect(STEPS).toHaveLength(12);
    expect(new Set(STEPS.map((s) => s.key)).size).toBe(12);
    for (const step of STEPS) {
      expect(step.key.length).toBeGreaterThan(0);
      expect(step.label.length).toBeGreaterThan(0);
    }
  });

  it("starts at Jira analysis and ends at Splunk verification", () => {
    expect(STEPS[0]?.key).toBe("JIRA_ANALYSIS");
    expect(STEPS[11]?.key).toBe("SPLUNK_VERIFICATION");
  });
});

describe("progressPercent", () => {
  it("returns 0 for no steps instead of NaN", () => {
    expect(progressPercent([])).toBe(0);
  });

  it("counts completed, approved and skipped as finished", () => {
    expect(
      progressPercent([
        { state: "completed" },
        { state: "approved" },
        { state: "skipped" },
        { state: "running" },
      ]),
    ).toBe(75);
  });

  it("accepts status fields and bare strings, case-insensitively", () => {
    expect(progressPercent([{ status: "COMPLETED" }, "pending"])).toBe(50);
    expect(progressPercent(["completed", "completed"])).toBe(100);
    expect(progressPercent([{ state: "blocked" }, { state: "failed" }])).toBe(0);
  });
});

describe("stepTone", () => {
  it("maps success, warning, error and info states", () => {
    expect(stepTone("completed")).toBe("success");
    expect(stepTone("approved")).toBe("success");
    expect(stepTone("blocked")).toBe("warning");
    expect(stepTone("awaiting_approval")).toBe("warning");
    expect(stepTone("failed")).toBe("error");
    expect(stepTone("rejected")).toBe("error");
    expect(stepTone("running")).toBe("info");
    expect(stepTone("in_progress")).toBe("info");
  });

  it("treats pending, skipped, unknown and empty as muted", () => {
    expect(stepTone("pending")).toBe("muted");
    expect(stepTone("skipped")).toBe("muted");
    expect(stepTone("something-else")).toBe("muted");
    expect(stepTone("")).toBe("muted");
    expect(stepTone(null)).toBe("muted");
    expect(stepTone(undefined)).toBe("muted");
  });
});

describe("evidenceLabel / evidenceTone", () => {
  it("keeps the three evidence kinds visibly distinct", () => {
    expect(evidenceLabel("VERIFIED")).toBe("Verified evidence");
    expect(evidenceLabel("USER_CONFIRMED")).toContain("not independently verified");
    expect(evidenceLabel("UNVERIFIED")).toContain("Unverified");
    expect(evidenceTone("VERIFIED")).toBe("success");
    expect(evidenceTone("USER_CONFIRMED")).toBe("warning");
    expect(evidenceTone("UNVERIFIED")).toBe("error");
  });

  it("does not upgrade missing or unknown evidence", () => {
    expect(evidenceLabel("")).toBe("Evidence not recorded");
    expect(evidenceLabel(null)).toBe("Evidence not recorded");
    expect(evidenceTone("made-up")).toBe("muted");
  });
});

describe("fingerprintShort", () => {
  it("shortens long fingerprints to head and tail", () => {
    expect(fingerprintShort("abcdef0123456789fedcba")).toBe("abcdef01…dcba");
  });

  it("passes short values through and labels empty ones", () => {
    expect(fingerprintShort("abc123")).toBe("abc123");
    expect(fingerprintShort("  abc123  ")).toBe("abc123");
    expect(fingerprintShort("")).toBe("no fingerprint");
    expect(fingerprintShort(null)).toBe("no fingerprint");
    expect(fingerprintShort(undefined)).toBe("no fingerprint");
  });
});

describe("classifyHint", () => {
  it("classifies common story text", () => {
    expect(classifyHint("Fix regression in checkout")).toBe("bug");
    expect(classifyHint("Update the OpenAPI contract for /orders")).toBe("contract");
    expect(classifyHint("Deploy to production and check Splunk")).toBe("deployment");
    expect(classifyHint("Add BDD scenario coverage")).toBe("quality");
    expect(classifyHint("How should we handle retries?")).toBe("question");
    expect(classifyHint("Add support for bulk export")).toBe("feature");
  });

  it("falls back to general for empty or unmatched text", () => {
    expect(classifyHint("")).toBe("general");
    expect(classifyHint(null)).toBe("general");
    expect(classifyHint("Weekly sync notes")).toBe("general");
  });
});

describe("stepLabel", () => {
  it("resolves known keys and echoes unknown ones", () => {
    expect(stepLabel("GITHUB_PR")).toBe("GitHub PR");
    expect(stepLabel("not-a-step")).toBe("not-a-step");
  });
});

describe("TOOL_STUDIOS registry", () => {
  it("has exactly 11 tools with unique ids and labels", () => {
    expect(TOOL_STUDIOS).toHaveLength(11);
    expect(new Set(TOOL_STUDIOS.map((t) => t.id)).size).toBe(11);
    expect(new Set(TOOL_STUDIOS.map((t) => t.label)).size).toBe(11);
  });

  it("groups tools Plan / Build / Verify / Operate / System as specified", () => {
    expect(toolsInGroup("Plan").map((t) => t.id)).toEqual(["jira"]);
    expect(toolsInGroup("Build").map((t) => t.id)).toEqual([
      "swagger",
      "postman",
      "stylus",
      "coding-agent",
      "github",
    ]);
    expect(toolsInGroup("Verify").map((t) => t.id)).toEqual(["junit", "bdd"]);
    expect(toolsInGroup("Operate").map((t) => t.id)).toEqual(["deployment", "splunk"]);
    expect(toolsInGroup("System").map((t) => t.id)).toEqual(["connections"]);
  });

  it("gives every tool purpose, inputs, outputs, approval and connector", () => {
    for (const tool of TOOL_STUDIOS) {
      expect(tool.purpose.length).toBeGreaterThan(0);
      expect(tool.inputs.length).toBeGreaterThan(0);
      expect(tool.outputs.length).toBeGreaterThan(0);
      expect(tool.approval.length).toBeGreaterThan(0);
      expect(tool.connector.length).toBeGreaterThan(0);
    }
  });

  it("maps tools to real pipeline steps, connections excepted", () => {
    const stepKeys = new Set(STEPS.map((s) => s.key));
    for (const tool of TOOL_STUDIOS) {
      if (tool.id === "connections") expect(tool.stepKey).toBeUndefined();
      else expect(stepKeys.has(tool.stepKey as string)).toBe(true);
    }
    expect(toolById("github")?.stepKey).toBe("GITHUB_PR");
    expect(toolById("coding-agent")?.label).toBe("Devin/Copilot Studio");
  });

  it("toolById returns undefined for unknown ids", () => {
    expect(toolById("nope")).toBeUndefined();
    expect(toolById("")).toBeUndefined();
  });
});

describe("NAV_GROUPS", () => {
  it("keeps the unified workspace first and groups the studios", () => {
    expect(NAV_GROUPS.map((g) => g.label)).toEqual([
      "Unified Story Workspace",
      "Plan",
      "Build",
      "Verify",
      "Operate",
      "System",
    ]);
    expect(NAV_GROUPS[0]?.tabs).toEqual(["Overview", "My Work", "Pipelines"]);
    expect(NAV_GROUPS[5]?.tabs).toEqual(["Connections Studio", "Approvals", "Admin"]);
  });

  it("contains every tool studio exactly once, with no duplicate tabs", () => {
    const tabs = NAV_GROUPS.flatMap((g) => [...g.tabs]);
    expect(new Set(tabs).size).toBe(tabs.length);
    for (const tool of TOOL_STUDIOS) {
      expect(tabs.filter((tab) => tab === tool.label)).toHaveLength(1);
    }
    // 5 unified/system tabs + 11 individual studios.
    expect(tabs).toHaveLength(16);
  });

  it("places each studio under its registry group", () => {
    for (const tool of TOOL_STUDIOS) {
      const group = NAV_GROUPS.find((g) => (g.tabs as readonly string[]).includes(tool.label));
      expect(group?.label).toBe(tool.group);
    }
  });
});
