package com.apiintel.diagnostics;

import static org.junit.jupiter.api.Assertions.*;

import com.apiintel.config.BrowserLaunchSettings;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * NetworkDiagnosticsService tests with a fake probe and a fake environment,
 * so no socket is ever opened and no real PATH / proxy / CA state leaks in.
 */
class NetworkDiagnosticsServiceTest {

  @TempDir
  Path temp;

  private static NetworkProbe.ProbeResult ok(String host) {
    return new NetworkProbe.ProbeResult(true, "93.184.216.34", true, true, 200, "", "", 12);
  }

  private static NetworkProbe.ProbeResult failed(String stage, String detail) {
    boolean dnsOk = !"dns".equals(stage);
    boolean tcpOk = "tls".equals(stage) || "http".equals(stage);
    boolean tlsOk = "http".equals(stage);
    return new NetworkProbe.ProbeResult(dnsOk, "", tcpOk, tlsOk, null, stage, detail, 5);
  }

  private NetworkDiagnosticsService service(Map<String, String> env, NetworkProbe probe) {
    return new NetworkDiagnosticsService(
        new BrowserLaunchSettings("", "", "", ""), probe, env::get);
  }

  /** Service with no well-known install locations, so "browser missing" tests are hermetic. */
  private NetworkDiagnosticsService serviceNoWellKnown(Map<String, String> env, NetworkProbe probe) {
    return new NetworkDiagnosticsService(
        new BrowserLaunchSettings("", "", "", ""), probe, env::get) {
      @Override
      List<String> wellKnownBrowserLocations() {
        return List.of();
      }
    };
  }

  private static ObjectNode check(ObjectNode report, String id) {
    for (var row : report.path("checks")) {
      if (id.equals(row.path("id").asText())) return (ObjectNode) row;
    }
    fail("missing check " + id);
    return null;
  }

  @Test
  void reportHasAllChecksAndSummaryCounts() {
    var env = new HashMap<String, String>();
    env.put("PATH", temp.toString());
    env.put("PLAYWRIGHT_BROWSERS_PATH", temp.resolve("ms-playwright").toString());
    var report = serviceNoWellKnown(env, NetworkDiagnosticsServiceTest::ok).report();
    assertFalse(report.path("generatedAt").asText().isBlank());
    assertEquals(7, report.path("checks").size());
    assertEquals(3, report.path("summary").path("ok").asInt());
    assertEquals(3, report.path("summary").path("warning").asInt());
    assertEquals(1, report.path("summary").path("error").asInt());
    for (String host : NetworkDiagnosticsService.REACHABILITY_HOSTS) {
      assertEquals("ok", check(report, "reachability-" + host).path("status").asText());
    }
  }

  @Test
  void installedBrowserFoundOnPath() throws Exception {
    Path browser = temp.resolve("google-chrome");
    Files.createFile(browser);
    assertTrue(browser.toFile().setExecutable(true));
    var env = Map.of("PATH", temp.toString());
    ObjectNode row = check(service(env, NetworkDiagnosticsServiceTest::ok).report(), "installed-browser");
    assertEquals("ok", row.path("status").asText());
    assertTrue(row.path("detail").asText().contains(browser.toString()));
  }

  @Test
  void installedBrowserMissingReportsErrorWithRemediation() {
    var env = Map.of("PATH", temp.toString());
    ObjectNode row = check(serviceNoWellKnown(env, NetworkDiagnosticsServiceTest::ok).report(), "installed-browser");
    assertEquals("error", row.path("status").asText());
    assertTrue(row.path("remediation").asText().contains("BROWSER_EXECUTABLE_PATH"));
  }

  @Test
  void configuredBrowserExecutableMustExist() throws Exception {
    Path browser = temp.resolve("chrome");
    Files.createFile(browser);
    assertTrue(browser.toFile().setExecutable(true));
    var env = new HashMap<String, String>();
    var service = new NetworkDiagnosticsService(
        new BrowserLaunchSettings(browser.toString(), "", "", ""),
        NetworkDiagnosticsServiceTest::ok, env::get);
    assertEquals("ok", check(service.report(), "installed-browser").path("status").asText());

    var missing = new NetworkDiagnosticsService(
        new BrowserLaunchSettings(temp.resolve("nope").toString(), "", "", ""),
        NetworkDiagnosticsServiceTest::ok, env::get);
    ObjectNode row = check(missing.report(), "installed-browser");
    assertEquals("error", row.path("status").asText());
    assertTrue(row.path("detail").asText().contains("not found"));
  }

