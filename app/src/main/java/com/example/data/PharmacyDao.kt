package com.example.data
import com.example.domain.rescue.RescueLifecycle
import com.example.domain.rescue.RescueLifecycleRules

import androidx.room.*
import kotlinx.coroutines.flow.Flow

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

private fun requireTaskOutboxLineage(
    task: OperationTask,
    outbox: com.example.data.sync.SyncOutboxRecord,
    expectedOperation: String
) {
    require(task.branchId.isNotBlank() && task.originatingUserUid.isNotBlank() &&
        outbox.branchId.isNotBlank() && outbox.originatingUserUid.isNotBlank()
    ) { "Operation task/outbox lineage missing" }
    require(outbox.entityType == "TASK" &&
        outbox.entityId == task.id.toString() &&
        outbox.operationType == expectedOperation &&
        outbox.branchId == task.branchId &&
        outbox.originatingUserUid == task.originatingUserUid
    ) { "Operation task/outbox identity or lineage mismatch" }
    require(outbox.payloadJson.isNotBlank()) { "Operation task outbox payload is missing" }
    val payload = org.json.JSONObject(outbox.payloadJson)
    require(payload.optString("branchId") == task.branchId &&
        payload.optString("originatingUserUid") == task.originatingUserUid &&
        payload.optInt("id", -1) == task.id
    ) { "Operation task outbox payload lineage mismatch" }
}

private fun normalizeInventoryOutboxRecord(
    record: com.example.data.sync.SyncOutboxRecord,
    item: InventoryItem
): com.example.data.sync.SyncOutboxRecord {
    if (record.entityType != "INVENTORY") return record

    val payload = if (record.payloadJson.isNotBlank()) {
        org.json.JSONObject(record.payloadJson)
    } else {
        org.json.JSONObject()
    }
    payload.put("id", item.id)
    payload.put("globalId", item.globalId)
    payload.put("remoteDocumentId", inventoryRemoteDocumentId(item.branchId, item.globalId))
    payload.put("branchId", item.branchId)
    payload.put("originatingUserUid", item.originatingUserUid)
    // canonicalProductId is optional catalogue metadata, not marketplace identity.
    // Branch listings are identified by branchId + the parent inventory globalId.
    // Always restore the authoritative Room value, including blank, so a stale
    // catalogue association in a partial outbox payload cannot survive.
    payload.put("canonicalProductId", item.canonicalProductId.trim())
    payload.put("lastPriceVerifiedAt", item.lastPriceVerifiedAt)
    payload.put("priceReviewIntervalDays", item.priceReviewIntervalDays)
    payload.put("replenishmentIntent", item.replenishmentIntent)
    payload.put("prescriptionStatus", item.prescriptionStatus)

    return record.copy(
        entityId = item.globalId.ifBlank { item.id.toString() },
        payloadJson = payload.toString()
    )
}

@Dao
interface PharmacyDao {
    // --- Shared Dispensing Workspace ---
    private suspend fun requireLocalDispenseMutationOwnership(
        sessionId: String,
        actorUid: String
    ) {
        require(actorUid.isNotBlank()) { "Dispensing mutation actor is required" }
        val session = getDispenseSession(sessionId)
            ?: throw IllegalStateException("Dispensing session no longer exists")
        check(session.status == "ACTIVE" || session.status == "STALE") {
            "This dispensing session has already ended"
        }
        val claimant = session.claimedByUid
        check(claimant.isNullOrBlank() || claimant == actorUid) {
            "Dispensing session is claimed by another pharmacist"
        }
    }

    @Transaction
    suspend fun cancelDispenseSessionWithOutboxes(
        sessionId: String, branchId: String, actorUid: String, allowManagerOverride: Boolean,
        sessionOutbox: com.example.data.sync.SyncOutboxRecord,
        activity: DispenseActivity,
        activityOutbox: com.example.data.sync.SyncOutboxRecord
    ): DispenseSession {
        require(sessionOutbox.entityType == "DISPENSE_SESSION" && sessionOutbox.branchId == branchId &&
            sessionOutbox.entityId == sessionId && sessionOutbox.originatingUserUid == actorUid) {
            "Dispensing session end outbox identity mismatch"
        }
        require(activity.eventType == "SESSION_CANCELLED" && activity.sessionId == sessionId &&
            activity.branchId == branchId && activity.actorUid == actorUid &&
            activity.originatingUserUid == actorUid) { "Dispensing session end activity mismatch" }
        require(activityOutbox.entityType == "DISPENSE_ACTIVITY" && activityOutbox.branchId == branchId &&
            activityOutbox.entityId == activity.globalId && activityOutbox.originatingUserUid == actorUid) {
            "Dispensing session end activity outbox mismatch"
        }
        val current = getDispenseSession(sessionId)
            ?: throw IllegalStateException("Dispensing session no longer exists")
        require(current.branchId == branchId) { "Dispensing session branch mismatch" }
        require(current.status == "ACTIVE" || current.status == "STALE") { "This dispensing session has already ended" }
        require(current.createdByUid == actorUid || current.claimedByUid == actorUid || allowManagerOverride) {
            "Only the session creator, current pharmacist, or an authorised branch manager can end this session"
        }
        val now = System.currentTimeMillis()
        val updated = current.copy(
            status = "CANCELLED", claimedByUid = null, claimedByName = null,
            updatedAt = now, lastActivityAt = now, cancelledAt = now, version = current.version + 1
        )
        val persistedActivity = activity.copy(createdAt = now)
        updateDispenseSession(updated)
        insertDispenseActivity(persistedActivity)
        insertOutboxRecord(sessionOutbox.copy(payloadJson =
            com.example.data.DispenseWorkspaceMapper.json(com.example.data.DispenseWorkspaceMapper.sessionMap(updated))))
        insertOutboxRecord(activityOutbox.copy(payloadJson =
            com.example.data.DispenseWorkspaceMapper.json(com.example.data.DispenseWorkspaceMapper.activityMap(persistedActivity))))
        return updated
    }

    @Query("SELECT * FROM dispense_sessions WHERE branchId = :branchId AND status IN ('ACTIVE', 'STALE') ORDER BY lastActivityAt DESC")
    fun observeActiveDispenseSessions(branchId: String): Flow<List<DispenseSession>>

    @Query("SELECT * FROM dispense_sessions WHERE branchId = :branchId AND createdByUid = :uid AND status = 'ACTIVE' ORDER BY lastActivityAt DESC LIMIT 1")
    suspend fun getActiveDispenseSessionForUser(branchId: String, uid: String): DispenseSession?

    @Query("SELECT * FROM dispense_sessions WHERE branchId = :branchId AND globalId = :sessionId LIMIT 1")
    suspend fun getDispenseSessionForBranch(branchId: String, sessionId: String): DispenseSession?

    @Transaction
    suspend fun createDispenseSessionWithOutbox(
        session: DispenseSession,
        outbox: com.example.data.sync.SyncOutboxRecord
    ): Boolean {
        val existing = getDispenseSessionByClientTransactionId(session.clientTransactionId)
        if (existing != null) return false
        insertDispenseSession(session)
        insertOutboxRecord(outbox)
        return true
    }

    @Transaction
    suspend fun updateDispenseSessionWithOutbox(
        session: DispenseSession,
        outbox: com.example.data.sync.SyncOutboxRecord
    ) {
        val current = getDispenseSession(session.globalId)
            ?: throw IllegalStateException("Dispensing session no longer exists")
        require(session.branchId == current.branchId) { "Dispensing session branch cannot change" }
        require(session.version == current.version + 1) {
            "Dispensing session version conflict"
        }
        updateDispenseSession(session)
        insertOutboxRecord(outbox)
    }

    @Transaction
    suspend fun claimDispenseSessionWithOutboxes(
        sessionId: String,
        branchId: String,
        actorUid: String,
        actorName: String,
        sessionOutbox: com.example.data.sync.SyncOutboxRecord,
        activity: DispenseActivity,
        activityOutbox: com.example.data.sync.SyncOutboxRecord
    ): DispenseSession {
        require(sessionOutbox.entityType == "DISPENSE_SESSION") {
            "Dispense session claim requires DISPENSE_SESSION outbox"
        }
        require(activity.eventType == "SESSION_CLAIMED") {
            "Dispense session claim requires SESSION_CLAIMED activity"
        }
        val current = getDispenseSession(sessionId)
            ?: throw IllegalStateException("Dispensing session no longer exists")
        require(current.branchId == branchId) { "Dispensing session branch mismatch" }
        require(actorUid.isNotBlank()) { "Dispensing session claimant is required" }
        require(sessionOutbox.branchId == branchId) { "Dispensing session claim outbox branch mismatch" }
        require(sessionOutbox.originatingUserUid == actorUid) { "Dispensing session claim outbox actor mismatch" }
        require(activity.sessionId == sessionId) { "Dispensing session claim activity mismatch" }
        require(activity.branchId == branchId) { "Dispensing session claim activity branch mismatch" }
        require(activity.actorUid == actorUid) { "Dispensing session claim activity actor mismatch" }
        require(activity.originatingUserUid == actorUid) { "Dispensing session claim activity origin mismatch" }
        require(current.status == "ACTIVE") { "Only active dispensing sessions can be claimed" }

        val existingClaimant = current.claimedByUid
        if (!existingClaimant.isNullOrBlank()) {
            if (existingClaimant == actorUid) return current
            throw IllegalStateException("Dispensing session is already claimed by another pharmacist")
        }

        val now = System.currentTimeMillis()
        val updated = current.copy(
            claimedByUid = actorUid,
            claimedByName = actorName.ifBlank { null },
            updatedAt = now,
            lastActivityAt = now,
            version = current.version + 1
        )
        require(sessionOutbox.entityId == sessionId) { "Dispensing session claim outbox entity mismatch" }
        require(sessionOutbox.clientTransactionId.isNotBlank()) { "Dispensing session claim transaction is required" }
        require(activity.globalId.isNotBlank()) { "Dispensing session claim activity identity is required" }
        updateDispenseSession(updated)
        insertDispenseActivity(activity.copy(createdAt = now))
        insertOutboxRecord(
            sessionOutbox.copy(
                payloadJson = com.example.data.DispenseWorkspaceMapper.json(
                    com.example.data.DispenseWorkspaceMapper.sessionMap(updated)
                )
            )
        )
        insertOutboxRecord(
            activityOutbox.copy(
                entityId = activity.globalId,
                payloadJson = com.example.data.DispenseWorkspaceMapper.json(
                    com.example.data.DispenseWorkspaceMapper.activityMap(activity.copy(createdAt = now))
                )
            )
        )
        return updated
    }

    @Transaction
    suspend fun releaseDispenseSessionWithOutboxes(
        sessionId: String,
        branchId: String,
        actorUid: String,
        allowManagerOverride: Boolean,
        sessionOutbox: com.example.data.sync.SyncOutboxRecord,
        activity: DispenseActivity,
        activityOutbox: com.example.data.sync.SyncOutboxRecord
    ): DispenseSession {
        require(sessionOutbox.entityType == "DISPENSE_SESSION") {
            "Dispense session release requires DISPENSE_SESSION outbox"
        }
        require(activity.eventType == "SESSION_RELEASED") {
            "Dispense session release requires SESSION_RELEASED activity"
        }
        val current = getDispenseSession(sessionId)
            ?: throw IllegalStateException("Dispensing session no longer exists")
        require(current.branchId == branchId) { "Dispensing session branch mismatch" }
        require(actorUid.isNotBlank()) { "Dispensing session releaser is required" }
        require(sessionOutbox.branchId == branchId) { "Dispensing session release outbox branch mismatch" }
        require(sessionOutbox.originatingUserUid == actorUid) { "Dispensing session release outbox actor mismatch" }
        require(activity.sessionId == sessionId) { "Dispensing session release activity mismatch" }
        require(activity.branchId == branchId) { "Dispensing session release activity branch mismatch" }
        require(activity.actorUid == actorUid) { "Dispensing session release activity actor mismatch" }
        require(activity.originatingUserUid == actorUid) { "Dispensing session release activity origin mismatch" }

        val currentClaimant = current.claimedByUid
        if (currentClaimant.isNullOrBlank()) return current
        check(currentClaimant == actorUid || allowManagerOverride) {
            "Only the current claimant or an authorized branch manager can release this dispensing session"
        }

        val now = System.currentTimeMillis()
        val updated = current.copy(
            claimedByUid = null,
            claimedByName = null,
            updatedAt = now,
            lastActivityAt = now,
            version = current.version + 1
        )
        require(sessionOutbox.entityId == sessionId) { "Dispensing session release outbox entity mismatch" }
        require(sessionOutbox.clientTransactionId.isNotBlank()) { "Dispensing session release transaction is required" }
        require(activity.globalId.isNotBlank()) { "Dispensing session release activity identity is required" }
        updateDispenseSession(updated)
        insertDispenseActivity(activity.copy(createdAt = now))
        insertOutboxRecord(
            sessionOutbox.copy(
                payloadJson = com.example.data.DispenseWorkspaceMapper.json(
                    com.example.data.DispenseWorkspaceMapper.sessionMap(updated)
                )
            )
        )
        insertOutboxRecord(
            activityOutbox.copy(
                entityId = activity.globalId,
                payloadJson = com.example.data.DispenseWorkspaceMapper.json(
                    com.example.data.DispenseWorkspaceMapper.activityMap(activity.copy(createdAt = now))
                )
            )
        )
        return updated
    }

    @Transaction
    suspend fun insertDispenseItemWithOutbox(
        item: DispenseItem,
        outbox: com.example.data.sync.SyncOutboxRecord
    ): Boolean {
        val existing = getDispenseItemByClientTransactionId(item.clientTransactionId)
        if (existing != null) return false
        val session = getDispenseSession(item.sessionId)
            ?: throw IllegalStateException("Dispensing session no longer exists")
        require(session.branchId == item.branchId) { "Dispensing item branch does not match session branch" }
        requireLocalDispenseMutationOwnership(item.sessionId, item.addedByUid)
        insertDispenseItem(item)
        insertOutboxRecord(outbox)
        return true
    }

    @Transaction
    suspend fun addOrIncrementDispenseItemWithOutboxes(
        session: DispenseSession,
        newItem: DispenseItem,
        sessionOutbox: com.example.data.sync.SyncOutboxRecord,
        itemOutbox: com.example.data.sync.SyncOutboxRecord
    ): DispenseItem {
        val currentSession = getDispenseSession(session.globalId)
            ?: throw IllegalStateException("Dispensing session no longer exists")
        require(session.version == currentSession.version + 1) { "Dispensing session version conflict" }
        require(newItem.branchId == currentSession.branchId) { "Dispensing item branch does not match session branch" }
        requireLocalDispenseMutationOwnership(session.globalId, newItem.addedByUid)

        val existing = getActiveDispenseItem(session.globalId, newItem.inventoryItemGlobalId)
        val persisted = if (existing == null) {
            insertDispenseItem(newItem)
            newItem
        } else {
            existing.copy(
                quantity = existing.quantity + newItem.quantity,
                needsRefill = newItem.needsRefill,
                updatedAt = newItem.updatedAt,
                version = existing.version + 1
            ).also { updateDispenseItem(it) }
        }
        updateDispenseSession(session)
        val activity = DispenseActivity(
            sessionId = session.globalId,
            branchId = session.branchId,
            actorUid = newItem.addedByUid,
            actorName = newItem.addedByName,
            eventType = if (existing == null) "ITEM_ADDED" else "ITEM_QUANTITY_UPDATED",
            inventoryItemGlobalId = persisted.inventoryItemGlobalId,
            quantity = persisted.quantity,
            originatingUserUid = newItem.originatingUserUid
        )
        val activityOutbox = com.example.data.sync.SyncOutboxRecord(
            branchId = session.branchId,
            entityType = "DISPENSE_ACTIVITY",
            entityId = activity.globalId,
            operationType = "UPSERT",
            payloadJson = com.example.data.DispenseWorkspaceMapper.json(
                com.example.data.DispenseWorkspaceMapper.activityMap(activity)
            ),
            clientTransactionId = activity.clientTransactionId,
            originatingUserUid = activity.originatingUserUid
        )
        insertOutboxRecord(sessionOutbox)
        insertOutboxRecord(itemOutbox.copy(
            entityId = persisted.globalId,
            payloadJson = com.example.data.DispenseWorkspaceMapper.json(
                com.example.data.DispenseWorkspaceMapper.itemMap(persisted)
            )
        ))
        insertDispenseActivity(activity)
        insertOutboxRecord(activityOutbox)
        return persisted
    }

    @Transaction
    suspend fun addDispenseItemToSessionWithOutboxes(
        session: DispenseSession,
        item: DispenseItem,
        sessionOutbox: com.example.data.sync.SyncOutboxRecord,
        itemOutbox: com.example.data.sync.SyncOutboxRecord
    ): Boolean {
        val currentSession = getDispenseSession(session.globalId)
            ?: throw IllegalStateException("Dispensing session no longer exists")
        require(session.version == currentSession.version + 1) {
            "Dispensing session version conflict"
        }
        require(item.branchId == currentSession.branchId) {
            "Dispensing item branch does not match session branch"
        }
        requireLocalDispenseMutationOwnership(session.globalId, item.addedByUid)
        if (getDispenseItemByClientTransactionId(item.clientTransactionId) != null) return false
        updateDispenseSession(session)
        insertDispenseItem(item)
        insertOutboxRecord(sessionOutbox)
        insertOutboxRecord(itemOutbox)
        return true
    }

    @Transaction
    suspend fun updateDispenseItemAndSessionWithOutboxes(
        session: DispenseSession,
        item: DispenseItem,
        sessionOutbox: com.example.data.sync.SyncOutboxRecord,
        itemOutbox: com.example.data.sync.SyncOutboxRecord
    ) {
        val currentSession = getDispenseSession(session.globalId)
            ?: throw IllegalStateException("Dispensing session no longer exists")
        val currentItem = getDispenseItem(item.globalId)
            ?: throw IllegalStateException("Dispensing item no longer exists")
        require(session.version == currentSession.version + 1) { "Dispensing session version conflict" }
        require(item.version == currentItem.version + 1) { "Dispensing item version conflict" }
        require(session.branchId == currentSession.branchId && item.branchId == currentSession.branchId) {
            "Dispensing branch lineage mismatch"
        }
        require(item.sessionId == session.globalId) { "Dispensing item session mismatch" }
        requireLocalDispenseMutationOwnership(session.globalId, sessionOutbox.originatingUserUid)
        updateDispenseSession(session)
        updateDispenseItem(item)
        insertOutboxRecord(sessionOutbox)
        insertOutboxRecord(itemOutbox)
    }

    @Transaction
    suspend fun updateDispenseItemAndSessionWithActivityOutboxes(
        session: DispenseSession,
        item: DispenseItem,
        activity: DispenseActivity,
        sessionOutbox: com.example.data.sync.SyncOutboxRecord,
        itemOutbox: com.example.data.sync.SyncOutboxRecord,
        activityOutbox: com.example.data.sync.SyncOutboxRecord
    ) {
        val currentSession = getDispenseSession(session.globalId)
            ?: throw IllegalStateException("Dispensing session no longer exists")
        val currentItem = getDispenseItem(item.globalId)
            ?: throw IllegalStateException("Dispensing item no longer exists")
        require(session.version == currentSession.version + 1) { "Dispensing session version conflict" }
        require(item.version == currentItem.version + 1) { "Dispensing item version conflict" }
        require(session.branchId == currentSession.branchId && item.branchId == currentSession.branchId) {
            "Dispensing branch lineage mismatch"
        }
        require(item.sessionId == session.globalId) { "Dispensing item session mismatch" }
        require(activity.originatingUserUid == activity.actorUid) { "Dispensing activity actor mismatch" }
        requireLocalDispenseMutationOwnership(session.globalId, activity.actorUid)
        require(activity.sessionId == session.globalId) { "Dispensing activity session mismatch" }
        require(activity.branchId == session.branchId) { "Dispensing activity branch mismatch" }
        updateDispenseSession(session)
        updateDispenseItem(item)
        insertDispenseActivity(activity)
        insertOutboxRecord(sessionOutbox)
        insertOutboxRecord(itemOutbox)
        insertOutboxRecord(activityOutbox)
    }

    @Transaction
    suspend fun updateDispenseItemWithOutbox(
        item: DispenseItem,
        outbox: com.example.data.sync.SyncOutboxRecord
    ) {
        val current = getDispenseItem(item.globalId)
            ?: throw IllegalStateException("Dispensing item no longer exists")
        require(item.branchId == current.branchId) { "Dispensing item branch cannot change" }
        require(item.sessionId == current.sessionId) { "Dispensing item session cannot change" }
        require(item.version == current.version + 1) {
            "Dispensing item version conflict"
        }
        requireLocalDispenseMutationOwnership(item.sessionId, outbox.originatingUserUid)
        updateDispenseItem(item)
        insertOutboxRecord(outbox)
    }


    @Query("SELECT * FROM dispense_sessions WHERE globalId = :sessionId LIMIT 1")
    suspend fun getDispenseSession(sessionId: String): DispenseSession?

    @Query("SELECT * FROM dispense_sessions WHERE clientTransactionId = :clientTransactionId LIMIT 1")
    suspend fun getDispenseSessionByClientTransactionId(clientTransactionId: String): DispenseSession?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDispenseSession(session: DispenseSession)

    @Update
    suspend fun updateDispenseSession(session: DispenseSession)

    @Query("SELECT * FROM dispense_items WHERE sessionId = :sessionId AND status = 'ACTIVE' ORDER BY createdAt ASC")
    fun observeDispenseItems(sessionId: String): Flow<List<DispenseItem>>

