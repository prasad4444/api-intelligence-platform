package com.apiintel.audit;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class AuditServiceTest {

  private JdbcTemplate db;
  private AuditService audit;

  @BeforeEach
  void setUp() throws Exception {
    var file = Files.createTempDirectory("audit-service").resolve("platform.sqlite");
    String url = "jdbc:sqlite:" + file;
    db = new JdbcTemplate(new DriverManagerDataSource(url, "", ""));
    db.execute("CREATE TABLE connection_audit ("
        + "id VARCHAR(64) PRIMARY KEY NOT NULL, actor VARCHAR(150) NOT NULL, "
        + "action VARCHAR(100) NOT NULL, provider VARCHAR(40), connection_id VARCHAR(64), "
        + "outcome VARCHAR(20), reason CLOB, query CLOB, result_count INT, "
        + "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)");
    audit = new AuditService(db);
  }

  @Test
  void recordAndListRoundTrip() {
    audit.record("alice", "connect", "jira", "c-1", "SUCCESS", "Connected My Jira");

    List<Map<String, Object>> rows = audit.listMine("alice", 100);
    assertEquals(1, rows.size());
    Map<String, Object> row = rows.get(0);
    assertEquals("alice", row.get("actor"));
    assertEquals("connect", row.get("action"));
    assertEquals("jira", row.get("provider"));
    assertEquals("c-1", row.get("connection_id"));
    assertEquals("SUCCESS", row.get("outcome"));
    assertEquals("Connected My Jira", row.get("reason"));
    assertNull(row.get("query"));
    assertNull(row.get("result_count"));
    assertNotNull(row.get("id"));
    assertNotNull(row.get("created_at"));
  }

  @Test
  void recordSearchStoresSearchActionQueryAndCount() {
    audit.recordSearch("alice", "jira", "c-1", "project = DEMO", 3, "SUCCESS", "Search completed");

    List<Map<String, Object>> rows = audit.listMine("alice", 100);
    assertEquals(1, rows.size());
    assertEquals("search:jira", rows.get(0).get("action"));
    assertEquals("project = DEMO", rows.get(0).get("query"));
    assertEquals(3, ((Number) rows.get(0).get("result_count")).intValue());
    assertEquals("SUCCESS", rows.get(0).get("outcome"));
  }

  @Test
  void listMineIsPerUser() {
    audit.record("alice", "connect", "jira", "c-1", "SUCCESS", "alice row");
    audit.record("bob", "connect", "github", "c-2", "SUCCESS", "bob row");

    List<Map<String, Object>> rows = audit.listMine("alice", 100);
    assertEquals(1, rows.size());
    assertEquals("alice row", rows.get(0).get("reason"));
    assertTrue(audit.listMine("carol", 100).isEmpty());
  }

  @Test
  void listMineClampsLimit() {
    audit.record("alice", "connect", "jira", "c-1", "SUCCESS", "one");
    audit.record("alice", "test", "jira", "c-1", "FAILURE", "two");
    audit.record("alice", "delete", "jira", "c-1", "SUCCESS", "three");

    assertEquals(2, audit.listMine("alice", 2).size());
    // Non-positive limit falls back to the default (100): all rows come back.
    assertEquals(3, audit.listMine("alice", 0).size());
    // Over-large limit is clamped to 200: still all rows, no error.
    assertEquals(3, audit.listMine("alice", 500).size());
    assertTrue(audit.listMine(null, 100).isEmpty());
  }

  @Test
  void auditWriteFailureNeverThrows() {
    // Missing table: the insert fails, but the caller must not see it.
    var noTable = new AuditService(new JdbcTemplate(
        new DriverManagerDataSource("jdbc:sqlite::memory:", "", "")));
    assertDoesNotThrow(() -> noTable.record("alice", "connect", "jira", "c-1", "SUCCESS", "x"));
    assertDoesNotThrow(() -> noTable.recordSearch("alice", "jira", "c-1", "project = X", 0, "FAILURE", "boom"));

    // Unreachable database: same guarantee.
    var unreachable = new AuditService(new JdbcTemplate(
        new DriverManagerDataSource("jdbc:sqlite:/definitely/not/a/real/path/db.sqlite", "", "")));
    assertDoesNotThrow(() -> unreachable.record("alice", "connect", "jira", "c-1", "SUCCESS", "x"));
    assertDoesNotThrow(() -> unreachable.recordSearch("alice", "github", "c-2", "repo:x", 0, "FAILURE", "boom"));
  }
}
