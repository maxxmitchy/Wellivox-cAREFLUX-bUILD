package com.example.data.analytics

import org.junit.Assert.assertEquals
import org.junit.Test

class AnalyticsPeriodsTest {
    @Test
    fun adjacentRollingPeriods_areEqualLengthAndAdjacent() {
        val asOf = 1_000_000L
        val duration = 30L

        val (current, previous) = adjacentRollingPeriods(asOf, duration)

        assertEquals(970L, current.startInclusive)
        assertEquals(1_000_000L, current.endExclusive)
        assertEquals(940L, previous.startInclusive)
        assertEquals(970L, previous.endExclusive)
    }

    @Test(expected = IllegalArgumentException::class)
    fun adjacentRollingPeriods_rejectsZeroDuration() {
        adjacentRollingPeriods(asOf = 1_000L, durationMillis = 0L)
    }
}
