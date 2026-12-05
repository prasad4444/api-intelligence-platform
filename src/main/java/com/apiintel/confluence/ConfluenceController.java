package com.apiintel.confluence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.Principal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * Confluence read endpoints. Ownership is enforced in
 * {@link ConfluenceService} via {@code connections.getOwned}, exactly like
 * {@link com.apiintel.jira.JiraController}. The unified cross-provider
 * search lives in {@link com.apiintel.atlassian.AtlassianSearchController},
 * not here, so this controller stays one provider, one surface.
 */
@RestController
@PreAuthorize("isAuthenticated()")
public class ConfluenceController {

  private final ConfluenceService confluence;

  public ConfluenceController(ConfluenceService confluence) {
    this.confluence = confluence;
  }

  /**
   * CQL search. Pass raw CQL as {@code cql}, or plain text as {@code q}
   * (wrapped as {@code text ~ "q"}). When both are given, {@code cql} wins.
   */
  @GetMapping("/api/confluence/{connectionId}/search")
  public JsonNode search(@PathVariable String connectionId,
      @RequestParam(required = false) String cql,
      @RequestParam(required = false) String q,
      Principal principal) {
    String effective = cql != null && !cql.isBlank() ? cql
        : q != null && !q.isBlank() ? "text ~ \"" + q.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        : null;
    return confluence.search(connectionId, effective, principal.getName());
  }

  @GetMapping("/api/confluence/{connectionId}/content/{id}")
  public JsonNode content(@PathVariable String connectionId, @PathVariable String id,
      Principal principal) {
    return confluence.getContent(connectionId, id, principal.getName());
  }

  @GetMapping("/api/confluence/{connectionId}/spaces")
  public JsonNode spaces(@PathVariable String connectionId, Principal principal) {
    return confluence.listSpaces(connectionId, principal.getName());
  }

  /**
   * Accessible-resources sites for a Confluence site picker (D15). The
   * list is shared with Jira — see {@code ConfluenceService.listSites}.
   */
  @GetMapping("/api/confluence/{connectionId}/sites")
  public JsonNode sites(@PathVariable String connectionId, Principal principal) {
    return confluence.listSites(connectionId, principal.getName());
  }

  /**
   * Chooses the Confluence Cloud site for this connection. Validates
   * against the shared accessible-resources list when one is stored.
   */
  @PostMapping("/api/confluence/{connectionId}/site")
  public ObjectNode selectSite(@PathVariable String connectionId,
      @RequestBody ObjectNode body, Principal principal) {
    return confluence.selectSite(connectionId, body.path("cloudId").asText(""), principal.getName());
  }
}
