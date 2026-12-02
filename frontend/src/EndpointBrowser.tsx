import { useState } from "react";
import { ChevronRight, FileJson, ShieldCheck, Inbox } from "lucide-react";
import { pretty, type Row } from "./api";
import { Badge, EmptyState, SearchField, Tabs } from "./components";
import { listOperations, resolve, object, operationParameters, mediaExamples, operationServer, type Operation } from "./endpoint-model";
import "./endpoint-browser.css";
import { RichDescription } from "./richText";

const text = (v: unknown) => typeof v === "string" ? v : v == null ? "" : pretty(v);

/** Method → badge tone, per DESIGN_SYSTEM.md v2 §1 / master prompt §20:
    GET blue, POST green, PUT amber, PATCH purple, DELETE red, HEAD/OPTIONS slate. */
const methodTone = (method: string): string =>
  ({ get: "blue", post: "green", put: "amber", delete: "red", patch: "purple" })[method.toLowerCase()] ?? "neutral";

function Warning({ node }: { node: Row }) {
  return node["x-preview-warning"] ? (
    <p className="ep-warning">{node["x-preview-warning"]} <code>{node.$ref}</code></p>
  ) : null;
}

export function Schema({ value, document, name = "body", required = false, depth = 0, trail = [] }: {
  value: unknown; document: Row; name?: string; required?: boolean; depth?: number; trail?: string[];
}) {
  if (typeof value === "boolean") return <p className="ep-description">{value ? "Any value is allowed" : "No value is allowed"}</p>;
  const raw = object(value), s = resolve(value, document), ref = typeof raw.$ref === "string" ? raw.$ref : "";
  if (depth > 8 || ref && trail.includes(ref)) return <div className="ep-schema-row"><code>{name}</code><span>Recursive schema <code>{ref}</code></span></div>;
  const next = ref ? [...trail, ref] : trail;
  const children = Object.entries(object(s.properties));
  const type = Array.isArray(s.type) ? s.type.join(" | ") : s.type || (s.properties ? "object" : s.oneOf ? "oneOf" : s.anyOf ? "anyOf" : s.allOf ? "allOf" : "schema");
  const constraintKeys = ["enum", "minimum", "maximum", "exclusiveMinimum", "exclusiveMaximum", "minLength", "maxLength", "pattern", "minItems", "maxItems", "default", "additionalProperties"];
  return (
    <div className="ep-schema-node">
      <div className="ep-schema-row">
        <code>{name}</code>
        <span className="ep-type">{text(type)}{s.format ? " · " + s.format : ""}</span>
        {required && <Badge tone="red">required</Badge>}
        {s.readOnly && <span>read only</span>}
        {s.writeOnly && <span>write only</span>}
        {(s.nullable || Array.isArray(s.type) && s.type.includes("null")) && <span>nullable</span>}
        {s.deprecated && <Badge tone="red">deprecated</Badge>}
      </div>
      {s.description && <RichDescription value={text(s.description)} className="ep-description" />}
      <Warning node={s} />
      {Object.keys(s).some(k => constraintKeys.includes(k)) && (
        <div className="ep-constraints">
          {constraintKeys.filter(k => s[k] !== undefined).map(k => (
            <span key={k}>{k}: <code>{text(s[k])}</code></span>
          ))}
        </div>
      )}
      {(children.length > 0 || s.items || s.allOf || s.oneOf || s.anyOf) && (
        <details open={depth < 2}>
          <summary>Fields and schema variants</summary>
          <div className="ep-schema-children">
            {children.map(([key, v]) => (
              <Schema key={key} value={v} document={document} name={key}
                required={Array.isArray(s.required) && s.required.includes(key)} depth={depth + 1} trail={next} />
            ))}
            {s.items && <Schema value={s.items} document={document} name="items[]" depth={depth + 1} trail={next} />}
            {["allOf", "oneOf", "anyOf"].map(kind => Array.isArray(s[kind]) && s[kind].map((v: unknown, i: number) => (
              <Schema key={kind + i} value={v} document={document} name={`${kind} · ${i + 1}`} depth={depth + 1} trail={next} />
            )))}
          </div>
        </details>
      )}
    </div>
  );
}

