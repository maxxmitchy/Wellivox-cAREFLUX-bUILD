package com.example.ui.auth

/**
 * Maps raw Firebase exceptions or system error messages into friendly,
 * operational, and actionable explanations for pharmacy staff.
 */
object AuthErrorMapper {

    fun mapError(exception: Throwable?): String {
        if (exception == null) return "An unexpected error occurred. Please try again."
        val msg = exception.localizedMessage ?: exception.message ?: ""
        return mapErrorMessage(msg)
    }

    fun mapErrorMessage(rawMessage: String): String {
        val lower = rawMessage.lowercase()
        return when {
            lower.contains("user-not-found") || lower.contains("there is no user record") ->
                "No registered staff account found for this email address. Please check your spelling or sign up."
            lower.contains("wrong-password") || lower.contains("invalid-credential") || lower.contains("invalid password") ->
                "Incorrect email or password. Please verify your credentials or reset your password."
            lower.contains("email-already-in-use") || lower.contains("email already exists") ->
                "An account with this email address is already registered. Please sign in or use password reset."
            lower.contains("invalid-email") ->
                "Please enter a valid email address (e.g., pharmacist@pharmacy.com)."
            lower.contains("weak-password") ->
                "Password must be at least 6 characters long with letters and numbers."
            lower.contains("network-request-failed") || lower.contains("unable to resolve host") || lower.contains("timeout") ->
                "Network connection unavailable. Please check your internet or Wi-Fi connection and retry."
            lower.contains("too-many-requests") ->
                "Too many unsuccessful login attempts. For security, please wait a minute and try again."
            lower.contains("user-disabled") ->
                "This user account has been disabled by an administrator. Please contact your supervisor."
            lower.contains("operation-not-allowed") ->
                "Sign-in method is currently not enabled. Please contact your system administrator."
            lower.contains("code 10") || lower.contains("developer_error") ->
                "Google Sign-In configuration error (Code 10). Device SHA-1 fingerprint needs verification in Firebase Console."
            lower.contains("code 12500") ->
                "Google Sign-In cancelled or failed (Code 12500). Please ensure Google Sign-In is enabled."
            else ->
                if (rawMessage.length > 120) {
                    "Authentication operation could not be completed. Please check your connection and retry."
                } else {
                    rawMessage
                }
        }
    }
}
