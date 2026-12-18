package com.careflux.backend.professional

import com.careflux.backend.auth.AuthenticatedActor

/**
 * Explicit authorization scope for a professional's messaging identity.
 * This is deliberately independent from the pharmacy branch selected for a
 * medicine recommendation.
 */
data class ProfessionalMessagingScope(
    val scopeId: String,
    val organizationId: String,
    val whatsappIdentityId: String
)

interface ProfessionalMessagingScopeProvider {
    fun resolve(professional: ProfessionalProfile, actor: AuthenticatedActor): ProfessionalMessagingScope?
}

class FailClosedProfessionalMessagingScopeProvider : ProfessionalMessagingScopeProvider {
    override fun resolve(
        professional: ProfessionalProfile,
        actor: AuthenticatedActor
    ): ProfessionalMessagingScope? = null
}

class InMemoryProfessionalMessagingScopeProvider(
    private val scopes: Map<String, ProfessionalMessagingScope>
) : ProfessionalMessagingScopeProvider {
    override fun resolve(
        professional: ProfessionalProfile,
        actor: AuthenticatedActor
    ): ProfessionalMessagingScope? =
        scopes[professional.professionalId]
            ?.takeIf { it.organizationId == actor.organizationId }
            ?.takeIf { actor.authorizedMessagingScopes.contains(it.scopeId) }
}
