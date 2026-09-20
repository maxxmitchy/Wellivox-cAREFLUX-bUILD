package com.example.data

/**
 * Canonical inventory expiry semantics.
 *
 * expiryDate == 0 (or negative) means no expiry date was recorded and remains saleable.
 * A positive expiry timestamp is saleable only while it is in the future.
 */
object InventoryExpiryRules {
    fun isSaleable(expiryDate: Long, now: Long): Boolean =
        expiryDate <= 0L || expiryDate > now
}
