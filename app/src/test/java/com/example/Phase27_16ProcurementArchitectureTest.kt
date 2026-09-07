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
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class Phase27_16ProcurementArchitectureTest {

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
            dao.clearPaymentTransactions()
            dao.clearReceipts()
        }
        repository = PharmacyRepository(dao)
        viewModel = PharmacyViewModel(context as Application)
    }

    @After
    fun tearDown() {
        runBlocking {
            dao.clearAllData()
            dao.clearSyncOutbox()
        }
    }

    @Test
    fun testSupplierCreationAndBranchIsolation() = runBlocking {
        val now = System.currentTimeMillis()
        val supplierA = Supplier(
            id = 0,
            globalId = UUID.randomUUID().toString(),
            branchId = branchA,
            name = "Emzor Pharmaceuticals",
            contactPerson = "Emeka Okonkwo",
            email = "emeka@emzor.com",
            phone = "+2348030001111",
            address = "Ajao Estate, Lagos",
            paymentTerms = "Net 30",
            leadTimeDays = 3,
            isActive = true,
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = 1L
        )
        val sIdA = dao.insertSupplier(supplierA)
        assertTrue(sIdA > 0)

        val supplierB = Supplier(
            id = 0,
            globalId = UUID.randomUUID().toString(),
            branchId = branchB,
            name = "Fidson Healthcare",
            contactPerson = "Adeola Bakare",
            email = "adeola@fidson.com",
            phone = "+2348030002222",
            address = "Obanikoro, Lagos",
            paymentTerms = "Net 15",
            leadTimeDays = 5,
            isActive = true,
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = 1L
        )
        val sIdB = dao.insertSupplier(supplierB)
        assertTrue(sIdB > 0)

        val branchASuppliers = dao.getSuppliersByBranch(branchA).first()
        assertEquals(1, branchASuppliers.size)
        assertEquals("Emzor Pharmaceuticals", branchASuppliers[0].name)

        val branchBSuppliers = dao.getSuppliersByBranch(branchB).first()
        assertEquals(1, branchBSuppliers.size)
        assertEquals("Fidson Healthcare", branchBSuppliers[0].name)
    }

    @Test
    fun testPurchaseOrderCreationTransaction() = runBlocking {
        val now = System.currentTimeMillis()
        // Setup inventory item
        val item = InventoryItem(
            id = 0,
            name = "Paracetamol 500mg",
            dosage = "500mg",
            stockQuantity = 20,
            minRequiredStock = 50,
            category = "Analgesic",
            price = 500.0,
            expiryDate = now + 864000000L,
            batchNumber = "BATCH-INIT-01",
            supplier = "Emzor",
            unitForm = "Tablet",
            lastSoldDate = 0L,
            totalSoldQuantity = 0,
            imageUri = "",
            brand = "Emzor",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val itemId = 101
        dao.insertInventoryItem(item.copy(id = itemId))

        val poGlobalId = UUID.randomUUID().toString()
        val clientTxId = "TX-PO-TEST-01"
        val po = PurchaseOrder(
            id = 0,
            poGlobalId = poGlobalId,
            clientTransactionId = clientTxId,
            poNumber = "PO-10001",
            branchId = branchA,
            supplierId = 1L,
            supplierNameSnapshot = "Emzor Pharmaceuticals",
            status = PurchaseOrder.STATUS_DRAFT,
            orderDate = now,
            expectedDeliveryDate = now + 86400000L * 3,
            totalCost = 15000.0,
            notes = "Urgent replenishment for low stock",
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = 1L
        )

        val lineGlobalId = UUID.randomUUID().toString()
        val line = PurchaseOrderLine(
            id = 0,
            lineGlobalId = lineGlobalId,
            poId = 0L,
            poGlobalId = poGlobalId,
            clientTransactionId = clientTxId,
            branchId = branchA,
            inventoryItemId = itemId.toLong(),
            productNameSnapshot = "Paracetamol 500mg",
            dosageSnapshot = "500mg",
            quantityOrdered = 100,
            quantityReceived = 0,
            unitCost = 150.0,
            totalCost = 15000.0,
            status = PurchaseOrderLine.STATUS_PENDING,
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = 1L
        )

        val outboxRecords = listOf(
            SyncOutboxRecord(
                branchId = branchA,
                entityType = "PURCHASE_ORDER",
                entityId = poGlobalId,
                operationType = "UPSERT",
                payloadJson = "{}",
                clientTransactionId = clientTxId,
                originatingUserUid = testUserUid
            )
        )

        val poId = dao.executePurchaseOrderCreationTransaction(po, listOf(line), outboxRecords)
        assertTrue(poId > 0)

        val createdPo = dao.getPurchaseOrderById(poId)
        assertNotNull(createdPo)
        assertEquals("PO-10001", createdPo!!.poNumber)
        assertEquals(PurchaseOrder.STATUS_DRAFT, createdPo.status)
        assertEquals(15000.0, createdPo.totalCost, 0.001)

        val lines = dao.getPurchaseOrderLinesByPoId(poId)
        assertEquals(1, lines.size)
        assertEquals(poId, lines[0].poId)
        assertEquals(100, lines[0].quantityOrdered)
        assertEquals(0, lines[0].quantityReceived)
    }

    @Test
    fun testPurchaseOrderStatusTransitions() = runBlocking {
        val now = System.currentTimeMillis()
        val poGlobalId = UUID.randomUUID().toString()
        val clientTxId = "TX-PO-STATUS-01"
        val po = PurchaseOrder(
            id = 0,
            poGlobalId = poGlobalId,
            clientTransactionId = clientTxId,
            poNumber = "PO-20001",
            branchId = branchA,
            supplierId = 1L,
            supplierNameSnapshot = "Emzor Pharmaceuticals",
            status = PurchaseOrder.STATUS_DRAFT,
            orderDate = now,
            expectedDeliveryDate = now + 86400000L * 3,
            totalCost = 5000.0,
            notes = "",
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = 1L
        )

        val poId = dao.insertPurchaseOrder(po)

        val outboxApprove = SyncOutboxRecord(
            branchId = branchA,
            entityType = "PURCHASE_ORDER",
            entityId = poGlobalId,
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = clientTxId,
            originatingUserUid = testUserUid
        )

        val outboxSubmit = SyncOutboxRecord(
            branchId = branchA,
            entityType = "PURCHASE_ORDER",
            entityId = poGlobalId,
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = clientTxId,
            originatingUserUid = testUserUid
        )

        // DRAFT -> SUBMITTED
        dao.executePurchaseOrderStatusTransitionTransaction(poId, PurchaseOrder.STATUS_SUBMITTED, branchA, testUserUid, outboxSubmit)
        var updatedPo = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_SUBMITTED, updatedPo.status)

        // SUBMITTED -> APPROVED
        dao.executePurchaseOrderStatusTransitionTransaction(poId, PurchaseOrder.STATUS_APPROVED, branchA, testUserUid, outboxApprove)
        updatedPo = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_APPROVED, updatedPo.status)
        assertTrue((updatedPo.approvedAt ?: 0L) > 0)
        assertEquals(testUserUid, updatedPo.approvedByUserUid)

        // APPROVED -> ORDERED
        val outboxOrder = SyncOutboxRecord(
            branchId = branchA,
            entityType = "PURCHASE_ORDER",
            entityId = poGlobalId,
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = clientTxId,
            originatingUserUid = testUserUid
        )
        dao.executePurchaseOrderStatusTransitionTransaction(poId, PurchaseOrder.STATUS_ORDERED, branchA, testUserUid, outboxOrder)
        updatedPo = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_ORDERED, updatedPo.status)

        // ORDERED -> CANCELLED
        val outboxCancel = SyncOutboxRecord(
            branchId = branchA,
            entityType = "PURCHASE_ORDER",
            entityId = poGlobalId,
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = clientTxId,
            originatingUserUid = testUserUid
        )
        dao.executePurchaseOrderStatusTransitionTransaction(poId, PurchaseOrder.STATUS_CANCELLED, branchA, testUserUid, outboxCancel)
        updatedPo = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_CANCELLED, updatedPo.status)
    }

    @Test
    fun testGoodsReceiptAtomicStockAndLedgerUpdate() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 0,
            name = "Amoxicillin 500mg",
            dosage = "500mg",
            stockQuantity = 10,
            minRequiredStock = 30,
            category = "Antibiotic",
            price = 1200.0,
            expiryDate = now + 864000000L,
            batchNumber = "BATCH-AMOX-01",
            supplier = "GSK",
            unitForm = "Capsule",
            lastSoldDate = 0L,
            totalSoldQuantity = 0,
            imageUri = "",
            brand = "GSK",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val itemId = 201
        dao.insertInventoryItem(item.copy(id = itemId))

        val initialBatch = InventoryBatch(
            id = 2001,
            inventoryItemId = itemId,
            batchNumber = "BATCH-AMOX-01",
            stockQuantity = 10,
            expiryDate = now + 864000000L,
            dateReceived = now,
            supplier = "GSK",
            status = BatchStatus.ACTIVE,
            branchId = branchA,
            originatingUserUid = testUserUid,
            globalId = UUID.randomUUID().toString()
        )
        dao.insertInventoryBatch(initialBatch)

        val poGlobalId = UUID.randomUUID().toString()
        val clientTxId = "TX-PO-RCV-01"
        val po = PurchaseOrder(
            id = 0,
            poGlobalId = poGlobalId,
            clientTransactionId = clientTxId,
            poNumber = "PO-30001",
            branchId = branchA,
            supplierId = 2L,
            supplierNameSnapshot = "GlaxoSmithKline",
            status = PurchaseOrder.STATUS_ORDERED,
            orderDate = now,
            expectedDeliveryDate = now + 86400000L * 2,
            totalCost = 50000.0,
            notes = "",
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = 1L
        )
        val poId = dao.insertPurchaseOrder(po)

        val lineGlobalId = UUID.randomUUID().toString()
        val line = PurchaseOrderLine(
            id = 0,
            lineGlobalId = lineGlobalId,
            poId = poId,
            poGlobalId = poGlobalId,
            clientTransactionId = clientTxId,
            branchId = branchA,
            inventoryItemId = itemId.toLong(),
            productNameSnapshot = "Amoxicillin 500mg",
            dosageSnapshot = "500mg",
            quantityOrdered = 50,
            quantityReceived = 0,
            unitCost = 1000.0,
            totalCost = 50000.0,
            status = PurchaseOrderLine.STATUS_PENDING,
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = 1L
        )
        val lineId = dao.insertPurchaseOrderLine(line)

        // Step 1: Partial Receipt of 30 units
        val receiptTx1 = "TX-RCV-01"
        val receiptGlobalId1 = UUID.randomUUID().toString()
        val newBatchExpiry = now + 86400000L * 365
        val receiptOutbox1 = listOf(
            SyncOutboxRecord(
                branchId = branchA,
                entityType = "PURCHASE_RECEIPT",
                entityId = receiptGlobalId1,
                operationType = "UPSERT",
                payloadJson = "{}",
                clientTransactionId = receiptTx1,
                originatingUserUid = testUserUid
            )
        )

        val receiptId1 = dao.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 30,
            batchNumber = "BATCH-GSK-2026-A",
            expiryDate = newBatchExpiry,
            unitCost = 1000.0,
            supplierInvoiceNumber = "INV-GSK-9901",
            clientTransactionId = receiptTx1,
            receiptGlobalId = receiptGlobalId1,
            userUid = testUserUid,
            outboxRecords = receiptOutbox1
        )
        assertTrue(receiptId1 > 0)

        // Check InventoryItem stock updated: 10 + 30 = 40
        val updatedItem1 = dao.getInventoryItemById(itemId)!!
        assertEquals(40, updatedItem1.stockQuantity)

        // Check Batch created
        val batches1 = dao.getBatchesForItemAndBranchDirect(itemId, branchA)
        val receivedBatch1 = batches1.find { it.batchNumber == "BATCH-GSK-2026-A" }
        assertNotNull(receivedBatch1)
        assertEquals(30, receivedBatch1!!.stockQuantity)
        assertEquals("GlaxoSmithKline", receivedBatch1.supplier)

        // Check PO Line status: PARTIALLY_RECEIVED (30 / 50)
        val updatedLine1 = dao.getPurchaseOrderLineById(lineId)!!
        assertEquals(30, updatedLine1.quantityReceived)
        assertEquals(PurchaseOrderLine.STATUS_PARTIALLY_RECEIVED, updatedLine1.status)

        // Check PO status: PARTIALLY_RECEIVED
        val updatedPo1 = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_PARTIALLY_RECEIVED, updatedPo1.status)

        // Check Ledger Entry
        val ledgerEntries1 = dao.getInventoryLedgerEntriesForBranch(branchA).first()
        val poReceiptEntry = ledgerEntries1.find { it.referenceId == receiptTx1 }
        assertNotNull(poReceiptEntry)
        assertEquals("PURCHASE", poReceiptEntry!!.transactionType)
        assertEquals(30, poReceiptEntry.quantity)

        // Step 2: Final Receipt of remaining 20 units
        val receiptTx2 = "TX-RCV-02"
        val receiptGlobalId2 = UUID.randomUUID().toString()
        val receiptOutbox2 = listOf(
            SyncOutboxRecord(
                branchId = branchA,
                entityType = "PURCHASE_RECEIPT",
                entityId = receiptGlobalId2,
                operationType = "UPSERT",
                payloadJson = "{}",
                clientTransactionId = receiptTx2,
                originatingUserUid = testUserUid
            )
        )

        val receiptId2 = dao.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 20,
            batchNumber = "BATCH-GSK-2026-B",
            expiryDate = newBatchExpiry,
            unitCost = 1000.0,
            supplierInvoiceNumber = "INV-GSK-9902",
            clientTransactionId = receiptTx2,
            receiptGlobalId = receiptGlobalId2,
            userUid = testUserUid,
            outboxRecords = receiptOutbox2
        )
        assertTrue(receiptId2 > 0)

        // Item total stock: 40 + 20 = 60
        val updatedItem2 = dao.getInventoryItemById(itemId)!!
        assertEquals(60, updatedItem2.stockQuantity)

        // Line status: FULLY RECEIVED (50 / 50)
        val updatedLine2 = dao.getPurchaseOrderLineById(lineId)!!
        assertEquals(50, updatedLine2.quantityReceived)
        assertEquals(PurchaseOrderLine.STATUS_RECEIVED, updatedLine2.status)

        // PO status: RECEIVED
        val updatedPo2 = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_RECEIVED, updatedPo2.status)
    }

    @Test
    fun testGoodsReceiptOverReceiptRejection() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 0,
            name = "Ciprofloxacin 500mg",
            dosage = "500mg",
            stockQuantity = 5,
            minRequiredStock = 20,
            category = "Antibiotic",
            price = 1500.0,
            expiryDate = now + 864000000L,
            batchNumber = "BATCH-CIP-01",
            supplier = "Bayer",
            unitForm = "Tablet",
            lastSoldDate = 0L,
            totalSoldQuantity = 0,
            imageUri = "",
            brand = "Bayer",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val itemId = 301
        dao.insertInventoryItem(item.copy(id = itemId))

        val po = PurchaseOrder(
            id = 0,
            poGlobalId = UUID.randomUUID().toString(),
            clientTransactionId = "TX-PO-OVER-01",
            poNumber = "PO-40001",
            branchId = branchA,
            supplierId = 3L,
            supplierNameSnapshot = "Bayer Healthcare",
            status = PurchaseOrder.STATUS_ORDERED,
            orderDate = now,
            expectedDeliveryDate = now + 86400000L * 2,
            totalCost = 10000.0,
            notes = "",
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = 1L
        )
        val poId = dao.insertPurchaseOrder(po)

        val line = PurchaseOrderLine(
            id = 0,
            lineGlobalId = UUID.randomUUID().toString(),
            poId = poId,
            poGlobalId = po.poGlobalId,
            clientTransactionId = "TX-PO-OVER-01",
            branchId = branchA,
            inventoryItemId = itemId.toLong(),
            productNameSnapshot = "Ciprofloxacin 500mg",
            dosageSnapshot = "500mg",
            quantityOrdered = 20,
            quantityReceived = 0,
            unitCost = 500.0,
            totalCost = 10000.0,
            status = PurchaseOrderLine.STATUS_PENDING,
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = 1L
        )
        val lineId = dao.insertPurchaseOrderLine(line)

        // Attempt to receive 25 units when only 20 were ordered -> Must throw IllegalArgumentException
        var failed = false
        try {
            dao.executeGoodsReceiptTransaction(
                poId = poId,
                poLineId = lineId,
                branchId = branchA,
                quantityReceived = 25,
                batchNumber = "BATCH-OVER-01",
                expiryDate = now + 86400000L * 300,
                unitCost = 500.0,
                supplierInvoiceNumber = "INV-OVER",
                clientTransactionId = "TX-RCV-OVER",
                receiptGlobalId = UUID.randomUUID().toString(),
                userUid = testUserUid,
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
        }
        assertTrue("Over-receipt must fail-closed with IllegalArgumentException", failed)

        // Verify stock remains untouched at 5
        val itemCheck = dao.getInventoryItemById(itemId)!!
        assertEquals(5, itemCheck.stockQuantity)
    }

    @Test
    fun testSupplierReturnTransaction() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 0,
            name = "Augmentin 625mg",
            dosage = "625mg",
            stockQuantity = 40,
            minRequiredStock = 10,
            category = "Antibiotic",
            price = 4500.0,
            expiryDate = now + 864000000L,
            batchNumber = "BATCH-AUG-01",
            supplier = "GSK",
            unitForm = "Tablet",
            lastSoldDate = 0L,
            totalSoldQuantity = 0,
            imageUri = "",
            brand = "GSK",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val itemId = 401
        dao.insertInventoryItem(item.copy(id = itemId))

        val batch = InventoryBatch(
            id = 0,
            globalId = UUID.randomUUID().toString(),
            inventoryItemId = itemId.toInt(),
            batchNumber = "BATCH-AUG-01",
            stockQuantity = 40,
            dateReceived = now,
            expiryDate = now + 864000000L,
            costPrice = 3000.0,
            supplier = "GSK",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val batchId = dao.insertInventoryBatch(batch)

        val returnTx = "TX-RET-AUG-01"
        val returnOutbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "SUPPLIER_RETURN",
            entityId = returnTx,
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = returnTx,
            originatingUserUid = testUserUid
        )

        // Return 15 units of defective batch to supplier
        dao.executeSupplierReturnTransaction(
            batchId = batchId,
            branchId = branchA,
            returnQuantity = 15,
            supplierName = "GSK",
            reason = "Damaged packaging / seal broken",
            clientTransactionId = returnTx,
            userUid = testUserUid,
            outboxRecord = returnOutbox
        )

        // Verify Batch Stock: 40 - 15 = 25
        val updatedBatch = dao.getBatchByIdAndBranchDirect(batchId.toInt(), branchA)!!
        assertEquals(25, updatedBatch.stockQuantity)

        // Verify Item Stock: 40 - 15 = 25
        val updatedItem = dao.getInventoryItemById(itemId)!!
        assertEquals(25, updatedItem.stockQuantity)

        // Verify Ledger Entry
        val ledgerEntries = dao.getInventoryLedgerEntriesForBranch(branchA).first()
        val returnEntry = ledgerEntries.find { it.referenceId == returnTx }
        assertNotNull(returnEntry)
        assertEquals("RETURN", returnEntry!!.transactionType)
        assertEquals(-15, returnEntry.quantity)
    }

    @Test
    fun testTenantSecurityFailClosedOnMismatch() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 0,
            name = "Ventolin Inhaler",
            dosage = "100mcg",
            stockQuantity = 20,
            minRequiredStock = 5,
            category = "Respiratory",
            price = 3500.0,
            expiryDate = now + 864000000L,
            batchNumber = "BATCH-VENT-01",
            supplier = "GSK",
            unitForm = "Inhaler",
            lastSoldDate = 0L,
            totalSoldQuantity = 0,
            imageUri = "",
            brand = "GSK",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val itemId = 501
        dao.insertInventoryItem(item.copy(id = itemId))

        val po = PurchaseOrder(
            id = 0,
            poGlobalId = UUID.randomUUID().toString(),
            clientTransactionId = "TX-PO-TENANT-01",
            poNumber = "PO-50001",
            branchId = branchA,
            supplierId = 1L,
            supplierNameSnapshot = "GSK",
            status = PurchaseOrder.STATUS_ORDERED,
            orderDate = now,
            expectedDeliveryDate = now + 86400000L * 2,
            totalCost = 35000.0,
            notes = "",
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = 1L
        )
        val poId = dao.insertPurchaseOrder(po)

        val line = PurchaseOrderLine(
            id = 0,
            lineGlobalId = UUID.randomUUID().toString(),
            poId = poId,
            poGlobalId = po.poGlobalId,
            clientTransactionId = "TX-PO-TENANT-01",
            branchId = branchA,
            inventoryItemId = itemId.toLong(),
            productNameSnapshot = "Ventolin Inhaler",
            dosageSnapshot = "100mcg",
            quantityOrdered = 10,
            quantityReceived = 0,
            unitCost = 3500.0,
            totalCost = 35000.0,
            status = PurchaseOrderLine.STATUS_PENDING,
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = 1L
        )
        val lineId = dao.insertPurchaseOrderLine(line)

        // Attempt to receive goods for branchB while item/PO belong to branchA -> must fail
        var failed = false
        try {
            dao.executeGoodsReceiptTransaction(
                poId = poId,
                poLineId = lineId,
                branchId = branchB, // Mismatch!
                quantityReceived = 5,
                batchNumber = "BATCH-ILLEGAL-01",
                expiryDate = now + 86400000L * 300,
                unitCost = 3500.0,
                supplierInvoiceNumber = "INV-ILLEGAL",
                clientTransactionId = "TX-ILLEGAL",
                receiptGlobalId = UUID.randomUUID().toString(),
                userUid = testUserUid,
                outboxRecords = emptyList()
            )
        } catch (e: IllegalArgumentException) {
            failed = true
        }
        assertTrue("Cross-tenant mutation attempt must throw IllegalArgumentException", failed)
    }

    @Test
    fun testGoodsReceiptIdempotencyZeroDuplicateMutation() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 0,
            name = "Metformin 500mg",
            dosage = "500mg",
            stockQuantity = 0,
            minRequiredStock = 10,
            category = "Antidiabetic",
            price = 600.0,
            expiryDate = now + 864000000L,
            batchNumber = "BATCH-MET-01",
            supplier = "Merck",
            unitForm = "Tablet",
            lastSoldDate = 0L,
            totalSoldQuantity = 0,
            imageUri = "",
            brand = "Merck",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val itemId = 601
        dao.insertInventoryItem(item.copy(id = itemId))

        val po = PurchaseOrder(
            id = 0,
            poGlobalId = UUID.randomUUID().toString(),
            clientTransactionId = "TX-PO-IDEM-01",
            poNumber = "PO-60001",
            branchId = branchA,
            supplierId = 1L,
            supplierNameSnapshot = "Merck",
            status = PurchaseOrder.STATUS_ORDERED,
            orderDate = now,
            expectedDeliveryDate = now + 86400000L * 2,
            totalCost = 25000.0,
            notes = "",
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = 1L
        )
        val poId = dao.insertPurchaseOrder(po)

        val line = PurchaseOrderLine(
            id = 0,
            lineGlobalId = UUID.randomUUID().toString(),
            poId = poId,
            poGlobalId = po.poGlobalId,
            clientTransactionId = "TX-PO-IDEM-01",
            branchId = branchA,
            inventoryItemId = itemId.toLong(),
            productNameSnapshot = "Metformin 500mg",
            dosageSnapshot = "500mg",
            quantityOrdered = 50,
            quantityReceived = 0,
            unitCost = 500.0,
            totalCost = 25000.0,
            status = PurchaseOrderLine.STATUS_PENDING,
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = 1L
        )
        val lineId = dao.insertPurchaseOrderLine(line)

        val receiptTx = "TX-RCV-IDEM-01"
        val receiptGlobalId = UUID.randomUUID().toString()
        val expiry = now + 86400000L * 365
        val outboxRecords = listOf(
            SyncOutboxRecord(
                branchId = branchA,
                entityType = "PURCHASE_RECEIPT",
                entityId = receiptGlobalId,
                operationType = "UPSERT",
                payloadJson = "{\"receiptGlobalId\":\"$receiptGlobalId\"}",
                clientTransactionId = receiptTx,
                originatingUserUid = testUserUid
            )
        )

        // First Execution
        val receiptId1 = dao.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 20,
            batchNumber = "BATCH-MERCK-2026",
            expiryDate = expiry,
            unitCost = 500.0,
            supplierInvoiceNumber = "INV-MERCK-01",
            clientTransactionId = receiptTx,
            receiptGlobalId = receiptGlobalId,
            userUid = testUserUid,
            outboxRecords = outboxRecords
        )
        assertTrue(receiptId1 > 0)

        val initialBatchesCount = dao.getBatchesForItemAndBranchDirect(itemId, branchA).size
        val initialLedgerCount = dao.getLedgerEntryCountForItem(itemId)
        val initialLine = dao.getPurchaseOrderLineById(lineId)!!
        val initialItem = dao.getInventoryItemById(itemId)!!

        assertEquals(1, initialBatchesCount)
        assertEquals(1, initialLedgerCount)
        assertEquals(20, initialLine.quantityReceived)
        assertEquals(20, initialItem.stockQuantity)

        // Idempotent Replay with identical parameters
        val receiptId2 = dao.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = lineId,
            branchId = branchA,
            quantityReceived = 20,
            batchNumber = "BATCH-MERCK-2026",
            expiryDate = expiry,
            unitCost = 500.0,
            supplierInvoiceNumber = "INV-MERCK-01",
            clientTransactionId = receiptTx,
            receiptGlobalId = receiptGlobalId,
            userUid = testUserUid,
            outboxRecords = outboxRecords
        )
        assertEquals(receiptId1, receiptId2)

        // Invariant: ZERO extra batches, ZERO extra ledger entries, ZERO line quantity increments
        val replayBatchesCount = dao.getBatchesForItemAndBranchDirect(itemId, branchA).size
        val replayLedgerCount = dao.getLedgerEntryCountForItem(itemId)
        val replayLine = dao.getPurchaseOrderLineById(lineId)!!
        val replayItem = dao.getInventoryItemById(itemId)!!

        assertEquals(initialBatchesCount, replayBatchesCount)
        assertEquals(initialLedgerCount, replayLedgerCount)
        assertEquals(20, replayLine.quantityReceived)
        assertEquals(20, replayItem.stockQuantity)

        // Conflicting Replay with different quantity -> MUST fail closed
        var conflictFailed = false
        try {
            dao.executeGoodsReceiptTransaction(
                poId = poId,
                poLineId = lineId,
                branchId = branchA,
                quantityReceived = 30, // Conflicting!
                batchNumber = "BATCH-MERCK-2026",
                expiryDate = expiry,
                unitCost = 500.0,
                supplierInvoiceNumber = "INV-MERCK-01",
                clientTransactionId = receiptTx,
                receiptGlobalId = receiptGlobalId,
                userUid = testUserUid,
                outboxRecords = outboxRecords
            )
        } catch (e: IllegalStateException) {
            conflictFailed = true
        }
        assertTrue("Conflicting replay must throw IllegalStateException", conflictFailed)
    }

    @Test
    fun testGoodsReceiptAtomicRollbackOnMalformedOutbox() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 0,
            name = "Omeprazole 20mg",
            dosage = "20mg",
            stockQuantity = 0,
            minRequiredStock = 5,
            category = "Gastrointestinal",
            price = 800.0,
            expiryDate = now + 864000000L,
            batchNumber = "BATCH-OMEP-01",
            supplier = "AstraZeneca",
            unitForm = "Capsule",
            lastSoldDate = 0L,
            totalSoldQuantity = 0,
            imageUri = "",
            brand = "AstraZeneca",
            branchId = branchA,
            originatingUserUid = testUserUid
        )
        val itemId = 701
        dao.insertInventoryItem(item.copy(id = itemId))

        val po = PurchaseOrder(
            id = 0,
            poGlobalId = UUID.randomUUID().toString(),
            clientTransactionId = "TX-PO-ROLLBACK-01",
            poNumber = "PO-70001",
            branchId = branchA,
            supplierId = 1L,
            supplierNameSnapshot = "AstraZeneca",
            status = PurchaseOrder.STATUS_ORDERED,
            orderDate = now,
            expectedDeliveryDate = now + 86400000L * 2,
            totalCost = 8000.0,
            notes = "",
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = 1L
        )
        val poId = dao.insertPurchaseOrder(po)

        val line = PurchaseOrderLine(
            id = 0,
            lineGlobalId = UUID.randomUUID().toString(),
            poId = poId,
            poGlobalId = po.poGlobalId,
            clientTransactionId = "TX-PO-ROLLBACK-01",
            branchId = branchA,
            inventoryItemId = itemId.toLong(),
            productNameSnapshot = "Omeprazole 20mg",
            dosageSnapshot = "20mg",
            quantityOrdered = 10,
            quantityReceived = 0,
            unitCost = 800.0,
            totalCost = 8000.0,
            status = PurchaseOrderLine.STATUS_PENDING,
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = 1L
        )
        val lineId = dao.insertPurchaseOrderLine(line)

        val receiptTx = "TX-RCV-ROLLBACK-01"
        val receiptGlobalId = UUID.randomUUID().toString()
        val malformedOutbox = listOf(
            SyncOutboxRecord(
                branchId = branchA,
                entityType = "PURCHASE_RECEIPT",
                entityId = receiptGlobalId,
                operationType = "UPSERT",
                payloadJson = "NOT_A_JSON{",
                clientTransactionId = receiptTx,
                originatingUserUid = testUserUid
            )
        )

        var rollbackFailed = false
        try {
            dao.executeGoodsReceiptTransaction(
                poId = poId,
                poLineId = lineId,
                branchId = branchA,
                quantityReceived = 10,
                batchNumber = "BATCH-OMEP-2026",
                expiryDate = now + 86400000L * 300,
                unitCost = 800.0,
                supplierInvoiceNumber = "INV-AZ-01",
                clientTransactionId = receiptTx,
                receiptGlobalId = receiptGlobalId,
                userUid = testUserUid,
                outboxRecords = malformedOutbox
            )
        } catch (e: Exception) {
            rollbackFailed = true
        }
        assertTrue("Malformed outbox must trigger exception and rollback", rollbackFailed)

        // Verify full atomic rollback
        val itemAfter = dao.getInventoryItemById(itemId)!!
        assertEquals(0, itemAfter.stockQuantity)

        val batchesAfter = dao.getBatchesForItemAndBranchDirect(itemId, branchA)
        assertTrue(batchesAfter.isEmpty())

        val receiptsAfter = dao.getPurchaseReceiptsByPoId(poId)
        assertTrue(receiptsAfter.isEmpty())

        val lineAfter = dao.getPurchaseOrderLineById(lineId)!!
        assertEquals(0, lineAfter.quantityReceived)
        assertEquals(PurchaseOrderLine.STATUS_PENDING, lineAfter.status)
    }
}
