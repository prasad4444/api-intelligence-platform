import { describe, expect, it } from 'vitest';
import { visibleNavigation } from './navigation';
describe('enterprise navigation', () => {
  it('hides administration from non-admins', () => {
    expect(visibleNavigation(false).some(s => s.label === 'Administration')).toBe(false);
    expect(visibleNavigation(true).some(s => s.label === 'Administration')).toBe(true);
  });
  it('keeps testing studios discoverable', () => {
    const testing = visibleNavigation(false).find(s => s.label === 'Testing & Quality');
    expect(testing?.items).toContain('JUnit Studio');
    expect(testing?.items).toContain('BDD Studio');
  });
});
