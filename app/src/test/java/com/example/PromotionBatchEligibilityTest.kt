package com.example

import com.example.data.BatchStatus
import com.example.data.InventoryBatch
import com.example.data.InventoryItem
import com.example.data.isEligiblePromotionInventoryItem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromotionBatchEligibilityTest {
    private val now = 1_800_000_000_000L
    private val item = InventoryItem(
        id = 42,
        name = "Paracetamol 500mg",
        dosage = "500mg",
        stockQuantity = 0,
        minRequiredStock = 5,
        category = "OTC",
        globalId = "item-global-42",
        branchId = "branch-a",
    )
    private val validBatch = InventoryBatch(
        id = 100,
        inventoryItemId = 42,
        inventoryItemGlobalId = "item-global-42",
        batchNumber = "BATCH-1",
        stockQuantity = 2,
        expiryDate = now + 86_400_000,
        status = BatchStatus.ACTIVE,
        branchId = "branch-a",
    )

    @Test
    fun acceptsActivePositiveUnexpiredBatchWithStableParentIdentity() {
        assertTrue(isEligiblePromotionInventoryItem(item, listOf(validBatch), "branch-a", now))
    }

    @Test
    fun rejectsWrongBranchAndMismatchedStableParentIdentity() {
        assertFalse(isEligiblePromotionInventoryItem(item, listOf(validBatch.copy(branchId = "branch-b")), "branch-a", now))
        assertFalse(isEligiblePromotionInventoryItem(item, listOf(validBatch.copy(inventoryItemGlobalId = "another-item")), "branch-a", now))
    }

    @Test
    fun permitsNumericFallbackOnlyForLegacyBatchWithoutStableParentIdentity() {
        assertTrue(isEligiblePromotionInventoryItem(item, listOf(validBatch.copy(inventoryItemGlobalId = "")), "branch-a", now))
        assertFalse(isEligiblePromotionInventoryItem(item, listOf(validBatch.copy(inventoryItemGlobalId = "", inventoryItemId = 99)), "branch-a", now))
        assertFalse(isEligiblePromotionInventoryItem(item.copy(id = 0), listOf(validBatch.copy(inventoryItemGlobalId = "")), "branch-a", now))
    }

    @Test
    fun rejectsInactiveEmptyExpiredOrInvalidExpiryBatches() {
        assertFalse(isEligiblePromotionInventoryItem(item, listOf(validBatch.copy(status = "QUARANTINED")), "branch-a", now))
        assertFalse(isEligiblePromotionInventoryItem(item, listOf(validBatch.copy(stockQuantity = 0)), "branch-a", now))
        assertFalse(isEligiblePromotionInventoryItem(item, listOf(validBatch.copy(stockQuantity = -1)), "branch-a", now))
        assertFalse(isEligiblePromotionInventoryItem(item, listOf(validBatch.copy(expiryDate = now)), "branch-a", now))
        assertFalse(isEligiblePromotionInventoryItem(item, listOf(validBatch.copy(expiryDate = Long.MAX_VALUE)), "branch-a", now))
    }

    @Test
    fun requiresStableParentAndBranchIdentity() {
        assertFalse(isEligiblePromotionInventoryItem(item.copy(globalId = " "), listOf(validBatch), "branch-a", now))
        assertFalse(isEligiblePromotionInventoryItem(item, listOf(validBatch), "", now))
        assertFalse(isEligiblePromotionInventoryItem(item.copy(branchId = "branch-b"), listOf(validBatch), "branch-a", now))
    }
}
