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
