package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        InventoryItem::class,
        DailyPrescriptionVolume::class,
        CustomerAlert::class,
        Customer::class,
        CustomerMedication::class,
        ClinicalIntervention::class,
        Receipt::class,
        OperationTask::class,
        MedicationSale::class,
        RescueListing::class,
        RescueCustody::class,
        AdminAuditLog::class,
        InventoryBatch::class,
        OutboundSmsLog::class,
        ExpiryAlertClaim::class,
        Organization::class,
        User::class,
        UserBranchAccess::class,
        CustomerBranch::class,
        InventoryLedgerEntry::class,
        com.example.data.sync.SyncOutboxRecord::class,
        SaleTransaction::class,
        SaleLineItem::class,
        SaleLineBatchAllocation::class,
        PaymentTransaction::class,
        PaymentSequence::class,
        Supplier::class,
        PurchaseOrder::class,
        PurchaseOrderLine::class,
        PurchaseReceiptRecord::class,
        AppNotification::class,
        EngagementRecord::class,
        DispenseSession::class,
        DispenseItem::class,
        DispenseActivity::class,
        LaboratoryReport::class,
        LaboratoryResult::class,
        LaboratoryAuditEvent::class
    ],
    version = 83,
    exportSchema = false
)
abstract class PharmacyDatabase : RoomDatabase() {
    abstract fun pharmacyDao(): PharmacyDao

    fun ensureNonblankUniqueIndexes() {
        createNonblankUniqueIndexes(openHelper.writableDatabase)
    }

