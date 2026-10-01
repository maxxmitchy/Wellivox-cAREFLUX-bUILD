package com.careflux.backend

import com.careflux.backend.auth.AuthenticatedActor
import com.careflux.backend.auth.CarefluxServerAuthenticator
import com.careflux.backend.auth.MessagePayloadHasher
import com.careflux.backend.model.BackendApprovalRecord
import com.careflux.backend.model.BackendAuditRecord
import com.careflux.backend.model.BackendRecipientRecord
import com.careflux.backend.model.BackendDeliveryStatusResponse
import com.careflux.backend.model.BackendSendMessageRequest
import com.careflux.backend.model.BackendSendMessageResponse
import com.careflux.backend.persistence.DurableIdempotencyEntry
import com.careflux.backend.provider.BackendMessagingProvider
import com.careflux.backend.service.CarefluxRealTrustedMessagingBackend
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
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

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
            provider = "MockProvider",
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
            provider = "MockProvider",
            providerMessageId = outbound.providerMessageId,
            outcome = "SUCCESS",
            errorCategory = null,
            timestamp = 3000L
        )
        first.recordAuditLog(audit)
        assertTrue(second.getAllAuditLogs().contains(audit))
    }


    @Test
    fun concurrentSends_acrossBackendInstances_dispatchProviderOnlyOnce() = runBlocking {
        val firstStore = FirestoreBackendPersistenceStore()
        val secondStore = FirestoreBackendPersistenceStore()
        val authenticator = CarefluxServerAuthenticator()
        val provider = CountingProvider()
        val token = "shared-firestore-test-token"
        val orgId = "ORG_SHARED_TEST"
        val branchId = "BRANCH_SHARED_TEST"
        val uid = "USER_SHARED_TEST"
        val globalId = "MSG_SHARED_" + UUID.randomUUID()
        val transactionId = "TX_SHARED_" + UUID.randomUUID()
        val message = "Shared Firestore concurrency test."

        authenticator.registerSession(
            token,
            AuthenticatedActor(
                uid = uid,
                organizationId = orgId,
                authorizedBranches = setOf(branchId),
                role = "Pharmacist"
            )
        )

        val hash = MessagePayloadHasher.computeCanonicalHash(
            messageGlobalId = globalId,
            branchId = branchId,
            organizationId = orgId,
            recipientPhone = "+2348147578314",
            channel = "SMS",
            messageContent = message
        )
        firstStore.saveApproval(
            BackendApprovalRecord(
                approvalId = "APPR_" + UUID.randomUUID(),
                messageGlobalId = globalId,
                messagePayloadHash = hash,
                branchId = branchId,
                organizationId = orgId,
                approvedByPharmacistUid = uid,
                approvedAtTimestamp = System.currentTimeMillis(),
                approvalSignature = "SIG"
            )
        )
        firstStore.registerRecipient(
            BackendRecipientRecord(
                id = "REC_" + UUID.randomUUID(),
                organizationId = orgId,
                branchId = branchId,
                phoneNumber = "+2348147578314",
                messagingPermitted = true
            )
        )

        val firstService = CarefluxRealTrustedMessagingBackend(authenticator, firstStore, provider)
        val secondService = CarefluxRealTrustedMessagingBackend(authenticator, secondStore, provider)
        val request = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = transactionId,
            branchId = branchId,
            originatingUserUid = uid,
            recipientPhone = "+2348147578314",
            messageContent = message
        )

        val results = (1..8).map { index ->
            async {
                if (index % 2 == 0) {
                    firstService.handleSendMessage(request, "Bearer $token")
                } else {
                    secondService.handleSendMessage(request, "Bearer $token")
                }
            }
        }.awaitAll()

        assertTrue(results.all { it.success })
        assertEquals(1, provider.invocations.get())
        assertEquals(1, results.map { it.providerMessageId }.distinct().size)
    }

    private class CountingProvider : BackendMessagingProvider {
        val invocations = AtomicInteger(0)

        override suspend fun sendSms(request: BackendSendMessageRequest): BackendSendMessageResponse {
            invocations.incrementAndGet()
            delay(75)
            return BackendSendMessageResponse(
                success = true,
                providerMessageId = "SM_SHARED_" + UUID.randomUUID(),
                channel = "SMS",
                provider = "MockProvider",
                status = "queued"
            )
        }

        override suspend fun sendWhatsApp(request: BackendSendMessageRequest): BackendSendMessageResponse =
            sendSms(request)

        override suspend fun queryDeliveryStatus(providerMessageId: String): BackendDeliveryStatusResponse =
            BackendDeliveryStatusResponse(
                providerMessageId = providerMessageId,
                status = "DELIVERED",
                isTerminal = true
            )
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
