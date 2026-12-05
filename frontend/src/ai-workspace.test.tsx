import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen, fireEvent, cleanup } from "@testing-library/react";

const api = vi.hoisted(() => ({
  request: vi.fn(),
  post: vi.fn(),
}));

vi.mock("./api", async importOriginal => ({
  ...(await importOriginal<typeof import("./api")>()),
  request: api.request,
  post: api.post,
}));

import { ChatPanel, chatProviderStatus } from "./Chat";
import AiTools from "./AiTools";
import AiDraftReview from "./AiDraftReview";

const provider = {
  connectionId: "conn-1", provider: "custom", name: "Fixture Chat",
  account: "alice@x", host: "fixture", state: "CONNECTED",
  capabilities: { mode: "chat", streaming: true, multiTurn: true, contextAttach: true, browserBacked: false },
};

beforeEach(() => {
  api.request.mockReset();
  api.post.mockReset();
  api.request.mockImplementation(() => Promise.resolve([]));
});
afterEach(cleanup);

describe("AI Workspace redesign (v2)", () => {
  it("maps provider states to the §16 labels and never invents one", () => {
    expect(chatProviderStatus("CONNECTED")).toEqual({ label: "Connected", tone: "green" });
    expect(chatProviderStatus("ERROR")).toEqual({ label: "Error", tone: "red" });
    expect(chatProviderStatus("RATE_LIMITED")).toEqual({ label: "Rate Limited", tone: "amber" });
    expect(chatProviderStatus("AUTH_REQUIRED")).toEqual({ label: "Authentication Required", tone: "amber" });
    expect(chatProviderStatus(undefined, true)).toEqual({ label: "Connecting", tone: "blue" });
    expect(chatProviderStatus("SOMETHING_NEW")).toEqual({ label: "SOMETHING_NEW", tone: "neutral" });
  });

  it("ChatPanel shows real empty states when there are no conversations", async () => {
    api.request.mockImplementation((path: string) => {
      if (path === "/chat/providers") return Promise.resolve([provider]);
      return Promise.resolve([]);
    });
    render(<ChatPanel />);
    expect(await screen.findByText("No conversations yet.")).toBeInTheDocument();
    expect(screen.getByText("No conversation selected.")).toBeInTheDocument();
    expect(screen.getByLabelText("Search conversations")).toBeInTheDocument();
    // No model selector: no provider advertises models, so none is faked.
    expect(screen.queryByLabelText("Model")).not.toBeInTheDocument();
  });

  it("assistant Markdown renders (bold, code block with copy, actions, follow-ups)", async () => {
    api.request.mockImplementation((path: string) => {
      if (path === "/chat/providers") return Promise.resolve([provider]);
      if (path === "/chat/conversations") return Promise.resolve([
        { id: "c1", title: "First chat", connection_id: "conn-1", provider: "custom", created_at: "", updated_at: "" },
      ]);
      if (path === "/chat/conversations/c1/messages") return Promise.resolve([
        { id: "m1", seq: 1, role: "user", content: "hi", status: "complete", created_at: "" },
        { id: "m2", seq: 2, role: "assistant", content: "**bold** answer\n\n```js\nconst x = 1;\n```", status: "complete", provider: "custom", account: "alice@x", created_at: "" },
      ]);
      return Promise.resolve([]);
    });
    render(<ChatPanel />);
    fireEvent.click(await screen.findByText("First chat"));
    expect(await screen.findByText("bold")).toBeInTheDocument();
    expect(screen.getByLabelText("Copy code")).toBeInTheDocument();
    expect(screen.getByLabelText("Copy response")).toBeInTheDocument();
    expect(screen.getByLabelText("Mark response helpful")).toBeInTheDocument();
    expect(screen.getByLabelText("Export conversation")).toBeEnabled();
    expect(screen.getByText("Suggested follow-ups")).toBeInTheDocument();
    expect(screen.getByText("Summarize this conversation")).toBeInTheDocument();
    // The actual provider used is shown on the reply (also present in the
    // provider select, so count matches rather than requiring exactly one).
    expect(screen.getAllByText(/alice@x/).length).toBeGreaterThan(0);
  });

  it("compact variant renders the dock header without the full sidebar", async () => {
    api.request.mockImplementation((path: string) => {
      if (path === "/chat/providers") return Promise.resolve([provider]);
      return Promise.resolve([]);
    });
    render(<ChatPanel variant="compact" onClose={() => {}} onExpand={() => {}} />);
    expect(await screen.findByText("AI Assistant")).toBeInTheDocument();
    expect(screen.queryByLabelText("Search conversations")).not.toBeInTheDocument();
    expect(screen.getByLabelText("New chat")).toBeInTheDocument();
    expect(screen.getByLabelText("Close assistant")).toBeInTheDocument();
    expect(screen.getByLabelText("Expand to full screen")).toBeInTheDocument();
  });

  it("AiTools shows an unmistakable not-configured state with a working Configure action", async () => {
    render(<AiTools
      data={{ connections: [], integrations: [], runs: [] }}
      spec={undefined}
      roles={["ROLE_ADMIN"]}
      reload={vi.fn()}
      renderEditor={() => null}
    />);
    fireEvent.click(screen.getByRole("tab", { name: "Configure & test" }));
    expect(await screen.findByText("No Microsoft Copilot connection yet.")).toBeInTheDocument();
    expect(screen.getByText("Not configured")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Configure Microsoft Copilot/ })).toBeInTheDocument();
  });

  it("AiTools passes setPage through so the health card links to Connection Health", async () => {
    const setPage = vi.fn();
    render(<AiTools
      data={{ connections: [{ id: "pc1", provider: "copilot", name: "My Copilot", state: "CONNECTED" }], integrations: [], runs: [] }}
      spec={undefined}
      roles={["ROLE_ADMIN"]}
      reload={vi.fn()}
      setPage={setPage}
      renderEditor={() => null}
    />);
    fireEvent.click(await screen.findByRole("button", { name: /Open Connection Health/ }));
    expect(setPage).toHaveBeenCalledWith("Connection Health");
  });

  it("AiDraftReview shows an empty state and tones an ACCEPTED draft green", async () => {
    const draft = {
      id: "d1", kind: "contract", status: "ACCEPTED", specName: "Demo API",
      specRevision: 1, provider: "copilot", artifact: { openapi: "3.0.0" }, revision: 1,
    };
    render(<AiDraftReview
      data={{ "ai-drafts": [draft] }}
      reload={vi.fn()}
      run={vi.fn()}
      edit={vi.fn()}
      spec={undefined}
      setPage={vi.fn()}
    />);
    expect(screen.getByText("No draft yet.")).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText("Saved AI drafts"), { target: { value: "d1" } });
    const badge = await screen.findByText("ACCEPTED");
    expect(badge.className).toContain("green");
    expect(screen.getByText(/Accepted and saved/)).toBeInTheDocument();
  });
});
