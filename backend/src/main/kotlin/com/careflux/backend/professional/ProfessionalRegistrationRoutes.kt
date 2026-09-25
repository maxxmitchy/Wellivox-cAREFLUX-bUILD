package com.careflux.backend.professional

import com.careflux.backend.auth.ServerAuthenticationProvider
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post

fun Route.installProfessionalRegistrationRoutes(
    authenticationProvider: ServerAuthenticationProvider,
    registrationService: ProfessionalRegistrationService
) {
    get("/professional/registration") {
        val actor = authenticationProvider.authenticate(call.request.header("Authorization"))
        if (actor == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ProfessionalRegistrationResponse(
                    success = false,
                    errorCode = "UNAUTHENTICATED",
                    error = "Authentication is required."
                )
            )
            return@get
        }

        val registration = registrationService.getRegistration(actor.uid)
        if (registration == null) {
            call.respond(
                HttpStatusCode.NotFound,
                ProfessionalRegistrationResponse(
                    success = false,
                    errorCode = "REGISTRATION_NOT_FOUND",
                    error = "Professional registration was not found."
                )
            )
            return@get
        }

        val profile = registrationService.getOrCreateProfile(actor.uid, registration.displayName, registration.practiceMode).first
        call.respond(
            HttpStatusCode.OK,
            ProfessionalRegistrationResponse(
                success = true,
                profile = profile,
                registration = registration
            )
        )
    }

    post("/professional/profile") {
        val actor = authenticationProvider.authenticate(call.request.header("Authorization"))
        if (actor == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ProfessionalRegistrationResponse(
                    success = false,
                    errorCode = "UNAUTHENTICATED",
                    error = "Authentication is required."
                )
            )
            return@post
        }

        val request = runCatching { call.receive<CreateProfessionalProfileRequest>() }.getOrElse {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalRegistrationResponse(
                    success = false,
                    errorCode = "BAD_REQUEST",
                    error = "Malformed profile request."
                )
            )
            return@post
        }

        val result = runCatching {
            registrationService.getOrCreateProfile(actor.uid, request.displayName, request.practiceMode)
        }.getOrElse { error ->
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalRegistrationResponse(
                    success = false,
                    errorCode = "BAD_REQUEST",
                    error = error.message ?: "Invalid profile request."
                )
            )
            return@post
        }

        call.respond(
            HttpStatusCode.OK,
            ProfessionalRegistrationResponse(
                success = true,
                profile = result.first,
                registration = result.second
            )
        )
    }

    post("/professional/verification") {
        val actor = authenticationProvider.authenticate(call.request.header("Authorization"))
        if (actor == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ProfessionalRegistrationResponse(
                    success = false,
                    errorCode = "UNAUTHENTICATED",
                    error = "Authentication is required."
                )
            )
            return@post
        }

        val request = runCatching { call.receive<SubmitProfessionalVerificationRequest>() }.getOrElse {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalRegistrationResponse(
                    success = false,
                    errorCode = "BAD_REQUEST",
                    error = "Malformed verification request."
                )
            )
            return@post
        }

        val result = runCatching {
            registrationService.submitVerification(
                userUid = actor.uid,
                legalName = request.legalName,
                professionalRegistrationNumber = request.professionalRegistrationNumber,
                supportingDocumentReferences = request.supportingDocumentReferences
            )
        }.getOrElse { error ->
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalRegistrationResponse(
                    success = false,
                    errorCode = "BAD_REQUEST",
                    error = error.message ?: "Invalid verification request."
                )
            )
            return@post
        }

        call.respond(
            HttpStatusCode.OK,
            ProfessionalRegistrationResponse(
                success = true,
                registration = result
            )
        )
    }

    post("/professional/verification/review") {
        val actor = authenticationProvider.authenticate(call.request.header("Authorization"))
        if (actor == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ProfessionalRegistrationResponse(
                    success = false,
                    errorCode = "UNAUTHENTICATED",
                    error = "Authentication is required."
                )
            )
            return@post
        }

        if (actor.role != "Admin" && actor.role != "SuperAdmin") {
            call.respond(
                HttpStatusCode.Forbidden,
                ProfessionalRegistrationResponse(
                    success = false,
                    errorCode = "UNAUTHORIZED_ROLE",
                    error = "Professional verification review requires an authorized reviewer."
                )
            )
            return@post
        }

        val request = runCatching { call.receive<ReviewProfessionalVerificationRequest>() }.getOrElse {
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalRegistrationResponse(
                    success = false,
                    errorCode = "BAD_REQUEST",
                    error = "Malformed review request."
                )
            )
            return@post
        }

        val registration = registrationService.getRegistrationById(request.registrationId)
        if (registration == null) {
            call.respond(
                HttpStatusCode.NotFound,
                ProfessionalRegistrationResponse(
                    success = false,
                    errorCode = "REGISTRATION_NOT_FOUND",
                    error = "Professional registration was not found."
                )
            )
            return@post
        }

        if (registration.userUid == actor.uid) {
            call.respond(
                HttpStatusCode.Forbidden,
                ProfessionalRegistrationResponse(
                    success = false,
                    errorCode = "SELF_REVIEW_FORBIDDEN",
                    error = "A reviewer cannot approve or reject their own professional registration."
                )
            )
            return@post
        }

        val result = runCatching {
            if (request.approve) {
                registrationService.verify(request.registrationId, actor.uid)
            } else {
                registrationService.reject(
                    registrationId = request.registrationId,
                    reviewerUid = actor.uid,
                    reason = request.rejectionReason.orEmpty()
                )
            }
        }.getOrElse { error ->
            call.respond(
                HttpStatusCode.BadRequest,
                ProfessionalRegistrationResponse(
                    success = false,
                    errorCode = "INVALID_STATE",
                    error = error.message ?: "Professional registration cannot be reviewed in its current state."
                )
            )
            return@post
        }

        call.respond(
            HttpStatusCode.OK,
            ProfessionalRegistrationResponse(
                success = true,
                registration = result
            )
        )
    }
}
