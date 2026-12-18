package com.careflux.backend.service

import com.careflux.backend.auth.CarefluxServerAuthenticator
import com.careflux.backend.auth.MessagePayloadHasher
import com.careflux.backend.auth.ServerAuthenticationProvider
import com.careflux.backend.model.BackendApprovalRecord
import com.careflux.backend.model.BackendApprovalRequest
import com.careflux.backend.model.BackendApprovalResponse
import com.careflux.backend.model.BackendAuditRecord
import com.careflux.backend.model.BackendDeliveryStatusResponse
import com.careflux.backend.model.BackendErrorCategory
import com.careflux.backend.model.BackendOutboundMessageRecord
import com.careflux.backend.model.BackendSendMessageRequest
import com.careflux.backend.model.BackendSendMessageResponse
import com.careflux.backend.persistence.BackendPersistenceStore
import com.careflux.backend.persistence.DurableFileBackendPersistenceStore
import com.careflux.backend.persistence.DurableIdempotencyEntry
import com.careflux.backend.persistence.IdempotencyClaimResult
import com.careflux.backend.provider.BackendMessagingProvider
import com.careflux.backend.provider.UnconfiguredMessagingProvider
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Real, independently deployable Careflux Trusted Messaging Backend Service.
 * Implements strict security boundaries:
 * 1. Cryptographic Authentication & Token Validation
 * 2. Multi-tenant Organization & Branch Isolation
 * 3. Human Pharmacist Authorization Check (Authoritative Server-side Verification)
 * 4. Recipient Domain Authorization & Validation
 * 5. Concurrency-Safe Durable Server-side Atomic Idempotency
 * 6. Delivery Status Access Authorization (Tenant/Branch ownership enforcement)
 * 7. Durable Immutable Append-Only Audit Logging
 * 8. Provider Error Normalization (Zero raw secrets / internal traces leak)
 */
