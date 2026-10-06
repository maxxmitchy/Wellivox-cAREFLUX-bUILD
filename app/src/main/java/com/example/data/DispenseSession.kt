package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * Durable branch-scoped dispensing workspace.
 *
 * This is deliberately separate from the transient UI cart: a session survives
 * logout/restart and can later be observed by other authorized branch members.
 */
@Entity(
    tableName = "dispense_sessions",
    indices = [
        Index(value = ["branchId", "status"]),
        Index(value = ["branchId", "lastActivityAt"]),
        Index(value = ["createdByUid"]),
        Index(value = ["claimedByUid"]),
        Index(value = ["clientTransactionId"], unique = true)
    ]
)
data class DispenseSession(
    @PrimaryKey val globalId: String = UUID.randomUUID().toString(),
    val branchId: String,
    val customerId: Int? = null,
    val customerNameSnapshot: String = "",
    val status: String = "ACTIVE",
    val createdByUid: String,
    val createdByName: String = "",
    val claimedByUid: String? = null,
    val claimedByName: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val lastActivityAt: Long = createdAt,
    val staleAt: Long = createdAt + (48L * 60L * 60L * 1000L),
    val completedAt: Long? = null,
    val cancelledAt: Long? = null,
    val version: Long = 1L,
    val clientTransactionId: String = UUID.randomUUID().toString(),
    val originatingUserUid: String = createdByUid
)
