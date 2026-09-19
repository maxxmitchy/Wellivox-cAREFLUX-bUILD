package com.example.application.triage

import com.example.data.TriageCondition
import com.example.data.TriageQuestion
import com.example.data.triage.TriageAnswer
import com.example.data.triage.TriageDisposition
import com.example.data.triage.TriageEvaluationResult
import com.example.data.triage.TriageEncounter
import com.example.data.triage.DeterministicTriageEvaluator

/**
 * UI-independent state for an in-progress pharmacy triage encounter.
 *
 * This is deliberately free of Compose, Android context, Room, and Firestore.
 * Presentation can render this state while application workflows own mutations.
 */
data class TriageEncounterSession(
    val encounterId: String = "",
    val startedAt: Long = 0L,
    val patientId: Int? = null,
    val branchId: String = "",
    val pharmacistUid: String = "",
    val protocol: TriageCondition? = null,
    val currentQuestionIndex: Int = 0,
    val answers: Map<Int, TriageAnswer> = emptyMap(),
    val disposition: TriageDisposition? = null,
    val carePlan: String = "",
    val followUpDays: Int = 7,
    val pharmacistNotes: String = "",
    val isSaving: Boolean = false,
    val completedEncounter: TriageEncounter? = null
) {
    val questions: List<TriageQuestion>
        get() = protocol?.let { parseQuestions(it.questionsJson) } ?: emptyList()

    val evaluation: TriageEvaluationResult
        get() = DeterministicTriageEvaluator.evaluate(questions, answers)

    val isStarted: Boolean
        get() = encounterId.isNotBlank() && startedAt > 0L

    val canReview: Boolean
        get() = evaluation.canCompleteEncounter

    val canComplete: Boolean
        get() = canReview && disposition != null && !isSaving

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
}

private fun parseQuestions(json: String): List<TriageQuestion> {
    // Protocol parsing remains at the application boundary for now.
    // The session itself exposes the parsed protocol questions without owning persistence.
    return emptyList()
}
