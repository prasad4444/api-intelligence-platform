import { useEffect, useState } from "react";
import { FileCode2, Folder, GitBranch, History, RefreshCw } from "lucide-react";
import { download, post, pretty, request, type Row } from "./api";
import { Badge, EmptyState, Field, Panel } from "./components";
import GitHubApiDiagrams from "./GitHubApiDiagrams";

export type LocalRepository = {
  configured: boolean;
  automaticFetch: boolean;
  branches: { ref: string; label: string }[];
  fetch: { lastSuccess?: string; error?: string };
};

type BrowseResult = {
  commit: string;
  path: string;
  entries: { name: string; path: string; type: string }[];
  content: string | null;
  history: { sha: string; date: string; subject: string }[];
};

export function LocalGitHub({ repository, refresh, refreshing, rootId, branch: controlledBranch, onBranchChange }: {
  repository?: LocalRepository;
  refresh?: () => void;
  refreshing: boolean;
  rootId?: string;
  branch?: string;
  onBranchChange?: (branch: string) => void;
}) {
  const [branch, setBranch] = useState("");
  const [revision, setRevision] = useState(0);
  const [path, setPath] = useState("");
  const [view, setView] = useState<{ branch: string; path: string; result: BrowseResult }>();
  const [error, setError] = useState("");
  const [exportError, setExportError] = useState("");
  const [exporting, setExporting] = useState(false);
  const [collection, setCollection] = useState<Row>();
  const selectedBranch = onBranchChange
    ? controlledBranch ?? ""
    : repository?.branches.some(item => item.ref === branch) ? branch
      : repository?.branches.find(item => item.ref.startsWith("refs/remotes/origin/"))?.ref ?? repository?.branches[0]?.ref ?? "";
  const visible = view?.branch === selectedBranch && view.path === path ? view.result : undefined;

  useEffect(() => {
    if (!selectedBranch) return;
    const abort = new AbortController();
    setView(undefined);
    setError("");
    void request("/utilities/local-git/browse", {
      method: "POST", signal: abort.signal, body: JSON.stringify({ rootId, ref: selectedBranch, path }),
    }).then(result => {
      if (!abort.signal.aborted) setView({ branch: selectedBranch, path, result });
    }).catch(failure => {
      if (!abort.signal.aborted) setError(failure instanceof Error ? failure.message : String(failure));
    });
    return () => abort.abort();
  }, [selectedBranch, path, revision, repository?.fetch.lastSuccess]);

  function navigate(nextPath: string) {
    setPath(nextPath);
    setCollection(undefined);
    setExportError("");
  }

  if (!repository?.configured) {
    return <Panel title="Local Git checkout">
      <EmptyState title={refreshing ? "Checking local Git" : "Configure a checkout"}
        body="Set GITHUB_LOCAL_REPOSITORY to the absolute path of an approved checkout in the IntelliJ run configuration, then restart the app." />
    </Panel>;
  }

  const parts = path ? path.split("/") : [];
  const exportable = visible?.content != null && /\.(java|ya?ml|json)$/i.test(visible.path);
  const filename = String(collection?.info?.name || "local-git").replace(/[^a-zA-Z0-9_.-]+/g, "-");
  return (
    <div className="local-git-workspace">
      <Panel title="Repository" action={<Badge tone={repository.fetch.error ? "amber" : "neutral"}>Local checkout</Badge>}>
        <div className="toolbar">
          <Field label="Branch">
            <select aria-label="Local repository branch" value={selectedBranch} disabled={exporting} onChange={event => {
              if (onBranchChange) onBranchChange(event.target.value);
              else setBranch(event.target.value);
              navigate("");
            }}>
              {repository.branches.length === 0 && <option value="">No branches available</option>}
              {repository.branches.map(item => <option key={item.ref} value={item.ref}>{item.label}</option>)}
            </select>
          </Field>
          {refresh && <button disabled={refreshing || exporting} onClick={() => { setRevision(value => value + 1); setCollection(undefined); refresh(); }}>
            <RefreshCw size={14} /> Refresh branches
          </button>}
          {visible && <Badge><GitBranch size={13} /> {visible.commit.slice(0, 12)}</Badge>}
        </div>
        <p className="muted">{repository.fetch.error ?? (repository.fetch.lastSuccess
          ? "Last fetch " + new Date(repository.fetch.lastSuccess).toLocaleString()
          : repository.automaticFetch ? "Waiting for the first scheduled fetch." : "Automatic fetch is off.")}</p>
      </Panel>

      <div className="local-git-browser">
        <Panel title="Files">
          <nav className="toolbar" aria-label="Repository path">
            <button disabled={exporting} onClick={() => navigate("")}>Root</button>
            {parts.map((part, index) => <button key={index} disabled={exporting || index === parts.length - 1}
              onClick={() => navigate(parts.slice(0, index + 1).join("/"))}>{part}</button>)}
          </nav>
          {error && <p role="alert">{error}</p>}
          {!visible && !error && <p className="muted">{selectedBranch ? "Loading files…" : "Choose a branch to browse."}</p>}
          {visible?.content != null && <button disabled={exporting} onClick={() => navigate(parts.slice(0, -1).join("/"))}>Open containing folder</button>}
          {visible && visible.content == null && <ul className="local-git-entries">
            {visible.entries.map(item => <li key={item.path}>
              <button title={item.name} disabled={exporting || item.type === "unsupported"} onClick={() => navigate(item.path)}>
                {item.type === "directory" ? <Folder size={16} /> : <FileCode2 size={16} />}
                <span>{item.name}</span>
              </button>
            </li>)}
          </ul>}
        </Panel>
        <div className="local-git-detail">
          {visible?.content != null && <Panel title={parts.at(-1) || "File preview"}>
            {exportable && <button disabled={exporting} onClick={async () => {
              setExporting(true);
              setExportError("");
              try {
                setCollection(await post("/utilities/local-git/postman", { rootId, ref: selectedBranch, path, expectedCommit: visible.commit }));
              } catch (failure) {
                setExportError(failure instanceof Error ? failure.message : String(failure));
              } finally {
                setExporting(false);
              }
            }}>{exporting ? "Generating…" : "Generate Postman and diagrams"}</button>}
            {exportError && <p role="alert">{exportError}</p>}
            <pre className="code local-git-file">{visible.content}</pre>
          </Panel>}
          {visible && <Panel title="Commit history">
            {visible.history.length === 0 && <p className="muted">No commits for this path.</p>}
            <ul className="local-git-history">
              {visible.history.map(commit => <li key={commit.sha}>
                <History size={15} />
                <span>{commit.subject || "(No commit message)"}</span>
                <code title={commit.sha}>{commit.sha.slice(0, 8)}</code>
                <time>{commit.date}</time>
              </li>)}
            </ul>
          </Panel>}
        </div>
      </div>
      {collection && <Panel title="API exports">
        <button onClick={() => download(filename + ".postman_collection.json", pretty(collection))}>Download Postman collection</button>
        <GitHubApiDiagrams key={path + selectedBranch} operations={collection.item} name={filename} />
      </Panel>}
      <p className="muted">Pull requests, reviews, and proposed writes are available in GitHub API mode.</p>
    </div>
  );
}
