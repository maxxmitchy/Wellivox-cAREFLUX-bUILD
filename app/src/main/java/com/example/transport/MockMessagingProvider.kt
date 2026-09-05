package com.example.transport

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Deterministic, offline-safe mock messaging provider for testing, CI execution,
 * and integration verification without external network access or Twilio credentials.
 */
class MockMessagingProvider(
    var simulatedBehavior: SimulatedBehavior = SimulatedBehavior.SUCCESS
) : MessagingTransportGateway {

    enum class SimulatedBehavior {
        SUCCESS,
        TRANSIENT_FAILURE,
        PERMANENT_FAILURE,
        RATE_LIMIT,
        TIMEOUT,
        INVALID_RECIPIENT,
        PROVIDER_REJECTED,
        AUTHENTICATION_FAILURE,
        DELIVERY_PENDING,
        DELIVERED,
        FAILED
    }

    companion object {
        const val PROVIDER_NAME = "MockMessagingProvider"
    }

    val smsCallCount = AtomicInteger(0)
    val whatsAppCallCount = AtomicInteger(0)
    val queryStatusCallCount = AtomicInteger(0)
    val approvalCallCount = AtomicInteger(0)

    val dispatchedSmsRequests = mutableListOf<OutboundMessageRequest>()
    val dispatchedWhatsAppRequests = mutableListOf<OutboundMessageRequest>()
    val messageStatusStore = ConcurrentHashMap<String, DeliveryStatusResult>()

    fun reset() {
        smsCallCount.set(0)
        whatsAppCallCount.set(0)
        queryStatusCallCount.set(0)
        approvalCallCount.set(0)
        dispatchedSmsRequests.clear()
        dispatchedWhatsAppRequests.clear()
        messageStatusStore.clear()
        simulatedBehavior = SimulatedBehavior.SUCCESS
    }

    override suspend fun dispatchSms(request: OutboundMessageRequest): TransportDispatchResult {
        smsCallCount.incrementAndGet()
        synchronized(dispatchedSmsRequests) {
            dispatchedSmsRequests.add(request)
        }

        return evaluateDispatchResult(request, "SMS")
    }

    override suspend fun dispatchWhatsApp(request: OutboundMessageRequest): TransportDispatchResult {
        whatsAppCallCount.incrementAndGet()
        synchronized(dispatchedWhatsAppRequests) {
            dispatchedWhatsAppRequests.add(request)
        }

        // Validate template variables JSON if present
        if (!request.templateVariablesJson.isNullOrBlank()) {
            try {
                org.json.JSONObject(request.templateVariablesJson)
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

        return evaluateDispatchResult(request, "WHATSAPP")
    }

    override suspend fun queryDeliveryStatus(providerMessageId: String): DeliveryStatusResult {
        queryStatusCallCount.incrementAndGet()
        val stored = messageStatusStore[providerMessageId]
        if (stored != null) return stored

        return when (simulatedBehavior) {
            SimulatedBehavior.DELIVERED -> DeliveryStatusResult.StatusKnown(
                providerMessageId = providerMessageId,
                status = "DELIVERED",
                rawStatus = "delivered",
                isTerminal = true
            )
            SimulatedBehavior.FAILED, SimulatedBehavior.PERMANENT_FAILURE -> DeliveryStatusResult.StatusKnown(
                providerMessageId = providerMessageId,
                status = "FAILED",
                rawStatus = "failed",
                errorCode = "30008",
                errorMessage = "Simulated delivery failure",
                isTerminal = true
            )
            SimulatedBehavior.DELIVERY_PENDING -> DeliveryStatusResult.StatusKnown(
                providerMessageId = providerMessageId,
                status = "QUEUED",
                rawStatus = "queued",
                isTerminal = false
            )
            else -> DeliveryStatusResult.StatusKnown(
                providerMessageId = providerMessageId,
                status = "SENT",
                rawStatus = "sent",
                isTerminal = false
            )
        }
    }

    fun setExplicitStatus(providerMessageId: String, statusResult: DeliveryStatusResult) {
        messageStatusStore[providerMessageId] = statusResult
    }

    private fun evaluateDispatchResult(request: OutboundMessageRequest, channel: String): TransportDispatchResult {
        val msgId = "MOCK_${channel}_${request.globalId}"

        return when (simulatedBehavior) {
            SimulatedBehavior.SUCCESS, SimulatedBehavior.DELIVERED, SimulatedBehavior.DELIVERY_PENDING -> {
                messageStatusStore[msgId] = DeliveryStatusResult.StatusKnown(
                    providerMessageId = msgId,
                    status = if (simulatedBehavior == SimulatedBehavior.DELIVERED) "DELIVERED" else "SENT",
                    rawStatus = "sent",
                    isTerminal = (simulatedBehavior == SimulatedBehavior.DELIVERED)
                )
                TransportDispatchResult.Success(
                    providerMessageId = msgId,
                    channel = channel,
                    provider = PROVIDER_NAME,
                    details = "Mock dispatch succeeded"
                )
            }
            SimulatedBehavior.TRANSIENT_FAILURE -> TransportDispatchResult.Failed(
                error = "Simulated temporary network/service interruption",
                isRetryable = true,
                errorCode = "503",
                provider = PROVIDER_NAME,
                errorCategory = MessagingErrorCategory.TEMPORARY_PROVIDER_FAILURE
            )
            SimulatedBehavior.PERMANENT_FAILURE, SimulatedBehavior.FAILED -> TransportDispatchResult.Failed(
                error = "Simulated unrecoverable provider failure",
                isRetryable = false,
                errorCode = "400",
                provider = PROVIDER_NAME,
                errorCategory = MessagingErrorCategory.PERMANENT_PROVIDER_FAILURE
            )
            SimulatedBehavior.RATE_LIMIT -> TransportDispatchResult.Failed(
                error = "Simulated 429 Too Many Requests rate limit",
                isRetryable = true,
                errorCode = "429",
                provider = PROVIDER_NAME,
                errorCategory = MessagingErrorCategory.RATE_LIMITED
            )
            SimulatedBehavior.TIMEOUT -> TransportDispatchResult.Failed(
                error = "Simulated socket timeout connecting to upstream provider",
                isRetryable = true,
                errorCode = "504",
                provider = PROVIDER_NAME,
                errorCategory = MessagingErrorCategory.NETWORK_FAILURE
            )
            SimulatedBehavior.INVALID_RECIPIENT -> TransportDispatchResult.Failed(
                error = "Simulated invalid or unallocated destination phone number",
                isRetryable = false,
                errorCode = "21211",
                provider = PROVIDER_NAME,
                errorCategory = MessagingErrorCategory.INVALID_RECIPIENT
            )
            SimulatedBehavior.PROVIDER_REJECTED -> TransportDispatchResult.Failed(
                error = "Simulated policy/spam filter rejection",
                isRetryable = false,
                errorCode = "63001",
                provider = PROVIDER_NAME,
                errorCategory = MessagingErrorCategory.POLICY_REJECTED
            )
            SimulatedBehavior.AUTHENTICATION_FAILURE -> TransportDispatchResult.Failed(
                error = "Simulated provider authentication credentials invalid",
                isRetryable = false,
                errorCode = "20003",
                provider = PROVIDER_NAME,
                errorCategory = MessagingErrorCategory.AUTHENTICATION_FAILURE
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
        approvalCallCount.incrementAndGet()
        return when (simulatedBehavior) {
            SimulatedBehavior.AUTHENTICATION_FAILURE -> TransportApprovalResult.Failed(
                error = "Unauthenticated: Pharmacist token required for approval.",
                errorCode = "UNAUTHENTICATED"
            )
            SimulatedBehavior.PERMANENT_FAILURE, SimulatedBehavior.PROVIDER_REJECTED -> TransportApprovalResult.Failed(
                error = "Approval rejected by clinical policy",
                errorCode = "APPROVAL_REJECTED"
            )
            else -> TransportApprovalResult.Success(
                approvalId = "APPR_MOCK_" + java.util.UUID.randomUUID().toString().replace("-", "").take(12),
                messageGlobalId = messageGlobalId,
                approvedByPharmacistUid = "MOCK_APPROVER",
                approvedAtTimestamp = System.currentTimeMillis()
            )
        }
    }
}
