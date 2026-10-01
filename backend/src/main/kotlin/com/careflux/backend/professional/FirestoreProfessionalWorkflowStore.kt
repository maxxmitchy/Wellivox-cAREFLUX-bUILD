package com.careflux.backend.professional

import com.google.cloud.firestore.DocumentReference
import com.google.cloud.firestore.DocumentSnapshot
import com.google.cloud.firestore.CollectionReference
import com.google.cloud.firestore.Firestore
import com.google.cloud.firestore.Query
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Shared, authoritative professional workflow persistence.
 *
 * Documents store a canonical serialized workflow payload plus only the
 * denormalized fields required for server-side queries. All security-sensitive
 * multi-document transitions use Firestore transactions.
 */
class FirestoreProfessionalWorkflowStore(
    private val firestore: Firestore = FirebaseAdminFirestore.get()
) : ProfessionalWorkflowStore {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = true
    }

    override fun saveMedicineRequest(request: MedicineRequest, clientRequestId: String?) {
        if (clientRequestId.isNullOrBlank()) {
            medicineRequestRef(request.medicineRequestId).set(requestEnvelope(request)).get()
            return
        }

        val clientKeyRef = clientRequestKeyRef(clientRequestId)
        val requestRef = medicineRequestRef(request.medicineRequestId)

        firestore.runTransaction { transaction ->
            val existingKey = transaction.get(clientKeyRef).get()
            if (existingKey.exists()) {
                val existingRequestId = existingKey.getString(FIELD_REQUEST_ID)
                require(existingRequestId == request.medicineRequestId) {
                    "clientRequestId is already bound to another medicine request."
                }
            } else {
                transaction.set(
                    clientKeyRef,
                    mapOf(
                        FIELD_REQUEST_ID to request.medicineRequestId,
                        FIELD_CLIENT_REQUEST_ID to clientRequestId
                    )
                )
            }
            transaction.set(requestRef, requestEnvelope(request, clientRequestId))
            null
        }.get()
    }

    override fun getOrCreateMedicineRequest(
        clientRequestId: String?,
        creator: () -> MedicineRequest
    ): MedicineRequest {
        if (clientRequestId.isNullOrBlank()) {
            val created = creator()
            medicineRequestRef(created.medicineRequestId).set(requestEnvelope(created)).get()
            return created
        }

        val clientKeyRef = clientRequestKeyRef(clientRequestId)
        return firestore.runTransaction { transaction ->
            val keySnapshot = transaction.get(clientKeyRef).get()
            if (keySnapshot.exists()) {
                val requestId = keySnapshot.getString(FIELD_REQUEST_ID)
                    ?: throw IllegalStateException(
                        "Medicine request id missing from client idempotency key."
                    )
                val requestSnapshot = transaction.get(medicineRequestRef(requestId)).get()
                if (!requestSnapshot.exists()) {
                    throw IllegalStateException(
                        "Medicine request $requestId referenced by client idempotency key does not exist."
                    )
                }
                return@runTransaction decode<MedicineRequest>(requestSnapshot)
            }

            val created = creator()
            transaction.set(
                clientKeyRef,
                mapOf(
                    FIELD_REQUEST_ID to created.medicineRequestId,
                    FIELD_CLIENT_REQUEST_ID to clientRequestId
                )
            )
            transaction.set(
                medicineRequestRef(created.medicineRequestId),
                requestEnvelope(created, clientRequestId)
            )
            created
        }.get()
    }

    override fun getMedicineRequest(medicineRequestId: String): MedicineRequest? =
        medicineRequestRef(medicineRequestId).get().get().toModelOrNull()

    override fun getMedicineRequestByClientRequestId(clientRequestId: String): MedicineRequest? {
        val key = clientRequestKeyRef(clientRequestId).get().get()
        if (!key.exists()) return null
        val requestId = key.getString(FIELD_REQUEST_ID) ?: return null
        return getMedicineRequest(requestId)
    }

    override fun getMedicineRequestsByConversation(conversationId: String): List<MedicineRequest> =
        medicineRequests()
            .whereEqualTo(FIELD_CONVERSATION_ID, conversationId)
            .get().get().documents
            .map { decode<MedicineRequest>(it) }

    override fun saveAvailabilityResults(results: List<AvailabilityResult>) {
        if (results.isEmpty()) return
        val medicineRequestId = results.first().medicineRequestId
        require(results.all { it.medicineRequestId == medicineRequestId }) {
            "All availability results in one write must belong to the same medicine request."
        }

        val batch = firestore.batch()
        results.forEach { result ->
            batch.set(
                availabilityRef(result.availabilityResultId),
                mapOf(
                    FIELD_PAYLOAD to json.encodeToString(result),
                    FIELD_MEDICINE_REQUEST_ID to result.medicineRequestId
                )
            )
        }
        batch.commit().get()
    }

    override fun getAvailabilityResults(medicineRequestId: String): List<AvailabilityResult> =
        availability()
            .whereEqualTo(FIELD_MEDICINE_REQUEST_ID, medicineRequestId)
            .get().get().documents
            .map { decode<AvailabilityResult>(it) }

    override fun saveRecommendation(recommendation: Recommendation) {
        recommendationRef(recommendation.recommendationId).set(
            mapOf(
                FIELD_PAYLOAD to json.encodeToString(recommendation),
                FIELD_MEDICINE_REQUEST_ID to recommendation.medicineRequestId
            )
        ).get()
    }

    override fun markRecommendationSent(
        recommendationId: String,
        requestStatus: MedicineRequestStatus,
        now: Long
    ): Recommendation {
        val recommendationDocument = recommendationRef(recommendationId)

        return firestore.runTransaction { transaction ->
            val recommendationSnapshot = transaction.get(recommendationDocument).get()
            if (!recommendationSnapshot.exists()) {
                throw IllegalArgumentException("Recommendation $recommendationId not found.")
            }

            val recommendation = decode<Recommendation>(recommendationSnapshot)
            val requestRef = medicineRequestRef(recommendation.medicineRequestId)
            val requestSnapshot = transaction.get(requestRef).get()
            if (!requestSnapshot.exists()) {
                throw IllegalStateException("Associated medicine request not found.")
            }

            val request = decode<MedicineRequest>(requestSnapshot)
            check(recommendation.status == RecommendationStatus.DRAFT) {
                "Recommendation is already in status ${recommendation.status}"
            }
            check(request.status == MedicineRequestStatus.AVAILABLE) {
                "Medicine request must be AVAILABLE before sending recommendation."
            }

            val updatedRecommendation = recommendation.copy(
                status = RecommendationStatus.SENT,
                sentAt = now
            )
            val updatedRequest = request.copy(
                status = requestStatus,
                updatedAt = now
            )

            transaction.set(
                recommendationDocument,
                mapOf(
                    FIELD_PAYLOAD to json.encodeToString(updatedRecommendation),
                    FIELD_MEDICINE_REQUEST_ID to updatedRecommendation.medicineRequestId
                )
            )
            transaction.set(requestRef, requestEnvelope(updatedRequest))

            updatedRecommendation
        }.get()
    }

    override fun getRecommendation(recommendationId: String): Recommendation? =
        recommendationRef(recommendationId).get().get().toModelOrNull()

    override fun getRecommendationsByMedicineRequest(
        medicineRequestId: String
    ): List<Recommendation> =
        recommendations()
            .whereEqualTo(FIELD_MEDICINE_REQUEST_ID, medicineRequestId)
            .get().get().documents
            .map { decode<Recommendation>(it) }

    override fun saveReferral(referral: Referral) {
        referralRef(referral.referralId).set(
            mapOf(
                FIELD_PAYLOAD to json.encodeToString(referral),
                FIELD_MEDICINE_REQUEST_ID to referral.medicineRequestId,
                FIELD_RECOMMENDATION_ID to referral.recommendationId
            )
        ).get()
    }
    override fun transitionReferralAndRequest(
        referralId: String,
        expectedReferralStatus: ReferralStatus,
        nextReferralStatus: ReferralStatus,
        expectedRequestStatus: MedicineRequestStatus,
        nextRequestStatus: MedicineRequestStatus,
        event: ReferralEvent
    ): Referral {
        require(event.referralId == referralId) { "Referral event must target the transitioned referral." }
        return firestore.runTransaction { transaction ->
            val referralRef = referralRef(referralId)
            val referralSnapshot = transaction.get(referralRef).get()
            if (!referralSnapshot.exists()) throw IllegalArgumentException("Referral $referralId not found.")
            val referral = decode<Referral>(referralSnapshot)
            val requestRef = medicineRequestRef(referral.medicineRequestId)
            val requestSnapshot = transaction.get(requestRef).get()
            if (!requestSnapshot.exists()) throw IllegalStateException("Associated medicine request not found.")
            val request = decode<MedicineRequest>(requestSnapshot)
            val eventRef = referralEventRef(referralId, event.eventId)
            val eventSnapshot = transaction.get(eventRef).get()
            check(referral.status == expectedReferralStatus) { "Referral is not in the expected state." }
            check(request.status == expectedRequestStatus) { "Medicine request is not in the expected state." }
            check(!eventSnapshot.exists()) { "Referral event already exists." }
            val updatedReferral = referral.copy(status = nextReferralStatus, updatedAt = event.createdAt)
            val updatedRequest = request.copy(status = nextRequestStatus, updatedAt = event.createdAt)
            transaction.set(referralRef, mapOf(
                FIELD_PAYLOAD to json.encodeToString(updatedReferral),
                FIELD_MEDICINE_REQUEST_ID to updatedReferral.medicineRequestId,
                FIELD_RECOMMENDATION_ID to updatedReferral.recommendationId
            ))
            transaction.set(requestRef, requestEnvelope(updatedRequest))
            transaction.set(eventRef, mapOf(
                FIELD_PAYLOAD to json.encodeToString(event),
                FIELD_REFERRAL_ID to event.referralId,
                FIELD_EVENT_TYPE to event.type.name
            ))
            updatedReferral
        }.get()
    }

    override fun replaceReferralWithAlternate(
        originalReferralId: String,
        expectedOriginalStatus: ReferralStatus,
        updatedOriginalStatus: ReferralStatus,
        alternateReferral: Referral,
        originalEvent: ReferralEvent,
        alternateEvent: ReferralEvent
    ): Pair<Referral, Referral> {
        require(originalEvent.referralId == originalReferralId) { "Original event must target the original referral." }
        require(alternateEvent.referralId == alternateReferral.referralId) { "Alternate event must target the alternate referral." }
        return firestore.runTransaction { transaction ->
            val originalRef = referralRef(originalReferralId)
            val originalSnapshot = transaction.get(originalRef).get()
            if (!originalSnapshot.exists()) throw IllegalArgumentException("Referral $originalReferralId not found.")
            val original = decode<Referral>(originalSnapshot)
            val alternateRef = referralRef(alternateReferral.referralId)
            val alternateSnapshot = transaction.get(alternateRef).get()
            val originalEventRef = referralEventRef(originalReferralId, originalEvent.eventId)
            val alternateEventRef = referralEventRef(alternateReferral.referralId, alternateEvent.eventId)
            val originalEventSnapshot = transaction.get(originalEventRef).get()
            val alternateEventSnapshot = transaction.get(alternateEventRef).get()
            check(original.status == expectedOriginalStatus) { "Original referral is not in the expected state." }
            check(alternateReferral.sourceReferralId == originalReferralId) { "Alternate referral must preserve lineage." }
            check(alternateReferral.medicineRequestId == original.medicineRequestId) { "Alternate referral must use the original medicine request." }
            check(!alternateSnapshot.exists()) { "Alternate referral already exists." }
            check(!originalEventSnapshot.exists()) { "Original referral event already exists." }
            check(!alternateEventSnapshot.exists()) { "Alternate referral event already exists." }
            val updatedOriginal = original.copy(status = updatedOriginalStatus, updatedAt = originalEvent.createdAt)
            transaction.set(originalRef, mapOf(
                FIELD_PAYLOAD to json.encodeToString(updatedOriginal),
                FIELD_MEDICINE_REQUEST_ID to updatedOriginal.medicineRequestId,
                FIELD_RECOMMENDATION_ID to updatedOriginal.recommendationId
            ))
            transaction.set(alternateRef, mapOf(
                FIELD_PAYLOAD to json.encodeToString(alternateReferral),
                FIELD_MEDICINE_REQUEST_ID to alternateReferral.medicineRequestId,
                FIELD_RECOMMENDATION_ID to alternateReferral.recommendationId
            ))
            transaction.set(originalEventRef, mapOf(
                FIELD_PAYLOAD to json.encodeToString(originalEvent),
                FIELD_REFERRAL_ID to originalEvent.referralId,
                FIELD_EVENT_TYPE to originalEvent.type.name
            ))
            transaction.set(alternateEventRef, mapOf(
                FIELD_PAYLOAD to json.encodeToString(alternateEvent),
                FIELD_REFERRAL_ID to alternateEvent.referralId,
                FIELD_EVENT_TYPE to alternateEvent.type.name
            ))
            Pair(updatedOriginal, alternateReferral)
        }.get()
    }

    override fun getReferral(referralId: String): Referral? =
        referralRef(referralId).get().get().toModelOrNull()

    override fun getReferralsByMedicineRequest(
        medicineRequestId: String
    ): List<Referral> =
        referrals()
            .whereEqualTo(FIELD_MEDICINE_REQUEST_ID, medicineRequestId)
            .get().get().documents
            .map { decode<Referral>(it) }

    override fun saveReferralEvent(event: ReferralEvent) {
        val ref = referralEventRef(event.referralId, event.eventId)
        firestore.runTransaction { transaction ->
            val existing = transaction.get(ref).get()
            if (!existing.exists()) {
                transaction.set(
                    ref,
                    mapOf(
                        FIELD_PAYLOAD to json.encodeToString(event),
                        FIELD_REFERRAL_ID to event.referralId,
                        FIELD_EVENT_TYPE to event.type.name
                    )
                )
            } else {
                val existingEvent = decode<ReferralEvent>(existing)
                check(existingEvent == event) {
                    "Referral event ${event.eventId} already exists with different contents."
                }
            }
            null
        }.get()
    }

    override fun getReferralEvents(referralId: String): List<ReferralEvent> =
        referralEvents(referralId)
            .get().get().documents
            .map { decode<ReferralEvent>(it) }
            .sortedBy { it.createdAt }

    override fun saveConsultation(consultation: Consultation) {
        consultationRef(consultation.consultationId).set(
            mapOf(
                FIELD_PAYLOAD to json.encodeToString(consultation),
                FIELD_CONVERSATION_ID to consultation.conversationId,
                FIELD_STARTED_AT to consultation.startedAt
            )
        ).get()
    }

    override fun getConsultation(consultationId: String): Consultation? =
        consultationRef(consultationId).get().get().toModelOrNull()

    override fun getConsultationByConversation(
        conversationId: String
    ): Consultation? =
        consultations()
            .whereEqualTo(FIELD_CONVERSATION_ID, conversationId)
            .get().get().documents
            .sortedByDescending { it.getLong(FIELD_STARTED_AT) ?: 0L }
            .firstOrNull()
            ?.let { decode<Consultation>(it) }

    private fun requestEnvelope(
        request: MedicineRequest,
        clientRequestId: String? = null
    ): Map<String, Any?> = buildMap {
        put(FIELD_PAYLOAD, json.encodeToString(request))
        put(FIELD_CONVERSATION_ID, request.conversationId)
        clientRequestId?.let { put(FIELD_CLIENT_REQUEST_ID, it) }
    }

    private inline fun <reified T> decode(snapshot: DocumentSnapshot): T {
        val payload = snapshot.getString(FIELD_PAYLOAD)
            ?: throw IllegalStateException(
                "Firestore professional workflow document ${snapshot.reference.path} has no payload."
            )
        return json.decodeFromString(payload)
    }

    private inline fun <reified T> DocumentSnapshot.toModelOrNull(): T? =
        if (exists()) decode<T>(this) else null

    private fun medicineRequests(): CollectionReference =
        firestore.collection(COLLECTION_MEDICINE_REQUESTS)

    private fun availability(): CollectionReference =
        firestore.collection(COLLECTION_AVAILABILITY)

    private fun recommendations(): CollectionReference =
        firestore.collection(COLLECTION_RECOMMENDATIONS)

    private fun referrals(): CollectionReference =
        firestore.collection(COLLECTION_REFERRALS)

    private fun consultations(): CollectionReference =
        firestore.collection(COLLECTION_CONSULTATIONS)

    private fun medicineRequestRef(id: String): DocumentReference =
        medicineRequests().document(requireDocumentId(id))

    private fun clientRequestKeyRef(clientRequestId: String): DocumentReference =
        firestore.collection(COLLECTION_CLIENT_REQUEST_KEYS)
            .document(stableKey(clientRequestId))

    private fun availabilityRef(id: String): DocumentReference =
        availability().document(requireDocumentId(id))

    private fun recommendationRef(id: String): DocumentReference =
        recommendations().document(requireDocumentId(id))

    private fun referralRef(id: String): DocumentReference =
        referrals().document(requireDocumentId(id))

    private fun referralEventRef(
        referralId: String,
        eventId: String
    ): DocumentReference =
        referralRef(referralId)
            .collection(COLLECTION_EVENTS)
            .document(requireDocumentId(eventId))

    private fun consultationRef(id: String): DocumentReference =
        consultations().document(requireDocumentId(id))

    private fun referralEvents(referralId: String): Query =
        referralRef(referralId).collection(COLLECTION_EVENTS)

    private fun requireDocumentId(value: String): String {
        require(value.isNotBlank()) { "Firestore document id cannot be blank." }
        require('/' !in value) {
            "Firestore document id cannot contain '/'. value=${value}"
        }
        return value
    }

    private fun stableKey(value: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val FIELD_PAYLOAD = "payload"
        private const val FIELD_REQUEST_ID = "medicineRequestId"
        private const val FIELD_CLIENT_REQUEST_ID = "clientRequestId"
        private const val FIELD_CONVERSATION_ID = "conversationId"
        private const val FIELD_MEDICINE_REQUEST_ID = "medicineRequestId"
        private const val FIELD_RECOMMENDATION_ID = "recommendationId"
        private const val FIELD_REFERRAL_ID = "referralId"
        private const val FIELD_EVENT_TYPE = "eventType"
        private const val FIELD_STARTED_AT = "startedAt"

        private const val COLLECTION_MEDICINE_REQUESTS = "professional_medicine_requests"
        private const val COLLECTION_CLIENT_REQUEST_KEYS = "professional_medicine_request_keys"
        private const val COLLECTION_AVAILABILITY = "professional_availability_results"
        private const val COLLECTION_RECOMMENDATIONS = "professional_recommendations"
        private const val COLLECTION_REFERRALS = "professional_referrals"
        private const val COLLECTION_CONSULTATIONS = "professional_consultations"
        private const val COLLECTION_EVENTS = "events"
    }
}
