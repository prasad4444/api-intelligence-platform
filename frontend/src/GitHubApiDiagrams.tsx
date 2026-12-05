import { useEffect, useId, useState } from "react";
import { download, type Row } from "./api";
import { Field } from "./components";
import { apiOperationDiagrams } from "./github-api-diagrams";

export default function GitHubApiDiagrams({ operations, name }: { operations: Row[]; name: string }) {
  const [operation, setOperation] = useState(0);
  const [kind, setKind] = useState<"flow" | "sequence">("flow");
  const [preview, setPreview] = useState<{ source: string; svg?: string }>();
  const diagramId = useId().replace(/[^\w-]/g, "");
  const selected = operations[operation];
  const source = apiOperationDiagrams({ request: selected.request, response: selected.response })[kind];

  useEffect(() => {
    let active = true;
    async function render() {
      try {
        const { default: mermaid } = await import("mermaid");
        if (!active) return;
        mermaid.initialize({ startOnLoad: false, securityLevel: "strict", theme: "neutral" });
        const { svg } = await mermaid.render("github-api-" + diagramId + "-" + Date.now(), source);
        if (active) setPreview({ source, svg });
      } catch {
        if (active) setPreview({ source });
      }
    }
    void render();
    return () => { active = false; };
  }, [diagramId, source]);

  return (
    <section aria-label="API diagrams">
      <h3>API diagrams</h3>
      <p className="muted">These diagrams show the HTTP request and documented responses for the selected operation.</p>
      <div className="two-cols">
        <Field label="API operation">
          <select value={operation} onChange={event => setOperation(Number(event.target.value))}>
            {operations.map((item, index) => (
              <option value={index} key={index}>{item.request.method} {item.request.url}</option>
            ))}
          </select>
        </Field>
        <Field label="Diagram type">
          <select value={kind} onChange={event => setKind(event.target.value === "sequence" ? "sequence" : "flow")}>
            <option value="flow">Flowchart</option>
            <option value="sequence">Sequence diagram</option>
          </select>
        </Field>
      </div>
      {preview?.source === source && (preview.svg
        ? <div style={{ overflow: "auto" }} dangerouslySetInnerHTML={{ __html: preview.svg }} />
        : <p role="status">Preview unavailable. You can still download the Mermaid source.</p>)}
      <details>
        <summary>Mermaid source</summary>
        <pre>{source}</pre>
      </details>
      <button onClick={() => download(name + "-" + kind + ".mmd", source, "text/plain")}>Download Mermaid diagram</button>
    </section>
  );
}
