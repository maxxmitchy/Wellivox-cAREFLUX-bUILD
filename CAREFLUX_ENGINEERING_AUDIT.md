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

---

# 2026-12-18 — Consolidated Cross-Repository Audit & Development Baseline

**Status:** Current decision baseline; supersedes earlier status summaries in this document where they conflict.
**Primary repository:** `maxxmitchy/Wellivox-cAREFLUX-BUILD` — Android pharmacy operations application and Kotlin/Ktor trusted professional/messaging backend.
**Companion repository:** `maxxmitchy/careflux-consumer` — customer-facing React/TypeScript web application and Node/Express trusted customer/pharmacy API.
**Careflux Android main:** `f61967a0ff47d0941bcb517a9c45c71e410b7a28` (observed current main HEAD).
**Careflux Consumer main:** `fda3f26961f8d60d6fa2731cb57eedf1125451b0` (observed current main HEAD).
**Audit method:** Cross-repository source and documentation inspection through GitHub. This is not a live Firebase deployment, emulator security run, production traffic test, or device acceptance test.

## 1. Critical correction: Careflux is a two-repository product

The Careflux Android repository and Careflux Consumer repository are not independent products. They are two applications in one pharmacy/customer ecosystem and must be audited, designed, tested and released with their integration contracts in view.

### Repository responsibilities

| System | Repository | Primary responsibility |
|---|---|---|
| Pharmacy operations | `Wellivox-cAREFLUX-BUILD` | Android/Kotlin pharmacy operations, POS, dispensing, stock and batch authority, Room offline store, durable sync outbox, Firestore synchronization |
| Trusted professional backend | `Wellivox-cAREFLUX-BUILD/backend` | Kotlin/Ktor service for professional workflows and provider-neutral messaging |
| Customer application | `careflux-consumer` | React/TypeScript customer web experience |
| Customer and pharmacy API | `careflux-consumer/server` | Node/Express API for customer identity, marketplace, customer orders, prescription upload/review and pharmacy promotion workflows |
| Shared cloud data | Shared Firebase/Firestore project | Cross-application records and projections governed by explicit contracts and server-side authorization |

These boundaries are intentional. The Ktor backend and the Consumer Node API are separate services with different responsibilities; they must not be conflated or casually merged.

### Shared data and trust boundaries

- Android remains authoritative for physical pharmacy operations, stock deductions, dispensing, batch/expiry records and the offline Room ledger.
- Firestore is the shared cloud source of truth for synchronized pharmacy records and cross-application projections.
- Consumer must read only customer-safe marketplace projections and must not become an independent authority for physical stock.
- Customer and pharmacy actions requiring trust must pass through the Consumer API or another explicitly designated trusted service; browser code must not gain direct authority over pharmacy inventory.
- Android's `CAREFLUX_CONSUMER_API_URL` is an intentional integration dependency, not evidence that the Consumer API is absent.
- Consumer API contracts must be versioned, documented and tested against Android request/response models.
- Shared Firestore schema changes, security rules and Storage paths require coordinated review across both repositories.

### Important correction to the earlier audit

The earlier single-repository audit described prescription-review and promotion API dependencies as disconnected/external APIs. That description was incomplete and is superseded here.

The Android app contains dedicated clients:
- `CarefluxPharmacyPrescriptionApi.kt`
- `CarefluxPharmacyPromotionApi.kt`

The Consumer repository contains the Express API, pharmacy prescription-review router, customer prescription upload workflow, and documented promotion publishing contract. The Consumer API mounts the pharmacy prescription-review route under `/api/pharmacy/v1/prescriptions/reviews`. The prescription workflow includes Firebase ID-token verification, branch membership checks, pharmacist-role checks, signed document access and decision handling.

Therefore, these features are cross-repository integrations. They are not simply missing. Their remaining risks concern deployment/configuration, end-to-end contract verification, shared Firebase configuration and production acceptance.

The customer-order reservation workflow is different: the Consumer repository's `CUSTOMER_ORDER_STOCK_RESERVATION_CONTRACT.md` explicitly records that authoritative reservation and Android/POS integration remain incomplete and launch-disabled. This is a genuine cross-application launch blocker.

## 2. Reconciled audit: what both audits agree on

