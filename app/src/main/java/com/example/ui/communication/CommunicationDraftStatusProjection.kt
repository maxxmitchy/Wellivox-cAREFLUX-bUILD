package com.example.ui.communication

import com.example.data.OutboundSmsLog
import com.example.data.communication.CommunicationDraftItem
import com.example.data.communication.CommunicationStatus

/**
 * Projects authoritative local delivery-log state over a possibly stale saved draft.
 * This is a read-only UI projection: it does not change the persisted lifecycle or bypass approval.
 */
internal fun CommunicationDraftItem.withLatestDeliveryStatus(
    logs: List<OutboundSmsLog>
): CommunicationDraftItem {
    val log = logs.firstOrNull {
        it.globalId == globalId &&
            it.clientTransactionId == clientTransactionId &&
            it.branchId == branchId
    } ?: return this

    val logStatus = log.deliveryStatus.trim().uppercase()
    val projectedStatus = when (logStatus) {
        "SENT" -> CommunicationStatus.SENT
        "DELIVERED" -> CommunicationStatus.DELIVERED
        "FAILED", "TRANSIENT_FAILED", "BLOCKED" -> CommunicationStatus.FAILED
        "SENDING" -> CommunicationStatus.SENDING
        "QUEUED" -> when (status) {
            CommunicationStatus.OFFLINE_PENDING -> CommunicationStatus.OFFLINE_PENDING
            CommunicationStatus.SENDING -> CommunicationStatus.SENDING
            else -> CommunicationStatus.QUEUED
        }
        else -> status
    }

    val projectedError = when (logStatus) {
        "SENT", "DELIVERED", "QUEUED", "SENDING" -> null
        "FAILED", "TRANSIENT_FAILED", "BLOCKED" -> log.errorMessage ?: errorMessage
        else -> errorMessage
    }

    return copy(
        status = projectedStatus,
        providerMessageId = log.providerMessageId ?: providerMessageId,
        errorMessage = projectedError,
        isRetryable = logStatus == "TRANSIENT_FAILED",
        outboundSmsLogId = log.id
    )
}