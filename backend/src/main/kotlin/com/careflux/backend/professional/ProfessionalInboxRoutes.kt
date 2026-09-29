package com.careflux.backend.professional

import com.careflux.backend.auth.ServerAuthenticationProvider
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.routing.post
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

fun interface WhatsAppWebhookAuthenticator {
    fun isAuthorized(secretHeader: String?): Boolean
}

class EnvironmentWhatsAppWebhookAuthenticator(
    private val expectedSecret: String? = System.getenv("CAREFLUX_WHATSAPP_WEBHOOK_SECRET")
) : WhatsAppWebhookAuthenticator {
    override fun isAuthorized(secretHeader: String?): Boolean =
        !expectedSecret.isNullOrBlank() &&
            !secretHeader.isNullOrBlank() &&
            java.security.MessageDigest.isEqual(
                expectedSecret.toByteArray(Charsets.UTF_8),
                secretHeader.toByteArray(Charsets.UTF_8)
            )
}

fun Route.installProfessionalInboxRoutes(
    authenticationProvider: ServerAuthenticationProvider,
    registrationService: ProfessionalRegistrationService,
    routingDirectory: WhatsAppRoutingDirectory,
    gatewayRouter: WhatsAppGatewayRouter = WhatsAppGatewayRouter(
        directory = routingDirectory,
        registrationStore = registrationService.routingRegistrationStore()
    ),
    webhookAuthenticator: WhatsAppWebhookAuthenticator = EnvironmentWhatsAppWebhookAuthenticator(),
    workflowService: ProfessionalWorkflowService? = null
) {
    post("/webhooks/whatsapp/inbound") {
        if (!webhookAuthenticator.isAuthorized(call.request.header("X-Careflux-Webhook-Secret"))) {
            call.respond(
                HttpStatusCode.Unauthorized,
                WhatsAppInboundWebhookResponse(
                    success = false,
                    errorCode = "WEBHOOK_UNAUTHORIZED",
                    error = "Webhook authentication failed."
                )
            )
            return@post
        }
        val payload = runCatching { call.receive<WhatsAppInboundWebhookPayload>() }.getOrElse {
            call.respond(
                HttpStatusCode.BadRequest,
                WhatsAppInboundWebhookResponse(
                    success = false,
                    errorCode = "BAD_REQUEST",
                    error = "Malformed webhook payload."
                )
            )
            return@post
        }

        try {
            val routed = gatewayRouter.routeInbound(
                WhatsAppInboundEvent(
                    provider = payload.provider,
                    providerEventId = payload.providerEventId,
                    whatsappIdentityId = payload.whatsappIdentityId,
                    routingKey = payload.routingKey,
                    senderPhone = payload.senderPhone,
                    senderDisplayName = payload.senderDisplayName,
                    messageId = payload.messageId,
                    messageText = payload.messageText,
                    receivedAt = payload.receivedAt
                )
            )
            call.respond(
                HttpStatusCode.OK,
                WhatsAppInboundWebhookResponse(
                    success = true,
                    duplicate = routed.isDuplicate,
                    conversationId = routed.conversation.conversationId
                )
            )
        } catch (e: IllegalArgumentException) {
            call.respond(
                HttpStatusCode.BadRequest,
                WhatsAppInboundWebhookResponse(
                    success = false,
                    errorCode = "BAD_REQUEST",
                    error = e.message
                )
            )
        } catch (e: IllegalStateException) {
            call.respond(
                HttpStatusCode.Forbidden,
                WhatsAppInboundWebhookResponse(
                    success = false,
                    errorCode = "ROUTING_REJECTED",
                    error = e.message
                )
            )
        } catch (e: SecurityException) {
            call.respond(
                HttpStatusCode.Forbidden,
                WhatsAppInboundWebhookResponse(
                    success = false,
                    errorCode = "FORBIDDEN",
                    error = e.message
                )
            )
        }
    }

    get("/professional/whatsapp/connection") {
        val actor = authenticationProvider.authenticate(call.request.header("Authorization"))
        if (actor == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ProfessionalWhatsAppConnectionResponse(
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
            call.respond(
                HttpStatusCode.OK,
                ProfessionalWhatsAppConnectionResponse(
                    success = true,
                    identities = routingDirectory.listIdentities(registration.professionalId)
                )
            )
        } catch (e: SecurityException) {
            call.respond(
                HttpStatusCode.Forbidden,
                ProfessionalWhatsAppConnectionResponse(
                    success = false,
                    errorCode = "FORBIDDEN",
                    error = e.message
                )
            )
        } catch (e: IllegalStateException) {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalWhatsAppConnectionResponse(
                    success = false,
                    errorCode = "INVALID_STATE",
                    error = e.message
                )
            )
        }
    }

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
            if (registration.status != ProfessionalRegistrationStatus.VERIFIED) {
                throw SecurityException("Professional verification required.")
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
            if (registration.status != ProfessionalRegistrationStatus.VERIFIED) {
                throw SecurityException("Professional verification required.")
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

            if (conversation.professionalId != registration.professionalId) {
                throw SecurityException("Conversation does not belong to this professional.")
            }

            call.respond(
                HttpStatusCode.OK,
                ProfessionalConversationResponse(
                    success = true,
                    conversation = conversation,
                    messages = routingDirectory.listMessages(conversationId),
                    medicineRequests = workflowService?.workflowStore
                        ?.getMedicineRequestsByConversation(conversationId)
                        .orEmpty()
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
