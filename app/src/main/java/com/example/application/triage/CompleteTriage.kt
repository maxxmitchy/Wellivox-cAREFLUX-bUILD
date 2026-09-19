package com.example.application.triage

import com.example.data.Customer
import com.example.data.TriageCondition
import com.example.data.triage.TriageDisposition
import com.example.data.triage.TriageEncounter
import com.example.data.triage.TriageEvaluationResult
import com.example.data.triage.isValid
import com.example.data.triage.validationErrors

/**
 * Application workflow for completing a triage encounter.
 *
 * This owns patient resolution and construction of the durable encounter payload.
 * Persistence remains behind the explicit TriageCompletion boundary so Compose
 * does not build clinical records or coordinate persistence details.
 */
data class TriageCompletion(
    val encounter: TriageEncounter,
    val customer: Customer,
    val conditionName: String,
    val findingsSummary: String,
    val recommendationSummary: String,
    val followUpDays: Int,
    val persistenceResult: TriagePersistenceResult
)

object CompleteTriage {
    suspend operator fun invoke(
        encounterId: String,
        encounterStartedAt: Long,
        existingCustomer: Customer?,
        patientDisplayName: String,
        patientDisplayPhone: String,
        condition: TriageCondition,
        branchId: String,
        pharmacistUid: String,
        disposition: TriageDisposition?,
        carePlanText: String,
        followUpDays: Int,
        pharmacistNotes: String,
        evaluation: TriageEvaluationResult,
        persistencePort: TriagePersistencePort,
        completedAt: Long = System.currentTimeMillis()
    ): TriageCompletion {
        require(disposition != null) { "A disposition is required to complete the encounter" }
        require(encounterId.isNotBlank()) { "Encounter ID is required" }
        require(encounterStartedAt > 0L) { "Valid encounter start timestamp is required" }

        val customer = existingCustomer?.takeIf { it.id > 0 }
            ?: persistencePort.resolveCustomer(
                patientDisplayName.ifBlank { "Walk-in Patient" },
                patientDisplayPhone,
                condition.conditionName
            )

        val clientTransactionId = "triage_tx_$encounterId"

        val findingsSummary = buildString {
            appendLine("TRIAGE ASSESSMENT FINDINGS:")
            evaluation.findings.forEach { finding ->
                val flagTag = if (finding.isRedFlag) " [RED FLAG]" else ""
                val uncertainTag = if (finding.isUncertain) " [UNCERTAIN]" else ""
                appendLine("• ${finding.question}: ${finding.answer}$flagTag$uncertainTag")
            }
            appendLine("Red Flag Triggered: ${evaluation.redFlagTriggered}")
            if (evaluation.triggeredRedFlags.isNotEmpty()) {
                appendLine("Triggered Red Flags: ${evaluation.triggeredRedFlags.joinToString { it.question }}")
            }
            if (evaluation.uncertainQuestions.isNotEmpty()) {
                appendLine("Uncertain Criteria: ${evaluation.uncertainQuestions.joinToString { it.question }}")
            }
        }

        val findingsJson = buildString {
            append("[")
            evaluation.findings.forEachIndexed { index, finding ->
                if (index > 0) append(",")
                val escapedQuestion = finding.question.replace("\"", "\\\"")
                append("""{"question":"$escapedQuestion","answer":"${finding.answer.name}","isRedFlag":${finding.isRedFlag},"isUncertain":${finding.isUncertain}}""")
            }
            append("]")
        }

        val encounter = TriageEncounter(
            encounterId = encounterId,
            patientId = customer.id,
            branchId = branchId,
            pharmacistUid = pharmacistUid,
            protocolId = condition.id,
            protocolVersion = condition.version,
            protocolLastModifiedTimestamp = condition.lastUpdated,
            startedAt = encounterStartedAt,
            completedAt = completedAt,
            disposition = disposition,
            redFlagTriggered = evaluation.redFlagTriggered,
            findingsJson = findingsJson,
            pharmacistNotes = pharmacistNotes.trim(),
            clientTransactionId = clientTransactionId,
            dateAdded = completedAt,
            syncStatus = "LOCAL_QUEUED"
        )

        require(encounter.isValid()) {
            "Encounter validation failed: ${encounter.validationErrors().joinToString(", ")}"
        }

        val recommendationSummary =
            "Disposition: ${disposition.label}. Plan: $carePlanText. Pharmacist Notes: $pharmacistNotes"

        val persistenceResult = persistencePort.persist(
            encounter = encounter,
            conditionName = condition.conditionName,
            checkedSymptoms = findingsSummary,
            recommendationSummary = recommendationSummary,
            followUpDays = followUpDays.coerceAtLeast(0)
        )

        return TriageCompletion(
            encounter = encounter,
            customer = customer,
            conditionName = condition.conditionName,
            findingsSummary = findingsSummary,
            recommendationSummary = recommendationSummary,
            followUpDays = followUpDays.coerceAtLeast(0),
            persistenceResult = persistenceResult
        )
    }
}
