package com.careflux.backend.model

import kotlinx.serialization.Serializable

@Serializable
enum class BackendChannel {
    SMS,
    WHATSAPP
}

@Serializable
enum class BackendErrorCategory {
    AUTHENTICATION_FAILURE,
    INVALID_RECIPIENT,
    RATE_LIMITED,
    TEMPORARY_PROVIDER_FAILURE,
    PERMANENT_PROVIDER_FAILURE,
    NETWORK_FAILURE,
    POLICY_REJECTED,
    DUPLICATE,
    UNKNOWN_PROVIDER_ERROR
}

@Serializable
data class BackendSendMessageRequest(
    val globalId: String,
    val clientTransactionId: String,
    val branchId: String,
    val originatingUserUid: String,
    val recipientPhone: String,
    val messageContent: String,
    val channel: String = "SMS",
    val messageType: String = "General",
    val templateContentSid: String? = null,
    val templateVariablesJson: String? = null,
    val forceOverrideQuietHours: Boolean = false,
    val approvalToken: String? = null,
    val version: Long = 1L
)

@Serializable
data class BackendApprovalRecord(
    val approvalId: String,
    val messageGlobalId: String,
    val branchId: String,
    val organizationId: String,
    val approvedByPharmacistUid: String,
    val approvedAtTimestamp: Long,
    val approvalSignature: String,
    val isRevoked: Boolean = false
)

@Serializable
data class BackendSendMessageResponse(
    val success: Boolean,
    val providerMessageId: String? = null,
    val channel: String? = null,
    val provider: String? = null,
    val status: String? = null,
    val error: String? = null,
    val errorCode: String? = null,
    val errorCategory: BackendErrorCategory? = null,
    val isRetryable: Boolean = false
)

@Serializable
data class BackendDeliveryStatusResponse(
    val providerMessageId: String,
    val status: String, // QUEUED, SENT, DELIVERED, FAILED, UNDELIVERED, UNKNOWN
    val rawStatus: String? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val isTerminal: Boolean = false
)

@Serializable
data class BackendAuditRecord(
    val id: String,
    val globalId: String,
    val clientTransactionId: String,
    val organizationId: String,
    val branchId: String,
    val originatingUserUid: String,
    val approvalPharmacistUid: String?,
    val approvalTimestamp: Long?,
    val recipientPhoneMasked: String,
    val channel: String,
    val provider: String,
    val providerMessageId: String?,
    val outcome: String, // SUCCESS, FAILED, BLOCKED
    val errorCategory: BackendErrorCategory?,
    val timestamp: Long
)
