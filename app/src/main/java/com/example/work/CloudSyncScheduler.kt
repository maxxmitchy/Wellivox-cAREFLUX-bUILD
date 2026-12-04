package com.example.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Single scheduling authority for durable cloud synchronization.
 *
 * Local writes are authoritative and durable in Room/outbox. This scheduler
 * only asks WorkManager to drain that queue when network connectivity exists.
 */
object CloudSyncScheduler {
    const val PERIODIC_WORK_NAME = "cloud_sync_periodic"
    const val IMMEDIATE_WORK_NAME = "cloud_sync_immediate"
    const val INPUT_SYNC_MODE = "sync_mode"
    const val MODE_OUTBOX_ONLY = "OUTBOX_ONLY"
    private const val SYNC_STATE_PREFS = "careflux_sync_state"
    private const val INITIAL_RECONCILIATION_PREFIX = "initial_reconciliation_complete_"
    private const val LAST_SUCCESSFUL_SYNC_KEY = "last_successful_sync_at"

    fun getLastSuccessfulSyncAt(context: Context): Long =
        context.applicationContext
            .getSharedPreferences(SYNC_STATE_PREFS, Context.MODE_PRIVATE)
            .getLong(LAST_SUCCESSFUL_SYNC_KEY, 0L)

    fun markLastSuccessfulSync(context: Context, timestamp: Long = System.currentTimeMillis()) {
        context.applicationContext
            .getSharedPreferences(SYNC_STATE_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(LAST_SUCCESSFUL_SYNC_KEY, timestamp)
            .apply()
    }

    /**
     * A branch only needs an eager full hydration once on this installation.
     * Later foreground launches restore Room immediately and let periodic
     * reconciliation plus the durable outbox handle remote/local changes.
     */
    fun hasCompletedInitialReconciliation(context: Context, branchId: String): Boolean {
        val cleanBranchId = branchId.trim()
        if (cleanBranchId.isBlank()) return false
        return context.applicationContext
            .getSharedPreferences(SYNC_STATE_PREFS, Context.MODE_PRIVATE)
            .getBoolean(INITIAL_RECONCILIATION_PREFIX + cleanBranchId, false)
    }

    fun markInitialReconciliationComplete(context: Context, branchId: String) {
        val cleanBranchId = branchId.trim()
        if (cleanBranchId.isBlank()) return
        context.applicationContext
            .getSharedPreferences(SYNC_STATE_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(INITIAL_RECONCILIATION_PREFIX + cleanBranchId, true)
            .apply()
    }

    private fun networkConstraints(): Constraints =
        Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<CloudSyncWorker>(
            15,
            TimeUnit.MINUTES
        )
            .setConstraints(networkConstraints())
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun enqueueImmediate(context: Context) {
        val workManager = WorkManager.getInstance(context.applicationContext)
        val request = OneTimeWorkRequestBuilder<CloudSyncWorker>()
            .setConstraints(networkConstraints())
            .build()

        // Manual Sync is a full reconciliation command. If an outbox-only run
        // is active, replace it with the requested full pass; otherwise let an
        // already-running full reconciliation finish without duplication.
        val existingWork = workManager
            .getWorkInfosForUniqueWork(IMMEDIATE_WORK_NAME)
            .get()
        // Unique work can expose more than one WorkInfo across chained/replaced
        // generations. Evaluate the complete set rather than trusting list order.
        val activeWork = existingWork.filter { isActiveSyncState(it.state) }
        val hasActiveOutboxOnlyWork = activeWork.any { MODE_OUTBOX_ONLY in it.tags }

        if (activeWork.isEmpty() || hasActiveOutboxOnlyWork) {
            workManager.enqueueUniqueWork(
                IMMEDIATE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }

    /**
     * Local writes only need their durable outbox delivered. They must not
     * trigger a broad download/reconciliation of every branch collection.
     */
    fun enqueueOutboxOnly(context: Context) {
        val workManager = WorkManager.getInstance(context.applicationContext)
        val existingWork = workManager
            .getWorkInfosForUniqueWork(IMMEDIATE_WORK_NAME)
            .get()
        val hasActiveWork = existingWork.any { isActiveSyncState(it.state) }
        if (hasActiveWork) return

        val request = OneTimeWorkRequestBuilder<CloudSyncWorker>()
            .addTag(MODE_OUTBOX_ONLY)
            .setInputData(
                Data.Builder()
                    .putString(INPUT_SYNC_MODE, MODE_OUTBOX_ONLY)
                    .build()
            )
            .setConstraints(networkConstraints())
            .build()

        workManager.enqueueUniqueWork(
            IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }
}


/** WorkManager states that still represent work capable of executing. */
internal fun isActiveSyncState(state: androidx.work.WorkInfo.State): Boolean =
    state == androidx.work.WorkInfo.State.ENQUEUED ||
        state == androidx.work.WorkInfo.State.RUNNING ||
        state == androidx.work.WorkInfo.State.BLOCKED
