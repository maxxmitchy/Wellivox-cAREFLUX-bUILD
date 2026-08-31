package com.example.transport.server

import android.util.Base64

/**
 * Server-side Twilio configuration and credential container.
 * Privileged provider secrets (accountSid, authToken, apiKeySecret) reside
 * strictly within the server/backend boundary and are NEVER bundled into or accessible by
 * the Android client APK.
 */
object TwilioServerConfig {

    @Volatile private var serverAccountSid: String? = null
    @Volatile private var serverAuthToken: String? = null
    @Volatile private var serverApiKeySid: String? = null
    @Volatile private var serverApiKeySecret: String? = null
    @Volatile private var serverSmsNumber: String? = null
    @Volatile private var serverWhatsappSender: String? = null
    @Volatile private var serverTemplateRefillSid: String? = null
    @Volatile private var serverTemplateNotifSid: String? = null
    @Volatile private var isExplicitlyReset: Boolean = false

    val ACCOUNT_SID: String
        get() {
            if (isExplicitlyReset && serverAccountSid == null) return ""
            return serverAccountSid
                ?: System.getenv("TWILIO_ACCOUNT_SID")?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_TWILIO") }
                ?: ""
        }

    val AUTH_TOKEN: String
        get() {
            if (isExplicitlyReset && serverAuthToken == null) return ""
            return serverAuthToken
                ?: System.getenv("TWILIO_AUTH_TOKEN")?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_TWILIO") }
                ?: ""
        }

    val API_KEY_SID: String
        get() {
            if (isExplicitlyReset && serverApiKeySid == null) return ""
            return serverApiKeySid
                ?: System.getenv("TWILIO_API_KEY_SID")?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_TWILIO") }
                ?: ""
        }

    val API_KEY_SECRET: String
        get() {
            if (isExplicitlyReset && serverApiKeySecret == null) return ""
            return serverApiKeySecret
                ?: System.getenv("TWILIO_API_KEY_SECRET")?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_TWILIO") }
                ?: ""
        }

    val SMS_NUMBER: String
        get() {
            if (isExplicitlyReset && serverSmsNumber == null) return ""
            return serverSmsNumber
                ?: System.getenv("TWILIO_SMS_NUMBER")?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_TWILIO") }
                ?: ""
        }

    val WHATSAPP_SENDER: String
        get() {
            if (isExplicitlyReset && serverWhatsappSender == null) return ""
            return serverWhatsappSender
                ?: System.getenv("TWILIO_WHATSAPP_SENDER")?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_TWILIO") }
                ?: ""
        }

    val TEMPLATE_REFILL_SID: String
        get() {
            if (isExplicitlyReset && serverTemplateRefillSid == null) return "HXfe5ab5f00277942d4d4200328b4d403c"
            return serverTemplateRefillSid
                ?: System.getenv("TWILIO_TEMPLATE_REFILL_SID")?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_TWILIO") }
                ?: "HXfe5ab5f00277942d4d4200328b4d403c"
        }

    val TEMPLATE_NOTIF_SID: String
        get() {
            if (isExplicitlyReset && serverTemplateNotifSid == null) return "HXfe5ab5f00277942d4d4200328b4d403d"
            return serverTemplateNotifSid
                ?: System.getenv("TWILIO_TEMPLATE_NOTIF_SID")?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_TWILIO") }
                ?: "HXfe5ab5f00277942d4d4200328b4d403d"
        }

    fun isConfigured(): Boolean {
        return ACCOUNT_SID.isNotBlank() && AUTH_TOKEN.isNotBlank()
    }

    /**
     * Server-side Basic Auth header generation for Twilio REST API.
     * Executed exclusively within the trusted server-side execution environment.
     */
    fun getBasicAuthHeader(): String {
        val userPass = "$ACCOUNT_SID:$AUTH_TOKEN"
        val encoded = Base64.encodeToString(userPass.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return "Basic $encoded"
    }

    /**
     * Test configuration injector for local testing of server transport logic.
     */
    fun setServerCredentials(
        accountSid: String? = null,
        authToken: String? = null,
        apiKeySid: String? = null,
        apiKeySecret: String? = null,
        smsNumber: String? = null,
        whatsappSender: String? = null,
        templateRefillSid: String? = null,
        templateNotifSid: String? = null
    ) {
        isExplicitlyReset = false
        serverAccountSid = accountSid
        serverAuthToken = authToken
        serverApiKeySid = apiKeySid
        serverApiKeySecret = apiKeySecret
        serverSmsNumber = smsNumber
        serverWhatsappSender = whatsappSender
        serverTemplateRefillSid = templateRefillSid
        serverTemplateNotifSid = templateNotifSid
    }

    fun resetForTesting() {
        isExplicitlyReset = true
        serverAccountSid = null
        serverAuthToken = null
        serverApiKeySid = null
        serverApiKeySecret = null
        serverSmsNumber = null
        serverWhatsappSender = null
        serverTemplateRefillSid = null
        serverTemplateNotifSid = null
    }
}
