package com.apiintel.diagnostics;

import com.apiintel.config.BrowserLaunchSettings;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Corporate network &amp; certificate diagnostics (§16, F-16-01).
 *
 * <p>Replaces today's paragraph-of-hints failure mode ("Chromium failed to
 * launch — maybe the proxy, maybe the CA…") with checkable state: each
 * check returns a status plus a plain-language remediation. The endpoint
 * only <em>observes</em>: it never downloads a browser, never disables
 * TLS verification, never bypasses a proxy or firewall, and never touches
 * {@code NetworkGuard}/{@code ApprovedHosts} semantics.
 *
 * <p>Privacy: environment values are never returned — only variable
 * <em>names</em> and set/not-set. Proxy values can embed credentials, so
 * even the diagnostics page must not print them.
 */
@Service
public class NetworkDiagnosticsService {

  static final List<String> REACHABILITY_HOSTS =
      List.of("api.atlassian.com", "api.github.com", "graph.microsoft.com");
  private static final int HOST_PROBE_TIMEOUT_SECONDS = 15;

  private static final ObjectMapper JSON = new ObjectMapper();

  private final BrowserLaunchSettings browsers;
  private final NetworkProbe probe;
  private final Function<String, String> env;

  @Autowired
  public NetworkDiagnosticsService(BrowserLaunchSettings browsers, NetworkProbe probe) {
    this(browsers, probe, System::getenv);
  }

  /** Test constructor: environment comes from the supplied lookup instead of the process. */
  NetworkDiagnosticsService(BrowserLaunchSettings browsers, NetworkProbe probe,
      Function<String, String> env) {
    this.browsers = browsers;
    this.probe = probe;
    this.env = env;
  }

  /** Full diagnostics report: one check per row, plus ok/warning/error counts. */
  public ObjectNode report() {
    var checks = new ArrayList<ObjectNode>();
    checks.add(installedBrowserCheck());
    checks.add(proxyCheck());
    checks.add(corporateCaCheck());
    checks.add(playwrightDownloadCheck());
    checks.addAll(reachabilityChecks());

    int ok = 0, warning = 0, error = 0;
    for (ObjectNode check : checks) {
      switch (check.path("status").asText()) {
        case "ok" -> ok++;
        case "warning" -> warning++;
        default -> error++;
      }
    }
    var report = JSON.createObjectNode();
    report.put("generatedAt", Instant.now().toString());
    var summary = report.putObject("summary");
    summary.put("ok", ok);
    summary.put("warning", warning);
    summary.put("error", error);
    ArrayNode rows = report.putArray("checks");
    checks.forEach(rows::add);
    return report;
  }

  // ------------------------------------------------------------ browser

  private ObjectNode installedBrowserCheck() {
    String configured = browsers.executablePath();
    if (configured != null) {
      Path path = Path.of(configured);
      if (Files.isExecutable(path)) {
        return check("installed-browser", "Installed browser",
            "ok", "Configured browser executable found at " + configured + ".",
            "No action needed. Studio launches will use this binary.");
      }
      return check("installed-browser", "Installed browser",
          "error", "Configured browser executable not found at " + configured + ".",
          "Fix BROWSER_EXECUTABLE_PATH (platform.browser.executable-path) to point at an "
              + "installed Chrome or Edge binary, or clear it and set BROWSER_CHANNEL=chrome.");
    }
    String channel = browsers.channel();
    String found = findBrowserOnPath(channel);
    if (found != null) {
      return check("installed-browser", "Installed browser",
          "ok", "Found an installed browser at " + found
              + (channel == null ? " (no channel configured; Playwright default otherwise)." : "."),
          "No action needed. To pin it, set BROWSER_EXECUTABLE_PATH to this path.");
    }
    return check("installed-browser", "Installed browser",
        "error", "No installed Chrome, Chromium, or Edge binary was found on this machine.",
        "Install Google Chrome, or point the platform at an installed browser with "
            + "BROWSER_EXECUTABLE_PATH (full path) or BROWSER_CHANNEL=chrome (or msedge). "
            + "See docs/CORPORATE_NETWORKING.md. Do not download Chromium through the "
            + "corporate proxy unless the proxy allows it.");
  }

  /** Searches PATH plus well-known install locations for a browser binary. */
  private String findBrowserOnPath(String channel) {
    List<String> names = new ArrayList<>();
    if ("msedge".equalsIgnoreCase(channel) || "edge".equalsIgnoreCase(channel)) {
      names.addAll(List.of("microsoft-edge", "microsoft-edge-stable", "msedge", "edge"));
    } else if ("chrome".equalsIgnoreCase(channel) || "chromium".equalsIgnoreCase(channel)) {
      names.addAll(List.of("google-chrome", "google-chrome-stable", "chrome", "chromium", "chromium-browser"));
    } else {
      names.addAll(List.of("google-chrome", "google-chrome-stable", "chrome",
          "chromium", "chromium-browser", "microsoft-edge", "msedge"));
    }
    String pathEnv = env.apply("PATH");
    if (pathEnv != null) {
      for (String dir : pathEnv.split(File.pathSeparator)) {
        if (dir.isBlank()) continue;
        for (String name : names) {
          Path candidate = Path.of(dir, name);
          if (Files.isExecutable(candidate)) return candidate.toString();
          Path exe = Path.of(dir, name + ".exe");
          if (Files.isExecutable(exe)) return exe.toString();
        }
      }
    }
    for (String location : wellKnownBrowserLocations()) {
      if (Files.isExecutable(Path.of(location))) return location;
    }
    return null;
  }

