package com.example.data.professional

import com.example.data.AlternateReferralApiRequest
import com.example.data.AvailabilityItemApiRequest
import com.example.data.CarefluxBackendRetrofitClient
import com.example.data.CreateMedicineRequestApiRequest
import com.example.data.CreateRecommendationApiRequest
import com.example.data.CreateReferralApiRequest
import com.example.data.EscalateConsultationApiRequest
import com.example.data.ProfessionalConversationResponseDto
import com.example.data.ProfessionalInboxResponseDto
import com.example.data.ProfessionalWorkflowResponseDto
import com.example.data.RecordAvailabilityApiRequest
import com.example.data.SendRecommendationApiRequest
import com.example.data.auth.AuthRepository
import java.util.UUID

class ProfessionalInboxRepository(
    private val authRepository: AuthRepository = AuthRepository()
) {
    private val service = CarefluxBackendRetrofitClient.service

    private suspend fun authHeader(): String {
        val token = authRepository.getIdToken(forceRefresh = false)
            ?: throw IllegalStateException("Your session has expired. Please sign in again.")
        return "Bearer " + token
    }

    suspend fun getInbox(): Result<ProfessionalInboxResponseDto> = runCatching {
        service.getProfessionalInbox(authHeader())
    }

    suspend fun getWhatsAppConnection(): Result<com.example.data.ProfessionalWhatsAppConnectionResponseDto> =
        runCatching { service.getProfessionalWhatsAppConnection(authHeader()) }


    suspend fun getConversation(conversationId: String): Result<ProfessionalConversationResponseDto> =
        runCatching { service.getProfessionalConversation(authHeader(), conversationId) }

    suspend fun createMedicineRequest(
        conversationId: String,
        requestedProductText: String,
        patientLocationText: String?
    ): Result<ProfessionalWorkflowResponseDto> = runCatching {
        service.createProfessionalMedicineRequest(
            authHeader(),
            CreateMedicineRequestApiRequest(
                conversationId = conversationId,
                requestedProductText = requestedProductText.trim(),
                patientLocationText = patientLocationText?.trim()?.takeIf { it.isNotBlank() },
                clientRequestId = "ANDROID_MEDREQ_" + UUID.randomUUID().toString()
            )
        )
    }

    suspend fun recordAvailability(
        medicineRequestId: String,
        items: List<AvailabilityItemApiRequest>
    ): Result<ProfessionalWorkflowResponseDto> = runCatching {
        require(items.isNotEmpty()) { "At least one availability result is required." }
        service.recordProfessionalAvailability(
            authHeader(),
            RecordAvailabilityApiRequest(medicineRequestId, items)
        )
    }

    suspend fun createRecommendation(
        medicineRequestId: String,
        pharmacyId: String,
        branchId: String,
        productId: String,
        messageId: String? = null
    ): Result<ProfessionalWorkflowResponseDto> = runCatching {
        service.createProfessionalRecommendation(
            authHeader(),
            CreateRecommendationApiRequest(
                medicineRequestId = medicineRequestId,
                pharmacyId = pharmacyId.trim(),
                branchId = branchId.trim(),
                productId = productId.trim(),
                messageId = messageId
            )
        )
    }

    suspend fun sendRecommendation(
        recommendationId: String
    ): Result<ProfessionalWorkflowResponseDto> = runCatching {
        service.sendProfessionalRecommendation(
            authHeader(),
            SendRecommendationApiRequest(recommendationId = recommendationId.trim())
        )
    }

    suspend fun createReferral(
        recommendationId: String
    ): Result<ProfessionalWorkflowResponseDto> = runCatching {
        service.createProfessionalReferral(
            authHeader(),
            CreateReferralApiRequest(recommendationId = recommendationId.trim())
        )
    }

    suspend fun createAlternateReferral(
        originalReferralId: String,
        alternatePharmacyId: String,
        alternateBranchId: String,
        alternateProductId: String? = null,
        reason: String
    ): Result<ProfessionalWorkflowResponseDto> = runCatching {
        service.createProfessionalAlternateReferral(
            authHeader(),
            AlternateReferralApiRequest(
                originalReferralId = originalReferralId.trim(),
                alternatePharmacyId = alternatePharmacyId.trim(),
                alternateBranchId = alternateBranchId.trim(),
                alternateProductId = alternateProductId?.trim()?.takeIf { it.isNotBlank() },
                reason = reason.trim()
            )
        )
    }

    suspend fun escalateConsultation(
        conversationId: String,
        clinicalNotes: String? = null,
        patientMessageText: String? = null
    ): Result<ProfessionalWorkflowResponseDto> = runCatching {
        service.escalateProfessionalConsultation(
            authHeader(),
            EscalateConsultationApiRequest(
                conversationId = conversationId,
                clinicalNotes = clinicalNotes?.trim()?.takeIf { it.isNotBlank() },
                patientMessageText = patientMessageText?.trim()?.takeIf { it.isNotBlank() }
            )
        )
    }
}
