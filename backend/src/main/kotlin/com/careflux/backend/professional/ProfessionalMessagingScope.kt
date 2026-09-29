package com.careflux.backend.professional

import com.careflux.backend.auth.AuthenticatedActor

/**
 * Authorizes the messaging identity of a professional independently from any
 * pharmacy branch that may supply a recommended medicine.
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
