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
}
