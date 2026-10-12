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
    val diagnosticError: String? = null,
    val profileReadStatus: String = "success",
    val membershipReadStatus: String = "success"
) {
    fun toDisplaySummary(): String {
        val profApp = when {
            profileReadStatus == "not found" -> "document not found"
            profileReadStatus != "success" -> "unknown (profile read $profileReadStatus)"
            profileApproved == true -> "approved"
            profileApproved == false -> "not approved"
            else -> "missing approval field"
        }
        val profSusp = when {
            profileReadStatus != "success" -> "unknown"
            profileSuspended == true -> "suspended"
            profileSuspended == false -> "active/not suspended"
            else -> "not specified"
        }
        val memApp = when {
            membershipReadStatus != "success" -> "unknown (membership read $membershipReadStatus)"
            membershipApproved == true -> "approved"
            membershipApproved == false -> "pending/unapproved"
            membershipExists -> "missing approval flag"
            else -> "not found"
        }
        val sb = StringBuilder()
        sb.append(originalError)
        sb.append("\n[Auth Diagnostic]")
        sb.append(" Op: ").append(operation)
        sb.append(" | Profile: ").append(profApp).append(", ").append(profSusp)
        sb.append(", rootBranchMatch=").append(if (profileReadStatus == "success") rootBranchMatch else "unknown")
        sb.append(" | Membership: exists=").append(if (membershipReadStatus == "success") membershipExists else "unknown")
        sb.append(", ").append(memApp)
        sb.append(", branchMatch=").append(if (membershipReadStatus == "success") membershipBranchMatch else "unknown")
        if (!diagnosticError.isNullOrBlank()) {
            sb.append(" (diagnostic query note: ").append(diagnosticError).append(")")
        }
        return sb.toString()
    }
}
