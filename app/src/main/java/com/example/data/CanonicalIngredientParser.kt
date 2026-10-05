package com.example.data

/**
 * Compact CSV/editor representation:
 * ingredientName|strength|role|synonym1;synonym2;...;
 *
 * Multiple active ingredients are separated by semicolons. Within each
 * ingredient, the first three pipe-separated fields are name, strength and role;
 * the fourth field contains comma-separated synonyms.
 */
object CanonicalIngredientParser {
    fun parse(value: String): List<CanonicalIngredient> {
        if (value.isBlank()) return emptyList()

        return value.split(";")
            .mapNotNull { token ->
                val parts = token.trim().split("|")
                val name = parts.getOrNull(0)?.trim().orEmpty()
                if (name.isBlank()) return@mapNotNull null

                val strength = parts.getOrNull(1)?.trim().orEmpty()
                val role = parts.getOrNull(2)?.trim().orEmpty()
                val synonyms = parts.getOrNull(3)
                    ?.split(",")
                    ?.map { it.trim() }
                    ?.filter { it.isNotBlank() }
                    ?.distinctBy { it.lowercase() }
                    ?: emptyList()

                CanonicalIngredient(
                    id = "ING-" + name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-'),
                    name = name,
                    strength = strength,
                    role = role,
                    synonyms = synonyms
                )
            }
            .distinctBy { it.name.lowercase() + "|" + it.strength.lowercase() }
    }

    fun serialize(ingredients: List<CanonicalIngredient>): String =
        ingredients.joinToString(";") { ingredient ->
            listOf(
                ingredient.name.trim(),
                ingredient.strength.trim(),
                ingredient.role.trim(),
                ingredient.synonyms.joinToString(",")
            ).joinToString("|")
        }
}
