-- Enterprise platform tables (sections 10/11/14/39). Credentials stored only as vault ciphertext.
CREATE TABLE IF NOT EXISTS platform_audit (
  id INTEGER PRIMARY KEY AUTOINCREMENT, at TEXT NOT NULL, actor TEXT, action TEXT NOT NULL,
  resource TEXT, outcome TEXT);
CREATE TABLE IF NOT EXISTS platform_connector_connections (
  id TEXT PRIMARY KEY, owner_id TEXT NOT NULL, connector_id TEXT NOT NULL, scope TEXT NOT NULL,
  config_ciphertext TEXT, created_at TEXT NOT NULL, updated_at TEXT NOT NULL);
CREATE INDEX IF NOT EXISTS idx_conn_owner ON platform_connector_connections(owner_id);
CREATE TABLE IF NOT EXISTS platform_pipelines (
  id TEXT PRIMARY KEY, owner_id TEXT NOT NULL, name TEXT NOT NULL, definition_json TEXT NOT NULL,
  version INTEGER NOT NULL DEFAULT 1, created_at TEXT NOT NULL, updated_at TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS platform_pipeline_executions (
  id TEXT PRIMARY KEY, pipeline_id TEXT NOT NULL, status TEXT NOT NULL, result_json TEXT,
  started_at TEXT NOT NULL, finished_at TEXT);
CREATE TABLE IF NOT EXISTS platform_repository_mappings (
  id TEXT PRIMARY KEY, owner_id TEXT NOT NULL, app_repo TEXT, bdd_repo TEXT,
  default_branch TEXT, target_branch TEXT, created_at TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS platform_test_jobs (
  id TEXT PRIMARY KEY, owner_id TEXT NOT NULL, kind TEXT NOT NULL, status TEXT NOT NULL,
  plan_json TEXT, coverage_json TEXT, created_at TEXT NOT NULL);
