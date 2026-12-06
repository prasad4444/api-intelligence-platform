import { Fragment, useEffect, useRef, useState } from "react";
import { post, request } from "./api";
import { Badge, Panel } from "./components";
import LocalCheckoutSelector from "./LocalCheckoutSelector";

type BranchRun = {
  id: string;
  status: string;
  failureType?: string;
  cancelRequested?: boolean;
  createdAt: string;
  finishedAt?: string;
  initiator: string;
  input: {
    repository: string;
    requestedRef: string;
    commitSha: string;
    cases: { caseId: string; title: string }[];
  };
  counts?: { pass: number; fail: number; error: number };
  results?: { caseId: string; title: string; status: string; detail?: string; expectedStatus?: number; observedStatus?: number }[];
  logSize?: number;
};

const ACTIVE = new Set(["QUEUED", "CLAIMED", "BUILDING", "STARTING", "RUNNING"]);

function tone(status: string) {
  if (status === "PASS") return "green";
  if (status === "FAIL" || status === "ERROR") return "red";
  if (status === "CANCELLED") return "neutral";
  return "amber";
}

/** Run-against-branch workflow: durable queued execution of test cases at a resolved commit. */
export default function BranchRunPanel({ caseIds, baseUrl, onNotice }: {
  caseIds: string[];
  baseUrl: string;
  onNotice?: (message: string) => void;
}) {
  const [selection, setSelection] = useState({ rootId: "", branch: "" });
  const [runs, setRuns] = useState<BranchRun[]>([]);
  const [expanded, setExpanded] = useState<string>("");
  const [log, setLog] = useState<{ id: string; content: string }>({ id: "", content: "" });
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const submissionKey = useRef<string>(crypto.randomUUID());

  async function load() {
    try {
      setRuns(await request("/tests/branch-runs"));
    } catch {
      // The list is best-effort; submission errors surface on submit.
    }
  }

  useEffect(() => {
    load();
    const timer = setInterval(() => {
      setRuns(current => {
        if (current.some(run => ACTIVE.has(run.status))) load();
        return current;
      });
    }, 4000);
    return () => clearInterval(timer);
  }, []);

  async function submit() {
    setError("");
    setBusy(true);
    try {
      await post("/tests/branch-runs", {
        submissionKey: submissionKey.current,
        sourceType: "LOCAL_CHECKOUT",
        rootId: selection.rootId,
        branch: selection.branch,
        caseIds,
        environment: baseUrl ? { baseUrl } : {},
      });
      submissionKey.current = crypto.randomUUID();
      onNotice?.("Branch run queued");
      await load();
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "The branch run could not be submitted");
    } finally {
      setBusy(false);
    }
  }

  async function cancel(id: string) {
    setError("");
    try {
      await post("/tests/branch-runs/" + id + "/cancel", {});
      await load();
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "The run could not be cancelled");
    }
  }

  async function expand(id: string) {
    if (expanded === id) {
      setExpanded("");
      return;
    }
    setExpanded(id);
    try {
      const detail: BranchRun = await request("/tests/branch-runs/" + id);
      setRuns(current => current.map(run => run.id === id ? { ...run, results: detail.results } : run));
      const page = await request("/tests/branch-runs/" + id + "/log?offset=0&limit=20000");
      setLog({ id, content: page.content || "" });
    } catch {
      setLog({ id, content: "" });
    }
  }

  const ready = selection.rootId && selection.branch && caseIds.length > 0;
  return (
    <Panel title="Run against branch" action={<Badge>{runs.length} runs</Badge>}>
      <p className="muted">
        Queue the selected cases against a repository branch. The branch is resolved to an
        immutable commit before execution; the checkout is never modified. Direct API execution
        uses the configured base URL.
      </p>
      <LocalCheckoutSelector
        rootId={selection.rootId}
        branch={selection.branch}
        allowServerCheckout
        onChange={value => setSelection(value)}
      />
      <div className="toolbar">
        <button
          className="primary"
          disabled={!ready || busy}
          title={!caseIds.length ? "Select at least one case first" : !selection.branch ? "Choose a branch first" : undefined}
          onClick={submit}
        >
          Queue run ({caseIds.length} case{caseIds.length === 1 ? "" : "s"})
        </button>
        {error && <span className="error-text" role="alert">{error}</span>}
      </div>
      {runs.length > 0 && (
        <table className="data-table">
          <thead>
            <tr><th>Repository · branch</th><th>Commit</th><th>Status</th><th>Results</th><th>Started</th><th /></tr>
          </thead>
          <tbody>
            {runs.map(run => (
              <Fragment key={run.id}>
                <tr>
                  <td>{run.input?.repository} · {run.input?.requestedRef?.replace("refs/heads/", "")}</td>
                  <td><code>{run.input?.commitSha?.slice(0, 12)}</code></td>
                  <td>
                    <Badge tone={tone(run.status) as never}>{run.status}</Badge>
                    {run.failureType && <span className="muted"> {run.failureType.toLowerCase().replace(/_/g, " ")}</span>}
                  </td>
                  <td>{run.counts ? `${run.counts.pass} pass · ${run.counts.fail} fail · ${run.counts.error} error` : "—"}</td>
                  <td>{run.createdAt ? new Date(run.createdAt).toLocaleString() : ""}</td>
                  <td>
                    <button className="linkish" onClick={() => expand(run.id)}>{expanded === run.id ? "Hide" : "Details"}</button>
                    {ACTIVE.has(run.status) && (
                      <button className="linkish" onClick={() => cancel(run.id)}>
                        {run.status === "QUEUED" ? "Cancel" : run.cancelRequested ? "Cancelling…" : "Cancel"}
                      </button>
                    )}
                  </td>
                </tr>
                {expanded === run.id && (
                  <tr key={run.id + "-detail"}>
                    <td colSpan={6}>
                      {(run.results || []).length > 0 && (
                        <ul className="compact-list">
                          {(run.results || []).map(result => (
                            <li key={result.caseId}>
                              <Badge tone={tone(result.status) as never}>{result.status}</Badge> {result.title}
                              {result.detail && <span className="muted"> — {result.detail}</span>}
                            </li>
                          ))}
                        </ul>
                      )}
                      {log.id === run.id && log.content && (
                        <pre className="log-view" aria-label="Run log">{log.content}</pre>
                      )}
                    </td>
                  </tr>
                )}
              </Fragment>
            ))}
          </tbody>
        </table>
      )}
    </Panel>
  );
}
