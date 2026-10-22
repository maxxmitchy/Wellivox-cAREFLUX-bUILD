package com.example.work

import com.example.data.PharmacyDao
import com.example.data.PharmacyRepository
import com.example.data.sync.SyncOutboxRecord
import com.example.transport.TransportDispatchResult

/**
 * Replays durable outbound-message outbox records without treating message events as Firestore documents.
 * INITIATE records can trigger a send attempt; STATUS_UPDATE records only acknowledge a local status
 * transition that was already produced by the trusted messaging transport or delivery-status lookup.
 */
internal suspend fun processOutboundMessageOutbox(
    record: SyncOutboxRecord,
    payload: Map<String, Any?>,
    dao: PharmacyDao,
    repository: PharmacyRepository,
    currentUserUid: String?
): Result<Unit> {
    if (record.entityType != "OUTBOUND_MESSAGE") {
        return Result.failure(IllegalArgumentException("Outbound message processor received ${record.entityType}"))
    }

    val action = (payload["action"] as? String).orEmpty().trim()
    val payloadGlobalId = (payload["globalId"] as? String).orEmpty().trim()
    val payloadBranchId = (payload["branchId"] as? String).orEmpty().trim()
    val payloadActorUid = ((payload["originatingUserUid"] as? String)
        ?: (payload["userUid"] as? String)).orEmpty().trim()
    val payloadClientTransactionId = (payload["clientTransactionId"] as? String).orEmpty().trim()

    if (record.entityId.isBlank() || payloadGlobalId != record.entityId) {
        return Result.failure(IllegalStateException("Outbound message globalId does not match the durable outbox identity."))
    }
    if (record.branchId.isBlank() || payloadBranchId != record.branchId) {
        return Result.failure(IllegalStateException("Outbound message branch does not match the durable outbox identity."))
    }
    if (record.clientTransactionId.isBlank() || payloadClientTransactionId != record.clientTransactionId) {
        return Result.failure(IllegalStateException("Outbound message client transaction does not match its outbox identity."))
    }
    if (record.originatingUserUid.isBlank() || payloadActorUid != record.originatingUserUid) {
        return Result.failure(IllegalStateException("Outbound message actor lineage is missing or inconsistent."))
    }

    if (action !in setOf("INITIATE", "STATUS_UPDATE")) {
        return Result.failure(IllegalStateException("Unsupported outbound message outbox action: $action"))
    }
    if (action == "STATUS_UPDATE" && record.operationType != "UPDATE") {
        return Result.failure(IllegalStateException("Outbound message STATUS_UPDATE must use UPDATE operation type."))
    }
    if (action == "INITIATE" && record.operationType !in setOf("INSERT", "UPSERT")) {
        return Result.failure(IllegalStateException("Outbound message INITIATE must use INSERT or UPSERT operation type."))
    }

    val log = if (action == "STATUS_UPDATE") {
        dao.getSmsLogByGlobalId(record.entityId)
    } else {
        dao.getSmsLogByClientTransactionId(record.clientTransactionId)
    } ?: return Result.failure(IllegalStateException("Outbound message log is missing for ${record.entityId}."))

    if (log.globalId != record.entityId || log.branchId != record.branchId) {
        return Result.failure(IllegalStateException("Outbound message log identity does not match its outbox record."))
    }
    if (action == "INITIATE" && log.clientTransactionId != record.clientTransactionId) {
        return Result.failure(IllegalStateException("Outbound message transaction does not match its log."))
    }
    if (action == "INITIATE" && log.originatingUserUid != record.originatingUserUid) {
        return Result.failure(IllegalStateException("Outbound message originating actor does not match its local log."))
    }
    if (action == "STATUS_UPDATE") {
        val payloadLogId = (payload["id"] as? Number)?.toInt()
        if (payloadLogId != null && payloadLogId != log.id) {
            return Result.failure(IllegalStateException("Outbound message status update points to a different local log."))
        }
    }

    return when (action) {
        "STATUS_UPDATE" -> {
            if ((payload["status"] as? String).isNullOrBlank()) {
                Result.failure(IllegalStateException("Outbound message status update is missing its status."))
            } else {
                // The send/reconcile operation already applied this status locally; it is not a Firestore upsert.
                Result.success(Unit)
            }
        }
        "INITIATE" -> when (log.deliveryStatus.uppercase()) {
            "SENT", "DELIVERED", "FAILED" -> {
                // A previous attempt already reached a terminal state. Acknowledge without sending again.
                Result.success(Unit)
            }
            "QUEUED", "TRANSIENT_FAILED" -> {
                val actingUid = currentUserUid?.takeIf { it.isNotBlank() }
                    ?: return Result.failure(IllegalStateException("Authentication is required to send a queued message."))
                when (val result = repository.retryFailedMessageDispatch(log.id, actingUid, record.branchId)) {
                    is TransportDispatchResult.Success -> Result.success(Unit)
                    is TransportDispatchResult.Blocked -> Result.success(Unit)
                    is TransportDispatchResult.Failed -> {
                        if (result.isRetryable) {
                            Result.failure(IllegalStateException("Outbound message remains retryable: ${result.error}"))
                        } else {
                            // A permanent failure is now recorded in the message log; do not retry it forever.
                            Result.success(Unit)
                        }
                    }
                }
            }
            else -> Result.failure(IllegalStateException("Cannot replay outbound message from status ${log.deliveryStatus}."))
        }
        else -> Result.failure(IllegalStateException("Unsupported outbound message outbox action: $action"))
    }
}