package com.careflux.backend.auth

import com.careflux.backend.config.BackendServerConfig
import com.careflux.backend.model.BackendUserRecord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class AuthenticatedActor(
    val uid: String,
    val organizationId: String,
    val authorizedBranches: Set<String>,
    val role: String,
    val authorizedMessagingScopes: Set<String> = emptySet(), // Pharmacist, Admin, SuperAdmin, Tech, Assistant
    val email: String? = null,
    val isRevoked: Boolean = false,
    val tokenExpiryMs: Long = Long.MAX_VALUE
)

data class TokenClaims(
    val uid: String,
    val email: String? = null,
    val issuer: String = "careflux-auth",
    val issuedAtMs: Long = System.currentTimeMillis(),
    val expiresAtMs: Long = System.currentTimeMillis() + 3600000L
)

interface TokenVerifier {
    fun verifyToken(rawToken: String): TokenClaims?
}

/**
 * Authoritative Server-side Tenant & User Directory.
 * Stores verified user profiles, organization memberships, authorized branches, and roles.
 */
class ServerTenantDirectory(
    private val externalUserResolver: ((String) -> BackendUserRecord?)? = null,
    private val externalBranchResolver: ((String, String) -> Boolean)? = null
) {
    private val usersByUid = ConcurrentHashMap<String, BackendUserRecord>()
    private val orgBranches = ConcurrentHashMap<String, MutableSet<String>>()

    fun registerUser(user: BackendUserRecord) {
        usersByUid[user.uid] = user
        orgBranches.computeIfAbsent(user.organizationId) { ConcurrentHashMap.newKeySet() }
            .addAll(user.authorizedBranches)
    }

    fun getUser(uid: String): BackendUserRecord? = usersByUid[uid] ?: try {
        externalUserResolver?.invoke(uid)
    } catch (_: Exception) {
        null
    }

    fun isBranchInOrg(organizationId: String, branchId: String): Boolean {
        return orgBranches[organizationId]?.contains(branchId) == true || try {
            externalBranchResolver?.invoke(organizationId, branchId) == true
        } catch (_: Exception) {
            false
        }
    }

    fun deactivateUser(uid: String) {
        val u = usersByUid[uid]
        if (u != null) {
            usersByUid[uid] = u.copy(isActive = false)
        }
    }

    fun clear() {
        usersByUid.clear()
        orgBranches.clear()
    }
}

/**
 * Cryptographic HMAC-SHA256 JWT Token Verifier and Signer.
 * Explicitly enforces HS256 algorithm, expected issuer, non-blank subject/uid, and unexpired token lifecycle.
 */
