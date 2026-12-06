package com.apiintel.workspace;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.apiintel.integrations.IntegrationService;
import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class GitHubCollectionControllerTest {

  @Test
  void readsAuthorizedControllerAtExactRefAndGeneratesStaticRequests() {
    var integrations = mock(IntegrationService.class);
    var config = JsonNodeFactory.instance.objectNode().put("provider", "github");
    when(integrations.config("gh")).thenReturn(config);
    String source = """
        @org.springframework.web.bind.annotation.RestController
        @RequestMapping(path = {"/api", "/internal"})
        class Orders {
          // @GetMapping("/not-a-route")
          @GetMapping(path = "/orders/{id}") Object get() { return null; }
          @RequestMapping(value = "/orders", method = {RequestMethod.POST, RequestMethod.HEAD})
          void orders() {}
          @GetMapping(Paths.DYNAMIC) void dynamic() {}
        }
        """;
    String content = Base64.getEncoder().encodeToString(source.getBytes(StandardCharsets.UTF_8));
    String endpoint = "/repos/org/server/contents/src/Orders%20Controller.java?ref=release%2Fdemo";
    when(integrations.call(config, "GET", endpoint, null, "alice")).thenReturn(
        JsonNodeFactory.instance.objectNode().put("type", "file").put("encoding", "base64").put("content", content));
    var controller = new GitHubCollectionController(integrations, new SpecService(mock(RecordStore.class)), mock(LocalGitRepository.class), mock(LocalCheckoutRepositoryAccessService.class));

    var result = controller.collection(
        new GitHubCollectionController.Source("gh", "org/server", "release/demo", "src/Orders Controller.java"),
        () -> "alice");

    var calls = inOrder(integrations);
    calls.verify(integrations).authorize("gh");
    calls.verify(integrations).config("gh");
    calls.verify(integrations).call(config, "GET", endpoint, null, "alice");
    assertEquals(6, result.path("item").size());
    assertEquals("{{baseUrl}}/api/orders/{{path_id}}", result.at("/item/0/request/url").asText());
    assertEquals("path_id", result.at("/variable/1/key").asText());
    assertFalse(result.toString().contains("not-a-route"));
  }

  @Test
  void traversalAndOtherProvidersAreRejectedBeforeAnyOutboundCall() {
    var integrations = mock(IntegrationService.class);
    var controller = new GitHubCollectionController(integrations, mock(SpecService.class), mock(LocalGitRepository.class), mock(LocalCheckoutRepositoryAccessService.class));

    assertThrows(IllegalArgumentException.class, () -> controller.collection(
        new GitHubCollectionController.Source("gh", "org/server", "", "src/../config.yaml"), () -> "alice"));
    verifyNoInteractions(integrations);

    when(integrations.config("jira")).thenReturn(JsonNodeFactory.instance.objectNode().put("provider", "jira"));
    assertThrows(IllegalArgumentException.class, () -> controller.collection(
        new GitHubCollectionController.Source("jira", "org/server", "", "api.yaml"), () -> "alice"));
    verify(integrations).authorize("jira");
    verify(integrations).config("jira");
    verifyNoMoreInteractions(integrations);
  }
}
