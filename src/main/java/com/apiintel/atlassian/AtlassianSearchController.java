package com.apiintel.atlassian;

import com.apiintel.audit.AuditService;
import com.apiintel.confluence.ConfluenceService;
import com.apiintel.jira.JiraService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.Principal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * Unified Atlassian search: one request fans out to Jira (JQL) and
 * Confluence (CQL) and returns per-provider sections. A provider that
 * fails never fails the whole search — its section carries the error and
 * the other provider's results are still returned.
 *
 * <p>Query mapping: the single {@code query} string is used as JQL for
 * Jira and as CQL for Confluence. Plain text is wrapped as
 * {@code text ~ "query"} for both (JQL and CQL both support the
 * {@code text} field with {@code ~}). Text that already looks like a
 * query — it contains {@code ~} or {@code =} — is passed through
 * unchanged, so advanced users can send raw JQL/CQL. That also means a
 * plain-text query containing {@code =} (e.g. "a = b") is treated as a
 * query, not as text; quote it or use the provider-specific endpoints
 * ({@code /api/jira/.../search}, {@code /api/confluence/.../search}) for
 * exact control.
 *
 * <p>Choice of controller: this is a separate controller rather than a
 * method on {@code ConfluenceController} because it owns no provider of
 * its own — it composes Jira + Confluence — and keeping it apart leaves
 * each provider controller one-provider, one-surface.
 */
@RestController
@PreAuthorize("isAuthenticated()")
public class AtlassianSearchController {

  private static final ObjectMapper JSON = new ObjectMapper();

  private final JiraService jira;
  private final ConfluenceService confluence;
  private final AuditService audit;

  public AtlassianSearchController(JiraService jira, ConfluenceService confluence,
      AuditService audit) {
    this.jira = jira;
    this.confluence = confluence;
    this.audit = audit;
  }

  @PostMapping("/api/atlassian/search")
  public ObjectNode search(@RequestBody ObjectNode body, Principal principal) {
    String query = body.path("query").asText("");
    if (query.isBlank() || query.length() > 4000) {
      throw new IllegalArgumentException("Enter a search query");
    }
    String jiraConnectionId = body.path("jiraConnectionId").asText("");
    String confluenceConnectionId = body.path("confluenceConnectionId").asText("");
    if (jiraConnectionId.isBlank() && confluenceConnectionId.isBlank()) {
      throw new IllegalArgumentException("Select a Jira or Confluence connection");
    }
    String username = principal.getName();
    var response = JSON.createObjectNode();
    response.put("query", query);
    if (!jiraConnectionId.isBlank()) {
      response.set("jira", searchJira(jiraConnectionId, toJql(query), username));
    }
    if (!confluenceConnectionId.isBlank()) {
      response.set("confluence", searchConfluence(confluenceConnectionId, toCql(query), username));
    }
    return response;
  }

  private ObjectNode searchJira(String connectionId, String jql, String username) {
    var section = JSON.createObjectNode();
    section.put("connectionId", connectionId);
    try {
      JsonNode result = jira.search(connectionId, jql, null, null, username);
      section.set("results", result.path("issues").isArray()
          ? result.path("issues") : JSON.createArrayNode());
      section.put("total", result.path("total").asInt(section.path("results").size()));
      section.putNull("error");
      audit.recordSearch(username, "jira", connectionId, jql,
          section.path("results").size(), "SUCCESS", "");
    } catch (RuntimeException failure) {
      section.set("results", JSON.createArrayNode());
      section.put("total", 0);
      section.put("error", failure.getMessage() == null ? "Jira search failed" : failure.getMessage());
      audit.recordSearch(username, "jira", connectionId, jql, 0,
          "FAILURE", section.path("error").asText());
    }
    return section;
  }

  private ObjectNode searchConfluence(String connectionId, String cql, String username) {
    var section = JSON.createObjectNode();
    section.put("connectionId", connectionId);
    try {
      JsonNode result = confluence.search(connectionId, cql, username);
      ArrayNode results = result.path("results").isArray()
          ? (ArrayNode) result.path("results") : JSON.createArrayNode();
      section.set("results", results);
      section.put("total", result.path("size").asInt(results.size()));
      section.putNull("error");
      // ConfluenceService already audited this call; the unified audit here
      // would double-count, so this path intentionally does not re-audit.
    } catch (RuntimeException failure) {
      section.set("results", JSON.createArrayNode());
      section.put("total", 0);
      section.put("error", failure.getMessage() == null ? "Confluence search failed" : failure.getMessage());
      // ConfluenceService audited the failure before rethrowing.
    }
    return section;
  }

  /** Plain text becomes {@code text ~ "query"}; query-looking text passes through. */
  public static String toJql(String query) {
    return looksLikeQuery(query) ? query : "text ~ \"" + escapePhrase(query) + "\"";
  }

  /** Plain text becomes {@code text ~ "query"}; query-looking text passes through. */
  public static String toCql(String query) {
    return looksLikeQuery(query) ? query : "text ~ \"" + escapePhrase(query) + "\"";
  }

  private static boolean looksLikeQuery(String query) {
    return query.contains("~") || query.contains("=");
  }

  private static String escapePhrase(String query) {
    return query.replace("\\", "\\\\").replace("\"", "\\\"");
  }
}
