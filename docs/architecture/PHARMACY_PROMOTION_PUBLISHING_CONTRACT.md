# Pharmacy Promotion Publishing Contract

**Status:** Runtime implementation and batch-eligibility alignment committed on `main`; local build/test, Firebase rules deployment and shared-Firebase staging verification remain pending.  
**Repositories:** `Wellivox-cAREFLUX-BUILD` (pharmacist Android) and `careflux-consumer` (trusted API and customer web).  
**Source of truth:** Existing Firebase project, with trusted server-side writes and customer-safe API reads.

## Implementation checkpoint

- Android submits promotions through the dedicated Careflux consumer API client. It uploads banner bytes to a server-authorised pharmacy/branch Storage path, then submits the promotion metadata.
- The Android request sends `inventoryItemGlobalId` as the branch inventory parent identity. The server independently resolves the authenticated pharmacist, selected branch and pharmacy; clients cannot choose the quota-owning pharmacy identity.
- The consumer API enforces pharmacy-local daily quota, idempotency records, pending-review lifecycle, admin review and audit records.
- Customer publication remains through `GET /api/customer/v1/marketplace/promotions`; pending or otherwise ineligible submissions are not customer-visible.
- Android and server now use aligned batch checks for active status, positive quantity, future expiry, branch match and parent-item identity. The server remains authoritative and also checks Firestore-only restriction markers.

**Not yet verified / operational blockers:** no local build or test has been run for the latest alignment changes; Firebase Storage/Firestore rules have not been deployed or emulator-tested; the Android consumer API origin must be supplied as `CAREFLUX_CONSUMER_API_URL`; a valid shared Firebase Admin credential and production API host are required for staging. Image signature and metadata checks do not constitute safe image decoding or dimension validation; a dedicated image decoder is still required. Customer-order stock reservation remains a separate launch blocker because offline Android POS cannot yet safely observe and consume authoritative remote holds. Keep customer order acceptance/reservation launch flags disabled until that workflow is implemented end-to-end.

## Product rule

A pharmacy may submit no more than **three product-promotion banners per pharmacy-local calendar day**. The limit is shared across every branch, pharmacist account and device belonging to that pharmacy. It is not a per-branch or per-user allowance.

The server derives the pharmacy identity from the authenticated pharmacist's authorised branch membership. A client must never choose or override the pharmacy identity used for quota accounting. The server derives the calendar day using the verified pharmacy timezone; missing or invalid timezone configuration fails closed.

A submission consumes one daily slot while pending review or approved. A rejected submission releases its slot exactly once. Duplicate retries using the same idempotency key return the original submission and do not consume another slot.

## Inventory identity and batch eligibility

A pharmacy promotion targets one **branch inventory parent record** in the `branch_inventory` collection.

- The authoritative parent key is `branch_inventory.globalId`, sent by Android as `inventoryItemGlobalId`.
- `canonicalProductId` is optional master-catalogue metadata. It is not the branch inventory identity and must not be substituted for `inventoryItemGlobalId`.
- The local Room `InventoryItem.id` is a device-local primary key. It must not be sent as the cross-device parent identity.
- A saleable batch must belong to the same branch, have `entityType = INVENTORY_BATCH`, `status = ACTIVE`, a positive safe-integer `stockQuantity`, a future safe-integer `expiryDate`, and no active rescue, reservation or custody restriction marker.
- A batch with a nonblank `inventoryItemGlobalId` must match the parent's `globalId` exactly. A numeric `inventoryItemId` fallback is allowed only for a legacy batch whose stable parent identity is blank; a mismatched nonblank identity must never fall back to the numeric join.
- The Android picker applies the same locally representable branch, status, quantity, expiry and parent-link rules. The trusted API repeats eligibility against Firestore at submission time and additionally checks restriction markers that may not be represented in the local Room model. A visible picker item is therefore not proof of server acceptance.

The promotion request must carry `inventoryItemGlobalId`; the server resolves the parent within the authorised branch and verifies at least one qualifying physical batch. It must not infer the parent from a product name, catalogue ID, offer ID or client-supplied pharmacy ID.

## Promotion payload and trust boundary

The Android client sends the following promotion fields: `inventoryItemGlobalId`, `type`, `headline`, `title`, `description`, `badgeLabel`, `ctaLabel`, `imagePath`, `theme`, `startsAt`, `endsAt`, `priority` and `neighbourhoods`.

The request also carries a Firebase ID token, the selected `X-Branch-Id` and an `Idempotency-Key`. The server derives pharmacy ownership and quota identity from verified records; client-supplied pharmacy IDs, status, reviewer fields and quota values are not accepted.

Android persists the unresolved promotion attempt in app settings before upload, including the branch ID, submitting UID, original idempotency key, exact draft fields, selected document URI and (once uploaded) Storage object path. The image picker takes persistable read permission. After process death, the Android screen exposes a dedicated retry action for the restored attempt; it reuses the saved image URI, exact draft and idempotency key without asking the user to reconstruct the request. A different draft is blocked while the prior attempt remains unresolved. Corrupt state or an account mismatch fails closed and requires promotion-history reconciliation/support rather than generating a replacement key. A successful submission clears the local attempt only after the server confirms success. The client does not automatically retry in the background.

