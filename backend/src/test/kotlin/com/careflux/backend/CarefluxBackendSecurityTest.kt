package com.careflux.backend

import com.careflux.backend.auth.AuthenticatedActor
import com.careflux.backend.auth.CarefluxServerAuthenticator
import com.careflux.backend.auth.JwtCryptographicVerifier
import com.careflux.backend.auth.MessagePayloadHasher
import com.careflux.backend.config.BackendServerConfig
import com.careflux.backend.model.BackendApprovalRecord
import com.careflux.backend.model.BackendApprovalRequest
import com.careflux.backend.model.BackendDeliveryStatusResponse
import com.careflux.backend.model.BackendErrorCategory
import com.careflux.backend.model.BackendRecipientRecord
import com.careflux.backend.model.BackendSendMessageRequest
import com.careflux.backend.model.BackendSendMessageResponse
import com.careflux.backend.model.BackendUserRecord
import com.careflux.backend.persistence.DurableFileBackendPersistenceStore
import com.careflux.backend.provider.BackendMessagingProvider
import com.careflux.backend.service.CarefluxRealTrustedMessagingBackend
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class CarefluxBackendSecurityTest {

    private lateinit var tempStoreDir: File
    private lateinit var persistenceStore: DurableFileBackendPersistenceStore
    private lateinit var authenticator: CarefluxServerAuthenticator
    private lateinit var mockProvider: MockServerMessagingProvider
    private lateinit var backendService: CarefluxRealTrustedMessagingBackend

    private val validOrgId = "ORG_CAREFLUX_HQ"
    private val otherOrgId = "ORG_RIVAL_HEALTH"
    private val validBranchId = "BRANCH_LAGOS_CENTRAL"
    private val otherBranchId = "BRANCH_ABUJA_SOUTH"
    private val pharmacistUid = "USR_PHARMACIST_CHINEDU"
    private val techUid = "USR_TECH_KOLA"
    private val validToken = "careflux_secure_jwt_token_pharma_12345"
    private val expiredToken = "careflux_expired_token_99999"
    private val revokedToken = "careflux_revoked_token_88888"

    class MockServerMessagingProvider : BackendMessagingProvider {
        val smsCalls = AtomicInteger(0)
        val whatsAppCalls = AtomicInteger(0)
        val deliveryStatusCalls = AtomicInteger(0)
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
            deliveryStatusCalls.incrementAndGet()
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

        // Register default authorized recipient for tests
        persistenceStore.registerRecipient(
            BackendRecipientRecord(
                id = "REC_DEFAULT_CHINEDU",
                organizationId = validOrgId,
                branchId = validBranchId,
                phoneNumber = "+2348147578314",
                patientName = "Chinedu Test",
                messagingPermitted = true
            )
        )

        // Register valid pharmacist session and user directory profile
        authenticator.registerSession(
            validToken,
            AuthenticatedActor(
                uid = pharmacistUid,
                organizationId = validOrgId,
                authorizedBranches = setOf(validBranchId),
                role = "Pharmacist"
            )
        )

        // Register technician (non-pharmacist)
        authenticator.tenantDirectory.registerUser(
            BackendUserRecord(
                uid = techUid,
                email = "tech@careflux.app",
                organizationId = validOrgId,
                authorizedBranches = setOf(validBranchId),
                role = "PharmacyTech",
                isActive = true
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
            whatsappSender = "whatsapp:+14155238886",
            jwtSecret = "careflux_test_secret_key_32_bytes_len!"
        )
    }

    @After
    fun tearDown() {
        persistenceStore.clear()
        tempStoreDir.deleteRecursively()
        BackendServerConfig.resetForTesting()
    }

    private fun authorizeMessageApproval(
        globalId: String,
        branch: String = validBranchId,
        recipientPhone: String = "+2348147578314",
        messageContent: String = "Your prescription is ready for pickup.",
        channel: String = "SMS",
        messageType: String = "General",
        templateContentSid: String? = null,
        templateVariablesJson: String? = null,
        forceOverrideQuietHours: Boolean = false
    ) {
        val hash = MessagePayloadHasher.computeCanonicalHash(
            messageGlobalId = globalId,
            branchId = branch,
            organizationId = validOrgId,
            recipientPhone = recipientPhone,
            channel = channel,
            messageType = messageType,
            messageContent = messageContent,
            templateContentSid = templateContentSid,
            templateVariablesJson = templateVariablesJson,
            forceOverrideQuietHours = forceOverrideQuietHours
        )

        persistenceStore.saveApproval(
            BackendApprovalRecord(
                approvalId = "APPR_" + UUID.randomUUID().toString(),
                messageGlobalId = globalId,
                messagePayloadHash = hash,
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
        val msgText = "Your prescription is ready for pickup."
        authorizeMessageApproval(globalId, messageContent = msgText)

        val req = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_001",
            branchId = validBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = msgText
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
    fun testCryptographicJwtVerification() = runBlocking {
        val globalId = "MSG_JWT_001"
        val msgText = "JWT cryptographic auth test."
        authorizeMessageApproval(globalId, messageContent = msgText)

        val secret = "careflux_test_secret_key_32_bytes_len!"
        val validJwt = JwtCryptographicVerifier.generateToken(
            uid = pharmacistUid,
            email = "chinedu@careflux.app",
            expiresInSeconds = 3600,
            secret = secret
        )

        val req = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_JWT_01",
            branchId = validBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = msgText
        )

        val res = backendService.handleSendMessage(req, "Bearer $validJwt")
        assertTrue("Cryptographically signed JWT must be accepted", res.success)

        // Tampered signature JWT
        val tamperedJwt = validJwt.dropLast(5) + "abcde"
        val resTampered = backendService.handleSendMessage(req.copy(clientTransactionId = "TX_JWT_02"), "Bearer $tamperedJwt")
        assertFalse("Tampered signature JWT must be rejected", resTampered.success)
        assertEquals("UNAUTHENTICATED", resTampered.errorCode)

        // JWT signed with wrong secret key
        val forgedJwt = JwtCryptographicVerifier.generateToken(
            uid = pharmacistUid,
            email = "chinedu@careflux.app",
            expiresInSeconds = 3600,
            secret = "wrong_attacker_secret_key_12345678"
        )
        val resForged = backendService.handleSendMessage(req.copy(clientTransactionId = "TX_JWT_03"), "Bearer $forgedJwt")
        assertFalse("Forged signature JWT must be rejected", resForged.success)
        assertEquals("UNAUTHENTICATED", resForged.errorCode)
    }

    @Test
    fun testJwtVerificationHardening_RejectsAlgorithmNoneAndUnsupported() {
        val verifier = JwtCryptographicVerifier(
            secretKeyProvider = { "careflux_test_secret_key_32_bytes_len!" }
        )

        // alg = "none"
        val headerNone = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"alg":"none","typ":"JWT"}""".toByteArray())
        val payload = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"sub":"USR_001","iss":"careflux-auth","exp":${(System.currentTimeMillis() / 1000) + 3600}}""".toByteArray())
        val tokenNone = "$headerNone.$payload."
        assertNull("alg none must be rejected", verifier.verifyToken(tokenNone))

        // alg = "RS256"
        val headerRS = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"alg":"RS256","typ":"JWT"}""".toByteArray())
        val tokenRS = "$headerRS.$payload.dummySignature"
        assertNull("alg RS256 must be rejected by HMAC verifier", verifier.verifyToken(tokenRS))
    }

    @Test
    fun testJwtVerificationHardening_RejectsMismatchedIssuerOrMissingClaims() {
        val secret = "careflux_test_secret_key_32_bytes_len!"
        val verifier = JwtCryptographicVerifier(
            secretKeyProvider = { secret },
            expectedIssuer = "careflux-auth"
        )

        // Wrong issuer
        val wrongIssuerToken = JwtCryptographicVerifier.generateToken(
            uid = "USR_001",
            issuer = "untrusted-issuer",
            secret = secret
        )
        assertNull("Wrong issuer must be rejected", verifier.verifyToken(wrongIssuerToken))

        // Expired token
        val expiredTokenStr = JwtCryptographicVerifier.generateToken(
            uid = "USR_001",
            expiresInSeconds = -100,
            secret = secret
        )
        assertNull("Expired token must be rejected", verifier.verifyToken(expiredTokenStr))
    }

    @Test
    fun testProductionJwtSecretHardening_FailsOnDefaultSecretOrMissing() {
        BackendServerConfig.setEnvironmentForTesting("production")

        // 1. Missing / default secret in production -> Must throw IllegalStateException
        BackendServerConfig.setServerCredentials(
            jwtSecret = BackendServerConfig.DEFAULT_DEV_JWT_SECRET
        )
        assertThrows(IllegalStateException::class.java) {
            BackendServerConfig.JWT_SECRET_KEY
        }

        // 2. Short secret in production -> Must throw
        BackendServerConfig.setServerCredentials(jwtSecret = "short_secret_123")
        assertThrows(IllegalStateException::class.java) {
            BackendServerConfig.JWT_SECRET_KEY
        }

        // 3. Valid production secret >= 32 chars -> Must succeed
        val secureProdSecret = "production_secure_secret_key_exceeding_32_chars_now!"
        BackendServerConfig.setServerCredentials(jwtSecret = secureProdSecret)
        assertEquals(secureProdSecret, BackendServerConfig.JWT_SECRET_KEY)
    }

    @Test
    fun testRequirementG_ForgedActorIdentityIsRejected() = runBlocking {
        val globalId = "MSG_002"
        val msgText = "Important medical update."
        authorizeMessageApproval(globalId, messageContent = msgText)

        val req = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_010",
            branchId = validBranchId,
            originatingUserUid = "FORGED_IMPERSONATED_UID",
            recipientPhone = "+2348147578314",
            messageContent = msgText
        )

        val response = backendService.handleSendMessage(req, "Bearer $validToken")
        assertFalse("Impersonated originating user UID must be rejected", response.success)
        assertEquals("ACTOR_IDENTITY_MISMATCH", response.errorCode)
        assertEquals(0, mockProvider.smsCalls.get())
    }

    @Test
    fun testRequirementH_I_CrossBranchAndCrossOrgAccessRejected() = runBlocking {
        val globalId = "MSG_003"
        val msgText = "Cross-branch test."
        authorizeMessageApproval(globalId, branch = otherBranchId, messageContent = msgText)

        val req = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_020",
            branchId = otherBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = msgText
        )

        val response = backendService.handleSendMessage(req, "Bearer $validToken")
        assertFalse("Access to unauthorized branch must be rejected", response.success)
        assertEquals("UNAUTHORIZED_BRANCH", response.errorCode)
        assertEquals(0, mockProvider.smsCalls.get())
    }

    @Test
    fun testHumanApprovalMustBeAuthoritativeServerSide() = runBlocking {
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
        assertEquals(0, mockProvider.smsCalls.get())

        // Authoritatively approve via handleCreateApproval endpoint
        val apprvReq = BackendApprovalRequest(
            messageGlobalId = unapprovedGlobalId,
            branchId = validBranchId,
            recipientPhone = "+2348147578314",
            messageContent = "Unapproved message content.",
            notes = "Checked prescription and approved dosage"
        )
        val apprvRes = backendService.handleCreateApproval(apprvReq, "Bearer $validToken")
        assertTrue("Pharmacist approval must succeed", apprvRes.success)
        assertNotNull(apprvRes.approvalId)

        val response2 = backendService.handleSendMessage(req.copy(clientTransactionId = "TX_031"), "Bearer $validToken")
        assertTrue("Approved message must be dispatched", response2.success)
        assertEquals(1, mockProvider.smsCalls.get())
    }

    @Test
    fun testApprovalCryptographicPayloadHashBinding_RejectsModifiedPayload() = runBlocking {
        val globalId = "MSG_BINDING_001"
        val originalContent = "Take 1 tablet of Paracetamol 500mg daily."
        val modifiedContent = "Take 10 tablets of Paracetamol 500mg daily." // Tampered dosage!

        // Pharmacist approves originalContent
        val apprvReq = BackendApprovalRequest(
            messageGlobalId = globalId,
            branchId = validBranchId,
            recipientPhone = "+2348147578314",
            messageContent = originalContent,
            notes = "Approved standard dosage"
        )
        val apprvRes = backendService.handleCreateApproval(apprvReq, "Bearer $validToken")
        assertTrue(apprvRes.success)

        val initialSmsCalls = mockProvider.smsCalls.get()

        // 1. Attempt dispatch with modified content -> Rejected!
        val tamperedReq = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_TAMPERED_01",
            branchId = validBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = modifiedContent
        )
        val tamperedRes = backendService.handleSendMessage(tamperedReq, "Bearer $validToken")
        assertFalse("Tampered message content must be rejected on approval hash mismatch", tamperedRes.success)
        assertEquals("APPROVAL_PAYLOAD_MISMATCH", tamperedRes.errorCode)
        assertEquals("Provider must NOT be called for mismatched payload", initialSmsCalls, mockProvider.smsCalls.get())

        // 2. Attempt dispatch with modified recipient phone -> Rejected!
        persistenceStore.registerRecipient(
            BackendRecipientRecord(
                id = "REC_OTHER",
                organizationId = validOrgId,
                branchId = validBranchId,
                phoneNumber = "+2348122223333",
                patientName = "Other Patient",
                messagingPermitted = true
            )
        )
        val alteredRecipientReq = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_TAMPERED_02",
            branchId = validBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348122223333",
            messageContent = originalContent
        )
        val alteredRecipientRes = backendService.handleSendMessage(alteredRecipientReq, "Bearer $validToken")
        assertFalse("Altered recipient must be rejected on approval hash mismatch", alteredRecipientRes.success)
        assertEquals("APPROVAL_PAYLOAD_MISMATCH", alteredRecipientRes.errorCode)
        assertEquals("Provider must NOT be called for mismatched recipient", initialSmsCalls, mockProvider.smsCalls.get())

        // 3. Dispatch with exact approved content -> Succeeds!
        val exactReq = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_EXACT_01",
            branchId = validBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = originalContent
        )
        val exactRes = backendService.handleSendMessage(exactReq, "Bearer $validToken")
        assertTrue("Exact approved message must succeed", exactRes.success)
        assertEquals(initialSmsCalls + 1, mockProvider.smsCalls.get())
    }

    @Test
    fun testNonPharmacistCannotApproveMessage() = runBlocking {
        val techToken = JwtCryptographicVerifier.generateToken(
            uid = techUid,
            secret = BackendServerConfig.JWT_SECRET_KEY
        )

        val apprvReq = BackendApprovalRequest(
            messageGlobalId = "MSG_TECH_001",
            branchId = validBranchId
        )

        val apprvRes = backendService.handleCreateApproval(apprvReq, "Bearer $techToken")
        assertFalse("Non-pharmacist role must be forbidden from creating approval", apprvRes.success)
        assertEquals("UNAUTHORIZED_ROLE", apprvRes.errorCode)
    }

    @Test
    fun testFailClosedRecipientAuthorization() = runBlocking {
        // Clear all recipients to test empty registry
        val emptyDir = File(tempStoreDir, "empty_recipients_test_" + UUID.randomUUID().toString())
        emptyDir.mkdirs()
        val emptyStore = DurableFileBackendPersistenceStore(emptyDir)
        val freshBackend = CarefluxRealTrustedMessagingBackend(
            authProvider = authenticator,
            persistenceStore = emptyStore,
            messagingProvider = mockProvider
        )

        val globalId = "MSG_FAIL_CLOSED_REC"
        val msgText = "Fail-closed recipient test."

        // Pre-approve message in empty store
        val hash = MessagePayloadHasher.computeCanonicalHash(
            messageGlobalId = globalId,
            branchId = validBranchId,
            organizationId = validOrgId,
            recipientPhone = "+2348147578314",
            channel = "SMS",
            messageContent = msgText
        )
        emptyStore.saveApproval(
            BackendApprovalRecord(
                approvalId = "APPR_REC_01",
                messageGlobalId = globalId,
                messagePayloadHash = hash,
                branchId = validBranchId,
                organizationId = validOrgId,
                approvedByPharmacistUid = pharmacistUid,
                approvedAtTimestamp = System.currentTimeMillis(),
                approvalSignature = "SIG_AUTH"
            )
        )

        val initialSmsCalls = mockProvider.smsCalls.get()

        // 1. Send with EMPTY registry -> FAIL-CLOSED (must be rejected!)
        val req1 = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_FAIL_CLOSED_01",
            branchId = validBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = msgText
        )
        val res1 = freshBackend.handleSendMessage(req1, "Bearer $validToken")
        assertFalse("Empty recipient registry MUST fail closed", res1.success)
        assertEquals("UNAUTHORIZED_RECIPIENT", res1.errorCode)
        assertEquals("Provider must NOT be called on empty recipient registry", initialSmsCalls, mockProvider.smsCalls.get())

        // 2. Register recipient for DIFFERENT organization -> Must fail closed
        emptyStore.registerRecipient(
            BackendRecipientRecord(
                id = "REC_RIVAL",
                organizationId = otherOrgId,
                branchId = validBranchId,
                phoneNumber = "+2348147578314",
                patientName = "Rival Org Patient",
                messagingPermitted = true
            )
        )
        val res2 = freshBackend.handleSendMessage(req1.copy(clientTransactionId = "TX_FAIL_CLOSED_02"), "Bearer $validToken")
        assertFalse("Cross-org recipient MUST fail closed", res2.success)
        assertEquals("UNAUTHORIZED_RECIPIENT", res2.errorCode)
        assertEquals("Provider must NOT be called for cross-org recipient", initialSmsCalls, mockProvider.smsCalls.get())

        // 3. Register recipient for DIFFERENT branch in same org -> Must fail closed
        emptyStore.registerRecipient(
            BackendRecipientRecord(
                id = "REC_OTHER_BRANCH",
                organizationId = validOrgId,
                branchId = otherBranchId,
                phoneNumber = "+2348147578314",
                patientName = "Other Branch Patient",
                messagingPermitted = true
            )
        )
        val res3 = freshBackend.handleSendMessage(req1.copy(clientTransactionId = "TX_FAIL_CLOSED_03"), "Bearer $validToken")
        assertFalse("Cross-branch recipient MUST fail closed", res3.success)
        assertEquals("UNAUTHORIZED_RECIPIENT", res3.errorCode)
        assertEquals("Provider must NOT be called for cross-branch recipient", initialSmsCalls, mockProvider.smsCalls.get())

        // 4. Register recipient with messagingPermitted = false (opted out) -> Must fail closed
        emptyStore.registerRecipient(
            BackendRecipientRecord(
                id = "REC_OPT_OUT",
                organizationId = validOrgId,
                branchId = validBranchId,
                phoneNumber = "+2348147578314",
                patientName = "Opted Out Patient",
                messagingPermitted = false
            )
        )
        val res4 = freshBackend.handleSendMessage(req1.copy(clientTransactionId = "TX_FAIL_CLOSED_04"), "Bearer $validToken")
        assertFalse("Opted-out recipient MUST fail closed", res4.success)
        assertEquals("UNAUTHORIZED_RECIPIENT", res4.errorCode)
        assertEquals("Provider must NOT be called for opted-out recipient", initialSmsCalls, mockProvider.smsCalls.get())

        // 5. Register authorized recipient -> Succeeds!
        emptyStore.registerRecipient(
            BackendRecipientRecord(
                id = "REC_VALID",
                organizationId = validOrgId,
                branchId = validBranchId,
                phoneNumber = "+2348147578314",
                patientName = "Valid Patient",
                messagingPermitted = true
            )
        )
        val res5 = freshBackend.handleSendMessage(req1.copy(clientTransactionId = "TX_FAIL_CLOSED_05"), "Bearer $validToken")
        assertTrue("Permitted recipient with exact tenant/branch match must succeed", res5.success)
        assertEquals(initialSmsCalls + 1, mockProvider.smsCalls.get())
    }

    @Test
    fun testFailClosedDeliveryStatusAuthorization() = runBlocking {
        val initialStatusCalls = mockProvider.deliveryStatusCalls.get()

        // 1. Unknown providerMessageId queried -> FAIL CLOSED (zero provider calls!)
        val unknownId = "SM_UNKNOWN_NEVER_SAVED_123"
        val statusResUnknown = backendService.handleQueryDeliveryStatus(unknownId, "Bearer $validToken")
        assertEquals("NOT_FOUND", statusResUnknown.status)
        assertEquals("MESSAGE_NOT_FOUND", statusResUnknown.errorCode)
        assertEquals("Provider must NOT be invoked for unknown message ID", initialStatusCalls, mockProvider.deliveryStatusCalls.get())

        // Dispatch a real message to populate persistence store
        val globalId = "MSG_STATUS_AUTH_01"
        val msgText = "Delivery status authorization test."
        authorizeMessageApproval(globalId, messageContent = msgText)

        val sendReq = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_STATUS_01",
            branchId = validBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = msgText
        )

        val sendRes = backendService.handleSendMessage(sendReq, "Bearer $validToken")
        assertTrue(sendRes.success)
        val providerMessageId = sendRes.providerMessageId!!

        // 2. Cross-tenant user queries status -> FAIL CLOSED (zero provider calls!)
        val rivalPharmacistUid = "USR_RIVAL_PHARMA"
        authenticator.tenantDirectory.registerUser(
            BackendUserRecord(
                uid = rivalPharmacistUid,
                email = "rival@health.com",
                organizationId = otherOrgId,
                authorizedBranches = setOf("BRANCH_RIVAL_01"),
                role = "Pharmacist"
            )
        )
        val rivalToken = JwtCryptographicVerifier.generateToken(
            uid = rivalPharmacistUid,
            secret = BackendServerConfig.JWT_SECRET_KEY
        )

        val statusResRival = backendService.handleQueryDeliveryStatus(providerMessageId, "Bearer $rivalToken")
        assertEquals("UNAUTHORIZED", statusResRival.status)
        assertEquals("UNAUTHORIZED_MESSAGE_ACCESS", statusResRival.errorCode)
        assertEquals("Provider must NOT be invoked for cross-tenant query", initialStatusCalls, mockProvider.deliveryStatusCalls.get())

        // 3. Authorized user in same tenant and branch -> SUCCESS (provider queried!)
        val statusResAuthorized = backendService.handleQueryDeliveryStatus(providerMessageId, "Bearer $validToken")
        assertEquals("DELIVERED", statusResAuthorized.status)
        assertEquals("Provider must be invoked for authorized query", initialStatusCalls + 1, mockProvider.deliveryStatusCalls.get())
    }

    @Test
    fun testRequirementL_M_DurableIdempotencyAndDuplicatePrevention() = runBlocking {
        val globalId = "MSG_IDEMP_001"
        val msgText = "Prescription refill confirmation."
        authorizeMessageApproval(globalId, messageContent = msgText)

        val req = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_IDEMP_123",
            branchId = validBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = msgText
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
        val globalId2 = "MSG_IDEMP_002"
        val conflictingText = "Tampered message content!"
        authorizeMessageApproval(globalId2, messageContent = conflictingText)
        val conflictingReq = req.copy(globalId = globalId2, messageContent = conflictingText)
        val res3 = backendService.handleSendMessage(conflictingReq, "Bearer $validToken")
        assertFalse("Conflicting transaction reuse must be rejected", res3.success)
        assertEquals("DUPLICATE_TX_CONFLICT", res3.errorCode)
    }

    @Test
    fun testRequirementN_O_IdempotencyAndAuditSurviveBackendRestart() = runBlocking {
        val globalId = "MSG_SURVIVE_001"
        val msgText = "Durable persistence test."
        authorizeMessageApproval(globalId, messageContent = msgText)

        val req = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_SURVIVE_777",
            branchId = validBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = msgText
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
        val variables = """{"1":"Chinedu","2":"Amoxicillin 500mg"}"""
        val msgText = "Refill ready"
        authorizeMessageApproval(
            globalId = globalId,
            channel = "WHATSAPP",
            templateContentSid = BackendServerConfig.TEMPLATE_REFILL_SID,
            templateVariablesJson = variables,
            messageContent = msgText
        )

        val req = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_WA_555",
            branchId = validBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = msgText,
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
    fun testJwtMandatorySubClaimEnforced_RejectsUidOnlyAndEmptySub() {
        val verifier = JwtCryptographicVerifier(
            secretKeyProvider = { "careflux_test_secret_key_32_bytes_len!" },
            expectedIssuer = "careflux-auth"
        )
        val exp = (System.currentTimeMillis() / 1000) + 3600
        val header = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"alg":"HS256","typ":"JWT"}""".toByteArray())

        // Token with "uid" but NO "sub"
        val payloadWithUidOnly = Base64.getUrlEncoder().withoutPadding().encodeToString(
            """{"uid":"USR_UID_ONLY","iss":"careflux-auth","exp":$exp}""".toByteArray()
        )
        val sigUidBytes = JwtCryptographicVerifier.signHmacSha256(
            "$header.$payloadWithUidOnly",
            "careflux_test_secret_key_32_bytes_len!"
        )
        val signatureUid = Base64.getUrlEncoder().withoutPadding().encodeToString(sigUidBytes)
        val tokenUidOnly = "$header.$payloadWithUidOnly.$signatureUid"
        assertNull("JWT with only 'uid' and no 'sub' MUST be rejected", verifier.verifyToken(tokenUidOnly))

        // Token with empty "sub"
        val payloadEmptySub = Base64.getUrlEncoder().withoutPadding().encodeToString(
            """{"sub":"","iss":"careflux-auth","exp":$exp}""".toByteArray()
        )
        val sigEmptyBytes = JwtCryptographicVerifier.signHmacSha256(
            "$header.$payloadEmptySub",
            "careflux_test_secret_key_32_bytes_len!"
        )
        val signatureEmpty = Base64.getUrlEncoder().withoutPadding().encodeToString(sigEmptyBytes)
        val tokenEmptySub = "$header.$payloadEmptySub.$signatureEmpty"
        assertNull("JWT with empty 'sub' MUST be rejected", verifier.verifyToken(tokenEmptySub))
    }

    @Test
    fun testCanonicalHasher_LengthPrefixedEncoding_PreventsDelimiterCollision() {
        // Test that delimiter characters or embedded equal signs cannot produce collisions
        val hash1 = MessagePayloadHasher.computeCanonicalHash(
            messageGlobalId = "MSG_1\nbranchId=10:BRANCH_2",
            branchId = "BRANCH_1",
            organizationId = validOrgId,
            recipientPhone = "+2348147578314",
            channel = "SMS",
            messageContent = "hello"
        )

        val hash2 = MessagePayloadHasher.computeCanonicalHash(
            messageGlobalId = "MSG_1",
            branchId = "BRANCH_2",
            organizationId = validOrgId,
            recipientPhone = "+2348147578314",
            channel = "SMS",
            messageContent = "hello"
        )

        assertNotEquals("Length-prefixed encoding must prevent collision on delimiter characters", hash1, hash2)
    }

    @Test
    fun testApprovalWithBlankHash_FailsClosed() = runBlocking {
        val globalId = "MSG_BLANK_HASH_01"
        val msgText = "Message with blank approval hash record."

        persistenceStore.saveApproval(
            BackendApprovalRecord(
                approvalId = "APPR_BLANK_01",
                messageGlobalId = globalId,
                messagePayloadHash = "", // Blank hash!
                branchId = validBranchId,
                organizationId = validOrgId,
                approvedByPharmacistUid = pharmacistUid,
                approvedAtTimestamp = System.currentTimeMillis(),
                approvalSignature = "SIG_AUTH"
            )
        )

        val initialSmsCalls = mockProvider.smsCalls.get()

        val req = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_BLANK_HASH_01",
            branchId = validBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = msgText
        )

        val res = backendService.handleSendMessage(req, "Bearer $validToken")
        assertFalse("Approval with blank hash MUST fail closed", res.success)
        assertEquals("APPROVAL_PAYLOAD_MISMATCH", res.errorCode)
        assertEquals("Provider must NOT be invoked when approval hash is blank", initialSmsCalls, mockProvider.smsCalls.get())
    }

    @Test
    fun testClientSuppliedApprovalHashIgnored_ServerComputesCanonicalHash() = runBlocking {
        val globalId = "MSG_SERVER_AUTH_HASH"
        val realContent = "Prescription verified by pharmacist."
        val fakeClientHash = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

        val apprvReq = BackendApprovalRequest(
            messageGlobalId = globalId,
            branchId = validBranchId,
            recipientPhone = "+2348147578314",
            messageContent = realContent,
            messagePayloadHash = fakeClientHash, // Client attempts to pass arbitrary hash
            notes = "Client hash attempt"
        )

        val apprvRes = backendService.handleCreateApproval(apprvReq, "Bearer $validToken")
        assertTrue(apprvRes.success)

        val savedApproval = persistenceStore.getApproval(globalId)
        assertNotNull(savedApproval)
        assertNotEquals("Server must NOT store client-supplied hash", fakeClientHash, savedApproval!!.messagePayloadHash)

        val expectedHash = MessagePayloadHasher.computeCanonicalHash(
            messageGlobalId = globalId,
            branchId = validBranchId,
            organizationId = validOrgId,
            recipientPhone = "+2348147578314",
            channel = "SMS",
            messageContent = realContent
        )
        assertEquals("Server must authoritatively compute canonical payload hash", expectedHash, savedApproval.messagePayloadHash)
    }

    @Test
    fun testAllPayloadFieldsCryptographicallyBound_RejectsAnyDiscrepancy() = runBlocking {
        val globalId = "MSG_FIELD_DISCREPANCY"
        val basePhone = "+2348147578314"
        val baseContent = "Medication dosage instructions."
        val baseSid = "HX1234567890abcdef"
        val baseVars = """{"name":"John"}"""

        authorizeMessageApproval(
            globalId = globalId,
            branch = validBranchId,
            recipientPhone = basePhone,
            messageContent = baseContent,
            channel = "WHATSAPP",
            messageType = "RefillNotice",
            templateContentSid = baseSid,
            templateVariablesJson = baseVars,
            forceOverrideQuietHours = false
        )

        val baseReq = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_DISCREPANCY_BASE",
            branchId = validBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = basePhone,
            channel = "WHATSAPP",
            messageType = "RefillNotice",
            messageContent = baseContent,
            templateContentSid = baseSid,
            templateVariablesJson = baseVars,
            forceOverrideQuietHours = false
        )

        val initialWaCalls = mockProvider.whatsAppCalls.get()

        // 1. Channel mismatch (SMS instead of approved WHATSAPP)
        val resChannel = backendService.handleSendMessage(baseReq.copy(clientTransactionId = "TX_DISC_1", channel = "SMS"), "Bearer $validToken")
        assertFalse("Channel change must trigger approval mismatch", resChannel.success)
        assertEquals("APPROVAL_PAYLOAD_MISMATCH", resChannel.errorCode)

        // 2. Message type mismatch
        val resType = backendService.handleSendMessage(baseReq.copy(clientTransactionId = "TX_DISC_2", messageType = "Promotional"), "Bearer $validToken")
        assertFalse("Message type change must trigger approval mismatch", resType.success)
        assertEquals("APPROVAL_PAYLOAD_MISMATCH", resType.errorCode)

        // 3. Template SID mismatch
        val resSid = backendService.handleSendMessage(baseReq.copy(clientTransactionId = "TX_DISC_3", templateContentSid = "HXother999"), "Bearer $validToken")
        assertFalse("Template SID change must trigger approval mismatch", resSid.success)
        assertEquals("APPROVAL_PAYLOAD_MISMATCH", resSid.errorCode)

        // 4. Template variables mismatch
        val resVars = backendService.handleSendMessage(baseReq.copy(clientTransactionId = "TX_DISC_4", templateVariablesJson = """{"name":"Eve"}"""), "Bearer $validToken")
        assertFalse("Template variables change must trigger approval mismatch", resVars.success)
        assertEquals("APPROVAL_PAYLOAD_MISMATCH", resVars.errorCode)

        // 5. Quiet hours override mismatch
        val resQuiet = backendService.handleSendMessage(baseReq.copy(clientTransactionId = "TX_DISC_5", forceOverrideQuietHours = true), "Bearer $validToken")
        assertFalse("Quiet hours override change must trigger approval mismatch", resQuiet.success)
        assertEquals("APPROVAL_PAYLOAD_MISMATCH", resQuiet.errorCode)

        assertEquals("Zero provider calls for any discrepancy", initialWaCalls, mockProvider.whatsAppCalls.get())
    }

    @Test
    fun testSanitizedErrorResponses_NoRawExceptionsLeaked() = runBlocking {
        val globalId = "MSG_MALFORMED_VARS"
        authorizeMessageApproval(globalId, messageContent = "Test", templateVariablesJson = "{bad_json")

        val req = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_BAD_JSON",
            branchId = validBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = "Test",
            templateVariablesJson = "{bad_json"
        )

        val res = backendService.handleSendMessage(req, "Bearer $validToken")
        assertFalse(res.success)
        assertEquals("MALFORMED_TEMPLATE_VARIABLES", res.errorCode)
        assertEquals("Malformed template variables JSON payload.", res.error)
        assertFalse("Error message must not contain raw exception class or trace", res.error?.contains("Exception") == true)
    }

    @Test
    fun testStartupValidation_EnforcesConfigurationInProduction() {
        BackendServerConfig.setEnvironmentForTesting("production")

        // Missing credentials in production throws IllegalStateException
        BackendServerConfig.setServerCredentials(
            accountSid = "",
            authToken = "",
            jwtSecret = "production_secure_secret_key_exceeding_32_chars_now!"
        )
        assertThrows(IllegalStateException::class.java) {
            BackendServerConfig.validateConfiguration()
        }

        // Complete valid credentials in production succeeds
        BackendServerConfig.setServerCredentials(
            accountSid = "AC_PROD_1234567890",
            authToken = "AUTH_PROD_TOKEN_1234567890",
            jwtSecret = "production_secure_secret_key_exceeding_32_chars_now!"
        )
        BackendServerConfig.validateConfiguration() // Should not throw
    }
}
