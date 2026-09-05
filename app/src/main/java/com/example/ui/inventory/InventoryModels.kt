package com.example.ui.inventory

import com.example.data.BatchStatus
import com.example.data.InventoryBatch
import com.example.data.InventoryItem

/**
 * Operational filters for quick stock triage at counter & shelf.
 */
enum class AttentionFilter(val label: String) {
    ALL("All Products"),
    LOW_STOCK("Low Stock"),
    OUT_OF_STOCK("Out of Stock"),
    EXPIRING("Expiring Soon"),
    EXPIRED("Expired"),
    NEEDS_REVIEW("Needs Review")
}

/**
 * Sort options for inventory listing.
 */
enum class InventorySortOrder(val label: String) {
    NAME_ASC("Name (A–Z)"),
    STOCK_ASC("Stock (Low to High)"),
    STOCK_DESC("Stock (High to Low)"),
    EXPIRY_SOONEST("Expiry (Soonest)"),
    RECENTLY_UPDATED("Recently Updated")
}

/**
 * Encapsulates operational status evaluation for an inventory item.
 */
data class ItemStockStatus(
    val label: String,
    val isOutOfStock: Boolean,
    val isLowStock: Boolean,
    val isExpired: Boolean,
    val isExpiringSoon: Boolean,
    val needsReview: Boolean,
    val nearestExpiryDate: Long?,
    val activeBatchCount: Int,
    val totalBatchQuantity: Int,
    val hasBatchDiscrepancy: Boolean,
    val hasExpiredBatch: Boolean = false,
    val hasExpiringBatch: Boolean = false
)

object InventoryEvaluation {

    const val NINETY_DAYS_MS = 90L * 24 * 60 * 60 * 1000L
    const val FOURTEEN_DAYS_MS = 14L * 24 * 60 * 60 * 1000L

    fun evaluateItem(
        item: InventoryItem,
        itemBatches: List<InventoryBatch>,
        now: Long = System.currentTimeMillis()
    ): ItemStockStatus {
        val activeBatches = itemBatches.filter { it.status == BatchStatus.ACTIVE }
        val activeBatchCount = activeBatches.size
        val totalBatchQuantity = activeBatches.sumOf { it.stockQuantity }
        val hasBatchDiscrepancy = activeBatches.isNotEmpty() && totalBatchQuantity != item.stockQuantity

        val isOutOfStock = item.stockQuantity <= 0
        // Domain rule: stockQuantity <= minRequiredStock
        val isLowStock = item.isLowStock && !isOutOfStock

        // Check expiries from active batches or item level
        val batchExpiries = activeBatches.map { it.expiryDate }.filter { it > 0 }
        val candidateExpiries = if (batchExpiries.isNotEmpty()) batchExpiries else if (item.expiryDate > 0) listOf(item.expiryDate) else emptyList()

        val allExpired = candidateExpiries.isNotEmpty() && candidateExpiries.all { it in 1 until now }
        val hasExpiredBatch = candidateExpiries.any { it in 1 until now }
        val isExpired = allExpired

        // Nearest valid future expiry if available, otherwise earliest expiry
        val validFutureExpiries = candidateExpiries.filter { it > now }
        val nearestExpiryDate = validFutureExpiries.minOrNull() ?: candidateExpiries.minOrNull()

        // Expiring soon check: all valid batches expiring soon vs some batches expiring soon
        val allExpiringSoon = !isExpired && candidateExpiries.isNotEmpty() && candidateExpiries.all { it in now..(now + NINETY_DAYS_MS) }
        val hasExpiringBatch = !isExpired && candidateExpiries.any { it in now..(now + NINETY_DAYS_MS) }
        val isExpiringSoon = allExpiringSoon

        val isOverdueReconciliation = item.lastReconciledAt < (now - FOURTEEN_DAYS_MS)
        val needsReview = isOverdueReconciliation || hasBatchDiscrepancy

        val label = when {
            isOutOfStock -> "Out of Stock"
            isExpired -> "Expired"
            hasExpiredBatch -> "Has Expired Batch"
            isLowStock -> "Low Stock"
            isExpiringSoon -> "Expiring Soon"
            hasExpiringBatch -> "Batch Expiring Soon"
            needsReview -> "Needs Review"
            else -> "In Stock"
        }

        return ItemStockStatus(
            label = label,
            isOutOfStock = isOutOfStock,
            isLowStock = isLowStock,
            isExpired = isExpired,
            isExpiringSoon = isExpiringSoon,
            needsReview = needsReview,
            nearestExpiryDate = nearestExpiryDate,
            activeBatchCount = activeBatchCount,
            totalBatchQuantity = totalBatchQuantity,
            hasBatchDiscrepancy = hasBatchDiscrepancy,
            hasExpiredBatch = hasExpiredBatch,
            hasExpiringBatch = hasExpiringBatch
        )
    }

    fun matchesAttentionFilter(
        status: ItemStockStatus,
        filter: AttentionFilter
    ): Boolean {
        return when (filter) {
            AttentionFilter.ALL -> true
            AttentionFilter.LOW_STOCK -> status.isLowStock
            AttentionFilter.OUT_OF_STOCK -> status.isOutOfStock
            AttentionFilter.EXPIRING -> status.isExpiringSoon || status.hasExpiringBatch
            AttentionFilter.EXPIRED -> status.isExpired || status.hasExpiredBatch
            AttentionFilter.NEEDS_REVIEW -> status.needsReview
        }
    }

    fun matchesQuery(
        item: InventoryItem,
        itemBatches: List<InventoryBatch>,
        query: String
    ): Boolean {
        if (query.isBlank()) return true
        val q = query.trim()
        val inItem = item.name.contains(q, ignoreCase = true) ||
                item.brand.contains(q, ignoreCase = true) ||
                item.dosage.contains(q, ignoreCase = true) ||
                item.category.contains(q, ignoreCase = true) ||
                item.batchNumber.contains(q, ignoreCase = true) ||
                item.supplier.contains(q, ignoreCase = true) ||
                item.unitForm.contains(q, ignoreCase = true)

        if (inItem) return true
        return itemBatches.any { it.batchNumber.contains(q, ignoreCase = true) || it.supplier.contains(q, ignoreCase = true) }
    }
}
