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
  summary: { total: 4, healthy: 1, attention: 2, error: 0, neverTested: 1, notTestable: 0, disabled: 0 },
  outlook: {
    configured: false,
    detail:
      "Outlook Graph mail is not configured (OUTLOOK_CLIENT_ID / OUTLOOK_CLIENT_SECRET / OUTLOOK_REFRESH_TOKEN missing) — password reset emails and Graph mail will not send.",
  },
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
      state: "PERMISSION_DENIED", health: "attention", testable: true, verifiedIdentity: "",
      lastTestedAt: new Date(Date.now() - 60000).toISOString(), lastTestedStatus: "PERMISSION_DENIED",
      lastError: "Provider returned HTTP 403: The user does not have access to Jira on this site.",
      suggestion:
        "The credentials work, but the account lacks access — check the account has access to this site, then test again.",
    },
    {
      id: "c3", provider: "github", name: "Github 2", siteHost: "api.github.com",
      state: "NOT_CONFIGURED", health: "never_tested", testable: true, verifiedIdentity: "",
      lastTestedAt: "", lastTestedStatus: "", lastError: "",
      suggestion: "No credential stored. Add a credential in Connection Studio, then test the connection.",
    },
    {
      id: "c4", provider: "splunk", name: "Splunk", siteHost: "splunk.example.com",
      state: "SESSION_EXPIRED", health: "attention", testable: true, verifiedIdentity: "",
      lastTestedAt: new Date(Date.now() - 60000).toISOString(), lastTestedStatus: "SESSION_EXPIRED",
      lastError: "Verification failed: Splunk authentication failed (reconnect required)",
      suggestion: "The Splunk credentials were rejected. Reconnect with a fresh token or username and password.",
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
    expect(await screen.findByText(/4 connections/)).toBeInTheDocument();
    expect(screen.getByText("Github")).toBeInTheDocument();
    expect(screen.getByText("My Jira")).toBeInTheDocument();
    expect(screen.getByText("Splunk")).toBeInTheDocument();
    expect(screen.getByText("Healthy")).toBeInTheDocument();
    expect(screen.getByText("Never tested")).toBeInTheDocument();
    expect(screen.getAllByText("Needs attention")).toHaveLength(2);
    expect(screen.getByText(/does not have access to Jira/)).toBeInTheDocument();
    expect(screen.getByText(/lacks access/)).toBeInTheDocument();
    expect(screen.getByText(/No credential stored/)).toBeInTheDocument();
    expect(screen.getByText("octo-cat")).toBeInTheDocument();
    expect(screen.getByText(/repo, read:user/)).toBeInTheDocument();
  });

  it("shows the detailed §14 state next to the health badge", async () => {
    render(<ConnectionHealth {...props} />);
    expect(await screen.findByText(/State: Session expired/)).toBeInTheDocument();
    expect(screen.getByText(/State: Permission denied/)).toBeInTheDocument();
    expect(screen.getByText(/State: Not configured/)).toBeInTheDocument();
    expect(screen.getByText(/Splunk credentials were rejected/)).toBeInTheDocument();
  });

  it("shows the Outlook Graph indicator when Graph is unconfigured", async () => {
    render(<ConnectionHealth {...props} />);
    expect(await screen.findByText(/Outlook Graph mail: not configured/)).toBeInTheDocument();
    expect(screen.getByText(/password reset emails and Graph mail will not send/)).toBeInTheDocument();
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
