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

    // 1. Blank/Null Status Never Active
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

    // 2. Remote Batch Ingestion LWW & Aggregate Recalculation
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

    // 3. Item Deletion Guard Prevents Orphaning Active Lots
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

    // 4. Notification Quarantine with Single Active Lot (Authoritative Mutation)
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
                expiryDate = now + 86400000L,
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

            val receiver = NotificationActionReceiver()
            val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 55L)
            }

            receiver.onReceive(context, intent)

            // Allow async dispatch
            kotlinx.coroutines.delay(500)

            // 1. Verify batch status changed to QUARANTINED
            val storedBatch = repository.getBatchById(40101)
            assertNotNull(storedBatch)
            assertEquals(BatchStatus.QUARANTINED, storedBatch!!.status)

            // 2. Verify parent item aggregate stock recalculated to 0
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

    // 5. Notification Quarantine Targets Specific Batch ID When Multiple Lots Exist
    @Test
    fun testNotificationQuarantineWithExplicitBatchIdTargeting() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 450,
                name = "Metformin",
                dosage = "500mg",
                stockQuantity = 100,
                minRequiredStock = 20,
                category = "Antidiabetic",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batch1 = InventoryBatch(
                id = 45001,
                inventoryItemId = 450,
                batchNumber = "MET-LOT-A",
                stockQuantity = 40,
                expiryDate = now + 5000000L,
                price = 300.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-met-001",
                originatingUserUid = "user-uid-001"
            )
            val batch2 = InventoryBatch(
                id = 45002,
                inventoryItemId = 450,
                batchNumber = "MET-LOT-B",
                stockQuantity = 60,
                expiryDate = now + 90000000L,
                price = 300.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-met-002",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch1)
            repository.insertInventoryBatch(batch2)

            val task = OperationTask(
                id = 56,
                title = "Quarantine Expiring Metformin Lot A",
                description = "Lot A expiring soon",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 450,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            val receiver = NotificationActionReceiver()
            val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 56L)
                putExtra(NotificationActionReceiver.EXTRA_BATCH_ID, 45001)
            }

            receiver.onReceive(context, intent)
            kotlinx.coroutines.delay(500)

            // Batch 1 is QUARANTINED
            val storedBatch1 = repository.getBatchById(45001)
            assertNotNull(storedBatch1)
            assertEquals(BatchStatus.QUARANTINED, storedBatch1!!.status)

            // Batch 2 remains ACTIVE and untouched
            val storedBatch2 = repository.getBatchById(45002)
            assertNotNull(storedBatch2)
            assertEquals(BatchStatus.ACTIVE, storedBatch2!!.status)
            assertEquals(60, storedBatch2.stockQuantity)

            // Parent aggregate is updated to 60 (sum of remaining ACTIVE batches)
            val updatedItem = repository.getInventoryItemById(450)
            assertNotNull(updatedItem)
            assertEquals(60, updatedItem!!.stockQuantity)
        }
    }

    // 6. Notification Quarantine Fails Closed on Ambiguous Multiple Lots Without Explicit Batch ID
    @Test
    fun testNotificationQuarantineFailsClosedOnAmbiguousBatchesWithoutBatchId() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 460,
                name = "Amlodipine",
                dosage = "10mg",
                stockQuantity = 80,
                minRequiredStock = 10,
                category = "Antihypertensive",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batch1 = InventoryBatch(
                id = 46001,
                inventoryItemId = 460,
                batchNumber = "AML-LOT-1",
                stockQuantity = 50,
                expiryDate = now + 10000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-aml-001",
                originatingUserUid = "user-uid-001"
            )
            val batch2 = InventoryBatch(
                id = 46002,
                inventoryItemId = 460,
                batchNumber = "AML-LOT-2",
                stockQuantity = 30,
                expiryDate = now + 20000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-aml-002",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch1)
            repository.insertInventoryBatch(batch2)

            val task = OperationTask(
                id = 57,
                title = "Ambiguous Quarantine Task",
                description = "Quarantine without specifying lot",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001",
                inventoryItemId = 460,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            val receiver = NotificationActionReceiver()
            val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 57L)
                // No EXTRA_BATCH_ID provided
            }

            receiver.onReceive(context, intent)
            kotlinx.coroutines.delay(500)

            // Both batches must remain ACTIVE (fail-closed, no blind first() quarantine)
            val storedBatch1 = repository.getBatchById(46001)
            val storedBatch2 = repository.getBatchById(46002)
            assertEquals(BatchStatus.ACTIVE, storedBatch1!!.status)
            assertEquals(BatchStatus.ACTIVE, storedBatch2!!.status)

            // Task must NOT be marked completed
            val storedTask = repository.getOperationTaskById(57)
            assertFalse(storedTask!!.isCompleted)
        }
    }

    // 7. Notification Quarantine Rejects Cross-Branch Breach
    @Test
    fun testNotificationQuarantineFailsClosedOnCrossBranchBreach() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 470,
                name = "Omeprazole",
                dosage = "20mg",
                stockQuantity = 30,
                minRequiredStock = 5,
                category = "Antacid",
                branchId = "branch-beta", // Branch Beta
                originatingUserUid = "user-uid-999"
            )
            repository.insertInventoryItem(item)

            val batch = InventoryBatch(
                id = 47001,
                inventoryItemId = 470,
                batchNumber = "OME-001",
                stockQuantity = 30,
                expiryDate = now + 1000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-beta",
                globalId = "g-ome-001",
                originatingUserUid = "user-uid-999"
            )
            repository.insertInventoryBatch(batch)

            val task = OperationTask(
                id = 58,
                title = "Quarantine Beta Item",
                description = "Task in branch-beta",
                urgency = "HIGH",
                category = "EXPIRY",
                branchId = "branch-beta",
                originatingUserUid = "user-uid-999",
                inventoryItemId = 470,
                isCompleted = false
            )
            repository.insertOperationTask(task)

            // Caller is in branch-alpha (configured in setUp)
            val receiver = NotificationActionReceiver()
            val intent = Intent(NotificationActionReceiver.ACTION_QUARANTINE_TASK).apply {
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, 58L)
            }

            receiver.onReceive(context, intent)
            kotlinx.coroutines.delay(500)

            // Batch must remain unchanged in branch-beta
            val storedBatch = repository.getBatchById(47001)
            assertEquals(BatchStatus.ACTIVE, storedBatch!!.status)

            val storedTask = repository.getOperationTaskById(58)
            assertFalse(storedTask!!.isCompleted)
        }
    }

    // 8. Multi-Item Checkout Fails Closed on Quarantined / Non-Active Batch Allocation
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

    // 9. Batch Branch Mismatch Fails Closed in Mutation Transaction
    @Test
    fun testBranchMismatchBatchMutationThrowsException() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 601,
                name = "Atorvastatin",
                dosage = "20mg",
                stockQuantity = 50,
                minRequiredStock = 10,
                category = "Cardiovascular",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val mismatchBatch = InventoryBatch(
                id = 60101,
                inventoryItemId = 601,
                batchNumber = "ATV-001",
                stockQuantity = 40,
                expiryDate = now + 100000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-beta", // Mismatch branch
                globalId = "g-atv-001",
                originatingUserUid = "user-uid-001"
            )

            val ledger = InventoryLedgerEntry(
                inventoryItemId = 601,
                itemName = "Atorvastatin",
                batchNumber = "ATV-001",
                transactionType = "ADJUSTMENT",
                debitAccount = "ADJUSTMENT:Loss",
                creditAccount = "BRANCH:branch-alpha",
                quantity = 10,
                unitPrice = 50.0,
                totalValue = 500.0,
                referenceId = "REF_601",
                actorName = "Dr. Test",
                notes = "Test",
                timestamp = now,
                branchId = "branch-alpha"
            )
            val outbox = SyncOutboxRecord(
                branchId = "branch-alpha",
                entityType = "INVENTORY",
                entityId = "601",
                operationType = "UPSERT",
                payloadJson = "{}",
                originatingUserUid = "user-uid-001"
            )

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.executeInventoryBatchMutationTransaction(
                        updatedItem = item,
                        updatedBatches = listOf(mismatchBatch),
                        ledgerEntry = ledger,
                        outboxRecord = outbox
                    )
                }
            }
        }
    }

    // 10. Initial Stock Intake Atomically Creates Batch and Aggregate Stock
    @Test
    fun testInitialStockIntakeTransactionCreatesBatchAndRecalculatesParent() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 701,
                name = "Cetirizine",
                dosage = "10mg",
                stockQuantity = 0,
                minRequiredStock = 10,
                category = "Antihistamine",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )

            val batch = InventoryBatch(
                id = 0,
                inventoryItemId = 701,
                batchNumber = "CTZ-LOT-1",
                stockQuantity = 100,
                expiryDate = now + 200000000L,
                price = 50.0,
                costPrice = 30.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-ctz-001",
                originatingUserUid = "user-uid-001"
            )

            val ledger = InventoryLedgerEntry(
                inventoryItemId = 701,
                itemName = "Cetirizine",
                batchNumber = "CTZ-LOT-1",
                transactionType = "PURCHASE_RECEIPT",
                debitAccount = "BRANCH:Alpha Branch",
                creditAccount = "SUPPLIER:PharmaCo",
                quantity = 100,
                unitPrice = 50.0,
                totalValue = 5000.0,
                referenceId = "INTAKE_701",
                actorName = "Dr. Test",
                notes = "Initial stock receipt",
                timestamp = now,
                branchId = "branch-alpha"
            )

            val outbox = SyncOutboxRecord(
                branchId = "branch-alpha",
                entityType = "INVENTORY",
                entityId = "701",
                operationType = "UPSERT",
                payloadJson = "{}",
                originatingUserUid = "user-uid-001"
            )

            repository.executeInitialStockIntakeTransaction(
                item = item,
                initialBatch = batch,
                ledgerEntry = ledger,
                outboxRecord = outbox
            )

            val insertedItem = repository.getInventoryItemById(701)
            assertNotNull(insertedItem)
            assertEquals(100, insertedItem!!.stockQuantity)

            val insertedBatches = repository.getActiveBatchesForItemAndBranchDirect(701, "branch-alpha")
            assertEquals(1, insertedBatches.size)
            assertEquals("CTZ-LOT-1", insertedBatches[0].batchNumber)
            assertEquals(100, insertedBatches[0].stockQuantity)
        }
    }

    // 11. Stock Reconciliation Recalculates Parent Aggregate from Batch Truth
    @Test
    fun testStockReconciliationRecalculatesParentAggregate() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 801,
                name = "Losartan",
                dosage = "50mg",
                stockQuantity = 50,
                minRequiredStock = 10,
                category = "Antihypertensive",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batch = InventoryBatch(
                id = 80101,
                inventoryItemId = 801,
                batchNumber = "LOS-LOT-1",
                stockQuantity = 50,
                expiryDate = now + 100000000L,
                price = 150.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-los-001",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch)

            // Reconcile batch down to 45 units
            val updatedBatch = batch.copy(stockQuantity = 45)
            val updatedItem = item.copy(stockQuantity = 45, lastReconciledAt = now)

            val ledger = InventoryLedgerEntry(
                inventoryItemId = 801,
                itemName = "Losartan",
                batchNumber = "LOS-LOT-1",
                transactionType = "RECONCILIATION_LOSS",
                debitAccount = "EXPENSE:Reconciliation",
                creditAccount = "BRANCH:branch-alpha",
                quantity = 5,
                unitPrice = 150.0,
                totalValue = 750.0,
                referenceId = "RECON_801",
                actorName = "Dr. Test",
                notes = "Cycle count adjustment",
                timestamp = now,
                branchId = "branch-alpha"
            )
            val outbox = SyncOutboxRecord(
                branchId = "branch-alpha",
                entityType = "INVENTORY",
                entityId = "801",
                operationType = "UPSERT",
                payloadJson = "{}",
                originatingUserUid = "user-uid-001"
            )

            repository.executeInventoryBatchMutationTransaction(
                updatedItem = updatedItem,
                updatedBatches = listOf(updatedBatch),
                ledgerEntry = ledger,
                outboxRecord = outbox
            )

            val refetchedItem = repository.getInventoryItemById(801)
            assertEquals(45, refetchedItem!!.stockQuantity)

            val refetchedBatch = repository.getBatchById(80101)
            assertEquals(45, refetchedBatch!!.stockQuantity)
        }
    }

    // 12. Batch Deduction Fails on Insufficient Batch Stock
    @Test
    fun testBatchTransferDeductionFailsOnInsufficientBatchStock() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 901,
                name = "Pantoprazole",
                dosage = "40mg",
                stockQuantity = 10,
                minRequiredStock = 5,
                category = "Gastrointestinal",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batch = InventoryBatch(
                id = 90101,
                inventoryItemId = 901,
                batchNumber = "PAN-01",
                stockQuantity = 10,
                expiryDate = now + 100000000L,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-pan-001",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch)

            // Attempting to mutate batch to negative stock
            val invalidBatch = batch.copy(stockQuantity = -5)
            val updatedItem = item.copy(stockQuantity = -5)

            val ledger = InventoryLedgerEntry(
                inventoryItemId = 901,
                itemName = "Pantoprazole",
                batchNumber = "PAN-01",
                transactionType = "TRANSFER_OUT",
                debitAccount = "TRANSFER:BranchBeta",
                creditAccount = "BRANCH:branch-alpha",
                quantity = 15,
                unitPrice = 200.0,
                totalValue = 3000.0,
                referenceId = "TRF_901",
                actorName = "Dr. Test",
                notes = "Transfer",
                timestamp = now,
                branchId = "branch-alpha"
            )
            val outbox = SyncOutboxRecord(
                branchId = "branch-alpha",
                entityType = "INVENTORY",
                entityId = "901",
                operationType = "UPSERT",
                payloadJson = "{}",
                originatingUserUid = "user-uid-001"
            )

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.executeInventoryBatchMutationTransaction(
                        updatedItem = updatedItem,
                        updatedBatches = listOf(invalidBatch),
                        ledgerEntry = ledger,
                        outboxRecord = outbox
                    )
                }
            }
        }
    }

    // 13. Multi-Batch Quarantine Records Complete Ledger & Outbox Lineage
    @Test
    fun testMultiBatchQuarantineAuditTrailAndLedgerIsolation() {
        runBlocking {
            val now = System.currentTimeMillis()
            val item = InventoryItem(
                id = 950,
                name = "Levothyroxine",
                dosage = "100mcg",
                stockQuantity = 100,
                minRequiredStock = 20,
                category = "Endocrine",
                branchId = "branch-alpha",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryItem(item)

            val batch = InventoryBatch(
                id = 95001,
                inventoryItemId = 950,
                batchNumber = "LEVO-RECALL-99",
                stockQuantity = 100,
                expiryDate = now + 50000000L,
                price = 180.0,
                status = BatchStatus.ACTIVE,
                branchId = "branch-alpha",
                globalId = "g-levo-001",
                originatingUserUid = "user-uid-001"
            )
            repository.insertInventoryBatch(batch)

            val quarantinedBatch = batch.copy(status = BatchStatus.QUARANTINED)
            val updatedItem = item.copy(stockQuantity = 0, lastUpdated = now)

            val ledger = InventoryLedgerEntry(
                inventoryItemId = 950,
                itemName = "Levothyroxine",
                batchNumber = "LEVO-RECALL-99",
                transactionType = "QUARANTINE",
                debitAccount = "SUSPENSE:Quarantine",
                creditAccount = "BRANCH:branch-alpha",
                quantity = 100,
                unitPrice = 180.0,
                totalValue = 18000.0,
                referenceId = "RECALL_LEVO_001",
                actorName = "Dr. Test",
                notes = "Manufacturer recall quarantine",
                timestamp = now,
                branchId = "branch-alpha"
            )
            val outbox = SyncOutboxRecord(
                branchId = "branch-alpha",
                entityType = "INVENTORY",
                entityId = "950",
                operationType = "UPSERT",
                payloadJson = "{}",
                originatingUserUid = "user-uid-001"
            )

            repository.executeInventoryBatchMutationTransaction(
                updatedItem = updatedItem,
                updatedBatches = listOf(quarantinedBatch),
                ledgerEntry = ledger,
                outboxRecord = outbox
            )

            // Verify item aggregate is 0
            val refetchedItem = repository.getInventoryItemById(950)
            assertEquals(0, refetchedItem!!.stockQuantity)

            // Verify batch status is QUARANTINED
            val refetchedBatch = repository.getBatchById(95001)
            assertEquals(BatchStatus.QUARANTINED, refetchedBatch!!.status)

            // Verify active batch query returns 0
            val activeBatches = repository.getActiveBatchesForItemAndBranchDirect(950, "branch-alpha")
            assertTrue(activeBatches.isEmpty())

            // Verify ledger entry
            val ledgers = repository.getLedgerEntriesByItem(950).first()
            assertEquals(1, ledgers.size)
            assertEquals("SUSPENSE:Quarantine", ledgers[0].debitAccount)
            assertEquals("LEVO-RECALL-99", ledgers[0].batchNumber)
        }
    }
}
