package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(
    tableName = "customer_branches",
    indices = [
        Index(value = ["customerId", "branchId"], unique = true),
        Index(value = ["branchId"]),
        Index(value = ["globalId"])
    ]
)
data class CustomerBranch(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val globalId: String = UUID.randomUUID().toString(),
    val clientTransactionId: String = "",
    val customerId: Int,
    val branchId: String,
    val firstSeenAt: Long = System.currentTimeMillis(),
    val lastInteractionAt: Long = System.currentTimeMillis(),
    val originatingUserUid: String = "",
    val version: Long = 1L
)
