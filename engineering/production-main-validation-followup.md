# Production main validation follow-up — 2026-10-18

## Production state
- `main` points to `a8ecc15f45bc821c509c82ac24c237fdaf108ccd` (PR #96 merge).
- [Android APK build #39129979297](https://github.com/maxxmitchy/Wellivox-cAREFLUX-BUILD/actions/runs/39129979297): passed on this SHA.
- [Change-Aware Validation #39129979342](https://github.com/maxxmitchy/Wellivox-cAREFLUX-BUILD/actions/runs/39129979342): failed on this SHA.
- [Full Regression Suite #39129875505](https://github.com/maxxmitchy/Wellivox-cAREFLUX-BUILD/actions/runs/39129875505) and [PR Change-Aware run #39129875485](https://github.com/maxxmitchy/Wellivox-cAREFLUX-BUILD/actions/runs/39129875485) passed on PR head `62a8bf71dfc6846237c48eab4787397532aa54a9`; these do not replace validation on the merge SHA.

## Actual production failure
Run #39129979342 had a focused Gradle test step that completed with **598 tests completed, 1 failed**:
`com.example.ProcurementSlice1ValidationTest.purchaseOrders_canSelectPoAndOpenDetailSheet`
The failing assertion at `app/src/test/java/com/example/ProcurementSlice1ValidationTest.kt:489` could not find text `Paracetamol Syrup` after opening the PO details.

The `po_detail_back_button` and `po_detail_status_badge` assertions passed first. The missing item text is consistent with the detail surface displaying its empty-line state at assertion time, but log evidence alone cannot distinguish late Flow delivery from a data/query problem.

Artifact upload later failed because the GitHub Actions artifact storage quota was hit. This is separate from the test failure.

## Code observations
- The test inserts a `PurchaseOrderLine` with `poId` set to the generated PO row ID and `productNameSnapshot = "Paracetamol Syrup"`.
- `PharmacyDao.getPurchaseOrderLinesByPoIdFlow(poId)` is a direct Room Flow querying `purchase_order_lines WHERE poId = :poId ORDER BY id ASC`.
- `PharmacyRepository.getPurchaseOrderLinesByPoIdFlow` delegates directly to that DAO flow.
- `PharmacyViewModel.getPurchaseOrderLinesFlow` delegates through the repository.
- `PurchaseOrderDetailSheet` collects this flow with `collectAsStateWithLifecycle(initialValue = emptyList())` and presents `No line items found for this order.` while the collected list is empty.
- The test waits for PO state/card rendering, clicks the card and calls `waitForIdle()`; it does not separately wait for the detail-sheet line-item flow to publish the inserted line. This makes a timing/lifecycle race plausible, but it must be proven with a focused reproduction and direct DAO-flow assertions before changing the test.
- `.github/workflows/full-regression.yml` has `pull_request` and `workflow_dispatch` triggers only, not a push-to-main trigger. No full-regression run was found for merge SHA `a8ecc15f45bc821c509c82ac24c237fdaf108ccd`.

## Required follow-up
1. On this feature branch, inspect flow collection/lifecycle and reproduce the failing test with direct assertions for DAO lines, PO ID and detail-sheet observed lines.
2. Fix the root cause, not just the symptom. A test-only wait is acceptable only if the underlying production screen correctly renders persisted lines and the assertion is confirmed to race.
3. Run the one failing test, then full regression and applicable change-aware validation against the resulting feature commit.
4. Open a PR to `main` when evidence is solid. Do not merge without explicit user authorization.

No production code has been changed by this investigation.
