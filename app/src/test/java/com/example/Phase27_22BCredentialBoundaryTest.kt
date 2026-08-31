package com.example

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.Customer
import com.example.data.CustomerBranch
import com.example.data.Organization
import com.example.data.PharmacyDao
import com.example.data.PharmacyDatabase
import com.example.data.TwilioConstants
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
import com.example.transport.server.CarefluxBackendMessageRequest
import com.example.transport.server.CarefluxTrustedMessagingBackendService
import com.example.transport.server.TwilioServerConfig
import com.example.transport.server.TwilioServerMessagingTransport
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase27_22BCredentialBoundaryTest {

    private lateinit var db: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var mockProvider: MockMessagingProvider
    private lateinit var serverService: CarefluxTrustedMessagingBackendService
    private lateinit var clientTransport: CarefluxBackendMessagingTransport
    private lateinit var transportManager: CarefluxMessagingTransportManager

    private val branchId = "BRANCH_CAREFLUX_01"
    private val pharmacistUid = "USR_PHARMACIST_01"
    private val clientAuthToken = "CAREFLUX_VALID_SESSION_JWT_TOKEN"
    private val validPhone = "+2348147578314"

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(context, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.pharmacyDao()

        mockProvider = MockMessagingProvider(MockMessagingProvider.SimulatedBehavior.SUCCESS)
        serverService = CarefluxTrustedMessagingBackendService(mockProvider)
        clientTransport = CarefluxBackendMessagingTransport(
            backendService = serverService,
            clientTokenProvider = { clientAuthToken }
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
        serverService.resetForTesting()
        TwilioServerConfig.resetForTesting()
    }

    // 1. Android production code cannot obtain Twilio AUTH_TOKEN
    @Test
    fun test01_AndroidCodeCannotObtainTwilioAuthToken() {
        val buildConfigFields = BuildConfig::class.java.declaredFields.map { it.name }
        assertFalse("BuildConfig must not contain TWILIO_AUTH_TOKEN", buildConfigFields.contains("TWILIO_AUTH_TOKEN"))

        val twilioConstantsFields = TwilioConstants::class.java.declaredFields.map { it.name }
        assertFalse("TwilioConstants must not contain AUTH_TOKEN", twilioConstantsFields.contains("AUTH_TOKEN"))
    }

    // 2. Android production code cannot obtain Twilio API secret
    @Test
    fun test02_AndroidCodeCannotObtainTwilioApiSecret() {
        val buildConfigFields = BuildConfig::class.java.declaredFields.map { it.name }
        assertFalse("BuildConfig must not contain TWILIO_API_KEY_SECRET", buildConfigFields.contains("TWILIO_API_KEY_SECRET"))
        assertFalse("BuildConfig must not contain TWILIO_ACCOUNT_SID", buildConfigFields.contains("TWILIO_ACCOUNT_SID"))

        val twilioConstantsFields = TwilioConstants::class.java.declaredFields.map { it.name }
        assertFalse("TwilioConstants must not contain API_KEY_SECRET", twilioConstantsFields.contains("API_KEY_SECRET"))
        assertFalse("TwilioConstants must not contain ACCOUNT_SID", twilioConstantsFields.contains("ACCOUNT_SID"))
    }

    // 3. Android does not construct Twilio Basic Auth credentials
    @Test
    fun test03_AndroidDoesNotConstructTwilioBasicAuth() {
        val twilioConstantsMethods = TwilioConstants::class.java.declaredMethods.map { it.name }
        assertFalse("TwilioConstants must not contain getBasicAuthHeader method", twilioConstantsMethods.contains("getBasicAuthHeader"))
    }

    // 4. Twilio privileged credentials exist only in trusted server-side configuration
    @Test
    fun test04_TwilioPrivilegedCredentialsOnlyOnServer() {
        TwilioServerConfig.resetForTesting()
        assertFalse(TwilioServerConfig.isConfigured())

        TwilioServerConfig.setServerCredentials(
            accountSid = "AC_SERVER_TRUSTED_SID_123",
            authToken = "AUTH_SERVER_SECRET_456"
        )
        assertTrue(TwilioServerConfig.isConfigured())
        val authHeader = TwilioServerConfig.getBasicAuthHeader()
        assertTrue(authHeader.startsWith("Basic "))
    }

    // 5. Client-to-backend messaging request is authenticated
    @Test
    fun test05_ClientToBackendRequestIsAuthenticated() = runBlocking {
        val request = OutboundMessageRequest(
            globalId = "MSG_${UUID.randomUUID()}",
            clientTransactionId = "TX_${UUID.randomUUID()}",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "Prescription refill confirmation.",
            channel = "SMS"
        )

        val result = clientTransport.dispatchSms(request)
        assertTrue(result is TransportDispatchResult.Success)
        val success = result as TransportDispatchResult.Success
        assertEquals("SMS", success.channel)
    }

    // 6. Backend rejects unauthenticated dispatch
    @Test
    fun test06_BackendRejectsUnauthenticatedDispatch() = runBlocking {
        val backendRequest = CarefluxBackendMessageRequest(
            globalId = "MSG_${UUID.randomUUID()}",
            clientTransactionId = "TX_${UUID.randomUUID()}",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "Unauthenticated dispatch attempt",
            isHumanApproved = true
        )

        val result = serverService.dispatchMessage(backendRequest, clientAuthToken = "UNAUTHENTICATED")
        assertTrue(result is TransportDispatchResult.Failed)
        val failed = result as TransportDispatchResult.Failed
        assertEquals(MessagingErrorCategory.AUTHENTICATION_FAILURE, failed.errorCategory)
        assertEquals("CLIENT_UNAUTHENTICATED", failed.errorCode)
    }

    // 7. Backend rejects unauthorized branch
    @Test
    fun test07_BackendRejectsUnauthorizedBranch() = runBlocking {
        val backendRequest = CarefluxBackendMessageRequest(
            globalId = "MSG_${UUID.randomUUID()}",
            clientTransactionId = "TX_${UUID.randomUUID()}",
            branchId = "UNAUTHORIZED_ROGUE_BRANCH",
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "Cross branch probe",
            isHumanApproved = true
        )

        val result = serverService.dispatchMessage(backendRequest, clientAuthToken = clientAuthToken)
        assertTrue(result is TransportDispatchResult.Failed)
        val failed = result as TransportDispatchResult.Failed
        assertEquals(MessagingErrorCategory.POLICY_REJECTED, failed.errorCategory)
        assertEquals("BRANCH_UNAUTHORIZED", failed.errorCode)
    }

    // 8. Backend rejects unauthorized actor
    @Test
    fun test08_BackendRejectsUnauthorizedActor() = runBlocking {
        val backendRequest = CarefluxBackendMessageRequest(
            globalId = "MSG_${UUID.randomUUID()}",
            clientTransactionId = "TX_${UUID.randomUUID()}",
            branchId = branchId,
            originatingUserUid = "USR_UNAUTHORIZED_HACKER",
            recipientPhone = validPhone,
            messageContent = "Unauthorized actor probe",
            isHumanApproved = true
        )

        val result = serverService.dispatchMessage(backendRequest, clientAuthToken = clientAuthToken)
        assertTrue(result is TransportDispatchResult.Failed)
        val failed = result as TransportDispatchResult.Failed
        assertEquals(MessagingErrorCategory.POLICY_REJECTED, failed.errorCategory)
        assertEquals("ACTOR_UNAUTHORIZED", failed.errorCode)
    }

    // 9. Backend rejects arbitrary recipient
    @Test
    fun test09_BackendRejectsArbitraryRecipient() = runBlocking {
        val backendRequest = CarefluxBackendMessageRequest(
            globalId = "MSG_${UUID.randomUUID()}",
            clientTransactionId = "TX_${UUID.randomUUID()}",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = "9999999", // Invalid arbitrary phone
            messageContent = "Spam probe",
            isHumanApproved = true
        )

        val result = serverService.dispatchMessage(backendRequest, clientAuthToken = clientAuthToken)
        assertTrue(result is TransportDispatchResult.Failed)
        val failed = result as TransportDispatchResult.Failed
        assertEquals(MessagingErrorCategory.INVALID_RECIPIENT, failed.errorCategory)
        assertEquals("INVALID_RECIPIENT", failed.errorCode)
    }

    // 10. Backend rejects unapproved message (Mandatory Human Approval)
    @Test
    fun test10_BackendRejectsUnapprovedMessage() = runBlocking {
        val backendRequest = CarefluxBackendMessageRequest(
            globalId = "MSG_${UUID.randomUUID()}",
            clientTransactionId = "TX_${UUID.randomUUID()}",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "Automated unreviewed message",
            isHumanApproved = false // Human approval missing!
        )

        val result = serverService.dispatchMessage(backendRequest, clientAuthToken = clientAuthToken)
        assertTrue(result is TransportDispatchResult.Failed)
        val failed = result as TransportDispatchResult.Failed
        assertEquals(MessagingErrorCategory.POLICY_REJECTED, failed.errorCategory)
        assertEquals("HUMAN_APPROVAL_REQUIRED", failed.errorCode)
    }

    // 11. AI cannot dispatch directly
    @Test
    fun test11_AiCannotDispatchDirectly() = runBlocking {
        val aiBackendRequest = CarefluxBackendMessageRequest(
            globalId = "MSG_${UUID.randomUUID()}",
            clientTransactionId = "TX_${UUID.randomUUID()}",
            branchId = branchId,
            originatingUserUid = "AI_ASSISTANT_AGENT",
            recipientPhone = validPhone,
            messageContent = "Direct dispatch by AI",
            isHumanApproved = false
        )

        val result = serverService.dispatchMessage(aiBackendRequest, clientAuthToken = clientAuthToken)
        assertTrue(result is TransportDispatchResult.Failed)
        val failed = result as TransportDispatchResult.Failed
        assertEquals(MessagingErrorCategory.POLICY_REJECTED, failed.errorCategory)
    }

    // 12. SMS dispatch works through provider abstraction
    @Test
    fun test12_SmsDispatchThroughProviderAbstraction() = runBlocking {
        val request = OutboundMessageRequest(
            globalId = "MSG_SMS_ABS_01",
            clientTransactionId = "TX_SMS_ABS_01",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "SMS notification body",
            channel = "SMS"
        )

        val result = transportManager.executeOutboundMessageDispatch(request)
        assertTrue(result is TransportDispatchResult.Success)
        val success = result as TransportDispatchResult.Success
        assertEquals("SMS", success.channel)
        assertEquals(1, mockProvider.smsCallCount.get())
    }

    // 13. WhatsApp dispatch works through provider abstraction
    @Test
    fun test13_WhatsAppDispatchThroughProviderAbstraction() = runBlocking {
        val request = OutboundMessageRequest(
            globalId = "MSG_WA_ABS_01",
            clientTransactionId = "TX_WA_ABS_01",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "WhatsApp notification body",
            channel = "WHATSAPP"
        )

        val result = transportManager.executeOutboundMessageDispatch(request)
        assertTrue(result is TransportDispatchResult.Success)
        val success = result as TransportDispatchResult.Success
        assertEquals("WHATSAPP", success.channel)
        assertEquals(1, mockProvider.whatsAppCallCount.get())
    }

    // 14. WhatsApp ContentSid survives complete pipeline
    @Test
    fun test14_WhatsAppContentSidSurvivesPipeline() = runBlocking {
        val templateSid = "HXfe5ab5f00277942d4d4200328b4d403c"
        val templateVars = """{"1":"Amoxicillin","2":"Friday"}"""

        val request = OutboundMessageRequest(
            globalId = "MSG_WA_TMP_01",
            clientTransactionId = "TX_WA_TMP_01",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "Refill Template Message",
            channel = "WHATSAPP",
            templateContentSid = templateSid,
            templateVariablesJson = templateVars
        )

        val result = transportManager.executeOutboundMessageDispatch(request)
        assertTrue(result is TransportDispatchResult.Success)

        val logged = dao.getSmsLogByClientTransactionId("TX_WA_TMP_01")
        assertNotNull(logged)
        assertEquals(templateSid, logged!!.templateContentSid)
    }

    // 15. WhatsApp ContentVariables survive complete pipeline
    @Test
    fun test15_WhatsAppContentVariablesSurvivePipeline() = runBlocking {
        val templateSid = "HXfe5ab5f00277942d4d4200328b4d403c"
        val templateVars = """{"1":"Paracetamol 500mg","2":"Tomorrow at 10 AM"}"""

        val request = OutboundMessageRequest(
            globalId = "MSG_WA_VARS_01",
            clientTransactionId = "TX_WA_VARS_01",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "Refill Template Message",
            channel = "WHATSAPP",
            templateContentSid = templateSid,
            templateVariablesJson = templateVars
        )

        val result = transportManager.executeOutboundMessageDispatch(request)
        assertTrue(result is TransportDispatchResult.Success)

        val logged = dao.getSmsLogByClientTransactionId("TX_WA_VARS_01")
        assertNotNull(logged)
        assertEquals(templateVars, logged!!.templateVariablesJson)
    }

    // 16. WhatsApp template metadata survives retry
    @Test
    fun test16_WhatsAppTemplateMetadataSurvivesRetry() = runBlocking {
        val templateSid = "HXfe5ab5f00277942d4d4200328b4d403c"
        val templateVars = """{"1":"Metformin 500mg","2":"Next Monday"}"""

        mockProvider.simulatedBehavior = MockMessagingProvider.SimulatedBehavior.TRANSIENT_FAILURE

        val request = OutboundMessageRequest(
            globalId = "MSG_RETRY_TMP_01",
            clientTransactionId = "TX_RETRY_TMP_01",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "Refill Template",
            channel = "WHATSAPP",
            templateContentSid = templateSid,
            templateVariablesJson = templateVars
        )

        val initialResult = transportManager.executeOutboundMessageDispatch(request)
        assertTrue(initialResult is TransportDispatchResult.Failed)

        val initialLog = dao.getSmsLogByClientTransactionId("TX_RETRY_TMP_01")!!
        assertEquals("TRANSIENT_FAILED", initialLog.deliveryStatus)

        // Retry with Success
        mockProvider.reset()
        mockProvider.simulatedBehavior = MockMessagingProvider.SimulatedBehavior.SUCCESS
        val retryResult = transportManager.retryTransientFailure(
            logId = initialLog.id,
            maxRetries = 3,
            userUid = pharmacistUid,
            branchId = branchId
        )

        assertTrue(retryResult is TransportDispatchResult.Success)
        val log = dao.getSmsLogByClientTransactionId("TX_RETRY_TMP_01")
        assertNotNull(log)
        assertEquals(templateSid, log!!.templateContentSid)
        assertEquals(templateVars, log.templateVariablesJson)
    }

    // 17. Provider SID remains associated with logical message
    @Test
    fun test17_ProviderSidAssociatedWithLogicalMessage() = runBlocking {
        val request = OutboundMessageRequest(
            globalId = "MSG_SID_ASSOC_01",
            clientTransactionId = "TX_SID_ASSOC_01",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "Delivery status query test",
            channel = "SMS"
        )

        val result = transportManager.executeOutboundMessageDispatch(request)
        assertTrue(result is TransportDispatchResult.Success)
        val success = result as TransportDispatchResult.Success

        val log = dao.getSmsLogByClientTransactionId("TX_SID_ASSOC_01")
        assertNotNull(log)
        assertEquals(success.providerMessageId, log!!.twilioSid)
    }

    // 18. Duplicate requests do not create duplicate logical dispatches
    @Test
    fun test18_DuplicateRequestsDoNotDuplicateDispatches() = runBlocking {
        val request = OutboundMessageRequest(
            globalId = "MSG_DEDUP_01",
            clientTransactionId = "TX_DEDUP_01",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "Duplicate send prevention",
            channel = "SMS"
        )

        val result1 = transportManager.executeOutboundMessageDispatch(request)
        assertTrue(result1 is TransportDispatchResult.Success)
        val countAfterFirst = mockProvider.smsCallCount.get()

        // Duplicate replay
        val result2 = transportManager.executeOutboundMessageDispatch(request)
        assertTrue(result2 is TransportDispatchResult.Success)
        val countAfterSecond = mockProvider.smsCallCount.get()

        assertEquals("Provider call count must not increase on duplicate replay", countAfterFirst, countAfterSecond)
    }

    // 19. Delivery reconciliation works
    @Test
    fun test19_DeliveryReconciliationWorks() = runBlocking {
        val request = OutboundMessageRequest(
            globalId = "MSG_RECON_01",
            clientTransactionId = "TX_RECON_01",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "Reconciliation test",
            channel = "SMS"
        )

        transportManager.executeOutboundMessageDispatch(request)
        val log = dao.getSmsLogByClientTransactionId("TX_RECON_01")!!

        mockProvider.setExplicitStatus(
            log.twilioSid!!,
            DeliveryStatusResult.StatusKnown(
                providerMessageId = log.twilioSid!!,
                status = "DELIVERED",
                rawStatus = "delivered",
                isTerminal = true
            )
        )
        val queryResult = clientTransport.queryDeliveryStatus(log.twilioSid!!)
        assertTrue(queryResult is DeliveryStatusResult.StatusKnown)
        val statusKnown = queryResult as DeliveryStatusResult.StatusKnown
        assertEquals("DELIVERED", statusKnown.status)
    }

    // 20. Terminal delivery states remain monotonic
    @Test
    fun test20_TerminalDeliveryStatesMonotonic() = runBlocking {
        val request = OutboundMessageRequest(
            globalId = "MSG_MONO_01",
            clientTransactionId = "TX_MONO_01",
            branchId = branchId,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "Monotonic state test",
            channel = "SMS"
        )

        transportManager.executeOutboundMessageDispatch(request)
        val log = dao.getSmsLogByClientTransactionId("TX_MONO_01")!!

        // Apply terminal state from provider
        mockProvider.setExplicitStatus(
            log.twilioSid!!,
            DeliveryStatusResult.StatusKnown(
                providerMessageId = log.twilioSid!!,
                status = "DELIVERED",
                rawStatus = "delivered",
                isTerminal = true
            )
        )
        transportManager.reconcileDeliveryStatus(log.id, userUid = pharmacistUid, branchId = branchId)
        val terminalLog = dao.getSmsLogById(log.id)!!
        assertEquals("DELIVERED", terminalLog.deliveryStatus)

        // Attempting to revert terminal status to QUEUED from provider must not downgrade terminal state
        mockProvider.setExplicitStatus(
            log.twilioSid!!,
            DeliveryStatusResult.StatusKnown(
                providerMessageId = log.twilioSid!!,
                status = "QUEUED",
                rawStatus = "queued",
                isTerminal = false
            )
        )
        transportManager.reconcileDeliveryStatus(log.id, userUid = pharmacistUid, branchId = branchId)
        val finalLog = dao.getSmsLogById(log.id)!!
        assertEquals("DELIVERED", finalLog.deliveryStatus)
    }
}
