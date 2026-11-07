# Customer Order Inbox — Pharmacist Read Surface

**Status:** Read-only pharmacist client foundation merged to `main`; customer API writer and Firebase rules deployment are not yet complete.

## Purpose

The customer-facing Careflux application needs a branch-specific destination for incoming order requests. This is deliberately separate from the existing POS sale ledger and from generic branch operation tasks.

The pharmacist application's `main` branch now observes the proposed collection:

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

The full immutable contract, including quote linkage, product/inventory identity, price snapshots, idempotency, PII minimisation and lifecycle requirements, must be agreed with the customer API before the server begins writing documents.

## Explicitly not implemented

This read surface does not establish that the collection or rules have been deployed to production Firebase, does not create customer orders, does not reserve stock and does not create POS sales. It must not be treated as a completed integration until the customer API writer, Firestore deployment, lifecycle actions, inventory reservation policy and POS conversion are implemented and verified in staging.

The source audit found no generic customer-order stock reservation model or `reservedQuantity` field. The existing `rescue_batch_reservations` collection is a one-reservation-per-physical-batch guard for Rescue listing exclusivity, not a quantity hold for customer orders; it must not be reused. A customer-order reservation must be designed to integrate with batch inventory and offline POS availability before acceptance is enabled.

The existing `medication_sales`, `branch_sale_transactions`, `branch_sale_line_items`, `branch_receipts` and `branch_payments` collections remain part of the pharmacist's completed POS/dispensing workflow.
