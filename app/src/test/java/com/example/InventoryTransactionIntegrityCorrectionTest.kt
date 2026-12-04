package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.ui.PharmacyViewModel
import com.example.ui.inventory.AttentionFilter
import com.example.ui.inventory.InventoryEvaluation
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
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class InventoryTransactionIntegrityCorrectionTest {

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var repository: PharmacyRepository
    private lateinit var viewModel: PharmacyViewModel

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("cached_branch_id", "branch-lagos-central")
            .putString("cached_uid", "user-pharmacist-001")
            .putString("cached_name", "Pharm. Emeka")
            .putString("cached_branch_name", "Lagos Central Pharmacy")
            .commit()

        database = PharmacyDatabase.getDatabase(context as Application)
        runBlocking {
            val dao = database.pharmacyDao()
            dao.clearAllData()
            dao.clearSyncOutbox()
        }
        repository = PharmacyRepository(database.pharmacyDao())
        // Startup branch validation is deliberately fail-closed. Seed the same
        // authoritative local membership that a real offline pharmacist session
        // must possess before the ViewModel restores the cached branch.
        runBlocking {
            val localUser = repository.getOrCreateLocalUser(
                globalId = "user-pharmacist-001",
                fullName = "Pharm. Emeka",
                phoneNumber = "+2348000000001",
                role = "Pharmacist"
            )
            repository.insertUserBranchAccess(
                UserBranchAccess(userId = localUser.id, branchId = "branch-lagos-central")
            )
        }
        viewModel = PharmacyViewModel(context as Application)
        // The active-branch StateFlow takes precedence over cached preferences.
        // Set it explicitly after construction so other Robolectric tests that
        // share application preferences cannot leak a different tenant context.
        viewModel.setActiveBranchIdForTesting("branch-lagos-central")
    }

    @After
    fun tearDown() {
        runBlocking {
            val dao = database.pharmacyDao()
            dao.clearAllData()
            dao.clearSyncOutbox()
        }
    }

    private fun waitUntil(timeoutMs: Long = 4000, condition: () -> Boolean): Boolean {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            ShadowLooper.idleMainLooper()
            if (condition()) return true
            Thread.sleep(25)
        }
        ShadowLooper.idleMainLooper()
        return condition()
    }

    /**
     * TEST 1 — RECEIVE STOCK UPDATES ITEM STOCK
     * Given: existing stock = 20, received quantity = 50.
     * After successful receive: item.stockQuantity == 70.
     */
    @Test
    fun testReceiveStockUpdatesItemStock() {
        val now = System.currentTimeMillis()
        val initialItem = InventoryItem(
            id = 501,
            globalId = "inventory-item-501",
            name = "Paracetamol Tablets",
            dosage = "500mg",
            stockQuantity = 20,
            minRequiredStock = 10,
            category = "Analgesic",
            unitForm = "Tablet",
            brand = "Emzor",
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001"
        )
        val initialBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 501,
            batchNumber = "LOT-EMZ-001",
            stockQuantity = 20,
            expiryDate = now + 100000000L,
            price = 500.0,
            costPrice = 350.0,
            status = BatchStatus.ACTIVE,
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001",
            globalId = "g-batch-001"
        )
        runBlocking {
            repository.insertInventoryItem(initialItem)
            repository.insertInventoryBatch(initialBatch)
        }

        var finished = false
        var receiveSuccess = false
        var receiveMessage = ""

        viewModel.receiveStockBatch(
            item = initialItem,
            quantity = 50,
            batchNumber = "LOT-EMZ-002",
            expiryDate = now + 200000000L,
            supplier = "Emzor Pharma",
            costPrice = 350.0,
            price = 500.0,
            notes = "Intake batch 2",
            onComplete = { success, msg ->
                receiveSuccess = success
                receiveMessage = msg
                finished = true
            }
        )

        assertTrue("Receive callback timed out", waitUntil { finished })
        assertTrue("Receive should succeed: $receiveMessage", receiveSuccess)

        val persistedItem = runBlocking { database.pharmacyDao().getInventoryItemById(501) }
        assertNotNull("Persisted item should not be null", persistedItem)
        assertEquals("item.stockQuantity must be 70 after receiving 50 into existing 20", 70, persistedItem!!.stockQuantity)
    }

    /**
     * TEST 2 — BATCH TOTAL AGREES
     * After successful receive: sum(active batch quantities) == item.stockQuantity
     */
    @Test
    fun testBatchTotalAgreesWithItemStock() {
        val now = System.currentTimeMillis()
        val initialItem = InventoryItem(
            id = 502,
            globalId = "inventory-item-502",
            name = "Metformin",
            dosage = "500mg",
            stockQuantity = 20,
            minRequiredStock = 15,
            category = "Antidiabetic",
            unitForm = "Tablet",
            brand = "Glucophage",
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001"
        )
        val initialBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 502,
            batchNumber = "LOT-MET-001",
            stockQuantity = 20,
            expiryDate = now + 150000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001",
            globalId = "g-batch-met-001"
        )
        runBlocking {
            repository.insertInventoryItem(initialItem)
            repository.insertInventoryBatch(initialBatch)
        }

        var finished = false
        var receiveSuccess = false

        viewModel.receiveStockBatch(
            item = initialItem,
            quantity = 50,
            batchNumber = "LOT-MET-002",
            expiryDate = now + 300000000L,
            supplier = "Merck",
            costPrice = 800.0,
            price = 1200.0,
            notes = "Receipt test",
            onComplete = { success, _ ->
                receiveSuccess = success
                finished = true
            }
        )

        assertTrue(waitUntil { finished })
        assertTrue(receiveSuccess)

        val persistedItem = runBlocking { database.pharmacyDao().getInventoryItemById(502) }!!
        val persistedBatches = runBlocking { repository.getBatchesForItem(502).first() }
        val activeBatches = persistedBatches.filter { it.status == BatchStatus.ACTIVE }

        val activeBatchSum = activeBatches.sumOf { it.stockQuantity }
        assertEquals("Active batch sum must equal item.stockQuantity", persistedItem.stockQuantity, activeBatchSum)
        assertEquals(70, activeBatchSum)
    }

    /**
     * TEST 3 — LEDGER AGREES
     * The stock-intake ledger records the received quantity correctly.
     */
    @Test
    fun testLedgerRecordsReceivedQuantityCorrectly() {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 503,
            globalId = "inventory-item-503",
            name = "Azithromycin",
            dosage = "250mg",
            stockQuantity = 10,
            minRequiredStock = 5,
            category = "Antibiotic",
            unitForm = "Capsule",
            brand = "Zithromax",
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001"
        )
        runBlocking { repository.insertInventoryItem(item) }

        var finished = false
        viewModel.receiveStockBatch(
            item = item,
            quantity = 50,
            batchNumber = "LOT-AZI-999",
            expiryDate = now + 200000000L,
            supplier = "Pfizer",
            costPrice = 1500.0,
            price = 2200.0,
            notes = "Intake for ledger check",
            onComplete = { _, _ -> finished = true }
        )
        assertTrue(waitUntil { finished })

        val ledgerEntries = runBlocking { database.pharmacyDao().getLedgerEntriesByItem(503).first() }
        assertTrue("Ledger entry must exist", ledgerEntries.isNotEmpty())

        val intakeEntry = ledgerEntries.firstOrNull { it.transactionType == "STOCK_INTAKE" }
        assertNotNull("Must contain STOCK_INTAKE transaction", intakeEntry)
        assertEquals("Ledger quantity must match received quantity of 50", 50, intakeEntry!!.quantity)
        assertEquals("LOT-AZI-999", intakeEntry.batchNumber)
        assertEquals("branch-lagos-central", intakeEntry.branchId)
    }

    /**
     * TEST 4 — OUTBOX AGREES
     * The durable outbox payload contains the corrected InventoryItem state, including stockQuantity = 70.
     */
    @Test
    fun testOutboxContainsCorrectedStockQuantity() {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 504,
            globalId = "inventory-item-504",
            name = "Ciprofloxacin",
            dosage = "500mg",
            stockQuantity = 20,
            minRequiredStock = 10,
            category = "Antibiotic",
            unitForm = "Tablet",
            brand = "Cipro",
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001"
        )
        val initialBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 504,
            batchNumber = "LOT-CIP-001",
            stockQuantity = 20,
            expiryDate = now + 100000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001",
            globalId = "g-batch-cip-001"
        )
        runBlocking {
            repository.insertInventoryItem(item)
            repository.insertInventoryBatch(initialBatch)
        }

        var finished = false
        viewModel.receiveStockBatch(
            item = item,
            quantity = 50,
            batchNumber = "LOT-CIP-002",
            expiryDate = now + 200000000L,
            supplier = "Bayer",
            costPrice = 600.0,
            price = 950.0,
            notes = "Outbox verification receipt",
            onComplete = { _, _ -> finished = true }
        )
        assertTrue(waitUntil { finished })

        val outboxRecords = runBlocking { database.pharmacyDao().getOutboxRecordsForBranch("branch-lagos-central").first() }
        val inventoryOutbox = outboxRecords.firstOrNull {
            it.entityType == "INVENTORY" &&
                JSONObject(it.payloadJson).optInt("id", -1) == 504
        }

        assertNotNull("Outbox record for inventory item 504 must exist", inventoryOutbox)
        val jsonPayload = JSONObject(inventoryOutbox!!.payloadJson)
        assertTrue("Inventory outbox must carry a stable globalId", jsonPayload.optString("globalId").isNotBlank())
        assertEquals("Inventory outbox entityId must use distributed identity", jsonPayload.getString("globalId"), inventoryOutbox.entityId)
        assertEquals("Outbox JSON payload must contain stockQuantity = 70", 70, jsonPayload.getInt("stockQuantity"))
        assertEquals("user-pharmacist-001", inventoryOutbox.originatingUserUid)
        assertEquals("branch-lagos-central", inventoryOutbox.branchId)
    }

    /**
     * TEST 5 — TRANSACTION FAILURE
     * If the inventory mutation fails (e.g. quantity <= 0), the UI does not report a successful receive.
     */
    @Test
    fun testTransactionFailureReportsError() {
        val item = InventoryItem(
            id = 505,
            name = "Ibuprofen",
            dosage = "400mg",
            stockQuantity = 20,
            minRequiredStock = 10,
            category = "Analgesic",
            unitForm = "Tablet",
            brand = "Advil",
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001"
        )
        runBlocking { repository.insertInventoryItem(item) }

        var finished = false
        var reportedSuccess = true
        var errorMessage = ""

        viewModel.receiveStockBatch(
            item = item,
            quantity = 0, // Invalid: zero quantity
            batchNumber = "LOT-IBU-001",
            expiryDate = 0L,
            onComplete = { success, msg ->
                reportedSuccess = success
                errorMessage = msg
                finished = true
            }
        )

        assertTrue(waitUntil { finished })
        assertFalse("Must not report success on invalid quantity", reportedSuccess)
        assertTrue("Error message must be non-empty", errorMessage.isNotBlank())
    }

    /**
     * TEST 6 — NO FABRICATED USER LINEAGE
     * Where authoritative identity is required, verify that a missing identity does not result in fabricated
     * "staff-pharmacist" or fake user lineage, but fails closed.
     */
    @Test
    fun testMissingLineageFailsClosedWithoutFabricatingIdentity() {
        // Clear cached branch and UID to simulate missing authoritative context
        val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val itemWithoutLineage = InventoryItem(
            id = 506,
            name = "Omeprazole",
            dosage = "20mg",
            stockQuantity = 10,
            minRequiredStock = 5,
            category = "Antacid",
            unitForm = "Capsule",
            brand = "Prilosec",
            branchId = "", // Missing branch lineage
            originatingUserUid = "" // Missing user lineage
        )

        var finished = false
        var reportedSuccess = true
        var resultMsg = ""

        viewModel.receiveStockBatch(
            item = itemWithoutLineage,
            quantity = 50,
            batchNumber = "LOT-OME-001",
            expiryDate = 0L,
            onComplete = { success, msg ->
                reportedSuccess = success
                resultMsg = msg
                finished = true
            }
        )

        assertTrue(waitUntil { finished })
        assertFalse("Must fail closed when lineage is missing", reportedSuccess)
        assertTrue("Must communicate missing lineage", resultMsg.contains("lineage") || resultMsg.contains("failed closed") || resultMsg.contains("branch"))

        // Confirm no fake record with "staff-pharmacist" was inserted
        val outbox = runBlocking { database.pharmacyDao().getOutboxRecordsForBranch("").first() }
        assertTrue("No outbox records should have fabricated staff-pharmacist lineage",
            outbox.none { it.originatingUserUid == "staff-pharmacist" })
    }

    /**
     * TEST 7 — MIXED EXPIRY PRESENTATION
     * One expired batch and one future-valid batch must not produce a UI representation implying that all stock is expired.
     */
    @Test
    fun testMixedExpiryPresentationTruthful() {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 507,
            name = "Augmentin",
            dosage = "625mg",
            stockQuantity = 30,
            minRequiredStock = 10,
            category = "Antibiotic",
            unitForm = "Tablet",
            brand = "GSK",
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001"
        )
        val expiredBatch = InventoryBatch(
            id = 1,
            inventoryItemId = 507,
            batchNumber = "LOT-AUG-EXP",
            stockQuantity = 10,
            expiryDate = now - 86400000L * 10, // Expired 10 days ago
            status = BatchStatus.ACTIVE,
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001"
        )
        val validBatch = InventoryBatch(
            id = 2,
            inventoryItemId = 507,
            batchNumber = "LOT-AUG-VAL",
            stockQuantity = 20,
            expiryDate = now + 86400000L * 180, // Valid for 180 days
            status = BatchStatus.ACTIVE,
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001"
        )

        val status = InventoryEvaluation.evaluateItem(item, listOf(expiredBatch, validBatch), now)

        assertFalse("Mixed item must NOT be classified as completely isExpired", status.isExpired)
        assertTrue("Mixed item must recognize hasExpiredBatch", status.hasExpiredBatch)
        assertEquals("Label should indicate batch-specific expiry", "Has Expired Batch", status.label)
        assertEquals("Nearest expiry must point to the future valid batch", validBatch.expiryDate, status.nearestExpiryDate)

        // Attention filter matches
        assertTrue("Should match EXPIRED attention filter because it needs action",
            InventoryEvaluation.matchesAttentionFilter(status, AttentionFilter.EXPIRED))
        assertTrue("Should match ALL attention filter",
            InventoryEvaluation.matchesAttentionFilter(status, AttentionFilter.ALL))
    }

    /**
     * TEST 8 — SEARCH WORDING / ACTUAL FIELDS
     * Verifies that InventoryEvaluation.matchesQuery searches real InventoryItem and InventoryBatch fields
     * without relying on nonexistent fields.
     */
    @Test
    fun testSearchUsesActualFields() {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 508,
            name = "Ventolin Inhaler",
            dosage = "100mcg",
            stockQuantity = 15,
            minRequiredStock = 5,
            category = "Respiratory",
            unitForm = "Inhaler",
            brand = "Salbutamol",
            supplier = "GSK Direct",
            batchNumber = "LOT-VEN-001",
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001"
        )
        val batch = InventoryBatch(
            id = 1,
            inventoryItemId = 508,
            batchNumber = "LOT-VEN-BATCH-X",
            stockQuantity = 15,
            expiryDate = now + 100000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001"
        )

        // Matches by medicine name
        assertTrue(InventoryEvaluation.matchesQuery(item, listOf(batch), "Ventolin"))
        // Matches by brand
        assertTrue(InventoryEvaluation.matchesQuery(item, listOf(batch), "Salbutamol"))
        // Matches by dosage
        assertTrue(InventoryEvaluation.matchesQuery(item, listOf(batch), "100mcg"))
        // Matches by item batchNumber
        assertTrue(InventoryEvaluation.matchesQuery(item, listOf(batch), "LOT-VEN-001"))
        // Matches by batch-level batchNumber
        assertTrue(InventoryEvaluation.matchesQuery(item, listOf(batch), "LOT-VEN-BATCH-X"))
        // Blank query matches all
        assertTrue(InventoryEvaluation.matchesQuery(item, listOf(batch), ""))
        // Nonexistent query does not match
        assertFalse(InventoryEvaluation.matchesQuery(item, listOf(batch), "NonexistentDrugXYZ"))
    }

    /**
     * TEST 9 — EXISTING ADJUSTMENT PATH
     * Confirm existing adjustment and reconciliation behavior remains intact and preserves item-batch totals.
     */
    @Test
    fun testExistingAdjustmentPathPreservesInvariant() {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 509,
            name = "Coartem",
            dosage = "20/120mg",
            stockQuantity = 40,
            minRequiredStock = 10,
            category = "Antimalarial",
            unitForm = "Tablet",
            brand = "Novartis",
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001"
        )
        val batch1 = InventoryBatch(
            id = 101,
            inventoryItemId = 509,
            batchNumber = "LOT-COA-01",
            stockQuantity = 25,
            expiryDate = now + 100000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001",
            globalId = "g-coa-01"
        )
        val batch2 = InventoryBatch(
            id = 102,
            inventoryItemId = 509,
            batchNumber = "LOT-COA-02",
            stockQuantity = 15,
            expiryDate = now + 200000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001",
            globalId = "g-coa-02"
        )
        runBlocking {
            repository.insertInventoryItem(item)
            repository.insertInventoryBatch(batch1)
            repository.insertInventoryBatch(batch2)
        }

        var finished = false
        // Deduct 5 from total (40 -> 35), targeting batch 101 (25 -> 20)
        viewModel.updateStockLevel(
            item = item,
            newQuantity = 35,
            reason = "Damaged during handling",
            targetBatchId = 101,
            onComplete = { _, _ -> finished = true }
        )
        assertTrue(waitUntil { finished })

        val updatedItem = runBlocking { database.pharmacyDao().getInventoryItemById(509) }!!
        val updatedBatches = runBlocking { repository.getBatchesForItem(509).first() }
        val activeBatches = updatedBatches.filter { it.status == BatchStatus.ACTIVE }

        assertEquals(35, updatedItem.stockQuantity)
        assertEquals(35, activeBatches.sumOf { it.stockQuantity })
        val updatedBatch1 = activeBatches.first { it.id == 101 }
        assertEquals(20, updatedBatch1.stockQuantity)
    }
    /**
     * TEST 10 — PRICE VERIFICATION IS ATOMIC AND SINGLE-COMMIT
     * Inventory price, completed task, and both outbox records must persist together.
     * A stale retry must not apply a second price mutation.
     */
    @Test
    fun testPriceVerificationCommitsInventoryTaskAndOutboxesAtomically() {
        val dao = database.pharmacyDao()
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 601,
            globalId = "inventory-price-601",
            name = "Amoxicillin",
            dosage = "500mg",
            stockQuantity = 20,
            minRequiredStock = 5,
            category = "Antibiotic",
            unitForm = "Capsule",
            price = 500.0,
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001"
        )
        val taskTemplate = OperationTask(
            title = "Verify Amoxicillin selling price",
            description = "Confirm current supplier and shelf price.",
            urgency = "Medium",
            category = "Inventory",
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001",
            inventoryItemId = item.id,
            inventoryItemGlobalId = item.globalId,
            taskType = "PRICE_VERIFICATION",
            taskGlobalId = "price-task-601"
        )

        val persistedTask = runBlocking {
            dao.insertInventoryItem(item)
            val taskId = dao.insertOperationTask(taskTemplate).toInt()
            dao.getOperationTaskById(taskId)!!
        }
        val updatedItem = item.copy(price = 650.0, lastUpdated = now, lastPriceVerifiedAt = now)
        val updatedTask = persistedTask.copy(
            isCompleted = true,
            verifiedBy = "Pharm. Emeka",
            verificationNotes = "Confirmed against current supplier invoice.",
            verificationChannel = "Selling price confirmation",
            verifiedAt = now
        )
        val transactionId = "PRICE_VERIFICATION_${persistedTask.taskGlobalId}_test"
        val inventoryOutbox = com.example.data.sync.SyncOutboxRecord(
            branchId = item.branchId,
            entityType = "INVENTORY",
            entityId = item.id.toString(),
            operationType = "UPSERT",
            payloadJson = JSONObject(
                mapOf(
                    "id" to updatedItem.id,
                    "globalId" to updatedItem.globalId,
                    "price" to updatedItem.price,
                    "branchId" to updatedItem.branchId,
                    "originatingUserUid" to updatedItem.originatingUserUid
                )
            ).toString(),
            clientTransactionId = transactionId,
            originatingUserUid = item.originatingUserUid
        )
        val taskOutbox = com.example.data.sync.SyncOutboxRecord(
            branchId = updatedTask.branchId,
            entityType = "TASK",
            entityId = updatedTask.id.toString(),
            operationType = "UPSERT",
            payloadJson = JSONObject(
                mapOf(
                    "id" to updatedTask.id,
                    "taskGlobalId" to updatedTask.taskGlobalId,
                    "isCompleted" to updatedTask.isCompleted,
                    "branchId" to updatedTask.branchId,
                    "originatingUserUid" to updatedTask.originatingUserUid
                )
            ).toString(),
            clientTransactionId = transactionId,
            originatingUserUid = updatedTask.originatingUserUid
        )

        runBlocking {
            repository.updateInventoryPriceAndTaskWithOutboxes(
                updatedItem, inventoryOutbox, updatedTask, taskOutbox
            )
        }

        val committedItem = runBlocking { dao.getInventoryItemByIdAndBranch(item.id, item.branchId) }!!
        val committedTask = runBlocking { dao.getOperationTaskById(persistedTask.id) }!!
        val committedOutboxes = runBlocking { dao.getOutboxRecordsForBranch(item.branchId).first() }
            .filter { it.clientTransactionId == transactionId }

        assertEquals(650.0, committedItem.price, 0.0)
        assertTrue("Price verification task must complete in the same transaction", committedTask.isCompleted)
        assertEquals("Both durable outbox records must be committed", 2, committedOutboxes.size)
        assertEquals(setOf("INVENTORY", "TASK"), committedOutboxes.map { it.entityType }.toSet())

        val retryTransactionId = "${transactionId}_retry"
        val retryItem = committedItem.copy(price = 700.0, lastUpdated = now + 1)
        val retryTask = committedTask.copy(verifiedAt = now + 1)
        val retryInventoryOutbox = inventoryOutbox.copy(
            outboxId = java.util.UUID.randomUUID().toString(),
            payloadJson = JSONObject(
                mapOf(
                    "id" to retryItem.id,
                    "globalId" to retryItem.globalId,
                    "price" to retryItem.price,
                    "branchId" to retryItem.branchId,
                    "originatingUserUid" to retryItem.originatingUserUid
                )
            ).toString(),
            clientTransactionId = retryTransactionId
        )
        val retryTaskOutbox = taskOutbox.copy(
            outboxId = java.util.UUID.randomUUID().toString(),
            payloadJson = JSONObject(
                mapOf(
                    "id" to retryTask.id,
                    "taskGlobalId" to retryTask.taskGlobalId,
                    "isCompleted" to retryTask.isCompleted,
                    "branchId" to retryTask.branchId,
                    "originatingUserUid" to retryTask.originatingUserUid
                )
            ).toString(),
            clientTransactionId = retryTransactionId
        )

        var retryRejected = false
        try {
            runBlocking {
                repository.updateInventoryPriceAndTaskWithOutboxes(
                    retryItem, retryInventoryOutbox, retryTask, retryTaskOutbox
                )
            }
        } catch (_: IllegalArgumentException) {
            retryRejected = true
        }

        val afterRetryItem = runBlocking { dao.getInventoryItemByIdAndBranch(item.id, item.branchId) }!!
        val afterRetryOutboxes = runBlocking { dao.getOutboxRecordsForBranch(item.branchId).first() }
            .filter { it.clientTransactionId == transactionId || it.clientTransactionId == retryTransactionId }
        assertTrue("A stale price-verification retry must be rejected", retryRejected)
        assertEquals("A stale retry must not overwrite the committed price", 650.0, afterRetryItem.price, 0.0)
        assertEquals("A stale retry must not create extra outbox records", 2, afterRetryOutboxes.size)
    }

    /**
     * TEST 11 — REPLENISHMENT DECISION IS ATOMIC AND SINGLE-COMMIT
     * The branch preference, completed review task and both outbox records commit together.
     */
    @Test
    fun testReplenishmentDecisionCommitsInventoryTaskAndOutboxesAtomically() {
        val dao = database.pharmacyDao()
        val item = InventoryItem(
            id = 602,
            globalId = "inventory-restock-602",
            name = "Losartan",
            dosage = "50mg",
            stockQuantity = 18,
            minRequiredStock = 8,
            category = "Antihypertensive",
            price = 900.0,
            branchId = "branch-lagos-central",
            originatingUserUid = "user-pharmacist-001"
        )
        val persistedTask = runBlocking {
            dao.insertInventoryItem(item)
            val id = dao.insertOperationTask(
                OperationTask(
                    title = "Review Losartan replenishment",
                    description = "Choose the branch replenishment policy.",
                    urgency = "Medium",
                    category = "Inventory",
                    branchId = item.branchId,
                    originatingUserUid = item.originatingUserUid,
                    inventoryItemId = item.id,
                    inventoryItemGlobalId = item.globalId,
                    taskType = "RESTOCK_DECISION",
                    taskGlobalId = "restock-task-602"
                )
            ).toInt()
            dao.getOperationTaskById(id)!!
        }
        val updatedItem = item.copy(replenishmentIntent = "DO_NOT_RESTOCK")
        val updatedTask = persistedTask.copy(
            isCompleted = true,
            verifiedBy = "Pharm. Emeka",
            verificationNotes = "Branch has adequate stock coverage.",
            verifiedAt = System.currentTimeMillis()
        )
        val transactionId = "RESTOCK_DECISION_" + persistedTask.taskGlobalId + "_test"
        val inventoryOutbox = com.example.data.sync.SyncOutboxRecord(
            branchId = item.branchId,
            entityType = "INVENTORY",
            entityId = item.id.toString(),
            operationType = "UPSERT",
            payloadJson = JSONObject(
                mapOf(
                    "id" to updatedItem.id,
                    "globalId" to updatedItem.globalId,
                    "branchId" to updatedItem.branchId,
                    "originatingUserUid" to updatedItem.originatingUserUid,
                    "replenishmentIntent" to updatedItem.replenishmentIntent
                )
            ).toString(),
            clientTransactionId = transactionId,
            originatingUserUid = item.originatingUserUid
        )
        val taskOutbox = com.example.data.sync.SyncOutboxRecord(
            branchId = updatedTask.branchId,
            entityType = "TASK",
            entityId = updatedTask.id.toString(),
            operationType = "UPSERT",
            payloadJson = JSONObject(
                mapOf(
                    "id" to updatedTask.id,
                    "taskGlobalId" to updatedTask.taskGlobalId,
                    "isCompleted" to updatedTask.isCompleted,
                    "branchId" to updatedTask.branchId,
                    "originatingUserUid" to updatedTask.originatingUserUid
                )
            ).toString(),
            clientTransactionId = transactionId,
            originatingUserUid = updatedTask.originatingUserUid
        )

        runBlocking {
            dao.resolveReplenishmentDecisionWithOutboxes(
                updatedItem, inventoryOutbox, updatedTask, taskOutbox
            )
        }

        val committedItem = runBlocking { dao.getInventoryItemByIdAndBranch(item.id, item.branchId) }!!
        val committedTask = runBlocking { dao.getOperationTaskById(persistedTask.id) }!!
        val committedOutboxes = runBlocking { dao.getOutboxRecordsForBranch(item.branchId).first() }
            .filter { it.clientTransactionId == transactionId }
        assertEquals("DO_NOT_RESTOCK", committedItem.replenishmentIntent)
        assertTrue("Replenishment review task must complete in the same transaction", committedTask.isCompleted)
        assertEquals(2, committedOutboxes.size)
        assertEquals(setOf("INVENTORY", "TASK"), committedOutboxes.map { it.entityType }.toSet())

        val retryId = transactionId + "_retry"
        val staleItem = committedItem.copy(replenishmentIntent = "ACTIVE")
        val staleInventoryOutbox = inventoryOutbox.copy(
            outboxId = java.util.UUID.randomUUID().toString(),
            payloadJson = JSONObject(
                mapOf(
                    "id" to staleItem.id,
                    "globalId" to staleItem.globalId,
                    "branchId" to staleItem.branchId,
                    "originatingUserUid" to staleItem.originatingUserUid,
                    "replenishmentIntent" to staleItem.replenishmentIntent
                )
            ).toString(),
            clientTransactionId = retryId
        )
        val staleTaskOutbox = taskOutbox.copy(
            outboxId = java.util.UUID.randomUUID().toString(),
            clientTransactionId = retryId
        )
        var retryRejected = false
        try {
            runBlocking {
                dao.resolveReplenishmentDecisionWithOutboxes(
                    staleItem, staleInventoryOutbox, committedTask, staleTaskOutbox
                )
            }
        } catch (_: IllegalArgumentException) {
            retryRejected = true
        }

        val afterRetryItem = runBlocking { dao.getInventoryItemByIdAndBranch(item.id, item.branchId) }!!
        val afterRetryOutboxes = runBlocking { dao.getOutboxRecordsForBranch(item.branchId).first() }
            .filter { it.clientTransactionId == transactionId || it.clientTransactionId == retryId }
        assertTrue("A repeated replenishment decision must be rejected", retryRejected)
        assertEquals("A stale retry must not overwrite the saved replenishment policy", "DO_NOT_RESTOCK", afterRetryItem.replenishmentIntent)
        assertEquals("A stale retry must not create additional outbox records", 2, afterRetryOutboxes.size)
    }
}
