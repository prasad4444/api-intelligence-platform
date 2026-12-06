import type { ReactNode } from "react";

export type RepositorySourceMode = "github" | "local";

/** Shared repository-source choice used by repository readers and exporters. */
export function RepositorySourceSelector({ value, onChange, disabled, children }: {
  value: RepositorySourceMode;
  onChange: (mode: RepositorySourceMode) => void;
  disabled?: boolean;
  children?: ReactNode;
}) {
  return (
    <div className="repository-source-selector">
      <div className="toolbar" role="group" aria-label="Repository source">
        <button type="button" aria-pressed={value === "local"} disabled={disabled} onClick={() => onChange("local")}>
          Local Git checkout
        </button>
        <button type="button" aria-pressed={value === "github"} disabled={disabled} onClick={() => onChange("github")}>
          GitHub repository
        </button>
      </div>
      <p className="muted">
        {value === "local"
          ? "The checkout path is on the machine running Developer Platform. Reads resolve the branch to a commit and leave the worktree unchanged."
          : "Use an approved GitHub connection. Repository and branch visibility remain limited to the signed-in developer's grants."}
      </p>
      {children}
    </div>
  );
}
