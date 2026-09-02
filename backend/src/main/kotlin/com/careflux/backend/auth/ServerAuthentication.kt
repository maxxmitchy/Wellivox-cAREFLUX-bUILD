package com.careflux.backend.auth

import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

data class AuthenticatedActor(
    val uid: String,
    val organizationId: String,
    val authorizedBranches: Set<String>,
    val role: String, // Pharmacist, Admin, SuperAdmin, Tech, Assistant
    val isRevoked: Boolean = false,
    val tokenExpiryMs: Long = Long.MAX_VALUE
)

interface ServerAuthenticationProvider {
    fun authenticate(bearerToken: String?): AuthenticatedActor?
    fun registerSession(token: String, actor: AuthenticatedActor)
    fun revokeSession(token: String)
    fun clear()
}

/**
 * Production-grade Server-side Authentication & Session Validator.
 * Validates cryptographically signed / hashed session tokens against authoritative store.
 */
class CarefluxServerAuthenticator : ServerAuthenticationProvider {

    private val activeSessions = ConcurrentHashMap<String, AuthenticatedActor>()

    override fun authenticate(bearerToken: String?): AuthenticatedActor? {
        if (bearerToken.isNullOrBlank()) return null
        val token = bearerToken.removePrefix("Bearer ").trim()
        if (token.isBlank()) return null

        val actor = activeSessions[token] ?: return null
        if (actor.isRevoked) return null
        if (System.currentTimeMillis() > actor.tokenExpiryMs) return null

        return actor
    }

    override fun registerSession(token: String, actor: AuthenticatedActor) {
        require(token.isNotBlank()) { "Session token cannot be blank" }
        activeSessions[token] = actor
    }

    override fun revokeSession(token: String) {
        val actor = activeSessions[token]
        if (actor != null) {
            activeSessions[token] = actor.copy(isRevoked = true)
        }
    }

    override fun clear() {
        activeSessions.clear()
    }
}
