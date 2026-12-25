import { describe, it, expect } from 'vitest';
import { validatePipeline } from './pipeline';
describe('pipeline validation', () => {
  it('accepts a DAG and rejects cycles', () => {
    expect(validatePipeline([{id:'a',type:'API_REQUEST',dependsOn:[]},{id:'b',type:'QUALITY_GATE',dependsOn:['a']}])).toEqual([]);
    expect(validatePipeline([{id:'a',type:'X',dependsOn:['b']},{id:'b',type:'X',dependsOn:['a']}]))
      .toContain('pipeline has a dependency cycle');
  });
});
