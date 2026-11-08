package com.example

import com.example.data.BatchStatus
import com.example.data.InventoryBatch
import com.example.util.StockAdjustmentMath
import org.junit.Assert.assertEquals
import org.junit.Test

class StockAdjustmentMathTest {
    private val now = 1_800_000_000_000L
    private val futureExpiry = now + 30L * 24 * 60 * 60 * 1000

    @Test
    fun sumsAllSaleableActiveBatchesInsteadOfUsingCachedProductAggregate() {
        val batches = listOf(
            batch("A", 5),
            batch("B", 5),
            batch("ZERO", 0),
            batch("DEPLETED", 8, BatchStatus.DEPLETED),
            batch("QUARANTINED", 9, BatchStatus.QUARANTINED),
            batch("DAMAGED", 7, BatchStatus.DAMAGED),
            batch("EXPIRED", 6, expiry = now - 1)
        )
        assertEquals(10, StockAdjustmentMath.saleableBatchQuantity(batches, now))
    }

    @Test
    fun unchangedStaleAggregateIsTreatedAsMetadataSaveAndRepairedFromBatches() {
        assertEquals(
            10,
            StockAdjustmentMath.effectiveRequestedQuantity(
                requestedStockQuantity = 0,
                cachedAggregateQuantity = 0,
                hasBatchHistory = true,
                saleableBatchQuantity = 10
            )
        )
    }

    @Test
    fun genuinelyChangedRequestedQuantityRemainsAnExplicitAdjustment() {
        assertEquals(
            12,
            StockAdjustmentMath.effectiveRequestedQuantity(
                requestedStockQuantity = 12,
                cachedAggregateQuantity = 0,
                hasBatchHistory = true,
                saleableBatchQuantity = 10
            )
        )
    }

    @Test
    fun returnsZeroWhenThereAreNoSaleableActiveBatches() {
        assertEquals(0, StockAdjustmentMath.saleableBatchQuantity(listOf(batch("OLD", 4, expiry = now - 1)), now))
    }

    private fun batch(
        number: String,
        quantity: Int,
        status: String = BatchStatus.ACTIVE,
        expiry: Long = futureExpiry
    ) = InventoryBatch(
        inventoryItemId = 1,
        batchNumber = number,
        stockQuantity = quantity,
        expiryDate = expiry,
        status = status,
        branchId = "branch-a"
    )
}
