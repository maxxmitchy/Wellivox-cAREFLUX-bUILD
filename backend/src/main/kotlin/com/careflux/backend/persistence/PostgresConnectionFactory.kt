package com.careflux.backend.persistence

import com.careflux.backend.config.OperationalDataConfig
import java.sql.Connection
import java.sql.DriverManager

/** Server-only PostgreSQL connection factory. No connection is opened at startup. */
class PostgresConnectionFactory(
    private val config: OperationalDataConfig = OperationalDataConfig
) {
    fun open(): Connection {
        val url = config.postgresUrl
            ?: throw IllegalStateException("CAREFLUX_POSTGRES_URL is not configured")
        val user = config.postgresUser
            ?: throw IllegalStateException("CAREFLUX_POSTGRES_USER is not configured")
        val password = config.postgresPassword
            ?: throw IllegalStateException("CAREFLUX_POSTGRES_PASSWORD is not configured")

        return DriverManager.getConnection(url, user, password)
    }
}
