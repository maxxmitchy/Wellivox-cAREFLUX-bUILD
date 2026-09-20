package com.example.data.analytics

import org.junit.Assert.assertEquals
import org.junit.Test

class AnalyticsEngagementMetricsTest {

    @Test
    fun engagementHealth_counts_only_durable_lifecycle_states() {
        val metrics = engagementHealth(
            listOf(
                AnalyticsEngagementSnapshot("IDENTIFIED", "NONE"),
                AnalyticsEngagementSnapshot("CONTACTED", "NONE"),
                AnalyticsEngagementSnapshot("DELIVERED", "NONE"),
                AnalyticsEngagementSnapshot("RESOLVED", "REFILL_COMPLETED"),
                AnalyticsEngagementSnapshot("RESOLVED", "MEDICATION_COLLECTED"),
                AnalyticsEngagementSnapshot("RESPONDED", "CUSTOMER_RESPONDED"),
                AnalyticsEngagementSnapshot("DELIVERY_FAILED", "NONE"),
                AnalyticsEngagementSnapshot("DISMISSED", "OPPORTUNITY_DISMISSED")
            )
        )

        assertEquals(2, metrics.activeCount)
        assertEquals(1, metrics.deliveredCount)
        assertEquals(2, metrics.resolvedCount)
        assertEquals(1, metrics.responseCount)
        assertEquals(1, metrics.completedRefillCount)
        assertEquals(1, metrics.deliveryFailureCount)
    }

    @Test
    fun engagementHealth_handles_empty_branch_projection() {
        val metrics = engagementHealth(emptyList())

        assertEquals(0, metrics.activeCount)
        assertEquals(0, metrics.deliveredCount)
        assertEquals(0, metrics.resolvedCount)
        assertEquals(0, metrics.responseCount)
        assertEquals(0, metrics.completedRefillCount)
        assertEquals(0, metrics.deliveryFailureCount)
    }
}
