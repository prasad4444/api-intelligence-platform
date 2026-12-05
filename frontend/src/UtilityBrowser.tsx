import { ArrowLeft, ArrowRight, ExternalLink, RotateCw } from "lucide-react";
import { useState } from "react";
import { Panel } from "./components";

export function UtilityBrowser() {
  const [address, setAddress] = useState("");
  const [history, setHistory] = useState<string[]>([]);
  const [index, setIndex] = useState(-1);
  const [reload, setReload] = useState(0);
  const [error, setError] = useState("");
  const page = history[index];

  function navigate() {
    try {
      const input = address.trim();
      const url = new URL(/^[a-z][a-z\d+.-]*:/i.test(input) ? input : `https://${input}`);
      if (
        !["http:", "https:"].includes(url.protocol) ||
        url.username || url.password
      ) {
        throw new Error();
      }
      setError("");
      setAddress(url.href);
      if (url.href === page) {
        setReload((value) => value + 1);
        return;
      }
      setHistory([...history.slice(0, index + 1), url.href]);
      setIndex(index + 1);
    } catch {
      setError("Enter an HTTP or HTTPS address without embedded credentials.");
    }
  }

  function goTo(nextIndex: number) {
    setIndex(nextIndex);
    setAddress(history[nextIndex]);
    setError("");
  }

  return (
    <Panel title="Browser">
      <form className="utility-browser-toolbar" onSubmit={(event) => {
        event.preventDefault();
        navigate();
      }}>
        <button type="button" aria-label="Back" disabled={index < 1} onClick={() => goTo(index - 1)}>
          <ArrowLeft size={16} />
        </button>
        <button type="button" aria-label="Forward" disabled={index >= history.length - 1} onClick={() => goTo(index + 1)}>
          <ArrowRight size={16} />
        </button>
        <button type="button" aria-label="Reload" disabled={!page} onClick={() => setReload((value) => value + 1)}>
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
        Back and Forward track addresses entered here.
      </p>
      {page && (
        <iframe
          key={`${page}:${reload}`}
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
