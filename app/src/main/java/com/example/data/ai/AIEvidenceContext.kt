package com.example.data.ai

import com.example.data.InventoryItem
import java.security.MessageDigest

/**
 * Deterministic Evidence Boundary and Provenance Validator.
 * Every emitted evidence reference must resolve against verified local objects in the active branch.
 */
object AIEvidenceContext {

    const val INSUFFICIENT_EVIDENCE = "INSUFFICIENT_EVIDENCE"
    const val AUTHORITATIVE_VERIFIED = "AUTHORITATIVE_VERIFIED"
    const val HEURISTIC_DERIVED = "HEURISTIC_DERIVED"

    /**
     * Computes a SHA-256 fingerprint for a string payload.
     */
    fun computeSha256(input: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * Builds verified evidence references for operational context.
     */
    fun buildOperationalEvidence(
        branchId: Int,
        inventory: List<InventoryItem>,
        pseudonymMap: PatientPseudonymMap,
        itemOpaqueMap: InventoryOpaqueMap
    ): List<EvidenceReference> {
        val references = mutableListOf<EvidenceReference>()

        // 1. Branch level evidence
        val branchContent = "BRANCH_$branchId|ITEMS_${inventory.size}|CUSTOMERS_${pseudonymMap.forward.size}"
        references.add(
            EvidenceReference(
                evidenceId = "EVID_BRANCH_${branchId}_${computeSha256(branchContent).take(8)}",
                sourceType = "LOCAL_BRANCH_CONTEXT",
                sourceRecordId = "BRANCH_$branchId",
                contentHash = computeSha256(branchContent),
                branchId = branchId
            )
        )

        // 2. Low stock item evidence
        inventory.filter { it.isLowStock || it.stockQuantity <= 5 }.forEach { item ->
            val opaqueId = itemOpaqueMap.forward[item.id] ?: "ITEM_UNKNOWN"
            val itemContent = "${item.id}|${item.name}|${item.stockQuantity}|${item.isLowStock}"
            references.add(
                EvidenceReference(
                    evidenceId = "EVID_ITEM_${opaqueId}_${computeSha256(itemContent).take(8)}",
                    sourceType = "LOCAL_INVENTORY",
                    sourceRecordId = opaqueId,
                    contentHash = computeSha256(itemContent),
                    branchId = branchId
                )
            )
        }

        // 3. Customer refill evidence
        pseudonymMap.forward.forEach { (_, pseudonym) ->
            val custContent = "CUST|$pseudonym|BRANCH_$branchId"
            references.add(
                EvidenceReference(
                    evidenceId = "EVID_REFILL_${pseudonym}_${computeSha256(custContent).take(8)}",
                    sourceType = "LOCAL_REFILL",
                    sourceRecordId = pseudonym,
                    contentHash = computeSha256(custContent),
                    branchId = branchId
                )
            )
        }

        return references
    }

    /**
     * Checks if sufficient factual information exists for clinical briefing generation.
     */
    fun evaluateBriefingEvidence(
        context: AIExpiryBriefingContext,
        item: InventoryItem
    ): EvidenceEvaluation {
        val missingFields = mutableListOf<String>()
        if (context.name.isBlank()) missingFields.add("name")
        if (context.category.isBlank()) missingFields.add("category")
        if (context.dosage.isBlank()) missingFields.add("dosage")

        return if (missingFields.isNotEmpty()) {
            EvidenceEvaluation(
                isSufficient = false,
                status = INSUFFICIENT_EVIDENCE,
                missingEvidence = missingFields,
                evidenceReference = null
            )
        } else {
            val contentToHash = "${context.branchId}|${context.opaqueItemId}|${context.name}|${context.brand}|${context.category}|${context.dosage}|${context.unitForm}|${context.stockQuantity}"
            val hash = computeSha256(contentToHash)
            val evidenceRef = EvidenceReference(
                evidenceId = "EVID_MED_${context.opaqueItemId}_${hash.take(8)}",
                sourceType = "LOCAL_INVENTORY",
                sourceRecordId = context.opaqueItemId,
                contentHash = hash,
                branchId = context.branchId
            )
            EvidenceEvaluation(
                isSufficient = true,
                status = AUTHORITATIVE_VERIFIED,
                missingEvidence = emptyList(),
                evidenceReference = evidenceRef
            )
        }
    }

    /**
     * Builds verified evidence references for Near-Expiry Pharmacist Clinical Briefing & Refill Draft Assistant.
     * Reconciles inventory, batch expiry, matched customer refills, and deterministic DDI facts.
     */
    fun buildNearExpiryEvidence(
        context: AINearExpiryBriefingContext,
        item: InventoryItem
    ): Pair<List<EvidenceReference>, List<String>> {
        val references = mutableListOf<EvidenceReference>()
        val evidenceGaps = mutableListOf<String>()

        // 1. Local inventory fact
        val invContent = "INV|${context.branchId}|${context.opaqueItemId}|${context.productName}|${context.dosage}|${context.stockQuantity}"
        val invHash = computeSha256(invContent)
        references.add(
            EvidenceReference(
                evidenceId = "EVID_INV_${context.opaqueItemId}_${invHash.take(8)}",
                sourceType = "LOCAL_INVENTORY",
                sourceRecordId = context.opaqueItemId,
                contentHash = invHash,
                branchId = context.branchId
            )
        )

        // 2. Batch & Expiry Fact
        val batchStr = context.batchNumber.ifBlank { "NO_BATCH" }
        val batchContent = "BATCH|${context.branchId}|${context.opaqueItemId}|$batchStr|${context.daysUntilExpiry}|${context.expiryDateFormatted}"
        val batchHash = computeSha256(batchContent)
        references.add(
            EvidenceReference(
                evidenceId = "EVID_BATCH_${batchStr.take(12)}_${batchHash.take(8)}",
                sourceType = "LOCAL_BATCH_EXPIRY",
                sourceRecordId = batchStr,
                contentHash = batchHash,
                branchId = context.branchId
            )
        )

        // 3. Customer Refill Facts
        context.refillCandidates.forEach { candidate ->
            val refillContent = "REFILL|${candidate.pseudonymId}|${candidate.medicationName}|${candidate.daysUntilRefill}|${candidate.refillDueDateFormatted}"
            val refillHash = computeSha256(refillContent)
            references.add(
                EvidenceReference(
                    evidenceId = "EVID_REFILL_${candidate.pseudonymId}_${refillHash.take(8)}",
                    sourceType = "LOCAL_REFILL_RECORD",
                    sourceRecordId = candidate.pseudonymId,
                    contentHash = refillHash,
                    branchId = context.branchId
                )
            )
        }

        // 4. Clinical DDI Engine Screening Fact
        val ddiContent = "DDI|${context.productName}|${context.ddiStatus}|${context.knownContraindications.joinToString(",")}"
        val ddiHash = computeSha256(ddiContent)
        references.add(
            EvidenceReference(
                evidenceId = "EVID_DDI_${context.opaqueItemId}_${ddiHash.take(8)}",
                sourceType = "CLINICAL_DDI_ENGINE",
                sourceRecordId = "DDI_${context.opaqueItemId}",
                contentHash = ddiHash,
                branchId = context.branchId
            )
        )

        // Explicit Evidence Gaps Analysis
        if (context.dosage.isBlank() || context.dosage.equals("dosage", ignoreCase = true)) {
            evidenceGaps.add("Authoritative clinical dosing protocol not established locally for ${context.productName}.")
        }
        if (context.batchNumber.isBlank() || context.batchNumber.startsWith("BATCH_DEFAULT")) {
            evidenceGaps.add("Batch identity missing or unverified on physical packaging.")
        }
        if (context.refillCandidates.isEmpty()) {
            evidenceGaps.add("No active customer refill records matched to this medication in active branch.")
        }

        return Pair(references, evidenceGaps)
    }

    /**
     * Verifies that emitted evidence reference IDs resolve against known local evidence for this branch.
     * Rejects unknown, fabricated, cross-branch, or hash-mismatched evidence references.
     */
    fun verifyEvidenceReferences(
        emittedRefIds: List<String>,
        verifiedEvidence: List<EvidenceReference>,
        expectedBranchId: Int,
        expectedContentHashes: Map<String, String>? = null
    ): EvidenceVerificationResult {
        val verifiedMap = verifiedEvidence.associateBy { it.evidenceId }
        val invalidRefs = mutableListOf<String>()

        emittedRefIds.forEach { refId ->
            val match = verifiedMap[refId]
            if (match == null) {
                invalidRefs.add(refId)
            } else if (match.branchId != expectedBranchId) {
                invalidRefs.add("$refId (CROSS-BRANCH: ${match.branchId} != $expectedBranchId)")
            } else if (expectedContentHashes != null && expectedContentHashes.containsKey(refId)) {
                val expectedHash = expectedContentHashes[refId]
                if (match.contentHash != expectedHash) {
                    invalidRefs.add("$refId (HASH_MISMATCH: ${match.contentHash} != $expectedHash)")
                }
            }
        }

        return if (invalidRefs.isEmpty()) {
            EvidenceVerificationResult.Valid(verifiedEvidence)
        } else {
            EvidenceVerificationResult.Invalid(
                reason = "Fabricated, unknown, cross-branch, or corrupted evidence references detected: ${invalidRefs.joinToString()}"
            )
        }
    }
}

data class EvidenceEvaluation(
    val isSufficient: Boolean,
    val status: String,
    val missingEvidence: List<String>,
    val evidenceReference: EvidenceReference?
)

sealed class EvidenceVerificationResult {
    data class Valid(val verifiedReferences: List<EvidenceReference>) : EvidenceVerificationResult()
    data class Invalid(val reason: String) : EvidenceVerificationResult()
}
