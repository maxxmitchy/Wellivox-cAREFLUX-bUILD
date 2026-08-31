package com.example.data.ai

import com.squareup.moshi.JsonClass
import java.util.UUID

/**
 * Task types supported by the Careflux AI / Assistance domain.
 */
enum class AITaskType {
    OPERATIONAL_INSIGHTS,
    PHARMACIST_BRIEFING,
    REFILL_OUTBOUND_DRAFT,
    HEALTH_CAROUSEL
}

/**
 * Deterministic validation status of an AI proposal.
 */
enum class AIValidationStatus {
    UNVALIDATED,
    VALIDATED,
    REJECTED
}

/**
 * Human review status of an AI proposal.
 * AI output is strictly non-authoritative and requires human acceptance for clinical or operational actions.
 */
enum class AIReviewStatus {
    PENDING_REVIEW,
    APPROVED,
    REJECTED,
    EDITED
}

/**
 * Evidence completeness assessment.
 */
enum class EvidenceCompleteness {
    COMPLETE,
    PARTIAL,
    INSUFFICIENT_EVIDENCE
}

/**
 * Deterministic evidence reference resolving against local authorized data sources.
 */
@JsonClass(generateAdapter = true)
data class EvidenceReference(
    val evidenceId: String,
    val sourceType: String, // e.g. "LOCAL_INVENTORY", "LOCAL_REFILL", "CLINICAL_DDI_ENGINE", "LOCAL_BRANCH_CONTEXT"
    val sourceRecordId: String, // e.g. "ITEM_001", "PT_001", "BRANCH_1"
    val contentHash: String,
    val branchId: Int
)

/**
 * Structured clinical interaction claim emitted by AI or deterministic engine.
 */
@JsonClass(generateAdapter = true)
data class ClinicalInteractionClaim(
    val interactingDrugOrClass: String,
    val severity: String = "Severe Warning",
    val description: String,
    val isSafeToCombine: Boolean = false
)

/**
 * Structured pseudonymized refill candidate fact.
 */
@JsonClass(generateAdapter = true)
data class PseudonymizedRefillCandidate(
    val pseudonymId: String, // e.g. "PT_001"
    val medicationName: String,
    val daysUntilRefill: Int,
    val refillDueDateFormatted: String
)

/**
 * Structured typed payload for Near-Expiry Pharmacist Clinical Briefing & Refill Draft Assistant.
 * Combines clinical context, FEFO stock metrics, matched refill candidates, and patient-friendly draft.
 */
@JsonClass(generateAdapter = true)
data class NearExpiryBriefingPayload(
    val productName: String,
    val brandName: String = "",
    val batchNumber: String = "",
    val daysUntilExpiry: Long = 0L,
    val expiryDateFormatted: String = "",
    val stockQuantity: Int = 0,
    val estimatedLossValue: Double = 0.0,
    val refillCandidateCount: Int = 0,
    val refillCandidates: List<PseudonymizedRefillCandidate> = emptyList(),
    val ddiStatus: String = "CLEAR", // "CLEAR", "WARNING", "MONITOR"
    val contraindications: List<String> = emptyList(),
    val interactionClaims: List<ClinicalInteractionClaim> = emptyList(),
    val counsellingPoints: List<String> = emptyList(),
    val followUpQuestions: List<String> = emptyList(),
    val evidenceReferences: List<String> = emptyList(),
    val evidenceGaps: List<String> = emptyList(),
    val patientMessageDraft: String = "",
    val markdownPresentation: String = "",
    val isAiGenerated: Boolean = true
)

/**
 * Structured machine-readable clinical briefing proposal.
 * Completely eliminates free-form prose as the authoritative clinical object.
 */
@JsonClass(generateAdapter = true)
data class ClinicalBriefingProposalData(
    val productName: String,
    val brandName: String = "",
    val activeIngredients: List<String> = emptyList(),
    val drugClasses: List<String> = emptyList(),
    val mainClinicalUses: List<String> = emptyList(),
    val contraindicatedConditions: List<String> = emptyList(),
    val contraindicatedDrugsOrClasses: List<String> = emptyList(),
    val interactionClaims: List<ClinicalInteractionClaim> = emptyList(),
    val counsellingPoints: List<String> = emptyList(),
    val markdownPresentation: String = "",
    val evidenceReferences: List<String> = emptyList()
)

/**
 * Strongly-typed proposal envelope for all AI generated outputs.
 * Enforces immutability of approved/rejected revisions, provenance, version tracking, and branch isolation.
 */
