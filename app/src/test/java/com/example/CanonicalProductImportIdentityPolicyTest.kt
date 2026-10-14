package com.example

import com.example.data.CanonicalProduct
import com.example.data.CanonicalProductImportIdentityPolicy
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalProductImportIdentityPolicyTest {
    private fun identity(product: CanonicalProduct): String =
        listOf(product.name, product.dosage, product.unitForm, product.brand)
            .joinToString("\u001F") { it.trim().lowercase(java.util.Locale.ROOT) }

    @Test
    fun permitsExplicitIdWhenItDoesNotAlreadyExist() {
        CanonicalProductImportIdentityPolicy.validateExplicitId(
            explicitId = "NAFDAC-2",
            incomingIdentity = "new\u001F10mg\u001Ftablet\u001Fbrand",
            existingProduct = null,
            remoteDocumentIdExists = false,
            identityOf = ::identity
        )
    }

    @Test
    fun rejectsExplicitIdOwnedByDifferentProductEvenWhenLogicalMatchExistsElsewhere() {
        val existingWithExplicitId = CanonicalProduct(
            id = "NAFDAC-2", name = "Different Product", dosage = "5mg",
            unitForm = "Tablet", brand = "Brand A"
        )
        val thrown = runCatching {
            CanonicalProductImportIdentityPolicy.validateExplicitId(
                explicitId = "NAFDAC-2",
                incomingIdentity = "matching\u001F10mg\u001Ftablet\u001Fbrand",
                existingProduct = existingWithExplicitId,
                remoteDocumentIdExists = true,
                identityOf = ::identity
            )
        }.exceptionOrNull()
        assertTrue(thrown is IllegalArgumentException)
        assertTrue(thrown?.message?.contains("different product") == true)
    }

    @Test
    fun rejectsExplicitIdOwnedByMalformedRemoteDocument() {
        val thrown = runCatching {
            CanonicalProductImportIdentityPolicy.validateExplicitId(
                explicitId = "NAFDAC-2",
                incomingIdentity = "new\u001F10mg\u001Ftablet\u001Fbrand",
                existingProduct = null,
                remoteDocumentIdExists = true,
                identityOf = ::identity
            )
        }.exceptionOrNull()
        assertTrue(thrown is IllegalArgumentException)
        assertTrue(thrown?.message?.contains("unreadable or malformed") == true)
    }

    @Test
    fun permitsExplicitIdForSameExistingLogicalProduct() {
        val existing = CanonicalProduct(
            id = "NAFDAC-2", name = "Product", dosage = "10mg",
            unitForm = "Tablet", brand = "Brand"
        )
        CanonicalProductImportIdentityPolicy.validateExplicitId(
            explicitId = "NAFDAC-2",
            incomingIdentity = identity(existing),
            existingProduct = existing,
            remoteDocumentIdExists = true,
            identityOf = ::identity
        )
    }
}
