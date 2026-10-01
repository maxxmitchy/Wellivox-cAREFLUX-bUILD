package com.careflux.backend

import com.careflux.backend.auth.CarefluxServerAuthenticator
import com.careflux.backend.config.BackendServerConfig
import com.careflux.backend.persistence.DurableFileBackendPersistenceStore
import com.careflux.backend.persistence.FirestoreBackendPersistenceStore
import com.careflux.backend.professional.DurableProfessionalWorkflowStore
import com.careflux.backend.professional.FirestoreProfessionalWorkflowStore
import com.careflux.backend.professional.FirestoreProfessionalRegistrationStore
import com.careflux.backend.professional.FirestoreWhatsAppRoutingDirectory
import com.careflux.backend.professional.ProfessionalRegistrationService
import com.careflux.backend.professional.ProfessionalWorkflowService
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
    val persistence = if (BackendServerConfig.isProduction) {
        FirestoreBackendPersistenceStore()
    } else {
        DurableFileBackendPersistenceStore()
    }
    val provider = TwilioServerProvider()
    val backendService = CarefluxRealTrustedMessagingBackend(authenticator, persistence, provider)

    // Production professional workflow state must be backed by shared Firestore.
    // Local development retains the durable file store for emulator-free unit tests.
    val professionalWorkflowStore =
        if (BackendServerConfig.isProduction) {
            FirestoreProfessionalWorkflowStore()
        } else {
            DurableProfessionalWorkflowStore()
        }
    val professionalRegistrationStore =
        if (BackendServerConfig.isProduction) {
            FirestoreProfessionalRegistrationStore()
        } else {
            null
        }
    val professionalRegistrationService = ProfessionalRegistrationService(
        registrationStore = professionalRegistrationStore
    )
    val professionalRoutingDirectory =
        if (BackendServerConfig.isProduction) {
            FirestoreWhatsAppRoutingDirectory()
        } else {
            null
        }
    val professionalWorkflowService = ProfessionalWorkflowService(
        workflowStore = professionalWorkflowStore,
        registrationStore = professionalRegistrationStore ?: ProfessionalRegistrationService().routingRegistrationStore(),
        routingDirectory = professionalRoutingDirectory
            ?: ProfessionalWorkflowService().routingDirectory
    )

    val server = createCarefluxServer(
        host = host,
        port = port,
        backendService = backendService,
        professionalWorkflowService = professionalWorkflowService,
        professionalRoutingDirectory = professionalRoutingDirectory
    )

    println("Careflux Trusted Messaging Backend HTTP Server listening on http://$host:$port")
    server.start(wait = true)
}
