package com.example

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.TestListenableWorkerBuilder
import com.example.data.BatchStatus
import com.example.data.InventoryBatch
import com.example.data.InventoryItem
import com.example.data.PharmacyDatabase
import com.example.data.auth.AuthRepository
import com.example.data.auth.AuthUser
import com.example.work.AIOperationsWorker
import com.example.util.SmartNotificationDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class AIOperationsWorkerExpiryTest {
    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(context, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        PharmacyDatabase.setTestInstance(database)
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = "worker-expiry-user",
                email = "expiry-test@careflux.local",
                displayName = "Expiry Test",
                isEmailVerified = true
            )
        )
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE).edit()
            .putString("cached_uid", "worker-expiry-user")
            .putString("cached_branch_id", "branch-expiry-test")
            .putString("cached_role", "Pharmacist")
            .putBoolean("notifications_enabled", true)
            .putBoolean("notif_pref_expiry", true)
            .putString("last_morning_expiry_date", "")
            .putString("last_afternoon_expiry_date", "")
            .commit()
    }

    @After
    fun tearDown() {
        AuthRepository.clearTestOverrides()
        PharmacyDatabase.setTestInstance(null)
        database.close()
        ShadowSystemClock.reset()
        AIOperationsWorker.currentTimeMillisProvider = System::currentTimeMillis
        SmartNotificationDispatcher.currentTimeMillisProvider = System::currentTimeMillis
    }

    @Test
    fun workerDispatchesExpiryNotificationFromBatchExpiryAndRemainingQuantity() = runBlocking {
        val calendar = Calendar.getInstance().apply {
            timeInMillis = ShadowSystemClock.currentTimeMillis()
            set(Calendar.HOUR_OF_DAY, 10)
            set(Calendar.MINUTE, 15)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= ShadowSystemClock.currentTimeMillis()) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        val now = calendar.timeInMillis
        AIOperationsWorker.currentTimeMillisProvider = { now }
        SmartNotificationDispatcher.currentTimeMillisProvider = { now }
        ShadowSystemClock.advanceBy(now - ShadowSystemClock.currentTimeMillis(), TimeUnit.MILLISECONDS)
        val dayMs = 24L * 60 * 60 * 1000L
        val branchId = "branch-expiry-test"
        val uniqueSuffix = java.util.UUID.randomUUID().toString()
        val productName = "Worker Test Metformin $uniqueSuffix"
        val batchNumber = "AUTHORITATIVE-BATCH-$uniqueSuffix"

        val itemId = database.pharmacyDao().insertInventoryItem(
            InventoryItem(
                name = productName,
                dosage = "500mg",
                stockQuantity = 0,
                minRequiredStock = 5,
                category = "Diabetes",
                expiryDate = now + 80 * dayMs,
                batchNumber = "STALE-CATALOGUE-BATCH",
                globalId = "worker-expiry-item-global",
                branchId = branchId,
                originatingUserUid = "worker-expiry-user"
            )
        ).toInt()
        database.pharmacyDao().insertInventoryBatch(
            InventoryBatch(
                inventoryItemId = itemId,
                inventoryItemGlobalId = "worker-expiry-item-global",
                batchNumber = batchNumber,
                stockQuantity = 7,
                expiryDate = now + 10 * dayMs,
                status = BatchStatus.ACTIVE,
                branchId = branchId,
                originatingUserUid = "worker-expiry-user",
                globalId = "worker-expiry-batch-$uniqueSuffix"
            )
        )

        val result = TestListenableWorkerBuilder<AIOperationsWorker>(context).build().doWork()
        assertEquals(androidx.work.ListenableWorker.Result.success(), result)

        val expectedToday = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(now))
        assertEquals(
            "A successful dispatch must mark the morning expiry notification as sent",
            expectedToday,
            context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                .getString("last_morning_expiry_date", "")
        )

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val expiryNotification = shadowOf(notificationManager).allNotifications
            .firstOrNull { notification ->
                notification.extras?.getCharSequence(android.app.Notification.EXTRA_TEXT)
                    ?.toString()?.contains(productName) == true
            }
        assertNotNull("Worker should dispatch an expiry notification for the physical batch", expiryNotification)
        val title = expiryNotification!!.extras.getCharSequence(android.app.Notification.EXTRA_TITLE).toString()
        val text = expiryNotification.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString()
        assertTrue(title.contains("Expiry watch"))
        assertTrue(text.contains(productName))
        assertTrue(text.contains(batchNumber))
        assertTrue(text.contains("7"))
        assertTrue(!text.contains("STALE-CATALOGUE-BATCH"))
    }
}
