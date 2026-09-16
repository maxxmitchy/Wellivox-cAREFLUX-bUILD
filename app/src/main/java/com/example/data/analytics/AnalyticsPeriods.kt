package com.example.data.analytics

/**
 * Builds two adjacent, equal-length rolling periods ending at [asOf].
 *
 * The returned periods are half-open: [startInclusive, endExclusive).
 * This is intentionally explicit so callers cannot label rolling periods as
 * calendar months by accident.
 */
fun adjacentRollingPeriods(
    asOf: Long,
    durationMillis: Long
): Pair<AnalyticsPeriod, AnalyticsPeriod> {
    require(durationMillis > 0) { "durationMillis must be greater than zero" }

    val current = AnalyticsPeriod(
        startInclusive = asOf - durationMillis,
        endExclusive = asOf
    )
    val previous = AnalyticsPeriod(
        startInclusive = asOf - (durationMillis * 2),
        endExclusive = asOf - durationMillis
    )

    return current to previous
}
