package com.example.ui.auth

import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException

/**
 * Maps Firebase authentication failures into safe, actionable user-facing messages.
 * Raw provider messages are never returned as the fallback because they may expose
 * implementation details and are not stable across SDK versions.
 */
object AuthErrorMapper {
    fun mapError(exception: Throwable?): String {
        if (exception == null) return "An unexpected error occurred. Please try again."

        // Direct typed exceptions from Firebase Auth Android SDK
        when (exception) {
            is FirebaseAuthInvalidCredentialsException -> {
                // If the error code specifies an invalid email format vs password
                val code = exception.errorCode?.lowercase()?.removePrefix("error_")?.replace('_', '-')
                if (code == "invalid-email") {
                    return "Please enter a valid email address."
                }
                return "Incorrect email or password. Please verify your credentials or reset your password."
            }
            is FirebaseAuthInvalidUserException -> {
                val code = exception.errorCode?.lowercase()?.removePrefix("error_")?.replace('_', '-')
                if (code == "user-disabled") {
                    return "This user account has been disabled. Please contact your system administrator."
                }
                return "No registered staff account was found for this email address."
            }
            is FirebaseAuthUserCollisionException -> {
                return "An account with this email address is already registered. Please sign in or use password reset."
            }
            is FirebaseAuthWeakPasswordException -> {
                return "Password is too weak. Please choose a stronger password."
            }
        }

        // Generic FirebaseAuthException with errorCode
        if (exception is FirebaseAuthException) {
            mapFirebaseCode(exception.errorCode)?.let { return it }
        }

        // Also inspect cause if wrapped
        val cause = exception.cause
        if (cause is FirebaseAuthException) {
            mapFirebaseCode(cause.errorCode)?.let { return it }
        }

        if (hasNetworkFailure(exception)) {
            return "Network connection unavailable. Please check your internet or Wi-Fi connection and retry."
        }

        val msg = exception.localizedMessage ?: exception.message ?: ""
        return mapErrorMessage(msg)
    }

    /**
     * Authentication transport failures are often wrapped (for example by Tasks or
     * coroutine adapters). Inspect the complete cause chain and avoid looping if a
     * malformed exception graph contains a cycle.
     */
    private fun hasNetworkFailure(exception: Throwable): Boolean {
        val visited = java.util.Collections.newSetFromMap(
            java.util.IdentityHashMap<Throwable, Boolean>()
        )
        var current: Throwable? = exception

        while (current != null && visited.add(current)) {
            if (current is java.io.IOException || isNetworkMessage(current.localizedMessage ?: current.message.orEmpty())) {
                return true
            }
            current = current.cause
        }
        return false
    }

    private fun isNetworkMessage(rawMessage: String): Boolean {
        val lower = rawMessage.lowercase()
        return lower.contains("network-request-failed") ||
            lower.contains("unable to resolve host") ||
            lower.contains("timeout") ||
            lower.contains("network error") ||
            lower.contains("unreachable host") ||
            lower.contains("failed to connect") ||
            lower.contains("connection refused") ||
            lower.contains("connection reset") ||
            lower.contains("no route to host") ||
            lower.contains("network is unreachable") ||
            lower.contains("socketexception") ||
            lower.contains("socket timeout") ||
            lower.contains("connect timed out") ||
            lower.contains("connection timed out")
    }

    private fun mapFirebaseCode(code: String?): String? {
        if (code.isNullOrBlank()) return null
        val normalized = code.lowercase()
            .removePrefix("error_")
            .replace('_', '-')

        return when (normalized) {
            "user-not-found" -> "No registered staff account was found for this email address."
            "wrong-password", "invalid-credential", "invalid-auth-credential", "auth-credential-is-incorrect" ->
                "Incorrect email or password. Please verify your credentials or reset your password."
            "email-already-in-use", "account-exists-with-different-credential" ->
                "An account with this email address is already registered. Please sign in or use password reset."
            "invalid-email" -> "Please enter a valid email address."
            "weak-password" -> "Password is too weak. Please choose a stronger password."
            "network-request-failed" -> "Network connection unavailable. Please check your internet or Wi-Fi connection and retry."
            "too-many-requests" -> "Too many unsuccessful login attempts. Please wait a minute and try again."
            "user-disabled" -> "This user account has been disabled. Please contact your system administrator."
            "operation-not-allowed" -> "This sign-in method is not enabled. Please contact your system administrator."
            "invalid-api-key", "api-key-not-valid", "app-not-authorized" ->
                "The app's authentication configuration is invalid. Please contact your system administrator."
            else -> null
        }
    }

    fun mapErrorMessage(rawMessage: String): String {
        val lower = rawMessage.lowercase()
        return when {
            lower.contains("user-not-found") ||
                lower.contains("there is no user record") ||
                lower.contains("user not found") ||
                lower.contains("error_user_not_found") ->
                "No registered staff account was found for this email address."

            lower.contains("wrong-password") ||
                lower.contains("invalid-credential") ||
                lower.contains("invalid credential") ||
                lower.contains("invalid password") ||
                lower.contains("wrong password") ||
                lower.contains("auth credential is incorrect") ||
                lower.contains("malformed or has expired") ||
                lower.contains("supplied auth credential") ||
                lower.contains("error_invalid_credential") ||
                lower.contains("error_wrong_password") ->
                "Incorrect email or password. Please verify your credentials or reset your password."

            lower.contains("email-already-in-use") ||
                lower.contains("email already exists") ||
                lower.contains("account exists with different credential") ||
                lower.contains("error_email_already_in_use") ->
                "An account with this email address is already registered. Please sign in or use password reset."

            lower.contains("invalid-email") ||
                lower.contains("badly formatted") ||
                lower.contains("error_invalid_email") ->
                "Please enter a valid email address."

            lower.contains("weak-password") ||
                lower.contains("password is too weak") ||
                lower.contains("password should be at least") ||
                lower.contains("error_weak_password") ->
                "Password is too weak. Please choose a stronger password."

            isNetworkMessage(lower) ->
                "Network connection unavailable. Please check your internet or Wi-Fi connection and retry."

            lower.contains("too-many-requests") ||
                lower.contains("unusual activity") ||
                lower.contains("error_too_many_requests") ->
                "Too many unsuccessful login attempts. Please wait a minute and try again."

            lower.contains("user-disabled") ||
                lower.contains("user account has been disabled") ||
                lower.contains("error_user_disabled") ->
                "This user account has been disabled. Please contact your system administrator."

            lower.contains("operation-not-allowed") ||
                lower.contains("error_operation_not_allowed") ->
                "This sign-in method is not enabled. Please contact your system administrator."

            lower.contains("invalid-api-key") ||
                lower.contains("api key not valid") ||
                lower.contains("api-key-not-valid") ||
                lower.contains("app-not-authorized") ->
                "The app's authentication configuration is invalid. Please contact your system administrator."

            lower.contains("code 10") || lower.contains("developer_error") ->
                "Google Sign-In configuration error (Code 10). Please contact your system administrator."

            lower.contains("code 12500") ->
                "Google Sign-In failed (Code 12500). Please retry or contact your system administrator."

            else ->
                "Authentication operation could not be completed. Please check your connection and retry."
        }
    }
}
