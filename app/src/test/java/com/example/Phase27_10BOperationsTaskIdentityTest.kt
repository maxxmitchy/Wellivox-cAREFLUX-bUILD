package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.ui.PharmacyViewModel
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
@Config(sdk = [33])
class Phase27_10BOperationsTaskIdentityTest {

    private lateinit var database: PharmacyDatabase
    private lateinit var viewModel: PharmacyViewModel
    private lateinit var viewModelStore: androidx.lifecycle.ViewModelStore
    private lateinit var application: Application
    private var previousAppSettings: Map<String, *> = emptyMap<String, Any?>()

    @Before
    fun setup() {
        application = ApplicationProvider.getApplicationContext()
        val prefs = application.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
        previousAppSettings = prefs.all.toMap()
        prefs.edit()
            .putString("cached_branch_id", "MAIN_BRANCH")
            .putString("cached_uid", "TEST_USER_UID")
            .commit()

        database = androidx.room.Room.inMemoryDatabaseBuilder(application, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        PharmacyDatabase.setTestInstance(database)

        runBlocking {
            val dao = database.pharmacyDao()
            val repository = PharmacyRepository(dao)

            val user = repository.getOrCreateLocalUser(
                globalId = "TEST_USER_UID",
                fullName = "Test Pharmacist",
                phoneNumber = "+2348000000000",
                role = "Pharmacist"
            )
            repository.ensureUserBranchAccess(
                userId = user.id,
                branchId = "MAIN_BRANCH",
                isPrimary = true
            )
        }
        viewModelStore = androidx.lifecycle.ViewModelStore()
        viewModel = androidx.lifecycle.ViewModelProvider(
            viewModelStore,
            PharmacyViewModel.Factory(application)
        )[PharmacyViewModel::class.java]
        viewModel.setActiveBranchIdForTesting("MAIN_BRANCH")
        viewModel.setCurrentUserUidForTesting("TEST_USER_UID")
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
    }

    @After
    fun tearDown() {
        viewModelStore.clear()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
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

    private fun createTestItem(
        id: Int = 0,
        name: String,
        dosage: String = "",
        stockQuantity: Int = 100,
        minRequiredStock: Int = 20,
        expiryDate: Long = System.currentTimeMillis() + 180L * 24 * 60 * 60 * 1000L,
        lastReconciledAt: Long = 0L,
        branchId: String = "MAIN_BRANCH",
        isFastMoving: Boolean = false,
        originatingUserUid: String = "TEST_USER_UID"
    ) = InventoryItem(
        id = id,
        name = name,
        dosage = dosage,
        stockQuantity = stockQuantity,
        minRequiredStock = minRequiredStock,
        category = "Prescription",
        price = 1500.0,
        expiryDate = expiryDate,
        lastReconciledAt = lastReconciledAt,
        branchId = branchId,
        isFastMoving = isFastMoving,
        originatingUserUid = originatingUserUid,
        globalId = UUID.randomUUID().toString()
    )

    private suspend fun waitUntilTasksDispatched(predicate: (List<OperationTask>) -> Boolean): List<OperationTask> {
        for (i in 0 until 50) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            val current = database.pharmacyDao().getAllOperationTasks().first()
            if (predicate(current)) {
                return current
            }
        }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        return database.pharmacyDao().getAllOperationTasks().first()
    }

    private suspend fun waitUntilItemUpdated(itemId: Int, predicate: (InventoryItem?) -> Boolean): InventoryItem? {
        for (i in 0 until 50) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            val item = database.pharmacyDao().getInventoryItemById(itemId)
            if (predicate(item)) {
                return item
            }
        }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        return database.pharmacyDao().getInventoryItemById(itemId)
    }

    @Test
    fun testLowStockTaskCreation_populatesAuthoritativeIdentity() = runBlocking {
        val lowStockItem = createTestItem(
            id = 101,
            name = "Amoxicillin",
            dosage = "500mg",
            stockQuantity = 5,
            minRequiredStock = 20,
            branchId = "MAIN_BRANCH"
        )
        database.pharmacyDao().insertInventoryItem(lowStockItem)
        database.pharmacyDao().insertInventoryBatch(
            InventoryBatch(
                inventoryItemId = lowStockItem.id,
                inventoryItemGlobalId = lowStockItem.globalId,
                batchNumber = "AMOX-LOW-STOCK-101",
                stockQuantity = 5,
                expiryDate = lowStockItem.expiryDate,
                status = BatchStatus.ACTIVE,
                branchId = lowStockItem.branchId,
                originatingUserUid = "TEST_USER_UID",
                globalId = "stable-amoxicillin-low-stock-batch"
            )
        )

        viewModel.dispatchAutomatedVerificationTasks()

        val tasks = waitUntilTasksDispatched { list -> list.any { it.taskType == "LOW_STOCK_VERIFICATION" } }
        val lowStockTask = tasks.find { it.taskType == "LOW_STOCK_VERIFICATION" }

        assertNotNull("Low stock task should have been dispatched", lowStockTask)
        assertEquals("Task must have exact inventoryItemId", 101, lowStockTask!!.inventoryItemId)
        assertEquals("Task must persist the device-independent inventory identity", lowStockItem.globalId, lowStockTask.inventoryItemGlobalId)
        val taskOutbox = database.pharmacyDao().getPendingOutboxRecords(0L).firstOrNull {
            it.entityType == "TASK" && it.entityId == lowStockTask.id.toString()
        }
        assertNotNull("Task creation must enqueue a Firestore payload", taskOutbox)
        assertEquals(
            "Task outbox must serialize the stable inventory identity",
            lowStockItem.globalId,
            org.json.JSONObject(taskOutbox!!.payloadJson).optString("inventoryItemGlobalId")
        )
        assertEquals("Task must have exact taskType", "LOW_STOCK_VERIFICATION", lowStockTask.taskType)
        assertNotNull("Task must have dueTimestamp", lowStockTask.dueTimestamp)
        assertTrue("dueTimestamp must be in the future", lowStockTask.dueTimestamp!! > System.currentTimeMillis())
    }

