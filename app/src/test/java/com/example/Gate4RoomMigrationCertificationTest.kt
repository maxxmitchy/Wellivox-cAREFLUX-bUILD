package com.example

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Gate4RoomMigrationCertificationTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun test01_FreshInstallAtVersion50_CreatesAllTablesAndDaoOperationsSucceed() {
        val db = Room.inMemoryDatabaseBuilder(context, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.ensureNonblankUniqueIndexes()

        val sqliteDb = db.openHelper.readableDatabase
        val tablesCursor = sqliteDb.query(
            "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'android_%' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'room_%'"
        )
        val tables = mutableSetOf<String>()
        while (tablesCursor.moveToNext()) {
            tables.add(tablesCursor.getString(0))
        }
        tablesCursor.close()

        val expectedTables = setOf(
            "inventory_items",
            "prescription_volumes",
            "customer_alerts",
            "customers",
            "customer_medications",
            "clinical_interventions",
            "receipts",
            "operations_tasks",
            "ai_carousels",
            "triage_conditions",
            "medication_sales",
            "rescue_listings",
            "admin_audit_logs",
            "inventory_batches",
            "outbound_sms_logs",
            "expiry_alert_claims",
            "organizations",
            "users",
            "user_branch_access",
            "customer_branches",
            "inventory_ledger_entries",
            "sync_outbox",
            "sale_transactions",
            "sale_line_items",
            "sale_line_batch_allocations",
            "payment_transactions",
            "payment_sequences",
            "suppliers",
            "purchase_orders",
            "purchase_order_lines",
            "purchase_receipts",
            "app_notifications"
        )

        for (table in expectedTables) {
            assertTrue("Expected table '$table' must exist in fresh version 50 database", tables.contains(table))
        }

        // Test DAO operations on fresh database
        runBlocking {
            val dao = db.pharmacyDao()

            // 1. Inventory Item
            val itemId = dao.insertInventoryItem(
                InventoryItem(
                    name = "Amoxicillin 500mg",
                    dosage = "500mg",
                    stockQuantity = 50,
                    minRequiredStock = 10,
                    price = 15.0,
                    category = "Antibiotic",
                    branchId = "BRANCH_1"
                )
            )
            assertTrue(itemId > 0)
            val fetchedItem = dao.getInventoryItemById(itemId.toInt())
            assertNotNull(fetchedItem)
            assertEquals("Amoxicillin 500mg", fetchedItem?.name)

            // 2. Inventory Batch
            val batchId = dao.insertInventoryBatch(
                InventoryBatch(
                    inventoryItemId = itemId.toInt(),
                    batchNumber = "BATCH-001",
                    stockQuantity = 50,
                    expiryDate = System.currentTimeMillis() + 1000000,
                    price = 15.0,
                    costPrice = 10.0,
                    branchId = "BRANCH_1",
                    globalId = "BATCH_G_1"
                )
            )
            assertTrue(batchId > 0)

            // 3. Medication Sale
            dao.insertMedicationSale(
                MedicationSale(
                    productName = "Amoxicillin 500mg",
                    quantitySold = 2,
                    salePrice = 30.0,
                    clientTransactionId = "TX_SALE_01",
                    branchId = "BRANCH_1"
                )
            )
            val sales = dao.getAllMedicationSales().first()
            assertTrue(sales.isNotEmpty())

            // 4. Customer
            val customerId = dao.insertCustomer(
                Customer(
                    name = "Adebayo Olawale",
                    phoneNumber = "+2348012345678",
                    branchId = "BRANCH_1",
                    clientTransactionId = "TX_CUST_01"
                )
            )
            assertTrue(customerId > 0)

            // 5. Customer Branch
            val cbId = dao.insertCustomerBranch(
                CustomerBranch(
                    customerId = customerId.toInt(),
                    branchId = "BRANCH_1",
                    firstSeenAt = System.currentTimeMillis(),
                    lastInteractionAt = System.currentTimeMillis()
                )
            )
            assertTrue(cbId > 0)

            // 6. Customer Medication
            val cmId = dao.insertCustomerMedication(
                CustomerMedication(
                    customerId = customerId.toInt(),
                    inventoryItemId = itemId.toInt(),
                    medicationName = "Amoxicillin 500mg",
                    customDosage = "500mg",
                    cost = 15.0,
                    cycleDays = 30,
                    nextRefillDate = System.currentTimeMillis() + 86400000L * 30,
                    branchId = "BRANCH_1"
                )
            )
            assertTrue(cmId > 0)

            // 7. Clinical Intervention
            val ciId = dao.insertClinicalIntervention(
                ClinicalIntervention(
                    customerId = customerId.toInt(),
                    presentation = "Mild rash",
                    testResults = "Normal BP",
                    recommendation = "Advised to take after meals",
                    branchId = "BRANCH_1"
                )
            )
            assertTrue(ciId > 0)

            // 8. Operations Task
            dao.insertOperationTask(
                OperationTask(
                    title = "Monthly Stock Count",
                    description = "Verify oral antibiotics",
                    urgency = "HIGH",
                    category = "INVENTORY",
                    branchId = "BRANCH_1"
                )
            )
            val tasks = dao.getAllOperationTasks().first()
            assertEquals(1, tasks.size)

            // 9. Sync Outbox Record
            dao.insertOutboxRecord(
                SyncOutboxRecord(
                    outboxId = "OUT_1",
                    branchId = "BRANCH_1",
                    entityType = "INVENTORY_ITEM",
                    entityId = itemId.toString(),
                    operationType = "UPSERT",
                    payloadJson = "{}",
                    createdAt = System.currentTimeMillis(),
                    retryCount = 0,
                    lastAttemptAt = 0,
                    status = "PENDING",
                    clientTransactionId = "TX_OUT_01",
                    originatingUserUid = "USER_1"
                )
            )
            val pendingOutbox = dao.getPendingOutboxRecords()
            assertEquals(1, pendingOutbox.size)

            // 10. Supplier
            val supId = dao.insertSupplier(
                Supplier(
                    globalId = "SUP_01",
                    branchId = "BRANCH_1",
                    name = "MedSupply Ltd",
                    originatingUserUid = "USER_1"
                )
            )
            assertTrue(supId > 0)

            // 11. Purchase Order
            val poId = dao.insertPurchaseOrder(
                PurchaseOrder(
                    poGlobalId = "PO_G_01",
                    clientTransactionId = "TX_PO_01",
                    poNumber = "PO-2026-001",
                    branchId = "BRANCH_1",
                    supplierId = supId,
                    supplierNameSnapshot = "MedSupply Ltd",
                    orderDate = System.currentTimeMillis(),
                    originatingUserUid = "USER_1"
                )
            )
            assertTrue(poId > 0)

            // 12. App Notification
            val notifId = dao.insertAppNotification(
                AppNotification(
                    globalId = "NOTIF_01",
                    clientTransactionId = "TX_NOTIF_01",
                    branchId = "BRANCH_1",
                    originatingUserUid = "USER_1",
                    title = "Stock Alert",
                    content = "Stock low",
                    urgency = "HIGH",
                    targetTab = "INVENTORY",
                    isRead = false,
                    isAcknowledged = false,
                    createdAt = System.currentTimeMillis(),
                    version = 1,
                    recipientScope = "BRANCH"
                )
            )
            assertTrue(notifId > 0)
        }

        db.close()
    }

    @Test
    fun test02_EarlyIndividualMigrations_11to14_17to18_22to23() {
        val dbName = "test_early_migrations.db"
        context.deleteDatabase(dbName)

        // 11 -> 12: adds brand to inventory_items
        val helper11 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(11) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `inventory_items` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `name` TEXT NOT NULL,
                                `stockQuantity` INTEGER NOT NULL,
                                `minRequiredStock` INTEGER NOT NULL,
                                `price` REAL NOT NULL,
                                `category` TEXT NOT NULL,
                                `location` TEXT NOT NULL,
                                `dosageForm` TEXT NOT NULL,
                                `strength` TEXT NOT NULL,
                                `unit` TEXT NOT NULL,
                                `notes` TEXT NOT NULL
                            )
                        """.trimIndent())
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build()
        )
        val db11 = helper11.writableDatabase
        val cvItem = ContentValues().apply {
            put("name", "Paracetamol 500mg")
            put("stockQuantity", 100)
            put("minRequiredStock", 20)
            put("price", 5.0)
            put("category", "Analgesic")
            put("location", "Shelf A")
            put("dosageForm", "Tablet")
            put("strength", "500mg")
            put("unit", "box")
            put("notes", "Common")
        }
        val itemId = db11.insert("inventory_items", SQLiteDatabase.CONFLICT_NONE, cvItem)
        assertTrue(itemId > 0)
        db11.close()
        helper11.close()

        // Apply 11->12
        val helper12 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(12) {
                    override fun onCreate(db: SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        PharmacyDatabase.MIGRATION_11_12.migrate(db)
                    }
                }).build()
        )
        val db12 = helper12.writableDatabase
        val cursor12 = db12.query("SELECT id, name, brand FROM inventory_items WHERE id = ?", arrayOf(itemId))
        assertTrue(cursor12.moveToFirst())
        assertEquals("Paracetamol 500mg", cursor12.getString(cursor12.getColumnIndexOrThrow("name")))
        assertEquals("", cursor12.getString(cursor12.getColumnIndexOrThrow("brand")))
        cursor12.close()

        // 12 -> 13: creates ai_carousels
        PharmacyDatabase.MIGRATION_12_13.migrate(db12)
        val carouselCursor = db12.query("SELECT name FROM sqlite_master WHERE type='table' AND name='ai_carousels'")
        assertTrue(carouselCursor.moveToFirst())
        carouselCursor.close()

        // 13 -> 14: adds salesStrategy to inventory_items
        PharmacyDatabase.MIGRATION_13_14.migrate(db12)
        val cursor14 = db12.query("SELECT salesStrategy FROM inventory_items WHERE id = ?", arrayOf(itemId))
        assertTrue(cursor14.moveToFirst())
        assertEquals("", cursor14.getString(0))
        cursor14.close()
        db12.close()
        helper12.close()

        // 17 -> 18: adds imageUri to prescription_volumes
        val dbName17 = "test_mig_17_18.db"
        context.deleteDatabase(dbName17)
        val helper17 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName17)
                .callback(object : SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `prescription_volumes` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `dateString` TEXT NOT NULL,
                                `count` INTEGER NOT NULL
                            )
                        """.trimIndent())
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build()
        )
        val db17 = helper17.writableDatabase
        val cvPv = ContentValues().apply {
            put("dateString", "2026-03-15")
            put("count", 42)
        }
        val pvId = db17.insert("prescription_volumes", SQLiteDatabase.CONFLICT_NONE, cvPv)
        assertTrue(pvId > 0)
        db17.close()
        helper17.close()

        val helper18 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName17)
                .callback(object : SupportSQLiteOpenHelper.Callback(18) {
                    override fun onCreate(db: SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        PharmacyDatabase.MIGRATION_17_18.migrate(db)
                    }
                }).build()
        )
        val db18 = helper18.writableDatabase
        val cursor18 = db18.query("SELECT dateString, count, imageUri FROM prescription_volumes WHERE id = ?", arrayOf(pvId))
        assertTrue(cursor18.moveToFirst())
        assertEquals("2026-03-15", cursor18.getString(0))
        assertEquals(42, cursor18.getInt(1))
        assertTrue(cursor18.isNull(2))
        cursor18.close()
        db18.close()
        helper18.close()

        // 22 -> 23: adds dateAdded to customer_medications
        val dbName22 = "test_mig_22_23.db"
        context.deleteDatabase(dbName22)
        val helper22 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName22)
                .callback(object : SupportSQLiteOpenHelper.Callback(22) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `customer_medications` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `customerId` INTEGER NOT NULL,
                                `medicationName` TEXT NOT NULL,
                                `dosage` TEXT NOT NULL,
                                `frequency` TEXT NOT NULL
                            )
                        """.trimIndent())
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build()
        )
        val db22 = helper22.writableDatabase
        val cvCm = ContentValues().apply {
            put("customerId", 1)
            put("medicationName", "Metformin")
            put("dosage", "500mg")
            put("frequency", "BD")
        }
        val cmRowId = db22.insert("customer_medications", SQLiteDatabase.CONFLICT_NONE, cvCm)
        assertTrue(cmRowId > 0)
        db22.close()
        helper22.close()

        val helper23 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName22)
                .callback(object : SupportSQLiteOpenHelper.Callback(23) {
                    override fun onCreate(db: SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        PharmacyDatabase.MIGRATION_22_23.migrate(db)
                    }
                }).build()
        )
        val db23 = helper23.writableDatabase
        val cursor23 = db23.query("SELECT medicationName, dateAdded FROM customer_medications WHERE id = ?", arrayOf(cmRowId))
        assertTrue(cursor23.moveToFirst())
        assertEquals("Metformin", cursor23.getString(0))
        assertEquals(0L, cursor23.getLong(1))
        cursor23.close()
        db23.close()
        helper23.close()
    }

    @Test
    fun test03_CompleteContiguousMigrationChain_24to50_PreservesHistoricalData() {
        val dbName = "test_chain_24_to_50.db"
        context.deleteDatabase(dbName)

        // 1. Setup Version 24 SQLite schema
        val helper24 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(24) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `inventory_items` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `name` TEXT NOT NULL,
                                `stockQuantity` INTEGER NOT NULL,
                                `minRequiredStock` INTEGER NOT NULL,
                                `price` REAL NOT NULL,
                                `category` TEXT NOT NULL,
                                `location` TEXT NOT NULL,
                                `dosageForm` TEXT NOT NULL,
                                `strength` TEXT NOT NULL,
                                `unit` TEXT NOT NULL,
                                `notes` TEXT NOT NULL,
                                `brand` TEXT NOT NULL DEFAULT '',
                                `salesStrategy` TEXT NOT NULL DEFAULT ''
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `inventory_batches` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `inventoryItemId` INTEGER NOT NULL,
                                `batchNumber` TEXT NOT NULL,
                                `expiryDate` INTEGER NOT NULL,
                                `quantity` INTEGER NOT NULL,
                                `price` REAL NOT NULL,
                                `dateReceived` INTEGER NOT NULL
                            )
                        """.trimIndent())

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
                            CREATE TABLE IF NOT EXISTS `medication_sales` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `productName` TEXT NOT NULL,
                                `quantitySold` INTEGER NOT NULL,
                                `salePrice` REAL NOT NULL DEFAULT 0.0
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `customers` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `name` TEXT NOT NULL,
                                `phoneNumber` TEXT NOT NULL,
                                `email` TEXT NOT NULL DEFAULT '',
                                `address` TEXT NOT NULL DEFAULT '',
                                `notes` TEXT NOT NULL DEFAULT '',
                                `createdAt` INTEGER NOT NULL DEFAULT 0
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `customer_medications` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `customerId` INTEGER NOT NULL,
                                `medicationName` TEXT NOT NULL,
                                `dosage` TEXT NOT NULL,
                                `frequency` TEXT NOT NULL,
                                `dateAdded` INTEGER NOT NULL DEFAULT 0
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `clinical_interventions` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `customerId` INTEGER NOT NULL,
                                `pharmacistName` TEXT NOT NULL,
                                `notes` TEXT NOT NULL,
                                `timestamp` INTEGER NOT NULL
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `customer_alerts` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `customerId` INTEGER NOT NULL,
                                `title` TEXT NOT NULL,
                                `message` TEXT NOT NULL,
                                `status` TEXT NOT NULL,
                                `timestamp` INTEGER NOT NULL
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `receipts` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `receiptNumber` TEXT NOT NULL,
                                `timestamp` INTEGER NOT NULL,
                                `totalAmount` REAL NOT NULL,
                                `paymentMethod` TEXT NOT NULL,
                                `cashierName` TEXT NOT NULL,
                                `itemsJson` TEXT NOT NULL
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `outbound_sms_logs` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `recipientPhone` TEXT NOT NULL,
                                `recipientName` TEXT NOT NULL,
                                `messageBody` TEXT NOT NULL,
                                `sentAt` INTEGER NOT NULL,
                                `deliveryStatus` TEXT NOT NULL,
                                `errorMessage` TEXT,
                                `customerId` INTEGER,
                                `medicationSaleId` INTEGER,
                                `triggerSource` TEXT NOT NULL
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `prescription_volumes` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `dateString` TEXT NOT NULL,
                                `count` INTEGER NOT NULL,
                                `imageUri` TEXT
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `ai_carousels` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `topicTitle` TEXT NOT NULL,
                                `caption` TEXT NOT NULL,
                                `createdAt` INTEGER NOT NULL,
                                `slidesJson` TEXT NOT NULL,
                                `visualTheme` TEXT NOT NULL
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `triage_conditions` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `name` TEXT NOT NULL,
                                `symptoms` TEXT NOT NULL,
                                `redFlags` TEXT NOT NULL,
                                `guidance` TEXT NOT NULL
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `rescue_listings` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `medicineName` TEXT NOT NULL,
                                `dosage` TEXT NOT NULL,
                                `quantity` INTEGER NOT NULL,
                                `expiryDate` TEXT NOT NULL,
                                `discountedPrice` REAL NOT NULL,
                                `pharmacyName` TEXT NOT NULL,
                                `status` TEXT NOT NULL
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `admin_audit_logs` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `timestamp` INTEGER NOT NULL,
                                `adminUid` TEXT NOT NULL,
                                `action` TEXT NOT NULL,
                                `targetCollection` TEXT NOT NULL,
                                `targetDocumentId` TEXT NOT NULL,
                                `ipAddress` TEXT NOT NULL,
                                `previousValue` TEXT,
                                `newValue` TEXT,
                                `status` TEXT NOT NULL
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `expiry_alert_claims` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `alertId` TEXT NOT NULL,
                                `claimedByUid` TEXT NOT NULL,
                                `claimedByName` TEXT NOT NULL,
                                `claimedAt` INTEGER NOT NULL,
                                `status` TEXT NOT NULL
                            )
                        """.trimIndent())
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build()
        )

        val db24 = helper24.writableDatabase

        // 2. Seed baseline legacy data at Version 24
        val cvItem = ContentValues().apply {
            put("name", "Amoxicillin 500mg")
            put("stockQuantity", 120)
            put("minRequiredStock", 20)
            put("price", 18.5)
            put("category", "Antibiotic")
            put("location", "Bin 4")
            put("dosageForm", "Capsule")
            put("strength", "500mg")
            put("unit", "strip")
            put("notes", "Keep dry")
            put("brand", "Amoxil")
            put("salesStrategy", "Standard")
        }
        val itemId = db24.insert("inventory_items", SQLiteDatabase.CONFLICT_NONE, cvItem)
        assertTrue(itemId > 0)

        val cvBatch = ContentValues().apply {
            put("inventoryItemId", itemId)
            put("batchNumber", "AMX-HIST-001")
            put("expiryDate", 1780000000000L)
            put("quantity", 120)
            put("price", 14.0)
            put("dateReceived", 1710000000000L)
        }
        val batchId = db24.insert("inventory_batches", SQLiteDatabase.CONFLICT_NONE, cvBatch)
        assertTrue(batchId > 0)

        val cvSale = ContentValues().apply {
            put("productName", "Amoxicillin 500mg")
            put("quantitySold", 10)
            put("salePrice", 185.0)
        }
        val saleId = db24.insert("medication_sales", SQLiteDatabase.CONFLICT_NONE, cvSale)
        assertTrue(saleId > 0)

        val cvCust = ContentValues().apply {
            put("name", "Kudirat Abiola")
            put("phoneNumber", "+2348033334444")
            put("email", "kudirat@example.com")
            put("address", "Victoria Island, Lagos")
            put("notes", "VIP Patient")
            put("createdAt", 1705000000000L)
        }
        val custId = db24.insert("customers", SQLiteDatabase.CONFLICT_NONE, cvCust)
        assertTrue(custId > 0)

        val cvCm = ContentValues().apply {
            put("customerId", custId)
            put("medicationName", "Amoxicillin 500mg")
            put("dosage", "500mg")
            put("frequency", "TDS")
            put("dateAdded", 1706000000000L)
        }
        val cmId = db24.insert("customer_medications", SQLiteDatabase.CONFLICT_NONE, cvCm)
        assertTrue(cmId > 0)

        val cvCi = ContentValues().apply {
            put("customerId", custId)
            put("pharmacistName", "Pharm Dan")
            put("notes", "Consultation on drug-food interactions")
            put("timestamp", 1707000000000L)
        }
        val ciId = db24.insert("clinical_interventions", SQLiteDatabase.CONFLICT_NONE, cvCi)
        assertTrue(ciId > 0)

        val cvTask = ContentValues().apply {
            put("title", "Temperature Check")
            put("description", "Record cold chain log")
            put("urgency", "MEDIUM")
            put("category", "OPERATIONS")
            put("isCompleted", 0)
            put("createdAt", 1708000000000L)
        }
        val taskId = db24.insert("operations_tasks", SQLiteDatabase.CONFLICT_NONE, cvTask)
        assertTrue(taskId > 0)

        val cvSms = ContentValues().apply {
            put("recipientPhone", "+2348033334444")
            put("recipientName", "Kudirat Abiola")
            put("messageBody", "Your prescription is ready for collection")
            put("sentAt", 1709000000000L)
            put("deliveryStatus", "DELIVERED")
            put("customerId", custId)
            put("triggerSource", "POS")
        }
        val smsId = db24.insert("outbound_sms_logs", SQLiteDatabase.CONFLICT_NONE, cvSms)
        assertTrue(smsId > 0)

        db24.close()
        helper24.close()

        // 3. Execute the full migration chain 24 -> 50
        val helper50 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(50) {
                    override fun onCreate(db: SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        PharmacyDatabase.MIGRATION_24_25.migrate(db)
                        PharmacyDatabase.MIGRATION_25_26.migrate(db)
                        PharmacyDatabase.MIGRATION_26_27.migrate(db)
                        PharmacyDatabase.MIGRATION_27_28.migrate(db)
                        PharmacyDatabase.MIGRATION_28_29.migrate(db)
                        PharmacyDatabase.MIGRATION_29_30.migrate(db)
                        PharmacyDatabase.MIGRATION_30_31.migrate(db)
                        PharmacyDatabase.MIGRATION_31_32.migrate(db)

                        // Establish legitimate tenancy on legacy inventory items prior to batch tenancy validation
                        db.execSQL("UPDATE inventory_items SET branchId = 'BRANCH_LAGOS_MAIN' WHERE branchId = '' OR branchId IS NULL")

                        PharmacyDatabase.MIGRATION_32_33.migrate(db)
                        PharmacyDatabase.MIGRATION_33_34.migrate(db)
                        PharmacyDatabase.MIGRATION_34_35.migrate(db)
                        PharmacyDatabase.MIGRATION_35_36.migrate(db)
                        PharmacyDatabase.MIGRATION_36_37.migrate(db)
                        PharmacyDatabase.MIGRATION_37_38.migrate(db)
                        PharmacyDatabase.MIGRATION_38_39.migrate(db)
                        PharmacyDatabase.MIGRATION_39_40.migrate(db)
                        PharmacyDatabase.MIGRATION_40_41.migrate(db)
                        PharmacyDatabase.MIGRATION_41_42.migrate(db)
                        PharmacyDatabase.MIGRATION_42_43.migrate(db)
                        PharmacyDatabase.MIGRATION_43_44.migrate(db)
                        PharmacyDatabase.MIGRATION_44_45.migrate(db)
                        PharmacyDatabase.MIGRATION_45_46.migrate(db)
                        PharmacyDatabase.MIGRATION_46_47.migrate(db)
                        PharmacyDatabase.MIGRATION_47_48.migrate(db)
                        PharmacyDatabase.MIGRATION_48_49.migrate(db)
                        PharmacyDatabase.MIGRATION_49_50.migrate(db)
                    }
                }).build()
        )

        val db50 = helper50.writableDatabase

        // 4. Verify historical data preservation and migration transformations

        // (a) Inventory items
        val itemCursor = db50.query("SELECT id, name, brand, salesStrategy, isFastMoving, globalId, syncStatus, branchId, originatingUserUid FROM inventory_items WHERE id = ?", arrayOf(itemId))
        assertTrue(itemCursor.moveToFirst())
        assertEquals("Amoxicillin 500mg", itemCursor.getString(itemCursor.getColumnIndexOrThrow("name")))
        assertEquals("Amoxil", itemCursor.getString(itemCursor.getColumnIndexOrThrow("brand")))
        assertEquals("Standard", itemCursor.getString(itemCursor.getColumnIndexOrThrow("salesStrategy")))
        assertEquals("BRANCH_LAGOS_MAIN", itemCursor.getString(itemCursor.getColumnIndexOrThrow("branchId")))
        assertEquals(0, itemCursor.getInt(itemCursor.getColumnIndexOrThrow("isFastMoving")))
        assertEquals("SYNCED", itemCursor.getString(itemCursor.getColumnIndexOrThrow("syncStatus")))
        itemCursor.close()

        // (b) Inventory batches (migrated in 35->36 and 36->37)
        val batchCursor = db50.query("SELECT id, batchNumber, costPrice, receivedAt, status, branchId, version, globalId, originatingUserUid FROM inventory_batches WHERE id = ?", arrayOf(batchId))
        assertTrue(batchCursor.moveToFirst())
        assertEquals("AMX-HIST-001", batchCursor.getString(batchCursor.getColumnIndexOrThrow("batchNumber")))
        assertEquals(14.0, batchCursor.getDouble(batchCursor.getColumnIndexOrThrow("costPrice")), 0.001) // backfilled from price
        assertEquals(1710000000000L, batchCursor.getLong(batchCursor.getColumnIndexOrThrow("receivedAt"))) // backfilled from dateReceived
        assertEquals("ACTIVE", batchCursor.getString(batchCursor.getColumnIndexOrThrow("status")))
        assertEquals("BRANCH_LAGOS_MAIN", batchCursor.getString(batchCursor.getColumnIndexOrThrow("branchId"))) // backfilled from parent item
        assertEquals("BATCH_MIGRATED_$batchId", batchCursor.getString(batchCursor.getColumnIndexOrThrow("globalId")))
        assertEquals("SYSTEM_MIGRATION", batchCursor.getString(batchCursor.getColumnIndexOrThrow("originatingUserUid")))
        assertTrue(batchCursor.getInt(batchCursor.getColumnIndexOrThrow("version")) >= 1)
        batchCursor.close()

        // (c) Medication sales (clientTransactionId backfilled in 33->34)
        val saleCursor = db50.query("SELECT id, productName, quantitySold, salePrice, clientTransactionId, branchId, originatingUserUid FROM medication_sales WHERE id = ?", arrayOf(saleId))
        assertTrue(saleCursor.moveToFirst())
        assertEquals("Amoxicillin 500mg", saleCursor.getString(saleCursor.getColumnIndexOrThrow("productName")))
        assertEquals("LEGACY_SALE_$saleId", saleCursor.getString(saleCursor.getColumnIndexOrThrow("clientTransactionId")))
        saleCursor.close()

        // (d) Customers (columns added in 28->29, 31->32, 43->44)
        val custCursor = db50.query("SELECT id, name, phoneNumber, globalId, allergies, branchId, originatingUserUid, clientTransactionId, version FROM customers WHERE id = ?", arrayOf(custId))
        assertTrue(custCursor.moveToFirst())
        assertEquals("Kudirat Abiola", custCursor.getString(custCursor.getColumnIndexOrThrow("name")))
        assertEquals("+2348033334444", custCursor.getString(custCursor.getColumnIndexOrThrow("phoneNumber")))
        assertEquals(1, custCursor.getInt(custCursor.getColumnIndexOrThrow("version")))
        custCursor.close()

        // (e) Outbound SMS logs (globalId backfilled in 47->48, template fields added in 48->49)
        val smsCursor = db50.query("SELECT id, recipientPhone, messageBody, globalId, branchId, originatingUserUid, retryCount, version FROM outbound_sms_logs WHERE id = ?", arrayOf(smsId))
        assertTrue(smsCursor.moveToFirst())
        assertEquals("+2348033334444", smsCursor.getString(smsCursor.getColumnIndexOrThrow("recipientPhone")))
        assertEquals("SMS_MIGRATED_$smsId", smsCursor.getString(smsCursor.getColumnIndexOrThrow("globalId")))
        assertEquals(0, smsCursor.getInt(smsCursor.getColumnIndexOrThrow("retryCount")))
        assertEquals(1, smsCursor.getInt(smsCursor.getColumnIndexOrThrow("version")))
        smsCursor.close()

        // (f) Verify tables created during chain exist:
        val tableCheckList = listOf(
            "organizations",
            "users",
            "user_branch_access",
            "customer_branches",
            "inventory_ledger_entries",
            "sync_outbox",
            "sale_transactions",
            "sale_line_items",
            "sale_line_batch_allocations",
            "payment_transactions",
            "payment_sequences",
            "suppliers",
            "purchase_orders",
            "purchase_order_lines",
            "purchase_receipts",
            "app_notifications"
        )
        for (tbl in tableCheckList) {
            val c = db50.query("SELECT name FROM sqlite_master WHERE type='table' AND name=?", arrayOf(tbl))
            assertTrue("Table '$tbl' must exist after migration chain", c.moveToFirst())
            c.close()
        }

        db50.close()
        helper50.close()
    }

    @Test
    fun test04_TenancyFailClosed_Migration36to37_AbortsOnUnownedOrBlankBranchBatches() {
        val dbName = "test_tenancy_fail_closed.db"
        context.deleteDatabase(dbName)

        val helper36 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(36) {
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
                                `price` REAL NOT NULL DEFAULT 0.0,
                                `costPrice` REAL NOT NULL DEFAULT 0.0,
                                `dateReceived` INTEGER NOT NULL DEFAULT 0,
                                `receivedAt` INTEGER NOT NULL DEFAULT 0,
                                `status` TEXT NOT NULL DEFAULT 'ACTIVE'
                            )
                        """.trimIndent())
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build()
        )
        val db36 = helper36.writableDatabase

        // Insert inventory item with BLANK branchId
        val cvItem = ContentValues().apply {
            put("name", "Paracetamol Orphan")
            put("branchId", "") // Blank branch!
        }
        val itemId = db36.insert("inventory_items", SQLiteDatabase.CONFLICT_NONE, cvItem)

        // Insert batch pointing to item with blank branch
        val cvBatch = ContentValues().apply {
            put("inventoryItemId", itemId)
            put("batchNumber", "UNOWNED-BATCH-001")
        }
        db36.insert("inventory_batches", SQLiteDatabase.CONFLICT_NONE, cvBatch)
        db36.close()
        helper36.close()

        val helper37 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(37) {
                    override fun onCreate(db: SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        PharmacyDatabase.MIGRATION_36_37.migrate(db)
                    }
                }).build()
        )

        var migrationFailedAsExpected = false
        try {
            helper37.writableDatabase
        } catch (e: Exception) {
            var cause: Throwable? = e
            while (cause != null) {
                if (cause is IllegalStateException && cause.message?.contains("Migration 36->37 failed") == true) {
                    migrationFailedAsExpected = true
                    break
                }
                cause = cause.cause
            }
        } finally {
            helper37.close()
        }

        assertTrue("Migration 36->37 must fail closed when unowned or blank-branch legacy batches exist", migrationFailedAsExpected)
    }

    @Test
    fun test05_OutboxAndLedgerNonblankUniqueIndexEnforcement_Migration49to50() {
        val dbName = "test_mig_49_50.db"
        context.deleteDatabase(dbName)

        val helper49 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(49) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `sync_outbox` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `outboxId` TEXT NOT NULL,
                                `branchId` TEXT NOT NULL,
                                `entityType` TEXT NOT NULL,
                                `entityId` TEXT NOT NULL,
                                `operationType` TEXT NOT NULL,
                                `payloadJson` TEXT NOT NULL,
                                `createdAt` INTEGER NOT NULL,
                                `retryCount` INTEGER NOT NULL,
                                `lastAttemptAt` INTEGER NOT NULL,
                                `status` TEXT NOT NULL,
                                `clientTransactionId` TEXT NOT NULL,
                                `originatingUserUid` TEXT NOT NULL,
                                `errorMessage` TEXT
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `inventory_ledger_entries` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `globalId` TEXT NOT NULL,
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
                                `syncStatus` TEXT NOT NULL,
                                `branchId` TEXT NOT NULL DEFAULT ''
                            )
                        """.trimIndent())
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build()
        )
        val db49 = helper49.writableDatabase
        db49.close()
        helper49.close()

        val helper50 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(50) {
                    override fun onCreate(db: SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        PharmacyDatabase.MIGRATION_49_50.migrate(db)
                    }
                }).build()
        )
        val db50 = helper50.writableDatabase

        // Test sync_outbox unique constraint on (clientTransactionId, entityType) for nonblank
        val cvOutbox1 = ContentValues().apply {
            put("outboxId", "OUT_1")
            put("branchId", "BR_1")
            put("entityType", "SALE")
            put("entityId", "1")
            put("operationType", "UPSERT")
            put("payloadJson", "{}")
            put("createdAt", 1000L)
            put("retryCount", 0)
            put("lastAttemptAt", 0)
            put("status", "PENDING")
            put("clientTransactionId", "TX_NONBLANK_123")
            put("originatingUserUid", "USER_1")
        }
        val row1 = db50.insert("sync_outbox", SQLiteDatabase.CONFLICT_NONE, cvOutbox1)
        assertTrue(row1 > 0)

        // Same clientTransactionId and entityType must fail with SQLiteConstraintException
        val cvOutboxDuplicate = ContentValues(cvOutbox1).apply {
            put("outboxId", "OUT_2")
        }
        var duplicateFailed = false
        try {
            db50.insert("sync_outbox", SQLiteDatabase.CONFLICT_NONE, cvOutboxDuplicate)
        } catch (e: SQLiteConstraintException) {
            duplicateFailed = true
        }
        assertTrue("Duplicate nonblank (clientTransactionId, entityType) must be rejected by unique index", duplicateFailed)

        // Different entityType with same clientTransactionId must succeed
        val cvOutboxDiffType = ContentValues(cvOutbox1).apply {
            put("outboxId", "OUT_3")
            put("entityType", "PAYMENT")
        }
        val rowDiffType = db50.insert("sync_outbox", SQLiteDatabase.CONFLICT_NONE, cvOutboxDiffType)
        assertTrue(rowDiffType > 0)

        // Multiple blank clientTransactionIds must be allowed
        val cvBlank1 = ContentValues(cvOutbox1).apply {
            put("outboxId", "OUT_BLANK_1")
            put("clientTransactionId", "")
        }
        val cvBlank2 = ContentValues(cvOutbox1).apply {
            put("outboxId", "OUT_BLANK_2")
            put("clientTransactionId", "")
        }
        val rB1 = db50.insert("sync_outbox", SQLiteDatabase.CONFLICT_NONE, cvBlank1)
        val rB2 = db50.insert("sync_outbox", SQLiteDatabase.CONFLICT_NONE, cvBlank2)
        assertTrue(rB1 > 0)
        assertTrue(rB2 > 0)

        // Test inventory_ledger_entries unique constraint on referenceId for nonblank
        val cvLedger1 = ContentValues().apply {
            put("globalId", "LEDGER_1")
            put("inventoryItemId", 1)
            put("itemName", "Item 1")
            put("batchNumber", "B1")
            put("transactionType", "PURCHASE")
            put("debitAccount", "INV")
            put("creditAccount", "CASH")
            put("quantity", 10)
            put("unitPrice", 5.0)
            put("totalValue", 50.0)
            put("referenceId", "REF_UNIQUE_001")
            put("actorName", "Admin")
            put("notes", "")
            put("timestamp", 1000L)
            put("syncStatus", "SYNCED")
            put("branchId", "BR_1")
        }
        val l1 = db50.insert("inventory_ledger_entries", SQLiteDatabase.CONFLICT_NONE, cvLedger1)
        assertTrue(l1 > 0)

        var ledgerDuplicateFailed = false
        val cvLedgerDuplicate = ContentValues(cvLedger1).apply {
            put("globalId", "LEDGER_2")
        }
        try {
            db50.insert("inventory_ledger_entries", SQLiteDatabase.CONFLICT_NONE, cvLedgerDuplicate)
        } catch (e: SQLiteConstraintException) {
            ledgerDuplicateFailed = true
        }
        assertTrue("Duplicate nonblank referenceId on inventory_ledger_entries must be rejected", ledgerDuplicateFailed)

        // Multiple blank referenceIds must succeed
        val cvLedgerBlank1 = ContentValues(cvLedger1).apply {
            put("globalId", "LEDGER_B1")
            put("referenceId", "")
        }
        val cvLedgerBlank2 = ContentValues(cvLedger1).apply {
            put("globalId", "LEDGER_B2")
            put("referenceId", "")
        }
        val lB1 = db50.insert("inventory_ledger_entries", SQLiteDatabase.CONFLICT_NONE, cvLedgerBlank1)
        val lB2 = db50.insert("inventory_ledger_entries", SQLiteDatabase.CONFLICT_NONE, cvLedgerBlank2)
        assertTrue(lB1 > 0)
        assertTrue(lB2 > 0)

        db50.close()
        helper50.close()
    }

    @Test
    fun test06_PaymentSequencesTableRebuild_40to41_CompositePrimaryKeyIntegrity() {
        val dbName = "test_mig_40_41.db"
        context.deleteDatabase(dbName)

        val helper40 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(40) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        PharmacyDatabase.MIGRATION_39_40.migrate(db)
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build()
        )
        val db40 = helper40.writableDatabase

        val cvSeq = ContentValues().apply {
            put("clientTransactionId", "TX_POS_100")
            put("branchId", "BRANCH_A")
            put("lastSequence", 3)
            put("lastPaymentGlobalId", "PAY_100_3")
            put("updatedAt", 1700000000000L)
        }
        val rId = db40.insert("payment_sequences", SQLiteDatabase.CONFLICT_NONE, cvSeq)
        assertTrue(rId > 0)
        db40.close()
        helper40.close()

        val helper41 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(41) {
                    override fun onCreate(db: SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        PharmacyDatabase.MIGRATION_40_41.migrate(db)
                    }
                }).build()
        )
        val db41 = helper41.writableDatabase

        // 1. Verify legacy record survived the table rebuild
        val cursor = db41.query("SELECT clientTransactionId, branchId, lastSequence, lastPaymentGlobalId FROM payment_sequences WHERE clientTransactionId = 'TX_POS_100'")
        assertTrue(cursor.moveToFirst())
        assertEquals("BRANCH_A", cursor.getString(1))
        assertEquals(3, cursor.getInt(2))
        assertEquals("PAY_100_3", cursor.getString(3))
        cursor.close()

        // 2. Verify composite PK: Same clientTransactionId for DIFFERENT branchId must succeed
        val cvDiffBranch = ContentValues().apply {
            put("clientTransactionId", "TX_POS_100")
            put("branchId", "BRANCH_B")
            put("lastSequence", 1)
            put("lastPaymentGlobalId", "PAY_B_100_1")
            put("updatedAt", 1700000001000L)
        }
        val rDiff = db41.insert("payment_sequences", SQLiteDatabase.CONFLICT_NONE, cvDiffBranch)
        assertTrue(rDiff > 0)

        // 3. Same clientTransactionId AND same branchId must fail with SQLiteConstraintException
        var dupFailed = false
        try {
            db41.insert("payment_sequences", SQLiteDatabase.CONFLICT_NONE, cvSeq)
        } catch (e: SQLiteConstraintException) {
            dupFailed = true
        }
        assertTrue("Duplicate composite key (branchId, clientTransactionId) must be rejected", dupFailed)

        db41.close()
        helper41.close()
    }

    @Test
    fun test07_DestructiveMigrationSafety_ProductionDatabaseFailsClosedWithoutDataLoss() {
        val dbName = "test_destructive_safety.db"
        context.deleteDatabase(dbName)

        // Create an arbitrary legacy database at version 1 with precious user data
        val helperV1 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE `legacy_precious_data` (`id` INTEGER PRIMARY KEY, `data` TEXT)")
                        db.execSQL("INSERT INTO `legacy_precious_data` VALUES (1, 'CRITICAL_OFFLINE_TRANSACTIONS')")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build()
        )
        val dbV1 = helperV1.writableDatabase
        dbV1.close()
        helperV1.close()

        // Attempting to open through production database configuration (without destructive fallback)
        // must throw IllegalStateException and NOT wipe the database!
        val productionBuilder = Room.databaseBuilder(
            context,
            PharmacyDatabase::class.java,
            dbName
        ).addMigrations(
            PharmacyDatabase.MIGRATION_11_12, PharmacyDatabase.MIGRATION_12_13, PharmacyDatabase.MIGRATION_13_14,
            PharmacyDatabase.MIGRATION_17_18, PharmacyDatabase.MIGRATION_22_23, PharmacyDatabase.MIGRATION_24_25,
            PharmacyDatabase.MIGRATION_25_26, PharmacyDatabase.MIGRATION_26_27, PharmacyDatabase.MIGRATION_27_28,
            PharmacyDatabase.MIGRATION_28_29, PharmacyDatabase.MIGRATION_29_30, PharmacyDatabase.MIGRATION_30_31,
            PharmacyDatabase.MIGRATION_31_32, PharmacyDatabase.MIGRATION_32_33, PharmacyDatabase.MIGRATION_33_34,
            PharmacyDatabase.MIGRATION_34_35, PharmacyDatabase.MIGRATION_35_36, PharmacyDatabase.MIGRATION_36_37,
            PharmacyDatabase.MIGRATION_37_38, PharmacyDatabase.MIGRATION_38_39, PharmacyDatabase.MIGRATION_39_40,
            PharmacyDatabase.MIGRATION_40_41, PharmacyDatabase.MIGRATION_41_42, PharmacyDatabase.MIGRATION_42_43,
            PharmacyDatabase.MIGRATION_43_44, PharmacyDatabase.MIGRATION_44_45, PharmacyDatabase.MIGRATION_45_46,
            PharmacyDatabase.MIGRATION_46_47, PharmacyDatabase.MIGRATION_47_48, PharmacyDatabase.MIGRATION_48_49,
            PharmacyDatabase.MIGRATION_49_50
        )
        val roomDb = productionBuilder.build()

        var caughtMigrationException = false
        try {
            roomDb.openHelper.writableDatabase
        } catch (e: Exception) {
            var cause: Throwable? = e
            while (cause != null) {
                if (cause is IllegalStateException && cause.message?.contains("A migration from 1 to") == true && cause.message?.contains("was required") == true) {
                    caughtMigrationException = true
                    break
                }
                cause = cause.cause
            }
        } finally {
            roomDb.close()
        }

        assertTrue("Opening a database without a valid migration path must fail closed", caughtMigrationException)

        // Inspect the physical database file to confirm the precious data was NOT destroyed
        val inspectHelper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build()
        )
        val inspectDb = inspectHelper.readableDatabase
        val cursor = inspectDb.query("SELECT data FROM legacy_precious_data WHERE id = 1")
        assertTrue("Legacy data table must still exist intact", cursor.moveToFirst())
        assertEquals("CRITICAL_OFFLINE_TRANSACTIONS", cursor.getString(0))
        cursor.close()
        inspectDb.close()
        inspectHelper.close()
    }

    @Test
    fun test08_PostMigrationDatabaseIntegrity_AllOperationsAndQueriesSucceedOnMigratedDatabase() {
        val dbName = "test_post_migration_integrity.db"
        context.deleteDatabase(dbName)

        // 1. Build schema directly via SQLite at v24 and seed data
        val helper24 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(24) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `inventory_items` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `name` TEXT NOT NULL,
                                `stockQuantity` INTEGER NOT NULL,
                                `minRequiredStock` INTEGER NOT NULL,
                                `price` REAL NOT NULL,
                                `category` TEXT NOT NULL,
                                `location` TEXT NOT NULL,
                                `dosageForm` TEXT NOT NULL,
                                `strength` TEXT NOT NULL,
                                `unit` TEXT NOT NULL,
                                `notes` TEXT NOT NULL,
                                `brand` TEXT NOT NULL DEFAULT '',
                                `salesStrategy` TEXT NOT NULL DEFAULT ''
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `inventory_batches` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `inventoryItemId` INTEGER NOT NULL,
                                `batchNumber` TEXT NOT NULL,
                                `expiryDate` INTEGER NOT NULL,
                                `quantity` INTEGER NOT NULL,
                                `price` REAL NOT NULL,
                                `dateReceived` INTEGER NOT NULL
                            )
                        """.trimIndent())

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

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `customers` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `name` TEXT NOT NULL,
                                `phoneNumber` TEXT NOT NULL,
                                `email` TEXT NOT NULL DEFAULT '',
                                `address` TEXT NOT NULL DEFAULT '',
                                `notes` TEXT NOT NULL DEFAULT '',
                                `createdAt` INTEGER NOT NULL DEFAULT 0
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `customer_medications` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `customerId` INTEGER NOT NULL,
                                `medicationName` TEXT NOT NULL,
                                `dosage` TEXT NOT NULL,
                                `frequency` TEXT NOT NULL,
                                `dateAdded` INTEGER NOT NULL DEFAULT 0
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `clinical_interventions` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `customerId` INTEGER NOT NULL,
                                `pharmacistName` TEXT NOT NULL,
                                `notes` TEXT NOT NULL,
                                `timestamp` INTEGER NOT NULL
                            )
                        """.trimIndent())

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
                                `receiptNumber` TEXT NOT NULL,
                                `timestamp` INTEGER NOT NULL,
                                `totalAmount` REAL NOT NULL,
                                `paymentMethod` TEXT NOT NULL,
                                `cashierName` TEXT NOT NULL,
                                `itemsJson` TEXT NOT NULL
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `outbound_sms_logs` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `recipientPhone` TEXT NOT NULL,
                                `recipientName` TEXT NOT NULL,
                                `messageBody` TEXT NOT NULL,
                                `sentAt` INTEGER NOT NULL,
                                `deliveryStatus` TEXT NOT NULL,
                                `errorMessage` TEXT,
                                `customerId` INTEGER,
                                `medicationSaleId` INTEGER,
                                `triggerSource` TEXT NOT NULL
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `prescription_volumes` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `dateString` TEXT NOT NULL,
                                `count` INTEGER NOT NULL,
                                `imageUri` TEXT
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `customer_alerts` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `customerId` INTEGER NOT NULL,
                                `title` TEXT NOT NULL,
                                `message` TEXT NOT NULL,
                                `status` TEXT NOT NULL,
                                `timestamp` INTEGER NOT NULL
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `ai_carousels` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `topicTitle` TEXT NOT NULL,
                                `caption` TEXT NOT NULL,
                                `createdAt` INTEGER NOT NULL,
                                `slidesJson` TEXT NOT NULL,
                                `visualTheme` TEXT NOT NULL
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `triage_conditions` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `name` TEXT NOT NULL,
                                `symptoms` TEXT NOT NULL,
                                `redFlags` TEXT NOT NULL,
                                `guidance` TEXT NOT NULL
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `rescue_listings` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `medicineName` TEXT NOT NULL,
                                `dosage` TEXT NOT NULL,
                                `quantity` INTEGER NOT NULL,
                                `expiryDate` TEXT NOT NULL,
                                `discountedPrice` REAL NOT NULL,
                                `pharmacyName` TEXT NOT NULL,
                                `status` TEXT NOT NULL
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `admin_audit_logs` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `timestamp` INTEGER NOT NULL,
                                `adminUid` TEXT NOT NULL,
                                `action` TEXT NOT NULL,
                                `targetCollection` TEXT NOT NULL,
                                `targetDocumentId` TEXT NOT NULL,
                                `ipAddress` TEXT NOT NULL,
                                `previousValue` TEXT,
                                `newValue` TEXT,
                                `status` TEXT NOT NULL
                            )
                        """.trimIndent())

                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS `expiry_alert_claims` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `alertId` TEXT NOT NULL,
                                `claimedByUid` TEXT NOT NULL,
                                `claimedByName` TEXT NOT NULL,
                                `claimedAt` INTEGER NOT NULL,
                                `status` TEXT NOT NULL
                            )
                        """.trimIndent())
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build()
        )
        val db24 = helper24.writableDatabase

        // Seed initial records at v24
        val cvItem = ContentValues().apply {
            put("name", "Metformin 500mg")
            put("stockQuantity", 200)
            put("minRequiredStock", 30)
            put("price", 12.0)
            put("category", "Antidiabetic")
            put("location", "Shelf C")
            put("dosageForm", "Tablet")
            put("strength", "500mg")
            put("unit", "box")
            put("notes", "Regular")
        }
        val itemId = db24.insert("inventory_items", SQLiteDatabase.CONFLICT_NONE, cvItem)

        val cvBatch = ContentValues().apply {
            put("inventoryItemId", itemId)
            put("batchNumber", "MET-2026-A")
            put("expiryDate", 1790000000000L)
            put("quantity", 200)
            put("price", 9.0)
            put("dateReceived", 1715000000000L)
        }
        val batchId = db24.insert("inventory_batches", SQLiteDatabase.CONFLICT_NONE, cvBatch)

        val cvCust = ContentValues().apply {
            put("name", "Babafemi Ogundipe")
            put("phoneNumber", "+2348022223333")
            put("email", "babafemi@example.com")
            put("address", "Ikeja GRA, Lagos")
            put("notes", "Hypertension & Diabetes patient")
            put("createdAt", 1710000000000L)
        }
        val custId = db24.insert("customers", SQLiteDatabase.CONFLICT_NONE, cvCust)

        val cvCm = ContentValues().apply {
            put("customerId", custId)
            put("medicationName", "Metformin 500mg")
            put("dosage", "500mg")
            put("frequency", "BID")
            put("dateAdded", 1711000000000L)
        }
        db24.insert("customer_medications", SQLiteDatabase.CONFLICT_NONE, cvCm)

        db24.close()
        helper24.close()

        // 2. Upgrade through migration chain to version 50
        val helper50 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(50) {
                    override fun onCreate(db: SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        PharmacyDatabase.MIGRATION_24_25.migrate(db)
                        PharmacyDatabase.MIGRATION_25_26.migrate(db)
                        PharmacyDatabase.MIGRATION_26_27.migrate(db)
                        PharmacyDatabase.MIGRATION_27_28.migrate(db)
                        PharmacyDatabase.MIGRATION_28_29.migrate(db)
                        PharmacyDatabase.MIGRATION_29_30.migrate(db)
                        PharmacyDatabase.MIGRATION_30_31.migrate(db)
                        PharmacyDatabase.MIGRATION_31_32.migrate(db)

                        db.execSQL("UPDATE inventory_items SET branchId = 'BRANCH_IKEJA_01' WHERE branchId = '' OR branchId IS NULL")

                        PharmacyDatabase.MIGRATION_32_33.migrate(db)
                        PharmacyDatabase.MIGRATION_33_34.migrate(db)
                        PharmacyDatabase.MIGRATION_34_35.migrate(db)
                        PharmacyDatabase.MIGRATION_35_36.migrate(db)
                        PharmacyDatabase.MIGRATION_36_37.migrate(db)
                        PharmacyDatabase.MIGRATION_37_38.migrate(db)
                        PharmacyDatabase.MIGRATION_38_39.migrate(db)
                        PharmacyDatabase.MIGRATION_39_40.migrate(db)
                        PharmacyDatabase.MIGRATION_40_41.migrate(db)
                        PharmacyDatabase.MIGRATION_41_42.migrate(db)
                        PharmacyDatabase.MIGRATION_42_43.migrate(db)
                        PharmacyDatabase.MIGRATION_43_44.migrate(db)
                        PharmacyDatabase.MIGRATION_44_45.migrate(db)
                        PharmacyDatabase.MIGRATION_45_46.migrate(db)
                        PharmacyDatabase.MIGRATION_46_47.migrate(db)
                        PharmacyDatabase.MIGRATION_47_48.migrate(db)
                        PharmacyDatabase.MIGRATION_48_49.migrate(db)
                        PharmacyDatabase.MIGRATION_49_50.migrate(db)
                    }
                }).build()
        )
        val db50 = helper50.writableDatabase

        // 3. Post-Migration Verification: Relational Queries on Migrated Data
        val joinCursor = db50.query("""
            SELECT i.name, i.branchId, b.batchNumber, b.costPrice, b.status, b.globalId
            FROM inventory_items i
            INNER JOIN inventory_batches b ON i.id = b.inventoryItemId
            WHERE i.id = ?
        """.trimIndent(), arrayOf(itemId))
        assertTrue("Migrated relational join must return matching batch", joinCursor.moveToFirst())
        assertEquals("Metformin 500mg", joinCursor.getString(0))
        assertEquals("BRANCH_IKEJA_01", joinCursor.getString(1))
        assertEquals("MET-2026-A", joinCursor.getString(2))
        assertEquals(9.0, joinCursor.getDouble(3), 0.001)
        assertEquals("ACTIVE", joinCursor.getString(4))
        assertEquals("BATCH_MIGRATED_$batchId", joinCursor.getString(5))
        joinCursor.close()

        // 4. Post-Migration Mutation: Perform POS Dispense and Ledger Recording
        val cvNewSale = ContentValues().apply {
            put("productName", "Metformin 500mg")
            put("brand", "")
            put("genericName", "Metformin")
            put("category", "Antidiabetic")
            put("quantitySold", 10)
            put("dateSold", System.currentTimeMillis())
            put("pharmacyNode", "POS_COUNTER_1")
            put("patientAge", 55)
            put("patientGender", "Male")
            put("patientState", "Lagos")
            put("patientLga", "Ikeja")
            put("patientCity", "Ikeja")
            put("salePrice", 120.0)
            put("batchNumber", "MET-2026-A")
            put("clientTransactionId", "TX_POST_MIG_SALE_101")
            put("branchId", "BRANCH_IKEJA_01")
            put("originatingUserUid", "USER_CLERK_1")
        }
        val saleRowId = db50.insert("medication_sales", SQLiteDatabase.CONFLICT_NONE, cvNewSale)
        assertTrue("New medication sale on migrated schema must succeed", saleRowId > 0)

        // Decrement stock quantity on migrated inventory item
        db50.execSQL("UPDATE inventory_items SET stockQuantity = stockQuantity - 10 WHERE id = ?", arrayOf(itemId))
        val stockCursor = db50.query("SELECT stockQuantity FROM inventory_items WHERE id = ?", arrayOf(itemId))
        assertTrue(stockCursor.moveToFirst())
        assertEquals(190, stockCursor.getInt(0))
        stockCursor.close()

        // Insert inventory ledger entry
        val cvLedger = ContentValues().apply {
            put("globalId", "LEDGER_SALE_101")
            put("inventoryItemId", itemId)
            put("itemName", "Metformin 500mg")
            put("batchNumber", "MET-2026-A")
            put("transactionType", "DISPENSE")
            put("debitAccount", "COGS")
            put("creditAccount", "INVENTORY")
            put("quantity", 10)
            put("unitPrice", 12.0)
            put("totalValue", 120.0)
            put("referenceId", "REF_TX_POST_MIG_101")
            put("actorName", "Clerk 1")
            put("notes", "Routine dispense")
            put("timestamp", System.currentTimeMillis())
            put("syncStatus", "PENDING")
            put("branchId", "BRANCH_IKEJA_01")
        }
        val ledgerRowId = db50.insert("inventory_ledger_entries", SQLiteDatabase.CONFLICT_NONE, cvLedger)
        assertTrue("Ledger insertion on migrated table must succeed", ledgerRowId > 0)

        // Insert outbox record for the sale
        val cvOutbox = ContentValues().apply {
            put("outboxId", "OUTBOX_SALE_101")
            put("branchId", "BRANCH_IKEJA_01")
            put("entityType", "SALE")
            put("entityId", saleRowId.toString())
            put("operationType", "INSERT")
            put("payloadJson", "{\"saleId\": $saleRowId}")
            put("createdAt", System.currentTimeMillis())
            put("retryCount", 0)
            put("lastAttemptAt", 0L)
            put("status", "PENDING")
            put("clientTransactionId", "TX_POST_MIG_SALE_101")
            put("originatingUserUid", "USER_CLERK_1")
        }
        val outboxRowId = db50.insert("sync_outbox", SQLiteDatabase.CONFLICT_NONE, cvOutbox)
        assertTrue("Outbox insertion on migrated table must succeed", outboxRowId > 0)

        // Verify that trying to insert duplicate outbox with same clientTransactionId and entityType throws constraint error
        var duplicateCaught = false
        try {
            val cvOutboxDup = ContentValues(cvOutbox).apply {
                put("outboxId", "OUTBOX_SALE_102_DUP")
            }
            db50.insert("sync_outbox", SQLiteDatabase.CONFLICT_NONE, cvOutboxDup)
        } catch (e: SQLiteConstraintException) {
            duplicateCaught = true
        }
        assertTrue("Unique constraint on sync_outbox must be active after migration", duplicateCaught)

        db50.close()
        helper50.close()
    }

    @Test
    fun test09_HistoricalMigrationGraph_CertifyDiscontinuousLegacyGapsFailClosed_14to17_18to22_23to24() {
        val allMigrations = arrayOf(
            PharmacyDatabase.MIGRATION_11_12, PharmacyDatabase.MIGRATION_12_13, PharmacyDatabase.MIGRATION_13_14,
            PharmacyDatabase.MIGRATION_17_18, PharmacyDatabase.MIGRATION_22_23, PharmacyDatabase.MIGRATION_24_25,
            PharmacyDatabase.MIGRATION_25_26, PharmacyDatabase.MIGRATION_26_27, PharmacyDatabase.MIGRATION_27_28,
            PharmacyDatabase.MIGRATION_28_29, PharmacyDatabase.MIGRATION_29_30, PharmacyDatabase.MIGRATION_30_31,
            PharmacyDatabase.MIGRATION_31_32, PharmacyDatabase.MIGRATION_32_33, PharmacyDatabase.MIGRATION_33_34,
            PharmacyDatabase.MIGRATION_34_35, PharmacyDatabase.MIGRATION_35_36, PharmacyDatabase.MIGRATION_36_37,
            PharmacyDatabase.MIGRATION_37_38, PharmacyDatabase.MIGRATION_38_39, PharmacyDatabase.MIGRATION_39_40,
            PharmacyDatabase.MIGRATION_40_41, PharmacyDatabase.MIGRATION_41_42, PharmacyDatabase.MIGRATION_42_43,
            PharmacyDatabase.MIGRATION_43_44, PharmacyDatabase.MIGRATION_44_45, PharmacyDatabase.MIGRATION_45_46,
            PharmacyDatabase.MIGRATION_46_47, PharmacyDatabase.MIGRATION_47_48, PharmacyDatabase.MIGRATION_48_49,
            PharmacyDatabase.MIGRATION_49_50
        )

        // 1. Synthetic Version 14 database: gap 14->17 / 14->50
        val dbName14 = "test_gap_14_to_17.db"
        context.deleteDatabase(dbName14)
        val helper14 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName14)
                .callback(object : SupportSQLiteOpenHelper.Callback(14) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE `legacy_v14_data` (`id` INTEGER PRIMARY KEY, `info` TEXT)")
                        db.execSQL("INSERT INTO `legacy_v14_data` VALUES (1, 'V14_PERSISTENT_PAYLOAD')")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build()
        )
        val db14 = helper14.writableDatabase
        db14.close()
        helper14.close()

        val roomDb14 = Room.databaseBuilder(context, PharmacyDatabase::class.java, dbName14)
            .addMigrations(*allMigrations)
            .build()

        var caught14 = false
        try {
            roomDb14.openHelper.writableDatabase
        } catch (e: Exception) {
            var cause: Throwable? = e
            while (cause != null) {
                if (cause is IllegalStateException && cause.message?.contains("A migration from 14 to") == true && cause.message?.contains("was required but not found") == true) {
                    caught14 = true
                    break
                }
                cause = cause.cause
            }
        } finally {
            roomDb14.close()
        }
        assertTrue("Attempting to migrate unsupported version 14 must fail closed without wiping", caught14)

        // Verify v14 payload is not destroyed
        val inspectHelper14 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName14)
                .callback(object : SupportSQLiteOpenHelper.Callback(14) {
                    override fun onCreate(db: SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build()
        )
        val inspectDb14 = inspectHelper14.readableDatabase
        val cursor14 = inspectDb14.query("SELECT info FROM legacy_v14_data WHERE id = 1")
        assertTrue("Legacy v14 table must remain untouched", cursor14.moveToFirst())
        assertEquals("V14_PERSISTENT_PAYLOAD", cursor14.getString(0))
        cursor14.close()
        inspectDb14.close()
        inspectHelper14.close()

        // 2. Synthetic Version 18 database: gap 18->22 / 18->50
        val dbName18 = "test_gap_18_to_22.db"
        context.deleteDatabase(dbName18)
        val helper18 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName18)
                .callback(object : SupportSQLiteOpenHelper.Callback(18) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE `legacy_v18_data` (`id` INTEGER PRIMARY KEY, `info` TEXT)")
                        db.execSQL("INSERT INTO `legacy_v18_data` VALUES (1, 'V18_PERSISTENT_PAYLOAD')")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build()
        )
        val db18 = helper18.writableDatabase
        db18.close()
        helper18.close()

        val roomDb18 = Room.databaseBuilder(context, PharmacyDatabase::class.java, dbName18)
            .addMigrations(*allMigrations)
            .build()

        var caught18 = false
        try {
            roomDb18.openHelper.writableDatabase
        } catch (e: Exception) {
            var cause: Throwable? = e
            while (cause != null) {
                if (cause is IllegalStateException && cause.message?.contains("A migration from 18 to") == true && cause.message?.contains("was required but not found") == true) {
                    caught18 = true
                    break
                }
                cause = cause.cause
            }
        } finally {
            roomDb18.close()
        }
        assertTrue("Attempting to migrate unsupported version 18 must fail closed without wiping", caught18)

        // Verify v18 payload is not destroyed
        val inspectHelper18 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName18)
                .callback(object : SupportSQLiteOpenHelper.Callback(18) {
                    override fun onCreate(db: SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build()
        )
        val inspectDb18 = inspectHelper18.readableDatabase
        val cursor18 = inspectDb18.query("SELECT info FROM legacy_v18_data WHERE id = 1")
        assertTrue("Legacy v18 table must remain untouched", cursor18.moveToFirst())
        assertEquals("V18_PERSISTENT_PAYLOAD", cursor18.getString(0))
        cursor18.close()
        inspectDb18.close()
        inspectHelper18.close()

        // 3. Synthetic Version 23 database: gap 23->24 / 23->50
        val dbName23 = "test_gap_23_to_24.db"
        context.deleteDatabase(dbName23)
        val helper23 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName23)
                .callback(object : SupportSQLiteOpenHelper.Callback(23) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE `legacy_v23_data` (`id` INTEGER PRIMARY KEY, `info` TEXT)")
                        db.execSQL("INSERT INTO `legacy_v23_data` VALUES (1, 'V23_PERSISTENT_PAYLOAD')")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build()
        )
        val db23 = helper23.writableDatabase
        db23.close()
        helper23.close()

        val roomDb23 = Room.databaseBuilder(context, PharmacyDatabase::class.java, dbName23)
            .addMigrations(*allMigrations)
            .build()

        var caught23 = false
        try {
            roomDb23.openHelper.writableDatabase
        } catch (e: Exception) {
            var cause: Throwable? = e
            while (cause != null) {
                if (cause is IllegalStateException && cause.message?.contains("A migration from 23 to") == true && cause.message?.contains("was required but not found") == true) {
                    caught23 = true
                    break
                }
                cause = cause.cause
            }
        } finally {
            roomDb23.close()
        }
        assertTrue("Attempting to migrate unsupported version 23 must fail closed without wiping", caught23)

        // Verify v23 payload is not destroyed
        val inspectHelper23 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName23)
                .callback(object : SupportSQLiteOpenHelper.Callback(23) {
                    override fun onCreate(db: SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build()
        )
        val inspectDb23 = inspectHelper23.readableDatabase
        val cursor23 = inspectDb23.query("SELECT info FROM legacy_v23_data WHERE id = 1")
        assertTrue("Legacy v23 table must remain untouched", cursor23.moveToFirst())
        assertEquals("V23_PERSISTENT_PAYLOAD", cursor23.getString(0))
        cursor23.close()
        inspectDb23.close()
        inspectHelper23.close()

        // 4. Verify contiguous migration path existence from Version 24 to 50
        val contiguousMigrations = (24 until 50).map { fromVer ->
            val toVer = fromVer + 1
            val found = allMigrations.any { it.startVersion == fromVer && it.endVersion == toVer }
            assertTrue("Contiguous migration $fromVer -> $toVer must exist in production migration graph", found)
            fromVer to toVer
        }
        assertEquals("Exactly 26 contiguous migrations must span from Version 24 to Version 50", 26, contiguousMigrations.size)
    }
}