class JwtCryptographicVerifier(
    private val secretKeyProvider: () -> String = { BackendServerConfig.JWT_SECRET_KEY },
    val expectedIssuer: String = "careflux-auth"
) : TokenVerifier {

    private val json = Json { ignoreUnknownKeys = true }

    override fun verifyToken(rawToken: String): TokenClaims? {
        val secret = try {
            secretKeyProvider()
        } catch (e: Exception) {
            return null // Fail closed if secret resolution fails
        }
        if (secret.isBlank()) {
            return null // Fail closed if secret is missing
        }

        val parts = rawToken.split(".")
        if (parts.size != 3 || parts.any { it.isBlank() }) {
            return null
        }

        val headerBase64 = parts[0]
        val payloadBase64 = parts[1]
        val signatureBase64 = parts[2]

        // 1. Header Validation: must be valid JSON with alg == "HS256"
        val headerJsonString = try {
            String(Base64.getUrlDecoder().decode(headerBase64), StandardCharsets.UTF_8)
        } catch (e: Exception) {
            return null
        }

        val headerObj = try {
            json.parseToJsonElement(headerJsonString).jsonObject
        } catch (e: Exception) {
            return null
        }

        val alg = headerObj["alg"]?.jsonPrimitive?.content
        if (alg != "HS256") {
            return null // Reject unsupported or insecure algorithm (e.g. none, RS256)
        }

        // 2. Cryptographic Signature Validation with constant-time comparison
        val signingInput = "$headerBase64.$payloadBase64"
        val expectedSignatureBytes = signHmacSha256(signingInput, secret)
        val actualSignatureBytes = try {
            Base64.getUrlDecoder().decode(signatureBase64)
        } catch (e: Exception) {
            return null
        }

        if (!MessageDigest.isEqual(expectedSignatureBytes, actualSignatureBytes)) {
            return null // Forged or tampered signature
        }

        // 3. Payload Claims Validation
        val payloadJsonString = try {
            String(Base64.getUrlDecoder().decode(payloadBase64), StandardCharsets.UTF_8)
        } catch (e: Exception) {
            return null
        }

        return try {
            val jsonElement = json.parseToJsonElement(payloadJsonString).jsonObject
            val sub = jsonElement["sub"]?.jsonPrimitive?.content
            if (sub.isNullOrBlank()) {
                return null // Missing mandatory subject ("sub") claim
            }
            val uid = sub

            val iss = jsonElement["iss"]?.jsonPrimitive?.content
            if (iss != expectedIssuer) {
                return null // Wrong issuer
            }

            val expSec = jsonElement["exp"]?.jsonPrimitive?.longOrNull ?: return null // Missing expiration claim
            val expMs = if (expSec < 10000000000L) expSec * 1000L else expSec

            if (System.currentTimeMillis() > expMs) {
                return null // Expired token
            }

            val email = jsonElement["email"]?.jsonPrimitive?.content
            val iatSec = jsonElement["iat"]?.jsonPrimitive?.longOrNull ?: (System.currentTimeMillis() / 1000L)
            val iatMs = if (iatSec < 10000000000L) iatSec * 1000L else iatSec

            TokenClaims(
                uid = uid,
                email = email,
                issuer = iss,
                issuedAtMs = iatMs,
                expiresAtMs = expMs
            )
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        fun signHmacSha256(data: String, secret: String): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            val secretKeySpec = SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256")
            mac.init(secretKeySpec)
            return mac.doFinal(data.toByteArray(StandardCharsets.UTF_8))
        }

        fun generateToken(
            uid: String,
            email: String? = null,
            issuer: String = "careflux-auth",
            expiresInSeconds: Long = 3600,
            secret: String = BackendServerConfig.JWT_SECRET_KEY
        ): String {
            val headerJson = """{"alg":"HS256","typ":"JWT"}"""
            val headerBase64 = Base64.getUrlEncoder().withoutPadding().encodeToString(headerJson.toByteArray(StandardCharsets.UTF_8))

            val nowSec = System.currentTimeMillis() / 1000L
            val expSec = nowSec + expiresInSeconds
            val emailField = if (email != null) ""","email":"$email"""" else ""
            val payloadJson = """{"sub":"$uid"$emailField,"iss":"$issuer","iat":$nowSec,"exp":$expSec}"""
            val payloadBase64 = Base64.getUrlEncoder().withoutPadding().encodeToString(payloadJson.toByteArray(StandardCharsets.UTF_8))

            val signingInput = "$headerBase64.$payloadBase64"
            val sigBytes = signHmacSha256(signingInput, secret)
            val sigBase64 = Base64.getUrlEncoder().withoutPadding().encodeToString(sigBytes)

            return "$headerBase64.$payloadBase64.$sigBase64"
        }
    }
}

interface ServerAuthenticationProvider {
    fun authenticate(bearerToken: String?): AuthenticatedActor?
    fun registerSession(token: String, actor: AuthenticatedActor)
    fun revokeSession(token: String)
    fun revokeUser(uid: String)
    val tenantDirectory: ServerTenantDirectory
    fun clear()
}

/**
 * Production-grade Server-side Authentication & Session Validator.
 * Combines cryptographic JWT signature validation, token revocation checking,
 * and authoritative tenant user directory authorization.
 */
