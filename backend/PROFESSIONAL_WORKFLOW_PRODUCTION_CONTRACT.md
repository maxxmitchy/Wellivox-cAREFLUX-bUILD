# Professional Workflow Production Contract

## Resource boundaries

The professional workflow treats these as separate resources:

- `professionalId`: verified professional identity.
- `pharmacyId`: explicit pharmacy resource identity.
- `branchId`: pharmacy branch resource.
- `messagingScopeId`: professional messaging authorization scope.
- `productId` / inventory provenance: authoritative inventory resource identity.

A branch without an explicit `pharmacyId` is not eligible for authoritative availability. `organizationId` and `branchId` must not be substituted for pharmacy identity.

## Referral authorization

Pharmacy referral confirmation and fulfillment require an authenticated server actor with:

1. an active authenticated session;
2. an operator role permitted for pharmacy referral operations (`Pharmacist` or `SuperAdmin`);
3. explicit authorization for the referral's `pharmacyId`;
4. explicit authorization for the referral's `branchId`.

The client never supplies the pharmacy actor identity.

## Fulfillment boundary

A referral may enter `FULFILLED` only after `ProfessionalReferralFulfillmentExecutor` successfully confirms the authoritative inventory/dispensing operation.

The executor must:

- treat `referralId` as its idempotency key;
- perform the inventory/dispensing mutation atomically with its own authoritative system;
- return a stable `fulfillmentId`;
- fail without changing professional workflow state when the authoritative operation cannot be completed.

The professional workflow ships with a fail-closed executor. An in-memory executor exists only for tests.

## Workflow persistence

The file-backed `DurableProfessionalWorkflowStore` is development/test persistence only.

When `CAREFLUX_ENV=production`, the default professional workflow store is fail-closed. The HTTP server also rejects an explicitly supplied `DurableProfessionalWorkflowStore` in production.

Production must inject a shared transactional `ProfessionalWorkflowStore` implementation (for example, the future PostgreSQL-backed implementation). Until that implementation is configured, professional workflow endpoints must not operate against local file state.

## Idempotency

Referral creation is idempotent on `recommendationId`. Referral event creation is guarded by event type. Fulfillment is idempotent on `referralId` at the fulfillment executor boundary.

The production shared workflow store must preserve these uniqueness/transaction guarantees across backend instances.

## Inventory authority

Current inventory authority is Firestore. The professional workflow only consumes server-resolved availability. Client-authored availability is rejected by the HTTP route.

A future PostgreSQL migration should replace the availability/fulfillment adapters without changing professional identity or authorization semantics.
