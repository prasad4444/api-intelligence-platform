# API Intelligence Platform — PIN Reset + Chromium: Steps to Follow

Repo: `prasad4444/api-intelligence-platform` (Spring Boot 3 / Java 17). Branch: `feat/pin-password-reset`.

## Where things stand

- The branch is built on disk (20 files) but **NOT pushed** — the push approval card timed out untapped, and the remote branch does not exist yet. Retrying needs you present to tap the card.
- **Nothing is compiled or tested.** There is no Java/Maven in this environment, so `mvn verify` (including the 80% backend coverage gate) must run before merging.
- **Nothing is merged.** Do not merge without an explicit go-ahead.

## What was built in the branch

1. **Email on users** — Flyway `V6__password_reset.sql` (in both `db/migration` and `db/sqlite`). Adds nullable `platform_users.email` (unique index; multiple NULLs allowed), nullable `password_updated_at`, and a `password_reset_pins` table (id, user_id, pin_hash, expires_at, attempts, used, created_at). `PlatformUserService` gained email-aware create/update (old signatures kept); `UserController` POST/PUT pass email through. Bootstrap users keep NULL email.
2. **Reset endpoints + PIN** — New `PasswordResetService` + `PasswordResetController`. `POST /api/auth/forgot-password` and `POST /api/auth/reset-password`, both public (CSRF still applies). Forgot takes username or email and always answers HTTP 200 with the same generic message — unknown account, disabled account, no email, Graph unconfigured, and mail failure all look identical. PIN: 6-digit SecureRandom, stored ONLY as a BCrypt hash, 10-minute expiry, 5 attempts then invalidated, single use, new request invalidates prior PINs, 60-second resend cooldown. Reset enforces 10+ character passwords, consumes the PIN, stamps `password_updated_at`. In-memory rate limits, no new dependencies: forgot 5/hr per identifier + 20/hr per IP; reset 10/hr per identifier + 30/hr per IP (429).
3. **Mail via personal Outlook / Graph** — New `OutlookGraphMailService`. No new dependency (Java HttpClient + Jackson). Refresh-token grant to `login.microsoftonline.com/common/oauth2/v2.0/token` (scope `Mail.Send offline_access`), then `POST graph.microsoft.com/v1.0/me/sendMail`. A rotated refresh token is persisted in the Vault; env `OUTLOOK_REFRESH_TOKEN` is only the bootstrap value. Sends plain-text PIN + expiry, no links. **No SMTP anywhere.** The `NotifyService` outbox was deliberately not used: its only email path needs `JavaMailSender`/`spring.mail.host`, and a time-sensitive single-use PIN must not sit in a retryable outbox. No credentials in code — env names only.
4. **Frontend** — `Login` in `App.tsx` only: "Forgot password?" link → forgot form (username/email, always shows the generic "sent" message) → reset form (6-digit numeric PIN, new + confirm password with client-side checks, "Resend PIN", "Back to sign in"). Uses the existing `post()`/`request()` CSRF pattern.
5. **Session revocation (lazy, with a stated gap)** — New `PasswordChangeSessionFilter` compares session creation time with `password_updated_at` on each authenticated request; a pre-change session is invalidated with 401. Admin password changes bump the stamp too. **Gap: revocation is enforced on the session's next request, not eagerly — sessions cannot be enumerated or force-destroyed, because the codebase has no Spring Session / SessionRegistry / session store.** A stolen pre-reset session cookie is dead the moment it is next used, but there is no way to kill it server-side without a request. Eager revocation needs a session store — a follow-up job.
6. **Chromium inside the company** — Diagnosis (ranked, none confirmed — no error text was supplied): (1) Playwright Chromium was never downloaded, corporate proxy/firewall blocks the CDN; (2) headed mode with no display — Studio always launches headed; (3) no way to use the company's installed Chrome — no knob existed; (4) missing Linux OS libraries; (5) Chromium sandbox blocked by company policy. Fix (small, config-only, defaults unchanged): new `BrowserLaunchSettings` — `platform.browser.executable-path` (wins over channel), `channel` (e.g. `chrome`), `args` (comma-separated, e.g. `--no-sandbox`, opt-in only), `headless` (blank = caller default). Both launch sites apply the settings and wrap launch failures in an error naming the likely cause and the setting to change. README + `docs/CONNECTION_STUDIO.md` gained a "Chromium inside a company network" section.
7. **`application.yml`** — Added under `platform:`: `outlook:` (`client-id`, `client-secret`, `refresh-token` from `OUTLOOK_CLIENT_ID` / `OUTLOOK_CLIENT_SECRET` / `OUTLOOK_REFRESH_TOKEN`) and `browser:` (`executable-path`, `channel`, `args`, `headless` from `BROWSER_EXECUTABLE_PATH` / `BROWSER_CHANNEL` / `BROWSER_ARGS` / `BROWSER_HEADLESS`).
8. **Tests added (all unrun)** — `MigrationV6Test`, `PasswordResetServiceTest` (8 tests), `OutlookGraphMailServiceTest` (WireMock).

## Steps to follow, in order

1. **Retry the push — with you present to tap the approval card.** Command:
   `/opt/hatch/bin/github push-files --owner prasad4444 --repo api-intelligence-platform --branch feat/pin-password-reset --message "PIN password reset via personal Outlook + Chromium launch fix" --source-dir ~/workspace/api-intel-work/pin-reset/ --paths-file /tmp/pin-reset-paths.txt`
2. **Create the PR** from `~/workspace/api-intel-work/pin-reset-pr-body.md` — head `feat/pin-password-reset`, base `main`. Title: "PIN password reset via personal Outlook + Chromium launch fix".
3. **Run `mvn verify` before merging.** Do not merge until it passes, including the 80% backend coverage gate.
4. **Entra app registration** for personal Microsoft accounts + one-time consent to obtain the refresh token, then set `OUTLOOK_CLIENT_ID`, `OUTLOOK_CLIENT_SECRET`, `OUTLOOK_REFRESH_TOKEN`.
5. **Set an email on each user** via the admin API (`PUT /api/users/{id}`) — users without an email cannot receive a PIN. (The Admin UI has no email field yet.)
6. **Chromium inside the company:** capture the exact launch error text, which flow fails, and the install-command output to confirm the diagnosis, then use `BROWSER_EXECUTABLE_PATH` / `BROWSER_CHANNEL` / `BROWSER_HEADLESS` / `BROWSER_ARGS` as needed.
7. **Do not merge** without an explicit go-ahead.

## Known gaps and risks to check on first run

- H2 acceptance of `used=0/1` literals on the generic V6 `BOOLEAN` column (follows the existing `enabled=1` practice, proven only on SQLite until run).
- The session filter adds one extra SELECT per authenticated request (intended trade-off).
- Frontend checked by diff-scope only, not `tsc`/`vitest`.
- No test for launch-settings parsing (suggested follow-up: `BrowserLaunchSettingsTest`).
- Session revocation is lazy only (see point 5 above).
