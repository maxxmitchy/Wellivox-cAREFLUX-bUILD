package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
import com.example.ui.PharmacyViewModel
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
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class ProcurementSlice3ReceivingTest {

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
            .putString("cached_role", "pharmacist")
            .commit()

        database = PharmacyDatabase.getDatabase(context as Application)
        dao = database.pharmacyDao()
        runBlocking {
            dao.clearAllData()
            dao.clearSyncOutbox()
            dao.clearSaleTransactions()
            dao.clearSaleLineItems()
            dao.clearSaleLineBatchAllocations()
            dao.clearPaymentTransactions()
            dao.clearReceipts()
        }
        repository = PharmacyRepository(dao)
        viewModel = PharmacyViewModel(context as Application)
        viewModel.setCurrentPharmacistRole("pharmacist")
    }

    @After
    fun tearDown() {
        runBlocking {
            dao.clearAllData()
            dao.clearSyncOutbox()
        }
    }

    private suspend fun createTestItem(
        itemId: Int = 101,
        initialStock: Int = 0,
        branchId: String = branchA,
        name: String = "Amoxicillin 500mg"
    ): InventoryItem {
        val item = InventoryItem(
            id = itemId,
            name = name,
            dosage = "500mg",
            stockQuantity = initialStock,
            minRequiredStock = 10,
            category = "Antibiotics",
            price = 1200.0,
            unitForm = "Capsule",
            branchId = branchId,
            originatingUserUid = testUserUid
        )
        dao.insertInventoryItem(item)
        return item
    }

    private suspend fun createTestPo(
        status: String = PurchaseOrder.STATUS_ORDERED,
        branchId: String = branchA,
        version: Long = 1L
    ): Long {
        val now = System.currentTimeMillis()
        val po = PurchaseOrder(
            id = 0L,
            poGlobalId = UUID.randomUUID().toString(),
            clientTransactionId = "TX-PO-" + UUID.randomUUID().toString().take(8),
            poNumber = "PO-SLICE3-${System.currentTimeMillis() % 100000}",
            branchId = branchId,
            supplierId = 50L,
            supplierNameSnapshot = "Swiss Pharma Ltd",
            status = status,
            orderDate = now,
            expectedDeliveryDate = now + 86400000L * 3,
            totalCost = 50000.0,
            notes = "Slice 3 goods receipt testing",
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = version
        )
        return dao.insertPurchaseOrder(po)
    }

    private suspend fun createTestPoLine(
        poId: Long,
        itemId: Long,
        quantityOrdered: Int = 100,
        quantityReceived: Int = 0,
        status: String = PurchaseOrderLine.STATUS_PENDING,
        branchId: String = branchA,
        unitCost: Double = 500.0,
        version: Long = 1L
    ): Long {
        val now = System.currentTimeMillis()
        val po = dao.getPurchaseOrderById(poId)!!
        val line = PurchaseOrderLine(
            id = 0L,
            lineGlobalId = UUID.randomUUID().toString(),
            poId = poId,
            poGlobalId = po.poGlobalId,
            clientTransactionId = "TX-LINE-" + UUID.randomUUID().toString().take(8),
            branchId = branchId,
            inventoryItemId = itemId,
            productNameSnapshot = "Amoxicillin 500mg",
            dosageSnapshot = "500mg",
            quantityOrdered = quantityOrdered,
            quantityReceived = quantityReceived,
            unitCost = unitCost,
            totalCost = quantityOrdered * unitCost,
            status = status,
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = version
        )
        return dao.insertPurchaseOrderLine(line)
    }

    // =========================================================================
    // 1. Authoritative State Machine & Lifecycle Transitions
    // =========================================================================

    @Test
    fun testSuccessfulPartialReceiptFromOrderedState() = runBlocking {
        val item = createTestItem(101, initialStock = 0)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 100)

        val txId = "TX-RCV-PARTIAL-01"
        val receiptGlobalId = UUID.randomUUID().toString()
        val expiry = System.currentTimeMillis() + 86400000L * 365

        val receiptId = repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 40,
            batchNumber = "BATCH-AMX-2026",
            expiryDate = expiry,
            unitCost = 500.0,
            supplierInvoiceNumber = "INV-001",
            clientTransactionId = txId,
            receiptGlobalId = receiptGlobalId,
            userUid = testUserUid
        )

        assertTrue(receiptId > 0)
        val updatedPo = dao.getPurchaseOrderById(poId)!!
        val updatedLine = dao.getPurchaseOrderLineById(lineId)!!

        assertEquals(PurchaseOrder.STATUS_PARTIALLY_RECEIVED, updatedPo.status)
        assertEquals(PurchaseOrderLine.STATUS_PARTIALLY_RECEIVED, updatedLine.status)
        assertEquals(40, updatedLine.quantityReceived)
        assertEquals(2L, updatedPo.version)
        assertEquals(2L, updatedLine.version)
    }

    @Test
    fun testSuccessfulPartialReceiptFromPartiallyReceivedState() = runBlocking {
        val item = createTestItem(102, initialStock = 0)
        val poId = createTestPo(PurchaseOrder.STATUS_PARTIALLY_RECEIVED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 100, quantityReceived = 30, status = PurchaseOrderLine.STATUS_PARTIALLY_RECEIVED)

        val txId = "TX-RCV-PARTIAL-02"
        val receiptGlobalId = UUID.randomUUID().toString()
        val expiry = System.currentTimeMillis() + 86400000L * 365

        val receiptId = repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 30,
            batchNumber = "BATCH-AMX-2026-B",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = txId,
            receiptGlobalId = receiptGlobalId,
            userUid = testUserUid
        )

        assertTrue(receiptId > 0)
        val updatedPo = dao.getPurchaseOrderById(poId)!!
        val updatedLine = dao.getPurchaseOrderLineById(lineId)!!

        assertEquals(PurchaseOrder.STATUS_PARTIALLY_RECEIVED, updatedPo.status)
        assertEquals(PurchaseOrderLine.STATUS_PARTIALLY_RECEIVED, updatedLine.status)
        assertEquals(60, updatedLine.quantityReceived)
    }

    @Test
    fun testSuccessfulFullReceiptFromPartiallyReceivedState() = runBlocking {
        val item = createTestItem(103, initialStock = 0)
        val poId = createTestPo(PurchaseOrder.STATUS_PARTIALLY_RECEIVED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 100, quantityReceived = 60, status = PurchaseOrderLine.STATUS_PARTIALLY_RECEIVED)

        val txId = "TX-RCV-FULL-01"
        val receiptGlobalId = UUID.randomUUID().toString()
        val expiry = System.currentTimeMillis() + 86400000L * 365

        val receiptId = repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 40, // Fulfills remaining 40
            batchNumber = "BATCH-AMX-FINAL",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = txId,
            receiptGlobalId = receiptGlobalId,
            userUid = testUserUid
        )

        assertTrue(receiptId > 0)
        val updatedPo = dao.getPurchaseOrderById(poId)!!
        val updatedLine = dao.getPurchaseOrderLineById(lineId)!!

        assertEquals(PurchaseOrder.STATUS_RECEIVED, updatedPo.status)
        assertEquals(PurchaseOrderLine.STATUS_RECEIVED, updatedLine.status)
        assertEquals(100, updatedLine.quantityReceived)
    }

    @Test
    fun testSuccessfulDirectFullReceiptFromOrderedState() = runBlocking {
        val item = createTestItem(104, initialStock = 0)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 50)

        val txId = "TX-RCV-DIRECT-FULL"
        val receiptGlobalId = UUID.randomUUID().toString()
        val expiry = System.currentTimeMillis() + 86400000L * 365

        val receiptId = repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 50,
            batchNumber = "BATCH-FULL-01",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = txId,
            receiptGlobalId = receiptGlobalId,
            userUid = testUserUid
        )

        assertTrue(receiptId > 0)
        val updatedPo = dao.getPurchaseOrderById(poId)!!
        val updatedLine = dao.getPurchaseOrderLineById(lineId)!!

        assertEquals(PurchaseOrder.STATUS_RECEIVED, updatedPo.status)
        assertEquals(PurchaseOrderLine.STATUS_RECEIVED, updatedLine.status)
        assertEquals(50, updatedLine.quantityReceived)
    }

    @Test
    fun testMultiLinePoPartialAndFullReceiptProgression() = runBlocking {
        val item1 = createTestItem(105, name = "Item 1")
        val item2 = createTestItem(106, name = "Item 2")
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED)
        val line1Id = createTestPoLine(poId, item1.id.toLong(), quantityOrdered = 20)
        val line2Id = createTestPoLine(poId, item2.id.toLong(), quantityOrdered = 30)

        val expiry = System.currentTimeMillis() + 86400000L * 365

        // Step 1: Fully receive Line 1 (20 units) -> PO should be PARTIALLY_RECEIVED because Line 2 is untouched
        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = line1Id,
            branchId = branchA,
            quantityReceived = 20,
            batchNumber = "BATCH-MULTI-01",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = "TX-MULTI-1",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid
        )

        var po = dao.getPurchaseOrderById(poId)!!
        var line1 = dao.getPurchaseOrderLineById(line1Id)!!
        var line2 = dao.getPurchaseOrderLineById(line2Id)!!

        assertEquals(PurchaseOrder.STATUS_PARTIALLY_RECEIVED, po.status)
        assertEquals(PurchaseOrderLine.STATUS_RECEIVED, line1.status)
        assertEquals(PurchaseOrderLine.STATUS_PENDING, line2.status)
        assertEquals(0, line2.quantityReceived)

        // Step 2: Partially receive Line 2 (10 units) -> PO remains PARTIALLY_RECEIVED
        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = line2Id,
            branchId = branchA,
            quantityReceived = 10,
            batchNumber = "BATCH-MULTI-02A",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = "TX-MULTI-2",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid
        )

        po = dao.getPurchaseOrderById(poId)!!
        line2 = dao.getPurchaseOrderLineById(line2Id)!!
        assertEquals(PurchaseOrder.STATUS_PARTIALLY_RECEIVED, po.status)
        assertEquals(PurchaseOrderLine.STATUS_PARTIALLY_RECEIVED, line2.status)
        assertEquals(10, line2.quantityReceived)

        // Step 3: Receive final 20 units on Line 2 -> PO transitions to RECEIVED
        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = line2Id,
            branchId = branchA,
            quantityReceived = 20,
            batchNumber = "BATCH-MULTI-02B",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = "TX-MULTI-3",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid
        )

        po = dao.getPurchaseOrderById(poId)!!
        line2 = dao.getPurchaseOrderLineById(line2Id)!!
        assertEquals(PurchaseOrder.STATUS_RECEIVED, po.status)
        assertEquals(PurchaseOrderLine.STATUS_RECEIVED, line2.status)
        assertEquals(30, line2.quantityReceived)
    }

    // =========================================================================
    // 2. Lifecycle Validation & Rejection of Invalid PO States
    // =========================================================================

    @Test(expected = IllegalStateException::class)
    fun testRejectedReceiptWhenPoInDraftState() = runBlocking {
        val item = createTestItem(107)
        val poId = createTestPo(PurchaseOrder.STATUS_DRAFT)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 20)
        val expiry = System.currentTimeMillis() + 86400000L * 365

        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 10,
            batchNumber = "BATCH-ERR-01",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = "TX-ERR-DRAFT",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid
        )
        Unit
    }

    @Test(expected = IllegalStateException::class)
    fun testRejectedReceiptWhenPoInSubmittedState() = runBlocking {
        val item = createTestItem(108)
        val poId = createTestPo(PurchaseOrder.STATUS_SUBMITTED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 20)
        val expiry = System.currentTimeMillis() + 86400000L * 365

        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 10,
            batchNumber = "BATCH-ERR-02",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = "TX-ERR-SUBMITTED",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid
        )
        Unit
    }

    @Test(expected = IllegalStateException::class)
    fun testRejectedReceiptWhenPoInApprovedState() = runBlocking {
        // MANDATORY REQUIREMENT: APPROVED must fail at the authoritative layer (must be ORDERED or PARTIALLY_RECEIVED)
        val item = createTestItem(109)
        val poId = createTestPo(PurchaseOrder.STATUS_APPROVED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 20)
        val expiry = System.currentTimeMillis() + 86400000L * 365

        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 10,
            batchNumber = "BATCH-ERR-03",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = "TX-ERR-APPROVED",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid
        )
        Unit
    }

    @Test(expected = IllegalStateException::class)
    fun testRejectedReceiptWhenPoInCancelledState() = runBlocking {
        val item = createTestItem(110)
        val poId = createTestPo(PurchaseOrder.STATUS_CANCELLED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 20)
        val expiry = System.currentTimeMillis() + 86400000L * 365

        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 10,
            batchNumber = "BATCH-ERR-04",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = "TX-ERR-CANCELLED",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid
        )
        Unit
    }

    @Test(expected = IllegalStateException::class)
    fun testRejectedReceiptWhenPoInClosedState() = runBlocking {
        val item = createTestItem(111)
        val poId = createTestPo(PurchaseOrder.STATUS_CLOSED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 20)
        val expiry = System.currentTimeMillis() + 86400000L * 365

        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 10,
            batchNumber = "BATCH-ERR-05",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = "TX-ERR-CLOSED",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid
        )
        Unit
    }

    @Test(expected = IllegalStateException::class)
    fun testRejectedReceiptWhenPoInReceivedState() = runBlocking {
        val item = createTestItem(112)
        val poId = createTestPo(PurchaseOrder.STATUS_RECEIVED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 20, quantityReceived = 20, status = PurchaseOrderLine.STATUS_RECEIVED)
        val expiry = System.currentTimeMillis() + 86400000L * 365

        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 5,
            batchNumber = "BATCH-ERR-06",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = "TX-ERR-RECEIVED",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid
        )
        Unit
    }

    // =========================================================================
    // 3. Authoritative Quantity & Parameter Validation
    // =========================================================================

    @Test(expected = IllegalArgumentException::class)
    fun testRejectedReceiptZeroQuantity() = runBlocking {
        val item = createTestItem(113)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 20)
        val expiry = System.currentTimeMillis() + 86400000L * 365

        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 0,
            batchNumber = "BATCH-ZERO",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = "TX-ERR-ZERO",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid
        )
        Unit
    }

    @Test(expected = IllegalArgumentException::class)
    fun testRejectedReceiptNegativeQuantity() = runBlocking {
        val item = createTestItem(114)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 20)
        val expiry = System.currentTimeMillis() + 86400000L * 365

        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = -5,
            batchNumber = "BATCH-NEG",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = "TX-ERR-NEG",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid
        )
        Unit
    }

    @Test(expected = IllegalArgumentException::class)
    fun testRejectedReceiptOverReceiptExceedingOutstanding() = runBlocking {
        val item = createTestItem(115)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 20, quantityReceived = 15)
        val expiry = System.currentTimeMillis() + 86400000L * 365

        // Outstanding is 5. Attempting to receive 10 must be rejected.
        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 10,
            batchNumber = "BATCH-OVER",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = "TX-ERR-OVER",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid
        )
        Unit
    }

    @Test(expected = IllegalStateException::class)
    fun testRejectedReceiptWhenLineAlreadyFullyReceived() = runBlocking {
        val item = createTestItem(116)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 20, quantityReceived = 20, status = PurchaseOrderLine.STATUS_RECEIVED)
        val expiry = System.currentTimeMillis() + 86400000L * 365

        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 1,
            batchNumber = "BATCH-ALREADY-RECEIVED",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = "TX-ERR-ALREADY-RCV",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid
        )
        Unit
    }

    @Test(expected = IllegalArgumentException::class)
    fun testRejectedReceiptLineNotBelongingToPo() = runBlocking {
        val item = createTestItem(117)
        val po1 = createTestPo(PurchaseOrder.STATUS_ORDERED)
        val po2 = createTestPo(PurchaseOrder.STATUS_ORDERED)
        val lineForPo1 = createTestPoLine(po1, item.id.toLong(), quantityOrdered = 20)
        val expiry = System.currentTimeMillis() + 86400000L * 365

        // Pass po2 ID with line from po1
        repository.executeGoodsReceiptTransaction(
            poId = po2,
            poLineId = lineForPo1,
            branchId = branchA,
            quantityReceived = 5,
            batchNumber = "BATCH-WRONG-PO",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = "TX-ERR-WRONG-PO",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid
        )
        Unit
    }

    @Test(expected = IllegalArgumentException::class)
    fun testRejectedReceiptLineBranchMismatch() = runBlocking {
        val item = createTestItem(118)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED, branchId = branchA)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 20, branchId = branchA)
        val expiry = System.currentTimeMillis() + 86400000L * 365

        // Request branch B while PO and line are branch A
        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchB,
            quantityReceived = 5,
            batchNumber = "BATCH-BRANCH-MISMATCH",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = "TX-ERR-BRANCH-MISMATCH",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid
        )
        Unit
    }

    @Test(expected = IllegalArgumentException::class)
    fun testRejectedReceiptSyntheticBatchNumbersRejected() = runBlocking {
        val item = createTestItem(119)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 20)
        val expiry = System.currentTimeMillis() + 86400000L * 365

        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 5,
            batchNumber = "MIGRATED-LEGACY-001",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = "TX-ERR-SYNTHETIC",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid
        )
        Unit
    }

    @Test(expected = IllegalArgumentException::class)
    fun testRejectedReceiptPastExpiryDate() = runBlocking {
        val item = createTestItem(120)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 20)
        val pastExpiry = System.currentTimeMillis() - 86400000L

        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 5,
            batchNumber = "BATCH-PAST-EXPIRY",
            expiryDate = pastExpiry,
            unitCost = 500.0,
            clientTransactionId = "TX-ERR-PAST-EXP",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid
        )
        Unit
    }

    @Test(expected = IllegalArgumentException::class)
    fun testRejectedReceiptZeroOrNegativeUnitCost() = runBlocking {
        val item = createTestItem(121)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 20)
        val expiry = System.currentTimeMillis() + 86400000L * 365

        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 5,
            batchNumber = "BATCH-ZERO-COST",
            expiryDate = expiry,
            unitCost = 0.0,
            clientTransactionId = "TX-ERR-ZERO-COST",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid
        )
        Unit
    }

    // =========================================================================
    // 4. Atomic Inventory Integration & Ledger Verification
    // =========================================================================

    @Test
    fun testAtomicInventoryIntegrationPhysicalStockAndBatchesAndLedger() = runBlocking {
        val item = createTestItem(122, initialStock = 0)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 50)

        val txId = "TX-RCV-INT-01"
        val receiptGlobalId = UUID.randomUUID().toString()
        val expiry = System.currentTimeMillis() + 86400000L * 365
        val batchNum = "BATCH-PHYSICAL-01"
        val cost = 650.0
        val qtyReceived = 35

        val receiptId = repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = qtyReceived,
            batchNumber = batchNum,
            expiryDate = expiry,
            unitCost = cost,
            supplierInvoiceNumber = "INV-PHYS-99",
            clientTransactionId = txId,
            receiptGlobalId = receiptGlobalId,
            userUid = testUserUid
        )

        assertTrue(receiptId > 0)

        // 1. Inventory stock quantity updated
        val updatedItem = dao.getInventoryItemById(item.id)!!
        assertEquals(qtyReceived, updatedItem.stockQuantity)

        // 2. Batch created with correct attributes
        val batches = dao.getBatchesForItemAndBranchDirect(item.id, branchA)
        assertEquals(1, batches.size)
        val batch = batches.first()
        assertEquals(batchNum, batch.batchNumber)
        assertEquals(branchA, batch.branchId)
        assertEquals(qtyReceived, batch.stockQuantity)
        assertEquals(cost, batch.costPrice, 0.001)
        assertEquals(expiry, batch.expiryDate)
        assertEquals(BatchStatus.ACTIVE, batch.status)

        // 3. Ledger entry created with authoritative intake
        val ledgerEntries = dao.getLedgerEntriesByItem(item.id).first()
        assertEquals(1, ledgerEntries.size)
        val ledger = ledgerEntries.first()
        assertEquals(qtyReceived, ledger.quantity)
        assertEquals("PURCHASE", ledger.transactionType)
        assertEquals(txId, ledger.referenceId)
        assertEquals(cost, ledger.unitPrice, 0.001)
        assertEquals(branchA, ledger.branchId)

        // 4. PurchaseReceiptRecord persisted
        val receipt = dao.getPurchaseReceiptById(receiptId)!!
        assertEquals(receiptGlobalId, receipt.receiptGlobalId)
        assertEquals(txId, receipt.clientTransactionId)
        assertEquals(poId, receipt.poId)
        assertEquals(lineId, receipt.poLineId)
        assertEquals(branchA, receipt.branchId)
        assertEquals(item.id.toLong(), receipt.inventoryItemId)
        assertEquals(batchNum, receipt.batchNumber)
        assertEquals(qtyReceived, receipt.quantityReceived)
        assertEquals(cost, receipt.unitCost, 0.001)
        assertEquals(cost * qtyReceived, receipt.totalCost, 0.001)
        assertEquals("INV-PHYS-99", receipt.supplierInvoiceNumber)
        assertEquals(testUserUid, receipt.originatingUserUid)
        assertEquals(1L, receipt.version)
    }

    // =========================================================================
    // 5. Transactional Rollback Protection
    // =========================================================================

    @Test
    fun testAtomicRollbackOnCasMismatchLeavesDatabasePristine() = runBlocking {
        val item = createTestItem(123, initialStock = 5)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED, version = 1L)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 30, version = 1L)

        val txId = "TX-ROLLBACK-CAS"
        val receiptGlobalId = UUID.randomUUID().toString()
        val expiry = System.currentTimeMillis() + 86400000L * 365

        // Pass expectedPoVersion = 999L which does not match current version 1L
        var failed = false
        try {
            repository.executeGoodsReceiptTransaction(
                poId = poId,
                poLineId = lineId,
                branchId = branchA,
                quantityReceived = 15,
                batchNumber = "BATCH-FAIL-CAS",
                expiryDate = expiry,
                unitCost = 500.0,
                clientTransactionId = txId,
                receiptGlobalId = receiptGlobalId,
                userUid = testUserUid,
                expectedPoVersion = 999L
            )
        } catch (e: IllegalStateException) {
            failed = true
            assertTrue(e.message!!.contains("Concurrent modification detected"))
        }
        assertTrue("Transaction should have failed on CAS mismatch", failed)

        // Assert COMPLETE ROLLBACK
        val postItem = dao.getInventoryItemById(item.id)!!
        assertEquals(5, postItem.stockQuantity) // Stock unchanged
        val postBatches = dao.getBatchesForItemAndBranchDirect(item.id, branchA)
        assertTrue(postBatches.isEmpty()) // No batch created
        val postLedger = dao.getLedgerEntriesByItem(item.id).first()
        assertTrue(postLedger.isEmpty()) // No ledger created
        val postReceipt = dao.getPurchaseReceiptByClientTransactionId(txId)
        assertNull(postReceipt) // No receipt created
        val postOutbox = dao.getPendingOutboxRecords()
        assertTrue(postOutbox.isEmpty()) // No outbox created
        val postLine = dao.getPurchaseOrderLineById(lineId)!!
        assertEquals(0, postLine.quantityReceived)
        assertEquals(1L, postLine.version)
        val postPo = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_ORDERED, postPo.status)
        assertEquals(1L, postPo.version)
    }

    // =========================================================================
    // 6. Outbox Completeness & Post-Receipt Truth
    // =========================================================================

    @Test
    fun testOutboxCompletenessExactlyFiveRecordsGeneratedWithPostReceiptTruth() = runBlocking {
        val item = createTestItem(124, initialStock = 0)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 50)

        val txId = "TX-OUTBOX-TRUTH-01"
        val receiptGlobalId = UUID.randomUUID().toString()
        val expiry = System.currentTimeMillis() + 86400000L * 365

        val receiptId = repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 50,
            batchNumber = "BATCH-OUTBOX-01",
            expiryDate = expiry,
            unitCost = 750.0,
            supplierInvoiceNumber = "INV-OUTBOX-1",
            clientTransactionId = txId,
            receiptGlobalId = receiptGlobalId,
            userUid = testUserUid
        )
        assertTrue(receiptId > 0)

        val outbox = dao.getPendingOutboxRecords()
        assertEquals(5, outbox.size)

        val entityTypes = outbox.map { it.entityType }.toSet()
        assertTrue(entityTypes.contains("PURCHASE_RECEIPT"))
        assertTrue(entityTypes.contains("PURCHASE_ORDER_LINE"))
        assertTrue(entityTypes.contains("PURCHASE_ORDER"))
        assertTrue(entityTypes.contains("INVENTORY_BATCH"))
        assertTrue(entityTypes.contains("INVENTORY"))

        // Verify all outbox records have valid branch, originatingUserUid, clientTransactionId
        for (record in outbox) {
            assertEquals(branchA, record.branchId)
            assertEquals(testUserUid, record.originatingUserUid)
            assertEquals(txId, record.clientTransactionId)
            assertEquals("UPSERT", record.operationType)
            // Valid JSON check
            val json = JSONObject(record.payloadJson)
            assertNotNull(json)
        }

        // Verify payload truth for PURCHASE_RECEIPT
        val receiptOutbox = outbox.first { it.entityType == "PURCHASE_RECEIPT" }
        val rJson = JSONObject(receiptOutbox.payloadJson)
        assertEquals(receiptGlobalId, rJson.getString("receiptGlobalId"))
        assertEquals(50, rJson.getInt("quantityReceived"))
        assertEquals(750.0, rJson.getDouble("unitCost"), 0.001)
        assertEquals("BATCH-OUTBOX-01", rJson.getString("batchNumber"))

        // Verify payload truth for PURCHASE_ORDER_LINE
        val lineOutbox = outbox.first { it.entityType == "PURCHASE_ORDER_LINE" }
        val lJson = JSONObject(lineOutbox.payloadJson)
        assertEquals(50, lJson.getInt("quantityReceived"))
        assertEquals(PurchaseOrderLine.STATUS_RECEIVED, lJson.getString("status"))
        assertEquals(2L, lJson.getLong("version"))

        // Verify payload truth for PURCHASE_ORDER
        val poOutbox = outbox.first { it.entityType == "PURCHASE_ORDER" }
        val pJson = JSONObject(poOutbox.payloadJson)
        assertEquals(PurchaseOrder.STATUS_RECEIVED, pJson.getString("status"))
        assertEquals(2L, pJson.getLong("version"))

        // Verify payload truth for INVENTORY
        val invOutbox = outbox.first { it.entityType == "INVENTORY" }
        val iJson = JSONObject(invOutbox.payloadJson)
        assertEquals(50, iJson.getInt("stockQuantity"))

        // Verify payload truth for INVENTORY_BATCH
        val batchOutbox = outbox.first { it.entityType == "INVENTORY_BATCH" }
        val bJson = JSONObject(batchOutbox.payloadJson)
        assertEquals(50, bJson.getInt("stockQuantity"))
        assertEquals("BATCH-OUTBOX-01", bJson.getString("batchNumber"))
    }

    // =========================================================================
    // 7. Idempotency & Conflicting Replay Defense
    // =========================================================================

    @Test
    fun testIdempotentReplayReturnsSameReceiptWithZeroSideEffects() = runBlocking {
        val item = createTestItem(125, initialStock = 0)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 50)

        val txId = "TX-IDEM-SAFE-01"
        val receiptGlobalId = UUID.randomUUID().toString()
        val expiry = System.currentTimeMillis() + 86400000L * 365

        // First Execution
        val r1 = repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 25,
            batchNumber = "BATCH-IDEM-01",
            expiryDate = expiry,
            unitCost = 450.0,
            supplierInvoiceNumber = "INV-IDEM-1",
            clientTransactionId = txId,
            receiptGlobalId = receiptGlobalId,
            userUid = testUserUid
        )

        val stockAfterFirst = dao.getInventoryItemById(item.id)!!.stockQuantity
        val batchesAfterFirst = dao.getBatchesForItemAndBranchDirect(item.id, branchA).size
        val ledgerAfterFirst = dao.getLedgerEntriesByItem(item.id).first().size
        val outboxAfterFirst = dao.getPendingOutboxRecords().size
        val lineAfterFirst = dao.getPurchaseOrderLineById(lineId)!!

        // Second Execution (Idempotent Replay)
        val r2 = repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 25,
            batchNumber = "BATCH-IDEM-01",
            expiryDate = expiry,
            unitCost = 450.0,
            supplierInvoiceNumber = "INV-IDEM-1",
            clientTransactionId = txId,
            receiptGlobalId = receiptGlobalId,
            userUid = testUserUid
        )

        assertEquals(r1, r2)
        assertEquals(stockAfterFirst, dao.getInventoryItemById(item.id)!!.stockQuantity)
        assertEquals(batchesAfterFirst, dao.getBatchesForItemAndBranchDirect(item.id, branchA).size)
        assertEquals(ledgerAfterFirst, dao.getLedgerEntriesByItem(item.id).first().size)
        assertEquals(outboxAfterFirst, dao.getPendingOutboxRecords().size)
        assertEquals(lineAfterFirst.version, dao.getPurchaseOrderLineById(lineId)!!.version)
    }

    @Test(expected = IllegalStateException::class)
    fun testConflictingReplayWithDifferentQuantityFailsClosed() = runBlocking {
        val item = createTestItem(126, initialStock = 0)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 50)

        val txId = "TX-CONFLICT-QTY"
        val receiptGlobalId = UUID.randomUUID().toString()
        val expiry = System.currentTimeMillis() + 86400000L * 365

        // First Execution
        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 20,
            batchNumber = "BATCH-CONF-01",
            expiryDate = expiry,
            unitCost = 450.0,
            clientTransactionId = txId,
            receiptGlobalId = receiptGlobalId,
            userUid = testUserUid
        )

        // Conflicting Replay with quantity 30
        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 30, // Conflicting!
            batchNumber = "BATCH-CONF-01",
            expiryDate = expiry,
            unitCost = 450.0,
            clientTransactionId = txId,
            receiptGlobalId = receiptGlobalId,
            userUid = testUserUid
        )
        Unit
    }

    @Test(expected = IllegalStateException::class)
    fun testConflictingReplayWithDifferentBatchFailsClosed() = runBlocking {
        val item = createTestItem(127, initialStock = 0)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 50)

        val txId = "TX-CONFLICT-BATCH"
        val receiptGlobalId = UUID.randomUUID().toString()
        val expiry = System.currentTimeMillis() + 86400000L * 365

        // First Execution
        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 20,
            batchNumber = "BATCH-ORIGINAL",
            expiryDate = expiry,
            unitCost = 450.0,
            clientTransactionId = txId,
            receiptGlobalId = receiptGlobalId,
            userUid = testUserUid
        )

        // Conflicting Replay with different batch
        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 20,
            batchNumber = "BATCH-TAMPERED", // Conflicting!
            expiryDate = expiry,
            unitCost = 450.0,
            clientTransactionId = txId,
            receiptGlobalId = receiptGlobalId,
            userUid = testUserUid
        )
        Unit
    }

    // =========================================================================
    // 8. Concurrency & CAS Version Safety
    // =========================================================================

    @Test(expected = IllegalStateException::class)
    fun testConcurrencyStalePoVersionRejected() = runBlocking {
        val item = createTestItem(128)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED, version = 3L)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 20, version = 1L)
        val expiry = System.currentTimeMillis() + 86400000L * 365

        // Expected version 2L while current PO version is 3L
        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 10,
            batchNumber = "BATCH-CAS-PO",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = "TX-CAS-PO",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid,
            expectedPoVersion = 2L
        )
        Unit
    }

    @Test(expected = IllegalStateException::class)
    fun testConcurrencyStaleLineVersionRejected() = runBlocking {
        val item = createTestItem(129)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED, version = 1L)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 20, version = 4L)
        val expiry = System.currentTimeMillis() + 86400000L * 365

        // Expected line version 2L while current line version is 4L
        repository.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 10,
            batchNumber = "BATCH-CAS-LINE",
            expiryDate = expiry,
            unitCost = 500.0,
            clientTransactionId = "TX-CAS-LINE",
            receiptGlobalId = UUID.randomUUID().toString(),
            userUid = testUserUid,
            expectedLineVersion = 2L
        )
        Unit
    }

    // =========================================================================
    // 9. ViewModel Flow Integration
    // =========================================================================

    private suspend fun waitForCondition(timeoutMs: Long = 3000, condition: () -> Boolean) {
        val start = System.currentTimeMillis()
        while (!condition() && (System.currentTimeMillis() - start) < timeoutMs) {
            kotlinx.coroutines.delay(25)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun testViewModelReceiveGoodsReceiptSuccessAndFlowQuery() = runBlocking {
        val item = createTestItem(130, initialStock = 0)
        val poId = createTestPo(PurchaseOrder.STATUS_ORDERED)
        val lineId = createTestPoLine(poId, item.id.toLong(), quantityOrdered = 40)
        val expiry = System.currentTimeMillis() + 86400000L * 365

        var successResult: Boolean? = null
        var messageResult: String? = null

        viewModel.receiveGoodsReceipt(
            poId = poId,
            poLineId = lineId,
            quantityReceived = 40,
            batchNumber = "BATCH-VM-01",
            expiryDate = expiry,
            unitCost = 500.0,
            supplierInvoiceNumber = "INV-VM-01"
        ) { success, msg ->
            successResult = success
            messageResult = msg
        }

        waitForCondition { successResult != null }

        assertTrue("Goods receipt should succeed: $messageResult", successResult == true)
        val receipts = viewModel.getPurchaseReceiptsForPo(poId).first()
        assertEquals(1, receipts.size)
        assertEquals("BATCH-VM-01", receipts.first().batchNumber)
        assertEquals(40, receipts.first().quantityReceived)
    }
}
