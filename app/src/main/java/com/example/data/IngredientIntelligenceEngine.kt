package com.example.data

/**
 * Deterministic, explainable ingredient discovery.
 *
 * No AI inference occurs here. A result is eligible when the canonical
 * product contains every requested ingredient term, and the product is
 * linked to an inventory item in the current branch.
 */
object IngredientIntelligenceEngine {

    data class Match(
        val inventoryItem: InventoryItem,
        val product: CanonicalProduct,
        val matchedIngredients: List<CanonicalIngredient>
    )

    fun search(
        query: String,
        inventory: List<InventoryItem>,
        catalogue: List<CanonicalProduct>
    ): List<Match> {
        val terms = query
            .split("+", ",", " and ")
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .distinct()

        if (terms.isEmpty()) return emptyList()

        val productsById = catalogue
            .filter { it.isActive && it.id.isNotBlank() }
            .associateBy { it.id }

        return inventory.mapNotNull { item ->
            val product = productsById[item.canonicalProductId] ?: return@mapNotNull null
            val matched = product.activeIngredients.filter { ingredient ->
                val ingredientTerms = ingredient.normalizedTerms()
                terms.any { term ->
                    ingredientTerms.any { candidate ->
                        candidate == term || candidate.contains(term) || term.contains(candidate)
                    }
                }
            }

            val matchedByTerm = terms.all { term ->
                product.activeIngredients.any { ingredient ->
                    ingredient.normalizedTerms().any { candidate ->
                        candidate == term || candidate.contains(term) || term.contains(candidate)
                    }
                }
            }

            if (!matchedByTerm) return@mapNotNull null

            Match(
                inventoryItem = item,
                product = product,
                matchedIngredients = matched.distinctBy { it.name.lowercase() + "|" + it.strength.lowercase() }
            )
        }.sortedWith(
            compareByDescending<Match> { it.inventoryItem.stockQuantity > 0 }
                .thenByDescending { it.matchedIngredients.size }
                .thenBy { it.product.name.lowercase() }
        )
    }
}
