import { useEffect, useState } from "react";
import { post } from "./api";
import { Field, Panel } from "./components";

type FileChange = {
  path: string;
  indexStatus: string;
  workTreeStatus: string;
  staged: boolean;
  unstaged: boolean;
};

type WorkingTreeStatus = {
  rootId: string;
  branch: string;
  detached: boolean;
  head: string;
  upstream: string;
  remotes: { name: string; url: string }[];
  pushRemote: string;
  pushBranch: string;
  changes: FileChange[];
  stagedFiles: string[];
  stagedDiffStat: string;
};

export default function LocalGitWritePanel({ rootId, canWrite }: {
  rootId: string;
  canWrite: boolean;
}) {
  const [status, setStatus] = useState<WorkingTreeStatus>();
  const [selected, setSelected] = useState<string[]>([]);
  const [message, setMessage] = useState("");
  const [remote, setRemote] = useState("");
  const [branch, setBranch] = useState("");
  const [reviewedCommit, setReviewedCommit] = useState(false);
  const [reviewedPush, setReviewedPush] = useState(false);
  const [busy, setBusy] = useState("");
  const [error, setError] = useState("");

  async function load() {
    setBusy("loading");
    setError("");
    try {
      const next: WorkingTreeStatus = await post("/repository/local/status", { rootId });
      setStatus(next);
      setSelected([]);
      setRemote(current => current || next.pushRemote);
      setBranch(current => current || next.pushBranch);
      setReviewedCommit(false);
      setReviewedPush(false);
    } catch (failure) {
      setStatus(undefined);
      setError(failure instanceof Error ? failure.message : String(failure));
    } finally {
      setBusy("");
    }
  }

  useEffect(() => {
    setRemote("");
    setBranch("");
    void load();
  }, [rootId]);

  async function action(name: string, operation: () => Promise<WorkingTreeStatus>) {
    setBusy(name);
    setError("");
    try {
      const next = await operation();
      setStatus(next);
      setSelected([]);
      setReviewedCommit(false);
      setReviewedPush(false);
      if (name === "commit") setMessage("");
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : String(failure));
    } finally {
      setBusy("");
    }
  }

  if (!canWrite) return null;
  const unstaged = status?.changes.filter(item => item.unstaged) ?? [];
  const staged = status?.changes.filter(item => item.staged) ?? [];
  const destinationRemote = remote || status?.pushRemote || "";
  const destinationBranch = branch || status?.pushBranch || "";

  return <Panel title="Local working tree actions"
    action={<button type="button" disabled={busy !== ""} onClick={() => void load()}>{busy === "loading" ? "Refreshing…" : "Refresh status"}</button>}>
    <p className="muted">
      Native Git uses the checkout's configured identity, hooks, remotes, credential helper, and SSH agent. The platform never commits or pushes automatically and never changes branches.
    </p>
    {error && <p role="alert">{error}</p>}
    {!status && !error && <p className="muted">Loading working-tree status…</p>}
    {status && <>
      <div className="git-status-grid">
        <span>Current branch</span><strong>{status.detached ? "Detached HEAD" : status.branch}</strong>
        <span>HEAD</span><code>{status.head.slice(0, 12)}</code>
        <span>Upstream</span><span>{status.upstream || "Not configured"}</span>
        <span>Push destination</span><span>{destinationRemote && destinationBranch ? destinationRemote + "/" + destinationBranch : "Choose remote and branch"}</span>
      </div>
      {status.detached && <p role="alert">HEAD is detached. Choose a branch in the checkout before committing or pushing.</p>}

      <h4>Unstaged and untracked files</h4>
      {unstaged.length === 0 && <p className="muted">No unstaged changes.</p>}
      {unstaged.length > 0 && <ul className="git-change-list">
        {unstaged.map(item => <li key={item.path}>
          <label>
            <input type="checkbox" checked={selected.includes(item.path)} disabled={busy !== ""}
              onChange={event => setSelected(current => event.target.checked
                ? [...current, item.path]
                : current.filter(path => path !== item.path))} />
            <code>{item.path}</code> <span className="muted">{item.indexStatus}{item.workTreeStatus}</span>
          </label>
        </li>)}
      </ul>}
      <button type="button" disabled={busy !== "" || selected.length === 0}
        onClick={() => void action("stage", () => post("/repository/local/stage", { rootId, paths: selected }))}>
        {busy === "stage" ? "Staging…" : "Stage selected files"}
      </button>

      <h4>Staged files</h4>
      {staged.length === 0 && <p className="muted">No staged changes.</p>}
      {staged.length > 0 && <>
        <ul className="git-change-list">
          {staged.map(item => <li key={item.path}><code>{item.path}</code> <span className="muted">{item.indexStatus}{item.workTreeStatus}</span></li>)}
        </ul>
        {status.stagedDiffStat && <pre className="code-output">{status.stagedDiffStat}</pre>}
      </>}
      <Field label="Commit message">
        <textarea value={message} disabled={busy !== "" || staged.length === 0} rows={3}
          onChange={event => setMessage(event.target.value)} placeholder="Describe the exact staged change" />
      </Field>
      <label className="review-check">
        <input type="checkbox" checked={reviewedCommit} disabled={busy !== "" || staged.length === 0 || !message.trim()}
          onChange={event => setReviewedCommit(event.target.checked)} />
        I reviewed the exact staged files, current branch <strong>{status.branch}</strong>, and commit message.
      </label>
      <button type="button" className="primary" disabled={busy !== "" || !reviewedCommit || staged.length === 0 || !message.trim()}
        onClick={() => void action("commit", () => post("/repository/local/commit", { rootId, message, expectedHead: status.head }))}>
        {busy === "commit" ? "Committing…" : "Commit staged files"}
      </button>

      <h4>Push current HEAD</h4>
      <div className="two-cols">
        <Field label="Remote">
          <select value={destinationRemote} disabled={busy !== ""} onChange={event => setRemote(event.target.value)}>
            <option value="">Choose a remote</option>
            {status.remotes.map(item => <option key={item.name} value={item.name}>{item.name}{item.url ? " · " + item.url : ""}</option>)}
          </select>
        </Field>
        <Field label="Destination branch">
          <input value={destinationBranch} disabled={busy !== ""} onChange={event => setBranch(event.target.value)} placeholder={status.branch || "main"} />
        </Field>
      </div>
      {!status.upstream && <p className="muted">This branch has no upstream. Enter the exact remote and destination branch; the platform will push only <code>HEAD</code> to that branch and will not force-push.</p>}
      <label className="review-check">
        <input type="checkbox" checked={reviewedPush} disabled={busy !== "" || !destinationRemote || !destinationBranch}
          onChange={event => setReviewedPush(event.target.checked)} />
        I reviewed the destination <strong>{destinationRemote}/{destinationBranch}</strong> and understand rejected pushes must be resolved in Git.
      </label>
      <button type="button" disabled={busy !== "" || !reviewedPush || !destinationRemote || !destinationBranch}
        onClick={() => void action("push", () => post("/repository/local/push", {
          rootId,
          remote: destinationRemote,
          branch: destinationBranch,
          expectedHead: status.head,
        }))}>
        {busy === "push" ? "Pushing…" : "Push HEAD to destination"}
      </button>
    </>}
  </Panel>;
}
