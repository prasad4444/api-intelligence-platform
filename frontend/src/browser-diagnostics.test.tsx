import { describe, it, expect, vi, afterEach } from "vitest";
import { render, screen, fireEvent, cleanup, waitFor } from "@testing-library/react";
import type { Row } from "./api";

const apiMock = vi.hoisted(() => ({
  api: {
    browserDiagnostics: vi.fn((): Promise<Row> => Promise.resolve({})),
    diagnoseBrowserError: vi.fn((): Promise<Row> => Promise.resolve({})),
  },
}));

vi.mock("./monitoring-api", async importOriginal => ({
  ...(await importOriginal<typeof import("./monitoring-api")>()),
  api: apiMock.api,
}));

import { BrowserDiagnostics } from "./BrowserDiagnostics";

afterEach(cleanup);

const report: Row = {
  settings: { channel: "msedge", headless: true, executablePath: "", downloadSkipped: true },
  channels: [
    { channel: "chrome", displayName: "Google Chrome" },
    { channel: "msedge", displayName: "Microsoft Edge" },
    { channel: "chromium", displayName: "Chromium" },
  ],
  discoveredBrowsers: [
    { channel: "msedge", displayName: "Microsoft Edge", executablePath: "C:\\Program Files\\Microsoft\\Edge\\msedge.exe", version: "131.0.0.0" },
  ],
  configuredChannelProblem: "",
  configuredExecutablePresent: true,
  policy: { browserAutomationAllowed: true },
  checks: [
    { id: "channel", status: "ok", detail: "BROWSER_CHANNEL=msedge" },
    { id: "executable", status: "ok", detail: "configured Edge executable exists" },
  ],
};

describe("BrowserDiagnostics", () => {
  it("shows the configured channel, discovered Edge install and check table", async () => {
    apiMock.api.browserDiagnostics.mockResolvedValue(report);
    render(<BrowserDiagnostics />);
    expect(await screen.findByText(/Microsoft Edge/)).toBeInTheDocument();
    expect(screen.getByText(/Channel msedge/)).toBeInTheDocument();
    expect(screen.getByText("channel")).toBeInTheDocument();
    expect(screen.getByText("BROWSER_CHANNEL=msedge")).toBeInTheDocument();
  });

  it("says when no installed browser was found", async () => {
    apiMock.api.browserDiagnostics.mockResolvedValue({
      ...report, discoveredBrowsers: [],
      checks: [{ id: "channel", status: "error", detail: "no installed browser found" }],
    });
    render(<BrowserDiagnostics />);
    expect(await screen.findByText(/No installed Chrome, Edge or Chromium was found/)).toBeInTheDocument();
  });

  it("classifies a pasted launch failure", async () => {
    apiMock.api.browserDiagnostics.mockResolvedValue(report);
    apiMock.api.diagnoseBrowserError.mockResolvedValue({
      code: "CORPORATE_CERTIFICATE",
      title: "Corporate certificate interception",
      remediation: "Add the corporate root CA to the browser's certificate store.",
    });
    render(<BrowserDiagnostics />);
    fireEvent.change(screen.getByLabelText("Launch failure text"),
      { target: { value: "SELF_SIGNED_CERT_IN_CHAIN" } });
    fireEvent.click(screen.getByText("Classify failure"));
    await waitFor(() => expect(apiMock.api.diagnoseBrowserError)
      .toHaveBeenCalledWith("SELF_SIGNED_CERT_IN_CHAIN"));
    expect(await screen.findByText("CORPORATE_CERTIFICATE")).toBeInTheDocument();
    expect(screen.getByText(/Add the corporate root CA/)).toBeInTheDocument();
  });
});
