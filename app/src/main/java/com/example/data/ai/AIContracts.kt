package com.example.data.ai

import com.squareup.moshi.JsonClass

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
 * AI output is non-authoritative and requires human acceptance for clinical or operational actions.
 */
enum class AIReviewStatus {
    PENDING_REVIEW,
    APPROVED,
    REJECTED,
    EDITED
}

/**
 * Strongly-typed proposal envelope for all AI generated outputs.
 * Enforces auditability, provenance, model/prompt version tracking, and branch isolation.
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
    val evidenceReferences: List<String>,
    val payload: T,
    val confidence: Float,
    val validationStatus: AIValidationStatus,
    val rejectionReason: String? = null,
    val reviewStatus: AIReviewStatus = AIReviewStatus.PENDING_REVIEW,
    val reviewedByUid: String? = null,
    val reviewedAt: Long? = null
)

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
 * Avoids serializing entire Room database entities.
 */
data class AIOperationalContext(
    val branchId: Int,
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
    val itemId: Int,
    val itemGlobalId: String,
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
 * Minimal inventory fact with zero sensitive credentials.
 */
data class MinimalInventoryFact(
    val id: Int,
    val name: String,
    val dosage: String,
    val unitForm: String,
    val stockQuantity: Int,
    val isLowStock: Boolean,
    val isFastMoving: Boolean
)

/**
 * Pseudonymized customer refill fact.
 * Strips real customer names, phone numbers, addresses, and NIN/BVN identifiers.
 */
data class PseudonymizedRefillFact(
    val pseudonymId: String, // e.g. "PT_01"
    val medicationName: String,
    val refillDueDateFormatted: String,
    val daysUntilRefill: Int
)

/**
 * In-memory bidirectional pseudonym mapping to prevent PII transmission to external LLMs.
 */
data class PatientPseudonymMap(
    val forward: Map<Int, String>, // customerId -> "PT_01"
    val reverse: Map<String, Int>  // "PT_01" -> customerId
)