    @Query("SELECT * FROM dispense_items WHERE branchId = :branchId AND status = 'ACTIVE'")
    fun observeActiveDispenseItems(branchId: String): Flow<List<DispenseItem>>

    @Query("SELECT * FROM dispense_items WHERE globalId = :itemId LIMIT 1")
    suspend fun getDispenseItem(itemId: String): DispenseItem?

    @Query("SELECT * FROM dispense_items WHERE sessionId = :sessionId AND inventoryItemGlobalId = :inventoryItemGlobalId AND status = 'ACTIVE' LIMIT 1")
    suspend fun getActiveDispenseItem(sessionId: String, inventoryItemGlobalId: String): DispenseItem?

    @Query("SELECT * FROM dispense_items WHERE clientTransactionId = :clientTransactionId LIMIT 1")
    suspend fun getDispenseItemByClientTransactionId(clientTransactionId: String): DispenseItem?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDispenseItem(item: DispenseItem)

    @Update
    suspend fun updateDispenseItem(item: DispenseItem)

    @Query("DELETE FROM dispense_items WHERE globalId = :itemId")
    suspend fun deleteDispenseItem(itemId: String)

    @Query("SELECT * FROM dispense_activities WHERE sessionId = :sessionId ORDER BY createdAt ASC")
    fun observeDispenseActivities(sessionId: String): Flow<List<DispenseActivity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDispenseActivity(activity: DispenseActivity): Long

    @Query("""
        SELECT EXISTS(
            SELECT 1 FROM sync_outbox
            WHERE entityType = :entityType
              AND entityId = :entityId
              AND status IN ('PENDING', 'IN_PROGRESS', 'FAILED', 'BLOCKED')
        )
    """)
    suspend fun hasActionableOutboxForEntity(entityType: String, entityId: String): Boolean

    @Transaction
    suspend fun executeRemoteDispenseSessionIngestionTransaction(
        incoming: DispenseSession
    ): Boolean {
        if (incoming.branchId.isBlank() || incoming.globalId.isBlank()) return false
        if (hasActionableOutboxForEntity("DISPENSE_SESSION", incoming.globalId)) return false
        val current = getDispenseSession(incoming.globalId)
        if (current == null) {
            insertDispenseSession(incoming)
            return true
        }
        if (incoming.version <= current.version) return false
        require(current.branchId == incoming.branchId) { "Remote dispensing session branch lineage mismatch" }
        updateDispenseSession(incoming)
        return true
    }

    @Transaction
    suspend fun executeRemoteDispenseItemIngestionTransaction(
        incoming: DispenseItem
    ): Boolean {
        if (incoming.branchId.isBlank() || incoming.globalId.isBlank()) return false
        if (hasActionableOutboxForEntity("DISPENSE_ITEM", incoming.globalId)) return false
        val session = getDispenseSession(incoming.sessionId) ?: return false
        require(session.branchId == incoming.branchId) { "Remote dispensing item branch lineage mismatch" }
        val current = getDispenseItem(incoming.globalId)
        if (current == null) {
            insertDispenseItem(incoming)
            return true
        }
        if (incoming.version <= current.version) return false
        require(current.branchId == incoming.branchId && current.sessionId == incoming.sessionId) {
            "Remote dispensing item lineage mismatch"
        }
        updateDispenseItem(incoming)
        return true
    }

    @Transaction
    suspend fun executeRemoteDispenseActivityIngestionTransaction(
        incoming: DispenseActivity
    ): Boolean {
        if (incoming.branchId.isBlank() || incoming.globalId.isBlank()) return false
        if (hasActionableOutboxForEntity("DISPENSE_ACTIVITY", incoming.globalId)) return false
        val session = getDispenseSession(incoming.sessionId) ?: return false
        require(session.branchId == incoming.branchId) { "Remote dispensing activity branch lineage mismatch" }
        return insertDispenseActivity(incoming) != -1L
    }

    // --- Manual/Operations Tasks ---
    @Query("SELECT * FROM operations_tasks ORDER BY isCompleted ASC, createdAt DESC")
    fun getAllOperationTasks(): Flow<List<OperationTask>>

    @Query("SELECT * FROM operations_tasks WHERE id = :id LIMIT 1")
    suspend fun getOperationTaskById(id: Int): OperationTask?

    @Query("SELECT * FROM operations_tasks WHERE taskGlobalId = :taskGlobalId LIMIT 1")
    suspend fun getOperationTaskByGlobalId(taskGlobalId: String): OperationTask?

    @Query("SELECT COUNT(*) FROM operations_tasks WHERE taskGlobalId = :taskGlobalId")
    suspend fun getOperationTaskCountByGlobalId(taskGlobalId: String): Int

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
    @Query("SELECT * FROM inventory_items WHERE id = :id AND branchId = :branchId LIMIT 1")
    suspend fun getInventoryItemByIdAndBranch(id: Int, branchId: String): InventoryItem?
    @Query("SELECT * FROM inventory_items WHERE globalId = :globalId AND branchId = :branchId LIMIT 1")
    suspend fun getInventoryItemByGlobalIdAndBranch(globalId: String, branchId: String): InventoryItem?
    @Query("SELECT COUNT(*) FROM inventory_items WHERE globalId = :globalId AND branchId = :branchId")
    suspend fun getInventoryItemCountByGlobalIdAndBranch(globalId: String, branchId: String): Int

    @Query("SELECT * FROM inventory_items WHERE branchId = :branchId AND canonicalProductId = :canonicalProductId LIMIT 1")
    suspend fun getInventoryItemByCanonicalProductIdAndBranch(canonicalProductId: String, branchId: String): InventoryItem?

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
        require(record.globalId.isNotBlank()) { "Engagement globalId cannot be blank" }
        require(record.clientTransactionId.isNotBlank()) { "Engagement clientTransactionId cannot be blank" }
        require(record.branchId.isNotBlank()) { "Engagement branchId cannot be blank" }
        require(record.originatingUserUid.isNotBlank()) { "Engagement originatingUserUid cannot be blank" }
        require(outbox.branchId.isNotBlank() && outbox.originatingUserUid.isNotBlank()) { "Engagement outbox lineage missing" }
        require(outbox.entityType == "ENGAGEMENT") { "Engagement outbox entityType must be ENGAGEMENT" }
        require(outbox.entityId == record.globalId) { "Engagement outbox entityId does not match record globalId" }
        require(outbox.branchId == record.branchId) { "Engagement outbox branchId does not match record branchId" }
        require(outbox.originatingUserUid == record.originatingUserUid) { "Engagement outbox actor does not match record actor" }
        require(outbox.clientTransactionId == record.clientTransactionId) { "Engagement outbox transaction identity does not match record" }

        val existingByGlobal = getEngagementByGlobalId(record.globalId)
        val existingByClientTx = getEngagementByClientTransactionId(record.clientTransactionId)
        if (existingByGlobal != null && existingByGlobal.clientTransactionId != record.clientTransactionId) {
            throw IllegalStateException("Engagement globalId is already bound to another client transaction")
        }
        if (existingByClientTx != null && existingByClientTx.globalId != record.globalId) {
            throw IllegalStateException("Engagement clientTransactionId is already bound to another globalId")
        }

        val existing = existingByGlobal ?: existingByClientTx
        if (existing == null) insertEngagementRecord(record) else updateEngagementRecord(record.copy(id = existing.id))

