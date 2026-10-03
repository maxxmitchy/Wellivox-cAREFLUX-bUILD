package com.example

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.BackendApprovalApiRequest
import com.example.data.BackendApprovalApiResponse
import com.example.data.BackendDeliveryStatusApiResponse
import com.example.data.BackendSendMessageApiRequest
import com.example.data.BackendSendMessageApiResponse
import com.example.data.CarefluxBackendApiService
import com.example.data.Customer
import com.example.data.CustomerBranch
import com.example.data.Organization
import com.example.data.PharmacyDao
import com.example.data.PharmacyDatabase
import com.example.data.User
import com.example.data.UserBranchAccess
import com.example.transport.CarefluxBackendMessagingTransport
import com.example.transport.CarefluxMessagingTransportManager
import com.example.transport.DeliveryStatusResult
import com.example.transport.MessagingErrorCategory
import com.example.transport.MessagingTransportGateway
import com.example.transport.MockMessagingProvider
import com.example.transport.OutboundMessageRequest
import com.example.transport.TransportDispatchResult
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase27_22BCredentialBoundaryTest {

    private lateinit var db: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var mockApiService: MockCarefluxBackendApiService
    private lateinit var clientTransport: CarefluxBackendMessagingTransport
    private lateinit var transportManager: CarefluxMessagingTransportManager

    private val branchId = "BRANCH_CAREFLUX_01"
    private val pharmacistUid = "USR_PHARMACIST_01"
    private val clientAuthToken = "CAREFLUX_VALID_SESSION_JWT_TOKEN"
    private val validPhone = "+2348147578314"

    class MockCarefluxBackendApiService : CarefluxBackendApiService {
        var lastAuthHeader: String? = null
        var lastSendRequest: BackendSendMessageApiRequest? = null
        var shouldSucceed: Boolean = true
        var returnStatus: String = "DELIVERED"
        var sendCallCount: Int = 0

        override suspend fun sendMessage(
            authHeader: String,
            request: BackendSendMessageApiRequest
        ): BackendSendMessageApiResponse {
            sendCallCount++
            lastAuthHeader = authHeader
            lastSendRequest = request

            if (authHeader.isBlank() || !authHeader.contains("VALID")) {
                return BackendSendMessageApiResponse(
                    success = false,
                    error = "Unauthenticated request",
                    errorCode = "UNAUTHENTICATED",
                    errorCategory = "AUTHENTICATION_FAILURE",
                    isRetryable = false,
                    provider = "CarefluxBackend"
                )
            }

            return if (shouldSucceed) {
                BackendSendMessageApiResponse(
                    success = true,
                    providerMessageId = "SM_${UUID.randomUUID()}",
                    channel = request.channel,
                    provider = "CarefluxBackend",
                    status = "queued"
                )
            } else {
                BackendSendMessageApiResponse(
                    success = false,
                    error = "Backend dispatch failed",
                    errorCode = "PROVIDER_ERROR",
                    errorCategory = "TEMPORARY_PROVIDER_FAILURE",
                    isRetryable = true,
                    provider = "CarefluxBackend"
                )
            }
        }

        override suspend fun approveMessage(
            authHeader: String,
            request: BackendApprovalApiRequest
        ): BackendApprovalApiResponse = BackendApprovalApiResponse(
            success = false,
            errorCode = "TEST_DOUBLE_UNIMPLEMENTED",
            error = "Approval is not exercised by this messaging transport test double"
        )

        override suspend fun getMessageStatus(
            authHeader: String,
            providerMessageId: String
        ): BackendDeliveryStatusApiResponse {
            lastAuthHeader = authHeader
            return BackendDeliveryStatusApiResponse(
                providerMessageId = providerMessageId,
                status = returnStatus,
                rawStatus = returnStatus.lowercase(),
                isTerminal = returnStatus in listOf("DELIVERED", "FAILED", "UNDELIVERED")
            )
        }
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(context, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.pharmacyDao()

        mockApiService = MockCarefluxBackendApiService()
        clientTransport = CarefluxBackendMessagingTransport(
            apiService = mockApiService,
            clientTokenProvider = { "Bearer $clientAuthToken" }
        )
        transportManager = CarefluxMessagingTransportManager(dao, clientTransport)

        runBlocking {
            dao.insertOrganization(Organization(id = 1, name = "Careflux Test Org", code = "CTO_01"))
            dao.insertUser(
                User(
                    id = 1,
                    fullName = "Authorized Pharmacist",
                    role = "Pharmacist",
                    phoneNumber = "+2348011111111",
                    globalId = pharmacistUid
                )
            )
            dao.insertUserBranchAccess(
                UserBranchAccess(id = 1, userId = 1, branchId = branchId)
            )
            dao.insertCustomer(
                Customer(
                    id = 101,
                    name = "Authorized Patient",
                    phoneNumber = validPhone,
                    branchId = branchId
                )
            )
            dao.insertCustomerBranch(
                CustomerBranch(id = 101, customerId = 101, branchId = branchId)
            )
        }
    }

    @After
    fun tearDown() {
        db.close()
    }

    // 1. Android production code cannot obtain Twilio AUTH_TOKEN
    @Test
    fun test01_AndroidCodeCannotObtainTwilioAuthToken() {
        val buildConfigFields = BuildConfig::class.java.declaredFields.map { it.name }
        assertFalse("BuildConfig must not contain TWILIO_AUTH_TOKEN", buildConfigFields.contains("TWILIO_AUTH_TOKEN"))
    }

    // 2. Android production code cannot obtain Twilio API secret
    @Test
    fun test02_AndroidCodeCannotObtainTwilioApiSecret() {
        val buildConfigFields = BuildConfig::class.java.declaredFields.map { it.name }
        assertFalse("BuildConfig must not contain TWILIO_API_KEY_SECRET", buildConfigFields.contains("TWILIO_API_KEY_SECRET"))
        assertFalse("BuildConfig must not contain TWILIO_ACCOUNT_SID", buildConfigFields.contains("TWILIO_ACCOUNT_SID"))
    }

    // 3. Android does not construct Twilio Basic Auth credentials
    @Test
    fun test03_AndroidDoesNotConstructTwilioBasicAuth() {
        // Verify static source inspection that no class in com.example constructs Basic Auth with Twilio
        val appSrcDir = File("src/main/java/com/example")
        if (appSrcDir.exists()) {
            val twilioRef = appSrcDir.walkTopDown().filter { it.extension == "kt" }.any { file ->
                val content = file.readText()
                content.contains("api.twilio.com") || content.contains("TWILIO_AUTH_TOKEN")
            }
            assertFalse("Android source code must not contain direct Twilio API or secrets", twilioRef)
        }
    }

    // 4. Client-to-backend messaging request is authenticated with Bearer token
    @Test
    fun test05_ClientToBackendRequestIsAuthenticated() = runBlocking {
        val request = OutboundMessageRequest(
            globalId = "MSG_${UUID.randomUUID()}",
            clientTransactionId = "TX_${UUID.randomUUID()}",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "Your medication is ready for pickup at Branch Lagos.",
            channel = "SMS"
        )

        val result = transportManager.executeOutboundMessageDispatch(request)
        assertTrue("Dispatch should succeed via authenticated backend", result is TransportDispatchResult.Success)
        assertNotNull("Auth header must be sent to backend", mockApiService.lastAuthHeader)
        assertTrue("Auth header must contain Bearer", mockApiService.lastAuthHeader!!.startsWith("Bearer "))
    }

    // 5. Unauthenticated request to backend fails
    @Test
    fun test06_UnauthenticatedBackendRequestFails() = runBlocking {
        val unauthTransport = CarefluxBackendMessagingTransport(
            apiService = mockApiService,
            clientTokenProvider = { "" }
        )
        val unauthManager = CarefluxMessagingTransportManager(dao, unauthTransport)

        val request = OutboundMessageRequest(
            globalId = "MSG_${UUID.randomUUID()}",
            clientTransactionId = "TX_${UUID.randomUUID()}",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "Unauthenticated test.",
            channel = "SMS"
        )

        val result = unauthManager.executeOutboundMessageDispatch(request)
        assertTrue("Unauthenticated dispatch must fail", result is TransportDispatchResult.Failed)
        val failed = result as TransportDispatchResult.Failed
        assertEquals("UNAUTHENTICATED", failed.errorCode)
    }

    // 6. Cross-branch client request blocked before reaching backend
    @Test
    fun test07_CrossBranchRequestBlocked() = runBlocking {
        val unauthorizedBranch = "BRANCH_CAREFLUX_99_UNAUTHORIZED"
        val request = OutboundMessageRequest(
            globalId = "MSG_${UUID.randomUUID()}",
            clientTransactionId = "TX_${UUID.randomUUID()}",
            branchId = unauthorizedBranch,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "Cross branch attempt.",
            channel = "SMS"
        )

        try {
            transportManager.executeOutboundMessageDispatch(request)
            fail("Should throw SecurityException for unauthorized branch")
        } catch (e: SecurityException) {
            assertTrue(e.message!!.contains("not authorized for branch"))
        }
    }

    // 7. Duplicate client transaction replay prevents duplicate backend call
    @Test
    fun test11_DurableIdempotencyPreventsDuplicateDispatch() = runBlocking {
        val txId = "TX_IDEMP_TEST_001"
        val request = OutboundMessageRequest(
            globalId = "MSG_IDEMP_001",
            clientTransactionId = txId,
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "Idempotency test content.",
            channel = "SMS"
        )

        val res1 = transportManager.executeOutboundMessageDispatch(request)
        assertTrue(res1 is TransportDispatchResult.Success)
        assertEquals(1, mockApiService.sendCallCount)

        val res2 = transportManager.executeOutboundMessageDispatch(request)
        assertTrue(res2 is TransportDispatchResult.Success)
        assertEquals("Duplicate call with same transaction ID must not call backend again", 1, mockApiService.sendCallCount)
    }

    // 8. Delivery status query through backend
    @Test
    fun test15_DeliveryStatusQueryGoesThroughBackend() = runBlocking {
        val statusRes = clientTransport.queryDeliveryStatus("SM_TEST_STATUS_123")
        assertTrue(statusRes is DeliveryStatusResult.StatusKnown)
        val known = statusRes as DeliveryStatusResult.StatusKnown
        assertEquals("DELIVERED", known.status)
        assertTrue(known.isTerminal)
    }

    // 9. Monotonic delivery state reconciliation
    @Test
    fun test16_TerminalStateCannotBeDemoted() = runBlocking {
        val txId = "TX_MONOTONIC_001"
        val msgId = "MSG_MONOTONIC_001"
        val request = OutboundMessageRequest(
            globalId = msgId,
            clientTransactionId = txId,
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "Monotonic test.",
            channel = "SMS"
        )

        transportManager.executeOutboundMessageDispatch(request)
        val initialLog = dao.getSmsLogByGlobalId(msgId)!!

        // Query status through manager
        mockApiService.returnStatus = "DELIVERED"
        transportManager.reconcileDeliveryStatus(
            logId = initialLog.id,
            userUid = pharmacistUid,
            branchId = branchId
        )

        val logAfterDelivered = dao.getSmsLogByGlobalId(msgId)
        assertNotNull(logAfterDelivered)
        assertEquals("DELIVERED", logAfterDelivered!!.deliveryStatus)

        // Attempt to demote with stale QUEUED status from provider
        mockApiService.returnStatus = "QUEUED"
        transportManager.reconcileDeliveryStatus(
            logId = initialLog.id,
            userUid = pharmacistUid,
            branchId = branchId
        )

        val logAfterStale = dao.getSmsLogByGlobalId(msgId)
        assertEquals("Terminal state DELIVERED must NOT be demoted by stale QUEUED status", "DELIVERED", logAfterStale!!.deliveryStatus)
    }
}
