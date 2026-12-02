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

import { ConnectionHealth } from "./ConnectionHealth";

const fixture: Row = {
  summary: { total: 3, healthy: 1, attention: 0, error: 1, neverTested: 1, notTestable: 0 },
  connections: [
    {
      id: "c1", provider: "github", name: "Github", siteHost: "api.github.com",
      state: "CONNECTED", health: "healthy", testable: true, verifiedIdentity: "octo-cat",
      verifiedScopes: "repo, read:user",
      lastTestedAt: new Date(Date.now() - 5 * 60000).toISOString(), lastTestedStatus: "CONNECTED",
      lastError: "", suggestion: "Working. Test again any time to re-check.",
    },
    {
      id: "c2", provider: "jira", name: "My Jira", siteHost: "a.atlassian.net",
      state: "ERROR", health: "error", testable: true, verifiedIdentity: "",
      lastTestedAt: new Date(Date.now() - 60000).toISOString(), lastTestedStatus: "ERROR",
      lastError: "Provider returned HTTP 403: The user does not have access to Jira on this site.",
      suggestion:
        "The credentials work, but the account lacks access — check the account has access to this site, then test again.",
    },
    {
      id: "c3", provider: "github", name: "Github 2", siteHost: "api.github.com",
      state: "NOT_CONNECTED", health: "never_tested", testable: true, verifiedIdentity: "",
      lastTestedAt: "", lastTestedStatus: "", lastError: "",
      suggestion: "No credential stored. Add a credential in Connection Studio, then test the connection.",
    },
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
    path === "/connections/health" ? Promise.resolve(fixture) : Promise.resolve({}),
  );
  api.post.mockResolvedValue({});
});
afterEach(cleanup);

describe("ConnectionHealth", () => {
  it("renders the summary counts and one card per connection", async () => {
    render(<ConnectionHealth {...props} />);
    expect(await screen.findByText(/3 connections/)).toBeInTheDocument();
    expect(screen.getByText("Github")).toBeInTheDocument();
    expect(screen.getByText("My Jira")).toBeInTheDocument();
    expect(screen.getByText("Healthy")).toBeInTheDocument();
    expect(screen.getByText("Error")).toBeInTheDocument();
    expect(screen.getByText("Never tested")).toBeInTheDocument();
    expect(screen.getByText(/does not have access to Jira/)).toBeInTheDocument();
    expect(screen.getByText(/lacks access/)).toBeInTheDocument();
    expect(screen.getByText(/No credential stored/)).toBeInTheDocument();
    expect(screen.getByText("octo-cat")).toBeInTheDocument();
    expect(screen.getByText(/repo, read:user/)).toBeInTheDocument();
  });

  it("tests a connection and reloads the health view", async () => {
    render(<ConnectionHealth {...props} />);
    const buttons = await screen.findAllByText("Test");
    fireEvent.click(buttons[0]);
    await waitFor(() =>
      expect(api.post).toHaveBeenCalledWith("/connections/c1/test", {
        confirmSyntheticPrompt: true,
      }),
    );
    await waitFor(() => expect(api.request).toHaveBeenCalledTimes(2));
  });

  it("reconnects with a fresh credential from the inline form", async () => {
    render(<ConnectionHealth {...props} />);
    const reconnects = await screen.findAllByText("Reconnect");
    fireEvent.click(reconnects[1]);
    fireEvent.change(screen.getByPlaceholderText("PAT or token"), {
      target: { value: "ghp-fresh" },
    });
    fireEvent.click(screen.getByText("Reconnect with this credential"));
    await waitFor(() =>
      expect(api.post).toHaveBeenCalledWith("/connections/c2/reconnect", {
        credential: "ghp-fresh",
      }),
    );
  });

  it("shows the empty state when there are no connections", async () => {
    api.request.mockResolvedValue({
      summary: { total: 0, healthy: 0, attention: 0, error: 0, neverTested: 0, notTestable: 0 },
      connections: [],
    });
    render(<ConnectionHealth {...props} />);
    expect(await screen.findByText(/No connections yet/)).toBeInTheDocument();
  });
});
