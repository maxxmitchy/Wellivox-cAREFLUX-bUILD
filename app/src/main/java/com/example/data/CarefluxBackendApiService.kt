package com.example.data

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import java.util.concurrent.TimeUnit
import com.example.BuildConfig

/**
 * Non-sensitive public template identifiers and backend endpoint configurations.
 * Contains ZERO provider secrets or provider auth credentials.
 */
object CarefluxMessagingConstants {
    const val TEMPLATE_REFILL_SID: String = "HXfe5ab5f00277942d4d4200328b4d403c"
    const val TEMPLATE_NOTIF_SID: String = "HXfe5ab5f00277942d4d4200328b4d403d"

    val CAREFLUX_MESSAGING_BACKEND_URL: String
        get() = runCatching { BuildConfig.CAREFLUX_MESSAGING_BACKEND_URL }.getOrNull()
            ?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_") }
            ?: "https://messaging.careflux.internal/"
}

object TwilioConstants {
    const val TEMPLATE_REFILL_SID: String = CarefluxMessagingConstants.TEMPLATE_REFILL_SID
    const val TEMPLATE_NOTIF_SID: String = CarefluxMessagingConstants.TEMPLATE_NOTIF_SID
}

@JsonClass(generateAdapter = true)
data class BackendSendMessageApiRequest(
    @Json(name = "globalId") val globalId: String,
    @Json(name = "clientTransactionId") val clientTransactionId: String,
    @Json(name = "branchId") val branchId: String,
    @Json(name = "originatingUserUid") val originatingUserUid: String,
    @Json(name = "recipientPhone") val recipientPhone: String,
    @Json(name = "messageContent") val messageContent: String,
    @Json(name = "channel") val channel: String = "SMS",
    @Json(name = "messageType") val messageType: String = "General",
    @Json(name = "templateContentSid") val templateContentSid: String? = null,
    @Json(name = "templateVariablesJson") val templateVariablesJson: String? = null,
    @Json(name = "forceOverrideQuietHours") val forceOverrideQuietHours: Boolean = false,
    @Json(name = "version") val version: Long = 1L
)

@JsonClass(generateAdapter = true)
data class BackendSendMessageApiResponse(
    @Json(name = "success") val success: Boolean,
    @Json(name = "providerMessageId") val providerMessageId: String? = null,
    @Json(name = "channel") val channel: String? = null,
    @Json(name = "provider") val provider: String? = null,
    @Json(name = "status") val status: String? = null,
    @Json(name = "error") val error: String? = null,
    @Json(name = "errorCode") val errorCode: String? = null,
    @Json(name = "errorCategory") val errorCategory: String? = null,
    @Json(name = "isRetryable") val isRetryable: Boolean = false
)

@JsonClass(generateAdapter = true)
data class BackendApprovalApiRequest(
    @Json(name = "messageGlobalId") val messageGlobalId: String,
    @Json(name = "branchId") val branchId: String,
    @Json(name = "recipientPhone") val recipientPhone: String = "",
    @Json(name = "messageContent") val messageContent: String = "",
    @Json(name = "channel") val channel: String = "SMS",
    @Json(name = "messageType") val messageType: String = "General",
    @Json(name = "templateContentSid") val templateContentSid: String? = null,
    @Json(name = "templateVariablesJson") val templateVariablesJson: String? = null,
    @Json(name = "forceOverrideQuietHours") val forceOverrideQuietHours: Boolean = false,
    @Json(name = "messagePayloadHash") val messagePayloadHash: String? = null,
    @Json(name = "notes") val notes: String? = null
)

@JsonClass(generateAdapter = true)
data class BackendApprovalApiResponse(
    @Json(name = "success") val success: Boolean,
    @Json(name = "approvalId") val approvalId: String? = null,
    @Json(name = "messageGlobalId") val messageGlobalId: String? = null,
    @Json(name = "approvedByPharmacistUid") val approvedByPharmacistUid: String? = null,
    @Json(name = "approvedAtTimestamp") val approvedAtTimestamp: Long? = null,
    @Json(name = "error") val error: String? = null,
    @Json(name = "errorCode") val errorCode: String? = null
)

@JsonClass(generateAdapter = true)
data class BackendDeliveryStatusApiResponse(
    @Json(name = "providerMessageId") val providerMessageId: String,
    @Json(name = "status") val status: String,
    @Json(name = "rawStatus") val rawStatus: String? = null,
    @Json(name = "errorCode") val errorCode: String? = null,
    @Json(name = "errorMessage") val errorMessage: String? = null,
    @Json(name = "isTerminal") val isTerminal: Boolean = false
)

