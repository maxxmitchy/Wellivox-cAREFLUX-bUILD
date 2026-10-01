package com.careflux.backend

import com.careflux.backend.auth.AuthenticatedActor
import com.careflux.backend.auth.CarefluxServerAuthenticator
import com.careflux.backend.auth.MessagePayloadHasher
import com.careflux.backend.config.BackendServerConfig
import com.careflux.backend.model.BackendApprovalRecord
import com.careflux.backend.model.BackendDeliveryStatusResponse
import com.careflux.backend.model.BackendRecipientRecord
import com.careflux.backend.model.BackendSendMessageRequest
import com.careflux.backend.model.BackendSendMessageResponse
import com.careflux.backend.persistence.DurableFileBackendPersistenceStore
import com.careflux.backend.provider.BackendMessagingProvider
import com.careflux.backend.service.CarefluxRealTrustedMessagingBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class CarefluxConcurrencyIdempotencyTest {

    private lateinit var tempStoreDir: File
    private lateinit var persistenceStore: DurableFileBackendPersistenceStore
    private lateinit var authenticator: CarefluxServerAuthenticator
    private lateinit var mockProvider: DelayedMessagingProvider
    private lateinit var backendService: CarefluxRealTrustedMessagingBackend

    private val orgId = "ORG_CONCURRENCY"
    private val branchId = "BRANCH_LAGOS"
    private val pharmacistUid = "USR_CHINEDU"
    private val token = "careflux_token_concurrency"

    class DelayedMessagingProvider : BackendMessagingProvider {
        val providerInvocations = AtomicInteger(0)

        override suspend fun sendSms(request: BackendSendMessageRequest): BackendSendMessageResponse {
            providerInvocations.incrementAndGet()
            // Simulate 50ms network provider latency to expose race conditions
            kotlinx.coroutines.delay(50)
            return BackendSendMessageResponse(
                success = true,
                providerMessageId = "SM_CONC_" + UUID.randomUUID().toString().take(16),
                channel = "SMS",
                provider = "MockProvider",
                status = "queued"
            )
        }

        override suspend fun sendWhatsApp(request: BackendSendMessageRequest): BackendSendMessageResponse {
            providerInvocations.incrementAndGet()
            kotlinx.coroutines.delay(50)
            return BackendSendMessageResponse(
                success = true,
                providerMessageId = "MM_CONC_" + UUID.randomUUID().toString().take(16),
                channel = "WHATSAPP",
                provider = "MockProvider",
                status = "queued"
            )
        }

        override suspend fun queryDeliveryStatus(providerMessageId: String): BackendDeliveryStatusResponse {
            return BackendDeliveryStatusResponse(
                providerMessageId = providerMessageId,
                status = "DELIVERED",
                isTerminal = true
            )
        }
    }

    @Before
    fun setUp() {
        tempStoreDir = File(System.getProperty("java.io.tmpdir"), "careflux_concurrency_test_" + UUID.randomUUID().toString())
        tempStoreDir.mkdirs()
        persistenceStore = DurableFileBackendPersistenceStore(tempStoreDir)
        authenticator = CarefluxServerAuthenticator()
        mockProvider = DelayedMessagingProvider()

        // Register default authorized recipient
        persistenceStore.registerRecipient(
            BackendRecipientRecord(
                id = "REC_CONCURRENCY_01",
                organizationId = orgId,
                branchId = branchId,
                phoneNumber = "+2348147578314",
                patientName = "Concurrent Patient",
                messagingPermitted = true
            )
        )

        authenticator.registerSession(
            token,
            AuthenticatedActor(
                uid = pharmacistUid,
                organizationId = orgId,
                authorizedBranches = setOf(branchId),
                role = "Pharmacist"
            )
        )

        backendService = CarefluxRealTrustedMessagingBackend(
            authProvider = authenticator,
            persistenceStore = persistenceStore,
            messagingProvider = mockProvider
        )

        BackendServerConfig.setServerCredentials(
            accountSid = "AC_CONCURRENCY_TEST",
            authToken = "AUTH_CONCURRENCY_TEST"
        )
    }

    @After
    fun tearDown() {
        persistenceStore.clear()
        tempStoreDir.deleteRecursively()
        BackendServerConfig.resetForTesting()
    }

    @Test
    fun testTwentyConcurrentRequests_OnlyOneProviderDispatch() = runBlocking {
        val globalId = "MSG_CONCURRENCY_20"
        val msgContent = "Concurrency burst test message."
        val hash = MessagePayloadHasher.computeCanonicalHash(
            messageGlobalId = globalId,
            branchId = branchId,
            organizationId = orgId,
            recipientPhone = "+2348147578314",
            channel = "SMS",
            messageContent = msgContent
        )
        persistenceStore.saveApproval(
            BackendApprovalRecord(
                approvalId = "APPR_CONC_01",
                messageGlobalId = globalId,
                messagePayloadHash = hash,
                branchId = branchId,
                organizationId = orgId,
                approvedByPharmacistUid = pharmacistUid,
                approvedAtTimestamp = System.currentTimeMillis(),
                approvalSignature = "SIG_CONCURRENCY"
            )
        )

        val txId = "TX_CONCURRENCY_BURST_001"
        val request = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = txId,
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = "Concurrency burst test message."
        )

        val concurrencyCount = 25
        val deferredResponses = (1..concurrencyCount).map {
            async(Dispatchers.Default) {
                backendService.handleSendMessage(request, "Bearer $token")
            }
        }

        val results = deferredResponses.awaitAll()

        // Verify all 25 requests succeeded
        assertEquals(concurrencyCount, results.size)
        assertTrue(results.all { it.success })

        // Verify ALL 25 returned the EXACT SAME providerMessageId
        val firstMessageId = results.first().providerMessageId
        assertNotNull(firstMessageId)
        assertTrue(results.all { it.providerMessageId == firstMessageId })

        // CRITICAL: Verify the provider was invoked EXACTLY ONCE
        assertEquals("Provider must be invoked exactly once across concurrent burst", 1, mockProvider.providerInvocations.get())

        // Verify exactly one idempotency record stored
        val storedRecord = persistenceStore.getIdempotencyRecord(txId)
        assertNotNull("Idempotency entry must exist in persistence store", storedRecord)
        assertEquals(firstMessageId, storedRecord?.response?.providerMessageId)
    }
}
