package com.example.data

/**
 * Local promotion-picker eligibility. The trusted consumer API repeats these
 * checks against Firestore and remains authoritative at submission time.
 *
 * Stable parent global identity wins. The Room numeric join is permitted only
 * for legacy batches whose parent global identity is blank.
 */
fun isEligiblePromotionInventoryItem(
    item: InventoryItem,
    batches: Iterable<InventoryBatch>,
    branchId: String,
    now: Long = System.currentTimeMillis(),
): Boolean {
    val selectedBranch = branchId.trim()
    val itemGlobalId = item.globalId.trim()
    if (selectedBranch.isEmpty() || itemGlobalId.isEmpty() || item.branchId.trim() != selectedBranch) {
        return false
    }

    return batches.any { batch ->
        if (batch.branchId.trim() != selectedBranch ||
            batch.status != BatchStatus.ACTIVE ||
            batch.stockQuantity <= 0 ||
            batch.expiryDate <= now ||
            batch.expiryDate > 9_007_199_254_740_991L
        ) {
            false
        } else {
            val batchParentGlobalId = batch.inventoryItemGlobalId.trim()
            if (batchParentGlobalId.isNotEmpty()) {
                batchParentGlobalId == itemGlobalId
            } else {
                item.id > 0 && batch.inventoryItemId == item.id
            }
        }
    }
}
