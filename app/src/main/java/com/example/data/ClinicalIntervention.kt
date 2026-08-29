package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(
    tableName = "clinical_interventions",
    indices = [
        Index(value = ["globalId"]),
        Index(value = ["clientTransactionId"]),
        Index(value = ["customerId"]),
        Index(value = ["branchId"])
    ]
)
data class ClinicalIntervention(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val globalId: String = UUID.randomUUID().toString(),
    val clientTransactionId: String = "",
    val customerId: Int, // Link to Customer
    val presentation: String,
    val testResults: String,
    val recommendation: String,
    val currentStatus: String = "Pending", // Pending, Feeling Better
    val followUpDay3Sent: Boolean = false,
    val followUpDay7Sent: Boolean = false,
    val followUpDay14Sent: Boolean = false,
    val interventionType: String = "CONSULTATION",
    val actionTaken: String = "",
    val outcome: String = "",
    val dateAdded: Long = System.currentTimeMillis(),
    val branchId: String = "",
    val originatingUserUid: String = "",
    val version: Long = 1L
)
