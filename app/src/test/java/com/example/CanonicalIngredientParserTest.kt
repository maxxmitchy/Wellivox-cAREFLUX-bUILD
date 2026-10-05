package com.example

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
}