The independent Gemini audit and the earlier source-level audit converge on these priorities:

1. Preserve the Room + durable outbox + Firestore architecture; do not rewrite it or add a second authoritative database.
2. Treat tenant authorization and branch isolation as a release-blocking security boundary.
3. Fix the production Ktor backend's registration-store wiring and webhook secret configuration.
4. Treat clinical data integrity and clinical alert correctness as safety-critical.
5. Add runtime Firestore/Storage rules tests to CI; source-text grep tests are not adequate.
6. Enable Room schema export and establish migration verification.
7. Decompose oversized Android classes incrementally, not through a rewrite.
8. Review stock-intake/inventory PR work only after its transaction, identity and migration behavior is proven.
9. Complete the Android–Consumer contracts and reservation/POS lifecycle before enabling customer order acceptance.
10. Treat the pharmacy directory, Nigerian commercial workflows and network features as staged product work after foundational safety gates.

## 3. Independently rechecked findings

The following items were re-opened in the current GitHub main branches during this reconciliation.

### CF-SEC-001 — P0: fail-open approval semantics permit unauthorized branch access

**Status: Confirmed source defect; immediate blocker.**

Evidence:
- `firestore.rules`: `isApprovedProfile(profile)` treats a missing or null `isApproved` field as approved.
- `registered_pharmacists/{uid}` creation permits a self-created profile that omits `isApproved`, provided the other create conditions pass. A user can provide a target branch ID that exists.
- `storage.rules`: missing `isApproved` is also accepted.
- `FirestoreBackendUserDirectory.kt`: `profile.getBoolean(FIELD_IS_APPROVED) ?: true` repeats the fail-open default.

Required action:
- First audit existing production profiles and define a safe, reversible legacy-account migration.
- Backfill explicit approval only for accounts whose approval can be independently established from trusted records.
- Require explicit `isApproved == true` in Firestore, Storage and backend authorization.
- Make self-registration create a pending/unapproved profile and prevent the user from selecting or self-assigning an existing branch without a verified invitation/approval flow.
- Add emulator attack tests proving a newly authenticated user cannot self-approve or read/write another branch's data.

Do not deploy stricter rules before the legacy account migration and recovery procedure are ready.

### CF-SEC-002 — P0: WhatsApp webhook secret fallback and inconsistent configuration

**Status: Confirmed source defect; production must fail closed.**

Evidence:
- `BackendServerConfig.WHATSAPP_WEBHOOK_SECRET` falls back to a hardcoded default secret.
- Production configuration validation does not require a webhook secret.
- The two aliases `/webhook/whatsapp` and `/whatsapp/webhook` use the shared fallback-capable authenticator.
- `ProfessionalInboxRoutes.kt` reads a separate `CAREFLUX_WHATSAPP_WEBHOOK_SECRET` environment variable.

Required action:
- Define one canonical inbound webhook route and one canonical secret/configuration contract.
- Remove all hardcoded production fallbacks.
- Fail startup or disable the webhook route safely when production configuration is absent.
- Prefer provider signature verification (HMAC over the raw body, timestamp/replay protection and constant-time comparison) when a real provider is selected.
- Keep messaging provider-neutral and do not reintroduce Twilio.
- Add production-mode tests for missing, wrong, replayed and valid signatures.

### CF-BE-003 — P0/P1: production registration service is constructed but not injected

**Status: Confirmed wiring defect; verify runtime impact with integration test.**

Evidence:
- `CarefluxBackendApplication.kt` constructs a production `FirestoreProfessionalRegistrationStore` and a `ProfessionalRegistrationService` using that store.
- The subsequent `createCarefluxServer(...)` call does not pass `professionalRegistrationService`.
- `createCarefluxServer` therefore uses its default `ProfessionalRegistrationService()` instead of the production instance.

Required action:
- Inject the exact production registration service into the server.
- Ensure the workflow service and HTTP registration routes use the same Firestore-backed store instance.
- Fail production startup if a file-backed or in-memory registration store is selected.
- Add an application-composition test that exercises the real production wiring, not only a test-created server with manually supplied dependencies.

### CF-DB-004 — P1: Room schema export disabled

**Status: Confirmed source configuration; migration risk requires full historical verification.**

