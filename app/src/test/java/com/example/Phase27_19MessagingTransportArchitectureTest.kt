package com.example

import android.database.sqlite.SQLiteConstraintException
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
    private val userUnauthorized = "USR_TEST_UNAUTHORIZED"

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

        override suspend fun queryDeliveryStatus(providerMessageId: String): DeliveryStatusResult {
            return DeliveryStatusResult.StatusKnown(
                providerMessageId = providerMessageId,
                status = "SENT",
                rawStatus = "sent"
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

    // 1. globalId database uniqueness enforced by Room schema
    @Test
    fun test_01_globalId_database_uniqueness() {
        runBlocking {
            val log1 = OutboundSmsLog(
                id = 0,
                globalId = "MSG_UNIQUE_GLOBAL_01",
                clientTransactionId = "TX_UNIQUE_01_A",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "First record",
                deliveryStatus = "QUEUED"
            )
            val log2 = OutboundSmsLog(
                id = 0,
                globalId = "MSG_UNIQUE_GLOBAL_01", // duplicate globalId
                clientTransactionId = "TX_UNIQUE_01_B",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Second record with same globalId",
                deliveryStatus = "QUEUED"
            )

            dao.insertSmsLog(log1)

            assertThrows(SQLiteConstraintException::class.java) {
                runBlocking {
                    dao.insertSmsLog(log2)
                }
            }
        }
    }

    // 2. Duplicate globalId rejection in authoritative transaction
    @Test
    fun test_02_duplicate_globalId_rejection() {
        runBlocking {
            val log1 = OutboundSmsLog(
                globalId = "MSG_GLOBAL_02",
                clientTransactionId = "TX_02_A",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "First record",
                deliveryStatus = "QUEUED"
            )
            val outbox1 = createSampleOutbox(branchA, userA, "TX_02_A")
            dao.executeOutboundMessageInitiateTransaction(log1, branchA, userA, "TX_02_A", outbox1)

            val log2 = OutboundSmsLog(
                globalId = "MSG_GLOBAL_02", // same globalId
                clientTransactionId = "TX_02_B", // different transactionId
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Second record",
                deliveryStatus = "QUEUED"
            )
            val outbox2 = createSampleOutbox(branchA, userA, "TX_02_B")

            assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    dao.executeOutboundMessageInitiateTransaction(log2, branchA, userA, "TX_02_B", outbox2)
                }
            }
        }
    }

    // 3. Blank globalId rejection
    @Test
    fun test_03_blank_globalId_rejection() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "",
                clientTransactionId = "TX_03",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userA, "TX_03")

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    dao.executeOutboundMessageInitiateTransaction(log, branchA, userA, "TX_03", outbox)
                }
            }
        }
    }

    // 4. Blank clientTransactionId rejection
    @Test
    fun test_04_blank_clientTransactionId_rejection() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "MSG_04",
                clientTransactionId = "",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userA, "")

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    dao.executeOutboundMessageInitiateTransaction(log, branchA, userA, "", outbox)
                }
            }
        }
    }

    // 5. Identical initiation replay returns existing ID
    @Test
    fun test_05_identical_initiation_replay() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "MSG_05",
                clientTransactionId = "TX_05",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userA, "TX_05")

            val id1 = dao.executeOutboundMessageInitiateTransaction(log, branchA, userA, "TX_05", outbox)
            val id2 = dao.executeOutboundMessageInitiateTransaction(log, branchA, userA, "TX_05", outbox)

            assertEquals(id1, id2)
        }
    }

    // 6. Conflicting initiation replay fails
    @Test
    fun test_06_conflicting_initiation_replay() {
        runBlocking {
            val log1 = OutboundSmsLog(
                globalId = "MSG_06_A",
                clientTransactionId = "TX_06",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content 1",
                deliveryStatus = "QUEUED"
            )
            val outbox1 = createSampleOutbox(branchA, userA, "TX_06")
            dao.executeOutboundMessageInitiateTransaction(log1, branchA, userA, "TX_06", outbox1)

            val log2 = OutboundSmsLog(
                globalId = "MSG_06_B",
                clientTransactionId = "TX_06", // Same clientTransactionId but different globalId
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348011111111",
                messageContent = "Content 2",
                deliveryStatus = "QUEUED"
            )
            val outbox2 = createSampleOutbox(branchA, userA, "TX_06")

            assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    dao.executeOutboundMessageInitiateTransaction(log2, branchA, userA, "TX_06", outbox2)
                }
            }
        }
    }

    // 7. Outbox entityId uses globalId, not local integer ID
    @Test
    fun test_07_outbox_entityId_uses_globalId_not_local_integer_id() {
        runBlocking {
            val globalId = "MSG_07_GLOBAL_ID"
            val log = OutboundSmsLog(
                globalId = globalId,
                clientTransactionId = "TX_07",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userA, "TX_07")

            val insertedId = dao.executeOutboundMessageInitiateTransaction(log, branchA, userA, "TX_07", outbox)

            val outboxRecord = dao.getOutboxRecordByClientTxId("TX_07")
            assertNotNull(outboxRecord)
            assertEquals(globalId, outboxRecord?.entityId)
            assertNotEquals(insertedId.toString(), outboxRecord?.entityId)
        }
    }

    // 8. Deterministic status transaction ID
    @Test
    fun test_08_deterministic_status_transaction_id() {
        val txId1 = TransportIdentityDerivation.deriveStatusTransactionId("TX_ORIG_08", "SENT", 2L)
        val txId2 = TransportIdentityDerivation.deriveStatusTransactionId("TX_ORIG_08", "SENT", 2L)
        val txId3 = TransportIdentityDerivation.deriveStatusTransactionId("TX_ORIG_08", "FAILED", 2L)
        val txId4 = TransportIdentityDerivation.deriveStatusTransactionId("TX_ORIG_08", "SENT", 3L)

        assertEquals(txId1, txId2)
        assertNotEquals(txId1, txId3)
        assertNotEquals(txId1, txId4)
        assertTrue(txId1.startsWith("TX_STATUS_TX_ORIG_08_SENT_V2"))
    }

    // 9. Status replay does not increment version
    @Test
    fun test_09_status_replay_does_not_increment_version() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "MSG_09",
                clientTransactionId = "TX_09",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userA, "TX_09")
            val id = dao.executeOutboundMessageInitiateTransaction(log, branchA, userA, "TX_09", outbox).toInt()

            val statusTxId = TransportIdentityDerivation.deriveStatusTransactionId("TX_09", "SENT", 2L)

            val firstUpdate = dao.executeOutboundMessageStatusUpdateTransaction(
                id = id,
                newStatus = "SENT",
                providerMessageId = "SM_SID_09",
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = statusTxId,
                branchId = branchA,
                userUid = userA
            )
            assertTrue(firstUpdate)
            val version1 = dao.getSmsLogById(id)!!.version

            // Replay identical status update
            val replayUpdate = dao.executeOutboundMessageStatusUpdateTransaction(
                id = id,
                newStatus = "SENT",
                providerMessageId = "SM_SID_09",
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = statusTxId,
                branchId = branchA,
                userUid = userA
            )
            assertTrue(replayUpdate)
            val version2 = dao.getSmsLogById(id)!!.version

            assertEquals(version1, version2)
        }
    }

    // 10. Status replay does not create duplicate outbox
    @Test
    fun test_10_status_replay_does_not_create_duplicate_outbox() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "MSG_10",
                clientTransactionId = "TX_10",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userA, "TX_10")
            val id = dao.executeOutboundMessageInitiateTransaction(log, branchA, userA, "TX_10", outbox).toInt()

            val statusTxId = TransportIdentityDerivation.deriveStatusTransactionId("TX_10", "SENT", 2L)

            dao.executeOutboundMessageStatusUpdateTransaction(
                id = id,
                newStatus = "SENT",
                providerMessageId = "SM_SID_10",
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = statusTxId,
                branchId = branchA,
                userUid = userA
            )
            val count1 = dao.getOutboxRecordsForBranch(branchA).first().size

            dao.executeOutboundMessageStatusUpdateTransaction(
                id = id,
                newStatus = "SENT",
                providerMessageId = "SM_SID_10",
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = statusTxId,
                branchId = branchA,
                userUid = userA
            )
            val count2 = dao.getOutboxRecordsForBranch(branchA).first().size

            assertEquals(count1, count2)
        }
    }

    // 11. Conflicting status transaction replay fails closed
    @Test
    fun test_11_conflicting_status_transaction_replay_fails_closed() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "MSG_11",
                clientTransactionId = "TX_11",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userA, "TX_11")
            val id = dao.executeOutboundMessageInitiateTransaction(log, branchA, userA, "TX_11", outbox).toInt()

            val statusTxId = "TX_STATUS_REUSED_11"

            dao.executeOutboundMessageStatusUpdateTransaction(
                id = id,
                newStatus = "SENT",
                providerMessageId = "SM_SID_11",
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = statusTxId,
                branchId = branchA,
                userUid = userA
            )

            // Attempt to reuse same transaction ID for a different status mutation
            assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    dao.executeOutboundMessageStatusUpdateTransaction(
                        id = id,
                        newStatus = "FAILED",
                        providerMessageId = null,
                        errorMessage = "Different status error",
                        isRetryAttempt = false,
                        clientTransactionId = statusTxId,
                        branchId = branchA,
                        userUid = userA
                    )
                }
            }
        }
    }

    // 12. DELIVERED cannot regress to SENT
    @Test
    fun test_12_delivered_cannot_regress_to_sent() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "MSG_12",
                clientTransactionId = "TX_12",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userA, "TX_12")
            val id = dao.executeOutboundMessageInitiateTransaction(log, branchA, userA, "TX_12", outbox).toInt()

            dao.executeOutboundMessageStatusUpdateTransaction(
                id = id,
                newStatus = "DELIVERED",
                providerMessageId = "SM_12",
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = "TX_12_DELIV",
                branchId = branchA,
                userUid = userA
            )

            dao.executeOutboundMessageStatusUpdateTransaction(
                id = id,
                newStatus = "SENT",
                providerMessageId = "SM_12",
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = "TX_12_STALE_SENT",
                branchId = branchA,
                userUid = userA
            )

            val result = dao.getSmsLogById(id)!!
            assertEquals("DELIVERED", result.deliveryStatus)
        }
    }

    // 13. DELIVERED cannot regress to QUEUED
    @Test
    fun test_13_delivered_cannot_regress_to_queued() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "MSG_13",
                clientTransactionId = "TX_13",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userA, "TX_13")
            val id = dao.executeOutboundMessageInitiateTransaction(log, branchA, userA, "TX_13", outbox).toInt()

            dao.executeOutboundMessageStatusUpdateTransaction(
                id = id,
                newStatus = "DELIVERED",
                providerMessageId = "SM_13",
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = "TX_13_DELIV",
                branchId = branchA,
                userUid = userA
            )

            dao.executeOutboundMessageStatusUpdateTransaction(
                id = id,
                newStatus = "QUEUED",
                providerMessageId = null,
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = "TX_13_STALE_QUEUED",
                branchId = branchA,
                userUid = userA
            )

            val result = dao.getSmsLogById(id)!!
            assertEquals("DELIVERED", result.deliveryStatus)
        }
    }

    // 14. FAILED cannot regress to SENT
    @Test
    fun test_14_failed_cannot_regress_to_sent() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "MSG_14",
                clientTransactionId = "TX_14",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userA, "TX_14")
            val id = dao.executeOutboundMessageInitiateTransaction(log, branchA, userA, "TX_14", outbox).toInt()

            dao.executeOutboundMessageStatusUpdateTransaction(
                id = id,
                newStatus = "FAILED",
                providerMessageId = null,
                errorMessage = "Network Error",
                isRetryAttempt = false,
                clientTransactionId = "TX_14_FAIL",
                branchId = branchA,
                userUid = userA
            )

            dao.executeOutboundMessageStatusUpdateTransaction(
                id = id,
                newStatus = "SENT",
                providerMessageId = "SM_14",
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = "TX_14_STALE_SENT",
                branchId = branchA,
                userUid = userA
            )

            val result = dao.getSmsLogById(id)!!
            assertEquals("FAILED", result.deliveryStatus)
        }
    }

    // 15. FAILED cannot regress to QUEUED
    @Test
    fun test_15_failed_cannot_regress_to_queued() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "MSG_15",
                clientTransactionId = "TX_15",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userA, "TX_15")
            val id = dao.executeOutboundMessageInitiateTransaction(log, branchA, userA, "TX_15", outbox).toInt()

            dao.executeOutboundMessageStatusUpdateTransaction(
                id = id,
                newStatus = "FAILED",
                providerMessageId = null,
                errorMessage = "Network Error",
                isRetryAttempt = false,
                clientTransactionId = "TX_15_FAIL",
                branchId = branchA,
                userUid = userA
            )

            dao.executeOutboundMessageStatusUpdateTransaction(
                id = id,
                newStatus = "QUEUED",
                providerMessageId = null,
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = "TX_15_STALE_QUEUED",
                branchId = branchA,
                userUid = userA
            )

            val result = dao.getSmsLogById(id)!!
            assertEquals("FAILED", result.deliveryStatus)
        }
    }

    // 16. Identical terminal status replay is idempotent
    @Test
    fun test_16_identical_terminal_status_replay_is_idempotent() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "MSG_16",
                clientTransactionId = "TX_16",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userA, "TX_16")
            val id = dao.executeOutboundMessageInitiateTransaction(log, branchA, userA, "TX_16", outbox).toInt()

            val txId = "TX_16_TERM"
            val res1 = dao.executeOutboundMessageStatusUpdateTransaction(
                id = id,
                newStatus = "DELIVERED",
                providerMessageId = "SM_16",
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = txId,
                branchId = branchA,
                userUid = userA
            )
            assertTrue(res1)

            val res2 = dao.executeOutboundMessageStatusUpdateTransaction(
                id = id,
                newStatus = "DELIVERED",
                providerMessageId = "SM_16",
                errorMessage = null,
                isRetryAttempt = false,
                clientTransactionId = txId,
                branchId = branchA,
                userUid = userA
            )
            assertTrue(res2)

            val finalLog = dao.getSmsLogById(id)!!
            assertEquals("DELIVERED", finalLog.deliveryStatus)
        }
    }

    // 17. Unauthorized branch actor rejected
    @Test
    fun test_17_unauthorized_branch_actor_rejected() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "MSG_17",
                clientTransactionId = "TX_17",
                branchId = branchA,
                originatingUserUid = userUnauthorized,
                recipientPhone = "+2348033333333",
                messageContent = "Content",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userUnauthorized, "TX_17")

            assertThrows(SecurityException::class.java) {
                runBlocking {
                    dao.executeOutboundMessageInitiateTransaction(
                        messageLog = log,
                        branchId = branchA,
                        userUid = userUnauthorized,
                        clientTransactionId = "TX_17",
                        outboxRecord = outbox
                    )
                }
            }
        }
    }

    // 18. Authorized branch actor accepted
    @Test
    fun test_18_authorized_branch_actor_accepted() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "MSG_18",
                clientTransactionId = "TX_18",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userA, "TX_18")

            val id = dao.executeOutboundMessageInitiateTransaction(
                messageLog = log,
                branchId = branchA,
                userUid = userA,
                clientTransactionId = "TX_18",
                outboxRecord = outbox
            )
            assertTrue(id > 0)
        }
    }

    // 19. Cross-branch status mutation rejected
    @Test
    fun test_19_cross_branch_status_mutation_rejected() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "MSG_19",
                clientTransactionId = "TX_19",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Content",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userA, "TX_19")
            val id = dao.executeOutboundMessageInitiateTransaction(log, branchA, userA, "TX_19", outbox).toInt()

            // User B is only authorized for Branch B, trying to mutate Branch A record
            assertThrows(SecurityException::class.java) {
                runBlocking {
                    dao.executeOutboundMessageStatusUpdateTransaction(
                        id = id,
                        newStatus = "SENT",
                        providerMessageId = "SM_19",
                        errorMessage = null,
                        isRetryAttempt = false,
                        clientTransactionId = "TX_19_CROSS",
                        branchId = branchA,
                        userUid = userB // User B not authorized for Branch A
                    )
                }
            }
        }
    }

    // 20. Recipient authorization cannot be bypassed by arbitrary phone number
    @Test
    fun test_20_recipient_authorization_cannot_be_bypassed_by_arbitrary_phone_number() {
        runBlocking {
            val req = OutboundMessageRequest(
                globalId = "MSG_20",
                clientTransactionId = "TX_20",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348099999999", // Arbitrary unauthorized number
                messageContent = "Unauthorized dispatch",
                channel = "SMS"
            )

            assertThrows(SecurityException::class.java) {
                runBlocking {
                    transportManager.executeOutboundMessageDispatch(req)
                }
            }
        }
    }

    // 21. Provider message ID remains secondary correlation data
    @Test
    fun test_21_externalProvider_sid_remains_secondary_correlation_data() {
        runBlocking {
            val req = OutboundMessageRequest(
                globalId = "MSG_21_PRIMARY",
                clientTransactionId = "TX_21",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Provider message ID correlation test",
                channel = "SMS"
            )
            mockGateway.nextSmsResult = TransportDispatchResult.Success(
                providerMessageId = "SM_PROVIDER_ID_21",
                channel = "SMS",
                provider = "MockProvider"
            )

            transportManager.executeOutboundMessageDispatch(req)

            val log = dao.getSmsLogByClientTransactionId("TX_21")!!
            assertEquals("MSG_21_PRIMARY", log.globalId)
            assertEquals("SM_PROVIDER_ID_21", log.providerMessageId)
            // Primary key is auto-generated integer, globalId is Careflux identity, providerMessageId is external
            assertNotEquals("SM_PROVIDER_ID_21", log.globalId)
        }
    }

    // 22. Zero mutations to Inventory
    @Test
    fun test_22_zero_mutations_to_inventory() {
        runBlocking {
            val initialItems = dao.getAllInventoryItems().first().size
            val initialLedger = dao.getAllInventoryLedgerEntries().first().size

            val req = OutboundMessageRequest(
                globalId = "MSG_22",
                clientTransactionId = "TX_22",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Inventory zero-mutation test",
                channel = "SMS"
            )
            transportManager.executeOutboundMessageDispatch(req)

            assertEquals(initialItems, dao.getAllInventoryItems().first().size)
            assertEquals(initialLedger, dao.getAllInventoryLedgerEntries().first().size)
        }
    }

    // 23. Zero mutations to Finance
    @Test
    fun test_23_zero_mutations_to_finance() {
        runBlocking {
            val initialReceipts = dao.getAllReceipts().first().size

            val req = OutboundMessageRequest(
                globalId = "MSG_23",
                clientTransactionId = "TX_23",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Finance zero-mutation test",
                channel = "SMS"
            )
            transportManager.executeOutboundMessageDispatch(req)

            assertEquals(initialReceipts, dao.getAllReceipts().first().size)
        }
    }

    // 24. Zero mutations to Commerce
    @Test
    fun test_24_zero_mutations_to_commerce() {
        runBlocking {
            val initialSales = dao.getAllMedicationSales().first().size

            val req = OutboundMessageRequest(
                globalId = "MSG_24",
                clientTransactionId = "TX_24",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Commerce zero-mutation test",
                channel = "SMS"
            )
            transportManager.executeOutboundMessageDispatch(req)

            assertEquals(initialSales, dao.getAllMedicationSales().first().size)
        }
    }

    // 25. Zero mutations to Procurement
    @Test
    fun test_25_zero_mutations_to_procurement() {
        runBlocking {
            val initialBatches = dao.getAllInventoryBatches().first().size

            val req = OutboundMessageRequest(
                globalId = "MSG_25",
                clientTransactionId = "TX_25",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Procurement zero-mutation test",
                channel = "SMS"
            )
            transportManager.executeOutboundMessageDispatch(req)

            assertEquals(initialBatches, dao.getAllInventoryBatches().first().size)
        }
    }

    // 26. Zero mutations to Customer / Clinical
    @Test
    fun test_26_zero_mutations_to_customer_clinical() {
        runBlocking {
            val initialCustomers = dao.getAllCustomers().first().size
            val initialAlerts = dao.getAllCustomerAlerts().first().size

            val req = OutboundMessageRequest(
                globalId = "MSG_26",
                clientTransactionId = "TX_26",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Clinical zero-mutation test",
                channel = "SMS"
            )
            transportManager.executeOutboundMessageDispatch(req)

            assertEquals(initialCustomers, dao.getAllCustomers().first().size)
            assertEquals(initialAlerts, dao.getAllCustomerAlerts().first().size)
        }
    }

    // 27. Zero mutations to Operations / Tasks
    @Test
    fun test_27_zero_mutations_to_operations_tasks() {
        runBlocking {
            val initialTasks = dao.getAllOperationTasks().first().size

            val req = OutboundMessageRequest(
                globalId = "MSG_27",
                clientTransactionId = "TX_27",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Tasks zero-mutation test",
                channel = "SMS"
            )
            transportManager.executeOutboundMessageDispatch(req)

            assertEquals(initialTasks, dao.getAllOperationTasks().first().size)
        }
    }

    // 28. Offline initiation remains durable in Room + Outbox
    @Test
    fun test_28_offline_initiation_remains_durable() {
        runBlocking {
            val log = OutboundSmsLog(
                globalId = "MSG_28_OFFLINE",
                clientTransactionId = "TX_28_OFFLINE",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Offline content",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, userA, "TX_28_OFFLINE")

            val id = dao.executeOutboundMessageInitiateTransaction(log, branchA, userA, "TX_28_OFFLINE", outbox)
            val saved = dao.getSmsLogById(id.toInt())
            assertNotNull(saved)
            assertEquals("QUEUED", saved?.deliveryStatus)

            val outboxRecord = dao.getOutboxRecordByClientTxId("TX_28_OFFLINE")
            assertNotNull(outboxRecord)
            assertEquals("MSG_28_OFFLINE", outboxRecord?.entityId)
        }
    }

    // 29. Provider retry does not create duplicate business mutation
    @Test
    fun test_29_provider_retry_does_not_create_duplicate_business_mutation() {
        runBlocking {
            mockGateway.nextSmsResult = TransportDispatchResult.Failed(
                error = "Transient Network Error 503",
                isRetryable = true,
                errorCode = "503",
                provider = "MockGateway"
            )

            val req = OutboundMessageRequest(
                globalId = "MSG_29",
                clientTransactionId = "TX_29",
                branchId = branchA,
                originatingUserUid = userA,
                recipientPhone = "+2348033333333",
                messageContent = "Retry test",
                channel = "SMS"
            )
            val res1 = transportManager.executeOutboundMessageDispatch(req)
            assertTrue(res1 is TransportDispatchResult.Failed)

            val savedLog = dao.getSmsLogByClientTransactionId("TX_29")!!
            assertEquals("TRANSIENT_FAILED", savedLog.deliveryStatus)

            // Retry status update
            val retryTxId = TransportIdentityDerivation.deriveStatusTransactionId("TX_29", "SENT", 2L)
            dao.executeOutboundMessageStatusUpdateTransaction(
                id = savedLog.id,
                newStatus = "SENT",
                providerMessageId = "SM_PROVIDER_RETRY_29",
                errorMessage = null,
                isRetryAttempt = true,
                clientTransactionId = retryTxId,
                branchId = branchA,
                userUid = userA
            )

            val retriedLog = dao.getSmsLogById(savedLog.id)!!
            assertEquals("SENT", retriedLog.deliveryStatus)
            assertEquals(1, retriedLog.retryCount)
            assertEquals("SM_PROVIDER_RETRY_29", retriedLog.providerMessageId)
        }
    }

    // 30. Mock gateway remains interchangeable with Backend gateway
    @Test
    fun test_30_mock_gateway_remains_interchangeable_with_external_gateway() {
        val backendTransport = CarefluxBackendMessagingTransport()
        val mockTransport = MockMessagingTransportGateway()

        assertTrue(backendTransport is MessagingTransportGateway)
        assertTrue(mockTransport is MessagingTransportGateway)
    }

    // 31. Arbitrary SYSTEM_* prefix cannot bypass actor authorization
    @Test
    fun test_31_arbitrary_system_prefix_cannot_bypass_actor_authorization() {
        runBlocking {
            val fakeSystemActor = "SYSTEM_UNAUTHORIZED_CALLER"
            val log = OutboundSmsLog(
                globalId = "MSG_31_FAKE_SYS",
                clientTransactionId = "TX_31_SYS",
                branchId = branchA,
                originatingUserUid = fakeSystemActor,
                recipientPhone = "+2348033333333",
                messageContent = "Fake system dispatch attempt",
                deliveryStatus = "QUEUED"
            )
            val outbox = createSampleOutbox(branchA, fakeSystemActor, "TX_31_SYS")

            assertThrows(SecurityException::class.java) {
                runBlocking {
                    dao.executeOutboundMessageInitiateTransaction(
                        messageLog = log,
                        branchId = branchA,
                        userUid = fakeSystemActor,
                        clientTransactionId = "TX_31_SYS",
                        outboxRecord = outbox
                    )
                }
            }
        }
    }

    // 32. Explicitly recognized system actors are authorized for transport
    @Test
    fun test_32_recognized_system_actors_authorized_for_transport() {
        runBlocking {
            val legitimateSystemActor = "SYSTEM_MESSAGING_TRANSPORT"
            val isAuth = dao.isMessagingActorAuthorizedForBranch(legitimateSystemActor, branchA)
            assertTrue(isAuth)
        }
    }

    // 33. Cross-branch recipient isolation
    @Test
    fun test_33_cross_branch_recipient_isolation() {
        runBlocking {
            // Customer is on branch B only
            dao.insertCustomer(
                Customer(
                    id = 20,
                    name = "Branch B Customer Only",
                    phoneNumber = "+2348077777777",
                    branchId = branchB
                )
            )
            dao.insertCustomerBranch(
                CustomerBranch(id = 20, customerId = 20, branchId = branchB)
            )

            // Attempt to dispatch to Branch B customer from Branch A
            val req = OutboundMessageRequest(
                globalId = "MSG_33_CROSS",
                clientTransactionId = "TX_33_CROSS",
                branchId = branchA, // Branch A
                originatingUserUid = userA,
                recipientPhone = "+2348077777777", // Branch B customer
                messageContent = "Cross branch recipient attempt",
                channel = "SMS"
            )

            assertThrows(SecurityException::class.java) {
                runBlocking {
                    transportManager.executeOutboundMessageDispatch(req)
                }
            }
        }
    }
}
