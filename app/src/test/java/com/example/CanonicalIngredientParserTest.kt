package com.example

import com.example.data.CanonicalIngredient
import com.example.data.CanonicalIngredientParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalIngredientParserTest {
    @Test
    fun parsesStructuredCompositionAndSynonyms() {
        val result = CanonicalIngredientParser.parse(
            "Cetirizine|5mg/5mL|antihistamine|cetirizine hcl;Ammonium chloride|100mg/5mL|expectorant"
        )
        assertEquals(2, result.size)
        assertEquals("Cetirizine", result[0].name)
        assertEquals("5mg/5mL", result[0].strength)
        assertTrue(result[0].synonyms.contains("cetirizine hcl"))
    }

    @Test
    fun serializeRoundTripPreservesStructuredComposition() {
        val original = listOf(
            CanonicalIngredient(
                id = "ignored-id",
                name = "Cetirizine",
                strength = "5mg/5mL",
                role = "antihistamine",
                synonyms = listOf("cetirizine hcl", "cetirizine hydrochloride")
            ),
            CanonicalIngredient(
                name = "Ammonium chloride",
                strength = "100mg/5mL",
                role = "expectorant"
            )
        )

        val roundTrip = CanonicalIngredientParser.parse(
            CanonicalIngredientParser.serialize(original)
        )

        assertEquals(2, roundTrip.size)
        assertEquals("Cetirizine", roundTrip[0].name)
        assertEquals("5mg/5mL", roundTrip[0].strength)
        assertEquals("antihistamine", roundTrip[0].role)
        assertEquals(
            listOf("cetirizine hcl", "cetirizine hydrochloride"),
            roundTrip[0].synonyms
        )
        assertTrue(roundTrip[0].id.startsWith("ING-"))
    }

    @Test
    fun duplicateIngredientAndStrengthIsCollapsed() {
        val result = CanonicalIngredientParser.parse(
            "Cetirizine|5mg/5mL|antihistamine; cetirizine | 5mg/5mL | antihistamine"
        )

        assertEquals(1, result.size)
    }
}
