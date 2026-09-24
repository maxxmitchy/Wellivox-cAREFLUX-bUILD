package com.example

import android.content.ContentValues
import android.content.Context
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.PharmacyDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)

class DeviceIndependentInventoryMigrationTest {

    @Test
    fun migration66To67BackfillsStableInventoryAndBatchParentIdentity() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "device_independent_inventory_66_67.db"
        context.deleteDatabase(dbName)

        val callback66 = object : SupportSQLiteOpenHelper.Callback(66) {
            override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE inventory_items (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL," +
                        "globalId TEXT NOT NULL DEFAULT ''," +
                        "branchId TEXT NOT NULL DEFAULT ''" +
                        ")"
                )
                db.execSQL(
                    "CREATE TABLE inventory_batches (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL," +
                        "inventoryItemId INTEGER NOT NULL," +
                        "batchNumber TEXT NOT NULL DEFAULT ''," +
                        "branchId TEXT NOT NULL DEFAULT ''" +
                        ")"
                )
            }

            override fun onUpgrade(
                db: androidx.sqlite.db.SupportSQLiteDatabase,
                oldVersion: Int,
                newVersion: Int
            ) = Unit
        }

        val helper66 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(callback66)
                .build()
        )
        val db66 = helper66.writableDatabase

        val itemValues = ContentValues().apply {
            put("id", 77)
            put("globalId", "")
            put("branchId", "BRANCH_LAGOS_MAIN")
        }
        db66.insert("inventory_items", 0, itemValues)

        val batchValues = ContentValues().apply {
            put("inventoryItemId", 77)
            put("batchNumber", "LOT-MIGRATION-01")
        }
        db66.insert("inventory_batches", 0, batchValues)

        PharmacyDatabase.MIGRATION_66_67.migrate(db66)

        val itemCursor = db66.query(
            "SELECT globalId FROM inventory_items WHERE id = 77"
        )
        assertTrue(itemCursor.moveToFirst())
        assertEquals(
            "LEGACY_INVENTORY_BRANCH_LAGOS_MAIN_77",
            itemCursor.getString(0)
        )
        itemCursor.close()

        val batchCursor = db66.query(
            "SELECT inventoryItemGlobalId FROM inventory_batches WHERE inventoryItemId = 77"
        )
        assertTrue(batchCursor.moveToFirst())
        assertEquals(
            "LEGACY_INVENTORY_BRANCH_LAGOS_MAIN_77",
            batchCursor.getString(0)
        )
        batchCursor.close()

        db66.close()
        helper66.close()
        context.deleteDatabase(dbName)
    }
}
