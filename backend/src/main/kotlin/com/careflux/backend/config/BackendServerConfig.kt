package com.careflux.backend.config

/**
 * Trusted backend runtime configuration for Twilio messaging provider.
 * This class runs EXCLUSIVELY in the server process and reads from environment variables / server config.
 * It is never bundled into the Android APK.
 */
object BackendServerConfig {

    @Volatile private var overrideAccountSid: String? = null
    @Volatile private var overrideAuthToken: String? = null
    @Volatile private var overrideApiKeySid: String? = null
    @Volatile private var overrideApiKeySecret: String? = null
    @Volatile private var overrideSmsNumber: String? = null
    @Volatile private var overrideWhatsappSender: String? = null
    @Volatile private var overrideTemplateRefillSid: String? = null
    @Volatile private var overrideTemplateNotifSid: String? = null
    @Volatile private var overrideHost: String? = null
    @Volatile private var overridePort: Int? = null
    @Volatile private var overrideJwtSecret: String? = null
    @Volatile private var overrideWebhookSecret: String? = null
    @Volatile private var overrideEnvironment: String? = null
    @Volatile private var overrideInventoryAuthorityUrl: String? = null
    @Volatile private var overrideInventoryAuthorityToken: String? = null
    @Volatile private var overrideFirebaseProjectId: String? = null
    @Volatile private var isReset: Boolean = false

    val HOST: String
        get() {
            if (isReset && overrideHost == null) return "0.0.0.0"
            return overrideHost
                ?: System.getenv("CAREFLUX_HOST")
                ?: System.getenv("HOST")
                ?: "0.0.0.0"
        }

    val PORT: Int
        get() {
            if (isReset && overridePort == null) return 8080
            return overridePort
                ?: System.getenv("CAREFLUX_PORT")?.toIntOrNull()
                ?: System.getenv("PORT")?.toIntOrNull()
                ?: 8080
        }

    const val DEFAULT_DEV_JWT_SECRET = "careflux_default_dev_secret_key_32_bytes_min!"

    val JWT_SECRET_KEY: String
        get() {
            val configured = overrideJwtSecret
                ?: System.getenv("CAREFLUX_JWT_SECRET")?.takeIf { it.isNotBlank() }
                ?: System.getenv("JWT_SECRET")?.takeIf { it.isNotBlank() }

            if (isProduction) {
                if (configured.isNullOrBlank() || configured == DEFAULT_DEV_JWT_SECRET || configured.length < 32) {
                    throw IllegalStateException(
                        "Production environment requires a secure, externally configured JWT secret of at least 32 characters."
                    )
                }
                return configured
            }

            if (isReset && overrideJwtSecret == null) return DEFAULT_DEV_JWT_SECRET
            return configured ?: DEFAULT_DEV_JWT_SECRET
        }

    val WHATSAPP_WEBHOOK_SECRET: String
        get() {
            if (isReset && overrideWebhookSecret == null) return "careflux_webhook_secret_default_32_bytes_min!"
            val configured = overrideWebhookSecret
                ?: System.getenv("CAREFLUX_WEBHOOK_SECRET")?.takeIf { it.isNotBlank() }
                ?: System.getenv("WHATSAPP_WEBHOOK_SECRET")?.takeIf { it.isNotBlank() }
            return configured ?: "careflux_webhook_secret_default_32_bytes_min!"
        }

    val ENVIRONMENT: String
        get() {
            if (isReset && overrideEnvironment == null) return "development"
            return overrideEnvironment
                ?: System.getenv("CAREFLUX_ENV")
                ?: System.getenv("APP_ENV")
                ?: "development"
        }

    val isProduction: Boolean
        get() = ENVIRONMENT.equals("production", ignoreCase = true)

    val INVENTORY_AUTHORITY_URL: String
        get() {
            if (isReset && overrideInventoryAuthorityUrl == null) return ""
            return overrideInventoryAuthorityUrl
                ?: System.getenv("CAREFLUX_INVENTORY_AUTHORITY_URL")?.trim().orEmpty()
        }

    val FIREBASE_PROJECT_ID: String
        get() {
            if (isReset && overrideFirebaseProjectId == null) return ""
            return overrideFirebaseProjectId
                ?: System.getenv("CAREFLUX_FIREBASE_PROJECT_ID")?.trim().orEmpty()
        }

    val INVENTORY_AUTHORITY_TOKEN: String
        get() {
            if (isReset && overrideInventoryAuthorityToken == null) return ""
            return overrideInventoryAuthorityToken
                ?: System.getenv("CAREFLUX_INVENTORY_AUTHORITY_TOKEN")?.trim().orEmpty()
        }

    fun validateConfiguration() {
        if (isProduction) {
            // Trigger JWT validation
            JWT_SECRET_KEY
            if (ACCOUNT_SID.isBlank() || AUTH_TOKEN.isBlank()) {
                throw IllegalStateException("Production environment requires TWILIO_ACCOUNT_SID and TWILIO_AUTH_TOKEN.")
            }
            if (INVENTORY_AUTHORITY_URL.isBlank() || INVENTORY_AUTHORITY_TOKEN.isBlank()) {
                throw IllegalStateException("Production environment requires CAREFLUX_INVENTORY_AUTHORITY_URL and CAREFLUX_INVENTORY_AUTHORITY_TOKEN.")
            }
        }
    }

