package com.careflux.backend

import com.careflux.backend.auth.FirebaseIdTokenVerifier
import com.careflux.backend.auth.TokenClaims
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FirebaseIdTokenVerifierTest {
    @Test
    fun injectedFirebaseDecoderReturnsVerifiedClaims() {
        val expected = TokenClaims(
            uid = "firebase-user-1",
            email = "pharmacist@example.test",
            issuer = "firebase",
            issuedAtMs = 1_000L,
            expiresAtMs = 9_000L
        )
        val verifier = FirebaseIdTokenVerifier { token ->
            if (token == "verified-firebase-token") expected else null
        }

        assertEquals(expected, verifier.verifyToken("verified-firebase-token"))
        assertNull(verifier.verifyToken("forged-token"))
    }

    @Test
    fun decoderFailureFailsClosed() {
        val verifier = FirebaseIdTokenVerifier {
            throw IllegalStateException("Firebase Admin unavailable")
        }

        assertNull(verifier.verifyToken("any-token"))
        assertNull(verifier.verifyToken(" "))
    }
}
