package com.careflux.backend.server

import com.careflux.backend.config.BackendServerConfig
import com.careflux.backend.model.BackendApprovalRequest
import com.careflux.backend.model.BackendSendMessageRequest
import com.careflux.backend.service.CarefluxRealTrustedMessagingBackend
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json

fun Application.carefluxModule(backendService: CarefluxRealTrustedMessagingBackend) {
    install(ContentNegotiation) {
        json(Json {
            ignoreUnknownKeys = true
            prettyPrint = false
            isLenient = true
        })
    }

    routing {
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
                    mapOf("error" to "Malformed request body: ${e.message}", "errorCode" to "BAD_REQUEST")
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
                response.errorCode in listOf("INVALID_RECIPIENT", "MALFORMED_TEMPLATE_VARIABLES") -> HttpStatusCode.BadRequest
                response.errorCode == "DUPLICATE_TX_CONFLICT" -> HttpStatusCode.Conflict
                else -> HttpStatusCode.OK // Safe normalized error payload with 200 OK or BadGateway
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
                response.errorCode == "UNAUTHORIZED_MESSAGE_ACCESS" -> HttpStatusCode.Forbidden
                response.errorCode == "MESSAGE_NOT_FOUND" -> HttpStatusCode.NotFound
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
                    mapOf("error" to "Malformed approval request: ${e.message}", "errorCode" to "BAD_REQUEST")
                )
                return@post
            }

            val response = backendService.handleCreateApproval(request, authHeader)
            val statusCode = when {
                response.success -> HttpStatusCode.OK
                response.errorCode == "UNAUTHENTICATED" -> HttpStatusCode.Unauthorized
                response.errorCode in listOf("UNAUTHORIZED_ROLE", "UNAUTHORIZED_BRANCH") -> HttpStatusCode.Forbidden
                else -> HttpStatusCode.BadRequest
            }

            call.respond(statusCode, response)
        }
    }
}

fun createCarefluxServer(
    host: String = BackendServerConfig.HOST,
    port: Int = BackendServerConfig.PORT,
    backendService: CarefluxRealTrustedMessagingBackend = CarefluxRealTrustedMessagingBackend()
): ApplicationEngine {
    return embeddedServer(Netty, host = host, port = port) {
        carefluxModule(backendService)
    }
}
