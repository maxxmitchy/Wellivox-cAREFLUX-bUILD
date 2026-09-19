package com.example.ui

import kotlinx.serialization.Serializable

@Serializable
data class VerifiedPharmacy(
    val name: String,
    val phone: String,
    val address: String,
    val category: String,
    val state: String,
    val lga: String
)
