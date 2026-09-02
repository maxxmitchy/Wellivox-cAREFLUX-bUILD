package com.careflux.backend

import com.careflux.backend.auth.AuthenticatedActor
import com.careflux.backend.auth.CarefluxServerAuthenticator
import com.careflux.backend.config.BackendServerConfig
import com.careflux.backend.model.BackendApprovalRecord
import com.careflux.backend.model.BackendDeliveryStatusResponse
import com.careflux.backend.model.BackendErrorCategory
import com.careflux.backend.model.BackendSendMessageRequest
import com.careflux.backend.model.BackendSendMessageResponse
import com.careflux.backend.persistence.DurableFileBackendPersistenceStore
import com.careflux.backend.provider.BackendMessagingProvider
import com.careflux.backend.provider.TwilioServerProvider
import com.careflux.backend.service.CarefluxRealTrustedMessagingBackend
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

class CarefluxBackendSecurityTest {

    private lateinit var tempStoreDir: File
    private lateinit var persistenceStore: DurableFileBackendPersistenceStore
    private lateinit var authenticator: CarefluxServerAuthenticator
    private lateinit var mockProvider: MockServerMessagingProvider
    private lateinit var backendService: CarefluxRealTrustedMessagingBackend

    private val validOrgId = "ORG_CAREFLUX_HQ"
    private val validBranchId = "BRANCH_LAGOS_CENTRAL"
    private val otherBranchId = "BRANCH_ABUJA_SOUTH"
    private val pharmacistUid = "USR_PHARMACIST_CHINEDU"
    private val validToken = "careflux_secure_jwt_token_pharma_12345"
    private val expiredToken = "careflux_expired_token_99999"
    private val revokedToken = "careflux_revoked_token_88888"

    class MockServerMessagingProvider : BackendMessagingProvider {
        val smsCalls = AtomicInteger(0)
        val whatsAppCalls = AtomicInteger(0)
        val lastSmsRequest = mutableListOf<BackendSendMessageRequest>()
        val lastWhatsAppRequest = mutableListOf<BackendSendMessageRequest>()

        var shouldSucceed: Boolean = true
        var nextErrorMessage: String? = null
        var nextErrorCode: String? = null

        override suspend fun sendSms(request: BackendSendMessageRequest): BackendSendMessageResponse {
            smsCalls.incrementAndGet()
            synchronized(lastSmsRequest) { lastSmsRequest.add(request) }
            return if (shouldSucceed) {
                BackendSendMessageResponse(
                    success = true,
                    providerMessageId = "SM" + UUID.randomUUID().toString().replace("-", "").take(32),
                    channel = "SMS",
                    provider = "Twilio",
                    status = "queued"
                )
            } else {
                BackendSendMessageResponse(
                    success = false,
                    error = nextErrorMessage ?: "Twilio send failure",
                    errorCode = nextErrorCode ?: "PROVIDER_ERROR",
                    errorCategory = BackendErrorCategory.TEMPORARY_PROVIDER_FAILURE,
                    isRetryable = true,
                    provider = "Twilio"
                )
            }
        }

        override suspend fun sendWhatsApp(request: BackendSendMessageRequest): BackendSendMessageResponse {
            whatsAppCalls.incrementAndGet()
            synchronized(lastWhatsAppRequest) { lastWhatsAppRequest.add(request) }
            return if (shouldSucceed) {
                BackendSendMessageResponse(
                    success = true,
                    providerMessageId = "MM" + UUID.randomUUID().toString().replace("-", "").take(32),
                    channel = "WHATSAPP",
                    provider = "Twilio",
                    status = "queued"
                )
            } else {
                BackendSendMessageResponse(
                    success = false,
                    error = nextErrorMessage ?: "Twilio WhatsApp failure",
                    errorCode = nextErrorCode ?: "PROVIDER_ERROR",
                    errorCategory = BackendErrorCategory.TEMPORARY_PROVIDER_FAILURE,
                    isRetryable = true,
                    provider = "Twilio"
                )
            }
        }

