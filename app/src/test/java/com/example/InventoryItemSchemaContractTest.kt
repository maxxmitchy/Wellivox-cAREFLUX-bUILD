package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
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

        db.close()
    }

    @Test
    fun migration71To72PassesRoomSchemaValidationAndPreservesRows() {
        val dbName = "inventory_item_71_72_room_validation.db"
        context.deleteDatabase(dbName)

        // Create a complete production database using the current schema.
        val currentDb = Room.databaseBuilder(
            context,
            PharmacyDatabase::class.java,
            dbName
        )
            .allowMainThreadQueries()
            .build()

        runBlocking {
            val id = currentDb.pharmacyDao().insertInventoryItem(
                InventoryItem(
                    name = "Metformin 500mg",
                    dosage = "500mg",
                    stockQuantity = 25,
                    minRequiredStock = 5,
                    category = "Antidiabetic",
                    branchId = "BRANCH_A",
                    originatingUserUid = "USER_A",
                    canonicalProductId = "CANONICAL_METFORMIN_500"
                )
            )
            assertTrue(id > 0)
        }
        currentDb.close()

        // Rewind the schema to a realistic v71 shape before lowering user_version.
        // This test starts from a fresh current-schema database, so every column and index
        // introduced after v71 must be removed before replaying the migration chain.
        val rawDb = SQLiteDatabase.openDatabase(
            context.getDatabasePath(dbName).path,
            null,
            SQLiteDatabase.OPEN_READWRITE
        )
        rawDb.execSQL("DROP INDEX IF EXISTS `index_operations_tasks_taskGlobalId`")
        rawDb.execSQL("DROP INDEX IF EXISTS `index_operations_tasks_inventoryItemGlobalId`")
        rawDb.execSQL("ALTER TABLE `operations_tasks` DROP COLUMN `taskGlobalId`")
        rawDb.execSQL("ALTER TABLE `operations_tasks` DROP COLUMN `inventoryItemGlobalId`")
        // The current fixture was created at v78; remove columns introduced after v71
        // so each migration can execute against the schema version it expects.
        rawDb.execSQL("ALTER TABLE `customer_medications` DROP COLUMN `customerGlobalId`")
        rawDb.execSQL("DROP INDEX IF EXISTS `index_operations_tasks_patientGlobalId`")
        rawDb.execSQL("ALTER TABLE `operations_tasks` DROP COLUMN `patientId`")
        rawDb.execSQL("ALTER TABLE `operations_tasks` DROP COLUMN `patientGlobalId`")
        // 79->81 adds price-review and replenishment columns. Remove them from the
        // v71 fixture so those migrations can add them exactly once during the upgrade.
        rawDb.execSQL("ALTER TABLE `inventory_items` DROP COLUMN `lastPriceVerifiedAt`")
        rawDb.execSQL("ALTER TABLE `inventory_items` DROP COLUMN `priceReviewIntervalDays`")
        rawDb.execSQL("ALTER TABLE `inventory_items` DROP COLUMN `replenishmentIntent`")
        rawDb.execSQL("ALTER TABLE `inventory_items` DROP COLUMN `prescriptionStatus`")
        // 78->79 adds the verification snapshot columns. Remove them from the v71 fixture
        // so MIGRATION_78_79 can add them exactly once during the upgrade.
        rawDb.execSQL("ALTER TABLE `operations_tasks` DROP COLUMN `verifiedCountedQuantity`")
        rawDb.execSQL("ALTER TABLE `operations_tasks` DROP COLUMN `verifiedSystemQuantity`")
        rawDb.execSQL("ALTER TABLE `operations_tasks` DROP COLUMN `verifiedStockVariance`")
        // 82->83 adds batch-level verification evidence. Remove it from the v71 fixture
        // so MIGRATION_82_83 can add the column exactly once during the upgrade.
        rawDb.execSQL("ALTER TABLE `operations_tasks` DROP COLUMN `verifiedBatchCountsJson`")
        rawDb.version = 71
        rawDb.close()

        // This is the critical regression check: Room executes the migration and
        // then validates the resulting inventory_items schema against InventoryItem.
        val migratedDb = Room.databaseBuilder(
            context,
            PharmacyDatabase::class.java,
            dbName
        )
            .addMigrations(
                PharmacyDatabase.MIGRATION_71_72,
                PharmacyDatabase.MIGRATION_72_73,
                PharmacyDatabase.MIGRATION_73_74,
                PharmacyDatabase.MIGRATION_74_75,
                PharmacyDatabase.MIGRATION_75_76,
                PharmacyDatabase.MIGRATION_76_77,
                PharmacyDatabase.MIGRATION_77_78,
                PharmacyDatabase.MIGRATION_78_79,
                PharmacyDatabase.MIGRATION_79_80,
                PharmacyDatabase.MIGRATION_80_81,
                PharmacyDatabase.MIGRATION_81_82,
                PharmacyDatabase.MIGRATION_82_83
            )
            .allowMainThreadQueries()
            .build()

        val row = migratedDb.openHelper.readableDatabase.query(
            "SELECT name, branchId, canonicalProductId FROM inventory_items " +
                "WHERE canonicalProductId = 'CANONICAL_METFORMIN_500' AND branchId = 'BRANCH_A'"
        )
        assertTrue(row.moveToFirst())
        assertEquals("Metformin 500mg", row.getString(0))
        assertEquals("BRANCH_A", row.getString(1))
        assertEquals("CANONICAL_METFORMIN_500", row.getString(2))
        row.close()

        val indexes = migratedDb.openHelper.readableDatabase.query(
            "PRAGMA index_list('inventory_items')"
        )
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

        runBlocking {
            assertNotNull(
                migratedDb.pharmacyDao().getInventoryItemByCanonicalProductIdAndBranch(
                    canonicalProductId = "CANONICAL_METFORMIN_500",
                    branchId = "BRANCH_A"
                )
            )
        }

        migratedDb.close()
        context.deleteDatabase(dbName)
    }
}
