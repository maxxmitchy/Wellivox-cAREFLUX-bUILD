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
class ProcurementSlice2WorkflowTest {

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var repository: PharmacyRepository
    private lateinit var viewModel: PharmacyViewModel

    private val branchA = "BRANCH_LAGOS_MAIN"
    private val branchB = "BRANCH_ABUJA_MAIN"
    private val testUserUid = "USR_TEST_PHARMACIST_01"

    private fun awaitViewModelResult(
        action: ((Boolean, String) -> Unit) -> Unit
    ): Pair<Boolean, String> {
        var result: Pair<Boolean, String>? = null
        action { success, message -> result = success to message }
        val deadline = System.currentTimeMillis() + 5000L
        while (result == null && System.currentTimeMillis() < deadline) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            Thread.sleep(10L)
        }
        org.junit.Assert.assertNotNull("ViewModel result callback timed out", result)
        return result!!
    }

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

    private suspend fun createTestPurchaseOrder(
        initialStatus: String = PurchaseOrder.STATUS_DRAFT,
        initialNotes: String = "Test order notes",
        branchId: String = branchA,
        version: Long = 1L
    ): Pair<Long, String> {
        val now = System.currentTimeMillis()
        val poGlobalId = UUID.randomUUID().toString()
        val clientTxId = "TX-" + UUID.randomUUID().toString().take(8)

        val po = PurchaseOrder(
            id = 0L,
            poGlobalId = poGlobalId,
            clientTransactionId = clientTxId,
            poNumber = "PO-SLICE2-${System.currentTimeMillis() % 100000}",
            branchId = branchId,
            supplierId = 100L,
            supplierNameSnapshot = "Pharma Distribution Ltd",
            status = initialStatus,
            orderDate = now,
            expectedDeliveryDate = now + 86400000L * 3,
            totalCost = 15000.0,
            notes = initialNotes,
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = version
        )
        val poId = dao.insertPurchaseOrder(po)

        val itemId = 101
        val item = InventoryItem(
            id = itemId,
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
            branchId = branchId,
            originatingUserUid = testUserUid
        )
        dao.insertInventoryItem(item)

        val initialBatch = InventoryBatch(
            id = 2001,
            inventoryItemId = itemId,
            batchNumber = "BATCH-INIT-01",
            stockQuantity = 20,
            costPrice = 150.0,
            price = 500.0,
            supplier = "Emzor",
            expiryDate = now + 864000000L,
            dateReceived = now,
            status = BatchStatus.ACTIVE,
            branchId = branchId,
            originatingUserUid = testUserUid,
            globalId = UUID.randomUUID().toString()
        )
        dao.insertInventoryBatch(initialBatch)

        val line = PurchaseOrderLine(
            id = 0L,
            lineGlobalId = UUID.randomUUID().toString(),
            poId = poId,
            poGlobalId = poGlobalId,
            clientTransactionId = clientTxId,
            branchId = branchId,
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
        dao.insertPurchaseOrderLine(line)

        return Pair(poId, poGlobalId)
    }

    private fun createOutboxRecord(poGlobalId: String, branchId: String = branchA): SyncOutboxRecord {
        return SyncOutboxRecord(
            branchId = branchId,
            entityType = "PURCHASE_ORDER",
            entityId = poGlobalId,
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = UUID.randomUUID().toString(),
            originatingUserUid = testUserUid
        )
    }

    // 1. DRAFT cannot transition directly to APPROVED
    @Test
    fun test01_draftCannotTransitionDirectlyToApproved_DomainAndDaoReject() = runBlocking {
        assertFalse(
            "Domain state machine must reject DRAFT -> APPROVED bypass",
            PurchaseOrder.canTransition(PurchaseOrder.STATUS_DRAFT, PurchaseOrder.STATUS_APPROVED)
        )

        val (poId, poGlobalId) = createTestPurchaseOrder(initialStatus = PurchaseOrder.STATUS_DRAFT)
        val outbox = createOutboxRecord(poGlobalId)

        try {
            dao.executePurchaseOrderStatusTransitionTransaction(
                poId = poId,
                newStatus = PurchaseOrder.STATUS_APPROVED,
                branchId = branchA,
                userUid = testUserUid,
                outboxRecord = outbox
            )
            fail("DAO must reject direct DRAFT -> APPROVED transition")
        } catch (e: IllegalStateException) {
            assertTrue(e.message?.contains("Illegal PO status transition") == true)
        }

        val po = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_DRAFT, po.status)
        assertEquals(1L, po.version)
    }

    // 2. Happy path: DRAFT -> SUBMITTED -> APPROVED
    @Test
    fun test02_draftToSubmittedToApprovedSuccess() = runBlocking {
        assertTrue(PurchaseOrder.canTransition(PurchaseOrder.STATUS_DRAFT, PurchaseOrder.STATUS_SUBMITTED))
        assertTrue(PurchaseOrder.canTransition(PurchaseOrder.STATUS_SUBMITTED, PurchaseOrder.STATUS_APPROVED))

        val (poId, poGlobalId) = createTestPurchaseOrder(initialStatus = PurchaseOrder.STATUS_DRAFT)

        // DRAFT -> SUBMITTED
        val outboxSubmit = createOutboxRecord(poGlobalId)
        dao.executePurchaseOrderStatusTransitionTransaction(
            poId = poId,
            newStatus = PurchaseOrder.STATUS_SUBMITTED,
            branchId = branchA,
            userUid = testUserUid,
            outboxRecord = outboxSubmit,
            expectedVersion = 1L
        )

        var po = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_SUBMITTED, po.status)
        assertEquals(2L, po.version)
        assertNull(po.approvedAt)

        // SUBMITTED -> APPROVED
        val outboxApprove = createOutboxRecord(poGlobalId)
        dao.executePurchaseOrderStatusTransitionTransaction(
            poId = poId,
            newStatus = PurchaseOrder.STATUS_APPROVED,
            branchId = branchA,
            userUid = testUserUid,
            outboxRecord = outboxApprove,
            expectedVersion = 2L
        )

        po = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_APPROVED, po.status)
        assertEquals(3L, po.version)
        assertNotNull(po.approvedAt)
        assertEquals(testUserUid, po.approvedByUserUid)
    }

    // 3. APPROVED -> ORDERED
    @Test
    fun test03_approvedToOrderedSuccess() = runBlocking {
        assertTrue(PurchaseOrder.canTransition(PurchaseOrder.STATUS_APPROVED, PurchaseOrder.STATUS_ORDERED))

        val (poId, poGlobalId) = createTestPurchaseOrder(initialStatus = PurchaseOrder.STATUS_APPROVED)
        val outbox = createOutboxRecord(poGlobalId)

        dao.executePurchaseOrderStatusTransitionTransaction(
            poId = poId,
            newStatus = PurchaseOrder.STATUS_ORDERED,
            branchId = branchA,
            userUid = testUserUid,
            outboxRecord = outbox,
            expectedVersion = 1L
        )

        val po = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_ORDERED, po.status)
        assertEquals(2L, po.version)
    }

    // 4. ORDERED -> PARTIALLY_RECEIVED
    @Test
    fun test04_orderedToPartiallyReceivedSuccess() = runBlocking {
        assertTrue(PurchaseOrder.canTransition(PurchaseOrder.STATUS_ORDERED, PurchaseOrder.STATUS_PARTIALLY_RECEIVED))

        val (poId, poGlobalId) = createTestPurchaseOrder(initialStatus = PurchaseOrder.STATUS_ORDERED)
        val outbox = createOutboxRecord(poGlobalId)

        dao.executePurchaseOrderStatusTransitionTransaction(
            poId = poId,
            newStatus = PurchaseOrder.STATUS_PARTIALLY_RECEIVED,
            branchId = branchA,
            userUid = testUserUid,
            outboxRecord = outbox,
            expectedVersion = 1L
        )

        val po = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_PARTIALLY_RECEIVED, po.status)
        assertEquals(2L, po.version)
    }

    // 5. ORDERED -> RECEIVED
    @Test
    fun test05_orderedToReceivedSuccess() = runBlocking {
        assertTrue(PurchaseOrder.canTransition(PurchaseOrder.STATUS_ORDERED, PurchaseOrder.STATUS_RECEIVED))

        val (poId, poGlobalId) = createTestPurchaseOrder(initialStatus = PurchaseOrder.STATUS_ORDERED)
        val outbox = createOutboxRecord(poGlobalId)

        dao.executePurchaseOrderStatusTransitionTransaction(
            poId = poId,
            newStatus = PurchaseOrder.STATUS_RECEIVED,
            branchId = branchA,
            userUid = testUserUid,
            outboxRecord = outbox,
            expectedVersion = 1L
        )

        val po = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_RECEIVED, po.status)
        assertEquals(2L, po.version)
    }

    // 6. PARTIALLY_RECEIVED -> RECEIVED
    @Test
    fun test06_partiallyReceivedToReceivedSuccess() = runBlocking {
        assertTrue(PurchaseOrder.canTransition(PurchaseOrder.STATUS_PARTIALLY_RECEIVED, PurchaseOrder.STATUS_RECEIVED))

        val (poId, poGlobalId) = createTestPurchaseOrder(initialStatus = PurchaseOrder.STATUS_PARTIALLY_RECEIVED)
        val outbox = createOutboxRecord(poGlobalId)

        dao.executePurchaseOrderStatusTransitionTransaction(
            poId = poId,
            newStatus = PurchaseOrder.STATUS_RECEIVED,
            branchId = branchA,
            userUid = testUserUid,
            outboxRecord = outbox,
            expectedVersion = 1L
        )

        val po = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_RECEIVED, po.status)
        assertEquals(2L, po.version)
    }

    // 7. PARTIALLY_RECEIVED -> CLOSED
    @Test
    fun test07_partiallyReceivedToClosedSuccess() = runBlocking {
        assertTrue(PurchaseOrder.canTransition(PurchaseOrder.STATUS_PARTIALLY_RECEIVED, PurchaseOrder.STATUS_CLOSED))

        val (poId, poGlobalId) = createTestPurchaseOrder(initialStatus = PurchaseOrder.STATUS_PARTIALLY_RECEIVED)
        val outbox = createOutboxRecord(poGlobalId)

        dao.executePurchaseOrderStatusTransitionTransaction(
            poId = poId,
            newStatus = PurchaseOrder.STATUS_CLOSED,
            branchId = branchA,
            userUid = testUserUid,
            outboxRecord = outbox,
            expectedVersion = 1L
        )

        val po = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_CLOSED, po.status)
        assertEquals(2L, po.version)
    }

    // 8. RECEIVED -> CLOSED
    @Test
    fun test08_receivedToClosedSuccess() = runBlocking {
        assertTrue(PurchaseOrder.canTransition(PurchaseOrder.STATUS_RECEIVED, PurchaseOrder.STATUS_CLOSED))

        val (poId, poGlobalId) = createTestPurchaseOrder(initialStatus = PurchaseOrder.STATUS_RECEIVED)
        val outbox = createOutboxRecord(poGlobalId)

        dao.executePurchaseOrderStatusTransitionTransaction(
            poId = poId,
            newStatus = PurchaseOrder.STATUS_CLOSED,
            branchId = branchA,
            userUid = testUserUid,
            outboxRecord = outbox,
            expectedVersion = 1L
        )

        val po = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_CLOSED, po.status)
        assertEquals(2L, po.version)
    }

    // 9. Terminal states CANCELLED and CLOSED cannot transition to anything
    @Test
    fun test09_terminalStatusCancelledAndClosedCannotTransition() = runBlocking {
        for (target in PurchaseOrder.VALID_STATUSES) {
            if (target != PurchaseOrder.STATUS_CANCELLED) {
                assertFalse(PurchaseOrder.canTransition(PurchaseOrder.STATUS_CANCELLED, target))
            }
            if (target != PurchaseOrder.STATUS_CLOSED) {
                assertFalse(PurchaseOrder.canTransition(PurchaseOrder.STATUS_CLOSED, target))
            }
        }

        val (cancelledPoId, cancelledGlobalId) = createTestPurchaseOrder(initialStatus = PurchaseOrder.STATUS_CANCELLED)
        val outbox = createOutboxRecord(cancelledGlobalId)

        try {
            dao.executePurchaseOrderStatusTransitionTransaction(
                poId = cancelledPoId,
                newStatus = PurchaseOrder.STATUS_DRAFT,
                branchId = branchA,
                userUid = testUserUid,
                outboxRecord = outbox
            )
            fail("Cannot transition from CANCELLED")
        } catch (e: IllegalStateException) {
            assertTrue(e.message?.contains("Illegal PO status transition") == true)
        }
    }

    // 10. Arbitrary illegal transitions rejected
    @Test
    fun test10_illegalTransitionsRejectedByDomainAndDao() = runBlocking {
        val illegalPairs = listOf(
            PurchaseOrder.STATUS_DRAFT to PurchaseOrder.STATUS_ORDERED,
            PurchaseOrder.STATUS_DRAFT to PurchaseOrder.STATUS_RECEIVED,
            PurchaseOrder.STATUS_SUBMITTED to PurchaseOrder.STATUS_ORDERED,
            PurchaseOrder.STATUS_SUBMITTED to PurchaseOrder.STATUS_RECEIVED,
            PurchaseOrder.STATUS_APPROVED to PurchaseOrder.STATUS_DRAFT,
            PurchaseOrder.STATUS_APPROVED to PurchaseOrder.STATUS_RECEIVED,
            PurchaseOrder.STATUS_ORDERED to PurchaseOrder.STATUS_DRAFT,
            PurchaseOrder.STATUS_RECEIVED to PurchaseOrder.STATUS_ORDERED
        )

        for ((from, to) in illegalPairs) {
            assertFalse("Transition $from -> $to must be illegal", PurchaseOrder.canTransition(from, to))
        }
    }

    // 11. Fail-closed authorization: unknown, blank, or null roles are rejected
    @Test
    fun test11_failClosedAuthorization_unknownAndBlankRolesRejected() {
        assertFalse(PharmacyViewModel.isRoleAuthorizedForProcurement(null))
        assertFalse(PharmacyViewModel.isRoleAuthorizedForProcurement(""))
        assertFalse(PharmacyViewModel.isRoleAuthorizedForProcurement("   "))
        assertFalse(PharmacyViewModel.isRoleAuthorizedForProcurement("unknown_role"))
        assertFalse(PharmacyViewModel.isRoleAuthorizedForProcurement("intern"))
        assertFalse(PharmacyViewModel.isRoleAuthorizedForProcurement("cleaner"))
        assertFalse(PharmacyViewModel.isRoleAuthorizedForProcurement("auditor"))

        viewModel.setCurrentPharmacistRole("unrecognized_role")
        assertFalse(viewModel.isCurrentUserAuthorizedForProcurement())
        assertFalse(viewModel.canCurrentUserApprovePo())
        assertFalse(viewModel.canCurrentUserDispatchPo())
        assertFalse(viewModel.canCurrentUserClosePo())
        assertFalse(viewModel.canCurrentUserCancelPo())

        val approve = awaitViewModelResult { callback -> viewModel.approvePurchaseOrder(1L, callback) }
        assertFalse(approve.first)
        assertTrue(approve.second.contains("not authorized"))

        val order = awaitViewModelResult { callback -> viewModel.orderPurchaseOrder(1L, callback) }
        assertFalse(order.first)
        assertTrue(order.second.contains("not authorized"))

        val close = awaitViewModelResult { callback -> viewModel.closePurchaseOrder(1L, callback) }
        assertFalse(close.first)
        assertTrue(close.second.contains("not authorized"))

        val cancel = awaitViewModelResult { callback -> viewModel.cancelPurchaseOrder(1L, "Test reason", callback) }
        assertFalse(cancel.first)
        assertTrue(cancel.second.contains("not authorized"))
    }

    // 12. Fail-closed authorization: Cashier and Sales Assistant rejected
    @Test
    fun test12_failClosedAuthorization_cashierAndSalesAssistantRejected() {
        assertFalse(PharmacyViewModel.isRoleAuthorizedForProcurement("cashier"))
        assertFalse(PharmacyViewModel.isRoleAuthorizedForProcurement("sales assistant"))
        assertFalse(PharmacyViewModel.isRoleAuthorizedForProcurement("attendant"))
        assertFalse(PharmacyViewModel.isRoleAuthorizedForProcurement("guest"))

        viewModel.setCurrentPharmacistRole("cashier")
        assertFalse(viewModel.canCurrentUserApprovePo())
        assertFalse(viewModel.canCurrentUserDispatchPo())
        assertFalse(viewModel.canCurrentUserClosePo())
        assertFalse(viewModel.canCurrentUserCancelPo())
    }

    // 13. Fail-closed authorization: Authorized roles accepted
    @Test
    fun test13_failClosedAuthorization_authorizedRolesAccepted() {
        val authorizedRoles = listOf(
            "pharmacist",
            "Pharmacist",
            "PHARMACIST",
            "branch manager",
            "Branch Manager",
            "manager",
            "admin",
            "Admin",
            "superadmin",
            "systemadmin",
            "system administrator"
        )
        for (role in authorizedRoles) {
            assertTrue("Role '$role' must be authorized", PharmacyViewModel.isRoleAuthorizedForProcurement(role))
        }

        viewModel.setCurrentPharmacistRole("branch manager")
        assertTrue(viewModel.canCurrentUserApprovePo())
        assertTrue(viewModel.canCurrentUserDispatchPo())
        assertTrue(viewModel.canCurrentUserClosePo())
        assertTrue(viewModel.canCurrentUserCancelPo())
    }

    // 14. Optimistic concurrency: Rejection of stale version via expectedVersion preflight
    @Test
    fun test14_optimisticConcurrency_detectsStaleVersionPreflight() = runBlocking {
        val (poId, poGlobalId) = createTestPurchaseOrder(initialStatus = PurchaseOrder.STATUS_SUBMITTED, version = 2L)
        val outbox = createOutboxRecord(poGlobalId)

        try {
            // PO is version 2, but client claims version 1
            dao.executePurchaseOrderStatusTransitionTransaction(
                poId = poId,
                newStatus = PurchaseOrder.STATUS_APPROVED,
                branchId = branchA,
                userUid = testUserUid,
                outboxRecord = outbox,
                expectedVersion = 1L
            )
            fail("Stale version must be rejected")
        } catch (e: IllegalStateException) {
            assertTrue("Exception message should indicate stale version", e.message?.contains("Stale PO state") == true)
        }

        val po = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_SUBMITTED, po.status)
        assertEquals(2L, po.version)
    }

    // 15. Optimistic concurrency: Atomic CAS rejection when version changes mid-flight
    @Test
    fun test15_optimisticConcurrency_atomicCasRejection() = runBlocking {
        val (poId, _) = createTestPurchaseOrder(initialStatus = PurchaseOrder.STATUS_SUBMITTED, version = 5L)

        // Directly invoke CAS with wrong expectedVersion to verify zero rows updated
        val rowsUpdated = dao.compareAndSwapPurchaseOrderStatus(
            poId = poId,
            branchId = branchA,
            expectedVersion = 4L, // Mismatched version
            newStatus = PurchaseOrder.STATUS_APPROVED,
            updatedAt = System.currentTimeMillis(),
            now = System.currentTimeMillis(),
            userUid = testUserUid,
            notes = "Notes"
        )

        assertEquals("Zero rows must be updated on version mismatch", 0, rowsUpdated)

        val po = dao.getPurchaseOrderById(poId)!!
        assertEquals(5L, po.version)
        assertEquals(PurchaseOrder.STATUS_SUBMITTED, po.status)
    }

    // 16. Cancellation persists reason locally in PO notes AND in outbox payload
    @Test
    fun test16_cancellationPersistsReasonInLocalPoAndOutbox() = runBlocking {
        val (poId, poGlobalId) = createTestPurchaseOrder(
            initialStatus = PurchaseOrder.STATUS_DRAFT,
            initialNotes = "Initial order note"
        )

        val latch = java.util.concurrent.CountDownLatch(1)
        var resultSuccess = false
        var resultMessage = ""
        viewModel.cancelPurchaseOrder(poId, "Supplier discontinued product line") { success, msg ->
            resultSuccess = success
            resultMessage = msg
            latch.countDown()
        }

        latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        assertTrue("Cancellation should succeed: $resultMessage", resultSuccess)

        val updatedPo = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_CANCELLED, updatedPo.status)
        assertTrue(
            "Local PO notes must contain the cancellation reason",
            updatedPo.notes.contains("[Cancelled: Supplier discontinued product line]")
        )
        assertTrue(
            "Local PO notes should retain original notes",
            updatedPo.notes.contains("Initial order note")
        )

        // Verify outbox record
        val outbox = dao.getPendingOutboxRecords().firstOrNull { it.entityId == poGlobalId }
        assertNotNull("Outbox record must exist", outbox)
        assertTrue(
            "Outbox payload must contain the cancellation reason",
            outbox!!.payloadJson.contains("[Cancelled: Supplier discontinued product line]")
        )
    }

    // 17. Non-cancellation transitions preserve existing notes unchanged
    @Test
    fun test17_nonCancellationPreservesExistingNotes() = runBlocking {
        val originalNotes = "Fragile medicine - keep refrigerated at 4C"
        val (poId, poGlobalId) = createTestPurchaseOrder(
            initialStatus = PurchaseOrder.STATUS_DRAFT,
            initialNotes = originalNotes
        )

        val outboxSubmit = createOutboxRecord(poGlobalId)
        dao.executePurchaseOrderStatusTransitionTransaction(
            poId = poId,
            newStatus = PurchaseOrder.STATUS_SUBMITTED,
            branchId = branchA,
            userUid = testUserUid,
            outboxRecord = outboxSubmit,
            expectedVersion = 1L
        )

        var po = dao.getPurchaseOrderById(poId)!!
        assertEquals(originalNotes, po.notes)

        val outboxApprove = createOutboxRecord(poGlobalId)
        dao.executePurchaseOrderStatusTransitionTransaction(
            poId = poId,
            newStatus = PurchaseOrder.STATUS_APPROVED,
            branchId = branchA,
            userUid = testUserUid,
            outboxRecord = outboxApprove,
            expectedVersion = 2L
        )

        po = dao.getPurchaseOrderById(poId)!!
        assertEquals(originalNotes, po.notes)
    }

    // 18. Unit cost zero rejected in goods receipt (ViewModel and DAO)
    @Test
    fun test18_unitCostZeroRejectedInGoodsReceipt() = runBlocking {
        val (poId, _) = createTestPurchaseOrder(initialStatus = PurchaseOrder.STATUS_ORDERED)
        val line = dao.getPurchaseOrderLinesByPoId(poId).first()

        // Test ViewModel rejection
        val (vmSuccess, vmMessage) = awaitViewModelResult { callback ->
            viewModel.receiveGoodsReceipt(
                poId = poId,
                poLineId = line.id,
                quantityReceived = 10,
                batchNumber = "BATCH-001",
                expiryDate = System.currentTimeMillis() + 86400000L * 100,
                unitCost = 0.0,
                onResult = callback
            )
        }
        assertFalse(vmSuccess)
        assertEquals("Unit cost must be greater than zero.", vmMessage)

        // Test DAO transaction rejection
        try {
            dao.executeGoodsReceiptTransaction(
                poId = poId,
                poLineId = line.id,
                branchId = branchA,
                quantityReceived = 10,
                batchNumber = "BATCH-001",
                expiryDate = System.currentTimeMillis() + 86400000L * 100,
                unitCost = 0.0,
                supplierInvoiceNumber = "INV-001",
                receiptGlobalId = UUID.randomUUID().toString(),
                clientTransactionId = "TX-RCV-001",
                userUid = testUserUid,
                outboxRecords = emptyList()
            )
            fail("DAO must reject unitCost = 0.0")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("unitCost must be > 0") == true)
        }
    }

    // 19. Unit cost negative rejected in goods receipt
    @Test
    fun test19_unitCostNegativeRejectedInGoodsReceipt() = runBlocking {
        val (poId, _) = createTestPurchaseOrder(initialStatus = PurchaseOrder.STATUS_ORDERED)
        val line = dao.getPurchaseOrderLinesByPoId(poId).first()

        val (vmSuccess, vmMessage) = awaitViewModelResult { callback ->
            viewModel.receiveGoodsReceipt(
                poId = poId,
                poLineId = line.id,
                quantityReceived = 10,
                batchNumber = "BATCH-002",
                expiryDate = System.currentTimeMillis() + 86400000L * 100,
                unitCost = -15.5,
                onResult = callback
            )
        }
        assertFalse(vmSuccess)
        assertEquals("Unit cost must be greater than zero.", vmMessage)

        try {
            dao.executeGoodsReceiptTransaction(
                poId = poId,
                poLineId = line.id,
                branchId = branchA,
                quantityReceived = 10,
                batchNumber = "BATCH-002",
                expiryDate = System.currentTimeMillis() + 86400000L * 100,
                unitCost = -15.5,
                supplierInvoiceNumber = "INV-002",
                receiptGlobalId = UUID.randomUUID().toString(),
                clientTransactionId = "TX-RCV-002",
                userUid = testUserUid,
                outboxRecords = emptyList()
            )
            fail("DAO must reject negative unitCost")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("unitCost must be > 0") == true)
        }
    }

    // 20. Unit cost strictly positive accepted in goods receipt
    @Test
    fun test20_unitCostPositiveAcceptedInGoodsReceipt() = runBlocking {
        val (poId, _) = createTestPurchaseOrder(initialStatus = PurchaseOrder.STATUS_ORDERED)
        val line = dao.getPurchaseOrderLinesByPoId(poId).first()

        val receiptGlobalId = UUID.randomUUID().toString()
        val clientTxId = "TX-RCV-OK-01"

        dao.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = line.id,
            branchId = branchA,
            quantityReceived = 20,
            batchNumber = "BATCH-POS-001",
            expiryDate = System.currentTimeMillis() + 86400000L * 180,
            unitCost = 48.5,
            supplierInvoiceNumber = "INV-OK-01",
            receiptGlobalId = receiptGlobalId,
            clientTransactionId = clientTxId,
            userUid = testUserUid,
            outboxRecords = emptyList()
        )

        val updatedLine = dao.getPurchaseOrderLinesByPoId(poId).first()
        assertEquals(20, updatedLine.quantityReceived)

        val updatedPo = dao.getPurchaseOrderById(poId)!!
        assertEquals(PurchaseOrder.STATUS_PARTIALLY_RECEIVED, updatedPo.status)

        val inventoryItem = dao.getInventoryItemById(line.inventoryItemId.toInt())!!
        assertEquals(40, inventoryItem.stockQuantity)
    }

    // 21. Branch isolation enforced in transitions
    @Test
    fun test21_branchIsolationEnforcedInTransitions() = runBlocking {
        val (poId, poGlobalId) = createTestPurchaseOrder(branchId = branchA)
        val outbox = createOutboxRecord(poGlobalId, branchId = branchB)

        try {
            // Attempting transition with mismatched branch
            dao.executePurchaseOrderStatusTransitionTransaction(
                poId = poId,
                newStatus = PurchaseOrder.STATUS_SUBMITTED,
                branchId = branchB, // Different branch
                userUid = testUserUid,
                outboxRecord = outbox
            )
            fail("Mismatched branch must be rejected")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("Branch mismatch") == true)
        }
    }

    // 22. Outbox lineage enforced in transitions
    @Test
    fun test22_outboxLineageEnforcedInTransitions() = runBlocking {
        val (poId, poGlobalId) = createTestPurchaseOrder(branchId = branchA)

        // Outbox record with blank originatingUserUid
        val invalidOutbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "PURCHASE_ORDER",
            entityId = poGlobalId,
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = UUID.randomUUID().toString(),
            originatingUserUid = "" // Blank lineage
        )

        try {
            dao.executePurchaseOrderStatusTransitionTransaction(
                poId = poId,
                newStatus = PurchaseOrder.STATUS_SUBMITTED,
                branchId = branchA,
                userUid = testUserUid,
                outboxRecord = invalidOutbox
            )
            fail("Mismatched outbox lineage must be rejected")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("Outbox lineage mismatch") == true)
        }
    }
}
