package com.apiintel.studio;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Concurrency bounds for browser-backed work (D8, §15).
 *
 * <p>Before this chunk the studio used an unbounded cached thread pool,
 * discovery and studio sessions had no in-flight guard, and a second
 * concurrent chat send orphaned the first stream's cancel. This class is
 * the single place that bounds all three:
 *
 * <ul>
 *   <li>studio sessions per user (default 2) — a headed browser each;</li>
 *   <li>discovery sessions per user (default 2) — a headless browser each;</li>
 *   <li>browsers total (default 4) and per user (default 2) — the hard
 *       resource cap, shared by studio, discovery, replay and UI-operation
 *       runs;</li>
 *   <li>studio idle time (default 30 minutes) — sessions with no live
 *       browser handle older than this are reaped (see
 *       {@link StudioService#reapStaleSessions}).</li>
 * </ul>
 *
 * <p>Counters are in-memory and per-process: a restart drops them, which
 * is the safe direction (a restarted process holds no browsers, so no
 * slot is leaked). Callers must release in a {@code finally} block.
 * Over-limit attempts fail with 429 and a message that says which limit
 * was hit — they are never silently queued, because a queued browser
 * launch would hold a headed window the user cannot see.
 */
@Component
public class BrowserSessionLimits {

  public static final int DEFAULT_MAX_STUDIO_PER_USER = 2;
  public static final int DEFAULT_MAX_DISCOVERY_PER_USER = 2;
  public static final int DEFAULT_MAX_BROWSERS_TOTAL = 4;
  public static final int DEFAULT_MAX_BROWSERS_PER_USER = 2;
  public static final int DEFAULT_STUDIO_IDLE_MINUTES = 30;

  private final int maxStudioPerUser;
  private final int maxDiscoveryPerUser;
  private final int maxBrowsersTotal;
  private final int maxBrowsersPerUser;
  private final int studioIdleMinutes;

  private final Map<String, AtomicInteger> studioSessions = new ConcurrentHashMap<>();
  private final Map<String, AtomicInteger> discoverySessions = new ConcurrentHashMap<>();
  private final Map<String, AtomicInteger> browsersPerUser = new ConcurrentHashMap<>();
  private final AtomicInteger browsersTotal = new AtomicInteger();

  public BrowserSessionLimits(
      @Value("${platform.browser.max-studio-sessions-per-user:2}") int maxStudioPerUser,
      @Value("${platform.browser.max-discovery-sessions-per-user:2}") int maxDiscoveryPerUser,
      @Value("${platform.browser.max-browsers:4}") int maxBrowsersTotal,
      @Value("${platform.browser.max-browsers-per-user:2}") int maxBrowsersPerUser,
      @Value("${platform.browser.studio-idle-minutes:30}") int studioIdleMinutes) {
    this.maxStudioPerUser = maxStudioPerUser;
    this.maxDiscoveryPerUser = maxDiscoveryPerUser;
    this.maxBrowsersTotal = maxBrowsersTotal;
    this.maxBrowsersPerUser = maxBrowsersPerUser;
    this.studioIdleMinutes = studioIdleMinutes;
  }

  /** Defaults, for tests and for services constructed outside Spring. */
  public static BrowserSessionLimits defaults() {
    return new BrowserSessionLimits(
        DEFAULT_MAX_STUDIO_PER_USER, DEFAULT_MAX_DISCOVERY_PER_USER,
        DEFAULT_MAX_BROWSERS_TOTAL, DEFAULT_MAX_BROWSERS_PER_USER,
        DEFAULT_STUDIO_IDLE_MINUTES);
  }

  /** Small limits for tests (1 studio / 1 discovery / 1 browser per user, 1 total). */
  public static BrowserSessionLimits single() {
    return new BrowserSessionLimits(1, 1, 1, 1, 30);
  }

  public int maxStudioPerUser() { return maxStudioPerUser; }
  public int maxDiscoveryPerUser() { return maxDiscoveryPerUser; }
  public int maxBrowsersTotal() { return maxBrowsersTotal; }
  public int maxBrowsersPerUser() { return maxBrowsersPerUser; }
  public int studioIdleMinutes() { return studioIdleMinutes; }

  public int studioCount(String username) {
    return count(studioSessions, username);
  }

  public int discoveryCount(String username) {
    return count(discoverySessions, username);
  }

  public int browserCount(String username) {
    return count(browsersPerUser, username);
  }

  public int browsersTotal() {
    return browsersTotal.get();
  }

  public void acquireStudio(String username) {
    int held = studioSessions.computeIfAbsent(username, k -> new AtomicInteger()).incrementAndGet();
    if (held > maxStudioPerUser) {
      studioSessions.get(username).decrementAndGet();
      throw tooMany("studio sessions", username, held - 1, maxStudioPerUser,
          "Close a studio session first (Connection Studio → Cancel).");
    }
  }

  public void releaseStudio(String username) {
    decrement(studioSessions, username);
  }

  public void acquireDiscovery(String username) {
    int held = discoverySessions.computeIfAbsent(username, k -> new AtomicInteger()).incrementAndGet();
    if (held > maxDiscoveryPerUser) {
      discoverySessions.get(username).decrementAndGet();
      throw tooMany("discovery sessions", username, held - 1, maxDiscoveryPerUser,
          "Cancel a running discovery session first.");
    }
  }

  public void releaseDiscovery(String username) {
    decrement(discoverySessions, username);
  }

  /**
   * Acquires one browser slot (total cap checked first, then per-user).
   * The caller must pair this with {@link #releaseBrowser} in a finally
   * block — a leaked slot blocks later launches until restart.
   */
  public void acquireBrowser(String username) {
    int total = browsersTotal.incrementAndGet();
    if (total > maxBrowsersTotal) {
      browsersTotal.decrementAndGet();
      throw tooMany("browsers", username, total - 1, maxBrowsersTotal,
          "Close a studio session or wait for a running discovery/replay to finish.");
    }
    int perUser = browsersPerUser.computeIfAbsent(username, k -> new AtomicInteger()).incrementAndGet();
    if (perUser > maxBrowsersPerUser) {
      browsersPerUser.get(username).decrementAndGet();
      browsersTotal.decrementAndGet();
      throw tooMany("browsers", username, perUser - 1, maxBrowsersPerUser,
          "Close one of your studio sessions first.");
    }
  }

  public void releaseBrowser(String username) {
    decrement(browsersPerUser, username);
    browsersTotal.updateAndGet(v -> Math.max(0, v - 1));
  }

  private static int count(Map<String, AtomicInteger> counts, String username) {
    var held = counts.get(username);
    return held == null ? 0 : held.get();
  }

  private static void decrement(Map<String, AtomicInteger> counts, String username) {
    var held = counts.get(username);
    if (held != null) held.updateAndGet(v -> Math.max(0, v - 1));
  }

  private static ResponseStatusException tooMany(
      String what, String username, int held, int max, String remedy) {
    return new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
        "Too many concurrent " + what + " for " + username
            + " (" + held + " running, limit " + max + "). " + remedy);
  }
}
