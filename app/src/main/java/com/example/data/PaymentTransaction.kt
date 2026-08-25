package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "payment_transactions",
    indices = [
        Index(value = ["paymentGlobalId"], unique = true),
        Index(value = ["clientTransactionId"]),
        Index(value = ["branchId"]),
        Index(value = ["customerId"]),
        Index(value = ["timestamp"]),
        Index(value = ["branchId", "timestamp"])
    ]
)
data class PaymentTransaction(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val paymentGlobalId: String,
    val clientTransactionId: String,
    val branchId: String,
    val customerId: Int? = null,
    val customerNameSnapshot: String = "",
    val amount: Double,
    val paymentMethod: String = "Cash", // Cash, Card, Bank Transfer, Mobile Money, Store Credit
    val transactionType: String = "PAYMENT", // PAYMENT, REFUND, ADJUSTMENT, CREDIT_SETTLEMENT
    val timestamp: Long = System.currentTimeMillis(),
    val notes: String = "",
    val originatingUserUid: String,
    val version: Long = 1L
)