    val ACCOUNT_SID: String
        get() {
            if (isReset && overrideAccountSid == null) return ""
            return overrideAccountSid
                ?: System.getenv("TWILIO_ACCOUNT_SID")?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_") }
                ?: ""
        }

    val AUTH_TOKEN: String
        get() {
            if (isReset && overrideAuthToken == null) return ""
            return overrideAuthToken
                ?: System.getenv("TWILIO_AUTH_TOKEN")?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_") }
                ?: ""
        }

    val API_KEY_SID: String
        get() {
            if (isReset && overrideApiKeySid == null) return ""
            return overrideApiKeySid
                ?: System.getenv("TWILIO_API_KEY_SID")?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_") }
                ?: ""
        }

    val API_KEY_SECRET: String
        get() {
            if (isReset && overrideApiKeySecret == null) return ""
            return overrideApiKeySecret
                ?: System.getenv("TWILIO_API_KEY_SECRET")?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_") }
                ?: ""
        }

    val SMS_NUMBER: String
        get() {
            if (isReset && overrideSmsNumber == null) return ""
            return overrideSmsNumber
                ?: System.getenv("TWILIO_SMS_NUMBER")?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_") }
                ?: ""
        }

    val WHATSAPP_SENDER: String
        get() {
            if (isReset && overrideWhatsappSender == null) return ""
            return overrideWhatsappSender
                ?: System.getenv("TWILIO_WHATSAPP_SENDER")?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_") }
                ?: ""
        }

    val TEMPLATE_REFILL_SID: String
        get() {
            if (isReset && overrideTemplateRefillSid == null) return "HXfe5ab5f00277942d4d4200328b4d403c"
            return overrideTemplateRefillSid
                ?: System.getenv("TWILIO_TEMPLATE_REFILL_SID")?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_") }
                ?: "HXfe5ab5f00277942d4d4200328b4d403c"
        }

    val TEMPLATE_NOTIF_SID: String
        get() {
            if (isReset && overrideTemplateNotifSid == null) return "HXfe5ab5f00277942d4d4200328b4d403d"
            return overrideTemplateNotifSid
                ?: System.getenv("TWILIO_TEMPLATE_NOTIF_SID")?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_") }
                ?: "HXfe5ab5f00277942d4d4200328b4d403d"
        }

    fun isConfigured(): Boolean {
        return ACCOUNT_SID.isNotBlank() && AUTH_TOKEN.isNotBlank()
    }

    /**
     * Server-side Basic Auth header generation for Twilio REST API.
     * Uses standard Java java.util.Base64 (no Android runtime dependency).
     */
    fun getBasicAuthHeader(): String {
        val userPass = "$ACCOUNT_SID:$AUTH_TOKEN"
        val encoded = java.util.Base64.getEncoder().encodeToString(userPass.toByteArray(Charsets.UTF_8))
        return "Basic $encoded"
    }

    fun setServerCredentials(
        accountSid: String? = null,
        authToken: String? = null,
        apiKeySid: String? = null,
        apiKeySecret: String? = null,
        smsNumber: String? = null,
        whatsappSender: String? = null,
        templateRefillSid: String? = null,
        templateNotifSid: String? = null,
        host: String? = null,
        port: Int? = null,
        jwtSecret: String? = null,
        webhookSecret: String? = null,
        environment: String? = null,
        inventoryAuthorityUrl: String? = null,
        inventoryAuthorityToken: String? = null,
        firebaseProjectId: String? = null
    ) {
        isReset = false
        if (accountSid != null) overrideAccountSid = accountSid
        if (authToken != null) overrideAuthToken = authToken
        if (apiKeySid != null) overrideApiKeySid = apiKeySid
        if (apiKeySecret != null) overrideApiKeySecret = apiKeySecret
        if (smsNumber != null) overrideSmsNumber = smsNumber
        if (whatsappSender != null) overrideWhatsappSender = whatsappSender
        if (templateRefillSid != null) overrideTemplateRefillSid = templateRefillSid
        if (templateNotifSid != null) overrideTemplateNotifSid = templateNotifSid
        if (host != null) overrideHost = host
        if (port != null) overridePort = port
        if (jwtSecret != null) overrideJwtSecret = jwtSecret
        if (webhookSecret != null) overrideWebhookSecret = webhookSecret
        if (environment != null) overrideEnvironment = environment
        if (inventoryAuthorityUrl != null) overrideInventoryAuthorityUrl = inventoryAuthorityUrl
        if (inventoryAuthorityToken != null) overrideInventoryAuthorityToken = inventoryAuthorityToken
        if (firebaseProjectId != null) overrideFirebaseProjectId = firebaseProjectId
    }

    fun setEnvironmentForTesting(environment: String?) {
        isReset = false
        overrideEnvironment = environment
    }

    fun resetForTesting() {
        isReset = true
        overrideAccountSid = null
        overrideAuthToken = null
        overrideApiKeySid = null
        overrideApiKeySecret = null
        overrideSmsNumber = null
        overrideWhatsappSender = null
        overrideTemplateRefillSid = null
        overrideTemplateNotifSid = null
        overrideHost = null
        overridePort = null
        overrideJwtSecret = null
        overrideWebhookSecret = null
        overrideEnvironment = null
        overrideInventoryAuthorityUrl = null
        overrideInventoryAuthorityToken = null
        overrideFirebaseProjectId = null
    }
}
