package com.careflux.backend.persistence

import com.careflux.backend.model.BackendApprovalRecord
import com.careflux.backend.model.BackendAuditRecord
import com.careflux.backend.model.BackendOutboundMessageRecord
import com.careflux.backend.model.BackendRecipientRecord
import com.careflux.backend.model.BackendSendMessageRequest
import com.careflux.backend.model.BackendSendMessageResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID

@Serializable
data class DurableIdempotencyEntry(
    val clientTransactionId: String,
    val requestGlobalId: String,
    val branchId: String,
    val originatingUserUid: String,
    val recipientPhone: String,
    val messageContent: String,
    val channel: String,
    val messageType: String = "General",
    val forceOverrideQuietHours: Boolean = false,
    val templateReference: String? = null,
    val templateVariablesJson: String? = null,
    val response: BackendSendMessageResponse,
    val recordedTimestamp: Long,
    val messagingScopeId: String? = null
)

sealed class IdempotencyClaimResult {
    data class Claimed(val slot: InFlightSlot) : IdempotencyClaimResult()
    data class Completed(val response: BackendSendMessageResponse) : IdempotencyClaimResult()
    data class InFlight(val deferred: CompletableDeferred<BackendSendMessageResponse>) : IdempotencyClaimResult()
    data class Conflict(val reason: String) : IdempotencyClaimResult()
}

class InFlightSlot(
    val clientTransactionId: String,
    val request: BackendSendMessageRequest,
    val claimToken: String = UUID.randomUUID().toString(),
    val deferred: CompletableDeferred<BackendSendMessageResponse> = CompletableDeferred()
)

interface BackendPersistenceStore {
    fun claimOrGet(clientTransactionId: String, request: BackendSendMessageRequest): IdempotencyClaimResult
    fun finalizeClaim(clientTransactionId: String, entry: DurableIdempotencyEntry, slot: InFlightSlot)
    fun releaseClaimOnError(clientTransactionId: String, slot: InFlightSlot, errorResponse: BackendSendMessageResponse)

    fun getIdempotencyRecord(clientTransactionId: String): DurableIdempotencyEntry?
    fun saveIdempotencyRecord(entry: DurableIdempotencyEntry)

    fun getApproval(messageGlobalId: String): BackendApprovalRecord?
    fun saveApproval(approval: BackendApprovalRecord)
    fun revokeApproval(messageGlobalId: String)

    fun saveOutboundMessage(record: BackendOutboundMessageRecord)
    fun getMessageByProviderId(providerMessageId: String): BackendOutboundMessageRecord?
    fun getMessageByGlobalId(globalId: String): BackendOutboundMessageRecord?

    fun registerRecipient(recipient: BackendRecipientRecord)
    fun isRecipientAuthorized(organizationId: String, branchId: String, recipientPhone: String, messagingScopeId: String? = null): Boolean

    fun recordAuditLog(audit: BackendAuditRecord)
    fun getAllAuditLogs(): List<BackendAuditRecord>

    fun clear()
    fun reloadFromDisk()
}

/**
 * File-backed concurrency-safe durable persistence store for Careflux Messaging Backend.
 * Ensures strict atomicity for duplicate requests, durable state survivability across restarts,
 * and immutable append-only audit tracking.
 */
