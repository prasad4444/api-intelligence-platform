package com.apiintel.studio;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.apiintel.activity.ActivityLog;
import com.apiintel.integrations.ApprovedHosts;
import com.apiintel.integrations.ConnectionService;
import com.apiintel.integrations.IntegrationService;
import com.apiintel.policy.PolicyProperties;
import com.apiintel.policy.PolicyService;
import com.apiintel.policy.PolicyViolationException;
import com.apiintel.security.Vault;
import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * NO_BROWSER_AUTOMATION blocks studio launch server-side. The collaborators
 * are mocks: the policy refusal happens before any of them is touched.
 */
class StudioServicePolicyTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private StudioService studio(PolicyService policies) {
    var studio = new StudioService(
        mock(RecordStore.class), mock(Vault.class), mock(ConnectionService.class),
        mock(IntegrationService.class), mock(ApprovedHosts.class), mock(ActivityLog.class),
        "./data/browser-profiles", mock(BrowserLauncher.class));
    studio.policies(policies);
    return studio;
  }

  @Test
  void startRefusedWhenBrowserAutomationDisabled() {
    var studio = studio(new PolicyService(new PolicyProperties("NO_BROWSER_AUTOMATION")));
    var input = JSON.createObjectNode().put("connectionId", "c1").put("url", "https://app.example.com");
    var violation = assertThrows(PolicyViolationException.class, () -> studio.start(input, "alice"));
    assertTrue(violation.getReason().contains("NO_BROWSER_AUTOMATION"));
  }

  @Test
  void startProceedsPastTheGateWhenModeOff() {
    var connections = mock(ConnectionService.class);
    var studio = new StudioService(
        mock(RecordStore.class), mock(Vault.class), connections,
        mock(IntegrationService.class), mock(ApprovedHosts.class), mock(ActivityLog.class),
        "./data/browser-profiles", mock(BrowserLauncher.class));
    // Permissive default (no policies set): the gate passes and start fails
    // later, on the empty URL — proving the refusal above comes from the mode.
    var input = JSON.createObjectNode().put("connectionId", "c1").put("url", "");
    var connection = JSON.createObjectNode().put("id", "c1").put("baseUrl", "");
    when(connections.getOwned("c1", "alice")).thenReturn(connection);
    assertThrows(IllegalArgumentException.class, () -> studio.start(input, "alice"));
  }
}