  /**
   * Well-known install locations for the current OS. Package-private and
   * overridable so tests can run hermetically on a machine that happens to
   * have a browser installed.
   */
  List<String> wellKnownBrowserLocations() {
    var locations = new ArrayList<String>();
    String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    if (os.contains("win")) {
      for (String base : new String[] {env.apply("ProgramFiles"), env.apply("ProgramFiles(x86)"),
          env.apply("LOCALAPPDATA")}) {
        if (base == null) continue;
        locations.add(base + "\\Google\\Chrome\\Application\\chrome.exe");
        locations.add(base + "\\Microsoft\\Edge\\Application\\msedge.exe");
      }
    } else if (os.contains("mac")) {
      locations.add("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome");
      locations.add("/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge");
      locations.add("/Applications/Chromium.app/Contents/MacOS/Chromium");
    } else {
      locations.addAll(List.of("/usr/bin/google-chrome", "/usr/bin/google-chrome-stable",
          "/usr/bin/chromium", "/usr/bin/chromium-browser", "/opt/google/chrome/chrome",
          "/usr/bin/microsoft-edge", "/usr/bin/microsoft-edge-stable"));
    }
    return locations;
  }

  // ------------------------------------------------------------ proxy

  private ObjectNode proxyCheck() {
    boolean httpsProxy = isSet(env.apply("HTTPS_PROXY")) || isSet(System.getProperty("https.proxyHost"));
    boolean httpProxy = isSet(env.apply("HTTP_PROXY")) || isSet(System.getProperty("http.proxyHost"));
    boolean noProxy = isSet(env.apply("NO_PROXY")) || isSet(System.getProperty("http.nonProxyHosts"));
    String detail = "HTTPS_PROXY " + (isSet(env.apply("HTTPS_PROXY")) ? "is set" : "is not set")
        + "; HTTP_PROXY " + (isSet(env.apply("HTTP_PROXY")) ? "is set" : "is not set")
        + "; NO_PROXY " + (noProxy ? "is set" : "is not set")
        + (isSet(System.getProperty("https.proxyHost")) ? "; JVM https.proxyHost is set" : "")
        + (isSet(System.getProperty("http.proxyHost")) ? "; JVM http.proxyHost is set" : "")
        + ". Values are never shown here because proxy URLs can contain credentials.";
    if (httpsProxy || httpProxy) {
      return check("proxy-env", "Corporate proxy", "ok", detail,
          "No action needed. If a host below still fails, check NO_PROXY covers internal hosts.");
    }
    return check("proxy-env", "Corporate proxy", "warning", detail,
        "No proxy is configured. If this machine sits behind a corporate proxy, set "
            + "HTTPS_PROXY (and HTTP_PROXY) for the platform process, or the JVM "
            + "https.proxyHost / http.proxyHost properties, and retry. If the network is "
            + "direct, no proxy is needed.");
  }

  // ------------------------------------------------------------ corporate CA

  private ObjectNode corporateCaCheck() {
    String extraCerts = env.apply("NODE_EXTRA_CA_CERTS");
    String trustStore = System.getProperty("javax.net.ssl.trustStore");
    String javaHome = System.getProperty("java.home", "");
    Path defaultCacerts = Path.of(javaHome, "lib", "security", "cacerts");
    String detail = "NODE_EXTRA_CA_CERTS "
        + (extraCerts == null ? "is not set"
            : (Files.exists(Path.of(extraCerts)) ? "points at an existing file" : "points at a missing file"))
        + "; truststore "
        + (trustStore == null ? "is the JVM default (" + defaultCacerts + (Files.exists(defaultCacerts) ? ", present" : ", missing") + ")"
            : "is configured (" + trustStore + ")")
        + ".";
    if (extraCerts != null && Files.exists(Path.of(extraCerts))) {
      return check("corporate-ca", "Corporate CA", "ok", detail,
          "No action needed. The extra CA bundle is present; TLS handshakes below confirm it is trusted.");
    }
    return check("corporate-ca", "Corporate CA", "warning", detail,
        "No additional CA bundle is configured. If the corporate network intercepts TLS "
            + "(the usual cause of SELF_SIGNED_CERT_IN_CHAIN), set NODE_EXTRA_CA_CERTS to the "
            + "corporate CA bundle file and restart. Never disable TLS verification to work "
            + "around it — the per-host TLS results below show whether the CA is trusted.");
  }

