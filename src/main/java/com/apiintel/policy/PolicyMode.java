package com.apiintel.policy;

/**
 * Restricted-environment policy modes (§55, F-55-01).
 *
 * <p>A mode is a deployment-wide policy switch configured once at startup
 * (see {@link PolicyProperties} and {@code platform.policy.modes} in
 * {@code application.yml}). Modes are enforced on the server, never by
 * hiding buttons: a blocked operation is rejected with a
 * {@link PolicyViolationException} (HTTP 403) carrying the mode name and a
 * plain-language reason, so the UI can show the same refusal to every user.
 *
 * <p>Phase 1 enforces the modes Phase 1 touches (browser/execution
 * surfaces). The remaining modes are defined here so configuration,
 * visibility (GET /api/policy/modes) and degraded-mode behaviour have one
 * vocabulary from the start; their backend enforcement lands in Phase 3
 * with the §54 resource-permission work.
 */
public enum PolicyMode {

  LOCAL_ONLY(
      "No network access outside this machine: every call to an external host is refused.",
      false),
  INTERNAL_NETWORK_ONLY(
      "Only hosts on the internal / corporate network may be reached.",
      false),
  NO_EXTERNAL_AI(
      "AI provider calls go only to local providers (Ollama on localhost); calls to external AI providers are refused.",
      true),
  NO_BROWSER_AUTOMATION(
      "No browser may be launched: studio sessions, discovery recording, and browser-backed sends are refused.",
      true),
  READ_ONLY(
      "No state-changing requests: every non-GET API call is refused except sign-in, sign-out, and CSRF token fetch.",
      true),
  MANUAL_APPROVAL_REQUIRED(
      "Every AI send goes through a human approval step: preview-then-confirm for chat, a pending proposal for AI Tools.",
      true),
  NO_PERSISTENT_AI_STORAGE(
      "AI prompts and responses are never persisted.",
      false),
  NO_EXTERNAL_EXPORT(
      "No data may be exported outside the platform.",
      false),
  APPROVED_CONNECTORS_ONLY(
      "Only connectors on the approved list may be used.",
      false);

  private final String description;
  private final boolean enforcedInPhase1;

  PolicyMode(String description, boolean enforcedInPhase1) {
    this.description = description;
    this.enforcedInPhase1 = enforcedInPhase1;
  }

  /** Plain-language description, shown by GET /api/policy/modes and the diagnostics page. */
  public String description() {
    return description;
  }

  /**
   * True when Phase 1 backend-enforces this mode. False modes are defined
   * and visible but not yet enforced anywhere; Phase 3 completes them.
   */
  public boolean enforcedInPhase1() {
    return enforcedInPhase1;
  }

  /** Parses a mode name from configuration (case-insensitive, trimmed). */
  public static PolicyMode fromKey(String key) {
    if (key == null) throw new IllegalArgumentException("Policy mode name is blank");
    String wanted = key.trim().toUpperCase(java.util.Locale.ROOT);
    for (PolicyMode mode : values()) {
      if (mode.name().equals(wanted)) return mode;
    }
    throw new IllegalArgumentException(
        "Unknown policy mode '" + key.trim() + "'. Known modes: "
            + String.join(", ", java.util.Arrays.stream(values()).map(PolicyMode::name).toList()));
  }
}
