package com.apiintel.studio;

import com.apiintel.config.BrowserLaunchSettings;
import com.apiintel.policy.PolicyService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * Browser compatibility diagnostics (§10) as checkable state.
 *
 * <p>Complements the corporate-network diagnostics from chunk 6
 * ({@code NetworkDiagnosticsService}, which checks proxy/CA/reachability):
 * this service answers the browser half — is an installed Chrome/Edge
 * actually present, which channel is configured, is there a display for
 * the headed window, and what does a given launch failure mean. It never
 * launches a browser itself (the GET endpoint is a static check) and
 * never disables TLS verification or any browser security control.
 */
@Service
public class BrowserDiagnosticsService {

  private final ObjectMapper json = new ObjectMapper();
  private final BrowserLaunchSettings settings;

  /**
   * Policy modes (§55). Optional injection following the launcher pattern:
   * when Spring does not supply one, the permissive default means no modes
   * are active and behaviour is unchanged.
   */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  private PolicyService policies = PolicyService.permissive();

  public void policies(PolicyService policies) {
    this.policies = policies;
  }

  public BrowserDiagnosticsService(BrowserLaunchSettings settings) {
    this.settings = settings == null ? BrowserLaunchSettings.fromEnvironment() : settings;
  }

  /** Static browser-compatibility report: settings, discovered installs, display, proxy/CA env, policy. */
  public ObjectNode diagnostics() {
    var out = json.createObjectNode();
    out.put("settings", settings.describe());
    // A misconfigured channel must be reported, not blow up the endpoint.
    boolean usesInstalled = false;
    String channelProblem = null;
    try {
      usesInstalled = settings.usesInstalledBrowser();
    } catch (IllegalArgumentException e) {
      channelProblem = e.getMessage();
    }
    out.put("usesInstalledBrowser", usesInstalled);
    if (channelProblem != null) out.put("configuredChannelProblem", channelProblem);
    out.put("configuredChannel", settings.channel() == null ? "" : settings.channel());
    out.put("configuredExecutable", settings.executablePath() == null ? "" : settings.executablePath());

    var channels = out.putArray("channels");
    for (BrowserChannel channel : BrowserChannel.values()) {
      var row = channels.addObject();
      row.put("channel", channel.playwrightChannel());
      row.put("displayName", channel.displayName());
      row.put("configured", channel.playwrightChannel().equals(settings.channel()));
    }

    var discovered = out.putArray("discoveredBrowsers");
    for (BrowserChannel.DiscoveredBrowser found : BrowserChannel.discover()) {
      var row = discovered.addObject();
      row.put("channel", found.channel().playwrightChannel());
      row.put("displayName", found.channel().displayName());
      row.put("executablePath", found.executablePath().toString());
      row.put("version", found.version().orElse(""));
    }

    if (settings.executablePath() != null) {
      boolean present = Files.isRegularFile(Path.of(settings.executablePath()));
      out.put("configuredExecutablePresent", present);
      if (!present) {
        out.put("configuredExecutableProblem",
            "BROWSER_EXECUTABLE_PATH is set to '" + settings.executablePath()
                + "' but no file exists there. The platform never attempts a download for a configured "
                + "executable — fix the path or use BROWSER_CHANNEL=chrome|msedge.");
      }
    }

    String displayProblem = BrowserDiagnostics.displayProblem(settings, System.getenv());
    out.put("displayAvailable", displayProblem == null);
    if (displayProblem != null) out.put("displayProblem", displayProblem);

    var env = out.putObject("environment");
    env.put("httpProxySet", nonBlank(System.getenv("HTTP_PROXY")));
    env.put("httpsProxySet", nonBlank(System.getenv("HTTPS_PROXY")));
    env.put("nodeExtraCaCertsSet", nonBlank(System.getenv("NODE_EXTRA_CA_CERTS")));
    env.put("playwrightBrowsersPath", System.getenv("PLAYWRIGHT_BROWSERS_PATH") == null
        ? "" : System.getenv("PLAYWRIGHT_BROWSERS_PATH"));

    var policy = out.putObject("policy");
    boolean browserAllowed = true;
    try {
      policies.requireBrowserAutomationAllowed();
    } catch (RuntimeException e) {
      browserAllowed = false;
      policy.put("browserAutomationRefusal", e.getMessage());
    }
    policy.put("browserAutomationAllowed", browserAllowed);

    var checks = out.putArray("checks");
    addCheck(checks, "configured-channel",
        channelProblem == null,
        channelProblem == null
            ? "Configured channel is supported (or none configured)."
            : channelProblem);
    addCheck(checks, "installed-browser",
        usesInstalled || !discovered.isEmpty(),
        usesInstalled
            ? "An installed browser is configured (" + settings.describe() + ")."
            : discovered.isEmpty()
                ? "No installed Chrome/Edge/Chromium was discovered and none is configured. Install one or install the Playwright Chromium."
                : "Installed browser(s) discovered; none configured — set BROWSER_CHANNEL to use one without a download.");
    addCheck(checks, "configured-executable",
        settings.executablePath() == null || Files.isRegularFile(Path.of(settings.executablePath())),
        settings.executablePath() == null
            ? "No executable path configured."
            : Files.isRegularFile(Path.of(settings.executablePath()))
                ? "Configured executable exists."
                : "Configured executable is missing — see configuredExecutableProblem.");
    addCheck(checks, "display",
        displayProblem == null,
        displayProblem == null
            ? "A display is available for headed launches (or headless is forced)."
            : displayProblem);
    addCheck(checks, "browser-automation-policy",
        browserAllowed,
        browserAllowed
            ? "No policy mode forbids browser automation."
            : "Policy mode NO_BROWSER_AUTOMATION forbids browser launches.");
    return out;
  }

  /** Classifies a supplied launch-failure text into a §10 code + remediation. */
  public ObjectNode diagnose(String errorText) {
    var diagnosis = BrowserDiagnostics.classifyText(errorText);
    var out = json.createObjectNode();
    out.put("code", diagnosis.code().name());
    out.put("title", diagnosis.title());
    out.put("remediation", diagnosis.remediation());
    out.put("evidence", diagnosis.evidence());
    out.put("supportedChannels", String.join(", ", BrowserChannel.supportedNames()));
    return out;
  }

  private static boolean nonBlank(String value) {
    return value != null && !value.isBlank();
  }

  private void addCheck(com.fasterxml.jackson.databind.node.ArrayNode checks,
      String id, boolean ok, String detail) {
    var check = checks.addObject();
    check.put("id", id);
    check.put("status", ok ? "ok" : "fail");
    check.put("detail", detail);
  }
}
