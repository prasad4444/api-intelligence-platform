import { describe, it, expect } from 'vitest';
import { DESIGN_TOKENS, themeVars } from './design';
describe('design tokens', () => {
  it('has light and dark palettes with primary colors', () => {
    expect(DESIGN_TOKENS.light.primary).toBe('#2563EB');
    expect(DESIGN_TOKENS.dark.primary).toBe('#60A5FA');
    expect(themeVars('dark')['--canvas']).toBe('#0B1120');
  });
});
