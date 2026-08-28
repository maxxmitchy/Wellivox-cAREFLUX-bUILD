package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "purchase_order_lines",
    indices = [
        Index(value = ["lineGlobalId"], unique = true),
        Index(value = ["poId", "branchId"]),
        Index(value = ["poGlobalId"]),
        Index(value = ["inventoryItemId"]),
        Index(value = ["branchId", "status"])
    ]
)
data class PurchaseOrderLine(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val lineGlobalId: String,
    val poId: Long,
    val poGlobalId: String,
    val clientTransactionId: String,
    val branchId: String,
    val inventoryItemId: Long,
    val productNameSnapshot: String,
    val dosageSnapshot: String = "",
    val quantityOrdered: Int,
    val quantityReceived: Int = 0,
    val unitCost: Double,
    val totalCost: Double = 0.0,
    val status: String = STATUS_PENDING,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val originatingUserUid: String,
    val version: Long = 1L
) {
    companion object {
        const val STATUS_PENDING = "PENDING"
        const val STATUS_PARTIALLY_RECEIVED = "PARTIALLY_RECEIVED"
        const val STATUS_RECEIVED = "RECEIVED"
        const val STATUS_CANCELLED = "CANCELLED"
    }
}
