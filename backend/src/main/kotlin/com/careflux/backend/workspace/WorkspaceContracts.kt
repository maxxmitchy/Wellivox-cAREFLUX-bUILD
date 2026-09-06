package com.careflux.backend.workspace

import kotlinx.serialization.Serializable

/**
 * Shared read contract for CAREFLUX management surfaces.
 *
 * Android and Web must consume the same authoritative operational domain.
 * This boundary deliberately contains no UI concerns, local persistence,
 * or provider-specific implementation details.
 */
@Serializable
data class WorkspaceContext(
    val organizationId: String,
    val organizationName: String,
    val branchId: String,
    val branchName: String,
    val userId: String,
    val displayName: String,
    val role: String,
    val syncState: SyncState = SyncState.NOT_CONNECTED
)

@Serializable
enum class SyncState {
    SYNCED,
    SYNCING,
    OFFLINE,
    SYNC_PENDING,
    SYNC_FAILED,
    NOT_CONNECTED
}

@Serializable
data class PermissionSet(
    val capabilities: Set<String>,
    val source: String = "authoritative"
)

/**
 * Provider-neutral operational read boundary.
 * Implementations may compose Firestore and PostgreSQL, but callers must not
 * depend directly on either datastore.
 */
interface AuthoritativeWorkspaceBackend {
    suspend fun getWorkspaceContext(userId: String): WorkspaceContext
    suspend fun getPermissions(userId: String): PermissionSet
}
