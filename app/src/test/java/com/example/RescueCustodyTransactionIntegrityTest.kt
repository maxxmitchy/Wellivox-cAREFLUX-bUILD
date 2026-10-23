package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
class RescueCustodyTransactionIntegrityTest {
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private val branchId = "branch-rescue-test"
    private val actorUid = "user-rescue-test"

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = PharmacyDatabase.getDatabase(context)
        dao = database.pharmacyDao()
        runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            database.clearAllTables()
            dao.clearAllData()
            dao.clearSyncOutbox()
        }
    }

    @After
    fun tearDown() = runBlocking(kotlinx.coroutines.Dispatchers.IO) {
        database.clearAllTables()
        dao.clearAllData()
        dao.clearSyncOutbox()
    }

    @Test
    fun concurrentRescueSales_allowOnlyOnePhysicalDecrement() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 601, name = "Rescue Test Medicine", dosage = "500mg",
            stockQuantity = 10, minRequiredStock = 10, category = "Test",
            price = 1000.0, branchId = branchId,
            originatingUserUid = actorUid, globalId = "product-rescue-601"
        )
        dao.insertInventoryItem(item)

        val batch = InventoryBatch(
            inventoryItemId = item.id, batchNumber = "RESCUE-LOT-601",
            stockQuantity = 10, expiryDate = now + 30L * 24 * 60 * 60 * 1000,
            price = 1000.0, costPrice = 600.0, status = BatchStatus.ACTIVE,
            branchId = branchId, originatingUserUid = actorUid,
            globalId = "physical-batch-rescue-601"
        )
        dao.insertInventoryBatch(batch)
        val persistedBatch = dao.getBatchByBranchAndGlobalId(branchId, batch.globalId)!!

        val custody = RescueCustody(
            firestoreListingId = "listing-rescue-601", sourceBranchId = "branch-source",
            recipientBranchId = branchId, ownerUid = "source-owner", claimantUid = actorUid,
            productName = item.name, batchNumber = batch.batchNumber,
            inventoryBatchGlobalId = batch.globalId, inventoryItemId = item.id,
            inventoryBatchId = persistedBatch.id, quantityReceived = 10, quantityRemaining = 10,
            expiryDate = batch.expiryDate, acquisitionUnitPrice = 600.0,
            rescueSaleUnitPrice = 800.0, rescueCommissionPercentage = 10.0,
            receivedAt = now, status = "IN_CUSTODY",
            clientTransactionId = "handoff-rescue-601", originatingUserUid = actorUid,
            updatedAt = now
        )
        dao.insertRescueCustody(custody)
        val persistedCustody = dao.getRescueCustodyByListingId(custody.firestoreListingId)!!

        suspend fun attempt(txId: String): Result<Unit> {
            val saleQty = 6
            val currentItem = dao.getInventoryItemById(item.id)!!
            val currentBatch = dao.getBatchByIdAndBranchDirect(persistedBatch.id, branchId)!!
            val currentCustody = dao.getRescueCustodyById(persistedCustody.id)!!
            val updatedCustody = currentCustody.copy(quantityRemaining = currentCustody.quantityRemaining - saleQty)
            val updatedBatch = currentBatch.copy(stockQuantity = currentBatch.stockQuantity - saleQty, version = currentBatch.version + 1)
            val updatedItem = currentItem.copy(
                stockQuantity = currentItem.stockQuantity - saleQty,
                totalSoldQuantity = currentItem.totalSoldQuantity + saleQty,
                lastSoldDate = now, lastUpdated = now
            )
            val sale = MedicationSale(
                productName = currentItem.name, quantitySold = saleQty, dateSold = now,
                salePrice = 800.0 * saleQty, batchNumber = currentBatch.batchNumber,
                clientTransactionId = txId, branchId = branchId, originatingUserUid = actorUid
            )
            val outbox = SyncOutboxRecord(
                branchId = branchId, entityType = "SALE", entityId = txId,
                operationType = "SALE_SYNC",
                payloadJson = "{\"clientTransactionId\":\"" + txId + "\",\"quantitySold\":" + saleQty + "}",
                clientTransactionId = txId, originatingUserUid = actorUid
            )
            val rescueOutbox = SyncOutboxRecord(
                branchId = branchId, entityType = "RESCUE_SALE",
                entityId = persistedCustody.firestoreListingId,
                operationType = "RESCUE_SALE_CONFIRM",
                payloadJson = "{\"listingId\":\"" + persistedCustody.firestoreListingId +
                    "\",\"saleTransactionId\":\"" + txId +
                    "\",\"claimantUid\":\"" + actorUid +
                    "\",\"claimantBranchId\":\"" + branchId +
                    "\",\"quantity\":" + saleQty + "}",
                clientTransactionId = txId + ":RESCUE", originatingUserUid = actorUid
            )
            return runCatching {
                dao.recordRescueCustodySaleTransaction(
                    persistedCustody, updatedCustody, currentBatch, updatedBatch,
                    currentItem, updatedItem, sale, outbox, rescueOutbox
                )
            }
        }

        val results = coroutineScope {
            listOf(
                async { attempt("rescue-sale-concurrent-A") },
                async { attempt("rescue-sale-concurrent-B") }
            ).awaitAll()
        }

        assertEquals(1, results.count { it.isSuccess })
        assertEquals(1, results.count { it.isFailure })

        val finalCustody = dao.getRescueCustodyById(persistedCustody.id)!!
        val finalBatch = dao.getBatchByIdAndBranchDirect(persistedBatch.id, branchId)!!
        val finalItem = dao.getInventoryItemById(item.id)!!
        assertEquals(4, finalCustody.quantityRemaining)
        assertEquals(4, finalBatch.stockQuantity)
        assertEquals(4, finalItem.stockQuantity)
        assertEquals(6, finalItem.totalSoldQuantity)

        val sales = dao.getMedicationSalesForBranch(branchId).first()
        assertEquals(1, sales.size)
        val outbox = dao.getPendingOutboxForBranchDirect(branchId)
        assertEquals(2, outbox.size)
        assertEquals(1, outbox.count { it.entityType == "SALE" })
        assertEquals(1, outbox.count { it.entityType == "RESCUE_SALE" })
    }

    @Test
    fun duplicateRescueSaleTransactionId_cannotDecrementPhysicalStockTwice() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(id = 603, name = "Rescue Duplicate Sale Medicine", dosage = "100mg", stockQuantity = 8, minRequiredStock = 1, category = "Test", price = 1000.0, branchId = branchId, originatingUserUid = actorUid, globalId = "product-rescue-603")
        dao.insertInventoryItem(item)
        val batch = InventoryBatch(inventoryItemId = item.id, batchNumber = "RESCUE-LOT-603", stockQuantity = 8, expiryDate = now + 30L * 24 * 60 * 60 * 1000, price = 1000.0, costPrice = 600.0, status = BatchStatus.ACTIVE, branchId = branchId, originatingUserUid = actorUid, globalId = "physical-batch-rescue-603")
        dao.insertInventoryBatch(batch)
        val persistedBatch = dao.getBatchByBranchAndGlobalId(branchId, batch.globalId)!!
        val custody = RescueCustody(firestoreListingId = "listing-rescue-603", sourceBranchId = "source-603", recipientBranchId = branchId, ownerUid = "owner-603", claimantUid = actorUid, productName = item.name, batchNumber = batch.batchNumber, inventoryBatchGlobalId = batch.globalId, inventoryItemId = item.id, inventoryBatchId = persistedBatch.id, quantityReceived = 8, quantityRemaining = 8, expiryDate = batch.expiryDate, acquisitionUnitPrice = 600.0, rescueSaleUnitPrice = 800.0, rescueCommissionPercentage = 10.0, receivedAt = now, status = "IN_CUSTODY", clientTransactionId = "handoff-rescue-603", originatingUserUid = actorUid, updatedAt = now)
        dao.insertRescueCustody(custody)
        val persistedCustody = dao.getRescueCustodyByListingId(custody.firestoreListingId)!!
        val txId = "rescue-sale-duplicate-603"
        val saleQty = 3

        suspend fun executeSale() {
            val currentItem = dao.getInventoryItemById(item.id)!!
            val currentBatch = dao.getBatchByIdAndBranchDirect(persistedBatch.id, branchId)!!
            val currentCustody = dao.getRescueCustodyById(persistedCustody.id)!!
            val updatedCustody = currentCustody.copy(quantityRemaining = currentCustody.quantityRemaining - saleQty)
            val updatedBatch = currentBatch.copy(stockQuantity = currentBatch.stockQuantity - saleQty, version = currentBatch.version + 1)
            val updatedItem = currentItem.copy(stockQuantity = currentItem.stockQuantity - saleQty, totalSoldQuantity = currentItem.totalSoldQuantity + saleQty, lastSoldDate = now, lastUpdated = now)
            val sale = MedicationSale(productName = currentItem.name, quantitySold = saleQty, dateSold = now, salePrice = 800.0 * saleQty, batchNumber = currentBatch.batchNumber, clientTransactionId = txId, branchId = branchId, originatingUserUid = actorUid)
            val outbox = SyncOutboxRecord(branchId = branchId, entityType = "SALE", entityId = txId, operationType = "SALE_SYNC", payloadJson = "{\"clientTransactionId\":\"" + txId + "\",\"quantitySold\":" + saleQty + "}", clientTransactionId = txId, originatingUserUid = actorUid)
            val rescueOutbox = SyncOutboxRecord(branchId = branchId, entityType = "RESCUE_SALE", entityId = persistedCustody.firestoreListingId, operationType = "RESCUE_SALE_CONFIRM", payloadJson = "{\"listingId\":\"" + persistedCustody.firestoreListingId + "\",\"saleTransactionId\":\"" + txId + "\",\"claimantUid\":\"" + actorUid + "\",\"claimantBranchId\":\"" + branchId + "\",\"quantity\":" + saleQty + "}", clientTransactionId = txId + ":RESCUE", originatingUserUid = actorUid)
            dao.recordRescueCustodySaleTransaction(currentCustody, updatedCustody, currentBatch, updatedBatch, currentItem, updatedItem, sale, outbox, rescueOutbox)
        }

        executeSale()
        val postFirstSaleItem = dao.getInventoryItemById(item.id)!!
        val postFirstSaleBatch = dao.getBatchByIdAndBranchDirect(persistedBatch.id, branchId)!!
        val postFirstSaleCustody = dao.getRescueCustodyById(persistedCustody.id)!!
        assertEquals(5, postFirstSaleItem.stockQuantity)
        assertEquals(3, postFirstSaleItem.totalSoldQuantity)
        assertEquals(5, postFirstSaleBatch.stockQuantity)
        assertEquals(2L, postFirstSaleBatch.version)
        assertEquals(5, postFirstSaleCustody.quantityRemaining)
        assertEquals(1, dao.getMedicationSalesForBranch(branchId).first().size)
        assertEquals(2, dao.getPendingOutboxForBranchDirect(branchId).size)

        var duplicateFailed = false
        try {
            executeSale()
            org.junit.Assert.fail("Expected exception when re-executing sale with duplicate clientTransactionId")
        } catch (_: Exception) {
            duplicateFailed = true
        }
        assertTrue("Duplicate transaction execution must be rejected", duplicateFailed)

        // Verify complete rollback: No partial mutations to item, batch, custody, sales, or outbox
        val postDupItem = dao.getInventoryItemById(item.id)!!
        val postDupBatch = dao.getBatchByIdAndBranchDirect(persistedBatch.id, branchId)!!
        val postDupCustody = dao.getRescueCustodyById(persistedCustody.id)!!
        assertEquals(5, postDupItem.stockQuantity)
        assertEquals(3, postDupItem.totalSoldQuantity)
        assertEquals(postFirstSaleItem.lastSoldDate, postDupItem.lastSoldDate)
        assertEquals(5, postDupBatch.stockQuantity)
        assertEquals(postFirstSaleBatch.version, postDupBatch.version)
        assertEquals(5, postDupCustody.quantityRemaining)
        assertEquals(postFirstSaleCustody.updatedAt, postDupCustody.updatedAt)

        val allSales = dao.getMedicationSalesForBranch(branchId).first()
        assertEquals(1, allSales.size)
        assertEquals(3, dao.getMedicationSaleByClientTransactionId(txId)!!.quantitySold)

        val outbox = dao.getPendingOutboxForBranchDirect(branchId)
        assertEquals(2, outbox.size)
        assertEquals(1, outbox.count { it.entityType == "SALE" })
        assertEquals(1, outbox.count { it.entityType == "RESCUE_SALE" })
    }

    @Test
    fun concurrentDuplicateRescueSales_sameTransactionId_allowsOnlyOnePhysicalDecrement() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(id = 605, name = "Rescue Concurrent Duplicate Medicine", dosage = "200mg", stockQuantity = 8, minRequiredStock = 1, category = "Test", price = 1000.0, branchId = branchId, originatingUserUid = actorUid, globalId = "product-rescue-605")
        dao.insertInventoryItem(item)
        val batch = InventoryBatch(inventoryItemId = item.id, batchNumber = "RESCUE-LOT-605", stockQuantity = 8, expiryDate = now + 30L * 24 * 60 * 60 * 1000, price = 1000.0, costPrice = 600.0, status = BatchStatus.ACTIVE, branchId = branchId, originatingUserUid = actorUid, globalId = "physical-batch-rescue-605")
        dao.insertInventoryBatch(batch)
        val persistedBatch = dao.getBatchByBranchAndGlobalId(branchId, batch.globalId)!!
        val custody = RescueCustody(firestoreListingId = "listing-rescue-605", sourceBranchId = "source-605", recipientBranchId = branchId, ownerUid = "owner-605", claimantUid = actorUid, productName = item.name, batchNumber = batch.batchNumber, inventoryBatchGlobalId = batch.globalId, inventoryItemId = item.id, inventoryBatchId = persistedBatch.id, quantityReceived = 8, quantityRemaining = 8, expiryDate = batch.expiryDate, acquisitionUnitPrice = 600.0, rescueSaleUnitPrice = 800.0, rescueCommissionPercentage = 10.0, receivedAt = now, status = "IN_CUSTODY", clientTransactionId = "handoff-rescue-605", originatingUserUid = actorUid, updatedAt = now)
        dao.insertRescueCustody(custody)
        val persistedCustody = dao.getRescueCustodyByListingId(custody.firestoreListingId)!!

        val sameTxId = "rescue-sale-duplicate-concurrent-605"
        val saleQty = 3

        suspend fun attempt(): Result<Unit> {
            val currentItem = dao.getInventoryItemById(item.id)!!
            val currentBatch = dao.getBatchByIdAndBranchDirect(persistedBatch.id, branchId)!!
            val currentCustody = dao.getRescueCustodyById(persistedCustody.id)!!
            val updatedCustody = currentCustody.copy(quantityRemaining = currentCustody.quantityRemaining - saleQty)
            val updatedBatch = currentBatch.copy(stockQuantity = currentBatch.stockQuantity - saleQty, version = currentBatch.version + 1)
            val updatedItem = currentItem.copy(
                stockQuantity = currentItem.stockQuantity - saleQty,
                totalSoldQuantity = currentItem.totalSoldQuantity + saleQty,
                lastSoldDate = now, lastUpdated = now
            )
            val sale = MedicationSale(
                productName = currentItem.name, quantitySold = saleQty, dateSold = now,
                salePrice = 800.0 * saleQty, batchNumber = currentBatch.batchNumber,
                clientTransactionId = sameTxId, branchId = branchId, originatingUserUid = actorUid
            )
            val outbox = SyncOutboxRecord(
                branchId = branchId, entityType = "SALE", entityId = sameTxId,
                operationType = "SALE_SYNC",
                payloadJson = "{\"clientTransactionId\":\"" + sameTxId + "\",\"quantitySold\":" + saleQty + "}",
                clientTransactionId = sameTxId, originatingUserUid = actorUid
            )
            val rescueOutbox = SyncOutboxRecord(
                branchId = branchId, entityType = "RESCUE_SALE",
                entityId = persistedCustody.firestoreListingId,
                operationType = "RESCUE_SALE_CONFIRM",
                payloadJson = "{\"listingId\":\"" + persistedCustody.firestoreListingId +
                    "\",\"saleTransactionId\":\"" + sameTxId +
                    "\",\"claimantUid\":\"" + actorUid +
                    "\",\"claimantBranchId\":\"" + branchId +
                    "\",\"quantity\":" + saleQty + "}",
                clientTransactionId = sameTxId + ":RESCUE", originatingUserUid = actorUid
            )
            return runCatching {
                dao.recordRescueCustodySaleTransaction(
                    currentCustody, updatedCustody, currentBatch, updatedBatch,
                    currentItem, updatedItem, sale, outbox, rescueOutbox
                )
            }
        }

        val results = coroutineScope {
            listOf(
                async { attempt() },
                async { attempt() }
            ).awaitAll()
        }

        assertEquals(1, results.count { it.isSuccess })
        assertEquals(1, results.count { it.isFailure })

        val finalCustody = dao.getRescueCustodyById(persistedCustody.id)!!
        val finalBatch = dao.getBatchByIdAndBranchDirect(persistedBatch.id, branchId)!!
        val finalItem = dao.getInventoryItemById(item.id)!!
        assertEquals(5, finalCustody.quantityRemaining)
        assertEquals(5, finalBatch.stockQuantity)
        assertEquals(5, finalItem.stockQuantity)
        assertEquals(3, finalItem.totalSoldQuantity)

        val sales = dao.getMedicationSalesForBranch(branchId).first()
        assertEquals(1, sales.size)
        assertEquals(sameTxId, sales.first().clientTransactionId)
        val outbox = dao.getPendingOutboxForBranchDirect(branchId)
        assertEquals(2, outbox.size)
        assertEquals(1, outbox.count { it.entityType == "SALE" })
        assertEquals(1, outbox.count { it.entityType == "RESCUE_SALE" })
    }

    @Test
    fun repeatedRescueHandoff_isIdempotentAndMovesPhysicalStockOnce() = runBlocking {
        val now = System.currentTimeMillis()
        val sourceBranch = "branch-rescue-source"
        val recipientBranch = "branch-rescue-destination"
        val ownerUid = "owner-rescue-602"
        val claimantUid = "claimant-rescue-602"
        val productGlobalId = "product-rescue-602"
        val physicalBatchGlobalId = "physical-batch-rescue-602"
        val listingId = "listing-rescue-602"
        val qty = 6

        val sourceItem = InventoryItem(
            id = 602, name = "Rescue Handoff Medicine", dosage = "250mg",
            stockQuantity = 10, minRequiredStock = 2, category = "Test",
            price = 1000.0, branchId = sourceBranch,
            originatingUserUid = ownerUid, globalId = productGlobalId
        )
        dao.insertInventoryItem(sourceItem)

        val sourceBatch = InventoryBatch(
            inventoryItemId = sourceItem.id, batchNumber = "RESCUE-LOT-602",
            stockQuantity = 10, expiryDate = now + 30L * 24 * 60 * 60 * 1000,
            price = 1000.0, costPrice = 600.0, status = BatchStatus.ACTIVE,
            branchId = sourceBranch, originatingUserUid = ownerUid,
            globalId = physicalBatchGlobalId
        )
        dao.insertInventoryBatch(sourceBatch)
        val persistedSourceBatch = dao.getBatchByBranchAndGlobalId(sourceBranch, physicalBatchGlobalId)!!

        val recipientItem = InventoryItem(
            id = 702, name = sourceItem.name, dosage = sourceItem.dosage,
            stockQuantity = 0, minRequiredStock = 2, category = sourceItem.category,
            price = 1200.0, branchId = recipientBranch,
            originatingUserUid = claimantUid, globalId = productGlobalId
        )
        dao.insertInventoryItem(recipientItem)
        val persistedRecipientItem = dao.getInventoryItemByGlobalIdAndBranch(productGlobalId, recipientBranch)!!

        val listing = RescueListing(
            firestoreId = listingId, productName = sourceItem.name,
            batchNumber = persistedSourceBatch.batchNumber,
            inventoryItemId = sourceItem.id, inventoryItemGlobalId = productGlobalId,
            inventoryBatchId = persistedSourceBatch.id, inventoryBatchGlobalId = physicalBatchGlobalId,
            quantity = qty, expiryDate = persistedSourceBatch.expiryDate,
            sellingPrice = 800.0, commissionPercentage = 10.0,
            rescueDurationDays = 30, ownerDeviceId = "source-device-602",
            ownerDeviceModel = "Source Device", ownerUid = ownerUid,
            branchId = sourceBranch, claimantUid = claimantUid,
            claimantBranchId = recipientBranch, claimedAt = now,
            listedAt = now, status = "Accepted",
            acceptedByDeviceId = "destination-device-602",
            acceptedByDeviceModel = "Destination Device", acceptedAt = now
        )

        val recipientBatch = InventoryBatch(
            inventoryItemId = persistedRecipientItem.id,
            batchNumber = persistedSourceBatch.batchNumber,
            stockQuantity = qty, expiryDate = persistedSourceBatch.expiryDate,
            supplier = persistedSourceBatch.supplier, price = listing.sellingPrice,
            costPrice = persistedSourceBatch.costPrice, status = BatchStatus.ACTIVE,
            branchId = recipientBranch, originatingUserUid = claimantUid,
            globalId = physicalBatchGlobalId
        )
        val custody = RescueCustody(
            firestoreListingId = listingId, sourceBranchId = sourceBranch,
            recipientBranchId = recipientBranch, ownerUid = ownerUid,
            claimantUid = claimantUid, productName = sourceItem.name,
            batchNumber = persistedSourceBatch.batchNumber,
            inventoryBatchGlobalId = physicalBatchGlobalId,
            inventoryItemId = persistedRecipientItem.id, inventoryBatchId = 0,
            quantityReceived = qty, quantityRemaining = qty,
            expiryDate = persistedSourceBatch.expiryDate,
            acquisitionUnitPrice = persistedSourceBatch.costPrice,
            rescueSaleUnitPrice = listing.sellingPrice,
            rescueCommissionPercentage = listing.commissionPercentage,
            receivedAt = now, status = "IN_CUSTODY",
            clientTransactionId = "handoff-rescue-602",
            originatingUserUid = claimantUid, updatedAt = now
        )

        val sourceRef = "RESCUE_HANDOFF:$listingId:SOURCE"
        val destinationRef = "RESCUE_HANDOFF:$listingId:DESTINATION"
        val sourceLedger = InventoryLedgerEntry(
            inventoryItemId = sourceItem.id, itemName = sourceItem.name,
            batchNumber = sourceItem.batchNumber, transactionType = "BRANCH_TRANSFER",
            debitAccount = "BRANCH:$recipientBranch", creditAccount = "BRANCH:$sourceBranch",
            quantity = qty, unitPrice = persistedSourceBatch.costPrice,
            totalValue = qty * persistedSourceBatch.costPrice,
            referenceId = sourceRef, actorName = claimantUid,
            notes = "Rescue handoff source", branchId = sourceBranch
        )
        val recipientLedger = InventoryLedgerEntry(
            inventoryItemId = persistedRecipientItem.id, itemName = recipientItem.name,
            batchNumber = recipientBatch.batchNumber, transactionType = "BRANCH_TRANSFER",
            debitAccount = "BRANCH:$recipientBranch", creditAccount = "BRANCH:$sourceBranch",
            quantity = qty, unitPrice = listing.sellingPrice,
            totalValue = qty * listing.sellingPrice,
            referenceId = destinationRef, actorName = claimantUid,
            notes = "Rescue handoff destination", branchId = recipientBranch
        )
        val confirmationOutbox = SyncOutboxRecord(
            branchId = recipientBranch,
            entityType = "RESCUE_HANDOFF",
            entityId = listingId,
            operationType = "RESCUE_HANDOFF_CONFIRM",
            payloadJson = "{}",
            clientTransactionId = "transfer-rescue-602",
            originatingUserUid = claimantUid
        )
        val first = dao.executeRescueHandoffTransaction(
            listing, sourceItem, persistedSourceBatch, persistedRecipientItem,
            recipientBatch, custody, sourceLedger, recipientLedger,
            null, null, confirmationOutbox, null, null
        )
        val second = dao.executeRescueHandoffTransaction(
            listing, sourceItem, persistedSourceBatch, persistedRecipientItem,
            recipientBatch, custody, sourceLedger, recipientLedger,
            null, null, confirmationOutbox, null, null
        )

        assertEquals(first.globalId, second.globalId)
        assertEquals(4, dao.getBatchByBranchAndGlobalId(sourceBranch, physicalBatchGlobalId)!!.stockQuantity)
        assertEquals(4, dao.getInventoryItemById(sourceItem.id)!!.stockQuantity)
        assertEquals(qty, dao.getInventoryItemByGlobalIdAndBranch(productGlobalId, recipientBranch)!!.stockQuantity)

        val destinationBatches = dao.getBatchesForItemAndBranchDirect(persistedRecipientItem.id, recipientBranch)
        assertEquals(1, destinationBatches.size)
        assertEquals(qty, destinationBatches.single().stockQuantity)
        assertEquals(physicalBatchGlobalId, destinationBatches.single().globalId)

        val custodyRows = dao.observeRescueCustody(recipientBranch).first()
        assertEquals(1, custodyRows.size)
        assertEquals(qty, custodyRows.single().quantityRemaining)
        assertEquals(persistedRecipientItem.id, custodyRows.single().inventoryItemId)
        assertEquals(destinationBatches.single().id, custodyRows.single().inventoryBatchId)
        assertEquals(destinationBatches.single().id, first.inventoryBatchId)

        assertNotNull(dao.getLedgerEntryByReferenceId(sourceRef))
        assertNotNull(dao.getLedgerEntryByReferenceId(destinationRef))
        assertEquals(2, dao.getLedgerEntriesByReferenceId(sourceRef).size + dao.getLedgerEntriesByReferenceId(destinationRef).size)

        val outbox = dao.getPendingOutboxForBranchDirect(sourceBranch) +
            dao.getPendingOutboxForBranchDirect(recipientBranch)
        assertEquals(1, outbox.count { it.entityType == "RESCUE_HANDOFF" })
        assertEquals(1, outbox.count { it.operationType == "RESCUE_HANDOFF_CONFIRM" })
        assertEquals("transfer-rescue-602", outbox.single().clientTransactionId)
        assertEquals(1, outbox.size)
    }

    @Test
    fun staleInventoryItemSnapshot_cannotOverwriteAuthoritativeRescueAggregate() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(id = 604, name = "Rescue Stale Snapshot Medicine", dosage = "250mg", stockQuantity = 10, minRequiredStock = 1, category = "Test", price = 1000.0, branchId = branchId, originatingUserUid = actorUid, globalId = "product-rescue-604")
        dao.insertInventoryItem(item)
        val batch = InventoryBatch(inventoryItemId = item.id, batchNumber = "RESCUE-LOT-604", stockQuantity = 10, expiryDate = now + 30L * 24 * 60 * 60 * 1000, price = 1000.0, costPrice = 600.0, status = BatchStatus.ACTIVE, branchId = branchId, originatingUserUid = actorUid, globalId = "physical-batch-rescue-604")
        dao.insertInventoryBatch(batch)
        val persistedBatch = dao.getBatchByBranchAndGlobalId(branchId, batch.globalId)!!
        val custody = RescueCustody(firestoreListingId = "listing-rescue-604", sourceBranchId = "source-604", recipientBranchId = branchId, ownerUid = "owner-604", claimantUid = actorUid, productName = item.name, batchNumber = batch.batchNumber, inventoryBatchGlobalId = batch.globalId, inventoryItemId = item.id, inventoryBatchId = persistedBatch.id, quantityReceived = 10, quantityRemaining = 10, expiryDate = batch.expiryDate, acquisitionUnitPrice = 600.0, rescueSaleUnitPrice = 800.0, rescueCommissionPercentage = 10.0, receivedAt = now, status = "IN_CUSTODY", clientTransactionId = "handoff-rescue-604", originatingUserUid = actorUid, updatedAt = now)
        dao.insertRescueCustody(custody)
        val persistedCustody = dao.getRescueCustodyByListingId(custody.firestoreListingId)!!
        val saleQty = 4
        val currentItem = dao.getInventoryItemById(item.id)!!
        val currentBatch = dao.getBatchByBranchAndGlobalId(branchId, batch.globalId)!!
        val currentCustody = dao.getRescueCustodyById(persistedCustody.id)!!
        val updatedCustody = currentCustody.copy(quantityRemaining = 6)
        val updatedBatch = currentBatch.copy(stockQuantity = 6, version = currentBatch.version + 1)
        val staleUpdatedItem = currentItem.copy(stockQuantity = 999, totalSoldQuantity = 999, lastSoldDate = 1L, lastUpdated = 1L)
        val sale = MedicationSale(productName = currentItem.name, quantitySold = saleQty, dateSold = now, salePrice = 800.0 * saleQty, batchNumber = currentBatch.batchNumber, clientTransactionId = "rescue-sale-stale-604", branchId = branchId, originatingUserUid = actorUid)
        val outbox = SyncOutboxRecord(branchId = branchId, entityType = "SALE", entityId = sale.clientTransactionId, operationType = "SALE_SYNC", payloadJson = "{\"clientTransactionId\":\"" + sale.clientTransactionId + "\",\"quantitySold\":" + saleQty + "}", clientTransactionId = sale.clientTransactionId, originatingUserUid = actorUid)
        val rescueOutbox = SyncOutboxRecord(branchId = branchId, entityType = "RESCUE_SALE", entityId = persistedCustody.firestoreListingId, operationType = "RESCUE_SALE_CONFIRM", payloadJson = "{\"listingId\":\"" + persistedCustody.firestoreListingId + "\",\"saleTransactionId\":\"" + sale.clientTransactionId + "\",\"claimantUid\":\"" + actorUid + "\",\"claimantBranchId\":\"" + branchId + "\",\"quantity\":" + saleQty + "}", clientTransactionId = sale.clientTransactionId + ":RESCUE", originatingUserUid = actorUid)
        try {
            dao.recordRescueCustodySaleTransaction(
                currentCustody, updatedCustody, currentBatch, updatedBatch,
                currentItem, staleUpdatedItem, sale, outbox, rescueOutbox
            )
            org.junit.Assert.fail("Expected stale aggregate rejection")
        } catch (_: IllegalArgumentException) {
            // The DAO must fail closed rather than accept a caller-supplied
            // inventory aggregate that does not reconcile with the batch delta.
        }

        val finalItem = dao.getInventoryItemById(item.id)!!
        assertEquals(10, finalItem.stockQuantity)
        assertEquals(0, finalItem.totalSoldQuantity)
        assertEquals(10, dao.getBatchByBranchAndGlobalId(branchId, batch.globalId)!!.stockQuantity)
        assertEquals(10, dao.getRescueCustodyById(persistedCustody.id)!!.quantityRemaining)
        assertEquals(null, dao.getMedicationSaleByClientTransactionId(sale.clientTransactionId))
    }

    @Test
    fun rescueHandoff_isolatedToExactBatchWhenRecipientHasMultipleBatches() = runBlocking {
        val now = System.currentTimeMillis()
        val sourceBranch = "branch-multi-source"
        val recipientBranch = "branch-multi-destination"
        val ownerUid = "owner-multi"
        val claimantUid = "claimant-multi"
        val productGlobalId = "product-multi"
        val rescuedBatchGlobalId = "batch-rescued"
        val siblingBatchGlobalId = "batch-sibling"
        val listingId = "listing-multi"
        val qty = 5

        val sourceItem = InventoryItem(
            id = 801, name = "Multi Batch Rescue", dosage = "100mg",
            stockQuantity = 20, minRequiredStock = 1, category = "Test",
            price = 1000.0, branchId = sourceBranch,
            originatingUserUid = ownerUid, globalId = productGlobalId
        )
        dao.insertInventoryItem(sourceItem)

        val rescuedBatch = InventoryBatch(
            inventoryItemId = sourceItem.id, batchNumber = "RESCUED-LOT",
            stockQuantity = 5, expiryDate = now + 60L * 24 * 60 * 60 * 1000,
            price = 1000.0, costPrice = 500.0, status = BatchStatus.ACTIVE,
            branchId = sourceBranch, originatingUserUid = ownerUid,
            globalId = rescuedBatchGlobalId
        )
        val sourceSibling = rescuedBatch.copy(
            id = 0, batchNumber = "SOURCE-SIBLING", stockQuantity = 15,
            globalId = "source-sibling"
        )
        dao.insertInventoryBatch(rescuedBatch)
        dao.insertInventoryBatch(sourceSibling)
        val persistedRescuedBatch = dao.getBatchByBranchAndGlobalId(sourceBranch, rescuedBatchGlobalId)!!
        val persistedSourceSibling = dao.getBatchByBranchAndGlobalId(sourceBranch, "source-sibling")!!

        val recipientItem = InventoryItem(
            id = 802, name = sourceItem.name, dosage = sourceItem.dosage,
            stockQuantity = 10, minRequiredStock = 1, category = sourceItem.category,
            price = 1200.0, branchId = recipientBranch,
            originatingUserUid = claimantUid, globalId = productGlobalId
        )
        dao.insertInventoryItem(recipientItem)
        val recipientSibling = InventoryBatch(
            inventoryItemId = recipientItem.id, batchNumber = "DEST-SIBLING",
            stockQuantity = 10, expiryDate = now + 90L * 24 * 60 * 60 * 1000,
            price = 1200.0, costPrice = 700.0, status = BatchStatus.ACTIVE,
            branchId = recipientBranch, originatingUserUid = claimantUid,
            globalId = siblingBatchGlobalId
        )
        dao.insertInventoryBatch(recipientSibling)
        val persistedRecipientItem = dao.getInventoryItemByGlobalIdAndBranch(productGlobalId, recipientBranch)!!
        val persistedRecipientSibling = dao.getBatchByBranchAndGlobalId(recipientBranch, siblingBatchGlobalId)!!

        val listing = RescueListing(
            firestoreId = listingId, productName = sourceItem.name,
            batchNumber = persistedRescuedBatch.batchNumber,
            inventoryItemId = sourceItem.id, inventoryItemGlobalId = productGlobalId,
            inventoryBatchId = persistedRescuedBatch.id, inventoryBatchGlobalId = rescuedBatchGlobalId,
            quantity = qty, expiryDate = persistedRescuedBatch.expiryDate,
            sellingPrice = 800.0, commissionPercentage = 10.0,
            rescueDurationDays = 30, ownerUid = ownerUid, branchId = sourceBranch,
            claimantUid = claimantUid, claimantBranchId = recipientBranch,
            claimedAt = now, listedAt = now, status = "Accepted"
        )

        val recipientBatch = InventoryBatch(
            inventoryItemId = persistedRecipientItem.id,
            batchNumber = persistedRescuedBatch.batchNumber,
            stockQuantity = qty, expiryDate = persistedRescuedBatch.expiryDate,
            price = listing.sellingPrice, costPrice = persistedRescuedBatch.costPrice,
            status = BatchStatus.ACTIVE, branchId = recipientBranch,
            originatingUserUid = claimantUid, globalId = rescuedBatchGlobalId
        )
        val custody = RescueCustody(
            firestoreListingId = listingId, sourceBranchId = sourceBranch,
            recipientBranchId = recipientBranch, ownerUid = ownerUid,
            claimantUid = claimantUid, productName = sourceItem.name,
            batchNumber = persistedRescuedBatch.batchNumber,
            inventoryBatchGlobalId = rescuedBatchGlobalId,
            inventoryItemId = persistedRecipientItem.id, inventoryBatchId = 0,
            quantityReceived = qty, quantityRemaining = qty,
            expiryDate = persistedRescuedBatch.expiryDate,
            acquisitionUnitPrice = persistedRescuedBatch.costPrice,
            rescueSaleUnitPrice = listing.sellingPrice,
            rescueCommissionPercentage = listing.commissionPercentage,
            receivedAt = now, status = "IN_CUSTODY",
            clientTransactionId = "transfer-multi", originatingUserUid = claimantUid,
            updatedAt = now
        )
        val ledger = InventoryLedgerEntry(
            inventoryItemId = sourceItem.id, itemName = sourceItem.name,
            batchNumber = persistedRescuedBatch.batchNumber,
            transactionType = "BRANCH_TRANSFER", quantity = -qty,
            unitPrice = persistedRescuedBatch.costPrice,
            totalValue = persistedRescuedBatch.costPrice * qty,
            debitAccount = "IN_TRANSIT:transfer-multi",
            creditAccount = "INVENTORY:$sourceBranch",
            referenceId = "RESCUE_HANDOFF:$listingId:SOURCE",
            actorName = claimantUid, notes = "multi batch source", branchId = sourceBranch
        )
        val destinationLedger = ledger.copy(
            inventoryItemId = persistedRecipientItem.id, quantity = qty,
            debitAccount = "INVENTORY:$recipientBranch",
            creditAccount = "IN_TRANSIT:transfer-multi",
            referenceId = "RESCUE_HANDOFF:$listingId:DESTINATION",
            branchId = recipientBranch
        )
        val outbox = SyncOutboxRecord(
            branchId = recipientBranch, entityType = "RESCUE_HANDOFF",
            entityId = listingId, operationType = "RESCUE_HANDOFF_CONFIRM",
            payloadJson = "{}", clientTransactionId = "transfer-multi",
            originatingUserUid = claimantUid
        )

        dao.executeRescueHandoffTransaction(
            listing, sourceItem, persistedRescuedBatch, persistedRecipientItem,
            recipientBatch, custody, ledger, destinationLedger,
            null, null, outbox, null, null
        )

        assertEquals(15, dao.getInventoryItemById(sourceItem.id)!!.stockQuantity)
        assertEquals(0, dao.getBatchByBranchAndGlobalId(sourceBranch, rescuedBatchGlobalId)!!.stockQuantity)
        assertEquals(15, dao.getBatchByIdAndBranchDirect(persistedSourceSibling.id, sourceBranch)!!.stockQuantity)
        assertEquals(15, dao.getInventoryItemById(persistedRecipientItem.id)!!.stockQuantity)
        assertEquals(10, dao.getBatchByIdAndBranchDirect(persistedRecipientSibling.id, recipientBranch)!!.stockQuantity)

        val destinationBatches = dao.getBatchesForItemAndBranchDirect(persistedRecipientItem.id, recipientBranch)
        assertEquals(2, destinationBatches.size)
        assertEquals(qty, destinationBatches.first { it.globalId == rescuedBatchGlobalId }.stockQuantity)
        assertEquals(10, destinationBatches.first { it.globalId == siblingBatchGlobalId }.stockQuantity)

        val custodyRows = dao.observeRescueCustody(recipientBranch).first()
        assertEquals(1, custodyRows.size)
        assertEquals(rescuedBatchGlobalId, custodyRows.single().inventoryBatchGlobalId)
        assertEquals(qty, custodyRows.single().quantityRemaining)
    }


}
