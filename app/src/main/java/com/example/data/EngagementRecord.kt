package com.example.data

import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "engagement_records",
    indices = [
        Index(value = ["globalId"], unique = true),
        Index(value = ["clientTransactionId"], unique = true),
        Index(value = ["branchId"]),
        Index(value = ["customerId"]),
        Index(value = ["opportunityId"]),
        Index(value = ["occurrenceKey"]),
        Index(value = ["updatedAt"])
    ]
)
data class EngagementRecord(
    @androidx.room.PrimaryKey(autoGenerate = true) val id: Int = 0,
    val globalId: String,
    val clientTransactionId: String,
    val opportunityId: String,
    val opportunityType: String,
    val title: String,
    val triggerReason: String,
    val recommendedAction: String,
    val customerId: Int,
    val customerName: String,
    val branchId: String,
    val originatingUserUid: String,
    val status: String = "IDENTIFIED",
    val outcome: String = "NONE",
    val communicationDraftId: Int? = null,
    val communicationDraftKey: String? = null,
    val outboundSmsLogId: Int? = null,
    val scheduledFor: Long? = null,
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val lastEventAt: Long = createdAt,
    val updatedAt: Long = createdAt,
    val version: Long = 1L,
    /** Stable identity for one trigger occurrence; changes when the underlying opportunity cycle changes. */
    val occurrenceKey: String = opportunityId
)

private val terminalEngagementStatuses = setOf("RESOLVED", "DISMISSED", "EXPIRED")

/**
 * Durable closed-loop lifecycle contract. UI affordances are not sufficient protection because
 * communication callbacks and offline replay can arrive after the original action.
 */
fun isValidEngagementTransition(from: String, to: String): Boolean {
    if (from == to) return true
    if (from in terminalEngagementStatuses) return false
    return when (from) {
        "IDENTIFIED" -> to in setOf("STAGED", "DISMISSED", "EXPIRED")
        "STAGED" -> to in setOf("AWAITING_APPROVAL", "APPROVED", "QUEUED", "CONTACTED", "RESPONDED", "RESOLVED", "RESCHEDULED", "DISMISSED", "EXPIRED")
        "AWAITING_APPROVAL" -> to in setOf("APPROVED", "DISMISSED", "EXPIRED")
        "APPROVED" -> to in setOf("QUEUED", "CONTACTED", "DISMISSED", "EXPIRED")
        "QUEUED" -> to in setOf("CONTACTED", "DELIVERY_FAILED", "DISMISSED", "EXPIRED")
        "CONTACTED" -> to in setOf("DELIVERED", "DELIVERY_FAILED", "RESPONDED", "RESOLVED", "RESCHEDULED", "DISMISSED", "EXPIRED")
        "DELIVERED" -> to in setOf("RESPONDED", "RESOLVED", "RESCHEDULED", "DISMISSED", "EXPIRED")
        "DELIVERY_FAILED" -> to in setOf("QUEUED", "CONTACTED", "DELIVERED", "RESCHEDULED", "DISMISSED", "EXPIRED")
        "RESPONDED" -> to in setOf("RESOLVED", "RESCHEDULED", "DISMISSED", "EXPIRED")
        "RESCHEDULED" -> to in setOf("STAGED", "CONTACTED", "RESPONDED", "RESOLVED", "DISMISSED", "EXPIRED")
        else -> false
    }
}

fun isValidEngagementOutcome(status: String, outcome: String): Boolean {
    return when (status) {
        "RESPONDED" -> outcome in setOf("CUSTOMER_RESPONDED", "CUSTOMER_VISITED", "REFILL_DECLINED")
        "RESOLVED" -> outcome in setOf("REFILL_COMPLETED", "MEDICATION_COLLECTED", "STOCK_RESOLVED")
        "RESCHEDULED" -> outcome == "RESCHEDULED"
        "DISMISSED" -> outcome == "OPPORTUNITY_DISMISSED"
        else -> outcome == "NONE"
    }
}
