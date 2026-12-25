/** Enterprise design tokens (section 12). CSS variables consumed by Shell; light/dark. */
export const DESIGN_TOKENS = {
  light: { canvas:'#F8FAFC', surface:'#FFFFFF', text:'#0F172A', primary:'#2563EB', border:'#E2E8F0', muted:'#64748B' },
  dark:  { canvas:'#0B1120', surface:'#111827', text:'#F1F5F9', primary:'#60A5FA', border:'#273449', muted:'#94A3B8' },
} as const;
export type ThemeName = keyof typeof DESIGN_TOKENS;
export function themeVars(theme: ThemeName): Record<string,string> {
  const t = DESIGN_TOKENS[theme];
  return { '--canvas':t.canvas, '--surface':t.surface, '--text':t.text, '--primary':t.primary, '--border':t.border, '--muted':t.muted };
}
