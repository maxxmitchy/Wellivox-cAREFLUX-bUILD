package com.careflux.backend.professional

import com.google.cloud.firestore.DocumentReference
import com.google.cloud.firestore.DocumentSnapshot
import com.google.cloud.firestore.Firestore
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/** Shared, authoritative WhatsApp routing, conversation and message persistence. */
class FirestoreWhatsAppRoutingDirectory(
    private val firestore: Firestore = FirebaseAdminFirestore.get()
) : WhatsAppRoutingDirectory {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = true
    }

    override fun register(identity: WhatsAppIdentity, professional: ProfessionalProfile) {
        require(identity.identityId.isNotBlank()) { "identityId cannot be blank." }
        require(identity.routingKey.isNotBlank()) { "routingKey cannot be blank." }
        require(identity.professionalId == professional.professionalId) {
            "WhatsApp identity does not belong to the professional."
        }
        val identityRef = identityRef(identity.identityId)
        val routingRef = routingKeyRef(identity.routingKey)
        firestore.runTransaction { transaction ->
            val existingRouting = transaction.get(routingRef).get()
            if (existingRouting.exists()) {
                check(existingRouting.getString(FIELD_IDENTITY_ID) == identity.identityId) {
                    "WhatsApp routing key is already bound to another identity."
                }
            }
            transaction.set(identityRef, identityEnvelope(identity, professional))
            transaction.set(
                routingRef,
                mapOf(
                    FIELD_IDENTITY_ID to identity.identityId,
                    FIELD_ROUTING_KEY to identity.routingKey,
                    FIELD_PROFESSIONAL_ID to professional.professionalId
                )
            )
            null
        }.get()
    }

    override fun resolveByRoutingKey(routingKey: String): Pair<WhatsAppIdentity, ProfessionalProfile>? {
        require(routingKey.isNotBlank()) { "routingKey cannot be blank." }
        val routing = routingKeyRef(routingKey).get().get()
        if (!routing.exists()) return null
        val identityId = routing.getString(FIELD_IDENTITY_ID)
            ?: throw IllegalStateException("WhatsApp routing index is missing identityId.")
        val identitySnapshot = identityRef(identityId).get().get()
        if (!identitySnapshot.exists()) {
            throw IllegalStateException("WhatsApp routing identity $identityId does not exist.")
        }
        return decodeIdentityRecord(identitySnapshot)
    }

    override fun listIdentities(professionalId: String): List<WhatsAppIdentity> =
        identities()
            .whereEqualTo(FIELD_PROFESSIONAL_ID, professionalId)
            .get().get()
            .documents
            .map { decodeIdentityRecord(it).first }
            .filter { it.professionalId == professionalId }

    override fun listConversations(professionalId: String): List<Conversation> =
        conversations()
            .whereEqualTo(FIELD_PROFESSIONAL_ID, professionalId)
            .get().get()
            .documents
            .map(::decodeConversation)
            .sortedByDescending { it.lastMessageAt }

    override fun listMessages(conversationId: String): List<ConversationMessage> =
        messages()
            .whereEqualTo(FIELD_CONVERSATION_ID, conversationId)
            .get().get()
            .documents
            .map(::decodeMessage)
            .sortedWith(compareBy<ConversationMessage> { it.receivedAt }.thenBy { it.messageId })

    override fun findConversation(professionalId: String, patientPhone: String): Conversation? =
        conversationRef(
            deterministicConversationId(professionalId, patientPhone)
        ).get().get().toModelOrNull()

    override fun findConversationByConversationId(conversationId: String): Conversation? =
        conversationRef(conversationId).get().get().toModelOrNull()

    override fun saveConversation(conversation: Conversation) {
        conversationRef(conversation.conversationId).set(conversationEnvelope(conversation)).get()
    }

    override fun saveMessage(message: ConversationMessage): Boolean =
        firestore.runTransaction { transaction ->
            val messageRef = messageRef(message.messageId)
            val existing = transaction.get(messageRef).get()
            if (existing.exists()) {
                val current = decodeMessage(existing)
                require(current == message) {
                    "Conversation message ID is already bound to different content."
                }
                return@runTransaction false
            }
            message.providerMessageId
                ?.takeIf { it.isNotBlank() }
                ?.let { providerId ->
                    val providerRef = providerMessageKeyRef(providerId)
                    val providerSnapshot = transaction.get(providerRef).get()
                    if (providerSnapshot.exists()) {
                        val existingMessageId = providerSnapshot.getString(FIELD_MESSAGE_ID)
                            ?: throw IllegalStateException("Provider message index is missing messageId.")
                        require(existingMessageId == message.messageId) {
                            "Provider message ID is already bound to another message."
                        }
                        return@runTransaction false
                    }
                    transaction.set(
                        providerRef,
                        mapOf(
                            FIELD_MESSAGE_ID to message.messageId,
                            FIELD_PROVIDER_MESSAGE_ID to providerId
                        )
                    )
                }
            transaction.set(messageRef, messageEnvelope(message))
            true
        }.get()

    override fun saveInboundMessage(
        conversation: Conversation,
        message: ConversationMessage
    ): InboundMessagePersistenceResult =
        firestore.runTransaction { transaction ->
            val messageRef = messageRef(message.messageId)
            val conversationRef = conversationRef(conversation.conversationId)
            val existingMessage = transaction.get(messageRef).get()

            if (existingMessage.exists()) {
                val currentMessage = decodeMessage(existingMessage)
                require(currentMessage == message) {
                    "Conversation message ID is already bound to different content."
                }
                val existingConversation = transaction.get(conversationRef).get()
                return@runTransaction InboundMessagePersistenceResult(
                    conversation = if (existingConversation.exists()) {
                        decodeConversation(existingConversation)
                    } else {
                        conversation
                    },
                    inserted = false
                )
            }

            message.providerMessageId
                ?.takeIf { it.isNotBlank() }
                ?.let { providerId ->
                    val providerRef = providerMessageKeyRef(providerId)
                    val providerSnapshot = transaction.get(providerRef).get()
                    if (providerSnapshot.exists()) {
                        val existingMessageId = providerSnapshot.getString(FIELD_MESSAGE_ID)
                            ?: throw IllegalStateException("Provider message index is missing messageId.")
                        require(existingMessageId == message.messageId) {
                            "Provider message ID is already bound to another message."
                        }
                        val existingConversation = transaction.get(conversationRef).get()
                        return@runTransaction InboundMessagePersistenceResult(
                            conversation = if (existingConversation.exists()) {
                                decodeConversation(existingConversation)
                            } else {
                                conversation
                            },
                            inserted = false
                        )
                    }
                }

            val existingConversation = transaction.get(conversationRef).get()
            val persistedConversation = if (!existingConversation.exists()) {
                conversation
            } else {
                val current = decodeConversation(existingConversation)
                require(current.professionalId == conversation.professionalId) {
                    "Conversation belongs to a different professional."
                }
                require(current.patientContactId == conversation.patientContactId) {
                    "Conversation belongs to a different patient contact."
                }
                require(current.whatsappIdentityId == conversation.whatsappIdentityId) {
                    "Conversation belongs to a different WhatsApp identity."
                }
                conversation.copy(
                    createdAt = current.createdAt,
                    lastMessageAt = maxOf(current.lastMessageAt, conversation.lastMessageAt)
                )
            }

            transaction.set(messageRef, messageEnvelope(message))
            message.providerMessageId
                ?.takeIf { it.isNotBlank() }
                ?.let { providerId ->
                    transaction.set(
                        providerMessageKeyRef(providerId),
                        mapOf(
                            FIELD_MESSAGE_ID to message.messageId,
                            FIELD_PROVIDER_MESSAGE_ID to providerId
                        )
                    )
                }
            transaction.set(conversationRef, conversationEnvelope(persistedConversation))

            InboundMessagePersistenceResult(
                conversation = persistedConversation,
                inserted = true
            )
        }.get()

    override fun updateProfessional(professional: ProfessionalProfile) {
        val snapshots = identities()
            .whereEqualTo(FIELD_PROFESSIONAL_ID, professional.professionalId)
            .get().get()
            .documents
        if (snapshots.isEmpty()) return
        val batch = firestore.batch()
        snapshots.forEach { snapshot ->
            val identity = decodeIdentityRecord(snapshot).first
            batch.set(identityRef(identity.identityId), identityEnvelope(identity, professional))
        }
        batch.commit().get()
    }

    override fun deactivateIdentity(identityId: String) {
        val ref = identityRef(identityId)
        firestore.runTransaction { transaction ->
            val snapshot = transaction.get(ref).get()
            if (snapshot.exists()) {
                val (identity, professional) = decodeIdentityRecord(snapshot)
                transaction.set(ref, identityEnvelope(identity.copy(isActive = false), professional))
            }
            null
        }.get()
    }

    private fun identityEnvelope(
        identity: WhatsAppIdentity,
        professional: ProfessionalProfile
    ): Map<String, Any?> = mapOf(
        FIELD_PAYLOAD to json.encodeToString(WhatsAppIdentityRecord(identity, professional)),
        FIELD_IDENTITY_ID to identity.identityId,
        FIELD_ROUTING_KEY to identity.routingKey,
        FIELD_PROFESSIONAL_ID to professional.professionalId
    )

    private fun conversationEnvelope(conversation: Conversation): Map<String, Any?> = mapOf(
        FIELD_PAYLOAD to json.encodeToString(conversation),
        FIELD_CONVERSATION_ID to conversation.conversationId,
        FIELD_PROFESSIONAL_ID to conversation.professionalId,
        FIELD_PATIENT_CONTACT_ID to conversation.patientContactId,
        FIELD_WHATSAPP_IDENTITY_ID to conversation.whatsappIdentityId,
        FIELD_LAST_MESSAGE_AT to conversation.lastMessageAt
    )

    private fun messageEnvelope(message: ConversationMessage): Map<String, Any?> = mapOf(
        FIELD_PAYLOAD to json.encodeToString(message),
        FIELD_MESSAGE_ID to message.messageId,
        FIELD_CONVERSATION_ID to message.conversationId,
        FIELD_PROVIDER_MESSAGE_ID to message.providerMessageId,
        FIELD_RECEIVED_AT to message.receivedAt
    )

    private fun decodeIdentityRecord(snapshot: DocumentSnapshot): Pair<WhatsAppIdentity, ProfessionalProfile> {
        val payload = snapshot.getString(FIELD_PAYLOAD)
            ?: throw IllegalStateException("WhatsApp identity document has no payload.")
        val record = json.decodeFromString<WhatsAppIdentityRecord>(payload)
        return record.identity to record.professional
    }

    private fun decodeConversation(snapshot: DocumentSnapshot): Conversation {
        val payload = snapshot.getString(FIELD_PAYLOAD)
            ?: throw IllegalStateException("Conversation document has no payload.")
        return json.decodeFromString(payload)
    }

    private fun decodeMessage(snapshot: DocumentSnapshot): ConversationMessage {
        val payload = snapshot.getString(FIELD_PAYLOAD)
            ?: throw IllegalStateException("Conversation message document has no payload.")
        return json.decodeFromString(payload)
    }

    private inline fun <reified T> DocumentSnapshot.toModelOrNull(): T? =
        if (exists()) {
            val payload = getString(FIELD_PAYLOAD)
                ?: throw IllegalStateException("Firestore WhatsApp document has no payload.")
            json.decodeFromString(payload)
        } else {
            null
        }

    private fun identities() = firestore.collection(COLLECTION_IDENTITIES)
    private fun identityRef(id: String): DocumentReference =
        identities().document(requireDocumentId(id))
    private fun routingKeyRef(key: String): DocumentReference =
        firestore.collection(COLLECTION_ROUTING_KEYS).document(stableKey(key))
    private fun conversations() = firestore.collection(COLLECTION_CONVERSATIONS)
    private fun conversationRef(id: String): DocumentReference =
        conversations().document(requireDocumentId(id))
    private fun messages() = firestore.collection(COLLECTION_MESSAGES)
    private fun messageRef(id: String): DocumentReference =
        messages().document(requireDocumentId(id))
    private fun providerMessageKeyRef(providerMessageId: String): DocumentReference =
        firestore.collection(COLLECTION_PROVIDER_MESSAGE_KEYS).document(stableKey(providerMessageId))

    private fun deterministicConversationId(professionalId: String, patientPhone: String): String =
        "CONV_" + professionalId + "_" + stableContactKey(patientPhone)

    private fun stableContactKey(phone: String): String =
        stableKey(phone).take(32)

    private fun stableKey(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.trim().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun requireDocumentId(value: String): String {
        require(value.isNotBlank()) { "Firestore document ID cannot be blank." }
        require('/' !in value) { "Firestore document ID cannot contain '/'. " }
        return value
    }

    companion object {
        private const val COLLECTION_IDENTITIES = "professional_whatsapp_identities"
        private const val COLLECTION_ROUTING_KEYS = "professional_whatsapp_routing_keys"
        private const val COLLECTION_CONVERSATIONS = "professional_conversations"
        private const val COLLECTION_MESSAGES = "professional_conversation_messages"
        private const val COLLECTION_PROVIDER_MESSAGE_KEYS = "professional_whatsapp_message_keys"
        private const val FIELD_PAYLOAD = "payload"
        private const val FIELD_IDENTITY_ID = "identityId"
        private const val FIELD_ROUTING_KEY = "routingKey"
        private const val FIELD_PROFESSIONAL_ID = "professionalId"
        private const val FIELD_CONVERSATION_ID = "conversationId"
        private const val FIELD_PATIENT_CONTACT_ID = "patientContactId"
        private const val FIELD_WHATSAPP_IDENTITY_ID = "whatsappIdentityId"
        private const val FIELD_LAST_MESSAGE_AT = "lastMessageAt"
        private const val FIELD_MESSAGE_ID = "messageId"
        private const val FIELD_PROVIDER_MESSAGE_ID = "providerMessageId"
        private const val FIELD_RECEIVED_AT = "receivedAt"
    }
}
