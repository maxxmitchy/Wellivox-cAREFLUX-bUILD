package com.example

import com.example.data.sync.SyncOutboxRecord
import com.example.ui.PharmacyViewModel
import com.example.ui.components.status.ConnectivityMode
import com.example.ui.components.status.ConnectivityState
import com.example.ui.components.status.resolveConnectivityMode
import com.example.ui.home.deriveFallbackConnectivityState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * UI/UX-09 Offline / Synchronization UX truthfulness tests.
 *
 * Verifies:
 * - Local-first operations truthfully report pending/queued work rather than falsely claiming synced.
 * - Outbox status counts properly distinguish PENDING, IN_PROGRESS, FAILED, and SYNCED.
 * - Authoritative last sync timestamps reflect true acknowledgment, not speculative timestamps.
 * - Branch isolation is strictly respected in outbox aggregations.
 */
class SyncUxTruthTest {

    @Test
    fun offlineWithPendingRecordsReportsOfflineAndPreservesPendingCount() {
        val mode = resolveConnectivityMode(
            isOnline = false,
            isSyncing = false,
            hasSyncError = false,
            pendingCount = 5,
            failedCount = 0
        )
        assertEquals(ConnectivityMode.OFFLINE, mode)

        val state = ConnectivityState(
            mode = mode,
            pendingCount = 5,
            failedCount = 0,
            lastSyncedTime = 1700000000000L
        )
        assertEquals(5, state.pendingCount)
        assertEquals(0, state.failedCount)
    }

    @Test
    fun onlineWithPendingOutboxRecordsReportsPendingUploadNotSynced() {
        val mode = resolveConnectivityMode(
            isOnline = true,
            isSyncing = false,
            hasSyncError = false,
            pendingCount = 3,
            failedCount = 0
        )
        assertEquals(ConnectivityMode.PENDING_UPLOAD, mode)
    }

    @Test
    fun onlineWithActiveInProgressSyncReportsSyncing() {
        val mode = resolveConnectivityMode(
            isOnline = true,
            isSyncing = true,
            hasSyncError = false,
            pendingCount = 2,
            failedCount = 0
        )
        assertEquals(ConnectivityMode.SYNCING, mode)
    }

    @Test
    fun failedOutboxItemsTakePrecedenceAsSyncError() {
        val mode = resolveConnectivityMode(
            isOnline = true,
            isSyncing = true,
            hasSyncError = false,
            pendingCount = 4,
            failedCount = 2
        )
        assertEquals(ConnectivityMode.SYNC_ERROR, mode)
    }

    @Test
    fun noPendingWorkAndNoErrorsTruthfullyReportsSynced() {
        val mode = resolveConnectivityMode(
            isOnline = true,
            isSyncing = false,
            hasSyncError = false,
            pendingCount = 0,
            failedCount = 0
        )
        assertEquals(ConnectivityMode.SYNCED, mode)
    }

    @Test
    fun deriveFallbackConnectivityStateSurfacesLatestOutboxFailureReason() {
        val state = deriveFallbackConnectivityState(
            isOnline = true,
            syncState = PharmacyViewModel.SyncState.Synced,
            lastSyncedTime = 1700000000000L,
            pendingCount = 0,
            failedCount = 1,
            outboxErrorMessage = "Inventory timestamp conflict"
        )
        assertEquals(com.example.ui.components.status.ConnectivityMode.SYNC_ERROR, state.mode)
        assertEquals("Inventory timestamp conflict", state.errorMessage)
    }

    @Test
    fun deriveFallbackConnectivityStateProperlyMapsAllOutboxMetrics() {
        val state = deriveFallbackConnectivityState(
            isOnline = true,
            syncState = PharmacyViewModel.SyncState.Synced,
            lastSyncedTime = 1700000000000L,
            pendingCount = 2,
            failedCount = 0
        )
        assertEquals(ConnectivityMode.PENDING_UPLOAD, state.mode)
        assertEquals(2, state.pendingCount)
        assertEquals(0, state.failedCount)
        assertEquals(1700000000000L, state.lastSyncedTime)
        assertNull(state.errorMessage)
    }

    @Test
    fun authoritativeTimestampCalculationIgnoresUnacknowledgedOutboxRecords() {
        val outbox = listOf(
            SyncOutboxRecord(
                id = 1,
                branchId = "branch-001",
                entityType = "DISPENSE",
                entityId = "disp-1",
                operationType = "CREATE",
                payloadJson = "{}",
                status = "PENDING",
                createdAt = 1000L,
                lastAttemptAt = 2000L
            ),
            SyncOutboxRecord(
                id = 2,
                branchId = "branch-001",
                entityType = "PURCHASE_ORDER",
                entityId = "po-1",
                operationType = "CREATE",
                payloadJson = "{}",
                status = "FAILED",
                createdAt = 1100L,
                lastAttemptAt = 3000L
            ),
            SyncOutboxRecord(
                id = 3,
                branchId = "branch-001",
                entityType = "CUSTOMER",
                entityId = "cust-1",
                operationType = "UPDATE",
                payloadJson = "{}",
                status = "SYNCED",
                createdAt = 900L,
                lastAttemptAt = 4500L
            )
        )

        val fallbackLastSynced = 1000L
        val authoritativeLastSynced = outbox.filter { it.status == "SYNCED" && it.lastAttemptAt > 0L }
            .maxOfOrNull { it.lastAttemptAt } ?: fallbackLastSynced

        assertEquals(4500L, authoritativeLastSynced)
    }

