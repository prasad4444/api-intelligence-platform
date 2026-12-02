package com.apiintel.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The single shared capture sanitizer (Phase 1, P1-1 / D2, D4, D10, D18).
 *
 * <p>Every path that records network traffic — the studio browser
 * ({@code PlaywrightBrowserLauncher}), headless discovery
 * ({@code PlaywrightCaptureTransport}), HAR import ({@code HarImport}) and
 * connector inference ({@code ConnectorInference}) — funnels through here,
 * so a secret can no longer enter a versioned record, an audit row, or a
 * log through one path while another path scrubs it.
 *
 * <p>Two different operations, deliberately kept apart:
 *
 * <ul>
 *   <li><b>Pure redaction</b> ({@link #sanitizeCaptureInPlace},
 *   {@link #scrubUrl}, {@link #sanitizeBody}, {@link #scrubText}): drops or
 *   masks secret material in memory. Used inside the browser callbacks,
 *   where there is no vault available and the capture has not been
 *   persisted yet.</li>
 *   <li><b>Vaulting at capture time</b> ({@link #storeCapture}): the
 *   persistence boundary. The raw request body and the raw cookie header
 *   are encrypted into the vault under {@code capture-body-<uuid>} /
 *   {@code capture-cookie-<uuid>} and the stored capture keeps only the
 *   vault reference ({@code bodyRef} / {@code cookieRef}) plus a scrubbed
 *   preview. The vault names keep the {@code capture-body-} /
 *   {@code capture-cookie-} prefixes so {@code ReplayService} keeps
 *   finding them with its existing prefix scan until the D3 chunk teaches
 *   replay to address them by reference. Raw bodies/cookies are vaulted
 *   <em>faithfully</em> (unscrubbed) because replay needs the original
 *   request; the SQLite row never holds them.</li>
 * </ul>
 *
 * <p>What counts as a secret:
 *
 * <ul>
 *   <li>Headers in {@link #DROP_HEADERS} (removed entirely) plus
 *   {@code sec-*}/{@code proxy-*} prefixes. CSRF headers are the exception:
 *   the header <em>name</em> is kept (inference needs it to detect
 *   browser-backed replay) and only the <em>value</em> is replaced with
 *   {@link #REDACTED}.</li>
 *   <li>Fields whose name matches {@link #SECRET_FIELD} — the
 *   {@code HarImport} pattern, reused verbatim as the single source of
 *   truth for capture/HAR scrubbing.</li>
 *   <li>Values that {@link #looksLikeSecret} — Bearer/Basic material, JWTs,
 *   known token prefixes, embedded URL userinfo, and long opaque
 *   base64/hex strings. This is what catches live secrets hiding under
 *   innocent field names ({@code sid}, {@code authToken}, a
 *   {@code requestId} that is really a token) in inferred templates.</li>
 * </ul>
 *
 * <p>Deliberate limits: the sanitizer is syntactic, not semantic. A secret
 * split across fields, a secret inside an encrypted/opaque blob, or a
 * short numeric OTP under an innocuous name cannot be recognised and is
 * not scrubbed — except that a field named exactly {@code code}/{@code pin}
 * /{@code otp} is always treated as credential-named by
 * {@link #isCredentialFieldName}. {@code {{...}}} placeholders (vault
 * references, {@code {{prompt}}}, {@code {{conversationId}}}) are never
 * treated as secrets.
 */
public final class CaptureSanitizer {

  /** Value substituted for a secret that must stay visible as "present". */
  public static final String REDACTED = "REDACTED";

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final JsonNodeFactory J = JsonNodeFactory.instance;

  /** Headers removed entirely from a stored capture (lowercase names). */
  public static final Set<String> DROP_HEADERS = Set.of(
      "cookie", "authorization", "set-cookie", "proxy-authorization", "x-api-key",
      "x-auth-token", "x-access-token", "x-csrf-token", "x-xsrf-token");

  /**
   * CSRF headers: the name is kept (ConnectorInference detects browser-backed
   * replay from the name) and only the value is replaced with {@link #REDACTED}.
   * Kept in sync with {@code ConnectorInference.CSRF_HEADERS}.
   */
  public static final Set<String> REDACT_VALUE_HEADERS = Set.of(
      "x-csrf-token", "x-xsrf-token", "x-csrftoken", "requestverificationtoken",
      "x-request-verification-token", "csrf-token", "xsrf-token");

  /**
   * Secret-named fields — the {@code HarImport} pattern, reused verbatim.
   * Substring match, so it also catches {@code sessionToken},
   * {@code apiKey}, {@code languageCode}-style names; that over-match is
   * acceptable for capture/HAR scrubbing (a dropped field is safe) but
   * template validation uses the stricter {@link #isCredentialFieldName}.
   */
  public static final Pattern SECRET_FIELD = Pattern.compile(
      "(?i).*(password|passwd|secret|token|api[_-]?key|credential|session|otp|code|signature).*");

  /** Query/body parameter names that are always treated as credentials. */
  private static final Pattern SECRET_QUERY_PARAM = Pattern.compile(
      "(?i).*(token|secret|password|passwd|api[_-]?key|credential|session|otp|auth).*");

  /** Segments of a field name that mark it credential-named (see {@link #isCredentialFieldName}). */
  private static final Set<String> CREDENTIAL_SEGMENTS = Set.of(
      "password", "passwd", "secret", "token", "apikey", "credential", "session",
      "otp", "mfa", "signature", "auth", "cookie", "authorization",
      "accesstoken", "refreshtoken", "clientsecret", "idtoken", "apitoken", "bearertoken");

  /** Bare names that are credential-named even though the word is ambiguous elsewhere. */
  private static final Set<String> CREDENTIAL_BARE_NAMES = Set.of("code", "pin", "cvv", "pwd");

  private static final Pattern JWT =
      Pattern.compile("eyJ[A-Za-z0-9_\\-]+\\.eyJ[A-Za-z0-9_\\-]+\\.[A-Za-z0-9_\\-]+");
  private static final Pattern BEARER_OR_BASIC =
      Pattern.compile("(?i)^(bearer|basic)\\s+\\S+");
  private static final Pattern TOKEN_PREFIX = Pattern.compile(
      "^(sk-proj-|sk-|ghp_|gho_|ghu_|ghs_|ghr_|github_pat_|xox[a-z]-|AKIA[0-9A-Z]{16}|dapi|sq0atp-).+");
  private static final Pattern EMBEDDED_USERINFO =
      Pattern.compile("^[a-zA-Z][a-zA-Z0-9+\\-.]*://[^/\\s]*:[^/\\s@]+@");
  private static final Pattern UUID_SHAPE = Pattern.compile(
      "(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
  private static final Pattern OPAQUE_TOKEN = Pattern.compile("[A-Za-z0-9_\\-+/=]+");
  private static final Pattern BEARER_IN_TEXT =
      Pattern.compile("(?i)\\b(bearer|basic)\\s+[A-Za-z0-9_\\-+/=]{16,}");
  private static final Pattern KEY_VALUE_SECRET_IN_TEXT = Pattern.compile(
      "(?i)\\b(password|passwd|secret|api[_-]?key|access[_-]?token|client[_-]?secret)\\b\\s*[:=]\\s*[^\\s\"',;}]+");

  /** Maximum scrubbed body preview kept in a stored capture. */
  public static final int BODY_PREVIEW_LIMIT = 4000;

  /** Maximum scrubbed response preview kept in a stored capture (HAR path). */
  public static final int RESPONSE_PREVIEW_LIMIT = 8192;

  private CaptureSanitizer() {}

  // ---------------------------------------------------------------- headers

  /** True when the header must never be stored (dropped entirely). */
  public static boolean isSensitiveHeader(String name) {
    if (name == null) return false;
    String lower = name.toLowerCase(Locale.ROOT);
    if (REDACT_VALUE_HEADERS.contains(lower)) return false; // redacted, not dropped
    return DROP_HEADERS.contains(lower) || lower.startsWith("sec-") || lower.startsWith("proxy-");
  }

  /**
   * Drops sensitive headers from {@code headers} in place; CSRF header
   * values are replaced with {@link #REDACTED} instead. Returns the
   * lowercased names that were dropped or redacted (names only, never values).
   */
  public static List<String> sanitizeHeaders(ObjectNode headers) {
    var removed = new ArrayList<String>();
    if (headers == null) return removed;
    var names = new ArrayList<String>();
    headers.fieldNames().forEachRemaining(names::add);
    for (String name : names) {
      String lower = name.toLowerCase(Locale.ROOT);
      if (REDACT_VALUE_HEADERS.contains(lower)) {
        headers.put(name, REDACTED);
        removed.add(lower);
      } else if (isSensitiveHeader(name)) {
        headers.remove(name);
        removed.add(lower);
      }
    }
    return removed;
  }

  // ------------------------------------------------------------- field names

  /** The {@code HarImport} secret-field test, for capture/HAR scrubbing. */
  public static boolean isSecretField(String name) {
    return name != null && SECRET_FIELD.matcher(name).matches();
  }

  /**
   * Stricter credential-name test for connector templates, where dropping a
   * field has a user-visible cost. A field is credential-named when its
   * separator/camelCase-stripped lowercase form contains a credential word
   * ({@code authToken}, {@code sessionId}, {@code clientSecret},
   * {@code apiKey}), or when the whole name is an ambiguous-but-credential
   * word ({@code code}, {@code pin}, {@code otp}). Deliberately does
   * <em>not</em> flag {@code languageCode} / {@code countryCode}: the
   * {@code code} segment only counts on its own, and {@code code} is not
   * one of the matched words. {@code {{...}}} placeholder values are never
   * secrets — callers check the value, not just the name.
   */
  public static boolean isCredentialFieldName(String name) {
    if (name == null || name.isBlank()) return false;
    String stripped = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    if (CREDENTIAL_BARE_NAMES.contains(stripped)) return true;
    for (String segment : CREDENTIAL_SEGMENTS) {
      if (stripped.contains(segment)) return true;
    }
    return false;
  }

  // -------------------------------------------------------------- value shape

  /**
   * True for {@code {{prompt}}}, {@code {{conversationId}}},
   * {@code {{vault:...}}} references — never secrets, always allowed in a
   * template.
   */
  public static boolean isPlaceholder(String value) {
    String v = value == null ? "" : value.trim();
    return v.startsWith("{{") && v.endsWith("}}");
  }

  /**
   * True when a string value looks like a live secret, whatever its field is
   * called. Placeholders ({@code {{vault:...}}, {@code {{prompt}}},
   * {@code {{conversationId}}}) and ordinary prose/identifiers are not
   * flagged; UUIDs and URLs are not flagged here (query tokens in URLs are
   * handled by {@link #scrubUrl}).
   */
  public static boolean looksLikeSecret(String value) {
    if (value == null) return false;
    String v = value.trim();
    if (v.isBlank()) return false;
    if (v.startsWith("{{") && v.endsWith("}}")) return false; // placeholder, see isPlaceholder
    if (BEARER_OR_BASIC.matcher(v).find()) return true;
    if (JWT.matcher(v).find()) return true;
    if (TOKEN_PREFIX.matcher(v).find()) return true;
    if (EMBEDDED_USERINFO.matcher(v).find()) return true;
    if (v.length() >= 32 && !v.contains(" ")
        && OPAQUE_TOKEN.matcher(v).matches()
        && !UUID_SHAPE.matcher(v).matches()
        && !v.toLowerCase(Locale.ROOT).startsWith("http://")
        && !v.toLowerCase(Locale.ROOT).startsWith("https://")) {
      boolean hasLetter = v.chars().anyMatch(Character::isLetter);
      boolean hasDigit = v.chars().anyMatch(Character::isDigit);
      if (hasLetter && hasDigit) return true;
    }
    return false;
  }

  // ------------------------------------------------------------ URLs / query

  /**
   * Scrubs a URL's query string: secret-named parameters and parameters
   * whose value looks like a secret keep their name with the value replaced
   * by {@link #REDACTED}; every other parameter is untouched. Returns the
   * scrubbed URL, and records scrubbed parameter names in {@code removed}
   * when non-null. The fragment, path and parameter order are preserved.
   */
  public static String scrubUrl(String url, Set<String> removed) {
    if (url == null || url.isBlank()) return url == null ? "" : url;
    int q = url.indexOf('?');
    if (q < 0) return url;
    String base = url.substring(0, q + 1);
    String rest = url.substring(q + 1);
    String fragment = "";
    int hash = rest.indexOf('#');
    if (hash >= 0) {
      fragment = rest.substring(hash);
      rest = rest.substring(0, hash);
    }
    String scrubbed = scrubQueryString(rest, removed);
    return base + scrubbed + fragment;
  }

  /** Convenience overload when the removed names are not needed. */
  public static String scrubUrl(String url) {
    return scrubUrl(url, null);
  }

  /** Scrubs a raw {@code k=v&k=v} query string the same way {@link #scrubUrl} does. */
  public static String scrubQueryString(String query, Set<String> removed) {
    if (query == null || query.isBlank()) return query == null ? "" : query;
    var out = new StringBuilder();
    for (String pair : query.split("&", -1)) {
      if (out.length() > 0) out.append('&');
      int eq = pair.indexOf('=');
      String key = eq < 0 ? pair : pair.substring(0, eq);
      String value = eq < 0 ? "" : pair.substring(eq + 1);
      String decodedKey;
      try {
        decodedKey = java.net.URLDecoder.decode(key, java.nio.charset.StandardCharsets.UTF_8);
      } catch (IllegalArgumentException e) {
        decodedKey = key;
      }
      if (SECRET_QUERY_PARAM.matcher(decodedKey).matches() || looksLikeSecret(value)) {
        if (removed != null) removed.add(decodedKey.toLowerCase(Locale.ROOT));
        out.append(key).append('=').append(REDACTED);
      } else {
        out.append(pair);
      }
    }
    return out.toString();
  }

  // ------------------------------------------------------------------- bodies

  /**
   * Scrubs a request/response body: JSON objects/arrays lose secret-named
   * fields and any field whose string value looks like a secret (both are
   * recorded as JSON pointers in {@code removed}); form-encoded bodies lose
   * secret-named or secret-valued pairs; a bare body that itself looks like
   * a secret becomes {@link #REDACTED}. Opaque non-JSON, non-form bodies are
   * returned unchanged — use {@link #scrubText} for free-text previews.
   * Returns the scrubbed body (never null).
   */
  public static String sanitizeBody(String body, Set<String> removed) {
    if (body == null || body.isBlank()) return body == null ? "" : body;
    if (looksLikeSecret(body.trim())) return REDACTED;
    try {
      JsonNode node = JSON.readTree(body);
      if (node.isObject() || node.isArray()) {
        JsonNode copy = node.deepCopy();
        scrubJson(copy, "", removed);
        return copy.toString();
      }
      return body;
    } catch (Exception e) {
      // Not JSON: try form-encoded key=value pairs.
      return sanitizeFormBody(body, removed);
    }
  }

  /** Convenience overload when the removed fields are not needed. */
  public static String sanitizeBody(String body) {
    return sanitizeBody(body, null);
  }

  private static String sanitizeFormBody(String body, Set<String> removed) {
    if (!body.contains("=")) return body;
    var kept = new ArrayList<String>();
    boolean formLike = true;
    for (String pair : body.split("&", -1)) {
      int eq = pair.indexOf('=');
      if (eq <= 0) { formLike = false; break; }
      String key = pair.substring(0, eq);
      String value = pair.substring(eq + 1);
      String decodedKey;
      try {
        decodedKey = java.net.URLDecoder.decode(key, java.nio.charset.StandardCharsets.UTF_8);
      } catch (IllegalArgumentException e) {
        decodedKey = key;
      }
      if (isSecretField(decodedKey) || looksLikeSecret(value)) {
        if (removed != null) removed.add(decodedKey.toLowerCase(Locale.ROOT));
        continue;
      }
      kept.add(pair);
    }
    return formLike ? String.join("&", kept) : body;
  }

  private static void scrubJson(JsonNode node, String prefix, Set<String> removed) {
    if (node instanceof ObjectNode obj) {
      var names = new ArrayList<String>();
      obj.fieldNames().forEachRemaining(names::add);
      for (String key : names) {
        JsonNode value = obj.get(key);
        String ptr = prefix + "/" + key;
        if (isSecretField(key)) {
          if (removed != null) removed.add(ptr);
          obj.remove(key);
        } else if (value.isTextual() && looksLikeSecret(value.asText())) {
          if (removed != null) removed.add(ptr);
          obj.remove(key);
        } else {
          scrubJson(value, ptr, removed);
        }
      }
    } else if (node instanceof ArrayNode arr) {
      for (int i = 0; i < arr.size(); i++) scrubJson(arr.get(i), prefix + "/" + i, removed);
    }
  }

  /**
   * Scrubs free text (response previews, log lines): Bearer/Basic tokens
   * and JWTs are replaced with {@link #REDACTED}, as are the values of
   * {@code password=...} / {@code api_key: ...} style pairs. JSON text is
   * handled structurally instead — see {@link #sanitizeResponsePreview}.
   */
  public static String scrubText(String text) {
    if (text == null || text.isBlank()) return text == null ? "" : text;
    String out = BEARER_IN_TEXT.matcher(text).replaceAll("$1 " + REDACTED);
    out = JWT.matcher(out).replaceAll(REDACTED);
    out = KEY_VALUE_SECRET_IN_TEXT.matcher(out).replaceAll("$1=" + REDACTED);
    return out;
  }

  /**
   * Scrubs a response preview: JSON previews are scrubbed structurally
   * (secret fields dropped, secret-looking values dropped); anything else
   * goes through {@link #scrubText}. The result is capped at
   * {@code maxLength} characters.
   */
  public static String sanitizeResponsePreview(String preview, int maxLength) {
    if (preview == null || preview.isBlank()) return preview == null ? "" : preview;
    String scrubbed;
    try {
      JsonNode node = JSON.readTree(preview);
      if (node.isObject() || node.isArray()) {
        scrubbed = sanitizeBody(preview, null);
      } else {
        scrubbed = scrubText(preview);
      }
    } catch (Exception e) {
      scrubbed = scrubText(preview);
    }
    return scrubbed.length() > maxLength ? scrubbed.substring(0, maxLength) : scrubbed;
  }

  // ------------------------------------------------------- capture boundaries

  /**
   * Pure in-memory scrub for the browser callbacks
   * ({@code PlaywrightBrowserLauncher}, {@code PlaywrightCaptureTransport}).
   * Drops sensitive headers, scrubs the URL and {@code query} fields, and
   * scrubs {@code responsePreview}. The request {@code body} and the
   * {@code cookieHeader} are intentionally left untouched here: the
   * persistence boundary ({@link #storeCapture}) vaults the faithful
   * originals before anything is stored, so replay keeps working. Nothing
   * this method touches is ever persisted raw.
   */
  public static void sanitizeCaptureInPlace(ObjectNode capture) {
    if (capture == null) return;
    if (capture.path("headers").isObject()) {
      sanitizeHeaders((ObjectNode) capture.path("headers"));
    }
    capture.put("url", scrubUrl(capture.path("url").asText("")));
    if (capture.has("query")) {
      capture.put("query", scrubQueryString(capture.path("query").asText(""), null));
    }
    if (capture.hasNonNull("responsePreview")) {
      capture.put("responsePreview",
          sanitizeResponsePreview(capture.path("responsePreview").asText(""), RESPONSE_PREVIEW_LIMIT));
    }
    capture.put("sanitized", true);
  }

  /**
   * The persistence boundary: turns a raw in-memory capture into the form
   * that may be stored in a {@code discovery-sessions} row.
   *
   * <ul>
   *   <li>The raw request body (when non-blank) is encrypted into the vault
   *   as {@code capture-body-<uuid>} and the row keeps only
   *   {@code bodyRef} + {@code bodyStored=true} + a scrubbed
   *   {@code bodyPreview} (first {@link #BODY_PREVIEW_LIMIT} chars of the
   *   scrubbed body).</li>
   *   <li>The raw cookie header (when present) is encrypted into the vault
   *   as {@code capture-cookie-<uuid>} and the row keeps only
   *   {@code cookieRef} + {@code hasCookies=true}.</li>
   *   <li>Sensitive headers are dropped (CSRF values redacted), the URL and
   *   query are scrubbed, and the response preview is scrubbed.</li>
   *   <li>{@code sensitiveBody} and {@code cookieHeader} are never present
   *   in the returned capture.</li>
   * </ul>
   *
   * <p>When {@code vault} is null (the standalone {@code DiscoveryCommand}
   * CLI, which has no owner/connection to scope secrets to), secret values
   * are dropped without a vault reference — nothing secret is ever stored
   * or printed. The input capture is not mutated; a sanitized copy is
   * returned. The removed names are recorded under {@code removed}
   * ({@code headers}, {@code bodyFields}, {@code queryParams}) — names
   * only, never values.
   */
  public static ObjectNode storeCapture(ObjectNode raw, Vault vault, String ownerId, String connectionId) {
    var capture = raw == null ? J.objectNode() : raw.deepCopy();
    var removedHeaders = new LinkedHashSet<String>();
    var removedFields = new LinkedHashSet<String>();
    var removedParams = new LinkedHashSet<String>();

    // Raw cookie: vault it, keep only the reference.
    String cookie = null;
    if (capture.hasNonNull("cookieHeader")) cookie = capture.path("cookieHeader").asText("");
    if ((cookie == null || cookie.isBlank()) && capture.path("headers").isObject()) {
      var it = capture.path("headers").fields();
      while (it.hasNext()) {
        var header = it.next();
        if (header.getKey().equalsIgnoreCase("cookie") && header.getValue().isTextual()) {
          cookie = header.getValue().asText("");
          break;
        }
      }
    }
    capture.remove("cookieHeader");
    if (capture.path("headers").isObject()) {
      var headers = (ObjectNode) capture.path("headers");
      var names = new ArrayList<String>();
      headers.fieldNames().forEachRemaining(names::add);
      for (String name : names) {
        if (name.equalsIgnoreCase("cookie")) headers.remove(name);
      }
      removedHeaders.addAll(sanitizeHeaders(headers));
    }
    if (cookie != null && !cookie.isBlank()) {
      if (vault != null && ownerId != null && !ownerId.isBlank()
          && connectionId != null && !connectionId.isBlank()) {
        String ref = "capture-cookie-" + UUID.randomUUID();
        vault.putScoped(ownerId, connectionId, ref, cookie);
        capture.put("cookieRef", ref);
      }
      capture.put("hasCookies", true);
    }

    // Raw body: vault the faithful original, keep a scrubbed preview.
    String body = capture.hasNonNull("body") ? capture.path("body").asText("") : "";
    if (capture.hasNonNull("sensitiveBody")) body = capture.path("sensitiveBody").asText("");
    capture.remove("body");
    capture.remove("sensitiveBody");
    String scrubbedBody = sanitizeBody(body, removedFields);
    if (!scrubbedBody.isBlank()) {
      if (vault != null && ownerId != null && !ownerId.isBlank()
          && connectionId != null && !connectionId.isBlank() && !body.isBlank()) {
        String ref = "capture-body-" + UUID.randomUUID();
        vault.putScoped(ownerId, connectionId, ref, body);
        capture.put("bodyRef", ref);
        capture.put("bodyStored", true);
      }
      if (scrubbedBody.length() > BODY_PREVIEW_LIMIT) {
        capture.put("bodyPreview", scrubbedBody.substring(0, BODY_PREVIEW_LIMIT) + "…");
        capture.put("truncated", true);
      } else {
        capture.put("bodyPreview", scrubbedBody);
      }
    }

    // URL / query / response preview.
    capture.put("url", scrubUrl(capture.path("url").asText(""), removedParams));
    if (capture.has("query")) {
      capture.put("query", scrubQueryString(capture.path("query").asText(""), removedParams));
    }
    if (capture.hasNonNull("responsePreview")) {
      capture.put("responsePreview",
          sanitizeResponsePreview(capture.path("responsePreview").asText(""), RESPONSE_PREVIEW_LIMIT));
    }
    capture.remove("setCookie");
    capture.put("sanitized", true);
    var removed = capture.putObject("removed");
    removedHeaders.forEach(removed.putArray("headers")::add);
    removedFields.forEach(removed.putArray("bodyFields")::add);
    removedParams.forEach(removed.putArray("queryParams")::add);
    return capture;
  }

  /**
   * Read-side redaction for a stored capture / saved request (D18 defence
   * in depth): strips {@code sensitiveBody}, {@code cookieHeader} and
   * {@code setCookie}, drops sensitive headers, scrubs the URL, query and
   * previews. Vault references ({@code bodyRef}, {@code cookieRef}) and the
   * {@code bodyStored}/{@code hasCookies} flags are kept — a reference is
   * not a secret. The input is not mutated.
   */
  public static ObjectNode redactStoredRecord(ObjectNode record) {
    if (record == null) return J.objectNode();
    var view = record.deepCopy();
    view.remove(List.of("sensitiveBody", "cookieHeader", "setCookie"));
    if (view.path("headers").isObject()) sanitizeHeaders((ObjectNode) view.path("headers"));
    if (view.hasNonNull("url")) view.put("url", scrubUrl(view.path("url").asText("")));
    if (view.has("query")) {
      view.put("query", scrubQueryString(view.path("query").asText(""), null));
    }
    if (view.hasNonNull("bodyPreview")) {
      view.put("bodyPreview", sanitizeResponsePreview(view.path("bodyPreview").asText(""), BODY_PREVIEW_LIMIT));
    }
    if (view.hasNonNull("responsePreview")) {
      view.put("responsePreview",
          sanitizeResponsePreview(view.path("responsePreview").asText(""), RESPONSE_PREVIEW_LIMIT));
    }
    if (view.hasNonNull("body")) {
      view.put("body", sanitizeBody(view.path("body").asText(""), null));
    }
    if (view.path("captures").isArray()) {
      var redacted = J.arrayNode();
      view.path("captures").forEach(c -> {
        if (c instanceof ObjectNode obj) redacted.add(redactStoredRecord(obj));
        else redacted.add(c);
      });
      view.set("captures", redacted);
    }
    return view;
  }

  /**
   * Sanitizes a recorder action for storage/stdout: drops any {@code value}
   * field (the recorder never sends values for sensitive inputs, but a
   * value must never reach a log) and scrubs {@code url}/{@code href}
   * query strings and the description text. The input is not mutated.
   */
  public static ObjectNode sanitizeAction(ObjectNode action) {
    if (action == null) return J.objectNode();
    var view = action.deepCopy();
    view.remove("value");
    if (view.hasNonNull("url")) view.put("url", scrubUrl(view.path("url").asText("")));
    if (view.hasNonNull("href")) view.put("href", scrubUrl(view.path("href").asText("")));
    if (view.hasNonNull("description")) {
      view.put("description", scrubText(view.path("description").asText("")));
    }
    return view;
  }

  // ------------------------------------------------------- inferred templates

  /**
   * Scrubs an inferred connector ({@code ConnectorInference} output) in
   * place before it is stored or returned: secret-named fields and
   * secret-looking values are dropped from {@code aiRequestTemplate} and
   * every {@code steps[].template}, and token patterns in {@code notes}
   * entries are masked. Removed field paths are listed under
   * {@code sanitized.removedFields} (paths only, never values) with a
   * count in {@code sanitized.removedCount}, plus a human-readable note.
   * Returns the number of fields removed.
   */
  public static int scrubInferred(ObjectNode inferred) {
    if (inferred == null) return 0;
    var removed = new LinkedHashSet<String>();
    scrubTemplateNode(inferred.path("aiRequestTemplate"), "/aiRequestTemplate", removed);
    int stepIndex = 0;
    for (JsonNode step : inferred.path("steps")) {
      scrubTemplateNode(step.path("template"), "/steps/" + stepIndex + "/template", removed);
      stepIndex++;
    }
    if (inferred.path("notes").isArray()) {
      var notes = (ArrayNode) inferred.path("notes");
      for (int i = 0; i < notes.size(); i++) {
        if (notes.get(i).isTextual()) {
          notes.set(i, J.textNode(scrubText(notes.get(i).asText())));
        }
      }
    }
    if (!removed.isEmpty()) {
      var sanitized = inferred.has("sanitized") && inferred.path("sanitized").isObject()
          ? (ObjectNode) inferred.path("sanitized") : inferred.putObject("sanitized");
      removed.forEach(sanitized.putArray("removedFields")::add);
      sanitized.put("removedCount", removed.size());
      if (inferred.path("notes").isArray()) {
        ((ArrayNode) inferred.path("notes")).add(
            "Removed " + removed.size() + " credential-shaped field(s) from the inferred template — "
                + "credentials belong in the connection credential/session, not the template.");
      }
    }
    return removed.size();
  }

  private static void scrubTemplateNode(JsonNode node, String prefix, Set<String> removed) {
    if (node == null || node.isMissingNode()) return;
    if (node instanceof ObjectNode obj) {
      var names = new ArrayList<String>();
      obj.fieldNames().forEachRemaining(names::add);
      for (String key : names) {
        JsonNode value = obj.get(key);
        String ptr = prefix + "/" + key;
        if (isCredentialFieldName(key)) {
          // A credential-named field holding a live value is dropped; an
          // empty value or a {{...}} placeholder is harmless and stays.
          if (!value.isTextual() || (!value.asText().isBlank() && !looksLikePlaceholder(value.asText()))) {
            removed.add(ptr);
            obj.remove(key);
          }
        } else if (value.isTextual() && looksLikeSecret(value.asText())) {
          removed.add(ptr);
          obj.remove(key);
        } else {
          scrubTemplateNode(value, ptr, removed);
        }
      }
    } else if (node instanceof ArrayNode arr) {
      for (int i = 0; i < arr.size(); i++) scrubTemplateNode(arr.get(i), prefix + "/" + i, removed);
    }
  }

  private static boolean looksLikePlaceholder(String value) {
    return isPlaceholder(value);
  }

  /**
   * Pre-save gate for {@code StudioService.validate()}: returns the list of
   * violating field paths (JSON-pointer-ish, never values) in a connector
   * config — secret-named fields holding a live value, any value that looks
   * like a live secret, and secret-named query parameters in
   * {@code chatPath} or a step path. An empty list means the config is
   * clean to save. Callers must reject a non-empty list <em>before</em>
   * persisting anything (D4: the old check ran after save).
   */
  public static List<String> findTemplateSecrets(ObjectNode config) {
    var violations = new ArrayList<String>();
    if (config == null) return violations;
    findTemplateSecrets(config.path("aiRequestTemplate"), "/aiRequestTemplate", violations);
    int stepIndex = 0;
    for (JsonNode step : config.path("steps")) {
      findTemplateSecrets(step.path("template"), "/steps/" + stepIndex + "/template", violations);
      checkQuerySecrets(step.path("path").asText(""), "/steps/" + stepIndex + "/path", violations);
      stepIndex++;
    }
    checkQuerySecrets(config.path("chatPath").asText(""), "/chatPath", violations);
    return violations;
  }

  private static void findTemplateSecrets(JsonNode node, String prefix, List<String> violations) {
    if (node == null || node.isMissingNode()) return;
    if (node instanceof ObjectNode obj) {
      obj.fields().forEachRemaining(f -> {
        String ptr = prefix + "/" + f.getKey();
        JsonNode value = f.getValue();
        if (value.isTextual()) {
          String text = value.asText();
          if (!text.isBlank() && !looksLikePlaceholder(text)
              && (isCredentialFieldName(f.getKey()) || looksLikeSecret(text))) {
            violations.add(ptr);
          }
        } else {
          findTemplateSecrets(value, ptr, violations);
        }
      });
    } else if (node instanceof ArrayNode arr) {
      for (int i = 0; i < arr.size(); i++) findTemplateSecrets(arr.get(i), prefix + "/" + i, violations);
    }
  }

  private static void checkQuerySecrets(String path, String pointer, List<String> violations) {
    if (path == null || !path.contains("?")) return;
    String query = path.substring(path.indexOf('?') + 1);
    for (String pair : query.split("&")) {
      String key = pair.split("=", 2)[0];
      String decoded;
      try {
        decoded = java.net.URLDecoder.decode(key, java.nio.charset.StandardCharsets.UTF_8);
      } catch (IllegalArgumentException e) {
        decoded = key;
      }
      if (SECRET_QUERY_PARAM.matcher(decoded).matches()) violations.add(pointer + "?"+ decoded);
    }
  }
}
