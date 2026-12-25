import React, { useState } from 'react';
import { visibleNavigation } from './navigation';
import { themeVars, ThemeName } from './design';
/** Enterprise shell: collapsible sidebar from navigation model, admin gating, light/dark.
 * Wiring into App.tsx routes is incremental; this component is self-contained and testable. */
export function Shell({ isAdmin, children }: { isAdmin: boolean; children?: React.ReactNode }) {
  const [theme, setTheme] = useState<ThemeName>('light');
  const [collapsed, setCollapsed] = useState(false);
  const [active, setActive] = useState('Dashboard');
  return (
    <div style={{ ...(themeVars(theme) as React.CSSProperties), background:'var(--canvas)', color:'var(--text)',
      display:'flex', minHeight:'100vh', fontFamily:'Inter, system-ui, sans-serif' }}>
      <aside style={{ width: collapsed ? 56 : 240, background:'var(--surface)', borderRight:'1px solid var(--border)', padding:12 }}>
        <button aria-label="Toggle sidebar" onClick={() => setCollapsed(!collapsed)}>{collapsed ? '»' : '«'}</button>
        {!collapsed && visibleNavigation(isAdmin).map(section => (
          <nav key={section.label} aria-label={section.label}>
            <div style={{ color:'var(--muted)', fontSize:11, textTransform:'uppercase', margin:'14px 0 6px' }}>{section.label}</div>
            {section.items.map(item => (
              <button key={item} onClick={() => setActive(item)}
                style={{ display:'block', width:'100%', textAlign:'left', padding:'6px 8px', border:'none', cursor:'pointer',
                  background: active === item ? 'var(--canvas)' : 'transparent', color:'var(--text)',
                  fontWeight: active === item ? 600 : 400 }}>{item}</button>
            ))}
          </nav>
        ))}
      </aside>
      <main style={{ flex:1, padding:20 }}>
        <header style={{ display:'flex', justifyContent:'space-between', alignItems:'center' }}>
          <h1 style={{ fontSize:20, margin:0 }}>{active}</h1>
          <button onClick={() => setTheme(theme === 'light' ? 'dark' : 'light')}>
            {theme === 'light' ? 'Dark' : 'Light'} theme
          </button>
        </header>
        {children}
      </main>
    </div>
  );
}
