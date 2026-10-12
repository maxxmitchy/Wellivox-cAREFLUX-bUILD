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

        val formatter = java.text.SimpleDateFormat(EXPIRY_PATTERN, java.util.Locale.US).apply {
            isLenient = false
        }
        val position = java.text.ParsePosition(0)
        val parsed = formatter.parse(input, position) ?: return null
        // SimpleDateFormat accepts non-canonical field widths on some Android/JDK
        // implementations (for example, 2027-9-23 for yyyy-MM-dd). A strict
        // parse plus a round-trip check rejects both normalized impossible dates
        // and malformed-but-parseable input.
        return if (
            position.index == input.length &&
            formatter.format(parsed) == input
        ) parsed.time else null
    }
}
