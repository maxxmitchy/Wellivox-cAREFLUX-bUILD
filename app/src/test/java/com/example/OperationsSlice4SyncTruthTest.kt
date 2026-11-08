package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.BatchStatus
import com.example.data.InventoryBatch
import com.example.data.InventoryItem
import com.example.data.InventoryLedgerEntry
import com.example.data.OperationTask
import com.example.data.PharmacyDatabase
import com.example.data.sync.SyncOutboxRecord
import com.example.ui.PharmacyViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OperationsSlice4SyncTruthTest {

    private lateinit var database: PharmacyDatabase
    private lateinit var viewModel: PharmacyViewModel
    private lateinit var viewModelStore: androidx.lifecycle.ViewModelStore
    private lateinit var application: Application
    private var previousAppSettings: Map<String, *> = emptyMap<String, Any?>()

    private val branchA = "BRANCH_LAGOS_01"
    private val branchB = "BRANCH_ABUJA_02"
    private val testUserUid = "USER_PHARMACIST_01"

    @Before
    fun setup() {
        application = ApplicationProvider.getApplicationContext()
        val prefs = application.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
        previousAppSettings = prefs.all.toMap()
        prefs.edit()
            .putString("cached_branch_id", branchA)
            .putString("cached_uid", testUserUid)
            .putString("current_pharmacist_branch_id", branchA)
            .putString("current_pharmacist_name", "Dr. Test Pharmacist")
            .commit()

        database = androidx.room.Room.inMemoryDatabaseBuilder(application, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        PharmacyDatabase.setTestInstance(database)
        viewModelStore = androidx.lifecycle.ViewModelStore()
        viewModel = androidx.lifecycle.ViewModelProvider(
            viewModelStore,
            PharmacyViewModel.Factory(application)
        )[PharmacyViewModel::class.java]
        viewModel.setIsCurrentUserSystemAdmin(true)
        ShadowLooper.idleMainLooper()
    }

    @After
    fun tearDown() {
        viewModelStore.clear()
        ShadowLooper.idleMainLooper()
        com.example.data.auth.AuthRepository.clearTestOverrides()
        PharmacyDatabase.setTestInstance(null)
        database.close()
        restoreAppSettings()
    }

    private fun restoreAppSettings() {
        val prefs = application.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
        val editor = prefs.edit().clear()
        previousAppSettings.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toMutableSet())
            }
        }
        editor.commit()
    }

    @Test
    fun testQuarantineAuthoritativeTransaction_idempotentRetry_preservesExactlyOnceEffect() = runBlocking {
        val dao = database.pharmacyDao()
        val now = System.currentTimeMillis()

        // 1. Seed Parent Item and Batch
        val item = InventoryItem(
            id = 501,
            name = "Amoxicillin 500mg",
            dosage = "500mg",
            stockQuantity = 100,
            minRequiredStock = 10,
            price = 15.0,
            category = "Antibiotics",
            branchId = branchA,
            originatingUserUid = testUserUid,
            lastUpdated = now
        )
        dao.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 801,
            inventoryItemId = 501,
            batchNumber = "BATCH-AMX-01",
            stockQuantity = 100,
            price = 15.0,
            expiryDate = now + 90L * 86400000L,
            status = BatchStatus.ACTIVE,
            branchId = branchA,
            originatingUserUid = testUserUid,
            globalId = "GLOBAL-BATCH-801",
            version = 1L
        )
        dao.insertInventoryBatch(batch)

        // 2. Seed Quarantine Task
        val task = OperationTask(
            id = 901,
            title = "Quarantine Expired Lot: Amoxicillin",
            description = "Quarantine contaminated lot",
            urgency = "Critical",
            category = "Quality",
            branchId = branchA,
            originatingUserUid = testUserUid,
            inventoryItemId = 501,
            inventoryBatchId = 801,
            inventoryBatchGlobalId = "GLOBAL-BATCH-801",
            taskType = "QUARANTINE_ACTION"
        )
        dao.insertOperationTask(task)

        // 3. First execution
        val firstResult = dao.executeQuarantineTaskAuthoritativeTransaction(
            taskId = 901,
            targetItemId = 501,
            branchId = branchA,
            actorName = "Dr. Test Pharmacist",
            actorUid = testUserUid,
            targetBatchId = 801,
            targetBatchGlobalId = "GLOBAL-BATCH-801"
        )
        assertTrue("First quarantine execution should succeed", firstResult)

        // Verify post-mutation state
        val updatedBatch1 = dao.getBatchByIdAndBranchDirect(801, branchA)
        assertNotNull(updatedBatch1)
        assertEquals(BatchStatus.QUARANTINED, updatedBatch1?.status)

        val updatedItem1 = dao.getInventoryItemById(501)
        assertNotNull(updatedItem1)
        assertEquals(0, updatedItem1?.stockQuantity)

        val updatedTask1 = dao.getOperationTaskById(901)
        assertNotNull(updatedTask1)
        assertTrue(updatedTask1!!.isCompleted)

        val ledgers1 = dao.getLedgerEntriesByReferenceId("QUARANTINE_TASK_901")
        assertEquals("Exactly 1 ledger entry must be created", 1, ledgers1.size)
        assertEquals("QUARANTINE", ledgers1[0].transactionType)
        assertEquals(100, ledgers1[0].quantity)

        val outboxRecords1 = dao.getPendingOutboxRecords(0L)
        val quarantineInvOutbox = outboxRecords1.find { it.entityType == "INVENTORY" && it.clientTransactionId == "QUARANTINE_TASK_901" }
        val quarantineTaskOutbox = outboxRecords1.find { it.entityType == "TASK" && it.clientTransactionId == "QUARANTINE_TASK_901_TASK" }
        assertNotNull("Inventory outbox record must carry clientTransactionId", quarantineInvOutbox)
        assertNotNull("Task outbox record must carry clientTransactionId", quarantineTaskOutbox)

        // 4. Second execution (Retry / Replay)
        val secondResult = dao.executeQuarantineTaskAuthoritativeTransaction(
            taskId = 901,
            targetItemId = 501,
            branchId = branchA,
            actorName = "Dr. Test Pharmacist",
            actorUid = testUserUid,
            targetBatchId = 801,
            targetBatchGlobalId = "GLOBAL-BATCH-801"
        )
        assertTrue("Replay of quarantine execution must succeed idempotently", secondResult)

        // Verify that exactly-once effect is preserved (no duplicate ledger entries, no negative stock)
        val ledgers2 = dao.getLedgerEntriesByReferenceId("QUARANTINE_TASK_901")
        assertEquals("Retry must NOT duplicate ledger entries", 1, ledgers2.size)

        val updatedItem2 = dao.getInventoryItemById(501)
        assertEquals(0, updatedItem2?.stockQuantity)
    }

    @Test
    fun testInventoryReconciliation_idempotentRetry_noDuplicateLedgerOrStockMovement() = runBlocking {
        val dao = database.pharmacyDao()
        val now = System.currentTimeMillis()

        // 1. Seed Parent Item and Batch with 50 units
        val item = InventoryItem(
            id = 502,
            name = "Metformin 500mg",
            dosage = "500mg",
            stockQuantity = 50,
            minRequiredStock = 10,
            price = 10.0,
            category = "Diabetes",
            branchId = branchA,
            originatingUserUid = testUserUid,
            lastUpdated = now
        )
        dao.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 802,
            inventoryItemId = 502,
            batchNumber = "BATCH-MET-01",
            stockQuantity = 50,
            price = 10.0,
            expiryDate = now + 90L * 86400000L,
            status = BatchStatus.ACTIVE,
            branchId = branchA,
            originatingUserUid = testUserUid,
            globalId = "GLOBAL-BATCH-802",
            version = 1L
        )
        dao.insertInventoryBatch(batch)

        val task = OperationTask(
            id = 902,
            title = "Cycle Count: Metformin",
            description = "Physical audit count",
            urgency = "Normal",
            category = "Inventory",
            branchId = branchA,
            originatingUserUid = testUserUid,
            inventoryItemId = 502,
            inventoryBatchId = 802,
            inventoryBatchGlobalId = "GLOBAL-BATCH-802",
            taskType = "CYCLE_COUNT"
        )
        dao.insertOperationTask(task)

        // 2. Perform reconciliation with counted quantity = 45 (discrepancy: -5)
        val result1 = viewModel.executeTaskInventoryReconciliation(task, countedQuantity = 45)
        assertTrue("First reconciliation must succeed", result1.isSuccess)

        // Verify post-mutation stock
        val itemAfterRecon1 = dao.getInventoryItemById(502)
        assertEquals(45, itemAfterRecon1?.stockQuantity)

        val batchAfterRecon1 = dao.getBatchByIdAndBranchDirect(802, branchA)
        assertEquals(45, batchAfterRecon1?.stockQuantity)

        val reconRefId = "TASK_RECON_902_502"
        val ledgers1 = dao.getLedgerEntriesByReferenceId(reconRefId)
        assertEquals("Exactly 1 ledger entry must be created", 1, ledgers1.size)
        assertEquals("RECONCILIATION_LOSS", ledgers1[0].transactionType)
        assertEquals(5, ledgers1[0].quantity)

        // 3. Retry reconciliation with the same task and counted quantity
        val result2 = viewModel.executeTaskInventoryReconciliation(task, countedQuantity = 45)
        assertTrue("Replay reconciliation must succeed idempotently", result2.isSuccess)

        // Stock must NOT be reduced again to 40!
        val itemAfterRecon2 = dao.getInventoryItemById(502)
        assertEquals("Stock must remain at 45 and not double-deduct", 45, itemAfterRecon2?.stockQuantity)

        val batchAfterRecon2 = dao.getBatchByIdAndBranchDirect(802, branchA)
        assertEquals("Batch stock must remain at 45", 45, batchAfterRecon2?.stockQuantity)

        val ledgers2 = dao.getLedgerEntriesByReferenceId(reconRefId)
        assertEquals("No duplicate ledger entry on retry", 1, ledgers2.size)
    }

    @Test
    fun testAtomicTaskInventoryLedgerOutboxCommit_inSingleTransaction() = runBlocking {
        val dao = database.pharmacyDao()
        val now = System.currentTimeMillis()

        val item = InventoryItem(
            id = 503,
            name = "Paracetamol 500mg",
            dosage = "500mg",
            stockQuantity = 20,
            minRequiredStock = 5,
            price = 5.0,
            category = "Analgesics",
            branchId = branchA,
            originatingUserUid = testUserUid,
            lastUpdated = now
        )
        dao.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 803,
            inventoryItemId = 503,
            batchNumber = "BATCH-PARA-01",
            stockQuantity = 20,
            price = 5.0,
            expiryDate = now + 90L * 86400000L,
            status = BatchStatus.ACTIVE,
            branchId = branchA,
            originatingUserUid = testUserUid,
            globalId = "GLOBAL-BATCH-803",
            version = 1L
        )
        dao.insertInventoryBatch(batch)

        val task = OperationTask(
            id = 903,
            title = "Stock Verification: Paracetamol",
            description = "Verify and reconcile stock",
            urgency = "High",
            category = "Inventory",
            branchId = branchA,
            originatingUserUid = testUserUid,
            inventoryItemId = 503,
            inventoryBatchId = 803,
            inventoryBatchGlobalId = "GLOBAL-BATCH-803",
            taskType = "INVENTORY_AUDIT"
        )
        dao.insertOperationTask(task)

        val mutatedBatch = batch.copy(stockQuantity = 25)
        val updatedItem = item.copy(stockQuantity = 25)
        val refId = "MANUAL_AUDIT_903"
        val ledger = InventoryLedgerEntry(
            inventoryItemId = 503,
            itemName = item.name,
            batchNumber = batch.batchNumber,
            transactionType = "RECONCILIATION_GAIN",
            debitAccount = "BRANCH:$branchA",
            creditAccount = "SYSTEM:Gain",
            quantity = 5,
            unitPrice = item.price,
            totalValue = 25.0,
            referenceId = refId,
            actorName = "Pharmacist",
            timestamp = now,
            branchId = branchA
        )
        val invOutbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "INVENTORY",
            entityId = "503",
            operationType = "UPSERT",
            payloadJson = "{\"id\":503,\"stockQuantity\":25}",
            originatingUserUid = testUserUid,
            clientTransactionId = refId
        )
        val completedTask = task.copy(isCompleted = true, verifiedAt = now, verifiedBy = "Pharmacist")
        val taskOutbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "TASK",
            entityId = "903",
            operationType = "UPSERT",
            payloadJson = "{\"id\":903,\"isCompleted\":true}",
            originatingUserUid = testUserUid,
            clientTransactionId = "${refId}_TASK"
        )

        // Execute atomic transaction with all 5 entities
        dao.executeInventoryBatchMutationTransaction(
            updatedItem = updatedItem,
            updatedBatches = listOf(mutatedBatch),
            ledgerEntry = ledger,
            outboxRecord = invOutbox,
            taskToUpdate = completedTask,
            taskOutboxRecord = taskOutbox
        )

        // Verify that all 5 entities are committed
        val checkItem = dao.getInventoryItemById(503)
        assertEquals(25, checkItem?.stockQuantity)

        val checkBatch = dao.getBatchByIdAndBranchDirect(803, branchA)
        assertEquals(25, checkBatch?.stockQuantity)

        val checkLedger = dao.getLedgerEntriesByReferenceId(refId)
        assertEquals(1, checkLedger.size)

        val checkTask = dao.getOperationTaskById(903)
        assertTrue(checkTask!!.isCompleted)

        val outboxList = dao.getPendingOutboxRecords(0L)
        assertTrue(outboxList.any { it.entityType == "INVENTORY" && it.clientTransactionId == refId })
        assertTrue(outboxList.any { it.entityType == "TASK" && it.clientTransactionId == "${refId}_TASK" })

        // Retrying the transaction with the same referenceId must NOT create duplicate ledgers or re-apply mutations
        dao.executeInventoryBatchMutationTransaction(
            updatedItem = updatedItem,
            updatedBatches = listOf(mutatedBatch),
            ledgerEntry = ledger,
            outboxRecord = invOutbox,
            taskToUpdate = completedTask,
            taskOutboxRecord = taskOutbox
        )
        val checkLedger2 = dao.getLedgerEntriesByReferenceId(refId)
        assertEquals("Duplicate ledger must not be created on retry", 1, checkLedger2.size)
    }

    @Test
    fun testVerifiablyCompleteOperationTask_idempotentOnCompletedTask() = runBlocking {
        val dao = database.pharmacyDao()
        val now = System.currentTimeMillis()

        val item = InventoryItem(
            id = 504,
            name = "Omeprazole 20mg",
            dosage = "20mg",
            stockQuantity = 30,
            minRequiredStock = 5,
            price = 8.0,
            category = "Gastrointestinal",
            branchId = branchA,
            originatingUserUid = testUserUid,
            lastUpdated = now
        )
        dao.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 804,
            inventoryItemId = 504,
            batchNumber = "BATCH-OMP-01",
            stockQuantity = 30,
            price = 8.0,
            expiryDate = now + 90L * 86400000L,
            status = BatchStatus.ACTIVE,
            branchId = branchA,
            originatingUserUid = testUserUid,
            globalId = "GLOBAL-BATCH-804",
            version = 1L
        )
        dao.insertInventoryBatch(batch)

        val task = OperationTask(
            id = 904,
            title = "Reconcile Omeprazole",
            description = "Audit task",
            urgency = "Normal",
            category = "Inventory",
            branchId = branchA,
            originatingUserUid = testUserUid,
            inventoryItemId = 504,
            inventoryBatchId = 804,
            inventoryBatchGlobalId = "GLOBAL-BATCH-804",
            taskType = "CYCLE_COUNT"
        )
        dao.insertOperationTask(task)

        var completedResult1: Boolean? = null
        viewModel.verifiablyCompleteOperationTask(
            task = task,
            notes = "Physical count matches",
            channel = "INSPECTION",
            patientName = "Staff Audit",
            countedQuantity = 30
        ) { success, _ ->
            completedResult1 = success
        }
        for (i in 0 until 50) {
            ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            if (completedResult1 != null) break
        }
        ShadowLooper.idleMainLooper()
        assertTrue("First task completion should succeed", completedResult1 == true)

        val completedTask = dao.getOperationTaskById(904)
        assertTrue(completedTask!!.isCompleted)

        // Calling completion again on already-completed task
        var completedResult2: Boolean? = null
        viewModel.verifiablyCompleteOperationTask(
            task = completedTask,
            notes = "Duplicate completion attempt",
            channel = "INSPECTION",
            patientName = "Staff Audit",
            countedQuantity = 30
        ) { success, _ ->
            completedResult2 = success
        }
        for (i in 0 until 50) {
            ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            if (completedResult2 != null) break
        }
        ShadowLooper.idleMainLooper()
        assertTrue("Second task completion must succeed idempotently without error", completedResult2 == true)
    }

    @Test
    fun testBranchIsolation_failClosedOnCrossBranchOperations() = runBlocking {
        val dao = database.pharmacyDao()
        val now = System.currentTimeMillis()

        // Item in branchB
        val item = InventoryItem(
            id = 505,
            name = "Ciprofloxacin 500mg",
            dosage = "500mg",
            stockQuantity = 40,
            minRequiredStock = 5,
            price = 12.0,
            category = "Antibiotics",
            branchId = branchB,
            originatingUserUid = testUserUid,
            lastUpdated = now
        )
        dao.insertInventoryItem(item)

        // Task in branchA trying to touch item in branchB
        val crossBranchTask = OperationTask(
            id = 905,
            title = "Cross-branch breach task",
            description = "Invalid attempt",
            urgency = "High",
            category = "Inventory",
            branchId = branchA,
            originatingUserUid = testUserUid,
            inventoryItemId = 505,
            taskType = "CYCLE_COUNT"
        )
        dao.insertOperationTask(crossBranchTask)

        val reconResult = viewModel.executeTaskInventoryReconciliation(crossBranchTask, countedQuantity = 40)
        assertFalse("Cross-branch reconciliation must fail closed", reconResult.isSuccess)
        assertTrue("Error message must explain branch lineage breach", reconResult.errorMessage?.contains("Branch lineage breach") == true)

        // Attempting quarantine with mismatched branch must fail closed
        var thrown = false
        try {
            dao.executeQuarantineTaskAuthoritativeTransaction(
                taskId = 905,
                targetItemId = 505,
                branchId = branchB, // Requesting branchB when task is in branchA
                actorName = "Pharmacist",
                actorUid = testUserUid,
                targetBatchId = null,
                targetBatchGlobalId = null
            )
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("Cross-branch quarantine must throw IllegalArgumentException and fail closed", thrown)
    }

    @Test
    fun testConcurrentQuarantine_producesExactlyOneInventoryDeltaLedgerAndOutbox() = runBlocking {
        val dao = database.pharmacyDao()
        val now = System.currentTimeMillis()

        val item = InventoryItem(
            id = 510,
            name = "Quarantine Concurrent Test Item",
            dosage = "10mg",
            stockQuantity = 50,
            minRequiredStock = 5,
            price = 20.0,
            category = "Analgesic",
            branchId = branchA,
            originatingUserUid = testUserUid,
            lastUpdated = now
        )
        dao.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 810,
            inventoryItemId = 510,
            batchNumber = "BATCH-CONC-810",
            expiryDate = now + 90L * 86400000L,
            stockQuantity = 50,
            price = 20.0,
            branchId = branchA,
            status = BatchStatus.ACTIVE,
            globalId = "GLOBAL-BATCH-CONC-810",
            originatingUserUid = testUserUid,
            version = 1L
        )
        dao.insertInventoryBatch(batch)

        val task = OperationTask(
            id = 910,
            title = "Quarantine Batch BATCH-CONC-810",
            description = "High priority quarantine",
            urgency = "High",
            category = "Inventory",
            branchId = branchA,
            originatingUserUid = testUserUid,
            inventoryItemId = 510,
            inventoryBatchId = 810,
            inventoryBatchGlobalId = "GLOBAL-BATCH-CONC-810",
            taskType = "QUARANTINE"
        )
        dao.insertOperationTask(task)

        // Launch two simultaneous calls concurrently on Dispatchers.IO
        val results = coroutineScope {
            val call1 = async(Dispatchers.IO) {
                dao.executeQuarantineTaskAuthoritativeTransaction(
                    taskId = 910,
                    targetItemId = 510,
                    branchId = branchA,
                    actorName = "Pharmacist 1",
                    actorUid = testUserUid,
                    targetBatchId = 810,
                    targetBatchGlobalId = "GLOBAL-BATCH-CONC-810"
                )
            }
            val call2 = async(Dispatchers.IO) {
                dao.executeQuarantineTaskAuthoritativeTransaction(
                    taskId = 910,
                    targetItemId = 510,
                    branchId = branchA,
                    actorName = "Pharmacist 2",
                    actorUid = testUserUid,
                    targetBatchId = 810,
                    targetBatchGlobalId = "GLOBAL-BATCH-CONC-810"
                )
            }
            Pair(call1.await(), call2.await())
        }

        assertTrue("First concurrent call must succeed", results.first)
        assertTrue("Second concurrent call must succeed idempotently", results.second)

        // Verify EXACTLY ONE inventory delta (stock should be 0, not negative)
        val updatedItem = dao.getInventoryItemById(510)
        assertEquals("Parent item stock must be 0 after quarantine", 0, updatedItem?.stockQuantity)

        val updatedBatch = dao.getBatchByIdAndBranchDirect(810, branchA)
        assertEquals(BatchStatus.QUARANTINED, updatedBatch?.status)

        // Verify EXACTLY ONE ledger entry
        val ledgers = dao.getLedgerEntriesByReferenceId("QUARANTINE_TASK_910")
        assertEquals("Must produce EXACTLY ONE ledger entry under concurrency", 1, ledgers.size)

        // Verify EXACTLY ONE logical outbox effect for inventory
        val outboxList = dao.getPendingOutboxRecords(0L)
        val invOutboxList = outboxList.filter { it.entityType == "INVENTORY" && it.clientTransactionId == "QUARANTINE_TASK_910" }
        assertEquals("Must produce EXACTLY ONE inventory outbox effect under concurrency", 1, invOutboxList.size)
        val taskOutboxList = outboxList.filter { it.entityType == "TASK" && it.clientTransactionId == "QUARANTINE_TASK_910_TASK" }
        assertEquals("Must produce EXACTLY ONE task outbox effect under concurrency", 1, taskOutboxList.size)
    }

    @Test
    fun testConcurrentReconciliation_producesExactlyOneInventoryDeltaLedgerAndOutbox() = runBlocking {
        val dao = database.pharmacyDao()
        val now = System.currentTimeMillis()

        val item = InventoryItem(
            id = 511,
            name = "Recon Concurrent Test Item",
            dosage = "500mg",
            stockQuantity = 50,
            minRequiredStock = 5,
            price = 15.0,
            category = "Analgesic",
            branchId = branchA,
            originatingUserUid = testUserUid,
            lastUpdated = now
        )
        dao.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 811,
            inventoryItemId = 511,
            batchNumber = "BATCH-CONC-811",
            expiryDate = now + 90L * 86400000L,
            stockQuantity = 50,
            price = 15.0,
            branchId = branchA,
            status = BatchStatus.ACTIVE,
            globalId = "GLOBAL-BATCH-CONC-811",
            originatingUserUid = testUserUid,
            version = 1L
        )
        dao.insertInventoryBatch(batch)

        val task = OperationTask(
            id = 911,
            title = "Cycle Count Item 511",
            description = "Physical audit",
            urgency = "Medium",
            category = "Inventory",
            branchId = branchA,
            originatingUserUid = testUserUid,
            inventoryItemId = 511,
            inventoryBatchId = 811,
            inventoryBatchGlobalId = "GLOBAL-BATCH-CONC-811",
            taskType = "CYCLE_COUNT"
        )
        dao.insertOperationTask(task)

        val completedTask = task.copy(isCompleted = true, verifiedAt = now, verifiedBy = "Pharmacist")

        // Launch two simultaneous calls concurrently on Dispatchers.IO
        val results = coroutineScope {
            val call1 = async(Dispatchers.IO) {
                viewModel.executeTaskInventoryReconciliation(task, countedQuantity = 45, taskToUpdate = completedTask)
            }
            val call2 = async(Dispatchers.IO) {
                viewModel.executeTaskInventoryReconciliation(task, countedQuantity = 45, taskToUpdate = completedTask)
            }
            Pair(call1.await(), call2.await())
        }

        assertTrue("First concurrent reconciliation call must succeed", results.first.isSuccess)
        assertTrue("Second concurrent reconciliation call must succeed", results.second.isSuccess)

        // Verify stock is 45: reduced by 5 EXACTLY ONCE, not twice to 40
        val updatedItem = dao.getInventoryItemById(511)
        assertEquals("Parent item stock must be 45, reduced exactly once", 45, updatedItem?.stockQuantity)

        val updatedBatch = dao.getBatchByIdAndBranchDirect(811, branchA)
        assertEquals("Batch stock must be 45, reduced exactly once", 45, updatedBatch?.stockQuantity)

        // Verify EXACTLY ONE ledger entry
        val refId = "TASK_RECON_911_511"
        val ledgers = dao.getLedgerEntriesByReferenceId(refId)
        assertEquals("Must produce EXACTLY ONE ledger entry under concurrency", 1, ledgers.size)

        // Verify EXACTLY ONE logical outbox effect for INVENTORY and INVENTORY_BATCH under multi-record outbox architecture
        val outboxList = dao.getPendingOutboxRecords(0L)
        val reconInvOutboxList = outboxList.filter { it.entityType == "INVENTORY" && it.clientTransactionId == refId }
        assertEquals("Must produce EXACTLY ONE inventory outbox effect under concurrency", 1, reconInvOutboxList.size)
        val invRecord = reconInvOutboxList.first()
        assertEquals("Inventory outbox must have correct branchId", branchA, invRecord.branchId)
        assertEquals("Inventory outbox must have correct originatingUserUid", testUserUid, invRecord.originatingUserUid)
        val invPayload = org.json.JSONObject(invRecord.payloadJson)
        assertEquals("Inventory outbox payload must reflect decremented stockQuantity", 45, invPayload.getInt("stockQuantity"))

        val reconBatchOutboxList = outboxList.filter { it.entityType == "INVENTORY_BATCH" && it.clientTransactionId == refId }
        assertEquals("Must produce EXACTLY ONE batch outbox effect under concurrency", 1, reconBatchOutboxList.size)
        val batchRecord = reconBatchOutboxList.first()
        assertEquals("Batch outbox must have correct branchId", branchA, batchRecord.branchId)
        assertEquals("Batch outbox must target canonical batch globalId", "GLOBAL-BATCH-CONC-811", batchRecord.entityId)
        val batchPayload = org.json.JSONObject(batchRecord.payloadJson)
        assertEquals("Batch outbox payload must reflect decremented stockQuantity", 45, batchPayload.getInt("stockQuantity"))
        assertEquals("Batch outbox payload must reflect incremented version", 2L, batchPayload.getLong("version"))
    }

    @Test
    fun testLegacyPartialIndexes_areNotRequiredForIdempotency() = runBlocking {
        val dao = database.pharmacyDao()

        // 1. Multiple blank referenceIds are allowed
        val blankLedger1 = InventoryLedgerEntry(
            itemName = "Item 1",
            transactionType = "ADJUSTMENT",
            debitAccount = "A",
            creditAccount = "B",
            quantity = 1,
            referenceId = "",
            branchId = branchA
        )
        val blankLedger2 = InventoryLedgerEntry(
            itemName = "Item 2",
            transactionType = "ADJUSTMENT",
            debitAccount = "A",
            creditAccount = "B",
            quantity = 2,
            referenceId = "",
            branchId = branchA
        )
        val id1 = dao.insertInventoryLedgerEntry(blankLedger1)
        val id2 = dao.insertInventoryLedgerEntry(blankLedger2)
        assertTrue("Multiple blank referenceId entries must be allowed", id1 > 0 && id2 > 0)

        // 2. Nonblank referenceId is intentionally not enforced by a legacy
        // partial index anymore. Idempotency is handled by transaction/reference
        // checks in the authoritative mutation paths.
        val uniqueRef = "TEST_UNIQUE_REF_001"
        val ledgerWithRef1 = blankLedger1.copy(referenceId = uniqueRef)
        val ledgerWithRef2 = blankLedger2.copy(referenceId = uniqueRef)
        val refId1 = dao.insertInventoryLedgerEntry(ledgerWithRef1)
        val refId2 = dao.insertInventoryLedgerEntry(ledgerWithRef2)
        assertTrue("First insert of nonblank referenceId must succeed", refId1 > 0)
        assertTrue(
            "Duplicate referenceId may be stored because legacy partial uniqueness indexes were intentionally removed",
            refId2 > 0
        )

        // 3. Multiple blank clientTransactionIds are allowed in outbox
        val blankOutbox1 = SyncOutboxRecord(
            branchId = branchA,
            entityType = "TASK",
            entityId = "1001",
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = ""
        )
        val blankOutbox2 = SyncOutboxRecord(
            branchId = branchA,
            entityType = "TASK",
            entityId = "1002",
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = ""
        )
        val outId1 = dao.insertOutboxRecord(blankOutbox1)
        val outId2 = dao.insertOutboxRecord(blankOutbox2)
        assertTrue("Multiple blank clientTransactionId outbox records must be allowed", outId1 > 0 && outId2 > 0)

        // 4. Nonblank clientTransactionId is also not enforced by a legacy
        // partial index anymore. Durable outbox idempotency is enforced by the
        // application/transaction layer where the semantic identity is known.
        val uniqueTxId = "TEST_UNIQUE_TX_001"
        val outboxWithTx1 = blankOutbox1.copy(clientTransactionId = uniqueTxId)
        val outboxWithTx2 = blankOutbox2.copy(clientTransactionId = uniqueTxId)
        val txId1 = dao.insertOutboxRecord(outboxWithTx1)
        val txId2 = dao.insertOutboxRecord(outboxWithTx2)
        assertTrue("First insert of nonblank clientTransactionId must succeed", txId1 > 0)
        assertTrue(
            "Duplicate clientTransactionId may be stored because the legacy partial uniqueness index is intentionally absent",
            txId2 > 0
        )
    }

    @Test
    fun testActionableOutboxFlow_excludesSyncedRecords_andSeparatesFailedFromWaiting() = runBlocking {
        val dao = database.pharmacyDao()

        val syncedRecords = (1..3).map { index ->
            SyncOutboxRecord(
                branchId = branchA,
                entityType = "TASK",
                entityId = "SYNCED_$index",
                operationType = "UPSERT",
                payloadJson = "{}",
                status = "SYNCED",
                clientTransactionId = "SYNCED_TX_$index"
            )
        }
        val pendingRecords = (1..2).map { index ->
            SyncOutboxRecord(
                branchId = branchA,
                entityType = "TASK",
                entityId = "PENDING_$index",
                operationType = "UPSERT",
                payloadJson = "{}",
                status = "PENDING",
                clientTransactionId = "PENDING_TX_$index"
            )
        }
        val failedRecord = SyncOutboxRecord(
            branchId = branchA,
            entityType = "TASK",
            entityId = "FAILED_1",
            operationType = "UPSERT",
            payloadJson = "{}",
            status = "FAILED",
            errorMessage = "Permission denied",
            clientTransactionId = "FAILED_TX_1"
        )

        (syncedRecords + pendingRecords + failedRecord).forEach { dao.insertOutboxRecord(it) }

        val actionable = dao.getActionableOutboxRecordsForBranch(branchA).first()

        assertEquals("SYNCED audit records must never appear as actionable sync work", 3, syncedRecords.size)
        assertEquals("Only pending/in-progress/failed/blocked records should be returned", 3, actionable.size)
        assertEquals(2, actionable.count { it.status == "PENDING" || it.status == "IN_PROGRESS" })
        assertEquals(1, actionable.count { it.status == "FAILED" || it.status == "BLOCKED" })
        assertTrue(actionable.none { it.status == "SYNCED" })
    }
}
