package com.careflux.backend

import com.careflux.backend.professional.DurableProfessionalRegistrationStore
import com.careflux.backend.professional.InMemoryProfessionalRegistrationStore
import com.careflux.backend.professional.ProfessionalRegistrationService
import com.careflux.backend.professional.ProfessionalRegistrationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File
import java.util.UUID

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
    fun rejectedRegistration_can_be_resubmitted() {
        val service = ProfessionalRegistrationService(InMemoryProfessionalRegistrationStore())
        val created = service.getOrCreateProfile("user-1", "Jane Pharmacist")
        val submitted = service.submitVerification(
            userUid = created.first.userUid,
            legalName = "Jane Pharmacist",
            professionalRegistrationNumber = "PHARM-123"
        )

        val rejected = service.reject(submitted.registrationId, "reviewer-1", "Unable to verify registration.")
        assertEquals(ProfessionalRegistrationStatus.REJECTED, rejected.status)

        val resubmitted = service.submitVerification(
            userUid = created.first.userUid,
            legalName = "Jane Pharmacist",
            professionalRegistrationNumber = "PHARM-456"
        )
        assertEquals(ProfessionalRegistrationStatus.VERIFICATION_SUBMITTED, resubmitted.status)
    }

    @Test
    fun durableStore_survives_service_recreation() {
        val file = File(
            System.getProperty("java.io.tmpdir"),
            "careflux_professional_test_" + UUID.randomUUID() + ".json"
        )

        try {
            val first = ProfessionalRegistrationService(
                DurableProfessionalRegistrationStore(file)
            )
            val created = first.getOrCreateProfile("user-1", "Jane Pharmacist")

            val second = ProfessionalRegistrationService(
                DurableProfessionalRegistrationStore(file)
            )
            val restored = second.getRegistration("user-1")

            assertNotNull(restored)
            assertEquals(created.second.registrationId, restored?.registrationId)
            assertEquals(created.first.professionalId, restored?.professionalId)
        } finally {
            file.delete()
            file.parentFile?.let { parent ->
                if (parent.listFiles()?.isEmpty() == true) parent.delete()
            }
        }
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
