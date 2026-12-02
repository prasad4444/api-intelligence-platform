-- V7: per-user connection audit trail.
-- A dedicated table for connection events and searches, separate from the V1
-- `audit` table, which is the noisy platform-wide trail (every record save and
-- integration call) with no per-user filter and no outcome/reason columns.
-- Rows here are written by AuditService only; actor is the platform username,
-- and reason/query must NEVER contain credentials or tokens.
CREATE TABLE connection_audit (
  id VARCHAR(64) PRIMARY KEY NOT NULL,
  actor VARCHAR(150) NOT NULL,
  action VARCHAR(100) NOT NULL,
  provider VARCHAR(40),
  connection_id VARCHAR(64),
  outcome VARCHAR(20),
  reason CLOB,
  query CLOB,
  result_count INT,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX connection_audit_actor ON connection_audit(actor, created_at);
CREATE INDEX connection_audit_connection ON connection_audit(connection_id, created_at);
