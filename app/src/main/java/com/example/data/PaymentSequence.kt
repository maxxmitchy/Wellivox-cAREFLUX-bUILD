package com.example.data

import androidx.room.Entity
import androidx.room.Index

/**
 * Durable, persisted event sequence tracker for payment events scoped per transaction and branch.
 * Uses composite primary key (branchId, clientTransactionId) for absolute multi-tenant branch isolation.
 * Ensures strict monotonic sequencing, idempotent retry safety, and offline/concurrency deterministic identity.
 */
@Entity(
    tableName = "payment_sequences",
    primaryKeys = ["branchId", "clientTransactionId"],
    indices = [
        Index(value = ["clientTransactionId"]),
        Index(value = ["branchId"])
    ]
)
data class PaymentSequence(
    val branchId: String,
    val clientTransactionId: String,
    val lastSequence: Int,
    val lastPaymentGlobalId: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)
