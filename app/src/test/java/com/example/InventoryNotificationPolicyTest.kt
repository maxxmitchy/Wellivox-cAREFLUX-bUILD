package com.example

import com.example.data.BatchStatus
import com.example.data.InventoryBatch
import com.example.data.InventoryItem
import com.example.util.InventoryExpiryNotificationPolicy
import com.example.util.InventoryNotificationPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InventoryNotificationPolicyTest {
    @Test
    fun zeroStockCatalogueMembershipWithoutBatchHistoryIsNotAReorderOrCountPrompt() {
        assertFalse(InventoryNotificationPolicy.shouldCountForReconciliation(0, 0))
        assertFalse(InventoryNotificationPolicy.shouldRecommendRestock(0, 5, false))
    }

    @Test
    fun positiveStockBelowThresholdCanBeCountedAndRecommendedForRestock() {
        assertTrue(InventoryNotificationPolicy.shouldCountForReconciliation(3, 0))
        assertTrue(InventoryNotificationPolicy.shouldRecommendRestock(3, 5, false))
    }

    @Test
    fun depletedBatchHistoryCanTriggerRestockButNotPhysicalCount() {
        assertFalse(InventoryNotificationPolicy.shouldCountForReconciliation(0, 0))
        assertTrue(
            InventoryNotificationPolicy.shouldRecommendRestock(
                stockQuantity = 0,
                minRequiredStock = 5,
                hasBatchRecords = true,
                hasDepletedBatchHistory = true
            )
        )
    }

    @Test
    fun saleableBatchStockIsAuthoritativeWhenAggregateStockIsStale() {
        assertTrue(InventoryNotificationPolicy.shouldCountForReconciliation(0, 4))
        assertTrue(
            InventoryNotificationPolicy.shouldRecommendRestock(
                stockQuantity = 0,
                minRequiredStock = 5,
                hasBatchRecords = true,
                saleableBatchQuantity = 4
            )
        )
        assertFalse(
            InventoryNotificationPolicy.shouldRecommendRestock(
                stockQuantity = 20,
                minRequiredStock = 5,
                hasBatchRecords = true,
                saleableBatchQuantity = 0
            )
        )
    }

    @Test
    fun unsaleableHistoryAloneDoesNotMakeZeroStockEligibleForRestock() {
        assertFalse(
            InventoryNotificationPolicy.shouldRecommendRestock(
                stockQuantity = 0,
                minRequiredStock = 5,
                hasBatchRecords = true,
                saleableBatchQuantity = 0,
                hasDepletedBatchHistory = false,
                isLowStock = true
            )
        )
    }

    @Test
    fun explicitLowStockFlagIsOnlyFallbackWhenThereIsNoBatchLedger() {
        assertTrue(InventoryNotificationPolicy.shouldRecommendRestock(6, 5, isLowStock = true))
        assertFalse(InventoryNotificationPolicy.shouldRecommendRestock(0, 5, isLowStock = true))
    }

    @Test
    fun expiryCandidatesUseBatchExpiryQuantityStatusAndBranch() {
        val now = 1_800_000_000_000L
        val item = InventoryItem(
            id = 1,
            globalId = "item-global",
            name = "Metformin",
            dosage = "500mg",
            stockQuantity = 100,
            minRequiredStock = 10,
            category = "Diabetes",
            expiryDate = 0L,
            batchNumber = "CATALOGUE-BATCH",
            branchId = "branch-a"
        )
        val expiring = InventoryBatch(
            inventoryItemId = 1,
            inventoryItemGlobalId = "item-global",
            batchNumber = "LOT-EXPIRING",
            stockQuantity = 7,
            expiryDate = now + 10_000L,
            status = BatchStatus.ACTIVE,
            branchId = "branch-a"
        )
        val candidates = InventoryExpiryNotificationPolicy.selectCandidates(
            inventory = listOf(item),
            batches = listOf(
                expiring,
                expiring.copy(batchNumber = "LOT-EMPTY", stockQuantity = 0),
                expiring.copy(batchNumber = "LOT-QUARANTINE", status = BatchStatus.QUARANTINED),
                expiring.copy(batchNumber = "LOT-DAMAGED", status = BatchStatus.DAMAGED),
                expiring.copy(branchId = "branch-b"),
                expiring.copy(batchNumber = "LOT-NO-DATE", expiryDate = 0L),
                expiring.copy(
                    batchNumber = "LOT-EXPIRED-STATUS-FUTURE-DATE",
                    status = BatchStatus.EXPIRED,
                    expiryDate = now + 30_000L
                )
            ),
            branchId = "branch-a",
            nowMs = now,
            horizonMs = 90L * 24 * 60 * 60 * 1000
        )

        assertEquals(1, candidates.size)
        assertEquals("LOT-EXPIRING", candidates.single().batch.batchNumber)
        assertEquals(7, candidates.single().batch.stockQuantity)
        assertEquals("Metformin", candidates.single().item.name)
    }

    @Test
    fun expiryCandidatesUseBatchDateEvenWhenCatalogueDateIsDifferent() {
        val now = 1_800_000_000_000L
        val item = InventoryItem(
            id = 2,
            globalId = "item-2",
            name = "Amlodipine",
            dosage = "5mg",
            stockQuantity = 0,
            minRequiredStock = 5,
            category = "Cardiovascular",
            expiryDate = now + 80L * 24 * 60 * 60 * 1000,
            branchId = "branch-a"
        )
        val late = InventoryBatch(
            inventoryItemId = 2,
            inventoryItemGlobalId = "item-2",
            batchNumber = "LATE",
            stockQuantity = 3,
            expiryDate = now + 60L * 24 * 60 * 60 * 1000,
            status = BatchStatus.ACTIVE,
            branchId = "branch-a"
        )
        val soon = late.copy(
            batchNumber = "SOON",
            expiryDate = now + 5L * 24 * 60 * 60 * 1000
        )

        val selected = InventoryExpiryNotificationPolicy.selectCandidates(
            inventory = listOf(item),
            batches = listOf(late, soon),
            branchId = "branch-a",
            nowMs = now,
            horizonMs = 90L * 24 * 60 * 60 * 1000
        )

        assertEquals(listOf("SOON", "LATE"), selected.map { it.batch.batchNumber })
    }

    @Test
    fun expiredBatchWithPositiveQuantityRemainsAnExpiryException() {
        val now = 1_800_000_000_000L
        val item = InventoryItem(
            id = 3,
            globalId = "item-3",
            name = "Losartan",
            dosage = "50mg",
            stockQuantity = 0,
            minRequiredStock = 5,
            category = "Cardiovascular",
            expiryDate = 0L,
            branchId = "branch-a"
        )
        val expired = InventoryBatch(
            inventoryItemId = 3,
            inventoryItemGlobalId = "item-3",
            batchNumber = "EXPIRED-LOT",
            stockQuantity = 2,
            expiryDate = now - 1000L,
            status = BatchStatus.EXPIRED,
            branchId = "branch-a"
        )

        val selected = InventoryExpiryNotificationPolicy.selectCandidates(
            inventory = listOf(item),
            batches = listOf(expired),
            branchId = "branch-a",
            nowMs = now,
            horizonMs = 90L * 24 * 60 * 60 * 1000
        )

        assertEquals(1, selected.size)
        assertEquals("EXPIRED-LOT", selected.single().batch.batchNumber)
        assertEquals(2, selected.single().batch.stockQuantity)
    }
}
