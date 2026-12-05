package com.apiintel.policy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * Central policy-mode enforcement (§55, F-55-01).
 *
 * <p>Every enforcement point in the platform calls into this service so a
 * mode is refused the same way everywhere: a
 * {@link PolicyViolationException} (HTTP 403) naming the mode. Nothing in
 * this service hides UI or changes a response shape — it only refuses.
 *
 * <p>Phase 1 enforcement points:
 * <ul>
 *   <li>{@link #requireBrowserAutomationAllowed()} — studio launch
 *       ({@code StudioService.start}), discovery recording
 *       ({@code DiscoveryService.start}), and browser-backed chat sends
 *       ({@code ChatService.send} with the {@code browser-replay} adapter).</li>
 *   <li>{@link #requireExternalAiAllowed(ObjectNode)} — every AI provider
 *       call: {@code ChatService.send} (before any message is written),
 *       {@code IntegrationService.chat} and {@code testAi} (the choke point
 *       for AI Tools sends, AI drafts, and the template adapter).</li>
 *   <li>{@link #requireMutationAllowed()} — {@link PolicyModeInterceptor}
 *       refuses non-GET API calls while {@code READ_ONLY} is active.</li>
 *   <li>{@link #manualApprovalRequired()} — {@code AiToolsController.send}
 *       routes the send through the pending-proposal path instead of
 *       executing it directly; chat sends already require a
 *       preview-then-confirm grant ({@code ConfirmationGrants}), so the
 *       mode is satisfied there with no code change.</li>
 * </ul>
 *
 * <p>Local AI provider (for {@code NO_EXTERNAL_AI}): a connector whose
 * {@code baseUrl} (falling back to {@code siteHost}) is a loopback host
 * ({@code localhost}, {@code 127.0.0.1}, {@code ::1}); with no host
 * configured, provider {@code ollama} counts as local because Ollama
 * defaults to localhost. A provider name alone is not enough — an Ollama
 * behind a remote host is an external call and is refused. Everything else
 * counts as external, including an internal company AI gateway on a
 * non-loopback host — an allowlist for internal gateways is a Phase 3
 * refinement, not silently assumed here.
 */
@Service
public class PolicyService {

  private final PolicyProperties properties;

  public PolicyService(PolicyProperties properties) {
    this.properties = properties;
  }

  /** A service with no modes active, used as the default where Spring does not inject one. */
  public static PolicyService permissive() {
    return new PolicyService(new PolicyProperties(""));
  }

  public Set<PolicyMode> activeModes() {
    return properties.modes();
  }

  public boolean isActive(PolicyMode mode) {
    return properties.active(mode);
  }

  /** True when the AI provider behind this connector runs on this machine (loopback URL; provider {@code ollama} with no host configured, since Ollama defaults to localhost). */
  public boolean isLocalAiProvider(ObjectNode connector) {
    if (connector == null) return false;
    String host = hostOf(connector.path("baseUrl").asText(""));
    if (host.isBlank()) host = connector.path("siteHost").asText("");
    if (host.isBlank()) {
      return "ollama".equalsIgnoreCase(connector.path("provider").asText(""));
    }
    return isLoopback(host);
  }

  /**
   * Refuses browser automation while {@code NO_BROWSER_AUTOMATION} is
   * active. Call before launching a browser, starting a recording, or
   * sending through a browser-backed adapter.
   */
  public void requireBrowserAutomationAllowed() {
    if (isActive(PolicyMode.NO_BROWSER_AUTOMATION)) {
      throw new PolicyViolationException(PolicyMode.NO_BROWSER_AUTOMATION,
          "Browser automation is disabled. Studio sessions, discovery recording, and "
              + "browser-backed sends are refused while this mode is active. "
              + "Use a recorded connector, an official API, or a manual handoff instead.");
    }
  }

  /**
   * Refuses an AI provider call while {@code NO_EXTERNAL_AI} is active,
   * unless the provider is local (see {@link #isLocalAiProvider}).
   * Call before any outbound call to an AI provider.
   */
  public void requireExternalAiAllowed(ObjectNode connector) {
    if (!isActive(PolicyMode.NO_EXTERNAL_AI)) return;
    if (isLocalAiProvider(connector)) return;
    String provider = connector == null ? "" : connector.path("provider").asText("");
    throw new PolicyViolationException(PolicyMode.NO_EXTERNAL_AI,
        "External AI provider '" + (provider.isBlank() ? "(unknown)" : provider) + "' is disabled. "
            + "Only local providers (Ollama on localhost) may be used while this mode is active.");
  }

  /** Refuses state-changing work while {@code READ_ONLY} is active. */
  public void requireMutationAllowed() {
    if (isActive(PolicyMode.READ_ONLY)) {
      throw new PolicyViolationException(PolicyMode.READ_ONLY,
          "The platform is running read-only. State-changing requests are refused while this mode is active.");
    }
  }

  /** True when every AI send must go through a human approval step. */
  public boolean manualApprovalRequired() {
    return isActive(PolicyMode.MANUAL_APPROVAL_REQUIRED);
  }

  private static String hostOf(String baseUrl) {
    if (baseUrl == null || baseUrl.isBlank()) return "";
    try {
      String host = URI.create(baseUrl.trim()).getHost();
      return host == null ? "" : host;
    } catch (IllegalArgumentException e) {
      return "";
    }
  }

  private static boolean isLoopback(String host) {
    if (host == null) return false;
    String h = host.trim().toLowerCase(Locale.ROOT);
    if (h.startsWith("[") && h.endsWith("]")) h = h.substring(1, h.length() - 1);
    return h.equals("localhost") || h.equals("127.0.0.1") || h.equals("::1");
  }
}
