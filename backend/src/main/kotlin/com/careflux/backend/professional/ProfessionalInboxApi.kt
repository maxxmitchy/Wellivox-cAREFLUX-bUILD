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
