package com.example.util

object InventoryNotificationPolicy {
    fun shouldCountForReconciliation(
        aggregateStockQuantity: Int,
        activeBatchQuantity: Int
    ): Boolean = aggregateStockQuantity > 0 || activeBatchQuantity > 0

    fun shouldRecommendRestock(
        stockQuantity: Int,
        minRequiredStock: Int,
        hasBatchHistory: Boolean = false,
        isLowStock: Boolean = false,
        hasBatchRecords: Boolean = hasBatchHistory,
        saleableBatchQuantity: Int = if (hasBatchRecords) 0 else stockQuantity,
        hasDepletedBatchHistory: Boolean = hasBatchHistory
    ): Boolean {
        val aggregateQuantity = stockQuantity.coerceAtLeast(0)
        val saleableQuantity = if (hasBatchRecords) {
            saleableBatchQuantity.coerceAtLeast(0)
        } else {
            aggregateQuantity
        }
        val belowThreshold = saleableQuantity <= minRequiredStock ||
            (isLowStock && !hasBatchRecords)
        val hasRestockEvidence = saleableQuantity > 0 ||
            hasDepletedBatchHistory ||
            (!hasBatchRecords && aggregateQuantity > 0)
        return belowThreshold && hasRestockEvidence
    }
}
