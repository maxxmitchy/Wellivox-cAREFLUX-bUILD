package com.example.data.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnalyticsMetricsTest {

    @Test
    fun `revenue comparison uses adjacent periods and real transaction data`() {
        val day = 86_400_000L
        val sales = listOf(
            AnalyticsSale(timestamp = 2 * day, amount = 100.0),
            AnalyticsSale(timestamp = 3 * day, amount = 50.0),
            AnalyticsSale(timestamp = 5 * day, amount = 200.0)
        )

        val result = compareRevenue(
            sales = sales,
            currentPeriod = AnalyticsPeriod(4 * day, 6 * day),
            previousPeriod = AnalyticsPeriod(2 * day, 4 * day)
        )

        assertEquals(200.0, result.currentRevenue, 0.001)
        assertEquals(150.0, result.previousRevenue, 0.001)
        assertEquals(1, result.currentTransactions)
        assertEquals(2, result.previousTransactions)
        assertEquals(33.333333, result.revenueChangePercent!!, 0.001)
        assertEquals(-50.0, result.transactionChangePercent!!, 0.001)
    }

    @Test
    fun `percentage change is undefined when previous value is zero`() {
        assertNull(percentageChange(previous = 0.0, current = 100.0))
    }

    @Test
    fun `zero inventory is stockout while positive threshold inventory is low stock`() {
        val result = inventoryHealth(
            stockQuantities = listOf(0, 2, 10, 11),
            minimumThresholds = listOf(5, 5, 10, 10)
        )

        assertEquals(1, result.stockoutCount)
        assertEquals(2, result.lowStockCount)
    }

    @Test
    fun `refills due counts only dates at or before as of time`() {
        val asOf = 1_000L
        val result = countRefillsDue(
            refillDates = listOf(500L, 1_000L, 1_001L, 2_000L),
            asOf = asOf
        )

        assertEquals(2, result)
    }
}
