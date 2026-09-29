package com.careflux.backend.professional

import com.careflux.backend.auth.ServerAuthenticationProvider
import com.careflux.backend.config.BackendServerConfig
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import java.util.UUID
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

fun Route.installProfessionalWorkflowRoutes(
    authenticationProvider: ServerAuthenticationProvider,
    workflowService: ProfessionalWorkflowService,
    gatewayRouter: WhatsAppGatewayRouter = WhatsAppGatewayRouter(workflowService.routingDirectory, workflowService.registrationStore)
) {
    post("/professional/workflow/medicine-request") {
        val actor = authenticationProvider.authenticate(call.request.header("Authorization"))
        if (actor == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ProfessionalWorkflowResponse(success = false, errorCode = "UNAUTHENTICATED", error = "Authentication is required.")
            )
            return@post
        }

        val payload = runCatching { call.receive<CreateMedicineRequestPayload>() }.getOrElse {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = "Malformed payload.")
            )
            return@post
        }

        try {
            val request = workflowService.createMedicineRequest(
                actingUserUid = actor.uid,
                conversationId = payload.conversationId,
                requestedProductText = payload.requestedProductText,
                patientLocationText = payload.patientLocationText,
                clientRequestId = payload.clientRequestId
            )
            call.respond(HttpStatusCode.OK, ProfessionalWorkflowResponse(success = true, medicineRequest = request))
        } catch (e: SecurityException) {
            call.respond(HttpStatusCode.Forbidden, ProfessionalWorkflowResponse(success = false, errorCode = "FORBIDDEN", error = e.message))
        } catch (e: IllegalStateException) {
            call.respond(HttpStatusCode.BadRequest, ProfessionalWorkflowResponse(success = false, errorCode = "INVALID_STATE", error = e.message))
        } catch (e: IllegalArgumentException) {
            call.respond(HttpStatusCode.BadRequest, ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = e.message))
        }
    }

    post("/professional/workflow/availability") {
        val actor = authenticationProvider.authenticate(call.request.header("Authorization"))
        if (actor == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ProfessionalWorkflowResponse(
                    success = false,
                    errorCode = "UNAUTHENTICATED",
                    error = "Authentication is required."
                )
            )
            return@post
        }

        val payload = runCatching { call.receive<RecordAvailabilityPayload>() }.getOrElse {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalWorkflowResponse(
                    success = false,
                    errorCode = "BAD_REQUEST",
                    error = "Malformed payload."
                )
            )
            return@post
        }

        if (payload.items.isNotEmpty()) {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalWorkflowResponse(
                    success = false,
                    errorCode = "CLIENT_AVAILABILITY_REJECTED",
                    error = "Client-supplied pharmacy availability is not authoritative. Submit only medicineRequestId; Careflux resolves availability from the authoritative inventory source."
                )
            )
            return@post
        }

        try {
            val result = workflowService.searchAuthoritativeAvailability(
                actingUserUid = actor.uid,
                medicineRequestId = payload.medicineRequestId
            )
            call.respond(
                HttpStatusCode.OK,
                ProfessionalWorkflowResponse(
                    success = true,
                    medicineRequest = result.first,
                    availabilityResults = result.second
                )
            )
        } catch (e: SecurityException) {
            call.respond(
                HttpStatusCode.Forbidden,
                ProfessionalWorkflowResponse(success = false, errorCode = "FORBIDDEN", error = e.message)
            )
        } catch (e: IllegalStateException) {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalWorkflowResponse(success = false, errorCode = "INVALID_STATE", error = e.message)
            )
        } catch (e: IllegalArgumentException) {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = e.message)
            )
        }
    }

    post("/professional/workflow/recommendation") {
        val actor = authenticationProvider.authenticate(call.request.header("Authorization"))
        if (actor == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ProfessionalWorkflowResponse(success = false, errorCode = "UNAUTHENTICATED", error = "Authentication is required.")
            )
            return@post
        }

        val payload = runCatching { call.receive<CreateRecommendationPayload>() }.getOrElse {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = "Malformed payload.")
            )
            return@post
        }

        try {
            val recommendation = workflowService.createRecommendation(
                actingUserUid = actor.uid,
                medicineRequestId = payload.medicineRequestId,
                pharmacyId = payload.pharmacyId,
                branchId = payload.branchId,
                productId = payload.productId,
                messageId = payload.messageId
            )
            call.respond(HttpStatusCode.OK, ProfessionalWorkflowResponse(success = true, recommendation = recommendation))
        } catch (e: SecurityException) {
            call.respond(HttpStatusCode.Forbidden, ProfessionalWorkflowResponse(success = false, errorCode = "FORBIDDEN", error = e.message))
        } catch (e: IllegalStateException) {
            call.respond(HttpStatusCode.BadRequest, ProfessionalWorkflowResponse(success = false, errorCode = "INVALID_STATE", error = e.message))
        } catch (e: IllegalArgumentException) {
            call.respond(HttpStatusCode.BadRequest, ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = e.message))
        }
    }

    post("/professional/workflow/recommendation/send") {
        val authHeader = call.request.header("Authorization")
        val actor = authenticationProvider.authenticate(authHeader)
        if (actor == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ProfessionalWorkflowResponse(success = false, errorCode = "UNAUTHENTICATED", error = "Authentication is required.")
            )
            return@post
        }

        val payload = runCatching { call.receive<SendRecommendationPayload>() }.getOrElse {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = "Malformed payload.")
            )
            return@post
        }

        try {
            val recommendation = workflowService.sendRecommendation(actor.uid, payload.recommendationId, authHeader)
            call.respond(HttpStatusCode.OK, ProfessionalWorkflowResponse(success = true, recommendation = recommendation))
        } catch (e: SecurityException) {
            call.respond(HttpStatusCode.Forbidden, ProfessionalWorkflowResponse(success = false, errorCode = "FORBIDDEN", error = e.message))
        } catch (e: IllegalStateException) {
            call.respond(HttpStatusCode.BadRequest, ProfessionalWorkflowResponse(success = false, errorCode = "INVALID_STATE", error = e.message))
        } catch (e: IllegalArgumentException) {
            call.respond(HttpStatusCode.BadRequest, ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = e.message))
        }
    }

    post("/professional/workflow/referral") {
        val actor = authenticationProvider.authenticate(call.request.header("Authorization"))
        if (actor == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ProfessionalWorkflowResponse(success = false, errorCode = "UNAUTHENTICATED", error = "Authentication is required.")
            )
            return@post
        }

        val payload = runCatching { call.receive<CreateReferralPayload>() }.getOrElse {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = "Malformed payload.")
            )
            return@post
        }

        try {
            val referral = workflowService.createReferral(actor.uid, payload.recommendationId)
            call.respond(HttpStatusCode.OK, ProfessionalWorkflowResponse(success = true, referral = referral))
        } catch (e: SecurityException) {
            call.respond(HttpStatusCode.Forbidden, ProfessionalWorkflowResponse(success = false, errorCode = "FORBIDDEN", error = e.message))
        } catch (e: IllegalStateException) {
            call.respond(HttpStatusCode.BadRequest, ProfessionalWorkflowResponse(success = false, errorCode = "INVALID_STATE", error = e.message))
        } catch (e: IllegalArgumentException) {
            call.respond(HttpStatusCode.BadRequest, ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = e.message))
        }
    }

    post("/professional/workflow/referral/alternate") {
        val actor = authenticationProvider.authenticate(call.request.header("Authorization"))
        if (actor == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ProfessionalWorkflowResponse(success = false, errorCode = "UNAUTHENTICATED", error = "Authentication is required.")
            )
            return@post
        }

        val payload = runCatching { call.receive<AlternateReferralPayload>() }.getOrElse {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = "Malformed payload.")
            )
            return@post
        }

        try {
            val result = workflowService.handlePharmacyUnavailableAndCreateAlternate(
                actingUserUid = actor.uid,
                originalReferralId = payload.originalReferralId,
                alternatePharmacyId = payload.alternatePharmacyId,
                alternateBranchId = payload.alternateBranchId,
                alternateProductId = payload.alternateProductId,
                reason = payload.reason
            )
            call.respond(
                HttpStatusCode.OK,
                ProfessionalWorkflowResponse(
                    success = true,
                    referral = result.first,
                    alternateReferral = result.second
                )
            )
        } catch (e: SecurityException) {
            call.respond(HttpStatusCode.Forbidden, ProfessionalWorkflowResponse(success = false, errorCode = "FORBIDDEN", error = e.message))
        } catch (e: IllegalStateException) {
            call.respond(HttpStatusCode.BadRequest, ProfessionalWorkflowResponse(success = false, errorCode = "INVALID_STATE", error = e.message))
        } catch (e: IllegalArgumentException) {
            call.respond(HttpStatusCode.BadRequest, ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = e.message))
        }
    }

    post("/pharmacy/workflow/referral/confirm") {
        val authHeader = call.request.header("Authorization")
        if (authenticationProvider.authenticate(authHeader) == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ProfessionalWorkflowResponse(success = false, errorCode = "UNAUTHENTICATED", error = "Authentication is required.")
            )
            return@post
        }
        val payload = runCatching { call.receive<ReferralActionPayload>() }.getOrElse {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = "Malformed payload.")
            )
            return@post
        }
        try {
            val referral = workflowService.confirmReferralAsAuthenticatedActor(authHeader, payload.referralId)
            call.respond(HttpStatusCode.OK, ProfessionalWorkflowResponse(success = true, referral = referral))
        } catch (e: SecurityException) {
            call.respond(HttpStatusCode.Forbidden, ProfessionalWorkflowResponse(success = false, errorCode = "FORBIDDEN", error = e.message))
        } catch (e: IllegalStateException) {
            call.respond(HttpStatusCode.BadRequest, ProfessionalWorkflowResponse(success = false, errorCode = "INVALID_STATE", error = e.message))
        } catch (e: IllegalArgumentException) {
            call.respond(HttpStatusCode.BadRequest, ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = e.message))
        }
    }

    post("/pharmacy/workflow/referral/fulfill") {
        val authHeader = call.request.header("Authorization")
        if (authenticationProvider.authenticate(authHeader) == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ProfessionalWorkflowResponse(success = false, errorCode = "UNAUTHENTICATED", error = "Authentication is required.")
            )
            return@post
        }
        val payload = runCatching { call.receive<ReferralActionPayload>() }.getOrElse {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = "Malformed payload.")
            )
            return@post
        }
        try {
            val referral = workflowService.fulfillReferralAsAuthenticatedActor(authHeader, payload.referralId)
            call.respond(HttpStatusCode.OK, ProfessionalWorkflowResponse(success = true, referral = referral))
        } catch (e: SecurityException) {
            call.respond(HttpStatusCode.Forbidden, ProfessionalWorkflowResponse(success = false, errorCode = "FORBIDDEN", error = e.message))
        } catch (e: IllegalStateException) {
            call.respond(HttpStatusCode.BadRequest, ProfessionalWorkflowResponse(success = false, errorCode = "INVALID_STATE", error = e.message))
        } catch (e: IllegalArgumentException) {
            call.respond(HttpStatusCode.BadRequest, ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = e.message))
        }
    }

    post("/professional/workflow/consultation/escalate") {
        val actor = authenticationProvider.authenticate(call.request.header("Authorization"))
        if (actor == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ProfessionalWorkflowResponse(success = false, errorCode = "UNAUTHENTICATED", error = "Authentication is required.")
            )
            return@post
        }

        val payload = runCatching { call.receive<EscalateConsultationPayload>() }.getOrElse {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = "Malformed payload.")
            )
            return@post
        }

        try {
            val consultation = workflowService.escalateToConsultation(
                actingUserUid = actor.uid,
                conversationId = payload.conversationId,
                clinicalNotes = payload.clinicalNotes,
                patientMessageText = payload.patientMessageText
            )
            call.respond(HttpStatusCode.OK, ProfessionalWorkflowResponse(success = true, consultation = consultation))
        } catch (e: SecurityException) {
            call.respond(HttpStatusCode.Forbidden, ProfessionalWorkflowResponse(success = false, errorCode = "FORBIDDEN", error = e.message))
        } catch (e: IllegalStateException) {
            call.respond(HttpStatusCode.BadRequest, ProfessionalWorkflowResponse(success = false, errorCode = "INVALID_STATE", error = e.message))
        } catch (e: IllegalArgumentException) {
            call.respond(HttpStatusCode.BadRequest, ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = e.message))
        }
    }

    get("/professional/whatsapp/status") {
        val actor = authenticationProvider.authenticate(call.request.header("Authorization"))
        if (actor == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                WhatsAppStatusResponse(success = false, errorCode = "UNAUTHENTICATED", error = "Authentication is required.")
            )
            return@get
        }

        try {
            val (connected, activeIdentity) = workflowService.getWhatsAppConnectionStatus(actor.uid)
            call.respond(
                HttpStatusCode.OK,
                WhatsAppStatusResponse(
                    success = true,
                    connected = connected,
                    provider = activeIdentity?.provider,
                    routingKey = activeIdentity?.routingKey,
                    identityId = activeIdentity?.identityId
                )
            )
        } catch (e: SecurityException) {
            call.respond(HttpStatusCode.Forbidden, WhatsAppStatusResponse(success = false, errorCode = "FORBIDDEN", error = e.message))
        } catch (e: Exception) {
            call.respond(HttpStatusCode.InternalServerError, WhatsAppStatusResponse(success = false, errorCode = "INTERNAL_ERROR", error = e.message))
        }
    }

    suspend fun handleWebhook(call: io.ktor.server.application.ApplicationCall) {
        val secretHeader = call.request.header("X-Careflux-Webhook-Secret")
            ?: call.request.header("X-Webhook-Secret")

        val expectedSecret = BackendServerConfig.WHATSAPP_WEBHOOK_SECRET
        val suppliedBytes = secretHeader?.toByteArray(StandardCharsets.UTF_8)
        val expectedBytes = expectedSecret.toByteArray(StandardCharsets.UTF_8)
        val secretValid = suppliedBytes != null && MessageDigest.isEqual(suppliedBytes, expectedBytes)
        if (!secretValid) {
            call.respond(
                HttpStatusCode.Unauthorized,
                WhatsAppWebhookResponse(success = false, errorCode = "UNAUTHORIZED", error = "Invalid or missing webhook secret.")
            )
            return
        }

        val payload = runCatching { call.receive<WhatsAppWebhookPayload>() }.getOrElse {
            call.respond(
                HttpStatusCode.BadRequest,
                WhatsAppWebhookResponse(success = false, errorCode = "BAD_REQUEST", error = "Webhook malformed payload.")
            )
            return
        }

        try {
            val event = WhatsAppInboundEvent(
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
            val routed = gatewayRouter.routeInbound(event)
            call.respond(
                HttpStatusCode.OK,
                WhatsAppWebhookResponse(
                    success = true,
                    isDuplicate = routed.isDuplicate,
                    messageId = routed.message.messageId,
                    conversationId = routed.conversation.conversationId,
                    professionalId = routed.professionalId
                )
            )
        } catch (e: IllegalStateException) {
            call.respond(
                HttpStatusCode.BadRequest,
                WhatsAppWebhookResponse(success = false, errorCode = "ROUTING_FAILED", error = e.message)
            )
        } catch (e: IllegalArgumentException) {
            call.respond(
                HttpStatusCode.BadRequest,
                WhatsAppWebhookResponse(success = false, errorCode = "BAD_REQUEST", error = e.message)
            )
        } catch (e: Exception) {
            call.respond(
                HttpStatusCode.InternalServerError,
                WhatsAppWebhookResponse(success = false, errorCode = "INTERNAL_ERROR", error = e.message)
            )
        }
    }

    post("/webhook/whatsapp") {
        handleWebhook(call)
    }

    post("/whatsapp/webhook") {
        handleWebhook(call)
    }
}
