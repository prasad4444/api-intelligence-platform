import { useEffect, useRef, useState, type CSSProperties } from "react";
import { post, request, del, type Row } from "../api";
import { validatePipeline, NODE_TYPES } from "./pipeline";

/** Enterprise pages wired into App.tsx nav: Pipeline Designer (drag-drop canvas),
 * JUnit Studio, BDD Studio, Platform Admin. All call real /api/platform endpoints;
 * generated tests are proposals (PROPOSAL_NOT_EXECUTED) until compile/execute/approve. */
const box: CSSProperties = { border: "1px solid var(--border,#E2E8F0)", borderRadius: 10, padding: 14, marginBottom: 14, background: "var(--surface,#fff)" };
const ta: CSSProperties = { width: "100%", minHeight: 180, fontFamily: "JetBrains Mono, monospace", fontSize: 12.5, boxSizing: "border-box" };
const btn: CSSProperties = { padding: "7px 14px", borderRadius: 8, cursor: "pointer", marginRight: 8 };
function useRun() {
  const [busy, setBusy] = useState(false); const [err, setErr] = useState("");
  const run = async (fn: () => Promise<void>) => { setBusy(true); setErr(""); try { await fn(); } catch (e: any) { setErr(e?.message || String(e)); } finally { setBusy(false); } };
  return { busy, err, run };
}
const Err = ({ err }: { err: string }) => err ? <div role="alert" style={{ color: "#B91C1C", margin: "8px 0" }}>{err}</div> : null;

/* ---------- Pipeline Designer: drag-drop canvas ---------- */
export interface CanvasNode { id: string; type: string; x: number; y: number; dependsOn: string[] }
export function toDefinition(nodes: CanvasNode[], name = "pipeline") {
  return { id: name.toLowerCase().replace(/\s+/g, "-") || "pipeline", name,
    nodes: nodes.map(n => ({ id: n.id, type: n.type, dependsOn: n.dependsOn, config: {}, retries: 0, timeoutSeconds: 300 })) };
}
export function PipelineDesigner() {
  const [nodes, setNodes] = useState<CanvasNode[]>([
    { id: "validate", type: "OPENAPI_VALIDATE", x: 30, y: 40, dependsOn: [] },
    { id: "approve", type: "APPROVAL", x: 280, y: 40, dependsOn: ["validate"] },
    { id: "devin", type: "DEVIN", x: 530, y: 40, dependsOn: ["approve"] },
  ]);
  const [sel, setSel] = useState<string>("validate");
  const [out, setOut] = useState<Row | null>(null);
  const drag = useRef<{ id: string; dx: number; dy: number } | null>(null);
  const { busy, err, run } = useRun();
  const errors = validatePipeline(nodes);
  const add = (type: string) => {
    const id = type.toLowerCase() + "-" + (nodes.length + 1);
    setNodes([...nodes, { id, type, x: 40 + nodes.length * 36, y: 190, dependsOn: sel ? [sel] : [] }]); setSel(id);
  };
  const cur = nodes.find(n => n.id === sel);
  return (<section aria-label="Pipeline Designer">
    <div style={box}><strong>Node palette</strong> <span>(click to add after selected node; drag nodes to arrange)</span>
      <div style={{ marginTop: 8 }}>{NODE_TYPES.map(t => <button key={t} style={{ ...btn, marginBottom: 6 }} onClick={() => add(t)}>{t}</button>)}</div></div>
    <div style={{ ...box, position: "relative", height: 340, overflow: "auto" }} aria-label="Pipeline canvas"
      onPointerMove={e => { if (!drag.current) return; const r = (e.currentTarget as HTMLDivElement).getBoundingClientRect();
        setNodes(ns => ns.map(n => n.id === drag.current!.id ? { ...n, x: e.clientX - r.left - drag.current!.dx, y: e.clientY - r.top - drag.current!.dy } : n)); }}
      onPointerUp={() => { drag.current = null; }}>
      <svg style={{ position: "absolute", inset: 0, width: "100%", height: "100%", pointerEvents: "none" }}>
        {nodes.flatMap(n => n.dependsOn.map(d => { const a = nodes.find(x => x.id === d); if (!a) return null;
          return <line key={d + "->" + n.id} x1={a.x + 180} y1={a.y + 28} x2={n.x} y2={n.y + 28} stroke="#2563EB" strokeWidth={2} markerEnd="url(#arr)" />; }))}
        <defs><marker id="arr" markerWidth="8" markerHeight="8" refX="8" refY="3" orient="auto"><path d="M0,0 L8,3 L0,6" fill="#2563EB" /></marker></defs>
      </svg>
      {nodes.map(n => (<div key={n.id} role="button" tabIndex={0} aria-label={`Node ${n.id} ${n.type}`}
        onPointerDown={e => { setSel(n.id); drag.current = { id: n.id, dx: e.nativeEvent.offsetX, dy: e.nativeEvent.offsetY }; }}
        style={{ position: "absolute", left: n.x, top: n.y, width: 180, padding: 10, borderRadius: 10, cursor: "grab",
          border: sel === n.id ? "2px solid #2563EB" : "1px solid #CBD5E1", background: "var(--surface,#fff)" }}>
        <strong>{n.id}</strong><div style={{ fontSize: 12 }}>{n.type}</div>
        <div style={{ fontSize: 11 }}>depends: {n.dependsOn.join(", ") || "—"}</div></div>))}
    </div>
    {cur && <div style={box}><strong>Selected: {cur.id}</strong>
      <label style={{ display: "block", marginTop: 8 }}>Depends on (comma-separated ids)
        <input style={{ width: "100%" }} value={cur.dependsOn.join(",")}
          onChange={e => setNodes(ns => ns.map(n => n.id === cur.id ? { ...n, dependsOn: e.target.value.split(",").map(s => s.trim()).filter(Boolean) } : n))} /></label>
      <button style={{ ...btn, marginTop: 8 }} onClick={() => setNodes(ns => ns.filter(n => n.id !== cur.id).map(n => ({ ...n, dependsOn: n.dependsOn.filter(d => d !== cur.id) })))}>Delete node</button></div>}
    {errors.length > 0 && <div role="alert" style={{ color: "#B91C1C" }}>{errors.join("; ")}</div>}
    <Err err={err} />
    <button style={btn} disabled={busy || !!errors.length} onClick={() => run(async () => setOut(await post("/platform/pipelines/validate", toDefinition(nodes))))}>Validate</button>
    <button style={btn} disabled={busy || !!errors.length} onClick={() => run(async () => setOut(await post("/platform/pipelines/run",
      { definition: toDefinition(nodes), variables: {}, approvedNodeIds: [] })))}>Run (approval gates pause)</button>
    {out && <pre style={{ ...box, overflow: "auto", fontSize: 12 }}>{JSON.stringify(out, null, 2)}</pre>}
  </section>);
}

