import { useEffect, useState } from "react";
import { diffLines, createTwoFilesPatch } from "diff";
import yaml from "js-yaml";
import { Download, Upload, X } from "lucide-react";
import { download, pretty, request, type Row } from "./api";
import { Badge, EmptyState, ErrorState, Tabs } from "./components";
import { listOperations, object } from "./endpoint-model";
import "./contract-compare.css";

export type FileLine={before?:string;after?:string;oldNumber?:number;newNumber?:number;kind:"same"|"added"|"removed"|"changed"};
export function alignedLines(before:string,after:string):FileLine[]{const parts=diffLines(before,after),rows:FileLine[]=[];let oldNumber=1,newNumber=1;const lines=(s:string)=>s.replace(/\n$/,"").split("\n");for(let i=0;i<parts.length;i++){const part=parts[i];if(part.removed&&parts[i+1]?.added){const old=lines(part.value),next=lines(parts[++i].value);for(let n=0;n<Math.max(old.length,next.length);n++)rows.push({before:old[n],after:next[n],oldNumber:old[n]===undefined?undefined:oldNumber++,newNumber:next[n]===undefined?undefined:newNumber++,kind:old[n]===undefined?"added":next[n]===undefined?"removed":"changed"});}else for(const line of lines(part.value)){rows.push({before:part.added?undefined:line,after:part.removed?undefined:line,oldNumber:part.added?undefined:oldNumber++,newNumber:part.removed?undefined:newNumber++,kind:part.added?"added":part.removed?"removed":"same"});}}return rows;}
export function documentChanges(before:unknown,after:unknown,path=""):Row[]{if(JSON.stringify(before)===JSON.stringify(after))return [];if(before&&after&&typeof before==="object"&&typeof after==="object"&&!Array.isArray(before)&&!Array.isArray(after)){return [...new Set([...Object.keys(before),...Object.keys(after)])].flatMap(key=>documentChanges((before as Row)[key],(after as Row)[key],path+"/"+key.replace(/~/g,"~0").replace(/\//g,"~1")));}return [{path:path||"/",kind:before===undefined?"Added":after===undefined?"Removed":"Changed",before,after}];}

const SOURCE_TABS = [
  { id: "saved", label: "Saved contract" },
  { id: "paste", label: "Paste previous file" },
  { id: "upload", label: "Upload previous file" },
];

export default function ContractCompare({source,document,contracts,currentId,onOperation}:{source:string;document?:Row;contracts:Row[];currentId?:string;onOperation?:(operation:string)=>void}){
 const [mode,setMode]=useState("saved"),[selected,setSelected]=useState(""),[previous,setPrevious]=useState(""),[fileName,setFileName]=useState("previous.yaml"),[error,setError]=useState(""),[review,setReview]=useState<{before:string;after:string;changes:Row[];beforeDoc:Row;afterDoc:Row}|null>(null),[onlyChanges,setOnlyChanges]=useState(false),[view,setView]=useState("Files");
 useEffect(()=>{if(!review)return;const handler=(e:KeyboardEvent)=>{if(e.key==="Escape")setReview(null);};window.addEventListener("keydown",handler);return()=>window.removeEventListener("keydown",handler);},[review]);
 const [history,setHistory]=useState<Row[]>([]),[historyBusy,setHistoryBusy]=useState(false);
 useEffect(()=>{setHistory([]);setSelected("");},[currentId]);
 const currentVersion=document?.info?.version||"Unspecified";
 const oldContract=contracts.find(c=>c.id===selected)||history.find(c=>"history:"+c.revision===selected);const before=mode==="saved"?oldContract?.source||(oldContract?.document?yaml.dump(oldContract.document):""):previous;
 function compare(){setError("");try{if(!before.trim())throw new Error("Select a previous contract, or paste/upload its complete YAML or JSON file.");if(!source.trim())throw new Error("Enter the current contract in API Workspace first.");const left=yaml.load(before),right=yaml.load(source);setReview({before,after:source,changes:documentChanges(left,right),beforeDoc:object(left),afterDoc:object(right)});setOnlyChanges(false);setView("Files");}catch(e){setError(String(e));}}
 const rows=review?alignedLines(review.before,review.after):[];const previousOps=review?listOperations(review.beforeDoc):[],currentOps=review?listOperations(review.afterDoc):[];
 const operationForPath = (pointer: string) => {
   const parts = pointer.split("/");
   if (parts[1] !== "paths" || !parts[2] || !parts[3]) return undefined;
   const key = parts[3].toUpperCase() + " " + parts[2].replace(/~1/g, "/").replace(/~0/g, "~");
   return currentOps.find(operation => operation.key === key)?.key;
 };
 const added=currentOps.filter(o=>!previousOps.some(p=>p.key===o.key)),removed=previousOps.filter(o=>!currentOps.some(p=>p.key===o.key));
 const addedLines=rows.filter(r=>r.kind==="added"||r.kind==="changed").length;
 const removedLines=rows.filter(r=>r.kind==="removed"||r.kind==="changed").length;
 return <section className="contract-compare">
   <div className="cc-current">
     <strong>Current file</strong>
     <span>{document?.info?.title||"API Workspace editor"}</span>
     <Badge tone="neutral">v{currentVersion}</Badge>
     <small>Uses the complete editor text, including unsaved changes.</small>
   </div>
   <div className="cc-source-tabs">
     <Tabs tabs={SOURCE_TABS} active={mode} onChange={value => {setMode(value);setError("");}} />
   </div>
   {mode==="saved" ? (
     <label className="field"><span>Previous API/version</span>
       <select aria-label="Previous saved contract" value={selected} onChange={e=>setSelected(e.target.value)}>
         <option value="">Choose a previous contract</option>
         {contracts.map(c=><option key={c.id} value={c.id}>{c.name} · {c.version} · revision {c.revision}</option>)}
         {history.map(c=><option key={"history:"+c.revision} value={"history:"+c.revision}>Saved revision {c.revision} · {c.name} · v{c.version}</option>)}
       </select>
       {currentId&&<button disabled={historyBusy} onClick={async()=>{setHistoryBusy(true);setError("");try{setHistory(await request("/records/specs/"+currentId+"/versions"));}catch(e){setError(String(e));}finally{setHistoryBusy(false);}}}>
         {historyBusy?"Loading revisions…":"Load this API’s saved revisions"}
       </button>}
     </label>
   ) : (
     <>
       {mode==="upload"&&<label className="button"><Upload size={14}/> Choose previous YAML/JSON
         <input hidden type="file" accept=".yaml,.yml,.json" aria-label="Previous contract file" onChange={async e=>{try{const file=e.target.files?.[0];if(file){setPrevious(await file.text());setFileName(file.name);setError("");}}catch(e){setError(String(e));}}}/>
       </label>}
       <textarea className="code cc-previous" aria-label="Previous contract source" value={previous} onChange={e=>setPrevious(e.target.value)} placeholder="Paste the complete previous YAML or JSON contract…"/>
     </>
   )}
   <div className="toolbar">
     <button className="primary" onClick={compare}>Compare complete files</button>
     <span className="muted">Endpoints, schemas, parameters, headers, responses, security and metadata.</span>
   </div>
   {error&&<ErrorState title="Couldn't compare contracts" detail={error} />}
   {review&&<div className="modal-backdrop cc-backdrop">
     <section className="cc-dialog" role="dialog" aria-modal="true" aria-label="Contract comparison">
       <header>
         <div>
           <small>CONTRACT CHANGE REVIEW</small>
           <h2>What changed</h2>
         </div>
         <button aria-label="Close comparison" onClick={()=>setReview(null)}><X size={18}/></button>
       </header>
       <div className="cc-summary">
         <Badge tone="green">+{addedLines} lines</Badge>
         <Badge tone="red">−{removedLines} lines</Badge>
         <Badge tone="neutral">{review.changes.length} changed definitions</Badge>
         <Badge tone="green">{added.length} new endpoints</Badge>
         <Badge tone="red">{removed.length} removed endpoints</Badge>
       </div>
       <div className="cc-controls">
         <Tabs tabs={[{id:"Files",label:"Files"},{id:"What's new",label:"What's new"}]} active={view} onChange={setView} />
         {view==="Files"&&<label><input type="checkbox" checked={onlyChanges} onChange={e=>setOnlyChanges(e.target.checked)}/> Only changed lines</label>}
         <button onClick={()=>download("contract-comparison.patch",createTwoFilesPatch(mode==="upload"?fileName:"previous.yaml","current.yaml",review.before,review.after))}><Download size={13}/> Download patch</button>
       </div>
       {view==="Files" ? <>
         <div className="cc-file-headings"><strong>Previous · v{review.beforeDoc.info?.version||"Unspecified"}</strong><strong>Current · v{review.afterDoc.info?.version||"Unspecified"}</strong></div>
         <div className="cc-lines" aria-label="Side by side file differences">
           {rows.filter(r=>!onlyChanges||r.kind!=="same").map((r,i)=><div className={`cc-line ${r.kind}`} key={i}>
             <div className={r.before===undefined?"cc-blank":""}><span>{r.oldNumber??""}</span><i>{r.kind!=="same"&&r.before!==undefined?"−":""}</i><code>{r.before??""}</code></div>
             <div className={r.after===undefined?"cc-blank":""}><span>{r.newNumber??""}</span><i>{r.kind!=="same"&&r.after!==undefined?"+":""}</i><code>{r.after??""}</code></div>
           </div>)}
           {onlyChanges&&rows.every(r=>r.kind==="same")&&<EmptyState title="These files are identical" body="No lines changed between the previous and current contract." />}
         </div>
       </> : <div className="cc-what-new">
         <h3>Endpoint changes</h3>
         {added.map(o=><p className="cc-added" key={o.key}>Added {o.key}</p>)}
         {removed.map(o=><p className="cc-removed" key={o.key}>Removed {o.key}</p>)}
         {!added.length&&!removed.length&&<p className="muted">No endpoints were added or removed.</p>}
         <h3>Complete document changes</h3>
         {review.changes.map((c,i)=><details key={i}>
           <summary>
             <Badge tone={c.kind==="Added"?"green":c.kind==="Removed"?"red":"neutral"}>{c.kind}</Badge>
             <code>{c.path}</code>
           </summary>
           {onOperation&&operationForPath(c.path)&&<button onClick={()=>{setReview(null);onOperation(operationForPath(c.path)!);}}>Open affected operation</button>}
           <div><pre>{c.before===undefined?"Not present":pretty(c.before)}</pre><pre>{c.after===undefined?"Not present":pretty(c.after)}</pre></div>
         </details>)}
         {!review.changes.length&&<p className="muted">No parsed document changes. Formatting or comment changes still appear in Files.</p>}
       </div>}
     </section>
   </div>}
 </section>;
}
