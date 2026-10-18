package com.example

import com.example.util.InventoryNotificationPolicy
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
    fun depletedProductWithBatchHistoryCanTriggerRestockButNotPhysicalCount() {
        assertFalse(InventoryNotificationPolicy.shouldCountForReconciliation(0, 0))
        assertTrue(InventoryNotificationPolicy.shouldRecommendRestock(0, 5, true))
    }

    @Test
    fun activeBatchStockCountsEvenWhenAggregateIsStaleAtZero() {
        assertTrue(InventoryNotificationPolicy.shouldCountForReconciliation(0, 4))
    }

    @Test
    fun explicitLowStockFlagIsPreservedForPreviouslyStockedItems() {
        assertTrue(InventoryNotificationPolicy.shouldRecommendRestock(6, 5, true, isLowStock = true))
        assertFalse(InventoryNotificationPolicy.shouldRecommendRestock(0, 5, false, isLowStock = true))
    }
}