Evidence:
- `PharmacyDatabase.kt` is at schema version 83 and declares `exportSchema = false`.

Required action:
- Enable schema export through the configured KSP/Room schema location.
- Commit the current schema baseline.
- Add MigrationTestHelper coverage for supported upgrade paths and legacy data fixtures.
- Investigate the reported migration gaps and legacy-row failure paths before deciding which migrations need repair.
- Do not claim historical migration safety solely from a successful fresh-install test.

### CF-CI-005 — P1: security rules tests are not part of the verified CI gate

**Status: Confirmed gap in inspected workflow configuration.**

The repository contains Firestore/Storage rules test suites, but the inspected backend validation workflow runs the Kotlin backend build inside the Firestore emulator; it does not itself execute the Node `@firebase/rules-unit-testing` suites. The Android workflow also does not provide evidence that those suites are run.

Required action:
- Add a dedicated CI job that runs all maintained Firestore and Storage rules test suites against local emulators.
- Include cross-tenant self-approval, branch boundary, consent, device, clinical audit immutability, POS claim lock, laboratory upload and Expiry Rescue cases.
- Ensure the job fails if tests are skipped, no test reports are produced, or the emulator is unavailable.
- Remove duplicate or stale rules test suites only after consolidating their unique coverage.

### CF-INT-006 — P1: customer-order stock reservation is not yet safe end-to-end

**Status: Confirmed cross-repository launch blocker from Consumer's explicit architecture contract.**

The Consumer contract states that current order submission revalidates availability but does not reserve stock. The Android POS independently commits local Room batch deductions and outbox records. A remote order hold that the Android POS cannot reliably observe and consume can be oversold by another device, especially when offline or stale.

Required action:
- Keep customer order acceptance/reservation launch flags disabled.
- Implement an authoritative branch- and batch-scoped reservation transaction in Consumer's trusted API.
- Add reservation projections and explicit conflict/reconciliation states to Android.
- Prevent walk-in POS from consuming reserved quantities according to a formally defined online/offline safety policy.
- Consume the exact reservation atomically with POS dispensing; release it exactly once on valid rejection/cancellation/expiry.
- Prove concurrency, idempotency, interrupted-network and stale/offline-device behavior before enabling the feature.

### CF-INT-007 — P1: Consumer API configuration and staging acceptance are not certified

**Status: Implemented integration surface; deployment/runtime verification outstanding.**

Evidence:
- Android API clients require `CAREFLUX_CONSUMER_API_URL`.
- Consumer's API is a separate Express service with Firebase Admin/Firestore dependencies.
- Consumer's promotion contract states that API origin, shared Firebase Admin credentials, Storage/Firestore rules deployment and staging verification remain operational requirements.
- The latest observed Consumer main commit is `fda3f26961f8d60d6fa2731cb57eedf1125451b0`; its latest observed quality-gate run on 18 November 2026 concluded failure. No newer Consumer workflow run was visible in the inspected run history.

Required action:
- Verify the actual failure reason and rerun Consumer CI from current main.
- Establish a deployable Consumer API environment and health/readiness checks.
- Verify environment variables, Firebase project, Storage bucket, Admin credentials and Android API origin without exposing secrets.
- Run staging contract tests from Android against Consumer API.
- Maintain a compatibility matrix for API version, Android app version and Firestore schema version.

## 4. Gemini findings requiring focused reproduction before implementation

Gemini's audit reports the following additional defects. They are important, but they must be reproduced against current main before being treated as confirmed or assigned implementation work. The line references below are from Gemini's supplied independent report, not a claim that every path was re-executed in this reconciliation.

