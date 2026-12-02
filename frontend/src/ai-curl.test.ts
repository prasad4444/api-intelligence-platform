import { describe, expect, it } from "vitest";
import { exportAiCurl, importAiCurl, importLiveAiCurl } from "./ai-curl";

describe("Stylus cURL templates", () => {
  it("round-trips method, body and vault references without credentials", () => {
    const generated = exportAiCurl("https://company.example/stylus/chat", "POST",
      {"X-Internal-Key":"{{vault:stylus-key}}"}, '{"message":"{{prompt}}"}', "BEARER", "stylus-token");
    expect(importAiCurl(generated)).toMatchObject({
      method:"POST", authType:"BEARER", secretRef:"stylus-token", headers:{"X-Internal-Key":"{{vault:stylus-key}}"},
    });
  });

  it("rejects literal authorization, cookies, file access and shell expressions", () => {
    const base = "curl 'https://company.example/stylus'";
    for (const suffix of [
      " -H 'Authorization: Bearer sensitive-value'", " -H 'Cookie: sid=sensitive-value'",
      " --data-binary '@/etc/passwd'", " $(cat example)", 
      " --data-raw '{\"message\":\"{{prompt}}\",\"access_token\":\"sensitive-value\"}'",
    ]) expect(() => importAiCurl(base + suffix)).toThrow();
  });
});

describe("Live cURL import (Network tab)", () => {
  it("captures a Chrome-style copy: token to credential, sensitive headers to vault refs, cookies dropped", () => {
    const imported = importLiveAiCurl(
      "curl 'https://gateway.example.com/v1/chat' \\\n" +
      "  -H 'Content-Type: application/json' \\\n" +
      "  -H 'Accept: application/json' \\\n" +
      "  -H 'Authorization: Bearer sk-live-token-123' \\\n" +
      "  -H 'X-Internal-Key: secret-key-value' \\\n" +
      "  -H 'Cookie: session=abc123' \\\n" +
      "  -H 'User-Agent: Mozilla/5.0' \\\n" +
      "  --data-raw '{\"messages\":[{\"role\":\"user\",\"content\":\"Hello\"}]}' \\\n" +
      "  --compressed",
    );
    expect(imported.url).toBe("https://gateway.example.com/v1/chat");
    expect(imported.method).toBe("POST");
    expect(imported.authType).toBe("BEARER");
    expect(imported.credential).toBe("sk-live-token-123");
    expect(imported.secretRef).toBe("");
    expect(imported.headers["Content-Type"]).toBe("application/json");
    expect(imported.headers["Accept"]).toBe("application/json");
    expect(imported.headers["X-Internal-Key"]).toMatch(/^\{\{vault:ai-header-x-internal-key-[0-9a-f]{8}\}\}$/);
    expect(imported.headerSecrets).toHaveLength(1);
    expect(imported.headerSecrets[0].value).toBe("secret-key-value");
    expect(imported.displayHeaders["Authorization"]).toBe("Bearer ••••");
    expect(imported.displayHeaders["X-Internal-Key"]).toBe(imported.headers["X-Internal-Key"]);
    expect(imported.dropped).toEqual(expect.arrayContaining(["Cookie", "User-Agent"]));
    expect(imported.bodyIsJson).toBe(true);
    expect(imported.hasPromptPlaceholder).toBe(false);
    expect(imported.body).toContain('"content": "Hello"');
    expect(imported.notes.join(" ")).toMatch(/Cookie header was not imported/);
    expect(imported.notes.join(" ")).toMatch(/{{prompt}}/);
  });

  it("decodes Firefox-style $'...' bodies", () => {
    // Firefox escapes the backslash, so the pasted command carries \\n and
    // the decoded JSON keeps the \n escape inside the string value.
    const imported = importLiveAiCurl(
      `curl 'https://gateway.example.com/v1/chat' -H 'Authorization: Bearer tok' --data-raw $'{"messages":[{"role":"user","content":"line1\\\\nline2"}]}'`,
    );
    expect(imported.body).toContain('"content": "line1\\nline2"');
  });

  it("keeps a non-JSON body out of the template with a note", () => {
    const imported = importLiveAiCurl(
      "curl 'https://gateway.example.com/v1/chat' -H 'Authorization: Bearer tok' --data-urlencode 'prompt=hello%20world'",
    );
    expect(imported.method).toBe("POST");
    expect(imported.body).toBe("");
    expect(imported.bodyIsJson).toBe(false);
    expect(imported.notes.join(" ")).toMatch(/not a JSON object/);
  });

  it("ignores transport flags and infers POST from a body", () => {
    const imported = importLiveAiCurl(
      "curl --insecure --http2 --compressed 'https://gateway.example.com/health' -H 'Accept: application/json'",
    );
    expect(imported.method).toBe("GET");
    expect(imported.url).toBe("https://gateway.example.com/health");
    expect(imported.authType).toBe("NONE");
  });

  it("maps --user to BASIC with the raw user:password as the credential", () => {
    const imported = importLiveAiCurl(
      `curl 'https://gateway.example.com/v1/chat' -u 'alice:s3cret' --data-raw '{"messages":[{"role":"user","content":"{{prompt}}"}]}'`,
    );
    expect(imported.authType).toBe("BASIC");
    expect(imported.credential).toBe("alice:s3cret");
    expect(imported.hasPromptPlaceholder).toBe(true);
  });

  it("keeps an already-vaulted Authorization as a reference, with no credential", () => {
    const imported = importLiveAiCurl(
      `curl 'https://gateway.example.com/v1/chat' -H 'Authorization: Bearer {{vault:my-token}}' --data-raw '{"messages":[{"role":"user","content":"{{prompt}}"}]}'`,
    );
    expect(imported.authType).toBe("BEARER");
    expect(imported.secretRef).toBe("my-token");
    expect(imported.credential).toBe("");
    expect(imported.displayHeaders["Authorization"]).toBe("Bearer {{vault:my-token}}");
  });

  it("rejects malformed input with a clear error", () => {
    expect(() => importLiveAiCurl("curl")).toThrow(/HTTP\(S\) URL/);
    expect(() => importLiveAiCurl("curl 'https://gateway.example.com/v1/chat' -F 'a=b'")).toThrow(/--form/);
    expect(() => importLiveAiCurl(
      `curl 'https://gateway.example.com/v1/chat' -H 'Authorization: Bearer tok' --data-raw '{"messages":[{"role":"user","content":"hi"}],"access_token":"sensitive-value"}'`,
    )).toThrow(/access_token/);
    expect(() => importLiveAiCurl(
      "curl 'https://gateway.example.com/v1/chat' -H 'X-A: 1' -H 'x-a: 2'",
    )).toThrow(/Duplicate header/);
    expect(() => importLiveAiCurl(
      "curl 'https://gateway.example.com/v1/chat' -X PUT --data-raw '{}'",
    )).toThrow(/GET or POST/);
  });
});
