import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen, fireEvent, cleanup, waitFor } from "@testing-library/react";

const api = vi.hoisted(() => ({
  request: vi.fn(),
  post: vi.fn(),
}));

vi.mock("./api", async importOriginal => ({
  ...(await importOriginal<typeof import("./api")>()),
  request: api.request,
  post: api.post,
}));

vi.mock("./LocalCheckoutSelector", () => ({
  default: ({ onChange }: { onChange: (value: { rootId: string; branch: string }) => void }) => (
    <button
      data-testid="choose-branch"
      onClick={() => onChange({ rootId: "root-1", branch: "refs/heads/main" })}
    >
      choose branch
    </button>
  ),
}));

import BranchRunPanel from "./BranchRunPanel";

const queuedRun = {
  id: "run-1",
  status: "PASS",
  createdAt: "2026-01-01T00:00:00Z",
  initiator: "developer",
  input: {
    repository: "repo",
    requestedRef: "refs/heads/main",
    commitSha: "0123456789abcdef0123456789abcdef01234567",
    cases: [{ caseId: "c1", title: "case" }],
  },
  counts: { pass: 1, fail: 0, error: 0 },
};

beforeEach(() => {
  api.request.mockReset();
  api.post.mockReset();
  api.request.mockImplementation((path: string) => {
    if (path === "/tests/branch-runs") return Promise.resolve([queuedRun]);
    if (path === "/tests/branch-runs/run-1") return Promise.resolve({ ...queuedRun, results: [{ caseId: "c1", title: "case", status: "PASS" }] });
    if (path.startsWith("/tests/branch-runs/run-1/log")) return Promise.resolve({ content: "PASS case\n", offset: 0, end: 9, total: 9 });
    return Promise.resolve([]);
  });
});
afterEach(cleanup);

describe("BranchRunPanel", () => {
  it("lists runs with immutable commit, status and results", async () => {
    render(<BranchRunPanel caseIds={["c1"]} baseUrl="https://example.test" />);
    expect(await screen.findByText("Run against branch")).toBeInTheDocument();
    expect((await screen.findAllByText("PASS")).length).toBeGreaterThan(0);
    expect(screen.getByText("0123456789ab")).toBeInTheDocument();
    expect(screen.getByText("1 pass · 0 fail · 0 error")).toBeInTheDocument();
  });

  it("submits the selected cases with the resolved source and idempotent key", async () => {
    api.post.mockResolvedValue(queuedRun);
    render(<BranchRunPanel caseIds={["c1", "c2"]} baseUrl="https://example.test" />);
    fireEvent.click(screen.getByTestId("choose-branch"));
    fireEvent.click(screen.getByText("Queue run (2 cases)"));
    await waitFor(() => expect(api.post).toHaveBeenCalled());
    const [path, body] = api.post.mock.calls[0];
    expect(path).toBe("/tests/branch-runs");
    expect(body.rootId).toBe("root-1");
    expect(body.branch).toBe("refs/heads/main");
    expect(body.caseIds).toEqual(["c1", "c2"]);
    expect(body.environment.baseUrl).toBe("https://example.test");
    expect(body.submissionKey).toBeTruthy();
    expect(body.sourceType).toBe("LOCAL_CHECKOUT");
  });

  it("keeps the queue action disabled until a branch and cases are selected", () => {
    render(<BranchRunPanel caseIds={[]} baseUrl="" />);
    expect(screen.getByText("Queue run (0 cases)")).toBeDisabled();
  });

  it("expands a run to show case results and the redacted log", async () => {
    render(<BranchRunPanel caseIds={["c1"]} baseUrl="" />);
    fireEvent.click(await screen.findByText("Details"));
    expect(await screen.findByText(/PASS case/)).toBeInTheDocument();
  });
});
