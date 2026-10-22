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

        // 1. Validate recipient authority
        if (!isRecipientAuthorizedForBranch(request.recipientPhone, branchId)) {
            throw SecurityException("Recipient ${request.recipientPhone} is not authorized for branch $branchId")
        }

        // WhatsApp is a separately consented channel. Legacy customers remain opt-out
        // until WhatsApp consent is explicitly recorded on the patient profile.
        if (request.channel.equals("WHATSAPP", ignoreCase = true) &&
            !isWhatsAppConsentGrantedForBranch(request.recipientPhone, branchId)
        ) {
            return@withContext TransportDispatchResult.Blocked(
                "WhatsApp dispatch blocked: explicit WhatsApp consent is not recorded for this patient."
            )
        }

        // 2. Check existing log for durable idempotency
        val existingLog = dao.getSmsLogByClientTransactionId(clientTransactionId)
        if (existingLog != null) {
            // Verify identical replay
            if (existingLog.globalId == request.globalId &&
                existingLog.branchId == branchId &&
                existingLog.originatingUserUid == userUid &&
                existingLog.recipientPhone == request.recipientPhone &&
                existingLog.messageContent == request.messageContent &&
                existingLog.channel.equals(request.channel, ignoreCase = true) &&
                existingLog.templateReference == request.templateReference &&
                existingLog.templateVariablesJson == request.templateVariablesJson
            ) {
                // Identical replay -> return existing status result without duplicate provider call
                return@withContext when (existingLog.deliveryStatus.uppercase()) {
                    "SENT", "DELIVERED" -> TransportDispatchResult.Success(
                        providerMessageId = existingLog.providerMessageId ?: "",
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
                        providerMessageId = existingLog.providerMessageId ?: "",
                        channel = existingLog.channel,
                        provider = existingLog.gatewayUsed,
                        details = "Idempotent Replay (Status: ${existingLog.deliveryStatus})"
                    )
                }
            }
            throw IllegalStateException("Conflicting transaction replay for clientTransactionId: $clientTransactionId")
        }

        // 3. Initiate durable QUEUED state in Room + Outbox atomically
        val outboxPayload = JSONObject().apply {
            put("globalId", request.globalId)
            put("branchId", branchId)
            put("recipientPhone", request.recipientPhone)
            put("channel", request.channel)
            put("messageType", request.messageType)
            put("messageContent", request.messageContent)
            put("templateReference", request.templateReference)
            put("templateVariablesJson", request.templateVariablesJson)
            put("action", "INITIATE")
            put("actorUid", userUid)
        }.toString()

        val outboxRecord = SyncOutboxRecord(
            branchId = branchId,
            entityType = "OUTBOUND_MESSAGE",
            entityId = request.globalId,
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
            gatewayUsed = when (transportGateway) {
                is CarefluxBackendMessagingTransport -> "CarefluxTrustedBackend"
                is MockMessagingProvider -> MockMessagingProvider.PROVIDER_NAME
                else -> "CarefluxTrustedBackend"
            },
            channel = request.channel.uppercase(),
            messageType = request.messageType,
            templateReference = request.templateReference,
            templateVariablesJson = request.templateVariablesJson,
            version = 1L
        )

        val insertedId = dao.executeOutboundMessageInitiateTransaction(
            messageLog = logEntity,
            branchId = branchId,
            userUid = userUid,
            clientTransactionId = clientTransactionId,
            outboxRecord = outboxRecord
        ).toInt()

        // 4. Dispatch through transport gateway
        // Revalidate recipient authorization and channel consent at replay time.
        // Consent or branch linkage may have changed since this message was queued offline.
        // Return Blocked through the existing status-transition path so the message is
        // persisted as FAILED and is not retried indefinitely or transmitted without consent.
        val dispatchResult = when {
            !isRecipientAuthorizedForBranch(request.recipientPhone, branchId) ->
                TransportDispatchResult.Blocked(
                    "Outbound message blocked: recipient is no longer authorized for branch $branchId."
                )
            request.channel.equals("WHATSAPP", ignoreCase = true) &&
                !isWhatsAppConsentGrantedForBranch(request.recipientPhone, branchId) ->
                TransportDispatchResult.Blocked(
                    "WhatsApp dispatch blocked: explicit WhatsApp consent is not recorded for this patient."
                )
            request.channel.equals("WHATSAPP", ignoreCase = true) ->
                transportGateway.dispatchWhatsApp(request)
            else ->
                transportGateway.dispatchSms(request)
        }

        // 5. Update status atomically in Room + Outbox based on result
        when (dispatchResult) {
            is TransportDispatchResult.Success -> {
                val statusTxId = TransportIdentityDerivation.deriveStatusTransactionId(
                    originalClientTransactionId = clientTransactionId,
                    status = "SENT",
                    targetVersion = 2L
                )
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
                val newStatus = if (dispatchResult.isRetryable) "TRANSIENT_FAILED" else "FAILED"
                val statusTxId = TransportIdentityDerivation.deriveStatusTransactionId(
                    originalClientTransactionId = clientTransactionId,
                    status = newStatus,
                    targetVersion = 2L
                )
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
                val statusTxId = TransportIdentityDerivation.deriveStatusTransactionId(
                    originalClientTransactionId = clientTransactionId,
                    status = "FAILED",
                    targetVersion = 2L
                )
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

    suspend fun reconcileDeliveryStatus(
        logId: Int,
        userUid: String,
        branchId: String
    ): DeliveryStatusResult = withContext(Dispatchers.IO) {
        val currentLog = dao.getSmsLogById(logId)
            ?: return@withContext DeliveryStatusResult.StatusUnknown(logId.toString(), "Log not found")

        if (currentLog.branchId != branchId) {
            throw SecurityException("Branch mismatch for log $logId: ${currentLog.branchId} vs $branchId")
        }

        val providerMessageId = currentLog.providerMessageId
        if (providerMessageId.isNullOrBlank()) {
            return@withContext DeliveryStatusResult.StatusUnknown(logId.toString(), "No provider message ID recorded")
        }

        val statusResult = transportGateway.queryDeliveryStatus(providerMessageId)
        if (statusResult is DeliveryStatusResult.StatusKnown) {
            val statusTxId = TransportIdentityDerivation.deriveStatusTransactionId(
                originalClientTransactionId = currentLog.clientTransactionId,
                status = statusResult.status,
                targetVersion = currentLog.version + 1L
            )
            dao.executeOutboundMessageStatusUpdateTransaction(
                id = currentLog.id,
                newStatus = statusResult.status,
                providerMessageId = providerMessageId,
                errorMessage = statusResult.errorMessage,
                isRetryAttempt = false,
                clientTransactionId = statusTxId,
                branchId = branchId,
                userUid = userUid
            )
        }
        return@withContext statusResult
    }

    suspend fun retryTransientFailure(
        logId: Int,
        maxRetries: Int = 3,
        userUid: String,
        branchId: String
    ): TransportDispatchResult = withContext(Dispatchers.IO) {
        val currentLog = dao.getSmsLogById(logId)
            ?: throw IllegalArgumentException("Outbound log $logId not found")

        if (currentLog.branchId != branchId) {
            throw SecurityException("Branch mismatch for log $logId: ${currentLog.branchId} vs $branchId")
        }

        if (currentLog.deliveryStatus.uppercase() != "TRANSIENT_FAILED" && currentLog.deliveryStatus.uppercase() != "QUEUED") {
            throw IllegalStateException("Cannot retry message in state ${currentLog.deliveryStatus}")
        }

        // Revalidate recipient branch linkage and channel consent at replay time.
        // These may have changed while the device was offline.
        val replayBlockReason = when {
            !isRecipientAuthorizedForBranch(currentLog.recipientPhone, branchId) ->
                "Outbound message blocked: recipient is no longer authorized for branch $branchId."
            currentLog.channel.equals("WHATSAPP", ignoreCase = true) &&
                !isWhatsAppConsentGrantedForBranch(currentLog.recipientPhone, branchId) ->
                "WhatsApp dispatch blocked: explicit WhatsApp consent is not recorded for this patient."
            else -> null
        }

        if (replayBlockReason != null) {
            val blockedTxId = TransportIdentityDerivation.deriveStatusTransactionId(
                originalClientTransactionId = currentLog.clientTransactionId,
                status = "FAILED",
                targetVersion = currentLog.version + 1L
            )
            dao.executeOutboundMessageStatusUpdateTransaction(
                id = currentLog.id,
                newStatus = "FAILED",
                providerMessageId = null,
                errorMessage = replayBlockReason,
                isRetryAttempt = true,
                clientTransactionId = blockedTxId,
                branchId = branchId,
                userUid = userUid
            )
            return@withContext TransportDispatchResult.Blocked(replayBlockReason)
        }

        if (currentLog.retryCount >= maxRetries) {
            val terminalFailedTxId = TransportIdentityDerivation.deriveStatusTransactionId(
                originalClientTransactionId = currentLog.clientTransactionId,
                status = "FAILED",
                targetVersion = currentLog.version + 1L
            )
            dao.executeOutboundMessageStatusUpdateTransaction(
                id = currentLog.id,
                newStatus = "FAILED",
                providerMessageId = currentLog.providerMessageId,
                errorMessage = "Exceeded maximum retry limit ($maxRetries)",
                isRetryAttempt = true,
                clientTransactionId = terminalFailedTxId,
                branchId = branchId,
                userUid = userUid
            )
            return@withContext TransportDispatchResult.Failed(
                error = "Exceeded maximum retry limit ($maxRetries)",
                isRetryable = false,
                errorCode = "MAX_RETRIES_EXCEEDED",
                provider = currentLog.gatewayUsed,
                errorCategory = MessagingErrorCategory.PERMANENT_PROVIDER_FAILURE
            )
        }

        val request = OutboundMessageRequest(
            globalId = currentLog.globalId,
            clientTransactionId = currentLog.clientTransactionId,
            branchId = currentLog.branchId,
            originatingUserUid = userUid,
            recipientPhone = currentLog.recipientPhone,
            messageContent = currentLog.messageContent,
            channel = currentLog.channel,
            messageType = currentLog.messageType,
            templateReference = currentLog.templateReference,
            templateVariablesJson = currentLog.templateVariablesJson,
            version = currentLog.version + 1L
        )

        val dispatchResult = if (request.channel.equals("WHATSAPP", ignoreCase = true)) {
            transportGateway.dispatchWhatsApp(request)
        } else {
            transportGateway.dispatchSms(request)
        }

        when (dispatchResult) {
            is TransportDispatchResult.Success -> {
                val statusTxId = TransportIdentityDerivation.deriveStatusTransactionId(
                    originalClientTransactionId = request.clientTransactionId,
                    status = "SENT",
                    targetVersion = currentLog.version + 1L
                )
                dao.executeOutboundMessageStatusUpdateTransaction(
                    id = currentLog.id,
                    newStatus = "SENT",
                    providerMessageId = dispatchResult.providerMessageId,
                    errorMessage = null,
                    isRetryAttempt = true,
                    clientTransactionId = statusTxId,
                    branchId = branchId,
                    userUid = userUid
                )
            }
            is TransportDispatchResult.Failed -> {
                val newStatus = if (dispatchResult.isRetryable && (currentLog.retryCount + 1) < maxRetries) "TRANSIENT_FAILED" else "FAILED"
                val statusTxId = TransportIdentityDerivation.deriveStatusTransactionId(
                    originalClientTransactionId = request.clientTransactionId,
                    status = newStatus,
                    targetVersion = currentLog.version + 1L
                )
                dao.executeOutboundMessageStatusUpdateTransaction(
                    id = currentLog.id,
                    newStatus = newStatus,
                    providerMessageId = null,
                    errorMessage = dispatchResult.error,
                    isRetryAttempt = true,
                    clientTransactionId = statusTxId,
                    branchId = branchId,
                    userUid = userUid
                )
            }
            is TransportDispatchResult.Blocked -> {
                val statusTxId = TransportIdentityDerivation.deriveStatusTransactionId(
                    originalClientTransactionId = request.clientTransactionId,
                    status = "FAILED",
                    targetVersion = currentLog.version + 1L
                )
                dao.executeOutboundMessageStatusUpdateTransaction(
                    id = currentLog.id,
                    newStatus = "FAILED",
                    providerMessageId = null,
                    errorMessage = dispatchResult.reason,
                    isRetryAttempt = true,
                    clientTransactionId = statusTxId,
                    branchId = branchId,
                    userUid = userUid
                )
            }
        }

        return@withContext dispatchResult
    }

    private suspend fun isWhatsAppConsentGrantedForBranch(recipientPhone: String, branchId: String): Boolean {
        val normalized = normalizePhoneForComparison(recipientPhone)
        return dao.getCustomersForBranchDirect(branchId).any { customer ->
            customer.consentWhatsApp &&
                normalizePhoneForComparison(customer.phoneNumber) == normalized
        }
    }

    private fun normalizePhoneForComparison(phone: String): String =
        phone.filter(Char::isDigit).takeLast(10)

    private suspend fun isRecipientAuthorizedForBranch(recipientPhone: String, branchId: String): Boolean {
        if (recipientPhone.isBlank() || branchId.isBlank()) return false
        val customers = dao.getCustomersForBranchDirect(branchId)
        if (customers.any { it.phoneNumber == recipientPhone }) {
            return true
        }
        val user = dao.getUserByPhone(recipientPhone)
        if (user != null) {
            val role = user.role
            if (role.equals("Admin", ignoreCase = true) ||
                role.equals("SuperAdmin", ignoreCase = true) ||
                role.equals("SUPER_ADMIN", ignoreCase = true) ||
                role.equals("ADMIN", ignoreCase = true)
            ) {
                return true
            }
            val accessList = dao.getUserBranchAccessDirect(user.id)
            if (accessList.any { it.branchId == branchId }) {
                return true
            }
        }
        return false
    }

    suspend fun executeMessageApproval(
        messageGlobalId: String,
        branchId: String,
        originatingUserUid: String,
        recipientPhone: String,
        messageContent: String,
        channel: String = "SMS",
        messageType: String = "General",
        templateReference: String? = null,
        templateVariablesJson: String? = null,
        forceOverrideQuietHours: Boolean = false,
        notes: String? = null
    ): TransportApprovalResult = withContext(Dispatchers.IO) {
        if (!isRecipientAuthorizedForBranch(recipientPhone, branchId)) {
            return@withContext TransportApprovalResult.Failed(
                error = "Recipient $recipientPhone is not authorized for branch $branchId",
                errorCode = "UNAUTHORIZED_RECIPIENT"
            )
        }
        transportGateway.requestApproval(
            messageGlobalId = messageGlobalId,
            branchId = branchId,
            recipientPhone = recipientPhone,
            messageContent = messageContent,
            channel = channel,
            messageType = messageType,
            templateReference = templateReference,
            templateVariablesJson = templateVariablesJson,
            forceOverrideQuietHours = forceOverrideQuietHours,
            notes = notes
        )
    }
}
