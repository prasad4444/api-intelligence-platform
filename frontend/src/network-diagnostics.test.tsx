import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen, fireEvent, cleanup, waitFor } from "@testing-library/react";
import type { Row } from "./api";

const api = vi.hoisted(() => ({
  request: vi.fn(),
  post: vi.fn(),
  del: vi.fn(),
}));

vi.mock("./api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./api")>()),
  request: api.request,
  post: api.post,
  del: api.del,
}));

import { NetworkDiagnostics } from "./NetworkDiagnostics";

const fixture: Row = {
  generatedAt: new Date().toISOString(),
  summary: { ok: 3, warning: 2, error: 2 },
  checks: [
    {
      id: "installed-browser",
      label: "Installed browser",
      status: "ok",
      detail: "Found an installed browser at /usr/bin/google-chrome.",
      remediation: "No action needed.",
    },
    {
      id: "proxy-env",
      label: "Corporate proxy",
      status: "warning",
      detail: "HTTPS_PROXY is not set; HTTP_PROXY is not set; NO_PROXY is not set.",
      remediation: "No proxy is configured. If this machine sits behind a corporate proxy, set HTTPS_PROXY.",
    },
    {
      id: "reachability-api.github.com",
      label: "Reachability: api.github.com",
      status: "error",
      detail: "api.github.com failed at the tls stage: SSLHandshakeException: PKIX path building failed",
      remediation: "The TLS handshake failed — set NODE_EXTRA_CA_CERTS to the corporate CA bundle and restart.",
    },
  ],
};

const modesFixture: Row = {
  modes: ["NO_EXTERNAL_AI"],
  allModes: [
    {
      mode: "NO_EXTERNAL_AI",
      description: "AI provider calls go only to local providers.",
      active: true,
      enforced: true,
    },
    { mode: "READ_ONLY", description: "No state-changing requests.", active: false, enforced: true },
  ],
};

const props = {
  data: {}, reload: vi.fn(), run: vi.fn(), edit: vi.fn(), spec: undefined, setPage: vi.fn(),
};

beforeEach(() => {
  api.request.mockReset();
  api.post.mockReset();
  api.del.mockReset();
  api.request.mockImplementation((path: string) =>
    path === "/diagnostics/network"
      ? Promise.resolve(fixture)
      : path === "/policy/modes"
        ? Promise.resolve(modesFixture)
        : Promise.resolve({}),
  );
});
afterEach(cleanup);

describe("NetworkDiagnostics", () => {
  it("renders the summary counts and one card per check with its remediation", async () => {
    render(<NetworkDiagnostics {...props} />);
    expect(await screen.findByText(/3 checks/)).toBeInTheDocument();
    expect(screen.getByText(/3 OK/)).toBeInTheDocument();
    expect(screen.getByText("Installed browser")).toBeInTheDocument();
    expect(screen.getByText("Corporate proxy")).toBeInTheDocument();
    expect(screen.getByText("Reachability: api.github.com")).toBeInTheDocument();
    expect(screen.getByText("OK")).toBeInTheDocument();
    expect(screen.getByText("Needs attention")).toBeInTheDocument();
    expect(screen.getByText("Blocked")).toBeInTheDocument();
    expect(screen.getByText(/Found an installed browser/)).toBeInTheDocument();
    expect(screen.getByText(/set HTTPS_PROXY/)).toBeInTheDocument();
    expect(screen.getByText(/NODE_EXTRA_CA_CERTS/)).toBeInTheDocument();
  });

  it("shows the active policy modes and their enforcement state", async () => {
    render(<NetworkDiagnostics {...props} />);
    expect(await screen.findByText("NO_EXTERNAL_AI")).toBeInTheDocument();
    expect(screen.getByText("Enforced")).toBeInTheDocument();
    expect(screen.getByText(/AI provider calls go only to local providers/)).toBeInTheDocument();
    expect(screen.queryByText("READ_ONLY")).not.toBeInTheDocument();
  });

  it("re-runs diagnostics when the refresh button is clicked", async () => {
    render(<NetworkDiagnostics {...props} />);
    await screen.findByText("Installed browser");
    expect(api.request).toHaveBeenCalledWith("/diagnostics/network");
    expect(api.request).toHaveBeenCalledWith("/policy/modes");
    const callsBefore = api.request.mock.calls.length;
    fireEvent.click(screen.getByText(/Run diagnostics again/));
    await waitFor(() => expect(api.request.mock.calls.length).toBeGreaterThan(callsBefore));
  });

  it("shows an error when the diagnostics request fails", async () => {
    api.request.mockRejectedValue(new Error("Request failed (500)"));
    render(<NetworkDiagnostics {...props} />);
    expect(await screen.findByRole("alert")).toHaveTextContent(/Request failed/);
  });
});
