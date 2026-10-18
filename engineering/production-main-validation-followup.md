# Production main validation follow-up — 2026-10-18

## Baseline
- Production main SHA: a8ecc15f45bc821c509c82ac24c237fdaf108ccd
- Build Android APK run: https://github.com/maxxmitchy/Wellivox-cAREFLUX-BUILD/actions/runs/39129979297 (PASS)
- Change-Aware Validation run: https://github.com/maxxmitchy/Wellivox-cAREFLUX-BUILD/actions/runs/39129979342 (FAIL)
- Failed test: com.example.ProcurementSlice1ValidationTest.purchaseOrders_canSelectPoAndOpenDetailSheet
- Observed result: 598 tests completed, 1 failed.
- Assertion at ProcurementSlice1ValidationTest.kt:489 could not find visible semantics text "Paracetamol Syrup" after opening the purchase-order detail.
- JUnit message says assertExists expected exactly one text node but none was found.
- Uploading test report artifact subsequently failed because GitHub Actions artifact storage quota was exhausted. This is separate from the failed test.

## Investigation notes
- The test inserts a PurchaseOrderLine with productNameSnapshot = "Paracetamol Syrup", waits for the PO in ViewModel state and its card node, clicks the card, then waits only for Compose waitForIdle before asserting the item text.
- Production PurchaseOrderDetailSheet collects getPurchaseOrderLinesFlow(currentPo.id) with collectAsStateWithLifecycle(initialValue = emptyList()) and renders an empty-state message while poLines is empty.
- This leaves two plausible causes: a timing/lifecycle race on the lines Room Flow, or an actual missing PO-line query/identity defect. Need inspect getPurchaseOrderLinesFlow and DAO query contracts, then strengthen the reproduction before deciding whether the fix belongs in UI/data or the test.
- Do not merely replace the assertion with a timeout unless the test also verifies the expected line is rendered from authoritative state.
- Full Regression Suite on PR head 62a8bf71dfc6846237c48eab4787397532aa54a9 passed (run https://github.com/maxxmitchy/Wellivox-cAREFLUX-BUILD/actions/runs/39129875505), but no Full Regression Suite workflow run was found on production merge SHA a8ecc15f45bc821c509c82ac24c237fdaf108ccd.
- Current .github/workflows/full-regression.yml triggers for PRs and workflow_dispatch, not for push to main. Manual dispatch should be performed against main/current production SHA to validate it without changing workflow configuration.

## Branch
- Created investigation branch: fix/main-merge-procurement-detail-regression
- Branch starts at production SHA a8ecc15f45bc821c509c82ac24c237fdaf108ccd.
- No code changes made yet.
- Do not merge to main without explicit user authorization.

## Next steps
1. Inspect PharmacyViewModel.getPurchaseOrderLinesFlow and PharmacyDao.getPurchaseOrderLinesByPoId query, ids, and test DB behavior.
2. Reproduce the single test against current branch tip, inspecting state after selecting the PO: selected PO id, po lines in DAO flow, and detail sheet state.
3. Correct root cause with minimal fix. Prefer fixing UI/data behavior if the production screen can show an empty line-items state despite persisted lines; only adjust the test if production behavior is correct and the assertion is demonstrably racy.
4. Run targeted test. Then run the Change-Aware suite (manually selecting UI or ALL as appropriate) and full regression on a feature branch.
5. Open a PR targeting main once evidence is solid. Do not merge without authorization.
