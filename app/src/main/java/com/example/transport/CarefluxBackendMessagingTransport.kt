package com.example.transport

import com.example.data.BackendSendMessageApiRequest
import com.example.data.CarefluxBackendApiService
import com.example.data.CarefluxBackendRetrofitClient

/**
 * Client-side transport adapter connecting Android application to the Careflux Trusted Messaging Backend.
 * The Android client only holds session credentials and the backend service URL;
 * privileged provider credentials (Twilio) are strictly encapsulated on the server.
 */
class CarefluxBackendMessagingTransport(
    private val apiService: CarefluxBackendApiService = CarefluxBackendRetrofitClient.service,
    private val clientTokenProvider: () -> String = { "Bearer CAREFLUX_CLIENT_SESSION_TOKEN" }
) : MessagingTransportGateway {

    override suspend fun dispatchSms(request: OutboundMessageRequest): TransportDispatchResult {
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
            val authHeader = clientTokenProvider()
            val formattedHeader = if (authHeader.startsWith("Bearer ", ignoreCase = true)) authHeader else "Bearer $authHeader"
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
                    provider = response.provider ?: "CarefluxBackend"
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
            val authHeader = clientTokenProvider()
            val formattedHeader = if (authHeader.startsWith("Bearer ", ignoreCase = true)) authHeader else "Bearer $authHeader"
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
                    provider = response.provider ?: "CarefluxBackend"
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
        return try {
            val authHeader = clientTokenProvider()
            val formattedHeader = if (authHeader.startsWith("Bearer ", ignoreCase = true)) authHeader else "Bearer $authHeader"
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
}
