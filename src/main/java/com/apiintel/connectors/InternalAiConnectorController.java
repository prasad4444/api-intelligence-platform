package com.apiintel.connectors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.Principal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only listing plus recording validation for the declarative internal-AI
 * connector templates (Phase 1, chunk 4 — scenarios A and B).
 *
 * <p>This controller deliberately creates no connections and stores nothing:
 * applying a template is the existing connect flow
 * ({@code POST /api/connections} with the definition returned by
 * {@link InternalAiConnectorTemplates#toConnectionDefinition}, credentials
 * supplied in the Vault), followed by the existing Studio
 * validate-and-activate flow. Keeping creation on the existing path means no
 * second connector registry, no second approval engine, and no bypass of the
 * private-host approval (F-SEC-01).
 */
@RestController
@RequestMapping("/api/internal-ai-connectors")
@PreAuthorize("isAuthenticated()")
public class InternalAiConnectorController {

  /** Summaries of the five templates (id, provider, strategy, auth type, capabilities). */
  @GetMapping("/templates")
  public ArrayNode templates(Principal p) {
    return InternalAiConnectorTemplates.summaries();
  }

  /** One full template document by id. */
  @GetMapping("/templates/{id}")
  public ObjectNode template(@PathVariable String id, Principal p) {
    return InternalAiConnectorTemplates.get(id);
  }

  /**
   * Validate a recorded connector without calling the live provider (Friday.ai
   * pilot path, prompt §10 steps 9–12). Body:
   * {@code {baseUrl, recorded: {...}, fixtureResponse: {...}, safePrompt: "..."}}.
   * Returns {@code {ok: true, extractedText: "..."}} or
   * {@code {ok: false, error: "..."}}. Never returns the recorded definition's
   * credential fields — recordings must not contain credentials in the first place.
   */
  @PostMapping("/templates/{id}/validate-recorded")
  public ObjectNode validateRecorded(@PathVariable String id,
                                     @RequestBody ObjectNode body, Principal p) {
    var out = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
    try {
      String baseUrl = body.path("baseUrl").asText("");
      ObjectNode recorded = body.path("recorded").isObject()
          ? (ObjectNode) body.get("recorded") : null;
      JsonNode fixture = body.has("fixtureResponse") ? body.get("fixtureResponse") : null;
      String text = InternalAiConnectorTemplates.validateRecorded(
          id, baseUrl, recorded, fixture, body.path("safePrompt").asText(""));
      out.put("ok", true);
      out.put("extractedText", text);
    } catch (IllegalArgumentException | IllegalStateException e) {
      out.put("ok", false);
      out.put("error", e.getMessage() == null ? "Validation failed" : e.getMessage());
    }
    return out;
  }
}
