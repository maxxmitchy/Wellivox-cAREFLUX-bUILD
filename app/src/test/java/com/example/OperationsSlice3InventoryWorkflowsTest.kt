package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.BatchStatus
import com.example.data.InventoryBatch
import com.example.data.InventoryItem
import com.example.data.OperationTask
import com.example.data.PharmacyDatabase
import com.example.ui.PharmacyViewModel
import com.example.ui.components.operations.isInventoryWorkflowTask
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
@Config(sdk = [33])
class OperationsSlice3InventoryWorkflowsTest {

    private lateinit var database: PharmacyDatabase
    private lateinit var viewModel: PharmacyViewModel
    private lateinit var application: Application

    private val branchA = "BRANCH_LAGOS_01"
    private val branchB = "BRANCH_ABUJA_02"
    private val testUserUid = "USER_PHARMACIST_01"

    @Before
    fun setup() {
        application = ApplicationProvider.getApplicationContext()
        val prefs = application.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
        prefs.edit()
            .putString("cached_branch_id", branchA)
            .putString("cached_uid", testUserUid)
            .putString("current_pharmacist_branch_id", branchA)
            .putString("current_pharmacist_name", "Dr. Test Pharmacist")
            .commit()

        database = PharmacyDatabase.getDatabase(application)
        runBlocking {
            val dao = database.pharmacyDao()
            dao.getAllOperationTasks().first().forEach { dao.deleteOperationTask(it) }
            dao.getAllInventoryItems().first().forEach { dao.deleteInventoryItem(it) }
            dao.clearInventoryBatches()
            dao.clearInventoryLedgerEntries()
        }
        viewModel = PharmacyViewModel(application)
    }

    @After
    fun tearDown() {
        runBlocking {
            val dao = database.pharmacyDao()
            dao.getAllOperationTasks().first().forEach { dao.deleteOperationTask(it) }
            dao.getAllInventoryItems().first().forEach { dao.deleteInventoryItem(it) }
            dao.clearInventoryBatches()
            dao.clearInventoryLedgerEntries()
        }
    }

    @Test
    fun testIsInventoryWorkflowTask_detectsInventoryLinkage() {
        val invTask = OperationTask(
            id = 101,
            title = "Cycle Count: Paracetamol 500mg",
            description = "Audit shelf inventory",
            urgency = "High",
            category = "Inventory",
            branchId = branchA,
            inventoryItemId = 12,
            taskType = "CYCLE_COUNT"
        )
        assertTrue(invTask.isInventoryWorkflowTask)

        val genTask = OperationTask(
            id = 102,
            title = "Clean refrigerator",
            description = "Weekly cleaning",
            urgency = "Low",
            category = "General",
            branchId = branchA,
            inventoryItemId = null,
            taskType = "GENERAL"
        )
        assertFalse(genTask.isInventoryWorkflowTask)
    }

    @Test
    fun testReconciliation_gainUpdatesStockBatchLedgerAndOutbox() = runBlocking {
        val dao = database.pharmacyDao()

        // 1. Setup item and batch in branchA
        val item = InventoryItem(
            id = 1,
            name = "Amoxicillin 500mg",
            dosage = "500mg",
            stockQuantity = 20,
            minRequiredStock = 5,
            category = "Antibiotics",
            price = 15.0,
            branchId = branchA,
            originatingUserUid = testUserUid,
            batchNumber = "BATCH-AMX-01"
        )
        dao.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 10,
            globalId = "BATCH_GLOBAL_10",
            inventoryItemId = 1,
            batchNumber = "BATCH-AMX-01",
            stockQuantity = 20,
            expiryDate = System.currentTimeMillis() + 90L * 86400000L,
            branchId = branchA,
            status = BatchStatus.ACTIVE
        )
        dao.insertInventoryBatch(batch)

        // 2. Setup task linked to this item and batch
        val task = OperationTask(
            id = 50,
            title = "Audit Amoxicillin [Item #1]",
            description = "Perform cycle count",
            urgency = "Medium",
            category = "Audits",
            branchId = branchA,
            inventoryItemId = 1,
            inventoryBatchId = 10,
            inventoryBatchGlobalId = "BATCH_GLOBAL_10",
            taskType = "CYCLE_COUNT"
        )
        dao.insertOperationTask(task)

        // 3. Execute authoritative reconciliation: physical count is 25 (Gain of 5)
        val result = viewModel.executeTaskInventoryReconciliation(task, countedQuantity = 25)
        assertTrue("Reconciliation should succeed", result.isSuccess)

