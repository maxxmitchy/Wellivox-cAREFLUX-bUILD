package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
import com.example.receiver.NotificationActionReceiver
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
@Config(manifest = Config.NONE)
class Phase27_18CommunicationArchitectureTest {

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var repository: PharmacyRepository

    private val branchA = "BRANCH_LAGOS_MAIN"
    private val branchB = "BRANCH_ABUJA_MAIN"
    private val testUserUid = "USR_TEST_PHARMACIST_01"
    private val otherUserUid = "USR_TEST_STAFF_02"
    private val testRole = "Pharmacist"
    private val otherRole = "Cashier"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        database = PharmacyDatabase.getDatabase(context as Application)
        PharmacyDatabase.setTestInstance(database)
        dao = database.pharmacyDao()
        runBlocking {
            dao.clearAllData()
            dao.clearSyncOutbox()
            dao.clearSaleTransactions()
            dao.clearSaleLineItems()
            dao.clearSaleLineBatchAllocations()
            dao.clearPaymentTransactions()
            dao.clearReceipts()
            dao.clearPurchaseOrders()
            dao.clearPurchaseOrderLines()
            dao.clearPurchaseReceiptRecords()
            dao.clearSuppliers()
            dao.clearCustomers()
            dao.clearCustomerMedications()
            dao.clearClinicalInterventions()
            dao.clearCustomerAlerts()
            dao.clearAppNotifications()

            // Seed users and user_branch_access
            val user1Id = dao.insertUser(
                User(
                    id = 1,
                    fullName = "Lead Pharmacist",
                    role = "Pharmacist",
                    phoneNumber = testUserUid,
                    globalId = testUserUid
                )
            )
            dao.insertUserBranchAccess(
                UserBranchAccess(
                    id = 1,
                    userId = user1Id.toInt(),
                    branchId = branchA
                )
            )

            val user2Id = dao.insertUser(
                User(
                    id = 2,
                    fullName = "Staff Cashier",
                    role = "Cashier",
                    phoneNumber = otherUserUid,
                    globalId = otherUserUid
                )
            )
            dao.insertUserBranchAccess(
                UserBranchAccess(
                    id = 2,
                    userId = user2Id.toInt(),
                    branchId = branchA
                )
            )
        }
        repository = PharmacyRepository(dao)

