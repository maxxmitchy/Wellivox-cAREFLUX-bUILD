package com.careflux.backend.config

/**
 * Trusted Careflux backend runtime configuration.
 * Runs exclusively in the server process and is never bundled into the Android APK.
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

    fun validateConfiguration() {
        if (isProduction) {
            JWT_SECRET_KEY
        }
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
    }
}    fun setServerConfiguration(
        host: String? = null,
        port: Int? = null,
        jwtSecret: String? = null,
        webhookSecret: String? = null,
        environment: String? = null
    ) {
        isReset = false
        if (host != null) overrideHost = host
        if (port != null) overridePort = port
        if (jwtSecret != null) overrideJwtSecret = jwtSecret
        if (webhookSecret != null) overrideWebhookSecret = webhookSecret
        if (environment != null) overrideEnvironment = environment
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
    }
}    fun setEnvironmentForTesting(environment: String?) {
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
    }
}    fun setServerConfiguration(
        host: String? = null,
        port: Int? = null,
        jwtSecret: String? = null,
        webhookSecret: String? = null,
        environment: String? = null
    ) {
        isReset = false
        if (host != null) overrideHost = host
        if (port != null) overridePort = port
        if (jwtSecret != null) overrideJwtSecret = jwtSecret
        if (webhookSecret != null) overrideWebhookSecret = webhookSecret
        if (environment != null) overrideEnvironment = environment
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
    }
}
