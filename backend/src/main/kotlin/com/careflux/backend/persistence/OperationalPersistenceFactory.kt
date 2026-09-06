package com.careflux.backend.persistence

import com.careflux.backend.config.OperationalDataConfig

/**
 * Centralizes operational persistence selection so datastore choice cannot
 * leak into route handlers or domain services.
 */
object OperationalPersistenceFactory {
    fun create(): OperationalPersistence =
        if (OperationalDataConfig.isConfigured) {
            throw UnsupportedOperationException(
                "Configured Firestore/PostgreSQL operational persistence is not wired yet"
            )
        } else {
            UnconfiguredOperationalPersistence()
        }
}
