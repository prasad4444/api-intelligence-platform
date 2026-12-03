package com.apiintel.integrations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.apiintel.chat.ChatContextService;
import com.apiintel.chat.ConfirmationGrants;
import com.apiintel.policy.PolicyProperties;
import com.apiintel.policy.PolicyService;
import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

/**
 * MANUAL_APPROVAL_REQUIRED in {@link AiToolsController#send}: with the mode
 * on, a send that would have executed directly becomes a pending proposal;
 * with it off, the same send executes. Collaborators are Mockito mocks —
 * only the branch under test is exercised.
 */
class AiToolsControllerPolicyTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private static ObjectNode connector() {
    var node = JSON.createObjectNode();
    node.put("id", "ai1");
    node.put("revision", 1);
    node.put("enabled", true);
    node.put("aiChatEnabled", true);
    node.put("aiRequiresApproval", false);
    node.put("provider", "openai");
    node.put("baseUrl", "https://api.openai.com");
    return node;
  }

  private AiToolsController controller(IntegrationService integrations, PolicyService policies) {
    var store = mock(RecordStore.class);
    when(store.parse(anyString())).thenAnswer(a -> {
      try {
        return (ObjectNode) JSON.readTree(a.getArgument(0, String.class));
      } catch (Exception e) {
        throw new RuntimeException(e);
      }
    });
    var contexts = mock(ChatContextService.class);
    when(contexts.build(any(), anyString(), anyBoolean(), anyString()))
        .thenReturn(new ChatContextService.Result(JSON.createObjectNode(), "Hello"));
    var controller = new AiToolsController(store, integrations, mock(ConnectionService.class),
        mock(ReplayService.class), contexts, mock(ConfirmationGrants.class));
    controller.policies(policies);
    return controller;
  }

  private static ObjectNode input() {
    return JSON.createObjectNode()
        .put("connectionRevision", 1)
        .put("prompt", "Hello")
        .put("confirmationId", "ticket");
  }

  @Test
  void modeOnRoutesSendToProposalInsteadOfExecuting() {
    var integrations = mock(IntegrationService.class);
    when(integrations.config("ai1")).thenReturn(connector());
    var proposal = JSON.createObjectNode().put("id", "prop1");
    when(integrations.proposeAi(any(), anyString(), anyString())).thenReturn(proposal);
    var controller = controller(integrations,
        new PolicyService(new PolicyProperties("MANUAL_APPROVAL_REQUIRED")));

    ObjectNode result = controller.send("ai1", input(), () -> "alice");
    assertEquals("prop1", result.path("proposalId").asText());
    assertEquals("PENDING", result.path("status").asText());
    verify(integrations).proposeAi(any(), eq("Hello"), eq("alice"));
    verify(integrations, never()).chat(any(ObjectNode.class), anyString(), anyString());
  }

  @Test
  void modeOffSendsDirectly() {
    var integrations = mock(IntegrationService.class);
    when(integrations.config("ai1")).thenReturn(connector());
    var chatResult = JSON.createObjectNode().put("response", "hi");
    when(integrations.chat(any(ObjectNode.class), anyString(), anyString())).thenReturn(chatResult);
    var controller = controller(integrations, PolicyService.permissive());

    ObjectNode result = controller.send("ai1", input(), () -> "alice");
    assertEquals("hi", result.path("result").path("response").asText());
    verify(integrations).chat(any(ObjectNode.class), eq("Hello"), eq("alice"));
    verify(integrations, never()).proposeAi(any(), anyString(), anyString());
  }
}
