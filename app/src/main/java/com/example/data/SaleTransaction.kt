package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "sale_transactions",
    indices = [
        Index(value = ["clientTransactionId"], unique = true),
        Index(value = ["branchId"]),
        Index(value = ["customerId"]),
        Index(value = ["createdAt"]),
        Index(value = ["branchId", "createdAt"])
    ]
)
data class SaleTransaction(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val clientTransactionId: String,
    val branchId: String,
    val customerId: Int? = null,
    val customerNameSnapshot: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val completedAt: Long = System.currentTimeMillis(),
    val subtotal: Double = 0.0,
    val discountTotal: Double = 0.0,
    val deliveryFee: Double = 0.0,
    val taxTotal: Double = 0.0,
    val grandTotal: Double = 0.0,
    val paymentMethod: String = "Cash",
    val paymentStatus: String = "Paid",
    val status: String = "COMPLETED",
    val overrideReason: String? = null,
    val prescribingDoctor: String? = null,
    val prescriptionRef: String? = null,
    val originatingUserUid: String = "",
    val version: Long = 1L
)
