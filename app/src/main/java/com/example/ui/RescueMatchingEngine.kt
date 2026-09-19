package com.example.ui

import com.example.data.MedicationSale
import com.example.data.RescueListing
import com.example.domain.rescue.RescueMatchingEngine as DomainRescueMatchingEngine

/**
 * Presentation compatibility facade.
 *
 * Rescue matching belongs to the domain layer. This facade keeps existing
 * Composable/test call sites stable while the migration happens incrementally.
 */
object RescueMatchingEngine {

    enum class RoutingTier {
        IMMEDIATE,
        REGIONAL,
        OPEN_POOL
    }

    data class MatchResult(
        val score: Int,
        val tier: RoutingTier,
        val reasons: List<DomainRescueMatchingEngine.MatchReason>,
        val historicalUnitsSold: Int
    )

    fun evaluate(
        listing: RescueListing,
        currentLga: String,
        currentState: String,
        medicationSales: List<MedicationSale>
    ): MatchResult {
        val result = DomainRescueMatchingEngine.evaluate(
            listing,
            currentLga,
            currentState,
            medicationSales
        )

        return MatchResult(
            score = result.score,
            tier = when (result.tier) {
                DomainRescueMatchingEngine.RoutingTier.IMMEDIATE -> RoutingTier.IMMEDIATE
                DomainRescueMatchingEngine.RoutingTier.REGIONAL -> RoutingTier.REGIONAL
                DomainRescueMatchingEngine.RoutingTier.OPEN_POOL -> RoutingTier.OPEN_POOL
            },
            reasons = result.reasons,
            historicalUnitsSold = result.historicalUnitsSold
        )
    }

    fun isVisible(
        listing: RescueListing,
        currentLga: String,
        currentState: String,
        medicationSales: List<MedicationSale>,
        simulatedTimelineHour: Int
    ): Boolean =
        DomainRescueMatchingEngine.isVisible(
            listing,
            currentLga,
            currentState,
            medicationSales,
            simulatedTimelineHour
        )
}
