# Prescription Review and Verification Workflow

**Status:** Approved for independent development; production enablement remains gated  
**Repositories:** `maxxmitchy/careflux-consumer` and `maxxmitchy/wellivox-careflux-build`  
**Development branches:** `feat/prescription-review-checkout` and `feat/pharmacy-prescription-review`

## 1. Goal

A customer with a prescription-required basket item can securely submit a prescription document to the exact pharmacy branch supplying that item. An authorised pharmacist reviews the document. If approved, the trusted API issues a short-lived, single-use verification code. The customer enters that code at checkout. The code confirms prescription review only; it does not accept the order, reserve stock, authorise payment, dispense medicine, or create a POS sale.

## 2. Repository boundary

- The Consumer repository owns customer-facing upload initiation, private document storage metadata, review request records, code generation/validation, customer status reads, and pharmacist API endpoints.
- The Android parent repository owns the pharmacist review UI and calls the trusted Consumer API using the signed-in pharmacist's Firebase ID token and selected branch.
- The Android application must not write directly to prescription-review, verification-code, or customer-order lifecycle collections.
- The customer browser must not write to Firestore or operational pharmacy collections directly.
- Both repositories are developed on their own feature branches. Neither `main` branch is changed by this work. No branch is merged without separate approval.

## 3. Branch and product binding

Every review request is bound server-side to:
- the authenticated customer UID;
- one published pharmacy branch and its verified pharmacy identity;
- one or more exact branch offer IDs, canonical product identities, and requested quantities;
- the uploaded document object generation and verified media metadata.

A review request cannot be moved to another branch, reused for another customer, or applied to a different product/quantity set. A basket split across branches requires a separate review request and code for each branch. Changing a reviewed quantity invalidates the customer-side review binding and requires a new review request.

A new review submission for the same customer and branch supersedes the prior active review binding. Pending/approved prior review records and their unused codes are marked superseded; a previously consumed review remains as historical evidence. The order endpoint checks the current branch binding and consumes that binding and the code atomically with order creation.

Prescription classification must be explicit and conservative. Supported values are `PRESCRIPTION_REQUIRED`, `NON_PRESCRIPTION`, and `UNCLASSIFIED`. Unknown or conflicting classification fails closed and cannot be treated as non-prescription. A valid explicit `PRESCRIPTION_REQUIRED` status remains restrictive even when a legacy category says OTC. A `NON_PRESCRIPTION` status that conflicts with an obvious prescription-only category is downgraded to `UNCLASSIFIED`; a present-but-invalid or empty explicit status is also `UNCLASSIFIED`. Legacy category fallback applies only when the explicit field is absent. The current Consumer projection's blanket prescription-required fallback must be audited before production release; it must not be mistaken for accurate product-level classification.

Only an approved profile with the exact `Pharmacist` role may set `PRESCRIPTION_REQUIRED` or `NON_PRESCRIPTION`; system administrators retain their existing administrative override. Other branch staff may only preserve or reset the value to the conservative `UNCLASSIFIED` state, so legacy sync payloads remain safe. Other staff see the classification read-only in the UI, and Firestore rules enforce the write boundary.

## 4. Customer workflow

1. Checkout identifies prescription-required lines before customer details or order submission.
2. The customer selects the pharmacy branch and uploads a supported document through a short-lived, server-issued upload target.
3. The server verifies object ownership, size, content type, file signature, generation, and branch/product relationship before accepting a review request.
4. The request appears in the selected branch's pharmacist review queue.
5. The customer sees a pending/rejected/approved status without access to internal pharmacist notes or document storage paths.
6. When approved, the pharmacist communicates the generated code to the customer through the approved channel. The customer enters the code at checkout.
7. The server validates the code against the authenticated customer, exact branch, exact prescription-required offer/product set, expiry, and unused state when the order is submitted.

## 5. Pharmacist workflow

