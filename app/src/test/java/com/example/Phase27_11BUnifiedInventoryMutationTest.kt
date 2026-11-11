package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
import com.example.ui.PharmacyViewModel
import com.example.work.resolveLegacyLowStockInventoryItem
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
class Phase27_11BUnifiedInventoryMutationTest {

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var repository: PharmacyRepository
    private lateinit var viewModel: PharmacyViewModel

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("cached_branch_id", "branch-main")
            .putString("cached_uid", "test-user-uid")
            .commit()

        database = PharmacyDatabase.getDatabase(context as Application)
        runBlocking {
            val dao = database.pharmacyDao()
            dao.clearAllData()
            dao.clearSyncOutbox()
        }
        repository = PharmacyRepository(database.pharmacyDao())
        viewModel = PharmacyViewModel(context as Application)
    }

    @After
    fun tearDown() {
        runBlocking {
            val dao = database.pharmacyDao()
            dao.clearAllData()
            dao.clearSyncOutbox()
        }
    }

    @Test
    fun legacyLowStockTaskRepairsStaleNumericItemIdUsingUniqueStableIdentity() {
        val item = InventoryItem(
            id = 7,
            name = "Paracetamol Syrup",
            dosage = "120mg/5ml",
            stockQuantity = 12,
            minRequiredStock = 5,
            category = "Analgesic",
            unitForm = "Oral Suspension",
            branchId = "branch-main",
            originatingUserUid = "test-user-uid",
            globalId = "stable-paracetamol-syrup"
        )

        val resolved = resolveLegacyLowStockInventoryItem(
            taskType = "LOW_STOCK_VERIFICATION",
            title = "Inventory Verification: Paracetamol Syrup (120mg/5ml) [Item #81]",
            description = "Verify shelf count for Paracetamol Syrup (120mg/5ml) [Item ID: 81] [Oral Suspension].",
            branchId = "branch-main",
            inventoryItems = listOf(item)
        )

        assertNotNull("A unique branch-local medicine identity should repair the legacy link", resolved)
        assertEquals(7, resolved!!.id)
        assertEquals("stable-paracetamol-syrup", resolved.globalId)
    }

    @Test
    fun legacyLowStockTaskDoesNotGuessAcrossAmbiguousOrWrongBranchItems() {
        val first = InventoryItem(
            id = 7,
            name = "Paracetamol Syrup",
            dosage = "120mg/5ml",
            stockQuantity = 12,
            minRequiredStock = 5,
            category = "Analgesic",
            branchId = "branch-main",
            originatingUserUid = "test-user-uid",
            globalId = "stable-paracetamol-a"
        )
        val duplicate = first.copy(id = 8, globalId = "stable-paracetamol-b")
        val otherBranch = first.copy(id = 9, branchId = "branch-abuja", globalId = "stable-paracetamol-c")
        val title = "Inventory Verification: Paracetamol Syrup (120mg/5ml) [Item #81]"
        val description = "Verify shelf count for Paracetamol Syrup (120mg/5ml) [Item ID: 81]."

        assertNull(
            resolveLegacyLowStockInventoryItem(
                taskType = "LOW_STOCK_VERIFICATION",
                title = title,
                description = description,
                branchId = "branch-main",
                inventoryItems = listOf(first, duplicate, otherBranch)
            )
        )
        assertNull(
            resolveLegacyLowStockInventoryItem(
                taskType = "LOW_STOCK_VERIFICATION",
                title = title,
                description = description,
                branchId = "branch-main",
                inventoryItems = listOf(otherBranch)
            )
        )
    }

    @Test
    fun masterCatalogueImportOutboxUsesPersistedBranchInventoryIdentity() = runBlocking {
        val canonicalId = "canonical-paracetamol-syrup-test"
        val item = InventoryItem(
            name = "Paracetamol Syrup",
            dosage = "120mg/5ml",
            stockQuantity = 0,
            minRequiredStock = 10,
            category = "Analgesic",
            branchId = "branch-main",
            originatingUserUid = "test-user-uid",
            canonicalProductId = canonicalId,
            globalId = "inventory-membership-stable-global-id"
        )
        val outbox = SyncOutboxRecord(
            branchId = item.branchId,
            entityType = "INVENTORY",
            entityId = item.globalId,
            operationType = "UPSERT",
            payloadJson = org.json.JSONObject(
                mapOf(
                    "id" to 0,
                    "name" to item.name,
                    "dosage" to item.dosage,
                    "stockQuantity" to 0,
                    "canonicalProductId" to canonicalId,
                    "branchId" to item.branchId,
                    "originatingUserUid" to item.originatingUserUid
                )
            ).toString(),
            originatingUserUid = item.originatingUserUid
        )

        val insertedIds = repository.importCanonicalProductsTransaction(listOf(item), listOf(outbox))
        assertEquals(1, insertedIds.size)
        val persisted = database.pharmacyDao()
            .getInventoryItemByCanonicalProductIdAndBranch(canonicalId, item.branchId)
        assertNotNull(persisted)
        val syncedOutbox = database.pharmacyDao()
            .getOutboxRecordsForBranch(item.branchId)
            .first()
            .single { it.entityType == "INVENTORY" }
        val payload = org.json.JSONObject(syncedOutbox.payloadJson)

        assertEquals(persisted!!.id, payload.getInt("id"))
        assertEquals(persisted.globalId, payload.getString("globalId"))
        assertEquals("${item.branchId}_${persisted.globalId}", payload.getString("remoteDocumentId"))
        assertEquals(canonicalId, payload.getString("canonicalProductId"))
        assertEquals(persisted.globalId, syncedOutbox.entityId)
    }

    @Test
    fun testAtomicInventoryBatchMutationTransactionSuccess() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 201,
            name = "Amoxicillin",
            dosage = "500mg",
            stockQuantity = 100,
            minRequiredStock = 20,
            category = "Antibiotic",
            unitForm = "Capsule",
            brand = "Beecham",
            globalId = "g-amoxicillin-item-201",
            branchId = "branch-main",
            originatingUserUid = "test-user-uid"
        )
        repository.insertInventoryItem(item)

        val batch1 = InventoryBatch(
            id = 1,
            inventoryItemId = 201,
            batchNumber = "LOT-AMX-001",
            stockQuantity = 60,
            expiryDate = now + 100000000L,
            price = 250.0,
            costPrice = 180.0,
            status = BatchStatus.ACTIVE,
            branchId = "branch-main",
            globalId = "g-amx-001"
        )
        val batch2 = InventoryBatch(
            id = 2,
            inventoryItemId = 201,
            batchNumber = "LOT-AMX-002",
            stockQuantity = 40,
            expiryDate = now + 200000000L,
            price = 250.0,
            costPrice = 180.0,
            status = BatchStatus.ACTIVE,
            branchId = "branch-main",
            globalId = "g-amx-002"
        )
        repository.insertInventoryBatch(batch1)
        repository.insertInventoryBatch(batch2)

        // Deduct 25 from batch1 (60 -> 35), item total becomes 75
        val updatedBatch1 = batch1.copy(stockQuantity = 35)
        val updatedItem = item.copy(stockQuantity = 75, lastUpdated = now)

        val ledgerEntry = InventoryLedgerEntry(
            inventoryItemId = 201,
            itemName = item.name,
            batchNumber = batch1.batchNumber,
            transactionType = "DISPENSE",
            debitAccount = "COGS",
            creditAccount = "INVENTORY",
            quantity = 25,
            unitPrice = 250.0,
            totalValue = 25 * 250.0,
            referenceId = "TEST-REF-1",
            actorName = "Pharmacist",
            notes = "Test dispense",
            timestamp = now
        )

        val outbox = SyncOutboxRecord(
            branchId = "branch-main",
            entityType = "INVENTORY",
            entityId = "201",
            operationType = "UPSERT",
            payloadJson = "{\"stockQuantity\": 75}",
            originatingUserUid = "test-user-uid"
        )

        repository.executeInventoryBatchMutationTransaction(
            updatedItem = updatedItem,
            updatedBatches = listOf(updatedBatch1),
            ledgerEntry = ledgerEntry,
            outboxRecord = outbox
        )

        // Verify item stock updated
        val retrievedItem = database.pharmacyDao().getInventoryItemById(201)
        assertNotNull(retrievedItem)
        assertEquals(75, retrievedItem!!.stockQuantity)

        // Verify batch stock updated
        val batches = repository.getBatchesForItem(201).first()
        val retrievedBatch1 = batches.find { it.id == 1 }
        assertNotNull(retrievedBatch1)
        assertEquals(35, retrievedBatch1!!.stockQuantity)

        // Verify ledger entry inserted
        val ledgerEntries = database.pharmacyDao().getLedgerEntriesByItem(201).first()
        assertEquals(1, ledgerEntries.size)
        assertEquals("DISPENSE", ledgerEntries[0].transactionType)
        assertEquals(25, ledgerEntries[0].quantity)

        // Verify outbox inserted
        val outboxRecords = database.pharmacyDao().getOutboxRecordsForBranch("branch-main").first()
        // The mutation emits one durable record for the item and one for the physical batch.
        assertEquals(2, outboxRecords.size)
        assertTrue(outboxRecords.any {
            it.entityType == "INVENTORY" && it.entityId == item.globalId
        })
        assertTrue(outboxRecords.any {
            it.entityType == "INVENTORY_BATCH" && it.entityId == batch1.globalId
        })
    }

    @Test
    fun testNegativeStockInvariantEnforcement() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 202,
            name = "Paracetamol",
            dosage = "500mg",
            stockQuantity = 10,
            minRequiredStock = 5,
            category = "Analgesic",
            unitForm = "Tablet",
            brand = "Emzor",
            branchId = "branch-main",
            originatingUserUid = "test-user-uid"
        )
        repository.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 3,
            inventoryItemId = 202,
            batchNumber = "LOT-PCM-999",
            stockQuantity = 10,
            expiryDate = now + 50000000L,
            price = 50.0,
            costPrice = 30.0,
            status = BatchStatus.ACTIVE,
            branchId = "branch-main",
            globalId = "g-pcm-999"
        )
        repository.insertInventoryBatch(batch)

        // Attempt negative batch stock (-5)
        val negativeBatch = batch.copy(stockQuantity = -5)
        val updatedItem = item.copy(stockQuantity = 5)
        val ledger = InventoryLedgerEntry(
            inventoryItemId = 202,
            itemName = item.name,
            batchNumber = batch.batchNumber,
            transactionType = "ADJUSTMENT",
            debitAccount = "LOSS",
            creditAccount = "INVENTORY",
            quantity = 15,
            unitPrice = 50.0,
            totalValue = 750.0,
            referenceId = "TEST-NEG",
            actorName = "Pharmacist",
            notes = "Illegal negative stock test",
            timestamp = now
        )
        val outbox = SyncOutboxRecord(
            branchId = "branch-main",
            entityType = "INVENTORY",
            entityId = "202",
            operationType = "UPSERT",
            payloadJson = "{}",
            originatingUserUid = "test-user-uid"
        )

        var thrown = false
        try {
            repository.executeInventoryBatchMutationTransaction(
                updatedItem = updatedItem,
                updatedBatches = listOf(negativeBatch),
                ledgerEntry = ledger,
                outboxRecord = outbox
            )
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("Expected IllegalArgumentException for negative batch stock", thrown)

        // Verify state was completely rolled back / unchanged
        val unchangedItem = database.pharmacyDao().getInventoryItemById(202)
        assertEquals(10, unchangedItem!!.stockQuantity)
        val unchangedBatches = repository.getBatchesForItem(202).first()
        assertEquals(10, unchangedBatches[0].stockQuantity)
        val ledgers = database.pharmacyDao().getLedgerEntriesByItem(202).first()
        assertTrue(ledgers.isEmpty())
    }

    @Test
    fun testActiveBranchLineageValidation() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 203,
            name = "Cough Syrup",
            dosage = "100ml",
            stockQuantity = 20,
            minRequiredStock = 5,
            category = "Syrup",
            unitForm = "Bottle",
            brand = "Standard",
            branchId = "", // Blank branch ID
            originatingUserUid = ""
        )
        repository.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 4,
            inventoryItemId = 203,
            batchNumber = "LOT-SYR-001",
            stockQuantity = 20,
            expiryDate = now + 50000000L,
            price = 500.0,
            costPrice = 300.0,
            status = BatchStatus.ACTIVE
        )
        repository.insertInventoryBatch(batch)

        val updatedItem = item.copy(stockQuantity = 15)
        val updatedBatch = batch.copy(stockQuantity = 15)
        val ledger = InventoryLedgerEntry(
            inventoryItemId = 203,
            itemName = item.name,
            batchNumber = batch.batchNumber,
            transactionType = "DISPENSE",
            debitAccount = "COGS",
            creditAccount = "INVENTORY",
            quantity = 5,
            unitPrice = 500.0,
            totalValue = 2500.0,
            referenceId = "TEST-LINEAGE",
            actorName = "Pharmacist",
            notes = "Test lineage check",
            timestamp = now
        )
        val outbox = SyncOutboxRecord(
            branchId = "", // Missing branchId
            entityType = "INVENTORY",
            entityId = "203",
            operationType = "UPSERT",
            payloadJson = "{}",
            originatingUserUid = "test-user-uid"
        )

        var thrown = false
        try {
            repository.executeInventoryBatchMutationTransaction(
                updatedItem = updatedItem,
                updatedBatches = listOf(updatedBatch),
                ledgerEntry = ledger,
                outboxRecord = outbox
            )
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("Expected failure for blank branch lineage in outbox/item", thrown)
    }

    @Test
    fun testInitialStockIntakeTransaction() = runBlocking {
        val now = System.currentTimeMillis()
        val newItem = InventoryItem(
            id = 0,
            name = "Vitamin C",
            dosage = "1000mg",
            stockQuantity = 50,
            minRequiredStock = 10,
            category = "Supplements",
            unitForm = "Tablet",
            brand = "Redoxon",
            branchId = "branch-main",
            originatingUserUid = "test-user-uid"
        )

        val initialBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 0,
            batchNumber = "LOT-VITC-01",
            stockQuantity = 50,
            expiryDate = now + 365L * 24 * 60 * 60 * 1000,
            price = 1200.0,
            costPrice = 800.0,
            status = BatchStatus.ACTIVE
        )

        val ledger = InventoryLedgerEntry(
            inventoryItemId = 0,
            itemName = newItem.name,
            batchNumber = initialBatch.batchNumber,
            transactionType = "INITIAL_STOCK",
            debitAccount = "INVENTORY",
            creditAccount = "SUPPLIER:Redoxon",
            quantity = 50,
            unitPrice = 1200.0,
            totalValue = 60000.0,
            referenceId = "INTAKE-VITC-01",
            actorName = "Pharmacist",
            notes = "Initial intake of Vitamin C",
            timestamp = now
        )

        val outbox = SyncOutboxRecord(
            branchId = "branch-main",
            entityType = "INVENTORY",
            entityId = "0",
            operationType = "UPSERT",
            payloadJson = "{\"name\":\"Vitamin C\"}",
            originatingUserUid = "test-user-uid"
        )

        val insertedId = repository.executeInitialStockIntakeTransaction(
            item = newItem,
            initialBatch = initialBatch,
            ledgerEntry = ledger,
            outboxRecord = outbox
        ).toInt()

        assertTrue(insertedId > 0)

        val retrievedItem = database.pharmacyDao().getInventoryItemById(insertedId)
        assertNotNull(retrievedItem)
        assertEquals("Vitamin C", retrievedItem!!.name)
        assertEquals(50, retrievedItem.stockQuantity)

        val batches = repository.getBatchesForItem(insertedId).first()
        assertEquals(1, batches.size)
        assertEquals(insertedId, batches[0].inventoryItemId)
        assertEquals("LOT-VITC-01", batches[0].batchNumber)
        assertEquals(50, batches[0].stockQuantity)

        val ledgers = database.pharmacyDao().getLedgerEntriesByItem(insertedId).first()
        assertEquals(1, ledgers.size)
        assertEquals(insertedId, ledgers[0].inventoryItemId)
        assertEquals("INITIAL_STOCK", ledgers[0].transactionType)

        val outboxRecords = database.pharmacyDao().getOutboxRecordsForBranch("branch-main").first()
        // Initial intake durably queues both the item and its physical batch.
        assertEquals(2, outboxRecords.size)
        assertTrue(outboxRecords.any {
            it.entityType == "INVENTORY" &&
                it.entityId == retrievedItem!!.globalId &&
                org.json.JSONObject(it.payloadJson).optInt("id") == insertedId
        })
        assertTrue(outboxRecords.any { it.entityType == "INVENTORY_BATCH" && it.entityId == batches[0].globalId })
    }

    @Test
    fun testReconciliationAuditAndRollbackWithTask() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 205,
            name = "Ibuprofen",
            dosage = "400mg",
            stockQuantity = 40,
            minRequiredStock = 10,
            category = "Analgesic",
            unitForm = "Tablet",
            brand = "Advil",
            branchId = "branch-main",
            originatingUserUid = "test-user-uid"
        )
        repository.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 5,
            inventoryItemId = 205,
            batchNumber = "LOT-IBU-100",
            stockQuantity = 40,
            expiryDate = now + 100000000L,
            price = 150.0,
            costPrice = 90.0,
            status = BatchStatus.ACTIVE,
            branchId = "branch-main",
            globalId = "g-ibu-100"
        )
        repository.insertInventoryBatch(batch)

        val task = OperationTask(
            id = 10,
            title = "Stock Count Task",
            description = "Verify Ibuprofen",
            urgency = "Medium",
            category = "AUDIT",
            branchId = "branch-main",
            originatingUserUid = "test-user-uid",
            isCompleted = false
        )
        repository.insertOperationTask(task)

        val updatedTask = task.copy(
            isCompleted = true,
            isApproved = true,
            approvedBy = "Lead Auditor",
            approvedAt = now
        )

        val reconciledItem = item.copy(stockQuantity = 38, lastUpdated = now)
        val reconciledBatch = batch.copy(stockQuantity = 38)
        val ledger = InventoryLedgerEntry(
            inventoryItemId = 205,
            itemName = item.name,
            batchNumber = batch.batchNumber,
            transactionType = "AUDIT_SHRINKAGE",
            debitAccount = "SHRINKAGE_EXPENSE",
            creditAccount = "INVENTORY",
            quantity = 2,
            unitPrice = 150.0,
            totalValue = 300.0,
            referenceId = "AUDIT-TASK-10",
            actorName = "Lead Auditor",
            notes = "Shrinkage adjustment via task 10",
            timestamp = now
        )
        val outbox = SyncOutboxRecord(
            branchId = "branch-main",
            entityType = "INVENTORY",
            entityId = "205",
            operationType = "UPSERT",
            payloadJson = "{\"stockQuantity\": 38}",
            originatingUserUid = "test-user-uid"
        )

        repository.executeInventoryBatchMutationTransaction(
            updatedItem = reconciledItem,
            updatedBatches = listOf(reconciledBatch),
            ledgerEntry = ledger,
            outboxRecord = outbox,
            taskToUpdate = updatedTask
        )

        // Verify task updated
        val retrievedTasks = repository.allOperationTasks.first()
        val completedTask = retrievedTasks.find { it.id == 10 }
        assertNotNull(completedTask)
        assertTrue(completedTask!!.isCompleted)
        assertEquals("Lead Auditor", completedTask.approvedBy)

        // Verify item and batch updated
        val retrievedItem = database.pharmacyDao().getInventoryItemById(205)
        assertEquals(38, retrievedItem!!.stockQuantity)
        val retrievedBatches = repository.getBatchesForItem(205).first()
        assertEquals(38, retrievedBatches[0].stockQuantity)
    }

    @Test
    fun testCrossItemBatchOwnershipRejection() = runBlocking {
        val now = System.currentTimeMillis()
        val itemA = InventoryItem(
            id = 301,
            name = "Item A",
            dosage = "10mg",
            category = "General",
            stockQuantity = 20,
            minRequiredStock = 5,
            branchId = "branch-main",
            originatingUserUid = "test-user-uid"
        )
        val itemB = InventoryItem(
            id = 302,
            name = "Item B",
            dosage = "20mg",
            category = "General",
            stockQuantity = 20,
            minRequiredStock = 5,
            branchId = "branch-main",
            originatingUserUid = "test-user-uid"
        )
        repository.insertInventoryItem(itemA)
        repository.insertInventoryItem(itemB)

        val batchB = InventoryBatch(
            id = 99,
            inventoryItemId = 302, // belongs to Item B
            batchNumber = "LOT-B-01",
            stockQuantity = 20,
            expiryDate = now + 1000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-main",
            globalId = "g-lot-b-01"
        )
        repository.insertInventoryBatch(batchB)

        val ledger = InventoryLedgerEntry(
            inventoryItemId = 301,
            itemName = "Item A",
            batchNumber = "LOT-B-01",
            transactionType = "ADJUSTMENT",
            debitAccount = "LOSS",
            creditAccount = "INVENTORY",
            quantity = 5,
            unitPrice = 100.0,
            totalValue = 500.0,
            referenceId = "TEST-CROSS",
            actorName = "Tester",
            timestamp = now
        )
        val outbox = SyncOutboxRecord(
            branchId = "branch-main",
            entityType = "INVENTORY",
            entityId = "301",
            operationType = "UPSERT",
            payloadJson = "{}",
            originatingUserUid = "test-user-uid"
        )

        // Attempt mutating Item A with Batch B (belonging to item 302)
        var thrown = false
        try {
            repository.executeInventoryBatchMutationTransaction(
                updatedItem = itemA.copy(stockQuantity = 15),
                updatedBatches = listOf(batchB.copy(stockQuantity = 15)),
                ledgerEntry = ledger,
                outboxRecord = outbox
            )
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("Expected IllegalArgumentException for cross-item batch ownership mismatch", thrown)
    }

    @Test
    fun testEmptyBatchesListRejection() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 303,
            name = "Item C",
            dosage = "50mg",
            category = "General",
            stockQuantity = 10,
            minRequiredStock = 2,
            branchId = "branch-main",
            originatingUserUid = "test-user-uid"
        )
        repository.insertInventoryItem(item)

        val ledger = InventoryLedgerEntry(
            inventoryItemId = 303,
            itemName = "Item C",
            batchNumber = "NONE",
            transactionType = "ADJUSTMENT",
            debitAccount = "LOSS",
            creditAccount = "INVENTORY",
            quantity = 5,
            unitPrice = 100.0,
            totalValue = 500.0,
            referenceId = "TEST-EMPTY",
            actorName = "Tester",
            timestamp = now
        )
        val outbox = SyncOutboxRecord(
            branchId = "branch-main",
            entityType = "INVENTORY",
            entityId = "303",
            operationType = "UPSERT",
            payloadJson = "{}",
            originatingUserUid = "test-user-uid"
        )

        var thrown = false
        try {
            repository.executeInventoryBatchMutationTransaction(
                updatedItem = item.copy(stockQuantity = 5),
                updatedBatches = emptyList(),
                ledgerEntry = ledger,
                outboxRecord = outbox
            )
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("Expected IllegalArgumentException when updatedBatches is empty", thrown)
    }

    @Test
    fun testAddNewBatchToExistingBatchesRollUpAggregate() = runBlocking {
        // TEST 1: Adding a NEW batch to an item that already has batches
        // Given: Batch A = 50, Item = 50
        // Mutation: Add Batch B = 20 (id = 0)
        // Assert: Batch A = 50, Batch B = 20, Item = 70
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 401,
            name = "Paracetamol",
            dosage = "500mg",
            category = "General",
            stockQuantity = 50,
            minRequiredStock = 10,
            branchId = "branch-main",
            originatingUserUid = "test-user-uid"
        )
        repository.insertInventoryItem(item)

        val batchA = InventoryBatch(
            id = 501,
            inventoryItemId = 401,
            batchNumber = "BATCH-A",
            stockQuantity = 50,
            expiryDate = now + 1000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-main",
            globalId = "g-batch-a"
        )
        repository.insertInventoryBatch(batchA)

        // Verify initial state
        val initialItem = database.pharmacyDao().getInventoryItemById(401)
        assertEquals(50, initialItem!!.stockQuantity)

        // New Batch B to be added
        val newBatchB = InventoryBatch(
            id = 0,
            inventoryItemId = 401,
            batchNumber = "BATCH-B",
            stockQuantity = 20,
            expiryDate = now + 2000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-main",
            globalId = "g-batch-b"
        )

        val ledger = InventoryLedgerEntry(
            inventoryItemId = 401,
            itemName = item.name,
            batchNumber = "BATCH-B",
            transactionType = "PURCHASE_RECEIPT",
            debitAccount = "INVENTORY",
            creditAccount = "ACCOUNTS_PAYABLE",
            quantity = 20,
            unitPrice = 100.0,
            totalValue = 2000.0,
            referenceId = "PO-401-B",
            actorName = "Pharmacist",
            timestamp = now
        )
        val outbox = SyncOutboxRecord(
            branchId = "branch-main",
            entityType = "INVENTORY",
            entityId = "401",
            operationType = "UPSERT",
            payloadJson = "{\"action\": \"add_batch\"}",
            originatingUserUid = "test-user-uid"
        )

        repository.executeInventoryBatchMutationTransaction(
            updatedItem = item,
            updatedBatches = listOf(newBatchB),
            ledgerEntry = ledger,
            outboxRecord = outbox
        )

        // Assert: Item stock = 70, Batch A = 50, Batch B = 20
        val updatedItem = database.pharmacyDao().getInventoryItemById(401)
        assertNotNull(updatedItem)
        assertEquals(70, updatedItem!!.stockQuantity)

        val batches = repository.getBatchesForItem(401).first()
        assertEquals(2, batches.size)
        val retrievedBatchA = batches.find { it.batchNumber == "BATCH-A" }
        val retrievedBatchB = batches.find { it.batchNumber == "BATCH-B" }
        assertNotNull(retrievedBatchA)
        assertNotNull(retrievedBatchB)
        assertEquals(50, retrievedBatchA!!.stockQuantity)
        assertEquals(20, retrievedBatchB!!.stockQuantity)
        assertEquals(401, retrievedBatchB.inventoryItemId)
    }

    @Test
    fun testModifyExistingBatchAggregateCalculation() = runBlocking {
        // TEST 2: Modifying an existing batch produces the correct aggregate
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 402,
            name = "Ibuprofen",
            dosage = "400mg",
            category = "General",
            stockQuantity = 80,
            minRequiredStock = 10,
            branchId = "branch-main",
            originatingUserUid = "test-user-uid"
        )
        repository.insertInventoryItem(item)

        val batch1 = InventoryBatch(
            id = 502,
            inventoryItemId = 402,
            batchNumber = "IBU-01",
            stockQuantity = 50,
            expiryDate = now + 1000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-main",
            globalId = "g-ibu-01"
        )
        val batch2 = InventoryBatch(
            id = 503,
            inventoryItemId = 402,
            batchNumber = "IBU-02",
            stockQuantity = 30,
            expiryDate = now + 2000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-main",
            globalId = "g-ibu-02"
        )
        repository.insertInventoryBatch(batch1)
        repository.insertInventoryBatch(batch2)

        // Modify batch 1 from 50 to 65 (+15)
        val modifiedBatch1 = batch1.copy(stockQuantity = 65)
        val ledger = InventoryLedgerEntry(
            inventoryItemId = 402,
            itemName = item.name,
            batchNumber = "IBU-01",
            transactionType = "ADJUSTMENT",
            debitAccount = "INVENTORY",
            creditAccount = "GAIN",
            quantity = 15,
            unitPrice = 50.0,
            totalValue = 750.0,
            referenceId = "ADJ-402",
            actorName = "Pharmacist",
            timestamp = now
        )
        val outbox = SyncOutboxRecord(
            branchId = "branch-main",
            entityType = "INVENTORY",
            entityId = "402",
            operationType = "UPSERT",
            payloadJson = "{\"stockQuantity\": 95}",
            originatingUserUid = "test-user-uid"
        )

        repository.executeInventoryBatchMutationTransaction(
            updatedItem = item,
            updatedBatches = listOf(modifiedBatch1),
            ledgerEntry = ledger,
            outboxRecord = outbox
        )

        val retrievedItem = database.pharmacyDao().getInventoryItemById(402)
        assertEquals(95, retrievedItem!!.stockQuantity) // 65 + 30
    }

    @Test
    fun testDecreasingBatchProducesCorrectAggregate() = runBlocking {
        // TEST 3: Removing/decreasing a batch produces the correct aggregate
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 403,
            name = "Metformin",
            dosage = "500mg",
            category = "General",
            stockQuantity = 100,
            minRequiredStock = 10,
            branchId = "branch-main",
            originatingUserUid = "test-user-uid"
        )
        repository.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 504,
            inventoryItemId = 403,
            batchNumber = "MET-01",
            stockQuantity = 100,
            expiryDate = now + 1000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-main",
            globalId = "g-met-01"
        )
        repository.insertInventoryBatch(batch)

        // Decrease by 40 to 60
        val decreasedBatch = batch.copy(stockQuantity = 60)
        val ledger = InventoryLedgerEntry(
            inventoryItemId = 403,
            itemName = item.name,
            batchNumber = "MET-01",
            transactionType = "DISPENSE",
            debitAccount = "COGS",
            creditAccount = "INVENTORY",
            quantity = 40,
            unitPrice = 30.0,
            totalValue = 1200.0,
            referenceId = "DISP-403",
            actorName = "Pharmacist",
            timestamp = now
        )
        val outbox = SyncOutboxRecord(
            branchId = "branch-main",
            entityType = "INVENTORY",
            entityId = "403",
            operationType = "UPSERT",
            payloadJson = "{\"stockQuantity\": 60}",
            originatingUserUid = "test-user-uid"
        )

        repository.executeInventoryBatchMutationTransaction(
            updatedItem = item,
            updatedBatches = listOf(decreasedBatch),
            ledgerEntry = ledger,
            outboxRecord = outbox
        )

        val retrievedItem = database.pharmacyDao().getInventoryItemById(403)
        assertEquals(60, retrievedItem!!.stockQuantity)
    }

    @Test
    fun testInactiveBatchesExcludedFromAggregate() = runBlocking {
        // TEST 4: Inactive batches are excluded from the aggregate according to existing BatchStatus semantics
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 404,
            name = "Ciprofloxacin",
            dosage = "500mg",
            category = "General",
            stockQuantity = 100,
            minRequiredStock = 10,
            branchId = "branch-main",
            originatingUserUid = "test-user-uid"
        )
        repository.insertInventoryItem(item)

        val batch1 = InventoryBatch(
            id = 505,
            inventoryItemId = 404,
            batchNumber = "CIP-01",
            stockQuantity = 50,
            expiryDate = now + 1000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-main",
            globalId = "g-cip-01"
        )
        val batch2 = InventoryBatch(
            id = 506,
            inventoryItemId = 404,
            batchNumber = "CIP-02",
            stockQuantity = 50,
            expiryDate = now + 2000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-main",
            globalId = "g-cip-02"
        )
        repository.insertInventoryBatch(batch1)
        repository.insertInventoryBatch(batch2)

        // Quarantine / Recall batch2
        val quarantinedBatch2 = batch2.copy(status = BatchStatus.QUARANTINED)
        val ledger = InventoryLedgerEntry(
            inventoryItemId = 404,
            itemName = item.name,
            batchNumber = "CIP-02",
            transactionType = "QUARANTINE",
            debitAccount = "QUARANTINE_HOLD",
            creditAccount = "INVENTORY",
            quantity = 50,
            unitPrice = 120.0,
            totalValue = 6000.0,
            referenceId = "QR-404",
            actorName = "Pharmacist",
            timestamp = now
        )
        val outbox = SyncOutboxRecord(
            branchId = "branch-main",
            entityType = "INVENTORY",
            entityId = "404",
            operationType = "UPSERT",
            payloadJson = "{\"action\": \"quarantine\"}",
            originatingUserUid = "test-user-uid"
        )

        repository.executeInventoryBatchMutationTransaction(
            updatedItem = item,
            updatedBatches = listOf(quarantinedBatch2),
            ledgerEntry = ledger,
            outboxRecord = outbox
        )

        val retrievedItem = database.pharmacyDao().getInventoryItemById(404)
        // Only active batch1 (qty 50) counts toward available item stockQuantity
        assertEquals(50, retrievedItem!!.stockQuantity)
    }

    @Test
    fun testExistingBatchWithZeroInventoryItemIdRejection() = runBlocking {
        // TEST 6: Existing batch (id != 0) with inventoryItemId == 0 is rejected rather than silently reassigned
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 405,
            name = "Azithromycin",
            dosage = "250mg",
            category = "General",
            stockQuantity = 30,
            minRequiredStock = 5,
            branchId = "branch-main",
            originatingUserUid = "test-user-uid"
        )
        repository.insertInventoryItem(item)

        // Existing batch object with id = 999 but inventoryItemId = 0
        val invalidExistingBatch = InventoryBatch(
            id = 999,
            inventoryItemId = 0,
            batchNumber = "AZM-01",
            stockQuantity = 25,
            expiryDate = now + 1000000L,
            status = BatchStatus.ACTIVE
        )

        val ledger = InventoryLedgerEntry(
            inventoryItemId = 405,
            itemName = item.name,
            batchNumber = "AZM-01",
            transactionType = "ADJUSTMENT",
            debitAccount = "INVENTORY",
            creditAccount = "GAIN",
            quantity = 5,
            unitPrice = 500.0,
            totalValue = 2500.0,
            referenceId = "TEST-ZERO-ID",
            actorName = "Tester",
            timestamp = now
        )
        val outbox = SyncOutboxRecord(
            branchId = "branch-main",
            entityType = "INVENTORY",
            entityId = "405",
            operationType = "UPSERT",
            payloadJson = "{}",
            originatingUserUid = "test-user-uid"
        )

        var thrown = false
        try {
            repository.executeInventoryBatchMutationTransaction(
                updatedItem = item,
                updatedBatches = listOf(invalidExistingBatch),
                ledgerEntry = ledger,
                outboxRecord = outbox
            )
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("Expected IllegalArgumentException when existing batch has inventoryItemId == 0", thrown)
    }

    @Test
    fun testBlankOutboxBranchIdRollback() = runBlocking {
        // TEST 9: Blank outbox branchId causes complete transaction rollback
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 406,
            name = "Omeprazole",
            dosage = "20mg",
            category = "General",
            stockQuantity = 40,
            minRequiredStock = 5,
            branchId = "branch-main",
            originatingUserUid = "test-user-uid"
        )
        repository.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 507,
            inventoryItemId = 406,
            batchNumber = "OMP-01",
            stockQuantity = 40,
            expiryDate = now + 1000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-main",
            globalId = "g-omp-01"
        )
        repository.insertInventoryBatch(batch)

        val modifiedBatch = batch.copy(stockQuantity = 30)
        val ledger = InventoryLedgerEntry(
            inventoryItemId = 406,
            itemName = item.name,
            batchNumber = "OMP-01",
            transactionType = "DISPENSE",
            debitAccount = "COGS",
            creditAccount = "INVENTORY",
            quantity = 10,
            unitPrice = 50.0,
            totalValue = 500.0,
            referenceId = "REF-BLANK-BRANCH",
            actorName = "Tester",
            timestamp = now
        )
        val invalidOutbox = SyncOutboxRecord(
            branchId = "   ", // BLANK BRANCH ID
            entityType = "INVENTORY",
            entityId = "406",
            operationType = "UPSERT",
            payloadJson = "{\"stock\": 30}",
            originatingUserUid = "test-user-uid"
        )

        var thrown = false
        try {
            repository.executeInventoryBatchMutationTransaction(
                updatedItem = item,
                updatedBatches = listOf(modifiedBatch),
                ledgerEntry = ledger,
                outboxRecord = invalidOutbox
            )
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("Expected IllegalArgumentException for blank branchId", thrown)

        // Verify complete rollback: item and batch stock remain 40
        val retrievedItem = database.pharmacyDao().getInventoryItemById(406)
        assertEquals(40, retrievedItem!!.stockQuantity)
        val retrievedBatch = repository.getBatchesForItem(406).first()[0]
        assertEquals(40, retrievedBatch.stockQuantity)
    }

    @Test
    fun testBlankOutboxOriginatingUserUidRollback() = runBlocking {
        // TEST 10: Blank outbox originatingUserUid causes complete transaction rollback
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 407,
            name = "Amlodipine",
            dosage = "10mg",
            category = "General",
            stockQuantity = 30,
            minRequiredStock = 5,
            branchId = "branch-main",
            originatingUserUid = "test-user-uid"
        )
        repository.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 508,
            inventoryItemId = 407,
            batchNumber = "AML-01",
            stockQuantity = 30,
            expiryDate = now + 1000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-main",
            globalId = "g-aml-01"
        )
        repository.insertInventoryBatch(batch)

        val modifiedBatch = batch.copy(stockQuantity = 20)
        val ledger = InventoryLedgerEntry(
            inventoryItemId = 407,
            itemName = item.name,
            batchNumber = "AML-01",
            transactionType = "DISPENSE",
            debitAccount = "COGS",
            creditAccount = "INVENTORY",
            quantity = 10,
            unitPrice = 50.0,
            totalValue = 500.0,
            referenceId = "REF-BLANK-UID",
            actorName = "Tester",
            timestamp = now
        )
        val invalidOutbox = SyncOutboxRecord(
            branchId = "branch-main",
            entityType = "INVENTORY",
            entityId = "407",
            operationType = "UPSERT",
            payloadJson = "{\"stock\": 20}",
            originatingUserUid = "" // BLANK UID
        )

        var thrown = false
        try {
            repository.executeInventoryBatchMutationTransaction(
                updatedItem = item,
                updatedBatches = listOf(modifiedBatch),
                ledgerEntry = ledger,
                outboxRecord = invalidOutbox
            )
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("Expected IllegalArgumentException for blank originatingUserUid", thrown)

        // Verify complete rollback
        val retrievedItem = database.pharmacyDao().getInventoryItemById(407)
        assertEquals(30, retrievedItem!!.stockQuantity)
    }

    @Test
    fun testMalformedOutboxJsonRollback() = runBlocking {
        // TEST 11: Malformed outbox JSON causes complete transaction rollback
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 408,
            name = "Losartan",
            dosage = "50mg",
            category = "General",
            stockQuantity = 50,
            minRequiredStock = 5,
            branchId = "branch-main",
            originatingUserUid = "test-user-uid"
        )
        repository.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 509,
            inventoryItemId = 408,
            batchNumber = "LOS-01",
            stockQuantity = 50,
            expiryDate = now + 1000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-main",
            globalId = "g-los-01"
        )
        repository.insertInventoryBatch(batch)

        val modifiedBatch = batch.copy(stockQuantity = 25)
        val ledger = InventoryLedgerEntry(
            inventoryItemId = 408,
            itemName = item.name,
            batchNumber = "LOS-01",
            transactionType = "DISPENSE",
            debitAccount = "COGS",
            creditAccount = "INVENTORY",
            quantity = 25,
            unitPrice = 40.0,
            totalValue = 1000.0,
            referenceId = "REF-MALFORMED-JSON",
            actorName = "Tester",
            timestamp = now
        )
        val invalidOutbox = SyncOutboxRecord(
            branchId = "branch-main",
            entityType = "INVENTORY",
            entityId = "408",
            operationType = "UPSERT",
            payloadJson = "{ not a valid json ::: }", // MALFORMED JSON
            originatingUserUid = "test-user-uid"
        )

        var thrown = false
        try {
            repository.executeInventoryBatchMutationTransaction(
                updatedItem = item,
                updatedBatches = listOf(modifiedBatch),
                ledgerEntry = ledger,
                outboxRecord = invalidOutbox
            )
        } catch (e: Exception) {
            thrown = true
        }
        assertTrue("Expected Exception for malformed outbox JSON", thrown)

        // Verify complete rollback
        val retrievedItem = database.pharmacyDao().getInventoryItemById(408)
        assertEquals(50, retrievedItem!!.stockQuantity)
    }

    @Test
    fun testCheckoutTransactionAtomicityAndRollUp() = runBlocking {
        // Checkout transaction verification
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 409,
            name = "Paracetamol Syrup",
            dosage = "120mg/5ml",
            category = "General",
            stockQuantity = 60,
            minRequiredStock = 10,
            branchId = "branch-main",
            originatingUserUid = "test-user-uid"
        )
        repository.insertInventoryItem(item)

        val batch1 = InventoryBatch(
            id = 510,
            inventoryItemId = 409,
            batchNumber = "PARA-SYR-01",
            stockQuantity = 30,
            expiryDate = now + 1000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-main",
            globalId = "g-para-syr-01"
        )
        val batch2 = InventoryBatch(
            id = 511,
            inventoryItemId = 409,
            batchNumber = "PARA-SYR-02",
            stockQuantity = 30,
            expiryDate = now + 2000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-main",
            globalId = "g-para-syr-02"
        )
        repository.insertInventoryBatch(batch1)
        repository.insertInventoryBatch(batch2)

        val sale = MedicationSale(
            id = 409,
            productName = "Paracetamol Syrup",
            quantitySold = 15,
            salePrice = 500.0,
            batchNumber = "PARA-SYR-01",
            dateSold = now,
            clientTransactionId = "SALE-409",
            branchId = "branch-main",
            originatingUserUid = "test-user-uid"
        )
        val ledger = InventoryLedgerEntry(
            inventoryItemId = 409,
            itemName = item.name,
            batchNumber = "PARA-SYR-01",
            transactionType = "SALE",
            debitAccount = "CASH",
            creditAccount = "INVENTORY",
            quantity = 15,
            unitPrice = 500.0,
            totalValue = 7500.0,
            referenceId = "SALE-409",
            actorName = "Cashier",
            timestamp = now
        )
        val outbox = SyncOutboxRecord(
            branchId = "branch-main",
            entityType = "MEDICATION_SALE",
            entityId = "SALE-409",
            operationType = "CREATE",
            payloadJson = "{\"saleId\": \"SALE-409\"}",
            originatingUserUid = "test-user-uid"
        )

        val updatedBatch1 = batch1.copy(stockQuantity = 15) // 30 - 15 = 15
        repository.executeCheckoutTransaction(
            updatedItem = item,
            updatedBatches = listOf(updatedBatch1),
            sale = sale,
            ledgerEntry = ledger,
            outboxRecord = outbox
        )

        // Item total should be 15 + 30 = 45
        val retrievedItem = database.pharmacyDao().getInventoryItemById(409)
        assertEquals(45, retrievedItem!!.stockQuantity)

        val batches = repository.getBatchesForItem(409).first()
        assertEquals(15, batches.find { it.id == 510 }!!.stockQuantity)
        assertEquals(30, batches.find { it.id == 511 }!!.stockQuantity)

        val retrievedSales = repository.allMedicationSales.first()
        assertTrue(retrievedSales.any { it.clientTransactionId == "SALE-409" })
    }

    @Test
    fun testCrossBranchAndLineageValidationFailures() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 410,
            name = "Amoxicillin 500mg",
            dosage = "500mg",
            category = "Antibiotic",
            stockQuantity = 20,
            minRequiredStock = 5,
            branchId = "branch-lagos",
            originatingUserUid = "user-1"
        )
        repository.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 512,
            inventoryItemId = 410,
            batchNumber = "AMOX-01",
            stockQuantity = 20,
            expiryDate = now + 1000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-lagos",
            globalId = "g-amox-01"
        )
        repository.insertInventoryBatch(batch)

        // 1. Cross-branch item mutation fails
        val crossBranchItem = item.copy(branchId = "branch-abuja")
        val validLedger = InventoryLedgerEntry(
            inventoryItemId = 410,
            itemName = item.name,
            batchNumber = "AMOX-01",
            transactionType = "STOCK_ADJUSTMENT",
            debitAccount = "ADJUSTMENT",
            creditAccount = "INVENTORY",
            quantity = 5,
            timestamp = now,
            branchId = "branch-lagos"
        )
        val validOutbox = SyncOutboxRecord(
            branchId = "branch-lagos",
            entityType = "INVENTORY",
            entityId = "410",
            operationType = "UPSERT",
            payloadJson = "{\"id\": 410}",
            originatingUserUid = "user-1"
        )

        var thrown = false
        try {
            repository.executeInventoryBatchMutationTransaction(
                updatedItem = crossBranchItem,
                updatedBatches = listOf(batch.copy(stockQuantity = 15)),
                ledgerEntry = validLedger,
                outboxRecord = validOutbox
            )
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("Cross branch item mutation should throw", thrown)

        // 2. Blank branchId fails
        thrown = false
        try {
            repository.executeInventoryBatchMutationTransaction(
                updatedItem = item.copy(branchId = ""),
                updatedBatches = listOf(batch.copy(stockQuantity = 15)),
                ledgerEntry = validLedger,
                outboxRecord = validOutbox
            )
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("Blank item branchId should throw", thrown)

        // 3. Ledger belonging to another InventoryItem fails
        val mismatchItemLedger = validLedger.copy(inventoryItemId = 999)
        thrown = false
        try {
            repository.executeInventoryBatchMutationTransaction(
                updatedItem = item,
                updatedBatches = listOf(batch.copy(stockQuantity = 15)),
                ledgerEntry = mismatchItemLedger,
                outboxRecord = validOutbox
            )
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("Ledger with mismatched itemId should throw", thrown)

        // 4. Ledger belonging to another branch fails
        val mismatchBranchLedger = validLedger.copy(branchId = "branch-abuja")
        thrown = false
        try {
            repository.executeInventoryBatchMutationTransaction(
                updatedItem = item,
                updatedBatches = listOf(batch.copy(stockQuantity = 15)),
                ledgerEntry = mismatchBranchLedger,
                outboxRecord = validOutbox
            )
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("Ledger with mismatched branchId should throw", thrown)

        // 5. Outbox belonging to another branch fails
        val mismatchBranchOutbox = validOutbox.copy(branchId = "branch-abuja")
        thrown = false
        try {
            repository.executeInventoryBatchMutationTransaction(
                updatedItem = item,
                updatedBatches = listOf(batch.copy(stockQuantity = 15)),
                ledgerEntry = validLedger,
                outboxRecord = mismatchBranchOutbox
            )
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("Outbox with mismatched branchId should throw", thrown)

        // 6. Non-existent target item in DB fails
        val nonExistentItem = item.copy(id = 9999)
        thrown = false
        try {
            repository.executeInventoryBatchMutationTransaction(
                updatedItem = nonExistentItem,
                updatedBatches = listOf(batch.copy(inventoryItemId = 9999)),
                ledgerEntry = validLedger.copy(inventoryItemId = 9999),
                outboxRecord = validOutbox
            )
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("Non-existent target item in DB should throw", thrown)

        // 7. Initial stock intake branch mismatch fails
        thrown = false
        try {
            repository.executeInitialStockIntakeTransaction(
                item = InventoryItem(
                    name = "New Drug",
                    dosage = "10mg",
                    category = "Gen",
                    stockQuantity = 10,
                    minRequiredStock = 2,
                    branchId = "branch-lagos"
                ),
                initialBatch = InventoryBatch(
                    inventoryItemId = 0,
                    batchNumber = "B1",
                    stockQuantity = 10,
                    expiryDate = now,
                    price = 100.0,
                    costPrice = 80.0,
                    receivedAt = now
                ),
                ledgerEntry = validLedger,
                outboxRecord = validOutbox.copy(branchId = "branch-kano")
            )
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("Initial stock intake with mismatched outbox branch should throw", thrown)
    }
}