| Finding | Reported severity | Required next verification |
|---|---|---|
| Expiry Rescue expiry type mismatch and partial-sale inequality | P1 | Firestore emulator tests for full and partial sales, settlement, expiry and transaction retries |
| Solo pharmacists rejected by backend branch-derived `isActive` | P1 | Auth integration tests for approved solo, branch-linked and suspended profiles |
| Android/Backend consultation DTO field mismatch drops high-risk flags | P1 | Contract test using exact backend JSON and Android Moshi adapter |
| PatientIntelligence numeric parsing creates false BP/Hb alerts and overwrites `Customer.notes` | P1 | Reproduce with normal BP, dates, drug strengths, normal Hb, negated history and notes-preservation tests |
| Gemini key shipped in Android and background AI branch ID mismatch | P1 | Inspect release APK/configuration, verify current model ID, trace String branch IDs through worker/validator |
| Other Firestore rule flaws: consent `||`, device writes, mutable clinical audit, permissive admin audit and dispense-item delete | P1 | Reproduce each with emulator tests and synthetic users |
| Storage accepts active-content MIME types and permits inappropriate clinical document deletion | P1 | Emulator upload/delete matrix and safe document validation tests |
| Backend idempotency fingerprint, unauthenticated audit writes, document ID path validation and blocking I/O | P2 | Focused unit, HTTP integration, concurrency and load tests |
| Main-thread WorkManager blocking and unfiltered Firestore fallbacks | P2 | Trace call sites, add blank-branch tests and StrictMode/performance validation |
| DDI coverage/substring/negation issues | P2 | Curated Nigerian formulary benchmark reviewed by licensed pharmacists |
| Template application ID, production simulation controls and scraper artifacts | P2 | Verify release configuration, production UI build and repository ownership |
| Very large ViewModel/Activity/DAO/worker classes | P1 architectural risk | Re-measure current line counts and extract only behind characterization tests |

Do not batch-fix all these reports without reproductions. Fix security and clinical-safety defects first, then add regression coverage before refactoring.

## 5. Cross-repository contracts that must be treated as first-class engineering artifacts

Maintain and reconcile these Consumer architecture documents with Android source:

- `docs/architecture/PRESCRIPTION_REVIEW_WORKFLOW_CONTRACT.md`
- `docs/architecture/PHARMACY_PROMOTION_PUBLISHING_CONTRACT.md`
- `docs/architecture/CUSTOMER_ORDER_STOCK_RESERVATION_CONTRACT.md`
- `docs/architecture/CUSTOMER_ORDER_API_CONTRACT.md`
- `docs/architecture/PHARMACY_ORDER_HANDOFF_CONTRACT.md`
- `docs/architecture/FIRESTORE_SOURCE_OF_TRUTH.md`

Required contract checks:
1. Firebase identity and verified role.
2. Branch and pharmacy ownership resolution.
3. Stable inventory parent identity (`globalId`) versus device-local Room IDs.
4. Batch identity and saleability.
5. DTO field names, required/optional fields and error semantics.
6. Idempotency keys and retry behavior.
7. Firestore document paths and Storage object paths.
8. Customer-safe versus pharmacist-only data.
9. Feature flags and launch-disabled states.
10. Version compatibility and migration sequencing.

Add automated cross-repository contract fixtures or a shared versioned schema package where it reduces drift without coupling the applications' release cycles unnecessarily.

## 6. Consolidated development programme — recommended order

This is the agreed working roadmap. It replaces the earlier suggestion to start with PR #121 immediately. PR #121 remains important, but security, clinical safety and integration correctness take precedence.

### Phase 0 — Establish a two-repository release baseline

**Goal:** Make both repositories auditable and reproducible before further feature expansion.

Deliverables:
- Record exact main SHAs for both repositories in the release/audit record.
- Run and repair Consumer quality gate; document the exact cause of its latest failure.
- Re-run Careflux Android CI on the current main SHA when new changes are made; historical green runs are not evidence for later commits.
- Verify Android API origin and Consumer deployment configuration.
- Map all Android → Ktor and Android → Consumer API dependencies.
- Create an integration test matrix covering auth, branch selection, API contracts, Firestore and Storage.

Exit criteria:
- Both repositories have reproducible green required CI.
- Every production endpoint has an owner, base URL, auth contract and health/readiness check.
- No unresolved mismatch between documented and implemented cross-repository contracts.

### Phase 1 — P0 security and trusted backend stabilization

**Goal:** Close confirmed privilege-escalation and production trust defects.

Deliverables:
- Safely migrate legacy approval records and make approval checks fail closed across Firestore, Storage and Kotlin backend.
- Correct pharmacist self-registration and branch invitation/approval.
- Remove production webhook secret defaults and unify webhook authentication configuration.
- Inject the Firestore-backed registration service into the production Ktor server.
- Verify registration, verification and workflow services share the same persistent store.
- Add emulator and Ktor integration regression tests.

