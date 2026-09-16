package com.example.data.analytics

/**
 * Immutable sales event used by the analytics layer. Keeping this model independent
 * of Room/UI models makes the metric calculations deterministic and unit-testable.
 */
data class AnalyticsSale(
    val timestamp: Long,
    val amount: Double
)

data class AnalyticsPeriod(
    val startInclusive: Long,
    val endExclusive: Long
) {
    fun contains(timestamp: Long): Boolean =
        timestamp >= startInclusive && timestamp < endExclusive
}

data class RevenueComparison(
    val currentRevenue: Double,
    val previousRevenue: Double,
    val currentTransactions: Int,
    val previousTransactions: Int
) {
    val revenueChangePercent: Double? = percentageChange(previousRevenue, currentRevenue)
    val transactionChangePercent: Double? = percentageChange(
        previousTransactions.toDouble(),
        currentTransactions.toDouble()
    )
}

data class InventoryHealth(
    val stockoutCount: Int,
    val lowStockCount: Int
)

/**
 * Calculates revenue and transaction counts for two adjacent periods.
 * No synthetic growth values are generated: if the comparison period is zero,
 * the percentage change is null rather than misleadingly reported as 0%.
 */
fun compareRevenue(
    sales: List<AnalyticsSale>,
    currentPeriod: AnalyticsPeriod,
    previousPeriod: AnalyticsPeriod
): RevenueComparison {
    val current = sales.filter { currentPeriod.contains(it.timestamp) }
    val previous = sales.filter { previousPeriod.contains(it.timestamp) }

    return RevenueComparison(
        currentRevenue = current.sumOf { it.amount },
        previousRevenue = previous.sumOf { it.amount },
        currentTransactions = current.size,
        previousTransactions = previous.size
    )
}

/**
 * Percentage change from previous to current.
 * Returns null when the previous value is zero because no finite percentage
 * change exists in that case.
 */
fun percentageChange(previous: Double, current: Double): Double? {
    if (previous == 0.0) return null
    return ((current - previous) / previous) * 100.0
}

fun inventoryHealth(
    stockQuantities: List<Int>,
    minimumThresholds: List<Int>
): InventoryHealth {
    require(stockQuantities.size == minimumThresholds.size) {
        "stockQuantities and minimumThresholds must have the same size"
    }

    var stockouts = 0
    var lowStock = 0

    stockQuantities.indices.forEach { index ->
        val quantity = stockQuantities[index]
        val threshold = minimumThresholds[index]

        when {
            quantity <= 0 -> stockouts++
            quantity <= threshold -> lowStock++
        }
    }

    return InventoryHealth(
        stockoutCount = stockouts,
        lowStockCount = lowStock
    )
}

/**
 * Counts refill dates that are due on or before [asOf]. Future refill dates are
 * not treated as active/completed refills; they are simply not due yet.
 */
fun countRefillsDue(
    refillDates: List<Long>,
    asOf: Long
): Int = refillDates.count { it <= asOf }
