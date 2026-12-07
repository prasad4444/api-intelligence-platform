package com.apiintel.studio;

import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.security.Principal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * Per-user Utilities Browser tab persistence. Only tab metadata is stored: order,
 * active tab, and restorable URLs. Credentials and token-bearing parameters are
 * stripped, sensitive authentication and callback URLs are never persisted, and
 * cookies, passwords, tokens, and browser session state stay in the browser profile.
 * Tabs are isolated per developer — one user's tabs are never visible to another.
 */
@Service
public class BrowserTabService {
  public static final String KIND = "browser-tabs";
  private static final Set<String> TOKEN_PARAMETERS = Set.of(
      "access_token", "id_token", "token", "code", "state", "session_state", "password",
      "client_secret", "api_key", "apikey", "auth", "sig", "signature", "samlresponse", "samlrequest");
  private static final Set<String> AUTH_CALLBACK_MARKERS = Set.of(
      "/oauth/callback", "/login/callback", "/auth/callback", "/sso/", "/saml/", "/oauth2/", "/.well-known/");

  private final RecordStore store;

  public BrowserTabService(RecordStore store) {
    this.store = store;
  }

  public ObjectNode save(ObjectNode body, Principal principal) {
    var tabs = new ArrayList<String>();
    if (body.path("tabs").isArray()) {
      for (var tab : body.path("tabs")) {
        if (tabs.size() >= 30) break;
        String sanitized = sanitize(tab.path("url").asText());
        if (sanitized != null) tabs.add(sanitized);
      }
    }
    int active = body.path("active").asInt(0);
    if (active < 0 || active >= Math.max(tabs.size(), 1)) active = 0;

    var existing = mine(principal.getName());
    var record = existing != null ? existing : store.parse("{}");
    var array = record.putArray("tabs");
    tabs.forEach(array::add);
    record.put("active", active);
    record.put("restorable", true);
    return store.save(KIND, record, principal.getName());
  }

  public ObjectNode restore(Principal principal) {
    var record = mine(principal.getName());
    if (record == null) {
      var empty = store.parse("{}");
      empty.putArray("tabs");
      empty.put("active", 0);
      empty.put("restorable", false);
      return empty;
    }
    return record;
  }

  public void delete(Principal principal) {
    var record = mine(principal.getName());
    if (record != null) store.delete(KIND, record.path("id").asText(), principal.getName());
  }

  private ObjectNode mine(String owner) {
    return store.list(KIND).stream()
        .filter(tab -> owner.equals(tab.path("owner").asText()))
        .findFirst().orElse(null);
  }

  /**
   * Returns the URL safe to persist, or null when it must never be stored.
   * Only http(s) URLs persist; credentials, fragments with tokens, and known
   * token-bearing query parameters are stripped; authentication and callback
   * URLs are skipped entirely.
   */
  static String sanitize(String input) {
    if (input == null || input.isBlank() || input.length() > 2048) return null;
    URI uri;
    try {
      uri = URI.create(input.strip());
    } catch (RuntimeException invalid) {
      return null;
    }
    if (!Set.of("http", "https").contains(uri.getScheme()) || uri.getHost() == null) return null;
    if (uri.getUserInfo() != null) return null;
    String path = uri.getRawPath() == null ? "" : uri.getRawPath().toLowerCase(java.util.Locale.ROOT);
    for (String marker : AUTH_CALLBACK_MARKERS) {
      if (path.contains(marker)) return null;
    }
    var kept = new ArrayList<String>();
    if (uri.getRawQuery() != null) {
      for (String pair : uri.getRawQuery().split("&")) {
        String name = pair.split("=", 2)[0].toLowerCase(java.util.Locale.ROOT);
        if (!TOKEN_PARAMETERS.contains(name) && kept.size() < 30) kept.add(pair);
      }
    }
    try {
      var clean = new URI(uri.getScheme(), null, uri.getHost(), uri.getPort(),
          uri.getRawPath(), kept.isEmpty() ? null : String.join("&", kept), null);
      return clean.toASCIIString();
    } catch (java.net.URISyntaxException invalid) {
      return null;
    }
  }
}
