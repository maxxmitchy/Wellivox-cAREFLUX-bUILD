# Careflux Engineering Audit & Stabilization

**Baseline:** `main` at `8a80493abbd65376ae22ec68b9abcdb2404f1fb6` (PR #123 merge)
**Working branch:** `main`
**Status:** In progress — not release-certified

## Operating rules

1. Keep changes small, reviewable, and directly tied to a finding.
2. Preserve existing behaviour unless a tested correction requires changing it.
3. Do not merge unrelated open pull requests as part of this programme.
4. Treat Android, backend, database, security, and build verification as independent evidence.
5. A suite is green only when its tests actually execute, produce reports, and report zero failures/errors.
6. Never represent a local Room save as a confirmed cloud synchronization.
7. Update this document with commit SHAs, test evidence, remaining risks, and next action.

## Baseline findings

| ID | Priority | Finding | Evidence | Status |
|---|---|---|---|---|
| CI-001 | P1 | Android unit-test workflow used JDK 17 while Robolectric Android SDK 36 requires Java 21 | `.github/workflows/android-unit-tests.yml`; prior run 47166474579 | Fixed on main; rerun in progress |
| CI-002 | P1 | Full regression is a sequential job; an Android failure prevents backend validation from running | `.github/workflows/full-regression.yml` | Open |
| INV-001 | P1 | Price verification persists inventory and task/outbox in separate Room transactions; task helper can silently return on missing lineage | `PharmacyViewModel.verifyInventoryPrice`; `updateOperationTaskAndOutboxHelper` | Open |
| INV-002 | P1 | Stock-intake regression test failed at active-branch validation in the previous JDK 17 run; test fixture does not seed an authoritative local user/branch membership | `InventoryTransactionIntegrityCorrectionTest.setUp`; previous run 47166474579 | Revalidate under JDK 21; correct fixture without weakening authorization |
| DB-001 | P2 | Room schema export is disabled | `PharmacyDatabase.kt`, `exportSchema = false` | Open |
| SEC-001 | P1 | Exported boot/alarm receiver accepts a custom internal alarm action; review separation of system boot entrypoint and internal alarm receiver | `AndroidManifest.xml`, `AlarmAndBootReceiver.kt` | Open; design review required |
| SEC-002 | P2 | FCM service exported status needs validation against Firebase delivery requirements before changing | `AndroidManifest.xml`, `MyFirebaseMessagingService.kt` | Open; do not change without proof |
| ARCH-001 | P2 | Very large ViewModel and Activity concentrate unrelated feature responsibilities | `PharmacyViewModel.kt` (13k+ lines), `MainActivity.kt` (7k+ lines) | Open; incremental extraction only |

## Change log

### 2026-12-03 — CI-001

- Updated `.github/workflows/android-unit-tests.yml` to use Temurin JDK 21.
- Commit: `1761bead3402da7c4388d6185c8fdc81cb00d375`
- GitHub Actions run: [Android unit tests](https://github.com/maxxmitchy/Wellivox-cAREFLUX-BUILD/actions/runs/47169440772)
- Status at last check: in progress. No pass claim until completion and report inspection.

## Verification ledger

| Verification | Required evidence | Current state |
|---|---|---|
| Android unit tests | JDK 21; JUnit XML; zero failures/errors/skips | Running after CI-001 |
| Full regression | Android + backend + Firestore integration + APK | Previous run failed; rerun required |
| Backend validation | Firestore emulator tests and JUnit XML | Must run independently |
| Debug APK | Successful assemble and non-empty APK | Previous run failed; rerun required |
| Room migrations | Historical schema fixtures and migration tests | Not yet re-certified |
| Security | Branch isolation, session invalidation, exported component tests | Not yet re-certified |
| Outbox | Atomic persistence, idempotency, retry/recovery, branch isolation | Not yet re-certified |

## Release gate

Do not mark this baseline production-ready until all required verification rows are backed by successful runs on the same final `main` SHA. Any skipped, missing, or infrastructure-blocked suite remains unverified.
