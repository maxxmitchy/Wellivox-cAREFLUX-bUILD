package com.example.data

import androidx.room.Entity
import androidx.room.Index
import java.util.UUID

@Entity(
    tableName = "dispense_items",
    primaryKeys = ["globalId"],
    indices = [
        Index(value = ["sessionId"]),
        Index(value = ["branchId", "inventoryItemGlobalId"]),
        Index(value = ["branchId", "status"]),
        Index(value = ["clientTransactionId"], unique = true)
    ]
)
data class DispenseItem(
    val globalId: String = UUID.randomUUID().toString(),
    val sessionId: String,
    val branchId: String,
    val inventoryItemGlobalId: String,
    val inventoryItemId: Int,
    val productNameSnapshot: String,
    val dosageSnapshot: String = "",
    val unitFormSnapshot: String = "",
    val quantity: Int,
    val needsRefill: Boolean = true,
    val status: String = "ACTIVE",
    val addedByUid: String,
    val addedByName: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val version: Long = 1L,
    val clientTransactionId: String = UUID.randomUUID().toString(),
    val originatingUserUid: String = addedByUid
)
