package com.apiintel.integrations;

import com.apiintel.config.BrowserLaunchSettings;
import com.apiintel.security.CaptureSanitizer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Playwright-backed capture transport. Chromium must be installed explicitly
 * ({@code mvn exec:java -Dexec.mainClass=com.microsoft.playwright.CLI -Dexec.args="install chromium"}).
 * Interactive mode is for local Windows installs where the user completes SSO/MFA in a headed browser.
 *
 * <p>Which Chromium binary is launched is configurable via
 * {@link BrowserLaunchSettings} ({@code platform.browser.*}): an installed
 * Chrome/Chromium ({@code executable-path} / {@code channel}), extra launch
 * args ({@code args}, e.g. {@code --no-sandbox}), and a headless override.
 * Inside a company network the Playwright download, the headed window, or
 * the sandbox can be blocked — see README "Chromium inside a company
 * network". A launch failure names the likely cause and the setting to
 * change instead of surfacing the raw Playwright error alone.
 *
 * <p>Captures are sanitized at the source ({@link CaptureSanitizer}):
 * sensitive headers are dropped (CSRF values redacted) and the URL query
 * is scrubbed before a capture leaves the response handler. The request
 * body and the cookie header are left untouched here on purpose —
 * {@code DiscoveryService} vaults the faithful originals at capture time
 * and stores only vault references, so replay keeps working while the
 * SQLite row never holds a raw secret.
 *
 * <p>Installed Chrome is the primary path: when {@code BROWSER_EXECUTABLE_PATH}
 * or {@code BROWSER_CHANNEL} is configured, the platform launches that Chrome
 * directly and never attempts a Playwright Chromium download. If the configured
 * Chrome is missing, launch fails naming the setting and the path checked.
 */
public class PlaywrightCaptureTransport implements DiscoveryService.CaptureTransport {

  private final ObjectMapper json = new ObjectMapper();
  private final BrowserLaunchSettings settings;

  /** Used by the {@code DiscoveryService} field default and by tests. */
  public PlaywrightCaptureTransport() {
    this(BrowserLaunchSettings.fromEnvironment());
  }

  public PlaywrightCaptureTransport(BrowserLaunchSettings settings) {
    this.settings = settings == null ? BrowserLaunchSettings.fromEnvironment() : settings;
  }

