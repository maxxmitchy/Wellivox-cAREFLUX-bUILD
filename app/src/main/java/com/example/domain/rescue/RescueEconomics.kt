package com.example.domain.rescue

/**
 * Contract for Rescue Marketplace economics.
 *
 * The current application behaviour must not be reinterpreted here until
 * Careflux explicitly chooses whether the rescuer share is based on revenue,
 * gross margin, or another settlement basis.
 */
interface RescueEconomics {
    fun calculateRescuerShare(
        saleRevenue: Double,
        acquisitionCost: Double,
        configuredSharePercentage: Double
    ): Double
}

/**
 * Explicitly preserves the current application's revenue-based calculation.
 * This is an adapter, not a statement that revenue is the final Careflux rule.
 */
object RevenueBasedRescueEconomics : RescueEconomics {
    override fun calculateRescuerShare(
        saleRevenue: Double,
        acquisitionCost: Double,
        configuredSharePercentage: Double
    ): Double {
        if (saleRevenue <= 0.0 || configuredSharePercentage <= 0.0) return 0.0
        return saleRevenue * (configuredSharePercentage / 100.0)
    }
}
