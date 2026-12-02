package com.apiintel.integrations;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * Read-only aggregation over the caller's own connections: one health row
 * per connection plus summary counts, for the Connection Health dashboard.
 *
 * <p>Built on {@link ConnectionService#listMine}, which already redacts
 * credentials, and on the stored verify results ({@code lastTestedAt},
 * {@code lastTestedStatus}, {@code lastError} — persisted by verify since
 * PR #16). This service tests nothing itself and never sees a token; the
 * only values it returns are the ones already visible on the connection
 * rows. Providers whose verify performs no live provider call are reported
 * as {@code not_testable} instead of {@code healthy}, so a saved
 * configuration is never mistaken for a working connection.
 *
 * <p>Health is derived from the §14 detailed states (see
 * {@link ConnectionState}): an expired credential is {@code attention}
 * (re-auth fixes it), a revoked permission is {@code attention}, an
 * unreachable host is {@code attention}, a disabled connection is
 * {@code disabled} — only an unclassified provider failure is
 * {@code error}. Legacy rows ({@code RECONNECT_REQUIRED},
 * {@code NOT_CONNECTED}) are mapped forward by
 * {@link ConnectionState#fromStored} so history never renders as unknown.
 */
@Service
public class ConnectionHealthService {

  /** Providers whose verify() performs a live provider call. */
  private static final Set<String> LIVE_PROVIDERS = Set.of("jira", "github", "confluence", "splunk");

  /**
   * AI providers whose verify() performs a live call only when chat is
   * enabled or a request method is configured; otherwise verify just
   * records the saved host as the identity.
   */
  private static final Set<String> AI_PROVIDERS = Set.of(
    "github-copilot", "copilot", "devin", "stylus",
    "openai", "anthropic", "azure", "ollama", "custom"
  );

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final ConnectionService connections;

  /**
   * Outlook Graph mail health, when the bean exists. Optional wiring
   * (same pattern as {@code ConnectionService}'s publisher): the service
   * works without it, and the {@code outlook} block is simply omitted.
   * Graph is platform-level configuration, not a connection, so it is
   * reported as its own block — an unconfigured Graph must be visible,
   * not silent (previously the PIN-reset path dead-ended with no signal).
   */
  private com.apiintel.notify.OutlookGraphMailService outlook;

  public ConnectionHealthService(ConnectionService connections) {
    this.connections = connections;
  }

  @org.springframework.beans.factory.annotation.Autowired(required = false)
  public void setOutlook(com.apiintel.notify.OutlookGraphMailService outlook) {
    this.outlook = outlook;
  }

  /** Test hook: wire the Outlook indicator directly when services are built by hand. */
  public void setOutlookForTest(com.apiintel.notify.OutlookGraphMailService outlook) {
    this.outlook = outlook;
  }

  /** Health summary + one row per connection owned by the caller. */
  public ObjectNode health(String username) {
    var rows = connections.listMine(username);
    var out = MAPPER.createObjectNode();
    var list = out.putArray("connections");
    int healthy = 0, attention = 0, error = 0, neverTested = 0, notTestable = 0, disabled = 0;
    for (var row : rows) {
      var entry = entry(row);
      list.add(entry);
      switch (entry.path("health").asText()) {
        case "healthy" -> healthy++;
        case "attention" -> attention++;
        case "error" -> error++;
        case "never_tested" -> neverTested++;
        case "disabled" -> disabled++;
        default -> notTestable++;
      }
    }
    var summary = out.putObject("summary");
    summary.put("total", rows.size());
    summary.put("healthy", healthy);
    summary.put("attention", attention);
    summary.put("error", error);
    summary.put("neverTested", neverTested);
    summary.put("notTestable", notTestable);
    summary.put("disabled", disabled);
    if (outlook != null) {
      // Platform-level Outlook Graph health: configured means a Graph send
      // can be attempted (client + secret + refresh token present, per
      // OutlookGraphMailService.configured()). Unconfigured is reported
      // explicitly — password reset and scheduled mail silently dead-end
      // without it, and the dashboard is where the owner looks first.
      var outlookNode = out.putObject("outlook");
      boolean configured = outlook.configured();
      outlookNode.put("configured", configured);
      outlookNode.put("detail", configured
        ? "Outlook Graph mail is configured — PIN reset and Graph mail can send."
        : "Outlook Graph mail is not configured (OUTLOOK_CLIENT_ID / OUTLOOK_CLIENT_SECRET / OUTLOOK_REFRESH_TOKEN missing) — password reset emails and Graph mail will not send.");
    }
    return out;
  }

  private ObjectNode entry(ObjectNode row) {
    var entry = MAPPER.createObjectNode();
    entry.put("id", row.path("id").asText(""));
    entry.put("provider", row.path("provider").asText(""));
    entry.put("name", row.path("name").asText(""));
    String site = row.path("siteHost").asText("");
    if (site.isBlank()) site = row.path("baseUrl").asText("");
    entry.put("siteHost", site);
    entry.put("state", row.path("state").asText("NOT_CONFIGURED"));
    entry.put("verifiedIdentity", row.path("verifiedIdentity").asText(""));
    if (row.hasNonNull("verifiedScopes")) {
      entry.put("verifiedScopes", row.path("verifiedScopes").asText(""));
    }
    entry.put("lastTestedAt", row.path("lastTestedAt").asText(""));
    entry.put("lastTestedStatus", row.path("lastTestedStatus").asText(""));
    entry.put("lastError", row.path("lastError").asText(""));
    boolean testable = testable(row);
    entry.put("testable", testable);
    String health = health(row, testable);
    entry.put("health", health);
    entry.put("suggestion", suggestion(row, health));
    return entry;
  }

  /** Mirrors ConnectionService.verify(): true only when verify performs a live provider call. */
  static boolean testable(ObjectNode row) {
    String provider = row.path("provider").asText("");
    if (LIVE_PROVIDERS.contains(provider)) return true;
    if ("friday".equals(provider)) return true; // verify calls testAi or GET /api/workspaces
    if (AI_PROVIDERS.contains(provider)) {
      return row.path("aiChatEnabled").asBoolean() || row.hasNonNull("aiMethod");
    }
    return false; // AI providers without chat/method: verify marks CONNECTED without a live call
  }

  /**
   * §14 states → dashboard health. Only an unclassified provider failure
   * is {@code error}; every named, human-fixable condition is
   * {@code attention}, and an explicitly disabled connection is
   * {@code disabled} (not an error — the owner turned it off). Legacy
   * states are mapped forward first, so rows written before this change
   * render exactly like their canonical equivalents.
   */
  static String health(ObjectNode row, boolean testable) {
    if (!testable) return "not_testable";
    return switch (ConnectionState.fromStored(row.path("state").asText("NOT_CONNECTED"))) {
      case CONNECTED -> "healthy";
      case SESSION_EXPIRED, AUTHENTICATION_REQUIRED, USER_ACTION_REQUIRED,
           PERMISSION_DENIED, RATE_LIMITED, NETWORK_UNAVAILABLE,
           DEGRADED, SCHEMA_CHANGED, RECORDING_REQUIRED,
           CONFIGURING, CONNECTING -> "attention";
      case ERROR -> "error";
      case DISABLED -> "disabled";
      case NOT_CONFIGURED -> row.path("lastTestedAt").asText("").isBlank() ? "never_tested" : "attention";
    };
  }

  /**
   * Plain-language next step for a row. The last error already carries the
   * provider's message (redacted, truncated — PR #16); this only maps the
   * common cases to what the user should do next. Never echoes a
   * credential: the error text itself never contains one.
   */
  static String suggestion(ObjectNode row, String health) {
    String provider = row.path("provider").asText("");
    String error = row.path("lastError").asText("").toLowerCase(Locale.ROOT);
    if ("not_testable".equals(health)) {
      return "This provider has no live test — the status reflects the saved configuration. Check it from its own page.";
    }
    if ("healthy".equals(health)) {
      return "Working. Test again any time to re-check.";
    }
    if ("never_tested".equals(health)) {
      return row.path("hasCredential").asBoolean()
        ? "Never tested. Test the connection to check it."
        : "No credential stored. Add a credential in Connection Studio, then test the connection.";
    }
    // §14 state-based suggestions: the stored state already says what is
    // wrong, so the message below does not have to guess from free text.
    // The string-matching fallbacks underneath stay for ERROR rows and for
    // legacy rows whose state was written before this change.
    switch (ConnectionState.fromStored(row.path("state").asText(""))) {
      case DISABLED -> {
        return "Disabled. Reconnect in Connection Studio to use it again.";
      }
      case SESSION_EXPIRED, AUTHENTICATION_REQUIRED, USER_ACTION_REQUIRED -> {
        return reconnectSuggestion(provider);
      }
      case PERMISSION_DENIED -> {
        return "The credentials work, but the account lacks access — check the account has access to this site, then test again.";
      }
      case RATE_LIMITED -> {
        return "The provider rate-limited the test — wait a few minutes, then test again.";
      }
      case NETWORK_UNAVAILABLE -> {
        return "The host could not be reached — check the URL and your network, then test again.";
      }
      case NOT_CONFIGURED -> {
        return "No credential stored. Add a credential in Connection Studio, then test the connection.";
      }
      case DEGRADED, SCHEMA_CHANGED -> {
        return "Connected, but the provider responses changed shape — check the connector for drift, then test again.";
      }
      case RECORDING_REQUIRED -> {
        return "This connector needs a fresh browser recording — record one in Connection Studio, then test again.";
      }
      case CONFIGURING, CONNECTING -> {
        return "A connection attempt is in progress — test again in a moment.";
      }
      default -> { /* fall through to the legacy string matching below */ }
    }
    if (error.contains("no credential")) {
      return "No credential stored. Add a credential in Connection Studio, then test the connection.";
    }
    if (error.contains("synthetic probe")) {
      return "Configure a read-only test path, or confirm a synthetic probe before testing.";
    }
    if (error.contains("private") && error.contains("blocked")) {
      return "The target was blocked as a private or reserved address — check the base URL points at the provider's public host.";
    }
    if (error.contains("401") || error.contains("unauthorized") || error.contains("expired")) {
      return reconnectSuggestion(provider);
    }
    if (error.contains("403") || error.contains("forbidden") || error.contains("does not have access")) {
      return "The credentials work, but the account lacks access — check the account has access to this site, then test again.";
    }
    if (error.contains("404") || error.contains("not found")) {
      return "The provider returned Not Found — check the site URL, then reconnect.";
    }
    if (error.contains("302") || error.contains("login page")) {
      return "The stored URL points at the provider's website, not its API — reconnect with the API host.";
    }
    if (error.contains("timed out") || error.contains("unreachable") || error.contains("unknown host")
        || error.contains("connection refused") || error.contains("dns")) {
      return "The host could not be reached — check the URL and your network, then test again.";
    }
    if ("attention".equals(health)) {
      return reconnectSuggestion(provider);
    }
    return "Test again, or reconnect with fresh credentials.";
  }

  private static String reconnectSuggestion(String provider) {
    return switch (provider) {
      case "jira" -> "The token was rejected. Create a fresh API token at id.atlassian.com and reconnect.";
      case "github", "github-copilot" -> "The token was rejected. Reconnect with a fresh classic PAT (repo scope).";
      case "confluence" -> "The token was rejected. Create a fresh API token at id.atlassian.com and reconnect.";
      case "splunk" -> "The Splunk credentials were rejected. Reconnect with a fresh token or username and password.";
      default -> "The credentials were rejected. Reconnect with fresh credentials.";
    };
  }
}
