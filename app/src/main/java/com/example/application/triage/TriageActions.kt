package com.example.application.triage

import com.example.data.TriageCondition
import com.example.data.TriageQuestion
import com.example.data.triage.TriageAnswer
import com.example.data.triage.TriageDisposition

/**
 * Application-layer transitions for a triage encounter.
 *
 * These functions deliberately contain no UI or persistence concerns.
 * The caller supplies identifiers/timestamps so the transitions remain deterministic and testable.
 */
object StartTriage {
    operator fun invoke(
        protocol: TriageCondition,
        questions: List<TriageQuestion>,
        encounterId: String,
        startedAt: Long,
        patientId: Int?,
        branchId: String,
        pharmacistUid: String,
        initialCarePlan: String = "",
        followUpDays: Int = 7
    ): TriageEncounterSession = TriageEncounterSession(
        encounterId = encounterId,
        startedAt = startedAt,
        patientId = patientId,
        branchId = branchId,
        pharmacistUid = pharmacistUid,
        protocol = protocol,
        questions = questions,
        carePlan = initialCarePlan,
        followUpDays = followUpDays.coerceAtLeast(0)
    )
}

object AnswerTriageQuestion {
    operator fun invoke(
        session: TriageEncounterSession,
        questionIndex: Int,
        answer: TriageAnswer
    ): TriageEncounterSession {
        require(questionIndex in session.questions.indices) { "Question index is out of range" }
        return session.answerQuestion(questionIndex, answer)
    }
}

object ReviewTriage {
    operator fun invoke(session: TriageEncounterSession): TriageEncounterSession {
        require(session.isStarted) { "Triage encounter has not started" }
        require(session.evaluation.canCompleteEncounter) {
            "Required triage questions remain unanswered"
        }
        return session
    }
}

object SelectTriageDisposition {
    operator fun invoke(
        session: TriageEncounterSession,
        disposition: TriageDisposition
    ): TriageEncounterSession = session.selectDisposition(disposition)
}

object UpdateTriageCarePlan {
    operator fun invoke(
        session: TriageEncounterSession,
        carePlan: String
    ): TriageEncounterSession = session.updateCarePlan(carePlan)
}

object UpdateTriageFollowUp {
    operator fun invoke(
        session: TriageEncounterSession,
        days: Int
    ): TriageEncounterSession = session.updateFollowUpDays(days)
}

object UpdateTriagePharmacistNotes {
    operator fun invoke(
        session: TriageEncounterSession,
        notes: String
    ): TriageEncounterSession = session.updatePharmacistNotes(notes)
}
