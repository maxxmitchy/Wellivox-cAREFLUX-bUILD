package com.careflux.backend

import com.careflux.backend.auth.AuthenticatedActor
import com.careflux.backend.auth.CarefluxServerAuthenticator
import com.careflux.backend.config.BackendServerConfig
import com.careflux.backend.persistence.DurableFileBackendPersistenceStore
import com.careflux.backend.provider.TwilioServerProvider
import com.careflux.backend.service.CarefluxRealTrustedMessagingBackend

fun main() {
    println("Starting Careflux Trusted Messaging Backend Service...")
    val authenticator = CarefluxServerAuthenticator()
    val persistence = DurableFileBackendPersistenceStore()
    val provider = TwilioServerProvider()
    val backendService = CarefluxRealTrustedMessagingBackend(authenticator, persistence, provider)
    
    println("Twilio configured: ${BackendServerConfig.isConfigured()}")
    println("Careflux Trusted Messaging Backend is ready.")
}
