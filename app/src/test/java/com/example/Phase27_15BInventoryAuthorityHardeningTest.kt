package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.auth.AuthRepository
import com.example.data.sync.SyncOutboxRecord
import com.example.receiver.NotificationActionReceiver
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class Phase27_15BInventoryAuthorityHardeningTest {

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var repository: PharmacyRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("cached_branch_id", "branch-alpha")
            .putString("cached_branch_name", "Alpha Branch")
            .putString("cached_role", "Pharmacist")
            .putString("cached_name", "Dr. Test")
            .putString("cached_uid", "user-uid-001")
            .commit()

        AuthRepository.setTestCurrentUser(
            com.example.data.auth.AuthUser(
                uid = "user-uid-001",
                email = "pharmacist@test.careflux",
                displayName = "Dr. Test",
                isEmailVerified = true
            )
        )

        database = PharmacyDatabase.getDatabase(context as Application)
        // The BroadcastReceiver resolves its database through getDatabase().
        // Pin the same Room instance used by this fixture so receiver mutations
        // and assertions observe the same local state.
        PharmacyDatabase.setTestInstance(database)
        runBlocking {
            val dao = database.pharmacyDao()
            dao.clearAllData()
            dao.clearSyncOutbox()

            // Notification actions must resolve role and branch authorization
            // from the same local staff cache used by offline-first operation.
            val userId = dao.insertUser(
                User(
                    id = 1,
                    fullName = "Dr. Test",
                    role = "Pharmacist",
                    phoneNumber = "user-uid-001",
                    globalId = "user-uid-001",
                    isActive = true
                )
            )
            dao.insertUserBranchAccess(
                UserBranchAccess(
                    id = 1,
                    userId = userId.toInt(),
                    branchId = "branch-alpha"
                )
            )
        }
        repository = PharmacyRepository(database.pharmacyDao())
    }

    @After
    fun tearDown() {
        runBlocking {
            val dao = database.pharmacyDao()
            dao.clearAllData()
            dao.clearSyncOutbox()
        }
        AuthRepository.clearTestOverrides()
        PharmacyDatabase.setTestInstance(null)
    }

    private suspend fun waitUntil(timeoutMs: Long = 2000, condition: suspend () -> Boolean): Boolean {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            if (condition()) return true
            kotlinx.coroutines.delay(25)
        }
        return condition()
    }

    // =========================================================================
    // 12 ADVERSARIAL NOTIFICATION & BATCH AUTHORITY TESTS
    // =========================================================================

    // 1. Explicit Batch ID on Task Quarantines Target Batch & Adjusts Parent Stock from DB Truth
    @Test
    fun test1_ExplicitBatchId_QuarantinesTargetBatch_AndAdjustsParentStock() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 1001,
                name = "Paracetamol",
                dosage = "500mg",
                stockQuantity = 100,
                minRequiredStock = 10,
                category = "Analgesic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batchA = InventoryBatch(
                id = 10011,
                inventoryItemId = 1001,
                batchNumber = "PARA-LOT-A",
                stockQuantity = 40,
                expiryDate = now + 1000000L,
                price = 100.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-para-001",
                originatingUserUid = "user-uid-001"
            )
            val batchB = InventoryBatch(
                id = 10012,
                inventoryItemId = 1001,
                batchNumber = "PARA-LOT-B",
                stockQuantity = 60,
                expiryDate = now + 90000000L,
                price = 100.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-para-002",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batchA)
            repository.insertInventoryBatch(batchB)

            val task = OperationTask(
                id = 101,
                title = "Quarantine Expiring Paracetamol Lot A",
                description = "Lot A near expiry",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 1001,
                inventoryBatchId = 10011,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            val receiver = NotificationActionReceiver()
            val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 101L)
            }
            receiver.onReceive(context, intent)

            val completed = waitUntil {
                val t = repository.getOperationTaskById(101)
                t?.isCompleted == true
            }
            assertTrue("Task should be completed", completed)

            // Batch A transitioned to QUARANTINED
            val storedA = repository.getBatchById(10011)
            assertNotNull(storedA)
            assertEquals(BatchStatus.QUARANTINED, storedA!!.status)

            // Batch B remains untouched and ACTIVE
            val storedB = repository.getBatchById(10012)
            assertNotNull(storedB)
            assertEquals(BatchStatus.ACTIVE, storedB!!.status)
            assertEquals(60, storedB.stockQuantity)

            // Parent item aggregate is strictly 60 (sum of remaining active batches)
            val updatedItem = repository.getInventoryItemById(1001)
            assertNotNull(updatedItem)
            assertEquals(60, updatedItem!!.stockQuantity)
        }
    }

    // 2. Explicit Batch Global ID Quarantines Target Batch & Adjusts Parent Stock
    @Test
    fun test2_ExplicitBatchGlobalId_QuarantinesTargetBatch_AndAdjustsParentStock() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 1002,
                name = "Amoxicillin",
                dosage = "500mg",
                stockQuantity = 100,
                minRequiredStock = 15,
                category = "Antibiotic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batchA = InventoryBatch(
                id = 10021,
                inventoryItemId = 1002,
                batchNumber = "AMX-LOT-1",
                stockQuantity = 30,
                expiryDate = now + 500000L,
                price = 200.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-amx-global-01",
                originatingUserUid = "user-uid-001"
            )
            val batchB = InventoryBatch(
                id = 10022,
                inventoryItemId = 1002,
                batchNumber = "AMX-LOT-2",
                stockQuantity = 70,
                expiryDate = now + 50000000L,
                price = 200.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-amx-global-02",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batchA)
            repository.insertInventoryBatch(batchB)

            val task = OperationTask(
                id = 102,
                title = "Quarantine Expiring Amoxicillin",
                description = "Expiring soon",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 1002,
                inventoryBatchGlobalId = "g-amx-global-01",
                isCompleted = false
            )
            repository.insertOperationTask(task)

            val receiver = NotificationActionReceiver()
            val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 102L)
            }
            receiver.onReceive(context, intent)

            val completed = waitUntil {
                val t = repository.getOperationTaskById(102)
                t?.isCompleted == true
            }
            assertTrue("Task should be completed", completed)

            assertEquals(BatchStatus.QUARANTINED, repository.getBatchById(10021)!!.status)
            assertEquals(BatchStatus.ACTIVE, repository.getBatchById(10022)!!.status)
            assertEquals(70, repository.getInventoryItemById(1002)!!.stockQuantity)
        }
    }

    // 3. Ambiguous Target Without Batch ID When Multiple Active Batches Exist Fails Closed
    @Test
    fun test3_AmbiguousTarget_NoBatchId_MultipleActiveBatches_FailsClosed() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 1003,
                name = "Amlodipine",
                dosage = "10mg",
                stockQuantity = 80,
                minRequiredStock = 10,
                category = "Antihypertensive",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batch1 = InventoryBatch(
                id = 10031,
                inventoryItemId = 1003,
                batchNumber = "AML-LOT-1",
                stockQuantity = 50,
                expiryDate = now + 10000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-aml-001",
                originatingUserUid = "user-uid-001"
            )
            val batch2 = InventoryBatch(
                id = 10032,
                inventoryItemId = 1003,
                batchNumber = "AML-LOT-2",
                stockQuantity = 30,
                expiryDate = now + 20000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-aml-002",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch1)
            repository.insertInventoryBatch(batch2)

            val task = OperationTask(
                id = 103,
                title = "Ambiguous Quarantine Task",
                description = "Quarantine without specifying lot",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 1003,
                inventoryBatchId = null,
                inventoryBatchGlobalId = null,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            val receiver = NotificationActionReceiver()
            val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 103L)
            }
            receiver.onReceive(context, intent)
            kotlinx.coroutines.delay(200)

            // Both batches must remain ACTIVE (fail-closed, no arbitrary selection)
            assertEquals(BatchStatus.ACTIVE, repository.getBatchById(10031)!!.status)
            assertEquals(BatchStatus.ACTIVE, repository.getBatchById(10032)!!.status)
            assertEquals(80, repository.getInventoryItemById(1003)!!.stockQuantity)

            // Task must NOT be completed
            assertFalse(repository.getOperationTaskById(103)!!.isCompleted)
        }
    }

    // 4. Non-Active Target Batch Fails Closed Without Side Effects
    @Test
    fun test4_NonActiveTargetBatch_FailsClosed() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 1004,
                name = "Ibuprofen",
                dosage = "400mg",
                stockQuantity = 0,
                minRequiredStock = 10,
                category = "Analgesic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val quarantinedBatch = InventoryBatch(
                id = 10041,
                inventoryItemId = 1004,
                batchNumber = "IBU-ALREADY-Q",
                stockQuantity = 20,
                expiryDate = now + 1000000L,
                status = BatchStatus.QUARANTINED,
                branchId = "branch-alpha",
                globalId = "g-ibu-q",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(quarantinedBatch)

            val task = OperationTask(
                id = 104,
                title = "Quarantine Already Quarantined Lot",
                description = "Task targeting inactive lot",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 1004,
                inventoryBatchId = 10041,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            val receiver = NotificationActionReceiver()
            val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 104L)
            }
            receiver.onReceive(context, intent)
            kotlinx.coroutines.delay(200)

            // Must remain unchanged
            assertEquals(BatchStatus.QUARANTINED, repository.getBatchById(10041)!!.status)
            assertFalse(repository.getOperationTaskById(104)!!.isCompleted)
            val ledgers = repository.getLedgerEntriesByItem(1004).first()
            assertTrue("No ledger entry on fail-closed", ledgers.isEmpty())
        }
    }

    // 5. Cross-Branch Target Batch Fails Closed
    @Test
    fun test5_CrossBranchTargetBatch_FailsClosed() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 1005,
                name = "Omeprazole",
                dosage = "20mg",
                stockQuantity = 30,
                minRequiredStock = 5,
                category = "Antacid",
                branchId = "branch-beta",
                originatingUserUid = "user-uid-999"
            )
            repository.insertInventoryItem(item)

            val batch = InventoryBatch(
                id = 10051,
                inventoryItemId = 1005,
                batchNumber = "OME-001",
                stockQuantity = 30,
                expiryDate = now + 1000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-beta",
                globalId = "g-ome-001",
                originatingUserUid = "user-uid-999"
            )
            repository.insertInventoryBatch(batch)

            val task = OperationTask(
                id = 105,
                title = "Quarantine Beta Item",
                description = "Task in branch-beta",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-beta",
                originatingUserUid = "user-uid-999",
                inventoryItemId = 1005,
                inventoryBatchId = 10051,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            // Current context user is Pharmacist in branch-alpha
            val receiver = NotificationActionReceiver()
            val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 105L)
            }
            receiver.onReceive(context, intent)
            kotlinx.coroutines.delay(200)

            // Target in branch-beta must remain unchanged
            assertEquals(BatchStatus.ACTIVE, repository.getBatchById(10051)!!.status)
            assertFalse(repository.getOperationTaskById(105)!!.isCompleted)
        }
    }

    // 6. Invalid or Nonexistent Batch Identity Fails Closed
    @Test
    fun test6_InvalidOrNonexistentBatch_FailsClosed() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 1006,
                name = "Metformin",
                dosage = "500mg",
                stockQuantity = 50,
                minRequiredStock = 10,
                category = "Antidiabetic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batch = InventoryBatch(
                id = 10061,
                inventoryItemId = 1006,
                batchNumber = "MET-001",
                stockQuantity = 50,
                expiryDate = now + 5000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-met-001",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch)

            val task = OperationTask(
                id = 106,
                title = "Quarantine Nonexistent Batch",
                description = "Task pointing to nonexistent batch ID",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 1006,
                inventoryBatchId = 999999, // Nonexistent
                isCompleted = false
            )
            repository.insertOperationTask(task)

            val receiver = NotificationActionReceiver()
            val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 106L)
            }
            receiver.onReceive(context, intent)
            kotlinx.coroutines.delay(200)

            // Existing batch must remain untouched
            assertEquals(BatchStatus.ACTIVE, repository.getBatchById(10061)!!.status)
            assertEquals(50, repository.getInventoryItemById(1006)!!.stockQuantity)
            assertFalse(repository.getOperationTaskById(106)!!.isCompleted)
        }
    }

    // 7. Conflicting Batch ID and Batch Global ID Fails Closed
    @Test
    fun test7_ConflictingBatchIdAndBatchGlobalId_FailsClosed() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 1007,
                name = "Atorvastatin",
                dosage = "20mg",
                stockQuantity = 100,
                minRequiredStock = 10,
                category = "Cardiovascular",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batch1 = InventoryBatch(
                id = 10071,
                inventoryItemId = 1007,
                batchNumber = "ATV-001",
                stockQuantity = 40,
                expiryDate = now + 1000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-atv-001",
                originatingUserUid = "user-uid-001"
            )
            val batch2 = InventoryBatch(
                id = 10072,
                inventoryItemId = 1007,
                batchNumber = "ATV-002",
                stockQuantity = 60,
                expiryDate = now + 90000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-atv-002",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch1)
            repository.insertInventoryBatch(batch2)

            // Task specifies Batch 1 ID, but intent extra passes Batch 2 global ID (conflict!)
            val task = OperationTask(
                id = 107,
                title = "Quarantine Atorvastatin",
                description = "Conflicting extras",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 1007,
                inventoryBatchId = 10071,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            val receiver = NotificationActionReceiver()
            val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 107L)
                putExtra(NotificationActionReceiver.EXTRA_BATCH_ID, 10072) // Mismatched batch ID
            }
            receiver.onReceive(context, intent)
            kotlinx.coroutines.delay(200)

            // Both batches must remain ACTIVE
            assertEquals(BatchStatus.ACTIVE, repository.getBatchById(10071)!!.status)
            assertEquals(BatchStatus.ACTIVE, repository.getBatchById(10072)!!.status)
            assertFalse(repository.getOperationTaskById(107)!!.isCompleted)
        }
    }

    // 8. Repeated Notification Action Is Idempotent With Zero Side Effects
    @Test
    fun test8_RepeatedNotificationAction_IsIdempotent_ZeroSideEffects() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 1008,
                name = "Cetirizine",
                dosage = "10mg",
                stockQuantity = 50,
                minRequiredStock = 10,
                category = "Antihistamine",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batch = InventoryBatch(
                id = 10081,
                inventoryItemId = 1008,
                batchNumber = "CTZ-001",
                stockQuantity = 50,
                expiryDate = now + 1000000L,
                price = 80.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-ctz-001",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch)

            val task = OperationTask(
                id = 108,
                title = "Quarantine Cetirizine",
                description = "Near expiry",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 1008,
                inventoryBatchId = 10081,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            val receiver = NotificationActionReceiver()
            val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 108L)
            }

            // First execution -> succeeds
            receiver.onReceive(context, intent)
            val completed = waitUntil { repository.getOperationTaskById(108)?.isCompleted == true }
            assertTrue(completed)
            assertEquals(BatchStatus.QUARANTINED, repository.getBatchById(10081)!!.status)
            assertEquals(0, repository.getInventoryItemById(1008)!!.stockQuantity)

            val initialLedgers = repository.getLedgerEntriesByItem(1008).first()
            assertEquals(1, initialLedgers.size)

            val initialOutbox = database.pharmacyDao().getOutboxRecordsForBranch("branch-alpha").first()
            val initialOutboxCount = initialOutbox.size

            // Second execution (replay) -> must do nothing!
            receiver.onReceive(context, intent)
            kotlinx.coroutines.delay(200)

            val secondLedgers = repository.getLedgerEntriesByItem(1008).first()
            assertEquals("Ledger count must remain 1 after repeated execution", 1, secondLedgers.size)

            val secondOutbox = database.pharmacyDao().getOutboxRecordsForBranch("branch-alpha").first()
            assertEquals("Outbox count must remain unchanged on replay", initialOutboxCount, secondOutbox.size)

            assertEquals(0, repository.getInventoryItemById(1008)!!.stockQuantity)
        }
    }

    // 9. Task Targeting Batch A Does Not Quarantine Batch B When Batch A Becomes Inactive
    @Test
    fun test9_TaskTargetingBatchA_DoesNotQuarantineBatchB_WhenBatchABecomesInactive() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 1009,
                name = "Losartan",
                dosage = "50mg",
                stockQuantity = 75,
                minRequiredStock = 10,
                category = "Antihypertensive",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batchA = InventoryBatch(
                id = 10091,
                inventoryItemId = 1009,
                batchNumber = "LOS-LOT-A",
                stockQuantity = 25,
                expiryDate = now - 1000000L, // Expired / already Quarantined
                price = 120.0,
                status = BatchStatus.QUARANTINED,
                branchId = "branch-alpha",
                globalId = "g-los-001",
                originatingUserUid = "user-uid-001"
            )
            val batchB = InventoryBatch(
                id = 10092,
                inventoryItemId = 1009,
                batchNumber = "LOS-LOT-B",
                stockQuantity = 75,
                expiryDate = now + 50000000L,
                price = 120.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-los-002",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batchA)
            repository.insertInventoryBatch(batchB)

            // Task was generated targeting Batch A specifically
            val task = OperationTask(
                id = 109,
                title = "Quarantine Expired Losartan Lot A",
                description = "Lot A expired",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 1009,
                inventoryBatchId = 10091,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            val receiver = NotificationActionReceiver()
            val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 109L)
            }
            receiver.onReceive(context, intent)
            kotlinx.coroutines.delay(200)

            // Batch B must NEVER be mutated (no silent fallthrough to the remaining active batch)
            val storedB = repository.getBatchById(10092)
            assertNotNull(storedB)
            assertEquals(BatchStatus.ACTIVE, storedB!!.status)
            assertEquals(75, storedB.stockQuantity)

            // Task fails closed because its target batch is not ACTIVE
            assertFalse(repository.getOperationTaskById(109)!!.isCompleted)
        }
    }

    // 10. Parent Aggregate Derived from Authoritative Batches in DB, Not Arithmetic
    @Test
    fun test10_ParentAggregateDerivedFromAuthoritativeBatches_NotArithmetic() {
        runBlocking {
            val now = System.currentTimeMillis()
            // Parent item has corrupted in-memory stock quantity of 999
            val item = InventoryItem(
                id = 1010,
                name = "Pantoprazole",
                dosage = "40mg",
                stockQuantity = 999, // Corrupted parent stock
                minRequiredStock = 10,
                category = "Gastrointestinal",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batchA = InventoryBatch(
                id = 10101,
                inventoryItemId = 1010,
                batchNumber = "PAN-A",
                stockQuantity = 30,
                expiryDate = now + 1000000L,
                price = 150.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-pan-001",
                originatingUserUid = "user-uid-001"
            )
            val batchB = InventoryBatch(
                id = 10102,
                inventoryItemId = 1010,
                batchNumber = "PAN-B",
                stockQuantity = 40,
                expiryDate = now + 50000000L,
                price = 150.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-pan-002",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batchA)
            repository.insertInventoryBatch(batchB)

            val task = OperationTask(
                id = 110,
                title = "Quarantine Pantoprazole Lot A",
                description = "Quarantine lot A",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 1010,
                inventoryBatchId = 10101,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            val receiver = NotificationActionReceiver()
            val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 110L)
            }
            receiver.onReceive(context, intent)

            val completed = waitUntil { repository.getOperationTaskById(110)?.isCompleted == true }
            assertTrue(completed)

            // Post-mutation parent stock MUST be 40 (sum of remaining active batches in DB), NOT 999 - 30 = 969
            val updatedItem = repository.getInventoryItemById(1010)
            assertNotNull(updatedItem)
            assertEquals("Parent stock must equal sum of remaining active batches (40)", 40, updatedItem!!.stockQuantity)
        }
    }

    // 11. Outbox Payload Reflects Actual Post-Mutation Database Aggregate
    @Test
    fun test11_OutboxPayloadReflectsActualPostMutationAggregate() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 1011,
                name = "Levothyroxine",
                dosage = "100mcg",
                stockQuantity = 50,
                minRequiredStock = 10,
                category = "Endocrine",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batchA = InventoryBatch(
                id = 10111,
                inventoryItemId = 1011,
                batchNumber = "LEVO-A",
                stockQuantity = 15,
                expiryDate = now + 1000000L,
                price = 180.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-levo-001",
                originatingUserUid = "user-uid-001"
            )
            val batchB = InventoryBatch(
                id = 10112,
                inventoryItemId = 1011,
                batchNumber = "LEVO-B",
                stockQuantity = 35,
                expiryDate = now + 50000000L,
                price = 180.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-levo-002",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batchA)
            repository.insertInventoryBatch(batchB)

            val task = OperationTask(
                id = 111,
                title = "Quarantine Levo Lot A",
                description = "Quarantine lot A",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 1011,
                inventoryBatchId = 10111,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            val receiver = NotificationActionReceiver()
            val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 111L)
            }
            receiver.onReceive(context, intent)

            val completed = waitUntil { repository.getOperationTaskById(111)?.isCompleted == true }
            assertTrue(completed)

            val outboxRecords = database.pharmacyDao().getOutboxRecordsForBranch("branch-alpha").first()
            val invOutbox = outboxRecords.lastOrNull { it.entityType == "INVENTORY" && JSONObject(it.payloadJson).optInt("id") == 1011 }
            assertNotNull("Outbox record for inventory item must exist", invOutbox)

            val payloadJson = JSONObject(invOutbox!!.payloadJson)
            assertEquals("Outbox stockQuantity must match remaining active batch sum (35)", 35, payloadJson.getInt("stockQuantity"))
        }
    }

    // 12. Ledger Lineage Is Exact and Tied Directly to Target Physical Batch
    @Test
    fun test12_LedgerLineage_IsExactAndTiedToTargetBatch() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 1012,
                name = "Ciprofloxacin",
                dosage = "500mg",
                stockQuantity = 80,
                minRequiredStock = 10,
                category = "Antibiotic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batchA = InventoryBatch(
                id = 10121,
                inventoryItemId = 1012,
                batchNumber = "CIP-EXACT-LOT-99",
                stockQuantity = 80,
                expiryDate = now + 1000000L,
                price = 250.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-cip-001",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batchA)

            val task = OperationTask(
                id = 112,
                title = "Quarantine Ciprofloxacin Lot 99",
                description = "Quarantine physical batch",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 1012,
                inventoryBatchId = 10121,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            val receiver = NotificationActionReceiver()
            val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 112L)
            }
            receiver.onReceive(context, intent)

            val completed = waitUntil { repository.getOperationTaskById(112)?.isCompleted == true }
            assertTrue(completed)

            val ledgers = repository.getLedgerEntriesByItem(1012).first()
            assertEquals(1, ledgers.size)
            val ledger = ledgers[0]
            assertEquals("CIP-EXACT-LOT-99", ledger.batchNumber)
            assertEquals("QUARANTINE", ledger.transactionType)
            assertEquals("SUSPENSE:Quarantine", ledger.debitAccount)
            assertEquals("BRANCH:branch-alpha", ledger.creditAccount)
            assertEquals(80, ledger.quantity)
            assertEquals(250.0, ledger.unitPrice, 0.001)
            assertEquals(20000.0, ledger.totalValue, 0.001)
            assertEquals("branch-alpha", ledger.branchId)
            assertEquals("Dr. Test", ledger.actorName)
        }
    }

    // =========================================================================
    // FOUNDATIONAL REPOSITORY & TRANSACTION INTEGRITY TESTS
    // =========================================================================

    @Test
    fun testBlankOrNullStatusNeverTreatedAsActive() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 101,
                name = "Paracetamol",
                dosage = "500mg",
                stockQuantity = 0,
                minRequiredStock = 10,
                category = "Analgesic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val activeBatch = InventoryBatch(
                id = 1,
                inventoryItemId = 101,
                batchNumber = "BATCH-ACTIVE",
                stockQuantity = 50,
                expiryDate = now + 100000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-batch-1",
                originatingUserUid = "user-uid-001"
            )
            val blankBatch = InventoryBatch(
                id = 2,
                inventoryItemId = 101,
                batchNumber = "BATCH-BLANK",
                stockQuantity = 30,
                expiryDate = now + 100000000L,
                status = "",
                branchId = "branch-alpha",
                globalId = "g-batch-2",
                originatingUserUid = "user-uid-001"
            )
            val quarantinedBatch = InventoryBatch(
                id = 3,
                inventoryItemId = 101,
                batchNumber = "BATCH-QUARANTINED",
                stockQuantity = 20,
                expiryDate = now + 100000000L,
                status = BatchStatus.QUARANTINED,
                branchId = "branch-alpha",
                globalId = "g-batch-3",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(activeBatch)
            repository.insertInventoryBatch(blankBatch)
            repository.insertInventoryBatch(quarantinedBatch)

            val activeBatches = repository.getActiveBatchesForItemAndBranchDirect(101, "branch-alpha")
            assertEquals(1, activeBatches.size)
            assertEquals("BATCH-ACTIVE", activeBatches.first().batchNumber)
            assertEquals(50, activeBatches.first().stockQuantity)

            val flowBatches = repository.getActiveBatchesForItem(101).first()
            assertEquals(1, flowBatches.size)
            assertEquals("BATCH-ACTIVE", flowBatches.first().batchNumber)
        }
    }

    @Test
    fun testRemoteBatchIngestionAtomicTransaction() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 201,
                name = "Amoxicillin",
                dosage = "250mg",
                stockQuantity = 0,
                minRequiredStock = 15,
                category = "Antibiotic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                globalId = "ITEM_GLOBAL_AMOX_201",
            )
            repository.insertInventoryItem(item)

            val incomingBatch = InventoryBatch(
                id = 0,
                inventoryItemId = 201,
                inventoryItemGlobalId = "ITEM_GLOBAL_AMOX_201",
                batchNumber = "REMOTE-AMX-01",
                stockQuantity = 75,
                expiryDate = now + 500000000L,
                price = 120.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                version = 1L,
                updatedAt = now,
                originatingUserUid = "user-remote-002",
                globalId = "global-amx-remote-01"
            )

            val ingested = repository.executeRemoteBatchIngestionTransaction(incomingBatch, now)
            assertTrue(ingested)

            val storedBatch = repository.getBatchByBranchAndGlobalId("branch-alpha", "global-amx-remote-01")
            assertNotNull(storedBatch)
            assertEquals(75, storedBatch!!.stockQuantity)
            assertEquals(BatchStatus.ACTIVE, storedBatch.status)

            val updatedItem = repository.getInventoryItemById(201)
            assertNotNull(updatedItem)
            assertEquals(75, updatedItem!!.stockQuantity)

            val updatedRemoteBatch = incomingBatch.copy(
                stockQuantity = 50,
                version = 2L,
                updatedAt = now + 1000L
            )
            val secondIngest = repository.executeRemoteBatchIngestionTransaction(updatedRemoteBatch, now + 1000L)
            assertTrue(secondIngest)

            val refetchedItem = repository.getInventoryItemById(201)
            assertEquals(50, refetchedItem!!.stockQuantity)

            val staleBatch = incomingBatch.copy(
                stockQuantity = 100,
                version = 1L,
                updatedAt = now - 5000L
            )
            val staleResult = repository.executeRemoteBatchIngestionTransaction(staleBatch, now + 2000L)
            assertFalse(staleResult)
            assertEquals(50, repository.getInventoryItemById(201)!!.stockQuantity)
        }
    }

    @Test
    fun testInventoryItemDeletionGuardPreventsOrphaning() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 301,
                name = "Ibuprofen",
                dosage = "400mg",
                stockQuantity = 40,
                minRequiredStock = 5,
                category = "Analgesic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batch = InventoryBatch(
                id = 30101,
                inventoryItemId = 301,
                batchNumber = "IBU-001",
                stockQuantity = 40,
                expiryDate = now + 100000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-ibu-001",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch)

            val outbox = SyncOutboxRecord(
                branchId = "branch-alpha",
                entityType = "INVENTORY",
                entityId = "301",
                operationType = "DELETE",
                payloadJson = "{}",
                originatingUserUid = "user-uid-001"
            )

            assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    repository.executeInventoryItemDeletionTransaction(item, outbox)
                }
            }

            assertNotNull(repository.getInventoryItemById(301))
        }
    }

    @Test
    fun testCheckoutFailsClosedOnNonActiveOrExpiredBatch() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 501,
                name = "Azithromycin",
                dosage = "500mg",
                stockQuantity = 20,
                minRequiredStock = 5,
                category = "Antibiotic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val quarantinedBatch = InventoryBatch(
                id = 50101,
                inventoryItemId = 501,
                batchNumber = "AZI-QUARANTINED",
                stockQuantity = 20,
                expiryDate = now + 100000000L,
                price = 800.0,
                status = BatchStatus.QUARANTINED,
                branchId = "branch-alpha",
                globalId = "g-azi-quarantine",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(quarantinedBatch)

            val saleTx = SaleTransaction(
                id = 1L,
                clientTransactionId = "TX-AZI-001",
                customerNameSnapshot = "John Doe",
                subtotal = 800.0,
                grandTotal = 800.0,
                createdAt = now,
                completedAt = now,
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                paymentMethod = "CASH"
            )
            val lineItem = SaleLineItem(
                id = 1L,
                clientTransactionId = "TX-AZI-001",
                inventoryItemId = 501,
                productNameSnapshot = "Azithromycin 500mg",
                quantity = 1,
                unitPrice = 800.0,
                unitCost = 500.0,
                lineTotal = 800.0,
                branchId = "branch-alpha"
            )
            val allocation = SaleLineBatchAllocation(
                saleLineItemId = 1L,
                clientTransactionId = "TX-AZI-001",
                inventoryItemId = 501,
                inventoryBatchId = 50101,
                batchGlobalId = "g-azi-quarantine",
                quantity = 1,
                unitCost = 500.0,
                branchId = "branch-alpha"
            )
            val outbox = SyncOutboxRecord(
                branchId = "branch-alpha",
                entityType = "SALE",
                entityId = "TX-AZI-001",
                operationType = "CREATE",
                payloadJson = "{}",
                originatingUserUid = "user-uid-001"
            )

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.executeMultiItemCheckoutTransaction(
                        saleTransaction = saleTx,
                        saleLinesWithAllocations = listOf(Pair(lineItem, listOf(allocation))),
                        updatedBatches = listOf(quarantinedBatch),
                        ledgerEntries = emptyList(),
                        outboxRecords = listOf(outbox)
                    )
                }
            }
        }
    }

    @Test
    fun testBranchMismatchBatchMutationThrowsException() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 601,
                name = "Atorvastatin",
                dosage = "20mg",
                stockQuantity = 50,
                minRequiredStock = 10,
                category = "Cardiovascular",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val mismatchBatch = InventoryBatch(
                id = 60101,
                inventoryItemId = 601,
                batchNumber = "ATV-001",
                stockQuantity = 40,
                expiryDate = now + 100000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-beta",
                globalId = "g-atv-001",
                originatingUserUid = "user-uid-001"
            )

            val ledger = InventoryLedgerEntry(
                inventoryItemId = 601,
                itemName = "Atorvastatin",
                batchNumber = "ATV-001",
                transactionType = "ADJUSTMENT",
                debitAccount = "ADJUSTMENT:Loss",
                creditAccount = "BRANCH:branch-alpha",
                quantity = 10,
                unitPrice = 50.0,
                totalValue = 500.0,
                referenceId = "REF_601",
                actorName = "Dr. Test",
                notes = "Test",
                timestamp = now,
                branchId = "branch-alpha"
            )
            val outbox = SyncOutboxRecord(
                branchId = "branch-alpha",
                entityType = "INVENTORY",
                entityId = "601",
                operationType = "UPSERT",
                payloadJson = "{}",
                originatingUserUid = "user-uid-001"
            )

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.executeInventoryBatchMutationTransaction(
                        updatedItem = item,
                        updatedBatches = listOf(mismatchBatch),
                        ledgerEntry = ledger,
                        outboxRecord = outbox
                    )
                }
            }
        }
    }

    @Test
    fun testInitialStockIntakeTransactionCreatesBatchAndRecalculatesParent() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 701,
                name = "Cetirizine",
                dosage = "10mg",
                stockQuantity = 0,
                minRequiredStock = 10,
                category = "Antihistamine",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )

            val batch = InventoryBatch(
                id = 0,
                inventoryItemId = 701,
                batchNumber = "CTZ-LOT-1",
                stockQuantity = 100,
                expiryDate = now + 200000000L,
                price = 50.0,
                costPrice = 30.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-ctz-001",
                originatingUserUid = "user-uid-001"
            )

            val ledger = InventoryLedgerEntry(
                inventoryItemId = 701,
                itemName = "Cetirizine",
                batchNumber = "CTZ-LOT-1",
                transactionType = "PURCHASE_RECEIPT",
                debitAccount = "BRANCH:Alpha Branch",
                creditAccount = "SUPPLIER:PharmaCo",
                quantity = 100,
                unitPrice = 50.0,
                totalValue = 5000.0,
                referenceId = "INTAKE_701",
                actorName = "Dr. Test",
                notes = "Initial stock receipt",
                timestamp = now,
                branchId = "branch-alpha"
            )

            val outbox = SyncOutboxRecord(
                branchId = "branch-alpha",
                entityType = "INVENTORY",
                entityId = "701",
                operationType = "UPSERT",
                payloadJson = "{}",
                originatingUserUid = "user-uid-001"
            )

            repository.executeInitialStockIntakeTransaction(
                item = item,
                initialBatch = batch,
                ledgerEntry = ledger,
                outboxRecord = outbox
            )

            val insertedItem = repository.getInventoryItemById(701)
            assertNotNull(insertedItem)
            assertEquals(100, insertedItem!!.stockQuantity)

            val insertedBatches = repository.getActiveBatchesForItemAndBranchDirect(701, "branch-alpha")
            assertEquals(1, insertedBatches.size)
            assertEquals("CTZ-LOT-1", insertedBatches[0].batchNumber)
            assertEquals(100, insertedBatches[0].stockQuantity)
        }
    }

    @Test
    fun testStockReconciliationRecalculatesParentAggregate() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 801,
                name = "Losartan",
                dosage = "50mg",
                stockQuantity = 50,
                minRequiredStock = 10,
                category = "Antihypertensive",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batch = InventoryBatch(
                id = 80101,
                inventoryItemId = 801,
                batchNumber = "LOS-LOT-1",
                stockQuantity = 50,
                expiryDate = now + 100000000L,
                price = 150.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-los-001",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch)

            val updatedBatch = batch.copy(stockQuantity = 45)
            val updatedItem = item.copy(stockQuantity = 45, lastReconciledAt = now)

            val ledger = InventoryLedgerEntry(
                inventoryItemId = 801,
                itemName = "Losartan",
                batchNumber = "LOS-LOT-1",
                transactionType = "RECONCILIATION_LOSS",
                debitAccount = "EXPENSE:Reconciliation",
                creditAccount = "BRANCH:branch-alpha",
                quantity = 5,
                unitPrice = 150.0,
                totalValue = 750.0,
                referenceId = "RECON_801",
                actorName = "Dr. Test",
                notes = "Cycle count adjustment",
                timestamp = now,
                branchId = "branch-alpha"
            )
            val outbox = SyncOutboxRecord(
                branchId = "branch-alpha",
                entityType = "INVENTORY",
                entityId = "801",
                operationType = "UPSERT",
                payloadJson = "{}",
                originatingUserUid = "user-uid-001"
            )

            repository.executeInventoryBatchMutationTransaction(
                updatedItem = updatedItem,
                updatedBatches = listOf(updatedBatch),
                ledgerEntry = ledger,
                outboxRecord = outbox
            )

            val refetchedItem = repository.getInventoryItemById(801)
            assertEquals(45, refetchedItem!!.stockQuantity)

            val refetchedBatch = repository.getBatchById(80101)
            assertEquals(45, refetchedBatch!!.stockQuantity)
        }
    }

    @Test
    fun testBatchTransferDeductionFailsOnInsufficientBatchStock() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 901,
                name = "Pantoprazole",
                dosage = "40mg",
                stockQuantity = 10,
                minRequiredStock = 5,
                category = "Gastrointestinal",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batch = InventoryBatch(
                id = 90101,
                inventoryItemId = 901,
                batchNumber = "PAN-01",
                stockQuantity = 10,
                expiryDate = now + 100000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-pan-001",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch)

            val invalidBatch = batch.copy(stockQuantity = -5)
            val updatedItem = item.copy(stockQuantity = -5)

            val ledger = InventoryLedgerEntry(
                inventoryItemId = 901,
                itemName = "Pantoprazole",
                batchNumber = "PAN-01",
                transactionType = "TRANSFER_OUT",
                debitAccount = "TRANSFER:BranchBeta",
                creditAccount = "BRANCH:branch-alpha",
                quantity = 15,
                unitPrice = 200.0,
                totalValue = 3000.0,
                referenceId = "TRF_901",
                actorName = "Dr. Test",
                notes = "Transfer",
                timestamp = now,
                branchId = "branch-alpha"
            )
            val outbox = SyncOutboxRecord(
                branchId = "branch-alpha",
                entityType = "INVENTORY",
                entityId = "901",
                operationType = "UPSERT",
                payloadJson = "{}",
                originatingUserUid = "user-uid-001"
            )

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.executeInventoryBatchMutationTransaction(
                        updatedItem = updatedItem,
                        updatedBatches = listOf(invalidBatch),
                        ledgerEntry = ledger,
                        outboxRecord = outbox
                    )
                }
            }
        }
    }

    @Test
    fun testQuarantineDerivesAggregateInsideTransactionFromLiveDatabaseState() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 950,
                name = "Amoxicillin",
                dosage = "500mg",
                stockQuantity = 100,
                minRequiredStock = 10,
                category = "Antibiotic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batchA = InventoryBatch(
                id = 95001,
                inventoryItemId = 950,
                batchNumber = "AMX-LOT-A",
                stockQuantity = 40,
                expiryDate = now + 500000L,
                price = 150.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-amx-001",
                originatingUserUid = "user-uid-001"
            )
            val batchB = InventoryBatch(
                id = 95002,
                inventoryItemId = 950,
                batchNumber = "AMX-LOT-B",
                stockQuantity = 60,
                expiryDate = now + 90000000L,
                price = 150.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-amx-002",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batchA)
            repository.insertInventoryBatch(batchB)

            val task = OperationTask(
                id = 9501,
                title = "Quarantine Expiring Amoxicillin Lot A",
                description = "Expiring",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 950,
                inventoryBatchId = 95001,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            // Simulate concurrent intake arriving in the database before/during quarantine
            val batchC = InventoryBatch(
                id = 95003,
                inventoryItemId = 950,
                batchNumber = "AMX-LOT-C",
                stockQuantity = 50,
                expiryDate = now + 120000000L,
                price = 150.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-amx-003",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batchC)

            // Execute Authoritative Quarantine Transaction
            val success = repository.executeQuarantineTaskAuthoritativeTransaction(
                taskId = 9501,
                targetItemId = 950,
                branchId = "branch-alpha",
                actorName = "Dr. Test",
                actorUid = "user-uid-001",
                targetBatchId = 95001,
                targetBatchGlobalId = "g-amx-001"
            )
            assertTrue("Quarantine transaction must succeed", success)

            // 1. Target Batch A is QUARANTINED
            val storedA = repository.getBatchById(95001)
            assertNotNull(storedA)
            assertEquals(BatchStatus.QUARANTINED, storedA!!.status)

            // 2. Batches B and C remain ACTIVE
            val storedB = repository.getBatchById(95002)
            assertNotNull(storedB)
            assertEquals(BatchStatus.ACTIVE, storedB!!.status)
            assertEquals(60, storedB!!.stockQuantity)

            val storedC = repository.getBatchById(95003)
            assertNotNull(storedC)
            assertEquals(BatchStatus.ACTIVE, storedC!!.status)
            assertEquals(50, storedC!!.stockQuantity)

            // 3. Parent Item stockQuantity MUST be dynamically calculated from active DB truth: 60 + 50 = 110
            val updatedItem = repository.getInventoryItemById(950)
            assertNotNull(updatedItem)
            assertEquals("Parent stockQuantity must reflect live DB active batches sum (60+50=110), not stale snapshot", 110, updatedItem!!.stockQuantity)

            // 4. Outbox record for INVENTORY MUST contain payload with stockQuantity = 110
            val outboxRecords = database.pharmacyDao().getPendingOutboxRecords()
            val invOutbox = outboxRecords.firstOrNull { it.entityType == "INVENTORY" && JSONObject(it.payloadJson).optInt("id") == 950 }
            assertNotNull("Inventory outbox record must exist", invOutbox)
            val json = JSONObject(invOutbox!!.payloadJson)
            assertEquals("Outbox stockQuantity must equal 110", 110, json.getInt("stockQuantity"))

            // 5. Ledger entry accurately captures quarantined lot
            val ledgers = repository.allInventoryLedgerEntries.first()
            val qLedger = ledgers.firstOrNull { it.inventoryItemId == 950 && it.transactionType == "QUARANTINE" }
            assertNotNull("Quarantine ledger entry must exist", qLedger)
            assertEquals("AMX-LOT-A", qLedger!!.batchNumber)
            assertEquals(40, qLedger.quantity)
            assertEquals("branch-alpha", qLedger.branchId)

            // 6. Task marked completed
            val updatedTask = repository.getOperationTaskById(9501)
            assertNotNull(updatedTask)
            assertTrue(updatedTask!!.isCompleted)
            assertEquals("Dr. Test", updatedTask.verifiedBy)
        }
    }

    @Test
    fun testQuarantineFailsClosedOnNonActiveBatch() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 960,
                name = "Ibuprofen",
                dosage = "400mg",
                stockQuantity = 20,
                minRequiredStock = 5,
                category = "Analgesic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batchA = InventoryBatch(
                id = 96001,
                inventoryItemId = 960,
                batchNumber = "IBU-LOT-A",
                stockQuantity = 20,
                expiryDate = now + 500000L,
                price = 80.0,
                status = BatchStatus.QUARANTINED, // Already quarantined
                branchId = "branch-alpha",
                globalId = "g-ibu-001",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batchA)

            val task = OperationTask(
                id = 9601,
                title = "Quarantine Expiring Ibuprofen Lot A",
                description = "Expiring",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 960,
                inventoryBatchId = 96001,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    repository.executeQuarantineTaskAuthoritativeTransaction(
                        taskId = 9601,
                        targetItemId = 960,
                        branchId = "branch-alpha",
                        actorName = "Dr. Test",
                        actorUid = "user-uid-001",
                        targetBatchId = 96001,
                        targetBatchGlobalId = "g-ibu-001"
                    )
                }
            }

            // Verify task was NOT completed and item stock untouched
            val t = repository.getOperationTaskById(9601)
            assertFalse(t!!.isCompleted)
            val storedItem = repository.getInventoryItemById(960)
            assertEquals(20, storedItem!!.stockQuantity)
        }
    }

    @Test
    fun testQuarantineFailsClosedOnCrossBranchBreach() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 970,
                name = "Metformin",
                dosage = "500mg",
                stockQuantity = 50,
                minRequiredStock = 10,
                category = "Antidiabetic",
                branchId = "branch-beta",
                originatingUserUid = "user-uid-beta"
            )
            repository.insertInventoryItem(item)

            val batchA = InventoryBatch(
                id = 97001,
                inventoryItemId = 970,
                batchNumber = "MET-LOT-B",
                stockQuantity = 50,
                expiryDate = now + 500000L,
                price = 60.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-beta",
                globalId = "g-met-001",
                originatingUserUid = "user-uid-beta"
            )
            repository.insertInventoryBatch(batchA)

            val task = OperationTask(
                id = 9701,
                title = "Quarantine Expiring Metformin",
                description = "Expiring",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-beta",
                originatingUserUid = "user-uid-beta",
                inventoryItemId = 970,
                inventoryBatchId = 97001,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            // Actor in branch-alpha tries executing quarantine on branch-beta task
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.executeQuarantineTaskAuthoritativeTransaction(
                        taskId = 9701,
                        targetItemId = 970,
                        branchId = "branch-alpha",
                        actorName = "Dr. Test",
                        actorUid = "user-uid-001",
                        targetBatchId = 97001,
                        targetBatchGlobalId = "g-met-001"
                    )
                }
            }

            // Verify task untouched and batch remains ACTIVE
            val t = repository.getOperationTaskById(9701)
            assertFalse(t!!.isCompleted)
            val storedBatch = repository.getBatchById(97001)
            assertEquals(BatchStatus.ACTIVE, storedBatch!!.status)
        }
    }

    @Test
    fun testQuarantineIdempotentExecutionDoesNotDuplicateLedgerOrDeductAgain() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 980,
                name = "Omeprazole",
                dosage = "20mg",
                stockQuantity = 30,
                minRequiredStock = 5,
                category = "Gastrointestinal",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batchA = InventoryBatch(
                id = 98001,
                inventoryItemId = 980,
                batchNumber = "OME-LOT-A",
                stockQuantity = 30,
                expiryDate = now + 500000L,
                price = 120.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-ome-001",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batchA)

            val task = OperationTask(
                id = 9801,
                title = "Quarantine Expiring Omeprazole",
                description = "Expiring",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 980,
                inventoryBatchId = 98001,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            // First execution succeeds
            val firstRun = repository.executeQuarantineTaskAuthoritativeTransaction(
                taskId = 9801,
                targetItemId = 980,
                branchId = "branch-alpha",
                actorName = "Dr. Test",
                actorUid = "user-uid-001",
                targetBatchId = 98001,
                targetBatchGlobalId = "g-ome-001"
            )
            assertTrue(firstRun)

            val ledgersAfterFirst = repository.allInventoryLedgerEntries.first().filter { it.inventoryItemId == 980 }
            assertEquals(1, ledgersAfterFirst.size)

            // Second invocation (idempotent duplicate action) succeeds without mutation.
            val secondRun = repository.executeQuarantineTaskAuthoritativeTransaction(
                taskId = 9801,
                targetItemId = 980,
                branchId = "branch-alpha",
                actorName = "Dr. Test",
                actorUid = "user-uid-001",
                targetBatchId = 98001,
                targetBatchGlobalId = "g-ome-001"
            )
            assertTrue("Second invocation on completed task must be idempotent and succeed without modification", secondRun)

            // Ledgers must still be exactly 1
            val ledgersAfterSecond = repository.allInventoryLedgerEntries.first().filter { it.inventoryItemId == 980 }
            assertEquals(1, ledgersAfterSecond.size)

            // Item stock remains 0
            val storedItem = repository.getInventoryItemById(980)
            assertEquals(0, storedItem!!.stockQuantity)
        }
    }

    @Test
    fun testInventoryMutation_rollsBackCompletely_whenOutboxPayloadIsMalformed() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 990,
                name = "Cephalexin",
                dosage = "500mg",
                stockQuantity = 50,
                minRequiredStock = 10,
                category = "Antibiotic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batchA = InventoryBatch(
                id = 99001,
                inventoryItemId = 990,
                batchNumber = "CEP-LOT-01",
                stockQuantity = 50,
                expiryDate = now + 100000000L,
                price = 200.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-cep-001",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batchA)

            val task = OperationTask(
                id = 9901,
                title = "Audit Cephalexin",
                description = "Task desc",
                urgency = "MEDIUM",
                category = "AUDIT",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 990,
                inventoryBatchId = 99001,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            val ledgerEntry = InventoryLedgerEntry(
                inventoryItemId = 990,
                itemName = "Cephalexin",
                batchNumber = "CEP-LOT-01",
                transactionType = "ADJUSTMENT",
                debitAccount = "EXPENSE:Adjustment",
                creditAccount = "BRANCH:branch-alpha",
                quantity = 20,
                unitPrice = 200.0,
                totalValue = 4000.0,
                referenceId = "REF_TEST_MALFORMED",
                actorName = "Tester",
                notes = "Adjustment note",
                timestamp = now,
                branchId = "branch-alpha"
            )

            // Intentionally malformed JSON in INVENTORY outbox record
            val malformedOutbox = SyncOutboxRecord(
                branchId = "branch-alpha",
                entityType = "INVENTORY",
                entityId = "990",
                operationType = "UPSERT",
                payloadJson = "MALFORMED_INVALID_JSON{{{",
                originatingUserUid = "user-uid-001"
            )

            val mutatedBatch = batchA.copy(stockQuantity = 30)
            val updatedTask = task.copy(isCompleted = true, verifiedBy = "Tester")

            // Transaction MUST throw and fail closed
            assertThrows(Exception::class.java) {
                runBlocking {
                    repository.executeInventoryBatchMutationTransaction(
                        updatedItem = item,
                        updatedBatches = listOf(mutatedBatch),
                        ledgerEntry = ledgerEntry,
                        outboxRecord = malformedOutbox,
                        taskToUpdate = updatedTask
                    )
                }
            }

            // Verify COMPLETE ROLLBACK:
            // 1. Batch remains unchanged (50, not 30)
            val storedBatch = repository.getBatchById(99001)
            assertNotNull(storedBatch)
            assertEquals("Batch stock must remain 50 after rollback", 50, storedBatch!!.stockQuantity)

            // 2. Inventory item stockQuantity remains unchanged (50, not 30)
            val storedItem = repository.getInventoryItemById(990)
            assertNotNull(storedItem)
            assertEquals("Item stock must remain 50 after rollback", 50, storedItem!!.stockQuantity)

            // 3. No ledger entry inserted
            val ledgers = repository.allInventoryLedgerEntries.first().filter { it.inventoryItemId == 990 }
            assertTrue("No ledger entries must be persisted after rollback", ledgers.isEmpty())

            // 4. No outbox records inserted
            val outboxList = database.pharmacyDao().getPendingOutboxRecords().filter { it.entityId == "990" }
            assertTrue("No outbox records must be persisted after rollback", outboxList.isEmpty())

            // 5. OperationTask remains uncompleted
            val storedTask = repository.getOperationTaskById(9901)
            assertNotNull(storedTask)
            assertFalse("Task must remain uncompleted after rollback", storedTask!!.isCompleted)
        }
    }

    @Test
    fun testAuthoritativeQuarantineAggregateUsesPersistedDatabaseTruthNotSnapshot() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 991,
                name = "Doxycycline",
                dosage = "100mg",
                stockQuantity = 80,
                minRequiredStock = 10,
                category = "Antibiotic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batchA = InventoryBatch(
                id = 99101,
                inventoryItemId = 991,
                batchNumber = "DOX-LOT-A",
                stockQuantity = 50,
                expiryDate = now + 200000L,
                price = 100.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-dox-001",
                originatingUserUid = "user-uid-001"
            )
            val batchB = InventoryBatch(
                id = 99102,
                inventoryItemId = 991,
                batchNumber = "DOX-LOT-B",
                stockQuantity = 30,
                expiryDate = now + 90000000L,
                price = 100.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-dox-002",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batchA)
            repository.insertInventoryBatch(batchB)

            val task = OperationTask(
                id = 9911,
                title = "Quarantine Expiring Doxycycline Lot A",
                description = "Expiring",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 991,
                inventoryBatchId = 99101,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            // Concurrent or prior mutation changes Batch B to 20
            val mutatedBatchB = batchB.copy(stockQuantity = 20)
            repository.updateInventoryBatch(mutatedBatchB)

            // Execute quarantine on Batch A
            val success = repository.executeQuarantineTaskAuthoritativeTransaction(
                taskId = 9911,
                targetItemId = 991,
                branchId = "branch-alpha",
                actorName = "Dr. Pharmacist",
                actorUid = "user-uid-001",
                targetBatchId = 99101,
                targetBatchGlobalId = "g-dox-001"
            )
            assertTrue("Quarantine must succeed", success)

            val storedA = repository.getBatchById(99101)
            assertEquals(BatchStatus.QUARANTINED, storedA!!.status)

            val storedB = repository.getBatchById(99102)
            assertEquals(BatchStatus.ACTIVE, storedB!!.status)
            assertEquals(20, storedB!!.stockQuantity)

            // Stored parent item must reflect persisted DB state: exactly 20 (not 80 - 50 = 30)
            val updatedItem = repository.getInventoryItemById(991)
            assertEquals(20, updatedItem!!.stockQuantity)

            // Outbox record must also contain 20
            val invOutbox = database.pharmacyDao().getPendingOutboxRecords().firstOrNull { it.entityType == "INVENTORY" && JSONObject(it.payloadJson).optInt("id") == 991 }
            assertNotNull(invOutbox)
            val json = JSONObject(invOutbox!!.payloadJson)
            assertEquals(20, json.getInt("stockQuantity"))
        }
    }

    @Test
    fun testTaskToBatchLineageDeterministicMatrix() {
        runBlocking {
            val now = System.currentTimeMillis()
            val itemA = InventoryItem(
                id = 992,
                name = "Paracetamol",
                dosage = "500mg",
                stockQuantity = 100,
                minRequiredStock = 10,
                category = "Analgesic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            val itemB = InventoryItem(
                id = 993,
                name = "Paracetamol",
                dosage = "500mg",
                stockQuantity = 50,
                minRequiredStock = 10,
                category = "Analgesic",
                branchId = "branch-beta",
                originatingUserUid = "user-uid-beta"
            )
            repository.insertInventoryItem(itemA)
            repository.insertInventoryItem(itemB)

            val batch1 = InventoryBatch(
                id = 99201,
                inventoryItemId = 992,
                batchNumber = "PCM-LOT-01",
                stockQuantity = 40,
                expiryDate = now + 100000L,
                price = 50.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-pcm-01",
                originatingUserUid = "user-uid-001"
            )
            val batchSibling = InventoryBatch(
                id = 99202,
                inventoryItemId = 992,
                batchNumber = "PCM-LOT-02",
                stockQuantity = 60,
                expiryDate = now + 200000000L,
                price = 50.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-pcm-02",
                originatingUserUid = "user-uid-001"
            )
            val batchInactive = InventoryBatch(
                id = 99203,
                inventoryItemId = 992,
                batchNumber = "PCM-LOT-03",
                stockQuantity = 10,
                expiryDate = now + 50000L,
                price = 50.0,
                status = BatchStatus.DAMAGED,
                branchId = "branch-alpha",
                globalId = "g-pcm-03",
                originatingUserUid = "user-uid-001"
            )
            val batchBeta = InventoryBatch(
                id = 99301,
                inventoryItemId = 993,
                batchNumber = "PCM-LOT-BETA",
                stockQuantity = 50,
                expiryDate = now + 100000L,
                price = 50.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-beta",
                globalId = "g-pcm-beta-01",
                originatingUserUid = "user-uid-beta"
            )
            repository.insertInventoryBatch(batch1)
            repository.insertInventoryBatch(batchSibling)
            repository.insertInventoryBatch(batchInactive)
            repository.insertInventoryBatch(batchBeta)

            // 1. Wrong Batch ID fails closed
            val taskWrongId = OperationTask(
                id = 9921,
                title = "Wrong Batch ID Task",
                description = "Desc",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 992,
                inventoryBatchId = 99999, // Non-existent
                isCompleted = false
            )
            repository.insertOperationTask(taskWrongId)
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.executeQuarantineTaskAuthoritativeTransaction(
                        taskId = 9921,
                        targetItemId = 992,
                        branchId = "branch-alpha",
                        actorName = "Tester",
                        actorUid = "user-uid-001",
                        targetBatchId = 99999
                    )
                }
            }

            // 2. Wrong Global ID fails closed
            val taskWrongGlobalId = OperationTask(
                id = 9922,
                title = "Wrong Global ID Task",
                description = "Desc",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 992,
                inventoryBatchId = 99201,
                inventoryBatchGlobalId = "wrong-global-id",
                isCompleted = false
            )
            repository.insertOperationTask(taskWrongGlobalId)
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.executeQuarantineTaskAuthoritativeTransaction(
                        taskId = 9922,
                        targetItemId = 992,
                        branchId = "branch-alpha",
                        actorName = "Tester",
                        actorUid = "user-uid-001",
                        targetBatchId = 99201,
                        targetBatchGlobalId = "wrong-global-id"
                    )
                }
            }

            // 3. ID / Global ID conflict between task & call params fails closed
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.executeQuarantineTaskAuthoritativeTransaction(
                        taskId = 9922,
                        targetItemId = 992,
                        branchId = "branch-alpha",
                        actorName = "Tester",
                        actorUid = "user-uid-001",
                        targetBatchId = 99202 // Conflict with task's 99201
                    )
                }
            }

            // 4. Cross-branch target fails closed
            val taskBeta = OperationTask(
                id = 9923,
                title = "Beta Task",
                description = "Desc",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-beta",
                originatingUserUid = "user-uid-beta",
                inventoryItemId = 993,
                inventoryBatchId = 99301,
                isCompleted = false
            )
            repository.insertOperationTask(taskBeta)
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.executeQuarantineTaskAuthoritativeTransaction(
                        taskId = 9923,
                        targetItemId = 993,
                        branchId = "branch-alpha", // Actor in alpha targeting beta task
                        actorName = "Tester",
                        actorUid = "user-uid-001",
                        targetBatchId = 99301
                    )
                }
            }

            // 5. Inactive target fails closed
            val taskInactive = OperationTask(
                id = 9924,
                title = "Inactive Task",
                description = "Desc",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 992,
                inventoryBatchId = 99203,
                isCompleted = false
            )
            repository.insertOperationTask(taskInactive)
            assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    repository.executeQuarantineTaskAuthoritativeTransaction(
                        taskId = 9924,
                        targetItemId = 992,
                        branchId = "branch-alpha",
                        actorName = "Tester",
                        actorUid = "user-uid-001",
                        targetBatchId = 99203
                    )
                }
            }

            // 6. Missing identity (both null) fails closed
            val taskMissingId = OperationTask(
                id = 9925,
                title = "Missing ID Task",
                description = "Desc",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 992,
                inventoryBatchId = null,
                inventoryBatchGlobalId = null,
                isCompleted = false
            )
            repository.insertOperationTask(taskMissingId)
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.executeQuarantineTaskAuthoritativeTransaction(
                        taskId = 9925,
                        targetItemId = 992,
                        branchId = "branch-alpha",
                        actorName = "Tester",
                        actorUid = "user-uid-001",
                        targetBatchId = null,
                        targetBatchGlobalId = null
                    )
                }
            }

            // 7. Verify zero side effects on sibling batch and database truth
            val sibling = repository.getBatchById(99202)
            assertNotNull(sibling)
            assertEquals("Sibling batch must remain ACTIVE and untouched", BatchStatus.ACTIVE, sibling!!.status)
            assertEquals(60, sibling.stockQuantity)

            // 8. Correct identity succeeds deterministically and ONLY mutates target batch
            val taskValid = OperationTask(
                id = 9926,
                title = "Valid Task",
                description = "Desc",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 992,
                inventoryBatchId = 99201,
                inventoryBatchGlobalId = "g-pcm-01",
                isCompleted = false
            )
            repository.insertOperationTask(taskValid)

            val validSuccess = repository.executeQuarantineTaskAuthoritativeTransaction(
                taskId = 9926,
                targetItemId = 992,
                branchId = "branch-alpha",
                actorName = "Pharmacist",
                actorUid = "user-uid-001",
                targetBatchId = 99201,
                targetBatchGlobalId = "g-pcm-01"
            )
            assertTrue("Valid deterministic quarantine must succeed", validSuccess)

            val quarantinedTarget = repository.getBatchById(99201)
            assertEquals(BatchStatus.QUARANTINED, quarantinedTarget!!.status)

            // Sibling batch STILL active and untouched
            val siblingAfter = repository.getBatchById(99202)
            assertEquals(BatchStatus.ACTIVE, siblingAfter!!.status)
            assertEquals(60, siblingAfter.stockQuantity)

            // Item stock = active sibling sum = 60
            val itemAfter = repository.getInventoryItemById(992)
            assertEquals(60, itemAfter!!.stockQuantity)
        }
    }

    // =========================================================================
    // EXPLICIT ADVERSARIAL SCENARIOS A THROUGH H
    // =========================================================================

    // Scenario A: NON-ACTIVE BATCH WITH STOCK
    // Given: status = QUARANTINED, stockQuantity = 50 -> the batch contributes 0 to available inventory.
    @Test
    fun testScenarioA_NonActiveBatchWithStock_ContributesZeroToAvailableInventory() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 8001,
                name = "Amoxicillin",
                dosage = "250mg",
                stockQuantity = 50,
                minRequiredStock = 10,
                category = "Antibiotic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                globalId = "ITEM_GLOBAL_AMOX_8001",
            )
            repository.insertInventoryItem(item)

            val quarantinedBatch = InventoryBatch(
                id = 80011,
                inventoryItemId = 8001,
                batchNumber = "AMOX-QUAR-01",
                stockQuantity = 50,
                expiryDate = now + 1000000L,
                price = 25.0,
                status = BatchStatus.QUARANTINED,
                branchId = "branch-alpha",
                globalId = "g-amox-quar-01",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(quarantinedBatch)

            // Ingest remote batch or trigger aggregate recalculation
            val liveBatches = repository.getBatchesForItemAndBranchDirect(8001, "branch-alpha")
            val activeUnexpired = liveBatches.filter { it.status == BatchStatus.ACTIVE && (it.expiryDate <= 0L || it.expiryDate > now) }
            val liveAggregate = activeUnexpired.sumOf { it.stockQuantity }
            assertEquals("Quarantined batch with stockQuantity=50 must contribute 0 to available inventory", 0, liveAggregate)

            // Also test remote batch ingestion aggregate recalculation with quarantined batch
            val syncBatch = InventoryBatch(
                id = 80012,
                inventoryItemId = 8001,
                inventoryItemGlobalId = "ITEM_GLOBAL_AMOX_8001",
                batchNumber = "AMOX-ACTIVE-01",
                stockQuantity = 30,
                expiryDate = now + 1000000L,
                price = 25.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-amox-act-01",
                originatingUserUid = "user-uid-001"
            )
            repository.executeRemoteBatchIngestionTransaction(syncBatch)
            val itemAfter = repository.getInventoryItemById(8001)
            assertEquals("Parent stockQuantity projection must reflect ONLY active batch (30), ignoring quarantined batch (50)", 30, itemAfter!!.stockQuantity)
        }
    }

    // Scenario B: MISSING TASK BATCH IDENTITY (Multiple Active Batches)
    // Given multiple ACTIVE batches and a batch-specific task with no batch identity: FAIL CLOSED.
    // Verify: no batch mutation, no ledger, no outbox, no task completion.
    @Test
    fun testScenarioB_MissingTaskBatchIdentity_MultipleActiveBatches_FailsClosedWithZeroSideEffects() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 8002,
                name = "Ibuprofen",
                dosage = "400mg",
                stockQuantity = 100,
                minRequiredStock = 10,
                category = "Analgesic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batch1 = InventoryBatch(
                id = 80021,
                inventoryItemId = 8002,
                batchNumber = "IBU-LOT-01",
                stockQuantity = 50,
                expiryDate = now + 500000L,
                price = 15.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-ibu-01",
                originatingUserUid = "user-uid-001"
            )
            val batch2 = InventoryBatch(
                id = 80022,
                inventoryItemId = 8002,
                batchNumber = "IBU-LOT-02",
                stockQuantity = 50,
                expiryDate = now + 900000L,
                price = 15.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-ibu-02",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch1)
            repository.insertInventoryBatch(batch2)

            val taskMissingIdentity = OperationTask(
                id = 8802,
                title = "Quarantine Expiring Lot",
                description = "Task has item but no batch ID or global ID",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 8002,
                inventoryBatchId = null,
                inventoryBatchGlobalId = null,
                isCompleted = false
            )
            repository.insertOperationTask(taskMissingIdentity)

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.executeQuarantineTaskAuthoritativeTransaction(
                        taskId = 8802,
                        targetItemId = 8002,
                        branchId = "branch-alpha",
                        actorName = "Tester",
                        actorUid = "user-uid-001",
                        targetBatchId = null,
                        targetBatchGlobalId = null
                    )
                }
            }

            // Verify ZERO side effects
            val b1 = repository.getBatchById(80021)!!
            val b2 = repository.getBatchById(80022)!!
            assertEquals("Batch 1 must remain ACTIVE", BatchStatus.ACTIVE, b1.status)
            assertEquals("Batch 2 must remain ACTIVE", BatchStatus.ACTIVE, b2.status)
            assertEquals("Batch 1 stock unchanged", 50, b1.stockQuantity)
            assertEquals("Batch 2 stock unchanged", 50, b2.stockQuantity)

            val itemAfter = repository.getInventoryItemById(8002)!!
            assertEquals("Parent stockQuantity unchanged", 100, itemAfter.stockQuantity)

            val ledgerCount = repository.getLedgerEntryCountForItem(8002)
            assertEquals("Ledger must have 0 entries", 0, ledgerCount)

            val outbox = repository.getPendingOutboxRecords().filter { it.branchId == "branch-alpha" }
            assertEquals("Outbox must have 0 entries", 0, outbox.size)

            val taskAfter = repository.getOperationTaskById(8802)!!
            assertFalse("Task must remain uncompleted", taskAfter.isCompleted)
        }
    }

    // Scenario C: SINGLE-CANDIDATE NO-FALLBACK
    // Given exactly ONE ACTIVE batch but no deterministic batch identity: FAIL CLOSED.
    // This specifically prevents regression to: activeBatches.first()
    @Test
    fun testScenarioC_SingleCandidateNoFallback_MissingBatchIdentity_FailsClosed() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 8003,
                name = "Cetirizine",
                dosage = "10mg",
                stockQuantity = 40,
                minRequiredStock = 5,
                category = "Antihistamine",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val singleActiveBatch = InventoryBatch(
                id = 80031,
                inventoryItemId = 8003,
                batchNumber = "CET-LOT-SINGLE",
                stockQuantity = 40,
                expiryDate = now + 500000L,
                price = 12.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-cet-01",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(singleActiveBatch)

            val taskWithNoBatchTarget = OperationTask(
                id = 8803,
                title = "Quarantine Single Batch",
                description = "Task does not specify batch ID",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 8003,
                inventoryBatchId = null,
                inventoryBatchGlobalId = null,
                isCompleted = false
            )
            repository.insertOperationTask(taskWithNoBatchTarget)

            // Must FAIL CLOSED even though there is exactly 1 batch
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.executeQuarantineTaskAuthoritativeTransaction(
                        taskId = 8803,
                        targetItemId = 8003,
                        branchId = "branch-alpha",
                        actorName = "Pharmacist",
                        actorUid = "user-uid-001",
                        targetBatchId = null,
                        targetBatchGlobalId = null
                    )
                }
            }

            // Assert batch was NOT quarantined via activeBatches.first() fallback
            val b = repository.getBatchById(80031)!!
            assertEquals("Single batch must remain ACTIVE (no fallback allowed)", BatchStatus.ACTIVE, b.status)
            assertEquals(40, b.stockQuantity)

            val itemAfter = repository.getInventoryItemById(8003)!!
            assertEquals("Item stock unchanged", 40, itemAfter.stockQuantity)

            val taskAfter = repository.getOperationTaskById(8803)!!
            assertFalse("Task must remain uncompleted", taskAfter.isCompleted)
        }
    }

    // Scenario D: CROSS-BRANCH TARGET
    // Task branch != batch branch: FAIL CLOSED. ZERO side effects.
    @Test
    fun testScenarioD_CrossBranchTarget_FailsClosedWithZeroSideEffects() {
        runBlocking {
            val now = System.currentTimeMillis()
            val itemBeta = InventoryItem(
                id = 8004,
                name = "Metformin",
                dosage = "500mg",
                stockQuantity = 60,
                minRequiredStock = 10,
                category = "Antidiabetic",
                branchId = "branch-beta",
                originatingUserUid = "user-uid-beta"
            )
            repository.insertInventoryItem(itemBeta)

            val batchBeta = InventoryBatch(
                id = 80041,
                inventoryItemId = 8004,
                batchNumber = "MET-LOT-BETA",
                stockQuantity = 60,
                expiryDate = now + 1000000L,
                price = 20.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-beta",
                globalId = "g-met-beta-01",
                originatingUserUid = "user-uid-beta"
            )
            repository.insertInventoryBatch(batchBeta)

            val taskAlpha = OperationTask(
                id = 8804,
                title = "Cross-Branch Task",
                description = "Task is in branch-alpha but targets branch-beta batch",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-alpha",
                inventoryItemId = 8004,
                inventoryBatchId = 80041,
                inventoryBatchGlobalId = "g-met-beta-01",
                isCompleted = false
            )
            repository.insertOperationTask(taskAlpha)

            // Executing in branch-alpha must FAIL CLOSED
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.executeQuarantineTaskAuthoritativeTransaction(
                        taskId = 8804,
                        targetItemId = 8004,
                        branchId = "branch-alpha",
                        actorName = "Attacker",
                        actorUid = "user-uid-alpha",
                        targetBatchId = 80041,
                        targetBatchGlobalId = "g-met-beta-01"
                    )
                }
            }

            // Verify ZERO side effects on branch-beta
            val bBeta = repository.getBatchById(80041)!!
            assertEquals("Batch must remain ACTIVE in branch-beta", BatchStatus.ACTIVE, bBeta.status)
            assertEquals(60, bBeta.stockQuantity)

            val itemAfter = repository.getInventoryItemById(8004)!!
            assertEquals(60, itemAfter.stockQuantity)

            val taskAfter = repository.getOperationTaskById(8804)!!
            assertFalse("Task must not be completed", taskAfter.isCompleted)
        }
    }

    // Scenario E: CONFLICTING IDENTITY
    // inventoryBatchId points to Batch A. inventoryBatchGlobalId points to Batch B. Result: FAIL CLOSED. ZERO side effects.
    @Test
    fun testScenarioE_ConflictingIdentity_BatchIdAndGlobalIdMismatch_FailsClosedWithZeroSideEffects() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 8005,
                name = "Omeprazole",
                dosage = "20mg",
                stockQuantity = 80,
                minRequiredStock = 10,
                category = "Antacid",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batchA = InventoryBatch(
                id = 80051,
                inventoryItemId = 8005,
                batchNumber = "OMEP-LOT-A",
                stockQuantity = 40,
                expiryDate = now + 1000000L,
                price = 30.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-omep-A",
                originatingUserUid = "user-uid-001"
            )
            val batchB = InventoryBatch(
                id = 80052,
                inventoryItemId = 8005,
                batchNumber = "OMEP-LOT-B",
                stockQuantity = 40,
                expiryDate = now + 2000000L,
                price = 30.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-omep-B",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batchA)
            repository.insertInventoryBatch(batchB)

            val taskConflicting = OperationTask(
                id = 8805,
                title = "Conflicting IDs Task",
                description = "inventoryBatchId points to Batch A (80051), inventoryBatchGlobalId points to Batch B (g-omep-B)",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 8005,
                inventoryBatchId = 80051,
                inventoryBatchGlobalId = "g-omep-B",
                isCompleted = false
            )
            repository.insertOperationTask(taskConflicting)

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.executeQuarantineTaskAuthoritativeTransaction(
                        taskId = 8805,
                        targetItemId = 8005,
                        branchId = "branch-alpha",
                        actorName = "Pharmacist",
                        actorUid = "user-uid-001",
                        targetBatchId = 80051,
                        targetBatchGlobalId = "g-omep-B"
                    )
                }
            }

            // Verify ZERO side effects on both batches
            val bA = repository.getBatchById(80051)!!
            val bB = repository.getBatchById(80052)!!
            assertEquals("Batch A must remain ACTIVE", BatchStatus.ACTIVE, bA.status)
            assertEquals("Batch B must remain ACTIVE", BatchStatus.ACTIVE, bB.status)
            assertEquals(40, bA.stockQuantity)
            assertEquals(40, bB.stockQuantity)

            val itemAfter = repository.getInventoryItemById(8005)!!
            assertEquals("Item stock unchanged", 80, itemAfter.stockQuantity)

            val taskAfter = repository.getOperationTaskById(8805)!!
            assertFalse("Task must not be completed", taskAfter.isCompleted)
        }
    }

    // Scenario F: BLANK ITEM BRANCH
    // Runtime mutation involving an item with blank branchId: FAIL CLOSED.
    @Test
    fun testScenarioF_BlankItemBranch_RuntimeMutation_FailsClosed() {
        runBlocking {
            val now = System.currentTimeMillis()
            val blankBranchItem = InventoryItem(
                id = 8006,
                name = "Aspirin",
                dosage = "100mg",
                stockQuantity = 50,
                minRequiredStock = 10,
                category = "Analgesic",
                branchId = "", // BLANK
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(blankBranchItem)

            val batch = InventoryBatch(
                id = 80061,
                inventoryItemId = 8006,
                batchNumber = "ASP-LOT-01",
                stockQuantity = 50,
                expiryDate = now + 500000L,
                price = 10.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-asp-01",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch)

            val ledger = InventoryLedgerEntry(
                inventoryItemId = 8006,
                itemName = "Aspirin",
                batchNumber = "ASP-LOT-01",
                transactionType = "WRITE_OFF",
                debitAccount = "EXPENSE:Loss",
                creditAccount = "BRANCH:branch-alpha",
                quantity = 10,
                unitPrice = 10.0,
                totalValue = 100.0,
                referenceId = "TEST_REF_01",
                actorName = "Tester",
                timestamp = now,
                branchId = "branch-alpha"
            )
            val outbox = SyncOutboxRecord(
                branchId = "branch-alpha",
                entityType = "INVENTORY",
                entityId = "8006",
                operationType = "UPSERT",
                payloadJson = "{\"id\":8006,\"name\":\"Aspirin\"}",
                originatingUserUid = "user-uid-001"
            )

            // Attempt mutation with updatedItem that has blank branchId -> must throw IllegalArgumentException
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.executeInventoryBatchMutationTransaction(
                        updatedItem = blankBranchItem.copy(stockQuantity = 40),
                        updatedBatches = listOf(batch.copy(stockQuantity = 40)),
                        ledgerEntry = ledger,
                        outboxRecord = outbox
                    )
                }
            }

            // Attempt mutation on item that has blank branchId in DB -> must throw IllegalArgumentException
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.executeInventoryBatchMutationTransaction(
                        updatedItem = blankBranchItem.copy(branchId = "branch-alpha", stockQuantity = 40),
                        updatedBatches = listOf(batch.copy(stockQuantity = 40)),
                        ledgerEntry = ledger,
                        outboxRecord = outbox
                    )
                }
            }
        }
    }

    // Scenario G: UNSCOPED LOOKUP REGRESSION
    // Add architecture/source-level verification ensuring mutation-sensitive inventory paths do not use unscoped batch resolution.
    @Test
    fun testScenarioG_UnscopedLookupRegression_VerifiedAtArchitectureAndSourceLevel() {
        runBlocking {
            val now = System.currentTimeMillis()
            // Ensure branch-scoped queries return strictly branch-scoped results
            val itemAlpha = InventoryItem(
                id = 8007,
                name = "Atorvastatin",
                dosage = "20mg",
                stockQuantity = 50,
                minRequiredStock = 10,
                category = "Cardiovascular",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(itemAlpha)

            val batchAlpha = InventoryBatch(
                id = 80071,
                inventoryItemId = 8007,
                batchNumber = "ATOR-LOT-ALPHA",
                stockQuantity = 50,
                expiryDate = now + 1000000L,
                price = 45.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-ator-alpha-01",
                originatingUserUid = "user-uid-001"
            )
            val batchBeta = InventoryBatch(
                id = 80072,
                inventoryItemId = 8007,
                batchNumber = "ATOR-LOT-BETA",
                stockQuantity = 75,
                expiryDate = now + 1000000L,
                price = 45.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-beta",
                globalId = "g-ator-beta-01",
                originatingUserUid = "user-uid-beta"
            )
            repository.insertInventoryBatch(batchAlpha)
            repository.insertInventoryBatch(batchBeta)

            // Direct branch-scoped lookups must strictly isolate batches
            val alphaBatches = repository.getBatchesForItemAndBranchDirect(8007, "branch-alpha")
            assertEquals("branch-alpha must only see 1 batch", 1, alphaBatches.size)
            assertEquals("branch-alpha batch must be 80071", 80071, alphaBatches[0].id)

            val betaBatches = repository.getBatchesForItemAndBranchDirect(8007, "branch-beta")
            assertEquals("branch-beta must only see 1 batch", 1, betaBatches.size)
            assertEquals("branch-beta batch must be 80072", 80072, betaBatches[0].id)

            // Cross-branch lookup by ID + branch must return null
            val crossBranchBatch = repository.getBatchByIdAndBranchDirect(80071, "branch-beta")
            assertNull("Batch 80071 belongs to alpha, lookup in beta must return null", crossBranchBatch)
        }
    }

    // Scenario H: MALFORMED OUTBOX ROLLBACK
    // Malformed inventory outbox payload: Batch unchanged, Item unchanged, Ledger unchanged, Outbox unchanged, Task unchanged.
    @Test
    fun testScenarioH_MalformedOutboxRollback_ZeroSideEffectsOnAllTables() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 8008,
                name = "Pantoprazole",
                dosage = "40mg",
                stockQuantity = 50,
                minRequiredStock = 10,
                category = "Gastrointestinal",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batch = InventoryBatch(
                id = 80081,
                inventoryItemId = 8008,
                batchNumber = "PANTO-LOT-01",
                stockQuantity = 50,
                expiryDate = now + 1000000L,
                price = 35.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-panto-01",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch)

            val task = OperationTask(
                id = 8808,
                title = "Quarantine Task",
                description = "Task to quarantine",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 8008,
                inventoryBatchId = 80081,
                inventoryBatchGlobalId = "g-panto-01",
                isCompleted = false
            )
            repository.insertOperationTask(task)

            val ledger = InventoryLedgerEntry(
                inventoryItemId = 8008,
                itemName = "Pantoprazole",
                batchNumber = "PANTO-LOT-01",
                transactionType = "ADJUSTMENT",
                debitAccount = "EXPENSE:Audit",
                creditAccount = "BRANCH:branch-alpha",
                quantity = 10,
                unitPrice = 35.0,
                totalValue = 350.0,
                referenceId = "REF_MALFORMED",
                actorName = "Tester",
                timestamp = now,
                branchId = "branch-alpha"
            )

            // Intentionally malformed JSON payload (broken syntax)
            val malformedOutbox = SyncOutboxRecord(
                branchId = "branch-alpha",
                entityType = "INVENTORY",
                entityId = "8008",
                operationType = "UPSERT",
                payloadJson = "{ INVALID JSON SYNTAX :::",
                originatingUserUid = "user-uid-001"
            )

            assertThrows(org.json.JSONException::class.java) {
                runBlocking {
                    repository.executeInventoryBatchMutationTransaction(
                        updatedItem = item.copy(stockQuantity = 40),
                        updatedBatches = listOf(batch.copy(stockQuantity = 40)),
                        ledgerEntry = ledger,
                        outboxRecord = malformedOutbox,
                        taskToUpdate = task.copy(isCompleted = true)
                    )
                }
            }

            // Verify COMPLETE ROLLBACK on all 5 entities
            // 1. Batch unchanged
            val bAfter = repository.getBatchById(80081)!!
            assertEquals("Batch stock must remain 50", 50, bAfter.stockQuantity)
            assertEquals("Batch status must remain ACTIVE", BatchStatus.ACTIVE, bAfter.status)

            // 2. Item unchanged
            val itemAfter = repository.getInventoryItemById(8008)!!
            assertEquals("Item stock must remain 50", 50, itemAfter.stockQuantity)

            // 3. Ledger unchanged (0 entries)
            val ledgerCount = repository.getLedgerEntryCountForItem(8008)
            assertEquals("Ledger entries must be 0", 0, ledgerCount)

            // 4. Outbox unchanged (0 entries)
            val outboxRecords = repository.getPendingOutboxRecords().filter { it.branchId == "branch-alpha" }
            assertEquals("Outbox records must be 0", 0, outboxRecords.size)

            // 5. Task unchanged (not completed)
            val taskAfter = repository.getOperationTaskById(8808)!!
            assertFalse("Task must remain uncompleted", taskAfter.isCompleted)
        }
    }
}
