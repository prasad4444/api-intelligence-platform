# ADR-02: Devin API version — pin v1

- **Status:** Accepted (Phase 1, session-management chunk)
- **Date:** 2026-12-02
- **Deciders:** Phase 1 coordinator (D12)
- **Related:** audit defect D12, `chat/DevinAdapter.java`,
  `src/main/resources/internal-ai-templates/devin.json`,
  `docs/INTEGRATIONS.md` (Devin section)

## Context

The Devin adapter implements the **v1** API (`POST /v1/sessions`,
follow-up `POST /v1/sessions/{id}/message`, poll
`GET /v1/session/{id}`), while `docs/INTEGRATIONS.md` documented the
**v3** API (`/v3/organizations/{org}/sessions`) and stated that legacy
v1 keys/endpoints are not interchangeable with v3. One of the two was
stale; a Devin v3 account fails against the v1 adapter, and a v1
account fails against v3 paths. The chunk-4 internal-AI templates pin
v1 as implemented and record the drift as a decision owned by the
coordinator.

## Decision

**Pin v1: align the docs (and the template notes) to the v1 adapter.
Do not rewrite the adapter to v3 in this chunk.**

## Rationale

1. **The v1 adapter is implemented and fixture-tested.** It starts
   sessions, keeps the session id in `provider_state`, polls to a
   terminal state, and streams Devin messages as chat deltas. Nothing
   about it is known-broken; only the doc disagreed with it.
2. **A v3 rewrite cannot be verified here.** v3 changes the paths
   (org-scoped), the create payload (`max_acu_limit`, `title`), and
   the auth contract, and v1 keys are not interchangeable with v3. No
   live Devin v3 tenant is available in this environment, and the
   project's own rule forbids shipping unverified provider code as if
   it worked. Rewriting the adapter without a live v3 account would
   replace a working v1 adapter with an unproven v3 one.
3. **The doc was the cheaper side to fix.** The v3 recipe in
   `INTEGRATIONS.md` was never exercised against the adapter — it was
   a recipe, not a record of working behaviour. Aligning it to v1
   makes the docs describe what the platform actually does.

## Consequences

- `docs/INTEGRATIONS.md` (Devin section) now documents v1 paths and
  payloads, and says plainly that a Devin v3 account will fail
  against the v1 adapter.
- `internal-ai-templates/devin.json` records the decision (template
  version 1.1.0) instead of the open drift note.
- A Devin v3 account remains unsupported until the v3 follow-up.

## Follow-up (not this chunk)

Migrate the adapter to v3 when a live Devin v3 account is available to
verify against: change `DevinAdapter` paths/payload, the template's
connection block, and this ADR's status together (never edit the paths
in one place only), bump the template version, and record the live
verification with tenant/date/evidence. If Devin deprecates v1, that
follow-up becomes blocking instead of optional.
