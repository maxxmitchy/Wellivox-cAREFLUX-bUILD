package com.careflux.backend.professional

import kotlinx.serialization.Serializable

/**
 * Provider-neutral professional identity. A pharmacist can have one stable
 * professional identity while WhatsApp channel/provider configuration changes.
 */
@Serializable
data class ProfessionalProfile(
    val professionalId: String,
    val userUid: String,
    val displayName: String,
    val verificationStatus: ProfessionalVerificationStatus = ProfessionalVerificationStatus.PENDING,
    val isActive: Boolean = true
)

@Serializable
enum class ProfessionalVerificationStatus {
    PENDING,
    VERIFIED,
    SUSPENDED,
    REVOKED
}

/**
 * A routing identity, deliberately independent of the underlying WhatsApp
 * provider/account/phone-number topology.
 */
@Serializable
data class WhatsAppIdentity(
    val identityId: String,
    val professionalId: String,
    val provider: String,
    val providerBusinessAccountId: String? = null,
    val providerPhoneNumberId: String? = null,
    val routingKey: String,
    val isActive: Boolean = true
)

@Serializable
data class PatientContact(
    val patientContactId: String,
    val normalizedPhone: String,
    val displayName: String? = null,
    val createdAt: Long,
    val lastSeenAt: Long
)

@Serializable
enum class ConversationStatus {
    NEW,
    OPEN,
    AWAITING_PHARMACIST,
    AWAITING_PATIENT,
    CLOSED
}

@Serializable
enum class InteractionType {
    UNCLASSIFIED,
    INFORMATION,
    MEDICINE_ACCESS,
    PROFESSIONAL_INTERACTION
}

@Serializable
data class Conversation(
    val conversationId: String,
    val professionalId: String,
    val patientContactId: String,
    val whatsappIdentityId: String,
    val status: ConversationStatus = ConversationStatus.NEW,
    val interactionType: InteractionType = InteractionType.UNCLASSIFIED,
    val createdAt: Long,
    val lastMessageAt: Long
)

@Serializable
enum class MessageDirection {
    INBOUND,
    OUTBOUND
}

@Serializable
data class ConversationMessage(
    val messageId: String,
    val conversationId: String,
    val direction: MessageDirection,
    val senderAddress: String,
    val content: String,
    val providerMessageId: String? = null,
    val receivedAt: Long
)

@Serializable
enum class MedicineRequestStatus {
    REQUESTED,
    SEARCHED,
    AVAILABLE,
    RECOMMENDED,
    CONFIRMED,
    FULFILLED,
    EXPIRED,
    CANCELLED
}

@Serializable
data class MedicineRequest(
    val medicineRequestId: String,
    val conversationId: String,
    val professionalId: String,
    val patientContactId: String,
    val requestedProductText: String,
    val patientLocationText: String? = null,
    val status: MedicineRequestStatus = MedicineRequestStatus.REQUESTED,
    val createdAt: Long,
    val updatedAt: Long
)

@Serializable
data class AvailabilityResult(
    val availabilityResultId: String,
    val medicineRequestId: String,
    val pharmacyId: String,
    val branchId: String,
    val productId: String,
    val displayName: String,
    val distanceMeters: Int? = null,
    val availableQuantity: Int? = null,
    val inventoryUpdatedAt: Long? = null,
    val requiresConfirmation: Boolean = false,
    /** Canonical distributed inventory identity when supplied by the source system. */
    val inventoryItemGlobalId: String? = null,
    /** Batch provenance used for audit/reconciliation; never client-authored. */
    val inventoryBatchGlobalIds: List<String> = emptyList(),
    /** Authoritative inventory version observed at search time. */
    val inventoryVersion: Long? = null,
    /** Server-side observation timestamp. */
    val observedAt: Long = System.currentTimeMillis()
)

@Serializable
enum class RecommendationStatus {
    DRAFT,
    SENT,
    CANCELLED
}

@Serializable
data class Recommendation(
    val recommendationId: String,
    val medicineRequestId: String,
    val professionalId: String,
    val patientContactId: String,
    val pharmacyId: String,
    val branchId: String,
    val productId: String,
    val messageId: String? = null,
    val status: RecommendationStatus = RecommendationStatus.DRAFT,
    val createdAt: Long,
    val sentAt: Long? = null
)

@Serializable
enum class ReferralStatus {
    REFERRED,
    PHARMACY_UNAVAILABLE,
    CONFIRMED,
    FULFILLED,
    EXPIRED,
    CANCELLED
}

@Serializable
data class Referral(
    val referralId: String,
    val recommendationId: String,
    val medicineRequestId: String,
    val professionalId: String,
    val patientContactId: String,
    val pharmacyId: String,
    val branchId: String,
    val productId: String,
    val status: ReferralStatus = ReferralStatus.REFERRED,
    val sourceReferralId: String? = null,
    val fulfillmentId: String? = null,
    val createdAt: Long,
    val updatedAt: Long
)

@Serializable
enum class ReferralEventType {
    REFERRED,
    PHARMACY_UNAVAILABLE,
    ALTERNATIVE_SELECTED,
    PHARMACY_CONFIRMED,
    FULFILLED,
    EXPIRED,
    CANCELLED
}

@Serializable
data class ReferralEvent(
    val eventId: String,
    val referralId: String,
    val type: ReferralEventType,
    val actorId: String,
    val createdAt: Long,
    val metadataJson: String? = null
)

@Serializable
enum class ConsultationStatus {
    STARTED,
    IN_PROGRESS,
    COMPLETED,
    FOLLOW_UP_REQUIRED,
    CLOSED
}

@Serializable
data class Consultation(
    val consultationId: String,
    val conversationId: String,
    val professionalId: String,
    val patientContactId: String,
    val status: ConsultationStatus = ConsultationStatus.STARTED,
    val isHighRiskClinical: Boolean = false,
    val triageNote: String? = null,
    val startedAt: Long,
    val completedAt: Long? = null,
    val followUpAt: Long? = null
)
