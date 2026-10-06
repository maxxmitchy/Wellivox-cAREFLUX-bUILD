package com.example

import android.content.ContentValues
import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.InventoryItem
import com.example.data.PharmacyDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class InventoryItemSchemaContractTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun freshRoomSchemaDeclaresCanonicalLookupIndex() {
        val db = Room.inMemoryDatabaseBuilder(context, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        val cursor = db.openHelper.readableDatabase.query(
            "PRAGMA index_list('inventory_items')"
        )

        var found = false
        while (cursor.moveToNext()) {
            if (cursor.getString(cursor.getColumnIndexOrThrow("name")) ==
                "index_inventory_items_branchId_canonicalProductId"
            ) {
                found = true
                break
            }
        }
        cursor.close()

        assertTrue(
            "InventoryItem must declare the branchId + canonicalProductId lookup index",
            found
        )

        runBlocking {
            val item = InventoryItem(
                name = "Amoxicillin 500mg",
                dosage = "500mg",
                stockQuantity = 10,
                minRequiredStock = 2,
                category = "Antibiotic",
                branchId = "BRANCH_A",
                canonicalProductId = "CANONICAL_AMOX_500"
            )
            db.pharmacyDao().insertInventoryItem(item)

            val fetched = db.pharmacyDao()
                .getInventoryItemByCanonicalProductIdAndBranch(
                    canonicalProductId = "CANONICAL_AMOX_500",
                    branchId = "BRANCH_A"
                )

            assertNotNull(fetched)
            assertEquals("Amoxicillin 500mg", fetched?.name)
        }

        db.close()
    }

    @Test
    fun migration71To72PreservesRowsAndCanonicalLookupIndex() {
        val dbName = "inventory_item_71_72_schema_contract.db"
        context.deleteDatabase(dbName)

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(71) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE `inventory_items` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `name` TEXT NOT NULL,
                                `dosage` TEXT NOT NULL,
                                `stockQuantity` INTEGER NOT NULL,
                                `minRequiredStock` INTEGER NOT NULL,
                                `category` TEXT NOT NULL,
                                `price` REAL NOT NULL,
                                `expiryDate` INTEGER NOT NULL,
                                `batchNumber` TEXT NOT NULL,
                                `supplier` TEXT NOT NULL,
                                `unitForm` TEXT NOT NULL,
                                `lastSoldDate` INTEGER NOT NULL,
                                `totalSoldQuantity` INTEGER NOT NULL,
                                `imageUri` TEXT,
                                `brand` TEXT NOT NULL,
                                `salesStrategy` TEXT NOT NULL,
                                `isFastMoving` INTEGER NOT NULL,
                                `globalId` TEXT NOT NULL,
                                `syncStatus` TEXT NOT NULL,
                                `lastUpdated` INTEGER NOT NULL,
                                `lastReconciledAt` INTEGER NOT NULL,
                                `branchId` TEXT NOT NULL,
                                `originatingUserUid` TEXT NOT NULL,
                                `canonicalProductId` TEXT NOT NULL
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "CREATE INDEX `index_inventory_items_branchId_canonicalProductId` " +
                                "ON `inventory_items` (`branchId`, `canonicalProductId`)"
                        )
                    }

                    override fun onUpgrade(
                        db: SupportSQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int
                    ) = Unit
                })
                .build()
        )

        val db71 = helper.writableDatabase
        db71.insert(
            "inventory_items",
            0,
            ContentValues().apply {
                put("id", 91)
                put("name", "Metformin 500mg")
                put("dosage", "500mg")
                put("stockQuantity", 25)
                put("minRequiredStock", 5)
                put("category", "Antidiabetic")
                put("price", 100.0)
                put("expiryDate", 0L)
                put("batchNumber", "BATCH-91")
                put("supplier", "Supplier")
                put("unitForm", "Tablet")
                put("lastSoldDate", 0L)
                put("totalSoldQuantity", 0)
                putNull("imageUri")
                put("brand", "Brand")
                put("salesStrategy", "")
                put("isFastMoving", 0)
                put("globalId", "INV-91")
                put("syncStatus", "SYNCED")
                put("lastUpdated", 1000L)
                put("lastReconciledAt", 0L)
                put("branchId", "BRANCH_A")
                put("originatingUserUid", "USER_A")
                put("canonicalProductId", "CANONICAL_METFORMIN_500")
            }
        )

        PharmacyDatabase.MIGRATION_71_72.migrate(db71)

        val row = db71.query(
            "SELECT name, branchId, canonicalProductId FROM inventory_items WHERE id = 91"
        )
        assertTrue(row.moveToFirst())
        assertEquals("Metformin 500mg", row.getString(0))
        assertEquals("BRANCH_A", row.getString(1))
        assertEquals("CANONICAL_METFORMIN_500", row.getString(2))
        row.close()

        val indexes = db71.query("PRAGMA index_list('inventory_items')")
        var found = false
        while (indexes.moveToNext()) {
            if (indexes.getString(indexes.getColumnIndexOrThrow("name")) ==
                "index_inventory_items_branchId_canonicalProductId"
            ) {
                found = true
                break
            }
        }
        indexes.close()

        assertTrue(
            "71->72 migration must leave the canonical lookup index in place",
            found
        )

        db71.close()
        helper.close()
        context.deleteDatabase(dbName)
    }
}
