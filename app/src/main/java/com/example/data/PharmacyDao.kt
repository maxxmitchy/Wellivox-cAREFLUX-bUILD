package com.example.data
import com.example.domain.rescue.RescueLifecycle
import com.example.domain.rescue.RescueLifecycleRules

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface PharmacyDao {
    // --- Manual/Operations Tasks ---
    @Query("SELECT * FROM operations_tasks ORDER BY isCompleted ASC, createdAt DESC")
    fun getAllOperationTasks(): Flow<List<OperationTask>>

    @Query("SELECT * FROM operations_tasks WHERE id = :id LIMIT 1")
    suspend fun getOperationTaskById(id: Int): OperationTask?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOperationTask(task: OperationTask): Long

    @Query("SELECT * FROM operations_tasks WHERE branchId = :branchId AND isCompleted = 0 AND inventoryItemId = :inventoryItemId AND taskType = :taskType")
    suspend fun getActiveTasksForInventoryItemAndType(branchId: String, inventoryItemId: Int, taskType: String): List<OperationTask>

    @Delete
    suspend fun deleteOperationTask(task: OperationTask)

    @Update
    suspend fun updateOperationTask(task: OperationTask)

    // --- Receipts ---
    @Query("SELECT * FROM receipts ORDER BY timestamp DESC")
    fun getAllReceipts(): Flow<List<Receipt>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReceipt(receipt: Receipt)

    @Update
    suspend fun updateReceipt(receipt: Receipt)

    @Delete
    suspend fun deleteReceipt(receipt: Receipt)

    // --- Inventory Opers ---
    @Query("SELECT * FROM inventory_items ORDER BY name ASC")
    fun getAllInventoryItems(): Flow<List<InventoryItem>>

    @Query("SELECT * FROM inventory_items WHERE stockQuantity <= minRequiredStock")
    fun getLowStockItems(): Flow<List<InventoryItem>>

    @Query("SELECT * FROM inventory_items WHERE name = :name LIMIT 1")
    suspend fun getInventoryItemByName(name: String): InventoryItem?

    @Query("SELECT * FROM inventory_items WHERE name = :name COLLATE NOCASE")
    suspend fun getInventoryItemsByName(name: String): List<InventoryItem>

    @Query("SELECT * FROM inventory_items WHERE id = :id LIMIT 1")
    suspend fun getInventoryItemById(id: Int): InventoryItem?
    @Query("SELECT * FROM inventory_items WHERE globalId = :globalId AND branchId = :branchId LIMIT 1")
    suspend fun getInventoryItemByGlobalIdAndBranch(globalId: String, branchId: String): InventoryItem?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertInventoryItem(item: InventoryItem): Long

    @Update
    suspend fun updateInventoryItem(item: InventoryItem)

    @Delete
    suspend fun deleteInventoryItem(item: InventoryItem)

    @Query("DELETE FROM inventory_items WHERE id = :id")
    suspend fun deleteInventoryItemById(id: Int)


    // --- Daily Prescription Vol Opers ---
    @Query("SELECT * FROM prescription_volumes ORDER BY dateString DESC")
    fun getAllPrescriptionVolumes(): Flow<List<DailyPrescriptionVolume>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPrescriptionVolume(volume: DailyPrescriptionVolume)

    @Delete
    suspend fun deletePrescriptionVolume(volume: DailyPrescriptionVolume)


    // --- Customer Alerts Opers ---
    @Query("SELECT * FROM customer_alerts ORDER BY status DESC, timestamp DESC")
    fun getAllCustomerAlerts(): Flow<List<CustomerAlert>>

    @Query("SELECT * FROM customer_alerts WHERE id = :id LIMIT 1")
    suspend fun getCustomerAlertById(id: Int): CustomerAlert?

    @Query("SELECT * FROM customer_alerts WHERE globalId = :globalId LIMIT 1")
    suspend fun getCustomerAlertByGlobalId(globalId: String): CustomerAlert?

    @Query("SELECT * FROM customer_alerts WHERE clientTransactionId = :clientTxId LIMIT 1")
    suspend fun getCustomerAlertByClientTxId(clientTxId: String): CustomerAlert?

    @Query("SELECT * FROM customer_alerts WHERE branchId = :branchId ORDER BY status DESC, timestamp DESC")
    fun getCustomerAlertsByBranch(branchId: String): Flow<List<CustomerAlert>>

    @Query("SELECT * FROM customer_alerts WHERE branchId = :branchId ORDER BY status DESC, timestamp DESC")
    suspend fun getCustomerAlertsByBranchDirect(branchId: String): List<CustomerAlert>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCustomerAlert(alert: CustomerAlert): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCustomerAlertOutbox(outbox: com.example.data.sync.SyncOutboxRecord): Long

    @Transaction
    suspend fun insertCustomerAlertAndOutbox(
        alert: CustomerAlert,
        outbox: com.example.data.sync.SyncOutboxRecord
    ): Long {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) {
            throw IllegalArgumentException("Outbox lineage missing")
        }
        val existing = alert.clientTransactionId
            .takeIf { it.isNotBlank() }
            ?.let { getCustomerAlertByClientTxId(it) }
        if (existing != null) return existing.id.toLong()

        val alertId = insertCustomerAlert(alert)
        val payload = org.json.JSONObject(outbox.payloadJson)
        payload.put("id", alertId)
        payload.put("globalId", alert.globalId)
        payload.put("clientTransactionId", alert.clientTransactionId)
        insertCustomerAlertOutbox(
            outbox.copy(
                entityId = alertId.toString(),
                clientTransactionId = alert.clientTransactionId,
                payloadJson = payload.toString()
            )
        )
        return alertId
    }

    @Update
    suspend fun updateCustomerAlert(alert: CustomerAlert)

    @Delete
    suspend fun deleteCustomerAlert(alert: CustomerAlert)

    @Query("DELETE FROM customer_alerts WHERE id = :id")
    suspend fun deleteCustomerAlertById(id: Int)
    
    // --- Closed-loop Engagements ---
    @Query("SELECT * FROM engagement_records WHERE branchId = :branchId ORDER BY updatedAt DESC")
    fun getEngagementsForBranch(branchId: String): Flow<List<EngagementRecord>>

    @Query("SELECT * FROM engagement_records WHERE branchId = :branchId ORDER BY updatedAt DESC")
    suspend fun getEngagementsForBranchDirect(branchId: String): List<EngagementRecord>

    @Query("SELECT * FROM engagement_records WHERE globalId = :globalId LIMIT 1")
    suspend fun getEngagementByGlobalId(globalId: String): EngagementRecord?

    @Query("SELECT * FROM engagement_records WHERE clientTransactionId = :clientTransactionId LIMIT 1")
    suspend fun getEngagementByClientTransactionId(clientTransactionId: String): EngagementRecord?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEngagementRecord(record: EngagementRecord): Long

    @Update
    suspend fun updateEngagementRecord(record: EngagementRecord)

    @Transaction
    suspend fun upsertEngagementAndOutbox(record: EngagementRecord, outbox: com.example.data.sync.SyncOutboxRecord) {
        require(outbox.branchId.isNotBlank() && outbox.originatingUserUid.isNotBlank()) { "Engagement outbox lineage missing" }
        val existing = getEngagementByGlobalId(record.globalId)
        if (existing == null) insertEngagementRecord(record) else updateEngagementRecord(record.copy(id = existing.id))
        val existingOutbox = getOutboxRecordByClientTxId(record.clientTransactionId)
        if (existingOutbox == null) {
            insertOutboxRecord(outbox.copy(entityId = record.globalId))
        } else {
            updateOutboxRecord(
                existingOutbox.copy(
                    entityType = outbox.entityType,
                    entityId = record.globalId,
                    operationType = outbox.operationType,
                    payloadJson = outbox.payloadJson,
                    branchId = outbox.branchId,
                    status = "PENDING",
                    retryCount = 0,
                    lastAttemptAt = 0L,
                    errorMessage = null,
                    processingToken = ""
                )
            )
        }
    }

    // --- Customers Opers ---
    @Query("SELECT * FROM customers ORDER BY name ASC")
    fun getAllCustomers(): Flow<List<Customer>>

    @Query("SELECT * FROM customers WHERE id = :id LIMIT 1")
    suspend fun getCustomerById(id: Int): Customer?

    @Query("SELECT * FROM customers WHERE globalId = :globalId LIMIT 1")
    suspend fun getCustomerByGlobalId(globalId: String): Customer?

    @Query("SELECT * FROM customers WHERE clientTransactionId = :clientTransactionId LIMIT 1")
    suspend fun getCustomerByClientTransactionId(clientTransactionId: String): Customer?

    @Query("SELECT c.* FROM customers c INNER JOIN customer_branches cb ON c.id = cb.customerId WHERE cb.branchId = :branchId ORDER BY c.name ASC")
    fun getCustomersForBranch(branchId: String): Flow<List<Customer>>

    @Query("SELECT c.* FROM customers c INNER JOIN customer_branches cb ON c.id = cb.customerId WHERE cb.branchId = :branchId ORDER BY c.name ASC")
    suspend fun getCustomersForBranchDirect(branchId: String): List<Customer>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCustomer(customer: Customer): Long

    @Update
    suspend fun updateCustomer(customer: Customer)

    @Delete
    suspend fun deleteCustomerInternal(customer: Customer)

    @Query("DELETE FROM customer_medications WHERE customerId = :customerId")
    suspend fun deleteMedicationsForCustomer(customerId: Int)

    @Query("DELETE FROM clinical_interventions WHERE customerId = :customerId")
    suspend fun deleteInterventionsForCustomer(customerId: Int)

    @Transaction
    suspend fun deleteCustomer(customer: Customer) {
        deleteMedicationsForCustomer(customer.id)
        deleteInterventionsForCustomer(customer.id)
        deleteCustomerInternal(customer)
    }

    // --- Customer Meds Opers ---
    @Query("SELECT * FROM customer_medications")
    fun getAllCustomerMedications(): Flow<List<CustomerMedication>>

    @Query("SELECT * FROM customer_medications WHERE id = :id LIMIT 1")
    suspend fun getCustomerMedicationById(id: Int): CustomerMedication?

    @Query("SELECT * FROM customer_medications WHERE globalId = :globalId LIMIT 1")
    suspend fun getCustomerMedicationByGlobalId(globalId: String): CustomerMedication?

    @Query("SELECT * FROM customer_medications WHERE clientTransactionId = :clientTxId LIMIT 1")
    suspend fun getCustomerMedicationByClientTxId(clientTxId: String): CustomerMedication?

    @Query("SELECT * FROM customer_medications WHERE customerId = :customerId")
    fun getMedicationsForCustomer(customerId: Int): Flow<List<CustomerMedication>>

    @Query("SELECT * FROM customer_medications WHERE branchId = :branchId ORDER BY dateAdded DESC")
    fun getCustomerMedicationsByBranch(branchId: String): Flow<List<CustomerMedication>>

    @Query("SELECT * FROM customer_medications WHERE branchId = :branchId ORDER BY dateAdded DESC")
    suspend fun getCustomerMedicationsByBranchDirect(branchId: String): List<CustomerMedication>

    @Query("SELECT * FROM customer_medications WHERE customerId = :customerId AND branchId = :branchId ORDER BY dateAdded DESC")
    fun getCustomerMedicationsForCustomerAndBranch(customerId: Int, branchId: String): Flow<List<CustomerMedication>>

    @Query("SELECT * FROM customer_medications WHERE customerId = :customerId AND branchId = :branchId ORDER BY dateAdded DESC")
    suspend fun getCustomerMedicationsForCustomerAndBranchDirect(customerId: Int, branchId: String): List<CustomerMedication>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCustomerMedication(medication: CustomerMedication): Long

    @Update
    suspend fun updateCustomerMedication(medication: CustomerMedication)

    @Delete
    suspend fun deleteCustomerMedication(medication: CustomerMedication)

    // --- Clinical Interventions Opers ---
    @Query("SELECT * FROM clinical_interventions ORDER BY dateAdded DESC")
    fun getAllClinicalInterventions(): Flow<List<ClinicalIntervention>>

    @Query("SELECT * FROM clinical_interventions WHERE id = :id LIMIT 1")
    suspend fun getClinicalInterventionById(id: Int): ClinicalIntervention?

    @Query("SELECT * FROM clinical_interventions WHERE globalId = :globalId LIMIT 1")
    suspend fun getClinicalInterventionByGlobalId(globalId: String): ClinicalIntervention?

    @Query("SELECT * FROM clinical_interventions WHERE clientTransactionId = :clientTxId LIMIT 1")
    suspend fun getClinicalInterventionByClientTxId(clientTxId: String): ClinicalIntervention?

    @Query("SELECT * FROM clinical_interventions WHERE branchId = :branchId ORDER BY dateAdded DESC")
    fun getClinicalInterventionsByBranch(branchId: String): Flow<List<ClinicalIntervention>>

    @Query("SELECT * FROM clinical_interventions WHERE branchId = :branchId ORDER BY dateAdded DESC")
    suspend fun getClinicalInterventionsByBranchDirect(branchId: String): List<ClinicalIntervention>

    @Query("SELECT * FROM clinical_interventions WHERE customerId = :customerId ORDER BY dateAdded DESC")
    fun getClinicalInterventionsForCustomer(customerId: Int): Flow<List<ClinicalIntervention>>

    @Query("SELECT * FROM clinical_interventions WHERE customerId = :customerId AND branchId = :branchId ORDER BY dateAdded DESC")
    fun getClinicalInterventionsForCustomerAndBranch(customerId: Int, branchId: String): Flow<List<ClinicalIntervention>>

    @Query("SELECT * FROM clinical_interventions WHERE customerId = :customerId AND branchId = :branchId ORDER BY dateAdded DESC")
    suspend fun getClinicalInterventionsForCustomerAndBranchDirect(customerId: Int, branchId: String): List<ClinicalIntervention>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertClinicalIntervention(intervention: ClinicalIntervention): Long

    @Update
    suspend fun updateClinicalIntervention(intervention: ClinicalIntervention)

    @Delete
    suspend fun deleteClinicalIntervention(intervention: ClinicalIntervention)

    // --- Triage Encounters ---
    @Query("SELECT * FROM triage_encounters ORDER BY startedAt DESC")
    fun getAllTriageEncounters(): Flow<List<com.example.data.triage.TriageEncounter>>

    @Query("SELECT * FROM triage_encounters WHERE encounterId = :encounterId LIMIT 1")
    suspend fun getTriageEncounterById(encounterId: String): com.example.data.triage.TriageEncounter?

    @Query("SELECT * FROM triage_encounters WHERE clientTransactionId = :clientTxId LIMIT 1")
    suspend fun getTriageEncounterByClientTxId(clientTxId: String): com.example.data.triage.TriageEncounter?

    @Query("SELECT * FROM triage_encounters WHERE branchId = :branchId ORDER BY startedAt DESC")
    fun getTriageEncountersByBranch(branchId: String): Flow<List<com.example.data.triage.TriageEncounter>>

    @Query("SELECT * FROM triage_encounters WHERE branchId = :branchId ORDER BY startedAt DESC")
    suspend fun getTriageEncountersByBranchDirect(branchId: String): List<com.example.data.triage.TriageEncounter>

    @Query("SELECT * FROM triage_encounters WHERE patientId = :patientId AND branchId = :branchId ORDER BY startedAt DESC")
    fun getTriageEncountersForPatientAndBranch(patientId: Int, branchId: String): Flow<List<com.example.data.triage.TriageEncounter>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTriageEncounter(encounter: com.example.data.triage.TriageEncounter)

    @Update
    suspend fun updateTriageEncounter(encounter: com.example.data.triage.TriageEncounter)

    @Delete
    suspend fun deleteTriageEncounter(encounter: com.example.data.triage.TriageEncounter)

    // --- AI Carousels Opers ---
    @Query("SELECT * FROM ai_carousels ORDER BY createdAt DESC")
    fun getAllAICarousels(): Flow<List<AICarousel>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAICarousel(carousel: AICarousel): Long

    @Delete
    suspend fun deleteAICarousel(carousel: AICarousel)

    @Query("DELETE FROM operations_tasks")
    suspend fun clearOperationTasks()

    @Query("DELETE FROM receipts")
    suspend fun clearReceipts()
    
    @Query("DELETE FROM inventory_items")
    suspend fun clearInventoryItems()
    
    @Query("DELETE FROM prescription_volumes")
    suspend fun clearPrescriptionVolumes()
    
    @Query("DELETE FROM customer_alerts")
    suspend fun clearCustomerAlerts()
    
    @Query("DELETE FROM customers")
    suspend fun clearCustomers()
    
    @Query("DELETE FROM customer_medications")
    suspend fun clearCustomerMedications()
    
    @Query("DELETE FROM clinical_interventions")
    suspend fun clearClinicalInterventions()
    
    @Query("DELETE FROM ai_carousels")
    suspend fun clearAICarousels()

    // --- Pharmacy Triage Knowledge Base Opers ---
    @Query("SELECT * FROM triage_conditions ORDER BY isFavorite DESC, conditionName ASC")
    fun getAllTriageConditions(): Flow<List<TriageCondition>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTriageCondition(condition: TriageCondition): Long

    @Update
    suspend fun updateTriageCondition(condition: TriageCondition)

    @Delete
    suspend fun deleteTriageCondition(condition: TriageCondition)

    @Query("SELECT * FROM triage_conditions WHERE id = :id")
    suspend fun getTriageConditionById(id: Int): TriageCondition?

    @Query("DELETE FROM triage_conditions")
    suspend fun clearTriageConditions()

    // --- Medication Sales Opers ---
    @Query("SELECT * FROM medication_sales ORDER BY dateSold DESC")
    fun getAllMedicationSales(): Flow<List<MedicationSale>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMedicationSale(sale: MedicationSale)

    @Query("DELETE FROM medication_sales")
    suspend fun clearMedicationSales()

    // --- Rescue Listings Opers ---
    @Query("SELECT * FROM rescue_listings ORDER BY listedAt DESC")
    fun getAllRescueListings(): Flow<List<RescueListing>>

    @Query("SELECT * FROM rescue_listings WHERE firestoreId = :firestoreId LIMIT 1")
    suspend fun getRescueListingByFirestoreId(firestoreId: String): RescueListing?

    @Query("DELETE FROM rescue_listings WHERE firestoreId = :firestoreId")
    suspend fun deleteRescueListingByFirestoreId(firestoreId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRescueListing(listing: RescueListing)

    @Update
    suspend fun updateRescueListing(listing: RescueListing)

    @Query("DELETE FROM rescue_listings")
    suspend fun clearRescueListings()

    // --- Admin Audit Logs Opers ---
    @Query("SELECT * FROM admin_audit_logs ORDER BY timestamp DESC")
    fun getAllAdminAuditLogs(): Flow<List<AdminAuditLog>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAdminAuditLog(log: AdminAuditLog)

    @Query("DELETE FROM admin_audit_logs")
    suspend fun clearAdminAuditLogs()

    // --- Inventory Batches Opers ---
    @Query("SELECT * FROM inventory_batches ORDER BY expiryDate ASC")
    fun getAllInventoryBatches(): Flow<List<InventoryBatch>>

    @Query("SELECT * FROM inventory_batches WHERE id = :id LIMIT 1")
    suspend fun getBatchById(id: Int): InventoryBatch?

    @Query("SELECT * FROM inventory_batches WHERE id = :id AND branchId = :branchId LIMIT 1")
    suspend fun getBatchByIdAndBranchDirect(id: Int, branchId: String): InventoryBatch?

    @Query("SELECT * FROM inventory_batches WHERE inventoryItemId = :itemId ORDER BY expiryDate ASC")
    fun getBatchesForItem(itemId: Int): Flow<List<InventoryBatch>>

    @Query("SELECT * FROM inventory_batches WHERE inventoryItemId = :itemId ORDER BY expiryDate ASC")
    suspend fun getBatchesForItemDirect(itemId: Int): List<InventoryBatch>

    @Query("SELECT * FROM inventory_batches WHERE inventoryItemId = :itemId AND status = 'ACTIVE' ORDER BY expiryDate ASC")
    fun getActiveBatchesForItem(itemId: Int): Flow<List<InventoryBatch>>

    @Query("SELECT * FROM inventory_batches WHERE inventoryItemId = :itemId AND status = 'ACTIVE' ORDER BY expiryDate ASC")
    suspend fun getActiveBatchesForItemDirect(itemId: Int): List<InventoryBatch>

    @Query("SELECT * FROM inventory_batches WHERE inventoryItemId = :itemId AND batchNumber = :batchNumber LIMIT 1")
    suspend fun getBatchByItemAndBatchNumber(itemId: Int, batchNumber: String): InventoryBatch?

    @Query("SELECT * FROM inventory_batches WHERE branchId = :branchId ORDER BY expiryDate ASC")
    fun getBatchesForBranch(branchId: String): Flow<List<InventoryBatch>>

    @Query("SELECT * FROM inventory_batches WHERE branchId = :branchId ORDER BY expiryDate ASC")
    suspend fun getBatchesForBranchDirect(branchId: String): List<InventoryBatch>

    @Query("SELECT * FROM inventory_batches WHERE branchId = :branchId AND inventoryItemId = :itemId ORDER BY expiryDate ASC")
    fun getBatchesForItemAndBranch(itemId: Int, branchId: String): Flow<List<InventoryBatch>>

    @Query("SELECT * FROM inventory_batches WHERE branchId = :branchId AND inventoryItemId = :itemId ORDER BY expiryDate ASC")
    suspend fun getBatchesForItemAndBranchDirect(itemId: Int, branchId: String): List<InventoryBatch>

    @Query("SELECT * FROM inventory_batches WHERE branchId = :branchId AND inventoryItemId = :itemId AND status = 'ACTIVE' ORDER BY expiryDate ASC")
    fun getActiveBatchesForItemAndBranch(itemId: Int, branchId: String): Flow<List<InventoryBatch>>

    @Query("SELECT * FROM inventory_batches WHERE branchId = :branchId AND inventoryItemId = :itemId AND status = 'ACTIVE' ORDER BY expiryDate ASC")
    suspend fun getActiveBatchesForItemAndBranchDirect(itemId: Int, branchId: String): List<InventoryBatch>

    @Query("SELECT * FROM inventory_batches WHERE globalId = :globalId LIMIT 1")
    suspend fun getBatchByGlobalId(globalId: String): InventoryBatch?

    @Query("SELECT * FROM inventory_batches WHERE branchId = :branchId AND globalId = :globalId LIMIT 1")
    suspend fun getBatchByBranchAndGlobalId(branchId: String, globalId: String): InventoryBatch?

    @Query("SELECT * FROM inventory_batches WHERE branchId = :branchId AND inventoryItemId = :itemId AND batchNumber = :batchNumber LIMIT 1")
    suspend fun getBatchByBranchItemAndBatchNumber(branchId: String, itemId: Int, batchNumber: String): InventoryBatch?

    @Query("SELECT COUNT(*) FROM inventory_batches WHERE inventoryItemId = :itemId")
    suspend fun getBatchCountForItem(itemId: Int): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertInventoryBatch(batch: InventoryBatch): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertInventoryBatches(batches: List<InventoryBatch>): List<Long>

    @Update
    suspend fun updateInventoryBatch(batch: InventoryBatch)

    @Delete
    suspend fun deleteInventoryBatchInternal(batch: InventoryBatch)

    @Transaction
    suspend fun deleteInventoryBatch(batch: InventoryBatch) {
        deleteInventoryBatchInternal(batch)
    }

    @Query("DELETE FROM inventory_batches WHERE id = :id")
    suspend fun deleteInventoryBatchByIdInternal(id: Int)

    @Transaction
    suspend fun deleteInventoryBatchById(id: Int) {
        deleteInventoryBatchByIdInternal(id)
    }

    @Query("DELETE FROM inventory_batches")
    suspend fun clearInventoryBatchesInternal()

    @Transaction
    suspend fun clearInventoryBatches() {
        clearInventoryBatchesInternal()
    }

    // --- Outbound SMS / Messaging Logs Opers ---
    @Query("SELECT * FROM outbound_sms_logs ORDER BY timestamp DESC")
    fun getAllSmsLogs(): Flow<List<OutboundSmsLog>>

    @Query("SELECT * FROM outbound_sms_logs WHERE branchId = :branchId ORDER BY timestamp DESC")
    fun getSmsLogsForBranch(branchId: String): Flow<List<OutboundSmsLog>>

    @Query("SELECT * FROM outbound_sms_logs WHERE id = :id LIMIT 1")
    suspend fun getSmsLogById(id: Int): OutboundSmsLog?

    @Query("SELECT * FROM outbound_sms_logs WHERE globalId = :globalId LIMIT 1")
    suspend fun getSmsLogByGlobalId(globalId: String): OutboundSmsLog?

    @Query("SELECT * FROM outbound_sms_logs WHERE clientTransactionId = :clientTransactionId LIMIT 1")
    suspend fun getSmsLogByClientTransactionId(clientTransactionId: String): OutboundSmsLog?

    @Query("SELECT * FROM outbound_sms_logs WHERE twilioSid = :providerMessageId LIMIT 1")
    suspend fun getSmsLogByProviderMessageId(providerMessageId: String): OutboundSmsLog?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSmsLog(log: OutboundSmsLog): Long

    @Update
    suspend fun updateSmsLog(log: OutboundSmsLog)

    @Query("DELETE FROM outbound_sms_logs")
    suspend fun clearSmsLogs()

    // --- App Notifications Opers ---
    @Query("SELECT * FROM app_notifications WHERE id = :id LIMIT 1")
    suspend fun getAppNotificationById(id: Int): AppNotification?

    @Query("SELECT * FROM app_notifications WHERE globalId = :globalId LIMIT 1")
    suspend fun getAppNotificationByGlobalId(globalId: String): AppNotification?

    @Query("SELECT * FROM app_notifications WHERE clientTransactionId = :clientTransactionId LIMIT 1")
    suspend fun getAppNotificationByClientTransactionId(clientTransactionId: String): AppNotification?

    @Query("SELECT * FROM app_notifications WHERE branchId = :branchId ORDER BY createdAt DESC")
    fun getAppNotificationsForBranch(branchId: String): Flow<List<AppNotification>>

    @Query("SELECT * FROM app_notifications WHERE branchId = :branchId ORDER BY createdAt DESC")
    suspend fun getAppNotificationsForBranchDirect(branchId: String): List<AppNotification>

    @Query("""
        SELECT * FROM app_notifications 
        WHERE branchId = :branchId AND (
            (recipientScope = 'USER' AND recipientUid = :userUid AND recipientUid != '') OR
            (recipientScope = 'ROLE' AND recipientRole = :role AND recipientRole != '') OR
            (recipientScope = 'BRANCH')
        ) 
        ORDER BY createdAt DESC
    """)
    fun getAppNotificationsForUser(branchId: String, userUid: String, role: String): Flow<List<AppNotification>>

    @Query("""
        SELECT * FROM app_notifications 
        WHERE branchId = :branchId AND (
            (recipientScope = 'USER' AND recipientUid = :userUid AND recipientUid != '') OR
            (recipientScope = 'ROLE' AND recipientRole = :role AND recipientRole != '') OR
            (recipientScope = 'BRANCH')
        ) 
        ORDER BY createdAt DESC
    """)
    suspend fun getAppNotificationsForUserDirect(branchId: String, userUid: String, role: String): List<AppNotification>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAppNotification(notification: AppNotification): Long

    @Update
    suspend fun updateAppNotification(notification: AppNotification)

    @Delete
    suspend fun deleteAppNotification(notification: AppNotification)

    @Query("DELETE FROM app_notifications")
    suspend fun clearAppNotifications()

    // --- Expiry Alert Claims Opers ---
    @Query("SELECT * FROM expiry_alert_claims")
    fun getAllExpiryAlertClaims(): Flow<List<ExpiryAlertClaim>>

    @Query("SELECT * FROM expiry_alert_claims WHERE inventoryItemId = :itemId LIMIT 1")
    suspend fun getExpiryAlertClaimByItemId(itemId: Int): ExpiryAlertClaim?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExpiryAlertClaim(claim: ExpiryAlertClaim)

    @Query("DELETE FROM expiry_alert_claims")
    suspend fun clearExpiryAlertClaims()

    // --- Organizations Opers ---
    @Query("SELECT * FROM organizations LIMIT 1")
    fun getOrganization(): Flow<Organization?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrganization(org: Organization): Long

    // --- Users & Branch Access Opers ---
    @Query("SELECT * FROM users ORDER BY fullName ASC")
    fun getAllUsers(): Flow<List<User>>

    @Query("SELECT * FROM users WHERE id = :id LIMIT 1")
    suspend fun getUserById(id: Int): User?

    @Query("SELECT * FROM users WHERE globalId = :globalId LIMIT 1")
    suspend fun getUserByGlobalId(globalId: String): User?

    @Query("SELECT * FROM users WHERE phoneNumber = :phone LIMIT 1")
    suspend fun getUserByPhone(phone: String): User?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUser(user: User): Long

    @Update
    suspend fun updateUser(user: User)

    @Query("SELECT * FROM user_branch_access WHERE userId = :userId")
    fun getUserBranchAccess(userId: Int): Flow<List<UserBranchAccess>>

    @Query("SELECT * FROM user_branch_access WHERE userId = :userId")
    suspend fun getUserBranchAccessDirect(userId: Int): List<UserBranchAccess>

    @Query("SELECT * FROM user_branch_access WHERE userId = :userId AND branchId = :branchId LIMIT 1")
    suspend fun getUserBranchAccessForBranch(userId: Int, branchId: String): UserBranchAccess?

    @Query("SELECT uba.* FROM user_branch_access uba INNER JOIN users u ON uba.userId = u.id WHERE u.globalId = :userGlobalId")
    fun getUserBranchAccessByGlobalId(userGlobalId: String): Flow<List<UserBranchAccess>>

    @Query("SELECT uba.* FROM user_branch_access uba INNER JOIN users u ON uba.userId = u.id WHERE u.globalId = :userGlobalId")
    suspend fun getUserBranchAccessByGlobalIdDirect(userGlobalId: String): List<UserBranchAccess>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUserBranchAccess(access: UserBranchAccess): Long

    @Query("DELETE FROM user_branch_access WHERE userId = :userId AND branchId = :branchId")
    suspend fun deleteUserBranchAccess(userId: Int, branchId: String): Int

    @Query("DELETE FROM user_branch_access WHERE branchId = :branchId")
    suspend fun deleteBranchAccessForBranch(branchId: String): Int

    @Query("DELETE FROM user_branch_access WHERE userId = :userId")
    suspend fun deleteAllUserBranchAccess(userId: Int): Int

    // --- Customer Branch Opers ---
    @Query("SELECT * FROM customer_branches WHERE customerId = :customerId")
    fun getCustomerBranches(customerId: Int): Flow<List<CustomerBranch>>

    @Query("SELECT * FROM customer_branches WHERE customerId = :customerId")
    suspend fun getCustomerBranchesDirect(customerId: Int): List<CustomerBranch>

    @Query("SELECT * FROM customer_branches WHERE branchId = :branchId")
    fun getCustomerBranchesForBranch(branchId: String): Flow<List<CustomerBranch>>

    @Query("SELECT * FROM customer_branches WHERE branchId = :branchId")
    suspend fun getCustomerBranchesForBranchDirect(branchId: String): List<CustomerBranch>

    @Query("SELECT * FROM customer_branches WHERE customerId = :customerId AND branchId = :branchId LIMIT 1")
    fun getCustomerBranch(customerId: Int, branchId: String): Flow<CustomerBranch?>

    @Query("SELECT * FROM customer_branches WHERE customerId = :customerId AND branchId = :branchId LIMIT 1")
    suspend fun getCustomerBranchDirect(customerId: Int, branchId: String): CustomerBranch?

    @Query("SELECT * FROM customer_branches WHERE globalId = :globalId LIMIT 1")
    suspend fun getCustomerBranchByGlobalId(globalId: String): CustomerBranch?

    @Query("SELECT * FROM customer_branches WHERE clientTransactionId = :clientTxId LIMIT 1")
    suspend fun getCustomerBranchByClientTransactionId(clientTxId: String): CustomerBranch?

    @Query("SELECT COUNT(*) FROM customer_branches WHERE customerId = :customerId")
    suspend fun getCustomerBranchesCountForCustomer(customerId: Int): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCustomerBranch(cb: CustomerBranch): Long

    @Update
    suspend fun updateCustomerBranch(cb: CustomerBranch)

    @Delete
    suspend fun deleteCustomerBranch(cb: CustomerBranch)

    @Query("DELETE FROM customer_branches WHERE customerId = :customerId AND branchId = :branchId")
    suspend fun deleteCustomerBranchDirect(customerId: Int, branchId: String)

    // --- Double-Entry Inventory Ledger Opers ---
    @Query("SELECT * FROM inventory_ledger_entries ORDER BY timestamp DESC")
    fun getAllInventoryLedgerEntries(): Flow<List<InventoryLedgerEntry>>

    @Query("SELECT * FROM inventory_ledger_entries WHERE inventoryItemId = :itemId ORDER BY timestamp DESC")
    fun getLedgerEntriesByItem(itemId: Int): Flow<List<InventoryLedgerEntry>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertInventoryLedgerEntry(entry: InventoryLedgerEntry): Long

    @Query("SELECT COUNT(*) FROM inventory_ledger_entries WHERE inventoryItemId = :itemId")
    suspend fun getLedgerEntryCountForItem(itemId: Int): Int

    @Query("DELETE FROM inventory_ledger_entries")
    suspend fun clearInventoryLedgerEntries()

    @Query("SELECT * FROM inventory_ledger_entries WHERE referenceId = :referenceId LIMIT 1")
    suspend fun getLedgerEntryByReferenceId(referenceId: String): InventoryLedgerEntry?

    @Query("SELECT * FROM inventory_ledger_entries WHERE referenceId = :referenceId")
    suspend fun getLedgerEntriesByReferenceId(referenceId: String): List<InventoryLedgerEntry>

    @Transaction
    suspend fun executeCheckoutTransaction(
        updatedItem: InventoryItem,
        updatedBatches: List<InventoryBatch>,
        sale: MedicationSale,
        ledgerEntry: InventoryLedgerEntry,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ) {
        if (updatedItem.id <= 0) {
            throw IllegalArgumentException("Target InventoryItem id must be a positive integer: ${updatedItem.id}")
        }
        if (updatedItem.branchId.isBlank()) {
            throw IllegalArgumentException("Target InventoryItem branchId cannot be blank")
        }
        val existingItem = getInventoryItemById(updatedItem.id)
            ?: throw IllegalArgumentException("Target InventoryItem ${updatedItem.id} does not exist in local database")
        if (existingItem.branchId.isBlank() || existingItem.branchId != updatedItem.branchId) {
            throw IllegalArgumentException("Branch mismatch: existing item branch is '${existingItem.branchId}' but target item specifies '${updatedItem.branchId}'")
        }
        if (sale.branchId.isNotBlank() && sale.branchId != updatedItem.branchId) {
            throw IllegalArgumentException("Sale branchId (${sale.branchId}) does not match target item branchId (${updatedItem.branchId})")
        }
        if (ledgerEntry.inventoryItemId != updatedItem.id) {
            throw IllegalArgumentException("Ledger entry inventoryItemId (${ledgerEntry.inventoryItemId}) does not match target item (${updatedItem.id})")
        }
        if (ledgerEntry.branchId.isNotBlank() && ledgerEntry.branchId != updatedItem.branchId) {
            throw IllegalArgumentException("Ledger entry branchId (${ledgerEntry.branchId}) does not match target item branchId (${updatedItem.branchId})")
        }
        if (outboxRecord.branchId.isBlank() || outboxRecord.originatingUserUid.isBlank()) {
            throw IllegalArgumentException("Outbox lineage missing")
        }
        if (outboxRecord.branchId != updatedItem.branchId) {
            throw IllegalArgumentException("Outbox branchId (${outboxRecord.branchId}) does not match target item branchId (${updatedItem.branchId})")
        }
        if (outboxRecord.payloadJson.isBlank()) {
            throw IllegalArgumentException("Outbox payloadJson cannot be blank")
        }
        org.json.JSONObject(outboxRecord.payloadJson)

        if (updatedBatches.isEmpty()) {
            throw IllegalArgumentException("No batches provided for checkout deduction")
        }
        val now = System.currentTimeMillis()
        for (batch in updatedBatches) {
            if (batch.stockQuantity < 0) {
                throw IllegalArgumentException("Batch stockQuantity cannot be negative: ${batch.stockQuantity}")
            }
            if (batch.branchId.isBlank() || batch.branchId != updatedItem.branchId) {
                throw IllegalArgumentException("Batch branchId (${batch.branchId}) does not match target item branchId (${updatedItem.branchId})")
            }
            if (batch.globalId.isBlank()) {
                throw IllegalArgumentException("Batch ${batch.id} has blank globalId - runtime identity fabrication is forbidden")
            }
            if (batch.id != 0) {
                val existingBatch = getBatchByIdAndBranchDirect(batch.id, updatedItem.branchId)
                    ?: throw IllegalArgumentException("Batch ${batch.id} does not exist in branch ${updatedItem.branchId}")
                if (existingBatch.branchId.isBlank() || existingBatch.branchId != updatedItem.branchId) {
                    throw IllegalArgumentException("Existing batch branchId (${existingBatch.branchId}) does not match target item branchId (${updatedItem.branchId})")
                }
                if (existingBatch.globalId.isBlank()) {
                    throw IllegalArgumentException("Existing batch ${existingBatch.id} has blank globalId")
                }
                if (existingBatch.inventoryItemId != updatedItem.id) {
                    throw IllegalArgumentException("Existing batch ${batch.id} has inventoryItemId ${existingBatch.inventoryItemId} which does not match target item ${updatedItem.id}")
                }
            }
            val nextVersion = if (batch.version <= 0L) 1L else batch.version + 1L
            val batchUserUid = if (batch.originatingUserUid.isBlank()) outboxRecord.originatingUserUid else batch.originatingUserUid
            val batchToPersist = batch.copy(
                branchId = updatedItem.branchId,
                version = nextVersion,
                updatedAt = now,
                originatingUserUid = batchUserUid,
                globalId = batch.globalId
            )
            if (batch.id != 0) {
                updateInventoryBatch(batchToPersist)
            } else {
                insertInventoryBatch(batchToPersist.copy(inventoryItemId = updatedItem.id))
            }
        }
        val allAuthoritativeBatches = getBatchesForItemAndBranchDirect(updatedItem.id, updatedItem.branchId)
        val activeBatches = allAuthoritativeBatches.filter { it.status == BatchStatus.ACTIVE }
        val calculatedTotalStock = activeBatches.sumOf { it.stockQuantity }
        if (calculatedTotalStock < 0) {
            throw IllegalArgumentException("Item stockQuantity cannot be negative: $calculatedTotalStock")
        }
        val finalItem = updatedItem.copy(stockQuantity = calculatedTotalStock)
        updateInventoryItem(finalItem)
        insertMedicationSale(sale)
        val finalLedger = if (ledgerEntry.branchId.isBlank()) ledgerEntry.copy(branchId = updatedItem.branchId) else ledgerEntry
        insertInventoryLedgerEntry(finalLedger)
        insertOutboxRecord(outboxRecord)
    }

    @Transaction
    suspend fun executeInventoryBatchMutationTransaction(
        updatedItem: InventoryItem,
        updatedBatches: List<InventoryBatch>,
        ledgerEntry: InventoryLedgerEntry,
        outboxRecord: com.example.data.sync.SyncOutboxRecord,
        taskToUpdate: OperationTask? = null,
        taskOutboxRecord: com.example.data.sync.SyncOutboxRecord? = null
    ) {
        if (updatedItem.id <= 0) {
            throw IllegalArgumentException("Target InventoryItem id must be a positive integer: ${updatedItem.id}")
        }
        if (updatedItem.branchId.isBlank()) {
            throw IllegalArgumentException("Target InventoryItem branchId cannot be blank")
        }
        val existingItem = getInventoryItemById(updatedItem.id)
            ?: throw IllegalArgumentException("Target InventoryItem ${updatedItem.id} does not exist in local database")
        if (existingItem.branchId.isBlank() || existingItem.branchId != updatedItem.branchId) {
            throw IllegalArgumentException("Branch mismatch: existing item branch is '${existingItem.branchId}' but target item specifies '${updatedItem.branchId}'")
        }
        if (ledgerEntry.inventoryItemId != updatedItem.id) {
            throw IllegalArgumentException("Ledger entry inventoryItemId (${ledgerEntry.inventoryItemId}) does not match target item (${updatedItem.id})")
        }
        if (ledgerEntry.branchId.isNotBlank() && ledgerEntry.branchId != updatedItem.branchId) {
            throw IllegalArgumentException("Ledger entry branchId (${ledgerEntry.branchId}) does not match target item branchId (${updatedItem.branchId})")
        }
        if (outboxRecord.branchId.isBlank() || outboxRecord.originatingUserUid.isBlank()) {
            throw IllegalArgumentException("Outbox lineage missing")
        }
        if (outboxRecord.branchId != updatedItem.branchId) {
            throw IllegalArgumentException("Outbox branchId (${outboxRecord.branchId}) does not match target item branchId (${updatedItem.branchId})")
        }
        if (outboxRecord.payloadJson.isBlank()) {
            throw IllegalArgumentException("Outbox payloadJson cannot be blank")
        }
        org.json.JSONObject(outboxRecord.payloadJson)

        // Durable Outbox & Ledger Idempotency claim: claim idempotency key atomically BEFORE applying inventory effects
        val finalLedger = if (ledgerEntry.branchId.isBlank()) ledgerEntry.copy(branchId = updatedItem.branchId) else ledgerEntry
        if (finalLedger.referenceId.isNotBlank()) {
            val existing = getLedgerEntryByReferenceId(finalLedger.referenceId)
            if (existing != null) {
                if (taskToUpdate != null) {
                    updateOperationTask(taskToUpdate)
                }
                if (taskOutboxRecord != null) {
                    if (taskOutboxRecord.branchId.isBlank() || taskOutboxRecord.originatingUserUid.isBlank()) {
                        throw IllegalArgumentException("Task outbox lineage missing")
                    }
                    if (taskOutboxRecord.payloadJson.isNotBlank()) org.json.JSONObject(taskOutboxRecord.payloadJson)
                    insertOutboxRecord(taskOutboxRecord)
                }
                return
            }
            val claimId = insertInventoryLedgerEntry(finalLedger)
            if (claimId == -1L) {
                // Concurrently claimed by another execution; do not double-apply inventory effects
                if (taskToUpdate != null) {
                    updateOperationTask(taskToUpdate)
                }
                if (taskOutboxRecord != null) {
                    if (taskOutboxRecord.branchId.isBlank() || taskOutboxRecord.originatingUserUid.isBlank()) {
                        throw IllegalArgumentException("Task outbox lineage missing")
                    }
                    if (taskOutboxRecord.payloadJson.isNotBlank()) org.json.JSONObject(taskOutboxRecord.payloadJson)
                    insertOutboxRecord(taskOutboxRecord)
                }
                return
            }
        }

        if (updatedBatches.isEmpty()) {
            throw IllegalArgumentException("No batches provided for physical inventory mutation")
        }
        // Active Rescue custody reserves its physical batch for the dedicated
        // Rescue sale transaction. Generic mutations must fail closed.
        for (batch in updatedBatches) {
            if (batch.id <= 0 || batch.globalId.isBlank()) continue
            val activeCustody = getRescueCustodyByBatchGlobalId(batch.globalId)
            if (activeCustody != null &&
                activeCustody.status == "IN_CUSTODY" &&
                activeCustody.recipientBranchId == updatedItem.branchId
            ) {
                throw IllegalStateException(
                    "Generic inventory mutation is blocked for Rescue batch " +
                        batch.globalId + "; use the Rescue sale transaction while custody is active"
                )
            }
        }
        val now = System.currentTimeMillis()
        for (batch in updatedBatches) {
            if (batch.stockQuantity < 0) {
                throw IllegalArgumentException("Batch stockQuantity cannot be negative: ${batch.stockQuantity}")
            }
            if (batch.branchId.isNotBlank() && batch.branchId != updatedItem.branchId) {
                throw IllegalArgumentException("Batch branchId (${batch.branchId}) does not match target item branchId (${updatedItem.branchId})")
            }
            val nextVersion = if (batch.version <= 0L) 1L else batch.version + 1L
            val batchBranchId = if (batch.branchId.isBlank()) updatedItem.branchId else batch.branchId
            val batchUserUid = if (batch.originatingUserUid.isBlank()) outboxRecord.originatingUserUid else batch.originatingUserUid
            val batchGlobalId = if (batch.globalId.isBlank()) java.util.UUID.randomUUID().toString() else batch.globalId
            val batchToPersist = batch.copy(
                branchId = batchBranchId,
                version = nextVersion,
                updatedAt = now,
                originatingUserUid = batchUserUid,
                globalId = batchGlobalId
            )
            if (batch.id != 0) {
                if (batch.inventoryItemId != updatedItem.id) {
                    throw IllegalArgumentException("Existing batch ${batch.id} has inventoryItemId ${batch.inventoryItemId} which does not match target item ${updatedItem.id}")
                }
                val existingBatch = getBatchByIdAndBranchDirect(batch.id, updatedItem.branchId)
                    ?: throw IllegalArgumentException("Batch ${batch.id} does not exist in branch ${updatedItem.branchId}")
                updateInventoryBatch(batchToPersist)
            } else {
                insertInventoryBatch(batchToPersist.copy(inventoryItemId = updatedItem.id))
            }
        }
        val allAuthoritativeBatches = getBatchesForItemAndBranchDirect(updatedItem.id, updatedItem.branchId)
        val activeBatches = allAuthoritativeBatches.filter { it.status == BatchStatus.ACTIVE }
        val calculatedTotalStock = activeBatches.sumOf { it.stockQuantity }
        if (calculatedTotalStock < 0) {
            throw IllegalArgumentException("Item stockQuantity cannot be negative: $calculatedTotalStock")
        }
        val finalItem = updatedItem.copy(stockQuantity = calculatedTotalStock)
        updateInventoryItem(finalItem)
        if (finalLedger.referenceId.isBlank()) {
            insertInventoryLedgerEntry(finalLedger)
        }

        val authoritativeOutboxRecord = if (outboxRecord.entityType == "INVENTORY") {
            try {
                val json = org.json.JSONObject(outboxRecord.payloadJson)
                json.put("stockQuantity", calculatedTotalStock)
                json.put("lastUpdated", now)
                outboxRecord.copy(payloadJson = json.toString())
            } catch (e: Exception) {
                throw IllegalStateException("Failed to construct authoritative INVENTORY outbox record with calculated aggregate $calculatedTotalStock: ${e.message}", e)
            }
        } else {
            outboxRecord
        }
        insertOutboxRecord(authoritativeOutboxRecord)

        if (taskToUpdate != null) {
            updateOperationTask(taskToUpdate)
        }
        if (taskOutboxRecord != null) {
            if (taskOutboxRecord.branchId.isBlank() || taskOutboxRecord.originatingUserUid.isBlank()) {
                throw IllegalArgumentException("Task outbox lineage missing")
            }
            if (taskOutboxRecord.payloadJson.isNotBlank()) org.json.JSONObject(taskOutboxRecord.payloadJson)
            insertOutboxRecord(taskOutboxRecord)
        }
    }

    // --- Authoritative Physical Inventory Intake & Mutation Domain Primitives ---

    @Transaction
    suspend fun executeAuthoritativeInventoryIntake(
        inventoryItemId: Int,
        branchId: String,
        batchNumber: String,
        expiryDate: Long,
        quantityReceived: Int,
        unitCost: Double,
        sellingPrice: Double? = null,
        supplierName: String = "",
        originatingUserUid: String,
        referenceId: String,
        ledgerNotes: String = "",
        creditAccount: String? = null
    ): AuthoritativeInventoryIntakeResult {
        if (inventoryItemId <= 0) throw IllegalArgumentException("inventoryItemId must be a positive integer: $inventoryItemId")
        if (branchId.isBlank()) throw IllegalArgumentException("branchId cannot be blank for inventory intake")
        if (originatingUserUid.isBlank()) throw IllegalArgumentException("originatingUserUid cannot be blank for inventory intake")
        if (quantityReceived <= 0) throw IllegalArgumentException("quantityReceived must be > 0: $quantityReceived")
        if (unitCost < 0.0) throw IllegalArgumentException("unitCost cannot be negative: $unitCost")
        if (batchNumber.isBlank()) throw IllegalArgumentException("batchNumber cannot be blank")
        if (batchNumber.startsWith("MIGRATED-LEGACY-") || batchNumber.startsWith("LOT-") ||
            batchNumber.equals("N/A", ignoreCase = true) || batchNumber.equals("None", ignoreCase = true)
        ) {
            throw IllegalArgumentException("Synthetic or placeholder batch number rejected: $batchNumber")
        }
        val now = System.currentTimeMillis()
        if (expiryDate <= now) {
            throw IllegalArgumentException("expiryDate must be in the future (expiryDate=$expiryDate, now=$now)")
        }

        val inventoryItem = getInventoryItemById(inventoryItemId)
            ?: throw IllegalArgumentException("InventoryItem $inventoryItemId does not exist in local database")
        if (inventoryItem.branchId.isBlank() || inventoryItem.branchId != branchId) {
            throw IllegalArgumentException("Branch mismatch: item branch '${inventoryItem.branchId}' vs requested branch '$branchId'")
        }

        // 1. Authoritative Batch Creation by Inventory Engine
        val batchGlobalId = java.util.UUID.randomUUID().toString()
        val effectivePrice = if (sellingPrice != null && sellingPrice > 0.0) {
            sellingPrice
        } else if (inventoryItem.price > 0.0) {
            inventoryItem.price
        } else {
            unitCost * 1.3
        }
        val effectiveSupplier = if (supplierName.isNotBlank()) supplierName else inventoryItem.supplier

        val newBatch = InventoryBatch(
            inventoryItemId = inventoryItem.id,
            batchNumber = batchNumber,
            expiryDate = expiryDate,
            stockQuantity = quantityReceived,
            costPrice = unitCost,
            price = effectivePrice,
            supplier = effectiveSupplier,
            receivedAt = now,
            dateReceived = now,
            branchId = branchId,
            originatingUserUid = originatingUserUid,
            globalId = batchGlobalId,
            status = BatchStatus.ACTIVE,
            version = 1L,
            updatedAt = now
        )
        val batchId = insertInventoryBatch(newBatch)

        // 2. Authoritative Aggregate Calculation strictly by Inventory Engine (status == ACTIVE && expiryDate > now)
        val allBatches = getBatchesForItemAndBranchDirect(inventoryItem.id, branchId)
        val activeBatches = allBatches.filter { it.status == BatchStatus.ACTIVE && it.expiryDate > now }
        val calculatedTotalStock = activeBatches.sumOf { it.stockQuantity }
        if (calculatedTotalStock < 0) {
            throw IllegalArgumentException("Calculated stockQuantity cannot be negative: $calculatedTotalStock")
        }
        val updatedItem = inventoryItem.copy(
            stockQuantity = calculatedTotalStock,
            lastUpdated = now
        )
        updateInventoryItem(updatedItem)

        // 3. Authoritative Inventory Ledger Entry Creation
        val effectiveCreditAccount = creditAccount ?: if (effectiveSupplier.isNotBlank()) "SUPPLIER:$effectiveSupplier" else "SUPPLIER:Standard"
        val ledgerEntry = InventoryLedgerEntry(
            inventoryItemId = inventoryItem.id,
            itemName = inventoryItem.name,
            batchNumber = batchNumber,
            transactionType = "PURCHASE",
            quantity = quantityReceived,
            unitPrice = unitCost,
            totalValue = unitCost * quantityReceived,
            debitAccount = "INVENTORY:$branchId",
            creditAccount = effectiveCreditAccount,
            referenceId = referenceId,
            notes = if (ledgerNotes.isNotBlank()) ledgerNotes else "Physical Goods Intake: Batch $batchNumber ($quantityReceived units)",
            branchId = branchId,
            timestamp = now
        )
        val ledgerId = insertInventoryLedgerEntry(ledgerEntry)

        return AuthoritativeInventoryIntakeResult(
            batchId = batchId,
            batchGlobalId = batchGlobalId,
            calculatedAggregateStock = calculatedTotalStock,
            ledgerEntryId = ledgerId
        )
    }

    @Transaction
    suspend fun executeAuthoritativeInventorySupplierReturn(
        batchId: Long,
        branchId: String,
        returnQuantity: Int,
        supplierName: String,
        reason: String,
        referenceId: String,
        userUid: String
    ): AuthoritativeSupplierReturnResult {
        if (batchId <= 0) throw IllegalArgumentException("batchId must be a positive integer: $batchId")
        if (branchId.isBlank()) throw IllegalArgumentException("branchId cannot be blank")
        if (userUid.isBlank()) throw IllegalArgumentException("userUid cannot be blank")
        if (referenceId.isBlank()) throw IllegalArgumentException("referenceId cannot be blank")
        if (returnQuantity <= 0) throw IllegalArgumentException("returnQuantity must be > 0: $returnQuantity")

        val batch = getBatchByIdAndBranchDirect(batchId.toInt(), branchId)
            ?: throw IllegalArgumentException("Batch $batchId does not exist in branch $branchId")
        if (batch.status != BatchStatus.ACTIVE) {
            throw IllegalStateException("Cannot return from non-active batch (status: ${batch.status})")
        }
        if (batch.stockQuantity < returnQuantity) {
            throw IllegalArgumentException("Insufficient batch stock for return: available ${batch.stockQuantity}, requested $returnQuantity")
        }

        val inventoryItem = getInventoryItemById(batch.inventoryItemId)
            ?: throw IllegalArgumentException("InventoryItem ${batch.inventoryItemId} does not exist in local database")
        if (inventoryItem.branchId.isBlank() || inventoryItem.branchId != branchId) {
            throw IllegalArgumentException("Branch mismatch: item branch '${inventoryItem.branchId}' vs requested branch '$branchId'")
        }

        val now = System.currentTimeMillis()
        val newBatchStock = batch.stockQuantity - returnQuantity
        val newBatchStatus = if (newBatchStock == 0) BatchStatus.DEPLETED else batch.status
        val updatedBatch = batch.copy(
            stockQuantity = newBatchStock,
            status = newBatchStatus,
            updatedAt = now,
            version = batch.version + 1L,
            originatingUserUid = userUid
        )
        updateInventoryBatch(updatedBatch)

        val allBatches = getBatchesForItemAndBranchDirect(inventoryItem.id, branchId)
        val activeBatches = allBatches.filter { it.status == BatchStatus.ACTIVE && it.expiryDate > now }
        val calculatedStock = activeBatches.sumOf { it.stockQuantity }
        if (calculatedStock < 0) {
            throw IllegalArgumentException("Calculated stockQuantity cannot be negative: $calculatedStock")
        }
        val updatedItem = inventoryItem.copy(stockQuantity = calculatedStock, lastUpdated = now)
        updateInventoryItem(updatedItem)

        val ledgerEntry = InventoryLedgerEntry(
            inventoryItemId = inventoryItem.id,
            itemName = inventoryItem.name,
            batchNumber = batch.batchNumber,
            transactionType = "RETURN",
            quantity = -returnQuantity,
            unitPrice = batch.costPrice,
            totalValue = batch.costPrice * returnQuantity,
            debitAccount = if (supplierName.isNotBlank()) "SUPPLIER:$supplierName" else "SUPPLIER:Standard",
            creditAccount = "INVENTORY:$branchId",
            referenceId = referenceId,
            notes = "Supplier Return: $reason",
            branchId = branchId,
            timestamp = now
        )
        val ledgerId = insertInventoryLedgerEntry(ledgerEntry)

        return AuthoritativeSupplierReturnResult(
            updatedBatchStock = newBatchStock,
            calculatedAggregateStock = calculatedStock,
            ledgerEntryId = ledgerId
        )
    }

    @Transaction
    suspend fun executeQuarantineTaskAuthoritativeTransaction(
        taskId: Int,
        targetItemId: Int,
        branchId: String,
        actorName: String,
        actorUid: String,
        targetBatchId: Int?,
        targetBatchGlobalId: String?,
        verificationNotes: String? = null,
        verificationChannel: String = "SYSTEM_NOTIFICATION_SHADE"
    ): Boolean {
        if (taskId <= 0 || targetItemId <= 0 || branchId.isBlank() || actorUid.isBlank()) {
            throw IllegalArgumentException("Invalid parameters for quarantine task transaction: taskId=$taskId, targetItemId=$targetItemId, branchId=$branchId, actorUid=$actorUid")
        }

        // 1. Resolve authoritative task from database
        val task = getOperationTaskById(taskId)
            ?: throw IllegalArgumentException("Task $taskId not found in local database")

        // Durable Outbox & Quarantine Idempotency check
        val quarantineRefId = "QUARANTINE_TASK_${task.id}"
        val existingLedger = getLedgerEntryByReferenceId(quarantineRefId)
        if (task.isCompleted) {
            return true
        }

        // Validate branch ownership & lineage
        if (task.branchId.isBlank() || task.branchId != branchId) {
            throw IllegalArgumentException("Cross-branch authorization breach: Task branch (${task.branchId}) does not match requested branch ($branchId)")
        }
        if (task.inventoryItemId == null || task.inventoryItemId != targetItemId) {
            throw IllegalArgumentException("Task inventoryItemId (${task.inventoryItemId}) does not match target item ($targetItemId)")
        }
        if (task.originatingUserUid.isBlank()) {
            throw IllegalArgumentException("Task lineage missing originatingUserUid")
        }

        // Reject conflicting task and intent batch identities
        if (task.inventoryBatchId != null && targetBatchId != null && task.inventoryBatchId != targetBatchId) {
            throw IllegalArgumentException("Conflicting batch ID: task has ${task.inventoryBatchId}, intent has $targetBatchId")
        }
        if (!task.inventoryBatchGlobalId.isNullOrBlank() && !targetBatchGlobalId.isNullOrBlank() && task.inventoryBatchGlobalId != targetBatchGlobalId) {
            throw IllegalArgumentException("Conflicting batch global ID: task has ${task.inventoryBatchGlobalId}, intent has $targetBatchGlobalId")
        }

        val effectiveBatchId = task.inventoryBatchId ?: targetBatchId
        val effectiveBatchGlobalId = task.inventoryBatchGlobalId?.takeIf { it.isNotBlank() } ?: targetBatchGlobalId?.takeIf { it.isNotBlank() }

        if (effectiveBatchId == null && effectiveBatchGlobalId == null) {
            throw IllegalArgumentException("Ambiguous batch identity: Task $taskId / Intent has no deterministic batch ID")
        }

        // 2. Resolve parent inventory item from database
        val parentItem = getInventoryItemById(targetItemId)
            ?: throw IllegalArgumentException("Parent InventoryItem $targetItemId does not exist")
        if (parentItem.branchId.isBlank() || parentItem.branchId != branchId) {
            throw IllegalArgumentException("Parent item branchId (${parentItem.branchId}) does not match requested branch ($branchId)")
        }

        // 3. Resolve authoritative target batch from database using branch-scoped lookup
        val targetBatch: InventoryBatch = when {
            effectiveBatchId != null -> {
                val b = getBatchByIdAndBranchDirect(effectiveBatchId, branchId)
                    ?: throw IllegalArgumentException("Batch $effectiveBatchId in branch $branchId not found")
                if (b.inventoryItemId != targetItemId) {
                    throw IllegalArgumentException("Batch $effectiveBatchId inventoryItemId (${b.inventoryItemId}) does not match item $targetItemId")
                }
                if (effectiveBatchGlobalId != null && b.globalId != effectiveBatchGlobalId) {
                    throw IllegalArgumentException("Batch $effectiveBatchId globalId (${b.globalId}) does not match expected $effectiveBatchGlobalId")
                }
                b
            }
            effectiveBatchGlobalId != null -> {
                val b = getBatchByBranchAndGlobalId(branchId, effectiveBatchGlobalId)
                    ?: throw IllegalArgumentException("Batch with globalId $effectiveBatchGlobalId in branch $branchId not found")
                if (b.inventoryItemId != targetItemId) {
                    throw IllegalArgumentException("Batch ${b.id} inventoryItemId (${b.inventoryItemId}) does not match item $targetItemId")
                }
                b
            }
            else -> throw IllegalArgumentException("No deterministic batch ID provided")
        }

        // 4. Validate target batch is ACTIVE (or already QUARANTINED by this operation)
        if (targetBatch.status != BatchStatus.ACTIVE) {
            if (targetBatch.status == BatchStatus.QUARANTINED && (existingLedger != null || task.isCompleted)) {
                if (!task.isCompleted) {
                    val finalNotes = verificationNotes ?: "Quarantined physical batch '${targetBatch.batchNumber}' via 1-tap notification action shade."
                    val updatedTask = task.copy(
                        isCompleted = true,
                        verifiedBy = actorName,
                        verificationNotes = finalNotes,
                        verificationChannel = verificationChannel,
                        verifiedAt = System.currentTimeMillis()
                    )
                    updateOperationTask(updatedTask)
                }
                return true
            }
            throw IllegalStateException("Cannot quarantine non-active batch ${targetBatch.id} (current status: ${targetBatch.status})")
        }

        val now = System.currentTimeMillis()

        // 5. Create and insert InventoryLedgerEntry atomically BEFORE applying inventory mutations to claim idempotency key
        val ledgerEntry = InventoryLedgerEntry(
            inventoryItemId = parentItem.id,
            itemName = parentItem.name,
            batchNumber = targetBatch.batchNumber,
            transactionType = "QUARANTINE",
            debitAccount = "SUSPENSE:Quarantine",
            creditAccount = "BRANCH:$branchId",
            quantity = targetBatch.stockQuantity,
            unitPrice = targetBatch.price,
            totalValue = targetBatch.stockQuantity * targetBatch.price,
            referenceId = quarantineRefId,
            actorName = actorName,
            notes = "Quarantined via notification action: ${task.title}",
            timestamp = now,
            branchId = branchId
        )
        val claimId = insertInventoryLedgerEntry(ledgerEntry)
        if (claimId == -1L) {
            // Already claimed by a concurrent execution; ensure task is marked completed and return true
            if (!task.isCompleted) {
                val finalNotes = verificationNotes ?: "Quarantined physical batch '${targetBatch.batchNumber}' via 1-tap notification action shade."
                val updatedTask = task.copy(
                    isCompleted = true,
                    verifiedBy = actorName,
                    verificationNotes = finalNotes,
                    verificationChannel = verificationChannel,
                    verifiedAt = now
                )
                updateOperationTask(updatedTask)
            }
            return true
        }

        // 6. Apply QUARANTINED state
        val nextVersion = if (targetBatch.version <= 0L) 1L else targetBatch.version + 1L
        val quarantinedBatch = targetBatch.copy(
            status = BatchStatus.QUARANTINED,
            version = nextVersion,
            updatedAt = now
        )
        updateInventoryBatch(quarantinedBatch)

        // 7. Query database for authoritative post-mutation batch set
        val allAuthoritativeBatches = getBatchesForItemAndBranchDirect(targetItemId, branchId)
        val activeBatches = allAuthoritativeBatches.filter { it.status == BatchStatus.ACTIVE }
        val calculatedPostMutationStock = activeBatches.sumOf { it.stockQuantity }.coerceAtLeast(0)

        // 8. Persist InventoryItem.stockQuantity using database-derived value
        val finalItem = parentItem.copy(
            stockQuantity = calculatedPostMutationStock,
            lastUpdated = now
        )
        updateInventoryItem(finalItem)

        // 9. Construct and insert SyncOutboxRecord for InventoryItem with exact post-mutation aggregate
        val invMap: Map<String, Any> = mapOf(
            "id" to finalItem.id,
            "name" to finalItem.name,
            "dosage" to finalItem.dosage,
            "stockQuantity" to calculatedPostMutationStock,
            "minRequiredStock" to finalItem.minRequiredStock,
            "category" to finalItem.category,
            "price" to finalItem.price,
            "expiryDate" to finalItem.expiryDate,
            "batchNumber" to finalItem.batchNumber,
            "supplier" to finalItem.supplier,
            "unitForm" to finalItem.unitForm,
            "lastSoldDate" to finalItem.lastSoldDate,
            "totalSoldQuantity" to finalItem.totalSoldQuantity,
            "brand" to finalItem.brand,
            "salesStrategy" to finalItem.salesStrategy,
            "lastUpdated" to now,
            "branchId" to branchId,
            "originatingUserUid" to task.originatingUserUid,
            "imageUri" to (finalItem.imageUri ?: "")
        )
        val invOutbox = com.example.data.sync.SyncOutboxRecord(
            branchId = branchId,
            entityType = "INVENTORY",
            entityId = finalItem.id.toString(),
            operationType = "UPSERT",
            payloadJson = org.json.JSONObject(invMap).toString(),
            originatingUserUid = task.originatingUserUid,
            clientTransactionId = quarantineRefId
        )
        insertOutboxRecord(invOutbox)

        // 10. Complete/update OperationTask and insert Task Outbox
        val finalNotes = verificationNotes ?: "Quarantined physical batch '${targetBatch.batchNumber}' via 1-tap notification action shade."
        val updatedTask = task.copy(
            isCompleted = true,
            verifiedBy = actorName,
            verificationNotes = finalNotes,
            verificationChannel = verificationChannel,
            verifiedAt = now
        )
        updateOperationTask(updatedTask)

        val taskMap: Map<String, Any> = mapOf(
            "id" to updatedTask.id,
            "title" to updatedTask.title,
            "description" to updatedTask.description,
            "urgency" to updatedTask.urgency,
            "category" to updatedTask.category,
            "isCompleted" to true,
            "assignedToName" to (updatedTask.assignedToName ?: ""),
            "assignedToUid" to (updatedTask.assignedToUid ?: ""),
            "branchId" to updatedTask.branchId,
            "originatingUserUid" to updatedTask.originatingUserUid,
            "inventoryItemId" to (updatedTask.inventoryItemId ?: 0),
            "taskType" to (updatedTask.taskType ?: ""),
            "dueTimestamp" to (updatedTask.dueTimestamp ?: 0L),
            "verifiedBy" to actorName,
            "verifiedAt" to now,
            "verificationNotes" to finalNotes,
            "verificationChannel" to verificationChannel,
            "inventoryBatchId" to (updatedTask.inventoryBatchId ?: 0),
            "inventoryBatchGlobalId" to (updatedTask.inventoryBatchGlobalId ?: "")
        )
        val taskOutbox = com.example.data.sync.SyncOutboxRecord(
            branchId = branchId,
            entityType = "TASK",
            entityId = updatedTask.id.toString(),
            operationType = "UPSERT",
            payloadJson = org.json.JSONObject(taskMap).toString(),
            originatingUserUid = task.originatingUserUid,
            clientTransactionId = "${quarantineRefId}_TASK"
        )
        insertOutboxRecord(taskOutbox)

        return true
    }

    @Transaction
    suspend fun executeInitialStockIntakeTransaction(
        item: InventoryItem,
        initialBatch: InventoryBatch,
        ledgerEntry: InventoryLedgerEntry,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long {
        if (item.branchId.isBlank()) {
            throw IllegalArgumentException("Item branchId cannot be blank")
        }
        if (outboxRecord.branchId.isBlank() || outboxRecord.originatingUserUid.isBlank()) {
            throw IllegalArgumentException("Outbox lineage missing")
        }
        if (outboxRecord.branchId != item.branchId) {
            throw IllegalArgumentException("Outbox branchId (${outboxRecord.branchId}) does not match item branchId (${item.branchId})")
        }
        if (outboxRecord.payloadJson.isBlank()) {
            throw IllegalArgumentException("Outbox payloadJson cannot be blank")
        }
        if (ledgerEntry.branchId.isNotBlank() && ledgerEntry.branchId != item.branchId) {
            throw IllegalArgumentException("Ledger entry branchId (${ledgerEntry.branchId}) does not match item branchId (${item.branchId})")
        }
        if (initialBatch.stockQuantity < 0) {
            throw IllegalArgumentException("Initial batch stockQuantity cannot be negative: ${initialBatch.stockQuantity}")
        }
        val itemToInsert = item.copy(stockQuantity = initialBatch.stockQuantity)
        val itemId = insertInventoryItem(itemToInsert)
        val now = System.currentTimeMillis()
        val batchToInsert = initialBatch.copy(
            inventoryItemId = itemId.toInt(),
            branchId = if (initialBatch.branchId.isBlank()) item.branchId else initialBatch.branchId,
            originatingUserUid = if (initialBatch.originatingUserUid.isBlank()) outboxRecord.originatingUserUid else initialBatch.originatingUserUid,
            version = if (initialBatch.version <= 0L) 1L else initialBatch.version,
            updatedAt = now,
            globalId = if (initialBatch.globalId.isBlank()) java.util.UUID.randomUUID().toString() else initialBatch.globalId
        )
        insertInventoryBatch(batchToInsert)
        val ledgerToInsert = ledgerEntry.copy(
            inventoryItemId = itemId.toInt(),
            branchId = if (ledgerEntry.branchId.isBlank()) item.branchId else ledgerEntry.branchId
        )
        insertInventoryLedgerEntry(ledgerToInsert)
        
        val jsonObj = org.json.JSONObject(outboxRecord.payloadJson)
        jsonObj.put("id", itemId)
        jsonObj.put("stockQuantity", initialBatch.stockQuantity)
        val updatedOutbox = outboxRecord.copy(
            entityId = if (outboxRecord.entityId.isBlank() || outboxRecord.entityId == "0") itemId.toString() else outboxRecord.entityId,
            payloadJson = jsonObj.toString()
        )
        insertOutboxRecord(updatedOutbox)
        return itemId
    }

    @Transaction
    suspend fun insertInventoryBatchAndOutbox(batch: InventoryBatch, outbox: com.example.data.sync.SyncOutboxRecord): Long {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        val jsonObj = org.json.JSONObject(outbox.payloadJson)
        val now = System.currentTimeMillis()
        val batchToInsert = batch.copy(
            branchId = if (batch.branchId.isBlank()) outbox.branchId else batch.branchId,
            originatingUserUid = if (batch.originatingUserUid.isBlank()) outbox.originatingUserUid else batch.originatingUserUid,
            version = if (batch.version <= 0L) 1L else batch.version,
            updatedAt = if (batch.updatedAt <= 0L) now else batch.updatedAt,
            globalId = if (batch.globalId.isBlank()) java.util.UUID.randomUUID().toString() else batch.globalId
        )
        val id = insertInventoryBatch(batchToInsert)
        jsonObj.put("id", id)
        jsonObj.put("version", batchToInsert.version)
        jsonObj.put("globalId", batchToInsert.globalId)
        val updatedOutbox = outbox.copy(
            entityId = if (outbox.entityId.isBlank() || outbox.entityId == "0") id.toString() else outbox.entityId,
            payloadJson = jsonObj.toString()
        )
        insertOutboxRecord(updatedOutbox)
        return id
    }

    @Transaction
    suspend fun updateInventoryBatchAndOutbox(batch: InventoryBatch, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        val now = System.currentTimeMillis()
        val batchToUpdate = batch.copy(
            branchId = if (batch.branchId.isBlank()) outbox.branchId else batch.branchId,
            originatingUserUid = if (batch.originatingUserUid.isBlank()) outbox.originatingUserUid else batch.originatingUserUid,
            version = if (batch.version <= 0L) 1L else batch.version + 1L,
            updatedAt = now,
            globalId = if (batch.globalId.isBlank()) java.util.UUID.randomUUID().toString() else batch.globalId
        )
        val jsonObj = if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson) else org.json.JSONObject()
        jsonObj.put("version", batchToUpdate.version)
        jsonObj.put("globalId", batchToUpdate.globalId)
        val updatedOutbox = outbox.copy(
            payloadJson = jsonObj.toString()
        )
        updateInventoryBatch(batchToUpdate)
        insertOutboxRecord(updatedOutbox)
    }

    @Transaction
    suspend fun deleteInventoryBatchAndOutbox(batch: InventoryBatch, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson)
        deleteInventoryBatch(batch)
        insertOutboxRecord(outbox)
    }

    @Transaction
    suspend fun insertMedicationSaleAndOutbox(sale: MedicationSale, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson)
        insertMedicationSale(sale)
        insertOutboxRecord(outbox)
    }

    @Transaction
    suspend fun insertCustomerAndOutbox(customer: Customer, outbox: com.example.data.sync.SyncOutboxRecord): Long {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        val jsonObj = org.json.JSONObject(outbox.payloadJson)
        val id = insertCustomer(customer)
        jsonObj.put("id", id)
        val updatedOutbox = outbox.copy(
            entityId = if (outbox.entityId.isBlank() || outbox.entityId == "0") id.toString() else outbox.entityId,
            payloadJson = jsonObj.toString()
        )
        insertOutboxRecord(updatedOutbox)
        return id
    }

    @Transaction
    suspend fun updateCustomerAndOutbox(customer: Customer, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson)
        updateCustomer(customer)
        insertOutboxRecord(outbox)
    }

    @Transaction
    suspend fun deleteCustomerAndOutbox(customer: Customer, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson)
        deleteCustomer(customer)
        insertOutboxRecord(outbox)
    }

    @Transaction
    suspend fun insertCustomerMedicationAndOutbox(medication: CustomerMedication, outbox: com.example.data.sync.SyncOutboxRecord): Long {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        val jsonObj = org.json.JSONObject(outbox.payloadJson)
        val id = insertCustomerMedication(medication)
        jsonObj.put("id", id)
        val updatedOutbox = outbox.copy(
            entityId = if (outbox.entityId.isBlank() || outbox.entityId == "0") id.toString() else outbox.entityId,
            payloadJson = jsonObj.toString()
        )
        insertOutboxRecord(updatedOutbox)
        return id
    }

    @Transaction
    suspend fun updateCustomerMedicationAndOutbox(medication: CustomerMedication, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson)
        updateCustomerMedication(medication)
        insertOutboxRecord(outbox)
    }

    @Transaction
    suspend fun deleteCustomerMedicationAndOutbox(medication: CustomerMedication, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson)
        deleteCustomerMedication(medication)
        insertOutboxRecord(outbox)
    }

    @Transaction
    suspend fun insertClinicalInterventionAndOutbox(intervention: ClinicalIntervention, outbox: com.example.data.sync.SyncOutboxRecord): Long {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        val existing = intervention.clientTransactionId
            .takeIf { it.isNotBlank() }
            ?.let { getClinicalInterventionByClientTxId(it) }
        if (existing != null) return existing.id.toLong()

        val jsonObj = org.json.JSONObject(outbox.payloadJson)
        val id = insertClinicalIntervention(intervention)
        jsonObj.put("id", id)
        jsonObj.put("globalId", intervention.globalId)
        jsonObj.put("clientTransactionId", intervention.clientTransactionId)
        val updatedOutbox = outbox.copy(
            entityId = if (outbox.entityId.isBlank() || outbox.entityId == "0") id.toString() else outbox.entityId,
            payloadJson = jsonObj.toString(),
            clientTransactionId = intervention.clientTransactionId
        )
        insertOutboxRecord(updatedOutbox)
        return id
    }

    @Transaction
    suspend fun updateClinicalInterventionAndOutbox(intervention: ClinicalIntervention, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson)
        updateClinicalIntervention(intervention)
        insertOutboxRecord(outbox)
    }

    @Transaction
    suspend fun deleteClinicalInterventionAndOutbox(intervention: ClinicalIntervention, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson)
        deleteClinicalIntervention(intervention)
        insertOutboxRecord(outbox)
    }

    @Transaction
    suspend fun insertTriageEncounterAndOutbox(encounter: com.example.data.triage.TriageEncounter, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        val jsonObj = if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson) else org.json.JSONObject()
        insertTriageEncounter(encounter)
        jsonObj.put("encounterId", encounter.encounterId)
        val updatedOutbox = outbox.copy(
            entityId = encounter.encounterId,
            payloadJson = jsonObj.toString()
        )
        insertOutboxRecord(updatedOutbox)
    }

    @Transaction
    suspend fun insertInventoryItemAndOutbox(item: InventoryItem, outbox: com.example.data.sync.SyncOutboxRecord): Long {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        val jsonObj = org.json.JSONObject(outbox.payloadJson)
        val id = insertInventoryItem(item)
        jsonObj.put("id", id)
        val updatedOutbox = outbox.copy(
            entityId = if (outbox.entityId.isBlank() || outbox.entityId == "0") id.toString() else outbox.entityId,
            payloadJson = jsonObj.toString()
        )
        insertOutboxRecord(updatedOutbox)
        return id
    }

    @Transaction
    suspend fun updateInventoryItemAndOutbox(item: InventoryItem, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson)
        updateInventoryItem(item)
        insertOutboxRecord(outbox)
    }

    @Transaction
    suspend fun executeInventoryItemDeletionTransaction(
        item: InventoryItem,
        outbox: com.example.data.sync.SyncOutboxRecord
    ) {
        if (item.id <= 0) {
            throw IllegalArgumentException("Item id must be positive for deletion: ${item.id}")
        }
        if (item.branchId.isBlank()) {
            throw IllegalArgumentException("Item branchId cannot be blank for deletion")
        }
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) {
            throw IllegalArgumentException("Outbox lineage missing")
        }
        if (outbox.branchId != item.branchId) {
            throw IllegalArgumentException("Outbox branchId (${outbox.branchId}) does not match item branchId (${item.branchId})")
        }
        if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson)

        val existingItem = getInventoryItemById(item.id)
            ?: throw IllegalArgumentException("Item ${item.id} not found for deletion")
        if (existingItem.branchId.isBlank() || existingItem.branchId != item.branchId) {
            throw IllegalArgumentException("Cross-branch or missing tenant branch deletion forbidden: existing item branch is '${existingItem.branchId}' but requested branch is '${item.branchId}'")
        }
        val existingBatches = getBatchesForItemAndBranchDirect(item.id, item.branchId)
        val totalBatchesCount = existingBatches.size
        val ledgerCount = getLedgerEntryCountForItem(item.id)
        val saleAllocationCount = getSaleAllocationCountForItem(item.id)
        if (totalBatchesCount > 0 || ledgerCount > 0 || saleAllocationCount > 0) {
            throw IllegalStateException("Cannot hard-delete item ${item.id} (${item.name}): item has physical batch records or historical physical lineage (batches=$totalBatchesCount, ledger=$ledgerCount, sales=$saleAllocationCount). Item must be archived or marked inactive, not hard-deleted.")
        }
        deleteInventoryItem(item)
        insertOutboxRecord(outbox)
    }

    @Transaction
    suspend fun deleteInventoryItemAndOutbox(item: InventoryItem, outbox: com.example.data.sync.SyncOutboxRecord) {
        executeInventoryItemDeletionTransaction(item, outbox)
    }

    @Transaction
    suspend fun executeRemoteBatchIngestionTransaction(
        incomingBatch: InventoryBatch,
        syncTime: Long = System.currentTimeMillis()
    ): Boolean {
        if (incomingBatch.branchId.isBlank()) {
            throw IllegalArgumentException("Remote batch branchId cannot be blank")
        }
        if (incomingBatch.globalId.isBlank()) {
            throw IllegalArgumentException("Remote batch globalId cannot be blank")
        }
        if (incomingBatch.originatingUserUid.isBlank()) {
            throw IllegalArgumentException("Remote batch originatingUserUid cannot be blank")
        }
        if (incomingBatch.inventoryItemId <= 0) {
            throw IllegalArgumentException("Remote batch inventoryItemId must be positive: ${incomingBatch.inventoryItemId}")
        }
        val parentItem = getInventoryItemById(incomingBatch.inventoryItemId)
            ?: throw IllegalArgumentException("Parent item ${incomingBatch.inventoryItemId} does not exist for remote batch ${incomingBatch.globalId}")
        if (parentItem.branchId != incomingBatch.branchId) {
            throw IllegalArgumentException("Branch mismatch: parent item branch (${parentItem.branchId}) != remote batch branch (${incomingBatch.branchId})")
        }

        val localBatch = getBatchByBranchAndGlobalId(incomingBatch.branchId, incomingBatch.globalId)
        if (localBatch == null) {
            val batchToInsert = incomingBatch.copy(
                id = 0,
                version = if (incomingBatch.version <= 0L) 1L else incomingBatch.version,
                updatedAt = if (incomingBatch.updatedAt <= 0L) syncTime else incomingBatch.updatedAt
            )
            insertInventoryBatch(batchToInsert)
        } else {
            if (localBatch.branchId != incomingBatch.branchId || localBatch.globalId != incomingBatch.globalId || localBatch.inventoryItemId != incomingBatch.inventoryItemId) {
                throw IllegalArgumentException("Conflicting remote batch identity for globalId ${incomingBatch.globalId}")
            }
            if (incomingBatch.version > localBatch.version || (incomingBatch.version == localBatch.version && incomingBatch.updatedAt > localBatch.updatedAt)) {
                val batchToUpdate = incomingBatch.copy(
                    id = localBatch.id
                )
                updateInventoryBatch(batchToUpdate)
            } else {
                // Incoming version is older or identical -> no mutation needed
                return false
            }
        }

        // Recalculate parent item aggregate stock exclusively from ACTIVE and unexpired batches
        val now = System.currentTimeMillis()
        val allBatches = getBatchesForItemAndBranchDirect(incomingBatch.inventoryItemId, incomingBatch.branchId)
        val activeBatches = allBatches.filter { it.status == BatchStatus.ACTIVE && (it.expiryDate <= 0L || it.expiryDate > now) }
        val calculatedTotalStock = activeBatches.sumOf { it.stockQuantity }
        if (calculatedTotalStock < 0) {
            throw IllegalArgumentException("Calculated stockQuantity for parent item cannot be negative: $calculatedTotalStock")
        }
        updateInventoryItem(parentItem.copy(stockQuantity = calculatedTotalStock, lastUpdated = syncTime))
        return true
    }

    @Transaction
    suspend fun insertOperationTaskIfUniqueAndOutbox(task: OperationTask, outbox: com.example.data.sync.SyncOutboxRecord): Boolean {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson)

        if (task.inventoryItemId != null && task.inventoryItemId > 0 && !task.taskType.isNullOrBlank() && task.taskType !in listOf("GENERAL", "LEGACY_UNRESOLVED")) {
            val existing = getActiveTasksForInventoryItemAndType(task.branchId, task.inventoryItemId, task.taskType)
            val isDuplicate = existing.any {
                val batchIdMatch = task.inventoryBatchId == null || it.inventoryBatchId == task.inventoryBatchId
                val batchGlobalMatch = task.inventoryBatchGlobalId.isNullOrBlank() || it.inventoryBatchGlobalId == task.inventoryBatchGlobalId
                batchIdMatch && batchGlobalMatch
            }
            if (isDuplicate) {
                return false
            }
        }
        val taskId = insertOperationTask(task)
        val payload = if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson) else org.json.JSONObject()
        payload.put("id", taskId)
        payload.put("branchId", task.branchId)
        payload.put("originatingUserUid", task.originatingUserUid)
        insertOutboxRecord(
            outbox.copy(
                entityId = taskId.toString(),
                payloadJson = payload.toString()
            )
        )
        return true
    }

    @Transaction
    suspend fun insertOperationTaskAndOutbox(task: OperationTask, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        val payload = if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson) else org.json.JSONObject()
        val taskId = insertOperationTask(task)
        payload.put("id", taskId)
        payload.put("branchId", task.branchId)
        payload.put("originatingUserUid", task.originatingUserUid)
        insertOutboxRecord(
            outbox.copy(
                entityId = taskId.toString(),
                payloadJson = payload.toString()
            )
        )
    }

    @Transaction
    suspend fun updateOperationTaskAndOutbox(task: OperationTask, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson)
        updateOperationTask(task)
        insertOutboxRecord(outbox)
    }

    @Transaction
    suspend fun deleteOperationTaskAndOutbox(task: OperationTask, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson)
        deleteOperationTask(task)
        insertOutboxRecord(outbox)
    }

    @Transaction
    suspend fun insertReceiptAndOutbox(receipt: Receipt, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson)
        insertReceipt(receipt)
        insertOutboxRecord(outbox)
    }

    @Transaction
    suspend fun updateReceiptAndOutbox(receipt: Receipt, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson)
        updateReceipt(receipt)
        insertOutboxRecord(outbox)
    }

    @Transaction
    suspend fun deleteReceiptAndOutbox(receipt: Receipt, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson)
        deleteReceipt(receipt)
        insertOutboxRecord(outbox)
    }

    // --- Sync Outbox Operations ---
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertOutboxRecord(record: com.example.data.sync.SyncOutboxRecord): Long

    @Update
    suspend fun updateOutboxRecord(record: com.example.data.sync.SyncOutboxRecord)

    @Query("DELETE FROM sync_outbox WHERE id = :id")
    suspend fun deleteOutboxRecordById(id: Int)

    /**
     * Atomically claims an outbox record for this worker instance.
     *
     * Multiple WorkManager executions can overlap (manual retry, connectivity
     * trigger, or a previous worker crossing its timeout). Reading a PENDING
     * record and then updating it in two separate operations permits both
     * workers to replay the same remote mutation. The conditional UPDATE makes
     * ownership explicit: exactly one worker can transition the eligible row
     * to IN_PROGRESS.
     */
    @Query("""
        UPDATE sync_outbox
        SET status = 'IN_PROGRESS',
            lastAttemptAt = :attemptAt,
            processingToken = :processingToken,
            errorMessage = NULL
        WHERE id = :id
          AND (
              status IN ('PENDING', 'FAILED')
              OR (status = 'IN_PROGRESS' AND lastAttemptAt < :stuckThresholdMs)
          )
    """)
    suspend fun tryClaimOutboxRecord(
        id: Int,
        attemptAt: Long,
        stuckThresholdMs: Long,
        processingToken: String
    ): Int

    @Query("""
        UPDATE sync_outbox
        SET status = 'SYNCED',
            lastAttemptAt = :syncedAt,
            errorMessage = NULL
        WHERE id = :id
          AND status = 'IN_PROGRESS'
          AND processingToken = :processingToken
    """)
    suspend fun completeOutboxRecord(
        id: Int,
        processingToken: String,
        syncedAt: Long
    ): Int

    @Query("""
        UPDATE sync_outbox
        SET status = 'FAILED',
            retryCount = retryCount + 1,
            lastAttemptAt = :failedAt,
            errorMessage = :errorMessage
        WHERE id = :id
          AND status = 'IN_PROGRESS'
          AND processingToken = :processingToken
    """)
    suspend fun failOutboxRecord(
        id: Int,
        processingToken: String,
        failedAt: Long,
        errorMessage: String?
    ): Int

    @Query("SELECT * FROM sync_outbox WHERE status = 'PENDING' OR status = 'FAILED' OR (status = 'IN_PROGRESS' AND lastAttemptAt < :stuckThresholdMs) ORDER BY createdAt ASC")
    suspend fun getPendingOutboxRecords(stuckThresholdMs: Long = 0L): List<com.example.data.sync.SyncOutboxRecord>

    @Query("SELECT * FROM sync_outbox WHERE branchId = :branchId ORDER BY createdAt ASC")
    fun getOutboxRecordsForBranch(branchId: String): Flow<List<com.example.data.sync.SyncOutboxRecord>>

    @Query("SELECT * FROM sync_outbox WHERE branchId = :branchId AND (status = 'PENDING' OR status = 'IN_PROGRESS' OR status = 'FAILED')")
    suspend fun getPendingOutboxForBranchDirect(branchId: String): List<com.example.data.sync.SyncOutboxRecord>

    @Query("""
        SELECT * FROM sync_outbox
        WHERE status = 'BLOCKED'
          AND entityType IN ('INVENTORY', 'INVENTORY_BATCH')
          AND operationType = 'UPSERT'
          AND payloadJson LIKE '%rescueHandoffTransferId%'
          AND payloadJson LIKE '%rescueHandoffListingId%'
          AND payloadJson LIKE '%rescueHandoffSourceBatchGlobalId%'
        ORDER BY createdAt ASC
    """)
    suspend fun getBlockedRescueHandoffInventoryOutboxes(): List<com.example.data.sync.SyncOutboxRecord>

    @Query("SELECT * FROM sync_outbox WHERE clientTransactionId = :clientTxId ORDER BY createdAt ASC LIMIT 1")
    suspend fun getOutboxRecordByClientTxId(clientTxId: String): com.example.data.sync.SyncOutboxRecord?

    /** Exact Rescue settlement outbox lookup; avoids accidentally reusing a generic outbox identity. */
    @Query("""
        SELECT * FROM sync_outbox
        WHERE clientTransactionId = :settlementId
          AND entityType = 'RESCUE_SETTLEMENT'
          AND operationType = 'RESCUE_SETTLEMENT_CONFIRM'
        ORDER BY createdAt ASC LIMIT 1
    """)
    suspend fun getRescueSettlementOutbox(settlementId: String): com.example.data.sync.SyncOutboxRecord?

    /**
     * Inserts an authoritative Rescue outbox only when the exact transaction identity
     * does not already exist. The check and insert execute in one Room transaction,
     * preventing concurrent UI retries from creating sibling authoritative outboxes.
     */
    @Transaction
    suspend fun insertRescueAuthoritativeOutboxIfAbsent(
        record: com.example.data.sync.SyncOutboxRecord
    ): Boolean {
        require(record.clientTransactionId.isNotBlank()) {
            "Rescue authoritative outbox transaction identity is required"
        }
        require(record.branchId.isNotBlank() && record.originatingUserUid.isNotBlank()) {
            "Rescue authoritative outbox actor and branch are required"
        }
        require(
            (record.entityType == "RESCUE_SETTLEMENT" && record.operationType == "RESCUE_SETTLEMENT_CONFIRM") ||
                (record.entityType == "RESCUE_HANDOFF" && record.operationType == "RESCUE_HANDOFF_CONFIRM") ||
                (record.entityType == "RESCUE_SALE" && record.operationType == "RESCUE_SALE_CONFIRM")
        ) {
            "Unsupported Rescue authoritative outbox identity"
        }

        val existing = getAuthoritativeRescueOutbox(
            clientTransactionId = record.clientTransactionId,
            entityType = record.entityType,
            operationType = record.operationType
        )
        if (existing != null) {
            require(existing.branchId == record.branchId) {
                "Rescue authoritative outbox branch identity was reused"
            }
            require(existing.originatingUserUid == record.originatingUserUid) {
                "Rescue authoritative outbox actor identity was reused"
            }
            require(existing.entityId == record.entityId) {
                "Rescue authoritative outbox entity identity was reused"
            }
            if (record.entityType == "RESCUE_SETTLEMENT" || record.entityType == "RESCUE_HANDOFF" || record.entityType == "RESCUE_SALE") {
                val existingPayload = org.json.JSONObject(existing.payloadJson)
                val requestedPayload = org.json.JSONObject(record.payloadJson)
                when (record.entityType) {
                    "RESCUE_SETTLEMENT" -> {
                        require(existingPayload.optString("settlementId") == record.clientTransactionId) {
                            "Existing Rescue settlement outbox has invalid settlement identity"
                        }
                        require(requestedPayload.optString("settlementId") == record.clientTransactionId) {
                            "Rescue settlement payload identity is invalid"
                        }
                        require(existingPayload.optString("listingId") == requestedPayload.optString("listingId")) {
                            "Rescue settlement outbox listing identity was reused"
                        }
                        require(existingPayload.optString("saleEventId") == requestedPayload.optString("saleEventId")) {
                            "Rescue settlement outbox sale event identity was reused"
                        }
                        require(existingPayload.optString("actorUid") == requestedPayload.optString("actorUid")) {
                            "Rescue settlement outbox actor payload identity was reused"
                        }
                        require(existingPayload.optString("sourceBranchId") == requestedPayload.optString("sourceBranchId")) {
                            "Rescue settlement outbox branch payload identity was reused"
                        }
                    }
                    "RESCUE_HANDOFF" -> {
                        require(existingPayload.optString("transferId") == record.clientTransactionId) {
                            "Existing Rescue handoff outbox has invalid transfer identity"
                        }
                        require(requestedPayload.optString("transferId") == record.clientTransactionId) {
                            "Rescue handoff payload identity is invalid"
                        }
                        require(existingPayload.optString("listingId") == requestedPayload.optString("listingId")) {
                            "Rescue handoff outbox listing identity was reused"
                        }
                        require(existingPayload.optString("claimantUid") == requestedPayload.optString("claimantUid")) {
                            "Rescue handoff outbox actor payload identity was reused"
                        }
                        require(existingPayload.optString("claimantBranchId") == requestedPayload.optString("claimantBranchId")) {
                            "Rescue handoff outbox branch payload identity was reused"
                        }
                        require(existingPayload.optString("sourceBranchId") == requestedPayload.optString("sourceBranchId")) {
                            "Rescue handoff outbox source branch identity was reused"
                        }
                        require(existingPayload.optString("sourceBatchGlobalId") == requestedPayload.optString("sourceBatchGlobalId")) {
                            "Rescue handoff outbox batch identity was reused"
                        }
                    }
                    "RESCUE_SALE" -> {
                        require(existingPayload.optString("saleTransactionId") == record.clientTransactionId.removeSuffix(":RESCUE")) {
                            "Existing Rescue sale outbox has invalid sale identity"
                        }
                        require(requestedPayload.optString("saleTransactionId") == record.clientTransactionId.removeSuffix(":RESCUE")) {
                            "Rescue sale payload identity is invalid"
                        }
                        require(existingPayload.optString("listingId") == requestedPayload.optString("listingId")) {
                            "Rescue sale outbox listing identity was reused"
                        }
                        require(existingPayload.optString("claimantUid") == requestedPayload.optString("claimantUid")) {
                            "Rescue sale outbox actor payload identity was reused"
                        }
                        require(existingPayload.optString("claimantBranchId") == requestedPayload.optString("claimantBranchId")) {
                            "Rescue sale outbox branch payload identity was reused"
                        }
                    }
                }
            }
            return false
        }

        return insertOutboxRecord(record) != -1L
    }

    @Query("""
        SELECT * FROM sync_outbox
        WHERE clientTransactionId = :clientTransactionId
          AND entityType = :entityType
          AND operationType = :operationType
        ORDER BY createdAt ASC
        LIMIT 1
    """)
    suspend fun getAuthoritativeRescueOutbox(
        clientTransactionId: String,
        entityType: String,
        operationType: String
    ): com.example.data.sync.SyncOutboxRecord?

    @Query("""
        SELECT * FROM sync_outbox
        WHERE clientTransactionId = :clientTransactionId
          AND entityType = :entityType
          AND operationType = :operationType
        ORDER BY createdAt ASC
    """)
    suspend fun getAuthoritativeRescueOutboxes(
        clientTransactionId: String,
        entityType: String,
        operationType: String
    ): List<com.example.data.sync.SyncOutboxRecord>

    /**
     * A successful RESCUE_HANDOFF transaction is authoritative for the physical
     * source/destination inventory mutations it contains. Acknowledging the
     * related inventory outboxes prevents a later retry from being treated as a
     * second physical handoff while still allowing ordinary non-Rescue outboxes
     * to follow their normal replay path.
     */
    @Query("""
        UPDATE sync_outbox
        SET status = 'SYNCED',
            lastAttemptAt = :syncedAt,
            errorMessage = NULL
        WHERE status IN ('PENDING', 'FAILED', 'IN_PROGRESS', 'BLOCKED')
          AND entityType IN ('INVENTORY', 'INVENTORY_BATCH')
          AND operationType = 'UPSERT'
          AND clientTransactionId = :transferId
          AND payloadJson LIKE '%"rescueHandoffTransferId":"' || :transferId || '"%'
          AND payloadJson LIKE '%"rescueHandoffListingId":"' || :listingId || '"%'
          AND payloadJson LIKE '%"rescueHandoffSourceBatchGlobalId":"' || :sourceBatchGlobalId || '"%'
    """)
    suspend fun acknowledgeRescueHandoffInventoryOutboxes(
        transferId: String,
        listingId: String,
        sourceBatchGlobalId: String,
        syncedAt: Long
    ): Int


    /** A Rescue sale atomically creates/repairs the canonical medication sale remotely. */
    @Query("""
        UPDATE sync_outbox
        SET status = 'SYNCED',
            lastAttemptAt = :syncedAt,
            errorMessage = NULL
        WHERE status IN ('PENDING', 'FAILED', 'IN_PROGRESS', 'BLOCKED')
          AND entityType = 'SALE'
          AND operationType = 'SALE_SYNC'
          AND clientTransactionId = :saleTransactionId
          AND payloadJson LIKE '%"rescueSale":true%'
          AND payloadJson LIKE '%"rescueSaleEventId":"' || :saleTransactionId || '"%'
          AND payloadJson LIKE '%"rescueListingId":"' || :listingId || '"%'
          AND payloadJson LIKE '%"claimantUid":"' || :claimantUid || '"%'
          AND payloadJson LIKE '%"claimantBranchId":"' || :claimantBranchId || '"%'
    """)
    suspend fun acknowledgeRescueSaleCanonicalOutbox(
        saleTransactionId: String,
        listingId: String,
        claimantUid: String,
        claimantBranchId: String,
        syncedAt: Long
    ): Int

    @Query("DELETE FROM sync_outbox")
    suspend fun clearSyncOutbox()

    // --- Branch-Scoped Queries ---
    @Query("SELECT * FROM inventory_items WHERE branchId = :branchId ORDER BY name ASC")
    fun getInventoryForBranch(branchId: String): Flow<List<InventoryItem>>

    @Query("SELECT * FROM inventory_items WHERE branchId = :branchId AND stockQuantity > 0")
    suspend fun getActiveInventoryByBranchDirect(branchId: String): List<InventoryItem>

    @Query("SELECT * FROM inventory_items WHERE branchId = :branchId AND stockQuantity <= minRequiredStock")
    fun getLowStockItemsForBranch(branchId: String): Flow<List<InventoryItem>>

    @Query("SELECT * FROM operations_tasks WHERE branchId = :branchId ORDER BY isCompleted ASC, createdAt DESC")
    fun getOperationTasksForBranch(branchId: String): Flow<List<OperationTask>>

    @Query("SELECT * FROM receipts WHERE branchId = :branchId ORDER BY timestamp DESC")
    fun getReceiptsForBranch(branchId: String): Flow<List<Receipt>>

    @Query("SELECT * FROM medication_sales WHERE branchId = :branchId ORDER BY dateSold DESC")
    fun getMedicationSalesForBranch(branchId: String): Flow<List<MedicationSale>>

    @Query("SELECT * FROM medication_sales WHERE clientTransactionId = :clientTxId LIMIT 1")
    suspend fun getMedicationSaleByClientTransactionId(clientTxId: String): MedicationSale?

    @Query("SELECT * FROM clinical_interventions WHERE branchId = :branchId ORDER BY dateAdded DESC")
    fun getClinicalInterventionsForBranch(branchId: String): Flow<List<ClinicalIntervention>>

    @Query("SELECT * FROM customer_medications WHERE branchId = :branchId")
    fun getCustomerMedicationsForBranch(branchId: String): Flow<List<CustomerMedication>>

    @Query("SELECT * FROM inventory_ledger_entries WHERE branchId = :branchId ORDER BY timestamp DESC")
    fun getInventoryLedgerEntriesForBranch(branchId: String): Flow<List<InventoryLedgerEntry>>

    @Transaction
    suspend fun clearAllData() {
        android.util.Log.e("PharmacyViewModel", "clearAllData called!", Exception("clearAllData trace"))
        clearOperationTasks()
        clearReceipts()
        clearInventoryItems()
        clearPrescriptionVolumes()
        clearCustomerAlerts()
        clearCustomers()
        clearCustomerMedications()
        clearClinicalInterventions()
        clearAICarousels()
        clearTriageConditions()
        clearMedicationSales()
        clearRescueListings()
        clearAdminAuditLogs()
        clearInventoryBatches()
        clearSmsLogs()
        clearExpiryAlertClaims()
        clearInventoryLedgerEntries()
        clearSaleTransactions()
        clearSaleLineItems()
        clearSaleLineBatchAllocations()
        clearPaymentTransactions()
        clearPaymentSequences()
        clearPurchaseOrders()
        clearPurchaseOrderLines()
        clearPurchaseReceiptRecords()
        clearSuppliers()
        clearAppNotifications()
    }

    // --- Phase 27.12: Authoritative Commerce Domain Queries & Operations ---

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSaleTransaction(saleTransaction: SaleTransaction): Long

    @Update
    suspend fun updateSaleTransaction(saleTransaction: SaleTransaction)

    @Query("SELECT * FROM sale_transactions WHERE clientTransactionId = :clientTxId LIMIT 1")
    suspend fun getSaleTransactionByClientTransactionId(clientTxId: String): SaleTransaction?

    @Query("SELECT * FROM sale_transactions WHERE id = :id LIMIT 1")
    suspend fun getSaleTransactionById(id: Long): SaleTransaction?

    @Query("SELECT * FROM sale_transactions WHERE branchId = :branchId ORDER BY createdAt DESC")
    fun getSaleTransactionsForBranch(branchId: String): Flow<List<SaleTransaction>>

    @Query("SELECT * FROM sale_transactions ORDER BY createdAt DESC")
    fun getAllSaleTransactions(): Flow<List<SaleTransaction>>

    @Query("DELETE FROM sale_transactions")
    suspend fun clearSaleTransactions()

    // --- Sale Line Items ---
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSaleLineItem(lineItem: SaleLineItem): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSaleLineItems(lineItems: List<SaleLineItem>): List<Long>

    @Query("SELECT * FROM sale_line_items WHERE saleTransactionId = :saleTransactionId")
    suspend fun getSaleLineItemsByTransactionId(saleTransactionId: Long): List<SaleLineItem>

    @Query("SELECT * FROM sale_line_items WHERE clientTransactionId = :clientTxId")
    suspend fun getSaleLineItemsByClientTransactionId(clientTxId: String): List<SaleLineItem>

    @Query("SELECT * FROM sale_line_items WHERE branchId = :branchId")
    fun getSaleLineItemsForBranch(branchId: String): Flow<List<SaleLineItem>>

    @Query("DELETE FROM sale_line_items")
    suspend fun clearSaleLineItems()

    // --- Sale Line Batch Allocations ---
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSaleLineBatchAllocation(allocation: SaleLineBatchAllocation): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSaleLineBatchAllocations(allocations: List<SaleLineBatchAllocation>): List<Long>

    @Query("SELECT * FROM sale_line_batch_allocations WHERE saleLineItemId = :lineItemId")
    suspend fun getBatchAllocationsByLineItemId(lineItemId: Long): List<SaleLineBatchAllocation>

    @Query("SELECT * FROM sale_line_batch_allocations WHERE clientTransactionId = :clientTxId")
    suspend fun getBatchAllocationsByClientTransactionId(clientTxId: String): List<SaleLineBatchAllocation>

    @Query("SELECT COUNT(*) FROM sale_line_batch_allocations WHERE inventoryItemId = :itemId")
    suspend fun getSaleAllocationCountForItem(itemId: Int): Int

    @Query("DELETE FROM sale_line_batch_allocations")
    suspend fun clearSaleLineBatchAllocations()

    // --- Phase 27.14: Payment Transactions & Financial Ledger ---
    @Query("SELECT * FROM payment_sequences WHERE clientTransactionId = :clientTxId AND branchId = :branchId LIMIT 1")
    suspend fun getPaymentSequence(clientTxId: String, branchId: String): PaymentSequence?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPaymentSequence(sequence: PaymentSequence): Long

    @Update
    suspend fun updatePaymentSequence(sequence: PaymentSequence)

    @Query("DELETE FROM payment_sequences")
    suspend fun clearPaymentSequences()

    @Transaction
    suspend fun allocateNextPaymentSequence(
        clientTxId: String,
        branchId: String,
        paymentGlobalId: String = ""
    ): Int {
        if (clientTxId.isBlank()) {
            throw IllegalArgumentException("clientTxId cannot be blank for payment sequence allocation")
        }
        if (branchId.isBlank()) {
            throw IllegalArgumentException("branchId cannot be blank for payment sequence allocation")
        }
        val current = getPaymentSequence(clientTxId, branchId)
        val nextSeq = (current?.lastSequence ?: 0) + 1
        insertPaymentSequence(
            PaymentSequence(
                branchId = branchId,
                clientTransactionId = clientTxId,
                lastSequence = nextSeq,
                lastPaymentGlobalId = paymentGlobalId.ifBlank { current?.lastPaymentGlobalId ?: "" },
                updatedAt = System.currentTimeMillis()
            )
        )
        return nextSeq
    }

    @Transaction
    suspend fun reconcilePaymentSequence(
        clientTxId: String,
        branchId: String,
        paymentGlobalId: String
    ) {
        if (clientTxId.isBlank() || branchId.isBlank()) return
        val current = getPaymentSequence(clientTxId, branchId)
        val extractedSeq = paymentGlobalId.substringAfterLast('_').toIntOrNull()
        val currentSeqNum = current?.lastSequence ?: 0
        val targetSeq = if (extractedSeq != null && extractedSeq > currentSeqNum) {
            extractedSeq
        } else {
            currentSeqNum
        }
        insertPaymentSequence(
            PaymentSequence(
                branchId = branchId,
                clientTransactionId = clientTxId,
                lastSequence = targetSeq,
                lastPaymentGlobalId = paymentGlobalId,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPaymentTransaction(paymentTransaction: PaymentTransaction): Long

    @Query("SELECT * FROM payment_transactions WHERE paymentGlobalId = :paymentGlobalId LIMIT 1")
    suspend fun getPaymentTransactionByGlobalId(paymentGlobalId: String): PaymentTransaction?

    @Query("SELECT * FROM payment_transactions WHERE clientTransactionId = :clientTxId ORDER BY timestamp ASC")
    suspend fun getPaymentsForTransaction(clientTxId: String): List<PaymentTransaction>

    @Query("SELECT * FROM payment_transactions WHERE clientTransactionId = :clientTxId ORDER BY timestamp ASC")
    fun observePaymentsForTransaction(clientTxId: String): Flow<List<PaymentTransaction>>

    @Query("SELECT * FROM payment_transactions WHERE branchId = :branchId ORDER BY timestamp DESC")
    fun getPaymentsForBranch(branchId: String): Flow<List<PaymentTransaction>>

    @Query("SELECT * FROM payment_transactions WHERE customerId = :customerId AND branchId = :branchId ORDER BY timestamp DESC")
    fun getPaymentsForCustomerAndBranch(customerId: Int, branchId: String): Flow<List<PaymentTransaction>>

    @Query("DELETE FROM payment_transactions")
    suspend fun clearPaymentTransactions()

    @Transaction
    suspend fun executePaymentTransaction(
        payment: PaymentTransaction,
        updatedSaleTransaction: SaleTransaction? = null,
        ledgerEntries: List<InventoryLedgerEntry> = emptyList(),
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord> = emptyList()
    ) {
        if (payment.paymentGlobalId.isBlank()) {
            throw IllegalArgumentException("Payment globalId cannot be blank")
        }
        if (payment.branchId.isBlank()) {
            throw IllegalArgumentException("Payment branchId cannot be blank")
        }
        if (payment.clientTransactionId.isBlank()) {
            throw IllegalArgumentException("Payment clientTransactionId cannot be blank")
        }
        if (payment.originatingUserUid.isBlank()) {
            throw IllegalArgumentException("Payment originatingUserUid cannot be blank")
        }
        if (payment.amount <= 0.0) {
            throw IllegalArgumentException("Payment amount must be positive: ${payment.amount}")
        }
        if (payment.transactionType !in listOf("PAYMENT", "CREDIT_SETTLEMENT", "ADJUSTMENT", "REFUND")) {
            throw IllegalArgumentException("Invalid transactionType: ${payment.transactionType}")
        }

        val existingPayment = getPaymentTransactionByGlobalId(payment.paymentGlobalId)
        if (existingPayment != null) {
            val isIdentical = existingPayment.branchId == payment.branchId &&
                    existingPayment.clientTransactionId == payment.clientTransactionId &&
                    kotlin.math.abs(existingPayment.amount - payment.amount) <= 0.001 &&
                    existingPayment.transactionType == payment.transactionType &&
                    existingPayment.paymentMethod == payment.paymentMethod &&
                    existingPayment.originatingUserUid == payment.originatingUserUid &&
                    existingPayment.customerId == payment.customerId
            if (isIdentical) {
                // Idempotent replay
                return
            } else {
                throw IllegalStateException("Conflicting duplicate payment transaction for globalId '${payment.paymentGlobalId}' with mismatched immutable fields")
            }
        }

        val saleTx = getSaleTransactionByClientTransactionId(payment.clientTransactionId)
            ?: throw IllegalArgumentException("SaleTransaction ${payment.clientTransactionId} not found")

        if (saleTx.branchId != payment.branchId) {
            throw IllegalArgumentException("Payment branchId (${payment.branchId}) does not match sale branchId (${saleTx.branchId})")
        }

        if (saleTx.paymentStatus == PaymentStatus.CANCELLED || saleTx.status.equals("CANCELLED", ignoreCase = true)) {
            throw IllegalStateException("Cannot record payment for CANCELLED sale ${saleTx.clientTransactionId}")
        }

        // Financial Invariant: Total payments for transaction cannot exceed grandTotal
        if (payment.transactionType in listOf("PAYMENT", "CREDIT_SETTLEMENT")) {
            val existingPayments = getPaymentsForTransaction(payment.clientTransactionId)
                .filter { it.transactionType in listOf("PAYMENT", "CREDIT_SETTLEMENT") }
            val existingPaidTotal = existingPayments.sumOf { it.amount }
            val newPaidTotal = existingPaidTotal + payment.amount
            if (newPaidTotal > saleTx.grandTotal + 0.001) {
                throw IllegalArgumentException("Payment amount (${payment.amount}) causes total payments ($newPaidTotal) to exceed sale grandTotal (${saleTx.grandTotal})")
            }
        }

        // Insert payment
        insertPaymentTransaction(payment)

        allocateNextPaymentSequence(
            clientTxId = payment.clientTransactionId,
            branchId = payment.branchId,
            paymentGlobalId = payment.paymentGlobalId
        )

        // Update Sale Transaction if provided
        if (updatedSaleTransaction != null) {
            if (updatedSaleTransaction.branchId != payment.branchId) {
                throw IllegalArgumentException("Updated SaleTransaction branchId mismatch")
            }
            if (updatedSaleTransaction.clientTransactionId != payment.clientTransactionId) {
                throw IllegalArgumentException("Updated SaleTransaction clientTransactionId mismatch")
            }
            val existingSale = getSaleTransactionByClientTransactionId(payment.clientTransactionId)
            val saleToUpdate = if (updatedSaleTransaction.id == 0L && existingSale != null) {
                updatedSaleTransaction.copy(id = existingSale.id)
            } else {
                updatedSaleTransaction
            }
            updateSaleTransaction(saleToUpdate)
        }

        // Insert ledger entries
        for (ledger in ledgerEntries) {
            if (ledger.branchId.isBlank() || ledger.branchId != payment.branchId) {
                throw IllegalArgumentException("Ledger entry branchId (${ledger.branchId}) does not match payment branchId (${payment.branchId})")
            }
            if (ledger.referenceId.isBlank() || ledger.referenceId != payment.clientTransactionId) {
                throw IllegalArgumentException("Ledger referenceId (${ledger.referenceId}) does not match clientTransactionId (${payment.clientTransactionId})")
            }
            insertInventoryLedgerEntry(ledger)
        }

        // Insert outbox records
        for (outbox in outboxRecords) {
            if (outbox.branchId.isBlank() || outbox.branchId != payment.branchId) {
                throw IllegalArgumentException("Outbox branchId (${outbox.branchId}) does not match payment branchId (${payment.branchId})")
            }
            if (outbox.originatingUserUid.isBlank()) {
                throw IllegalArgumentException("Outbox originatingUserUid cannot be blank")
            }
            if (outbox.payloadJson.isBlank()) {
                throw IllegalArgumentException("Outbox payloadJson cannot be blank")
            }
            org.json.JSONObject(outbox.payloadJson)
            insertOutboxRecord(outbox)
        }
    }

    @Transaction
    suspend fun executeMultiItemCheckoutTransaction(
        saleTransaction: SaleTransaction,
        saleLinesWithAllocations: List<Pair<SaleLineItem, List<SaleLineBatchAllocation>>>,
        updatedBatches: List<InventoryBatch>,
        ledgerEntries: List<InventoryLedgerEntry>,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord>,
        initialPayment: PaymentTransaction? = null
    ) {
        if (saleTransaction.clientTransactionId.isBlank()) {
            throw IllegalArgumentException("SaleTransaction clientTransactionId cannot be blank")
        }
        if (saleTransaction.branchId.isBlank()) {
            throw IllegalArgumentException("SaleTransaction branchId cannot be blank")
        }
        if (saleTransaction.originatingUserUid.isBlank()) {
            throw IllegalArgumentException("SaleTransaction originatingUserUid cannot be blank")
        }
        val existingTx = getSaleTransactionByClientTransactionId(saleTransaction.clientTransactionId)
        if (existingTx != null) {
            throw IllegalStateException("SaleTransaction with clientTransactionId ${saleTransaction.clientTransactionId} already exists")
        }

        if (saleLinesWithAllocations.isEmpty()) {
            throw IllegalArgumentException("Cannot checkout empty sale lines")
        }

        // Financial invariant check
        val expectedGrandTotal = saleTransaction.subtotal - saleTransaction.discountTotal + saleTransaction.deliveryFee + saleTransaction.taxTotal
        if (kotlin.math.abs(saleTransaction.grandTotal - expectedGrandTotal) > 0.001) {
            throw IllegalArgumentException("Financial total calculation invariant violated: grandTotal (${saleTransaction.grandTotal}) != subtotal (${saleTransaction.subtotal}) - discount (${saleTransaction.discountTotal}) + delivery (${saleTransaction.deliveryFee}) + tax (${saleTransaction.taxTotal})")
        }

        val now = System.currentTimeMillis()
        val itemIds = mutableSetOf<Int>()
        val batchDeductionQuantities = mutableMapOf<Int, Int>()
        val authoritativeBatchesMap = mutableMapOf<Int, InventoryBatch>()

        // 1. Authoritative validation of graph lineage: Transaction -> SaleLineItem -> SaleLineBatchAllocation -> InventoryBatch -> InventoryItem
        for (pair in saleLinesWithAllocations) {
            val line = pair.first
            val allocations = pair.second

            if (line.inventoryItemId <= 0) {
                throw IllegalArgumentException("SaleLineItem has invalid inventoryItemId: ${line.inventoryItemId}")
            }
            if (line.quantity <= 0) {
                throw IllegalArgumentException("SaleLineItem quantity must be positive: ${line.quantity}")
            }
            if (line.branchId.isBlank() || line.branchId != saleTransaction.branchId) {
                throw IllegalArgumentException("SaleLineItem branchId (${line.branchId}) must match transaction branchId (${saleTransaction.branchId})")
            }
            if (line.clientTransactionId.isNotBlank() && line.clientTransactionId != saleTransaction.clientTransactionId) {
                throw IllegalArgumentException("SaleLineItem clientTransactionId (${line.clientTransactionId}) must match transaction (${saleTransaction.clientTransactionId})")
            }

            val item = getInventoryItemById(line.inventoryItemId)
                ?: throw IllegalArgumentException("InventoryItem ${line.inventoryItemId} does not exist in local database")
            if (item.branchId.isBlank() || item.branchId != saleTransaction.branchId) {
                throw IllegalArgumentException("InventoryItem ${line.inventoryItemId} branchId (${item.branchId}) does not match transaction branchId (${saleTransaction.branchId})")
            }
            itemIds.add(item.id)

            if (allocations.isEmpty()) {
                throw IllegalArgumentException("SaleLineItem for item ${line.inventoryItemId} has no batch allocations")
            }
            val totalAllocatedQuantity = allocations.sumOf { it.quantity }
            if (totalAllocatedQuantity != line.quantity) {
                throw IllegalArgumentException("Allocation quantity sum ($totalAllocatedQuantity) does not match sale line quantity (${line.quantity}) for item ${line.inventoryItemId}")
            }

            for (alloc in allocations) {
                if (alloc.quantity <= 0) {
                    throw IllegalArgumentException("SaleLineBatchAllocation quantity must be positive: ${alloc.quantity}")
                }
                if (alloc.inventoryItemId != line.inventoryItemId) {
                    throw IllegalArgumentException("Allocation inventoryItemId (${alloc.inventoryItemId}) does not match sale line (${line.inventoryItemId})")
                }
                if (alloc.branchId.isNotBlank() && alloc.branchId != saleTransaction.branchId) {
                    throw IllegalArgumentException("Allocation branchId (${alloc.branchId}) does not match transaction branchId (${saleTransaction.branchId})")
                }
                if (alloc.clientTransactionId.isNotBlank() && alloc.clientTransactionId != saleTransaction.clientTransactionId) {
                    throw IllegalArgumentException("Allocation clientTransactionId (${alloc.clientTransactionId}) does not match transaction (${saleTransaction.clientTransactionId})")
                }
                if (alloc.inventoryBatchId <= 0) {
                    throw IllegalArgumentException("SaleLineBatchAllocation inventoryBatchId must be positive: ${alloc.inventoryBatchId}")
                }

                val authoritativeBatch = authoritativeBatchesMap[alloc.inventoryBatchId] ?: run {
                    val loaded = getBatchByIdAndBranchDirect(alloc.inventoryBatchId, saleTransaction.branchId)
                        ?: throw IllegalArgumentException("InventoryBatch ${alloc.inventoryBatchId} does not exist in branch ${saleTransaction.branchId}")
                    authoritativeBatchesMap[alloc.inventoryBatchId] = loaded
                    loaded
                }

                if (authoritativeBatch.globalId.isBlank()) {
                    throw IllegalArgumentException("InventoryBatch ${authoritativeBatch.id} has blank globalId - runtime identity fabrication is forbidden")
                }
                if (alloc.batchGlobalId.isNotBlank() && alloc.batchGlobalId != authoritativeBatch.globalId) {
                    throw IllegalArgumentException("Allocation batchGlobalId (${alloc.batchGlobalId}) does not match authoritative batch globalId (${authoritativeBatch.globalId})")
                }
                if (authoritativeBatch.branchId.isBlank() || authoritativeBatch.branchId != saleTransaction.branchId) {
                    throw IllegalArgumentException("InventoryBatch ${authoritativeBatch.id} branchId (${authoritativeBatch.branchId}) does not match transaction branchId (${saleTransaction.branchId})")
                }
                if (authoritativeBatch.inventoryItemId != line.inventoryItemId) {
                    throw IllegalArgumentException("InventoryBatch ${authoritativeBatch.id} inventoryItemId (${authoritativeBatch.inventoryItemId}) does not match sale line item (${line.inventoryItemId})")
                }
                if (authoritativeBatch.status != BatchStatus.ACTIVE) {
                    throw IllegalArgumentException("Cannot sell from non-active batch ${authoritativeBatch.id} (status=${authoritativeBatch.status})")
                }
                if (authoritativeBatch.expiryDate <= now) {
                    throw IllegalArgumentException("Cannot sell from expired batch ${authoritativeBatch.id} (expiryDate=${authoritativeBatch.expiryDate}, now=$now)")
                }
                // An active Rescue custody reserves this exact physical batch.
                // Generic checkout must never consume custody stock.
                val activeRescueCustody = getRescueCustodyByBatchGlobalId(authoritativeBatch.globalId)
                if (activeRescueCustody != null &&
                    activeRescueCustody.status == "IN_CUSTODY" &&
                    activeRescueCustody.recipientBranchId == saleTransaction.branchId
                ) {
                    throw IllegalStateException(
                        "Generic checkout is blocked for Rescue batch ${authoritativeBatch.globalId}; " +
                            "use the Rescue sale transaction while custody is active"
                    )
                }

                batchDeductionQuantities[alloc.inventoryBatchId] = (batchDeductionQuantities[alloc.inventoryBatchId] ?: 0) + alloc.quantity
            }
        }

        // 2. Authoritative Batch Stock Mutation & Verification
        for ((batchId, totalDeductQty) in batchDeductionQuantities) {
            val batch = authoritativeBatchesMap[batchId]!!
            if (batch.stockQuantity < totalDeductQty) {
                throw IllegalArgumentException("Insufficient stock in batch ${batch.id} (${batch.batchNumber}). Required: $totalDeductQty, Available: ${batch.stockQuantity}")
            }
            val newStock = batch.stockQuantity - totalDeductQty
            val updatedBatch = batch.copy(
                stockQuantity = newStock,
                version = batch.version + 1L,
                updatedAt = now,
                originatingUserUid = saleTransaction.originatingUserUid
            )
            updateInventoryBatch(updatedBatch)
        }

        // 3. Recalculate and update aggregate stock on every affected InventoryItem strictly from active unexpired batches
        for (itemId in itemIds) {
            val item = getInventoryItemById(itemId)!!
            val allBatches = getBatchesForItemAndBranchDirect(itemId, saleTransaction.branchId)
            val activeBatches = allBatches.filter { it.status == BatchStatus.ACTIVE && it.expiryDate > now }
            val calculatedTotalStock = activeBatches.sumOf { it.stockQuantity }
            if (calculatedTotalStock < 0) {
                throw IllegalArgumentException("Calculated stockQuantity for item $itemId cannot be negative: $calculatedTotalStock")
            }
            updateInventoryItem(item.copy(stockQuantity = calculatedTotalStock, lastUpdated = now))
        }

        // 4. Insert SaleTransaction
        val transactionId = insertSaleTransaction(saleTransaction)

        // 5. Insert SaleLineItems & SaleLineBatchAllocations
        for (pair in saleLinesWithAllocations) {
            val line = pair.first.copy(
                saleTransactionId = transactionId,
                clientTransactionId = saleTransaction.clientTransactionId,
                branchId = saleTransaction.branchId
            )
            val lineId = insertSaleLineItem(line)

            for (allocation in pair.second) {
                val authoritativeBatch = authoritativeBatchesMap[allocation.inventoryBatchId]
                val allocToPersist = allocation.copy(
                    saleLineItemId = lineId,
                    clientTransactionId = saleTransaction.clientTransactionId,
                    branchId = saleTransaction.branchId,
                    batchGlobalId = authoritativeBatch?.globalId ?: allocation.batchGlobalId
                )
                insertSaleLineBatchAllocation(allocToPersist)
            }
        }

        // 5b. Insert Initial Payment if present
        if (initialPayment != null) {
            if (initialPayment.branchId.isBlank() || initialPayment.branchId != saleTransaction.branchId) {
                throw IllegalArgumentException("Initial payment branchId (${initialPayment.branchId}) does not match saleTransaction branchId (${saleTransaction.branchId})")
            }
            if (initialPayment.clientTransactionId.isBlank() || initialPayment.clientTransactionId != saleTransaction.clientTransactionId) {
                throw IllegalArgumentException("Initial payment clientTransactionId (${initialPayment.clientTransactionId}) does not match saleTransaction clientTransactionId (${saleTransaction.clientTransactionId})")
            }
            if (initialPayment.paymentGlobalId.isBlank()) {
                throw IllegalArgumentException("Initial payment paymentGlobalId cannot be blank")
            }
            if (initialPayment.originatingUserUid.isBlank()) {
                throw IllegalArgumentException("Initial payment originatingUserUid cannot be blank")
            }
            if (initialPayment.amount <= 0.0) {
                throw IllegalArgumentException("Initial payment amount must be positive: ${initialPayment.amount}")
            }
            if (initialPayment.amount > saleTransaction.grandTotal + 0.001) {
                throw IllegalArgumentException("Initial payment amount (${initialPayment.amount}) cannot exceed sale grandTotal (${saleTransaction.grandTotal})")
            }
            val existingInitial = getPaymentTransactionByGlobalId(initialPayment.paymentGlobalId)
            if (existingInitial != null) {
                val isIdentical = existingInitial.branchId == initialPayment.branchId &&
                        existingInitial.clientTransactionId == initialPayment.clientTransactionId &&
                        kotlin.math.abs(existingInitial.amount - initialPayment.amount) <= 0.001 &&
                        existingInitial.transactionType == initialPayment.transactionType &&
                        existingInitial.paymentMethod == initialPayment.paymentMethod &&
                        existingInitial.originatingUserUid == initialPayment.originatingUserUid
                if (!isIdentical) {
                    throw IllegalStateException("Conflicting duplicate initial payment for globalId '${initialPayment.paymentGlobalId}'")
                }
            } else {
                insertPaymentTransaction(initialPayment)
                allocateNextPaymentSequence(
                    clientTxId = initialPayment.clientTransactionId,
                    branchId = initialPayment.branchId,
                    paymentGlobalId = initialPayment.paymentGlobalId
                )
            }
        }

        // 6. Insert validated double-entry ledger entries
        for (ledger in ledgerEntries) {
            if (ledger.branchId.isBlank() || ledger.branchId != saleTransaction.branchId) {
                throw IllegalArgumentException("Ledger entry branchId (${ledger.branchId}) does not match transaction branchId (${saleTransaction.branchId})")
            }
            if (ledger.referenceId.isBlank() || ledger.referenceId != saleTransaction.clientTransactionId) {
                throw IllegalArgumentException("Ledger entry referenceId (${ledger.referenceId}) does not match clientTransactionId (${saleTransaction.clientTransactionId})")
            }
            if (ledger.inventoryItemId !in itemIds) {
                throw IllegalArgumentException("Ledger entry inventoryItemId (${ledger.inventoryItemId}) does not match any sold item in transaction ($itemIds)")
            }
            if (ledger.quantity <= 0) {
                throw IllegalArgumentException("Ledger entry quantity must be positive: ${ledger.quantity}")
            }
            insertInventoryLedgerEntry(ledger)
        }

        // 7. Insert validated outbox records
        for (outbox in outboxRecords) {
            if (outbox.branchId.isBlank() || outbox.branchId != saleTransaction.branchId) {
                throw IllegalArgumentException("Outbox branchId (${outbox.branchId}) does not match transaction branchId (${saleTransaction.branchId})")
            }
            if (outbox.originatingUserUid.isBlank()) {
                throw IllegalArgumentException("Outbox originatingUserUid cannot be blank")
            }
            if (outbox.clientTransactionId.isBlank() || outbox.clientTransactionId != saleTransaction.clientTransactionId) {
                throw IllegalArgumentException("Outbox clientTransactionId (${outbox.clientTransactionId}) does not match transaction (${saleTransaction.clientTransactionId})")
            }
            if (outbox.payloadJson.isBlank()) {
                throw IllegalArgumentException("Outbox payloadJson cannot be blank")
            }
            org.json.JSONObject(outbox.payloadJson)
            insertOutboxRecord(outbox)
        }
    }

    @Transaction
    suspend fun executeSaleReturnTransaction(
        returnTransactionId: String,
        originalSaleTransactionId: String,
        branchId: String,
        userUid: String,
        restoredBatches: List<InventoryBatch>,
        ledgerEntries: List<InventoryLedgerEntry>,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord>,
        refundPayment: PaymentTransaction? = null,
        returnSaleTransaction: SaleTransaction? = null
    ) {
        if (returnTransactionId.isBlank()) {
            throw IllegalArgumentException("Return transaction ID cannot be blank")
        }
        if (originalSaleTransactionId.isBlank()) {
            throw IllegalArgumentException("Original sale transaction ID cannot be blank")
        }
        if (branchId.isBlank()) {
            throw IllegalArgumentException("Branch ID cannot be blank")
        }
        if (userUid.isBlank()) {
            throw IllegalArgumentException("User UID cannot be blank")
        }
        val origSale = getSaleTransactionByClientTransactionId(originalSaleTransactionId)
            ?: throw IllegalArgumentException("Original sale transaction $originalSaleTransactionId not found")
        if (origSale.branchId.isBlank() || origSale.branchId != branchId) {
            throw IllegalArgumentException("Original sale branchId (${origSale.branchId}) does not match return branchId ($branchId)")
        }

        val origAllocations = getBatchAllocationsByClientTransactionId(originalSaleTransactionId)
        val now = System.currentTimeMillis()
        val itemIds = mutableSetOf<Int>()

        for (batch in restoredBatches) {
            if (batch.id <= 0) {
                throw IllegalArgumentException("Cannot return to unpersisted or synthetic batch id=${batch.id}")
            }
            if (batch.branchId.isBlank() || batch.branchId != branchId) {
                throw IllegalArgumentException("Batch branchId (${batch.branchId}) does not match return branchId ($branchId)")
            }
            if (batch.globalId.isBlank()) {
                throw IllegalArgumentException("Batch ${batch.id} has blank globalId")
            }
            val existingBatch = getBatchByIdAndBranchDirect(batch.id, branchId)
                ?: throw IllegalArgumentException("Batch ${batch.id} does not exist in branch $branchId")
            if (existingBatch.branchId.isBlank() || existingBatch.branchId != branchId) {
                throw IllegalArgumentException("Existing batch branchId (${existingBatch.branchId}) does not match return branchId ($branchId)")
            }
            if (existingBatch.globalId.isBlank()) {
                throw IllegalArgumentException("Existing batch ${existingBatch.id} has blank globalId")
            }
            if (origAllocations.isNotEmpty()) {
                val matchingAlloc = origAllocations.firstOrNull { it.inventoryBatchId == batch.id || (it.batchGlobalId.isNotBlank() && it.batchGlobalId == existingBatch.globalId) }
                if (matchingAlloc == null) {
                    throw IllegalArgumentException("Batch ${batch.id} was not allocated in original sale $originalSaleTransactionId")
                }
            }
            if (existingBatch.status != BatchStatus.ACTIVE) {
                throw IllegalArgumentException("Cannot restore return into non-active batch ${existingBatch.id} (status=${existingBatch.status})")
            }
            if (batch.stockQuantity < existingBatch.stockQuantity) {
                throw IllegalArgumentException("Restored batch ${batch.id} stockQuantity (${batch.stockQuantity}) cannot be lower than existing stock (${existingBatch.stockQuantity})")
            }

            itemIds.add(existingBatch.inventoryItemId)

            val nextVersion = if (batch.version <= 0L) existingBatch.version + 1L else batch.version + 1L
            val batchToPersist = existingBatch.copy(
                stockQuantity = batch.stockQuantity,
                version = nextVersion,
                updatedAt = now,
                originatingUserUid = userUid
            )
            updateInventoryBatch(batchToPersist)
        }

        for (itemId in itemIds) {
            val item = getInventoryItemById(itemId) ?: continue
            if (item.branchId.isBlank() || item.branchId != branchId) {
                throw IllegalArgumentException("Item $itemId branchId (${item.branchId}) does not match return branchId ($branchId)")
            }
            val allBatches = getBatchesForItemAndBranchDirect(itemId, branchId)
            val activeBatches = allBatches.filter { it.status == BatchStatus.ACTIVE && it.expiryDate > now }
            val calculatedTotalStock = activeBatches.sumOf { it.stockQuantity }
            updateInventoryItem(item.copy(stockQuantity = calculatedTotalStock, lastUpdated = now))
        }

        // Insert refund payment if provided
        if (refundPayment != null) {
            if (refundPayment.branchId.isBlank() || refundPayment.branchId != branchId) {
                throw IllegalArgumentException("Refund payment branchId (${refundPayment.branchId}) does not match return branchId ($branchId)")
            }
            if (refundPayment.paymentGlobalId.isBlank()) {
                throw IllegalArgumentException("Refund payment paymentGlobalId cannot be blank")
            }
            if (refundPayment.originatingUserUid.isBlank()) {
                throw IllegalArgumentException("Refund payment originatingUserUid cannot be blank")
            }
            if (refundPayment.clientTransactionId.isBlank() || refundPayment.clientTransactionId != originalSaleTransactionId) {
                throw IllegalArgumentException("Refund payment clientTransactionId (${refundPayment.clientTransactionId}) must match original sale ($originalSaleTransactionId)")
            }
            if (refundPayment.amount <= 0.0) {
                throw IllegalArgumentException("Refund payment amount must be positive: ${refundPayment.amount}")
            }
            if (refundPayment.transactionType != "REFUND") {
                throw IllegalArgumentException("Refund payment transactionType must be REFUND: ${refundPayment.transactionType}")
            }

            val existingRefund = getPaymentTransactionByGlobalId(refundPayment.paymentGlobalId)
            if (existingRefund != null) {
                val isIdentical = existingRefund.branchId == refundPayment.branchId &&
                        existingRefund.clientTransactionId == refundPayment.clientTransactionId &&
                        kotlin.math.abs(existingRefund.amount - refundPayment.amount) <= 0.001 &&
                        existingRefund.transactionType == refundPayment.transactionType &&
                        existingRefund.paymentMethod == refundPayment.paymentMethod &&
                        existingRefund.originatingUserUid == refundPayment.originatingUserUid &&
                        existingRefund.customerId == refundPayment.customerId
                if (!isIdentical) {
                    throw IllegalStateException("Conflicting duplicate refund payment for globalId '${refundPayment.paymentGlobalId}' with mismatched immutable fields")
                }
            } else {
                val allTxPayments = getPaymentsForTransaction(originalSaleTransactionId)
                val totalPaymentsMade = allTxPayments.filter { it.transactionType in listOf("PAYMENT", "CREDIT_SETTLEMENT") }.sumOf { it.amount }
                val totalPriorRefunds = allTxPayments.filter { it.transactionType == "REFUND" }.sumOf { it.amount }

                if (totalPaymentsMade <= 0.0) {
                    throw IllegalStateException("Cannot refund sale $originalSaleTransactionId with no valid payments recorded")
                }
                val remainingRefundable = totalPaymentsMade - totalPriorRefunds
                if (refundPayment.amount > remainingRefundable + 0.001) {
                    throw IllegalArgumentException("Refund amount (${refundPayment.amount}) exceeds remaining refundable amount ($remainingRefundable)")
                }

                insertPaymentTransaction(refundPayment)

                allocateNextPaymentSequence(
                    clientTxId = refundPayment.clientTransactionId,
                    branchId = refundPayment.branchId,
                    paymentGlobalId = refundPayment.paymentGlobalId
                )

                // Update original sale paymentStatus to reflect refund
                val newTotalRefunded = totalPriorRefunds + refundPayment.amount
                val newStatus = if (kotlin.math.abs(newTotalRefunded - totalPaymentsMade) <= 0.001) {
                    PaymentStatus.REFUNDED
                } else {
                    PaymentStatus.PARTIALLY_REFUNDED
                }
                updateSaleTransaction(origSale.copy(paymentStatus = newStatus))
            }
        }

        // Update return sale transaction if provided
        if (returnSaleTransaction != null) {
            if (returnSaleTransaction.branchId.isBlank() || returnSaleTransaction.branchId != branchId) {
                throw IllegalArgumentException("Return sale transaction branchId mismatch")
            }
            updateSaleTransaction(returnSaleTransaction)
        }

        for (ledger in ledgerEntries) {
            if (ledger.branchId.isBlank() || ledger.branchId != branchId) {
                throw IllegalArgumentException("Ledger entry branchId (${ledger.branchId}) does not match return branchId ($branchId)")
            }
            if (ledger.referenceId.isBlank() || ledger.referenceId != returnTransactionId) {
                throw IllegalArgumentException("Ledger entry referenceId (${ledger.referenceId}) does not match returnTransactionId ($returnTransactionId)")
            }
            insertInventoryLedgerEntry(ledger)
        }

        for (outbox in outboxRecords) {
            if (outbox.branchId.isBlank() || outbox.branchId != branchId) {
                throw IllegalArgumentException("Outbox branchId (${outbox.branchId}) does not match return branchId ($branchId)")
            }
            if (outbox.originatingUserUid.isBlank()) {
                throw IllegalArgumentException("Outbox originatingUserUid cannot be blank")
            }
            if (outbox.clientTransactionId.isBlank() || (outbox.clientTransactionId != returnTransactionId && outbox.clientTransactionId != originalSaleTransactionId)) {
                throw IllegalArgumentException("Outbox clientTransactionId mismatch")
            }
            if (outbox.payloadJson.isBlank()) {
                throw IllegalArgumentException("Outbox payloadJson cannot be blank")
            }
            org.json.JSONObject(outbox.payloadJson)
            insertOutboxRecord(outbox)
        }
    }

    @Transaction
    suspend fun executeInvoiceSettlementTransaction(
        receipt: Receipt,
        saleTransaction: SaleTransaction?,
        payment: PaymentTransaction?,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord>
    ) {
        if (receipt.branchId.isBlank() || receipt.originatingUserUid.isBlank()) {
            throw IllegalArgumentException("Receipt missing branchId or originatingUserUid")
        }
        updateReceipt(receipt)
        if (saleTransaction != null) {
            if (saleTransaction.branchId != receipt.branchId) {
                throw IllegalArgumentException("Sale branchId does not match receipt branchId")
            }
            val existingSale = getSaleTransactionByClientTransactionId(saleTransaction.clientTransactionId)
            val saleToUpdate = if (saleTransaction.id == 0L && existingSale != null) {
                saleTransaction.copy(id = existingSale.id)
            } else {
                saleTransaction
            }
            updateSaleTransaction(saleToUpdate)
        }
        if (payment != null) {
            if (payment.branchId != receipt.branchId) {
                throw IllegalArgumentException("Payment branchId does not match receipt branchId")
            }
            executePaymentTransaction(
                payment = payment,
                updatedSaleTransaction = null,
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
        } else if (saleTransaction != null && (receipt.paymentStatus == PaymentStatus.PAID || saleTransaction.paymentStatus == PaymentStatus.PAID)) {
            val existingPayments = getPaymentsForTransaction(saleTransaction.clientTransactionId)
                .filter { it.transactionType in listOf("PAYMENT", "CREDIT_SETTLEMENT") }
            val totalPaidAlready = existingPayments.sumOf { it.amount }
            val remainingBalance = saleTransaction.grandTotal - totalPaidAlready
            if (remainingBalance > 0.001) {
                val nextSeq = allocateNextPaymentSequence(
                    clientTxId = saleTransaction.clientTransactionId,
                    branchId = saleTransaction.branchId
                )
                val payGlobalId = "PAY_${saleTransaction.branchId}_${saleTransaction.clientTransactionId}_SETTLE_$nextSeq"
                val now = System.currentTimeMillis()
                val settlementPayment = PaymentTransaction(
                    paymentGlobalId = payGlobalId,
                    clientTransactionId = saleTransaction.clientTransactionId,
                    branchId = saleTransaction.branchId,
                    customerId = saleTransaction.customerId,
                    customerNameSnapshot = saleTransaction.customerNameSnapshot,
                    amount = remainingBalance,
                    paymentMethod = saleTransaction.paymentMethod,
                    transactionType = "PAYMENT",
                    timestamp = now,
                    notes = "Invoice settlement",
                    originatingUserUid = receipt.originatingUserUid
                )
                insertPaymentTransaction(settlementPayment)

                val currentSeq = getPaymentSequence(saleTransaction.clientTransactionId, saleTransaction.branchId)
                if (currentSeq != null) {
                    updatePaymentSequence(currentSeq.copy(lastPaymentGlobalId = payGlobalId, updatedAt = now))
                }

                val paymentMap = mapOf(
                    "paymentGlobalId" to settlementPayment.paymentGlobalId,
                    "clientTransactionId" to settlementPayment.clientTransactionId,
                    "branchId" to settlementPayment.branchId,
                    "customerId" to (settlementPayment.customerId ?: 0),
                    "customerNameSnapshot" to settlementPayment.customerNameSnapshot,
                    "amount" to settlementPayment.amount,
                    "paymentMethod" to settlementPayment.paymentMethod,
                    "transactionType" to settlementPayment.transactionType,
                    "timestamp" to settlementPayment.timestamp,
                    "notes" to settlementPayment.notes,
                    "originatingUserUid" to settlementPayment.originatingUserUid,
                    "version" to settlementPayment.version
                )
                val payOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = saleTransaction.branchId,
                    entityType = "PAYMENT",
                    entityId = payGlobalId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(paymentMap).toString(),
                    clientTransactionId = saleTransaction.clientTransactionId,
                    originatingUserUid = receipt.originatingUserUid
                )
                insertOutboxRecord(payOutbox)
            }
        }
        for (outbox in outboxRecords) {
            if (outbox.branchId.isBlank() || outbox.branchId != receipt.branchId) {
                throw IllegalArgumentException("Outbox branchId (${outbox.branchId}) does not match receipt branchId (${receipt.branchId})")
            }
            if (outbox.originatingUserUid.isBlank()) {
                throw IllegalArgumentException("Outbox originatingUserUid cannot be blank")
            }
            if (outbox.payloadJson.isBlank()) {
                throw IllegalArgumentException("Outbox payloadJson cannot be blank")
            }
            insertOutboxRecord(outbox)
        }
    }

    // ==========================================
    // PHASE 27.16: PROCUREMENT DAO OPERATIONS
    // ==========================================

    // --- Suppliers ---
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSupplier(supplier: Supplier): Long

    @Update
    suspend fun updateSupplier(supplier: Supplier)

    @Delete
    suspend fun deleteSupplier(supplier: Supplier)

    @Query("SELECT * FROM suppliers WHERE id = :id LIMIT 1")
    suspend fun getSupplierById(id: Long): Supplier?

    @Query("SELECT * FROM suppliers WHERE globalId = :globalId LIMIT 1")
    suspend fun getSupplierByGlobalId(globalId: String): Supplier?

    @Query("SELECT * FROM suppliers WHERE branchId = :branchId ORDER BY name ASC")
    fun getSuppliersByBranch(branchId: String): Flow<List<Supplier>>

    @Query("SELECT * FROM suppliers WHERE branchId = :branchId ORDER BY name ASC")
    suspend fun getSuppliersByBranchDirect(branchId: String): List<Supplier>

    @Query("SELECT COUNT(*) FROM purchase_orders WHERE branchId = :branchId AND supplierId = :supplierId")
    suspend fun getPurchaseOrderCountBySupplier(branchId: String, supplierId: Long): Int

    @Query("""
        UPDATE suppliers
        SET name = :name,
            contactPerson = :contactPerson,
            email = :email,
            phone = :phone,
            address = :address,
            paymentTerms = :paymentTerms,
            leadTimeDays = :leadTimeDays,
            updatedAt = :updatedAt,
            version = version + 1
        WHERE id = :supplierId AND branchId = :branchId AND version = :expectedVersion
    """)
    suspend fun compareAndSwapSupplierProfile(
        supplierId: Long,
        branchId: String,
        expectedVersion: Long,
        name: String,
        contactPerson: String,
        email: String,
        phone: String,
        address: String,
        paymentTerms: String,
        leadTimeDays: Int,
        updatedAt: Long
    ): Int

    @Query("""
        UPDATE suppliers
        SET isActive = :isActive,
            updatedAt = :updatedAt,
            version = version + 1
        WHERE id = :supplierId AND branchId = :branchId AND version = :expectedVersion
    """)
    suspend fun compareAndSwapSupplierActiveStatus(
        supplierId: Long,
        branchId: String,
        expectedVersion: Long,
        isActive: Boolean,
        updatedAt: Long
    ): Int

    @Transaction
    suspend fun executeSupplierCreationTransaction(
        supplier: Supplier,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long {
        if (supplier.branchId.isBlank()) throw IllegalArgumentException("branchId cannot be blank")
        if (supplier.name.isBlank()) throw IllegalArgumentException("Supplier name cannot be blank")
        if (supplier.leadTimeDays <= 0) throw IllegalArgumentException("leadTimeDays must be > 0")
        if (outboxRecord.branchId != supplier.branchId || outboxRecord.originatingUserUid.isBlank()) {
            throw IllegalArgumentException("Outbox lineage mismatch")
        }

        val supplierId = insertSupplier(supplier)
        insertOutboxRecord(outboxRecord)
        return supplierId
    }

    @Transaction
    suspend fun executeSupplierProfileUpdateTransaction(
        supplierId: Long,
        branchId: String,
        expectedVersion: Long,
        name: String,
        contactPerson: String,
        email: String,
        phone: String,
        address: String,
        paymentTerms: String,
        leadTimeDays: Int,
        now: Long,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ) {
        if (supplierId <= 0) throw IllegalArgumentException("Invalid supplier ID: $supplierId")
        if (branchId.isBlank()) throw IllegalArgumentException("branchId cannot be blank")
        if (name.isBlank()) throw IllegalArgumentException("Supplier name cannot be blank")
        if (leadTimeDays <= 0) throw IllegalArgumentException("leadTimeDays must be > 0")

        val supplier = getSupplierById(supplierId)
            ?: throw IllegalArgumentException("Supplier $supplierId not found")
        if (supplier.branchId != branchId) {
            throw IllegalArgumentException("Branch mismatch on Supplier $supplierId")
        }

        val updatedRows = compareAndSwapSupplierProfile(
            supplierId = supplierId,
            branchId = branchId,
            expectedVersion = expectedVersion,
            name = name,
            contactPerson = contactPerson,
            email = email,
            phone = phone,
            address = address,
            paymentTerms = paymentTerms,
            leadTimeDays = leadTimeDays,
            updatedAt = now
        )

        if (updatedRows != 1) {
            throw IllegalStateException("Stale Supplier state: atomic update failed for Supplier $supplierId (expected version $expectedVersion)")
        }

        if (outboxRecord.branchId != branchId || outboxRecord.originatingUserUid.isBlank()) {
            throw IllegalArgumentException("Outbox lineage mismatch")
        }
        insertOutboxRecord(outboxRecord)
    }

    @Transaction
    suspend fun executeSupplierStatusTransaction(
        supplierId: Long,
        branchId: String,
        expectedVersion: Long,
        isActive: Boolean,
        now: Long,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ) {
        if (supplierId <= 0) throw IllegalArgumentException("Invalid supplier ID: $supplierId")
        if (branchId.isBlank()) throw IllegalArgumentException("branchId cannot be blank")

        val supplier = getSupplierById(supplierId)
            ?: throw IllegalArgumentException("Supplier $supplierId not found")
        if (supplier.branchId != branchId) {
            throw IllegalArgumentException("Branch mismatch on Supplier $supplierId")
        }

        val updatedRows = compareAndSwapSupplierActiveStatus(
            supplierId = supplierId,
            branchId = branchId,
            expectedVersion = expectedVersion,
            isActive = isActive,
            updatedAt = now
        )

        if (updatedRows != 1) {
            throw IllegalStateException("Stale Supplier state: atomic update failed for Supplier $supplierId (expected version $expectedVersion)")
        }

        if (outboxRecord.branchId != branchId || outboxRecord.originatingUserUid.isBlank()) {
            throw IllegalArgumentException("Outbox lineage mismatch")
        }
        insertOutboxRecord(outboxRecord)
    }

    @Transaction
    suspend fun executeSupplierSafeDeletionTransaction(
        supplierId: Long,
        branchId: String,
        userUid: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ) {
        if (supplierId <= 0) throw IllegalArgumentException("Invalid supplier ID: $supplierId")
        if (branchId.isBlank()) throw IllegalArgumentException("branchId cannot be blank")
        if (userUid.isBlank()) throw IllegalArgumentException("userUid cannot be blank")

        val supplier = getSupplierById(supplierId)
            ?: throw IllegalArgumentException("Supplier $supplierId not found")
        if (supplier.branchId != branchId) {
            throw IllegalArgumentException("Branch mismatch on Supplier $supplierId")
        }

        val linkedPoCount = getPurchaseOrderCountBySupplier(branchId, supplierId)
        if (linkedPoCount > 0) {
            throw IllegalStateException("Cannot delete supplier $supplierId: $linkedPoCount purchase order(s) exist. Deactivate instead.")
        }

        deleteSupplier(supplier)

        if (outboxRecord.branchId != branchId || outboxRecord.originatingUserUid.isBlank()) {
            throw IllegalArgumentException("Outbox lineage mismatch")
        }
        insertOutboxRecord(outboxRecord)
    }

    // --- Purchase Orders ---
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPurchaseOrder(po: PurchaseOrder): Long

    @Update
    suspend fun updatePurchaseOrder(po: PurchaseOrder)

    @Delete
    suspend fun deletePurchaseOrder(po: PurchaseOrder)

    @Query("SELECT * FROM purchase_orders WHERE id = :id LIMIT 1")
    suspend fun getPurchaseOrderById(id: Long): PurchaseOrder?

    @Query("SELECT * FROM purchase_orders WHERE id = :id LIMIT 1")
    fun getPurchaseOrderByIdFlow(id: Long): Flow<PurchaseOrder?>

    @Query("SELECT * FROM purchase_orders WHERE poGlobalId = :poGlobalId LIMIT 1")
    suspend fun getPurchaseOrderByGlobalId(poGlobalId: String): PurchaseOrder?

    @Query("SELECT * FROM purchase_orders WHERE clientTransactionId = :clientTransactionId LIMIT 1")
    suspend fun getPurchaseOrderByClientTransactionId(clientTransactionId: String): PurchaseOrder?

    @Query("SELECT * FROM purchase_orders WHERE branchId = :branchId ORDER BY createdAt DESC")
    fun getPurchaseOrdersByBranch(branchId: String): Flow<List<PurchaseOrder>>

    @Query("SELECT * FROM purchase_orders WHERE branchId = :branchId ORDER BY createdAt DESC")
    suspend fun getPurchaseOrdersByBranchDirect(branchId: String): List<PurchaseOrder>

    @Query("SELECT * FROM purchase_orders WHERE branchId = :branchId AND status = :status ORDER BY createdAt DESC")
    fun getPurchaseOrdersByStatus(branchId: String, status: String): Flow<List<PurchaseOrder>>

    @Query("""
        UPDATE purchase_orders
        SET status = :newStatus,
            updatedAt = :updatedAt,
            version = version + 1,
            approvedAt = CASE WHEN :newStatus = 'APPROVED' AND approvedAt IS NULL THEN :now ELSE approvedAt END,
            approvedByUserUid = CASE WHEN :newStatus = 'APPROVED' AND approvedByUserUid IS NULL THEN :userUid ELSE approvedByUserUid END,
            notes = :notes
        WHERE id = :poId AND branchId = :branchId AND version = :expectedVersion
    """)
    suspend fun compareAndSwapPurchaseOrderStatus(
        poId: Long,
        branchId: String,
        expectedVersion: Long,
        newStatus: String,
        updatedAt: Long,
        now: Long,
        userUid: String,
        notes: String
    ): Int

    // --- Purchase Order Lines ---
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPurchaseOrderLine(line: PurchaseOrderLine): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPurchaseOrderLines(lines: List<PurchaseOrderLine>): List<Long>

    @Update
    suspend fun updatePurchaseOrderLine(line: PurchaseOrderLine)

    @Query("SELECT * FROM purchase_order_lines WHERE id = :id LIMIT 1")
    suspend fun getPurchaseOrderLineById(id: Long): PurchaseOrderLine?

    @Query("SELECT * FROM purchase_order_lines WHERE lineGlobalId = :lineGlobalId LIMIT 1")
    suspend fun getPurchaseOrderLineByGlobalId(lineGlobalId: String): PurchaseOrderLine?

    @Query("SELECT * FROM purchase_order_lines WHERE poId = :poId ORDER BY id ASC")
    suspend fun getPurchaseOrderLinesByPoId(poId: Long): List<PurchaseOrderLine>

    @Query("SELECT * FROM purchase_order_lines WHERE poId = :poId ORDER BY id ASC")
    fun getPurchaseOrderLinesByPoIdFlow(poId: Long): Flow<List<PurchaseOrderLine>>

    @Query("SELECT * FROM purchase_order_lines WHERE poGlobalId = :poGlobalId ORDER BY id ASC")
    suspend fun getPurchaseOrderLinesByPoGlobalId(poGlobalId: String): List<PurchaseOrderLine>

    @Query("""
        UPDATE purchase_order_lines
        SET quantityReceived = :newQuantityReceived,
            status = :newStatus,
            updatedAt = :updatedAt,
            version = version + 1
        WHERE id = :lineId AND branchId = :branchId AND version = :expectedVersion
    """)
    suspend fun compareAndSwapPurchaseOrderLineReceiving(
        lineId: Long,
        branchId: String,
        expectedVersion: Long,
        newQuantityReceived: Int,
        newStatus: String,
        updatedAt: Long
    ): Int

    @Query("""
        UPDATE purchase_orders
        SET status = :newStatus,
            updatedAt = :updatedAt,
            version = version + 1
        WHERE id = :poId AND branchId = :branchId AND version = :expectedVersion
    """)
    suspend fun compareAndSwapPurchaseOrderReceivingStatus(
        poId: Long,
        branchId: String,
        expectedVersion: Long,
        newStatus: String,
        updatedAt: Long
    ): Int

    // --- Purchase Receipts ---
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPurchaseReceiptRecord(receipt: PurchaseReceiptRecord): Long

    @Query("SELECT * FROM purchase_receipts WHERE id = :id LIMIT 1")
    suspend fun getPurchaseReceiptById(id: Long): PurchaseReceiptRecord?

    @Query("SELECT * FROM purchase_receipts WHERE receiptGlobalId = :receiptGlobalId LIMIT 1")
    suspend fun getPurchaseReceiptByGlobalId(receiptGlobalId: String): PurchaseReceiptRecord?

    @Query("SELECT * FROM purchase_receipts WHERE clientTransactionId = :clientTransactionId LIMIT 1")
    suspend fun getPurchaseReceiptByClientTransactionId(clientTransactionId: String): PurchaseReceiptRecord?

    @Query("SELECT * FROM purchase_receipts WHERE poId = :poId ORDER BY receivedAt DESC")
    suspend fun getPurchaseReceiptsByPoId(poId: Long): List<PurchaseReceiptRecord>

    @Query("SELECT * FROM purchase_receipts WHERE poId = :poId ORDER BY receivedAt DESC")
    fun getPurchaseReceiptsByPoIdFlow(poId: Long): Flow<List<PurchaseReceiptRecord>>

    @Query("SELECT * FROM purchase_receipts WHERE branchId = :branchId ORDER BY receivedAt DESC")
    fun getPurchaseReceiptsByBranch(branchId: String): Flow<List<PurchaseReceiptRecord>>

    @Query("DELETE FROM purchase_orders")
    suspend fun clearPurchaseOrders()

    @Query("DELETE FROM purchase_order_lines")
    suspend fun clearPurchaseOrderLines()

    @Query("DELETE FROM purchase_receipts")
    suspend fun clearPurchaseReceiptRecords()

    @Query("DELETE FROM suppliers")
    suspend fun clearSuppliers()

    // --- Procurement Transactions ---

    @Transaction
    suspend fun executePurchaseOrderCreationTransaction(
        po: PurchaseOrder,
        lines: List<PurchaseOrderLine>,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord>
    ): Long {
        if (po.branchId.isBlank()) throw IllegalArgumentException("PurchaseOrder branchId cannot be blank")
        if (po.originatingUserUid.isBlank()) throw IllegalArgumentException("PurchaseOrder originatingUserUid cannot be blank")
        if (po.poGlobalId.isBlank()) throw IllegalArgumentException("PurchaseOrder poGlobalId cannot be blank")
        if (po.clientTransactionId.isBlank()) throw IllegalArgumentException("PurchaseOrder clientTransactionId cannot be blank")
        if (po.status !in PurchaseOrder.VALID_STATUSES) throw IllegalArgumentException("Invalid PO status: ${po.status}")
        if (lines.isEmpty()) throw IllegalArgumentException("PurchaseOrder must have at least one line item")

        // Idempotency check
        val existingPo = getPurchaseOrderByClientTransactionId(po.clientTransactionId)
        if (existingPo != null) {
            if (existingPo.poGlobalId != po.poGlobalId || existingPo.branchId != po.branchId) {
                throw IllegalStateException("Conflicting PO with clientTransactionId ${po.clientTransactionId} already exists")
            }
            return existingPo.id
        }

        for (line in lines) {
            if (line.branchId.isBlank() || line.branchId != po.branchId) {
                throw IllegalArgumentException("PO Line branchId (${line.branchId}) does not match PO branchId (${po.branchId})")
            }
            if (line.lineGlobalId.isBlank()) throw IllegalArgumentException("PO Line lineGlobalId cannot be blank")
            if (line.quantityOrdered <= 0) throw IllegalArgumentException("PO Line quantityOrdered must be > 0: ${line.quantityOrdered}")
            if (line.quantityReceived < 0) throw IllegalArgumentException("PO Line quantityReceived cannot be negative")
            if (line.unitCost <= 0.0) throw IllegalArgumentException("PO Line unitCost must be > 0: ${line.unitCost}")
            if (line.inventoryItemId <= 0) throw IllegalArgumentException("PO Line inventoryItemId must be > 0: ${line.inventoryItemId}")
        }

        val poId = insertPurchaseOrder(po)
        val linesToInsert = lines.map { it.copy(poId = poId, poGlobalId = po.poGlobalId) }
        insertPurchaseOrderLines(linesToInsert)

        for (outbox in outboxRecords) {
            if (outbox.branchId.isBlank() || outbox.branchId != po.branchId) {
                throw IllegalArgumentException("Outbox branchId (${outbox.branchId}) does not match PO branchId (${po.branchId})")
            }
            if (outbox.originatingUserUid.isBlank()) {
                throw IllegalArgumentException("Outbox originatingUserUid cannot be blank")
            }
            if (outbox.payloadJson.isBlank()) {
                throw IllegalArgumentException("Outbox payloadJson cannot be blank")
            }
            insertOutboxRecord(outbox)
        }
        return poId
    }

    @Transaction
    suspend fun executePurchaseOrderStatusTransitionTransaction(
        poId: Long,
        newStatus: String,
        branchId: String,
        userUid: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord,
        expectedVersion: Long? = null,
        notes: String? = null
    ) {
        if (branchId.isBlank()) throw IllegalArgumentException("branchId cannot be blank")
        if (userUid.isBlank()) throw IllegalArgumentException("userUid cannot be blank")
        if (newStatus !in PurchaseOrder.VALID_STATUSES) throw IllegalArgumentException("Invalid target PO status: $newStatus")

        val po = getPurchaseOrderById(poId)
            ?: throw IllegalArgumentException("PurchaseOrder $poId does not exist")
        if (po.branchId != branchId) {
            throw IllegalArgumentException("Branch mismatch: PO branch '${po.branchId}' vs requested '$branchId'")
        }
        val targetVersion = expectedVersion ?: po.version
        if (po.version != targetVersion) {
            throw IllegalStateException("Stale PO state: expected version $targetVersion, found current version ${po.version}")
        }
        if (!PurchaseOrder.canTransition(po.status, newStatus)) {
            throw IllegalStateException("Illegal PO status transition: '${po.status}' -> '$newStatus'")
        }

        val now = System.currentTimeMillis()
        val finalNotes = notes ?: po.notes

        val updatedRows = compareAndSwapPurchaseOrderStatus(
            poId = poId,
            branchId = branchId,
            expectedVersion = targetVersion,
            newStatus = newStatus,
            updatedAt = now,
            now = now,
            userUid = userUid,
            notes = finalNotes
        )

        if (updatedRows != 1) {
            throw IllegalStateException("Stale PO state: atomic update failed for PO $poId (expected version $targetVersion)")
        }

        if (outboxRecord.branchId != branchId || outboxRecord.originatingUserUid.isBlank()) {
            throw IllegalArgumentException("Outbox lineage mismatch")
        }
        insertOutboxRecord(outboxRecord)
    }

    @Transaction
    suspend fun executeGoodsReceiptTransaction(
        poId: Long,
        poLineId: Long,
        branchId: String,
        quantityReceived: Int,
        batchNumber: String,
        expiryDate: Long,
        unitCost: Double,
        supplierInvoiceNumber: String = "",
        clientTransactionId: String,
        receiptGlobalId: String,
        userUid: String,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord> = emptyList(),
        expectedPoVersion: Long? = null,
        expectedLineVersion: Long? = null
    ): Long {
        if (branchId.isBlank()) throw IllegalArgumentException("branchId cannot be blank")
        if (userUid.isBlank()) throw IllegalArgumentException("userUid cannot be blank")
        if (clientTransactionId.isBlank()) throw IllegalArgumentException("clientTransactionId cannot be blank")
        if (receiptGlobalId.isBlank()) throw IllegalArgumentException("receiptGlobalId cannot be blank")
        if (quantityReceived <= 0) throw IllegalArgumentException("quantityReceived must be > 0: $quantityReceived")
        if (unitCost <= 0.0) throw IllegalArgumentException("unitCost must be > 0: $unitCost")
        if (batchNumber.isBlank()) throw IllegalArgumentException("batchNumber cannot be blank")
        if (batchNumber.startsWith("MIGRATED-LEGACY-") || batchNumber.startsWith("LOT-") ||
            batchNumber.equals("N/A", ignoreCase = true) || batchNumber.equals("None", ignoreCase = true)
        ) {
            throw IllegalArgumentException("Synthetic or placeholder batch number rejected: $batchNumber")
        }
        val now = System.currentTimeMillis()
        if (expiryDate <= now) {
            throw IllegalArgumentException("expiryDate must be in the future (expiryDate=$expiryDate, now=$now)")
        }

        // 1. Critical Idempotency Check BEFORE any physical inventory mutation
        val existingReceipt = getPurchaseReceiptByClientTransactionId(clientTransactionId)
        if (existingReceipt != null) {
            val line = getPurchaseOrderLineById(poLineId)
            val isIdentical = existingReceipt.receiptGlobalId == receiptGlobalId &&
                    existingReceipt.poId == poId &&
                    existingReceipt.poLineId == poLineId &&
                    existingReceipt.branchId == branchId &&
                    (line == null || existingReceipt.inventoryItemId == line.inventoryItemId) &&
                    existingReceipt.quantityReceived == quantityReceived &&
                    existingReceipt.batchNumber == batchNumber &&
                    existingReceipt.expiryDate == expiryDate &&
                    Math.abs(existingReceipt.unitCost - unitCost) < 0.0001 &&
                    existingReceipt.supplierInvoiceNumber == supplierInvoiceNumber
            if (isIdentical) {
                // Idempotent replay: Return existing receipt with ZERO additional physical inventory mutations, ledger entries, or PO updates
                return existingReceipt.id
            } else {
                // Conflicting replay: Fail closed
                throw IllegalStateException("Conflicting purchase receipt with clientTransactionId $clientTransactionId already exists")
            }
        }

        // 2. Validate Procurement Lineage & Entities
        val po = getPurchaseOrderById(poId)
            ?: throw IllegalArgumentException("PurchaseOrder $poId does not exist")
        if (po.branchId != branchId) {
            throw IllegalArgumentException("Branch mismatch: PO branch '${po.branchId}' vs requested '$branchId'")
        }
        if (po.status != PurchaseOrder.STATUS_ORDERED && po.status != PurchaseOrder.STATUS_PARTIALLY_RECEIVED) {
            throw IllegalStateException("Cannot receive goods for PO in state: ${po.status}")
        }
        if (expectedPoVersion != null && po.version != expectedPoVersion) {
            throw IllegalStateException("Concurrent modification detected: Stale PO version (expected: $expectedPoVersion, current: ${po.version})")
        }
        val targetPoVersion = expectedPoVersion ?: po.version

        val line = getPurchaseOrderLineById(poLineId)
            ?: throw IllegalArgumentException("PurchaseOrderLine $poLineId does not exist")
        if (line.poId != poId || line.branchId != branchId) {
            throw IllegalArgumentException("Line $poLineId does not belong to PO $poId in branch $branchId")
        }
        if (expectedLineVersion != null && line.version != expectedLineVersion) {
            throw IllegalStateException("Concurrent modification detected: Stale PO line version (expected: $expectedLineVersion, current: ${line.version})")
        }
        val targetLineVersion = expectedLineVersion ?: line.version

        val outstanding = line.quantityOrdered - line.quantityReceived
        if (outstanding <= 0 || line.status == PurchaseOrderLine.STATUS_RECEIVED) {
            throw IllegalStateException("Cannot receive against line $poLineId: line is already fully received (ordered: ${line.quantityOrdered}, received: ${line.quantityReceived})")
        }
        if (quantityReceived > outstanding) {
            throw IllegalArgumentException("Over-receipt rejected: requested ($quantityReceived) > outstanding ($outstanding), current received (${line.quantityReceived}) of ordered (${line.quantityOrdered})")
        }

        // 3. Delegate Physical Inventory Intake to Authoritative Inventory Layer
        val intakeResult = executeAuthoritativeInventoryIntake(
            inventoryItemId = line.inventoryItemId.toInt(),
            branchId = branchId,
            batchNumber = batchNumber,
            expiryDate = expiryDate,
            quantityReceived = quantityReceived,
            unitCost = unitCost,
            supplierName = po.supplierNameSnapshot,
            originatingUserUid = userUid,
            referenceId = clientTransactionId,
            ledgerNotes = "PO #${po.poNumber} Line #${line.id} Goods Receipt (Receipt: $receiptGlobalId)",
            creditAccount = if (po.supplierNameSnapshot.isNotBlank()) "SUPPLIER:${po.supplierNameSnapshot}" else null
        )

        // 4. Persist Procurement-Owned PurchaseReceiptRecord
        val receiptRecord = PurchaseReceiptRecord(
            receiptGlobalId = receiptGlobalId,
            clientTransactionId = clientTransactionId,
            poId = poId,
            poLineId = poLineId,
            branchId = branchId,
            inventoryItemId = line.inventoryItemId,
            inventoryBatchId = intakeResult.batchId,
            inventoryBatchGlobalId = intakeResult.batchGlobalId,
            batchNumber = batchNumber,
            expiryDate = expiryDate,
            quantityReceived = quantityReceived,
            unitCost = unitCost,
            totalCost = unitCost * quantityReceived,
            supplierInvoiceNumber = supplierInvoiceNumber,
            receivedAt = now,
            originatingUserUid = userUid,
            version = 1L
        )
        val receiptId = insertPurchaseReceiptRecord(receiptRecord)

        // 5. Update Procurement PurchaseOrderLine via CAS
        val newReceivedOnLine = line.quantityReceived + quantityReceived
        val updatedLineStatus = if (newReceivedOnLine >= line.quantityOrdered) {
            PurchaseOrderLine.STATUS_RECEIVED
        } else {
            PurchaseOrderLine.STATUS_PARTIALLY_RECEIVED
        }
        val lineCasRows = compareAndSwapPurchaseOrderLineReceiving(
            lineId = poLineId,
            branchId = branchId,
            expectedVersion = targetLineVersion,
            newQuantityReceived = newReceivedOnLine,
            newStatus = updatedLineStatus,
            updatedAt = now
        )
        if (lineCasRows != 1) {
            throw IllegalStateException("Concurrent modification detected: Failed to update PO line $poLineId via CAS (expected version $targetLineVersion)")
        }

        // 6. Update Parent PurchaseOrder Status via CAS
        val allPoLines = getPurchaseOrderLinesByPoId(poId)
        val allLinesReceived = allPoLines.all {
            if (it.id == poLineId) updatedLineStatus == PurchaseOrderLine.STATUS_RECEIVED
            else it.quantityReceived >= it.quantityOrdered
        }
        val newPoStatus = if (allLinesReceived) {
            PurchaseOrder.STATUS_RECEIVED
        } else {
            PurchaseOrder.STATUS_PARTIALLY_RECEIVED
        }
        val poCasRows = compareAndSwapPurchaseOrderReceivingStatus(
            poId = poId,
            branchId = branchId,
            expectedVersion = targetPoVersion,
            newStatus = newPoStatus,
            updatedAt = now
        )
        if (poCasRows != 1) {
            throw IllegalStateException("Concurrent modification detected: Failed to update PO $poId via CAS (expected version $targetPoVersion)")
        }

        // 7. Validate any caller-provided Outbox Records
        for (outbox in outboxRecords) {
            if (outbox.branchId.isBlank() || outbox.branchId != branchId) {
                throw IllegalArgumentException("Outbox branchId (${outbox.branchId}) does not match receipt branchId ($branchId)")
            }
            if (outbox.originatingUserUid.isBlank()) {
                throw IllegalArgumentException("Outbox originatingUserUid cannot be blank")
            }
            if (outbox.payloadJson.isBlank()) {
                throw IllegalArgumentException("Outbox payloadJson cannot be blank")
            }
            org.json.JSONObject(outbox.payloadJson)
        }

        // 8. Build and Persist Authoritative Post-Transaction Outbox Records
        val updatedPo = po.copy(
            status = newPoStatus,
            updatedAt = now,
            version = targetPoVersion + 1L
        )
        val updatedLine = line.copy(
            quantityReceived = newReceivedOnLine,
            status = updatedLineStatus,
            updatedAt = now,
            version = targetLineVersion + 1L
        )
        val updatedInventoryItem = getInventoryItemById(line.inventoryItemId.toInt())
            ?: throw IllegalStateException("Inventory item ${line.inventoryItemId} not found after intake")
        val createdBatch = getBatchById(intakeResult.batchId.toInt())

        // 8.1 PURCHASE_RECEIPT
        val receiptPayload = mapOf(
            "receiptGlobalId" to receiptRecord.receiptGlobalId,
            "clientTransactionId" to receiptRecord.clientTransactionId,
            "poId" to receiptRecord.poId,
            "poLineId" to receiptRecord.poLineId,
            "branchId" to receiptRecord.branchId,
            "inventoryItemId" to receiptRecord.inventoryItemId,
            "inventoryBatchId" to receiptRecord.inventoryBatchId,
            "inventoryBatchGlobalId" to receiptRecord.inventoryBatchGlobalId,
            "batchNumber" to receiptRecord.batchNumber,
            "expiryDate" to receiptRecord.expiryDate,
            "quantityReceived" to receiptRecord.quantityReceived,
            "unitCost" to receiptRecord.unitCost,
            "totalCost" to receiptRecord.totalCost,
            "supplierInvoiceNumber" to receiptRecord.supplierInvoiceNumber,
            "receivedAt" to receiptRecord.receivedAt,
            "originatingUserUid" to receiptRecord.originatingUserUid,
            "version" to receiptRecord.version
        )
        val receiptOutbox = com.example.data.sync.SyncOutboxRecord(
            branchId = branchId,
            entityType = "PURCHASE_RECEIPT",
            entityId = receiptGlobalId,
            operationType = "UPSERT",
            payloadJson = org.json.JSONObject(receiptPayload).toString(),
            clientTransactionId = clientTransactionId,
            originatingUserUid = userUid
        )

        // 8.2 PURCHASE_ORDER_LINE
        val linePayload = mapOf(
            "id" to updatedLine.id,
            "lineGlobalId" to updatedLine.lineGlobalId,
            "poId" to updatedLine.poId,
            "branchId" to updatedLine.branchId,
            "inventoryItemId" to updatedLine.inventoryItemId,
            "productNameSnapshot" to updatedLine.productNameSnapshot,
            "dosageSnapshot" to updatedLine.dosageSnapshot,
            "quantityOrdered" to updatedLine.quantityOrdered,
            "quantityReceived" to updatedLine.quantityReceived,
            "unitCost" to updatedLine.unitCost,
            "totalCost" to updatedLine.totalCost,
            "status" to updatedLine.status,
            "updatedAt" to updatedLine.updatedAt,
            "version" to updatedLine.version,
            "originatingUserUid" to userUid,
            "clientTransactionId" to clientTransactionId,
            "receiptGlobalId" to receiptGlobalId
        )
        val lineOutbox = com.example.data.sync.SyncOutboxRecord(
            branchId = branchId,
            entityType = "PURCHASE_ORDER_LINE",
            entityId = updatedLine.lineGlobalId,
            operationType = "UPSERT",
            payloadJson = org.json.JSONObject(linePayload).toString(),
            clientTransactionId = clientTransactionId,
            originatingUserUid = userUid
        )

        // 8.3 PURCHASE_ORDER
        val poPayload = mapOf(
            "id" to updatedPo.id,
            "poGlobalId" to updatedPo.poGlobalId,
            "poNumber" to updatedPo.poNumber,
            "supplierId" to updatedPo.supplierId,
            "supplierNameSnapshot" to updatedPo.supplierNameSnapshot,
            "branchId" to updatedPo.branchId,
            "status" to updatedPo.status,
            "orderDate" to updatedPo.orderDate,
            "expectedDeliveryDate" to updatedPo.expectedDeliveryDate,
            "totalCost" to updatedPo.totalCost,
            "notes" to updatedPo.notes,
            "createdAt" to updatedPo.createdAt,
            "updatedAt" to updatedPo.updatedAt,
            "approvedAt" to (updatedPo.approvedAt ?: 0L),
            "approvedByUserUid" to (updatedPo.approvedByUserUid ?: ""),
            "version" to updatedPo.version,
            "originatingUserUid" to userUid,
            "clientTransactionId" to clientTransactionId,
            "receiptGlobalId" to receiptGlobalId
        )
        val poOutbox = com.example.data.sync.SyncOutboxRecord(
            branchId = branchId,
            entityType = "PURCHASE_ORDER",
            entityId = updatedPo.poGlobalId,
            operationType = "UPSERT",
            payloadJson = org.json.JSONObject(poPayload).toString(),
            clientTransactionId = clientTransactionId,
            originatingUserUid = userUid
        )

        // 8.4 INVENTORY_BATCH
        val batchPayload = mapOf(
            "id" to intakeResult.batchId,
            "inventoryItemId" to line.inventoryItemId,
            "batchNumber" to batchNumber,
            "stockQuantity" to quantityReceived,
            "expiryDate" to expiryDate,
            "price" to (createdBatch?.price ?: (unitCost * 1.3)),
            "costPrice" to unitCost,
            "receivedAt" to now,
            "branchId" to branchId,
            "version" to (createdBatch?.version ?: 1L),
            "updatedAt" to now,
            "originatingUserUid" to userUid,
            "globalId" to intakeResult.batchGlobalId,
            "status" to BatchStatus.ACTIVE,
            "supplier" to (createdBatch?.supplier ?: po.supplierNameSnapshot),
            "clientTransactionId" to clientTransactionId,
            "receiptGlobalId" to receiptGlobalId
        )
        val batchOutbox = com.example.data.sync.SyncOutboxRecord(
            branchId = branchId,
            entityType = "INVENTORY_BATCH",
            entityId = intakeResult.batchGlobalId,
            operationType = "UPSERT",
            payloadJson = org.json.JSONObject(batchPayload).toString(),
            clientTransactionId = clientTransactionId,
            originatingUserUid = userUid
        )

        // 8.5 INVENTORY
        val invPayload = mapOf(
            "id" to updatedInventoryItem.id,
            "name" to updatedInventoryItem.name,
            "category" to updatedInventoryItem.category,
            "dosage" to updatedInventoryItem.dosage,
            "stockQuantity" to updatedInventoryItem.stockQuantity,
            "unitForm" to updatedInventoryItem.unitForm,
            "price" to updatedInventoryItem.price,
            "expiryDate" to updatedInventoryItem.expiryDate,
            "minRequiredStock" to updatedInventoryItem.minRequiredStock,
            "supplier" to updatedInventoryItem.supplier,
            "totalSoldQuantity" to updatedInventoryItem.totalSoldQuantity,
            "brand" to updatedInventoryItem.brand,
            "salesStrategy" to updatedInventoryItem.salesStrategy,
            "lastUpdated" to updatedInventoryItem.lastUpdated,
            "branchId" to branchId,
            "originatingUserUid" to userUid,
            "clientTransactionId" to clientTransactionId,
            "receiptGlobalId" to receiptGlobalId
        )
        val inventoryOutbox = com.example.data.sync.SyncOutboxRecord(
            branchId = branchId,
            entityType = "INVENTORY",
            entityId = updatedInventoryItem.id.toString(),
            operationType = "UPSERT",
            payloadJson = org.json.JSONObject(invPayload).toString(),
            clientTransactionId = clientTransactionId,
            originatingUserUid = userUid
        )

        val authoritativeOutbox = listOf(receiptOutbox, lineOutbox, poOutbox, batchOutbox, inventoryOutbox)
        for (record in authoritativeOutbox) {
            insertOutboxRecord(record)
        }
        for (custom in outboxRecords) {
            if (custom.entityType !in setOf("PURCHASE_RECEIPT", "PURCHASE_ORDER_LINE", "PURCHASE_ORDER", "INVENTORY_BATCH", "INVENTORY")) {
                insertOutboxRecord(custom)
            }
        }

        return receiptId
    }

    @Transaction
    suspend fun executeSupplierReturnTransaction(
        batchId: Long,
        branchId: String,
        returnQuantity: Int,
        supplierName: String,
        reason: String,
        clientTransactionId: String,
        userUid: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ) {
        if (branchId.isBlank()) throw IllegalArgumentException("branchId cannot be blank")
        if (userUid.isBlank()) throw IllegalArgumentException("userUid cannot be blank")
        if (clientTransactionId.isBlank()) throw IllegalArgumentException("clientTransactionId cannot be blank")
        if (returnQuantity <= 0) throw IllegalArgumentException("returnQuantity must be > 0: $returnQuantity")

        // Delegate physical stock deduction to authoritative inventory layer
        executeAuthoritativeInventorySupplierReturn(
            batchId = batchId,
            branchId = branchId,
            returnQuantity = returnQuantity,
            supplierName = supplierName,
            reason = reason,
            referenceId = clientTransactionId,
            userUid = userUid
        )

        // Validate and write Outbox record
        if (outboxRecord.branchId != branchId || outboxRecord.originatingUserUid.isBlank()) {
            throw IllegalArgumentException("Outbox lineage mismatch")
        }
        if (outboxRecord.payloadJson.isBlank()) {
            throw IllegalArgumentException("Outbox payloadJson cannot be blank")
        }
        org.json.JSONObject(outboxRecord.payloadJson)
        insertOutboxRecord(outboxRecord)
    }

    // ==========================================
    // PHASE 27.17: CUSTOMER & CLINICAL CONTINUITY TRANSACTIONS
    // ==========================================

    @Transaction
    suspend fun executeCustomerUpsertTransaction(
        customer: Customer,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long {
        if (branchId.isBlank()) throw IllegalArgumentException("branchId cannot be blank")
        if (userUid.isBlank()) throw IllegalArgumentException("userUid cannot be blank")
        if (clientTransactionId.isBlank()) throw IllegalArgumentException("clientTransactionId cannot be blank")
        if (customer.name.isBlank()) throw IllegalArgumentException("customer name cannot be blank")
        if (customer.phoneNumber.isBlank()) throw IllegalArgumentException("customer phoneNumber cannot be blank")

        if (outboxRecord.branchId.isBlank() || outboxRecord.branchId != branchId) {
            throw IllegalArgumentException("Outbox branchId (${outboxRecord.branchId}) does not match branchId ($branchId)")
        }
        if (outboxRecord.originatingUserUid.isBlank() || outboxRecord.originatingUserUid != userUid) {
            throw IllegalArgumentException("Outbox originatingUserUid (${outboxRecord.originatingUserUid}) does not match userUid ($userUid)")
        }
        if (outboxRecord.clientTransactionId.isNotBlank() && outboxRecord.clientTransactionId != clientTransactionId) {
            throw IllegalArgumentException("Outbox clientTransactionId (${outboxRecord.clientTransactionId}) does not match clientTransactionId ($clientTransactionId)")
        }
        if (outboxRecord.payloadJson.isBlank()) {
            throw IllegalArgumentException("Outbox payloadJson cannot be blank")
        }
        org.json.JSONObject(outboxRecord.payloadJson)

        val now = System.currentTimeMillis()
        val customerGlobalId = if (customer.globalId.isBlank()) java.util.UUID.randomUUID().toString() else customer.globalId

        // 1. Idempotency Check by clientTransactionId
        val existingByTx = getCustomerByClientTransactionId(clientTransactionId)
        if (existingByTx != null) {
            val isIdentical = existingByTx.name == customer.name &&
                    existingByTx.phoneNumber == customer.phoneNumber &&
                    (existingByTx.globalId == customerGlobalId || customer.globalId.isBlank())
            if (isIdentical) {
                val existingBranchLink = getCustomerBranchDirect(existingByTx.id, branchId)
                if (existingBranchLink == null) {
                    val branchLink = CustomerBranch(
                        customerId = existingByTx.id,
                        branchId = branchId,
                        firstSeenAt = now,
                        lastInteractionAt = now,
                        originatingUserUid = userUid,
                        clientTransactionId = clientTransactionId,
                        version = 1L
                    )
                    insertCustomerBranch(branchLink)
                }
                return existingByTx.id.toLong()
            } else {
                throw IllegalStateException("Conflicting customer replay for clientTransactionId: $clientTransactionId")
            }
        }

        // 2. Check by globalId
        val existingByGlobal = getCustomerByGlobalId(customerGlobalId)
        val customerIdToReturn: Long
        if (existingByGlobal != null) {
            val updated = customer.copy(
                id = existingByGlobal.id,
                globalId = customerGlobalId,
                clientTransactionId = clientTransactionId,
                branchId = branchId,
                originatingUserUid = userUid,
                updatedAt = now,
                lastInteractionAt = now,
                version = existingByGlobal.version + 1L
            )
            updateCustomer(updated)
            customerIdToReturn = existingByGlobal.id.toLong()
        } else {
            val toInsert = customer.copy(
                id = 0,
                globalId = customerGlobalId,
                clientTransactionId = clientTransactionId,
                branchId = branchId,
                originatingUserUid = userUid,
                dateAdded = if (customer.dateAdded > 0) customer.dateAdded else now,
                updatedAt = now,
                lastInteractionAt = now,
                version = 1L
            )
            val insertedId = insertCustomer(toInsert)
            customerIdToReturn = insertedId
        }

        // 3. Ensure CustomerBranch link
        val existingBranchLink = getCustomerBranchDirect(customerIdToReturn.toInt(), branchId)
        if (existingBranchLink == null) {
            val branchLink = CustomerBranch(
                customerId = customerIdToReturn.toInt(),
                branchId = branchId,
                firstSeenAt = now,
                lastInteractionAt = now,
                originatingUserUid = userUid,
                clientTransactionId = clientTransactionId,
                version = 1L
            )
            insertCustomerBranch(branchLink)
        } else {
            val updatedBranchLink = existingBranchLink.copy(
                lastInteractionAt = now,
                version = existingBranchLink.version + 1L
            )
            updateCustomerBranch(updatedBranchLink)
        }

        // 4. Validate and write Outbox record
        val outboxJson = org.json.JSONObject(outboxRecord.payloadJson)
        outboxJson.put("customerId", customerIdToReturn)
        outboxJson.put("globalId", customerGlobalId)
        val finalOutbox = outboxRecord.copy(
            entityId = customerIdToReturn.toString(),
            clientTransactionId = clientTransactionId,
            branchId = branchId,
            originatingUserUid = userUid,
            payloadJson = outboxJson.toString()
        )
        insertOutboxRecord(finalOutbox)

        return customerIdToReturn
    }

    @Transaction
    suspend fun executeCustomerMedicationUpsertTransaction(
        medication: CustomerMedication,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long {
        if (branchId.isBlank()) throw IllegalArgumentException("branchId cannot be blank")
        if (userUid.isBlank()) throw IllegalArgumentException("userUid cannot be blank")
        if (clientTransactionId.isBlank()) throw IllegalArgumentException("clientTransactionId cannot be blank")
        if (medication.customerId <= 0) throw IllegalArgumentException("medication must reference a valid customerId: ${medication.customerId}")
        if (medication.medicationName.isBlank()) throw IllegalArgumentException("medicationName cannot be blank")

        val parentCustomer = getCustomerById(medication.customerId)
            ?: throw IllegalArgumentException("Customer ${medication.customerId} does not exist in local database")
        getCustomerBranchDirect(medication.customerId, branchId)
            ?: throw IllegalArgumentException("Customer ${medication.customerId} has no active care relationship with branch $branchId")

        if (outboxRecord.branchId.isBlank() || outboxRecord.branchId != branchId) {
            throw IllegalArgumentException("Outbox branchId (${outboxRecord.branchId}) does not match branchId ($branchId)")
        }
        if (outboxRecord.originatingUserUid.isBlank() || outboxRecord.originatingUserUid != userUid) {
            throw IllegalArgumentException("Outbox originatingUserUid (${outboxRecord.originatingUserUid}) does not match userUid ($userUid)")
        }
        if (outboxRecord.clientTransactionId.isNotBlank() && outboxRecord.clientTransactionId != clientTransactionId) {
            throw IllegalArgumentException("Outbox clientTransactionId (${outboxRecord.clientTransactionId}) does not match clientTransactionId ($clientTransactionId)")
        }
        if (outboxRecord.payloadJson.isBlank()) {
            throw IllegalArgumentException("Outbox payloadJson cannot be blank")
        }
        org.json.JSONObject(outboxRecord.payloadJson)

        val now = System.currentTimeMillis()
        val medGlobalId = if (medication.globalId.isBlank()) java.util.UUID.randomUUID().toString() else medication.globalId

        // 1. Idempotency Check by clientTransactionId
        val existingByTx = getCustomerMedicationByClientTxId(clientTransactionId)
        if (existingByTx != null) {
            val isIdentical = existingByTx.customerId == medication.customerId &&
                    existingByTx.medicationName == medication.medicationName &&
                    existingByTx.inventoryItemId == medication.inventoryItemId &&
                    existingByTx.branchId == branchId
            if (isIdentical) {
                return existingByTx.id.toLong()
            } else {
                throw IllegalStateException("Conflicting customer medication replay for clientTransactionId: $clientTransactionId")
            }
        }

        // 2. Check by globalId
        val existingByGlobal = getCustomerMedicationByGlobalId(medGlobalId)
        val medIdToReturn: Long
        if (existingByGlobal != null) {
            if (existingByGlobal.customerId != medication.customerId) {
                throw IllegalStateException("Cannot change customerId for existing medication globalId $medGlobalId")
            }
            val updated = medication.copy(
                id = existingByGlobal.id,
                globalId = medGlobalId,
                clientTransactionId = clientTransactionId,
                branchId = branchId,
                originatingUserUid = userUid,
                version = existingByGlobal.version + 1L
            )
            updateCustomerMedication(updated)
            medIdToReturn = existingByGlobal.id.toLong()
        } else {
            val toInsert = medication.copy(
                id = 0,
                globalId = medGlobalId,
                clientTransactionId = clientTransactionId,
                branchId = branchId,
                originatingUserUid = userUid,
                dateAdded = if (medication.dateAdded > 0) medication.dateAdded else now,
                version = 1L
            )
            medIdToReturn = insertCustomerMedication(toInsert)
        }

        // 3. Update customer last interaction
        val updatedCustomer = parentCustomer.copy(
            lastInteractionAt = now,
            version = parentCustomer.version + 1L
        )
        updateCustomer(updatedCustomer)

        // 4. Validate and write Outbox record
        val outboxJson = org.json.JSONObject(outboxRecord.payloadJson)
        outboxJson.put("medicationId", medIdToReturn)
        outboxJson.put("globalId", medGlobalId)
        val finalOutbox = outboxRecord.copy(
            entityId = medIdToReturn.toString(),
            clientTransactionId = clientTransactionId,
            branchId = branchId,
            originatingUserUid = userUid,
            payloadJson = outboxJson.toString()
        )
        insertOutboxRecord(finalOutbox)

        return medIdToReturn
    }

    @Transaction
    suspend fun executeClinicalInterventionTransaction(
        intervention: ClinicalIntervention,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long {
        if (branchId.isBlank()) throw IllegalArgumentException("branchId cannot be blank")
        if (userUid.isBlank()) throw IllegalArgumentException("userUid cannot be blank")
        if (clientTransactionId.isBlank()) throw IllegalArgumentException("clientTransactionId cannot be blank")
        if (intervention.customerId <= 0) throw IllegalArgumentException("intervention must reference a valid customerId: ${intervention.customerId}")
        if (intervention.presentation.isBlank()) throw IllegalArgumentException("presentation cannot be blank")
        if (intervention.recommendation.isBlank()) throw IllegalArgumentException("recommendation cannot be blank")

        val parentCustomer = getCustomerById(intervention.customerId)
            ?: throw IllegalArgumentException("Customer ${intervention.customerId} does not exist in local database")
        getCustomerBranchDirect(intervention.customerId, branchId)
            ?: throw IllegalArgumentException("Customer ${intervention.customerId} has no active care relationship with branch $branchId")

        if (outboxRecord.branchId.isBlank() || outboxRecord.branchId != branchId) {
            throw IllegalArgumentException("Outbox branchId (${outboxRecord.branchId}) does not match branchId ($branchId)")
        }
        if (outboxRecord.originatingUserUid.isBlank() || outboxRecord.originatingUserUid != userUid) {
            throw IllegalArgumentException("Outbox originatingUserUid (${outboxRecord.originatingUserUid}) does not match userUid ($userUid)")
        }
        if (outboxRecord.clientTransactionId.isNotBlank() && outboxRecord.clientTransactionId != clientTransactionId) {
            throw IllegalArgumentException("Outbox clientTransactionId (${outboxRecord.clientTransactionId}) does not match clientTransactionId ($clientTransactionId)")
        }
        if (outboxRecord.payloadJson.isBlank()) {
            throw IllegalArgumentException("Outbox payloadJson cannot be blank")
        }
        org.json.JSONObject(outboxRecord.payloadJson)

        val now = System.currentTimeMillis()
        val interventionGlobalId = if (intervention.globalId.isBlank()) java.util.UUID.randomUUID().toString() else intervention.globalId

        // 1. Idempotency Check by clientTransactionId
        val existingByTx = getClinicalInterventionByClientTxId(clientTransactionId)
        if (existingByTx != null) {
            val isIdentical = existingByTx.customerId == intervention.customerId &&
                    existingByTx.presentation == intervention.presentation &&
                    existingByTx.recommendation == intervention.recommendation &&
                    existingByTx.branchId == branchId
            if (isIdentical) {
                return existingByTx.id.toLong()
            } else {
                throw IllegalStateException("Conflicting clinical intervention replay for clientTransactionId: $clientTransactionId")
            }
        }

        // 2. Check by globalId
        val existingByGlobal = getClinicalInterventionByGlobalId(interventionGlobalId)
        val interventionIdToReturn: Long
        if (existingByGlobal != null) {
            if (existingByGlobal.customerId != intervention.customerId) {
                throw IllegalStateException("Cannot change customerId for existing intervention globalId $interventionGlobalId")
            }
            val updated = intervention.copy(
                id = existingByGlobal.id,
                globalId = interventionGlobalId,
                clientTransactionId = clientTransactionId,
                branchId = branchId,
                originatingUserUid = userUid,
                version = existingByGlobal.version + 1L
            )
            updateClinicalIntervention(updated)
            interventionIdToReturn = existingByGlobal.id.toLong()
        } else {
            val toInsert = intervention.copy(
                id = 0,
                globalId = interventionGlobalId,
                clientTransactionId = clientTransactionId,
                branchId = branchId,
                originatingUserUid = userUid,
                dateAdded = if (intervention.dateAdded > 0) intervention.dateAdded else now,
                version = 1L
            )
            interventionIdToReturn = insertClinicalIntervention(toInsert)
        }

        // 3. Update customer last interaction
        val updatedCustomer = parentCustomer.copy(
            lastInteractionAt = now,
            version = parentCustomer.version + 1L
        )
        updateCustomer(updatedCustomer)

        // 4. Validate and write Outbox record
        val outboxJson = org.json.JSONObject(outboxRecord.payloadJson)
        outboxJson.put("interventionId", interventionIdToReturn)
        outboxJson.put("globalId", interventionGlobalId)
        val finalOutbox = outboxRecord.copy(
            entityId = interventionIdToReturn.toString(),
            clientTransactionId = clientTransactionId,
            branchId = branchId,
            originatingUserUid = userUid,
            payloadJson = outboxJson.toString()
        )
        insertOutboxRecord(finalOutbox)

        return interventionIdToReturn
    }

    @Transaction
    suspend fun executeTriageEncounterTransaction(
        encounter: com.example.data.triage.TriageEncounter,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): String {
        if (branchId.isBlank()) throw IllegalArgumentException("branchId cannot be blank")
        if (userUid.isBlank()) throw IllegalArgumentException("userUid cannot be blank")
        if (clientTransactionId.isBlank()) throw IllegalArgumentException("clientTransactionId cannot be blank")
        if (encounter.encounterId.isBlank()) throw IllegalArgumentException("encounterId cannot be blank")
        val patientId = encounter.patientId ?: throw IllegalArgumentException("encounter must reference a valid patientId")
        if (patientId <= 0) throw IllegalArgumentException("patientId must be greater than 0: $patientId")
        if (encounter.protocolId <= 0) throw IllegalArgumentException("protocolId must be greater than 0: ${encounter.protocolId}")
        if (encounter.startedAt <= 0L) throw IllegalArgumentException("startedAt must be greater than 0")

        val parentCustomer = getCustomerById(patientId)
            ?: throw IllegalArgumentException("Customer $patientId does not exist in local database")
        getCustomerBranchDirect(patientId, branchId)
            ?: throw IllegalArgumentException("Customer $patientId has no active care relationship with branch $branchId")

        if (outboxRecord.branchId.isBlank() || outboxRecord.branchId != branchId) {
            throw IllegalArgumentException("Outbox branchId (${outboxRecord.branchId}) does not match branchId ($branchId)")
        }
        if (outboxRecord.originatingUserUid.isBlank() || outboxRecord.originatingUserUid != userUid) {
            throw IllegalArgumentException("Outbox originatingUserUid (${outboxRecord.originatingUserUid}) does not match userUid ($userUid)")
        }
        if (outboxRecord.clientTransactionId.isNotBlank() && outboxRecord.clientTransactionId != clientTransactionId) {
            throw IllegalArgumentException("Outbox clientTransactionId (${outboxRecord.clientTransactionId}) does not match clientTransactionId ($clientTransactionId)")
        }
        if (outboxRecord.payloadJson.isBlank()) {
            throw IllegalArgumentException("Outbox payloadJson cannot be blank")
        }
        org.json.JSONObject(outboxRecord.payloadJson)

        val now = System.currentTimeMillis()

        // 1. Idempotency Check by clientTransactionId
        val existingByTx = getTriageEncounterByClientTxId(clientTransactionId)
        if (existingByTx != null) {
            val isIdentical = existingByTx.patientId == encounter.patientId &&
                    existingByTx.protocolId == encounter.protocolId &&
                    existingByTx.branchId == branchId
            if (isIdentical) {
                return existingByTx.encounterId
            } else {
                throw IllegalStateException("Conflicting triage encounter replay for clientTransactionId: $clientTransactionId")
            }
        }

        // 2. Check by encounterId
        val existingById = getTriageEncounterById(encounter.encounterId)
        val encounterIdToReturn: String
        if (existingById != null) {
            if (existingById.patientId != encounter.patientId) {
                throw IllegalStateException("Cannot change patientId for existing encounter ${encounter.encounterId}")
            }
            val updated = encounter.copy(
                encounterId = existingById.encounterId,
                clientTransactionId = clientTransactionId,
                branchId = branchId,
                pharmacistUid = userUid
            )
            updateTriageEncounter(updated)
            encounterIdToReturn = existingById.encounterId
        } else {
            val toInsert = encounter.copy(
                clientTransactionId = clientTransactionId,
                branchId = branchId,
                pharmacistUid = userUid,
                dateAdded = if (encounter.dateAdded > 0) encounter.dateAdded else now,
                syncStatus = "LOCAL_QUEUED"
            )
            insertTriageEncounter(toInsert)
            encounterIdToReturn = toInsert.encounterId
        }

        // 3. Update customer last interaction
        val updatedCustomer = parentCustomer.copy(
            lastInteractionAt = now,
            version = parentCustomer.version + 1L
        )
        updateCustomer(updatedCustomer)

        // 4. Validate and write Outbox record
        val outboxJson = org.json.JSONObject(outboxRecord.payloadJson)
        outboxJson.put("encounterId", encounterIdToReturn)
        val finalOutbox = outboxRecord.copy(
            entityId = encounterIdToReturn,
            clientTransactionId = clientTransactionId,
            branchId = branchId,
            originatingUserUid = userUid,
            payloadJson = outboxJson.toString()
        )
        insertOutboxRecord(finalOutbox)

        return encounterIdToReturn
    }

    @Transaction
    suspend fun executeCustomerAlertTransaction(
        alert: CustomerAlert,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long {
        if (branchId.isBlank()) throw IllegalArgumentException("branchId cannot be blank")
        if (userUid.isBlank()) throw IllegalArgumentException("userUid cannot be blank")
        if (clientTransactionId.isBlank()) throw IllegalArgumentException("clientTransactionId cannot be blank")
        if (alert.customerName.isBlank()) throw IllegalArgumentException("customerName cannot be blank")
        if (alert.phoneNumber.isBlank()) throw IllegalArgumentException("phoneNumber cannot be blank")
        if (alert.alertType.isBlank()) throw IllegalArgumentException("alertType cannot be blank")

        if (outboxRecord.branchId.isBlank() || outboxRecord.branchId != branchId) {
            throw IllegalArgumentException("Outbox branchId (${outboxRecord.branchId}) does not match branchId ($branchId)")
        }
        if (outboxRecord.originatingUserUid.isBlank() || outboxRecord.originatingUserUid != userUid) {
            throw IllegalArgumentException("Outbox originatingUserUid (${outboxRecord.originatingUserUid}) does not match userUid ($userUid)")
        }
        if (outboxRecord.clientTransactionId.isNotBlank() && outboxRecord.clientTransactionId != clientTransactionId) {
            throw IllegalArgumentException("Outbox clientTransactionId (${outboxRecord.clientTransactionId}) does not match clientTransactionId ($clientTransactionId)")
        }
        if (outboxRecord.payloadJson.isBlank()) {
            throw IllegalArgumentException("Outbox payloadJson cannot be blank")
        }
        org.json.JSONObject(outboxRecord.payloadJson)

        val now = System.currentTimeMillis()
        val alertGlobalId = if (alert.globalId.isBlank()) java.util.UUID.randomUUID().toString() else alert.globalId

        // 1. Idempotency Check by clientTransactionId
        val existingByTx = getCustomerAlertByClientTxId(clientTransactionId)
        if (existingByTx != null) {
            val isIdentical = existingByTx.customerName == alert.customerName &&
                    existingByTx.phoneNumber == alert.phoneNumber &&
                    existingByTx.alertType == alert.alertType &&
                    existingByTx.branchId == branchId
            if (isIdentical) {
                return existingByTx.id.toLong()
            } else {
                throw IllegalStateException("Conflicting customer alert replay for clientTransactionId: $clientTransactionId")
            }
        }

        // 2. Check by globalId
        val existingByGlobal = getCustomerAlertByGlobalId(alertGlobalId)
        val alertIdToReturn: Long
        if (existingByGlobal != null) {
            val updated = alert.copy(
                id = existingByGlobal.id,
                globalId = alertGlobalId,
                clientTransactionId = clientTransactionId,
                branchId = branchId,
                originatingUserUid = userUid,
                version = existingByGlobal.version + 1L
            )
            updateCustomerAlert(updated)
            alertIdToReturn = existingByGlobal.id.toLong()
        } else {
            val toInsert = alert.copy(
                id = 0,
                globalId = alertGlobalId,
                clientTransactionId = clientTransactionId,
                branchId = branchId,
                originatingUserUid = userUid,
                timestamp = if (alert.timestamp > 0) alert.timestamp else now,
                version = 1L
            )
            insertCustomerAlert(toInsert)
            val inserted = getCustomerAlertByGlobalId(alertGlobalId)
            alertIdToReturn = (inserted?.id ?: 0).toLong()
        }

        // 3. Validate and write Outbox record
        val outboxJson = org.json.JSONObject(outboxRecord.payloadJson)
        outboxJson.put("alertId", alertIdToReturn)
        outboxJson.put("globalId", alertGlobalId)
        val finalOutbox = outboxRecord.copy(
            entityId = alertIdToReturn.toString(),
            clientTransactionId = clientTransactionId,
            branchId = branchId,
            originatingUserUid = userUid,
            payloadJson = outboxJson.toString()
        )
        insertOutboxRecord(finalOutbox)

        return alertIdToReturn
    }

    @Transaction
    suspend fun executeCustomerDeleteTransaction(
        customerId: Int,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ) {
        if (customerId <= 0) throw IllegalArgumentException("customerId must be positive: $customerId")
        if (branchId.isBlank()) throw IllegalArgumentException("branchId cannot be blank")
        if (userUid.isBlank()) throw IllegalArgumentException("userUid cannot be blank")
        if (clientTransactionId.isBlank()) throw IllegalArgumentException("clientTransactionId cannot be blank")

        val customer = getCustomerById(customerId)
            ?: throw IllegalArgumentException("Customer $customerId does not exist in local database")
        getCustomerBranchDirect(customerId, branchId)
            ?: throw IllegalArgumentException("Customer $customerId has no active care relationship with branch $branchId")

        if (outboxRecord.branchId.isBlank() || outboxRecord.branchId != branchId) {
            throw IllegalArgumentException("Outbox branchId (${outboxRecord.branchId}) does not match branchId ($branchId)")
        }
        if (outboxRecord.originatingUserUid.isBlank() || outboxRecord.originatingUserUid != userUid) {
            throw IllegalArgumentException("Outbox originatingUserUid (${outboxRecord.originatingUserUid}) does not match userUid ($userUid)")
        }
        if (outboxRecord.payloadJson.isBlank()) {
            throw IllegalArgumentException("Outbox payloadJson cannot be blank")
        }
        org.json.JSONObject(outboxRecord.payloadJson)

        // Remove branch access
        deleteCustomerBranchDirect(customerId, branchId)

        // Check if other branch links exist for this customer
        val remainingBranchesCount = getCustomerBranchesCountForCustomer(customerId)
        if (remainingBranchesCount == 0) {
            deleteMedicationsForCustomer(customerId)
            deleteInterventionsForCustomer(customerId)
            deleteCustomerInternal(customer)
        }

        insertOutboxRecord(outboxRecord)
    }

    @Transaction
    suspend fun executeRemoteCustomerIngestionTransaction(
        incomingCustomer: Customer,
        syncTime: Long = System.currentTimeMillis()
    ): Boolean {
        if (incomingCustomer.globalId.isBlank()) throw IllegalArgumentException("Remote customer globalId cannot be blank")
        if (incomingCustomer.branchId.isBlank()) throw IllegalArgumentException("Remote customer branchId cannot be blank")
        if (incomingCustomer.name.isBlank()) throw IllegalArgumentException("Remote customer name cannot be blank")

        val localCustomer = getCustomerByGlobalId(incomingCustomer.globalId)
        val customerId: Int
        if (localCustomer == null) {
            val toInsert = incomingCustomer.copy(
                id = 0,
                version = if (incomingCustomer.version <= 0L) 1L else incomingCustomer.version,
                updatedAt = if (incomingCustomer.updatedAt <= 0L) syncTime else incomingCustomer.updatedAt
            )
            customerId = insertCustomer(toInsert).toInt()
        } else {
            customerId = localCustomer.id
            if (incomingCustomer.version > localCustomer.version ||
                (incomingCustomer.version == localCustomer.version && incomingCustomer.updatedAt > localCustomer.updatedAt)
            ) {
                val toUpdate = incomingCustomer.copy(id = localCustomer.id)
                updateCustomer(toUpdate)
            }
        }

        val branchLink = getCustomerBranchDirect(customerId, incomingCustomer.branchId)
        if (branchLink == null) {
            val newLink = CustomerBranch(
                customerId = customerId,
                branchId = incomingCustomer.branchId,
                firstSeenAt = syncTime,
                lastInteractionAt = syncTime,
                originatingUserUid = incomingCustomer.originatingUserUid,
                version = 1L
            )
            insertCustomerBranch(newLink)
        }
        return true
    }

    @Transaction
    suspend fun executeRemoteCustomerMedicationIngestionTransaction(
        incomingMedication: CustomerMedication,
        syncTime: Long = System.currentTimeMillis()
    ): Boolean {
        if (incomingMedication.globalId.isBlank()) throw IllegalArgumentException("Remote medication globalId cannot be blank")
        if (incomingMedication.branchId.isBlank()) throw IllegalArgumentException("Remote medication branchId cannot be blank")
        if (incomingMedication.medicationName.isBlank()) throw IllegalArgumentException("Remote medication medicationName cannot be blank")

        val localMed = getCustomerMedicationByGlobalId(incomingMedication.globalId)
        if (localMed == null) {
            val toInsert = incomingMedication.copy(
                id = 0,
                version = if (incomingMedication.version <= 0L) 1L else incomingMedication.version
            )
            insertCustomerMedication(toInsert)
        } else {
            if (incomingMedication.version > localMed.version) {
                val toUpdate = incomingMedication.copy(id = localMed.id)
                updateCustomerMedication(toUpdate)
            } else {
                return false
            }
        }
        return true
    }

    @Transaction
    suspend fun executeRemoteClinicalInterventionIngestionTransaction(
        incomingIntervention: ClinicalIntervention,
        syncTime: Long = System.currentTimeMillis()
    ): Boolean {
        if (incomingIntervention.globalId.isBlank()) throw IllegalArgumentException("Remote intervention globalId cannot be blank")
        if (incomingIntervention.branchId.isBlank()) throw IllegalArgumentException("Remote intervention branchId cannot be blank")

        val localIntervention = getClinicalInterventionByGlobalId(incomingIntervention.globalId)
        if (localIntervention == null) {
            val toInsert = incomingIntervention.copy(
                id = 0,
                version = if (incomingIntervention.version <= 0L) 1L else incomingIntervention.version
            )
            insertClinicalIntervention(toInsert)
        } else {
            if (incomingIntervention.version > localIntervention.version) {
                val toUpdate = incomingIntervention.copy(id = localIntervention.id)
                updateClinicalIntervention(toUpdate)
            } else {
                return false
            }
        }
        return true
    }

    @Transaction
    suspend fun executeRemoteCustomerAlertIngestionTransaction(
        incomingAlert: CustomerAlert,
        syncTime: Long = System.currentTimeMillis()
    ): Boolean {
        if (incomingAlert.globalId.isBlank()) throw IllegalArgumentException("Remote alert globalId cannot be blank")
        if (incomingAlert.branchId.isBlank()) throw IllegalArgumentException("Remote alert branchId cannot be blank")

        val localAlert = getCustomerAlertByGlobalId(incomingAlert.globalId)
        if (localAlert == null) {
            val toInsert = incomingAlert.copy(
                id = 0,
                version = if (incomingAlert.version <= 0L) 1L else incomingAlert.version
            )
            insertCustomerAlert(toInsert)
        } else {
            if (incomingAlert.version > localAlert.version) {
                val toUpdate = incomingAlert.copy(id = localAlert.id)
                updateCustomerAlert(toUpdate)
            } else {
                return false
            }
        }
        return true
    }

    @Transaction
    suspend fun executeAppNotificationUpsertTransaction(
        notification: AppNotification,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long {
        if (branchId.isBlank()) throw IllegalArgumentException("branchId cannot be blank")
        if (userUid.isBlank()) throw IllegalArgumentException("userUid cannot be blank")
        if (clientTransactionId.isBlank()) throw IllegalArgumentException("clientTransactionId cannot be blank")
        if (notification.globalId.isBlank()) throw IllegalArgumentException("globalId cannot be blank")
        if (notification.clientTransactionId.isBlank() || notification.clientTransactionId != clientTransactionId) {
            throw IllegalArgumentException("notification clientTransactionId (${notification.clientTransactionId}) must match clientTransactionId ($clientTransactionId)")
        }
        if (notification.branchId.isBlank() || notification.branchId != branchId) {
            throw IllegalArgumentException("notification branchId (${notification.branchId}) must match branchId ($branchId)")
        }
        if (notification.title.isBlank()) throw IllegalArgumentException("title cannot be blank")
        if (notification.content.isBlank()) throw IllegalArgumentException("content cannot be blank")

        when (notification.recipientScope) {
            "USER" -> {
                if (notification.recipientUid.isNullOrBlank()) {
                    throw IllegalArgumentException("USER-targeted notification must have non-blank recipientUid")
                }
            }
            "ROLE" -> {
                if (notification.recipientRole.isNullOrBlank()) {
                    throw IllegalArgumentException("ROLE-targeted notification must have non-blank recipientRole")
                }
            }
            "BRANCH" -> {
                // Explicit branch-wide notification
            }
            else -> {
                throw IllegalArgumentException("Invalid recipientScope: '${notification.recipientScope}'. Must be USER, ROLE, or BRANCH.")
            }
        }

        if (outboxRecord.branchId.isBlank() || outboxRecord.branchId != branchId) {
            throw IllegalArgumentException("Outbox branchId (${outboxRecord.branchId}) does not match branchId ($branchId)")
        }
        if (outboxRecord.originatingUserUid.isBlank() || outboxRecord.originatingUserUid != userUid) {
            throw IllegalArgumentException("Outbox originatingUserUid (${outboxRecord.originatingUserUid}) does not match userUid ($userUid)")
        }
        if (outboxRecord.clientTransactionId.isNotBlank() && outboxRecord.clientTransactionId != clientTransactionId) {
            throw IllegalArgumentException("Outbox clientTransactionId (${outboxRecord.clientTransactionId}) does not match clientTransactionId ($clientTransactionId)")
        }
        if (outboxRecord.payloadJson.isBlank()) {
            throw IllegalArgumentException("Outbox payloadJson cannot be blank")
        }
        org.json.JSONObject(outboxRecord.payloadJson)

        val now = System.currentTimeMillis()

        // 1. Idempotency Check by clientTransactionId
        val existingByTx = getAppNotificationByClientTransactionId(clientTransactionId)
        if (existingByTx != null) {
            val isTxIdentical = existingByTx.globalId == notification.globalId &&
                    existingByTx.branchId == branchId &&
                    existingByTx.title == notification.title &&
                    existingByTx.content == notification.content &&
                    existingByTx.recipientScope == notification.recipientScope &&
                    (existingByTx.recipientUid ?: "") == (notification.recipientUid ?: "") &&
                    (existingByTx.recipientRole ?: "") == (notification.recipientRole ?: "") &&
                    existingByTx.urgency == notification.urgency &&
                    existingByTx.targetTaskId == notification.targetTaskId
            if (isTxIdentical) {
                return existingByTx.id.toLong()
            } else {
                throw IllegalStateException("Conflicting app notification replay for clientTransactionId: $clientTransactionId")
            }
        }

        // 2. Check by globalId (detect collision / conflicts)
        val existingByGlobal = getAppNotificationByGlobalId(notification.globalId)
        val notifIdToReturn: Long
        if (existingByGlobal != null) {
            val isGlobalIdentical = existingByGlobal.clientTransactionId == clientTransactionId &&
                    existingByGlobal.branchId == branchId &&
                    existingByGlobal.originatingUserUid == userUid &&
                    existingByGlobal.title == notification.title &&
                    existingByGlobal.content == notification.content &&
                    existingByGlobal.recipientScope == notification.recipientScope &&
                    (existingByGlobal.recipientUid ?: "") == (notification.recipientUid ?: "") &&
                    (existingByGlobal.recipientRole ?: "") == (notification.recipientRole ?: "") &&
                    existingByGlobal.urgency == notification.urgency &&
                    existingByGlobal.targetTaskId == notification.targetTaskId
            if (isGlobalIdentical) {
                return existingByGlobal.id.toLong()
            } else {
                throw IllegalStateException("Conflicting app notification payload, branch lineage, or transaction identity for globalId: ${notification.globalId}")
            }
        } else {
            val toInsert = notification.copy(
                id = 0,
                globalId = notification.globalId,
                clientTransactionId = clientTransactionId,
                branchId = branchId,
                originatingUserUid = userUid,
                createdAt = if (notification.createdAt > 0) notification.createdAt else now,
                version = 1L
            )
            notifIdToReturn = insertAppNotification(toInsert)
        }

        // 3. Validate and write Outbox record
        val outboxJson = org.json.JSONObject(outboxRecord.payloadJson)
        outboxJson.put("notificationId", notifIdToReturn)
        outboxJson.put("globalId", notification.globalId)
        outboxJson.put("recipientScope", notification.recipientScope)
        val finalOutbox = outboxRecord.copy(
            entityId = notifIdToReturn.toString(),
            clientTransactionId = clientTransactionId,
            branchId = branchId,
            originatingUserUid = userUid,
            payloadJson = outboxJson.toString()
        )
        insertOutboxRecord(finalOutbox)

        return notifIdToReturn
    }

    @Transaction
    suspend fun executeAppNotificationMarkReadTransaction(
        id: Int,
        branchId: String,
        userUid: String,
        userRole: String = "",
        clientTransactionId: String
    ): Boolean {
        if (clientTransactionId.isBlank()) {
            throw IllegalArgumentException("clientTransactionId cannot be blank for markRead transaction")
        }
        if (branchId.isBlank() || userUid.isBlank() || id <= 0) return false
        val notif = getAppNotificationById(id) ?: return false
        if (notif.branchId != branchId) return false

        val actorUser = getUserByGlobalId(userUid) ?: return false
        val persistedRole = actorUser.role
        val isPersistedAdmin = persistedRole.equals("Admin", ignoreCase = true) ||
            persistedRole.equals("SuperAdmin", ignoreCase = true) ||
            persistedRole.equals("SUPER_ADMIN", ignoreCase = true) ||
            persistedRole.equals("ADMIN", ignoreCase = true)

        val isAuthorized = when (notif.recipientScope) {
            "USER" -> notif.recipientUid == userUid
            "ROLE" -> {
                val isRoleMatch = notif.recipientRole?.equals(persistedRole, ignoreCase = true) == true
                isRoleMatch || isPersistedAdmin
            }
            "BRANCH" -> {
                if (isPersistedAdmin) {
                    true
                } else {
                    val accessRecords = getUserBranchAccessDirect(actorUser.id)
                    accessRecords.any { it.branchId == notif.branchId }
                }
            }
            else -> false
        }
        if (!isAuthorized) return false

        // Idempotency check via clientTransactionId on existing outbox / transaction record
        val existingOutbox = getOutboxRecordByClientTxId(clientTransactionId)
        if (existingOutbox != null) {
            if (existingOutbox.entityType == "APP_NOTIFICATION" &&
                existingOutbox.entityId == notif.id.toString() &&
                existingOutbox.branchId == branchId &&
                existingOutbox.originatingUserUid == userUid
            ) {
                val payload = org.json.JSONObject(existingOutbox.payloadJson)
                if (payload.optString("action") == "MARK_READ" &&
                    payload.optInt("id") == notif.id &&
                    payload.optString("globalId") == notif.globalId
                ) {
                    return true
                }
            }
            throw IllegalStateException("Conflicting transaction replay for clientTransactionId: $clientTransactionId")
        }

        val newVersion = notif.version + 1L
        val updated = notif.copy(
            isRead = true,
            version = newVersion
        )
        updateAppNotification(updated)

        val payload = org.json.JSONObject().apply {
            put("id", notif.id)
            put("globalId", notif.globalId)
            put("branchId", notif.branchId)
            put("isRead", true)
            put("isAcknowledged", updated.isAcknowledged)
            put("version", newVersion)
            put("action", "MARK_READ")
            put("actorUid", userUid)
        }.toString()
        val outbox = com.example.data.sync.SyncOutboxRecord(
            branchId = branchId,
            entityType = "APP_NOTIFICATION",
            entityId = notif.id.toString(),
            operationType = "UPDATE",
            payloadJson = payload,
            originatingUserUid = userUid,
            clientTransactionId = clientTransactionId
        )
        insertOutboxRecord(outbox)
        return true
    }

    @Transaction
    suspend fun executeAppNotificationMarkAcknowledgedTransaction(
        id: Int,
        branchId: String,
        userUid: String,
        userRole: String = "",
        clientTransactionId: String
    ): Boolean {
        if (clientTransactionId.isBlank()) {
            throw IllegalArgumentException("clientTransactionId cannot be blank for markAcknowledged transaction")
        }
        if (branchId.isBlank() || userUid.isBlank() || id <= 0) return false
        val notif = getAppNotificationById(id) ?: return false
        if (notif.branchId != branchId) return false

        val actorUser = getUserByGlobalId(userUid) ?: return false
        val persistedRole = actorUser.role
        val isPersistedAdmin = persistedRole.equals("Admin", ignoreCase = true) ||
            persistedRole.equals("SuperAdmin", ignoreCase = true) ||
            persistedRole.equals("SUPER_ADMIN", ignoreCase = true) ||
            persistedRole.equals("ADMIN", ignoreCase = true)

        val isAuthorized = when (notif.recipientScope) {
            "USER" -> notif.recipientUid == userUid
            "ROLE" -> {
                val isRoleMatch = notif.recipientRole?.equals(persistedRole, ignoreCase = true) == true
                isRoleMatch || isPersistedAdmin
            }
            "BRANCH" -> {
                if (isPersistedAdmin) {
                    true
                } else {
                    val accessRecords = getUserBranchAccessDirect(actorUser.id)
                    accessRecords.any { it.branchId == notif.branchId }
                }
            }
            else -> false
        }
        if (!isAuthorized) return false

        // Idempotency check via clientTransactionId on existing outbox / transaction record
        val existingOutbox = getOutboxRecordByClientTxId(clientTransactionId)
        if (existingOutbox != null) {
            if (existingOutbox.entityType == "APP_NOTIFICATION" &&
                existingOutbox.entityId == notif.id.toString() &&
                existingOutbox.branchId == branchId &&
                existingOutbox.originatingUserUid == userUid
            ) {
                val payload = org.json.JSONObject(existingOutbox.payloadJson)
                if (payload.optString("action") == "MARK_ACKNOWLEDGED" &&
                    payload.optInt("id") == notif.id &&
                    payload.optString("globalId") == notif.globalId
                ) {
                    return true
                }
            }
            throw IllegalStateException("Conflicting transaction replay for clientTransactionId: $clientTransactionId")
        }

        val newVersion = notif.version + 1L
        val updated = notif.copy(
            isAcknowledged = true,
            isRead = true,
            version = newVersion
        )
        updateAppNotification(updated)

        val payload = org.json.JSONObject().apply {
            put("id", notif.id)
            put("globalId", notif.globalId)
            put("branchId", notif.branchId)
            put("isRead", true)
            put("isAcknowledged", true)
            put("version", newVersion)
            put("action", "MARK_ACKNOWLEDGED")
            put("actorUid", userUid)
        }.toString()
        val outbox = com.example.data.sync.SyncOutboxRecord(
            branchId = branchId,
            entityType = "APP_NOTIFICATION",
            entityId = notif.id.toString(),
            operationType = "UPDATE",
            payloadJson = payload,
            originatingUserUid = userUid,
            clientTransactionId = clientTransactionId
        )
        insertOutboxRecord(outbox)
        return true
    }

    @Transaction
    suspend fun executeRemoteAppNotificationIngestionTransaction(
        incomingNotification: AppNotification,
        syncTime: Long = System.currentTimeMillis()
    ): Boolean {
        if (incomingNotification.globalId.isBlank()) throw IllegalArgumentException("Remote notification globalId cannot be blank")
        if (incomingNotification.branchId.isBlank()) throw IllegalArgumentException("Remote notification branchId cannot be blank")

        val localNotif = getAppNotificationByGlobalId(incomingNotification.globalId)
        if (localNotif == null) {
            val toInsert = incomingNotification.copy(
                id = 0,
                version = if (incomingNotification.version <= 0L) 1L else incomingNotification.version
            )
            insertAppNotification(toInsert)
        } else {
            if (incomingNotification.version > localNotif.version) {
                val toUpdate = incomingNotification.copy(id = localNotif.id)
                updateAppNotification(toUpdate)
            } else {
                return false
            }
        }
        return true
    }

    // =========================================================================
    // Phase 27.19 Messaging Transport Authoritative Transactions
    // =========================================================================

    @Transaction
    suspend fun executeOutboundMessageInitiateTransaction(
        messageLog: OutboundSmsLog,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long {
        if (messageLog.globalId.isBlank()) throw IllegalArgumentException("Outbound message globalId cannot be blank")
        if (clientTransactionId.isBlank()) throw IllegalArgumentException("Outbound message clientTransactionId cannot be blank")
        if (branchId.isBlank()) throw IllegalArgumentException("Outbound message branchId cannot be blank")
        if (userUid.isBlank()) throw IllegalArgumentException("Outbound message originatingUserUid cannot be blank")
        if (messageLog.recipientPhone.isBlank()) throw IllegalArgumentException("Outbound message recipientPhone cannot be blank")

        if (messageLog.branchId != branchId) {
            throw IllegalArgumentException("Outbound message branchId (${messageLog.branchId}) does not match transaction branchId ($branchId)")
        }
        if (messageLog.originatingUserUid != userUid) {
            throw IllegalArgumentException("Outbound message originatingUserUid (${messageLog.originatingUserUid}) does not match transaction userUid ($userUid)")
        }
        if (messageLog.clientTransactionId != clientTransactionId) {
            throw IllegalArgumentException("Outbound message clientTransactionId (${messageLog.clientTransactionId}) does not match transaction clientTransactionId ($clientTransactionId)")
        }

        // Actor Authorization Check
        if (!isMessagingActorAuthorizedForBranch(userUid, branchId)) {
            throw SecurityException("Actor $userUid is not authorized for branch $branchId")
        }

        // Check for existing by clientTransactionId
        val existingLog = getSmsLogByClientTransactionId(clientTransactionId)
        if (existingLog != null) {
            if (existingLog.globalId == messageLog.globalId &&
                existingLog.branchId == branchId &&
                existingLog.originatingUserUid == userUid &&
                existingLog.recipientPhone == messageLog.recipientPhone &&
                existingLog.messageContent == messageLog.messageContent &&
                existingLog.channel == messageLog.channel &&
                existingLog.templateContentSid == messageLog.templateContentSid &&
                existingLog.templateVariablesJson == messageLog.templateVariablesJson
            ) {
                return existingLog.id.toLong()
            }
            throw IllegalStateException("Conflicting transaction replay for clientTransactionId: $clientTransactionId")
        }

        val existingGlobal = getSmsLogByGlobalId(messageLog.globalId)
        if (existingGlobal != null) {
            if (existingGlobal.clientTransactionId == clientTransactionId) {
                return existingGlobal.id.toLong()
            }
            throw IllegalStateException("Conflicting record exists for globalId: ${messageLog.globalId}")
        }

        val insertedId = insertSmsLog(
            messageLog.copy(
                id = 0,
                branchId = branchId,
                originatingUserUid = userUid,
                clientTransactionId = clientTransactionId,
                version = if (messageLog.version <= 0L) 1L else messageLog.version
            )
        )

        insertOutboxRecord(
            outboxRecord.copy(
                branchId = branchId,
                entityType = "OUTBOUND_MESSAGE",
                entityId = messageLog.globalId,
                originatingUserUid = userUid,
                clientTransactionId = clientTransactionId
            )
        )

        return insertedId
    }

    @Transaction
    suspend fun executeOutboundMessageStatusUpdateTransaction(
        id: Int,
        newStatus: String,
        providerMessageId: String?,
        errorMessage: String?,
        isRetryAttempt: Boolean,
        clientTransactionId: String,
        branchId: String,
        userUid: String
    ): Boolean {
        if (clientTransactionId.isBlank()) throw IllegalArgumentException("clientTransactionId cannot be blank")
        if (branchId.isBlank()) throw IllegalArgumentException("branchId cannot be blank")
        if (userUid.isBlank()) throw IllegalArgumentException("userUid cannot be blank")

        // Actor Authorization Check
        if (!isMessagingActorAuthorizedForBranch(userUid, branchId)) {
            throw SecurityException("Actor $userUid is not authorized for branch $branchId")
        }

        val currentLog = getSmsLogById(id) ?: return false
        if (currentLog.branchId != branchId) {
            throw IllegalArgumentException("Branch mismatch: record branchId (${currentLog.branchId}) vs actor branchId ($branchId)")
        }

        // Monotonic terminal state check
        val currentStatus = currentLog.deliveryStatus.uppercase()
        if (currentStatus == "DELIVERED" || currentStatus == "FAILED") {
            // Cannot transition out of terminal state
            val incomingStatusUpper = newStatus.uppercase()
            if (incomingStatusUpper != currentStatus) {
                return true // Safe no-op, preserve terminal state
            }
        }

        // Idempotency check for status updates
        val existingOutbox = getOutboxRecordByClientTxId(clientTransactionId)
        if (existingOutbox != null) {
            if (existingOutbox.entityType == "OUTBOUND_MESSAGE" &&
                (existingOutbox.entityId == currentLog.globalId || existingOutbox.entityId == id.toString()) &&
                existingOutbox.branchId == branchId &&
                existingOutbox.originatingUserUid == userUid
            ) {
                val payload = org.json.JSONObject(existingOutbox.payloadJson)
                val recordedStatus = if (payload.has("deliveryStatus")) payload.optString("deliveryStatus") else payload.optString("newStatus")
                if (payload.optString("action") == "STATUS_UPDATE" &&
                    recordedStatus.uppercase() == newStatus.uppercase()
                ) {
                    return true
                }
            }
            throw IllegalStateException("Conflicting transaction replay for clientTransactionId: $clientTransactionId")
        }

        val newVersion = currentLog.version + 1L
        val updatedRetryCount = if (isRetryAttempt) currentLog.retryCount + 1 else currentLog.retryCount
        val updatedLastAttemptAt = if (isRetryAttempt || newStatus.uppercase() == "SENT") System.currentTimeMillis() else currentLog.lastAttemptAt
        val updatedSid = if (!providerMessageId.isNullOrBlank()) providerMessageId else currentLog.twilioSid

        val updatedLog = currentLog.copy(
            deliveryStatus = newStatus,
            twilioSid = updatedSid,
            errorMessage = errorMessage ?: currentLog.errorMessage,
            retryCount = updatedRetryCount,
            lastAttemptAt = updatedLastAttemptAt,
            version = newVersion
        )
        updateSmsLog(updatedLog)

        val payload = org.json.JSONObject().apply {
            put("id", currentLog.id)
            put("globalId", currentLog.globalId)
            put("branchId", currentLog.branchId)
            put("deliveryStatus", newStatus)
            put("providerMessageId", updatedSid)
            put("errorMessage", errorMessage)
            put("retryCount", updatedRetryCount)
            put("version", newVersion)
            put("action", "STATUS_UPDATE")
            put("actorUid", userUid)
        }.toString()

        val outbox = com.example.data.sync.SyncOutboxRecord(
            branchId = branchId,
            entityType = "OUTBOUND_MESSAGE",
            entityId = currentLog.globalId,
            operationType = "UPDATE",
            payloadJson = payload,
            originatingUserUid = userUid,
            clientTransactionId = clientTransactionId
        )
        insertOutboxRecord(outbox)
        return true
    }

    suspend fun isMessagingActorAuthorizedForBranch(userUid: String, branchId: String): Boolean {
        val recognizedSystemActors = setOf(
            "SYSTEM_MESSAGING_TRANSPORT",
            "SYSTEM_TRANSPORT",
            "SYSTEM_SYNC_ENGINE",
            "SYSTEM_MIGRATION",
            "SYSTEM_NOTIFICATION_SHADE"
        )
        if (userUid in recognizedSystemActors) {
            return true
        }
        val actor = getUserByGlobalId(userUid) ?: return false
        val role = actor.role
        if (role.equals("Admin", ignoreCase = true) ||
            role.equals("SuperAdmin", ignoreCase = true) ||
            role.equals("SUPER_ADMIN", ignoreCase = true) ||
            role.equals("ADMIN", ignoreCase = true)
        ) {
            return true
        }
        val accessRecords = getUserBranchAccessDirect(actor.id)
        return accessRecords.any { it.branchId == branchId }
    }
    // =========================================================================
    // Rescue custody
    // =========================================================================

    @Query("SELECT * FROM rescue_custody WHERE recipientBranchId = :branchId ORDER BY receivedAt DESC")
    fun observeRescueCustody(branchId: String): Flow<List<RescueCustody>>

    @Query("SELECT * FROM rescue_custody WHERE recipientBranchId = :branchId AND status = 'IN_CUSTODY' ORDER BY receivedAt DESC")
    fun observeActiveRescueCustody(branchId: String): Flow<List<RescueCustody>>

    @Query("SELECT * FROM rescue_custody WHERE recipientBranchId = :branchId ORDER BY receivedAt DESC")
    suspend fun getRescueCustodyForBranchDirect(branchId: String): List<RescueCustody>

    @Query("SELECT * FROM rescue_custody WHERE id = :id LIMIT 1")
    suspend fun getRescueCustodyById(id: Int): RescueCustody?

    @Query("SELECT * FROM rescue_custody WHERE globalId = :globalId LIMIT 1")
    suspend fun getRescueCustodyByGlobalId(globalId: String): RescueCustody?

    @Query("SELECT * FROM rescue_custody WHERE firestoreListingId = :listingId LIMIT 1")
    suspend fun getRescueCustodyByListingId(listingId: String): RescueCustody?

    @Query("SELECT * FROM rescue_custody WHERE inventoryBatchGlobalId = :batchGlobalId LIMIT 1")
    suspend fun getRescueCustodyByBatchGlobalId(batchGlobalId: String): RescueCustody?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertRescueCustody(custody: RescueCustody): Long

    @Update
    suspend fun updateRescueCustody(custody: RescueCustody)

    @Delete
    suspend fun deleteRescueCustody(custody: RescueCustody)

    @Transaction
    suspend fun executeRescueHandoffTransaction(
        listing: RescueListing, sourceItem: InventoryItem, sourceBatch: InventoryBatch,
        recipientItem: InventoryItem, recipientBatch: InventoryBatch, custody: RescueCustody,
        sourceLedger: InventoryLedgerEntry, recipientLedger: InventoryLedgerEntry,
        sourceOutbox: com.example.data.sync.SyncOutboxRecord? = null,
        recipientOutbox: com.example.data.sync.SyncOutboxRecord? = null,
        handoffConfirmationOutbox: com.example.data.sync.SyncOutboxRecord? = null,
        sourceBatchOutbox: com.example.data.sync.SyncOutboxRecord? = null,
        recipientBatchOutbox: com.example.data.sync.SyncOutboxRecord? = null
    ): RescueCustody {
        val now = System.currentTimeMillis()
        val qty = listing.quantity
        if (qty <= 0) throw IllegalArgumentException("Rescue handoff quantity must be positive")
        if (RescueLifecycleRules.fromPersistedStatus(listing.status) != RescueLifecycle.ACCEPTED) {
            throw IllegalStateException("Rescue handoff requires an accepted listing")
        }
        if (listing.firestoreId.isBlank() || listing.ownerUid.isBlank() || listing.branchId.isBlank()) throw IllegalArgumentException("Rescue listing lineage missing")
        if (listing.claimantUid.isBlank() || listing.claimantBranchId.isBlank()) throw IllegalArgumentException("Rescue claimant lineage missing")
        if (sourceBatch.id <= 0 || sourceBatch.globalId.isBlank()) throw IllegalArgumentException("Source batch identity is missing")
        if (sourceBatch.inventoryItemId != sourceItem.id || sourceBatch.branchId != listing.branchId) throw IllegalArgumentException("Source batch lineage does not match listing")
        if (sourceBatch.globalId != listing.inventoryBatchGlobalId || sourceBatch.id != listing.inventoryBatchId || sourceItem.id != listing.inventoryItemId || sourceBatch.batchNumber != listing.batchNumber) throw IllegalArgumentException("Listing is not bound to the supplied physical batch")
        if (sourceBatch.stockQuantity < qty) throw IllegalArgumentException("Insufficient source batch stock")
        if (sourceBatch.expiryDate <= now) throw IllegalArgumentException("Cannot hand off an expired Rescue batch")
        if (recipientItem.branchId.isBlank() || recipientItem.branchId != listing.claimantBranchId) throw IllegalArgumentException("Recipient branch mismatch")
        if (recipientBatch.id != 0 || recipientBatch.inventoryItemId != recipientItem.id) throw IllegalArgumentException("Recipient batch identity mismatch")
        if (recipientBatch.branchId != recipientItem.branchId || recipientBatch.globalId != sourceBatch.globalId || recipientBatch.batchNumber != sourceBatch.batchNumber || recipientBatch.expiryDate != sourceBatch.expiryDate) throw IllegalArgumentException("Recipient batch does not preserve physical lineage")
        if (custody.firestoreListingId != listing.firestoreId || custody.sourceBranchId != listing.branchId || custody.recipientBranchId != listing.claimantBranchId || custody.inventoryBatchGlobalId != sourceBatch.globalId || custody.quantityReceived != qty || custody.quantityRemaining != qty) throw IllegalArgumentException("Custody lineage mismatch")
        if (listing.sellingPrice <= 0.0 || listing.commissionPercentage !in 0.0..100.0) throw IllegalArgumentException("Invalid Rescue settlement terms")
        if (custody.rescueSaleUnitPrice != listing.sellingPrice || custody.rescueCommissionPercentage != listing.commissionPercentage) throw IllegalArgumentException("Custody settlement terms do not match Rescue listing")
        val rescueReferencePrefix = "RESCUE_HANDOFF:" + listing.firestoreId + ":"
        if (sourceLedger.referenceId != rescueReferencePrefix + "SOURCE" || recipientLedger.referenceId != rescueReferencePrefix + "DESTINATION") throw IllegalArgumentException("Rescue ledger reference mismatch")
        // The authoritative RESCUE_HANDOFF_CONFIRM owns the cloud-side inventory mutation.
        // Generic inventory projections are optional and must remain gated from the sync
        // worker; the coordinator intentionally passes null for them so a stale generic
        // UPSERT cannot race the atomic Rescue handoff.
        require(handoffConfirmationOutbox != null) {
            "Rescue handoff requires an authoritative confirmation outbox"
        }
        handoffConfirmationOutbox.let { confirmation ->
            require(confirmation.clientTransactionId == custody.clientTransactionId) {
                "Rescue handoff confirmation transaction mismatch"
            }
            require(confirmation.branchId == listing.claimantBranchId) {
                "Rescue handoff confirmation branch mismatch"
            }
            require(confirmation.entityId == listing.firestoreId) {
                "Rescue handoff confirmation listing mismatch"
            }
            require(confirmation.operationType == "RESCUE_HANDOFF_CONFIRM") {
                "Rescue handoff confirmation operation mismatch"
            }
            require(confirmation.originatingUserUid == listing.claimantUid) {
                "Rescue handoff confirmation actor mismatch"
            }
            val confirmationPayload = org.json.JSONObject(confirmation.payloadJson)
            require(confirmationPayload.optString("listingId") == listing.firestoreId) {
                "Rescue handoff confirmation payload listing mismatch"
            }
            require(confirmationPayload.optString("transferId") == custody.clientTransactionId) {
                "Rescue handoff confirmation payload transfer mismatch"
            }
            require(confirmationPayload.optString("claimantUid") == listing.claimantUid) {
                "Rescue handoff confirmation payload actor mismatch"
            }
            require(confirmationPayload.optString("claimantBranchId") == listing.claimantBranchId) {
                "Rescue handoff confirmation payload branch mismatch"
            }
            require(confirmationPayload.optString("sourceBranchId") == listing.branchId) {
                "Rescue handoff confirmation payload source branch mismatch"
            }
            require(confirmationPayload.optString("sourceBatchGlobalId") == sourceBatch.globalId) {
                "Rescue handoff confirmation payload batch mismatch"
            }
            require(confirmationPayload.optInt("sourceInventoryItemId") == sourceItem.id) {
                "Rescue handoff confirmation payload source item mismatch"
            }
            require(confirmationPayload.optInt("destinationInventoryItemId") == recipientItem.id) {
                "Rescue handoff confirmation payload destination item mismatch"
            }
            require(confirmationPayload.optInt("quantity") == qty) {
                "Rescue handoff confirmation payload quantity mismatch"
            }
        }

        sourceOutbox?.let {
            require(it.branchId == listing.branchId && it.payloadJson.isNotBlank()) {
                "Rescue source outbox lineage mismatch"
            }
            org.json.JSONObject(it.payloadJson)
        }
        recipientOutbox?.let {
            require(it.branchId == listing.claimantBranchId && it.payloadJson.isNotBlank()) {
                "Rescue recipient outbox lineage mismatch"
            }
            org.json.JSONObject(it.payloadJson)
        }
        sourceBatchOutbox?.let { org.json.JSONObject(it.payloadJson) }
        recipientBatchOutbox?.let { org.json.JSONObject(it.payloadJson) }

        val existingCustody = getRescueCustodyByListingId(listing.firestoreId)
        if (existingCustody != null) return existingCustody
        val existingSourceItem = getInventoryItemById(sourceItem.id) ?: throw IllegalArgumentException("Source inventory item does not exist")
        val existingSourceBatch = getBatchByIdAndBranchDirect(sourceBatch.id, listing.branchId) ?: throw IllegalArgumentException("Source inventory batch does not exist")
        if (existingSourceItem.branchId != listing.branchId || existingSourceBatch.branchId != listing.branchId || existingSourceBatch.globalId != sourceBatch.globalId || existingSourceBatch.stockQuantity < qty) throw IllegalStateException("Source inventory changed before Rescue handoff")
        if (getLedgerEntryByReferenceId(sourceLedger.referenceId) != null) {
            throw IllegalStateException("Rescue source handoff ledger exists without custody record")
        }
        if (getLedgerEntryByReferenceId(recipientLedger.referenceId) != null) {
            throw IllegalStateException("Rescue destination handoff ledger exists without custody record")
        }

        val remainingSource = existingSourceBatch.stockQuantity - qty
        updateInventoryBatch(existingSourceBatch.copy(stockQuantity = remainingSource, status = if (remainingSource == 0) BatchStatus.DEPLETED else existingSourceBatch.status, version = existingSourceBatch.version + 1L, updatedAt = now))
        val sourceTotal = getBatchesForItemAndBranchDirect(sourceItem.id, listing.branchId)
            .filter { it.status == BatchStatus.ACTIVE && (it.expiryDate <= 0L || it.expiryDate > now) }
            .sumOf { it.stockQuantity }
        updateInventoryItem(existingSourceItem.copy(stockQuantity = sourceTotal, lastUpdated = now))

        // InventoryItem IDs are local Room identifiers and may collide across branches.
        // Resolve the destination by stable global identity, never by the source/local ID.
        val recipientExisting = getInventoryItemByGlobalIdAndBranch(recipientItem.globalId, recipientItem.branchId)
        if (recipientExisting == null) {
            insertInventoryItem(recipientItem.copy(id = 0))
        } else if (recipientExisting.id != recipientItem.id) {
            throw IllegalStateException("Recipient product identity resolved to a different local inventory ID")
        }
        val effectiveRecipientItem = getInventoryItemByGlobalIdAndBranch(recipientItem.globalId, recipientItem.branchId)
            ?: throw IllegalStateException("Recipient inventory item could not be persisted")
        val existingRecipientBatch = getBatchByBranchAndGlobalId(effectiveRecipientItem.branchId, sourceBatch.globalId)
        if (existingRecipientBatch != null) {
            throw IllegalStateException("Recipient Rescue batch lineage already exists")
        }
        val newBatchId = insertInventoryBatch(
            recipientBatch.copy(
                id = 0,
                inventoryItemId = effectiveRecipientItem.id,
                stockQuantity = qty,
                status = BatchStatus.ACTIVE,
                version = 1L,
                updatedAt = now
            )
        ).toInt()
        val recipientTotal = getBatchesForItemAndBranchDirect(effectiveRecipientItem.id, effectiveRecipientItem.branchId)
            .filter { it.status == BatchStatus.ACTIVE && (it.expiryDate <= 0L || it.expiryDate > now) }
            .sumOf { it.stockQuantity }
        updateInventoryItem(effectiveRecipientItem.copy(stockQuantity = recipientTotal, lastUpdated = now))

        // The outbox is part of the same Room transaction as the physical mutation.
        // Never persist a pre-transaction aggregate snapshot: another local mutation
        // may have changed either branch after the coordinator read its inputs.
        val authoritativeSourcePayload = sourceOutbox?.let {
            org.json.JSONObject(it.payloadJson).apply {
                put("stockQuantity", sourceTotal)
                put("lastUpdated", now)
                put("branchId", listing.branchId)
            }.toString()
        }
        val authoritativeRecipientPayload = recipientOutbox?.let {
            org.json.JSONObject(it.payloadJson).apply {
                put("id", effectiveRecipientItem.id)
                put("stockQuantity", recipientTotal)
                put("lastUpdated", now)
                put("branchId", effectiveRecipientItem.branchId)
                put("globalId", effectiveRecipientItem.globalId)
            }.toString()
        }

        val authoritativeSourceBatchPayload = sourceBatchOutbox?.let {
            org.json.JSONObject(it.payloadJson).apply {
                put("stockQuantity", remainingSource)
                put("status", if (remainingSource == 0) BatchStatus.DEPLETED else existingSourceBatch.status)
                put("version", existingSourceBatch.version + 1L)
                put("updatedAt", now)
                put("branchId", listing.branchId)
                put("globalId", existingSourceBatch.globalId)
            }.toString()
        }
        val authoritativeRecipientBatchPayload = recipientBatchOutbox?.let {
            org.json.JSONObject(it.payloadJson).apply {
                put("inventoryItemId", effectiveRecipientItem.id)
                put("stockQuantity", qty)
                put("version", 1L)
                put("updatedAt", now)
                put("branchId", effectiveRecipientItem.branchId)
                put("globalId", sourceBatch.globalId)
            }.toString()
        }

        val insertedSourceLedger = insertInventoryLedgerEntry(
            sourceLedger.copy(
                inventoryItemId = sourceItem.id,
                batchNumber = sourceBatch.batchNumber,
                branchId = listing.branchId,
                quantity = qty,
                timestamp = now
            )
        )
        require(insertedSourceLedger != -1L) { "Rescue source handoff ledger could not be recorded" }

        val insertedRecipientLedger = insertInventoryLedgerEntry(
            recipientLedger.copy(
                inventoryItemId = effectiveRecipientItem.id,
                batchNumber = recipientBatch.batchNumber,
                branchId = recipientItem.branchId,
                quantity = qty,
                timestamp = now
            )
        )
        require(insertedRecipientLedger != -1L) { "Rescue destination handoff ledger could not be recorded" }
        insertRescueCustody(custody.copy(inventoryBatchId = newBatchId, receivedAt = now, updatedAt = now))
        sourceOutbox?.let { insertOutboxRecord(it.copy(payloadJson = authoritativeSourcePayload ?: it.payloadJson)) }
        recipientOutbox?.let {
            insertOutboxRecord(
                it.copy(
                    entityId = effectiveRecipientItem.id.toString(),
                    payloadJson = authoritativeRecipientPayload ?: it.payloadJson
                )
            )
        }
        val insertedAuthoritative = insertRescueAuthoritativeOutboxIfAbsent(handoffConfirmationOutbox)
        require(
            insertedAuthoritative || getAuthoritativeRescueOutbox(
                clientTransactionId = handoffConfirmationOutbox.clientTransactionId,
                entityType = handoffConfirmationOutbox.entityType,
                operationType = handoffConfirmationOutbox.operationType
            ) != null
        ) {
            "Rescue handoff authoritative outbox could not be persisted"
        }
        sourceBatchOutbox?.let { insertOutboxRecord(it.copy(payloadJson = authoritativeSourceBatchPayload ?: it.payloadJson)) }
        recipientBatchOutbox?.let { insertOutboxRecord(it.copy(payloadJson = authoritativeRecipientBatchPayload ?: it.payloadJson)) }
        return custody.copy(inventoryBatchId = newBatchId, receivedAt = now, updatedAt = now)
    }

    @Transaction
    suspend fun recordRescueCustodySaleTransaction(
        custody: RescueCustody,
        updatedCustody: RescueCustody,
        batch: InventoryBatch,
        updatedBatch: InventoryBatch,
        item: InventoryItem,
        updatedItem: InventoryItem,
        sale: MedicationSale,
        outbox: com.example.data.sync.SyncOutboxRecord,
        rescueConfirmationOutbox: com.example.data.sync.SyncOutboxRecord? = null
    ) {
        require(custody.id == updatedCustody.id) { "Custody identity mismatch" }
        require(custody.globalId.isNotBlank() && updatedCustody.globalId == custody.globalId) { "Custody global identity mismatch" }
        require(
            RescueLifecycleRules.fromPersistedStatus(custody.status) == RescueLifecycle.IN_CUSTODY
        ) { "Rescue sale requires custody in the IN_CUSTODY lifecycle" }
        require(custody.recipientBranchId == updatedCustody.recipientBranchId) { "Custody branch mismatch" }
        require(custody.inventoryBatchGlobalId == batch.globalId) { "Custody batch mismatch" }
        require(batch.id == updatedBatch.id && batch.inventoryItemId == item.id) { "Inventory lineage mismatch" }
        require(sale.branchId == custody.recipientBranchId) { "Sale branch mismatch" }
        require(sale.clientTransactionId.isNotBlank()) { "Rescue sale transaction identity is required" }
        require(sale.quantitySold > 0 && sale.quantitySold <= custody.quantityRemaining) { "Invalid Rescue sale quantity" }
        require(sale.salePrice > 0.0) { "Rescue sale revenue must be positive" }
        require(sale.salePrice == custody.rescueSaleUnitPrice * sale.quantitySold) { "Rescue sale economics must match authoritative custody terms" }
        require(sale.quantitySold <= batch.stockQuantity) { "Insufficient Rescue batch stock" }

        // Re-read authoritative Room rows inside this transaction so a stale UI snapshot
        // cannot overwrite a newer custody or batch quantity during a rapid retry/double-tap.
        val existingSale = getMedicationSaleByClientTransactionId(sale.clientTransactionId)
        val existingSaleLedger = getLedgerEntryByReferenceId(sale.clientTransactionId)
        if (existingSale != null) {
            require(
                existingSale.branchId == sale.branchId &&
                    existingSale.quantitySold == sale.quantitySold &&
                    existingSale.salePrice == sale.salePrice
            ) { "Rescue sale transaction ID was reused with different economics" }
            require(existingSaleLedger != null) {
                "Rescue sale exists without its authoritative inventory ledger entry"
            }
            require(
                existingSaleLedger.transactionType == "SALE" &&
                    existingSaleLedger.branchId == sale.branchId &&
                    existingSaleLedger.inventoryItemId == item.id &&
                    existingSaleLedger.batchNumber == batch.batchNumber &&
                    existingSaleLedger.quantity == sale.quantitySold &&
                    existingSaleLedger.unitPrice == custody.rescueSaleUnitPrice &&
                    existingSaleLedger.totalValue == sale.salePrice
            ) { "Existing Rescue sale ledger does not match the canonical sale" }
            return
        }
        require(existingSaleLedger == null) {
            "Rescue sale ledger exists without its canonical medication sale"
        }

        val now = System.currentTimeMillis()

        val currentCustody = getRescueCustodyById(custody.id)
            ?: throw IllegalStateException("Rescue custody no longer exists")
        require(currentCustody.globalId == custody.globalId) { "Rescue custody identity changed" }
        require(currentCustody.recipientBranchId == custody.recipientBranchId) { "Rescue custody branch changed" }
        require(currentCustody.inventoryBatchGlobalId == custody.inventoryBatchGlobalId) { "Rescue custody batch changed" }
        require(currentCustody.status == "IN_CUSTODY") { "Rescue custody is no longer active" }
        require(currentCustody.quantityRemaining == custody.quantityRemaining) { "Rescue custody changed; refresh before selling" }

        val currentBatch = getBatchByIdAndBranchDirect(batch.id, custody.recipientBranchId)
            ?: throw IllegalStateException("Rescue inventory batch no longer exists")
        require(currentBatch.globalId == custody.inventoryBatchGlobalId) { "Rescue batch identity changed" }
        require(currentBatch.stockQuantity == batch.stockQuantity) { "Rescue batch changed; refresh before selling" }
        require(currentBatch.stockQuantity >= sale.quantitySold) { "Insufficient Rescue batch stock" }

        require(outbox.clientTransactionId == sale.clientTransactionId) { "Rescue sale outbox transaction mismatch" }
        require(outbox.branchId == sale.branchId) { "Rescue sale outbox branch mismatch" }
        require(outbox.operationType == "SALE_SYNC") { "Rescue sale outbox operation mismatch" }
        require(outbox.entityId == sale.clientTransactionId) { "Rescue sale outbox entity mismatch" }
        require(outbox.originatingUserUid.isNotBlank()) { "Rescue sale outbox actor is required" }
        require(rescueConfirmationOutbox != null) {
            "Rescue sale requires an authoritative confirmation outbox"
        }
        rescueConfirmationOutbox.let { confirmation ->
            require(confirmation.clientTransactionId == "${sale.clientTransactionId}:RESCUE") { "Rescue confirmation outbox transaction mismatch" }
            require(confirmation.branchId == sale.branchId) { "Rescue confirmation outbox branch mismatch" }
            require(confirmation.entityId == custody.firestoreListingId) { "Rescue confirmation outbox listing mismatch" }
            require(confirmation.operationType == "RESCUE_SALE_CONFIRM") { "Rescue confirmation outbox operation mismatch" }
            require(confirmation.originatingUserUid == outbox.originatingUserUid) { "Rescue confirmation outbox actor mismatch" }
            val confirmationPayload = org.json.JSONObject(confirmation.payloadJson)
            require(confirmationPayload.optString("listingId") == custody.firestoreListingId) { "Rescue confirmation payload listing mismatch" }
            require(confirmationPayload.optString("saleTransactionId") == sale.clientTransactionId) { "Rescue confirmation payload sale mismatch" }
            require(confirmationPayload.optString("claimantUid") == outbox.originatingUserUid) { "Rescue confirmation payload actor mismatch" }
            require(confirmationPayload.optString("claimantBranchId") == sale.branchId) { "Rescue confirmation payload branch mismatch" }
            require(confirmationPayload.optInt("quantity") == sale.quantitySold) { "Rescue confirmation payload quantity mismatch" }
        }

        require(updatedCustody.quantityRemaining == currentCustody.quantityRemaining - sale.quantitySold) { "Custody quantity mismatch" }
        require(updatedCustody.quantityRemaining >= 0) { "Rescue custody quantity cannot be negative" }
        require(updatedBatch.stockQuantity == currentBatch.stockQuantity - sale.quantitySold) { "Batch quantity mismatch" }
        require(updatedBatch.stockQuantity >= 0) { "Rescue batch quantity cannot be negative" }
        require(
            updatedCustody.quantityRemaining == 0 ||
                RescueLifecycleRules.fromPersistedStatus(updatedCustody.status) == RescueLifecycle.IN_CUSTODY
        ) { "Partial Rescue sale must retain active custody" }

        // Claim the local physical-sale ledger entry inside the same Room transaction
        // as the batch/item/custody/sale mutations. Room's IGNORE strategy returns
        // -1 on a conflicting insert, so a duplicate ledger reference fails closed
        // instead of allowing a second physical sale to proceed.
        val saleLedger = InventoryLedgerEntry(
            inventoryItemId = item.id,
            itemName = item.name,
            batchNumber = batch.batchNumber,
            transactionType = "SALE",
            debitAccount = "CUSTOMER:Rescue Marketplace",
            creditAccount = "BRANCH:${custody.recipientBranchId}",
            quantity = sale.quantitySold,
            unitPrice = custody.rescueSaleUnitPrice,
            totalValue = sale.salePrice,
            referenceId = sale.clientTransactionId,
            actorName = outbox.originatingUserUid,
            notes = "Rescue Marketplace sale: ${custody.productName}",
            timestamp = now,
            branchId = sale.branchId
        )
        val insertedSaleLedger = insertInventoryLedgerEntry(saleLedger)
        require(insertedSaleLedger != -1L) {
            "Rescue sale inventory ledger could not be recorded"
        }

        // Derive the aggregate from authoritative Room state after the batch mutation.
        // The caller's InventoryItem snapshot may be stale; never let it overwrite a
        // newer aggregate during retries, concurrent sales, or offline replay.
        updateInventoryBatch(updatedBatch)
        val authoritativeItem = getInventoryItemById(item.id)
            ?: throw IllegalStateException("Rescue inventory item no longer exists")
        require(authoritativeItem.branchId == custody.recipientBranchId) { "Rescue inventory item branch changed" }
        require(authoritativeItem.globalId == item.globalId) { "Rescue inventory item identity changed" }
        val authoritativeBatches = getBatchesForItemAndBranchDirect(item.id, custody.recipientBranchId)
        val authoritativeStock = authoritativeBatches
            .filter { it.status == BatchStatus.ACTIVE && (it.expiryDate <= 0L || it.expiryDate > now) }
            .sumOf { it.stockQuantity }
        require(authoritativeStock >= 0) { "Rescue inventory aggregate cannot be negative" }
        val authoritativeUpdatedItem = authoritativeItem.copy(
            stockQuantity = authoritativeStock,
            totalSoldQuantity = authoritativeItem.totalSoldQuantity + sale.quantitySold,
            lastSoldDate = now,
            lastUpdated = now
        )
        updateInventoryItem(authoritativeUpdatedItem)
        updateRescueCustody(updatedCustody)
        insertMedicationSale(sale)
        insertOutboxRecord(outbox)
        val insertedAuthoritative = insertRescueAuthoritativeOutboxIfAbsent(rescueConfirmationOutbox)
        require(
            insertedAuthoritative || getAuthoritativeRescueOutbox(
                clientTransactionId = rescueConfirmationOutbox.clientTransactionId,
                entityType = rescueConfirmationOutbox.entityType,
                operationType = rescueConfirmationOutbox.operationType
            ) != null
        ) {
            "Rescue sale authoritative outbox could not be persisted"
        }
    }

}

data class AuthoritativeInventoryIntakeResult(
    val batchId: Long,
    val batchGlobalId: String,
    val calculatedAggregateStock: Int,
    val ledgerEntryId: Long
)

data class AuthoritativeSupplierReturnResult(
    val updatedBatchStock: Int,
    val calculatedAggregateStock: Int,
    val ledgerEntryId: Long
)

