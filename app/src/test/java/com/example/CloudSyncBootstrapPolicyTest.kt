package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.work.CloudSyncScheduler
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CloudSyncBootstrapPolicyTest {

    @Test
    fun initialReconciliationIsRememberedPerBranch() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val prefs = application.getSharedPreferences("careflux_sync_state", Application.MODE_PRIVATE)
        prefs.edit().clear().commit()

        assertFalse(CloudSyncScheduler.hasCompletedInitialReconciliation(application, "BRANCH_A"))
        assertFalse(CloudSyncScheduler.hasCompletedInitialReconciliation(application, "BRANCH_B"))

        CloudSyncScheduler.markInitialReconciliationComplete(application, "BRANCH_A")

        assertTrue(CloudSyncScheduler.hasCompletedInitialReconciliation(application, "BRANCH_A"))
        assertFalse("A completed sync for one branch must not suppress another branch's first hydration.",
            CloudSyncScheduler.hasCompletedInitialReconciliation(application, "BRANCH_B"))
    }

    @Test
    fun lastSuccessfulSyncTimestampSurvivesViewModelRecreation() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val expected = 1_801_234_567_890L

        CloudSyncScheduler.markLastSuccessfulSync(application, expected)

        assertTrue(CloudSyncScheduler.getLastSuccessfulSyncAt(application) == expected)
    }

    @Test
    fun blankBranchCannotBeMarkedAsHydrated() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        CloudSyncScheduler.markInitialReconciliationComplete(application, "   ")

        assertFalse(CloudSyncScheduler.hasCompletedInitialReconciliation(application, ""))
        assertFalse(CloudSyncScheduler.hasCompletedInitialReconciliation(application, "   "))
    }
}
