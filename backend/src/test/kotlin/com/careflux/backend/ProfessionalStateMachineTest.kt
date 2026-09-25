package com.careflux.backend

import com.careflux.backend.professional.ConsultationEvent
import com.careflux.backend.professional.ConsultationStatus
import com.careflux.backend.professional.MedicineRequestEvent
import com.careflux.backend.professional.MedicineRequestStatus
import com.careflux.backend.professional.ProfessionalStateMachine
import com.careflux.backend.professional.ProfessionalOnboardingRules
import com.careflux.backend.professional.ProfessionalProfile
import com.careflux.backend.professional.ProfessionalRegistration
import com.careflux.backend.professional.ProfessionalRegistrationEvent
import com.careflux.backend.professional.ProfessionalRegistrationStatus
import com.careflux.backend.professional.ProfessionalVerificationStatus
import com.careflux.backend.professional.WhatsAppIdentity
import com.careflux.backend.professional.ReferralEventType
import com.careflux.backend.professional.ReferralStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ProfessionalStateMachineTest {

    @Test
    fun medicineRequest_follows_access_flow_without_becoming_consultation() {
        var state = MedicineRequestStatus.REQUESTED

        state = ProfessionalStateMachine.transitionMedicineRequest(
            state,
            MedicineRequestEvent.SEARCH_STARTED
        )
        state = ProfessionalStateMachine.transitionMedicineRequest(
            state,
            MedicineRequestEvent.AVAILABILITY_FOUND
        )
        state = ProfessionalStateMachine.transitionMedicineRequest(
            state,
            MedicineRequestEvent.RECOMMENDATION_SENT
        )

        assertEquals(MedicineRequestStatus.RECOMMENDED, state)
    }

    @Test
    fun medicineRequest_can_be_confirmed_then_fulfilled() {
        var state = MedicineRequestStatus.RECOMMENDED

        state = ProfessionalStateMachine.transitionMedicineRequest(
            state,
            MedicineRequestEvent.PHARMACY_CONFIRMED
        )
        state = ProfessionalStateMachine.transitionMedicineRequest(
            state,
            MedicineRequestEvent.FULFILMENT_CONFIRMED
        )

        assertEquals(MedicineRequestStatus.FULFILLED, state)
    }

    @Test
    fun invalidMedicineRequestTransition_failsClosed() {
        assertThrows(IllegalStateException::class.java) {
            ProfessionalStateMachine.transitionMedicineRequest(
                MedicineRequestStatus.REQUESTED,
                MedicineRequestEvent.FULFILMENT_CONFIRMED
            )
        }
    }

    @Test
    fun referral_can_recover_from_unavailable_pharmacy_by_creating_another_referral() {
        val state = ProfessionalStateMachine.transitionReferral(
            ReferralStatus.REFERRED,
            ReferralEventType.PHARMACY_UNAVAILABLE
        )

        assertEquals(ReferralStatus.PHARMACY_UNAVAILABLE, state)
    }

    @Test
    fun referral_can_be_confirmed_then_fulfilled() {
        var state = ReferralStatus.REFERRED

        state = ProfessionalStateMachine.transitionReferral(
            state,
            ReferralEventType.PHARMACY_CONFIRMED
        )
        state = ProfessionalStateMachine.transitionReferral(
            state,
            ReferralEventType.FULFILLED
        )

        assertEquals(ReferralStatus.FULFILLED, state)
    }

    @Test
    fun consultation_is_explicit_and_has_its_own_lifecycle() {
        var state = ConsultationStatus.STARTED

        state = ProfessionalStateMachine.transitionConsultation(
            state,
            ConsultationEvent.RESPONSE_STARTED
        )
        state = ProfessionalStateMachine.transitionConsultation(
            state,
            ConsultationEvent.COMPLETED
        )

        assertEquals(ConsultationStatus.COMPLETED, state)
    }

    @Test
    fun invalidConsultationTransition_failsClosed() {
        assertThrows(IllegalStateException::class.java) {
            ProfessionalStateMachine.transitionConsultation(
                ConsultationStatus.STARTED,
                ConsultationEvent.COMPLETED
            )
        }
    }

    @Test
    fun professionalRegistration_validTransitions_succeed() {
        var state = ProfessionalRegistrationStatus.PROFILE_CREATED
        state = ProfessionalStateMachine.transitionProfessionalRegistration(
            state,
            ProfessionalRegistrationEvent.VERIFICATION_SUBMITTED
        )
        assertEquals(ProfessionalRegistrationStatus.VERIFICATION_SUBMITTED, state)

        state = ProfessionalStateMachine.transitionProfessionalRegistration(
            state,
            ProfessionalRegistrationEvent.VERIFICATION_REJECTED
        )
        assertEquals(ProfessionalRegistrationStatus.REJECTED, state)

        state = ProfessionalStateMachine.transitionProfessionalRegistration(
            state,
            ProfessionalRegistrationEvent.VERIFICATION_RESUBMITTED
        )
        assertEquals(ProfessionalRegistrationStatus.VERIFICATION_SUBMITTED, state)

        state = ProfessionalStateMachine.transitionProfessionalRegistration(
            state,
            ProfessionalRegistrationEvent.VERIFICATION_APPROVED
        )
        assertEquals(ProfessionalRegistrationStatus.VERIFIED, state)

        state = ProfessionalStateMachine.transitionProfessionalRegistration(
            state,
            ProfessionalRegistrationEvent.SUSPENDED
        )
        assertEquals(ProfessionalRegistrationStatus.SUSPENDED, state)

        state = ProfessionalStateMachine.transitionProfessionalRegistration(
            state,
            ProfessionalRegistrationEvent.REINSTATED
        )
        assertEquals(ProfessionalRegistrationStatus.VERIFIED, state)

        state = ProfessionalStateMachine.transitionProfessionalRegistration(
            state,
            ProfessionalRegistrationEvent.REVOKED
        )
        assertEquals(ProfessionalRegistrationStatus.REVOKED, state)
    }

    @Test
    fun professionalRegistration_invalidTransitions_failClosed() {
        assertThrows(IllegalStateException::class.java) {
            ProfessionalStateMachine.transitionProfessionalRegistration(
                ProfessionalRegistrationStatus.VERIFIED,
                ProfessionalRegistrationEvent.VERIFICATION_SUBMITTED
            )
        }

        assertThrows(IllegalStateException::class.java) {
            ProfessionalStateMachine.transitionProfessionalRegistration(
                ProfessionalRegistrationStatus.REJECTED,
                ProfessionalRegistrationEvent.VERIFICATION_APPROVED
            )
        }

        assertThrows(IllegalStateException::class.java) {
            ProfessionalStateMachine.transitionProfessionalRegistration(
                ProfessionalRegistrationStatus.REVOKED,
                ProfessionalRegistrationEvent.REINSTATED
            )
        }
    }

    @Test
    fun onboardingRules_canSubmitVerification_enforcesAllInvariants() {
        val reg = ProfessionalRegistration(
            registrationId = "REG_1",
            professionalId = "PRO_1",
            userUid = "user_1",
            status = ProfessionalRegistrationStatus.PROFILE_CREATED,
            createdAt = 1000L,
            updatedAt = 1000L
        )
        val profile = ProfessionalProfile(
            professionalId = "PRO_1",
            userUid = "user_1",
            displayName = "Dr. Lola",
            isActive = true
        )

        // Valid for PROFILE_CREATED
        assertEquals(true, ProfessionalOnboardingRules.canSubmitVerification(reg, profile))

        // Valid for REJECTED
        val rejectedReg = reg.copy(status = ProfessionalRegistrationStatus.REJECTED)
        assertEquals(true, ProfessionalOnboardingRules.canSubmitVerification(rejectedReg, profile))

        // Invalid if profile belongs to different user or professional even if status is REJECTED
        val mismatchedUser = profile.copy(userUid = "other_user")
        assertEquals(false, ProfessionalOnboardingRules.canSubmitVerification(rejectedReg, mismatchedUser))

        val mismatchedPro = profile.copy(professionalId = "PRO_OTHER")
        assertEquals(false, ProfessionalOnboardingRules.canSubmitVerification(rejectedReg, mismatchedPro))

        // Invalid if profile is inactive even if status is REJECTED
        val inactiveProfile = profile.copy(isActive = false)
        assertEquals(false, ProfessionalOnboardingRules.canSubmitVerification(rejectedReg, inactiveProfile))

        // Invalid for VERIFIED, SUSPENDED, REVOKED
        assertEquals(false, ProfessionalOnboardingRules.canSubmitVerification(
            reg.copy(status = ProfessionalRegistrationStatus.VERIFIED), profile
        ))
        assertEquals(false, ProfessionalOnboardingRules.canSubmitVerification(
            reg.copy(status = ProfessionalRegistrationStatus.SUSPENDED), profile
        ))
        assertEquals(false, ProfessionalOnboardingRules.canSubmitVerification(
            reg.copy(status = ProfessionalRegistrationStatus.REVOKED), profile
        ))
    }

    @Test
    fun onboardingRules_whatsAppAndSoloPractice_requireVerifiedStatus() {
        val verifiedReg = ProfessionalRegistration(
            registrationId = "REG_1",
            professionalId = "PRO_1",
            userUid = "user_1",
            status = ProfessionalRegistrationStatus.VERIFIED,
            createdAt = 1000L,
            updatedAt = 1000L
        )
        val verifiedProfile = ProfessionalProfile(
            professionalId = "PRO_1",
            userUid = "user_1",
            displayName = "Dr. Lola",
            verificationStatus = ProfessionalVerificationStatus.VERIFIED,
            isActive = true
        )
        val identity = WhatsAppIdentity(
            identityId = "WAI_1",
            professionalId = "PRO_1",
            provider = "Twilio",
            routingKey = "rk_1",
            isActive = true
        )

        assertEquals(true, ProfessionalOnboardingRules.canConnectWhatsApp(verifiedReg, verifiedProfile))
        assertEquals(true, ProfessionalOnboardingRules.canReceivePatientMessages(verifiedReg, verifiedProfile, identity))
        assertEquals(true, ProfessionalOnboardingRules.canOperateWithoutPharmacy(verifiedReg, verifiedProfile))

        // Fails if suspended
        val suspendedReg = verifiedReg.copy(status = ProfessionalRegistrationStatus.SUSPENDED)
        assertEquals(false, ProfessionalOnboardingRules.canConnectWhatsApp(suspendedReg, verifiedProfile))

        // Fails if identity inactive
        val inactiveIdentity = identity.copy(isActive = false)
        assertEquals(false, ProfessionalOnboardingRules.canReceivePatientMessages(verifiedReg, verifiedProfile, inactiveIdentity))

        // Fails if identity has different professionalId
        val wrongProIdentity = identity.copy(professionalId = "PRO_OTHER")
        assertEquals(false, ProfessionalOnboardingRules.canReceivePatientMessages(verifiedReg, verifiedProfile, wrongProIdentity))
    }

    @Test
    fun medicineRequest_terminalStatesCannotBeReopened() {
        val terminalStates = listOf(
            MedicineRequestStatus.FULFILLED,
            MedicineRequestStatus.CANCELLED,
            MedicineRequestStatus.EXPIRED
        )
        val allEvents = MedicineRequestEvent.values()

        for (terminal in terminalStates) {
            for (event in allEvents) {
                assertThrows(IllegalStateException::class.java) {
                    ProfessionalStateMachine.transitionMedicineRequest(terminal, event)
                }
            }
        }
    }

    @Test
    fun referral_terminalStatesCannotBeReopened() {
        val terminalStates = listOf(
            ReferralStatus.FULFILLED,
            ReferralStatus.CANCELLED,
            ReferralStatus.EXPIRED
        )
        val allEvents = ReferralEventType.values()

        for (terminal in terminalStates) {
            for (event in allEvents) {
                assertThrows(IllegalStateException::class.java) {
                    ProfessionalStateMachine.transitionReferral(terminal, event)
                }
            }
        }
    }

    @Test
    fun consultation_closedStateIsTerminal() {
        val allEvents = ConsultationEvent.values()
        for (event in allEvents) {
            assertThrows(IllegalStateException::class.java) {
                ProfessionalStateMachine.transitionConsultation(ConsultationStatus.CLOSED, event)
            }
        }
    }
}
