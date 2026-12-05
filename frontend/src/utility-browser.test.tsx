import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";
import { UtilityBrowser } from "./UtilityBrowser";

afterEach(cleanup);

function open(address: string) {
  fireEvent.change(screen.getByRole("textbox", { name: "Website address" }), {
    target: { value: address },
  });
  fireEvent.click(screen.getByRole("button", { name: "Go" }));
}

describe("Utilities browser", () => {
  it("previews addresses in an isolated frame and supports address history", () => {
    render(<UtilityBrowser />);
    open("example.com");
    const firstPage = screen.getByTitle("Website preview");
    expect(firstPage).toHaveAttribute("src", "https://example.com/");
    expect(firstPage).toHaveAttribute("sandbox", "allow-scripts allow-forms");
    expect(screen.getByRole("link", { name: "Open in tab" })).toHaveAttribute("rel", "noopener noreferrer");

    open("https://example.org/docs");
    fireEvent.click(screen.getByRole("button", { name: "Back" }));
    expect(screen.getByTitle("Website preview")).toHaveAttribute("src", "https://example.com/");
    fireEvent.click(screen.getByRole("button", { name: "Forward" }));
    const currentPage = screen.getByTitle("Website preview");
    expect(currentPage).toHaveAttribute("src", "https://example.org/docs");
    fireEvent.click(screen.getByRole("button", { name: "Reload" }));
    expect(screen.getByTitle("Website preview")).not.toBe(currentPage);
  });

  it.each(["javascript:123", "file:///tmp/test", "https://user:pass@example.com/"])(
    "rejects %s",
    (address) => {
      render(<UtilityBrowser />);
      open(address);
      expect(screen.getByRole("alert")).toHaveTextContent("Enter an HTTP or HTTPS address");
      expect(screen.queryByTitle("Website preview")).not.toBeInTheDocument();
    },
  );
});
