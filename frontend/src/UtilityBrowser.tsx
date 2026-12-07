import { ArrowLeft, ArrowRight, ExternalLink, Plus, RotateCw, X } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { request } from "./api";
import { Panel } from "./components";

type Tab = { url: string; history: string[]; index: number; reload: number };

function newTab(url: string): Tab {
  return { url, history: url ? [url] : [], index: url ? 0 : -1, reload: 0 };
}

function validAddress(input: string): string | null {
  try {
    const url = new URL(/^[a-z][a-z\d+.-]*:/i.test(input) ? input : `https://${input}`);
    if (!["http:", "https:"].includes(url.protocol) || url.username || url.password) return null;
    return url.href;
  } catch {
    return null;
  }
}

/** Multi-tab utilities browser. Tab order, active tab, and restorable URLs persist per
 *  user through the platform API — credentials and token parameters never leave the
 *  browser because the server sanitizes everything before storing it. */
export function UtilityBrowser() {
  const [tabs, setTabs] = useState<Tab[]>([newTab("")]);
  const [active, setActive] = useState(0);
  const [address, setAddress] = useState("");
  const [error, setError] = useState("");
  const [restored, setRestored] = useState(false);
  const saveTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  const tab = tabs[active] ?? tabs[0];
  const page = tab?.history[tab.index];

  useEffect(() => {
    request("/studio/browser-tabs").then(saved => {
      const urls: string[] = saved.tabs || [];
      if (urls.length) {
        setTabs(urls.map((url: string) => newTab(url)));
        setActive(Math.min(saved.active || 0, urls.length - 1));
      }
      setRestored(Boolean(saved.restorable));
    }).catch(() => {});
  }, []);

  useEffect(() => {
    clearTimeout(saveTimer.current);
    saveTimer.current = setTimeout(() => {
      const urls = tabs.map(item => item.history[item.index]).filter(Boolean);
      request("/studio/browser-tabs", {
        method: "PUT",
        body: JSON.stringify({ tabs: urls.map(url => ({ url })), active }),
      }).catch(() => {});
    }, 600);
    return () => clearTimeout(saveTimer.current);
  }, [tabs, active]);

  function update(next: Partial<Tab>) {
    setTabs(current => current.map((item, i) => (i === active ? { ...item, ...next } : item)));
  }

  function navigate() {
    const url = validAddress(address.trim());
    if (!url) {
      setError("Enter an HTTP or HTTPS address without embedded credentials.");
      return;
    }
    setError("");
    setAddress(url);
    if (url === page) {
      update({ reload: tab.reload + 1 });
      return;
    }
    const history = [...tab.history.slice(0, tab.index + 1), url];
    update({ url, history, index: history.length - 1 });
  }

  function goTo(nextIndex: number) {
    update({ index: nextIndex });
    setAddress(tab.history[nextIndex]);
    setError("");
  }

  function openTab() {
    setTabs(current => [...current, newTab("")]);
    setActive(tabs.length);
    setAddress("");
  }

  function closeTab(index: number) {
    const next = tabs.filter((_, i) => i !== index);
    if (!next.length) next.push(newTab(""));
    setTabs(next);
    setActive(Math.max(0, Math.min(active >= index ? active - 1 : active, next.length - 1)));
  }

  function clearSaved() {
    request("/studio/browser-tabs", { method: "DELETE" }).catch(() => {});
    setRestored(false);
  }

  return (
    <Panel title="Browser">
      <div className="utility-browser-tabs" role="tablist" aria-label="Browser tabs">
        {tabs.map((item, i) => (
          <span key={i} className="utility-browser-tab">
            <button
              type="button"
              role="tab"
              aria-selected={i === active}
              title={item.history[item.index] || "New tab"}
              onClick={() => { setActive(i); setAddress(item.history[item.index] || ""); }}
            >
              {item.history[item.index] ? new URL(item.history[item.index]).hostname : "New tab"}
            </button>
            <button type="button" aria-label={"Close tab " + (i + 1)} onClick={() => closeTab(i)}>
              <X size={12} />
            </button>
          </span>
        ))}
        <button type="button" aria-label="Open new tab" onClick={openTab}><Plus size={14} /></button>
      </div>
      <form className="utility-browser-toolbar" onSubmit={(event) => {
        event.preventDefault();
        navigate();
      }}>
        <button type="button" aria-label="Back" disabled={!tab || tab.index < 1} onClick={() => goTo(tab.index - 1)}>
          <ArrowLeft size={16} />
        </button>
        <button type="button" aria-label="Forward" disabled={!tab || tab.index >= tab.history.length - 1} onClick={() => goTo(tab.index + 1)}>
          <ArrowRight size={16} />
        </button>
        <button type="button" aria-label="Reload" disabled={!page} onClick={() => update({ reload: tab.reload + 1 })}>
          <RotateCw size={16} />
        </button>
        <input
          aria-label="Website address"
          placeholder="https://example.com"
          value={address}
          onChange={(event) => setAddress(event.target.value)}
          autoComplete="off"
          spellCheck={false}
          required
        />
        <button type="submit">Go</button>
        {page && (
          <a href={page} target="_blank" rel="noopener noreferrer">
            <ExternalLink size={14} aria-hidden="true" /> Open in tab
          </a>
        )}
      </form>
      {error && <p role="alert">{error}</p>}
      <p className="muted">
        Preview sites that allow embedding. For a blank page or a blocked sign-in, use Open in tab.
        Tab order and addresses restore per user; credentials and tokens are never saved.
        {restored && <> <button type="button" className="linkish" onClick={clearSaved}>Delete saved tabs</button></>}
      </p>
      {page && (
        <iframe
          key={`${active}:${page}:${tab.reload}`}
          className="utility-browser-frame"
          title="Website preview"
          src={page}
          sandbox="allow-scripts allow-forms"
          referrerPolicy="no-referrer"
        />
      )}
    </Panel>
  );
}
