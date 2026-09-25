package com.careflux.backend.professional

import kotlinx.serialization.Serializable

@Serializable
data class CreateProfessionalProfileRequest(
    val displayName: String,
    val practiceMode: ProfessionalPracticeMode = ProfessionalPracticeMode.PHARMACY_AFFILIATED
)

@Serializable
data class SubmitProfessionalVerificationRequest(
    val legalName: String,
    val professionalRegistrationNumber: String,
    val supportingDocumentReferences: List<String> = emptyList()
)

@Serializable
data class ReviewProfessionalVerificationRequest(
    val registrationId: String,
    val approve: Boolean,
    val rejectionReason: String? = null
)

@Serializable
data class ProfessionalRegistrationResponse(
    val success: Boolean,
    val profile: ProfessionalProfile? = null,
    val registration: ProfessionalRegistration? = null,
    val errorCode: String? = null,
    val error: String? = null
)
