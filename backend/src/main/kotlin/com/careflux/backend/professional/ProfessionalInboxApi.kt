package com.careflux.backend.professional

import kotlinx.serialization.Serializable

@Serializable
data class ProfessionalConversationSummary(
    val conversation: Conversation,
    val lastMessage: ConversationMessage? = null,
    val messageCount: Int = 0
)

@Serializable
data class ProfessionalInboxResponse(
    val success: Boolean,
    val conversations: List<ProfessionalConversationSummary> = emptyList(),
    val errorCode: String? = null,
    val error: String? = null
)

@Serializable
data class ProfessionalConversationResponse(
    val success: Boolean,
    val conversation: Conversation? = null,
    val messages: List<ConversationMessage> = emptyList(),
    val errorCode: String? = null,
    val error: String? = null
)

@Serializable
data class WhatsAppInboundWebhookPayload(
    val provider: String,
    val providerEventId: String,
    val whatsappIdentityId: String,
    val routingKey: String,
    val senderPhone: String,
    val senderDisplayName: String? = null,
    val messageId: String,
    val messageText: String,
    val receivedAt: Long
)

@Serializable
data class WhatsAppInboundWebhookResponse(
    val success: Boolean,
    val duplicate: Boolean = false,
    val conversationId: String? = null,
    val errorCode: String? = null,
    val error: String? = null
)


@Serializable
data class ProfessionalWhatsAppConnectionResponse(
    val success: Boolean,
    val identities: List<WhatsAppIdentity> = emptyList(),
    val errorCode: String? = null,
    val error: String? = null
)
