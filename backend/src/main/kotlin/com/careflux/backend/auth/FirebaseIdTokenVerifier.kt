package com.careflux.backend.auth

import com.careflux.backend.professional.FirebaseAdminFirestore
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth

/**
 * Verifies Firebase Authentication ID tokens using the Admin SDK.
 *
 * Revocation and disabled-user checks are enabled. The verifier deliberately
 * exposes an injectable decoder so tests never need production credentials.
 */
class FirebaseIdTokenVerifier(
    private val tokenDecoder: (String) -> TokenClaims? = { token -> verifyWithAdminSdk(token) }
) : TokenVerifier {

    override fun verifyToken(rawToken: String): TokenClaims? {
        if (rawToken.isBlank()) return null
        return try {
            tokenDecoder(rawToken)
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private fun verifyWithAdminSdk(rawToken: String): TokenClaims? {
            // Initializes the shared Admin app from ADC before obtaining Auth.
            FirebaseAdminFirestore.get()
            val app = FirebaseApp.getApps().firstOrNull() ?: return null
            val decoded = FirebaseAuth.getInstance(app).verifyIdToken(rawToken, true)
            val claims = decoded.claims
            val expiresAtSeconds = (claims["exp"] as? Number)?.toLong() ?: return null
            val issuedAtSeconds = (claims["iat"] as? Number)?.toLong()
                ?: (System.currentTimeMillis() / 1000L)

            return TokenClaims(
                uid = decoded.uid,
                email = decoded.email,
                issuer = "firebase",
                issuedAtMs = issuedAtSeconds * 1000L,
                expiresAtMs = expiresAtSeconds * 1000L
            )
        }
    }
}
