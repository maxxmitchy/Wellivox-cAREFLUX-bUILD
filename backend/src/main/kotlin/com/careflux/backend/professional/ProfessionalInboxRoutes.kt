package com.careflux.backend.professional

import com.careflux.backend.auth.ServerAuthenticationProvider
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.request.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

fun Route.installProfessionalInboxRoutes(
    authenticationProvider: ServerAuthenticationProvider,
    registrationService: ProfessionalRegistrationService,
    routingDirectory: WhatsAppRoutingDirectory
) {
    get("/professional/inbox") {
        val actor = authenticationProvider.authenticate(call.request.header("Authorization"))
        if (actor == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ProfessionalInboxResponse(
                    success = false,
                    errorCode = "UNAUTHENTICATED",
                    error = "Authentication is required."
                )
            )
            return@get
        }

        try {
            val registration = registrationService.getRegistration(actor.uid)
                ?: throw SecurityException("Professional registration not found.")
            check(registration.status == ProfessionalRegistrationStatus.VERIFIED) {
                "Professional verification required."
            }

            val conversations = routingDirectory.listConversations(registration.professionalId)
                .map { conversation ->
                    val messages = routingDirectory.listMessages(conversation.conversationId)
                    ProfessionalConversationSummary(
                        conversation = conversation,
                        lastMessage = messages.lastOrNull(),
                        messageCount = messages.size
                    )
                }

            call.respond(
                HttpStatusCode.OK,
                ProfessionalInboxResponse(success = true, conversations = conversations)
            )
        } catch (e: SecurityException) {
            call.respond(
                HttpStatusCode.Forbidden,
                ProfessionalInboxResponse(success = false, errorCode = "FORBIDDEN", error = e.message)
            )
        } catch (e: IllegalStateException) {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalInboxResponse(success = false, errorCode = "INVALID_STATE", error = e.message)
            )
        }
    }

    get("/professional/inbox/{conversationId}") {
        val actor = authenticationProvider.authenticate(call.request.header("Authorization"))
        if (actor == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ProfessionalConversationResponse(
                    success = false,
                    errorCode = "UNAUTHENTICATED",
                    error = "Authentication is required."
                )
            )
            return@get
        }

        val conversationId = call.parameters["conversationId"]
        if (conversationId.isNullOrBlank()) {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalConversationResponse(
                    success = false,
                    errorCode = "BAD_REQUEST",
                    error = "conversationId is required."
                )
            )
            return@get
        }

        try {
            val registration = registrationService.getRegistration(actor.uid)
                ?: throw SecurityException("Professional registration not found.")
            check(registration.status == ProfessionalRegistrationStatus.VERIFIED) {
                "Professional verification required."
            }

            val conversation = routingDirectory.findConversationByConversationId(conversationId)
                ?: run {
                    call.respond(
                        HttpStatusCode.NotFound,
                        ProfessionalConversationResponse(
                            success = false,
                            errorCode = "NOT_FOUND",
                            error = "Conversation not found."
                        )
                    )
                    return@get
                }

            check(conversation.professionalId == registration.professionalId) {
                "Conversation does not belong to this professional."
            }

            call.respond(
                HttpStatusCode.OK,
                ProfessionalConversationResponse(
                    success = true,
                    conversation = conversation,
                    messages = routingDirectory.listMessages(conversationId)
                )
            )
        } catch (e: SecurityException) {
            call.respond(
                HttpStatusCode.Forbidden,
                ProfessionalConversationResponse(success = false, errorCode = "FORBIDDEN", error = e.message)
            )
        } catch (e: IllegalStateException) {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalConversationResponse(success = false, errorCode = "INVALID_STATE", error = e.message)
            )
        }
    }
}
