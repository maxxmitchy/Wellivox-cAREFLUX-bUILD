package com.example.util

import com.example.data.BatchStatus
import com.example.data.InventoryBatch
import com.example.data.InventoryExpiryRules

/**
 * Calculates the physical stock baseline used by product-level stock corrections.
 * The cached InventoryItem aggregate is not authoritative when batch history exists.
 */
object StockAdjustmentMath {
    /**
     * If the editor submits the unchanged cached aggregate, treat it as a metadata-only
     * save and repair the aggregate from physical batches rather than applying a false
     * stock reduction. A genuinely changed quantity remains an explicit adjustment.
     */
    fun effectiveRequestedQuantity(
        requestedStockQuantity: Int,
        cachedAggregateQuantity: Int,
        hasBatchHistory: Boolean,
        saleableBatchQuantity: Int
    ): Int = if (hasBatchHistory && requestedStockQuantity == cachedAggregateQuantity) {
        saleableBatchQuantity
    } else {
        requestedStockQuantity
    }

    fun saleableBatchQuantity(batches: List<InventoryBatch>, now: Long): Int {
        val total = batches.asSequence()
            .filter {
                it.status == BatchStatus.ACTIVE &&
                    InventoryExpiryRules.isSaleable(it.expiryDate, now)
            }
            .sumOf { batch ->
                require(batch.stockQuantity >= 0) {
                    "Batch with identity ${batch.globalId.ifBlank { batch.id.toString() }} has negative stock"
                }
                batch.stockQuantity.toLong()
            }

        require(total <= Int.MAX_VALUE.toLong()) {
            "Saleable batch quantity exceeds the supported inventory quantity range"
        }
        return total.toInt()
    }
}
