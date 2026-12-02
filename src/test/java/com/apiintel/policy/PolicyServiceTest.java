package com.apiintel.policy;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/**
 * PolicyService unit tests. No Spring context, no network: the service is
 * constructed directly from a {@link PolicyProperties} value.
 */
class PolicyServiceTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private static ObjectNode connector(String provider, String baseUrl) {
    var node = JSON.createObjectNode();
    node.put("provider", provider);
    node.put("baseUrl", baseUrl);
    return node;
  }

  private static PolicyService service(String modes) {
    return new PolicyService(new PolicyProperties(modes));
  }

  @Test
  void emptyConfigMeansNoModesActive() {
    var policies = service("");
    assertTrue(policies.activeModes().isEmpty());
    assertFalse(policies.isActive(PolicyMode.NO_EXTERNAL_AI));
    assertFalse(policies.manualApprovalRequired());
    assertDoesNotThrow(policies::requireMutationAllowed);
    assertDoesNotThrow(policies::requireBrowserAutomationAllowed);
    assertDoesNotThrow(() -> policies.requireExternalAiAllowed(connector("openai", "https://api.openai.com")));
  }

  @Test
  void modesParseCommaSeparatedCaseInsensitiveAndIgnoreBlanks() {
    var policies = service(" no_external_ai , READ_ONLY ,,");
    assertEquals(2, policies.activeModes().size());
    assertTrue(policies.isActive(PolicyMode.NO_EXTERNAL_AI));
    assertTrue(policies.isActive(PolicyMode.READ_ONLY));
  }

  @Test
  void unknownModeFailsFast() {
    assertThrows(IllegalArgumentException.class, () -> service("NO_SUCH_MODE"));
  }

  @Test
  void permissiveFactoryHasNoModes() {
    assertTrue(PolicyService.permissive().activeModes().isEmpty());
  }

  @Test
  void readOnlyRefusesMutationsWithModeName() {
    var violation = assertThrows(PolicyViolationException.class,
        () -> service("READ_ONLY").requireMutationAllowed());
    assertEquals(HttpStatus.FORBIDDEN, violation.getStatusCode());
    assertEquals(PolicyMode.READ_ONLY, violation.mode());
    assertTrue(violation.getReason().contains("READ_ONLY"));
  }

  @Test
  void browserAutomationRefusedWithModeName() {
    var violation = assertThrows(PolicyViolationException.class,
        () -> service("NO_BROWSER_AUTOMATION").requireBrowserAutomationAllowed());
    assertEquals(HttpStatus.FORBIDDEN, violation.getStatusCode());
    assertEquals(PolicyMode.NO_BROWSER_AUTOMATION, violation.mode());
    assertTrue(violation.getReason().contains("NO_BROWSER_AUTOMATION"));
  }

  @Test
  void manualApprovalRequiredOnlyWhenModeOn() {
    assertTrue(service("MANUAL_APPROVAL_REQUIRED").manualApprovalRequired());
    assertFalse(service("READ_ONLY").manualApprovalRequired());
  }

  @Test
  void ollamaIsLocal() {
    var policies = service("NO_EXTERNAL_AI");
    assertTrue(policies.isLocalAiProvider(connector("ollama", "http://localhost:11434")));
    assertDoesNotThrow(() -> policies.requireExternalAiAllowed(connector("ollama", "http://localhost:11434")));
  }

  @Test
  void loopbackBaseUrlIsLocalEvenForOtherProviders() {
    var policies = service("NO_EXTERNAL_AI");
    assertTrue(policies.isLocalAiProvider(connector("custom", "http://127.0.0.1:8080/v1")));
    assertTrue(policies.isLocalAiProvider(connector("custom", "http://localhost:8080/v1")));
    assertTrue(policies.isLocalAiProvider(connector("custom", "http://[::1]:8080/v1")));
  }

  @Test
  void externalProvidersAreRefused() {
    var policies = service("NO_EXTERNAL_AI");
    for (ObjectNode connector : new ObjectNode[]{
        connector("openai", "https://api.openai.com"),
        connector("azure", "https://example.openai.azure.com"),
        connector("anthropic", "https://api.anthropic.com"),
        connector("custom", "https://ai.internal.example.com")}) {
      assertFalse(policies.isLocalAiProvider(connector), connector.toString());
      var violation = assertThrows(PolicyViolationException.class,
          () -> policies.requireExternalAiAllowed(connector));
      assertEquals(PolicyMode.NO_EXTERNAL_AI, violation.mode());
      assertEquals(HttpStatus.FORBIDDEN, violation.getStatusCode());
    }
  }

  @Test
  void nonLoopbackOllamaBaseUrlIsNotLocal() {
    // Provider name alone is not enough: an Ollama behind a remote host is an external call.
    var policies = service("NO_EXTERNAL_AI");
    assertFalse(policies.isLocalAiProvider(connector("ollama", "https://ollama.example.com")));
  }

  @Test
  void deferredModesAreDefinedButNotEnforced() {
    for (PolicyMode mode : new PolicyMode[]{
        PolicyMode.LOCAL_ONLY, PolicyMode.INTERNAL_NETWORK_ONLY,
        PolicyMode.NO_PERSISTENT_AI_STORAGE, PolicyMode.NO_EXTERNAL_EXPORT,
        PolicyMode.APPROVED_CONNECTORS_ONLY}) {
      assertFalse(mode.enforcedInPhase1(), mode.name());
      assertNotNull(mode.description());
      assertFalse(mode.description().isBlank());
    }
    for (PolicyMode mode : new PolicyMode[]{
        PolicyMode.NO_EXTERNAL_AI, PolicyMode.NO_BROWSER_AUTOMATION,
        PolicyMode.READ_ONLY, PolicyMode.MANUAL_APPROVAL_REQUIRED}) {
      assertTrue(mode.enforcedInPhase1(), mode.name());
    }
    assertEquals(9, PolicyMode.values().length);
  }
}
