package com.example.application.triage

import com.example.data.Customer
import com.example.data.TriageCondition
import com.example.data.TriageQuestion
import com.example.data.triage.TriageAnswer
import com.example.data.triage.TriageDisposition
import com.example.data.triage.DeterministicTriageEvaluator
import com.example.data.triage.TriageEncounter
import com.example.data.triage.isValid
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompleteTriageTest {
    private fun persistencePort(resolver: (String, String, String) -> Customer = { _, _, _ -> customer }): TriagePersistencePort = object : TriagePersistencePort {
        override suspend fun resolveCustomer(customerName: String, customerPhone: String, conditionName: String): Customer =
            resolver(customerName, customerPhone, conditionName)

        override suspend fun persist(
            encounter: TriageEncounter,
            conditionName: String,
            checkedSymptoms: String,
            recommendationSummary: String,
            followUpDays: Int
        ): TriagePersistenceResult = TriagePersistenceResult(true, "queued")
    }

    private val condition = TriageCondition(
        id = 17,
        conditionName = "Cough",
        category = "Respiratory",
        briefDescription = "Test protocol",
        questionsJson = "[]"
    )

    private val customer = Customer(
        id = 42,
        name = "Ada Patient",
        phoneNumber = "08000000000"
    )

    @Test
    fun completeTriage_buildsValidatedEncounterAndFindings() = runBlocking {
        val questions = listOf(
            TriageQuestion("Shortness of breath?", required = true, isRedFlag = true),
            TriageQuestion("Cough duration?", required = true)
        )
        val evaluation = DeterministicTriageEvaluator.evaluate(
            questions,
            mapOf(0 to TriageAnswer.NO, 1 to TriageAnswer.YES)
        )

        val completion = CompleteTriage(
            encounterId = "enc-test-01",
            encounterStartedAt = 1000L,
            existingCustomer = customer,
            patientDisplayName = customer.name,
            patientDisplayPhone = customer.phoneNumber,
            condition = condition,
            branchId = "BRANCH-01",
            pharmacistUid = "STAFF-01",
            disposition = TriageDisposition.SELF_CARE_COUNSELLING,
            carePlanText = "Hydration",
            followUpDays = 7,
            pharmacistNotes = "No red flags.",
            evaluation = evaluation,
            persistencePort = persistencePort { _, _, _ -> error("Existing customer should not be resolved") },
            completedAt = 2000L
        )

        assertEquals(42, completion.encounter.patientId)
        assertEquals("BRANCH-01", completion.encounter.branchId)
        assertEquals(17, completion.encounter.protocolId)
        assertEquals(TriageDisposition.SELF_CARE_COUNSELLING, completion.encounter.disposition)
        assertTrue(completion.encounter.isValid())
        assertTrue(completion.findingsSummary.contains("Shortness of breath?"))
        assertTrue(completion.encounter.findingsJson.contains("""answer":"NO""" ))
    }

    @Test
    fun completeTriage_resolvesWalkInPatientAtApplicationBoundary() = runBlocking {
        val evaluation = DeterministicTriageEvaluator.evaluate(emptyList(), emptyMap())
        var resolverCalled = false

        val completion = CompleteTriage(
            encounterId = "enc-test-02",
            encounterStartedAt = 1000L,
            existingCustomer = null,
            patientDisplayName = "",
            patientDisplayPhone = "08011111111",
            condition = condition,
            branchId = "BRANCH-02",
            pharmacistUid = "STAFF-02",
            disposition = TriageDisposition.REFERRAL,
            carePlanText = "Refer",
            followUpDays = 3,
            pharmacistNotes = "",
            evaluation = evaluation,
            persistencePort = persistencePort { name, phone, conditionName ->
                resolverCalled = true
                assertEquals("Walk-in Patient", name)
                assertEquals("08011111111", phone)
                assertEquals("Cough", conditionName)
                customer
            },
            completedAt = 2000L
        )

        assertTrue(resolverCalled)
        assertEquals(42, completion.encounter.patientId)
        assertEquals(3, completion.followUpDays)
    }


    @Test
    fun completionWorkflow_delegatesThroughPersistencePort() = runBlocking {
        var persistedEncounterId = ""
        val port = object : TriagePersistencePort {
            override suspend fun resolveCustomer(
                customerName: String,
                customerPhone: String,
                conditionName: String
            ): Customer = customer

            override suspend fun persist(
                encounter: TriageEncounter,
                conditionName: String,
                checkedSymptoms: String,
                recommendationSummary: String,
                followUpDays: Int
            ): TriagePersistenceResult {
                persistedEncounterId = encounter.encounterId
                return TriagePersistenceResult(true, "queued")
            }
        }

        val workflow = CompleteTriageWorkflow(port)
        val completion = workflow(
            TriageCompletionRequest(
                encounterId = "enc-workflow-01",
                encounterStartedAt = 1000L,
                existingCustomer = customer,
                patientDisplayName = customer.name,
                patientDisplayPhone = customer.phoneNumber,
                condition = condition,
                branchId = "BRANCH-01",
                pharmacistUid = "STAFF-01",
                disposition = TriageDisposition.FOLLOW_UP_REQUIRED,
                carePlanText = "Review",
                followUpDays = 7,
                pharmacistNotes = "",
                evaluation = DeterministicTriageEvaluator.evaluate(emptyList(), emptyMap()),
                completedAt = 2000L
            )
        )

        assertEquals("enc-workflow-01", persistedEncounterId)
        assertEquals("enc-workflow-01", completion.encounter.encounterId)
        assertTrue(completion.persistenceResult.success)
    }
    @Test
    fun completeTriage_usesStableTransactionIdentityAcrossCompletionTime() = runBlocking {
        val evaluation = DeterministicTriageEvaluator.evaluate(emptyList(), emptyMap())

        val first = CompleteTriage(
            encounterId = "enc-stable-01",
            encounterStartedAt = 1000L,
            existingCustomer = customer,
            patientDisplayName = customer.name,
            patientDisplayPhone = customer.phoneNumber,
            condition = condition,
            branchId = "BRANCH-01",
            pharmacistUid = "STAFF-01",
            disposition = TriageDisposition.REFERRAL,
            carePlanText = "Refer",
            followUpDays = 7,
            pharmacistNotes = "",
            evaluation = evaluation,
            persistencePort = persistencePort(),
            completedAt = 2000L
        )

        val retry = CompleteTriage(
            encounterId = "enc-stable-01",
            encounterStartedAt = 1000L,
            existingCustomer = customer,
            patientDisplayName = customer.name,
            patientDisplayPhone = customer.phoneNumber,
            condition = condition,
            branchId = "BRANCH-01",
            pharmacistUid = "STAFF-01",
            disposition = TriageDisposition.REFERRAL,
            carePlanText = "Refer",
            followUpDays = 7,
            pharmacistNotes = "",
            evaluation = evaluation,
            persistencePort = persistencePort(),
            completedAt = 3000L
        )

        assertEquals(
            first.encounter.clientTransactionId,
            retry.encounter.clientTransactionId
        )
        assertEquals("triage_tx_enc-stable-01", first.encounter.clientTransactionId)
    }

}
