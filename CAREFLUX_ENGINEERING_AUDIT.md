# Careflux Engineering Audit & Stabilization

**Repository:** `maxxmitchy/Wellivox-cAREFLUX-BUILD`
**Working branch:** `main`
**Latest implementation commit:** `1ec81fa5cc8f51b01aa24d5dfd411f1ace142de5`
**Status:** The application commit `1afe379d14dbaa9f549e60c199695f14a6685b06` passed all four CI workflows. Subsequent branch-task listener hardening is committed on `main` as `1ec81fa5cc8f51b01aa24d5dfd411f1ace142de5`; its full CI verification is pending. Device-level acceptance and remaining P1/P2 audit items are still open.

## Operating rules

1. Keep changes small, reviewable, and directly tied to a finding.
2. Preserve existing behaviour unless a tested correction requires changing it.
3. Do not merge unrelated open pull requests as part of this programme.
4. Treat Android, backend, database, security, and build verification as independent evidence.
5. A suite is green only when its tests actually execute, produce reports, and report zero failures/errors.
6. Never represent a local Room save as a confirmed cloud synchronization.
7. Update this document with commit SHAs, test evidence, remaining risks, and next action.

## Findings and remediation

| ID | Priority | Finding | Remediation / evidence | Status |
|---|---|---|---|---|
| CI-001 | P1 | Android unit-test workflow used JDK 17 while Robolectric Android SDK 36 requires Java 21 | Updated `.github/workflows/android-unit-tests.yml` to Temurin 21 in `1761bead3402da7c4388d6185c8fdc81cb00d375`. | Fixed in code; final JDK 21 run pending |
| CI-002 | P1 | Full regression's sequential steps skipped backend and APK checks after Android failures | Added `if: !cancelled()` to suite summary, backend build, APK build and APK verification in `df9a6cc9e36abfb230290b1c8322d664486e8c3b`; full regression passed on `d76548f`. | Verified fixed |
| INV-001 | P1 | Price verification previously persisted inventory and task/outbox in separate Room transactions; task helper could silently return on missing lineage | Added DAO transaction `updateInventoryPriceAndTaskWithOutboxes`, repository operation, and ViewModel integration. Both outbox rows share one transaction ID; stale completed tasks are rejected. Commits `ca57df666b7e601b9e3b91ee579334ac32657be3`, `73bb1d3b84c7e1794d2c0ec7fc8af51f127a6f1e`, `bca6d25998be3510e8db86ff3be5b40ba3cbd1af`, `c1220f88b238257fabf164e893d405e2e2f7ba1f`, `18d7b7dd4604f10748acecba4233956b8c541df6`. The transaction validates persisted task-to-item linkage and both outbox payloads. Full regression passed on `d76548f`. | Verified fixed |
| INV-002 | P1 | Stock-intake test fixture did not establish the local branch membership required by startup authorization and used blank inventory global IDs | Seeded an active local user and branch membership; assigned stable global IDs to stock-intake fixtures. Corrected suspend fixture setup with `runBlocking` in `d76548f`. Android suite passed with 1,249 tests and no failures/errors/skips. | Verified fixed |
| SEC-001 | P1 | Internal alarm receiver was externally exported despite receiving an app-specific alarm action | Set `AlarmAndBootReceiver` to `exported=false` in `613f1991d31c733b37231b2a280c88be38911313`; Android tests and APK build passed on `d76548f`. | Verified fixed |
| SEC-002 | P1 | Firebase messaging service was externally exported | Set `MyFirebaseMessagingService` to `exported=false` in `613f1991d31c733b37231b2a280c88be38911313`, matching Firebase's Android manifest guidance; Android tests and APK build passed on `d76548f`. | Verified fixed |
| SYNC-001 | P2 | CloudSyncWorker caught `Throwable`, which can swallow coroutine cancellation and fatal JVM errors | Rethrow `CancellationException`; catch recoverable `Exception` only in `93dc3ba0db41617b79f1dfb6dca8ae0d266fb324`; full Android regression passed on `d76548f`. | Verified fixed |
| INV-003 | P1 | Shared task outbox helper still silently returns for missing branch/user lineage; multiple non-price workflows call it and some continue to log/report success | Price verification bypasses the helper and is atomic. Audit all remaining call sites and change the helper contract to explicit failure with caller handling. | Open; next transaction-integrity workstream |
| INV-004 | P1 | Replenishment decision persists the inventory preference and task completion in separate transactions | Added `resolveReplenishmentDecisionWithOutboxes` DAO transaction and repository/ViewModel integration in `d05b66e`, `1f33289`, `f4d5e37`; all four CI workflows passed on `f4d5e37`. Dedicated transaction tests and remaining helper-caller audit still required. | Implemented; test/caller certification pending |
| CI-003 | P2 | Rapid pushes created many overlapping historical workflow runs and queued duplicate validation | Added branch-scoped `cancel-in-progress` concurrency to Android unit tests, full regression, and change-aware validation in `ecd375802c76ff851e8e6817092478f47ebc898d`, `ec3491ea4a40684e8ae135b7f67b82c173ec0af7`, `161888e275cdb0ef58ef99e994392e9eb0f4d462`. | Fixed for future runs; current historical queue still draining |
| DB-001 | P2 | Room schema export is disabled | `PharmacyDatabase.kt` still has `exportSchema = false`; enable only together with KSP schemaLocation and committed generated schema history. | Open |
| ARCH-001 | P2 | Very large ViewModel and Activity concentrate unrelated feature responsibilities | `PharmacyViewModel.kt` (13k+ lines), `MainActivity.kt` (7k+ lines). Extract feature boundaries incrementally without a rewrite. | Open |
| GOV-001 | P2 | GitHub `main` branch currently has no branch protection or required status checks | Repository branch metadata reports `protected=false`. Configure required checks only after the final workflow check names are stable and green. | Open |
| SEC-003 | P2 | Firestore and Storage rules require broad authorization regression coverage | Reviewed both rulesets: no catch-all wildcard allow rule was found; branch-scoped and role-scoped matches are present. Emulator regression remains required before release. | Review complete; test certification pending |

