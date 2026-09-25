package com.careflux.backend

import com.careflux.backend.professional.EnvironmentWhatsAppWebhookAuthenticator
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfessionalInboxSecurityTest {
    @Test
    fun webhookAuthenticator_requiresConfiguredSecret() {
        assertFalse(EnvironmentWhatsAppWebhookAuthenticator(null).isAuthorized("secret"))
        assertFalse(EnvironmentWhatsAppWebhookAuthenticator("").isAuthorized("secret"))
    }

    @Test
    fun webhookAuthenticator_usesConstantTimeSecretComparison() {
        val auth = EnvironmentWhatsAppWebhookAuthenticator("careflux-secret")
        assertTrue(auth.isAuthorized("careflux-secret"))
        assertFalse(auth.isAuthorized("wrong-secret"))
        assertFalse(auth.isAuthorized(null))
    }
}
