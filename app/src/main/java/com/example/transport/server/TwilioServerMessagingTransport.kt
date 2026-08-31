package com.example.transport.server

import android.util.Log
import com.example.data.TwilioRetrofitClient
import com.example.transport.DeliveryStatusResult
import com.example.transport.MessagingErrorCategory
import com.example.transport.MessagingTransportGateway
import com.example.transport.OutboundMessageRequest
import com.example.transport.TransportDispatchResult
import org.json.JSONObject

/**
 * Server-side implementation of MessagingTransportGateway.
 * Executes within the trusted backend boundary using server-managed Twilio credentials.
 */
class TwilioServerMessagingTransport : MessagingTransportGateway {

    companion object {
        private const val TAG = "TwilioServerTransport"
        const val PROVIDER_NAME = "Twilio"
    }

    override suspend fun dispatchSms(request: OutboundMessageRequest): TransportDispatchResult {
        return try {
            val accountSid = TwilioServerConfig.ACCOUNT_SID
            val authToken = TwilioServerConfig.AUTH_TOKEN

            if (accountSid.isBlank() || authToken.isBlank()) {
                return TransportDispatchResult.Failed(
                    error = "Twilio credentials unavailable. Production client does not bundle server secrets; configure trusted server endpoint or credentials.",
                    isRetryable = false,
                    errorCode = "CREDENTIALS_MISSING",
                    provider = PROVIDER_NAME,
                    errorCategory = MessagingErrorCategory.AUTHENTICATION_FAILURE
                )
            }

            val smsNumber = TwilioServerConfig.SMS_NUMBER
            if (smsNumber.isBlank()) {
                return TransportDispatchResult.Failed(
                    error = "Twilio SMS sender number not configured. Fails closed.",
                    isRetryable = false,
                    errorCode = "CONFIG_MISSING_SMS_NUMBER",
                    provider = PROVIDER_NAME,
                    errorCategory = MessagingErrorCategory.AUTHENTICATION_FAILURE
                )
            }

            val authHeader = TwilioServerConfig.getBasicAuthHeader()

            val response = TwilioRetrofitClient.service.sendSms(
                accountSid = accountSid,
                authHeader = authHeader,
                to = request.recipientPhone,
                from = smsNumber,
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
                val category = classifyTwilioError(response.errorCode, response.errorMessage)
                TransportDispatchResult.Failed(
                    error = response.errorMessage ?: "Unknown Twilio SMS Error",
                    isRetryable = isRetryable,
                    errorCode = errorCode,
                    provider = PROVIDER_NAME,
                    errorCategory = category
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Twilio SMS server dispatch exception", e)
            val isRetryable = isRetryableException(e)
            val category = classifyException(e)
            TransportDispatchResult.Failed(
                error = e.localizedMessage ?: "Twilio SMS Network Exception",
                isRetryable = isRetryable,
                errorCode = "EXCEPTION",
                provider = PROVIDER_NAME,
                errorCategory = category
            )
        }
    }

    override suspend fun dispatchWhatsApp(request: OutboundMessageRequest): TransportDispatchResult {
        return try {
            val accountSid = TwilioServerConfig.ACCOUNT_SID
            val authToken = TwilioServerConfig.AUTH_TOKEN

            if (accountSid.isBlank() || authToken.isBlank()) {
                return TransportDispatchResult.Failed(
                    error = "Twilio credentials unavailable. Production client does not bundle server secrets; configure trusted server endpoint or credentials.",
                    isRetryable = false,
                    errorCode = "CREDENTIALS_MISSING",
                    provider = PROVIDER_NAME,
                    errorCategory = MessagingErrorCategory.AUTHENTICATION_FAILURE
                )
            }

            val waFrom = TwilioServerConfig.WHATSAPP_SENDER
            if (waFrom.isBlank()) {
                return TransportDispatchResult.Failed(
                    error = "Twilio WhatsApp sender number not configured. Fails closed.",
                    isRetryable = false,
                    errorCode = "CONFIG_MISSING_WHATSAPP_SENDER",
                    provider = PROVIDER_NAME,
                    errorCategory = MessagingErrorCategory.AUTHENTICATION_FAILURE
                )
            }

            // Validate template variables JSON if present
            if (!request.templateVariablesJson.isNullOrBlank()) {
                try {
                    JSONObject(request.templateVariablesJson)
                } catch (e: Exception) {
                    return TransportDispatchResult.Failed(
                        error = "Malformed template variables JSON: ${e.message}",
                        isRetryable = false,
                        errorCode = "MALFORMED_TEMPLATE_VARIABLES",
                        provider = PROVIDER_NAME,
                        errorCategory = MessagingErrorCategory.PERMANENT_PROVIDER_FAILURE
                    )
                }
            }

            val authHeader = TwilioServerConfig.getBasicAuthHeader()
            val waTo = if (request.recipientPhone.startsWith("whatsapp:")) request.recipientPhone else "whatsapp:${request.recipientPhone}"

            val response = if (!request.templateContentSid.isNullOrBlank()) {
                TwilioRetrofitClient.service.sendWhatsAppTemplate(
                    accountSid = accountSid,
                    authHeader = authHeader,
                    to = waTo,
                    from = waFrom,
                    contentSid = request.templateContentSid,
                    contentVariables = request.templateVariablesJson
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
                val category = classifyTwilioError(response.errorCode, response.errorMessage)
                TransportDispatchResult.Failed(
                    error = response.errorMessage ?: "Unknown Twilio WhatsApp Error",
                    isRetryable = isRetryable,
                    errorCode = errorCode,
                    provider = PROVIDER_NAME,
                    errorCategory = category
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Twilio WhatsApp server dispatch exception", e)
            val isRetryable = isRetryableException(e)
            val category = classifyException(e)
            TransportDispatchResult.Failed(
                error = e.localizedMessage ?: "Twilio WhatsApp Network Exception",
                isRetryable = isRetryable,
                errorCode = "EXCEPTION",
                provider = PROVIDER_NAME,
                errorCategory = category
            )
        }
    }

    override suspend fun queryDeliveryStatus(providerMessageId: String): DeliveryStatusResult {
        return try {
            val accountSid = TwilioServerConfig.ACCOUNT_SID
            val authToken = TwilioServerConfig.AUTH_TOKEN

            if (accountSid.isBlank() || authToken.isBlank()) {
                return DeliveryStatusResult.StatusUnknown(
                    providerMessageId = providerMessageId,
                    reason = "Twilio credentials missing"
                )
            }

            val authHeader = TwilioServerConfig.getBasicAuthHeader()
            val response = TwilioRetrofitClient.service.getMessageStatus(
                accountSid = accountSid,
                messageSid = providerMessageId,
                authHeader = authHeader
            )

            val rawStatus = response.status?.lowercase()
            val normalizedStatus = when (rawStatus) {
                "queued", "accepted" -> "QUEUED"
                "sending" -> "SENDING"
                "sent" -> "SENT"
                "delivered" -> "DELIVERED"
                "undelivered" -> "UNDELIVERED"
                "failed" -> "FAILED"
                else -> "UNKNOWN"
            }
            val isTerminal = normalizedStatus == "DELIVERED" || normalizedStatus == "FAILED" || normalizedStatus == "UNDELIVERED"

            DeliveryStatusResult.StatusKnown(
                providerMessageId = providerMessageId,
                status = normalizedStatus,
                rawStatus = response.status,
                errorCode = response.errorCode?.toString(),
                errorMessage = response.errorMessage,
                isTerminal = isTerminal
            )
        } catch (e: Exception) {
            Log.w(TAG, "Twilio delivery status query exception", e)
            DeliveryStatusResult.StatusUnknown(
                providerMessageId = providerMessageId,
                reason = e.localizedMessage ?: "Status query failed"
            )
        }
    }

    fun isRetryableTwilioError(errorCode: Int?): Boolean {
        if (errorCode == null) return true
        return when (errorCode) {
            429, 20429 -> true // Rate limit
            500, 503, 504 -> true // Server error / gateway timeout
            20003, 20005 -> true // Temporary degradation
            else -> false // 21211, 21614, 63001, etc.
        }
    }

    fun classifyTwilioError(errorCode: Int?, errorMessage: String?): MessagingErrorCategory {
        if (errorCode == null) return MessagingErrorCategory.UNKNOWN_PROVIDER_ERROR
        return when (errorCode) {
            20001, 20002, 20003, 401, 403 -> MessagingErrorCategory.AUTHENTICATION_FAILURE
            21211, 21614, 21408 -> MessagingErrorCategory.INVALID_RECIPIENT
            429, 20429 -> MessagingErrorCategory.RATE_LIMITED
            500, 503, 504, 20005 -> MessagingErrorCategory.TEMPORARY_PROVIDER_FAILURE
            63001, 63003, 63016, 21610 -> MessagingErrorCategory.POLICY_REJECTED
            else -> MessagingErrorCategory.PERMANENT_PROVIDER_FAILURE
        }
    }

    private fun isRetryableException(e: Exception): Boolean {
        val msg = e.message?.lowercase() ?: ""
        return msg.contains("timeout") ||
               msg.contains("connection") ||
               msg.contains("host") ||
               msg.contains("502") ||
               msg.contains("503") ||
               msg.contains("504") ||
               msg.contains("429")
    }

    private fun classifyException(e: Exception): MessagingErrorCategory {
        val msg = e.message?.lowercase() ?: ""
        return when {
            msg.contains("auth") || msg.contains("credential") || msg.contains("401") || msg.contains("403") ->
                MessagingErrorCategory.AUTHENTICATION_FAILURE
            msg.contains("429") || msg.contains("rate") ->
                MessagingErrorCategory.RATE_LIMITED
            msg.contains("timeout") || msg.contains("connection") || msg.contains("host") ->
                MessagingErrorCategory.NETWORK_FAILURE
            else ->
                MessagingErrorCategory.TEMPORARY_PROVIDER_FAILURE
        }
    }
}
