package com.example

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.ai.*
import com.example.transport.*
import kotlinx.coroutines.flow.first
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
class Phase27_22ExternalMessagingIntegrationTest {

    private lateinit var db: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var mockMessagingProvider: MockMessagingProvider
    private lateinit var transportManager: CarefluxMessagingTransportManager

    private val branchA = "BRANCH_TEST_A"
    private val branchB = "BRANCH_TEST_B"
    private val userA = "USR_TEST_STAFF_A"
    private val userB = "USR_TEST_STAFF_B"
    private val userUnauthorized = "USR_TEST_UNAUTHORIZED"

    private val validPhoneA = "+2348033333333"
    private val validPhoneB = "+2348055555555"
    private val unauthorizedPhone = "+2348099999999"

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(context, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.pharmacyDao()
        mockMessagingProvider = MockMessagingProvider(MockMessagingProvider.SimulatedBehavior.SUCCESS)
        transportManager = CarefluxMessagingTransportManager(dao, mockMessagingProvider)

        runBlocking {
            dao.insertOrganization(Organization(id = 1, name = "Test Health Org", code = "THO_01"))
            dao.insertUser(
                User(
                    id = 1,
                    fullName = "Staff Pharmacist A",
                    role = "Pharmacist",
                    phoneNumber = "+2348011111111",
                    globalId = userA
                )
            )
            dao.insertUserBranchAccess(
                UserBranchAccess(id = 1, userId = 1, branchId = branchA)
            )

            dao.insertUser(
                User(
                    id = 2,
                    fullName = "Staff Pharmacist B",
                    role = "Pharmacist",
                    phoneNumber = "+2348022222222",
                    globalId = userB
                )
            )
            dao.insertUserBranchAccess(
                UserBranchAccess(id = 2, userId = 2, branchId = branchB)
            )

            dao.insertUser(
                User(
                    id = 3,
                    fullName = "Unauthorized User",
                    role = "Cashier",
                    phoneNumber = "+2348044444444",
                    globalId = userUnauthorized
                )
            )

            dao.insertCustomer(
                Customer(
                    id = 10,
                    name = "Authorized Customer Branch A",
                    phoneNumber = validPhoneA,
                    branchId = branchA
                )
            )
            dao.insertCustomerBranch(
                CustomerBranch(id = 10, customerId = 10, branchId = branchA)
            )

            dao.insertCustomer(
                Customer(
                    id = 20,
                    name = "Authorized Customer Branch B",
                    phoneNumber = validPhoneB,
                    branchId = branchB
                )
            )
            dao.insertCustomerBranch(
                CustomerBranch(id = 20, customerId = 20, branchId = branchB)
            )
        }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun createValidRequest(
        channel: String = "SMS",
        branchId: String = branchA,
        userUid: String = userA,
        recipientPhone: String = validPhoneA,
        messageContent: String = "Your refill for Lisinopril is ready for pickup at Branch A."
    ): OutboundMessageRequest {
        val uuid = UUID.randomUUID().toString()
        return OutboundMessageRequest(
            globalId = "MSG_$uuid",
            clientTransactionId = "TX_$uuid",
            branchId = branchId,
            originatingUserUid = userUid,
            recipientPhone = recipientPhone,
            messageContent = messageContent,
            channel = channel,
            messageType = "Refill Reminder"
        )
    }

    // 1. Valid SMS Dispatch
    @Test
    fun test01_ValidSmsDispatch_SucceedsAndPersistsRecord() = runBlocking {
        val request = createValidRequest(channel = "SMS")
        val result = transportManager.executeOutboundMessageDispatch(request)

        assertTrue("Expected Success dispatch result", result is TransportDispatchResult.Success)
        val success = result as TransportDispatchResult.Success
        assertEquals("SMS", success.channel)
        assertEquals(MockMessagingProvider.PROVIDER_NAME, success.provider)
        assertEquals(1, mockMessagingProvider.smsCallCount.get())
        assertEquals(0, mockMessagingProvider.whatsAppCallCount.get())

        val storedLog = dao.getSmsLogByClientTransactionId(request.clientTransactionId)
        assertNotNull(storedLog)
        assertEquals("SENT", storedLog!!.deliveryStatus)
        assertEquals(request.globalId, storedLog.globalId)
        assertEquals(request.branchId, storedLog.branchId)
        assertEquals(request.recipientPhone, storedLog.recipientPhone)
        assertEquals(success.providerMessageId, storedLog.twilioSid)
    }

    // 2. Valid WhatsApp Dispatch
    @Test
    fun test02_ValidWhatsAppDispatch_SucceedsAndPersistsRecord() = runBlocking {
        val request = createValidRequest(channel = "WHATSAPP")
        val result = transportManager.executeOutboundMessageDispatch(request)

        assertTrue("Expected Success dispatch result", result is TransportDispatchResult.Success)
        val success = result as TransportDispatchResult.Success
        assertEquals("WHATSAPP", success.channel)
        assertEquals(MockMessagingProvider.PROVIDER_NAME, success.provider)
        assertEquals(0, mockMessagingProvider.smsCallCount.get())
        assertEquals(1, mockMessagingProvider.whatsAppCallCount.get())

        val storedLog = dao.getSmsLogByClientTransactionId(request.clientTransactionId)
        assertNotNull(storedLog)
        assertEquals("SENT", storedLog!!.deliveryStatus)
        assertEquals("WHATSAPP", storedLog.channel)
        assertEquals(success.providerMessageId, storedLog.twilioSid)
    }

    // 3. Unauthorized Recipient Rejected
    @Test
    fun test03_UnauthorizedRecipient_FailsClosedBeforeDispatch() = runBlocking {
        val request = createValidRequest(recipientPhone = unauthorizedPhone)

        try {
            transportManager.executeOutboundMessageDispatch(request)
            fail("Expected SecurityException for unauthorized recipient")
        } catch (e: SecurityException) {
            assertTrue(e.message!!.contains("not authorized"))
        }

        assertEquals(0, mockMessagingProvider.smsCallCount.get())
        assertEquals(0, mockMessagingProvider.whatsAppCallCount.get())
        val storedLog = dao.getSmsLogByClientTransactionId(request.clientTransactionId)
        assertNull("Log should not be persisted when recipient authorization fails", storedLog)
    }

    // 4. Cross-Branch Recipient Rejected
    @Test
    fun test04_CrossBranchRecipient_FailsClosed() = runBlocking {
        // Customer validPhoneB belongs to Branch B, but dispatch requested from Branch A
        val request = createValidRequest(branchId = branchA, recipientPhone = validPhoneB)

        try {
            transportManager.executeOutboundMessageDispatch(request)
            fail("Expected SecurityException for cross-branch recipient")
        } catch (e: SecurityException) {
            assertTrue(e.message!!.contains("not authorized for branch $branchA"))
        }

        assertEquals(0, mockMessagingProvider.smsCallCount.get())
        val storedLog = dao.getSmsLogByClientTransactionId(request.clientTransactionId)
        assertNull(storedLog)
    }

    // 5. Unapproved Actor / Cross-Branch Actor Rejected
    @Test
    fun test05_UnauthorizedActor_FailsClosed() = runBlocking {
        // User B has access to Branch B, not Branch A
        val request = createValidRequest(branchId = branchA, userUid = userB)

        try {
            transportManager.executeOutboundMessageDispatch(request)
            fail("Expected SecurityException when unauthorized actor attempts status transaction in branch")
        } catch (e: Exception) {
            // Either SecurityException in initiate or status update
            assertTrue(e is SecurityException || e is IllegalArgumentException)
        }

        val outbox = dao.getOutboxRecordByClientTxId(request.clientTransactionId)
        assertNull("Outbox record must not be committed for unauthorized actor", outbox)
    }

    // 6. AI-Generated Recipient or Arbitrary Numbers Rejected
    @Test
    fun test06_ArbitraryPhoneNumber_RejectedWithoutCustomerEntity() = runBlocking {
        val arbitraryNumber = "+19998887777"
        val request = createValidRequest(recipientPhone = arbitraryNumber)

        try {
            transportManager.executeOutboundMessageDispatch(request)
            fail("Arbitrary non-registered phone number must be rejected")
        } catch (e: SecurityException) {
            assertTrue(e.message!!.contains("not authorized"))
        }
        assertEquals(0, mockMessagingProvider.smsCallCount.get())
    }

    // 7. Invalid Blank Phone Number Rejected
    @Test
    fun test07_InvalidBlankPhone_FailsValidation() {
        try {
            OutboundMessageRequest(
                globalId = "MSG_123",
                clientTransactionId = "TX_123",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "   ",
                messageContent = "Test"
            )
            fail("Expected IllegalArgumentException for blank recipient phone")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("recipientPhone cannot be blank"))
        }
    }

