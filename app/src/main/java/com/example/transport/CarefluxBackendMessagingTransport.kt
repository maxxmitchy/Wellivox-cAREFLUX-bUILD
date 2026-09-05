package com.example.transport

import com.example.data.BackendApprovalApiRequest
import com.example.data.BackendSendMessageApiRequest
import com.example.data.CarefluxBackendApiService
import com.example.data.CarefluxBackendRetrofitClient
import com.example.data.auth.AuthRepository

/**
 * Client-side transport adapter connecting Android application to the Careflux Trusted Messaging Backend.
 * The Android client only holds session credentials and the backend service URL;
 * privileged provider credentials (Twilio) are strictly encapsulated on the server.
 */
class CarefluxBackendMessagingTransport(
    private val apiService: CarefluxBackendApiService = CarefluxBackendRetrofitClient.service,
    private val clientTokenProvider: suspend () -> String? = { AuthRepository().getIdToken() }
) : MessagingTransportGateway {

    override suspend fun dispatchSms(request: OutboundMessageRequest): TransportDispatchResult {
        val rawToken = try {
            clientTokenProvider()
        } catch (e: Exception) {
            null
        }
        if (rawToken.isNullOrBlank()) {
            return TransportDispatchResult.Failed(
                error = "Unauthenticated: Valid session credential required for external messaging.",
                isRetryable = false,
                errorCode = "UNAUTHENTICATED",
                provider = "CarefluxTrustedBackend",
                errorCategory = MessagingErrorCategory.AUTHENTICATION_FAILURE
            )
        }

        return try {
            val backendRequest = BackendSendMessageApiRequest(
                globalId = request.globalId,
                clientTransactionId = request.clientTransactionId,
                branchId = request.branchId,
                originatingUserUid = request.originatingUserUid,
                recipientPhone = request.recipientPhone,
                messageContent = request.messageContent,
                channel = "SMS",
                messageType = request.messageType,
                templateContentSid = request.templateContentSid,
                templateVariablesJson = request.templateVariablesJson,
                forceOverrideQuietHours = request.forceOverrideQuietHours,
                version = request.version
            )
            val formattedHeader = if (rawToken.startsWith("Bearer ", ignoreCase = true)) rawToken else "Bearer $rawToken"
            val response = apiService.sendMessage(formattedHeader, backendRequest)
            if (response.success) {
                TransportDispatchResult.Success(
                    providerMessageId = response.providerMessageId ?: "",
                    channel = response.channel ?: "SMS",
                    provider = response.provider ?: "CarefluxBackend",
                    details = "Dispatched via Careflux Trusted Messaging Backend"
                )
            } else {
                TransportDispatchResult.Failed(
                    error = response.error ?: "Backend dispatch failed",
                    isRetryable = response.isRetryable,
                    errorCode = response.errorCode,
                    provider = response.provider ?: "CarefluxBackend",
                    errorCategory = if (response.errorCode == "UNAUTHENTICATED") MessagingErrorCategory.AUTHENTICATION_FAILURE else if (response.isRetryable) MessagingErrorCategory.TEMPORARY_PROVIDER_FAILURE else MessagingErrorCategory.PERMANENT_PROVIDER_FAILURE
                )
            }
        } catch (e: Exception) {
            TransportDispatchResult.Failed(
                error = e.message ?: "Network error connecting to Careflux backend",
                isRetryable = true,
                errorCode = "CLIENT_NETWORK_ERROR",
                provider = "CarefluxBackend"
            )
        }
    }

    override suspend fun dispatchWhatsApp(request: OutboundMessageRequest): TransportDispatchResult {
        val rawToken = try {
            clientTokenProvider()
        } catch (e: Exception) {
            null
        }
        if (rawToken.isNullOrBlank()) {
            return TransportDispatchResult.Failed(
                error = "Unauthenticated: Valid session credential required for external messaging.",
                isRetryable = false,
                errorCode = "UNAUTHENTICATED",
                provider = "CarefluxTrustedBackend",
                errorCategory = MessagingErrorCategory.AUTHENTICATION_FAILURE
            )
        }

        return try {
            val backendRequest = BackendSendMessageApiRequest(
                globalId = request.globalId,
                clientTransactionId = request.clientTransactionId,
                branchId = request.branchId,
                originatingUserUid = request.originatingUserUid,
                recipientPhone = request.recipientPhone,
                messageContent = request.messageContent,
                channel = "WHATSAPP",
                messageType = request.messageType,
                templateContentSid = request.templateContentSid,
                templateVariablesJson = request.templateVariablesJson,
                forceOverrideQuietHours = request.forceOverrideQuietHours,
                version = request.version
            )
            val formattedHeader = if (rawToken.startsWith("Bearer ", ignoreCase = true)) rawToken else "Bearer $rawToken"
            val response = apiService.sendMessage(formattedHeader, backendRequest)
            if (response.success) {
                TransportDispatchResult.Success(
                    providerMessageId = response.providerMessageId ?: "",
                    channel = response.channel ?: "WHATSAPP",
                    provider = response.provider ?: "CarefluxBackend",
                    details = "Dispatched via Careflux Trusted Messaging Backend"
                )
            } else {
                TransportDispatchResult.Failed(
                    error = response.error ?: "Backend dispatch failed",
                    isRetryable = response.isRetryable,
                    errorCode = response.errorCode,
                    provider = response.provider ?: "CarefluxBackend",
                    errorCategory = if (response.errorCode == "UNAUTHENTICATED") MessagingErrorCategory.AUTHENTICATION_FAILURE else if (response.isRetryable) MessagingErrorCategory.TEMPORARY_PROVIDER_FAILURE else MessagingErrorCategory.PERMANENT_PROVIDER_FAILURE
                )
            }
        } catch (e: Exception) {
            TransportDispatchResult.Failed(
                error = e.message ?: "Network error connecting to Careflux backend",
                isRetryable = true,
                errorCode = "CLIENT_NETWORK_ERROR",
                provider = "CarefluxBackend"
            )
        }
    }

    override suspend fun queryDeliveryStatus(providerMessageId: String): DeliveryStatusResult {
        val rawToken = try {
            clientTokenProvider()
        } catch (e: Exception) {
            null
        }
        if (rawToken.isNullOrBlank()) {
            return DeliveryStatusResult.StatusUnknown(
                providerMessageId = providerMessageId,
                reason = "Unauthenticated: Valid session credential required to query delivery status."
            )
        }

        return try {
            val formattedHeader = if (rawToken.startsWith("Bearer ", ignoreCase = true)) rawToken else "Bearer $rawToken"
            val response = apiService.getMessageStatus(formattedHeader, providerMessageId)
            val isDelivered = response.status.equals("DELIVERED", ignoreCase = true)
            val isFailed = response.status.equals("FAILED", ignoreCase = true) || response.status.equals("UNDELIVERED", ignoreCase = true)
            DeliveryStatusResult.StatusKnown(
                providerMessageId = response.providerMessageId,
                status = response.status,
                rawStatus = response.rawStatus,
                errorCode = response.errorCode,
                errorMessage = response.errorMessage,
                isTerminal = response.isTerminal || isDelivered || isFailed
            )
        } catch (e: Exception) {
            DeliveryStatusResult.StatusUnknown(
                providerMessageId = providerMessageId,
                reason = e.message ?: "Failed to query status"
            )
        }
    }

    override suspend fun requestApproval(
        messageGlobalId: String,
        branchId: String,
        recipientPhone: String,
        messageContent: String,
        channel: String,
        messageType: String,
        templateContentSid: String?,
        templateVariablesJson: String?,
        forceOverrideQuietHours: Boolean,
        notes: String?
    ): TransportApprovalResult {
        val rawToken = try {
            clientTokenProvider()
        } catch (e: Exception) {
            null
        }
        if (rawToken.isNullOrBlank()) {
            return TransportApprovalResult.Failed(
                error = "Unauthenticated: Valid session credential required for message approval.",
                errorCode = "UNAUTHENTICATED"
            )
        }

        return try {
            val formattedHeader = if (rawToken.startsWith("Bearer ", ignoreCase = true)) rawToken else "Bearer $rawToken"
            val apiRequest = BackendApprovalApiRequest(
                messageGlobalId = messageGlobalId,
                branchId = branchId,
                recipientPhone = recipientPhone,
                messageContent = messageContent,
                channel = channel,
                messageType = messageType,
                templateContentSid = templateContentSid,
                templateVariablesJson = templateVariablesJson,
                forceOverrideQuietHours = forceOverrideQuietHours,
                messagePayloadHash = null, // Backend is authoritative and computes hash
                notes = notes
            )
            val response = apiService.approveMessage(formattedHeader, apiRequest)
            if (response.success && response.approvalId != null) {
                TransportApprovalResult.Success(
                    approvalId = response.approvalId,
                    messageGlobalId = response.messageGlobalId ?: messageGlobalId,
                    approvedByPharmacistUid = response.approvedByPharmacistUid ?: "",
                    approvedAtTimestamp = response.approvedAtTimestamp ?: System.currentTimeMillis()
                )
            } else {
                TransportApprovalResult.Failed(
                    error = response.error ?: "Approval failed on backend",
                    errorCode = response.errorCode
                )
            }
        } catch (e: Exception) {
            TransportApprovalResult.Failed(
                error = e.message ?: "Network error connecting to Careflux approval service",
                errorCode = "CLIENT_NETWORK_ERROR"
            )
        }
    }
}
