package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.lifecycle.ViewModelStore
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
    private lateinit var viewModelStore: ViewModelStore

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
        // Keep branch state unset while PharmacyViewModel initializes. Its
        // production startup path validates cached branch membership remotely
        // and correctly clears an unverified branch; these tests seed a local
        // branch context explicitly after construction instead.
        prefs.edit()
            .remove("cached_branch_id")
            .remove("cached_branch_name")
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
        // Do not carry global auth/admin/session state across tests. Construct the
        // real ViewModel, then explicitly tear down any restored session observers
        // before installing this test's isolated local session.
        com.example.data.auth.AuthRepository.clearTestOverrides()
        viewModelStore = ViewModelStore()
        viewModel = PharmacyViewModel(context as Application)
        viewModelStore.put("supplier-test", viewModel)
        viewModel.handleUserLoggedOut()
        prefs.edit()
            .putString("cached_uid", testUserUid)
            .remove("cached_is_system_admin")
            .commit()
        viewModel.setIsCurrentUserSystemAdmin(false)
        viewModel.setActiveBranchIdForTesting(branchA)
        viewModel.setCurrentPharmacistRole("PHARMACIST") // Authorized for procurement
        drainMainQueue()
        // Reassert fixture state after queued startup callbacks have been drained.
        prefs.edit()
            .putString("cached_uid", testUserUid)
            .putString("cached_branch_id", branchA)
            .putString("cached_role", "PHARMACIST")
            .remove("cached_is_system_admin")
            .commit()
        viewModel.setIsCurrentUserSystemAdmin(false)
        viewModel.setActiveBranchIdForTesting(branchA)
        viewModel.setCurrentPharmacistRole("PHARMACIST")
    }

    @After
    fun tearDown() {
        // Cancel ViewModel-scoped collectors before resetting the shared Room database.
        // Otherwise an earlier test can keep mutating cached branch state during later tests.
        viewModelStore.clear()
        com.example.data.auth.AuthRepository.clearTestOverrides()
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE).edit()
            .remove("cached_branch_id")
            .remove("cached_branch_name")
            .remove("cached_uid")
            .remove("cached_role")
            .commit()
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
    fun testSupplierCreation_queuesCompleteCanonicalPayload() = runBlocking {
        var completed = false
        var createSuccess = false
        var createMessage = ""
        viewModel.createSupplier(
            name = "New Sync-Test Supplier",
            contactPerson = "Test Contact",
            email = "supplier-sync@example.test",
            phone = "+2348000001111",
            address = "Ikeja",
            paymentTerms = "Net 21",
            leadTimeDays = 4
        ) { success, message ->
            createSuccess = success
            createMessage = message
            completed = true
        }
        waitUntil { completed }

        assertTrue(createMessage, createSuccess)
        val supplier = dao.getSuppliersByBranchDirect(branchA)
            .firstOrNull { it.name == "New Sync-Test Supplier" }
        assertNotNull("Supplier must be persisted locally", supplier)
        val persistedSupplier = supplier ?: throw AssertionError("Supplier must be persisted locally")

        val outbox = dao.getPendingOutboxRecords()
            .firstOrNull { it.entityType == "SUPPLIER" && it.entityId == persistedSupplier.globalId }
        assertNotNull("Supplier registration must create a durable outbox record", outbox)
        assertEquals("UPSERT", outbox!!.operationType)

        val payload = JSONObject(outbox.payloadJson)
        assertEquals(persistedSupplier.globalId, payload.getString("globalId"))
        assertEquals(branchA, payload.getString("branchId"))
        assertEquals("New Sync-Test Supplier", payload.getString("name"))
        assertEquals(4, payload.getInt("leadTimeDays"))
        assertEquals(testUserUid, payload.getString("originatingUserUid"))
        assertTrue("Supplier outbox payload must not be empty", outbox.payloadJson != "{}")
    }

    @Test
    fun testSupplierCreation_trimsNameConsistentlyAcrossLocalAndOutbox() = runBlocking {
        var completed = false
        var createSuccess = false
        var createMessage = ""
        viewModel.createSupplier(name = "  Whitespace Supplier  ") { success, message ->
            createSuccess = success
            createMessage = message
            completed = true
        }
        waitUntil { completed }

        assertTrue(createMessage, createSuccess)
        val persisted = dao.getSuppliersByBranchDirect(branchA)
            .firstOrNull { it.name == "Whitespace Supplier" }
        assertNotNull("Supplier name must be normalized in the local database", persisted)
        val supplier = persisted ?: throw AssertionError("Supplier must be persisted locally")
        val outbox = dao.getPendingOutboxRecords()
            .firstOrNull { it.entityType == "SUPPLIER" && it.entityId == supplier.globalId }
        assertNotNull("Supplier creation must enqueue its canonical payload", outbox)
        assertEquals(
            "Outbox supplier name must match the normalized local record",
            supplier.name,
            JSONObject(outbox!!.payloadJson).getString("name")
        )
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
    fun testSupplierProfileUpdate_withoutExpectedVersionUsesCurrentVersion() = runBlocking {
        val original = createTestSupplier()

        var firstCompleted = false
        var firstSuccess = false
        var firstMessage = ""
        viewModel.updateSupplier(
            supplier = original.copy(name = "Vendor Version Two")
        ) { success, message ->
            firstSuccess = success
            firstMessage = message
            firstCompleted = true
        }
        waitUntil { firstCompleted }
        assertTrue(firstMessage, firstSuccess)

        var secondCompleted = false
        var secondSuccess = false
        var secondMessage = ""
        viewModel.updateSupplier(
            supplierId = original.id,
            name = "Vendor Version Three"
        ) { success, message ->
            secondSuccess = success
            secondMessage = message
            secondCompleted = true
        }
        waitUntil { secondCompleted }

        assertTrue(secondMessage, secondSuccess)
        val updated = dao.getSupplierById(original.id)
        assertNotNull(updated)
        assertEquals("Vendor Version Three", updated!!.name)
        assertEquals(3L, updated.version)

        val record = dao.getPendingOutboxRecords()
            .lastOrNull { it.entityType == "SUPPLIER" && it.entityId == original.globalId }
        assertNotNull(record)
        assertEquals(3L, JSONObject(record!!.payloadJson).getLong("version"))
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
        assertTrue("Expected an authorization failure but got: $createMessage", createMessage.contains("not authorized", ignoreCase = true))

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
}
