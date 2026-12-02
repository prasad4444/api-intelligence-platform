import { describe, it, expect } from "vitest";
import { sanitizeHtml } from "./sanitizeHtml";

describe("sanitizeHtml", () => {
  it("keeps tables and harmless formatting", () => {
    const out = sanitizeHtml(
      '<table><tr><td>Type</td><td>Code</td><td>Details</td></tr><tr><td>error</td><td>invalidRequest</td><td>Missing or invalid Parameters</td></tr></table>',
    );
    expect(out).toContain("<table>");
    expect(out).toContain("<td>invalidRequest</td>");
    expect(out).toContain("Missing or invalid Parameters");
  });

  it("drops scripts, iframes, styles and event handlers entirely", () => {
    const out = sanitizeHtml(
      'Safe text<script>alert(1)</script><iframe src="https://example.com"></iframe><p onclick="alert(1)">Click</p><style>p{color:red}</style>',
    );
    expect(out).not.toContain("<script");
    expect(out).not.toContain("<iframe");
    expect(out).not.toContain("<style");
    expect(out).not.toContain("onclick");
    expect(out).not.toContain("alert(1)");
    expect(out).toContain("Safe text");
    expect(out).toContain("Click");
  });

  it("blocks javascript: and data: links but keeps https links", () => {
    const out = sanitizeHtml(
      '<a href="https://example.com/docs">docs</a> <a href="javascript:alert(1)">bad</a> <a href="data:text/html,<script>alert(1)</script>">bad2</a>',
    );
    expect(out).toContain('href="https://example.com/docs"');
    expect(out).not.toContain("javascript:");
    expect(out).not.toContain("data:text/html");
    expect(out).toContain(">bad<");
  });

  it("unwraps unknown tags but keeps their text", () => {
    const out = sanitizeHtml('<font color="red">Hello</font> <center>World</center>');
    expect(out).not.toContain("<font");
    expect(out).not.toContain("<center");
    expect(out).toContain("Hello");
    expect(out).toContain("World");
  });

  it("leaves plain text unchanged", () => {
    expect(sanitizeHtml("Successful operation.")).toBe("Successful operation.");
    expect(sanitizeHtml("")).toBe("");
  });
});
