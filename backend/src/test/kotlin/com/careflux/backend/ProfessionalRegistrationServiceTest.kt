package com.careflux.backend

import com.careflux.backend.professional.InMemoryProfessionalRegistrationStore
import com.careflux.backend.professional.ProfessionalRegistrationService
import com.careflux.backend.professional.ProfessionalRegistrationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ProfessionalRegistrationServiceTest {

    @Test
    fun createProfile_isIdempotentForSameUser() {
        val service = ProfessionalRegistrationService(InMemoryProfessionalRegistrationStore())

        val first = service.getOrCreateProfile("user-1", "Jane Pharmacist")
        val second = service.getOrCreateProfile("user-1", "Jane Pharmacist")

        assertEquals(first.second.registrationId, second.second.registrationId)
        assertEquals(first.first.professionalId, second.first.professionalId)
    }

    @Test
    fun submitVerification_movesProfileToPendingReview() {
        val service = ProfessionalRegistrationService(InMemoryProfessionalRegistrationStore())
        val created = service.getOrCreateProfile("user-1", "Jane Pharmacist")

        val submitted = service.submitVerification(
            userUid = created.first.userUid,
            legalName = "Jane Pharmacist",
            professionalRegistrationNumber = "PHARM-123"
        )

        assertEquals(
            ProfessionalRegistrationStatus.VERIFICATION_SUBMITTED,
            submitted.status
        )
    }

    @Test
    fun verify_movesRegistrationToVerified() {
        val service = ProfessionalRegistrationService(InMemoryProfessionalRegistrationStore())
        val created = service.getOrCreateProfile("user-1", "Jane Pharmacist")
        val submitted = service.submitVerification(
            userUid = created.first.userUid,
            legalName = "Jane Pharmacist",
            professionalRegistrationNumber = "PHARM-123"
        )

        val verified = service.verify(submitted.registrationId, "reviewer-1")

        assertEquals(ProfessionalRegistrationStatus.VERIFIED, verified.status)
        assertEquals("reviewer-1", verified.reviewedBy)
        assertNotNull(verified.verifiedAt)
    }
}
