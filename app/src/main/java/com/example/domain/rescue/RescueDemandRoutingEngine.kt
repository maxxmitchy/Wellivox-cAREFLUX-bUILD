package com.example.domain.rescue

import com.example.data.MedicationSale
import com.example.data.RescueListing

/**
 * Careflux Rescue demand and routing engine v1.
 *
 * This engine is intentionally deterministic and explainable. It does not
 * manufacture distance, capacity, trust, or logistics data that the current
 * data model does not provide.
 */
object RescueDemandRoutingEngine {

    data class Policy(
        val recentDemandDays: Long = 90L,
        val highDemandUnits: Int = 10,
        val mediumDemandUnits: Int = 3,
        val expiryUrgentDays: Long = 7L,
        val expirySoonDays: Long = 14L
    )

    data class PharmacyNode(
        val id: String,
        val name: String,
        val lga: String = "",
        val state: String = ""
    )

    enum class RoutingTier {
        SAME_LGA,
        SAME_STATE,
        NETWORK
    }

    enum class Signal {
        SAME_LGA,
        SAME_STATE,
        RECENT_PRODUCT_DEMAND,
        HIGH_PRODUCT_DEMAND,
        EXPIRY_URGENT,
        EXPIRY_SOON,
        RECOVERY_PRICE
    }

    data class Candidate(
        val node: PharmacyNode,
        val score: Int,
        val tier: RoutingTier,
        val historicalUnitsSold: Int,
        val recentUnitsSold: Int,
        val daysToExpiry: Long,
        val signals: List<Signal>
    )

    fun rankCandidates(
        listing: RescueListing,
        currentLga: String,
        currentState: String,
        nodes: List<PharmacyNode>,
        medicationSales: List<MedicationSale>,
        now: Long = System.currentTimeMillis(),
        policy: Policy = Policy()
    ): List<Candidate> {
        if (listing.productName.isBlank() || listing.quantity <= 0) return emptyList()

        return nodes
            .asSequence()
            .filter { it.id.isNotBlank() }
            .filterNot { it.id == listing.ownerDeviceId }
            .map { node ->
                evaluateCandidate(
                    listing = listing,
                    currentLga = currentLga,
                    currentState = currentState,
                    node = node,
                    medicationSales = medicationSales,
                    now = now,
                    policy = policy
                )
            }
            .sortedWith(
                compareByDescending<Candidate> { it.score }
                    .thenBy { it.daysToExpiry }
                    .thenBy { it.node.name.lowercase() }
            )
            .toList()
    }

    fun evaluateCandidate(
        listing: RescueListing,
        currentLga: String,
        currentState: String,
        node: PharmacyNode,
        medicationSales: List<MedicationSale>,
        now: Long = System.currentTimeMillis(),
        policy: Policy = Policy()
    ): Candidate {
        val daysToExpiry = if (listing.expiryDate > 0L) {
            ((listing.expiryDate - now).coerceAtLeast(0L)) / MILLIS_PER_DAY
        } else {
            Long.MAX_VALUE
        }

        val normalizedProduct = listing.productName.trim()
        val cutoff = now - policy.recentDemandDays * MILLIS_PER_DAY

        val relevantSales = medicationSales.asSequence()
            .filter { it.productName.trim().equals(normalizedProduct, ignoreCase = true) }
            .toList()

        val recentSales = relevantSales.filter { it.dateSold >= cutoff }
        val historicalUnits = relevantSales.sumOf { it.quantitySold }
        val recentUnits = recentSales.sumOf { it.quantitySold }

        val localRecentDemand = recentSales
            .filter { sale ->
                val sameLga = node.lga.isNotBlank() &&
                    sale.patientLga.equals(node.lga, ignoreCase = true)
                val sameState = node.state.isNotBlank() &&
                    sale.patientState.equals(node.state, ignoreCase = true)
                sameLga || sameState
            }
            .sumOf { it.quantitySold }

        var score = 0
        val signals = mutableListOf<Signal>()

        val sameLga = node.lga.isNotBlank() &&
            node.lga.equals(listing.ownerLga.ifBlank { currentLga }, ignoreCase = true)
        val sameState = node.state.isNotBlank() &&
            node.state.equals(listing.ownerState.ifBlank { currentState }, ignoreCase = true)

        when {
            sameLga -> {
                score += 40
                signals += Signal.SAME_LGA
            }
            sameState -> {
                score += 15
                signals += Signal.SAME_STATE
            }
            else -> Unit
        }

        if (recentUnits > 0) {
            score += 20
            signals += Signal.RECENT_PRODUCT_DEMAND
        }

        if (localRecentDemand >= policy.highDemandUnits) {
            score += 20
            signals += Signal.HIGH_PRODUCT_DEMAND
        } else if (localRecentDemand >= policy.mediumDemandUnits) {
            score += 10
            signals += Signal.RECENT_PRODUCT_DEMAND
        }

        when {
            daysToExpiry <= policy.expiryUrgentDays -> {
                score += 20
                signals += Signal.EXPIRY_URGENT
            }
            daysToExpiry <= policy.expirySoonDays -> {
                score += 10
                signals += Signal.EXPIRY_SOON
            }
        }

        if (listing.sellingPrice > 0.0) {
            score += 5
            signals += Signal.RECOVERY_PRICE
        }

        val tier = when {
            sameLga -> RoutingTier.SAME_LGA
            sameState -> RoutingTier.SAME_STATE
            else -> RoutingTier.NETWORK
        }

        return Candidate(
            node = node,
            score = score,
            tier = tier,
            historicalUnitsSold = historicalUnits,
            recentUnitsSold = localRecentDemand,
            daysToExpiry = daysToExpiry,
            signals = signals.distinct()
        )
    }

    fun explain(candidate: Candidate): List<String> = buildList {
        candidate.signals.forEach { signal ->
            when (signal) {
                Signal.SAME_LGA -> add("Same LGA")
                Signal.SAME_STATE -> add("Same state")
                Signal.RECENT_PRODUCT_DEMAND -> add(
                    if (candidate.recentUnitsSold > 0)
                        "${candidate.recentUnitsSold} units sold recently"
                    else "Recent demand for this product"
                )
                Signal.HIGH_PRODUCT_DEMAND -> add("${candidate.recentUnitsSold} units sold locally recently")
                Signal.EXPIRY_URGENT -> add("${candidate.daysToExpiry} days to expiry")
                Signal.EXPIRY_SOON -> add("${candidate.daysToExpiry} days to expiry")
                Signal.RECOVERY_PRICE -> add("Recovery price available")
            }
        }
    }

    private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L
}
