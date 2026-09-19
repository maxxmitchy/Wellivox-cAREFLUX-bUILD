package com.example.application.triage

import com.example.data.TriageQuestion
import com.example.data.triage.TriageAnswer
import com.example.data.triage.TriageDisposition
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TriageEncounterSessionTest {
    private val requiredQuestion = TriageQuestion(
        id = 1,
        question = "Is there a red flag?",
        required = true,
        isRedFlag = true
    )

    @Test
    fun requiredQuestionBlocksReviewUntilAnswered() {
        val session = TriageEncounterSession(questions = listOf(requiredQuestion))
        assertFalse(session.canReview)

        val answered = session.answerQuestion(0, TriageAnswer.NO)
        assertTrue(answered.canReview)
    }

    @Test
    fun dispositionIsRequiredBeforeCompletion() {
        val session = TriageEncounterSession(
            questions = listOf(requiredQuestion)
        ).answerQuestion(0, TriageAnswer.NO)

        assertFalse(session.canComplete)

        assertTrue(
            session.selectDisposition(TriageDisposition.SELF_CARE_COUNSELLING).canComplete
        )
    }

    @Test
    fun redFlagEvaluationRemainsDeterministic() {
        val session = TriageEncounterSession(
            questions = listOf(requiredQuestion)
        ).answerQuestion(0, TriageAnswer.YES)

        assertTrue(session.evaluation.redFlagTriggered)
        assertFalse(session.canComplete)
    }
}
