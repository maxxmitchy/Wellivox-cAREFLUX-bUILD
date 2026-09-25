package com.example.data.professional

import com.example.data.CarefluxBackendRetrofitClient
import com.example.data.CreateProfessionalProfileApiRequest
import com.example.data.ProfessionalRegistrationApiResponse
import com.example.data.SubmitProfessionalVerificationApiRequest
import com.example.data.auth.AuthRepository
import com.example.data.auth.PracticeMode

class ProfessionalRegistrationRepository(
    private val authRepository: AuthRepository = AuthRepository()
) {
    private val service = CarefluxBackendRetrofitClient.service

    private suspend fun authHeader(): String {
        val token = authRepository.getIdToken(forceRefresh = false)
            ?: throw IllegalStateException("Your session has expired. Please sign in again.")
        return "Bearer $token"
    }

    suspend fun getRegistration(): Result<ProfessionalRegistrationApiResponse> = runCatching {
        service.getProfessionalRegistration(authHeader())
    }

    suspend fun createProfile(
        displayName: String,
        practiceMode: PracticeMode = PracticeMode.PHARMACY_TEAM
    ): Result<ProfessionalRegistrationApiResponse> = runCatching {
        service.createProfessionalProfile(
            authHeader(),
            CreateProfessionalProfileApiRequest(
                displayName = displayName.trim(),
                practiceMode = if (practiceMode == PracticeMode.SOLO_PHARMACIST) "SOLO_PHARMACIST" else "PHARMACY_AFFILIATED"
            )
        )
    }

    suspend fun submitVerification(
        legalName: String,
        professionalRegistrationNumber: String
    ): Result<ProfessionalRegistrationApiResponse> = runCatching {
        service.submitProfessionalVerification(
            authHeader(),
            SubmitProfessionalVerificationApiRequest(
                legalName = legalName.trim(),
                professionalRegistrationNumber = professionalRegistrationNumber.trim()
            )
        )
    }
}
