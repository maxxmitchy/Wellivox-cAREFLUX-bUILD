package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "sale_line_items",
    indices = [
        Index(value = ["saleTransactionId"]),
        Index(value = ["clientTransactionId"]),
        Index(value = ["inventoryItemId"]),
        Index(value = ["branchId"])
    ]
)
data class SaleLineItem(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val saleTransactionId: Long = 0L,
    val clientTransactionId: String = "",
    val inventoryItemId: Int,
    val productNameSnapshot: String = "",
    val quantity: Int,
    val unitPrice: Double,
    val unitCost: Double,
    val discount: Double = 0.0,
    val lineTotal: Double,
    val branchId: String = "",
    val version: Long = 1L
)
