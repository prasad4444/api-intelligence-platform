import { useEffect, useState } from "react";
import { post, request } from "./api";
import { Field } from "./components";

export type LocalCheckoutRoot = {
  id: string;
  label: string;
  canonicalPath: string;
  machine: string;
  owner: string;
};

type LocalBranch = { ref: string; label: string };
type Selection = { rootId: string; branch: string };
type DiscoveredCheckout = { canonicalPath: string; label: string; linkedWorktree: boolean };
type DiscoveryResult = {
  selectedPath: string;
  checkouts: DiscoveredCheckout[];
  scannedDirectories: number;
  truncated: boolean;
};

export default function LocalCheckoutSelector({ rootId, branch, onChange, onBranches, disabled, allowServerCheckout }: {
  rootId: string;
  branch: string;
  onChange: (selection: Selection) => void;
  onBranches?: (rootId: string, branches: LocalBranch[]) => void;
  disabled?: boolean;
  allowServerCheckout: boolean;
}) {
  const [roots, setRoots] = useState<LocalCheckoutRoot[]>();
  const [branches, setBranches] = useState<{ rootId: string; values: LocalBranch[] }>();
  const [path, setPath] = useState("");
  const [label, setLabel] = useState("");
  const [busy, setBusy] = useState(false);
  const [discovering, setDiscovering] = useState(false);
  const [picking, setPicking] = useState(false);
  const [discovery, setDiscovery] = useState<DiscoveryResult>();
  const [error, setError] = useState("");

  async function loadRoots() {
    const values: LocalCheckoutRoot[] = await request("/repository/roots");
    setRoots(values);
    if (!allowServerCheckout && !rootId && values[0]) onChange({ rootId: values[0].id, branch: "" });
    return values;
  }

  async function loadBranches(selectedRootId = rootId) {
    if (!selectedRootId) return;
    setError("");
    try {
      const values: LocalBranch[] = await post("/repository/local/branches", { rootId: selectedRootId, ref: "" });
      setBranches({ rootId: selectedRootId, values });
      onBranches?.(selectedRootId, values);
      const current = values.some(item => item.ref === branch) ? branch : "";
      const preferred = current
        || values.find(item => item.ref.startsWith("refs/heads/"))?.ref
        || values[0]?.ref
        || "";
      if (preferred !== branch) onChange({ rootId: selectedRootId, branch: preferred });
    } catch (failure) {
      setBranches({ rootId: selectedRootId, values: [] });
      onBranches?.(selectedRootId, []);
      setError(failure instanceof Error ? failure.message : String(failure));
    }
  }

  async function registerCheckout(checkoutPath = path.trim(), checkoutLabel = label.trim()) {
    if (!checkoutPath) return;
    setBusy(true);
    setError("");
    try {
      const created: LocalCheckoutRoot = await post("/repository/roots", {
        label: checkoutLabel || undefined,
        path: checkoutPath,
      });
      const latest = await loadRoots();
      const selected = latest.find(root => root.id === created.id) ?? created;
      setPath("");
      setLabel("");
      setDiscovery(undefined);
      onChange({ rootId: selected.id, branch: "" });
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : String(failure));
    } finally {
      setBusy(false);
    }
  }

  async function discoverCheckouts(selectedPath = path.trim()) {
    if (!selectedPath) return;
    setDiscovering(true);
    setError("");
    setDiscovery(undefined);
    try {
      const result: DiscoveryResult = await post("/repository/local/discover", { path: selectedPath });
      setDiscovery(result);
      if (result.checkouts.length === 1) {
        setPath(result.checkouts[0].canonicalPath);
        if (!label.trim()) setLabel(result.checkouts[0].label);
      }
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : String(failure));
    } finally {
      setDiscovering(false);
    }
  }

  async function browseFolders() {
    setPicking(true);
    setError("");
    try {
      const selected: { path: string } = await post("/repository/local/pick-folder");
      setPath(selected.path);
      await discoverCheckouts(selected.path);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : String(failure));
    } finally {
      setPicking(false);
    }
  }

  useEffect(() => {
    loadRoots().catch(failure => setError(failure instanceof Error ? failure.message : String(failure)));
  }, []);

  useEffect(() => {
    if (rootId) void loadBranches(rootId);
    else setBranches(undefined);
  }, [rootId]);

  const selectedRoot = roots?.find(root => root.id === rootId);
  const visibleBranches = branches?.rootId === rootId ? branches.values : [];

  return <div className="local-checkout-selector">
    <div className="two-cols">
      <Field label="Registered checkout">
        <select value={rootId} disabled={disabled || busy} onChange={event => onChange({ rootId: event.target.value, branch: "" })}>
          {allowServerCheckout && <option value="">Server-configured checkout</option>}
          {roots?.map(root => <option key={root.id} value={root.id}>{root.label}</option>)}
        </select>
      </Field>
      {rootId ? <Field label="Local Git branch">
        <select value={branch} disabled={disabled || busy} onChange={event => onChange({ rootId, branch: event.target.value })}>
          <option value="">Choose a branch</option>
          {visibleBranches.map(item => <option key={item.ref} value={item.ref}>{item.label}</option>)}
        </select>
      </Field> : <div />}
    </div>
    {selectedRoot && <p className="muted">
      Checkout path <code>{selectedRoot.canonicalPath}</code> is read on <strong>{selectedRoot.machine}</strong> using the installed Git. Reading does not change its branch or working tree.
    </p>}
    {roots && roots.length === 0 && <p className="muted">No Git checkouts are registered for your account yet. Add an absolute checkout path below.</p>}
    <details>
      <summary>Register a checkout folder</summary>
      <p className="muted">
        Enter a checkout or a parent folder on the machine running this application. Discovery is bounded, skips symlinked folders, and recognizes linked Git worktrees.
      </p>
      <div className="two-cols">
        <Field label="Display label">
          <input value={label} disabled={disabled || busy || discovering || picking} onChange={event => setLabel(event.target.value)} placeholder="Payments service" />
        </Field>
        <Field label="Checkout or parent folder path">
          <input value={path} disabled={disabled || busy || discovering || picking} onChange={event => { setPath(event.target.value); setDiscovery(undefined); }} placeholder="C:\\work\\payments-service" />
        </Field>
      </div>
      <div className="toolbar">
        <button type="button" disabled={disabled || busy || discovering || picking} onClick={() => void browseFolders()}>
          {picking ? "Opening folder picker…" : "Browse folders"}
        </button>
        <button type="button" disabled={disabled || busy || discovering || picking || !path.trim()} onClick={() => void discoverCheckouts()}>
          {discovering ? "Scanning…" : "Discover Git checkouts"}
        </button>
        <button type="button" disabled={disabled || busy || discovering || !path.trim()} onClick={() => void registerCheckout()}>
          {busy ? "Registering…" : "Add exact checkout path"}
        </button>
        {rootId && <button type="button" disabled={disabled || busy || discovering || picking} onClick={() => void loadBranches()}>Refresh branches</button>}
      </div>
      {discovery && <div className="discovery-results">
        {discovery.checkouts.length === 0 && <p className="muted">No Git checkouts or linked worktrees were found in {discovery.selectedPath}.</p>}
        {discovery.checkouts.length === 1 && <p className="muted">One checkout was found and its path was selected. Review it, then add it explicitly.</p>}
        {discovery.checkouts.length > 1 && <p className="muted">Multiple checkouts were found. Choose the one to register.</p>}
        {discovery.truncated && <p role="alert">The scan was bounded and did not cover the whole folder. Choose a more specific parent folder.</p>}
        {discovery.checkouts.length > 0 && <ul>
          {discovery.checkouts.map(item => <li key={item.canonicalPath}>
            <code>{item.canonicalPath}</code>{item.linkedWorktree ? " · linked worktree" : ""}
            <button type="button" disabled={disabled || busy} onClick={() => void registerCheckout(item.canonicalPath, item.label)}>Use this checkout</button>
          </li>)}
        </ul>}
      </div>}
    </details>
    {error && <p role="alert">{error}</p>}
  </div>;
}
