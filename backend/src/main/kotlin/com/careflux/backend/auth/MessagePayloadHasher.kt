package com.careflux.backend.auth

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Deterministic canonical SHA-256 message payload hasher.
 * Uses unambiguous length-prefixed field encoding to cryptographically bind human pharmacist approval
 * to the exact immutable reviewed message payload, preventing delimiter collision attacks.
 */
object MessagePayloadHasher {

    fun computeCanonicalHash(
        messageGlobalId: String,
        branchId: String,
        messagingScopeId: String? = null,
        organizationId: String,
        recipientPhone: String,
        channel: String,
        messageType: String = "General",
        messageContent: String,
        templateContentSid: String? = null,
        templateVariablesJson: String? = null,
        forceOverrideQuietHours: Boolean = false
    ): String {
        val cleanPhone = recipientPhone.trim().replace(" ", "").replace("-", "")
        val normChannel = channel.trim().uppercase()
        val normType = messageType.trim()
        val normSid = templateContentSid?.trim().orEmpty()
        val normVars = templateVariablesJson?.trim().orEmpty()
        val normQuiet = if (forceOverrideQuietHours) "true" else "false"

        // Length-prefixed field encoding: [name]=[byteLength]:[utf8Value]
        // Unambiguous against any delimiter characters inside content or variables
        fun encodeField(name: String, value: String): String {
            val bytes = value.toByteArray(StandardCharsets.UTF_8)
            return "$name=${bytes.size}:$value"
        }

        val canonicalFields = mutableListOf(
            encodeField("messageGlobalId", messageGlobalId),
            encodeField("branchId", branchId)
        )
        if (!messagingScopeId.isNullOrBlank()) {
            canonicalFields += encodeField("messagingScopeId", messagingScopeId.trim())
        }
        canonicalFields += listOf(
            encodeField("organizationId", organizationId),
            encodeField("recipientPhone", cleanPhone),
            encodeField("channel", normChannel),
            encodeField("messageType", normType),
            encodeField("messageContent", messageContent),
            encodeField("templateContentSid", normSid),
            encodeField("templateVariablesJson", normVars),
            encodeField("forceOverrideQuietHours", normQuiet)
        )
        val canonical = canonicalFields.joinToString(separator = "\n")

        val digest = MessageDigest.getInstance("SHA-256")
        val hashBytes = digest.digest(canonical.toByteArray(StandardCharsets.UTF_8))
        return hashBytes.joinToString("") { "%02x".format(it) }
    }
}
