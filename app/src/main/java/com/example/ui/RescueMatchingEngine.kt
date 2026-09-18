package com.example.ui

import com.example.data.MedicationSale
import com.example.data.RescueListing

/**
 * Pure matching/routing rules for Rescue Marketplace.
 *
 * Keeping this outside the Composable makes the UI responsible for presentation
 * rather than business decisions, while preserving the existing scoring model.
 */
object RescueMatchingEngine {

    enum class RoutingTier {
        IMMEDIATE,
        REGIONAL,
        OPEN_POOL
    }

    data class MatchResult(
        val score: Int,
        val tier: RoutingTier
    )

    fun evaluate(
        listing: RescueListing,
        currentLga: String,
        currentState: String,
        medicationSales: List<MedicationSale>
    ): MatchResult {
        var score = 0

        if (listing.ownerLga.isBlank() || listing.ownerLga.equals(currentLga, ignoreCase = true)) {
            score += 40
        } else if (listing.ownerState.isBlank() || listing.ownerState.equals(currentState, ignoreCase = true)) {
            score += 15
        }

        val salesQty = medicationSales
            .asSequence()
            .filter { it.productName.equals(listing.productName, ignoreCase = true) }
            .sumOf { it.quantitySold }

        if (salesQty > 0) {
            score += 30
        }

        val tier = when {
            score >= 60 -> RoutingTier.IMMEDIATE
            score >= 35 -> RoutingTier.REGIONAL
            else -> RoutingTier.OPEN_POOL
        }

        return MatchResult(score = score, tier = tier)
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
