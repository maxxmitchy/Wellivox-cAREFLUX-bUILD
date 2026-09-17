package com.example.data.triage

/**
 * Canonical domain contract for a pharmacy triage encounter.
 *
 * This contract is intentionally persistence-agnostic. It defines the minimum
 * provenance required for a clinical decision without changing the existing
 * triage UI or Room schema.
 */
data class TriageEncounter(
    val encounterId: String,
    val patientId: Int?,
    val branchId: String,
    val pharmacistUid: String,
    val protocolId: Int,
    val protocolVersion: Long,
    val startedAt: Long,
    val completedAt: Long?,
    val disposition: TriageDisposition?,
    val redFlagTriggered: Boolean
)

enum class TriageDisposition {
    SELF_CARE_COUNSELLING,
    PHARMACIST_INTERVENTION,
    REFERRAL,
    EMERGENCY_ESCALATION,
    FOLLOW_UP_REQUIRED
}

/**
 * Validates the non-negotiable provenance and lifecycle invariants of an
 * encounter before it can be persisted or exposed to downstream automation.
 */
fun TriageEncounter.validationErrors(): List<String> = buildList {
    if (encounterId.isBlank()) add("encounterId is required")
    if (branchId.isBlank()) add("branchId is required")
    if (pharmacistUid.isBlank()) add("pharmacistUid is required")
    if (protocolId <= 0) add("protocolId must be positive")
    if (protocolVersion <= 0L) add("protocolVersion must be positive")
    if (startedAt <= 0L) add("startedAt must be positive")
    if (completedAt != null && completedAt < startedAt) {
        add("completedAt cannot precede startedAt")
    }
    if (completedAt != null && disposition == null) {
        add("completed encounters require a disposition")
    }
    if (redFlagTriggered && disposition != null &&
        disposition != TriageDisposition.REFERRAL &&
        disposition != TriageDisposition.EMERGENCY_ESCALATION
    ) {
        add("red-flag encounters require referral or emergency escalation")
    }
}

fun TriageEncounter.isValid(): Boolean = validationErrors().isEmpty()
