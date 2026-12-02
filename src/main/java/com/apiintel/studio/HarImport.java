package com.apiintel.studio;

import com.apiintel.security.CaptureSanitizer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Sanitized HAR import. Keeps only XHR/fetch entries (or, when the resource
 * type is not recorded, requests that are not obviously static assets),
 * strips cookie/authorization/token headers and password-like body fields,
 * and reports everything removed so the user sees what was dropped.
 *
 * <p>All secret rules live in {@link CaptureSanitizer} — this class only
 * applies them to HAR entries. In addition to the original header + JSON
 * body scrubbing (D10 gaps, fixed in Phase 1): URL query strings are
 * scrubbed (tokens in {@code ?access_token=...} no longer leak into stored
 * captures), non-JSON form-encoded bodies are scrubbed pair by pair, and
 * {@code responsePreview} is scrubbed structurally for JSON and by token
 * patterns for anything else. CSRF header names are kept with a
 * {@code REDACTED} value so inference can still detect browser-backed
 * replay from the name.
 */
public final class HarImport {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final JsonNodeFactory J = JsonNodeFactory.instance;
  private static final long MAX_BYTES = 10L * 1024 * 1024;
  private static final Pattern STATIC_ASSET = Pattern.compile(
      "(?i)\\.(js|css|png|jpe?g|gif|svg|ico|woff2?|ttf|map|webp)(\\?.*)?$");

  private HarImport() {}

  /**
   * @return {captures:[{id,method,url,headers,body,status,contentType,responsePreview}],
   *          removed:{entries:int,headers:[...],bodyFields:[...],queryParams:[...],responseFields:[...]}}
   */
  public static ObjectNode sanitize(byte[] raw) {
    if (raw == null || raw.length == 0) throw new IllegalArgumentException("Empty HAR file");
    if (raw.length > MAX_BYTES) throw new IllegalArgumentException("HAR exceeds the 10MB limit");
    JsonNode har;
    try {
      har = JSON.readTree(raw);
    } catch (Exception e) {
      throw new IllegalArgumentException("Not a valid HAR (JSON) file");
    }
    JsonNode entries = har.path("log").path("entries");
    if (!entries.isArray()) throw new IllegalArgumentException("HAR has no log.entries");

    var out = J.objectNode();
    ArrayNode captures = out.putArray("captures");
    var removed = out.putObject("removed");
    Set<String> removedHeaders = new LinkedHashSet<>();
    Set<String> removedFields = new LinkedHashSet<>();
    Set<String> removedQueryParams = new LinkedHashSet<>();
    Set<String> removedResponseFields = new LinkedHashSet<>();
    int skipped = 0;

    for (JsonNode entry : entries) {
      String resourceType = entry.path("_resourceType").asText("").toLowerCase();
      JsonNode request = entry.path("request");
      String rawUrl = request.path("url").asText("");
      if (!rawUrl.startsWith("http")) { skipped++; continue; }
      if (!resourceType.isBlank() && !Set.of("xhr", "fetch").contains(resourceType)) {
        skipped++;
        continue;
      }
      String path = rawUrl.split("\\?", 2)[0];
      if (resourceType.isBlank() && STATIC_ASSET.matcher(path).find()) { skipped++; continue; }

      var capture = captures.addObject();
      capture.put("id", java.util.UUID.randomUUID().toString());
      capture.put("method", request.path("method").asText("GET"));
      capture.put("url", CaptureSanitizer.scrubUrl(rawUrl, removedQueryParams));
      var headers = capture.putObject("headers");
      for (JsonNode h : request.path("headers")) {
        String name = h.path("name").asText("");
        if (name.isBlank()) continue;
        String lower = name.toLowerCase();
        if (CaptureSanitizer.isSensitiveHeader(name)) {
          removedHeaders.add(lower);
          continue;
        }
        if (CaptureSanitizer.REDACT_VALUE_HEADERS.contains(lower)) {
          removedHeaders.add(lower);
          headers.put(lower, CaptureSanitizer.REDACTED);
          continue;
        }
        headers.put(lower, h.path("value").asText(""));
      }
      String body = request.path("postData").path("text").asText("");
      if (!body.isBlank()) body = CaptureSanitizer.sanitizeBody(body, removedFields);
      capture.put("body", body);
      JsonNode response = entry.path("response");
      capture.put("status", response.path("status").asInt(0));
      String contentType = response.path("content").path("mimeType").asText("");
      capture.put("contentType", contentType);
      String responseText = response.path("content").path("text").asText("");
      String preview = CaptureSanitizer.sanitizeResponsePreview(
          responseText, CaptureSanitizer.RESPONSE_PREVIEW_LIMIT);
      if (!preview.equals(responseText)) {
        // Record that the preview was scrubbed without leaking what was in it.
        removedResponseFields.add("responsePreview");
      }
      capture.put("responsePreview", preview);
      if (contentType.contains("event-stream")) capture.put("sse", true);
    }
    removed.put("entries", skipped);
    removedHeaders.forEach(removed.putArray("headers")::add);
    removedFields.forEach(removed.putArray("bodyFields")::add);
    removedQueryParams.forEach(removed.putArray("queryParams")::add);
    removedResponseFields.forEach(removed.putArray("responseFields")::add);
    out.put("kept", captures.size());
    return out;
  }
}
