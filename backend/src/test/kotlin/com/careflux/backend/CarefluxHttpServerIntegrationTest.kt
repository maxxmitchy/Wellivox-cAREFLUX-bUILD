package com.careflux.backend

import com.careflux.backend.auth.AuthenticatedActor
import com.careflux.backend.auth.CarefluxServerAuthenticator
import com.careflux.backend.auth.JwtCryptographicVerifier
import com.careflux.backend.config.BackendServerConfig
import com.careflux.backend.model.BackendApprovalRecord
import com.careflux.backend.model.BackendApprovalRequest
import com.careflux.backend.model.BackendApprovalResponse
import com.careflux.backend.model.BackendDeliveryStatusResponse
import com.careflux.backend.model.BackendSendMessageRequest
import com.careflux.backend.model.BackendSendMessageResponse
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
    private lateinit var validJwtToken: String

    class MockMessagingProvider : BackendMessagingProvider {
        val sendCalls = AtomicInteger(0)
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

    private fun authorizeMessage(globalId: String) {
        persistence.saveApproval(
            BackendApprovalRecord(
                approvalId = "APPR_HTTP_" + UUID.randomUUID().toString(),
                messageGlobalId = globalId,
                branchId = branchId,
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
        authorizeMessage(globalId)

        val sendReq = BackendSendMessageRequest(
            globalId = globalId,
            clientTransactionId = "TX_HTTP_001",
            branchId = branchId,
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
        assertEquals(200, response.code)
        val body = response.body?.string().orEmpty()
        val parsed = json.decodeFromString<BackendSendMessageResponse>(body)
        assertTrue(parsed.success)
        assertNotNull(parsed.providerMessageId)
    }

    @Test
    fun testHttpSendEndpoint_Unauthenticated() {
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
    }

    @Test
    fun testHttpSendEndpoint_ForbiddenUnapproved() {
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
    }

    @Test
    fun testHttpApproveAndSendWorkflow() {
        val globalId = "MSG_APPROVE_HTTP_FLOW"

        // 1. Approve via HTTP POST /messaging/approve
        val apprvReq = BackendApprovalRequest(
            messageGlobalId = globalId,
            branchId = branchId,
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
            messageContent = "Medication ready after approval."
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
    }
}
