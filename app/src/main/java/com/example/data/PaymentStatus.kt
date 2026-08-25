package com.example.data

object PaymentStatus {
    const val PAID = "PAID"
    const val PENDING_INVOICE = "PENDING_INVOICE"
    const val PARTIALLY_PAID = "PARTIALLY_PAID"
    const val CREDIT_ACCOUNT = "CREDIT_ACCOUNT"
    const val CANCELLED = "CANCELLED"
    const val REFUNDED = "REFUNDED"
    const val PARTIALLY_REFUNDED = "PARTIALLY_REFUNDED"

    // Helper to normalize legacy UI status strings
    fun normalize(status: String?): String {
        return when (status?.trim()?.uppercase()) {
            "PAID" -> PAID
            "PENDING", "PENDING_INVOICE", "AWAITING PAYMENT" -> PENDING_INVOICE
            "PARTIALLY_PAID", "PARTIAL" -> PARTIALLY_PAID
            "CREDIT", "CREDIT_ACCOUNT" -> CREDIT_ACCOUNT
            "CANCELLED", "CANCELED" -> CANCELLED
            "REFUNDED" -> REFUNDED
            "PARTIALLY_REFUNDED" -> PARTIALLY_REFUNDED
            else -> PAID
        }
    }
}
