package com.careflux.backend.config

/**
 * Server-only configuration for the shared operational datastore.
 *
 * The backend may use Firestore for realtime/mobile synchronization and
 * PostgreSQL for durable relational operational state. No client application
 * reads these credentials directly and no datastore is selected implicitly.
 */
object OperationalDataConfig {
    val firestoreProjectId: String?
        get() = System.getenv("CAREFLUX_FIRESTORE_PROJECT_ID")?.takeIf { it.isNotBlank() }

    val postgresUrl: String?
        get() = System.getenv("CAREFLUX_POSTGRES_URL")?.takeIf { it.isNotBlank() }

    val postgresUser: String?
        get() = System.getenv("CAREFLUX_POSTGRES_USER")?.takeIf { it.isNotBlank() }

    val postgresPassword: String?
        get() = System.getenv("CAREFLUX_POSTGRES_PASSWORD")?.takeIf { it.isNotBlank() }

    val isConfigured: Boolean
        get() = !firestoreProjectId.isNullOrBlank() &&
                !postgresUrl.isNullOrBlank() &&
                !postgresUser.isNullOrBlank() &&
                !postgresPassword.isNullOrBlank()

    fun validateForOperationalMode() {
        if (!isConfigured) {
            throw IllegalStateException(
                "Operational datastore is not configured. Set CAREFLUX_FIRESTORE_PROJECT_ID, " +
                    "CAREFLUX_POSTGRES_URL, CAREFLUX_POSTGRES_USER, and CAREFLUX_POSTGRES_PASSWORD."
            )
        }
    }
}