class DurableFileBackendPersistenceStore(
    private val storageDir: File = File(System.getProperty("java.io.tmpdir"), "careflux_backend_store")
) : BackendPersistenceStore {

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val idempotencyMap = ConcurrentHashMap<String, DurableIdempotencyEntry>()
    private val inFlightSlots = ConcurrentHashMap<String, InFlightSlot>()
    private val approvalMap = ConcurrentHashMap<String, BackendApprovalRecord>()
    private val outboundMessagesByProviderId = ConcurrentHashMap<String, BackendOutboundMessageRecord>()
    private val outboundMessagesByGlobalId = ConcurrentHashMap<String, BackendOutboundMessageRecord>()
    private val recipientsMap = ConcurrentHashMap<String, BackendRecipientRecord>() // key: org:branch:phone
    private val auditLogs = mutableListOf<BackendAuditRecord>()
    private val lock = Any()

    init {
        storageDir.mkdirs()
        reloadFromDisk()
    }

    override fun claimOrGet(clientTransactionId: String, request: BackendSendMessageRequest): IdempotencyClaimResult {
        synchronized(lock) {
            val existing = idempotencyMap[clientTransactionId]
            if (existing != null) {
                if (isMatchingPayload(existing, request)) {
                    return IdempotencyClaimResult.Completed(existing.response)
                } else {
                    return IdempotencyClaimResult.Conflict("Conflicting payload for clientTransactionId: $clientTransactionId")
                }
            }

            val inFlight = inFlightSlots[clientTransactionId]
            if (inFlight != null) {
                if (isMatchingInFlight(inFlight.request, request)) {
                    return IdempotencyClaimResult.InFlight(inFlight.deferred)
                } else {
                    return IdempotencyClaimResult.Conflict("Concurrent conflicting payload for clientTransactionId: $clientTransactionId")
                }
            }

            val slot = InFlightSlot(clientTransactionId, request)
            inFlightSlots[clientTransactionId] = slot
            return IdempotencyClaimResult.Claimed(slot)
        }
    }

    override fun finalizeClaim(
        clientTransactionId: String,
        entry: DurableIdempotencyEntry,
        slot: InFlightSlot
    ) {
        synchronized(lock) {
            idempotencyMap[clientTransactionId] = entry
            flushIdempotencyToDisk(entry)
            inFlightSlots.remove(clientTransactionId)
            slot.deferred.complete(entry.response)
        }
    }

    override fun releaseClaimOnError(
        clientTransactionId: String,
        slot: InFlightSlot,
        errorResponse: BackendSendMessageResponse
    ) {
        synchronized(lock) {
            inFlightSlots.remove(clientTransactionId)
            slot.deferred.complete(errorResponse)
        }
    }

    private fun isMatchingPayload(entry: DurableIdempotencyEntry, request: BackendSendMessageRequest): Boolean {
        return entry.requestGlobalId == request.globalId &&
                entry.branchId == request.branchId &&
                entry.messagingScopeId == request.messagingScopeId &&
                entry.originatingUserUid == request.originatingUserUid &&
                entry.recipientPhone == request.recipientPhone &&
                entry.messageContent == request.messageContent &&
                entry.channel.equals(request.channel, ignoreCase = true) &&
                entry.messageType == request.messageType &&
                entry.forceOverrideQuietHours == request.forceOverrideQuietHours &&
                entry.templateReference == request.templateReference &&
                entry.templateVariablesJson == request.templateVariablesJson
    }

    private fun isMatchingInFlight(req1: BackendSendMessageRequest, req2: BackendSendMessageRequest): Boolean {
        return req1.globalId == req2.globalId &&
                req1.branchId == req2.branchId &&
                req1.messagingScopeId == req2.messagingScopeId &&
                req1.originatingUserUid == req2.originatingUserUid &&
                req1.recipientPhone == req2.recipientPhone &&
                req1.messageContent == req2.messageContent &&
                req1.channel.equals(req2.channel, ignoreCase = true) &&
                req1.messageType == req2.messageType &&
                req1.forceOverrideQuietHours == req2.forceOverrideQuietHours &&
                req1.templateReference == req2.templateReference &&
                req1.templateVariablesJson == req2.templateVariablesJson
    }

    override fun getIdempotencyRecord(clientTransactionId: String): DurableIdempotencyEntry? {
        return idempotencyMap[clientTransactionId]
    }

    override fun saveIdempotencyRecord(entry: DurableIdempotencyEntry) {
        synchronized(lock) {
            idempotencyMap[entry.clientTransactionId] = entry
            flushIdempotencyToDisk(entry)
        }
    }

    override fun getApproval(messageGlobalId: String): BackendApprovalRecord? {
        return approvalMap[messageGlobalId]
    }

    override fun saveApproval(approval: BackendApprovalRecord) {
        synchronized(lock) {
            approvalMap[approval.messageGlobalId] = approval
            flushApprovalToDisk(approval)
        }
    }

    override fun revokeApproval(messageGlobalId: String) {
        synchronized(lock) {
            val app = approvalMap[messageGlobalId]
            if (app != null) {
                val updated = app.copy(isRevoked = true)
                approvalMap[messageGlobalId] = updated
                flushApprovalToDisk(updated)
            }
        }
    }

    override fun saveOutboundMessage(record: BackendOutboundMessageRecord) {
        synchronized(lock) {
            outboundMessagesByProviderId[record.providerMessageId] = record
            outboundMessagesByGlobalId[record.globalId] = record
            flushOutboundMessageToDisk(record)
        }
    }

    override fun getMessageByProviderId(providerMessageId: String): BackendOutboundMessageRecord? {
        return outboundMessagesByProviderId[providerMessageId]
    }

    override fun getMessageByGlobalId(globalId: String): BackendOutboundMessageRecord? {
        return outboundMessagesByGlobalId[globalId]
    }

    override fun registerRecipient(recipient: BackendRecipientRecord) {
        synchronized(lock) {
            val key = "${recipient.organizationId}:${recipient.branchId}:${recipient.messagingScopeId.orEmpty()}:${recipient.phoneNumber}"
            recipientsMap[key] = recipient
            flushRecipientToDisk(recipient)
        }
    }

    override fun isRecipientAuthorized(
        organizationId: String,
        branchId: String,
        recipientPhone: String
    ): Boolean {
        // FAIL-CLOSED: Recipient MUST explicitly match organizationId + branchId + recipientPhone + messagingPermitted == true
        val cleanPhone = recipientPhone.trim().replace(" ", "").replace("-", "")
        val scope = messagingScopeId?.trim().orEmpty()
        val key = "$organizationId:$branchId:$scope:$cleanPhone"
        val recipient = recipientsMap[key] ?: recipientsMap["$organizationId:$branchId::$cleanPhone"]
        return recipient?.messagingPermitted == true
    }

    override fun recordAuditLog(audit: BackendAuditRecord) {
        synchronized(lock) {
            auditLogs.add(audit)
            flushAuditToDisk(audit)
        }
    }

    override fun getAllAuditLogs(): List<BackendAuditRecord> {
        synchronized(lock) {
            return auditLogs.toList()
        }
    }

    override fun clear() {
        synchronized(lock) {
            idempotencyMap.clear()
            inFlightSlots.clear()
            approvalMap.clear()
            outboundMessagesByProviderId.clear()
            outboundMessagesByGlobalId.clear()
            recipientsMap.clear()
            auditLogs.clear()
            val files = storageDir.listFiles()
            files?.forEach { it.delete() }
        }
    }

    override fun reloadFromDisk() {
        synchronized(lock) {
            idempotencyMap.clear()
            inFlightSlots.clear()
            approvalMap.clear()
            outboundMessagesByProviderId.clear()
            outboundMessagesByGlobalId.clear()
            recipientsMap.clear()
            auditLogs.clear()

            val idempFile = File(storageDir, "idempotency_records.jsonl")
            if (idempFile.exists()) {
                idempFile.forEachLine(StandardCharsets.UTF_8) { line ->
                    if (line.isNotBlank()) {
                        runCatching {
                            val entry = json.decodeFromString<DurableIdempotencyEntry>(line)
                            idempotencyMap[entry.clientTransactionId] = entry
                        }
                    }
                }
            }

            val apprvFile = File(storageDir, "approvals.jsonl")
            if (apprvFile.exists()) {
                apprvFile.forEachLine(StandardCharsets.UTF_8) { line ->
                    if (line.isNotBlank()) {
                        runCatching {
                            val entry = json.decodeFromString<BackendApprovalRecord>(line)
                            approvalMap[entry.messageGlobalId] = entry
                        }
                    }
                }
            }

            val msgFile = File(storageDir, "outbound_messages.jsonl")
            if (msgFile.exists()) {
                msgFile.forEachLine(StandardCharsets.UTF_8) { line ->
                    if (line.isNotBlank()) {
                        runCatching {
                            val record = json.decodeFromString<BackendOutboundMessageRecord>(line)
                            outboundMessagesByProviderId[record.providerMessageId] = record
                            outboundMessagesByGlobalId[record.globalId] = record
                        }
                    }
                }
            }

            val recFile = File(storageDir, "recipients.jsonl")
            if (recFile.exists()) {
                recFile.forEachLine(StandardCharsets.UTF_8) { line ->
                    if (line.isNotBlank()) {
                        runCatching {
                            val record = json.decodeFromString<BackendRecipientRecord>(line)
                            val key = "${record.organizationId}:${record.branchId}:${record.messagingScopeId.orEmpty()}:${record.phoneNumber}"
                            recipientsMap[key] = record
                        }
                    }
                }
            }

            val auditFile = File(storageDir, "audit_records.jsonl")
            if (auditFile.exists()) {
                auditFile.forEachLine(StandardCharsets.UTF_8) { line ->
                    if (line.isNotBlank()) {
                        runCatching {
                            val entry = json.decodeFromString<BackendAuditRecord>(line)
                            auditLogs.add(entry)
                        }
                    }
                }
            }
        }
    }

    private fun flushIdempotencyToDisk(entry: DurableIdempotencyEntry) {
        val file = File(storageDir, "idempotency_records.jsonl")
        val line = json.encodeToString(entry) + "\n"
        file.appendText(line, StandardCharsets.UTF_8)
    }

    private fun flushApprovalToDisk(entry: BackendApprovalRecord) {
        val file = File(storageDir, "approvals.jsonl")
        val line = json.encodeToString(entry) + "\n"
        file.appendText(line, StandardCharsets.UTF_8)
    }

    private fun flushOutboundMessageToDisk(record: BackendOutboundMessageRecord) {
        val file = File(storageDir, "outbound_messages.jsonl")
        val line = json.encodeToString(record) + "\n"
        file.appendText(line, StandardCharsets.UTF_8)
    }

    private fun flushRecipientToDisk(record: BackendRecipientRecord) {
        val file = File(storageDir, "recipients.jsonl")
        val line = json.encodeToString(record) + "\n"
        file.appendText(line, StandardCharsets.UTF_8)
    }

    private fun flushAuditToDisk(entry: BackendAuditRecord) {
        val file = File(storageDir, "audit_records.jsonl")
        val line = json.encodeToString(entry) + "\n"
        file.appendText(line, StandardCharsets.UTF_8)
    }
}
