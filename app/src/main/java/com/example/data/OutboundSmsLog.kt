package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "outbound_sms_logs",
    indices = [
        Index(value = ["globalId"], unique = true),
        Index(value = ["clientTransactionId"]),
        Index(value = ["branchId"]),
        Index(value = ["deliveryStatus"])
    ]
)
data class OutboundSmsLog(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val globalId: String = "",
    val clientTransactionId: String = "",
    val branchId: String = "",
    val originatingUserUid: String = "",
    val recipientPhone: String,
    val messageContent: String,
    val deliveryStatus: String, // "QUEUED", "SENT", "FAILED", "DELIVERED", "TRANSIENT_FAILED"
    val timestamp: Long = System.currentTimeMillis(),
    val gatewayUsed: String = "Careflux Messaging Backend",
    val errorMessage: String? = null,
    val channel: String = "SMS", // "SMS" or "WhatsApp"
    val messageType: String = "General", // "Refill Reminder", "Dispense Receipt", "Promo", "Welfare Check"
    val providerMessageId: String? = null,
    val costEstimate: String = "$0.0075",
    val retryCount: Int = 0,
    val lastAttemptAt: Long = 0L,
    val templateContentSid: String? = null,
    val templateVariablesJson: String? = null,
    val version: Long = 1L
)
