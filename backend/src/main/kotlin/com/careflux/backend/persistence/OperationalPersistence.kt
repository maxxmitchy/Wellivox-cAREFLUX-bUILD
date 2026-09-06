package com.careflux.backend.persistence

import com.careflux.backend.workspace.PermissionSet
import com.careflux.backend.workspace.WorkspaceContext

/**
 * Provider-neutral persistence boundary for operational CAREFLUX data.
 *
 * Implementations are responsible for composing the configured Firestore and
 * PostgreSQL stores. The HTTP layer and workspace services must depend on this
 * contract rather than opening datastore connections themselves.
 */
interface OperationalPersistence {
    suspend fun getWorkspaceContext(userId: String): WorkspaceContext?
    suspend fun getPermissions(userId: String): PermissionSet?
}

/**
 * Explicit unavailable implementation used until the operational datastore
 * wiring is configured. It fails closed rather than manufacturing workspace
 * context or permissions.
 */
class UnconfiguredOperationalPersistence : OperationalPersistence {
    override suspend fun getWorkspaceContext(userId: String): WorkspaceContext? =
        throw IllegalStateException("CAREFLUX operational persistence is not configured")

    override suspend fun getPermissions(userId: String): PermissionSet? =
        throw IllegalStateException("CAREFLUX operational persistence is not configured")
}
