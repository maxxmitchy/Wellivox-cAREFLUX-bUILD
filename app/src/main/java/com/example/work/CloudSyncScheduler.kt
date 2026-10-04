package com.example.work

import android.content.Context
import androidx.work.Constraints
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

        // Manual Sync is a user command. KEEP is correct for an already-active
        // sync, but a terminal SUCCEEDED/FAILED/CANCELLED run must not block the
        // next manual request from creating a fresh worker.
        val existingState = workManager
            .getWorkInfosForUniqueWork(IMMEDIATE_WORK_NAME)
            .get()
            .firstOrNull()
            ?.state

        val active = existingState == androidx.work.WorkInfo.State.ENQUEUED ||
            existingState == androidx.work.WorkInfo.State.RUNNING ||
            existingState == androidx.work.WorkInfo.State.BLOCKED

        if (!active) {
            workManager.enqueueUniqueWork(
                IMMEDIATE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
