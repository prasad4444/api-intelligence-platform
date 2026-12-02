package com.apiintel.studio;

import com.apiintel.config.BrowserLaunchSettings;
import com.apiintel.security.CaptureSanitizer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Production launcher: headed/persistent Chromium via Playwright with a
 * per-owner, per-connection profile directory so sign-in state survives
 * restarts. Excluded from the coverage gate (untestable browser glue), same
 * as PlaywrightCaptureTransport.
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
 * sensitive headers are dropped (CSRF values redacted), the URL query and
 * the response preview are scrubbed before the capture leaves this class.
 * The request body and the cookie header are left untouched here on
 * purpose — {@code StudioService.onCapture} vaults the faithful originals
 * at capture time and stores only vault references, so replay keeps
 * working while the SQLite row never holds a raw secret.
 *
 * <p>Installed Chrome is the primary path: when {@code BROWSER_EXECUTABLE_PATH}
 * or {@code BROWSER_CHANNEL} is configured, the platform launches that Chrome
 * directly and never attempts a Playwright Chromium download. If the configured
 * Chrome is missing, launch fails naming the setting and the path checked.
 */
@Component
public class PlaywrightBrowserLauncher implements BrowserLauncher {

  private final ObjectMapper json = new ObjectMapper();
  private final BrowserLaunchSettings settings;
  private volatile com.microsoft.playwright.Playwright playwright;

  /** Used when constructed outside Spring (StudioService fallback, DiscoveryCommand CLI). */
  public PlaywrightBrowserLauncher() {
    this(BrowserLaunchSettings.fromEnvironment());
  }

  @Autowired
  public PlaywrightBrowserLauncher(BrowserLaunchSettings settings) {
    this.settings = settings == null ? BrowserLaunchSettings.fromEnvironment() : settings;
  }

  @Override
  public BrowserHandle open(OpenRequest request) throws Exception {
    String profile = request.connection().path("browserProfileDir").asText("");
    if (profile.isBlank()) throw new IllegalArgumentException("Missing browser profile directory");
    assertConfiguredChromePresent();
    var options = new com.microsoft.playwright.BrowserType.LaunchPersistentContextOptions()
      .setHeadless(settings.effectiveHeadless(request.headless()))
      .setIgnoreHTTPSErrors(false);
    settings.applyTo(options);
    com.microsoft.playwright.BrowserContext context;
    try {
      if (playwright == null) {
        synchronized (this) {
          if (playwright == null) playwright = com.microsoft.playwright.Playwright.create();
        }
      }
      context = playwright.chromium().launchPersistentContext(Path.of(profile), options);
    } catch (RuntimeException e) {
      throw new IllegalStateException(launchFailureMessage(e, settings), e);
    }
    var handle = new Handle(context);
    var page = context.newPage();
    handle.page = page;
    context.exposeBinding(RecorderScript.BINDING, (source, args) -> {
      try {
        var action = (ObjectNode) json.readTree(String.valueOf(args[0]));
        request.onAction().accept(action);
      } catch (Exception ignored) {
      }
      return null;
    });
    page.onResponse(response -> {
      if (request.cancelled().getAsBoolean()) return;
      var req = response.request();
      if (!Set.of("xhr", "fetch").contains(req.resourceType())) return;
      try {
        ObjectNode capture = json.createObjectNode();
        capture.put("method", req.method());
        capture.put("url", req.url());
        var uri = java.net.URI.create(req.url());
        capture.put("query", uri.getRawQuery() == null ? "" : uri.getRawQuery());
        var headers = capture.putObject("headers");
        req.headers().forEach((k, v) -> {
          if (k.equalsIgnoreCase("cookie")) capture.put("cookieHeader", v);
          else headers.put(k, v);
        });
        if (req.postData() != null) capture.put("body", req.postData());
        capture.put("status", response.status());
        capture.put("contentType", response.headerValue("content-type") == null ? "" : response.headerValue("content-type"));
        try {
          String body = response.text();
          if (body != null && body.length() > 0) {
            capture.put("responsePreview", body.length() > 20000 ? body.substring(0, 20000) : body);
            capture.put("sse", capture.path("contentType").asText().contains("event-stream"));
          }
        } catch (Exception ignored) {
        }
        // Sanitize before the capture leaves the browser callback: drop
        // sensitive headers, scrub the URL query and the response preview.
        // Body/cookie stay raw in memory only — StudioService.onCapture
        // vaults them at capture time and stores only vault references.
        CaptureSanitizer.sanitizeCaptureInPlace(capture);
        request.onCapture().accept(capture);
      } catch (RuntimeException ignored) {
      }
    });
    return handle;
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
   * Launch-failure text for this launch site. A configured Chrome that is
   * missing names the setting and the path checked and never falls through
   * to a download; a download/install failure names the corporate TLS
   * interception cause; anything else keeps the shared hint. The original
   * exception is always chained by the caller, never swallowed.
   *
   * <p>Note: the wording deliberately avoids "login", "auth" and "sign in"
   * so {@code PlaywrightCaptureTransport} does not mistake a launch failure
   * for a reconnect-required session.
   */
  private static String launchFailureMessage(RuntimeException cause, BrowserLaunchSettings settings) {
    if (isMissingExecutable(cause)) {
      if (settings.executablePath() != null) return configuredExecutableMissingHint(settings);
      if (settings.channel() != null) return configuredChannelMissingHint(cause, settings);
    }
    if (isBrowserDownloadFailure(cause)) return browserDownloadFailureHint(cause, settings);
    return BrowserLaunchSettings.launchFailureHint(cause, settings);
  }

  private static String configuredExecutableMissingHint(BrowserLaunchSettings settings) {
    return "Configured Chrome not found: BROWSER_EXECUTABLE_PATH (platform.browser.executable-path) is set to '"
      + settings.executablePath()
      + "' but no file exists there. The platform launches the installed Chrome directly and never attempts a Playwright download when an executable path is configured — check the path, or point BROWSER_CHANNEL=chrome at an installed Google Chrome. No browser download was attempted.";
  }

  private static String configuredChannelMissingHint(RuntimeException cause, BrowserLaunchSettings settings) {
    return "Configured Chrome not found: BROWSER_CHANNEL (platform.browser.channel) is set to '"
      + settings.channel()
      + "' but Playwright could not find an installed browser for that channel. The platform launches the installed Chrome directly and never attempts a Playwright download when a channel is configured — install Google Chrome, or set BROWSER_EXECUTABLE_PATH to the installed chrome.exe."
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

  private class Handle implements BrowserHandle {
    private final com.microsoft.playwright.BrowserContext context;
    private com.microsoft.playwright.Page page;

    Handle(com.microsoft.playwright.BrowserContext context) {
      this.context = context;
    }

    @Override
    public String currentUrl() {
      return page == null ? "" : page.url();
    }

    @Override
    public Object evaluate(String script) {
      return page == null ? null : page.evaluate(script);
    }

    @Override
    public void installRecorder(String initScript) {
      context.addInitScript(initScript);
    }

    @Override
    public String storageState() {
      try {
        return json.writeValueAsString(Map.of("cookies", context.cookies()));
      } catch (Exception e) {
        return "{}";
      }
    }

    @Override
    public String identity() {
      return "";
    }

    @Override
    public void close() {
      try {
        context.close();
      } catch (Exception ignored) {
      }
    }
  }
}