class CarefluxRealTrustedMessagingBackend(
    val authProvider: ServerAuthenticationProvider = CarefluxServerAuthenticator(),
    val persistenceStore: BackendPersistenceStore = DurableFileBackendPersistenceStore(),
    val messagingProvider: BackendMessagingProvider = UnconfiguredMessagingProvider()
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
                action = "SEND_MESSAGE",
                approvalPharmacistUid = null,
                approvalTimestamp = null,
                outcome = "BLOCKED",
                errorCategory = BackendErrorCategory.AUTHENTICATION_FAILURE,
                providerMessageId = null,
                timestamp = now,
                diagnostics = "Missing or invalid bearer credentials"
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

        // 2. Tenant & resource authorization. Branch and professional messaging\n        // scope are independent resources; never infer one from the other.\n        val scopeId = request.messagingScopeId?.trim().orEmpty()\n        val branchAuthorized = request.branchId.isNotBlank() && actor.authorizedBranches.contains(request.branchId)\n        val scopeAuthorized = scopeId.isNotBlank() && actor.authorizedMessagingScopes.contains(scopeId)\n        if (!branchAuthorized && !scopeAuthorized) {
            val blockedAudit = createAuditRecord(
                request = request,
                actorUid = actor.uid,
                orgId = actor.organizationId,
                action = "SEND_MESSAGE",
                approvalPharmacistUid = null,
                approvalTimestamp = null,
                outcome = "BLOCKED",
                errorCategory = BackendErrorCategory.POLICY_REJECTED,
                providerMessageId = null,
                timestamp = now,
                diagnostics = "User ${actor.uid} not authorized for branch ${request.branchId} or messaging scope $scopeId"
            )
            persistenceStore.recordAuditLog(blockedAudit)

            return BackendSendMessageResponse(
                success = false,
                error = "Unauthorized messaging resource: User ${actor.uid} is not authorized for branch ${request.branchId} or messaging scope $scopeId",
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
                action = "SEND_MESSAGE",
                approvalPharmacistUid = null,
                approvalTimestamp = null,
                outcome = "BLOCKED",
                errorCategory = BackendErrorCategory.POLICY_REJECTED,
                providerMessageId = null,
                timestamp = now,
                diagnostics = "Actor identity mismatch: token ${actor.uid} vs request ${request.originatingUserUid}"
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
        val isApproved = approval != null && !approval.isRevoked &&
                approval.branchId == request.branchId &&
                approval.messagingScopeId == request.messagingScopeId &&
                approval.organizationId == actor.organizationId

        if (!isApproved) {
            val blockedAudit = createAuditRecord(
                request = request,
                actorUid = actor.uid,
                orgId = actor.organizationId,
                action = "SEND_MESSAGE",
                approvalPharmacistUid = null,
                approvalTimestamp = null,
                outcome = "BLOCKED",
                errorCategory = BackendErrorCategory.POLICY_REJECTED,
                providerMessageId = null,
                timestamp = now,
                diagnostics = "Missing or invalid server approval for message ${request.globalId}"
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

        // Cryptographic Payload Binding: MANDATORY
        // Approval record MUST have a nonblank hash AND it MUST strictly match the server-recomputed hash.
        val expectedPayloadHash = MessagePayloadHasher.computeCanonicalHash(
            messageGlobalId = request.globalId,
            branchId = request.branchId,
            messagingScopeId = request.messagingScopeId,
            organizationId = actor.organizationId,
            recipientPhone = request.recipientPhone,
            channel = request.channel,
            messageType = request.messageType,
            messageContent = request.messageContent,
            templateReference = request.templateReference,
            templateVariablesJson = request.templateVariablesJson,
            forceOverrideQuietHours = request.forceOverrideQuietHours
        )

        val approvalHash = approval.messagePayloadHash
        val hashesMatch = approvalHash.isNotBlank() &&
            java.security.MessageDigest.isEqual(
                approvalHash.toByteArray(java.nio.charset.StandardCharsets.UTF_8),
                expectedPayloadHash.toByteArray(java.nio.charset.StandardCharsets.UTF_8)
            )

        if (!hashesMatch) {
            val blockedAudit = createAuditRecord(
                request = request,
                actorUid = actor.uid,
                orgId = actor.organizationId,
                action = "SEND_MESSAGE",
                approvalPharmacistUid = approval.approvedByPharmacistUid,
                approvalTimestamp = approval.approvedAtTimestamp,
                outcome = "BLOCKED",
                errorCategory = BackendErrorCategory.POLICY_REJECTED,
                providerMessageId = null,
                timestamp = now,
                diagnostics = "Approval payload hash mismatch for message ${request.globalId}"
            )
            persistenceStore.recordAuditLog(blockedAudit)

            return BackendSendMessageResponse(
                success = false,
                error = "Approval payload mismatch: message contents do not match the pharmacist approved payload.",
                errorCode = "APPROVAL_PAYLOAD_MISMATCH",
                errorCategory = BackendErrorCategory.POLICY_REJECTED,
                isRetryable = false,
                provider = PROVIDER_NAME
            )
        }

        // 5. Recipient Validation & Authorization
        val cleanPhone = request.recipientPhone.trim().replace(" ", "").replace("-", "")
        if (cleanPhone.isBlank() || cleanPhone.contains("9999999") || (!cleanPhone.startsWith("+") && cleanPhone.length < 10)) {
            val blockedAudit = createAuditRecord(
                request = request,
                actorUid = actor.uid,
                orgId = actor.organizationId,
                action = "SEND_MESSAGE",
                approvalPharmacistUid = approval.approvedByPharmacistUid,
                approvalTimestamp = approval.approvedAtTimestamp,
                outcome = "BLOCKED",
                errorCategory = BackendErrorCategory.INVALID_RECIPIENT,
                providerMessageId = null,
                timestamp = now,
                diagnostics = "Syntax check failed for recipient: $cleanPhone"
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

        // Check Recipient Resource Authorization in directory
        val isRecipientAuthorized = persistenceStore.isRecipientAuthorized(
            organizationId = actor.organizationId,
            branchId = request.branchId,
            recipientPhone = cleanPhone,
            messagingScopeId = request.messagingScopeId
        )
        if (!isRecipientAuthorized) {
            val blockedAudit = createAuditRecord(
                request = request,
                actorUid = actor.uid,
                orgId = actor.organizationId,
                action = "SEND_MESSAGE",
                approvalPharmacistUid = approval.approvedByPharmacistUid,
                approvalTimestamp = approval.approvedAtTimestamp,
                outcome = "BLOCKED",
                errorCategory = BackendErrorCategory.POLICY_REJECTED,
                providerMessageId = null,
                timestamp = now,
                diagnostics = "Recipient $cleanPhone not authorized for branch ${request.branchId}"
            )
            persistenceStore.recordAuditLog(blockedAudit)

            return BackendSendMessageResponse(
                success = false,
                error = "Recipient $cleanPhone is not an authorized patient/recipient for branch ${request.branchId}",
                errorCode = "UNAUTHORIZED_RECIPIENT",
                errorCategory = BackendErrorCategory.POLICY_REJECTED,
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
                    error = "Malformed template variables JSON payload.",
                    errorCode = "MALFORMED_TEMPLATE_VARIABLES",
                    errorCategory = BackendErrorCategory.PERMANENT_PROVIDER_FAILURE,
                    isRetryable = false,
                    provider = PROVIDER_NAME
                )
            }
        }

        // 7. Concurrency-Safe Atomic Idempotency Claim
        val claim = persistenceStore.claimOrGet(request.clientTransactionId, request)
        when (claim) {
            is IdempotencyClaimResult.Completed -> {
                return claim.response
            }
            is IdempotencyClaimResult.Conflict -> {
                return BackendSendMessageResponse(
                    success = false,
                    error = "Idempotency key collision for transaction: ${request.clientTransactionId}",
                    errorCode = "DUPLICATE_TX_CONFLICT",
                    errorCategory = BackendErrorCategory.DUPLICATE,
                    isRetryable = false,
                    provider = PROVIDER_NAME
                )
            }
            is IdempotencyClaimResult.InFlight -> {
                // Await concurrent dispatch in flight
                return claim.deferred.await()
            }
            is IdempotencyClaimResult.Claimed -> {
                val slot = claim.slot
                try {
                    // 8. Provider Dispatch
                    val providerResponse = when (request.channel.uppercase()) {
                        "WHATSAPP" -> messagingProvider.sendWhatsApp(request)
                        else -> messagingProvider.sendSms(request)
                    }

                    // Save Outbound Message Record (for delivery status authorization)
                    if (providerResponse.success && providerResponse.providerMessageId != null) {
                        persistenceStore.saveOutboundMessage(
                            BackendOutboundMessageRecord(
                                globalId = request.globalId,
                                clientTransactionId = request.clientTransactionId,
                                organizationId = actor.organizationId,
                                branchId = request.branchId,
                                messagingScopeId = request.messagingScopeId,
                                originatingUserUid = actor.uid,
                                recipientPhone = request.recipientPhone,
                                channel = request.channel,
                                providerMessageId = providerResponse.providerMessageId,
                                status = providerResponse.status ?: "queued",
                                createdAt = now
                            )
                        )
                    }

                    // Save Durable Idempotency Entry for successful or non-retryable terminal responses;
                    // release claim on retryable provider failure so caller retries can proceed.
                    if (providerResponse.success || !providerResponse.isRetryable) {
                        val idempotencyEntry = DurableIdempotencyEntry(
                            clientTransactionId = request.clientTransactionId,
                            requestGlobalId = request.globalId,
                            branchId = request.branchId,
                            messagingScopeId = request.messagingScopeId,
                            originatingUserUid = request.originatingUserUid,
                            recipientPhone = request.recipientPhone,
                            messageContent = request.messageContent,
                            channel = request.channel,
                            messageType = request.messageType,
                            forceOverrideQuietHours = request.forceOverrideQuietHours,
                            templateReference = request.templateReference,
                            templateVariablesJson = request.templateVariablesJson,
                            response = providerResponse,
                            recordedTimestamp = now
                        )
                        persistenceStore.finalizeClaim(request.clientTransactionId, idempotencyEntry, slot)
                    } else {
                        persistenceStore.releaseClaimOnError(request.clientTransactionId, slot, providerResponse)
                    }

                    // 9. Save Durable Audit Log
                    val auditRecord = createAuditRecord(
                        request = request,
                        actorUid = actor.uid,
                        orgId = actor.organizationId,
                        action = "SEND_MESSAGE",
                        approvalPharmacistUid = approval.approvedByPharmacistUid,
                        approvalTimestamp = approval.approvedAtTimestamp,
                        outcome = if (providerResponse.success) "SUCCESS" else "FAILED",
                        errorCategory = providerResponse.errorCategory,
                        providerMessageId = providerResponse.providerMessageId,
                        timestamp = now,
                        diagnostics = if (providerResponse.success) "Dispatched via ${providerResponse.provider}" else providerResponse.error
                    )
                    persistenceStore.recordAuditLog(auditRecord)

                    return providerResponse
                } catch (t: Throwable) {
                    val errResponse = BackendSendMessageResponse(
                        success = false,
                        error = "Message delivery provider is temporarily unavailable.",
                        errorCode = "PROVIDER_DISPATCH_FAILURE",
                        errorCategory = BackendErrorCategory.TEMPORARY_PROVIDER_FAILURE,
                        isRetryable = true,
                        provider = PROVIDER_NAME
                    )
                    persistenceStore.releaseClaimOnError(request.clientTransactionId, slot, errResponse)
                    return errResponse
                }
            }
        }
    }

    suspend fun handleQueryDeliveryStatus(
        providerMessageId: String,
        clientAuthToken: String?
    ): BackendDeliveryStatusResponse {
        val now = System.currentTimeMillis()
        val actor = authProvider.authenticate(clientAuthToken)
        if (actor == null) {
            return BackendDeliveryStatusResponse(
                providerMessageId = providerMessageId,
                status = "UNKNOWN",
                errorCode = "UNAUTHENTICATED",
                errorMessage = "Unauthenticated status query rejected.",
                isTerminal = false
            )
        }

        // Multi-tenant & Branch Resource Authorization on Delivery Status
        // FAIL-CLOSED: The message record MUST exist locally AND belong to the actor's tenant/branch.
        val messageRecord = persistenceStore.getMessageByProviderId(providerMessageId)
        if (messageRecord == null) {
            val blockedAudit = BackendAuditRecord(
                id = UUID.randomUUID().toString(),
                globalId = "UNKNOWN",
                clientTransactionId = "STATUS_QUERY",
                organizationId = actor.organizationId,
                branchId = actor.authorizedBranches.firstOrNull() ?: "UNKNOWN",
                originatingUserUid = actor.uid,
                action = "QUERY_STATUS",
                approvalPharmacistUid = null,
                approvalTimestamp = null,
                recipientPhoneMasked = "****",
                channel = "SMS",
                provider = PROVIDER_NAME,
                providerMessageId = providerMessageId,
                outcome = "BLOCKED",
                errorCategory = BackendErrorCategory.POLICY_REJECTED,
                timestamp = now,
                diagnostics = "Delivery status query rejected: unknown or inaccessible message $providerMessageId"
            )
            persistenceStore.recordAuditLog(blockedAudit)

            return BackendDeliveryStatusResponse(
                providerMessageId = providerMessageId,
                status = "NOT_FOUND",
                errorCode = "MESSAGE_NOT_FOUND",
                errorMessage = "Message delivery status query denied: message record not found or inaccessible.",
                isTerminal = true
            )
        }

        val authorized = messageRecord.organizationId == actor.organizationId && (\n            (messageRecord.messagingScopeId?.isNotBlank() == true &&\n                actor.authorizedMessagingScopes.contains(messageRecord.messagingScopeId)) ||\n            (messageRecord.messagingScopeId.isNullOrBlank() &&\n                actor.authorizedBranches.contains(messageRecord.branchId))\n        )
        if (!authorized) {
            val auditRecord = BackendAuditRecord(
                id = UUID.randomUUID().toString(),
                globalId = messageRecord.globalId,
                clientTransactionId = messageRecord.clientTransactionId,
                organizationId = actor.organizationId,
                branchId = messageRecord.branchId,
                originatingUserUid = actor.uid,
                action = "QUERY_STATUS",
                approvalPharmacistUid = null,
                approvalTimestamp = null,
                recipientPhoneMasked = "****",
                channel = messageRecord.channel,
                provider = PROVIDER_NAME,
                providerMessageId = providerMessageId,
                outcome = "BLOCKED",
                errorCategory = BackendErrorCategory.POLICY_REJECTED,
                timestamp = now,
                diagnostics = "Cross-tenant or cross-branch status lookup blocked for user ${actor.uid}"
            )
            persistenceStore.recordAuditLog(auditRecord)

            return BackendDeliveryStatusResponse(
                providerMessageId = providerMessageId,
                status = "UNAUTHORIZED",
                errorCode = "UNAUTHORIZED_MESSAGE_ACCESS",
                errorMessage = "Actor ${actor.uid} is not authorized to query delivery status for message $providerMessageId",
                isTerminal = true
            )
        }

        val providerStatus = messagingProvider.queryDeliveryStatus(providerMessageId)

        val auditRecord = BackendAuditRecord(
            id = UUID.randomUUID().toString(),
            globalId = messageRecord.globalId,
            clientTransactionId = messageRecord.clientTransactionId,
            organizationId = actor.organizationId,
            branchId = messageRecord.branchId,
            originatingUserUid = actor.uid,
            action = "QUERY_STATUS",
            approvalPharmacistUid = null,
            approvalTimestamp = null,
            recipientPhoneMasked = "****",
            channel = messageRecord.channel,
            provider = UnconfiguredMessagingProvider.PROVIDER_NAME,
            providerMessageId = providerMessageId,
            outcome = "SUCCESS",
            errorCategory = null,
            timestamp = now,
            diagnostics = "Status query: ${providerStatus.status}"
        )
        persistenceStore.recordAuditLog(auditRecord)

        return providerStatus
    }

    suspend fun handleCreateApproval(
        request: BackendApprovalRequest,
        clientAuthToken: String?
    ): BackendApprovalResponse {
        val now = System.currentTimeMillis()
        val actor = authProvider.authenticate(clientAuthToken)
        if (actor == null) {
            return BackendApprovalResponse(
                success = false,
                error = "Unauthenticated: Pharmacist token required for approval.",
                errorCode = "UNAUTHENTICATED"
            )
        }

        // Role-based approval authority is enforced server-side.
        // Pharmacists and SuperAdmins may perform clinical sign-off. Branch managers may
        // approve only explicitly operational message types; unknown types fail closed.
        val role = actor.role.trim()
        val isPharmacist = role.equals("Pharmacist", ignoreCase = true) ||
            role.equals("SuperAdmin", ignoreCase = true)
        val isBranchManager = role.equals("Branch Manager", ignoreCase = true)
        val operationalMessageTypes = setOf(
            "General",
            "Product Availability",
            "Order Update",
            "Refill Reminder",
            "Appointment Reminder"
        )
        val isOperationalMessage = request.messageType.trim() in operationalMessageTypes
        if (!isPharmacist && !(isBranchManager && isOperationalMessage)) {
            return BackendApprovalResponse(
                success = false,
                error = if (isBranchManager) {
                    "Branch managers may approve operational messages only. Clinical or unclassified messages require pharmacist approval."
                } else {
                    "Unauthorized role: User ${actor.uid} has role ${actor.role}; pharmacist approval is required."
                },
                errorCode = "UNAUTHORIZED_ROLE"
            )
        }

        // Verify the explicit messaging resource authorization.\n        val approvalScopeId = request.messagingScopeId?.trim().orEmpty()\n        val approvalBranchAuthorized = request.branchId.isNotBlank() && actor.authorizedBranches.contains(request.branchId)\n        val approvalScopeAuthorized = approvalScopeId.isNotBlank() && actor.authorizedMessagingScopes.contains(approvalScopeId)\n        if (!approvalBranchAuthorized && !approvalScopeAuthorized) {
            return BackendApprovalResponse(
                success = false,
                error = "Unauthorized messaging resource: User ${actor.uid} cannot approve for branch ${request.branchId} or messaging scope $approvalScopeId",
                errorCode = "UNAUTHORIZED_BRANCH"
            )
        }

        val payloadHash = MessagePayloadHasher.computeCanonicalHash(
            messageGlobalId = request.messageGlobalId,
            branchId = request.branchId,
            messagingScopeId = request.messagingScopeId,
            organizationId = actor.organizationId,
            recipientPhone = request.recipientPhone,
            channel = request.channel,
            messageType = request.messageType,
            messageContent = request.messageContent,
            templateReference = request.templateReference,
            templateVariablesJson = request.templateVariablesJson,
            forceOverrideQuietHours = request.forceOverrideQuietHours
        )

        val approvalId = "APPR_" + UUID.randomUUID().toString().replace("-", "").take(24)
        val approvalRecord = BackendApprovalRecord(
            approvalId = approvalId,
            messageGlobalId = request.messageGlobalId,
            messagePayloadHash = payloadHash,
            branchId = request.branchId,
            organizationId = actor.organizationId,
            approvedByPharmacistUid = actor.uid,
            approvedAtTimestamp = now,
            approvalSignature = "SIG_AUTH_" + UUID.randomUUID().toString().take(16),
            isRevoked = false,
            notes = request.notes,
            messagingScopeId = request.messagingScopeId
        )

        persistenceStore.saveApproval(approvalRecord)

        val auditRecord = BackendAuditRecord(
            id = UUID.randomUUID().toString(),
            globalId = request.messageGlobalId,
            clientTransactionId = "APPROVAL_$approvalId",
            organizationId = actor.organizationId,
            branchId = request.branchId,
            originatingUserUid = actor.uid,
            action = "APPROVE_MESSAGE",
            approvalPharmacistUid = actor.uid,
            approvalTimestamp = now,
            recipientPhoneMasked = "****",
            channel = "INTERNAL",
            provider = PROVIDER_NAME,
            providerMessageId = null,
            outcome = "SUCCESS",
            errorCategory = null,
            timestamp = now,
            diagnostics = "Human approval granted by ${actor.uid}"
        )
        persistenceStore.recordAuditLog(auditRecord)

        return BackendApprovalResponse(
            success = true,
            approvalId = approvalId,
            messageGlobalId = request.messageGlobalId,
            approvedByPharmacistUid = actor.uid,
            approvedAtTimestamp = now
        )
    }

    private fun createAuditRecord(
        request: BackendSendMessageRequest,
        actorUid: String,
        orgId: String,
        action: String,
        approvalPharmacistUid: String?,
        approvalTimestamp: Long?,
        outcome: String,
        errorCategory: BackendErrorCategory?,
        providerMessageId: String?,
        timestamp: Long,
        diagnostics: String? = null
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
            action = action,
            approvalPharmacistUid = approvalPharmacistUid,
            approvalTimestamp = approvalTimestamp,
            recipientPhoneMasked = maskedPhone,
            channel = request.channel,
            provider = UnconfiguredMessagingProvider.PROVIDER_NAME,
            providerMessageId = providerMessageId,
            outcome = outcome,
            errorCategory = errorCategory,
            timestamp = timestamp,
            diagnostics = diagnostics
        )
    }
}
