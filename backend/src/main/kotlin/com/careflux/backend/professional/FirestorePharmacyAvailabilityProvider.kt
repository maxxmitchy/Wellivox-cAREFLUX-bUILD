package com.careflux.backend.professional

import com.google.cloud.firestore.DocumentSnapshot
import com.google.cloud.firestore.Firestore
import java.util.Locale

/**
 * Current production inventory authority for the transitional Firebase phase.
 *
 * It reads Firestore directly through the Admin SDK. No Android client payload
 * participates in the result. The provider deliberately requires an explicit
 * pharmacyId/organizationId on the branch document; branchId is NOT silently
 * reused as pharmacy identity.
 */
class FirestorePharmacyAvailabilityProvider(
    private val firestoreProvider: () -> Firestore = { FirebaseAdminFirestore.get() },
    private val clock: () -> Long = { System.currentTimeMillis() }
) : PharmacyAvailabilityProvider {

    override fun search(request: MedicineRequest): List<AuthoritativeAvailability> {
        require(request.medicineRequestId.isNotBlank())
        require(request.professionalId.isNotBlank())
        require(request.requestedProductText.isNotBlank())

        val firestore = firestoreProvider()
        val branches = firestore.collection("branches").get().get().documents
            .filter { isActiveBranch(it) }

        if (branches.isEmpty()) return emptyList()

        val normalizedTerms = tokenize(request.requestedProductText)

        return branches
            .mapNotNull { branch ->
                val pharmacyId = branch.getString("pharmacyId")
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: branch.getString("organizationId")
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null

                val branchId = branch.id.trim()
                if (branchId.isBlank()) return@mapNotNull null

                val inventory = firestore.collection("branch_inventory")
                    .whereEqualTo("branchId", branchId)
                    .get()
                    .get()
                    .documents

                buildAvailabilityForBranch(
                    pharmacyId = pharmacyId,
                    branchId = branchId,
                    branch = branch,
                    inventory = inventory,
                    requestedTerms = normalizedTerms
                )
            }
            .flatten()
    }

    private fun buildAvailabilityForBranch(
        pharmacyId: String,
        branchId: String,
        branch: DocumentSnapshot,
        inventory: List<DocumentSnapshot>,
        requestedTerms: Set<String>
    ): List<AuthoritativeAvailability> {
        val itemDocuments = inventory.filter { it.getString("entityType") != "INVENTORY_BATCH" }
        val batchDocuments = inventory.filter { it.getString("entityType") == "INVENTORY_BATCH" }

        return itemDocuments.mapNotNull { item ->
            val globalId = item.getString("globalId")?.trim().takeIf { !it.isNullOrBlank() }
                ?: return@mapNotNull null

            val displayName = listOf(
                item.getString("name"),
                item.getString("brand"),
                item.getString("dosage"),
                item.getString("unitForm")
            ).mapNotNull { it?.trim()?.takeIf(String::isNotBlank) }
                .joinToString(" ")

            val searchableText = listOf(
                item.getString("name"),
                item.getString("brand"),
                item.getString("dosage"),
                item.getString("unitForm"),
                item.getString("category"),
                item.getString("batchNumber")
            ).mapNotNull { it?.trim()?.takeIf(String::isNotBlank) }
                .joinToString(" ")
                .lowercase(Locale.ROOT)

            if (!matchesRequestedProduct(searchableText, requestedTerms)) return@mapNotNull null

            val itemStock = item.getLong("stockQuantity")?.toInt() ?: 0
            val itemUpdatedAt = item.getLong("lastUpdated")
                ?: item.getLong("updatedAt")
                ?: 0L

            val batches = batchDocuments.filter { batch ->
                val sameBranch = batch.getString("branchId") == branchId
                val hasGlobalId = batch.getString("globalId")?.isNotBlank() == true
                val sameParentGlobalId = batch.getString("inventoryItemGlobalId") == globalId
                val sameLegacyParentId = batch.getLong("inventoryItemId") == item.getLong("id")
                sameBranch && hasGlobalId && (sameParentGlobalId || sameLegacyParentId)
            }

            val activeBatches = batches.filter { batch ->
                val quantity = batch.getLong("stockQuantity")?.toInt() ?: 0
                val status = batch.getString("status")?.uppercase(Locale.ROOT) ?: ""
                val expiryDate = batch.getLong("expiryDate") ?: 0L
                quantity > 0 &&
                    status == "ACTIVE" &&
                    (expiryDate <= 0L || expiryDate > clock())
            }

            val availableQuantity = activeBatches.sumOf {
                it.getLong("stockQuantity")?.toInt() ?: 0
            }.coerceAtMost(itemStock.coerceAtLeast(0))

            if (availableQuantity <= 0) return@mapNotNull null

            val batchGlobalIds = activeBatches.mapNotNull {
                it.getString("globalId")?.trim()?.takeIf(String::isNotBlank)
            }.distinct()

            if (batchGlobalIds.isEmpty()) return@mapNotNull null

            val versions = activeBatches.mapNotNull { it.getLong("version") }
            val inventoryVersion = (versions + listOfNotNull(item.getLong("version")))
                .maxOrNull()

            // observedAt is source freshness, not query time. Using clock() here
            // would falsely make stale inventory appear freshly observed.
            val observedAt = maxOf(
                itemUpdatedAt,
                activeBatches.maxOfOrNull {
                    it.getLong("updatedAt") ?: it.getLong("lastUpdated") ?: 0L
                } ?: 0L
            )
            if (observedAt <= 0L) return@mapNotNull null

            AuthoritativeAvailability(
                pharmacyId = pharmacyId,
                branchId = branchId,
                productId = globalId,
                displayName = displayName.ifBlank { item.getString("name").orEmpty() },
                distanceMeters = null,
                availableQuantity = availableQuantity,
                inventoryItemGlobalId = globalId,
                inventoryBatchGlobalIds = batchGlobalIds,
                inventoryVersion = inventoryVersion,
                observedAt = observedAt,
                requiresConfirmation = true
            )
        }
    }

    private fun isActiveBranch(branch: DocumentSnapshot): Boolean =
        branch.exists() &&
            branch.id.isNotBlank() &&
            (branch.getBoolean("isActive") ?: true)

    private fun matchesRequestedProduct(
        searchableText: String,
        requestedTerms: Set<String>
    ): Boolean {
        if (requestedTerms.isEmpty()) return false
        return requestedTerms.all { term -> searchableText.contains(term) }
    }

    private fun tokenize(value: String): Set<String> =
        value.lowercase(Locale.ROOT)
            .split(Regex("[^a-z0-9]+"))
            .map { it.trim() }
            .filter { it.length >= 2 }
            .toSet()
}
