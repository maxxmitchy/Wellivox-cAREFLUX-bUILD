# Analytics Commerce Data-Path Audit

## Scope

This audit records only repository behavior verified at commit `eb0e27aa272fff7c02c3e7f562ddc4f8c08c40cf`. It does not change runtime behavior.

## Verified checkout persistence path

The repository exposes `PharmacyRepository.executeCheckoutTransaction(...)`, which delegates to `PharmacyDao.executeCheckoutTransaction(...)`.

`PharmacyDao.executeCheckoutTransaction(...)` is a Room `@Transaction`. Before applying the sale, it validates the target inventory item, branch lineage, sale branch, ledger lineage, outbox lineage, and supplied batches. It then:

1. Persists the updated inventory batches.
2. Recomputes the authoritative item stock from active batches.
3. Updates the inventory item.
4. Inserts the supplied `MedicationSale`.
5. Inserts the supplied `InventoryLedgerEntry`.
6. Inserts the supplied sync outbox record.

These operations are within the same Room transaction.

## Verified sales model

`MedicationSale` is persisted in the `medication_sales` table. It contains:

- `quantitySold`
- `salePrice`
- `dateSold`
- `clientTransactionId` (unique Room index)
- `branchId` (indexed)
- `originatingUserUid`

Therefore, the repository has an explicit branch-scoped sales event model suitable for deterministic sales analytics.

## Verified analytics consumption

`AnalyticsTab` collects `medicationSales` from `PharmacyViewModel`. Its demographics/order-history filtering operates directly on `MedicationSale` records, including `dateSold`, product/brand fields, quantity, price, and branch/device metadata.

The same `AnalyticsTab` currently calculates the headline `monthlyRevenue` from `receipts`, not from `medicationSales`.

## Consequence for the analytics contract

The repository evidence establishes that `MedicationSale` is an actual commerce event written by the checkout transaction, while `Receipt` is a separate persistence surface. This is sufficient to reject an assumption that receipts and sales are interchangeable analytics events.

However, this audit does **not** establish the complete financial revenue-recognition policy because the repository evidence reviewed here does not yet trace all receipt/payment creation, payment-state transitions, refunds/cancellations, and their relationship to checkout completion.

Accordingly, no production change is made here to switch headline revenue from receipts to sales, to paid-only revenue, or to any other representation.

## Next evidence gate

Before changing revenue recognition in the Analytics UI, trace the complete path for:

`checkout creation → sale persistence → payment persistence/state → receipt persistence → cancellation/refund handling → branch scoping → analytics consumption`

A production-code change should only be made after that path establishes an unambiguous revenue-recognition rule.

## Current verified analytics semantic findings

The existing Analytics UI also contains the following directly observed semantic mismatches:

- `Monthly Revenue` is calculated over the last 30 rolling days.
- Its displayed growth amount is derived from `monthlyRevenue * 0.08`, not an observed prior-period comparison.
- `New Customers` displays a growth amount derived from `newCustomers * 0.15`.
- `Active Refills` counts records using `nextRefillDate >= now - 30 days`; this does not establish adherence.
- `Critical Stockouts` excludes zero-stock items and therefore does not represent all stockouts.
- `Potential Lost Revenue (Stockouts)` is calculated as zero-stock items multiplied by minimum required stock and item price; this is an estimate/exposure calculation, not observed lost revenue.
- `Monthly MRR Comparison` receives `receipts`, despite the underlying data being ordinary pharmacy receipts rather than a demonstrated recurring-revenue model.

These findings are recorded for subsequent surgical integration; this document does not alter them.
