package com.example.work

import android.util.Log
import com.example.data.PharmacyDao
import com.example.data.PharmacyRepository
import com.example.data.sync.SyncOutboxRecord
import org.json.JSONObject
import java.util.UUID

internal object CloudSyncOutbox {

    suspend fun reconcileAuthoritativeDuplicates(dao: PharmacyDao) {
        try {
            val authoritativeGroups = dao.getPendingOutboxRecords(
                System.currentTimeMillis() - (5 * 60 * 1000L)
            )
                .filter {
                    it.entityType in setOf("RESCUE_HANDOFF", "RESCUE_SALE", "RESCUE_SETTLEMENT") &&
                        it.operationType in setOf(
                            "RESCUE_HANDOFF_CONFIRM",
                            "RESCUE_SALE_CONFIRM",
                            "RESCUE_SETTLEMENT_CONFIRM"
                        ) &&
                        it.clientTransactionId.isNotBlank()
                }
                .groupBy { Triple(it.clientTransactionId, it.entityType, it.operationType) }

            for ((identity, records) in authoritativeGroups) {
                if (records.size <= 1) continue
                val canonical = records.minWithOrNull(compareBy<SyncOutboxRecord> { it.createdAt }.thenBy { it.id })
                    ?: continue

                records.filter { it.id != canonical.id }.forEach { duplicate ->
                    dao.updateOutboxRecord(
                        duplicate.copy(
                            status = "BLOCKED",
                            errorMessage = "Duplicate Rescue authoritative outbox identity: " +
                                identity.first + " / " + identity.second + " / " + identity.third +
                                ". Canonical record is " + canonical.id
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.w("CloudSyncOutbox", "Legacy Rescue authoritative outbox reconciliation failed", e)
        }
    }

    suspend fun processPendingOutbox(
        dao: PharmacyDao,
        repository: PharmacyRepository,
        currentUserUid: String?,
        branchId: String?,
        isSystemAdmin: Boolean,
        isPinned: Boolean,
        pinnedBranch: String?
    ) {
        val stuckThreshold = System.currentTimeMillis() - (5 * 60 * 1000L)
        val pendingOutbox = dao.getPendingOutboxRecords(stuckThreshold)
        for (record in pendingOutbox) {
            val isRescueHandoffInventoryOutbox = record.entityType in setOf("INVENTORY", "INVENTORY_BATCH") &&
                record.operationType == "UPSERT" &&
                try {
                    val rescuePayload = JSONObject(record.payloadJson)
                    rescuePayload.optString("rescueHandoffTransferId").isNotBlank() &&
                        rescuePayload.optString("rescueHandoffListingId").isNotBlank() &&
                        rescuePayload.optString("rescueHandoffSourceBatchGlobalId").isNotBlank()
                } catch (_: Exception) {
                    false
                }

            if (record.branchId.isBlank()) {
                dao.updateOutboxRecord(record.copy(status = "BLOCKED", errorMessage = "Outbox record missing branchId lineage"))
                continue
            }
            if (record.originatingUserUid.isBlank()) {
                dao.updateOutboxRecord(record.copy(status = "BLOCKED", errorMessage = "Outbox record missing originatingUserUid lineage"))
                continue
            }
            if (currentUserUid == null) continue

            if (!isSystemAdmin) {
                if (branchId.isNullOrBlank()) {
                    dao.updateOutboxRecord(record.copy(status = "BLOCKED", errorMessage = "Non-admin user $currentUserUid authorized branch is unknown or missing"))
                    continue
                }
                if (branchId != record.branchId && !isRescueHandoffInventoryOutbox) {
                    dao.updateOutboxRecord(record.copy(status = "BLOCKED", errorMessage = "User $currentUserUid not authorized for branch ${record.branchId}"))
                    continue
                }
            }

            if (isPinned && !pinnedBranch.isNullOrBlank() && pinnedBranch != record.branchId && !isSystemAdmin && !isRescueHandoffInventoryOutbox) {
                dao.updateOutboxRecord(record.copy(status = "BLOCKED", errorMessage = "Terminal mismatch: pinned to $pinnedBranch, record belongs to ${record.branchId}"))
                continue
            }

            val isAuthoritativeRescueOutbox = record.entityType in setOf("RESCUE_HANDOFF", "RESCUE_SALE", "RESCUE_SETTLEMENT") &&
                record.operationType in setOf("RESCUE_HANDOFF_CONFIRM", "RESCUE_SALE_CONFIRM", "RESCUE_SETTLEMENT_CONFIRM")

            if (isAuthoritativeRescueOutbox) {
                val payloadActor = try {
                    JSONObject(record.payloadJson).optString(
                        when (record.entityType) {
                            "RESCUE_HANDOFF", "RESCUE_SALE" -> "claimantUid"
                            "RESCUE_SETTLEMENT" -> "actorUid"
                            else -> ""
                        }
                    )
                } catch (_: Exception) { "" }

                val payloadBranch = try {
                    JSONObject(record.payloadJson).optString(
                        when (record.entityType) {
                            "RESCUE_HANDOFF", "RESCUE_SALE" -> "claimantBranchId"
                            "RESCUE_SETTLEMENT" -> "sourceBranchId"
                            else -> ""
                        }
                    )
                } catch (_: Exception) { "" }

                if (payloadActor.isBlank() || payloadActor != record.originatingUserUid) {
                    dao.updateOutboxRecord(record.copy(status = "BLOCKED", errorMessage = "Rescue transaction payload actor does not match immutable outbox originator"))
                    continue
                }
                if (payloadBranch.isBlank() || payloadBranch != record.branchId) {
                    dao.updateOutboxRecord(record.copy(status = "BLOCKED", errorMessage = "Rescue transaction payload branch does not match immutable outbox branch"))
                    continue
                }
                if (currentUserUid != record.originatingUserUid) {
                    dao.updateOutboxRecord(record.copy(status = "BLOCKED", errorMessage = "Rescue transaction actor mismatch: current user $currentUserUid cannot replay record owned by ${record.originatingUserUid}"))
                    continue
                }
                if (!isSystemAdmin && (branchId.isNullOrBlank() || branchId != record.branchId)) {
                    dao.updateOutboxRecord(record.copy(status = "BLOCKED", errorMessage = "Rescue transaction branch mismatch"))
                    continue
                }
            }

            if (!isSystemAdmin && currentUserUid != record.originatingUserUid) {
                val isAuthorized = try { repository.isUserAuthorizedForBranch(currentUserUid, record.branchId) } catch (_: Exception) { false }
                if (!isAuthorized) {
                    dao.updateOutboxRecord(record.copy(status = "BLOCKED", errorMessage = "Current user $currentUserUid not authorized for record branch ${record.branchId}"))
                    continue
                }
            }

            if (isRescueHandoffInventoryOutbox) {
                dao.updateOutboxRecord(record.copy(status = "BLOCKED", errorMessage = "Rescue handoff inventory projection is gated by RESCUE_HANDOFF_CONFIRM"))
                continue
            }

            val attemptAt = System.currentTimeMillis()
            val processingToken = UUID.randomUUID().toString()
            val claimed = dao.tryClaimOutboxRecord(
                id = record.id,
                attemptAt = attemptAt,
                stuckThresholdMs = stuckThreshold,
                processingToken = processingToken
            )
            if (claimed != 1) continue

            val inProgressRecord = record.copy(
                status = "IN_PROGRESS",
                lastAttemptAt = attemptAt,
                errorMessage = null,
                processingToken = processingToken
            )

            executeOutboxUpload(dao, repository, inProgressRecord)
        }
    }

    private suspend fun executeOutboxUpload(
        dao: PharmacyDao,
        repository: PharmacyRepository,
        inProgressRecord: SyncOutboxRecord
    ) {
        try {
            var uploadResult: Result<Unit> = Result.failure(Exception("Unknown entityType"))
            val payloadMap = try {
                val jsonObject = JSONObject(inProgressRecord.payloadJson)
                val map = mutableMapOf<String, Any?>()
                val keys = jsonObject.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = jsonObject.get(key)
                    map[key] = if (value == JSONObject.NULL) null else value
                }
                map
            } catch (_: Exception) { emptyMap() }

            if (inProgressRecord.operationType == "DELETE") {
                val targetCollection = when (inProgressRecord.entityType) {
                    "CUSTOMER" -> "branch_customers"
                    "INVENTORY" -> "branch_inventory"
                    "INVENTORY_BATCH" -> "branch_inventory"
                    "CUSTOMER_MEDICATION" -> "branch_customer_medications"
                    "INTERVENTION" -> "branch_interventions"
                    "TASK" -> "branch_operation_tasks"
                    "RECEIPT" -> "branch_receipts"
                    "PAYMENT", "PAYMENT_TRANSACTION" -> "branch_payments"
                    "SALE" -> "medication_sales"
                    "SALE_TRANSACTION" -> "branch_sale_transactions"
                    "SALE_LINE_ITEM" -> "branch_sale_line_items"
                    "SUPPLIER" -> "suppliers"
                    "PURCHASE_ORDER" -> "branch_purchase_orders"
                    "PURCHASE_ORDER_LINE" -> "branch_purchase_order_lines"
                    "PURCHASE_RECEIPT" -> "branch_purchase_receipts"
                    "APP_NOTIFICATION" -> "branch_app_notifications"
                    else -> null
                }
                if (inProgressRecord.entityType == "ROSTER_REMOVE_STAFF" || inProgressRecord.entityType == "ROSTER_STAFF_ACCESS") {
                    val targetUid = payloadMap["pharmacistUid"] as? String ?: inProgressRecord.entityId
                    val targetRole = payloadMap["role"] as? String
                    uploadResult = repository.deletePharmacist(targetUid, inProgressRecord.branchId, targetRole)
                } else if (targetCollection != null) {
                    val docId = if ((inProgressRecord.entityType == "SALE" || inProgressRecord.entityType == "SALE_TRANSACTION") && inProgressRecord.clientTransactionId.isNotBlank()) {
                        inProgressRecord.clientTransactionId
                    } else if (inProgressRecord.entityType == "PAYMENT" || inProgressRecord.entityType == "PAYMENT_TRANSACTION" || inProgressRecord.entityType == "PURCHASE_ORDER" || inProgressRecord.entityType == "PURCHASE_RECEIPT") {
                        inProgressRecord.entityId.ifBlank { inProgressRecord.clientTransactionId }
                    } else if (inProgressRecord.entityType == "INVENTORY_BATCH") {
                        "${inProgressRecord.branchId}_batch_${inProgressRecord.entityId}"
                    } else if (inProgressRecord.entityType == "SALE_LINE_ITEM" || inProgressRecord.entityType == "PURCHASE_ORDER_LINE") {
                        "${inProgressRecord.branchId}_line_${inProgressRecord.entityId}"
                    } else {
                        "${inProgressRecord.branchId}_${inProgressRecord.entityId}"
                    }
                    uploadResult = repository.deleteRemoteDocument(targetCollection, docId)
                }
            } else {
                when (inProgressRecord.entityType) {
                    "SUPPLIER" -> {
                        val docId = inProgressRecord.entityId.ifBlank { "${inProgressRecord.branchId}_${payloadMap["name"]}" }
                        if (docId.isNotBlank() && payloadMap.isNotEmpty()) {
                            uploadResult = repository.upsertRemoteDocument("suppliers", docId, payloadMap)
                        }
                    }
                    "PURCHASE_ORDER" -> {
                        val docId = inProgressRecord.entityId.ifBlank { inProgressRecord.clientTransactionId }
                        if (docId.isNotBlank() && payloadMap.isNotEmpty()) {
                            uploadResult = repository.upsertRemoteDocument("branch_purchase_orders", docId, payloadMap)
                        }
                    }
                    "PURCHASE_ORDER_LINE" -> {
                        val docId = "${inProgressRecord.branchId}_line_${inProgressRecord.entityId}"
                        if (payloadMap.isNotEmpty()) {
                            uploadResult = repository.upsertRemoteDocument("branch_purchase_order_lines", docId, payloadMap)
                        }
                    }
                    "PURCHASE_RECEIPT" -> {
                        val docId = inProgressRecord.entityId.ifBlank { inProgressRecord.clientTransactionId }
                        if (docId.isNotBlank() && payloadMap.isNotEmpty()) {
                            uploadResult = repository.upsertRemoteDocument("branch_purchase_receipts", docId, payloadMap)
                        }
                    }
                    "PAYMENT", "PAYMENT_TRANSACTION" -> {
                        val paymentDocId = inProgressRecord.entityId.ifBlank { "${inProgressRecord.branchId}_${inProgressRecord.clientTransactionId}" }
                        if (paymentDocId.isNotBlank() && payloadMap.isNotEmpty()) {
                            uploadResult = repository.upsertRemoteDocument("branch_payments", paymentDocId, payloadMap)
                        }
                    }
                    "SALE_TRANSACTION" -> {
                        val saleDocId = if (inProgressRecord.clientTransactionId.isNotBlank()) inProgressRecord.clientTransactionId else inProgressRecord.entityId
                        if (saleDocId.isNotBlank() && payloadMap.isNotEmpty()) {
                            uploadResult = repository.upsertRemoteDocument("branch_sale_transactions", saleDocId, payloadMap)
                        }
                    }
                    "SALE_LINE_ITEM" -> {
                        val lineDocId = "${inProgressRecord.branchId}_line_${inProgressRecord.entityId}"
                        if (payloadMap.isNotEmpty()) {
                            uploadResult = repository.upsertRemoteDocument("branch_sale_line_items", lineDocId, payloadMap)
                        }
                    }
                    "SALE" -> {
                        val saleDocId = if (inProgressRecord.clientTransactionId.isNotBlank()) inProgressRecord.clientTransactionId else inProgressRecord.entityId
                        val isRescueSale = payloadMap["rescueSale"] == true ||
                            (payloadMap["rescueSaleEventId"] as? String).orEmpty().isNotBlank() ||
                            (payloadMap["rescueListingId"] as? String).orEmpty().isNotBlank() ||
                            saleDocId.startsWith("RESCUE_SALE_")

                        uploadResult = if (isRescueSale) {
                            Result.failure(IllegalStateException("Generic SALE_SYNC is blocked for Rescue sale $saleDocId; use RESCUE_SALE_CONFIRM"))
                        } else if (saleDocId.isNotBlank() && payloadMap.isNotEmpty()) {
                            repository.upsertRemoteDocument("medication_sales", saleDocId, payloadMap)
                        } else {
                            Result.failure(IllegalArgumentException("SALE_SYNC is missing sale identity or payload"))
                        }
                    }
                    "CUSTOMER" -> {
                        val docId = "${inProgressRecord.branchId}_${inProgressRecord.entityId}"
                        if (payloadMap.isNotEmpty()) {
                            uploadResult = repository.upsertRemoteDocument("branch_customers", docId, payloadMap)
                        }
                    }
                    "INVENTORY" -> {
                        val docId = "${inProgressRecord.branchId}_${inProgressRecord.entityId}"
                        if (payloadMap.isNotEmpty()) {
                            val lastUpdated = (payloadMap["lastUpdated"] as? Number)?.toLong() ?: 0L
                            uploadResult = if (lastUpdated > 0L) {
                                repository.upsertInventoryWithTimestampCheck("branch_inventory", docId, payloadMap, lastUpdated)
                            } else {
                                Result.failure(IllegalArgumentException("Inventory outbox is missing authoritative lastUpdated"))
                            }
                        }
                    }
                    "INVENTORY_BATCH" -> {
                        val docId = "${inProgressRecord.branchId}_batch_${inProgressRecord.entityId}"
                        if (payloadMap.isNotEmpty()) {
                            val version = (payloadMap["version"] as? Number)?.toLong() ?: 1L
                            val batchPayload = payloadMap.toMutableMap()
                            batchPayload["entityType"] = "INVENTORY_BATCH"
                            uploadResult = repository.upsertBatchWithVersionCheck("branch_inventory", docId, batchPayload, version)
                        }
                    }
                    "CUSTOMER_MEDICATION" -> {
                        val docId = "${inProgressRecord.branchId}_${inProgressRecord.entityId}"
                        if (payloadMap.isNotEmpty()) {
                            uploadResult = repository.upsertRemoteDocument("branch_customer_medications", docId, payloadMap)
                        }
                    }
                    "INTERVENTION" -> {
                        val docId = "${inProgressRecord.branchId}_${inProgressRecord.entityId}"
                        if (payloadMap.isNotEmpty()) {
                            uploadResult = repository.upsertRemoteDocument("branch_interventions", docId, payloadMap)
                        }
                    }
                    "TASK" -> {
                        val docId = "${inProgressRecord.branchId}_${inProgressRecord.entityId}"
                        if (payloadMap.isNotEmpty()) {
                            uploadResult = repository.upsertRemoteDocument("branch_operation_tasks", docId, payloadMap)
                        }
                    }
                    "RECEIPT" -> {
                        val docId = "${inProgressRecord.branchId}_${inProgressRecord.entityId}"
                        if (payloadMap.isNotEmpty()) {
                            uploadResult = repository.upsertRemoteDocument("branch_receipts", docId, payloadMap)
                        }
                    }
                    "APP_NOTIFICATION" -> {
                        val docId = "${inProgressRecord.branchId}_${inProgressRecord.entityId}"
                        if (payloadMap.isNotEmpty()) {
                            uploadResult = repository.upsertRemoteDocument("branch_app_notifications", docId, payloadMap)
                        }
                    }
                    "ROSTER_APPOINT_MANAGER" -> {
                        val branchName = payloadMap["branchName"] as? String ?: "Careflux Rx"
                        val pharmacistUid = payloadMap["pharmacistUid"] as? String ?: inProgressRecord.entityId
                        val pharmacistName = payloadMap["pharmacistName"] as? String ?: ""
                        val pharmacistEmail = payloadMap["pharmacistEmail"] as? String ?: ""
                        uploadResult = repository.appointManager(
                            callerUid = inProgressRecord.originatingUserUid,
                            branchId = inProgressRecord.branchId,
                            branchName = branchName,
                            pharmacistUid = pharmacistUid,
                            pharmacistName = pharmacistName,
                            pharmacistEmail = pharmacistEmail
                        )
                    }
                    "ROSTER_UPDATE_BRANCH" -> {
                        val newName = payloadMap["newName"] as? String ?: ""
                        val newLga = payloadMap["newLga"] as? String ?: ""
                        val newState = payloadMap["newState"] as? String ?: ""
                        uploadResult = repository.updateBranchDetails(
                            callerUid = inProgressRecord.originatingUserUid,
                            branchId = inProgressRecord.branchId,
                            newName = newName,
                            newLga = newLga,
                            newState = newState
                        )
                    }
                    "ROSTER_REMOVE_STAFF" -> {
                        val pharmacistUid = payloadMap["pharmacistUid"] as? String ?: inProgressRecord.entityId
                        val role = payloadMap["role"] as? String
                        uploadResult = repository.deletePharmacist(
                            pharmacistUid = pharmacistUid,
                            branchId = inProgressRecord.branchId,
                            role = role
                        )
                    }
                    "ROSTER_STAFF_ACCESS" -> {
                        val targetUid = inProgressRecord.entityId
                        uploadResult = repository.saveUserBranchAccessRemote(
                            uid = targetUid,
                            branchId = inProgressRecord.branchId,
                            data = payloadMap
                        )
                    }
                }
            }

            uploadResult.fold(
                onSuccess = {
                    val syncedAt = System.currentTimeMillis()
                    val completed = dao.completeOutboxRecord(
                        id = inProgressRecord.id,
                        processingToken = inProgressRecord.processingToken,
                        syncedAt = syncedAt
                    )
                    if (completed != 1) {
                        Log.w("CloudSyncOutbox", "Outbox ${inProgressRecord.id} completion ignored because lease expired")
                    }
                },
                onFailure = { error ->
                    Log.e("CloudSyncOutbox", "Failed outbox upload for record ${inProgressRecord.id}", error)
                }
            )
        } catch (e: Exception) {
            Log.e("CloudSyncOutbox", "Outbox upload error", e)
        }
    }
}
