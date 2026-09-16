package com.example.data.analytics

/**
 * Small immutable projections used by the Analytics dashboard.
 *
 * The UI should render these values as facts. In particular, no synthetic
 * growth values, MRR labels, or adherence claims belong in this projection.
 */
data class AnalyticsCustomer(
    val addedAt: Long
)

data class AnalyticsInventorySnapshot(
    val stockQuantity: Int,
    val minimumRequiredStock: Int
)

data class AnalyticsDashboardMetrics(
    val currentRevenue: Double,
    val previousRevenue: Double,
    val revenueChangePercent: Double?,
    val currentTransactions: Int,
    val previousTransactions: Int,
    val transactionChangePercent: Double?,
    val newCustomers: Int,
    val refillsDue: Int,
    val stockoutCount: Int,
    val lowStockCount: Int,
    val recentInterventions: Int
)

/**
 * Builds the dashboard metrics for adjacent periods of equal duration.
 *
 * [currentPeriod] and [previousPeriod] should be adjacent and represent the
 * same duration (for example, two consecutive calendar months or two
 * consecutive 30-day windows). The function does not invent a comparison
 * when the previous period has no revenue.
 */
fun buildAnalyticsDashboardMetrics(
    sales: List<AnalyticsSale>,
    customers: List<AnalyticsCustomer>,
    refillDates: List<Long>,
    inventory: List<AnalyticsInventorySnapshot>,
    interventionDates: List<Long>,
    currentPeriod: AnalyticsPeriod,
    previousPeriod: AnalyticsPeriod,
    asOf: Long
): AnalyticsDashboardMetrics {
    val revenue = compareRevenue(sales, currentPeriod, previousPeriod)
    val inventoryHealth = inventoryHealth(
        stockQuantities = inventory.map { it.stockQuantity },
        minimumThresholds = inventory.map { it.minimumRequiredStock }
    )

    return AnalyticsDashboardMetrics(
        currentRevenue = revenue.currentRevenue,
        previousRevenue = revenue.previousRevenue,
        revenueChangePercent = revenue.revenueChangePercent,
        currentTransactions = revenue.currentTransactions,
        previousTransactions = revenue.previousTransactions,
        transactionChangePercent = revenue.transactionChangePercent,
        newCustomers = customers.count { currentPeriod.contains(it.addedAt) },
        refillsDue = countRefillsDue(refillDates, asOf),
        stockoutCount = inventoryHealth.stockoutCount,
        lowStockCount = inventoryHealth.lowStockCount,
        recentInterventions = interventionDates.count { currentPeriod.contains(it) }
    )
}
