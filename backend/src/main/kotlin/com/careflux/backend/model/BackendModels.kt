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
    /** Independent professional messaging authorization scope. */
    val messagingScopeId: String? = null,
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
    val messagePayloadHash: String = "",
    val branchId: String,
    val messagingScopeId: String? = null,
    val organizationId: String,
    val approvedByPharmacistUid: String,
    val approvedAtTimestamp: Long,
    val approvalSignature: String,
    val isRevoked: Boolean = false,
    val notes: String? = null
)

@Serializable
data class BackendApprovalRequest(
    val messageGlobalId: String,
    val branchId: String,
    val messagingScopeId: String? = null,
    val recipientPhone: String = "",
    val messageContent: String = "",
    val channel: String = "SMS",
    val messageType: String = "General",
    val templateContentSid: String? = null,
    val templateVariablesJson: String? = null,
    val forceOverrideQuietHours: Boolean = false,
    val messagePayloadHash: String? = null,
    val notes: String? = null
)

@Serializable
data class BackendApprovalResponse(
    val success: Boolean,
    val approvalId: String? = null,
    val messageGlobalId: String? = null,
    val approvedByPharmacistUid: String? = null,
    val approvedAtTimestamp: Long? = null,
    val error: String? = null,
    val errorCode: String? = null
)

@Serializable
data class BackendRecipientRecord(
    val id: String,
    val organizationId: String,
    val branchId: String,
    val phoneNumber: String,
    val messagingScopeId: String? = null,
    val patientName: String? = null,
    val messagingPermitted: Boolean = true
)

@Serializable
data class BackendUserRecord(
    val uid: String,
    val email: String,
    val organizationId: String,
    val authorizedBranches: Set<String>,
    val authorizedMessagingScopes: Set<String> = emptySet(),
    val authorizedPharmacies: Set<String> = emptySet(),
    val role: String, // Pharmacist, Admin, SuperAdmin, Tech, Assistant
    val isActive: Boolean = true
)

@Serializable
data class BackendOutboundMessageRecord(
    val globalId: String,
    val clientTransactionId: String,
    val organizationId: String,
    val branchId: String,
    val messagingScopeId: String? = null,
    val originatingUserUid: String,
    val recipientPhone: String,
    val channel: String,
    val providerMessageId: String,
    val status: String,
    val createdAt: Long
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
    val messagingScopeId: String? = null,
    val originatingUserUid: String,
    val action: String = "SEND_MESSAGE", // SEND_MESSAGE, QUERY_STATUS, APPROVE_MESSAGE
    val approvalPharmacistUid: String?,
    val approvalTimestamp: Long?,
    val recipientPhoneMasked: String,
    val channel: String,
    val provider: String,
    val providerMessageId: String?,
    val outcome: String, // SUCCESS, FAILED, BLOCKED
    val errorCategory: BackendErrorCategory?,
    val timestamp: Long,
    val diagnostics: String? = null
)
