# Careflux in the AI-Agent Era
## Product Direction, Architecture Principles, and Execution Roadmap

**Status:** Living strategy document  
**Repository:** `maxxmitchy/Wellivox-cAREFLUX-BUILD`  
**Production branch:** `main`  
**Purpose:** Preserve the strategic direction for Careflux so future product, engineering, UX, and AI decisions can be checked against the same source of truth.

> **North-star decision:** Careflux should become a pharmacist-first pharmacy operations platform that can safely work with AI agents—not merely a traditional pharmacy app with an AI chat feature. The pharmacist remains accountable and in control; agents operate through explicit permissions, reliable business workflows, and auditable boundaries.

This document records a direction and a plan. It is **not proof that every capability described below already exists or has been verified**. Before implementation, inspect the current code and tests. Mark capabilities as implemented only after evidence is available.

---

## 1. Are we building Careflux for the AI-agent era?

**Strategic assessment: not sufficiently yet; the foundation is promising, but agent-readiness must be designed and proven deliberately.**

Careflux has been shaped around real pharmacy operations: offline-first Android workflows, inventory and batch handling, stock reconciliation, ledger and synchronization concerns, tasks and approvals, procurement, patient-related workflows, and the Rescue Marketplace concept. Those operational capabilities are the right substrate for agents.

But an agent-ready product requires more than a model or chat screen. It needs trustworthy operational data, stable action interfaces, explicit authority, safe execution, recoverability, and a clear human-oversight experience. These must be verified end-to-end, especially across branches and devices.

### The distinction

| Traditional app with AI added | Agent-ready Careflux |
|---|---|
| AI answers questions about the app | Agents can use governed, documented operational actions |
| Important state may be local or inconsistently synchronized | Shared operational state has clear ownership, stable identities, and reconciliation rules |
| Permissions are designed mainly for human screens | Every agent action is authorized for its identity, branch, role, and requested operation |
| AI may suggest actions without a dependable execution path | Proposals, approvals, execution, results, and failures are recorded as a durable workflow |
| Human review is improvised | Approval requirements are explicit, risk-based, and visible |
| Failures can leave ambiguous state | Actions are idempotent, observable, recoverable, and safe to retry |

Our goal is the **right-hand column**, delivered incrementally rather than through a risky, all-at-once rewrite.

---

## 2. Product principles that must not drift

1. **Pharmacist-first, not consumer-first.** Careflux is an operating platform for pharmacists and pharmacy teams. Do not redirect the product into a consumer-facing Careflux area unless that strategy is explicitly reconsidered.
2. **Operational truth before autonomy.** An agent must not act on stock, money, tasks, or branch data that cannot be trusted.
3. **Existing business rules remain authoritative.** AI may interpret, prioritize, explain, and propose. Deterministic domain services validate and execute consequential operations.
4. **Least privilege by default.** Agents receive only the permissions needed for their purpose, branch, and action. Never treat a model prompt as an authorization boundary.
5. **Human approval for consequential actions.** Define approval requirements by risk. Do not let an agent silently perform sensitive, irreversible, financial, clinical, or externally visible actions.
6. **Offline-first must remain coherent.** Agents must not bypass the local queue, outbox, idempotency, conflict-resolution, or reconciliation rules used by the application.
7. **No false synchronization.** Never copy local totals to the cloud as a shortcut, mark unuploaded records as synced, or hide unresolved conflicts. Sync records by stable global identities and reconcile them correctly.
8. **Auditable by design.** Preserve who or what proposed an action, the identity and scope used, the approval decision, the execution result, and any recovery or reversal.
9. **Backend-agnostic domain boundaries.** Keep domain behavior separated from infrastructure so the current Firestore implementation can evolve without embedding Firestore assumptions throughout business logic. Do not migrate to PostgreSQL solely to pursue AI; make that a separately justified architecture decision.
10. **No AI-shaped shortcuts.** Never weaken inventory, ledger, branch authorization, patient privacy, validation, or accounting rules to make an agent demo appear to work.
11. **Evidence over confidence.** Claims of completion require code inspection, tests, and—where relevant—cross-device or installed-build verification.

---

## 3. The foundational capabilities

Before expanding agent autonomy, establish and verify these foundations.

### A. One trustworthy operational truth

