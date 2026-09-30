package com.careflux.backend.professional

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.careflux.backend.auth.ServerAuthenticationProvider
import com.careflux.backend.auth.CarefluxServerAuthenticator
import com.careflux.backend.config.BackendServerConfig
import com.careflux.backend.model.BackendApprovalRequest
import com.careflux.backend.model.BackendRecipientRecord
import com.careflux.backend.model.BackendSendMessageRequest
import com.careflux.backend.model.BackendChannel
import com.careflux.backend.service.CarefluxRealTrustedMessagingBackend
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

interface ProfessionalWorkflowStore {
    fun saveMedicineRequest(request: MedicineRequest, clientRequestId: String? = null)
    fun getOrCreateMedicineRequest(clientRequestId: String?, creator: () -> MedicineRequest): MedicineRequest
    fun getMedicineRequest(medicineRequestId: String): MedicineRequest?
    fun getMedicineRequestByClientRequestId(clientRequestId: String): MedicineRequest?
    fun getMedicineRequestsByConversation(conversationId: String): List<MedicineRequest>

    fun saveAvailabilityResults(results: List<AvailabilityResult>)
    fun getAvailabilityResults(medicineRequestId: String): List<AvailabilityResult>

    fun saveRecommendation(recommendation: Recommendation)
    fun markRecommendationSent(recommendationId: String, requestStatus: MedicineRequestStatus, now: Long): Recommendation
    fun getRecommendation(recommendationId: String): Recommendation?
    fun getRecommendationsByMedicineRequest(medicineRequestId: String): List<Recommendation>

    fun saveReferral(referral: Referral)
    fun getOrCreateReferral(recommendationId: String, creator: () -> Referral): Referral
    fun getReferral(referralId: String): Referral?
    fun getReferralByRecommendationId(recommendationId: String): Referral?
    fun getReferralsByMedicineRequest(medicineRequestId: String): List<Referral>

    fun saveReferralEvent(event: ReferralEvent)
    fun saveReferralEventIfAbsent(event: ReferralEvent): Boolean
    fun getReferralEvents(referralId: String): List<ReferralEvent>

    fun saveConsultation(consultation: Consultation)
    fun getConsultation(consultationId: String): Consultation?
    fun getConsultationByConversation(conversationId: String): Consultation?
}

@Serializable
data class ProfessionalWorkflowSnapshot(
    val medicineRequests: List<MedicineRequest> = emptyList(),
    val clientRequestMap: Map<String, String> = emptyMap(),
    val availabilityResults: List<AvailabilityResult> = emptyList(),
    val recommendations: List<Recommendation> = emptyList(),
    val referrals: List<Referral> = emptyList(),
    val referralEvents: List<ReferralEvent> = emptyList(),
    val consultations: List<Consultation> = emptyList()
)

class InMemoryProfessionalWorkflowStore : ProfessionalWorkflowStore {
    override fun markRecommendationSent(
        recommendationId: String,
        requestStatus: MedicineRequestStatus,
        now: Long
    ): Recommendation = synchronized(this) {
        val recommendation = recommendations[recommendationId]
            ?: throw IllegalArgumentException("Recommendation $recommendationId not found.")
        val request = requests[recommendation.medicineRequestId]
            ?: throw IllegalStateException("Associated medicine request not found.")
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
        recommendations[recommendationId] = updatedRecommendation
        requests[request.medicineRequestId] = request.copy(
            status = requestStatus,
            updatedAt = now
        )
        updatedRecommendation
    }

    private val requests = ConcurrentHashMap<String, MedicineRequest>()
    private val clientRequests = ConcurrentHashMap<String, String>() // clientRequestId -> medicineRequestId
    private val availability = ConcurrentHashMap<String, MutableList<AvailabilityResult>>()
    private val recommendations = ConcurrentHashMap<String, Recommendation>()
    private val referrals = ConcurrentHashMap<String, Referral>()
    private val referralEvents = ConcurrentHashMap<String, MutableList<ReferralEvent>>()
    private val consultations = ConcurrentHashMap<String, Consultation>()

    override fun saveMedicineRequest(request: MedicineRequest, clientRequestId: String?) {
        requests[request.medicineRequestId] = request
        if (!clientRequestId.isNullOrBlank()) {
            clientRequests[clientRequestId] = request.medicineRequestId
        }
    }

    override fun getOrCreateMedicineRequest(
        clientRequestId: String?,
        creator: () -> MedicineRequest
    ): MedicineRequest {
        if (clientRequestId.isNullOrBlank()) {
            val created = creator()
            requests[created.medicineRequestId] = created
            return created
        }
        synchronized(this) {
            val existingId = clientRequests[clientRequestId]
            if (existingId != null) {
                val existing = requests[existingId]
                if (existing != null) return existing
            }
            val created = creator()
            requests[created.medicineRequestId] = created
            clientRequests[clientRequestId] = created.medicineRequestId
            return created
        }
    }

    override fun getMedicineRequest(medicineRequestId: String): MedicineRequest? =
        requests[medicineRequestId]

    override fun getMedicineRequestByClientRequestId(clientRequestId: String): MedicineRequest? {
        val reqId = clientRequests[clientRequestId] ?: return null
        return requests[reqId]
    }

    override fun getMedicineRequestsByConversation(conversationId: String): List<MedicineRequest> =
        requests.values.filter { it.conversationId == conversationId }

    override fun saveAvailabilityResults(results: List<AvailabilityResult>) {
        if (results.isEmpty()) return
        val reqId = results.first().medicineRequestId
        availability.computeIfAbsent(reqId) { java.util.concurrent.CopyOnWriteArrayList() }.addAll(results)
    }

    override fun getAvailabilityResults(medicineRequestId: String): List<AvailabilityResult> =
        availability[medicineRequestId] ?: emptyList()

    override fun saveRecommendation(recommendation: Recommendation) {
        recommendations[recommendation.recommendationId] = recommendation
    }

    override fun getRecommendation(recommendationId: String): Recommendation? =
        recommendations[recommendationId]

    override fun getRecommendationsByMedicineRequest(medicineRequestId: String): List<Recommendation> =
        recommendations.values.filter { it.medicineRequestId == medicineRequestId }

    override fun saveReferral(referral: Referral) {
        referrals[referral.referralId] = referral
    }

    override fun getOrCreateReferral(
        recommendationId: String,
        creator: () -> Referral
    ): Referral = synchronized(this) {
        referrals.values.firstOrNull { it.recommendationId == recommendationId } ?: creator().also {
            referrals[it.referralId] = it
        }
    }

