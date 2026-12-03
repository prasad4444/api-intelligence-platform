import { useState } from "react";
import { download, post, pretty, type Row } from "./api";
import { Field, Panel } from "./components";
import GitHubApiDiagrams from "./GitHubApiDiagrams";

const branchPageSize = 100;
const repositoryPattern = /^[a-zA-Z0-9-]+\/[a-zA-Z0-9_][a-zA-Z0-9_.-]*$/;

export default function GitHubPostman({ connections, onConnect }: {
  connections: Row[];
  onConnect: () => void;
}) {
  const [connectionId, setConnectionId] = useState("");
  const [repository, setRepository] = useState("");
  const [branch, setBranch] = useState("");
  const [ref, setRef] = useState("");
  const [path, setPath] = useState("");
  const [busy, setBusy] = useState(false);
  const [loadingBranches, setLoadingBranches] = useState(false);
  const [error, setError] = useState("");
  const [branchList, setBranchList] = useState<{ key: string; names: string[]; nextPage?: number }>();
  const [result, setResult] = useState<{ key: string; collection: Row; name: string }>();
  const selected = connections.find(row => row.id === connectionId) ?? connections[0];
  const repositoryKey = JSON.stringify([selected?.id, repository.trim()]);
  const branches = branchList?.key === repositoryKey ? branchList : undefined;
  const activeRef = ref.trim() || (branches?.names.includes(branch) ? branch : "");
  const sourceKey = JSON.stringify([repositoryKey, activeRef, path]);
  const generated = result?.key === sourceKey ? result : undefined;

  async function loadBranches(page: number) {
    if (!selected) return;
    setLoadingBranches(true);
    setError("");
    try {
      const response = await post("/integrations/" + encodeURIComponent(selected.id) + "/read", {
        path: "/repos/" + repository.trim() + "/branches?per_page=" + branchPageSize + "&page=" + page,
      });
      if (!Array.isArray(response)) throw new Error("GitHub did not return a branch list.");
      const names = response.map(row => row?.name).filter((name): name is string => typeof name === "string");
      setBranchList({
        key: repositoryKey,
        names: [...new Set([...(page === 1 ? [] : branches?.names ?? []), ...names])],
        nextPage: response.length === branchPageSize ? page + 1 : undefined,
      });
      if (page === 1 && !names.includes(branch)) setBranch("");
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : String(failure));
    } finally {
      setLoadingBranches(false);
    }
  }

  return (
    <Panel title="GitHub to Postman and diagrams">
      <p className="muted">Generate a Postman collection, flowchart, and sequence diagram from an OpenAPI 3 file or Spring MVC controller.</p>
      {selected ? (
        <form onSubmit={async event => {
          event.preventDefault();
          setBusy(true);
          setError("");
          setResult(undefined);
          try {
            const collection = await post("/utilities/github-postman", {
              connectionId: selected.id, repository, ref: activeRef, path,
            });
            const name = String(collection.info?.name || "github").replace(/[^a-zA-Z0-9_.-]+/g, "-");
            setResult({ key: sourceKey, collection, name });
          } catch (failure) {
            setError(failure instanceof Error ? failure.message : String(failure));
          } finally {
            setBusy(false);
          }
        }}>
          <fieldset disabled={busy || loadingBranches}>
            <div className="two-cols">
              <Field label="GitHub connection">
                <select value={selected.id} onChange={event => { setConnectionId(event.target.value); setBranch(""); setRef(""); }}>
                  {connections.map(row => <option key={row.id} value={row.id}>{row.name}</option>)}
                </select>
              </Field>
              <Field label="Repository">
                <input required value={repository} onChange={event => { setRepository(event.target.value); setBranch(""); setRef(""); }} placeholder="owner/repository" />
              </Field>
              <Field label="Branch">
                <select value={branch} onChange={event => { setBranch(event.target.value); setRef(""); }}>
                  <option value="">Repository default branch</option>
                  {branches?.names.map(name => <option key={name}>{name}</option>)}
                </select>
              </Field>
              <Field label="Tag or commit override">
                <input value={ref} onChange={event => setRef(event.target.value)} placeholder="Optional tag or commit SHA" />
              </Field>
              <Field label="File path">
                <input required value={path} onChange={event => setPath(event.target.value)} placeholder="docs/openapi.yaml" />
              </Field>
            </div>
            <div className="toolbar">
              <button type="button" disabled={!repositoryPattern.test(repository.trim())} onClick={() => void loadBranches(1)}>
                {loadingBranches ? "Loading branches…" : "Load branches"}
              </button>
              {branches?.nextPage && <button type="button" onClick={() => void loadBranches(branches.nextPage!)}>
                Load more branches
              </button>}
              <button type="submit" className="primary" disabled={!repositoryPattern.test(repository.trim())}>
                {busy ? "Generating…" : "Generate collection and diagrams"}
              </button>
            </div>
          </fieldset>
        </form>
      ) : <button onClick={onConnect}>Connect GitHub</button>}
      {error && <p role="alert">{error}</p>}
      {generated && <>
        <p role="status">Generated {generated.collection.item.length} requests. Review the collection and set its variables before sending requests.</p>
        <button onClick={() => download(generated.name + ".postman_collection.json", pretty(generated.collection))}>Download Postman collection</button>
        <GitHubApiDiagrams key={generated.key} operations={generated.collection.item} name={generated.name} />
      </>}
    </Panel>
  );
}
