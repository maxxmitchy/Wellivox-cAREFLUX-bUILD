package com.careflux.backend.professional

import com.google.cloud.firestore.DocumentReference
import com.google.cloud.firestore.DocumentSnapshot
import com.google.cloud.firestore.Firestore
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.UUID

/** Shared, authoritative professional registration persistence. */
class FirestoreProfessionalRegistrationStore(
    private val firestore: Firestore = FirebaseAdminFirestore.get()
) : ProfessionalRegistrationStore {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = true
    }

    override fun getByUserUid(userUid: String): ProfessionalRegistration? {
        require(userUid.isNotBlank()) { "userUid cannot be blank." }
        val key = userUidKeyRef(userUid).get().get()
        if (!key.exists()) return null
        val registrationId = key.getString(FIELD_REGISTRATION_ID)
            ?: throw IllegalStateException("Professional registration UID index is missing registrationId.")
        return getByRegistrationId(registrationId)
    }

    override fun getOrCreateRegistration(
        userUid: String,
        displayName: String,
        practiceMode: ProfessionalPracticeMode
    ): ProfessionalRegistration {
        require(userUid.isNotBlank()) { "userUid cannot be blank." }
        require(displayName.isNotBlank()) { "displayName cannot be blank." }
        val userKeyRef = userUidKeyRef(userUid)
        return firestore.runTransaction { transaction ->
            val keySnapshot = transaction.get(userKeyRef).get()
            if (keySnapshot.exists()) {
                val registrationId = keySnapshot.getString(FIELD_REGISTRATION_ID)
                    ?: throw IllegalStateException("Professional registration UID index is missing registrationId.")
                val registrationSnapshot = transaction.get(registrationRef(registrationId)).get()
                if (!registrationSnapshot.exists()) {
                    throw IllegalStateException("Professional registration $registrationId referenced by UID index does not exist.")
                }
                return@runTransaction decode<ProfessionalRegistration>(registrationSnapshot)
            }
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
            transaction.set(userKeyRef, mapOf(
                FIELD_REGISTRATION_ID to registration.registrationId,
                FIELD_USER_UID to userUid
            ))
            transaction.set(registrationRef(registration.registrationId), registrationEnvelope(registration))
            registration
        }.get()
    }

    override fun getByRegistrationId(registrationId: String): ProfessionalRegistration? =
        registrationRef(registrationId).get().get().toModelOrNull()

    override fun saveRegistration(registration: ProfessionalRegistration) {
        require(registration.registrationId.isNotBlank()) { "registrationId cannot be blank." }
        require(registration.userUid.isNotBlank()) { "userUid cannot be blank." }
        val userKeyRef = userUidKeyRef(registration.userUid)
        val registrationRef = registrationRef(registration.registrationId)
        firestore.runTransaction { transaction ->
            val existingKey = transaction.get(userKeyRef).get()
            if (existingKey.exists()) {
                check(existingKey.getString(FIELD_REGISTRATION_ID) == registration.registrationId) {
                    "Professional user UID is already bound to another registration."
                }
            } else {
                transaction.set(userKeyRef, mapOf(
                    FIELD_REGISTRATION_ID to registration.registrationId,
                    FIELD_USER_UID to registration.userUid
                ))
            }
            transaction.set(registrationRef, registrationEnvelope(registration))
            null
        }.get()
    }

    override fun saveSubmission(submission: ProfessionalVerificationSubmission) {
        submissionRef(submission.registrationId).set(mapOf(
            FIELD_PAYLOAD to json.encodeToString(submission),
            FIELD_REGISTRATION_ID to submission.registrationId,
            FIELD_PROFESSIONAL_ID to submission.professionalId,
            FIELD_SUBMITTED_AT to submission.submittedAt
        )).get()
    }

    override fun getSubmission(registrationId: String): ProfessionalVerificationSubmission? =
        submissionRef(registrationId).get().get().toModelOrNull()

    private fun registrationEnvelope(registration: ProfessionalRegistration): Map<String, Any?> = mapOf(
        FIELD_PAYLOAD to json.encodeToString(registration),
        FIELD_USER_UID to registration.userUid,
        FIELD_PROFESSIONAL_ID to registration.professionalId,
        FIELD_STATUS to registration.status.name
    )

    private inline fun <reified T> decode(snapshot: DocumentSnapshot): T {
        val payload = snapshot.getString(FIELD_PAYLOAD)
            ?: throw IllegalStateException("Firestore professional registration document has no payload.")
        return json.decodeFromString(payload)
    }

    private inline fun <reified T> DocumentSnapshot.toModelOrNull(): T? =
        if (exists()) decode<T>(this) else null

    private fun registrations() = firestore.collection(COLLECTION_REGISTRATIONS)
    private fun registrationRef(id: String): DocumentReference = registrations().document(requireDocumentId(id))
    private fun userUidKeyRef(uid: String): DocumentReference =
        firestore.collection(COLLECTION_USER_UID_KEYS).document(stableKey(uid))
    private fun submissionRef(id: String): DocumentReference =
        firestore.collection(COLLECTION_SUBMISSIONS).document(requireDocumentId(id))

    private fun stableKey(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.trim().toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private fun requireDocumentId(value: String): String {
        require(value.isNotBlank()) { "Firestore document ID cannot be blank." }
NaN
        return value
    }

    companion object {
        private const val COLLECTION_REGISTRATIONS = "professional_registrations"
        private const val COLLECTION_USER_UID_KEYS = "professional_registration_user_keys"
        private const val COLLECTION_SUBMISSIONS = "professional_verification_submissions"
        private const val FIELD_PAYLOAD = "payload"
        private const val FIELD_REGISTRATION_ID = "registrationId"
        private const val FIELD_USER_UID = "userUid"
        private const val FIELD_PROFESSIONAL_ID = "professionalId"
        private const val FIELD_STATUS = "status"
        private const val FIELD_SUBMITTED_AT = "submittedAt"
    }
}
