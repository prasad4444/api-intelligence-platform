package com.apiintel.integrations;

import com.apiintel.diagnostics.ApiRequestLog;
import com.apiintel.security.Vault;
import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

@Service
public class ReplayService {

  private final RecordStore store;
  private final Vault vault;
  private final ConnectionService connections;
  private final ApprovedHosts approved;
  private final ObjectMapper json = new ObjectMapper();
  private final ConcurrentHashMap<String, Object> refreshLocks = new ConcurrentHashMap<>();
  private final ThreadLocal<Boolean> browserStarted = ThreadLocal.withInitial(() -> false);
  private final com.apiintel.oauth.TokenRefresher refresher;

  @org.springframework.beans.factory.annotation.Autowired
  public ReplayService(
    RecordStore store,
    Vault vault,
    ConnectionService connections,
    ApprovedHosts approved,
    com.apiintel.oauth.TokenRefresher refresher
  ) {
    this.store = store;
    this.vault = vault;
    this.connections = connections;
    this.approved = approved;
    this.refresher = refresher;
  }

  public ReplayService(
    RecordStore store,
    Vault vault,
    ConnectionService connections,
    ApprovedHosts approved
  ) {
    this(store, vault, connections, approved, new com.apiintel.oauth.TokenRefresher(store, vault, approved));
  }

  public boolean browserStartedDuringReplay() {
    return Boolean.TRUE.equals(browserStarted.get());
  }

  public ObjectNode replay(String captureId, ObjectNode input, String username) {
    browserStarted.set(false);
    var saved = store.get("captured-requests", captureId);
    if (!username.equals(saved.path("owner").asText())) {
      throw new org.springframework.security.access.AccessDeniedException("Captured request belongs to another user");
    }
    var connection = connections.getOwned(saved.path("connectionId").asText(), username);
    if (Set.of("NOT_CONNECTED", "RECONNECT_REQUIRED").contains(connection.path("state").asText())) {
      return errorResult(saved, connection, "RECONNECT_REQUIRED", "Reconnect required before replay");
    }
    String method = saved.path("method").asText("GET");
    boolean force = input.path("confirmNonIdempotent").asBoolean(false);
    if (!saved.path("idempotent").asBoolean(Set.of("GET", "HEAD", "OPTIONS").contains(method)) && !force) {
      return errorResult(saved, connection, "NON_IDEMPOTENT", "Confirm replay of a non-idempotent request");
    }
    URI uri = URI.create(saved.path("url").asText());
    enforceDestination(uri, connection);
    try {
      return execute(saved, connection, username, false);
    } catch (SessionExpiredException e) {
      synchronized (refreshLocks.computeIfAbsent(connection.path("id").asText(), id -> new Object())) {
        try {
          refreshSession(connection, username);
          return execute(saved, connection, username, true);
        } catch (SessionExpiredException | IllegalArgumentException refreshError) {
          connections.markReconnect(connection.path("id").asText(), username, refreshError.getMessage());
          return errorResult(saved, connection, "RECONNECT_REQUIRED", refreshError.getMessage());
        }
      }
    }
  }