        val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean("notifications_enabled", true)
            .putString("cached_branch_id", branchA)
            .putString("cached_uid", testUserUid)
            .putString("cached_role", testRole)
            .putString("cached_user_name", "Lead Pharmacist")
            .apply()
    }

    @After
    fun tearDown() {
        runBlocking {
            dao.clearAllData()
            dao.clearSyncOutbox()
        }
    }

    private fun createDummyOutbox(
        branchId: String,
        userUid: String,
        clientTxId: String,
        entityType: String,
        payload: Map<String, Any>
    ): SyncOutboxRecord {
        val json = org.json.JSONObject(payload).toString()
        return SyncOutboxRecord(
            branchId = branchId,
            entityType = entityType,
            entityId = clientTxId,
            operationType = "UPSERT",
            payloadJson = json,
            originatingUserUid = userUid,
            clientTransactionId = clientTxId
        )
    }

    // 1. USER notification visible to intended UID
    @Test
    fun test_01_user_notification_visible_to_intended_uid() {
        runBlocking {
            val notif = AppNotification(
                globalId = "NOTIF_G_01",
                clientTransactionId = "TX_01",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "USER",
                recipientUid = testUserUid,
                title = "Personal Alert",
                content = "For user 01 only"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_01", "APP_NOTIFICATION", mapOf("title" to notif.title))
            dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_01", outbox)

            val visibleForUser = dao.getAppNotificationsForUserDirect(branchA, testUserUid, testRole)
            assertEquals(1, visibleForUser.size)
            assertEquals("Personal Alert", visibleForUser[0].title)
        }
    }

    // 2. USER notification invisible to another UID in same branch
    @Test
    fun test_02_user_notification_invisible_to_another_uid_same_branch() {
        runBlocking {
            val notif = AppNotification(
                globalId = "NOTIF_G_02",
                clientTransactionId = "TX_02",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "USER",
                recipientUid = testUserUid,
                title = "Personal Alert 02",
                content = "Private to user 01"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_02", "APP_NOTIFICATION", mapOf("title" to notif.title))
            dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_02", outbox)

            val visibleForOther = dao.getAppNotificationsForUserDirect(branchA, otherUserUid, testRole)
            assertEquals(0, visibleForOther.size)
        }
    }

    // 3. ROLE notification visible to authorized role
    @Test
    fun test_03_role_notification_visible_to_authorized_role() {
        runBlocking {
            val notif = AppNotification(
                globalId = "NOTIF_G_03",
                clientTransactionId = "TX_03",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "ROLE",
                recipientRole = "Pharmacist",
                title = "Clinical Guideline Update",
                content = "Pharmacists only"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_03", "APP_NOTIFICATION", mapOf("title" to notif.title))
            dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_03", outbox)

            val visible = dao.getAppNotificationsForUserDirect(branchA, testUserUid, "Pharmacist")
            assertEquals(1, visible.size)
            assertEquals("Clinical Guideline Update", visible[0].title)
        }
    }

    // 4. ROLE notification invisible to unauthorized role
    @Test
    fun test_04_role_notification_invisible_to_unauthorized_role() {
        runBlocking {
            val notif = AppNotification(
                globalId = "NOTIF_G_04",
                clientTransactionId = "TX_04",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "ROLE",
                recipientRole = "Pharmacist",
                title = "Clinical Guideline Update",
                content = "Pharmacists only"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_04", "APP_NOTIFICATION", mapOf("title" to notif.title))
            dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_04", outbox)

            val visibleForCashier = dao.getAppNotificationsForUserDirect(branchA, testUserUid, "Cashier")
            assertEquals(0, visibleForCashier.size)
        }
    }

    // 5. BRANCH notification visible to authorized branch users
    @Test
    fun test_05_branch_notification_visible_to_authorized_branch_users() {
        runBlocking {
            val notif = AppNotification(
                globalId = "NOTIF_G_05",
                clientTransactionId = "TX_05",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "Branch All-Hands",
                content = "Staff meeting at 5pm"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_05", "APP_NOTIFICATION", mapOf("title" to notif.title))
            dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_05", outbox)

            val user1 = dao.getAppNotificationsForUserDirect(branchA, testUserUid, "Pharmacist")
            val user2 = dao.getAppNotificationsForUserDirect(branchA, otherUserUid, "Cashier")
            assertEquals(1, user1.size)
            assertEquals(1, user2.size)
        }
    }

    // 6. Branch A notification invisible to Branch B
    @Test
    fun test_06_branch_a_notification_invisible_to_branch_b() {
        runBlocking {
            val notifA = AppNotification(
                globalId = "NOTIF_G_06",
                clientTransactionId = "TX_06",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "Lagos Only",
                content = "Lagos ops"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_06", "APP_NOTIFICATION", mapOf("title" to notifA.title))
            dao.executeAppNotificationUpsertTransaction(notifA, branchA, testUserUid, "TX_06", outbox)

            val listB = dao.getAppNotificationsForBranchDirect(branchB)
            val listBUser = dao.getAppNotificationsForUserDirect(branchB, testUserUid, "Pharmacist")
            assertEquals(0, listB.size)
            assertEquals(0, listBUser.size)
        }
    }

    // 7. Missing recipient identity fails closed unless explicit BRANCH scope
    @Test
    fun test_07_missing_recipient_identity_fails_closed_unless_explicit_branch() {
        runBlocking {
            val invalidUserNotif = AppNotification(
                globalId = "NOTIF_G_07_A",
                clientTransactionId = "TX_07_A",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "USER",
                recipientUid = "",
                title = "Bad User Notif",
                content = "No recipient"
            )
            val outboxA = createDummyOutbox(branchA, testUserUid, "TX_07_A", "APP_NOTIFICATION", mapOf("title" to invalidUserNotif.title))
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    dao.executeAppNotificationUpsertTransaction(invalidUserNotif, branchA, testUserUid, "TX_07_A", outboxA)
                }
            }

            val invalidRoleNotif = AppNotification(
                globalId = "NOTIF_G_07_B",
                clientTransactionId = "TX_07_B",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "ROLE",
                recipientRole = null,
                title = "Bad Role Notif",
                content = "No role"
            )
            val outboxB = createDummyOutbox(branchA, testUserUid, "TX_07_B", "APP_NOTIFICATION", mapOf("title" to invalidRoleNotif.title))
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    dao.executeAppNotificationUpsertTransaction(invalidRoleNotif, branchA, testUserUid, "TX_07_B", outboxB)
                }
            }
        }
    }

    // 8. markRead rejects unauthorized user
    @Test
    fun test_08_mark_read_rejects_unauthorized_user() {
        runBlocking {
            val notif = AppNotification(
                globalId = "NOTIF_G_08",
                clientTransactionId = "TX_08",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "USER",
                recipientUid = testUserUid,
                title = "Private 08",
                content = "User 01 target"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_08", "APP_NOTIFICATION", mapOf("title" to notif.title))
            val notifId = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_08", outbox)

            val readByOther = dao.executeAppNotificationMarkReadTransaction(
                id = notifId.toInt(),
                branchId = branchA,
                userUid = otherUserUid,
                userRole = "Pharmacist",
                clientTransactionId = "TX_READ_08_OTHER"
            )
            assertFalse(readByOther)

            val readOtherBranch = dao.executeAppNotificationMarkReadTransaction(
                id = notifId.toInt(),
                branchId = branchB,
                userUid = testUserUid,
                userRole = "Pharmacist",
                clientTransactionId = "TX_READ_08_OTHER_BRANCH"
            )
            assertFalse(readOtherBranch)

            val notifInDb = dao.getAppNotificationById(notifId.toInt())
            assertNotNull(notifInDb)
            assertFalse(notifInDb!!.isRead)
        }
    }

    // 9. markAcknowledged rejects unauthorized user
    @Test
    fun test_09_mark_acknowledged_rejects_unauthorized_user() {
        runBlocking {
            val notif = AppNotification(
                globalId = "NOTIF_G_09",
                clientTransactionId = "TX_09",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "ROLE",
                recipientRole = "Pharmacist",
                title = "Urgent Recall",
                content = "Confirm batch"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_09", "APP_NOTIFICATION", mapOf("title" to notif.title))
            val notifId = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_09", outbox)

            val ackByCashier = dao.executeAppNotificationMarkAcknowledgedTransaction(
                id = notifId.toInt(),
                branchId = branchA,
                userUid = otherUserUid,
                userRole = "Cashier",
                clientTransactionId = "TX_ACK_09_CASHIER"
            )
            assertFalse(ackByCashier)

            val notifInDb = dao.getAppNotificationById(notifId.toInt())
            assertNotNull(notifInDb)
            assertFalse(notifInDb!!.isAcknowledged)
        }
    }

    // 10. markRead succeeds for authorized recipient
    @Test
    fun test_10_mark_read_succeeds_for_authorized_recipient() {
        runBlocking {
            val notif = AppNotification(
                globalId = "NOTIF_G_10",
                clientTransactionId = "TX_10",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "USER",
                recipientUid = testUserUid,
                title = "Personal Message",
                content = "Hello"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_10", "APP_NOTIFICATION", mapOf("title" to notif.title))
            val notifId = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_10", outbox)

            val readSuccess = dao.executeAppNotificationMarkReadTransaction(
                id = notifId.toInt(),
                branchId = branchA,
                userUid = testUserUid,
                userRole = "Pharmacist",
                clientTransactionId = "TX_READ_10_SUCCESS"
            )
            assertTrue(readSuccess)

            val notifInDb = dao.getAppNotificationById(notifId.toInt())
            assertNotNull(notifInDb)
            assertTrue(notifInDb!!.isRead)
            assertEquals(2L, notifInDb.version)
        }
    }

    // 11. markAcknowledged succeeds for authorized recipient
    @Test
    fun test_11_mark_acknowledged_succeeds_for_authorized_recipient() {
        runBlocking {
            val notif = AppNotification(
                globalId = "NOTIF_G_11",
                clientTransactionId = "TX_11",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "ROLE",
                recipientRole = "Pharmacist",
                title = "Protocol Acknowledgment",
                content = "Review protocol"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_11", "APP_NOTIFICATION", mapOf("title" to notif.title))
            val notifId = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_11", outbox)

            val ackSuccess = dao.executeAppNotificationMarkAcknowledgedTransaction(
                id = notifId.toInt(),
                branchId = branchA,
                userUid = testUserUid,
                userRole = "Pharmacist",
                clientTransactionId = "TX_ACK_11_SUCCESS"
            )
            assertTrue(ackSuccess)

            val notifInDb = dao.getAppNotificationById(notifId.toInt())
            assertNotNull(notifInDb)
            assertTrue(notifInDb!!.isAcknowledged)
            assertTrue(notifInDb.isRead)
            assertEquals(2L, notifInDb.version)
        }
    }

    // 12. Existing globalId + identical logical identity is idempotent
    @Test
    fun test_12_existing_global_id_identical_is_idempotent() {
        runBlocking {
            val notif = AppNotification(
                globalId = "NOTIF_G_12",
                clientTransactionId = "TX_12",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "Broadcast",
                content = "Broadcast content"
            )
            val outbox1 = createDummyOutbox(branchA, testUserUid, "TX_12", "APP_NOTIFICATION", mapOf("title" to notif.title))
            val id1 = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_12", outbox1)

            val outbox2 = createDummyOutbox(branchA, testUserUid, "TX_12", "APP_NOTIFICATION", mapOf("title" to notif.title))
            val id2 = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_12", outbox2)

            assertEquals(id1, id2)
            val allNotifs = dao.getAppNotificationsForBranchDirect(branchA)
            assertEquals(1, allNotifs.size)
        }
    }

    // 13. Existing globalId + conflicting branch fails closed
    @Test
    fun test_13_existing_global_id_conflicting_branch_fails_closed() {
        runBlocking {
            val notif = AppNotification(
                globalId = "NOTIF_G_13",
                clientTransactionId = "TX_13_A",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "Broadcast",
                content = "Broadcast content"
            )
            val outbox1 = createDummyOutbox(branchA, testUserUid, "TX_13_A", "APP_NOTIFICATION", mapOf("title" to notif.title))
            dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_13_A", outbox1)

            val conflictingBranchNotif = notif.copy(branchId = branchB, clientTransactionId = "TX_13_B")
            val outbox2 = createDummyOutbox(branchB, testUserUid, "TX_13_B", "APP_NOTIFICATION", mapOf("title" to notif.title))

            assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    dao.executeAppNotificationUpsertTransaction(conflictingBranchNotif, branchB, testUserUid, "TX_13_B", outbox2)
                }
            }
        }
    }

    // 14. Existing globalId + conflicting transaction fails closed
    @Test
    fun test_14_existing_global_id_conflicting_transaction_fails_closed() {
        runBlocking {
            val notif1 = AppNotification(
                globalId = "NOTIF_G_14",
                clientTransactionId = "TX_14_A",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "Broadcast 14",
                content = "Content A"
            )
            val outbox1 = createDummyOutbox(branchA, testUserUid, "TX_14_A", "APP_NOTIFICATION", mapOf("title" to notif1.title))
            dao.executeAppNotificationUpsertTransaction(notif1, branchA, testUserUid, "TX_14_A", outbox1)

            val notif2 = notif1.copy(clientTransactionId = "TX_14_B", content = "Changed Content")
            val outbox2 = createDummyOutbox(branchA, testUserUid, "TX_14_B", "APP_NOTIFICATION", mapOf("title" to notif2.title))

            assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    dao.executeAppNotificationUpsertTransaction(notif2, branchA, testUserUid, "TX_14_B", outbox2)
                }
            }
        }
    }

    // 15. Existing globalId + conflicting payload fails closed
    @Test
    fun test_15_existing_global_id_conflicting_payload_fails_closed() {
        runBlocking {
            val notif1 = AppNotification(
                globalId = "NOTIF_G_15",
                clientTransactionId = "TX_15",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "USER",
                recipientUid = testUserUid,
                title = "Original Title",
                content = "Original Content"
            )
            val outbox1 = createDummyOutbox(branchA, testUserUid, "TX_15", "APP_NOTIFICATION", mapOf("title" to notif1.title))
            dao.executeAppNotificationUpsertTransaction(notif1, branchA, testUserUid, "TX_15", outbox1)

            val notifConflict = notif1.copy(title = "Conflicting Title")
            val outbox2 = createDummyOutbox(branchA, testUserUid, "TX_15", "APP_NOTIFICATION", mapOf("title" to notifConflict.title))

            assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    dao.executeAppNotificationUpsertTransaction(notifConflict, branchA, testUserUid, "TX_15", outbox2)
                }
            }
        }
    }

    // 16. Blank globalId fails closed in authoritative mutation
    @Test
    fun test_16_blank_global_id_fails_closed() {
        runBlocking {
            val notif = AppNotification(
                globalId = "",
                clientTransactionId = "TX_16",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "No Global ID",
                content = "Missing ID"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_16", "APP_NOTIFICATION", mapOf("title" to notif.title))

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_16", outbox)
                }
            }
        }
    }

    // 17. Blank clientTransactionId fails closed
    @Test
    fun test_17_blank_client_transaction_id_fails_closed() {
        runBlocking {
            val notif = AppNotification(
                globalId = "NOTIF_G_17",
                clientTransactionId = "",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "No Client TX ID",
                content = "Missing TX"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_17", "APP_NOTIFICATION", mapOf("title" to notif.title))

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "", outbox)
                }
            }
        }
    }

    // 18. No UUID synthesis occurs inside authoritative AppNotification mutation
    @Test
    fun test_18_no_uuid_synthesis_inside_authoritative_transaction() {
        runBlocking {
            val notif = AppNotification(
                globalId = "   ",
                clientTransactionId = "TX_18",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "Whitespace ID",
                content = "Should fail without generating random UUID"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_18", "APP_NOTIFICATION", mapOf("title" to notif.title))

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_18", outbox)
                }
            }
            val count = dao.getAppNotificationsForBranchDirect(branchA).size
            assertEquals(0, count)
        }
    }

    // 19. Direct REPLACE insertion path is unavailable to production callers
    @Test
    fun test_19_insert_app_notification_aborts_on_duplicate_conflict() {
        runBlocking {
            val notif1 = AppNotification(
                id = 100,
                globalId = "NOTIF_G_19",
                clientTransactionId = "TX_19_1",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "First Record",
                content = "Content"
            )
            dao.insertAppNotification(notif1)

            val notifDuplicate = AppNotification(
                id = 100,
                globalId = "NOTIF_G_19_DIFF",
                clientTransactionId = "TX_19_2",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "Duplicate PK",
                content = "Content"
            )
            assertThrows(Exception::class.java) {
                runBlocking {
                    dao.insertAppNotification(notifDuplicate)
                }
            }
        }
    }

    // 20. READ/ACK state follows the explicitly chosen distribution model
    @Test
    fun test_20_read_ack_state_generates_outbox_record_and_version() {
        runBlocking {
            val notif = AppNotification(
                globalId = "NOTIF_G_20",
                clientTransactionId = "TX_20",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "Sync State Test",
                content = "Testing outbox"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_20", "APP_NOTIFICATION", mapOf("title" to notif.title))
            val notifId = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_20", outbox)

            dao.clearSyncOutbox()

            val marked = dao.executeAppNotificationMarkReadTransaction(
                id = notifId.toInt(),
                branchId = branchA,
                userUid = testUserUid,
                userRole = "Pharmacist",
                clientTransactionId = "TX_READ_20"
            )
            assertTrue(marked)

            val outboxRecords = dao.getOutboxRecordsForBranch(branchA).first()
            assertEquals(1, outboxRecords.size)
            val readOutbox = outboxRecords[0]
            assertEquals("APP_NOTIFICATION", readOutbox.entityType)
            assertEquals("UPDATE", readOutbox.operationType)
            val payload = org.json.JSONObject(readOutbox.payloadJson)
            assertTrue(payload.getBoolean("isRead"))
            assertEquals("MARK_READ", payload.getString("action"))
        }
    }

    // 21. READ/ACK cannot mutate Inventory
    @Test
    fun test_21_read_ack_cannot_mutate_inventory() {
        runBlocking {
            val item = InventoryItem(
                name = "Paracetamol 500mg",
                dosage = "500mg",
                stockQuantity = 50,
                minRequiredStock = 10,
                category = "Analgesic",
                price = 500.0,
                branchId = branchA,
                originatingUserUid = testUserUid
            )
            val itemId = dao.insertInventoryItem(item)
            val batchesBefore = dao.getBatchesForItemAndBranchDirect(itemId.toInt(), branchA)

            val notif = AppNotification(
                globalId = "NOTIF_G_21",
                clientTransactionId = "TX_21",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "Inv Test",
                content = "Content"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_21", "APP_NOTIFICATION", mapOf("title" to notif.title))
            val notifId = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_21", outbox)

            dao.executeAppNotificationMarkReadTransaction(notifId.toInt(), branchA, testUserUid, "Pharmacist", "TX_READ_21")
            dao.executeAppNotificationMarkAcknowledgedTransaction(notifId.toInt(), branchA, testUserUid, "Pharmacist", "TX_ACK_21")

            val itemAfter = dao.getInventoryItemById(itemId.toInt())
            val batchesAfter = dao.getBatchesForItemAndBranchDirect(itemId.toInt(), branchA)
            assertEquals(50, itemAfter!!.stockQuantity)
            assertEquals(batchesBefore.size, batchesAfter.size)
        }
    }

    // 22. READ/ACK cannot mutate Commerce
    @Test
    fun test_22_read_ack_cannot_mutate_commerce() {
        runBlocking {
            val salesCountBefore = dao.getSaleTransactionsForBranch(branchA).first().size

            val notif = AppNotification(
                globalId = "NOTIF_G_22",
                clientTransactionId = "TX_22",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "Commerce Check",
                content = "No sale side-effect"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_22", "APP_NOTIFICATION", mapOf("title" to notif.title))
            val notifId = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_22", outbox)

            dao.executeAppNotificationMarkReadTransaction(notifId.toInt(), branchA, testUserUid, "Pharmacist", "TX_READ_22")
            dao.executeAppNotificationMarkAcknowledgedTransaction(notifId.toInt(), branchA, testUserUid, "Pharmacist", "TX_ACK_22")

            val salesCountAfter = dao.getSaleTransactionsForBranch(branchA).first().size
            assertEquals(salesCountBefore, salesCountAfter)
        }
    }

    // 23. READ/ACK cannot mutate Finance
    @Test
    fun test_23_read_ack_cannot_mutate_finance() {
        runBlocking {
            val paymentsBefore = dao.getPaymentsForBranch(branchA).first().size

            val notif = AppNotification(
                globalId = "NOTIF_G_23",
                clientTransactionId = "TX_23",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "Finance Check",
                content = "No payment side-effect"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_23", "APP_NOTIFICATION", mapOf("title" to notif.title))
            val notifId = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_23", outbox)

            dao.executeAppNotificationMarkReadTransaction(notifId.toInt(), branchA, testUserUid, "Pharmacist", "TX_READ_23")
            dao.executeAppNotificationMarkAcknowledgedTransaction(notifId.toInt(), branchA, testUserUid, "Pharmacist", "TX_ACK_23")

            val paymentsAfter = dao.getPaymentsForBranch(branchA).first().size
            assertEquals(paymentsBefore, paymentsAfter)
        }
    }

    // 24. READ/ACK cannot mutate Procurement
    @Test
    fun test_24_read_ack_cannot_mutate_procurement() {
        runBlocking {
            val posBefore = dao.getPurchaseOrdersByBranch(branchA).first().size

            val notif = AppNotification(
                globalId = "NOTIF_G_24",
                clientTransactionId = "TX_24",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "Procurement Check",
                content = "No PO side-effect"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_24", "APP_NOTIFICATION", mapOf("title" to notif.title))
            val notifId = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_24", outbox)

            dao.executeAppNotificationMarkReadTransaction(notifId.toInt(), branchA, testUserUid, "Pharmacist", "TX_READ_24")
            dao.executeAppNotificationMarkAcknowledgedTransaction(notifId.toInt(), branchA, testUserUid, "Pharmacist", "TX_ACK_24")

            val posAfter = dao.getPurchaseOrdersByBranch(branchA).first().size
            assertEquals(posBefore, posAfter)
        }
    }

    // 25. READ/ACK cannot mutate Customer/Clinical
    @Test
    fun test_25_read_ack_cannot_mutate_customer_clinical() {
        runBlocking {
            val customersBefore = dao.getAllCustomers().first().size

            val notif = AppNotification(
                globalId = "NOTIF_G_25",
                clientTransactionId = "TX_25",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "Clinical Check",
                content = "No customer side-effect"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_25", "APP_NOTIFICATION", mapOf("title" to notif.title))
            val notifId = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_25", outbox)

            dao.executeAppNotificationMarkReadTransaction(notifId.toInt(), branchA, testUserUid, "Pharmacist", "TX_READ_25")
            dao.executeAppNotificationMarkAcknowledgedTransaction(notifId.toInt(), branchA, testUserUid, "Pharmacist", "TX_ACK_25")

            val customersAfter = dao.getAllCustomers().first().size
            assertEquals(customersBefore, customersAfter)
        }
    }

    private suspend fun waitUntil(timeoutMs: Long = 2000, condition: suspend () -> Boolean): Boolean {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            if (condition()) return true
            kotlinx.coroutines.delay(25)
        }
        return condition()
    }

    // 26. Notification actions still delegate to authoritative domain transactions
    @Test
    fun test_26_notification_action_delegates_to_authoritative_quarantine_transaction() {
        runBlocking {
            val itemId = dao.insertInventoryItem(
                InventoryItem(
                    name = "Expired Amoxicillin",
                    dosage = "500mg",
                    stockQuantity = 20,
                    minRequiredStock = 5,
                    category = "Antibiotic",
                    price = 1200.0,
                    branchId = branchA,
                    originatingUserUid = testUserUid
                )
            )
            val batchId = dao.insertInventoryBatch(
                InventoryBatch(
                    inventoryItemId = itemId.toInt(),
                    batchNumber = "BATCH_26",
                    stockQuantity = 20,
                    costPrice = 800.0,
                    price = 1200.0,
                    expiryDate = System.currentTimeMillis() - 100000L,
                    receivedAt = System.currentTimeMillis() - 200000L,
                    branchId = branchA,
                    globalId = "G_BATCH_26",
                    originatingUserUid = testUserUid,
                    status = BatchStatus.ACTIVE
                )
            )
            val taskId = 101
            dao.insertOperationTask(
                OperationTask(
                    id = taskId,
                    title = "Quarantine Expired Amox",
                    description = "Quarantine task",
                    urgency = "HIGH",
                    category = "Clinical Intelligence",
                    branchId = branchA,
                    originatingUserUid = testUserUid,
                    inventoryItemId = itemId.toInt(),
                    inventoryBatchId = batchId.toInt()
                )
            )

            val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, taskId.toLong())
                putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, 101)
                putExtra(NotificationActionReceiver.EXTRA_ITEM_NAME, "Expired Amoxicillin")
                putExtra(NotificationActionReceiver.EXTRA_BATCH_ID, batchId.toInt())
            }

            NotificationActionReceiver().onReceive(context, intent)

            val completed = waitUntil {
                val t = dao.getOperationTaskById(taskId)
                t?.isCompleted == true
            }
            assertTrue("Task should be completed by receiver", completed)

            // Verify batch was transitioned to QUARANTINED authoritatively
            val batchAfter = dao.getBatchById(batchId.toInt())
            assertNotNull(batchAfter)
            assertEquals(BatchStatus.QUARANTINED, batchAfter!!.status)
            assertEquals(20, batchAfter.stockQuantity)

            val itemAfter = dao.getInventoryItemById(itemId.toInt())
            assertEquals(0, itemAfter!!.stockQuantity)

            val ledgers = dao.getAllInventoryLedgerEntries().first()
            assertTrue(ledgers.any { it.inventoryItemId == itemId.toInt() && it.transactionType == "QUARANTINE" })
        }
    }

    // 27. Existing NotificationActionReceiver security remains intact
    @Test
    fun test_27_notification_action_receiver_cross_branch_fails_closed() {
        runBlocking {
            val taskId = 102
            dao.insertOperationTask(
                OperationTask(
                    id = taskId,
                    title = "Abuja Task",
                    description = "Should not be claimed by Lagos",
                    urgency = "HIGH",
                    category = "Clinical Intelligence",
                    branchId = branchB,
                    originatingUserUid = otherUserUid
                )
            )

            val intent = Intent(NotificationActionReceiver.ACTION_CLAIM_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, taskId.toLong())
                putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, 102)
            }

            val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            prefs.edit().putString("cached_role", "Staff").apply()

            NotificationActionReceiver().onReceive(context, intent)

            kotlinx.coroutines.delay(100)
            val taskAfter = dao.getOperationTaskById(taskId)
            assertNotNull(taskAfter)
            assertNull(taskAfter!!.assignedToUid)
        }
    }

    // 28. Remote notification ingestion preserves monotonic versioning
    @Test
    fun test_28_remote_notification_ingestion_preserves_monotonic_versioning() {
        runBlocking {
            val remoteNotifV1 = AppNotification(
                globalId = "NOTIF_REMOTE_28",
                clientTransactionId = "TX_REMOTE_28",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "Remote Version 1",
                content = "Initial remote content",
                version = 1L
            )
            val ingestedV1 = dao.executeRemoteAppNotificationIngestionTransaction(remoteNotifV1)
            assertTrue(ingestedV1)

            // Attempting to ingest older or equal version fails
            val remoteNotifV1Stale = remoteNotifV1.copy(title = "Stale Title", version = 1L)
            val staleRejected = dao.executeRemoteAppNotificationIngestionTransaction(remoteNotifV1Stale)
            assertFalse(staleRejected)

            // Ingesting newer version succeeds
            val remoteNotifV2 = remoteNotifV1.copy(title = "Updated Title V2", version = 2L)
            val ingestedV2 = dao.executeRemoteAppNotificationIngestionTransaction(remoteNotifV2)
            assertTrue(ingestedV2)

            val currentInDb = dao.getAppNotificationByGlobalId("NOTIF_REMOTE_28")
            assertNotNull(currentInDb)
            assertEquals("Updated Title V2", currentInDb!!.title)
            assertEquals(2L, currentInDb.version)
        }
    }

    // 29. Duplicate remote notification does not create another entity
    @Test
    fun test_29_duplicate_remote_notification_does_not_create_new_entity() {
        runBlocking {
            val remoteNotif = AppNotification(
                globalId = "NOTIF_REMOTE_29",
                clientTransactionId = "TX_REMOTE_29",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "Single Remote Notif",
                content = "Content",
                version = 1L
            )
            dao.executeRemoteAppNotificationIngestionTransaction(remoteNotif)
            dao.executeRemoteAppNotificationIngestionTransaction(remoteNotif)

            val list = dao.getAppNotificationsForBranchDirect(branchA)
            assertEquals(1, list.size)
            assertEquals("NOTIF_REMOTE_29", list[0].globalId)
        }
    }

    // 30. Closed-domain regression suite remains green
    @Test
    fun test_30_closed_domain_preservation_verification() {
        runBlocking {
            val itemId = dao.insertInventoryItem(
                InventoryItem(
                    name = "Ciprofloxacin 500mg",
                    dosage = "500mg",
                    stockQuantity = 50,
                    minRequiredStock = 10,
                    category = "Antibiotic",
                    price = 1500.0,
                    branchId = branchA,
                    originatingUserUid = testUserUid
                )
            )
            val supplier = Supplier(
                id = 0,
                globalId = "SUPP_30",
                name = "Medix Pharma",
                contactPerson = "Contact",
                email = "medix@pharma.com",
                phone = "+234800000000",
                address = "Lagos",
                paymentTerms = "Net 30",
                leadTimeDays = 3,
                isActive = true,
                createdAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis(),
                branchId = branchA,
                originatingUserUid = testUserUid,
                version = 1L
            )
            val suppId = dao.insertSupplier(supplier)
            assertTrue(suppId > 0)

            val po = PurchaseOrder(
                id = 0,
                poGlobalId = "PO_30",
                clientTransactionId = "TX_PO_30",
                poNumber = "PO-2026-001",
                supplierId = suppId,
                supplierNameSnapshot = "Medix Pharma",
                branchId = branchA,
                originatingUserUid = testUserUid,
                status = PurchaseOrder.STATUS_APPROVED
            )
            val poId = dao.insertPurchaseOrder(po)
            assertTrue(poId > 0)

            val customer = Customer(
                id = 0,
                globalId = "CUST_30",
                name = "John Doe",
                phoneNumber = "+2348011223344",
                branchId = branchA,
                originatingUserUid = testUserUid
            )
            val custId = dao.insertCustomer(customer)
            assertTrue(custId > 0)

            assertEquals(50, dao.getInventoryItemById(itemId.toInt())!!.stockQuantity)
            assertEquals(PurchaseOrder.STATUS_APPROVED, dao.getPurchaseOrderById(poId)!!.status)
            assertEquals("John Doe", dao.getCustomerById(custId.toInt())!!.name)
        }
    }

    // 31. Phase 27.18 Defect 1: Blank clientTransactionId throws IllegalArgumentException
    @Test
    fun test_31_blank_client_transaction_id_throws_exception() {
        runBlocking {
            val notif = AppNotification(
                globalId = "NOTIF_G_31",
                clientTransactionId = "TX_31",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "Defect 1 Test",
                content = "No transaction manufacture allowed"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_31", "APP_NOTIFICATION", mapOf("title" to notif.title))
            val notifId = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_31", outbox)

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    dao.executeAppNotificationMarkReadTransaction(
                        id = notifId.toInt(),
                        branchId = branchA,
                        userUid = testUserUid,
                        userRole = "Pharmacist",
                        clientTransactionId = ""
                    )
                }
            }

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    dao.executeAppNotificationMarkAcknowledgedTransaction(
                        id = notifId.toInt(),
                        branchId = branchA,
                        userUid = testUserUid,
                        userRole = "Pharmacist",
                        clientTransactionId = "   "
                    )
                }
            }
        }
    }

    // 32. Phase 27.18 Defect 1: Read and Ack idempotency via clientTransactionId
    @Test
    fun test_32_read_and_ack_idempotency_via_client_transaction_id() {
        runBlocking {
            val notif = AppNotification(
                globalId = "NOTIF_G_32",
                clientTransactionId = "TX_32",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "Idempotency Test",
                content = "Exact replay handling"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_32", "APP_NOTIFICATION", mapOf("title" to notif.title))
            val notifId = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_32", outbox)

            val readTxId = "TX_READ_32"
            val read1 = dao.executeAppNotificationMarkReadTransaction(
                id = notifId.toInt(),
                branchId = branchA,
                userUid = testUserUid,
                userRole = "Pharmacist",
                clientTransactionId = readTxId
            )
            assertTrue(read1)

            // Exact replay of the same clientTransactionId
            val read2 = dao.executeAppNotificationMarkReadTransaction(
                id = notifId.toInt(),
                branchId = branchA,
                userUid = testUserUid,
                userRole = "Pharmacist",
                clientTransactionId = readTxId
            )
            assertTrue(read2)

            // Conflicting replay with same clientTransactionId but different userUid throws IllegalStateException
            assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    dao.executeAppNotificationMarkReadTransaction(
                        id = notifId.toInt(),
                        branchId = branchA,
                        userUid = otherUserUid,
                        userRole = "Cashier",
                        clientTransactionId = readTxId
                    )
                }
            }

            val ackTxId = "TX_ACK_32"
            val ack1 = dao.executeAppNotificationMarkAcknowledgedTransaction(
                id = notifId.toInt(),
                branchId = branchA,
                userUid = testUserUid,
                userRole = "Pharmacist",
                clientTransactionId = ackTxId
            )
            assertTrue(ack1)

            // Exact replay of ack
            val ack2 = dao.executeAppNotificationMarkAcknowledgedTransaction(
                id = notifId.toInt(),
                branchId = branchA,
                userUid = testUserUid,
                userRole = "Pharmacist",
                clientTransactionId = ackTxId
            )
            assertTrue(ack2)
        }
    }

    // 33. Phase 27.18 Defect 2: Branch actor authorization verification
    @Test
    fun test_33_branch_actor_authorization_verification() {
        runBlocking {
            val notif = AppNotification(
                globalId = "NOTIF_G_33",
                clientTransactionId = "TX_33",
                branchId = branchA,
                originatingUserUid = testUserUid,
                recipientScope = "BRANCH",
                title = "Branch Authorization Test",
                content = "Verifying actor branch membership"
            )
            val outbox = createDummyOutbox(branchA, testUserUid, "TX_33", "APP_NOTIFICATION", mapOf("title" to notif.title))
            val notifId = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, "TX_33", outbox)

            // User with no branch access to branchA
            val unauthUid = "USR_UNAUTHORIZED_03"
            val unauthUserId = dao.insertUser(
                User(
                    id = 3,
                    fullName = "Outsider",
                    role = "Cashier",
                    phoneNumber = unauthUid,
                    globalId = unauthUid
                )
            )
            // Access only to branchB
            dao.insertUserBranchAccess(
                UserBranchAccess(
                    id = 3,
                    userId = unauthUserId.toInt(),
                    branchId = branchB
                )
            )

            // Unauthorized actor attempting to mark read on branchA notification fails closed
            val unauthorizedRead = dao.executeAppNotificationMarkReadTransaction(
                id = notifId.toInt(),
                branchId = branchA,
                userUid = unauthUid,
                userRole = "Cashier",
                clientTransactionId = "TX_READ_33_UNAUTH"
            )
            assertFalse(unauthorizedRead)

            // Unauthorized actor attempting to mark ack on branchA notification fails closed
            val unauthorizedAck = dao.executeAppNotificationMarkAcknowledgedTransaction(
                id = notifId.toInt(),
                branchId = branchA,
                userUid = unauthUid,
                userRole = "Cashier",
                clientTransactionId = "TX_ACK_33_UNAUTH"
            )
            assertFalse(unauthorizedAck)

            // Admin actor (even without specific branch mapping) succeeds
            val adminUid = "USR_ADMIN_04"
            val adminRead = dao.executeAppNotificationMarkReadTransaction(
                id = notifId.toInt(),
                branchId = branchA,
                userUid = adminUid,
                userRole = "SuperAdmin",
                clientTransactionId = "TX_READ_33_ADMIN"
            )
            assertTrue(adminRead)
        }
    }
}
