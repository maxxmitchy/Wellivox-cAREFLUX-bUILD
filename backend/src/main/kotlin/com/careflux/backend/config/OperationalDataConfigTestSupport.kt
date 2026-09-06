package com.careflux.backend.config

/**
 * Pure configuration value used by tests and future dependency injection.
 * Production code should source these values from the server environment.
 */
data class OperationalDataSettings(
    val firestoreProjectId: String?,
    val postgresUrl: String?,
    val postgresUser: String?,
    val postgresPassword: String?
) {
    val isConfigured: Boolean
        get() = !firestoreProjectId.isNullOrBlank() &&
                !postgresUrl.isNullOrBlank() &&
                !postgresUser.isNullOrBlank() &&
                !postgresPassword.isNullOrBlank()
}
