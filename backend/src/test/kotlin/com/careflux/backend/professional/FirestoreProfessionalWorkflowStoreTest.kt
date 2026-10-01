package com.careflux.backend.professional

import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

class FirestoreProfessionalWorkflowStoreTest {

    @Before
    fun requireFirestoreEmulator() {
        assumeTrue(
            "FIRESTORE_EMULATOR_HOST must be set for Firestore integration tests.",
            !System.getenv("FIRESTORE_EMULATOR_HOST").isNullOrBlank()
        )
        FirebaseAdminFirestore.resetForTesting()
    }

    @Test
    fun getOrCreateMedicineRequest_isIdempotentAcrossConcurrentCallers() {
        val store = FirestoreProfessionalWorkflowStore()
        val clientRequestId = "client-${UUID.randomUUID()}"
        val executor = Executors.newFixedThreadPool(8)

        try {
            val futures = (1..8).map {
                executor.submit(Callable {
                    store.getOrCreateMedicineRequest(clientRequestId) {
                        newMedicineRequest(
                            requestedProductText = "Concurrent product ${it}"
                        )
                    }
                })
            }

            val results = futures.map { it.get() }

            assertEquals(1, results.map { it.medicineRequestId }.distinct().size)
            assertEquals(
                results.first(),
                store.getMedicineRequestByClientRequestId(clientRequestId)
            )
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun markRecommendationSent_atomicallyUpdatesRecommendationAndRequest() {
        val store = FirestoreProfessionalWorkflowStore()
        val request = newMedicineRequest(
            requestedProductText = "Atomic recommendation",
            status = MedicineRequestStatus.AVAILABLE
        )
        val recommendation = Recommendation(
            recommendationId = "REC_${UUID.randomUUID()}",
            medicineRequestId = request.medicineRequestId,
            professionalId = request.professionalId,
            patientContactId = request.patientContactId,
            pharmacyId = "PHARMACY_A",
            branchId = "BRANCH_A",
            productId = "PRODUCT_A",
            status = RecommendationStatus.DRAFT,
            createdAt = System.currentTimeMillis()
        )

        store.saveMedicineRequest(request)
        store.saveRecommendation(recommendation)

        val updated = store.markRecommendationSent(
            recommendationId = recommendation.recommendationId,
            requestStatus = MedicineRequestStatus.RECOMMENDED,
            now = System.currentTimeMillis()
        )

        assertEquals(RecommendationStatus.SENT, updated.status)
        assertEquals(
            RecommendationStatus.SENT,
            store.getRecommendation(recommendation.recommendationId)?.status
        )
        assertEquals(
            MedicineRequestStatus.RECOMMENDED,
            store.getMedicineRequest(request.medicineRequestId)?.status
        )
    }

    @Test
    fun referralEvents_areIdempotentByEventId() {
        val store = FirestoreProfessionalWorkflowStore()
        val referralId = "REF_${UUID.randomUUID()}"
        val event = ReferralEvent(
            eventId = "EVT_${UUID.randomUUID()}",
            referralId = referralId,
            type = ReferralEventType.REFERRED,
            actorId = "PROF_A",
            createdAt = System.currentTimeMillis()
        )

        store.saveReferralEvent(event)
        store.saveReferralEvent(event)

        val events = store.getReferralEvents(referralId)
        assertEquals(1, events.size)
        assertEquals(event, events.single())
    }

    @Test
    fun consultationQuery_returnsLatestConversationConsultation() {
        val store = FirestoreProfessionalWorkflowStore()
        val conversationId = "CONV_${UUID.randomUUID()}"
        val older = Consultation(
            consultationId = "CONS_${UUID.randomUUID()}",
            conversationId = conversationId,
            professionalId = "PROF_A",
            patientContactId = "PATIENT_A",
            startedAt = 100L
        )
        val newer = older.copy(
            consultationId = "CONS_${UUID.randomUUID()}",
            startedAt = 200L
        )

        store.saveConsultation(older)
        store.saveConsultation(newer)

        val result = store.getConsultationByConversation(conversationId)

        assertNotNull(result)
        assertEquals(newer.consultationId, result!!.consultationId)
        assertTrue(result.startedAt == 200L)
    }

    private fun newMedicineRequest(
        requestedProductText: String,
        status: MedicineRequestStatus = MedicineRequestStatus.REQUESTED
    ): MedicineRequest {
        val now = System.currentTimeMillis()
        return MedicineRequest(
            medicineRequestId = "MED_${UUID.randomUUID()}",
            conversationId = "CONV_${UUID.randomUUID()}",
            professionalId = "PROF_A",
            patientContactId = "PATIENT_A",
            requestedProductText = requestedProductText,
            status = status,
            createdAt = now,
            updatedAt = now
        )
    }
}