/* ---------- JUnit Studio ---------- */
export function JUnitStudio() {
  const [source, setSource] = useState("package com.example;\npublic class OrderService {\n  public int total(int qty, int price) { return qty * price; }\n}\n");
  const [out, setOut] = useState<Row | null>(null); const { busy, err, run } = useRun();
  return (<section aria-label="JUnit Studio"><div style={box}>
    <p>Paste a Java class from the application repository. The platform analyzes it and proposes a
    JUnit 5 + Mockito test plan/skeleton for that repo. <strong>Proposal only</strong> — assertions must be
    completed, compiled and executed, and changes approved before any commit. No auto-PR.</p>
    <textarea aria-label="Java source" style={ta} value={source} onChange={e => setSource(e.target.value)} />
    <Err err={err} />
    <button style={{ ...btn, marginTop: 8 }} disabled={busy} onClick={() => run(async () => setOut(await post("/platform/testing/junit/plan", { source })))}>Generate test plan</button></div>
    {out && <div style={box}><strong>Status: {out.status}</strong>
      <h3>Plan</h3><pre style={{ overflow: "auto", fontSize: 12 }}>{JSON.stringify(out.plan, null, 2)}</pre>
      <h3>Skeleton</h3><pre style={{ overflow: "auto", fontSize: 12 }}>{out.skeleton}</pre></div>}
  </section>);
}

