package com.example

import com.example.data.CanonicalIngredient
import com.example.data.CanonicalProduct
import com.example.data.IngredientIntelligenceEngine
import com.example.data.InventoryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IngredientIntelligenceEngineTest {
    @Test
    fun returnsOnlyProductsInCurrentInventoryAndExplainsMatches() {
        val tuxil = CanonicalProduct(
            id = "CP-TUXIL",
            name = "Tuxil-D",
            dosage = "100mL",
            unitForm = "Syrup",
            brand = "Test",
            activeIngredients = listOf(
                CanonicalIngredient(name = "Cetirizine", strength = "5mg/5mL", role = "antihistamine"),
                CanonicalIngredient(name = "Ammonium chloride", strength = "100mg/5mL", role = "expectorant")
            )
        )
        val inventoryItem = InventoryItem(
            name = tuxil.name,
            dosage = tuxil.dosage,
            stockQuantity = 14,
            minRequiredStock = 5,
            category = "Cough & Cold",
            unitForm = "Syrup",
            brand = tuxil.brand,
            canonicalProductId = tuxil.id,
            branchId = "BRANCH_1",
            originatingUserUid = "USER_1"
        )
        val result = IngredientIntelligenceEngine.search(
            "cetirizine + ammonium chloride",
            listOf(inventoryItem),
            listOf(tuxil)
        )
        assertEquals(1, result.size)
        assertEquals("Tuxil-D", result.first().product.name)
        assertEquals(14, result.first().inventoryItem.stockQuantity)
        assertEquals(2, result.first().matchedIngredients.size)
    }

    @Test
    fun excludesUnlinkedInventoryProducts() {
        val item = InventoryItem(
            name = "Unlinked",
            dosage = "100mL",
            stockQuantity = 10,
            minRequiredStock = 2,
            category = "General",
            canonicalProductId = "",
            branchId = "BRANCH_1",
            originatingUserUid = "USER_1"
        )
        val result = IngredientIntelligenceEngine.search(
            "cetirizine",
            listOf(item),
            emptyList()
        )
        assertTrue(result.isEmpty())
    }
}
