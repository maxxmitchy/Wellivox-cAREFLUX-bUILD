package com.example.data

/**
 * Marketplace publication is controlled by the persisted branch document.
 * Missing or malformed values must fail closed.
 */
fun isBranchMarketplacePublished(branch: Map<String, Any>?): Boolean =
    branch?.get("marketplaceEnabled") as? Boolean ?: false
