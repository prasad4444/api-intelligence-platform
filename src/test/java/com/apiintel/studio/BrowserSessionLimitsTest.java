package com.apiintel.studio;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

/** D8: studio/discovery/browser caps fail with 429 and release cleanly. */
class BrowserSessionLimitsTest {

  @Test
  void studioSessionsCappedPerUser() {
    var limits = BrowserSessionLimits.single();
    limits.acquireStudio("alice");
    var over = assertThrows(ResponseStatusException.class, () -> limits.acquireStudio("alice"));
    assertEquals(429, over.getStatusCode().value());
    assertTrue(over.getReason().contains("studio sessions"));
    // Another user is unaffected.
    assertDoesNotThrow(() -> limits.acquireStudio("bob"));
    // Releasing frees the slot.
    limits.releaseStudio("alice");
    assertDoesNotThrow(() -> limits.acquireStudio("alice"));
  }

  @Test
  void discoverySessionsCappedPerUser() {
    var limits = BrowserSessionLimits.single();
    limits.acquireDiscovery("alice");
    assertThrows(ResponseStatusException.class, () -> limits.acquireDiscovery("alice"));
    limits.releaseDiscovery("alice");
    assertDoesNotThrow(() -> limits.acquireDiscovery("alice"));
  }

  @Test
  void browsersCappedInTotalAndPerUser() {
    var limits = new BrowserSessionLimits(2, 2, 2, 1, 30);
    limits.acquireBrowser("alice");
    // Per-user cap (1) blocks alice's second browser even though the
    // total cap (2) still has room.
    assertThrows(ResponseStatusException.class, () -> limits.acquireBrowser("alice"));
    limits.acquireBrowser("bob");
    // Total cap (2) is now reached.
    assertThrows(ResponseStatusException.class, () -> limits.acquireBrowser("carol"));
    limits.releaseBrowser("alice");
    assertDoesNotThrow(() -> limits.acquireBrowser("carol"));
  }

  @Test
  void failedAcquireDoesNotLeakASlot() {
    var limits = BrowserSessionLimits.single();
    limits.acquireBrowser("alice");
    assertThrows(ResponseStatusException.class, () -> limits.acquireBrowser("alice"));
    // The failed acquire released its tentative slot: after alice
    // releases, exactly one slot is free again.
    limits.releaseBrowser("alice");
    assertEquals(0, limits.browsersTotal());
    assertDoesNotThrow(() -> limits.acquireBrowser("bob"));
  }

  @Test
  void releaseIsIdempotentAndNeverGoesNegative() {
    var limits = BrowserSessionLimits.single();
    limits.releaseStudio("nobody");
    limits.releaseBrowser("nobody");
    assertEquals(0, limits.studioCount("nobody"));
    assertEquals(0, limits.browsersTotal());
  }

  @Test
  void defaultsAreDocumented() {
    assertEquals(2, BrowserSessionLimits.DEFAULT_MAX_STUDIO_PER_USER);
    assertEquals(2, BrowserSessionLimits.DEFAULT_MAX_DISCOVERY_PER_USER);
    assertEquals(4, BrowserSessionLimits.DEFAULT_MAX_BROWSERS_TOTAL);
    assertEquals(2, BrowserSessionLimits.DEFAULT_MAX_BROWSERS_PER_USER);
    assertEquals(30, BrowserSessionLimits.DEFAULT_STUDIO_IDLE_MINUTES);
  }
}
