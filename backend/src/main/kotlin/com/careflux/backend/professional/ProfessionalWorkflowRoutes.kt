package com.careflux.backend.professional

import com.careflux.backend.auth.ServerAuthenticationProvider
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import java.util.UUID

fun Route.installProfessionalWorkflowRoutes(
    authenticationProvider: ServerAuthenticationProvider,
    workflowService: ProfessionalWorkflowService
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
                ProfessionalWorkflowResponse(success = false, errorCode = "UNAUTHENTICATED", error = "Authentication is required.")
            )
            return@post
        }

        val payload = runCatching { call.receive<RecordAvailabilityPayload>() }.getOrElse {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = "Malformed payload.")
            )
            return@post
        }

        try {
            val domainResults = payload.items.map { item ->
                AvailabilityResult(
                    availabilityResultId = "AV_" + UUID.randomUUID(),
                    medicineRequestId = payload.medicineRequestId,
                    pharmacyId = item.pharmacyId,
                    branchId = item.branchId,
                    productId = item.productId,
                    displayName = item.displayName,
                    distanceMeters = item.distanceMeters,
                    availableQuantity = item.availableQuantity
                )
            }
            val result = workflowService.recordAvailability(actor.uid, payload.medicineRequestId, domainResults)
            call.respond(HttpStatusCode.OK, ProfessionalWorkflowResponse(success = true, medicineRequest = result.first))
        } catch (e: SecurityException) {
            call.respond(HttpStatusCode.Forbidden, ProfessionalWorkflowResponse(success = false, errorCode = "FORBIDDEN", error = e.message))
        } catch (e: IllegalStateException) {
            call.respond(HttpStatusCode.BadRequest, ProfessionalWorkflowResponse(success = false, errorCode = "INVALID_STATE", error = e.message))
        } catch (e: IllegalArgumentException) {
            call.respond(HttpStatusCode.BadRequest, ProfessionalWorkflowResponse(success = false, errorCode = "BAD_REQUEST", error = e.message))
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
        val actor = authenticationProvider.authenticate(call.request.header("Authorization"))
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
            val recommendation = workflowService.sendRecommendation(actor.uid, payload.recommendationId)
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
}
