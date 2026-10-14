package com.example.data

/** Source values that may be unknown in an imported catalogue row. */
data class CanonicalProductImportMetadata(
    val defaultPrice: Double,
    val defaultSupplier: String,
    val nafdacRegNumber: String
)

/**
 * Merge only trustworthy incoming metadata. A blank supplier/registration or a
 * zero price sentinel means "unknown" for this importer, not "erase existing".
 */
object CanonicalProductImportMetadataPolicy {
    fun merge(
        incomingPrice: Double,
        incomingSupplier: String,
        incomingNafdacRegNumber: String,
        existing: CanonicalProduct?
    ): CanonicalProductImportMetadata = CanonicalProductImportMetadata(
        defaultPrice = if (incomingPrice == 0.0 && existing != null) existing.defaultPrice else incomingPrice,
        defaultSupplier = incomingSupplier.trim().ifBlank { existing?.defaultSupplier.orEmpty() },
        nafdacRegNumber = incomingNafdacRegNumber.trim().ifBlank { existing?.nafdacRegNumber.orEmpty() }
    )
}
