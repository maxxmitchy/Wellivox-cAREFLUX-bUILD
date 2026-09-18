package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(
    tableName = "customers",
    indices = [
        Index(value = ["globalId"]),
        Index(value = ["clientTransactionId"]),
        Index(value = ["branchId"])
    ]
)
data class Customer(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val globalId: String = UUID.randomUUID().toString(),
    val name: String,
    val phoneNumber: String,
    val email: String = "",
    val allergies: String = "",
    val notes: String = "",
    val loyaltyPoints: Int = 0,
    val refillStreak: Int = 0,
    val dateAdded: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val lastInteractionAt: Long = System.currentTimeMillis(),
    val age: Int = 0,
    val gender: String = "",   // Male, Female, Other, or empty if unrecorded
    val state: String = "",    // e.g., Lagos, Abuja, Rivers
    val lga: String = "",      // Local Government Area
    val city: String = "",
    
    // NDPA Compliance & Consent Fields
    val consentPrescriptionTracking: Boolean = true,
    val consentSmsRefills: Boolean = false,
    val consentWhatsApp: Boolean = false,
    val consentCloudSync: Boolean = false,
    val consentLastUpdated: Long = System.currentTimeMillis(),
    val consentChannel: String = "Verbal Consent",

    // Branch and Sync Context Fields
    val branchId: String = "",
    val originatingUserUid: String = "",
    val clientTransactionId: String = "",
    val version: Long = 1L
)
