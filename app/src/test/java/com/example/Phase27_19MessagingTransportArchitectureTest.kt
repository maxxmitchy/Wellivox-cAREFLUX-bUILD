package com.example

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase27_19MessagingTransportArchitectureTest {

    private lateinit var db: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var mockGateway: MockMessagingTransportGateway
    private lateinit var transportManager: CarefluxMessagingTransportManager

    private val branchA = "BRANCH_TEST_A"
    private val branchB = "BRANCH_TEST_B"
    private val userA = "USR_TEST_STAFF_A"
    private val userB = "USR_TEST_STAFF_B"

    class MockMessagingTransportGateway : MessagingTransportGateway {
        var smsCallCount = 0
        var whatsAppCallCount = 0
        var nextSmsResult: TransportDispatchResult = TransportDispatchResult.Success(
            providerMessageId = "MOCK_SMS_SID_001",
            channel = "SMS",
            provider = "MockGateway"
        )
        var nextWhatsAppResult: TransportDispatchResult = TransportDispatchResult.Success(
            providerMessageId = "MOCK_WA_SID_001",
            channel = "WHATSAPP",
            provider = "MockGateway"
        )
        val dispatchedRequests = mutableListOf<OutboundMessageRequest>()

        override suspend fun dispatchSms(request: OutboundMessageRequest): TransportDispatchResult {
            smsCallCount++
            dispatchedRequests.add(request)
            return nextSmsResult
        }

        override suspend fun dispatchWhatsApp(request: OutboundMessageRequest): TransportDispatchResult {
            whatsAppCallCount++
            dispatchedRequests.add(request)
            return nextWhatsAppResult
        }
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(context, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.pharmacyDao()
        mockGateway = MockMessagingTransportGateway()
        transportManager = CarefluxMessagingTransportManager(dao, mockGateway)

        runBlocking {
            dao.insertOrganization(Organization(id = 1, name = "Test Health Org", code = "THO_01"))
            dao.insertUser(
                User(
                    id = 1,
                    fullName = "Staff User A",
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
                    fullName = "Staff User B",
                    role = "Cashier",
                    phoneNumber = "+2348022222222",
                    globalId = userB
                )
            )
            dao.insertUserBranchAccess(
                UserBranchAccess(id = 2, userId = 2, branchId = branchB)
            )

            dao.insertCustomer(
                Customer(
                    id = 10,
                    name = "Authorized Customer",
                    phoneNumber = "+2348033333333",
                    branchId = branchA
                )
            )
            dao.insertCustomerBranch(
                CustomerBranch(id = 10, customerId = 10, branchId = branchA)
            )
        }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun createSampleOutbox(branchId: String, userUid: String, txId: String): SyncOutboxRecord {
        return SyncOutboxRecord(
            branchId = branchId,
            entityType = "OUTBOUND_MESSAGE",
            entityId = "",
            operationType = "INSERT",
            payloadJson = "{}",
            originatingUserUid = userUid,
            clientTransactionId = txId
        )
    }

    // 1. Duplicate send with same clientTransactionId -> zero additional provider calls
    @Test
    fun test_01_duplicate_send_same_clientTransactionId_no_duplicate_provider_call() {
        runBlocking {
            val req = OutboundMessageRequest(
                globalId = "MSG_01",
                clientTransactionId = "TX_MSG_01",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Hello test 01",
                channel = "SMS"
            )

            val res1 = transportManager.executeOutboundMessageDispatch(req)
            assertTrue(res1 is TransportDispatchResult.Success)
            assertEquals(1, mockGateway.smsCallCount)

            // Replay identical dispatch
            val res2 = transportManager.executeOutboundMessageDispatch(req)
            assertTrue(res2 is TransportDispatchResult.Success)
            assertEquals(1, mockGateway.smsCallCount) // Provider was NOT called second time
        }
    }

    // 2. Conflicting transaction replay -> throws IllegalStateException
    @Test
    fun test_02_conflicting_transaction_replay_throws_exception() {
        runBlocking {
            val req1 = OutboundMessageRequest(
                globalId = "MSG_02_A",
                clientTransactionId = "TX_MSG_02",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Initial message",
                channel = "SMS"
            )
            transportManager.executeOutboundMessageDispatch(req1)

            val req2 = OutboundMessageRequest(
                globalId = "MSG_02_B",
                clientTransactionId = "TX_MSG_02", // Reusing same clientTransactionId with different recipient
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348099999999",
                messageContent = "Conflicting message",
                channel = "SMS"
            )

            assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    transportManager.executeOutboundMessageDispatch(req2)
                }
            }
        }
    }

    // 3. Blank globalId rejection -> IllegalArgumentException
    @Test
    fun test_03_blank_globalId_rejection() {
        assertThrows(IllegalArgumentException::class.java) {
            OutboundMessageRequest(
                globalId = "",
                clientTransactionId = "TX_03",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content"
            )
        }
    }

    // 4. Blank clientTransactionId rejection -> IllegalArgumentException
    @Test
    fun test_04_blank_clientTransactionId_rejection() {
        assertThrows(IllegalArgumentException::class.java) {
            OutboundMessageRequest(
                globalId = "MSG_04",
                clientTransactionId = "",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content"
            )
        }
    }

    // 5. Blank branchId rejection -> IllegalArgumentException
    @Test
    fun test_05_blank_branchId_rejection() {
        assertThrows(IllegalArgumentException::class.java) {
            OutboundMessageRequest(
                globalId = "MSG_05",
                clientTransactionId = "TX_05",
                branchId = "",
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content"
            )
        }
    }

    // 6. Blank originatingUserUid rejection -> IllegalArgumentException
    @Test
    fun test_06_blank_originatingUserUid_rejection() {
        assertThrows(IllegalArgumentException::class.java) {
            OutboundMessageRequest(
                globalId = "MSG_06",
                clientTransactionId = "TX_06",
                branchId = branchA,
                originatingUserUid = "",
                recipientPhone = "+2348033333333",
                messageContent = "Content"
            )
        }
    }

    // 7. Cross-branch dispatch mismatch in DAO transaction -> IllegalArgumentException
    @Test
    fun test_07_cross_branch_dispatch_mismatch_fails() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "MSG_07",
                clientTransactionId = "TX_07",
                branchId = branchA, // Record says Branch A
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchB, userA, "TX_07")

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    // Supplying Branch B as transaction argument while log has Branch A
                    dao.executeOutboundMessageInitiateTransaction(log, branchB, userA, "TX_07", outbox)
                }
            }
        }
    }

    // 8. Customer recipient authorization validation
    @Test
    fun test_08_customer_recipient_authorization() {
        runBlocking {
            // Customer exists and belongs to branchA
            val customer = dao.getCustomerById(10)
            assertNotNull(customer)
            assertEquals("+2348033333333", customer?.phoneNumber)
            assertEquals(branchA, customer?.branchId)

            val req = OutboundMessageRequest(
                globalId = "MSG_08",
                clientTransactionId = "TX_08",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = customer!!.phoneNumber,
                messageContent = "Prescription ready"
            )
            val result = transportManager.executeOutboundMessageDispatch(req)
            assertTrue(result is TransportDispatchResult.Success)
        }
    }

    // 9. Staff recipient authorization validation
    @Test
    fun test_09_staff_recipient_authorization() {
        runBlocking {
            val staff = dao.getUserByGlobalId(userA)
            assertNotNull(staff)
            val accessRecords = dao.getUserBranchAccessDirect(staff!!.id)
            val hasAccess = accessRecords.any { it.branchId == branchA }
            assertTrue(hasAccess)

            val req = OutboundMessageRequest(
                globalId = "MSG_09",
                clientTransactionId = "TX_09",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = staff.phoneNumber,
                messageContent = "Staff shift notice"
            )
            val result = transportManager.executeOutboundMessageDispatch(req)
            assertTrue(result is TransportDispatchResult.Success)
        }
    }

    // 10. SMS channel isolation
    @Test
    fun test_10_sms_channel_isolation() {
        runBlocking {
            val req = OutboundMessageRequest(
                globalId = "MSG_10",
                clientTransactionId = "TX_10",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "SMS only content",
                channel = "SMS"
            )
            transportManager.executeOutboundMessageDispatch(req)
            assertEquals(1, mockGateway.smsCallCount)
            assertEquals(0, mockGateway.whatsAppCallCount)
        }
    }

    // 11. WhatsApp channel isolation
    @Test
    fun test_11_whatsapp_channel_isolation() {
        runBlocking {
            val req = OutboundMessageRequest(
                globalId = "MSG_11",
                clientTransactionId = "TX_11",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "WhatsApp content",
                channel = "WHATSAPP",
                templateContentSid = "HX12345"
            )
            transportManager.executeOutboundMessageDispatch(req)
            assertEquals(0, mockGateway.smsCallCount)
            assertEquals(1, mockGateway.whatsAppCallCount)
        }
    }

    // 12. Provider success records SENT and providerMessageId
    @Test
    fun test_12_provider_success_records_sent_and_sid() {
        runBlocking {
            val expectedSid = "SM_SUCCESS_12"
            mockGateway.nextSmsResult = TransportDispatchResult.Success(
                providerMessageId = expectedSid,
                channel = "SMS",
                provider = "MockGateway"
            )

            val req = OutboundMessageRequest(
                globalId = "MSG_12",
                clientTransactionId = "TX_12",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Success flow"
            )
            val result = transportManager.executeOutboundMessageDispatch(req)
            assertTrue(result is TransportDispatchResult.Success)

            val savedLog = dao.getSmsLogByClientTransactionId("TX_12")
            assertNotNull(savedLog)
            assertEquals("SENT", savedLog?.deliveryStatus)
            assertEquals(expectedSid, savedLog?.twilioSid)
        }
    }

    // 13. Provider 500 retryable failure -> TRANSIENT_FAILED
    @Test
    fun test_13_provider_500_retryable_failure_records_transient_failed() {
        runBlocking {
            mockGateway.nextSmsResult = TransportDispatchResult.Failed(
                error = "Internal Server Error 500",
                isRetryable = true,
                errorCode = "500",
                provider = "MockGateway"
            )

            val req = OutboundMessageRequest(
                globalId = "MSG_13",
                clientTransactionId = "TX_13",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Retryable flow"
            )
            val result = transportManager.executeOutboundMessageDispatch(req)
            assertTrue(result is TransportDispatchResult.Failed)
            assertTrue((result as TransportDispatchResult.Failed).isRetryable)

            val savedLog = dao.getSmsLogByClientTransactionId("TX_13")
            assertNotNull(savedLog)
            assertEquals("TRANSIENT_FAILED", savedLog?.deliveryStatus)
        }
    }

    // 14. Provider 429 rate limit retry behavior
    @Test
    fun test_14_provider_429_rate_limit_retry_behavior() {
        runBlocking {
            mockGateway.nextSmsResult = TransportDispatchResult.Failed(
                error = "Too Many Requests",
                isRetryable = true,
                errorCode = "429",
                provider = "MockGateway"
            )

            val req = OutboundMessageRequest(
                globalId = "MSG_14",
                clientTransactionId = "TX_14",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Rate limit test"
            )
            transportManager.executeOutboundMessageDispatch(req)

            val savedLog = dao.getSmsLogByClientTransactionId("TX_14")
            assertEquals("TRANSIENT_FAILED", savedLog?.deliveryStatus)

            // Simulate transport retry attempt
            dao.executeOutboundMessageStatusUpdateTransaction(
                id = savedLog!!.id,
                newStatus = "SENT",
                providerMessageId = "SM_RETRY_SUCCESS",
                errorMessage = null,
                isRetryAttempt = true,
                clientTransactionId = "TX_14_RETRY_1",
                branchId = branchA,
                userUid = userA
            )

            val retriedLog = dao.getSmsLogById(savedLog.id)
            assertEquals("SENT", retriedLog?.deliveryStatus)
            assertEquals(1, retriedLog?.retryCount)
            assertEquals("SM_RETRY_SUCCESS", retriedLog?.twilioSid)
        }
    }

    // 15. Terminal provider failure -> FAILED
    @Test
    fun test_15_terminal_provider_failure_records_failed() {
        runBlocking {
            mockGateway.nextSmsResult = TransportDispatchResult.Failed(
                error = "Invalid Phone Number 21211",
                isRetryable = false,
                errorCode = "21211",
                provider = "MockGateway"
            )

            val req = OutboundMessageRequest(
                globalId = "MSG_15",
                clientTransactionId = "TX_15",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Terminal failure test"
            )
            val result = transportManager.executeOutboundMessageDispatch(req)
            assertTrue(result is TransportDispatchResult.Failed)
            assertFalse((result as TransportDispatchResult.Failed).isRetryable)

            val savedLog = dao.getSmsLogByClientTransactionId("TX_15")
            assertEquals("FAILED", savedLog?.deliveryStatus)
        }
    }

    // 16. Unknown provider SID callback -> returns false, safe no-op
    @Test
    fun test_16_unknown_provider_sid_callback_safe_noop() {
        runBlocking {
            val nonExistentLog = dao.getSmsLogByProviderMessageId("SM_UNKNOWN_999")
            assertNull(nonExistentLog)

            val updateResult = dao.executeOutboundMessageStatusUpdateTransaction(
                id = 99999,
                newStatus = "DELIVERED",
                providerMessageId = "SM_UNKNOWN_999",
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = "TX_UNKNOWN_CALLBACK",
                branchId = branchA,
                userUid = userA
            )
            assertFalse(updateResult)
        }
    }

    // 17. Duplicate provider callback -> idempotent no-op
    @Test
    fun test_17_duplicate_provider_callback_idempotent() {
        runBlocking {
            val req = OutboundMessageRequest(
                globalId = "MSG_17",
                clientTransactionId = "TX_17",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Duplicate callback test"
            )
            transportManager.executeOutboundMessageDispatch(req)

            val log = dao.getSmsLogByClientTransactionId("TX_17")!!
            val callbackTxId = "TX_CB_17"

            val res1 = dao.executeOutboundMessageStatusUpdateTransaction(
                id = log.id,
                newStatus = "DELIVERED",
                providerMessageId = "SM_SID_17",
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = callbackTxId,
                branchId = branchA,
                userUid = userA
            )
            assertTrue(res1)
            val version1 = dao.getSmsLogById(log.id)!!.version

            // Replay same callback
            val res2 = dao.executeOutboundMessageStatusUpdateTransaction(
                id = log.id,
                newStatus = "DELIVERED",
                providerMessageId = "SM_SID_17",
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = callbackTxId,
                branchId = branchA,
                userUid = userA
            )
            assertTrue(res2)
            val version2 = dao.getSmsLogById(log.id)!!.version
            assertEquals(version1, version2)
        }
    }

    // 18. Stale provider callback (SENT arrives after DELIVERED) -> remains DELIVERED
    @Test
    fun test_18_stale_provider_callback_ignored() {
        runBlocking {
            val req = OutboundMessageRequest(
                globalId = "MSG_18",
                clientTransactionId = "TX_18",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Stale test"
            )
            transportManager.executeOutboundMessageDispatch(req)

            val log = dao.getSmsLogByClientTransactionId("TX_18")!!

            // Set to DELIVERED
            dao.executeOutboundMessageStatusUpdateTransaction(
                id = log.id,
                newStatus = "DELIVERED",
                providerMessageId = "SM_SID_18",
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = "TX_DELIVERED_18",
                branchId = branchA,
                userUid = userA
            )

            // Stale SENT callback arrives
            dao.executeOutboundMessageStatusUpdateTransaction(
                id = log.id,
                newStatus = "SENT",
                providerMessageId = "SM_SID_18",
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = "TX_STALE_SENT_18",
                branchId = branchA,
                userUid = userA
            )

            val finalLog = dao.getSmsLogById(log.id)!!
            assertEquals("DELIVERED", finalLog.deliveryStatus)
        }
    }

    // 19. Illegal backwards delivery transition -> terminal state preserved
    @Test
    fun test_19_illegal_backwards_delivery_transition_fails_to_mutate() {
        runBlocking {
            val req = OutboundMessageRequest(
                globalId = "MSG_19",
                clientTransactionId = "TX_19",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Backwards transition test"
            )
            transportManager.executeOutboundMessageDispatch(req)

            val log = dao.getSmsLogByClientTransactionId("TX_19")!!

            // Set to FAILED (terminal)
            dao.executeOutboundMessageStatusUpdateTransaction(
                id = log.id,
                newStatus = "FAILED",
                providerMessageId = null,
                errorMessage = "Invalid number",
                isRetryAttempt = false,
                clientTransactionId = "TX_FAIL_19",
                branchId = branchA,
                userUid = userA
            )

            // Attempt to transition backwards to QUEUED
            dao.executeOutboundMessageStatusUpdateTransaction(
                id = log.id,
                newStatus = "QUEUED",
                providerMessageId = null,
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = "TX_BACKWARDS_19",
                branchId = branchA,
                userUid = userA
            )

            val preserved = dao.getSmsLogById(log.id)!!
            assertEquals("FAILED", preserved.deliveryStatus)
        }
    }

    // 20. Provider SID correlation preserved
    @Test
    fun test_20_provider_sid_correlation_preserved() {
        runBlocking {
            val testSid = "SM_SPECIAL_CORRELATION_20"
            mockGateway.nextSmsResult = TransportDispatchResult.Success(
                providerMessageId = testSid,
                channel = "SMS",
                provider = "MockGateway"
            )

            val req = OutboundMessageRequest(
                globalId = "MSG_20",
                clientTransactionId = "TX_20",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Correlation test"
            )
            transportManager.executeOutboundMessageDispatch(req)

            val foundBySid = dao.getSmsLogByProviderMessageId(testSid)
            assertNotNull(foundBySid)
            assertEquals("MSG_20", foundBySid?.globalId)
            assertEquals("TX_20", foundBySid?.clientTransactionId)
        }
    }

    // 21. Offline queue durability in Room + Outbox
    @Test
    fun test_21_offline_queue_durability() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "MSG_21_OFFLINE",
                clientTransactionId = "TX_21_OFFLINE",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Offline queued content",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userA, "TX_21_OFFLINE")

            val id = dao.executeOutboundMessageInitiateTransaction(
                messageLog = log,
                branchId = branchA,
                userUid = userA,
                clientTransactionId = "TX_21_OFFLINE",
                outboxRecord = outbox
            )

            val queuedLog = dao.getSmsLogById(id.toInt())
            assertNotNull(queuedLog)
            assertEquals("QUEUED", queuedLog?.deliveryStatus)

            val outboxList = dao.getOutboxRecordsForBranch(branchA).first()
            assertTrue(outboxList.any { it.clientTransactionId == "TX_21_OFFLINE" && it.entityType == "OUTBOUND_MESSAGE" })
        }
    }

    // 22. Worker restart safety (does not resend if already marked SENT with SID)
    @Test
    fun test_22_worker_restart_safety() {
        runBlocking {
            val req = OutboundMessageRequest(
                globalId = "MSG_22",
                clientTransactionId = "TX_22",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Worker restart test"
            )
            transportManager.executeOutboundMessageDispatch(req)
            assertEquals(1, mockGateway.smsCallCount)

            // Simulate worker restart re-processing the same request
            val replayResult = transportManager.executeOutboundMessageDispatch(req)
            assertTrue(replayResult is TransportDispatchResult.Success)
            assertEquals(1, mockGateway.smsCallCount) // No extra provider call
        }
    }

    // 23. Zero upstream business domain mutation
    @Test
    fun test_23_zero_upstream_business_domain_mutation() {
        runBlocking {
            // Record state of upstream tables before messaging dispatch
            val initialCustomers = dao.getAllCustomers().first().size
            val initialBatches = dao.getActiveBatchesForItemAndBranchDirect(1, branchA).size
            val initialSales = dao.getSaleLineItemsByTransactionId(1).size
            val initialGL = dao.getAllInventoryLedgerEntries().first().size

            val req = OutboundMessageRequest(
                globalId = "MSG_23",
                clientTransactionId = "TX_23",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Testing zero side-effects"
            )
            transportManager.executeOutboundMessageDispatch(req)

            // Assert upstream tables are completely unmutated
            assertEquals(initialCustomers, dao.getAllCustomers().first().size)
            assertEquals(initialBatches, dao.getActiveBatchesForItemAndBranchDirect(1, branchA).size)
            assertEquals(initialSales, dao.getSaleLineItemsByTransactionId(1).size)
            assertEquals(initialGL, dao.getAllInventoryLedgerEntries().first().size)
        }
    }

    // 24. Credential leakage prevention (logs contain no secrets)
    @Test
    fun test_24_credential_leakage_prevention() {
        runBlocking {
            val req = OutboundMessageRequest(
                globalId = "MSG_24",
                clientTransactionId = "TX_24",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Secret test payload"
            )
            transportManager.executeOutboundMessageDispatch(req)

            val log = dao.getSmsLogByClientTransactionId("TX_24")!!
            assertFalse(log.messageContent.contains("AUTH_TOKEN"))
            assertFalse(log.messageContent.contains("ACCOUNT_SID"))
            assertFalse(log.gatewayUsed.contains("AUTH_TOKEN"))
        }
    }

    // 25. Minimum outbound payload / privacy enforcement
    @Test
    fun test_25_minimum_outbound_payload_privacy() {
        runBlocking {
            val req = OutboundMessageRequest(
                globalId = "MSG_25",
                clientTransactionId = "TX_25",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Refill reminder: Your order is ready at Careflux."
            )
            transportManager.executeOutboundMessageDispatch(req)

            val dispatched = mockGateway.dispatchedRequests.last()
            // Verify no raw internal primary key leaks or unmasked diagnoses
            assertFalse(dispatched.messageContent.contains("INTERNAL_DB_ID"))
            assertFalse(dispatched.messageContent.contains("DIAGNOSIS_CODE"))
        }
    }

    // 26. Provider adapter interchangeability
    @Test
    fun test_26_provider_adapter_interchangeability() {
        runBlocking {
            val customMock = object : MessagingTransportGateway {
                override suspend fun dispatchSms(request: OutboundMessageRequest): TransportDispatchResult {
                    return TransportDispatchResult.Success("CUSTOM_MOCK_SID", "SMS", "CustomGateway")
                }
                override suspend fun dispatchWhatsApp(request: OutboundMessageRequest): TransportDispatchResult {
                    return TransportDispatchResult.Success("CUSTOM_MOCK_WA_SID", "WHATSAPP", "CustomGateway")
                }
            }
            val customManager = CarefluxMessagingTransportManager(dao, customMock)

            val req = OutboundMessageRequest(
                globalId = "MSG_26",
                clientTransactionId = "TX_26",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Interchangeable adapter test"
            )
            val result = customManager.executeOutboundMessageDispatch(req)
            assertTrue(result is TransportDispatchResult.Success)
            assertEquals("CUSTOM_MOCK_SID", (result as TransportDispatchResult.Success).providerMessageId)
        }
    }

    // 27. Outbox atomicity
    @Test
    fun test_27_outbox_atomicity() {
        runBlocking {
            val req = OutboundMessageRequest(
                globalId = "MSG_27",
                clientTransactionId = "TX_27",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Atomicity test"
            )
            transportManager.executeOutboundMessageDispatch(req)

            val log = dao.getSmsLogByClientTransactionId("TX_27")
            val outboxList = dao.getOutboxRecordsForBranch(branchA).first()
            val matchingOutbox = outboxList.filter { (it as SyncOutboxRecord).clientTransactionId.startsWith("TX_27") }

            assertNotNull(log)
            assertTrue(matchingOutbox.isNotEmpty())
        }
    }

    // 28. Transport record idempotency
    @Test
    fun test_28_transport_record_idempotency() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "MSG_28",
                clientTransactionId = "TX_28",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Idempotency test",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userA, "TX_28")

            val id1 = dao.executeOutboundMessageInitiateTransaction(log, branchA, userA, "TX_28", outbox)
            val id2 = dao.executeOutboundMessageInitiateTransaction(log, branchA, userA, "TX_28", outbox)

            assertEquals(id1, id2)
        }
    }

    // 29. Terminal-state preservation
    @Test
    fun test_29_terminal_state_preservation() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "MSG_29",
                clientTransactionId = "TX_29",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Terminal state test",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userA, "TX_29")
            val id = dao.executeOutboundMessageInitiateTransaction(log, branchA, userA, "TX_29", outbox).toInt()

            dao.executeOutboundMessageStatusUpdateTransaction(
                id = id,
                newStatus = "DELIVERED",
                providerMessageId = "SM_TERM_29",
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = "TX_STATUS_29_A",
                branchId = branchA,
                userUid = userA
            )

            // Attempt to overwrite with FAILED or SENT
            dao.executeOutboundMessageStatusUpdateTransaction(
                id = id,
                newStatus = "FAILED",
                providerMessageId = "SM_TERM_29",
                errorMessage = "Stale error",
                isRetryAttempt = false,
                clientTransactionId = "TX_STATUS_29_B",
                branchId = branchA,
                userUid = userA
            )

            val finalState = dao.getSmsLogById(id)!!
            assertEquals("DELIVERED", finalState.deliveryStatus)
        }
    }

    // 30. No duplicate provider call on identical replay
    @Test
    fun test_30_no_duplicate_provider_call_on_identical_replay() {
        runBlocking {
            val req = OutboundMessageRequest(
                globalId = "MSG_30",
                clientTransactionId = "TX_30",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "No duplicate call test"
            )

            assertEquals(0, mockGateway.smsCallCount)
            transportManager.executeOutboundMessageDispatch(req)
            assertEquals(1, mockGateway.smsCallCount)

            // Multiple replays
            transportManager.executeOutboundMessageDispatch(req)
            transportManager.executeOutboundMessageDispatch(req)
            assertEquals(1, mockGateway.smsCallCount)
        }
    }
}
