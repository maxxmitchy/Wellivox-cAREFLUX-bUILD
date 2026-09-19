package com.example.application.triage

import com.example.data.Customer
import com.example.data.TriageCondition
import com.example.data.TriageQuestion
import com.example.data.triage.DeterministicTriageEvaluator
import com.example.data.triage.TriageAnswer
import com.example.data.triage.TriageDisposition
import com.example.data.triage.TriageEncounter
import com.example.data.triage.TriageEvaluationResult

/**
 * UI-independent state for an in-progress pharmacy triage encounter.
 *
 * This is deliberately free of Compose, Android context, Room, and Firestore.
 * Presentation renders this state while application workflows own mutations.
 */
data class TriageEncounterSession(
    val selectedCustomer: Customer? = null,
    val isNewCustomerMode: Boolean = false,
    val newCustomerName: String = "",
    val newCustomerPhone: String = "",
    val presentingComplaint: String = "",
    val protocol: TriageCondition? = null,
    val questions: List<TriageQuestion> = emptyList(),
    val encounterId: String = "",
    val startedAt: Long = 0L,
    val patientId: Int? = null,
    val branchId: String = "",
    val pharmacistUid: String = "",
    val currentQuestionIndex: Int = 0,
    val answers: Map<Int, TriageAnswer> = emptyMap(),
    val disposition: TriageDisposition? = null,
    val carePlan: String = "",
    val followUpDays: Int = DEFAULT_FOLLOW_UP_DAYS,
    val pharmacistNotes: String = "",
    val isSaving: Boolean = false,
    val completedEncounter: TriageEncounter? = null
) {
    val patientDisplayName: String
        get() = if (isNewCustomerMode) {
            newCustomerName.trim().ifBlank { "Unspecified Patient" }
        } else {
            selectedCustomer?.name ?: "Unspecified Patient"
        }

    val patientDisplayPhone: String
        get() = if (isNewCustomerMode) newCustomerPhone.trim() else selectedCustomer?.phoneNumber ?: ""

    val evaluation: TriageEvaluationResult
        get() = DeterministicTriageEvaluator.evaluate(questions, answers)

    val isStarted: Boolean
        get() = encounterId.isNotBlank() && startedAt > 0L

    val canReview: Boolean
        get() = evaluation.canCompleteEncounter

    val canComplete: Boolean
        get() = canReview && disposition != null && !isSaving

    fun selectCustomer(customer: Customer?): TriageEncounterSession =
        copy(selectedCustomer = customer, isNewCustomerMode = false)

    fun selectNewCustomer(name: String, phone: String): TriageEncounterSession =
        copy(
            selectedCustomer = null,
            isNewCustomerMode = true,
            newCustomerName = name,
            newCustomerPhone = phone
        )

    fun updateComplaint(value: String): TriageEncounterSession =
        copy(presentingComplaint = value)

    fun start(protocol: TriageCondition, encounterId: String, startedAt: Long): TriageEncounterSession =
        copy(
            protocol = protocol,
            questions = parseQuestions(protocol.questionsJson),
            encounterId = encounterId,
            startedAt = startedAt,
            currentQuestionIndex = 0,
            answers = emptyMap(),
            disposition = null,
            carePlan = protocol.recommendedOtcs,
            followUpDays = DEFAULT_FOLLOW_UP_DAYS,
            pharmacistNotes = "",
            isSaving = false,
            completedEncounter = null
        )

    fun answerQuestion(index: Int, answer: TriageAnswer): TriageEncounterSession =
        copy(answers = answers + (index to answer))

    fun moveToQuestion(index: Int): TriageEncounterSession =
        copy(currentQuestionIndex = index.coerceIn(0, (questions.size - 1).coerceAtLeast(0)))

    fun selectDisposition(value: TriageDisposition?): TriageEncounterSession =
        copy(disposition = value)

    fun updateCarePlan(value: String): TriageEncounterSession =
        copy(carePlan = value)

    fun updateFollowUpDays(value: Int): TriageEncounterSession =
        copy(followUpDays = value.coerceAtLeast(0))

    fun updatePharmacistNotes(value: String): TriageEncounterSession =
        copy(pharmacistNotes = value)

    fun markSaving(value: Boolean): TriageEncounterSession =
        copy(isSaving = value)

    fun complete(encounter: TriageEncounter): TriageEncounterSession =
        copy(completedEncounter = encounter, isSaving = false)

    fun reset(): TriageEncounterSession =
        copy(
            protocol = null,
            questions = emptyList(),
            encounterId = "",
            startedAt = 0L,
            currentQuestionIndex = 0,
            answers = emptyMap(),
            disposition = null,
            carePlan = "",
            followUpDays = DEFAULT_FOLLOW_UP_DAYS,
            pharmacistNotes = "",
            isSaving = false,
            completedEncounter = null
        )

    private companion object {
        const val DEFAULT_FOLLOW_UP_DAYS = 7

        private val moshi = com.squareup.moshi.Moshi.Builder()
            .addLast(com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory())
            .build()

        private val questionsAdapter = moshi.adapter<List<TriageQuestion>>(
            com.squareup.moshi.Types.newParameterizedType(
                List::class.java,
                TriageQuestion::class.java
            )
        )

        fun parseQuestions(json: String): List<TriageQuestion> = try {
            questionsAdapter.fromJson(json) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }
}
