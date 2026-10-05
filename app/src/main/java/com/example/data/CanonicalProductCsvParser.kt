package com.example.data

/**
 * Parses the Careflux Master Catalogue CSV format used by the System Admin Control Room.
 *
 * Required columns: name,dosage,category,unitForm,brand
 * Optional columns: id,defaultPrice,minStockThreshold,nafdacRegNumber,defaultSupplier,isActive,activeIngredients
 */
object CanonicalProductCsvParser {
    fun parse(csv: String): Result<List<CanonicalProduct>> = runCatching {
        val lines = csv.lineSequence().map { it.trimEnd('\r') }.filter { it.isNotBlank() }.toList()
        require(lines.isNotEmpty()) { "CSV is empty." }

        val headers = parseRow(lines.first()).map { it.trim() }
        val index = headers.mapIndexed { i, h -> h.lowercase() to i }.toMap()
        require(index.containsKey("name")) { "CSV must contain a name column." }
        require(index.containsKey("dosage")) { "CSV must contain a dosage column." }
        require(index.containsKey("category")) { "CSV must contain a category column." }
        require(index.containsKey("unitform")) { "CSV must contain a unitForm column." }
        require(index.containsKey("brand")) { "CSV must contain a brand column." }

        lines.drop(1).mapIndexedNotNull { rowIndex, line ->
            val cells = parseRow(line)
            fun value(column: String): String =
                index[column.lowercase()]?.let { cells.getOrNull(it)?.trim().orEmpty() }.orEmpty()

            val name = value("name")
            if (name.isBlank()) return@mapIndexedNotNull null

            val defaultPrice = value("defaultPrice").takeIf { it.isNotBlank() }?.toDoubleOrNull() ?: 0.0
            val minStock = value("minStockThreshold").takeIf { it.isNotBlank() }?.toIntOrNull() ?: 10
            require(defaultPrice >= 0.0) { "Row ${rowIndex + 2}: defaultPrice cannot be negative." }
            require(minStock >= 0) { "Row ${rowIndex + 2}: minStockThreshold cannot be negative." }

            CanonicalProduct(
                id = value("id"),
                name = name,
                dosage = value("dosage"),
                category = value("category").ifBlank { "General" },
                unitForm = value("unitForm").ifBlank { "Tablet" },
                brand = value("brand").ifBlank { "Generic" },
                defaultPrice = defaultPrice,
                minStockThreshold = minStock,
                nafdacRegNumber = value("nafdacRegNumber"),
                defaultSupplier = value("defaultSupplier").ifBlank { "Standard Wholesaler" },
                isActive = value("isActive").ifBlank { "true" }.equals("true", ignoreCase = true),
                activeIngredients = CanonicalIngredientParser.parse(value("activeIngredients"))
            )
        }
    }

    private fun parseRow(line: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> {
                    current.append('"')
                    i++
                }
                ch == '"' -> quoted = !quoted
                ch == ',' && !quoted -> {
                    result += current.toString()
                    current.setLength(0)
                }
                else -> current.append(ch)
            }
            i++
        }
        result += current.toString()
        return result
    }
}
