package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
import com.example.receiver.NotificationActionReceiver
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
class Phase27_15BInventoryAuthorityHardeningTest {

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var repository: PharmacyRepository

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
    }

    @After
    fun tearDown() {
        runBlocking {
            val dao = database.pharmacyDao()
            dao.clearAllData()
            dao.clearSyncOutbox()
        }
    }

    @Test
    fun testBlankOrNullStatusNeverTreatedAsActive() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 101,
                name = "Paracetamol",
                dosage = "500mg",
                stockQuantity = 0,
                minRequiredStock = 10,
                category = "Analgesic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val activeBatch = InventoryBatch(
                id = 1,
                inventoryItemId = 101,
                batchNumber = "BATCH-ACTIVE",
                stockQuantity = 50,
                expiryDate = now + 100000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-batch-1",
                originatingUserUid = "user-uid-001"
            )
            val blankBatch = InventoryBatch(
                id = 2,
                inventoryItemId = 101,
                batchNumber = "BATCH-BLANK",
                stockQuantity = 30,
                expiryDate = now + 100000000L,
                status = "",
                branchId = "branch-alpha",
                globalId = "g-batch-2",
                originatingUserUid = "user-uid-001"
            )
            val quarantinedBatch = InventoryBatch(
                id = 3,
                inventoryItemId = 101,
                batchNumber = "BATCH-QUARANTINED",
                stockQuantity = 20,
                expiryDate = now + 100000000L,
                status = BatchStatus.QUARANTINED,
                branchId = "branch-alpha",
                globalId = "g-batch-3",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(activeBatch)
            repository.insertInventoryBatch(blankBatch)
            repository.insertInventoryBatch(quarantinedBatch)

            // Query active batches
            val activeBatches = repository.getActiveBatchesForItemAndBranchDirect(101, "branch-alpha")
            assertEquals(1, activeBatches.size)
            assertEquals("BATCH-ACTIVE", activeBatches.first().batchNumber)
            assertEquals(50, activeBatches.first().stockQuantity)

            val flowBatches = repository.getActiveBatchesForItem(101).first()
            assertEquals(1, flowBatches.size)
            assertEquals("BATCH-ACTIVE", flowBatches.first().batchNumber)
        }
    }

    @Test
    fun testRemoteBatchIngestionAtomicTransaction() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 201,
                name = "Amoxicillin",
                dosage = "250mg",
                stockQuantity = 0,
                minRequiredStock = 15,
                category = "Antibiotic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val incomingBatch = InventoryBatch(
                id = 0,
                inventoryItemId = 201,
                batchNumber = "REMOTE-AMX-01",
                stockQuantity = 75,
                expiryDate = now + 500000000L,
                price = 120.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                version = 1L,
                updatedAt = now,
                originatingUserUid = "user-remote-002",
                globalId = "global-amx-remote-01"
            )

            val ingested = repository.executeRemoteBatchIngestionTransaction(incomingBatch, now)
            assertTrue(ingested)

            // Verify batch was inserted
            val storedBatch = repository.getBatchByBranchAndGlobalId("branch-alpha", "global-amx-remote-01")
            assertNotNull(storedBatch)
            assertEquals(75, storedBatch!!.stockQuantity)
            assertEquals(BatchStatus.ACTIVE, storedBatch.status)

            // Verify parent item stock was atomically updated
            val updatedItem = repository.getInventoryItemById(201)
            assertNotNull(updatedItem)
            assertEquals(75, updatedItem!!.stockQuantity)

            // Ingesting newer version
            val updatedRemoteBatch = incomingBatch.copy(
                stockQuantity = 50,
                version = 2L,
                updatedAt = now + 1000L
            )
            val secondIngest = repository.executeRemoteBatchIngestionTransaction(updatedRemoteBatch, now + 1000L)
            assertTrue(secondIngest)

            val refetchedItem = repository.getInventoryItemById(201)
            assertEquals(50, refetchedItem!!.stockQuantity)

            // Ingesting stale/older version -> no mutation
            val staleBatch = incomingBatch.copy(
                stockQuantity = 100,
                version = 1L,
                updatedAt = now - 5000L
            )
            val staleResult = repository.executeRemoteBatchIngestionTransaction(staleBatch, now + 2000L)
            assertFalse(staleResult)
            assertEquals(50, repository.getInventoryItemById(201)!!.stockQuantity)
        }
    }

    @Test
    fun testInventoryItemDeletionGuardPreventsOrphaning() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 301,
                name = "Ibuprofen",
                dosage = "400mg",
                stockQuantity = 40,
                minRequiredStock = 5,
                category = "Analgesic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batch = InventoryBatch(
                id = 30101,
                inventoryItemId = 301,
                batchNumber = "IBU-001",
                stockQuantity = 40,
                expiryDate = now + 100000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-ibu-001",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch)

            val outbox = SyncOutboxRecord(
                branchId = "branch-alpha",
                entityType = "INVENTORY",
                entityId = "301",
                operationType = "DELETE",
                payloadJson = "{}",
                originatingUserUid = "user-uid-001"
            )

            // Deleting item with active batches must fail
            assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    repository.executeInventoryItemDeletionTransaction(item, outbox)
                }
            }

            // Verify item still exists
            assertNotNull(repository.getInventoryItemById(301))
        }
    }

    @Test
    fun testNotificationQuarantineAuthoritativePhysicalMutation() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 401,
                name = "Ciprofloxacin",
                dosage = "500mg",
                stockQuantity = 60,
                minRequiredStock = 10,
                category = "Antibiotic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batch = InventoryBatch(
                id = 40101,
                inventoryItemId = 401,
                batchNumber = "CIP-LOT-99",
                stockQuantity = 60,
                expiryDate = now + 86400000L, // expiring soon
                price = 500.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-cip-001",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch)

            val task = OperationTask(
                id = 55,
                title = "Quarantine Expiring Ciprofloxacin",
                description = "Batch CIP-LOT-99 near expiry",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 401,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            // Trigger notification action
            val receiver = NotificationActionReceiver()
            val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 55L)
            }

            receiver.onReceive(context, intent)

            // Give async dispatch time to complete
            kotlinx.coroutines.delay(500)

            // 1. Verify batch status changed to QUARANTINED
            val storedBatch = repository.getBatchById(40101)
            assertNotNull(storedBatch)
            assertEquals(BatchStatus.QUARANTINED, storedBatch!!.status)

            // 2. Verify parent item aggregate stock recalculated to 0 (no remaining ACTIVE batches)
            val updatedItem = repository.getInventoryItemById(401)
            assertNotNull(updatedItem)
            assertEquals(0, updatedItem!!.stockQuantity)

            // 3. Verify ledger entry created with SUSPENSE:Quarantine
            val ledgerEntries = repository.getLedgerEntriesByItem(401).first()
            assertTrue(ledgerEntries.isNotEmpty())
            val quarantineLedger = ledgerEntries.firstOrNull { it.transactionType == "QUARANTINE" }
            assertNotNull(quarantineLedger)
            assertEquals("SUSPENSE:Quarantine", quarantineLedger!!.debitAccount)
            assertEquals("BRANCH:branch-alpha", quarantineLedger.creditAccount)
            assertEquals(60, quarantineLedger.quantity)

            // 4. Verify task marked completed
            val updatedTask = repository.getOperationTaskById(55)
            assertNotNull(updatedTask)
            assertTrue(updatedTask!!.isCompleted)
            assertEquals("Dr. Test", updatedTask.verifiedBy)
        }
    }

    @Test
    fun testCheckoutFailsClosedOnNonActiveOrExpiredBatch() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 501,
                name = "Azithromycin",
                dosage = "500mg",
                stockQuantity = 20,
                minRequiredStock = 5,
                category = "Antibiotic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val quarantinedBatch = InventoryBatch(
                id = 50101,
                inventoryItemId = 501,
                batchNumber = "AZI-QUARANTINED",
                stockQuantity = 20,
                expiryDate = now + 100000000L,
                price = 800.0,
                status = BatchStatus.QUARANTINED,
                branchId = "branch-alpha",
                globalId = "g-azi-quarantine",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(quarantinedBatch)

            val saleTx = SaleTransaction(
                id = 1L,
                clientTransactionId = "TX-AZI-001",
                customerNameSnapshot = "John Doe",
                subtotal = 800.0,
                grandTotal = 800.0,
                createdAt = now,
                completedAt = now,
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                paymentMethod = "CASH"
            )
            val lineItem = SaleLineItem(
                id = 1L,
                clientTransactionId = "TX-AZI-001",
                inventoryItemId = 501,
                productNameSnapshot = "Azithromycin 500mg",
                quantity = 1,
                unitPrice = 800.0,
                unitCost = 500.0,
                lineTotal = 800.0,
                branchId = "branch-alpha"
            )
            val allocation = SaleLineBatchAllocation(
                saleLineItemId = 1L,
                clientTransactionId = "TX-AZI-001",
                inventoryItemId = 501,
                inventoryBatchId = 50101,
                batchGlobalId = "g-azi-quarantine",
                quantity = 1,
                unitCost = 500.0,
                branchId = "branch-alpha"
            )
            val outbox = SyncOutboxRecord(
                branchId = "branch-alpha",
                entityType = "SALE",
                entityId = "TX-AZI-001",
                operationType = "CREATE",
                payloadJson = "{}",
                originatingUserUid = "user-uid-001"
            )

            // Multi-item checkout allocating from QUARANTINED batch must fail closed
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.executeMultiItemCheckoutTransaction(
                        saleTransaction = saleTx,
                        saleLinesWithAllocations = listOf(Pair(lineItem, listOf(allocation))),
                        updatedBatches = listOf(quarantinedBatch),
                        ledgerEntries = emptyList(),
                        outboxRecords = listOf(outbox)
                    )
                }
            }
        }
    }
}
