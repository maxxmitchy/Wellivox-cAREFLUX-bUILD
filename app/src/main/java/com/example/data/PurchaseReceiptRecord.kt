package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "purchase_receipts",
    indices = [
        Index(value = ["receiptGlobalId"], unique = true),
        Index(value = ["clientTransactionId"], unique = true),
        Index(value = ["poId", "poLineId"]),
        Index(value = ["branchId", "receivedAt"]),
        Index(value = ["inventoryItemId"]),
        Index(value = ["inventoryBatchId"])
    ]
)
data class PurchaseReceiptRecord(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val receiptGlobalId: String,
    val clientTransactionId: String,
    val poId: Long,
    val poLineId: Long,
    val branchId: String,
    val inventoryItemId: Long,
    val inventoryBatchId: Long,
    val inventoryBatchGlobalId: String = "",
    val batchNumber: String,
    val expiryDate: Long,
    val quantityReceived: Int,
    val unitCost: Double,
    val totalCost: Double = 0.0,
    val supplierInvoiceNumber: String = "",
    val receivedAt: Long = System.currentTimeMillis(),
    val originatingUserUid: String,
    val version: Long = 1L
)