    companion object {
        @Volatile
        private var INSTANCE: PharmacyDatabase? = null

        val MIGRATION_78_79 = object : Migration(78, 79) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE operations_tasks ADD COLUMN verifiedCountedQuantity INTEGER")
                database.execSQL("ALTER TABLE operations_tasks ADD COLUMN verifiedSystemQuantity INTEGER")
                database.execSQL("ALTER TABLE operations_tasks ADD COLUMN verifiedStockVariance INTEGER")
            }
        }

        val MIGRATION_79_80 = object : Migration(79, 80) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE inventory_items ADD COLUMN lastPriceVerifiedAt INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE inventory_items ADD COLUMN priceReviewIntervalDays INTEGER NOT NULL DEFAULT 90")
            }
        }

        val MIGRATION_81_82 = object : Migration(81, 82) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE inventory_items ADD COLUMN prescriptionStatus TEXT NOT NULL DEFAULT 'UNCLASSIFIED'")
            }
        }

        val MIGRATION_82_83 = object : Migration(82, 83) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE operations_tasks ADD COLUMN verifiedBatchCountsJson TEXT")
            }
        }

        val MIGRATION_80_81 = object : Migration(80, 81) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE inventory_items ADD COLUMN replenishmentIntent TEXT NOT NULL DEFAULT 'AUTO'")
            }
        }

        val MIGRATION_77_78 = object : Migration(77, 78) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Patient links are nullable: historical tasks remain intentionally unlinked.
                // Never infer a patient from verificationCustomerName or a device-local ID.
                database.execSQL("ALTER TABLE operations_tasks ADD COLUMN patientId INTEGER")
                database.execSQL("ALTER TABLE operations_tasks ADD COLUMN patientGlobalId TEXT")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_operations_tasks_patientGlobalId` ON `operations_tasks` (`patientGlobalId`)")
            }
        }

        val MIGRATION_76_77 = object : Migration(76, 77) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE customer_medications ADD COLUMN customerGlobalId TEXT NOT NULL DEFAULT ''")
                // Backfill only from the exact local customer relation already stored on this device.
                database.execSQL("""
                    UPDATE customer_medications
                    SET customerGlobalId = COALESCE(
                        (SELECT customers.globalId FROM customers WHERE customers.id = customer_medications.customerId),
                        ''
                    )
                    WHERE customerGlobalId = ''
                """.trimIndent())
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE inventory_items ADD COLUMN brand TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("CREATE TABLE IF NOT EXISTS `ai_carousels` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `topicTitle` TEXT NOT NULL, `caption` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `slidesJson` TEXT NOT NULL, `visualTheme` TEXT NOT NULL)")
            }
        }

        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE inventory_items ADD COLUMN salesStrategy TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Safely add the nullable imageUri column to prescription_volumes table to maintain patient volume data integrity
                database.execSQL("ALTER TABLE prescription_volumes ADD COLUMN imageUri TEXT")
            }
        }

        val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE customer_medications ADD COLUMN dateAdded INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_24_25 = object : Migration(24, 25) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_operations_tasks_isCompleted` ON `operations_tasks` (`isCompleted`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_operations_tasks_createdAt` ON `operations_tasks` (`createdAt`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_operations_tasks_category` ON `operations_tasks` (`category`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_operations_tasks_assignedToUid` ON `operations_tasks` (`assignedToUid`)")
            }
        }

        val MIGRATION_25_26 = object : Migration(25, 26) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE inventory_items ADD COLUMN lastReconciledAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_26_27 = object : Migration(26, 27) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE outbound_sms_logs ADD COLUMN channel TEXT NOT NULL DEFAULT 'SMS'")
                database.execSQL("ALTER TABLE outbound_sms_logs ADD COLUMN messageType TEXT NOT NULL DEFAULT 'General'")
                database.execSQL("ALTER TABLE outbound_sms_logs ADD COLUMN twilioSid TEXT")
                database.execSQL("ALTER TABLE outbound_sms_logs ADD COLUMN costEstimate TEXT NOT NULL DEFAULT '$0.0075'")
            }
        }

        val MIGRATION_27_28 = object : Migration(27, 28) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE inventory_items ADD COLUMN isFastMoving INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE inventory_items ADD COLUMN globalId TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE inventory_items ADD COLUMN syncStatus TEXT NOT NULL DEFAULT 'SYNCED'")
            }
        }

        val MIGRATION_28_29 = object : Migration(28, 29) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Item 3: Multi-Branch Identity & Tenancy
                database.execSQL("CREATE TABLE IF NOT EXISTS `organizations` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `globalId` TEXT NOT NULL, `name` TEXT NOT NULL, `code` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)")
                database.execSQL("CREATE TABLE IF NOT EXISTS `users` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `globalId` TEXT NOT NULL, `fullName` TEXT NOT NULL, `phoneNumber` TEXT NOT NULL, `passwordHash` TEXT NOT NULL, `role` TEXT NOT NULL, `isActive` INTEGER NOT NULL, `lastLoginAt` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)")
                database.execSQL("CREATE TABLE IF NOT EXISTS `user_branch_access` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `userId` INTEGER NOT NULL, `branchId` TEXT NOT NULL, `isPrimary` INTEGER NOT NULL, `grantedAt` INTEGER NOT NULL)")

                // Item 4: Canonical Patient Care & Customer Branch
                database.execSQL("CREATE TABLE IF NOT EXISTS `customer_branches` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `customerId` INTEGER NOT NULL, `branchId` TEXT NOT NULL, `firstSeenAt` INTEGER NOT NULL, `lastInteractionAt` INTEGER NOT NULL)")
                database.execSQL("ALTER TABLE customers ADD COLUMN globalId TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE customers ADD COLUMN allergies TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE customers ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE customers ADD COLUMN lastInteractionAt INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE customer_medications ADD COLUMN canonicalProductId TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_29_30 = object : Migration(29, 30) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("CREATE TABLE IF NOT EXISTS `inventory_ledger_entries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `globalId` TEXT NOT NULL, `inventoryItemId` INTEGER NOT NULL, `itemName` TEXT NOT NULL, `batchNumber` TEXT NOT NULL, `transactionType` TEXT NOT NULL, `debitAccount` TEXT NOT NULL, `creditAccount` TEXT NOT NULL, `quantity` INTEGER NOT NULL, `unitPrice` REAL NOT NULL, `totalValue` REAL NOT NULL, `referenceId` TEXT NOT NULL, `actorName` TEXT NOT NULL, `notes` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, `syncStatus` TEXT NOT NULL)")
            }
        }

        val MIGRATION_30_31 = object : Migration(30, 31) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE medication_sales ADD COLUMN clientTransactionId TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE medication_sales ADD COLUMN branchId TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_31_32 = object : Migration(31, 32) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE customers ADD COLUMN branchId TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE customers ADD COLUMN originatingUserUid TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE customer_medications ADD COLUMN branchId TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE customer_medications ADD COLUMN originatingUserUid TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE clinical_interventions ADD COLUMN branchId TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE clinical_interventions ADD COLUMN originatingUserUid TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE inventory_items ADD COLUMN branchId TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE inventory_items ADD COLUMN originatingUserUid TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE medication_sales ADD COLUMN originatingUserUid TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_32_33 = object : Migration(32, 33) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE operations_tasks ADD COLUMN branchId TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE operations_tasks ADD COLUMN originatingUserUid TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE receipts ADD COLUMN branchId TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE receipts ADD COLUMN originatingUserUid TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_33_34 = object : Migration(33, 34) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_outbox` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`outboxId` TEXT NOT NULL, " +
                    "`branchId` TEXT NOT NULL, " +
                    "`entityType` TEXT NOT NULL, " +
                    "`entityId` TEXT NOT NULL, " +
                    "`operationType` TEXT NOT NULL, " +
                    "`payloadJson` TEXT NOT NULL, " +
                    "`createdAt` INTEGER NOT NULL, " +
                    "`retryCount` INTEGER NOT NULL, " +
                    "`lastAttemptAt` INTEGER NOT NULL, " +
                    "`status` TEXT NOT NULL, " +
                    "`clientTransactionId` TEXT NOT NULL, " +
                    "`originatingUserUid` TEXT NOT NULL, " +
                    "`errorMessage` TEXT)"
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_outbox_branchId` ON `sync_outbox` (`branchId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_outbox_status` ON `sync_outbox` (`status`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_outbox_clientTransactionId` ON `sync_outbox` (`clientTransactionId`)")

                database.execSQL("ALTER TABLE `inventory_ledger_entries` ADD COLUMN `branchId` TEXT NOT NULL DEFAULT ''")

                database.execSQL("UPDATE `medication_sales` SET `clientTransactionId` = 'LEGACY_SALE_' || `id` WHERE `clientTransactionId` = '' OR `clientTransactionId` IS NULL")
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_medication_sales_clientTransactionId` ON `medication_sales` (`clientTransactionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_medication_sales_branchId` ON `medication_sales` (`branchId`)")
            }
        }

        val MIGRATION_34_35 = object : Migration(34, 35) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE operations_tasks ADD COLUMN inventoryItemId INTEGER DEFAULT NULL")
                database.execSQL("ALTER TABLE operations_tasks ADD COLUMN taskType TEXT DEFAULT NULL")
                database.execSQL("ALTER TABLE operations_tasks ADD COLUMN dueTimestamp INTEGER DEFAULT NULL")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_operations_tasks_branchId` ON `operations_tasks` (`branchId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_operations_tasks_inventoryItemId` ON `operations_tasks` (`inventoryItemId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_operations_tasks_taskType` ON `operations_tasks` (`taskType`)")
            }
        }

        val MIGRATION_35_36 = object : Migration(35, 36) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE inventory_batches ADD COLUMN costPrice REAL NOT NULL DEFAULT 0.0")
                database.execSQL("ALTER TABLE inventory_batches ADD COLUMN receivedAt INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE inventory_batches ADD COLUMN status TEXT NOT NULL DEFAULT 'ACTIVE'")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_batches_inventoryItemId` ON `inventory_batches` (`inventoryItemId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_batches_batchNumber` ON `inventory_batches` (`batchNumber`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_batches_status` ON `inventory_batches` (`status`)")
                database.execSQL("UPDATE inventory_batches SET costPrice = price WHERE costPrice = 0.0 AND price > 0.0")
                database.execSQL("UPDATE inventory_batches SET receivedAt = dateReceived WHERE receivedAt = 0 AND dateReceived > 0")
            }
        }

        val MIGRATION_36_37 = object : Migration(36, 37) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE inventory_batches ADD COLUMN branchId TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE inventory_batches ADD COLUMN version INTEGER NOT NULL DEFAULT 1")
                database.execSQL("ALTER TABLE inventory_batches ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE inventory_batches ADD COLUMN originatingUserUid TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE inventory_batches ADD COLUMN globalId TEXT NOT NULL DEFAULT ''")

                // Tenancy validation: Ensure no legacy batch has missing parent item or blank branchId
                val cursor = database.query("SELECT COUNT(*) FROM inventory_batches WHERE inventoryItemId NOT IN (SELECT id FROM inventory_items WHERE branchId IS NOT NULL AND branchId != '')")
                var unownedCount = 0
                if (cursor.moveToFirst()) {
                    unownedCount = cursor.getInt(0)
                }
                cursor.close()
                if (unownedCount > 0) {
                    throw IllegalStateException("Migration 36->37 failed: Found $unownedCount legacy inventory_batches whose parent inventory item is missing or has blank branchId. Tenancy cannot be established without fabrication.")
                }

                // Deterministic lineage & identity population during migration
                database.execSQL(
                    "UPDATE inventory_batches SET " +
                    "branchId = (SELECT branchId FROM inventory_items WHERE inventory_items.id = inventory_batches.inventoryItemId), " +
                    "version = CASE WHEN version <= 0 THEN 1 ELSE version END, " +
                    "originatingUserUid = CASE WHEN originatingUserUid = '' OR originatingUserUid IS NULL THEN 'SYSTEM_MIGRATION' ELSE originatingUserUid END, " +
                    "updatedAt = CASE WHEN updatedAt <= 0 THEN COALESCE(NULLIF(receivedAt, 0), NULLIF(dateReceived, 0), 1700000000000) ELSE updatedAt END, " +
                    "globalId = CASE WHEN globalId = '' OR globalId IS NULL THEN 'BATCH_MIGRATED_' || id ELSE globalId END"
                )

                database.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_batches_branchId` ON `inventory_batches` (`branchId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_batches_globalId` ON `inventory_batches` (`globalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_batches_branchId_globalId` ON `inventory_batches` (`branchId`, `globalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_batches_branchId_inventoryItemId` ON `inventory_batches` (`branchId`, `inventoryItemId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_batches_branchId_inventoryItemId_batchNumber` ON `inventory_batches` (`branchId`, `inventoryItemId`, `batchNumber`)")
            }
        }

        val MIGRATION_37_38 = object : Migration(37, 38) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE `receipts` ADD COLUMN `clientTransactionId` TEXT NOT NULL DEFAULT ''")

                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS `sale_transactions` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `clientTransactionId` TEXT NOT NULL,
                        `branchId` TEXT NOT NULL,
                        `customerId` INTEGER,
                        `customerNameSnapshot` TEXT NOT NULL DEFAULT '',
                        `createdAt` INTEGER NOT NULL,
                        `completedAt` INTEGER NOT NULL,
                        `subtotal` REAL NOT NULL DEFAULT 0.0,
                        `discountTotal` REAL NOT NULL DEFAULT 0.0,
                        `deliveryFee` REAL NOT NULL DEFAULT 0.0,
                        `taxTotal` REAL NOT NULL DEFAULT 0.0,
                        `grandTotal` REAL NOT NULL DEFAULT 0.0,
                        `paymentMethod` TEXT NOT NULL DEFAULT 'Cash',
                        `paymentStatus` TEXT NOT NULL DEFAULT 'Paid',
                        `status` TEXT NOT NULL DEFAULT 'COMPLETED',
                        `overrideReason` TEXT,
                        `prescribingDoctor` TEXT,
                        `prescriptionRef` TEXT,
                        `originatingUserUid` TEXT NOT NULL DEFAULT '',
                        `version` INTEGER NOT NULL DEFAULT 1
                    )
                """.trimIndent())

                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_sale_transactions_clientTransactionId` ON `sale_transactions` (`clientTransactionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_transactions_branchId` ON `sale_transactions` (`branchId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_transactions_customerId` ON `sale_transactions` (`customerId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_transactions_createdAt` ON `sale_transactions` (`createdAt`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_transactions_branchId_createdAt` ON `sale_transactions` (`branchId`, `createdAt`)")

                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS `sale_line_items` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `saleTransactionId` INTEGER NOT NULL,
                        `clientTransactionId` TEXT NOT NULL DEFAULT '',
                        `inventoryItemId` INTEGER NOT NULL,
                        `productNameSnapshot` TEXT NOT NULL DEFAULT '',
                        `quantity` INTEGER NOT NULL,
                        `unitPrice` REAL NOT NULL,
                        `unitCost` REAL NOT NULL,
                        `discount` REAL NOT NULL DEFAULT 0.0,
                        `lineTotal` REAL NOT NULL,
                        `branchId` TEXT NOT NULL DEFAULT '',
                        `version` INTEGER NOT NULL DEFAULT 1
                    )
                """.trimIndent())

                database.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_line_items_saleTransactionId` ON `sale_line_items` (`saleTransactionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_line_items_clientTransactionId` ON `sale_line_items` (`clientTransactionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_line_items_inventoryItemId` ON `sale_line_items` (`inventoryItemId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_line_items_branchId` ON `sale_line_items` (`branchId`)")

                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS `sale_line_batch_allocations` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `saleLineItemId` INTEGER NOT NULL,
                        `clientTransactionId` TEXT NOT NULL DEFAULT '',
                        `inventoryItemId` INTEGER NOT NULL,
                        `inventoryBatchId` INTEGER NOT NULL,
                        `batchGlobalId` TEXT NOT NULL,
                        `batchNumberSnapshot` TEXT NOT NULL DEFAULT '',
                        `quantity` INTEGER NOT NULL,
                        `unitCost` REAL NOT NULL,
                        `branchId` TEXT NOT NULL DEFAULT ''
                    )
                """.trimIndent())

                database.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_line_batch_allocations_saleLineItemId` ON `sale_line_batch_allocations` (`saleLineItemId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_line_batch_allocations_clientTransactionId` ON `sale_line_batch_allocations` (`clientTransactionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_line_batch_allocations_inventoryItemId` ON `sale_line_batch_allocations` (`inventoryItemId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_line_batch_allocations_inventoryBatchId` ON `sale_line_batch_allocations` (`inventoryBatchId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_line_batch_allocations_batchGlobalId` ON `sale_line_batch_allocations` (`batchGlobalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_line_batch_allocations_branchId` ON `sale_line_batch_allocations` (`branchId`)")
            }
        }

        val MIGRATION_38_39 = object : Migration(38, 39) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS `payment_transactions` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `paymentGlobalId` TEXT NOT NULL,
                        `clientTransactionId` TEXT NOT NULL,
                        `branchId` TEXT NOT NULL,
                        `customerId` INTEGER,
                        `customerNameSnapshot` TEXT NOT NULL DEFAULT '',
                        `amount` REAL NOT NULL,
                        `paymentMethod` TEXT NOT NULL DEFAULT 'Cash',
                        `transactionType` TEXT NOT NULL DEFAULT 'PAYMENT',
                        `timestamp` INTEGER NOT NULL,
                        `notes` TEXT NOT NULL DEFAULT '',
                        `originatingUserUid` TEXT NOT NULL,
                        `version` INTEGER NOT NULL DEFAULT 1
                    )
                """.trimIndent())

                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_payment_transactions_paymentGlobalId` ON `payment_transactions` (`paymentGlobalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_payment_transactions_clientTransactionId` ON `payment_transactions` (`clientTransactionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_payment_transactions_branchId` ON `payment_transactions` (`branchId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_payment_transactions_customerId` ON `payment_transactions` (`customerId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_payment_transactions_timestamp` ON `payment_transactions` (`timestamp`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_payment_transactions_branchId_timestamp` ON `payment_transactions` (`branchId`, `timestamp`)")
            }
        }

        val MIGRATION_39_40 = object : Migration(39, 40) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS `payment_sequences` (
                        `clientTransactionId` TEXT PRIMARY KEY NOT NULL,
                        `branchId` TEXT NOT NULL,
                        `lastSequence` INTEGER NOT NULL DEFAULT 0,
                        `lastPaymentGlobalId` TEXT NOT NULL DEFAULT '',
                        `updatedAt` INTEGER NOT NULL DEFAULT 0
                    )
                """.trimIndent())
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_payment_sequences_clientTransactionId` ON `payment_sequences` (`clientTransactionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_payment_sequences_branchId` ON `payment_sequences` (`branchId`)")
            }
        }

        val MIGRATION_40_41 = object : Migration(40, 41) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS `payment_sequences_new` (
                        `branchId` TEXT NOT NULL,
                        `clientTransactionId` TEXT NOT NULL,
                        `lastSequence` INTEGER NOT NULL,
                        `lastPaymentGlobalId` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`branchId`, `clientTransactionId`)
                    )
                """.trimIndent())
                database.execSQL("""
                    INSERT OR IGNORE INTO `payment_sequences_new` (`branchId`, `clientTransactionId`, `lastSequence`, `lastPaymentGlobalId`, `updatedAt`)
                    SELECT `branchId`, `clientTransactionId`, `lastSequence`, `lastPaymentGlobalId`, `updatedAt` FROM `payment_sequences`
                """.trimIndent())
                database.execSQL("DROP TABLE IF EXISTS `payment_sequences`")
                database.execSQL("ALTER TABLE `payment_sequences_new` RENAME TO `payment_sequences`")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_payment_sequences_clientTransactionId` ON `payment_sequences` (`clientTransactionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_payment_sequences_branchId` ON `payment_sequences` (`branchId`)")
            }
        }

        val MIGRATION_41_42 = object : Migration(41, 42) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE `operations_tasks` ADD COLUMN `inventoryBatchId` INTEGER DEFAULT NULL")
                database.execSQL("ALTER TABLE `operations_tasks` ADD COLUMN `inventoryBatchGlobalId` TEXT DEFAULT NULL")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_operations_tasks_inventoryBatchId` ON `operations_tasks` (`inventoryBatchId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_operations_tasks_inventoryBatchGlobalId` ON `operations_tasks` (`inventoryBatchGlobalId`)")
            }
        }

        val MIGRATION_42_43 = object : Migration(42, 43) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS `suppliers` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `globalId` TEXT NOT NULL,
                        `branchId` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `contactPerson` TEXT NOT NULL DEFAULT '',
                        `email` TEXT NOT NULL DEFAULT '',
                        `phone` TEXT NOT NULL DEFAULT '',
                        `address` TEXT NOT NULL DEFAULT '',
                        `paymentTerms` TEXT NOT NULL DEFAULT 'Net 30',
                        `leadTimeDays` INTEGER NOT NULL DEFAULT 3,
                        `isActive` INTEGER NOT NULL DEFAULT 1,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        `originatingUserUid` TEXT NOT NULL,
                        `version` INTEGER NOT NULL DEFAULT 1
                    )
                """.trimIndent())
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_suppliers_globalId` ON `suppliers` (`globalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_suppliers_branchId_name` ON `suppliers` (`branchId`, `name`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_suppliers_branchId_isActive` ON `suppliers` (`branchId`, `isActive`)")

                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS `purchase_orders` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `poGlobalId` TEXT NOT NULL,
                        `clientTransactionId` TEXT NOT NULL,
                        `poNumber` TEXT NOT NULL,
                        `branchId` TEXT NOT NULL,
                        `supplierId` INTEGER NOT NULL DEFAULT 0,
                        `supplierNameSnapshot` TEXT NOT NULL,
                        `status` TEXT NOT NULL DEFAULT 'DRAFT',
                        `orderDate` INTEGER NOT NULL,
                        `expectedDeliveryDate` INTEGER NOT NULL DEFAULT 0,
                        `approvedAt` INTEGER,
                        `approvedByUserUid` TEXT,
                        `totalCost` REAL NOT NULL DEFAULT 0.0,
                        `notes` TEXT NOT NULL DEFAULT '',
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        `originatingUserUid` TEXT NOT NULL,
                        `version` INTEGER NOT NULL DEFAULT 1
                    )
                """.trimIndent())
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_purchase_orders_poGlobalId` ON `purchase_orders` (`poGlobalId`)")
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_purchase_orders_clientTransactionId` ON `purchase_orders` (`clientTransactionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_purchase_orders_branchId_status` ON `purchase_orders` (`branchId`, `status`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_purchase_orders_branchId_supplierId` ON `purchase_orders` (`branchId`, `supplierId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_purchase_orders_branchId_createdAt` ON `purchase_orders` (`branchId`, `createdAt`)")

                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS `purchase_order_lines` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `lineGlobalId` TEXT NOT NULL,
                        `poId` INTEGER NOT NULL,
                        `poGlobalId` TEXT NOT NULL,
                        `clientTransactionId` TEXT NOT NULL,
                        `branchId` TEXT NOT NULL,
                        `inventoryItemId` INTEGER NOT NULL,
                        `productNameSnapshot` TEXT NOT NULL,
                        `dosageSnapshot` TEXT NOT NULL DEFAULT '',
                        `quantityOrdered` INTEGER NOT NULL,
                        `quantityReceived` INTEGER NOT NULL DEFAULT 0,
                        `unitCost` REAL NOT NULL,
                        `totalCost` REAL NOT NULL DEFAULT 0.0,
                        `status` TEXT NOT NULL DEFAULT 'PENDING',
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        `originatingUserUid` TEXT NOT NULL,
                        `version` INTEGER NOT NULL DEFAULT 1
                    )
                """.trimIndent())
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_purchase_order_lines_lineGlobalId` ON `purchase_order_lines` (`lineGlobalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_purchase_order_lines_poId_branchId` ON `purchase_order_lines` (`poId`, `branchId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_purchase_order_lines_poGlobalId` ON `purchase_order_lines` (`poGlobalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_purchase_order_lines_inventoryItemId` ON `purchase_order_lines` (`inventoryItemId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_purchase_order_lines_branchId_status` ON `purchase_order_lines` (`branchId`, `status`)")

                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS `purchase_receipts` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `receiptGlobalId` TEXT NOT NULL,
                        `clientTransactionId` TEXT NOT NULL,
                        `poId` INTEGER NOT NULL,
                        `poLineId` INTEGER NOT NULL,
                        `branchId` TEXT NOT NULL,
                        `inventoryItemId` INTEGER NOT NULL,
                        `inventoryBatchId` INTEGER NOT NULL,
                        `inventoryBatchGlobalId` TEXT NOT NULL DEFAULT '',
                        `batchNumber` TEXT NOT NULL,
                        `expiryDate` INTEGER NOT NULL,
                        `quantityReceived` INTEGER NOT NULL,
                        `unitCost` REAL NOT NULL,
                        `totalCost` REAL NOT NULL DEFAULT 0.0,
                        `supplierInvoiceNumber` TEXT NOT NULL DEFAULT '',
                        `receivedAt` INTEGER NOT NULL,
                        `originatingUserUid` TEXT NOT NULL,
                        `version` INTEGER NOT NULL DEFAULT 1
                    )
                """.trimIndent())
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_purchase_receipts_receiptGlobalId` ON `purchase_receipts` (`receiptGlobalId`)")
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_purchase_receipts_clientTransactionId` ON `purchase_receipts` (`clientTransactionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_purchase_receipts_poId_poLineId` ON `purchase_receipts` (`poId`, `poLineId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_purchase_receipts_branchId_receivedAt` ON `purchase_receipts` (`branchId`, `receivedAt`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_purchase_receipts_inventoryItemId` ON `purchase_receipts` (`inventoryItemId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_purchase_receipts_inventoryBatchId` ON `purchase_receipts` (`inventoryBatchId`)")
            }
        }

        val MIGRATION_43_44 = object : Migration(43, 44) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // 1. Hardening customers table
                database.execSQL("ALTER TABLE `customers` ADD COLUMN `clientTransactionId` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `customers` ADD COLUMN `version` INTEGER NOT NULL DEFAULT 1")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_customers_globalId` ON `customers` (`globalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_customers_clientTransactionId` ON `customers` (`clientTransactionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_customers_branchId` ON `customers` (`branchId`)")

                // 2. Hardening customer_branches table
                database.execSQL("ALTER TABLE `customer_branches` ADD COLUMN `globalId` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `customer_branches` ADD COLUMN `clientTransactionId` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `customer_branches` ADD COLUMN `originatingUserUid` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `customer_branches` ADD COLUMN `version` INTEGER NOT NULL DEFAULT 1")
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_customer_branches_customerId_branchId` ON `customer_branches` (`customerId`, `branchId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_customer_branches_branchId` ON `customer_branches` (`branchId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_customer_branches_globalId` ON `customer_branches` (`globalId`)")

                // 3. Hardening customer_medications table
                database.execSQL("ALTER TABLE `customer_medications` ADD COLUMN `globalId` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `customer_medications` ADD COLUMN `clientTransactionId` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `customer_medications` ADD COLUMN `version` INTEGER NOT NULL DEFAULT 1")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_customer_medications_globalId` ON `customer_medications` (`globalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_customer_medications_clientTransactionId` ON `customer_medications` (`clientTransactionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_customer_medications_customerId` ON `customer_medications` (`customerId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_customer_medications_branchId` ON `customer_medications` (`branchId`)")

                // 4. Hardening clinical_interventions table
                database.execSQL("ALTER TABLE `clinical_interventions` ADD COLUMN `globalId` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `clinical_interventions` ADD COLUMN `clientTransactionId` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `clinical_interventions` ADD COLUMN `interventionType` TEXT NOT NULL DEFAULT 'CONSULTATION'")
                database.execSQL("ALTER TABLE `clinical_interventions` ADD COLUMN `actionTaken` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `clinical_interventions` ADD COLUMN `outcome` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `clinical_interventions` ADD COLUMN `version` INTEGER NOT NULL DEFAULT 1")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_clinical_interventions_globalId` ON `clinical_interventions` (`globalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_clinical_interventions_clientTransactionId` ON `clinical_interventions` (`clientTransactionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_clinical_interventions_customerId` ON `clinical_interventions` (`customerId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_clinical_interventions_branchId` ON `clinical_interventions` (`branchId`)")

                // 5. Hardening customer_alerts table
                database.execSQL("ALTER TABLE `customer_alerts` ADD COLUMN `globalId` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `customer_alerts` ADD COLUMN `clientTransactionId` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `customer_alerts` ADD COLUMN `branchId` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `customer_alerts` ADD COLUMN `originatingUserUid` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `customer_alerts` ADD COLUMN `version` INTEGER NOT NULL DEFAULT 1")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_customer_alerts_globalId` ON `customer_alerts` (`globalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_customer_alerts_clientTransactionId` ON `customer_alerts` (`clientTransactionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_customer_alerts_branchId` ON `customer_alerts` (`branchId`)")
            }
        }

        val MIGRATION_44_45 = object : Migration(44, 45) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("""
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
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_app_notifications_globalId` ON `app_notifications` (`globalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_app_notifications_clientTransactionId` ON `app_notifications` (`clientTransactionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_app_notifications_branchId` ON `app_notifications` (`branchId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_app_notifications_recipientUid` ON `app_notifications` (`recipientUid`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_app_notifications_isRead` ON `app_notifications` (`isRead`)")
            }
        }

        val MIGRATION_45_46 = object : Migration(45, 46) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE `app_notifications` ADD COLUMN `recipientScope` TEXT NOT NULL DEFAULT 'BRANCH'")
                database.execSQL("""
                    UPDATE `app_notifications` 
                    SET `recipientScope` = CASE 
                        WHEN `recipientUid` IS NOT NULL AND TRIM(`recipientUid`) != '' THEN 'USER'
                        WHEN `recipientRole` IS NOT NULL AND TRIM(`recipientRole`) != '' THEN 'ROLE'
                        ELSE 'BRANCH'
                    END
                """.trimIndent())
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_app_notifications_recipientRole` ON `app_notifications` (`recipientRole`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_app_notifications_recipientScope` ON `app_notifications` (`recipientScope`)")
            }
        }

        val MIGRATION_46_47 = object : Migration(46, 47) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE `outbound_sms_logs` ADD COLUMN `globalId` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `outbound_sms_logs` ADD COLUMN `clientTransactionId` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `outbound_sms_logs` ADD COLUMN `branchId` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `outbound_sms_logs` ADD COLUMN `originatingUserUid` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `outbound_sms_logs` ADD COLUMN `retryCount` INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE `outbound_sms_logs` ADD COLUMN `lastAttemptAt` INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE `outbound_sms_logs` ADD COLUMN `version` INTEGER NOT NULL DEFAULT 1")

                database.execSQL("CREATE INDEX IF NOT EXISTS `index_outbound_sms_logs_globalId` ON `outbound_sms_logs` (`globalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_outbound_sms_logs_clientTransactionId` ON `outbound_sms_logs` (`clientTransactionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_outbound_sms_logs_branchId` ON `outbound_sms_logs` (`branchId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_outbound_sms_logs_deliveryStatus` ON `outbound_sms_logs` (`deliveryStatus`)")
            }
        }

        val MIGRATION_47_48 = object : Migration(47, 48) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("UPDATE `outbound_sms_logs` SET `globalId` = 'SMS_MIGRATED_' || `id` WHERE `globalId` = '' OR `globalId` IS NULL")
                database.execSQL("DROP INDEX IF EXISTS `index_outbound_sms_logs_globalId`")
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_outbound_sms_logs_globalId` ON `outbound_sms_logs` (`globalId`)")
            }
        }

        val MIGRATION_48_49 = object : Migration(48, 49) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE `outbound_sms_logs` ADD COLUMN `templateContentSid` TEXT")
                database.execSQL("ALTER TABLE `outbound_sms_logs` ADD COLUMN `templateVariablesJson` TEXT")
            }
        }

        val MIGRATION_49_50 = object : Migration(49, 50) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_sync_outbox_clientTransactionId_nonblank` ON `sync_outbox` (`clientTransactionId`, `entityType`) WHERE `clientTransactionId` != '' AND `clientTransactionId` IS NOT NULL")
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_inventory_ledger_entries_referenceId_nonblank` ON `inventory_ledger_entries` (`referenceId`, `branchId`) WHERE `referenceId` != '' AND `referenceId` IS NOT NULL")
            }
        }

        val MIGRATION_50_51 = object : Migration(50, 51) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // WhatsApp consent is channel-specific; legacy patients remain opt-out until consent is explicitly recorded.
                database.execSQL("ALTER TABLE `customers` ADD COLUMN `consentWhatsApp` INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_51_52 = object : Migration(51, 52) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS `rescue_custody` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `globalId` TEXT NOT NULL,
                        `firestoreListingId` TEXT NOT NULL,
                        `sourceBranchId` TEXT NOT NULL,
                        `recipientBranchId` TEXT NOT NULL,
                        `ownerUid` TEXT NOT NULL,
                        `claimantUid` TEXT NOT NULL,
                        `productName` TEXT NOT NULL,
                        `batchNumber` TEXT NOT NULL,
                        `inventoryBatchGlobalId` TEXT NOT NULL,
                        `inventoryItemId` INTEGER NOT NULL,
                        `inventoryBatchId` INTEGER NOT NULL,
                        `quantityReceived` INTEGER NOT NULL,
                        `quantityRemaining` INTEGER NOT NULL,
                        `expiryDate` INTEGER NOT NULL,
                        `acquisitionUnitPrice` REAL NOT NULL,
                        `receivedAt` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `clientTransactionId` TEXT NOT NULL,
                        `originatingUserUid` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                """.trimIndent())
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_rescue_custody_firestoreListingId` ON `rescue_custody` (`firestoreListingId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_rescue_custody_recipientBranchId` ON `rescue_custody` (`recipientBranchId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_rescue_custody_sourceBranchId` ON `rescue_custody` (`sourceBranchId`)")
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_rescue_custody_inventoryBatchGlobalId` ON `rescue_custody` (`inventoryBatchGlobalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_rescue_custody_status` ON `rescue_custody` (`status`)")
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_rescue_custody_globalId` ON `rescue_custody` (`globalId`)")
            }
        }

        val MIGRATION_52_53 = object : Migration(52, 53) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE `rescue_listings` ADD COLUMN `inventoryItemId` INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE `rescue_listings` ADD COLUMN `inventoryBatchId` INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE `rescue_listings` ADD COLUMN `inventoryBatchGlobalId` TEXT NOT NULL DEFAULT ''")
            }
        }
        val MIGRATION_53_54 = object : Migration(53, 54) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("DROP INDEX IF EXISTS `index_rescue_custody_inventoryBatchGlobalId`")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_rescue_custody_inventoryBatchGlobalId` ON `rescue_custody` (`inventoryBatchGlobalId`)")
            }
        }

        val MIGRATION_54_55 = object : Migration(54, 55) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE `rescue_listings` ADD COLUMN `inventoryItemGlobalId` TEXT NOT NULL DEFAULT ''")
            }
        }
        val MIGRATION_55_56 = object : Migration(55, 56) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE `rescue_custody` ADD COLUMN `rescueSaleUnitPrice` REAL NOT NULL DEFAULT 0.0")
                database.execSQL("ALTER TABLE `rescue_custody` ADD COLUMN `rescueCommissionPercentage` REAL NOT NULL DEFAULT 0.0")
            }
        }
        private fun ensureSyncOutboxSchema(database: SupportSQLiteDatabase) {
            try {
                val outboxCursor = database.query("PRAGMA table_info(`sync_outbox`)")
                var tableExists = false
                var hasProcessingToken = false
                while (outboxCursor.moveToNext()) {
                    tableExists = true
                    val nameIdx = outboxCursor.getColumnIndex("name")
                    if (nameIdx != -1 && outboxCursor.getString(nameIdx) == "processingToken") {
                        hasProcessingToken = true
                        break
                    }
                }
                outboxCursor.close()
                if (tableExists && !hasProcessingToken) {
                    database.execSQL("ALTER TABLE `sync_outbox` ADD COLUMN `processingToken` TEXT NOT NULL DEFAULT ''")
                }
                if (tableExists) {
                    database.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_outbox_processingToken` ON `sync_outbox` (`processingToken`)")
                }
            } catch (e: Exception) {
                android.util.Log.w("PharmacyDatabase", "Nonfatal error ensuring sync_outbox schema: ${e.message}")
            }

        }

        private fun ensureRescueListingsSchema(database: SupportSQLiteDatabase) {
            try {
                val expectedColumnNames = setOf(
                    "id", "firestoreId", "productName", "batchNumber", "inventoryItemId",
                    "inventoryItemGlobalId", "inventoryBatchId", "inventoryBatchGlobalId",
                    "quantity", "expiryDate", "sellingPrice", "commissionPercentage",
                    "rescueDurationDays", "ownerDeviceId", "ownerDeviceModel", "ownerUid",
                    "branchId", "claimantUid", "claimantBranchId", "claimedAt",
                    "listedAt", "status", "acceptedByDeviceId", "acceptedByDeviceModel",
                    "acceptedAt", "soldAt", "profitShareAmount", "ownerLga", "ownerState"
                )

                val existingColumns = mutableMapOf<String, String?>()
                val pragmaCursor = database.query("PRAGMA table_info(`rescue_listings`)")
                val nameIdx = pragmaCursor.getColumnIndex("name")
                val dfltIdx = pragmaCursor.getColumnIndex("dflt_value")
                while (pragmaCursor.moveToNext()) {
                    if (nameIdx != -1) {
                        val colName = pragmaCursor.getString(nameIdx)
                        val dfltVal = if (dfltIdx != -1 && !pragmaCursor.isNull(dfltIdx)) pragmaCursor.getString(dfltIdx) else null
                        existingColumns[colName] = dfltVal
                    }
                }
                pragmaCursor.close()

                if (existingColumns.isEmpty()) {
                    database.execSQL("""
                        CREATE TABLE IF NOT EXISTS `rescue_listings` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `firestoreId` TEXT NOT NULL,
                            `productName` TEXT NOT NULL,
                            `batchNumber` TEXT NOT NULL,
                            `inventoryItemId` INTEGER NOT NULL,
                            `inventoryItemGlobalId` TEXT NOT NULL,
                            `inventoryBatchId` INTEGER NOT NULL,
                            `inventoryBatchGlobalId` TEXT NOT NULL,
                            `quantity` INTEGER NOT NULL,
                            `expiryDate` INTEGER NOT NULL,
                            `sellingPrice` REAL NOT NULL,
                            `commissionPercentage` REAL NOT NULL,
                            `rescueDurationDays` INTEGER NOT NULL,
                            `ownerDeviceId` TEXT NOT NULL,
                            `ownerDeviceModel` TEXT NOT NULL,
                            `ownerUid` TEXT NOT NULL,
                            `branchId` TEXT NOT NULL,
                            `claimantUid` TEXT NOT NULL,
                            `claimantBranchId` TEXT NOT NULL,
                            `claimedAt` INTEGER NOT NULL,
                            `listedAt` INTEGER NOT NULL,
                            `status` TEXT NOT NULL,
                            `acceptedByDeviceId` TEXT NOT NULL,
                            `acceptedByDeviceModel` TEXT NOT NULL,
                            `acceptedAt` INTEGER NOT NULL,
                            `soldAt` INTEGER NOT NULL,
                            `profitShareAmount` REAL NOT NULL,
                            `ownerLga` TEXT NOT NULL,
                            `ownerState` TEXT NOT NULL
                        )
                    """.trimIndent())
                } else {
                    val hasDefaults = existingColumns.values.any { it != null }
                    val hasAllColumns = existingColumns.keys.containsAll(expectedColumnNames)
                    val countMatches = existingColumns.size == expectedColumnNames.size
                    val needsRecreation = hasDefaults || !hasAllColumns || !countMatches

                    if (needsRecreation) {
                        database.execSQL("DROP TABLE IF EXISTS `rescue_listings_new`")
                        database.execSQL("""
                            CREATE TABLE `rescue_listings_new` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `firestoreId` TEXT NOT NULL,
                                `productName` TEXT NOT NULL,
                                `batchNumber` TEXT NOT NULL,
                                `inventoryItemId` INTEGER NOT NULL,
                                `inventoryItemGlobalId` TEXT NOT NULL,
                                `inventoryBatchId` INTEGER NOT NULL,
                                `inventoryBatchGlobalId` TEXT NOT NULL,
                                `quantity` INTEGER NOT NULL,
                                `expiryDate` INTEGER NOT NULL,
                                `sellingPrice` REAL NOT NULL,
                                `commissionPercentage` REAL NOT NULL,
                                `rescueDurationDays` INTEGER NOT NULL,
                                `ownerDeviceId` TEXT NOT NULL,
                                `ownerDeviceModel` TEXT NOT NULL,
                                `ownerUid` TEXT NOT NULL,
                                `branchId` TEXT NOT NULL,
                                `claimantUid` TEXT NOT NULL,
                                `claimantBranchId` TEXT NOT NULL,
                                `claimedAt` INTEGER NOT NULL,
                                `listedAt` INTEGER NOT NULL,
                                `status` TEXT NOT NULL,
                                `acceptedByDeviceId` TEXT NOT NULL,
                                `acceptedByDeviceModel` TEXT NOT NULL,
                                `acceptedAt` INTEGER NOT NULL,
                                `soldAt` INTEGER NOT NULL,
                                `profitShareAmount` REAL NOT NULL,
                                `ownerLga` TEXT NOT NULL,
                                `ownerState` TEXT NOT NULL
                            )
                        """.trimIndent())

                        fun colExpr(name: String, fallback: String): String =
                            if (existingColumns.containsKey(name)) "`$name`" else "$fallback AS `$name`"

                        val selectColumns = listOf(
                            colExpr("id", "0"),
                            colExpr("firestoreId", "''"),
                            colExpr("productName", "''"),
                            colExpr("batchNumber", "''"),
                            colExpr("inventoryItemId", "0"),
                            colExpr("inventoryItemGlobalId", "''"),
                            colExpr("inventoryBatchId", "0"),
                            colExpr("inventoryBatchGlobalId", "''"),
                            colExpr("quantity", "0"),
                            colExpr("expiryDate", "0"),
                            colExpr("sellingPrice", "0.0"),
                            colExpr("commissionPercentage", "10.0"),
                            colExpr("rescueDurationDays", "30"),
                            colExpr("ownerDeviceId", "''"),
                            colExpr("ownerDeviceModel", "''"),
                            colExpr("ownerUid", "''"),
                            colExpr("branchId", "''"),
                            colExpr("claimantUid", "''"),
                            colExpr("claimantBranchId", "''"),
                            colExpr("claimedAt", "0"),
                            colExpr("listedAt", "0"),
                            colExpr("status", "'Available'"),
                            colExpr("acceptedByDeviceId", "''"),
                            colExpr("acceptedByDeviceModel", "''"),
                            colExpr("acceptedAt", "0"),
                            colExpr("soldAt", "0"),
                            colExpr("profitShareAmount", "0.0"),
                            colExpr("ownerLga", "''"),
                            colExpr("ownerState", "''")
                        ).joinToString(", ")

                        database.execSQL("""
                            INSERT INTO `rescue_listings_new` (
                                `id`, `firestoreId`, `productName`, `batchNumber`, `inventoryItemId`,
                                `inventoryItemGlobalId`, `inventoryBatchId`, `inventoryBatchGlobalId`,
                                `quantity`, `expiryDate`, `sellingPrice`, `commissionPercentage`,
                                `rescueDurationDays`, `ownerDeviceId`, `ownerDeviceModel`, `ownerUid`,
                                `branchId`, `claimantUid`, `claimantBranchId`, `claimedAt`,
                                `listedAt`, `status`, `acceptedByDeviceId`, `acceptedByDeviceModel`,
                                `acceptedAt`, `soldAt`, `profitShareAmount`, `ownerLga`, `ownerState`
                            )
                            SELECT $selectColumns FROM `rescue_listings`
                        """.trimIndent())

                        database.execSQL("DROP TABLE `rescue_listings`")
                        database.execSQL("ALTER TABLE `rescue_listings_new` RENAME TO `rescue_listings`")
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("PharmacyDatabase", "Error ensuring rescue_listings schema: ${e.message}", e)
                throw e
            }
        }

        private fun ensureRescueCustodySchema(database: SupportSQLiteDatabase) {
            try {
                val expectedColumnNames = setOf(
                    "id", "globalId", "firestoreListingId", "sourceBranchId", "recipientBranchId",
                    "ownerUid", "claimantUid", "productName", "batchNumber",
                    "inventoryBatchGlobalId", "inventoryItemId", "inventoryBatchId",
                    "quantityReceived", "quantityRemaining", "expiryDate", "acquisitionUnitPrice",
                    "rescueSaleUnitPrice", "rescueCommissionPercentage", "receivedAt",
                    "status", "clientTransactionId", "originatingUserUid", "updatedAt"
                )

                val existingColumns = mutableMapOf<String, String?>()
                val pragmaCursor = database.query("PRAGMA table_info(`rescue_custody`)")
                val nameIdx = pragmaCursor.getColumnIndex("name")
                val dfltIdx = pragmaCursor.getColumnIndex("dflt_value")
                while (pragmaCursor.moveToNext()) {
                    if (nameIdx != -1) {
                        val colName = pragmaCursor.getString(nameIdx)
                        val dfltVal = if (dfltIdx != -1 && !pragmaCursor.isNull(dfltIdx)) pragmaCursor.getString(dfltIdx) else null
                        existingColumns[colName] = dfltVal
                    }
                }
                pragmaCursor.close()

                if (existingColumns.isEmpty()) {
                    database.execSQL("""
                        CREATE TABLE IF NOT EXISTS `rescue_custody` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `globalId` TEXT NOT NULL,
                            `firestoreListingId` TEXT NOT NULL,
                            `sourceBranchId` TEXT NOT NULL,
                            `recipientBranchId` TEXT NOT NULL,
                            `ownerUid` TEXT NOT NULL,
                            `claimantUid` TEXT NOT NULL,
                            `productName` TEXT NOT NULL,
                            `batchNumber` TEXT NOT NULL,
                            `inventoryBatchGlobalId` TEXT NOT NULL,
                            `inventoryItemId` INTEGER NOT NULL,
                            `inventoryBatchId` INTEGER NOT NULL,
                            `quantityReceived` INTEGER NOT NULL,
                            `quantityRemaining` INTEGER NOT NULL,
                            `expiryDate` INTEGER NOT NULL,
                            `acquisitionUnitPrice` REAL NOT NULL,
                            `rescueSaleUnitPrice` REAL NOT NULL,
                            `rescueCommissionPercentage` REAL NOT NULL,
                            `receivedAt` INTEGER NOT NULL,
                            `status` TEXT NOT NULL,
                            `clientTransactionId` TEXT NOT NULL,
                            `originatingUserUid` TEXT NOT NULL,
                            `updatedAt` INTEGER NOT NULL
                        )
                    """.trimIndent())
                } else {
                    val hasDefaults = existingColumns.values.any { it != null }
                    val hasAllColumns = existingColumns.keys.containsAll(expectedColumnNames)
                    val countMatches = existingColumns.size == expectedColumnNames.size
                    val needsRecreation = hasDefaults || !hasAllColumns || !countMatches

                    if (needsRecreation) {
                        database.execSQL("DROP TABLE IF EXISTS `rescue_custody_new`")
                        database.execSQL("""
                            CREATE TABLE `rescue_custody_new` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `globalId` TEXT NOT NULL,
                                `firestoreListingId` TEXT NOT NULL,
                                `sourceBranchId` TEXT NOT NULL,
                                `recipientBranchId` TEXT NOT NULL,
                                `ownerUid` TEXT NOT NULL,
                                `claimantUid` TEXT NOT NULL,
                                `productName` TEXT NOT NULL,
                                `batchNumber` TEXT NOT NULL,
                                `inventoryBatchGlobalId` TEXT NOT NULL,
                                `inventoryItemId` INTEGER NOT NULL,
                                `inventoryBatchId` INTEGER NOT NULL,
                                `quantityReceived` INTEGER NOT NULL,
                                `quantityRemaining` INTEGER NOT NULL,
                                `expiryDate` INTEGER NOT NULL,
                                `acquisitionUnitPrice` REAL NOT NULL,
                                `rescueSaleUnitPrice` REAL NOT NULL,
                                `rescueCommissionPercentage` REAL NOT NULL,
                                `receivedAt` INTEGER NOT NULL,
                                `status` TEXT NOT NULL,
                                `clientTransactionId` TEXT NOT NULL,
                                `originatingUserUid` TEXT NOT NULL,
                                `updatedAt` INTEGER NOT NULL
                            )
                        """.trimIndent())

                        fun colExpr(name: String, fallback: String): String =
                            if (existingColumns.containsKey(name)) "`$name`" else "$fallback AS `$name`"

                        val selectColumns = listOf(
                            colExpr("id", "0"),
                            colExpr("globalId", "''"),
                            colExpr("firestoreListingId", "''"),
                            colExpr("sourceBranchId", "''"),
                            colExpr("recipientBranchId", "''"),
                            colExpr("ownerUid", "''"),
                            colExpr("claimantUid", "''"),
                            colExpr("productName", "''"),
                            colExpr("batchNumber", "''"),
                            colExpr("inventoryBatchGlobalId", "''"),
                            colExpr("inventoryItemId", "0"),
                            colExpr("inventoryBatchId", "0"),
                            colExpr("quantityReceived", "0"),
                            colExpr("quantityRemaining", "0"),
                            colExpr("expiryDate", "0"),
                            colExpr("acquisitionUnitPrice", "0.0"),
                            colExpr("rescueSaleUnitPrice", "0.0"),
                            colExpr("rescueCommissionPercentage", "0.0"),
                            colExpr("receivedAt", "0"),
                            colExpr("status", "'In custody'"),
                            colExpr("clientTransactionId", "''"),
                            colExpr("originatingUserUid", "''"),
                            colExpr("updatedAt", "0")
                        ).joinToString(", ")

                        database.execSQL("""
                            INSERT INTO `rescue_custody_new` (
                                `id`, `globalId`, `firestoreListingId`, `sourceBranchId`, `recipientBranchId`,
                                `ownerUid`, `claimantUid`, `productName`, `batchNumber`,
                                `inventoryBatchGlobalId`, `inventoryItemId`, `inventoryBatchId`,
                                `quantityReceived`, `quantityRemaining`, `expiryDate`, `acquisitionUnitPrice`,
                                `rescueSaleUnitPrice`, `rescueCommissionPercentage`, `receivedAt`,
                                `status`, `clientTransactionId`, `originatingUserUid`, `updatedAt`
                            )
                            SELECT $selectColumns FROM `rescue_custody`
                        """.trimIndent())

                        database.execSQL("DROP TABLE `rescue_custody`")
                        database.execSQL("ALTER TABLE `rescue_custody_new` RENAME TO `rescue_custody`")
                    }
                }

                database.execSQL("DROP INDEX IF EXISTS `index_rescue_custody_globalId`")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_rescue_custody_firestoreListingId` ON `rescue_custody` (`firestoreListingId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_rescue_custody_recipientBranchId` ON `rescue_custody` (`recipientBranchId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_rescue_custody_sourceBranchId` ON `rescue_custody` (`sourceBranchId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_rescue_custody_inventoryBatchGlobalId` ON `rescue_custody` (`inventoryBatchGlobalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_rescue_custody_status` ON `rescue_custody` (`status`)")
            } catch (e: Exception) {
                android.util.Log.e("PharmacyDatabase", "Error ensuring rescue_custody schema: ${e.message}", e)
                throw e
            }
        }

        val MIGRATION_56_57 = object : Migration(56, 57) {
            override fun migrate(database: SupportSQLiteDatabase) {
                ensureSyncOutboxSchema(database)
            }
        }

        val MIGRATION_57_58 = object : Migration(57, 58) {
            override fun migrate(database: SupportSQLiteDatabase) {
                ensureSyncOutboxSchema(database)
            }
        }

        val MIGRATION_58_59 = object : Migration(58, 59) {
            override fun migrate(database: SupportSQLiteDatabase) {
                ensureSyncOutboxSchema(database)
                ensureRescueListingsSchema(database)
            }
        }

        val MIGRATION_61_62 = object : Migration(61, 62) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("DROP INDEX IF EXISTS `index_inventory_ledger_entries_referenceId_nonblank`")
                database.execSQL("DROP INDEX IF EXISTS `index_sync_outbox_clientTransactionId_nonblank`")
                database.execSQL("ALTER TABLE `engagement_records` ADD COLUMN `communicationDraftKey` TEXT")
                ensureRescueListingsSchema(database)
                ensureRescueCustodySchema(database)
            }
        }
        val MIGRATION_62_63 = object : Migration(62, 63) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("DROP INDEX IF EXISTS `index_inventory_ledger_entries_referenceId_nonblank`")
                database.execSQL("DROP INDEX IF EXISTS `index_sync_outbox_clientTransactionId_nonblank`")
                ensureRescueListingsSchema(database)
                ensureRescueCustodySchema(database)
            }
        }

        val MIGRATION_63_64 = object : Migration(63, 64) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("DROP INDEX IF EXISTS `index_inventory_ledger_entries_referenceId_nonblank`")
                database.execSQL("DROP INDEX IF EXISTS `index_sync_outbox_clientTransactionId_nonblank`")
                ensureRescueListingsSchema(database)
                ensureRescueCustodySchema(database)
            }
        }

        val MIGRATION_64_65 = object : Migration(64, 65) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("DROP INDEX IF EXISTS `index_inventory_ledger_entries_referenceId_nonblank`")
                database.execSQL("DROP INDEX IF EXISTS `index_sync_outbox_clientTransactionId_nonblank`")
                ensureRescueListingsSchema(database)
                ensureRescueCustodySchema(database)
            }
        }

        val MIGRATION_65_66 = object : Migration(65, 66) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Version 66 does not introduce a Room-owned entity schema change.
                // Keep legacy tables/data intact so existing installations are upgraded
                // without destructive cleanup. Room permits legacy tables that are no
                // longer represented by @Entity classes.
                ensureRescueListingsSchema(database)
                ensureRescueCustodySchema(database)
            }
        }

        val MIGRATION_67_68 = object : Migration(67, 68) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE outbound_sms_logs RENAME COLUMN twilioSid TO providerMessageId")
            }
        }
        val MIGRATION_68_69 = object : Migration(68, 69) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Rename the provider-neutral template reference column while preserving
                // existing queued/history records from previous app versions.
                database.execSQL("ALTER TABLE outbound_sms_logs RENAME COLUMN templateContentSid TO templateReference")
            }
        }
        val MIGRATION_69_70 = object : Migration(69, 70) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Engagement occurrence identity prevents a resolved/dismissed trigger from
                // being confused with a later legitimate occurrence of the same opportunity.
                database.execSQL("ALTER TABLE engagement_records ADD COLUMN occurrenceKey TEXT NOT NULL DEFAULT ''")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_engagement_records_occurrenceKey` ON `engagement_records` (`occurrenceKey`)")
                database.execSQL("UPDATE engagement_records SET occurrenceKey = opportunityId WHERE occurrenceKey = ''")
            }
        }
        val MIGRATION_70_71 = object : Migration(70, 71) {
            override fun migrate(database: SupportSQLiteDatabase) {
                recreateInventoryItemsTableToMatchRoomSchema(database)
            }
        }

        // Version 72 repairs installations that reached version 71 with the legacy
        // inventory_items schema. This is a normal Room migration and preserves rows.
        val MIGRATION_71_72 = object : Migration(71, 72) {
            override fun migrate(database: SupportSQLiteDatabase) {
                recreateInventoryItemsTableToMatchRoomSchema(database)
            }
        }

        val MIGRATION_72_73 = object : Migration(72, 73) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("""CREATE TABLE IF NOT EXISTS `dispense_sessions` (
                    `globalId` TEXT NOT NULL, `branchId` TEXT NOT NULL, `customerId` INTEGER,
                    `customerNameSnapshot` TEXT NOT NULL, `status` TEXT NOT NULL,
                    `createdByUid` TEXT NOT NULL, `createdByName` TEXT NOT NULL,
                    `claimedByUid` TEXT, `claimedByName` TEXT,
                    `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL,
                    `lastActivityAt` INTEGER NOT NULL, `staleAt` INTEGER NOT NULL,
                    `completedAt` INTEGER, `cancelledAt` INTEGER,
                    `version` INTEGER NOT NULL, `clientTransactionId` TEXT NOT NULL,
                    `originatingUserUid` TEXT NOT NULL, PRIMARY KEY(`globalId`)
                )""".trimIndent())
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_dispense_sessions_branchId_status` ON `dispense_sessions` (`branchId`, `status`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_dispense_sessions_branchId_lastActivityAt` ON `dispense_sessions` (`branchId`, `lastActivityAt`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_dispense_sessions_createdByUid` ON `dispense_sessions` (`createdByUid`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_dispense_sessions_claimedByUid` ON `dispense_sessions` (`claimedByUid`)")
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_dispense_sessions_clientTransactionId` ON `dispense_sessions` (`clientTransactionId`)")
                database.execSQL("""CREATE TABLE IF NOT EXISTS `dispense_items` (
                    `globalId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, `branchId` TEXT NOT NULL,
                    `inventoryItemGlobalId` TEXT NOT NULL, `inventoryItemId` INTEGER NOT NULL,
                    `productNameSnapshot` TEXT NOT NULL, `dosageSnapshot` TEXT NOT NULL,
                    `unitFormSnapshot` TEXT NOT NULL, `quantity` INTEGER NOT NULL,
                    `needsRefill` INTEGER NOT NULL, `status` TEXT NOT NULL,
                    `addedByUid` TEXT NOT NULL, `addedByName` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL,
                    `version` INTEGER NOT NULL, `clientTransactionId` TEXT NOT NULL,
                    `originatingUserUid` TEXT NOT NULL, PRIMARY KEY(`globalId`)
                )""".trimIndent())
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_dispense_items_sessionId` ON `dispense_items` (`sessionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_dispense_items_branchId_inventoryItemGlobalId` ON `dispense_items` (`branchId`, `inventoryItemGlobalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_dispense_items_branchId_status` ON `dispense_items` (`branchId`, `status`)")
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_dispense_items_clientTransactionId` ON `dispense_items` (`clientTransactionId`)")
                database.execSQL("""CREATE TABLE IF NOT EXISTS `dispense_activities` (
                    `globalId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, `branchId` TEXT NOT NULL,
                    `actorUid` TEXT NOT NULL, `actorName` TEXT NOT NULL, `eventType` TEXT NOT NULL,
                    `inventoryItemGlobalId` TEXT, `quantity` INTEGER,
                    `createdAt` INTEGER NOT NULL, `clientTransactionId` TEXT NOT NULL,
                    `originatingUserUid` TEXT NOT NULL, PRIMARY KEY(`globalId`)
                )""".trimIndent())
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_dispense_activities_sessionId_createdAt` ON `dispense_activities` (`sessionId`, `createdAt`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_dispense_activities_branchId_createdAt` ON `dispense_activities` (`branchId`, `createdAt`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_dispense_activities_actorUid` ON `dispense_activities` (`actorUid`)")
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_dispense_activities_clientTransactionId` ON `dispense_activities` (`clientTransactionId`)")
            }
        }

        val MIGRATION_74_75 = object : Migration(74, 75) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE operations_tasks ADD COLUMN taskGlobalId TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE operations_tasks ADD COLUMN inventoryItemGlobalId TEXT")
                // This migration runs against the same local database that owns these
                // Room IDs. Backfill only exact, same-branch links with a nonblank stable ID.
                // Never infer identity from a remote/device-local numeric ID.
                database.execSQL("""
                    UPDATE operations_tasks
                    SET inventoryItemGlobalId = (
                        SELECT inventory_items.globalId
                        FROM inventory_items
                        WHERE inventory_items.id = operations_tasks.inventoryItemId
                          AND inventory_items.branchId = operations_tasks.branchId
                          AND TRIM(COALESCE(inventory_items.globalId, '')) <> ''
                    )
                    WHERE inventoryItemGlobalId IS NULL
                      AND inventoryItemId IS NOT NULL
                      AND TRIM(COALESCE(branchId, '')) <> ''
                      AND (
                        SELECT COUNT(*)
                        FROM inventory_items
                        WHERE inventory_items.id = operations_tasks.inventoryItemId
                          AND inventory_items.branchId = operations_tasks.branchId
                          AND TRIM(COALESCE(inventory_items.globalId, '')) <> ''
                      ) = 1
                """.trimIndent())
                // Each pre-existing task receives a locally generated stable key. It is
                // not inferred from the task's numeric ID, which may collide across devices.
                database.execSQL("""
                    UPDATE operations_tasks
                    SET taskGlobalId = lower(hex(randomblob(16)))
                    WHERE TRIM(COALESCE(taskGlobalId, '')) = ''
                """.trimIndent())
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_operations_tasks_inventoryItemGlobalId` ON `operations_tasks` (`inventoryItemGlobalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_operations_tasks_taskGlobalId` ON `operations_tasks` (`taskGlobalId`)")
            }
        }

        val MIGRATION_73_74 = object : Migration(73, 74) {
            override fun migrate(database: SupportSQLiteDatabase) {
                recreateInventoryItemsTableToMatchRoomSchema(database)
            }
        }


        val MIGRATION_75_76 = object : Migration(75, 76) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("""CREATE TABLE IF NOT EXISTS `laboratory_reports` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `globalId` TEXT NOT NULL, `clientTransactionId` TEXT NOT NULL,
                    `customerId` INTEGER NOT NULL, `customerGlobalId` TEXT NOT NULL,
                    `branchId` TEXT NOT NULL, `originatingUserUid` TEXT NOT NULL,
                    `laboratoryName` TEXT NOT NULL, `reportType` TEXT NOT NULL,
                    `accessionNumber` TEXT NOT NULL, `specimenType` TEXT NOT NULL,
                    `collectedAt` INTEGER, `reportedAt` INTEGER NOT NULL,
                    `sourceDocumentUri` TEXT NOT NULL, `sourceDocumentSha256` TEXT NOT NULL,
                    `sourceText` TEXT NOT NULL, `status` TEXT NOT NULL,
                    `verifiedByUid` TEXT NOT NULL, `verifiedAt` INTEGER,
                    `amendmentOfGlobalId` TEXT, `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL, `version` INTEGER NOT NULL
                )""".trimIndent())
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_laboratory_reports_globalId` ON `laboratory_reports` (`globalId`)")
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_laboratory_reports_clientTransactionId` ON `laboratory_reports` (`clientTransactionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_laboratory_reports_branchId_customerId_reportedAt` ON `laboratory_reports` (`branchId`, `customerId`, `reportedAt`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_laboratory_reports_branchId_accessionNumber` ON `laboratory_reports` (`branchId`, `accessionNumber`)")
                database.execSQL("""CREATE TABLE IF NOT EXISTS `laboratory_results` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `globalId` TEXT NOT NULL, `reportGlobalId` TEXT NOT NULL,
                    `customerId` INTEGER NOT NULL, `customerGlobalId` TEXT NOT NULL, `branchId` TEXT NOT NULL,
                    `analyte` TEXT NOT NULL, `originalValue` TEXT NOT NULL,
                    `numericValue` REAL, `unit` TEXT NOT NULL, `referenceRange` TEXT NOT NULL,
                    `originalFlag` TEXT NOT NULL, `specimen` TEXT NOT NULL,
                    `method` TEXT NOT NULL, `notes` TEXT NOT NULL, `createdAt` INTEGER NOT NULL
                )""".trimIndent())
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_laboratory_results_globalId` ON `laboratory_results` (`globalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_laboratory_results_reportGlobalId` ON `laboratory_results` (`reportGlobalId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_laboratory_results_branchId_customerId` ON `laboratory_results` (`branchId`, `customerId`)")
                database.execSQL("""CREATE TABLE IF NOT EXISTS `laboratory_audit_events` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `reportGlobalId` TEXT NOT NULL, `customerId` INTEGER NOT NULL,
                    `branchId` TEXT NOT NULL, `actorUid` TEXT NOT NULL,
                    `action` TEXT NOT NULL, `reason` TEXT NOT NULL,
                    `occurredAt` INTEGER NOT NULL, `clientTransactionId` TEXT NOT NULL
                )""".trimIndent())
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_laboratory_audit_events_reportGlobalId_occurredAt` ON `laboratory_audit_events` (`reportGlobalId`, `occurredAt`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_laboratory_audit_events_branchId_customerId` ON `laboratory_audit_events` (`branchId`, `customerId`)")
            }
        }

        fun recreateInventoryItemsTableToMatchRoomSchema(db: SupportSQLiteDatabase) {
            try {
                val checkCursor = db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='inventory_items'")
                val exists = checkCursor.use { it.moveToFirst() }
                if (!exists) return

                db.execSQL("DROP INDEX IF EXISTS `index_inventory_items_branchId_canonicalProductId`")
                db.execSQL("DROP TABLE IF EXISTS `inventory_items_temp`")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `inventory_items_temp` (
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
                """.trimIndent())

                val cursor = db.query("PRAGMA table_info(`inventory_items`)")
                val existingColumns = mutableSetOf<String>()
                while (cursor.moveToNext()) {
                    val nameIndex = cursor.getColumnIndex("name")
                    if (nameIndex >= 0) {
                        existingColumns.add(cursor.getString(nameIndex))
                    }
                }
                cursor.close()

                if (existingColumns.isNotEmpty()) {
                    val selectId = if ("id" in existingColumns) "`id`" else "0"
                    val selectName = if ("name" in existingColumns) "COALESCE(`name`, '')" else "''"
                    val selectDosage = if ("dosage" in existingColumns) "COALESCE(`dosage`, '')" else "''"
                    val selectStockQuantity = if ("stockQuantity" in existingColumns) "COALESCE(`stockQuantity`, 0)" else "0"
                    val selectMinRequiredStock = if ("minRequiredStock" in existingColumns) "COALESCE(`minRequiredStock`, 0)" else "0"
                    val selectCategory = if ("category" in existingColumns) "COALESCE(`category`, '')" else "''"
                    val selectPrice = if ("price" in existingColumns) "COALESCE(`price`, 0.0)" else "0.0"
                    val selectExpiryDate = if ("expiryDate" in existingColumns) "COALESCE(`expiryDate`, 0)" else "0"
                    val selectBatchNumber = if ("batchNumber" in existingColumns) "COALESCE(`batchNumber`, '')" else "''"
                    val selectSupplier = if ("supplier" in existingColumns) "COALESCE(`supplier`, '')" else "''"
                    val selectUnitForm = if ("unitForm" in existingColumns) "COALESCE(`unitForm`, '')" else "''"
                    val selectLastSoldDate = if ("lastSoldDate" in existingColumns) "COALESCE(`lastSoldDate`, 0)" else "0"
                    val selectTotalSoldQuantity = if ("totalSoldQuantity" in existingColumns) "COALESCE(`totalSoldQuantity`, 0)" else "0"
                    val selectImageUri = if ("imageUri" in existingColumns) "`imageUri`" else "NULL"
                    val selectBrand = if ("brand" in existingColumns) "COALESCE(`brand`, '')" else "''"
                    val selectSalesStrategy = if ("salesStrategy" in existingColumns) "COALESCE(`salesStrategy`, '')" else "''"
                    val selectIsFastMoving = if ("isFastMoving" in existingColumns) "COALESCE(`isFastMoving`, 0)" else "0"
                    val selectGlobalId = if ("globalId" in existingColumns) "COALESCE(`globalId`, '')" else "''"
                    val selectSyncStatus = if ("syncStatus" in existingColumns) "COALESCE(`syncStatus`, 'SYNCED')" else "'SYNCED'"
                    val selectLastUpdated = if ("lastUpdated" in existingColumns) "COALESCE(`lastUpdated`, 0)" else "0"
                    val selectLastReconciledAt = if ("lastReconciledAt" in existingColumns) "COALESCE(`lastReconciledAt`, 0)" else "0"
                    val selectBranchId = if ("branchId" in existingColumns) "COALESCE(`branchId`, '')" else "''"
                    val selectOriginatingUserUid = if ("originatingUserUid" in existingColumns) "COALESCE(`originatingUserUid`, '')" else "''"
                    val selectCanonicalProductId = if ("canonicalProductId" in existingColumns) "COALESCE(`canonicalProductId`, '')" else "''"

                    db.execSQL("""
                        INSERT INTO `inventory_items_temp` (
                            `id`, `name`, `dosage`, `stockQuantity`, `minRequiredStock`, `category`, `price`, `expiryDate`,
                            `batchNumber`, `supplier`, `unitForm`, `lastSoldDate`, `totalSoldQuantity`, `imageUri`, `brand`,
                            `salesStrategy`, `isFastMoving`, `globalId`, `syncStatus`, `lastUpdated`, `lastReconciledAt`,
                            `branchId`, `originatingUserUid`, `canonicalProductId`
                        )
                        SELECT 
                            $selectId, $selectName, $selectDosage, $selectStockQuantity, $selectMinRequiredStock, $selectCategory, $selectPrice, $selectExpiryDate,
                            $selectBatchNumber, $selectSupplier, $selectUnitForm, $selectLastSoldDate, $selectTotalSoldQuantity, $selectImageUri, $selectBrand,
                            $selectSalesStrategy, $selectIsFastMoving, $selectGlobalId, $selectSyncStatus, $selectLastUpdated, $selectLastReconciledAt,
                            $selectBranchId, $selectOriginatingUserUid, $selectCanonicalProductId
                        FROM `inventory_items`
                    """.trimIndent())

                    db.execSQL("DROP TABLE `inventory_items`")
                    db.execSQL("ALTER TABLE `inventory_items_temp` RENAME TO `inventory_items`")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_items_branchId_canonicalProductId` ON `inventory_items` (`branchId`, `canonicalProductId`)")
                } else {
                    db.execSQL("DROP TABLE `inventory_items_temp`")
                }
            } catch (e: Exception) {
                android.util.Log.e("PharmacyDatabase", "Error recreating inventory_items table: ${e.message}", e)
                throw e
            }
        }
        val MIGRATION_66_67 = object : Migration(66, 67) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Device-independent inventory identity:
                // - InventoryItem.globalId is the distributed product identity.
                // - InventoryBatch.inventoryItemGlobalId is the distributed parent link.
                // - inventoryItemId remains a local Room join key.
                database.execSQL("ALTER TABLE inventory_batches ADD COLUMN inventoryItemGlobalId TEXT NOT NULL DEFAULT ''")
                database.execSQL("UPDATE inventory_items SET globalId = 'LEGACY_INVENTORY_' || branchId || '_' || id WHERE globalId = '' OR globalId IS NULL")
                database.execSQL("UPDATE inventory_batches SET inventoryItemGlobalId = (SELECT globalId FROM inventory_items WHERE inventory_items.id = inventory_batches.inventoryItemId) WHERE inventoryItemGlobalId = '' OR inventoryItemGlobalId IS NULL")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_inventory_batches_inventoryItemGlobalId ON inventory_batches (inventoryItemGlobalId)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_inventory_batches_branchId_inventoryItemGlobalId ON inventory_batches (branchId, inventoryItemGlobalId)")
            }
        }
        val MIGRATION_60_61 = object : Migration(60, 61) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("DROP INDEX IF EXISTS `index_inventory_ledger_entries_referenceId_nonblank`")
                database.execSQL("DROP INDEX IF EXISTS `index_sync_outbox_clientTransactionId_nonblank`")
                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS `engagement_records` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `globalId` TEXT NOT NULL,
                        `clientTransactionId` TEXT NOT NULL,
                        `opportunityId` TEXT NOT NULL,
                        `opportunityType` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `triggerReason` TEXT NOT NULL,
                        `recommendedAction` TEXT NOT NULL,
                        `customerId` INTEGER NOT NULL,
                        `customerName` TEXT NOT NULL,
                        `branchId` TEXT NOT NULL,
                        `originatingUserUid` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `outcome` TEXT NOT NULL,
                        `communicationDraftId` INTEGER,
                        `outboundSmsLogId` INTEGER,
                        `scheduledFor` INTEGER,
                        `notes` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `lastEventAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        `version` INTEGER NOT NULL
                    )
                """.trimIndent())
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_engagement_records_globalId` ON `engagement_records` (`globalId`)")
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_engagement_records_clientTransactionId` ON `engagement_records` (`clientTransactionId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_engagement_records_branchId` ON `engagement_records` (`branchId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_engagement_records_customerId` ON `engagement_records` (`customerId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_engagement_records_opportunityId` ON `engagement_records` (`opportunityId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_engagement_records_updatedAt` ON `engagement_records` (`updatedAt`)")
                ensureRescueListingsSchema(database)
                ensureRescueCustodySchema(database)
            }
        }

        val MIGRATION_59_60 = object : Migration(59, 60) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("DROP INDEX IF EXISTS `index_inventory_ledger_entries_referenceId_nonblank`")
                database.execSQL("DROP INDEX IF EXISTS `index_sync_outbox_clientTransactionId_nonblank`")
                ensureSyncOutboxSchema(database)
                ensureRescueListingsSchema(database)
                ensureRescueCustodySchema(database)
            }
        }

        fun createNonblankUniqueIndexes(db: SupportSQLiteDatabase) {
            try {
                db.execSQL("DROP INDEX IF EXISTS `index_inventory_ledger_entries_referenceId_nonblank`")
                db.execSQL("DROP INDEX IF EXISTS `index_sync_outbox_clientTransactionId_nonblank`")
                // Preserve this legacy, pre-Room table on fresh installs as well as migrations.
                db.execSQL("""CREATE TABLE IF NOT EXISTS `ai_carousels` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `topicTitle` TEXT NOT NULL,
                    `caption` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `slidesJson` TEXT NOT NULL,
                    `visualTheme` TEXT NOT NULL
                )""".trimIndent())
                ensureSyncOutboxSchema(db)
                ensureRescueListingsSchema(db)
                ensureRescueCustodySchema(db)
            } catch (e: Exception) {
                android.util.Log.e("PharmacyDatabase", "Nonfatal error ensuring schema on DB open: ${e.message}", e)
            }
        }

        val DB_CALLBACK = object : RoomDatabase.Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                createNonblankUniqueIndexes(db)
            }
            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                createNonblankUniqueIndexes(db)
            }
        }

        @androidx.annotation.VisibleForTesting
        fun setTestInstance(instance: PharmacyDatabase?) {
            try {
                instance?.ensureNonblankUniqueIndexes()
            } catch (e: Exception) {
                android.util.Log.e("PharmacyDatabase", "Error in setTestInstance: ${e.message}", e)
            }
            INSTANCE = instance
        }

        fun getDatabase(context: Context): PharmacyDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    PharmacyDatabase::class.java,
                    "pharmacy_database"
                )
                .addMigrations(
                    MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_17_18, MIGRATION_22_23,
                    MIGRATION_24_25, MIGRATION_25_26, MIGRATION_26_27, MIGRATION_27_28, MIGRATION_28_29,
                    MIGRATION_29_30, MIGRATION_30_31, MIGRATION_31_32, MIGRATION_32_33, MIGRATION_33_34,
                    MIGRATION_34_35, MIGRATION_35_36, MIGRATION_36_37, MIGRATION_37_38, MIGRATION_38_39,
                    MIGRATION_39_40, MIGRATION_40_41, MIGRATION_41_42, MIGRATION_42_43, MIGRATION_43_44,
                    MIGRATION_44_45, MIGRATION_45_46, MIGRATION_46_47, MIGRATION_47_48, MIGRATION_48_49,
                    MIGRATION_49_50, MIGRATION_50_51, MIGRATION_51_52, MIGRATION_52_53, MIGRATION_53_54,
                    MIGRATION_54_55, MIGRATION_55_56, MIGRATION_56_57, MIGRATION_57_58, MIGRATION_58_59, MIGRATION_59_60, MIGRATION_60_61, MIGRATION_61_62,
                    MIGRATION_62_63, MIGRATION_63_64, MIGRATION_64_65, MIGRATION_65_66,
                    MIGRATION_66_67, MIGRATION_67_68, MIGRATION_68_69, MIGRATION_69_70,
                    MIGRATION_70_71, MIGRATION_71_72, MIGRATION_72_73, MIGRATION_73_74, MIGRATION_74_75, MIGRATION_75_76, MIGRATION_76_77, MIGRATION_77_78, MIGRATION_78_79, MIGRATION_79_80, MIGRATION_80_81, MIGRATION_81_82, MIGRATION_82_83
                )
                .addCallback(DB_CALLBACK)
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
