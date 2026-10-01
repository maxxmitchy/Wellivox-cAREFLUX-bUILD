package com.careflux.backend

import com.careflux.backend.model.BackendApprovalRecord
import com.careflux.backend.model.BackendAuditRecord
import com.careflux.backend.model.BackendRecipientRecord
import com.careflux.backend.model.BackendSendMessageRequest
import com.careflux.backend.model.BackendSendMessageResponse
import com.careflux.backend.persistence.DurableIdempotencyEntry
import com.careflux.backend.persistence.FirestoreBackendPersistenceStore
import com.careflux.backend.professional.FirebaseAdminFirestore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class FirestoreBackendPersistenceStoreTest {

    @Before
    fun requireFirestoreEmulator() {
        assumeTrue(
            "FIRESTORE_EMULATOR_HOST must be set for Firestore integration tests.",
            !System.getenv("FIRESTORE_EMULATOR_HOST").isNullOrBlank()
        )
        FirebaseAdminFirestore.resetForTesting()
    }

    @Test
    fun completedIdempotency_isSharedAcrossStoreInstances() {
        val first = FirestoreBackendPersistenceStore()
        val second = FirestoreBackendPersistenceStore()
        val request = request()

        val claim = first.claimOrGet(request.clientTransactionId, request)
        assertTrue(claim is com.careflux.backend.persistence.IdempotencyClaimResult.Claimed)
        val slot = (claim as com.careflux.backend.persistence.IdempotencyClaimResult.Claimed).slot

        val response = BackendSendMessageResponse(
            success = true,
            providerMessageId = "SM" + UUID.randomUUID().toString().replace("-", ""),
            channel = "SMS",
            provider = "Twilio",
            status = "queued"
        )
        first.finalizeClaim(
            request.clientTransactionId,
            DurableIdempotencyEntry(
                clientTransactionId = request.clientTransactionId,
                requestGlobalId = request.globalId,
                branchId = request.branchId,
                originatingUserUid = request.originatingUserUid,
                recipientPhone = request.recipientPhone,
                messageContent = request.messageContent,
                channel = request.channel,
                response = response,
                recordedTimestamp = System.currentTimeMillis()
            ),
            slot
        )

        val replay = second.claimOrGet(request.clientTransactionId, request)
        assertTrue(replay is com.careflux.backend.persistence.IdempotencyClaimResult.Completed)
        assertEquals(response, (replay as com.careflux.backend.persistence.IdempotencyClaimResult.Completed).response)
    }

    @Test
    fun concurrentClaims_acrossInstances_allowOnlyOneOwner() {
        val stores = List(6) { FirestoreBackendPersistenceStore() }
        val request = request()
        val executor = Executors.newFixedThreadPool(stores.size)

        try {
            val futures = stores.map { store ->
                executor.submit<com.careflux.backend.persistence.IdempotencyClaimResult> {
                    store.claimOrGet(request.clientTransactionId, request)
                }
            }
            val results = futures.map { it.get() }
            assertEquals(1, results.count { it is com.careflux.backend.persistence.IdempotencyClaimResult.Claimed })
            assertEquals(stores.size - 1, results.count { it is com.careflux.backend.persistence.IdempotencyClaimResult.InFlight })
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun approvalRecipientOutboundAndAudit_roundTripAcrossInstances() {
        val first = FirestoreBackendPersistenceStore()
        val second = FirestoreBackendPersistenceStore()
        val request = request()

        val approval = BackendApprovalRecord(
            approvalId = "APPR_" + UUID.randomUUID(),
            messageGlobalId = request.globalId,
            messagePayloadHash = "HASH",
            branchId = request.branchId,
            organizationId = "ORG_TEST",
            approvedByPharmacistUid = request.originatingUserUid,
            approvedAtTimestamp = 1000L,
            approvalSignature = "SIG"
        )
        first.saveApproval(approval)
        assertEquals(approval, second.getApproval(request.globalId))

        val recipient = BackendRecipientRecord(
            id = "REC_" + UUID.randomUUID(),
            organizationId = "ORG_TEST",
            branchId = request.branchId,
            phoneNumber = request.recipientPhone,
            messagingPermitted = true
        )
        first.registerRecipient(recipient)
        assertTrue(second.isRecipientAuthorized("ORG_TEST", request.branchId, request.recipientPhone))
        first.registerRecipient(recipient.copy(messagingPermitted = false))
        assertFalse(second.isRecipientAuthorized("ORG_TEST", request.branchId, request.recipientPhone))

        val outbound = com.careflux.backend.model.BackendOutboundMessageRecord(
            globalId = request.globalId,
            clientTransactionId = request.clientTransactionId,
            organizationId = "ORG_TEST",
            branchId = request.branchId,
            originatingUserUid = request.originatingUserUid,
            recipientPhone = request.recipientPhone,
            channel = request.channel,
            providerMessageId = "SM" + UUID.randomUUID().toString().replace("-", ""),
            status = "queued",
            createdAt = 2000L
        )
        first.saveOutboundMessage(outbound)
        assertEquals(outbound, second.getMessageByProviderId(outbound.providerMessageId))
        assertEquals(outbound, second.getMessageByGlobalId(outbound.globalId))

        val audit = BackendAuditRecord(
            id = "AUDIT_" + UUID.randomUUID(),
            globalId = request.globalId,
            clientTransactionId = request.clientTransactionId,
            organizationId = "ORG_TEST",
            branchId = request.branchId,
            originatingUserUid = request.originatingUserUid,
            approvalPharmacistUid = request.originatingUserUid,
            approvalTimestamp = 1000L,
            recipientPhoneMasked = "+23****314",
            channel = request.channel,
            provider = "Twilio",
            providerMessageId = outbound.providerMessageId,
            outcome = "SUCCESS",
            errorCategory = null,
            timestamp = 3000L
        )
        first.recordAuditLog(audit)
        assertTrue(second.getAllAuditLogs().contains(audit))
    }

    private fun request() = BackendSendMessageRequest(
        globalId = "MSG_" + UUID.randomUUID(),
        clientTransactionId = "TX_" + UUID.randomUUID(),
        branchId = "BRANCH_TEST",
        originatingUserUid = "USER_TEST",
        recipientPhone = "+2348147578314",
        messageContent = "Test message",
        channel = "SMS"
    )
}
