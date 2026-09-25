package com.careflux.backend.professional

import kotlinx.serialization.Serializable

@Serializable
data class CreateMedicineRequestPayload(
    val conversationId: String,
    val requestedProductText: String,
    val patientLocationText: String? = null,
    val clientRequestId: String? = null
)

@Serializable
data class AvailabilityItemPayload(
    val pharmacyId: String,
    val branchId: String,
    val productId: String,
    val displayName: String,
    val distanceMeters: Int? = null,
    val availableQuantity: Int? = null
)

@Serializable
data class RecordAvailabilityPayload(
    val medicineRequestId: String,
    val items: List<AvailabilityItemPayload>
)

@Serializable
data class CreateRecommendationPayload(
    val medicineRequestId: String,
    val pharmacyId: String,
    val branchId: String,
    val productId: String,
    val messageId: String? = null
)

@Serializable
data class SendRecommendationPayload(
    val recommendationId: String
)

@Serializable
data class CreateReferralPayload(
    val recommendationId: String
)

@Serializable
data class AlternateReferralPayload(
    val originalReferralId: String,
    val alternatePharmacyId: String,
    val alternateBranchId: String,
    val alternateProductId: String? = null,
    val reason: String
)

@Serializable
data class EscalateConsultationPayload(
    val conversationId: String,
    val clinicalNotes: String? = null,
    val patientMessageText: String? = null
)

@Serializable
data class ProfessionalWorkflowResponse(
    val success: Boolean,
    val medicineRequest: MedicineRequest? = null,
    val recommendation: Recommendation? = null,
    val referral: Referral? = null,
    val alternateReferral: Referral? = null,
    val consultation: Consultation? = null,
    val errorCode: String? = null,
    val error: String? = null
)

@Serializable
data class ConversationSummaryDto(
    val conversationId: String,
    val professionalId: String,
    val patientContactId: String,
    val whatsappIdentityId: String,
    val status: String,
    val interactionType: String,
    val lastMessageText: String? = null,
    val lastMessageAt: Long,
    val createdAt: Long
)

@Serializable
data class ProfessionalInboxResponse(
    val success: Boolean,
    val conversations: List<ConversationSummaryDto> = emptyList(),
    val errorCode: String? = null,
    val error: String? = null
)

@Serializable
data class ConversationDetailResponse(
    val success: Boolean,
    val conversation: Conversation? = null,
    val messages: List<ConversationMessage> = emptyList(),
    val medicineRequests: List<MedicineRequest> = emptyList(),
    val errorCode: String? = null,
    val error: String? = null
)

@Serializable
data class WhatsAppStatusResponse(
    val success: Boolean,
    val connected: Boolean = false,
    val provider: String? = null,
    val routingKey: String? = null,
    val identityId: String? = null,
    val errorCode: String? = null,
    val error: String? = null
)

@Serializable
data class WhatsAppWebhookPayload(
    val provider: String = "TWILIO",
    val providerEventId: String,
    val whatsappIdentityId: String,
    val routingKey: String,
    val senderPhone: String,
    val senderDisplayName: String? = null,
    val messageId: String,
    val messageText: String,
    val receivedAt: Long = System.currentTimeMillis()
)

@Serializable
data class WhatsAppWebhookResponse(
    val success: Boolean,
    val isDuplicate: Boolean = false,
    val messageId: String? = null,
    val conversationId: String? = null,
    val professionalId: String? = null,
    val errorCode: String? = null,
    val error: String? = null
)