    // 8. Provider Authentication Failure Classification
    @Test
    fun test08_ProviderAuthenticationFailure_ClassifiedCorrectly() = runBlocking {
        mockMessagingProvider.simulatedBehavior = MockMessagingProvider.SimulatedBehavior.AUTHENTICATION_FAILURE
        val request = createValidRequest()

        val result = transportManager.executeOutboundMessageDispatch(request)
        assertTrue(result is TransportDispatchResult.Failed)
        val failed = result as TransportDispatchResult.Failed
        assertFalse(failed.isRetryable)
        assertEquals(MessagingErrorCategory.AUTHENTICATION_FAILURE, failed.errorCategory)

        val log = dao.getSmsLogByClientTransactionId(request.clientTransactionId)
        assertNotNull(log)
        assertEquals("FAILED", log!!.deliveryStatus)
    }

    // 9. Provider Timeout Classification
    @Test
    fun test09_ProviderTimeout_ClassifiedAsRetryable() = runBlocking {
        mockMessagingProvider.simulatedBehavior = MockMessagingProvider.SimulatedBehavior.TIMEOUT
        val request = createValidRequest()

        val result = transportManager.executeOutboundMessageDispatch(request)
        assertTrue(result is TransportDispatchResult.Failed)
        val failed = result as TransportDispatchResult.Failed
        assertTrue(failed.isRetryable)
        assertEquals(MessagingErrorCategory.NETWORK_FAILURE, failed.errorCategory)

        val log = dao.getSmsLogByClientTransactionId(request.clientTransactionId)
        assertNotNull(log)
        assertEquals("TRANSIENT_FAILED", log!!.deliveryStatus)
    }

