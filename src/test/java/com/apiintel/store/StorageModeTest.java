package com.apiintel.store;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class StorageModeTest {

  @Test
  void sqliteIsTheUnconfiguredDefault() {
    assertEquals("sqlite", new StorageMode("").mode());
    assertEquals("sqlite", new StorageMode("sqlite").mode());
    assertEquals("sqlite", new StorageMode(" SQLITE ").mode());
    assertTrue(new StorageMode("sqlite").sqlite());
  }

  @Test
  void invalidValuesFailStartup() {
    var failure = assertThrows(IllegalStateException.class, () -> new StorageMode("postgres"));
    assertTrue(failure.getMessage().contains("APP_STORAGE"));
    assertThrows(IllegalStateException.class, () -> new StorageMode("sqlite,mongo"));
  }

  @Test
  void mongoIsRecognizedButExplicitlyUnsupportedUntilAdaptersShip() {
    var failure = assertThrows(IllegalStateException.class, () -> new StorageMode("mongo"));
    assertTrue(failure.getMessage().contains("not part of this build"),
        "mongo must fail loudly rather than silently fall back to sqlite");
  }
}
