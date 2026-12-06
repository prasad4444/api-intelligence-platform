import { useEffect, useState } from "react";
import { post } from "./api";

type DiscoveryResponse = {
  state: string;
  cached?: boolean;
  message?: string;
  values?: any[];
};

const stateMessages: Record<string, string> = {
  PENDING_ORG_AUTHORIZATION: "Organization single sign-on authorization is pending. Complete the provider's authorization flow, then retry.",
  EXPIRED_CREDENTIALS: "The connection credentials expired or were revoked. Reconnect the account in Connection Studio.",
  INSUFFICIENT_PERMISSIONS: "The connected account cannot access this resource. Visibility never exceeds your own grant.",
  HOST_UNREACHABLE: "The GitHub host is unreachable from this deployment.",
};

/** Host → organization → repository → branch picker backed by per-developer discovery. */
export default function GitHubDiscoveryPicker({ connectionId, repository, branch, onRepository, onBranch, disabled }: {
  connectionId: string;
  repository: string;
  branch: string;
  onRepository: (repository: string) => void;
  onBranch: (branch: string) => void;
  disabled?: boolean;
}) {
  const [organizations, setOrganizations] = useState<string[]>([]);
  const [organization, setOrganization] = useState("");
  const [repositories, setRepositories] = useState<string[]>([]);
  const [branches, setBranches] = useState<string[]>([]);
  const [notice, setNotice] = useState("");

  useEffect(() => {
    setOrganizations([]);
    setOrganization("");
    setRepositories([]);
    setBranches([]);
    setNotice("");
    if (!connectionId) return;
    let cancelled = false;
    post("/discovery/github/organizations", { connectionId })
      .then((response: DiscoveryResponse) => {
        if (cancelled) return;
        const names = (response.values || []).map(row => row?.login).filter(Boolean);
        setOrganizations(names);
      })
      .catch(failure => {
        if (!cancelled) setNotice(stateMessages[failure?.message] || (failure instanceof Error ? failure.message : String(failure)));
      });
    return () => { cancelled = true; };
  }, [connectionId]);

  async function loadRepositories(org: string) {
    setOrganization(org);
    setRepositories([]);
    setBranches([]);
    setNotice("");
    if (!org) return;
    try {
      const response: DiscoveryResponse = await post("/discovery/github/repositories", { connectionId, organization: org });
      setRepositories((response.values || []).map(row => row?.full_name).filter(Boolean));
    } catch (failure: any) {
      setNotice(failure instanceof Error ? failure.message : String(failure));
    }
  }

  async function loadBranchesFor(repo: string) {
    onRepository(repo);
    setBranches([]);
    setNotice("");
    if (!repo) return;
    try {
      const response: DiscoveryResponse = await post("/discovery/github/branches", { connectionId, repository: repo });
      const names = (response.values || []).map(row => row?.name).filter(Boolean);
      setBranches(names);
      if (!names.includes(branch)) onBranch(names[0] || "");
    } catch (failure: any) {
      setNotice(failure instanceof Error ? failure.message : String(failure));
    }
  }

  if (!connectionId) return null;
  return (
    <div className="github-discovery-picker">
      <div className="toolbar">
        {organizations.length > 0 && (
          <select aria-label="GitHub organization" value={organization} disabled={disabled}
            onChange={event => void loadRepositories(event.target.value)}>
            <option value="">Select organization</option>
            {organizations.map(org => <option key={org} value={org}>{org}</option>)}
          </select>
        )}
        {repositories.length > 0 && (
          <select aria-label="GitHub repository" value={repository} disabled={disabled}
            onChange={event => void loadBranchesFor(event.target.value)}>
            <option value="">Select repository</option>
            {repositories.map(repo => <option key={repo} value={repo}>{repo}</option>)}
          </select>
        )}
        {branches.length > 0 && (
          <select aria-label="GitHub branch" value={branch} disabled={disabled}
            onChange={event => onBranch(event.target.value)}>
            {branches.map(name => <option key={name} value={name}>{name}</option>)}
          </select>
        )}
      </div>
      {notice && <p className="muted" role="status">{notice}</p>}
    </div>
  );
}
