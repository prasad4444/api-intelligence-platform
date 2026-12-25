/** Connector marketplace client (section 6). Support levels are shown honestly in UI. */
export interface CatalogEntry { id: string; name: string; category: string;
  support: string; mechanism: string; note: string }
export async function fetchMarketplace(fetchFn: typeof fetch = fetch): Promise<CatalogEntry[]> {
  const r = await fetchFn('/api/platform/marketplace');
  if (!r.ok) throw new Error(`marketplace request failed: HTTP ${r.status}`);
  return r.json();
}
export function supportLabel(support: string): string {
  return ({ NATIVE:'Native integration', CONFIGURABLE_API:'Configurable API', MCP:'MCP integration',
    IMPORT_EXPORT:'Import/export', BROWSER_ASSISTED:'Browser-assisted', NOT_SUPPORTED:'Not supported' }
    as Record<string,string>)[support] ?? support;
}
