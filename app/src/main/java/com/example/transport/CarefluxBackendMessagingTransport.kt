package com.example.transport

import com.example.transport.server.CarefluxBackendMessageRequest
import com.example.transport.server.CarefluxTrustedMessagingBackendService

/**
 * Client-side transport adapter connecting Android application to the Careflux Trusted Messaging Backend.
 * The Android client only holds session credentials and the backend service URL;
 * privileged provider credentials (Twilio) are strictly encapsulated on the server.
 */
class CarefluxBackendMessagingTransport(
    private val backendService: CarefluxTrustedMessagingBackendService = CarefluxTrustedMessagingBackendService(),
    private val clientTokenProvider: () -> String = { "CAREFLUX_CLIENT_SESSION_TOKEN" }
) : MessagingTransportGateway {

    override suspend fun dispatchSms(request: OutboundMessageRequest): TransportDispatchResult {
        val backendRequest = CarefluxBackendMessageRequest(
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
            isHumanApproved = true, // Pharmacist human approval is asserted by client UI workflow
            version = request.version
        )
        return backendService.dispatchMessage(backendRequest, clientTokenProvider())
    }

    override suspend fun dispatchWhatsApp(request: OutboundMessageRequest): TransportDispatchResult {
        val backendRequest = CarefluxBackendMessageRequest(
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
            isHumanApproved = true, // Pharmacist human approval is asserted by client UI workflow
            version = request.version
        )
        return backendService.dispatchMessage(backendRequest, clientTokenProvider())
    }

    override suspend fun queryDeliveryStatus(providerMessageId: String): DeliveryStatusResult {
        return backendService.queryDeliveryStatus(providerMessageId, clientTokenProvider())
    }
}
