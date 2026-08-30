package com.example.data.ai

/**
 * Distinguishes authoritative facts from evidence and AI interpretation.
 */
object AIEvidenceContext {

    const val INSUFFICIENT_EVIDENCE = "INSUFFICIENT_EVIDENCE"
    const val AUTHORITATIVE_VERIFIED = "AUTHORITATIVE_VERIFIED"
    const val HEURISTIC_DERIVED = "HEURISTIC_DERIVED"

    /**
     * Checks if sufficient factual information exists for clinical briefing generation.
     */
    fun evaluateBriefingEvidence(context: AIExpiryBriefingContext): EvidenceEvaluation {
        val missingFields = mutableListOf<String>()
        if (context.name.isBlank()) missingFields.add("name")
        if (context.category.isBlank()) missingFields.add("category")
        if (context.dosage.isBlank()) missingFields.add("dosage")

        return if (missingFields.isNotEmpty()) {
            EvidenceEvaluation(
                isSufficient = false,
                status = INSUFFICIENT_EVIDENCE,
                missingEvidence = missingFields,
                evidenceHash = "HASH_EMPTY"
            )
        } else {
            val contentToHash = "${context.name}|${context.brand}|${context.category}|${context.dosage}|${context.unitForm}"
            val hash = "EVID_${Integer.toHexString(contentToHash.hashCode()).uppercase()}"
            EvidenceEvaluation(
                isSufficient = true,
                status = AUTHORITATIVE_VERIFIED,
                missingEvidence = emptyList(),
                evidenceHash = hash
            )
        }
    }
}

data class EvidenceEvaluation(
    val isSufficient: Boolean,
    val status: String,
    val missingEvidence: List<String>,
    val evidenceHash: String
)