    override fun getReferral(referralId: String): Referral? =
        referrals[referralId]

    override fun getReferralByRecommendationId(recommendationId: String): Referral? =
        referrals.values.firstOrNull { it.recommendationId == recommendationId }

    override fun getReferralsByMedicineRequest(medicineRequestId: String): List<Referral> =
        referrals.values.filter { it.medicineRequestId == medicineRequestId }

    override fun saveReferralEvent(event: ReferralEvent) {
        referralEvents.computeIfAbsent(event.referralId) { java.util.concurrent.CopyOnWriteArrayList() }.add(event)
    }

    override fun saveReferralEventIfAbsent(event: ReferralEvent): Boolean = synchronized(this) {
        val events = referralEvents.computeIfAbsent(event.referralId) { java.util.concurrent.CopyOnWriteArrayList() }
        if (events.any { it.type == event.type }) return@synchronized false
        events.add(event)
        true
    }

    override fun getReferralEvents(referralId: String): List<ReferralEvent> =
        referralEvents[referralId] ?: emptyList()

    override fun saveConsultation(consultation: Consultation) {
        consultations[consultation.consultationId] = consultation
    }

    override fun getConsultation(consultationId: String): Consultation? =
        consultations[consultationId]

    override fun getConsultationByConversation(conversationId: String): Consultation? =
        consultations.values.firstOrNull { it.conversationId == conversationId }

    fun snapshot(): ProfessionalWorkflowSnapshot = ProfessionalWorkflowSnapshot(
        medicineRequests = requests.values.toList(),
        clientRequestMap = clientRequests.toMap(),
        availabilityResults = availability.values.flatten(),
        recommendations = recommendations.values.toList(),
        referrals = referrals.values.toList(),
        referralEvents = referralEvents.values.flatten(),
        consultations = consultations.values.toList()
    )
}

