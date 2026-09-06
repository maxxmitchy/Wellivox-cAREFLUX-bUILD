package com.careflux.backend.persistence

import org.junit.Assert.assertNotNull
import org.junit.Test

class PostgresDriverPresenceTest {
    @Test
    fun postgresDriverIsOnBackendClasspath() {
        assertNotNull(Class.forName("org.postgresql.Driver"))
    }
}
