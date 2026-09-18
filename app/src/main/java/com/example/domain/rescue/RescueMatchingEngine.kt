package com.example.domain.rescue

import com.example.data.MedicationSale
import com.example.data.RescueListing

/**
 * Deterministic, explainable Rescue Marketplace matching.
 *
 * v1 intentionally preserves Careflux's existing routing score while exposing
 * the reasons behind a match. New commercial/routing signals can be introduced
 * as explicit product rules rather than hidden UI heuristics.
 */
object RescueMatchingEngine {

    enum class RoutingTier {
        IMMEDIATE,
        REGIONAL,
        OPEN_POOL
    }

    enum class MatchReason {
        SAME_LGA,
        SAME_STATE,
        LOCAL_PRODUCT_DEMAND
    }

    data class MatchResult(
        val score: Int,
        val tier: RoutingTier,
        val reasons: List<MatchReason>,
        val historicalUnitsSold: Int
    )

    fun evaluate(
        listing: RescueListing,
        currentLga: String,
        currentState: String,
        medicationSales: List<MedicationSale>
    ): MatchResult {
        var score = 0
        val reasons = mutableListOf<MatchReason>()

        val sameLga = listing.ownerLga.isBlank() ||
            listing.ownerLga.equals(currentLga, ignoreCase = true)
        val sameState = listing.ownerState.isBlank() ||
            listing.ownerState.equals(currentState, ignoreCase = true)

        if (sameLga) {
            score += 40
            reasons += MatchReason.SAME_LGA
        } else if (sameState) {
            score += 15
            reasons += MatchReason.SAME_STATE
        }

        val salesQty = medicationSales
            .asSequence()
            .filter { it.productName.equals(listing.productName, ignoreCase = true) }
            .sumOf { it.quantitySold }

        if (salesQty > 0) {
            score += 30
            reasons += MatchReason.LOCAL_PRODUCT_DEMAND
        }

        val tier = when {
            score >= 60 -> RoutingTier.IMMEDIATE
            score >= 35 -> RoutingTier.REGIONAL
            else -> RoutingTier.OPEN_POOL
        }

        return MatchResult(
            score = score,
            tier = tier,
            reasons = reasons,
            historicalUnitsSold = salesQty
        )
    }

    fun isVisible(
        listing: RescueListing,
        currentLga: String,
        currentState: String,
        medicationSales: List<MedicationSale>,
        simulatedTimelineHour: Int
    ): Boolean {
        return when (evaluate(listing, currentLga, currentState, medicationSales).tier) {
            RoutingTier.IMMEDIATE -> true
            RoutingTier.REGIONAL -> simulatedTimelineHour >= 24
            RoutingTier.OPEN_POOL -> simulatedTimelineHour >= 48
        }
    }
}
