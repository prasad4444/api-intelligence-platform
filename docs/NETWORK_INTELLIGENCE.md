# Network intelligence — capture sanitization

How the platform records network traffic (Connection Studio pairing,
headless discovery, HAR import) without ever persisting a live secret.
This is the Phase 1 (P1-1) fix for audit defects D2, D4, D10 and D18.

## The rule

**No raw session cookie, password, MFA/OTP code, authorization token, or
API key is ever stored in SQLite, returned to the UI, or printed to a
log.** Bodies and cookies needed for replay live encrypted in the vault
under a reference; everything stored or shown is scrubbed.

## The one shared sanitizer

`com.apiintel.security.CaptureSanitizer` is the single source of truth.
Every capture path funnels through it, so a secret cannot leak through
one path while another path scrubs it:

| Capture path | Where the sanitizer runs |
|---|---|
| Studio browser (`PlaywrightBrowserLauncher`) | Response handler: `sanitizeCaptureInPlace` — drops sensitive headers, scrubs URL query + response preview |
| Headless discovery (`PlaywrightCaptureTransport`) | Response handler: same in-place scrub |
| Studio persistence (`StudioService.onCapture`) | `storeCapture` — vaults raw body/cookie, stores only `bodyRef`/`cookieRef` + scrubbed preview |
| Discovery persistence (`DiscoveryService.start`) | `storeCapture` — same boundary |
| HAR import (`HarImport.sanitize`) | Query strings, form-encoded bodies, response previews scrubbed (D10) |
| Inference (`ConnectorInference.infer`) | `scrubInferred` — credential-shaped fields dropped from the inferred template/steps |
| Validate (`StudioService.validate`) | `findTemplateSecrets` — rejects credential-bearing configs **before** anything is saved (D4) |
| Saved-request reads (`DiscoveryService.getSaved` / `listSaved`, `StudioService.get`) | `redactStoredRecord` — read-side redaction; `getSaved` also heals pre-fix rows (D18) |
| CLI (`DiscoveryCommand`) | `storeCapture` (no vault) + `sanitizeAction` before stdout |

The rules themselves are reused from `HarImport`: the header drop list
and the `SECRET_FIELD` pattern are defined once in `CaptureSanitizer`
and `HarImport` delegates to them. `AiChat.checkTemplate` (the old
request-time guard) now delegates to the same name/value checks, as
defence in depth behind the pre-save gate.

## What counts as a secret

- **Headers:** `cookie`, `authorization`, `set-cookie`,
  `proxy-authorization`, `x-api-key`, `x-auth-token`, `x-access-token`,
  plus `sec-*` / `proxy-*` prefixes — dropped entirely. CSRF headers
  (`x-csrf-token`, `x-xsrf-token`, …) are the exception: the **name** is
  kept (inference needs it to detect browser-backed replay) and only the
  value is replaced with `REDACTED`.
- **Fields** whose name matches `SECRET_FIELD`
  (`password|passwd|secret|token|api[_-]?key|credential|session|otp|code|signature`,
  substring match) — dropped from JSON and form-encoded bodies.
- **Values that look like live secrets**, whatever the field is called:
  `Bearer`/`Basic` material, JWTs, known token prefixes (`sk-`,
  `ghp_`, `github_pat_`, `xox…`, …), embedded URL userinfo
  (`https://user:pass@host`), and long opaque base64/hex strings
  (≥ 32 chars, letters + digits, no spaces). This catches `authToken`,
  `sid`, and similar names the old exact-name check missed.
- **Query strings:** secret-named parameters and secret-looking values
  are replaced with `name=REDACTED`, keeping the parameter present so
  inference still sees the request shape.
- **Response previews:** JSON previews are scrubbed structurally (same
  rules as bodies); other text has Bearer/JWT/`key=value` secrets
  masked.

`{{...}}` placeholders (`{{prompt}}`, `{{conversationId}}`,
`{{vault:...}}`) are never treated as secrets. UUIDs and ordinary prose
are not flagged.

## Stored capture shape

A stored capture in a `discovery-sessions` row looks like this:

```json
{
  "method": "POST",
  "url": "https://app.example.com/api/chat?access_token=REDACTED&next=2",
  "headers": { "content-type": "application/json", "x-csrf-token": "REDACTED" },
  "bodyRef": "capture-body-3f2a…",
  "bodyStored": true,
  "bodyPreview": "{\"message\":\"hello\"}",
  "cookieRef": "capture-cookie-9c1b…",
  "hasCookies": true,
  "status": 200,
  "sanitized": true,
  "removed": { "headers": ["authorization"], "bodyFields": ["/password"], "queryParams": ["access_token"] }
}
```

