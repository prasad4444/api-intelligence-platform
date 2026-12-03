import { describe, expect, it } from "vitest";
import { apiOperationDiagrams } from "./github-api-diagrams";

describe("GitHub API diagrams", () => {
  it("shows documented response alternatives without treating source as Mermaid syntax", () => {
    const diagrams = apiOperationDiagrams({
      request: { method: "GET", url: '{{baseUrl}}/items/{{path_id}}\nclick endpoint "javascript:alert(1)"' },
      response: [{ code: 200 }, { code: 404 }, { code: 200 }, { code: 999 }],
    });

    expect(diagrams.flow).toContain('endpoint --> response0["HTTP 200"]');
    expect(diagrams.flow).toContain('endpoint --> response1["HTTP 404"]');
    expect(diagrams.sequence).toContain("alt HTTP 200");
    expect(diagrams.sequence).toContain("else HTTP 404");
    expect(diagrams.sequence).toMatch(/\n  end$/);
    for (const source of Object.values(diagrams)) {
      expect(source).toContain("GET /items/{{path_id}}");
      expect(source).not.toContain("\nclick");
      expect(source).not.toContain("javascript:");
      expect(source).not.toContain("999");
    }
  });

  it("uses a generic response when no status is documented", () => {
    const { flow, sequence } = apiOperationDiagrams({ request: { method: "POST", url: "/items" } });
    expect(flow).toContain('response0["HTTP response"]');
    expect(sequence).toContain("API-->>Client: HTTP response");
    expect(sequence).not.toContain("alt ");
  });
});