    // 10. Provider 429 Rate Limit Classification
    @Test
    fun test10_ProviderRateLimit_ClassifiedAsRetryableRateLimited() = runBlocking {
        mockMessagingProvider.simulatedBehavior = MockMessagingProvider.SimulatedBehavior.RATE_LIMIT
        val request = createValidRequest()

        val result = transportManager.executeOutboundMessageDispatch(request)
        assertTrue(result is TransportDispatchResult.Failed)
        val failed = result as TransportDispatchResult.Failed
        assertTrue(failed.isRetryable)
        assertEquals(MessagingErrorCategory.RATE_LIMITED, failed.errorCategory)

        val log = dao.getSmsLogByClientTransactionId(request.clientTransactionId)
        assertNotNull(log)
        assertEquals("TRANSIENT_FAILED", log!!.deliveryStatus)
    }

    // 11. Provider 5xx Server Error Classification
    @Test
    fun test11_ProviderServerError_ClassifiedAsTemporaryFailure() = runBlocking {
        mockMessagingProvider.simulatedBehavior = MockMessagingProvider.SimulatedBehavior.TRANSIENT_FAILURE
        val request = createValidRequest()

        val result = transportManager.executeOutboundMessageDispatch(request)
        assertTrue(result is TransportDispatchResult.Failed)
        val failed = result as TransportDispatchResult.Failed
        assertTrue(failed.isRetryable)
        assertEquals(MessagingErrorCategory.TEMPORARY_PROVIDER_FAILURE, failed.errorCategory)
    }