  @Test
  void proxyPresentIsOkAndValuesAreNeverShown() {
    // The value deliberately looks like it embeds credentials: it must never appear in output.
    var env = Map.of("HTTPS_PROXY", "http://user:s3cret@proxy.example.com:8080", "PATH", temp.toString());
    var report = service(env, NetworkDiagnosticsServiceTest::ok).report();
    ObjectNode row = check(report, "proxy-env");
    assertEquals("ok", row.path("status").asText());
    assertFalse(report.toString().contains("s3cret"), "proxy value leaked into the report");
    assertFalse(report.toString().contains("proxy.example.com"), "proxy value leaked into the report");
  }

  @Test
  void proxyAbsentIsWarningNotError() {
    var env = Map.of("PATH", temp.toString());
    ObjectNode row = check(service(env, NetworkDiagnosticsServiceTest::ok).report(), "proxy-env");
    assertEquals("warning", row.path("status").asText());
    assertTrue(row.path("remediation").asText().contains("HTTPS_PROXY"));
  }

  @Test
  void corporateCaConfiguredIsOkOtherwiseWarning() throws Exception {
    Path ca = temp.resolve("corp-ca.pem");
    Files.writeString(ca, "fake-ca");
    var withCa = Map.of("NODE_EXTRA_CA_CERTS", ca.toString(), "PATH", temp.toString());
    ObjectNode okRow = check(service(withCa, NetworkDiagnosticsServiceTest::ok).report(), "corporate-ca");
    assertEquals("ok", okRow.path("status").asText());

    var withoutCa = Map.of("PATH", temp.toString());
    ObjectNode warnRow = check(service(withoutCa, NetworkDiagnosticsServiceTest::ok).report(), "corporate-ca");
    assertEquals("warning", warnRow.path("status").asText());
    assertTrue(warnRow.path("remediation").asText().contains("NODE_EXTRA_CA_CERTS"));
    assertTrue(warnRow.path("remediation").asText().contains("Never disable TLS verification"));
  }

  @Test
  void playwrightCacheFoundIsOkOtherwiseWarning() throws Exception {
    Path cache = temp.resolve("ms-playwright");
    Files.createDirectories(cache.resolve("chromium-1148"));
    var env = Map.of("PLAYWRIGHT_BROWSERS_PATH", cache.toString(), "PATH", temp.toString());
    ObjectNode okRow = check(service(env, NetworkDiagnosticsServiceTest::ok).report(), "playwright-download");
    assertEquals("ok", okRow.path("status").asText());
    assertTrue(okRow.path("detail").asText().contains("chromium-1148"));

    var missing = Map.of("PLAYWRIGHT_BROWSERS_PATH", temp.resolve("empty").toString(), "PATH", temp.toString());
    ObjectNode warnRow = check(service(missing, NetworkDiagnosticsServiceTest::ok).report(), "playwright-download");
    assertEquals("warning", warnRow.path("status").asText());
    assertTrue(warnRow.path("remediation").asText().contains("BROWSER_EXECUTABLE_PATH"));
  }

  @Test
  void reachabilityFailureNamesTheStageAndRemediation() {
    NetworkProbe probe = host -> switch (host) {
      case "api.atlassian.com" -> failed("dns", "UnknownHostException: api.atlassian.com");
      case "api.github.com" -> failed("tls", "SSLHandshakeException: PKIX path building failed");
      default -> ok(host);
    };
    var report = serviceNoWellKnown(Map.of("PATH", temp.toString()), probe).report();
    ObjectNode dns = check(report, "reachability-api.atlassian.com");
    assertEquals("error", dns.path("status").asText());
    assertTrue(dns.path("detail").asText().contains("dns"));
    assertTrue(dns.path("remediation").asText().contains("DNS"));
    ObjectNode tls = check(report, "reachability-api.github.com");
    assertEquals("error", tls.path("status").asText());
    assertTrue(tls.path("remediation").asText().contains("NODE_EXTRA_CA_CERTS"));
    assertTrue(tls.path("remediation").asText().contains("Never disable TLS verification"));
    assertEquals(3, report.path("summary").path("error").asInt());
  }

  @Test
  void reachabilityHostsAreExactlyTheThreeProviders() {
    assertEquals(List.of("api.atlassian.com", "api.github.com", "graph.microsoft.com"),
        NetworkDiagnosticsService.REACHABILITY_HOSTS);
  }
}
