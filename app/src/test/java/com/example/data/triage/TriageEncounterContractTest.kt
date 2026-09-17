package com.example.data.triage

import com.example.data.TriageQuestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TriageEncounterContractTest {

    private fun validEncounter(
        completedAt: Long? = null,
        disposition: TriageDisposition? = null
    ): TriageEncounter {
        return TriageEncounter(
            encounterId = "enc-001",
            patientId = 42,
            branchId = "branch-001",
            pharmacistUid = "uid-001",
            protocolId = 7,
            protocolVersion = 1L,
            startedAt = 1000L,
            completedAt = completedAt,
            disposition = disposition,
            redFlagTriggered = false
        )
    }

    @Test
    fun `in progress encounter can omit disposition`() {
        val encounter = validEncounter()
        assertTrue(encounter.isValid())
    }

    @Test
    fun `completed encounter requires disposition`() {
        val encounter = validEncounter(completedAt = 2000L, disposition = null)
        assertFalse(encounter.isValid())
    }

    @Test
    fun `completed encounter with disposition is valid`() {
        val encounter = validEncounter(
            completedAt = 2000L,
            disposition = TriageDisposition.PHARMACIST_INTERVENTION
        )
        assertTrue(encounter.isValid())
    }

    @Test
    fun `completion cannot precede start`() {
        val encounter = validEncounter(
            completedAt = 999L,
            disposition = TriageDisposition.REFERRAL
        )
        assertFalse(encounter.isValid())
    }

    @Test
    fun `required provenance fields are enforced`() {
        val encounter = validEncounter().copy(
            encounterId = "",
            patientId = null,
            branchId = "",
            pharmacistUid = "",
            protocolId = 0,
            startedAt = 0L
        )
        assertFalse(encounter.isValid())
        assertTrue(encounter.validationErrors().size >= 6)
    }

    @Test
    fun `YES on red flag question triggers red flag`() {
        val questions = listOf(
            TriageQuestion(
                question = "Is the patient coughing up blood?",
                required = true,
                isRedFlag = true
            )
        )
        val answers = mapOf(0 to TriageAnswer.YES)
        val result = DeterministicTriageEvaluator.evaluate(questions, answers)
        assertTrue(result.redFlagTriggered)
        assertEquals(1, result.triggeredRedFlags.size)
        assertEquals("Is the patient coughing up blood?", result.triggeredRedFlags.first().question)
    }

    @Test
    fun `NO on red flag question does not trigger red flag`() {
        val questions = listOf(
            TriageQuestion(
                question = "Is the patient coughing up blood?",
                required = true,
                isRedFlag = true
            )
        )
        val answers = mapOf(0 to TriageAnswer.NO)
        val result = DeterministicTriageEvaluator.evaluate(questions, answers)
        assertFalse(result.redFlagTriggered)
        assertTrue(result.triggeredRedFlags.isEmpty())
    }

    @Test
    fun `UNCERTAIN on red flag question remains uncertain and does not silently become NO`() {
        val questions = listOf(
            TriageQuestion(
                question = "Is there hemoptysis?",
                required = true,
                isRedFlag = true
            )
        )
        val answers = mapOf(0 to TriageAnswer.UNCERTAIN)
        val result = DeterministicTriageEvaluator.evaluate(questions, answers)
        assertEquals(1, result.uncertainQuestions.size)
        assertEquals("Is there hemoptysis?", result.uncertainQuestions.first().question)
        assertFalse(result.redFlagTriggered)
        assertTrue(result.findings.any { it.isUncertain && it.detail == "Is there hemoptysis?" })
    }

    @Test
    fun `required unanswered question prevents completion`() {
        val questions = listOf(
            TriageQuestion(question = "Are you pregnant?", required = true, isRedFlag = false),
            TriageQuestion(question = "Do you have shortness of breath?", required = true, isRedFlag = true)
        )
        val answers = mapOf(0 to TriageAnswer.NO) // Question 1 is unanswered
        val result = DeterministicTriageEvaluator.evaluate(questions, answers)
        assertFalse(result.canCompleteEncounter)
        assertEquals(1, result.unansweredRequiredQuestions.size)
        assertEquals("Do you have shortness of breath?", result.unansweredRequiredQuestions.first().question)
    }

    @Test
    fun `optional unanswered question does not incorrectly prevent completion`() {
        val questions = listOf(
            TriageQuestion(question = "Required question A", required = true, isRedFlag = false),
            TriageQuestion(question = "Optional question B", required = false, isRedFlag = false)
        )
        val answers = mapOf(0 to TriageAnswer.NO) // question B unanswered
        val result = DeterministicTriageEvaluator.evaluate(questions, answers)
        assertTrue(result.canCompleteEncounter)
        assertTrue(result.unansweredRequiredQuestions.isEmpty())
    }

    @Test
    fun `multiple red flag questions are handled deterministically`() {
        val questions = listOf(
            TriageQuestion("RF 1", required = true, isRedFlag = true),
            TriageQuestion("RF 2", required = true, isRedFlag = true),
            TriageQuestion("Standard 3", required = true, isRedFlag = false),
            TriageQuestion("RF 4", required = true, isRedFlag = true)
        )
        val answers = mapOf(
            0 to TriageAnswer.YES,
            1 to TriageAnswer.NO,
            2 to TriageAnswer.YES,
            3 to TriageAnswer.UNCERTAIN
        )
        val result = DeterministicTriageEvaluator.evaluate(questions, answers)
        assertTrue(result.redFlagTriggered)
        assertEquals(1, result.triggeredRedFlags.size)
        assertEquals("RF 1", result.triggeredRedFlags.first().question)
        assertEquals(1, result.uncertainQuestions.size)
        assertEquals("RF 4", result.uncertainQuestions.first().question)
        assertTrue(result.canCompleteEncounter)
    }

    @Test
    fun `pharmacist disposition remains distinct from redFlagTriggered`() {
        // Red flag is triggered, but pharmacist selects non-emergency disposition
        val encounter = validEncounter(
            completedAt = 2000L,
            disposition = TriageDisposition.REFERRAL
        ).copy(redFlagTriggered = true)

        assertTrue(encounter.isValid())
        assertTrue(encounter.redFlagTriggered)
        assertEquals(TriageDisposition.REFERRAL, encounter.disposition)

        // Another valid permutation: no red flag, but pharmacist selects FOLLOW_UP_REQUIRED
        val encounter2 = validEncounter(
            completedAt = 2000L,
            disposition = TriageDisposition.FOLLOW_UP_REQUIRED
        ).copy(redFlagTriggered = false)

        assertTrue(encounter2.isValid())
        assertFalse(encounter2.redFlagTriggered)
        assertEquals(TriageDisposition.FOLLOW_UP_REQUIRED, encounter2.disposition)
    }

    @Test
    fun `no automatic emergency disposition is invented`() {
        val questions = listOf(
            TriageQuestion("Severe chest pain radiating to arm?", required = true, isRedFlag = true)
        )
        val answers = mapOf(0 to TriageAnswer.YES)
        val evalResult = DeterministicTriageEvaluator.evaluate(questions, answers)

        // Evaluation marks redFlagTriggered = true, but does NOT set any disposition
        assertTrue(evalResult.redFlagTriggered)

        // The encounter's disposition remains null until explicitly chosen by pharmacist
        val inProgressEncounter = validEncounter().copy(redFlagTriggered = evalResult.redFlagTriggered)
        org.junit.Assert.assertNull(inProgressEncounter.disposition)
    }

    @Test
    fun `walk-in patient flow requires positive patient ID and fails if zero or null`() {
        // Walk-in with 0 is invalid
        val zeroPatient = validEncounter().copy(patientId = 0)
        assertFalse(zeroPatient.isValid())
        assertTrue(zeroPatient.validationErrors().contains("Valid patient ID is required"))

        // Walk-in with null is invalid
        val nullPatient = validEncounter().copy(patientId = null)
        assertFalse(nullPatient.isValid())
        assertTrue(nullPatient.validationErrors().contains("Valid patient ID is required"))

        // Persisted patient with generated ID > 0 is valid
        val validPatient = validEncounter().copy(patientId = 105)
        assertTrue(validPatient.isValid())
    }

    @Test
    fun `protocol version provenance distinguishes formal version from modification timestamp`() {
        val condition = com.example.data.TriageCondition(
            id = 5,
            conditionName = "Malaria Triage",
            category = "Infectious",
            briefDescription = "Protocol for acute malaria screening",
            version = 2L,
            lastUpdated = 1718000000000L
        )
        assertEquals(2L, condition.version)
        assertEquals(1718000000000L, condition.lastUpdated)

        val encounter = validEncounter(completedAt = 2000L, disposition = TriageDisposition.PHARMACIST_INTERVENTION).copy(
            protocolId = condition.id,
            protocolVersion = condition.version,
            protocolLastModifiedTimestamp = condition.lastUpdated
        )

        assertTrue(encounter.isValid())
        assertEquals(2L, encounter.protocolVersion)
        assertEquals(1718000000000L, encounter.protocolLastModifiedTimestamp)
    }

    @Test
    fun `triage encounter entity requires non-blank branch and clientTransactionId for outbox isolation`() {
        val encounter = validEncounter().copy(
            branchId = "branch-lagos-01",
            clientTransactionId = "tx-unique-999"
        )
        assertTrue(encounter.isValid())
        assertEquals("branch-lagos-01", encounter.branchId)
        assertEquals("tx-unique-999", encounter.clientTransactionId)

        val blankBranch = encounter.copy(branchId = "   ")
        assertFalse(blankBranch.isValid())
        assertTrue(blankBranch.validationErrors().contains("Branch ID is required"))

        val zeroProtocol = encounter.copy(protocolId = 0)
        assertFalse(zeroProtocol.isValid())
        assertTrue(zeroProtocol.validationErrors().contains("Protocol ID is required"))
    }
}
