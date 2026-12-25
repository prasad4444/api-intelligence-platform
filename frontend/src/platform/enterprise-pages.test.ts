import { describe, expect, it } from "vitest";
import { toDefinition } from "./EnterprisePages";
import { validatePipeline } from "./pipeline";

describe("pipeline canvas model", () => {
  it("converts canvas nodes to backend definition", () => {
    const d = toDefinition([
      { id: "a", type: "OPENAPI_VALIDATE", x: 0, y: 0, dependsOn: [] },
      { id: "b", type: "DEVIN", x: 200, y: 0, dependsOn: ["a"] },
    ], "My Pipe");
    expect(d.id).toBe("my-pipe");
    expect(d.nodes[1].dependsOn).toEqual(["a"]);
    expect(validatePipeline(d.nodes)).toEqual([]);
  });
  it("detects cycles from canvas wiring", () => {
    expect(validatePipeline([
      { id: "a", type: "APPROVAL", dependsOn: ["b"] },
      { id: "b", type: "DEVIN", dependsOn: ["a"] },
    ]).join(" ")).toContain("cycle");
  });
});
