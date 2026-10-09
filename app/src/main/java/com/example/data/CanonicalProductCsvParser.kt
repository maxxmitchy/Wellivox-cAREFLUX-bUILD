package com.example.data

import java.security.MessageDigest
import java.util.Locale

/**
 * Parses the Careflux Master Catalogue CSV format used by the System Admin Control Room.
 *
 * Required columns: name,dosage,category,unitForm,brand
 * Optional columns: id,defaultPrice,minStockThreshold,nafdacRegNumber,defaultSupplier,isActive,activeIngredients
 *
 * Supports UTF-8 BOM, Excel-style quoted fields, escaped quotes, commas and newlines
 * inside quoted fields, CRLF/LF line endings, and common header spelling variants.
 */
object CanonicalProductCsvParser {
    fun parse(csv: String): Result<List<CanonicalProduct>> = runCatching {
        val source = csv.removePrefix("\uFEFF")
        val rows = parseRecords(source).filterNot { row -> row.all { it.isBlank() } }
        require(rows.isNotEmpty()) { "CSV is empty." }

        val normalizedHeaders = rows.first().mapIndexed { index, raw ->
            val normalized = normalizeHeader(raw)
            require(normalized.isNotBlank()) { "CSV header column ${index + 1} is blank." }
            normalized
        }
        val duplicateHeader = normalizedHeaders.groupingBy { it }.eachCount().entries.firstOrNull { it.value > 1 }
        require(duplicateHeader == null) {
            "CSV contains duplicate column '${duplicateHeader?.key}'. Remove duplicate headers and try again."
        }

        val index = normalizedHeaders.mapIndexed { i, header -> header to i }.toMap()
        val required = listOf("name", "dosage", "category", "unitform", "brand")
        val missing = required.filterNot(index::containsKey)
        require(missing.isEmpty()) {
            "CSV is missing required column(s): ${missing.joinToString(", ")}."
        }

        rows.drop(1).mapIndexedNotNull { rowIndex, cells ->
            val rowNumber = rowIndex + 2
            if (cells.all { it.isBlank() }) return@mapIndexedNotNull null
            require(cells.size <= normalizedHeaders.size) {
                "Row $rowNumber has ${cells.size} columns; the header has ${normalizedHeaders.size}. Check for an unquoted comma."
            }
            fun value(column: String): String =
                index[column]?.let { cells.getOrNull(it)?.trim().orEmpty() }.orEmpty()

            val name = value("name")
            if (name.isBlank()) {
                require(cells.all { it.isBlank() }) { "Row $rowNumber is missing product name." }
                return@mapIndexedNotNull null
            }

            val dosage = value("dosage")
            require(dosage.isNotBlank()) { "Row $rowNumber is missing dosage/strength." }

            val priceText = value("defaultprice")
            val defaultPrice = if (priceText.isBlank()) 0.0 else {
                priceText.toDoubleOrNull()
                    ?: throw IllegalArgumentException("Row $rowNumber has an invalid defaultPrice '$priceText'.")
            }
            require(defaultPrice.isFinite() && defaultPrice >= 0.0) {
                "Row $rowNumber: defaultPrice must be a finite, non-negative number."
            }

            val thresholdText = value("minstockthreshold")
            val minStock = if (thresholdText.isBlank()) 10 else {
                thresholdText.toIntOrNull()
                    ?: throw IllegalArgumentException("Row $rowNumber has an invalid minStockThreshold '$thresholdText'.")
            }
            require(minStock >= 0) { "Row $rowNumber: minStockThreshold cannot be negative." }

            val activeText = value("isactive")
            val isActive = when {
                activeText.isBlank() -> true
                activeText.equals("true", ignoreCase = true) || activeText == "1" || activeText.equals("yes", true) -> true
                activeText.equals("false", ignoreCase = true) || activeText == "0" || activeText.equals("no", true) -> false
                else -> throw IllegalArgumentException("Row $rowNumber has invalid isActive '$activeText'; use true or false.")
            }

            CanonicalProduct(
                id = value("id"),
                name = name,
                dosage = dosage,
                category = value("category").ifBlank { "General" },
                unitForm = value("unitform").ifBlank { "Tablet" },
                brand = value("brand").ifBlank { "Generic" },
                defaultPrice = defaultPrice,
                minStockThreshold = minStock,
                nafdacRegNumber = value("nafdacregnumber"),
                defaultSupplier = value("defaultsupplier").ifBlank { "Standard Wholesaler" },
                isActive = isActive,
                activeIngredients = CanonicalIngredientParser.parse(value("activeingredients"))
            )
        }
    }

