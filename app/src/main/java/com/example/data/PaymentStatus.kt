package com.example.data

object PaymentStatus {
    const val PAID = "PAID"
    const val PENDING_INVOICE = "PENDING_INVOICE"
    const val PARTIALLY_PAID = "PARTIALLY_PAID"
    const val CREDIT_ACCOUNT = "CREDIT_ACCOUNT"
    const val CANCELLED = "CANCELLED"
    const val REFUNDED = "REFUNDED"
    const val PARTIALLY_REFUNDED = "PARTIALLY_REFUNDED"

    private val VALID_STATUSES = setOf(
        PAID,
        PENDING_INVOICE,
        PARTIALLY_PAID,
        CREDIT_ACCOUNT,
        CANCELLED,
        REFUNDED,
        PARTIALLY_REFUNDED
    )

    fun isValid(status: String?): Boolean {
        return try {
            normalizeOrNull(status) != null
        } catch (_: Exception) {
            false
        }
    }

    fun normalizeOrNull(status: String?): String? {
        if (status.isNullOrBlank()) return null
        return when (status.trim().uppercase()) {
            "PAID" -> PAID
            "PENDING", "PENDING_INVOICE", "PENDING INVOICE", "AWAITING PAYMENT" -> PENDING_INVOICE
            "PARTIALLY_PAID", "PARTIAL", "PARTIALLY PAID" -> PARTIALLY_PAID
            "CREDIT", "CREDIT_ACCOUNT", "CREDIT ACCOUNT" -> CREDIT_ACCOUNT
            "CANCELLED", "CANCELED" -> CANCELLED
            "REFUNDED" -> REFUNDED
            "PARTIALLY_REFUNDED", "PARTIALLY REFUNDED", "PARTIAL REFUND" -> PARTIALLY_REFUNDED
            else -> null
        }
    }

    // Strict fail-closed normalization of payment status strings
    fun normalize(status: String?): String {
        if (status.isNullOrBlank()) {
            throw IllegalArgumentException("Payment status cannot be null or blank")
        }
        return normalizeOrNull(status)
            ?: throw IllegalArgumentException("Unknown or unsupported payment status: '$status'")
    }
}
