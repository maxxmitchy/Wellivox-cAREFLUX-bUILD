package com.example

import com.example.data.CanonicalProductCsvParser
import org.junit.Assert.*
import org.junit.Test

class CanonicalProductCsvParserTest {
    @Test
    fun parsesQuotedFieldsAndOptionalColumns() {
        val csv = """id,name,dosage,category,unitForm,brand,defaultPrice,minStockThreshold,nafdacRegNumber,defaultSupplier,isActive
CP-100,"Co-Diovan, Forte","80/12.5mg",Antihypertensive,Tablet,Novartis,6500,10,04-1029,Wholesaler,true
"""
        val result = CanonicalProductCsvParser.parse(csv).getOrThrow()
        assertEquals(1, result.size)
        assertEquals("CP-100", result.first().id)
        assertEquals("Co-Diovan, Forte", result.first().name)
        assertEquals(6500.0, result.first().defaultPrice, 0.0)
        assertTrue(result.first().isActive)
    }

    @Test
    fun rejectsMissingRequiredColumn() {
        val result = CanonicalProductCsvParser.parse(
            "name,dosage,category,brand\nNucard,160mg,Antihypertensive,BrandX"
        )
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("unitForm") == true)
    }

    @Test
    fun defaultsGeneratedFieldsWhenOmitted() {
        val result = CanonicalProductCsvParser.parse(
            "name,dosage,category,unitForm,brand\nNucard,160mg,Antihypertensive,Tablet,BrandX"
        ).getOrThrow()
        assertEquals("", result.first().id)
        assertEquals(0.0, result.first().defaultPrice, 0.0)
        assertEquals(10, result.first().minStockThreshold)
        assertTrue(result.first().isActive)
    }

    @Test
    fun parsesOptionalActiveIngredients() {
        val result = CanonicalProductCsvParser.parse(
            """name,dosage,category,unitForm,brand,activeIngredients
Tuxil-D,100mL,Cough & Cold,Syrup,Test,"Cetirizine|5mg/5mL|antihistamine|cetirizine hcl;Ammonium chloride|100mg/5mL|expectorant"
"""
        ).getOrThrow()
        assertEquals(2, result.first().activeIngredients.size)
        assertEquals("Cetirizine", result.first().activeIngredients.first().name)
        assertEquals("expectorant", result.first().activeIngredients[1].role)
    }

}
