package com.careflux.backend.professional

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class WhatsAppInboundEvent(
    val provider: String,
    val providerEventId: String,
    val whatsappIdentityId: String,
    val routingKey: String,
    val senderPhone: String,
    val senderDisplayName: String? = null,
    val messageId: String,
    val messageText: String,
    val receivedAt: Long
)

data class RoutedWhatsAppMessage(
    val professionalId: String,
    val conversation: Conversation,
    val message: ConversationMessage,
    val isDuplicate: Boolean
)

data class InboundMessagePersistenceResult(
    val conversation: Conversation,
    val inserted: Boolean
)

interface WhatsAppRoutingDirectory {
    fun register(identity: WhatsAppIdentity, professional: ProfessionalProfile)
    fun resolveByRoutingKey(routingKey: String): Pair<WhatsAppIdentity, ProfessionalProfile>?
    fun listIdentities(professionalId: String): List<WhatsAppIdentity>
    fun listConversations(professionalId: String): List<Conversation>
    fun listMessages(conversationId: String): List<ConversationMessage>
    fun getConversationsForProfessional(professionalId: String): List<Conversation> = listConversations(professionalId)
    fun getMessagesForConversation(conversationId: String): List<ConversationMessage> = listMessages(conversationId)
    fun findConversation(professionalId: String, patientPhone: String): Conversation?
    fun findConversationByConversationId(conversationId: String): Conversation?
    fun saveConversation(conversation: Conversation)
    fun saveMessage(message: ConversationMessage): Boolean
    fun saveInboundMessage(
        conversation: Conversation,
        message: ConversationMessage
    ): InboundMessagePersistenceResult {
        val inserted = saveMessage(message)
        if (inserted) saveConversation(conversation)
        return InboundMessagePersistenceResult(
            conversation = conversation,
            inserted = inserted
        )
    }
    fun updateProfessional(professional: ProfessionalProfile)
    fun deactivateIdentity(identityId: String)
}

