package com.example.ui

/**
 * Diagnostic payload captured when branch-switching or branch-context authorization fails.
 * Captures minimal, safe authorization state for on-screen diagnostic inspection in the
 * Connect Your Pharmacy screen without exposing sensitive identities (UID, email, tokens,
 * or raw Firestore documents).
 */
data class BranchAuthDiagnostic(
    val operation: String,
    val profileApproved: Boolean?,
    val profileSuspended: Boolean?,
    val rootBranchMatch: Boolean,
    val membershipExists: Boolean,
    val membershipApproved: Boolean?,
    val membershipBranchMatch: Boolean,
    val originalError: String,
    val diagnosticError: String? = null
) {
    fun toDisplaySummary(): String {
        val profApp = when (profileApproved) {
            true -> "approved"
            false -> "not approved"
            null -> "missing"
        }
        val profSusp = when (profileSuspended) {
            true -> "suspended"
            false -> "active/not suspended"
            null -> "not specified"
        }
        val memApp = when (membershipApproved) {
            true -> "approved"
            false -> "pending/unapproved"
            null -> if (membershipExists) "missing flag" else "not found"
        }
        val sb = StringBuilder()
        sb.append(originalError)
        sb.append("\n[Auth Diagnostic]")
        sb.append(" Op: ").append(operation)
        sb.append(" | Profile: ").append(profApp).append(", ").append(profSusp)
        sb.append(", rootBranchMatch=").append(rootBranchMatch)
        sb.append(" | Membership: exists=").append(membershipExists)
        sb.append(", ").append(memApp)
        sb.append(", branchMatch=").append(membershipBranchMatch)
        if (!diagnosticError.isNullOrBlank()) {
            sb.append(" (diagnostic query note: ").append(diagnosticError).append(")")
        }
        return sb.toString()
    }
}
