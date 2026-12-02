package com.apiintel.audit;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Per-user audit trail for provider connections, backed by the V7
 * {@code connection_audit} table. This is separate from the V1 {@code audit}
 * table, which is the noisy platform-wide trail (every record save and
 * integration call) with no per-user filter and no outcome/reason columns.
 *
 * <p>Audit writes must never fail the calling operation: every insert is
 * catch-and-log. Callers must pass human-readable reasons that NEVER contain
 * credentials or tokens; this service stores exactly what it is given.
 */
@Service
public class AuditService {

  private static final Logger log = LoggerFactory.getLogger(AuditService.class);

  private final JdbcTemplate jdbc;

  public AuditService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public void record(String actor, String action, String provider, String connectionId, String outcome, String reason) {
    insert(actor, action, provider, connectionId, outcome, reason, null, null);
  }

  public void recordSearch(String actor, String provider, String connectionId, String query, int resultCount, String outcome, String reason) {
    String action = provider == null ? "search" : "search:" + provider;
    insert(actor, action, provider, connectionId, outcome, reason, query, resultCount);
  }

  public List<Map<String, Object>> listMine(String actor, int limit) {
    if (actor == null) {
      return List.of();
    }
    int effective = limit <= 0 ? 100 : Math.min(limit, 200);
    return jdbc.queryForList(
        "SELECT id, actor, action, provider, connection_id, outcome, reason, query, result_count, created_at "
            + "FROM connection_audit WHERE actor=? ORDER BY created_at DESC, id DESC LIMIT ?",
        actor, effective);
  }

  private void insert(String actor, String action, String provider, String connectionId,
      String outcome, String reason, String query, Integer resultCount) {
    try {
      jdbc.update(
          "INSERT INTO connection_audit(id, actor, action, provider, connection_id, outcome, reason, query, result_count, created_at) "
              + "VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
          UUID.randomUUID().toString(), actor, action, provider, connectionId, outcome, reason,
          query, resultCount, Timestamp.from(Instant.now()));
    } catch (Exception failure) {
      // Audit must never break the operation it records.
      log.warn("connection audit write failed (action={}): {}", action, failure.toString());
    }
  }
}
