package com.careflux.backend.professional

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class FirestoreWhatsAppRoutingDirectoryTest {

    @Before
    fun requireFirestoreEmulator() {
        assumeTrue(
            "FIRESTORE_EMULATOR_HOST must be set for Firestore integration tests.",
            !System.getenv("FIRESTORE_EMULATOR_HOST").isNullOrBlank()
        )
        FirebaseAdminFirestore.resetForTesting()
    }

    @Test
    fun registrationAndRouting_roundTripAcrossStoreInstances() {
        val professional = verifiedProfessional()
        val identity = identity(professional)
        val firstStore = FirestoreWhatsAppRoutingDirectory()
        val secondStore = FirestoreWhatsAppRoutingDirectory()

        firstStore.register(identity, professional)

        val resolved = secondStore.resolveByRoutingKey(identity.routingKey)

        assertNotNull(resolved)
        assertEquals(identity, resolved!!.first)
        assertEquals(professional, resolved.second)
        assertEquals(listOf(identity), secondStore.listIdentities(professional.professionalId))
    }

    @Test
    fun inboundMessage_isAtomicAndProviderIdempotentAcrossStoreInstances() {
        val professional = verifiedProfessional()
        val identity = identity(professional)
        val firstStore = FirestoreWhatsAppRoutingDirectory()
        val secondStore = FirestoreWhatsAppRoutingDirectory()
        firstStore.register(identity, professional)

        val conversation = conversation(professional, identity)
        val message = message(conversation, "MSG_" + UUID.randomUUID(), "EVENT_" + UUID.randomUUID(), "Hello")

        val first = firstStore.saveInboundMessage(conversation, message)
        val duplicate = secondStore.saveInboundMessage(
            conversation.copy(lastMessageAt = conversation.lastMessageAt + 100),
            message
        )

        assertTrue(first.inserted)
        assertFalse(duplicate.inserted)
        assertEquals(conversation.conversationId, duplicate.conversation.conversationId)
        assertEquals(message, secondStore.listMessages(conversation.conversationId).single())
        assertEquals(conversation, first.conversation)
    }

    @Test
    fun routerInboundWebhook_isIdempotentAcrossRetries() {
        val professional = verifiedProfessional()
        val identity = identity(professional)
        val store = FirestoreWhatsAppRoutingDirectory()
        store.register(identity, professional)
        val router = WhatsAppGatewayRouter(store)

        val event = WhatsAppInboundEvent(
            provider = identity.provider,
            providerEventId = "EVENT_" + UUID.randomUUID(),
            whatsappIdentityId = identity.identityId,
            routingKey = identity.routingKey,
            senderPhone = "+2348000000000",
            senderDisplayName = "Patient",
            messageId = "MSG_" + UUID.randomUUID(),
            messageText = "Can you help me find this medicine?",
            receivedAt = 2_000L
        )

        val first = router.routeInbound(event)
        val retry = router.routeInbound(event)

        assertFalse(first.isDuplicate)
        assertTrue(retry.isDuplicate)
        assertEquals(first.conversation, retry.conversation)
        assertEquals(1, store.listMessages(first.conversation.conversationId).size)
    }

    @Test
    fun concurrentInboundMessages_shareOneConversation() {
        val professional = verifiedProfessional()
        val identity = identity(professional)
        val store = FirestoreWhatsAppRoutingDirectory()
        store.register(identity, professional)

        val baseConversation = conversation(professional, identity)
        val executor = Executors.newFixedThreadPool(4)

        try {
            val futures = (1..4).map { index ->
                executor.submit(Callable {
                    val timestamp = baseConversation.lastMessageAt + index
                    store.saveInboundMessage(
                        baseConversation.copy(lastMessageAt = timestamp),
                        message(
                            baseConversation,
                            "MSG_" + UUID.randomUUID(),
                            "EVENT_" + UUID.randomUUID(),
                            "Hello $index",
                            timestamp
                        )
                    )
                })
            }

            val results = futures.map { it.get() }

            assertEquals(4, results.count { it.inserted })
            assertEquals(1, store.listConversations(professional.professionalId).size)
            assertEquals(4, store.listMessages(baseConversation.conversationId).size)
            assertEquals(
                baseConversation.lastMessageAt + 4,
                store.findConversationByConversationId(baseConversation.conversationId)!!.lastMessageAt
            )
        } finally {
            executor.shutdownNow()
        }
    }

    private fun verifiedProfessional() = ProfessionalProfile(
        professionalId = "PRO_" + UUID.randomUUID(),
        userUid = "USER_" + UUID.randomUUID(),
        displayName = "Test Pharmacist",
        verificationStatus = ProfessionalVerificationStatus.VERIFIED,
        isActive = true
    )

    private fun identity(professional: ProfessionalProfile) = WhatsAppIdentity(
        identityId = "WA_" + UUID.randomUUID(),
        professionalId = professional.professionalId,
        provider = "TWILIO",
        providerBusinessAccountId = "BA_" + UUID.randomUUID(),
        providerPhoneNumberId = "PHONE_" + UUID.randomUUID(),
        routingKey = "careflux:" + professional.professionalId
    )

    private fun conversation(
        professional: ProfessionalProfile,
        identity: WhatsAppIdentity
    ) = Conversation(
        conversationId = "CONV_" + professional.professionalId + "_CONTACT",
        professionalId = professional.professionalId,
        patientContactId = "CONTACT_" + UUID.randomUUID(),
        whatsappIdentityId = identity.identityId,
        status = ConversationStatus.NEW,
        interactionType = InteractionType.UNCLASSIFIED,
        createdAt = 1_000L,
        lastMessageAt = 1_000L
    )

    private fun message(
        conversation: Conversation,
        messageId: String,
        providerMessageId: String,
        content: String,
        receivedAt: Long = conversation.lastMessageAt
    ) = ConversationMessage(
        messageId = messageId,
        conversationId = conversation.conversationId,
        direction = MessageDirection.INBOUND,
        senderAddress = "+2348000000000",
        content = content,
        providerMessageId = providerMessageId,
        receivedAt = receivedAt
    )
}
