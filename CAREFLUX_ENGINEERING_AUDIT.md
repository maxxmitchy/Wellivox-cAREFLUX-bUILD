# Careflux Engineering Audit & Stabilization

**Repository:** `maxxmitchy/Wellivox-cAREFLUX-BUILD`
**Working branch:** `main`
**Latest implementation commit:** `d76548f56904f70eb7b2a2c2da01a5e416defb87`
**Status:** In progress — not release-certified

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
| CI-002 | P1 | Full regression's sequential steps skipped backend and APK checks after Android failures | Added `if: !cancelled()` to suite summary, backend build, APK build and APK verification in `df9a6cc9e36abfb230290b1c8322d664486e8c3b`. A failure still fails the overall job, but later evidence is collected. | Fixed in code; workflow rerun pending |
| INV-001 | P1 | Price verification previously persisted inventory and task/outbox in separate Room transactions; task helper could silently return on missing lineage | Added DAO transaction `updateInventoryPriceAndTaskWithOutboxes`, repository operation, and ViewModel integration. Both outbox rows share one transaction ID; stale completed tasks are rejected. Commits `ca57df666b7e601b9e3b91ee579334ac32657be3`, `73bb1d3b84c7e1794d2c0ec7fc8af51f127a6f1e`, `bca6d25998be3510e8db86ff3be5b40ba3cbd1af`, `c1220f88b238257fabf164e893d405e2e2f7ba1f`, `18d7b7dd4604f10748acecba4233956b8c541df6`. The transaction now also verifies the persisted task-to-item link and checks that both outbox payloads match the committed entities. | Fixed in code; regression run pending |
| INV-002 | P1 | Stock-intake test fixture did not establish the local branch membership required by startup authorization and used blank inventory global IDs | Seeded an active local user and branch membership; assigned stable global IDs to stock-intake fixtures in `3afa9850adbffab38de46711f6e69b0f92edf637`. Added atomic price transaction and stale retry regression in `d409a5c2aa54f425d850f48ab18637ce9f11ab07`. CI caught suspend repository calls outside a coroutine in setup; corrected by wrapping the seed operation in `runBlocking` in `d76548f56904f70eb7b2a2c2da01a5e416defb87`. | Fixture corrected; rerun required |
| SEC-001 | P1 | Internal alarm receiver was externally exported despite receiving an app-specific alarm action | Set `AlarmAndBootReceiver` to `exported=false` in `613f1991d31c733b37231b2a280c88be38911313`. System boot/package-replaced broadcasts and app-created explicit alarm PendingIntents remain the intended entry points. | Fixed in code; build verification pending |
| SEC-002 | P1 | Firebase messaging service was externally exported | Set `MyFirebaseMessagingService` to `exported=false` in `613f1991d31c733b37231b2a280c88be38911313`, matching Firebase's official Android manifest guidance: https://firebase.google.com/docs/cloud-messaging/android/receive-messages | Fixed in code; build verification pending |
| SYNC-001 | P2 | CloudSyncWorker caught `Throwable`, which can swallow coroutine cancellation and fatal JVM errors | Rethrow `CancellationException`; catch recoverable `Exception` only in `93dc3ba0db41617b79f1dfb6dca8ae0d266fb324`. | Fixed in code; test/build verification pending |
| INV-003 | P1 | Shared task outbox helper still silently returns for missing branch/user lineage; multiple non-price workflows call it and some continue to log/report success | Price verification bypasses the helper and is atomic. Audit all remaining call sites and change the helper contract to explicit failure with caller handling. | Open; next transaction-integrity workstream |
| INV-004 | P1 | Replenishment decision persists the inventory preference and task completion in separate transactions | `resolveReplenishmentDecision` saves the inventory/outbox first and then calls the shared task helper. Convert this to one inventory+task+outbox transaction and certify retry behaviour. | Open; next transaction-integrity workstream |
| CI-003 | P2 | Rapid pushes created many overlapping historical workflow runs and queued duplicate validation | Added branch-scoped `cancel-in-progress` concurrency to Android unit tests, full regression, and change-aware validation in `ecd375802c76ff851e8e6817092478f47ebc898d`, `ec3491ea4a40684e8ae135b7f67b82c173ec0af7`, `161888e275cdb0ef58ef99e994392e9eb0f4d462`. | Fixed for future runs; current historical queue still draining |
| DB-001 | P2 | Room schema export is disabled | `PharmacyDatabase.kt` still has `exportSchema = false`; enable only together with KSP schemaLocation and committed generated schema history. | Open |
| ARCH-001 | P2 | Very large ViewModel and Activity concentrate unrelated feature responsibilities | `PharmacyViewModel.kt` (13k+ lines), `MainActivity.kt` (7k+ lines). Extract feature boundaries incrementally without a rewrite. | Open |
| GOV-001 | P2 | GitHub `main` branch currently has no branch protection or required status checks | Repository branch metadata reports `protected=false`. Configure required checks only after the final workflow check names are stable and green. | Open |
| SEC-003 | P2 | Firestore and Storage rules require broad authorization regression coverage | Reviewed both rulesets: no catch-all wildcard allow rule was found; branch-scoped and role-scoped matches are present. Emulator regression remains required before release. | Review complete; test certification pending |

## Change log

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

## Verification ledger

| Verification | Required evidence | Current state |
|---|---|---|
| Android unit tests | JDK 21; JUnit XML; zero failures/errors/skips | Failed on `ffaf9a8`: Kotlin test compilation rejected two suspend calls in `@Before`; fixed on `d76548f`; fresh run not yet observed |
| Full regression | Android + backend + Firestore integration + APK | On `ffaf9a8`, Android test compilation failed; backend/Firestore validation passed; Debug APK built and passed verification; upload was skipped because the workflow was interrupted during cleanup. Rerun required on `d76548f` |
| Change-aware validation | Selector harness and selected test/build tasks | On `ffaf9a8`, selector harness passed; focused Gradle tests failed at the same Kotlin compilation error. Rerun required on `d76548f` |
| Debug APK | Successful assemble and non-empty APK | Independent APK run on `ffaf9a8` succeeded; artifact `careflux-debug-apk` uploaded (run `47171532456`). Full-regression APK also built and verified, but upload was skipped after cancellation |
| Backend validation | Firestore emulator tests and JUnit XML | Full regression includes backend emulator suite; must verify report |
| Room migrations | Historical schema fixtures and migration tests | Not yet re-certified |
| Security | Branch isolation, session invalidation, exported component tests | Export declarations corrected; broader tests not yet re-certified |
| Outbox | Atomic persistence, idempotency, retry/recovery, branch isolation | Price verification hardened; full outbox suite not yet re-certified |

## Release gate

Do not mark this baseline production-ready until all required verification rows are backed by successful runs on the same final `main` SHA. Any skipped, missing, or infrastructure-blocked suite remains unverified.

## Next action

Validate `d76548f56904f70eb7b2a2c2da01a5e416defb87` with fresh Android unit, focused, full-regression, backend/Firestore, and APK checks. The preceding run exposed a test-fixture coroutine compile error; the fixture has been corrected. Only after a clean rerun should the next workstream address INV-003/INV-004, then Room schema export and remaining architecture/security certification.
