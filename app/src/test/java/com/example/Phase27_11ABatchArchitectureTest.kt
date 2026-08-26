package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.ui.PharmacyViewModel
import com.example.util.StockTransferPayload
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
class Phase27_11ABatchArchitectureTest {

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var repository: PharmacyRepository
    private lateinit var viewModel: PharmacyViewModel

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("cached_branch_id", "branch-a")
            .putString("cached_uid", "test-user-uid")
            .commit()

        database = PharmacyDatabase.getDatabase(context as Application)
        runBlocking {
            val dao = database.pharmacyDao()
            dao.getAllInventoryBatches().first().forEach { dao.deleteInventoryBatch(it) }
            dao.getAllInventoryItems().first().forEach { dao.deleteInventoryItem(it) }
            dao.getAllOperationTasks().first().forEach { dao.deleteOperationTask(it) }
        }
        repository = PharmacyRepository(database.pharmacyDao())
        viewModel = PharmacyViewModel(context as Application)
    }

    @After
    fun tearDown() {
        runBlocking {
            val dao = database.pharmacyDao()
            dao.getAllInventoryBatches().first().forEach { dao.deleteInventoryBatch(it) }
            dao.getAllInventoryItems().first().forEach { dao.deleteInventoryItem(it) }
            dao.getAllOperationTasks().first().forEach { dao.deleteOperationTask(it) }
        }
    }

    // 1. One variant can contain multiple batches
    @Test
    fun testOneVariantCanContainMultipleBatches() = runBlocking {
        val item = InventoryItem(
            id = 101,
            name = "Paracetamol",
            dosage = "500mg",
            stockQuantity = 50,
            minRequiredStock = 10,
            category = "Analgesic",
            unitForm = "Tablet",
            brand = "Emzor",
            branchId = "branch-a",
            originatingUserUid = "test-user-uid"
        )
        repository.insertInventoryItem(item)

        val batchA = InventoryBatch(
            id = 1,
            inventoryItemId = 101,
            batchNumber = "LOT-PCM-01",
            stockQuantity = 20,
            expiryDate = System.currentTimeMillis() + 10000000L,
            price = 100.0,
            costPrice = 80.0
        )
        val batchB = InventoryBatch(
            id = 2,
            inventoryItemId = 101,
            batchNumber = "LOT-PCM-02",
            stockQuantity = 30,
            expiryDate = System.currentTimeMillis() + 20000000L,
            price = 105.0,
            costPrice = 85.0
        )
        repository.insertInventoryBatch(batchA)
        repository.insertInventoryBatch(batchB)

        val batches = repository.getBatchesForItem(101).first()
        assertEquals(2, batches.size)
        assertEquals(50, batches.sumOf { it.stockQuantity })
    }

    // 2. Batch belongs to exactly one InventoryItem
    @Test
    fun testBatchBelongsToExactlyOneInventoryItem() = runBlocking {
        val itemA = InventoryItem(id = 1, name = "Amoxicillin", dosage = "500mg", stockQuantity = 40, minRequiredStock = 5, category = "Antibiotic", branchId = "branch-a", originatingUserUid = "test-user-uid")
        val itemB = InventoryItem(id = 2, name = "Ciprofloxacin", dosage = "500mg", stockQuantity = 0, minRequiredStock = 5, category = "Antibiotic", branchId = "branch-a", originatingUserUid = "test-user-uid")
        repository.insertInventoryItem(itemA)
        repository.insertInventoryItem(itemB)

        val batch = InventoryBatch(id = 10, inventoryItemId = 1, batchNumber = "AMX-001", stockQuantity = 40, expiryDate = 1800000000000L)
        repository.insertInventoryBatch(batch)

        val itemABatches = repository.getBatchesForItem(1).first()
        val itemBBatches = repository.getBatchesForItem(2).first()

        assertEquals(1, itemABatches.size)
        assertEquals("AMX-001", itemABatches.first().batchNumber)
        assertTrue(itemBBatches.isEmpty())
    }

    // 3. Two variants with the same batch number remain isolated
    @Test
    fun testTwoVariantsWithSameBatchNumberRemainIsolated() = runBlocking {
        val variant1 = InventoryItem(id = 10, name = "Metformin", dosage = "500mg", stockQuantity = 100, minRequiredStock = 10, category = "Antidiabetic", branchId = "branch-a", originatingUserUid = "test-user-uid")
        val variant2 = InventoryItem(id = 20, name = "Metformin", dosage = "850mg", stockQuantity = 50, minRequiredStock = 10, category = "Antidiabetic", branchId = "branch-a", originatingUserUid = "test-user-uid")
        repository.insertInventoryItem(variant1)
        repository.insertInventoryItem(variant2)

        val batch1 = InventoryBatch(id = 1, inventoryItemId = 10, batchNumber = "COMMON-LOT-99", stockQuantity = 100, expiryDate = 1800000000000L)
        val batch2 = InventoryBatch(id = 2, inventoryItemId = 20, batchNumber = "COMMON-LOT-99", stockQuantity = 50, expiryDate = 1800000000000L)
        repository.insertInventoryBatch(batch1)
        repository.insertInventoryBatch(batch2)

        val batchesV1 = repository.getBatchesForItem(10).first()
        val batchesV2 = repository.getBatchesForItem(20).first()

        assertEquals(1, batchesV1.size)
        assertEquals(100, batchesV1.first().stockQuantity)
        assertEquals(1, batchesV2.size)
        assertEquals(50, batchesV2.first().stockQuantity)
    }

    // 4. Same variant with two batches remains isolated
    @Test
    fun testSameVariantWithTwoBatchesRemainsIsolated() = runBlocking {
        val item = InventoryItem(id = 5, name = "Augmentin", dosage = "625mg", stockQuantity = 50, minRequiredStock = 5, category = "Antibiotic", branchId = "branch-a", originatingUserUid = "test-user-uid")
        repository.insertInventoryItem(item)

        val batch1 = InventoryBatch(id = 1, inventoryItemId = 5, batchNumber = "AUG-EARLY", stockQuantity = 15, expiryDate = 1750000000000L)
        val batch2 = InventoryBatch(id = 2, inventoryItemId = 5, batchNumber = "AUG-LATE", stockQuantity = 35, expiryDate = 1850000000000L)
        repository.insertInventoryBatch(batch1)
        repository.insertInventoryBatch(batch2)

        // Mutating batch1 does not affect batch2
        repository.updateInventoryBatch(batch1.copy(stockQuantity = 10))

        val updatedBatches = repository.getBatchesForItem(5).first()
        val b1 = updatedBatches.find { it.batchNumber == "AUG-EARLY" }
        val b2 = updatedBatches.find { it.batchNumber == "AUG-LATE" }

        assertNotNull(b1)
        assertNotNull(b2)
        assertEquals(10, b1!!.stockQuantity)
        assertEquals(35, b2!!.stockQuantity)
    }

    // 5. Cross-branch batch attachment / isolation
    @Test
    fun testCrossBranchBatchIsolation() = runBlocking {
        val lagosItem = InventoryItem(id = 1, name = "Ibuprofen", dosage = "400mg", stockQuantity = 60, minRequiredStock = 10, category = "Analgesic", branchId = "lagos-branch", originatingUserUid = "test-user-uid")
        val abujaItem = InventoryItem(id = 2, name = "Ibuprofen", dosage = "400mg", stockQuantity = 40, minRequiredStock = 10, category = "Analgesic", branchId = "abuja-branch", originatingUserUid = "test-user-uid")
        repository.insertInventoryItem(lagosItem)
        repository.insertInventoryItem(abujaItem)

        val lagosBatch = InventoryBatch(id = 1, inventoryItemId = lagosItem.id, batchNumber = "IBU-LAGOS", stockQuantity = 60, expiryDate = 1800000000000L)
        val abujaBatch = InventoryBatch(id = 2, inventoryItemId = abujaItem.id, batchNumber = "IBU-ABUJA", stockQuantity = 40, expiryDate = 1800000000000L)
        repository.insertInventoryBatch(lagosBatch)
        repository.insertInventoryBatch(abujaBatch)

        val lagosBatches = repository.getBatchesForItem(lagosItem.id).first()
        val abujaBatches = repository.getBatchesForItem(abujaItem.id).first()

        assertEquals(1, lagosBatches.size)
        assertEquals("IBU-LAGOS", lagosBatches.first().batchNumber)
        assertEquals(1, abujaBatches.size)
        assertEquals("IBU-ABUJA", abujaBatches.first().batchNumber)
    }

    // 6. Orphan batch detection
    @Test
    fun testOrphanBatchDetection() = runBlocking {
        val validItem = InventoryItem(id = 10, name = "Artemether", dosage = "80mg", stockQuantity = 20, minRequiredStock = 5, category = "Antimalarial", branchId = "branch-a", originatingUserUid = "test-user-uid")
        repository.insertInventoryItem(validItem)

        val validBatch = InventoryBatch(id = 1, inventoryItemId = 10, batchNumber = "ART-01", stockQuantity = 20, expiryDate = 1800000000000L)
        val orphanBatch = InventoryBatch(id = 2, inventoryItemId = 9999, batchNumber = "ORPHAN-01", stockQuantity = 10, expiryDate = 1800000000000L)
        repository.insertInventoryBatch(validBatch)
        repository.insertInventoryBatch(orphanBatch)

        val reports = viewModel.analyzeBatchStockDiscrepancies()
        val validReport = reports.find { it.itemId == 10 }
        assertNotNull(validReport)
        val orphanCheck = repository.getBatchesForItem(9999).first()
        assertEquals(1, orphanCheck.size)
        assertNull(repository.getInventoryItemById(9999))
    }

    // 7. Multi-batch total calculation is deterministic
    @Test
    fun testMultiBatchTotalCalculationIsDeterministic() = runBlocking {
        val item = InventoryItem(id = 7, name = "Amlodipine", dosage = "5mg", stockQuantity = 100, minRequiredStock = 10, category = "Antihypertensive", branchId = "branch-a", originatingUserUid = "test-user-uid")
        repository.insertInventoryItem(item)

        val b1 = InventoryBatch(id = 1, inventoryItemId = 7, batchNumber = "AML-1", stockQuantity = 25, expiryDate = 1800000000000L, status = BatchStatus.ACTIVE, branchId = "branch-a", globalId = "g-aml-1")
        val b2 = InventoryBatch(id = 2, inventoryItemId = 7, batchNumber = "AML-2", stockQuantity = 35, expiryDate = 1850000000000L, status = BatchStatus.ACTIVE, branchId = "branch-a", globalId = "g-aml-2")
        val b3 = InventoryBatch(id = 3, inventoryItemId = 7, batchNumber = "AML-3", stockQuantity = 40, expiryDate = 1900000000000L, status = BatchStatus.ACTIVE, branchId = "branch-a", globalId = "g-aml-3")
        repository.insertInventoryBatch(b1)
        repository.insertInventoryBatch(b2)
        repository.insertInventoryBatch(b3)

        viewModel.recalculateItemStockFromBatchesSuspend(7)
        val updatedItem = repository.getInventoryItemById(7)
        assertNotNull(updatedItem)
        assertEquals(100, updatedItem!!.stockQuantity)
        assertEquals(1800000000000L, updatedItem.expiryDate)
    }

    // 8. Existing item with stock but zero batches is migrated without losing stock
    @Test
    fun testExistingItemWithStockZeroBatchesIsMigratedWithoutLosingStock() = runBlocking {
        val legacyItem = InventoryItem(
            id = 50,
            name = "Coartem",
            dosage = "80/480mg",
            stockQuantity = 45,
            minRequiredStock = 10,
            category = "Antimalarial",
            unitForm = "Tablet",
            brand = "Novartis",
            batchNumber = "LEGACY-LOT-007",
            expiryDate = 1850000000000L,
            price = 2500.0,
            branchId = "branch-a",
            originatingUserUid = "test-user-uid",
            lastUpdated = 1700000000000L
        )
        repository.insertInventoryItem(legacyItem)

        val (created, verified) = viewModel.migrateLegacyInventoryBatches()
        assertEquals(1, created)

        val batches = repository.getBatchesForItem(50).first()
        assertEquals(1, batches.size)
        val migrationBatch = batches.first()
        assertEquals(50, migrationBatch.inventoryItemId)
        assertEquals("LEGACY-LOT-007", migrationBatch.batchNumber)
        assertEquals(45, migrationBatch.stockQuantity)
        assertEquals(1850000000000L, migrationBatch.expiryDate)
        assertEquals(BatchStatus.ACTIVE, migrationBatch.status)
        assertEquals(1700000000000L, migrationBatch.receivedAt)
    }

    // 9. Existing item with multiple batches is NOT collapsed
    @Test
    fun testExistingItemWithMultipleBatchesIsNotCollapsed() = runBlocking {
        val item = InventoryItem(id = 80, name = "Omeprazole", dosage = "20mg", stockQuantity = 80, minRequiredStock = 10, category = "Gastrointestinal", branchId = "branch-a", originatingUserUid = "test-user-uid")
        repository.insertInventoryItem(item)

        val b1 = InventoryBatch(id = 1, inventoryItemId = 80, batchNumber = "OMP-01", stockQuantity = 30, expiryDate = 1800000000000L, branchId = "branch-a", globalId = "g-omp-1")
        val b2 = InventoryBatch(id = 2, inventoryItemId = 80, batchNumber = "OMP-02", stockQuantity = 50, expiryDate = 1850000000000L, branchId = "branch-a", globalId = "g-omp-2")
        repository.insertInventoryBatch(b1)
        repository.insertInventoryBatch(b2)

        val (created, verified) = viewModel.migrateLegacyInventoryBatches()
        assertEquals(0, created) // Should NOT create synthetic batch
        assertEquals(1, verified)

        val batchesAfter = repository.getBatchesForItem(80).first()
        assertEquals(2, batchesAfter.size)
        assertEquals("OMP-01", batchesAfter[0].batchNumber)
        assertEquals("OMP-02", batchesAfter[1].batchNumber)
    }

    // 10. Item/batch stock discrepancy is detected rather than silently destroyed
    @Test
    fun testDiscrepancyIsDetectedRatherThanSilentlyDestroyed() = runBlocking {
        val itemDiscrepant = InventoryItem(id = 90, name = "Azithromycin", dosage = "500mg", stockQuantity = 100, minRequiredStock = 10, category = "Antibiotic", branchId = "branch-a", originatingUserUid = "test-user-uid")
        repository.insertInventoryItem(itemDiscrepant)

        val b1 = InventoryBatch(id = 1, inventoryItemId = 90, batchNumber = "AZ-01", stockQuantity = 40, expiryDate = 1800000000000L, branchId = "branch-a", globalId = "g-az-01", originatingUserUid = "test-user-uid")
        repository.insertInventoryBatch(b1)

        val reports = viewModel.analyzeBatchStockDiscrepancies()
        val report = reports.find { it.itemId == 90 }
        assertNotNull(report)
        assertEquals(BatchStockDiscrepancyStatus.ITEM_GT_BATCHES, report!!.status)
        assertEquals(60, report.discrepancy) // 100 - 40
        assertEquals(100, report.itemStock)
        assertEquals(40, report.totalBatchStock)
    }

    // 11. recalculateItemStockFromBatches cannot wipe valid stock because a batch list is temporarily empty
    @Test
    fun testRecalculateItemStockFromBatchesCannotWipeValidStockOnEmptyBatches() = runBlocking {
        val item = InventoryItem(
            id = 110,
            name = "Cataflam",
            dosage = "50mg",
            stockQuantity = 75,
            minRequiredStock = 10,
            category = "Analgesic",
            batchNumber = "CAT-ORIG",
            expiryDate = 1850000000000L,
            branchId = "branch-a",
            originatingUserUid = "test-user-uid"
        )
        repository.insertInventoryItem(item)

        // No batches inserted initially
        viewModel.recalculateItemStockFromBatchesSuspend(110)

        val itemAfter = repository.getInventoryItemById(110)
        assertNotNull(itemAfter)
        // Stock must NOT be 0!
        assertEquals(75, itemAfter!!.stockQuantity)

        // A migration batch should have been safely created
        val batches = repository.getBatchesForItem(110).first()
        assertEquals(1, batches.size)
        assertEquals(75, batches.first().stockQuantity)
        assertEquals("CAT-ORIG", batches.first().batchNumber)
    }

    // 12. Expired Batch A does not mark active Batch B expired
    @Test
    fun testExpiredBatchADoesNotMarkActiveBatchBExpired() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(id = 120, name = "Exforge HCT", dosage = "10/160/25mg", stockQuantity = 40, minRequiredStock = 10, category = "Antihypertensive", branchId = "branch-a", originatingUserUid = "test-user-uid")
        repository.insertInventoryItem(item)

        val expiredBatch = InventoryBatch(
            id = 1,
            inventoryItemId = 120,
            batchNumber = "EXF-EXP",
            stockQuantity = 10,
            expiryDate = now - 100000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-a",
            globalId = "g-exf-exp"
        )
        val activeBatch = InventoryBatch(
            id = 2,
            inventoryItemId = 120,
            batchNumber = "EXF-ACTIVE",
            stockQuantity = 30,
            expiryDate = now + 30000000000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-a",
            globalId = "g-exf-active"
        )
        repository.insertInventoryBatch(expiredBatch)
        repository.insertInventoryBatch(activeBatch)

        viewModel.recalculateItemStockFromBatchesSuspend(120)

        val itemAfter = repository.getInventoryItemById(120)
        assertNotNull(itemAfter)
        // Variant expiry should pick the active valid batch's expiry
        assertEquals(activeBatch.expiryDate, itemAfter!!.expiryDate)
        assertEquals(40, itemAfter.stockQuantity)
    }

    // 13. Variant A and Variant B cannot share mutable stock state
    @Test
    fun testVariantAAndVariantBCannotShareMutableStockState() = runBlocking {
        val vA = InventoryItem(id = 130, name = "Ceftriaxone", dosage = "1g", stockQuantity = 20, minRequiredStock = 5, category = "Antibiotic", branchId = "branch-a", originatingUserUid = "test-user-uid")
        val vB = InventoryItem(id = 131, name = "Ceftriaxone", dosage = "2g", stockQuantity = 15, minRequiredStock = 5, category = "Antibiotic", branchId = "branch-a", originatingUserUid = "test-user-uid")
        repository.insertInventoryItem(vA)
        repository.insertInventoryItem(vB)

        val bA = InventoryBatch(id = 1, inventoryItemId = 130, batchNumber = "CEF-1G", stockQuantity = 20, expiryDate = 1800000000000L)
        val bB = InventoryBatch(id = 2, inventoryItemId = 131, batchNumber = "CEF-2G", stockQuantity = 15, expiryDate = 1800000000000L)
        repository.insertInventoryBatch(bA)
        repository.insertInventoryBatch(bB)

        repository.updateInventoryBatch(bA.copy(stockQuantity = 5))

        val bACheck = repository.getBatchesForItem(130).first()
        val bBCheck = repository.getBatchesForItem(131).first()

        assertEquals(5, bACheck.first().stockQuantity)
        assertEquals(15, bBCheck.first().stockQuantity)
    }

    // 14. Stock transfer destination batch remains attached to the correct destination InventoryItem
    @Test
    fun testStockTransferDestinationBatchRemainsAttachedToCorrectDestinationItem() = runBlocking {
        val destItem = InventoryItem(
            id = 200,
            name = "Ventolin Inhaler",
            dosage = "100mcg",
            stockQuantity = 10,
            minRequiredStock = 5,
            category = "Respiratory",
            unitForm = "Inhaler",
            brand = "GSK",
            price = 4500.0,
            branchId = "branch-abuja",
            originatingUserUid = "test-user-uid",
            globalId = "GLOBAL-VENTOLIN"
        )
        repository.insertInventoryItem(destItem)

        val payload = StockTransferPayload(
            sourceGlobalId = "GLOBAL-VENTOLIN",
            sourceItemId = 100,
            name = "Ventolin Inhaler",
            dosage = "100mcg",
            unitForm = "Inhaler",
            brand = "GSK",
            category = "Respiratory",
            quantity = 25,
            batchNumber = "LOT-VTN-99",
            expiryDate = 1800000000000L,
            price = 3000.0,
            fromBranch = "branch-lagos",
            destinationBranch = "branch-abuja"
        )

        val existingBatches = repository.getBatchesForItem(destItem.id).first()
        val resolution = StockTransferPayload.resolveDestinationBatch(existingBatches, destItem.id, payload)

        assertFalse(resolution.hasConflict)
        assertTrue(resolution.isNewBatch)

        val newBatch = InventoryBatch(
            inventoryItemId = destItem.id,
            batchNumber = payload.batchNumber,
            stockQuantity = payload.quantity,
            expiryDate = payload.expiryDate,
            price = payload.price,
            costPrice = payload.price,
            status = BatchStatus.ACTIVE
        )
        repository.insertInventoryBatch(newBatch)

        val destBatches = repository.getBatchesForItem(destItem.id).first()
        assertEquals(1, destBatches.size)
        assertEquals(200, destBatches.first().inventoryItemId)
        assertEquals("LOT-VTN-99", destBatches.first().batchNumber)
        assertEquals(25, destBatches.first().stockQuantity)
    }

    // 15. CustomerMedication.inventoryItemId remains valid
    @Test
    fun testCustomerMedicationInventoryItemIdRemainsValid() = runBlocking {
        val item = InventoryItem(id = 301, name = "Metformin", dosage = "500mg", stockQuantity = 50, minRequiredStock = 10, category = "Antidiabetic", branchId = "branch-a", originatingUserUid = "test-user-uid")
        repository.insertInventoryItem(item)

        val med = CustomerMedication(
            id = 1,
            customerId = 10,
            inventoryItemId = 301,
            canonicalProductId = "CANONICAL-MET-500",
            medicationName = "Metformin",
            customDosage = "500mg BID",
            cost = 1500.0,
            cycleDays = 30,
            nextRefillDate = System.currentTimeMillis() + 30L * 24 * 60 * 60 * 1000L,
            branchId = "branch-a",
            originatingUserUid = "test-user-uid"
        )
        repository.insertCustomerMedication(med)

        val retrievedMed = repository.getMedicationsForCustomer(10).first()
        assertEquals(1, retrievedMed.size)
        assertEquals(301, retrievedMed.first().inventoryItemId)
        assertEquals("CANONICAL-MET-500", retrievedMed.first().canonicalProductId)
    }

    // 16. OperationTask.inventoryItemId remains valid
    @Test
    fun testOperationTaskInventoryItemIdRemainsValid() = runBlocking {
        val item = InventoryItem(id = 401, name = "Lisinopril", dosage = "10mg", stockQuantity = 20, minRequiredStock = 5, category = "Antihypertensive", branchId = "branch-a", originatingUserUid = "test-user-uid")
        repository.insertInventoryItem(item)

        val task = OperationTask(
            id = 1,
            title = "Cycle Count for Lisinopril",
            description = "Perform physical count for [Item ID: 401]",
            urgency = "Medium",
            category = "Manual",
            inventoryItemId = 401,
            taskType = "CYCLE_COUNT",
            branchId = "branch-a",
            originatingUserUid = "test-user-uid"
        )
        repository.insertOperationTask(task)

        val retrievedTask = repository.allOperationTasks.first().find { it.id == 1 }
        assertNotNull(retrievedTask)
        assertEquals(401, retrievedTask!!.inventoryItemId)
        assertEquals("CYCLE_COUNT", retrievedTask.taskType)
    }

    // 17. Legacy InventoryItem batchNumber/expiry data is preserved during migration
    @Test
    fun testLegacyInventoryItemBatchNumberExpiryPreservedDuringMigration() = runBlocking {
        val legacyItem = InventoryItem(
            id = 501,
            name = "Lipitor",
            dosage = "20mg",
            stockQuantity = 60,
            minRequiredStock = 10,
            category = "Cardiovascular",
            batchNumber = "LIP-LEGACY-BATCH-1",
            expiryDate = 1790000000000L,
            branchId = "branch-a",
            originatingUserUid = "test-user-uid"
        )
        repository.insertInventoryItem(legacyItem)

        viewModel.migrateLegacyInventoryBatches()

        val batches = repository.getBatchesForItem(501).first()
        assertEquals(1, batches.size)
        assertEquals("LIP-LEGACY-BATCH-1", batches.first().batchNumber)
        assertEquals(1790000000000L, batches.first().expiryDate)
        assertEquals(60, batches.first().stockQuantity)
    }

    // 18. Existing retail price is not replaced by acquisition cost
    @Test
    fun testExistingRetailPriceIsNotReplacedByAcquisitionCost() = runBlocking {
        val item = InventoryItem(
            id = 601,
            name = "Ventolin",
            dosage = "100mcg",
            stockQuantity = 20,
            minRequiredStock = 5,
            category = "Respiratory",
            price = 4500.0, // Retail price
            branchId = "branch-a",
            originatingUserUid = "test-user-uid"
        )
        repository.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = 1,
            inventoryItemId = 601,
            batchNumber = "VTN-001",
            stockQuantity = 20,
            expiryDate = 1800000000000L,
            costPrice = 3200.0, // Wholesale/acquisition cost
            price = 3200.0
        )
        repository.insertInventoryBatch(batch)

        viewModel.recalculateItemStockFromBatchesSuspend(601)

        val updatedItem = repository.getInventoryItemById(601)
        assertNotNull(updatedItem)
        assertEquals(4500.0, updatedItem!!.price, 0.001) // Retail price preserved!
    }
}
