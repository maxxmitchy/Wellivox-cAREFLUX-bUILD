package com.careflux.backend.provider

import com.careflux.backend.model.BackendDeliveryStatusResponse
import com.careflux.backend.model.BackendSendMessageRequest
import com.careflux.backend.model.BackendSendMessageResponse

/**
 * Provider-neutral boundary for outbound messaging.
 *
 * No concrete vendor credentials or SDK types belong in this interface.
 */
interface BackendMessagingProvider {
    suspend fun sendSms(request: BackendSendMessageRequest): BackendSendMessageResponse
    suspend fun sendWhatsApp(request: BackendSendMessageRequest): BackendSendMessageResponse
    suspend fun queryDeliveryStatus(providerMessageId: String): BackendDeliveryStatusResponse
}
