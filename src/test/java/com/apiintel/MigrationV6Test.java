package com.apiintel;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** V5 data must survive the V6 password-reset migration on file-backed SQLite. */
class MigrationV6Test {

  @Test
  void v6UpgradePreservesExistingDataAndAddsResetColumns() throws Exception {
    var file = Files.createTempDirectory("v6-migration").resolve("platform.sqlite");
    String url = "jdbc:sqlite:" + file;

    // Upgrade only to V5, seed a user with no email, then migrate the rest.
    MigrateResult first = Flyway.configure()
      .dataSource(url, "", "")
      .locations("classpath:db/sqlite")
      .target("5")
      .load()
      .migrate();
    assertTrue(first.success);

    var db = new JdbcTemplate(new DriverManagerDataSource(url, "", ""));
    db.update("INSERT INTO platform_users(id,username,password_hash,display_name,roles,enabled,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)",
      "u-1", "alice", "hash", "Alice", "DEVELOPER", 1, "2024-01-01", "2024-01-01");

    MigrateResult second = Flyway.configure()
      .dataSource(url, "", "")
      .locations("classpath:db/sqlite")
      .load()
      .migrate();
    assertTrue(second.success);
    assertTrue(second.migrationsExecuted >= 1);

    // Existing user survives with a NULL email until an admin sets it.
    assertEquals(1, db.queryForObject(
      "SELECT COUNT(*) FROM platform_users WHERE username='alice'", Integer.class));
    assertNull(db.queryForObject(
      "SELECT email FROM platform_users WHERE username='alice'", String.class));
    assertNull(db.queryForObject(
      "SELECT password_updated_at FROM platform_users WHERE username='alice'", String.class));

    // Email can be set, and the unique index rejects a second user sharing it.
    assertEquals(1, db.update(
      "UPDATE platform_users SET email=? WHERE username='alice'", "alice@example.com"));
    db.update("INSERT INTO platform_users(id,username,password_hash,display_name,roles,enabled,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)",
      "u-2", "bob", "hash", "Bob", "DEVELOPER", 1, "2024-01-01", "2024-01-01");
    assertThrows(Exception.class, () -> db.update(
      "UPDATE platform_users SET email=? WHERE username='bob'", "alice@example.com"));

    // The PIN table exists and accepts a row.
    db.update("INSERT INTO password_reset_pins(id,user_id,pin_hash,expires_at,attempts,used,created_at) VALUES(?,?,?,?,0,0,?)",
      "pin-1", "u-1", "hash", "2026-12-01T20:00:00Z", "2026-12-01T19:50:00Z");
    assertEquals(1, db.queryForObject(
      "SELECT COUNT(*) FROM password_reset_pins WHERE user_id='u-1'", Integer.class));
  }
}
