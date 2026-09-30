package com.careflux.backend.migration

import com.careflux.backend.professional.FirebaseAdminFirestore
import java.util.UUID

/**
 * One-time, idempotent migration that establishes an explicit pharmacy resource
 * for legacy branch documents that predate pharmacy identity separation.
 *
 * Default mode is DRY RUN. Set CAREFLUX_PHARMACY_IDENTITY_MIGRATION=APPLY to
 * perform the atomic Firestore writes.
 */
fun main() {
    val firestore = FirebaseAdminFirestore.get()
    val branches = firestore.collection("branches").get().get().documents

    data class MigrationPlan(
        val branchId: String,
        val pharmacyId: String,
        val name: String,
        val createdBy: String
    )

    val plans = branches.mapNotNull { branch ->
        val branchId = branch.id.trim()
        if (branchId.isBlank() || !branch.exists()) return@mapNotNull null

        val existingPharmacyId = branch.getString("pharmacyId")
            ?.trim()
            ?.takeIf { it.isNotBlank() }

        if (existingPharmacyId != null) return@mapNotNull null

        val name = branch.getString("name")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: error("Branch $branchId has no valid name; refusing migration.")

        val createdBy = branch.getString("createdBy")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: error("Branch $branchId has no valid createdBy; refusing migration.")

        MigrationPlan(
            branchId = branchId,
            pharmacyId = UUID.randomUUID().toString(),
            name = name,
            createdBy = createdBy
        )
    }

    println("=== FIRESTORE PHARMACY IDENTITY MIGRATION ===")
    println("branchesScanned=${branches.size}")
    println("branchesNeedingMigration=${plans.size}")

    plans.forEach {
        println("branch=${it.branchId} pharmacyId=${it.pharmacyId}")
    }

    if (plans.isEmpty()) {
        println("No legacy branches require migration.")
        println("=== END MIGRATION ===")
        return
    }

    val mode = System.getenv("CAREFLUX_PHARMACY_IDENTITY_MIGRATION").orEmpty().trim()
    if (mode != "APPLY") {
        println("DRY RUN ONLY. Set CAREFLUX_PHARMACY_IDENTITY_MIGRATION=APPLY to commit.")
        println("=== END MIGRATION ===")
        return
    }

    plans.chunked(400).forEach { chunk ->
        val batch = firestore.batch()

        chunk.forEach { plan ->
            val branchRef = firestore.collection("branches").document(plan.branchId)
            val pharmacyRef = firestore.collection("pharmacies").document(plan.pharmacyId)

            batch.set(
                pharmacyRef,
                mapOf(
                    "id" to plan.pharmacyId,
                    "name" to plan.name,
                    "createdBy" to plan.createdBy,
                    "primaryBranchId" to plan.branchId,
                    "branchIds" to listOf(plan.branchId),
                    "isActive" to true,
                    "createdAt" to System.currentTimeMillis(),
                    "updatedAt" to System.currentTimeMillis(),
                    "migrationSource" to "legacy_branch_identity_v1"
                )
            )

            batch.update(
                branchRef,
                mapOf(
                    "pharmacyId" to plan.pharmacyId,
                    "updatedAt" to System.currentTimeMillis()
                )
            )
        }

        batch.commit().get()
        println("committedBatchSize=${chunk.size}")
    }

    println("Migration applied successfully.")
    println("=== END MIGRATION ===")
}