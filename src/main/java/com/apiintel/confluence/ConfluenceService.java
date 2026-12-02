package com.apiintel.confluence;

import com.apiintel.audit.AuditService;
import com.apiintel.integrations.ConnectionService;
import com.apiintel.integrations.IntegrationService;
import com.apiintel.oauth.TokenRefresher;
import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.springframework.stereotype.Service;

/**
 * Confluence read APIs bound to the requesting user's own connection.
 * Follows the {@code JiraService} pattern exactly.
 * Routing:
 *  - OAuth 3LO:        https://api.atlassian.com/ex/confluence/{cloudId}/wiki/rest/api/...
 *  - email+API token:  {site}/rest/api/... (Basic auth handled by JIRA_TOKEN)
 * The same Atlassian API token works for Jira and Confluence Cloud on the
 * same site: one token, same account email, two base paths. Confluence has
 * no data-center branch here — Confluence Server/DC uses a different REST
 * shape and is out of scope for this branch.
 *
 * <p>OAuth 3LO is built in this branch because the Jira OAuth path extends
 * cleanly: the same {@link TokenRefresher#ensureFresh} refreshes the token
 * and the same {@code AUTHORIZATION} runtime applies. The one Confluence
 * difference is the {@code /wiki} segment in the 3LO route
 * ({@code /ex/confluence/{cloudId}/wiki/rest/api/...}), which is the route
 * Atlassian documents for Confluence Cloud via 3LO. The route is pinned by
 * a WireMock fixture test ({@code ConfluenceWikiRouteTest}, plus
 * {@code OAuthVerifyTest.oauthConfluenceVerifyUsesWikiRoute}) so a
 * regression cannot silently move it — but it has NOT been verified
 * against a live Atlassian tenant in this environment; the first live
 * OAuth Confluence call should still confirm it (D15).
 *
 * <p>Site picking (D15): there is no Confluence-only accessible-resources
 * picker. The OAuth callback stores the account's accessible-resources
 * sites on the connection as {@code jiraSites} (the Jira site picker reads
 * the same list), and Confluence reuses that list: {@link #selectSite}
 * validates a {@code cloudId} against it, and {@link #listSites} exposes
 * it for a Confluence picker UI. The two products share one Atlassian
 * account and one site list, so a separate Confluence-only fetch would
 * duplicate the callback's work — the dependency is documented here
 * instead of built twice.
 *
 * <p>Writes are roadmap: there is deliberately no
 * {@code PersonalConnectionExecutor} here and no propose method. When
 * Confluence writes arrive they go through the approvals pipeline exactly
 * like {@code JiraService.proposeIssue}.
 */
@Service
public class ConfluenceService {

  public static final String ATLASSIAN_API = "https://api.atlassian.com";

  private final RecordStore store;
  private final ConnectionService connections;
  private final IntegrationService integrations;
  private final TokenRefresher refresher;
  private final AuditService audit;

  public ConfluenceService(RecordStore store, ConnectionService connections,
      IntegrationService integrations, TokenRefresher refresher, AuditService audit) {
    this.store = store;
    this.connections = connections;
    this.integrations = integrations;
    this.refresher = refresher;
    this.audit = audit;
  }

  /**
   * CQL search (Confluence Cloud). {@code cql} is raw CQL — callers that
   * only have plain text should wrap it first as {@code text ~ "query"}
   * (see {@code AtlassianSearchController#toCql}). Results are capped at 25.
   */
  public JsonNode search(String connectionId, String cql, String username) {
    var connection = connections.getOwned(connectionId, username);
    if (cql == null || cql.isBlank() || cql.length() > 4000) {
      throw new IllegalArgumentException("Enter a Confluence search query");
    }
    String path = "/rest/api/content/search?cql="
        + URLEncoder.encode(cql, StandardCharsets.UTF_8) + "&limit=25";
    try {
      JsonNode result;
      if (oauth(connection)) {
        var runtime = oauthRuntime(connection, username);
        result = integrations.call(runtime, "GET", api(connection, "/content/search?cql="
            + URLEncoder.encode(cql, StandardCharsets.UTF_8) + "&limit=25"), null, username);
      } else {
        var runtime = connections.runtimeConfig(connection);
        result = integrations.call(runtime, "GET", path, null, username);
      }
      audit.recordSearch(username, "confluence", connectionId, cql,
          result.path("results").isArray() ? result.path("results").size() : 0,
          "SUCCESS", "");
      return result;
    } catch (RuntimeException failure) {
      audit.recordSearch(username, "confluence", connectionId, cql, 0,
          "FAILURE", failure.getMessage() == null ? "Confluence search failed" : failure.getMessage());
      throw failure;
    }
  }

  /** One page by content id, with rendered view body and version. */
  public JsonNode getContent(String connectionId, String id, String username) {
    var connection = connections.getOwned(connectionId, username);
    if (id == null || !id.matches("\\d+")) {
      throw new IllegalArgumentException("Enter a Confluence content id (numbers only)");
    }
    if (oauth(connection)) {
      var runtime = oauthRuntime(connection, username);
      return integrations.call(runtime, "GET",
          api(connection, "/content/" + id + "?expand=body.view,version"), null, username);
    }
    var runtime = connections.runtimeConfig(connection);
    return integrations.call(runtime, "GET",
        "/rest/api/content/" + id + "?expand=body.view,version", null, username);
  }

