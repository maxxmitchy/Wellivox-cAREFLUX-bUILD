package com.example.util

import com.example.data.BatchStatus
import com.example.data.InventoryBatch
import com.example.data.InventoryItem

data class ExpiringInventoryBatch(val item: InventoryItem, val batch: InventoryBatch)

object InventoryExpiryNotificationPolicy {
    fun selectCandidates(
        inventory: List<InventoryItem>,
        batches: List<InventoryBatch>,
        branchId: String,
        nowMs: Long,
        horizonMs: Long
    ): List<ExpiringInventoryBatch> {
        if (branchId.isBlank() || horizonMs < 0L) return emptyList()
        val branchItems = inventory.filter { it.branchId == branchId }
        return batches.asSequence()
            .filter { batch ->
                batch.branchId == branchId &&
                    batch.stockQuantity > 0 &&
                    batch.expiryDate > 0L &&
                    batch.expiryDate <= nowMs + horizonMs &&
                    (batch.status == BatchStatus.ACTIVE ||
                        (batch.status == BatchStatus.EXPIRED && batch.expiryDate <= nowMs))
            }
            .mapNotNull { batch ->
                val item = branchItems.firstOrNull { candidate ->
                    (batch.inventoryItemGlobalId.isNotBlank() &&
                        batch.inventoryItemGlobalId == candidate.globalId) ||
                        (batch.inventoryItemGlobalId.isBlank() &&
                            batch.inventoryItemId == candidate.id &&
                            batch.branchId == candidate.branchId)
                } ?: return@mapNotNull null
                ExpiringInventoryBatch(item, batch)
            }
            .sortedBy { it.batch.expiryDate }
            .toList()
    }
}
