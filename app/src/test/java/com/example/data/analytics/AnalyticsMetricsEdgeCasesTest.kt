package com.example.data.analytics

import org.junit.Assert.assertEquals
import org.junit.Test

class AnalyticsMetricsEdgeCasesTest {

    @Test
    fun `period end boundary is excluded from revenue comparison`() {
        val result = compareRevenue(
            sales = listOf(
                AnalyticsSale(timestamp = 100L, amount = 25.0),
                AnalyticsSale(timestamp = 200L, amount = 50.0),
                AnalyticsSale(timestamp = 300L, amount = 75.0)
            ),
            currentPeriod = AnalyticsPeriod(200L, 300L),
            previousPeriod = AnalyticsPeriod(100L, 200L)
        )

        assertEquals(50.0, result.currentRevenue, 0.001)
        assertEquals(25.0, result.previousRevenue, 0.001)
        assertEquals(1, result.currentTransactions)
        assertEquals(1, result.previousTransactions)
    }

    @Test
    fun `refill due boundary is inclusive at asOf`() {
        assertEquals(
            2,
            countRefillsDue(
                refillDates = listOf(999L, 1_000L, 1_001L),
                asOf = 1_000L
            )
        )
    }

    @Test
    fun `negative inventory is treated as stockout rather than low stock`() {
        val result = inventoryHealth(
            stockQuantities = listOf(-1, 0, 1),
            minimumThresholds = listOf(5, 5, 5)
        )

        assertEquals(2, result.stockoutCount)
        assertEquals(1, result.lowStockCount)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `inventory health rejects misaligned snapshots`() {
        inventoryHealth(
            stockQuantities = listOf(1, 2),
            minimumThresholds = listOf(1)
        )
    }
}