@JsonClass(generateAdapter = true)
data class AIProposal<T>(
    val proposalId: String,
    val taskType: AITaskType,
    val modelProvider: String,
    val modelVersion: String,
    val promptVersion: String,
    val branchId: Int,
    val createdAt: Long,
    val contextFingerprint: String,
    val evidenceReferences: List<EvidenceReference>,
    val payload: T,
    val confidence: Float? = null, // DEFECT 6: Nullable, not hardcoded/fabricated
    val validationStatus: AIValidationStatus,
    val evidenceCompleteness: EvidenceCompleteness = EvidenceCompleteness.COMPLETE,
    val rejectionReason: String? = null,
    val reviewStatus: AIReviewStatus = AIReviewStatus.PENDING_REVIEW,
    val reviewedByUid: String? = null,
    val reviewedAt: Long? = null,
    val revisionNumber: Int = 1,
    val parentProposalId: String? = null
) {
    /**
     * Enforces deterministic lifecycle transitions.
     * Approved or Rejected proposals are immutable.
     */
    fun approve(reviewerUid: String, timestamp: Long = System.currentTimeMillis()): AIProposal<T> {
        require(reviewStatus == AIReviewStatus.PENDING_REVIEW || reviewStatus == AIReviewStatus.EDITED) {
            "Illegal lifecycle transition: Cannot approve proposal in state $reviewStatus"
        }
        require(reviewerUid.isNotBlank()) { "Reviewer UID is required for approval." }
        return this.copy(
            reviewStatus = AIReviewStatus.APPROVED,
            reviewedByUid = reviewerUid,
            reviewedAt = timestamp
        )
    }

    fun reject(reviewerUid: String, reason: String, timestamp: Long = System.currentTimeMillis()): AIProposal<T> {
        require(reviewStatus == AIReviewStatus.PENDING_REVIEW || reviewStatus == AIReviewStatus.EDITED) {
            "Illegal lifecycle transition: Cannot reject proposal in state $reviewStatus"
        }
        require(reviewerUid.isNotBlank()) { "Reviewer UID is required for rejection." }
        return this.copy(
            reviewStatus = AIReviewStatus.REJECTED,
            reviewedByUid = reviewerUid,
            reviewedAt = timestamp,
            rejectionReason = reason
        )
    }

    fun createRevision(editedPayload: T, editorUid: String, timestamp: Long = System.currentTimeMillis()): AIProposal<T> {
        require(reviewStatus != AIReviewStatus.APPROVED) {
            "Approved proposal is immutable. Create a new independent proposal revision rather than mutating approved state."
        }
        return this.copy(
            proposalId = "PROP_REV_${revisionNumber + 1}_${UUID.randomUUID()}",
            payload = editedPayload,
            reviewStatus = AIReviewStatus.EDITED,
            reviewedByUid = editorUid,
            reviewedAt = timestamp,
            revisionNumber = revisionNumber + 1,
            parentProposalId = this.proposalId
        )
    }
}

/**
 * Result wrapper from AI providers.
 */
sealed class AIProviderResult<out T> {
    data class Success<out T>(
        val data: T,
        val model: String,
        val promptVersion: String,
        val latencyMs: Long,
        val evidenceReferences: List<String> = emptyList()
    ) : AIProviderResult<T>()

    data class Fallback<out T>(
        val data: T,
        val reason: String,
        val model: String = "DeterministicFallback"
    ) : AIProviderResult<T>()

    data class Error(
        val code: String,
        val message: String,
        val isRetryable: Boolean = false
    ) : AIProviderResult<Nothing>()
}

/**
 * Minimal typed context for Operational Insights generation.
 * Avoids serializing entire Room database entities or database primary keys.
 */
data class AIOperationalContext(
    val branchId: Int,
    val contextFingerprint: String,
    val totalInventoryCount: Int,
    val lowStockItems: List<MinimalInventoryFact>,
    val customerCount: Int,
    val pseudonymizedRefills: List<PseudonymizedRefillFact>,
    val isMorningWindow: Boolean,
    val isEveningWindow: Boolean,
    val isAfternoonRestockWindow: Boolean
)

/**
 * Minimal typed context for Expiry / Pharmacist Briefing.
 */
data class AIExpiryBriefingContext(
    val branchId: Int,
    val opaqueItemId: String,
    val contextFingerprint: String,
    val name: String,
    val brand: String,
    val category: String,
    val dosage: String,
    val unitForm: String,
    val stockQuantity: Int,
    val price: Double,
    val isNearExpiry: Boolean,
    val daysUntilExpiry: Long
)

/**
 * Minimal typed context for Near-Expiry Pharmacist Clinical Briefing & Refill Draft Assistant.
 * Preserves batch precision, FEFO metrics, matched customer refill context, and authoritative DDI results.
 */
data class AINearExpiryBriefingContext(
    val branchId: Int,
    val opaqueItemId: String,
    val contextFingerprint: String,
    val productName: String,
    val brandName: String,
    val category: String,
    val dosage: String,
    val unitForm: String,
    val batchNumber: String,
    val stockQuantity: Int,
    val price: Double,
    val daysUntilExpiry: Long,
    val expiryDateFormatted: String,
    val refillCandidates: List<PseudonymizedRefillCandidate>,
    val ddiStatus: String, // "CLEAR", "WARNING", "NONE"
    val knownContraindications: List<String>
)

/**
 * Minimal inventory fact with zero sensitive credentials or direct database PKs.
 */
data class MinimalInventoryFact(
    val opaqueId: String, // e.g. "ITEM_001"
    val name: String,
    val dosage: String,
    val unitForm: String,
    val stockQuantity: Int,
    val isLowStock: Boolean,
    val isFastMoving: Boolean
)

/**
 * Pseudonymized customer refill fact.
 * Strict field allowlist: strips real customer names, phone numbers, email addresses, and NIN/BVN identifiers.
 */
data class PseudonymizedRefillFact(
    val pseudonymId: String, // e.g. "PT_001"
    val medicationName: String,
    val refillDueDateFormatted: String,
    val daysUntilRefill: Int
)

/**
 * In-memory bidirectional pseudonym mapping to prevent PII transmission to external LLMs.
 */
data class PatientPseudonymMap(
    val forward: Map<Int, String>, // customerId -> "PT_001"
    val reverse: Map<String, Int>  // "PT_001" -> customerId
)

/**
 * Local mapping for opaque inventory references.
 */
data class InventoryOpaqueMap(
    val forward: Map<Int, String>, // itemId -> "ITEM_001"
    val reverse: Map<String, Int>  // "ITEM_001" -> itemId
)
