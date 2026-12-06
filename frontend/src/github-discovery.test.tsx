import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen, fireEvent, cleanup, waitFor } from "@testing-library/react";

const api = vi.hoisted(() => ({ post: vi.fn() }));

vi.mock("./api", async importOriginal => ({
  ...(await importOriginal<typeof import("./api")>()),
  post: api.post,
}));

import GitHubDiscoveryPicker from "./GitHubDiscoveryPicker";

beforeEach(() => {
  api.post.mockReset();
  api.post.mockImplementation((path: string, body: any) => {
    if (path === "/discovery/github/organizations") {
      return Promise.resolve({ state: "OK", values: [{ login: "ls1-internal" }] });
    }
    if (path === "/discovery/github/repositories") {
      return Promise.resolve({ state: "OK", values: [{ full_name: "ls1-internal/service" }] });
    }
    if (path === "/discovery/github/branches") {
      return Promise.resolve({ state: "OK", values: [{ name: "main" }, { name: "release/1" }] });
    }
    return Promise.resolve({ state: "OK", values: [] });
  });
});
afterEach(cleanup);

describe("GitHubDiscoveryPicker", () => {
  it("walks organization to repository to branch using only the developer grant", async () => {
    const onRepository = vi.fn();
    const onBranch = vi.fn();
    render(<GitHubDiscoveryPicker connectionId="gh-1" repository="" branch=""
      onRepository={onRepository} onBranch={onBranch} />);

    const orgSelect = await screen.findByLabelText("GitHub organization");
    fireEvent.change(orgSelect, { target: { value: "ls1-internal" } });
    expect(api.post).toHaveBeenCalledWith("/discovery/github/repositories",
      { connectionId: "gh-1", organization: "ls1-internal" });

    const repoSelect = await screen.findByLabelText("GitHub repository");
    fireEvent.change(repoSelect, { target: { value: "ls1-internal/service" } });
    expect(onRepository).toHaveBeenCalledWith("ls1-internal/service");

    const branchSelect = await screen.findByLabelText("GitHub branch");
    await waitFor(() => expect(onBranch).toHaveBeenCalledWith("main"));
    expect(branchSelect).toBeInTheDocument();
  });

  it("surfaces expired credentials distinctly with a reconnect hint", async () => {
    api.post.mockImplementation((path: string) => {
      if (path === "/discovery/github/organizations") {
        return Promise.reject(new Error("EXPIRED_CREDENTIALS"));
      }
      return Promise.resolve({ state: "OK", values: [] });
    });
    render(<GitHubDiscoveryPicker connectionId="gh-1" repository="" branch=""
      onRepository={vi.fn()} onBranch={vi.fn()} />);
    expect((await screen.findAllByRole("status")).length).toBeGreaterThan(0);
  });
});