    @Test
    fun testLowStockCatalogueItemsWithoutActiveBatchDoNotCreatePhysicalVerification() = runBlocking {
        val zeroStockCatalogueItem = createTestItem(
            id = 104,
            name = "New Catalogue Product",
            stockQuantity = 0,
            minRequiredStock = 10,
            branchId = "MAIN_BRANCH"
        )
        val positiveAggregateWithoutBatch = createTestItem(
            id = 105,
            name = "Legacy Aggregate Only Product",
            stockQuantity = 5,
            minRequiredStock = 10,
            branchId = "MAIN_BRANCH"
        )
        val zeroAggregateWithPhysicalBatch = createTestItem(
            id = 106,
            name = "Batch Stock Missing From Aggregate",
            stockQuantity = 0,
            minRequiredStock = 10,
            branchId = "MAIN_BRANCH"
        )
        database.pharmacyDao().insertInventoryItem(zeroStockCatalogueItem)
        database.pharmacyDao().insertInventoryItem(positiveAggregateWithoutBatch)
        database.pharmacyDao().insertInventoryItem(zeroAggregateWithPhysicalBatch)
        database.pharmacyDao().insertInventoryBatch(
            InventoryBatch(
                inventoryItemId = zeroAggregateWithPhysicalBatch.id,
                inventoryItemGlobalId = zeroAggregateWithPhysicalBatch.globalId,
                batchNumber = "BATCH-AGGREGATE-MISMATCH-106",
                stockQuantity = 3,
                expiryDate = zeroAggregateWithPhysicalBatch.expiryDate,
                status = BatchStatus.ACTIVE,
                branchId = zeroAggregateWithPhysicalBatch.branchId,
                originatingUserUid = "TEST_USER_UID",
                globalId = "stable-batch-aggregate-mismatch-106"
            )
        )

        var dispatchFinished = false
        viewModel.dispatchAutomatedVerificationTasks {
            dispatchFinished = true
        }
        for (i in 0 until 100) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            if (dispatchFinished) break
        }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertTrue("Automated verification dispatch must finish", dispatchFinished)

