package com.apiintel.studio;

import com.apiintel.config.BrowserLaunchSettings;
import java.util.Locale;
import java.util.Map;

/**
 * Browser compatibility diagnostics (§10): classifies a browser launch
 * failure into one of the nine detectable causes and pairs each with a
 * clear, actionable remediation. Classification is purely textual (the
 * exception chain) plus the effective launch settings — no browser is
 * launched to classify, and nothing here ever disables TLS verification
 * or any browser security control.
 *
 * <p>Codes, in the order they are checked (most specific first):
 * corporate certificate, corporate proxy/download, executable
 * unavailable vs not installed, version incompatibility, automation
 * disabled by policy, missing graphical desktop, driver init failure,
 * browser process failure, unknown.
 */
public final class BrowserDiagnostics {

  public enum Code {
    NOT_INSTALLED,
    EXECUTABLE_UNAVAILABLE,
    DRIVER_INIT_FAILURE,
    VERSION_INCOMPATIBILITY,
    CORPORATE_CERTIFICATE,
    CORPORATE_PROXY,
    AUTOMATION_DISABLED_BY_POLICY,
    MISSING_GRAPHICAL_DESKTOP,
    PROCESS_FAILURE,
    UNKNOWN
  }

  public record Diagnosis(Code code, String title, String remediation, String evidence) {}

  private BrowserDiagnostics() {}

  /** Classifies a launch failure using the exception chain + launch settings. */
  public static Diagnosis classify(Throwable cause, BrowserLaunchSettings settings) {
    String message = lowerChain(cause);
    String evidence = firstLine(cause);
    if (isCorporateCertificate(message)) {
      return new Diagnosis(Code.CORPORATE_CERTIFICATE,
          "Corporate certificate (TLS interception)",
          "The company network re-signs TLS with a corporate CA that the Playwright download does not trust "
              + "(SELF_SIGNED_CERT_IN_CHAIN). Do not disable TLS verification. Instead skip the download entirely: "
              + "set BROWSER_EXECUTABLE_PATH to the installed chrome.exe/msedge.exe or BROWSER_CHANNEL=chrome/msedge — "
              + "no download is needed. If a download is still required, trust the corporate CA for it with "
              + "NODE_EXTRA_CA_CERTS=<company-root-ca.pem> and HTTPS_PROXY/HTTP_PROXY set to the company proxy, "
              + "or point PLAYWRIGHT_BROWSERS_PATH at a pre-downloaded browser cache.",
          evidence);
    }
    if (isCorporateProxyOrDownload(message)) {
      return new Diagnosis(Code.CORPORATE_PROXY,
          "Corporate proxy / browser download blocked",
          "Playwright could not download Chromium — inside a company network the download is commonly blocked by "
              + "the corporate proxy or firewall. Skip the download: set BROWSER_EXECUTABLE_PATH to the installed "
              + "chrome.exe/msedge.exe or BROWSER_CHANNEL=chrome/msedge. Or run the install with the company proxy "
              + "set (HTTPS_PROXY/HTTP_PROXY) and PLAYWRIGHT_BROWSERS_PATH pointing at a shared browser cache. "
              + "Do not disable TLS verification to work around this.",
          evidence);
    }
    if (isMissingExecutable(message)) {
      if (settings != null && (settings.executablePath() != null || settings.channel() != null)) {
        return new Diagnosis(Code.EXECUTABLE_UNAVAILABLE,
            "Configured browser executable unavailable",
            "BROWSER_EXECUTABLE_PATH / BROWSER_CHANNEL is set ("
                + (settings == null ? "" : settings.describe())
                + ") but Playwright could not find that browser. Check the path or channel spelling, confirm the "
                + "browser is installed for the user running the platform, or unset the setting to fall back to "
                + "the Playwright-downloaded Chromium. No browser download was attempted for a configured executable.",
            evidence);
      }
      return new Diagnosis(Code.NOT_INSTALLED,
          "Browser not installed",
          "No Playwright Chromium and no installed Chrome/Edge was found. Install Google Chrome or Microsoft Edge "
              + "and set BROWSER_CHANNEL=chrome (or msedge), set BROWSER_EXECUTABLE_PATH to the installed binary, "
              + "or install the Playwright Chromium with `npx playwright install chromium` on a machine that can "
              + "reach the download mirrors.",
          evidence);
    }
    if (isVersionIncompatibility(message)) {
      return new Diagnosis(Code.VERSION_INCOMPATIBILITY,
          "Browser version incompatibility",
          "The installed browser version does not match what this Playwright version supports. Upgrade the "
              + "installed Chrome/Edge to a current release, or install the matching Playwright Chromium "
              + "(`npx playwright install chromium`). Check the discovered version on GET /api/studio/browser/diagnostics.",
          evidence);
    }
    if (isAutomationDisabled(message)) {
      return new Diagnosis(Code.AUTOMATION_DISABLED_BY_POLICY,
          "Browser automation disabled by policy",
          "The browser or the machine policy blocks automation (managed-browser / group-policy restriction). "
              + "Ask the IT administrator to allow Playwright-driven Chrome/Edge for the platform service account, "
              + "or run the platform on a machine where browser automation is permitted. There is no supported "
              + "setting that overrides an enterprise automation policy.",
          evidence);
    }
    if (isMissingDesktop(message)) {
      return new Diagnosis(Code.MISSING_GRAPHICAL_DESKTOP,
          "Missing graphical desktop",
          "The headed browser window has nowhere to appear (no display / X server). Run Connection Studio on a "
              + "machine with a desktop, or force headless with BROWSER_HEADLESS=true — noting that the interactive "
              + "sign-in window then has nowhere to appear either, so use headless discovery/replay instead of "
              + "interactive pairing on that machine.",
          evidence);
    }
    if (isDriverInitFailure(message)) {
      return new Diagnosis(Code.DRIVER_INIT_FAILURE,
          "Playwright driver initialization failure",
          "Playwright itself could not start. Check that the Playwright driver is installed for this Java "
              + "runtime (`mvn verify` installs it via the build), that the platform has permission to execute "
              + "the browser binary, and that no antivirus/EDR is blocking the driver process. Retry after a "
              + "restart; if it persists, capture the full Playwright error from the server log.",
          evidence);
    }
    if (isProcessFailure(message)) {
      return new Diagnosis(Code.PROCESS_FAILURE,
          "Browser process failure",
          "The browser process started but exited or crashed. On Linux this is commonly missing OS libraries "
              + "(`npx playwright install --with-deps chromium`) or the sandbox being blocked — add --no-sandbox "
              + "via BROWSER_ARGS only as an explicit, reviewed configuration change. Also check available "
              + "memory and that the browser profile directory is writable.",
          evidence);
    }
    return new Diagnosis(Code.UNKNOWN,
        "Unknown browser launch failure",
        "The launch failed for an unrecognised reason. Check the full error in the server log and run "
            + "GET /api/studio/browser/diagnostics to see the configured browser, discovered installs, display "
            + "and proxy state. Do not disable TLS verification or browser security controls to work around it.",
        evidence);
  }

