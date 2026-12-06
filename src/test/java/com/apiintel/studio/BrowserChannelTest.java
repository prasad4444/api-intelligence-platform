package com.apiintel.studio;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** D16: Edge is a named, tested channel alongside Chrome; unknown channels fail fast. */
class BrowserChannelTest {

  @Test
  void chromeAndEdgeAreNamedChannels() {
    assertEquals(BrowserChannel.CHROME, BrowserChannel.fromConfig("chrome"));
    assertEquals(BrowserChannel.MSEDGE, BrowserChannel.fromConfig("msedge"));
    assertEquals(BrowserChannel.CHROMIUM, BrowserChannel.fromConfig("chromium"));
    assertEquals("chrome", BrowserChannel.CHROME.playwrightChannel());
    assertEquals("msedge", BrowserChannel.MSEDGE.playwrightChannel());
    assertEquals("Microsoft Edge", BrowserChannel.MSEDGE.displayName());
  }

  @Test
  void edgeAliasAndCaseAreAccepted() {
    assertEquals(BrowserChannel.MSEDGE, BrowserChannel.fromConfig("edge"));
    assertEquals(BrowserChannel.CHROME, BrowserChannel.fromConfig("  CHROME "));
  }

  @Test
  void blankChannelMeansPlaywrightDefault() {
    assertNull(BrowserChannel.fromConfig(null));
    assertNull(BrowserChannel.fromConfig(""));
    assertNull(BrowserChannel.fromConfig("   "));
  }

  @Test
  void unknownChannelFailsFastWithSupportedList() {
    var error = assertThrows(IllegalArgumentException.class,
        () -> BrowserChannel.fromConfig("firefox"));
    assertTrue(error.getMessage().contains("chrome"));
    assertTrue(error.getMessage().contains("msedge"));
    assertTrue(error.getMessage().contains("chromium"));
  }

  @Test
  void supportedNamesListsAllChannels() {
    assertEquals(java.util.List.of("chrome", "msedge", "chromium"), BrowserChannel.supportedNames());
  }

  @Test
  void discoveryNeverThrowsWithEmptyEnvironment() {
    assertDoesNotThrow(() -> BrowserChannel.discover(Map.of()));
  }

  @Test
  void versionProbeRunsTheBinary(@TempDir Path dir) throws Exception {
    boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
    Path fake = dir.resolve(windows ? "fake-chrome.cmd" : "fake-chrome");
    Files.writeString(fake, windows
        ? "@echo Google Chrome 131.0.6778.33\r\n"
        : "#!/bin/sh\necho \"Google Chrome 131.0.6778.33\"\n");
    fake.toFile().setExecutable(true);
    var version = BrowserChannel.probeVersion(fake);
    assertTrue(version.isPresent());
    assertTrue(version.get().contains("Google Chrome 131"));
  }

  @Test
  void versionProbeIsEmptyForMissingBinary() {
    assertTrue(BrowserChannel.probeVersion(Path.of("/definitely/not/a/browser")).isEmpty());
  }
}
