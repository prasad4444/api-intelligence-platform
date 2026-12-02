import { it, expect } from "vitest";
import { parseCurl, snippet } from "./request-tools";
it("imports a quoted curl request without executing shell text", () => {
  expect(
    parseCurl(
      `curl -X POST 'https://example.com/a' -H 'X-Test: one two' --data-raw '{"a":1}'`,
    ),
  ).toEqual({
    method: "POST",
    url: "https://example.com/a",
    headers: { "X-Test": "one two" },
    body: '{"a":1}',
  });
});
it("rejects curl file references and unsupported commands", () => {
  expect(() => parseCurl("curl https://example.com --data @secret")).toThrow();
  expect(() => parseCurl("wget https://example.com")).toThrow();
});
it("exports headers and escaped payloads in a curl snippet", () => {
  const r = {
    method: "POST",
    url: "https://example.com",
    headers: { "Content-Type": "application/json" },
    body: '{"name":"sample"}',
  };
  expect(parseCurl(snippet(r, "curl"))).toEqual(r);
  expect(snippet(r, "fetch")).toContain("await fetch");
  expect(snippet(r, "java")).toContain("HttpRequest");
});
it("decodes $'...' ANSI-C quoting from browser copies", () => {
  expect(
    parseCurl(
      `curl 'https://example.com/a' --data-raw $'{"a":"x\\ny"}'`,
    ).body,
  ).toBe('{"a":"x\ny"}');
  expect(
    parseCurl(
      `curl 'https://example.com/a' --data-raw $'{"a":"it\\'s"}'`,
    ).body,
  ).toBe(`{"a":"it's"}`);
});
it("handles --data-urlencode, transport flags, user-agent, cookie and --user", () => {
  expect(
    parseCurl(
      "curl 'https://example.com/a' --data-urlencode 'q=hello%20world'",
    ),
  ).toMatchObject({ method: "POST", body: "q=hello%20world" });
  expect(
    parseCurl(
      "curl --insecure -k --http1.1 --compressed 'https://example.com/a' -A 'Agent/1' -b 'sid=1' -u 'bob:pw'",
    ),
  ).toEqual({
    method: "GET",
    url: "https://example.com/a",
    body: "",
    headers: { "User-Agent": "Agent/1", Cookie: "sid=1" },
    basicAuth: "bob:pw",
  });
});
it("handles --option=value forms and combined short flags", () => {
  expect(
    parseCurl(
      "curl --request=POST --header='X-A: 1' --data-raw='{}' 'https://example.com/a'",
    ),
  ).toMatchObject({ method: "POST", headers: { "X-A": "1" }, body: "{}" });
  expect(parseCurl("curl -XPOST 'https://example.com/a'")).toMatchObject({ method: "POST" });
});
it("rejects duplicate headers, --form and empty bodies stay empty", () => {
  expect(() =>
    parseCurl("curl 'https://example.com' -H 'X-A: 1' -H 'x-a: 2'"),
  ).toThrow(/Duplicate header: x-a/);
  expect(() => parseCurl("curl 'https://example.com' -F 'a=b'")).toThrow(/--form/);
  expect(parseCurl("curl 'https://example.com' --data-raw ''")).toMatchObject({
    method: "POST",
    body: "",
  });
});