class DurableProfessionalWorkflowStore(
    private val storageFile: File = File(
        System.getProperty("java.io.tmpdir"),
        "careflux_workflow_store/workflow_state.json"
    )
) : ProfessionalWorkflowStore {

    private val delegate = InMemoryProfessionalWorkflowStore()
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }

    init {
        storageFile.parentFile?.mkdirs()
        load()
    }

    override fun saveMedicineRequest(request: MedicineRequest, clientRequestId: String?) {
        synchronized(lock) {
            delegate.saveMedicineRequest(request, clientRequestId)
            flush()
        }
    }

    override fun getOrCreateMedicineRequest(
        clientRequestId: String?,
        creator: () -> MedicineRequest
    ): MedicineRequest {
        synchronized(lock) {
            val res = delegate.getOrCreateMedicineRequest(clientRequestId, creator)
            flush()
            return res
        }
    }

    override fun getMedicineRequest(medicineRequestId: String): MedicineRequest? =
        delegate.getMedicineRequest(medicineRequestId)

    override fun getMedicineRequestByClientRequestId(clientRequestId: String): MedicineRequest? =
        delegate.getMedicineRequestByClientRequestId(clientRequestId)

    override fun getMedicineRequestsByConversation(conversationId: String): List<MedicineRequest> =
        delegate.getMedicineRequestsByConversation(conversationId)

    override fun saveAvailabilityResults(results: List<AvailabilityResult>) {
        synchronized(lock) {
            delegate.saveAvailabilityResults(results)
            flush()
        }
    }

    override fun getAvailabilityResults(medicineRequestId: String): List<AvailabilityResult> =
        delegate.getAvailabilityResults(medicineRequestId)

    override fun saveRecommendation(recommendation: Recommendation) {
        synchronized(lock) {
            delegate.saveRecommendation(recommendation)
            flush()
        }
    }

    override fun markRecommendationSent(
        recommendationId: String,
        requestStatus: MedicineRequestStatus,
        now: Long
    ): Recommendation = synchronized(lock) {
        val updated = delegate.markRecommendationSent(recommendationId, requestStatus, now)
        flush()
        updated
    }

    override fun getRecommendation(recommendationId: String): Recommendation? =
        delegate.getRecommendation(recommendationId)

    override fun getRecommendationsByMedicineRequest(medicineRequestId: String): List<Recommendation> =
        delegate.getRecommendationsByMedicineRequest(medicineRequestId)

    override fun saveReferral(referral: Referral) {
        synchronized(lock) {
            delegate.saveReferral(referral)
            flush()
        }
    }

    override fun getOrCreateReferral(
        recommendationId: String,
        creator: () -> Referral
    ): Referral = synchronized(lock) {
        val existing = delegate.getReferralByRecommendationId(recommendationId)
        if (existing != null) return@synchronized existing
        val created = creator()
        delegate.saveReferral(created)
        flush()
        created
    }

    override fun getReferral(referralId: String): Referral? =
        delegate.getReferral(referralId)

    override fun getReferralByRecommendationId(recommendationId: String): Referral? =
        delegate.getReferralByRecommendationId(recommendationId)

    override fun getReferralsByMedicineRequest(medicineRequestId: String): List<Referral> =
        delegate.getReferralsByMedicineRequest(medicineRequestId)

    override fun saveReferralEvent(event: ReferralEvent) {
        synchronized(lock) {
            delegate.saveReferralEvent(event)
            flush()
        }
    }

    override fun saveReferralEventIfAbsent(event: ReferralEvent): Boolean = synchronized(lock) {
        val saved = delegate.saveReferralEventIfAbsent(event)
        if (saved) flush()
        saved
    }

    override fun getReferralEvents(referralId: String): List<ReferralEvent> =
        delegate.getReferralEvents(referralId)

    override fun saveConsultation(consultation: Consultation) {
        synchronized(lock) {
            delegate.saveConsultation(consultation)
            flush()
        }
    }

    override fun getConsultation(consultationId: String): Consultation? =
        delegate.getConsultation(consultationId)

    override fun getConsultationByConversation(conversationId: String): Consultation? =
        delegate.getConsultationByConversation(conversationId)

    private fun load() {
        if (!storageFile.isFile || storageFile.length() == 0L) return
        try {
            val content = storageFile.readText(Charsets.UTF_8)
            if (content.isBlank()) {
                throw IllegalStateException("Professional workflow state file is blank.")
            }
            val snapshot = json.decodeFromString<ProfessionalWorkflowSnapshot>(content)
            snapshot.medicineRequests.forEach { req ->
                val clientId = snapshot.clientRequestMap.entries.firstOrNull { it.value == req.medicineRequestId }?.key
                delegate.saveMedicineRequest(req, clientId)
            }
            snapshot.availabilityResults.groupBy { it.medicineRequestId }.forEach { (_, results) ->
                delegate.saveAvailabilityResults(results)
            }
            snapshot.recommendations.forEach { delegate.saveRecommendation(it) }
            snapshot.referrals.forEach { delegate.saveReferral(it) }
            snapshot.referralEvents.forEach { delegate.saveReferralEvent(it) }
            snapshot.consultations.forEach { delegate.saveConsultation(it) }
        } catch (error: Exception) {
            throw IllegalStateException("Unable to load Careflux professional workflow state.", error)
        }
    }

    private fun flush() {
        val tempFile = File(storageFile.parentFile, storageFile.name + ".tmp." + UUID.randomUUID())
        try {
            val snapshot = delegate.snapshot()
            tempFile.writeText(json.encodeToString(snapshot), Charsets.UTF_8)
            try {
                Files.move(
                    tempFile.toPath(),
                    storageFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tempFile.toPath(),
                    storageFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }
}

/**
 * Production-grade Professional Clinical & Commerce Workflow Service.
 * Coordinates conversation, medicine access, recommendations, referrals, and consultation boundaries.
 * Fails closed on unverified, inactive, suspended, revoked, or cross-tenant access.
 */
private fun defaultProfessionalWorkflowStore(): ProfessionalWorkflowStore =
    if (BackendServerConfig.isProduction) {
        FailClosedProfessionalWorkflowStore()
    } else {
        DurableProfessionalWorkflowStore()
    }

class FailClosedProfessionalWorkflowStore : ProfessionalWorkflowStore {
    private fun unavailable(): Nothing =
        throw IllegalStateException(
            "Professional workflow persistence is not configured for production. " +
                "Configure a shared ProfessionalWorkflowStore before enabling professional workflow endpoints."
        )

    override fun saveMedicineRequest(request: MedicineRequest, clientRequestId: String?) = unavailable()
    override fun getOrCreateMedicineRequest(clientRequestId: String?, creator: () -> MedicineRequest): MedicineRequest = unavailable()
    override fun getMedicineRequest(medicineRequestId: String): MedicineRequest? = unavailable()
    override fun getMedicineRequestByClientRequestId(clientRequestId: String): MedicineRequest? = unavailable()
    override fun getMedicineRequestsByConversation(conversationId: String): List<MedicineRequest> = unavailable()
    override fun saveAvailabilityResults(results: List<AvailabilityResult>) = unavailable()
    override fun getAvailabilityResults(medicineRequestId: String): List<AvailabilityResult> = unavailable()
    override fun saveRecommendation(recommendation: Recommendation) = unavailable()
    override fun markRecommendationSent(recommendationId: String, requestStatus: MedicineRequestStatus, now: Long): Recommendation = unavailable()
    override fun getRecommendation(recommendationId: String): Recommendation? = unavailable()
    override fun getRecommendationsByMedicineRequest(medicineRequestId: String): List<Recommendation> = unavailable()
    override fun saveReferral(referral: Referral) = unavailable()
    override fun getOrCreateReferral(recommendationId: String, creator: () -> Referral): Referral = unavailable()
    override fun getReferral(referralId: String): Referral? = unavailable()
    override fun getReferralByRecommendationId(recommendationId: String): Referral? = unavailable()
    override fun getReferralsByMedicineRequest(medicineRequestId: String): List<Referral> = unavailable()
    override fun saveReferralEvent(event: ReferralEvent) = unavailable()
    override fun saveReferralEventIfAbsent(event: ReferralEvent): Boolean = unavailable()
    override fun getReferralEvents(referralId: String): List<ReferralEvent> = unavailable()
    override fun saveConsultation(consultation: Consultation) = unavailable()
    override fun getConsultation(consultationId: String): Consultation? = unavailable()
    override fun getConsultationByConversation(conversationId: String): Consultation? = unavailable()
}

class ProfessionalWorkflowService(
    val workflowStore: ProfessionalWorkflowStore = defaultProfessionalWorkflowStore(),
    val registrationStore: ProfessionalRegistrationStore = DurableProfessionalRegistrationStore(),
    val routingDirectory: WhatsAppRoutingDirectory = DurableWhatsAppRoutingDirectory(),
    val authenticationProvider: ServerAuthenticationProvider? = null,
    val trustedMessagingBackend: CarefluxRealTrustedMessagingBackend? = null,
    val authorizationToken: String? = null,
    val availabilityProvider: PharmacyAvailabilityProvider = UnconfiguredPharmacyAvailabilityProvider(),
    val messagingScopeProvider: ProfessionalMessagingScopeProvider = FailClosedProfessionalMessagingScopeProvider(),
    val referralFulfillmentExecutor: ProfessionalReferralFulfillmentExecutor =
        FailClosedProfessionalReferralFulfillmentExecutor()
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val inFlightRecommendationSends = ConcurrentHashMap.newKeySet<String>()

    fun withBackendDefaults(
        authenticationProvider: ServerAuthenticationProvider,
        trustedMessagingBackend: CarefluxRealTrustedMessagingBackend
    ): ProfessionalWorkflowService {
        if (this.authenticationProvider != null && this.trustedMessagingBackend != null) return this
        return ProfessionalWorkflowService(
            workflowStore = workflowStore,
            registrationStore = registrationStore,
            routingDirectory = routingDirectory,
            authenticationProvider = this.authenticationProvider ?: authenticationProvider,
            trustedMessagingBackend = this.trustedMessagingBackend ?: trustedMessagingBackend,
            authorizationToken = authorizationToken,
            availabilityProvider = availabilityProvider,
            messagingScopeProvider = messagingScopeProvider,
            referralFulfillmentExecutor = referralFulfillmentExecutor
        )
    }

    /**
     * Retrieves all conversations belonging to the authenticated professional.
     */
    fun getInboxConversations(actingUserUid: String): List<Conversation> {
        val (profile, _) = assertVerifiedActiveProfessional(actingUserUid)
        return routingDirectory.listConversations(profile.professionalId)
    }

    /**
     * Retrieves conversation details, messages, and associated medicine requests.
     * Enforces professional ownership.
     */
    fun getConversationDetail(
        actingUserUid: String,
        conversationId: String
    ): Triple<Conversation, List<ConversationMessage>, List<MedicineRequest>> {
        val (profile, _) = assertVerifiedActiveProfessional(actingUserUid)
        val conversation = routingDirectory.findConversationByConversationId(conversationId)
            ?: throw IllegalArgumentException("Conversation $conversationId not found.")
        if (conversation.professionalId != profile.professionalId) {
            throw SecurityException("Professional ${profile.professionalId} does not own conversation $conversationId")
        }
        val messages = routingDirectory.listMessages(conversationId)
        val requests = workflowStore.getMedicineRequestsByConversation(conversationId)
        return Triple(conversation, messages, requests)
    }

    /**
     * Returns WhatsApp connection status for the authenticated professional.
     */
    fun getWhatsAppConnectionStatus(actingUserUid: String): Pair<Boolean, WhatsAppIdentity?> {
        val (profile, _) = assertVerifiedActiveProfessional(actingUserUid)
        val identities = routingDirectory.listIdentities(profile.professionalId)
        val active = identities.firstOrNull { it.isActive }
        return Pair(active != null, active)
    }

    companion object {
        private val HIGH_RISK_CLINICAL_KEYWORDS = setOf(
            "chest pain", "difficulty breathing", "shortness of breath",
            "overdose", "anaphylaxis", "severe bleeding", "poison",
            "unconscious", "seizure", "stroke", "suicide"
        )
    }

    /**
     * Authoritatively verifies that the acting user has a verified, active professional profile.
     * Fails closed if the professional is pending, rejected, suspended, revoked, or inactive.
     */
    fun assertVerifiedActiveProfessional(userUid: String): Pair<ProfessionalProfile, ProfessionalRegistration> {
        require(userUid.isNotBlank()) { "userUid cannot be blank." }

        val registration = registrationStore.getByUserUid(userUid)
            ?: throw SecurityException("No professional registration found for user $userUid")

        check(registration.status == ProfessionalRegistrationStatus.VERIFIED) {
            "Professional verification required. Current status: ${registration.status}"
        }

        val profile = ProfessionalProfile(
            professionalId = registration.professionalId,
            userUid = registration.userUid,
            displayName = registration.displayName,
            verificationStatus = ProfessionalVerificationStatus.VERIFIED,
            isActive = true
        )

        return Pair(profile, registration)
    }

    /**
     * Creates a medicine request from an active conversation.
     * Enforces professional ownership, verified status, input validation, and request deduplication.
     */
    fun createMedicineRequest(
        actingUserUid: String,
        conversationId: String,
        requestedProductText: String,
        patientLocationText: String? = null,
        clientRequestId: String? = null
    ): MedicineRequest {
        val (profile, _) = assertVerifiedActiveProfessional(actingUserUid)
        require(conversationId.isNotBlank()) { "conversationId cannot be blank." }
        require(requestedProductText.isNotBlank()) { "requestedProductText cannot be blank." }
        require(requestedProductText.trim().length <= 200) { "requestedProductText is too long." }

        val conversation = routingDirectory.findConversationByConversationId(conversationId)
            ?: throw IllegalArgumentException("Conversation $conversationId not found.")
        check(conversation.professionalId == profile.professionalId) {
            "Professional ${profile.professionalId} does not own conversation $conversationId"
        }

        val existingByClientRequestId = clientRequestId?.trim()?.takeIf { it.isNotEmpty() }?.let {
            workflowStore.getMedicineRequestByClientRequestId(it)
        }
        if (existingByClientRequestId != null) {
            check(existingByClientRequestId.professionalId == profile.professionalId) {
                "Cross-professional idempotency key reuse is forbidden."
            }
            check(existingByClientRequestId.conversationId == conversation.conversationId &&
                existingByClientRequestId.patientContactId == conversation.patientContactId &&
                existingByClientRequestId.requestedProductText == requestedProductText.trim() &&
                existingByClientRequestId.patientLocationText == patientLocationText?.trim()
            ) {
                "Idempotency key was reused with a different medicine request payload."
            }
            return existingByClientRequestId
        }

        val request = workflowStore.getOrCreateMedicineRequest(clientRequestId) {
            val now = System.currentTimeMillis()
            MedicineRequest(
                medicineRequestId = "MEDREQ_" + UUID.randomUUID(),
                conversationId = conversation.conversationId,
                professionalId = profile.professionalId,
                patientContactId = conversation.patientContactId,
                requestedProductText = requestedProductText.trim(),
                patientLocationText = patientLocationText?.trim(),
                status = MedicineRequestStatus.REQUESTED,
                createdAt = now,
                updatedAt = now
            )
        }

        check(request.professionalId == profile.professionalId) {
            "Cross-professional access violation on existing request."
        }
        return request
    }

    /**
     * Executes an authoritative availability search.
     *
     * The caller supplies only the medicine request. Pharmacy, branch, product,
     * quantity and inventory provenance are resolved by the server-side
     * availability provider.
     */
    fun searchAuthoritativeAvailability(
        actingUserUid: String,
        medicineRequestId: String
    ): Pair<MedicineRequest, List<AvailabilityResult>> {
        val searched = searchAvailability(actingUserUid, medicineRequestId)
        val authoritative = availabilityProvider.search(searched)

        val results = authoritative.map { item ->
            AvailabilityResult(
                availabilityResultId = "AV_" + UUID.randomUUID(),
                medicineRequestId = searched.medicineRequestId,
                pharmacyId = item.pharmacyId.trim(),
                branchId = item.branchId.trim(),
                productId = item.productId.trim(),
                displayName = item.displayName.trim(),
                distanceMeters = item.distanceMeters,
                availableQuantity = item.availableQuantity,
                inventoryUpdatedAt = item.observedAt,
                requiresConfirmation = item.requiresConfirmation,
                inventoryItemGlobalId = item.inventoryItemGlobalId,
                inventoryBatchGlobalIds = item.inventoryBatchGlobalIds.distinct(),
                inventoryVersion = item.inventoryVersion,
                observedAt = item.observedAt
            )
        }

        check(results.isNotEmpty()) {
            "Authoritative availability search returned no results."
        }

        return recordAuthoritativeAvailability(
            actingUserUid = actingUserUid,
            medicineRequestId = searched.medicineRequestId,
            results = results
        )
    }

    /**
     * Persists only server-authoritative availability results.
     */
    fun recordAuthoritativeAvailability(
        actingUserUid: String,
        medicineRequestId: String,
        results: List<AvailabilityResult>
    ): Pair<MedicineRequest, List<AvailabilityResult>> {
        require(results.isNotEmpty()) { "Authoritative availability results cannot be empty." }
        results.forEach { result ->
            check(result.inventoryItemGlobalId?.isNotBlank() == true) {
                "Authoritative availability requires inventoryItemGlobalId."
            }
            check(result.observedAt > 0L) {
                "Authoritative availability requires a valid observedAt timestamp."
            }
        }
        return recordAvailability(actingUserUid, medicineRequestId, results)
    }

    /**
     * Records availability search initiation.
     */
    fun searchAvailability(
        actingUserUid: String,
        medicineRequestId: String
    ): MedicineRequest {
        val (profile, _) = assertVerifiedActiveProfessional(actingUserUid)
        val request = workflowStore.getMedicineRequest(medicineRequestId)
            ?: throw IllegalArgumentException("Medicine request $medicineRequestId not found.")
        check(request.professionalId == profile.professionalId) {
            "Cross-professional access violation."
        }

        val nextStatus = ProfessionalStateMachine.transitionMedicineRequest(
            request.status,
            MedicineRequestEvent.SEARCH_STARTED
        )
        val updated = request.copy(status = nextStatus, updatedAt = System.currentTimeMillis())
        workflowStore.saveMedicineRequest(updated)
        return updated
    }

    /**
     * Records availability search results for a medicine request and advances status to AVAILABLE.
     */
    fun recordAvailability(
        actingUserUid: String,
        medicineRequestId: String,
        results: List<AvailabilityResult>
    ): Pair<MedicineRequest, List<AvailabilityResult>> {
        val (profile, _) = assertVerifiedActiveProfessional(actingUserUid)
        require(results.isNotEmpty()) { "Availability results cannot be empty." }

        val request = workflowStore.getMedicineRequest(medicineRequestId)
            ?: throw IllegalArgumentException("Medicine request $medicineRequestId not found.")
        check(request.professionalId == profile.professionalId) {
            "Cross-professional access violation."
        }

        results.forEach { result ->
            require(result.medicineRequestId == medicineRequestId) {
                "Availability result references mismatched medicine request."
            }
            require(result.pharmacyId.isNotBlank()) { "pharmacyId cannot be blank." }
            require(result.branchId.isNotBlank()) { "branchId cannot be blank." }
            require(result.productId.isNotBlank()) { "productId cannot be blank." }
            require(!result.inventoryItemGlobalId.isNullOrBlank()) {
                "Availability must carry authoritative inventoryItemGlobalId."
            }
            require(result.observedAt > 0L) {
                "Availability must carry a valid server-side observedAt timestamp."
            }
        }

        workflowStore.saveAvailabilityResults(results)

        val requestAfterSearch = if (request.status == MedicineRequestStatus.REQUESTED) {
            val intermediateStatus = ProfessionalStateMachine.transitionMedicineRequest(
                request.status,
                MedicineRequestEvent.SEARCH_STARTED
            )
            request.copy(status = intermediateStatus)
        } else {
            request
        }

        val nextStatus = ProfessionalStateMachine.transitionMedicineRequest(
            requestAfterSearch.status,
            MedicineRequestEvent.AVAILABILITY_FOUND
        )
        val updated = requestAfterSearch.copy(status = nextStatus, updatedAt = System.currentTimeMillis())
        workflowStore.saveMedicineRequest(updated)
        return Pair(updated, results)
    }

    /**
     * Creates a draft recommendation from an available medicine request.
     */
    fun createRecommendation(
        actingUserUid: String,
        medicineRequestId: String,
        pharmacyId: String,
        branchId: String,
        productId: String,
        messageId: String? = null
    ): Recommendation {
        val (profile, _) = assertVerifiedActiveProfessional(actingUserUid)
        require(pharmacyId.isNotBlank()) { "pharmacyId cannot be blank." }
        require(branchId.isNotBlank()) { "branchId cannot be blank." }
        require(productId.isNotBlank()) { "productId cannot be blank." }

        val request = workflowStore.getMedicineRequest(medicineRequestId)
            ?: throw IllegalArgumentException("Medicine request $medicineRequestId not found.")
        check(request.professionalId == profile.professionalId) {
            "Cross-professional access violation."
        }
        check(request.status == MedicineRequestStatus.AVAILABLE) {
            "Recommendation can only be created from AVAILABLE request (current: ${request.status})"
        }

        val matchingAvailability = workflowStore.getAvailabilityResults(medicineRequestId).any {
            it.pharmacyId == pharmacyId.trim() &&
                it.branchId == branchId.trim() &&
                it.productId == productId.trim()
        }
        check(matchingAvailability) { "Recommendation target is not present in the recorded availability results." }

        val now = System.currentTimeMillis()
        val recommendation = Recommendation(
            recommendationId = "REC_" + UUID.randomUUID(),
            medicineRequestId = request.medicineRequestId,
            professionalId = profile.professionalId,
            patientContactId = request.patientContactId,
            pharmacyId = pharmacyId.trim(),
            branchId = branchId.trim(),
            productId = productId.trim(),
            messageId = messageId,
            status = RecommendationStatus.DRAFT,
            createdAt = now
        )

        workflowStore.saveRecommendation(recommendation)
        return recommendation
    }

    /**
     * Sends the recommendation to the patient via the authoritative Careflux trusted messaging backend
     * and advances the medicine request status to RECOMMENDED only after provider acknowledgement.
     */
    fun sendRecommendation(
        actingUserUid: String,
        recommendationId: String,
        authorizationToken: String? = null
    ): Recommendation {
        val (profile, _) = assertVerifiedActiveProfessional(actingUserUid)
        check(inFlightRecommendationSends.add(recommendationId)) {
            "Recommendation $recommendationId send is already in progress."
        }
        try {
            val recommendation = workflowStore.getRecommendation(recommendationId)
                ?: throw IllegalArgumentException("Recommendation $recommendationId not found.")
            check(recommendation.professionalId == profile.professionalId) {
                "Cross-professional access violation."
            }
            check(recommendation.status == RecommendationStatus.DRAFT) {
                "Recommendation is already in status ${recommendation.status}"
            }

            val request = workflowStore.getMedicineRequest(recommendation.medicineRequestId)
                ?: throw IllegalStateException("Associated medicine request not found.")
            check(request.professionalId == profile.professionalId) {
                "Cross-professional access violation on associated medicine request."
            }

            val nextStatus = ProfessionalStateMachine.transitionMedicineRequest(
                request.status,
                MedicineRequestEvent.RECOMMENDATION_SENT
            )
            val recipientPhone = routingDirectory.listMessages(request.conversationId)
                .asReversed()
                .firstOrNull { it.direction == MessageDirection.INBOUND }
                ?.senderAddress
                ?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Patient WhatsApp recipient could not be resolved.")

            val recommendationText = "Medicine recommendation: " + recommendation.productId +
                " at pharmacy " + recommendation.pharmacyId + ", branch " + recommendation.branchId + "."

            val trustedBackend = trustedMessagingBackend
                ?: throw IllegalStateException("Trusted messaging backend is not configured.")
            val rawToken = authorizationToken?.takeIf { it.isNotBlank() }
                ?: this.authorizationToken?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Authenticated messaging token is required to send a recommendation.")
            val authHeader = if (rawToken.startsWith("Bearer ", ignoreCase = true)) {
                rawToken
            } else {
                "Bearer $rawToken"
            }

            val authProvider = authenticationProvider ?: trustedBackend.authProvider
            val actor = authProvider.authenticate(authHeader)
                ?: throw SecurityException("Invalid or unauthenticated token for recommendation dispatch.")
            if (actor.uid != actingUserUid) {
                throw SecurityException("Authenticated token user ${actor.uid} does not match acting user $actingUserUid.")
            }

            // The pharmacy branch remains recommendation resource metadata.
            // Messaging authorization is resolved independently from the professional.
            val messagingScope = messagingScopeProvider.resolve(profile, actor)
                ?: throw SecurityException(
                    "Professional messaging scope is not configured for " + profile.professionalId + "."
                )
            check(actor.authorizedMessagingScopes.contains(messagingScope.scopeId)) {
                "Authenticated professional is not authorized for messaging scope " + messagingScope.scopeId + "."
            }
            check(messagingScope.organizationId == actor.organizationId) {
                "Professional messaging scope belongs to a different organization."
            }
            check(
                routingDirectory.listIdentities(profile.professionalId)
                    .any { it.identityId == messagingScope.whatsappIdentityId && it.isActive }
            ) {
                "Professional messaging scope is not bound to an active WhatsApp identity."
            }
            trustedBackend.persistenceStore.registerRecipient(
                BackendRecipientRecord(
                    id = "RECIP_" + request.conversationId,
                    organizationId = actor.organizationId,
                    branchId = "",
                    messagingScopeId = messagingScope.scopeId,
                    phoneNumber = recipientPhone,
                    messagingPermitted = true
                )
            )

            val approval = runBlocking {
                trustedBackend.handleCreateApproval(
                    BackendApprovalRequest(
                        messageGlobalId = recommendation.recommendationId,
                        branchId = "",
                        messagingScopeId = messagingScope.scopeId,
                        recipientPhone = recipientPhone,
                        messageContent = recommendationText,
                        channel = BackendChannel.WHATSAPP.name,
                        messageType = "ProfessionalRecommendation"
                    ),
                    authHeader
                )
            }
            check(approval.success) {
                approval.error ?: "Human approval for recommendation messaging was rejected."
            }

            val delivery = runBlocking {
                trustedBackend.handleSendMessage(
                    BackendSendMessageRequest(
                        globalId = recommendation.recommendationId,
                        clientTransactionId = recommendation.recommendationId,
                        branchId = "",
                        messagingScopeId = messagingScope.scopeId,
                        originatingUserUid = actingUserUid,
                        recipientPhone = recipientPhone,
                        messageContent = recommendationText,
                        channel = BackendChannel.WHATSAPP.name,
                        messageType = "ProfessionalRecommendation",
                        approvalToken = approval.approvalId
                    ),
                    authHeader
                )
            }
            check(delivery.success) {
                delivery.error ?: "WhatsApp provider rejected the recommendation."
            }

            val updatedRecommendation = workflowStore.markRecommendationSent(
                recommendationId = recommendation.recommendationId,
                requestStatus = nextStatus,
                now = System.currentTimeMillis()
            )

            routingDirectory.saveMessage(
                ConversationMessage(
                    messageId = "OUT_" + recommendation.recommendationId,
                    conversationId = request.conversationId,
                    direction = MessageDirection.OUTBOUND,
                    senderAddress = profile.professionalId,
                    content = recommendationText,
                    providerMessageId = delivery.providerMessageId,
                    receivedAt = updatedRecommendation.sentAt ?: System.currentTimeMillis()
                )
            )

            return updatedRecommendation
        } finally {
            inFlightRecommendationSends.remove(recommendationId)
        }
    }

    /**
     * Creates a formal pharmacy referral from a sent recommendation.
     */
    fun createReferral(
        actingUserUid: String,
        recommendationId: String
    ): Referral {
        val (profile, _) = assertVerifiedActiveProfessional(actingUserUid)
        val recommendation = workflowStore.getRecommendation(recommendationId)
            ?: throw IllegalArgumentException("Recommendation $recommendationId not found.")
        check(recommendation.professionalId == profile.professionalId) {
            "Cross-professional access violation."
        }
        check(recommendation.status == RecommendationStatus.SENT) {
            "Referral requires a SENT recommendation (current: ${recommendation.status})"
        }

        val existing = workflowStore.getReferralByRecommendationId(recommendation.recommendationId)
        if (existing != null) {
            check(existing.professionalId == profile.professionalId) {
                "Cross-professional referral access violation."
            }
            return existing
        }

        val now = System.currentTimeMillis()
        val referral = workflowStore.getOrCreateReferral(recommendation.recommendationId) {
            Referral(
                referralId = "REF_" + UUID.randomUUID(),
                recommendationId = recommendation.recommendationId,
                medicineRequestId = recommendation.medicineRequestId,
                professionalId = profile.professionalId,
                patientContactId = recommendation.patientContactId,
                pharmacyId = recommendation.pharmacyId,
                branchId = recommendation.branchId,
                productId = recommendation.productId,
                status = ReferralStatus.REFERRED,
                createdAt = now,
                updatedAt = now
            )
        }

        // The store owns the idempotent create boundary. Only the caller that
        // actually created the referral should append the initial event.
        workflowStore.saveReferralEventIfAbsent(
            ReferralEvent(
                eventId = "EVT_" + UUID.randomUUID(),
                referralId = referral.referralId,
                type = ReferralEventType.REFERRED,
                actorId = profile.professionalId,
                createdAt = now
            )
        )

        return referral
    }

    /**
     * Secure pharmacy-side confirmation. Actor identity and branch authorization
     * are derived from the bearer token; clients cannot choose actorId.
     */
    private fun requireAuthorizedPharmacyOperator(
        actor: com.careflux.backend.auth.AuthenticatedActor,
        referral: Referral,
        operation: String
    ) {
        if (!actor.role.equals("Pharmacist", ignoreCase = true) &&
            !actor.role.equals("SuperAdmin", ignoreCase = true)
        ) {
            throw SecurityException(
                "Actor role ${actor.role} is not authorized to $operation referrals."
            )
        }
        if (!actor.authorizedPharmacies.contains(referral.pharmacyId)) {
            throw SecurityException(
                "Authenticated actor is not authorized for referral pharmacy ${referral.pharmacyId}."
            )
        }
        if (!actor.authorizedBranches.contains(referral.branchId)) {
            throw SecurityException(
                "Authenticated actor is not authorized for referral branch ${referral.branchId}."
            )
        }
    }

    /**
     * Secure pharmacy-side confirmation. Actor identity, role, pharmacy and
     * branch authorization are all derived from the bearer token.
     */
    fun confirmReferralAsAuthenticatedActor(
        authorizationHeader: String?,
        referralId: String
    ): Referral {
        val provider = authenticationProvider
            ?: throw IllegalStateException("Authentication provider is not configured.")
        val actor = provider.authenticate(authorizationHeader)
            ?: throw SecurityException("Authentication is required.")
        val referral = workflowStore.getReferral(referralId)
            ?: throw IllegalArgumentException("Referral $referralId not found.")
        requireAuthorizedPharmacyOperator(actor, referral, "confirm")
        return confirmReferralAuthorizedActor(actor.uid, referralId)
    }

    /**
     * Secure pharmacy-side fulfillment. Actor identity, role, pharmacy and
     * branch authorization are all derived from the bearer token.
     */
    fun fulfillReferralAsAuthenticatedActor(
        authorizationHeader: String?,
        referralId: String
    ): Referral {
        val provider = authenticationProvider
            ?: throw IllegalStateException("Authentication provider is not configured.")
        val actor = provider.authenticate(authorizationHeader)
            ?: throw SecurityException("Authentication is required.")
        val referral = workflowStore.getReferral(referralId)
            ?: throw IllegalArgumentException("Referral $referralId not found.")
        requireAuthorizedPharmacyOperator(actor, referral, "fulfill")
        return fulfillReferralAuthorizedActor(actor.uid, referralId)
    }

    /**
     * Confirms the referral by an already-authorized pharmacy actor.
     * HTTP callers must use confirmReferralAsAuthenticatedActor().
     */
    private fun confirmReferralAuthorizedActor(actorId: String, referralId: String): Referral {
        require(actorId.isNotBlank()) { "actorId cannot be blank." }
        val referral = workflowStore.getReferral(referralId)
            ?: throw IllegalArgumentException("Referral $referralId not found.")
        if (referral.status == ReferralStatus.CONFIRMED || referral.status == ReferralStatus.FULFILLED) {
            return referral
        }

        val request = workflowStore.getMedicineRequest(referral.medicineRequestId)
            ?: throw IllegalStateException("Associated medicine request not found.")
        check(request.professionalId == referral.professionalId) {
            "Referral professional does not own the associated medicine request."
        }
        val nextStatus = ProfessionalStateMachine.transitionReferral(
            referral.status,
            ReferralEventType.PHARMACY_CONFIRMED
        )
        val reqStatus = ProfessionalStateMachine.transitionMedicineRequest(
            request.status,
            MedicineRequestEvent.PHARMACY_CONFIRMED
        )
        val now = System.currentTimeMillis()
        val updated = referral.copy(status = nextStatus, updatedAt = now)
        workflowStore.saveReferral(updated)
        workflowStore.saveMedicineRequest(request.copy(status = reqStatus, updatedAt = now))

        workflowStore.saveReferralEventIfAbsent(
            ReferralEvent(
                eventId = "EVT_" + UUID.randomUUID(),
                referralId = referral.referralId,
                type = ReferralEventType.PHARMACY_CONFIRMED,
                actorId = actorId,
                createdAt = now
            )
        )

        return updated
    }

    /**
     * Fulfills a referral only after the authoritative fulfillment executor
     * confirms the inventory/fulfillment operation. The executor owns its own
     * idempotency boundary keyed by referralId.
     */
    private fun fulfillReferralAuthorizedActor(actorId: String, referralId: String): Referral {
        require(actorId.isNotBlank()) { "actorId cannot be blank." }
        val referral = workflowStore.getReferral(referralId)
            ?: throw IllegalArgumentException("Referral $referralId not found.")
        if (referral.status == ReferralStatus.FULFILLED) {
            return referral
        }
        check(referral.status == ReferralStatus.CONFIRMED) {
            "Referral must be CONFIRMED before fulfillment."
        }

        val request = workflowStore.getMedicineRequest(referral.medicineRequestId)
            ?: throw IllegalStateException("Associated medicine request not found.")
        check(request.professionalId == referral.professionalId) {
            "Referral professional does not own the associated medicine request."
        }

        // No workflow state is mutated until the authoritative fulfillment
        // boundary succeeds. This prevents a false FULFILLED state when stock
        // deduction/dispensing fails.
        val fulfillment = referralFulfillmentExecutor.fulfill(referral)

        val reqStatus = ProfessionalStateMachine.transitionMedicineRequest(
            request.status,
            MedicineRequestEvent.FULFILMENT_CONFIRMED
        )
        val now = System.currentTimeMillis()
        val updated = referral.copy(
            status = ReferralStatus.FULFILLED,
            fulfillmentId = fulfillment.fulfillmentId,
            updatedAt = now
        )
        workflowStore.saveReferral(updated)
        workflowStore.saveMedicineRequest(request.copy(status = reqStatus, updatedAt = now))

        workflowStore.saveReferralEventIfAbsent(
            ReferralEvent(
                eventId = "EVT_" + UUID.randomUUID(),
                referralId = referral.referralId,
                type = ReferralEventType.FULFILLED,
                actorId = actorId,
                createdAt = now,
                metadataJson = """{"fulfillmentId":${json.encodeToString(fulfillment.fulfillmentId)}}"""
            )
        )

        return updated
    }

    /**
     * Handles pharmacy stockout/unavailability and creates a NEW alternate referral.
     * Preserves original referral history and lineage (sourceReferralId) rather than mutating it.
     */
    fun handlePharmacyUnavailableAndCreateAlternate(
        actingUserUid: String,
        originalReferralId: String,
        alternatePharmacyId: String,
        alternateBranchId: String,
        alternateProductId: String? = null,
        reason: String
    ): Pair<Referral, Referral> {
        val (profile, _) = assertVerifiedActiveProfessional(actingUserUid)
        require(alternatePharmacyId.isNotBlank()) { "alternatePharmacyId cannot be blank." }
        require(alternateBranchId.isNotBlank()) { "alternateBranchId cannot be blank." }
        require(reason.isNotBlank()) { "reason cannot be blank." }

        val original = workflowStore.getReferral(originalReferralId)
            ?: throw IllegalArgumentException("Referral $originalReferralId not found.")
        check(original.professionalId == profile.professionalId) {
            "Cross-professional access violation."
        }
        check(original.status == ReferralStatus.REFERRED) {
            "Only an active REFERRED referral can be replaced by an alternate referral."
        }

        val resolvedAlternateProductId = (alternateProductId ?: original.productId).trim()
        val alternateAvailabilityExists = workflowStore
            .getAvailabilityResults(original.medicineRequestId)
            .any {
                it.pharmacyId == alternatePharmacyId.trim() &&
                    it.branchId == alternateBranchId.trim() &&
                    it.productId == resolvedAlternateProductId &&
                    !it.inventoryItemGlobalId.isNullOrBlank() &&
                    it.observedAt > 0L
            }
        check(alternateAvailabilityExists) {
            "Alternate pharmacy target is not present in authoritative availability results."
        }

        val now = System.currentTimeMillis()

        // 1. Transition original referral to PHARMACY_UNAVAILABLE
        val updatedOriginalStatus = ProfessionalStateMachine.transitionReferral(
            original.status,
            ReferralEventType.PHARMACY_UNAVAILABLE
        )
        val updatedOriginal = original.copy(status = updatedOriginalStatus, updatedAt = now)
        workflowStore.saveReferral(updatedOriginal)

        workflowStore.saveReferralEvent(
            ReferralEvent(
                eventId = "EVT_" + UUID.randomUUID(),
                referralId = original.referralId,
                type = ReferralEventType.PHARMACY_UNAVAILABLE,
                actorId = profile.professionalId,
                createdAt = now,
                metadataJson = """{"reason":${json.encodeToString(reason.trim())}}"""
            )
        )

        // 2. Create NEW alternate referral preserving attribution lineage
        val alternateReferral = Referral(
            referralId = "REF_ALT_" + UUID.randomUUID(),
            recommendationId = original.recommendationId,
            medicineRequestId = original.medicineRequestId,
            professionalId = original.professionalId,
            patientContactId = original.patientContactId,
            pharmacyId = alternatePharmacyId.trim(),
            branchId = alternateBranchId.trim(),
            productId = resolvedAlternateProductId,
            status = ReferralStatus.REFERRED,
            sourceReferralId = original.referralId, // Attribution history preserved!
            createdAt = now,
            updatedAt = now
        )

        workflowStore.saveReferral(alternateReferral)

        workflowStore.saveReferralEvent(
            ReferralEvent(
                eventId = "EVT_" + UUID.randomUUID(),
                referralId = alternateReferral.referralId,
                type = ReferralEventType.ALTERNATIVE_SELECTED,
                actorId = profile.professionalId,
                createdAt = now,
                metadataJson = """{"sourceReferralId":"${original.referralId}"}"""
            )
        )

        return Pair(updatedOriginal, alternateReferral)
    }

    /**
     * Escalates a conversation to an explicit clinical consultation.
     * Checks for high-risk clinical symptoms and flags them for human pharmacist triage.
     * Prevents autonomous AI decision-making.
     */
    fun escalateToConsultation(
        actingUserUid: String,
        conversationId: String,
        clinicalNotes: String? = null,
        patientMessageText: String? = null
    ): Consultation {
        val (profile, _) = assertVerifiedActiveProfessional(actingUserUid)
        require(conversationId.isNotBlank()) { "conversationId cannot be blank." }

        val conversation = routingDirectory.findConversationByConversationId(conversationId)
            ?: throw IllegalArgumentException("Conversation $conversationId not found.")
        check(conversation.professionalId == profile.professionalId) {
            "Cross-professional access violation."
        }

        val existing = workflowStore.getConsultationByConversation(conversationId)
        if (existing != null && existing.status != ConsultationStatus.CLOSED) {
            return existing
        }

        val isHighRisk = if (!patientMessageText.isNullOrBlank()) {
            val lower = patientMessageText.lowercase()
            HIGH_RISK_CLINICAL_KEYWORDS.any { lower.contains(it) }
        } else false

        val triageNote = when {
            isHighRisk -> "HIGH_RISK: Urgent clinical evaluation required by licensed pharmacist."
            !clinicalNotes.isNullOrBlank() -> clinicalNotes.trim()
            else -> "Clinical consultation initiated."
        }

        val now = System.currentTimeMillis()
        val consultation = Consultation(
            consultationId = "CONS_" + UUID.randomUUID(),
            conversationId = conversation.conversationId,
            professionalId = profile.professionalId,
            patientContactId = conversation.patientContactId,
            status = ConsultationStatus.STARTED,
            isHighRiskClinical = isHighRisk,
            triageNote = triageNote,
            startedAt = now
        )

        workflowStore.saveConsultation(consultation)

        // Update conversation to professional interaction
        routingDirectory.saveConversation(
            conversation.copy(
                interactionType = InteractionType.PROFESSIONAL_INTERACTION,
                status = ConversationStatus.OPEN
            )
        )

        return consultation
    }

    /**
     * Advances clinical consultation lifecycle.
     */
    fun updateConsultationStatus(
        actingUserUid: String,
        consultationId: String,
        event: ConsultationEvent
    ): Consultation {
        val (profile, _) = assertVerifiedActiveProfessional(actingUserUid)
        val consultation = workflowStore.getConsultation(consultationId)
            ?: throw IllegalArgumentException("Consultation $consultationId not found.")
        check(consultation.professionalId == profile.professionalId) {
            "Cross-professional access violation."
        }

        val nextStatus = ProfessionalStateMachine.transitionConsultation(consultation.status, event)
        val now = System.currentTimeMillis()
        val updated = consultation.copy(
            status = nextStatus,
            completedAt = if (nextStatus == ConsultationStatus.COMPLETED) now else consultation.completedAt,
            followUpAt = if (nextStatus == ConsultationStatus.FOLLOW_UP_REQUIRED) now + 86400000L else consultation.followUpAt
        )

        workflowStore.saveConsultation(updated)
        return updated
    }
}
