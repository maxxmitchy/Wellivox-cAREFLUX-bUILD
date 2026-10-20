package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(
    tableName = "customer_medications",
    indices = [
        Index(value = ["globalId"]),
        Index(value = ["clientTransactionId"]),
        Index(value = ["customerId"]),
        Index(value = ["branchId"])
    ]
)
data class CustomerMedication(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val globalId: String = UUID.randomUUID().toString(),
    val clientTransactionId: String = "",
    val customerId: Int,
    // Stable cross-device reference; customerId remains this device's Room ID.
    val customerGlobalId: String = "",
    val inventoryItemId: Int,
    val canonicalProductId: String = "",
    val medicationName: String,
    val customDosage: String,
    val cost: Double,
    val cycleDays: Int,
    val nextRefillDate: Long, // Timestamp in ms
    val dateAdded: Long = System.currentTimeMillis(),
    val branchId: String = "",
    val originatingUserUid: String = "",
    val version: Long = 1L
)
