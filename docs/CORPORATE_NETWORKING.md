# Corporate Networking (§16, F-16-01)

> Status: Phase 1. The diagnostics endpoint and page report checkable
> state. They observe the network; they never change it.

## The problem this replaces

Inside a company network, the platform used to fail with a paragraph of
hints: "Chromium failed to launch — maybe the proxy, maybe the CA, maybe
the download is blocked." The confirmed failure mode is Playwright's
Chromium 131 download failing on every mirror with
`SELF_SIGNED_CERT_IN_CHAIN` (corporate TLS interception). Hints do not say
which of those causes applies. Diagnostics do.

## Endpoint and page

- `GET /api/diagnostics/network` (authenticated, read-only) returns a
  report: `{generatedAt, summary: {ok, warning, error}, checks: [...]}`.
- The **Network Diagnostics** page (sidebar, after Connection Health)
  renders the same report, plus the active policy modes from
  `GET /api/policy/modes`.

Each check has `{id, label, status, detail, remediation}` where `status`
is `ok`, `warning`, or `error`. `warning` means "not configured / not
found, but the platform can still run" (e.g. no proxy set on a direct
network); `error` means "this is blocking something".

## The checks

| Check | What it reports | Remediation points at |
|---|---|---|
| `installed-browser` | Whether an installed Chrome/Edge/Chromium binary is resolvable: `BROWSER_EXECUTABLE_PATH` if set (must exist and be executable), otherwise the configured `BROWSER_CHANNEL`, otherwise PATH plus well-known install locations. | `BROWSER_EXECUTABLE_PATH` or `BROWSER_CHANNEL=chrome` / `msedge`; install Chrome. |
| `proxy-env` | Which proxy variables are set — names only, never values (proxy URLs can embed credentials): `HTTP_PROXY`, `HTTPS_PROXY`, `NO_PROXY`, plus JVM `http(s).proxyHost`. | Set `HTTPS_PROXY` / `HTTP_PROXY` (or the JVM properties) when behind a corporate proxy. |
| `corporate-ca` | Whether `NODE_EXTRA_CA_CERTS` points at an existing file, and which truststore the JVM uses. | Set `NODE_EXTRA_CA_CERTS` to the corporate CA bundle and restart. |
| `playwright-download` | Whether a `chromium-*` directory exists in the Playwright cache (`PLAYWRIGHT_BROWSERS_PATH` or `~/.cache/ms-playwright`). | Prefer installed Chrome over downloading Chromium; if a download is really needed, run it with `HTTPS_PROXY` set. |
| `reachability-api.atlassian.com`, `reachability-api.github.com`, `reachability-graph.microsoft.com` | Per host: DNS, then TCP :443, then TLS handshake, then one HTTPS GET. The first failing stage is reported; any HTTP status (including 401/404) proves reachability. | Stage-specific: DNS/VPN, firewall/proxy allowlist, corporate CA trust, proxy allowlist. |

Reachability probes run in parallel with a 15-second cap per host, so a
dead host cannot stall the page.

## Hard lines (what diagnostics never do)

- **Never disable TLS verification.** The TLS handshake uses the JVM
  default trust material. A failed handshake is reported with the CA
  remediation, not worked around.
- **Never bypass a proxy or firewall.** Probes go through the configured
  environment like any other call; a blocked host is reported, not routed
  around.
- **Never download a browser.** The Playwright check only lists the cache.
- **Never weaken SSRF protections.** Diagnostics do not touch
  `NetworkGuard` / `ApprovedHosts`, and the probed hosts are a fixed list
  — the endpoint takes no host parameter.
- **Never leak secrets.** Proxy values, CA contents, and credentials are
  never included in the report; only variable names and set/not-set.

## Reading a typical corporate-network report

- `installed-browser: error` + `playwright-download: warning` — the
  machine has no browser the platform can launch. Fix: install Chrome or
  set `BROWSER_EXECUTABLE_PATH` / `BROWSER_CHANNEL=chrome`. This is the
  normal fix for the Chromium-download failure, not re-running the
  download.
- `reachability-*: error at tls` + `corporate-ca: warning` — TLS
  interception with an untrusted corporate CA. Fix: set
  `NODE_EXTRA_CA_CERTS` to the corporate CA bundle and restart, then
  re-run diagnostics and confirm the TLS stage turns green.
- `reachability-*: error at dns` — DNS/VPN: the host does not resolve at
  all. Fix DNS / VPN before touching proxy or CA settings.
- `reachability-*: error at tcp` — the firewall/proxy blocks the
  connection. Fix: proxy configuration or an allowlist request for the
  host.
- Everything green except `proxy-env: warning` — the network is direct;
  no proxy is needed. No action required.

## Verification

- `NetworkDiagnosticsServiceTest` — every check with a fake probe and a
  fake environment (no socket opened, no real machine state leaked in):
  browser found/missing, proxy present/absent with values never shown, CA
  present/absent, Playwright cache present/absent, per-stage reachability
  failures with the right remediation.
- Frontend `network-diagnostics.test.tsx` — summary counts, per-check
  cards, policy-mode section, refresh, error state.

Backend tests are not runnable in this environment (no Java/Maven here);
`mvn verify` on the user's machine is required before merge. The live
diagnostics run itself happens on the user's machine, where the corporate
network actually exists — no live verification is claimed from this
environment.