export function Media({ content, document, mode, tabs = false }: {
  content: unknown; document: Row; mode: "request" | "response"; tabs?: boolean;
}) {
  const entries = Object.entries(object(content));
  const [selected, setSelected] = useState("");
  const [exampleName, setExampleName] = useState("");
  const [view, setView] = useState("Example Value");
  const mediaType = entries.some(([key]) => key === selected) ? selected : entries[0]?.[0];
  const media = object(entries.find(([key]) => key === mediaType)?.[1]);
  const examples = mediaExamples(media, document, mode);
  const example = examples.find(entry => entry.name === exampleName) || examples[0];
  if (!entries.length) return (
    <EmptyState title="No body defined"
      body={`No ${mode} body is defined for this response or operation.`} />
  );
  return <>
    <div className="ep-section-heading">
      <h4>Content</h4>
      <select aria-label={mode + " content type"} value={mediaType} onChange={event => { setSelected(event.target.value); setExampleName(""); }}>
        {entries.map(([key]) => <option key={key}>{key}</option>)}
      </select>
    </div>
    {tabs && (
      <div className="ep-media-tabs">
        <Tabs tabs={[{ id: "Example Value", label: "Example Value" }, { id: "Schema", label: "Schema" }]}
          active={view} onChange={setView} />
      </div>
    )}
    {(!tabs || view === "Schema") && (media.schema !== undefined
      ? <Schema value={media.schema} document={document} />
      : <EmptyState title="No schema defined" body="No schema is defined for this media type." />)}
    {(!tabs || view === "Example Value") && (example ? <>
      <div className="ep-section-heading">
        <h4>{example.generated ? "Generated schema example" : "Documented example"}</h4>
        {examples.length > 1 && (
          <select aria-label={mode + " example"} value={example.name} onChange={event => setExampleName(event.target.value)}>
            {examples.map(entry => <option key={entry.name}>{entry.name}</option>)}
          </select>
        )}
      </div>
      <pre className="ep-example" aria-label={mode + " object example"}>{typeof example.value === "string" ? example.value : pretty(example.value)}</pre>
      {example.generated && <p className="ep-caption">Illustrative values generated from the schema.</p>}
    </> : <EmptyState title="No example defined" body="No example is defined for this media type." />)}
    {media.encoding && <details className="ep-extra"><summary>Encoding definitions</summary><pre className="ep-example">{pretty(media.encoding)}</pre></details>}
  </>;
}

function Parameters({ parameters, document }: { parameters: Row[]; document: Row }) {
  return <>
    {["path", "query", "header", "cookie"].map(location => {
      const rows = parameters.filter(p => p.in === location);
      return rows.length ? (
        <section className="ep-parameter-group" key={location}>
          <h4>{location === "header" ? "Request headers" : location[0].toUpperCase() + location.slice(1) + " parameters"} <span>{rows.length}</span></h4>
          {rows.map((p, i) => (
            <details className="ep-parameter" key={String(p.name) + i} open>
              <summary>
                <code>{text(p.name)}</code>
                <span className="ep-type">{text(resolve(p.schema, document).type) || "schema"}</span>
                {(p.required || location === "path") && <Badge tone="red">required</Badge>}
                {p.deprecated && <Badge tone="red">deprecated</Badge>}
              </summary>
              {p.description && <RichDescription value={text(p.description)} className="ep-description" />}
              {p.example !== undefined && <pre className="ep-example">{text(p.example)}</pre>}
              {p.examples && <details><summary>Parameter examples</summary><pre className="ep-example">{pretty(p.examples)}</pre></details>}
              {p.schema && <Schema value={p.schema} document={document} name={String(p.name)} />}
              <Warning node={p} />
              {p.content && <Media content={p.content} document={document} mode="request" />}
              {(p.style || p.explode !== undefined) && <p className="ep-caption">Style: {p.style || "default"} · Explode: {String(p.explode ?? "default")}</p>}
            </details>
          ))}
        </section>
      ) : null;
    })}
    {parameters.filter(p => !p.in).map((p, i) => <Warning key={i} node={p} />)}
    {!parameters.length && (
      <EmptyState title="No parameters defined"
        body="No path, query, cookie or custom header parameters are defined. Authentication headers are described under Authentication." />
    )}
  </>;
}