  /** Classifies a raw error string (diagnostics endpoint input). */
  public static Diagnosis classifyText(String errorText) {
    return classify(new IllegalStateException(errorText == null ? "" : errorText), null);
  }

  /**
   * Headed-launch display check for the diagnostics endpoint: on Linux a
   * headed launch needs a display unless headless is forced. Returns a
   * human-readable detail, or null when no display problem is detectable.
   */
  public static String displayProblem(BrowserLaunchSettings settings, Map<String, String> env) {
    String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    boolean headlessForced = settings != null && Boolean.TRUE.equals(settings.headless());
    if (headlessForced) return null;
    if (os.contains("linux")) {
      String display = env.getOrDefault("DISPLAY", "");
      String wayland = env.getOrDefault("WAYLAND_DISPLAY", "");
      if (display.isBlank() && wayland.isBlank()) {
        return "No DISPLAY or WAYLAND_DISPLAY is set on this Linux host, so a headed browser window cannot appear. "
            + "Run on a machine with a desktop or set BROWSER_HEADLESS=true for headless discovery/replay.";
      }
    }
    return null;
  }

  private static boolean isCorporateCertificate(String message) {
    return message.contains("self-signed certificate")
        || message.contains("self_signed_cert_in_chain")
        || message.contains("unable to get local issuer certificate")
        || message.contains("certificate has expired")
        || message.contains("self signed certificate");
  }

  private static boolean isCorporateProxyOrDownload(String message) {
    // Bare network errors ("timed out", "connection refused") are only a
    // proxy/download signal when the failure is about the browser download
    // itself — a launch timeout on its own is a driver problem, not a proxy.
    boolean download = message.contains("failed to install browsers")
        || message.contains("download failure")
        || message.contains("couldn't download")
        || message.contains("could not download")
        || message.contains("browserfetcher")
        || message.contains("browser has not been downloaded")
        || message.contains("chromium revision is not downloaded")
        || message.contains("playwright install");
    return download
        || message.contains("proxy")
        || (download && (message.contains("connection refused") || message.contains("timed out")));
  }

  private static boolean isMissingExecutable(String message) {
    return message.contains("executable doesn't exist")
        || message.contains("executable does not exist")
        || message.contains("executable not found")
        || message.contains("browser not found")
        || message.contains("no such file or directory")
        || message.contains("cannot find the file")
        || message.contains("not recognized as an internal or external command");
  }

  private static boolean isVersionIncompatibility(String message) {
    return (message.contains("version") || message.contains("revision"))
        && (message.contains("mismatch") || message.contains("incompatible")
            || message.contains("not supported") || message.contains("too old")
            || message.contains("requires") || message.contains("outdated"));
  }

  private static boolean isAutomationDisabled(String message) {
    return message.contains("automation disabled")
        || message.contains("disabled by policy")
        || message.contains("blocked by policy")
        || message.contains("group policy")
        || message.contains("managed browser")
        || message.contains("administrator has disabled")
        || message.contains("automation is not allowed");
  }

  private static boolean isMissingDesktop(String message) {
    return message.contains("cannot open display")
        || message.contains("no display")
        || message.contains("missing x server")
        || message.contains("unable to open x display")
        || message.contains("no x11 display")
        || message.contains("$display")
        || (message.contains("display") && message.contains("headless") && message.contains("failed"));
  }

  private static boolean isDriverInitFailure(String message) {
    return message.contains("failed to launch")
        || message.contains("launch failed")
        || message.contains("driver")
        || message.contains("playwright.create")
        || message.contains("could not start");
  }

  private static boolean isProcessFailure(String message) {
    return message.contains("process exited")
        || message.contains("browser process")
        || message.contains("crashed")
        || message.contains("was killed")
        || message.contains("terminated")
        || message.contains("exited with")
        || message.contains("segmentation fault");
  }

  private static String lowerChain(Throwable cause) {
    var out = new StringBuilder();
    for (Throwable t = cause; t != null; t = t.getCause()) {
      if (t.getMessage() != null) out.append(t.getMessage()).append(' ');
    }
    return out.toString().toLowerCase(Locale.ROOT);
  }

  private static String firstLine(Throwable cause) {
    if (cause == null || cause.getMessage() == null) return "";
    String first = cause.getMessage().trim().split("\\R", 2)[0];
    return first.length() > 300 ? first.substring(0, 300) : first;
  }
}
