-- Multi-user workspace access grants (section 10). Roles are PlatformAccess.Role names.
CREATE TABLE IF NOT EXISTS platform_access_grants (
  id TEXT PRIMARY KEY, user_id TEXT NOT NULL, workspace_id TEXT NOT NULL DEFAULT 'default',
  role TEXT NOT NULL, granted_by TEXT, created_at TEXT NOT NULL,
  UNIQUE(user_id, workspace_id, role));
CREATE INDEX IF NOT EXISTS idx_grants_user ON platform_access_grants(user_id);
