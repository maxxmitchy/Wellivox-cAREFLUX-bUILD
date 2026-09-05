package com.example.transport

/**
 * Message channel identifier.
 */
enum class MessageChannel(val channelName: String) {
    SMS("SMS"),
    WHATSAPP("WHATSAPP");

    companion object {
        fun fromString(value: String): MessageChannel {
            return when (value.trim().uppercase()) {
                "WHATSAPP" -> WHATSAPP
                else -> SMS
            }
        }
    }
}

/**
 * Deterministic error category for provider dispatch failures.
 */
enum class MessagingErrorCategory {
    AUTHENTICATION_FAILURE,
    INVALID_RECIPIENT,
    RATE_LIMITED,
    TEMPORARY_PROVIDER_FAILURE,
    PERMANENT_PROVIDER_FAILURE,
    NETWORK_FAILURE,
    POLICY_REJECTED,
    DUPLICATE,
    UNKNOWN_PROVIDER_ERROR
}

/**
 * Result of a message dispatch attempt through a transport adapter.
 */
sealed class TransportDispatchResult {
    data class Success(
        val providerMessageId: String,
        val channel: String,
        val provider: String,
        val details: String? = null
    ) : TransportDispatchResult()

    data class Failed(
        val error: String,
        val isRetryable: Boolean,
        val errorCode: String? = null,
        val provider: String,
        val errorCategory: MessagingErrorCategory = if (isRetryable) MessagingErrorCategory.TEMPORARY_PROVIDER_FAILURE else MessagingErrorCategory.PERMANENT_PROVIDER_FAILURE
    ) : TransportDispatchResult()

    data class Blocked(
        val reason: String
    ) : TransportDispatchResult()
}

/**
 * Normalized status query result for downstream reconciliation.
 */
sealed class DeliveryStatusResult {
    data class StatusKnown(
        val providerMessageId: String,
        val status: String, // "QUEUED", "SENT", "DELIVERED", "FAILED", "UNDELIVERED"
        val rawStatus: String?,
        val errorCode: String? = null,
        val errorMessage: String? = null,
        val isTerminal: Boolean = false
    ) : DeliveryStatusResult()

    data class StatusUnknown(
        val providerMessageId: String,
        val reason: String
    ) : DeliveryStatusResult()
}

/**
 * Message request envelope for messaging transport.
 */
data class OutboundMessageRequest(
    val globalId: String,
    val clientTransactionId: String,
    val branchId: String,
    val originatingUserUid: String,
    val recipientPhone: String,
    val messageContent: String,
    val channel: String = "SMS", // "SMS" or "WHATSAPP"
    val messageType: String = "General",
    val templateContentSid: String? = null,
    val templateVariablesJson: String? = null,
    val forceOverrideQuietHours: Boolean = false,
    val version: Long = 1L
) {
    init {
        require(globalId.isNotBlank()) { "Message request globalId cannot be blank" }
        require(clientTransactionId.isNotBlank()) { "Message request clientTransactionId cannot be blank" }
        require(branchId.isNotBlank()) { "Message request branchId cannot be blank" }
        require(originatingUserUid.isNotBlank()) { "Message request originatingUserUid cannot be blank" }
        require(recipientPhone.isNotBlank()) { "Message request recipientPhone cannot be blank" }
    }
}

/**
 * Result of a message approval request through a transport adapter.
 */
sealed class TransportApprovalResult {
    data class Success(
        val approvalId: String,
        val messageGlobalId: String,
        val approvedByPharmacistUid: String,
        val approvedAtTimestamp: Long
    ) : TransportApprovalResult()

    data class Failed(
        val error: String,
        val errorCode: String? = null
    ) : TransportApprovalResult()
}

/**
 * Abstraction for messaging transport adapters.
 */
interface MessagingTransportGateway {
    suspend fun dispatchSms(request: OutboundMessageRequest): TransportDispatchResult
    suspend fun dispatchWhatsApp(request: OutboundMessageRequest): TransportDispatchResult
    suspend fun queryDeliveryStatus(providerMessageId: String): DeliveryStatusResult

    suspend fun requestApproval(
        messageGlobalId: String,
        branchId: String,
        recipientPhone: String,
        messageContent: String,
        channel: String = "SMS",
        messageType: String = "General",
        templateContentSid: String? = null,
        templateVariablesJson: String? = null,
        forceOverrideQuietHours: Boolean = false,
        notes: String? = null
    ): TransportApprovalResult = TransportApprovalResult.Failed(
        error = "Approval not supported by gateway adapter",
        errorCode = "UNSUPPORTED"
    )
}

/**
 * Deterministic identity derivation for transport status transactions.
 */
object TransportIdentityDerivation {
    /**
     * Derives a stable, deterministic clientTransactionId for transport status transactions.
     * Guaranteed to be:
     * - Deterministic across executions and process restarts
     * - Identical for identical logical status operations
     * - Different for materially different status operations or versions
     */
    fun deriveStatusTransactionId(
        originalClientTransactionId: String,
        status: String,
        targetVersion: Long
    ): String {
        require(originalClientTransactionId.isNotBlank()) { "originalClientTransactionId cannot be blank" }
        require(status.isNotBlank()) { "status cannot be blank" }
        require(targetVersion > 0L) { "targetVersion must be greater than 0" }
        return "TX_STATUS_${originalClientTransactionId}_${status.uppercase()}_V$targetVersion"
    }
}

