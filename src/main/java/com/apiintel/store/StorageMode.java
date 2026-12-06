package com.apiintel.store;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Deployment storage selection. The switch is read once at startup and requires a
 * restart or rollout to change. SQLite is the unconfigured local default; invalid
 * values fail startup. MongoDB is a recognized value reserved for the multi-replica
 * deployment profile: until the Mongo persistence adapters land, selecting it fails
 * startup with an explicit message rather than silently mixing storage backends.
 */
@Service
public class StorageMode {
  private final String mode;

  public StorageMode(@Value("${APP_STORAGE:sqlite}") String mode) {
    String normalized = mode == null ? "" : mode.strip().toLowerCase(java.util.Locale.ROOT);
    if (normalized.isEmpty()) normalized = "sqlite";
    if (!normalized.equals("sqlite") && !normalized.equals("mongo")) {
      throw new IllegalStateException(
          "Invalid APP_STORAGE value '" + mode + "'. Use 'sqlite' or 'mongo'. The application cannot start with an ambiguous storage backend.");
    }
    if (normalized.equals("mongo")) {
      throw new IllegalStateException(
          "APP_STORAGE=mongo is recognized but the MongoDB persistence adapters are not part of this build yet. "
              + "Use APP_STORAGE=sqlite (the single-instance default) until the Mongo profile ships; data migration is a separate documented procedure.");
    }
    this.mode = normalized;
  }

  public String mode() {
    return mode;
  }

  public boolean sqlite() {
    return mode.equals("sqlite");
  }
}