class CarefluxServerAuthenticator(
    val tokenVerifier: TokenVerifier = JwtCryptographicVerifier(),
    override val tenantDirectory: ServerTenantDirectory = ServerTenantDirectory()
) : ServerAuthenticationProvider {

    private val directSessions = ConcurrentHashMap<String, AuthenticatedActor>()
    private val revokedTokens = ConcurrentHashMap.newKeySet<String>()
    private val revokedUids = ConcurrentHashMap.newKeySet<String>()

    override fun authenticate(bearerToken: String?): AuthenticatedActor? {
        if (bearerToken.isNullOrBlank()) return null
        val token = bearerToken.removePrefix("Bearer ").trim()
        if (token.isBlank()) return null

        if (revokedTokens.contains(token)) return null

        // 1. Check direct session store (for tests / direct session tokens)
        val directActor = directSessions[token]
        if (directActor != null) {
            if (directActor.isRevoked || revokedUids.contains(directActor.uid)) return null
            if (System.currentTimeMillis() > directActor.tokenExpiryMs) return null
            return directActor
        }

        // 2. Authoritative Cryptographic JWT Verification
        val claims = tokenVerifier.verifyToken(token) ?: return null

        if (revokedUids.contains(claims.uid)) return null

        // 3. Authoritative Tenant & User Directory lookup (cannot be forged by token claims)
        val userRecord = tenantDirectory.getUser(claims.uid) ?: return null
        if (!userRecord.isActive) return null

        return AuthenticatedActor(
            uid = userRecord.uid,
            organizationId = userRecord.organizationId,
            authorizedBranches = userRecord.authorizedBranches,
            authorizedMessagingScopes = userRecord.authorizedMessagingScopes,
            role = userRecord.role,
            email = userRecord.email,
            isRevoked = false,
            tokenExpiryMs = claims.expiresAtMs
        )
    }

    override fun registerSession(token: String, actor: AuthenticatedActor) {
        require(token.isNotBlank()) { "Session token cannot be blank" }
        directSessions[token] = actor
        tenantDirectory.registerUser(
            BackendUserRecord(
                uid = actor.uid,
                email = actor.email ?: "${actor.uid}@careflux.app",
                organizationId = actor.organizationId,
                authorizedBranches = actor.authorizedBranches,
                authorizedMessagingScopes = actor.authorizedMessagingScopes,
                role = actor.role,
                isActive = !actor.isRevoked
            )
        )
    }

    override fun revokeSession(token: String) {
        revokedTokens.add(token)
        val actor = directSessions[token]
        if (actor != null) {
            directSessions[token] = actor.copy(isRevoked = true)
        }
    }

    override fun revokeUser(uid: String) {
        revokedUids.add(uid)
        tenantDirectory.deactivateUser(uid)
    }

    override fun clear() {
        directSessions.clear()
        revokedTokens.clear()
        revokedUids.clear()
        tenantDirectory.clear()
    }

    fun generateToken(
        uid: String,
        role: String = "Pharmacist",
        name: String = "User",
        organizationId: String = "ORG_DEFAULT",
        authorizedBranches: Set<String> = setOf("MAIN_BRANCH"),
        authorizedMessagingScopes: Set<String> = emptySet()
    ): String {
        val normalizedRole = when (role.lowercase()) {
            "pharmacist" -> "Pharmacist"
            "admin" -> "Admin"
            "superadmin" -> "SuperAdmin"
            "tech" -> "Tech"
            "assistant" -> "Assistant"
            else -> role
        }
        tenantDirectory.registerUser(
            BackendUserRecord(
                uid = uid,
                email = "$uid@careflux.app",
                organizationId = organizationId,
                authorizedBranches = authorizedBranches,
                authorizedMessagingScopes = authorizedMessagingScopes,
                role = normalizedRole,
                isActive = true
            )
        )
        return JwtCryptographicVerifier.generateToken(
            uid = uid,
            email = "$uid@careflux.app"
        )
    }
}
