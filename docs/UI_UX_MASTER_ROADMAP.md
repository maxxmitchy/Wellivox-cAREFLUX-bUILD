# Careflux UI/UX Master Roadmap & Progress Checkpoint

Last verified repository baseline: `4e1676c02abf6504c659eb4d5f505bc187f5a0df`

## Overall position
- Full UI/UX program: approximately 60–65% complete.
- Core pharmacist experience (Home + Dispense + Stock + Patients + Communication): approximately 75–80% complete.
- These are planning estimates, not test metrics.

## Completed substantially
1. UX foundation — ~95%
2. Design system — ~75–80%
3. Auth/onboarding — ~80%
4. Home/Operations — ~75–80%
5. Dispense/POS — ~80–85%
6. Inventory — ~80–85%
7. Patients/Clinical — ~70–75%
8. Communication — ~75–80%

Core workflows:
- Inventory: Find → Understand → Act → Verify
- Dispense: Find → Select → Review → Customer → Payment → Confirm → Receipt
- Patients: Find → Understand → Act → Document → Follow Up
- Communication: Identify → Review → Compose → Approve → Send → Verify

## Immediate next phase: UI/UX-09 — Offline / Synchronization UX
This is the next implementation phase.

Non-negotiable truthfulness:
- Online ≠ synced.
- Saved locally ≠ server confirmed.
- Queued ≠ sent.
- Sent ≠ delivered.
- UI-generated timestamps must not masquerade as authoritative timestamps.
- Never fabricate sync, remote-result, or completion state.

Required vocabulary:
SYNCED, SYNCING, OFFLINE, SAVED ON DEVICE, SYNC PENDING, SYNC FAILED, REQUIRES CONNECTION.

Important states:
- ONLINE + SYNCED
- ONLINE + SYNCING
- ONLINE + SYNC FAILED
- OFFLINE + NO PENDING
- OFFLINE + PENDING
- OFFLINE + SYNC FAILURE

Reuse existing connectivity, Room, outbox, sync, reconciliation, retry and idempotency architecture. Do not create a second sync engine/outbox/repository or direct Compose-to-network paths.

Preserve auth, tenant/branch isolation, lineage, outbox/idempotency, communication approval, POS/financial integrity, inventory integrity, and explicit external Patient lookup.

Never reintroduce automatic external Patient lookup.

## After UI/UX-09
### Phase B — Core-shell consolidation
Unify Home, Dispense, Stock, Patients and Communication into one coherent Careflux application: navigation, branch context, connectivity language, loading/error/success states, search, dialogs/sheets, typography/status language, patient identity hierarchy, action hierarchy, accessibility, and consistent offline behavior.

### Phase C — Procurement / Supply
Redesign procurement as an operational Supply Workspace connected tightly to Stock: low stock, reorder, suppliers, purchase orders, pending receipts, receiving, supplier history.

### Phase D — Notifications / Tasks
Unify Needs Attention, My Work, actionable notifications, acknowledged/resolved states, and accountability.

### Phase E — Branch / Team / Admin
Redesign around operational accountability rather than CRUD: responsibility, tasks, approvals, branch context, access, organization/configuration, integrations, audit.

### Phase F — Analytics
Decision-oriented management UX: sales, margin, stock value, dead stock, near-expiry exposure, movers, refill activity, procurement performance, branch comparison, workload.

### Phase G — AI integration
Embed intelligence inside Home, Stock, Patients, Dispense, Supply and Communication rather than creating an isolated AI dashboard.

## Final phase — UI/UX Production Audit
Walk through as pharmacist at counter, pharmacist doing stock, pharmacist reviewing a patient, pharmacist communicating, and branch manager.

For every workflow verify: find it, understand it, act, UI tells the truth, offline behavior, failure behavior, recovery, actual completion, and proof/auditability.

Then perform final accessibility, visual consistency, interaction/motion, keyboard/IME, loading/empty/error, tenant/branch presentation, offline/sync truthfulness, end-to-end coherence and production-readiness audits.

## Architectural observation
The repository currently contains two UI generations:
- Newer operational architecture: Home, Dispense, Stock, Patients, Communication, Careflux navigation/components.
- Older large legacy surfaces: Patients/Customers legacy UI, Branch/Team, Procurement, Analytics, Admin, AI and other feature tabs.

Do not keep adding isolated screens indefinitely. The newer operational architecture should become the coherent application shell, followed by deliberate consolidation.

## Working method
- Assistant independently audits the repository and decides WHAT/WHY.
- Gemini implements HOW only.
- Assistant independently verifies the resulting repository and exact SHA.
- Do not ask Gemini for a separate audit/research/ideation phase.
- Do not make unnecessary commits when the repository already satisfies the requirement.
- CI is change-aware: focused/relevant CI for small changes; full application suite only when explicitly requested or for major/release/full-regression validation.
