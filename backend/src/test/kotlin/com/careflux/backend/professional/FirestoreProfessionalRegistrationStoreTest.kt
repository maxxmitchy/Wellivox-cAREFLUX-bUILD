package com.careflux.backend.professional

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class FirestoreProfessionalRegistrationStoreTest {

    @Before
    fun requireFirestoreEmulator() {
        assumeTrue(
            "FIRESTORE_EMULATOR_HOST must be set for Firestore integration tests.",
            !System.getenv("FIRESTORE_EMULATOR_HOST").isNullOrBlank()
        )
        FirebaseAdminFirestore.resetForTesting()
    }

    @Test
    fun getOrCreateRegistration_isIdempotentAcrossConcurrentCallers() {
        val store = FirestoreProfessionalRegistrationStore()
        val userUid = "USER_" + UUID.randomUUID()
        val executor = Executors.newFixedThreadPool(8)

        try {
            val futures = (1..8).map { index ->
                executor.submit(Callable {
                    store.getOrCreateRegistration(
                        userUid = userUid,
                        displayName = "Pharmacist " + index,
                        practiceMode = ProfessionalPracticeMode.PHARMACY_AFFILIATED
                    )
                })
            }

            val results = futures.map { it.get() }

            assertEquals(1, results.map { it.registrationId }.distinct().size)
            assertEquals(1, results.map { it.professionalId }.distinct().size)
            assertEquals(userUid, results.first().userUid)
            assertEquals(
                results.first().registrationId,
                store.getByUserUid(userUid)?.registrationId
            )
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun registrationAndSubmission_roundTripThroughFirestore() {
        val store = FirestoreProfessionalRegistrationStore()
        val registration = store.getOrCreateRegistration(
            userUid = "USER_" + UUID.randomUUID(),
            displayName = "Test Pharmacist",
            practiceMode = ProfessionalPracticeMode.PHARMACY_AFFILIATED
        )

        val submission = ProfessionalVerificationSubmission(
            submissionId = "SUB_" + UUID.randomUUID(),
            registrationId = registration.registrationId,
            professionalId = registration.professionalId,
            legalName = "Test Pharmacist",
            professionalRegistrationNumber = "REG-" + UUID.randomUUID(),
            submittedAt = System.currentTimeMillis(),
            supportingDocumentReferences = listOf("doc://verification/1")
        )

        store.saveSubmission(submission)

        assertEquals(registration, store.getByRegistrationId(registration.registrationId))
        assertEquals(registration, store.getByUserUid(registration.userUid))
        assertNotNull(store.getSubmission(registration.registrationId))
        assertEquals(submission, store.getSubmission(registration.registrationId))
        assertTrue(store.getSubmission(registration.registrationId)!!.supportingDocumentReferences.isNotEmpty())
    }
}
