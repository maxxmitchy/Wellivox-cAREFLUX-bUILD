package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Durable, persisted event sequence tracker for payment events scoped per transaction and branch.
 * Ensures strict monotonic sequencing, idempotent retry safety, and offline/concurrency deterministic identity.
 */
@Entity(
    tableName = "payment_sequences",
    indices = [
        Index(value = ["clientTransactionId"], unique = true),
        Index(value = ["branchId"])
    ]
)
data class PaymentSequence(
    @PrimaryKey
    val clientTransactionId: String,
    val branchId: String,
    val lastSequence: Int,
    val lastPaymentGlobalId: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)
