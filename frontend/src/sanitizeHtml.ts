// Small allowlist HTML sanitizer for contract-provided descriptions.
//
// OpenAPI descriptions are author-controlled text, but they come from uploaded
// contracts, so they must never be injected into the page unsanitized. This
// parses the value with DOMParser and keeps only a small set of harmless
// formatting tags; everything else is either dropped entirely (active content)
// or unwrapped (unknown but inert tags keep their text). No new dependency.
const ALLOWED_TAGS = new Set([
  "table",
  "thead",
  "tbody",
  "tfoot",
  "tr",
  "th",
  "td",
  "p",
  "br",
  "strong",
  "b",
  "em",
  "i",
  "code",
  "pre",
  "a",
  "ul",
  "ol",
  "li",
  "span",
  "div",
  "h1",
  "h2",
  "h3",
  "h4",
  "h5",
  "h6",
]);

// Tags whose whole subtree is removed, not unwrapped: active content and
// anything that can load external resources or submit data.
const DROP_TAGS = new Set([
  "script",
  "style",
  "iframe",
  "object",
  "embed",
  "form",
  "link",
  "meta",
  "base",
  "title",
  "svg",
  "math",
  "video",
  "audio",
  "input",
  "button",
  "select",
  "textarea",
  "noscript",
  "template",
  "canvas",
  "map",
  "area",
  "frame",
  "frameset",
]);

// Attributes kept per tag. Nothing else survives — in particular no on*
// event handlers and no style attribute.
const ALLOWED_ATTRS: Record<string, Set<string>> = {
  a: new Set(["href", "title"]),
  td: new Set(["colspan", "rowspan"]),
  th: new Set(["colspan", "rowspan"]),
};

function safeHref(value: string): boolean {
  const href = value.trim();
  if (!href) return false;
  // Allow http(s), mailto, and fragment/relative links. Reject any other
  // scheme (javascript:, data:, vbscript:, ...) outright.
  const scheme = href.match(/^([a-z][a-z0-9+.-]*):/i);
  if (!scheme) return true;
  return ["http", "https", "mailto"].includes(scheme[1].toLowerCase());
}

function clean(node: Node): void {
  for (const child of Array.from(node.childNodes)) {
    if (child.nodeType === Node.COMMENT_NODE) {
      node.removeChild(child);
      continue;
    }
    if (child.nodeType === Node.TEXT_NODE) continue;
    if (child.nodeType !== Node.ELEMENT_NODE) {
      node.removeChild(child);
      continue;
    }
    const el = child as Element;
    const tag = el.tagName.toLowerCase();
    // Clean descendants first so unwrapping a disallowed tag can never
    // smuggle an unvisited dangerous node into the tree.
    clean(el);
    if (DROP_TAGS.has(tag)) {
      node.removeChild(child);
      continue;
    }
    if (!ALLOWED_TAGS.has(tag)) {
      while (el.firstChild) node.insertBefore(el.firstChild, child);
      node.removeChild(child);
      continue;
    }
    const allowed = ALLOWED_ATTRS[tag] ?? new Set<string>();
    for (const attr of Array.from(el.attributes)) {
      const name = attr.name.toLowerCase();
      if (!allowed.has(name)) {
        el.removeAttribute(attr.name);
        continue;
      }
      if (name === "href" && !safeHref(attr.value)) el.removeAttribute("href");
    }
  }
}

/** Returns sanitized HTML safe to render with dangerouslySetInnerHTML. Plain text passes through unchanged (as escaped text). */
export function sanitizeHtml(value: string): string {
  if (!value) return "";
  const doc = new DOMParser().parseFromString(value, "text/html");
  clean(doc.body);
  return doc.body.innerHTML;
}
