package com.careflux.backend

import com.careflux.backend.auth.AuthenticatedActor
import com.careflux.backend.auth.CarefluxServerAuthenticator
import com.careflux.backend.auth.JwtCryptographicVerifier
import com.careflux.backend.auth.MessagePayloadHasher
import com.careflux.backend.config.BackendServerConfig
import com.careflux.backend.model.BackendApprovalRecord
import com.careflux.backend.model.BackendApprovalRequest
import com.careflux.backend.model.BackendApprovalResponse
import com.careflux.backend.model.BackendDeliveryStatusResponse
import com.careflux.backend.model.BackendRecipientRecord
import com.careflux.backend.model.BackendSendMessageRequest
import com.careflux.backend.model.BackendSendMessageResponse
import com.careflux.backend.model.BackendUserRecord
import com.careflux.backend.persistence.DurableFileBackendPersistenceStore
import com.careflux.backend.provider.BackendMessagingProvider
import com.careflux.backend.server.createCarefluxServer
import com.careflux.backend.service.CarefluxRealTrustedMessagingBackend
import io.ktor.server.engine.ApplicationEngine
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class CarefluxHttpServerIntegrationTest {

    private lateinit var tempDir: File
    private lateinit var persistence: DurableFileBackendPersistenceStore
    private lateinit var authenticator: CarefluxServerAuthenticator
    private lateinit var mockProvider: MockMessagingProvider
    private lateinit var backendService: CarefluxRealTrustedMessagingBackend
    private var server: ApplicationEngine? = null
    private var serverPort: Int = 0

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val pharmacistUid = "USR_CHINEDU_HTTP"
    private val orgId = "ORG_CAREFLUX_HQ"
    private val branchId = "BRANCH_LAGOS_01"
    private val otherOrgId = "ORG_RIVAL_HQ"
    private val otherBranchId = "BRANCH_ABUJA_02"
    private lateinit var validJwtToken: String

    class MockMessagingProvider : BackendMessagingProvider {
        val sendCalls = AtomicInteger(0)
        val statusCalls = AtomicInteger(0)

        override suspend fun sendSms(request: BackendSendMessageRequest): BackendSendMessageResponse {
            sendCalls.incrementAndGet()
            return BackendSendMessageResponse(
                success = true,
                providerMessageId = "SM_HTTP_" + UUID.randomUUID().toString().take(16),
                channel = "SMS",
                provider = "Twilio",
                status = "queued"
            )
        }

        override suspend fun sendWhatsApp(request: BackendSendMessageRequest): BackendSendMessageResponse {
            sendCalls.incrementAndGet()
            return BackendSendMessageResponse(
                success = true,
                providerMessageId = "MM_HTTP_" + UUID.randomUUID().toString().take(16),
                channel = "WHATSAPP",
                provider = "Twilio",
                status = "queued"
            )
        }

        override suspend fun queryDeliveryStatus(providerMessageId: String): BackendDeliveryStatusResponse {
            statusCalls.incrementAndGet()
            return BackendDeliveryStatusResponse(
                providerMessageId = providerMessageId,
                status = "DELIVERED",
                rawStatus = "delivered",
                isTerminal = true
            )
        }
    }

    private fun findFreePort(): Int {
        ServerSocket(0).use { return it.localPort }
    }

    @Before
    fun setUp() {
        tempDir = File(System.getProperty("java.io.tmpdir"), "careflux_http_test_" + UUID.randomUUID().toString())
        tempDir.mkdirs()
        persistence = DurableFileBackendPersistenceStore(tempDir)
        authenticator = CarefluxServerAuthenticator()
        mockProvider = MockMessagingProvider()

        // Register default authorized recipient in persistence
        persistence.registerRecipient(
            BackendRecipientRecord(
                id = "REC_HTTP_001",
                organizationId = orgId,
                branchId = branchId,
                phoneNumber = "+2348147578314",
                patientName = "Chinedu Patient",
                messagingPermitted = true
            )
        )

        authenticator.registerSession(
            "direct_pharmacist_token",
            AuthenticatedActor(
                uid = pharmacistUid,
                organizationId = orgId,
                authorizedBranches = setOf(branchId),
                role = "Pharmacist"
            )
        )

        validJwtToken = JwtCryptographicVerifier.generateToken(
            uid = pharmacistUid,
            email = "chinedu@careflux.app",
            expiresInSeconds = 3600,
            secret = BackendServerConfig.JWT_SECRET_KEY
        )

        backendService = CarefluxRealTrustedMessagingBackend(
            authProvider = authenticator,
            persistenceStore = persistence,
            messagingProvider = mockProvider
        )

        serverPort = findFreePort()
        server = createCarefluxServer(
            host = "127.0.0.1",
            port = serverPort,
            backendService = backendService
        )
        server?.start(wait = false)
        Thread.sleep(300) // Allow Netty to bind
    }

    @After
    fun tearDown() {
        server?.stop(500, 1000)
        persistence.clear()
        tempDir.deleteRecursively()
    }

    private fun authorizeMessage(
        globalId: String,
        branch: String = branchId,
        recipientPhone: String = "+2348147578314",
        messageContent: String = "Your order is ready for pickup."
    ) {
        val hash = MessagePayloadHasher.computeCanonicalHash(
            messageGlobalId = globalId,
            branchId = branch,
            organizationId = orgId,
            recipientPhone = recipientPhone,
            channel = "SMS",
            messageContent = messageContent
        )

        persistence.saveApproval(
            BackendApprovalRecord(
                approvalId = "APPR_HTTP_" + UUID.randomUUID().toString(),
                messageGlobalId = globalId,
                messagePayloadHash = hash,
                branchId = branch,
                organizationId = orgId,
                approvedByPharmacistUid = pharmacistUid,
                approvedAtTimestamp = System.currentTimeMillis(),
                approvalSignature = "SIG_HTTP_TEST"
            )
        )
    }

    @Test
    fun testHealthEndpoint() {
        val request = Request.Builder()
            .url("http://127.0.0.1:$serverPort/health")
            .get()
            .build()

        val response = httpClient.newCall(request).execute()
        assertEquals(200, response.code)
        val body = response.body?.string().orEmpty()
        assertTrue(body.contains("UP"))
    }

    @Test
    fun testHttpSendEndpoint_Success() {
        val globalId = "MSG_HTTP_001"
        val content = "Your order is ready for pickup."
        authorizeMessage(globalId, messageContent = content)

        val sendReq = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_HTTP_001",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = content
        )

        val request = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/send")
            .header("Authorization", "Bearer $validJwtToken")
            .post(json.encodeToString(sendReq).toRequestBody(jsonMediaType))
            .build()

        val response = httpClient.newCall(request).execute()
        assertEquals(200, response.code)
        val body = response.body?.string().orEmpty()
        val parsed = json.decodeFromString<BackendSendMessageResponse>(body)
        assertTrue(parsed.success)
        assertNotNull(parsed.providerMessageId)
        assertEquals(1, mockProvider.sendCalls.get())
    }

    @Test
    fun testHttpSendEndpoint_MissingAuth_Returns401() {
        val initialCalls = mockProvider.sendCalls.get()
        val sendReq = BackendSendMessageRequest(
            globalId = "MSG_UNAUTH",
            clientTransactionId = "TX_UNAUTH",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = "Unauthenticated HTTP request."
        )

        val request = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/send")
            .post(json.encodeToString(sendReq).toRequestBody(jsonMediaType))
            .build()

        val response = httpClient.newCall(request).execute()
        assertEquals(401, response.code)
        assertEquals("Provider must NOT be called on 401", initialCalls, mockProvider.sendCalls.get())
    }

    @Test
    fun testHttpSendEndpoint_InvalidAndExpiredJwt_Returns401() {
        val initialCalls = mockProvider.sendCalls.get()
        val sendReq = BackendSendMessageRequest(
            globalId = "MSG_INVALID_JWT",
            clientTransactionId = "TX_INV_JWT",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = "Invalid JWT request."
        )

        // 1. Forged JWT
        val forgedReq = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/send")
            .header("Authorization", "Bearer forged.invalid.token")
            .post(json.encodeToString(sendReq).toRequestBody(jsonMediaType))
            .build()
        val resForged = httpClient.newCall(forgedReq).execute()
        assertEquals(401, resForged.code)

        // 2. Expired JWT
        val expiredJwt = JwtCryptographicVerifier.generateToken(
            uid = pharmacistUid,
            expiresInSeconds = -10,
            secret = BackendServerConfig.JWT_SECRET_KEY
        )
        val expiredReq = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/send")
            .header("Authorization", "Bearer $expiredJwt")
            .post(json.encodeToString(sendReq).toRequestBody(jsonMediaType))
            .build()
        val resExpired = httpClient.newCall(expiredReq).execute()
        assertEquals(401, resExpired.code)

        // 3. Wrong Issuer JWT
        val wrongIssuerJwt = JwtCryptographicVerifier.generateToken(
            uid = pharmacistUid,
            issuer = "attacker-issuer",
            secret = BackendServerConfig.JWT_SECRET_KEY
        )
        val wrongIssuerReq = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/send")
            .header("Authorization", "Bearer $wrongIssuerJwt")
            .post(json.encodeToString(sendReq).toRequestBody(jsonMediaType))
            .build()
        val resWrongIssuer = httpClient.newCall(wrongIssuerReq).execute()
        assertEquals(401, resWrongIssuer.code)

        assertEquals("Zero provider calls on all 401 failures", initialCalls, mockProvider.sendCalls.get())
    }

    @Test
    fun testHttpSendEndpoint_ForbiddenUnapproved_Returns403() {
        val initialCalls = mockProvider.sendCalls.get()
        val sendReq = BackendSendMessageRequest(
            globalId = "MSG_NO_APPROVAL",
            clientTransactionId = "TX_NO_APPR",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = "Unapproved message."
        )

        val request = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/send")
            .header("Authorization", "Bearer $validJwtToken")
            .post(json.encodeToString(sendReq).toRequestBody(jsonMediaType))
            .build()

        val response = httpClient.newCall(request).execute()
        assertEquals(403, response.code)
        assertEquals("Provider must NOT be called on unapproved message", initialCalls, mockProvider.sendCalls.get())
    }

    @Test
    fun testHttpSendEndpoint_ApprovalPayloadMismatch_Returns403() {
        val initialCalls = mockProvider.sendCalls.get()
        val globalId = "MSG_MISMATCH_HTTP"
        authorizeMessage(globalId, messageContent = "Original approved content")

        val sendReq = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_MISMATCH",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = "Tampered unauthorized content"
        )

        val request = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/send")
            .header("Authorization", "Bearer $validJwtToken")
            .post(json.encodeToString(sendReq).toRequestBody(jsonMediaType))
            .build()

        val response = httpClient.newCall(request).execute()
        assertEquals(403, response.code)
        val body = response.body?.string().orEmpty()
        assertTrue(body.contains("APPROVAL_PAYLOAD_MISMATCH"))
        assertEquals("Provider must NOT be called on approval payload mismatch", initialCalls, mockProvider.sendCalls.get())
    }

    @Test
    fun testHttpSendEndpoint_UnauthorizedBranch_Returns403() {
        val initialCalls = mockProvider.sendCalls.get()
        val globalId = "MSG_UNAUTH_BRANCH"
        authorizeMessage(globalId, branch = otherBranchId)

        val sendReq = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_UNAUTH_BR",
            branchId = otherBranchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = "Your order is ready for pickup."
        )

        val request = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/send")
            .header("Authorization", "Bearer $validJwtToken")
            .post(json.encodeToString(sendReq).toRequestBody(jsonMediaType))
            .build()

        val response = httpClient.newCall(request).execute()
        assertEquals(403, response.code)
        assertEquals("Provider must NOT be called on unauthorized branch", initialCalls, mockProvider.sendCalls.get())
    }

    @Test
    fun testHttpSendEndpoint_UnauthorizedRecipient_Returns403() {
        val initialCalls = mockProvider.sendCalls.get()
        val globalId = "MSG_UNAUTH_REC"
        val content = "Message to unregistered recipient"
        authorizeMessage(globalId, recipientPhone = "+2348099990000", messageContent = content)

        val sendReq = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_UNAUTH_REC",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348099990000", // Not in persistence registry
            messageContent = content
        )

        val request = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/send")
            .header("Authorization", "Bearer $validJwtToken")
            .post(json.encodeToString(sendReq).toRequestBody(jsonMediaType))
            .build()

        val response = httpClient.newCall(request).execute()
        assertEquals(403, response.code)
        val body = response.body?.string().orEmpty()
        assertTrue(body.contains("UNAUTHORIZED_RECIPIENT"))
        assertEquals("Provider must NOT be called on unauthorized recipient", initialCalls, mockProvider.sendCalls.get())
    }

    @Test
    fun testHttpSendEndpoint_DuplicateTxConflict_Returns409() {
        val globalId = "MSG_IDEMP_HTTP"
        val content = "Idempotency test content."
        authorizeMessage(globalId, messageContent = content)

        val sendReq = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_IDEMP_HTTP_1",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = content
        )

        // First dispatch -> 200 OK
        val request1 = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/send")
            .header("Authorization", "Bearer $validJwtToken")
            .post(json.encodeToString(sendReq).toRequestBody(jsonMediaType))
            .build()
        val res1 = httpClient.newCall(request1).execute()
        assertEquals(200, res1.code)

        // Conflicting transaction reuse -> 409 Conflict
        val globalId2 = "MSG_IDEMP_HTTP_2"
        val conflictingText = "Altered body!"
        authorizeMessage(globalId2, messageContent = conflictingText)
        val conflictingReq = sendReq.copy(globalId = globalId2, messageContent = conflictingText)
        val request2 = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/send")
            .header("Authorization", "Bearer $validJwtToken")
            .post(json.encodeToString(conflictingReq).toRequestBody(jsonMediaType))
            .build()
        val res2 = httpClient.newCall(request2).execute()
        assertEquals(409, res2.code)
        val body2 = res2.body?.string().orEmpty()
        assertTrue(body2.contains("DUPLICATE_TX_CONFLICT"))
    }

    @Test
    fun testHttpStatusEndpoint_UnknownMessage_Returns404_ZeroProviderCalls() {
        val initialStatusCalls = mockProvider.statusCalls.get()
        val unknownId = "SM_UNKNOWN_HTTP_999"

        val request = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/status/$unknownId")
            .header("Authorization", "Bearer $validJwtToken")
            .get()
            .build()

        val response = httpClient.newCall(request).execute()
        assertEquals(404, response.code)
        assertEquals("Provider must NOT be invoked for unknown message ID", initialStatusCalls, mockProvider.statusCalls.get())
    }

    @Test
    fun testHttpStatusEndpoint_CrossTenantMessage_Returns403_ZeroProviderCalls() {
        val initialStatusCalls = mockProvider.statusCalls.get()

        // 1. Create and dispatch a message under orgId
        val globalId = "MSG_STATUS_CROSS_ORG"
        val content = "Cross-tenant status test"
        authorizeMessage(globalId, messageContent = content)

        val sendReq = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_STATUS_CROSS_ORG",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = content
        )
        val sendHttpReq = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/send")
            .header("Authorization", "Bearer $validJwtToken")
            .post(json.encodeToString(sendReq).toRequestBody(jsonMediaType))
            .build()
        val sendRes = httpClient.newCall(sendHttpReq).execute()
        assertEquals(200, sendRes.code)
        val providerMessageId = json.decodeFromString<BackendSendMessageResponse>(sendRes.body?.string().orEmpty()).providerMessageId!!

        // 2. Query status with rival org pharmacist token -> 403 Forbidden
        val rivalUid = "USR_RIVAL_HTTP"
        authenticator.tenantDirectory.registerUser(
            BackendUserRecord(
                uid = rivalUid,
                email = "rival@health.org",
                organizationId = otherOrgId,
                authorizedBranches = setOf("BRANCH_RIVAL_01"),
                role = "Pharmacist"
            )
        )
        val rivalToken = JwtCryptographicVerifier.generateToken(
            uid = rivalUid,
            secret = BackendServerConfig.JWT_SECRET_KEY
        )

        val statusHttpReq = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/status/$providerMessageId")
            .header("Authorization", "Bearer $rivalToken")
            .get()
            .build()

        val statusRes = httpClient.newCall(statusHttpReq).execute()
        assertEquals(403, statusRes.code)
        assertEquals("Provider must NOT be called for cross-tenant query", initialStatusCalls, mockProvider.statusCalls.get())
    }

    @Test
    fun testHttpApproveAndSendWorkflow() {
        val globalId = "MSG_APPROVE_HTTP_FLOW"
        val content = "Medication ready after approval."

        // 1. Approve via HTTP POST /messaging/approve
        val apprvReq = BackendApprovalRequest(
            messageGlobalId = globalId,
            branchId = branchId,
            recipientPhone = "+2348147578314",
            messageContent = content,
            notes = "Pharmacist Chinedu reviewed prescription"
        )
        val approveHttpReq = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/approve")
            .header("Authorization", "Bearer $validJwtToken")
            .post(json.encodeToString(apprvReq).toRequestBody(jsonMediaType))
            .build()

        val approveResponse = httpClient.newCall(approveHttpReq).execute()
        assertEquals(200, approveResponse.code)
        val approveBody = approveResponse.body?.string().orEmpty()
        val approveParsed = json.decodeFromString<BackendApprovalResponse>(approveBody)
        assertTrue(approveParsed.success)
        assertNotNull(approveParsed.approvalId)

        // 2. Dispatch via HTTP POST /messaging/send
        val sendReq = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_APPROVED_FLOW",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = content
        )
        val sendHttpReq = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/send")
            .header("Authorization", "Bearer $validJwtToken")
            .post(json.encodeToString(sendReq).toRequestBody(jsonMediaType))
            .build()

        val sendResponse = httpClient.newCall(sendHttpReq).execute()
        assertEquals(200, sendResponse.code)
        val sendParsed = json.decodeFromString<BackendSendMessageResponse>(sendResponse.body?.string().orEmpty())
        assertTrue(sendParsed.success)
        val providerMessageId = sendParsed.providerMessageId!!

        // 3. Query status via HTTP GET /messaging/status/{id}
        val statusHttpReq = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/status/$providerMessageId")
            .header("Authorization", "Bearer $validJwtToken")
            .get()
            .build()

        val statusResponse = httpClient.newCall(statusHttpReq).execute()
        assertEquals(200, statusResponse.code)
        val statusParsed = json.decodeFromString<BackendDeliveryStatusResponse>(statusResponse.body?.string().orEmpty())
        assertEquals("DELIVERED", statusParsed.status)
        assertEquals(1, mockProvider.statusCalls.get())
    }

    @Test
    fun testHttpSendEndpoint_MalformedJsonBody_Returns400() {
        val request = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/send")
            .header("Authorization", "Bearer $validJwtToken")
            .post("{invalid_json: true".toRequestBody(jsonMediaType))
            .build()

        val response = httpClient.newCall(request).execute()
        assertEquals(400, response.code)
        val body = response.body?.string().orEmpty()
        assertTrue(body.contains("BAD_REQUEST"))
        assertFalse("Error message must not leak internal exception details", body.contains("JsonDecodingException"))
    }

    @Test
    fun testHttpSendEndpoint_MalformedTemplateVariables_Returns400() {
        val globalId = "MSG_MALFORMED_HTTP_VARS"
        val hash = MessagePayloadHasher.computeCanonicalHash(
            messageGlobalId = globalId,
            branchId = branchId,
            organizationId = orgId,
            recipientPhone = "+2348147578314",
            channel = "SMS",
            messageContent = "Test",
            templateVariablesJson = "{bad_json"
        )
        persistence.saveApproval(
            BackendApprovalRecord(
                approvalId = "APPR_HTTP_BAD_VARS",
                messageGlobalId = globalId,
                messagePayloadHash = hash,
                branchId = branchId,
                organizationId = orgId,
                approvedByPharmacistUid = pharmacistUid,
                approvedAtTimestamp = System.currentTimeMillis(),
                approvalSignature = "SIG"
            )
        )

        val sendReq = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_HTTP_BAD_VARS",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "+2348147578314",
            messageContent = "Test",
            templateVariablesJson = "{bad_json"
        )

        val request = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/send")
            .header("Authorization", "Bearer $validJwtToken")
            .post(json.encodeToString(sendReq).toRequestBody(jsonMediaType))
            .build()

        val response = httpClient.newCall(request).execute()
        assertEquals(400, response.code)
        val body = response.body?.string().orEmpty()
        assertTrue(body.contains("MALFORMED_TEMPLATE_VARIABLES"))
    }

    @Test
    fun testHttpApproveEndpoint_NonPharmacist_Returns403() {
        val techUid = "USR_TECH_HTTP"
        authenticator.tenantDirectory.registerUser(
            BackendUserRecord(
                uid = techUid,
                email = "tech@careflux.app",
                organizationId = orgId,
                authorizedBranches = setOf(branchId),
                role = "PharmacyTech",
                isActive = true
            )
        )
        val techToken = JwtCryptographicVerifier.generateToken(
            uid = techUid,
            secret = BackendServerConfig.JWT_SECRET_KEY
        )

        val apprvReq = BackendApprovalRequest(
            messageGlobalId = "MSG_TECH_HTTP",
            branchId = branchId,
            recipientPhone = "+2348147578314",
            messageContent = "Order ready",
            notes = "Tech attempted approval"
        )

        val approveHttpReq = Request.Builder()
            .url("http://127.0.0.1:$serverPort/messaging/approve")
            .header("Authorization", "Bearer $techToken")
            .post(json.encodeToString(apprvReq).toRequestBody(jsonMediaType))
            .build()

        val approveResponse = httpClient.newCall(approveHttpReq).execute()
        assertEquals(403, approveResponse.code)
        val body = approveResponse.body?.string().orEmpty()
        assertTrue(body.contains("UNAUTHORIZED_ROLE"))
    }
}
