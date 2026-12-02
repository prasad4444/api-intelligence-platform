-- V7 (SQLite mirror of db/migration/V7__atlassian_connections_audit.sql): per-user connection audit trail.
-- SQLite variant: TEXT instead of VARCHAR/TIMESTAMP/CLOB, INTEGER instead of INT,
-- matching the V3/V4/V6 sqlite mirrors. Flyway reads this location for
-- SQLite databases (see WorkspaceDatabase); the generic migration is used
-- otherwise, so both files must stay in step.
CREATE TABLE connection_audit (
  id TEXT PRIMARY KEY NOT NULL,
  actor TEXT NOT NULL,
  action TEXT NOT NULL,
  provider TEXT,
  connection_id TEXT,
  outcome TEXT,
  reason TEXT,
  query TEXT,
  result_count INTEGER,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX connection_audit_actor ON connection_audit(actor, created_at);
CREATE INDEX connection_audit_connection ON connection_audit(connection_id, created_at);
