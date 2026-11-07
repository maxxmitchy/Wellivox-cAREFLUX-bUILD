# Pharmacy Promotion Publishing Contract

**Status:** Architecture contract; runtime implementation and staging verification pending  
**Repositories:** `Wellivox-cAREFLUX-BUILD` (pharmacist Android) and `careflux-consumer` (trusted API and customer web)  
**Source of truth:** Existing Firebase project, with trusted server-side writes and customer-safe API reads.

## Product rule

A pharmacy may submit no more than **three product-promotion banners per pharmacy-local calendar day**. The limit is shared across every branch, pharmacist account and device belonging to that pharmacy. It is not a per-branch or per-user allowance.

The server determines the pharmacy identity from the authenticated pharmacist's authorised branch membership. A client must never choose or override the pharmacy identity used for quota accounting. The server determines the calendar day using a verified pharmacy timezone; missing or invalid timezone configuration must fail closed to an explicitly configured platform default, not the device clock.

A submission consumes one daily slot while it is pending review or approved/scheduled/live. A rejected submission releases its slot exactly once. Duplicate retries with the same idempotency key return the original submission and do not consume another slot. Editing an existing submission does not create a new slot unless the change is classified by policy as a new campaign submission.

## Domain and lifecycle

Recommended collection: `pharmacy_promotions`.

Each record has a server-generated ID and schema version, pharmacy ID, owning branch ID, submitting UID, canonical product ID, optional offer/price snapshot, customer-facing copy, Storage object path, image metadata, internal destination, requested start/end timestamps, server-derived local submission date, status, review metadata, audit timestamps and idempotency key hash.

Allowed lifecycle:

- `pending_review`: accepted by the API, not visible to customers.
- `approved`: approved by an authorised system administrator, awaiting its start time if scheduled.
- `rejected`: rejected with a mandatory reason; quota slot released once.
- `paused`: temporarily withheld by an authorised administrator.
- `expired`: end time has passed; never returned by the customer feed.

The public API derives effective visibility from approval, start/end time, pharmacy and branch eligibility, product eligibility, image validity and any applicable advertising restrictions. A client-provided status is never authoritative.

## Submission and quota transaction

The trusted API verifies a Firebase ID token, recent authentication where required, active registered pharmacist status, approved branch membership, pharmacy ownership and submission permission.

In one Firestore transaction, the API:
1. Reads the authoritative pharmacist, branch and pharmacy records.
2. Derives the pharmacy-local date and a stable quota document ID.
3. Reads the quota document and the target product/offer eligibility records.
4. Checks the idempotency record.
5. Rejects if three unreleased slots are already occupied.
6. Creates the pending promotion, increments the quota counter, and writes an immutable audit/outbox event.

All transaction reads occur before writes. The quota document is the contention point that makes concurrent submissions from multiple branches/devices safe. Use a bounded retry policy and return a clear daily-limit response. Do not perform client-side read-then-write quota checks.

The quota document stores pharmacy ID, local date, timezone used, occupied count, schema version and update timestamp. A reconciliation job must be able to recompute it from promotion records and audit events. Rejection decrements the count only when a transaction proves the promotion was pending/approved and the slot has not already been released.

## Image storage and validation

Banner bytes belong in Firebase Storage, not Firestore. The Android app obtains a constrained upload authorization or uploads to a deterministic pharmacy-scoped path under Storage rules. The API verifies object ownership/path, content type, byte size, dimensions, and safe image decoding before accepting the submission. Do not trust the filename, MIME type or download URL supplied by the client.

The customer API returns only a validated HTTPS image URL and allowlisted customer-facing fields. Never expose Storage object paths, staff UIDs, internal branch identifiers, quota records or review notes.

## Admin review

Only a verified system administrator may approve, reject or pause a promotion. The server rechecks the admin authority for every transition. Approval/rejection is an atomic state transition with reviewer UID, timestamp, reason and immutable audit event. A pharmacy cannot approve its own submission, modify review fields, or write a customer-visible status directly.

Admin review UI belongs in the Android System Administrator control room. Pharmacy submission UI belongs in the branch pharmacy workspace and must show daily quota usage and the review status of each submission.

## Customer feed

The existing `GET /api/customer/v1/marketplace/promotions` endpoint remains the only customer-facing promotion source. It must return approved and currently eligible pharmacy promotions only, alongside any separately approved platform campaigns. It must not return pending, rejected, paused, expired, demo, prescription-only or otherwise restricted product promotions.

The response remains a strict allowlisted DTO and is cached only for a short bounded period. Approval, pause, rejection and expiry must invalidate or age out cached results within the documented freshness SLA. The web client carousel must not treat a local fixture or a client-side status field as evidence of approval.

## Security and operational boundaries

- Firestore client rules deny direct client creation of quota records and deny client writes to approval, status, reviewer, quota and audit fields.
- API authorization checks tenant membership on every request; possession of a branch ID is not authorization.
- All state changes are idempotent, versioned and audited.
- Daily limits are enforced transactionally, not in Compose UI or React.
- Use indexes and bounded query limits; never scan every promotion to calculate a quota during submission.
- Apply rate limits per authenticated UID and pharmacy in addition to IP limits.
- Do not expose admin review endpoints under customer authentication.
- Keep production publishing disabled until Storage rules, Firestore rules, API authorization and cross-device quota tests are deployed and verified.

## Required tests

1. Four simultaneous submissions across multiple branches/devices: exactly three accepted.
2. Repeated idempotency key: one promotion and one quota increment.
3. Rejection releases exactly one slot; duplicate rejection does not decrement twice.
4. Two different pharmacy IDs have independent quotas.
5. Local midnight boundary and timezone changes use server-derived dates.
6. Unauthorized branch, inactive pharmacist, suspended pharmacy and non-admin review attempts are denied.
7. Pending/rejected/paused/expired promotions never appear in the customer feed.
8. Approval and pause take effect within the published cache freshness SLA.
9. Storage upload rejects oversized, malformed, unsupported and cross-pharmacy objects.
10. Migration/reconciliation can repair quota counters without publishing unapproved records.

## Delivery sequence

1. Establish and test trusted pharmacist/admin authorization and the promotion data contract.
2. Implement quota transaction, idempotency, lifecycle and audit.
3. Implement constrained Storage upload and security rules.
4. Add Android pharmacy submission and admin review surfaces.
5. Connect the customer-safe API and remove production dependence on demo promotion fixtures.
6. Run emulator/API/Android/web tests, deploy rules only after explicit approval, and validate staging before enabling publishing.