    /**
     * Generates a repeatable catalogue ID when the CSV omits one. Re-importing the
     * same logical product therefore targets the same document instead of creating
     * a new random ID on every attempt.
     */
    fun stableIdFor(product: CanonicalProduct): String {
        val identity = listOf(product.name, product.dosage, product.unitForm, product.brand)
            .joinToString("\u001F") { it.trim().lowercase(Locale.ROOT) }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { "%02X".format(it.toInt() and 0xff) }
        return "CP-$digest"
    }

    private fun normalizeHeader(value: String): String {
        val compact = value.removePrefix("\uFEFF")
            .trim()
            .lowercase(Locale.ROOT)
            .filter(Char::isLetterOrDigit)
        return when (compact) {
            "productid", "canonicalproductid" -> "id"
            "productname", "medicinename" -> "name"
            "strength", "productdosage" -> "dosage"
            "productcategory" -> "category"
            "unit", "unitform", "form", "dosageform", "unitofmeasure" -> "unitform"
            "manufacturer", "productbrand" -> "brand"
            "price", "sellingprice", "defaultprice" -> "defaultprice"
            "minstock", "threshold", "minimumstock", "minstockthreshold" -> "minstockthreshold"
            "nafdac", "nafdacregistrationnumber", "nafdacregnumber" -> "nafdacregnumber"
            "supplier", "defaultsupplier" -> "defaultsupplier"
            "active", "enabled", "isactive" -> "isactive"
            "ingredients", "activeingredient", "activeingredients" -> "activeingredients"
            else -> compact
        }
    }

    /** RFC-4180-style record parser; quoted values may contain commas and newlines. */
    private fun parseRecords(csv: String): List<List<String>> {
        val records = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var quoteClosed = false
        var i = 0

        while (i < csv.length) {
            val ch = csv[i]
            if (inQuotes) {
                when {
                    ch == '"' && i + 1 < csv.length && csv[i + 1] == '"' -> {
                        cell.append('"')
                        i++
                    }
                    ch == '"' -> {
                        inQuotes = false
                        quoteClosed = true
                    }
                    else -> cell.append(ch)
                }
            } else {
                when {
                    ch == '"' -> {
                        require(cell.toString().isBlank() && !quoteClosed) {
                            "Malformed CSV near character ${i + 1}: unexpected quote."
                        }
                        cell.setLength(0)
                        inQuotes = true
                    }
                    ch == ',' -> {
                        row.add(cell.toString())
                        cell.setLength(0)
                        quoteClosed = false
                    }
                    ch == '\n' || ch == '\r' -> {
                        if (ch == '\r' && i + 1 < csv.length && csv[i + 1] == '\n') i++
                        row.add(cell.toString())
                        cell.setLength(0)
                        records.add(row)
                        row = mutableListOf()
                        quoteClosed = false
                    }
                    quoteClosed && !ch.isWhitespace() -> {
                        throw IllegalArgumentException(
                            "Malformed CSV near character ${i + 1}: unexpected text after a closing quote."
                        )
                    }
                    else -> cell.append(ch)
                }
            }
            i++
        }

        require(!inQuotes) { "Malformed CSV: a quoted field was not closed." }
        if (cell.isNotEmpty() || row.isNotEmpty() || quoteClosed) {
            row.add(cell.toString())
            records.add(row)
        }
        return records
    }
}
