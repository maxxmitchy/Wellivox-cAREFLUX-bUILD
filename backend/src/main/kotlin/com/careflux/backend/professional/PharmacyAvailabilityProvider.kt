package com.careflux.backend.professional

/**
 * Authoritative pharmacy availability boundary.
 *
 * Professional clients may request a search, but they may never author the
 * pharmacy, branch, product, quantity, or inventory provenance returned by
 * the search. Implementations must resolve these values from the authoritative
 * inventory/pharmacy system.
 */
interface PharmacyAvailabilityProvider {
    fun search(request: MedicineRequest): List<AuthoritativeAvailability>
}

data class AuthoritativeAvailability(
    val pharmacyId: String,
    val branchId: String,
    val productId: String,
    val displayName: String,
    val distanceMeters: Int? = null,
    val availableQuantity: Int? = null,
    val inventoryItemGlobalId: String? = null,
    val inventoryBatchGlobalIds: List<String> = emptyList(),
    val inventoryVersion: Long? = null,
    val observedAt: Long = System.currentTimeMillis(),
    val requiresConfirmation: Boolean = false
)

/**
 * Safe production default: availability is unavailable until the authoritative
 * inventory adapter is explicitly wired. This prevents client-authored stock
 * from becoming a source of truth.
 */
class UnconfiguredPharmacyAvailabilityProvider : PharmacyAvailabilityProvider {
    override fun search(request: MedicineRequest): List<AuthoritativeAvailability> {
        throw IllegalStateException(
            "Authoritative pharmacy availability provider is not configured."
        )
    }
}

/**
 * Test/local adapter. It is intentionally explicit and is never used as the
 * production default.
 */
class InMemoryPharmacyAvailabilityProvider(
    private val results: List<AuthoritativeAvailability>
) : PharmacyAvailabilityProvider {
    override fun search(request: MedicineRequest): List<AuthoritativeAvailability> = results
}