    // 12. Permanent Provider Failure Classification
    @Test
    fun test12_PermanentProviderFailure_NonRetryableTerminal() = runBlocking {
        mockMessagingProvider.simulatedBehavior = MockMessagingProvider.SimulatedBehavior.PERMANENT_FAILURE
        val request = createValidRequest()

        val result = transportManager.executeOutboundMessageDispatch(request)
        assertTrue(result is TransportDispatchResult.Failed)
        val failed = result as TransportDispatchResult.Failed
        assertFalse(failed.isRetryable)
        assertEquals(MessagingErrorCategory.PERMANENT_PROVIDER_FAILURE, failed.errorCategory)

        val log = dao.getSmsLogByClientTransactionId(request.clientTransactionId)
        assertNotNull(log)
        assertEquals("FAILED", log!!.deliveryStatus)
    }

    // 13. Successful Provider Response Mapping
    @Test
    fun test13_SuccessfulProviderResponse_MapsProviderMessageId() = runBlocking {
        val request = createValidRequest()
        val result = transportManager.executeOutboundMessageDispatch(request)

        assertTrue(result is TransportDispatchResult.Success)
        val success = result as TransportDispatchResult.Success
        assertTrue(success.providerMessageId.startsWith("MOCK_SMS_"))

        val log = dao.getSmsLogByClientTransactionId(request.clientTransactionId)
        assertNotNull(log)
        assertEquals(success.providerMessageId, log!!.twilioSid)
    }

    // 14. Provider Message ID Persisted in Outbox Record
    @Test
    fun test14_ProviderMessageIdPersisted_InOutboxAndLog() = runBlocking {
        val request = createValidRequest()
        val result = transportManager.executeOutboundMessageDispatch(request)
        val success = result as TransportDispatchResult.Success

        val log = dao.getSmsLogByClientTransactionId(request.clientTransactionId)
        assertNotNull(log)
        assertEquals(success.providerMessageId, log!!.twilioSid)

        val outbox = dao.getOutboxRecordByClientTxId(request.clientTransactionId)
        assertNotNull(outbox)
        assertEquals("OUTBOUND_MESSAGE", outbox!!.entityType)
        assertEquals(request.globalId, outbox.entityId)
    }

    // 15. Delivery State Progression (QUEUED -> SENT -> DELIVERED)
    @Test
    fun test15_DeliveryStateProgression_Reconciliation() = runBlocking {
        val request = createValidRequest()
        val result = transportManager.executeOutboundMessageDispatch(request) as TransportDispatchResult.Success

        val log = dao.getSmsLogByClientTransactionId(request.clientTransactionId)!!
        assertEquals("SENT", log.deliveryStatus)

        // Remote status transitions to DELIVERED
        mockMessagingProvider.setExplicitStatus(
            result.providerMessageId,
            DeliveryStatusResult.StatusKnown(
                providerMessageId = result.providerMessageId,
                status = "DELIVERED",
                rawStatus = "delivered",
                isTerminal = true
            )
        )

        val reconcileResult = transportManager.reconcileDeliveryStatus(log.id, userA, branchA)
        assertTrue(reconcileResult is DeliveryStatusResult.StatusKnown)
        assertEquals("DELIVERED", (reconcileResult as DeliveryStatusResult.StatusKnown).status)

        val updatedLog = dao.getSmsLogById(log.id)!!
        assertEquals("DELIVERED", updatedLog.deliveryStatus)
    }

    // 16. Terminal State Monotonicity (DELIVERED cannot regress to QUEUED or FAILED)
    @Test
    fun test16_TerminalStateMonotonicity_Preserved() = runBlocking {
        val request = createValidRequest()
        val result = transportManager.executeOutboundMessageDispatch(request) as TransportDispatchResult.Success
        val log = dao.getSmsLogByClientTransactionId(request.clientTransactionId)!!

        // Transition to terminal DELIVERED
        dao.executeOutboundMessageStatusUpdateTransaction(
            id = log.id,
            newStatus = "DELIVERED",
            providerMessageId = result.providerMessageId,
            errorMessage = null,
            isRetryAttempt = false,
            clientTransactionId = "TX_STATUS_DELIVERED_${UUID.randomUUID()}",
            branchId = branchA,
            userUid = userA
        )

        val deliveredLog = dao.getSmsLogById(log.id)!!
        assertEquals("DELIVERED", deliveredLog.deliveryStatus)

        // Attempt regression to QUEUED
        dao.executeOutboundMessageStatusUpdateTransaction(
            id = log.id,
            newStatus = "QUEUED",
            providerMessageId = result.providerMessageId,
            errorMessage = null,
            isRetryAttempt = false,
            clientTransactionId = "TX_STATUS_QUEUED_REGRESS_${UUID.randomUUID()}",
            branchId = branchA,
            userUid = userA
        )

        val stillDeliveredLog = dao.getSmsLogById(log.id)!!
        assertEquals("Terminal state DELIVERED must not regress", "DELIVERED", stillDeliveredLog.deliveryStatus)
    }

