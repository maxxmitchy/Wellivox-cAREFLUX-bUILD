package com.example.auth

import com.example.ui.auth.AuthErrorMapper
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AuthErrorMapperTest {

    @Test
    fun testRecaptchaAndInvalidCredentialMessage_mapsToIncorrectEmailOrPassword() {
        // Exact message from error log:
        // "Initial task failed for action RecaptchaAction(action=signInWithPassword)with exception - The supplied auth credential is incorrect, malformed or has expired."
        val message = "The supplied auth credential is incorrect, malformed or has expired."
        val result = AuthErrorMapper.mapErrorMessage(message)
        assertEquals("Incorrect email or password. Please verify your credentials or reset your password.", result)

        val exception = Exception("Initial task failed for action RecaptchaAction(action=signInWithPassword)with exception - The supplied auth credential is incorrect, malformed or has expired.")
        val mapped = AuthErrorMapper.mapError(exception)
        assertEquals("Incorrect email or password. Please verify your credentials or reset your password.", mapped)
    }

    @Test
    fun testFirebaseAuthInvalidCredentialsException_typed_mapsToIncorrectEmailOrPassword() {
        val ex = FirebaseAuthInvalidCredentialsException("ERROR_INVALID_CREDENTIAL", "The supplied auth credential is incorrect, malformed or has expired.")
        val result = AuthErrorMapper.mapError(ex)
        assertEquals("Incorrect email or password. Please verify your credentials or reset your password.", result)
    }

    @Test
    fun testFirebaseCodes_withErrorPrefix_normalizedCorrectly() {
        val exWrongPassword = FirebaseAuthException("ERROR_WRONG_PASSWORD", "Wrong password")
        assertEquals("Incorrect email or password. Please verify your credentials or reset your password.", AuthErrorMapper.mapError(exWrongPassword))

        val exUserNotFound = FirebaseAuthException("ERROR_USER_NOT_FOUND", "There is no user record")
        assertEquals("No registered staff account was found for this email address.", AuthErrorMapper.mapError(exUserNotFound))

        val exTooManyRequests = FirebaseAuthException("ERROR_TOO_MANY_REQUESTS", "Too many requests")
        assertEquals("Too many unsuccessful login attempts. Please wait a minute and try again.", AuthErrorMapper.mapError(exTooManyRequests))

        val exUserDisabled = FirebaseAuthException("ERROR_USER_DISABLED", "User disabled")
        assertEquals("This user account has been disabled. Please contact your system administrator.", AuthErrorMapper.mapError(exUserDisabled))
    }

    @Test
    fun testNetworkException_mapsToNetworkUnavailable() {
        val networkEx = IOException("Failed to connect to /142.250.180.170:443")
        val result = AuthErrorMapper.mapError(networkEx)
        assertTrue(result.contains("Network connection unavailable"))
    }

    @Test
    fun testWrappedNetworkException_mapsToNetworkUnavailable() {
        val wrapped = IllegalStateException(
            "Authentication request failed",
            IOException("Failed to connect to /142.250.180.170:443")
        )
        val result = AuthErrorMapper.mapError(wrapped)
        assertTrue(result.contains("Network connection unavailable"))
    }

    @Test
    fun testConnectionRefusedMessage_mapsToNetworkUnavailable() {
        val result = AuthErrorMapper.mapErrorMessage("Connection refused")
        assertTrue(result.contains("Network connection unavailable"))
    }

    @Test
    fun testNull_mapsToGenericError() {
        val result = AuthErrorMapper.mapError(null)
        assertEquals("An unexpected error occurred. Please try again.", result)
    }
}
