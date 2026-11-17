package com.example

import com.example.util.InventoryReplenishmentPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class InventoryReplenishmentPolicyTest {
    private fun decide(
        intent: String = InventoryReplenishmentPolicy.AUTO,
        stock: Int = 0,
        minimum: Int = 5,
        history: Boolean = false,
        batches: Boolean = false,
        saleable: Int = 0,
        depleted: Boolean = false,
        seasonalActivated: Boolean = false
    ) = InventoryReplenishmentPolicy.decide(
        intent = intent,
        stockQuantity = stock,
        minRequiredStock = minimum,
        hasStockHistory = history,
        hasBatchRecords = batches,
        saleableBatchQuantity = saleable,
        hasDepletedBatchHistory = depleted,
        seasonalManuallyActivated = seasonalActivated
    )

    @Test
    fun doNotRestockAlwaysExcludesEvenWithStockoutAndHistory() {
        assertEquals(
            InventoryReplenishmentPolicy.Decision.EXCLUDED,
            decide(intent = InventoryReplenishmentPolicy.DO_NOT_RESTOCK, history = true, depleted = true)
        )
    }

    @Test
    fun unknownIntentFailsClosedToStaffDecision() {
        assertEquals(
            InventoryReplenishmentPolicy.Decision.NEEDS_DECISION,
            decide(intent = "UNRECOGNIZED")
        )
    }

    @Test
    fun neverStockedCatalogueItemNeedsDecisionRatherThanAutomaticRestock() {
        assertEquals(
            InventoryReplenishmentPolicy.Decision.NEEDS_DECISION,
            decide()
        )
    }

    @Test
    fun previouslyStockedDepletedItemRemainsRestockEligible() {
        assertEquals(
            InventoryReplenishmentPolicy.Decision.RESTOCK_ELIGIBLE,
            decide(history = true, batches = true, depleted = true)
        )
    }

    @Test
    fun previousSalesHistoryMakesZeroStockAutoEligibleEvenWithoutBatchRows() {
        assertEquals(
            InventoryReplenishmentPolicy.Decision.RESTOCK_ELIGIBLE,
            decide(history = true, depleted = true)
        )
    }

    @Test
    fun explicitActiveIntentAllowsRestockWithoutPriorBatchHistory() {
        assertEquals(
            InventoryReplenishmentPolicy.Decision.RESTOCK_ELIGIBLE,
            decide(intent = InventoryReplenishmentPolicy.ACTIVE)
        )
    }

    @Test
    fun seasonalItemsStayExcludedUntilManuallyActivated() {
        assertEquals(
            InventoryReplenishmentPolicy.Decision.EXCLUDED,
            decide(intent = InventoryReplenishmentPolicy.SEASONAL)
        )
        assertEquals(
            InventoryReplenishmentPolicy.Decision.RESTOCK_ELIGIBLE,
            decide(intent = InventoryReplenishmentPolicy.SEASONAL, seasonalActivated = true)
        )
    }

    @Test
    fun zeroMinimumDoesNotGenerateReplenishmentWork() {
        assertEquals(
            InventoryReplenishmentPolicy.Decision.NOT_DUE,
            decide(stock = 0, minimum = 0, intent = InventoryReplenishmentPolicy.ACTIVE)
        )
    }

    @Test
    fun itemsAboveMinimumAreNotDue() {
        assertEquals(
            InventoryReplenishmentPolicy.Decision.NOT_DUE,
            decide(intent = InventoryReplenishmentPolicy.ACTIVE, stock = 8)
        )
    }

    @Test
    fun unsaleableBatchQuantitiesDoNotCountAsAvailableStock() {
        assertEquals(
            InventoryReplenishmentPolicy.Decision.NEEDS_DECISION,
            decide(history = false, batches = true, saleable = 0)
        )
    }
}