        val existingOutbox = getOutboxRecordByClientTxId(record.clientTransactionId)
        if (existingOutbox == null) {
            insertOutboxRecord(outbox)
        } else {
            updateOutboxRecord(
                existingOutbox.copy(
                    entityType = outbox.entityType,
                    entityId = record.globalId,
                    operationType = outbox.operationType,
                    payloadJson = outbox.payloadJson,
                    branchId = outbox.branchId,
                    originatingUserUid = outbox.originatingUserUid,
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

    @Query("DELETE FROM customer_branches WHERE customerId = :customerId AND branchId = :branchId")
    suspend fun deleteCustomerBranchLink(customerId: Int, branchId: String): Int

    @Query("DELETE FROM customer_branches WHERE customerId = :customerId")
    suspend fun deleteAllCustomerBranchLinks(customerId: Int): Int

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
        // The customer row is hard-deleted, so remove every join row too. Otherwise
        // later rehydration can leave stale branch links and make identity debugging
        // and future merges inconsistent.
        deleteAllCustomerBranchLinks(customer.id)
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
    
    // --- Medication Sales Opers ---
    @Query("SELECT * FROM medication_sales ORDER BY dateSold DESC")
    fun getAllMedicationSales(): Flow<List<MedicationSale>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMedicationSale(sale: MedicationSale)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertRescueMedicationSale(sale: MedicationSale)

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

    // --- Rescue Custody Operations ---
    @Query("SELECT * FROM rescue_custody WHERE inventoryBatchGlobalId = :globalId AND status = 'IN_CUSTODY' LIMIT 1")
    suspend fun getRescueCustodyByBatchGlobalId(globalId: String): RescueCustody?

    @Query("SELECT * FROM rescue_custody WHERE recipientBranchId = :branchId")
    suspend fun getRescueCustodyForBranchDirect(branchId: String): List<RescueCustody>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRescueCustody(custody: RescueCustody): Long

    @Update
    suspend fun updateRescueCustody(custody: RescueCustody)

    /**
     * Rescue sale CAS primitive. The stock and sold counters are part of the
     * compare-and-swap predicate so two callers using the same local snapshot
     * cannot both commit a physical decrement.
     */
    @Query("""
        UPDATE inventory_items
        SET stockQuantity = :newStockQuantity,
            totalSoldQuantity = :newTotalSoldQuantity,
            lastSoldDate = :newLastSoldDate,
            lastUpdated = :newLastUpdated
        WHERE id = :id
          AND branchId = :branchId
          AND stockQuantity = :expectedStockQuantity
          AND totalSoldQuantity = :expectedTotalSoldQuantity
    """)
    suspend fun compareAndSwapRescueSaleInventoryItem(
        id: Int,
        branchId: String,
        expectedStockQuantity: Int,
        expectedTotalSoldQuantity: Int,
        newStockQuantity: Int,
        newTotalSoldQuantity: Int,
        newLastSoldDate: Long,
        newLastUpdated: Long
    ): Int

    @Query("""
        UPDATE inventory_batches
        SET stockQuantity = :newStockQuantity,
            status = :newStatus,
            version = :newVersion,
            updatedAt = :newUpdatedAt
        WHERE id = :id
          AND branchId = :branchId
          AND stockQuantity = :expectedStockQuantity
          AND version = :expectedVersion
    """)
    suspend fun compareAndSwapRescueBatch(
        id: Int,
        branchId: String,
        expectedStockQuantity: Int,
        expectedVersion: Long,
        newStockQuantity: Int,
        newStatus: String,
        newVersion: Long,
        newUpdatedAt: Long
    ): Int

    @Query("""
        UPDATE rescue_custody
        SET quantityRemaining = :newQuantityRemaining,
            status = :newStatus,
            clientTransactionId = :newClientTransactionId,
            updatedAt = :newUpdatedAt
        WHERE id = :id
          AND firestoreListingId = :firestoreListingId
          AND quantityRemaining = :expectedQuantityRemaining
          AND status = :expectedStatus
    """)
    suspend fun compareAndSwapRescueCustody(
        id: Int,
        firestoreListingId: String,
        expectedQuantityRemaining: Int,
        expectedStatus: String,
        newQuantityRemaining: Int,
        newStatus: String,
        newClientTransactionId: String,
        newUpdatedAt: Long
    ): Int

    /**
     * Handoff CAS primitive for the source aggregate. Matching both stock and
     * batch version prevents a second caller with the same stale snapshot from
     * restoring or reapplying physical stock.
     */
    @Query("""
        UPDATE inventory_items
        SET stockQuantity = :newStockQuantity,
            lastUpdated = :newLastUpdated
        WHERE id = :id
          AND branchId = :branchId
          AND stockQuantity = :expectedStockQuantity
    """)
    suspend fun compareAndSwapRescueHandoffItem(
        id: Int,
        branchId: String,
        expectedStockQuantity: Int,
        newStockQuantity: Int,
        newLastUpdated: Long
    ): Int

    @Query("""
        UPDATE inventory_batches
        SET stockQuantity = :newStockQuantity,
            status = :newStatus,
            version = :newVersion,
            updatedAt = :newUpdatedAt
        WHERE id = :id
          AND branchId = :branchId
          AND stockQuantity = :expectedStockQuantity
          AND version = :expectedVersion
    """)
    suspend fun compareAndSwapRescueHandoffBatch(
        id: Int,
        branchId: String,
        expectedStockQuantity: Int,
        expectedVersion: Long,
        newStockQuantity: Int,
        newStatus: String,
        newVersion: Long,
        newUpdatedAt: Long
    ): Int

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

    /** Branch-scoped observation avoids loading every tenant's batches into memory. */
    @Query("SELECT * FROM inventory_batches WHERE branchId = :branchId ORDER BY expiryDate ASC")
    fun getInventoryBatchesForBranch(branchId: String): Flow<List<InventoryBatch>>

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

    @Query("SELECT * FROM outbound_sms_logs WHERE providerMessageId = :providerMessageId LIMIT 1")
    suspend fun getSmsLogByProviderMessageId(providerMessageId: String): OutboundSmsLog?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSmsLog(log: OutboundSmsLog): Long

    @Update
    suspend fun updateSmsLog(log: OutboundSmsLog)

    @Query("DELETE FROM outbound_sms_logs WHERE branchId = :branchId")
    suspend fun clearSmsLogsForBranch(branchId: String)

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

    @Query("SELECT * FROM inventory_ledger_entries WHERE globalId = :globalId ORDER BY id ASC")
    suspend fun getLedgerEntriesByGlobalId(globalId: String): List<InventoryLedgerEntry>

    @Query("SELECT * FROM inventory_ledger_entries WHERE branchId = :branchId ORDER BY timestamp DESC")
    suspend fun getInventoryLedgerEntriesForBranchDirect(branchId: String): List<InventoryLedgerEntry>

    @Query("SELECT * FROM sync_outbox WHERE entityType = 'LEDGER_ENTRY' AND entityId = :globalId ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLedgerOutboxByGlobalId(globalId: String): com.example.data.sync.SyncOutboxRecord?

    @Transaction
    suspend fun enqueueLedgerOutboxIfAbsent(globalId: String, record: com.example.data.sync.SyncOutboxRecord): Boolean {
        require(globalId.isNotBlank() && record.entityType == "LEDGER_ENTRY" && record.entityId == globalId) {
            "Ledger outbox must use the stable globalId as entity identity"
        }
        if (getLedgerOutboxByGlobalId(globalId) != null) return false
        return insertOutboxRecord(record) != -1L
    }

    @Transaction
    suspend fun upsertSynchronizedLedgerEntry(entry: InventoryLedgerEntry): Boolean {
        require(entry.globalId.isNotBlank()) { "Ledger globalId is required" }
        require(entry.branchId.isNotBlank()) { "Ledger branchId is required" }
        val matches = getLedgerEntriesByGlobalId(entry.globalId)
        if (matches.size > 1) {
            throw IllegalStateException("Duplicate local ledger globalId " + entry.globalId + "; refusing ambiguous reconciliation")
        }
        val existing = matches.singleOrNull()
        if (existing == null) {
            insertInventoryLedgerEntry(entry.copy(id = 0, syncStatus = "SYNCED"))
            return true
        }
        require(existing.branchId == entry.branchId) {
            "Ledger globalId " + entry.globalId + " is already associated with another branch"
        }
        val sameFact = existing.inventoryItemId == entry.inventoryItemId &&
            existing.itemName == entry.itemName && existing.batchNumber == entry.batchNumber &&
            existing.transactionType == entry.transactionType &&
            existing.debitAccount == entry.debitAccount && existing.creditAccount == entry.creditAccount &&
            existing.quantity == entry.quantity &&
            kotlin.math.abs(existing.unitPrice - entry.unitPrice) < 0.000001 &&
            kotlin.math.abs(existing.totalValue - entry.totalValue) < 0.000001 &&
            existing.referenceId == entry.referenceId && existing.timestamp == entry.timestamp
        if (!sameFact) throw IllegalStateException("Ledger identity conflict for " + entry.globalId)
        return false
    }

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
        if (existingItem.globalId.isBlank()) {
            throw IllegalArgumentException("Existing InventoryItem ${updatedItem.id} has no stable globalId")
        }
        if (updatedItem.globalId.isNotBlank() && updatedItem.globalId != existingItem.globalId) {
            throw IllegalArgumentException("Checkout target global identity does not match persisted inventory item")
        }
        val canonicalItemGlobalId = existingItem.globalId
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
            if (batch.inventoryItemGlobalId.isNotBlank() && batch.inventoryItemGlobalId != canonicalItemGlobalId) {
                throw IllegalArgumentException("Checkout batch parent global identity does not match target inventory item")
            }
            if (batch.id < 0 || (batch.id == 0 && batch.inventoryItemId != 0 && batch.inventoryItemId != updatedItem.id)) {
                throw IllegalArgumentException("Checkout batch local parent identity is invalid")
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
                if (existingBatch.inventoryItemGlobalId.isNotBlank() &&
                    existingBatch.inventoryItemGlobalId != canonicalItemGlobalId
                ) {
                    throw IllegalArgumentException("Existing checkout batch parent global identity does not match target inventory item")
                }
                if (existingBatch.globalId != batch.globalId) {
                    throw IllegalArgumentException("Checkout batch global identity does not match persisted batch")
                }
            }
            val nextVersion = if (batch.version <= 0L) 1L else batch.version + 1L
            val batchUserUid = if (batch.originatingUserUid.isBlank()) outboxRecord.originatingUserUid else batch.originatingUserUid
            val batchToPersist = batch.copy(
                inventoryItemGlobalId = canonicalItemGlobalId,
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
        val activeBatches = allAuthoritativeBatches.filter { it.status == BatchStatus.ACTIVE && InventoryExpiryRules.isSaleable(it.expiryDate, now) }
        val calculatedTotalStock = activeBatches.sumOf { it.stockQuantity }
        if (calculatedTotalStock < 0) {
            throw IllegalArgumentException("Item stockQuantity cannot be negative: $calculatedTotalStock")
        }
        val finalItem = updatedItem.copy(
            stockQuantity = calculatedTotalStock,
            globalId = canonicalItemGlobalId
        )
        updateInventoryItem(finalItem)
        insertMedicationSale(sale)
        val finalLedger = if (ledgerEntry.branchId.isBlank()) ledgerEntry.copy(branchId = updatedItem.branchId) else ledgerEntry
        insertInventoryLedgerEntry(finalLedger)
        insertOutboxRecord(normalizeInventoryOutboxRecord(outboxRecord, finalItem))
    }

    @Transaction
    suspend fun executeInventoryBatchMutationTransaction(
        updatedItem: InventoryItem,
        updatedBatches: List<InventoryBatch>,
        ledgerEntry: InventoryLedgerEntry,
        outboxRecord: com.example.data.sync.SyncOutboxRecord,
        taskToUpdate: OperationTask? = null,
        taskOutboxRecord: com.example.data.sync.SyncOutboxRecord? = null,
        expectedBatchStocks: Map<String, Int> = emptyMap()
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
        if (existingItem.globalId.isBlank()) {
            throw IllegalArgumentException("Existing InventoryItem ${updatedItem.id} has no stable globalId")
        }
        if (updatedItem.globalId.isNotBlank() && updatedItem.globalId != existingItem.globalId) {
            throw IllegalArgumentException("Target InventoryItem global identity does not match the persisted parent")
        }
        val canonicalItemGlobalId = existingItem.globalId
        if (updatedBatches.isEmpty()) {
            throw IllegalArgumentException("No batches provided for physical inventory mutation")
        }
        if (expectedBatchStocks.isNotEmpty()) {
            val submittedIds = updatedBatches.map { it.globalId }.toSet()
            if (submittedIds != expectedBatchStocks.keys) {
                throw IllegalArgumentException("Batch count snapshot does not match the submitted batch mutation set")
            }
        }
        // Validate every batch-parent relationship before claiming a ledger idempotency key
        // or writing any inventory/outbox state. A nonblank mismatch is never repaired by
        // falling back to the local numeric ID.
        for (batch in updatedBatches) {
            if (batch.id < 0) {
                throw IllegalArgumentException("Batch ID cannot be negative")
            }
            if (batch.inventoryItemId != 0 && batch.inventoryItemId != updatedItem.id) {
                throw IllegalArgumentException("Batch local parent ID does not match target InventoryItem")
            }
            if (batch.inventoryItemGlobalId.isNotBlank() && batch.inventoryItemGlobalId != canonicalItemGlobalId) {
                throw IllegalArgumentException("Batch global parent identity does not match target InventoryItem")
            }
            if (batch.branchId.isNotBlank() && batch.branchId != updatedItem.branchId) {
                throw IllegalArgumentException("Batch branchId does not match target InventoryItem branch")
            }
            if (batch.id > 0) {
                val persistedBatch = getBatchByIdAndBranchDirect(batch.id, updatedItem.branchId)
                    ?: throw IllegalArgumentException("Batch ${batch.id} does not exist in target branch")
                if (batch.inventoryItemId != updatedItem.id ||
                    persistedBatch.inventoryItemId != updatedItem.id ||
                    (persistedBatch.inventoryItemGlobalId.isNotBlank() &&
                        persistedBatch.inventoryItemGlobalId != canonicalItemGlobalId)
                ) {
                    throw IllegalArgumentException("Persisted batch parent identity does not match target InventoryItem")
                }
                if (batch.globalId.isNotBlank() && batch.globalId != persistedBatch.globalId) {
                    throw IllegalArgumentException("Batch global identity does not match persisted batch")
                }
                if (persistedBatch.globalId.isBlank()) {
                    throw IllegalArgumentException("Persisted batch has no stable global identity")
                }
                val expectedStock = expectedBatchStocks[persistedBatch.globalId]
                if (expectedStock != null && persistedBatch.stockQuantity != expectedStock) {
                    throw IllegalStateException("Batch ${persistedBatch.batchNumber} changed during physical counting (expected $expectedStock, current ${persistedBatch.stockQuantity}). Refresh the count and retry.")
                }
            }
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
            val persistedBatch = if (batch.id > 0) {
                getBatchByIdAndBranchDirect(batch.id, updatedItem.branchId)
                    ?: throw IllegalArgumentException("Batch ${batch.id} does not exist in branch ${updatedItem.branchId}")
            } else {
                null
            }
            val batchGlobalId = when {
                batch.globalId.isNotBlank() -> batch.globalId
                persistedBatch?.globalId?.isNotBlank() == true -> persistedBatch.globalId
                batch.id > 0 -> throw IllegalArgumentException("Existing batch ${batch.id} has no stable global identity")
                else -> java.util.UUID.randomUUID().toString()
            }
            val batchToPersist = batch.copy(
                inventoryItemGlobalId = canonicalItemGlobalId,
                branchId = batchBranchId,
                version = nextVersion,
                updatedAt = now,
                originatingUserUid = batchUserUid,
                globalId = batchGlobalId
            )
            val persistedBatchId: Int
            if (batch.id != 0) {
                if (batch.inventoryItemId != updatedItem.id) {
                    throw IllegalArgumentException("Existing batch ${batch.id} has inventoryItemId ${batch.inventoryItemId} which does not match target item ${updatedItem.id}")
                }
                updateInventoryBatch(batchToPersist)
                persistedBatchId = batch.id
            } else {
                persistedBatchId = insertInventoryBatch(batchToPersist.copy(inventoryItemId = updatedItem.id)).toInt()
            }

            val batchPayload = mapOf(
                "id" to persistedBatchId,
                "inventoryItemId" to updatedItem.id,
                "inventoryItemGlobalId" to batchToPersist.inventoryItemGlobalId,
                "batchNumber" to batchToPersist.batchNumber,
                "stockQuantity" to batchToPersist.stockQuantity,
                "expiryDate" to batchToPersist.expiryDate,
                "price" to batchToPersist.price,
                "costPrice" to batchToPersist.costPrice,
                "supplier" to batchToPersist.supplier,
                "receivedAt" to batchToPersist.receivedAt,
                "dateReceived" to batchToPersist.dateReceived,
                "branchId" to updatedItem.branchId,
                "originatingUserUid" to batchToPersist.originatingUserUid,
                "globalId" to batchToPersist.globalId,
                "status" to batchToPersist.status,
                "version" to batchToPersist.version,
                "updatedAt" to batchToPersist.updatedAt
            )
            insertOutboxRecord(
                com.example.data.sync.SyncOutboxRecord(
                    branchId = updatedItem.branchId,
                    entityType = "INVENTORY_BATCH",
                    entityId = batchToPersist.globalId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(batchPayload).toString(),
                    clientTransactionId = outboxRecord.clientTransactionId,
                    originatingUserUid = batchToPersist.originatingUserUid
                )
            )
        }
        val allAuthoritativeBatches = getBatchesForItemAndBranchDirect(updatedItem.id, updatedItem.branchId)
        val activeBatches = allAuthoritativeBatches.filter { it.status == BatchStatus.ACTIVE && InventoryExpiryRules.isSaleable(it.expiryDate, now) }
        val calculatedTotalStock = activeBatches.sumOf { it.stockQuantity }
        if (calculatedTotalStock < 0) {
            throw IllegalArgumentException("Item stockQuantity cannot be negative: $calculatedTotalStock")
        }
        val finalItem = updatedItem.copy(
            stockQuantity = calculatedTotalStock,
            globalId = canonicalItemGlobalId
        )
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
        insertOutboxRecord(normalizeInventoryOutboxRecord(authoritativeOutboxRecord, finalItem))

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

        val canonicalItemGlobalId = inventoryItem.globalId.ifBlank { java.util.UUID.randomUUID().toString() }
        val canonicalInventoryItem = if (inventoryItem.globalId == canonicalItemGlobalId) {
            inventoryItem
        } else {
            inventoryItem.copy(globalId = canonicalItemGlobalId).also { updateInventoryItem(it) }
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
            inventoryItemGlobalId = canonicalInventoryItem.globalId,
            inventoryItemId = canonicalInventoryItem.id,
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

        // 2. Authoritative Aggregate Calculation strictly by Inventory Engine (ACTIVE and saleable expiry)
        val allBatches = getBatchesForItemAndBranchDirect(inventoryItem.id, branchId)
        val activeBatches = allBatches.filter { it.status == BatchStatus.ACTIVE && InventoryExpiryRules.isSaleable(it.expiryDate, now) }
        val calculatedTotalStock = activeBatches.sumOf { it.stockQuantity }
        if (calculatedTotalStock < 0) {
            throw IllegalArgumentException("Calculated stockQuantity cannot be negative: $calculatedTotalStock")
        }
        val updatedItem = canonicalInventoryItem.copy(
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
        if (inventoryItem.globalId.isBlank()) {
            throw IllegalArgumentException("Supplier return parent inventory item has no stable global identity")
        }
        if (batch.inventoryItemGlobalId.isNotBlank() && batch.inventoryItemGlobalId != inventoryItem.globalId) {
            throw IllegalArgumentException("Supplier return batch parent global identity does not match its parent")
        }

        val now = System.currentTimeMillis()
        val newBatchStock = batch.stockQuantity - returnQuantity
        val newBatchStatus = if (newBatchStock == 0) BatchStatus.DEPLETED else batch.status
        val updatedBatch = batch.copy(
            inventoryItemGlobalId = inventoryItem.globalId,
            stockQuantity = newBatchStock,
            status = newBatchStatus,
            updatedAt = now,
            version = batch.version + 1L,
            originatingUserUid = userUid
        )
        updateInventoryBatch(updatedBatch)

        val allBatches = getBatchesForItemAndBranchDirect(inventoryItem.id, branchId)
        val activeBatches = allBatches.filter { it.status == BatchStatus.ACTIVE && InventoryExpiryRules.isSaleable(it.expiryDate, now) }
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

        if (parentItem.globalId.isBlank()) {
            throw IllegalArgumentException("Quarantine parent inventory item has no stable global identity")
        }
        if (targetBatch.inventoryItemGlobalId.isNotBlank() &&
            targetBatch.inventoryItemGlobalId != parentItem.globalId
        ) {
            throw IllegalArgumentException("Quarantine batch parent global identity does not match target inventory item")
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
            // A duplicate idempotency claim is only a successful replay when the
            // original transaction's batch, aggregate and outboxes are already
            // committed. This transaction has resolved an ACTIVE target batch,
            // so treating the duplicate claim as success would mark the task
            // complete while skipping the physical mutation and its outboxes.
            // Fail closed and let Room roll back rather than create a false success.
            throw IllegalStateException(
                "Quarantine claim already exists while target batch ${targetBatch.id} is ACTIVE; refusing an incomplete replay"
            )
        }

        // 6. Apply QUARANTINED state
        val nextVersion = if (targetBatch.version <= 0L) 1L else targetBatch.version + 1L
        val quarantinedBatch = targetBatch.copy(
            status = BatchStatus.QUARANTINED,
            version = nextVersion,
            updatedAt = now
        )
        val batchGlobalId = quarantinedBatch.globalId.ifBlank { java.util.UUID.randomUUID().toString() }
        val batchToSync = quarantinedBatch.copy(
            globalId = batchGlobalId,
            inventoryItemGlobalId = parentItem.globalId,
            originatingUserUid = actorUid
        )
        // Persist the authoritative status/version mutation even when lineage metadata
        // was already complete. Equality here does not mean the database row is updated:
        // quarantinedBatch was copied from targetBatch and must always be written.
        updateInventoryBatch(batchToSync)
        val batchMap: Map<String, Any> = mapOf(
            "id" to batchToSync.id,
            "inventoryItemId" to batchToSync.inventoryItemId,
            "inventoryItemGlobalId" to batchToSync.inventoryItemGlobalId,
            "batchNumber" to batchToSync.batchNumber,
            "stockQuantity" to batchToSync.stockQuantity,
            "expiryDate" to batchToSync.expiryDate,
            "price" to batchToSync.price,
            "costPrice" to batchToSync.costPrice,
            "supplier" to batchToSync.supplier,
            "receivedAt" to batchToSync.receivedAt,
            "dateReceived" to batchToSync.dateReceived,
            "branchId" to branchId,
            "originatingUserUid" to actorUid,
            "globalId" to batchToSync.globalId,
            "status" to batchToSync.status,
            "version" to batchToSync.version,
            "updatedAt" to batchToSync.updatedAt
        )
        insertOutboxRecord(
            com.example.data.sync.SyncOutboxRecord(
                branchId = branchId,
                entityType = "INVENTORY_BATCH",
                entityId = batchToSync.globalId,
                operationType = "UPSERT",
                payloadJson = org.json.JSONObject(batchMap).toString(),
                clientTransactionId = quarantineRefId,
                originatingUserUid = actorUid
            )
        )

        // 7. Query database for authoritative post-mutation batch set
        val allAuthoritativeBatches = getBatchesForItemAndBranchDirect(targetItemId, branchId)
        val activeBatches = allAuthoritativeBatches.filter { it.status == BatchStatus.ACTIVE && InventoryExpiryRules.isSaleable(it.expiryDate, now) }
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
            "globalId" to finalItem.globalId,
            "remoteDocumentId" to "${finalItem.branchId}_${finalItem.id}",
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
        insertOutboxRecord(normalizeInventoryOutboxRecord(invOutbox, finalItem))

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
        if (initialBatch.branchId.isNotBlank() && initialBatch.branchId != item.branchId) {
            throw IllegalArgumentException("Initial batch branchId does not match new inventory item branchId")
        }
        if (initialBatch.inventoryItemGlobalId.isNotBlank() &&
            initialBatch.inventoryItemGlobalId != item.globalId
        ) {
            throw IllegalArgumentException("Initial batch parent global identity does not match new inventory item")
        }
        if (initialBatch.stockQuantity < 0) {
            throw IllegalArgumentException("Initial batch stockQuantity cannot be negative: ${initialBatch.stockQuantity}")
        }
        val itemToInsert = item.copy(
            stockQuantity = initialBatch.stockQuantity,
            globalId = item.globalId.ifBlank { java.util.UUID.randomUUID().toString() }
        )
        val itemId = insertInventoryItem(itemToInsert)
        val now = System.currentTimeMillis()
        val batchToInsert = initialBatch.copy(
            inventoryItemId = itemId.toInt(),
            inventoryItemGlobalId = itemToInsert.globalId,
            branchId = if (initialBatch.branchId.isBlank()) item.branchId else initialBatch.branchId,
            originatingUserUid = if (initialBatch.originatingUserUid.isBlank()) outboxRecord.originatingUserUid else initialBatch.originatingUserUid,
            version = if (initialBatch.version <= 0L) 1L else initialBatch.version,
            updatedAt = now,
            globalId = if (initialBatch.globalId.isBlank()) java.util.UUID.randomUUID().toString() else initialBatch.globalId
        )
        val batchId = insertInventoryBatch(batchToInsert)
        val createdBatch = batchToInsert.copy(id = batchId.toInt())

        // The initial intake creates a real physical batch as part of the same
        // Room transaction. Persist a batch-specific durable outbox record too;
        // otherwise the item aggregate can reach Firestore while its batch lineage
        // remains local-only.
        val batchPayload = mapOf(
            "id" to createdBatch.id,
            "inventoryItemId" to createdBatch.inventoryItemId,
            "inventoryItemGlobalId" to createdBatch.inventoryItemGlobalId,
            "batchNumber" to createdBatch.batchNumber,
            "stockQuantity" to createdBatch.stockQuantity,
            "expiryDate" to createdBatch.expiryDate,
            "price" to createdBatch.price,
            "costPrice" to createdBatch.costPrice,
            "supplier" to createdBatch.supplier,
            "receivedAt" to createdBatch.receivedAt,
            "dateReceived" to createdBatch.dateReceived,
            "branchId" to createdBatch.branchId,
            "originatingUserUid" to createdBatch.originatingUserUid,
            "globalId" to createdBatch.globalId,
            "status" to createdBatch.status,
            "version" to createdBatch.version,
            "updatedAt" to createdBatch.updatedAt,
            "entityType" to "INVENTORY_BATCH"
        )
        insertOutboxRecord(
            com.example.data.sync.SyncOutboxRecord(
                branchId = createdBatch.branchId,
                entityType = "INVENTORY_BATCH",
                entityId = createdBatch.globalId,
                operationType = "UPSERT",
                payloadJson = org.json.JSONObject(batchPayload).toString(),
                clientTransactionId = outboxRecord.clientTransactionId,
                originatingUserUid = createdBatch.originatingUserUid
            )
        )

        val ledgerToInsert = ledgerEntry.copy(
            inventoryItemId = itemId.toInt(),
            branchId = if (ledgerEntry.branchId.isBlank()) item.branchId else ledgerEntry.branchId
        )
        insertInventoryLedgerEntry(ledgerToInsert)
        
        val jsonObj = org.json.JSONObject(outboxRecord.payloadJson)
        jsonObj.put("id", itemId)
        jsonObj.put("stockQuantity", initialBatch.stockQuantity)
        val updatedOutbox = normalizeInventoryOutboxRecord(
            outboxRecord.copy(payloadJson = jsonObj.toString()),
            itemToInsert.copy(id = itemId.toInt())
        )
        insertOutboxRecord(updatedOutbox)
        return itemId
    }

    @Transaction
    suspend fun insertInventoryBatchAndOutbox(batch: InventoryBatch, outbox: com.example.data.sync.SyncOutboxRecord): Long {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        val parentItem = getInventoryItemById(batch.inventoryItemId)
            ?: throw IllegalArgumentException("Cannot create batch: parent inventory item does not exist")
        if (parentItem.branchId.isBlank() || parentItem.branchId != outbox.branchId) {
            throw IllegalArgumentException("Batch outbox branch does not match parent inventory item branch")
        }
        if (batch.branchId.isNotBlank() && batch.branchId != parentItem.branchId) {
            throw IllegalArgumentException("Batch branch does not match parent inventory item branch")
        }
        if (batch.inventoryItemGlobalId.isNotBlank() && batch.inventoryItemGlobalId != parentItem.globalId) {
            throw IllegalArgumentException("Batch parent global identity does not match persisted parent inventory item")
        }
        if (parentItem.globalId.isBlank()) {
            throw IllegalArgumentException("Cannot create batch: parent inventory item has no stable global identity")
        }
        val now = System.currentTimeMillis()
        val parentGlobalId = parentItem.globalId
        val globalIdToUse = if (batch.globalId.isNotBlank()) batch.globalId else java.util.UUID.randomUUID().toString()
        val batchToInsert = batch.copy(
            inventoryItemGlobalId = parentGlobalId,
            branchId = parentItem.branchId,
            originatingUserUid = if (batch.originatingUserUid.isBlank()) outbox.originatingUserUid else batch.originatingUserUid,
            version = if (batch.version <= 0L) 1L else batch.version,
            updatedAt = if (batch.updatedAt <= 0L) now else batch.updatedAt,
            globalId = globalIdToUse
        )
        val id = insertInventoryBatch(batchToInsert)
        val jsonObj = if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson) else org.json.JSONObject()
        jsonObj.put("id", id.toInt())
        jsonObj.put("inventoryItemGlobalId", batchToInsert.inventoryItemGlobalId)
        jsonObj.put("version", batchToInsert.version)
        jsonObj.put("globalId", batchToInsert.globalId)
        val updatedOutbox = outbox.copy(
            entityId = batchToInsert.globalId,
            payloadJson = jsonObj.toString()
        )
        insertOutboxRecord(updatedOutbox)
        return id
    }

    @Transaction
    suspend fun updateInventoryBatchAndOutbox(batch: InventoryBatch, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        val requestedBranchId = batch.branchId.ifBlank { outbox.branchId }
        if (requestedBranchId != outbox.branchId) {
            throw IllegalArgumentException("Batch update outbox branch does not match batch branch")
        }
        val existingInRoom = (if (batch.id > 0) {
            getBatchById(batch.id)
        } else if (batch.globalId.isNotBlank()) {
            getBatchByBranchAndGlobalId(requestedBranchId, batch.globalId)
        } else {
            null
        }) ?: throw IllegalArgumentException("Cannot update a batch that does not exist")
        if (existingInRoom.branchId != requestedBranchId) {
            throw IllegalArgumentException("Existing batch branch does not match update branch")
        }
        if (batch.globalId.isNotBlank() && batch.globalId != existingInRoom.globalId) {
            throw IllegalArgumentException("Batch global identity does not match persisted batch")
        }
        if (batch.inventoryItemId != existingInRoom.inventoryItemId) {
            throw IllegalArgumentException("Batch local parent identity cannot be changed during update")
        }
        val parentItem = getInventoryItemById(existingInRoom.inventoryItemId)
            ?: throw IllegalArgumentException("Batch parent inventory item does not exist")
        if (parentItem.branchId != existingInRoom.branchId || parentItem.globalId.isBlank()) {
            throw IllegalArgumentException("Batch parent inventory item lineage is invalid")
        }
        if (existingInRoom.inventoryItemGlobalId.isNotBlank() &&
            existingInRoom.inventoryItemGlobalId != parentItem.globalId
        ) {
            throw IllegalArgumentException("Persisted batch parent global identity does not match its parent")
        }
        if (batch.inventoryItemGlobalId.isNotBlank() &&
            batch.inventoryItemGlobalId != parentItem.globalId
        ) {
            throw IllegalArgumentException("Batch parent global identity does not match persisted parent inventory item")
        }
        val now = System.currentTimeMillis()
        val nextVersion = existingInRoom.version + 1L
        val batchToUpdate = batch.copy(
            id = existingInRoom.id,
            inventoryItemGlobalId = parentItem.globalId,
            branchId = existingInRoom.branchId,
            originatingUserUid = if (batch.originatingUserUid.isBlank()) outbox.originatingUserUid else batch.originatingUserUid,
            version = nextVersion,
            updatedAt = now,
            globalId = existingInRoom.globalId
        )
        val jsonObj = if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson) else org.json.JSONObject()
        jsonObj.put("id", batchToUpdate.id)
        jsonObj.put("inventoryItemGlobalId", batchToUpdate.inventoryItemGlobalId)
        jsonObj.put("version", batchToUpdate.version)
        jsonObj.put("globalId", batchToUpdate.globalId)
        jsonObj.put("inventoryItemId", batchToUpdate.inventoryItemId)
        jsonObj.put("branchId", batchToUpdate.branchId)
        val updatedOutbox = outbox.copy(
            entityId = batchToUpdate.globalId,
            payloadJson = jsonObj.toString()
        )
        updateInventoryBatch(batchToUpdate)
        insertOutboxRecord(updatedOutbox)
    }

    @Transaction
    suspend fun deleteInventoryBatchAndOutbox(batch: InventoryBatch, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        val existingInRoom = if (batch.id > 0) getBatchById(batch.id) else null
        val globalIdToUse = when {
            batch.globalId.isNotBlank() -> batch.globalId
            existingInRoom?.globalId?.isNotBlank() == true -> existingInRoom.globalId
            else -> throw IllegalArgumentException("Cannot delete batch with blank globalId")
        }
        val jsonObj = if (outbox.payloadJson.isNotBlank()) org.json.JSONObject(outbox.payloadJson) else org.json.JSONObject()
        jsonObj.put("id", batch.id)
        jsonObj.put("globalId", globalIdToUse)
        deleteInventoryBatch(batch)
        insertOutboxRecord(outbox.copy(
            entityId = globalIdToUse,
            payloadJson = jsonObj.toString()
        ))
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
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) {
            throw IllegalArgumentException("Outbox lineage missing")
        }
        val clientTransactionId = customer.clientTransactionId.ifBlank { outbox.clientTransactionId }
        require(clientTransactionId.isNotBlank()) { "Customer clientTransactionId cannot be blank" }
        val canonicalCustomer = if (customer.clientTransactionId == clientTransactionId) customer else customer.copy(clientTransactionId = clientTransactionId)
        val canonicalOutbox = outbox.copy(clientTransactionId = clientTransactionId)
        return executeCustomerUpsertTransaction(
            customer = canonicalCustomer,
            branchId = canonicalCustomer.branchId,
            userUid = canonicalCustomer.originatingUserUid,
            clientTransactionId = clientTransactionId,
            outboxRecord = canonicalOutbox
        )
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
        require(outbox.branchId.isNotBlank() && outbox.originatingUserUid.isNotBlank()) { "Outbox lineage missing" }
        require(outbox.entityType == "CUSTOMER_MEDICATION" && outbox.operationType == "UPSERT") {
            "Medication insert requires a CUSTOMER_MEDICATION UPSERT outbox record"
        }
        require(medication.globalId.isNotBlank()) { "Customer medication globalId is required" }
        require(medication.branchId == outbox.branchId && medication.originatingUserUid == outbox.originatingUserUid) {
            "Medication insert lineage mismatch"
        }
        val localCustomer = getCustomerById(medication.customerId)
            ?: throw IllegalArgumentException("Customer ${medication.customerId} does not exist")
        val normalized = medication.copy(customerGlobalId = localCustomer.globalId)
        val payload = org.json.JSONObject(outbox.payloadJson)
            .put("id", normalized.id)
            .put("globalId", normalized.globalId)
            .put("clientTransactionId", normalized.clientTransactionId)
            .put("customerId", normalized.customerId)
            .put("customerGlobalId", normalized.customerGlobalId)
            .put("branchId", normalized.branchId)
            .put("originatingUserUid", normalized.originatingUserUid)
            .put("version", normalized.version)
        val id = insertCustomerMedication(normalized)
        payload.put("id", id)
        insertOutboxRecord(
            outbox.copy(
                entityId = normalized.globalId,
                clientTransactionId = normalized.clientTransactionId.ifBlank { outbox.clientTransactionId },
                payloadJson = payload.toString()
            )
        )
        return id
    }

    @Transaction
    suspend fun updateCustomerMedicationAndOutbox(medication: CustomerMedication, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        require(outbox.entityType == "CUSTOMER_MEDICATION" && outbox.operationType == "UPSERT") {
            "Medication update requires a CUSTOMER_MEDICATION UPSERT outbox record"
        }
        require(medication.globalId.isNotBlank()) { "Customer medication globalId is required" }
        val localCustomer = getCustomerById(medication.customerId)
            ?: throw IllegalArgumentException("Customer ${medication.customerId} does not exist")
        require(medication.branchId == outbox.branchId && medication.originatingUserUid == outbox.originatingUserUid) {
            "Medication update lineage mismatch"
        }
        val normalized = medication.copy(customerGlobalId = localCustomer.globalId)
        val payload = org.json.JSONObject(outbox.payloadJson)
            .put("id", normalized.id)
            .put("globalId", normalized.globalId)
            .put("clientTransactionId", normalized.clientTransactionId)
            .put("customerId", normalized.customerId)
            .put("customerGlobalId", normalized.customerGlobalId)
            .put("inventoryItemId", normalized.inventoryItemId)
            .put("canonicalProductId", normalized.canonicalProductId)
            .put("medicationName", normalized.medicationName)
            .put("customDosage", normalized.customDosage)
            .put("cost", normalized.cost)
            .put("cycleDays", normalized.cycleDays)
            .put("nextRefillDate", normalized.nextRefillDate)
            .put("dateAdded", normalized.dateAdded)
            .put("branchId", normalized.branchId)
            .put("originatingUserUid", normalized.originatingUserUid)
            .put("version", normalized.version)
        updateCustomerMedication(normalized)
        insertOutboxRecord(outbox.copy(entityId = normalized.globalId, payloadJson = payload.toString()))
    }

    @Transaction
    suspend fun deleteCustomerMedicationAndOutbox(medication: CustomerMedication, outbox: com.example.data.sync.SyncOutboxRecord) {
        require(outbox.branchId.isNotBlank() && outbox.originatingUserUid.isNotBlank()) { "Outbox lineage missing" }
        require(outbox.entityType == "CUSTOMER_MEDICATION" && outbox.operationType == "DELETE") {
            "Medication delete requires a CUSTOMER_MEDICATION DELETE outbox record"
        }
        require(medication.globalId.isNotBlank()) { "Customer medication globalId is required for deletion" }
        require(medication.branchId == outbox.branchId && medication.originatingUserUid == outbox.originatingUserUid) {
            "Medication delete lineage mismatch"
        }
        val payload = org.json.JSONObject(outbox.payloadJson)
            .put("globalId", medication.globalId)
            .put("customerGlobalId", medication.customerGlobalId)
            .put("branchId", medication.branchId)
            .put("originatingUserUid", medication.originatingUserUid)
        deleteCustomerMedication(medication)
        insertOutboxRecord(outbox.copy(entityId = medication.globalId, payloadJson = payload.toString()))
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
    suspend fun importCanonicalProductsTransaction(
        items: List<InventoryItem>,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord>
    ): List<Long> {
        if (items.size != outboxRecords.size) throw IllegalArgumentException("Canonical import items/outbox size mismatch")
        val insertedIds = mutableListOf<Long>()
        items.zip(outboxRecords).forEach { (item, outbox) ->
            if (item.branchId.isBlank() || item.originatingUserUid.isBlank()) throw IllegalArgumentException("Canonical import item lineage missing")
            if (item.canonicalProductId.isBlank()) throw IllegalArgumentException("Canonical import requires canonicalProductId")
            if (outbox.entityType != "INVENTORY" || outbox.branchId != item.branchId || outbox.originatingUserUid != item.originatingUserUid) {
                throw IllegalArgumentException("Canonical import outbox lineage does not match item")
            }
            if (getInventoryItemByCanonicalProductIdAndBranch(item.canonicalProductId, item.branchId) != null) return@forEach
            val persisted = item.copy(stockQuantity = 0, expiryDate = 0L, batchNumber = "", price = 0.0, globalId = item.globalId.ifBlank { java.util.UUID.randomUUID().toString() })
            val id = insertInventoryItem(persisted)
            insertOutboxRecord(normalizeInventoryOutboxRecord(outbox, persisted.copy(id = id.toInt())))
            insertedIds += id
        }
        return insertedIds
    }

    @Transaction
    suspend fun insertInventoryItemAndOutbox(item: InventoryItem, outbox: com.example.data.sync.SyncOutboxRecord): Long {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        val itemToInsert = item.copy(
            globalId = item.globalId.ifBlank { java.util.UUID.randomUUID().toString() }
        )
        val id = insertInventoryItem(itemToInsert)
        insertOutboxRecord(
            normalizeInventoryOutboxRecord(
                outbox,
                itemToInsert.copy(id = id.toInt())
            )
        )
        return id
    }

    /**
     * Atomically commits a price verification: inventory price, inventory outbox,
     * completed operational task, and task outbox are one local transaction.
     *
     * Both current rows are re-read inside the transaction so a stale screen or
     * concurrent verification cannot silently overwrite a completed task or a
     * different inventory identity.
     */
    @Transaction
    suspend fun updateInventoryPriceAndTaskWithOutboxes(
        item: InventoryItem,
        inventoryOutbox: com.example.data.sync.SyncOutboxRecord,
        task: OperationTask,
        taskOutbox: com.example.data.sync.SyncOutboxRecord
    ) {
        require(item.id > 0 && item.branchId.isNotBlank() && item.globalId.isNotBlank()) {
            "Price verification inventory identity is incomplete"
        }
        require(item.price.isFinite() && item.price > 0.0) {
            "Price verification requires a valid positive selling price"
        }
        require(item.originatingUserUid.isNotBlank()) {
            "Price verification inventory lineage is missing"
        }
        require(inventoryOutbox.entityType == "INVENTORY" &&
            inventoryOutbox.branchId == item.branchId &&
            inventoryOutbox.originatingUserUid == item.originatingUserUid &&
            inventoryOutbox.operationType == "UPSERT" &&
            inventoryOutbox.payloadJson.isNotBlank()
        ) { "Price verification inventory outbox identity is invalid" }

        require(task.id > 0 && task.taskType == "PRICE_VERIFICATION" &&
            task.isCompleted && task.branchId == item.branchId && task.originatingUserUid.isNotBlank()
        ) { "Price verification task identity or completion state is invalid" }
        require(task.inventoryItemId == item.id || task.inventoryItemGlobalId == item.globalId) {
            "Price verification task is not linked to the target inventory item"
        }
        require(task.inventoryItemId == null || task.inventoryItemId == item.id) {
            "Price verification task points to a different inventory item"
        }
        require(task.inventoryItemGlobalId.isNullOrBlank() || task.inventoryItemGlobalId == item.globalId) {
            "Price verification task points to a different inventory global identity"
        }
        require(taskOutbox.entityType == "TASK" &&
            taskOutbox.entityId == task.id.toString() &&
            taskOutbox.branchId == task.branchId &&
            taskOutbox.originatingUserUid == task.originatingUserUid &&
            taskOutbox.operationType == "UPSERT" &&
            taskOutbox.payloadJson.isNotBlank()
        ) { "Price verification task outbox identity is invalid" }
        require(inventoryOutbox.clientTransactionId.isNotBlank() &&
            inventoryOutbox.clientTransactionId == taskOutbox.clientTransactionId
        ) { "Price verification outboxes must share one transaction identity" }

        val inventoryPayload = org.json.JSONObject(inventoryOutbox.payloadJson)
        require(
            inventoryPayload.optInt("id", -1) == item.id &&
                inventoryPayload.optString("globalId") == item.globalId &&
                inventoryPayload.optString("branchId") == item.branchId &&
                inventoryPayload.optDouble("price", Double.NaN) == item.price
        ) { "Price verification inventory outbox payload does not match the committed item" }
        val taskPayload = org.json.JSONObject(taskOutbox.payloadJson)
        require(
            taskPayload.optInt("id", -1) == task.id &&
                taskPayload.optString("branchId") == task.branchId &&
                taskPayload.optBoolean("isCompleted", false)
        ) { "Price verification task outbox payload does not match the completed task" }

        val persistedItem = getInventoryItemByIdAndBranch(item.id, item.branchId)
            ?: throw IllegalStateException("Price verification inventory item no longer exists in this branch")
        require(persistedItem.globalId.isNotBlank() && persistedItem.globalId == item.globalId) {
            "Price verification inventory identity changed; refresh and retry"
        }

        val persistedTask = getOperationTaskById(task.id)
            ?: throw IllegalStateException("Price verification task no longer exists")
        require(persistedTask.branchId == task.branchId &&
            persistedTask.taskType == "PRICE_VERIFICATION" &&
            persistedTask.originatingUserUid == task.originatingUserUid
        ) { "Price verification task lineage changed; refresh and retry" }
        require(
            persistedTask.inventoryItemId == task.inventoryItemId &&
                persistedTask.inventoryItemGlobalId == task.inventoryItemGlobalId &&
                (persistedTask.inventoryItemId == item.id ||
                    persistedTask.inventoryItemGlobalId == item.globalId)
        ) { "Persisted price verification task is not linked to the target inventory item" }
        require(!persistedTask.isCompleted) {
            "Price verification task has already been completed"
        }
        require(persistedTask.taskGlobalId.isBlank() || task.taskGlobalId == persistedTask.taskGlobalId) {
            "Price verification task identity changed; refresh and retry"
        }

        updateInventoryItem(item)
        insertOutboxRecord(normalizeInventoryOutboxRecord(inventoryOutbox, item))
        updateOperationTask(task)
        insertOutboxRecord(taskOutbox)
    }

    /**
     * Atomically commits a branch replenishment decision and its task completion.
     * The persisted rows are re-read in the transaction to reject stale screens/retries.
     */
    @Transaction
    suspend fun resolveReplenishmentDecisionWithOutboxes(
        item: InventoryItem,
        inventoryOutbox: com.example.data.sync.SyncOutboxRecord,
        task: OperationTask,
        taskOutbox: com.example.data.sync.SyncOutboxRecord
    ) {
        require(item.id > 0 && item.globalId.isNotBlank() && item.branchId.isNotBlank()) {
            "Replenishment inventory identity is incomplete"
        }
        require(item.originatingUserUid.isNotBlank()) {
            "Replenishment inventory lineage is missing"
        }
        require(item.replenishmentIntent in setOf("ACTIVE", "DO_NOT_RESTOCK", "SEASONAL")) {
            "Replenishment intent is invalid"
        }
        require(task.id > 0 && task.taskType == "RESTOCK_DECISION" &&
            task.isCompleted && task.branchId == item.branchId &&
            task.originatingUserUid.isNotBlank()
        ) { "Replenishment task identity or completion state is invalid" }
        require(task.inventoryItemId == item.id ||
            task.inventoryItemGlobalId == item.globalId
        ) { "Replenishment task is not linked to the target inventory item" }
        require(task.inventoryItemId == null || task.inventoryItemId == item.id) {
            "Replenishment task points to a different inventory item"
        }
        require(task.inventoryItemGlobalId.isNullOrBlank() ||
            task.inventoryItemGlobalId == item.globalId
        ) { "Replenishment task points to a different inventory global identity" }

        require(inventoryOutbox.entityType == "INVENTORY" &&
            inventoryOutbox.branchId == item.branchId &&
            inventoryOutbox.originatingUserUid == item.originatingUserUid &&
            inventoryOutbox.operationType == "UPSERT" &&
            inventoryOutbox.payloadJson.isNotBlank()
        ) { "Replenishment inventory outbox identity is invalid" }
        require(taskOutbox.entityType == "TASK" &&
            taskOutbox.entityId == task.id.toString() &&
            taskOutbox.branchId == task.branchId &&
            taskOutbox.originatingUserUid == task.originatingUserUid &&
            taskOutbox.operationType == "UPSERT" &&
            taskOutbox.payloadJson.isNotBlank()
        ) { "Replenishment task outbox identity is invalid" }
        require(inventoryOutbox.clientTransactionId.isNotBlank() &&
            inventoryOutbox.clientTransactionId == taskOutbox.clientTransactionId
        ) { "Replenishment outboxes must share one transaction identity" }

        val inventoryPayload = org.json.JSONObject(inventoryOutbox.payloadJson)
        require(
            inventoryPayload.optInt("id", -1) == item.id &&
                inventoryPayload.optString("globalId") == item.globalId &&
                inventoryPayload.optString("branchId") == item.branchId &&
                inventoryPayload.optString("replenishmentIntent") == item.replenishmentIntent
        ) { "Replenishment inventory outbox payload does not match the committed item" }
        val taskPayload = org.json.JSONObject(taskOutbox.payloadJson)
        require(
            taskPayload.optInt("id", -1) == task.id &&
                taskPayload.optString("branchId") == task.branchId &&
                taskPayload.optBoolean("isCompleted", false)
        ) { "Replenishment task outbox payload does not match the completed task" }

        val persistedItem = getInventoryItemByIdAndBranch(item.id, item.branchId)
            ?: throw IllegalStateException("Replenishment inventory item no longer exists in this branch")
        require(persistedItem.globalId == item.globalId) {
            "Replenishment inventory identity changed; refresh and retry"
        }
        val persistedTask = getOperationTaskById(task.id)
            ?: throw IllegalStateException("Replenishment decision task no longer exists")
        require(persistedTask.branchId == task.branchId &&
            persistedTask.taskType == "RESTOCK_DECISION" &&
            persistedTask.originatingUserUid == task.originatingUserUid
        ) { "Replenishment task lineage changed; refresh and retry" }
        require(
            persistedTask.inventoryItemId == task.inventoryItemId &&
                persistedTask.inventoryItemGlobalId == task.inventoryItemGlobalId &&
                (persistedTask.inventoryItemId == item.id ||
                    persistedTask.inventoryItemGlobalId == item.globalId)
        ) { "Persisted replenishment task is not linked to the target inventory item" }
        require(!persistedTask.isCompleted) {
            "Replenishment decision task has already been completed"
        }
        require(persistedTask.taskGlobalId.isBlank() ||
            task.taskGlobalId == persistedTask.taskGlobalId
        ) { "Replenishment task identity changed; refresh and retry" }

        updateInventoryItem(item)
        insertOutboxRecord(normalizeInventoryOutboxRecord(inventoryOutbox, item))
        updateOperationTask(task)
        insertOutboxRecord(taskOutbox)
    }

    @Transaction
    suspend fun updateInventoryItemAndOutbox(item: InventoryItem, outbox: com.example.data.sync.SyncOutboxRecord) {
        if (outbox.branchId.isBlank() || outbox.originatingUserUid.isBlank()) throw IllegalArgumentException("Outbox lineage missing")
        val existing = getInventoryItemById(item.id)
        val itemToUpdate = item.copy(
            globalId = item.globalId.ifBlank {
                existing?.globalId?.takeIf { it.isNotBlank() } ?: java.util.UUID.randomUUID().toString()
            }
        )
        updateInventoryItem(itemToUpdate)
        insertOutboxRecord(normalizeInventoryOutboxRecord(outbox, itemToUpdate))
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
        deleteInventoryItem(existingItem)
        insertOutboxRecord(normalizeInventoryOutboxRecord(outbox, existingItem))
    }

    @Transaction
    suspend fun deleteInventoryItemsBulkTransaction(
        items: List<InventoryItem>,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord>
    ) {
        if (items.size != outboxRecords.size) throw IllegalArgumentException("Bulk deletion items/outbox size mismatch")
        items.zip(outboxRecords).forEach { (item, outbox) -> executeInventoryItemDeletionTransaction(item, outbox) }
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

        if (incomingBatch.inventoryItemGlobalId.isBlank()) {
            throw IllegalArgumentException(
                "Remote batch ${incomingBatch.globalId} has no stable parent global identity; " +
                    "numeric Room IDs are device-local and cannot establish a cross-device parent"
            )
        }

        val parentItem = getInventoryItemByGlobalIdAndBranch(
            incomingBatch.inventoryItemGlobalId,
            incomingBatch.branchId
        ) ?: throw IllegalArgumentException(
            "Parent inventory item cannot be resolved for remote batch ${incomingBatch.globalId}; " +
                "parentGlobalId=${incomingBatch.inventoryItemGlobalId}"
        )

        if (incomingBatch.inventoryItemGlobalId.isNotBlank() &&
            parentItem.globalId != incomingBatch.inventoryItemGlobalId
        ) {
            throw IllegalArgumentException(
                "Parent global identity mismatch for remote batch ${incomingBatch.globalId}: " +
                    "resolved ${parentItem.globalId}, expected ${incomingBatch.inventoryItemGlobalId}"
            )
        }

        val normalizedIncomingBatch = incomingBatch.copy(
            inventoryItemId = parentItem.id,
            inventoryItemGlobalId = parentItem.globalId
        )

        val localBatch = getBatchByBranchAndGlobalId(normalizedIncomingBatch.branchId, normalizedIncomingBatch.globalId)
        if (localBatch == null) {
            val batchToInsert = normalizedIncomingBatch.copy(
                id = 0,
                version = if (normalizedIncomingBatch.version <= 0L) 1L else normalizedIncomingBatch.version,
                updatedAt = if (normalizedIncomingBatch.updatedAt <= 0L) syncTime else normalizedIncomingBatch.updatedAt
            )
            insertInventoryBatch(batchToInsert)
        } else {
            if (
                localBatch.branchId != normalizedIncomingBatch.branchId ||
                localBatch.globalId != normalizedIncomingBatch.globalId ||
                localBatch.inventoryItemId != normalizedIncomingBatch.inventoryItemId ||
                (
                    localBatch.inventoryItemGlobalId.isNotBlank() &&
                        localBatch.inventoryItemGlobalId != normalizedIncomingBatch.inventoryItemGlobalId
                )
            ) {
                throw IllegalArgumentException("Conflicting remote batch identity for globalId ${normalizedIncomingBatch.globalId}")
            }

            // Rows created before migration 66->67 may have a blank parent
            // global identity. That blank is unassigned legacy state, not a
            // conflicting identity. Bind it to the authoritative parent now.
            val normalizedLocalBatch = if (localBatch.inventoryItemGlobalId.isBlank()) {
                localBatch.copy(
                    inventoryItemGlobalId = normalizedIncomingBatch.inventoryItemGlobalId
                ).also { updateInventoryBatch(it) }
            } else {
                localBatch
            }

            if (
                normalizedIncomingBatch.version > normalizedLocalBatch.version ||
                (normalizedIncomingBatch.version == normalizedLocalBatch.version &&
                    normalizedIncomingBatch.updatedAt > normalizedLocalBatch.updatedAt)
            ) {
                val batchToUpdate = normalizedIncomingBatch.copy(id = normalizedLocalBatch.id)
                updateInventoryBatch(batchToUpdate)
            } else if (normalizedIncomingBatch.version == normalizedLocalBatch.version) {
                reconcileStaleBatchOutboxes(
                    normalizedIncomingBatch.branchId,
                    normalizedIncomingBatch.globalId,
                    normalizedIncomingBatch,
                    syncTime
                )
                return false
            } else {
                return false
            }
        }

        reconcileStaleBatchOutboxes(
            normalizedIncomingBatch.branchId,
            normalizedIncomingBatch.globalId,
            normalizedIncomingBatch,
            syncTime
        )

        val now = System.currentTimeMillis()
        val allBatches = getBatchesForItemAndBranchDirect(
            normalizedIncomingBatch.inventoryItemId,
            normalizedIncomingBatch.branchId
        )
        val activeBatches = allBatches.filter {
            it.status == BatchStatus.ACTIVE &&
                InventoryExpiryRules.isSaleable(it.expiryDate, now)
        }
        val calculatedTotalStock = activeBatches.sumOf { it.stockQuantity }
        if (calculatedTotalStock < 0) {
            throw IllegalArgumentException("Calculated stockQuantity for parent item cannot be negative: $calculatedTotalStock")
        }
        updateInventoryItem(parentItem.copy(
            stockQuantity = calculatedTotalStock,
            lastUpdated = syncTime
        ))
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
        require(task.id > 0) { "Cannot update an operation task without a persisted ID" }
        requireTaskOutboxLineage(task, outbox, "UPSERT")
        val persisted = getOperationTaskById(task.id)
            ?: throw IllegalStateException("Operation task with ID " + task.id + " no longer exists; refresh before retrying")
        require(persisted.branchId == task.branchId &&
            persisted.originatingUserUid == task.originatingUserUid
        ) { "Operation task lineage changed; refusing cross-branch or cross-user update" }
        updateOperationTask(task)
        insertOutboxRecord(outbox)
    }

    @Transaction
    suspend fun deleteOperationTaskAndOutbox(task: OperationTask, outbox: com.example.data.sync.SyncOutboxRecord) {
        require(task.id > 0) { "Cannot delete an operation task without a persisted ID" }
        requireTaskOutboxLineage(task, outbox, "DELETE")
        val persisted = getOperationTaskById(task.id)
            ?: throw IllegalStateException("Operation task with ID " + task.id + " no longer exists; refresh before retrying")
        require(persisted.branchId == task.branchId &&
            persisted.originatingUserUid == task.originatingUserUid
        ) { "Operation task lineage changed; refusing cross-branch or cross-user deletion" }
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

    @Query("SELECT COUNT(*) FROM sync_outbox WHERE status = 'PENDING'")
    fun observePendingOutboxCount(): kotlinx.coroutines.flow.Flow<Int>

    @Query("SELECT * FROM sync_outbox WHERE status = 'PENDING' OR status = 'FAILED' OR (status = 'IN_PROGRESS' AND lastAttemptAt < :stuckThresholdMs) ORDER BY createdAt ASC")
    suspend fun getPendingOutboxRecords(stuckThresholdMs: Long = 0L): List<com.example.data.sync.SyncOutboxRecord>

    /**
     * Recover durable outbox records that were previously blocked by a transient
     * branch/session mismatch. Once the user is authenticated and operating the
     * same branch, these records are safe to return to the normal sync queue.
     */
    @Query("""
        SELECT * FROM sync_outbox
        WHERE status = 'BLOCKED'
          AND branchId = :branchId
          AND (
            errorMessage LIKE 'User % not authorized for branch %' OR
            errorMessage LIKE 'Current user % not authorized for record branch %' OR
            errorMessage LIKE 'Non-admin user % authorized branch is unknown or missing' OR
            errorMessage LIKE 'Terminal mismatch: pinned to %'
          )
        ORDER BY createdAt ASC
    """)
    suspend fun getRecoverableBlockedOutboxRecords(branchId: String): List<com.example.data.sync.SyncOutboxRecord>

    @Query("SELECT * FROM sync_outbox WHERE branchId = :branchId AND operationType = 'DELETE' AND status IN ('PENDING', 'IN_PROGRESS', 'FAILED', 'BLOCKED') ORDER BY createdAt ASC")
    suspend fun getPendingDeleteOutboxRecordsForBranch(branchId: String): List<com.example.data.sync.SyncOutboxRecord>

    @Query("SELECT * FROM sync_outbox WHERE branchId = :branchId ORDER BY createdAt ASC")
    fun getOutboxRecordsForBranch(branchId: String): Flow<List<com.example.data.sync.SyncOutboxRecord>>

    /**
     * Durable sync work that still requires attention.
     *
     * SYNCED records remain in the outbox as an audit trail and must never be
     * presented to the UI as queued work. FAILED/BLOCKED are retained here so
     * the UI can distinguish "waiting" from "needs attention".
     */
    @Query("""
        SELECT * FROM sync_outbox
        WHERE branchId = :branchId
          AND status IN ('PENDING', 'IN_PROGRESS', 'FAILED', 'BLOCKED')
        ORDER BY createdAt ASC
    """)
    fun getActionableOutboxRecordsForBranch(branchId: String): Flow<List<com.example.data.sync.SyncOutboxRecord>>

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

    @Query("""
        SELECT * FROM sync_outbox
        WHERE branchId = :branchId
          AND entityType = 'INVENTORY_BATCH'
          AND entityId = :globalId
          AND status IN ('PENDING', 'FAILED', 'IN_PROGRESS', 'BLOCKED')
    """)
    suspend fun getActiveBatchOutboxes(branchId: String, globalId: String): List<com.example.data.sync.SyncOutboxRecord>

    @Transaction
    suspend fun reconcileStaleBatchOutboxes(
        branchId: String,
        globalId: String,
        authoritativeBatch: InventoryBatch,
        syncTime: Long = System.currentTimeMillis()
    ) {
        if (branchId.isBlank() || globalId.isBlank()) return
        val activeOutboxes = getActiveBatchOutboxes(branchId, globalId)
        val localBatchInRoom = getBatchByBranchAndGlobalId(branchId, globalId)
        for (record in activeOutboxes) {
            val payloadObj = try {
                org.json.JSONObject(record.payloadJson)
            } catch (e: Exception) {
                null
            }
            val payloadVersion = (payloadObj?.opt("version") as? Number)?.toLong() ?: 1L

            val isStrictlyOlder = payloadVersion < authoritativeBatch.version
            val payloadConverged = payloadObj != null && isPayloadConvergedWithRemote(payloadObj, authoritativeBatch)
            val localRoomConverged = localBatchInRoom != null && isLocalBatchConvergedWithRemote(localBatchInRoom, authoritativeBatch)

            // Only mark SYNCED if the payload is strictly superseded by a higher remote version,
            // OR if the same-version payload or local Room state has fully converged with authoritative remote batch state.
            if (isStrictlyOlder || (payloadVersion == authoritativeBatch.version && (payloadConverged || localRoomConverged))) {
                updateOutboxRecord(
                    record.copy(
                        status = "SYNCED",
                        lastAttemptAt = syncTime,
                        errorMessage = null
                    )
                )
            }
        }
    }

    private fun isPayloadConvergedWithRemote(payloadObj: org.json.JSONObject, remote: InventoryBatch): Boolean {
        if (!payloadObj.has("inventoryItemId") ||
            !payloadObj.has("batchNumber") ||
            !payloadObj.has("stockQuantity") ||
            !payloadObj.has("expiryDate") ||
            !payloadObj.has("price") ||
            !payloadObj.has("costPrice") ||
            !payloadObj.has("status")
        ) {
            return false
        }

        val payloadItemId = payloadObj.optInt("inventoryItemId")
        if (payloadItemId != remote.inventoryItemId) return false

        val payloadBatchNumber = payloadObj.optString("batchNumber")
        if (payloadBatchNumber != remote.batchNumber) return false

        val payloadStock = payloadObj.optInt("stockQuantity")
        if (payloadStock != remote.stockQuantity) return false

        val payloadExpiry = payloadObj.optLong("expiryDate")
        if (payloadExpiry != remote.expiryDate) return false

        val payloadPrice = payloadObj.optDouble("price")
        if (payloadPrice.isNaN() || Math.abs(payloadPrice - remote.price) > 0.001) return false

        val payloadCostPrice = payloadObj.optDouble("costPrice")
        if (payloadCostPrice.isNaN() || Math.abs(payloadCostPrice - remote.costPrice) > 0.001) return false

        val payloadStatus = payloadObj.optString("status")
        if (payloadStatus != remote.status) return false

        return true
    }

    private fun isLocalBatchConvergedWithRemote(local: InventoryBatch, remote: InventoryBatch): Boolean {
        return local.version == remote.version &&
                local.inventoryItemId == remote.inventoryItemId &&
                local.batchNumber == remote.batchNumber &&
                local.stockQuantity == remote.stockQuantity &&
                local.expiryDate == remote.expiryDate &&
                Math.abs(local.price - remote.price) < 0.001 &&
                Math.abs(local.costPrice - remote.costPrice) < 0.001 &&
                local.status == remote.status
    }

    @Query("DELETE FROM sync_outbox")
    suspend fun clearSyncOutbox()

    // --- Branch-Scoped Queries ---
    @Query("SELECT * FROM inventory_items WHERE branchId = :branchId ORDER BY name ASC")
    fun getInventoryForBranch(branchId: String): Flow<List<InventoryItem>>

    /** Returns every catalogue item assigned to a branch, including zero-stock items. */
    @Query("SELECT * FROM inventory_items WHERE branchId = :branchId ORDER BY name ASC")
    suspend fun getInventoryForBranchDirect(branchId: String): List<InventoryItem>

    /** Returns only inventory with physical stock; used by stock-sensitive operations. */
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
        clearOperationTasks()
        clearReceipts()
        clearInventoryItems()
        clearPrescriptionVolumes()
        clearCustomerAlerts()
        clearCustomers()
        clearCustomerMedications()
        clearClinicalInterventions()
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
        val authoritativeOutboxOverrides = mutableMapOf<String, com.example.data.sync.SyncOutboxRecord>()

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
        val suppliedBatchIds = updatedBatches.map { it.id }.toSet()
        val allocatedBatchIds = batchDeductionQuantities.keys
        if (suppliedBatchIds != allocatedBatchIds) {
            throw IllegalArgumentException(
                "Checkout batch mutation set does not exactly match sale allocations. " +
                    "Supplied=$suppliedBatchIds, Allocated=$allocatedBatchIds"
            )
        }

        for ((batchId, totalDeductQty) in batchDeductionQuantities) {
            val batch = authoritativeBatchesMap[batchId]!!
            val requestedUpdatedBatch = updatedBatches.first { it.id == batchId }
            if (batch.stockQuantity < totalDeductQty) {
                throw IllegalArgumentException("Insufficient stock in batch ${batch.id} (${batch.batchNumber}). Required: $totalDeductQty, Available: ${batch.stockQuantity}")
            }
            if (requestedUpdatedBatch.inventoryItemId != batch.inventoryItemId ||
                requestedUpdatedBatch.branchId != saleTransaction.branchId ||
                requestedUpdatedBatch.globalId != batch.globalId
            ) {
                throw IllegalArgumentException(
                    "Updated batch ${batch.id} identity does not match authoritative sale batch"
                )
            }
            val expectedStock = batch.stockQuantity - totalDeductQty
            if (requestedUpdatedBatch.stockQuantity != expectedStock) {
                throw IllegalArgumentException(
                    "Stale or inconsistent batch mutation for batch ${batch.id}: " +
                        "expected stock $expectedStock after deducting $totalDeductQty, " +
                        "received ${requestedUpdatedBatch.stockQuantity}"
                )
            }
            val newStock = expectedStock
            val updatedBatch = batch.copy(
                stockQuantity = newStock,
                version = batch.version + 1L,
                updatedAt = now,
                originatingUserUid = saleTransaction.originatingUserUid
            )
            updateInventoryBatch(updatedBatch)

            val batchPayload = mapOf(
                "id" to batch.id,
                "inventoryItemId" to batch.inventoryItemId,
                "batchNumber" to updatedBatch.batchNumber,
                "stockQuantity" to updatedBatch.stockQuantity,
                "expiryDate" to updatedBatch.expiryDate,
                "price" to updatedBatch.price,
                "costPrice" to updatedBatch.costPrice,
                "supplier" to updatedBatch.supplier,
                "receivedAt" to updatedBatch.receivedAt,
                "dateReceived" to updatedBatch.dateReceived,
                "branchId" to saleTransaction.branchId,
                "originatingUserUid" to updatedBatch.originatingUserUid,
                "globalId" to updatedBatch.globalId,
                "status" to updatedBatch.status,
                "version" to updatedBatch.version,
                "updatedAt" to updatedBatch.updatedAt
            )
            insertOutboxRecord(
                com.example.data.sync.SyncOutboxRecord(
                    branchId = saleTransaction.branchId,
                    entityType = "INVENTORY_BATCH",
                    entityId = updatedBatch.globalId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(batchPayload).toString(),
                    clientTransactionId = saleTransaction.clientTransactionId,
                    originatingUserUid = saleTransaction.originatingUserUid
                )
            )
        }

        // 3. Recalculate and update aggregate stock on every affected InventoryItem strictly from active unexpired batches
        for (itemId in itemIds) {
            val item = getInventoryItemById(itemId)!!
            val allBatches = getBatchesForItemAndBranchDirect(itemId, saleTransaction.branchId)
            val activeBatches = allBatches.filter { it.status == BatchStatus.ACTIVE && InventoryExpiryRules.isSaleable(it.expiryDate, now) }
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

            val persistedAllocations = mutableListOf<SaleLineBatchAllocation>()
            for (allocation in pair.second) {
                val authoritativeBatch = authoritativeBatchesMap[allocation.inventoryBatchId]
                val allocToPersist = allocation.copy(
                    saleLineItemId = lineId,
                    clientTransactionId = saleTransaction.clientTransactionId,
                    branchId = saleTransaction.branchId,
                    batchGlobalId = authoritativeBatch?.globalId ?: allocation.batchGlobalId
                )
                insertSaleLineBatchAllocation(allocToPersist)
                persistedAllocations.add(allocToPersist)
            }

            val allocationPayload = persistedAllocations.map { allocation ->
                mapOf(
                    "inventoryItemId" to allocation.inventoryItemId,
                    "inventoryBatchId" to allocation.inventoryBatchId,
                    "batchGlobalId" to allocation.batchGlobalId,
                    "batchNumberSnapshot" to allocation.batchNumberSnapshot,
                    "quantity" to allocation.quantity,
                    "unitCost" to allocation.unitCost,
                    "branchId" to allocation.branchId
                )
            }
            val lineOutboxId = "${saleTransaction.clientTransactionId}_${line.inventoryItemId}"
            val lineOutbox = outboxRecords.firstOrNull {
                it.entityType == "SALE_LINE_ITEM" && it.entityId == lineOutboxId
            }
            if (lineOutbox != null) {
                val linePayload = org.json.JSONObject(lineOutbox.payloadJson)
                val allocationsJson = org.json.JSONArray()
                persistedAllocations.forEach { allocation ->
                    allocationsJson.put(
                        org.json.JSONObject(
                            mapOf(
                                "inventoryItemId" to allocation.inventoryItemId,
                                "inventoryBatchId" to allocation.inventoryBatchId,
                                "batchGlobalId" to allocation.batchGlobalId,
                                "batchNumberSnapshot" to allocation.batchNumberSnapshot,
                                "quantity" to allocation.quantity,
                                "unitCost" to allocation.unitCost,
                                "branchId" to allocation.branchId
                            )
                        )
                    )
                }
                linePayload.put("batchAllocations", allocationsJson)
                authoritativeOutboxOverrides["${lineOutbox.entityType}|${lineOutbox.entityId}"] =
                    lineOutbox.copy(payloadJson = linePayload.toString())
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
            val effectiveOutbox = authoritativeOutboxOverrides[
                "${outbox.entityType}|${outbox.entityId}"
            ] ?: outbox
            insertOutboxRecord(effectiveOutbox)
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

            val batchPayload = mapOf(
                "id" to batchToPersist.id,
                "inventoryItemId" to batchToPersist.inventoryItemId,
                "batchNumber" to batchToPersist.batchNumber,
                "stockQuantity" to batchToPersist.stockQuantity,
                "expiryDate" to batchToPersist.expiryDate,
                "price" to batchToPersist.price,
                "costPrice" to batchToPersist.costPrice,
                "supplier" to batchToPersist.supplier,
                "receivedAt" to batchToPersist.receivedAt,
                "dateReceived" to batchToPersist.dateReceived,
                "branchId" to branchId,
                "originatingUserUid" to userUid,
                "globalId" to batchToPersist.globalId,
                "status" to batchToPersist.status,
                "version" to batchToPersist.version,
                "updatedAt" to batchToPersist.updatedAt
            )
            insertOutboxRecord(
                com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "INVENTORY_BATCH",
                    entityId = batchToPersist.globalId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(batchPayload).toString(),
                    clientTransactionId = returnTransactionId,
                    originatingUserUid = userUid
                )
            )
        }

        for (itemId in itemIds) {
            val item = getInventoryItemById(itemId) ?: continue
            if (item.branchId.isBlank() || item.branchId != branchId) {
                throw IllegalArgumentException("Item $itemId branchId (${item.branchId}) does not match return branchId ($branchId)")
            }
            val allBatches = getBatchesForItemAndBranchDirect(itemId, branchId)
            val activeBatches = allBatches.filter { it.status == BatchStatus.ACTIVE && InventoryExpiryRules.isSaleable(it.expiryDate, now) }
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

    @Query("SELECT * FROM suppliers WHERE branchId = :branchId AND LOWER(TRIM(name)) = LOWER(TRIM(:name)) LIMIT 1")
    suspend fun getSupplierByBranchAndName(branchId: String, name: String): Supplier?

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

        // Enforce branch-scoped, case-insensitive uniqueness inside the same
        // Room transaction as insertion so concurrent create attempts cannot
        // both pass a UI-only duplicate check.
        val duplicate = getSupplierByBranchAndName(supplier.branchId, supplier.name.trim())
        if (duplicate != null) {
            throw IllegalArgumentException("Supplier name already exists in this branch.")
        }

        val normalizedSupplier = supplier.copy(name = supplier.name.trim())
        // Persist and enqueue the exact same canonical supplier representation.
        // Otherwise whitespace normalization in Room could leave the durable
        // outbox payload inconsistent with the local record.
        val normalizedOutboxRecord = outboxRecord.copy(
            payloadJson = SupplierMapper.toJson(normalizedSupplier)
        )
        val supplierId = insertSupplier(normalizedSupplier)
        insertOutboxRecord(normalizedOutboxRecord)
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
            throw IllegalArgumentException("Cross-branch supplier mutation is not allowed.")
        }
        val duplicate = getSupplierByBranchAndName(branchId, name.trim())
        if (duplicate != null && duplicate.id != supplierId) {
            throw IllegalArgumentException("Supplier name already exists in this branch.")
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
            throw IllegalStateException("Conflict: stale Supplier state for Supplier $supplierId (expected version $expectedVersion)")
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
            throw IllegalArgumentException("Cross-branch supplier mutation is not allowed.")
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
            throw IllegalArgumentException("Cross-branch supplier deletion is not allowed.")
        }

        val linkedPoCount = getPurchaseOrderCountBySupplier(branchId, supplierId)
        if (linkedPoCount > 0) {
            throw IllegalStateException("Cannot delete supplier $supplierId: $linkedPoCount purchase order(s) exist. Deactivate the supplier instead.")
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

    @Query("SELECT * FROM rescue_custody WHERE recipientBranchId = :branchId ORDER BY receivedAt DESC")
    fun observeRescueCustody(branchId: String): Flow<List<RescueCustody>>

    @Query("SELECT * FROM rescue_custody WHERE recipientBranchId = :branchId AND status = 'IN_CUSTODY' ORDER BY receivedAt DESC")
    fun observeActiveRescueCustody(branchId: String): Flow<List<RescueCustody>>

    @Query("SELECT * FROM rescue_custody WHERE id = :id LIMIT 1")
    suspend fun getRescueCustodyById(id: Int): RescueCustody?

    @Query("SELECT * FROM rescue_custody WHERE globalId = :globalId LIMIT 1")
    suspend fun getRescueCustodyByGlobalId(globalId: String): RescueCustody?

    @Query("SELECT * FROM rescue_custody WHERE firestoreListingId = :listingId LIMIT 1")
    suspend fun getRescueCustodyByListingId(listingId: String): RescueCustody?

    @Delete
    suspend fun deleteRescueCustody(custody: RescueCustody)

    @Transaction
    suspend fun executeRescueHandoffTransaction(
        listing: RescueListing,
        sourceItem: InventoryItem,
        sourceBatch: InventoryBatch,
        recipientItem: InventoryItem,
        recipientBatch: InventoryBatch,
        custody: RescueCustody,
        sourceLedger: InventoryLedgerEntry,
        recipientLedger: InventoryLedgerEntry,
        sourceOutbox: com.example.data.sync.SyncOutboxRecord? = null,
        recipientOutbox: com.example.data.sync.SyncOutboxRecord? = null,
        handoffConfirmationOutbox: com.example.data.sync.SyncOutboxRecord? = null,
        sourceBatchOutbox: com.example.data.sync.SyncOutboxRecord? = null,
        recipientBatchOutbox: com.example.data.sync.SyncOutboxRecord? = null
    ): RescueCustody {
        val existingCustody = getRescueCustodyByListingId(listing.firestoreId)
        if (existingCustody != null) {
            val existingRecipientItem = getInventoryItemById(existingCustody.inventoryItemId)
            val existingRecipientBatch = getBatchByIdAndBranchDirect(
                existingCustody.inventoryBatchId,
                existingCustody.recipientBranchId
            )
            require(
                existingCustody.firestoreListingId == listing.firestoreId &&
                    existingCustody.sourceBranchId == listing.branchId &&
                    existingCustody.recipientBranchId == custody.recipientBranchId &&
                    existingCustody.ownerUid == listing.ownerUid &&
                    existingCustody.claimantUid == listing.claimantUid &&
                    existingCustody.inventoryBatchGlobalId == listing.inventoryBatchGlobalId &&
                    existingCustody.batchNumber == listing.batchNumber &&
                    existingCustody.quantityReceived == listing.quantity &&
                    existingCustody.expiryDate == listing.expiryDate &&
                    existingCustody.rescueSaleUnitPrice == listing.sellingPrice &&
                    existingCustody.rescueCommissionPercentage == listing.commissionPercentage &&
                    existingCustody.quantityRemaining in 0..existingCustody.quantityReceived &&
                    existingRecipientItem != null &&
                    existingRecipientItem.branchId == existingCustody.recipientBranchId &&
                    existingRecipientItem.globalId == listing.inventoryItemGlobalId &&
                    existingRecipientBatch != null &&
                    existingRecipientBatch.inventoryItemId == existingRecipientItem.id &&
                    existingRecipientBatch.globalId == existingCustody.inventoryBatchGlobalId &&
                    existingRecipientBatch.batchNumber == existingCustody.batchNumber &&
                    existingRecipientBatch.expiryDate == existingCustody.expiryDate &&
                    existingRecipientBatch.stockQuantity == existingCustody.quantityRemaining
            ) { "Conflicting or incomplete Rescue handoff replay detected" }
            // Do not compare the mutable remaining quantity to the original
            // handoff quantity: legitimate sales may have happened after receipt.
            return existingCustody
        }

        require(listing.firestoreId.isNotBlank()) { "Rescue listing identity is required" }
        require(sourceBatch.globalId.isNotBlank()) { "Source Rescue batch identity is required" }
        require(sourceBatch.globalId == custody.inventoryBatchGlobalId) {
            "Rescue custody batch identity does not match source batch"
        }
        require(sourceBatch.inventoryItemId == sourceItem.id) {
            "Source Rescue batch is attached to the wrong inventory item"
        }
        require(sourceBatch.branchId == sourceItem.branchId) {
            "Source Rescue batch branch does not match source inventory"
        }
        require(sourceItem.globalId.isNotBlank() &&
            (sourceBatch.inventoryItemGlobalId.isBlank() ||
                sourceBatch.inventoryItemGlobalId == sourceItem.globalId)
        ) {
            "Source Rescue batch parent global identity does not match source inventory"
        }
        require(recipientBatch.inventoryItemId == recipientItem.id) {
            "Destination Rescue batch is attached to the wrong inventory item"
        }
        require(recipientItem.globalId.isNotBlank() &&
            (recipientBatch.inventoryItemGlobalId.isBlank() ||
                recipientBatch.inventoryItemGlobalId == recipientItem.globalId)
        ) {
            "Destination Rescue batch parent global identity does not match destination inventory"
        }
        require(recipientBatch.branchId == recipientItem.branchId) {
            "Destination Rescue batch branch does not match destination inventory"
        }
        require(recipientBatch.globalId == sourceBatch.globalId) {
            "Destination Rescue batch identity must preserve the source batch globalId"
        }
        require(custody.firestoreListingId == listing.firestoreId) {
            "Rescue custody listing identity does not match the handoff"
        }
        require(custody.sourceBranchId == sourceItem.branchId) {
            "Rescue custody source branch does not match source inventory"
        }
        require(custody.recipientBranchId == recipientItem.branchId) {
            "Rescue custody recipient branch does not match destination inventory"
        }
        require(custody.ownerUid == listing.ownerUid && custody.claimantUid == listing.claimantUid) {
            "Rescue custody owner or claimant does not match the listing"
        }
        require(custody.inventoryItemId == recipientItem.id) {
            "Rescue custody must reference the destination inventory item"
        }
        require(custody.inventoryBatchGlobalId == recipientBatch.globalId &&
            custody.batchNumber == recipientBatch.batchNumber &&
            custody.expiryDate == recipientBatch.expiryDate &&
            custody.quantityReceived == listing.quantity
        ) {
            "Rescue custody physical batch details do not match the handoff"
        }
        require(sourceItem.globalId == listing.inventoryItemGlobalId) {
            "Source Rescue product identity does not match the listing"
        }
        require(recipientItem.globalId == listing.inventoryItemGlobalId) {
            "Destination Rescue product identity does not match the listing"
        }

        val movedQuantity = listing.quantity
        require(movedQuantity > 0) { "Rescue handoff quantity must be positive" }
        require(sourceBatch.stockQuantity >= movedQuantity) {
            "Source Rescue batch does not contain enough stock"
        }
        require(recipientBatch.stockQuantity == movedQuantity) {
            "Destination Rescue batch quantity must equal transferred quantity"
        }
        require(sourceItem.stockQuantity >= movedQuantity) {
            "Source inventory cannot go negative during Rescue handoff"
        }

        val expectedSourceStock = sourceItem.stockQuantity - movedQuantity
        val expectedRecipientStock = recipientItem.stockQuantity + movedQuantity

        val sourceItemUpdated = compareAndSwapRescueHandoffItem(
            id = sourceItem.id,
            branchId = sourceItem.branchId,
            expectedStockQuantity = sourceItem.stockQuantity,
            newStockQuantity = expectedSourceStock,
            newLastUpdated = System.currentTimeMillis()
        )
        check(sourceItemUpdated == 1) {
            "Stale source Rescue inventory state; handoff was not committed"
        }

        val sourceBatchUpdated = compareAndSwapRescueHandoffBatch(
            id = sourceBatch.id,
            branchId = sourceBatch.branchId,
            expectedStockQuantity = sourceBatch.stockQuantity,
            expectedVersion = sourceBatch.version,
            newStockQuantity = sourceBatch.stockQuantity - movedQuantity,
            newStatus = if (sourceBatch.stockQuantity - movedQuantity == 0) BatchStatus.DEPLETED else sourceBatch.status,
            newVersion = sourceBatch.version + 1L,
            newUpdatedAt = System.currentTimeMillis()
        )
        check(sourceBatchUpdated == 1) {
            "Stale source Rescue batch state; handoff was not committed"
        }

        val recipientItemUpdated = compareAndSwapRescueHandoffItem(
            id = recipientItem.id,
            branchId = recipientItem.branchId,
            expectedStockQuantity = recipientItem.stockQuantity,
            newStockQuantity = expectedRecipientStock,
            newLastUpdated = System.currentTimeMillis()
        )
        check(recipientItemUpdated == 1) {
            "Stale recipient Rescue inventory state; handoff was not committed"
        }

        // The destination product was resolved by stable branch + global identity
        // above. Bind a legacy blank batch parent to that exact item before insert;
        // never overwrite a conflicting nonblank parent identity.
        val recipientBatchToPersist = recipientBatch.copy(
            inventoryItemGlobalId = recipientItem.globalId
        )
        val persistedRecipientBatchId = if (recipientBatch.id == 0) {
            insertInventoryBatch(recipientBatchToPersist).toInt()
        } else {
            recipientBatch.id
        }
        if (recipientBatch.id != 0) {
            val recipientBatchUpdated = compareAndSwapRescueHandoffBatch(
                id = recipientBatch.id,
                branchId = recipientBatch.branchId,
                expectedStockQuantity = recipientBatch.stockQuantity,
                expectedVersion = recipientBatch.version,
                newStockQuantity = recipientBatch.stockQuantity,
                newStatus = recipientBatch.status,
                newVersion = recipientBatch.version,
                newUpdatedAt = recipientBatch.updatedAt
            )
            check(recipientBatchUpdated == 1) {
                "Stale recipient Rescue batch state; handoff was not committed"
            }
        }

        insertRescueListing(listing)
        val persistedCustody = custody.copy(inventoryBatchId = persistedRecipientBatchId)
        insertRescueCustody(persistedCustody)
        insertInventoryLedgerEntry(sourceLedger)
        insertInventoryLedgerEntry(recipientLedger)
        if (sourceOutbox != null) insertOutboxRecord(sourceOutbox)
        if (recipientOutbox != null) insertOutboxRecord(recipientOutbox)
        if (handoffConfirmationOutbox != null) insertOutboxRecord(handoffConfirmationOutbox)
        if (sourceBatchOutbox != null) insertOutboxRecord(sourceBatchOutbox)
        if (recipientBatchOutbox != null) insertOutboxRecord(recipientBatchOutbox)
        return persistedCustody
    }

    suspend fun isMessagingActorAuthorizedForBranch(actorUid: String, branchId: String): Boolean {
        if (actorUid == "SYSTEM_MESSAGING_TRANSPORT" || actorUid == "SYSTEM_MESSAGING_SERVICE" || actorUid == "SYSTEM_AUTOMATION") return true
        val user = getUserByGlobalId(actorUid) ?: return false
        val access = getUserBranchAccessForBranch(user.id, branchId)
        return access != null
    }

    private fun outboundMessageStatusRank(status: String): Int = when (status.uppercase()) {
        "QUEUED" -> 0
        "TRANSIENT_FAILED" -> 1
        "SENT" -> 2
        "FAILED" -> 3
        "DELIVERED" -> 4
        else -> -1
    }

    private fun outboundMessageLogicalIdentityMatches(
        existing: OutboundSmsLog,
        incoming: OutboundSmsLog
    ): Boolean {
        return existing.globalId == incoming.globalId &&
            existing.clientTransactionId == incoming.clientTransactionId &&
            existing.branchId == incoming.branchId &&
            existing.originatingUserUid == incoming.originatingUserUid &&
            existing.recipientPhone == incoming.recipientPhone &&
            existing.messageContent == incoming.messageContent &&
            existing.channel.equals(incoming.channel, ignoreCase = true) &&
            existing.messageType == incoming.messageType &&
            existing.templateReference == incoming.templateReference &&
            existing.templateVariablesJson == incoming.templateVariablesJson
    }

    private fun outboundMessageStatusPayloadMatches(
        payloadJson: String,
        log: OutboundSmsLog,
        newStatus: String,
        branchId: String,
        userUid: String
    ): Boolean {
        return try {
            val payload = org.json.JSONObject(payloadJson)
            payload.optString("action") == "STATUS_UPDATE" &&
                payload.optString("globalId") == log.globalId &&
                payload.optInt("id", -1) == log.id &&
                payload.optString("branchId") == branchId &&
                payload.optString("userUid") == userUid &&
                payload.optString("status") == newStatus
        } catch (_: Exception) {
            false
        }
    }

    @Transaction
    suspend fun executeOutboundMessageInitiateTransaction(
        messageLog: OutboundSmsLog,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long {
        require(messageLog.globalId.isNotBlank()) { "Outbound message globalId is required" }
        require(clientTransactionId.isNotBlank()) { "Outbound message clientTransactionId is required" }
        require(branchId.isNotBlank()) { "Outbound message branchId is required" }
        require(userUid.isNotBlank()) { "Outbound message originating userUid is required" }
        require(messageLog.branchId == branchId) { "Outbound message branch mismatch" }
        require(messageLog.originatingUserUid == userUid) { "Outbound message actor mismatch" }
        require(messageLog.clientTransactionId == clientTransactionId) { "Outbound message transaction identity mismatch" }
        require(outboxRecord.entityType == "OUTBOUND_MESSAGE") { "Outbound message outbox entityType mismatch" }
        require(outboxRecord.branchId == branchId) { "Outbound message outbox branch mismatch" }
        require(outboxRecord.originatingUserUid == userUid) { "Outbound message outbox actor mismatch" }
        require(outboxRecord.clientTransactionId == clientTransactionId) { "Outbound message outbox transaction mismatch" }

        if (!isMessagingActorAuthorizedForBranch(userUid, branchId)) {
            throw SecurityException("Actor $userUid is not authorized for branch $branchId")
        }

        val existingByGlobalId = getSmsLogByGlobalId(messageLog.globalId)
        val existingByClientTx = getSmsLogByClientTransactionId(clientTransactionId)

        if (existingByGlobalId != null) {
            if (!outboundMessageLogicalIdentityMatches(existingByGlobalId, messageLog)) {
                throw IllegalStateException(
                    "Outbound message globalId is already bound to conflicting data"
                )
            }
            if (existingByClientTx != null && existingByClientTx.id != existingByGlobalId.id) {
                throw IllegalStateException(
                    "Outbound message clientTransactionId is already bound to another message"
                )
            }
            return existingByGlobalId.id.toLong()
        }

        if (existingByClientTx != null && existingByClientTx.globalId != messageLog.globalId) {
            throw IllegalStateException(
                "Outbound message clientTransactionId is already bound to another globalId"
            )
        }

        val normalizedPayload = try {
            org.json.JSONObject(outboxRecord.payloadJson)
                .put("id", messageLog.id)
                .put("globalId", messageLog.globalId)
                .put("branchId", branchId)
                .put("originatingUserUid", userUid)
                .put("clientTransactionId", clientTransactionId)
                .put("version", messageLog.version)
                .toString()
        } catch (_: Exception) {
            outboxRecord.payloadJson
        }

        val id = insertSmsLog(messageLog)
        insertOutboxRecord(
            outboxRecord.copy(
                entityId = messageLog.globalId,
                clientTransactionId = clientTransactionId,
                payloadJson = normalizedPayload
            )
        )
        return id
    }

    @Transaction
    suspend fun executeOutboundMessageStatusUpdateTransaction(
        id: Int,
        newStatus: String,
        providerMessageId: String? = null,
        errorMessage: String? = null,
        isRetryAttempt: Boolean = false,
        clientTransactionId: String = "",
        branchId: String = "",
        userUid: String = "",
        outboxRecord: com.example.data.sync.SyncOutboxRecord? = null
    ): Boolean {
        require(newStatus.isNotBlank()) { "Outbound message status is required" }
        require(clientTransactionId.isNotBlank()) { "Outbound message status clientTransactionId is required" }
        require(branchId.isNotBlank()) { "Outbound message status branchId is required" }
        require(userUid.isNotBlank()) { "Outbound message status userUid is required" }

        val currentLog = getSmsLogById(id) ?: return false

        if (currentLog.branchId != branchId) {
            throw SecurityException("Outbound message branch mismatch")
        }
        if (!isMessagingActorAuthorizedForBranch(userUid, branchId)) {
            throw SecurityException("Actor $userUid is not authorized for branch $branchId")
        }

        val existingTx = getOutboxRecordByClientTxId(clientTransactionId)
        if (existingTx != null) {
            if (!outboundMessageStatusPayloadMatches(
                    existingTx.payloadJson,
                    currentLog,
                    newStatus,
                    branchId,
                    userUid
                )
            ) {
                throw IllegalStateException(
                    "Outbound message status clientTransactionId was reused for a different mutation"
                )
            }
            return true
        }

        val currentRank = outboundMessageStatusRank(currentLog.deliveryStatus)
        val requestedRank = outboundMessageStatusRank(newStatus)
        require(requestedRank >= 0) { "Unsupported outbound message status: $newStatus" }

        // Terminal and already-advanced states cannot regress. Treat a stale
        // transport callback as a successful no-op so retries remain harmless.
        if (requestedRank < currentRank) {
            return true
        }

        val updated = currentLog.copy(
            deliveryStatus = newStatus,
            providerMessageId = providerMessageId ?: currentLog.providerMessageId,
            errorMessage = errorMessage ?: currentLog.errorMessage,
            retryCount = if (isRetryAttempt) currentLog.retryCount + 1 else currentLog.retryCount,
            lastAttemptAt = System.currentTimeMillis(),
            version = currentLog.version + 1L
        )
        updateSmsLog(updated)

        val payload = org.json.JSONObject()
            .put("id", updated.id)
            .put("globalId", updated.globalId)
            .put("branchId", branchId)
            .put("userUid", userUid)
            .put("clientTransactionId", clientTransactionId)
            .put("status", newStatus)
            .put("providerMessageId", updated.providerMessageId)
            .put("errorMessage", updated.errorMessage)
            .put("retryCount", updated.retryCount)
            .put("version", updated.version)
            .put("action", "STATUS_UPDATE")

        val normalizedOutbox = (outboxRecord ?: com.example.data.sync.SyncOutboxRecord(
            entityId = updated.globalId,
            entityType = "OUTBOUND_MESSAGE",
            operationType = "UPDATE",
            payloadJson = payload.toString(),
            branchId = branchId,
            originatingUserUid = userUid,
            clientTransactionId = clientTransactionId,
            status = "PENDING"
        )).copy(
            entityId = updated.globalId,
            entityType = "OUTBOUND_MESSAGE",
            operationType = "UPDATE",
            branchId = branchId,
            originatingUserUid = userUid,
            clientTransactionId = clientTransactionId,
            payloadJson = payload.toString()
        )

        insertOutboxRecord(normalizedOutbox)
        return true
    }

    @Transaction
    @Transaction
    suspend fun executeAddLineToDraftPurchaseOrder(
        poId: Long,
        expectedVersion: Long,
        branchId: String,
        line: PurchaseOrderLine,
        updatedPo: PurchaseOrder,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord>
    ) {
        val current = getPurchaseOrderById(poId)
            ?: throw IllegalArgumentException("Purchase order not found.")
        require(current.branchId == branchId && line.branchId == branchId) {
            "Purchase order and item must belong to the active branch."
        }
        require(current.status == PurchaseOrder.STATUS_DRAFT) {
            "Only draft purchase orders can be edited."
        }
        require(current.version == expectedVersion) {
            "This draft changed. Refresh it and try again."
        }
        require(updatedPo.id == current.id && updatedPo.version == current.version + 1) {
            "Invalid purchase order update."
        }
        require(line.poId == poId && line.poGlobalId == current.poGlobalId) {
            "Purchase order line linkage is invalid."
        }
        require(line.quantityOrdered > 0 && line.unitCost >= 0.0) {
            "Enter a valid quantity and unit cost."
        }
        val existingLine = getPurchaseOrderLinesByPoId(poId)
            .firstOrNull { it.inventoryItemId == line.inventoryItemId && it.status != PurchaseOrderLine.STATUS_CANCELLED }
        if (existingLine == null) {
            require(line.id == 0L && line.version == 1L) { "New order line identity is invalid." }
        } else {
            require(
                line.id == existingLine.id &&
                    line.lineGlobalId == existingLine.lineGlobalId &&
                    line.version == existingLine.version + 1 &&
                    line.quantityOrdered >= existingLine.quantityOrdered
            ) { "Existing order line changed. Refresh the draft and try again." }
        }
        require(outboxRecords.any { it.entityType == "PURCHASE_ORDER_LINE" && it.entityId == line.lineGlobalId }) {
            "Purchase order line sync record is required."
        }
        require(outboxRecords.any { it.entityType == "PURCHASE_ORDER" && it.entityId == updatedPo.poGlobalId }) {
            "Purchase order sync record is required."
        }
        val persistedLine = if (existingLine == null) {
            line.copy(id = insertPurchaseOrderLine(line))
        } else {
            updatePurchaseOrderLine(line)
            line
        }
        updatePurchaseOrder(updatedPo)
        outboxRecords.forEach { record ->
            val normalizedRecord = if (record.entityType == "PURCHASE_ORDER_LINE") {
                record.copy(
                    payloadJson = org.json.JSONObject(record.payloadJson)
                        .put("id", persistedLine.id)
                        .toString()
                )
            } else {
                record
            }
            insertOutboxRecord(normalizedRecord)
        }
    }

    @Transaction
    suspend fun executePurchaseOrderCreationTransaction(
        po: PurchaseOrder,
        lines: List<PurchaseOrderLine>,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord>
    ): Long {
        val poId = insertPurchaseOrder(po)
        val persistedLines = lines.map { line ->
            val insertedLineId = insertPurchaseOrderLine(line.copy(poId = poId))
            line.copy(id = insertedLineId, poId = poId)
        }
        val normalizedPoPayload = org.json.JSONObject(
            mapOf(
                "id" to poId,
                "poGlobalId" to po.poGlobalId,
                "clientTransactionId" to po.clientTransactionId,
                "poNumber" to po.poNumber,
                "branchId" to po.branchId,
                "supplierId" to po.supplierId,
                "supplierNameSnapshot" to po.supplierNameSnapshot,
                "status" to po.status,
                "orderDate" to po.orderDate,
                "expectedDeliveryDate" to po.expectedDeliveryDate,
                "approvedAt" to po.approvedAt,
                "approvedByUserUid" to po.approvedByUserUid,
                "totalCost" to po.totalCost,
                "notes" to po.notes,
                "createdAt" to po.createdAt,
                "updatedAt" to po.updatedAt,
                "originatingUserUid" to po.originatingUserUid,
                "version" to po.version
            )
        ).toString()

        var hasLineOutbox = false
        outboxRecords.forEach { outbox ->
            if (outbox.entityType == "PURCHASE_ORDER_LINE") {
                hasLineOutbox = true
            }
            val finalOutbox = if (
                outbox.entityType == "PURCHASE_ORDER" &&
                (outbox.payloadJson.isBlank() || outbox.payloadJson.trim() == "{}")
            ) {
                outbox.copy(payloadJson = normalizedPoPayload)
            } else {
                outbox
            }
            insertOutboxRecord(finalOutbox)
        }

        if (!hasLineOutbox &&
            persistedLines.isNotEmpty() &&
            po.branchId.isNotBlank() &&
            po.originatingUserUid.isNotBlank()
        ) {
            persistedLines.forEach { line ->
                val linePayload = org.json.JSONObject(
                    mapOf(
                        "id" to line.id,
                        "lineGlobalId" to line.lineGlobalId,
                        "poId" to poId,
                        "poGlobalId" to po.poGlobalId,
                        "clientTransactionId" to line.clientTransactionId.ifBlank { po.clientTransactionId },
                        "branchId" to line.branchId.ifBlank { po.branchId },
                        "inventoryItemId" to line.inventoryItemId,
                        "productNameSnapshot" to line.productNameSnapshot,
                        "dosageSnapshot" to line.dosageSnapshot,
                        "quantityOrdered" to line.quantityOrdered,
                        "quantityReceived" to line.quantityReceived,
                        "unitCost" to line.unitCost,
                        "totalCost" to line.totalCost,
                        "status" to line.status,
                        "createdAt" to line.createdAt,
                        "updatedAt" to line.updatedAt,
                        "originatingUserUid" to line.originatingUserUid.ifBlank { po.originatingUserUid },
                        "version" to line.version
                    )
                ).toString()
                insertOutboxRecord(
                    com.example.data.sync.SyncOutboxRecord(
                        branchId = line.branchId.ifBlank { po.branchId },
                        entityType = "PURCHASE_ORDER_LINE",
                        entityId = line.lineGlobalId,
                        operationType = "UPSERT",
                        payloadJson = linePayload,
                        clientTransactionId = line.clientTransactionId.ifBlank { po.clientTransactionId },
                        originatingUserUid = line.originatingUserUid.ifBlank { po.originatingUserUid }
                    )
                )
            }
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
        val finalNotes = if (newStatus == PurchaseOrder.STATUS_CANCELLED && !notes.isNullOrBlank()) {
            val cancellationMarker = "[Cancelled: ${notes.trim()}]"
            when {
                po.notes.contains(cancellationMarker) -> po.notes
                po.notes.isBlank() -> cancellationMarker
                else -> "${po.notes}\n$cancellationMarker"
            }
        } else {
            notes ?: po.notes
        }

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
        val outboxPayload = org.json.JSONObject(outboxRecord.payloadJson.ifBlank { "{}" }).apply {
            put("id", po.id)
            put("poGlobalId", po.poGlobalId)
            put("clientTransactionId", po.clientTransactionId)
            put("poNumber", po.poNumber)
            put("branchId", branchId)
            put("supplierId", po.supplierId)
            put("supplierNameSnapshot", po.supplierNameSnapshot)
            put("status", newStatus)
            put("notes", finalNotes)
            put("version", targetVersion + 1)
            put("updatedAt", now)
            put("originatingUserUid", userUid)
        }
        insertOutboxRecord(outboxRecord.copy(payloadJson = outboxPayload.toString()))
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
            "poGlobalId" to updatedLine.poGlobalId,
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

        val authoritativeOutbox = listOf(receiptOutbox, lineOutbox, poOutbox, batchOutbox)
        for (record in authoritativeOutbox) {
            insertOutboxRecord(record)
        }
        insertOutboxRecord(normalizeInventoryOutboxRecord(inventoryOutbox, updatedInventoryItem))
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

        // Delegate physical stock deduction to authoritative inventory layer.
        // The helper updates both Room batch and parent records; both must be
        // represented in the durable outbox for the marketplace projection.
        executeAuthoritativeInventorySupplierReturn(
            batchId = batchId,
            branchId = branchId,
            returnQuantity = returnQuantity,
            supplierName = supplierName,
            reason = reason,
            referenceId = clientTransactionId,
            userUid = userUid
        )

        if (outboxRecord.branchId != branchId || outboxRecord.originatingUserUid.isBlank()) {
            throw IllegalArgumentException("Outbox lineage mismatch")
        }
        if (outboxRecord.payloadJson.isBlank()) {
            throw IllegalArgumentException("Outbox payloadJson cannot be blank")
        }
        org.json.JSONObject(outboxRecord.payloadJson)

        val updatedBatch = getBatchByIdAndBranchDirect(batchId.toInt(), branchId)
            ?: throw IllegalStateException("Supplier-returned batch $batchId could not be reloaded")
        val batchGlobalId = updatedBatch.globalId.ifBlank {
            throw IllegalStateException("Supplier-returned batch has no stable globalId")
        }
        val batchPayload = mapOf(
            "id" to updatedBatch.id,
            "inventoryItemId" to updatedBatch.inventoryItemId,
            "inventoryItemGlobalId" to updatedBatch.inventoryItemGlobalId,
            "batchNumber" to updatedBatch.batchNumber,
            "stockQuantity" to updatedBatch.stockQuantity,
            "expiryDate" to updatedBatch.expiryDate,
            "price" to updatedBatch.price,
            "costPrice" to updatedBatch.costPrice,
            "supplier" to updatedBatch.supplier,
            "receivedAt" to updatedBatch.receivedAt,
            "dateReceived" to updatedBatch.dateReceived,
            "branchId" to branchId,
            "originatingUserUid" to userUid,
            "globalId" to batchGlobalId,
            "status" to updatedBatch.status,
            "version" to updatedBatch.version,
            "updatedAt" to updatedBatch.updatedAt
        )
        insertOutboxRecord(
            com.example.data.sync.SyncOutboxRecord(
                branchId = branchId,
                entityType = "INVENTORY_BATCH",
                entityId = batchGlobalId,
                operationType = "UPSERT",
                payloadJson = org.json.JSONObject(batchPayload).toString(),
                clientTransactionId = clientTransactionId,
                originatingUserUid = userUid
            )
        )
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
        require(branchId.isNotBlank()) { "Customer branchId cannot be blank" }
        require(userUid.isNotBlank()) { "Customer originatingUserUid cannot be blank" }
        require(clientTransactionId.isNotBlank()) { "Customer clientTransactionId cannot be blank" }
        require(customer.name.isNotBlank()) { "Customer name cannot be blank" }
        require(customer.phoneNumber.isNotBlank()) { "Customer phoneNumber cannot be blank" }
        require(customer.branchId == branchId) { "Customer branchId does not match transaction branchId" }
        require(customer.originatingUserUid == userUid) { "Customer originatingUserUid does not match transaction userUid" }
        require(customer.clientTransactionId == clientTransactionId) {
            "Customer clientTransactionId does not match transaction clientTransactionId"
        }
        require(outboxRecord.branchId == branchId) { "Customer outbox branchId does not match transaction branchId" }
        require(outboxRecord.originatingUserUid == userUid) {
            "Customer outbox originatingUserUid does not match transaction userUid"
        }
        require(outboxRecord.clientTransactionId == clientTransactionId) {
            "Customer outbox clientTransactionId does not match transaction clientTransactionId"
        }
        require(outboxRecord.entityType == "CUSTOMER") { "Customer transaction requires CUSTOMER outbox entityType" }
        require(outboxRecord.operationType == "UPSERT") { "Customer transaction requires UPSERT outbox operation" }

        val existingByTransaction = getCustomerByClientTransactionId(clientTransactionId)
        val existingByGlobalId = getCustomerByGlobalId(customer.globalId)
        if (existingByTransaction != null && existingByGlobalId != null &&
            existingByTransaction.id != existingByGlobalId.id
        ) {
            throw IllegalStateException("Customer transaction and global identities resolve to different records")
        }

        val existing = existingByTransaction ?: existingByGlobalId
        val isReplay = existingByTransaction != null
        val customerId = if (existing == null) {
            insertCustomer(customer)
        } else {
            if (existing.globalId != customer.globalId) {
                throw IllegalStateException("Customer clientTransactionId was reused for a different customer")
            }
            if (!isReplay) {
                val nextVersion = maxOf(existing.version + 1L, customer.version.coerceAtLeast(1L))
                updateCustomer(
                    customer.copy(
                        id = existing.id,
                        version = nextVersion,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
            existing.id.toLong()
        }

        val branchLink = getCustomerBranchDirect(customerId.toInt(), branchId)
        if (branchLink == null) {
            insertCustomerBranch(
                CustomerBranch(
                    customerId = customerId.toInt(),
                    branchId = branchId,
                    clientTransactionId = clientTransactionId,
                    originatingUserUid = userUid
                )
            )
        } else if (!isReplay && branchLink.clientTransactionId != clientTransactionId) {
            updateCustomerBranch(
                branchLink.copy(
                    clientTransactionId = clientTransactionId,
                    lastInteractionAt = System.currentTimeMillis(),
                    originatingUserUid = userUid,
                    version = branchLink.version + 1L
                )
            )
        }

        val persistedCustomer = getCustomerById(customerId.toInt())
            ?: throw IllegalStateException("Customer $customerId disappeared during authoritative transaction")

        val payload = org.json.JSONObject(outboxRecord.payloadJson).apply {
            put("id", customerId)
            put("globalId", persistedCustomer.globalId)
            put("clientTransactionId", clientTransactionId)
            put("branchId", branchId)
            put("originatingUserUid", userUid)
            put("version", persistedCustomer.version)
        }

        val normalizedOutbox = outboxRecord.copy(
            entityId = customerId.toString(),
            clientTransactionId = clientTransactionId,
            payloadJson = payload.toString()
        )
        val existingOutbox = getOutboxRecordByClientTxId(clientTransactionId)
        if (existingOutbox == null) {
            insertOutboxRecord(normalizedOutbox)
        } else {
            require(existingOutbox.entityType == normalizedOutbox.entityType) {
                "Customer clientTransactionId was reused for a different outbox entity type"
            }
            require(existingOutbox.branchId == normalizedOutbox.branchId) {
                "Customer clientTransactionId was reused across branches"
            }
            require(existingOutbox.originatingUserUid == normalizedOutbox.originatingUserUid) {
                "Customer clientTransactionId was reused by a different actor"
            }
            require(existingOutbox.entityId == normalizedOutbox.entityId) {
                "Customer clientTransactionId was reused for a different customer"
            }
        }
        return customerId
    }

    @Transaction
    suspend fun executeCustomerMedicationUpsertTransaction(
        medication: CustomerMedication,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long {
        require(branchId.isNotBlank()) { "Customer medication branchId cannot be blank" }
        require(userUid.isNotBlank()) { "Customer medication originatingUserUid cannot be blank" }
        require(clientTransactionId.isNotBlank()) { "Customer medication clientTransactionId cannot be blank" }
        require(medication.branchId == branchId) { "Customer medication branchId mismatch" }
        require(medication.originatingUserUid == userUid) { "Customer medication actor mismatch" }
        require(medication.clientTransactionId == clientTransactionId) { "Customer medication transaction identity mismatch" }
        require(outboxRecord.entityType == "CUSTOMER_MEDICATION") { "Customer medication requires CUSTOMER_MEDICATION outbox entityType" }
        require(outboxRecord.operationType == "UPSERT") { "Customer medication requires UPSERT outbox operation" }
        require(outboxRecord.branchId == branchId) { "Customer medication outbox branch mismatch" }
        require(outboxRecord.originatingUserUid == userUid) { "Customer medication outbox actor mismatch" }
        require(outboxRecord.clientTransactionId == clientTransactionId) { "Customer medication outbox transaction mismatch" }

        val localCustomer = getCustomerById(medication.customerId)
            ?: throw IllegalArgumentException("Customer " + medication.customerId + " does not exist")
        require(medication.customerGlobalId.isBlank() || medication.customerGlobalId == localCustomer.globalId) {
            "Customer medication customerGlobalId does not match the local customer"
        }
        val normalizedMedication = medication.copy(customerGlobalId = localCustomer.globalId)
        getCustomerBranchDirect(localCustomer.id, branchId)
            ?: throw IllegalArgumentException("Customer " + localCustomer.id + " has no active care relationship with branch " + branchId)

        val existingByTx = getCustomerMedicationByClientTxId(clientTransactionId)
        val existingByGlobal = getCustomerMedicationByGlobalId(normalizedMedication.globalId)
        if (existingByTx != null && existingByGlobal != null && existingByTx.id != existingByGlobal.id) {
            throw IllegalStateException("Customer medication transaction and global identities resolve to different records")
        }
        val existing = existingByTx ?: existingByGlobal
        if (existing != null) {
            val identical = existing.globalId == normalizedMedication.globalId &&
                existing.customerId == normalizedMedication.customerId &&
                existing.branchId == branchId &&
                existing.originatingUserUid == userUid &&
                existing.medicationName == medication.medicationName &&
                existing.customDosage == medication.customDosage &&
                Math.abs(existing.cost - medication.cost) < 0.0001 &&
                existing.cycleDays == medication.cycleDays &&
                existing.nextRefillDate == medication.nextRefillDate
            if (!identical) throw IllegalStateException("Conflicting customer medication replay")
            return existing.id.toLong()
        }

        val id = insertCustomerMedication(normalizedMedication)
        val payload = org.json.JSONObject(outboxRecord.payloadJson)
            .put("id", id)
            .put("globalId", normalizedMedication.globalId)
            .put("customerId", normalizedMedication.customerId)
            .put("branchId", branchId)
            .put("originatingUserUid", userUid)
            .put("clientTransactionId", clientTransactionId)
            .put("version", normalizedMedication.version)
        insertOutboxRecord(outboxRecord.copy(entityId = normalizedMedication.globalId, payloadJson = payload.put("customerGlobalId", localCustomer.globalId).toString()))
        return id
    }

    @Transaction
    suspend fun executeClinicalInterventionTransaction(
        intervention: ClinicalIntervention,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long {
        require(branchId.isNotBlank()) { "Clinical intervention branchId cannot be blank" }
        require(userUid.isNotBlank()) { "Clinical intervention originatingUserUid cannot be blank" }
        require(clientTransactionId.isNotBlank()) { "Clinical intervention clientTransactionId cannot be blank" }
        require(intervention.branchId == branchId) { "Clinical intervention branchId mismatch" }
        require(intervention.originatingUserUid == userUid) { "Clinical intervention actor mismatch" }
        require(intervention.clientTransactionId == clientTransactionId) { "Clinical intervention transaction identity mismatch" }
        require(outboxRecord.entityType == "CLINICAL_INTERVENTION") { "Clinical intervention requires CLINICAL_INTERVENTION outbox entityType" }
        require(outboxRecord.operationType == "UPSERT") { "Clinical intervention requires UPSERT outbox operation" }
        require(outboxRecord.branchId == branchId) { "Clinical intervention outbox branch mismatch" }
        require(outboxRecord.originatingUserUid == userUid) { "Clinical intervention outbox actor mismatch" }
        require(outboxRecord.clientTransactionId == clientTransactionId) { "Clinical intervention outbox transaction mismatch" }

        getCustomerById(intervention.customerId)
            ?: throw IllegalArgumentException("Customer " + intervention.customerId + " does not exist")
        getCustomerBranchDirect(intervention.customerId, branchId)
            ?: throw IllegalArgumentException("Customer " + intervention.customerId + " has no active care relationship with branch " + branchId)

        val existingByTx = getClinicalInterventionByClientTxId(clientTransactionId)
        val existingByGlobal = getClinicalInterventionByGlobalId(intervention.globalId)
        if (existingByTx != null && existingByGlobal != null && existingByTx.id != existingByGlobal.id) {
            throw IllegalStateException("Clinical intervention transaction and global identities resolve to different records")
        }
        val existing = existingByTx ?: existingByGlobal
        if (existing != null) {
            val identical = existing.globalId == intervention.globalId &&
                existing.customerId == intervention.customerId &&
                existing.branchId == branchId &&
                existing.originatingUserUid == userUid &&
                existing.presentation == intervention.presentation &&
                existing.testResults == intervention.testResults &&
                existing.recommendation == intervention.recommendation &&
                existing.interventionType == intervention.interventionType &&
                existing.actionTaken == intervention.actionTaken &&
                existing.outcome == intervention.outcome
            if (!identical) throw IllegalStateException("Conflicting clinical intervention replay")
            return existing.id.toLong()
        }

        val id = insertClinicalIntervention(intervention)
        val payload = org.json.JSONObject(outboxRecord.payloadJson)
            .put("id", id)
            .put("globalId", intervention.globalId)
            .put("customerId", intervention.customerId)
            .put("branchId", branchId)
            .put("originatingUserUid", userUid)
            .put("clientTransactionId", clientTransactionId)
            .put("version", intervention.version)
        insertOutboxRecord(outboxRecord.copy(entityId = intervention.globalId, payloadJson = payload.toString()))
        return id
    }
    @Transaction
    suspend fun executeCustomerAlertTransaction(
        alert: CustomerAlert,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long {
        require(branchId.isNotBlank()) { "Customer alert branchId cannot be blank" }
        require(userUid.isNotBlank()) { "Customer alert originatingUserUid cannot be blank" }
        require(clientTransactionId.isNotBlank()) { "Customer alert clientTransactionId cannot be blank" }
        require(alert.branchId == branchId) { "Customer alert branchId mismatch" }
        require(alert.originatingUserUid == userUid) { "Customer alert actor mismatch" }
        require(alert.clientTransactionId == clientTransactionId) { "Customer alert transaction identity mismatch" }
        require(outboxRecord.entityType == "CUSTOMER_ALERT") { "Customer alert requires CUSTOMER_ALERT outbox entityType" }
        require(outboxRecord.operationType == "UPSERT") { "Customer alert requires UPSERT outbox operation" }
        require(outboxRecord.branchId == branchId) { "Customer alert outbox branch mismatch" }
        require(outboxRecord.originatingUserUid == userUid) { "Customer alert outbox actor mismatch" }
        require(outboxRecord.clientTransactionId == clientTransactionId) { "Customer alert outbox transaction mismatch" }

        val existingByTx = getCustomerAlertByClientTxId(clientTransactionId)
        val existingByGlobal = getCustomerAlertByGlobalId(alert.globalId)
        if (existingByTx != null && existingByGlobal != null && existingByTx.id != existingByGlobal.id) {
            throw IllegalStateException("Customer alert transaction and global identities resolve to different records")
        }
        val existing = existingByTx ?: existingByGlobal
        if (existing != null) {
            val identical = existing.globalId == alert.globalId &&
                existing.branchId == branchId &&
                existing.originatingUserUid == userUid &&
                existing.customerName == alert.customerName &&
                existing.phoneNumber == alert.phoneNumber &&
                existing.medicationName == alert.medicationName &&
                existing.alertType == alert.alertType &&
                existing.status == alert.status &&
                existing.scheduledTime == alert.scheduledTime
            if (!identical) throw IllegalStateException("Conflicting customer alert replay")
            return existing.id.toLong()
        }

        val id = insertCustomerAlert(alert)
        val payload = org.json.JSONObject(outboxRecord.payloadJson)
            .put("id", id)
            .put("globalId", alert.globalId)
            .put("branchId", branchId)
            .put("originatingUserUid", userUid)
            .put("clientTransactionId", clientTransactionId)
            .put("version", alert.version)
        insertOutboxRecord(outboxRecord.copy(entityId = alert.globalId, payloadJson = payload.toString()))
        return id
    }

    @Transaction
    suspend fun executeCustomerDeleteTransaction(
        customerId: Int,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ) {
        require(customerId > 0) { "Customer ID must be positive" }
        require(branchId.isNotBlank()) { "Customer deletion branchId cannot be blank" }
        require(userUid.isNotBlank()) { "Customer deletion userUid cannot be blank" }
        require(clientTransactionId.isNotBlank()) { "Customer deletion clientTransactionId cannot be blank" }
        require(outboxRecord.entityType == "CUSTOMER_DELETE") { "Customer deletion requires CUSTOMER_DELETE outbox entityType" }
        require(outboxRecord.operationType == "UPSERT" || outboxRecord.operationType == "DELETE") {
            "Customer deletion requires UPSERT or DELETE outbox operation"
        }
        require(outboxRecord.branchId == branchId) { "Customer deletion outbox branch mismatch" }
        require(outboxRecord.originatingUserUid == userUid) { "Customer deletion outbox actor mismatch" }
        require(outboxRecord.clientTransactionId == clientTransactionId) { "Customer deletion outbox transaction mismatch" }

        val customer = getCustomerById(customerId) ?: return
        getCustomerBranchDirect(customerId, branchId)
            ?: throw IllegalArgumentException("Customer " + customerId + " has no active care relationship with branch " + branchId)

        val existingOutbox = getOutboxRecordByClientTxId(clientTransactionId)
        if (existingOutbox != null) {
            require(existingOutbox.entityType == outboxRecord.entityType) { "Customer deletion transaction replay conflict" }
            require(existingOutbox.branchId == branchId) { "Customer deletion replay branch conflict" }
            require(existingOutbox.originatingUserUid == userUid) { "Customer deletion replay actor conflict" }
            return
        }

        deleteCustomerBranchLink(customerId, branchId)
        val remainingLinks = getCustomerBranchesDirect(customerId)
        if (remainingLinks.isEmpty()) {
            deleteMedicationsForCustomer(customerId)
            deleteInterventionsForCustomer(customerId)
            deleteCustomerInternal(customer)
        }

        val payload = org.json.JSONObject(outboxRecord.payloadJson)
            .put("id", customerId)
            .put("globalId", customer.globalId)
            .put("branchId", branchId)
            .put("originatingUserUid", userUid)
            .put("clientTransactionId", clientTransactionId)
        insertOutboxRecord(outboxRecord.copy(entityId = customer.globalId, payloadJson = payload.toString()))
    }

    @Transaction
    suspend fun executeRemoteCustomerIngestionTransaction(
        incomingCustomer: Customer,
        syncTime: Long = System.currentTimeMillis()
    ): Boolean {
        require(incomingCustomer.globalId.isNotBlank()) {
            "Remote customer globalId cannot be blank"
        }
        require(incomingCustomer.branchId.isNotBlank()) {
            "Remote customer branchId cannot be blank"
        }

        val existing = getCustomerByGlobalId(incomingCustomer.globalId)
        val customerId = if (existing == null) {
            insertCustomer(incomingCustomer)
        } else {
            if (incomingCustomer.version > existing.version) {
                updateCustomer(
                    incomingCustomer.copy(
                        id = existing.id,
                        updatedAt = maxOf(incomingCustomer.updatedAt, syncTime)
                    )
                )
            }
            existing.id.toLong()
        }

        val branchId = incomingCustomer.branchId
        val branchLink = getCustomerBranchDirect(customerId.toInt(), branchId)
        if (branchLink == null) {
            val branchIdentity = incomingCustomer.clientTransactionId
                .takeIf { it.isNotBlank() }
                ?: "REMOTE_CUSTOMER_" + incomingCustomer.globalId + "_" + branchId
            insertCustomerBranch(
                CustomerBranch(
                    globalId = java.util.UUID.nameUUIDFromBytes(
                        (incomingCustomer.globalId + ":" + branchId).toByteArray()
                    ).toString(),
                    clientTransactionId = branchIdentity,
                    customerId = customerId.toInt(),
                    branchId = branchId,
                    firstSeenAt = syncTime,
                    lastInteractionAt = syncTime,
                    originatingUserUid = incomingCustomer.originatingUserUid,
                    version = incomingCustomer.version.coerceAtLeast(1L)
                )
            )
        } else if (incomingCustomer.version > branchLink.version) {
            updateCustomerBranch(
                branchLink.copy(
                    lastInteractionAt = syncTime,
                    originatingUserUid = incomingCustomer.originatingUserUid,
                    version = incomingCustomer.version
                )
            )
        }

        return true
    }

    @Transaction
    suspend fun executeRemoteCustomerMedicationIngestionTransaction(
        incomingMedication: CustomerMedication,
        syncTime: Long = System.currentTimeMillis()
    ): Boolean {
        val customerGlobalId = incomingMedication.customerGlobalId.trim()
        val medicationGlobalId = incomingMedication.globalId.trim()
        if (incomingMedication.branchId.isBlank() || incomingMedication.originatingUserUid.isBlank()) {
            android.util.Log.w("PharmacyDao", "Skipping remote medication without branch/actor lineage")
            return false
        }
        if (customerGlobalId.isBlank() || medicationGlobalId.isBlank()) {
            android.util.Log.w("PharmacyDao", "Skipping remote medication without stable customer/medication identity")
            return false
        }

        val localCustomer = getCustomerByGlobalId(customerGlobalId)
            ?: run {
                android.util.Log.i("PharmacyDao", "Deferring remote medication until customer $customerGlobalId is synced")
                return false
            }
        if (getCustomerBranchDirect(localCustomer.id, incomingMedication.branchId) == null) {
            android.util.Log.w("PharmacyDao", "Skipping remote medication because its customer has no branch link")
            return false
        }

        val existingByGlobal = getCustomerMedicationByGlobalId(medicationGlobalId)
        val incomingClientTransactionId = incomingMedication.clientTransactionId.trim()
        val existingByTransaction = incomingClientTransactionId
            .takeIf { it.isNotBlank() }
            ?.let { getCustomerMedicationByClientTxId(it) }
        if (existingByGlobal != null && existingByTransaction != null &&
            existingByGlobal.id != existingByTransaction.id
        ) {
            throw IllegalStateException("Remote medication identities resolve to different local records")
        }
        val existing = existingByGlobal ?: existingByTransaction
        if (existing != null && existing.globalId != medicationGlobalId) {
            throw IllegalStateException("Remote medication transaction identity conflicts with an existing medication")
        }

        // Sender-side Room IDs are never portable. Resolve the patient by globalId and
        // preserve the receiving device's local medication ID (or allocate a new one).
        val localMedication = incomingMedication.copy(
            id = existing?.id ?: 0,
            customerId = localCustomer.id,
            customerGlobalId = localCustomer.globalId,
            inventoryItemId = existing?.inventoryItemId ?: 0,
            globalId = medicationGlobalId
        )
        if (existing == null) {
            insertCustomerMedication(localMedication)
        } else if (localMedication.version >= existing.version) {
            updateCustomerMedication(localMedication)
        }
        return true
    }

    @Transaction
    suspend fun executeRemoteClinicalInterventionIngestionTransaction(
        incomingIntervention: ClinicalIntervention,
        syncTime: Long = System.currentTimeMillis()
    ): Boolean {
        insertClinicalIntervention(incomingIntervention)
        return true
    }

    @Transaction
    suspend fun executeRemoteCustomerAlertIngestionTransaction(
        incomingAlert: CustomerAlert,
        syncTime: Long = System.currentTimeMillis()
    ): Boolean {
        insertCustomerAlert(incomingAlert)
        return true
    }

    private fun requireValidAppNotificationMutation(
        notification: AppNotification,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ) {
        require(notification.globalId.isNotBlank()) { "AppNotification globalId is required" }
        require(clientTransactionId.isNotBlank()) { "AppNotification clientTransactionId is required" }
        require(branchId.isNotBlank()) { "AppNotification branchId is required" }
        require(userUid.isNotBlank()) { "AppNotification originating userUid is required" }
        require(notification.branchId == branchId) { "AppNotification branchId mismatch" }
        require(notification.originatingUserUid == userUid) { "AppNotification actor mismatch" }
        require(notification.clientTransactionId == clientTransactionId) { "AppNotification transaction identity mismatch" }
        require(outboxRecord.entityType == "APP_NOTIFICATION") { "AppNotification outbox entityType mismatch" }
        require(outboxRecord.branchId == branchId) { "AppNotification outbox branch mismatch" }
        require(outboxRecord.originatingUserUid == userUid) { "AppNotification outbox actor mismatch" }
        require(outboxRecord.clientTransactionId == clientTransactionId) { "AppNotification outbox transaction mismatch" }

        when (notification.recipientScope) {
            "USER" -> require(notification.recipientUid?.isNotBlank() == true) {
                "USER notification requires recipientUid"
            }
            "ROLE" -> require(notification.recipientRole?.isNotBlank() == true) {
                "ROLE notification requires recipientRole"
            }
            "BRANCH" -> Unit
            else -> throw IllegalArgumentException("Unsupported AppNotification recipientScope")
        }
    }

    private fun appNotificationLogicalIdentityMatches(
        existing: AppNotification,
        incoming: AppNotification
    ): Boolean {
        return existing.globalId == incoming.globalId &&
                existing.branchId == incoming.branchId &&
                existing.originatingUserUid == incoming.originatingUserUid &&
                existing.recipientScope == incoming.recipientScope &&
                existing.recipientUid == incoming.recipientUid &&
                existing.recipientRole == incoming.recipientRole &&
                existing.title == incoming.title &&
                existing.content == incoming.content
    }

    private suspend fun isAuthorizedAppNotificationActor(
        notification: AppNotification,
        branchId: String,
        userUid: String
    ): Boolean {
        if (notification.branchId != branchId || userUid.isBlank()) return false
        val user = getUserByGlobalId(userUid) ?: return false
        val persistedRole = user.role.trim()
        if (persistedRole == "Admin" || persistedRole == "SuperAdmin") return true
        val access = getUserBranchAccessByGlobalIdDirect(userUid)
        return access.any { it.branchId == branchId }
    }

    private suspend fun appNotificationActionMatches(
        payloadJson: String,
        action: String,
        notificationId: Int,
        branchId: String,
        userUid: String
    ): Boolean {
        return try {
            val payload = org.json.JSONObject(payloadJson)
            payload.optString("action") == action &&
                    payload.optString("globalId") == getAppNotificationById(notificationId)?.globalId &&
                    payload.optString("branchId") == branchId &&
                    payload.optString("userUid") == userUid
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun executeAppNotificationStateMutation(
        id: Int,
        branchId: String,
        userUid: String,
        userRole: String,
        clientTransactionId: String,
        action: String
    ): Boolean {
        require(clientTransactionId.isNotBlank()) { "AppNotification clientTransactionId is required" }

        val notif = getAppNotificationById(id) ?: return false
        if (notif.branchId != branchId) return false
        if (!isAuthorizedAppNotificationActor(notif, branchId, userUid)) return false

        when (notif.recipientScope) {
            "USER" -> if (notif.recipientUid != userUid) return false
            "ROLE" -> {
                val persistedUser = getUserByGlobalId(userUid) ?: return false
                if (persistedUser.role.trim() != notif.recipientRole?.trim()) return false
            }
            "BRANCH" -> Unit
            else -> return false
        }

        val existingTx = getOutboxRecordByClientTxId(clientTransactionId)
        if (existingTx != null) {
            if (existingTx.entityType != "APP_NOTIFICATION" ||
                !appNotificationActionMatches(existingTx.payloadJson, action, id, branchId, userUid)
            ) {
                throw IllegalStateException(
                    "AppNotification clientTransactionId was reused for a different mutation"
                )
            }
            return true
        }

        val updated = when (action) {
            "MARK_READ" -> notif.copy(
                isRead = true,
                version = notif.version + 1L
            )
            "ACKNOWLEDGE" -> notif.copy(
                isRead = true,
                isAcknowledged = true,
                version = notif.version + 1L
            )
            else -> throw IllegalArgumentException("Unsupported AppNotification action")
        }

        updateAppNotification(updated)

        val payload = org.json.JSONObject()
            .put("id", updated.id)
            .put("globalId", updated.globalId)
            .put("branchId", branchId)
            .put("userUid", userUid)
            .put("clientTransactionId", clientTransactionId)
            .put("isRead", updated.isRead)
            .put("isAcknowledged", updated.isAcknowledged)
            .put("version", updated.version)
            .put("action", action)

        insertOutboxRecord(
            com.example.data.sync.SyncOutboxRecord(
                entityId = updated.globalId,
                entityType = "APP_NOTIFICATION",
                operationType = "UPDATE",
                payloadJson = payload.toString(),
                branchId = branchId,
                originatingUserUid = userUid,
                clientTransactionId = clientTransactionId,
                status = "PENDING"
            )
        )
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
        requireValidAppNotificationMutation(
            notification, branchId, userUid, clientTransactionId, outboxRecord
        )

        val existingByGlobal = getAppNotificationByGlobalId(notification.globalId)
        val existingByTx = getAppNotificationByClientTransactionId(clientTransactionId)

        if (existingByGlobal != null) {
            if (!appNotificationLogicalIdentityMatches(existingByGlobal, notification)) {
                throw IllegalStateException("AppNotification globalId is already bound to conflicting data")
            }
            if (existingByTx != null && existingByTx.id != existingByGlobal.id) {
                throw IllegalStateException("AppNotification clientTransactionId is already bound to another notification")
            }
            return existingByGlobal.id.toLong()
        }

        if (existingByTx != null && existingByTx.globalId != notification.globalId) {
            throw IllegalStateException("AppNotification clientTransactionId is already bound to another globalId")
        }

        val id = insertAppNotification(notification)
        val payload = org.json.JSONObject(outboxRecord.payloadJson)
            .put("id", id)
            .put("globalId", notification.globalId)
            .put("branchId", branchId)
            .put("originatingUserUid", userUid)
            .put("clientTransactionId", clientTransactionId)
            .put("version", notification.version)

        val normalizedOutbox = outboxRecord.copy(
            entityId = notification.globalId,
            payloadJson = payload.toString()
        )
        val existingOutbox = getOutboxRecordByClientTxId(clientTransactionId)
        if (existingOutbox == null) {
            insertOutboxRecord(normalizedOutbox)
        } else if (
            existingOutbox.entityType != normalizedOutbox.entityType ||
            existingOutbox.entityId != normalizedOutbox.entityId ||
            existingOutbox.branchId != normalizedOutbox.branchId ||
            existingOutbox.originatingUserUid != normalizedOutbox.originatingUserUid
        ) {
            throw IllegalStateException("AppNotification outbox transaction identity conflict")
        }
        return id
    }

    @Transaction
    suspend fun executeAppNotificationMarkReadTransaction(
        id: Int,
        branchId: String,
        userUid: String,
        userRole: String = "",
        clientTransactionId: String
    ): Boolean = executeAppNotificationStateMutation(
        id, branchId, userUid, userRole, clientTransactionId, "MARK_READ"
    )

    @Transaction
    suspend fun executeAppNotificationMarkAcknowledgedTransaction(
        id: Int,
        branchId: String,
        userUid: String,
        userRole: String = "",
        clientTransactionId: String
    ): Boolean = executeAppNotificationStateMutation(
        id, branchId, userUid, userRole, clientTransactionId, "ACKNOWLEDGE"
    )

    @Transaction
    suspend fun executeRemoteAppNotificationIngestionTransaction(
        incomingNotification: AppNotification,
        syncTime: Long = System.currentTimeMillis()
    ): Boolean {
        require(incomingNotification.globalId.isNotBlank()) { "Remote AppNotification globalId is required" }
        val existing = getAppNotificationByGlobalId(incomingNotification.globalId)
        if (existing != null) {
            if (incomingNotification.version <= existing.version) return false
            if (incomingNotification.branchId != existing.branchId) return false
            updateAppNotification(incomingNotification.copy(id = existing.id))
            return true
        }
        insertAppNotification(incomingNotification)
        return true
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
        require(custody.id == updatedCustody.id) { "Rescue custody identity changed during sale" }
        require(batch.id == updatedBatch.id) { "Rescue batch identity changed during sale" }
        require(item.id == updatedItem.id) { "Rescue inventory identity changed during sale" }
        require(custody.firestoreListingId.isNotBlank()) { "Rescue listing identity is required" }
        require(sale.clientTransactionId.isNotBlank()) { "Rescue sale transaction identity is required" }

        val quantitySold = batch.stockQuantity - updatedBatch.stockQuantity
        require(quantitySold > 0) { "Rescue sale must reduce batch stock" }
        require(updatedBatch.stockQuantity >= 0) { "Rescue batch stock cannot be negative" }
        require(updatedItem.stockQuantity == item.stockQuantity - quantitySold) {
            "Rescue sale inventory aggregate is stale or inconsistent"
        }
        require(updatedItem.totalSoldQuantity == item.totalSoldQuantity + quantitySold) {
            "Rescue sale sold-quantity aggregate is stale or inconsistent"
        }
        require(updatedCustody.quantityRemaining == custody.quantityRemaining - quantitySold) {
            "Rescue custody quantity is stale or inconsistent"
        }
        require(updatedCustody.quantityRemaining >= 0) { "Rescue custody quantity cannot be negative" }

        val custodyUpdated = compareAndSwapRescueCustody(
            id = custody.id,
            firestoreListingId = custody.firestoreListingId,
            expectedQuantityRemaining = custody.quantityRemaining,
            expectedStatus = custody.status,
            newQuantityRemaining = updatedCustody.quantityRemaining,
            newStatus = updatedCustody.status,
            newClientTransactionId = updatedCustody.clientTransactionId,
            newUpdatedAt = updatedCustody.updatedAt
        )
        check(custodyUpdated == 1) {
            "Stale Rescue custody state; sale was not committed"
        }

        val batchUpdated = compareAndSwapRescueBatch(
            id = batch.id,
            branchId = batch.branchId,
            expectedStockQuantity = batch.stockQuantity,
            expectedVersion = batch.version,
            newStockQuantity = updatedBatch.stockQuantity,
            newStatus = updatedBatch.status,
            newVersion = updatedBatch.version,
            newUpdatedAt = updatedBatch.updatedAt
        )
        check(batchUpdated == 1) {
            "Stale Rescue batch state; sale was not committed"
        }

        val itemUpdated = compareAndSwapRescueSaleInventoryItem(
            id = item.id,
            branchId = item.branchId,
            expectedStockQuantity = item.stockQuantity,
            expectedTotalSoldQuantity = item.totalSoldQuantity,
            newStockQuantity = updatedItem.stockQuantity,
            newTotalSoldQuantity = updatedItem.totalSoldQuantity,
            newLastSoldDate = updatedItem.lastSoldDate,
            newLastUpdated = updatedItem.lastUpdated
        )
        check(itemUpdated == 1) {
            "Stale Rescue inventory state; sale was not committed"
        }

        // medication_sales has a unique clientTransactionId. A duplicate sale
        // therefore aborts the whole Room transaction instead of mutating stock
        // and then discovering the duplicate after the fact.
        insertRescueMedicationSale(sale)
        insertOutboxRecord(outbox)
        if (rescueConfirmationOutbox != null) insertOutboxRecord(rescueConfirmationOutbox)
    }


    // --- Laboratory results: branch-scoped, idempotent local records ---
    @Query("SELECT * FROM laboratory_reports WHERE branchId = :branchId AND customerId = :customerId ORDER BY reportedAt DESC")
    fun observeLaboratoryReports(branchId: String, customerId: Int): Flow<List<LaboratoryReport>>

    @Query("SELECT * FROM laboratory_reports WHERE branchId = :branchId AND globalId = :globalId LIMIT 1")
    suspend fun getLaboratoryReport(branchId: String, globalId: String): LaboratoryReport?

    @Query("SELECT * FROM laboratory_results WHERE branchId = :branchId AND reportGlobalId = :reportGlobalId ORDER BY id")
    fun observeLaboratoryResults(branchId: String, reportGlobalId: String): Flow<List<LaboratoryResult>>

    @Query("SELECT * FROM laboratory_audit_events WHERE branchId = :branchId AND reportGlobalId = :reportGlobalId ORDER BY occurredAt")
    fun observeLaboratoryAuditEvents(branchId: String, reportGlobalId: String): Flow<List<LaboratoryAuditEvent>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLaboratoryReport(report: LaboratoryReport): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLaboratoryResults(results: List<LaboratoryResult>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLaboratoryAuditEvent(event: LaboratoryAuditEvent): Long

    @Update
    suspend fun updateLaboratoryReport(report: LaboratoryReport): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLaboratoryReportFromRemote(report: LaboratoryReport)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLaboratoryResultFromRemote(result: LaboratoryResult)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLaboratoryAuditEventFromRemote(event: LaboratoryAuditEvent)

    @Transaction
    suspend fun createLaboratoryDraft(
        report: LaboratoryReport,
        results: List<LaboratoryResult>,
        auditEvent: LaboratoryAuditEvent,
        reportOutbox: com.example.data.sync.SyncOutboxRecord,
        resultOutboxes: List<com.example.data.sync.SyncOutboxRecord>,
        auditOutbox: com.example.data.sync.SyncOutboxRecord
    ): Long {
        require(report.customerId == auditEvent.customerId && report.branchId == auditEvent.branchId) {
            "Laboratory audit context must match the report patient and branch"
        }
        require(reportOutbox.branchId == report.branchId && reportOutbox.entityId == report.globalId) {
            "Laboratory report outbox identity/branch mismatch"
        }
        require(reportOutbox.entityType == "LABORATORY_REPORT") {
            "Laboratory report outbox type mismatch"
        }
        require(results.all { it.reportGlobalId == report.globalId && it.customerId == report.customerId && it.branchId == report.branchId }) {
            "Every laboratory result must belong to the same patient, report and branch"
        }
        require(resultOutboxes.all { it.entityType == "LABORATORY_RESULT" && it.branchId == report.branchId }) {
            "Laboratory result outbox context mismatch"
        }
        require(auditOutbox.entityType == "LABORATORY_AUDIT" && auditOutbox.branchId == report.branchId) {
            "Laboratory audit outbox context mismatch"
        }
        val duplicate = getLaboratoryReportByClientTransactionId(report.clientTransactionId)
            ?: report.accessionNumber.trim().takeIf { it.isNotEmpty() }?.let {
                getLaboratoryReportByAccessionNumber(report.branchId, report.customerId, it)
            }
        if (duplicate != null) return duplicate.id.toLong()
        val id = insertLaboratoryReport(report)
        if (results.isNotEmpty()) insertLaboratoryResults(results)
        insertLaboratoryAuditEvent(auditEvent)
        insertOutboxRecord(reportOutbox)
        resultOutboxes.forEach { insertOutboxRecord(it) }
        insertOutboxRecord(auditOutbox)
        return id
    }

    @Query("SELECT * FROM laboratory_reports WHERE clientTransactionId = :clientTransactionId LIMIT 1")
    suspend fun getLaboratoryReportByClientTransactionId(clientTransactionId: String): LaboratoryReport?

    @Query("SELECT * FROM laboratory_reports WHERE branchId = :branchId AND customerId = :customerId AND accessionNumber = :accessionNumber AND accessionNumber != '' LIMIT 1")
    suspend fun getLaboratoryReportByAccessionNumber(
        branchId: String,
        customerId: Int,
        accessionNumber: String
    ): LaboratoryReport?

    @Transaction
    suspend fun submitLaboratoryReportForVerification(
        branchId: String,
        reportGlobalId: String,
        actorUid: String,
        reason: String,
        updatedReportOutbox: com.example.data.sync.SyncOutboxRecord,
        auditOutbox: com.example.data.sync.SyncOutboxRecord
    ): Boolean {
        require(actorUid.isNotBlank()) { "Submitting actor is required" }
        val current = getLaboratoryReport(branchId, reportGlobalId) ?: return false
        if (current.status != LaboratoryReport.STATUS_DRAFT) return false
        require(updatedReportOutbox.branchId == branchId && updatedReportOutbox.entityId == reportGlobalId)
        val updated = current.copy(
            status = LaboratoryReport.STATUS_PENDING_VERIFICATION,
            updatedAt = System.currentTimeMillis(),
            version = current.version + 1
        )
        check(updateLaboratoryReport(updated) == 1) { "Laboratory report changed while submitting" }
        insertLaboratoryAuditEvent(
            LaboratoryAuditEvent(
                reportGlobalId = reportGlobalId,
                customerId = current.customerId,
                branchId = branchId,
                actorUid = actorUid,
                action = "SUBMITTED_FOR_VERIFICATION",
                reason = reason
            )
        )
        insertOutboxRecord(updatedReportOutbox)
        insertOutboxRecord(auditOutbox)
        return true
    }

    @Transaction
    suspend fun verifyLaboratoryReport(
        branchId: String,
        reportGlobalId: String,
        verifierUid: String,
        reason: String,
        updatedReportOutbox: com.example.data.sync.SyncOutboxRecord,
        auditOutbox: com.example.data.sync.SyncOutboxRecord
    ): Boolean {
        require(verifierUid.isNotBlank()) { "Verifier identity is required" }
        val current = getLaboratoryReport(branchId, reportGlobalId) ?: return false
        check(current.status == LaboratoryReport.STATUS_PENDING_VERIFICATION) {
            "Only reports pending verification can be verified"
        }
        check(current.originatingUserUid != verifierUid) {
            "The report author cannot verify their own transcription"
        }
        val now = System.currentTimeMillis()
        val updated = current.copy(
            status = LaboratoryReport.STATUS_VERIFIED,
            verifiedByUid = verifierUid,
            verifiedAt = now,
            updatedAt = now,
            version = current.version + 1
        )
        require(updatedReportOutbox.branchId == branchId && updatedReportOutbox.entityId == reportGlobalId)
        check(updateLaboratoryReport(updated) == 1) { "Laboratory report changed while verifying" }
        insertLaboratoryAuditEvent(
            LaboratoryAuditEvent(
                reportGlobalId = reportGlobalId,
                customerId = current.customerId,
                branchId = branchId,
                actorUid = verifierUid,
                action = "VERIFIED",
                reason = reason,
                occurredAt = now
            )
        )
        insertOutboxRecord(updatedReportOutbox)
        insertOutboxRecord(auditOutbox)
        return true
    }


}
