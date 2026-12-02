package com.apiintel.studio;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Installed browsers the platform can launch through Playwright (D16, §10/§16).
 *
 * <p>Playwright's {@code channel} option launches an installed browser
 * instead of the Playwright-downloaded Chromium. Until this chunk only
 * {@code chrome} was named anywhere; {@code msedge} worked only by
 * accident of Playwright's generic channel support and was undocumented
 * and untested. Both channels are now first-class, plus {@code chromium}
 * for a system Chromium, and an unknown channel fails fast with the
 * supported list instead of a raw Playwright error.
 *
 * <p>Auto-discovery ({@link #discover}) only looks for the well-known
 * install paths below on the local filesystem. It never downloads
 * anything, never contacts the network, and never disables TLS
 * verification or any browser security control. Where enterprise policy
 * forbids even that filesystem probe, set an explicit
 * {@code BROWSER_EXECUTABLE_PATH} / {@code BROWSER_CHANNEL} instead —
 * discovery is a convenience, never a requirement.
 */
public enum BrowserChannel {

  CHROME("chrome", "Google Chrome"),
  MSEDGE("msedge", "Microsoft Edge"),
  CHROMIUM("chromium", "Chromium");

  private final String playwrightChannel;
  private final String displayName;

  BrowserChannel(String playwrightChannel, String displayName) {
    this.playwrightChannel = playwrightChannel;
    this.displayName = displayName;
  }

  /** The string Playwright expects in {@code LaunchOptions.setChannel}. */
  public String playwrightChannel() {
    return playwrightChannel;
  }

  public String displayName() {
    return displayName;
  }

  /** All supported channel names, for error messages and the diagnostics endpoint. */
  public static List<String> supportedNames() {
    var names = new ArrayList<String>();
    for (BrowserChannel c : values()) names.add(c.playwrightChannel);
    return List.copyOf(names);
  }

  /**
   * Parses a configured channel name. Blank means "no channel configured"
   * (Playwright default). {@code edge} is accepted as an alias for
   * {@code msedge}. Anything else fails fast naming the supported channels.
   */
  public static BrowserChannel fromConfig(String value) {
    if (value == null || value.isBlank()) return null;
    String normalized = value.trim().toLowerCase(Locale.ROOT);
    if ("edge".equals(normalized)) normalized = "msedge";
    for (BrowserChannel c : values()) {
      if (c.playwrightChannel.equals(normalized)) return c;
    }
    throw new IllegalArgumentException(
        "Unsupported browser channel '" + value.trim() + "'. Supported channels: "
            + String.join(", ", supportedNames())
            + " (BROWSER_CHANNEL / platform.browser.channel).");
  }

  /** One installed browser found by auto-discovery. */
  public record DiscoveredBrowser(BrowserChannel channel, Path executablePath, Optional<String> version) {}

  /**
   * Auto-discovers supported installed browsers from their well-known
   * install paths. Reads the filesystem only; never downloads, never
   * touches the network. The {@code env} map supplies
   * {@code PROGRAMFILES}, {@code PROGRAMFILES(X86)},
   * {@code LOCALAPPDATA} and {@code HOME} (Windows/macOS/Linux
   * locations differ); callers normally pass {@link System#getenv()}.
   */
  public static List<DiscoveredBrowser> discover(Map<String, String> env) {
    var found = new ArrayList<DiscoveredBrowser>();
    String programFiles = env.getOrDefault("PROGRAMFILES", "C:\\Program Files");
    String programFilesX86 = env.getOrDefault("PROGRAMFILES(X86)", "C:\\Program Files (x86)");
    String localAppData = env.getOrDefault("LOCALAPPDATA", "");
    String home = env.getOrDefault("HOME", "");
    Map<BrowserChannel, List<String>> candidates = new LinkedHashMap<>();
    candidates.put(CHROME, List.of(
        programFiles + "\\Google\\Chrome\\Application\\chrome.exe",
        programFilesX86 + "\\Google\\Chrome\\Application\\chrome.exe",
        localAppData.isBlank() ? "" : localAppData + "\\Google\\Chrome\\Application\\chrome.exe",
        "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
        "/usr/bin/google-chrome",
        "/usr/bin/google-chrome-stable",
        "/opt/google/chrome/chrome"));
    candidates.put(MSEDGE, List.of(
        programFiles + "\\Microsoft\\Edge\\Application\\msedge.exe",
        programFilesX86 + "\\Microsoft\\Edge\\Application\\msedge.exe",
        localAppData.isBlank() ? "" : localAppData + "\\Microsoft\\Edge\\Application\\msedge.exe",
        "/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge",
        "/usr/bin/microsoft-edge",
        "/usr/bin/microsoft-edge-stable",
        "/opt/microsoft/msedge/msedge"));
    candidates.put(CHROMIUM, List.of(
        "/usr/bin/chromium",
        "/usr/bin/chromium-browser",
        "/Applications/Chromium.app/Contents/MacOS/Chromium",
        home.isBlank() ? "" : home + "/.cache/ms-playwright/chromium/chrome-linux/chrome"));
    for (var entry : candidates.entrySet()) {
      for (String candidate : entry.getValue()) {
        if (candidate.isBlank()) continue;
        Path path = Path.of(candidate);
        if (Files.isRegularFile(path)) {
          found.add(new DiscoveredBrowser(entry.getKey(), path, probeVersion(path)));
          break;
        }
      }
    }
    return List.copyOf(found);
  }

  /** Auto-discovery against the process environment. */
  public static List<DiscoveredBrowser> discover() {
    return discover(System.getenv());
  }

  /**
   * Best-effort version probe: runs the binary with {@code --version}
   * (no browsing, no network) with a 10-second timeout. Empty when the
   * binary cannot be executed — a missing version never fails discovery.
   */
  public static Optional<String> probeVersion(Path executable) {
    try {
      var process = new ProcessBuilder(executable.toString(), "--version")
          .redirectErrorStream(true)
          .start();
      boolean finished = process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
      if (!finished) {
        process.destroyForcibly();
        return Optional.empty();
      }
      String out = new String(process.getInputStream().readAllBytes(),
          java.nio.charset.StandardCharsets.UTF_8).trim();
      if (out.isBlank()) return Optional.empty();
      return Optional.of(out.split("\\R", 2)[0]);
    } catch (Exception ignored) {
      return Optional.empty();
    }
  }
}
