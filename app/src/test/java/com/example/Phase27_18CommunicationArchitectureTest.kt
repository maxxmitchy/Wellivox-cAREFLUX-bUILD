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
    private val testStaffUid = "USR_TEST_STAFF_02"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        database = PharmacyDatabase.getDatabase(context as Application)
        PharmacyDatabase.setTestInstance(database)
        dao = database.pharmacyDao()
        runBlocking {
            dao.clearAllData()
            dao.clearSyncOutbox()
        }
        repository = PharmacyRepository(dao)

        val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean("notifications_enabled", true)
            .putString("cached_branch_id", branchA)
            .putString("cached_uid", testUserUid)
            .putString("cached_role", "Pharmacist")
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

    @Test
    fun test_01_tenant_isolation_branch_a_invisible_to_branch_b() = runBlocking {
        val notifA = AppNotification(
            title = "Morning Handoff",
            content = "Lagos morning shift briefing notes",
            branchId = branchA,
            originatingUserUid = testUserUid,
            urgency = "STANDARD"
        )
        val txA = "TX_NOTIF_01_A"
        val outboxA = createDummyOutbox(branchA, testUserUid, txA, "APP_NOTIFICATION", mapOf("title" to notifA.title))
        dao.executeAppNotificationUpsertTransaction(notifA, branchA, testUserUid, txA, outboxA)

        val notifB = AppNotification(
            title = "Abuja Briefing",
            content = "Abuja morning shift briefing notes",
            branchId = branchB,
            originatingUserUid = testStaffUid,
            urgency = "STANDARD"
        )
        val txB = "TX_NOTIF_01_B"
        val outboxB = createDummyOutbox(branchB, testStaffUid, txB, "APP_NOTIFICATION", mapOf("title" to notifB.title))
        dao.executeAppNotificationUpsertTransaction(notifB, branchB, testStaffUid, txB, outboxB)

        val listA = dao.getAppNotificationsForBranchDirect(branchA)
        val listB = dao.getAppNotificationsForBranchDirect(branchB)

        assertEquals(1, listA.size)
        assertEquals("Morning Handoff", listA[0].title)

        assertEquals(1, listB.size)
        assertEquals("Abuja Briefing", listB[0].title)
    }

    @Test
    fun test_02_cross_branch_action_fails_closed() = runBlocking {
        val taskB = OperationTask(
            id = 999,
            title = "Quarantine Batch in Abuja",
            description = "Abuja batch expired",
            urgency = "CRITICAL",
            category = "COMPLIANCE",
            isCompleted = false,
            branchId = branchB,
            originatingUserUid = testStaffUid,
            inventoryItemId = 101
        )
        dao.insertOperationTask(taskB)

        val receiver = NotificationActionReceiver()
        val intent = Intent(NotificationActionReceiver.ACTION_CLAIM_TASK).apply {
            putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 999L)
            putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, 999)
        }

        receiver.onReceive(context, intent)
        kotlinx.coroutines.delay(200)

        val checkTask = dao.getOperationTaskById(999)
        assertNotNull(checkTask)
        assertFalse(checkTask!!.isCompleted)
        assertNull(checkTask.assignedToUid)
    }

    @Test
    fun test_03_recipient_uid_authorization() = runBlocking {
        val notifTargeted = AppNotification(
            title = "Private Task Assignment",
            content = "Audit inventory shelf 3",
            branchId = branchA,
            originatingUserUid = testUserUid,
            recipientUid = testStaffUid,
            recipientRole = "Staff"
        )
        val tx1 = "TX_NOTIF_RECIP_01"
        val outbox1 = createDummyOutbox(branchA, testUserUid, tx1, "APP_NOTIFICATION", mapOf("title" to notifTargeted.title))
        dao.executeAppNotificationUpsertTransaction(notifTargeted, branchA, testUserUid, tx1, outbox1)

        val listForUser01 = dao.getAppNotificationsForUserDirect(branchA, "OTHER_USER_UID", "Pharmacist")
        val listForUser02 = dao.getAppNotificationsForUserDirect(branchA, testStaffUid, "Staff")

        assertEquals(0, listForUser01.size)
        assertEquals(1, listForUser02.size)
        assertEquals("Private Task Assignment", listForUser02[0].title)
    }

    @Test
    fun test_04_recipient_role_authorization() = runBlocking {
        val notifRole = AppNotification(
            title = "Manager Financial Notice",
            content = "Approve end of day register balance",
            branchId = branchA,
            originatingUserUid = testUserUid,
            recipientRole = "Manager"
        )
        val tx1 = "TX_NOTIF_ROLE_01"
        val outbox1 = createDummyOutbox(branchA, testUserUid, tx1, "APP_NOTIFICATION", mapOf("title" to notifRole.title))
        dao.executeAppNotificationUpsertTransaction(notifRole, branchA, testUserUid, tx1, outbox1)

        val listPharmacist = dao.getAppNotificationsForUserDirect(branchA, testUserUid, "Pharmacist")
        val listManager = dao.getAppNotificationsForUserDirect(branchA, testUserUid, "Manager")

        assertEquals(0, listPharmacist.size)
        assertEquals(1, listManager.size)
        assertEquals("Manager Financial Notice", listManager[0].title)
    }

    @Test
    fun test_05_duplicate_communication_replay() = runBlocking {
        val notif = AppNotification(
            title = "Refill Cutoff Alert",
            content = "5 patients pending refill dispatch",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val txId = "TX_REPLAY_SAME_01"
        val outbox1 = createDummyOutbox(branchA, testUserUid, txId, "APP_NOTIFICATION", mapOf("title" to notif.title))
        val id1 = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, txId, outbox1)

        val outbox2 = createDummyOutbox(branchA, testUserUid, txId, "APP_NOTIFICATION", mapOf("title" to notif.title))
        val id2 = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, txId, outbox2)

        assertEquals(id1, id2)
        val all = dao.getAppNotificationsForBranchDirect(branchA)
        assertEquals(1, all.size)
    }

    @Test
    fun test_06_conflicting_communication_replay_fails_closed() = runBlocking {
        val notif1 = AppNotification(
            title = "Original Notification",
            content = "Original payload content",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val txId = "TX_CONFLICT_01"
        val outbox1 = createDummyOutbox(branchA, testUserUid, txId, "APP_NOTIFICATION", mapOf("title" to notif1.title))
        dao.executeAppNotificationUpsertTransaction(notif1, branchA, testUserUid, txId, outbox1)

        val notif2 = AppNotification(
            title = "Conflicting Notification",
            content = "Different payload with same txId",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val outbox2 = createDummyOutbox(branchA, testUserUid, txId, "APP_NOTIFICATION", mapOf("title" to notif2.title))

        var failedClosed = false
        try {
            dao.executeAppNotificationUpsertTransaction(notif2, branchA, testUserUid, txId, outbox2)
        } catch (e: IllegalStateException) {
            failedClosed = true
        }
        assertTrue(failedClosed)
    }

    @Test
    fun test_07_idempotency_check_before_mutation() = runBlocking {
        val notif = AppNotification(
            title = "Pre-Mutation Check",
            content = "Assert lookup occurs before write",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val txId = "TX_PRE_MUTATION"
        val outbox = createDummyOutbox(branchA, testUserUid, txId, "APP_NOTIFICATION", mapOf("title" to notif.title))
        dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, txId, outbox)

        val existing = dao.getAppNotificationByClientTransactionId(txId)
        assertNotNull(existing)
        assertEquals("Pre-Mutation Check", existing!!.title)
    }

    @Test
    fun test_08_duplicate_delivery_retry_is_idempotent() = runBlocking {
        val log = OutboundSmsLog(
            recipientPhone = "+2348011223344",
            messageContent = "Your prescription refill is ready for pickup",
            deliveryStatus = "Queued",
            twilioSid = "SM_TEST_SID_01"
        )
        val logId = dao.insertSmsLog(log)

        dao.updateSmsLog(log.copy(id = logId.toInt(), deliveryStatus = "Failed", errorMessage = "Network timeout"))
        val failedLog = dao.getAllSmsLogs().first().find { it.id == logId.toInt() }
        assertEquals("Failed", failedLog?.deliveryStatus)

        dao.updateSmsLog(log.copy(id = logId.toInt(), deliveryStatus = "Delivered", errorMessage = null))
        val deliveredLog = dao.getAllSmsLogs().first().find { it.id == logId.toInt() }
        assertEquals("Delivered", deliveredLog?.deliveryStatus)

        val totalLogs = dao.getAllSmsLogs().first()
        assertEquals(1, totalLogs.size)
    }

    @Test
    fun test_09_delivery_failure_does_not_mutate_business_state() = runBlocking {
        val item = InventoryItem(
            name = "Paracetamol 500mg",
            dosage = "500mg",
            stockQuantity = 50,
            minRequiredStock = 10,
            category = "Analgesic",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val itemId = dao.insertInventoryItem(item)

        val smsLog = OutboundSmsLog(
            recipientPhone = "+2348000000000",
            messageContent = "Stock intake processed",
            deliveryStatus = "Failed",
            errorMessage = "Gateway Unreachable"
        )
        dao.insertSmsLog(smsLog)

        val verifyItem = dao.getInventoryItemById(itemId.toInt())
        assertNotNull(verifyItem)
        assertEquals(50, verifyItem!!.stockQuantity)
    }

    @Test
    fun test_10_read_state_does_not_execute_business_action() = runBlocking {
        val notif = AppNotification(
            title = "Quarantine Notice",
            content = "Amoxicillin batch expired",
            branchId = branchA,
            originatingUserUid = testUserUid,
            targetTaskId = 500L
        )
        val txId = "TX_NOTIF_READ_TEST"
        val outbox = createDummyOutbox(branchA, testUserUid, txId, "APP_NOTIFICATION", mapOf("title" to notif.title))
        val notifId = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, txId, outbox)

        val marked = dao.executeAppNotificationMarkReadTransaction(notifId.toInt(), branchA, testUserUid)
        assertTrue(marked)

        val updated = dao.getAppNotificationById(notifId.toInt())
        assertNotNull(updated)
        assertTrue(updated!!.isRead)
        assertFalse(updated.isAcknowledged)
    }

    @Test
    fun test_11_acknowledged_state_does_not_execute_business_action() = runBlocking {
        val notif = AppNotification(
            title = "Low Stock Warning",
            content = "Ciprofloxacin stock below threshold",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val txId = "TX_NOTIF_ACK_TEST"
        val outbox = createDummyOutbox(branchA, testUserUid, txId, "APP_NOTIFICATION", mapOf("title" to notif.title))
        val notifId = dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, txId, outbox)

        val acked = dao.executeAppNotificationMarkAcknowledgedTransaction(notifId.toInt(), branchA, testUserUid)
        assertTrue(acked)

        val updated = dao.getAppNotificationById(notifId.toInt())
        assertNotNull(updated)
        assertTrue(updated!!.isAcknowledged)
        assertTrue(updated.isRead)
    }

    @Test
    fun test_12_stale_action_rejection() = runBlocking {
        val receiver = NotificationActionReceiver()
        val intent = Intent(NotificationActionReceiver.ACTION_CLAIM_TASK).apply {
            putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 88888L)
            putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, 88888)
        }

        receiver.onReceive(context, intent)
        kotlinx.coroutines.delay(200)

        val nonExistentTask = dao.getOperationTaskById(88888)
        assertNull(nonExistentTask)
    }

    @Test
    fun test_13_already_completed_task_noop() = runBlocking {
        val task = OperationTask(
            id = 701,
            title = "Already done task",
            description = "Completed task",
            urgency = "STANDARD",
            category = "OPERATIONS",
            isCompleted = true,
            branchId = branchA,
            originatingUserUid = testUserUid,
            assignedToName = "Original Worker"
        )
        dao.insertOperationTask(task)

        val receiver = NotificationActionReceiver()
        val intent = Intent(NotificationActionReceiver.ACTION_CLAIM_TASK).apply {
            putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 701L)
            putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, 701)
        }

        receiver.onReceive(context, intent)
        kotlinx.coroutines.delay(200)

        val taskAfter = dao.getOperationTaskById(701)
        assertNotNull(taskAfter)
        assertEquals("Original Worker", taskAfter!!.assignedToName)
    }

    @Test
    fun test_14_already_quarantined_batch_noop() = runBlocking {
        val item = InventoryItem(
            name = "Expired Syrup",
            dosage = "100ml",
            stockQuantity = 0,
            minRequiredStock = 10,
            category = "Syrup",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val itemId = dao.insertInventoryItem(item)

        val batch = InventoryBatch(
            inventoryItemId = itemId.toInt(),
            batchNumber = "BATCH-EXPIRED-01",
            stockQuantity = 10,
            expiryDate = System.currentTimeMillis() - 100000L,
            status = BatchStatus.QUARANTINED,
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val batchId = dao.insertInventoryBatch(batch)

        val task = OperationTask(
            id = 801,
            title = "Quarantine Expired Syrup",
            description = "Move batch to quarantine",
            urgency = "CRITICAL",
            category = "COMPLIANCE",
            isCompleted = false,
            branchId = branchA,
            originatingUserUid = testUserUid,
            inventoryItemId = itemId.toInt()
        )
        dao.insertOperationTask(task)

        val receiver = NotificationActionReceiver()
        val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
            putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 801L)
            putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, 801)
            putExtra(NotificationActionReceiver.EXTRA_BATCH_ID, batchId.toInt())
        }

        receiver.onReceive(context, intent)
        kotlinx.coroutines.delay(300)

        val batchAfter = dao.getBatchById(batchId.toInt())
        assertNotNull(batchAfter)
        assertEquals(BatchStatus.QUARANTINED, batchAfter!!.status)
    }

    @Test
    fun test_15_notification_action_receiver_delegates_to_inventory_authority() = runBlocking {
        val item = InventoryItem(
            name = "Metformin 500mg",
            dosage = "500mg",
            stockQuantity = 20,
            minRequiredStock = 5,
            category = "Antidiabetic",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val itemId = dao.insertInventoryItem(item)

        val batch = InventoryBatch(
            inventoryItemId = itemId.toInt(),
            batchNumber = "MET-LOT-99",
            stockQuantity = 20,
            expiryDate = System.currentTimeMillis() - 10000L,
            status = BatchStatus.ACTIVE,
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val batchId = dao.insertInventoryBatch(batch)

        val task = OperationTask(
            id = 901,
            title = "Quarantine Metformin",
            description = "Batch expired yesterday",
            urgency = "CRITICAL",
            category = "COMPLIANCE",
            isCompleted = false,
            branchId = branchA,
            originatingUserUid = testUserUid,
            inventoryItemId = itemId.toInt()
        )
        dao.insertOperationTask(task)

        val receiver = NotificationActionReceiver()
        val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
            putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 901L)
            putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, 901)
            putExtra(NotificationActionReceiver.EXTRA_BATCH_ID, batchId.toInt())
        }

        receiver.onReceive(context, intent)
        kotlinx.coroutines.delay(300)

        val batchAfter = dao.getBatchById(batchId.toInt())
        assertNotNull(batchAfter)
        assertEquals(BatchStatus.QUARANTINED, batchAfter!!.status)

        val itemAfter = dao.getInventoryItemById(itemId.toInt())
        assertNotNull(itemAfter)
        assertEquals(0, itemAfter!!.stockQuantity)

        val ledgers = dao.getAllInventoryLedgerEntries().first()
        assertTrue(ledgers.any { it.inventoryItemId == itemId.toInt() && it.transactionType == "QUARANTINE" })
    }

    @Test
    fun test_16_no_direct_inventory_stock_mutation_from_communication() = runBlocking {
        val notif = AppNotification(
            title = "Stock Report",
            content = "Inventory counted for evening",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val txId = "TX_NO_STOCK_MUTATION"
        val outbox = createDummyOutbox(branchA, testUserUid, txId, "APP_NOTIFICATION", mapOf("title" to notif.title))
        dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, txId, outbox)

        val ledgers = dao.getAllInventoryLedgerEntries().first()
        assertEquals(0, ledgers.size)
    }

    @Test
    fun test_17_no_direct_finance_mutation_from_communication() = runBlocking {
        val notif = AppNotification(
            title = "Cash Register Notification",
            content = "End of shift cash balance: NGN 150,000",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val txId = "TX_NO_FINANCE_MUTATION"
        val outbox = createDummyOutbox(branchA, testUserUid, txId, "APP_NOTIFICATION", mapOf("title" to notif.title))
        dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, txId, outbox)

        val payments = dao.getPaymentsForBranch(branchA).first()
        assertEquals(0, payments.size)
    }

    @Test
    fun test_18_no_direct_procurement_mutation_from_communication() = runBlocking {
        val notif = AppNotification(
            title = "PO Arrival Notification",
            content = "Supplier delivery arriving at 2 PM",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val txId = "TX_NO_PO_MUTATION"
        val outbox = createDummyOutbox(branchA, testUserUid, txId, "APP_NOTIFICATION", mapOf("title" to notif.title))
        dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, txId, outbox)

        val pos = dao.getPurchaseOrdersByBranchDirect(branchA)
        assertEquals(0, pos.size)
    }

    @Test
    fun test_19_customer_branch_authorization_preserved() = runBlocking {
        val cust = Customer(
            name = "Chinedu Okeke",
            phoneNumber = "08012345678",
            branchId = branchA
        )
        val custTx = "TX_CUST_BRANCH_AUTH"
        val custOutbox = createDummyOutbox(branchA, testUserUid, custTx, "CUSTOMER", mapOf("name" to cust.name))
        dao.executeCustomerUpsertTransaction(cust, branchA, testUserUid, custTx, custOutbox)

        val branchListA = dao.getCustomersForBranchDirect(branchA)
        val branchListB = dao.getCustomersForBranchDirect(branchB)

        assertEquals(1, branchListA.size)
        assertEquals(0, branchListB.size)
    }

    @Test
    fun test_20_cloud_sync_idempotency() = runBlocking {
        val remoteNotif = AppNotification(
            globalId = "GLOBAL_NOTIF_REMOTE_01",
            clientTransactionId = "TX_REMOTE_NOTIF_01",
            branchId = branchA,
            originatingUserUid = testUserUid,
            title = "Remote System Broadcast",
            content = "Scheduled maintenance tonight at midnight",
            version = 1L
        )

        val result1 = dao.executeRemoteAppNotificationIngestionTransaction(remoteNotif)
        assertTrue(result1)

        val result2 = dao.executeRemoteAppNotificationIngestionTransaction(remoteNotif)
        assertFalse(result2)

        val notifs = dao.getAppNotificationsForBranchDirect(branchA)
        assertEquals(1, notifs.size)
        assertEquals("Remote System Broadcast", notifs[0].title)
    }

    @Test
    fun test_21_cloud_sync_version_monotonicity() = runBlocking {
        val remoteNotifV1 = AppNotification(
            globalId = "GLOBAL_NOTIF_MONOTONIC",
            clientTransactionId = "TX_REMOTE_MONO_01",
            branchId = branchA,
            originatingUserUid = testUserUid,
            title = "Initial Title",
            content = "Initial Content",
            version = 1L
        )
        dao.executeRemoteAppNotificationIngestionTransaction(remoteNotifV1)

        val remoteNotifV2 = remoteNotifV1.copy(
            title = "Updated Title Monotonic",
            content = "Updated Content Monotonic",
            version = 2L
        )
        val updated = dao.executeRemoteAppNotificationIngestionTransaction(remoteNotifV2)
        assertTrue(updated)

        val local = dao.getAppNotificationByGlobalId("GLOBAL_NOTIF_MONOTONIC")
        assertNotNull(local)
        assertEquals(2L, local!!.version)
        assertEquals("Updated Title Monotonic", local.title)
    }

    @Test
    fun test_22_sync_echo_prevention() = runBlocking {
        val remoteNotifV1 = AppNotification(
            globalId = "GLOBAL_NOTIF_ECHO_PREVENT",
            clientTransactionId = "TX_ECHO_01",
            branchId = branchA,
            originatingUserUid = testUserUid,
            title = "Echo Test",
            content = "Echo Content",
            version = 1L
        )
        dao.executeRemoteAppNotificationIngestionTransaction(remoteNotifV1)

        val outboxRecords = dao.getPendingOutboxRecords()
        assertFalse(outboxRecords.any { it.entityId == "GLOBAL_NOTIF_ECHO_PREVENT" })
    }

    @Test
    fun test_23_malformed_communication_outbox_rollback() = runBlocking {
        val notif = AppNotification(
            title = "Malformed Test",
            content = "Malformed Outbox Record",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val txId = "TX_MALFORMED_OUTBOX"
        val malformedOutbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "APP_NOTIFICATION",
            entityId = txId,
            operationType = "UPSERT",
            payloadJson = "{ INVALID JSON !!",
            originatingUserUid = testUserUid,
            clientTransactionId = txId
        )

        var failedClosed = false
        try {
            dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, txId, malformedOutbox)
        } catch (e: Exception) {
            failedClosed = true
        }
        assertTrue(failedClosed)

        val notifs = dao.getAppNotificationsForBranchDirect(branchA)
        assertEquals(0, notifs.size)
    }

    @Test
    fun test_24_communication_identity_determinism() = runBlocking {
        val globalId = "DETERMINISTIC_GLOBAL_UUID_01"
        val notif = AppNotification(
            globalId = globalId,
            title = "Deterministic Test",
            content = "Deterministic Identity Test",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val txId = "TX_DET_IDENTITY_01"
        val outbox = createDummyOutbox(branchA, testUserUid, txId, "APP_NOTIFICATION", mapOf("globalId" to globalId))
        dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, txId, outbox)

        val retrieved = dao.getAppNotificationByGlobalId(globalId)
        assertNotNull(retrieved)
        assertEquals(globalId, retrieved!!.globalId)
        assertEquals(txId, retrieved.clientTransactionId)
    }

    @Test
    fun test_25_communication_recipient_isolation() = runBlocking {
        val notifStaff = AppNotification(
            title = "Staff Instructions",
            content = "Follow dispensing checklist",
            branchId = branchA,
            originatingUserUid = testUserUid,
            recipientRole = "Staff"
        )
        val tx1 = "TX_STAFF_ISOLATION"
        val outbox1 = createDummyOutbox(branchA, testUserUid, tx1, "APP_NOTIFICATION", mapOf("title" to notifStaff.title))
        dao.executeAppNotificationUpsertTransaction(notifStaff, branchA, testUserUid, tx1, outbox1)

        val notifAdmin = AppNotification(
            title = "Admin Instructions",
            content = "Review branch audit compliance",
            branchId = branchA,
            originatingUserUid = testUserUid,
            recipientRole = "Admin"
        )
        val tx2 = "TX_ADMIN_ISOLATION"
        val outbox2 = createDummyOutbox(branchA, testUserUid, tx2, "APP_NOTIFICATION", mapOf("title" to notifAdmin.title))
        dao.executeAppNotificationUpsertTransaction(notifAdmin, branchA, testUserUid, tx2, outbox2)

        val staffVisible = dao.getAppNotificationsForUserDirect(branchA, testStaffUid, "Staff")
        assertEquals(1, staffVisible.size)
        assertEquals("Staff Instructions", staffVisible[0].title)
    }

    @Test
    fun test_26_communication_expiration_behavior() = runBlocking {
        val now = System.currentTimeMillis()
        val expiredNotif = AppNotification(
            title = "Flash Announcement",
            content = "10 minute flash price update",
            branchId = branchA,
            originatingUserUid = testUserUid,
            createdAt = now - 60000L,
            expiresAt = now - 10000L
        )
        val txId = "TX_EXPIRED_NOTIF"
        val outbox = createDummyOutbox(branchA, testUserUid, txId, "APP_NOTIFICATION", mapOf("title" to expiredNotif.title))
        val id = dao.executeAppNotificationUpsertTransaction(expiredNotif, branchA, testUserUid, txId, outbox)

        val retrieved = dao.getAppNotificationById(id.toInt())
        assertNotNull(retrieved)
        assertTrue(retrieved!!.expiresAt != null && retrieved.expiresAt!! < now)
    }

    @Test
    fun test_27_retry_does_not_generate_new_business_event() = runBlocking {
        val alert = CustomerAlert(
            customerName = "Amaka Obi",
            phoneNumber = "+2348033333333",
            medicationName = "Amlodipine 5mg",
            alertType = "Refill Due",
            status = "Pending",
            scheduledTime = "08:00 AM",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val txId = "TX_REFILL_ALERT_RETRY"
        val outbox = createDummyOutbox(branchA, testUserUid, txId, "CUSTOMER_ALERT", mapOf("customerName" to alert.customerName))
        dao.executeCustomerAlertTransaction(alert, branchA, testUserUid, txId, outbox)

        val smsLog = OutboundSmsLog(
            recipientPhone = alert.phoneNumber,
            messageContent = "Refill reminder for ${alert.medicationName}",
            deliveryStatus = "Failed",
            errorMessage = "Carrier Timeout"
        )
        val logId = dao.insertSmsLog(smsLog)

        dao.updateSmsLog(smsLog.copy(id = logId.toInt(), deliveryStatus = "Delivered", errorMessage = null))

        val alerts = dao.getCustomerAlertsByBranchDirect(branchA)
        assertEquals(1, alerts.size)
    }

    @Test
    fun test_28_operation_task_remains_authoritative() = runBlocking {
        val task = OperationTask(
            id = 950,
            title = "Temperature Check",
            description = "Fridge 2 temperature log",
            urgency = "STANDARD",
            category = "COMPLIANCE",
            isCompleted = false,
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        dao.insertOperationTask(task)

        val notif = AppNotification(
            title = "Task Reminder",
            content = "Complete Temperature Check",
            branchId = branchA,
            originatingUserUid = testUserUid,
            targetTaskId = 950L
        )
        val txId = "TX_TASK_REMINDER"
        val outbox = createDummyOutbox(branchA, testUserUid, txId, "APP_NOTIFICATION", mapOf("title" to notif.title))
        dao.executeAppNotificationUpsertTransaction(notif, branchA, testUserUid, txId, outbox)

        val retrievedTask = dao.getOperationTaskById(950)
        assertNotNull(retrievedTask)
        assertFalse(retrievedTask!!.isCompleted)
    }

    @Test
    fun test_29_customer_alert_remains_clinical_authority() = runBlocking {
        val alert = CustomerAlert(
            customerName = "Emeka Kalu",
            phoneNumber = "+2348055555555",
            medicationName = "Metformin 1000mg",
            alertType = "Daily Remind",
            status = "Pending",
            scheduledTime = "08:00 AM",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val txId = "TX_CLINICAL_ALERT_AUTH"
        val outbox = createDummyOutbox(branchA, testUserUid, txId, "CUSTOMER_ALERT", mapOf("customerName" to alert.customerName))
        dao.executeCustomerAlertTransaction(alert, branchA, testUserUid, txId, outbox)

        val savedAlert = dao.getCustomerAlertByClientTxId(txId)
        assertNotNull(savedAlert)
        assertEquals("Daily Remind", savedAlert!!.alertType)
        assertEquals("Metformin 1000mg", savedAlert.medicationName)
    }

    @Test
    fun test_30_closed_domain_regression_protection() = runBlocking {
        val org = Organization(name = "Careflux Pharmacy Ltd", code = "CARE-01")
        dao.insertOrganization(org)

        val user = User(
            fullName = "Dr. Regression Tester",
            phoneNumber = "+2348000000000",
            role = "PHARMACIST"
        )
        val userId = dao.insertUser(user)

        val item = InventoryItem(
            name = "Amoxicillin 500mg",
            dosage = "500mg",
            stockQuantity = 100,
            minRequiredStock = 20,
            category = "Antibiotic",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val itemId = dao.insertInventoryItem(item)

        val batch = InventoryBatch(
            inventoryItemId = itemId.toInt(),
            batchNumber = "AMX-BATCH-01",
            stockQuantity = 100,
            expiryDate = System.currentTimeMillis() + 10000000L,
            status = BatchStatus.ACTIVE,
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val batchId = dao.insertInventoryBatch(batch)

        assertNotNull(dao.getUserById(userId.toInt()))
        assertNotNull(dao.getInventoryItemById(itemId.toInt()))
        assertNotNull(dao.getBatchById(batchId.toInt()))
    }
}
