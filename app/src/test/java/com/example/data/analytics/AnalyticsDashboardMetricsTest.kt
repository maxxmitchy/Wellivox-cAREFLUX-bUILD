package com.example.data.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnalyticsDashboardMetricsTest {

    @Test
    fun `dashboard metrics use real adjacent period comparison`() {
        val metrics = buildAnalyticsDashboardMetrics(
            sales = listOf(
                AnalyticsSale(timestamp = 10L, amount = 100.0),
                AnalyticsSale(timestamp = 20L, amount = 50.0),
                AnalyticsSale(timestamp = 110L, amount = 300.0),
                AnalyticsSale(timestamp = 120L, amount = 100.0)
            ),
            customers = listOf(
                AnalyticsCustomer(addedAt = 110L),
                AnalyticsCustomer(addedAt = 120L),
                AnalyticsCustomer(addedAt = 20L)
            ),
            refillDates = listOf(50L, 100L, 120L),
            inventory = listOf(
                AnalyticsInventorySnapshot(stockQuantity = 0, minimumRequiredStock = 5),
                AnalyticsInventorySnapshot(stockQuantity = 2, minimumRequiredStock = 5),
                AnalyticsInventorySnapshot(stockQuantity = 10, minimumRequiredStock = 5)
            ),
            interventionDates = listOf(110L, 130L, 90L),
            currentPeriod = AnalyticsPeriod(startInclusive = 100L, endExclusive = 200L),
            previousPeriod = AnalyticsPeriod(startInclusive = 0L, endExclusive = 100L),
            asOf = 120L
        )

        assertEquals(400.0, metrics.currentRevenue, 0.001)
        assertEquals(150.0, metrics.previousRevenue, 0.001)
        assertEquals(166.6666667, metrics.revenueChangePercent!!, 0.0001)
        assertEquals(2, metrics.currentTransactions)
        assertEquals(2, metrics.previousTransactions)
        assertEquals(0.0, metrics.transactionChangePercent!!, 0.001)
        assertEquals(2, metrics.newCustomers)
        assertEquals(3, metrics.refillsDue)
        assertEquals(1, metrics.stockoutCount)
        assertEquals(1, metrics.lowStockCount)
        assertEquals(2, metrics.recentInterventions)
    }

    @Test
    fun `dashboard metrics do not invent growth when previous revenue is zero`() {
        val metrics = buildAnalyticsDashboardMetrics(
            sales = listOf(AnalyticsSale(timestamp = 150L, amount = 250.0)),
            customers = emptyList(),
            refillDates = emptyList(),
            inventory = emptyList(),
            interventionDates = emptyList(),
            currentPeriod = AnalyticsPeriod(startInclusive = 100L, endExclusive = 200L),
            previousPeriod = AnalyticsPeriod(startInclusive = 0L, endExclusive = 100L),
            asOf = 150L
        )

        assertEquals(250.0, metrics.currentRevenue, 0.001)
        assertEquals(0.0, metrics.previousRevenue, 0.001)
        assertNull(metrics.revenueChangePercent)
    }

    @Test
    fun `dashboard metrics count only current-period customers and interventions`() {
        val metrics = buildAnalyticsDashboardMetrics(
            sales = emptyList(),
            customers = listOf(
                AnalyticsCustomer(addedAt = 99L),
                AnalyticsCustomer(addedAt = 100L),
                AnalyticsCustomer(addedAt = 199L),
                AnalyticsCustomer(addedAt = 200L)
            ),
            refillDates = emptyList(),
            inventory = emptyList(),
            interventionDates = listOf(99L, 100L, 199L, 200L),
            currentPeriod = AnalyticsPeriod(startInclusive = 100L, endExclusive = 200L),
            previousPeriod = AnalyticsPeriod(startInclusive = 0L, endExclusive = 100L),
            asOf = 150L
        )

        assertEquals(2, metrics.newCustomers)
        assertEquals(2, metrics.recentInterventions)
    }
}