@JsonClass(generateAdapter = true)
data class CreateProfessionalProfileApiRequest(
    @Json(name = "displayName") val displayName: String,
    @Json(name = "practiceMode") val practiceMode: String = "PHARMACY_AFFILIATED"
)

@JsonClass(generateAdapter = true)
data class SubmitProfessionalVerificationApiRequest(
    @Json(name = "legalName") val legalName: String,
    @Json(name = "professionalRegistrationNumber") val professionalRegistrationNumber: String,
    @Json(name = "supportingDocumentReferences") val supportingDocumentReferences: List<String> = emptyList()
)

@JsonClass(generateAdapter = true)
data class ProfessionalRegistrationApiResponse(
    @Json(name = "success") val success: Boolean,
    @Json(name = "errorCode") val errorCode: String? = null,
    @Json(name = "error") val error: String? = null,
    @Json(name = "registration") val registration: ProfessionalRegistrationDto? = null
)

@JsonClass(generateAdapter = true)
data class ProfessionalRegistrationDto(
    @Json(name = "registrationId") val registrationId: String,
    @Json(name = "professionalId") val professionalId: String,
    @Json(name = "userUid") val userUid: String,
    @Json(name = "displayName") val displayName: String = "",
    @Json(name = "practiceMode") val practiceMode: String = "PHARMACY_AFFILIATED",
    @Json(name = "status") val status: String = "",
    @Json(name = "submittedAt") val submittedAt: Long? = null,
    @Json(name = "verifiedAt") val verifiedAt: Long? = null,
    @Json(name = "rejectionReason") val rejectionReason: String? = null
)


@JsonClass(generateAdapter = true)
data class ProfessionalConversationDto(
    @Json(name = "conversationId") val conversationId: String,
    @Json(name = "professionalId") val professionalId: String,
    @Json(name = "patientContactId") val patientContactId: String,
    @Json(name = "whatsappIdentityId") val whatsappIdentityId: String,
    @Json(name = "status") val status: String = "NEW",
    @Json(name = "interactionType") val interactionType: String = "UNCLASSIFIED",
    @Json(name = "createdAt") val createdAt: Long = 0L,
    @Json(name = "lastMessageAt") val lastMessageAt: Long = 0L
)

@JsonClass(generateAdapter = true)
data class ProfessionalConversationMessageDto(
    @Json(name = "messageId") val messageId: String,
    @Json(name = "conversationId") val conversationId: String,
    @Json(name = "direction") val direction: String,
    @Json(name = "senderAddress") val senderAddress: String,
    @Json(name = "content") val content: String,
    @Json(name = "providerMessageId") val providerMessageId: String? = null,
    @Json(name = "receivedAt") val receivedAt: Long = 0L
)

@JsonClass(generateAdapter = true)
data class ProfessionalConversationSummaryDto(
    @Json(name = "conversation") val conversation: ProfessionalConversationDto,
    @Json(name = "lastMessage") val lastMessage: ProfessionalConversationMessageDto? = null,
    @Json(name = "messageCount") val messageCount: Int = 0
)

@JsonClass(generateAdapter = true)
data class ProfessionalWhatsAppConnectionResponseDto(
    @Json(name = "success") val success: Boolean,
    @Json(name = "identities") val identities: List<ProfessionalWhatsAppIdentityDto> = emptyList(),
    @Json(name = "errorCode") val errorCode: String? = null,
    @Json(name = "error") val error: String? = null
)

@JsonClass(generateAdapter = true)
data class ProfessionalWhatsAppIdentityDto(
    @Json(name = "identityId") val identityId: String,
    @Json(name = "professionalId") val professionalId: String,
    @Json(name = "provider") val provider: String,
    @Json(name = "routingKey") val routingKey: String,
    @Json(name = "isActive") val isActive: Boolean = true
)

@JsonClass(generateAdapter = true)
data class ProfessionalInboxResponseDto(
    @Json(name = "success") val success: Boolean,
    @Json(name = "conversations") val conversations: List<ProfessionalConversationSummaryDto> = emptyList(),
    @Json(name = "errorCode") val errorCode: String? = null,
    @Json(name = "error") val error: String? = null
)

