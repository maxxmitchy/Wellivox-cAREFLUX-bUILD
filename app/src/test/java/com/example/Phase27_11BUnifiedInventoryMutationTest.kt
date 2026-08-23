package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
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
            status = BatchStatus.ACTIVE
        )
        val batch2 = InventoryBatch(
            id = 2,
            inventoryItemId = 201,
            batchNumber = "LOT-AMX-002",
            stockQuantity = 40,
            expiryDate = now + 200000000L,
            price = 250.0,
            costPrice = 180.0,
            status = BatchStatus.ACTIVE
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
        assertEquals(1, outboxRecords.size)
        assertEquals("INVENTORY", outboxRecords[0].entityType)
        assertEquals("201", outboxRecords[0].entityId)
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
            status = BatchStatus.ACTIVE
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
        assertEquals(1, outboxRecords.size)
        assertEquals(insertedId.toString(), outboxRecords[0].entityId)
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
            status = BatchStatus.ACTIVE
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
            stockQuantity = 20,
            minRequiredStock = 5,
            branchId = "branch-main",
            originatingUserUid = "test-user-uid"
        )
        val itemB = InventoryItem(
            id = 302,
            name = "Item B",
            dosage = "20mg",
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
            status = BatchStatus.ACTIVE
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
}
