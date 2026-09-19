package com.example.application.triage

import com.example.data.Customer
import com.example.data.TriageCondition
import com.example.data.triage.TriageDisposition
import com.example.data.triage.TriageEvaluationResult

/**
 * Application-facing use case for completing a triage encounter.
 *
 * Presentation supplies clinical/session input; this service coordinates the
 * completion workflow and its persistence port without exposing data-layer
 * mechanics to Compose.
 */
class CompleteTriageWorkflow(
    private val persistencePort: TriagePersistencePort
) {
    suspend operator fun invoke(request: TriageCompletionRequest): TriageCompletion =
        CompleteTriage(
            encounterId = request.encounterId,
            encounterStartedAt = request.encounterStartedAt,
            existingCustomer = request.existingCustomer,
            patientDisplayName = request.patientDisplayName,
            patientDisplayPhone = request.patientDisplayPhone,
            condition = request.condition,
            branchId = request.branchId,
            pharmacistUid = request.pharmacistUid,
            disposition = request.disposition,
            carePlanText = request.carePlanText,
            followUpDays = request.followUpDays,
            pharmacistNotes = request.pharmacistNotes,
            evaluation = request.evaluation,
            persistencePort = persistencePort,
            completedAt = request.completedAt
        )
}

data class TriageCompletionRequest(
    val encounterId: String,
    val encounterStartedAt: Long,
    val existingCustomer: Customer?,
    val patientDisplayName: String,
    val patientDisplayPhone: String,
    val condition: TriageCondition,
    val branchId: String,
    val pharmacistUid: String,
    val disposition: TriageDisposition?,
    val carePlanText: String,
    val followUpDays: Int,
    val pharmacistNotes: String,
    val evaluation: TriageEvaluationResult,
    val completedAt: Long = System.currentTimeMillis()
)
