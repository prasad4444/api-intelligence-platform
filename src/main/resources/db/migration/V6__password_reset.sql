-- V6: password reset (PIN via personal Outlook / Microsoft Graph).
-- Adds a nullable email to platform_users (NULL until an admin sets it) plus a
-- password-updated timestamp used to revoke sessions issued before a reset,
-- and the single-use PIN table. PINs are stored ONLY as BCrypt hashes.
ALTER TABLE platform_users ADD COLUMN email VARCHAR(200);
CREATE UNIQUE INDEX platform_users_email ON platform_users(email);
ALTER TABLE platform_users ADD COLUMN password_updated_at TIMESTAMP;

CREATE TABLE password_reset_pins (
  id VARCHAR(64) PRIMARY KEY NOT NULL,
  user_id VARCHAR(64) NOT NULL,
  pin_hash VARCHAR(200) NOT NULL,
  expires_at TIMESTAMP NOT NULL,
  attempts INTEGER NOT NULL DEFAULT 0,
  used BOOLEAN NOT NULL DEFAULT FALSE,
  created_at TIMESTAMP NOT NULL
);
CREATE INDEX password_reset_pins_user ON password_reset_pins(user_id, created_at);
