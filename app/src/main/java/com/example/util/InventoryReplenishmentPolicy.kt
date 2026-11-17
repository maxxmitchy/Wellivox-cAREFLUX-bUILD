package com.example.util

/**
 * Branch-level replenishment intent. AUTO preserves the legacy evidence-based
 * behaviour; explicit choices override that inference.
 */
object InventoryReplenishmentPolicy {
    const val AUTO = "AUTO"
    const val ACTIVE = "ACTIVE"
    const val REVIEW = "REVIEW"
    const val DO_NOT_RESTOCK = "DO_NOT_RESTOCK"
    const val SEASONAL = "SEASONAL"

    enum class Decision {
        RESTOCK_ELIGIBLE,
        NEEDS_DECISION,
        EXCLUDED,
        NOT_DUE
    }

    fun decide(
        intent: String = AUTO,
        stockQuantity: Int,
        minRequiredStock: Int,
        hasStockHistory: Boolean,
        hasBatchRecords: Boolean,
        saleableBatchQuantity: Int,
        hasDepletedBatchHistory: Boolean,
        seasonalManuallyActivated: Boolean = false
    ): Decision {
        val normalizedIntent = intent.trim().uppercase()
        if (minRequiredStock <= 0) return Decision.NOT_DUE
        if (normalizedIntent !in setOf(AUTO, ACTIVE, REVIEW, DO_NOT_RESTOCK, SEASONAL)) {
            return Decision.NEEDS_DECISION
        }
        if (normalizedIntent == DO_NOT_RESTOCK) return Decision.EXCLUDED
        if (normalizedIntent == SEASONAL && !seasonalManuallyActivated) return Decision.EXCLUDED

        val explicitlyActive = normalizedIntent == ACTIVE ||
            (normalizedIntent == SEASONAL && seasonalManuallyActivated)
        val isBelowThreshold = if (hasBatchRecords) {
            saleableBatchQuantity.coerceAtLeast(0) <= minRequiredStock
        } else {
            stockQuantity.coerceAtLeast(0) <= minRequiredStock
        }
        if (!isBelowThreshold) return Decision.NOT_DUE

        if (explicitlyActive) return Decision.RESTOCK_ELIGIBLE
        if (normalizedIntent == REVIEW) return Decision.NEEDS_DECISION

        // AUTO: previously stocked/sold products retain the existing evidence rule.
        if (hasStockHistory) {
            val shouldRecommend = shouldRecommendRestockCompat(
                stockQuantity = stockQuantity,
                minRequiredStock = minRequiredStock,
                hasBatchRecords = hasBatchRecords,
                saleableBatchQuantity = saleableBatchQuantity,
                hasDepletedBatchHistory = hasDepletedBatchHistory
            )
            return if (shouldRecommend) Decision.RESTOCK_ELIGIBLE else Decision.NOT_DUE
        }

        // A never-stocked catalogue entry is not an automatic purchase suggestion.
        return Decision.NEEDS_DECISION
    }

    private fun shouldRecommendRestockCompat(
        stockQuantity: Int,
        minRequiredStock: Int,
        hasBatchRecords: Boolean,
        saleableBatchQuantity: Int,
        hasDepletedBatchHistory: Boolean
    ): Boolean = InventoryNotificationPolicy.shouldRecommendRestock(
        stockQuantity = stockQuantity,
        minRequiredStock = minRequiredStock,
        hasBatchRecords = hasBatchRecords,
        saleableBatchQuantity = saleableBatchQuantity,
        hasDepletedBatchHistory = hasDepletedBatchHistory
    )
}
