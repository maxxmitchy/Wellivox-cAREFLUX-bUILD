package com.careflux.backend

import com.careflux.backend.professional.InMemoryWhatsAppRoutingDirectory
import com.careflux.backend.professional.ProfessionalProfile
import com.careflux.backend.professional.ProfessionalVerificationStatus
import com.careflux.backend.professional.WhatsAppGatewayRouter
import com.careflux.backend.professional.WhatsAppIdentity
import com.careflux.backend.professional.WhatsAppInboundEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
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
}
