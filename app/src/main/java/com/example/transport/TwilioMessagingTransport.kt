package com.example.transport

import com.example.transport.server.TwilioServerConfig
import com.example.transport.server.TwilioServerMessagingTransport

/**
 * Server-backed Twilio implementation of MessagingTransportGateway.
 * Executes messaging dispatches through the trusted server-side transport.
 * Privileged provider secrets are managed exclusively behind the server boundary.
 */
class TwilioMessagingTransport(
    private val serverTransport: TwilioServerMessagingTransport = TwilioServerMessagingTransport()
) : MessagingTransportGateway {

    companion object {
        const val PROVIDER_NAME = "Twilio"
    }

    override suspend fun dispatchSms(request: OutboundMessageRequest): TransportDispatchResult {
        return serverTransport.dispatchSms(request)
    }

    override suspend fun dispatchWhatsApp(request: OutboundMessageRequest): TransportDispatchResult {
        return serverTransport.dispatchWhatsApp(request)
    }

    override suspend fun queryDeliveryStatus(providerMessageId: String): DeliveryStatusResult {
        return serverTransport.queryDeliveryStatus(providerMessageId)
    }

    fun isRetryableTwilioError(errorCode: Int?): Boolean {
        return serverTransport.isRetryableTwilioError(errorCode)
    }

    fun classifyTwilioError(errorCode: Int?, errorMessage: String?): MessagingErrorCategory {
        return serverTransport.classifyTwilioError(errorCode, errorMessage)
    }
}
