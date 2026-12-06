package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.BatchStatus
import com.example.data.User
import com.example.data.UserBranchAccess
import com.example.data.InventoryBatch
import com.example.data.InventoryItem
import com.example.data.OperationTask
import com.example.data.PharmacyDatabase
import com.example.ui.PharmacyViewModel
import com.example.ui.components.operations.isInventoryWorkflowTask
import com.example.ui.components.operations.requiresApproval
import com.example.ui.components.operations.requiresVerification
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
class OperationsSlice3InventoryWorkflowsTest {

    private lateinit var database: PharmacyDatabase
    private lateinit var viewModel: PharmacyViewModel
    private lateinit var viewModelStore: androidx.lifecycle.ViewModelStore
    private lateinit var application: Application
    private var previousAppSettings: Map<String, *> = emptyMap<String, Any?>()
    private lateinit var dao: com.example.data.PharmacyDao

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
        dao = database.pharmacyDao()
        runBlocking {
            val localUserId = dao.insertUser(
                User(
                    globalId = testUserUid,
                    fullName = "Dr. Test Pharmacist",
                    phoneNumber = "08000000000",
                    role = "PHARMACIST",
                    isActive = true
                )
            ).toInt()
            dao.insertUserBranchAccess(
                UserBranchAccess(
                    userId = localUserId,
                    branchId = branchA,
                    isPrimary = true
                )
            )
        }
        viewModelStore = androidx.lifecycle.ViewModelStore()
        viewModel = androidx.lifecycle.ViewModelProvider(
            viewModelStore,
            PharmacyViewModel.Factory(application)
        )[PharmacyViewModel::class.java]
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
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
            globalId = "ITEM_GLOBAL_1",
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
            inventoryItemGlobalId = "ITEM_GLOBAL_1",
            originatingUserUid = testUserUid,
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
        val invOutbox = outboxRecords.find { it.entityType == "INVENTORY" && it.entityId == "ITEM_GLOBAL_1" }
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

