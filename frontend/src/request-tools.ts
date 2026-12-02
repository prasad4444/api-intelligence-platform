import type { Row } from "./api";

// Browser "Copy as cURL" commands carry transport flags that describe the
// browser's own connection, not the request. They are accepted and ignored.
const ignoredFlags = new Set([
  "-s", "--silent", "--show-error", "-v", "--verbose", "--progress-bar",
  "-L", "--location", "--location-trusted",
  "--compressed", "-k", "--insecure",
  "--http1.0", "--http1.1", "--http2", "--http3", "--http0.9",
  "-g", "--globoff", "--fail", "--fail-with-body",
  "--no-buffer", "--ipv4", "--ipv6", "--raw",
  "--tlsv1.2", "--tlsv1.3", "--no-keepalive", "--keepalive",
  "--retry-all-errors", "--parallel",
]);

// Transport flags that take a value. The value is consumed and ignored:
// it changes how curl connects, not what the request contains.
const ignoredValueFlags = new Set([
  "--max-time", "--connect-timeout", "--retry", "--retry-delay",
  "--retry-max-time", "--keepalive-time", "--max-redirs",
  "--speed-limit", "--speed-time", "--resolve", "--connect-to",
  "--proxy", "--proxy-user", "--cacert", "--cert", "--key",
  "-o", "--output", "-w", "--write-out", "-D", "--dump-header",
  "-c", "--cookie-jar", "--trace", "--trace-ascii", "--limit-rate",
  "--dns-servers", "--interface", "--local-port",
]);

// Decode one ANSI-C ($'...') escape starting at src[i] (the character after
// the backslash). Returns [decoded text, index just past the escape].
function decodeAnsiEscape(src: string, i: number): [string, number] {
  const c = src[i];
  switch (c) {
    case "n": return ["\n", i + 1];
    case "t": return ["\t", i + 1];
    case "r": return ["\r", i + 1];
    case "a": return ["\x07", i + 1];
    case "b": return ["\b", i + 1];
    case "e": case "E": return ["\x1b", i + 1];
    case "f": return ["\f", i + 1];
    case "v": return ["\v", i + 1];
    case "\\": return ["\\", i + 1];
    case "'": return ["'", i + 1];
    case '"': return ['"', i + 1];
    case "?": return ["?", i + 1];
    case "x": {
      const m = /^[0-9a-fA-F]{1,2}/.exec(src.slice(i + 1, i + 3));
      if (!m) return ["x", i + 1];
      return [String.fromCharCode(parseInt(m[0], 16)), i + 1 + m[0].length];
    }
    case "u": {
      const hex = src.slice(i + 1, i + 5);
      if (/^[0-9a-fA-F]{4}$/.test(hex)) return [String.fromCharCode(parseInt(hex, 16)), i + 5];
      return ["u", i + 1];
    }
    case "U": {
      const hex = src.slice(i + 1, i + 9);
      if (/^[0-9a-fA-F]{8}$/.test(hex)) return [String.fromCodePoint(parseInt(hex, 16)), i + 9];
      return ["U", i + 1];
    }
    case "c": {
      const ctrl = src[i + 1];
      if (ctrl) return [String.fromCharCode(ctrl.toUpperCase().charCodeAt(0) & 0x1f), i + 2];
      return ["c", i + 1];
    }
    default: {
      if (c >= "0" && c <= "7") {
        const oct = /^[0-7]{1,3}/.exec(src.slice(i, i + 3))![0];
        return [String.fromCharCode(parseInt(oct, 8)), i + oct.length];
      }
      return [c, i + 1];
    }
  }
}

// Split a shell command line into words. Handles single quotes, double
// quotes (bash rules: only $, `, ", \ and newline are special after a
// backslash), $'...' ANSI-C quoting (escapes are interpreted), backslash
// line continuations, and empty quoted words.
function tokenize(text: string): string[] {
  const args: string[] = [];
  let value = "";
  let started = false;
  let mode: "none" | "single" | "double" | "ansi" = "none";
  const src = text.replace(/\\\r?\n/g, " ").trim();
  for (let i = 0; i < src.length; i++) {
    const char = src[i];
    if (mode === "ansi") {
      started = true;
      if (char === "'") { mode = "none"; continue; }
      if (char === "\\") {
        const [decoded, next] = decodeAnsiEscape(src, i + 1);
        value += decoded;
        i = next - 1;
        continue;
      }
      value += char;
      continue;
    }
    if (mode === "single") {
      started = true;
      if (char === "'") mode = "none";
      else value += char;
      continue;
    }
    if (mode === "double") {
      started = true;
      if (char === '"') { mode = "none"; continue; }
      if (char === "\\") {
        const next = src[i + 1];
        if (next === "$" || next === "`" || next === '"' || next === "\\" || next === "\n") {
          value += next;
          i++;
        } else {
          value += char;
        }
        continue;
      }
      value += char;
      continue;
    }
    // mode === "none"
    if (char === "$" && src[i + 1] === "'") { mode = "ansi"; started = true; i++; continue; }
    if (char === "$" && src[i + 1] === '"') { mode = "double"; started = true; i++; continue; }
    if (char === "'" || char === '"') { mode = char === "'" ? "single" : "double"; started = true; continue; }
    if (char === "\\") {
      const next = src[i + 1];
      if (next === undefined) throw new Error("Unclosed curl quote or escape");
      value += next;
      started = true;
      i++;
      continue;
    }
    if (/\s/.test(char)) {
      if (started) { args.push(value); value = ""; started = false; }
      continue;
    }
    value += char;
    started = true;
  }
  if (mode !== "none") throw new Error("Unclosed curl quote or escape");
  if (started) args.push(value);
  return args;
}

