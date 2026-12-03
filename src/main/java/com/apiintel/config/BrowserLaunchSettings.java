package com.apiintel.config;

import com.apiintel.studio.BrowserChannel;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Playwright;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Configurable Chromium launch settings for the two Playwright launch sites
 * ({@link com.apiintel.studio.PlaywrightBrowserLauncher} and
 * {@link com.apiintel.integrations.PlaywrightCaptureTransport}).
 *
 * <p>Bound from {@code platform.browser.*} in {@code application.yml},
 * following the same constructor {@code @Value("${platform...}")} pattern as
 * {@code Vault} and {@code NotifyService}. Every setting is optional; an
 * unset setting means "Playwright default".
 *
 * <ul>
 *   <li>{@code platform.browser.executable-path} ({@code BROWSER_EXECUTABLE_PATH}) —
 *       full path to an installed Chrome/Chromium binary. When set it wins
 *       over {@code channel}.</li>
 *   <li>{@code platform.browser.channel} ({@code BROWSER_CHANNEL}) — an
 *       installed browser channel: {@code chrome} (Google Chrome),
 *       {@code msedge} (Microsoft Edge) or {@code chromium} (system
 *       Chromium). See {@link com.apiintel.studio.BrowserChannel} for the
 *       supported list and auto-discovery; an unknown channel fails fast
 *       instead of producing a raw Playwright error. When a channel (or an
 *       executable path) is configured the platform launches that installed
 *       browser directly and never attempts a Playwright Chromium download.</li>
 *   <li>{@code platform.browser.args} ({@code BROWSER_ARGS}) — comma-separated
 *       extra launch args, e.g. {@code --no-sandbox}. Empty by default:
 *       sandbox-weakening flags are opt-in config, never a default.</li>
 *   <li>{@code platform.browser.headless} ({@code BROWSER_HEADLESS}) —
 *       {@code true}/{@code false} to override the caller's headless choice.
 *       Unset by default, so Connection Studio stays headed for interactive
 *       sign-in and replay/discovery stay headless. Set it only as an escape
 *       hatch on a machine with no display; forcing headless means the
 *       interactive sign-in window has nowhere to appear.</li>
 * </ul>
 *
 * <p>Playwright itself already honours {@code PLAYWRIGHT_BROWSERS_PATH} (where
 * it looks for its downloaded browsers); that is not re-implemented here.
 */
@Component
public class BrowserLaunchSettings {

  private final String executablePath;
  private final String channel;
  private final List<String> args;
  private final Boolean headless;

  public BrowserLaunchSettings(
      @Value("${platform.browser.executable-path:}") String executablePath,
      @Value("${platform.browser.channel:}") String channel,
      @Value("${platform.browser.args:}") String args,
      @Value("${platform.browser.headless:}") String headless) {
    this.executablePath = blankToNull(executablePath);
    this.channel = blankToNull(channel);
    this.args = parseArgs(args);
    this.headless = parseHeadless(headless);
  }

  /**
   * Settings for launchers constructed outside Spring (the standalone
   * {@code DiscoveryCommand} CLI and the {@code PlaywrightCaptureTransport}
   * field default in {@code DiscoveryService}). Reads the same environment
   * variables the {@code application.yml} bindings use, so one set of
   * variables configures every launch path.
   */
  public static BrowserLaunchSettings fromEnvironment() {
    return new BrowserLaunchSettings(
      System.getenv("BROWSER_EXECUTABLE_PATH"),
      System.getenv("BROWSER_CHANNEL"),
      System.getenv("BROWSER_ARGS"),
      System.getenv("BROWSER_HEADLESS"));
  }

  public String executablePath() {
    return executablePath;
  }

  public String channel() {
    return channel;
  }

  /**
   * The configured channel, validated against
   * {@link com.apiintel.studio.BrowserChannel} (D16). Null when no channel
   * is configured. An unknown channel name fails fast here — at startup
   * and at first launch — instead of surfacing as a raw Playwright error.
   */
  public BrowserChannel normalizedChannel() {
    return BrowserChannel.fromConfig(channel);
  }

  /** True when an installed browser (executable path or channel) is configured — the no-download path. */
  public boolean usesInstalledBrowser() {
    return executablePath != null || normalizedChannel() != null;
  }

  public List<String> args() {
    return args;
  }

  public Boolean headless() {
    return headless;
  }

  /** Headless value to launch with: the configured override when set, else the caller's choice. */
  public boolean effectiveHeadless(boolean requested) {
    return headless != null ? headless : requested;
  }