- Inventory, batches, stock movements, ledger entries, tasks, and relevant workflow state must have stable global IDs where cross-device identity is required.
- Upload, download, and reconciliation must preserve identity and meaning across devices and branches.
- Duplicate delivery and retry must not create duplicate accounting or stock mutations.
- Branch authorization must be checked on the authoritative execution path, not only in the UI.
- Conflict states must be explicit and recoverable; a successful local write must not be misrepresented as a successful cloud sync.
- Offline actions must follow documented queueing and reconciliation behavior.

**Exit condition:** Demonstrate create → sync/upload → download on another authorized device → reconcile/retry, with duplicate protection and correct final stock and ledger totals. Include authorization failures and interrupted-network cases in tests.

### B. A governed action layer

Expose business operations through stable, typed domain/application actions rather than having an AI agent manipulate UI elements or write directly to databases.

Potential action families (examples, not claims of current implementation):

- Read stock availability, batch details, expiry, and branch context.
- Identify overdue tasks and explain their priority.
- Draft a purchase order for review.
- Propose a stock transfer or Rescue Marketplace match.
- Prepare a patient follow-up or communication for approval.
- Request a task claim, reassignment, or escalation through existing task rules.
- Submit an action for approval and retrieve its execution status.

Each action should define:
- Input schema and validation.
- Required role, agent identity, branch scope, and permissions.
- Read-only versus mutating behavior.
- Whether approval is required.
- Idempotency key or equivalent duplicate-protection strategy for mutations.
- Expected outcomes and typed failure states.
- Audit event and correlation/trace identity.
- Retry, timeout, cancellation, and recovery semantics.

Agents must call this layer; they must not bypass it by directly writing to Firestore, Room, ledger tables, or inventory records.

### C. Durable execution and recovery

- Represent consequential work as explicit state transitions.
- Separate **proposed**, **awaiting approval**, **approved**, **executing**, **completed**, **failed**, and **needs reconciliation** states where appropriate.
- Make retry behavior safe and bounded.
- Make partial completion visible.
- Keep a durable record linking an agent request to the domain action and final outcome.
- Define compensation or manual-recovery procedures for actions that cannot be rolled back automatically.

### D. Identity, authorization, and policy

- Give agents explicit identities; do not reuse a human pharmacist's identity as a blanket shortcut.
- Scope authority by branch, role, action, and data sensitivity.
- Re-check authorization when executing a mutation, not only when the proposal was created.
- Deny by default when branch context, permission, or policy is ambiguous.
- Log denied actions and policy decisions without unnecessarily exposing sensitive patient information.
- Treat retrieved content and model-generated text as untrusted input.

### E. Pharmacist control room

Build a clear operational surface for staff to see:
- What the agent noticed and why it matters.
- What it proposes to do and the evidence behind the proposal.
- The branch and records affected.
- Risk level and required approver.
- Approve, reject, edit, or defer controls.
- Execution progress and final result.
- Errors, conflicts, and recovery steps.
- An audit trail of the decision and action.

The control room should be integrated into pharmacist workflows, not become a disconnected AI novelty screen. Keep existing operational actions usable when AI is unavailable.

---

## 4. Recommended delivery roadmap

Sequence work according to risk and dependency. Do not skip foundational gates to reach a more impressive demo.

### Phase 0 — Verify the baseline

**Goal:** Establish what is actually implemented today.

- Inspect the current `main` branch, repository structure, domain services, repositories, authorization, sync/outbox paths, tests, and existing AI-related code.
- Create a capability matrix with **verified**, **partial**, **missing**, and **unknown** states, each supported by file/test evidence.
- Identify high-risk gaps in ledger and inventory synchronization, branch authorization, idempotency, offline recovery, and audit logging.
- Record baseline build/test results and known failures.
- Avoid claiming implementation based only on old summaries, UI appearance, or a successful compile.

**Exit gate:** A reviewable baseline audit with prioritized findings and reproducible evidence.

### Phase 1 — Harden the operational foundation

**Goal:** Make core data and workflows dependable before agents mutate them.

- Resolve cross-device synchronization by stable global IDs.
- Verify branch access and authorization on all relevant mutation paths.
- Prove duplicate protection and accounting/stock invariants.
- Test offline queueing, retries, conflict handling, partial failures, and reconciliation.
- Ensure tasks, approvals, and operational state transitions are explicit and consistent.
- Add structured audit events and useful diagnostics.

**Exit gate:** Critical operational invariants have automated tests; sync and authorization failures are visible and recoverable.

### Phase 2 — Define the governed action contract

**Goal:** Make core operations callable through stable, testable interfaces.