- `bodyRef` / `cookieRef` are vault secret names
  (`capture-body-<uuid>`, `capture-cookie-<uuid>`), scoped to
  owner + connection. The names keep the `capture-body-` /
  `capture-cookie-` prefixes so `ReplayService` keeps finding them
  with its existing prefix scan; the D3 chunk will teach replay to
  address them by reference instead.
- The vaulted body is the **faithful original** (unscrubbed) — replay
  needs the exact request. The row holds only the scrubbed preview.
- `sensitiveBody` and `cookieHeader` never appear in a stored row.
  `removed` lists **names only**, never values.

`saveSelected` copies `bodyRef`/`cookieRef` onto the saved
`captured-requests` record (older session rows that still carry
`sensitiveBody`/`cookieHeader` are vaulted there, as before).

## Inferred templates (D4)

Inference scrubs its output before returning it: credential-named
fields and secret-looking values are dropped from `aiRequestTemplate`
and every `steps[].template`; what was removed is listed under
`sanitized.removedFields` (paths only) with a count, plus a note, so
the review step shows what was taken out. Credentials belong in the
connection credential / vault session, not the template.

`validate()` additionally rejects any config that still contains
credential material — secret-named fields, secret-looking values, or
secret query parameters in `chatPath`/step paths — **before** saving
anything. Previously the only guard (`AiChat.checkTemplate`) ran
inside `testAi`/chat, after the template was already stored, and only
matched exact credential field names; a rejected validation left the
template stored. That ordering is fixed: a rejected template is never
persisted.

## HAR import (D10)

`HarImport.sanitize` now also scrubs:

- URL query strings (`?access_token=…` → `access_token=REDACTED`),
  reported under `removed.queryParams`;
- form-encoded (`application/x-www-form-urlencoded`) bodies, pair by
  pair — secret-named or secret-valued pairs are dropped, the rest
  kept;
- `responsePreview` (up to 8 KB), structurally for JSON and by token
  patterns otherwise, reported under `removed.responseFields`.

The `removed` report is additive: existing `entries`, `headers` and
`bodyFields` keys are unchanged.

## Reads (D18) and legacy rows

`DiscoveryService.getSaved` and `listSaved`, and
`StudioService.get` / `listForConnection`, return redacted views:
`sensitiveBody`, `cookieHeader` and `setCookie` are stripped, headers /
URLs / previews are scrubbed, vault references are kept (a reference
is not a secret). `getSaved` additionally **heals** a pre-fix row on
read: if it still holds `sensitiveBody`/`cookieHeader`, the values are
moved into the vault under the usual `capture-*` names, the row is
re-saved with only the references, and the redacted view is returned.
A vault failure during healing never fails the read.

Rows written before this change still contain raw values on disk until
they are healed (via `getSaved` / `saveSelected`) or re-recorded.
They are never served raw: every read path redacts them first.

## What the sanitizer cannot see (known limits)

- A secret split across fields, hidden inside an encrypted or opaque
  blob, or a short numeric OTP under an innocuous field name cannot be
  recognised syntactically and is not scrubbed — except that a field
  named exactly `code` / `pin` / `otp` is always treated as
  credential-named.
- Query-token authentication is not replayed: the token is scrubbed
  from the stored URL and replay re-derives auth from the vault
  credential/session. Providers that authenticate only via a query
  token need the credential stored as the connection credential (the
  D3 chunk may add a `queryRef` for replay fidelity).
- The recorder script (`RecorderScript`) already never transmits
  values for password / OTP / token-named inputs — only that an
  interaction happened. That behaviour is unchanged.
- `DiscoveryCommand` in standalone mode has no owner/connection to
  scope vault secrets to, so secret values are dropped (not vaulted)
  before printing.

## Tests

- `CaptureSanitizerTest` — pure unit tests: headers, URLs, value
  shapes, JSON/form bodies, free-text scrubbing, template scrubbing
  and the pre-save gate, plus the broadened `AiChat` template check.
- `HarImportTest` — HAR with secrets in the query string, a
  form-encoded body and the response preview.
- `CaptureRedactionTest` — service-level (H2 + WireMock + fake
  launcher): discovery start stores no secrets and vaults the
  originals under their refs; `saveSelected` copies refs;
  `getSaved`/`listSaved` redact and `getSaved` heals legacy rows;
  studio capture + inference stay clean; `validate()` rejects a
  secret template before saving.
