package com.careflux.backend.workspace

/**
 * Minimal authoritative read boundary for the first shared workspace slice.
 * Implementations own datastore details; HTTP and Android/Web clients do not.
 */
interface OperationalPersistence {
    suspend fun workspaceContext(userId: String): WorkspaceContext
    suspend fun permissions(userId: String): PermissionSet
}

/** Explicitly unavailable until a real datastore adapter is configured. */
class UnconfiguredOperationalPersistence : OperationalPersistence {
    private fun unavailable(): Nothing = throw IllegalStateException(
        "CAREFLUX operational persistence is not configured"
    )

    override suspend fun workspaceContext(userId: String): WorkspaceContext = unavailable()

    override suspend fun permissions(userId: String): PermissionSet = unavailable()
}
