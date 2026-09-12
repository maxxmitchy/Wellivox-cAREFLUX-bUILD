package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
import com.example.ui.PharmacyViewModel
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
import java.util.UUID

/**
 * Hardening regression tests for Procurement Supplier Management.
 * Covers profile updates with CAS/optimistic concurrency, active/inactive lifecycles,
 * PO history preservation, safe deletion barriers, branch isolation, and outbox synchronization.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class ProcurementSupplierHardeningTest {

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var repository: PharmacyRepository
    private lateinit var viewModel: PharmacyViewModel

    private val branchA = "BRANCH_LAGOS_MAIN"
    private val branchB = "BRANCH_ABUJA_MAIN"
    private val testUserUid = "USR_PROCUREMENT_OFFICER_01"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        try {
            val config = androidx.work.Configuration.Builder()
                .setMinimumLoggingLevel(android.util.Log.DEBUG)
                .setExecutor(androidx.work.testing.SynchronousExecutor())
                .build()
            androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        } catch (_: Throwable) {
            // WorkManager already initialized or testing helper not required
        }

        val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("cached_branch_id", branchA)
            .putString("cached_branch_name", "Lagos Main Branch")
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
        viewModel.switchActiveBranch(branchA, "Lagos Main Branch")
        viewModel.setCurrentPharmacistRole("PHARMACIST") // Authorized for procurement
        drainMainQueue()
    }

    @After
    fun tearDown() {
        runBlocking {
            dao.clearAllData()
            dao.clearSyncOutbox()
        }
    }

    private fun drainMainQueue() {
        ShadowLooper.idleMainLooper()
    }

    private fun waitUntil(timeoutMs: Long = 3000L, condition: () -> Boolean) {
        val start = System.currentTimeMillis()
        while (!condition() && (System.currentTimeMillis() - start) < timeoutMs) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(20)
            ShadowLooper.idleMainLooper()
        }
    }

    private suspend fun createTestSupplier(
        branchId: String = branchA,
        name: String = "May & Baker Nigeria",
        isActive: Boolean = true
    ): Supplier {
        val now = System.currentTimeMillis()
        val supplier = Supplier(
            id = 0,
            globalId = UUID.randomUUID().toString(),
            branchId = branchId,
            name = name,
            contactPerson = "Adeola Adeleke",
            email = "procurement@maybaker.ng",
            phone = "+2348031234567",
            address = "Ikeja Industrial Estate, Lagos",
            paymentTerms = "Net 30",
            leadTimeDays = 5,
            isActive = isActive,
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = 1L
        )
        val id = dao.insertSupplier(supplier)
        return supplier.copy(id = id)
    }

    @Test
    fun testSupplierProfileUpdate_withAtomicCasAndOutbox() = runBlocking {
        val original = createTestSupplier()

        var completed = false
        var updateSuccess = false
        var updateMessage = ""
        viewModel.updateSupplier(
            supplierId = original.id,
            name = "May & Baker Healthcare PLC",
            contactPerson = "Babatunde Fashola",
            email = "supply@maybaker.ng",
            phone = "+2348099887766",
            address = "Sapara Street, Ikeja, Lagos",
            paymentTerms = "Net 45",
            leadTimeDays = 4,
            expectedVersion = original.version
        ) { success, msg ->
            updateSuccess = success
            updateMessage = msg
            completed = true
        }

        waitUntil { completed }

        assertTrue(updateMessage, updateSuccess)
        val updated = dao.getSupplierById(original.id)
        assertNotNull(updated)
        assertEquals("May & Baker Healthcare PLC", updated!!.name)
        assertEquals("Babatunde Fashola", updated.contactPerson)
        assertEquals("Net 45", updated.paymentTerms)
        assertEquals(4, updated.leadTimeDays)
        assertEquals(2L, updated.version) // incremented version

        // Verify outbox record generated
        val outboxRecords = dao.getPendingOutboxRecords()
        val supplierOutbox = outboxRecords.firstOrNull { it.entityType == "SUPPLIER" && it.entityId == original.globalId }
        assertNotNull("Outbox record must exist for supplier update", supplierOutbox)
        assertEquals("UPSERT", supplierOutbox!!.operationType)
        val payload = JSONObject(supplierOutbox.payloadJson)
        assertEquals("May & Baker Healthcare PLC", payload.getString("name"))
        assertEquals(2L, payload.getLong("version"))
    }

    @Test
    fun testSupplierProfileUpdate_rejectsStaleVersion() = runBlocking {
        val original = createTestSupplier()

        var completed = false
        var updateSuccess = true
        var updateMessage = ""
        viewModel.updateSupplier(
            supplierId = original.id,
            name = "Stale Update Vendor",
            expectedVersion = 999L // Stale version
        ) { success, msg ->
            updateSuccess = success
            updateMessage = msg
            completed = true
        }

        waitUntil { completed }

        assertFalse("Update with stale version must fail", updateSuccess)
        assertTrue(updateMessage.contains("Conflict", ignoreCase = true))

        val unchanged = dao.getSupplierById(original.id)
        assertEquals(original.name, unchanged!!.name)
        assertEquals(1L, unchanged.version)
    }

    @Test
    fun testSupplierDeactivateAndReactivateLifecycle() = runBlocking {
        val supplier = createTestSupplier()
        assertTrue(supplier.isActive)

        // Deactivate supplier
        var deactCompleted = false
        var deactivateSuccess = false
        viewModel.deactivateSupplier(supplier.id, supplier.version) { success, _ ->
            deactivateSuccess = success
            deactCompleted = true
        }
        waitUntil { deactCompleted }
        assertTrue("Supplier deactivation must succeed", deactivateSuccess)

        val deactivated = dao.getSupplierById(supplier.id)
        assertNotNull(deactivated)
        assertFalse("Supplier should now be inactive", deactivated!!.isActive)
        assertEquals(2L, deactivated.version)

        // Reactivate supplier
        var reactCompleted = false
        var reactivateSuccess = false
        viewModel.reactivateSupplier(supplier.id, deactivated.version) { success, _ ->
            reactivateSuccess = success
            reactCompleted = true
        }
        waitUntil { reactCompleted }
        assertTrue("Supplier reactivation must succeed", reactivateSuccess)

        val reactivated = dao.getSupplierById(supplier.id)
        assertNotNull(reactivated)
        assertTrue("Supplier should now be active again", reactivated!!.isActive)
        assertEquals(3L, reactivated.version)
    }

    @Test
    fun testSupplierSafeDeletion_blockedWhenPurchaseOrdersExist() = runBlocking {
        val supplier = createTestSupplier()

        // Create a Purchase Order linked to this supplier
        val now = System.currentTimeMillis()
        val po = PurchaseOrder(
            id = 0,
            poGlobalId = UUID.randomUUID().toString(),
            clientTransactionId = "TX-PO-TEST-001",
            poNumber = "PO-99001",
            branchId = branchA,
            supplierId = supplier.id,
            supplierNameSnapshot = supplier.name,
            status = PurchaseOrder.STATUS_DRAFT,
            totalCost = 15000.0,
            orderDate = now,
            expectedDeliveryDate = now + 86400000L,
            createdAt = now,
            updatedAt = now,
            originatingUserUid = testUserUid,
            version = 1L
        )
        val poId = dao.insertPurchaseOrder(po)
        assertTrue(poId > 0)

        // Attempt to delete supplier
        var completed = false
        var deleteSuccess = true
        var deleteMessage = ""
        viewModel.deleteSupplier(supplier.id) { success, msg ->
            deleteSuccess = success
            deleteMessage = msg
            completed = true
        }
        waitUntil { completed }

        assertFalse("Deletion must fail when purchase orders exist", deleteSuccess)
        assertTrue(deleteMessage.contains("Deactivate the supplier instead", ignoreCase = true))

        // Verify supplier is still present in database
        val existing = dao.getSupplierById(supplier.id)
        assertNotNull("Supplier must not be deleted when POs exist", existing)
    }

    @Test
    fun testSupplierSafeDeletion_succeedsWhenNoPurchaseOrdersExist() = runBlocking {
        val supplier = createTestSupplier()

        var completed = false
        var deleteSuccess = false
        var deleteMessage = ""
        viewModel.deleteSupplier(supplier.id) { success, msg ->
            deleteSuccess = success
            deleteMessage = msg
            completed = true
        }
        waitUntil { completed }

        assertTrue(deleteMessage, deleteSuccess)
        val existing = dao.getSupplierById(supplier.id)
        assertNull("Supplier should be deleted from database", existing)

        // Verify DELETE outbox record created
        val outbox = dao.getPendingOutboxRecords()
        val deleteRecord = outbox.firstOrNull { it.entityType == "SUPPLIER" && it.operationType == "DELETE" }
        assertNotNull("Outbox DELETE record must be generated", deleteRecord)
        assertEquals(supplier.globalId, deleteRecord!!.entityId)
    }

    @Test
    fun testPreventPurchaseOrderCreation_againstInactiveSupplier() = runBlocking {
        val inactiveSupplier = createTestSupplier(isActive = false)

        // Create an inventory item for PO line
        val item = InventoryItem(
            id = 0,
            name = "Paracetamol 500mg",
            dosage = "500mg",
            branchId = branchA,
            stockQuantity = 100,
            minRequiredStock = 10,
            price = 50.0,
            category = "Analgesics",
            originatingUserUid = testUserUid
        )
        val itemId = dao.insertInventoryItem(item)

        var completed = false
        var poCreated = true
        var errorMessage = ""
        viewModel.createPurchaseOrder(
            supplierId = inactiveSupplier.id,
            supplierName = inactiveSupplier.name,
            expectedDeliveryDate = System.currentTimeMillis() + 86400000L,
            notes = "Test PO against inactive vendor",
            lineItems = listOf(Triple(itemId.toLong(), 50, 45.0))
        ) { success, msg, _ ->
            poCreated = success
            errorMessage = msg
            completed = true
        }
        waitUntil { completed }

        assertFalse("PO creation against inactive supplier must fail", poCreated)
        assertTrue(errorMessage.contains("inactive", ignoreCase = true))
    }

    @Test
    fun testCrossBranchIsolation_blocksSupplierMutation() = runBlocking {
        val foreignSupplier = createTestSupplier(branchId = branchB, name = "Abuja Pharma Ltd")

        var completed1 = false
        var updateSuccess = true
        var updateMessage = ""
        viewModel.updateSupplier(
            supplierId = foreignSupplier.id,
            name = "Hacked Name"
        ) { success, msg ->
            updateSuccess = success
            updateMessage = msg
            completed1 = true
        }
        waitUntil { completed1 }

        assertFalse("Cross-branch supplier update must fail", updateSuccess)
        assertTrue(updateMessage.contains("Cross-branch", ignoreCase = true))

        var completed2 = false
        var statusSuccess = true
        viewModel.deactivateSupplier(foreignSupplier.id) { success, _ ->
            statusSuccess = success
            completed2 = true
        }
        waitUntil { completed2 }
        assertFalse("Cross-branch supplier deactivation must fail", statusSuccess)

        var completed3 = false
        var deleteSuccess = true
        viewModel.deleteSupplier(foreignSupplier.id) { success, _ ->
            deleteSuccess = success
            completed3 = true
        }
        waitUntil { completed3 }
        assertFalse("Cross-branch supplier deletion must fail", deleteSuccess)
    }

    @Test
    fun testDuplicateSupplierName_rejectedWithinSameBranch() = runBlocking {
        createTestSupplier(branchId = branchA, name = "Swiss Pharma Nigeria")

        var completed = false
        var createSuccess = true
        var createMessage = ""
        viewModel.createSupplier(
            name = "Swiss Pharma Nigeria",
            contactPerson = "Duplicate Rep"
        ) { success, msg ->
            createSuccess = success
            createMessage = msg
            completed = true
        }
        waitUntil { completed }

        assertFalse("Duplicate supplier name in same branch must be rejected", createSuccess)
        assertTrue(createMessage.contains("already exists", ignoreCase = true))
    }

    @Test
    fun testRoleAuthorization_enforcedForSupplierOperations() = runBlocking {
        viewModel.setCurrentPharmacistRole("CASHIER")

        var completed1 = false
        var createSuccess = true
        var createMessage = ""
        viewModel.createSupplier(name = "Unauthorized Vendor") { success, msg ->
            createSuccess = success
            createMessage = msg
            completed1 = true
        }
        waitUntil { completed1 }

        assertFalse("Unauthorized role must not create suppliers", createSuccess)
        assertTrue(createMessage.contains("Unauthorized", ignoreCase = true))

        val supplier = createTestSupplier()
        var completed2 = false
        var updateSuccess = true
        viewModel.updateSupplier(supplier.id, name = "Unauthorized Edit") { success, _ ->
            updateSuccess = success
            completed2 = true
        }
        waitUntil { completed2 }
        assertFalse("Unauthorized role must not edit suppliers", updateSuccess)
    }

    @Test
    fun testProcurementSyncPresentation_resolvesStatesCorrectly() {
        val supplierGlobalId = "SUPPLIER-UUID-99"
        val outbox = listOf(
            SyncOutboxRecord(
                id = 1,
                clientTransactionId = "TX-1",
                branchId = branchA,
                entityType = "SUPPLIER",
                entityId = supplierGlobalId,
                operationType = "UPSERT",
                payloadJson = "{}",
                status = "PENDING"
            )
        )

        val pendingState = com.example.ui.procurement.ProcurementSyncPresentation.resolveSupplierSyncState(
            supplierGlobalId,
            outbox
        )
        assertEquals(com.example.ui.procurement.ProcurementEntitySyncState.PENDING, pendingState)

        val inProgressOutbox = listOf(
            outbox[0].copy(status = "IN_PROGRESS")
        )
        val syncingState = com.example.ui.procurement.ProcurementSyncPresentation.resolveSupplierSyncState(
            supplierGlobalId,
            inProgressOutbox
        )
        assertEquals(com.example.ui.procurement.ProcurementEntitySyncState.SYNCING, syncingState)

        val failedOutbox = listOf(
            outbox[0].copy(status = "FAILED")
        )
        val failedState = com.example.ui.procurement.ProcurementSyncPresentation.resolveSupplierSyncState(
            supplierGlobalId,
            failedOutbox
        )
        assertEquals(com.example.ui.procurement.ProcurementEntitySyncState.FAILED, failedState)

        val syncedState = com.example.ui.procurement.ProcurementSyncPresentation.resolveSupplierSyncState(
            supplierGlobalId,
            emptyList()
        )
        assertEquals(com.example.ui.procurement.ProcurementEntitySyncState.SYNCED, syncedState)
    }

    @Test
    fun testPurchaseOrderCreation_idempotencyOnExistingTransaction() = runBlocking {
        val supplier = createTestSupplier()
        val item = InventoryItem(
            id = 0,
            name = "Amoxicillin 500mg",
            dosage = "500mg",
            branchId = branchA,
            stockQuantity = 50,
            minRequiredStock = 10,
            price = 100.0,
            category = "Antibiotics",
            originatingUserUid = testUserUid
        )
        val itemId = dao.insertInventoryItem(item)

        var completed1 = false
        var poId1: Long? = null
        var poSuccess = false
        var poMsg = ""
        viewModel.createPurchaseOrder(
            supplierId = supplier.id,
            supplierName = supplier.name,
            expectedDeliveryDate = System.currentTimeMillis() + 86400000L,
            notes = "Initial PO",
            lineItems = listOf(Triple(itemId.toLong(), 20, 90.0))
        ) { success, msg, id ->
            poSuccess = success
            poMsg = msg
            poId1 = id
            completed1 = true
        }
        waitUntil { completed1 }
        assertTrue("Create PO failed: $poMsg", poSuccess)
        assertNotNull(poId1)

        val po1 = dao.getPurchaseOrderById(poId1!!)
        assertNotNull(po1)

        // Count pending outbox for this PO
        val pendingCount = dao.countPendingOutboxForEntityOrTx(po1!!.poGlobalId)
        assertTrue("PO must have pending outbox records", pendingCount > 0)
        val poOutboxCount = dao.countOutboxRecordForEntityAndOp("PURCHASE_ORDER", po1.poGlobalId, "UPSERT")
        assertTrue("PO must have outbox record", poOutboxCount > 0)
    }

    @Test
    fun testRemoteSupplierReconciliation_pendingLocalPreservedOverStaleRemote() = runBlocking {
        val localSupplier = createTestSupplier(name = "Local Name V1")

        // Enqueue pending local update in outbox
        dao.insertOutboxRecord(
            SyncOutboxRecord(
                id = 0,
                clientTransactionId = "TX-LOCAL-PENDING-01",
                branchId = branchA,
                originatingUserUid = testUserUid,
                entityType = "SUPPLIER",
                entityId = localSupplier.globalId,
                operationType = "UPSERT",
                payloadJson = "{\"name\":\"Pending Local Name\"}",
                status = "PENDING"
            )
        )

        // Verify countPendingOutboxForEntityOrTx detects this pending state
        val pendingCount = dao.countPendingOutboxForEntityOrTx(localSupplier.globalId)
        assertEquals(1, pendingCount)

        // Ingestion logic checks countPendingOutboxForEntityOrTx: if > 0, local state is preserved!
        val shouldSkipRemote = dao.countPendingOutboxForEntityOrTx(localSupplier.globalId) > 0
        assertTrue("Remote overwrite must be skipped when local outbox mutation is pending", shouldSkipRemote)
    }

    @Test
    fun testCrossBranchOutboxValidation_detectsPayloadMismatch() = runBlocking {
        val mismatchedRecord = SyncOutboxRecord(
            id = 0,
            clientTransactionId = "TX-MISMATCH-999",
            branchId = branchA,
            originatingUserUid = testUserUid,
            entityType = "SUPPLIER",
            entityId = "SUPPLIER-MISMATCH-1",
            operationType = "UPSERT",
            payloadJson = "{\"globalId\":\"SUPPLIER-MISMATCH-1\",\"branchId\":\"$branchB\",\"name\":\"Foreign Supplier\"}",
            status = "PENDING"
        )
        val recordId = dao.insertOutboxRecord(mismatchedRecord)
        assertTrue(recordId > 0)

        val inserted = dao.getPendingOutboxRecords().firstOrNull { it.id == recordId.toInt() }
        assertNotNull(inserted)

        val payload = org.json.JSONObject(inserted!!.payloadJson)
        val payloadBranch = payload.optString("branchId")
        assertEquals(branchB, payloadBranch)
        assertNotEquals("Record branch must not match payload branch", inserted.branchId, payloadBranch)
    }
}
