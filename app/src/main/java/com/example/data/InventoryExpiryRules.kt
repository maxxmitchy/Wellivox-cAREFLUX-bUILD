package com.example.data

/**
 * Canonical inventory expiry semantics.
 *
 * expiryDate == 0 (or negative) means no expiry date was recorded and remains saleable.
 * A positive expiry timestamp is saleable only while it is in the future.
 */
object InventoryExpiryRules {
    private const val EXPIRY_PATTERN = "yyyy-MM-dd"

    fun isSaleable(expiryDate: Long, now: Long): Boolean =
        expiryDate <= 0L || expiryDate > now

    /**
     * Parses a required inventory expiry date.
     *
     * Returns null for blank or invalid input. Parsing is strict so dates such as
     * 2026-02-30 cannot silently normalize into a different calendar date.
     */
    fun parseRequiredExpiryDate(value: String): Long? {
        val input = value.trim()
        if (input.isBlank()) return null
        // SimpleDateFormat can accept non-zero-padded fields even with lenient=false.
        // Enforce the documented ISO date shape before validating the calendar date.
        if (!input.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) return null

        val formatter = java.text.SimpleDateFormat(EXPIRY_PATTERN, java.util.Locale.US).apply {
            isLenient = false
        }
        val position = java.text.ParsePosition(0)
        val parsed = formatter.parse(input, position) ?: return null
        return if (position.index == input.length) parsed.time else null
    }
}
