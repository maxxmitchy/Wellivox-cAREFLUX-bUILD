package com.example.util

/**
 * Cadence policy for branch-level selling-price confirmation.
 *
 * This is deliberately separate from stock availability and notification delivery:
 * a stock mutation must not reset the price-review clock.
 */
object InventoryPriceReviewPolicy {
    const val DEFAULT_REVIEW_INTERVAL_DAYS = 90L
    const val MIN_REVIEW_INTERVAL_DAYS = 30L
    const val MAX_REVIEW_INTERVAL_DAYS = 365L

    const val DEFAULT_REVIEW_INTERVAL_MILLIS =
        DEFAULT_REVIEW_INTERVAL_DAYS * 24L * 60L * 60L * 1000L

    fun intervalMillis(reviewIntervalDays: Long = DEFAULT_REVIEW_INTERVAL_DAYS): Long {
        val safeDays = reviewIntervalDays.coerceIn(
            MIN_REVIEW_INTERVAL_DAYS,
            MAX_REVIEW_INTERVAL_DAYS
        )
        return safeDays * 24L * 60L * 60L * 1000L
    }

    /**
     * A never-reviewed item is due immediately. A confirmed price remains current
     * until its review interval elapses. Invalid/future timestamps fail closed as
     * not due, avoiding repeated task creation from a bad device clock.
     */
    fun isReviewDue(
        lastVerifiedAt: Long?,
        now: Long,
        reviewIntervalDays: Long = DEFAULT_REVIEW_INTERVAL_DAYS
    ): Boolean {
        if (lastVerifiedAt == null || lastVerifiedAt <= 0L) return true
        if (lastVerifiedAt > now) return false
        return now - lastVerifiedAt >= intervalMillis(reviewIntervalDays)
    }
}
