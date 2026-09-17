# CAREflux Core Product Surfaces — Repository Gap Analysis

Baseline: `c1f1e61e453b7792d1ba4b4ffb5e6b2fbfb8d2eb` plus the analytics hardening/contract commits that follow it.

## Executive finding

Pharmacy Triage, AI Content Engine, and Admin Panel are **not empty features**. Each already has a large UI surface and supporting domain infrastructure. The remaining work is therefore productization, data/authority hardening, workflow completion, and separation of concerns—not simply creating screens.

## 1. Pharmacy Triage

### Existing evidence

- `app/src/main/java/com/example/ui/PharmacyTriageTab.kt` — substantial interactive triage workspace.
- `app/src/main/java/com/example/data/TriageCondition.kt` — persisted condition/protocol model with questions, red-flag flags, referral criteria, severity assessment, treatment/counselling fields, follow-up and WhatsApp template fields.
- `app/src/main/java/com/example/data/PatientIntelligenceEngine.kt` — large clinical intelligence surface.
- `app/src/main/java/com/example/data/ClinicalDdiEngine.kt` — deterministic drug-interaction layer.
- `app/src/main/java/com/example/data/ClinicalIntervention.kt` and `CustomerAlert.kt` — persistence structures for clinical activity/alerts.

The triage UI already exposes manual protocol creation and an AI generator, searches/filter protocols, records usage, and presents a patient screener/clinical workflow surface. The model explicitly represents `TriageQuestion.isRedFlag`, referral criteria and severity assessment. fileciteturn201file0L2-L2 fileciteturn202file0L2-L2

### Missing/unfinished product layer

1. A canonical triage encounter/session entity with patient, branch, pharmacist, timestamps, protocol/version and disposition.
2. Deterministic red-flag evaluation separated from AI-generated suggestions.
3. Explicit outcome states: self-care/counselling, pharmacist intervention, referral, emergency escalation, follow-up required.
4. Evidence/version lineage for clinical protocols.
5. Audit trail for protocol edits, AI suggestions, pharmacist overrides and final decisions.
6. Test fixtures for representative red-flag and non-red-flag paths.
7. Clear clinical boundary: AI may assist summarization/suggestion; the final clinical action must remain attributable to the pharmacist and deterministic safety rules.

### Build order

`TriageEncounter contract → deterministic rule engine → persisted encounter/outcome → pharmacist review/override → audit/versioning → AI assistance → UI extraction`.

Do not begin by adding more UI to `PharmacyTriageTab.kt`.

## 2. AI Content Engine

### Existing evidence

- `app/src/main/java/com/example/ui/AIContentEngineTab.kt` — very large content-generation workspace.
- `app/src/main/java/com/example/ui/AIContentEngineViewModel.kt` — very large orchestration/state surface.
- `app/src/main/java/com/example/data/ai/AIContracts.kt` — explicit AI contract layer.
- `app/src/main/java/com/example/data/ai/AIDeterministicValidator.kt` — deterministic validation layer.
- `app/src/main/java/com/example/data/ai/AIEvidenceContext.kt` — evidence/context boundary.
- `app/src/main/java/com/example/data/ai/AIAuditRecorder.kt` — AI audit foundation.
- `app/src/main/java/com/example/data/ai/AIPrivacyBoundary.kt` — privacy boundary.
- `app/src/main/java/com/example/data/AICarousel.kt` and `AITask.kt` — persisted content/task structures.

The current ViewModel supports editable carousel history and persists edits back through the repository; it also contains extensive flyer/promo configuration and generation state. fileciteturn205file0L2-L2

### Missing/unfinished product layer

1. A first-class content asset lifecycle: `DRAFT → VALIDATING → REVIEW → APPROVED → PUBLISHED → ARCHIVED`.
2. Source/evidence references attached to each clinically relevant claim.
3. Versioned approval identity and timestamp.
4. Product/brand/regulatory claim constraints as structured data rather than UI text conventions.
5. Channel-specific rendering contracts (WhatsApp, carousel, flyer, SMS, etc.) from one canonical content asset.
6. Publishing/outbound audit with idempotency and rollback/revocation semantics.
7. Performance feedback tied to a content version, not merely a generated artifact.

### Build order

`Canonical ContentAsset → evidence/claims → deterministic validation → human approval → channel renderers → publishing/audit → analytics`.

The existing AI contract/audit/privacy infrastructure should be reused rather than replaced.

## 3. Admin Panel

### Existing evidence

- `app/src/main/java/com/example/ui/AdminDashboardScreen.kt` — very large administrative surface.
- `app/src/main/java/com/example/data/AdminAuditLog.kt` — audit model.
- Branch/device/user/security infrastructure already exists in the repository.
- The admin screen already exposes Nodes, Pharmacies, LGA Analytics, Audit Trail and NDPA Compliance sections.

### Critical issue found during archaeology

The admin dashboard contains a deterministic **seeded synthetic analytics fallback** when live global analytics data is empty. It generates 150 simulated customer records with LGA, demographic and medication-category assignments. This is acceptable as a development/demo fixture only; it must never be presented as operational production analytics. fileciteturn204file0L2-L2

### Missing/unfinished control-plane layer

1. Explicit admin command contracts instead of screen-local mutations.
2. Server-authoritative permission checks for every privileged action.
3. Complete organization/branch/user/device lifecycle state machine.
4. Audit records that capture actor, target, action, before/after state, reason, request/idempotency ID and timestamp.
5. Operational health panels backed only by observed data; no synthetic fallback in production.
6. Separation of organization analytics from branch analytics.
7. Admin action confirmation and reversible/compensating workflows for destructive operations.
8. Dedicated admin tests for authorization boundaries and cross-tenant access.

### Build order

`Admin command contracts → authorization matrix → authoritative backend operations → audit/idempotency → observed operational analytics → UI extraction`.

## Cross-surface architecture

These three surfaces should converge on one control-plane model:

- **Identity:** authenticated human or approved AI actor.
- **Scope:** organization + branch boundary.
- **Policy:** role/capability/action authorization.
- **Evidence:** source records and versioned context.
- **Decision:** human/deterministic rule/AI suggestion explicitly distinguished.
- **Audit:** immutable action/result lineage.
- **Idempotency:** every externally meaningful mutation has a stable operation identity.

This is the foundation required before allowing agentic AI to operate across triage, content, administration, inventory, communication or commerce.

## Immediate implementation sequence

1. Finish analytics contract/integration without enlarging `AnalyticsTab`.
2. Build a canonical triage encounter/rule contract and tests.
3. Build the canonical content asset/approval contract on top of the existing AI infrastructure.
4. Extract admin command contracts and remove/guard synthetic analytics fallback for production.
5. Add cross-surface authorization/audit/idempotency tests.
6. Only then expose agent actions over these contracts.
