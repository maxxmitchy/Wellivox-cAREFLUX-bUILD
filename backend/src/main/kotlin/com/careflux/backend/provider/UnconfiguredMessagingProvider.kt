package com.careflux.backend.provider

import com.careflux.backend.model.BackendDeliveryStatusResponse
import com.careflux.backend.model.BackendErrorCategory
import com.careflux.backend.model.BackendSendMessageRequest
import com.careflux.backend.model.BackendSendMessageResponse

/**
 * Explicit fail-closed messaging provider used until a replacement transport is configured.
 *
 * It performs no network calls and never silently falls back to a third-party provider.
 */
class UnconfiguredMessagingProvider : BackendMessagingProvider {

    override suspend fun sendSms(request: BackendSendMessageRequest): BackendSendMessageResponse =
        unavailable("SMS")

    override suspend fun sendWhatsApp(request: BackendSendMessageRequest): BackendSendMessageResponse =
        unavailable("WhatsApp")

    override suspend fun queryDeliveryStatus(providerMessageId: String): BackendDeliveryStatusResponse =
        BackendDeliveryStatusResponse(
            providerMessageId = providerMessageId,
            status = "UNKNOWN",
            errorCode = "MESSAGING_PROVIDER_NOT_CONFIGURED",
            errorMessage = "No external messaging provider is configured.",
            isTerminal = false
        )

    private fun unavailable(channel: String) = BackendSendMessageResponse(
        success = false,
        error = "$channel delivery is unavailable because no messaging provider is configured.",
        errorCode = "MESSAGING_PROVIDER_NOT_CONFIGURED",
        errorCategory = BackendErrorCategory.TEMPORARY_PROVIDER_FAILURE,
        isRetryable = false,
        provider = PROVIDER_NAME
    )

    companion object {
        const val PROVIDER_NAME = "Careflux"
    }
}
