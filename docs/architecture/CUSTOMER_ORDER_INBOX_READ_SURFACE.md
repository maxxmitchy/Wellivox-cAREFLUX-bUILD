# Customer Order Inbox — Pharmacist Read Surface

**Status:** Read-only pharmacist client foundation merged to `main`; customer API writer is implemented in `maxxmitchy/careflux-consumer` behind two disabled launch gates; Firebase rules deployment/verification and pharmacist lifecycle actions remain outstanding.

## Purpose

The customer-facing Careflux application needs a branch-specific destination for incoming order requests. This is deliberately separate from the existing POS sale ledger and from generic branch operation tasks.

The pharmacist application's `main` branch observes the branch-scoped collection contract:

`branch_customer_order_inbox/{branchOrderId}`

through `RemoteDataSource.observeBranchCustomerOrderInbox`, `PharmacyRepository.observeBranchCustomerOrderInbox` and the branch-scoped `PharmacyViewModel.customerOrderInbox` state. The Operations workspace exposes this as a dedicated **Customer Orders** sub-tab.

## Read-only behaviour

- The listener always filters by the active `branchId`.
- Firestore rules allow reads only to an authenticated system administrator or approved staff member whose authorised branch matches the document's `branchId`.
- Client create, update and delete are denied. The trusted server must create inbox records through the Admin SDK.
- A missing active branch produces an empty stream and a branch-identity message.
- Listener/permission failures are surfaced separately from a genuinely empty inbox.
- The UI displays the customer reference, display name, fulfilment type, creation time and item/quantity snapshots.
- The current surface has no accept, reject, reserve, dispense, payment, cancellation or fulfilment actions.

## Proposed server payload

The reader expects a branch-scoped document with at least:

- `branchId`
- `customerReference` (or a customer order ID fallback)
- `customerOrderId`
- `customerDisplayName`
- `status` (initially `pending_acceptance`)
- `fulfilmentMethod` (initially `pickup`)
- `createdAt` (Firestore Timestamp or epoch milliseconds)
- `lines`, each containing `productNameSnapshot` (or `productName`) and `quantity` (or `requestedQuantity`)

The trusted customer API writer now creates one branch inbox document per selected branch when both launch gates are enabled. Each line includes the server-resolved offer ID, canonical product ID, numeric/global pharmacist inventory-item identity, product-name snapshot, quantity, unit price and line total. Inventory identity is resolved from the saved quote and is retained only in trusted server projections/inbox records; customer-facing order API responses strip these internal identifiers. The writer remains disabled by default, and the Firestore rules in this repository still require deployment/verification in the target Firebase project.

## Explicitly not implemented

This read surface does not establish that the collection or rules have been deployed to production Firebase, does not accept/reject orders, does not reserve stock and does not create POS sales. The customer API writer is implemented in the consumer repository but remains disabled by default behind two launch gates. The integration is not complete until Firestore deployment, pharmacist lifecycle actions, customer status projection, audit/outbox delivery, inventory reservation policy and POS conversion are implemented and verified in staging.

The source audit found no generic customer-order stock reservation model or `reservedQuantity` field. The existing `rescue_batch_reservations` collection is a one-reservation-per-physical-batch guard for Rescue listing exclusivity, not a quantity hold for customer orders; it must not be reused. A customer-order reservation must be designed to integrate with batch inventory and offline POS availability before acceptance is enabled.

The existing `medication_sales`, `branch_sale_transactions`, `branch_sale_line_items`, `branch_receipts` and `branch_payments` collections remain part of the pharmacist's completed POS/dispensing workflow.
