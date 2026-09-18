package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "medication_sales",
    indices = [
        Index(value = ["clientTransactionId"], unique = true),
        Index(value = ["branchId"])
    ]
)
data class MedicationSale(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val productName: String,
    val brand: String = "",
    val genericName: String = "",
    val category: String = "",
    val quantitySold: Int,
    val dateSold: Long = System.currentTimeMillis(),
    val pharmacyNode: String = "",         // Name or ID of device node
    val patientAge: Int = 0,
    val patientGender: String = "",        // Male, Female, Other, or empty if unrecorded
    val patientState: String = "",         // Location fields
    val patientLga: String = "",
    val patientCity: String = "",
    val salePrice: Double = 0.0,
    val batchNumber: String = "",
    val clientTransactionId: String = "",
    val branchId: String = "",
    val originatingUserUid: String = ""
)
