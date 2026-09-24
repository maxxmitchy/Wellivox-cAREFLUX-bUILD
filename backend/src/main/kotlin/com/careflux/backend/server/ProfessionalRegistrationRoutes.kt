package com.careflux.backend.server

import com.careflux.backend.auth.ServerAuthenticationProvider
import com.careflux.backend.professional.CreateProfessionalProfileRequest
import com.careflux.backend.professional.ProfessionalRegistrationResponse
import com.careflux.backend.professional.ProfessionalRegistrationService
import com.careflux.backend.professional.ReviewProfessionalVerificationRequest
import com.careflux.backend.professional.SubmitProfessionalVerificationRequest
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post

fun Route.installProfessionalRegistrationRoutes(
    authenticationProvider: ServerAuthenticationProvider,
    service: ProfessionalRegistrationService
) {
    get("/professional/registration") {
        val actor = authenticationProvider.authenticate(call.request.headers["Authorization"])
        if (actor == null) {
            call.respond(HttpStatusCode.Unauthorized, ProfessionalRegistrationResponse(
                success = false, errorCode = "UNAUTHENTICATED",
                error = "Valid Careflux session token required."
            ))
            return@get
        }

        val registration = service.getRegistration(actor.uid)
        if (registration == null) {
            call.respond(HttpStatusCode.NotFound, ProfessionalRegistrationResponse(
                success = false, errorCode = "NOT_FOUND",
                error = "Professional registration not found."
            ))
        } else {
            call.respond(HttpStatusCode.OK, ProfessionalRegistrationResponse(
                success = true, registration = registration
            ))
        }
    }

    post("/professional/profile") {
        val actor = authenticationProvider.authenticate(call.request.headers["Authorization"])
        if (actor == null) {
            call.respond(HttpStatusCode.Unauthorized, ProfessionalRegistrationResponse(
                success = false, errorCode = "UNAUTHENTICATED",
                error = "Valid Careflux session token required."
            ))
            return@post
        }

        val request = runCatching { call.receive<CreateProfessionalProfileRequest>() }.getOrElse {
            call.respond(HttpStatusCode.BadRequest, ProfessionalRegistrationResponse(
                success = false, errorCode = "BAD_REQUEST",
                error = "Malformed professional profile request."
            ))
            return@post
        }

        runCatching {
            service.getOrCreateProfile(actor.uid, request.displayName)
        }.onSuccess { result ->
            call.respond(HttpStatusCode.OK, ProfessionalRegistrationResponse(
                success = true, profile = result.first, registration = result.second
            ))
        }.onFailure {
            call.respond(HttpStatusCode.BadRequest, ProfessionalRegistrationResponse(
                success = false, errorCode = "INVALID_PROFILE",
                error = it.message ?: "Unable to create professional profile."
            ))
        }
    }

    post("/professional/verification") {
        val actor = authenticationProvider.authenticate(call.request.headers["Authorization"])
        if (actor == null) {
            call.respond(HttpStatusCode.Unauthorized, ProfessionalRegistrationResponse(
                success = false, errorCode = "UNAUTHENTICATED",
                error = "Valid Careflux session token required."
            ))
            return@post
        }

        val request = runCatching { call.receive<SubmitProfessionalVerificationRequest>() }.getOrElse {
            call.respond(HttpStatusCode.BadRequest, ProfessionalRegistrationResponse(
                success = false, errorCode = "BAD_REQUEST",
                error = "Malformed verification request."
            ))
            return@post
        }

        runCatching {
            service.submitVerification(
                userUid = actor.uid,
                legalName = request.legalName,
                professionalRegistrationNumber = request.professionalRegistrationNumber,
                supportingDocumentReferences = request.supportingDocumentReferences
            )
        }.onSuccess {
            call.respond(HttpStatusCode.OK, ProfessionalRegistrationResponse(
                success = true, registration = it
            ))
        }.onFailure {
            call.respond(HttpStatusCode.BadRequest, ProfessionalRegistrationResponse(
                success = false, errorCode = "INVALID_VERIFICATION",
                error = it.message ?: "Unable to submit verification."
            ))
        }
    }

    post("/professional/verification/review") {
        val actor = authenticationProvider.authenticate(call.request.headers["Authorization"])
        if (actor == null) {
            call.respond(HttpStatusCode.Unauthorized, ProfessionalRegistrationResponse(
                success = false, errorCode = "UNAUTHENTICATED",
                error = "Valid Careflux session token required."
            ))
            return@post
        }

        if (actor.role !in setOf("Admin", "SuperAdmin")) {
            call.respond(HttpStatusCode.Forbidden, ProfessionalRegistrationResponse(
                success = false, errorCode = "UNAUTHORIZED_REVIEWER",
                error = "Only authorized Careflux reviewers can verify professionals."
            ))
            return@post
        }

        val request = runCatching { call.receive<ReviewProfessionalVerificationRequest>() }.getOrElse {
            call.respond(HttpStatusCode.BadRequest, ProfessionalRegistrationResponse(
                success = false, errorCode = "BAD_REQUEST",
                error = "Malformed review request."
            ))
            return@post
        }

        val target = service.getRegistrationById(request.registrationId)
        if (target == null) {
            call.respond(HttpStatusCode.NotFound, ProfessionalRegistrationResponse(
                success = false, errorCode = "NOT_FOUND",
                error = "Professional registration not found."
            ))
            return@post
        }

        if (target.userUid == actor.uid) {
            call.respond(HttpStatusCode.Forbidden, ProfessionalRegistrationResponse(
                success = false, errorCode = "SELF_REVIEW_FORBIDDEN",
                error = "A reviewer cannot verify their own professional registration."
            ))
            return@post
        }

        runCatching {
            if (request.approve) {
                service.verify(request.registrationId, actor.uid)
            } else {
                service.reject(
                    registrationId = request.registrationId,
                    reviewerUid = actor.uid,
                    reason = request.rejectionReason.orEmpty()
                )
            }
        }.onSuccess {
            call.respond(HttpStatusCode.OK, ProfessionalRegistrationResponse(
                success = true, registration = it
            ))
        }.onFailure {
            call.respond(HttpStatusCode.BadRequest, ProfessionalRegistrationResponse(
                success = false, errorCode = "INVALID_REVIEW",
                error = it.message ?: "Unable to review verification."
            ))
        }
    }
}
