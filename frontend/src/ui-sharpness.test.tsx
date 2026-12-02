import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen, cleanup } from "@testing-library/react";
import { Skeleton, TypingDots } from "./components";
import { timeAgo } from "./ConnectionStudio";
import type { Row } from "./api";

const api = vi.hoisted(() => ({
  request: vi.fn(),
  post: vi.fn(),
  del: vi.fn(),
}));

vi.mock("./api", async importOriginal => ({
  ...(await importOriginal<typeof import("./api")>()),
  request: api.request,
  post: api.post,
  del: api.del,
}));

import { ConnectionStudio } from "./ConnectionStudio";

afterEach(cleanup);

describe("UI sharpness primitives", () => {
  it("Skeleton renders a shimmer block", () => {
    const { container } = render(<Skeleton className="loading-title" />);
    expect(container.querySelector(".skeleton.loading-title")).toBeInTheDocument();
  });

  it("TypingDots renders three dots with a Thinking label", () => {
    const { container } = render(<TypingDots />);
    const dots = container.querySelector(".typing-dots");
    expect(dots).toBeInTheDocument();
    expect(dots?.getAttribute("aria-label")).toBe("Thinking");
    expect(dots?.querySelectorAll("i").length).toBe(3);
  });
});

describe("timeAgo", () => {
  it("says just now for the current minute", () => {
    expect(timeAgo(new Date().toISOString())).toBe("just now");
  });

  it("says minutes, hours, and days ago", () => {
    const now = Date.now();
    expect(timeAgo(new Date(now - 5 * 60 * 1000).toISOString())).toBe("5m ago");
    expect(timeAgo(new Date(now - 2 * 60 * 60 * 1000).toISOString())).toBe("2h ago");
    expect(timeAgo(new Date(now - 3 * 24 * 60 * 60 * 1000).toISOString())).toBe("3d ago");
  });

  it("passes unparseable values through unchanged", () => {
    expect(timeAgo("t")).toBe("t");
    expect(timeAgo("")).toBe("");
  });
});

describe("Activity feed", () => {
  it("shows relative time with the full timestamp on hover", async () => {
    const stamped = new Date(Date.now() - 5 * 60 * 1000).toISOString();
    const connection: Row = {
      id: "c1", provider: "jira", name: "My Jira", baseUrl: "https://a.atlassian.net",
      siteHost: "a.atlassian.net", authType: "OAUTH", state: "CONNECTED", revision: 1,
    };
    api.request.mockImplementation((path: string) =>
      path.startsWith("/studio/timeline") ? Promise.resolve([
        { id: 1, type: "BROWSER_OPENED", message: "opened", created_at: stamped },
      ]) : Promise.resolve({}));
    const props = {
      data: { connections: [connection] }, reload: vi.fn(), run: vi.fn(),
      edit: vi.fn(), spec: undefined, setPage: vi.fn(),
    };
    const { container } = render(<ConnectionStudio {...props} />);
    const time = await screen.findByText("5m ago");
    expect(time.tagName).toBe("TIME");
    expect(time.getAttribute("title")).toBe(stamped);
    expect(container.querySelector(".timeline li.tone-blue")).toBeInTheDocument();
  });
});
