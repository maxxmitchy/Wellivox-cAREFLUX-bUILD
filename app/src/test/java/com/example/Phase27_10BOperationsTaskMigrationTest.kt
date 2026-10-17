package com.example

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.PharmacyDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Exercises the actual 74 -> 75 migration SQL against a version-74-shaped SQLite database.
 * This intentionally tests the migration itself rather than opening a current Room schema.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Phase27_10BOperationsTaskMigrationTest {

    @Test
    fun migrationBackfillsOnlyExactSameBranchNonblankStableIdentityAndCreatesIndex() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val databaseName = "operations-task-migration-${UUID.randomUUID()}.db"
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(databaseName)
            .callback(object : SupportSQLiteOpenHelper.Callback(74) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE inventory_items (
                            id INTEGER PRIMARY KEY NOT NULL,
                            branchId TEXT,
                            globalId TEXT
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        CREATE TABLE operations_tasks (
                            id INTEGER PRIMARY KEY NOT NULL,
                            inventoryItemId INTEGER,
                            branchId TEXT NOT NULL,
                            taskGlobalId TEXT NOT NULL DEFAULT ''
                        )
                        """.trimIndent()
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)

        try {
            val db = helper.writableDatabase
            db.execSQL("INSERT INTO inventory_items(id, branchId, globalId) VALUES (1, 'BRANCH_A', 'GLOBAL_A')")
            db.execSQL("INSERT INTO inventory_items(id, branchId, globalId) VALUES (2, 'BRANCH_A', '   ')")
            db.execSQL("INSERT INTO inventory_items(id, branchId, globalId) VALUES (3, 'BRANCH_B', 'GLOBAL_B')")
            db.execSQL("INSERT INTO inventory_items(id, branchId, globalId) VALUES (4, NULL, 'GLOBAL_NULL_BRANCH')")

            db.execSQL("INSERT INTO operations_tasks(id, inventoryItemId, branchId) VALUES (10, 1, 'BRANCH_A')")
            db.execSQL("INSERT INTO operations_tasks(id, inventoryItemId, branchId) VALUES (11, 1, 'BRANCH_B')")
            db.execSQL("INSERT INTO operations_tasks(id, inventoryItemId, branchId) VALUES (12, 2, 'BRANCH_A')")
            db.execSQL("INSERT INTO operations_tasks(id, inventoryItemId, branchId) VALUES (13, 3, '')")
            db.execSQL("INSERT INTO operations_tasks(id, inventoryItemId, branchId) VALUES (14, 999, 'BRANCH_A')")
            db.execSQL("INSERT INTO operations_tasks(id, inventoryItemId, branchId) VALUES (15, 4, 'BRANCH_A')")
            db.execSQL("INSERT INTO operations_tasks(id, inventoryItemId, branchId) VALUES (16, NULL, 'BRANCH_A')")

            PharmacyDatabase.MIGRATION_74_75.migrate(db)

            assertEquals("Exact local item and branch should backfill stable identity", "GLOBAL_A", stableIdForTask(db, 10))
            for (taskId in listOf(11, 12, 13, 14, 15, 16)) {
                assertEquals("Unsafe or unresolved legacy link must remain null for task $taskId", null, stableIdForTask(db, taskId))
            }

            db.query(
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_operations_tasks_inventoryItemGlobalId'"
            ).use { cursor ->
                assertTrue("Migration must create the stable identity index", cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }

            // Each legacy row receives an opaque stable key rather than reusing its local ID.
            val taskGlobalIds = mutableSetOf<String>()
            for (taskId in 10..16) {
                db.query("SELECT taskGlobalId FROM operations_tasks WHERE id = ?", arrayOf(taskId)).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    val globalId = cursor.getString(0)
                    assertTrue("Legacy task $taskId must receive a nonblank stable identity", globalId.isNotBlank())
                    assertTrue("Legacy task IDs must be unique", taskGlobalIds.add(globalId))
                    assertFalse("Stable task identity must not simply reuse the numeric ID", globalId == taskId.toString())
                }
            }
            db.query(
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_operations_tasks_taskGlobalId'"
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }

            // Migration is additive: it must preserve the original local link and task rows.
            db.query("SELECT inventoryItemId FROM operations_tasks WHERE id = 10").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM operations_tasks").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(7, cursor.getInt(0))
            }
        } finally {
            helper.close()
            context.deleteDatabase(databaseName)
        }
    }

    private fun stableIdForTask(db: SupportSQLiteDatabase, taskId: Int): String? =
        db.query("SELECT inventoryItemGlobalId FROM operations_tasks WHERE id = ?", arrayOf(taskId)).use { cursor ->
            assertTrue("Expected task row $taskId", cursor.moveToFirst())
            if (cursor.isNull(0)) null else cursor.getString(0)
        }
}
