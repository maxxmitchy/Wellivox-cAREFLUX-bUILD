package com.careflux.backend

import com.careflux.backend.professional.DurableWhatsAppRoutingDirectory
import com.careflux.backend.professional.InMemoryWhatsAppRoutingDirectory
import com.careflux.backend.professional.ProfessionalProfile
import com.careflux.backend.professional.ProfessionalVerificationStatus
import com.careflux.backend.professional.WhatsAppGatewayRouter
import com.careflux.backend.professional.WhatsAppIdentity
import com.careflux.backend.professional.WhatsAppInboundEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import java.io.File
import java.util.UUID
import org.junit.Test

class WhatsAppGatewayRouterTest {
    private fun router(): WhatsAppGatewayRouter {
        val directory = InMemoryWhatsAppRoutingDirectory()
        val router = WhatsAppGatewayRouter(directory)
        router.registerProfessional(
            ProfessionalProfile(
                professionalId = "PRO_JOHN",
                userUid = "uid-john",
                displayName = "Pharm. John Doe",
                verificationStatus = ProfessionalVerificationStatus.VERIFIED
            ),
            WhatsAppIdentity(
                identityId = "WA_JOHN",
                professionalId = "PRO_JOHN",
                provider = "META",
                routingKey = "john-doe"
            )
        )
        return router
    }

    @Test
    fun durableRoutingStore_restoresConversationAndMessages() {
        val file = File(
            System.getProperty("java.io.tmpdir"),
            "careflux_whatsapp_test_" + UUID.randomUUID() + ".json"
        )

        try {
            val firstDirectory = DurableWhatsAppRoutingDirectory(file)
            val router = WhatsAppGatewayRouter(firstDirectory)
            router.registerProfessional(
                ProfessionalProfile(
                    professionalId = "PRO_DURABLE",
                    userUid = "uid-durable",
                    displayName = "Durable Pharmacist",
                    verificationStatus = ProfessionalVerificationStatus.VERIFIED
                ),
                WhatsAppIdentity(
                    identityId = "WA_DURABLE",
                    professionalId = "PRO_DURABLE",
                    provider = "META",
                    routingKey = "durable"
                )
            )

            val routed = router.routeInbound(
                WhatsAppInboundEvent(
                    provider = "META",
                    providerEventId = "meta-durable-1",
                    whatsappIdentityId = "WA_DURABLE",
                    routingKey = "durable",
                    senderPhone = "+2348012345678",
                    messageId = "wamid-durable-1",
                    messageText = "I need Amoxicillin",
                    receivedAt = 100L
                )
            )

            val restored = DurableWhatsAppRoutingDirectory(file)
            assertEquals(
                routed.conversation,
                restored.findConversationByConversationId(routed.conversation.conversationId)
            )
            assertEquals(
                1,
                restored.listMessages(routed.conversation.conversationId).size
            )
        } finally {
            file.delete()
        }
    }