    // 17. Duplicate Dispatch Prevention (Durable Idempotency)
    @Test
    fun test17_DuplicateDispatchPrevention_ReplayReturnsExistingResult() = runBlocking {
        val request = createValidRequest()
        val result1 = transportManager.executeOutboundMessageDispatch(request)
        assertEquals(1, mockMessagingProvider.smsCallCount.get())

        // Replaying the exact same request
        val result2 = transportManager.executeOutboundMessageDispatch(request)
        assertEquals(1, mockMessagingProvider.smsCallCount.get()) // No duplicate provider invocation
        assertTrue(result2 is TransportDispatchResult.Success)
        assertEquals((result1 as TransportDispatchResult.Success).providerMessageId, (result2 as TransportDispatchResult.Success).providerMessageId)
    }

    // 18. Retry Does Not Duplicate Logical Message Entity
    @Test
    fun test18_RetryDoesNotDuplicateEntity_BoundedRetries() = runBlocking {
        mockMessagingProvider.simulatedBehavior = MockMessagingProvider.SimulatedBehavior.TRANSIENT_FAILURE
        val request = createValidRequest()
        transportManager.executeOutboundMessageDispatch(request)

        val initialLog = dao.getSmsLogByClientTransactionId(request.clientTransactionId)!!
        assertEquals("TRANSIENT_FAILED", initialLog.deliveryStatus)

        // Now provider recovers
        mockMessagingProvider.simulatedBehavior = MockMessagingProvider.SimulatedBehavior.SUCCESS
        val retryResult = transportManager.retryTransientFailure(initialLog.id, maxRetries = 3, userUid = userA, branchId = branchA)

        assertTrue(retryResult is TransportDispatchResult.Success)
        val allLogs = dao.getAllSmsLogs().first()
        assertEquals("Exactly 1 database row should exist for this logical message", 1, allLogs.size)
        assertEquals("SENT", allLogs[0].deliveryStatus)
        assertEquals(1, allLogs[0].retryCount)
    }

    // 19. Max Retries Limit Caps and Transitions to FAILED
    @Test
    fun test19_MaxRetriesExceeded_TransitionsToTerminalFailed() = runBlocking {
        mockMessagingProvider.simulatedBehavior = MockMessagingProvider.SimulatedBehavior.TRANSIENT_FAILURE
        val request = createValidRequest()
        transportManager.executeOutboundMessageDispatch(request)
        val initialLog = dao.getSmsLogByClientTransactionId(request.clientTransactionId)!!

        // Retry with maxRetries = 0 (immediately exceeds)
        val retryResult = transportManager.retryTransientFailure(initialLog.id, maxRetries = 0, userUid = userA, branchId = branchA)
        assertTrue(retryResult is TransportDispatchResult.Failed)

        val log = dao.getSmsLogById(initialLog.id)!!
        assertEquals("FAILED", log.deliveryStatus)
    }

    // 20. AI Boundary: CarefluxAIEngine has ZERO Dispatch Authority
    @Test
    fun test20_AIBoundary_EngineCannotDirectlyInvokeMessagingProvider() {
        val engineMethods = CarefluxAIEngine::class.java.declaredMethods
        for (method in engineMethods) {
            val returnType = method.returnType.name
            assertFalse("AI Engine must not return TransportDispatchResult", returnType.contains("TransportDispatchResult"))
            assertFalse("AI Engine must not return OutboundMessageRequest", returnType.contains("OutboundMessageRequest"))
        }

        // Verify MockAIProvider has no messaging methods
        val aiProviderMethods = MockAIProvider::class.java.declaredMethods
        for (method in aiProviderMethods) {
            val name = method.name.lowercase()
            assertFalse("AI Provider must not have sendSms", name.contains("sendsms"))
            assertFalse("AI Provider must not have sendwhatsapp", name.contains("sendwhatsapp"))
            assertFalse("AI Provider must not have dispatch", name.contains("dispatch"))
        }
    }

