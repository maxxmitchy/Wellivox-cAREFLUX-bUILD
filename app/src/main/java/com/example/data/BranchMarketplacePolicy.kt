package com.example.data

/**
 * Marketplace publication is controlled by the persisted branch document.
 * Missing or malformed values must fail closed.
 */
fun isBranchMarketplacePublished(branch: Map<String, Any>?): Boolean =
    branch?.get("marketplaceEnabled") as? Boolean ?: false

/**
 * A branch must have its basic public identity/location metadata before it can opt in.
 * Inventory eligibility is evaluated separately by the consumer read projection.
 */
fun canBranchOptIntoMarketplace(branch: Map<String, Any>?): Boolean {
    if (branch == null || branch["isActive"] != true) return false
    val name = (branch["name"] as? String)?.trim().orEmpty()
    val lga = ((branch["lga"] ?: branch["city"]) as? String)?.trim().orEmpty()
    val state = (branch["state"] as? String)?.trim().orEmpty()
    return name.isNotBlank() && lga.isNotBlank() && state.isNotBlank()
}
