package com.example.ui.auth

import com.google.firebase.auth.FirebaseAuthException

/**
 * Maps Firebase authentication failures into safe, actionable user-facing messages.
 * Raw provider messages are never returned as the fallback because they may expose
 * implementation details and are not stable across SDK versions.
 */
object AuthErrorMapper {
    fun mapError(exception: Throwable?): String {
        if (exception == null) return "An unexpected error occurred. Please try again."
        if (exception is FirebaseAuthException) {
            mapFirebaseCode(exception.errorCode.lowercase())?.let { return it }
        }
        val msg = exception.localizedMessage ?: exception.message ?: ""
        return mapErrorMessage(msg)
    }

    private fun mapFirebaseCode(code: String): String? = when (code) {
        "user-not-found" -> "No registered staff account was found for this email address."
        "wrong-password", "invalid-credential" -> "Incorrect email or password. Please verify your credentials or reset your password."
        "email-already-in-use" -> "An account with this email address is already registered. Please sign in or use password reset."
        "invalid-email" -> "Please enter a valid email address."
        "weak-password" -> "Password is too weak. Please choose a stronger password."
        "network-request-failed" -> "Network connection unavailable. Please check your internet or Wi-Fi connection and retry."
        "too-many-requests" -> "Too many unsuccessful login attempts. Please wait a minute and try again."
        "user-disabled" -> "This user account has been disabled. Please contact your system administrator."
        "operation-not-allowed" -> "This sign-in method is not enabled. Please contact your system administrator."
        "invalid-api-key", "api-key-not-valid", "app-not-authorized" -> "The app's authentication configuration is invalid. Please contact your system administrator."
        else -> null
    }

    fun mapErrorMessage(rawMessage: String): String {
        val lower = rawMessage.lowercase()
        return when {
            lower.contains("user-not-found") || lower.contains("there is no user record") -> "No registered staff account was found for this email address."
            lower.contains("wrong-password") || lower.contains("invalid-credential") || lower.contains("invalid password") -> "Incorrect email or password. Please verify your credentials or reset your password."
            lower.contains("email-already-in-use") || lower.contains("email already exists") -> "An account with this email address is already registered. Please sign in or use password reset."
            lower.contains("invalid-email") -> "Please enter a valid email address."
            lower.contains("weak-password") -> "Password is too weak. Please choose a stronger password."
            lower.contains("network-request-failed") || lower.contains("unable to resolve host") || lower.contains("timeout") -> "Network connection unavailable. Please check your internet or Wi-Fi connection and retry."
            lower.contains("too-many-requests") -> "Too many unsuccessful login attempts. Please wait a minute and try again."
            lower.contains("user-disabled") -> "This user account has been disabled. Please contact your system administrator."
            lower.contains("operation-not-allowed") -> "This sign-in method is not enabled. Please contact your system administrator."
            lower.contains("invalid-api-key") || lower.contains("api key not valid") || lower.contains("app-not-authorized") -> "The app's authentication configuration is invalid. Please contact your system administrator."
            lower.contains("code 10") || lower.contains("developer_error") -> "Google Sign-In configuration error (Code 10). Please contact your system administrator."
            lower.contains("code 12500") -> "Google Sign-In failed (Code 12500). Please retry or contact your system administrator."
            else -> "Authentication operation could not be completed. Please check your connection and retry."
        }
    }
}
