package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(
    tableName = "dispense_activities",
    indices = [
        Index(value = ["sessionId", "createdAt"]),
        Index(value = ["branchId", "createdAt"]),
        Index(value = ["actorUid"]),
        Index(value = ["clientTransactionId"], unique = true)
    ]
)
data class DispenseActivity(
    @PrimaryKey val globalId: String = UUID.randomUUID().toString(),
    val sessionId: String,
    val branchId: String,
    val actorUid: String,
    val actorName: String = "",
    val eventType: String,
    val inventoryItemGlobalId: String? = null,
    val quantity: Int? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val clientTransactionId: String = UUID.randomUUID().toString(),
    val originatingUserUid: String = actorUid
)
