package com.careflux.backend.auth

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Deterministic canonical SHA-256 message payload hasher.
 * Cryptographically binds human pharmacist approval to the exact immutable reviewed message payload.
 */
object MessagePayloadHasher {

    fun computeCanonicalHash(
        messageGlobalId: String,
        branchId: String,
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

        // Canonical representation with explicit key-value pairings and delimiter
        val canonical = listOf(
            "globalId=$messageGlobalId",
            "branchId=$branchId",
            "organizationId=$organizationId",
            "recipientPhone=$cleanPhone",
            "channel=$normChannel",
            "messageType=$normType",
            "messageContent=$messageContent",
            "templateContentSid=$normSid",
            "templateVariablesJson=$normVars",
            "forceOverrideQuietHours=$normQuiet"
        ).joinToString(separator = "|")

        val digest = MessageDigest.getInstance("SHA-256")
        val hashBytes = digest.digest(canonical.toByteArray(StandardCharsets.UTF_8))
        return hashBytes.joinToString("") { "%02x".format(it) }
    }
}
