package com.example.transport

import android.util.Log
import com.example.data.TwilioConstants
import com.example.data.TwilioRetrofitClient

/**
 * Twilio implementation of MessagingTransportGateway.
 */
class TwilioMessagingTransport : MessagingTransportGateway {

    companion object {
        private const val TAG = "TwilioMessagingTransport"
        const val PROVIDER_NAME = "Twilio"
    }

    override suspend fun dispatchSms(request: OutboundMessageRequest): TransportDispatchResult {
        return try {
            val authHeader = TwilioConstants.getBasicAuthHeader()
            val accountSid = TwilioConstants.ACCOUNT_SID

            val response = TwilioRetrofitClient.service.sendSms(
                accountSid = accountSid,
                authHeader = authHeader,
                to = request.recipientPhone,
                from = TwilioConstants.SMS_NUMBER,
                body = request.messageContent
            )

            if (!response.sid.isNullOrBlank()) {
                TransportDispatchResult.Success(
                    providerMessageId = response.sid,
                    channel = "SMS",
                    provider = PROVIDER_NAME,
                    details = "Status: ${response.status}"
                )
            } else {
                val errorCode = response.errorCode?.toString()
                val isRetryable = isRetryableTwilioError(response.errorCode)
                TransportDispatchResult.Failed(
                    error = response.errorMessage ?: "Unknown Twilio SMS Error",
                    isRetryable = isRetryable,
                    errorCode = errorCode,
                    provider = PROVIDER_NAME
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Twilio SMS dispatch exception", e)
            val isRetryable = isRetryableException(e)
            TransportDispatchResult.Failed(
                error = e.localizedMessage ?: "Twilio SMS Network Exception",
                isRetryable = isRetryable,
                errorCode = "EXCEPTION",
                provider = PROVIDER_NAME
            )
        }
    }

    override suspend fun dispatchWhatsApp(request: OutboundMessageRequest): TransportDispatchResult {
        return try {
            val authHeader = TwilioConstants.getBasicAuthHeader()
            val accountSid = TwilioConstants.ACCOUNT_SID
            val waTo = if (request.recipientPhone.startsWith("whatsapp:")) request.recipientPhone else "whatsapp:${request.recipientPhone}"
            val waFrom = TwilioConstants.WHATSAPP_SENDER

            val response = if (!request.templateContentSid.isNullOrBlank()) {
                TwilioRetrofitClient.service.sendWhatsAppTemplate(
                    accountSid = accountSid,
                    authHeader = authHeader,
                    to = waTo,
                    from = waFrom,
                    contentSid = request.templateContentSid
                )
            } else {
                TwilioRetrofitClient.service.sendWhatsAppMessage(
                    accountSid = accountSid,
                    authHeader = authHeader,
                    to = waTo,
                    from = waFrom,
                    body = request.messageContent
                )
            }

            if (!response.sid.isNullOrBlank()) {
                TransportDispatchResult.Success(
                    providerMessageId = response.sid,
                    channel = "WHATSAPP",
                    provider = PROVIDER_NAME,
                    details = "Status: ${response.status}"
                )
            } else {
                val errorCode = response.errorCode?.toString()
                val isRetryable = isRetryableTwilioError(response.errorCode)
                TransportDispatchResult.Failed(
                    error = response.errorMessage ?: "Unknown Twilio WhatsApp Error",
                    isRetryable = isRetryable,
                    errorCode = errorCode,
                    provider = PROVIDER_NAME
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Twilio WhatsApp dispatch exception", e)
            val isRetryable = isRetryableException(e)
            TransportDispatchResult.Failed(
                error = e.localizedMessage ?: "Twilio WhatsApp Network Exception",
                isRetryable = isRetryable,
                errorCode = "EXCEPTION",
                provider = PROVIDER_NAME
            )
        }
    }

    private fun isRetryableTwilioError(errorCode: Int?): Boolean {
        if (errorCode == null) return true
        return when (errorCode) {
            429, 20429 -> true // Rate limit
            500, 503, 504 -> true // Server error / gateway timeout
            20003, 20005 -> true // Temporary degradation
            else -> false // 21211 (invalid number), 21614 (not mobile), 63001 (channel not approved), etc.
        }
    }

    private fun isRetryableException(e: Exception): Boolean {
        val msg = e.message?.lowercase() ?: ""
        return msg.contains("timeout") ||
               msg.contains("connection") ||
               msg.contains("host") ||
               msg.contains("502") ||
               msg.contains("503") ||
               msg.contains("504")
    }
}
