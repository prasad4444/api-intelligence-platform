import { parseCurl, snippet } from "./request-tools";

const reference = /^\{\{vault:([\w-]{1,60})}}$/;
const blockedHeaders = new Set(["cookie", "host", "connection", "proxy-authorization", "content-length", "transfer-encoding", "forwarded", "upgrade", "expect", "te", "trailer"]);
function checkBody(value: unknown) {
  if (!value || typeof value !== "object") return;
  for (const [key, child] of Object.entries(value)) {
    if (/^(authorization|cookie|password|token|access[-_]?token|refresh[-_]?token|api[-_]?key|client[-_]?secret)$/i.test(key)) {
      throw new Error("Remove the credential field '" + key + "' from the request JSON before importing");
    }
    checkBody(child);
  }
}
const publicHeaders = new Set(["accept", "content-type", "x-api-version", "anthropic-version", "x-client-version"]);

// Browser or transport headers that describe the browser's own connection.
// They are not part of the request the server needs and are dropped on import.
const droppedHeaders = new Set([
  "host", "connection", "content-length", "transfer-encoding",
  "proxy-authorization", "upgrade", "expect", "te", "trailer", "forwarded",
  "accept-encoding", "accept-language", "user-agent", "referer", "origin",
  "dnt", "cache-control", "pragma", "upgrade-insecure-requests",
  "if-modified-since", "if-none-match",
]);

function randomSuffix(): string {
  const uuid = typeof crypto !== "undefined" && "randomUUID" in crypto
    ? crypto.randomUUID()
    : Math.random().toString(36).slice(2) + Math.random().toString(36).slice(2);
  return uuid.replace(/-/g, "").slice(0, 8).toLowerCase();
}

function headerSecretRef(name: string): string {
  const slug = name.toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-+|-+$/g, "").slice(0, 24) || "header";
  return "ai-header-" + slug + "-" + randomSuffix();
}

function decodeBase64(value: string): string | null {
  try {
    const cleaned = value.replace(/\s+/g, "");
    if (!/^[A-Za-z0-9+/]+={0,2}$/.test(cleaned)) return null;
    return atob(cleaned);
  } catch {
    return null;
  }
}