  @Override
  public DiscoveryService.CaptureResult capture(
    String url,
    boolean interactive,
    BooleanSupplier cancelled,
    Consumer<String> approveSubrequest
  ) throws Exception {
    try {
      Class.forName("com.microsoft.playwright.Playwright");
    } catch (ClassNotFoundException e) {
      throw new IllegalStateException(
        "Playwright is not on the classpath. Add the dependency and install Chromium before discovery."
      );
    }
    assertConfiguredChromePresent();
    // D16: an unknown channel fails fast with the supported list.
    settings.normalizedChannel();
    try (var playwright = com.microsoft.playwright.Playwright.create()) {
      com.microsoft.playwright.Browser browser;
      try {
        var options = new com.microsoft.playwright.BrowserType.LaunchOptions()
          .setHeadless(settings.effectiveHeadless(!interactive));
        settings.applyTo(options);
        browser = playwright.chromium().launch(options);
      } catch (RuntimeException e) {
        throw new IllegalStateException(launchFailureMessage(e, settings), e);
      }
      try {
        var context = browser.newContext(
          new com.microsoft.playwright.Browser.NewContextOptions().setIgnoreHTTPSErrors(false)
        );
        var page = context.newPage();
        List<ObjectNode> captures = Collections.synchronizedList(new ArrayList<>());
        page.onRequest(request -> {
          if (cancelled.getAsBoolean()) return;
          try {
            approveSubrequest.accept(request.url());
          } catch (RuntimeException blocked) {
            return;
          }
        });
        page.onResponse(response -> {
          if (cancelled.getAsBoolean() || captures.size() >= DiscoveryService.MAX_CAPTURES) return;
          var request = response.request();
          String resource = request.resourceType();
          if (!Set.of("xhr", "fetch").contains(resource)) return;
          try {
            approveSubrequest.accept(request.url());
          } catch (RuntimeException blocked) {
            return;
          }
          ObjectNode capture = json.createObjectNode();
          capture.put("method", request.method());
          capture.put("url", request.url());
          URIParts parts = URIParts.parse(request.url());
          capture.put("query", parts.query());
          var headers = capture.putObject("headers");
          request.headers().forEach((k, v) -> {
            if (k.equalsIgnoreCase("cookie")) capture.put("cookieHeader", v);
            else headers.put(k, v);
          });
          String post = request.postData();
          if (post != null) {
            if (post.length() > DiscoveryService.MAX_BODY) {
              capture.put("body", post.substring(0, DiscoveryService.MAX_BODY));
              capture.put("truncated", true);
            } else capture.put("body", post);
          }
          capture.put("status", response.status());
          capture.put("contentType", response.headerValue("content-type") == null ? "" : response.headerValue("content-type"));
          // Sanitize before the capture leaves the browser callback: drop
          // sensitive headers and scrub the URL query. Body/cookie stay raw
          // in memory only — DiscoveryService vaults them at capture time
          // and stores only vault references.
          CaptureSanitizer.sanitizeCaptureInPlace(capture);
          captures.add(capture);
        });
        page.navigate(url, new com.microsoft.playwright.Page.NavigateOptions().setTimeout(60000));
        if (interactive) {
          page.waitForTimeout(15000);
        } else {
          page.waitForLoadState(com.microsoft.playwright.options.LoadState.NETWORKIDLE,
            new com.microsoft.playwright.Page.WaitForLoadStateOptions().setTimeout(30000));
        }
        if (cancelled.getAsBoolean()) throw new IllegalStateException("Discovery cancelled");
        String session = json.writeValueAsString(Map.of(
          "cookies", context.cookies(),
          "userAgent", page.evaluate("() => navigator.userAgent")
        ));
        return new DiscoveryService.CaptureResult(captures, session, true);
      } finally {
        browser.close();
      }
    } catch (RuntimeException e) {
      String message = e.getMessage() == null ? "" : e.getMessage().toLowerCase(Locale.ROOT);
      if (message.contains("login") || message.contains("auth") || message.contains("sign in")) {
        throw new DiscoveryService.DiscoveryReconnectException("Reconnect required: complete interactive sign-in");
      }
      throw e;
    }
  }

  /**
   * Installed Chrome is the primary path: when an executable path is
   * configured, the binary must exist before any launch is attempted —
   * Playwright never falls through to a download in that case.
   */
  private void assertConfiguredChromePresent() {
    if (settings.executablePath() == null) return;
    if (!Files.isRegularFile(Path.of(settings.executablePath()))) {
      throw new IllegalStateException(configuredExecutableMissingHint(settings));
    }
  }

  /**
   * Launch-failure text for this launch site. Every failure is prefixed
   * with its §10 diagnostic code + title (see
   * {@link com.apiintel.studio.BrowserDiagnostics}). A configured
   * Chrome/Edge that is missing names the setting and the path checked and
   * never falls through to a download; a download/install failure names
   * the corporate TLS interception cause; anything else keeps the shared
   * hint. The original exception is always chained by the caller, never
   * swallowed.
   *
   * <p>Note: the wording deliberately avoids "login", "auth" and "sign in"
   * so the outer catch below does not mistake a launch failure for a
   * reconnect-required session.
   */
  private static String launchFailureMessage(RuntimeException cause, BrowserLaunchSettings settings) {
    var diagnosis = com.apiintel.studio.BrowserDiagnostics.classify(cause, settings);
    String prefix = "[" + diagnosis.code() + "] " + diagnosis.title() + ". ";
    if (isMissingExecutable(cause)) {
      if (settings.executablePath() != null) return prefix + configuredExecutableMissingHint(settings);
      if (settings.channel() != null) return prefix + configuredChannelMissingHint(cause, settings);
    }
    if (isBrowserDownloadFailure(cause)) return prefix + browserDownloadFailureHint(cause, settings);
    return prefix + diagnosis.remediation() + " " + BrowserLaunchSettings.launchFailureHint(cause, settings);
  }

  private static String configuredExecutableMissingHint(BrowserLaunchSettings settings) {
    return "Configured Chrome not found: BROWSER_EXECUTABLE_PATH (platform.browser.executable-path) is set to '"
      + settings.executablePath()
      + "' but no file exists there. The platform launches the installed Chrome directly and never attempts a Playwright download when an executable path is configured — check the path, or point BROWSER_CHANNEL=chrome at an installed Google Chrome. No browser download was attempted.";
  }