  private ObjectNode execute(ObjectNode saved, ObjectNode connection, String username, boolean afterRefresh) {
    try {
      URI uri = URI.create(saved.path("url").asText());
      var builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30));
      String method = saved.path("method").asText("GET");
      String body = body(saved, connection);
      HttpRequest.BodyPublisher publisher = body == null
        ? HttpRequest.BodyPublishers.noBody()
        : HttpRequest.BodyPublishers.ofString(body);
      builder.method(method, publisher);
      applyHeaders(builder, saved, connection);
      HttpClient client = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(Duration.ofSeconds(15))
        .build();
      HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
      updateCookies(connection, response, username);
      int status = response.statusCode();
      if (status == 401 || isExpiry(response)) {
        throw new SessionExpiredException("Provider session expired");
      }
      if (status == 403) {
        return errorResult(saved, connection, "FORBIDDEN", "Insufficient permissions for this destination");
      }
      if (status == 429) {
        return errorResult(saved, connection, "RATE_LIMITED", "Provider rate limit reached");
      }
      return success(saved, connection, response, afterRefresh);
    } catch (SessionExpiredException e) {
      throw e;
    } catch (Exception e) {
      return errorResult(saved, connection, "ERROR", e.getMessage() == null ? "Replay failed" : e.getMessage());
    }
  }

  private ObjectNode success(ObjectNode saved, ObjectNode connection, HttpResponse<String> response, boolean refreshed) throws Exception {
    String raw = response.body() == null ? "" : response.body();
    boolean truncated = raw.length() > DiscoveryService.MAX_BODY;
    if (truncated) raw = raw.substring(0, DiscoveryService.MAX_BODY);
    ObjectNode result = json.createObjectNode();
    result.put("connectorId", connection.path("id").asText());
    result.put("requestId", saved.path("id").asText());
    result.put("platformRequestId", ApiRequestLog.requestId());
    result.put("upstreamStatus", response.statusCode());
    result.put("contentType", response.headers().firstValue("content-type").orElse(""));
    result.put("truncated", truncated);
    result.put("refreshedSession", refreshed);
    result.put("browserUsed", browserStartedDuringReplay());
    String contentType = result.path("contentType").asText();
    if (contentType.contains("application/json") || raw.trim().startsWith("{") || raw.trim().startsWith("[")) {
      try {
        result.set("data", json.readTree(raw.isBlank() ? "null" : raw));
      } catch (Exception e) {
        result.put("dataText", raw);
        result.putObject("error").put("code", "NON_JSON").put("message", "Response was not valid JSON");
      }
    } else if (contentType.contains("text/event-stream") || raw.startsWith("data:")) {
      result.set("data", parseSse(raw));
    } else if (raw.isBlank()) {
      result.putNull("data");
    } else {
      result.put("dataText", raw);
    }
    store.audit(saved.path("owner").asText(), "connection:replay", saved.path("id").asText());
    return result;
  }

  private ObjectNode parseSse(String raw) {
    var array = json.createArrayNode();
    for (String line : raw.split("\n")) {
      if (line.startsWith("data:")) {
        String payload = line.substring(5).trim();
        if (payload.equals("[DONE]")) continue;
        try {
          array.add(json.readTree(payload));
        } catch (Exception e) {
          array.add(payload);
        }
      }
    }
    return json.createObjectNode().set("events", array);
  }

  private void applyHeaders(HttpRequest.Builder builder, ObjectNode saved, ObjectNode connection) {
    JsonNode headers = saved.path("headers");
    if (headers.isObject()) {
      headers.fields().forEachRemaining(entry -> {
        String name = entry.getKey();
        if (name.equalsIgnoreCase("content-length") || name.equalsIgnoreCase("host") || name.equalsIgnoreCase("authorization") || name.equalsIgnoreCase("cookie")) {
          return;
        }
        if (Set.of("user-agent", "accept", "referer", "origin", "content-type", "accept-language").contains(name.toLowerCase(Locale.ROOT))
            || name.toLowerCase(Locale.ROOT).startsWith("x-")) {
          builder.header(name, entry.getValue().asText());
        }
      });
    }
    String credential = vault.getScoped(connection.path("ownerId").asText(), connection.path("id").asText(), "credential");
    if (!credential.isBlank()) {
      String type = connection.path("authType").asText("BEARER");
      switch (type) {
        case "AUTHORIZATION" -> builder.header("Authorization", credential.trim());
        case "BEARER" -> builder.header("Authorization", "Bearer " + credential.trim().replaceFirst("(?i)^Bearer +", ""));
        case "API_KEY" -> builder.header(connection.path("headerName").asText("X-API-Key"), credential);
        default -> {
        }
      }
    }
    String cookies = cookieHeader(saved, connection, URI.create(saved.path("url").asText()));
    if (!cookies.isBlank()) builder.header("Cookie", cookies);
  }

  /**
   * D3: the body for <em>this</em> saved capture is addressed directly
   * through the {@code bodyRef} the sanitized capture path stored on the
   * record. The old code prefix-scanned the vault for the first
   * {@code capture-body-*} entry of the connection, so a connection with
   * several saved captures replayed the wrong body. Rows saved before
   * refs existed fall back to the prefix scan (then the scrubbed preview).
   */
  private String body(ObjectNode saved, ObjectNode connection) {
    String ownerId = connection.path("ownerId").asText();
    String connectionId = connection.path("id").asText();
    if (saved.hasNonNull("bodyRef")) {
      String body = vault.getScoped(ownerId, connectionId, saved.path("bodyRef").asText());
      return body == null || body.isBlank() ? null : body;
    }
    if (saved.path("bodyStored").asBoolean()) {
      for (String name : vault.scopedNames(ownerId, connectionId)) {
        if (name.startsWith("capture-body-")) return vault.getScoped(ownerId, connectionId, name);
      }
    }
    return saved.path("bodyPreview").asText(null);
  }

  /**
   * D3: the cookies for <em>this</em> saved capture are addressed
   * directly through its {@code cookieRef}. Without a ref, the stored
   * browser session (domain/path/secure-checked below) is used, and only
   * pre-D3 rows fall back to the first {@code capture-cookie-*} vault entry.
   */
  private String cookieHeader(ObjectNode saved, ObjectNode connection, URI uri) {
    String ownerId = connection.path("ownerId").asText();
    String connectionId = connection.path("id").asText();
    if (saved != null && saved.hasNonNull("cookieRef")) {
      String header = vault.getScoped(ownerId, connectionId, saved.path("cookieRef").asText());
      return header == null ? "" : header;
    }
    String session = vault.getScoped(ownerId, connectionId, "session");
    if (session.isBlank()) {
      for (String name : vault.scopedNames(connection.path("ownerId").asText(), connection.path("id").asText())) {
        if (name.startsWith("capture-cookie-")) {
          return vault.getScoped(connection.path("ownerId").asText(), connection.path("id").asText(), name);
        }
      }
      return "";
    }
    try {
      JsonNode root = json.readTree(session);
      List<String> pairs = new ArrayList<>();
      for (JsonNode cookie : root.path("cookies")) {
        if (!cookieAllowed(cookie, uri)) continue;
        pairs.add(cookie.path("name").asText() + "=" + cookie.path("value").asText());
      }
      return String.join("; ", pairs);
    } catch (Exception e) {
      return "";
    }
  }

  private boolean cookieAllowed(JsonNode cookie, URI uri) {
    String domain = cookie.path("domain").asText("");
    String path = cookie.path("path").asText("/");
    boolean secure = cookie.path("secure").asBoolean(false);
    // D11: an expired cookie (stored expiresAt, from Expires/Max-Age) is
    // never sent — the old code had no expiry concept at all.
    if (cookie.hasNonNull("expiresAt")
        && cookie.path("expiresAt").asLong(Long.MAX_VALUE) <= System.currentTimeMillis()) {
      return false;
    }
    if (secure && !"https".equals(uri.getScheme())) return false;
    if (!domain.isBlank()) {
      String host = uri.getHost() == null ? "" : uri.getHost();
      String normalized = domain.startsWith(".") ? domain.substring(1) : domain;
      if (!host.equalsIgnoreCase(normalized) && !host.toLowerCase(Locale.ROOT).endsWith("." + normalized.toLowerCase(Locale.ROOT))) {
        return false;
      }
    }
    String uriPath = uri.getPath() == null || uri.getPath().isBlank() ? "/" : uri.getPath();
    return uriPath.startsWith(path.isBlank() ? "/" : path);
  }

  /**
   * D11: {@code set-cookie} handling with expiry and dedup. The old code
   * appended every cookie on every replay — no expiry, no dedup, path
   * always {@code /}, domain always forced to the connection base host —
   * so the vault session grew without bound and stale cookies were sent
   * forever. Now: {@code Expires} / {@code Max-Age} are honoured
   * (expired cookies are dropped, and a {@code Max-Age=0} / past
   * {@code Expires} deletes the stored cookie); cookies dedup by
   * (name, domain, path) with the newest value winning; the response's
   * own {@code Path} / {@code Domain} are preserved instead of being
   * forced. The stored {@code expiresAt} (epoch millis) is what
   * {@link #cookieAllowed} checks before sending.
   */
  private void updateCookies(ObjectNode connection, HttpResponse<String> response, String username) {
    List<String> setCookies = response.headers().allValues("set-cookie");
    if (setCookies.isEmpty()) return;
    try {
      String ownerId = connection.path("ownerId").asText();
      String connectionId = connection.path("id").asText();
      String session = vault.getScoped(ownerId, connectionId, "session");
      ObjectNode root = session.isBlank() ? json.createObjectNode() : (ObjectNode) json.readTree(session);
      var cookies = root.withArray("cookies");
      String defaultDomain = URI.create(connection.path("baseUrl").asText()).getHost();
      for (String header : setCookies) {
        String[] parts = header.split(";", 2);
        String[] nv = parts[0].split("=", 2);
        if (nv.length < 2) continue;
        String name = nv[0].trim();
        String value = nv[1].trim();
        String path = "/";
        String domain = defaultDomain;
        Long expiresAt = null;
        boolean delete = false;
        if (parts.length > 1) {
          for (String attr : parts[1].split(";")) {
            String[] kv = attr.trim().split("=", 2);
            String attrName = kv[0].trim().toLowerCase(Locale.ROOT);
            String attrValue = kv.length > 1 ? kv[1].trim() : "";
            switch (attrName) {
              case "path" -> { if (!attrValue.isBlank()) path = attrValue; }
              case "domain" -> { if (!attrValue.isBlank()) domain = attrValue.replaceFirst("^\\.", ""); }
              case "max-age" -> {
                try {
                  long seconds = Long.parseLong(attrValue);
                  if (seconds <= 0) delete = true;
                  else expiresAt = System.currentTimeMillis() + seconds * 1000L;
                } catch (NumberFormatException ignored) {
                }
              }
              case "expires" -> {
                try {
                  long epoch = java.time.ZonedDateTime.parse(attrValue,
                      java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                      .toInstant().toEpochMilli();
                  if (epoch <= System.currentTimeMillis()) delete = true;
                  else expiresAt = epoch;
                } catch (RuntimeException ignored) {
                }
              }
              default -> { }
            }
          }
        }
        // Dedup by (name, domain, path): remove any stored cookie with
        // the same triple, then add the new one — unless it deletes it.
        for (int i = cookies.size() - 1; i >= 0; i--) {
          JsonNode existing = cookies.get(i);
          if (name.equals(existing.path("name").asText())
              && domain.equalsIgnoreCase(existing.path("domain").asText(""))
              && path.equals(existing.path("path").asText("/"))) {
            cookies.remove(i);
          }
        }
        if (delete) continue;
        ObjectNode cookie = json.createObjectNode();
        cookie.put("name", name);
        cookie.put("value", value);
        cookie.put("path", path);
        cookie.put("domain", domain);
        if (expiresAt != null) cookie.put("expiresAt", expiresAt);
        cookies.add(cookie);
      }
      vault.putScoped(ownerId, connectionId, "session", root.toString());
      connection.put("hasSession", true);
      store.save("connections", connection, username);
    } catch (Exception ignored) {
    }
  }

  private void refreshSession(ObjectNode connection, String username) {
    // Unified with OAuthService: a single coordinated refresh per connection.
    try {
      refresher.refresh(connection, username);
    } catch (RuntimeException e) {
      throw new SessionExpiredException("Reconnect required");
    }
  }

  private void enforceDestination(URI uri, ObjectNode connection) {
    approved.enforce(uri.toString(), connection);
  }

  private boolean isExpiry(HttpResponse<String> response) {
    String www = response.headers().firstValue("www-authenticate").orElse("").toLowerCase(Locale.ROOT);
    return www.contains("invalid_token") || www.contains("expired");
  }

  private ObjectNode errorResult(ObjectNode saved, ObjectNode connection, String code, String message) {
    ObjectNode result = json.createObjectNode();
    result.put("connectorId", connection.path("id").asText());
    result.put("requestId", saved.path("id").asText());
    result.put("platformRequestId", ApiRequestLog.requestId());
    result.put("upstreamStatus", 0);
    result.put("contentType", "");
    result.put("truncated", false);
    result.put("browserUsed", browserStartedDuringReplay());
    result.putNull("data");
    result.putObject("error").put("code", code).put("message", message);
    return result;
  }

  static class SessionExpiredException extends RuntimeException {
    SessionExpiredException(String message) {
      super(message);
    }
  }
}