    // 21. Credentials Absent In Tests Defaults Safely
    @Test
    fun test21_CredentialsAbsent_TwilioTransportFailsSafely() = runBlocking {
        val twilioTransport = TwilioMessagingTransport()
        val request = createValidRequest()

        // When BuildConfig credentials are blank / missing
        val result = twilioTransport.dispatchSms(request)
        assertTrue(result is TransportDispatchResult.Failed)
        val failed = result as TransportDispatchResult.Failed
        assertEquals(MessagingErrorCategory.AUTHENTICATION_FAILURE, failed.errorCategory)
        assertTrue(failed.error.contains("credentials unavailable") || failed.error.contains("Network Exception"))
    }

    // 22. Twilio Error Classification Determinism
    @Test
    fun test22_TwilioErrorClassification_Deterministic() {
        val transport = TwilioMessagingTransport()
        assertEquals(MessagingErrorCategory.AUTHENTICATION_FAILURE, transport.classifyTwilioError(20003, "Auth failed"))
        assertEquals(MessagingErrorCategory.INVALID_RECIPIENT, transport.classifyTwilioError(21211, "Invalid number"))
        assertEquals(MessagingErrorCategory.RATE_LIMITED, transport.classifyTwilioError(429, "Too many requests"))
        assertEquals(MessagingErrorCategory.TEMPORARY_PROVIDER_FAILURE, transport.classifyTwilioError(500, "Server error"))
        assertEquals(MessagingErrorCategory.POLICY_REJECTED, transport.classifyTwilioError(63001, "Channel not approved"))
        assertEquals(MessagingErrorCategory.PERMANENT_PROVIDER_FAILURE, transport.classifyTwilioError(400, "Bad request"))
    }

    // 23. Shared Abstraction Between SMS and WhatsApp
    @Test
    fun test23_SMSAndWhatsApp_ShareGatewayAbstraction() = runBlocking {
        val smsRequest = createValidRequest(channel = "SMS")
        val waRequest = createValidRequest(channel = "WHATSAPP")

        val gateway: MessagingTransportGateway = mockMessagingProvider

        val smsResult = gateway.dispatchSms(smsRequest)
        val waResult = gateway.dispatchWhatsApp(waRequest)

        assertTrue(smsResult is TransportDispatchResult.Success)
        assertTrue(waResult is TransportDispatchResult.Success)
        assertEquals("SMS", (smsResult as TransportDispatchResult.Success).channel)
        assertEquals("WHATSAPP", (waResult as TransportDispatchResult.Success).channel)
    }

    // 24. Auditability and Branch Isolation Preserved Across Dispatches
    @Test
    fun test24_AuditabilityAndBranchIsolation_Preserved() = runBlocking {
        val requestA = createValidRequest(branchId = branchA, userUid = userA, recipientPhone = validPhoneA)
        transportManager.executeOutboundMessageDispatch(requestA)

        val branchALogs = dao.getSmsLogsForBranch(branchA).first()
        val branchBLogs = dao.getSmsLogsForBranch(branchB).first()

        assertEquals(1, branchALogs.size)
        assertEquals(0, branchBLogs.size)
        assertEquals(userA, branchALogs[0].originatingUserUid)
        assertEquals(branchA, branchALogs[0].branchId)
    }

    // =========================================================================
    // Phase 27.22A Remediation Tests
    // =========================================================================

    // 25. Production BODY Logging Disabled
    @Test
    fun test25_ProductionBodyLogging_Disabled() {
        assertNotEquals(
            "BODY logging must not be enabled in production/release client",
            okhttp3.logging.HttpLoggingInterceptor.Level.BODY,
            TwilioRetrofitClient.loggingLevel
        )
    }

