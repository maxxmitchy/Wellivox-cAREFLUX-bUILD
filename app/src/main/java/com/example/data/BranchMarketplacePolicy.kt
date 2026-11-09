package com.example.data

/**
 * Marketplace publication is controlled by the persisted branch document.
 * Missing or malformed values must fail closed.
 */
fun isBranchMarketplacePublished(branch: Map<String, Any>?): Boolean =
    branch?.get("marketplaceEnabled") as? Boolean ?: false

/**
 * Rescue access is an internal pharmacy capability and is independent of
 * customer-facing marketplace publication. Missing values fail closed.
 */
fun isBranchRescueMarketplaceEnabled(branch: Map<String, Any>?): Boolean =
    branch?.get("rescueMarketplaceEnabled") as? Boolean ?: false

/**
 * A branch must satisfy the customer API's required public identity/location
 * mapping before it can opt in. Inventory eligibility is evaluated separately
 * by the consumer read projection.
 */
fun canBranchOptIntoMarketplace(branch: Map<String, Any>?): Boolean {
    if (branch == null || branch["isActive"] != true) return false
    val pharmacyId = (branch["pharmacyId"] as? String)?.trim().orEmpty()
    val name = (branch["name"] as? String)?.trim().orEmpty()
    val city = (branch["city"] as? String)?.trim().orEmpty()
    val state = (branch["state"] as? String)?.trim().orEmpty()
    return pharmacyId.isNotBlank() && name.isNotBlank() &&
        city.isNotBlank() && state.isNotBlank()
}
