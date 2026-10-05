package com.example.data

/**
 * Structured active-ingredient composition for a canonical Careflux product.
 *
 * This is catalogue knowledge, not pharmacy stock. Synonyms are used only
 * for deterministic discovery and do not replace the canonical ingredient name.
 */
data class CanonicalIngredient(
    val id: String = "",
    val name: String = "",
    val strength: String = "",
    val role: String = "",
    val synonyms: List<String> = emptyList()
) {
    fun normalizedTerms(): Set<String> =
        (listOf(name) + synonyms)
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .toSet()
}
