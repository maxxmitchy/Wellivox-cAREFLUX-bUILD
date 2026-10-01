package com.careflux.backend.persistence

import com.careflux.backend.model.BackendApprovalRecord
import com.careflux.backend.model.BackendAuditRecord
import com.careflux.backend.model.BackendErrorCategory
import com.careflux.backend.model.BackendOutboundMessageRecord
import com.careflux.backend.model.BackendRecipientRecord
import com.careflux.backend.model.BackendSendMessageRequest
import com.careflux.backend.model.BackendSendMessageResponse
import com.careflux.backend.professional.FirebaseAdminFirestore
import com.google.cloud.firestore.DocumentSnapshot
import com.google.cloud.firestore.Firestore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Shared Firestore persistence for the trusted messaging boundary.
 *
 * Firestore is authoritative across backend instances for approvals, recipients,
 * outbound-message records, audit records and completed idempotency results.
 *
 * An in-flight claim is leased. A waiting instance observes the shared completed
 * result; if the owner disappears, the lease eventually expires and a later
 * request may reclaim it. This does not provide provider-side exactly-once delivery:
 * the external provider can accept a message before the backend records its SID.
 */
class FirestoreBackendPersistenceStore(
    private val firestore: Firestore = FirebaseAdminFirestore.get()
) : BackendPersistenceStore {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = true }

    override fun claimOrGet(
        clientTransactionId: String,
        request: BackendSendMessageRequest
    ): IdempotencyClaimResult {
        require(clientTransactionId.isNotBlank()) { "clientTransactionId cannot be blank." }
        val idempotencyRef = idempotencyRef(clientTransactionId)
        val claimRef = claimRef(clientTransactionId)
        val now = System.currentTimeMillis()
        val requestFingerprint = fingerprint(request)

        val result = firestore.runTransaction { transaction ->
            val completed = transaction.get(idempotencyRef).get()
            if (completed.exists()) {
                return@runTransaction ClaimDecision.Completed(
                    decodePayload<DurableIdempotencyEntry>(completed)
                )
            }

            val existingClaim = transaction.get(claimRef).get()
            if (existingClaim.exists()) {
                val existingFingerprint = existingClaim.getString(FIELD_REQUEST_FINGERPRINT)
                val existingLeaseUntil = existingClaim.getLong(FIELD_LEASE_UNTIL) ?: 0L
                require(existingFingerprint == requestFingerprint) {
                    "Conflicting payload for clientTransactionId: $clientTransactionId"
                }
                if (existingLeaseUntil > now) return@runTransaction ClaimDecision.InFlight
            }

            val claimId = UUID.randomUUID().toString()
            transaction.set(
                claimRef,
                mapOf(
                    FIELD_REQUEST_FINGERPRINT to requestFingerprint,
                    FIELD_LEASE_UNTIL to now + CLAIM_LEASE_MS,
                    FIELD_CLAIM_ID to claimId
                )
            )
            ClaimDecision.Claimed(claimId)
        }.get()

        return when (result) {
            is ClaimDecision.Completed -> IdempotencyClaimResult.Completed(result.entry.response)
            is ClaimDecision.Claimed -> IdempotencyClaimResult.Claimed(
                InFlightSlot(clientTransactionId, request, result.claimId)
            )
            ClaimDecision.InFlight -> {
                val deferred = CompletableDeferred<BackendSendMessageResponse>()
                waitForCompletion(clientTransactionId, requestFingerprint, deferred)
                IdempotencyClaimResult.InFlight(deferred)
            }
        }
    }

    override fun finalizeClaim(
        clientTransactionId: String,
        entry: DurableIdempotencyEntry,
        slot: InFlightSlot
    ) {
        val idempotencyRef = idempotencyRef(clientTransactionId)
        val claimRef = claimRef(clientTransactionId)
        firestore.runTransaction { transaction ->
            val existing = transaction.get(idempotencyRef).get()
            if (existing.exists()) {
                val current = decodePayload<DurableIdempotencyEntry>(existing)
                require(isMatchingCompletedEntry(current, entry)) {
                    "Idempotency record is already bound to different content."
                }
                transaction.delete(claimRef)
                return@runTransaction null
            }

            val claim = transaction.get(claimRef).get()
            require(claim.exists()) { "Idempotency claim is missing or has expired." }
            require(claim.getString(FIELD_REQUEST_FINGERPRINT) == fingerprint(slot.request)) {
                "Idempotency claim payload does not match the request."
            }
            require(claim.getString(FIELD_CLAIM_ID) == slot.claimToken) {
                "Idempotency claim is no longer owned by this worker."
            }

            transaction.set(
                idempotencyRef,
                payloadEnvelope(entry, entry.clientTransactionId, entry.recordedTimestamp)
            )
            transaction.delete(claimRef)
            null
        }.get()
        slot.deferred.complete(entry.response)
    }

    override fun releaseClaimOnError(
        clientTransactionId: String,
        slot: InFlightSlot,
        errorResponse: BackendSendMessageResponse
    ) {
        firestore.runTransaction { transaction ->
            val ref = claimRef(clientTransactionId)
            val claim = transaction.get(ref).get()
            if (claim.exists()) {
                require(claim.getString(FIELD_REQUEST_FINGERPRINT) == fingerprint(slot.request)) {
                    "Idempotency claim payload does not match the request."
                }
                require(claim.getString(FIELD_CLAIM_ID) == slot.claimToken) {
                    "Idempotency claim is no longer owned by this worker."
                }
                transaction.delete(ref)
            }
            null
        }.get()
        slot.deferred.complete(errorResponse)
    }

    override fun getIdempotencyRecord(clientTransactionId: String): DurableIdempotencyEntry? =
        idempotencyRef(clientTransactionId).get().get().let {
            if (it.exists()) decodePayload(it) else null
        }

    override fun saveIdempotencyRecord(entry: DurableIdempotencyEntry) {
        firestore.runTransaction { transaction ->
            val ref = idempotencyRef(entry.clientTransactionId)
            val existing = transaction.get(ref).get()
            if (existing.exists()) {
                require(isMatchingCompletedEntry(decodePayload(existing), entry)) {
                    "Idempotency record is already bound to different content."
                }
            } else {
                transaction.set(ref, payloadEnvelope(entry, entry.clientTransactionId, entry.recordedTimestamp))
            }
            null
        }.get()
    }

    override fun getApproval(messageGlobalId: String): BackendApprovalRecord? =
        approvalRef(messageGlobalId).get().get().let {
            if (it.exists()) decodePayload(it) else null
        }

    override fun saveApproval(approval: BackendApprovalRecord) {
        require(approval.messageGlobalId.isNotBlank()) { "messageGlobalId cannot be blank." }
        approvalRef(approval.messageGlobalId)
            .set(payloadEnvelope(approval, approval.messageGlobalId, approval.approvedAtTimestamp)).get()
    }

    override fun revokeApproval(messageGlobalId: String) {
        firestore.runTransaction { transaction ->
            val ref = approvalRef(messageGlobalId)
            val snapshot = transaction.get(ref).get()
            if (snapshot.exists()) {
                val approval = decodePayload<BackendApprovalRecord>(snapshot)
                transaction.set(
                    ref,
                    payloadEnvelope(
                        approval.copy(isRevoked = true),
                        messageGlobalId,
                        approval.approvedAtTimestamp
                    )
                )
            }
            null
        }.get()
    }

    override fun saveOutboundMessage(record: BackendOutboundMessageRecord) {
        require(record.globalId.isNotBlank()) { "globalId cannot be blank." }
        require(record.providerMessageId.isNotBlank()) { "providerMessageId cannot be blank." }

        firestore.runTransaction { transaction ->
            val providerRef = outboundProviderRef(record.providerMessageId)
            val globalRef = outboundGlobalRef(record.globalId)
            val existingProvider = transaction.get(providerRef).get()
            val existingGlobal = transaction.get(globalRef).get()

            if (existingProvider.exists()) {
                require(decodePayload<BackendOutboundMessageRecord>(existingProvider) == record) {
                    "Provider message ID is already bound to different outbound content."
                }
            } else {
                transaction.set(providerRef, payloadEnvelope(record, record.providerMessageId, record.createdAt))
            }

            if (existingGlobal.exists()) {
                require(decodePayload<BackendOutboundMessageRecord>(existingGlobal) == record) {
                    "Message global ID is already bound to different outbound content."
                }
            } else {
                transaction.set(globalRef, payloadEnvelope(record, record.globalId, record.createdAt))
            }
            null
        }.get()
    }

    override fun getMessageByProviderId(providerMessageId: String): BackendOutboundMessageRecord? =
        outboundProviderRef(providerMessageId).get().get().let {
            if (it.exists()) decodePayload(it) else null
        }

    override fun getMessageByGlobalId(globalId: String): BackendOutboundMessageRecord? =
        outboundGlobalRef(globalId).get().get().let {
            if (it.exists()) decodePayload(it) else null
        }

    override fun registerRecipient(recipient: BackendRecipientRecord) {
        val key = recipientKey(recipient.organizationId, recipient.branchId, recipient.phoneNumber)
        recipientRef(key).set(
            payloadEnvelope(recipient, stableKey(key), System.currentTimeMillis())
        ).get()
    }

    override fun isRecipientAuthorized(
        organizationId: String,
        branchId: String,
        recipientPhone: String
    ): Boolean {
        val key = recipientKey(organizationId, branchId, recipientPhone)
        val snapshot = recipientRef(key).get().get()
        return snapshot.exists() && decodePayload<BackendRecipientRecord>(snapshot).messagingPermitted
    }

    override fun recordAuditLog(audit: BackendAuditRecord) {
        require(audit.id.isNotBlank()) { "Audit ID cannot be blank." }
        auditRef(audit.id).set(payloadEnvelope(audit, audit.id, audit.timestamp)).get()
    }

    override fun getAllAuditLogs(): List<BackendAuditRecord> =
        firestore.collection(COLLECTION_AUDIT).get().get().documents
            .map { decodePayload<BackendAuditRecord>(it) }
            .sortedBy { it.timestamp }

    override fun clear() {
        listOf(
            COLLECTION_IDEMPOTENCY,
            COLLECTION_CLAIMS,
            COLLECTION_APPROVALS,
            COLLECTION_OUTBOUND_BY_PROVIDER,
            COLLECTION_OUTBOUND_BY_GLOBAL,
            COLLECTION_RECIPIENTS,
            COLLECTION_AUDIT
        ).forEach { collection ->
            val documents = firestore.collection(collection).get().get().documents
            if (documents.isNotEmpty()) {
                val batch = firestore.batch()
                documents.forEach { batch.delete(it.reference) }
                batch.commit().get()
            }
        }
    }

    override fun reloadFromDisk() {
        // Firestore is the authoritative shared store; there is no local snapshot.
    }

    private fun waitForCompletion(
        clientTransactionId: String,
        requestFingerprint: String,
        deferred: CompletableDeferred<BackendSendMessageResponse>
    ) {
        executor.execute {
            val deadline = System.currentTimeMillis() + CLAIM_WAIT_MS
            while (!deferred.isCompleted && System.currentTimeMillis() < deadline) {
                try {
                    val snapshot = idempotencyRef(clientTransactionId).get().get()
                    if (snapshot.exists()) {
                        val entry = decodePayload<DurableIdempotencyEntry>(snapshot)
                        deferred.complete(entry.response)
                        return@execute
                    }
                } catch (_: Exception) {
                    // Continue through transient Firestore read failures.
                }
                Thread.sleep(POLL_INTERVAL_MS)
            }
            if (!deferred.isCompleted) {
                deferred.complete(
                    temporaryFailure(
                        "A previous dispatch is still in progress. Retry after the shared claim lease expires."
                    )
                )
            }
        }
    }

    private fun temporaryFailure(message: String) = BackendSendMessageResponse(
        success = false,
        error = message,
        errorCode = "IDEMPOTENCY_IN_FLIGHT",
        errorCategory = BackendErrorCategory.TEMPORARY_PROVIDER_FAILURE,
        isRetryable = true,
        provider = "CarefluxTrustedBackend"
    )

    private inline fun <reified T> payloadEnvelope(payload: T, id: String, timestamp: Long): Map<String, Any?> =
        mapOf(FIELD_PAYLOAD to json.encodeToString(payload), FIELD_RECORD_ID to id, FIELD_RECORDED_AT to timestamp)

    private inline fun <reified T> decodePayload(snapshot: DocumentSnapshot): T =
        json.decodeFromString(snapshot.getString(FIELD_PAYLOAD)
            ?: throw IllegalStateException("Firestore trusted messaging document has no payload."))

    private fun isMatchingCompletedEntry(a: DurableIdempotencyEntry, b: DurableIdempotencyEntry): Boolean =
        a.clientTransactionId == b.clientTransactionId &&
            a.requestGlobalId == b.requestGlobalId &&
            a.branchId == b.branchId &&
            a.originatingUserUid == b.originatingUserUid &&
            a.recipientPhone == b.recipientPhone &&
            a.messageContent == b.messageContent &&
            a.channel.equals(b.channel, ignoreCase = true) &&
            a.messageType == b.messageType &&
            a.forceOverrideQuietHours == b.forceOverrideQuietHours &&
            a.templateContentSid == b.templateContentSid &&
            a.templateVariablesJson == b.templateVariablesJson

    private fun fingerprintFromCompleted(entry: DurableIdempotencyEntry): String =
        fingerprint(
            BackendSendMessageRequest(
                globalId = entry.requestGlobalId,
                clientTransactionId = entry.clientTransactionId,
                branchId = entry.branchId,
                originatingUserUid = entry.originatingUserUid,
                recipientPhone = entry.recipientPhone,
                messageContent = entry.messageContent,
                channel = entry.channel,
                messageType = entry.messageType,
                forceOverrideQuietHours = entry.forceOverrideQuietHours,
                templateContentSid = entry.templateContentSid,
                templateVariablesJson = entry.templateVariablesJson
            )
        )

    private fun fingerprint(request: BackendSendMessageRequest): String =
        stableKey(
            listOf(
                request.globalId, request.clientTransactionId, request.branchId,
                request.originatingUserUid, request.recipientPhone, request.messageContent,
                request.channel.uppercase(), request.messageType,
                request.templateContentSid.orEmpty(), request.templateVariablesJson.orEmpty(),
                request.forceOverrideQuietHours.toString()
            ).joinToString("\u0000")
        )

    private fun recipientKey(org: String, branch: String, phone: String): String =
        org + ":" + branch + ":" + phone.trim().replace(" ", "").replace("-", "")

    private fun idempotencyRef(id: String) = firestore.collection(COLLECTION_IDEMPOTENCY).document(requireId(id))
    private fun claimRef(id: String) = firestore.collection(COLLECTION_CLAIMS).document(requireId(id))
    private fun approvalRef(id: String) = firestore.collection(COLLECTION_APPROVALS).document(requireId(id))
    private fun outboundProviderRef(id: String) = firestore.collection(COLLECTION_OUTBOUND_BY_PROVIDER).document(stableKey(id))
    private fun outboundGlobalRef(id: String) = firestore.collection(COLLECTION_OUTBOUND_BY_GLOBAL).document(requireId(id))
    private fun recipientRef(key: String) = firestore.collection(COLLECTION_RECIPIENTS).document(stableKey(key))
    private fun auditRef(id: String) = firestore.collection(COLLECTION_AUDIT).document(requireId(id))

    private fun requireId(value: String): String {
        require(value.isNotBlank()) { "Firestore document ID cannot be blank." }
        require('/' !in value) { "Firestore document ID cannot contain '/'. " }
        return value
    }

    private fun stableKey(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private sealed class ClaimDecision {
        data class Completed(val entry: DurableIdempotencyEntry) : ClaimDecision()
        data class Claimed(val claimId: String) : ClaimDecision()
        data object InFlight : ClaimDecision()
    }

    companion object {
        private const val COLLECTION_IDEMPOTENCY = "trusted_message_idempotency"
        private const val COLLECTION_CLAIMS = "trusted_message_claims"
        private const val COLLECTION_APPROVALS = "trusted_message_approvals"
        private const val COLLECTION_OUTBOUND_BY_PROVIDER = "trusted_outbound_by_provider"
        private const val COLLECTION_OUTBOUND_BY_GLOBAL = "trusted_outbound_by_global"
        private const val COLLECTION_RECIPIENTS = "trusted_message_recipients"
        private const val COLLECTION_AUDIT = "trusted_message_audit"
        private const val FIELD_PAYLOAD = "payload"
        private const val FIELD_RECORD_ID = "recordId"
        private const val FIELD_RECORDED_AT = "recordedAt"
        private const val FIELD_REQUEST_FINGERPRINT = "requestFingerprint"
        private const val FIELD_LEASE_UNTIL = "leaseUntil"
        private const val FIELD_CLAIM_ID = "claimId"
        private const val CLAIM_LEASE_MS = 60_000L
        private const val CLAIM_WAIT_MS = 30_000L
        private const val POLL_INTERVAL_MS = 250L
        private val executor = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "careflux-firestore-idempotency-waiter").apply { isDaemon = true }
        }
    }
}
