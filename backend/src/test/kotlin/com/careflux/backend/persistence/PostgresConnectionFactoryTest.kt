package com.careflux.backend.persistence

import org.junit.Test

class PostgresConnectionFactoryTest {
    @Test(expected = IllegalStateException::class)
    fun missingPostgresUrlFailsClosed() {
        PostgresConnectionFactory().open()
    }
}