function Responses({ item, document }: { item: Operation; document: Row }) {
  const [code, setCode] = useState("");
  const responses = Object.entries(object(item.operation.responses));
  const active = responses.some(([key]) => key === code) ? code : responses[0]?.[0];
  const response = resolve(responses.find(([key]) => key === active)?.[1], document);
  if (!responses.length) return (
    <EmptyState title="No responses defined" body="No responses are defined for this endpoint." />
  );
  return <>
    <div className="ep-status-list" aria-label="Response status codes">
      {responses.map(([status, value]) => (
        <button className={(status === active ? "selected " : "") + (/^2/.test(status) ? "success" : "error-status")}
          key={status} onClick={() => setCode(status)}>
          <b>{status}</b><span>{text(resolve(value, document).description) || "Response"}</span>
        </button>
      ))}
    </div>
    <section className="ep-response-definition">
      <h4>{active} response</h4>
      <RichDescription value={text(response.description)} className="ep-description" />
      <Warning node={response} />
      {Object.keys(object(response.headers)).length > 0 && <>
        <div className="ep-section-heading"><h4>Response headers</h4></div>
        {Object.entries(object(response.headers)).map(([name, v]) => {
          const h = resolve(v, document);
          return (
            <details className="ep-parameter" key={name}>
              <summary><code>{name}</code>{h.required && <Badge tone="red">required</Badge>}</summary>
              <RichDescription value={text(h.description)} className="ep-description" />
              <Warning node={h} />
              {h.schema && <Schema name={name} value={h.schema} document={document} />}
              {h.example !== undefined && <pre className="ep-example">{text(h.example)}</pre>}
            </details>
          );
        })}
      </>}
      <Media key={active} content={response.content} document={document} mode="response" />
      {response.links && <details className="ep-extra"><summary>Response links</summary><pre className="ep-example">{pretty(response.links)}</pre></details>}
    </section>
  </>;
}

function Authentication({ item, document }: { item: Operation; document: Row }) {
  const requirements = item.operation.security !== undefined ? item.operation.security : document.security;
  if (!Array.isArray(requirements) || !requirements.length) return (
    <EmptyState icon={<ShieldCheck size={22} aria-hidden="true" />} title="No authentication required"
      body={Array.isArray(requirements) ? "This endpoint declares no authentication requirement." : "Authentication is not specified in this contract."} />
  );
  return <>
    <p className="ep-caption">Alternatives are separated by OR. Schemes within one alternative are required together.</p>
    {requirements.map((group: Row, i: number) => (
      <section className="ep-security-group" key={i}>
        <h4>Alternative {i + 1}{i > 0 ? " · OR" : ""}</h4>
        {Object.keys(group).length === 0 ? <p>Anonymous access is allowed by this alternative.</p> : Object.entries(group).map(([name, scopes]) => {
          const s = resolve(object(document.components).securitySchemes?.[name], document);
          return (
            <div className="ep-security-scheme" key={name}>
              <strong><ShieldCheck size={14} />{name}</strong>
              <p>{text(s.type) || "Undefined scheme"}{s.scheme ? " · " + s.scheme : ""}{s.bearerFormat ? " · " + s.bearerFormat : ""}</p>
              {s.name && <p>{s.in}: <code>{s.name}</code></p>}
              {s.description && <p>{text(s.description)}</p>}
              <Warning node={s} />
              {Array.isArray(scopes) && scopes.length > 0 && <p>Required scopes: {scopes.join(", ")}</p>}
              {s.flows && <pre className="ep-example">{pretty(s.flows)}</pre>}
              {s.openIdConnectUrl && <p>{s.openIdConnectUrl}</p>}
            </div>
          );
        })}
      </section>
    ))}
  </>;
}

const DETAIL_TABS = ["Overview", "Parameters & headers", "Request body", "Responses", "Authentication"];

