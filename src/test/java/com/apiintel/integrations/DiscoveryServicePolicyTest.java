package com.apiintel.integrations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.apiintel.policy.PolicyProperties;
import com.apiintel.policy.PolicyService;
import com.apiintel.policy.PolicyViolationException;
import com.apiintel.security.Vault;
import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * NO_BROWSER_AUTOMATION blocks discovery recording server-side. The
 * collaborators are mocks: the policy refusal happens before any of them
 * is touched.
 */
class DiscoveryServicePolicyTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  @Test
  void startRefusedWhenBrowserAutomationDisabled() {
    var discovery = new DiscoveryService(
        mock(RecordStore.class), mock(Vault.class), mock(ConnectionService.class),
        mock(ApprovedHosts.class));
    discovery.policies(new PolicyService(new PolicyProperties("NO_BROWSER_AUTOMATION")));
    var input = JSON.createObjectNode().put("connectionId", "c1").put("url", "https://app.example.com");
    var violation = assertThrows(PolicyViolationException.class, () -> discovery.start(input, "alice"));
    assertTrue(violation.getReason().contains("NO_BROWSER_AUTOMATION"));
  }

  @Test
  void startProceedsPastTheGateWhenModeOff() {
    var connections = mock(ConnectionService.class);
    var discovery = new DiscoveryService(
        mock(RecordStore.class), mock(Vault.class), connections, mock(ApprovedHosts.class));
    // Permissive default (no policies set): the gate passes and start fails
    // later, on the blank URL — proving the refusal above comes from the mode.
    var connection = JSON.createObjectNode().put("id", "c1").put("baseUrl", "https://app.example.com");
    when(connections.getOwned("c1", "alice")).thenReturn(connection);
    var input = JSON.createObjectNode().put("connectionId", "c1").put("url", "");
    assertThrows(IllegalArgumentException.class, () -> discovery.start(input, "alice"));
  }
}
