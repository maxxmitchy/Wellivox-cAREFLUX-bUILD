package com.example.ui

import com.example.ui.components.status.ConnectivityMode

/**
 * Package-local bridge for the Patient workspace's unqualified connectivity call.
 * The canonical implementation lives in ConnectivityStatus.kt.
 */
internal fun resolveConnectivityMode(
    isOnline: Boolean,
    isSyncing: Boolean,
    hasSyncError: Boolean,
    pendingCount: Int,
    failedCount: Int = 0
): ConnectivityMode = com.example.ui.components.status.resolveConnectivityMode(
    isOnline = isOnline,
    isSyncing = isSyncing,
    hasSyncError = hasSyncError,
    pendingCount = pendingCount,
    failedCount = failedCount
)