  // ------------------------------------------------------------ Playwright download

  private ObjectNode playwrightDownloadCheck() {
    String configured = env.apply("PLAYWRIGHT_BROWSERS_PATH");
    Path base = configured != null && !configured.isBlank()
        ? Path.of(configured)
        : Path.of(System.getProperty("user.home", ""), ".cache", "ms-playwright");
    List<String> found = new ArrayList<>();
    if (Files.isDirectory(base)) {
      try (var stream = Files.list(base)) {
        stream.filter(p -> p.getFileName().toString().startsWith("chromium-"))
            .forEach(p -> found.add(p.getFileName().toString()));
      } catch (Exception ignored) {
        // A list failure is reported as "not found" below; the check must not throw.
      }
    }
    if (!found.isEmpty()) {
      return check("playwright-download", "Playwright Chromium download",
          "ok", "Playwright browser cache at " + base + " contains: " + String.join(", ", found) + ".",
          "No action needed. Installed Chrome (see above) is still preferred where it exists.");
    }
    return check("playwright-download", "Playwright Chromium download",
        "warning", "No Chromium download found in the Playwright cache at " + base + ".",
        "Prefer an installed Chrome via BROWSER_EXECUTABLE_PATH / BROWSER_CHANNEL instead of "
            + "downloading Chromium — corporate proxies usually block the download. If a "
            + "download is really needed, run it with HTTPS_PROXY set; never bypass TLS "
            + "verification to fetch it.");
  }

  // ------------------------------------------------------------ reachability

  private List<ObjectNode> reachabilityChecks() {
    ExecutorService pool = Executors.newFixedThreadPool(REACHABILITY_HOSTS.size());
    try {
      List<Future<NetworkProbe.ProbeResult>> futures = new ArrayList<>();
      for (String host : REACHABILITY_HOSTS) {
        futures.add(pool.submit(() -> probe.probe(host)));
      }
      var rows = new ArrayList<ObjectNode>();
      for (int i = 0; i < REACHABILITY_HOSTS.size(); i++) {
        String host = REACHABILITY_HOSTS.get(i);
        NetworkProbe.ProbeResult result;
        try {
          result = futures.get(i).get(HOST_PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
          result = new NetworkProbe.ProbeResult(false, "", false, false, null,
              "timeout", "Probe did not finish within " + HOST_PROBE_TIMEOUT_SECONDS + "s", 0);
        }
        rows.add(reachabilityCheck(host, result));
      }
      return rows;
    } finally {
      pool.shutdownNow();
    }
  }

  private ObjectNode reachabilityCheck(String host, NetworkProbe.ProbeResult result) {
    String id = "reachability-" + host;
    String label = "Reachability: " + host;
    if (result.httpStatus() != null) {
      return check(id, label, "ok",
          host + " answered HTTP " + result.httpStatus() + " in " + result.durationMs() + "ms"
              + (result.resolvedAddress().isBlank() ? "" : " (" + result.resolvedAddress() + ")")
              + ". Any HTTP response proves the host is reachable; the status itself is the provider's answer, not an error.",
          "No action needed.");
    }
    String stage = result.failureStage() == null ? "unknown" : result.failureStage();
    String detail = host + " failed at the " + stage + " stage"
        + (result.resolvedAddress().isBlank() ? "" : " (resolved to " + result.resolvedAddress() + ")")
        + (result.failureDetail().isBlank() ? "" : ": " + result.failureDetail());
    String remediation = switch (stage) {
      case "dns" -> "DNS did not resolve " + host + ". Check the machine's DNS / VPN: the host must resolve before anything else can work.";
      case "tcp" -> "TCP connect to " + host + ":443 failed. The corporate firewall or proxy is blocking the connection — ask for " + host + " to be allowlisted, or set HTTPS_PROXY.";
      case "tls" -> "The TLS handshake with " + host + " failed — usually the corporate CA is not trusted here. Set NODE_EXTRA_CA_CERTS to the corporate CA bundle and restart. Never disable TLS verification.";
      case "http" -> "TLS worked but the HTTPS request to " + host + " failed. Check the proxy (HTTPS_PROXY) and whether the proxy allowlists " + host + ".";
      default -> "The probe did not finish. Check DNS, VPN, and proxy settings, then run diagnostics again.";
    };
    return check(id, label, "error", detail, remediation);
  }

  // ------------------------------------------------------------ helpers

  private static ObjectNode check(String id, String label, String status, String detail,
      String remediation) {
    ObjectNode row = JSON.createObjectNode();
    row.put("id", id);
    row.put("label", label);
    row.put("status", status);
    row.put("detail", detail);
    row.put("remediation", remediation);
    return row;
  }

  private static boolean isSet(String value) {
    return value != null && !value.isBlank();
  }
}