@JsonClass(generateAdapter = true)
data class ProfessionalConversationResponseDto(
    @Json(name = "success") val success: Boolean,
    @Json(name = "conversation") val conversation: ProfessionalConversationDto? = null,
    @Json(name = "messages") val messages: List<ProfessionalConversationMessageDto> = emptyList(),
    @Json(name = "errorCode") val errorCode: String? = null,
    @Json(name = "error") val error: String? = null
)

@JsonClass(generateAdapter = true)
data class CreateMedicineRequestApiRequest(
    @Json(name = "conversationId") val conversationId: String,
    @Json(name = "requestedProductText") val requestedProductText: String,
    @Json(name = "patientLocationText") val patientLocationText: String? = null,
    @Json(name = "clientRequestId") val clientRequestId: String? = null
)

@JsonClass(generateAdapter = true)
data class AvailabilityItemApiRequest(
    @Json(name = "pharmacyId") val pharmacyId: String,
    @Json(name = "branchId") val branchId: String,
    @Json(name = "productId") val productId: String,
    @Json(name = "displayName") val displayName: String,
    @Json(name = "distanceMeters") val distanceMeters: Int? = null,
    @Json(name = "availableQuantity") val availableQuantity: Int? = null,
    @Json(name = "inventoryUpdatedAt") val inventoryUpdatedAt: Long? = null
)

@JsonClass(generateAdapter = true)
data class RecordAvailabilityApiRequest(
    @Json(name = "medicineRequestId") val medicineRequestId: String,
    @Json(name = "items") val items: List<AvailabilityItemApiRequest>
)

@JsonClass(generateAdapter = true)
data class MedicineRequestDto(
    @Json(name = "medicineRequestId") val medicineRequestId: String,
    @Json(name = "conversationId") val conversationId: String,
    @Json(name = "professionalId") val professionalId: String,
    @Json(name = "patientContactId") val patientContactId: String,
    @Json(name = "requestedProductText") val requestedProductText: String,
    @Json(name = "patientLocationText") val patientLocationText: String? = null,
    @Json(name = "status") val status: String = "REQUESTED",
    @Json(name = "createdAt") val createdAt: Long = 0L,
    @Json(name = "updatedAt") val updatedAt: Long = 0L
)

@JsonClass(generateAdapter = true)
data class CreateRecommendationApiRequest(
    @Json(name = "medicineRequestId") val medicineRequestId: String,
    @Json(name = "pharmacyId") val pharmacyId: String,
    @Json(name = "branchId") val branchId: String,
    @Json(name = "productId") val productId: String,
    @Json(name = "messageId") val messageId: String? = null
)

@JsonClass(generateAdapter = true)
data class SendRecommendationApiRequest(
    @Json(name = "recommendationId") val recommendationId: String
)

@JsonClass(generateAdapter = true)
data class CreateReferralApiRequest(
    @Json(name = "recommendationId") val recommendationId: String
)

@JsonClass(generateAdapter = true)
data class AlternateReferralApiRequest(
    @Json(name = "originalReferralId") val originalReferralId: String,
    @Json(name = "alternatePharmacyId") val alternatePharmacyId: String,
    @Json(name = "alternateBranchId") val alternateBranchId: String,
    @Json(name = "alternateProductId") val alternateProductId: String? = null,
    @Json(name = "reason") val reason: String
)

@JsonClass(generateAdapter = true)
data class EscalateConsultationApiRequest(
    @Json(name = "conversationId") val conversationId: String,
    @Json(name = "clinicalNotes") val clinicalNotes: String? = null,
    @Json(name = "patientMessageText") val patientMessageText: String? = null
)

@JsonClass(generateAdapter = true)
data class RecommendationDto(
    @Json(name = "recommendationId") val recommendationId: String,
    @Json(name = "medicineRequestId") val medicineRequestId: String,
    @Json(name = "professionalId") val professionalId: String,
    @Json(name = "patientContactId") val patientContactId: String,
    @Json(name = "pharmacyId") val pharmacyId: String,
    @Json(name = "branchId") val branchId: String,
    @Json(name = "productId") val productId: String,
    @Json(name = "messageId") val messageId: String? = null,
    @Json(name = "status") val status: String = "DRAFT",
    @Json(name = "createdAt") val createdAt: Long = 0L,
    @Json(name = "sentAt") val sentAt: Long? = null
)

