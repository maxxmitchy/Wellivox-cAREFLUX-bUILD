package com.example.util

import com.example.data.BatchStatus
import com.example.data.InventoryBatch
import com.example.data.InventoryExpiryRules

/**
 * Calculates the physical stock baseline used by product-level stock corrections.
 * The cached InventoryItem aggregate is not authoritative when batch history exists.
 */
object StockAdjustmentMath {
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
