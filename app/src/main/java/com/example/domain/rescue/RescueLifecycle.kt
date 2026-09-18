package com.example.domain.rescue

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
}
