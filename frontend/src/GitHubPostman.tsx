import { useState } from "react";
import { download, post, pretty, request, type Row } from "./api";
import { Field, Panel } from "./components";
import GitHubApiDiagrams from "./GitHubApiDiagrams";
import LocalCheckoutSelector from "./LocalCheckoutSelector";
import { RepositorySourceSelector } from "./RepositorySourceSelector";
import GitHubDiscoveryPicker from "./GitHubDiscoveryPicker";

const branchPageSize = 100;
const repositoryPattern = /^[a-zA-Z0-9-]+\/[a-zA-Z0-9_][a-zA-Z0-9_.-]*$/;

type LocalRepository = {
  configured: boolean;
  automaticFetch: boolean;
  branches: { ref: string; label: string }[];
  fetch: { lastSuccess?: string; error?: string };
};

export default function GitHubPostman({ connections, onConnect, allowLocal, allowServerLocal = false }: {
  connections: Row[];
  allowLocal: boolean;
  allowServerLocal?: boolean;
  onConnect: () => void;
}) {
  const [source, setSource] = useState("github");
  const [localRepository, setLocalRepository] = useState<LocalRepository>();
  const [localRootId, setLocalRootId] = useState("");
  const [localBranch, setLocalBranch] = useState("");
  const local = source === "local" && allowLocal;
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
  const canGenerate = local ? Boolean(localBranch) : repositoryPattern.test(repository.trim());
  const sourceKey = JSON.stringify([source, local ? [localRootId, localBranch] : repositoryKey, local ? "" : activeRef, path]);
  const generated = result?.key === sourceKey ? result : undefined;

  async function loadLocalRepository() {
    setLoadingBranches(true);
    setError("");
    try {
      const latest: LocalRepository = await request("/utilities/local-git");
      setLocalRepository(latest);
      setLocalBranch(current => latest.branches.some(item => item.ref === current)
        ? current
        : latest.branches.find(item => item.ref.startsWith("refs/remotes/origin/"))?.ref ?? latest.branches[0]?.ref ?? "");
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : String(failure));
    } finally {
      setLoadingBranches(false);
    }
  }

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
      {allowLocal && <RepositorySourceSelector value={local ? "local" : "github"} disabled={busy || loadingBranches}
        onChange={mode => {
          setSource(mode);
          setError("");
          if (mode === "local" && allowServerLocal) void loadLocalRepository();
        }} />}
      {local && <LocalCheckoutSelector rootId={localRootId} branch={localBranch} disabled={busy || loadingBranches}
        allowServerCheckout={allowServerLocal}
        onChange={selection => { setLocalRootId(selection.rootId); setLocalBranch(selection.branch); }} />}
      {local && !localRootId && localRepository && !localRepository.configured &&
        <p>Set GITHUB_LOCAL_REPOSITORY to the approved checkout root in the IntelliJ run configuration and restart.</p>}
      {(local || selected) ? (
        <form onSubmit={async event => {
          event.preventDefault();
          setBusy(true);
          setError("");
          setResult(undefined);
          try {
            const collection = local
              ? await post("/utilities/local-git/postman", { rootId: localRootId || undefined, ref: localBranch, path })
              : await post("/utilities/github-postman", { connectionId: selected?.id, repository, ref: activeRef, path });
            const name = String(collection.info?.name || "github").replace(/[^a-zA-Z0-9_.-]+/g, "-");
            setResult({ key: sourceKey, collection, name });
          } catch (failure) {
            setError(failure instanceof Error ? failure.message : String(failure));
          } finally {
            setBusy(false);
          }
        }}>
          <fieldset disabled={busy || loadingBranches}>
            {!local && selected && (
              <GitHubDiscoveryPicker connectionId={selected.id} repository={repository} branch={branch}
                disabled={busy || loadingBranches}
                onRepository={repo => { setRepository(repo); setBranch(""); setRef(""); }}
                onBranch={name => { setBranch(name); setRef(""); }} />
            )}
            <div className="two-cols">
              {local ? (localRootId ? <div /> : <Field label="Local Git branch">
                <select value={localBranch} onChange={event => setLocalBranch(event.target.value)}>
                  <option value="">Choose a branch</option>
                  {localRepository?.branches.map(item => <option key={item.ref} value={item.ref}>{item.label}</option>)}
                </select>
              </Field>) : <>
              <Field label="GitHub connection">
                <select value={selected?.id ?? ""} onChange={event => { setConnectionId(event.target.value); setBranch(""); setRef(""); }}>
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
              </>}
              <Field label="File path">
                <input required value={path} onChange={event => setPath(event.target.value)} placeholder="docs/openapi.yaml" />
              </Field>
            </div>
            <div className="toolbar">
              {local ? (!localRootId && allowServerLocal ? <button type="button" onClick={() => void loadLocalRepository()}>Refresh server checkout branches</button> : null) : <>
              <button type="button" disabled={!repositoryPattern.test(repository.trim())} onClick={() => void loadBranches(1)}>
                {loadingBranches ? "Loading branches…" : "Load branches"}
              </button>
              {branches?.nextPage && <button type="button" onClick={() => void loadBranches(branches.nextPage!)}>
                Load more branches
              </button>}
              </>}
              <button type="submit" className="primary" disabled={!canGenerate}>
                {busy ? "Generating…" : "Generate collection and diagrams"}
              </button>
            </div>
          </fieldset>
        </form>
      ) : <button onClick={onConnect}>Connect GitHub</button>}
      {local && !localRootId && localRepository?.configured && <p role="status">
        {localRepository.fetch.error ?? (localRepository.fetch.lastSuccess
          ? "Last fetch: " + new Date(localRepository.fetch.lastSuccess).toLocaleString()
          : localRepository.automaticFetch ? "Waiting for the first Git fetch." : "Automatic fetch is disabled.")}
        {localRepository.fetch.error && " Previously fetched branches remain available."}
      </p>}
      {error && <p role="alert">{error}</p>}
      {generated && <>
        <p role="status">Generated {generated.collection.item.length} requests. Review the collection and set its variables before sending requests.</p>
        <button onClick={() => download(generated.name + ".postman_collection.json", pretty(generated.collection))}>Download Postman collection</button>
        <GitHubApiDiagrams key={generated.key} operations={generated.collection.item} name={generated.name} />
      </>}
    </Panel>
  );
}
