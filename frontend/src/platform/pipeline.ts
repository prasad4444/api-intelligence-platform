/** Pipeline designer model (section 14 frontend): DAG validation mirroring backend rules. */
export interface PipelineNode { id: string; type: string; dependsOn: string[] }
export function validatePipeline(nodes: PipelineNode[]): string[] {
  const errors: string[] = [];
  const ids = new Set<string>();
  for (const n of nodes) {
    if (!n.id) errors.push('node id required');
    else if (ids.has(n.id)) errors.push(`duplicate node id: ${n.id}`);
    ids.add(n.id);
  }
  for (const n of nodes) for (const d of n.dependsOn)
    if (!ids.has(d)) errors.push(`unknown dependency ${d} of ${n.id}`);
  if (!errors.length) {
    const done = new Set<string>();
    while (done.size < nodes.length) {
      const level = nodes.filter(n => !done.has(n.id) && n.dependsOn.every(d => done.has(d)));
      if (!level.length) { errors.push('pipeline has a dependency cycle'); break; }
      level.forEach(n => done.add(n.id));
    }
  }
  return errors;
}
export const NODE_TYPES = ['API_REQUEST','OPENAPI_VALIDATE','TEST_GENERATE','TEST_EXECUTE','AI_ANALYZE',
  'GITHUB','JIRA','DEVIN','SPLUNK_SEARCH','QUALITY_GATE','APPROVAL','WEBHOOK','NOTIFY',
  'JUNIT_GENERATE','JUNIT_EXECUTE','COVERAGE','BDD_GENERATE','BDD_EXECUTE','GIT_COMMIT','GIT_PUSH'] as const;
