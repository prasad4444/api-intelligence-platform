import { describe, it, expect } from "vitest";
import { render, screen, cleanup } from "@testing-library/react";
import { afterEach } from "vitest";
import { TimeSeries, OverlayChart, TopErrors, ChartByType } from "./Charts";

afterEach(cleanup);

describe("Charts — v2 §24 encoding", () => {
  it("draws current solid blue and previous dashed slate", () => {
    const { container } = render(
      <OverlayChart current={[1, 2, 3, 4]} baselines={[[1, 1, 2, 2]]} label="test" />,
    );
    const paths = [...container.querySelectorAll("path")];
    expect(paths.length).toBe(2);
    const [current, previous] = paths;
    expect(current.getAttribute("stroke")).toBe("var(--accent, #2563eb)");
    expect(current.getAttribute("stroke-dasharray")).toBeNull();
    expect(previous.getAttribute("stroke")).toBe("var(--chart-previous, #64748b)");
    expect(previous.getAttribute("stroke-dasharray")).toBe("7 5");
    // Legend says the encoding in words, never color alone.
    expect(screen.getByText(/current — solid blue/)).toBeInTheDocument();
    expect(screen.getByText(/baseline 1 — dashed slate/)).toBeInTheDocument();
  });

  it("renders missing buckets as gaps, never as zero", () => {
    const { container } = render(
      <TimeSeries series={[{ name: "current", points: [1, 2, NaN, 4, 5], kind: "current" }]} label="test" />,
    );
    // Line is split around the gap: two runs, not one interpolated path.
    const paths = [...container.querySelectorAll("path")];
    expect(paths.length).toBe(2);
    // Dashed gap tick + legend + footnote all say "gap, not zero".
    expect(container.querySelectorAll('line[stroke-dasharray="2 3"]').length).toBe(1);
    expect(screen.getByText(/Missing data \(1 bucket\) — gap, not zero/)).toBeInTheDocument();
    expect(screen.getByText(/shown as gaps, never as zero/)).toBeInTheDocument();
  });

  it("draws a labeled threshold reference line and includes it in the scale", () => {
    render(
      <TimeSeries
        series={[{ name: "current", points: [1, 2, 3], kind: "current" }]}
        threshold={{ value: 10, label: "SLO 10" }}
      />,
    );
    expect(screen.getByText("Threshold: SLO 10")).toBeInTheDocument();
    expect(screen.getByText(/Threshold: SLO 10 — labeled line/)).toBeInTheDocument();
  });

  it("labels anomalies amber (warning) and red (error), with a legend entry", () => {
    render(
      <TimeSeries
        series={[{ name: "current", points: [1, 9, 2, 8], kind: "current" }]}
        anomalies={[
          { index: 1, label: "Spike" },
          { index: 3, severity: "error" },
        ]}
      />,
    );
    expect(screen.getByText("Spike")).toBeInTheDocument();
    expect(screen.getByText("Anomaly")).toBeInTheDocument();
    expect(screen.getByText(/Anomaly \(2\) — labeled red/)).toBeInTheDocument();
  });

  it("ChartByType passes snapshot anomalies/threshold through to the overlay", () => {
    render(
      <ChartByType
        type="OVERLAY"
        snapshot={{
          series: {
            current: [1, 5, 2],
            baselines: [[1, 1, 1]],
            anomalies: [{ index: 1, label: "Spike" }],
            threshold: 4,
          },
        }}
      />,
    );
    expect(screen.getByText("Spike")).toBeInTheDocument();
    expect(screen.getByText("Threshold: 4")).toBeInTheDocument();
    expect(screen.getByText(/baseline 1 — dashed slate/)).toBeInTheDocument();
  });

  it("keeps a lone sample between gaps as a dot instead of dropping it", () => {
    const { container } = render(
      <TimeSeries series={[{ name: "current", points: [1, NaN, 3, NaN, 5], kind: "current" }]} label="test" />,
    );
    // Three isolated samples → three dots, zero line paths.
    expect(container.querySelectorAll("path").length).toBe(0);
    expect(container.querySelectorAll("circle").length).toBe(3);
  });

  it("TopErrors renders an empty state instead of an empty chart", () => {
    render(<TopErrors items={[]} />);
    expect(screen.getByText(/No error signatures in this snapshot/)).toBeInTheDocument();
  });
});
