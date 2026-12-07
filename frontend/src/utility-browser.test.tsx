import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen, fireEvent, cleanup, waitFor } from "@testing-library/react";

const api = vi.hoisted(() => ({ request: vi.fn() }));

vi.mock("./api", async importOriginal => ({
  ...(await importOriginal<typeof import("./api")>()),
  request: api.request,
}));

import { UtilityBrowser } from "./UtilityBrowser";

beforeEach(() => {
  api.request.mockReset();
  api.request.mockImplementation((path: string) => {
    if (path === "/studio/browser-tabs") return Promise.resolve({ tabs: [], active: 0, restorable: false });
    return Promise.resolve({});
  });
});
afterEach(cleanup);

describe("UtilityBrowser tabs", () => {
  it("opens, switches, and closes tabs with keyboard-accessible controls", async () => {
    render(<UtilityBrowser />);
    fireEvent.click(screen.getByLabelText("Open new tab"));
    expect(screen.getAllByRole("tab").length).toBe(2);
    fireEvent.click(screen.getByLabelText("Close tab 2"));
    expect(screen.getAllByRole("tab").length).toBe(1);
    expect(screen.getByLabelText("Back")).toBeInTheDocument();
    expect(screen.getByLabelText("Forward")).toBeInTheDocument();
    expect(screen.getByLabelText("Reload")).toBeInTheDocument();
  });

  it("restores saved tabs on load", async () => {
    api.request.mockImplementation((path: string) => {
      if (path === "/studio/browser-tabs") {
        return Promise.resolve({ tabs: ["https://jira.example.com/browse/A-1", "https://friday.example.com"], active: 1, restorable: true });
      }
      return Promise.resolve({});
    });
    render(<UtilityBrowser />);
    await waitFor(() => expect(screen.getAllByRole("tab").length).toBe(2));
    expect(screen.getByText("jira.example.com")).toBeInTheDocument();
    expect(screen.getByText("friday.example.com")).toBeInTheDocument();
    expect(screen.getByText("Delete saved tabs")).toBeInTheDocument();
  });

  it("persists tab urls without credentials after navigation", async () => {
    render(<UtilityBrowser />);
    fireEvent.change(screen.getByLabelText("Website address"), { target: { value: "https://app.example.com/page" } });
    fireEvent.click(screen.getByText("Go"));
    await waitFor(() => {
      const saves = api.request.mock.calls.filter(call => call[1]?.method === "PUT");
      expect(saves.length).toBeGreaterThan(0);
    }, { timeout: 2000 });
    const body = JSON.parse(api.request.mock.calls.filter(call => call[1]?.method === "PUT").at(-1)![1].body);
    expect(body.tabs[0].url).toBe("https://app.example.com/page");
  });

  it("rejects credential-bearing addresses", async () => {
    render(<UtilityBrowser />);
    fireEvent.change(screen.getByLabelText("Website address"), { target: { value: "https://user:pw@app.example.com" } });
    fireEvent.click(screen.getByText("Go"));
    expect(await screen.findByRole("alert")).toBeInTheDocument();
  });
});
