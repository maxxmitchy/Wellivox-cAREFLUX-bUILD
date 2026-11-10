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
class Phase27_15BAdversarialBatchIdentityTest {

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var repository: PharmacyRepository
    private lateinit var viewModel: PharmacyViewModel

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("cached_branch_id", "branch-alpha")
            .putString("cached_branch_name", "Alpha Branch")
            .putString("cached_role", "Pharmacist")
            .putString("cached_name", "Dr. Test")
            .putString("cached_uid", "user-uid-001")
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

    private suspend fun waitUntil(timeoutMs: Long = 2000, condition: suspend () -> Boolean): Boolean {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            if (condition()) return true
            kotlinx.coroutines.delay(25)
        }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        return condition()
    }

    // 1. Two batches with same batchNumber -> ambiguous mutation fails closed without mutating either batch
    @Test
    fun test1_TwoBatchesWithSameBatchNumber_FailsClosed() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 9001,
                name = "Amoxicillin",
                dosage = "500mg",
                stockQuantity = 80,
                minRequiredStock = 10,
                category = "Antibiotic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                batchNumber = "DUPLICATE-LOT-01"
            )
            repository.insertInventoryItem(item)

            val batch1 = InventoryBatch(
                id = 90011,
                inventoryItemId = 9001,
                batchNumber = "DUPLICATE-LOT-01",
                stockQuantity = 40,
                expiryDate = now + 10000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-batch-dup-1",
                originatingUserUid = "user-uid-001"
            )
            val batch2 = InventoryBatch(
                id = 90012,
                inventoryItemId = 9001,
                batchNumber = "DUPLICATE-LOT-01",
                stockQuantity = 40,
                expiryDate = now + 20000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-batch-dup-2",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch1)
            repository.insertInventoryBatch(batch2)

            // Ambiguous mutation call using only item.batchNumber
            viewModel.updateStockLevel(item, newQuantity = 90, reason = "Stock Count")
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(100)

            // Neither batch should be mutated
            val b1 = repository.getBatchById(90011)!!
            val b2 = repository.getBatchById(90012)!!
            assertEquals("Batch 1 must remain 40", 40, b1.stockQuantity)
            assertEquals("Batch 2 must remain 40", 40, b2.stockQuantity)

            val itm = repository.getInventoryItemById(9001)!!
            assertEquals("Item stock must remain 80", 80, itm.stockQuantity)

            val ledgers = repository.getLedgerEntriesByItem(9001).first()
            assertTrue("No ledger entries created on ambiguous failure", ledgers.isEmpty())
        }
    }

    // 2. Exact inventoryBatchId succeeds
    @Test
    fun test2_ExactInventoryBatchId_Succeeds() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 9002,
                name = "Paracetamol",
                dosage = "500mg",
                stockQuantity = 60,
                minRequiredStock = 10,
                category = "Analgesic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                batchNumber = "DUPLICATE-LOT-02"
            )
            repository.insertInventoryItem(item)

            val batch1 = InventoryBatch(
                id = 90021,
                inventoryItemId = 9002,
                batchNumber = "DUPLICATE-LOT-02",
                stockQuantity = 30,
                expiryDate = now + 10000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-para-dup-1",
                originatingUserUid = "user-uid-001"
            )
            val batch2 = InventoryBatch(
                id = 90022,
                inventoryItemId = 9002,
                batchNumber = "DUPLICATE-LOT-02",
                stockQuantity = 30,
                expiryDate = now + 20000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-para-dup-2",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch1)
            repository.insertInventoryBatch(batch2)

            // Mutate specifying exact targetBatchId = 90021
            viewModel.updateStockLevel(item, newQuantity = 70, reason = "Received stock", targetBatchId = 90021)

            val updated = waitUntil {
                val b = repository.getBatchById(90021)
                b?.stockQuantity == 40
            }
            assertTrue("Batch 1 should be updated to 40", updated)

            val b2 = repository.getBatchById(90022)!!
            assertEquals("Batch 2 must remain untouched at 30", 30, b2.stockQuantity)

            val itm = repository.getInventoryItemById(9002)!!
            assertEquals("Item aggregate stock must be 70", 70, itm.stockQuantity)
        }
    }

    // 3. Exact inventoryBatchGlobalId succeeds
    @Test
    fun test3_ExactInventoryBatchGlobalId_Succeeds() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 9003,
                name = "Ibuprofen",
                dosage = "400mg",
                stockQuantity = 50,
                minRequiredStock = 10,
                category = "Analgesic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                batchNumber = "IBU-LOT-MULTI"
            )
            repository.insertInventoryItem(item)

            val batch1 = InventoryBatch(
                id = 90031,
                inventoryItemId = 9003,
                batchNumber = "IBU-LOT-MULTI",
                stockQuantity = 20,
                expiryDate = now + 10000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-ibu-global-1",
                originatingUserUid = "user-uid-001"
            )
            val batch2 = InventoryBatch(
                id = 90032,
                inventoryItemId = 9003,
                batchNumber = "IBU-LOT-MULTI",
                stockQuantity = 30,
                expiryDate = now + 20000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-ibu-global-2",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch1)
            repository.insertInventoryBatch(batch2)

            // Reconcile targeting exact global ID
            viewModel.reconcileItemStock(item, verifiedQuantity = 60, reason = "Cycle count", targetBatchGlobalId = "g-ibu-global-2")

            val updated = waitUntil {
                val b = repository.getBatchById(90032)
                b?.stockQuantity == 40
            }
            assertTrue("Batch 2 should be updated to 40", updated)

            val b1 = repository.getBatchById(90031)!!
            assertEquals("Batch 1 must remain untouched at 20", 20, b1.stockQuantity)

            val itm = repository.getInventoryItemById(9003)!!
            assertEquals("Item aggregate stock must be 60", 60, itm.stockQuantity)
        }
    }

    // 4. Conflicting targetBatchId and targetBatchGlobalId fails closed
    @Test
    fun test4_ConflictingBatchIdAndGlobalId_FailsClosed() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 9004,
                name = "Metformin",
                dosage = "500mg",
                stockQuantity = 100,
                minRequiredStock = 10,
                category = "Antidiabetic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batch1 = InventoryBatch(
                id = 90041,
                inventoryItemId = 9004,
                batchNumber = "MET-LOT-1",
                stockQuantity = 50,
                expiryDate = now + 10000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-met-1",
                originatingUserUid = "user-uid-001"
            )
            val batch2 = InventoryBatch(
                id = 90042,
                inventoryItemId = 9004,
                batchNumber = "MET-LOT-2",
                stockQuantity = 50,
                expiryDate = now + 20000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-met-2",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch1)
            repository.insertInventoryBatch(batch2)

            // Pass ID of batch 1 with GlobalID of batch 2 (conflict)
            viewModel.updateStockLevel(item, newQuantity = 120, reason = "Stock Adjustment", targetBatchId = 90041, targetBatchGlobalId = "g-met-2")
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(100)

            // Neither batch should be mutated
            assertEquals(50, repository.getBatchById(90041)!!.stockQuantity)
            assertEquals(50, repository.getBatchById(90042)!!.stockQuantity)
            assertEquals(100, repository.getInventoryItemById(9004)!!.stockQuantity)
        }
    }

    // 5. Cross-branch batch target collision fails closed
    @Test
    fun test5_CrossBranchBatchCollision_FailsClosed() {
        runBlocking {
            val now = System.currentTimeMillis()
            val itemAlpha = InventoryItem(
                id = 9005,
                name = "Atorvastatin",
                dosage = "20mg",
                stockQuantity = 40,
                minRequiredStock = 5,
                category = "Cardiovascular",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                batchNumber = "ATV-SHARED-LOT"
            )
            repository.insertInventoryItem(itemAlpha)

            val batchBeta = InventoryBatch(
                id = 90051,
                inventoryItemId = 9005,
                batchNumber = "ATV-SHARED-LOT",
                stockQuantity = 40,
                expiryDate = now + 10000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-beta",
                globalId = "g-atv-beta",
                originatingUserUid = "user-uid-999"
            )
            repository.insertInventoryBatch(batchBeta)

            // Attempt stock adjustment on itemAlpha targeting batchBeta from foreign branch
            viewModel.updateStockLevel(itemAlpha, newQuantity = 50, reason = "Stock Adjustment", targetBatchId = 90051)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(100)

            // Foreign branch batch must remain untouched (40)
            assertEquals(40, repository.getBatchById(90051)!!.stockQuantity)
            // Alpha item must remain untouched (40)
            assertEquals(40, repository.getInventoryItemById(9005)!!.stockQuantity)
        }
    }

    // 6. Perform return with exact batch resolution succeeds and updates roll-up accurately
    @Test
    fun test6_PerformReturn_WithExactBatchResolution_Succeeds() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 9006,
                name = "Cetirizine",
                dosage = "10mg",
                stockQuantity = 50,
                minRequiredStock = 10,
                category = "Antihistamine",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                price = 15.0
            )
            repository.insertInventoryItem(item)

            val batch1 = InventoryBatch(
                id = 90061,
                inventoryItemId = 9006,
                batchNumber = "CTZ-LOT-A",
                stockQuantity = 20,
                expiryDate = now + 10000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-ctz-a",
                originatingUserUid = "user-uid-001"
            )
            val batch2 = InventoryBatch(
                id = 90062,
                inventoryItemId = 9006,
                batchNumber = "CTZ-LOT-B",
                stockQuantity = 30,
                expiryDate = now + 20000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-ctz-b",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch1)
            repository.insertInventoryBatch(batch2)

            viewModel.performReturn(
                item = item,
                quantity = 5,
                customerName = "John Doe",
                reason = "Unopened blister pack return",
                targetBatchId = 90061
            )

            val updated = waitUntil {
                val b = repository.getBatchById(90061)
                b?.stockQuantity == 25
            }
            assertTrue("Batch 1 should have quantity incremented to 25", updated)

            val b2 = repository.getBatchById(90062)!!
            assertEquals("Batch 2 must remain 30", 30, b2.stockQuantity)

            val itm = repository.getInventoryItemById(9006)!!
            assertEquals("Total item stock must be 55", 55, itm.stockQuantity)

            val ledgers = repository.getLedgerEntriesByItem(9006).first()
            assertEquals(1, ledgers.size)
            assertEquals("RETURN", ledgers[0].transactionType)
            assertEquals("CTZ-LOT-A", ledgers[0].batchNumber)
        }
    }

    // 7. No sibling batch mutation during stock adjustment
    @Test
    fun test7_NoSiblingBatchMutation() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 9007,
                name = "Losartan",
                dosage = "50mg",
                stockQuantity = 100,
                minRequiredStock = 10,
                category = "Antihypertensive",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                batchNumber = "LOS-UNIQUE-01"
            )
            repository.insertInventoryItem(item)

            val batch1 = InventoryBatch(
                id = 90071,
                inventoryItemId = 9007,
                batchNumber = "LOS-UNIQUE-01",
                stockQuantity = 50,
                expiryDate = now + 10000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-los-1",
                originatingUserUid = "user-uid-001"
            )
            val batch2 = InventoryBatch(
                id = 90072,
                inventoryItemId = 9007,
                batchNumber = "LOS-UNIQUE-02",
                stockQuantity = 50,
                expiryDate = now + 20000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-los-2",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch1)
            repository.insertInventoryBatch(batch2)

            // Mutate batch 1 only
            viewModel.updateStockLevel(item, newQuantity = 80, reason = "Defect disposal", targetBatchId = 90071)

            val updated = waitUntil {
                val b = repository.getBatchById(90071)
                b?.stockQuantity == 30
            }
            assertTrue("Batch 1 should be decremented to 30", updated)

            val b2 = repository.getBatchById(90072)!!
            assertEquals("Batch 2 must strictly remain 50", 50, b2.stockQuantity)

            val itm = repository.getInventoryItemById(9007)!!
            assertEquals("Item aggregate stock must be 80", 80, itm.stockQuantity)
        }
    }

    // 8. updateStockLevel with null batch ID and null global ID FAILS CLOSED
    @Test
    fun test8_UpdateStockLevel_MissingBatchIdentity_FailsClosed() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 9008,
                name = "Amlodipine",
                dosage = "5mg",
                stockQuantity = 50,
                minRequiredStock = 10,
                category = "Cardiovascular",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                batchNumber = "AML-BATCH-01"
            )
            repository.insertInventoryItem(item)

            val batch = InventoryBatch(
                id = 90081,
                inventoryItemId = 9008,
                batchNumber = "AML-BATCH-01",
                stockQuantity = 50,
                expiryDate = now + 10000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-aml-1",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch)

            // Attempt update without targetBatchId or targetBatchGlobalId
            viewModel.updateStockLevel(item, newQuantity = 60, reason = "Stock Count", targetBatchId = null, targetBatchGlobalId = null)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(100)

            // Batch and Item must remain untouched (50)
            assertEquals("Batch must remain 50", 50, repository.getBatchById(90081)!!.stockQuantity)
            assertEquals("Item must remain 50", 50, repository.getInventoryItemById(9008)!!.stockQuantity)
            val ledgers = repository.getLedgerEntriesByItem(9008).first()
            assertTrue("Zero ledger entries created", ledgers.isEmpty())
            val outbox = repository.getPendingOutboxRecords().filter { it.entityId == "9008" }
            assertTrue("Zero outbox records created", outbox.isEmpty())
        }
    }

    // 9. reconcileItemStock with null batch ID and blank global ID with discrepancy FAILS CLOSED
    @Test
    fun test9_ReconcileItemStock_MissingBatchIdentity_WithDiscrepancy_FailsClosed() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 9009,
                name = "Omeprazole",
                dosage = "20mg",
                stockQuantity = 40,
                minRequiredStock = 5,
                category = "Gastrointestinal",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                batchNumber = "OME-BATCH-01"
            )
            repository.insertInventoryItem(item)

            val batch = InventoryBatch(
                id = 90091,
                inventoryItemId = 9009,
                batchNumber = "OME-BATCH-01",
                stockQuantity = 40,
                expiryDate = now + 10000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-ome-1",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch)

            // Attempt reconciliation with delta (+5) but no targetBatchId or targetBatchGlobalId
            viewModel.reconcileItemStock(item, verifiedQuantity = 45, reason = "Cycle count", targetBatchId = null, targetBatchGlobalId = null)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(100)

            // Batch and Item must remain untouched (40)
            assertEquals("Batch must remain 40", 40, repository.getBatchById(90091)!!.stockQuantity)
            assertEquals("Item must remain 40", 40, repository.getInventoryItemById(9009)!!.stockQuantity)
            val ledgers = repository.getLedgerEntriesByItem(9009).first()
            assertTrue("Zero ledger entries created", ledgers.isEmpty())
        }
    }

    @Test
    fun batchInsertRejectsNonBlankMismatchedParentGlobalId() = runBlocking {
        val dao = database.pharmacyDao()
        val parent = InventoryItem(
            id = 9101,
            globalId = "parent-global-9101",
            name = "Test medicine",
            dosage = "10mg",
            stockQuantity = 0,
            minRequiredStock = 0,
            category = "Test",
            branchId = "branch-alpha",
            originatingUserUid = "user-uid-001"
        )
        dao.insertInventoryItem(parent)
        val outbox = SyncOutboxRecord(
            branchId = "branch-alpha",
            entityType = "INVENTORY_BATCH",
            entityId = "batch-global-9101",
            operationType = "UPSERT",
            payloadJson = "{}",
            originatingUserUid = "user-uid-001"
        )
        val badBatch = InventoryBatch(
            inventoryItemId = parent.id,
            inventoryItemGlobalId = "wrong-parent-global",
            batchNumber = "LOT-9101",
            stockQuantity = 5,
            expiryDate = System.currentTimeMillis() + 86_400_000L,
            branchId = "branch-alpha",
            originatingUserUid = "user-uid-001",
            globalId = "batch-global-9101"
        )

        try {
            dao.insertInventoryBatchAndOutbox(badBatch, outbox)
            fail("A batch with a mismatched parent global ID must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("parent global identity"))
        }

        assertTrue(dao.getBatchesForItemDirect(parent.id).isEmpty())
        assertTrue(dao.getPendingOutboxRecords().none { it.entityId == "batch-global-9101" })
    }

    @Test
    fun batchMutationRejectsNonBlankMismatchedParentGlobalIdBeforeLedgerOrOutboxWrite() = runBlocking {
        val dao = database.pharmacyDao()
        val parent = InventoryItem(
            id = 9102,
            globalId = "parent-global-9102",
            name = "Test medicine",
            dosage = "10mg",
            stockQuantity = 5,
            minRequiredStock = 0,
            category = "Test",
            branchId = "branch-alpha",
            originatingUserUid = "user-uid-001"
        )
        dao.insertInventoryItem(parent)
        val badBatch = InventoryBatch(
            inventoryItemId = parent.id,
            inventoryItemGlobalId = "wrong-parent-global",
            batchNumber = "LOT-9102",
            stockQuantity = 5,
            expiryDate = System.currentTimeMillis() + 86_400_000L,
            branchId = "branch-alpha",
            originatingUserUid = "user-uid-001"
        )
        val ledger = InventoryLedgerEntry(
            inventoryItemId = parent.id,
            itemName = parent.name,
            batchNumber = badBatch.batchNumber,
            transactionType = "STOCK_ADJUSTMENT",
            debitAccount = "INVENTORY",
            creditAccount = "ADJUSTMENT",
            quantity = 1,
            branchId = "branch-alpha",
            referenceId = "IDENTITY_GUARD_9102"
        )
        val outbox = SyncOutboxRecord(
            branchId = "branch-alpha",
            entityType = "INVENTORY",
            entityId = parent.id.toString(),
            operationType = "UPSERT",
            payloadJson = "{}",
            originatingUserUid = "user-uid-001"
        )

        try {
            dao.executeInventoryBatchMutationTransaction(parent, listOf(badBatch), ledger, outbox)
            fail("A batch with a mismatched parent global ID must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("global parent identity"))
        }

        assertTrue(dao.getBatchesForItemDirect(parent.id).isEmpty())
        assertTrue(dao.getPendingOutboxRecords().none { it.entityId == parent.id.toString() })
        assertTrue(repository.getLedgerEntriesByItem(parent.id).first().isEmpty())
    }

    @Test
    fun batchUpdateRejectsNonBlankMismatchedParentGlobalIdWithoutChangingPersistedBatch() = runBlocking {
        val dao = database.pharmacyDao()
        val parent = InventoryItem(
            id = 9103,
            globalId = "parent-global-9103",
            name = "Test medicine",
            dosage = "10mg",
            stockQuantity = 5,
            minRequiredStock = 0,
            category = "Test",
            branchId = "branch-alpha",
            originatingUserUid = "user-uid-001"
        )
        dao.insertInventoryItem(parent)
        val batch = InventoryBatch(
            id = 91031,
            inventoryItemId = parent.id,
            inventoryItemGlobalId = parent.globalId,
            batchNumber = "LOT-9103",
            stockQuantity = 5,
            expiryDate = System.currentTimeMillis() + 86_400_000L,
            branchId = "branch-alpha",
            originatingUserUid = "user-uid-001",
            globalId = "batch-global-9103"
        )
        dao.insertInventoryBatch(batch)
        val outbox = SyncOutboxRecord(
            branchId = "branch-alpha",
            entityType = "INVENTORY_BATCH",
            entityId = batch.globalId,
            operationType = "UPSERT",
            payloadJson = "{}",
            originatingUserUid = "user-uid-001"
        )

        try {
            dao.updateInventoryBatchAndOutbox(
                batch.copy(stockQuantity = 4, inventoryItemGlobalId = "wrong-parent-global"),
                outbox
            )
            fail("A batch update with a mismatched parent global ID must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("parent global identity"))
        }

        val unchanged = dao.getBatchById(batch.id)!!
        assertEquals(5, unchanged.stockQuantity)
        assertEquals(parent.globalId, unchanged.inventoryItemGlobalId)
    }

}