export function importAiCurl(command: string) {
  if (command.length > 40000 || /\$\(|`/.test(command)) throw new Error("Use a single redacted cURL command without shell expressions");
  let parsed;
  try { parsed = parseCurl(command.replace(/^\s*curl\.exe\b/i, "curl")); }
  catch { throw new Error("Use a redacted cURL command with an HTTP(S) URL, headers and optional inline JSON"); }
  const url = new URL(parsed.url);
  if (url.username || url.password || url.hash || [...url.searchParams.keys()].some(key => /token|secret|password|api[_-]?key/i.test(key))) {
    throw new Error("Keep credentials in vault references, separate from the URL");
  }
  const method = String(parsed.method || "GET").toUpperCase();
  if (method !== "GET" && method !== "POST") throw new Error("Use GET or POST in AI Tools");
  const headers: Record<string, string> = Object.create(null);
  const seen = new Set<string>();
  let authType = "NONE";
  let secretRef = "";
  for (const [name, raw] of Object.entries(parsed.headers)) {
    const key = name.toLowerCase();
    const value = String(raw);
    if (seen.has(key)) throw new Error("Remove duplicate header names");
    seen.add(key);
    if (key === "authorization") {
      const bearer = /^Bearer\s+/i.test(value);
      const match = reference.exec(bearer ? value.replace(/^Bearer\s+/i, "") : value);
      if (!match) throw new Error("Replace the Authorization value with a vault reference before importing");
      authType = bearer ? "BEARER" : "AUTHORIZATION";
      secretRef = match[1];
    } else if (blockedHeaders.has(key) || key.startsWith("x-forwarded-")) {
      throw new Error("Remove cookies and transport headers from the template");
    } else if (publicHeaders.has(key) || reference.test(value)) {
      headers[name] = value;
    } else {
      throw new Error("Use a vault reference for every custom header value");
    }
  }
  let body = "";
  if (method === "POST") {
    let decoded;
    try { decoded = JSON.parse(parsed.body); }
    catch { throw new Error("Use an inline JSON body template containing {{prompt}}"); }
    if (!decoded || typeof decoded !== "object" || Array.isArray(decoded) || !JSON.stringify(decoded).includes("{{prompt}}")) {
      throw new Error("Replace the message text in the JSON object with {{prompt}}");
    }
    checkBody(decoded);
    body = JSON.stringify(decoded, null, 2);
  }
  return { url: url.href, method, headers, body, authType, secretRef };
}

export interface LiveAiCurlImport {
  url: string;
  method: "GET" | "POST";
  authType: "NONE" | "BEARER" | "AUTHORIZATION" | "BASIC";
  // Value for the encrypted credential field. Empty when there is no live
  // credential (already a vault reference, or no Authorization header).
  // Never rendered in full anywhere in the UI.
  credential: string;
  // Existing vault reference when the pasted Authorization already used one.
  secretRef: string;
  // Headers for the "Additional AI headers" field: literal public headers
  // plus {{vault:ref}} placeholders for sensitive ones.
  headers: Record<string, string>;
  // Vault entries to create at save time, one per sensitive header.
  // Held in memory only until the user saves; never logged or displayed.
  headerSecrets: { ref: string; value: string }[];
  // Header names this import contributed, for replacing a previous import.
  headerNames: string[];
  // What the import summary shows: masked credentials, vault references,
  // and literal public header values.
  displayHeaders: Record<string, string>;
  // JSON request template (pretty-printed), or "" when no JSON object body
  // was captured.
  body: string;
  bodyIsJson: boolean;
  hasPromptPlaceholder: boolean;
  dropped: string[];
  notes: string[];
}

// Import a live cURL command copied from the browser's Network tab.
// Unlike importAiCurl (redacted templates), this accepts real credentials:
// Authorization goes to the encrypted credential field, other sensitive
// headers become vault references, and cookies / browser headers are
// dropped with a note. Parsing runs entirely in the browser; the pasted
// command is never sent to the server and never executed as shell.
export function importLiveAiCurl(command: string): LiveAiCurlImport {
  if (command.length > 40000) throw new Error("Paste a single cURL command copied from the Network tab");
  let parsed;
  try { parsed = parseCurl(command.replace(/^\s*curl\.exe\b/i, "curl")); }
  catch (e) { throw new Error("Could not read that cURL command: " + (e instanceof Error ? e.message : String(e))); }
  let url: URL;
  try { url = new URL(parsed.url); }
  catch { throw new Error("Use a full HTTP(S) URL in the cURL command"); }
  if (url.username || url.password || url.hash || [...url.searchParams.keys()].some(key => /token|secret|password|api[_-]?key/i.test(key))) {
    throw new Error("Keep credentials in vault references, separate from the URL");
  }
  const method = String(parsed.method || "GET").toUpperCase();
  if (method !== "GET" && method !== "POST") throw new Error("Use GET or POST in AI Tools");
  const headers: Record<string, string> = Object.create(null);
  const displayHeaders: Record<string, string> = Object.create(null);
  const headerSecrets: { ref: string; value: string }[] = [];
  const headerNames: string[] = [];
  const dropped: string[] = [];
  const notes: string[] = [];
  const seen = new Set<string>();
  let authType: LiveAiCurlImport["authType"] = "NONE";
  let credential = "";
  let secretRef = "";
  let droppedCookie = false;
  for (const [name, raw] of Object.entries(parsed.headers)) {
    const key = name.toLowerCase();
    const value = String(raw);
    if (seen.has(key)) throw new Error("Remove duplicate header names");
    seen.add(key);
    if (key === "authorization") {
      if (!value.trim()) throw new Error("Remove the empty Authorization header");
      const bearer = /^Bearer\s+/i.test(value);
      const rest = (bearer ? value.replace(/^Bearer\s+/i, "") : value).trim();
      const vaultMatch = reference.exec(rest);
      if (vaultMatch) {
        authType = bearer ? "BEARER" : "AUTHORIZATION";
        secretRef = vaultMatch[1];
        displayHeaders["Authorization"] = bearer ? "Bearer {{vault:" + secretRef + "}}" : "{{vault:" + secretRef + "}}";
      } else if (bearer) {
        authType = "BEARER";
        credential = rest;
        displayHeaders["Authorization"] = "Bearer ••••";
      } else if (/^Basic\s+/i.test(value)) {
        const decoded = decodeBase64(value.replace(/^Basic\s+/i, "").trim());
        if (decoded && decoded.includes(":")) {
          authType = "BASIC";
          credential = decoded;
        } else {
          authType = "AUTHORIZATION";
          credential = value.trim();
        }
        displayHeaders["Authorization"] = "Basic ••••";
      } else {
        authType = "AUTHORIZATION";
        credential = value.trim();
        displayHeaders["Authorization"] = "••••";
      }
      headerNames.push("Authorization");
      continue;
    }
    if (key === "cookie") {
      dropped.push(name);
      droppedCookie = true;
      continue;
    }
    if (blockedHeaders.has(key) || droppedHeaders.has(key) || key.startsWith("x-forwarded-") || key.startsWith("sec-fetch-") || key.startsWith("sec-ch-ua")) {
      dropped.push(name);
      continue;
    }
    if (publicHeaders.has(key)) {
      headers[name] = value;
      displayHeaders[name] = value;
      headerNames.push(name);
      continue;
    }
    const ref = headerSecretRef(name);
    headerSecrets.push({ ref, value });
    headers[name] = "{{vault:" + ref + "}}";
    displayHeaders[name] = "{{vault:" + ref + "}}";
    headerNames.push(name);
  }
  if (parsed.basicAuth !== undefined && String(parsed.basicAuth) !== "") {
    if (authType !== "NONE") throw new Error("Use either the Authorization header or the --user option, not both");
    authType = "BASIC";
    credential = String(parsed.basicAuth);
    displayHeaders["Authorization"] = "Basic ••••";
    headerNames.push("Authorization");
  }
  if (Object.keys(headers).length > 20) throw new Error("The request has more than 20 headers; the platform allows at most 20");
  let body = "";
  let bodyIsJson = false;
  let hasPromptPlaceholder = false;
  if (method === "POST") {
    const rawBody = String(parsed.body || "");
    if (rawBody) {
      let decoded: unknown;
      try { decoded = JSON.parse(rawBody); } catch { decoded = undefined; }
      if (decoded && typeof decoded === "object" && !Array.isArray(decoded)) {
        checkBody(decoded);
        const prettyBody = JSON.stringify(decoded, null, 2);
        if (prettyBody.length > 32000) throw new Error("The request body is too large for an AI template (32,000 character limit)");
        body = prettyBody;
        bodyIsJson = true;
        hasPromptPlaceholder = prettyBody.includes("{{prompt}}");
        if (!hasPromptPlaceholder) notes.push("Replace the message text in the JSON template with {{prompt}} before saving.");
      } else {
        notes.push("The captured body is not a JSON object, so the AI request template was not changed. Paste a JSON template containing {{prompt}} by hand.");
      }
    }
  } else if (parsed.body) {
    notes.push("GET requests do not send a body, so the captured body was not imported.");
  }
  if (droppedCookie) notes.push("Cookie header was not imported: cookies are session-bound and the platform does not forward them.");
  const otherDropped = dropped.filter((name) => name.toLowerCase() !== "cookie");
  if (otherDropped.length > 0) notes.push("Not imported (browser or transport headers): " + otherDropped.join(", ") + ".");
  return { url: url.href, method, authType, credential, secretRef, headers, headerSecrets, headerNames, displayHeaders, body, bodyIsJson, hasPromptPlaceholder, dropped, notes };
}

export function exportAiCurl(url: string, method: string, headers: Record<string, string>, body: string, authType: string, secretRef: string) {
  const safe = {...headers};
  if (secretRef && authType === "BEARER") safe.Authorization = "Bearer {{vault:" + secretRef + "}}";
  if (secretRef && authType === "AUTHORIZATION") safe.Authorization = "{{vault:" + secretRef + "}}";
  return snippet({ url, method, headers: safe, body: method === "POST" ? body : "" }, "curl");
}