## Change log

### 2026-12-03 — Regression certification and inventory integrity

- Final tested source SHA: `d76548f56904f70eb7b2a2c2da01a5e416defb87`.
- Android unit tests passed: 1,249 tests, 0 failures, 0 errors, 0 skipped (run `47173553076`).
- Full regression passed: Android + backend/Firestore (131 tests, 0 failures/errors/skips) + Debug APK build and verification (run `47173553074`).
- Change-aware validation passed: selector harness, focused validation, 277 tests, focused APK build and verification (run `47173553069`).
- Independent Debug APK workflow passed (run `47173553195`).
- Non-fatal Gradle cache reservation and existing Compose icon deprecation warnings were observed; they did not affect results.

### 2026-12-03 — CI and inventory integrity

- JDK 21 configured for Android unit tests.
- Full regression now continues to backend validation and APK build after a test failure, unless the run is cancelled.
- Price verification now commits inventory, task completion, and both outbox records in one Room transaction.
- Added regression coverage for atomic persistence and stale retry rejection; the outbox assertion is scoped to the test transaction so background task dispatch cannot make it flaky.
- Stock-intake test fixture now seeds authoritative local branch membership and stable inventory IDs.
- Android messaging service and alarm receiver are no longer exported.
- CloudSyncWorker now propagates coroutine cancellation rather than converting it into a retry.
- Added branch-scoped concurrency controls so future pushes cancel superseded validation runs instead of accumulating duplicate CI work.
- Price-verification transaction validation now checks persisted task-to-item linkage, task completion state, and both outbox payloads against the records being committed.


### 2026-12-03 — Price-verification operational card refinement

- Standardized `PRICE_VERIFICATION` as an inventory workflow task when it has a valid linked inventory item, so it no longer renders both the generic task title/description path and the inventory-specific panel.
- Price-verification cards now show the product identity once, formulation details once, the current recorded selling price, and a concise branch-specific instruction. Stock quantity/minimum-stock metadata is retained for stock-oriented task types but omitted from price review.
- Price-verification cards without a valid linked item still suppress the generic duplicate title and retain the existing unresolved-link warning and compliance action path.
- The primary action label is task-specific (`Verify selling price`); the existing compliance callback, lifecycle controls, branch checks, and persistence flow are unchanged.
- Added operational-model regression coverage for linked price-verification classification and verification requirement. UI rendering and full CI evidence are pending.


### 2026-12-03 — Price-verification card refinement and verification run

- Final source commit for this change: `294d9afdf4ef153d31107cbe2ef692ec5dcb28ef`.
- Follow-up safeguard preserves the original task title and SLA context when a price-verification task has no valid linked inventory item; linked tasks use the compact price-review layout.
- Verification runs started against the final source commit:
  - Android unit tests: `47204672951`
  - Full Regression Suite: `47204674225`
  - Change-Aware Validation: `47204672713`
  - Build Android APK: `47204672830`
- At audit update time, all four runs were in progress and no failure had been reported. Results and test counts remain pending; do not mark this change CI-verified until all required runs complete successfully.

## Verification ledger

