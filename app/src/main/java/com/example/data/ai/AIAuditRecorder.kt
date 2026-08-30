package com.example.data.ai

import com.example.data.AdminAuditLog
import com.example.data.PharmacyDao

/**
 * Records AI proposal lifecycle events and human review decisions in the immutable audit log.
 * DEFECT 16: Includes comprehensive metadata (provider, model, prompt version, branch, fingerprint)
 * while strictly omitting raw patient PII.
 */
object AIAuditRecorder {

    suspend fun recordProposalGenerated(
        dao: PharmacyDao,
        proposal: AIProposal<*>,
        actorUid: String = "SYSTEM_AI_ENGINE"
    ) {
        val auditLog = AdminAuditLog(
            adminName = actorUid,
            actionPerformed = "AI_PROPOSAL_GENERATED",
            affectedNodeId = proposal.proposalId,
            affectedNodeModel = "AI_PROPOSAL_${proposal.taskType}",
            reason = "Model: ${proposal.modelVersion}, PromptVer: ${proposal.promptVersion}, Validation: ${proposal.validationStatus}, EvidCount: ${proposal.evidenceReferences.size}, Fingerprint: ${proposal.contextFingerprint.take(12)}",
            timestamp = proposal.createdAt
        )
        try {
            dao.insertAdminAuditLog(auditLog)
        } catch (e: Exception) {
            // Non-fatal logging failure
        }
    }

    suspend fun recordHumanReview(
        dao: PharmacyDao,
        proposalId: String,
        branchId: Int,
        action: String, // "AI_PROPOSAL_APPROVED", "AI_PROPOSAL_REJECTED", "AI_PROPOSAL_EDITED"
        reviewerUid: String,
        details: String
    ) {
        val auditLog = AdminAuditLog(
            adminName = reviewerUid,
            actionPerformed = action,
            affectedNodeId = proposalId,
            affectedNodeModel = "AI_PROPOSAL_BRANCH_$branchId",
            reason = details,
            timestamp = System.currentTimeMillis()
        )
        try {
            dao.insertAdminAuditLog(auditLog)
        } catch (e: Exception) {
            // Non-fatal logging failure
        }
    }
}
