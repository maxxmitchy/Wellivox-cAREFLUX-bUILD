package com.careflux.backend.professional

/**
 * Atomic inventory/fulfillment boundary for pharmacy referrals.
 *
 * The professional workflow owns referral state, but it must never claim a
 * referral is fulfilled until the authoritative inventory/fulfillment system
 * confirms the operation. Implementations MUST make referralId idempotent.
 */
interface ProfessionalReferralFulfillmentExecutor {
    fun fulfill(referral: Referral): ProfessionalReferralFulfillmentResult
}

data class ProfessionalReferralFulfillmentResult(
    val fulfillmentId: String
)

class FailClosedProfessionalReferralFulfillmentExecutor : ProfessionalReferralFulfillmentExecutor {
    override fun fulfill(referral: Referral): ProfessionalReferralFulfillmentResult {
        throw IllegalStateException(
            "Pharmacy fulfillment authority is not configured; referral ${referral.referralId} cannot be marked fulfilled."
        )
    }
}

/**
 * Deterministic in-memory implementation used by backend tests.
 * Production implementations must delegate to the authoritative inventory
 * transaction boundary and preserve referralId idempotency.
 */
class InMemoryProfessionalReferralFulfillmentExecutor : ProfessionalReferralFulfillmentExecutor {
    private val fulfilled = java.util.concurrent.ConcurrentHashMap<String, ProfessionalReferralFulfillmentResult>()

    override fun fulfill(referral: Referral): ProfessionalReferralFulfillmentResult =
        fulfilled.computeIfAbsent(referral.referralId) {
            ProfessionalReferralFulfillmentResult(
                fulfillmentId = "FULFILL_" + referral.referralId
            )
        }
}