Exit criteria:
- Synthetic unauthorized user cannot self-approve or access another branch.
- Missing production webhook configuration fails closed.
- Production registration persists in shared Firestore across restarts and replicas.
- No production endpoint uses a default or in-memory/file-backed trust store unintentionally.

### Phase 2 — Clinical safety and authorization integrity

**Goal:** Prevent incorrect clinical alerts, lost escalations and unauthorized modification of clinical records.

Deliverables:
- Reproduce and fix consultation DTO contract drift.
- Reproduce PatientIntelligence parsing and notes-overwrite defects; move structured data into explicit schema with migration and sync.
- Review role permissions for patient records, laboratory records, receipts and audit logs.
- Validate lab document upload and access controls.
- Review DDI matching and clinical data structures with qualified Nigerian pharmacists.
- Remove unsupported commercial/clinical AI fallback claims.

Exit criteria:
- High-risk escalation survives backend serialization and displays in Android.
- Normal measurements and unrelated numbers do not trigger clinical alerts.
- Existing patient notes survive structured intelligence updates.
- Clinical audit records are append-only and access-controlled.
- No clinical rules are activated without clinical review and curated tests.

### Phase 3 — Rules, Room migrations and CI reliability

**Goal:** Make regression gates capable of catching the defects found in this audit.

Deliverables:
- Run all Firestore/Storage emulator rule suites in CI.
- Add exploit/regression tests for every P0/P1 rule finding.
- Enable Room schema export and add migration verification.
- Repair change-aware validation so backend changes execute backend tests.
- Correct test selection so newly added suites cannot silently be omitted.
- Add Android–Consumer DTO/contract tests.
- Add Android release/R8 smoke build.
- Verify backend emulator suites execute zero skipped tests in CI.

Exit criteria:
- Rules, backend, Android, Consumer and release checks are all required and green.
- Test reports prove suites actually ran; zero silent skips.
- Historical Room migration paths are documented and tested for supported versions.

### Phase 4 — Inventory, receiving and Operations integrity

**Goal:** Make core pharmacy stock operations dependable before extending marketplace promises.

Deliverables:
- Reconcile remaining outbox lineage/transaction helper callers.
- Review inventory parent versus physical batch identity.
- Audit stock intake, receiving, FEFO, stock adjustments, transfers, cycle counts and ledger reconciliation.
- Review and then selectively rebase/rework PR #121.
- Verify task assignment/claiming and cross-device notification actions.
- Ensure local success, pending sync and confirmed cloud success are distinct states.

Exit criteria:
- Every stock mutation is atomic locally and durably represented in the outbox.
- Duplicate/retried events cannot double-adjust stock.
- Batch quantities and parent aggregates reconcile.
- Cross-device task ownership and stock intake pass concurrency tests.

### Phase 5 — Complete Consumer prescription, promotion and marketplace operations

**Goal:** Make existing Android–Consumer functionality reliably deployable without duplicating pharmacy authority.

Deliverables:
- Verify prescription upload, pharmacist review, signed document retrieval and decision flows end-to-end.
- Verify promotion submission, quota, image storage, admin review and customer publication.
- Fix any Consumer CI/test failures and deployment blockers.
- Verify the pharmacy directory and marketplace read projection against actual shared Firestore records.
- Keep customer-order acceptance disabled until Phase 6 is complete.

Exit criteria:
- Staging tests prove the Android clients can use the deployed Consumer API.
- Prescription and promotion permissions are branch/pharmacy scoped.
- Retry and idempotency behavior survives app restart and lost HTTP responses.
- Customer-visible data contains only approved, eligible fields.

### Phase 6 — Customer order reservation and POS handoff

**Goal:** Safely connect Consumer customer orders to Android dispensing.

Deliverables:
- Implement authoritative reservation records and per-batch contention/versioning in Consumer API.
- Add Android reservation projection and POS allocation enforcement.
- Define online/offline checkout behavior when reservation state is stale or unavailable.
- Implement accept, reject, cancel, expire, release, consume and reconciliation transitions.
- Add cross-device and interrupted-network tests.

