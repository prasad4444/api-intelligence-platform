# Browser Connector Studio

Browser-backed connectors: installed Chrome / Edge, compatibility
diagnostics, UI operations, replay, drift and rollback, and concurrency
bounds. See also `docs/INTERNAL_AI_CONNECTORS.md` (Friday.ai pairing
wizard) and `docs/DEVELOPER_FLOW.md`.

## Installed browsers — Chrome and Edge

The platform never downloads a browser on its own when a compatible
installed browser is available. Browser choice is one setting:

| Setting | Values | Default |
| --- | --- | --- |
| `BROWSER_CHANNEL` | `chrome`, `msedge`, `chromium` | `chrome` |
| `BROWSER_EXECUTABLE_PATH` | absolute path to the browser binary | — |
| `BROWSER_HEADLESS` | `true` / `false` | `true` |

- `BROWSER_CHANNEL=msedge` uses the installed Microsoft Edge
  (`msedge.exe` on Windows, `/Applications/Microsoft Edge.app` on macOS,
  `microsoft-edge` on Linux). `edge` is accepted as an alias for `msedge`.
- When `BROWSER_EXECUTABLE_PATH` is set, the launcher verifies the file
  exists and is executable at startup and never attempts a download.
- When it is not set, the launcher discovers installed browsers at the
  usual install paths (`BrowserChannel.discover()`) and reports what it
  found at `GET /api/studio/browser/diagnostics`.
- Chromium is downloaded only when no installed browser is configured
  and `BROWSER_DOWNLOAD` is not `false`. Inside a company network that
  intercepts TLS, the download fails with a self-signed-certificate
  error — the fix is to point at the installed browser, never to disable
  TLS verification. TLS verification is never disabled anywhere in this
  platform.

## Compatibility diagnostics (§10)

`GET /api/studio/browser/diagnostics` reports the configured channel,
the discovered installed browsers, the configured-executable check,
the display check, and the policy mode — without launching a browser.
`POST /api/studio/browser/diagnose` classifies a pasted launch-failure
message. Both are surfaced in Connection Studio under "Browser
diagnostics".

| Code | Meaning | Remediation |
| --- | --- | --- |
| `NOT_INSTALLED` | No browser binary found at the configured path or any well-known path | Install Chrome or Edge, or set `BROWSER_EXECUTABLE_PATH` |
| `EXECUTABLE_UNAVAILABLE` | Configured path exists but is not an executable file | Fix the path or the file permissions |
| `DRIVER_INIT_FAILURE` | The browser driver could not start | Check the driver version matches the browser; retry |
| `VERSION_INCOMPATIBILITY` | Browser version is outside the supported range | Upgrade (or pin) the browser |
| `CORPORATE_CERTIFICATE` | Corporate TLS interception (`SELF_SIGNED_CERT_IN_CHAIN`) | Add the corporate root CA to the browser's certificate store; never disable TLS verification |
| `CORPORATE_PROXY` | A download or connection failed through the corporate proxy | Set the proxy env vars (`HTTP_PROXY` / `HTTPS_PROXY` / `NO_PROXY`) or use the installed browser |
| `AUTOMATION_DISABLED_BY_POLICY` | Policy mode `NO_BROWSER_AUTOMATION` forbids browser automation | Switch the policy mode, or use a non-browser connector |
| `MISSING_GRAPHICAL_DESKTOP` | A headed browser was requested with no display | Run headless (`BROWSER_HEADLESS=true`) or start an X/Wayland session |
| `PROCESS_FAILURE` | The browser process exited unexpectedly | Check free memory/disk, retry; check the process log |
| `UNKNOWN` | Unrecognised failure | Paste the full error into the diagnose box |

## Recording

Captures are sanitized before storage (`CaptureSanitizer`): secrets in
headers, bodies and cookies are redacted and replaced with a reference.
Raw session material is never persisted. The recorder opens the
provider in a controlled browser window; at most 200 captures are kept
per recording window, one app at a time.

