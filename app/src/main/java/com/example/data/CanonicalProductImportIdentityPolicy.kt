package com.example.data

/**
 * Fail-closed validation for explicit IDs supplied by catalogue import sources.
 * A matching logical identity must never hide an explicit ID collision.
 */
object CanonicalProductImportIdentityPolicy {
    fun validateExplicitId(
        explicitId: String,
        incomingIdentity: String,
        existingProduct: CanonicalProduct?,
        remoteDocumentIdExists: Boolean,
        identityOf: (CanonicalProduct) -> String
    ) {
        if (explicitId.isBlank()) return

        require(!remoteDocumentIdExists || existingProduct != null) {
            "Explicit catalogue ID '$explicitId' already belongs to an unreadable or malformed remote catalogue document. " +
                "Inspect that document before importing; it was not overwritten."
        }
        require(existingProduct == null || identityOf(existingProduct) == incomingIdentity) {
            "Explicit catalogue ID '$explicitId' already belongs to a different product " +
                "(${existingProduct?.name}). Use a new source ID or reconcile the catalogue first."
        }
    }
}
