package com.example.util

/**
 * Keeps operational prompts aligned with physical inventory state.
 * A zero-stock catalogue membership without batch history is not a shelf-count
 * task or an immediate replenishment event; once a product has been received,
 * a depleted balance can legitimately trigger a reorder recommendation.
 */
object InventoryNotificationPolicy {
    fun shouldCountForReconciliation(
        aggregateStockQuantity: Int,
        activeBatchQuantity: Int
    ): Boolean = aggregateStockQuantity > 0 || activeBatchQuantity > 0

    fun shouldRecommendRestock(
        stockQuantity: Int,
        minRequiredStock: Int,
        hasBatchHistory: Boolean,
        isLowStock: Boolean = false
    ): Boolean {
        val belowThreshold = isLowStock || stockQuantity <= minRequiredStock
        val hasBeenStockedOrHasStock = stockQuantity > 0 || hasBatchHistory
        return belowThreshold && hasBeenStockedOrHasStock
    }
}
