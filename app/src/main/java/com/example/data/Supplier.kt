package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "suppliers",
    indices = [
        Index(value = ["globalId"], unique = true),
        Index(value = ["branchId", "name"]),
        Index(value = ["branchId", "isActive"])
    ]
)
data class Supplier(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val globalId: String,
    val branchId: String,
    val name: String,
    val contactPerson: String = "",
    val email: String = "",
    val phone: String = "",
    val address: String = "",
    val paymentTerms: String = "Net 30",
    val leadTimeDays: Int = 3,
    val isActive: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val originatingUserUid: String,
    val version: Long = 1L
)
