package com.example

import com.example.data.CanonicalProduct
import com.example.data.CanonicalProductImportMetadataPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class CanonicalProductImportMetadataPolicyTest {
    @Test
    fun unknownIncomingValuesPreserveKnownExistingMetadata() {
        val existing = CanonicalProduct(
            id = "CP-1", name = "Product", dosage = "10mg",
            unitForm = "Tablet", brand = "Brand", defaultPrice = 1250.0,
            defaultSupplier = "Known Supplier", nafdacRegNumber = "A1"
        )
        val merged = CanonicalProductImportMetadataPolicy.merge(0.0, "", "", existing)
        assertEquals(1250.0, merged.defaultPrice, 0.0)
        assertEquals("Known Supplier", merged.defaultSupplier)
        assertEquals("A1", merged.nafdacRegNumber)
    }

    @Test
    fun unknownValuesRemainUnknownForNewProducts() {
        val merged = CanonicalProductImportMetadataPolicy.merge(0.0, "", "", null)
        assertEquals(0.0, merged.defaultPrice, 0.0)
        assertEquals("", merged.defaultSupplier)
        assertEquals("", merged.nafdacRegNumber)
    }

    @Test
    fun trustworthyIncomingMetadataReplacesExistingValues() {
        val existing = CanonicalProduct(
            id = "CP-1", name = "Product", dosage = "10mg",
            unitForm = "Tablet", brand = "Brand", defaultPrice = 1250.0,
            defaultSupplier = "Old Supplier", nafdacRegNumber = "A1"
        )
        val merged = CanonicalProductImportMetadataPolicy.merge(900.0, " New Supplier ", "B2", existing)
        assertEquals(900.0, merged.defaultPrice, 0.0)
        assertEquals("New Supplier", merged.defaultSupplier)
        assertEquals("B2", merged.nafdacRegNumber)
    }
}
