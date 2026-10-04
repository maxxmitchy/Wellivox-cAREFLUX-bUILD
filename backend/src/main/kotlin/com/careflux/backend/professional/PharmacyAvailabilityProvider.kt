package com.careflux.backend.professional

/**
 * Authoritative pharmacy availability boundary.
 *
 * The professional client may request a search, but it cannot author the
 * pharmacy, branch, product, quantity, or inventory provenance returned.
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
    val inventoryItemGlobalId: String,
    val inventoryBatchGlobalIds: List<String> = emptyList(),
    val inventoryVersion: Long? = null,
    val observedAt: Long,
    val requiresConfirmation: Boolean = false
)

class UnconfiguredPharmacyAvailabilityProvider : PharmacyAvailabilityProvider {
    override fun search(request: MedicineRequest): List<AuthoritativeAvailability> {
        throw IllegalStateException(
            "Authoritative pharmacy availability provider is not configured."
        )
    }
}

class InMemoryPharmacyAvailabilityProvider(
    private val results: List<AuthoritativeAvailability>
) : PharmacyAvailabilityProvider {
    override fun search(request: MedicineRequest): List<AuthoritativeAvailability> = results
}
