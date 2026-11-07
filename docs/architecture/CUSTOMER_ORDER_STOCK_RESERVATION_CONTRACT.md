# Customer Order Stock Reservation — Cross-Application Decision

**Status:** Design contract; implementation and staging verification pending  
**Applies to:** Careflux Android pharmacist app and Careflux Consumer API  
**Production Firebase project:** Shared by both applications  
**Launch posture:** Customer order submission and pharmacist acceptance remain disabled

## 1. Why this contract exists

The customer API currently revalidates saleable batch quantity in the same Firestore transaction that creates the parent order and branch inbox records. That is a point-in-time availability check, not a stock reservation. Two concurrent submissions can both observe the same unreserved quantity and create orders against it.

The Android application independently commits POS sales against Room batch quantities and queues inventory/sale outbox records for synchronization. A customer-order hold that is invisible to this path can therefore be consumed by an offline or stale POS device.

Neither a successful customer API response nor a visible pharmacist inbox row proves that stock is held.

## 2. Lifecycle boundary

The following states must remain distinct:

1. **Quote created:** short-lived price/availability snapshot; no stock hold.
2. **Order submitted:** durable customer request and branch inbox record; no stock hold unless the approved reservation operation succeeds atomically.
3. **Pharmacist decision pending:** branch has not accepted the request; no claim that stock is guaranteed.
4. **Accepted with reservation:** an authoritative, branch-scoped reservation has been committed and can be proven by a durable reservation identity and quantity allocation.
5. **Rejected/cancelled/expired:** any active reservation is released exactly once through an auditable transition.
6. **Dispensed:** the normal pharmacist POS transaction consumes physical batch stock and settles the corresponding reservation in the same authoritative workflow.
7. **Needs reconciliation:** a partial, stale, offline, or conflicting result is visible and cannot be reported as completed.

A customer order is never a POS sale, receipt, payment, or completed dispensing record.

## 3. Reservation invariants

- Reservations are separate from physical `stockQuantity`; never falsify physical stock to represent a hold.
- Every reservation is scoped to one branch order, one branch, one parent inventory identity, and one or more physical batch global IDs.
- The server resolves batch identity and allocation. The browser cannot choose batches or submit authoritative inventory IDs.
- Only active, positive-quantity, known-future-expiry batches can be allocated. Rescue, custody, quarantined, expired, and otherwise restricted stock is excluded.
- For every batch: active reserved quantity must be non-negative and must never exceed the batch's saleable physical quantity.
- Reservation create/release/consume operations are idempotent and versioned. Repeating an operation cannot double-hold, double-release, or double-consume.
- Concurrent reservation attempts must contend on the same authoritative batch/availability state. A read-only availability check followed by unrelated writes is insufficient.
- A release is allowed only for the matching reservation and permitted lifecycle transition. It must not release another order's hold.
- Reservation expiry requires a server-authoritative timestamp and a recoverable cleanup/reconciliation path; client clocks are not authoritative.
- The customer API must never expose internal batch IDs, reservation IDs, stock quantities, or pharmacist-only notes.

## 4. Android/POS integration is a launch blocker

The Android checkout transaction currently validates and deducts batch quantities inside a Room transaction, recalculates parent aggregate stock, and writes inventory/sale outbox records. Before reservations can be enabled, the same authoritative checkout path must:

- Read the locally synchronized reservation projection for each allocated batch.
- Reject allocations that would consume quantities held for another active customer order.
- Consume the matching order reservation atomically with the POS sale when dispensing that order.
- Preserve normal walk-in POS availability as physical saleable quantity minus active reservations.
- Preserve branch, batch global identity, version, outbox and idempotency invariants.
- Surface stale reservation state, missing reservation data, and remote version conflicts as explicit reconciliation states rather than silently retrying or marking sync successful.

A device with stale or unavailable reservation state must not be allowed to claim that it safely consumed reserved stock. The implementation must define the online/offline policy for this case and test it under interrupted connectivity. Merely downloading a reservation list occasionally is not sufficient proof that a stale offline device cannot consume a newly reserved quantity.

## 5. Required server transaction

The trusted customer API must implement a single idempotent reservation operation that:

1. Authenticates the customer/pharmacist actor and verifies branch authority for the requested transition.
2. Reads the current branch order, quote/order snapshot, batch records and reservation state.
3. Resolves allocation from current authoritative batch identities and saleability.
4. Atomically creates reservation allocation records and updates the authoritative per-batch reserved aggregate/version (or an equivalent contention record).
5. Transitions the branch order and inbox record only if all reservation writes succeed.
6. Writes an immutable audit event and durable outbox event in the same transaction.
7. Returns a typed conflict if quantity, price, branch state, reservation state or version changed.

All Firestore transaction reads must occur before writes. Transaction size and batch lookup limits must be bounded. The transaction must be tested with concurrent competing submissions, duplicate retries, partial branch orders, expired batches, Rescue/custody markers and transaction retries.

## 6. Dispensing, release and recovery

- Pharmacist acceptance is not allowed to succeed unless its reservation commits.
- Rejection, eligible cancellation, timeout/expiry and administrative recovery must release the exact active allocation once.
- POS dispensing must consume the matching reservation and decrement physical stock in one local transaction, with a corresponding authoritative sync contract.
- A failed or interrupted sync must retain a visible pending/reconciliation state. Never release a hold merely because a client timed out.
- If the server commits but the Android client loses the response, retry by the same idempotency key and return the existing result.
- Reconciliation must compare reservation records, branch-order lifecycle, batch quantities, POS allocations and outbox delivery. It must not invent stock or silently repair a mismatch.

## 7. Required verification before enabling either launch flag

- Unit tests for reservation arithmetic, expiry, allocation and lifecycle rules.
- Firestore transaction/emulator tests proving two concurrent orders cannot reserve the same final units.
- Idempotency tests for create, accept, release and consume.
- Android Room tests proving walk-in checkout cannot consume reserved units and order dispensing consumes the matching hold exactly once.
- Cross-device tests: reserve on device A, sync, attempt walk-in sale on device B; repeat with device B offline/stale and prove the chosen safety policy.
- Interrupted-network tests at every boundary: before commit, after commit/before response, during outbox upload and during POS sync.
- Rules review/deployment and staging evidence in the shared Firebase project.
- Reconciliation/operations runbook and monitoring for stuck reservations.

Until every applicable gate passes, keep `CAREFLUX_CUSTOMER_ORDER_SUBMISSION_ENABLED` and `CAREFLUX_CUSTOMER_ORDER_RESERVATION_POLICY_VERIFIED` false. Do not enable marketplace reads solely to make the order flow appear live.

## 8. Explicit non-goals

This contract does not authorise payment capture, delivery, customer cancellation, automatic substitutions, direct browser Firestore writes, or creation of POS sales from customer submissions. Those require separate approved contracts.
