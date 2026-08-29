package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "app_notifications",
    indices = [
        Index(value = ["globalId"], unique = true),
        Index(value = ["clientTransactionId"]),
        Index(value = ["branchId"]),
        Index(value = ["recipientUid"]),
        Index(value = ["recipientRole"]),
        Index(value = ["recipientScope"]),
        Index(value = ["isRead"])
    ]
)
data class AppNotification(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val globalId: String = "",
    val clientTransactionId: String = "",
    val branchId: String = "",
    val originatingUserUid: String = "",
    val recipientScope: String = "BRANCH", // USER, ROLE, BRANCH
    val recipientRole: String? = null,
    val recipientUid: String? = null,
    val title: String = "",
    val content: String = "",
    val urgency: String = "STANDARD", // CRITICAL, STANDARD, DIGEST
    val targetTab: String = "branch_team",
    val targetSubTab: String? = "ops_task_board",
    val targetTaskId: Long? = null,
    val isRead: Boolean = false,
    val isAcknowledged: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val expiresAt: Long? = null,
    val version: Long = 1L
)