| Verification | Required evidence | Current state |
|---|---|---|
| Android unit tests | JDK 21; JUnit XML; zero failures/errors/skips | Passed on `d76548f`: 1,249 tests, 0 failures, 0 errors, 0 skipped (run `47173553076`) |
| Full regression | Android + backend + Firestore integration + APK | Passed on `d76548f` (run `47173553074`): Android 1,249/1,249; backend/Firestore 131/131; Debug APK built and verified |
| Change-aware validation | Selector harness and selected test/build tasks | Passed on `d76548f` (run `47173553069`): selector harness; focused suite 277/277; focused APK build and verification |
| Debug APK | Successful assemble and non-empty APK | Independent build workflow passed on `d76548f` (run `47173553195`); full-regression APK built and verified |
| Backend validation | Firestore emulator tests and JUnit XML | Passed on `d76548f`: 131 tests, 0 failures/errors/skips; Firestore integration report verified in full regression run `47173553074` |
| Room migrations | Historical schema fixtures and migration tests | Not yet re-certified |
| Security | Branch isolation, session invalidation, exported component tests | Export declarations corrected; broader tests not yet re-certified |
| Outbox | Atomic persistence, idempotency, retry/recovery, branch isolation | Price verification hardened; full outbox suite not yet re-certified |

## Release gate

Do not mark this baseline production-ready until all required verification rows are backed by successful runs on the same final `main` SHA. Any skipped, missing, or infrastructure-blocked suite remains unverified.

## Next action

Correct the operational task-card duplication for `PRICE_VERIFICATION` without changing the shared card lifecycle or callbacks. Run focused operational-model and Compose/UI tests, then all four CI workflows. Continue INV-003 caller auditing and add dedicated INV-004 transaction tests before marking those findings fully resolved.


### CI finding — price-review classification regression

- Run `47204672951` exposed one failing test: `PriceVerificationTaskSemanticsTest.priceReviewRequiresVerificationWithoutEnteringStockReconciliationWorkflow` (1,250 tests, 1 failure).
- Root cause: the card-only refinement incorrectly added `PRICE_VERIFICATION` to `isInventoryWorkflowTask`, violating the existing domain contract.
- Correction in progress: restore the original classification and make the UI suppress the generic title/SLA duplication only for linked price-review tasks. Keep the dedicated price-review panel and action label.
- Backend/Firestore tests passed (131/131); APK build and verification passed. Full regression remains blocked until Android unit suite passes.


### 2026-12-03 — Final price-review card correction and CI certification

- Final source SHA: `2f416974fa9d8b677ee36b44d0940460f2e4f1f3`.
- Restored the domain invariant: `PRICE_VERIFICATION` requires verification but is not classified as a stock-reconciliation inventory workflow.
- Kept the linked price-review card presentation-only: generic duplicate title/SLA are suppressed only for linked price-review tasks; the dedicated price-review panel and task-specific action remain.
- Removed the incorrect classification assertion and restored the original supported workflow-type test list.
- All four workflows completed successfully against the same SHA:
  - Android unit tests: run `47206675428`.
  - Full Regression Suite: run `47206675535`.
  - Change-Aware Validation: run `47206675364`.
  - Build Android APK: run `47206675454`.
- Fresh APK artifact: `careflux-debug-apk`, artifact ID `15776056263`, 57,453,525 bytes; SHA-256 of uploaded artifact ZIP: `594dedd37d478866a2e6913a8ae032062a5053991208aedb5f58a6da6ace4911`.
- Full regression also uploaded `full-regression-debug-apk` and `full-regression-test-reports`.
- Workflow/job conclusions are successful. The change-aware workflow's separate CI-only validation job was skipped by design; selector and focused application validation jobs passed.
- Compiler emitted a non-fatal always-true condition warning in `TaskCard.kt:435`, plus existing deprecation warnings. These did not fail compilation or CI and should be cleaned up in a later targeted pass.
- CI is green for this source SHA. This is permission to begin controlled device installation and acceptance testing, not a production-readiness certification. Outstanding items remain: INV-003 caller audit, INV-004 dedicated transaction tests/certification, DB-001 schema export/migration history, ARCH-001 incremental decomposition, GOV-001 branch protection, SEC-003 emulator security certification, and device-level acceptance.

## Current verification ledger (supersedes earlier pending entries above)

| Verification | Latest evidence |
|---|---|
| Android unit tests | Passed, run `47206675428` |
| Full regression | Passed, run `47206675535` |
| Change-aware validation | Passed, run `47206675364` |
| Debug APK build/upload | Passed, run `47206675454`; artifact `careflux-debug-apk` |
| Device installation and journey testing | Pending user/device execution |


### 2026-12-03 — Procurement task-card duplication correction

