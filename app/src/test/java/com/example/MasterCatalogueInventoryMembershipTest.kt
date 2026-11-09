package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.CanonicalProduct
import com.example.data.InventoryItem
import com.example.data.InventoryBatch
import com.example.data.InventoryLedgerEntry
import com.example.data.BatchStatus
import com.example.data.PharmacyDatabase
import com.example.data.PharmacyRepository
import com.example.data.sync.SyncOutboxRecord
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.RobolectricTestRunner
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class MasterCatalogueInventoryMembershipTest {
    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var repository: PharmacyRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        database = PharmacyDatabase.getDatabase(context)
        runBlocking {
            database.pharmacyDao().clearAllData()
            database.pharmacyDao().clearSyncOutbox()
        }
        repository = PharmacyRepository(database.pharmacyDao())
    }

    @After
    fun tearDown() = runBlocking {
        database.pharmacyDao().clearAllData()
        database.pharmacyDao().clearSyncOutbox()
    }

    @Test
    fun zeroStockCatalogueMembershipWithoutBatchDoesNotRequirePhysicalVerification() {
        assertEquals(false, com.example.ui.shouldCreatePhysicalLowStockVerification(0, false))
        assertEquals(true, com.example.ui.shouldCreatePhysicalLowStockVerification(0, true))
        assertEquals(false, com.example.ui.shouldCreatePhysicalLowStockVerification(4, false))
        assertEquals(true, com.example.ui.shouldCreatePhysicalLowStockVerification(4, true))
    }

    @Test
    fun importCreatesZeroStockMembershipAndIsIdempotent() = runBlocking {
        val product = CanonicalProduct(id = "CP-TEST-001", name = "Test Product", dosage = "10mg", category = "Test", unitForm = "Tablet", brand = "Test Brand")
        val item = InventoryItem(
            name = product.name,
            dosage = product.dosage,
            stockQuantity = 99,
            minRequiredStock = product.minStockThreshold,
            category = product.category,
            price = 9999.0,
            batchNumber = "MUST-NOT-CARRY",
            canonicalProductId = product.id,
            branchId = "branch-test",
            originatingUserUid = "user-test"
        )
        val outbox = SyncOutboxRecord(
            branchId = "branch-test",
            entityType = "INVENTORY",
            entityId = item.globalId,
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = "CATALOGUE_IMPORT_TEST_1",
            originatingUserUid = "user-test"
        )

        val inserted = repository.importCanonicalProductsTransaction(listOf(item), listOf(outbox))
        assertEquals(1, inserted.size)
        val stored = repository.getInventoryItemByCanonicalProductIdAndBranch(product.id, "branch-test")
        assertNotNull(stored)
        assertEquals(0, stored!!.stockQuantity)
        assertEquals(0.0, stored.price, 0.0)
        assertEquals("", stored.batchNumber)

        val second = repository.importCanonicalProductsTransaction(listOf(item.copy(globalId = "different")), listOf(outbox.copy(clientTransactionId = "CATALOGUE_IMPORT_TEST_2")))
        assertEquals(0, second.size)
    }

    @Test
    fun firstStockReceiptCreatesRealBatchForZeroStockCatalogueMembership() = runBlocking {
        val product = CanonicalProduct(
            id = "CP-FIRST-RECEIPT-001",
            name = "First Receipt Product",
            dosage = "20mg",
            category = "Test",
            unitForm = "Capsule",
            brand = "Test Brand"
        )
        val membership = InventoryItem(
            name = product.name,
            dosage = product.dosage,
            stockQuantity = 0,
            minRequiredStock = 5,
            category = product.category,
            canonicalProductId = product.id,
            branchId = "branch-test",
            originatingUserUid = "user-test"
        )
        val initialOutbox = SyncOutboxRecord(
            branchId = "branch-test",
            entityType = "INVENTORY",
            entityId = membership.globalId,
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = "FIRST_RECEIPT_MEMBERSHIP",
            originatingUserUid = "user-test"
        )
        repository.importCanonicalProductsTransaction(listOf(membership), listOf(initialOutbox))
        val stored = repository.getInventoryItemByCanonicalProductIdAndBranch(product.id, "branch-test")!!
        assertEquals(0, stored.stockQuantity)
        assertEquals("", stored.batchNumber)

        val now = System.currentTimeMillis()
        val batchNumber = "REAL-BATCH-001"
        val receivedQuantity = 12
        val batch = InventoryBatch(
            inventoryItemId = stored.id,
            inventoryItemGlobalId = stored.globalId,
            batchNumber = batchNumber,
            stockQuantity = receivedQuantity,
            expiryDate = now + 365L * 24 * 60 * 60 * 1000,
            dateReceived = now,
            supplier = "Test Supplier",
            price = 100.0,
            costPrice = 70.0,
            receivedAt = now,
            status = BatchStatus.ACTIVE,
            branchId = "branch-test",
            version = 1L,
            updatedAt = now,
            originatingUserUid = "user-test",
            globalId = java.util.UUID.randomUUID().toString()
        )
        val updatedItem = stored.copy(
            stockQuantity = receivedQuantity,
            batchNumber = batchNumber,
            expiryDate = batch.expiryDate,
            price = batch.price,
            supplier = batch.supplier,
            lastUpdated = now
        )
        val ledger = InventoryLedgerEntry(
            inventoryItemId = stored.id,
            itemName = stored.name,
            batchNumber = batchNumber,
            transactionType = "PURCHASE",
            debitAccount = "INVENTORY:branch-test",
            creditAccount = "SUPPLIER:Test Supplier",
            quantity = receivedQuantity,
            unitPrice = batch.costPrice,
            totalValue = receivedQuantity * batch.costPrice,
            referenceId = "FIRST_RECEIPT_LEDGER_001",
            actorName = "Test Pharmacist",
            notes = "Regression test: first receipt from catalogue membership",
            timestamp = now,
            branchId = "branch-test"
        )
        val inventoryOutbox = SyncOutboxRecord(
            branchId = "branch-test",
            entityType = "INVENTORY",
            entityId = stored.globalId,
            operationType = "UPSERT",
            payloadJson = org.json.JSONObject(
                mapOf(
                    "id" to stored.id,
                    "globalId" to stored.globalId,
                    "name" to updatedItem.name,
                    "dosage" to updatedItem.dosage,
                    "stockQuantity" to receivedQuantity,
                    "batchNumber" to batchNumber,
                    "branchId" to "branch-test",
                    "originatingUserUid" to "user-test"
                )
            ).toString(),
            clientTransactionId = "FIRST_RECEIPT_TX_001",
            originatingUserUid = "user-test"
        )

        repository.executeInventoryBatchMutationTransaction(
            updatedItem = updatedItem,
            updatedBatches = listOf(batch),
            ledgerEntry = ledger,
            outboxRecord = inventoryOutbox
        )

        val saved = repository.getInventoryItemByCanonicalProductIdAndBranch(product.id, "branch-test")!!
        assertEquals(receivedQuantity, saved.stockQuantity)
        val savedBatches = repository.getBatchesForItemAndBranchDirect(saved.id, "branch-test")
        assertEquals(1, savedBatches.size)
        assertEquals(batchNumber, savedBatches.single().batchNumber)
        assertEquals(receivedQuantity, savedBatches.single().stockQuantity)
        assertTrue(database.pharmacyDao().getPendingOutboxRecords().any { it.entityType == "INVENTORY_BATCH" && it.entityId == batch.globalId })
    }

    @Test
    fun bulkRemovalDeletesCatalogueMembershipWithoutLeavingOutboxGap() = runBlocking {
        val item = InventoryItem(
            name = "Removable Product",
            dosage = "1mg",
            stockQuantity = 0,
            minRequiredStock = 1,
            category = "Test",
            canonicalProductId = "CP-REMOVE-001",
            branchId = "branch-test",
            originatingUserUid = "user-test"
        )
        val outbox = SyncOutboxRecord(
            branchId = "branch-test",
            entityType = "INVENTORY",
            entityId = item.globalId,
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = "CATALOGUE_IMPORT_TEST_3",
            originatingUserUid = "user-test"
        )
        repository.importCanonicalProductsTransaction(listOf(item), listOf(outbox))
        val stored = repository.getInventoryItemByCanonicalProductIdAndBranch("CP-REMOVE-001", "branch-test")!!
        repository.deleteInventoryItemsBulkTransaction(
            listOf(stored),
            listOf(outbox.copy(entityId = stored.globalId, operationType = "DELETE", clientTransactionId = "CATALOGUE_REMOVE_TEST_1"))
        )
        assertNull(repository.getInventoryItemByCanonicalProductIdAndBranch("CP-REMOVE-001", "branch-test"))
    }
}
