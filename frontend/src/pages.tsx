import { UtilityBrowser } from "./UtilityBrowser";
import AiTools from "./AiTools";
import GitHubPostman from "./GitHubPostman";
import { RepositorySourceSelector } from "./RepositorySourceSelector";
import LocalCheckoutSelector from "./LocalCheckoutSelector";
import LocalGitWritePanel from "./LocalGitWritePanel";
import { LocalGitHub, type LocalRepository } from "./LocalGitHub";
import { PersonalConnections, AdminUsers } from "./PersonalConnections";
import { importAiCurl, exportAiCurl, importLiveAiCurl, type LiveAiCurlImport } from "./ai-curl";
import UsageHistory from "./UsageHistory";
import EndpointBrowser from "./EndpointBrowser";
import SwaggerPreview from "./SwaggerPreview";
import { RevisionEvidence, RunComparison } from "./RevisionEvidence";
import AiDraftReview, { supportsChat } from "./AiDraftReview";
import ContractCompare from "./ContractCompare";
import { listOperations } from "./endpoint-model";
import TestGeneration from "./TestGeneration";
import BranchRunPanel from "./BranchRunPanel";
import { exportDrawio, importDrawio } from "./drawio";
import { parseCurl, snippet as makeSnippet, safeRegex } from "./request-tools";
import { useState, useEffect, useMemo, useRef, useDeferredValue } from "react";
import {
  Plus,
  Play,
  Download,
  Upload,
  GitBranch,
  GitCommit,
  GitPullRequest,
  Check,
  CheckCircle2,
  XCircle,
  Circle,
  X,
  Copy,
  PlugZap,
  ShieldCheck,
  Sparkles,
  ArrowRight,
  Send,
  KeyRound,
  FlaskConical,
  ListChecks,
  Users,
  CalendarDays,
  FileCode2,
  File,
  Folder,
  History,
  Layers,
  HeartPulse,
  Bot,
  Wrench,
} from "lucide-react";
import yaml from "js-yaml";
import { diffLines } from "diff";
import {
  request,
  post,
  save,
  pretty,
  download,
  interpolate,
  flatten,
  type Row,
} from "./api";
import {
  Panel,
  Badge,
  Records,
  JsonView,
  Field,
  Editor,
  PageHeader,
  Stat,
  Tabs,
  Empty,
  EmptyState,
  ErrorState,
  VirtualList,
  SearchField,
  handleTablistKeyDown,
} from "./components";
import type { PageProps } from "./App";
const initialSpec = `openapi: 3.0.3
info:
  title: New API
  version: 1.0.0
security: []
paths:
  /get:
    get:
      operationId: listItems
      summary: List items
      responses:
        '200':
          description: Success
`;
export function Workspace({ data, spec, run, selectSpec, setPage, roles, explorerFocus }: PageProps) {
  const [draft, setDraft] = useState<{key: string; source: string}>({key: "", source: initialSpec}),
    [result, setResult] = useState<unknown>(null),
    [actionBusy,setActionBusy] = useState(false),
    [actionMessage,setActionMessage] = useState(""),
    [collectionReady,setCollectionReady] = useState(false),
    [showEndpointDetails, setShowEndpointDetails] = useState(false),
    [url, setUrl] = useState("https://httpbin.org/get"),
    [tab, setTab] = useState("Explore"),
    [history, setHistory] = useState<{id: string; records: Row[]}>(),
    [historical, setHistorical] = useState<Row>(),
    [split, setSplit] = useState(false),
    [operationFocus, setOperationFocus] = useState<{operation: string}>();
  const active = historical?.id === spec?.id ? historical : spec;
  const activeKey = String(active?.id || "") + ":" + String(active?.revision || 0);
  const savedSource = active?.source || (active?.document ? yaml.dump(active.document) : initialSpec);
  const isHistorical = !!active && active !== spec;
  const source = !isHistorical && draft.key === activeKey ? draft.source : savedSource;
  const setSource = (value: string) => setDraft({key: activeKey, source: value});
  useEffect(() => { setHistorical(undefined); setHistory(undefined); }, [spec?.id]);
  useEffect(() => { if (explorerFocus) {setTab("Explore");setShowEndpointDetails(false);setOperationFocus(undefined);} }, [explorerFocus]);
  function openOperation(operation: string) {
    setOperationFocus({operation});
    setShowEndpointDetails(false);
    setTab("Explore");
  }
  const deferredSource = useDeferredValue(source);
  const { preview, sourceError } = useMemo(() => {
    if (source === savedSource && active?.document?.paths) return { preview: active.document as Row, sourceError: "" };
    try {
      const parsed = yaml.load(deferredSource) as Row;
      if (!parsed || typeof parsed !== "object" || Array.isArray(parsed) ||
          !String(parsed.openapi || "").startsWith("3.") ||
          !parsed.paths || typeof parsed.paths !== "object" || Array.isArray(parsed.paths))
        throw new Error("An OpenAPI 3 document with a paths object is required.");
      return { preview: parsed, sourceError: "" };
    } catch (error) {
      return { preview: undefined, sourceError: String(error) };
    }
  }, [source, deferredSource, savedSource, active?.document]);
  const lastValid = useRef<{key: string; preview: Row} | undefined>(undefined);
  useEffect(() => { if (preview && deferredSource === source) lastValid.current = {key: activeKey, preview}; }, [activeKey, preview, deferredSource, source]);
  const display = preview || (lastValid.current?.key === activeKey ? lastValid.current.preview : undefined);
  const previewReady = !!preview && (source === savedSource || deferredSource === source);
  const operations=listOperations(preview);
  const dirty = source !== savedSource;
  const canEdit=roles?roles.some(r=>["ROLE_ADMIN","ROLE_DEVELOPER"].includes(r)):true;
  const canApprove=roles?.some(r=>["ROLE_ADMIN","ROLE_REVIEWER"].includes(r))??false;
  const canCollect=roles?roles.some(r=>["ROLE_ADMIN","ROLE_DEVELOPER","ROLE_TESTER"].includes(r)):true;
  async function action(kind:"draft"|"IN_REVIEW"|"APPROVED"|"collection") {
    if(!spec || isHistorical)return;setActionBusy(true);setActionMessage("");setCollectionReady(false);
    try{const saved=await run(()=>post("/workspace/"+spec.id+"/"+(kind==="draft"?"draft":kind==="collection"?"collection":"approval"),{expectedRevision:spec.revision,...(["IN_REVIEW","APPROVED"].includes(kind)?{status:kind}:{})}), kind === "collection" ? ["collections"] : ["specs"]);if(saved){setActionMessage(kind==="collection"?`Collection ready: ${saved.name}. ${saved.item?.length||0} requests available in Request Studio.`:kind==="draft"?"Contract is now an editable draft.":kind==="IN_REVIEW"?"Review requested for the saved contract.":"Contract approved.");setCollectionReady(kind==="collection");}}
    finally{setActionBusy(false);}
  }
  const statusTone = isHistorical ? "neutral" : spec?.status === "APPROVED" ? "green" : spec?.status === "IN_REVIEW" ? "blue" : spec?.status === "REJECTED" ? "red" : "neutral";
  return (
    <>
      <PageHeader
        eyebrow="Development · API Workspace"
        title={active?.name || "New API contract"}
        description={`${active?.version || "Draft"} · revision ${active?.revision || "—"} · ${operations.length} operations`}
        actions={<>
          <Badge tone={statusTone}>
            {isHistorical ? "HISTORICAL" : spec?.status || "DRAFT"}
          </Badge>
          <button disabled={!spec} title={!spec ? "Select a saved contract first" : undefined} onClick={() => spec && run(async () => {
            const records = await request("/records/specs/" + encodeURIComponent(spec.id) + "/versions");
            setHistory({id: spec.id, records});
          }, [])}>Load revision history</button>
          <label className="button"><Upload size={15} /> Upload & prepare
            <input type="file" accept=".json,.yaml,.yml" hidden onChange={async e => {
              const file = e.target.files?.[0]; e.target.value = "";
              if (!file) return;
              const uploaded = await file.text();
              setSource(uploaded);
              const saved = await run(() => post("/workspace/import", {source: uploaded}), ["specs"]);
              if (saved) {selectSpec?.(saved.id);setTab("Explore");setActionMessage("Upload prepared: linked collection and test drafts are ready.");}
            }} />
          </label>
        </>}
      />
      {history?.id === spec?.id && history && (
        <div className="toolbar">
          <span className="section-label">Revision</span>
          <select aria-label="Contract revision" value={isHistorical ? active?.revision : ""} onChange={e => {
            setHistorical(history.records.find(record => String(record.revision) === e.target.value));
          }}><option value="">Latest revision</option>
            {history.records.filter(record => record.revision !== spec?.revision).map(record =>
              <option key={record.revision} value={record.revision}>Revision {record.revision} · {record.version}</option>)}
          </select>
          {isHistorical && <span className="muted">Viewing a historical revision. Editing, review and collection actions are disabled.</span>}
        </div>
      )}
      <div className="toolbar spread" aria-label="Contract views">
        <Tabs
          tabs={["Explore", "Source", "Changes", "Governance"].map((view) => ({ id: view, label: view }))}
          active={tab}
          onChange={setTab}
        />
        {tab === "Explore" && <button className="contract-split" aria-pressed={split} onClick={() => setSplit(!split)}>Split source</button>}
      </div>
      {actionMessage && <div className="workspace-action-message" aria-live="polite">{actionMessage}{collectionReady&&<button onClick={()=>setPage("Request Studio")}>Open Request Studio</button>}</div>}
      <div className={"contract-content" + (split && tab === "Explore" ? " contract-content-split" : "")}>
      {(tab === "Source" || split && tab === "Explore") && <div className="contract-source">
        <Panel
          title="Contract workspace"
        >
          <Field label="OpenAPI JSON or YAML">
            <textarea
              aria-label="OpenAPI source"
              className="code tall"
              value={source}
              readOnly={isHistorical}
              onChange={(e) => setSource(e.target.value)}
            />
          </Field>
          {sourceError && <p role="alert" className="error">{sourceError}</p>}
          <p className="workspace-dirty-message">A file upload prepares all three modules automatically. Pasted edits preview immediately; import or save them to update collections and tests.</p>
          <div className="toolbar">
            <button
              className="primary"
              disabled={!previewReady || isHistorical}
              title={!previewReady ? "Fix the contract source first" : isHistorical ? "Historical revisions are read-only" : undefined}
              onClick={() => run(async () => {
                const saved = await post("/workspace/import", { source });
                selectSpec?.(saved.id);
                setActionMessage("Contract imported. Collection, cases, suites and plan are ready.");setTab("Explore");
                return saved;
              }, ["specs"])}
            >
              Import contract
            </button>
            <button disabled={!previewReady || !spec || isHistorical}
              title={!previewReady ? "Fix the contract source first" : !spec ? "Select a saved contract first" : isHistorical ? "Historical revisions are read-only" : undefined}
              onClick={() => run(async () => {
                const saved = await save("specs", {
                  ...spec, source, document: preview, name: preview?.info?.title || "API",
                  version: preview?.info?.version || "1.0", status: "DRAFT",
                });
                selectSpec?.(saved.id);
                setActionMessage("Contract saved. Linked collection and test drafts are ready.");setTab("Explore");
                return saved;
              }, ["specs"])}>Save selected contract</button>
            <button onClick={() => setSource(savedSource)}>
              Load selected
            </button>
          </div>
        </Panel>
      </div>}
      {tab === "Explore" && <div className="contract-explorer">
      <Panel
        title="Endpoint preview"
        action={<button aria-pressed={showEndpointDetails} onClick={() => setShowEndpointDetails((show) => !show)}>
          {showEndpointDetails ? "Show Swagger UI" : "Show endpoint details"}
        </button>}
      >
        {dirty && <p className="workspace-dirty-message">Unsaved preview. Save this contract before running operations.</p>}
        {sourceError && display && <p className="error">Showing last valid preview. Fix the source before executing.</p>}
        {showEndpointDetails
          ? <EndpointBrowser document={display} onUseUrl={setUrl} />
          : display
            ? <SwaggerPreview document={display} focus={operationFocus || explorerFocus} execution={{ spec: active, profiles: (data.environments || []).filter(p => p.scope === "environment"), enabled: !!spec && !isHistorical && !dirty && previewReady && canCollect }} />
            : <p className="muted">Enter a valid OpenAPI contract to open Swagger UI.</p>}
      </Panel>
      </div>}
      </div>
      {tab === "Changes" && <Panel title="Compare complete contract files"><ContractCompare source={source} document={preview} contracts={data.specs||[]} currentId={spec?.id} onOperation={openOperation}/></Panel>}
      {tab !== "Changes" && <div hidden={tab !== "Governance" && isHistorical}>
        <Panel
          title="Contract review"
          action={<Badge tone={statusTone}>{isHistorical ? "HISTORICAL" : spec?.status || "DRAFT"}</Badge>}
        >
          <h2>{preview?.info?.title || "Enter a valid API contract"}</h2>
          <p className="muted">
            Version {preview?.info?.version || "—"} · {operations.length} operations
          </p>
          <div className="toolbar">
            <button disabled={!spec||isHistorical||dirty||actionBusy||!canEdit} title={dirty?"Save the current YAML first":!spec?"Select a saved contract first":isHistorical?"Historical revisions are read-only":!canEdit?"Developer or administrator role required":"Return the selected saved contract to DRAFT"} onClick={()=>void action("draft")}>Edit as draft</button>
            <button disabled={!spec||isHistorical||dirty||actionBusy||!canEdit||!["DRAFT","REJECTED"].includes(spec?.status||"DRAFT")} title={dirty?"Save the current YAML first":!["DRAFT","REJECTED"].includes(spec?.status||"DRAFT")?"Only draft or rejected contracts can request review":undefined} onClick={()=>void action("IN_REVIEW")}>Request review</button>
            <button disabled={!spec||isHistorical||dirty||actionBusy||!canApprove||spec.status!=="IN_REVIEW"} title={!canApprove?"Reviewer or administrator role required":spec?.status!=="IN_REVIEW"?"Only contracts in review can be approved":"Approve the contract currently in review"} onClick={()=>void action("APPROVED")}><Check size={15}/> Approve</button>
            <button disabled={!spec||isHistorical||dirty||actionBusy||!canCollect} title={dirty?"Save the current YAML first":!canCollect?"Developer, tester or administrator role required":undefined} onClick={()=>void action("collection")}>Create collection</button>
          </div>
          {dirty&&<p className="workspace-dirty-message">You are previewing unsaved YAML. Import as a new API or save the selected contract before using review and collection actions.</p>}
          <button onClick={() => run(async () => setResult(await post("/workspace/lint", {source})), [])}>Lint</button>
          <details><summary>Standalone GET check</summary>
          <Field label="Try-it URL">
            <input value={url} onChange={(e) => setUrl(e.target.value)} />
          </Field>
          <button
            onClick={() =>
              run(async () =>
                setResult(
                  await post("/client/send", {
                    method: "GET",
                    url,
                    headers: {},
                  }),
                ),
              )
            }
          >
            <Play size={15} /> Send GET
          </button>
          </details>
        </Panel>
      </div>}
      {active && tab === "Changes" && <RevisionEvidence spec={active} collections={data.collections || []}
        tests={data.tests || []} runs={data.runs || []} openOperation={openOperation} />}
      {result !== null && <Panel title="Results"><JsonView value={result} /></Panel>}
    </>
  );
}
export { default as Client } from "./RequestStudio";
export function TestLibrary({ data, spec, run, edit, reload }: PageProps) {
  const [search, setSearch] = useState(""),
    [type, setType] = useState(""),
    [result, setResult] = useState<unknown>(null),
    [selected, setSelected] = useState<string[]>([]),
    [base, setBase] = useState("https://httpbin.org"),
    [executionVariables, setExecutionVariables] = useState("{}"),
    [testEnvironmentId, setTestEnvironmentId] = useState(""),
    [tab, setTab] = useState("Cases"),
    [sortKey, setSortKey] = useState<"title" | "status" | "lastRun">("title"),
    [sortDir, setSortDir] = useState<"asc" | "desc">("asc");
  useEffect(() => { setSelected([]); setResult(null); }, [spec?.id]);
  const scoped = (kind: string) => (data[kind] || []).filter(row => (!row.contractHash || !spec?.contractHash || row.contractHash===spec.contractHash) && (row.specId === spec?.id || (!row.specId && (row.caseIds || []).some((id: string) => data.tests?.some(t => t.id === id && t.specId === spec?.id)))));
  useEffect(()=>{const environment=data.environments?.find(e=>e.id===testEnvironmentId);const value=environment?.values?.find((v:Row)=>v.key==="baseUrl"&&v.enabled!==false&&!v.secret)?.value;if(value)setBase(value);},[testEnvironmentId,data.environments]);
  function executionEnv() {
    const extra = JSON.parse(executionVariables);
    if (!extra || typeof extra !== "object" || Array.isArray(extra) || Object.values(extra).some(v=>typeof v!=="string")) throw new Error("Execution variables must be a JSON object of string values");
    const global=data.environments?.find(e=>e.scope==="global");
    return {...extra,baseUrl:base,...(testEnvironmentId?{environmentId:testEnvironmentId}:{}),...(global?{globalProfileId:global.id}:{})};
  }
  const visibleIds = new Set(scoped("tests").map(t => t.id));
  const selectedIds = selected.filter(id => visibleIds.has(id));
  const rows = scoped("tests").filter(
    (t) =>
      (!type || t.type === type) &&
      pretty(t).toLowerCase().includes(search.toLowerCase()),
  );
  // Execution evidence comes only from real runs, newest first. A case with
  // no run is "Not run yet" — never shown as passed.
  const scopedRuns = (data.runs || []).filter(r => r.specId === spec?.id || visibleIds.has(r.caseId));
  const lastRunByCase = new Map<string, Row>();
  for (const r of scopedRuns) {
    if (!lastRunByCase.has(r.caseId)) lastRunByCase.set(r.caseId, r);
  }
  const passedRuns = scopedRuns.filter(r => r.status === "PASS").length;
  const failedRuns = scopedRuns.filter(r => r.status === "FAIL").length;
  const neverRun = scoped("tests").filter(t => !lastRunByCase.has(t.id)).length;
  const evidenceTone = (status: string) =>
    status === "PASS" || status === "Passed" ? "green" : status === "FAIL" || status === "Failed" ? "red" : "neutral";
  const evidenceLabel = (status: string) =>
    status === "PASS" ? "Passed" : status === "FAIL" ? "Failed" : status;
  const sortValue = (r: Row) =>
    sortKey === "title" ? String(r.title || "") : sortKey === "status" ? String(r.status || "") : String(lastRunByCase.get(r.id)?.updatedAt || "");
  const sortedRows = [...rows].sort((a, b) => {
    const va = sortValue(a), vb = sortValue(b);
    return sortDir === "asc" ? va.localeCompare(vb) : vb.localeCompare(va);
  });
  function toggleSort(key: "title" | "status" | "lastRun") {
    if (sortKey === key) setSortDir((d) => (d === "asc" ? "desc" : "asc"));
    else { setSortKey(key); setSortDir("asc"); }
  }
  function newManualCase() {
    edit("tests", {
      title: "Manual test",
      specId: spec?.id,
      specRevision: spec?.revision,
      type: "positive",
      priority: "Medium",
      status: "Draft",
      operation: "GET /get",
      tags: [],
      steps: [],
      request: {
        method: "GET",
        url: "{{baseUrl}}/get",
        headers: {},
        body: "",
      },
      expectedStatus: 200,
      expectedBodyContains: "",
    });
  }
  const sortHeader = (key: "title" | "status" | "lastRun", label: string) => (
    <button className="linkish" aria-label={"Sort by " + label} onClick={() => toggleSort(key)}>
      {label} {sortKey === key ? (sortDir === "asc" ? "↑" : "↓") : ""}
    </button>
  );
  return (
    <>
      <PageHeader
        eyebrow="Quality · Test Library"
        title="Test Library"
        description={spec ? `Cases, suites, plans and execution evidence for ${spec.name || "the selected contract"}.` : "Select a contract to scope its cases, suites, plans and runs."}
        actions={<>
          <button onClick={newManualCase}>
            <Plus size={15} /> Manual case
          </button>
          <button
            className="primary"
            disabled={!spec}
            title={!spec ? "Select a saved contract first" : undefined}
            onClick={() => run(() => post("/tests/generate/" + spec!.id))}
          >
            <Sparkles size={16} /> Generate from API
          </button>
        </>}
      />
      <TestGeneration data={data} spec={spec} reload={reload}/>
      <div className="stat-grid">
        <Stat label="Cases" value={scoped("tests").length} icon={<FlaskConical size={16} />} />
        <Stat label="Executed runs" value={scopedRuns.length} icon={<Play size={16} />} />
        <Stat label="Passed runs" value={passedRuns} tone={passedRuns ? "green" : "neutral"} icon={<CheckCircle2 size={16} />} />
        <Stat label="Failed runs" value={failedRuns} tone={failedRuns ? "red" : "neutral"} icon={<XCircle size={16} />} />
        <Stat label="Never run" value={neverRun} tone={neverRun ? "amber" : "neutral"} icon={<Circle size={16} />} delta={neverRun ? "No execution evidence yet" : undefined} />
      </div>
      <Tabs
        tabs={[
          { id: "Cases", label: "Cases", count: scoped("tests").length },
          { id: "Suites", label: "Suites", count: scoped("suites").length },
          { id: "Plans", label: "Plans", count: scoped("plans").length },
          { id: "Runs", label: "Runs", count: scopedRuns.length },
        ]}
        active={tab}
        onChange={setTab}
      />
      {tab === "Cases" ? (
        <Panel title="Cases" action={<Badge>{rows.length} shown</Badge>}>
          <div className="two-cols compact">
            <Field label="Saved execution environment"><select aria-label="Test execution environment" value={testEnvironmentId} onChange={e=>setTestEnvironmentId(e.target.value)}><option value="">Session variables only</option>{(data.environments||[]).filter(e=>e.scope==="environment").map(e=><option key={e.id} value={e.id}>{e.name}</option>)}</select></Field>
            <Field label="Execution variables (session only, JSON)"><input aria-label="Execution variables" type="password" value={executionVariables} onChange={e=>setExecutionVariables(e.target.value)} placeholder='{"bearerToken":"..."}' autoComplete="off"/></Field>
          </div>
          <div className="toolbar">
            <SearchField
              value={search}
              onChange={setSearch}
              placeholder="Search API, operation, tag, Jira key…"
            />
            <select aria-label="Test type" value={type} onChange={(e) => setType(e.target.value)}>
              <option value="">All types</option>
              {["positive", "negative", "boundary", "security"].map((t) => (
                <option key={t}>{t}</option>
              ))}
            </select>
            <input
              aria-label="Test base URL"
              value={base}
              onChange={(e) => setBase(e.target.value)}
            />
            <button
              title={selectedIds.length === 0 ? "Select at least one case first" : undefined}
              onClick={() =>
                run(async () => {
                  const results = [];
                  for (const id of selectedIds)
                    results.push(
                      await post("/tests/" + id + "/run", executionEnv()),
                    );
                  setResult(results);
                })
              }
            >
              Run selected ({selectedIds.length})
            </button>
          </div>
          <BranchRunPanel caseIds={selectedIds} baseUrl={base} />
          <p className="muted">
            Generated cases are editable drafts. Review payloads, boundary
            values and expected statuses before execution. Regeneration
            preserves existing edits.
          </p>
          {rows.length === 0 ? (
            <EmptyState
              title={search || type ? "No cases match your filters" : "No test cases yet"}
              body={search || type ? "Try a different search or type — or clear the filters to see every case." : "Generate cases from the selected API, or add a manual case."}
              action={search || type
                ? <button onClick={() => { setSearch(""); setType(""); }}>Clear search and filters</button>
                : <button className="primary" onClick={newManualCase}><Plus size={15} /> Manual case</button>}
            />
          ) : (
            <div className="table-scroll">
              <table className="data-table">
                <thead>
                  <tr>
                    <th aria-label="Select"><span className="muted">{selectedIds.length} selected</span></th>
                    <th aria-sort={sortKey === "title" ? (sortDir === "asc" ? "ascending" : "descending") : "none"}>{sortHeader("title", "Case")}</th>
                    <th>Type</th>
                    <th>Priority</th>
                    <th aria-sort={sortKey === "status" ? (sortDir === "asc" ? "ascending" : "descending") : "none"}>{sortHeader("status", "Status")}</th>
                    <th aria-sort={sortKey === "lastRun" ? (sortDir === "asc" ? "ascending" : "descending") : "none"}>{sortHeader("lastRun", "Last run")}</th>
                    <th>Jira</th>
                    <th>Actions</th>
                  </tr>
                </thead>
                <tbody>
                  {sortedRows.map((r) => {
                    const lastRun = lastRunByCase.get(r.id);
                    return (
                      <tr key={r.id}>
                        <td>
                          <input
                            aria-label={"Select " + r.title}
                            type="checkbox"
                            checked={selected.includes(r.id)}
                            onChange={(e) =>
                              setSelected((s) =>
                                e.target.checked
                                  ? [...s, r.id]
                                  : s.filter((id) => id !== r.id),
                              )
                            }
                          />
                        </td>
                        <td title={String(r.title || "")}>
                          <button className="linkish" style={{ display: "block", textAlign: "left", maxWidth: 320, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }} onClick={() => edit("tests", r)}>{r.title}</button>
                          <div><code className="muted" title={String(r.operation || "")}>{r.operation || "—"}</code></div>
                        </td>
                        <td>{r.type}</td>
                        <td>{r.priority}</td>
                        <td>
                          <Badge tone={evidenceTone(String(r.status || ""))}>{r.status}</Badge>
                        </td>
                        <td>
                          {lastRun ? (
                            <>
                              <Badge tone={evidenceTone(String(lastRun.status))}>{evidenceLabel(String(lastRun.status))}</Badge>
                              <div className="muted"><small>{lastRun.updatedAt || ""}</small></div>
                            </>
                          ) : (
                            <Badge tone="neutral">Not run yet</Badge>
                          )}
                        </td>
                        <td title={String(r.linkedJiraKey || "")}>{r.linkedJiraKey || "—"}</td>
                        <td>
                          <div className="row-actions">
                            <button
                              title="Run case"
                              aria-label={"Run " + r.title}
                              onClick={() =>
                                run(async () =>
                                  setResult(
                                    await post("/tests/" + r.id + "/run", executionEnv()),
                                  ),
                                )
                              }
                            >
                              <Play size={13} />
                            </button>
                            <button
                              title="Clone"
                              aria-label={"Clone " + r.title}
                              onClick={() => {
                                const c: Row = { ...r, title: r.title + " (copy)" };
                                delete c.id;
                                delete c.revision;
                                delete c.fingerprint;
                                edit("tests", c);
                              }}
                            >
                              <Copy size={13} />
                            </button>
                            <button
                              onClick={() =>
                                run(async () =>
                                  setResult(
                                    await request("/records/tests/" + r.id + "/versions"),
                                  ),
                                )
                              }
                            >
                              History
                            </button>
                            <button
                              onClick={() =>
                                run(() =>
                                  post(
                                    "/records/tests/" +
                                      r.id +
                                      "/restore/" +
                                      prompt("Revision to restore", "1"),
                                  ),
                                )
                              }
                            >
                              Restore
                            </button>
                          </div>
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
          <div className="toolbar">
            <a className="button" href="/api/tests/workbook">
              Excel export
            </a>
            <label className="button">
              Excel import
              <input
                type="file"
                accept=".xlsx"
                hidden
                onChange={(e) => {
                  const f = e.target.files?.[0];
                  if (f)
                    run(async () => {
                      const form = new FormData();
                      form.append("file", f);
                      setResult(
                        await request("/tests/workbook", {
                          method: "POST",
                          body: form,
                        }),
                      );
                    });
                }}
              />
            </label>
            {["json", "csv", "postman", "junit", "cucumber"].map((f) => (
              <a className="button" key={f} href={"/api/tests/export/" + f}>
                <Download size={14} />
                {f}
              </a>
            ))}
            <label className="button">
              Import JSON
              <input
                type="file"
                accept=".json"
                hidden
                onChange={(e) => {
                  const f = e.target.files?.[0];
                  if (f)
                    run(async () => {
                      const cases = JSON.parse(await f.text());
                      if (!Array.isArray(cases))
                        throw new Error("Expected an array of test cases");
                      for (const c of cases) {
                        delete c.id;
                        delete c.revision;
                        await save("tests", { ...c, specId: spec?.id, specRevision: spec?.revision });
                      }
                    });
                }}
              />
            </label>
          </div>
        </Panel>
      ) : tab === "Runs" ? (
        <Panel title="Execution history" action={<Badge>{scopedRuns.length} runs</Badge>}>
          <RunComparison runs={scopedRuns} />
          {scopedRuns.length === 0 ? (
            <EmptyState
              title="No executions yet"
              body="Run a case or a suite to see execution evidence here. Cases that have never run are never shown as passed."
              action={<button onClick={() => setTab("Cases")}>Go to cases</button>}
            />
          ) : (
            <VirtualList
              items={scopedRuns}
              rowHeight={56}
              renderRow={(r) => (
                <div style={{ display: "flex", alignItems: "center", gap: 12, height: "100%", borderBottom: "1px solid var(--border)", padding: "0 4px" }}>
                  <Badge tone={evidenceTone(String(r.status))}>{evidenceLabel(String(r.status))}</Badge>
                  <code title={String(r.caseId || "")} style={{ overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap", flex: 1, minWidth: 0 }}>{r.caseId}</code>
                  <span className="muted"><small>rev {r.caseRevision ?? "—"}</small></span>
                  <span className="muted"><small>{r.updatedAt || ""}</small></span>
                  <button onClick={() => setResult(r)}>Details</button>
                </div>
              )}
            />
          )}
        </Panel>
      ) : (
        <Panel title={tab} action={<Badge>{scoped(tab.toLowerCase()).length}</Badge>}>
          <Records
            rows={scoped(tab.toLowerCase())}
            columns={["name", "sprint", "caseIds"]}
            actions={(r) => (
              <button
                onClick={() =>
                  run(async () =>
                    setResult(
                      await post(
                        "/tests/suite/" +
                          tab.toLowerCase() +
                          "/" +
                          r.id +
                          "/run",
                        executionEnv(),
                      ),
                    ),
                  )
                }
              >
                Run {tab.slice(0, -1)}
              </button>
            )}
            onEdit={(r) => edit(tab.toLowerCase(), r)}
            onAdd={() =>
              edit(tab.toLowerCase(), {
                name: "New " + tab.slice(0, -1),
                sprint: "",
                caseIds: selectedIds,
                specId: spec?.id,
                specRevision: spec?.revision,
              })
            }
          />
        </Panel>
      )}
      {result !== null && (
        <Panel title="Case evidence and versions">
          <JsonView value={result} />
        </Panel>
      )}
    </>
  );
}
export function Capacity({ data, run, edit }: PageProps) {
  const [sprintId, setSprint] = useState(""),
    [capacity, setCapacity] = useState<Row[]>([]),
    [tab, setTab] = useState("Matrix"),
    [report, setReport] = useState<unknown>(null),
    [loadError, setLoadError] = useState(""),
    [reloadTick, setReloadTick] = useState(0);
  const sprint =
    data.sprints?.find((s) => s.id === sprintId) || data.sprints?.[0];
  useEffect(() => {
    if (sprint)
      request("/capacity/" + sprint.id)
        .then((rows) => { setCapacity(rows); setLoadError(""); })
        .catch((e) => setLoadError(String(e)));
  }, [sprint, data.team, data.leaves, data.holidays, data.stories, reloadTick]);
  const defaults: Record<string, Row> = {
    team: {
      name: "New member",
      role: "Dev",
      region: "USA",
      hoursPerDay: 8,
      allocation: 100,
    },
    sprints: {
      name: "New sprint",
      start: "2026-11-02",
      end: "2026-11-13",
      hoursPerPoint: 8,
    },
    leaves: {
      name: data.team?.[0]?.name || "",
      from: "2026-11-02",
      to: "2026-11-02",
      type: "Leave",
    },
    holidays: { date: "2026-11-26", region: "USA", name: "Regional holiday" },
    stories: {
      key: "NEW-1",
      summary: "New story",
      priority: "Medium",
      status: "To Do",
      sprint: sprint?.name || "",
      devPoints: 0,
      testPoints: 0,
      developer: "",
      tester: "",
    },
  };
  const devTeam = capacity.filter((r) => r.role === "Dev");
  const testTeam = capacity.filter((r) => r.role === "Test");
  const devCapacity = devTeam.reduce((s, r) => s + r.capacity, 0);
  const devCommitted = devTeam.reduce((s, r) => s + r.committed, 0);
  const testCapacity = testTeam.reduce((s, r) => s + r.capacity, 0);
  const testCommitted = testTeam.reduce((s, r) => s + r.committed, 0);
  const overCapacity = capacity.filter((r) => r.utilization > 100);
  return (
    <>
      <PageHeader
        eyebrow="Development · Team Capacity"
        title="Team Capacity"
        description={sprint ? `${sprint.name} · ${sprint.start} — ${sprint.end} · ${sprint.hoursPerPoint || 8} hours per point` : "Pick a sprint to see who is available and what is committed."}
      />
      <div className="toolbar spread">
        <div className="toolbar">
          <span className="section-label">Sprint</span>
          <select
            aria-label="Sprint"
            value={sprint?.id || ""}
            onChange={(e) => setSprint(e.target.value)}
          >
            {data.sprints?.map((s) => (
              <option key={s.id} value={s.id}>
                {s.name} · {s.start} — {s.end}
              </option>
            ))}
          </select>
        </div>
        <div className="toolbar">
          <a className="button" href="/api/capacity/workbook/template">
            <Download size={15} /> Download template
          </a>
          <label className="button">
            <Upload size={15} /> Upload Excel
            <input
              type="file"
              accept=".xlsx"
              hidden
              onChange={(e) => {
                const f = e.target.files?.[0];
                if (f)
                  run(async () => {
                    const form = new FormData();
                    form.append("file", f);
                    setReport(
                      await request("/capacity/workbook", {
                        method: "POST",
                        body: form,
                      }),
                    );
                  });
              }}
            />
          </label>
          <a className="button" href="/api/capacity/workbook/export">
            Export Excel
          </a>
          <button
            onClick={() =>
              download(
                "capacity.csv",
                "Name,Role,Region,Hours,Capacity,Committed\n" +
                  capacity
                    .map((r) =>
                      [
                        r.name,
                        r.role,
                        r.region,
                        r.hours,
                        r.capacity,
                        r.committed,
                      ]
                        .map((v) => '"' + String(v).replace(/"/g, '""') + '"')
                        .join(","),
                    )
                    .join("\n"),
                "text/csv",
              )
            }
          >
            CSV
          </button>
        </div>
      </div>
      <div className="stat-grid">
        <Stat label="Dev capacity · points" value={devCapacity.toFixed(1)} icon={<Users size={16} />} />
        <Stat label="Dev committed · points" value={devCommitted.toFixed(1)} tone={devCommitted > devCapacity ? "red" : "neutral"} delta={devCommitted > devCapacity ? "Over capacity" : undefined} />
        <Stat label="Test capacity · points" value={testCapacity.toFixed(1)} icon={<Users size={16} />} />
        <Stat label="Test committed · points" value={testCommitted.toFixed(1)} tone={testCommitted > testCapacity ? "red" : "neutral"} delta={testCommitted > testCapacity ? "Over capacity" : undefined} />
      </div>
      {loadError && (
        <ErrorState
          title="Capacity could not be loaded"
          detail={loadError}
          retry={() => { setLoadError(""); setReloadTick((t) => t + 1); }}
        />
      )}
      {overCapacity.length > 0 && (
        <p role="status">
          <Badge tone="red">{overCapacity.length} over capacity</Badge>{" "}
          <span className="muted">
            {overCapacity.map((r) => r.name).join(", ")} {overCapacity.length === 1 ? "is" : "are"} committed above 100% utilisation in this sprint.
          </span>
        </p>
      )}
      <Tabs
        tabs={["Matrix", "Stories", "Team", "Sprints", "Leaves", "Holidays"].map((t) => ({
          id: t,
          label: t,
          count: t === "Matrix" ? undefined : (data[t.toLowerCase()] || []).length,
        }))}
        active={tab}
        onChange={setTab}
      />
      {tab === "Matrix" ? (
        <>
          <Panel title="Capacity vs. commitment" action={<Badge tone={overCapacity.length ? "red" : "green"}>{overCapacity.length ? overCapacity.length + " over" : "Within capacity"}</Badge>}>
            <button
              disabled={!sprint}
              title={!sprint ? "Select a sprint first" : undefined}
              onClick={() =>
                run(async () =>
                  setReport(await post("/capacity/" + sprint!.id + "/notify")),
                )
              }
            >
              Propose Friday follow-up if over capacity
            </button>
            <p className="muted">
              Points = available hours ÷ {sprint?.hoursPerPoint || 8} hours per
              point. Weekends, leave and regional holidays reduce availability.
            </p>
            {capacity.length === 0 && !loadError ? (
              <EmptyState
                title="No capacity rows for this sprint"
                body="Add team members, sprints, leaves and holidays — or upload the Excel workbook — and the matrix fills in here."
              />
            ) : (
              <>
                <Records
                  rows={capacity}
                  columns={[
                    "name",
                    "role",
                    "region",
                    "hours",
                    "capacity",
                    "committed",
                    "utilization",
                  ]}
                />
                {capacity.map((r) => (
                  <div className="capacity-bar" key={r.name}>
                    <span>{r.name}</span>
                    <div className="progress">
                      <i
                        className={r.utilization > 100 ? "over" : ""}
                        style={{ width: Math.min(r.utilization, 100) + "%" }}
                      />
                    </div>
                    <Badge tone={r.utilization > 100 ? "red" : "green"}>
                      {r.utilization}%
                    </Badge>
                  </div>
                ))}
              </>
            )}
          </Panel>
          <Panel title="Availability heatmap">
            <p className="muted">
              <span className="heat-cell available" style={{ display: "inline-block", width: 18, height: 18, verticalAlign: "middle" }}>8</span>{" "}
              Available hours ·{" "}
              <span className="heat-cell unavailable" style={{ display: "inline-block", width: 18, height: 18, verticalAlign: "middle" }}>—</span>{" "}
              Unavailable — hover a day for the reason.
            </p>
            {capacity.length === 0 && !loadError ? (
              <EmptyState
                title="No availability to show"
                body="The heatmap appears once capacity rows exist for the selected sprint."
              />
            ) : (
              <div className="table-scroll">
                <table>
                  <thead>
                    <tr>
                      <th>Team member</th>
                      {capacity[0]?.days.map((d: Row) => (
                        <th key={d.date}>{d.date.slice(5)}</th>
                      ))}
                    </tr>
                  </thead>
                  <tbody>
                    {capacity.map((r) => (
                      <tr key={r.name}>
                        <td>{r.name}</td>
                        {r.days.map((d: Row) => (
                          <td key={d.date}>
                            <div
                              title={d.date + " · " + d.reason}
                              className={
                                "heat-cell " +
                                (d.hours ? "available" : "unavailable")
                              }
                            >
                              {d.hours || "—"}
                            </div>
                          </td>
                        ))}
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </Panel>
        </>
      ) : (
        <Panel title={tab} action={<Badge>{(data[tab.toLowerCase()] || []).length}</Badge>}>
          <Records
            rows={data[tab.toLowerCase()] || []}
            columns={Object.keys(defaults[tab.toLowerCase()])}
            onEdit={(r) => edit(tab.toLowerCase(), r)}
            onAdd={() => edit(tab.toLowerCase(), defaults[tab.toLowerCase()])}
          />
        </Panel>
      )}
      {report !== null && (
        <Panel title="Import report">
          <JsonView value={report} />
        </Panel>
      )}
    </>
  );
}
export function Jira({ data, run, edit, reload, setPage }: PageProps) {
  const [jql, setJql] = useState("project = DEMO ORDER BY updated DESC"),
    [result, setResult] = useState<unknown>(null),
    [selected, setSelected] = useState<string[]>([]),
    [jiraId, setJiraId] = useState(""),
    [status, setStatus] = useState("To Do"),
    [storyFilter, setStoryFilter] = useState(""),
    [statusFilter, setStatusFilter] = useState("All"),
    [drawerStory, setDrawerStory] = useState<Row | null>(null),
    [drawerStatus, setDrawerStatus] = useState("To Do");
  const personal = (data.connections || []).filter((c) => c.provider === "jira");
  const shared = data.integrations?.filter((c) => c.provider === "jira") || [];
  const connections = [...personal, ...shared];
  const connection = connections.find(c => c.id === jiraId) || personal.find(c => c.state === "CONNECTED") || connections.find(c => c.enabled) || connections[0];
  const stories = data.stories || [];
  const counts = (s: string) => stories.filter((r) => r.status === s).length;
  const visibleStories = stories.filter((r) =>
    (statusFilter === "All" || r.status === statusFilter) &&
    (!storyFilter || pretty(r).toLowerCase().includes(storyFilter.toLowerCase())),
  );
  const statusTone = (s: string) =>
    s === "Done" ? "green" : s === "In Progress" ? "amber" : "blue";
  function openDrawer(r: Row) {
    setDrawerStory(r);
    setDrawerStatus(String(r.status || "To Do"));
  }
  useEffect(() => {
    if (!drawerStory) return;
    const onKey = (e: KeyboardEvent) => { if (e.key === "Escape") setDrawerStory(null); };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [drawerStory]);
  function newLocalStory() {
    edit("stories", {
      key: "NEW-1",
      summary: "New issue",
      priority: "Medium",
      status: "To Do",
      sprint: "",
      devPoints: 0,
      testPoints: 0,
    });
  }
  // Drawer relations are computed from data already on the page — nothing is
  // invented. Acceptance criteria render only when the record carries them.
  const drawerTests = drawerStory
    ? (data.tests || []).filter((t) => t.linkedJiraKey === drawerStory.key)
    : [];
  const drawerRuns = drawerStory
    ? (data.runs || []).filter((r) => r.id === drawerStory.runId || (drawerTests.some((t) => t.id === r.caseId) && r.status === "FAIL"))
    : [];
  const drawerApis = drawerTests.map((t) => {
    const spec = (data.specs || []).find((s) => s.id === t.specId);
    return { api: spec?.name || t.specId || "Unknown API", operation: t.operation || "—" };
  });
  const criteria = drawerStory?.acceptanceCriteria;
  const criteriaItems: string[] = Array.isArray(criteria)
    ? criteria.map((c: unknown) => String(c))
    : typeof criteria === "string"
      ? criteria.split("\n").map((s) => s.trim()).filter(Boolean)
      : [];
  const quickChecks = drawerStory
    ? [
        { ok: (Number(drawerStory.devPoints || 0) + Number(drawerStory.testPoints || 0)) > 0, label: "Points assigned", hint: "Dev and test points estimate the work." },
        { ok: !!drawerStory.sprint, label: "Sprint assigned", hint: "Stories without a sprint are not scheduled." },
        { ok: drawerTests.length > 0, label: "Linked tests", hint: "Tests carry the story key in their Jira link." },
        { ok: !!(drawerStory.developer || drawerStory.tester), label: "Owner assigned", hint: "A developer or tester owns delivery." },
        { ok: drawerStory.status !== "To Do" || drawerTests.length > 0, label: "Ready to start", hint: "In progress or backed by tests." },
      ]
    : [];
  return (
    <>
      <PageHeader
        eyebrow="Development · Jira"
        title="Jira"
        description="Search live Jira issues and manage local sprint stories. Local stories are stored independently — live search and approved issue creation are configured in Integration Hub."
        actions={<>
          <button onClick={newLocalStory}>
            <Plus size={15} /> New local story
          </button>
          <button
            onClick={() =>
              download(
                "stories.csv",
                "Key,Summary,Status\n" +
                  (data.stories || [])
                    .map((s) =>
                      [s.key, s.summary, s.status]
                        .map((v) => '"' + String(v).replace(/"/g, '""') + '"')
                        .join(","),
                    )
                    .join("\n"),
                "text/csv",
              )
            }
          >
            <Download size={15} /> Export CSV
          </button>
        </>}
      />
      <PersonalConnections connections={personal} providerFilter="jira" onChange={() => void reload(["connections"])} setPage={setPage} />
      <div className="stat-grid">
        <Stat label="To Do" value={counts("To Do")} tone="blue" icon={<ListChecks size={16} />} />
        <Stat label="In Progress" value={counts("In Progress")} tone="amber" icon={<ListChecks size={16} />} />
        <Stat label="Done" value={counts("Done")} tone="green" icon={<CheckCircle2 size={16} />} />
        <Stat label="Selected" value={selected.length} delta={selected.length ? "Ready for bulk update" : undefined} />
      </div>
      <Panel title="Jira search">
        {connections.length > 0 && <Field label="Jira connection">
          <select value={connection?.id || ""} onChange={event => setJiraId(event.target.value)}>
            {connections.map(c => <option key={c.id} value={c.id}>{c.owner ? "My · " : "Shared · "}{c.name}{c.state ? " · " + c.state : c.enabled ? "" : " · disabled"}</option>)}
          </select>
        </Field>}
        <label className="button">
          Import CSV
          <input
            type="file"
            accept=".csv"
            hidden
            onChange={(e) => {
              const f = e.target.files?.[0];
              if (f)
                run(async () =>
                  setResult(await post("/jira/csv", { csv: await f.text() })),
                );
            }}
          />
        </label>
        <div className="toolbar">
          <input
            aria-label="JQL"
            value={jql}
            onChange={(e) => setJql(e.target.value)}
          />
          <button
            disabled={!connection?.enabled}
            title={!connection?.enabled ? "Enable a Jira connection first" : undefined}
            onClick={() =>
              run(async () =>
                setResult(
                  await post("/integrations/" + connection!.id + "/jira/search", { jql }),
                ),
              )
            }
          >
            Run JQL
          </button>
          <button disabled={!connection?.enabled} title={!connection?.enabled ? "Enable a Jira connection first" : undefined} onClick={() => run(async () => {
            const account = await post("/integrations/" + connection!.id + "/jira/check");
            setResult({ connectedAs: account.displayName });
          })}>Test Jira connection</button>
        </div>
        <p className="muted">
          Local sprint stories are stored independently. Configure Jira in
          Integration Hub for live search and approved issue creation.
        </p>
      </Panel>
      <Panel title="Local sprint stories" action={<Badge>{visibleStories.length} shown</Badge>}>
        <div className="toolbar">
          <SearchField
            value={storyFilter}
            onChange={setStoryFilter}
            placeholder="Filter stories by key or summary…"
          />
          <div className="toolbar" role="group" aria-label="Filter by status">
            {["All", "To Do", "In Progress", "Done"].map((s) => (
              <button
                key={s}
                className="chip"
                aria-pressed={statusFilter === s}
                onClick={() => setStatusFilter(s)}
              >
                {s} · {s === "All" ? stories.length : counts(s)}
              </button>
            ))}
          </div>
        </div>
        {visibleStories.length === 0 ? (
          <EmptyState
            title={storyFilter || statusFilter !== "All" ? "No stories match this view" : "No local stories yet"}
            body={storyFilter || statusFilter !== "All" ? "Clear the filter to see every local story." : "Create a local story, import a CSV, or run a JQL search above."}
            action={storyFilter || statusFilter !== "All"
              ? <button onClick={() => { setStoryFilter(""); setStatusFilter("All"); }}>Clear filters</button>
              : <button className="primary" onClick={newLocalStory}><Plus size={15} /> New local story</button>}
          />
        ) : (
          <div className="table-scroll">
            <table className="data-table">
              <thead>
                <tr>
                  <th aria-label="Select"><span className="muted">{selected.length} selected</span></th>
                  <th>Key</th>
                  <th>Summary</th>
                  <th>Status</th>
                  <th>Priority</th>
                  <th className="num">Dev pts</th>
                  <th className="num">Test pts</th>
                  <th>Sprint</th>
                </tr>
              </thead>
              <tbody>
                {visibleStories.map((r) => (
                  <tr key={r.id}>
                    <td>
                      <input
                        type="checkbox"
                        aria-label={"Select " + r.key}
                        checked={selected.includes(r.id)}
                        onChange={(e) =>
                          setSelected((old) =>
                            e.target.checked
                              ? [...old, r.id]
                              : old.filter((x) => x !== r.id),
                          )
                        }
                      />
                    </td>
                    <td><code title={String(r.key || "")}>{r.key}</code></td>
                    <td title={String(r.summary || "")}>
                      <button
                        className="linkish"
                        style={{ display: "block", textAlign: "left", maxWidth: 420, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap", fontWeight: 600 }}
                        onClick={() => openDrawer(r)}
                      >
                        {r.summary}
                      </button>
                    </td>
                    <td><Badge tone={statusTone(String(r.status))}>{r.status}</Badge></td>
                    <td>{r.priority}</td>
                    <td className="num">{r.devPoints || 0}</td>
                    <td className="num">{r.testPoints || 0}</td>
                    <td title={String(r.sprint || "")}>{r.sprint || "—"}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        <p className="muted">Select a summary to open its detail drawer — acceptance criteria, related tests and APIs, related runs and quick checks.</p>
      </Panel>
      <Panel title="Bulk update local stories">
        <div className="toolbar">
          <span>{selected.length} selected</span>
          <select value={status} onChange={(e) => setStatus(e.target.value)}>
            {["To Do", "In Progress", "Done"].map((s) => (
              <option key={s}>{s}</option>
            ))}
          </select>
          <button
            title={selected.length === 0 ? "Select at least one story first" : undefined}
            onClick={() =>
              run(async () => {
                for (const id of selected)
                  await save("stories", {
                    ...data.stories.find((s) => s.id === id),
                    status,
                  });
                setSelected([]);
              })
            }
          >
            Apply status
          </button>
          <button
            onClick={() =>
              run(async () => {
                for (const test of data.runs?.filter(
                  (r) => r.status === "FAIL",
                ) || [])
                  await save("stories", {
                    key: "FAIL-" + test.id.slice(0, 6),
                    summary: "Investigate failed test " + test.caseId,
                    status: "To Do",
                    priority: "High",
                    runId: test.id,
                  });
              })
            }
          >
            Stories from failed runs
          </button>
        </div>
      </Panel>
      {result !== null && (
        <Panel title="Jira response">
          <JsonView value={result} />
        </Panel>
      )}
      {drawerStory && (
        <section
          role="dialog"
          aria-label={"Story " + drawerStory.key}
          style={{
            position: "fixed", top: 0, right: 0, bottom: 0, width: "min(480px, 100%)",
            background: "var(--panel)", borderLeft: "1px solid var(--border)",
            boxShadow: "var(--shadow-md)", zIndex: "var(--dp-z-modal)", overflowY: "auto", padding: 20,
          }}
        >
          <div style={{ display: "flex", alignItems: "flex-start", justifyContent: "space-between", gap: 12 }}>
            <div>
              <div style={{ display: "flex", gap: 8, alignItems: "center", flexWrap: "wrap" }}>
                <code>{drawerStory.key}</code>
                <Badge tone={statusTone(String(drawerStory.status))}>{drawerStory.status}</Badge>
                <Badge tone={drawerStory.priority === "High" ? "red" : "neutral"}>{drawerStory.priority}</Badge>
              </div>
              <h2 style={{ marginTop: 8 }}>{drawerStory.summary}</h2>
              <p className="muted">
                {drawerStory.sprint ? `Sprint ${drawerStory.sprint} · ` : ""}
                {drawerStory.devPoints || 0} Dev pts · {drawerStory.testPoints || 0} Test pts
                {drawerStory.developer ? ` · Dev: ${drawerStory.developer}` : ""}
                {drawerStory.tester ? ` · Tester: ${drawerStory.tester}` : ""}
              </p>
            </div>
            <button aria-label="Close story details" onClick={() => setDrawerStory(null)}><X size={16} /></button>
          </div>
          <div style={{ display: "grid", gap: 20, marginTop: 20 }}>
            <div>
              <span className="section-label">Description</span>
              {typeof drawerStory.description === "string" && drawerStory.description
                ? <p>{drawerStory.description}</p>
                : <p className="muted">No description recorded for this story.</p>}
            </div>
            <div>
              <span className="section-label">Acceptance criteria</span>
              {criteriaItems.length ? (
                <ul style={{ margin: "8px 0", paddingLeft: 20 }}>
                  {criteriaItems.map((c, i) => <li key={i}>{c}</li>)}
                </ul>
              ) : (
                <>
                  <p className="muted">No acceptance criteria recorded for this story.</p>
                  <button onClick={() => edit("stories", drawerStory)}>Add acceptance criteria</button>
                </>
              )}
            </div>
            <div>
              <span className="section-label">Related tests · {drawerTests.length}</span>
              {drawerTests.length ? (
                <div style={{ display: "grid", gap: 8, marginTop: 8 }}>
                  {drawerTests.map((t) => {
                    const lastRun = (data.runs || []).find((r) => r.caseId === t.id);
                    return (
                      <div key={t.id} style={{ display: "flex", gap: 8, alignItems: "center", borderBottom: "1px solid var(--border)", paddingBottom: 8 }}>
                        <span style={{ flex: 1, minWidth: 0, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }} title={String(t.title || "")}>{t.title}</span>
                        <Badge tone={t.status === "PASS" ? "green" : t.status === "FAIL" ? "red" : "neutral"}>{t.status}</Badge>
                        {lastRun
                          ? <Badge tone={lastRun.status === "PASS" ? "green" : lastRun.status === "FAIL" ? "red" : "neutral"}>Last run: {lastRun.status}</Badge>
                          : <Badge tone="neutral">Not run yet</Badge>}
                      </div>
                    );
                  })}
                </div>
              ) : (
                <p className="muted">No tests link this story key. Tests carry the key in their Jira link.</p>
              )}
            </div>
            <div>
              <span className="section-label">Related APIs · {drawerApis.length}</span>
              {drawerApis.length ? (
                <ul style={{ margin: "8px 0", paddingLeft: 20 }}>
                  {drawerApis.map((a, i) => <li key={i}><code>{a.operation}</code> <span className="muted">· {a.api}</span></li>)}
                </ul>
              ) : (
                <p className="muted">No linked test operations — related APIs appear once tests link this story.</p>
              )}
            </div>
            <div>
              <span className="section-label">Related runs · {drawerRuns.length}</span>
              {drawerRuns.length ? (
                <div style={{ display: "grid", gap: 8, marginTop: 8 }}>
                  {drawerRuns.map((r) => (
                    <div key={r.id} style={{ display: "flex", gap: 8, alignItems: "center" }}>
                      <Badge tone={r.status === "PASS" ? "green" : r.status === "FAIL" ? "red" : "neutral"}>{r.status}</Badge>
                      <code style={{ overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap", flex: 1, minWidth: 0 }} title={String(r.caseId || "")}>{r.caseId}</code>
                      <span className="muted"><small>{r.updatedAt || ""}</small></span>
                    </div>
                  ))}
                </div>
              ) : (
                <p className="muted">No runs linked to this story.</p>
              )}
            </div>
            <div>
              <span className="section-label">Related code</span>
              <p className="muted">Code links come from pull requests that mention this story key. Browse pull requests on the GitHub page.</p>
              <button onClick={() => setPage("GitHub")}>Open GitHub <ArrowRight size={14} /></button>
            </div>
            <div>
              <span className="section-label">Quick checks — rule-based, not an AI model</span>
              <div style={{ display: "grid", gap: 8, marginTop: 8 }}>
                {quickChecks.map((c) => (
                  <div key={c.label} style={{ display: "flex", gap: 8, alignItems: "flex-start" }}>
                    {c.ok ? <CheckCircle2 size={16} color="var(--success)" /> : <XCircle size={16} color="var(--error)" />}
                    <span><strong>{c.label}</strong> <span className="muted">— {c.hint}</span></span>
                  </div>
                ))}
              </div>
            </div>
            <div>
              <span className="section-label">AI analysis</span>
              <p className="muted">AI analysis runs in the AI workspace with this story as context. No analysis has been generated here.</p>
              <button onClick={() => setPage("AI Copilot")}><Bot size={15} /> Open in AI Copilot</button>
            </div>
            <div style={{ display: "flex", gap: 8, flexWrap: "wrap", borderTop: "1px solid var(--border)", paddingTop: 16 }}>
              <select aria-label="Story status" value={drawerStatus} onChange={(e) => setDrawerStatus(e.target.value)}>
                {["To Do", "In Progress", "Done"].map((s) => (
                  <option key={s}>{s}</option>
                ))}
              </select>
              <button
                onClick={() =>
                  run(async () => {
                    await save("stories", { ...drawerStory, status: drawerStatus });
                    setDrawerStory({ ...drawerStory, status: drawerStatus });
                  })
                }
              >
                Apply status
              </button>
              <button className="primary" onClick={() => edit("stories", drawerStory)}>Edit story</button>
              <button onClick={() => setDrawerStory(null)}>Close</button>
            </div>
          </div>
        </section>
      )}
    </>
  );
}
export function Architecture({ data, spec, run, edit }: PageProps) {
  const [source, setSource] = useState(
      "flowchart TD\n Client --> Gateway\n Gateway --> Orders\n Gateway --> Payments\n Orders --> Database\n Payments --> Database",
    ),
    [error, setError] = useState(""),
    [zoom, setZoom] = useState(1);
  const container = useRef<HTMLDivElement>(null);
  useEffect(() => {
    let active = true;
    const timer = setTimeout(async () => {
      try {
        const { default: mermaid } = await import("mermaid");
        mermaid.initialize({
          startOnLoad: false,
          securityLevel: "strict",
          theme: "neutral",
        });
        const { svg } = await mermaid.render("diagram-" + Date.now(), source);
        if (active && container.current) {
          container.current.innerHTML = svg;
          setError("");
        }
      } catch {
        if (active)
          setError("Diagram syntax is invalid. Check the Mermaid source.");
      }
    }, 350);
    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [source]);
  const operations = Object.keys(spec?.document?.paths || {}).length;
  return (
    <>
      <PageHeader
        eyebrow="Architecture · Architecture"
        title="Architecture"
        description="Diagram the system from the selected API and keep the saved catalog beside it."
      />
      <div className="stat-grid">
        <Stat label="Saved diagrams" value={(data.diagrams || []).length} icon={<FileCode2 size={16} />} />
        <Stat label="Operations in selected API" value={operations} icon={<Layers size={16} />} />
      </div>
      <div className="two-cols">
        <Panel title="Diagram source">
          <textarea
            aria-label="Mermaid source"
            className="code tall"
            value={source}
            onChange={(e) => setSource(e.target.value)}
          />
          <div className="toolbar">
            <button
              onClick={() =>
                run(() =>
                  save("diagrams", { name: "Architecture diagram", source }),
                )
              }
            >
              Save diagram
            </button>
            <button
              onClick={() => {
                const paths = Object.keys(spec?.document?.paths || {});
                setSource(
                  "flowchart TD\n Client --> API" +
                    paths
                      .map(
                        (p, i) =>
                          `\n API --> Op${i}["${p.replace(/["<>]/g, "")}"]`,
                      )
                      .join(""),
                );
              }}
            >
              From API
            </button>
            <button
              onClick={() => download("architecture.mmd", source, "text/plain")}
            >
              Mermaid
            </button>
            <button
              onClick={() => {
                download(
                  "architecture.drawio",
                  exportDrawio(source),
                  "application/xml",
                );
              }}
            >
              draw.io export
            </button>
            <label className="button">
              Import
              <input
                hidden
                type="file"
                accept=".mmd,.drawio,.xml"
                onChange={async (e) => {
                  const f = e.target.files?.[0];
                  if (f) {
                    const text = await f.text();
                    if (text.trim().startsWith("<")) {
                      try {
                        setSource(await importDrawio(text));
                      } catch (error) {
                        setError(String(error));
                      }
                    } else setSource(text);
                  }
                }}
              />
            </label>
          </div>
          <small className="muted">
            draw.io export preserves Mermaid source and basic flowchart shapes.
            Import converts native nodes and edges; vendor-specific styling is
            not preserved.
          </small>
        </Panel>
        <Panel title="Live preview">
          <div className="diagram-toolbar" aria-label="Diagram view controls">
            <button aria-label="Zoom diagram out" onClick={() => setZoom(value => Math.max(.4, Number((value - .15).toFixed(2))))}>−</button>
            <span>{Math.round(zoom * 100)}%</span>
            <button aria-label="Zoom diagram in" onClick={() => setZoom(value => Math.min(2.5, Number((value + .15).toFixed(2))))}>+</button>
            <button onClick={() => setZoom(1)}>Reset</button>
            <button
              onClick={() => {
                const svg = container.current?.querySelector("svg");
                if (svg) download("architecture.svg", new XMLSerializer().serializeToString(svg), "image/svg+xml");
              }}
            >
              SVG
            </button>
          </div>
          {error && <p className="error">{error}</p>}
          <div className="diagram-canvas" role="region" aria-label="Interactive architecture diagram" tabIndex={0}>
            <div className="diagram diagram-zoom" ref={container} style={{ transform: `scale(${zoom})` }} />
          </div>
          <p className="muted small-note">Use the zoom controls or keyboard-focus the canvas and scroll to inspect large dependency graphs. SVG export reflects the current diagram source.</p>
        </Panel>
      </div>
      <div className="two-cols architecture-insights">
        <Panel title="API dependency inventory">
          {spec?.document?.paths ? (
            <div className="compact-list">
              {Object.entries(spec.document.paths).slice(0, 8).map(([path, operations]) => (
                <div className="compact-row" key={path}>
                  <code>{path}</code>
                  <Badge>{Object.keys(operations || {}).filter(method => ["get","post","put","patch","delete"].includes(method)).join(" · ").toUpperCase() || "API"}</Badge>
                </div>
              ))}
              {Object.keys(spec.document.paths).length > 8 && <p className="muted">Showing 8 of {Object.keys(spec.document.paths).length} endpoints.</p>}
            </div>
          ) : <Empty text="Load an API contract to derive dependency relationships from real endpoint definitions." />}
        </Panel>
        <Panel title="Architecture interpretation">
          <div className="compact-list">
            <div className="compact-row"><span>Diagram format</span><Badge tone="blue">Mermaid</Badge></div>
            <div className="compact-row"><span>Runtime service health</span><Badge tone="yellow">Not instrumented</Badge></div>
            <div className="compact-row"><span>Source security</span><Badge tone="green">Strict rendering</Badge></div>
          </div>
          <p className="muted">Generate a baseline from the selected contract, then edit the source to represent owned services, queues, databases and external dependencies. This view intentionally does not infer production health without observability evidence.</p>
        </Panel>
      </div>
      <Panel title="Saved diagrams" action={<Badge>{(data.diagrams || []).length}</Badge>}>
        <Records
          rows={data.diagrams || []}
          columns={["name", "updatedAt"]}
          onEdit={(r) => edit("diagrams", r)}
          actions={(r) => (
            <button onClick={() => setSource(r.source)}>Open</button>
          )}
        />
      </Panel>
    </>
  );
}
const providerDescriptions: Record<string, string> = {
  github: "Repositories, branches and pull requests",
  jira: "Issues, JQL and delivery workflows",
  devin: "Delegate engineering tasks to an AI agent",
  openai: "OpenAI-compatible chat completions",
  anthropic: "Claude via configurable API actions",
  azure: "Azure-hosted AI deployments",
  ollama: "Local models using your server allowlist",
  friday: "Local spaces, chat and workflow signals",
  stylus: "Stylus via a configured AI request",
  copilot: "Microsoft Copilot via a configured AI request",
  "github-copilot": "GitHub Copilot via a configured company endpoint",
  custom: "Extend the workspace with any HTTP API",
};
const connectorPresets: Record<string, Row> = {
  "Microsoft 365 Copilot gateway": {provider:"copilot", authType:"AUTHORIZATION", aiChatEnabled:true, testGenerationEnabled:true},
  "GitHub Copilot company gateway": {provider:"github-copilot", authType:"AUTHORIZATION", aiChatEnabled:true},
  "Internal Stylus gateway": {provider:"stylus", authType:"AUTHORIZATION", aiChatEnabled:true, testGenerationEnabled:true},
  "Devin sessions": {provider:"devin", baseUrl:"https://api.devin.ai", authType:"BEARER"},
  "OpenAI-compatible API": {provider:"openai", baseUrl:"https://api.openai.com", authType:"BEARER", chatPath:"/v1/chat/completions"},
  "Anthropic Messages": {provider:"anthropic", baseUrl:"https://api.anthropic.com", authType:"API_KEY", headerName:"x-api-key"},
  "Custom AI HTTP endpoint": {provider:"custom", authType:"AUTHORIZATION", aiChatEnabled:true, testGenerationEnabled:true},
};
export function Integrations({ data, run, edit, reload, setPage }: PageProps) {
  const [connectionId, setConnectionId] = useState("");
  const [selected, setSelected] = useState<Row | null>(null),
    [secret, setSecret] = useState(""),
    [secretName, setSecretName] = useState(""),
    [result, setResult] = useState<unknown>(null),
    [action, setAction] = useState(
      '{"method":"POST","path":"/v3/organizations/ORG_ID/sessions","body":{"prompt":"Review this API contract","max_acu_limit":2}}',
    ),
    [readPath, setReadPath] = useState("/");
  const [tab, setTab] = useState("Connections");
  // Connection Health is the single source of truth for live status. This
  // panel is only a compact summary that links there — never a second
  // competing health table (design note §9, dedupe).
  const allConnections = [...(data.connections || []), ...(data.integrations || [])];
  const connectedCount = allConnections.filter((c) => c.state === "CONNECTED" || c.enabled).length;
  const pendingApprovals = (data.events || []).filter((e) => e.status === "PENDING").length;
  function newConnector(preset?: { name: string; preset: Row }) {
    setSelected(preset
      ? { name: preset.name, baseUrl: "", enabled: false, secretRef: "", allowedRoles: ["ADMIN"], ...preset.preset }
      : {
          name: "New connector",
          provider: "custom",
          baseUrl: "https://example.com",
          enabled: false,
          authType: "BEARER",
          secretRef: "",
          allowedRoles: ["ADMIN"],
        });
  }
  return (
    <>
      <PageHeader
        eyebrow="Integrations · Integration Hub"
        title="Integration Hub"
        description="Your tools. One control plane. Manage authentication, scope connector access and review outbound actions."
        actions={<>
          <button className="primary" onClick={() => newConnector()}>
            <Plus size={16} /> Add connector
          </button>
        </>}
      />
      <PersonalConnections connections={data.connections || []} onChange={() => void reload(["connections"])} setPage={setPage} />
      <Panel
        title="Connection health"
        action={<button onClick={() => setPage("Connection Health")}>Open Connection Health <ArrowRight size={15} /></button>}
      >
        <div className="stat-grid">
          <Stat label="Connected" value={connectedCount} tone={connectedCount ? "green" : "neutral"} icon={<HeartPulse size={16} />} />
          <Stat label="Not connected" value={allConnections.length - connectedCount} tone={allConnections.length - connectedCount ? "amber" : "neutral"} />
          <Stat label="Pending approvals" value={pendingApprovals} tone={pendingApprovals ? "amber" : "neutral"} />
        </div>
        <p className="muted">
          Live status, last-tested time and plain-language error reasons live
          in Connection Health — this is only a summary.
        </p>
      </Panel>
      <Panel title="Connector presets">
        <div className="connector-presets">
          {Object.entries(connectorPresets).map(([name, preset]) => <button key={name}
            onClick={() => newConnector({ name, preset })}>
            <PlugZap size={15} />{name}<ArrowRight size={14} />
          </button>)}
        </div>
        <p className="muted">Copilot and Stylus use an approved gateway. Devin sessions are proposed through the action console and approval queue.</p>
      </Panel>
      <Tabs
        tabs={[
          { id: "Connections", label: "Connections", count: (data.integrations || []).length },
          { id: "Credential vault", label: "Credential vault" },
          { id: "Approval queue", label: "Approval queue", count: pendingApprovals },
        ]}
        active={tab}
        onChange={setTab}
      />
      {tab === "Connections" ? (
        (data.integrations || []).length === 0 ? (
          <Panel title="Connections">
            <EmptyState
              title="No connectors yet"
              body="Add a connector, or start from a preset above. Connectors stay disabled until you configure and enable them."
              action={<button className="primary" onClick={() => newConnector()}><Plus size={16} /> Add connector</button>}
            />
          </Panel>
        ) : (
          <div className="connector-grid">
            {data.integrations?.map((c) => (
              <Panel key={c.id}>
                <div className="connector-top">
                  <span className={"connector-icon " + c.provider}>
                    {c.provider === "devin" ? "D" : c.name.slice(0, 2)}
                  </span>
                  <Badge tone={c.enabled ? "green" : "neutral"}>
                    {c.enabled ? "Enabled" : "Not connected"}
                  </Badge>
                </div>
                <h2>{c.name}</h2>
                <p className="muted">
                  {providerDescriptions[c.provider] ||
                    providerDescriptions.custom}
                </p>
                <div className="connector-meta">
                  <span>
                    <KeyRound size={13} /> {c.authType}
                  </span>
                  <span>{(c.allowedRoles || ["ADMIN"]).join(", ")}</span>
                </div>
                <button
                  className="wide"
                  onClick={() => {
                    setSelected(c);
                    setSecretName(c.secretRef || "");
                    setReadPath(
                      c.provider === "github"
                        ? "/repos/owner/repository"
                        : c.provider === "friday"
                          ? "/api/workspaces"
                          : c.provider === "devin"
                            ? "/v3/organizations/" +
                              (c.organizationId || "ORG_ID") +
                              "/sessions"
                            : "/",
                    );
                  }}
                >
                  Manage connection <ArrowRight size={15} />
                </button>
              </Panel>
            ))}
          </div>
        )
      ) : tab === "Credential vault" ? (
        <Panel title="Encrypted credentials">
          <div className="info-banner">
            <ShieldCheck /> Values are encrypted with AES-256-GCM. Only secret
            names are retrievable. Save a replacement value to rotate a
            credential.
          </div>
          <div className="two-cols compact">
            <Field label="Secret name">
              <input
                value={secretName}
                onChange={(e) => setSecretName(e.target.value)}
                placeholder="devin-token"
              />
            </Field>
            <Field label="Secret value">
              <input
                type="password"
                autoComplete="off"
                value={secret}
                onChange={(e) => setSecret(e.target.value)}
              />
            </Field>
          </div>
          <button
            className="primary"
            onClick={() =>
              run(async () => {
                await request(
                  "/integrations/secrets/" + encodeURIComponent(secretName),
                  { method: "PUT", body: pretty({ value: secret }) },
                );
                setSecret("");
              })
            }
          >
            Save / rotate secret
          </button>
          <button
            onClick={() =>
              run(async () => setResult(await request("/integrations/secrets")))
            }
          >
            List saved names
          </button>
          <button
            onClick={() =>
              run(() =>
                request(
                  "/integrations/secrets/" + encodeURIComponent(secretName),
                  { method: "DELETE" },
                ),
              )
            }
          >
            Delete secret
          </button>
          <p className="muted">
            Bearer tokens, PATs, API keys and OAuth client secrets use this
            vault. For Basic auth, store username:password as the secret value.
          </p>
        </Panel>
      ) : (
        <Panel title="Review outbound changes" action={<Badge tone={pendingApprovals ? "amber" : "neutral"}>{pendingApprovals} pending</Badge>}>
          <p className="muted">
            Each approved action is consumed once. Changes to the connection
            invalidate previous approvals. Failed actions require a new
            proposal.
          </p>
          <Records
            rows={data.events || []}
            columns={["requester", "status", "integrationId", "updatedAt"]}
            actions={(e) => (
              <>
                <button onClick={() => setResult(e)}>Inspect</button>
                <button
                  disabled={e.status !== "PENDING"}
                  onClick={() =>
                    run(() =>
                      post("/integrations/approvals/" + e.id + "/approve"),
                    )
                  }
                >
                  Approve
                </button>
                <button
                  disabled={e.status !== "APPROVED"}
                  onClick={() =>
                    run(async () =>
                      setResult(
                        await post(
                          "/integrations/approvals/" + e.id + "/execute",
                        ),
                      ),
                    )
                  }
                >
                  Execute
                </button>
                {data.integrations?.find((c) => c.id === e.integrationId)
                  ?.provider === "friday" && (
                  <button
                    disabled={e.status !== "APPROVED"}
                    onClick={() =>
                      run(async () => {
                        const csrf = await request("/csrf");
                        const response = await fetch(
                          "/api/integrations/approvals/" + e.id + "/stream",
                          {
                            method: "POST",
                            headers: { "X-XSRF-TOKEN": csrf.token },
                          },
                        );
                        if (!response.ok)
                          throw new Error("Workflow stream failed");
                        const reader = response.body!.getReader(),
                          decoder = new TextDecoder();
                        let text = "";
                        while (true) {
                          const chunk = await reader.read();
                          if (chunk.done) break;
                          text += decoder.decode(chunk.value, { stream: true });
                          setResult(text);
                        }
                      })
                    }
                  >
                    Stream workflow
                  </button>
                )}
              </>
            )}
          />
        </Panel>
      )}
      {selected && (
        <ConnectorEditor
          value={selected}
          onClose={() => setSelected(null)}
          onSave={async (c) => {
            await post("/integrations", c);
            await run(async () => {});
          }}
        />
      )}
      <Panel title="Connector action console">
        <p className="muted">
          Use a saved connector for read requests or propose an exact write
          payload. Configure the target host in INTEGRATION_HOSTS before
          enabling it.
        </p>
        <Field label="Connection">
          <select
            value={connectionId}
            onChange={(e) => setConnectionId(e.target.value)}
          >
            <option value="">Choose a connector</option>
            {data.integrations?.map((c) => (
              <option key={c.id} value={c.id}>
                {c.name}
              </option>
            ))}
          </select>
        </Field>
        <Field label="Connection ID">
          <input
            value={connectionId}
            onChange={(e) => setConnectionId(e.target.value)}
            list="connections"
          />
          <datalist id="connections">
            {data.integrations?.map((c) => (
              <option key={c.id} value={c.id}>
                {c.name}
              </option>
            ))}
          </datalist>
        </Field>
        <div className="request-bar">
          <input
            aria-label="Connector read path"
            value={readPath}
            onChange={(e) => setReadPath(e.target.value)}
          />
          <button
            onClick={() =>
              run(async () =>
                setResult(
                  await post("/integrations/" + connectionId + "/read", {
                    path: readPath,
                  }),
                ),
              )
            }
          >
            Read / test connection
          </button>
        </div>
        <textarea
          aria-label="Connector action JSON"
          className="code"
          value={action}
          onChange={(e) => setAction(e.target.value)}
        />
        <button
          onClick={() =>
            run(async () =>
              setResult(
                await post(
                  "/integrations/" + connectionId + "/proposals",
                  JSON.parse(action),
                ),
              ),
            )
          }
        >
          Submit for approval
        </button>
        <p className="muted">
          Devin preset: POST /v3/organizations/ORG_ID/sessions. Use your
          organization ID, a task prompt and a cost limit. Future tools use the
          same connector interface.
        </p>
      </Panel>
      {result !== null && (
        <Panel title="Connection results">
          <JsonView value={result} />
        </Panel>
      )}
    </>
  );
}

function objectRecord(value: unknown): Row | null {
  return value && typeof value === "object" && !Array.isArray(value) ? value as Row : null;
}

function displayText(value: unknown): string {
  return typeof value === "string" || typeof value === "number" ? String(value) : "";
}

function decodeBase64Utf8(value: string): string {
  try {
    return new TextDecoder().decode(Uint8Array.from(atob(value.replace(/\s/g, "")), character => character.charCodeAt(0)));
  } catch {
    return "Unable to decode the file content returned by GitHub.";
  }
}

function GitHubResultView({ result, onOpenPath }: { result: unknown; onOpenPath: (path: string) => void }) {
  if (Array.isArray(result) && result.length && result.every(item => objectRecord(item)?.path && objectRecord(item)?.type)) {
    return <div className="github-browser-list">
      {result.map(item => {
        const row = objectRecord(item)!;
        const itemPath = displayText(row.path);
        return <div className="github-browser-row" key={itemPath}>
          <div>
            <strong>{displayText(row.name) || itemPath}</strong>
            <span>{itemPath}</span>
          </div>
          <div className="github-row-meta">
            <Badge tone={row.type === "dir" ? "blue" : "purple"}>{displayText(row.type) || "item"}</Badge>
            {typeof row.size === "number" && <span>{row.size.toLocaleString()} bytes</span>}
            <button onClick={() => onOpenPath(itemPath)}>Open</button>
          </div>
        </div>;
      })}
    </div>;
  }
  if (Array.isArray(result) && result.length && result.every(item => objectRecord(item)?.number && objectRecord(item)?.title)) {
    return <div className="github-pr-list">
      {result.map(item => {
        const row = objectRecord(item)!;
        const user = objectRecord(row.user);
        const head = objectRecord(row.head);
        return <article className="github-pr-card" key={displayText(row.number) || displayText(row.id)}>
          <div>
            <div className="github-pr-title">#{displayText(row.number)} {displayText(row.title)}</div>
            <div className="github-pr-meta">
              <span>{displayText(user?.login) || "Unknown author"}</span>
              <span>{displayText(head?.ref)}</span>
              <span>Updated {displayText(row.updated_at) || "recently"}</span>
            </div>
          </div>
          <div className="github-row-meta">
            {row.draft ? <Badge tone="yellow">Draft</Badge> : <Badge tone="green">Open</Badge>}
            {typeof row.html_url === "string" && <a className="button" href={row.html_url} target="_blank" rel="noreferrer">GitHub</a>}
          </div>
        </article>;
      })}
    </div>;
  }
  const record = objectRecord(result);
  if (record?.content && record.encoding === "base64") {
    const filePath = displayText(record.path);
    return <div className="github-file-view">
      <div className="github-file-header">
        <div>
          <strong>{displayText(record.name) || filePath}</strong>
          <span>{filePath} · {typeof record.size === "number" ? record.size.toLocaleString() + " bytes" : "size unavailable"}</span>
        </div>
        <button onClick={() => download(displayText(record.name) || "github-file.txt", decodeBase64Utf8(displayText(record.content)), "text/plain")}>Download</button>
      </div>
      <pre className="code-output">{decodeBase64Utf8(displayText(record.content)).slice(0, 20000)}</pre>
    </div>;
  }
  return <JsonView value={result} />;
}

export function GitHubPage(props: PageProps) {
  const allowLocal = Boolean(props.roles?.some(role => ["ROLE_ADMIN", "ROLE_DEVELOPER", "ROLE_TESTER"].includes(role)));
  const allowServerLocal = props.roles?.includes("ROLE_ADMIN") ?? false;
  const [mode, setMode] = useState<"local" | "api">();
  const [repository, setRepository] = useState<LocalRepository>();
  const [localRootId, setLocalRootId] = useState("");
  const [localBranch, setLocalBranch] = useState("");
  const [registeredBranches, setRegisteredBranches] = useState<{ rootId: string; values: { ref: string; label: string }[] }>();
  const [refreshing, setRefreshing] = useState(false);
  const [localError, setLocalError] = useState("");
  async function refresh() {
    setRefreshing(true);
    setLocalError("");
    try {
      const details: LocalRepository = await request("/utilities/local-git");
      setRepository(details);
      setMode(current => current ?? (details.configured ? "local" : "api"));
    } catch (failure) {
      setLocalError(failure instanceof Error ? failure.message : String(failure));
      setMode(current => current ?? "api");
    } finally {
      setRefreshing(false);
    }
  }
  useEffect(() => {
    if (!allowLocal) return;
    if (allowServerLocal) void refresh();
    else setMode(current => current ?? "local");
  }, [allowLocal, allowServerLocal]);

  const local = allowLocal && mode === "local";
  const registeredRepository: LocalRepository | undefined = localRootId ? {
    configured: true,
    automaticFetch: false,
    branches: registeredBranches?.rootId === localRootId ? registeredBranches.values : [],
    fetch: {},
  } : undefined;
  return <>
    <PageHeader eyebrow="Development · GitHub" title="GitHub"
      description="Browse committed files and history from a local checkout, or use a GitHub API connection." />
    {allowLocal && <RepositorySourceSelector value={local ? "local" : "github"} onChange={mode => setMode(mode === "local" ? "local" : "api")} />}
    {local && <LocalCheckoutSelector rootId={localRootId} branch={localBranch} allowServerCheckout={allowServerLocal}
      onChange={selection => { setLocalRootId(selection.rootId); setLocalBranch(selection.branch); }}
      onBranches={(rootId, values) => setRegisteredBranches({ rootId, values })} />}
    {local && localError && !localRootId && <p role="alert">{localError}</p>}
    {local && (localRootId
      ? (registeredRepository?.branches.length
        ? <>
          <LocalGitHub repository={registeredRepository} refreshing={false} rootId={localRootId}
            branch={localBranch} onBranchChange={setLocalBranch} />
          <LocalGitWritePanel rootId={localRootId}
            canWrite={Boolean(props.roles?.some(role => ["ROLE_ADMIN", "ROLE_DEVELOPER"].includes(role)))} />
        </>
        : <p className="muted">Loading registered checkout branches…</p>)
      : <LocalGitHub repository={repository} refresh={() => void refresh()} refreshing={refreshing} />)}
    <div hidden={local || (allowLocal && mode === undefined)}>
      <GitHubApiPage {...props} />
    </div>
  </>;
}

function GitHubApiPage({ data, run, reload, setPage }: PageProps) {
  const personal = (data.connections || []).filter((i) => i.provider === "github");
  const shared = data.integrations?.filter((i) => i.provider === "github") || [];
  const [githubId, setGithubId] = useState(""),
    [repo, setRepo] = useState("owner/repository"),
    [path, setPath] = useState(""),
    [result, setResult] = useState<unknown>(null),
    [branch, setBranch] = useState("feature/api-update"),
    [sha, setSha] = useState(""),
    [content, setContent] = useState(""),
    [title, setTitle] = useState("Update API contract"),
    [jira, setJira] = useState(""),
    [selectedBranch, setSelectedBranch] = useState("main"),
    [branches, setBranches] = useState<Row[]>([]),
    [treePath, setTreePath] = useState(""),
    [treeItems, setTreeItems] = useState<Row[] | null>(null),
    [fileView, setFileView] = useState<{ name: string; path: string; size?: number; content: string } | null>(null),
    [commits, setCommits] = useState<Row[] | null>(null),
    [prs, setPrs] = useState<Row[] | null>(null),
    [selectedPr, setSelectedPr] = useState<Row | null>(null),
    [prFiles, setPrFiles] = useState<Row[] | null>(null),
    [prReviews, setPrReviews] = useState<Row[] | null>(null);
  const c = [...personal, ...shared].find(i => i.id === githubId)
    || personal.find(i => i.state === "CONNECTED")
    || shared.find(i => i.enabled)
    || personal[0]
    || shared[0];
  const asArray = (v: unknown): Row[] => Array.isArray(v) ? (v as Row[]) : [];
  // Every read below goes through the existing connector read endpoint.
  // Responses are parsed defensively: an unexpected shape renders an honest
  // empty state, never invented rows.
  async function readGitHub(readPath: string) {
    const value = await post("/integrations/" + c!.id + "/read", { path: readPath });
    setResult(value);
    return value;
  }
  function decodeFileContent(v: unknown): string | null {
    if (!v || typeof v !== "object") return null;
    const o = v as Row;
    if (typeof o.content !== "string") return null;
    if (o.encoding === "base64") {
      try {
        return new TextDecoder().decode(
          Uint8Array.from(atob(o.content.replace(/\s/g, "")), (ch) => ch.charCodeAt(0)),
        );
      } catch {
        return null;
      }
    }
    return o.content;
  }
  function browse(p: string) {
    return run(async () => {
      const value = await readGitHub("/repos/" + repo + "/contents/" + p + (selectedBranch ? "?ref=" + encodeURIComponent(selectedBranch) : ""));
      setTreePath(p);
      setPath(p);
      setTreeItems(asArray(value));
    });
  }
  function openTreeItem(item: Row) {
    if (item.type === "dir") {
      setFileView(null);
      void browse(String(item.path || ""));
      return;
    }
    void run(async () => {
      const value = await readGitHub("/repos/" + repo + "/contents/" + item.path + (selectedBranch ? "?ref=" + encodeURIComponent(selectedBranch) : ""));
      const text = decodeFileContent(value);
      setFileView(text === null ? null : { name: String(item.name || item.path), path: String(item.path || ""), size: typeof item.size === "number" ? item.size : undefined, content: text });
      if (text === null) setResult(value);
    });
  }
  function propose(action: Row) {
    return run(async () =>
      setResult(await post("/integrations/" + c?.id + "/proposals", action)),
    );
  }
  async function browseRepositoryPath(nextPath = path) {
    if (!c?.id) return;
    setPath(nextPath);
    await run(async () =>
      setResult(
        await post("/integrations/" + c.id + "/read", {
          path: "/repos/" + repo + "/contents/" + nextPath,
        }),
      ),
    );
  }
  const steps = [
    {
      n: 1,
      name: "Propose branch",
      detail: "Create the branch from the base commit SHA.",
      disabled: !c?.enabled,
      disabledReason: !c?.enabled ? "Enable a GitHub connection first" : undefined,
      onClick: () =>
        propose({
          method: "POST",
          path: "/repos/" + repo + "/git/refs",
          body: { ref: "refs/heads/" + branch, sha },
        }),
    },
    {
      n: 2,
      name: "Propose commit",
      detail: "Write the file contents to the branch. Clear the blob SHA for a new file.",
      disabled: !c?.enabled || !path,
      disabledReason: !c?.enabled ? "Enable a GitHub connection first" : !path ? "Enter a file path first" : undefined,
      onClick: () =>
        propose({
          method: "PUT",
          path: "/repos/" + repo + "/contents/" + path,
          body: {
            message: title + (jira ? " [" + jira + "]" : ""),
            branch,
            content: btoa(
              String.fromCharCode(...new TextEncoder().encode(content)),
            ),
            ...(sha ? { sha } : {}),
          },
        }),
    },
    {
      n: 3,
      name: "Propose PR",
      detail: "Open a pull request from the branch to main.",
      disabled: !c?.enabled,
      disabledReason: !c?.enabled ? "Enable a GitHub connection first" : undefined,
      onClick: () =>
        propose({
          method: "POST",
          path: "/repos/" + repo + "/pulls",
          body: {
            title,
            head: branch,
            base: "main",
            body: jira
              ? "Related issue: " + jira
              : "API workspace update",
          },
        }),
    },
  ];
  const selectedPrKeys = selectedPr
    ? [...new Set(((String(selectedPr.title || "") + " " + String(selectedPr.body || "")).match(/[A-Z][A-Z0-9]+-\d+/g) || []))]
    : [];
  const treeCrumbs = treePath ? treePath.split("/").filter(Boolean) : [];
  return (
    <>
      <PersonalConnections connections={personal} providerFilter="github" onChange={() => void reload(["connections"])} setPage={setPage} />
      <Panel title="Repository browser" action={<Badge tone={c?.enabled ? "green" : "neutral"}>{c ? c.name : "No GitHub connection"}</Badge>}>
        {(personal.length + shared.length) > 1 && <Field label="GitHub connection"><select value={c?.id || ""} onChange={e => setGithubId(e.target.value)}>
          {[...personal, ...shared].map(item => <option key={item.id} value={item.id}>{item.owner ? "My · " : "Shared · "}{item.name}</option>)}
        </select></Field>}
        <div className="two-cols compact">
          <Field label="Repository">
            <input
              aria-label="GitHub repository"
              value={repo}
              onChange={(e) => setRepo(e.target.value)}
            />
          </Field>
          <Field label="Branch">
            <select
              aria-label="Branch"
              value={selectedBranch}
              onChange={(e) => setSelectedBranch(e.target.value)}
            >
              {!branches.some((b) => b.name === selectedBranch) && (
                <option value={selectedBranch}>{selectedBranch}</option>
              )}
              {branches.map((b) => (
                <option key={b.name} value={b.name}>{b.name}</option>
              ))}
            </select>
          </Field>
        </div>
        <Field label="File or folder path">
          <input
            aria-label="Repository path"
            placeholder="File or folder path"
            value={path}
            onChange={(e) => setPath(e.target.value)}
          />
        </Field>
        <div className="toolbar">
          <button
            disabled={!c?.enabled}
            title={!c?.enabled ? "Enable a GitHub connection first" : undefined}
            onClick={() => browse(path)}
          >
            Browse
          </button>
          <button
            disabled={!c?.enabled}
            title={!c?.enabled ? "Enable a GitHub connection first" : undefined}
            onClick={() =>
              run(async () => {
                const value = await readGitHub("/repos/" + repo + "/branches?per_page=100");
                setBranches(asArray(value));
              })
            }
          >
            Load branches
          </button>
          <button
            disabled={!c?.enabled}
            title={!c?.enabled ? "Enable a GitHub connection first" : undefined}
            onClick={() =>
              run(async () => {
                const value = await readGitHub("/repos/" + repo + "/pulls?state=open");
                setPrs(asArray(value));
              })
            }
          >
            Pull requests
          </button>
          <button
            disabled={!c?.enabled}
            title={!c?.enabled ? "Enable a GitHub connection first" : undefined}
            onClick={() =>
              run(async () => {
                const value = await readGitHub("/repos/" + repo + "/commits?sha=" + encodeURIComponent(selectedBranch) + "&per_page=20");
                setCommits(asArray(value));
              })
            }
          >
            <History size={14} /> Commit history
          </button>
          <button
            disabled={!c?.enabled}
            title={!c?.enabled ? "Enable a GitHub connection first" : undefined}
            onClick={() =>
              run(async () =>
                setResult(
                  await post("/integrations/" + c!.id + "/read", {
                    path: "/repos/" + repo + "/git/ref/heads/main",
                  }),
                ),
              )
            }
          >
            Read main SHA
          </button>
        </div>
        <p className="muted">
          Configure a GitHub PAT in Integration Hub. Each write goes to the
          approval queue before execution.
        </p>
      </Panel>
      <div className="two-cols">
        <Panel title="Repository tree" action={<Badge>{treeItems ? treeItems.length + " items" : "Not loaded"}</Badge>}>
          {treePath && (
            <p className="muted">
              <button className="linkish" onClick={() => browse("")}>{repo}</button>
              {treeCrumbs.map((part, i) => (
                <span key={i}> / <button className="linkish" onClick={() => browse(treeCrumbs.slice(0, i + 1).join("/"))}>{part}</button></span>
              ))}
            </p>
          )}
          {treeItems === null ? (
            <EmptyState
              title="No folder browsed yet"
              body="Enter a repository and path above, then Browse. Directories open in place; files open in the details panel."
            />
          ) : treeItems.length === 0 ? (
            <EmptyState
              title="This folder is empty"
              body="The path returned no files or folders — or the path does not exist on this branch."
            />
          ) : (
            <div style={{ display: "grid" }}>
              {treeItems.map((item) => (
                <button
                  key={String(item.path || item.name)}
                  onClick={() => openTreeItem(item)}
                  style={{ display: "flex", gap: 8, alignItems: "center", justifyContent: "flex-start", border: 0, borderBottom: "1px solid var(--border)", borderRadius: 0, padding: "9px 4px", background: "transparent", textAlign: "left" }}
                >
                  {item.type === "dir" ? <Folder size={15} /> : <File size={15} />}
                  <span style={{ overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap", flex: 1, minWidth: 0 }} title={String(item.path || item.name)}>{item.name}</span>
                  {item.type !== "dir" && typeof item.size === "number" && <span className="muted"><small>{item.size} B</small></span>}
                </button>
              ))}
            </div>
          )}
        </Panel>
        <Panel title="Details" action={selectedPr ? <Badge tone={selectedPr.state === "open" ? "green" : "neutral"}>{selectedPr.draft ? "Draft · " : ""}{selectedPr.state}</Badge> : fileView ? <Badge>File</Badge> : undefined}>
          {fileView ? (
            <>
              <h3>{fileView.name}</h3>
              <p className="muted"><code>{fileView.path}</code>{fileView.size !== undefined ? ` · ${fileView.size} B` : ""}</p>
              <pre className="code" style={{ maxHeight: 420, overflow: "auto", whiteSpace: "pre-wrap", overflowWrap: "anywhere" }}>{fileView.content}</pre>
              <div className="toolbar">
                <button onClick={() => navigator.clipboard.writeText(fileView.content)}><Copy size={14} /> Copy</button>
                <button onClick={() => { setFileView(null); }}>Close file</button>
              </div>
            </>
          ) : selectedPr ? (
            <>
              <h3>#{selectedPr.number} · {selectedPr.title}</h3>
              <p className="muted">
                {selectedPr.user?.login ? `by ${selectedPr.user.login} · ` : ""}
                {selectedPr.created_at || ""} · {selectedPr.head?.ref || ""} → {selectedPr.base?.ref || ""}
              </p>
              {selectedPr.body ? <p>{String(selectedPr.body)}</p> : <p className="muted">No pull request description.</p>}
              <div style={{ marginTop: 12 }}>
                <span className="section-label">Related Jira</span>
                {selectedPrKeys.length ? (
                  <div className="toolbar" style={{ marginTop: 6 }}>
                    {selectedPrKeys.map((k) => <Badge key={k} tone="blue">{k}</Badge>)}
                  </div>
                ) : (
                  <p className="muted">No Jira key (like ABC-123) found in the title or body.</p>
                )}
              </div>
              <div className="toolbar" style={{ marginTop: 12 }}>
                <button
                  disabled={!c?.enabled}
                  onClick={() =>
                    run(async () => {
                      const value = await readGitHub("/repos/" + repo + "/pulls/" + selectedPr.number + "/files");
                      setPrFiles(asArray(value));
                    })
                  }
                >
                  Load changed files
                </button>
                <button
                  disabled={!c?.enabled}
                  onClick={() =>
                    run(async () => {
                      const value = await readGitHub("/repos/" + repo + "/pulls/" + selectedPr.number + "/reviews");
                      setPrReviews(asArray(value));
                    })
                  }
                >
                  Load reviews
                </button>
                <button onClick={() => { setSelectedPr(null); setPrFiles(null); setPrReviews(null); }}>Close PR</button>
              </div>
              {prFiles !== null && (
                <div style={{ marginTop: 12 }}>
                  <span className="section-label">Diff · {prFiles.length} files</span>
                  {prFiles.length === 0 ? (
                    <p className="muted">No changed files returned for this pull request.</p>
                  ) : (
                    <div style={{ display: "grid", gap: 12, marginTop: 8 }}>
                      {prFiles.map((f) => (
                        <div key={String(f.filename)}>
                          <div style={{ display: "flex", gap: 8, alignItems: "center", flexWrap: "wrap" }}>
                            <code style={{ flex: 1, minWidth: 0, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }} title={String(f.filename || "")}>{f.filename}</code>
                            <Badge tone={f.status === "added" ? "green" : f.status === "removed" ? "red" : f.status === "modified" ? "amber" : "blue"}>{f.status}</Badge>
                            <span className="muted"><small>+{f.additions ?? 0} −{f.deletions ?? 0}</small></span>
                          </div>
                          {typeof f.patch === "string" && (
                            <pre className="code" style={{ maxHeight: 260, overflow: "auto", marginTop: 6 }}>
                              {f.patch.split("\n").map((line: string, i: number) => (
                                <span
                                  key={i}
                                  style={{
                                    display: "block",
                                    backgroundColor: line.startsWith("+") && !line.startsWith("+++")
                                      ? "color-mix(in srgb, var(--success) 12%, transparent)"
                                      : line.startsWith("-") && !line.startsWith("---")
                                        ? "color-mix(in srgb, var(--error) 12%, transparent)"
                                        : undefined,
                                  }}
                                >
                                  {line}
                                </span>
                              ))}
                            </pre>
                          )}
                        </div>
                      ))}
                    </div>
                  )}
                </div>
              )}
              {prReviews !== null && (
                <div style={{ marginTop: 12 }}>
                  <span className="section-label">Reviews · {prReviews.length}</span>
                  {prReviews.length === 0 ? (
                    <p className="muted">No reviews yet for this pull request.</p>
                  ) : (
                    <div style={{ display: "grid", gap: 8, marginTop: 8 }}>
                      {prReviews.map((r, i) => (
                        <div key={r.id || i} style={{ display: "flex", gap: 8, alignItems: "flex-start", borderBottom: "1px solid var(--border)", paddingBottom: 8 }}>
                          <Badge tone={r.state === "APPROVED" ? "green" : r.state === "CHANGES_REQUESTED" ? "red" : "neutral"}>{r.state}</Badge>
                          <span style={{ flex: 1, minWidth: 0 }}>
                            <strong>{r.user?.login || "Reviewer"}</strong>{" "}
                            <span className="muted"><small>{r.submitted_at || ""}</small></span>
                            {r.body ? <div className="muted">{String(r.body)}</div> : null}
                          </span>
                        </div>
                      ))}
                    </div>
                  )}
                </div>
              )}
            </>
          ) : (
            <EmptyState
              title="Nothing selected"
              body="Select a file in the repository tree to view its contents, or a pull request below to inspect it, its diff and its reviews."
            />
          )}
        </Panel>
      </div>
      <Panel title="Pull requests" action={<Badge>{prs ? prs.length + " open" : "Not loaded"}</Badge>}>
        {prs === null ? (
          <EmptyState
            title="Pull requests not loaded"
            body="Use Pull requests above to list open pull requests for this repository and branch."
          />
        ) : prs.length === 0 ? (
          <EmptyState
            title="No open pull requests"
            body="This repository has no open pull requests."
          />
        ) : (
          <div className="table-scroll">
            <table className="data-table">
              <thead>
                <tr>
                  <th className="num">#</th>
                  <th>Title</th>
                  <th>State</th>
                  <th>Author</th>
                  <th>Updated</th>
                </tr>
              </thead>
              <tbody>
                {prs.map((pr) => (
                  <tr key={pr.id || pr.number}>
                    <td className="num">{pr.number}</td>
                    <td title={String(pr.title || "")}>
                      <button
                        className="linkish"
                        style={{ display: "block", textAlign: "left", maxWidth: 480, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap", fontWeight: 600 }}
                        onClick={() => { setSelectedPr(pr); setFileView(null); setPrFiles(null); setPrReviews(null); }}
                      >
                        {pr.title}
                      </button>
                    </td>
                    <td>
                      <Badge tone={pr.state === "open" ? "green" : "neutral"}>{pr.draft ? "Draft" : pr.state}</Badge>
                    </td>
                    <td>{pr.user?.login || "—"}</td>
                    <td className="muted">{pr.updated_at || ""}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
      <Panel title="Commit history" action={<Badge>{commits ? commits.length + " commits" : "Not loaded"}</Badge>}>
        {commits === null ? (
          <EmptyState
            title="Commit history not loaded"
            body="Use Commit history above to list recent commits on the selected branch."
          />
        ) : commits.length === 0 ? (
          <EmptyState
            title="No commits returned"
            body="The branch returned no commits — or the branch does not exist."
          />
        ) : (
          <div className="table-scroll">
            <table className="data-table">
              <thead>
                <tr>
                  <th>Commit</th>
                  <th>Message</th>
                  <th>Author</th>
                  <th>Date</th>
                </tr>
              </thead>
              <tbody>
                {commits.map((cm) => (
                  <tr key={cm.sha}>
                    <td><code title={String(cm.sha || "")}>{String(cm.sha || "").slice(0, 7)}</code></td>
                    <td title={String(cm.commit?.message || "")}>
                      <span style={{ display: "block", maxWidth: 520, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                        {String(cm.commit?.message || "").split("\n")[0]}
                      </span>
                    </td>
                    <td>{cm.commit?.author?.name || cm.author?.login || "—"}</td>
                    <td className="muted">{cm.commit?.author?.date || ""}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
      <Panel title="Prepare a branch, commit and pull request">
        <div className="two-cols compact">
          <Field label="Branch name">
            <input value={branch} onChange={(e) => setBranch(e.target.value)} />
          </Field>
          <Field label="Base commit SHA (or current file blob SHA for updates)">
            <input value={sha} onChange={(e) => setSha(e.target.value)} />
          </Field>
          <Field label="PR title / commit message">
            <input value={title} onChange={(e) => setTitle(e.target.value)} />
          </Field>
          <Field label="Linked Jira key">
            <input value={jira} onChange={(e) => setJira(e.target.value)} />
          </Field>
        </div>
        <Field label="File contents">
          <textarea
            className="code"
            value={content}
            onChange={(e) => setContent(e.target.value)}
          />
        </Field>
        <div style={{ display: "grid", gap: 8, marginTop: 12 }}>
          {steps.map((step) => (
            <div
              key={step.n}
              style={{
                display: "flex",
                alignItems: "center",
                gap: 12,
                padding: "10px 12px",
                border: "1px solid var(--border)",
                borderLeft: "3px solid var(--accent)",
                borderRadius: 8,
              }}
            >
              <span
                aria-hidden="true"
                style={{
                  flex: "none",
                  width: 26,
                  height: 26,
                  borderRadius: "50%",
                  background: "var(--selected)",
                  color: "var(--accent)",
                  display: "inline-flex",
                  alignItems: "center",
                  justifyContent: "center",
                  fontWeight: 700,
                  fontSize: 13,
                }}
              >
                {step.n}
              </span>
              <div style={{ flex: 1, minWidth: 0 }}>
                <strong>{step.name}</strong>
                <div className="muted"><small>{step.detail}</small></div>
              </div>
              <button disabled={step.disabled} title={step.disabledReason} onClick={step.onClick}>
                {step.n === 1 && <GitBranch size={14} />}
                {step.n}. {step.name}
              </button>
            </div>
          ))}
        </div>
        <small className="muted">
          Execute these in order through Integration Hub → Approval queue. For a
          new file, clear the blob SHA before proposing its commit.
        </small>
      </Panel>
      {result !== null && (
        <Panel title="GitHub response">
          <GitHubResultView result={result} onOpenPath={itemPath => void browseRepositoryPath(itemPath)} />
          <details className="technical-disclosure">
            <summary>Raw GitHub response</summary>
            <JsonView value={result} />
          </details>
        </Panel>
      )}
    </>
  );
}
export function Copilot(props: PageProps) {
  const { data, run, reload, spec, roles } = props;
  const [provider, setProvider] = useState("fallback"),
    [aiWorkspaceMode, setAiWorkspaceMode] = useState<"chat" | "configure">("chat"),
    [assistant, setAssistant] = useState("API reviewer"),
    [promptText, setPrompt] = useState(
      "Review this API for missing error responses and authentication requirements.",
    ),
    [messages, setMessages] = useState<Row[]>([]),
    [workspace, setWorkspace] = useState(""),
    [spaces, setSpaces] = useState<unknown>(null);
  async function ask() {
    if (provider === "fallback") {
      setMessages((old) => [
        ...old,
        { role: "You", text: promptText },
        {
          role: assistant,
          text: "Rule-based guidance: declare authentication per operation; document success and 4xx/5xx responses; validate request schemas and boundary values; use unique operation IDs; review breaking changes before approval. This fallback does not call an AI model.",
        },
      ]);
      return;
    }
    const response = await post("/integrations/" + provider + "/ai", {
      prompt: assistant + ": " + promptText,
    });
    setMessages((old) => [
      ...old,
      { role: "You", text: promptText },
      {
        role: assistant,
        text:
          response.choices?.[0]?.message?.content ||
          (typeof response.response === "string" ? response.response : response.response !== undefined ? pretty(response.response) : "") ||
          pretty(response),
      },
    ]);
  }
  const friday = data.integrations?.find((c) => c.provider === "friday");
  const chatProviders = (data.integrations || []).filter(supportsChat);
  return (
    <>
    <PageHeader eyebrow="AI Copilot" title="Copilot" description="Ground answers in your APIs, generate tests, and investigate failures with cited context." />
      <AiTools data={data} spec={spec} roles={roles} setPage={props.setPage} reload={reload} mode={aiWorkspaceMode} onModeChange={setAiWorkspaceMode} renderEditor={(value, close, select) =>
      <ConnectorEditor value={value} onClose={close} referencesOnly onSave={async config => {
        const saved = await post("/integrations", config);
        await reload(["integrations"]);
        select(saved);
      }} />}
    />
    {aiWorkspaceMode === "configure" && <>
    <div className="two-cols">
      <Panel title="AI workbench">
        <div className="two-cols compact">
          <Field label="Provider">
            <select
              value={provider}
              onChange={(e) => setProvider(e.target.value)}
            >
              <option value="fallback">
                Rule-based fallback · no credentials
              </option>
              {data.integrations
                ?.filter(supportsChat)
                .map((c) => (
                  <option key={c.id} value={c.id} disabled={!c.enabled}>
                    {c.name} {c.enabled ? "" : "· disabled"}
                  </option>
                ))}
              </select>
            </Field>
          </div>
          <p className="muted">
            {provider === "fallback"
              ? "No provider call is made. Answers are rule-based guidance."
              : "Streaming and provider status are shown by the AI workspace. Provider errors surface here, never as a silent empty reply."}
          </p>
          <div className="chat-history">
            {messages.length ? (
              messages.map((m, i) => (
                <div
                  className={
                    "chat-message " + (m.role === "You" ? "user-message" : "")
                  }
                  key={i}
                >
                  <Badge tone={m.role === "You" ? "neutral" : "purple"}>{m.role}</Badge>
                  <p>{m.text}</p>
                </div>
              ))
            ) : (
              <EmptyState
                title="No messages yet"
                body="Choose an assistant and start a focused conversation."
              />
            )}
          </div>
          <Field label="Prompt">
            <textarea
              aria-label="Copilot prompt"
              value={promptText}
              onChange={(e) => setPrompt(e.target.value)}
            />
          </Field>
          <button className="primary" onClick={() => run(ask, [])}>
            <Sparkles size={16} /> Ask assistant
          </button>
        </Panel>
        <Panel title="Friday spaces" action={friday ? <Badge tone={friday.enabled ? "green" : "neutral"}>{friday.enabled ? "Connected" : "Disabled"}</Badge> : <Badge tone="neutral">Not configured</Badge>}>
          <p className="muted">
            Connect your Friday daemon in Integration Hub. Space chat streams
            here; workflow signals use the approved action console.
          </p>
          <button
            disabled={!friday?.enabled}
            title={!friday ? "No Friday connector configured" : !friday.enabled ? "Enable the Friday connector first" : undefined}
            onClick={() =>
              run(async () =>
                setSpaces(
                  await post("/integrations/" + friday!.id + "/read", {
                    path: "/api/workspaces",
                  }),
                ),
              )
            }
          >
            List spaces
          </button>
          {spaces !== null && <JsonView value={spaces} />}
          <Field label="Workspace ID">
            <input
              value={workspace}
              onChange={(e) => setWorkspace(e.target.value)}
            />
          </Field>
          <button
            disabled={!friday?.enabled || !workspace}
            title={!friday?.enabled ? "Enable the Friday connector first" : !workspace ? "Enter a workspace ID first" : undefined}
            onClick={() =>
              run(async () => {
                const csrf = await request("/csrf");
                const response = await fetch(
                  "/api/integrations/" + friday!.id + "/friday/chat",
                  {
                    method: "POST",
                    headers: {
                      "Content-Type": "application/json",
                      "X-XSRF-TOKEN": csrf.token,
                    },
                    body: pretty({
                      workspaceId: workspace,
                      body: { message: promptText },
                    }),
                  },
                );
                if (!response.ok) throw new Error("Friday chat failed");
                const reader = response.body!.getReader();
                const decoder = new TextDecoder();
                let text = "";
                const index = messages.length;
                setMessages((old) => [...old, { role: "Friday", text: "" }]);
                while (true) {
                  const item = await reader.read();
                  if (item.done) break;
                  text += decoder.decode(item.value, { stream: true });
                  setMessages((old) =>
                    old.map((m, i) => (i === index ? { ...m, text } : m)),
                  );
                }
              })
            }
          >
            Stream Friday chat
          </button>
        </Panel>
      </div>
    </>}
      <AiDraftReview {...props} />
    </>
  );
}
export function Admin({ run, roles }: PageProps) {
  const [audit, setAudit] = useState<unknown>(null);
  const roleRows = [
    {
      role: "Admin",
      access: "All modules, connection settings and vault rotation",
    },
    {
      role: "Reviewer",
      access:
        "Read workspace, approve contracts and external actions",
    },
    {
      role: "Developer",
      access:
        "Design contracts, requests, tests and proposed actions",
    },
    {
      role: "Tester",
      access: "Manage tests, capacity data and proposed actions",
    },
  ];
  const settingRows = [
    {
      setting: "Database",
      value: "SQLite by default · schema managed with Flyway",
    },
    {
      setting: "Credential encryption",
      value: "AES-256-GCM using server VAULT_KEY",
    },
    { setting: "H2 console", value: "Disabled" },
    {
      setting: "External destinations",
      value: "Server-controlled INTEGRATION_HOSTS allowlist",
    },
    {
      setting: "Friday daemon",
      value: "Server-controlled FRIDAY_URL",
    },
  ];
  const settingRow = (label: string, value: string, last: boolean) => (
    <div
      key={label}
      style={{
        display: "flex",
        gap: 16,
        alignItems: "baseline",
        padding: "12px 0",
        borderBottom: last ? 0 : "1px solid var(--border)",
      }}
    >
      <strong style={{ flex: "none", width: 180 }}>{label}</strong>
      <span className="muted" style={{ flex: 1, minWidth: 0 }}>{value}</span>
    </div>
  );
  return (
    <>
      <PageHeader
        eyebrow="Administration · Admin"
        title="Admin"
        description="Who can do what, how the platform is configured, and what happened — users, settings and the audit trail."
      />
      {(!roles || roles.includes("ROLE_ADMIN")) && <AdminUsers />}
      <div className="two-cols">
        <Panel title="Authentication and authorization">
          <h2>One entry point. Explicit permissions.</h2>
          <div style={{ marginTop: 12 }}>
            {roleRows.map((r, i) => settingRow(r.role, r.access, i === roleRows.length - 1))}
          </div>
          <p className="muted">
            Account passwords are supplied by the server administrator. Session
            cookies are HttpOnly and SameSite=Strict. State changes require CSRF
            tokens. Connector role lists add a second authorization boundary.
          </p>
        </Panel>
        <Panel title="Operational settings">
          <div>
            {settingRows.map((s, i) => settingRow(s.setting, s.value, i === settingRows.length - 1))}
          </div>
          <p className="muted">
            Back up the database and vault key together. Use HTTPS and a reverse
            proxy when exposing the application beyond localhost.
          </p>
        </Panel>
      </div>
      {(!roles || roles.includes("ROLE_ADMIN")) && <UsageHistory />}
      <Panel title="Audit trail">
        <p className="muted">
          Load the audit trail to review recent administrative actions. Entries
          are shown exactly as recorded by the server.
        </p>
        <button
          onClick={() => run(async () => setAudit(await request("/audit")))}
        >
          Load audit trail
        </button>
        {audit !== null && <JsonView value={audit} />}
      </Panel>
    </>
  );
}
export function Utilities({ data, roles, setPage }: PageProps) {
  const githubConnections = [...(data.connections || []), ...(data.integrations || [])]
    .filter(row => row.provider === "github" && row.enabled);
  const utilityTools: { name: string; description: string }[] = [
    { name: "Browser", description: "Open a website inside Utilities" },
    { name: "JSON format", description: "Pretty-print JSON" },
    { name: "YAML format", description: "Pretty-print YAML" },
    { name: "XML format", description: "Pretty-print XML" },
    { name: "Text compare", description: "Line-by-line text diff" },
    { name: "JSON compare", description: "Diff two JSON documents" },
    { name: "YAML compare", description: "Diff two YAML documents" },
    { name: "XML compare", description: "Diff two XML documents" },
    { name: "Base64 encode", description: "Encode text as Base64" },
    { name: "Base64 decode", description: "Decode Base64 to text" },
    { name: "JWT decode", description: "Decode header & payload — signature NOT verified" },
    { name: "SHA-256", description: "Hash text with SHA-256" },
    { name: "Regex", description: "Test a regex safely (timeout-guarded)" },
    { name: "AES encrypt", description: "Encrypt with AES-256-GCM (PBKDF2)" },
    { name: "AES decrypt", description: "Decrypt AES-256-GCM output" },
  ];
  const [tool, setTool] = useState("JSON format"),
    [left, setLeft] = useState('{"hello":"world"}'),
    [right, setRight] = useState(""),
    [output, setOutput] = useState(""),
    [password, setPassword] = useState(""),
    [utilitySearch, setUtilitySearch] = useState("");
  const utilityGroups = [
    ["Web", ["Browser"]],
    ["Formatters", ["JSON format", "YAML format", "XML format", "SQL format"]],
    ["Compare", ["Text compare", "JSON compare", "YAML compare", "XML compare"]],
    ["Encoding", ["Base64 encode", "Base64 decode", "URL encode", "URL decode"]],
    ["Inspect", ["JWT decode", "SHA-256", "Regex"]],
    ["Security", ["AES encrypt", "AES decrypt"]],
    ["Time and identifiers", ["Timestamp converter", "UUID generator", "Cron helper", "HTTP status reference"]],
  ] as const;
  const utilityQuery = utilitySearch.trim().toLowerCase();
  const visibleUtilityGroups = utilityGroups
    .map(([group, tools]) => [group, tools.filter(name => !utilityQuery || (group + " " + name).toLowerCase().includes(utilityQuery))] as const)
    .filter(([, tools]) => tools.length);
  const visibleUtilityTools: string[] = visibleUtilityGroups.flatMap(([, tools]) => [...tools]);
  const utilityFocusTool = visibleUtilityTools.includes(tool) ? tool : visibleUtilityTools[0] || tool;
  async function execute() {
    try {
      let result = "";
      switch (tool) {
        case "JSON format":
          result = pretty(JSON.parse(left));
          break;
        case "YAML format":
          result = yaml.dump(yaml.load(left));
          break;
        case "XML format": {
          const doc = new DOMParser().parseFromString(left, "application/xml");
          if (doc.querySelector("parsererror")) throw new Error("Invalid XML");
          result = new XMLSerializer()
            .serializeToString(doc)
            .replace(/></g, ">\n<");
          break;
        }
        case "Text compare":
        case "XML compare":
        case "YAML compare":
        case "JSON compare": {
          const normalize = (text: string) =>
            tool === "JSON compare"
              ? pretty(JSON.parse(text))
              : tool === "YAML compare"
                ? yaml.dump(yaml.load(text))
                : tool === "XML compare"
                  ? new XMLSerializer()
                      .serializeToString(
                        new DOMParser().parseFromString(
                          text,
                          "application/xml",
                        ),
                      )
                      .replace(/></g, ">\n<")
                  : text;
          const a = normalize(left),
            b = normalize(right);
          result = diffLines(a, b)
            .map((p) => (p.added ? "+ " : p.removed ? "- " : "  ") + p.value)
            .join("");
          break;
        }
        case "Base64 encode":
          result = btoa(String.fromCharCode(...new TextEncoder().encode(left)));
          break;
        case "Base64 decode":
          result = new TextDecoder().decode(
            Uint8Array.from(atob(left), (c) => c.charCodeAt(0)),
          );
          break;
        case "URL encode":
          result = encodeURIComponent(left);
          break;
        case "URL decode":
          result = decodeURIComponent(left);
          break;
        case "JWT decode": {
          const parts = left.split(".");
          const decode = (s: string) =>
            JSON.parse(
              new TextDecoder().decode(
                Uint8Array.from(
                  atob(
                    s
                      .replace(/-/g, "+")
                      .replace(/_/g, "/")
                      .padEnd(Math.ceil(s.length / 4) * 4, "="),
                  ),
                  (c) => c.charCodeAt(0),
                ),
              ),
            );
          result = pretty({
            header: decode(parts[0]),
            payload: decode(parts[1]),
            notice: "Decoded only. Signature has NOT been verified.",
          });
          break;
        }
        case "SHA-256":
          result = Array.from(
            new Uint8Array(
              await crypto.subtle.digest(
                "SHA-256",
                new TextEncoder().encode(left),
              ),
            ),
          )
            .map((b) => b.toString(16).padStart(2, "0"))
            .join("");
          break;
        case "Regex": {
          result = pretty(await safeRegex(left, right));
          break;
        }
        case "Timestamp converter": {
          const numeric = /^\d{10,13}$/.test(left.trim()) ? Number(left.trim()) : NaN;
          const milliseconds = Number.isFinite(numeric) ? (left.trim().length === 10 ? numeric * 1000 : numeric) : Date.parse(left);
          if (!Number.isFinite(milliseconds)) throw new Error("Enter a Unix timestamp or ISO date/time");
          const date = new Date(milliseconds);
          result = pretty({ iso: date.toISOString(), local: date.toLocaleString(), unixSeconds: Math.floor(date.getTime() / 1000), unixMilliseconds: date.getTime() });
          break;
        }
        case "UUID generator":
          result = crypto.randomUUID();
          break;
        case "Cron helper": {
          const parts = left.trim().split(/\s+/).filter(Boolean);
          if (![5, 6].includes(parts.length)) throw new Error("Enter a five or six field cron expression");
          const labels = parts.length === 5 ? ["minute", "hour", "day of month", "month", "day of week"] : ["second", "minute", "hour", "day of month", "month", "day of week"];
          result = pretty(Object.fromEntries(parts.map((value, index) => [labels[index], value])));
          break;
        }
        case "HTTP status reference": {
          const statuses: Record<string, string> = {
            "200": "OK", "201": "Created", "202": "Accepted", "204": "No content",
            "301": "Moved permanently", "302": "Found", "304": "Not modified",
            "400": "Bad request", "401": "Unauthorized", "403": "Forbidden", "404": "Not found", "409": "Conflict", "422": "Unprocessable content", "429": "Too many requests",
            "500": "Internal server error", "502": "Bad gateway", "503": "Service unavailable", "504": "Gateway timeout",
          };
          const query = left.trim();
          result = pretty(query ? Object.fromEntries(Object.entries(statuses).filter(([code, text]) => code.includes(query) || text.toLowerCase().includes(query.toLowerCase()))) : statuses);
          break;
        }
        case "AES encrypt":
        case "AES decrypt": {
          if (password.length < 12)
            throw new Error("Use a passphrase of at least 12 characters");
          const encode = (x: Uint8Array) => btoa(String.fromCharCode(...x));
          const decode = (s: string) =>
            Uint8Array.from(atob(s), (c) => c.charCodeAt(0));
          const encrypt = tool === "AES encrypt";
          const parts = encrypt ? [] : left.split(".");
          const salt = encrypt
            ? crypto.getRandomValues(new Uint8Array(16))
            : decode(parts[0]);
          const iv = encrypt
            ? crypto.getRandomValues(new Uint8Array(12))
            : decode(parts[1]);
          const material = await crypto.subtle.importKey(
            "raw",
            new TextEncoder().encode(password),
            "PBKDF2",
            false,
            ["deriveKey"],
          );
          const key = await crypto.subtle.deriveKey(
            { name: "PBKDF2", salt, iterations: 210000, hash: "SHA-256" },
            material,
            { name: "AES-GCM", length: 256 },
            false,
            ["encrypt", "decrypt"],
          );
          result = encrypt
            ? [
                encode(salt),
                encode(iv),
                encode(
                  new Uint8Array(
                    await crypto.subtle.encrypt(
                      { name: "AES-GCM", iv },
                      key,
                      new TextEncoder().encode(left),
                    ),
                  ),
                ),
              ].join(".")
            : new TextDecoder().decode(
                await crypto.subtle.decrypt(
                  { name: "AES-GCM", iv },
                  key,
                  decode(parts[2]),
                ),
              );
          break;
        }
        default:
          result = left;
      }
      setOutput(result);
    } catch (e) {
      setOutput(String(e));
    }
  }
  const activeTool = utilityTools.find((t) => t.name === tool) || utilityTools[0];
  return (
    <>
      <PageHeader eyebrow="Dev Utilities" title="Utilities" description="Preview websites, format data, and generate API exports." />
      <GitHubPostman allowLocal={Boolean(roles?.some(role => ["ROLE_ADMIN", "ROLE_DEVELOPER", "ROLE_TESTER"].includes(role)))} allowServerLocal={roles?.includes("ROLE_ADMIN") ?? false} connections={githubConnections} onConnect={() => setPage("GitHub")} />
      <div className="utility-browser">
        <input aria-label="Search developer utilities" placeholder="Search utilities…" value={utilitySearch} onChange={event => setUtilitySearch(event.target.value)} />
        <div
          role="tablist"
          aria-label="Developer utilities"
          onKeyDown={(event) => handleTablistKeyDown(event, visibleUtilityTools, utilityFocusTool, setTool)}
        >
          {visibleUtilityGroups.map(([group, tools]) => (
            <section className="utility-group" key={group} role="presentation">
              <h3>{group}</h3>
              <div className="utility-tabs" role="presentation">
                {tools.map((t) => (
                  <button
                    type="button"
                    role="tab"
                    aria-selected={tool === t}
                    tabIndex={utilityFocusTool === t ? 0 : -1}
                    className={tool === t ? "selected" : ""}
                    key={t}
                    onClick={() => setTool(t)}
                  >
                    {t}
                  </button>
                ))}
              </div>
            </section>
          ))}
        </div>
        {!visibleUtilityGroups.length && <div className="empty"><p>No utilities match this search.</p></div>}
      </div>
      <div hidden={tool !== "Browser"}><UtilityBrowser /></div>
      {tool !== "Browser" && (
        <>
          <span className="section-label">{activeTool.name} — {activeTool.description}</span>
          <div className="two-cols" style={{ marginTop: 8 }}>
            <Panel title="Input">
              <textarea
                aria-label="Utility input"
                className="code tall"
                value={left}
                onChange={(e) => setLeft(e.target.value)}
              />
              {(tool.includes("compare") || tool === "Regex") && (
                <Field
                  label={tool === "Regex" ? "Regex pattern" : "Comparison input"}
                >
                  <textarea
                    className="code"
                    value={right}
                    onChange={(e) => setRight(e.target.value)}
                  />
                </Field>
              )}
              {tool.startsWith("AES") && (
                <Field label="Passphrase">
                  <input
                    type="password"
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                  />
                </Field>
              )}
              <button className="primary" onClick={execute}>
                Run {tool}
              </button>
            </Panel>
            <Panel title="Output">
              <JsonView value={output} />
              <button onClick={() => navigator.clipboard.writeText(output)}>
                <Copy size={14} /> Copy
              </button>
            </Panel>
          </div>
        </>
      )}
    </>
  );
}
function ConnectorEditor({
  value,
  onClose,
  onSave,
  referencesOnly = false,
}: {
  value: Row;
  onClose: () => void;
  onSave: (c: Row) => Promise<void>;
  referencesOnly?: boolean;
}) {
  const [config, setConfig] = useState<Row>({ ...value }),
    [error, setError] = useState(""),
    [credential, setCredential] = useState(""),
    [busy, setBusy] = useState(false),
    [diagnostic, setDiagnostic] = useState("");
  const [aiUrl, setAiUrl] = useState(() => value.aiChatEnabled
    ? (value.baseUrl || "").replace(/\/$/, "") + (value.chatPath || "") : "");
  const [aiTemplate, setAiTemplate] = useState(() => pretty(value.aiRequestTemplate || {
    messages: [{ role: "user", content: "{{prompt}}" }], stream: false,
  }));
  const [aiHeaders, setAiHeaders] = useState(() => pretty(value.aiHeaders || {}));
  const [stylusSetup, setStylusSetup] = useState("http");
  const [curlTemplate, setCurlTemplate] = useState("");
  function applyCurl(command: string) {
    const imported = importAiCurl(command);
    setAiUrl(imported.url);
    setAiHeaders(pretty(imported.headers));
    if (imported.body) setAiTemplate(imported.body);
    setConfig(previous => ({ ...previous, aiMethod: imported.method, authType: imported.authType, secretRef: imported.secretRef }));
  }
  const [curlInput, setCurlInput] = useState("");
  const [curlImport, setCurlImport] = useState<LiveAiCurlImport | null>(null);
  const [pendingHeaderSecrets, setPendingHeaderSecrets] = useState<{ ref: string; value: string }[]>([]);
  // Import a live cURL command copied from the browser's Network tab.
  // Parsing runs in the browser; the token goes to the encrypted credential
  // field and other sensitive headers become vault references saved with the
  // connection. The pasted command itself is never sent anywhere.
  function applyLiveCurl() {
    setError("");
    try {
      const imported = importLiveAiCurl(curlInput);
      setAiUrl(imported.url);
      let currentHeaders: Record<string, string> = {};
      try { currentHeaders = JSON.parse(aiHeaders || "{}") as Record<string, string>; } catch { currentHeaders = {}; }
      const nextHeaders: Record<string, string> = { ...currentHeaders };
      const removeNames = (names: string[]) => {
        for (const name of names) {
          for (const key of Object.keys(nextHeaders)) {
            if (key.toLowerCase() === name.toLowerCase()) delete nextHeaders[key];
          }
        }
      };
      removeNames(curlImport?.headerNames || []);
      removeNames(Object.keys(imported.headers));
      for (const [name, value] of Object.entries(imported.headers)) nextHeaders[name] = value;
      setAiHeaders(pretty(nextHeaders));
      if (imported.body) setAiTemplate(imported.body);
      setPendingHeaderSecrets(imported.headerSecrets);
      if (imported.authType !== "NONE") {
        setCredential(imported.credential);
        setConfig(previous => ({ ...previous, aiMethod: imported.method, authType: imported.authType, secretRef: imported.secretRef || previous.secretRef || "" }));
      } else {
        setConfig(previous => ({ ...previous, aiMethod: imported.method }));
      }
      setCurlImport(imported);
    } catch (failure) {
      setError(String(failure));
      setCurlImport(null);
    }
  }
  const [connectionTestPrompt, setConnectionTestPrompt] = useState("Reply with OK.");
  const set = (key: string, v: unknown) =>
    setConfig((c) => ({ ...c, [key]: v }));
  return (
    <div className="modal-backdrop">
      <section className="modal" role="dialog" aria-label="Configure connector">
        <header>
          <div>
            <Badge tone="purple">INTEGRATION HUB</Badge>
            <h2 style={{ marginTop: 10 }}>Configure {value.name}</h2>
          </div>
          <button onClick={onClose}>Close</button>
        </header>
        <div className="two-cols compact">
          <Field label="Display name">
            <input
              value={config.name}
              onChange={(e) => set("name", e.target.value)}
            />
          </Field>
          <Field label="Provider">
            <select
              value={config.provider}
              onChange={(event) => {
                const provider = event.target.value;
                setConfig(current => ({
                  ...current, provider,
                  aiChatEnabled: provider === "jira" || provider === "github" ? false : current.aiChatEnabled,
                  authType: provider === "jira" ? "JIRA_TOKEN" : current.authType === "JIRA_TOKEN" ? "BEARER" : current.authType,
                }));
                setCredential("");
              }}
            >
              {Object.keys(providerDescriptions).map((p) => (
                <option key={p}>{p}</option>
              ))}
            </select>
          </Field>
          {(!config.aiChatEnabled || config.provider === "jira") && <Field label={config.provider === "jira" ? "Jira site or API gateway URL" : "Base URL"}>
            <input
              value={config.baseUrl}
              onChange={(e) => set("baseUrl", e.target.value)}
            />
          </Field>}
          <Field label="Authentication">
            <select
              aria-label="Authentication"
              value={config.authType}
              onChange={(e) => {set("authType", e.target.value);setCredential("");setDiagnostic("");}}
            >
              {["NONE", "BEARER", "BASIC", "AUTHORIZATION", ...(config.provider === "jira" ? ["JIRA_TOKEN"] : []), "API_KEY", "OAUTH2_CLIENT", "WINDOWS"].map(
                (a) => (
                  <option key={a}>{a}</option>
                ),
              )}
            </select>
          </Field>
          {config.provider === "jira" && <>
            <Field label="Jira deployment">
              <select value={config.jiraDeployment || "cloud"} onChange={event => {
                const deployment = event.target.value;
                setConfig(current => ({
                  ...current, jiraDeployment: deployment, authType: deployment === "cloud" ? "JIRA_TOKEN" : "BEARER",
                }));
                setCredential("");
              }}><option value="cloud">Jira Cloud</option><option value="data-center">Jira Data Center</option></select>
            </Field>
            {config.authType === "JIRA_TOKEN" && <Field label="Atlassian account email">
              <input type="email" value={config.jiraEmail || ""} onChange={event => set("jiraEmail", event.target.value)} />
            </Field>}
            <p className="muted">Cloud profile API tokens use JIRA_TOKEN with your Atlassian email. For scoped Cloud tokens, use https://api.atlassian.com/ex/jira/CLOUD_ID. Data Center personal access tokens use BEARER.</p>
          </>}
          <Field label="Secret reference">
            <input
              value={config.secretRef || ""}
              placeholder="devin-token"
              onChange={(e) => set("secretRef", e.target.value)}
            />
          </Field>
          {referencesOnly && config.authType !== "NONE" && <p className="muted">Choose a reference from the Integration Hub vault. This editor only saves reference names.</p>}
          {config.authType === "WINDOWS" && <>
            <Field label="Windows protocol"><select aria-label="Windows protocol" value={config.windowsProtocol || "NEGOTIATE"} onChange={e=>set("windowsProtocol",e.target.value)}><option value="NEGOTIATE">Windows Negotiate (Kerberos / SSPI)</option><option value="NTLM">Windows NTLM</option></select></Field>
            <Field label="Windows identity"><select aria-label="Windows identity" value={config.windowsUseCurrentUser === false ? "explicit" : "current"} onChange={e=>{set("windowsUseCurrentUser",e.target.value==="current");setCredential("");setDiagnostic("");}}><option value="current">Use the application process Windows account</option><option value="explicit">Use a configured Windows username/password</option></select></Field>
            {config.windowsUseCurrentUser === false && <Field label="Windows username"><input aria-label="Windows username" value={config.windowsUsername || ""} placeholder="DOMAIN\\username or user@domain" onChange={e=>set("windowsUsername",e.target.value)}/></Field>}
            <p className="muted">Optional per connection. Requires Windows curl.exe with SSPI, HTTPS and a server-configured WINDOWS_AUTH_HOSTS allowlist. The current account is the account running Spring Boot/IntelliJ, not a remote browser user's Windows account. Browser SSO and streaming are separate capabilities.</p>
            {config.id && <button type="button" disabled={busy} onClick={async()=>{setBusy(true);setError("");try{await post("/integrations/"+config.id+"/windows/check");setDiagnostic("Windows runtime ready. Destination login has not been tested. Use the connector read console to verify access.");}catch(e){setError(String(e));}finally{setBusy(false);}}}>Check saved Windows configuration</button>}
          </>}
          {!referencesOnly && (config.authType !== "WINDOWS" || config.windowsUseCurrentUser === false) && <Field label={
            config.authType === "WINDOWS" ? "Windows password (encrypted in vault)" :
            config.authType === "AUTHORIZATION" ? "Authorization header value (leave blank to keep existing)" :
            config.authType === "JIRA_TOKEN" ? "Jira API token (leave blank to keep existing)" :
            "New credential (leave blank to keep existing)"}>
            <input
              type="password"
              autoComplete="new-password"
              value={credential}
              onChange={(e) => setCredential(e.target.value)}
            />
          </Field>}
          {config.authType === "API_KEY" && (
            <Field label="API key header">
              <input
                value={config.headerName || "X-API-Key"}
                onChange={(e) => set("headerName", e.target.value)}
              />
            </Field>
          )}
          {config.authType === "OAUTH2_CLIENT" && (
            <>
              <Field label="Client ID">
                <input
                  value={config.clientId || ""}
                  onChange={(e) => set("clientId", e.target.value)}
                />
              </Field>
              <Field label="Token path (same host)">
                <input
                  value={config.tokenPath || "/oauth/token"}
                  onChange={(e) => set("tokenPath", e.target.value)}
                />
              </Field>
              <Field label="Scopes">
                <input
                  value={config.scope || ""}
                  onChange={(e) => set("scope", e.target.value)}
                />
              </Field>
            </>
          )}
          {config.provider === "friday" && (
            <>
              <Field label="Friday workspace ID">
                <input
                  value={config.workspaceId || ""}
                  onChange={(e) => set("workspaceId", e.target.value)}
                />
              </Field>
              {[
                "specApproved",
                "prCreated",
                "testsFailed",
                "sprintOverCapacity",
              ].map((event) => (
                <Field label={event + " signal ID"} key={event}>
                  <input
                    value={config.eventSignals?.[event] || ""}
                    onChange={(e) =>
                      set("eventSignals", {
                        ...config.eventSignals,
                        [event]: e.target.value,
                      })
                    }
                  />
                </Field>
              ))}
            </>
          )}
          {config.provider === "devin" && (
            <Field label="Devin organization ID">
              <input
                value={config.organizationId || ""}
                onChange={(e) => set("organizationId", e.target.value)}
              />
            </Field>
          )}
          {["openai", "ollama", "azure", "anthropic"].includes(
            config.provider,
          ) && (
            <>
              <Field label="Model / deployment">
                <input
                  value={config.model || ""}
                  onChange={(e) => set("model", e.target.value)}
                />
              </Field>
              <Field label="Chat endpoint path">
                <input
                  value={config.chatPath || "/v1/chat/completions"}
                  onChange={(e) => set("chatPath", e.target.value)}
                />
              </Field>
            </>
          )}
        </div>
        {config.provider !== "jira" && config.provider !== "github" && <Panel title="AI request from Network tab">
          <label><input type="checkbox" checked={!!config.aiChatEnabled} onChange={event => {
            const enabled = event.target.checked;
            setConfig(current => ({
              ...current, aiChatEnabled: enabled,
              authType: enabled && current.authType === "NONE" ? "AUTHORIZATION" : current.authType,
            }));
          }} /> Use a configurable AI request</label>
          {config.aiChatEnabled && <>
            <Field label="Import from cURL (Network tab)">
              <textarea className="code" rows={4} value={curlInput}
                placeholder="curl 'https://gateway.example.com/chat' -H 'Authorization: Bearer …' --data-raw '{…}'"
                onChange={event => setCurlInput(event.target.value)} />
            </Field>
            <p className="muted">In your browser, open DevTools → Network tab → right-click the AI request → Copy → Copy as cURL, then paste it here and click Import. The URL, method, headers and body are filled in automatically. The token goes into the encrypted credential field and other sensitive headers become vault references. Nothing leaves this page until you save.</p>
            <div className="toolbar">
              <button type="button" onClick={applyLiveCurl}>Import from cURL</button>
              {curlInput && <button type="button" onClick={() => { setCurlInput(""); setCurlImport(null); }}>Clear</button>}
            </div>
            {curlImport && <div className="curl-import-summary">
              <p><b>Imported {curlImport.method} {curlImport.url}</b></p>
              <ul>
                {Object.entries(curlImport.displayHeaders).map(([name, shown]) => (
                  <li key={name}>{name}: {shown}</li>
                ))}
              </ul>
              {curlImport.notes.map((note) => <p className="muted" key={note}>{note}</p>)}
            </div>}
            <Field label="Full AI request URL"><input type="url" value={aiUrl} onChange={event => setAiUrl(event.target.value)} /></Field>
            <div className="two-cols compact">
              <Field label="AI request method"><select value={config.aiMethod || "POST"} onChange={event => set("aiMethod", event.target.value)}>
                <option>POST</option><option>GET</option>
              </select></Field>
              <Field label="Read-only test path (same host)"><input placeholder="/health" value={config.aiProbePath || ""}
                onChange={event => set("aiProbePath", event.target.value)} /></Field>
            </div>
            <Field label="Additional AI headers (JSON)">
              <textarea className="code" rows={3} value={aiHeaders} onChange={event => setAiHeaders(event.target.value)} />
            </Field>
            <p className="muted">Use vault references for custom headers, for example {pretty({"X-Internal-Key":"{{vault:stylus-key}}"})}.</p>
            {config.aiMethod !== "GET" && <Field label="AI request JSON template"><textarea className="code" value={aiTemplate} onChange={event => setAiTemplate(event.target.value)} /></Field>}
            {config.aiMethod !== "GET" && <Field label="AI request body encoding"><select value={config.aiBodyFormat || "json"} onChange={event => set("aiBodyFormat", event.target.value)}>
              <option value="json">JSON</option>
              <option value="multipart">Multipart form (one part per template field)</option>
            </select></Field>}
            {config.provider === "stylus" && <>
              <Field label="Stylus setup method"><select value={stylusSetup} onChange={event => setStylusSetup(event.target.value)}>
                <option value="http">Direct HTTP</option><option value="curl">Redacted cURL / Bash template</option>
              </select></Field>
              {stylusSetup === "curl" && <>
                <Field label="Redacted cURL template"><textarea className="code" rows={4} value={curlTemplate}
                  placeholder="curl -X POST 'https://gateway.example.com/chat' …"
                  onChange={event => setCurlTemplate(event.target.value)}
                  onPaste={event => {
                    event.preventDefault();
                    setError("");
                    try {
                      const imported = importAiCurl(event.clipboardData.getData("text"));
                      setCurlTemplate(exportAiCurl(imported.url, imported.method, imported.headers, imported.body, imported.authType, imported.secretRef));
                    } catch (failure) { setError(String(failure)); }
                  }} /></Field>
                <div className="toolbar">
                  <button type="button" onClick={() => {setError("");try {applyCurl(curlTemplate);} catch (failure) {setError(String(failure));}}}>Import cURL fields</button>
                  <button type="button" onClick={() => {
                    setError("");
                    try {
                      const generated = exportAiCurl(aiUrl, config.aiMethod || "POST", JSON.parse(aiHeaders), aiTemplate, config.authType, config.secretRef);
                      importAiCurl(generated);
                      setCurlTemplate(generated);
                    } catch (failure) {setError(String(failure));}
                  }}>Generate redacted cURL</button>
                </div>
                <p className="muted">Use placeholders like Bearer {"{{vault:stylus-token}}"} before pasting. Import reads HTTP fields only.</p>
              </>}
            </>}
            {config.aiMethod !== "GET" && <label><input type="checkbox" checked={!!config.aiRequiresApproval}
              onChange={event => set("aiRequiresApproval", event.target.checked)} /> Queue requests that create external tasks for approval</label>}
            <p className="muted">Use the request URL and JSON payload. Replace the message text with {"{{prompt}}"} and put the Authorization value in the encrypted credential field. If the response uses SSE, choose the JSON pointer for each text delta.</p>
            <Field label="AI response format">
              <select value={config.aiResponseFormat || "json"} onChange={event => set("aiResponseFormat", event.target.value)}>
                <option value="json">JSON / text</option><option value="sse">Server-sent events (text deltas)</option>
              </select>
            </Field>
            <Field label="AI response JSON pointer">
              <input value={config.aiResponsePointer || ""} placeholder={config.aiResponseFormat === "sse" ? "/choices/0/delta/content" : "/choices/0/message/content"} onChange={event => set("aiResponsePointer", event.target.value)} />
            </Field>
            {!referencesOnly && value.id && value.enabled && value.aiChatEnabled && !value.aiRequiresApproval && <div className="toolbar">
              <input aria-label="AI test prompt" value={connectionTestPrompt} onChange={event => setConnectionTestPrompt(event.target.value)} />
              <button type="button" disabled={busy} onClick={async () => {
                setBusy(true); setError(""); setDiagnostic("");
                try {
                  const result = await post("/integrations/" + value.id + "/ai", { prompt: connectionTestPrompt });
                  setDiagnostic("Provider responded. " + String(typeof result.response === "string" ? result.response : pretty(result.response)).slice(0, 240));
                } catch (error) { setError(String(error)); }
                finally { setBusy(false); }
              }}>Test saved AI connection</button>
            </div>}
          </>}
        </Panel>}
        <Panel title="AI test generation">
          <label><input type="checkbox" checked={!!config.testGenerationEnabled} onChange={e => set("testGenerationEnabled",e.target.checked)}/> Allow this connection to generate test drafts</label>
          {config.testGenerationEnabled && config.aiChatEnabled && <p className="muted">Test generation uses the AI request template and response mapping above.</p>}
          {config.testGenerationEnabled && !config.aiChatEnabled && <>
            <Field label="Test generation protocol"><select value={config.testGenerationProtocol || (["openai","azure","anthropic","ollama"].includes(config.provider) ? config.provider : "custom-json")} onChange={e=>set("testGenerationProtocol",e.target.value)}>
              <option value="openai">OpenAI-compatible JSON API</option><option value="azure">Azure OpenAI-compatible API</option><option value="anthropic">Anthropic Messages</option><option value="ollama">Ollama JSON API</option><option value="custom-json">Approved enterprise JSON gateway</option>
            </select></Field>
            <Field label="Generation endpoint path"><input value={config.chatPath || ""} placeholder="/approved/chat/endpoint" onChange={e=>set("chatPath",e.target.value)}/></Field>
            <Field label="Generation model / deployment"><input value={config.model || ""} onChange={e=>set("model",e.target.value)}/></Field>
            <Field label="Prompt JSON field (enterprise gateway)"><input value={config.testPromptField || "prompt"} onChange={e=>set("testPromptField",e.target.value)}/></Field>
            <Field label="Response JSON pointer (optional)"><input value={config.testResponsePointer || ""} placeholder="/result/text" onChange={e=>set("testResponsePointer",e.target.value)}/></Field>
            <p className="muted">Friday, Stylus and Microsoft services require an approved API or gateway with matching request/response schemas. This does not automate their chat website. Private network restrictions still apply.</p>
          </>}
        </Panel>
        <Field label="Allowed workspace roles">
          <div className="toolbar">
            {["ADMIN", "REVIEWER", "DEVELOPER", "TESTER"].map((role) => (
              <label key={role}>
                <input
                  type="checkbox"
                  checked={(config.allowedRoles || []).includes(role)}
                  onChange={(e) =>
                    set(
                      "allowedRoles",
                      e.target.checked
                        ? [...(config.allowedRoles || []), role]
                        : (config.allowedRoles || []).filter(
                            (r: string) => r !== role,
                          ),
                    )
                  }
                />{" "}
                {role}
              </label>
            ))}
          </div>
        </Field>
        <label>
          <input
            type="checkbox"
            checked={!!config.enabled}
            onChange={(e) => set("enabled", e.target.checked)}
          />{" "}
          Enable this connection
        </label>
        <p className="muted">
          Credentials are sent only to the configured destination. Add its host
          to the server allowlist. OAuth2 client credentials are obtained
          server-side; interactive OAuth consent is not part of this connector
          type.
        </p>
        {diagnostic && <p role="status" className="muted">{diagnostic}</p>}
        {error && (
          <p className="error" role="alert">
            {error}
          </p>
        )}
        <footer>
          <button onClick={onClose}>Cancel</button>
          <button
            className="primary"
            disabled={busy}
            onClick={async () => {
              setBusy(true);
              try {
                const next = { ...config };
                if (next.aiChatEnabled) {
                  const url = new URL(aiUrl.trim());
                  if (!["http:", "https:"].includes(url.protocol) || url.username || url.password || url.hash) {
                    throw new Error("Enter an HTTP(S) AI endpoint without embedded credentials or a fragment");
                  }
                  next.baseUrl = url.origin;
                  next.chatPath = url.pathname + url.search;
                  next.aiMethod ||= "POST";
                  next.aiHeaders = JSON.parse(aiHeaders);
                  if (!next.aiHeaders || typeof next.aiHeaders !== "object" || Array.isArray(next.aiHeaders)) {
                    throw new Error("Enter custom headers as a JSON object");
                  }
                  if (next.aiMethod === "POST") {
                    next.aiRequestTemplate = JSON.parse(aiTemplate);
                    if (!next.aiRequestTemplate || typeof next.aiRequestTemplate !== "object" ||
                        Array.isArray(next.aiRequestTemplate) || !aiTemplate.includes("{{prompt}}")) {
                      throw new Error("Enter a JSON object template containing {{prompt}}");
                    }
                  } else {
                    next.aiRequiresApproval = false;
                    next.testGenerationEnabled = false;
                  }
                  if (next.aiRequiresApproval) next.testGenerationEnabled = false;
                }
                if (credential && !(config.authType === "WINDOWS" && config.windowsUseCurrentUser !== false)) {
                  next.secretRef ||= "connector-" + crypto.randomUUID();
                  await request(
                    "/integrations/secrets/" +
                      encodeURIComponent(next.secretRef),
                    { method: "PUT", body: pretty({ value: credential }) },
                  );
                  setCredential("");
                }
                for (const secret of pendingHeaderSecrets) {
                  await request(
                    "/integrations/secrets/" +
                      encodeURIComponent(secret.ref),
                    { method: "PUT", body: pretty({ value: secret.value }) },
                  );
                }
                setPendingHeaderSecrets([]);
                await onSave(next);
                onClose();
              } catch (e) {
                setError(String(e));
              } finally {
                setBusy(false);
              }
            }}
          >
            Save connection
          </button>
        </footer>
      </section>
    </div>
  );
}

