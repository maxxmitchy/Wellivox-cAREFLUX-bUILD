package com.example.domain.rescue

import com.example.data.InventoryItem
import com.example.data.RescueListing

/**
 * Pure validation for client-side Rescue commands.
 *
 * This is a UX/integrity guard, not an authorization boundary. The authoritative
 * backend/repository must enforce ownership, branch access, quantity and status
 * checks again before writing or accepting a rescue transaction.
 */
object RescueSecurityValidator {

    data class Policy(
        val maxListingDays: Int = 90,
        val maxCommissionPercentage: Double = 100.0,
        val maxPricePerUnit: Double = 1_000_000_000.0
    )

    enum class Failure {
        UNAUTHENTICATED_ACTOR,
        INVALID_OWNER,
        INVALID_PRODUCT,
        INVALID_BATCH,
        INVALID_QUANTITY,
        QUANTITY_EXCEEDS_INVENTORY,
        INVALID_PRICE,
        INVALID_COMMISSION,
        INVALID_DURATION,
        EXPIRY_BEFORE_LISTING_END,
        INVALID_STATUS,
        CANNOT_ACCEPT_OWN_LISTING
    }

    data class Result(
        val valid: Boolean,
        val failure: Failure? = null
    )

    fun validateCreate(
        inventory: InventoryItem,
        actorUid: String,
        ownerDeviceId: String,
        quantity: Int,
        price: Double,
        commissionPercentage: Double,
        durationDays: Int,
        now: Long = System.currentTimeMillis(),
        policy: Policy = Policy()
    ): Result {
        if (actorUid.isBlank()) return Result(false, Failure.UNAUTHENTICATED_ACTOR)
        if (ownerDeviceId.isBlank()) return Result(false, Failure.INVALID_OWNER)
        if (inventory.name.isBlank()) return Result(false, Failure.INVALID_PRODUCT)
        if (inventory.batchNumber.isBlank()) return Result(false, Failure.INVALID_BATCH)
        if (quantity <= 0) return Result(false, Failure.INVALID_QUANTITY)
        if (quantity > inventory.stockQuantity) return Result(false, Failure.QUANTITY_EXCEEDS_INVENTORY)
        if (!price.isFinite() || price <= 0.0 || price > policy.maxPricePerUnit) {
            return Result(false, Failure.INVALID_PRICE)
        }
        if (!commissionPercentage.isFinite() ||
            commissionPercentage < 0.0 ||
            commissionPercentage > policy.maxCommissionPercentage
        ) {
            return Result(false, Failure.INVALID_COMMISSION)
        }
        if (durationDays <= 0 || durationDays > policy.maxListingDays) {
            return Result(false, Failure.INVALID_DURATION)
        }
        if (inventory.expiryDate <= now) return Result(false, Failure.EXPIRY_BEFORE_LISTING_END)

        val listingEnd = now + durationDays * MILLIS_PER_DAY
        if (listingEnd >= inventory.expiryDate) {
            return Result(false, Failure.EXPIRY_BEFORE_LISTING_END)
        }

        return Result(true)
    }

    fun validateAccept(
        listing: RescueListing,
        actorUid: String,
        actorDeviceId: String,
        now: Long = System.currentTimeMillis()
    ): Result {
        if (actorUid.isBlank()) return Result(false, Failure.UNAUTHENTICATED_ACTOR)
        if (actorDeviceId.isBlank()) return Result(false, Failure.INVALID_OWNER)
        if (listing.productName.isBlank()) return Result(false, Failure.INVALID_PRODUCT)
        if (listing.quantity <= 0) return Result(false, Failure.INVALID_QUANTITY)
        if (listing.status != "Available") return Result(false, Failure.INVALID_STATUS)
        if (listing.ownerDeviceId == actorDeviceId) {
            return Result(false, Failure.CANNOT_ACCEPT_OWN_LISTING)
        }
        if (listing.expiryDate <= now) return Result(false, Failure.EXPIRY_BEFORE_LISTING_END)
        return Result(true)
    }

    private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L
}
