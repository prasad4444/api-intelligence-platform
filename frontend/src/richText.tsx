import { sanitizeHtml } from "./sanitizeHtml";

/**
 * Renders a contract description that may contain harmless HTML (e.g. a
 * table in a response description) as sanitized HTML. Plain-text
 * descriptions render exactly as before. A <div> is used instead of a <p>
 * so block-level tags such as <table> nest validly.
 */
export function RichDescription({ value, className }: { value: string; className?: string }) {
  return <div className={className} dangerouslySetInnerHTML={{ __html: sanitizeHtml(value) }} />;
}
