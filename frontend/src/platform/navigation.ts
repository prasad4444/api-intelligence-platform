/** Enterprise navigation model (Phase 1 shell data; wiring into App.tsx is Phase 2 to avoid
 * touching the large existing shell blind). Admin section is permission-gated by caller. */
export interface NavSection { label: string; items: string[]; adminOnly?: boolean }
export const NAVIGATION: NavSection[] = [
  { label: 'Overview', items: ['Dashboard','My Workspace','Recent Activity','Favorites'] },
  { label: 'API Engineering', items: ['API Workspace','API Catalog','Request Studio','Collections','Environments','API Versioning','API Governance'] },
  { label: 'Testing & Quality', items: ['Test Dashboard','Repository Mapping','JUnit Studio','BDD Studio','Test Library','Test Suites','Test Plans','Test Runs','Quality Gates','Reports'] },
  { label: 'Pipelines', items: ['Pipeline Designer','Pipeline Executions','CI/CD Integrations','Schedules','Approvals','Execution History'] },
  { label: 'AI Workspace', items: ['AI Chat','AI Assistants','Engineering Agents','Prompt Library','Model Configuration','Conversation History'] },
  { label: 'Engineering', items: ['Repositories','Pull Requests','Work Items','Architecture','Team Capacity','Developer Utilities'] },
  { label: 'Observability', items: ['Logs','Metrics','Distributed Traces','Dashboards','Comparisons','Alerts'] },
  { label: 'Connectors', items: ['Connector Marketplace','My Connections','Shared Connections','Custom Connectors','Connection Health','Browser Sessions'] },
  { label: 'Administration', adminOnly: true, items: ['Users','Teams','Roles & Permissions','Security Policies','Vault Management','Audit Logs','System Health','Application Settings'] },
];
export function visibleNavigation(isAdmin: boolean): NavSection[] {
  return NAVIGATION.filter(s => !s.adminOnly || isAdmin);
}