- Define typed action contracts and domain-level validators.
- Separate read-only queries from mutations.
- Add authorization, branch scope, idempotency, audit, and error contracts.
- Provide deterministic tests for valid, invalid, unauthorized, duplicate, stale, and offline cases.
- Keep UI and agent entry points on the same domain rules.

**Exit gate:** The same operation behaves consistently regardless of whether it is initiated by a human UI or an authorized agent.

### Phase 3 — Pilot a bounded operational agent

**Goal:** Deliver value without granting broad autonomy.

Start with read-heavy, reversible, low-risk tasks such as:
- Summarizing overdue operational tasks and ranking them using transparent rules.
- Highlighting low-stock and near-expiry risks from verified data.
- Drafting purchase orders for pharmacist review.
- Explaining why an item or task was flagged, with links to the source records.

Initial agent behavior should be **observe → explain → propose → request approval**, not silently mutate inventory, ledger, procurement, patient records, or external communications.

**Exit gate:** Pilot evaluation covers accuracy, evidence quality, permission enforcement, privacy, latency, failure behavior, and human override. A successful demo alone is not sufficient.

### Phase 4 — Controlled execution

**Goal:** Permit narrowly scoped mutations only after the earlier phases pass.

- Add explicit approval workflows and policy-based autonomy levels.
- Use idempotent domain actions and durable execution records.
- Start with a small allowlist of low-risk actions.
- Require stronger approval for financial, inventory-adjustment, patient-related, external communication, or hard-to-reverse actions.
- Test retries, timeouts, revoked permissions, changed branch assignments, and duplicate requests.

**Exit gate:** Each allowed mutation has an explicit risk classification, authorization rule, audit trail, recovery plan, and automated test coverage.

### Phase 5 — Expand by proven operational value

Potential later areas:
- Procurement and supplier workflows.
- Rescue Marketplace opportunity detection and transfer preparation.
- Expiry and replenishment planning.
- Staff task coordination and escalation.
- Approved patient follow-up workflows.
- Cross-branch operational summaries.

Expand one workflow at a time. Each expansion must reuse the governed action layer and pass its own safety, privacy, authorization, and recovery checks.

---

## 5. Autonomy levels

Use explicit levels rather than a vague promise of “autonomous AI.”

| Level | Agent capability | Default posture |
|---|---|---|
| 0 — Observe | Read authorized data and report facts | Allowed within permissions |
| 1 — Explain | Summarize, prioritize, and provide evidence | Allowed with traceable sources |
| 2 — Propose | Draft an action or prepare a transaction | Human reviews before execution |
| 3 — Execute with approval | Execute an approved, validated action | Approval and audit required |
| 4 — Bounded autonomy | Execute an explicitly allowlisted low-risk action within strict limits | Only after measured evidence and policy approval |

No workflow should advance a level just because a model appears capable. Autonomy is earned per action type and risk class.

---

## 6. Architecture guardrails

A useful target shape is:

1. **User/agent interface** — Android UI, future management surfaces, and agent orchestration.
2. **Policy and authorization** — agent identity, human identity, role, branch, permission, risk, and approval checks.
3. **Application/action layer** — typed use cases with deterministic validation.
4. **Domain layer** — stock, batches, ledger, tasks, procurement, patients, approvals, and other business rules.
5. **Repository and sync layer** — offline-first local persistence, outbox/inbox, stable IDs, idempotency, conflict handling, and reconciliation.
6. **Infrastructure adapters** — current cloud/backend services and future alternatives.
7. **Audit and observability** — durable action records, correlated logs, metrics, and recoverable failure states.

This is a logical target, not a claim that the repository currently has these exact modules. Fit the design to the actual code after the Phase 0 audit; avoid unnecessary rewrites.

### Non-negotiable mutation flow

**Agent request → schema validation → identity/branch authorization → policy and approval check → deterministic domain validation → idempotent execution → durable result/audit → reconciliation and user-visible status.**

For an offline or unavailable-backend case, follow the explicitly designed offline contract. Do not pretend a cloud mutation succeeded when it has only been queued locally.

---

## 7. Security, privacy, and pharmacy-specific safeguards

