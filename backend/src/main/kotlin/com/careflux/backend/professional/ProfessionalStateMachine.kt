package com.careflux.backend.professional

/**
 * Centralized transition rules for the first Careflux Professional workflow.
 * Invalid transitions fail closed instead of silently mutating state.
 */
object ProfessionalStateMachine {

    fun transitionProfessionalRegistration(
        current: ProfessionalRegistrationStatus,
        event: ProfessionalRegistrationEvent
    ): ProfessionalRegistrationStatus {
        return when (current to event) {
            ProfessionalRegistrationStatus.PROFILE_CREATED to ProfessionalRegistrationEvent.VERIFICATION_SUBMITTED ->
                ProfessionalRegistrationStatus.VERIFICATION_SUBMITTED

            ProfessionalRegistrationStatus.VERIFICATION_SUBMITTED to ProfessionalRegistrationEvent.VERIFICATION_APPROVED ->
                ProfessionalRegistrationStatus.VERIFIED

            ProfessionalRegistrationStatus.VERIFICATION_SUBMITTED to ProfessionalRegistrationEvent.VERIFICATION_REJECTED ->
                ProfessionalRegistrationStatus.REJECTED

            ProfessionalRegistrationStatus.REJECTED to ProfessionalRegistrationEvent.VERIFICATION_RESUBMITTED ->
                ProfessionalRegistrationStatus.VERIFICATION_SUBMITTED

            ProfessionalRegistrationStatus.VERIFIED to ProfessionalRegistrationEvent.SUSPENDED ->
                ProfessionalRegistrationStatus.SUSPENDED

            ProfessionalRegistrationStatus.SUSPENDED to ProfessionalRegistrationEvent.REINSTATED ->
                ProfessionalRegistrationStatus.VERIFIED

            ProfessionalRegistrationStatus.VERIFIED to ProfessionalRegistrationEvent.REVOKED,
            ProfessionalRegistrationStatus.SUSPENDED to ProfessionalRegistrationEvent.REVOKED ->
                ProfessionalRegistrationStatus.REVOKED

            else -> error("Invalid professional registration transition: $current + $event")
        }
    }


    fun transitionMedicineRequest(
        current: MedicineRequestStatus,
        event: MedicineRequestEvent
    ): MedicineRequestStatus {
        return when (current to event) {
            MedicineRequestStatus.REQUESTED to MedicineRequestEvent.SEARCH_STARTED ->
                MedicineRequestStatus.SEARCHED

            MedicineRequestStatus.SEARCHED to MedicineRequestEvent.AVAILABILITY_FOUND ->
                MedicineRequestStatus.AVAILABLE

            MedicineRequestStatus.AVAILABLE to MedicineRequestEvent.RECOMMENDATION_SENT ->
                MedicineRequestStatus.RECOMMENDED

            MedicineRequestStatus.RECOMMENDED to MedicineRequestEvent.PHARMACY_CONFIRMED ->
                MedicineRequestStatus.CONFIRMED

            MedicineRequestStatus.CONFIRMED to MedicineRequestEvent.FULFILMENT_CONFIRMED ->
                MedicineRequestStatus.FULFILLED

            MedicineRequestStatus.REQUESTED to MedicineRequestEvent.CANCELLED,
            MedicineRequestStatus.SEARCHED to MedicineRequestEvent.CANCELLED,
            MedicineRequestStatus.AVAILABLE to MedicineRequestEvent.CANCELLED,
            MedicineRequestStatus.RECOMMENDED to MedicineRequestEvent.CANCELLED,
            MedicineRequestStatus.CONFIRMED to MedicineRequestEvent.CANCELLED ->
                MedicineRequestStatus.CANCELLED

            MedicineRequestStatus.REQUESTED to MedicineRequestEvent.EXPIRED,
            MedicineRequestStatus.SEARCHED to MedicineRequestEvent.EXPIRED,
            MedicineRequestStatus.AVAILABLE to MedicineRequestEvent.EXPIRED,
            MedicineRequestStatus.RECOMMENDED to MedicineRequestEvent.EXPIRED,
            MedicineRequestStatus.CONFIRMED to MedicineRequestEvent.EXPIRED ->
                MedicineRequestStatus.EXPIRED

            else -> error("Invalid medicine request transition: $current + $event")
        }
    }

    fun transitionReferral(
        current: ReferralStatus,
        event: ReferralEventType
    ): ReferralStatus {
        return when (current to event) {
            ReferralStatus.REFERRED to ReferralEventType.PHARMACY_UNAVAILABLE ->
                ReferralStatus.PHARMACY_UNAVAILABLE

            ReferralStatus.REFERRED to ReferralEventType.PHARMACY_CONFIRMED ->
                ReferralStatus.CONFIRMED

            ReferralStatus.CONFIRMED to ReferralEventType.FULFILLED ->
                ReferralStatus.FULFILLED

            ReferralStatus.REFERRED to ReferralEventType.CANCELLED,
            ReferralStatus.PHARMACY_UNAVAILABLE to ReferralEventType.CANCELLED,
            ReferralStatus.CONFIRMED to ReferralEventType.CANCELLED ->
                ReferralStatus.CANCELLED

            ReferralStatus.REFERRED to ReferralEventType.EXPIRED,
            ReferralStatus.PHARMACY_UNAVAILABLE to ReferralEventType.EXPIRED,
            ReferralStatus.CONFIRMED to ReferralEventType.EXPIRED ->
                ReferralStatus.EXPIRED

            else -> error("Invalid referral transition: $current + $event")
        }
    }

    fun transitionConsultation(
        current: ConsultationStatus,
        event: ConsultationEvent
    ): ConsultationStatus {
        return when (current to event) {
            ConsultationStatus.STARTED to ConsultationEvent.RESPONSE_STARTED ->
                ConsultationStatus.IN_PROGRESS

            ConsultationStatus.IN_PROGRESS to ConsultationEvent.COMPLETED ->
                ConsultationStatus.COMPLETED

            ConsultationStatus.COMPLETED to ConsultationEvent.FOLLOW_UP_SCHEDULED ->
                ConsultationStatus.FOLLOW_UP_REQUIRED

            ConsultationStatus.FOLLOW_UP_REQUIRED to ConsultationEvent.FOLLOW_UP_COMPLETED ->
                ConsultationStatus.COMPLETED

            ConsultationStatus.COMPLETED to ConsultationEvent.CLOSED,
            ConsultationStatus.FOLLOW_UP_REQUIRED to ConsultationEvent.CLOSED ->
                ConsultationStatus.CLOSED

            else -> error("Invalid consultation transition: $current + $event")
        }
    }
}

enum class MedicineRequestEvent {
    SEARCH_STARTED,
    AVAILABILITY_FOUND,
    RECOMMENDATION_SENT,
    PHARMACY_CONFIRMED,
    FULFILMENT_CONFIRMED,
    EXPIRED,
    CANCELLED
}

enum class ConsultationEvent {
    RESPONSE_STARTED,
    COMPLETED,
    FOLLOW_UP_SCHEDULED,
    FOLLOW_UP_COMPLETED,
    CLOSED
}


enum class ProfessionalRegistrationEvent {
    VERIFICATION_SUBMITTED,
    VERIFICATION_APPROVED,
    VERIFICATION_REJECTED,
    VERIFICATION_RESUBMITTED,
    SUSPENDED,
    REINSTATED,
    REVOKED
}
