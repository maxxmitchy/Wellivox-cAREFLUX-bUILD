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
    fun referralTransition_isAtomicAcrossReferralRequestAndEvent() {
        val store = FirestoreProfessionalWorkflowStore()
        val request = newMedicineRequest(
            requestedProductText = "Atomic referral",
            status = MedicineRequestStatus.RECOMMENDED
        )
        val referral = Referral(
            referralId = "REF_${UUID.randomUUID()}",
            recommendationId = "REC_${UUID.randomUUID()}",
            medicineRequestId = request.medicineRequestId,
            professionalId = request.professionalId,
            patientContactId = request.patientContactId,
            pharmacyId = "PHARMACY_A",
            branchId = "BRANCH_A",
            productId = "PRODUCT_A",
            status = ReferralStatus.REFERRED,
            createdAt = request.createdAt,
            updatedAt = request.createdAt
        )
        store.saveMedicineRequest(request)
        store.saveReferral(referral)
        val event = ReferralEvent(
            eventId = "EVT_${UUID.randomUUID()}",
            referralId = referral.referralId,
            type = ReferralEventType.PHARMACY_CONFIRMED,
            actorId = "PHARMACY_A",
            createdAt = System.currentTimeMillis()
        )

        val updated = store.transitionReferralAndRequest(
            referralId = referral.referralId,
            expectedReferralStatus = ReferralStatus.REFERRED,
            nextReferralStatus = ReferralStatus.PHARMACY_CONFIRMED,
            expectedRequestStatus = MedicineRequestStatus.RECOMMENDED,
            nextRequestStatus = MedicineRequestStatus.PHARMACY_CONFIRMED,
            event = event
        )

        assertEquals(ReferralStatus.PHARMACY_CONFIRMED, updated.status)
        assertEquals(ReferralStatus.PHARMACY_CONFIRMED, store.getReferral(referral.referralId)?.status)
        assertEquals(MedicineRequestStatus.PHARMACY_CONFIRMED, store.getMedicineRequest(request.medicineRequestId)?.status)
        assertEquals(listOf(event), store.getReferralEvents(referral.referralId))
    }

    @Test
    fun alternateReferralReplacement_isAtomicAcrossOriginalAlternateAndEvents() {
        val store = FirestoreProfessionalWorkflowStore()
        val request = newMedicineRequest("Atomic alternate", MedicineRequestStatus.RECOMMENDED)
        val original = Referral(
            referralId = "REF_${UUID.randomUUID()}",
            recommendationId = "REC_${UUID.randomUUID()}",
            medicineRequestId = request.medicineRequestId,
            professionalId = request.professionalId,
            patientContactId = request.patientContactId,
            pharmacyId = "PHARMACY_A",
            branchId = "BRANCH_A",
            productId = "PRODUCT_A",
            status = ReferralStatus.REFERRED,
            createdAt = request.createdAt,
            updatedAt = request.createdAt
        )
        val alternate = original.copy(
            referralId = "REF_ALT_${UUID.randomUUID()}",
            pharmacyId = "PHARMACY_B",
            branchId = "BRANCH_B",
            sourceReferralId = original.referralId
        )
        store.saveMedicineRequest(request)
        store.saveReferral(original)
        val now = System.currentTimeMillis()
        val originalEvent = ReferralEvent(
            eventId = "EVT_${UUID.randomUUID()}",
            referralId = original.referralId,
            type = ReferralEventType.PHARMACY_UNAVAILABLE,
            actorId = "PROF_A",
            createdAt = now
        )
        val alternateEvent = ReferralEvent(
            eventId = "EVT_${UUID.randomUUID()}",
            referralId = alternate.referralId,
            type = ReferralEventType.ALTERNATIVE_SELECTED,
            actorId = "PROF_A",
            createdAt = now
        )

        val result = store.replaceReferralWithAlternate(
            originalReferralId = original.referralId,
            expectedOriginalStatus = ReferralStatus.REFERRED,
            updatedOriginalStatus = ReferralStatus.PHARMACY_UNAVAILABLE,
            alternateReferral = alternate,
            originalEvent = originalEvent,
            alternateEvent = alternateEvent
        )

        assertEquals(ReferralStatus.PHARMACY_UNAVAILABLE, result.first.status)
        assertEquals(ReferralStatus.REFERRED, result.second.status)
        assertEquals(ReferralStatus.PHARMACY_UNAVAILABLE, store.getReferral(original.referralId)?.status)
        assertEquals(ReferralStatus.REFERRED, store.getReferral(alternate.referralId)?.status)
        assertEquals(listOf(originalEvent), store.getReferralEvents(original.referralId))
        assertEquals(listOf(alternateEvent), store.getReferralEvents(alternate.referralId))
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
