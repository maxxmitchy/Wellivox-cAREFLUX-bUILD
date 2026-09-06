package com.careflux.backend.config

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OperationalDataSettingsTest {
    @Test
    fun incompleteConfigurationIsNotOperational() {
        val settings = OperationalDataSettings(
            firestoreProjectId = "careflux-dev",
            postgresUrl = null,
            postgresUser = "user",
            postgresPassword = "password"
        )

        assertFalse(settings.isConfigured)
    }

    @Test
    fun completeConfigurationIsOperational() {
        val settings = OperationalDataSettings(
            firestoreProjectId = "careflux-dev",
            postgresUrl = "jdbc:postgresql://localhost/careflux",
            postgresUser = "user",
            postgresPassword = "password"
        )

        assertTrue(settings.isConfigured)
    }
}
