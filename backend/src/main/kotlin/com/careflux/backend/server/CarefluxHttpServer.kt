package com.careflux.backend.server

import com.careflux.backend.config.BackendServerConfig
import com.careflux.backend.model.BackendApprovalRequest
import com.careflux.backend.model.BackendSendMessageRequest
import com.careflux.backend.service.CarefluxRealTrustedMessagingBackend
import com.careflux.backend.auth.CarefluxServerAuthenticator
import com.careflux.backend.auth.ServerAuthenticationProvider
import com.careflux.backend.professional.ProfessionalRegistrationService
import com.careflux.backend.professional.ProfessionalWorkflowService
import com.careflux.backend.professional.PharmacyAvailabilityProvider
import com.careflux.backend.professional.FirestorePharmacyAvailabilityProvider
import com.careflux.backend.professional.DurableWhatsAppRoutingDirectory
import com.careflux.backend.professional.InMemoryWhatsAppRoutingDirectory
import com.careflux.backend.professional.WhatsAppRoutingDirectory
import com.careflux.backend.professional.installProfessionalInboxRoutes
import com.careflux.backend.professional.installProfessionalRegistrationRoutes
import com.careflux.backend.professional.installProfessionalWorkflowRoutes
import com.careflux.backend.professional.WhatsAppWebhookAuthenticator
import com.careflux.backend.professional.EnvironmentWhatsAppWebhookAuthenticator
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.cio.CIO
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json

fun Application.carefluxModule(
    backendService: CarefluxRealTrustedMessagingBackend,
    authenticationProvider: ServerAuthenticationProvider = CarefluxServerAuthenticator(),
    professionalRegistrationService: ProfessionalRegistrationService = ProfessionalRegistrationService(),
    professionalWorkflowService: ProfessionalWorkflowService? = null,
    professionalAvailabilityProvider: PharmacyAvailabilityProvider? = null,
    professionalRoutingDirectory: WhatsAppRoutingDirectory? = null,
    whatsappWebhookAuthenticator: WhatsAppWebhookAuthenticator = EnvironmentWhatsAppWebhookAuthenticator()
) {
    val effectiveRoutingDirectory = professionalRoutingDirectory
        ?: professionalWorkflowService?.routingDirectory
        ?: DurableWhatsAppRoutingDirectory()
    if (BackendServerConfig.isProduction &&
        professionalWorkflowService?.workflowStore is com.careflux.backend.professional.DurableProfessionalWorkflowStore
    ) {
        throw IllegalStateException(
            "Production professional workflow cannot use DurableProfessionalWorkflowStore. " +
                "Configure a shared transactional ProfessionalWorkflowStore."
        )
    }

    val effectiveProfessionalWorkflowService =
        (professionalWorkflowService ?: ProfessionalWorkflowService(
            registrationStore = professionalRegistrationService.routingRegistrationStore(),
            routingDirectory = effectiveRoutingDirectory,
            authenticationProvider = authenticationProvider,
            trustedMessagingBackend = backendService,
            availabilityProvider = professionalAvailabilityProvider ?: FirestorePharmacyAvailabilityProvider()
        )).withBackendDefaults(
            authenticationProvider = authenticationProvider,
            trustedMessagingBackend = backendService
        )
    install(ContentNegotiation) {
        json(Json {
            ignoreUnknownKeys = true
            prettyPrint = false
            isLenient = true
            encodeDefaults = true
        })
    }

    routing {
        installProfessionalRegistrationRoutes(authenticationProvider, professionalRegistrationService)
        installProfessionalWorkflowRoutes(authenticationProvider, effectiveProfessionalWorkflowService)
        installProfessionalInboxRoutes(
            authenticationProvider = authenticationProvider,
            registrationService = professionalRegistrationService,
            routingDirectory = effectiveRoutingDirectory,
            webhookAuthenticator = whatsappWebhookAuthenticator,
            workflowService = effectiveProfessionalWorkflowService
        )

        get("/health") {
            call.respond(
                HttpStatusCode.OK,
                mapOf(
                    "status" to "UP",
                    "service" to "CarefluxTrustedMessagingBackend",
                    "provider" to "Twilio",
                    "configured" to BackendServerConfig.isConfigured().toString(),
                    "environment" to BackendServerConfig.ENVIRONMENT
                )
            )
        }

        get("/messaging/health") {
            call.respond(
                HttpStatusCode.OK,
                mapOf(
                    "status" to "UP",
                    "configured" to BackendServerConfig.isConfigured().toString()
                )
            )
        }

        post("/messaging/send") {
            val authHeader = call.request.header("Authorization")
            val request = try {
                call.receive<BackendSendMessageRequest>()
            } catch (e: Exception) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    mapOf("error" to "Malformed request body format.", "errorCode" to "BAD_REQUEST")
                )
                return@post
            }

            val response = backendService.handleSendMessage(request, authHeader)
            val statusCode = when {
                response.success -> HttpStatusCode.OK
                response.errorCode == "UNAUTHENTICATED" -> HttpStatusCode.Unauthorized
                response.errorCode in listOf(
                    "UNAUTHORIZED_BRANCH",
                    "ACTOR_IDENTITY_MISMATCH",
                    "HUMAN_APPROVAL_REQUIRED",
                    "UNAUTHORIZED_RECIPIENT",
                    "APPROVAL_PAYLOAD_MISMATCH",
                    "POLICY_REJECTED"
                ) -> HttpStatusCode.Forbidden
                response.errorCode in listOf("INVALID_RECIPIENT", "MALFORMED_TEMPLATE_VARIABLES", "BAD_REQUEST") -> HttpStatusCode.BadRequest
                response.errorCode == "DUPLICATE_TX_CONFLICT" -> HttpStatusCode.Conflict
                response.errorCategory in listOf(
                    com.careflux.backend.model.BackendErrorCategory.TEMPORARY_PROVIDER_FAILURE,
                    com.careflux.backend.model.BackendErrorCategory.RATE_LIMITED,
                    com.careflux.backend.model.BackendErrorCategory.NETWORK_FAILURE
                ) || response.errorCode in listOf(
                    "PROVIDER_DISPATCH_FAILURE",
                    "SERVER_CREDENTIALS_MISSING",
                    "CONFIG_MISSING_SMS_NUMBER",
                    "CONFIG_MISSING_WHATSAPP_SENDER",
                    "PROVIDER_ERROR"
                ) -> HttpStatusCode.BadGateway
                else -> HttpStatusCode.InternalServerError
            }

            call.respond(statusCode, response)
        }

        get("/messaging/status/{providerMessageId}") {
            val authHeader = call.request.header("Authorization")
            val providerMessageId = call.parameters["providerMessageId"]
            if (providerMessageId.isNullOrBlank()) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    mapOf("error" to "Missing providerMessageId", "errorCode" to "BAD_REQUEST")
                )
                return@get
            }

            val response = backendService.handleQueryDeliveryStatus(providerMessageId, authHeader)
            val statusCode = when {
                response.errorCode == "UNAUTHENTICATED" -> HttpStatusCode.Unauthorized
                response.errorCode in listOf("UNAUTHORIZED_MESSAGE_ACCESS", "UNAUTHORIZED_BRANCH") -> HttpStatusCode.Forbidden
                response.errorCode == "MESSAGE_NOT_FOUND" -> HttpStatusCode.NotFound
                response.errorCode == "BAD_REQUEST" -> HttpStatusCode.BadRequest
                !response.errorMessage.isNullOrBlank() && response.status == "UNKNOWN" -> HttpStatusCode.BadGateway
                else -> HttpStatusCode.OK
            }

            call.respond(statusCode, response)
        }

        post("/messaging/approve") {
            val authHeader = call.request.header("Authorization")
            val request = try {
                call.receive<BackendApprovalRequest>()
            } catch (e: Exception) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    mapOf("error" to "Malformed approval request format.", "errorCode" to "BAD_REQUEST")
                )
                return@post
            }

            val response = backendService.handleCreateApproval(request, authHeader)
            val statusCode = when {
                response.success -> HttpStatusCode.OK
                response.errorCode == "UNAUTHENTICATED" -> HttpStatusCode.Unauthorized
                response.errorCode in listOf("UNAUTHORIZED_ROLE", "UNAUTHORIZED_BRANCH") -> HttpStatusCode.Forbidden
                response.errorCode == "BAD_REQUEST" -> HttpStatusCode.BadRequest
                else -> HttpStatusCode.InternalServerError
            }

            call.respond(statusCode, response)
        }
    }
}

