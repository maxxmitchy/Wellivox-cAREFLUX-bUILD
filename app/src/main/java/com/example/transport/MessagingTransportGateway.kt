package com.example.transport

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
        val provider: String
    ) : TransportDispatchResult()

    data class Blocked(
        val reason: String
    ) : TransportDispatchResult()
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
 * Abstraction for messaging transport adapters.
 */
interface MessagingTransportGateway {
    suspend fun dispatchSms(request: OutboundMessageRequest): TransportDispatchResult
    suspend fun dispatchWhatsApp(request: OutboundMessageRequest): TransportDispatchResult
}
