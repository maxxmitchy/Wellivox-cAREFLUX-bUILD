package com.careflux.backend.professional

import java.security.MessageDigest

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

interface WhatsAppRoutingDirectory {
    fun register(identity: WhatsAppIdentity, professional: ProfessionalProfile)
    fun resolveByRoutingKey(routingKey: String): Pair<WhatsAppIdentity, ProfessionalProfile>?
    fun findConversation(professionalId: String, patientPhone: String): Conversation?
    fun findConversationByConversationId(conversationId: String): Conversation?
    fun saveConversation(conversation: Conversation)
    fun saveMessage(message: ConversationMessage): Boolean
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

        val inserted = directory.saveMessage(message)
        if (!inserted) {
            // Duplicate provider message: idempotent early exit without mutating conversation
            return RoutedWhatsAppMessage(
                professionalId = professional.professionalId,
                conversation = existingConversation ?: conversation,
                message = message,
                isDuplicate = true
            )
        }

        val updatedConversation = conversation.copy(
            status = ConversationStatus.OPEN,
            lastMessageAt = maxOf(conversation.lastMessageAt, event.receivedAt)
        )
        directory.saveConversation(updatedConversation)

        return RoutedWhatsAppMessage(
            professionalId = professional.professionalId,
            conversation = updatedConversation,
            message = message,
            isDuplicate = false
        )
    }

    private fun stableContactKey(phone: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(phone.trim().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(32)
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

    override fun updateProfessional(professional: ProfessionalProfile) {
        for ((key, pair) in identities) {
            if (pair.second.professionalId == professional.professionalId) {
                identities[key] = pair.first to professional
            }
        }
    }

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
