package com.apiintel.integrations;

import java.util.Locale;
import java.util.Set;

/**
 * Detailed connection states (§14 of the 2.0 prompt), surfaced in Connection
 * Health. The pre-2.0 model had four states ({@code NOT_CONNECTED},
 * {@code CONNECTED}, {@code RECONNECT_REQUIRED}, {@code ERROR}) and could not
 * tell an expired credential from a revoked permission from a dead network —
 * every failure looked the same and the Health dashboard had to string-match
 * {@code lastError} to guess what to tell the user.
 *
 * <p>Canonical states (written by {@link ConnectionService#verify} and the
 * {@code mark*} helpers):
 * <ul>
 *   <li>{@code NOT_CONFIGURED} — saved but never configured with a credential.</li>
 *   <li>{@code CONFIGURING} — a connect is in progress (reserved; verify never writes it).</li>
 *   <li>{@code AUTHENTICATION_REQUIRED} — no usable credential for the configured auth type.</li>
 *   <li>{@code CONNECTING} — a verify is in flight (reserved; verify never writes it).</li>
 *   <li>{@code CONNECTED} — verified identity with a live provider call.</li>
 *   <li>{@code DEGRADED} — connected, but responses drifted or a probe partially failed.</li>
 *   <li>{@code SESSION_EXPIRED} — the credential/session expired (401, refresh failure,
 *       token expiry). Human-fixable: reconnect, then resume paused work.</li>
 *   <li>{@code NETWORK_UNAVAILABLE} — the provider host could not be reached.</li>
 *   <li>{@code PERMISSION_DENIED} — the credential works but the account lacks access (403).</li>
 *   <li>{@code RATE_LIMITED} — the provider rate-limited the call (429).</li>
 *   <li>{@code SCHEMA_CHANGED} — the provider response shape changed (drift; set by the
 *       connector layer, not by verify).</li>
 *   <li>{@code RECORDING_REQUIRED} — the connector needs a fresh browser recording.</li>
 *   <li>{@code USER_ACTION_REQUIRED} — a human step is needed (MFA, consent, sign-in).</li>
 *   <li>{@code DISABLED} — explicitly disconnected/disabled by the owner.</li>
 *   <li>{@code ERROR} — anything else, with the provider message in {@code lastError}.</li>
 * </ul>
 *
 * <p>Legacy states ({@code NOT_CONNECTED}, {@code RECONNECT_REQUIRED}) are
 * never written any more, but rows written before this change still carry
 * them. {@link #fromStored(String)} maps them to their canonical equivalents
 * so Health, guards, and the UI never have to special-case history.
 * {@code RECONNECT_REQUIRED} maps to {@code SESSION_EXPIRED}: every writer
 * of the old state was an expired-credential path.
 */
public enum ConnectionState {

  NOT_CONFIGURED,
  CONFIGURING,
  AUTHENTICATION_REQUIRED,
  CONNECTING,
  CONNECTED,
  DEGRADED,
  SESSION_EXPIRED,
  NETWORK_UNAVAILABLE,
  PERMISSION_DENIED,
  RATE_LIMITED,
  SCHEMA_CHANGED,
  RECORDING_REQUIRED,
  USER_ACTION_REQUIRED,
  DISABLED,
  ERROR;

  /** States written before this change; kept for read-compatibility only. */
  public static final Set<String> LEGACY_STATES = Set.of("NOT_CONNECTED", "RECONNECT_REQUIRED");

  /** All canonical state names, for {@code GET /api/connections/providers}. */
  public static final Set<String> ALL = Set.of(
    "NOT_CONFIGURED", "CONFIGURING", "AUTHENTICATION_REQUIRED", "CONNECTING",
    "CONNECTED", "DEGRADED", "SESSION_EXPIRED", "NETWORK_UNAVAILABLE",
    "PERMISSION_DENIED", "RATE_LIMITED", "SCHEMA_CHANGED", "RECORDING_REQUIRED",
    "USER_ACTION_REQUIRED", "DISABLED", "ERROR"
  );

  /**
   * States in which a connection may still be used for calls: the credential
   * exists and the last failure (if any) was not an auth failure. This is
   * the set {@link ConnectionService#runtimeConfig} accepts; anything else
   * fails fast with "connect your account first".
   */
  public static final Set<String> USABLE_FOR_CALLS = Set.of(
    "CONNECTED", "ERROR", "SESSION_EXPIRED", "AUTHENTICATION_REQUIRED",
    "PERMISSION_DENIED", "RATE_LIMITED", "NETWORK_UNAVAILABLE", "DEGRADED",
    // Legacy rows: RECONNECT_REQUIRED was the old expired-credential state.
    "RECONNECT_REQUIRED"
  );

  /**
   * States that block executing an approved write. Mirrors
   * {@code IntegrationService.assertApprovalBinding}: an approval must not
   * execute against a connection whose credentials are known-bad, missing,
   * or disabled. {@code ERROR} is deliberately not in the set — a past
   * provider error does not by itself prove the credential is bad, and
   * execution re-checks liveness at call time.
   */
  public static final Set<String> BLOCKS_APPROVAL_EXECUTION = Set.of(
    "NOT_CONFIGURED", "SESSION_EXPIRED", "AUTHENTICATION_REQUIRED",
    "USER_ACTION_REQUIRED", "PERMISSION_DENIED", "DISABLED",
    "NOT_CONNECTED", "RECONNECT_REQUIRED"
  );

  /** Canonical form of a stored state, mapping legacy names forward. */
  public static ConnectionState fromStored(String stored) {
    if (stored == null || stored.isBlank()) return NOT_CONFIGURED;
    return switch (stored.trim().toUpperCase(Locale.ROOT)) {
      case "NOT_CONNECTED" -> NOT_CONFIGURED;
      case "RECONNECT_REQUIRED" -> SESSION_EXPIRED;
      default -> {
        try {
          yield ConnectionState.valueOf(stored.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
          yield ERROR;
        }
      }
    };
  }

  /**
   * Classifies a verification/call failure message into the most specific
   * state. Order matters: the 401 advice also mentions permissions, and the
   * 403 advice mentions scopes — the HTTP status is checked first so a 401
   * never lands in {@code PERMISSION_DENIED}. The provider error text
   * produced by {@code IntegrationService} always starts with
   * "Provider returned HTTP &lt;status&gt;", so the status token is the
   * reliable signal; the word markers cover providers that surface the
   * failure without a status (Splunk {@code SPLUNK_AUTH}, refresh failures,
   * raw transport errors).
   */
  public static ConnectionState classifyFailure(String message) {
    String m = message == null ? "" : message.toLowerCase(Locale.ROOT);
    if (m.contains("401") || m.contains("unauthorized") || m.contains("expired")
        || m.contains("reconnect") || m.contains("authentication failed")
        || m.contains("invalid_token") || m.contains("invalid token")) {
      return SESSION_EXPIRED;
    }
    if (m.contains("403") || m.contains("forbidden") || m.contains("permission denied")
        || m.contains("does not have access") || m.contains("access denied")) {
      return PERMISSION_DENIED;
    }
    if (m.contains("429") || m.contains("rate limit") || m.contains("rate_limit")
        || m.contains("too many requests")) {
      return RATE_LIMITED;
    }
    if (m.contains("timed out") || m.contains("timeout") || m.contains("unreachable")
        || m.contains("unknown host") || m.contains("unknownhost")
        || m.contains("connection refused") || m.contains("connection reset")
        || m.contains("dns") || m.contains("no route to host")
        || m.contains("network is unreachable")) {
      return NETWORK_UNAVAILABLE;
    }
    return ERROR;
  }
}
