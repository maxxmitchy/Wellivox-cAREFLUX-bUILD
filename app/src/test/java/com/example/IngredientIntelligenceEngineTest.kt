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
    fun synonymMatchesCanonicalIngredient() {
        val product = CanonicalProduct(
            id = "CP-1",
            name = "Test Product",
            activeIngredients = listOf(
                CanonicalIngredient(
                    name = "Cetirizine",
                    synonyms = listOf("cetirizine hydrochloride")
                )
            )
        )
        val item = InventoryItem(
            name = "Test Product",
            dosage = "",
            stockQuantity = 3,
            minRequiredStock = 0,
            category = "Test",
            canonicalProductId = "CP-1",
            branchId = "BRANCH_1",
            originatingUserUid = "USER_1"
        )

        val result = IngredientIntelligenceEngine.search(
            "cetirizine hydrochloride",
            listOf(item),
            listOf(product)
        )

        assertEquals(1, result.size)
        assertEquals("Cetirizine", result.first().matchedIngredients.single().name)
    }

    @Test
    fun excludesRetiredCanonicalProducts() {
        val product = CanonicalProduct(
            id = "CP-RETIRED",
            name = "Retired Product",
            isActive = false,
            activeIngredients = listOf(CanonicalIngredient(name = "Cetirizine"))
        )
        val item = InventoryItem(
            name = "Retired Product",
            dosage = "",
            stockQuantity = 10,
            minRequiredStock = 0,
            category = "Test",
            canonicalProductId = product.id,
            branchId = "BRANCH_1",
            originatingUserUid = "USER_1"
        )

        val result = IngredientIntelligenceEngine.search(
            "cetirizine",
            listOf(item),
            listOf(product)
        )

        assertTrue(result.isEmpty())
    }

    @Test
    fun keepsZeroStockMembershipAsAValidCatalogueMatch() {
        val product = CanonicalProduct(
            id = "CP-ZERO",
            name = "Zero Stock Product",
            activeIngredients = listOf(CanonicalIngredient(name = "Cetirizine"))
        )
        val item = InventoryItem(
            name = "Zero Stock Product",
            dosage = "",
            stockQuantity = 0,
            minRequiredStock = 0,
            category = "Test",
            canonicalProductId = product.id,
            branchId = "BRANCH_1",
            originatingUserUid = "USER_1"
        )

        val result = IngredientIntelligenceEngine.search(
            "cetirizine",
            listOf(item),
            listOf(product)
        )

        assertEquals(1, result.size)
        assertEquals(0, result.first().inventoryItem.stockQuantity)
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
