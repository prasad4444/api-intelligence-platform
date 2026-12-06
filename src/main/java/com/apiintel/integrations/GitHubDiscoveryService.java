package com.apiintel.integrations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.Principal;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

/**
 * Per-developer GitHub organization, repository, and branch discovery. Results are only
 * ever those visible to the authenticated developer's own connection grant — an app
 * installation or shared credential never widens visibility. Discovery is cached per
 * (connection revision, user, organization) so reconnect, disconnect, or revocation
 * invalidates it; authentication and permission failures evict the cache immediately.
 */
@Service
public class GitHubDiscoveryService {
  private static final Duration CACHE_TTL = Duration.ofMinutes(5);
  private static final int MAX_RESULTS = 200;

  public enum DiscoveryState {
    OK,
    PENDING_ORG_AUTHORIZATION,
    EXPIRED_CREDENTIALS,
    INSUFFICIENT_PERMISSIONS,
    HOST_UNREACHABLE
  }

  public static class DiscoveryFailure extends IllegalArgumentException {
    public final DiscoveryState state;
    DiscoveryFailure(DiscoveryState state, String message) {
      super(message);
      this.state = state;
    }
  }

  private record Entry(Instant fetched, ArrayNode values) {}

  private final IntegrationService integrations;
  private final Map<String, Entry> cache = new ConcurrentHashMap<>();

  public GitHubDiscoveryService(IntegrationService integrations) {
    this.integrations = integrations;
  }

  public ObjectNode organizations(String connectionId, Principal principal) {
    integrations.authorize(connectionId);
    var config = integrations.config(connectionId);
    requireGitHub(config);
    return cached(config, principal.getName(), "orgs", "",
        () -> integrations.call(config, "GET", "/user/orgs", null, principal.getName()),
        node -> node);
  }

  public ObjectNode repositories(String connectionId, String organization, Principal principal) {
    integrations.authorize(connectionId);
    var config = integrations.config(connectionId);
    requireGitHub(config);
    String org = organization == null ? "" : organization.strip();
    if (!org.isEmpty() && !org.matches("[a-zA-Z0-9]([a-zA-Z0-9-]{0,37}[a-zA-Z0-9])?")) {
      throw new IllegalArgumentException("Enter a valid GitHub organization");
    }
    String path = org.isEmpty()
        ? "/user/repos?per_page=100&sort=updated&affiliation=owner,collaborator,organization_member"
        : "/orgs/" + org + "/repos?per_page=100&sort=updated";
    return cached(config, principal.getName(), "repos", org,
        () -> integrations.call(config, "GET", path, null, principal.getName()),
        node -> node);
  }

  public ObjectNode branches(String connectionId, String repository, Principal principal) {
    integrations.authorize(connectionId);
    var config = integrations.config(connectionId);
    requireGitHub(config);
    String repo = repository == null ? "" : repository.strip();
    if (!repo.matches("[a-zA-Z0-9-]+/[a-zA-Z0-9_][a-zA-Z0-9_.-]*")) {
      throw new IllegalArgumentException("Enter a GitHub repository as owner/repository");
    }
    // A manually entered repository is only ever resolved through the developer's own
    // grant: if the provider hides or rejects it, the failure is classified for the UI.
    return cached(config, principal.getName(), "branches", repo,
        () -> integrations.call(config, "GET", "/repos/" + repo + "/branches?per_page=100", null, principal.getName()),
        node -> node);
  }

  /** Drops all cached discovery for a connection, e.g. after disconnect or revocation. */
  public void invalidate(String connectionId) {
    cache.keySet().removeIf(key -> key.startsWith(connectionId + "|"));
  }

  private interface Fetch {
    JsonNode get();
  }

  private interface Shape {
    JsonNode apply(JsonNode node);
  }