        override suspend fun queryDeliveryStatus(providerMessageId: String): BackendDeliveryStatusResponse {
            return BackendDeliveryStatusResponse(
                providerMessageId = providerMessageId,
                status = "DELIVERED",
                rawStatus = "delivered",
                isTerminal = true
            )
        }
    }

    @Before
    fun setUp() {
        tempStoreDir = File(System.getProperty("java.io.tmpdir"), "careflux_test_store_" + UUID.randomUUID().toString())
        tempStoreDir.mkdirs()
        persistenceStore = DurableFileBackendPersistenceStore(tempStoreDir)
        authenticator = CarefluxServerAuthenticator()
        mockProvider = MockServerMessagingProvider()

        // Register valid pharmacist session
        authenticator.registerSession(
            validToken,
            AuthenticatedActor(
                uid = pharmacistUid,
                organizationId = validOrgId,
                authorizedBranches = setOf(validBranchId),
                role = "Pharmacist"
            )
        )

        // Register expired session
        authenticator.registerSession(
            expiredToken,
            AuthenticatedActor(
                uid = "USR_EXPIRED",
                organizationId = validOrgId,
                authorizedBranches = setOf(validBranchId),
                role = "Pharmacist",
                tokenExpiryMs = System.currentTimeMillis() - 10000
            )
        )

        // Register revoked session
        authenticator.registerSession(
            revokedToken,
            AuthenticatedActor(
                uid = "USR_REVOKED",
                organizationId = validOrgId,
                authorizedBranches = setOf(validBranchId),
                role = "Pharmacist",
                isRevoked = true
            )
        )

        backendService = CarefluxRealTrustedMessagingBackend(
            authProvider = authenticator,
            persistenceStore = persistenceStore,
            messagingProvider = mockProvider
        )

        BackendServerConfig.setServerCredentials(
            accountSid = "AC_BACKEND_TRUSTED_TEST_SID",
            authToken = "AUTH_BACKEND_SECRET_TOKEN",
            smsNumber = "+15005550006",
            whatsappSender = "whatsapp:+14155238886"
        )
    }

    @After
    fun tearDown() {
        persistenceStore.clear()
        tempStoreDir.deleteRecursively()
        BackendServerConfig.resetForTesting()
    }

    private fun authorizeMessageApproval(globalId: String, branch: String = validBranchId) {
        persistenceStore.saveApproval(
            BackendApprovalRecord(
                approvalId = "APPR_" + UUID.randomUUID().toString(),
                messageGlobalId = globalId,
                branchId = branch,
                organizationId = validOrgId,
                approvedByPharmacistUid = pharmacistUid,
                approvedAtTimestamp = System.currentTimeMillis(),
                approvalSignature = "SIG_AUTH_HMAC_SHA256"
            )
        )
    }

    @Test
    fun testRequirementA_B_P_ServerConfigHoldsTwilioSecretsAndGeneratesBasicAuth() {
        assertTrue("Backend config must be configured", BackendServerConfig.isConfigured())
        assertEquals("AC_BACKEND_TRUSTED_TEST_SID", BackendServerConfig.ACCOUNT_SID)
        assertEquals("AUTH_BACKEND_SECRET_TOKEN", BackendServerConfig.AUTH_TOKEN)
        val basicAuth = BackendServerConfig.getBasicAuthHeader()
        assertTrue("Basic auth header must start with Basic ", basicAuth.startsWith("Basic "))
    }

    @Test
    fun testRequirementE_F_ValidActorSucceedsAndInvalidTokenFails() = runBlocking {
        val globalId = "MSG_001"
        authorizeMessageApproval(globalId)

        val req = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_001",
            branchId = validBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = "Your prescription is ready for pickup."
        )

