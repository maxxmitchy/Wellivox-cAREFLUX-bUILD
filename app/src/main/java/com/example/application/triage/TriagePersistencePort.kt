package com.example.application.triage

import com.example.data.Customer
import com.example.data.triage.TriageEncounter

interface TriagePersistencePort {
    suspend fun resolveCustomer(
        customerName: String,
        customerPhone: String,
        conditionName: String
    ): Customer

    suspend fun persist(
        encounter: TriageEncounter,
        conditionName: String,
        checkedSymptoms: String,
        recommendationSummary: String,
        followUpDays: Int
    ): TriagePersistenceResult
}

data class TriagePersistenceResult(
    val success: Boolean,
    val message: String
)
