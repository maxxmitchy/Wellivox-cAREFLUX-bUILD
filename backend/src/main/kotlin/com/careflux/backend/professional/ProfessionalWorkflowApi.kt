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
    /**
     * Deprecated compatibility field. Client-supplied stock data is never
     * accepted as authoritative. The server performs its own inventory search.
     */
    val items: List<AvailabilityItemPayload> = emptyList()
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
data class ReferralActionPayload(
    val referralId: String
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
    val availabilityResults: List<AvailabilityResult> = emptyList(),
    val recommendation: Recommendation? = null,
    val referral: Referral? = null,
    val alternateReferral: Referral? = null,
    val consultation: Consultation? = null,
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
