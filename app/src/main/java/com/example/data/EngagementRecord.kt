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
    /** Stable identity for one trigger occurrence; changes when the underlying opportunity cycle changes. */
    val occurrenceKey: String = opportunityId,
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
    val version: Long = 1L
)
