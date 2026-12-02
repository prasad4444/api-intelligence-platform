import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen, fireEvent, cleanup, waitFor } from "@testing-library/react";
import type { Row } from "./api";

const apiMock = vi.hoisted(() => ({
  api: {
    uiOperations: vi.fn((): Promise<Row[]> => Promise.resolve([])),
    saveUiOperation: vi.fn((): Promise<Row> => Promise.resolve({})),
    runUiOperation: vi.fn((): Promise<Row> => Promise.resolve({})),
    uiOperationRuns: vi.fn((): Promise<Row[]> => Promise.resolve([])),
    cancelUiRun: vi.fn((): Promise<Row> => Promise.resolve({})),
  },
}));

vi.mock("./monitoring-api", async importOriginal => ({
  ...(await importOriginal<typeof import("./monitoring-api")>()),
  api: apiMock.api,
}));

import { BrowserUiOperations } from "./BrowserUiOperations";

afterEach(cleanup);

beforeEach(() => {
  vi.clearAllMocks();
  apiMock.api.uiOperations.mockResolvedValue([]);
  apiMock.api.uiOperationRuns.mockResolvedValue([]);
});

const connection: Row = { id: "c1", provider: "custom", name: "Friday", state: "CONNECTED" };

describe("BrowserUiOperations", () => {
  it("lists operations, saves a new one and runs it as a dry run", async () => {
    apiMock.api.uiOperations.mockResolvedValue([
      { id: "op1", name: "Export report", description: "monthly export",
        steps: [{ kind: "navigate", url: "https://app.example.com" }, { kind: "extract", selector: "main" }] },
    ]);
    apiMock.api.saveUiOperation.mockResolvedValue({ id: "op2", name: "New op", steps: [] });
    apiMock.api.runUiOperation.mockResolvedValue({
      id: "run1", status: "SUCCEEDED", dryRun: true,
      skipped: ["click", "enter"], extracted: { pageText: "hello" },
    });
    render(<BrowserUiOperations connection={connection} />);
    expect(await screen.findByText("Export report")).toBeInTheDocument();
    expect(screen.getByText("2 steps")).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText("Operation name"), { target: { value: "New op" } });
    fireEvent.change(screen.getByLabelText(/Steps \(JSON array/),
      { target: { value: "[{\"kind\": \"navigate\", \"url\": \"https://app.example.com\"}]" } });
    fireEvent.click(screen.getByText("Save operation"));
    await waitFor(() => expect(apiMock.api.saveUiOperation).toHaveBeenCalledWith(
      expect.objectContaining({ connectionId: "c1", name: "New op" })));

    fireEvent.click(screen.getByText("Select"));
    fireEvent.click(screen.getByText(/Run selected/));
    await waitFor(() => expect(apiMock.api.runUiOperation)
      .toHaveBeenCalledWith("op1", { dryRun: true }));
    expect(await screen.findByText("run1")).toBeInTheDocument();
    expect(screen.getByText(/Skipped in dry run: click, enter/)).toBeInTheDocument();
  });

  it("rejects steps that are not valid JSON before saving", async () => {
    render(<BrowserUiOperations connection={connection} />);
    fireEvent.change(screen.getByLabelText("Operation name"), { target: { value: "Bad" } });
    fireEvent.change(screen.getByLabelText(/Steps \(JSON array/),
      { target: { value: "{not json" } });
    fireEvent.click(screen.getByText("Save operation"));
    expect(await screen.findByText("Steps are not valid JSON")).toBeInTheDocument();
    expect(apiMock.api.saveUiOperation).not.toHaveBeenCalled();
  });

  it("shows execution history and offers cancel for a running run", async () => {
    apiMock.api.uiOperations.mockResolvedValue([
      { id: "op1", name: "Export report", steps: [{ kind: "navigate" }] },
    ]);
    apiMock.api.uiOperationRuns.mockResolvedValue([
      { id: "run-aaa", status: "RUNNING", startedAt: "2026-12-01T10:00:00Z", stepResults: [{ kind: "navigate", status: "OK" }] },
      { id: "run-bbb", status: "SUCCEEDED", startedAt: "2026-12-01T09:00:00Z", stepResults: [] },
    ]);
    render(<BrowserUiOperations connection={connection} />);
    fireEvent.click(await screen.findByText("Select"));
    expect(await screen.findByText("Execution history — Export report")).toBeInTheDocument();
    expect(screen.getByText("RUNNING")).toBeInTheDocument();
    fireEvent.click(screen.getByText("Cancel"));
    await waitFor(() => expect(apiMock.api.cancelUiRun).toHaveBeenCalledWith("run-aaa"));
  });
});