    @Test
    fun inboundMessage_isRoutedToTheConfiguredProfessional() {
        val result = router().routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "meta-event-1",
                whatsappIdentityId = "WA_JOHN",
                routingKey = "john-doe",
                senderPhone = "+2348012345678",
                senderDisplayName = "Amina",
                messageId = "wamid-1",
                messageText = "I am looking for Progerix 10mg in Lekki.",
                receivedAt = 1_000L
            )
        )
        assertEquals("PRO_JOHN", result.professionalId)
        assertTrue(result.conversation.conversationId.startsWith("CONV_PRO_JOHN_"))
        assertTrue(!result.isDuplicate)
    }

    @Test
    fun duplicateProviderMessage_isIdempotentAtMessageBoundary() {
        val router = router()
        val event = WhatsAppInboundEvent(
            provider = "META",
            providerEventId = "meta-event-1",
            whatsappIdentityId = "WA_JOHN",
            routingKey = "john-doe",
            senderPhone = "+2348012345678",
            messageId = "wamid-1",
            messageText = "I am looking for Progerix 10mg in Lekki.",
            receivedAt = 1_000L
        )
        assertTrue(!router.routeInbound(event).isDuplicate)
        assertTrue(router.routeInbound(event).isDuplicate)
    }

    @Test
    fun unverifiedProfessional_cannotBeRegistered() {
        val directory = InMemoryWhatsAppRoutingDirectory()
        val router = WhatsAppGatewayRouter(directory)
        assertThrows(IllegalArgumentException::class.java) {
            router.registerProfessional(
                ProfessionalProfile(
                    professionalId = "PRO_UNVERIFIED",
                    userUid = "uid",
                    displayName = "Unverified",
                    verificationStatus = ProfessionalVerificationStatus.PENDING
                ),
                WhatsAppIdentity(
                    identityId = "WA_UNVERIFIED",
                    professionalId = "PRO_UNVERIFIED",
                    provider = "META",
                    routingKey = "unverified"
                )
            )
        }
    }

    @Test
    fun identityMismatch_failsClosed() {
        val directory = InMemoryWhatsAppRoutingDirectory()
        val router = WhatsAppGatewayRouter(directory)
        router.registerProfessional(
            ProfessionalProfile(
                professionalId = "PRO_JOHN",
                userUid = "uid-john",
                displayName = "Pharm. John Doe",
                verificationStatus = ProfessionalVerificationStatus.VERIFIED
            ),
            WhatsAppIdentity(
                identityId = "WA_JOHN",
                professionalId = "PRO_JOHN",
                provider = "META",
                routingKey = "john-doe"
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            router.routeInbound(
                WhatsAppInboundEvent(
                    provider = "META",
                    providerEventId = "meta-event-2",
                    whatsappIdentityId = "WA_OTHER",
                    routingKey = "john-doe",
                    senderPhone = "+2348012345678",
                    messageId = "wamid-2",
                    messageText = "Hello",
                    receivedAt = 2_000L
                )
            )
        }
    }

    @Test
    fun unverifiedProfessionalInDirectory_failsClosedOnInbound() {
        val directory = InMemoryWhatsAppRoutingDirectory()
        val router = WhatsAppGatewayRouter(directory)
        // Manually inject unverified profile into directory
        directory.register(
            WhatsAppIdentity(identityId = "WA_UNV", professionalId = "PRO_UNV", provider = "META", routingKey = "routing-unv"),
            ProfessionalProfile("PRO_UNV", "uid-unv", "Unv", ProfessionalVerificationStatus.PENDING)
        )

        assertThrows(IllegalArgumentException::class.java) {
            router.routeInbound(
                WhatsAppInboundEvent(
                    provider = "META",
                    providerEventId = "evt-unv",
                    whatsappIdentityId = "WA_UNV",
                    routingKey = "routing-unv",
                    senderPhone = "+2348011112222",
                    messageId = "msg-unv",
                    messageText = "Hello",
                    receivedAt = 1000L
                )
            )
        }
    }

    @Test
    fun suspendedProfessionalInDirectory_failsClosedOnInbound() {
        val directory = InMemoryWhatsAppRoutingDirectory()
        val router = WhatsAppGatewayRouter(directory)
        directory.register(
            WhatsAppIdentity(identityId = "WA_SUSP", professionalId = "PRO_SUSP", provider = "META", routingKey = "routing-susp"),
            ProfessionalProfile("PRO_SUSP", "uid-susp", "Suspended", ProfessionalVerificationStatus.SUSPENDED, isActive = false)
        )

        assertThrows(IllegalArgumentException::class.java) {
            router.routeInbound(
                WhatsAppInboundEvent(
                    provider = "META",
                    providerEventId = "evt-susp",
                    whatsappIdentityId = "WA_SUSP",
                    routingKey = "routing-susp",
                    senderPhone = "+2348011112222",
                    messageId = "msg-susp",
                    messageText = "Hello",
                    receivedAt = 1000L
                )
            )
        }
    }

    @Test
    fun revokedProfessionalInDirectory_failsClosedOnInbound() {
        val directory = InMemoryWhatsAppRoutingDirectory()
        val router = WhatsAppGatewayRouter(directory)
        directory.register(
            WhatsAppIdentity(identityId = "WA_REV", professionalId = "PRO_REV", provider = "META", routingKey = "routing-rev"),
            ProfessionalProfile("PRO_REV", "uid-rev", "Revoked", ProfessionalVerificationStatus.REVOKED, isActive = false)
        )

        assertThrows(IllegalArgumentException::class.java) {
            router.routeInbound(
                WhatsAppInboundEvent(
                    provider = "META",
                    providerEventId = "evt-rev",
                    whatsappIdentityId = "WA_REV",
                    routingKey = "routing-rev",
                    senderPhone = "+2348011112222",
                    messageId = "msg-rev",
                    messageText = "Hello",
                    receivedAt = 1000L
                )
            )
        }
    }

    @Test
    fun inactiveWhatsAppIdentity_failsClosedOnInbound() {
        val directory = InMemoryWhatsAppRoutingDirectory()
        val router = WhatsAppGatewayRouter(directory)
        directory.register(
            WhatsAppIdentity(identityId = "WA_INACTIVE", professionalId = "PRO_ACTIVE", provider = "META", routingKey = "routing-inactive", isActive = false),
            ProfessionalProfile("PRO_ACTIVE", "uid-act", "Active", ProfessionalVerificationStatus.VERIFIED, isActive = true)
        )

        assertThrows(IllegalArgumentException::class.java) {
            router.routeInbound(
                WhatsAppInboundEvent(
                    provider = "META",
                    providerEventId = "evt-inact",
                    whatsappIdentityId = "WA_INACTIVE",
                    routingKey = "routing-inactive",
                    senderPhone = "+2348011112222",
                    messageId = "msg-inact",
                    messageText = "Hello",
                    receivedAt = 1000L
                )
            )
        }
    }

    @Test
    fun identityMismatchedProfessionalId_failsClosed() {
        val directory = InMemoryWhatsAppRoutingDirectory()
        val router = WhatsAppGatewayRouter(directory)
        directory.register(
            WhatsAppIdentity(identityId = "WA_MISMATCH", professionalId = "PRO_DIFFERENT", provider = "META", routingKey = "routing-mismatch"),
            ProfessionalProfile("PRO_REAL", "uid-real", "Real", ProfessionalVerificationStatus.VERIFIED)
        )

        assertThrows(IllegalArgumentException::class.java) {
            router.routeInbound(
                WhatsAppInboundEvent(
                    provider = "META",
                    providerEventId = "evt-mism",
                    whatsappIdentityId = "WA_MISMATCH",
                    routingKey = "routing-mismatch",
                    senderPhone = "+2348011112222",
                    messageId = "msg-mism",
                    messageText = "Hello",
                    receivedAt = 1000L
                )
            )
        }
    }

    @Test
    fun conversationLastMessageAt_isMonotonicEvenWithOutdatedEventTimestamp() {
        val router = router()
        val first = router.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-1",
                whatsappIdentityId = "WA_JOHN",
                routingKey = "john-doe",
                senderPhone = "+2348099998888",
                messageId = "msg-1",
                messageText = "Message 1",
                receivedAt = 5_000L
            )
        )
        assertEquals(5_000L, first.conversation.lastMessageAt)

        // Arrives out-of-order with older timestamp
        val second = router.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-2",
                whatsappIdentityId = "WA_JOHN",
                routingKey = "john-doe",
                senderPhone = "+2348099998888",
                messageId = "msg-2",
                messageText = "Message 2 older timestamp",
                receivedAt = 3_000L
            )
        )
        // Timestamp remains at max (5000L)
        assertEquals(5_000L, second.conversation.lastMessageAt)
    }

    @Test
    fun registrationStoreLookup_preventsToctouSuspensionBypass() {
        val directory = InMemoryWhatsAppRoutingDirectory()
        val regStore = com.careflux.backend.professional.InMemoryProfessionalRegistrationStore()
        val router = WhatsAppGatewayRouter(directory, regStore)

        val reg = com.careflux.backend.professional.ProfessionalRegistration(
            registrationId = "REG_TOCTOU",
            professionalId = "PRO_TOCTOU",
            userUid = "uid-toctou",
            status = com.careflux.backend.professional.ProfessionalRegistrationStatus.VERIFIED,
            createdAt = 1000L,
            updatedAt = 1000L
        )
        regStore.saveRegistration(reg)

        directory.register(
            WhatsAppIdentity(identityId = "WA_TOCTOU", professionalId = "PRO_TOCTOU", provider = "META", routingKey = "routing-toctou"),
            ProfessionalProfile("PRO_TOCTOU", "uid-toctou", "Toctou", ProfessionalVerificationStatus.VERIFIED)
        )

        // Valid while verified in registration store
        val valid = router.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-1",
                whatsappIdentityId = "WA_TOCTOU",
                routingKey = "routing-toctou",
                senderPhone = "+2348011112222",
                messageId = "msg-1",
                messageText = "Hello",
                receivedAt = 1000L
            )
        )
        assertTrue(!valid.isDuplicate)

        // Now professional gets suspended in store
        regStore.saveRegistration(reg.copy(status = com.careflux.backend.professional.ProfessionalRegistrationStatus.SUSPENDED))

        // Inbound traffic MUST fail closed immediately
        assertThrows(IllegalArgumentException::class.java) {
            router.routeInbound(
                WhatsAppInboundEvent(
                    provider = "META",
                    providerEventId = "evt-2",
                    whatsappIdentityId = "WA_TOCTOU",
                    routingKey = "routing-toctou",
                    senderPhone = "+2348011112222",
                    messageId = "msg-2",
                    messageText = "Hello again",
                    receivedAt = 2000L
                )
            )
        }
    }

    @Test
    fun durableWhatsAppRoutingDirectory_persistsStateAcrossRecreation() {
        val tempFile = java.io.File.createTempFile("careflux_whatsapp_routing_test", ".json")
        tempFile.deleteOnExit()

        val dir1 = com.careflux.backend.professional.DurableWhatsAppRoutingDirectory(tempFile)
        val router1 = WhatsAppGatewayRouter(dir1)

        val prof = ProfessionalProfile("PRO_DURABLE", "uid-durable", "Pharm. Durable", ProfessionalVerificationStatus.VERIFIED)
        val ident = WhatsAppIdentity("WA_DURABLE", "PRO_DURABLE", "META", routingKey = "durable-key")

        router1.registerProfessional(prof, ident)

        val routed1 = router1.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-dur-1",
                whatsappIdentityId = "WA_DURABLE",
                routingKey = "durable-key",
                senderPhone = "+2348099998888",
                messageId = "msg-dur-1",
                messageText = "Hello durable test",
                receivedAt = 1000L
            )
        )
        assertEquals("PRO_DURABLE", routed1.professionalId)

        // Recreate directory from same file
        val dir2 = com.careflux.backend.professional.DurableWhatsAppRoutingDirectory(tempFile)
        val router2 = WhatsAppGatewayRouter(dir2)

        val resolved = dir2.resolveByRoutingKey("durable-key")
        assertTrue(resolved != null)
        assertEquals("PRO_DURABLE", resolved!!.second.professionalId)

        val conv = dir2.findConversationByConversationId(routed1.conversation.conversationId)
        assertTrue(conv != null)

        val msgs = dir2.getMessagesForConversation(routed1.conversation.conversationId)
        assertEquals(1, msgs.size)
        assertEquals("Hello durable test", msgs[0].content)

        // Verify duplicate detection persists across restart
        val routed2 = router2.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-dur-1",
                whatsappIdentityId = "WA_DURABLE",
                routingKey = "durable-key",
                senderPhone = "+2348099998888",
                messageId = "msg-dur-1",
                messageText = "Hello durable test",
                receivedAt = 1000L
            )
        )
        assertTrue(routed2.isDuplicate)
    }
}