export function parseCurl(text: string): Row {
  const args = tokenize(text);
  const first = args.shift();
  if (first !== "curl" && first !== "curl.exe") throw new Error("Start with curl");
  const result: Row = { method: "GET", url: "", body: "", headers: {} };
  const dataFlags = new Set(["-d", "--data", "--data-raw", "--data-binary", "--data-ascii", "--data-urlencode"]);
  const setBody = (body: string) => {
    if (body.startsWith("@")) throw new Error("File reads are not supported");
    result.body = body;
    if (result.method === "GET") result.method = "POST";
  };
  const setHeader = (h: string) => {
    const split = h.indexOf(":");
    if (split < 1) throw new Error("Header must contain a colon");
    const name = h.slice(0, split).trim();
    if (Object.keys(result.headers).some(k => k.toLowerCase() === name.toLowerCase())) throw new Error("Duplicate header: " + name);
    result.headers[name] = h.slice(split + 1).trim();
  };
  for (let i = 0; i < args.length; i++) {
    let a = args[i];
    let inlineValue: string | undefined;
    if (a.startsWith("--")) {
      const eq = a.indexOf("=");
      if (eq > 2) { inlineValue = a.slice(eq + 1); a = a.slice(0, eq); }
    }
    const takeValue = () => {
      if (inlineValue !== undefined) return inlineValue;
      const v = args[++i];
      if (v === undefined) throw new Error("Missing value for curl option: " + a);
      return v;
    };
    if (a === "-X" || a === "--request") result.method = takeValue();
    else if (a === "-H" || a === "--header") setHeader(takeValue());
    else if (dataFlags.has(a)) setBody(takeValue());
    else if (a === "--url") result.url = takeValue();
    else if (a === "-A" || a === "--user-agent") setHeader("User-Agent: " + takeValue());
    else if (a === "-b" || a === "--cookie") setHeader("Cookie: " + takeValue());
    else if (a === "-u" || a === "--user") result.basicAuth = takeValue();
    else if (a === "-F" || a === "--form" || a === "--form-string") throw new Error("Multipart form fields (--form) are not supported by the cURL import");
    else if (a.startsWith("-X") && a.length > 2) result.method = a.slice(2);
    else if (a.startsWith("-H") && a.length > 2) setHeader(a.slice(2));
    else if (a.startsWith("-d") && a.length > 2) setBody(a.slice(2));
    else if (a.startsWith("-A") && a.length > 2) setHeader("User-Agent: " + a.slice(2));
    else if (a.startsWith("-b") && a.length > 2) setHeader("Cookie: " + a.slice(2));
    else if (a.startsWith("-u") && a.length > 2) result.basicAuth = a.slice(2);
    else if (ignoredFlags.has(a) || /^-[skLg]+$/.test(a)) { /* transport flag: ignore */ }
    else if (ignoredValueFlags.has(a)) { takeValue(); }
    else if (/^https?:\/\//.test(a)) result.url = a;
    else throw new Error("Unsupported curl option: " + a);
  }
  if (!result.url) throw new Error("An HTTP(S) URL is required");
  return result;
}
export function snippet(r: Row, language: string) {
  const quote = (s: string) => "'" + s.replace(/'/g, "'\\''") + "'";
  if (language === "fetch")
    return `const response = await fetch(${JSON.stringify(r.url)}, ${JSON.stringify({ method: r.method, headers: r.headers, ...(r.body ? { body: r.body } : {}) }, null, 2)});\nconsole.log(await response.text());`;
  if (language === "java")
    return `var client = java.net.http.HttpClient.newHttpClient();\nvar request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(${JSON.stringify(r.url)}))${Object.entries(
      r.headers || {},
    )
      .map(([k, v]) => `.header(${JSON.stringify(k)}, ${JSON.stringify(v)})`)
      .join(
        "",
      )}\n.method(${JSON.stringify(r.method)}, java.net.http.HttpRequest.BodyPublishers.ofString(${JSON.stringify(r.body || "")})).build();\nSystem.out.println(client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString()).body());`;
  return `curl -X ${r.method} ${quote(r.url)}${Object.entries(r.headers || {})
    .map(([k, v]) => " -H " + quote(k + ": " + v))
    .join("")}${r.body ? " --data-raw " + quote(r.body) : ""}`;
}
export async function safeRegex(
  input: string,
  pattern: string,
): Promise<unknown> {
  if (input.length > 100000 || pattern.length > 1000)
    throw new Error("Input or pattern is too large");
  const worker = new Worker(new URL("./regex.worker.ts", import.meta.url), {
    type: "module",
  });
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      worker.terminate();
      reject(new Error("Pattern exceeded the 1 second execution limit"));
    }, 1000);
    worker.onmessage = (e) => {
      clearTimeout(timer);
      worker.terminate();
      e.data.error ? reject(new Error(e.data.error)) : resolve(e.data.matches);
    };
    worker.onerror = () => {
      clearTimeout(timer);
      worker.terminate();
      reject(new Error("Regex worker failed"));
    };
    worker.postMessage({ input, pattern });
  });
}
