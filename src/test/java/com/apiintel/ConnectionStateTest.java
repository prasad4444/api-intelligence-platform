package com.apiintel;

import static org.junit.jupiter.api.Assertions.*;

import com.apiintel.integrations.ConnectionState;
import org.junit.jupiter.api.Test;

/**
 * §14 state vocabulary: the fifteen canonical states, the legacy mapping,
 * and the failure classifier that turns provider error text into a state.
 * Pure unit tests — no Spring, no database, no network.
 */
class ConnectionStateTest {

  @Test
  void fifteenCanonicalStates() {
    assertEquals(15, ConnectionState.ALL.size());
    for (String name : new String[]{
        "NOT_CONFIGURED", "CONFIGURING", "AUTHENTICATION_REQUIRED", "CONNECTING",
        "CONNECTED", "DEGRADED", "SESSION_EXPIRED", "NETWORK_UNAVAILABLE",
        "PERMISSION_DENIED", "RATE_LIMITED", "SCHEMA_CHANGED", "RECORDING_REQUIRED",
        "USER_ACTION_REQUIRED", "DISABLED", "ERROR"}) {
      assertTrue(ConnectionState.ALL.contains(name), "missing state " + name);
      assertEquals(name, ConnectionState.valueOf(name).name());
    }
  }

  @Test
  void legacyStatesMapForward() {
    assertEquals(ConnectionState.NOT_CONFIGURED, ConnectionState.fromStored("NOT_CONNECTED"));
    assertEquals(ConnectionState.SESSION_EXPIRED, ConnectionState.fromStored("RECONNECT_REQUIRED"));
    assertEquals(ConnectionState.CONNECTED, ConnectionState.fromStored("CONNECTED"));
    assertEquals(ConnectionState.NOT_CONFIGURED, ConnectionState.fromStored(null));
    assertEquals(ConnectionState.NOT_CONFIGURED, ConnectionState.fromStored("  "));
    assertEquals(ConnectionState.ERROR, ConnectionState.fromStored("SOMETHING_UNKNOWN"));
  }

  @Test
  void classifyFailure401IsSessionExpired() {
    assertEquals(ConnectionState.SESSION_EXPIRED,
      ConnectionState.classifyFailure("Provider returned HTTP 401. check the authorization scheme and replace expired credentials"));
    assertEquals(ConnectionState.SESSION_EXPIRED,
      ConnectionState.classifyFailure("Splunk authentication failed (reconnect required)"));
    assertEquals(ConnectionState.SESSION_EXPIRED,
      ConnectionState.classifyFailure("Reconnect required"));
    assertEquals(ConnectionState.SESSION_EXPIRED,
      ConnectionState.classifyFailure("token expired"));
  }

  @Test
  void classifyFailure403IsPermissionDenied() {
    assertEquals(ConnectionState.PERMISSION_DENIED,
      ConnectionState.classifyFailure("Provider returned HTTP 403. check token scopes and the account's permissions"));
    assertEquals(ConnectionState.PERMISSION_DENIED,
      ConnectionState.classifyFailure("The user does not have access to Jira on this site."));
    assertEquals(ConnectionState.PERMISSION_DENIED,
      ConnectionState.classifyFailure("Splunk permission denied: user lacks capability"));
  }

  @Test
  void classifyFailure429IsRateLimited() {
    assertEquals(ConnectionState.RATE_LIMITED,
      ConnectionState.classifyFailure("Provider returned HTTP 429. the provider rate limit was reached"));
    assertEquals(ConnectionState.RATE_LIMITED,
      ConnectionState.classifyFailure("Too many requests — slow down"));
  }

  @Test
  void classifyFailureNetworkIsNetworkUnavailable() {
    assertEquals(ConnectionState.NETWORK_UNAVAILABLE,
      ConnectionState.classifyFailure("Provider request failed (UnknownHostException)"));
    assertEquals(ConnectionState.NETWORK_UNAVAILABLE,
      ConnectionState.classifyFailure("Connection refused"));
    assertEquals(ConnectionState.NETWORK_UNAVAILABLE,
      ConnectionState.classifyFailure("request timed out after 30s"));
  }

  @Test
  void classifyFailureAnythingElseIsError() {
    assertEquals(ConnectionState.ERROR,
      ConnectionState.classifyFailure("Provider returned HTTP 302. use the final API URL and verify the credential"));
    assertEquals(ConnectionState.ERROR,
      ConnectionState.classifyFailure("Provider returned HTTP 500. check the configured endpoint"));
    assertEquals(ConnectionState.ERROR, ConnectionState.classifyFailure(null));
    assertEquals(ConnectionState.ERROR, ConnectionState.classifyFailure(""));
  }

  @Test
  void usableForCallsIncludesExpiredButNotUnconfiguredOrDisabled() {
    assertTrue(ConnectionState.USABLE_FOR_CALLS.contains("CONNECTED"));
    assertTrue(ConnectionState.USABLE_FOR_CALLS.contains("SESSION_EXPIRED"));
    assertTrue(ConnectionState.USABLE_FOR_CALLS.contains("ERROR"));
    assertFalse(ConnectionState.USABLE_FOR_CALLS.contains("NOT_CONFIGURED"));
    assertFalse(ConnectionState.USABLE_FOR_CALLS.contains("DISABLED"));
    // An auth-required row still has a stored credential to try; the call
    // itself decides whether the provider accepts it.
    assertTrue(ConnectionState.USABLE_FOR_CALLS.contains("AUTHENTICATION_REQUIRED"));
  }

  @Test
  void approvalExecutionBlockedByBadCredentialStatesOnly() {
    assertTrue(ConnectionState.BLOCKS_APPROVAL_EXECUTION.contains("SESSION_EXPIRED"));
    assertTrue(ConnectionState.BLOCKS_APPROVAL_EXECUTION.contains("NOT_CONFIGURED"));
    assertTrue(ConnectionState.BLOCKS_APPROVAL_EXECUTION.contains("DISABLED"));
    assertTrue(ConnectionState.BLOCKS_APPROVAL_EXECUTION.contains("PERMISSION_DENIED"));
    assertFalse(ConnectionState.BLOCKS_APPROVAL_EXECUTION.contains("CONNECTED"));
    assertFalse(ConnectionState.BLOCKS_APPROVAL_EXECUTION.contains("ERROR"));
  }
}