  private ObjectNode cached(ObjectNode config, String username, String kind, String qualifier,
      Fetch fetch, Shape shape) {
    String key = config.path("id").asText() + "|" + username + "|" + config.path("revision").asInt()
        + "|" + kind + "|" + qualifier;
    var hit = cache.get(key);
    if (hit != null && hit.fetched().plus(CACHE_TTL).isAfter(Instant.now())) {
      return response(DiscoveryState.OK, hit.values(), true);
    }
    JsonNode raw;
    try {
      raw = fetch.get();
    } catch (IllegalArgumentException failure) {
      var classified = classify(failure);
      if (classified.state == DiscoveryState.EXPIRED_CREDENTIALS
          || classified.state == DiscoveryState.INSUFFICIENT_PERMISSIONS
          || classified.state == DiscoveryState.PENDING_ORG_AUTHORIZATION) {
        invalidate(config.path("id").asText());
      }
      throw classified;
    }
    var values = shape.apply(raw);
    var limited = values instanceof ArrayNode array ? array : null;
    if (limited == null) {
      throw new IllegalArgumentException("The provider returned an unexpected discovery response");
    }
    while (limited.size() > MAX_RESULTS) limited.remove(limited.size() - 1);
    var stored = limited.deepCopy();
    cache.put(key, new Entry(Instant.now(), stored));
    return response(DiscoveryState.OK, stored, false);
  }

  private ObjectNode response(DiscoveryState state, ArrayNode values, boolean cachedHit) {
    var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
    var out = mapper.createObjectNode();
    out.put("state", state.name());
    out.put("cached", cachedHit);
    out.set("values", values);
    return out;
  }

  /** Maps provider failures to distinct, actionable states without leaking credential material. */
  public static DiscoveryFailure classify(IllegalArgumentException failure) {
    String message = String.valueOf(failure.getMessage());
    String lower = message.toLowerCase(java.util.Locale.ROOT);
    if (message.contains("HTTP 401")) {
      return new DiscoveryFailure(DiscoveryState.EXPIRED_CREDENTIALS,
          "The connection credentials expired or were revoked. Reconnect the account and retry.");
    }
    if (message.contains("HTTP 403") && (lower.contains("sso") || lower.contains("saml"))) {
      return new DiscoveryFailure(DiscoveryState.PENDING_ORG_AUTHORIZATION,
          "The organization requires single sign-on authorization. Complete the provider's organization authorization flow, then retry.");
    }
    if (message.contains("HTTP 403")) {
      return new DiscoveryFailure(DiscoveryState.INSUFFICIENT_PERMISSIONS,
          "The connected account does not have permission for this organization or repository.");
    }
    if (message.contains("HTTP 404")) {
      return new DiscoveryFailure(DiscoveryState.INSUFFICIENT_PERMISSIONS,
          "The repository is not visible to the connected account. Check the owner/repository or the account's access.");
    }
    if (message.contains("Provider request failed")) {
      return new DiscoveryFailure(DiscoveryState.HOST_UNREACHABLE,
          "The GitHub host is unreachable from this deployment. Check network, DNS, proxy, and TLS configuration.");
    }
    return new DiscoveryFailure(DiscoveryState.HOST_UNREACHABLE,
        "The provider could not be reached or returned an unexpected response.");
  }

  private static void requireGitHub(ObjectNode config) {
    if (!"github".equals(config.path("provider").asText())) {
      throw new IllegalArgumentException("Select a GitHub connection");
    }
  }

  /** Extracts a trimmed array view without mutating the cached copy. */
  static ArrayNode trim(JsonNode node) {
    var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
    var out = mapper.createArrayNode();
    if (node instanceof ArrayNode array) {
      Iterator<JsonNode> it = array.elements();
      while (it.hasNext()) out.add(it.next());
    }
    return out;
  }

  /** Visible for cache tests. */
  int cacheSize() {
    return cache.size();
  }

  /** Visible for connection lifecycle hooks. */
  List<String> cacheKeys() {
    return List.copyOf(cache.keySet());
  }
}