        // 4. Verify Inventory Item updated
        val updatedItem = dao.getInventoryItemById(1)
        assertNotNull(updatedItem)
        assertEquals(25, updatedItem!!.stockQuantity)
        assertTrue(updatedItem.lastReconciledAt > 0)

        // 5. Verify Batch updated
        val updatedBatch = dao.getBatchById(10)
        assertNotNull(updatedBatch)
        assertEquals(25, updatedBatch!!.stockQuantity)

        // 6. Verify Ledger entry created
        val ledgers = dao.getAllInventoryLedgerEntries().first()
        val reconLedger = ledgers.find { it.inventoryItemId == 1 }
        assertNotNull(reconLedger)
        assertEquals("RECONCILIATION_GAIN", reconLedger!!.transactionType)
        assertEquals(5, reconLedger.quantity)

        // 7. Verify Sync Outbox record created for INVENTORY
        val outboxRecords = dao.getOutboxRecordsForBranch(branchA).first()
        val invOutbox = outboxRecords.find { it.entityType == "INVENTORY" && it.entityId == "1" }
        assertNotNull(invOutbox)
        assertEquals(branchA, invOutbox!!.branchId)
    }

    @Test
    fun testReconciliation_lossUpdatesStockBatchAndLedger() = runBlocking {
        val dao = database.pharmacyDao()

        val item = InventoryItem(
            id = 2,
            name = "Ciprofloxacin 500mg",
            dosage = "500mg",
            stockQuantity = 50,
            minRequiredStock = 10,
            category = "Antibiotics",
            price = 20.0,
            branchId = branchA,
            originatingUserUid = testUserUid,
            batchNumber = "BATCH-CIP-02"
        )
        dao.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 20,
            globalId = "BATCH_GLOBAL_20",
            inventoryItemId = 2,
            batchNumber = "BATCH-CIP-02",
            stockQuantity = 50,
            expiryDate = System.currentTimeMillis() + 180L * 86400000L,
            branchId = branchA,
            status = BatchStatus.ACTIVE
        )
        dao.insertInventoryBatch(batch)

        val task = OperationTask(
            id = 51,
            title = "Audit Ciprofloxacin [Item #2]",
            description = "Perform cycle count",
            urgency = "Medium",
            category = "Audits",
            branchId = branchA,
            inventoryItemId = 2,
            inventoryBatchId = 20,
            inventoryBatchGlobalId = "BATCH_GLOBAL_20",
            taskType = "CYCLE_COUNT"
        )
        dao.insertOperationTask(task)

        // Counted 42 (Loss of 8)
        val result = viewModel.executeTaskInventoryReconciliation(task, countedQuantity = 42)
        assertTrue(result.isSuccess)

        val updatedItem = dao.getInventoryItemById(2)
        assertEquals(42, updatedItem!!.stockQuantity)

        val updatedBatch = dao.getBatchById(20)
        assertEquals(42, updatedBatch!!.stockQuantity)

        val ledgers = dao.getAllInventoryLedgerEntries().first()
        val reconLedger = ledgers.find { it.inventoryItemId == 2 }
        assertNotNull(reconLedger)
        assertEquals("RECONCILIATION_LOSS", reconLedger!!.transactionType)
        assertEquals(8, reconLedger.quantity)
    }

    @Test
    fun testReconciliation_failsClosedOnBranchMismatch() = runBlocking {
        val dao = database.pharmacyDao()

        // Item in branchB
        val item = InventoryItem(
            id = 3,
            name = "Metformin 500mg",
            dosage = "500mg",
            stockQuantity = 100,
            minRequiredStock = 20,
            category = "Antidiabetic",
            price = 10.0,
            branchId = branchB,
            originatingUserUid = testUserUid
        )
        dao.insertInventoryItem(item)

        // Task claiming to be in branchA
        val task = OperationTask(
            id = 52,
            title = "Mismatched Task",
            description = "Cross-branch attempt",
            urgency = "High",
            category = "Audits",
            branchId = branchA,
            inventoryItemId = 3,
            taskType = "CYCLE_COUNT"
        )
        dao.insertOperationTask(task)

        val result = viewModel.executeTaskInventoryReconciliation(task, countedQuantity = 80)
        assertFalse("Cross-branch reconciliation MUST fail closed", result.isSuccess)

        // Item stock remains untouched
        val untouchedItem = dao.getInventoryItemById(3)
        assertEquals(100, untouchedItem!!.stockQuantity)
    }

    @Test
    fun testReconciliation_failsClosedOnNegativeCount() = runBlocking {
        val dao = database.pharmacyDao()

        val item = InventoryItem(
            id = 4,
            name = "Ibuprofen 400mg",
            dosage = "400mg",
            stockQuantity = 30,
            minRequiredStock = 10,
            category = "Analgesic",
            price = 8.0,
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        dao.insertInventoryItem(item)

        val task = OperationTask(
            id = 53,
            title = "Audit Ibuprofen",
            description = "Count stock",
            urgency = "Medium",
            category = "Audits",
            branchId = branchA,
            inventoryItemId = 4,
            taskType = "CYCLE_COUNT"
        )
        dao.insertOperationTask(task)

        val result = viewModel.executeTaskInventoryReconciliation(task, countedQuantity = -5)
        assertFalse("Negative counted stock MUST fail closed", result.isSuccess)
    }

    @Test
    fun testExecuteQuarantineTask_authoritativeTransaction() = runBlocking {
        val dao = database.pharmacyDao()

        val item = InventoryItem(
            id = 5,
            name = "Expired Syrup 100ml",
            dosage = "100ml",
            stockQuantity = 15,
            minRequiredStock = 5,
            category = "Syrup",
            price = 12.0,
            branchId = branchA,
            originatingUserUid = testUserUid,
            batchNumber = "BATCH-EXP-05"
        )
        dao.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 55,
            globalId = "BATCH_EXP_55",
            inventoryItemId = 5,
            batchNumber = "BATCH-EXP-05",
            stockQuantity = 15,
            expiryDate = System.currentTimeMillis() - 86400000L, // Expired yesterday
            branchId = branchA,
            status = BatchStatus.ACTIVE
        )
        dao.insertInventoryBatch(batch)

        val task = OperationTask(
            id = 54,
            title = "Expiry Shelf Audit: Expired Syrup",
            description = "Expired batch found on shelf",
            urgency = "High",
            category = "Revenue & Retention",
            branchId = branchA,
            originatingUserUid = testUserUid,
            inventoryItemId = 5,
            inventoryBatchId = 55,
            inventoryBatchGlobalId = "BATCH_EXP_55",
            taskType = "EXPIRY_AUDIT"
        )
        dao.insertOperationTask(task)

        // Execute authoritative quarantine
        val success = dao.executeQuarantineTaskAuthoritativeTransaction(
            taskId = 54,
            targetItemId = 5,
            branchId = branchA,
            actorName = "Dr. Test Pharmacist",
            actorUid = testUserUid,
            targetBatchId = 55,
            targetBatchGlobalId = "BATCH_EXP_55",
            verificationNotes = "Quarantined physical expired batch",
            verificationChannel = "OPERATIONS_DISPOSITION"
        )
        assertTrue("Quarantine transaction must succeed", success)

        // Batch should now be QUARANTINED
        val updatedBatch = dao.getBatchById(55)
        assertNotNull(updatedBatch)
        assertEquals(BatchStatus.QUARANTINED, updatedBatch!!.status)

        // Active item stock should be decremented by quarantined batch stock (15 - 15 = 0)
        val updatedItem = dao.getInventoryItemById(5)
        assertNotNull(updatedItem)
        assertEquals(0, updatedItem!!.stockQuantity)

        // Ledger entry for QUARANTINE should exist
        val ledgers = dao.getAllInventoryLedgerEntries().first()
        val qLedger = ledgers.find { it.inventoryItemId == 5 && it.transactionType == "QUARANTINE" }
        assertNotNull(qLedger)
        assertEquals(15, qLedger!!.quantity)

        // Task should be marked completed and verified
        val updatedTask = dao.getOperationTaskById(54)
        assertNotNull(updatedTask)
        assertTrue(updatedTask!!.isCompleted)
        assertEquals("Dr. Test Pharmacist", updatedTask.verifiedBy)
    }

    @Test
    fun testToggleOperationTask_blocksUnverifiedInventoryLinkedTask() = runBlocking {
        val dao = database.pharmacyDao()

        val task = OperationTask(
            id = 60,
            title = "Audit Paracetamol",
            description = "Cycle count",
            urgency = "High",
            category = "Audits",
            branchId = branchA,
            inventoryItemId = 1,
            taskType = "CYCLE_COUNT",
            isCompleted = false
        )
        dao.insertOperationTask(task)

        // Attempting to toggle complete without verification notes
        viewModel.toggleOperationTask(task)

        // Should NOT be completed
        val unchanged = dao.getOperationTaskById(60)
        assertNotNull(unchanged)
        assertFalse("Unverified inventory task cannot be completed via toggle", unchanged!!.isCompleted)
    }
}