/* ---------- BDD Studio ---------- */
export function BddStudio() {
  const [feature, setFeature] = useState("Order API");
  const [endpoints, setEndpoints] = useState("GET /orders/{id} 200 auth\nPOST /orders 201 auth");
  const [steps, setSteps] = useState("");
  const [out, setOut] = useState<Row | null>(null); const { busy, err, run } = useRun();
  const parse = () => endpoints.split("\n").filter(Boolean).map(l => { const [method, path, status, auth] = l.trim().split(/\s+/);
    return { method, path, successStatus: Number(status) || 200, authenticated: auth === "auth" }; });
  return (<section aria-label="BDD Studio"><div style={box}>
    <p>Generates executable-intent Gherkin for the <strong>separate BDD repository</strong>, reusing existing
    step definitions and flagging duplicates. Proposal only until dry-run/execute/approve in that repo.</p>
    <label>Feature <input value={feature} onChange={e => setFeature(e.target.value)} /></label>
    <label style={{ display: "block", marginTop: 8 }}>Endpoints (METHOD path status [auth] per line)
      <textarea aria-label="Endpoints" style={{ ...ta, minHeight: 80 }} value={endpoints} onChange={e => setEndpoints(e.target.value)} /></label>
    <label style={{ display: "block", marginTop: 8 }}>Existing step definitions (one per line, for duplicate detection)
      <textarea aria-label="Existing steps" style={{ ...ta, minHeight: 80 }} value={steps} onChange={e => setSteps(e.target.value)} /></label>
    <Err err={err} />
    <button style={{ ...btn, marginTop: 8 }} disabled={busy} onClick={() => run(async () => setOut(await post("/platform/testing/bdd/generate",
      { feature, endpoints: parse(), existingSteps: steps.split("\n").filter(Boolean) })))}>Generate BDD</button></div>
    {out && <div style={box}><strong>Status: {out.status}</strong>
      <pre style={{ overflow: "auto", fontSize: 12 }}>{out.feature}</pre>
      <h3>Duplicate steps</h3><pre style={{ fontSize: 12 }}>{JSON.stringify(out.duplicateSteps, null, 2)}</pre></div>}
  </section>);
}

/* ---------- Platform Admin: multi-user access grants ---------- */
const ROLES = ["SUPER_ADMIN", "ADMIN", "ENGINEERING_LEAD", "DEVELOPER", "QA_ENGINEER", "VIEWER"];
export function PlatformAdmin() {
  const [grants, setGrants] = useState<Row[]>([]);
  const [userId, setUserId] = useState(""); const [role, setRole] = useState("DEVELOPER");
  const [workspace, setWorkspace] = useState("default");
  const { busy, err, run } = useRun();
  const load = () => run(async () => setGrants(await request("/platform/admin/grants")));
  useEffect(() => { load(); }, []);
  return (<section aria-label="Platform Admin"><div style={box}>
    <p>Multi-user access grants (granular RBAC roles). Backend enforces ADMIN_USERS; credentials are
    never shown here. OAuth connector setup is via <code>/api/platform/oauth/start</code> (PKCE).</p>
    <Err err={err} />
    <label>User id <input value={userId} onChange={e => setUserId(e.target.value)} /></label>{" "}
    <label>Workspace <input value={workspace} onChange={e => setWorkspace(e.target.value)} /></label>{" "}
    <label>Role <select value={role} onChange={e => setRole(e.target.value)}>{ROLES.map(r => <option key={r}>{r}</option>)}</select></label>{" "}
    <button style={btn} disabled={busy || !userId} onClick={() => run(async () => { await post("/platform/admin/grants", { userId, workspaceId: workspace, role }); await load(); })}>Grant</button>
    <button style={btn} disabled={busy} onClick={load}>Refresh</button>
    <table style={{ width: "100%", marginTop: 12, fontSize: 13 }}><thead><tr><th align="left">User</th><th align="left">Workspace</th><th align="left">Role</th><th /></tr></thead>
      <tbody>{grants.map(g => <tr key={g.id}><td>{g.userId}</td><td>{g.workspaceId}</td><td>{g.role}</td>
        <td><button style={btn} onClick={() => run(async () => { await del("/platform/admin/grants/" + g.id); await load(); })}>Revoke</button></td></tr>)}</tbody></table>
    {!grants.length && <p>No grants yet.</p>}
  </div></section>);
}
