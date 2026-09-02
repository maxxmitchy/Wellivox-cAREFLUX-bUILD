package com.careflux.backend

import com.careflux.backend.auth.CarefluxServerAuthenticator
import com.careflux.backend.config.BackendServerConfig
import com.careflux.backend.persistence.DurableFileBackendPersistenceStore
import com.careflux.backend.provider.TwilioServerProvider
import com.careflux.backend.server.createCarefluxServer
import com.careflux.backend.service.CarefluxRealTrustedMessagingBackend

fun main(args: Array<String>) {
    val host = BackendServerConfig.HOST
    val port = BackendServerConfig.PORT
    println("==================================================")
    println("Starting Careflux Trusted Messaging Backend Service")
    println("Host: $host, Port: $port")
    println("Environment: ${BackendServerConfig.ENVIRONMENT}")
    println("Twilio Configured: ${BackendServerConfig.isConfigured()}")
    println("==================================================")

    // Fail-closed configuration check at startup (enforces production JWT secrets and credentials)
    BackendServerConfig.validateConfiguration()

    val authenticator = CarefluxServerAuthenticator()
    val persistence = DurableFileBackendPersistenceStore()
    val provider = TwilioServerProvider()
    val backendService = CarefluxRealTrustedMessagingBackend(authenticator, persistence, provider)

    val server = createCarefluxServer(
        host = host,
        port = port,
        backendService = backendService
    )

    println("Careflux Trusted Messaging Backend HTTP Server listening on http://$host:$port")
    server.start(wait = true)
}
