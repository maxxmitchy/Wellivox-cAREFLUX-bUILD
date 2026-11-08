package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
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
class MultiBatchInventoryOutboxRegressionTest {

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var repository: PharmacyRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("cached_branch_id", "branch-alpha")
            .putString("cached_uid", "user-uid-001")
            .commit()
        database = PharmacyDatabase.getDatabase(context as Application)
        runBlocking {
            database.pharmacyDao().clearAllData()
            database.pharmacyDao().clearSyncOutbox()
        }
        repository = PharmacyRepository(database.pharmacyDao())
    }

    @After
    fun tearDown() {
        runBlocking {
            database.pharmacyDao().clearAllData()
            database.pharmacyDao().clearSyncOutbox()
        }
    }

    @Test
    fun batchMutationCreatesAuthoritativeBatchOutboxWithRealIdentity() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 9101,
            name = "Paracetamol",
            dosage = "500mg",
            stockQuantity = 100,
            minRequiredStock = 10,
            category = "Analgesic",
            canonicalProductId = "canonical-paracetamol-500",
            branchId = "branch-alpha",
            originatingUserUid = "user-uid-001"
        )
        val batch = InventoryBatch(
            id = 91011,
            inventoryItemId = 9101,
            batchNumber = "PARA-LOT-A",
            stockQuantity = 100,
            expiryDate = now + 90L * 24 * 60 * 60 * 1000,
            price = 100.0,
            costPrice = 70.0,
            status = BatchStatus.ACTIVE,
            branchId = "branch-alpha",
            globalId = "batch-global-91011",
            originatingUserUid = "user-uid-001"
        )
        repository.insertInventoryItem(item)
        repository.insertInventoryBatch(batch)

        val ledger = InventoryLedgerEntry(
            inventoryItemId = item.id,
            itemName = item.name,
            batchNumber = batch.batchNumber,
            transactionType = "STOCK_ADJUSTMENT",
            debitAccount = "BRANCH:branch-alpha",
            creditAccount = "ADJUSTMENT:count",
            quantity = 10,
            unitPrice = batch.price,
            totalValue = 1000.0,
            referenceId = "ADJ_9101_1",
            actorName = "Tester",
            timestamp = now,
            branchId = "branch-alpha"
        )
        val outbox = SyncOutboxRecord(
            branchId = "branch-alpha",
            entityType = "INVENTORY",
            entityId = item.id.toString(),
            operationType = "UPSERT",
            payloadJson = JSONObject(mapOf(
                "id" to item.id,
                "name" to item.name,
                "stockQuantity" to 90,
                "lastUpdated" to now,
                "branchId" to "branch-alpha"
            )).toString(),
            originatingUserUid = "user-uid-001"
        )

        repository.executeInventoryBatchMutationTransaction(
            updatedItem = item.copy(stockQuantity = 90, lastUpdated = now),
            updatedBatches = listOf(batch.copy(stockQuantity = 90)),
            ledgerEntry = ledger,
            outboxRecord = outbox
        )

        val parentOutbox = database.pharmacyDao().getPendingOutboxRecords()
            .firstOrNull { it.entityType == "INVENTORY" }
        assertNotNull("Parent inventory mutation must retain canonical catalogue identity", parentOutbox)
        assertEquals(
            "canonical-paracetamol-500",
            JSONObject(parentOutbox!!.payloadJson).getString("canonicalProductId")
        )

        val batchOutbox = database.pharmacyDao().getPendingOutboxRecords()
            .firstOrNull { it.entityType == "INVENTORY_BATCH" }
        assertNotNull("Physical batch mutation must create a batch-specific outbox", batchOutbox)
        assertEquals("batch-global-91011", batchOutbox!!.entityId)
        val payload = JSONObject(batchOutbox.payloadJson)
        assertEquals("batch-global-91011", payload.getString("globalId"))
        assertEquals(91011, payload.getInt("id"))
        assertEquals(90, payload.getInt("stockQuantity"))
        assertEquals("branch-alpha", payload.getString("branchId"))
    }

    @Test
    fun multiBatchCheckoutPersistsFefoAllocationsAndSyncsBatchIdentity() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 9201,
            name = "Amoxicillin",
            dosage = "500mg",
            stockQuantity = 90,
            minRequiredStock = 10,
            category = "Antibiotic",
            price = 50.0,
            branchId = "branch-alpha",
            originatingUserUid = "user-uid-001"
        )
        val batchA = InventoryBatch(
            id = 92011,
            inventoryItemId = 9201,
            batchNumber = "AMX-LOT-A",
            stockQuantity = 50,
            expiryDate = now + 10L * 24 * 60 * 60 * 1000,
            price = 50.0,
            costPrice = 30.0,
            status = BatchStatus.ACTIVE,
            branchId = "branch-alpha",
            globalId = "batch-global-92011",
            originatingUserUid = "user-uid-001"
        )
        val batchB = batchA.copy(
            id = 92012,
            batchNumber = "AMX-LOT-B",
            stockQuantity = 40,
            expiryDate = now + 90L * 24 * 60 * 60 * 1000,
            globalId = "batch-global-92012"
        )
        repository.insertInventoryItem(item)
        repository.insertInventoryBatch(batchA)
        repository.insertInventoryBatch(batchB)

        val txId = "SALE_branch-alpha_BATCH_TEST"
        val allocations = listOf(
            SaleLineBatchAllocation(
                inventoryItemId = item.id,
                inventoryBatchId = batchA.id,
                batchGlobalId = batchA.globalId,
                batchNumberSnapshot = batchA.batchNumber,
                quantity = 50,
                unitCost = batchA.costPrice,
                branchId = "branch-alpha"
            ),
            SaleLineBatchAllocation(
                inventoryItemId = item.id,
                inventoryBatchId = batchB.id,
                batchGlobalId = batchB.globalId,
                batchNumberSnapshot = batchB.batchNumber,
                quantity = 10,
                unitCost = batchB.costPrice,
                branchId = "branch-alpha"
            )
        )
        val line = SaleLineItem(
            clientTransactionId = txId,
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 60,
            unitPrice = 50.0,
            unitCost = 30.0,
            lineTotal = 3000.0,
            branchId = "branch-alpha"
        )
        val sale = SaleTransaction(
            clientTransactionId = txId,
            branchId = "branch-alpha",
            subtotal = 3000.0,
            grandTotal = 3000.0,
            originatingUserUid = "user-uid-001"
        )
        val lineOutbox = SyncOutboxRecord(
            branchId = "branch-alpha",
            entityType = "SALE_LINE_ITEM",
            entityId = "${txId}_${item.id}",
            operationType = "UPSERT",
            payloadJson = JSONObject(mapOf(
                "clientTransactionId" to txId,
                "inventoryItemId" to item.id,
                "quantity" to 60,
                "branchId" to "branch-alpha"
            )).toString(),
            clientTransactionId = txId,
            originatingUserUid = "user-uid-001"
        )
        val txOutbox = SyncOutboxRecord(
            branchId = "branch-alpha",
            entityType = "SALE_TRANSACTION",
            entityId = txId,
            operationType = "UPSERT",
            payloadJson = JSONObject(mapOf(
                "clientTransactionId" to txId,
                "branchId" to "branch-alpha",
                "grandTotal" to 3000.0
            )).toString(),
            clientTransactionId = txId,
            originatingUserUid = "user-uid-001"
        )
        val ledger = InventoryLedgerEntry(
            inventoryItemId = item.id,
            itemName = item.name,
            batchNumber = batchA.batchNumber,
            transactionType = "SALE",
            debitAccount = "CUSTOMER:Walk-in Patient",
            creditAccount = "BRANCH:branch-alpha",
            quantity = 60,
            unitPrice = 50.0,
            totalValue = 3000.0,
            referenceId = txId,
            actorName = "Tester",
            timestamp = now,
            branchId = "branch-alpha"
        )

        repository.executeMultiItemCheckoutTransaction(
            saleTransaction = sale,
            saleLinesWithAllocations = listOf(line to allocations),
            updatedBatches = listOf(
                batchA.copy(stockQuantity = 0),
                batchB.copy(stockQuantity = 30)
            ),
            ledgerEntries = listOf(ledger),
            outboxRecords = listOf(lineOutbox, txOutbox)
        )

        assertEquals(0, database.pharmacyDao().getBatchById(batchA.id)!!.stockQuantity)
        assertEquals(30, database.pharmacyDao().getBatchById(batchB.id)!!.stockQuantity)
        assertEquals(30, repository.getInventoryItemById(item.id)!!.stockQuantity)

        val batchOutboxes = database.pharmacyDao().getPendingOutboxRecords()
            .filter { it.entityType == "INVENTORY_BATCH" }
        assertEquals(2, batchOutboxes.size)
        assertTrue(batchOutboxes.any { it.entityId == batchA.globalId && JSONObject(it.payloadJson).getInt("stockQuantity") == 0 })
        assertTrue(batchOutboxes.any { it.entityId == batchB.globalId && JSONObject(it.payloadJson).getInt("stockQuantity") == 30 })

        val lineRemoteOutbox = database.pharmacyDao().getPendingOutboxRecords()
            .first { it.entityType == "SALE_LINE_ITEM" }
        val remoteLine = JSONObject(lineRemoteOutbox.payloadJson)
        val remoteAllocations = remoteLine.getJSONArray("batchAllocations")
        assertEquals(2, remoteAllocations.length())
        assertEquals(batchA.globalId, remoteAllocations.getJSONObject(0).getString("batchGlobalId"))
        assertEquals(50, remoteAllocations.getJSONObject(0).getInt("quantity"))
        assertEquals(batchB.globalId, remoteAllocations.getJSONObject(1).getString("batchGlobalId"))
        assertEquals(10, remoteAllocations.getJSONObject(1).getInt("quantity"))
    }
    @Test
    fun checkoutRejectsStaleBatchMutationInsteadOfSilentlyOverwritingStock() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 9301,
            name = "Metformin",
            dosage = "500mg",
            stockQuantity = 100,
            minRequiredStock = 10,
            category = "Antidiabetic",
            price = 20.0,
            branchId = "branch-alpha",
            originatingUserUid = "user-uid-001"
        )
        val batch = InventoryBatch(
            id = 93011,
            inventoryItemId = 9301,
            batchNumber = "MET-LOT-A",
            stockQuantity = 100,
            expiryDate = now + 30L * 24 * 60 * 60 * 1000,
            price = 20.0,
            costPrice = 12.0,
            status = BatchStatus.ACTIVE,
            branchId = "branch-alpha",
            globalId = "batch-global-93011",
            originatingUserUid = "user-uid-001"
        )
        repository.insertInventoryItem(item)
        repository.insertInventoryBatch(batch)

        val txId = "SALE_branch-alpha_STALE_BATCH_TEST"
        val allocation = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = batch.globalId,
            batchNumberSnapshot = batch.batchNumber,
            quantity = 20,
            unitCost = batch.costPrice,
            branchId = "branch-alpha"
        )
        val line = SaleLineItem(
            clientTransactionId = txId,
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 20,
            unitPrice = 20.0,
            unitCost = 12.0,
            lineTotal = 400.0,
            branchId = "branch-alpha"
        )
        val sale = SaleTransaction(
            clientTransactionId = txId,
            branchId = "branch-alpha",
            subtotal = 400.0,
            grandTotal = 400.0,
            originatingUserUid = "user-uid-001"
        )
        val ledger = InventoryLedgerEntry(
            inventoryItemId = item.id,
            itemName = item.name,
            batchNumber = batch.batchNumber,
            transactionType = "SALE",
            debitAccount = "CUSTOMER:Walk-in Patient",
            creditAccount = "BRANCH:branch-alpha",
            quantity = 20,
            unitPrice = 20.0,
            totalValue = 400.0,
            referenceId = txId,
            actorName = "Tester",
            timestamp = now,
            branchId = "branch-alpha"
        )
        val outbox = SyncOutboxRecord(
            branchId = "branch-alpha",
            entityType = "SALE_LINE_ITEM",
            entityId = "${txId}_${item.id}",
            operationType = "UPSERT",
            payloadJson = JSONObject(mapOf("clientTransactionId" to txId, "branchId" to "branch-alpha")).toString(),
            clientTransactionId = txId,
            originatingUserUid = "user-uid-001"
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.executeMultiItemCheckoutTransaction(
                    saleTransaction = sale,
                    saleLinesWithAllocations = listOf(line to listOf(allocation)),
                    // Correct post-sale stock is 80; 70 is a stale/inconsistent mutation.
                    updatedBatches = listOf(batch.copy(stockQuantity = 70)),
                    ledgerEntries = listOf(ledger),
                    outboxRecords = listOf(outbox)
                )
            }
        }

        assertEquals(100, repository.getInventoryItemById(item.id)!!.stockQuantity)
        assertEquals(100, database.pharmacyDao().getBatchById(batch.id)!!.stockQuantity)
        assertNull(database.pharmacyDao().getSaleTransactionByClientTransactionId(txId))
    }

    @Test
    fun quarantineMutationPublishesBatchAndRecalculatesSaleableParentStock() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 9401,
            globalId = "inventory-global-9401",
            name = "Cetirizine",
            dosage = "10mg",
            stockQuantity = 50,
            minRequiredStock = 5,
            category = "Antihistamine",
            price = 25.0,
            branchId = "branch-alpha",
            originatingUserUid = "user-uid-001"
        )
        val quarantinedBatch = InventoryBatch(
            id = 94011,
            inventoryItemId = item.id,
            inventoryItemGlobalId = item.globalId,
            batchNumber = "CET-LOT-A",
            stockQuantity = 40,
            expiryDate = now + 60L * 24 * 60 * 60 * 1000,
            price = 25.0,
            status = BatchStatus.ACTIVE,
            branchId = "branch-alpha",
            globalId = "batch-global-94011",
            originatingUserUid = "user-uid-001"
        )
        val saleableBatch = quarantinedBatch.copy(
            id = 94012,
            batchNumber = "CET-LOT-B",
            stockQuantity = 10,
            globalId = "batch-global-94012"
        )
        repository.insertInventoryItem(item)
        repository.insertInventoryBatch(quarantinedBatch)
        repository.insertInventoryBatch(saleableBatch)
        val taskId = database.pharmacyDao().insertOperationTask(
            OperationTask(
                title = "Quarantine Cetirizine batch",
                description = "Quarantine batch after verification",
                urgency = "High",
                category = "Manual",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = item.id,
                inventoryItemGlobalId = item.globalId,
                taskType = "QUARANTINE",
                inventoryBatchId = quarantinedBatch.id,
                inventoryBatchGlobalId = quarantinedBatch.globalId,
                taskGlobalId = "task-global-9401"
            )
        ).toInt()

        assertTrue(
            database.pharmacyDao().executeQuarantineTaskAuthoritativeTransaction(
                taskId = taskId,
                targetItemId = item.id,
                branchId = "branch-alpha",
                actorName = "Tester",
                actorUid = "user-uid-001",
                targetBatchId = quarantinedBatch.id,
                targetBatchGlobalId = quarantinedBatch.globalId,
                verificationNotes = "Verified quarantine",
                verificationChannel = "TEST"
            )
        )

        val persistedBatch = database.pharmacyDao().getBatchById(quarantinedBatch.id)!!
        assertEquals(BatchStatus.QUARANTINED, persistedBatch.status)
        assertEquals(10, repository.getInventoryItemById(item.id)!!.stockQuantity)

        val batchOutbox = database.pharmacyDao().getPendingOutboxRecords()
            .firstOrNull { it.entityType == "INVENTORY_BATCH" && it.entityId == quarantinedBatch.globalId }
        assertNotNull("Quarantine must enqueue the changed batch for remote sync", batchOutbox)
        assertEquals(BatchStatus.QUARANTINED, JSONObject(batchOutbox!!.payloadJson).getString("status"))
        assertEquals(40, JSONObject(batchOutbox.payloadJson).getInt("stockQuantity"))
    }

}