Exit criteria:
- Competing customer orders cannot reserve the same final units.
- Walk-in POS cannot silently consume held stock.
- Dispensing consumes the exact reservation once.
- Failed sync is visible as reconciliation, never false completion.
- Feature flags remain off until all acceptance tests pass.

### Phase 7 — Nigerian pharmacy commercial and regulatory capabilities

**Goal:** Close the practical operating gaps for Nigerian community pharmacies.

Prioritize in this order:
1. Multi-unit inventory conversion (carton/box/blister/card/tablet) using canonical base dispensing units.
2. Cash, bank transfer, POS terminal and customer-credit reconciliation; split tender and shift close.
3. NAFDAC registration/batch capture and recall traceability.
4. PCN license and premises/superintendent verification.
5. Controlled medicines/poisons register with immutable audit and dual authorization, following specialist legal review.
6. Supplier landed cost, price history, returns and credit notes.
7. HMO/NHIA payer and copay/claims workflows.

Do not invent legal requirements or activate controlled-drug workflows without Nigerian regulatory and pharmacy counsel review.

### Phase 8 — Professional network, Rescue and verified directory

**Goal:** Deliver the network value proposition after authorization and inventory integrity are proven.

Deliverables:
- Cloud-backed, verified pharmacy directory.
- Solo/locum pharmacist authorization and referral loop.
- Expiry Rescue sale/settlement correction and reconciliation.
- B2B dispute/payout workflow.
- Provider-neutral messaging adapter, selected only after provider, cost and Nigeria delivery requirements are evaluated.

### Phase 9 — Safe AI and scale readiness

**Goal:** Add useful intelligence without compromising privacy, clinical trust or operational reliability.

Deliverables:
- Remove client-bundled AI secrets; mediate inference server-side or use an approved protected integration.
- Fix branch identity and deterministic validation.
- Use inventory/sales evidence for operational insights; remove brand-biased fallback scripts.
- Human approval for clinical notes and outbound patient communication.
- Observability, PHI-scrubbed telemetry, rate limiting, backup/restore drills, NDPA readiness and external penetration testing.
- Optimize Firestore reads, pagination/delta sync, low-data operation and low-end Android performance.

## 7. Work that may proceed in parallel

After Phase 1's security changes are merged and protected by emulator tests:
- Room schema export/migration preparation can proceed alongside backend CI hardening.
- Consumer CI repair can proceed independently, provided shared Firestore schema/rules are not changed unilaterally.
- Clinical DTO and parser tests can be prepared while security rules are being hardened.
- PR #121 can receive a read-only diff review and test-plan preparation, but should not be merged before its transaction and authorization gates pass.
- Nigerian UOM, payment reconciliation and HMO requirements can be product-designed, but schema implementation should wait for Room migration discipline and inventory ledger decisions.

Do not run parallel changes against the same Firestore rules, shared DTOs, Room schema or inventory ledger without explicit ownership and integration sequencing.

## 8. Immediate next actions

1. Fix CF-SEC-001 with a verified legacy-account migration plan and emulator regression tests.
2. Fix CF-SEC-002 and CF-BE-003 in the Ktor backend.
3. Reproduce the reported clinical safety and Expiry Rescue defects; fix confirmed issues.
4. Add mandatory Firestore/Storage rules tests to CI.
5. Re-run and repair Consumer quality gate; verify the deployed API configuration.
6. Enable Room schema export and migration tests.
7. Only then make a merge decision on PR #121 and proceed with stock-intake hardening.

## 9. Release and audit discipline

For every implementation phase, update this document with:
- Repository and branch.
- Base and resulting commit SHAs.
- Exact files changed.
- Confirmed findings fixed.
- Tests actually executed and their totals.
- CI run URLs and conclusions.
- Emulator/staging/device evidence.
- Known skipped tests and why.
- Remaining risks and rollback/migration notes.

A green build is not proof of cross-repository integration. A successful API unit test is not proof of shared-Firebase staging. A local Room save is not proof of cloud synchronization. A customer order is not a reservation, POS sale, payment or completed dispensing event.

**Current decision:** Stabilize security, clinical correctness, CI and the two-repository integration before starting broad new feature development. Preserve the existing architecture and deliver incremental, testable changes.