        val tasks = database.pharmacyDao().getAllOperationTasks().first()
        assertFalse(
            "A zero-stock catalogue row without a batch must not create a physical verification task",
            tasks.any { it.taskType == "LOW_STOCK_VERIFICATION" && it.inventoryItemId == zeroStockCatalogueItem.id }
        )
        assertFalse(
            "A stale aggregate without active batch stock must not create a physical verification task",
            tasks.any { it.taskType == "LOW_STOCK_VERIFICATION" && it.inventoryItemId == positiveAggregateWithoutBatch.id }
        )
        assertTrue(
            "An aggregate showing zero while an active batch has stock must create a verification task",
            tasks.any { it.taskType == "LOW_STOCK_VERIFICATION" && it.inventoryItemId == zeroAggregateWithPhysicalBatch.id }
        )
    }

    @Test
    fun testExpiryAuditTaskCreation_populatesAuthoritativeIdentity() = runBlocking {
        val now = System.currentTimeMillis()
        val nearExpiryItem = createTestItem(
            id = 102,
            name = "Augmentin",
            dosage = "625mg",
            stockQuantity = 50,
            expiryDate = now + 15L * 24 * 60 * 60 * 1000L, // 15 days
            branchId = "MAIN_BRANCH"
        )
        database.pharmacyDao().insertInventoryItem(nearExpiryItem)

        var finished = false
        viewModel.dispatchAutomatedVerificationTasks { finished = true }

        val tasks = waitUntilTasksDispatched { list -> list.any { it.taskType == "EXPIRY_AUDIT" } }
        val expiryTask = tasks.find { it.taskType == "EXPIRY_AUDIT" }

        assertNotNull("Expiry task should have been dispatched", expiryTask)
        assertEquals("Task must have exact inventoryItemId", 102, expiryTask!!.inventoryItemId)
        assertEquals("Task must have exact taskType", "EXPIRY_AUDIT", expiryTask.taskType)
        assertEquals("Task dueTimestamp should match item expiryDate", nearExpiryItem.expiryDate, expiryTask.dueTimestamp)
    }

    @Test
    fun testCycleCountTaskCreation_populatesAuthoritativeIdentity() = runBlocking {
        val overdueItem = createTestItem(
            id = 103,
            name = "Metformin",
            dosage = "500mg",
            stockQuantity = 40,
            lastReconciledAt = 0L, // Never reconciled
            branchId = "MAIN_BRANCH"
        )
        database.pharmacyDao().insertInventoryItem(overdueItem)

        var finished = false
        viewModel.dispatchAutomatedVerificationTasks { finished = true }

        val tasks = waitUntilTasksDispatched { list -> list.any { it.taskType == "CYCLE_COUNT" } }
        val cycleCountTask = tasks.find { it.taskType == "CYCLE_COUNT" }

        assertNotNull("Cycle count task should have been dispatched", cycleCountTask)
        assertEquals("Task must have exact inventoryItemId", 103, cycleCountTask!!.inventoryItemId)
        assertEquals("Task must have exact taskType", "CYCLE_COUNT", cycleCountTask.taskType)
        assertNotNull("Task must have non-null dueTimestamp", cycleCountTask.dueTimestamp)
    }

    @Test
    fun testReconciliation_withAuthoritativeInventoryItemId_updatesItemSuccessfully() = runBlocking {
        val item = createTestItem(
            id = 201,
            name = "Paracetamol",
            dosage = "500mg",
            stockQuantity = 100,
            lastReconciledAt = 0L,
            branchId = "MAIN_BRANCH"
        )
        database.pharmacyDao().insertInventoryItem(item)
        val batch = InventoryBatch(
            id = 2011,
            inventoryItemId = 201,
            inventoryItemGlobalId = item.globalId,
            batchNumber = "PARA-BATCH-201",
            stockQuantity = 100,
            expiryDate = System.currentTimeMillis() + 180L * 24 * 60 * 60 * 1000L,
            status = BatchStatus.ACTIVE,
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID",
            globalId = "stable-paracetamol-batch-2011"
        )
        database.pharmacyDao().insertInventoryBatch(batch)

        val task = OperationTask(
            id = 501,
            title = "Inventory Verification: Paracetamol 500mg [Item #201]",
            description = "Audit shelf count",
            urgency = "High",
            category = "Clinical Intelligence",
            isCompleted = false,
            inventoryItemId = 201,
            inventoryBatchId = 2011,
            taskType = "LOW_STOCK_VERIFICATION",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID"
        )
        database.pharmacyDao().insertOperationTask(task)

        // Complete with counted quantity = 95
        viewModel.verifiablyCompleteOperationTask(
            task = task,
            notes = "Physical count verified on shelf 3B",
            channel = "IN_PERSON",
            patientName = "Staff Pharmacist",
            countedQuantity = 95
        ) { success, _ -> assertTrue(success) }

        val updatedItem = waitUntilItemUpdated(201) { it != null && it.stockQuantity == 95 }
        assertNotNull(updatedItem)
        assertEquals("Stock quantity should be updated to 95", 95, updatedItem!!.stockQuantity)
        assertTrue("lastReconciledAt must be set to recent timestamp", updatedItem.lastReconciledAt > 0L)
    }

    @Test
    fun testReconciliation_resolvesStableIdentityWhenLocalItemIdDiffers() = runBlocking {
        val item = createTestItem(
            id = 701,
            name = "Amoxicillin",
            dosage = "500mg",
            stockQuantity = 40,
            lastReconciledAt = 0L,
            branchId = "MAIN_BRANCH"
        )
        database.pharmacyDao().insertInventoryItem(item)
        val batch = InventoryBatch(
            id = 7011,
            inventoryItemId = 701,
            batchNumber = "AMX-500-IDENTITY",
            stockQuantity = 40,
            expiryDate = System.currentTimeMillis() + 180L * 24 * 60 * 60 * 1000L,
            status = BatchStatus.ACTIVE,
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID",
            globalId = "stable-amoxicillin-batch"
        )
        database.pharmacyDao().insertInventoryBatch(batch)
        val task = OperationTask(
            id = 1701,
            title = "Low Stock Verification: Amoxicillin 500mg",
            description = "Verify physical shelf quantity",
            urgency = "High",
            category = "Clinical Intelligence",
            isCompleted = false,
            inventoryItemId = 999, // sender device's ID; not the local Room ID for this item
            inventoryItemGlobalId = item.globalId,
            inventoryBatchId = 7011,
            inventoryBatchGlobalId = batch.globalId,
            taskType = "LOW_STOCK_VERIFICATION",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID"
        )
        database.pharmacyDao().insertOperationTask(task)

        val result = viewModel.executeTaskInventoryReconciliation(
            task = task,
            countedQuantity = 33
        )

        assertTrue("Stable identity should resolve the correct branch inventory item: ${result.errorMessage}", result.isSuccess)
        val updatedItem = waitUntilItemUpdated(701) { it != null && it.stockQuantity == 33 }
        assertNotNull(updatedItem)
        assertEquals("Only the item resolved by stable identity should be reconciled", 33, updatedItem!!.stockQuantity)
    }

    @Test
    fun testReconciliation_failsClosed_whenStableItemHasNotSyncedEvenIfLocalIdResolves() = runBlocking {
        val unrelatedLocalItem = createTestItem(
            id = 702,
            name = "Wrong Local Medicine",
            stockQuantity = 40,
            branchId = "MAIN_BRANCH"
        )
        database.pharmacyDao().insertInventoryItem(unrelatedLocalItem)
        val task = OperationTask(
            id = 1702,
            title = "Low Stock Verification: Intended Medicine",
            description = "Verify physical shelf quantity",
            urgency = "High",
            category = "Clinical Intelligence",
            inventoryItemId = 702,
            inventoryItemGlobalId = "stable-item-not-synced",
            taskType = "LOW_STOCK_VERIFICATION",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID"
        )
        database.pharmacyDao().insertOperationTask(task)

        val result = viewModel.executeTaskInventoryReconciliation(task = task, countedQuantity = 5)

        assertFalse("Must not fall back to an unrelated numeric ID: ${result.errorMessage}", result.isSuccess)
        val unchanged = database.pharmacyDao().getInventoryItemById(702)
        assertNotNull(unchanged)
        assertEquals("No stock mutation when stable identity cannot resolve", 40, unchanged!!.stockQuantity)
        assertEquals("No reconciliation timestamp mutation on failed identity resolution", 0L, unchanged.lastReconciledAt)
    }

    @Test
    fun testReconciliation_failsClosed_whenLegacyLowStockTextDoesNotMatchLocalItem() = runBlocking {
        val wrongLocalItem = createTestItem(
            id = 705,
            name = "Wrong Local Medicine",
            dosage = "250mg",
            stockQuantity = 44,
            branchId = "MAIN_BRANCH"
        )
        database.pharmacyDao().insertInventoryItem(wrongLocalItem)
        val task = OperationTask(
            id = 1704,
            title = "Inventory Verification: Intended Medicine 500mg [Item #705]",
            description = "Verify shelf count for Intended Medicine [Item ID: 705].",
            urgency = "High",
            category = "Clinical Intelligence",
            inventoryItemId = 705,
            taskType = "LOW_STOCK_VERIFICATION",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID"
        )
        database.pharmacyDao().insertOperationTask(task)

        val result = viewModel.executeTaskInventoryReconciliation(task = task, countedQuantity = 2)

        assertFalse("Legacy numeric identity must not override mismatched medicine text", result.isSuccess)
        val unchanged = database.pharmacyDao().getInventoryItemById(705)!!
        assertEquals(44, unchanged.stockQuantity)
        assertEquals(0L, unchanged.lastReconciledAt)
    }

    @Test
    fun testReconciliation_failsClosed_whenStableAndLocalIdentitiesConflict() = runBlocking {
        val stableTarget = createTestItem(
            id = 703,
            name = "Correct Medicine",
            stockQuantity = 40,
            branchId = "MAIN_BRANCH"
        )
        val localIdTarget = createTestItem(
            id = 704,
            name = "Different Medicine",
            stockQuantity = 60,
            branchId = "MAIN_BRANCH"
        )
        database.pharmacyDao().insertInventoryItem(stableTarget)
        database.pharmacyDao().insertInventoryItem(localIdTarget)
        val task = OperationTask(
            id = 1703,
            title = "Low Stock Verification: Correct Medicine",
            description = "Verify physical shelf quantity",
            urgency = "High",
            category = "Clinical Intelligence",
            inventoryItemId = 704,
            inventoryItemGlobalId = stableTarget.globalId,
            taskType = "LOW_STOCK_VERIFICATION",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID"
        )
        database.pharmacyDao().insertOperationTask(task)

        val result = viewModel.executeTaskInventoryReconciliation(task = task, countedQuantity = 10)

        assertFalse("Conflicting identities must fail closed: ${result.errorMessage}", result.isSuccess)
        assertEquals(40, database.pharmacyDao().getInventoryItemById(703)!!.stockQuantity)
        assertEquals(60, database.pharmacyDao().getInventoryItemById(704)!!.stockQuantity)
        assertEquals(0L, database.pharmacyDao().getInventoryItemById(703)!!.lastReconciledAt)
        assertEquals(0L, database.pharmacyDao().getInventoryItemById(704)!!.lastReconciledAt)
    }

    @Test
    fun testReconciliation_failClosed_whenInventoryItemIdIsNull() = runBlocking {
        val item = createTestItem(
            id = 301,
            name = "Coartem",
            dosage = "20/120mg",
            stockQuantity = 80,
            lastReconciledAt = 0L,
            branchId = "MAIN_BRANCH"
        )
        database.pharmacyDao().insertInventoryItem(item)

        // Task mentions item in text, but has NO inventoryItemId (legacy / unlinked)
        val unlinkedTask = OperationTask(
            id = 601,
            title = "Inventory Verification: Coartem 20/120mg [Item #301]",
            description = "Stock low. Verify shelf count for Coartem [Item ID: 301].",
            urgency = "High",
            category = "Clinical Intelligence",
            isCompleted = false,
            inventoryItemId = null, // NULL IDENTITY
            taskType = "GENERAL",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "test_user"
        )
        database.pharmacyDao().insertOperationTask(unlinkedTask)

        // Attempt completion with counted quantity 40
        viewModel.verifiablyCompleteOperationTask(
            task = unlinkedTask,
            notes = "Completed count",
            channel = "IN_PERSON",
            patientName = "Staff",
            countedQuantity = 40
        ) { _, _ -> }

        kotlinx.coroutines.delay(200)

        val itemAfter = database.pharmacyDao().getInventoryItemById(301)
        assertNotNull(itemAfter)
        assertEquals("Stock quantity MUST NOT change when inventoryItemId is null (Fail-Closed)", 80, itemAfter!!.stockQuantity)
        assertEquals("lastReconciledAt MUST NOT change when inventoryItemId is null", 0L, itemAfter.lastReconciledAt)
    }

    @Test
    fun testReconciliation_failClosed_whenTaskTypeIsLegacyUnresolved() = runBlocking {
        val item = createTestItem(
            id = 401,
            name = "Cataflam",
            dosage = "50mg",
            stockQuantity = 50,
            lastReconciledAt = 0L,
            branchId = "MAIN_BRANCH"
        )
        database.pharmacyDao().insertInventoryItem(item)

        val unresolvedTask = OperationTask(
            id = 701,
            title = "Expiry Shelf Audit: Cataflam 50mg",
            description = "Check shelf stock",
            urgency = "Medium",
            category = "Revenue & Retention",
            isCompleted = false,
            inventoryItemId = 401,
            taskType = "LEGACY_UNRESOLVED", // Explicitly unresolved
            branchId = "MAIN_BRANCH",
            originatingUserUid = "test_user"
        )
        database.pharmacyDao().insertOperationTask(unresolvedTask)

        viewModel.verifiablyCompleteOperationTask(
            task = unresolvedTask,
            notes = "Counted",
            channel = "IN_PERSON",
            patientName = "Staff",
            countedQuantity = 10
        ) { _, _ -> }

        kotlinx.coroutines.delay(200)

        val itemAfter = database.pharmacyDao().getInventoryItemById(401)
        assertNotNull(itemAfter)
        assertEquals("Stock quantity MUST NOT change for LEGACY_UNRESOLVED tasks", 50, itemAfter!!.stockQuantity)
        assertEquals("lastReconciledAt MUST NOT change for LEGACY_UNRESOLVED tasks", 0L, itemAfter.lastReconciledAt)
    }

    @Test
    fun testReconciliation_multiVariantIsolation_onlyUpdatesTargetVariant() = runBlocking {
        val variantA = createTestItem(
            id = 501,
            name = "Exforge",
            dosage = "5/160mg",
            stockQuantity = 100,
            lastReconciledAt = 0L,
            branchId = "MAIN_BRANCH"
        )
        val variantB = createTestItem(
            id = 502,
            name = "Exforge",
            dosage = "10/160mg",
            stockQuantity = 100,
            lastReconciledAt = 0L,
            branchId = "MAIN_BRANCH"
        )
        database.pharmacyDao().insertInventoryItem(variantA)
        database.pharmacyDao().insertInventoryItem(variantB)

        val batchA = InventoryBatch(
            id = 5011,
            inventoryItemId = 501,
            inventoryItemGlobalId = variantA.globalId,
            batchNumber = "EXF-A-BATCH",
            stockQuantity = 100,
            expiryDate = System.currentTimeMillis() + 180L * 24 * 60 * 60 * 1000L,
            status = BatchStatus.ACTIVE,
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID",
            globalId = "stable-exforge-5-160-batch-5011"
        )
        database.pharmacyDao().insertInventoryBatch(batchA)

        val taskA = OperationTask(
            id = 801,
            title = "Inventory Verification: Exforge (5/160mg)",
            description = "Count shelf stock",
            urgency = "High",
            category = "Clinical Intelligence",
            isCompleted = false,
            inventoryItemId = 501, // Points strictly to variant A
            inventoryItemGlobalId = variantA.globalId,
            inventoryBatchId = 5011,
            inventoryBatchGlobalId = batchA.globalId,
            taskType = "LOW_STOCK_VERIFICATION",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID"
        )
        database.pharmacyDao().insertOperationTask(taskA)

        viewModel.verifiablyCompleteOperationTask(
            task = taskA,
            notes = "Verified variant A",
            channel = "IN_PERSON",
            patientName = "Staff",
            countedQuantity = 65
        ) { _, _ -> }

        val updatedA = waitUntilItemUpdated(501) { it != null && it.stockQuantity == 65 }
        val updatedB = database.pharmacyDao().getInventoryItemById(502)

        assertNotNull(updatedA)
        assertEquals("Variant A stock must be updated to 65", 65, updatedA!!.stockQuantity)
        assertTrue("Variant A lastReconciledAt must be updated", updatedA.lastReconciledAt > 0L)

        assertEquals("Variant B stock must NOT be touched", 100, updatedB!!.stockQuantity)
        assertEquals("Variant B lastReconciledAt must remain 0", 0L, updatedB.lastReconciledAt)
    }

    @Test
    fun testReconciliation_branchIsolation_failClosedOnMismatchedBranch() = runBlocking {
        val branchAItem = createTestItem(
            id = 601,
            name = "Lipitor",
            dosage = "20mg",
            stockQuantity = 50,
            lastReconciledAt = 0L,
            branchId = "BRANCH_LAGOS"
        )
        database.pharmacyDao().insertInventoryItem(branchAItem)

        // Task is created under a different branch (BRANCH_ABUJA) but erroneously has inventoryItemId 601
        val crossBranchTask = OperationTask(
            id = 901,
            title = "Inventory Verification: Lipitor 20mg",
            description = "Audit count",
            urgency = "High",
            category = "Clinical Intelligence",
            isCompleted = false,
            inventoryItemId = 601,
            taskType = "LOW_STOCK_VERIFICATION",
            branchId = "BRANCH_ABUJA", // Mismatch
            originatingUserUid = "test_user"
        )
        database.pharmacyDao().insertOperationTask(crossBranchTask)

        viewModel.verifiablyCompleteOperationTask(
            task = crossBranchTask,
            notes = "Counted cross branch",
            channel = "IN_PERSON",
            patientName = "Staff",
            countedQuantity = 20
        ) { _, _ -> }

        kotlinx.coroutines.delay(200)

        val itemAfter = database.pharmacyDao().getInventoryItemById(601)
        assertEquals("Cross-branch reconciliation breach must fail closed without modifying item stock", 50, itemAfter!!.stockQuantity)
        assertEquals("Cross-branch reconciliation breach must fail closed without modifying lastReconciledAt", 0L, itemAfter.lastReconciledAt)
    }

    @Test
    fun testMigration_resolvesUnambiguousLegacyTasks() = runBlocking {
        val item = createTestItem(
            id = 701,
            name = "Ventolin Inhaler",
            dosage = "100mcg",
            stockQuantity = 20,
            branchId = "MAIN_BRANCH"
        )
        database.pharmacyDao().insertInventoryItem(item)

        val legacyTask = OperationTask(
            id = 1001,
            title = "Expiry Shelf Audit: Ventolin Inhaler (100mcg) [Item #701]",
            description = "Batch expiring soon. Reconcile shelf count [Item ID: 701].",
            urgency = "High",
            category = "Revenue & Retention",
            isCompleted = false,
            branchId = "MAIN_BRANCH",
            originatingUserUid = "test_user",
            inventoryItemId = null,
            taskType = null
        )
        database.pharmacyDao().insertOperationTask(legacyTask)

        val (resolved, unresolved) = viewModel.migrateLegacyOperationTasks()

        assertEquals("Should have resolved 1 task", 1, resolved)
        assertEquals("Should have 0 unresolved tasks", 0, unresolved)

        val migratedTask = database.pharmacyDao().getOperationTaskById(1001)
        assertNotNull(migratedTask)
        assertEquals("inventoryItemId should be populated with 701", 701, migratedTask!!.inventoryItemId)
        assertEquals("Stable inventory identity should be populated from the branch-matched item", item.globalId, migratedTask.inventoryItemGlobalId)
        val repairedOutbox = database.pharmacyDao().getPendingOutboxRecords(0L).firstOrNull {
            it.entityType == "TASK" && it.entityId == migratedTask.id.toString()
        }
        assertNotNull("Repaired legacy identity should be queued for Firestore", repairedOutbox)
        assertEquals(
            item.globalId,
            org.json.JSONObject(repairedOutbox!!.payloadJson).optString("inventoryItemGlobalId")
        )
        assertEquals("taskType should be inferred as EXPIRY_AUDIT", "EXPIRY_AUDIT", migratedTask.taskType)
    }

    @Test
    fun testMigration_marksAmbiguousOrCrossBranchLegacyTasks_asUnresolved() = runBlocking {
        // Task has no matching item in database for its ID
        val missingItemLegacyTask = OperationTask(
            id = 1002,
            title = "Expiry Shelf Audit: NonExistentMed [Item #999]",
            description = "Check shelf",
            urgency = "High",
            category = "Revenue & Retention",
            isCompleted = false,
            branchId = "MAIN_BRANCH",
            originatingUserUid = "test_user",
            inventoryItemId = null,
            taskType = null
        )
        database.pharmacyDao().insertOperationTask(missingItemLegacyTask)

        val (resolved, unresolved) = viewModel.migrateLegacyOperationTasks()

        assertEquals("Should have 1 unresolved task", 1, unresolved)

        val migratedTask = database.pharmacyDao().getOperationTaskById(1002)
        assertNotNull(migratedTask)
        assertEquals("taskType should be set to LEGACY_UNRESOLVED", "LEGACY_UNRESOLVED", migratedTask!!.taskType)
        assertNull("inventoryItemId must remain null", migratedTask.inventoryItemId)
    }

    @Test
    fun testReconciliation_failsClosed_whenStableIdentityIsDuplicatedWithinBranch() = runBlocking {
        val stableId = "duplicate-stable-inventory-id"
        val first = createTestItem(id = 708, name = "Amlodipine", dosage = "5mg", stockQuantity = 50).copy(globalId = stableId)
        val second = createTestItem(id = 709, name = "Amlodipine", dosage = "5mg", stockQuantity = 80).copy(globalId = stableId)
        database.pharmacyDao().insertInventoryItem(first)
        database.pharmacyDao().insertInventoryItem(second)
        val task = OperationTask(id = 1100, title = "Low Stock Verification: Amlodipine", description = "Verify physical shelf quantity", urgency = "High", category = "Clinical Intelligence", inventoryItemId = first.id, inventoryItemGlobalId = stableId, taskType = "LOW_STOCK_VERIFICATION", branchId = "MAIN_BRANCH", originatingUserUid = "TEST_USER_UID")
        database.pharmacyDao().insertOperationTask(task)
        viewModel.verifiablyCompleteOperationTask(task, notes = "Counted", channel = "IN_PERSON", patientName = "Staff", countedQuantity = 12) { _, _ -> }
        kotlinx.coroutines.delay(200)
        assertEquals(2, database.pharmacyDao().getInventoryItemCountByGlobalIdAndBranch(stableId, "MAIN_BRANCH"))
        assertEquals(50, database.pharmacyDao().getInventoryItemById(708)!!.stockQuantity)
        assertEquals(80, database.pharmacyDao().getInventoryItemById(709)!!.stockQuantity)
        assertEquals(0L, database.pharmacyDao().getInventoryItemById(708)!!.lastReconciledAt)
        assertEquals(0L, database.pharmacyDao().getInventoryItemById(709)!!.lastReconciledAt)
    }

    @Test
    fun testReconciliation_failsClosed_whenTaskBranchIsBlank() = runBlocking {
        val item = createTestItem(
            id = 701,
            name = "Augmentin",
            dosage = "625mg",
            stockQuantity = 50,
            branchId = "MAIN_BRANCH"
        )
        database.pharmacyDao().insertInventoryItem(item)

        val taskWithBlankBranch = OperationTask(
            id = 1101,
            title = "Verification: Augmentin",
            description = "Audit",
            urgency = "High",
            category = "Clinical Intelligence",
            isCompleted = false,
            inventoryItemId = 701,
            taskType = "LOW_STOCK_VERIFICATION",
            branchId = "", // BLANK TASK BRANCH
            originatingUserUid = "TEST_USER_UID"
        )
        database.pharmacyDao().insertOperationTask(taskWithBlankBranch)

        viewModel.verifiablyCompleteOperationTask(
            task = taskWithBlankBranch,
            notes = "Counted",
            channel = "IN_PERSON",
            patientName = "Staff",
            countedQuantity = 10
        ) { _, _ -> }

        kotlinx.coroutines.delay(200)

        val itemAfter = database.pharmacyDao().getInventoryItemById(701)
        assertNotNull(itemAfter)
        assertEquals("Inventory must NOT be mutated when task branch is blank", 50, itemAfter!!.stockQuantity)
        assertEquals("lastReconciledAt must remain 0", 0L, itemAfter.lastReconciledAt)
    }

    @Test
    fun testReconciliation_failsClosed_whenInventoryItemBranchIsBlank() = runBlocking {
        val itemWithBlankBranch = createTestItem(
            id = 702,
            name = "Amoxicillin",
            dosage = "500mg",
            stockQuantity = 40,
            branchId = "" // BLANK ITEM BRANCH
        )
        database.pharmacyDao().insertInventoryItem(itemWithBlankBranch)

        val task = OperationTask(
            id = 1102,
            title = "Verification: Amoxicillin",
            description = "Audit",
            urgency = "High",
            category = "Clinical Intelligence",
            isCompleted = false,
            inventoryItemId = 702,
            taskType = "LOW_STOCK_VERIFICATION",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID"
        )
        database.pharmacyDao().insertOperationTask(task)

        viewModel.verifiablyCompleteOperationTask(
            task = task,
            notes = "Counted",
            channel = "IN_PERSON",
            patientName = "Staff",
            countedQuantity = 15
        ) { _, _ -> }

        kotlinx.coroutines.delay(200)

        val itemAfter = database.pharmacyDao().getInventoryItemById(702)
        assertNotNull(itemAfter)
        assertEquals("Inventory must NOT be mutated when item branch is blank", 40, itemAfter!!.stockQuantity)
        assertEquals("lastReconciledAt must remain 0", 0L, itemAfter.lastReconciledAt)
    }

    @Test
    fun testReconciliation_failsClosed_whenTaskAndItemBranchesDiffer() = runBlocking {
        val branchAItem = createTestItem(
            id = 703,
            name = "Ciprofloxacin",
            dosage = "500mg",
            stockQuantity = 60,
            branchId = "BRANCH_A"
        )
        database.pharmacyDao().insertInventoryItem(branchAItem)

        val branchBTask = OperationTask(
            id = 1103,
            title = "Verification: Ciprofloxacin",
            description = "Audit",
            urgency = "High",
            category = "Clinical Intelligence",
            isCompleted = false,
            inventoryItemId = 703,
            taskType = "LOW_STOCK_VERIFICATION",
            branchId = "BRANCH_B", // DIFFERING BRANCH
            originatingUserUid = "TEST_USER_UID"
        )
        database.pharmacyDao().insertOperationTask(branchBTask)

        viewModel.verifiablyCompleteOperationTask(
            task = branchBTask,
            notes = "Counted",
            channel = "IN_PERSON",
            patientName = "Staff",
            countedQuantity = 25
        ) { _, _ -> }

        kotlinx.coroutines.delay(200)

        val itemAfter = database.pharmacyDao().getInventoryItemById(703)
        assertNotNull(itemAfter)
        assertEquals("Inventory must NOT be mutated when branches differ", 60, itemAfter!!.stockQuantity)
        assertEquals("lastReconciledAt must remain 0", 0L, itemAfter.lastReconciledAt)
    }

    @Test
    fun testMigration_marksLegacyTaskUnresolved_whenTaskBranchIsBlank() = runBlocking {
        val item = createTestItem(
            id = 704,
            name = "Azithromycin",
            dosage = "500mg",
            stockQuantity = 30,
            branchId = "MAIN_BRANCH"
        )
        database.pharmacyDao().insertInventoryItem(item)

        val legacyTask = OperationTask(
            id = 1104,
            title = "Expiry Shelf Audit: Azithromycin [Item #704]",
            description = "Check shelf count [Item ID: 704].",
            urgency = "High",
            category = "Revenue & Retention",
            isCompleted = false,
            branchId = "", // BLANK TASK BRANCH
            originatingUserUid = "TEST_USER_UID",
            inventoryItemId = null,
            taskType = null
        )
        database.pharmacyDao().insertOperationTask(legacyTask)

        val (resolved, unresolved) = viewModel.migrateLegacyOperationTasks()

        assertEquals("Should have 1 unresolved task", 1, unresolved)

        val migratedTask = database.pharmacyDao().getOperationTaskById(1104)
        assertNotNull(migratedTask)
        assertEquals("taskType must be LEGACY_UNRESOLVED", "LEGACY_UNRESOLVED", migratedTask!!.taskType)
        assertNull("inventoryItemId must remain null", migratedTask.inventoryItemId)
    }

    @Test
    fun testMigration_marksLegacyTaskUnresolved_whenInventoryBranchIsBlank() = runBlocking {
        val itemWithBlankBranch = createTestItem(
            id = 705,
            name = "Doxycycline",
            dosage = "100mg",
            stockQuantity = 45,
            branchId = "" // BLANK ITEM BRANCH
        )
        database.pharmacyDao().insertInventoryItem(itemWithBlankBranch)

        val legacyTask = OperationTask(
            id = 1105,
            title = "Expiry Shelf Audit: Doxycycline [Item #705]",
            description = "Check shelf count [Item ID: 705].",
            urgency = "High",
            category = "Revenue & Retention",
            isCompleted = false,
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID",
            inventoryItemId = null,
            taskType = null
        )
        database.pharmacyDao().insertOperationTask(legacyTask)

        val (resolved, unresolved) = viewModel.migrateLegacyOperationTasks()

        assertEquals("Should have 1 unresolved task", 1, unresolved)

        val migratedTask = database.pharmacyDao().getOperationTaskById(1105)
        assertNotNull(migratedTask)
        assertEquals("taskType must be LEGACY_UNRESOLVED", "LEGACY_UNRESOLVED", migratedTask!!.taskType)
        assertNull("inventoryItemId must remain null", migratedTask.inventoryItemId)
    }

    @Test
    fun testMigration_marksLegacyTaskUnresolved_whenBranchesDiffer() = runBlocking {
        val item = createTestItem(
            id = 706,
            name = "Metronidazole",
            dosage = "400mg",
            stockQuantity = 50,
            branchId = "BRANCH_LAGOS"
        )
        database.pharmacyDao().insertInventoryItem(item)

        val legacyTask = OperationTask(
            id = 1106,
            title = "Expiry Shelf Audit: Metronidazole [Item #706]",
            description = "Check shelf count [Item ID: 706].",
            urgency = "High",
            category = "Revenue & Retention",
            isCompleted = false,
            branchId = "BRANCH_ABUJA", // DIFFERENT BRANCH
            originatingUserUid = "TEST_USER_UID",
            inventoryItemId = null,
            taskType = null
        )
        database.pharmacyDao().insertOperationTask(legacyTask)

        val (resolved, unresolved) = viewModel.migrateLegacyOperationTasks()

        assertEquals("Should have 1 unresolved task", 1, unresolved)

        val migratedTask = database.pharmacyDao().getOperationTaskById(1106)
        assertNotNull(migratedTask)
        assertEquals("taskType must be LEGACY_UNRESOLVED", "LEGACY_UNRESOLVED", migratedTask!!.taskType)
        assertNull("inventoryItemId must remain null", migratedTask.inventoryItemId)
    }

    @Test
    fun testMigration_resolvesOnlyWhenIdentityAndLineageAreComplete() = runBlocking {
        val item = createTestItem(
            id = 707,
            name = "Coartem",
            dosage = "20/120mg",
            stockQuantity = 80,
            expiryDate = System.currentTimeMillis() + 90L * 24 * 60 * 60 * 1000L,
            branchId = "MAIN_BRANCH"
        )
        database.pharmacyDao().insertInventoryItem(item)

        val legacyTask = OperationTask(
            id = 1107,
            title = "Expiry Shelf Audit: Coartem (20/120mg) [Item #707]",
            description = "Batch expiring soon. Reconcile shelf count [Item ID: 707].",
            urgency = "High",
            category = "Revenue & Retention",
            isCompleted = false,
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID",
            inventoryItemId = null,
            taskType = null
        )
        database.pharmacyDao().insertOperationTask(legacyTask)

        val (resolved, unresolved) = viewModel.migrateLegacyOperationTasks()

        assertEquals("Should have 1 resolved task", 1, resolved)
        assertEquals("Should have 0 unresolved tasks", 0, unresolved)

        val migratedTask = database.pharmacyDao().getOperationTaskById(1107)
        assertNotNull(migratedTask)
        assertEquals("inventoryItemId must be 707", 707, migratedTask!!.inventoryItemId)
        assertEquals("taskType must be EXPIRY_AUDIT", "EXPIRY_AUDIT", migratedTask.taskType)
        assertEquals("dueTimestamp must match item expiryDate", item.expiryDate, migratedTask.dueTimestamp)
    }
    @Test
    fun patientLinkedTask_persistsStableAndLocalPatientIdentityAndOutboxPayload() = runBlocking {
        val dao = database.pharmacyDao()
        val patientGlobalId = "PATIENT_GLOBAL_TASK_LINK"
        val patientId = dao.insertCustomer(
            Customer(
                globalId = patientGlobalId,
                name = "Amina Okafor",
                phoneNumber = "+2348000000100",
                branchId = "ORIGIN_BRANCH"
            )
        ).toInt()
        // The patient is shared with MAIN_BRANCH even though the canonical customer
        // row originated elsewhere. Branch membership, not origin branch, is authoritative.
        dao.insertCustomerBranch(
            CustomerBranch(
                customerId = patientId,
                branchId = "MAIN_BRANCH",
                originatingUserUid = "TEST_USER_UID"
            )
        )

        viewModel.addOperationTask(
            title = "Patient adherence follow-up",
            description = "Contact patient and document adherence.",
            urgency = "Medium",
            category = "Patient Engagement",
            patientGlobalId = patientGlobalId
        )

        val tasks = waitUntilTasksDispatched { list -> list.any { it.title == "Patient adherence follow-up" } }
        val task = tasks.single { it.title == "Patient adherence follow-up" }
        assertEquals("Task must retain the installation-local patient join key", patientId, task.patientId)
        assertEquals("Task must retain the stable patient identity", patientGlobalId, task.patientGlobalId)

        val outbox = dao.getPendingOutboxRecords(0L).single {
            it.entityType == "TASK" && it.entityId == task.id.toString()
        }
        assertEquals(
            "Task creation payload must carry the stable patient identity",
            patientGlobalId,
            org.json.JSONObject(outbox.payloadJson).optString("patientGlobalId")
        )

        viewModel.claimOperationTask(task, "Test Pharmacist")
        for (i in 0 until 50) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(20)
        }
        val updatedOutbox = dao.getPendingOutboxRecords(0L).last {
            it.entityType == "TASK" && it.entityId == task.id.toString()
        }
        assertEquals(
            "Task updates must preserve the stable patient identity",
            patientGlobalId,
            org.json.JSONObject(updatedOutbox.payloadJson).optString("patientGlobalId")
        )
    }

    @Test
    fun patientLinkedTask_failsClosedWhenPatientIsNotMemberOfActiveBranch() = runBlocking {
        val dao = database.pharmacyDao()
        val patientGlobalId = "PATIENT_WRONG_BRANCH"
        val patientId = dao.insertCustomer(
            Customer(
                globalId = patientGlobalId,
                name = "Wrong Branch Patient",
                phoneNumber = "+2348000000200",
                branchId = "OTHER_BRANCH"
            )
        ).toInt()
        dao.insertCustomerBranch(
            CustomerBranch(
                customerId = patientId,
                branchId = "OTHER_BRANCH",
                originatingUserUid = "TEST_USER_UID"
            )
        )

        viewModel.addOperationTask(
            title = "Must not be created",
            description = "Cross-branch patient link attempt.",
            urgency = "High",
            category = "Patient Engagement",
            patientGlobalId = patientGlobalId
        )
        kotlinx.coroutines.delay(250)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        assertFalse(
            "Task creation must fail closed when patient is not linked to the active branch",
            dao.getAllOperationTasks().first().any { it.title == "Must not be created" }
        )
        assertFalse(
            "Rejected cross-branch patient links must not enqueue task payloads",
            dao.getPendingOutboxRecords(0L).any {
                it.entityType == "TASK" && org.json.JSONObject(it.payloadJson).optString("title") == "Must not be created"
            }
        )
    }

    @Test
    fun taskGlobalIdLookup_isIndependentOfInstallationLocalNumericId() = runBlocking {
        val dao = database.pharmacyDao()
        val globalId = "TASK_GLOBAL_COLLISION_TEST"

        // A local task and a remote task may share a numeric Room ID but must not
        // be considered the same task unless the stable task identity also matches.
        val localTask = OperationTask(
            id = 1500,
            taskGlobalId = "LOCAL_TASK_IDENTITY",
            title = "Local task",
            description = "Created on this installation",
            urgency = "Medium",
            category = "Manual",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID"
        )
        val remoteTask = OperationTask(
            id = 0,
            taskGlobalId = globalId,
            title = "Remote task",
            description = "Created on another installation",
            urgency = "High",
            category = "Clinical Intelligence",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID"
        )
        dao.insertOperationTask(localTask)
        dao.insertOperationTask(remoteTask)

        assertEquals("Stable identity lookup must find exactly one task", 1, dao.getOperationTaskCountByGlobalId(globalId))
        assertEquals("Stable identity lookup must return remote task", globalId, dao.getOperationTaskByGlobalId(globalId)?.taskGlobalId)
        assertEquals("Numeric collision must not change local task", "LOCAL_TASK_IDENTITY", dao.getOperationTaskById(1500)?.taskGlobalId)

        // Simulate a remote task payload carrying the same numeric ID as an existing local
        // task but a different global ID: the local row must not resolve as the remote task.
        val collidingRemoteGlobalId = "REMOTE_TASK_WITH_NUMERIC_ID_1500"
        assertNull(dao.getOperationTaskByGlobalId(collidingRemoteGlobalId))
        assertNotEquals(
            "A local numeric ID must not substitute for a different stable task identity",
            collidingRemoteGlobalId,
            dao.getOperationTaskById(1500)?.taskGlobalId
        )
    }

}