@JsonClass(generateAdapter = true)
data class ReferralDto(
    @Json(name = "referralId") val referralId: String,
    @Json(name = "recommendationId") val recommendationId: String,
    @Json(name = "medicineRequestId") val medicineRequestId: String,
    @Json(name = "professionalId") val professionalId: String,
    @Json(name = "patientContactId") val patientContactId: String,
    @Json(name = "pharmacyId") val pharmacyId: String,
    @Json(name = "branchId") val branchId: String,
    @Json(name = "productId") val productId: String,
    @Json(name = "sourceReferralId") val sourceReferralId: String? = null,
    @Json(name = "status") val status: String = "REFERRED",
    @Json(name = "unavailableReason") val unavailableReason: String? = null,
    @Json(name = "createdAt") val createdAt: Long = 0L,
    @Json(name = "updatedAt") val updatedAt: Long = 0L
)

@JsonClass(generateAdapter = true)
data class ConsultationDto(
    @Json(name = "consultationId") val consultationId: String,
    @Json(name = "conversationId") val conversationId: String,
    @Json(name = "professionalId") val professionalId: String,
    @Json(name = "patientContactId") val patientContactId: String,
    @Json(name = "status") val status: String = "STARTED",
    @Json(name = "clinicalNotes") val clinicalNotes: String? = null,
    @Json(name = "requiresFollowUp") val requiresFollowUp: Boolean = false,
    @Json(name = "highRiskFlagged") val highRiskFlagged: Boolean = false,
    @Json(name = "highRiskReasons") val highRiskReasons: List<String> = emptyList(),
    @Json(name = "createdAt") val createdAt: Long = 0L,
    @Json(name = "updatedAt") val updatedAt: Long = 0L
)

@JsonClass(generateAdapter = true)
data class ProfessionalWorkflowResponseDto(
    @Json(name = "success") val success: Boolean,
    @Json(name = "medicineRequest") val medicineRequest: MedicineRequestDto? = null,
    @Json(name = "recommendation") val recommendation: RecommendationDto? = null,
    @Json(name = "referral") val referral: ReferralDto? = null,
    @Json(name = "alternateReferral") val alternateReferral: ReferralDto? = null,
    @Json(name = "consultation") val consultation: ConsultationDto? = null,
    @Json(name = "errorCode") val errorCode: String? = null,
    @Json(name = "error") val error: String? = null
)

interface CarefluxBackendApiService {

    @GET("professional/registration")
    suspend fun getProfessionalRegistration(
        @Header("Authorization") authHeader: String
    ): ProfessionalRegistrationApiResponse = ProfessionalRegistrationApiResponse(
        success = false,
        errorCode = "UNIMPLEMENTED",
        error = "Not implemented in mock"
    )

    @POST("professional/profile")
    suspend fun createProfessionalProfile(
        @Header("Authorization") authHeader: String,
        @Body request: CreateProfessionalProfileApiRequest
    ): ProfessionalRegistrationApiResponse = ProfessionalRegistrationApiResponse(
        success = false,
        errorCode = "UNIMPLEMENTED",
        error = "Not implemented in mock"
    )

    @POST("professional/verification")
    suspend fun submitProfessionalVerification(
        @Header("Authorization") authHeader: String,
        @Body request: SubmitProfessionalVerificationApiRequest
    ): ProfessionalRegistrationApiResponse = ProfessionalRegistrationApiResponse(
        success = false,
        errorCode = "UNIMPLEMENTED",
        error = "Not implemented in mock"
    )

    @GET("professional/whatsapp/connection")
    suspend fun getProfessionalWhatsAppConnection(
        @Header("Authorization") authHeader: String
    ): ProfessionalWhatsAppConnectionResponseDto = ProfessionalWhatsAppConnectionResponseDto(
        success = false,
        errorCode = "UNIMPLEMENTED",
        error = "Not implemented in mock"
    )

    @GET("professional/inbox")
    suspend fun getProfessionalInbox(
        @Header("Authorization") authHeader: String
    ): ProfessionalInboxResponseDto = ProfessionalInboxResponseDto(
        success = false,
        errorCode = "UNIMPLEMENTED",
        error = "Not implemented in mock"
    )

    @GET("professional/inbox/{conversationId}")
    suspend fun getProfessionalConversation(
        @Header("Authorization") authHeader: String,
        @Path("conversationId") conversationId: String
    ): ProfessionalConversationResponseDto = ProfessionalConversationResponseDto(
        success = false,
        errorCode = "UNIMPLEMENTED",
        error = "Not implemented in mock"
    )