  private static String configuredChannelMissingHint(RuntimeException cause, BrowserLaunchSettings settings) {
    return "Configured browser not found: BROWSER_CHANNEL (platform.browser.channel) is set to '"
      + settings.channel()
      + "' but Playwright could not find an installed browser for that channel. Supported channels: "
      + String.join(", ", com.apiintel.studio.BrowserChannel.supportedNames())
      + ". The platform launches the installed browser directly and never attempts a Playwright download when a channel is configured — install Google Chrome or Microsoft Edge, or set BROWSER_EXECUTABLE_PATH to the installed chrome.exe/msedge.exe."
      + reportExcerpt(cause);
  }

  private static String browserDownloadFailureHint(RuntimeException cause, BrowserLaunchSettings settings) {
    String message = lowerMessage(cause);
    boolean cert = message.contains("self-signed certificate") || message.contains("self_signed_cert_in_chain");
    StringBuilder out = new StringBuilder("Chromium could not be launched because Playwright could not download/install it");
    if (cert) {
      out.append(" (SELF_SIGNED_CERT_IN_CHAIN: self-signed certificate in certificate chain) — the company network does TLS interception, re-signing TLS with a corporate CA that Node.js does not trust, so the Playwright browser download is rejected on every mirror");
    } else {
      out.append(" — inside a company network the download is commonly blocked by TLS interception (the corporate proxy re-signs TLS with a company CA that Node.js does not trust)");
    }
    out.append(". Fixes, in order: (1) skip the download entirely — use the installed Chrome: set BROWSER_EXECUTABLE_PATH to the installed chrome.exe or BROWSER_CHANNEL=chrome (no download is needed); "
      + "(2) trust the corporate CA for the download — set NODE_EXTRA_CA_CERTS to the company root CA .pem file and HTTPS_PROXY/HTTP_PROXY to the company proxy, or point PLAYWRIGHT_BROWSERS_PATH at a pre-downloaded browser. "
      + "Do not work around this by disabling TLS verification. Current browser settings: "
      + settings.describe() + "." + reportExcerpt(cause));
    return out.toString();
  }

  private static boolean isMissingExecutable(Throwable cause) {
    String message = lowerMessage(cause);
    return message.contains("executable doesn't exist")
      || message.contains("executable does not exist")
      || message.contains("executable not found")
      || message.contains("browser not found");
  }

  private static boolean isBrowserDownloadFailure(Throwable cause) {
    String message = lowerMessage(cause);
    return message.contains("self-signed certificate")
      || message.contains("self_signed_cert_in_chain")
      || message.contains("failed to install browsers")
      || message.contains("download failure")
      || message.contains("couldn't download")
      || message.contains("could not download")
      || message.contains("browserfetcher")
      || message.contains("browser has not been downloaded")
      || message.contains("chromium revision is not downloaded")
      || message.contains("playwright install");
  }

  private static String lowerMessage(Throwable cause) {
    StringBuilder out = new StringBuilder();
    for (Throwable t = cause; t != null; t = t.getCause()) {
      if (t.getMessage() != null) out.append(t.getMessage()).append(' ');
    }
    return out.toString().toLowerCase(Locale.ROOT);
  }

  private static String reportExcerpt(Throwable cause) {
    String detail = cause == null || cause.getMessage() == null ? "" : cause.getMessage().trim();
    if (detail.isBlank()) return "";
    String firstLine = detail.split("\\R", 2)[0];
    if (firstLine.length() > 300) firstLine = firstLine.substring(0, 300);
    String lowered = firstLine.toLowerCase(Locale.ROOT);
    if (lowered.contains("login") || lowered.contains("auth") || lowered.contains("sign in")) return "";
    return " Playwright reported: " + firstLine;
  }

  private record URIParts(String query) {
    static URIParts parse(String url) {
      try {
        var uri = java.net.URI.create(url);
        return new URIParts(uri.getRawQuery() == null ? "" : uri.getRawQuery());
      } catch (Exception e) {
        return new URIParts("");
      }
    }
  }
}
