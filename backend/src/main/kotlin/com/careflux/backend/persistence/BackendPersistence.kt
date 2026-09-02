package com.careflux.backend.persistence

import com.careflux.backend.model.BackendApprovalRecord
import com.careflux.backend.model.BackendAuditRecord
import com.careflux.backend.model.BackendSendMessageResponse
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class DurableIdempotencyEntry(
    val clientTransactionId: String,
    val requestGlobalId: String,
    val branchId: String,
    val originatingUserUid: String,
    val recipientPhone: String,
    val messageContent: String,
    val channel: String,
    val templateContentSid: String?,
    val templateVariablesJson: String?,
    val response: BackendSendMessageResponse,
    val recordedTimestamp: Long
)

interface BackendPersistenceStore {
    fun getIdempotencyRecord(clientTransactionId: String): DurableIdempotencyEntry?
    fun saveIdempotencyRecord(entry: DurableIdempotencyEntry)
    
    fun getApproval(messageGlobalId: String): BackendApprovalRecord?
    fun saveApproval(approval: BackendApprovalRecord)
    
    fun recordAuditLog(audit: BackendAuditRecord)
    fun getAllAuditLogs(): List<BackendAuditRecord>
    
    fun clear()
    fun reloadFromDisk()
}

/**
 * File-backed durable persistence store for Careflux Messaging Backend.
 * Survives process restarts, application restarts, and backend re-instantiation.
 */
class DurableFileBackendPersistenceStore(
    private val storageDir: File = File(System.getProperty("java.io.tmpdir"), "careflux_backend_store")
) : BackendPersistenceStore {

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val idempotencyMap = ConcurrentHashMap<String, DurableIdempotencyEntry>()
    private val approvalMap = ConcurrentHashMap<String, BackendApprovalRecord>()
    private val auditLogs = mutableListOf<BackendAuditRecord>()
    private val lock = Any()

    init {
        storageDir.mkdirs()
        reloadFromDisk()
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
            approvalMap.clear()
            auditLogs.clear()
            val files = storageDir.listFiles()
            files?.forEach { it.delete() }
        }
    }

    override fun reloadFromDisk() {
        synchronized(lock) {
            idempotencyMap.clear()
            approvalMap.clear()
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

    private fun flushAuditToDisk(entry: BackendAuditRecord) {
        val file = File(storageDir, "audit_records.jsonl")
        val line = json.encodeToString(entry) + "\n"
        file.appendText(line, StandardCharsets.UTF_8)
    }
}
