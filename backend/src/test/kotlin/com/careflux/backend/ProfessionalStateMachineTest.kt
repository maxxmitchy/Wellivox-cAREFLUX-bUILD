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
}
