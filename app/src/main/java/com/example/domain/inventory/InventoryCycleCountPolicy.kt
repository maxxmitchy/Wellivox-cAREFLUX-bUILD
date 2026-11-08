package com.example.domain.inventory

/**
 * Determines when an inventory item becomes due for its first/next physical cycle count.
 * A physical reconciliation timestamp always wins. For never-counted legacy/new items,
 * the first supplier batch receipt is the baseline; lastUpdated is the safe fallback.
 */
object InventoryCycleCountPolicy {
    fun baselineAt(
        lastReconciledAt: Long,
        firstBatchReceivedAt: Long,
        lastUpdated: Long
    ): Long = when {
        lastReconciledAt > 0L -> lastReconciledAt
        firstBatchReceivedAt > 0L -> firstBatchReceivedAt
        else -> lastUpdated
    }

    fun isDue(
        lastReconciledAt: Long,
        firstBatchReceivedAt: Long,
        lastUpdated: Long,
        cutoff: Long
    ): Boolean = baselineAt(lastReconciledAt, firstBatchReceivedAt, lastUpdated) < cutoff
}
