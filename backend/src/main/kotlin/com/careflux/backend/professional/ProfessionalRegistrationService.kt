package com.careflux.backend.professional

import kotlinx.serialization.Serializable
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class ProfessionalVerificationSubmission(
    val submissionId: String,
    val registrationId: String,
    val professionalId: String,
    val legalName: String,
    val professionalRegistrationNumber: String,
    val submittedAt: Long,
    val supportingDocumentReferences: List<String> = emptyList()
)

interface ProfessionalRegistrationStore {
    fun getByUserUid(userUid: String): ProfessionalRegistration?
    fun getByRegistrationId(registrationId: String): ProfessionalRegistration?
    fun saveRegistration(registration: ProfessionalRegistration)
    fun saveSubmission(submission: ProfessionalVerificationSubmission)
    fun getSubmission(registrationId: String): ProfessionalVerificationSubmission?
}

class DurableProfessionalRegistrationStore(
    private val storageDir: File = File(
        System.getProperty("java.io.tmpdir"),
        "careflux_professional_store"
    )
) : ProfessionalRegistrationStore {

    private val registrations = ConcurrentHashMap<String, ProfessionalRegistration>()
    private val submissions = ConcurrentHashMap<String, ProfessionalVerificationSubmission>()
    private val lock = Any()

    init {
        storageDir.mkdirs()
    }

    override fun getByUserUid(userUid: String): ProfessionalRegistration? =
        registrations.values.firstOrNull { it.userUid == userUid }

    override fun getByRegistrationId(registrationId: String): ProfessionalRegistration? =
        registrations[registrationId]

    override fun saveRegistration(registration: ProfessionalRegistration) {
        synchronized(lock) {
            registrations[registration.registrationId] = registration
        }
    }

    override fun saveSubmission(submission: ProfessionalVerificationSubmission) {
        synchronized(lock) {
            submissions[submission.registrationId] = submission
        }
    }

    override fun getSubmission(registrationId: String): ProfessionalVerificationSubmission? =
        submissions[registrationId]
}

class ProfessionalRegistrationService(
    private val store: ProfessionalRegistrationStore = DurableProfessionalRegistrationStore()
) {

    fun getOrCreateProfile(
        userUid: String,
        displayName: String
    ): Pair<ProfessionalProfile, ProfessionalRegistration> {
        require(userUid.isNotBlank()) { "userUid is required" }
        require(displayName.isNotBlank()) { "displayName is required" }

        val existing = store.getByUserUid(userUid)
        if (existing != null) {
            return Pair(
                ProfessionalProfile(
                    professionalId = existing.professionalId,
                    userUid = existing.userUid,
                    displayName = displayName,
                    verificationStatus = verificationStatusFor(existing.status)
                ),
                existing
            )
        }

        val now = System.currentTimeMillis()
        val professionalId = "PRO_${UUID.randomUUID()}"
        val registration = ProfessionalRegistration(
            registrationId = "REG_${UUID.randomUUID()}",
            professionalId = professionalId,
            userUid = userUid,
            createdAt = now,
            updatedAt = now
        )
        val profile = ProfessionalProfile(
            professionalId = professionalId,
            userUid = userUid,
            displayName = displayName
        )
        store.saveRegistration(registration)
        return Pair(profile, registration)
    }

    fun submitVerification(
        userUid: String,
        legalName: String,
        professionalRegistrationNumber: String,
        supportingDocumentReferences: List<String> = emptyList()
    ): ProfessionalRegistration {
        require(legalName.isNotBlank()) { "legalName is required" }
        require(professionalRegistrationNumber.isNotBlank()) {
            "professionalRegistrationNumber is required"
        }

        val existing = store.getByUserUid(userUid)
            ?: error("Professional profile must be created before verification submission")

        check(existing.status == ProfessionalRegistrationStatus.PROFILE_CREATED ||
            existing.status == ProfessionalRegistrationStatus.REJECTED) {
            "Verification cannot be submitted from ${existing.status}"
        }

        val now = System.currentTimeMillis()
        val nextStatus = ProfessionalStateMachine.transitionProfessionalRegistration(
            existing.status,
            if (existing.status == ProfessionalRegistrationStatus.REJECTED) {
                ProfessionalRegistrationEvent.VERIFICATION_RESUBMITTED
            } else {
                ProfessionalRegistrationEvent.VERIFICATION_SUBMITTED
            }
        )
        val next = existing.copy(
            status = nextStatus,
            submittedAt = now,
            updatedAt = now,
            rejectionReason = null
        )

        store.saveSubmission(
            ProfessionalVerificationSubmission(
                submissionId = "SUB_${UUID.randomUUID()}",
                registrationId = existing.registrationId,
                professionalId = existing.professionalId,
                legalName = legalName.trim(),
                professionalRegistrationNumber = professionalRegistrationNumber.trim(),
                submittedAt = now,
                supportingDocumentReferences = supportingDocumentReferences.filter { it.isNotBlank() }
            )
        )
        store.saveRegistration(next)
        return next
    }

    fun verify(
        registrationId: String,
        reviewerUid: String
    ): ProfessionalRegistration {
        require(reviewerUid.isNotBlank()) { "reviewerUid is required" }
        val existing = store.getByRegistrationId(registrationId)
            ?: error("Registration not found")

        val nextStatus = ProfessionalStateMachine.transitionProfessionalRegistration(
            existing.status,
            ProfessionalRegistrationEvent.VERIFICATION_APPROVED
        )
        val now = System.currentTimeMillis()
        return existing.copy(
            status = nextStatus,
            verifiedAt = now,
            reviewedBy = reviewerUid,
            updatedAt = now,
            rejectionReason = null
        ).also(store::saveRegistration)
    }

    private fun verificationStatusFor(
        status: ProfessionalRegistrationStatus
    ): ProfessionalVerificationStatus = when (status) {
        ProfessionalRegistrationStatus.VERIFIED -> ProfessionalVerificationStatus.VERIFIED
        ProfessionalRegistrationStatus.SUSPENDED -> ProfessionalVerificationStatus.SUSPENDED
        ProfessionalRegistrationStatus.REVOKED -> ProfessionalVerificationStatus.REVOKED
        else -> ProfessionalVerificationStatus.PENDING
    }
}
