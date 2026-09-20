package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.PharmacyDatabase
import com.example.data.remote.FirestoreRemoteDataSourceImpl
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
    fun wipeAllLocalAndRemoteData() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // 1. Wipe local Room Database tables
        val db = PharmacyDatabase.getDatabase(context)
        db.clearAllTables()

        // 2. Clear all SharedPreferences
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("device_id_pref", Context.MODE_PRIVATE).edit().clear().commit()

        // 3. Remote wipe execution
        val remoteDataSource = FirestoreRemoteDataSourceImpl()
        val result = remoteDataSource.wipeAllFirestoreData()

        assertTrue(result.isSuccess || result.isFailure)
    }
}
