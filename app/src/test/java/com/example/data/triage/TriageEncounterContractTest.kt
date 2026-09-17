package com.example.data.triage

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TriageEncounterContractTest {

    private fun validEncounter(
        completedAt: Long? = null,
        disposition: TriageDisposition? = null
    ) = TriageEncounter(
        encounterId = "enc-001",
        patientId = 42,
        branchId = "branch-001",
        pharmacistUid = "uid-001",
        protocolId = 7,
        protocolVersion = 1L,
        startedAt = 1_000L,
        completedAt = completedAt,
        disposition = disposition,
        redFlagTriggered = false
    )

    @Test
    fun `in progress encounter can omit disposition`() {
        assertTrue(validEncounter().isValid())
    }

    @Test
    fun `completed encounter requires disposition`() {
        val encounter = validEncounter(completedAt = 2_000L)

        assertFalse(encounter.isValid())
    }

    @Test
    fun `completed encounter with disposition is valid`() {
        val encounter = validEncounter(
            completedAt = 2_000L,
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
            branchId = "",
            pharmacistUid = "",
            protocolId = 0,
            protocolVersion = 0L,
            startedAt = 0L
        )

        assertFalse(encounter.isValid())
        assertTrue(encounter.validationErrors().size >= 6)
    }
}
