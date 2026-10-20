package com.example

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.PharmacyDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RealRoomMigrationTest {

    @Test
    fun testRealMigration30To31ExecutesOnSQLiteDatabase() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_30_31.db"
        context.deleteDatabase(dbName)

        // 1. Create Version 30 SQLite database
        val callback30 = object : SupportSQLiteOpenHelper.Callback(30) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `medication_sales` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `productName` TEXT NOT NULL,
                        `brand` TEXT NOT NULL DEFAULT '',
                        `genericName` TEXT NOT NULL DEFAULT '',
                        `category` TEXT NOT NULL DEFAULT '',
                        `quantitySold` INTEGER NOT NULL,
                        `dateSold` INTEGER NOT NULL DEFAULT 0,
                        `pharmacyNode` TEXT NOT NULL DEFAULT '',
                        `patientAge` INTEGER NOT NULL DEFAULT 30,
                        `patientGender` TEXT NOT NULL DEFAULT 'Male',
                        `patientState` TEXT NOT NULL DEFAULT 'Lagos',
                        `patientLga` TEXT NOT NULL DEFAULT 'Ikeja',
                        `patientCity` TEXT NOT NULL DEFAULT 'Ikeja',
                        `salePrice` REAL NOT NULL DEFAULT 0.0,
                        `batchNumber` TEXT NOT NULL DEFAULT ''
                    )
                """.trimIndent())
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }

        val config30 = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callback30)
            .build()

        val helper30 = FrameworkSQLiteOpenHelperFactory().create(config30)
        val db30 = helper30.writableDatabase

        // 2. Insert realistic medication_sales row in Version 30 schema
        val cv = ContentValues().apply {
            put("productName", "Amoxicillin 500mg Capsule")
            put("brand", "Amoxil")
            put("genericName", "Amoxicillin")
            put("category", "Antibiotic")
            put("quantitySold", 10)
            put("dateSold", 1724071200000L)
            put("pharmacyNode", "MAIN_COUNTER")
            put("salePrice", 1500.0)
            put("batchNumber", "BATCH2026A")
        }
        val insertedRowId = db30.insert("medication_sales", SQLiteDatabase.CONFLICT_NONE, cv)
        assertTrue("Row must be inserted into v30 database", insertedRowId > 0)

        // 3. Close v30 database
        db30.close()
        helper30.close()

        // 4. Reopen and execute MIGRATION_30_31 against the database
        val callbackMigrate = object : SupportSQLiteOpenHelper.Callback(31) {
            override fun onCreate(db: SupportSQLiteDatabase) {}
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                if (oldVersion == 30 && newVersion == 31) {
                    PharmacyDatabase.MIGRATION_30_31.migrate(db)
                }
            }
        }

        val configMigrate = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callbackMigrate)
            .build()

        val helperMigrate = FrameworkSQLiteOpenHelperFactory().create(configMigrate)
        val db31 = helperMigrate.writableDatabase

        // 5. Verify schema and data persistence in Version 31
        val cursor = db31.query("SELECT * FROM medication_sales WHERE id = ?", arrayOf(insertedRowId))
        assertTrue("Inserted row must exist after migration", cursor.moveToFirst())

        val nameCol = cursor.getColumnIndex("productName")
        val priceCol = cursor.getColumnIndex("salePrice")
        val qtyCol = cursor.getColumnIndex("quantitySold")
        val clientTxIdCol = cursor.getColumnIndex("clientTransactionId")
        val branchIdCol = cursor.getColumnIndex("branchId")

        assertTrue("clientTransactionId column must exist", clientTxIdCol >= 0)
        assertTrue("branchId column must exist", branchIdCol >= 0)

        assertEquals("Amoxicillin 500mg Capsule", cursor.getString(nameCol))
        assertEquals(1500.0, cursor.getDouble(priceCol), 0.001)
        assertEquals(10, cursor.getInt(qtyCol))
        assertEquals("", cursor.getString(clientTxIdCol)) // Default value
        assertEquals("", cursor.getString(branchIdCol))       // Default value

        cursor.close()
        db31.close()
        helperMigrate.close()

        // 6. Verify Room 31 Schema and DAO compatibility
        val roomDb = Room.inMemoryDatabaseBuilder(context, PharmacyDatabase::class.java).build()
        runBlocking {
            roomDb.pharmacyDao().insertMedicationSale(
                com.example.data.MedicationSale(
                    productName = "Amoxicillin 500mg Capsule",
                    quantitySold = 10,
                    salePrice = 1500.0,
                    clientTransactionId = "TX_123",
                    branchId = "BR_01"
                )
            )
            val sales = roomDb.pharmacyDao().getAllMedicationSales().first()
            assertNotNull("Sales list must not be null", sales)
            assertTrue("Room DAO must find the inserted sale record", sales.isNotEmpty())
            val sale = sales.first()
            assertEquals("Amoxicillin 500mg Capsule", sale.productName)
            assertEquals("TX_123", sale.clientTransactionId)
            assertEquals("BR_01", sale.branchId)
        }
        roomDb.close()
    }

    @Test
    fun testRealMigrationChain29To30To31Executes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_chain.db"
        context.deleteDatabase(dbName)

        val callback29 = object : SupportSQLiteOpenHelper.Callback(29) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `medication_sales` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `productName` TEXT NOT NULL,
                        `quantitySold` INTEGER NOT NULL,
                        `salePrice` REAL NOT NULL DEFAULT 0.0
                    )
                """.trimIndent())
            }
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }

        val config29 = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callback29)
            .build()

        val helper29 = FrameworkSQLiteOpenHelperFactory().create(config29)
        val db29 = helper29.writableDatabase

        val cv = ContentValues().apply {
            put("productName", "Paracetamol Extra")
            put("quantitySold", 2)
            put("salePrice", 300.0)
        }
        val rowId = db29.insert("medication_sales", SQLiteDatabase.CONFLICT_NONE, cv)
        assertTrue(rowId > 0)
        db29.close()
        helper29.close()

        // Run MIGRATION_29_30 and MIGRATION_30_31 in chain
        val callbackChain = object : SupportSQLiteOpenHelper.Callback(31) {
            override fun onCreate(db: SupportSQLiteDatabase) {}
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                if (oldVersion < 30) {
                    PharmacyDatabase.MIGRATION_29_30.migrate(db)
                }
                if (oldVersion < 31) {
                    PharmacyDatabase.MIGRATION_30_31.migrate(db)
                }
            }
        }

        val configChain = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callbackChain)
            .build()

        val helperChain = FrameworkSQLiteOpenHelperFactory().create(configChain)
        val dbChain = helperChain.writableDatabase

        // Verify ledger table created by 29->30
        val ledgerCursor = dbChain.query("SELECT name FROM sqlite_master WHERE type='table' AND name='inventory_ledger_entries'")
        assertTrue("inventory_ledger_entries table must exist after 29->30 migration", ledgerCursor.moveToFirst())
        ledgerCursor.close()

        // Verify medication_sales columns added by 30->31
        val saleCursor = dbChain.query("SELECT * FROM medication_sales WHERE id = ?", arrayOf(rowId))
        assertTrue(saleCursor.moveToFirst())
        assertTrue("clientTransactionId exists", saleCursor.getColumnIndex("clientTransactionId") >= 0)
        assertTrue("branchId exists", saleCursor.getColumnIndex("branchId") >= 0)
        saleCursor.close()

        dbChain.close()
        helperChain.close()
    }

    @Test
    fun testRealMigration32To33ExecutesOnSQLiteDatabase() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_32_33.db"
        context.deleteDatabase(dbName)

        val callback32 = object : SupportSQLiteOpenHelper.Callback(32) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `operations_tasks` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `urgency` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `isCompleted` INTEGER NOT NULL DEFAULT 0,
                        `createdAt` INTEGER NOT NULL DEFAULT 0,
                        `verifiedBy` TEXT,
                        `verificationNotes` TEXT,
                        `verificationChannel` TEXT,
                        `verificationCustomerName` TEXT,
                        `verifiedAt` INTEGER,
                        `isApproved` INTEGER NOT NULL DEFAULT 0,
                        `approvedBy` TEXT,
                        `approvedAt` INTEGER,
                        `approvalNotes` TEXT,
                        `assignedToName` TEXT,
                        `assignedToUid` TEXT
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `receipts` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `timestamp` INTEGER NOT NULL DEFAULT 0,
                        `customerName` TEXT NOT NULL,
                        `totalAmount` REAL NOT NULL DEFAULT 0.0,
                        `imageFileName` TEXT NOT NULL,
                        `isInvoice` INTEGER NOT NULL DEFAULT 0,
                        `paymentStatus` TEXT NOT NULL DEFAULT 'Paid',
                        `orderId` TEXT NOT NULL DEFAULT ''
                    )
                """.trimIndent())
            }
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }

        val config32 = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callback32)
            .build()

        val helper32 = FrameworkSQLiteOpenHelperFactory().create(config32)
        val db32 = helper32.writableDatabase

        val cvTask = ContentValues().apply {
            put("title", "Stock Audit Task")
            put("description", "Audit shelf 3")
            put("urgency", "High")
            put("category", "Manual")
        }
        val taskId = db32.insert("operations_tasks", SQLiteDatabase.CONFLICT_NONE, cvTask)
        assertTrue(taskId > 0)

        val cvReceipt = ContentValues().apply {
            put("customerName", "John Doe")
            put("totalAmount", 2500.0)
            put("imageFileName", "receipt_001.jpg")
        }
        val receiptId = db32.insert("receipts", SQLiteDatabase.CONFLICT_NONE, cvReceipt)
        assertTrue(receiptId > 0)

        db32.close()
        helper32.close()

        // Execute MIGRATION_32_33
        val callbackMigrate = object : SupportSQLiteOpenHelper.Callback(33) {
            override fun onCreate(db: SupportSQLiteDatabase) {}
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                if (oldVersion == 32 && newVersion == 33) {
                    PharmacyDatabase.MIGRATION_32_33.migrate(db)
                }
            }
        }

        val configMigrate = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callbackMigrate)
            .build()

        val helperMigrate = FrameworkSQLiteOpenHelperFactory().create(configMigrate)
        val db33 = helperMigrate.writableDatabase

        val taskCursor = db33.query("SELECT * FROM operations_tasks WHERE id = ?", arrayOf(taskId))
        assertTrue(taskCursor.moveToFirst())
        assertTrue("branchId column must exist on operations_tasks", taskCursor.getColumnIndex("branchId") >= 0)
        assertTrue("originatingUserUid column must exist on operations_tasks", taskCursor.getColumnIndex("originatingUserUid") >= 0)
        taskCursor.close()

        val receiptCursor = db33.query("SELECT * FROM receipts WHERE id = ?", arrayOf(receiptId))
        assertTrue(receiptCursor.moveToFirst())
        assertTrue("branchId column must exist on receipts", receiptCursor.getColumnIndex("branchId") >= 0)
        assertTrue("originatingUserUid column must exist on receipts", receiptCursor.getColumnIndex("originatingUserUid") >= 0)
        receiptCursor.close()

        db33.close()
        helperMigrate.close()
    }

    @Test
    fun testRealMigration35To36ExecutesOnSQLiteDatabase() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_35_36.db"
        context.deleteDatabase(dbName)

        val callback35 = object : SupportSQLiteOpenHelper.Callback(35) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `inventory_batches` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `inventoryItemId` INTEGER NOT NULL,
                        `batchNumber` TEXT NOT NULL,
                        `stockQuantity` INTEGER NOT NULL,
                        `expiryDate` INTEGER NOT NULL,
                        `dateReceived` INTEGER NOT NULL DEFAULT 0,
                        `supplier` TEXT NOT NULL DEFAULT '',
                        `price` REAL NOT NULL DEFAULT 0.0
                    )
                """.trimIndent())
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }

        val config35 = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callback35)
            .build()

        val helper35 = FrameworkSQLiteOpenHelperFactory().create(config35)
        val db35 = helper35.writableDatabase

        val cvBatch = ContentValues().apply {
            put("inventoryItemId", 42)
            put("batchNumber", "LOT-TEST-35")
            put("stockQuantity", 50)
            put("expiryDate", 1800000000000L)
            put("dateReceived", 1700000000000L)
            put("supplier", "Emzor Pharma")
            put("price", 1250.0)
        }
        val batchId = db35.insert("inventory_batches", SQLiteDatabase.CONFLICT_NONE, cvBatch)
        assertTrue(batchId > 0)

        db35.close()
        helper35.close()

        // Execute MIGRATION_35_36
        val callbackMigrate = object : SupportSQLiteOpenHelper.Callback(36) {
            override fun onCreate(db: SupportSQLiteDatabase) {}
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                if (oldVersion == 35 && newVersion == 36) {
                    PharmacyDatabase.MIGRATION_35_36.migrate(db)
                }
            }
        }

        val configMigrate = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callbackMigrate)
            .build()

        val helperMigrate = FrameworkSQLiteOpenHelperFactory().create(configMigrate)
        val db36 = helperMigrate.writableDatabase

        val cursor = db36.query("SELECT * FROM inventory_batches WHERE id = ?", arrayOf(batchId))
        assertTrue(cursor.moveToFirst())
        val costPriceIdx = cursor.getColumnIndex("costPrice")
        val receivedAtIdx = cursor.getColumnIndex("receivedAt")
        val statusIdx = cursor.getColumnIndex("status")
        assertTrue("costPrice column must exist", costPriceIdx >= 0)
        assertTrue("receivedAt column must exist", receivedAtIdx >= 0)
        assertTrue("status column must exist", statusIdx >= 0)

        assertEquals(1250.0, cursor.getDouble(costPriceIdx), 0.001)
        assertEquals(1700000000000L, cursor.getLong(receivedAtIdx))
        assertEquals("ACTIVE", cursor.getString(statusIdx))

        cursor.close()
        db36.close()
        helperMigrate.close()
    }

    @Test
    fun testRealMigration36To37ExecutesOnSQLiteDatabase() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_36_37.db"
        context.deleteDatabase(dbName)

        val callback36 = object : SupportSQLiteOpenHelper.Callback(36) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `inventory_items` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `dosage` TEXT NOT NULL DEFAULT '',
                        `stockQuantity` INTEGER NOT NULL DEFAULT 0,
                        `minRequiredStock` INTEGER NOT NULL DEFAULT 0,
                        `category` TEXT NOT NULL DEFAULT '',
                        `price` REAL NOT NULL DEFAULT 0.0,
                        `expiryDate` INTEGER NOT NULL DEFAULT 0,
                        `batchNumber` TEXT NOT NULL DEFAULT '',
                        `supplier` TEXT NOT NULL DEFAULT '',
                        `unitForm` TEXT NOT NULL DEFAULT '',
                        `lastUpdated` INTEGER NOT NULL DEFAULT 0,
                        `branchId` TEXT NOT NULL DEFAULT '',
                        `originatingUserUid` TEXT NOT NULL DEFAULT ''
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `inventory_batches` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `inventoryItemId` INTEGER NOT NULL,
                        `batchNumber` TEXT NOT NULL,
                        `stockQuantity` INTEGER NOT NULL,
                        `expiryDate` INTEGER NOT NULL,
                        `dateReceived` INTEGER NOT NULL DEFAULT 0,
                        `supplier` TEXT NOT NULL DEFAULT '',
                        `price` REAL NOT NULL DEFAULT 0.0,
                        `costPrice` REAL NOT NULL DEFAULT 0.0,
                        `receivedAt` INTEGER NOT NULL DEFAULT 0,
                        `status` TEXT NOT NULL DEFAULT 'ACTIVE'
                    )
                """.trimIndent())
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }

        val config36 = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callback36)
            .build()

        val helper36 = FrameworkSQLiteOpenHelperFactory().create(config36)
        val db36 = helper36.writableDatabase

        val cvItem = ContentValues().apply {
            put("id", 55)
            put("name", "Amoxicillin 500mg")
            put("branchId", "BRANCH_LAGOS_MAIN")
            put("originatingUserUid", "PHARM_01")
        }
        db36.insert("inventory_items", SQLiteDatabase.CONFLICT_NONE, cvItem)

        val cvBatch = ContentValues().apply {
            put("inventoryItemId", 55)
            put("batchNumber", "LOT-TEST-36")
            put("stockQuantity", 100)
            put("expiryDate", 1850000000000L)
            put("dateReceived", 1750000000000L)
            put("supplier", "Fidson Healthcare")
            put("price", 2500.0)
            put("costPrice", 2000.0)
            put("receivedAt", 1750000000000L)
            put("status", "ACTIVE")
        }
        val batchId = db36.insert("inventory_batches", SQLiteDatabase.CONFLICT_NONE, cvBatch)
        assertTrue(batchId > 0)

        db36.close()
        helper36.close()

        // Execute MIGRATION_36_37
        val callbackMigrate = object : SupportSQLiteOpenHelper.Callback(37) {
            override fun onCreate(db: SupportSQLiteDatabase) {}
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                if (oldVersion == 36 && newVersion == 37) {
                    PharmacyDatabase.MIGRATION_36_37.migrate(db)
                }
            }
        }

        val configMigrate = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callbackMigrate)
            .build()

        val helperMigrate = FrameworkSQLiteOpenHelperFactory().create(configMigrate)
        val db37 = helperMigrate.writableDatabase

        val cursor = db37.query("SELECT * FROM inventory_batches WHERE id = ?", arrayOf(batchId))
        assertTrue(cursor.moveToFirst())
        val branchIdIdx = cursor.getColumnIndex("branchId")
        val versionIdx = cursor.getColumnIndex("version")
        val updatedAtIdx = cursor.getColumnIndex("updatedAt")
        val originatingUserUidIdx = cursor.getColumnIndex("originatingUserUid")
        val globalIdIdx = cursor.getColumnIndex("globalId")

        assertTrue("branchId column must exist", branchIdIdx >= 0)
        assertTrue("version column must exist", versionIdx >= 0)
        assertTrue("updatedAt column must exist", updatedAtIdx >= 0)
        assertTrue("originatingUserUid column must exist", originatingUserUidIdx >= 0)
        assertTrue("globalId column must exist", globalIdIdx >= 0)

        val migratedBranchId = cursor.getString(branchIdIdx)
        val migratedVersion = cursor.getLong(versionIdx)
        val migratedUpdatedAt = cursor.getLong(updatedAtIdx)
        val migratedUserUid = cursor.getString(originatingUserUidIdx)
        val migratedGlobalId = cursor.getString(globalIdIdx)

        assertEquals("BRANCH_LAGOS_MAIN", migratedBranchId)
        assertEquals(1L, migratedVersion)
        assertTrue("updatedAt must be populated", migratedUpdatedAt > 0L)
        assertEquals("SYSTEM_MIGRATION", migratedUserUid)
        assertEquals("BATCH_MIGRATED_$batchId", migratedGlobalId)

        cursor.close()
        db37.close()
        helperMigrate.close()
    }

    @Test
    fun testRealMigration36To37FailsOnUnownedLegacyBatches() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_36_37_fail.db"
        context.deleteDatabase(dbName)

        val callback36 = object : SupportSQLiteOpenHelper.Callback(36) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `inventory_items` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `branchId` TEXT NOT NULL DEFAULT ''
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `inventory_batches` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `inventoryItemId` INTEGER NOT NULL,
                        `batchNumber` TEXT NOT NULL,
                        `stockQuantity` INTEGER NOT NULL,
                        `expiryDate` INTEGER NOT NULL
                    )
                """.trimIndent())
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }

        val config36 = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callback36)
            .build()

        val helper36 = FrameworkSQLiteOpenHelperFactory().create(config36)
        val db36 = helper36.writableDatabase

        // Insert an unowned batch (item 999 does not exist in inventory_items)
        val cvOrphanBatch = ContentValues().apply {
            put("inventoryItemId", 999)
            put("batchNumber", "LOT-ORPHAN")
            put("stockQuantity", 50)
            put("expiryDate", 1850000000000L)
        }
        db36.insert("inventory_batches", SQLiteDatabase.CONFLICT_NONE, cvOrphanBatch)

        db36.close()
        helper36.close()

        var migrationFailed = false
        try {
            val callbackMigrate = object : SupportSQLiteOpenHelper.Callback(37) {
                override fun onCreate(db: SupportSQLiteDatabase) {}
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                    if (oldVersion == 36 && newVersion == 37) {
                        PharmacyDatabase.MIGRATION_36_37.migrate(db)
                    }
                }
            }

            val configMigrate = SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(callbackMigrate)
                .build()

            val helperMigrate = FrameworkSQLiteOpenHelperFactory().create(configMigrate)
            val db37 = helperMigrate.writableDatabase
            db37.close()
            helperMigrate.close()
        } catch (e: Exception) {
            migrationFailed = true
            assertTrue(
                "Exception should indicate tenancy invariant failure without fabricated tenancy",
                e.cause?.message?.contains("tenancy cannot be established", ignoreCase = true) == true ||
                e.message?.contains("tenancy cannot be established", ignoreCase = true) == true
            )
        }

        assertTrue("Migration must fail loudly on unowned legacy batches", migrationFailed)
    }

    @Test
    fun testMigration38_39_createsPaymentTransactionsTableAndUniqueIndex() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_38_39.db"
        context.deleteDatabase(dbName)

        val callback38 = object : SupportSQLiteOpenHelper.Callback(38) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `sale_transactions` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `clientTransactionId` TEXT NOT NULL,
                        `branchId` TEXT NOT NULL,
                        `grandTotal` REAL NOT NULL DEFAULT 0.0,
                        `paymentStatus` TEXT NOT NULL DEFAULT 'Paid'
                    )
                """.trimIndent())
            }
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }

        val config38 = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callback38)
            .build()

        val helper38 = FrameworkSQLiteOpenHelperFactory().create(config38)
        val db38 = helper38.writableDatabase
        db38.close()
        helper38.close()

        // Apply MIGRATION_38_39
        val callbackMigrate = object : SupportSQLiteOpenHelper.Callback(39) {
            override fun onCreate(db: SupportSQLiteDatabase) {}
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                if (oldVersion == 38 && newVersion == 39) {
                    PharmacyDatabase.MIGRATION_38_39.migrate(db)
                }
            }
        }

        val configMigrate = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callbackMigrate)
            .build()

        val helperMigrate = FrameworkSQLiteOpenHelperFactory().create(configMigrate)
        val db39 = helperMigrate.writableDatabase

        // Verify table existence and columns
        val cursor = db39.query("SELECT * FROM payment_transactions LIMIT 0")
        assertNotNull(cursor)
        val cols = cursor.columnNames.toSet()
        assertTrue(cols.contains("id"))
        assertTrue(cols.contains("paymentGlobalId"))
        assertTrue(cols.contains("clientTransactionId"))
        assertTrue(cols.contains("branchId"))
        assertTrue(cols.contains("customerId"))
        assertTrue(cols.contains("customerNameSnapshot"))
        assertTrue(cols.contains("amount"))
        assertTrue(cols.contains("paymentMethod"))
        assertTrue(cols.contains("transactionType"))
        assertTrue(cols.contains("timestamp"))
        assertTrue(cols.contains("notes"))
        assertTrue(cols.contains("originatingUserUid"))
        assertTrue(cols.contains("version"))
        cursor.close()

        // Insert a record
        val cv = ContentValues().apply {
            put("paymentGlobalId", "PAY_GLOBAL_001")
            put("clientTransactionId", "TX_001")
            put("branchId", "LAG-001")
            put("customerId", 42)
            put("customerNameSnapshot", "Test Customer")
            put("amount", 1500.0)
            put("paymentMethod", "Cash")
            put("transactionType", "PAYMENT")
            put("timestamp", 1700000000000L)
            put("notes", "Initial Payment")
            put("originatingUserUid", "USER_TEST")
            put("version", 1L)
        }
        val insertedId = db39.insert("payment_transactions", SQLiteDatabase.CONFLICT_FAIL, cv)
        assertTrue(insertedId > 0)

        // Verify unique constraint on paymentGlobalId
        var duplicateFailed = false
        try {
            db39.insert("payment_transactions", SQLiteDatabase.CONFLICT_FAIL, cv)
        } catch (e: Exception) {
            duplicateFailed = true
        }
        assertTrue("Inserting duplicate paymentGlobalId must fail unique constraint", duplicateFailed)

        db39.close()
        helperMigrate.close()
    }

    @Test
    fun testRealMigration43To44ExecutesOnSQLiteDatabase() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_43_44.db"
        context.deleteDatabase(dbName)

        val callback43 = object : SupportSQLiteOpenHelper.Callback(43) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `customers` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `globalId` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `phoneNumber` TEXT NOT NULL,
                        `email` TEXT NOT NULL DEFAULT '',
                        `allergies` TEXT NOT NULL DEFAULT '',
                        `notes` TEXT NOT NULL DEFAULT '',
                        `loyaltyPoints` INTEGER NOT NULL DEFAULT 0,
                        `refillStreak` INTEGER NOT NULL DEFAULT 0,
                        `dateAdded` INTEGER NOT NULL DEFAULT 0,
                        `updatedAt` INTEGER NOT NULL DEFAULT 0,
                        `lastInteractionAt` INTEGER NOT NULL DEFAULT 0,
                        `age` INTEGER NOT NULL DEFAULT 30,
                        `gender` TEXT NOT NULL DEFAULT 'Male',
                        `state` TEXT NOT NULL DEFAULT 'Lagos',
                        `lga` TEXT NOT NULL DEFAULT 'Ikeja',
                        `city` TEXT NOT NULL DEFAULT 'Ikeja',
                        `consentPrescriptionTracking` INTEGER NOT NULL DEFAULT 1,
                        `consentSmsRefills` INTEGER NOT NULL DEFAULT 0,
                        `consentCloudSync` INTEGER NOT NULL DEFAULT 0,
                        `consentLastUpdated` INTEGER NOT NULL DEFAULT 0,
                        `consentChannel` TEXT NOT NULL DEFAULT 'Verbal Consent',
                        `branchId` TEXT NOT NULL DEFAULT '',
                        `originatingUserUid` TEXT NOT NULL DEFAULT ''
                    )
                """.trimIndent())

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `customer_branches` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `customerId` INTEGER NOT NULL,
                        `branchId` TEXT NOT NULL,
                        `firstSeenAt` INTEGER NOT NULL DEFAULT 0,
                        `lastInteractionAt` INTEGER NOT NULL DEFAULT 0
                    )
                """.trimIndent())

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `customer_medications` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `customerId` INTEGER NOT NULL,
                        `inventoryItemId` INTEGER NOT NULL DEFAULT 0,
                        `medicationName` TEXT NOT NULL,
                        `dosage` TEXT NOT NULL DEFAULT '',
                        `frequency` TEXT NOT NULL DEFAULT '',
                        `prescribingDoctor` TEXT NOT NULL DEFAULT '',
                        `dateAdded` INTEGER NOT NULL DEFAULT 0,
                        `branchId` TEXT NOT NULL DEFAULT '',
                        `originatingUserUid` TEXT NOT NULL DEFAULT ''
                    )
                """.trimIndent())

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `clinical_interventions` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `customerId` INTEGER NOT NULL,
                        `pharmacistName` TEXT NOT NULL,
                        `dateAdded` INTEGER NOT NULL DEFAULT 0,
                        `presentation` TEXT NOT NULL DEFAULT '',
                        `recommendation` TEXT NOT NULL DEFAULT '',
                        `branchId` TEXT NOT NULL DEFAULT '',
                        `originatingUserUid` TEXT NOT NULL DEFAULT ''
                    )
                """.trimIndent())

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `customer_alerts` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `customerId` INTEGER NOT NULL,
                        `customerName` TEXT NOT NULL,
                        `phoneNumber` TEXT NOT NULL,
                        `alertType` TEXT NOT NULL,
                        `productName` TEXT NOT NULL DEFAULT '',
                        `dueDate` TEXT NOT NULL DEFAULT '',
                        `status` TEXT NOT NULL DEFAULT 'PENDING',
                        `timestamp` INTEGER NOT NULL DEFAULT 0
                    )
                """.trimIndent())
            }
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }

        val config43 = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callback43)
            .build()

        val helper43 = FrameworkSQLiteOpenHelperFactory().create(config43)
        val db43 = helper43.writableDatabase
        db43.close()
        helper43.close()

        // Apply MIGRATION_43_44
        val callbackMigrate = object : SupportSQLiteOpenHelper.Callback(44) {
            override fun onCreate(db: SupportSQLiteDatabase) {}
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                if (oldVersion == 43 && newVersion == 44) {
                    PharmacyDatabase.MIGRATION_43_44.migrate(db)
                }
            }
        }

        val configMigrate = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callbackMigrate)
            .build()

        val helperMigrate = FrameworkSQLiteOpenHelperFactory().create(configMigrate)
        val db44 = helperMigrate.writableDatabase

        // Verify customers columns
        val custCursor = db44.query("SELECT * FROM customers LIMIT 0")
        val custCols = custCursor.columnNames.toSet()
        assertTrue(custCols.contains("clientTransactionId"))
        assertTrue(custCols.contains("version"))
        custCursor.close()

        // Verify customer_branches columns
        val cbCursor = db44.query("SELECT * FROM customer_branches LIMIT 0")
        val cbCols = cbCursor.columnNames.toSet()
        assertTrue(cbCols.contains("globalId"))
        assertTrue(cbCols.contains("clientTransactionId"))
        assertTrue(cbCols.contains("originatingUserUid"))
        assertTrue(cbCols.contains("version"))
        cbCursor.close()

        // Verify customer_medications columns
        val cmCursor = db44.query("SELECT * FROM customer_medications LIMIT 0")
        val cmCols = cmCursor.columnNames.toSet()
        assertTrue(cmCols.contains("globalId"))
        assertTrue(cmCols.contains("clientTransactionId"))
        assertTrue(cmCols.contains("version"))
        cmCursor.close()

        // Verify clinical_interventions columns
        val ciCursor = db44.query("SELECT * FROM clinical_interventions LIMIT 0")
        val ciCols = ciCursor.columnNames.toSet()
        assertTrue(ciCols.contains("globalId"))
        assertTrue(ciCols.contains("clientTransactionId"))
        assertTrue(ciCols.contains("interventionType"))
        assertTrue(ciCols.contains("actionTaken"))
        assertTrue(ciCols.contains("outcome"))
        assertTrue(ciCols.contains("version"))
        ciCursor.close()

        // Verify customer_alerts columns
        val caCursor = db44.query("SELECT * FROM customer_alerts LIMIT 0")
        val caCols = caCursor.columnNames.toSet()
        assertTrue(caCols.contains("globalId"))
        assertTrue(caCols.contains("clientTransactionId"))
        assertTrue(caCols.contains("branchId"))
        assertTrue(caCols.contains("originatingUserUid"))
        assertTrue(caCols.contains("version"))
        caCursor.close()

        db44.close()
        helperMigrate.close()
    }

    @Test
    fun testRealMigration45To46ExecutesOnSQLiteDatabase() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_45_46.db"
        context.deleteDatabase(dbName)

        val callback45 = object : SupportSQLiteOpenHelper.Callback(45) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `app_notifications` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `globalId` TEXT NOT NULL,
                        `clientTransactionId` TEXT NOT NULL,
                        `branchId` TEXT NOT NULL,
                        `originatingUserUid` TEXT NOT NULL,
                        `recipientRole` TEXT,
                        `recipientUid` TEXT,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `urgency` TEXT NOT NULL,
                        `targetTab` TEXT NOT NULL,
                        `targetSubTab` TEXT,
                        `targetTaskId` INTEGER,
                        `isRead` INTEGER NOT NULL,
                        `isAcknowledged` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `expiresAt` INTEGER,
                        `version` INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("INSERT INTO `app_notifications` (`globalId`, `clientTransactionId`, `branchId`, `originatingUserUid`, `recipientRole`, `recipientUid`, `title`, `content`, `urgency`, `targetTab`, `targetSubTab`, `targetTaskId`, `isRead`, `isAcknowledged`, `createdAt`, `version`) VALUES ('G1', 'TX1', 'B1', 'U1', NULL, 'USER_123', 'T1', 'C1', 'STANDARD', 'tab', NULL, NULL, 0, 0, 1000, 1)")
                db.execSQL("INSERT INTO `app_notifications` (`globalId`, `clientTransactionId`, `branchId`, `originatingUserUid`, `recipientRole`, `recipientUid`, `title`, `content`, `urgency`, `targetTab`, `targetSubTab`, `targetTaskId`, `isRead`, `isAcknowledged`, `createdAt`, `version`) VALUES ('G2', 'TX2', 'B1', 'U1', 'Pharmacist', NULL, 'T2', 'C2', 'STANDARD', 'tab', NULL, NULL, 0, 0, 1000, 1)")
                db.execSQL("INSERT INTO `app_notifications` (`globalId`, `clientTransactionId`, `branchId`, `originatingUserUid`, `recipientRole`, `recipientUid`, `title`, `content`, `urgency`, `targetTab`, `targetSubTab`, `targetTaskId`, `isRead`, `isAcknowledged`, `createdAt`, `version`) VALUES ('G3', 'TX3', 'B1', 'U1', NULL, NULL, 'T3', 'C3', 'STANDARD', 'tab', NULL, NULL, 0, 0, 1000, 1)")
            }
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }

        val config45 = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callback45)
            .build()

        val helper45 = FrameworkSQLiteOpenHelperFactory().create(config45)
        val db45 = helper45.writableDatabase
        db45.close()
        helper45.close()

        val callbackMigrate = object : SupportSQLiteOpenHelper.Callback(46) {
            override fun onCreate(db: SupportSQLiteDatabase) {}
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                if (oldVersion == 45 && newVersion == 46) {
                    PharmacyDatabase.MIGRATION_45_46.migrate(db)
                }
            }
        }

        val configMigrate = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callbackMigrate)
            .build()

        val helperMigrate = FrameworkSQLiteOpenHelperFactory().create(configMigrate)
        val db46 = helperMigrate.writableDatabase

        val cursor = db46.query("SELECT `globalId`, `recipientScope` FROM `app_notifications` ORDER BY `globalId` ASC")
        assertTrue(cursor.moveToNext())
        assertEquals("G1", cursor.getString(0))
        assertEquals("USER", cursor.getString(1))

        assertTrue(cursor.moveToNext())
        assertEquals("G2", cursor.getString(0))
        assertEquals("ROLE", cursor.getString(1))

        assertTrue(cursor.moveToNext())
        assertEquals("G3", cursor.getString(0))
        assertEquals("BRANCH", cursor.getString(1))

        cursor.close()
        db46.close()
        helperMigrate.close()
    }

    @Test
    fun testRealMigration49To50CreatesNonblankUniqueIndexes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_49_50.db"
        context.deleteDatabase(dbName)

        val callback49 = object : SupportSQLiteOpenHelper.Callback(49) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `inventory_ledger_entries` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `inventoryItemId` INTEGER NOT NULL,
                        `itemName` TEXT NOT NULL,
                        `batchNumber` TEXT NOT NULL,
                        `transactionType` TEXT NOT NULL,
                        `debitAccount` TEXT NOT NULL,
                        `creditAccount` TEXT NOT NULL,
                        `quantity` INTEGER NOT NULL,
                        `unitPrice` REAL NOT NULL,
                        `totalValue` REAL NOT NULL,
                        `referenceId` TEXT NOT NULL,
                        `actorName` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `timestamp` INTEGER NOT NULL,
                        `branchId` TEXT NOT NULL
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `sync_outbox` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `branchId` TEXT NOT NULL,
                        `entityType` TEXT NOT NULL,
                        `entityId` TEXT NOT NULL,
                        `operationType` TEXT NOT NULL,
                        `payloadJson` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `retryCount` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `lastError` TEXT,
                        `lastAttemptAt` INTEGER,
                        `clientTransactionId` TEXT NOT NULL,
                        `originatingUserUid` TEXT NOT NULL
                    )
                """.trimIndent())
            }
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }

        val config49 = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callback49)
            .build()
        val helper49 = FrameworkSQLiteOpenHelperFactory().create(config49)
        val db49 = helper49.writableDatabase
        db49.close()
        helper49.close()

        val callbackMigrate = object : SupportSQLiteOpenHelper.Callback(50) {
            override fun onCreate(db: SupportSQLiteDatabase) {}
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                if (oldVersion == 49 && newVersion == 50) {
                    PharmacyDatabase.MIGRATION_49_50.migrate(db)
                }
            }
        }
        val configMigrate = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callbackMigrate)
            .build()
        val helperMigrate = FrameworkSQLiteOpenHelperFactory().create(configMigrate)
        val db50 = helperMigrate.writableDatabase

        // Verify that duplicate blank referenceIds are permitted
        db50.execSQL("INSERT INTO `inventory_ledger_entries` (`inventoryItemId`, `itemName`, `batchNumber`, `transactionType`, `debitAccount`, `creditAccount`, `quantity`, `unitPrice`, `totalValue`, `referenceId`, `actorName`, `notes`, `timestamp`, `branchId`) VALUES (1, 'Item', 'B1', 'ADJ', 'A', 'B', 1, 10.0, 10.0, '', 'Actor', 'Notes', 1000, 'BRANCH_1')")
        db50.execSQL("INSERT INTO `inventory_ledger_entries` (`inventoryItemId`, `itemName`, `batchNumber`, `transactionType`, `debitAccount`, `creditAccount`, `quantity`, `unitPrice`, `totalValue`, `referenceId`, `actorName`, `notes`, `timestamp`, `branchId`) VALUES (2, 'Item 2', 'B2', 'ADJ', 'A', 'B', 2, 10.0, 20.0, '', 'Actor', 'Notes', 1001, 'BRANCH_1')")

        // Verify nonblank referenceId uniqueness constraint
        db50.execSQL("INSERT INTO `inventory_ledger_entries` (`inventoryItemId`, `itemName`, `batchNumber`, `transactionType`, `debitAccount`, `creditAccount`, `quantity`, `unitPrice`, `totalValue`, `referenceId`, `actorName`, `notes`, `timestamp`, `branchId`) VALUES (3, 'Item 3', 'B3', 'ADJ', 'A', 'B', 3, 10.0, 30.0, 'REF_UNIQUE_001', 'Actor', 'Notes', 1002, 'BRANCH_1')")
        var ledgerDuplicateThrew = false
        try {
            db50.execSQL("INSERT INTO `inventory_ledger_entries` (`inventoryItemId`, `itemName`, `batchNumber`, `transactionType`, `debitAccount`, `creditAccount`, `quantity`, `unitPrice`, `totalValue`, `referenceId`, `actorName`, `notes`, `timestamp`, `branchId`) VALUES (4, 'Item 4', 'B4', 'ADJ', 'A', 'B', 4, 10.0, 40.0, 'REF_UNIQUE_001', 'Actor', 'Notes', 1003, 'BRANCH_1')")
        } catch (e: Exception) {
            ledgerDuplicateThrew = true
        }
        assertTrue("Duplicate nonblank referenceId must be rejected by unique index", ledgerDuplicateThrew)

        // Verify outbox clientTransactionId uniqueness constraint
        db50.execSQL("INSERT INTO `sync_outbox` (`branchId`, `entityType`, `entityId`, `operationType`, `payloadJson`, `createdAt`, `retryCount`, `status`, `clientTransactionId`, `originatingUserUid`) VALUES ('B1', 'ITEM', '1', 'UPSERT', '{}', 1000, 0, 'PENDING', 'TX_UNIQUE_001', 'U1')")
        var outboxDuplicateThrew = false
        try {
            db50.execSQL("INSERT INTO `sync_outbox` (`branchId`, `entityType`, `entityId`, `operationType`, `payloadJson`, `createdAt`, `retryCount`, `status`, `clientTransactionId`, `originatingUserUid`) VALUES ('B1', 'ITEM', '2', 'UPSERT', '{}', 1001, 0, 'PENDING', 'TX_UNIQUE_001', 'U1')")
        } catch (e: Exception) {
            outboxDuplicateThrew = true
        }
        assertTrue("Duplicate nonblank clientTransactionId must be rejected by unique index", outboxDuplicateThrew)

        db50.close()
        helperMigrate.close()
    }

    @Test
    fun testRealMigration73To74PreservesRowsAndMatchesRoomSchema() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_73_74.db"
        context.deleteDatabase(dbName)

        val callback73 = object : SupportSQLiteOpenHelper.Callback(73) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `inventory_items` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL DEFAULT '',
                        `dosage` TEXT NOT NULL DEFAULT '',
                        `stockQuantity` INTEGER NOT NULL DEFAULT 0,
                        `minRequiredStock` INTEGER NOT NULL DEFAULT 0,
                        `category` TEXT NOT NULL DEFAULT '',
                        `price` REAL NOT NULL DEFAULT 0.0,
                        `expiryDate` INTEGER NOT NULL DEFAULT 0,
                        `batchNumber` TEXT NOT NULL DEFAULT '',
                        `supplier` TEXT NOT NULL DEFAULT '',
                        `unitForm` TEXT NOT NULL DEFAULT '',
                        `lastSoldDate` INTEGER NOT NULL DEFAULT 0,
                        `totalSoldQuantity` INTEGER NOT NULL DEFAULT 0,
                        `imageUri` TEXT,
                        `brand` TEXT NOT NULL DEFAULT '',
                        `salesStrategy` TEXT NOT NULL DEFAULT '',
                        `isFastMoving` INTEGER NOT NULL DEFAULT 0,
                        `globalId` TEXT NOT NULL DEFAULT '',
                        `syncStatus` TEXT NOT NULL DEFAULT 'SYNCED',
                        `lastUpdated` INTEGER NOT NULL DEFAULT 0,
                        `lastReconciledAt` INTEGER NOT NULL DEFAULT 0,
                        `branchId` TEXT NOT NULL DEFAULT '',
                        `originatingUserUid` TEXT NOT NULL DEFAULT '',
                        `canonicalProductId` TEXT NOT NULL DEFAULT ''
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_items_branchId_canonicalProductId` ON `inventory_items` (`branchId`, `canonicalProductId`)")
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }

        val config73 = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callback73)
            .build()
        val helper73 = FrameworkSQLiteOpenHelperFactory().create(config73)
        val db73 = helper73.writableDatabase

        db73.execSQL("""
            INSERT INTO `inventory_items` (
                `name`, `dosage`, `stockQuantity`, `minRequiredStock`, `category`, `price`,
                `expiryDate`, `batchNumber`, `supplier`, `unitForm`, `lastSoldDate`, `totalSoldQuantity`,
                `brand`, `salesStrategy`, `isFastMoving`, `globalId`, `syncStatus`, `lastUpdated`,
                `lastReconciledAt`, `branchId`, `originatingUserUid`, `canonicalProductId`
            ) VALUES (
                'Paracetamol 500mg', '500mg', 100, 20, 'Analgesics', 250.0,
                1735689600000, 'BATCH_PARA_01', 'Emzor', 'Tablet', 1700000000000, 50,
                'Emzor', 'FEFO', 1, 'ITEM_GLOBAL_PARA_01', 'SYNCED', 1700000000000,
                1700000000000, 'BRANCH_LAGOS_01', 'USER_PHARM_01', 'CANONICAL_PARA'
            )
        """.trimIndent())

        db73.close()
        helper73.close()

        val callback74 = object : SupportSQLiteOpenHelper.Callback(74) {
            override fun onCreate(db: SupportSQLiteDatabase) {}
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                if (oldVersion == 73 && newVersion == 74) {
                    PharmacyDatabase.MIGRATION_73_74.migrate(db)
                }
            }
        }
        val config74 = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(callback74)
            .build()
        val helper74 = FrameworkSQLiteOpenHelperFactory().create(config74)
        val db74 = helper74.writableDatabase

        val cursor = db74.query("SELECT * FROM `inventory_items` WHERE `name` = 'Paracetamol 500mg'")
        assertTrue("Migrated row must exist", cursor.moveToFirst())
        val nameIdx = cursor.getColumnIndex("name")
        val priceIdx = cursor.getColumnIndex("price")
        val canonicalIdx = cursor.getColumnIndex("canonicalProductId")
        assertEquals("Paracetamol 500mg", cursor.getString(nameIdx))
        assertEquals(250.0, cursor.getDouble(priceIdx), 0.001)
        assertEquals("CANONICAL_PARA", cursor.getString(canonicalIdx))
        cursor.close()

        val infoCursor = db74.query("PRAGMA table_info(`inventory_items`)")
        while (infoCursor.moveToNext()) {
            val dfltIdx = infoCursor.getColumnIndex("dflt_value")
            val colNameIdx = infoCursor.getColumnIndex("name")
            val colName = infoCursor.getString(colNameIdx)
            val dfltVal = if (infoCursor.isNull(dfltIdx)) null else infoCursor.getString(dfltIdx)
            assertEquals("Column $colName must not have legacy default value", null, dfltVal)
        }
        infoCursor.close()

        db74.close()
        helper74.close()
    }

    @Test
    fun testRealMigration75To76CreatesLaboratoryTablesAndIndexes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_75_76.db"
        context.deleteDatabase(dbName)

        val callback75 = object : SupportSQLiteOpenHelper.Callback(75) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `dummy_v75` (`id` INTEGER PRIMARY KEY, `data` TEXT)")
                db.execSQL("INSERT INTO `dummy_v75` VALUES (1, 'V75_DATA')")
            }
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }

        val helper75 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(callback75)
                .build()
        )
        val db75 = helper75.writableDatabase
        db75.close()
        helper75.close()

        val callback76 = object : SupportSQLiteOpenHelper.Callback(76) {
            override fun onCreate(db: SupportSQLiteDatabase) {}
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                if (oldVersion == 75 && newVersion == 76) {
                    PharmacyDatabase.MIGRATION_75_76.migrate(db)
                }
            }
        }
        val helper76 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(callback76)
                .build()
        )
        val db76 = helper76.writableDatabase

        // Verify pre-existing data is preserved
        val dummyCursor = db76.query("SELECT data FROM dummy_v75 WHERE id = 1")
        assertTrue("Legacy v75 row must be preserved", dummyCursor.moveToFirst())
        assertEquals("V75_DATA", dummyCursor.getString(0))
        dummyCursor.close()

        // Verify laboratory_reports table exists
        val reportsCursor = db76.query("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'laboratory_reports'")
        assertTrue(reportsCursor.moveToFirst())
        assertEquals(1, reportsCursor.getInt(0))
        reportsCursor.close()

        // Verify laboratory_results table exists
        val resultsCursor = db76.query("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'laboratory_results'")
        assertTrue(resultsCursor.moveToFirst())
        assertEquals(1, resultsCursor.getInt(0))
        resultsCursor.close()

        // Verify laboratory_audit_events table exists
        val auditCursor = db76.query("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'laboratory_audit_events'")
        assertTrue(auditCursor.moveToFirst())
        assertEquals(1, auditCursor.getInt(0))
        auditCursor.close()

        // Verify unique indexes
        val indexesCursor = db76.query("SELECT name FROM sqlite_master WHERE type = 'index' AND name LIKE 'index_laboratory_%'")
        val foundIndexes = mutableSetOf<String>()
        while (indexesCursor.moveToNext()) {
            foundIndexes.add(indexesCursor.getString(0))
        }
        indexesCursor.close()

        assertTrue("Must contain globalId index on reports", foundIndexes.contains("index_laboratory_reports_globalId"))
        assertTrue("Must contain clientTransactionId index on reports", foundIndexes.contains("index_laboratory_reports_clientTransactionId"))
        assertTrue("Must contain branchId_customerId_reportedAt index on reports", foundIndexes.contains("index_laboratory_reports_branchId_customerId_reportedAt"))
        assertTrue("Must contain branchId_accessionNumber index on reports", foundIndexes.contains("index_laboratory_reports_branchId_accessionNumber"))
        assertTrue("Must contain globalId index on results", foundIndexes.contains("index_laboratory_results_globalId"))
        assertTrue("Must contain reportGlobalId index on results", foundIndexes.contains("index_laboratory_results_reportGlobalId"))
        assertTrue("Must contain reportGlobalId_occurredAt index on audit events", foundIndexes.contains("index_laboratory_audit_events_reportGlobalId_occurredAt"))

        db76.close()
        helper76.close()
    }
}
