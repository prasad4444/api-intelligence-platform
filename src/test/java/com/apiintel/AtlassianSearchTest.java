package com.apiintel;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.apiintel.atlassian.AtlassianSearchController;
import com.apiintel.audit.AuditService;
import com.apiintel.confluence.ConfluenceService;
import com.apiintel.jira.JiraService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.Principal;
import org.junit.jupiter.api.*;

/**
 * Unified search: query mapping (plain text vs raw JQL/CQL) and the
 * failure-isolation contract — one provider failing must not fail the
 * whole search. Services are mocked; no HTTP is involved.
 */
class AtlassianSearchTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Principal ALICE = () -> "alice";

  JiraService jira;
  ConfluenceService confluence;
  AuditService audit;
  AtlassianSearchController controller;

  @BeforeEach
  void setup() {
    jira = mock(JiraService.class);
    confluence = mock(ConfluenceService.class);
    audit = mock(AuditService.class);
    controller = new AtlassianSearchController(jira, confluence, audit);
  }

  private ObjectNode body(String jiraId, String confluenceId, String query) {
    var body = JSON.createObjectNode();
    if (jiraId != null) body.put("jiraConnectionId", jiraId);
    if (confluenceId != null) body.put("confluenceConnectionId", confluenceId);
    body.put("query", query);
    return body;
  }

  @Test
  void plainTextIsWrappedForBothProviders() {
    assertEquals("text ~ \"deploy guide\"", AtlassianSearchController.toCql("deploy guide"));
    assertEquals("text ~ \"deploy guide\"", AtlassianSearchController.toJql("deploy guide"));
  }

  @Test
  void queryLookingTextPassesThroughUnchanged() {
    assertEquals("project = ENG AND status = Open",
      AtlassianSearchController.toJql("project = ENG AND status = Open"));
    assertEquals("type = page AND text ~ \"deploy\"",
      AtlassianSearchController.toCql("type = page AND text ~ \"deploy\""));
  }

  @Test
  void quotesAreEscapedInWrappedPhrases() {
    assertEquals("text ~ \"say \\\"hi\\\"\"",
      AtlassianSearchController.toCql("say \"hi\""));
  }

  @Test
  void bothProvidersSucceed() {
    when(jira.search(eq("j1"), eq("text ~ \"deploy\""), isNull(), isNull(), eq("alice")))
      .thenReturn(JSON.createObjectNode()
        .put("total", 1)
        .set("issues", JSON.createArrayNode().add(JSON.createObjectNode().put("key", "ENG-1"))));
    when(confluence.search(eq("c1"), eq("text ~ \"deploy\""), eq("alice")))
      .thenReturn(JSON.createObjectNode()
        .put("size", 2)
        .set("results", JSON.createArrayNode()
          .add(JSON.createObjectNode().put("id", "10"))
          .add(JSON.createObjectNode().put("id", "11"))));
    var response = controller.search(body("j1", "c1", "deploy"), ALICE);
    assertEquals("deploy", response.path("query").asText());
    assertEquals(1, response.path("jira").path("total").asInt());
    assertEquals("ENG-1", response.path("jira").path("results").get(0).path("key").asText());
    assertTrue(response.path("jira").path("error").isNull());
    assertEquals(2, response.path("confluence").path("total").asInt());
    verify(audit).recordSearch(eq("alice"), eq("jira"), eq("j1"),
      eq("text ~ \"deploy\""), eq(1), eq("SUCCESS"), eq(""));
  }

  @Test
  void jiraFailureDoesNotFailConfluence() {
    when(jira.search(anyString(), anyString(), isNull(), isNull(), eq("alice")))
      .thenThrow(new IllegalArgumentException("Provider returned HTTP 401. check the authorization scheme"));
    when(confluence.search(eq("c1"), eq("text ~ \"deploy\""), eq("alice")))
      .thenReturn(JSON.createObjectNode()
        .put("size", 1)
        .set("results", JSON.createArrayNode().add(JSON.createObjectNode().put("id", "10"))));
    var response = controller.search(body("j1", "c1", "deploy"), ALICE);
    assertEquals(0, response.path("jira").path("total").asInt());
    assertTrue(response.path("jira").path("error").asText().contains("401"));
    assertEquals(1, response.path("confluence").path("total").asInt());
    verify(audit).recordSearch(eq("alice"), eq("jira"), eq("j1"),
      eq("text ~ \"deploy\""), eq(0), eq("FAILURE"), anyString());
  }

  @Test
  void singleProviderSearchOmitsTheOtherSection() {
    when(confluence.search(eq("c1"), eq("text ~ \"deploy\""), eq("alice")))
      .thenReturn(JSON.createObjectNode().put("size", 0).set("results", JSON.createArrayNode()));
    var response = controller.search(body(null, "c1", "deploy"), ALICE);
    assertFalse(response.has("jira"));
    assertTrue(response.has("confluence"));
    verifyNoInteractions(jira);
  }

  @Test
  void noConnectionSelectedIsRejected() {
    assertThrows(IllegalArgumentException.class,
      () -> controller.search(body(null, null, "deploy"), ALICE));
  }

  @Test
  void blankQueryIsRejected() {
    assertThrows(IllegalArgumentException.class,
      () -> controller.search(body("j1", null, "  "), ALICE));
  }
}
