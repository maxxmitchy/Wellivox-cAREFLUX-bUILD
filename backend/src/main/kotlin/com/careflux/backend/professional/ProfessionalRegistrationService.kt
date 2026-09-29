package com.careflux.backend.professional

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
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
    fun getOrCreateRegistration(
        userUid: String,
        displayName: String,
        practiceMode: ProfessionalPracticeMode = ProfessionalPracticeMode.PHARMACY_AFFILIATED
    ): ProfessionalRegistration
    fun getByRegistrationId(registrationId: String): ProfessionalRegistration?
    fun saveRegistration(registration: ProfessionalRegistration)
    fun saveSubmission(submission: ProfessionalVerificationSubmission)
    fun getSubmission(registrationId: String): ProfessionalVerificationSubmission?
}

@Serializable
private data class ProfessionalRegistrationSnapshot(
    val registrations: List<ProfessionalRegistration> = emptyList(),
    val submissions: List<ProfessionalVerificationSubmission> = emptyList()
)

class DurableProfessionalRegistrationStore(
    private val storageFile: File = File(
        System.getProperty("java.io.tmpdir"),
        "careflux_professional_store/registrations.json"
    )
) : ProfessionalRegistrationStore {

    private val registrations = ConcurrentHashMap<String, ProfessionalRegistration>()
    private val submissions = ConcurrentHashMap<String, ProfessionalVerificationSubmission>()
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }

    init {
        storageFile.parentFile?.mkdirs()
        load()
    }

    override fun getByUserUid(userUid: String): ProfessionalRegistration? =
        registrations.values.firstOrNull { it.userUid == userUid }

    override fun getByRegistrationId(registrationId: String): ProfessionalRegistration? =
        registrations[registrationId]

    override fun getOrCreateRegistration(
        userUid: String,
        displayName: String,
        practiceMode: ProfessionalPracticeMode
    ): ProfessionalRegistration {
        synchronized(lock) {
            val existing = getByUserUid(userUid)
            if (existing != null) return existing
            val now = System.currentTimeMillis()
            val registration = ProfessionalRegistration(
                registrationId = "REG_" + UUID.randomUUID(),
                professionalId = "PRO_" + UUID.randomUUID(),
                userUid = userUid,
                displayName = displayName.trim(),
                practiceMode = practiceMode,
                createdAt = now,
                updatedAt = now
            )
            registrations[registration.registrationId] = registration
            flush()
            return registration
        }
    }

    override fun saveRegistration(registration: ProfessionalRegistration) {
        synchronized(lock) {
            registrations[registration.registrationId] = registration
            flush()
        }
    }

    override fun saveSubmission(submission: ProfessionalVerificationSubmission) {
        synchronized(lock) {
            submissions[submission.registrationId] = submission
            flush()
        }
    }

    override fun getSubmission(registrationId: String): ProfessionalVerificationSubmission? =
        submissions[registrationId]

    private fun load() {
        if (!storageFile.isFile || storageFile.length() == 0L) return
        try {
            val content = storageFile.readText(Charsets.UTF_8)
            if (content.isBlank()) {
                throw IllegalStateException("Professional registration state file is blank.")
            }
            val snapshot = json.decodeFromString<ProfessionalRegistrationSnapshot>(content)
            registrations.clear()
            submissions.clear()
            snapshot.registrations.forEach { registrations[it.registrationId] = it }
            snapshot.submissions.forEach { submissions[it.registrationId] = it }
        } catch (error: Exception) {
            throw IllegalStateException("Unable to load Careflux professional registration state.", error)
        }
    }

    private fun flush() {
        val snapshot = ProfessionalRegistrationSnapshot(
            registrations = registrations.values.toList(),
            submissions = submissions.values.toList()
        )
        val temp = File(storageFile.parentFile, storageFile.name + ".tmp")
        temp.writeText(json.encodeToString(snapshot))
        runCatching {
            Files.move(
                temp.toPath(),
                storageFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        }.getOrElse {
            Files.move(
                temp.toPath(),
                storageFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }
    }
}

class InMemoryProfessionalRegistrationStore : ProfessionalRegistrationStore {
    private val registrations = ConcurrentHashMap<String, ProfessionalRegistration>()
    private val submissions = ConcurrentHashMap<String, ProfessionalVerificationSubmission>()

    override fun getByUserUid(userUid: String): ProfessionalRegistration? =
        registrations.values.firstOrNull { it.userUid == userUid }

    override fun getByRegistrationId(registrationId: String): ProfessionalRegistration? =
        registrations[registrationId]

    override fun getOrCreateRegistration(
        userUid: String,
        displayName: String,
        practiceMode: ProfessionalPracticeMode
    ): ProfessionalRegistration {
        val existing = getByUserUid(userUid)
        if (existing != null) return existing
        val now = System.currentTimeMillis()
        val registration = ProfessionalRegistration(
            registrationId = "REG_" + UUID.randomUUID(),
            professionalId = "PRO_" + UUID.randomUUID(),
            userUid = userUid,
            displayName = displayName.trim(),
            practiceMode = practiceMode,
            createdAt = now,
            updatedAt = now
        )
        registrations[registration.registrationId] = registration
        return registration
    }

    override fun saveRegistration(registration: ProfessionalRegistration) {
        registrations[registration.registrationId] = registration
    }

    override fun saveSubmission(submission: ProfessionalVerificationSubmission) {
        submissions[submission.registrationId] = submission
    }

    override fun getSubmission(registrationId: String): ProfessionalVerificationSubmission? =
        submissions[registrationId]
}

class ProfessionalRegistrationService(
    private val store: ProfessionalRegistrationStore = DurableProfessionalRegistrationStore(),
    registrationStore: ProfessionalRegistrationStore? = null
) {
    private val activeStore: ProfessionalRegistrationStore = registrationStore ?: store

    fun createProfile(
        userUid: String,
        displayName: String,
        practiceMode: String = "PHARMACY_AFFILIATED"
    ): ProfessionalRegistrationResponse {
        val parsedMode = runCatching {
            ProfessionalPracticeMode.valueOf(practiceMode.trim().uppercase())
        }.getOrDefault(ProfessionalPracticeMode.PHARMACY_AFFILIATED)
        val (profile, registration) = getOrCreateProfile(userUid, displayName, parsedMode)
        return ProfessionalRegistrationResponse(
            success = true,
            profile = profile,
            registration = registration
        )
    }

    fun verifyProfessional(
        registrationId: String,
        verifiedByUserUid: String
    ): ProfessionalRegistration = verify(registrationId, verifiedByUserUid)

    fun getOrCreateProfile(
        userUid: String,
        displayName: String,
        practiceMode: ProfessionalPracticeMode = ProfessionalPracticeMode.PHARMACY_AFFILIATED
    ): Pair<ProfessionalProfile, ProfessionalRegistration> {
        require(userUid.isNotBlank()) { "userUid is required" }
        require(displayName.isNotBlank()) { "displayName is required" }
        require(displayName.trim().length <= 200) { "displayName is too long" }

        val registration = activeStore.getOrCreateRegistration(userUid, displayName, practiceMode)
        val profile = ProfessionalProfile(
            professionalId = registration.professionalId,
            userUid = registration.userUid,
            displayName = registration.displayName.ifBlank { displayName.trim() },
            verificationStatus = verificationStatusFor(registration.status),
            isActive = registration.status != ProfessionalRegistrationStatus.SUSPENDED &&
                registration.status != ProfessionalRegistrationStatus.REVOKED
        )
        return Pair(profile, registration)
    }

    fun getRegistration(userUid: String): ProfessionalRegistration? =
        activeStore.getByUserUid(userUid)

    fun routingRegistrationStore(): ProfessionalRegistrationStore = activeStore

    fun getRegistrationById(registrationId: String): ProfessionalRegistration? =
        activeStore.getByRegistrationId(registrationId)

    fun submitVerification(
        userUid: String,
        legalName: String,
        professionalRegistrationNumber: String,
        supportingDocumentReferences: List<String> = emptyList()
    ): ProfessionalRegistration {
        require(legalName.isNotBlank()) { "legalName is required" }
        require(legalName.trim().length <= 200) { "legalName is too long" }
        require(professionalRegistrationNumber.isNotBlank()) {
            "professionalRegistrationNumber is required"
        }
        require(professionalRegistrationNumber.trim().length <= 100) {
            "professionalRegistrationNumber is too long"
        }
        require(supportingDocumentReferences.size <= 10) {
            "Too many supporting document references"
        }
        require(supportingDocumentReferences.all { it.isNotBlank() && it.length <= 500 }) {
            "Invalid supporting document reference"
        }

        val existing = activeStore.getByUserUid(userUid)
            ?: error("Professional profile must be created before verification submission")

        check(
            existing.status == ProfessionalRegistrationStatus.PROFILE_CREATED ||
                existing.status == ProfessionalRegistrationStatus.REJECTED
        ) {
            "Verification cannot be submitted from " + existing.status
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

        activeStore.saveSubmission(
            ProfessionalVerificationSubmission(
                submissionId = "SUB_" + UUID.randomUUID(),
                registrationId = existing.registrationId,
                professionalId = existing.professionalId,
                legalName = legalName.trim(),
                professionalRegistrationNumber = professionalRegistrationNumber.trim(),
                submittedAt = now,
                supportingDocumentReferences = supportingDocumentReferences.filter { it.isNotBlank() }
            )
        )
        activeStore.saveRegistration(next)
        return next
    }

    fun verify(
        registrationId: String,
        reviewerUid: String
    ): ProfessionalRegistration {
        require(reviewerUid.isNotBlank()) { "reviewerUid is required" }
        val existing = activeStore.getByRegistrationId(registrationId)
            ?: error("Registration not found")
        check(existing.userUid != reviewerUid) {
            "Reviewer cannot review their own professional registration"
        }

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
        ).also(activeStore::saveRegistration)
    }

    fun reject(
        registrationId: String,
        reviewerUid: String,
        reason: String
    ): ProfessionalRegistration {
        require(reviewerUid.isNotBlank()) { "reviewerUid is required" }
        require(reason.isNotBlank()) { "rejection reason is required" }

        val existing = activeStore.getByRegistrationId(registrationId)
            ?: error("Registration not found")
        check(existing.userUid != reviewerUid) {
            "Reviewer cannot review their own professional registration"
        }

        val nextStatus = ProfessionalStateMachine.transitionProfessionalRegistration(
            existing.status,
            ProfessionalRegistrationEvent.VERIFICATION_REJECTED
        )
        val now = System.currentTimeMillis()
        return existing.copy(
            status = nextStatus,
            reviewedBy = reviewerUid,
            updatedAt = now,
            rejectionReason = reason.trim()
        ).also(activeStore::saveRegistration)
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