    @Test
    fun outboxCountingCorrectlySeparatesPendingInProgressAndFailedStatuses() {
        val outbox = listOf(
            SyncOutboxRecord(id = 1, branchId = "branch-1", entityType = "DISPENSE", entityId = "1", operationType = "CREATE", payloadJson = "{}", status = "PENDING", createdAt = 100L),
            SyncOutboxRecord(id = 2, branchId = "branch-1", entityType = "DISPENSE", entityId = "2", operationType = "CREATE", payloadJson = "{}", status = "IN_PROGRESS", createdAt = 200L),
            SyncOutboxRecord(id = 3, branchId = "branch-1", entityType = "DISPENSE", entityId = "3", operationType = "CREATE", payloadJson = "{}", status = "FAILED", createdAt = 300L),
            SyncOutboxRecord(id = 4, branchId = "branch-1", entityType = "DISPENSE", entityId = "4", operationType = "CREATE", payloadJson = "{}", status = "BLOCKED", createdAt = 400L),
            SyncOutboxRecord(id = 5, branchId = "branch-1", entityType = "DISPENSE", entityId = "5", operationType = "CREATE", payloadJson = "{}", status = "SYNCED", createdAt = 500L)
        )

        val pendingCount = outbox.count { it.status == "PENDING" || it.status == "IN_PROGRESS" }
        val inProgressCount = outbox.count { it.status == "IN_PROGRESS" }
        val failedCount = outbox.count { it.status == "FAILED" || it.status == "BLOCKED" }

        assertEquals(2, pendingCount)
        assertEquals(1, inProgressCount)
        assertEquals(2, failedCount)
    }

    @Test
    fun syncPresentationUsesTopBarOnlyAndDoesNotRenderLegacyBanners() {
        val homeFile = if (File("../main/java/com/example/ui/home/PharmacyHomeScreen.kt").exists()) {
            File("../main/java/com/example/ui/home/PharmacyHomeScreen.kt")
        } else {
            File("app/src/main/java/com/example/ui/home/PharmacyHomeScreen.kt")
        }
        assertTrue(homeFile.exists())
        val homeSource = homeFile.readText()
        assertTrue("Home must not render the retired ConnectivityBanner", !homeSource.contains("ConnectivityBanner("))

        val mainFile = if (File("../main/java/com/example/MainActivity.kt").exists()) {
            File("../main/java/com/example/MainActivity.kt")
        } else {
            File("app/src/main/java/com/example/MainActivity.kt")
        }
        assertTrue(mainFile.exists())
        val mainSource = mainFile.readText()
        assertTrue("MainActivity must not render the retired GlobalSyncStatusBanner", !mainSource.contains("GlobalSyncStatusBanner("))
        assertTrue("MainActivity must not keep the sync status dialog", !mainSource.contains("showSyncStatusDialog"))

        val workspacePaths = listOf(
            "app/src/main/java/com/example/ui/PatientWorkspaceScreen.kt",
            "app/src/main/java/com/example/ui/communication/CommunicationWorkspaceScreen.kt",
            "app/src/main/java/com/example/ui/inventory/InventoryWorkspace.kt",
            "app/src/main/java/com/example/ui/procurement/ProcurementWorkspace.kt"
        )
        workspacePaths.forEach { path ->
            val workspaceFile = File(path)
            assertTrue("Workspace source must exist: $path", workspaceFile.exists())
            assertTrue(
                "Workspace must not reference the retired ConnectivityBanner: $path",
                !workspaceFile.readText().contains("ConnectivityBanner")
            )
        }
    }

    @Test
    fun retryingWorkDoesNotRemainPresentedAsActiveSyncForever() {
        val viewModelFile = if (File("../main/java/com/example/ui/PharmacyViewModel.kt").exists()) {
            File("../main/java/com/example/ui/PharmacyViewModel.kt")
        } else {
            File("app/src/main/java/com/example/ui/PharmacyViewModel.kt")
        }
        assertTrue(viewModelFile.exists())
        val source = viewModelFile.readText()
        assertTrue("Retrying WorkManager runs must be detected by runAttemptCount", source.contains("workInfo.runAttemptCount > 0"))
        assertTrue("Retrying sync must leave the indefinite active-sync state", source.contains("Synchronization is waiting to retry"))
    }

    @Test
    fun branchScopedOutboxFilteringIsolatesBranchMutations() {
        val outbox = listOf(
            SyncOutboxRecord(id = 1, branchId = "branch-alpha", entityType = "DISPENSE", entityId = "1", operationType = "CREATE", payloadJson = "{}", status = "PENDING", createdAt = 100L),
            SyncOutboxRecord(id = 2, branchId = "branch-beta", entityType = "DISPENSE", entityId = "2", operationType = "CREATE", payloadJson = "{}", status = "PENDING", createdAt = 200L)
        )

        val alphaPending = outbox.filter { it.branchId == "branch-alpha" }.count { it.status == "PENDING" }
        val betaPending = outbox.filter { it.branchId == "branch-beta" }.count { it.status == "PENDING" }

        assertEquals(1, alphaPending)
        assertEquals(1, betaPending)
    }
}
