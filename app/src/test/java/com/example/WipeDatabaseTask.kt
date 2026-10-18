package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.InventoryItem
import com.example.data.PharmacyDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WipeDatabaseTask {

    @Test
    fun clearAllTablesEmptiesIsolatedLocalDatabase() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // Never wipe the persistent app database or invoke a remote wipe from a unit test.
        val db = Room.inMemoryDatabaseBuilder(context, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.pharmacyDao()
            dao.insertInventoryItem(
                InventoryItem(
                    name = "Wipe Test Item",
                    dosage = "test",
                    stockQuantity = 3,
                    minRequiredStock = 1,
                    category = "Test",
                    branchId = "WIPE_TEST_BRANCH",
                    originatingUserUid = "WIPE_TEST_USER"
                )
            )
            assertTrue(dao.getInventoryForBranch("WIPE_TEST_BRANCH").first().isNotEmpty())
            db.clearAllTables()
            assertTrue(dao.getInventoryForBranch("WIPE_TEST_BRANCH").first().isEmpty())
        } finally {
            db.close()
        }
    }
}
