package com.example.domain.rescue

import com.example.domain.rescue.RescueLifecycle.*

/**
 * Canonical lifecycle for a Rescue Marketplace offer.
 *
 * UI labels can be different, but persistence and domain logic should converge
 * on these states over time.
 */
enum class RescueLifecycle {
    INVENTORY,
    EXPIRY_RISK,
    ELIGIBLE,
    LISTED,
    MATCHED,
    ACCEPTED,
    IN_HANDOFF,
    IN_CUSTODY,
    RESCUED_STOCK,
    RESOLD,
    SALE_RECORDED,
    VALUE_RECOVERED,
    SETTLED,
    EXPIRED,
    RETRACTED,
    REJECTED,
    CANCELLED,
    TRANSFER_FAILED
}

object RescueLifecycleRules {

    private val transitions: Map<RescueLifecycle, Set<RescueLifecycle>> = mapOf(
        RescueLifecycle.INVENTORY to setOf(RescueLifecycle.EXPIRY_RISK, RescueLifecycle.ELIGIBLE),
        RescueLifecycle.EXPIRY_RISK to setOf(RescueLifecycle.ELIGIBLE, RescueLifecycle.CANCELLED, RescueLifecycle.EXPIRED),
        RescueLifecycle.ELIGIBLE to setOf(RescueLifecycle.LISTED, RescueLifecycle.CANCELLED, RescueLifecycle.EXPIRED),
        RescueLifecycle.LISTED to setOf(RescueLifecycle.MATCHED, RescueLifecycle.RETRACTED, RescueLifecycle.EXPIRED),
        RescueLifecycle.MATCHED to setOf(RescueLifecycle.ACCEPTED, RescueLifecycle.LISTED, RescueLifecycle.EXPIRED),
        RescueLifecycle.ACCEPTED to setOf(RescueLifecycle.IN_HANDOFF, RescueLifecycle.IN_CUSTODY, RescueLifecycle.TRANSFER_FAILED, RescueLifecycle.CANCELLED),
        RescueLifecycle.IN_HANDOFF to setOf(RescueLifecycle.IN_CUSTODY, RescueLifecycle.TRANSFER_FAILED, RescueLifecycle.CANCELLED),
        RescueLifecycle.IN_CUSTODY to setOf(RescueLifecycle.RESCUED_STOCK, RescueLifecycle.TRANSFER_FAILED),
        RescueLifecycle.RESCUED_STOCK to setOf(RescueLifecycle.RESOLD, RescueLifecycle.EXPIRED),
        RescueLifecycle.RESOLD to setOf(RescueLifecycle.SALE_RECORDED),
        RescueLifecycle.SALE_RECORDED to setOf(RescueLifecycle.VALUE_RECOVERED),
        RescueLifecycle.VALUE_RECOVERED to setOf(RescueLifecycle.SETTLED),
        RescueLifecycle.SETTLED to emptySet(),
        RescueLifecycle.EXPIRED to emptySet(),
        RescueLifecycle.RETRACTED to emptySet(),
        RescueLifecycle.REJECTED to emptySet(),
        RescueLifecycle.CANCELLED to emptySet(),
        RescueLifecycle.TRANSFER_FAILED to setOf(RescueLifecycle.ACCEPTED, RescueLifecycle.CANCELLED)
    )

    fun canTransition(from: RescueLifecycle, to: RescueLifecycle): Boolean =
        to in (transitions[from] ?: emptySet())

    /**
     * Maps persisted Rescue status strings to the canonical lifecycle.
     * Unknown values are rejected instead of being silently treated as a valid state.
     */
    fun fromPersistedStatus(status: String): RescueLifecycle? =
        when (status.trim().lowercase()) {
            "available" -> LISTED
            "matched" -> MATCHED
            "accepted" -> ACCEPTED
            "in handoff" -> IN_HANDOFF
            "in custody" -> IN_CUSTODY
            "rescued stock" -> RESCUED_STOCK
            "sold" -> RESOLD
            "sale recorded" -> SALE_RECORDED
            "value recovered" -> VALUE_RECOVERED
            "settled" -> SETTLED
            "expired" -> EXPIRED
            "retracted" -> RETRACTED
            "rejected" -> REJECTED
            "cancelled", "canceled" -> CANCELLED
            "transfer failed" -> TRANSFER_FAILED
            else -> null
        }

    fun requireValidTransition(fromPersisted: String, toPersisted: String): Boolean {
        val from = fromPersistedStatus(fromPersisted) ?: return false
        val to = fromPersistedStatus(toPersisted) ?: return false
        return canTransition(from, to)
    }

    fun toPersistedStatus(lifecycle: RescueLifecycle): String =
        when (lifecycle) {
            LISTED -> "Available"
            MATCHED -> "Matched"
            ACCEPTED -> "Accepted"
            IN_HANDOFF -> "In handoff"
            IN_CUSTODY -> "In custody"
            RESCUED_STOCK -> "Rescued stock"
            RESOLD -> "Sold"
            SALE_RECORDED -> "Sale recorded"
            VALUE_RECOVERED -> "Value recovered"
            SETTLED -> "Settled"
            EXPIRED -> "Expired"
            RETRACTED -> "Retracted"
            REJECTED -> "Rejected"
            CANCELLED -> "Cancelled"
            TRANSFER_FAILED -> "Transfer failed"
            INVENTORY -> "Inventory"
            EXPIRY_RISK -> "Expiry risk"
            ELIGIBLE -> "Eligible"
        }
}
