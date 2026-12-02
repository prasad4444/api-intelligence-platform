package com.apiintel;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** V6 data must survive the V7 connection-audit migration on file-backed SQLite. */
class MigrationV7Test {

  @Test
  void v7UpgradeAddsConnectionAuditTable() throws Exception {
    var file = Files.createTempDirectory("v7-migration").resolve("platform.sqlite");
    String url = "jdbc:sqlite:" + file;

    // Upgrade only to V6, then migrate the rest (V7).
    MigrateResult first = Flyway.configure()
      .dataSource(url, "", "")
      .locations("classpath:db/sqlite")
      .target("6")
      .load()
      .migrate();
    assertTrue(first.success);

    MigrateResult second = Flyway.configure()
      .dataSource(url, "", "")
      .locations("classpath:db/sqlite")
      .load()
      .migrate();
    assertTrue(second.success);
    assertTrue(second.migrationsExecuted >= 1);

    var db = new JdbcTemplate(new DriverManagerDataSource(url, "", ""));

    // The pre-existing V1 `audit` table is untouched by V7.
    assertEquals(1, db.queryForObject(
      "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='audit'", Integer.class));

    // The new table accepts a connection event row.
    db.update("INSERT INTO connection_audit(id,actor,action,provider,connection_id,outcome,reason,query,result_count,created_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
      "a-1", "alice", "connect", "jira", "c-1", "SUCCESS", "Connected My Jira", null, null, "2026-12-01T20:00:00Z");
    assertEquals(1, db.queryForObject(
      "SELECT COUNT(*) FROM connection_audit WHERE actor='alice'", Integer.class));

    // Both per-user lookup indexes exist.
    assertEquals(2, db.queryForObject(
      "SELECT COUNT(*) FROM sqlite_master WHERE type='index' AND tbl_name='connection_audit' AND name LIKE 'connection_audit_%'",
      Integer.class));
  }
}