- Only an active, approved profile whose professional role is exactly `Pharmacist`, with current access to the exact branch, may read or act on its review requests. Technicians, interns, cashiers and branch-manager-only profiles are not permitted to make prescription decisions.
- The review UI shows the submitted document through a short-lived signed read URL, never a public URL.
- The pharmacist can approve or reject with a bounded reason. Rejection does not issue a code.
- Approval issues a cryptographically random, time-limited, single-use code. Only an HMAC-SHA256 digest is persisted; the eight-digit code is low entropy, so plain SHA-256 is insufficient. The Consumer API requires `PRESCRIPTION_CODE_PEPPER` (at least 32 random characters) from Secret Manager and fails closed when it is missing. The code is returned once to the authorised pharmacist client.
- Review decisions and code issuance are audited. Repeated requests are idempotent and cannot issue multiple active codes.
- Pharmacist review is not a substitute for the pharmacy's legal professional judgement or record-keeping obligations.

## 6. Security and privacy

- Customer endpoints require the existing server-managed customer session and CSRF protection.
- Pharmacist endpoints require a freshly verified Firebase ID token, active pharmacist profile, and server-verified branch membership.
- Prescription files remain private in Cloud Storage. No public read rule is added. Signed upload/read URLs are short-lived and are not persisted in customer-visible documents.
- Firestore rules explicitly deny Firebase client reads/writes to `prescription_upload_intents`, `prescription_reviews`, `branch_prescription_reviews`, `prescription_verification_codes`, `prescription_active_review_bindings`, `prescription_review_audit`, and `customer_profiles/{uid}/prescription_reviews/{reviewId}`. The trusted Consumer API uses the Admin SDK, which bypasses client rules.
- Storage rules explicitly deny Firebase client access to `customer-prescriptions/{customerUid}/{branchId}/{uploadId}`. The API issues short-lived V4 signed URLs with create-only upload preconditions; these are not public Firebase Storage permissions.
- Inventory `prescriptionStatus` remains an ordinary branch-owned `branch_inventory` field and continues through the existing branch-scoped inventory authorization and sync contract. It does not grant access to prescription documents or review records.
- Firestore TTL policies and Cloud Storage lifecycle deletion are deployment configuration, not Firestore/Storage rules. They must be configured using a legally approved retention period before production rollout.
- Validate file size, MIME type and magic bytes; reject executable, malformed, oversized, or unsupported files.
- Never log document bytes, signed URLs, prescription contents, verification codes, or unnecessary patient/health details.
- API responses expose only customer-safe status and branch/product display fields.
- Code attempts are rate-limited; code hashes are compared safely; codes expire and are consumed atomically with successful order submission.
- Firestore transaction reads occur before writes. Idempotency and immutable audit records protect retries and concurrent actions.

## 7. Order and stock boundary

Prescription verification is a prerequisite for submitting the relevant prescription-required lines, not a stock reservation. The existing two default-false customer order launch gates remain disabled until the separate reservation contract, pharmacist acceptance path, Android offline/POS integration, audit/outbox, and staging evidence are complete. No prescription change may enable either gate.

An order remains a customer request. Pharmacy acceptance, stock reservation, payment, dispensing, and POS completion remain distinct states and authorised workflows.

## 8. Required tests

- Customer cannot upload for another UID, branch, pharmacy, or product.
- Unsupported, oversized, mismatched-signature, replaced-generation, or missing files are rejected.
- Branch staff cannot read another branch's review queue or documents.
- Unapproved/suspended staff cannot review; customer identities cannot invoke pharmacist actions.
- Reject does not issue a code; approval issues exactly one code.
- Codes are bound to customer, branch, product set, expiry and single use.
- Concurrent/replayed code use cannot submit duplicate orders or consume a code twice.
- Multi-branch baskets require independent branch-bound review codes.
- Android tests cover pending, document unavailable, approve, reject, expired code, network failure and branch switching.
- Consumer lint, typecheck, unit/server tests, production build and browser regressions pass.
- No order launch gate, stock quantity, POS sale or Firestore rule is enabled or changed outside the approved scope.

## 9. Release gates

Development and independent branch testing may proceed. Production rollout requires an explicit release review, deployed Storage/API configuration, security rules review, legal/operational approval, and the separate stock-reservation/POS safeguards. Merge to either `main` requires the user's explicit approval.