        // Valid token
        val resSuccess = backendService.handleSendMessage(req, "Bearer $validToken")
        assertTrue("Valid token request must succeed", resSuccess.success)
        assertEquals(1, mockProvider.smsCalls.get())

        // Missing token
        val resMissing = backendService.handleSendMessage(req.copy(clientTransactionId = "TX_002"), null)
        assertFalse("Missing token must fail", resMissing.success)
        assertEquals("UNAUTHENTICATED", resMissing.errorCode)

        // Arbitrary syntactically non-empty token
        val resFake = backendService.handleSendMessage(req.copy(clientTransactionId = "TX_003"), "Bearer forged_random_jwt")
        assertFalse("Forged token must fail", resFake.success)
        assertEquals("UNAUTHENTICATED", resFake.errorCode)

        // Expired token
        val resExpired = backendService.handleSendMessage(req.copy(clientTransactionId = "TX_004"), "Bearer $expiredToken")
        assertFalse("Expired token must fail", resExpired.success)
        assertEquals("UNAUTHENTICATED", resExpired.errorCode)

        // Revoked token
        val resRevoked = backendService.handleSendMessage(req.copy(clientTransactionId = "TX_005"), "Bearer $revokedToken")
        assertFalse("Revoked token must fail", resRevoked.success)
        assertEquals("UNAUTHENTICATED", resRevoked.errorCode)
    }

    @Test
    fun testRequirementG_ForgedActorIdentityIsRejected() = runBlocking {
        val globalId = "MSG_002"
        authorizeMessageApproval(globalId)

        val req = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_010",
            branchId = validBranchId,
            originatingUserUid = "FORGED_IMPERSONATED_UID",
            recipientPhone = "+2348147578314",
            messageContent = "Important medical update."
        )

        val response = backendService.handleSendMessage(req, "Bearer $validToken")
        assertFalse("Impersonated originating user UID must be rejected", response.success)
        assertEquals("ACTOR_IDENTITY_MISMATCH", response.errorCode)
    }

    @Test
    fun testRequirementH_I_CrossBranchAndCrossOrgAccessRejected() = runBlocking {
        val globalId = "MSG_003"
        authorizeMessageApproval(globalId, branch = otherBranchId)

        // Actor belongs only to validBranchId, attempts otherBranchId
        val req = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_020",
            branchId = otherBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = "Cross-branch test."
        )

        val response = backendService.handleSendMessage(req, "Bearer $validToken")
        assertFalse("Access to unauthorized branch must be rejected", response.success)
        assertEquals("UNAUTHORIZED_BRANCH", response.errorCode)
    }

    @Test
    fun testRequirementJ_K_HumanApprovalMustBeAuthoritativeServerSide() = runBlocking {
        val unapprovedGlobalId = "MSG_UNAPPROVED_999"

        val req = BackendSendMessageRequest(
            globalId = unapprovedGlobalId,
            clientTransactionId = "TX_030",
            branchId = validBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = "Unapproved message content."
        )

        // Without authoritative approval in persistence store
        val response1 = backendService.handleSendMessage(req, "Bearer $validToken")
        assertFalse("Unapproved message must be rejected by backend", response1.success)
        assertEquals("HUMAN_APPROVAL_REQUIRED", response1.errorCode)

        // Now register valid server-side pharmacist approval
        authorizeMessageApproval(unapprovedGlobalId)

        val response2 = backendService.handleSendMessage(req.copy(clientTransactionId = "TX_031"), "Bearer $validToken")
        assertTrue("Approved message must be dispatched", response2.success)
    }

    @Test
    fun testRequirementL_M_DurableIdempotencyAndDuplicatePrevention() = runBlocking {
        val globalId = "MSG_IDEMP_001"
        authorizeMessageApproval(globalId)

        val req = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_IDEMP_123",
            branchId = validBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = "Prescription refill confirmation."
        )

        // 1st dispatch
        val res1 = backendService.handleSendMessage(req, "Bearer $validToken")
        assertTrue(res1.success)
        assertEquals(1, mockProvider.smsCalls.get())

        // 2nd identical dispatch (idempotent replay)
        val res2 = backendService.handleSendMessage(req, "Bearer $validToken")
        assertTrue(res2.success)
        assertEquals(res1.providerMessageId, res2.providerMessageId)
        assertEquals("Provider must NOT be invoked twice for identical replay", 1, mockProvider.smsCalls.get())

        // 3rd dispatch with conflicting payload on same clientTransactionId
        val conflictingReq = req.copy(messageContent = "Tampered message content!")
        val res3 = backendService.handleSendMessage(conflictingReq, "Bearer $validToken")
        assertFalse("Conflicting transaction reuse must be rejected", res3.success)
        assertEquals("DUPLICATE_TX_CONFLICT", res3.errorCode)
    }

    @Test
    fun testRequirementN_O_IdempotencyAndAuditSurviveBackendRestart() = runBlocking {
        val globalId = "MSG_SURVIVE_001"
        authorizeMessageApproval(globalId)

        val req = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_SURVIVE_777",
            branchId = validBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = "Durable persistence test."
        )

        val res1 = backendService.handleSendMessage(req, "Bearer $validToken")
        assertTrue(res1.success)
        assertEquals(1, mockProvider.smsCalls.get())

        // SIMULATE BACKEND PROCESS RESTART
        val newPersistenceStore = DurableFileBackendPersistenceStore(tempStoreDir)
        val newBackendService = CarefluxRealTrustedMessagingBackend(
            authProvider = authenticator,
            persistenceStore = newPersistenceStore,
            messagingProvider = mockProvider
        )

        // Re-execute after restart
        val res2 = newBackendService.handleSendMessage(req, "Bearer $validToken")
        assertTrue(res2.success)
        assertEquals(res1.providerMessageId, res2.providerMessageId)
        assertEquals("Provider must still NOT be called again after backend restart", 1, mockProvider.smsCalls.get())

        // Verify audit log survived restart
        val auditLogs = newPersistenceStore.getAllAuditLogs()
        assertTrue("Audit log must persist across restarts", auditLogs.isNotEmpty())
        val matchingLog = auditLogs.find { it.clientTransactionId == "TX_SURVIVE_777" }
        assertNotNull("Matching audit record must exist", matchingLog)
        assertEquals(pharmacistUid, matchingLog!!.originatingUserUid)
        assertEquals(validBranchId, matchingLog.branchId)
    }

    @Test
    fun testRequirementR_S_WhatsAppContentSidAndVariablesPreserved() = runBlocking {
        val globalId = "MSG_WA_001"
        authorizeMessageApproval(globalId)

        val variables = """{"1":"Chinedu","2":"Amoxicillin 500mg"}"""
        val req = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_WA_555",
            branchId = validBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = "Refill ready",
            channel = "WHATSAPP",
            templateContentSid = BackendServerConfig.TEMPLATE_REFILL_SID,
            templateVariablesJson = variables
        )

        val res = backendService.handleSendMessage(req, "Bearer $validToken")
        assertTrue(res.success)
        assertEquals(1, mockProvider.whatsAppCalls.get())

        val waReq = mockProvider.lastWhatsAppRequest.first()
        assertEquals(BackendServerConfig.TEMPLATE_REFILL_SID, waReq.templateContentSid)
        assertEquals(variables, waReq.templateVariablesJson)
    }

    @Test
    fun testRequirementT_DeliveryStatusQuerying() = runBlocking {
        val statusRes = backendService.handleQueryDeliveryStatus("SM1234567890", "Bearer $validToken")
        assertEquals("DELIVERED", statusRes.status)
        assertTrue(statusRes.isTerminal)

        // Unauthenticated status query
        val unauthStatus = backendService.handleQueryDeliveryStatus("SM1234567890", null)
        assertEquals("UNKNOWN", unauthStatus.status)
    }
}
