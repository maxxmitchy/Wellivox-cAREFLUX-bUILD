package com.example

import com.example.data.CanonicalProduct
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
        assertTrue(result.exceptionOrNull()?.message?.contains("unitform") == true)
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

    @Test
    fun supportsUtf8BomAndNormalizedExcelHeaders() {
        val csv = "\uFEFFProduct Name,Strength,Category,Unit Form,Brand,Price,Minimum Stock,Active\r\n" +
            "Nifecard XL,30mg,Cardiovascular,Tablet,Bayer,1200,5,true\r\n"
        val product = CanonicalProductCsvParser.parse(csv).getOrThrow().single()
        assertEquals("Nifecard XL", product.name)
        assertEquals("Tablet", product.unitForm)
        assertEquals(1200.0, product.defaultPrice, 0.0)
        assertEquals(5, product.minStockThreshold)
    }

    @Test
    fun supportsEmbeddedNewlineAndEscapedQuoteInsideQuotedField() {
        val csv = """name,dosage,category,unitForm,brand
"Product ""Special""
 Edition",10mg,General,Tablet,Test
"""
        val product = CanonicalProductCsvParser.parse(csv).getOrThrow().single()
        assertEquals("Product \"Special\"\n Edition", product.name)
    }

    @Test
    fun rejectsInvalidNumericAndMalformedQuotedRowsInsteadOfSilentlyDefaulting() {
        val invalidPrice = CanonicalProductCsvParser.parse(
            "name,dosage,category,unitForm,brand,defaultPrice\nA,10mg,General,Tablet,B,not-a-price"
        )
        assertTrue(invalidPrice.isFailure)
        assertTrue(invalidPrice.exceptionOrNull()?.message?.contains("defaultPrice") == true)

        val unclosedQuote = CanonicalProductCsvParser.parse(
            "name,dosage,category,unitForm,brand\n\"A,10mg,General,Tablet,B"
        )
        assertTrue(unclosedQuote.isFailure)
        assertTrue(unclosedQuote.exceptionOrNull()?.message?.contains("not closed") == true)
    }

    @Test
    fun stableIdIsDeterministicAndIdentitySensitive() {
        val first = CanonicalProduct(name = "Nifecard XL", dosage = "30mg", unitForm = "Tablet", brand = "Bayer")
        val same = first.copy(name = " nifecard xl ", brand = "BAYER")
        assertEquals(
            CanonicalProductCsvParser.stableIdFor(first),
            CanonicalProductCsvParser.stableIdFor(same)
        )
        assertNotEquals(
            CanonicalProductCsvParser.stableIdFor(first),
            CanonicalProductCsvParser.stableIdFor(first.copy(dosage = "60mg"))
        )
    }
    @Test
    fun blankSupplierRemainsUnknownInsteadOfInventingAWholesaler() {
        val product = CanonicalProductCsvParser.parse(
            "id,name,dosage,category,unitForm,brand,defaultSupplier\\n" +
                "NAFDAC-123,Test Medicine,10mg,General,Tablet,Test Medicine,"
        ).getOrThrow().single()

        assertEquals("", product.defaultSupplier)
    }

}