    @POST("professional/workflow/medicine-request")
    suspend fun createProfessionalMedicineRequest(
        @Header("Authorization") authHeader: String,
        @Body request: CreateMedicineRequestApiRequest
    ): ProfessionalWorkflowResponseDto = ProfessionalWorkflowResponseDto(
        success = false,
        errorCode = "UNIMPLEMENTED",
        error = "Not implemented in mock"
    )

    @POST("professional/workflow/availability")
    suspend fun recordProfessionalAvailability(
        @Header("Authorization") authHeader: String,
        @Body request: RecordAvailabilityApiRequest
    ): ProfessionalWorkflowResponseDto = ProfessionalWorkflowResponseDto(
        success = false,
        errorCode = "UNIMPLEMENTED",
        error = "Not implemented in mock"
    )

    @POST("professional/workflow/recommendation")
    suspend fun createProfessionalRecommendation(
        @Header("Authorization") authHeader: String,
        @Body request: CreateRecommendationApiRequest
    ): ProfessionalWorkflowResponseDto = ProfessionalWorkflowResponseDto(
        success = false,
        errorCode = "UNIMPLEMENTED",
        error = "Not implemented in mock"
    )

    @POST("professional/workflow/recommendation/send")
    suspend fun sendProfessionalRecommendation(
        @Header("Authorization") authHeader: String,
        @Body request: SendRecommendationApiRequest
    ): ProfessionalWorkflowResponseDto = ProfessionalWorkflowResponseDto(
        success = false,
        errorCode = "UNIMPLEMENTED",
        error = "Not implemented in mock"
    )

    @POST("professional/workflow/referral")
    suspend fun createProfessionalReferral(
        @Header("Authorization") authHeader: String,
        @Body request: CreateReferralApiRequest
    ): ProfessionalWorkflowResponseDto = ProfessionalWorkflowResponseDto(
        success = false,
        errorCode = "UNIMPLEMENTED",
        error = "Not implemented in mock"
    )

    @POST("professional/workflow/referral/alternate")
    suspend fun createProfessionalAlternateReferral(
        @Header("Authorization") authHeader: String,
        @Body request: AlternateReferralApiRequest
    ): ProfessionalWorkflowResponseDto = ProfessionalWorkflowResponseDto(
        success = false,
        errorCode = "UNIMPLEMENTED",
        error = "Not implemented in mock"
    )

    @POST("professional/workflow/consultation/escalate")
    suspend fun escalateProfessionalConsultation(
        @Header("Authorization") authHeader: String,
        @Body request: EscalateConsultationApiRequest
    ): ProfessionalWorkflowResponseDto = ProfessionalWorkflowResponseDto(
        success = false,
        errorCode = "UNIMPLEMENTED",
        error = "Not implemented in mock"
    )

    @POST("messaging/send")
    suspend fun sendMessage(
        @Header("Authorization") authHeader: String,
        @Body request: BackendSendMessageApiRequest
    ): BackendSendMessageApiResponse

    @GET("messaging/status/{providerMessageId}")
    suspend fun getMessageStatus(
        @Header("Authorization") authHeader: String,
        @Path("providerMessageId") providerMessageId: String
    ): BackendDeliveryStatusApiResponse

    @POST("messaging/approve")
    suspend fun approveMessage(
        @Header("Authorization") authHeader: String,
        @Body request: BackendApprovalApiRequest
    ): BackendApprovalApiResponse = BackendApprovalApiResponse(
        success = false,
        error = "Not implemented in default mock",
        errorCode = "UNIMPLEMENTED"
    )
}

object CarefluxBackendRetrofitClient {
    val BASE_URL: String
        get() = CarefluxMessagingConstants.CAREFLUX_MESSAGING_BACKEND_URL

    val loggingLevel: HttpLoggingInterceptor.Level
        get() = if (BuildConfig.DEBUG) {
            HttpLoggingInterceptor.Level.BASIC
        } else {
            HttpLoggingInterceptor.Level.NONE
        }

    private val okHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(HttpLoggingInterceptor().apply {
                level = loggingLevel
            })
            .build()
    }

    val service: CarefluxBackendApiService by lazy {
        Retrofit.Builder()
            .baseUrl(if (BASE_URL.endsWith("/")) BASE_URL else "$BASE_URL/")
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create())
            .build()
            .create(CarefluxBackendApiService::class.java)
    }
}
