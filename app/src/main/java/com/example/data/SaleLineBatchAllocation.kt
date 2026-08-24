package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "sale_line_batch_allocations",
    indices = [
        Index(value = ["saleLineItemId"]),
        Index(value = ["clientTransactionId"]),
        Index(value = ["inventoryItemId"]),
        Index(value = ["inventoryBatchId"]),
        Index(value = ["batchGlobalId"]),
        Index(value = ["branchId"])
    ]
)
data class SaleLineBatchAllocation(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val saleLineItemId: Long = 0L,
    val clientTransactionId: String = "",
    val inventoryItemId: Int,
    val inventoryBatchId: Int,
    val batchGlobalId: String,
    val batchNumberSnapshot: String = "",
    val quantity: Int,
    val unitCost: Double,
    val branchId: String = ""
)
