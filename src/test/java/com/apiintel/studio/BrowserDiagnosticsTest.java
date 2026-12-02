package com.apiintel.studio;

import static org.junit.jupiter.api.Assertions.*;

import com.apiintel.config.BrowserLaunchSettings;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * §10: every detectable launch-failure cause classifies to its code with
 * an actionable remediation — and never suggests disabling TLS.
 */
class BrowserDiagnosticsTest {

  private static BrowserLaunchSettings settings(String channel, String executablePath) {
    return new BrowserLaunchSettings(executablePath, channel, "", "");
  }

  @Test
  void corporateCertificateFromSelfSignedChain() {
    var diagnosis = BrowserDiagnostics.classify(
        new IllegalStateException("SELF_SIGNED_CERT_IN_CHAIN: self-signed certificate in certificate chain"),
        settings("chrome", null));
    assertEquals(BrowserDiagnostics.Code.CORPORATE_CERTIFICATE, diagnosis.code());
    assertTrue(diagnosis.remediation().contains("BROWSER_CHANNEL=chrome"));
    // The remediation must never suggest disabling TLS verification.
    assertTrue(diagnosis.remediation().contains("Do not disable TLS verification"));
    assertFalse(diagnosis.remediation().contains("ignoreHTTPSErrors(true)"));
  }

  @Test
  void corporateProxyFromDownloadFailure() {
    var diagnosis = BrowserDiagnostics.classify(
        new IllegalStateException("Failed to install browsers: download failure"),
        settings(null, null));
    assertEquals(BrowserDiagnostics.Code.CORPORATE_PROXY, diagnosis.code());
    assertTrue(diagnosis.remediation().contains("BROWSER_EXECUTABLE_PATH"));
  }

  @Test
  void configuredExecutableMissingIsExecutableUnavailable() {
    var diagnosis = BrowserDiagnostics.classify(
        new IllegalStateException("Executable doesn't exist: C:\\chrome\\chrome.exe"),
        settings(null, "C:\\chrome\\chrome.exe"));
    assertEquals(BrowserDiagnostics.Code.EXECUTABLE_UNAVAILABLE, diagnosis.code());
    assertTrue(diagnosis.remediation().contains("C:\\chrome\\chrome.exe"));
  }

  @Test
  void unconfiguredMissingBrowserIsNotInstalled() {
    var diagnosis = BrowserDiagnostics.classify(
        new IllegalStateException("Executable doesn't exist"),
        settings(null, null));
    assertEquals(BrowserDiagnostics.Code.NOT_INSTALLED, diagnosis.code());
  }

  @Test
  void channelMissingIsExecutableUnavailable() {
    var diagnosis = BrowserDiagnostics.classify(
        new IllegalStateException("browser not found for channel msedge"),
        settings("msedge", null));
    assertEquals(BrowserDiagnostics.Code.EXECUTABLE_UNAVAILABLE, diagnosis.code());
  }

  @Test
  void versionIncompatibility() {
    var diagnosis = BrowserDiagnostics.classify(
        new IllegalStateException("browser version mismatch: requires Chrome 130, found 120"),
        settings("chrome", null));
    assertEquals(BrowserDiagnostics.Code.VERSION_INCOMPATIBILITY, diagnosis.code());
  }

  @Test
  void automationDisabledByPolicy() {
    var diagnosis = BrowserDiagnostics.classify(
        new IllegalStateException("browser automation disabled by policy"),
        settings("chrome", null));
    assertEquals(BrowserDiagnostics.Code.AUTOMATION_DISABLED_BY_POLICY, diagnosis.code());
    assertTrue(diagnosis.remediation().contains("administrator"));
  }

  @Test
  void missingDesktop() {
    var diagnosis = BrowserDiagnostics.classify(
        new IllegalStateException("cannot open display: :0"),
        settings("chrome", null));
    assertEquals(BrowserDiagnostics.Code.MISSING_GRAPHICAL_DESKTOP, diagnosis.code());
    assertTrue(diagnosis.remediation().contains("BROWSER_HEADLESS=true"));
  }

  @Test
  void driverInitFailure() {
    var diagnosis = BrowserDiagnostics.classify(
        new IllegalStateException("Failed to launch: driver could not start"),
        settings(null, null));
    assertEquals(BrowserDiagnostics.Code.DRIVER_INIT_FAILURE, diagnosis.code());
  }

  @Test
  void processFailure() {
    var diagnosis = BrowserDiagnostics.classify(
        new IllegalStateException("browser process exited with code 1"),
        settings(null, null));
    assertEquals(BrowserDiagnostics.Code.PROCESS_FAILURE, diagnosis.code());
    assertTrue(diagnosis.remediation().contains("--no-sandbox"));
  }

  @Test
  void unknownFailureStaysUnknownWithRemediation() {
    var diagnosis = BrowserDiagnostics.classify(
        new IllegalStateException("something completely unexpected happened"),
        settings(null, null));
    assertEquals(BrowserDiagnostics.Code.UNKNOWN, diagnosis.code());
    assertTrue(diagnosis.remediation().contains("/api/studio/browser/diagnostics"));
  }

  @Test
  void classifyTextWorksForEndpointInput() {
    var diagnosis = BrowserDiagnostics.classifyText("self-signed certificate in certificate chain");
    assertEquals(BrowserDiagnostics.Code.CORPORATE_CERTIFICATE, diagnosis.code());
  }

  @Test
  void displayProblemOnLinuxWithoutDisplay() {
    org.junit.jupiter.api.Assumptions.assumeTrue(
        System.getProperty("os.name", "").toLowerCase().contains("linux"));
    String problem = BrowserDiagnostics.displayProblem(settings(null, null), Map.of());
    assertNotNull(problem);
    assertTrue(problem.contains("DISPLAY"));
  }

  @Test
  void headlessForcedHasNoDisplayProblem() {
    assertNull(BrowserDiagnostics.displayProblem(
        new BrowserLaunchSettings("", "", "", "true"), Map.of()));
  }
}
