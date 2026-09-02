package com.careflux.backend.service

import com.careflux.backend.auth.CarefluxServerAuthenticator
import com.careflux.backend.auth.ServerAuthenticationProvider
import com.careflux.backend.model.BackendAuditRecord
import com.careflux.backend.model.BackendDeliveryStatusResponse
import com.careflux.backend.model.BackendErrorCategory
import com.careflux.backend.model.BackendSendMessageRequest
import com.careflux.backend.model.BackendSendMessageResponse
import com.careflux.backend.persistence.BackendPersistenceStore
import com.careflux.backend.persistence.DurableFileBackendPersistenceStore
import com.careflux.backend.persistence.DurableIdempotencyEntry
import com.careflux.backend.provider.BackendMessagingProvider
import com.careflux.backend.provider.TwilioServerProvider
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Real, independently deployable Careflux Trusted Messaging Backend Service.
 * Implements strict security boundaries:
 * 1. Cryptographic Authentication & Token Validation
 * 2. Multi-tenant Organization & Branch Isolation
 * 3. Human Pharmacist Authorization Check (Authoritative Server-side Verification)
 * 4. Recipient Validation
 * 5. Durable Server-side Idempotency
 * 6. Durable Immutable Audit Logging
 */
class CarefluxRealTrustedMessagingBackend(
    private val authProvider: ServerAuthenticationProvider = CarefluxServerAuthenticator(),
    private val persistenceStore: BackendPersistenceStore = DurableFileBackendPersistenceStore(),
    private val messagingProvider: BackendMessagingProvider = TwilioServerProvider()
) {

    companion object {
        const val PROVIDER_NAME = "CarefluxTrustedBackend"
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun handleSendMessage(
        request: BackendSendMessageRequest,
        clientAuthToken: String?
    ): BackendSendMessageResponse {
        val now = System.currentTimeMillis()

        // 1. Authentication Check
        val actor = authProvider.authenticate(clientAuthToken)
        if (actor == null) {
            val blockedAudit = createAuditRecord(
                request = request,
                actorUid = request.originatingUserUid.ifBlank { "UNAUTHENTICATED" },
                orgId = "UNKNOWN",
                approvalPharmacistUid = null,
                approvalTimestamp = null,
                outcome = "BLOCKED",
                errorCategory = BackendErrorCategory.AUTHENTICATION_FAILURE,
                providerSid = null,
                timestamp = now
            )
            persistenceStore.recordAuditLog(blockedAudit)

            return BackendSendMessageResponse(
                success = false,
                error = "Unauthenticated request: valid Careflux session token required.",
                errorCode = "UNAUTHENTICATED",
                errorCategory = BackendErrorCategory.AUTHENTICATION_FAILURE,
                isRetryable = false,
                provider = PROVIDER_NAME
            )
        }

        // 2. Tenant & Branch Authorization Check
        if (request.branchId.isBlank() || !actor.authorizedBranches.contains(request.branchId)) {
            val blockedAudit = createAuditRecord(
                request = request,
                actorUid = actor.uid,
                orgId = actor.organizationId,
                approvalPharmacistUid = null,
                approvalTimestamp = null,
                outcome = "BLOCKED",
                errorCategory = BackendErrorCategory.POLICY_REJECTED,
                providerSid = null,
                timestamp = now
            )
            persistenceStore.recordAuditLog(blockedAudit)

            return BackendSendMessageResponse(
                success = false,
                error = "Unauthorized branch access: User ${actor.uid} is not authorized for branch ${request.branchId}",
                errorCode = "UNAUTHORIZED_BRANCH",
                errorCategory = BackendErrorCategory.POLICY_REJECTED,
                isRetryable = false,
                provider = PROVIDER_NAME
            )
        }

        // 3. User Identity Matching Check
        if (request.originatingUserUid.isBlank() || request.originatingUserUid != actor.uid) {
            val blockedAudit = createAuditRecord(
                request = request,
                actorUid = actor.uid,
                orgId = actor.organizationId,
                approvalPharmacistUid = null,
                approvalTimestamp = null,
                outcome = "BLOCKED",
                errorCategory = BackendErrorCategory.POLICY_REJECTED,
                providerSid = null,
                timestamp = now
            )
            persistenceStore.recordAuditLog(blockedAudit)

            return BackendSendMessageResponse(
                success = false,
                error = "Actor identity mismatch: Token actor ${actor.uid} does not match request originating user ${request.originatingUserUid}",
                errorCode = "ACTOR_IDENTITY_MISMATCH",
                errorCategory = BackendErrorCategory.POLICY_REJECTED,
                isRetryable = false,
                provider = PROVIDER_NAME
            )
        }

        // 4. Authoritative Server-side Human Approval Check
        val approval = persistenceStore.getApproval(request.globalId)
        val isApproved = approval != null && !approval.isRevoked && approval.branchId == request.branchId
        if (!isApproved) {
            val blockedAudit = createAuditRecord(
                request = request,
                actorUid = actor.uid,
                orgId = actor.organizationId,
                approvalPharmacistUid = null,
                approvalTimestamp = null,
                outcome = "BLOCKED",
                errorCategory = BackendErrorCategory.POLICY_REJECTED,
                providerSid = null,
                timestamp = now
            )
            persistenceStore.recordAuditLog(blockedAudit)

            return BackendSendMessageResponse(
                success = false,
                error = "Mandatory human approval missing or invalid for message ${request.globalId}.",
                errorCode = "HUMAN_APPROVAL_REQUIRED",
                errorCategory = BackendErrorCategory.POLICY_REJECTED,
                isRetryable = false,
                provider = PROVIDER_NAME
            )
        }

        // 5. Recipient Validation
        val cleanPhone = request.recipientPhone.trim().replace(" ", "").replace("-", "")
        if (cleanPhone.isBlank() || cleanPhone.contains("9999999") || (!cleanPhone.startsWith("+") && cleanPhone.length < 10)) {
            val blockedAudit = createAuditRecord(
                request = request,
                actorUid = actor.uid,
                orgId = actor.organizationId,
                approvalPharmacistUid = approval.approvedByPharmacistUid,
                approvalTimestamp = approval.approvedAtTimestamp,
                outcome = "BLOCKED",
                errorCategory = BackendErrorCategory.INVALID_RECIPIENT,
                providerSid = null,
                timestamp = now
            )
            persistenceStore.recordAuditLog(blockedAudit)

            return BackendSendMessageResponse(
                success = false,
                error = "Invalid recipient phone number $cleanPhone",
                errorCode = "INVALID_RECIPIENT",
                errorCategory = BackendErrorCategory.INVALID_RECIPIENT,
                isRetryable = false,
                provider = PROVIDER_NAME
            )
        }

        // 6. Template Validation
        if (!request.templateVariablesJson.isNullOrBlank()) {
            try {
                json.parseToJsonElement(request.templateVariablesJson)
            } catch (e: Exception) {
                return BackendSendMessageResponse(
                    success = false,
                    error = "Malformed template variables: ${e.message}",
                    errorCode = "MALFORMED_TEMPLATE_VARIABLES",
                    errorCategory = BackendErrorCategory.PERMANENT_PROVIDER_FAILURE,
                    isRetryable = false,
                    provider = PROVIDER_NAME
                )
            }
        }

        // 7. Durable Idempotency Check
        val existingRecord = persistenceStore.getIdempotencyRecord(request.clientTransactionId)
        if (existingRecord != null) {
            if (existingRecord.response.success) {
                if (existingRecord.requestGlobalId == request.globalId &&
                    existingRecord.branchId == request.branchId &&
                    existingRecord.originatingUserUid == request.originatingUserUid &&
                    existingRecord.recipientPhone == request.recipientPhone &&
                    existingRecord.messageContent == request.messageContent &&
                    existingRecord.channel.equals(request.channel, ignoreCase = true)
                ) {
                    return existingRecord.response
                }
                return BackendSendMessageResponse(
                    success = false,
                    error = "Idempotency key collision for transaction: ${request.clientTransactionId}",
                    errorCode = "DUPLICATE_TX_CONFLICT",
                    errorCategory = BackendErrorCategory.DUPLICATE,
                    isRetryable = false,
                    provider = PROVIDER_NAME
                )
            }
        }

        // 8. Provider Dispatch
        val providerResponse = when (request.channel.uppercase()) {
            "WHATSAPP" -> messagingProvider.sendWhatsApp(request)
            else -> messagingProvider.sendSms(request)
        }

        // 9. Save Durable Idempotency
        persistenceStore.saveIdempotencyRecord(
            DurableIdempotencyEntry(
                clientTransactionId = request.clientTransactionId,
                requestGlobalId = request.globalId,
                branchId = request.branchId,
                originatingUserUid = request.originatingUserUid,
                recipientPhone = request.recipientPhone,
                messageContent = request.messageContent,
                channel = request.channel,
                templateContentSid = request.templateContentSid,
                templateVariablesJson = request.templateVariablesJson,
                response = providerResponse,
                recordedTimestamp = now
            )
        )

        // 10. Save Durable Audit Log
        val auditRecord = createAuditRecord(
            request = request,
            actorUid = actor.uid,
            orgId = actor.organizationId,
            approvalPharmacistUid = approval.approvedByPharmacistUid,
            approvalTimestamp = approval.approvedAtTimestamp,
            outcome = if (providerResponse.success) "SUCCESS" else "FAILED",
            errorCategory = providerResponse.errorCategory,
            providerSid = providerResponse.providerMessageId,
            timestamp = now
        )
        persistenceStore.recordAuditLog(auditRecord)

        return providerResponse
    }

    suspend fun handleQueryDeliveryStatus(
        providerMessageId: String,
        clientAuthToken: String?
    ): BackendDeliveryStatusResponse {
        val actor = authProvider.authenticate(clientAuthToken)
        if (actor == null) {
            return BackendDeliveryStatusResponse(
                providerMessageId = providerMessageId,
                status = "UNKNOWN",
                errorMessage = "Unauthenticated status query rejected.",
                isTerminal = false
            )
        }

        return messagingProvider.queryDeliveryStatus(providerMessageId)
    }

    private fun createAuditRecord(
        request: BackendSendMessageRequest,
        actorUid: String,
        orgId: String,
        approvalPharmacistUid: String?,
        approvalTimestamp: Long?,
        outcome: String,
        errorCategory: BackendErrorCategory?,
        providerSid: String?,
        timestamp: Long
    ): BackendAuditRecord {
        val maskedPhone = if (request.recipientPhone.length > 6) {
            request.recipientPhone.take(3) + "****" + request.recipientPhone.takeLast(3)
        } else {
            "****"
        }
        return BackendAuditRecord(
            id = UUID.randomUUID().toString(),
            globalId = request.globalId,
            clientTransactionId = request.clientTransactionId,
            organizationId = orgId,
            branchId = request.branchId,
            originatingUserUid = actorUid,
            approvalPharmacistUid = approvalPharmacistUid,
            approvalTimestamp = approvalTimestamp,
            recipientPhoneMasked = maskedPhone,
            channel = request.channel,
            provider = TwilioServerProvider.PROVIDER_NAME,
            providerMessageId = providerSid,
            outcome = outcome,
            errorCategory = errorCategory,
            timestamp = timestamp
        )
    }
}
