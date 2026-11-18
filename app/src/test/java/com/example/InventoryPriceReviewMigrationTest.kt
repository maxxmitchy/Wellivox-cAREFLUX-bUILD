package com.example

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.PharmacyDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class InventoryPriceReviewMigrationTest {

    @Test
    fun migrationAddsPriceReviewFieldsWithSafeDefaultsAndPreservesExistingRows() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "inventory-price-review-${UUID.randomUUID()}.db"
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(79) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE inventory_items (
                            id INTEGER PRIMARY KEY NOT NULL,
                            name TEXT NOT NULL,
                            price REAL NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL("INSERT INTO inventory_items(id, name, price) VALUES (7, 'Paracetamol', 450.0)")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)

        try {
            val db = helper.writableDatabase
            PharmacyDatabase.MIGRATION_79_80.migrate(db)
            PharmacyDatabase.MIGRATION_80_81.migrate(db)
            PharmacyDatabase.MIGRATION_81_82.migrate(db)

            db.query(
                "SELECT name, price, lastPriceVerifiedAt, priceReviewIntervalDays, replenishmentIntent, prescriptionStatus FROM inventory_items WHERE id = 7"
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("Paracetamol", cursor.getString(0))
                assertEquals(450.0, cursor.getDouble(1), 0.0)
                assertEquals(0L, cursor.getLong(2))
                assertEquals(90, cursor.getInt(3))
                assertEquals("AUTO", cursor.getString(4))
                assertEquals("UNCLASSIFIED", cursor.getString(5))
            }
        } finally {
            helper.close()
            context.deleteDatabase(name)
        }
    }
}
