package com.example.data.professional

import com.example.data.AvailabilityItemApiRequest
import com.example.data.CarefluxBackendRetrofitClient
import com.example.data.CreateMedicineRequestApiRequest
import com.example.data.ProfessionalConversationResponseDto
import com.example.data.ProfessionalInboxResponseDto
import com.example.data.ProfessionalWorkflowResponseDto
import com.example.data.RecordAvailabilityApiRequest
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
}