  /** Initializes the Java driver with the installation policy for this launch. */
  public Playwright createPlaywright() {
    if (!usesInstalledBrowser()) return Playwright.create();
    return Playwright.create(new Playwright.CreateOptions()
        .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")));
  }

  private Path launchExecutable() {
    if (executablePath != null) return Path.of(executablePath);
    if (normalizedChannel() != BrowserChannel.CHROMIUM) return null;
    // Playwright's chromium channel selects its own Chromium build.
    return BrowserChannel.discover().stream()
        .filter(browser -> browser.channel() == BrowserChannel.CHROMIUM)
        .map(BrowserChannel.DiscoveredBrowser::executablePath)
        .findFirst()
        .orElseThrow(() -> new IllegalStateException(
            "BROWSER_CHANNEL=chromium requires an installed Chromium. Set BROWSER_EXECUTABLE_PATH "
                + "to the full path of an organization-approved Chromium executable."));
  }

  /** Applies the configured binary/channel/args to a headless/headed browser launch. */
  public void applyTo(BrowserType.LaunchOptions options) {
    Path executable = launchExecutable();
    if (executable != null) options.setExecutablePath(executable);
    else if (normalizedChannel() != null) options.setChannel(normalizedChannel().playwrightChannel());
    if (!args.isEmpty()) options.setArgs(args);
  }

  /** Applies the configured binary/channel/args to a persistent-context launch. */
  public void applyTo(BrowserType.LaunchPersistentContextOptions options) {
    Path executable = launchExecutable();
    if (executable != null) options.setExecutablePath(executable);
    else if (normalizedChannel() != null) options.setChannel(normalizedChannel().playwrightChannel());
    if (!args.isEmpty()) options.setArgs(args);
  }

  /** One-line summary of the effective settings, for launch-failure messages. */
  public String describe() {
    return "executable-path=" + (executablePath == null ? "(Playwright default)" : executablePath)
      + ", channel=" + (channel == null ? "(Playwright default)" : channel)
      + ", args=" + (args.isEmpty() ? "(none)" : args)
      + ", headless=" + (headless == null ? "(caller default)" : headless);
  }

  /**
   * Explains a Chromium launch failure in terms of the likely company-network
   * causes and the setting that addresses each one. The original exception is
   * always chained by the caller, never swallowed.
   *
   * <p>Note: the wording deliberately avoids "login", "auth" and "sign in" so
   * {@code PlaywrightCaptureTransport} does not mistake a launch failure for
   * a reconnect-required session.
   */
  public static String launchFailureHint(Throwable cause, BrowserLaunchSettings settings) {
    String detail = cause == null || cause.getMessage() == null ? "" : cause.getMessage();
    return "Chromium failed to launch (Playwright)"
      + (detail.isBlank() ? "" : ": " + detail)
      + ". Likely causes inside a company network, in order: "
      + "(1) the Playwright Chromium download is missing or blocked by the corporate proxy/firewall — "
      + "run `mvn -q exec:java -Dexec.mainClass=com.microsoft.playwright.CLI -Dexec.args=\"install chromium\"` "
      + "with HTTPS_PROXY/HTTP_PROXY set, or point PLAYWRIGHT_BROWSERS_PATH at a shared browser cache; "
      + "(2) no display is available for the headed window — run on a machine with a desktop, "
      + "or force headless with platform.browser.headless=true (BROWSER_HEADLESS=true); "
      + "(3) the company machine already has a managed Chrome or Edge — point at it with "
      + "platform.browser.executable-path (BROWSER_EXECUTABLE_PATH) or platform.browser.channel=chrome "
      + "or msedge (BROWSER_CHANNEL=chrome|msedge; see GET /api/studio/browser/diagnostics for what is installed); "
      + "(4) on Linux, missing OS libraries — install them with `npx playwright install --with-deps chromium`; "
      + "(5) the Chromium sandbox is blocked by company policy — add --no-sandbox via "
      + "platform.browser.args (BROWSER_ARGS=--no-sandbox). "
      + "Current browser settings: " + settings.describe()
      + ". See README \"Chromium inside a company network\" and docs/CONNECTION_STUDIO.md.";
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }

  private static List<String> parseArgs(String value) {
    var parsed = new ArrayList<String>();
    if (value == null) return List.copyOf(parsed);
    for (String part : value.split(",")) {
      String arg = part.trim();
      if (!arg.isEmpty()) parsed.add(arg);
    }
    return List.copyOf(parsed);
  }

  private static Boolean parseHeadless(String value) {
    if (value == null || value.isBlank()) return null;
    return switch (value.trim().toLowerCase(Locale.ROOT)) {
      case "true" -> Boolean.TRUE;
      case "false" -> Boolean.FALSE;
      default -> null;
    };
  }
}