fun createCarefluxServer(
    host: String = BackendServerConfig.HOST,
    port: Int = BackendServerConfig.PORT,
    backendService: CarefluxRealTrustedMessagingBackend = CarefluxRealTrustedMessagingBackend(),
    authenticationProvider: ServerAuthenticationProvider = CarefluxServerAuthenticator(),
    professionalRegistrationService: ProfessionalRegistrationService = ProfessionalRegistrationService(),
    professionalWorkflowService: ProfessionalWorkflowService? = null,
    professionalAvailabilityProvider: PharmacyAvailabilityProvider? = null,
    professionalRoutingDirectory: WhatsAppRoutingDirectory? = null,
    whatsappWebhookAuthenticator: WhatsAppWebhookAuthenticator = EnvironmentWhatsAppWebhookAuthenticator()
): ApplicationEngine {
    val effectiveDirectory = professionalRoutingDirectory
        ?: professionalWorkflowService?.routingDirectory
        ?: InMemoryWhatsAppRoutingDirectory()
    return embeddedServer(CIO, host = host, port = port) {
        carefluxModule(
            backendService = backendService,
            authenticationProvider = authenticationProvider,
            professionalRegistrationService = professionalRegistrationService,
            professionalWorkflowService = professionalWorkflowService,
            professionalAvailabilityProvider = professionalAvailabilityProvider,
            professionalRoutingDirectory = effectiveDirectory,
            whatsappWebhookAuthenticator = whatsappWebhookAuthenticator
        )
    }
}
