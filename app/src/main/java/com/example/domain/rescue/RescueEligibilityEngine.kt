package com.example.domain.rescue

import com.example.data.InventoryItem
import com.example.data.RescueListing

/**
 * Deterministic eligibility rules for entering the Rescue Marketplace.
 *
 * The engine deliberately avoids inventing a "near-expiry" threshold. That is
 * a Careflux commercial/operational policy decision and can be supplied through
 * RescueEligibilityPolicy.
 */
object RescueEligibilityEngine {

    data class Policy(
        val minimumRemainingDays: Long = 1L
    )

    enum class IneligibilityReason {
        INVALID_PRODUCT,
        NO_QUANTITY,
        MISSING_EXPIRY,
        ALREADY_EXPIRED,
        INSUFFICIENT_REMAINING_DAYS,
        LISTING_WINDOW_EXPIRED,
        INVALID_RESCUE_DURATION,
        NOT_AVAILABLE
    }

    data class Result(
        val eligible: Boolean,
        val reason: IneligibilityReason? = null,
        val remainingDays: Long? = null
    )

    fun evaluate(
        listing: RescueListing,
        now: Long = System.currentTimeMillis(),
        policy: Policy = Policy()
    ): Result {
        if (listing.productName.isBlank()) {
            return Result(false, IneligibilityReason.INVALID_PRODUCT)
        }
        if (listing.quantity <= 0) {
            return Result(false, IneligibilityReason.NO_QUANTITY)
        }
        if (listing.expiryDate <= 0L) {
            return Result(false, IneligibilityReason.MISSING_EXPIRY)
        }
        if (listing.status != "Available") {
            return Result(false, IneligibilityReason.NOT_AVAILABLE)
        }
        if (listing.rescueDurationDays <= 0) {
            return Result(false, IneligibilityReason.INVALID_RESCUE_DURATION)
        }

        val remainingMillis = listing.expiryDate - now
        if (remainingMillis <= 0L) {
            return Result(false, IneligibilityReason.ALREADY_EXPIRED, 0L)
        }

        val remainingDays = remainingMillis / MILLIS_PER_DAY
        if (now - listing.listedAt >= listing.rescueDurationDays * MILLIS_PER_DAY) {
            return Result(false, IneligibilityReason.LISTING_WINDOW_EXPIRED, remainingDays)
        }

        if (remainingDays < policy.minimumRemainingDays) {
            return Result(false, IneligibilityReason.ALREADY_EXPIRED, remainingDays)
        }

        return Result(true, remainingDays = remainingDays)
    }

    fun evaluateInventory(
        item: InventoryItem,
        now: Long = System.currentTimeMillis(),
        policy: Policy = Policy()
    ): Result {
        if (item.name.isBlank()) return Result(false, IneligibilityReason.INVALID_PRODUCT)
        if (item.stockQuantity <= 0) return Result(false, IneligibilityReason.NO_QUANTITY)
        if (item.expiryDate <= 0L) return Result(false, IneligibilityReason.MISSING_EXPIRY)
        val remainingMillis = item.expiryDate - now
        if (remainingMillis <= 0L) return Result(false, IneligibilityReason.ALREADY_EXPIRED, 0L)
        val remainingDays = remainingMillis / MILLIS_PER_DAY
        if (remainingDays < policy.minimumRemainingDays) {
            return Result(false, IneligibilityReason.INSUFFICIENT_REMAINING_DAYS, remainingDays)
        }
        return Result(true, remainingDays = remainingDays)
    }

    private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L
}
