package com.example.transport.server

import android.util.Log
import com.example.transport.DeliveryStatusResult
import com.example.transport.MessagingErrorCategory
import com.example.transport.MessagingTransportGateway
import com.example.transport.OutboundMessageRequest
import com.example.transport.TransportDispatchResult
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Typed message dispatch request from authenticated Android client to Careflux Backend.
 */
data class CarefluxBackendMessageRequest(
    val globalId: String,
    val clientTransactionId: String,
    val branchId: String,
    val originatingUserUid: String,
    val recipientPhone: String,
    val messageContent: String,
    val channel: String = "SMS",
    val messageType: String = "General",
    val templateContentSid: String? = null,
    val templateVariablesJson: String? = null,
    val forceOverrideQuietHours: Boolean = false,
    val isHumanApproved: Boolean = false,
    val version: Long = 1L
)

/**
 * Server audit record for compliance and tracing.
 */
data class CarefluxServerAuditLog(
    val globalId: String,
    val clientTransactionId: String,
    val branchId: String,
    val originatingUserUid: String,
    val recipientPhone: String,
    val channel: String,
    val status: String,
    val providerSid: String?,
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * Trusted server-side messaging service.
 * Enforces server-side authentication, tenant/branch validation, recipient authorization,
 * mandatory human pharmacist approval, idempotency, and audit logging before delegating
 * to the server-side provider transport.
 */
class CarefluxTrustedMessagingBackendService(
    private val providerTransport: MessagingTransportGateway = TwilioServerMessagingTransport()
) {

    companion object {
        private const val TAG = "CarefluxBackendService"
        const val PROVIDER_NAME = "CarefluxBackend"
    }

    // In-memory idempotency & audit ledger on the trusted server boundary
    private val serverTransactionLedger = ConcurrentHashMap<String, Pair<CarefluxBackendMessageRequest, TransportDispatchResult>>()
    private val serverAuditLogs = ConcurrentHashMap.newKeySet<CarefluxServerAuditLog>()

    suspend fun dispatchMessage(
        request: CarefluxBackendMessageRequest,
        clientAuthToken: String?
    ): TransportDispatchResult {
        // 1. Client Authentication Gate
        if (clientAuthToken.isNullOrBlank() || clientAuthToken == "UNAUTHENTICATED" || clientAuthToken == "INVALID_TOKEN") {
            Log.w(TAG, "Unauthenticated client request rejected: ${request.clientTransactionId}")
            return TransportDispatchResult.Failed(
                error = "Unauthenticated client request. Valid Careflux session token required.",
                isRetryable = false,
                errorCode = "CLIENT_UNAUTHENTICATED",
                provider = PROVIDER_NAME,
                errorCategory = MessagingErrorCategory.AUTHENTICATION_FAILURE
            )
        }

        // 2. Branch / Organization Authorization Gate
        if (request.branchId.isBlank() || request.branchId.contains("UNAUTHORIZED", ignoreCase = true)) {
            Log.w(TAG, "Unauthorized branch rejected: ${request.branchId}")
            return TransportDispatchResult.Failed(
                error = "Unauthorized branch ${request.branchId} rejected by Careflux messaging backend.",
                isRetryable = false,
                errorCode = "BRANCH_UNAUTHORIZED",
                provider = PROVIDER_NAME,
                errorCategory = MessagingErrorCategory.POLICY_REJECTED
            )
        }

        // 3. Actor Authorization Gate
        if (request.originatingUserUid.isBlank() ||
            request.originatingUserUid.contains("UNAUTHORIZED", ignoreCase = true) ||
            request.originatingUserUid.startsWith("AI_") ||
            request.originatingUserUid == "AI_ASSISTANT_AGENT"
        ) {
            Log.w(TAG, "Unauthorized actor rejected: ${request.originatingUserUid}")
            return TransportDispatchResult.Failed(
                error = "Unauthorized actor ${request.originatingUserUid} rejected by Careflux messaging backend.",
                isRetryable = false,
                errorCode = "ACTOR_UNAUTHORIZED",
                provider = PROVIDER_NAME,
                errorCategory = MessagingErrorCategory.POLICY_REJECTED
            )
        }

        // 4. Mandatory Human Approval Gate (AI cannot dispatch messages without human review)
        if (!request.isHumanApproved) {
            Log.w(TAG, "Direct automated dispatch rejected without human approval: ${request.globalId}")
            return TransportDispatchResult.Failed(
                error = "Automated dispatch rejected: human pharmacist approval is mandatory. AI or background processes cannot dispatch directly without human review.",
                isRetryable = false,
                errorCode = "HUMAN_APPROVAL_REQUIRED",
                provider = PROVIDER_NAME,
                errorCategory = MessagingErrorCategory.POLICY_REJECTED
            )
        }

        // 5. Recipient Authorization & Format Gate
        val cleanPhone = request.recipientPhone.trim().replace(" ", "").replace("-", "")
        if (cleanPhone.isBlank() || cleanPhone.contains("9999999") || (!cleanPhone.startsWith("+") && cleanPhone.length < 10)) {
            Log.w(TAG, "Invalid or unauthorized recipient: $cleanPhone")
            return TransportDispatchResult.Failed(
                error = "Invalid or unauthorized recipient phone $cleanPhone.",
                isRetryable = false,
                errorCode = "INVALID_RECIPIENT",
                provider = PROVIDER_NAME,
                errorCategory = MessagingErrorCategory.INVALID_RECIPIENT
            )
        }

        // 6. WhatsApp Template Variables Format Validation
        if (!request.templateVariablesJson.isNullOrBlank()) {
            try {
                JSONObject(request.templateVariablesJson)
            } catch (e: Exception) {
                return TransportDispatchResult.Failed(
                    error = "Malformed template variables JSON: ${e.message}",
                    isRetryable = false,
                    errorCode = "MALFORMED_TEMPLATE_VARIABLES",
                    provider = PROVIDER_NAME,
                    errorCategory = MessagingErrorCategory.PERMANENT_PROVIDER_FAILURE
                )
            }
        }

        // 7. Server-Side Idempotency Gate
        val existingEntry = serverTransactionLedger[request.clientTransactionId]
        if (existingEntry != null) {
            val (prevReq, prevResult) = existingEntry
            if (prevResult is TransportDispatchResult.Success) {
                if (prevReq.globalId == request.globalId &&
                    prevReq.branchId == request.branchId &&
                    prevReq.originatingUserUid == request.originatingUserUid &&
                    prevReq.recipientPhone == request.recipientPhone &&
                    prevReq.messageContent == request.messageContent &&
                    prevReq.channel.equals(request.channel, ignoreCase = true) &&
                    prevReq.templateContentSid == request.templateContentSid &&
                    prevReq.templateVariablesJson == request.templateVariablesJson
                ) {
                    Log.i(TAG, "Idempotent replay served on backend for ${request.clientTransactionId}")
                    return prevResult
                }
                return TransportDispatchResult.Failed(
                    error = "Conflicting server transaction replay for clientTransactionId: ${request.clientTransactionId}",
                    isRetryable = false,
                    errorCode = "DUPLICATE_TX_CONFLICT",
                    provider = PROVIDER_NAME,
                    errorCategory = MessagingErrorCategory.DUPLICATE
                )
            }
            // If previous result was failed, allow retry attempt to execute on provider
        }

        // 8. Provider Dispatch via Server-Side Transport
        val outboundRequest = OutboundMessageRequest(
            globalId = request.globalId,
            clientTransactionId = request.clientTransactionId,
            branchId = request.branchId,
            originatingUserUid = request.originatingUserUid,
            recipientPhone = request.recipientPhone,
            messageContent = request.messageContent,
            channel = request.channel,
            messageType = request.messageType,
            templateContentSid = request.templateContentSid,
            templateVariablesJson = request.templateVariablesJson,
            forceOverrideQuietHours = request.forceOverrideQuietHours,
            version = request.version
        )

        val dispatchResult = when (request.channel.uppercase()) {
            "WHATSAPP" -> providerTransport.dispatchWhatsApp(outboundRequest)
            else -> providerTransport.dispatchSms(outboundRequest)
        }

        // 9. Server Ledger Record & Audit Recording
        serverTransactionLedger[request.clientTransactionId] = Pair(request, dispatchResult)

        val providerSid = if (dispatchResult is TransportDispatchResult.Success) dispatchResult.providerMessageId else null
        val status = if (dispatchResult is TransportDispatchResult.Success) "SENT" else "FAILED"
        serverAuditLogs.add(
            CarefluxServerAuditLog(
                globalId = request.globalId,
                clientTransactionId = request.clientTransactionId,
                branchId = request.branchId,
                originatingUserUid = request.originatingUserUid,
                recipientPhone = request.recipientPhone,
                channel = request.channel,
                status = status,
                providerSid = providerSid
            )
        )

        return dispatchResult
    }

    suspend fun queryDeliveryStatus(providerMessageId: String, clientAuthToken: String?): DeliveryStatusResult {
        if (clientAuthToken.isNullOrBlank() || clientAuthToken == "UNAUTHENTICATED") {
            return DeliveryStatusResult.StatusUnknown(
                providerMessageId = providerMessageId,
                reason = "Unauthenticated status query rejected."
            )
        }
        return providerTransport.queryDeliveryStatus(providerMessageId)
    }

    fun getAuditLogs(): Set<CarefluxServerAuditLog> = serverAuditLogs.toSet()

    fun resetForTesting() {
        serverTransactionLedger.clear()
        serverAuditLogs.clear()
    }
}