    // 26. WhatsApp Template ContentSid & ContentVariables Transmitted
    @Test
    fun test26_WhatsAppTemplate_TransmittedCorrectly() = runBlocking {
        val templateSid = "HXfe5ab5f00277942d4d4200328b4d403c"
        val templateVars = "{\"1\":\"Jane Doe\",\"2\":\"Amoxicillin 500mg\"}"
        val uuid = UUID.randomUUID().toString()

        val request = OutboundMessageRequest(
            globalId = "MSG_WA_TMPL_$uuid",
            clientTransactionId = "TX_WA_TMPL_$uuid",
            branchId = branchA,
            originatingUserUid = userA,
            recipientPhone = validPhoneA,
            messageContent = "Jane Doe: Your refill for Amoxicillin 500mg is ready.",
            channel = "WHATSAPP",
            messageType = "Refill Template",
            templateContentSid = templateSid,
            templateVariablesJson = templateVars
        )

        val result = transportManager.executeOutboundMessageDispatch(request)
        assertTrue("Dispatch should succeed", result is TransportDispatchResult.Success)
        assertEquals(1, mockMessagingProvider.whatsAppCallCount.get())

        val dispatchedReq = mockMessagingProvider.dispatchedWhatsAppRequests.first()
        assertEquals(templateSid, dispatchedReq.templateContentSid)
        assertEquals(templateVars, dispatchedReq.templateVariablesJson)
    }

    // 27. Malformed WhatsApp Template Variables Rejected (Fail Closed)
    @Test
    fun test27_MalformedTemplateVariables_RejectedFailsClosed() = runBlocking {
        val malformedJson = "{not_valid_json: 123"
        val uuid = UUID.randomUUID().toString()

        val request = OutboundMessageRequest(
            globalId = "MSG_WA_MALFORMED_$uuid",
            clientTransactionId = "TX_WA_MALFORMED_$uuid",
            branchId = branchA,
            originatingUserUid = userA,
            recipientPhone = validPhoneA,
            messageContent = "Test message content",
            channel = "WHATSAPP",
            messageType = "Refill Template",
            templateContentSid = "HX1234567890",
            templateVariablesJson = malformedJson
        )

        val result = transportManager.executeOutboundMessageDispatch(request)
        assertTrue("Dispatch with malformed JSON variables must fail closed", result is TransportDispatchResult.Failed)
        val failed = result as TransportDispatchResult.Failed
        assertEquals("MALFORMED_TEMPLATE_VARIABLES", failed.errorCode)
        assertFalse(failed.isRetryable)
        assertEquals(MessagingErrorCategory.PERMANENT_PROVIDER_FAILURE, failed.errorCategory)
    }

    // 28. WhatsApp Template Metadata Survives Room & Outbox Persistence
    @Test
    fun test28_WhatsAppTemplateMetadata_SurvivesPersistence() = runBlocking {
        val templateSid = "HX_PERSIST_TEST_01"
        val templateVars = "{\"patient\":\"John Smith\",\"rx\":\"Metformin\"}"
        val uuid = UUID.randomUUID().toString()

        val request = OutboundMessageRequest(
            globalId = "MSG_WA_PERSIST_$uuid",
            clientTransactionId = "TX_WA_PERSIST_$uuid",
            branchId = branchA,
            originatingUserUid = userA,
            recipientPhone = validPhoneA,
            messageContent = "John Smith: Metformin ready",
            channel = "WHATSAPP",
            templateContentSid = templateSid,
            templateVariablesJson = templateVars
        )

        transportManager.executeOutboundMessageDispatch(request)

        val storedLog = dao.getSmsLogByClientTransactionId(request.clientTransactionId)
        assertNotNull(storedLog)
        assertEquals(templateSid, storedLog!!.templateContentSid)
        assertEquals(templateVars, storedLog.templateVariablesJson)

        val outbox = dao.getOutboxRecordByClientTxId(request.clientTransactionId)
        assertNotNull(outbox)
        val payload = org.json.JSONObject(outbox!!.payloadJson)
        assertEquals(templateSid, payload.optString("templateContentSid"))
        assertEquals(templateVars, payload.optString("templateVariablesJson"))
    }