## Replay (D3 / D11 / D6)

- **D3 — exact addressing.** A saved capture stores `bodyRef` and
  `cookieRef`; replay loads the body and cookies from those exact vault
  references instead of scanning the connection's vault entries by
  prefix. Captures made before refs existed still replay through the
  legacy prefix scan, but only as a fallback.
- **D11 — cookies.** `Set-Cookie` responses are parsed with path,
  domain, expiry (`Expires` / `Max-Age`) and deduped by
  (name, domain, path), newest wins. Expired cookies are dropped,
  `Max-Age=0` deletes the stored cookie, and the response's own
  path/domain are preserved on the stored cookie.
- **D6 — browser replay.** A browser-backed replay navigates the replay
  page to the connection's `baseUrl` first, then fetches the chat path
  resolved against that base URL — a relative `chatPath` no longer
  fetches against the wrong origin.

## Concurrency bounds (D8)

| Bound | Default | Setting |
| --- | --- | --- |
| Studio sessions per user | 2 | `BROWSER_MAX_STUDIO_SESSIONS_PER_USER` |
| Discovery sessions per user | 2 | `BROWSER_MAX_DISCOVERY_SESSIONS_PER_USER` |
| Browsers total | 4 | `BROWSER_MAX_BROWSERS` |
| Browsers per user | 2 | `BROWSER_MAX_BROWSERS_PER_USER` |
| Studio idle timeout | 30 min | `BROWSER_STUDIO_IDLE_MINUTES` |

Exceeding a bound returns HTTP 429 with a remedy. Studio sessions
idle past the bound are reaped to `CANCELLED` (`idle-timeout`) when the
next session starts. A second concurrent chat send in the same
conversation is rejected with HTTP 409 — the first stream is never
orphaned. Counters are in-memory per process; a restart drops them,
which is the safe direction because no browser survives a restart.

## Browser UI operations (§12)

Declarative steps for driving a connector's web UI beyond replay, stored
as `browser-ui-operations` records and executed headless with the
connection's persistent browser profile:

- Kinds: `navigate`, `wait`, `locate`, `enter`, `click`, `waitFor`,
  `extract`, `download`, `requestUserInteraction`.
- Selectors must be stable (`role=`, `label=`, `text=`,
  `[data-testid=]`, `#id`); XPath and arbitrary page scripts are
  rejected at save time.
- Values entered into fields must be `{{placeholder}}` references or
  non-secret literals — a value that looks like a secret is rejected.
  Entered values are never persisted: the run record keeps only a value
  length.
- Dry runs skip every mutating step and report what would have happened.
- Runs can be cancelled; a run that reaches `requestUserInteraction`
  pauses as `WAITING_FOR_USER` and cannot resume — start a new run
  after completing the step in the browser.
- Execution history keeps per-step status, extracted text previews
  (≤ 500 chars, scrubbed), and scrubbed URLs. Screenshots are not
  captured yet (`screenshotRef` is reserved for a follow-up that adds a
  redaction pass first).

## Drift and rollback (D5 / D7)

- **D5 — schemaHash.** The hash is the shape hash of a sample response
  (field names and types only — values never enter the digest). The UI
  sends the sample when saving a version; otherwise the server computes
  it from the version's `lastProbeResponse`. The schema document itself
  is never hashed. The source is recorded as `schemaHashSource`
  (`sample` / `probe` / `explicit` / `none`).
- Drift is detected when a live response's shape hash differs from the
  active version's; both hashes are kept on the connection
  (`driftExpectedHash` / `driftActualHash`) and the connection health
  drops to `DEGRADED`. Acknowledge drift from the versions panel
  (`POST /connectors/{connectionId}/drift/acknowledge`).
- **D7 — rollback.** Any `SUPERSEDED` version can be re-activated in
  one click from the versions panel; the current `ACTIVE` version is
  superseded in its place and the re-activation is audited in V7
  (`connector:activate`, "Re-activated SUPERSEDED … (rollback)").