- Updated `CarefluxTaskCard` so linked `RESTOCK` and `RESTOCK_DECISION` tasks use the product-aware operational panel as their single product identity surface.
- Suppressed the repeated generic task title, generic SLA fallback, and description preview only when the task has a stable inventory item ID and the inventory item is resolved for the card. Tasks with unresolved product links retain their generic identity and explicit unresolved-link warning.
- Kept task status/priority/assignment metadata, due/overdue lifecycle, expansion state, claim/verification/approval/delete controls, branch checks, and persistence callbacks unchanged.
- Reframed inventory facts as `On hand` and `Minimum`; added concise task-specific instructions for restock and replenishment-decision actions instead of repeating the generated long-form description.
- Added operational-model coverage for linked and unlinked procurement task identity semantics.
- Implementation commits: `9af2ccbd62c8a9317fa4155f07bd7a0cd7110361`, `41b929bdba1620605bfdb36e105662382d4a6068`, `c64d73ac1d5ea56c4fdf508fd3369a78adb89189`.
- CI runs were triggered during the three sequential commits; the final commit SHA still requires a complete, same-SHA verification cycle. Do not mark this UI correction CI-verified until Android unit tests, full regression, change-aware validation, and APK build all pass on the final main SHA.


### 2026-12-05 — Inventory lineage and replenishment transaction certification

- Current `main` SHA: `1afe379d14dbaa9f549e60c199695f14a6685b06`.
- Added task/outbox lineage enforcement: persisted task identity, branch, originating user, entity type, operation, and payload lineage must match before a task mutation and outbox insert can commit.
- Added regression coverage for cross-branch outbox rejection and stale persisted task branch rejection; invalid operations leave the persisted task and outbox unchanged.
- Added a database-backed replenishment decision test covering the atomic commit of the inventory preference, completed review task, and both outbox records. A stale retry is rejected without overwriting the committed policy or creating duplicate outbox rows.
- Added inventory image upload validation: allowlisted JPEG/PNG/WebP/GIF MIME types, reject empty and oversized uploads, and align the client 9 MiB ceiling with the Firebase Storage rules' under-10-MiB limit.
- Firebase Storage rules now explicitly allow only JPEG, PNG, WebP, and GIF.
- All four required workflows passed against the same current SHA:
  - Android unit tests: run `47446750596`.
  - Full Regression Suite: run `47446750788`.
  - Change-Aware Validation: run `47446750636`.
  - Build Android APK: run `47446750607`.
- The successful APK workflow confirms a debug APK was built; device installation and end-to-end device acceptance have not yet been performed.

### Newly confirmed release blocker — backend identity contract

- Android production authentication returns a Firebase Authentication ID token (`FirebaseAuthDataSourceImpl.getIdToken`).
- The trusted backend currently authenticates application requests using its own HS256 JWT verifier and an in-memory `ServerTenantDirectory`; the production application constructs `CarefluxServerAuthenticator()` without a Firebase ID-token verifier or a durable tenant-directory adapter.
- Therefore the Android Firebase ID token is not demonstrably accepted by the production backend authentication contract. The backend's production tenant directory also needs a durable, authoritative source for organization, role, and branch membership.
- Do not expose Cloudflare R2 signed-upload routes or other new mobile-facing privileged endpoints until this contract is corrected and tested end-to-end. R2 credentials must remain server-side; the Android app must receive only short-lived, narrowly scoped upload authorizations.
- Next action: implement and test a production Firebase ID-token verification path plus authoritative server-side organization/branch membership resolution, while preserving existing HS256 test/development flows where explicitly required. Then add endpoint-level unauthorized, revoked-user, wrong-branch, and valid-member tests before wiring R2.


### 2026-12-05 — Branch-task listener fail-closed correction

- Finding: `observeBranchOperationTasks("")` previously created an unfiltered Firestore collection listener. The API defaulted the branch ID to an empty string, so a caller that had not resolved its active branch could subscribe to task records across branches (subject to the Firestore rules and client authorization).
- Correction: operation-task observation now requires a nonblank branch ID. A missing/blank branch emits an empty list and waits for cancellation; it never constructs an unfiltered query. A valid branch always uses `whereEqualTo("branchId", branchId)`.
- Added unit coverage for empty, whitespace-only, newline, and valid branch identifiers.
- Commits: implementation `15a15e22062a9adfee08e1d9b32a9832af3b0310`; regression test `1ec81fa5cc8f51b01aa24d5dfd411f1ace142de5`.
- The first workflow run for the implementation commit was cancelled when the next commit was pushed; it is not counted as a pass or failure. Full verification for the current `main` head is required before this finding is marked verified.