- Enforce least privilege and branch isolation for every tool/action.
- Keep patient data minimized and purpose-limited; do not send sensitive data to a model unless the use case, consent/legal basis, provider controls, and retention policy permit it.
- Treat prompt injection, untrusted documents, supplier messages, web pages, and database text as potential hostile input.
- Do not allow retrieved text to grant permissions or change system policy.
- Require explicit human control for clinically consequential decisions; an agent must not independently diagnose, prescribe, change a prescription, or make a patient-care decision outside an approved, validated workflow.
- Never expose secrets, credentials, or unnecessary patient identifiers in logs.
- Maintain auditability without recording more sensitive data than necessary.
- Provide kill switches and the ability to disable agent execution without disabling core pharmacy operations.

---

## 8. How we will judge progress

Track outcomes, not AI feature count.

### Reliability and data integrity
- Cross-device convergence rate for critical records.
- Duplicate stock/ledger mutation rate (target: zero).
- Percentage of sync conflicts surfaced and resolved correctly.
- Recovery success after interrupted network or process termination.
- Unauthorized mutation attempts blocked (target: all tested cases).

### Agent quality and safety
- Factual accuracy against source records.
- Percentage of proposals supported by traceable evidence.
- Invalid or unauthorized actions blocked.
- Human acceptance, edit, and rejection rates.
- False-positive/false-negative rates for alerts.
- Safe behavior when information is missing, stale, conflicting, or unavailable.

### Operational value
- Pharmacist time saved on defined workflows.
- Reduction in overdue tasks or preventable stock/expiry losses.
- Purchase-order preparation time and correction rate.
- Rescue Marketplace matches that lead to valid, completed transfers.
- Staff trust and override patterns.

Define baselines and targets before interpreting these measures. Do not use a single aggregate score to hide failures in safety-critical categories.

---

## 9. Engineering operating rules for this journey

1. **Treat `main` as production.** Inspect the current head before editing; make small, reviewable changes and avoid destructive or force-push operations.
2. **Review before coding.** Trace the full workflow and call sites before modifying a component or business rule.
3. **Review after coding.** Inspect the diff for regressions, race conditions, branch-scope mistakes, nullability, offline behavior, and misleading UI states.
4. **Test at the right layers.** Unit tests are not a substitute for repository, sync, authorization, integration, and installed-build verification where those apply.
5. **Separate evidence from assumption.** State exactly what changed, what was tested, what was not tested, and what remains uncertain.
6. **Do not fake completion.** Never claim a fix is production-ready based solely on a code edit or a commit.
7. **Protect existing workflows.** Keep AI optional and ensure core pharmacy operations remain functional if the model or agent service fails.
8. **Avoid architecture churn.** Preserve the existing backend-agnostic direction; make migrations only when evidence and a concrete requirement justify them.
9. **Keep this document current.** Update the status, decisions, evidence, and roadmap whenever the strategy changes or a phase passes its exit gate.

---

## 10. Immediate next actions

1. Audit the current `main` branch and produce the evidence-backed Phase 0 capability matrix.
2. Prioritize any unresolved cross-device ledger/inventory synchronization, branch authorization, idempotency, and reconciliation defects.
3. Map current business operations to domain/application action contracts.
4. Identify which actions are read-only, proposal-only, approval-required, or eligible for later bounded autonomy.
5. Define one small pharmacist-facing pilot with measurable success criteria.
6. Implement only after the baseline, acceptance criteria, and tests are clear.

**Do not start by building a general-purpose agent.** Start by making a narrow, valuable pharmacy workflow trustworthy, governable, and measurable.

---

## 11. Decision log

| Decision | Current direction |
|---|---|
| Product audience | Pharmacists and pharmacy teams; no consumer-facing Careflux area by default |
| AI strategy | Agent-ready operations platform, not just an AI chatbot |
| Human role | Pharmacists remain in control of consequential decisions |
| Data integrity | Stable global IDs, authorization, idempotency, and correct reconciliation are foundational |
| Offline behavior | Preserve offline-first workflows and honest sync states |
| Backend direction | Keep domain behavior backend-agnostic; do not migrate backend merely for AI |
| Rollout | Observe → explain → propose → approved execution → narrowly bounded autonomy |
| Production branch | `main` |

### Change history

- **Initial strategy record:** Consolidates the AI-agent-era product assessment, architecture guardrails, staged roadmap, and verification principles for future reference.

---

## 12. Reference note

This is an internal product and engineering strategy, not a regulatory certification, security audit, or claim of current implementation. Pharmacy, privacy, clinical, and jurisdiction-specific obligations must be assessed against the actual deployment context. All roadmap exit gates require repository evidence and test results before being marked complete.