## Domain and lifecycle

Recommended collection: `pharmacy_promotions`.

Each record has a server-generated ID and schema version, pharmacy ID, owning branch ID, submitting UID, `inventoryItemGlobalId`, customer-facing copy, Storage object path and verified image metadata, requested start/end timestamps, server-derived local submission date, status, review metadata, audit timestamps and idempotency key hash.

Allowed lifecycle:

- `pending_review`: accepted by the API, not visible to customers.
- `approved`: approved by an authorised system administrator, awaiting its start time if scheduled.
- `rejected`: rejected with a mandatory reason; quota slot released once.
- `paused`: temporarily withheld by an authorised administrator.
- `expired`: end time has passed; never returned by the customer feed.

The public API derives effective visibility from approval, start/end time, pharmacy and branch eligibility, product eligibility, image validity and applicable advertising restrictions. A client-provided status is never authoritative.

## Submission and quota transaction

The trusted API verifies a Firebase ID token, active registered pharmacist status, approved branch membership, pharmacy ownership and submission permission.

In one Firestore transaction, the API:
1. Reads the authoritative pharmacist, branch and pharmacy records.
2. Derives the pharmacy-local date and stable quota document ID.
3. Reads the quota, idempotency, parent inventory and bounded branch-stock records.
4. Rejects conflicting idempotency reuse or an exhausted quota.
5. Verifies the parent record and at least one eligible physical batch.
6. Creates the pending promotion, increments the quota counter, and writes idempotency and immutable audit records.

All transaction reads occur before writes. The quota document is the contention point that makes concurrent submissions from multiple branches/devices safe. Rejection decrements the count only when a transaction proves the slot has not already been released.

## Image storage and validation

Banner bytes belong in Firebase Storage, not Firestore. Android uploads through the Firebase Storage SDK to a deterministic pharmacy/branch-scoped path returned by the trusted API. The API verifies object ownership/path, content type, byte size and file signature before accepting the submission. Signature validation alone does not prove that an image safely decodes or meets dimension limits.

The customer API returns only a validated HTTPS image URL and allowlisted customer-facing fields. Never expose Storage object paths, staff UIDs, internal branch identifiers, quota records or review notes.

## Admin review

Only a verified system administrator may approve, reject or pause a promotion. The server rechecks admin authority for every transition. Approval/rejection is an atomic state transition with reviewer UID, timestamp, reason and immutable audit event. A pharmacy cannot approve its own submission or write a customer-visible status directly.

Admin review UI belongs in the Android System Administrator control room. Pharmacy submission UI belongs in the branch pharmacy workspace and shows daily quota usage and submission review status.

## Customer feed

The existing `GET /api/customer/v1/marketplace/promotions` endpoint remains the only customer-facing promotion source. It returns approved and currently eligible pharmacy promotions only, alongside separately approved platform campaigns. Pending, rejected, paused, expired, demo, prescription-only or otherwise restricted product promotions must not appear.

The response remains a strict allowlisted DTO and is cached only for a short bounded period. The web carousel must not treat a local fixture or client-side status field as evidence of approval.

## Security and operational boundaries

- Firestore client rules deny direct client creation of quota records and deny client writes to approval, status, reviewer, quota and audit fields.
- API authorization checks tenant membership on every request; possession of a branch ID is not authorization.
- All state changes are idempotent, versioned and audited.
- Daily limits are enforced transactionally, not in Compose UI or React.
- Use indexes and bounded query limits; never scan every promotion to calculate a quota during submission.
- Apply rate limits per authenticated UID and pharmacy in addition to IP limits.
- Keep production publishing disabled until Storage rules, Firestore rules, API authorization and cross-device quota tests are deployed and verified.

## Required verification

1. Four simultaneous submissions across multiple branches/devices: exactly three accepted.
2. Repeated idempotency key: one promotion and one quota increment.
3. Rejection releases exactly one slot; duplicate rejection does not decrement twice.
4. Two different pharmacy IDs have independent quotas.
5. Local midnight boundary and timezone changes use server-derived dates.
6. Unauthorized branch, inactive pharmacist, suspended pharmacy and non-admin review attempts are denied.
7. An interrupted Android submission survives process death and replays the same idempotency key and identical request body without creating a duplicate promotion.
7. Pending/rejected/paused/expired promotions never appear in the customer feed.
8. Approval and pause take effect within the published cache freshness SLA.
9. Storage upload rejects oversized, malformed, unsupported and cross-pharmacy objects.
10. Stable parent identity, legacy numeric fallback, wrong-branch, inactive, expired, empty-stock, rescue, reservation and custody cases are covered on both Android and server sides.
11. Migration/reconciliation can repair quota counters without publishing unapproved records.