class WhatsAppGatewayRouter(
    private val directory: WhatsAppRoutingDirectory,
    private val registrationStore: ProfessionalRegistrationStore? = null
) {
    fun registerProfessional(
        professional: ProfessionalProfile,
        whatsappIdentity: WhatsAppIdentity
    ) {
        require(professional.verificationStatus == ProfessionalVerificationStatus.VERIFIED) {
            "Only verified pharmacists can receive Careflux WhatsApp conversations."
        }
        require(professional.isActive) { "Professional is inactive." }
        require(whatsappIdentity.isActive) { "WhatsApp identity is inactive." }
        require(whatsappIdentity.professionalId == professional.professionalId) {
            "WhatsApp identity does not belong to the professional."
        }
        if (registrationStore != null && professional.userUid.isNotBlank()) {
            val existingReg = registrationStore.getByUserUid(professional.userUid)
            if (existingReg != null && existingReg.professionalId != professional.professionalId) {
                registrationStore.saveRegistration(existingReg.copy(professionalId = professional.professionalId))
            }
        }
        directory.register(whatsappIdentity, professional)
    }

    fun routeInbound(event: WhatsAppInboundEvent): RoutedWhatsAppMessage {
        require(event.providerEventId.isNotBlank()) { "providerEventId cannot be blank" }
        require(event.routingKey.isNotBlank()) { "routingKey cannot be blank" }
        require(event.senderPhone.isNotBlank()) { "senderPhone cannot be blank" }
        require(event.messageId.isNotBlank()) { "messageId cannot be blank" }
        require(event.messageText.isNotBlank()) { "messageText cannot be blank" }

        val resolved = directory.resolveByRoutingKey(event.routingKey)
            ?: error("No active Careflux professional is mapped to routing key " + event.routingKey)

        val (identity, professional) = resolved

        require(identity.identityId == event.whatsappIdentityId) {
            "WhatsApp identity does not match the resolved routing identity."
        }
        require(identity.provider.equals(event.provider, ignoreCase = true)) {
            "WhatsApp provider does not match the configured identity."
        }
        require(identity.isActive) {
            "WhatsApp identity is inactive."
        }
        require(identity.professionalId == professional.professionalId) {
            "WhatsApp identity does not belong to the professional."
        }

        // Authoritative verification check against registration store if configured
        val authoritativeProfile = if (registrationStore != null) {
            val reg = registrationStore.getByUserUid(professional.userUid)
                ?: error("Professional registration record not found for user ${professional.userUid}")
            professional.copy(
                verificationStatus = when (reg.status) {
                    ProfessionalRegistrationStatus.VERIFIED -> ProfessionalVerificationStatus.VERIFIED
                    ProfessionalRegistrationStatus.SUSPENDED -> ProfessionalVerificationStatus.SUSPENDED
                    ProfessionalRegistrationStatus.REVOKED -> ProfessionalVerificationStatus.REVOKED
                    else -> ProfessionalVerificationStatus.PENDING
                },
                isActive = reg.status != ProfessionalRegistrationStatus.SUSPENDED &&
                    reg.status != ProfessionalRegistrationStatus.REVOKED
            )
        } else {
            professional
        }

        require(authoritativeProfile.verificationStatus == ProfessionalVerificationStatus.VERIFIED) {
            "Professional is not verified to receive patient messages."
        }
        require(authoritativeProfile.isActive) {
            "Professional is inactive."
        }

        val existingConversation = directory.findConversation(
            professionalId = professional.professionalId,
            patientPhone = event.senderPhone
        )

        val conversation = existingConversation ?: Conversation(
            conversationId = "CONV_" + professional.professionalId + "_" + stableContactKey(event.senderPhone),
            professionalId = professional.professionalId,
            patientContactId = "CONTACT_" + stableContactKey(event.senderPhone),
            whatsappIdentityId = identity.identityId,
            status = ConversationStatus.NEW,
            interactionType = InteractionType.UNCLASSIFIED,
            createdAt = event.receivedAt,
            lastMessageAt = event.receivedAt
        )

        val message = ConversationMessage(
            messageId = event.messageId,
            conversationId = conversation.conversationId,
            direction = MessageDirection.INBOUND,
            senderAddress = event.senderPhone,
            content = event.messageText,
            providerMessageId = event.providerEventId,
            receivedAt = event.receivedAt
        )

        val updatedConversation = conversation.copy(
            status = ConversationStatus.OPEN,
            lastMessageAt = maxOf(conversation.lastMessageAt, event.receivedAt)
        )
        val persistenceResult = directory.saveInboundMessage(updatedConversation, message)

        return RoutedWhatsAppMessage(
            professionalId = professional.professionalId,
            conversation = persistenceResult.conversation,
            message = message,
            isDuplicate = !persistenceResult.inserted
        )
    }

    private fun stableContactKey(phone: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(phone.trim().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(32)
}

@Serializable
internal data class WhatsAppRoutingSnapshot(
    val identities: List<WhatsAppIdentityRecord> = emptyList(),
    val conversations: List<Conversation> = emptyList(),
    val messages: List<ConversationMessage> = emptyList()
)

@Serializable
internal data class WhatsAppIdentityRecord(
    val identity: WhatsAppIdentity,
    val professional: ProfessionalProfile
)

class DurableWhatsAppRoutingDirectory(
    private val storageFile: File = File(
        System.getProperty("java.io.tmpdir"),
        "careflux_whatsapp_store/routing_state.json"
    )
) : WhatsAppRoutingDirectory {
    private val delegate = InMemoryWhatsAppRoutingDirectory()
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }

    init {
        storageFile.parentFile?.mkdirs()
        load()
    }

    override fun register(identity: WhatsAppIdentity, professional: ProfessionalProfile) =
        synchronized(lock) {
            delegate.register(identity, professional)
            flush()
        }

    override fun resolveByRoutingKey(routingKey: String) = delegate.resolveByRoutingKey(routingKey)
    override fun listIdentities(professionalId: String) = delegate.listIdentities(professionalId)
    override fun findConversation(professionalId: String, patientPhone: String) =
        delegate.findConversation(professionalId, patientPhone)
    override fun findConversationByConversationId(conversationId: String) =
        delegate.findConversationByConversationId(conversationId)
    override fun listConversations(professionalId: String) =
        delegate.listConversations(professionalId)
    override fun listMessages(conversationId: String) =
        delegate.listMessages(conversationId)

    override fun saveConversation(conversation: Conversation) =
        synchronized(lock) {
            delegate.saveConversation(conversation)
            flush()
        }

    override fun saveMessage(message: ConversationMessage): Boolean =
        synchronized(lock) {
            val inserted = delegate.saveMessage(message)
            if (inserted) flush()
            inserted
        }

    override fun saveInboundMessage(
        conversation: Conversation,
        message: ConversationMessage
    ): InboundMessagePersistenceResult =
        synchronized(lock) {
            val result = delegate.saveInboundMessage(conversation, message)
            if (result.inserted) flush()
            result
        }

    override fun updateProfessional(professional: ProfessionalProfile) =
        synchronized(lock) {
            delegate.updateProfessional(professional)
            flush()
        }

    override fun deactivateIdentity(identityId: String) =
        synchronized(lock) {
            delegate.deactivateIdentity(identityId)
            flush()
        }

    private fun load() {
        if (!storageFile.isFile || storageFile.length() == 0L) return
        try {
            val content = storageFile.readText(Charsets.UTF_8)
            if (content.isBlank()) {
                throw IllegalStateException("WhatsApp routing state file is blank.")
            }
            val snapshot = json.decodeFromString<WhatsAppRoutingSnapshot>(content)
            snapshot.identities.forEach {
                delegate.register(it.identity, it.professional)
            }
            snapshot.conversations.forEach(delegate::saveConversation)
            snapshot.messages.forEach(delegate::saveMessage)
        } catch (error: Exception) {
            throw IllegalStateException("Unable to load Careflux WhatsApp routing state.", error)
        }
    }

    private fun flush() {
        val snapshot = WhatsAppRoutingSnapshot(
            identities = snapshotIdentities(),
            conversations = delegate.listConversationsForPersistence(),
            messages = delegate.listAllMessagesForPersistence()
        )
        val temp = File(storageFile.parentFile, storageFile.name + ".tmp." + UUID.randomUUID())
        try {
            temp.writeText(json.encodeToString(snapshot), Charsets.UTF_8)
            try {
                Files.move(
                    temp.toPath(),
                    storageFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), storageFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    private fun snapshotIdentities(): List<WhatsAppIdentityRecord> = delegate.identitiesForPersistence()
}

class InMemoryWhatsAppRoutingDirectory : WhatsAppRoutingDirectory {
    private val identities = java.util.concurrent.ConcurrentHashMap<String, Pair<WhatsAppIdentity, ProfessionalProfile>>()
    private val conversations = java.util.concurrent.ConcurrentHashMap<String, Conversation>()
    private val messages = java.util.concurrent.ConcurrentHashMap<String, ConversationMessage>()

    override fun register(identity: WhatsAppIdentity, professional: ProfessionalProfile) {
        identities[identity.routingKey] = identity to professional
    }

    override fun resolveByRoutingKey(routingKey: String): Pair<WhatsAppIdentity, ProfessionalProfile>? =
        identities[routingKey]

    override fun listIdentities(professionalId: String): List<WhatsAppIdentity> =
        identities.values.filter { it.second.professionalId == professionalId }.map { it.first }

    override fun listConversations(professionalId: String): List<Conversation> =
        conversations.values
            .filter { it.professionalId == professionalId }
            .sortedByDescending { it.lastMessageAt }

    override fun listMessages(conversationId: String): List<ConversationMessage> =
        messages.values
            .filter { it.conversationId == conversationId }
            .sortedWith(compareBy<ConversationMessage> { it.receivedAt }.thenBy { it.messageId })

    override fun findConversation(professionalId: String, patientPhone: String): Conversation? {
        val convId = "CONV_" + professionalId + "_" + stableContactKey(patientPhone)
        return conversations[convId] ?: conversations.values.firstOrNull {
            it.professionalId == professionalId &&
                it.patientContactId == "CONTACT_" + stableContactKey(patientPhone)
        }
    }

    override fun findConversationByConversationId(conversationId: String): Conversation? =
        conversations[conversationId]

    override fun saveConversation(conversation: Conversation) {
        conversations[conversation.conversationId] = conversation
    }

    override fun saveMessage(message: ConversationMessage): Boolean =
        messages.putIfAbsent(message.messageId, message) == null

    override fun saveInboundMessage(
        conversation: Conversation,
        message: ConversationMessage
    ): InboundMessagePersistenceResult = synchronized(this) {
        val existing = messages[message.messageId]
        if (existing != null) {
            require(existing == message) {
                "Conversation message ID is already bound to different content."
            }
            return@synchronized InboundMessagePersistenceResult(
                conversation = conversations[conversation.conversationId] ?: conversation,
                inserted = false
            )
        }
        val duplicateProviderMessage = message.providerMessageId
            ?.takeIf { it.isNotBlank() }
            ?.let { providerId ->
                messages.values.firstOrNull { it.providerMessageId == providerId }
            }
        if (duplicateProviderMessage != null) {
            require(duplicateProviderMessage == message) {
                "Provider message ID is already bound to different content."
            }
            return@synchronized InboundMessagePersistenceResult(
                conversation = conversations[conversation.conversationId] ?: conversation,
                inserted = false
            )
        }
        val existingConversation = conversations[conversation.conversationId]
        val persistedConversation = if (existingConversation == null) {
            conversation
        } else {
            require(existingConversation.professionalId == conversation.professionalId) {
                "Conversation belongs to a different professional."
            }
            require(existingConversation.patientContactId == conversation.patientContactId) {
                "Conversation belongs to a different patient contact."
            }
            require(existingConversation.whatsappIdentityId == conversation.whatsappIdentityId) {
                "Conversation belongs to a different WhatsApp identity."
            }
            conversation.copy(
                createdAt = existingConversation.createdAt,
                lastMessageAt = maxOf(existingConversation.lastMessageAt, conversation.lastMessageAt)
            )
        }
        messages[message.messageId] = message
        conversations[persistedConversation.conversationId] = persistedConversation
        InboundMessagePersistenceResult(
            conversation = persistedConversation,
            inserted = true
        )
    }

    override fun updateProfessional(professional: ProfessionalProfile) {
        for ((key, pair) in identities) {
            if (pair.second.professionalId == professional.professionalId) {
                identities[key] = pair.first to professional
            }
        }
    }

    internal fun identitiesForPersistence(): List<WhatsAppIdentityRecord> = identities.values.map {
        WhatsAppIdentityRecord(it.first, it.second)
    }

    internal fun listConversationsForPersistence(): List<Conversation> = conversations.values.toList()

    internal fun listAllMessagesForPersistence(): List<ConversationMessage> = messages.values.toList()

    override fun deactivateIdentity(identityId: String) {
        for ((key, pair) in identities) {
            if (pair.first.identityId == identityId) {
                identities[key] = pair.first.copy(isActive = false) to pair.second
            }
        }
    }

    private fun stableContactKey(phone: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(phone.trim().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(32)
}