  /** Spaces visible to the connected account, capped at 25. */
  public JsonNode listSpaces(String connectionId, String username) {
    var connection = connections.getOwned(connectionId, username);
    if (oauth(connection)) {
      var runtime = oauthRuntime(connection, username);
      return integrations.call(runtime, "GET", api(connection, "/space?limit=25"), null, username);
    }
    var runtime = connections.runtimeConfig(connection);
    return integrations.call(runtime, "GET", "/rest/api/space?limit=25", null, username);
  }

  public boolean oauth(ObjectNode connection) {
    return !connection.path("cloudId").asText("").isBlank()
        || "OAUTH".equals(connection.path("authType").asText(""));
  }

  /**
   * Sites the connected Atlassian account can reach, for a Confluence site
   * picker. The list is the shared accessible-resources list the OAuth
   * callback stores as {@code jiraSites} (D15 — documented Jira-picker
   * dependency, not a second fetch): Jira and Confluence share one account
   * and one site list. Empty when the connection has never completed the
   * OAuth callback — pick a site in Jira first, or paste a {@code cloudId}
   * into {@link #selectSite} (accepted when the stored list is empty).
   */
  public ObjectNode listSites(String connectionId, String username) {
    var connection = connections.getOwned(connectionId, username);
    var out = store.parse("{}");
    var sites = out.putArray("sites");
    var stored = connection.path("jiraSites");
    if (stored.isArray()) {
      for (JsonNode site : stored) sites.add(site.deepCopy());
    }
    out.put("sharedWithJira", true);
    out.put("note", stored.isArray() && stored.size() > 0
        ? "Shared Atlassian accessible-resources list (stored as jiraSites by the OAuth callback)."
        : "No accessible-resources list stored yet — pick a site in Jira first, or paste a cloudId.");
    return out;
  }

  /**
   * Chooses the Confluence Cloud site ({@code cloudId}) for this
   * connection. Mirrors {@link com.apiintel.jira.JiraService#selectSite}:
   * when the shared accessible-resources list is present, the id must be
   * in it; when it is absent (OAuth callback never ran for this row), any
   * well-formed id is accepted and the first successful verify confirms it.
   */
  public ObjectNode selectSite(String connectionId, String cloudId, String username) {
    var connection = connections.getOwned(connectionId, username);
    if (cloudId == null || !cloudId.matches("[a-zA-Z0-9-]{6,80}")) {
      throw new IllegalArgumentException("Choose one of the accessible Confluence sites");
    }
    var sites = connection.path("jiraSites");
    boolean found = false;
    if (sites.isArray()) {
      for (JsonNode site : sites) {
        if (cloudId.equals(site.path("id").asText())) found = true;
      }
    }
    if (sites.isArray() && sites.size() > 0 && !found) {
      throw new IllegalArgumentException("That site is not in the accessible-resources list for this account");
    }
    connection.put("cloudId", cloudId);
    return connections.redact(store.save("connections", connection, username));
  }

  /**
   * OAuth 3LO identity probe used by {@link ConnectionService#verify} (D1):
   * refreshes the token, routes via
   * {@code api.atlassian.com/ex/confluence/{cloudId}/wiki}, and calls
   * {@code /user/current}. See {@code JiraService.verifyIdentity} for the
   * Jira equivalent; the {@code /wiki} segment is the route Atlassian
   * documents for Confluence Cloud via 3LO — pinned by a WireMock fixture
   * test, still awaiting its first live-tenant confirmation (D15).
   * documents for Confluence Cloud via 3LO and is still awaiting its first
   * live-tenant confirmation (D15).
   */
  public JsonNode verifyIdentity(ObjectNode connection, String username) {
    var runtime = oauthRuntime(connection, username);
    return integrations.call(runtime, "GET", api(connection, "/user/current"), null, username);
  }

  /**
   * 3LO route for Confluence Cloud. Note the {@code /wiki} segment, which
   * Jira's route does not have. The route is pinned by a WireMock fixture
   * test (see {@code ConfluenceWikiRouteTest}); live-check it against a
   * real tenant on first use — see the class Javadoc (D15).
   */
  private String api(ObjectNode connection, String path) {
    return "/ex/confluence/" + connection.path("cloudId").asText() + "/wiki/rest/api" + path;
  }

  /**
   * OAuth 3LO runtime for this connection: fresh token
   * ({@link TokenRefresher#ensureFresh}), {@code api.atlassian.com} base,
   * and the stored credential sent as a plain {@code Authorization} header.
   * Public so {@link ConnectionService#verify} can route OAuth verification
   * through it (D1) instead of the unauthenticated site-URL path.
   */
  public ObjectNode oauthRuntime(ObjectNode connection, String username) {
    try {
      refresher.ensureFresh(connection, username);
    } catch (RuntimeException e) {
      connections.markSessionExpired(connection.path("id").asText(), username, "Reconnect required");
      throw e;
    }
    var runtime = connections.runtimeConfig(connection);
    runtime.put("baseUrl", connection.path("apiBase").asText("").isBlank()
        ? ATLASSIAN_API : connection.path("apiBase").asText());
    runtime.put("authType", "AUTHORIZATION");
    return runtime;
  }
}
