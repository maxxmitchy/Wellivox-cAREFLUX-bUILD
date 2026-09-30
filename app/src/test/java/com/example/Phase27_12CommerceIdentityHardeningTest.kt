package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
import com.example.ui.PharmacyViewModel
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
@Config(manifest = Config.NONE)
class Phase27_12CommerceIdentityHardeningTest {

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var repository: PharmacyRepository
    private lateinit var viewModel: PharmacyViewModel

    private val branchA = "BRANCH_LAGOS_MAIN"
    private val branchB = "BRANCH_ABUJA_MAIN"
    private val testUserUid = "USR_TEST_PHARMACIST_01"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("cached_branch_id", branchA)
            .putString("cached_uid", testUserUid)
            .commit()

        database = PharmacyDatabase.getDatabase(context as Application)
        dao = database.pharmacyDao()
        runBlocking {
            dao.clearAllData()
            dao.clearSyncOutbox()
            dao.clearSaleTransactions()
            dao.clearSaleLineItems()
            dao.clearSaleLineBatchAllocations()
        }
        repository = PharmacyRepository(dao)
        viewModel = PharmacyViewModel(context as Application)
    }

    @After
    fun tearDown() {
        runBlocking {
            dao.clearAllData()
            dao.clearSyncOutbox()
            dao.clearSaleTransactions()
            dao.clearSaleLineItems()
            dao.clearSaleLineBatchAllocations()
        }
    }

    private suspend fun seedItemAndBatch(
        itemId: Int = 101,
        branchId: String = branchA,
        globalId: String = UUID.randomUUID().toString(),
        stock: Int = 50,
        status: String = BatchStatus.ACTIVE,
        expiryDate: Long = System.currentTimeMillis() + 864000000L
    ): Pair<InventoryItem, InventoryBatch> {
        val item = InventoryItem(
            id = itemId,
            name = "Amoxicillin 500mg",
            dosage = "500mg",
            stockQuantity = stock,
            minRequiredStock = 10,
            category = "Antibiotics",
            price = 1500.0,
            expiryDate = expiryDate,
            batchNumber = "BATCH-$itemId",
            supplier = "PharmaCorp",
            unitForm = "Capsule",
            branchId = branchId,
            originatingUserUid = testUserUid,
            lastUpdated = System.currentTimeMillis()
        )
        dao.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = itemId * 10,
            inventoryItemId = itemId,
            batchNumber = "BATCH-$itemId",
            stockQuantity = stock,
            expiryDate = expiryDate,
            dateReceived = System.currentTimeMillis(),
            supplier = "PharmaCorp",
            price = 1500.0,
            costPrice = 1000.0,
            receivedAt = System.currentTimeMillis(),
            status = status,
            branchId = branchId,
            version = 1L,
            updatedAt = System.currentTimeMillis(),
            originatingUserUid = testUserUid,
            globalId = globalId
        )
        dao.insertInventoryBatch(batch)
        return Pair(item, batch)
    }

    // 1. checkout_fails_when_batch_globalId_is_blank
    @Test
    fun testCheckoutFailsWhenBatchGlobalIdIsBlank() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 1, globalId = "") // blank globalId in DB
        val txId = "TX_BLANK_GLOBAL_ID"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 1500.0,
            grandTotal = 1500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 1,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 1500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = "",
            batchNumberSnapshot = batch.batchNumber,
            quantity = 1,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("blank globalId") == true)
        }
        assertTrue("Checkout must fail closed when batch globalId is blank", failed)
    }

    // 2. checkout_fails_when_batch_branchId_is_blank
    @Test
    fun testCheckoutFailsWhenBatchBranchIdIsBlank() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 2, branchId = "")
        val txId = "TX_BLANK_BRANCH_ID"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 1500.0,
            grandTotal = 1500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 1,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 1500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = batch.globalId,
            batchNumberSnapshot = batch.batchNumber,
            quantity = 1,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
        }
        assertTrue("Checkout must fail closed when batch branchId is blank", failed)
    }

    // 3. checkout_fails_when_batch_branchId_mismatches_transaction_branchId
    @Test
    fun testCheckoutFailsWhenBatchBranchIdMismatchesTransactionBranchId() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 3, branchId = branchB)
        val txId = "TX_BRANCH_MISMATCH"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 1500.0,
            grandTotal = 1500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 1,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 1500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = batch.globalId,
            batchNumberSnapshot = batch.batchNumber,
            quantity = 1,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("branchId") == true)
        }
        assertTrue("Checkout must fail closed when batch branchId mismatches transaction branchId", failed)
    }

    // 4. checkout_fails_when_batch_belongs_to_different_inventoryItem
    @Test
    fun testCheckoutFailsWhenBatchBelongsToDifferentInventoryItem() = runBlocking {
        val (item1, _) = seedItemAndBatch(itemId = 4)
        val (_, batch2) = seedItemAndBatch(itemId = 5)
        val txId = "TX_ITEM_MISMATCH"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 1500.0,
            grandTotal = 1500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item1.id,
            productNameSnapshot = item1.name,
            quantity = 1,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 1500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item1.id,
            inventoryBatchId = batch2.id, // Batch 2 belongs to Item 5!
            batchGlobalId = batch2.globalId,
            batchNumberSnapshot = batch2.batchNumber,
            quantity = 1,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("inventoryItemId") == true)
        }
        assertTrue("Checkout must fail closed when batch belongs to different item", failed)
    }

    // 5. checkout_fails_when_inventoryItem_branchId_mismatches_transaction_branchId
    @Test
    fun testCheckoutFailsWhenInventoryItemBranchIdMismatchesTransactionBranchId() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 6, branchId = branchB)
        val txId = "TX_ITEM_BRANCH_MISMATCH"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 1500.0,
            grandTotal = 1500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 1,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 1500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = batch.globalId,
            batchNumberSnapshot = batch.batchNumber,
            quantity = 1,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("branchId") == true)
        }
        assertTrue("Checkout must fail closed when item branchId mismatches transaction branchId", failed)
    }

    // 6. checkout_fails_when_batch_is_quarantined
    @Test
    fun testCheckoutFailsWhenBatchIsQuarantined() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 7, status = BatchStatus.QUARANTINED)
        val txId = "TX_QUARANTINED"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 1500.0,
            grandTotal = 1500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 1,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 1500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = batch.globalId,
            batchNumberSnapshot = batch.batchNumber,
            quantity = 1,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("status") == true || e.message?.contains("non-active") == true)
        }
        assertTrue("Checkout must fail closed when batch is quarantined", failed)
    }

    // 7. checkout_fails_when_batch_is_recalled
    @Test
    fun testCheckoutFailsWhenBatchIsRecalled() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 8, status = BatchStatus.DAMAGED)
        val txId = "TX_RECALLED"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 1500.0,
            grandTotal = 1500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 1,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 1500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = batch.globalId,
            batchNumberSnapshot = batch.batchNumber,
            quantity = 1,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("status") == true || e.message?.contains("non-active") == true)
        }
        assertTrue("Checkout must fail closed when batch is recalled/damaged", failed)
    }

    // 8. checkout_fails_when_batch_is_expired
    @Test
    fun testCheckoutFailsWhenBatchIsExpired() = runBlocking {
        val expiredTime = System.currentTimeMillis() - 100000L
        val (item, batch) = seedItemAndBatch(itemId = 9, expiryDate = expiredTime)
        val txId = "TX_EXPIRED"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 1500.0,
            grandTotal = 1500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 1,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 1500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = batch.globalId,
            batchNumberSnapshot = batch.batchNumber,
            quantity = 1,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("expired") == true)
        }
        assertTrue("Checkout must fail closed when batch is expired", failed)
    }

    // 9. checkout_fails_when_batch_stock_is_insufficient
    @Test
    fun testCheckoutFailsWhenBatchStockIsInsufficient() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 10, stock = 5)
        val txId = "TX_INSUFFICIENT_STOCK"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 15000.0,
            grandTotal = 15000.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 10, // Demanding 10, but batch only has 5
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 15000.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = batch.globalId,
            batchNumberSnapshot = batch.batchNumber,
            quantity = 10,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("Insufficient stock") == true)
        }
        assertTrue("Checkout must fail closed on insufficient batch stock", failed)
    }

    // 10. checkout_fails_when_allocation_sum_does_not_equal_line_quantity
    @Test
    fun testCheckoutFailsWhenAllocationSumDoesNotEqualLineQuantity() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 11, stock = 50)
        val txId = "TX_ALLOC_SUM_MISMATCH"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 7500.0,
            grandTotal = 7500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 5,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 7500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = batch.globalId,
            batchNumberSnapshot = batch.batchNumber,
            quantity = 4, // Allocation sum (4) != Line quantity (5)
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("Allocation quantity sum") == true)
        }
        assertTrue("Checkout must fail closed when allocation sum != line quantity", failed)
    }

    // 11. checkout_fails_when_allocation_has_zero_or_negative_quantity
    @Test
    fun testCheckoutFailsWhenAllocationHasZeroOrNegativeQuantity() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 12, stock = 50)
        val txId = "TX_ALLOC_ZERO_QTY"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 0.0,
            grandTotal = 0.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 0,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 0.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = batch.globalId,
            batchNumberSnapshot = batch.batchNumber,
            quantity = 0,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
        }
        assertTrue("Checkout must fail closed on zero quantity", failed)
    }

    // 12. checkout_fails_when_allocation_batchGlobalId_mismatches_persisted_batch
    @Test
    fun testCheckoutFailsWhenAllocationBatchGlobalIdMismatchesPersistedBatch() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 13, stock = 50)
        val txId = "TX_ALLOC_GLOBAL_MISMATCH"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 1500.0,
            grandTotal = 1500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 1,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 1500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = "FABRICATED_DIFFERENT_GLOBAL_ID",
            batchNumberSnapshot = batch.batchNumber,
            quantity = 1,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("batchGlobalId") == true)
        }
        assertTrue("Checkout must fail closed when allocation globalId mismatches persisted batch globalId", failed)
    }

    // 13. checkout_fails_when_allocation_references_nonexistent_batch
    @Test
    fun testCheckoutFailsWhenAllocationReferencesNonexistentBatch() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 14, stock = 50)
        val txId = "TX_NONEXISTENT_BATCH"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 1500.0,
            grandTotal = 1500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 1,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 1500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = 99999, // Nonexistent batch
            batchGlobalId = "NONEXISTENT_GLOBAL",
            batchNumberSnapshot = "B999",
            quantity = 1,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("does not exist") == true)
        }
        assertTrue("Checkout must fail closed when allocation references nonexistent batch", failed)
    }

    // 14. checkout_fails_when_line_item_quantity_is_zero_or_negative
    @Test
    fun testCheckoutFailsWhenLineItemQuantityIsZeroOrNegative() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 15, stock = 50)
        val txId = "TX_NEGATIVE_LINE_QTY"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 0.0,
            grandTotal = 0.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = -5, // Negative quantity
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = -7500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = batch.globalId,
            batchNumberSnapshot = batch.batchNumber,
            quantity = -5,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
        }
        assertTrue("Checkout must fail closed on negative line quantity", failed)
    }

    // 15. checkout_fails_when_ledger_branchId_mismatches_transaction_branchId
    @Test
    fun testCheckoutFailsWhenLedgerBranchIdMismatchesTransactionBranchId() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 16, stock = 50)
        val txId = "TX_LEDGER_BRANCH_MISMATCH"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 1500.0,
            grandTotal = 1500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 1,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 1500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = batch.globalId,
            batchNumberSnapshot = batch.batchNumber,
            quantity = 1,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val ledger = InventoryLedgerEntry(
            inventoryItemId = item.id,
            itemName = item.name,
            transactionType = "SALE",
            debitAccount = "CUSTOMER:POS",
            creditAccount = "BRANCH:Lagos",
            quantity = 1,
            totalValue = 1500.0,
            referenceId = txId,
            branchId = branchB // Ledger branch B != transaction branch A
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = listOf(ledger),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("branchId") == true)
        }
        assertTrue("Checkout must fail closed when ledger branchId mismatches", failed)
    }

    // 16. checkout_fails_when_ledger_referenceId_mismatches_transaction_clientTxId
    @Test
    fun testCheckoutFailsWhenLedgerReferenceIdMismatchesTransactionClientTxId() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 17, stock = 50)
        val txId = "TX_LEDGER_REF_MISMATCH"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 1500.0,
            grandTotal = 1500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 1,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 1500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = batch.globalId,
            batchNumberSnapshot = batch.batchNumber,
            quantity = 1,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val ledger = InventoryLedgerEntry(
            inventoryItemId = item.id,
            itemName = item.name,
            transactionType = "SALE",
            debitAccount = "CUSTOMER:POS",
            creditAccount = "BRANCH:Lagos",
            quantity = 1,
            totalValue = 1500.0,
            referenceId = "WRONG_TX_REF_ID",
            branchId = branchA
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = listOf(ledger),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("referenceId") == true)
        }
        assertTrue("Checkout must fail closed when ledger referenceId mismatches", failed)
    }

    // 17. checkout_fails_when_ledger_references_unsold_inventoryItem
    @Test
    fun testCheckoutFailsWhenLedgerReferencesUnsoldInventoryItem() = runBlocking {
        val (item1, batch1) = seedItemAndBatch(itemId = 18, stock = 50)
        seedItemAndBatch(itemId = 19, stock = 50) // Unsold item
        val txId = "TX_LEDGER_UNSOLD_ITEM"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 1500.0,
            grandTotal = 1500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item1.id,
            productNameSnapshot = item1.name,
            quantity = 1,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 1500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item1.id,
            inventoryBatchId = batch1.id,
            batchGlobalId = batch1.globalId,
            batchNumberSnapshot = batch1.batchNumber,
            quantity = 1,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val ledger = InventoryLedgerEntry(
            inventoryItemId = 19, // Item 19 was not in the sale lines!
            itemName = "Other Med",
            transactionType = "SALE",
            debitAccount = "CUSTOMER:POS",
            creditAccount = "BRANCH:Lagos",
            quantity = 1,
            totalValue = 1500.0,
            referenceId = txId,
            branchId = branchA
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = listOf(ledger),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("sold item") == true || e.message?.contains("inventoryItemId") == true)
        }
        assertTrue("Checkout must fail closed when ledger references an unsold item", failed)
    }

    // 18. checkout_fails_when_outbox_branchId_mismatches_transaction_branchId
    @Test
    fun testCheckoutFailsWhenOutboxBranchIdMismatchesTransactionBranchId() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 20, stock = 50)
        val txId = "TX_OUTBOX_BRANCH_MISMATCH"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 1500.0,
            grandTotal = 1500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 1,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 1500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = batch.globalId,
            batchNumberSnapshot = batch.batchNumber,
            quantity = 1,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val outbox = SyncOutboxRecord(
            branchId = branchB, // Branch B != transaction Branch A
            entityType = "SALE_TRANSACTION",
            entityId = txId,
            operationType = "UPSERT",
            payloadJson = "{\"txId\":\"$txId\"}",
            clientTransactionId = txId,
            originatingUserUid = testUserUid
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = emptyList(),
                outboxRecords = listOf(outbox)
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("branchId") == true)
        }
        assertTrue("Checkout must fail closed when outbox branchId mismatches transaction branchId", failed)
    }

    // 19. checkout_fails_when_outbox_clientTxId_mismatches_transaction_clientTxId
    @Test
    fun testCheckoutFailsWhenOutboxClientTxIdMismatchesTransactionClientTxId() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 21, stock = 50)
        val txId = "TX_OUTBOX_TX_MISMATCH"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 1500.0,
            grandTotal = 1500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 1,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 1500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = batch.globalId,
            batchNumberSnapshot = batch.batchNumber,
            quantity = 1,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val outbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "SALE_TRANSACTION",
            entityId = txId,
            operationType = "UPSERT",
            payloadJson = "{\"txId\":\"$txId\"}",
            clientTransactionId = "OTHER_TX_ID", // Mismatch
            originatingUserUid = testUserUid
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = emptyList(),
                outboxRecords = listOf(outbox)
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("clientTransactionId") == true)
        }
        assertTrue("Checkout must fail closed when outbox clientTransactionId mismatches", failed)
    }

    // 20. checkout_fails_when_outbox_originatingUserUid_is_blank
    @Test
    fun testCheckoutFailsWhenOutboxOriginatingUserUidIsBlank() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 22, stock = 50)
        val txId = "TX_OUTBOX_BLANK_USER"

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis(),
            subtotal = 1500.0,
            grandTotal = 1500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 1,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 1500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = batch.globalId,
            batchNumberSnapshot = batch.batchNumber,
            quantity = 1,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val outbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "SALE_TRANSACTION",
            entityId = txId,
            operationType = "UPSERT",
            payloadJson = "{\"txId\":\"$txId\"}",
            clientTransactionId = txId,
            originatingUserUid = "" // Blank user UID
        )

        var failed = false
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
                updatedBatches = emptyList(),
                ledgerEntries = emptyList(),
                outboxRecords = listOf(outbox)
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("originatingUserUid") == true)
        }
        assertTrue("Checkout must fail closed when outbox originatingUserUid is blank", failed)
    }

    // 21. checkout_succeeds_and_atomically_persists_valid_multi_item_sale
    @Test
    fun testCheckoutSucceedsAndAtomicallyPersistsValidMultiItemSale() = runBlocking {
        val (item1, batch1) = seedItemAndBatch(itemId = 23, stock = 50)
        val (item2, batch2) = seedItemAndBatch(itemId = 24, stock = 30)
        val txId = "TX_MULTI_ITEM_SUCCESS"
        val now = System.currentTimeMillis()

        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = now,
            completedAt = now,
            subtotal = 7500.0,
            grandTotal = 7500.0,
            originatingUserUid = testUserUid
        )
        val line1 = SaleLineItem(
            inventoryItemId = item1.id,
            productNameSnapshot = item1.name,
            quantity = 3,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 4500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc1 = SaleLineBatchAllocation(
            inventoryItemId = item1.id,
            inventoryBatchId = batch1.id,
            batchGlobalId = batch1.globalId,
            batchNumberSnapshot = batch1.batchNumber,
            quantity = 3,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val line2 = SaleLineItem(
            inventoryItemId = item2.id,
            productNameSnapshot = item2.name,
            quantity = 2,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 3000.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc2 = SaleLineBatchAllocation(
            inventoryItemId = item2.id,
            inventoryBatchId = batch2.id,
            batchGlobalId = batch2.globalId,
            batchNumberSnapshot = batch2.batchNumber,
            quantity = 2,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = txId
        )

        val ledger1 = InventoryLedgerEntry(
            inventoryItemId = item1.id,
            itemName = item1.name,
            transactionType = "SALE",
            debitAccount = "CUSTOMER:POS",
            creditAccount = "BRANCH:Lagos",
            quantity = 3,
            totalValue = 4500.0,
            referenceId = txId,
            branchId = branchA,
            timestamp = now
        )
        val ledger2 = InventoryLedgerEntry(
            inventoryItemId = item2.id,
            itemName = item2.name,
            transactionType = "SALE",
            debitAccount = "CUSTOMER:POS",
            creditAccount = "BRANCH:Lagos",
            quantity = 2,
            totalValue = 3000.0,
            referenceId = txId,
            branchId = branchA,
            timestamp = now
        )

        val outbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "SALE_TRANSACTION",
            entityId = txId,
            operationType = "UPSERT",
            payloadJson = "{\"txId\":\"$txId\"}",
            clientTransactionId = txId,
            originatingUserUid = testUserUid
        )

        val updatedBatch1Mutation = batch1.copy(
            stockQuantity = batch1.stockQuantity - alloc1.quantity,
            version = batch1.version + 1L
        )
        val updatedBatch2Mutation = batch2.copy(
            stockQuantity = batch2.stockQuantity - alloc2.quantity,
            version = batch2.version + 1L
        )

        dao.executeMultiItemCheckoutTransaction(
            saleTransaction = saleTx,
            saleLinesWithAllocations = listOf(Pair(line1, listOf(alloc1)), Pair(line2, listOf(alloc2))),
            updatedBatches = listOf(updatedBatch1Mutation, updatedBatch2Mutation),
            ledgerEntries = listOf(ledger1, ledger2),
            outboxRecords = listOf(outbox)
        )

        // Verify SaleTransaction persisted
        val savedTx = dao.getSaleTransactionByClientTransactionId(txId)
        assertNotNull("SaleTransaction must be persisted", savedTx)
        assertEquals(branchA, savedTx?.branchId)

        // Verify Batches deducted accurately
        val updatedBatch1 = dao.getBatchById(batch1.id)
        assertEquals("Batch 1 stock must be 50 - 3 = 47", 47, updatedBatch1?.stockQuantity)
        assertEquals("Batch 1 version must increment", 2L, updatedBatch1?.version)

        val updatedBatch2 = dao.getBatchById(batch2.id)
        assertEquals("Batch 2 stock must be 30 - 2 = 28", 28, updatedBatch2?.stockQuantity)
        assertEquals("Batch 2 version must increment", 2L, updatedBatch2?.version)

        // Verify Items aggregate stock updated accurately
        val updatedItem1 = dao.getInventoryItemById(item1.id)
        assertEquals("Item 1 aggregate stock must be 47", 47, updatedItem1?.stockQuantity)

        val updatedItem2 = dao.getInventoryItemById(item2.id)
        assertEquals("Item 2 aggregate stock must be 28", 28, updatedItem2?.stockQuantity)

        // Verify allocations and lines persisted
        val savedLines = dao.getSaleLineItemsByClientTransactionId(txId)
        assertEquals(2, savedLines.size)
        val savedAllocs = dao.getBatchAllocationsByClientTransactionId(txId)
        assertEquals(2, savedAllocs.size)
    }

    // 22. sale_return_fails_when_original_sale_does_not_exist
    @Test
    fun testSaleReturnFailsWhenOriginalSaleDoesNotExist() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 25, stock = 50)
        val returnTxId = "RET_NONEXISTENT_SALE"

        var failed = false
        try {
            dao.executeSaleReturnTransaction(
                returnTransactionId = returnTxId,
                originalSaleTransactionId = "ORIG_DOES_NOT_EXIST",
                branchId = branchA,
                userUid = testUserUid,
                restoredBatches = listOf(batch.copy(stockQuantity = 55)),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("not found") == true)
        }
        assertTrue("Sale return must fail closed when original sale does not exist", failed)
    }

    // 23. sale_return_fails_when_original_sale_branch_mismatches_return_branch
    @Test
    fun testSaleReturnFailsWhenOriginalSaleBranchMismatchesReturnBranch() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 26, branchId = branchB, stock = 50)
        val origTxId = "ORIG_SALE_BRANCH_B"
        dao.insertSaleTransaction(
            SaleTransaction(
                clientTransactionId = origTxId,
                branchId = branchB, // Original sale belongs to Branch B
                createdAt = System.currentTimeMillis(),
                completedAt = System.currentTimeMillis(),
                subtotal = 1500.0,
                grandTotal = 1500.0,
                originatingUserUid = testUserUid
            )
        )

        var failed = false
        try {
            dao.executeSaleReturnTransaction(
                returnTransactionId = "RET_CROSS_BRANCH",
                originalSaleTransactionId = origTxId,
                branchId = branchA, // Return requested at Branch A!
                userUid = testUserUid,
                restoredBatches = listOf(batch.copy(stockQuantity = 55, branchId = branchA)),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("branchId") == true)
        }
        assertTrue("Sale return must fail closed when original sale branch mismatches return branch", failed)
    }

    // 24. sale_return_fails_when_batch_was_not_allocated_in_original_sale
    @Test
    fun testSaleReturnFailsWhenBatchWasNotAllocatedInOriginalSale() = runBlocking {
        val (item1, batch1) = seedItemAndBatch(itemId = 27, stock = 50)
        val (item2, batch2) = seedItemAndBatch(itemId = 28, stock = 50)
        val origTxId = "ORIG_SALE_SINGLE_ITEM"
        val now = System.currentTimeMillis()

        // Checkout Item 1 only
        val saleTx = SaleTransaction(
            clientTransactionId = origTxId,
            branchId = branchA,
            createdAt = now,
            completedAt = now,
            subtotal = 1500.0,
            grandTotal = 1500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item1.id,
            productNameSnapshot = item1.name,
            quantity = 1,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 1500.0,
            branchId = branchA,
            clientTransactionId = origTxId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item1.id,
            inventoryBatchId = batch1.id,
            batchGlobalId = batch1.globalId,
            batchNumberSnapshot = batch1.batchNumber,
            quantity = 1,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = origTxId
        )
        val updatedBatchMutation = batch1.copy(
            stockQuantity = batch1.stockQuantity - alloc.quantity,
            version = batch1.version + 1L
        )

        dao.executeMultiItemCheckoutTransaction(
            saleTransaction = saleTx,
            saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
            updatedBatches = listOf(updatedBatchMutation),
            ledgerEntries = emptyList(),
            outboxRecords = emptyList()
        )

        // Attempt return of batch2 (which was never part of original sale)
        var failed = false
        try {
            dao.executeSaleReturnTransaction(
                returnTransactionId = "RET_UNALLOCATED_BATCH",
                originalSaleTransactionId = origTxId,
                branchId = branchA,
                userUid = testUserUid,
                restoredBatches = listOf(batch2.copy(stockQuantity = 51)),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
            assertTrue(e.message?.contains("was not allocated") == true)
        }
        assertTrue("Sale return must fail closed when batch was not allocated in original sale", failed)
    }

    // 25. sale_return_fails_when_batch_is_synthetic_or_unpersisted
    @Test
    fun testSaleReturnFailsWhenBatchIsSyntheticOrUnpersisted() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 29, stock = 50)
        val origTxId = "ORIG_SALE_SYNTHETIC"
        val now = System.currentTimeMillis()

        val saleTx = SaleTransaction(
            clientTransactionId = origTxId,
            branchId = branchA,
            createdAt = now,
            completedAt = now,
            subtotal = 1500.0,
            grandTotal = 1500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = item.id,
            productNameSnapshot = item.name,
            quantity = 1,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 1500.0,
            branchId = branchA,
            clientTransactionId = origTxId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = item.id,
            inventoryBatchId = batch.id,
            batchGlobalId = batch.globalId,
            batchNumberSnapshot = batch.batchNumber,
            quantity = 1,
            unitCost = 1000.0,
            branchId = branchA,
            clientTransactionId = origTxId
        )
        val updatedBatchMutation = batch.copy(
            stockQuantity = batch.stockQuantity - alloc.quantity,
            version = batch.version + 1L
        )

        dao.executeMultiItemCheckoutTransaction(
            saleTransaction = saleTx,
            saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
            updatedBatches = listOf(updatedBatchMutation),
            ledgerEntries = emptyList(),
            outboxRecords = emptyList()
        )

        var failed = false
        try {
            val syntheticBatch = InventoryBatch(
                id = 0, // unpersisted synthetic batch
                inventoryItemId = item.id,
                batchNumber = "SYNTHETIC",
                stockQuantity = 51,
                expiryDate = now + 864000000L,
                dateReceived = now,
                supplier = "Fake",
                price = 1500.0,
                costPrice = 1000.0,
                receivedAt = now,
                status = BatchStatus.ACTIVE,
                branchId = branchA,
                version = 1L,
                updatedAt = now,
                originatingUserUid = testUserUid,
                globalId = UUID.randomUUID().toString()
            )
            dao.executeSaleReturnTransaction(
                returnTransactionId = "RET_SYNTHETIC",
                originalSaleTransactionId = origTxId,
                branchId = branchA,
                userUid = testUserUid,
                restoredBatches = listOf(syntheticBatch),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
        }
        assertTrue("Sale return must fail closed on synthetic or unpersisted batch", failed)
    }

    // 26. aggregate_item_stock_is_strictly_derived_from_active_unexpired_branch_batches
    @Test
    fun testAggregateItemStockIsStrictlyDerivedFromActiveUnexpiredBranchBatches() = runBlocking {
        val now = System.currentTimeMillis()
        val itemId = 30
        val item = InventoryItem(
            id = itemId,
            name = "Paracetamol 500mg",
            dosage = "500mg",
            stockQuantity = 100,
            minRequiredStock = 10,
            category = "Analgesic",
            price = 500.0,
            expiryDate = now + 864000000L,
            batchNumber = "B-MULTI",
            supplier = "PharmaCorp",
            unitForm = "Tablet",
            branchId = branchA,
            originatingUserUid = testUserUid,
            lastUpdated = now
        )
        dao.insertInventoryItem(item)

        // 1. Active, unexpired batch in Branch A (Qty = 40)
        val validBatch = InventoryBatch(
            id = 301,
            inventoryItemId = itemId,
            batchNumber = "B-VALID",
            stockQuantity = 40,
            expiryDate = now + 864000000L,
            dateReceived = now,
            supplier = "PharmaCorp",
            price = 500.0,
            costPrice = 300.0,
            receivedAt = now,
            status = BatchStatus.ACTIVE,
            branchId = branchA,
            version = 1L,
            updatedAt = now,
            originatingUserUid = testUserUid,
            globalId = UUID.randomUUID().toString()
        )
        dao.insertInventoryBatch(validBatch)

        // 2. Expired batch in Branch A (Qty = 20) -> Should NOT count in aggregate stock
        val expiredBatch = InventoryBatch(
            id = 302,
            inventoryItemId = itemId,
            batchNumber = "B-EXPIRED",
            stockQuantity = 20,
            expiryDate = now - 100000L,
            dateReceived = now,
            supplier = "PharmaCorp",
            price = 500.0,
            costPrice = 300.0,
            receivedAt = now,
            status = BatchStatus.ACTIVE,
            branchId = branchA,
            version = 1L,
            updatedAt = now,
            originatingUserUid = testUserUid,
            globalId = UUID.randomUUID().toString()
        )
        dao.insertInventoryBatch(expiredBatch)

        // 3. Quarantined batch in Branch A (Qty = 15) -> Should NOT count in aggregate stock
        val quarantinedBatch = InventoryBatch(
            id = 303,
            inventoryItemId = itemId,
            batchNumber = "B-QUARANTINE",
            stockQuantity = 15,
            expiryDate = now + 864000000L,
            dateReceived = now,
            supplier = "PharmaCorp",
            price = 500.0,
            costPrice = 300.0,
            receivedAt = now,
            status = BatchStatus.QUARANTINED,
            branchId = branchA,
            version = 1L,
            updatedAt = now,
            originatingUserUid = testUserUid,
            globalId = UUID.randomUUID().toString()
        )
        dao.insertInventoryBatch(quarantinedBatch)

        // 4. Active batch in Branch B (Qty = 50) -> Should NOT count in Branch A aggregate stock
        val branchBBatch = InventoryBatch(
            id = 304,
            inventoryItemId = itemId,
            batchNumber = "B-BRANCH-B",
            stockQuantity = 50,
            expiryDate = now + 864000000L,
            dateReceived = now,
            supplier = "PharmaCorp",
            price = 500.0,
            costPrice = 300.0,
            receivedAt = now,
            status = BatchStatus.ACTIVE,
            branchId = branchB,
            version = 1L,
            updatedAt = now,
            originatingUserUid = testUserUid,
            globalId = UUID.randomUUID().toString()
        )
        dao.insertInventoryBatch(branchBBatch)

        // Perform a valid checkout from validBatch (deduct 5)
        val txId = "TX_AGGREGATE_STOCK_DERIVATION"
        val saleTx = SaleTransaction(
            clientTransactionId = txId,
            branchId = branchA,
            createdAt = now,
            completedAt = now,
            subtotal = 2500.0,
            grandTotal = 2500.0,
            originatingUserUid = testUserUid
        )
        val line = SaleLineItem(
            inventoryItemId = itemId,
            productNameSnapshot = item.name,
            quantity = 5,
            unitPrice = 500.0,
            unitCost = 300.0,
            lineTotal = 2500.0,
            branchId = branchA,
            clientTransactionId = txId
        )
        val alloc = SaleLineBatchAllocation(
            inventoryItemId = itemId,
            inventoryBatchId = validBatch.id,
            batchGlobalId = validBatch.globalId,
            batchNumberSnapshot = validBatch.batchNumber,
            quantity = 5,
            unitCost = 300.0,
            branchId = branchA,
            clientTransactionId = txId
        )

        val updatedValidBatchMutation = validBatch.copy(
            stockQuantity = validBatch.stockQuantity - alloc.quantity,
            version = validBatch.version + 1L
        )

        dao.executeMultiItemCheckoutTransaction(
            saleTransaction = saleTx,
            saleLinesWithAllocations = listOf(Pair(line, listOf(alloc))),
            updatedBatches = listOf(updatedValidBatchMutation),
            ledgerEntries = emptyList(),
            outboxRecords = emptyList()
        )

        // Verify: aggregate item stock in DB must be exactly 35 (40 - 5 = 35)
        // It must NOT include the 20 (expired), 15 (quarantined), or 50 (branch B).
        val itemAfterCheckout = dao.getInventoryItemById(itemId)
        assertEquals("Aggregate stock must be derived strictly from active, unexpired branch batches", 35, itemAfterCheckout?.stockQuantity)
    }
}
