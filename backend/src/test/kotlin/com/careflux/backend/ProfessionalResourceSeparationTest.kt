package com.careflux.backend

import com.careflux.backend.auth.AuthenticatedActor
import com.careflux.backend.auth.CarefluxServerAuthenticator
import com.careflux.backend.auth.MessagePayloadHasher
import com.careflux.backend.model.BackendRecipientRecord
import com.careflux.backend.persistence.DurableFileBackendPersistenceStore
import com.careflux.backend.professional.InMemoryProfessionalMessagingScopeProvider
import com.careflux.backend.professional.ProfessionalMessagingScope
import com.careflux.backend.professional.ProfessionalProfile
import com.careflux.backend.professional.ProfessionalVerificationStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProfessionalResourceSeparationTest {

    @Test
    fun messagingScope_isPreservedThroughAuthenticatedSession() {
        val authenticator = CarefluxServerAuthenticator()
        authenticator.registerSession(
            "scope-token",
            AuthenticatedActor(
                uid = "uid-prof",
                organizationId = "ORG_1",
                authorizedBranches = emptySet(),
                role = "Pharmacist",
                authorizedMessagingScopes = setOf("MSG_PROF_1")
            )
        )

        val actor = authenticator.authenticate("scope-token")
        assertNotNull(actor)
        assertTrue(actor!!.authorizedBranches.isEmpty())
        assertTrue(actor.authorizedMessagingScopes.contains("MSG_PROF_1"))
    }

    @Test
    fun messagingScopeProvider_doesNotRequireRecommendationBranchMembership() {
        val actor = AuthenticatedActor(
            uid = "uid-prof",
            organizationId = "ORG_1",
            authorizedBranches = emptySet(),
            role = "Pharmacist",
            authorizedMessagingScopes = setOf("MSG_PROF_1")
        )
        val profile = ProfessionalProfile(
            professionalId = "PROF_1",
            userUid = actor.uid,
            displayName = "Professional",
            verificationStatus = ProfessionalVerificationStatus.VERIFIED,
            isActive = true
        )

        val scope = InMemoryProfessionalMessagingScopeProvider(
            mapOf(
                "PROF_1" to ProfessionalMessagingScope(
                    scopeId = "MSG_PROF_1",
                    organizationId = "ORG_1",
                    whatsappIdentityId = "WA_PROF_1"
                )
            )
        ).resolve(profile, actor)

        assertNotNull(scope)
        assertTrue(scope!!.scopeId == "MSG_PROF_1")
    }

    @Test
    fun approvalHash_changesWhenMessagingScopeChanges() {
        val base = MessagePayloadHasher.computeCanonicalHash(
            messageGlobalId = "MSG_1",
            branchId = "",
            messagingScopeId = "MSG_SCOPE_A",
            organizationId = "ORG_1",
            recipientPhone = "+2348000000000",
            channel = "WHATSAPP",
            messageType = "ProfessionalRecommendation",
            messageContent = "Approved message"
        )
        val other = MessagePayloadHasher.computeCanonicalHash(
            messageGlobalId = "MSG_1",
            branchId = "",
            messagingScopeId = "MSG_SCOPE_B",
            organizationId = "ORG_1",
            recipientPhone = "+2348000000000",
            channel = "WHATSAPP",
            messageType = "ProfessionalRecommendation",
            messageContent = "Approved message"
        )

        assertFalse(base == other)
    }

    @Test
    fun recipientAuthorization_isolatedByMessagingScope() {
        val store = DurableFileBackendPersistenceStore(
            File(System.getProperty("java.io.tmpdir"), "scope_isolation_test_" + System.nanoTime())
        )
        try {
            store.registerRecipient(
                BackendRecipientRecord(
                    id = "RECIP_1",
                    organizationId = "ORG_1",
                    branchId = "",
                    phoneNumber = "+2348000000000",
                    messagingPermitted = true,
                    messagingScopeId = "MSG_SCOPE_A"
                )
            )

            assertTrue(
                store.isRecipientAuthorized(
                    organizationId = "ORG_1",
                    branchId = "",
                    recipientPhone = "+2348000000000",
                    messagingScopeId = "MSG_SCOPE_A"
                )
            )
            assertFalse(
                store.isRecipientAuthorized(
                    organizationId = "ORG_1",
                    branchId = "",
                    recipientPhone = "+2348000000000",
                    messagingScopeId = "MSG_SCOPE_B"
                )
            )
        } finally {
            store.clear()
        }
    }
}
