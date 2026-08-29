package com.example.transport

import android.content.Context
import com.example.data.OutboundSmsLog
import com.example.data.PharmacyDao
import com.example.data.sync.SyncOutboxRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * High-level messaging transport manager that orchestrates:
 * 1. Durable pre-dispatch idempotency and OutboundSmsLog initiation
 * 2. Channel routing via MessagingTransportGateway
 * 3. Provider submission and durable status/retry transitions
 * 4. Zero upstream business domain mutations
 */
class CarefluxMessagingTransportManager(
    private val dao: PharmacyDao,
    private val transportGateway: MessagingTransportGateway
) {

    suspend fun executeOutboundMessageDispatch(
        request: OutboundMessageRequest
    ): TransportDispatchResult = withContext(Dispatchers.IO) {
        val branchId = request.branchId
        val userUid = request.originatingUserUid
        val clientTransactionId = request.clientTransactionId

        // 1. Check existing log for durable idempotency
        val existingLog = dao.getSmsLogByClientTransactionId(clientTransactionId)
        if (existingLog != null) {
            // Verify identical replay
            if (existingLog.globalId == request.globalId &&
                existingLog.branchId == branchId &&
                existingLog.originatingUserUid == userUid &&
                existingLog.recipientPhone == request.recipientPhone &&
                existingLog.messageContent == request.messageContent &&
                existingLog.channel.equals(request.channel, ignoreCase = true)
            ) {
                // Identical replay -> return existing status result without duplicate provider call
                return@withContext when (existingLog.deliveryStatus.uppercase()) {
                    "SENT", "DELIVERED" -> TransportDispatchResult.Success(
                        providerMessageId = existingLog.twilioSid ?: "",
                        channel = existingLog.channel,
                        provider = existingLog.gatewayUsed,
                        details = "Idempotent Replay (Status: ${existingLog.deliveryStatus})"
                    )
                    "FAILED" -> TransportDispatchResult.Failed(
                        error = existingLog.errorMessage ?: "Previously Failed",
                        isRetryable = false,
                        errorCode = "RECORDED_FAILURE",
                        provider = existingLog.gatewayUsed
                    )
                    else -> TransportDispatchResult.Success(
                        providerMessageId = existingLog.twilioSid ?: "",
                        channel = existingLog.channel,
                        provider = existingLog.gatewayUsed,
                        details = "Idempotent Replay (Status: ${existingLog.deliveryStatus})"
                    )
                }
            }
            throw IllegalStateException("Conflicting transaction replay for clientTransactionId: $clientTransactionId")
        }

        // 2. Initiate durable QUEUED state in Room + Outbox atomically
        val outboxPayload = JSONObject().apply {
            put("globalId", request.globalId)
            put("branchId", branchId)
            put("recipientPhone", request.recipientPhone)
            put("channel", request.channel)
            put("messageType", request.messageType)
            put("messageContent", request.messageContent)
            put("action", "INITIATE")
            put("actorUid", userUid)
        }.toString()

        val outboxRecord = SyncOutboxRecord(
            branchId = branchId,
            entityType = "OUTBOUND_MESSAGE",
            entityId = "",
            operationType = "INSERT",
            payloadJson = outboxPayload,
            originatingUserUid = userUid,
            clientTransactionId = clientTransactionId
        )

        val logEntity = OutboundSmsLog(
            globalId = request.globalId,
            clientTransactionId = clientTransactionId,
            branchId = branchId,
            originatingUserUid = userUid,
            recipientPhone = request.recipientPhone,
            messageContent = request.messageContent,
            deliveryStatus = "QUEUED",
            timestamp = System.currentTimeMillis(),
            gatewayUsed = if (transportGateway is TwilioMessagingTransport) "Twilio" else "MockTransport",
            channel = request.channel.uppercase(),
            messageType = request.messageType,
            version = 1L
        )

        val insertedId = dao.executeOutboundMessageInitiateTransaction(
            messageLog = logEntity,
            branchId = branchId,
            userUid = userUid,
            clientTransactionId = clientTransactionId,
            outboxRecord = outboxRecord
        ).toInt()

        // 3. Dispatch through transport gateway
        val dispatchResult = if (request.channel.equals("WHATSAPP", ignoreCase = true)) {
            transportGateway.dispatchWhatsApp(request)
        } else {
            transportGateway.dispatchSms(request)
        }

        // 4. Update status atomically in Room + Outbox based on result
        when (dispatchResult) {
            is TransportDispatchResult.Success -> {
                val statusTxId = "${clientTransactionId}_STATUS_SENT"
                dao.executeOutboundMessageStatusUpdateTransaction(
                    id = insertedId,
                    newStatus = "SENT",
                    providerMessageId = dispatchResult.providerMessageId,
                    errorMessage = null,
                    isRetryAttempt = false,
                    clientTransactionId = statusTxId,
                    branchId = branchId,
                    userUid = userUid
                )
            }
            is TransportDispatchResult.Failed -> {
                val statusTxId = "${clientTransactionId}_STATUS_FAILED"
                val newStatus = if (dispatchResult.isRetryable) "TRANSIENT_FAILED" else "FAILED"
                dao.executeOutboundMessageStatusUpdateTransaction(
                    id = insertedId,
                    newStatus = newStatus,
                    providerMessageId = null,
                    errorMessage = dispatchResult.error,
                    isRetryAttempt = false,
                    clientTransactionId = statusTxId,
                    branchId = branchId,
                    userUid = userUid
                )
            }
            is TransportDispatchResult.Blocked -> {
                val statusTxId = "${clientTransactionId}_STATUS_BLOCKED"
                dao.executeOutboundMessageStatusUpdateTransaction(
                    id = insertedId,
                    newStatus = "FAILED",
                    providerMessageId = null,
                    errorMessage = dispatchResult.reason,
                    isRetryAttempt = false,
                    clientTransactionId = statusTxId,
                    branchId = branchId,
                    userUid = userUid
                )
            }
        }

        return@withContext dispatchResult
    }
}
