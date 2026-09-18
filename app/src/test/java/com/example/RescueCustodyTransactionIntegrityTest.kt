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
        runBlocking { dao.clearAllData(); dao.clearSyncOutbox() }
    }

    @After
    fun tearDown() = runBlocking { dao.clearAllData(); dao.clearSyncOutbox() }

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
        assertEquals(5, dao.getInventoryItemById(item.id)!!.stockQuantity)
        assertEquals(3, dao.getRescueCustodyById(persistedCustody.id)!!.quantityRemaining)
        assertFailsWith<Exception> { executeSale() }
        assertEquals(5, dao.getInventoryItemById(item.id)!!.stockQuantity)
        assertEquals(5, dao.getBatchByIdAndBranchDirect(persistedBatch.id, branchId)!!.stockQuantity)
        assertEquals(3, dao.getRescueCustodyById(persistedCustody.id)!!.quantityRemaining)
        assertEquals(3, dao.getMedicationSaleByClientTransactionId(txId)!!.quantitySold)
        assertEquals(2, dao.getPendingOutboxForBranchDirect(branchId).size)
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
            inventoryItemId = sourceItem.id, inventoryBatchId = 0,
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
        val sourceOutbox = SyncOutboxRecord(
            branchId = sourceBranch, entityType = "INVENTORY",
            entityId = sourceItem.id.toString(), operationType = "UPSERT",
            // Deliberately stale aggregate: the DAO must overwrite it with the
            // post-transaction authoritative source stock.
            payloadJson = "{\"listingId\":\"$listingId\",\"transferId\":\"transfer-rescue-602\",\"sourceBatchGlobalId\":\"$physicalBatchGlobalId\",\"quantity\":$qty,\"stockQuantity\":999}",
            clientTransactionId = "handoff-rescue-602:SOURCE",
            originatingUserUid = ownerUid
        )
        val recipientOutbox = SyncOutboxRecord(
            branchId = recipientBranch, entityType = "INVENTORY",
            entityId = persistedRecipientItem.id.toString(), operationType = "UPSERT",
            // Deliberately stale aggregate: the DAO must overwrite it with the
            // post-transaction authoritative destination stock.
            payloadJson = "{\"listingId\":\"$listingId\",\"transferId\":\"transfer-rescue-602\",\"sourceBatchGlobalId\":\"$physicalBatchGlobalId\",\"quantity\":$qty,\"stockQuantity\":999}",
            clientTransactionId = "handoff-rescue-602:DESTINATION",
            originatingUserUid = claimantUid
        )

        val sourceBatchOutbox = SyncOutboxRecord(
            branchId = sourceBranch, entityType = "INVENTORY_BATCH",
            entityId = physicalBatchGlobalId, operationType = "UPSERT",
            payloadJson = "{\"inventoryItemId\":" + sourceItem.id + ",\"batchNumber\":\"" + persistedSourceBatch.batchNumber + "\",\"stockQuantity\":999,\"expiryDate\":" + persistedSourceBatch.expiryDate + ",\"price\":1000.0,\"costPrice\":600.0,\"receivedAt\":" + persistedSourceBatch.receivedAt + ",\"branchId\":\"" + sourceBranch + "\",\"version\":999,\"updatedAt\":" + persistedSourceBatch.updatedAt + ",\"originatingUserUid\":\"" + ownerUid + "\",\"globalId\":\"" + physicalBatchGlobalId + "\",\"status\":\"ACTIVE\"}",
            clientTransactionId = "handoff-rescue-602:SOURCE_BATCH", originatingUserUid = claimantUid
        )
        val recipientBatchOutbox = SyncOutboxRecord(
            branchId = recipientBranch, entityType = "INVENTORY_BATCH",
            entityId = physicalBatchGlobalId, operationType = "UPSERT",
            payloadJson = "{\"inventoryItemId\":" + persistedRecipientItem.id + ",\"batchNumber\":\"" + persistedSourceBatch.batchNumber + "\",\"stockQuantity\":999,\"expiryDate\":" + persistedSourceBatch.expiryDate + ",\"price\":800.0,\"costPrice\":600.0,\"receivedAt\":" + now + ",\"branchId\":\"" + recipientBranch + "\",\"version\":999,\"updatedAt\":" + now + ",\"originatingUserUid\":\"" + claimantUid + "\",\"globalId\":\"" + physicalBatchGlobalId + "\",\"status\":\"ACTIVE\"}",
            clientTransactionId = "handoff-rescue-602:DESTINATION_BATCH", originatingUserUid = claimantUid
        )

        val confirmationOutbox = SyncOutboxRecord(
            branchId = recipientBranch, entityType = "RESCUE_HANDOFF",
            entityId = listingId, operationType = "RESCUE_HANDOFF_CONFIRM",
            payloadJson = "{\"listingId\":\"$listingId\",\"transferId\":\"transfer-rescue-602\",\"claimantUid\":\"$claimantUid\",\"claimantBranchId\":\"$recipientBranch\",\"sourceBatchGlobalId\":\"$physicalBatchGlobalId\",\"destinationBranchId\":\"$recipientBranch\",\"quantity\":$qty}",
            clientTransactionId = "transfer-rescue-602",
            originatingUserUid = claimantUid
        )

        val first = dao.executeRescueHandoffTransaction(
            listing, sourceItem, persistedSourceBatch, persistedRecipientItem,
            recipientBatch, custody, sourceLedger, recipientLedger,
            sourceOutbox, recipientOutbox, confirmationOutbox, sourceBatchOutbox, recipientBatchOutbox
        )
        val second = dao.executeRescueHandoffTransaction(
            listing, sourceItem, persistedSourceBatch, persistedRecipientItem,
            recipientBatch, custody, sourceLedger, recipientLedger,
            sourceOutbox, recipientOutbox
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

        assertNotNull(dao.getLedgerEntryByReferenceId(sourceRef))
        assertNotNull(dao.getLedgerEntryByReferenceId(destinationRef))
        assertEquals(2, dao.getLedgerEntriesByReferenceId(sourceRef).size + dao.getLedgerEntriesByReferenceId(destinationRef).size)

        val outbox = dao.getPendingOutboxForBranchDirect(sourceBranch) +
            dao.getPendingOutboxForBranchDirect(recipientBranch)
        assertEquals(1, outbox.count { it.entityType == "RESCUE_HANDOFF" })
        assertEquals(2, outbox.count { it.entityType == "INVENTORY_BATCH" })
        val sourceBatchOutboxRow = outbox.single { it.clientTransactionId == "handoff-rescue-602:SOURCE_BATCH" }
        val destinationBatchOutboxRow = outbox.single { it.clientTransactionId == "handoff-rescue-602:DESTINATION_BATCH" }
        assertEquals(4, org.json.JSONObject(sourceBatchOutboxRow.payloadJson).getInt("stockQuantity"))
        assertEquals(6, org.json.JSONObject(destinationBatchOutboxRow.payloadJson).getInt("stockQuantity"))
        assertEquals(physicalBatchGlobalId, org.json.JSONObject(sourceBatchOutboxRow.payloadJson).getString("globalId"))
        assertEquals(physicalBatchGlobalId, org.json.JSONObject(destinationBatchOutboxRow.payloadJson).getString("globalId"))
        assertEquals(2, outbox.count { it.entityType == "INVENTORY" })
        assertEquals(1, outbox.count { it.operationType == "RESCUE_HANDOFF_CONFIRM" })

        val syncedSource = outbox.single { it.branchId == sourceBranch }
        val syncedDestination = outbox.single { it.branchId == recipientBranch }
        assertEquals(4, org.json.JSONObject(syncedSource.payloadJson).getInt("stockQuantity"))
        assertEquals(qty, org.json.JSONObject(syncedDestination.payloadJson).getInt("stockQuantity"))
        assertEquals(persistedRecipientItem.id, org.json.JSONObject(syncedDestination.payloadJson).getInt("id"))
    }

}
