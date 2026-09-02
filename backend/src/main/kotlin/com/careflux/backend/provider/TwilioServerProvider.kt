package com.careflux.backend.provider

import com.careflux.backend.config.BackendServerConfig
import com.careflux.backend.model.BackendDeliveryStatusResponse
import com.careflux.backend.model.BackendErrorCategory
import com.careflux.backend.model.BackendSendMessageRequest
import com.careflux.backend.model.BackendSendMessageResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

interface BackendMessagingProvider {
    suspend fun sendSms(request: BackendSendMessageRequest): BackendSendMessageResponse
    suspend fun sendWhatsApp(request: BackendSendMessageRequest): BackendSendMessageResponse
    suspend fun queryDeliveryStatus(providerMessageId: String): BackendDeliveryStatusResponse
}

/**
 * Server-side Twilio Provider implementation.
 * Runs strictly within the backend boundary, constructing the Twilio Basic Auth header
 * using BackendServerConfig. Never touches Android runtime.
 */
class TwilioServerProvider(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
) : BackendMessagingProvider {

    companion object {
        private const val BASE_URL = "https://api.twilio.com"
        const val PROVIDER_NAME = "Twilio"
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun sendSms(request: BackendSendMessageRequest): BackendSendMessageResponse {
        val accountSid = BackendServerConfig.ACCOUNT_SID
        val authToken = BackendServerConfig.AUTH_TOKEN

        if (accountSid.isBlank() || authToken.isBlank()) {
            return BackendSendMessageResponse(
                success = false,
                error = "Twilio credentials missing in server runtime environment.",
                errorCode = "SERVER_CREDENTIALS_MISSING",
                errorCategory = BackendErrorCategory.AUTHENTICATION_FAILURE,
                isRetryable = false,
                provider = PROVIDER_NAME
            )
        }

        val smsNumber = BackendServerConfig.SMS_NUMBER
        if (smsNumber.isBlank()) {
            return BackendSendMessageResponse(
                success = false,
                error = "Twilio SMS number not configured in server runtime.",
                errorCode = "CONFIG_MISSING_SMS_NUMBER",
                errorCategory = BackendErrorCategory.AUTHENTICATION_FAILURE,
                isRetryable = false,
                provider = PROVIDER_NAME
            )
        }

        val formBody = FormBody.Builder()
            .add("To", request.recipientPhone)
            .add("From", smsNumber)
            .add("Body", request.messageContent)
            .build()

        val httpRequest = Request.Builder()
            .url("$BASE_URL/2010-04-01/Accounts/$accountSid/Messages.json")
            .header("Authorization", BackendServerConfig.getBasicAuthHeader())
            .post(formBody)
            .build()

        return executeTwilioCall(httpRequest, "SMS")
    }

    override suspend fun sendWhatsApp(request: BackendSendMessageRequest): BackendSendMessageResponse {
        val accountSid = BackendServerConfig.ACCOUNT_SID
        val authToken = BackendServerConfig.AUTH_TOKEN

        if (accountSid.isBlank() || authToken.isBlank()) {
            return BackendSendMessageResponse(
                success = false,
                error = "Twilio credentials missing in server runtime environment.",
                errorCode = "SERVER_CREDENTIALS_MISSING",
                errorCategory = BackendErrorCategory.AUTHENTICATION_FAILURE,
                isRetryable = false,
                provider = PROVIDER_NAME
            )
        }

        val waFrom = BackendServerConfig.WHATSAPP_SENDER
        if (waFrom.isBlank()) {
            return BackendSendMessageResponse(
                success = false,
                error = "Twilio WhatsApp sender not configured in server runtime.",
                errorCode = "CONFIG_MISSING_WHATSAPP_SENDER",
                errorCategory = BackendErrorCategory.AUTHENTICATION_FAILURE,
                isRetryable = false,
                provider = PROVIDER_NAME
            )
        }

        val waTo = if (request.recipientPhone.startsWith("whatsapp:")) request.recipientPhone else "whatsapp:${request.recipientPhone}"

        val formBuilder = FormBody.Builder()
            .add("To", waTo)
            .add("From", waFrom)

        if (!request.templateContentSid.isNullOrBlank()) {
            formBuilder.add("ContentSid", request.templateContentSid)
            if (!request.templateVariablesJson.isNullOrBlank()) {
                formBuilder.add("ContentVariables", request.templateVariablesJson)
            }
        } else {
            formBuilder.add("Body", request.messageContent)
        }

        val httpRequest = Request.Builder()
            .url("$BASE_URL/2010-04-01/Accounts/$accountSid/Messages.json")
            .header("Authorization", BackendServerConfig.getBasicAuthHeader())
            .post(formBuilder.build())
            .build()

        return executeTwilioCall(httpRequest, "WHATSAPP")
    }

    override suspend fun queryDeliveryStatus(providerMessageId: String): BackendDeliveryStatusResponse {
        val accountSid = BackendServerConfig.ACCOUNT_SID
        val authToken = BackendServerConfig.AUTH_TOKEN

        if (accountSid.isBlank() || authToken.isBlank()) {
            return BackendDeliveryStatusResponse(
                providerMessageId = providerMessageId,
                status = "UNKNOWN",
                errorMessage = "Twilio server credentials missing",
                isTerminal = false
            )
        }

        val httpRequest = Request.Builder()
            .url("$BASE_URL/2010-04-01/Accounts/$accountSid/Messages/$providerMessageId.json")
            .header("Authorization", BackendServerConfig.getBasicAuthHeader())
            .get()
            .build()

        return try {
            val response = httpClient.newCall(httpRequest).execute()
            val bodyString = response.body?.string() ?: ""
            if (response.isSuccessful && bodyString.isNotBlank()) {
                val jsonObj = json.parseToJsonElement(bodyString).jsonObject
                val rawStatus = jsonObj["status"]?.jsonPrimitive?.content?.lowercase() ?: "unknown"
                val normalizedStatus = when (rawStatus) {
                    "queued", "accepted" -> "QUEUED"
                    "sending" -> "SENDING"
                    "sent" -> "SENT"
                    "delivered" -> "DELIVERED"
                    "undelivered" -> "UNDELIVERED"
                    "failed" -> "FAILED"
                    else -> "UNKNOWN"
                }
                val isTerminal = normalizedStatus in listOf("DELIVERED", "FAILED", "UNDELIVERED")
                val errorCode = jsonObj["error_code"]?.jsonPrimitive?.content
                val errorMessage = jsonObj["error_message"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                BackendDeliveryStatusResponse(
                    providerMessageId = providerMessageId,
                    status = normalizedStatus,
                    rawStatus = rawStatus,
                    errorCode = errorCode,
                    errorMessage = errorMessage,
                    isTerminal = isTerminal
                )
            } else {
                BackendDeliveryStatusResponse(
                    providerMessageId = providerMessageId,
                    status = "UNKNOWN",
                    rawStatus = "error_${response.code}",
                    errorMessage = "Provider status query failed with HTTP ${response.code}",
                    isTerminal = false
                )
            }
        } catch (e: Exception) {
            BackendDeliveryStatusResponse(
                providerMessageId = providerMessageId,
                status = "UNKNOWN",
                errorMessage = "Message delivery provider status is temporarily unavailable.",
                isTerminal = false
            )
        }
    }

    private fun executeTwilioCall(httpRequest: Request, channel: String): BackendSendMessageResponse {
        return try {
            val response = httpClient.newCall(httpRequest).execute()
            val bodyString = response.body?.string() ?: ""
            if (response.isSuccessful && bodyString.isNotBlank()) {
                val jsonObj = json.parseToJsonElement(bodyString).jsonObject
                val sid = jsonObj["sid"]?.jsonPrimitive?.content ?: ""
                val status = jsonObj["status"]?.jsonPrimitive?.content ?: "queued"
                if (sid.isNotBlank()) {
                    BackendSendMessageResponse(
                        success = true,
                        providerMessageId = sid,
                        channel = channel,
                        provider = PROVIDER_NAME,
                        status = status
                    )
                } else {
                    BackendSendMessageResponse(
                        success = false,
                        error = "No message SID returned from Twilio",
                        errorCode = "NO_SID",
                        errorCategory = BackendErrorCategory.UNKNOWN_PROVIDER_ERROR,
                        provider = PROVIDER_NAME
                    )
                }
            } else {
                val jsonObj = runCatching { json.parseToJsonElement(bodyString).jsonObject }.getOrNull()
                val errorCode = jsonObj?.get("code")?.jsonPrimitive?.intOrNull ?: response.code
                val errorMsg = jsonObj?.get("message")?.jsonPrimitive?.content ?: "Twilio HTTP Error ${response.code}"
                val isRetryable = errorCode in listOf(429, 20429, 500, 503, 504, 20003, 20005)
                val category = when (errorCode) {
                    20001, 20002, 20003, 401, 403 -> BackendErrorCategory.AUTHENTICATION_FAILURE
                    21211, 21614, 21408 -> BackendErrorCategory.INVALID_RECIPIENT
                    429, 20429 -> BackendErrorCategory.RATE_LIMITED
                    500, 503, 504, 20005 -> BackendErrorCategory.TEMPORARY_PROVIDER_FAILURE
                    63001, 63003, 63016, 21610 -> BackendErrorCategory.POLICY_REJECTED
                    else -> if (isRetryable) BackendErrorCategory.TEMPORARY_PROVIDER_FAILURE else BackendErrorCategory.PERMANENT_PROVIDER_FAILURE
                }

                BackendSendMessageResponse(
                    success = false,
                    error = errorMsg,
                    errorCode = errorCode.toString(),
                    errorCategory = category,
                    isRetryable = isRetryable,
                    provider = PROVIDER_NAME
                )
            }
        } catch (e: Exception) {
            val msg = e.message ?: ""
            val isRetryable = msg.contains("timeout", ignoreCase = true) || msg.contains("connection", ignoreCase = true)
            BackendSendMessageResponse(
                success = false,
                error = "Message delivery provider is temporarily unavailable.",
                errorCode = "NETWORK_EXCEPTION",
                errorCategory = if (isRetryable) BackendErrorCategory.NETWORK_FAILURE else BackendErrorCategory.TEMPORARY_PROVIDER_FAILURE,
                isRetryable = isRetryable,
                provider = PROVIDER_NAME
            )
        }
    }
}
