package com.example.data.analytics

data class AnalyticsEngagementSnapshot(
    val status: String,
    val outcome: String = "NONE"
)

data class AnalyticsEngagementHealth(
    val activeCount: Int,
    val deliveredCount: Int,
    val resolvedCount: Int,
    val responseCount: Int,
    val completedRefillCount: Int,
    val deliveryFailureCount: Int
)

fun engagementHealth(snapshots: List<AnalyticsEngagementSnapshot>): AnalyticsEngagementHealth {
    var active = 0
    var delivered = 0
    var resolved = 0
    var response = 0
    var completedRefill = 0
    var deliveryFailure = 0

    val activeStatuses = setOf("IDENTIFIED", "STAGED", "AWAITING_APPROVAL", "APPROVED", "QUEUED", "CONTACTED")

    for (s in snapshots) {
        val statusUpper = s.status.uppercase()
        val outcomeUpper = s.outcome.uppercase()

        if (statusUpper in activeStatuses) {
            active++
        } else if (statusUpper == "DELIVERED") {
            delivered++
        } else if (statusUpper == "RESOLVED") {
            resolved++
        } else if (statusUpper == "RESPONDED") {
            response++
        } else if (statusUpper == "DELIVERY_FAILED") {
            deliveryFailure++
        }

        if (outcomeUpper == "REFILL_COMPLETED") {
            completedRefill++
        }
    }

    return AnalyticsEngagementHealth(
        activeCount = active,
        deliveredCount = delivered,
        resolvedCount = resolved,
        responseCount = response,
        completedRefillCount = completedRefill,
        deliveryFailureCount = deliveryFailure
    )
}