function Detail({ item, document, onUseUrl }: { item: Operation; document: Row; onUseUrl: (url: string) => void }) {
  const [tab, setTab] = useState("Overview");
  const parameters = operationParameters(item, document);
  const body = resolve(item.operation.requestBody, document);
  const server = operationServer(item, document);
  const responseCount = Object.keys(object(item.operation.responses)).length;
  return (
    <section className="ep-detail" aria-label="Endpoint details">
      <header>
        <Badge tone={methodTone(item.method)}>{item.method}</Badge>
        <code>{item.method} {item.path}</code>
        {item.operation.deprecated && <Badge tone="red">deprecated</Badge>}
      </header>
      <h3>{text(item.operation.summary) || text(item.operation.operationId) || "Endpoint details"}</h3>
      <div className="ep-detail-tabs">
        <Tabs
          tabs={DETAIL_TABS.map(t => ({ id: t, label: t, count: t === "Responses" ? responseCount : undefined }))}
          active={tab} onChange={setTab} />
      </div>
      <div className="ep-detail-content">
        {tab === "Overview" && <>
          <RichDescription value={text(item.operation.description) || "No additional description is defined."} className="ep-description" />
          <Warning node={item.operation} />
          <dl className="ep-metadata">
            <dt>Operation ID</dt><dd>{text(item.operation.operationId) || "Not specified"}</dd>
            <dt>Tags</dt><dd>{Array.isArray(item.operation.tags) ? item.operation.tags.map(text).join(", ") : "Not specified"}</dd>
            <dt>Server</dt><dd>{server || "Relative to the current API host"}</dd>
            <dt>Request body</dt><dd>{item.operation.requestBody ? (body.required ? "Required" : "Optional") : "Not defined"}</dd>
            <dt>Responses</dt><dd>{Object.keys(object(item.operation.responses)).join(", ") || "Not defined"}</dd>
          </dl>
          {item.method === "GET" && (
            <button className="ep-use-url" onClick={() => onUseUrl(server.replace(/\/$/, "") + item.path)}>
              Use URL for GET check <ChevronRight size={13} />
            </button>
          )}
          {item.operation.externalDocs && (
            <div className="ep-extra">
              <h4>External documentation</h4>
              <RichDescription value={text(item.operation.externalDocs.description)} />
              <code>{text(item.operation.externalDocs.url)}</code>
            </div>
          )}
          {item.operation.callbacks && <details className="ep-extra"><summary>Callback definitions</summary><pre className="ep-example">{pretty(item.operation.callbacks)}</pre></details>}
        </>}
        {tab === "Parameters & headers" && <>
          <Parameters parameters={parameters} document={document} />
          <p className="ep-caption">Operation parameters override matching path-level parameters. Authorization and body content types are defined in their own sections.</p>
        </>}
        {tab === "Request body" && <>
          {item.operation.requestBody ? <>
            <RichDescription value={text(body.description)} className="ep-description" />
            {body.required && <Badge tone="red">Request body required</Badge>}
            <Warning node={body} />
            <Media content={body.content} document={document} mode="request" />
          </> : <EmptyState title="No request body defined" body="No request body is defined for this endpoint." />}
        </>}
        {tab === "Responses" && <Responses item={item} document={document} />}
        {tab === "Authentication" && <Authentication item={item} document={document} />}
      </div>
    </section>
  );
}

export default function EndpointBrowser({ document, onUseUrl }: { document?: Row; onUseUrl: (url: string) => void }) {
  const [query, setQuery] = useState(""), [selected, setSelected] = useState("");
  const operations = listOperations(document);
  const filtered = operations.filter(o => `${o.method} ${o.path} ${o.operation.summary || ""} ${(o.operation.tags || []).join?.(" ") || ""}`.toLowerCase().includes(query.toLowerCase()));
  const item = operations.find(o => o.key === selected) || operations[0];
  return (
    <div className="endpoint-browser">
      <div className="ep-filter-row">
        <SearchField value={query} onChange={setQuery} placeholder="Search endpoint, method or tag" aria-label="Search endpoints" />
        <span className="ep-filter-count" aria-label={`${filtered.length} endpoints`}>{filtered.length} endpoint{filtered.length === 1 ? "" : "s"}</span>
      </div>
      <div className="ep-operation-list" aria-label="Endpoints from YAML">
        {filtered.map(o => (
          <button className={item?.key === o.key ? "selected" : ""} key={o.key}
            aria-label={`Inspect ${o.method} ${o.path}`} aria-pressed={item?.key === o.key} onClick={() => setSelected(o.key)}>
            <span className={`ep-method ${o.method.toLowerCase()}`}>{o.method}</span>
            <span className="ep-operation-text">
              <code title={o.path}>{o.path}</code>
              <small>{text(o.operation.summary) || o.operation.operationId || "No summary"}</small>
            </span>
            <ChevronRight size={14} />
          </button>
        ))}
        {!filtered.length && (
          <EmptyState icon={<FileJson size={22} aria-hidden="true" />}
            title={operations.length ? "No endpoints match your search" : "No endpoints to inspect"}
            body={operations.length ? "Try a different method, path, or tag." : "Enter a valid contract with paths to inspect endpoints."} />
        )}
      </div>
      {item && document && <Detail key={item.key} item={item} document={document} onUseUrl={onUseUrl} />}
      {!item && operations.length > 0 && (
        <EmptyState icon={<Inbox size={22} aria-hidden="true" />} title="Select an endpoint"
          body="Choose an operation from the list to inspect its parameters, body, responses, and authentication." />
      )}
    </div>
  );
}
