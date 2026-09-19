package com.example.application.triage

import com.example.data.TriageCondition
import com.example.data.TriageQuestion
import com.example.data.triage.TriageAnswer
import com.example.data.triage.TriageDisposition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TriageActionsTest {
    private val protocol = TriageCondition(
        id = 1,
        conditionName = "Test protocol",
        category = "General",
        description = "",
        questionsJson = "[]",
        recommendedOtcs = "",
        version = 1L,
        lastUpdated = 1L
    )

    private val question = TriageQuestion(
        id = 1,
        question = "Required question",
        required = true,
        isRedFlag = false
    )

    @Test
    fun startCreatesDeterministicSession() {
        val session = StartTriage(
            protocol = protocol,
            questions = listOf(question),
            encounterId = "enc-1",
            startedAt = 100L,
            patientId = 10,
            branchId = "branch-1",
            pharmacistUid = "user-1"
        )

        assertEquals("enc-1", session.encounterId)
        assertEquals(100L, session.startedAt)
        assertEquals(1, session.questions.size)
        assertTrue(session.isStarted)
    }

    @Test
    fun answerActionRejectsInvalidQuestionIndex() {
        val session = StartTriage(
            protocol, listOf(question), "enc-1", 100L, 10, "branch-1", "user-1"
        )

        try {
            AnswerTriageQuestion(session, 4, TriageAnswer.NO)
            throw AssertionError("Expected invalid index to fail")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun reviewRequiresAllRequiredQuestions() {
        val session = StartTriage(
            protocol, listOf(question), "enc-1", 100L, 10, "branch-1", "user-1"
        )

        try {
            ReviewTriage(session)
            throw AssertionError("Expected review to be blocked")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        val reviewed = ReviewTriage(
            AnswerTriageQuestion(session, 0, TriageAnswer.NO)
        )
        assertTrue(reviewed.canReview)
    }

    @Test
    fun dispositionActionUpdatesClinicalDecision() {
        val session = StartTriage(
            protocol, listOf(question), "enc-1", 100L, 10, "branch-1", "user-1"
        )
        val updated = SelectTriageDisposition(
            AnswerTriageQuestion(session, 0, TriageAnswer.NO),
            TriageDisposition.SELF_CARE_COUNSELLING
        )
        assertEquals(TriageDisposition.SELF_CARE_COUNSELLING, updated.disposition)
    }
}