    @Test
    fun testAddOperationTask_crossBranchBatch_failsClosed() = runBlocking {
        val dao = database.pharmacyDao()

        // Setup Item in branchA
        val itemA = InventoryItem(
            id = 70,
            name = "Branch A Item",
            dosage = "500mg",
            stockQuantity = 20,
            minRequiredStock = 5,
            category = "Tablet",
            price = 10.0,
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        dao.insertInventoryItem(itemA)

        // Setup Batch belonging to branchB
        val batchB = InventoryBatch(
            id = 701,
            globalId = "BATCH_B_701",
            inventoryItemId = 70,
            batchNumber = "BATCH-B-701",
            stockQuantity = 20,
            expiryDate = System.currentTimeMillis() + 864000000L,
            branchId = branchB, // Different branch!
            status = BatchStatus.ACTIVE
        )
        dao.insertInventoryBatch(batchB)

        // Attempt to create task linked to branchB's batch in branchA
        viewModel.addOperationTask(
            title = "Cross-Branch Task",
            description = "Attempting to link branchB batch",
            urgency = "High",
            category = "Audits",
            inventoryItemId = 70,
            taskType = "EXPIRY_AUDIT",
            inventoryBatchId = 701
        )
        kotlinx.coroutines.delay(100)

        val branchATasks = dao.getAllOperationTasks().first().filter { it.branchId == branchA }
        assertTrue("Task with cross-branch batch must fail closed and not be created", branchATasks.none { it.title == "Cross-Branch Task" })

        // Also test batch with blank branchId
        val batchBlank = InventoryBatch(
            id = 702,
            globalId = "BATCH_BLANK_702",
            inventoryItemId = 70,
            batchNumber = "BATCH-BLANK-702",
            stockQuantity = 20,
            expiryDate = System.currentTimeMillis() + 864000000L,
            branchId = "", // Blank branchId!
            status = BatchStatus.ACTIVE
        )
        dao.insertInventoryBatch(batchBlank)

        viewModel.addOperationTask(
            title = "Blank-Branch Task",
            description = "Attempting to link blank-branch batch",
            urgency = "High",
            category = "Audits",
            inventoryItemId = 70,
            taskType = "EXPIRY_AUDIT",
            inventoryBatchId = 702
        )
        kotlinx.coroutines.delay(100)

        val branchATasksAfter = dao.getAllOperationTasks().first().filter { it.branchId == branchA }
        assertTrue("Task with blank branchId batch must fail closed and not be created", branchATasksAfter.none { it.title == "Blank-Branch Task" })
    }

    @Test
    fun testIsInventoryWorkflowTask_coversAllSupportedTypes() {
        val supportedTypes = listOf(
            "EXPIRY_AUDIT",
            "CYCLE_COUNT",
            "LOW_STOCK_VERIFICATION",
            "INVENTORY_RECONCILE",
            "QUARANTINE_ACTION"
        )
        for (type in supportedTypes) {
            val task = OperationTask(
                id = 80,
                title = "Task $type",
                description = "Testing type",
                urgency = "Medium",
                category = "General",
                branchId = branchA,
                inventoryItemId = 5,
                taskType = type
            )
            assertTrue("Task type $type must be classified as inventory workflow", task.isInventoryWorkflowTask)
            assertTrue("Task type $type must require verification", task.requiresVerification)
        }

        // Test category fallback
        val auditCategoryTask = OperationTask(
            id = 81,
            title = "Audit Category Task",
            description = "Category check",
            urgency = "Low",
            category = "Audits",
            branchId = branchA,
            inventoryItemId = 5,
            taskType = "CUSTOM_AUDIT"
        )
        assertTrue("Category Audits must be classified as inventory workflow", auditCategoryTask.isInventoryWorkflowTask)

        // Test non-inventory tasks
        val generalTask = OperationTask(
            id = 82,
            title = "General Task",
            description = "Clean room",
            urgency = "Low",
            category = "General",
            branchId = branchA,
            inventoryItemId = 5,
            taskType = "GENERAL"
        )
        assertFalse("GENERAL task must NOT be classified as inventory workflow", generalTask.isInventoryWorkflowTask)

        val legacyTask = OperationTask(
            id = 83,
            title = "Legacy Unresolved Task",
            description = "Unresolved",
            urgency = "High",
            category = "General",
            branchId = branchA,
            inventoryItemId = 5,
            taskType = "LEGACY_UNRESOLVED"
        )
        assertFalse("LEGACY_UNRESOLVED must NOT be classified as inventory workflow", legacyTask.isInventoryWorkflowTask)

        val taskWithoutItem = OperationTask(
            id = 84,
            title = "Cycle Count without item",
            description = "No item ID",
            urgency = "Medium",
            category = "Inventory",
            branchId = branchA,
            inventoryItemId = null,
            taskType = "CYCLE_COUNT"
        )
        assertFalse("Task without inventoryItemId cannot be classified as inventory workflow", taskWithoutItem.isInventoryWorkflowTask)
    }

    @Test
    fun testGenericCompletion_cannotBypassInventoryWorkflow() = runBlocking {
        val dao = database.pharmacyDao()

        // 1. Setup inventory item
        val item = InventoryItem(
            id = 90,
            name = "Locked Med",
            dosage = "10mg",
            stockQuantity = 50,
            minRequiredStock = 10,
            category = "Tablet",
            price = 5.0,
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        dao.insertInventoryItem(item)

        // 2. Quarantine task
        val qTask = OperationTask(
            id = 91,
            title = "Quarantine Action Required",
            description = "Quarantine contaminated lot",
            urgency = "Critical",
            category = "Audits",
            branchId = branchA,
            inventoryItemId = 90,
            taskType = "QUARANTINE_ACTION",
            isCompleted = false
        )
        dao.insertOperationTask(qTask)

        // Attempting toggle completion
        viewModel.toggleOperationTask(qTask)
        kotlinx.coroutines.delay(50)

        val qTaskAfterToggle = dao.getOperationTaskById(91)
        assertNotNull(qTaskAfterToggle)
        assertFalse("Quarantine task cannot be toggled complete", qTaskAfterToggle!!.isCompleted)

        // Attempting approval before completion
        var approveResult = false
        var approveMsg = ""
        viewModel.approveOperationTask(qTask, "Approved") { success, msg ->
            approveResult = success
            approveMsg = msg
        }
        kotlinx.coroutines.delay(50)

        assertFalse("Quarantine task cannot be approved prior to completion/quarantine action", approveResult)
        val qTaskAfterApprove = dao.getOperationTaskById(91)
        assertNotNull(qTaskAfterApprove)
        assertFalse("Quarantine task remains incomplete", qTaskAfterApprove!!.isCompleted)

        // 3. Cycle Count task
        val cTask = OperationTask(
            id = 92,
            title = "Cycle Count Task",
            description = "Verify stock",
            urgency = "High",
            category = "Audits",
            branchId = branchA,
            inventoryItemId = 90,
            taskType = "CYCLE_COUNT",
            isCompleted = false
        )
        dao.insertOperationTask(cTask)

        viewModel.toggleOperationTask(cTask)
        kotlinx.coroutines.delay(50)

        val cTaskAfterToggle = dao.getOperationTaskById(92)
        assertNotNull(cTaskAfterToggle)
        assertFalse("Cycle count task cannot be completed via generic toggle", cTaskAfterToggle!!.isCompleted)
    }

    @Test
    fun testReconciliation_singleActiveBatchFallback_deterministic() = runBlocking {
        val dao = database.pharmacyDao()

        // Setup Item with exactly ONE active batch
        val item1 = InventoryItem(
            id = 110,
            name = "Single Batch Item",
            dosage = "250mg",
            stockQuantity = 20,
            minRequiredStock = 5,
            category = "Capsule",
            price = 15.0,
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        dao.insertInventoryItem(item1)

        val batch1 = InventoryBatch(
            id = 1101,
            globalId = "BATCH_1101",
            inventoryItemId = 110,
            batchNumber = "LOT-SINGLE-1",
            stockQuantity = 20,
            expiryDate = System.currentTimeMillis() + 864000000L,
            branchId = branchA,
            status = BatchStatus.ACTIVE
        )
        dao.insertInventoryBatch(batch1)
        android.util.Log.e("PharmacyViewModel", "TEST_SETUP_DEBUG: sameDao=${viewModel.repository.pharmacyDao === dao}, daoBatch=${dao.getBatchById(1101)}, vmBatch=${viewModel.repository.pharmacyDao.getBatchById(1101)}")

        val task1 = OperationTask(
            id = 111,
            title = "Cycle Count Single Batch",
            description = "Verify count",
            urgency = "Medium",
            category = "Inventory",
            branchId = branchA,
            originatingUserUid = testUserUid,
            inventoryItemId = 110,
            inventoryBatchId = null, // No explicit batch ID specified!
            taskType = "CYCLE_COUNT"
        )
        dao.insertOperationTask(task1)

        // Reconcile count to 25
        var reconSuccess: Boolean? = null
        viewModel.verifiablyCompleteOperationTask(
            task = task1,
            notes = "Physical count verified single batch to 25 units",
            channel = "In-Person Consultation",
            patientName = "Internal Stock Audit",
            countedQuantity = 25
        ) { success, _ ->
            reconSuccess = success
        }
        for (i in 0 until 50) {
            ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            if (reconSuccess != null) break
        }
        ShadowLooper.idleMainLooper()

        assertTrue("Single-batch fallback must deterministically succeed", reconSuccess == true)

        val updatedItem1 = dao.getInventoryItemById(110)
        assertNotNull(updatedItem1)
        assertEquals("Parent item stock updated to 25", 25, updatedItem1!!.stockQuantity)

        val updatedBatch1 = dao.getBatchById(1101)
        assertNotNull(updatedBatch1)
        assertEquals("Single active batch stock updated to 25", 25, updatedBatch1!!.stockQuantity)

        // Now setup Item with TWO active batches and no explicit batch ID
        val item2 = InventoryItem(
            id = 120,
            name = "Multi Batch Item",
            dosage = "100mg",
            stockQuantity = 40,
            minRequiredStock = 5,
            category = "Tablet",
            price = 10.0,
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        dao.insertInventoryItem(item2)

        dao.insertInventoryBatch(
            InventoryBatch(
                id = 1201,
                globalId = "BATCH_1201",
                inventoryItemId = 120,
                batchNumber = "LOT-MULTI-A",
                stockQuantity = 20,
                expiryDate = System.currentTimeMillis() + 864000000L,
                branchId = branchA,
                status = BatchStatus.ACTIVE
            )
        )
        dao.insertInventoryBatch(
            InventoryBatch(
                id = 1202,
                globalId = "BATCH_1202",
                inventoryItemId = 120,
                batchNumber = "LOT-MULTI-B",
                stockQuantity = 20,
                expiryDate = System.currentTimeMillis() + 864000000L,
                branchId = branchA,
                status = BatchStatus.ACTIVE
            )
        )

        val task2 = OperationTask(
            id = 121,
            title = "Cycle Count Multi Batch",
            description = "Ambiguous target",
            urgency = "Medium",
            category = "Inventory",
            branchId = branchA,
            originatingUserUid = testUserUid,
            inventoryItemId = 120,
            inventoryBatchId = null, // Ambiguous! Two active batches exist
            taskType = "CYCLE_COUNT"
        )
        dao.insertOperationTask(task2)

        var multiSuccess: Boolean? = null
        var multiMsg = ""
        val verifiedMultiBatchTask = task2.copy(
            verifiedBatchCountsJson = """[
                {"batchGlobalId":"BATCH_1201","batchNumber":"LOT-MULTI-A","recordedQuantity":20,"countedQuantity":25,"variance":5},
                {"batchGlobalId":"BATCH_1202","batchNumber":"LOT-MULTI-B","recordedQuantity":20,"countedQuantity":18,"variance":-2}
            ]"""
        )
        // The count snapshot exists only in the open form. It must be merged onto
        // the latest persisted task after freshness validation, not pre-written to Room.
        viewModel.verifiablyCompleteOperationTask(
            task = task2,
            notes = "Physical count verified across both active batches; total 43 units",
            channel = "In-Person Consultation",
            patientName = "Internal Stock Audit",
            countedQuantity = 43,
            verificationBatchCountsJson = verifiedMultiBatchTask.verifiedBatchCountsJson
        ) { success, msg ->
            multiSuccess = success
            multiMsg = msg
        }
        for (i in 0 until 50) {
            ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            if (multiSuccess != null) break
        }
        ShadowLooper.idleMainLooper()

        assertTrue("Complete per-batch count evidence must reconcile a multi-batch item", multiSuccess == true)
        val updatedItem2 = dao.getInventoryItemById(120)
        assertEquals("Parent stock must equal the sum of verified batch counts", 43, updatedItem2!!.stockQuantity)
        assertEquals("First batch must reconcile to its physical count", 25, dao.getBatchById(1201)!!.stockQuantity)
        assertEquals("Second batch must reconcile to its physical count", 18, dao.getBatchById(1202)!!.stockQuantity)
        val persistedVerifiedTask = dao.getOperationTaskById(121)!!
        assertEquals("Immutable per-batch count evidence must persist with the completed task", verifiedMultiBatchTask.verifiedBatchCountsJson, persistedVerifiedTask.verifiedBatchCountsJson)
        assertEquals("Task must preserve the submitted product-level count", 43, persistedVerifiedTask.verifiedCountedQuantity)
        assertEquals("Task must preserve the pre-reconciliation product quantity", 40, persistedVerifiedTask.verifiedSystemQuantity)
        val batchCountLedger = viewModel.repository.getLedgerEntryByReferenceId("TASK_RECON_121_120")
        assertEquals("Multi-batch count must use the established reconciliation ledger type", "RECONCILIATION_ADJUSTMENT", batchCountLedger!!.transactionType)
        assertEquals("Ledger must capture gross batch movement even when batch variances offset", 7, batchCountLedger.quantity)

        // A batch selected in the verification form is evidence, not a task mutation.
        // Pass it separately so the freshness comparison still uses the original task.
        val lowStockTask = task2.copy(
            id = 123,
            title = "Low Stock Verification: Multi Batch Item [Item #120]",
            description = "Physically verify Multi Batch Item 100mg shelf stock",
            taskType = "LOW_STOCK_VERIFICATION"
        )
        dao.insertOperationTask(lowStockTask)
        var lowStockSuccess: Boolean? = null
        var lowStockMessage = ""
        viewModel.verifiablyCompleteOperationTask(
            task = lowStockTask,
            notes = "Physically verified selected batch quantity",
            channel = "In-Person Consultation",
            patientName = "Internal Stock Audit",
            countedQuantity = 26,
            verificationBatchId = 1201,
            verificationBatchGlobalId = "BATCH_1201"
        ) { success, message ->
            lowStockSuccess = success
            lowStockMessage = message
        }
        for (i in 0 until 50) {
            ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            if (lowStockSuccess != null) break
        }
        ShadowLooper.idleMainLooper()
        assertTrue("A form-selected batch must not be mistaken for a task reassignment: $lowStockMessage", lowStockSuccess == true)
        assertEquals("Selected batch must reconcile to the entered physical count", 26, dao.getBatchById(1201)!!.stockQuantity)
        assertEquals("Other batches must remain unchanged", 18, dao.getBatchById(1202)!!.stockQuantity)
        assertEquals("Parent stock must reflect the selected batch adjustment", 44, dao.getInventoryItemById(120)!!.stockQuantity)
        val persistedLowStockTask = dao.getOperationTaskById(123)!!
        assertEquals("Batch-specific verification must record the selected batch baseline", 25, persistedLowStockTask.verifiedSystemQuantity)
        assertEquals("Batch-specific variance must compare against the selected batch", 1, persistedLowStockTask.verifiedStockVariance)

        val incompleteTask = task2.copy(id = 122, title = "Cycle Count Multi Batch - Missing Evidence")
        dao.insertOperationTask(incompleteTask)
        var incompleteSuccess: Boolean? = null
        viewModel.verifiablyCompleteOperationTask(
            task = incompleteTask,
            notes = "Attempted product count without batch breakdown",
            channel = "In-Person Consultation",
            patientName = "Internal Stock Audit",
            countedQuantity = 44
        ) { success, _ -> incompleteSuccess = success }
        for (i in 0 until 50) {
            ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            if (incompleteSuccess != null) break
        }
        ShadowLooper.idleMainLooper()
        assertFalse("Multi-batch discrepancies without a complete batch snapshot must fail closed", incompleteSuccess == true)
        assertEquals("Rejected incomplete count must not mutate parent stock", 44, dao.getInventoryItemById(120)!!.stockQuantity)
    }

    @Test
    fun testDuplicateTaskCreation_atomicSuppression() = runBlocking {
        val dao = database.pharmacyDao()

        val item = InventoryItem(
            id = 130,
            name = "Suppression Target Item",
            dosage = "50mg",
            stockQuantity = 10,
            minRequiredStock = 2,
            category = "Tablet",
            price = 8.0,
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        dao.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 1301,
            globalId = "BATCH_1301",
            inventoryItemId = 130,
            batchNumber = "LOT-DUP-1",
            stockQuantity = 10,
            expiryDate = System.currentTimeMillis() + 864000000L,
            branchId = branchA,
            status = BatchStatus.ACTIVE
        )
        dao.insertInventoryBatch(batch)

        // 1. Create task 1
        viewModel.addOperationTask(
            title = "Audit Suppression Task 1",
            description = "Initial task",
            urgency = "High",
            category = "Audits",
            inventoryItemId = 130,
            taskType = "EXPIRY_AUDIT",
            inventoryBatchId = 1301
        )
        var tasksAfterFirst: List<OperationTask> = emptyList()
        for (i in 0 until 50) {
            ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            tasksAfterFirst = dao.getAllOperationTasks().first().filter { it.branchId == branchA && it.inventoryItemId == 130 }
            if (tasksAfterFirst.isNotEmpty()) break
        }
        ShadowLooper.idleMainLooper()
        assertEquals("Exactly one task should be created", 1, tasksAfterFirst.size)

        // 2. Attempt duplicate task with same branchId, inventoryItemId, taskType, and inventoryBatchId
        viewModel.addOperationTask(
            title = "Audit Suppression Task 2 Duplicate",
            description = "Duplicate task attempt",
            urgency = "High",
            category = "Audits",
            inventoryItemId = 130,
            taskType = "EXPIRY_AUDIT",
            inventoryBatchId = 1301
        )
        for (i in 0 until 10) {
            ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
        }
        ShadowLooper.idleMainLooper()

        val tasksAfterDuplicate = dao.getAllOperationTasks().first().filter { it.branchId == branchA && it.inventoryItemId == 130 }
        assertEquals("Duplicate task must be suppressed", 1, tasksAfterDuplicate.size)

        // 3. Different task type (CYCLE_COUNT) for the same item should NOT be suppressed
        viewModel.addOperationTask(
            title = "Cycle Count Task",
            description = "Different task type",
            urgency = "Medium",
            category = "Inventory",
            inventoryItemId = 130,
            taskType = "CYCLE_COUNT",
            inventoryBatchId = 1301
        )
        var tasksAfterDifferentType: List<OperationTask> = emptyList()
        for (i in 0 until 50) {
            ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            tasksAfterDifferentType = dao.getAllOperationTasks().first().filter { it.branchId == branchA && it.inventoryItemId == 130 }
            if (tasksAfterDifferentType.size >= 2) break
        }
        ShadowLooper.idleMainLooper()
        assertEquals("Different taskType for same item should be allowed", 2, tasksAfterDifferentType.size)
    }

    @Test
    fun testLegacyUnresolvedProtections_remainIntact() = runBlocking {
        val dao = database.pharmacyDao()

        val legacyTask = OperationTask(
            id = 140,
            title = "Legacy Unresolved Anomaly",
            description = "Historical task from unverified migration",
            urgency = "Critical",
            category = "General",
            branchId = branchA,
            originatingUserUid = testUserUid,
            taskType = "LEGACY_UNRESOLVED",
            isCompleted = false
        )
        dao.insertOperationTask(legacyTask)

        // Attempting to toggle
        viewModel.toggleOperationTask(legacyTask)
        kotlinx.coroutines.delay(50)

        val unchanged = dao.getOperationTaskById(140)
        assertNotNull(unchanged)
        assertFalse("LEGACY_UNRESOLVED task cannot be completed via toggle", unchanged!!.isCompleted)
    }

    @Test
    fun testOutboxInventoryMutation_remainsIntact() = runBlocking {
        val dao = database.pharmacyDao()

        val item = InventoryItem(
            id = 150,
            name = "Outbox Check Med",
            dosage = "20mg",
            stockQuantity = 30,
            minRequiredStock = 5,
            category = "Tablet",
            price = 12.0,
            branchId = branchA,
            originatingUserUid = testUserUid,
            globalId = "ITEM_GLOBAL_150"
        )
        dao.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 1501,
            globalId = "BATCH_1501",
            inventoryItemId = 150,
            batchNumber = "LOT-OUTBOX-1",
            stockQuantity = 30,
            expiryDate = System.currentTimeMillis() + 864000000L,
            branchId = branchA,
            inventoryItemGlobalId = "ITEM_GLOBAL_150",
            originatingUserUid = testUserUid,
            status = BatchStatus.ACTIVE
        )
        dao.insertInventoryBatch(batch)

        val task = OperationTask(
            id = 151,
            title = "Outbox Reconcile Task",
            description = "Audit",
            urgency = "High",
            category = "Audits",
            branchId = branchA,
            originatingUserUid = testUserUid,
            inventoryItemId = 150,
            inventoryBatchId = 1501,
            taskType = "INVENTORY_RECONCILE"
        )
        dao.insertOperationTask(task)

        val outboxBefore = dao.getOutboxRecordsForBranch(branchA).first().size

        var reconDone: Boolean? = null
        viewModel.verifiablyCompleteOperationTask(
            task = task,
            notes = "Reconciled stock to 35 units",
            channel = "In-Person Consultation",
            patientName = "Internal Stock Audit",
            countedQuantity = 35
        ) { success, _ ->
            reconDone = success
        }
        for (i in 0 until 50) {
            ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            if (reconDone != null) break
        }
        ShadowLooper.idleMainLooper()

        assertTrue("Reconciliation task must complete successfully", reconDone == true)
        val outboxAfter = dao.getOutboxRecordsForBranch(branchA).first()
        assertTrue("Outbox records must be produced during reconciliation mutation", outboxAfter.size > outboxBefore)

        val invOutbox = outboxAfter.find { it.entityType == "INVENTORY" && it.entityId == "ITEM_GLOBAL_150" }
        assertNotNull("Inventory outbox record must exist", invOutbox)
        assertEquals("UPSERT", invOutbox!!.operationType)

        val taskOutbox = outboxAfter.find { it.entityType == "TASK" && it.entityId == "151" }
        assertNotNull("Task outbox record must exist", taskOutbox)
        assertEquals("UPSERT", taskOutbox!!.operationType)
    }

    @Test
    fun replenishmentDecisionPersistsAndDeliversCallbackOnMainThread() = runBlocking {
        val item = InventoryItem(
            id = 160,
            name = "Replenishment Callback Test",
            dosage = "10mg",
            stockQuantity = 2,
            minRequiredStock = 5,
            category = "Tablet",
            price = 100.0,
            branchId = branchA,
            originatingUserUid = testUserUid,
            globalId = "ITEM_GLOBAL_160"
        )
        dao.insertInventoryItem(item)

        val task = OperationTask(
            id = 161,
            taskGlobalId = "TASK_GLOBAL_161",
            title = "Choose replenishment policy",
            description = "Confirm branch replenishment preference",
            urgency = "High",
            category = "Inventory",
            branchId = branchA,
            originatingUserUid = testUserUid,
            inventoryItemId = item.id,
            inventoryItemGlobalId = item.globalId,
            taskType = "RESTOCK_DECISION"
        )
        dao.insertOperationTask(task)

        var callbackResult: Pair<Boolean, String>? = null
        var callbackOnMainThread = false
        viewModel.resolveReplenishmentDecision(
            task = task,
            intent = com.example.util.InventoryReplenishmentPolicy.ACTIVE,
            notes = "Maintain minimum stock"
        ) { success, message ->
            callbackOnMainThread = android.os.Looper.myLooper() == android.os.Looper.getMainLooper()
            callbackResult = success to message
        }

        for (attempt in 0 until 100) {
            ShadowLooper.idleMainLooper()
            if (callbackResult != null) break
            kotlinx.coroutines.delay(25)
        }
        ShadowLooper.idleMainLooper()

        assertNotNull("The replenishment operation must finish", callbackResult)
        assertTrue("The operation must persist successfully: ${callbackResult?.second}", callbackResult!!.first)
        assertTrue("The completion callback must run on Android's main thread", callbackOnMainThread)

        val persistedItem = dao.getInventoryItemByIdAndBranch(item.id, branchA)
        val persistedTask = dao.getOperationTaskById(task.id)
        assertEquals(com.example.util.InventoryReplenishmentPolicy.ACTIVE, persistedItem?.replenishmentIntent)
        assertTrue("The decision task must be completed atomically", persistedTask?.isCompleted == true)

        val outbox = dao.getOutboxRecordsForBranch(branchA).first()
        assertTrue("The inventory change must be queued", outbox.any {
            it.entityType == "INVENTORY" && it.entityId == item.globalId
        })
        assertTrue("The task completion must be queued", outbox.any {
            it.entityType == "TASK" && it.entityId == task.id.toString()
        })
    }

}
