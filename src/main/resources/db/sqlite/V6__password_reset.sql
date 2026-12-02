-- V6 (SQLite mirror of db/migration/V6__password_reset.sql): password reset.
-- SQLite variant: TEXT instead of VARCHAR/TIMESTAMP, INTEGER 0/1 instead of
-- BOOLEAN, matching the V3/V4 sqlite mirrors. Flyway reads this location for
-- SQLite databases (see WorkspaceDatabase); the generic migration is used
-- otherwise, so both files must stay in step.
ALTER TABLE platform_users ADD COLUMN email TEXT;
CREATE UNIQUE INDEX platform_users_email ON platform_users(email);
ALTER TABLE platform_users ADD COLUMN password_updated_at TEXT;

CREATE TABLE password_reset_pins (
  id TEXT PRIMARY KEY NOT NULL,
  user_id TEXT NOT NULL,
  pin_hash TEXT NOT NULL,
  expires_at TEXT NOT NULL,
  attempts INTEGER NOT NULL DEFAULT 0,
  used INTEGER NOT NULL DEFAULT 0,
  created_at TEXT NOT NULL
);
CREATE INDEX password_reset_pins_user ON password_reset_pins(user_id, created_at);
