package com.careflux.backend.professional

import kotlinx.serialization.Serializable

/**
 * Registration lifecycle for a pharmacist/professional before they can receive
 * patient conversations through Careflux.
 *
 * Pharmacy affiliation is deliberately optional: a professional may operate
 * as a solo pharmacist and connect WhatsApp without creating or joining a
 * pharmacy first.
 */
@Serializable
enum class ProfessionalPracticeMode {
    PHARMACY_AFFILIATED,
    SOLO_PHARMACIST
}

@Serializable
enum class ProfessionalRegistrationStatus {
    PROFILE_CREATED,
    VERIFICATION_SUBMITTED,
    VERIFIED,
    REJECTED,
    SUSPENDED,
    REVOKED
}

@Serializable
data class ProfessionalRegistration(
    val registrationId: String,
    val professionalId: String,
    val userUid: String,
    val displayName: String = "",
    val practiceMode: ProfessionalPracticeMode = ProfessionalPracticeMode.PHARMACY_AFFILIATED,
    val status: ProfessionalRegistrationStatus = ProfessionalRegistrationStatus.PROFILE_CREATED,
    val submittedAt: Long? = null,
    val verifiedAt: Long? = null,
    val reviewedBy: String? = null,
    val rejectionReason: String? = null,
    val createdAt: Long,
    val updatedAt: Long
)

/**
 * Optional relationship to an existing Careflux pharmacy/branch.
 * A null affiliation is valid for a solo professional.
 */
@Serializable
data class ProfessionalPharmacyAffiliation(
    val affiliationId: String,
    val professionalId: String,
    val pharmacyId: String,
    val branchId: String? = null,
    val isPrimary: Boolean = false,
    val createdAt: Long,
    val endedAt: Long? = null
)

object ProfessionalOnboardingRules {

    fun canSubmitVerification(
        registration: ProfessionalRegistration,
        profile: ProfessionalProfile
    ): Boolean {
        return profile.professionalId == registration.professionalId &&
            profile.userUid == registration.userUid &&
            profile.isActive &&
            (registration.status == ProfessionalRegistrationStatus.PROFILE_CREATED ||
                registration.status == ProfessionalRegistrationStatus.REJECTED)
    }

    fun canConnectWhatsApp(
        registration: ProfessionalRegistration,
        profile: ProfessionalProfile
    ): Boolean {
        return profile.professionalId == registration.professionalId &&
            profile.isActive &&
            registration.status == ProfessionalRegistrationStatus.VERIFIED &&
            profile.verificationStatus == ProfessionalVerificationStatus.VERIFIED
    }

    fun canReceivePatientMessages(
        registration: ProfessionalRegistration,
        profile: ProfessionalProfile,
        identity: WhatsAppIdentity
    ): Boolean {
        return canConnectWhatsApp(registration, profile) &&
            identity.professionalId == profile.professionalId &&
            identity.isActive
    }

    fun canOperateWithoutPharmacy(
        registration: ProfessionalRegistration,
        profile: ProfessionalProfile
    ): Boolean {
        return registration.status == ProfessionalRegistrationStatus.VERIFIED &&
            profile.verificationStatus == ProfessionalVerificationStatus.VERIFIED &&
            profile.isActive
    }
}
