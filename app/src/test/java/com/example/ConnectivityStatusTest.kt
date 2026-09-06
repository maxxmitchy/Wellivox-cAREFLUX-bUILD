package com.example

import com.example.ui.components.status.ConnectivityMode
import com.example.ui.components.status.resolveConnectivityMode
import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectivityStatusTest {

    @Test
    fun offlineTakesPrecedenceAndPreservesPendingCountSeparately() {
        assertEquals(
            ConnectivityMode.OFFLINE,
            resolveConnectivityMode(isOnline = false, isSyncing = false, hasSyncError = false, pendingCount = 3)
        )
    }

    @Test
    fun explicitSyncErrorIsNotPresentedAsSynced() {
        assertEquals(
            ConnectivityMode.SYNC_ERROR,
            resolveConnectivityMode(isOnline = true, isSyncing = false, hasSyncError = true, pendingCount = 0)
        )
    }

    @Test
    fun syncErrorTakesPrecedenceOverQueuedWork() {
        assertEquals(
            ConnectivityMode.SYNC_ERROR,
            resolveConnectivityMode(isOnline = true, isSyncing = false, hasSyncError = true, pendingCount = 4)
        )
    }

    @Test
    fun failedOutboxWorkIsSyncAttention() {
        assertEquals(
            ConnectivityMode.SYNC_ERROR,
            resolveConnectivityMode(isOnline = true, isSyncing = false, hasSyncError = false, pendingCount = 0, failedCount = 2)
        )
    }

    @Test
    fun failedWorkOutranksQueuedWork() {
        assertEquals(
            ConnectivityMode.SYNC_ERROR,
            resolveConnectivityMode(isOnline = true, isSyncing = true, hasSyncError = false, pendingCount = 3, failedCount = 1)
        )
    }

    @Test
    fun activeSyncIsVisibleBeforeQueuedWork() {
        assertEquals(
            ConnectivityMode.SYNCING,
            resolveConnectivityMode(isOnline = true, isSyncing = true, hasSyncError = false, pendingCount = 2)
        )
    }

    @Test
    fun pendingWorkPreventsFalseSyncedState() {
        assertEquals(
            ConnectivityMode.PENDING_UPLOAD,
            resolveConnectivityMode(isOnline = true, isSyncing = false, hasSyncError = false, pendingCount = 1)
        )
    }

    @Test
    fun noPendingWorkAndNoFailureIsSynced() {
        assertEquals(
            ConnectivityMode.SYNCED,
            resolveConnectivityMode(isOnline = true, isSyncing = false, hasSyncError = false, pendingCount = 0)
        )
    }
}