    // 29. WhatsApp Template Metadata Survives Retry Without Degrading to Plain Body
    @Test
    fun test29_WhatsAppTemplateMetadata_SurvivesRetry() = runBlocking {
        mockMessagingProvider.simulatedBehavior = MockMessagingProvider.SimulatedBehavior.TRANSIENT_FAILURE
        val templateSid = "HX_RETRY_TEST_01"
        val templateVars = "{\"1\":\"Alice\",\"2\":\"Atorvastatin\"}"
        val uuid = UUID.randomUUID().toString()

        val request = OutboundMessageRequest(
            globalId = "MSG_WA_RETRY_$uuid",
            clientTransactionId = "TX_WA_RETRY_$uuid",
            branchId = branchA,
            originatingUserUid = userA,
            recipientPhone = validPhoneA,
            messageContent = "Alice: Atorvastatin ready",
            channel = "WHATSAPP",
            templateContentSid = templateSid,
            templateVariablesJson = templateVars
        )

        transportManager.executeOutboundMessageDispatch(request)

        val initialLog = dao.getSmsLogByClientTransactionId(request.clientTransactionId)!!
        assertEquals("TRANSIENT_FAILED", initialLog.deliveryStatus)
        assertEquals(templateSid, initialLog.templateContentSid)
        assertEquals(templateVars, initialLog.templateVariablesJson)

        // Clear provider history and set to SUCCESS
        mockMessagingProvider.reset()
        mockMessagingProvider.simulatedBehavior = MockMessagingProvider.SimulatedBehavior.SUCCESS

        val retryResult = transportManager.retryTransientFailure(initialLog.id, maxRetries = 3, userUid = userA, branchId = branchA)
        assertTrue(retryResult is TransportDispatchResult.Success)
        assertEquals(1, mockMessagingProvider.whatsAppCallCount.get())

        val retriedRequest = mockMessagingProvider.dispatchedWhatsAppRequests.first()
        assertEquals("Retried request must retain templateContentSid", templateSid, retriedRequest.templateContentSid)
        assertEquals("Retried request must retain templateVariablesJson", templateVars, retriedRequest.templateVariablesJson)

        val retriedLog = dao.getSmsLogById(initialLog.id)!!
        assertEquals("SENT", retriedLog.deliveryStatus)
        assertEquals(templateSid, retriedLog.templateContentSid)
        assertEquals(templateVars, retriedLog.templateVariablesJson)
    }

    // 30. Missing Twilio Configuration Fails Closed Without Hardcoded Defaults
    @Test
    fun test30_MissingTwilioConfig_FailsClosed() = runBlocking {
        com.example.transport.server.TwilioServerConfig.resetForTesting()

        val twilioTransport = TwilioMessagingTransport()
        val smsReq = createValidRequest(channel = "SMS")
        val waReq = createValidRequest(channel = "WHATSAPP")

        val smsResult = twilioTransport.dispatchSms(smsReq)
        assertTrue(smsResult is TransportDispatchResult.Failed)
        val smsFailed = smsResult as TransportDispatchResult.Failed
        assertEquals(MessagingErrorCategory.AUTHENTICATION_FAILURE, smsFailed.errorCategory)

        val waResult = twilioTransport.dispatchWhatsApp(waReq)
        assertTrue(waResult is TransportDispatchResult.Failed)
        val waFailed = waResult as TransportDispatchResult.Failed
        assertEquals(MessagingErrorCategory.AUTHENTICATION_FAILURE, waFailed.errorCategory)
    }

    // 31. TwilioConstants Does Not Expose Privileged Credentials In Client
    @Test
    fun test31_TwilioConstants_NoPrivilegedCredentialsInClient() {
        TwilioConstants.resetConfig()
        // Verify client TwilioConstants has no privileged auth tokens
        val fields = TwilioConstants::class.java.declaredFields.map { it.name }
        assertFalse("TwilioConstants must not have AUTH_TOKEN field", fields.contains("AUTH_TOKEN"))
        assertFalse("TwilioConstants must not have API_KEY_SECRET field", fields.contains("API_KEY_SECRET"))
        assertFalse("TwilioConstants must not have ACCOUNT_SID field", fields.contains("ACCOUNT_SID"))
    }
}
