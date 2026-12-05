package com.example.work

import android.content.Context
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.data.InventoryExpiryRules
import com.example.data.PharmacyDatabase
import com.example.data.PharmacyRepository
import com.example.data.SupplierMapper
import com.example.data.inventoryRemoteDocumentId
import kotlinx.coroutines.flow.firstOrNull
import java.util.UUID

/**
 * Inventory outbox rows can be partial projections. A newer timestamped parent
 * write replaces the Firestore document, so rebuild every authoritative field
 * from the current Room row before publishing it.
 */
internal fun enrichInventoryPayloadFromRoom(
    item: com.example.data.InventoryItem,
    payload: Map<String, Any?>
): MutableMap<String, Any?> = payload.toMutableMap().apply {
    put("id", item.id)
    put("inventoryItemId", item.id)
    put("globalId", item.globalId)
    put("remoteDocumentId", inventoryRemoteDocumentId(item.branchId, item.globalId))
    put("branchId", item.branchId)
    put("name", item.name)
    put("dosage", item.dosage)
    put("stockQuantity", item.stockQuantity)
    put("minRequiredStock", item.minRequiredStock)
    put("category", item.category)
    put("price", item.price)
    put("expiryDate", item.expiryDate)
    put("batchNumber", item.batchNumber)
    put("supplier", item.supplier)
    put("unitForm", item.unitForm)
    put("lastSoldDate", item.lastSoldDate)
    put("totalSoldQuantity", item.totalSoldQuantity)
    put("imageUri", item.imageUri ?: "")
    put("brand", item.brand)
    put("salesStrategy", item.salesStrategy)
    put("isFastMoving", item.isFastMoving)
    put("lastUpdated", item.lastUpdated)
    put("lastReconciledAt", item.lastReconciledAt)
    put("originatingUserUid", item.originatingUserUid)
    // Empty is authoritative too: do not preserve a stale catalogue association.
    put("canonicalProductId", item.canonicalProductId.trim())
    put("lastPriceVerifiedAt", item.lastPriceVerifiedAt)
    put("priceReviewIntervalDays", item.priceReviewIntervalDays)
    put("replenishmentIntent", item.replenishmentIntent)
    put("prescriptionStatus", item.prescriptionStatus)
}

class CloudSyncWorker(
    appContext: Context, 
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        // A durable outbox row gets at most one delivery attempt per worker execution.
        // Later sync phases may drain newly-enqueued rows, but must not immediately retry
        // a transient failure and inflate retry counts or hammer an unavailable backend.
        val attemptedOutboxIdsThisRun = mutableSetOf<String>()
        return try {
            val database = PharmacyDatabase.getDatabase(applicationContext)
            val dao = database.pharmacyDao()
            val repository = PharmacyRepository(dao)
            val imageStorage = FirebaseInventoryImageStorage(applicationContext)
            val deviceRepository = com.example.data.device.DeviceRepository(applicationContext)
            
            // Unique Device ID to partition or identify source device under a single global dataset
            val deviceId = deviceRepository.getDeviceId()
            val deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}"
            val syncTime = System.currentTimeMillis()

            // Authoritative FirebaseAuth identity only: never fall back to cached_uid
            // because unauthenticated Firestore reads/writes always fail with PERMISSION_DENIED.
            val currentUserUid = repository.getCurrentUserUid()?.takeIf { it.isNotBlank() }

            // Flush any pending device registration only when authenticated or registering an
            // inactive/unauthenticated FCM token; active device writes require isAuth().
            if (currentUserUid != null || !deviceRepository.isDeviceActive()) {
                try {
                    deviceRepository.syncPendingRegistration()
                } catch (e: Exception) {
                    logFirestoreSyncDiagnostic("deviceRegistration", null, currentUserUid, e)
                }
            }

            var branchId: String? = null
            if (currentUserUid != null) {
                try {
                    branchId = repository.getPharmacistActiveBranchId(currentUserUid)
                } catch (e: Exception) {
                    logFirestoreSyncDiagnostic("getPharmacistActiveBranchId", null, currentUserUid, e)
                }
                if (branchId.isNullOrBlank()) {
                    branchId = try {
                        applicationContext.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                            .getString("cached_branch_id", null)?.takeIf { it.isNotBlank() }
                    } catch (e: Exception) {
                        null
                    }
                }
            }

            val isSystemAdmin = if (currentUserUid != null) {
                repository.getPharmacistIsSystemAdmin(currentUserUid)
            } else false

            val devicePrefs = try {
                applicationContext.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
            } catch (e: Exception) {
                null
            }
            val isPinned = devicePrefs?.getBoolean("device_owner_branch_pinned", false) ?: false
            val pinnedBranch = devicePrefs?.getString("device_owner_branch_id", null)?.takeIf { it.isNotBlank() }


            reconcileRescueProjections(dao, repository, currentUserUid, branchId)

            // Records blocked by an earlier session/branch mismatch must not become
            // permanent dead letters. Requeue only the narrowly-defined recoverable
            // cases after the current authenticated branch has been established.
            if (!branchId.isNullOrBlank()) {
                val recoverableBlocked = dao.getRecoverableBlockedOutboxRecords(branchId)
                for (record in recoverableBlocked) {
                    dao.updateOutboxRecord(
                        record.copy(
                            status = "PENDING",
                            lastAttemptAt = 0L,
                            errorMessage = null,
                            processingToken = ""
                        )
                    )
                }
            }

            drainDurableOutbox(
                dao = dao,
                repository = repository,
                deviceId = deviceId,
                deviceModel = deviceModel,
                branchId = branchId,
                currentUserUid = currentUserUid,
                isSystemAdmin = isSystemAdmin,
                isPinned = isPinned,
                pinnedBranch = pinnedBranch,
                imageStorage = imageStorage,
                attemptedOutboxIdsThisRun = attemptedOutboxIdsThisRun
            )

            // A worker run is only successful when the durable queue has drained.
            val remainingDurableOutbox = dao.getPendingOutboxRecords(System.currentTimeMillis() - (5 * 60 * 1000L))
            var hasRetryableOutbox = remainingDurableOutbox.any { record ->
                record.status == "PENDING" ||
                    (record.status == "FAILED" &&
                        record.errorMessage?.contains("Version conflict") != true &&
                        record.errorMessage?.startsWith("Inventory batch sync blocked:") != true) ||
                    (record.status == "IN_PROGRESS" && record.lastAttemptAt < System.currentTimeMillis() - (5 * 60 * 1000L))
            }

            val isUserAuthorized = if (currentUserUid.isNullOrBlank() || branchId.isNullOrBlank()) {
                false
            } else {
                isSystemAdmin || try {
                    repository.isUserAuthorizedForBranch(currentUserUid, branchId) ||
                        repository.getPharmacistActiveBranchId(currentUserUid) == branchId
                } catch (e: Exception) {
                    false
                }
            }
            val isTerminalBranchValid = !isPinned || pinnedBranch.isNullOrBlank() || pinnedBranch == branchId || isSystemAdmin


            // If branchId is resolved and user is authenticated & authorized, execute
            // either the lightweight outbox delivery or a full remote reconciliation.
            var completedAuthorizedSync = false
            if (!branchId.isNullOrBlank() && currentUserUid != null && isUserAuthorized && isTerminalBranchValid) {
                val outboxOnly = inputData.getString(CloudSyncScheduler.INPUT_SYNC_MODE) ==
                    CloudSyncScheduler.MODE_OUTBOX_ONLY

                if (!outboxOnly) {
                    syncBranchCustomersAndClinical(dao, repository, branchId, syncTime)
                    syncBranchLaboratoryRecords(dao, repository, branchId, syncTime)
                    syncBranchEngagements(dao, repository, branchId, syncTime)
                    syncBranchInventoryAndTasks(dao, repository, branchId, syncTime, imageStorage)
                    syncBranchSalesAndReceipts(dao, repository, branchId, syncTime)
                    syncBranchProcurement(dao, repository, branchId, syncTime)
                    enqueueLegacyLedgerRowsForSync(dao, branchId, currentUserUid)
                    drainDurableOutbox(
                        dao = dao, repository = repository, deviceId = deviceId, deviceModel = deviceModel,
                        branchId = branchId, currentUserUid = currentUserUid, isSystemAdmin = isSystemAdmin,
                        isPinned = isPinned, pinnedBranch = pinnedBranch, imageStorage = imageStorage,
                        attemptedOutboxIdsThisRun = attemptedOutboxIdsThisRun
                    )
                    syncBranchLedgerEntries(dao, repository, branchId)
                    // Mark the branch's first full hydration only after every authoritative
                    // reconciliation phase has completed.
                    CloudSyncScheduler.markInitialReconciliationComplete(applicationContext, branchId)
                }

                val pendingAfterSync = dao.getPendingOutboxRecords(System.currentTimeMillis() - (5 * 60 * 1000L))
                hasRetryableOutbox = pendingAfterSync.any { record ->
                    record.status == "PENDING" ||
                        (record.status == "FAILED" &&
                        record.errorMessage?.contains("Version conflict") != true &&
                        record.errorMessage?.startsWith("Inventory batch sync blocked:") != true) ||
                        (record.status == "IN_PROGRESS" && record.lastAttemptAt < System.currentTimeMillis() - (5 * 60 * 1000L))
                }
                completedAuthorizedSync = true
            }

            if (currentUserUid != null && hasRetryableOutbox) {
                android.util.Log.w(
                    "CloudSyncWorker",
                    "Sync run completed with durable outbox records still pending/failed; requesting WorkManager retry."
                )
                Result.retry()
            } else {
                if (completedAuthorizedSync) {
                    CloudSyncScheduler.markLastSuccessfulSync(applicationContext)
                }
                Result.success()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // WorkManager cancellation is a control signal, not a sync failure.
            // Propagate it so stopped/replaced workers release their resources promptly.
            throw e
        } catch (e: Exception) {
            logFirestoreSyncDiagnostic("doWork", null, null, e)
            android.util.Log.e("CloudSyncWorker", "Error in CloudSyncWorker: ${e.message}", e)
            Result.retry()
        }
    }

    private suspend fun reconcileRescueProjections(
        dao: com.example.data.PharmacyDao,
        repository: PharmacyRepository,
        currentUserUid: String?,
        branchId: String?
    ) {
            // ==========================================
            // 0. Rescue Projection Reconciliation
            // ==========================================
            // A source-branch Rescue handoff projection may be BLOCKED on this
            // terminal because the active user belongs to the destination branch.
            // The atomic handoff confirmation is authoritative, so once its event
            // exists remotely the local projection no longer needs to remain BLOCKED.
            try {
                if (currentUserUid != null) {
                    val blockedRescueProjections = dao.getBlockedRescueHandoffInventoryOutboxes()
                    for (record in blockedRescueProjections) {
                        try {
                            val payload = org.json.JSONObject(record.payloadJson)
                            val transferId = payload.optString("rescueHandoffTransferId")
                            val listingId = payload.optString("rescueHandoffListingId")
                            val sourceBatchGlobalId = payload.optString("rescueHandoffSourceBatchGlobalId")
                            if (transferId.isBlank() || listingId.isBlank() || sourceBatchGlobalId.isBlank()) continue

                            val remoteEvent = repository.getRemoteDocument(
                                "rescue_transfer_events",
                                transferId
                            ).getOrNull() ?: continue

                            val remoteTransferId = (remoteEvent["transferId"] as? String).orEmpty()
                            val remoteListingId = (remoteEvent["listingId"] as? String).orEmpty()
                            val remoteBatchId = (remoteEvent["sourceBatchGlobalId"] as? String).orEmpty()
                            val remoteSourceBranchId = (remoteEvent["sourceBranchId"] as? String).orEmpty()
                            val remoteDestinationBranchId = (remoteEvent["destinationBranchId"] as? String).orEmpty()
                            val remoteClaimantUid = (remoteEvent["claimantUid"] as? String).orEmpty()
                            val remoteQuantity = (remoteEvent["quantity"] as? Number)?.toInt() ?: -1
                            val remoteListing = repository.getRemoteDocument(
                                "expiry_rescue_listings",
                                listingId
                            ).getOrNull()
                            val remoteListingStatus = (remoteListing?.get("status") as? String).orEmpty()
                            val remoteListingQuantity = (remoteListing?.get("quantity") as? Number)?.toInt() ?: -1
                            val remoteListingSourceBranchId = (remoteListing?.get("handoffSourceBranchId") as? String).orEmpty()
                            val remoteListingDestinationBranchId = (remoteListing?.get("handoffDestinationBranchId") as? String).orEmpty()
                            val remoteListingTransferId = (remoteListing?.get("handoffTransferId") as? String).orEmpty()

                            if (
                                remoteTransferId == transferId &&
                                remoteListingId == listingId &&
                                remoteBatchId == sourceBatchGlobalId &&
                                remoteSourceBranchId == record.branchId &&
                                remoteDestinationBranchId.isNotBlank() &&
                                remoteClaimantUid.isNotBlank() &&
                                remoteQuantity > 0 &&
                                remoteListingStatus.equals("In custody", ignoreCase = true) &&
                                remoteListingTransferId == transferId &&
                                remoteListingSourceBranchId == remoteSourceBranchId &&
                                remoteListingDestinationBranchId == remoteDestinationBranchId &&
                                remoteListingQuantity == remoteQuantity
                            ) {
                                dao.updateOutboxRecord(
                                    record.copy(
                                        status = "SYNCED",
                                        lastAttemptAt = System.currentTimeMillis(),
                                        errorMessage = null
                                    )
                                )
                            }
                        } catch (e: Exception) {
                            android.util.Log.w(
                                "CloudSyncWorker",
                                "Rescue handoff projection reconciliation skipped for outbox " + record.id,
                                e
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("CloudSyncWorker", "Rescue projection reconciliation failed", e)
            }

            // ==========================================
            // 0. Rescue custody projection reconciliation
            // ==========================================
            // Re-read remote Rescue listing quantity/status so a device resuming
            // after an interrupted sale can converge its local custody projection.
            try {
                if (!branchId.isNullOrBlank()) {
                    val localCustody = dao.getRescueCustodyForBranchDirect(branchId)
                    for (custody in localCustody) {
                        if (custody.firestoreListingId.isBlank()) continue
                        try {
                            val remoteListing = repository.getRemoteDocument(
                                "expiry_rescue_listings",
                                custody.firestoreListingId
                            ).getOrNull() ?: continue
                            val remoteClaimant = (remoteListing["claimantUid"] as? String).orEmpty()
                            val remoteBranch = (remoteListing["claimantBranchId"] as? String).orEmpty()
                            val remoteQty = (remoteListing["quantity"] as? Number)?.toInt() ?: continue
                            val remoteStatus = (remoteListing["status"] as? String).orEmpty()
                            if (remoteClaimant != custody.claimantUid || remoteBranch != custody.recipientBranchId) continue
                            if (remoteQty < 0 || remoteQty > custody.quantityReceived) continue
                            // Reconciliation may only converge local custody toward an
                            // already-authoritative remote sale. It must never reopen a locally
                            // SOLD custody or increase quantity from a stale remote projection.
                            val expectedStatus = when {
                                remoteStatus.equals("Sold", ignoreCase = true) && remoteQty == 0 -> "SOLD"
                                remoteStatus.equals("In custody", ignoreCase = true) &&
                                    custody.status != "SOLD" &&
                                    remoteQty <= custody.quantityRemaining -> "IN_CUSTODY"
                                else -> null
                            }
                            if (expectedStatus != null &&
                                (custody.quantityRemaining != remoteQty || custody.status != expectedStatus)
                            ) {
                                dao.updateRescueCustody(
                                    custody.copy(
                                        quantityRemaining = remoteQty,
                                        status = expectedStatus,
                                        updatedAt = System.currentTimeMillis()
                                    )
                                )
                            }
                        } catch (e: Exception) {
                            android.util.Log.w(
                                "CloudSyncWorker",
                                "Rescue custody reconciliation skipped for listing " + custody.firestoreListingId,
                                e
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("CloudSyncWorker", "Rescue custody reconciliation failed", e)
            }

            // ==========================================
            // 0.5 Reconcile legacy duplicate authoritative Rescue outboxes
            // ==========================================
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
                    val canonical = records.minWithOrNull(compareBy<com.example.data.sync.SyncOutboxRecord> { it.createdAt }.thenBy { it.id })
                        ?: continue

                    // Legacy devices could create sibling authoritative records because
                    // clientTransactionId was not historically unique. Never silently
                    // choose between divergent records: preserve the oldest canonical
                    // record and quarantine every later sibling for explicit review.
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
                android.util.Log.w(
                    "CloudSyncWorker",
                    "Legacy Rescue authoritative outbox reconciliation failed",
                    e
                )
            }

    }

    private suspend fun drainDurableOutbox(
        dao: com.example.data.PharmacyDao,
        repository: PharmacyRepository,
        deviceId: String,
        deviceModel: String,
        branchId: String?,
        currentUserUid: String?,
        isSystemAdmin: Boolean,
        isPinned: Boolean,
        pinnedBranch: String?,
        imageStorage: InventoryImageStorage,
        attemptedOutboxIdsThisRun: MutableSet<String>
    ) {
            // ==========================================
            // 0. Drain Durable Outbox
            // ==========================================
            try {
                val stuckThreshold = System.currentTimeMillis() - (5 * 60 * 1000L)
                val pendingOutbox = dao.getPendingOutboxRecords(stuckThreshold)
                for (record in pendingOutbox) {
                    // The same worker run can drain twice (before and after branch sync).
                    // Skip records already attempted earlier in this run; WorkManager owns retries.
                    if (!attemptedOutboxIdsThisRun.add(record.id.toString())) continue
                    // Rescue handoff inventory mutations are owned by the
                    // RESCUE_HANDOFF_CONFIRM atomic transaction. The related generic
                    // inventory outboxes are projections of that transaction, not
                    // independent mutations. Keep them BLOCKED until the confirmation
                    // succeeds, otherwise an inventory UPSERT can race the atomic
                    // handoff and apply the source/destination stock change twice.
                    val isRescueHandoffInventoryOutbox = record.entityType in setOf("INVENTORY", "INVENTORY_BATCH") &&
                        record.operationType == "UPSERT" &&
                        try {
                            val rescuePayload = org.json.JSONObject(record.payloadJson)
                            rescuePayload.optString("rescueHandoffTransferId").isNotBlank() &&
                                rescuePayload.optString("rescueHandoffListingId").isNotBlank() &&
                                rescuePayload.optString("rescueHandoffSourceBatchGlobalId").isNotBlank()
                        } catch (_: Exception) {
                            false
                        }
                    if (record.branchId.isBlank()) {
                        dao.updateOutboxRecord(
                            record.copy(
                                status = "BLOCKED",
                                errorMessage = "Outbox record missing branchId lineage"
                            )
                        )
                        continue
                    }
                    if (record.originatingUserUid.isBlank()) {
                        dao.updateOutboxRecord(
                            record.copy(
                                status = "BLOCKED",
                                errorMessage = "Outbox record missing originatingUserUid lineage"
                            )
                        )
                        continue
                    }
                    if (currentUserUid == null) {
                        // Skip without altering status until user authenticates
                        continue
                    }
                    if (!isSystemAdmin) {
                        if (branchId.isNullOrBlank()) {
                            android.util.Log.w(
                                "CloudSyncWorker",
                                "Outbox record ${record.id} cannot be processed by non-admin user ($currentUserUid) with missing branchId. Marking BLOCKED."
                            )
                            dao.updateOutboxRecord(
                                record.copy(
                                    status = "BLOCKED",
                                    errorMessage = "Non-admin user $currentUserUid authorized branch is unknown or missing"
                                )
                            )
                            continue
                        }
                        if (branchId != record.branchId && !isRescueHandoffInventoryOutbox) {
                            android.util.Log.w(
                                "CloudSyncWorker",
                                "Outbox record ${record.id} branch (${record.branchId}) differs from active user branch ($branchId). Marking BLOCKED."
                            )
                            dao.updateOutboxRecord(
                                record.copy(
                                    status = "BLOCKED",
                                    errorMessage = "User $currentUserUid not authorized for branch ${record.branchId}"
                                )
                            )
                            continue
                        }
                    }

                    // Terminal pin enforcement: if physical terminal is pinned, reject cross-branch outbox operations
                    if (isPinned && !pinnedBranch.isNullOrBlank() && pinnedBranch != record.branchId && !isSystemAdmin && !isRescueHandoffInventoryOutbox) {
                        android.util.Log.w(
                            "CloudSyncWorker",
                            "Outbox record ${record.id} branch (${record.branchId}) differs from terminal pinned branch ($pinnedBranch). Marking BLOCKED."
                        )
                        dao.updateOutboxRecord(
                            record.copy(
                                status = "BLOCKED",
                                errorMessage = "Terminal mismatch: pinned to $pinnedBranch, record belongs to ${record.branchId}"
                            )
                        )
                        continue
                    }

                    // Authoritative Rescue mutations are actor-bound: an offline Rescue
                    // transaction must never be replayed by a different user, even if that
                    // user is otherwise authorized for the same branch.
                    val isAuthoritativeRescueOutbox = record.entityType in setOf(
                        "RESCUE_HANDOFF",
                        "RESCUE_SALE",
                        "RESCUE_SETTLEMENT"
                    ) && record.operationType in setOf(
                        "RESCUE_HANDOFF_CONFIRM",
                        "RESCUE_SALE_CONFIRM",
                        "RESCUE_SETTLEMENT_CONFIRM"
                    )
                    if (isAuthoritativeRescueOutbox) {
                        val payloadActor = try {
                            org.json.JSONObject(record.payloadJson).optString(
                                when (record.entityType) {
                                    "RESCUE_HANDOFF" -> "claimantUid"
                                    "RESCUE_SALE" -> "claimantUid"
                                    "RESCUE_SETTLEMENT" -> "actorUid"
                                    else -> ""
                                }
                            )
                        } catch (_: Exception) {
                            ""
                        }
                        val payloadBranch = try {
                            org.json.JSONObject(record.payloadJson).optString(
                                when (record.entityType) {
                                    "RESCUE_HANDOFF" -> "claimantBranchId"
                                    "RESCUE_SALE" -> "claimantBranchId"
                                    "RESCUE_SETTLEMENT" -> "sourceBranchId"
                                    else -> ""
                                }
                            )
                        } catch (_: Exception) {
                            ""
                        }

                        if (payloadActor.isBlank() || payloadActor != record.originatingUserUid) {
                            dao.updateOutboxRecord(
                                record.copy(
                                    status = "BLOCKED",
                                    errorMessage = "Rescue transaction payload actor does not match immutable outbox originator"
                                )
                            )
                            continue
                        }
                        if (payloadBranch.isBlank() || payloadBranch != record.branchId) {
                            dao.updateOutboxRecord(
                                record.copy(
                                    status = "BLOCKED",
                                    errorMessage = "Rescue transaction payload branch does not match immutable outbox branch"
                                )
                            )
                            continue
                        }

                        // Rescue transaction actor identity is immutable. System Administrator
                        // authority may cross branch boundaries, but it must never impersonate
                        // the user who originated an authoritative Rescue mutation.
                        if (currentUserUid != record.originatingUserUid) {
                            dao.updateOutboxRecord(
                                record.copy(
                                    status = "BLOCKED",
                                    errorMessage = "Rescue transaction actor mismatch: current user " + currentUserUid +
                                        " cannot replay record owned by " + record.originatingUserUid
                                )
                            )
                            continue
                        }
                        if (!isSystemAdmin && (branchId.isNullOrBlank() || branchId != record.branchId)) {
                            dao.updateOutboxRecord(
                                record.copy(
                                    status = "BLOCKED",
                                    errorMessage = "Rescue transaction branch mismatch: active branch " +
                                        (branchId ?: "<unknown>") + " cannot replay record for " + record.branchId
                                )
                            )
                            continue
                        }
                    }

                    // User authority check for cross-user offline records
                    if (!isSystemAdmin && currentUserUid != record.originatingUserUid) {
                        val isAuthorized = try {
                            repository.isUserAuthorizedForBranch(currentUserUid, record.branchId)
                        } catch (e: Exception) {
                            false
                        }
                        if (!isAuthorized) {
                            dao.updateOutboxRecord(
                                record.copy(
                                    status = "BLOCKED",
                                    errorMessage = "Current user $currentUserUid not authorized for record branch ${record.branchId}"
                                )
                            )
                            continue
                        }
                    }

                    if (isRescueHandoffInventoryOutbox) {
                        dao.updateOutboxRecord(
                            record.copy(
                                status = "BLOCKED",
                                errorMessage = "Rescue handoff inventory projection is gated by RESCUE_HANDOFF_CONFIRM"
                            )
                        )
                        continue
                    }

                    // Atomically claim the record before attempting network I/O.
                    // This closes the double-worker race where two overlapping
                    // CloudSyncWorker executions both read the same PENDING/FAILED
                    // row and independently replay the same remote mutation.
                    val attemptAt = System.currentTimeMillis()
                    val processingToken = UUID.randomUUID().toString()
                    val claimed = dao.tryClaimOutboxRecord(
                        id = record.id,
                        attemptAt = attemptAt,
                        stuckThresholdMs = stuckThreshold,
                        processingToken = processingToken
                    )
                    if (claimed != 1) {
                        // Another worker owns the record, or it changed state while
                        // this worker was preparing the request.
                        continue
                    }

                    val inProgressRecord = record.copy(
                        status = "IN_PROGRESS",
                        lastAttemptAt = attemptAt,
                        errorMessage = null,
                        processingToken = processingToken
                    )

                    // Process Outbox Record based on entityType and operationType
                    try {
                        val payloadMap = try {
                            val jsonObject = org.json.JSONObject(inProgressRecord.payloadJson)
                            val map = mutableMapOf<String, Any?>()
                            val keys = jsonObject.keys()
                            while (keys.hasNext()) {
                                val key = keys.next()
                                val value = jsonObject.get(key)
                                map[key] = if (value == org.json.JSONObject.NULL) null else value
                            }
                            map
                        } catch (ex: Exception) {
                            emptyMap<String, Any?>()
                        }


                        val uploadResult = executeOutboxUpload(
                            inProgressRecord = inProgressRecord,
                            payloadMap = payloadMap,
                            repository = repository,
                            dao = dao,
                            deviceId = deviceId,
                            deviceModel = deviceModel,
                            imageStorage = imageStorage,
                            currentUserUid = currentUserUid
                        )
                        uploadResult.fold(
                            onSuccess = {
                                val syncedAt = System.currentTimeMillis()
                                val completed = dao.completeOutboxRecord(
                                    id = inProgressRecord.id,
                                    processingToken = inProgressRecord.processingToken,
                                    syncedAt = syncedAt
                                )
                                if (completed != 1) {
                                    android.util.Log.w(
                                        "CloudSyncWorker",
                                        "Outbox ${inProgressRecord.id} completion ignored because its processing lease is no longer owned by this worker"
                                    )
                                }

                                if (completed == 1 &&
                                    inProgressRecord.entityType == "RESCUE_SALE"
                                ) {
                                    val saleTransactionId = (
                                        payloadMap["saleTransactionId"] as? String
                                    )?.takeIf { it.isNotBlank() }
                                        ?: inProgressRecord.clientTransactionId.removeSuffix(":RESCUE")
                                    val listingId = (payloadMap["listingId"] as? String).orEmpty()
                                    val claimantUid = (payloadMap["claimantUid"] as? String).orEmpty()
                                    val claimantBranchId = (payloadMap["claimantBranchId"] as? String).orEmpty()
                                    if (
                                        saleTransactionId.isNotBlank() &&
                                        listingId.isNotBlank() &&
                                        claimantUid.isNotBlank() &&
                                        claimantBranchId.isNotBlank()
                                    ) {
                                        dao.acknowledgeRescueSaleCanonicalOutbox(
                                            saleTransactionId = saleTransactionId,
                                            listingId = listingId,
                                            claimantUid = claimantUid,
                                            claimantBranchId = claimantBranchId,
                                            syncedAt = syncedAt
                                        )
                                    }
                                }

                                // RESCUE_HANDOFF_CONFIRM is an atomic remote transaction:
                                // it already applies the source/destination inventory and
                                // batch mutations. A successful confirmation therefore
                                // acknowledges the physical inventory outboxes that were
                                // created alongside the local Room transaction. This is
                                // essential when the source-branch outbox was blocked on
                                // this terminal because the active user belongs to the
                                // destination branch.
                                if (
                                    completed == 1 &&
                                    inProgressRecord.entityType == "RESCUE_HANDOFF" &&
                                    inProgressRecord.operationType == "RESCUE_HANDOFF_CONFIRM"
                                ) {
                                    val transferId = (
                                        payloadMap["transferId"] as? String
                                    )?.takeIf { it.isNotBlank() }
                                        ?: inProgressRecord.clientTransactionId
                                    if (transferId.isNotBlank()) {
                                        dao.acknowledgeRescueHandoffInventoryOutboxes(
                                            transferId = transferId,
                                            listingId = (payloadMap["listingId"] as? String).orEmpty(),
                                            sourceBatchGlobalId = (payloadMap["sourceBatchGlobalId"] as? String).orEmpty(),
                                            syncedAt = syncedAt
                                        )
                                    }
                                }
                            },
                            onFailure = { err ->
                                logFirestoreSyncDiagnostic(
                                    "outbox:${inProgressRecord.entityType}:${inProgressRecord.operationType}",
                                    inProgressRecord.branchId,
                                    currentUserUid,
                                    err
                                )
                                if (inProgressRecord.entityType == "CUSTOMER") {
                                    android.util.Log.e(
                                        "CloudSyncWorker",
                                        "Customer Firestore upsert failed for branch ${inProgressRecord.branchId}, " +
                                            "local customer ${inProgressRecord.entityId}; durable outbox will remain retryable.",
                                        err
                                    )
                                }
                                val failedAt = System.currentTimeMillis()
                                val failed = dao.failOutboxRecord(
                                    id = inProgressRecord.id,
                                    processingToken = inProgressRecord.processingToken,
                                    failedAt = failedAt,
                                    errorMessage = err.localizedMessage
                                )
                                if (failed != 1) {
                                    android.util.Log.w(
                                        "CloudSyncWorker",
                                        "Outbox ${inProgressRecord.id} failure ignored because its processing lease is no longer owned by this worker"
                                    )
                                }
                            }
                        )
                    } catch (ex: Exception) {
                        val failedAt = System.currentTimeMillis()
                        val failed = dao.failOutboxRecord(
                            id = inProgressRecord.id,
                            processingToken = inProgressRecord.processingToken,
                            failedAt = failedAt,
                            errorMessage = ex.localizedMessage
                        )
                        if (failed != 1) {
                            android.util.Log.w(
                                "CloudSyncWorker",
                                "Outbox ${inProgressRecord.id} exception ignored because its processing lease is no longer owned by this worker"
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }

    }

    private suspend fun executeOutboxUpload(
        inProgressRecord: com.example.data.sync.SyncOutboxRecord,
        payloadMap: Map<String, Any?>,
        repository: PharmacyRepository,
        dao: com.example.data.PharmacyDao,
        deviceId: String,
        deviceModel: String,
        imageStorage: InventoryImageStorage,
        currentUserUid: String?
    ): kotlin.Result<Unit> {
        // Backfill old supplier outboxes that were written with "{}" before
        // SupplierMapper was connected. Hydrate from the branch-scoped local row
        // so existing queued supplier registrations/updates can recover in place.
        val resolvedPayloadMap: Map<String, Any?> =
            if (
                inProgressRecord.entityType == "SUPPLIER" &&
                inProgressRecord.operationType != "DELETE" &&
                payloadMap.isEmpty()
            ) {
                val localSupplier = dao.getSupplierByGlobalId(inProgressRecord.entityId)
                    ?.takeIf {
                        it.globalId == inProgressRecord.entityId &&
                            it.branchId == inProgressRecord.branchId
                    }
                if (localSupplier == null) {
                    return kotlin.Result.failure(
                        IllegalStateException(
                            "Legacy supplier outbox payload is empty and no matching local supplier exists " +
                                "for branch ${inProgressRecord.branchId} / ${inProgressRecord.entityId}."
                        )
                    )
                }
                SupplierMapper.toMap(localSupplier)
            } else {
                payloadMap
            }

        if (inProgressRecord.entityType == "OUTBOUND_MESSAGE") {
            return processOutboundMessageOutbox(
                record = inProgressRecord,
                payload = resolvedPayloadMap,
                dao = dao,
                repository = repository,
                currentUserUid = currentUserUid
            )
        }

        // Dispense item writes have stricter Firestore identity rules. Validate the
        // local outbox envelope before network I/O so malformed/stale records produce
        // actionable errors instead of an opaque permission denial.
        if (inProgressRecord.entityType == "DISPENSE_ITEM" &&
            inProgressRecord.operationType != "DELETE"
        ) {
            val payloadGlobalId = (resolvedPayloadMap["globalId"] as? String).orEmpty()
            val payloadBranchId = (resolvedPayloadMap["branchId"] as? String).orEmpty()
            val sessionId = (resolvedPayloadMap["sessionId"] as? String).orEmpty()
            val addedByUid = (resolvedPayloadMap["addedByUid"] as? String).orEmpty()
            val originatingUserUid = (resolvedPayloadMap["originatingUserUid"] as? String).orEmpty()
            val version = (resolvedPayloadMap["version"] as? Number)?.toLong()
                ?: resolvedPayloadMap["version"]?.toString()?.toLongOrNull()

            val invalidIdentity = when {
                payloadGlobalId.isBlank() || payloadGlobalId != inProgressRecord.entityId ->
                    "Dispense item outbox identity mismatch: entityId must equal payload globalId."
                payloadBranchId.isBlank() || payloadBranchId != inProgressRecord.branchId ->
                    "Dispense item branch mismatch: outbox branchId must equal payload branchId."
                sessionId.isBlank() ->
                    "Dispense item payload is missing sessionId."
                addedByUid.isBlank() || originatingUserUid.isBlank() ->
                    "Dispense item payload is missing actor/originating user identity."
                version == null || version < 1L ->
                    "Dispense item payload has an invalid version."
                else -> null
            }
            if (invalidIdentity != null) {
                return kotlin.Result.failure(IllegalStateException(invalidIdentity))
            }
        }

        var uploadResult: kotlin.Result<Unit> = kotlin.Result.failure(Exception("Unknown entityType"))
                        if (inProgressRecord.operationType == "DELETE") {
                            val targetCollection = when (inProgressRecord.entityType) {
                                "CUSTOMER" -> "branch_customers"
                                "INVENTORY" -> "branch_inventory"
                                "INVENTORY_BATCH" -> "branch_inventory"
                                "CUSTOMER_MEDICATION" -> "branch_customer_medications"
                                "INTERVENTION" -> "branch_interventions"
                                "TASK" -> "branch_operation_tasks"
                                "RECEIPT" -> "branch_receipts"
                                "PAYMENT" -> "branch_payments"
                                "PAYMENT_TRANSACTION" -> "branch_payments"
                                "SALE" -> "medication_sales"
                                "SALE_TRANSACTION" -> "branch_sale_transactions"
                                "SALE_LINE_ITEM" -> "branch_sale_line_items"
                                "SUPPLIER" -> "suppliers"
                                "PURCHASE_ORDER" -> "branch_purchase_orders"
                                "PURCHASE_ORDER_LINE" -> "branch_purchase_order_lines"
                                "PURCHASE_RECEIPT" -> "branch_purchase_receipts"
                                "APP_NOTIFICATION" -> "branch_app_notifications"
                                "CUSTOMER_ALERT" -> "branch_customer_alerts"
                                "ENGAGEMENT" -> "branch_engagements"
                                "DISPENSE_SESSION" -> "branch_dispense_sessions"
                                "DISPENSE_ITEM" -> "branch_dispense_items"
                                "DISPENSE_ACTIVITY" -> "branch_dispense_activities"
                                "LABORATORY_REPORT" -> "branch_laboratory_reports"
                                "LABORATORY_RESULT" -> "branch_laboratory_results"
                                "LABORATORY_AUDIT" -> "branch_laboratory_audit"
                                else -> null
                            }
                            if (inProgressRecord.entityType == "ROSTER_REMOVE_STAFF" || inProgressRecord.entityType == "ROSTER_STAFF_ACCESS") {
                                val targetUid = resolvedPayloadMap["pharmacistUid"] as? String ?: inProgressRecord.entityId
                                val targetRole = resolvedPayloadMap["role"] as? String
                                uploadResult = repository.deletePharmacist(targetUid, inProgressRecord.branchId, targetRole)
                            } else if (targetCollection != null) {
                                val taskGlobalId = (resolvedPayloadMap["taskGlobalId"] as? String)
                                    ?.takeIf { it.isNotBlank() }
                                val stableDeleteGlobalId = (payloadMap["globalId"] as? String)
                                    ?.takeIf { it.isNotBlank() }
                                if (
                                    inProgressRecord.entityType in setOf("CUSTOMER", "INVENTORY") &&
                                    stableDeleteGlobalId != null
                                ) {
                                    // Resolve the actual Firestore document key from the
                                    // branch-scoped stable identity. Room IDs are device-local,
                                    // and older inventory documents may use a legacy key.
                                    val remoteDocsResult = repository.getRemoteDocumentsWhereEqualsPreservingPayloadId(
                                        targetCollection,
                                        "branchId",
                                        inProgressRecord.branchId
                                    )
                                    uploadResult = remoteDocsResult.fold(
                                        onSuccess = { remoteDocs ->
                                            val matches = remoteDocs.filter { doc ->
                                                (doc["branchId"] as? String) == inProgressRecord.branchId &&
                                                    (doc["globalId"] as? String) == stableDeleteGlobalId &&
                                                    (inProgressRecord.entityType != "INVENTORY" ||
                                                        (doc["entityType"] as? String) != "INVENTORY_BATCH")
                                            }
                                            val remoteIds = matches.mapNotNull { doc ->
                                                (doc["firestoreDocumentId"] as? String)
                                                    ?.takeIf { it.isNotBlank() }
                                                    ?: (doc["remoteDocumentId"] as? String)
                                                        ?.takeIf { it.isNotBlank() }
                                            }.distinct()
                                            if (remoteIds.isEmpty()) {
                                                val fallbackDocId = (payloadMap["remoteDocumentId"] as? String)
                                                    ?.takeIf { it.isNotBlank() }
                                                    ?: "${inProgressRecord.branchId}_${inProgressRecord.entityId}"
                                                repository.deleteRemoteDocument(targetCollection, fallbackDocId)
                                            } else {
                                                var deleteFailure: Throwable? = null
                                                for (remoteId in remoteIds) {
                                                    val result = repository.deleteRemoteDocument(targetCollection, remoteId)
                                                    if (result.isFailure) {
                                                        deleteFailure = result.exceptionOrNull()
                                                        break
                                                    }
                                                }
                                                if (deleteFailure == null) kotlin.Result.success(Unit)
                                                else kotlin.Result.failure(deleteFailure!!)
                                            }
                                        },
                                        onFailure = { error -> kotlin.Result.failure(error) }
                                    )
                                } else if (inProgressRecord.entityType == "TASK" && taskGlobalId == null) {
                                    // A legacy task's Room ID is installation-local and must never
                                    // be used as a fallback remote deletion key.
                                    uploadResult = kotlin.Result.failure(
                                        IllegalStateException(
                                            "Task delete blocked: missing stable taskGlobalId; refusing numeric-ID fallback."
                                        )
                                    )
                                } else {
                                    val docId = if (inProgressRecord.entityType == "TASK") {
                                        "${inProgressRecord.branchId}_${taskGlobalId}"
                                    } else if ((inProgressRecord.entityType == "SALE" || inProgressRecord.entityType == "SALE_TRANSACTION") && inProgressRecord.clientTransactionId.isNotBlank()) {
                                        inProgressRecord.clientTransactionId
                                    } else if (inProgressRecord.entityType == "PAYMENT" || inProgressRecord.entityType == "PAYMENT_TRANSACTION" || inProgressRecord.entityType == "PURCHASE_ORDER" || inProgressRecord.entityType == "PURCHASE_RECEIPT") {
                                        inProgressRecord.entityId.ifBlank { inProgressRecord.clientTransactionId }
                                    } else if (inProgressRecord.entityType == "SUPPLIER") {
                                        // Supplier UPSERTs use Supplier.globalId as the stable Firestore
                                        // document ID; DELETE must target the exact same document.
                                        inProgressRecord.entityId
                                    } else if (inProgressRecord.entityType == "INVENTORY_BATCH") {
                                        "${inProgressRecord.branchId}_batch_${inProgressRecord.entityId}"
                                    } else if (inProgressRecord.entityType == "SALE_LINE_ITEM" || inProgressRecord.entityType == "PURCHASE_ORDER_LINE") {
                                        "${inProgressRecord.branchId}_line_${inProgressRecord.entityId}"
                                    } else {
                                        "${inProgressRecord.branchId}_${inProgressRecord.entityId}"
                                    }
                                    uploadResult = repository.deleteRemoteDocument(targetCollection, docId)
                                }
                            }
                        } else {
                            when (inProgressRecord.entityType) {
                                "LEDGER_ENTRY" -> {
                                    val globalId = (resolvedPayloadMap["globalId"] as? String).orEmpty().trim()
                                    val payloadBranch = (resolvedPayloadMap["branchId"] as? String).orEmpty().trim()
                                    if (globalId.isBlank() || globalId != inProgressRecord.entityId ||
                                        payloadBranch.isBlank() || payloadBranch != inProgressRecord.branchId || resolvedPayloadMap.isEmpty()) {
                                        uploadResult = kotlin.Result.failure(IllegalStateException("Ledger outbox identity/branch validation failed"))
                                    } else {
                                        uploadResult = repository.upsertRemoteDocument("branch_inventory_ledger_entries", globalId, resolvedPayloadMap)
                                    }
                                }
                                "ENGAGEMENT" -> {
                                    val docId = inProgressRecord.entityId
                                    if (docId.isNotBlank() && resolvedPayloadMap.isNotEmpty()) {
                                        uploadResult = repository.upsertRemoteDocument("branch_engagements", docId, resolvedPayloadMap)
                                    }
                                }
                                "DISPENSE_SESSION" -> {
                                    val docId = inProgressRecord.entityId
                                    if (docId.isNotBlank() && resolvedPayloadMap.isNotEmpty()) {
                                        uploadResult = repository.upsertRemoteDocument("branch_dispense_sessions", docId, resolvedPayloadMap)
                                    }
                                }
                                "DISPENSE_ITEM" -> {
                                    val docId = inProgressRecord.entityId
                                    if (docId.isNotBlank() && resolvedPayloadMap.isNotEmpty()) {
                                        uploadResult = repository.upsertRemoteDocument("branch_dispense_items", docId, resolvedPayloadMap)
                                    }
                                }
                                "DISPENSE_ACTIVITY" -> {
                                    val docId = inProgressRecord.entityId
                                    if (docId.isNotBlank() && resolvedPayloadMap.isNotEmpty()) {
                                        uploadResult = repository.upsertRemoteDocument("branch_dispense_activities", docId, resolvedPayloadMap)
                                    }
                                }
                                "SUPPLIER" -> {
                                    val payloadGlobalId =
                                        (resolvedPayloadMap["globalId"] as? String)?.trim().orEmpty()
                                    val docId = inProgressRecord.entityId.trim().ifBlank { payloadGlobalId }
                                    if (
                                        docId.isBlank() ||
                                        payloadGlobalId.isBlank() ||
                                        docId != payloadGlobalId ||
                                        resolvedPayloadMap.isEmpty()
                                    ) {
                                        uploadResult = kotlin.Result.failure(
                                            IllegalStateException(
                                                "Supplier outbox identity mismatch: entityId '$docId' must equal " +
                                                    "payload globalId '$payloadGlobalId'."
                                            )
                                        )
                                    } else {
                                        uploadResult = repository.upsertSupplierDocument(docId, resolvedPayloadMap)
                                    }
                                }
                                "PURCHASE_ORDER" -> {
                                    val docId = inProgressRecord.entityId.ifBlank { inProgressRecord.clientTransactionId }
                                    if (docId.isNotBlank() && resolvedPayloadMap.isNotEmpty()) {
                                        uploadResult = repository.upsertRemoteDocument("branch_purchase_orders", docId, resolvedPayloadMap)
                                    }
                                }
                                "PURCHASE_ORDER_LINE" -> {
                                    val docId = "${inProgressRecord.branchId}_line_${inProgressRecord.entityId}"
                                    if (resolvedPayloadMap.isNotEmpty()) {
                                        uploadResult = repository.upsertRemoteDocument("branch_purchase_order_lines", docId, resolvedPayloadMap)
                                    }
                                }
                                "PURCHASE_RECEIPT" -> {
                                    val docId = inProgressRecord.entityId.ifBlank { inProgressRecord.clientTransactionId }
                                    if (docId.isNotBlank() && resolvedPayloadMap.isNotEmpty()) {
                                        uploadResult = repository.upsertRemoteDocument("branch_purchase_receipts", docId, resolvedPayloadMap)
                                    }
                                }
                                "PAYMENT", "PAYMENT_TRANSACTION" -> {
                                    val paymentDocId = inProgressRecord.entityId.ifBlank { "${inProgressRecord.branchId}_${inProgressRecord.clientTransactionId}" }
                                    if (paymentDocId.isNotBlank() && resolvedPayloadMap.isNotEmpty()) {
                                        uploadResult = repository.upsertRemoteDocument("branch_payments", paymentDocId, resolvedPayloadMap)
                                    }
                                }
                                "SALE_TRANSACTION" -> {
                                    val saleDocId = if (inProgressRecord.clientTransactionId.isNotBlank()) inProgressRecord.clientTransactionId else inProgressRecord.entityId
                                    if (saleDocId.isNotBlank() && resolvedPayloadMap.isNotEmpty()) {
                                        uploadResult = repository.upsertRemoteDocument("branch_sale_transactions", saleDocId, resolvedPayloadMap)
                                    }
                                }
                                "SALE_LINE_ITEM" -> {
                                    val lineDocId = "${inProgressRecord.branchId}_line_${inProgressRecord.entityId}"
                                    if (resolvedPayloadMap.isNotEmpty()) {
                                        uploadResult = repository.upsertRemoteDocument("branch_sale_line_items", lineDocId, resolvedPayloadMap)
                                    }
                                }
                                "SALE" -> {
                                    val saleDocId = if (inProgressRecord.clientTransactionId.isNotBlank()) inProgressRecord.clientTransactionId else inProgressRecord.entityId
                                    val isRescueSale = resolvedPayloadMap["rescueSale"] == true ||
                                        (resolvedPayloadMap["rescueSaleEventId"] as? String).orEmpty().isNotBlank() ||
                                        (resolvedPayloadMap["rescueListingId"] as? String).orEmpty().isNotBlank() ||
                                        saleDocId.startsWith("RESCUE_SALE_")

                                    // Rescue sales have a dedicated atomic remote transaction.
                                    // A generic SALE_SYNC must never create the canonical
                                    // medication sale first, because doing so can race the
                                    // Rescue transaction and leave a non-Rescue canonical
                                    // document that cannot satisfy Rescue lineage rules.
                                    uploadResult = if (isRescueSale) {
                                        kotlin.Result.failure(
                                            IllegalStateException(
                                                "Generic SALE_SYNC is blocked for Rescue sale $saleDocId; " +
                                                    "use RESCUE_SALE_CONFIRM"
                                            )
                                        )
                                    } else if (saleDocId.isNotBlank() && resolvedPayloadMap.isNotEmpty()) {
                                        repository.upsertRemoteDocument("medication_sales", saleDocId, resolvedPayloadMap)
                                    } else {
                                        kotlin.Result.failure(IllegalArgumentException("SALE_SYNC is missing sale identity or payload"))
                                    }
                                }
                                "RESCUE_HANDOFF" -> {
                                    val listingId = resolvedPayloadMap["listingId"] as? String ?: ""
                                    val transferId = resolvedPayloadMap["transferId"] as? String
                                        ?: inProgressRecord.clientTransactionId
                                    val claimantUid = resolvedPayloadMap["claimantUid"] as? String ?: inProgressRecord.originatingUserUid
                                    val claimantBranchId = resolvedPayloadMap["claimantBranchId"] as? String ?: inProgressRecord.branchId
                                    val sourceBatchGlobalId = resolvedPayloadMap["sourceBatchGlobalId"] as? String ?: ""
                                    val sourceBranchId = resolvedPayloadMap["sourceBranchId"] as? String ?: ""
                                    val sourceInventoryItemId = (resolvedPayloadMap["sourceInventoryItemId"] as? Number)?.toInt() ?: 0
                                    val destinationBranchId = resolvedPayloadMap["destinationBranchId"] as? String ?: claimantBranchId
                                    val destinationInventoryItemId = (resolvedPayloadMap["destinationInventoryItemId"] as? Number)?.toInt() ?: 0
                                    val quantity = (resolvedPayloadMap["quantity"] as? Number)?.toInt() ?: 0
                                    if (inProgressRecord.operationType != "RESCUE_HANDOFF_CONFIRM") {
                                        uploadResult = kotlin.Result.failure(Exception("Unsupported Rescue handoff operation"))
                                    } else if (
                                        listingId.isBlank() || transferId.isBlank() || claimantUid.isBlank() ||
                                        claimantBranchId.isBlank() || sourceBatchGlobalId.isBlank() ||
                                        sourceBranchId.isBlank() || destinationBranchId.isBlank() ||
                                        sourceInventoryItemId <= 0 || destinationInventoryItemId <= 0 ||
                                        quantity <= 0
                                    ) {
                                        uploadResult = kotlin.Result.failure(
                                            IllegalArgumentException(
                                                "Malformed RESCUE_HANDOFF_CONFIRM payload: required identity, branches, inventory IDs, and quantity are missing or invalid"
                                            )
                                        )
                                    } else {
                                        uploadResult = repository.recordRescueHandoffAtomic(
                                            listingId = listingId,
                                            transferId = transferId,
                                            claimantUid = claimantUid,
                                            claimantBranchId = claimantBranchId,
                                            sourceBatchGlobalId = sourceBatchGlobalId,
                                            destinationBranchId = destinationBranchId,
                                            quantity = quantity,
                                            sourceBranchId = sourceBranchId,
                                            sourceInventoryItemId = sourceInventoryItemId,
                                            destinationInventoryItemId = destinationInventoryItemId
                                        ).fold(
                                            onSuccess = { ok -> if (ok) kotlin.Result.success(Unit) else kotlin.Result.failure(Exception("Remote Rescue handoff was rejected")) },
                                            onFailure = { error -> kotlin.Result.failure(error) }
                                        )
                                    }
                                }
                                "RESCUE_SETTLEMENT" -> {
                                    val settlementId = resolvedPayloadMap["settlementId"] as? String ?: inProgressRecord.entityId
                                    val listingId = resolvedPayloadMap["listingId"] as? String ?: ""
                                    val saleEventId = resolvedPayloadMap["saleEventId"] as? String ?: ""
                                    val actorUid = resolvedPayloadMap["actorUid"] as? String ?: inProgressRecord.originatingUserUid
                                    val sourceBranchId = resolvedPayloadMap["sourceBranchId"] as? String ?: inProgressRecord.branchId
                                    if (settlementId.isBlank() || listingId.isBlank() || saleEventId.isBlank() ||
                                        actorUid.isBlank() || sourceBranchId.isBlank()
                                    ) {
                                        uploadResult = kotlin.Result.failure(
                                            IllegalArgumentException("Malformed RESCUE_SETTLEMENT payload: required settlement, sale, actor, and branch identity is missing")
                                        )
                                    } else {
                                        uploadResult = repository.recordRescueSettlementAtomic(
                                        settlementId = settlementId,
                                        listingId = listingId,
                                        saleEventId = saleEventId,
                                        actorUid = actorUid,
                                        sourceBranchId = sourceBranchId
                                    ).fold(
                                        onSuccess = { ok -> if (ok) kotlin.Result.success(Unit) else kotlin.Result.failure(Exception("Remote Rescue settlement was rejected")) },
                                        onFailure = { error -> kotlin.Result.failure(error) }
                                    )
                                    }
                                }
                                "RESCUE_SALE" -> {
                                    val listingId = resolvedPayloadMap["listingId"] as? String ?: ""
                                    val saleTransactionId = resolvedPayloadMap["saleTransactionId"] as? String
                                        ?: inProgressRecord.clientTransactionId.removeSuffix(":RESCUE")
                                    val claimantUid = resolvedPayloadMap["claimantUid"] as? String ?: inProgressRecord.originatingUserUid
                                    val claimantBranchId = resolvedPayloadMap["claimantBranchId"] as? String ?: inProgressRecord.branchId
                                    val quantity = (resolvedPayloadMap["quantity"] as? Number)?.toInt() ?: 0
                                    // These are pre-sale expectations. The atomic
                                    // Rescue transaction consumes the remote batch exactly
                                    // once; it must not first be overwritten with post-sale stock.
                                    val expectedBatchVersion = (resolvedPayloadMap["expectedBatchVersion"] as? Number)?.toLong() ?: -1L
                                    val expectedBatchStock = (resolvedPayloadMap["expectedBatchStock"] as? Number)?.toInt() ?: -1
                                    if (listingId.isBlank() || saleTransactionId.isBlank() || claimantUid.isBlank() ||
                                        claimantBranchId.isBlank() || quantity <= 0 || expectedBatchVersion < 0L ||
                                        expectedBatchStock < quantity
                                    ) {
                                        uploadResult = kotlin.Result.failure(
                                            IllegalArgumentException("Malformed RESCUE_SALE payload: required identity, quantity, and pre-sale batch expectations are missing or invalid")
                                        )
                                    } else {
                                        // The Rescue sale transaction owns the remote
                                        // inventory mutation. Do not pre-upsert the post-sale
                                        // payload: that would decrement the batch twice.
                                        uploadResult = repository.recordRescueSale(
                                        listingId = listingId,
                                        saleTransactionId = saleTransactionId,
                                        claimantUid = claimantUid,
                                        claimantBranchId = claimantBranchId,
                                        quantity = quantity,
                                        expectedBatchVersion = expectedBatchVersion,
                                        expectedBatchStock = expectedBatchStock
                                    ).fold(
                                        onSuccess = { ok ->
                                            if (ok) {
                                                // The generic SALE_SYNC acknowledgement is
                                                // intentionally deferred until the enclosing outbox
                                                // lease is completed successfully. A stale worker must
                                                // never acknowledge a sibling outbox after losing its lease.
                                                kotlin.Result.success(Unit)
                                            } else {
                                                kotlin.Result.failure(Exception("Remote Rescue sale was rejected"))
                                            }
                                        },
                                        onFailure = { error -> kotlin.Result.failure(error) }
                                    )
                                    }
                                }
                                "CUSTOMER" -> {
                                    val docId = "${inProgressRecord.branchId}_${inProgressRecord.entityId}"
                                    if (resolvedPayloadMap.isNotEmpty()) {
                                        uploadResult = repository.upsertRemoteDocument("branch_customers", docId, resolvedPayloadMap)
                                    }
                                }
                                "INVENTORY" -> {
                                    if (resolvedPayloadMap.isNotEmpty()) {
                                        val inventoryPayload = resolvedPayloadMap.toMutableMap()
                                        var localInventoryItem: com.example.data.InventoryItem? = null
                                        val legacyId = (inventoryPayload["inventoryItemId"] as? Number)?.toInt()
                                            ?: (inventoryPayload["id"] as? Number)?.toInt()
                                            ?: inProgressRecord.entityId.toIntOrNull()

                                        // Older outbox rows predate global identity normalization.
                                        // Enrich them from Room so they remain uploadable without
                                        // changing the existing Firestore document ID scheme.
                                        if (legacyId != null && legacyId > 0) {
                                            val localItem = dao.getInventoryItemById(legacyId)
                                            if (localItem != null && localItem.branchId == inProgressRecord.branchId) {
                                                localInventoryItem = localItem
                                                // Outbox payloads are event hints; the current Room row is
                                                // the authoritative parent snapshot for a full Firestore write.
                                                inventoryPayload.clear()
                                                inventoryPayload.putAll(
                                                    enrichInventoryPayloadFromRoom(localItem, resolvedPayloadMap)
                                                )
                                            }
                                        }

                                        val inventoryGlobalId = (inventoryPayload["globalId"] as? String)
                                            ?.trim()
                                            ?.takeIf { it.isNotBlank() }

                                        val imageNormalizationResult = if (inventoryGlobalId != null) {
                                            InventoryImageSync.normalizeInventoryPayloadImage(
                                                inventoryPayload,
                                                branchId = inProgressRecord.branchId,
                                                globalId = inventoryGlobalId,
                                                storage = imageStorage
                                            )
                                        } else {
                                            kotlin.Result.failure(
                                                IllegalStateException(
                                                    "Inventory sync requires a stable inventory globalId; refusing a Room-ID-based Firestore document key"
                                                )
                                            )
                                        }

                                        if (imageNormalizationResult.isFailure) {
                                            uploadResult = kotlin.Result.failure(
                                                imageNormalizationResult.exceptionOrNull()
                                                    ?: IllegalStateException("Inventory image normalization failed")
                                            )
                                        } else {
                                            val uploadedImageUri = inventoryPayload["imageUri"] as? String
                                            if (
                                                localInventoryItem != null &&
                                                uploadedImageUri != null &&
                                                uploadedImageUri.isNotBlank() &&
                                                uploadedImageUri != localInventoryItem.imageUri
                                            ) {
                                                dao.updateInventoryItem(localInventoryItem.copy(imageUri = uploadedImageUri))
                                            }

                                            // Device-local Room ids must never create a second remote
                                            // parent document for the same branch-scoped inventory globalId.
                                            // This globalId is InventoryItem identity, not canonicalProductId.
                                            val existingRemoteDocumentIds = if (inventoryGlobalId != null) {
                                                repository.getRemoteDocumentsWhereEquals(
                                                    "branch_inventory",
                                                    "branchId",
                                                    inProgressRecord.branchId
                                                ).getOrThrow()
                                                    .filter {
                                                        (it["globalId"] as? String) == inventoryGlobalId &&
                                                            (it["entityType"] as? String) != "INVENTORY_BATCH"
                                                    }
                                                    .mapNotNull { it["id"] as? String }
                                                    .distinct()
                                            } else {
                                                emptyList()
                                            }

                                            // Always derive a new document key from stable identity.
                                            // If a legacy document already exists for this globalId,
                                            // the lookup above reuses that actual key instead.
                                            val expectedRemoteDocumentId = inventoryRemoteDocumentId(
                                                inProgressRecord.branchId,
                                                requireNotNull(inventoryGlobalId)
                                            )

                                            // Older versions could publish the same branch inventory
                                            // identity through more than one document key. Do not let
                                            // that historical duplication permanently block every
                                            // subsequent stock mutation. Prefer the expected stable
                                            // document key when it exists; otherwise deterministically
                                            // reuse an existing document. The local outbox payload is
                                            // authoritative for this write. Inbound sync also collapses
                                            // duplicates deterministically, so stale copies cannot
                                            // repeatedly overwrite the local record.
                                            if (existingRemoteDocumentIds.size > 1) {
                                                android.util.Log.w(
                                                    "CloudSyncWorker",
                                                    "Duplicate remote inventory documents for globalId=$inventoryGlobalId " +
                                                        "in branch ${inProgressRecord.branchId}; reusing one branch-scoped parent inventory document and " +
                                                        "ignoring duplicates during inbound hydration."
                                                )
                                            }
                                            val docId = when {
                                                expectedRemoteDocumentId in existingRemoteDocumentIds -> expectedRemoteDocumentId
                                                existingRemoteDocumentIds.isNotEmpty() -> existingRemoteDocumentIds.sorted().first()
                                                else -> expectedRemoteDocumentId
                                            }

                                            // Persist the actual key selected above. This also repairs
                                            // stale numeric remoteDocumentId values on the next write.
                                            inventoryPayload["remoteDocumentId"] = docId

                                            val lastUpdated = (inventoryPayload["lastUpdated"] as? Number)?.toLong() ?: 0L
                                            uploadResult = if (lastUpdated > 0L) {
                                                repository.upsertInventoryWithTimestampCheck(
                                                    "branch_inventory", docId, inventoryPayload, lastUpdated
                                                )
                                            } else {
                                                kotlin.Result.failure(
                                                    IllegalArgumentException("Inventory outbox is missing authoritative lastUpdated")
                                                )
                                            }
                                        }
                                    }
                                }
                                "INVENTORY_BATCH" -> {
                                    if (resolvedPayloadMap.isEmpty()) {
                                        uploadResult = kotlin.Result.failure(
                                            IllegalStateException("Inventory batch sync blocked: empty batch payload")
                                        )
                                    } else {
                                        val batchPayload = resolvedPayloadMap.toMutableMap()
                                        val payloadBatchGlobalId = (batchPayload["globalId"] as? String)
                                            ?.takeIf { it.isNotBlank() }
                                        // A supplied stable batch ID is authoritative. Only truly legacy
                                        // outboxes with no stable ID may resolve by their local numeric row ID.
                                        val localBatch = if (payloadBatchGlobalId != null) {
                                            dao.getBatchByBranchAndGlobalId(
                                                inProgressRecord.branchId,
                                                payloadBatchGlobalId
                                            )
                                        } else {
                                            inProgressRecord.entityId.toIntOrNull()?.let {
                                                dao.getBatchByIdAndBranchDirect(it, inProgressRecord.branchId)
                                            } ?: dao.getBatchByBranchAndGlobalId(
                                                inProgressRecord.branchId,
                                                inProgressRecord.entityId
                                            )
                                        }
                                        val batchGlobalId = payloadBatchGlobalId
                                            ?: localBatch?.globalId?.takeIf { it.isNotBlank() }
                                            ?: inProgressRecord.entityId

                                        val parentItem = localBatch?.let { dao.getInventoryItemById(it.inventoryItemId) }
                                        val payloadParentGlobalId =
                                            (batchPayload["inventoryItemGlobalId"] as? String).orEmpty()
                                        val identityError = when {
                                            batchGlobalId.isBlank() || localBatch == null ->
                                                "local batch or stable batch identity cannot be resolved"
                                            localBatch.branchId != inProgressRecord.branchId ->
                                                "local batch branch does not match outbox branch"
                                            localBatch.globalId != batchGlobalId ->
                                                "local batch global identity does not match outbox identity"
                                            parentItem == null || parentItem.branchId != localBatch.branchId ->
                                                "local batch parent is missing or belongs to another branch"
                                            parentItem.globalId.isBlank() ->
                                                "local batch parent has no stable global identity"
                                            localBatch.inventoryItemGlobalId.isBlank() ->
                                                "persisted batch has no stable parent global identity"
                                            localBatch.inventoryItemGlobalId != parentItem.globalId ->
                                                "persisted batch parent global identity does not match its parent"
                                            payloadParentGlobalId.isNotBlank() &&
                                                payloadParentGlobalId != parentItem.globalId ->
                                                "outbox batch parent global identity does not match its persisted parent"
                                            else -> null
                                        }

                                        if (identityError != null) {
                                            uploadResult = kotlin.Result.failure(
                                                IllegalStateException("Inventory batch sync blocked: $identityError")
                                            )
                                        } else {
                                            val resolvedBatch = localBatch!!
                                            val resolvedParent = parentItem!!
                                            // The local Room parent ID is installation-specific. Only the
                                            // persisted stable parent global ID can authorize this upload;
                                            // blank or conflicting legacy relationships fail closed above.
                                            batchPayload["id"] = resolvedBatch.id
                                            batchPayload["inventoryItemId"] = resolvedBatch.inventoryItemId
                                            batchPayload["inventoryItemGlobalId"] = resolvedParent.globalId
                                            batchPayload["globalId"] = resolvedBatch.globalId
                                            batchPayload["branchId"] = resolvedBatch.branchId
                                            batchPayload["originatingUserUid"] = resolvedBatch.originatingUserUid

                                            val docId = "${inProgressRecord.branchId}_batch_${batchGlobalId}"
                                            val version = (batchPayload["version"] as? Number)?.toLong() ?: 1L
                                            batchPayload["entityType"] = "INVENTORY_BATCH"
                                            uploadResult = repository.upsertBatchWithVersionCheck(
                                                "branch_inventory",
                                                docId,
                                                batchPayload,
                                                version
                                            )
                                        }
                                    }
                                }
                                "CUSTOMER_MEDICATION" -> {
                                    val docId = "${inProgressRecord.branchId}_${inProgressRecord.entityId}"
                                    if (resolvedPayloadMap.isNotEmpty()) {
                                        uploadResult = repository.upsertRemoteDocument("branch_customer_medications", docId, resolvedPayloadMap)
                                    }
                                }
                                "INTERVENTION" -> {
                                    val docId = "${inProgressRecord.branchId}_${inProgressRecord.entityId}"
                                    if (resolvedPayloadMap.isNotEmpty()) {
                                        uploadResult = repository.upsertRemoteDocument("branch_interventions", docId, resolvedPayloadMap)
                                    }
                                }
                                "LABORATORY_REPORT" -> {
                                    val globalId = (resolvedPayloadMap["globalId"] as? String)?.takeIf { it.isNotBlank() }
                                    if (resolvedPayloadMap.isEmpty() || globalId != inProgressRecord.entityId) {
                                        uploadResult = kotlin.Result.failure(IllegalStateException("Laboratory report sync blocked: stable report identity missing or mismatched."))
                                    } else {
                                        val docId = "${inProgressRecord.branchId}_${globalId}"
                                        uploadResult = repository.upsertRemoteDocument(
                                            "branch_laboratory_reports", docId,
                                            resolvedPayloadMap + ("remoteDocumentId" to docId)
                                        )
                                    }
                                }
                                "LABORATORY_RESULT" -> {
                                    val globalId = (resolvedPayloadMap["globalId"] as? String)?.takeIf { it.isNotBlank() }
                                    val reportGlobalId = (resolvedPayloadMap["reportGlobalId"] as? String)?.takeIf { it.isNotBlank() }
                                    if (resolvedPayloadMap.isEmpty() || globalId != inProgressRecord.entityId || reportGlobalId == null) {
                                        uploadResult = kotlin.Result.failure(IllegalStateException("Laboratory result sync blocked: stable result/report identity missing or mismatched."))
                                    } else {
                                        val docId = "${inProgressRecord.branchId}_${globalId}"
                                        uploadResult = repository.upsertRemoteDocument(
                                            "branch_laboratory_results", docId,
                                            resolvedPayloadMap + ("remoteDocumentId" to docId)
                                        )
                                    }
                                }
                                "LABORATORY_AUDIT" -> {
                                    val reportGlobalId = (resolvedPayloadMap["reportGlobalId"] as? String)?.takeIf { it.isNotBlank() }
                                    if (resolvedPayloadMap.isEmpty() || reportGlobalId == null) {
                                        uploadResult = kotlin.Result.failure(IllegalStateException("Laboratory audit sync blocked: report identity missing."))
                                    } else {
                                        val docId = "${inProgressRecord.branchId}_${inProgressRecord.entityId}"
                                        uploadResult = repository.upsertRemoteDocument(
                                            "branch_laboratory_audit", docId,
                                            resolvedPayloadMap + ("remoteDocumentId" to docId)
                                        )
                                    }
                                }
                                "TASK" -> {
                                    val taskGlobalId = (resolvedPayloadMap["taskGlobalId"] as? String)
                                        ?.takeIf { it.isNotBlank() }
                                    if (resolvedPayloadMap.isEmpty() || taskGlobalId == null) {
                                        // Legacy local tasks without a stable key cannot be safely
                                        // written under a device-local numeric ID; fail closed.
                                        // Return a failure to the outbox processor so it cannot mark
                                        // this record SYNCED or upload it under a numeric local ID.
                                        uploadResult = kotlin.Result.failure(
                                            IllegalStateException(
                                                "Task sync blocked: missing stable taskGlobalId; numeric Room IDs are installation-local."
                                            )
                                        )
                                    } else {
                                        val docId = "${inProgressRecord.branchId}_${taskGlobalId}"
                                        uploadResult = repository.upsertRemoteDocument(
                                            "branch_operation_tasks",
                                            docId,
                                            resolvedPayloadMap + ("remoteDocumentId" to docId)
                                        )
                                    }
                                }
                                "RECEIPT" -> {
                                    val docId = "${inProgressRecord.branchId}_${inProgressRecord.entityId}"
                                    if (resolvedPayloadMap.isNotEmpty()) {
                                        uploadResult = repository.upsertRemoteDocument("branch_receipts", docId, resolvedPayloadMap)
                                    }
                                }
                                "APP_NOTIFICATION" -> {
                                    val docId = "${inProgressRecord.branchId}_${inProgressRecord.entityId}"
                                    if (resolvedPayloadMap.isNotEmpty()) {
                                        uploadResult = repository.upsertRemoteDocument("branch_app_notifications", docId, resolvedPayloadMap)
                                    }
                                }
                                "CUSTOMER_ALERT" -> {
                                    val docId = "${inProgressRecord.branchId}_${inProgressRecord.entityId}"
                                    if (resolvedPayloadMap.isNotEmpty()) {
                                        uploadResult = repository.upsertRemoteDocument("branch_customer_alerts", docId, resolvedPayloadMap)
                                    }
                                }
                                "ROSTER_APPOINT_MANAGER" -> {
                                    val branchName = resolvedPayloadMap["branchName"] as? String ?: "Careflux Rx"
                                    val pharmacistUid = resolvedPayloadMap["pharmacistUid"] as? String ?: inProgressRecord.entityId
                                    val pharmacistName = resolvedPayloadMap["pharmacistName"] as? String ?: ""
                                    val pharmacistEmail = resolvedPayloadMap["pharmacistEmail"] as? String ?: ""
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
                                    val newName = resolvedPayloadMap["newName"] as? String ?: ""
                                    val newLga = resolvedPayloadMap["newLga"] as? String ?: ""
                                    val newState = resolvedPayloadMap["newState"] as? String ?: ""
                                    uploadResult = repository.updateBranchDetails(
                                        callerUid = inProgressRecord.originatingUserUid,
                                        branchId = inProgressRecord.branchId,
                                        newName = newName,
                                        newLga = newLga,
                                        newState = newState
                                    )
                                }
                                "ROSTER_REMOVE_STAFF" -> {
                                    val pharmacistUid = resolvedPayloadMap["pharmacistUid"] as? String ?: inProgressRecord.entityId
                                    val role = resolvedPayloadMap["role"] as? String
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
                                        data = resolvedPayloadMap
                                    )
                                }
                            }
                        }


        if (inProgressRecord.entityType == "DISPENSE_ITEM") {
            val error = uploadResult.exceptionOrNull()
            if (error != null &&
                (error.message.orEmpty().contains("PERMISSION_DENIED", ignoreCase = true) ||
                    error.message.orEmpty().contains("Missing or insufficient permissions", ignoreCase = true))
            ) {
                val sessionId = (resolvedPayloadMap["sessionId"] as? String).orEmpty()
                val payloadBranchId = (resolvedPayloadMap["branchId"] as? String).orEmpty()
                val payloadGlobalId = (resolvedPayloadMap["globalId"] as? String).orEmpty()
                val addedByUid = (resolvedPayloadMap["addedByUid"] as? String).orEmpty()
                val originatingUserUid = (resolvedPayloadMap["originatingUserUid"] as? String).orEmpty()
                val version = resolvedPayloadMap["version"]?.toString().orEmpty()
                val detail = "Dispense item Firestore authorization denied; " +
                    "docId=${inProgressRecord.entityId}, outboxBranch=${inProgressRecord.branchId}, " +
                    "payloadBranch=$payloadBranchId, sessionId=$sessionId, " +
                    "payloadGlobalId=$payloadGlobalId, currentUid=${currentUserUid.orEmpty()}, " +
                    "addedByUid=$addedByUid, originatingUserUid=$originatingUserUid, version=$version. " +
                    "Check effective branch access, create-vs-update remote state/version, " +
                    "and the parent session claim/branch before retrying."
                android.util.Log.e("CloudSyncWorker", detail, error)
                return kotlin.Result.failure(IllegalStateException(detail, error))
            }
        }
        return uploadResult
    }

    private suspend fun syncBranchCustomersAndClinical(
        dao: com.example.data.PharmacyDao,
        repository: PharmacyRepository,
        branchId: String,
        syncTime: Long
    ) {
                // ==========================================
                // 1. Bi-directional Customer Sync
                // ==========================================
                try {
                    val remoteCustomersResult = repository.getRemoteDocumentsWhereEqualsPreservingPayloadId(
                        "branch_customers", "branchId", branchId
                    )
                    val remoteCustDocs = remoteCustomersResult.getOrElse { error ->
                        android.util.Log.e(
                            "CloudSyncWorker",
                            "Unable to download customers for branch $branchId; leaving local customers unchanged.",
                            error
                        )
                        throw error
                    }
                    android.util.Log.i(
                        "CloudSyncWorker",
                        "Downloaded ${remoteCustDocs.size} customer document(s) for branch $branchId."
                    )
                    // A delete is a local tombstone until the remote DELETE is acknowledged.
                    // Do not resurrect the same cloud document earlier in this sync pass.
                    val pendingCustomerDeletes = dao.getPendingDeleteOutboxRecordsForBranch(branchId)
                        .filter { it.entityType == "CUSTOMER" }
                    for (doc in remoteCustDocs) {
                        val docBranchId = doc["branchId"] as? String
                        if (docBranchId.isNullOrBlank() || docBranchId != branchId) {
                            android.util.Log.w("CloudSyncWorker", "Skipping customer doc ingestion: branchId mismatch ($docBranchId vs $branchId)")
                            continue
                        }
                        val remoteCustomerGlobalId = (doc["globalId"] as? String).orEmpty()
                        val remoteCustomerDocId = (doc["firestoreDocumentId"] as? String)
                            ?: (doc["remoteDocumentId"] as? String)
                        val pendingDelete = pendingCustomerDeletes.any { deletion ->
                            val payload = runCatching { org.json.JSONObject(deletion.payloadJson) }.getOrNull()
                            val deletedGlobalId = payload?.optString("globalId").orEmpty()
                            val deletedRemoteId = payload?.optString("remoteDocumentId").orEmpty()
                            val legacyRemoteId = "${branchId}_${deletion.entityId}"
                            (deletedGlobalId.isNotBlank() && deletedGlobalId == remoteCustomerGlobalId) ||
                                (deletedRemoteId.isNotBlank() && deletedRemoteId == remoteCustomerDocId) ||
                                (remoteCustomerDocId != null && remoteCustomerDocId == legacyRemoteId)
                        }
                        if (pendingDelete) {
                            android.util.Log.i(
                                "CloudSyncWorker",
                                "Skipping customer hydration because a branch-scoped DELETE is pending: globalId=$remoteCustomerGlobalId, documentId=$remoteCustomerDocId"
                            )
                            continue
                        }
                        // Customer documents use a branch-prefixed Firestore document ID,
                        // while the payload's numeric id is the sender device's Room ID.
                        // Keep the payload ID for compatibility, but use globalId to find the
                        // same customer on another device instead of trusting that local ID.
                        val firestoreDocumentId = doc["firestoreDocumentId"] as? String
                        val globalId = (doc["globalId"] as? String)?.takeIf { it.isNotBlank() }
                            ?: firestoreDocumentId?.takeIf { it.isNotBlank() }?.let {
                                java.util.UUID.nameUUIDFromBytes(
                                    "careflux:branch_customer:$it".toByteArray(Charsets.UTF_8)
                                ).toString()
                            }
                        val name = doc["name"] as? String ?: ""
                        val phoneNumber = doc["phoneNumber"] as? String ?: ""
                        val email = doc["email"] as? String ?: ""
                        val notes = doc["notes"] as? String ?: ""
                        val loyaltyPoints = (doc["loyaltyPoints"] as? Number)?.toInt() ?: 0
                        val refillStreak = (doc["refillStreak"] as? Number)?.toInt() ?: 0
                        // A missing legacy timestamp is unknown, not evidence that this
                        // patient was registered during the current sync.
                        val remoteDateAdded = (doc["dateAdded"] as? Number)?.toLong()?.takeIf { it > 0L } ?: 0L
                        val age = (doc["age"] as? Number)?.toInt() ?: 0
                        val gender = doc["gender"] as? String ?: ""
                        val state = doc["state"] as? String ?: ""
                        val lga = doc["lga"] as? String ?: ""
                        val city = doc["city"] as? String ?: ""
                        val consentPrescriptionTracking = doc["consentPrescriptionTracking"] as? Boolean ?: true
                        val consentSmsRefills = doc["consentSmsRefills"] as? Boolean ?: false
                        val consentCloudSync = doc["consentCloudSync"] as? Boolean ?: false
                        val remoteConsentLastUpdated = (doc["consentLastUpdated"] as? Number)?.toLong()?.takeIf { it > 0L } ?: 0L
                        val consentChannel = doc["consentChannel"] as? String ?: "Verbal Consent"

                        val stableGlobalId = globalId ?: java.util.UUID.nameUUIDFromBytes(
                            "careflux:branch_customer:${doc["firestoreDocumentId"] ?: "$docBranchId:$name:$phoneNumber"}"
                                .toByteArray(Charsets.UTF_8)
                        ).toString()
                        val localCust = dao.getCustomerByGlobalId(stableGlobalId)
                        // Preserve the known local registration timestamp when old cloud
                        // documents omit it. For a genuinely unknown legacy timestamp,
                        // use 0L so it can never be misreported as a new registration today.
                        val dateAdded = remoteDateAdded.takeIf { it > 0L } ?: localCust?.dateAdded ?: 0L
                        val consentLastUpdated = remoteConsentLastUpdated.takeIf { it > 0L }
                            ?: localCust?.consentLastUpdated
                            ?: dateAdded
                        val localCustomerId = if (localCust == null || consentLastUpdated >= localCust.consentLastUpdated) {
                            val newLocalCust = com.example.data.Customer(
                                id = localCust?.id ?: 0,
                                globalId = stableGlobalId,
                                clientTransactionId = doc["clientTransactionId"] as? String ?: localCust?.clientTransactionId ?: "",
                                name = name,
                                phoneNumber = phoneNumber,
                                email = email,
                                notes = notes,
                                loyaltyPoints = loyaltyPoints,
                                refillStreak = refillStreak,
                                dateAdded = dateAdded,
                                age = age,
                                gender = gender,
                                state = state,
                                lga = lga,
                                city = city,
                                consentPrescriptionTracking = consentPrescriptionTracking,
                                consentSmsRefills = consentSmsRefills,
                                consentCloudSync = consentCloudSync,
                                consentLastUpdated = consentLastUpdated,
                                consentChannel = consentChannel,
                                branchId = docBranchId,
                                originatingUserUid = doc["originatingUserUid"] as? String ?: ""
                            )
                            if (localCust == null) {
                                dao.insertCustomer(newLocalCust).toInt()
                            } else {
                                dao.insertCustomer(newLocalCust)
                                localCust.id
                            }
                        } else {
                            localCust.id
                        }

                        // Branch customer screens query through customer_branches.
                        // Ingesting only the customers row makes the patient invisible
                        // on every new device, even though the row exists in Room.
                        val existingBranchLink = dao.getCustomerBranchDirect(localCustomerId, docBranchId)
                        if (existingBranchLink == null) {
                            val clientTransactionId = (doc["clientTransactionId"] as? String)
                                ?.takeIf { it.isNotBlank() }
                                ?: "remote-customer-link:$stableGlobalId:$docBranchId"
                            val linkGlobalId = java.util.UUID.nameUUIDFromBytes(
                                "careflux:customer-branch:$stableGlobalId:$docBranchId".toByteArray(Charsets.UTF_8)
                            ).toString()
                            dao.insertCustomerBranch(
                                com.example.data.CustomerBranch(
                                    globalId = linkGlobalId,
                                    clientTransactionId = clientTransactionId,
                                    customerId = localCustomerId,
                                    branchId = docBranchId,
                                    firstSeenAt = dateAdded,
                                    lastInteractionAt = syncTime,
                                    originatingUserUid = doc["originatingUserUid"] as? String ?: ""
                                )
                            )
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.e(
                        "CloudSyncWorker",
                        "Customer download/ingestion failed for branch $branchId.",
                        e
                    )
                    throw e
                }

                // ==========================================
                // 2. Bi-directional Customer Medications Sync (Remote Ingestion)
                // ==========================================
                try {
                    val remoteCustomerDocsForMedication = repository.getRemoteDocumentsWhereEqualsPreservingPayloadId(
                        "branch_customers", "branchId", branchId
                    ).getOrElse { error ->
                        android.util.Log.e(
                            "CloudSyncWorker",
                            "Unable to resolve legacy medication customer identities for branch $branchId.",
                            error
                        )
                        throw error
                    }
                    val legacyCustomerGlobalIdsByRemoteId = remoteCustomerDocsForMedication.mapNotNull { customerDoc ->
                        val remoteCustomerId = (customerDoc["id"] as? Number)?.toInt()
                        val stableCustomerGlobalId = (customerDoc["globalId"] as? String)?.trim()
                        if (remoteCustomerId != null && !stableCustomerGlobalId.isNullOrBlank()) {
                            remoteCustomerId to stableCustomerGlobalId
                        } else {
                            null
                        }
                    }.toMap()

                    val remoteMedDocs = repository.getRemoteDocumentsWhereEqualsPreservingPayloadId(
                        "branch_customer_medications", "branchId", branchId
                    ).getOrElse { error ->
                        android.util.Log.e(
                            "CloudSyncWorker",
                            "Unable to download customer medications for branch $branchId.",
                            error
                        )
                        throw error
                    }
                    for (doc in remoteMedDocs) {
                        val docBranchId = doc["branchId"] as? String
                        if (docBranchId.isNullOrBlank() || docBranchId != branchId) {
                            android.util.Log.w(
                                "CloudSyncWorker",
                                "Skipping medication doc ingestion: branchId mismatch ($docBranchId vs $branchId)"
                            )
                            continue
                        }

                        val firestoreDocumentId = (doc["firestoreDocumentId"] as? String)?.trim().orEmpty()
                        val payloadGlobalId = (doc["globalId"] as? String)?.trim().orEmpty()
                        val globalId = payloadGlobalId.ifBlank {
                            // Older update payloads may have omitted globalId. Prefer the stable
                            // suffix already used by the Firestore document; derive a repeatable
                            // identity only for legacy documents still keyed by numeric Room IDs.
                            val suffix = firestoreDocumentId.removePrefix("${branchId}_")
                            if (firestoreDocumentId.isNotBlank() && suffix.isNotBlank() && suffix.toIntOrNull() == null) {
                                suffix
                            } else {
                                java.util.UUID.nameUUIDFromBytes(
                                    "careflux:branch_customer_medication:${firestoreDocumentId.ifBlank { "$branchId:${doc["id"] ?: ""}" }}".toByteArray(Charsets.UTF_8)
                                ).toString()
                            }
                        }
                        val payloadCustomerGlobalId = (doc["customerGlobalId"] as? String)?.trim().orEmpty()
                        val remoteCustomerId = (doc["customerId"] as? Number)?.toInt()
                        val customerGlobalId = payloadCustomerGlobalId.ifBlank {
                            remoteCustomerId?.let { legacyCustomerGlobalIdsByRemoteId[it] }.orEmpty()
                        }
                        if (customerGlobalId.isBlank()) {
                            // A numeric customerId alone is device-local. Never attach a medication
                            // to a possibly unrelated patient when the corresponding remote customer
                            // document cannot provide a stable globalId.
                            android.util.Log.w(
                                "CloudSyncWorker",
                                "Skipping legacy medication because its customer identity cannot be resolved safely"
                            )
                            continue
                        }
                        val localCustomer = dao.getCustomerByGlobalId(customerGlobalId)
                        if (localCustomer == null) {
                            android.util.Log.i(
                                "CloudSyncWorker",
                                "Deferring medication $globalId until customer $customerGlobalId is available locally"
                            )
                            continue
                        }

                        val incomingMedication = com.example.data.CustomerMedication(
                            id = 0,
                            globalId = globalId,
                            clientTransactionId = (doc["clientTransactionId"] as? String).orEmpty(),
                            customerId = localCustomer.id,
                            customerGlobalId = customerGlobalId,
                            // Inventory item IDs are also Room-local. Preserve portable product
                            // identity and let this device resolve its own inventory association.
                            inventoryItemId = 0,
                            canonicalProductId = (doc["canonicalProductId"] as? String).orEmpty(),
                            medicationName = doc["medicationName"] as? String ?: "",
                            customDosage = doc["customDosage"] as? String ?: "",
                            cost = (doc["cost"] as? Number)?.toDouble() ?: 0.0,
                            cycleDays = (doc["cycleDays"] as? Number)?.toInt() ?: 30,
                            nextRefillDate = (doc["nextRefillDate"] as? Number)?.toLong() ?: 0L,
                            dateAdded = (doc["dateAdded"] as? Number)?.toLong() ?: syncTime,
                            branchId = docBranchId,
                            originatingUserUid = doc["originatingUserUid"] as? String ?: "",
                            version = (doc["version"] as? Number)?.toLong() ?: 1L
                        )
                        dao.executeRemoteCustomerMedicationIngestionTransaction(
                            incomingMedication,
                            syncTime
                        )
                    }
                } catch (e: Exception) {
                    android.util.Log.e(
                        "CloudSyncWorker",
                        "Customer medication download/ingestion failed for branch $branchId.",
                        e
                    )
                    throw e
                }

                // 3. Bi-directional Clinical Interventions Sync (Remote Ingestion)
                // ==========================================
                try {
                    val remoteIntDocs = repository.getRemoteDocumentsWhereEquals("branch_interventions", "branchId", branchId).getOrThrow()
                    for (doc in remoteIntDocs) {
                        val docBranchId = doc["branchId"] as? String
                        if (docBranchId.isNullOrBlank() || docBranchId != branchId) {
                            android.util.Log.w("CloudSyncWorker", "Skipping intervention doc ingestion: branchId mismatch ($docBranchId vs $branchId)")
                            continue
                        }
                        val globalId = doc["globalId"] as? String ?: continue
                        val customerId = (doc["customerId"] as? Number)?.toInt() ?: continue
                        val incoming = com.example.data.ClinicalIntervention(
                            id = 0,
                            globalId = globalId,
                            clientTransactionId = doc["clientTransactionId"] as? String ?: "",
                            customerId = customerId,
                            presentation = doc["presentation"] as? String ?: "",
                            testResults = doc["testResults"] as? String ?: "",
                            recommendation = doc["recommendation"] as? String ?: "",
                            currentStatus = doc["currentStatus"] as? String ?: "Pending",
                            followUpDay3Sent = doc["followUpDay3Sent"] as? Boolean ?: false,
                            followUpDay7Sent = doc["followUpDay7Sent"] as? Boolean ?: false,
                            followUpDay14Sent = doc["followUpDay14Sent"] as? Boolean ?: false,
                            interventionType = doc["interventionType"] as? String ?: "CONSULTATION",
                            actionTaken = doc["actionTaken"] as? String ?: "",
                            outcome = doc["outcome"] as? String ?: "",
                            dateAdded = (doc["dateAdded"] as? Number)?.toLong() ?: syncTime,
                            branchId = docBranchId,
                            originatingUserUid = doc["originatingUserUid"] as? String ?: "",
                            version = (doc["version"] as? Number)?.toLong() ?: 1L
                        )
                        repository.executeRemoteClinicalInterventionIngestionTransaction(incoming, syncTime)
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    throw e
                }

    }

    private suspend fun syncBranchLaboratoryRecords(
        dao: com.example.data.PharmacyDao,
        repository: PharmacyRepository,
        branchId: String,
        syncTime: Long
    ) {
        // Clinical records are read only from the active branch and are linked by
        // stable customerGlobalId, never by another device's Room integer ID.
        try {
            val remoteReports = repository.getRemoteDocumentsWhereEquals(
                "branch_laboratory_reports", "branchId", branchId
            ).getOrThrow()
            for (doc in remoteReports) {
                if ((doc["branchId"] as? String) != branchId) continue
                val globalId = (doc["globalId"] as? String)?.takeIf { it.isNotBlank() } ?: continue
                val customerGlobalId = (doc["customerGlobalId"] as? String)?.takeIf { it.isNotBlank() } ?: continue
                val customer = dao.getCustomerByGlobalId(customerGlobalId) ?: continue
                if (customer.branchId != branchId) continue
                val incoming = com.example.data.LaboratoryReport(
                    id = 0,
                    globalId = globalId,
                    clientTransactionId = doc["clientTransactionId"] as? String ?: globalId,
                    customerId = customer.id,
                    customerGlobalId = customerGlobalId,
                    branchId = branchId,
                    originatingUserUid = doc["originatingUserUid"] as? String ?: "",
                    laboratoryName = doc["laboratoryName"] as? String ?: "",
                    reportType = doc["reportType"] as? String ?: "",
                    accessionNumber = doc["accessionNumber"] as? String ?: "",
                    specimenType = doc["specimenType"] as? String ?: "",
                    collectedAt = (doc["collectedAt"] as? Number)?.toLong(),
                    reportedAt = (doc["reportedAt"] as? Number)?.toLong() ?: syncTime,
                    sourceDocumentUri = doc["sourceDocumentUri"] as? String ?: "",
                    sourceDocumentSha256 = doc["sourceDocumentSha256"] as? String ?: "",
                    sourceText = doc["sourceText"] as? String ?: "",
                    status = doc["status"] as? String ?: com.example.data.LaboratoryReport.STATUS_DRAFT,
                    verifiedByUid = doc["verifiedByUid"] as? String ?: "",
                    verifiedAt = (doc["verifiedAt"] as? Number)?.toLong(),
                    amendmentOfGlobalId = doc["amendmentOfGlobalId"] as? String,
                    createdAt = (doc["createdAt"] as? Number)?.toLong() ?: syncTime,
                    updatedAt = (doc["updatedAt"] as? Number)?.toLong() ?: syncTime,
                    version = (doc["version"] as? Number)?.toLong() ?: 1L
                )
                val local = dao.getLaboratoryReport(branchId, globalId)
                if (local == null || incoming.version > local.version ||
                    (incoming.version == local.version && incoming.updatedAt > local.updatedAt)) {
                    dao.upsertLaboratoryReportFromRemote(incoming.copy(id = local?.id ?: 0))
                }
            }

            val remoteResults = repository.getRemoteDocumentsWhereEquals(
                "branch_laboratory_results", "branchId", branchId
            ).getOrThrow()
            for (doc in remoteResults) {
                if ((doc["branchId"] as? String) != branchId) continue
                val globalId = (doc["globalId"] as? String)?.takeIf { it.isNotBlank() } ?: continue
                val reportGlobalId = (doc["reportGlobalId"] as? String)?.takeIf { it.isNotBlank() } ?: continue
                val customerGlobalId = (doc["customerGlobalId"] as? String)?.takeIf { it.isNotBlank() } ?: continue
                val customer = dao.getCustomerByGlobalId(customerGlobalId) ?: continue
                if (customer.branchId != branchId || dao.getLaboratoryReport(branchId, reportGlobalId) == null) continue
                dao.upsertLaboratoryResultFromRemote(
                    com.example.data.LaboratoryResult(
                        id = 0,
                        globalId = globalId,
                        reportGlobalId = reportGlobalId,
                        customerId = customer.id,
                        customerGlobalId = customerGlobalId,
                        branchId = branchId,
                        analyte = doc["analyte"] as? String ?: continue,
                        originalValue = doc["originalValue"] as? String ?: "",
                        numericValue = (doc["numericValue"] as? Number)?.toDouble(),
                        unit = doc["unit"] as? String ?: "",
                        referenceRange = doc["referenceRange"] as? String ?: "",
                        originalFlag = doc["originalFlag"] as? String ?: "",
                        specimen = doc["specimen"] as? String ?: "",
                        method = doc["method"] as? String ?: "",
                        notes = doc["notes"] as? String ?: "",
                        createdAt = (doc["createdAt"] as? Number)?.toLong() ?: syncTime
                    )
                )
            }
        } catch (e: Exception) {
            android.util.Log.w("CloudSyncWorker", "Laboratory record sync failed", e)
                    throw e
                }
    }

    private suspend fun syncBranchEngagements(
        dao: com.example.data.PharmacyDao,
        repository: PharmacyRepository,
        branchId: String,
        syncTime: Long
    ) {
        try {
            val remote = repository.getRemoteDocumentsWhereEquals("branch_engagements", "branchId", branchId).getOrThrow()
            for (doc in remote) {
                if ((doc["branchId"] as? String) != branchId) continue
                val globalId = doc["globalId"] as? String ?: continue
                val incoming = com.example.data.EngagementRecord(
                    id = 0,
                    globalId = globalId,
                    clientTransactionId = doc["clientTransactionId"] as? String ?: "",
                    opportunityId = doc["opportunityId"] as? String ?: "",
                    occurrenceKey = doc["occurrenceKey"] as? String ?: (doc["opportunityId"] as? String ?: ""),
                    opportunityType = doc["opportunityType"] as? String ?: "",
                    title = doc["title"] as? String ?: "",
                    triggerReason = doc["triggerReason"] as? String ?: "",
                    recommendedAction = doc["recommendedAction"] as? String ?: "",
                    customerId = (doc["customerId"] as? Number)?.toInt() ?: 0,
                    customerName = doc["customerName"] as? String ?: "",
                    branchId = branchId,
                    originatingUserUid = doc["originatingUserUid"] as? String ?: "",
                    status = doc["status"] as? String ?: "IDENTIFIED",
                    outcome = doc["outcome"] as? String ?: "NONE",
                    communicationDraftId = (doc["communicationDraftId"] as? Number)?.toInt()?.takeIf { it > 0 },
                    communicationDraftKey = (doc["communicationDraftKey"] as? String)?.takeIf { it.isNotBlank() },
                    outboundSmsLogId = (doc["outboundSmsLogId"] as? Number)?.toInt()?.takeIf { it > 0 },
                    scheduledFor = (doc["scheduledFor"] as? Number)?.toLong()?.takeIf { it > 0 },
                    notes = doc["notes"] as? String ?: "",
                    createdAt = (doc["createdAt"] as? Number)?.toLong() ?: syncTime,
                    lastEventAt = (doc["lastEventAt"] as? Number)?.toLong() ?: syncTime,
                    updatedAt = (doc["updatedAt"] as? Number)?.toLong() ?: syncTime,
                    version = (doc["version"] as? Number)?.toLong() ?: 1L
                )
                val local = dao.getEngagementByGlobalId(globalId)
                if (local == null || incoming.version > local.version || (incoming.version == local.version && incoming.updatedAt > local.updatedAt)) {
                    dao.insertEngagementRecord(if (local == null) incoming else incoming.copy(id = local.id))
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("CloudSyncWorker", "Engagement sync failed", e)
                    throw e
                }
    }

    private suspend fun syncBranchInventoryAndTasks(
        dao: com.example.data.PharmacyDao,
        repository: PharmacyRepository,
        branchId: String,
        syncTime: Long,
        imageStorage: InventoryImageStorage
    ) {
                // ==========================================
                // 3.75 Customer Alert Sync (Remote Ingestion)
                // ==========================================
                try {
                    val remoteAlertDocs = repository.getRemoteDocumentsWhereEquals("branch_customer_alerts", "branchId", branchId).getOrThrow()
                    for (doc in remoteAlertDocs) {
                        val docBranchId = doc["branchId"] as? String ?: continue
                        if (docBranchId != branchId) continue
                        val globalId = doc["globalId"] as? String ?: continue
                        val customerName = doc["customerName"] as? String ?: continue
                        val phoneNumber = doc["phoneNumber"] as? String ?: ""
                        val alertType = doc["alertType"] as? String ?: continue
                        val status = doc["status"] as? String ?: continue
                        val scheduledTime = doc["scheduledTime"] as? String ?: continue
                        if (globalId.isBlank() || customerName.isBlank() || alertType.isBlank() || status.isBlank()) continue

                        val incoming = com.example.data.CustomerAlert(
                            id = 0,
                            globalId = globalId,
                            clientTransactionId = doc["clientTransactionId"] as? String ?: "",
                            branchId = docBranchId,
                            originatingUserUid = doc["originatingUserUid"] as? String ?: "",
                            customerName = customerName,
                            phoneNumber = phoneNumber,
                            medicationName = doc["medicationName"] as? String ?: "",
                            alertType = alertType,
                            status = status,
                            scheduledTime = scheduledTime,
                            timestamp = (doc["timestamp"] as? Number)?.toLong() ?: syncTime,
                            version = (doc["version"] as? Number)?.toLong() ?: 1L
                        )
                        repository.executeRemoteCustomerAlertIngestionTransaction(incoming, syncTime)
                    }
                } catch (e: Exception) {
                    android.util.Log.w("CloudSyncWorker", "Customer alert ingestion failed", e)
                    throw e
                }

                // ==========================================
                // 4. Bi-directional Inventory (Products & Batches) Sync (Remote Ingestion)
                //
                // This is intentionally a two-phase bootstrap:
                //   1) products are hydrated and their distributed globalIds restored;
                //   2) batches are hydrated only after their parent products exist.
                // Room ids remain local join keys. Firestore/globalId values are the
                // distributed identities used across device replacements.
                val bootstrapPrefs = applicationContext.getSharedPreferences(
                    "careflux_inventory_bootstrap",
                    android.content.Context.MODE_PRIVATE
                )
                bootstrapPrefs.edit()
                    .putString("state", "IN_PROGRESS")
                    .putString("branchId", branchId)
                    .putLong("startedAt", System.currentTimeMillis())
                    .apply()

                try {
                    val remoteInvDocs = repository.getRemoteDocumentsWhereEqualsPreservingPayloadId(
                        "branch_inventory",
                        "branchId",
                        branchId
                    ).getOrThrow()

                    val batchDocs = remoteInvDocs.filter { doc ->
                        isRemoteInventoryBatchDocument(doc, branchId)
                    }
                    val pendingInventoryDeletes = dao.getPendingDeleteOutboxRecordsForBranch(branchId)
                        .filter { it.entityType == "INVENTORY" }
                    val rawProductDocs = remoteInvDocs.filterNot { doc ->
                        isRemoteInventoryBatchDocument(doc, branchId)
                    }.filterNot { doc ->
                        val remoteGlobalId = (doc["globalId"] as? String).orEmpty()
                        val remoteDocId = (doc["firestoreDocumentId"] as? String)
                            ?: (doc["remoteDocumentId"] as? String)
                        val pendingDelete = pendingInventoryDeletes.any { deletion ->
                            val payload = runCatching { org.json.JSONObject(deletion.payloadJson) }.getOrNull()
                            val deletedGlobalId = payload?.optString("globalId").orEmpty()
                            val deletedRemoteId = payload?.optString("remoteDocumentId").orEmpty()
                            val legacyRemoteId = "${branchId}_${deletion.entityId}"
                            (deletedGlobalId.isNotBlank() && deletedGlobalId == remoteGlobalId) ||
                                (deletedRemoteId.isNotBlank() && deletedRemoteId == remoteDocId) ||
                                (remoteDocId != null && remoteDocId == legacyRemoteId)
                        }
                        if (pendingDelete) {
                            android.util.Log.i(
                                "CloudSyncWorker",
                                "Skipping inventory hydration because a branch-scoped DELETE is pending: globalId=$remoteGlobalId, documentId=$remoteDocId"
                            )
                        }
                        pendingDelete
                    }

                    // Older clients could publish one branch product under multiple
                    // Firestore document keys. Hydrate each stable product identity once,
                    // preferring the legacy branch-local key when present, otherwise the
                    // most recently updated copy with a deterministic document-ID tie break.
                    val productDocs = resolveCanonicalProductDocuments(rawProductDocs, branchId)

                    // Phase 1: products first. A remote Firestore document id is a
                    // transport key; it is never used as InventoryItem.globalId.
                    for (doc in productDocs) {
                        val docBranchId = doc["branchId"] as? String
                        if (docBranchId.isNullOrBlank() || docBranchId != branchId) {
                            android.util.Log.w(
                                "CloudSyncWorker",
                                "Skipping inventory product: branch mismatch ($docBranchId vs $branchId)"
                            )
                            continue
                        }

                        val remoteGlobalId = (doc["globalId"] as? String).orEmpty()
                        val legacyId = (doc["inventoryItemId"] as? Number)?.toInt()
                            ?: (doc["legacyInventoryItemId"] as? Number)?.toInt()
                            ?: (doc["id"] as? Number)?.toInt()
                            ?: (doc["firestoreDocumentId"] as? String)?.substringAfterLast("_")?.toIntOrNull()
                            ?: (doc["remoteDocumentId"] as? String)?.substringAfterLast("_")?.toIntOrNull()

                        // Stable global identity is sufficient to hydrate a product. The
                        // sender's Room ID is not portable and must not be required or used
                        // to attach a remote product to an unrelated local row.
                        if (remoteGlobalId.isBlank() && (legacyId == null || legacyId <= 0)) {
                            android.util.Log.w("CloudSyncWorker", "Skipping legacy inventory product without a stable global identity or usable legacy ID")
                            continue
                        }

                        val localByGlobal = remoteGlobalId.takeIf { it.isNotBlank() }?.let {
                            dao.getInventoryItemByGlobalIdAndBranch(it, branchId)
                        }
                        val localById = if (remoteGlobalId.isBlank() && legacyId != null && legacyId > 0) {
                            dao.getInventoryItemByIdAndBranch(legacyId, branchId)
                        } else {
                            null
                        }

                        val canonicalGlobalId = remoteGlobalId.ifBlank {
                            localById?.globalId?.takeIf { it.isNotBlank() }
                                ?: "LEGACY_INVENTORY_${branchId}_${legacyId}"
                        }
                        val localItem = localByGlobal ?: localById

                        val name = doc["name"] as? String ?: ""
                        val dosage = doc["dosage"] as? String ?: ""
                        val stockQuantity = (doc["stockQuantity"] as? Number)?.toInt() ?: 0
                        val minRequiredStock = (doc["minRequiredStock"] as? Number)?.toInt() ?: 0
                        val category = doc["category"] as? String ?: ""
                        val price = (doc["price"] as? Number)?.toDouble() ?: 0.0
                        val expiryDate = (doc["expiryDate"] as? Number)?.toLong() ?: 0L
                        val batchNumber = doc["batchNumber"] as? String ?: ""
                        val supplier = doc["supplier"] as? String ?: ""
                        val unitForm = doc["unitForm"] as? String ?: ""
                        val lastSoldDate = (doc["lastSoldDate"] as? Number)?.toLong() ?: 0L
                        val totalSoldQuantity = (doc["totalSoldQuantity"] as? Number)?.toInt() ?: 0
                        val remoteImageUri = doc["imageUri"] as? String
                        var hydratedImageUri = remoteImageUri
                        var repairedRemoteImageUri: String? = null
                        if (InventoryImageSync.isLocalUri(remoteImageUri)) {
                            val localImageUri = localItem?.imageUri?.takeIf { InventoryImageSync.isLocalUri(it) }
                            if (localItem != null && !localImageUri.isNullOrBlank()) {
                                val repairResult = imageStorage.uploadLocalImage(
                                    localUri = localImageUri,
                                    branchId = branchId,
                                    globalId = canonicalGlobalId
                                )
                                repairResult.fold(
                                    onSuccess = { remoteUrl ->
                                        // Keep the local source until the repaired URL has
                                        // also been published to Firestore. If publication
                                        // fails, the next sync can retry from the local file.
                                        hydratedImageUri = localImageUri
                                        repairedRemoteImageUri = remoteUrl
                                    },
                                    onFailure = { error ->
                                        android.util.Log.w(
                                            "CloudSyncWorker",
                                            "Inventory image repair deferred for globalId=$canonicalGlobalId",
                                            error
                                        )
                                        hydratedImageUri = localImageUri
                                    }
                                )
                            } else {
                                hydratedImageUri = null
                            }
                        }
                        val brand = doc["brand"] as? String ?: ""
                        val canonicalProductId = doc["canonicalProductId"] as? String ?: ""
                        val salesStrategy = doc["salesStrategy"] as? String ?: ""
                        val lastUpdated = (doc["lastUpdated"] as? Number)?.toLong() ?: syncTime
                        val originatingUserUid = doc["originatingUserUid"] as? String ?: ""
                        val lastPriceVerifiedAt = (doc["lastPriceVerifiedAt"] as? Number)?.toLong()
                            ?: localItem?.lastPriceVerifiedAt ?: 0L
                        val priceReviewIntervalDays = (doc["priceReviewIntervalDays"] as? Number)?.toInt()
                            ?: localItem?.priceReviewIntervalDays ?: 90
                        val replenishmentIntent = (doc["replenishmentIntent"] as? String)
                            ?: localItem?.replenishmentIntent ?: "AUTO"
                        val prescriptionStatus = (doc["prescriptionStatus"] as? String)
                            ?.takeIf { it in setOf("PRESCRIPTION_REQUIRED", "NON_PRESCRIPTION", "UNCLASSIFIED") }
                            ?: localItem?.prescriptionStatus ?: "UNCLASSIFIED"

                        // A successful legacy image repair must be published back to the
                        // SAME Firestore document. Keep the original lastUpdated timestamp:
                        // this is a repair of representation, not a domain mutation.
                        if (!repairedRemoteImageUri.isNullOrBlank()) {
                            val remoteDocumentId = (doc["firestoreDocumentId"] as? String)
                                ?.takeIf { it.isNotBlank() }
                                ?: (doc["id"] as? String)?.takeIf { it.isNotBlank() }
                            if (!remoteDocumentId.isNullOrBlank()) {
                                val repairPayload = doc.toMutableMap().apply {
                                    this["imageUri"] = repairedRemoteImageUri
                                    this["firestoreDocumentId"] = remoteDocumentId
                                }
                                val repairResult = repository.upsertInventoryWithTimestampCheck(
                                    "branch_inventory",
                                    remoteDocumentId,
                                    repairPayload,
                                    lastUpdated
                                )
                                if (repairResult.isSuccess) {
                                    hydratedImageUri = repairedRemoteImageUri
                                } else {
                                    android.util.Log.w(
                                        "CloudSyncWorker",
                                        "Inventory image repair uploaded but Firestore publication deferred for globalId=$canonicalGlobalId",
                                        repairResult.exceptionOrNull()
                                    )
                                }
                            } else {
                                android.util.Log.w(
                                    "CloudSyncWorker",
                                    "Inventory image repair uploaded but remote document identity was unavailable for globalId=$canonicalGlobalId"
                                )
                            }
                        }

                        val incomingItem = com.example.data.InventoryItem(
                            // A remote legacy numeric id is only compatibility metadata.
                            // Never import it as Room's local primary key on a fresh device.
                            id = localItem?.id ?: 0,
                            globalId = canonicalGlobalId,
                            name = name,
                            dosage = dosage,
                            stockQuantity = stockQuantity,
                            minRequiredStock = minRequiredStock,
                            category = category,
                            price = price,
                            expiryDate = expiryDate,
                            batchNumber = batchNumber,
                            supplier = supplier,
                            unitForm = unitForm,
                            lastSoldDate = lastSoldDate,
                            totalSoldQuantity = totalSoldQuantity,
                            imageUri = hydratedImageUri,
                            brand = brand,
                            canonicalProductId = canonicalProductId,
                            salesStrategy = salesStrategy,
                            lastUpdated = lastUpdated,
                            branchId = docBranchId,
                            originatingUserUid = originatingUserUid,
                            lastPriceVerifiedAt = lastPriceVerifiedAt,
                            priceReviewIntervalDays = priceReviewIntervalDays,
                            replenishmentIntent = replenishmentIntent,
                            prescriptionStatus = prescriptionStatus
                        )

                        if (localItem == null) {
                            dao.insertInventoryItem(incomingItem)
                        } else if (lastUpdated > localItem.lastUpdated || localItem.globalId != canonicalGlobalId) {
                            val now = System.currentTimeMillis()
                            val activeBatches = dao.getActiveBatchesForItemAndBranchDirect(
                                localItem.id,
                                branchId
                            ).filter {
                                it.status == com.example.data.BatchStatus.ACTIVE &&
                                    InventoryExpiryRules.isSaleable(it.expiryDate, now)
                            }
                            val finalStock = if (activeBatches.isNotEmpty()) {
                                activeBatches.sumOf { it.stockQuantity }
                            } else {
                                stockQuantity
                            }
                            dao.updateInventoryItem(
                                incomingItem.copy(id = localItem.id, stockQuantity = finalStock)
                            )
                        }

                        // Legacy product documents may predate globalId. Backfill the
                        // canonical identity into the SAME Firestore document instead
                        // of creating a second product document.
                        if (remoteGlobalId.isBlank()) {
                            val remoteDocId = (doc["firestoreDocumentId"] as? String).orEmpty()
                            if (remoteDocId.isNotBlank()) {
                                val backfillPayload = doc.toMutableMap()
                                // Kotlin's Map<String, Any> cannot accept nullable legacy IDs.
                                // Preserve the numeric compatibility fields only when present;
                                // globalId is the canonical identity used for future sync.
                                legacyId?.let { resolvedLegacyId ->
                                    backfillPayload["id"] = resolvedLegacyId
                                    backfillPayload["inventoryItemId"] = resolvedLegacyId
                                }
                                backfillPayload["globalId"] = canonicalGlobalId
                                val backfillTimestamp = lastUpdated.takeIf { it > 0L } ?: syncTime
                                repository.upsertInventoryWithTimestampCheck(
                                    "branch_inventory",
                                    remoteDocId,
                                    backfillPayload,
                                    backfillTimestamp
                                ).getOrThrow()
                            }
                        }
                    }

                    // Phase 2: batches. Parent resolution is now deterministic by
                    // inventoryItemGlobalId, with the legacy numeric id retained only
                    // as a compatibility fallback for old Firestore documents.
                    for (doc in batchDocs) {
                        val docBranchId = doc["branchId"] as? String
                        if (docBranchId.isNullOrBlank() || docBranchId != branchId) continue

                        val inventoryItemId = (doc["inventoryItemId"] as? Number)?.toInt() ?: 0
                        val inventoryItemGlobalId = (doc["inventoryItemGlobalId"] as? String).orEmpty()
                        val batchNumber = doc["batchNumber"] as? String ?: ""
                        if (batchNumber.isBlank()) continue

                        val stockQuantity = (doc["stockQuantity"] as? Number)?.toInt() ?: 0
                        val expiryDate = (doc["expiryDate"] as? Number)?.toLong() ?: 0L
                        val dateReceived = (doc["dateReceived"] as? Number)?.toLong() ?: syncTime
                        val supplier = doc["supplier"] as? String ?: ""
                        val price = (doc["price"] as? Number)?.toDouble() ?: 0.0
                        val costPrice = (doc["costPrice"] as? Number)?.toDouble() ?: price
                        val receivedAt = (doc["receivedAt"] as? Number)?.toLong() ?: dateReceived
                        val rawStatus = doc["status"] as? String
                        if (rawStatus.isNullOrBlank()) {
                            android.util.Log.w(
                                "CloudSyncWorker",
                                "Skipping malformed remote batch: blank status; globalId=${doc["globalId"] ?: "<unknown>"}"
                            )
                            continue
                        }
                        val version = (doc["version"] as? Number)?.toLong() ?: 1L
                        val updatedAt = (doc["updatedAt"] as? Number)?.toLong() ?: syncTime
                        val originatingUserUid = doc["originatingUserUid"] as? String ?: ""
                        val globalId = doc["globalId"] as? String ?: ""
                        if (globalId.isBlank() || originatingUserUid.isBlank()) {
                            android.util.Log.w(
                                "CloudSyncWorker",
                                "Skipping malformed remote batch: missing authoritative globalId/originatingUserUid; globalId=$globalId"
                            )
                            continue
                        }

                        val incomingBatch = com.example.data.InventoryBatch(
                            id = 0,
                            inventoryItemId = inventoryItemId,
                            inventoryItemGlobalId = inventoryItemGlobalId,
                            batchNumber = batchNumber,
                            stockQuantity = stockQuantity,
                            expiryDate = expiryDate,
                            dateReceived = dateReceived,
                            supplier = supplier,
                            price = price,
                            costPrice = costPrice,
                            receivedAt = receivedAt,
                            status = rawStatus,
                            branchId = docBranchId,
                            version = version,
                            updatedAt = updatedAt,
                            originatingUserUid = originatingUserUid,
                            globalId = globalId
                        )
                        try {
                            dao.executeRemoteBatchIngestionTransaction(incomingBatch, syncTime)
                        } catch (e: Exception) {
                            // A single corrupt/incompatible remote batch must not
                            // abort the entire branch bootstrap. Skip this record;
                            // the source can be repaired and retried on a later sync.
                            android.util.Log.w(
                                "CloudSyncWorker",
                                "Skipping remote batch $globalId: ${e.message}",
                                e
                            )
                        }
                    }

                    bootstrapPrefs.edit()
                        .putString("state", "COMPLETE")
                        .putString("branchId", branchId)
                        .putLong("completedAt", System.currentTimeMillis())
                        .putInt("productDocumentCount", productDocs.size)
                        .putInt("batchDocumentCount", batchDocs.size)
                        .apply()
                } catch (e: Exception) {
                    bootstrapPrefs.edit()
                        .putString("state", "FAILED")
                        .putString("branchId", branchId)
                        .putString("error", e.localizedMessage ?: e.javaClass.simpleName)
                        .putLong("failedAt", System.currentTimeMillis())
                        .apply()
                    android.util.Log.e("CloudSyncWorker", "Inventory bootstrap/synchronization error for branch $branchId: ${e.message}", e)
                    throw e
                }
                // ==========================================
                // 5. Bi-directional Operation Task Sync (Remote Ingestion)
                // ==========================================
                try {
                    val remoteTaskDocs = repository.getRemoteDocumentsWhereEqualsPreservingPayloadId(
                        "branch_operation_tasks",
                        "branchId",
                        branchId
                    ).getOrThrow()
                    // Inventory is hydrated earlier in this worker. Keep the branch-local
                    // catalogue available for safely repairing legacy low-stock task links
                    // that predate inventoryItemGlobalId.
                    val branchInventoryForTaskResolution = dao.getInventoryForBranchDirect(branchId)
                    // Detect duplicate remote identities before ingestion. Otherwise two
                    // Firestore documents with the same stable key could overwrite one local
                    // task in query-order-dependent fashion.
                    val remoteTaskIdentityCounts = remoteTaskDocs.mapNotNull { remoteDoc ->
                        val remoteBranch = remoteDoc["branchId"] as? String
                        if (remoteBranch != branchId) {
                            null
                        } else {
                            val payloadTaskGlobalId = (remoteDoc["taskGlobalId"] as? String)
                                ?.takeIf { it.isNotBlank() }
                            val remoteDocumentId = (remoteDoc["firestoreDocumentId"] as? String)
                                ?.takeIf { it.isNotBlank() }
                                ?: (remoteDoc["remoteDocumentId"] as? String)?.takeIf { it.isNotBlank() }
                            payloadTaskGlobalId ?: remoteDocumentId?.let { documentId ->
                                val prefix = "${branchId}_"
                                documentId.takeIf { it.startsWith(prefix) }
                                    ?.removePrefix(prefix)
                                    ?.takeIf { stableId -> stableId.isNotBlank() && stableId.toIntOrNull() == null }
                            }
                        }
                    }.groupingBy { it }.eachCount()
                    for (doc in remoteTaskDocs) {
                        val docBranchId = doc["branchId"] as? String
                        if (docBranchId.isNullOrBlank() || docBranchId != branchId) continue
                        // The Firestore adapter exposes the actual document key as
                        // firestoreDocumentId while preserving any payload-level ID separately.
                        // Prefer the payload field for compatibility, then use the adapter's
                        // authoritative document key to recover stable IDs from older documents.
                        val remoteDocumentId = (doc["firestoreDocumentId"] as? String)
                            ?.takeIf { it.isNotBlank() }
                            ?: (doc["remoteDocumentId"] as? String)?.takeIf { it.isNotBlank() }
                        val remoteTaskGlobalId = (doc["taskGlobalId"] as? String)
                            ?.takeIf { it.isNotBlank() }
                            ?: remoteDocumentId?.let { documentId ->
                                val prefix = "${branchId}_"
                                documentId.takeIf { it.startsWith(prefix) }
                                    ?.removePrefix(prefix)
                                    ?.takeIf { stableId -> stableId.isNotBlank() && stableId.toIntOrNull() == null }
                            }
                            ?: continue
                        if ((remoteTaskIdentityCounts[remoteTaskGlobalId] ?: 0) > 1) {
                            android.util.Log.e(
                                "CloudSyncWorker",
                                "Skipping remote task because multiple Firestore documents share stable taskGlobalId '$remoteTaskGlobalId'."
                            )
                            continue
                        }
                        val id = (doc["id"] as? Number)?.toInt()
                            ?: (doc["id"] as? String)?.toIntOrNull()
                            ?: 0
                        val title = doc["title"] as? String ?: ""
                        val description = doc["description"] as? String ?: ""
                        val urgency = doc["urgency"] as? String ?: "Normal"
                        val category = doc["category"] as? String ?: "General"
                        val taskType = doc["taskType"] as? String
                        val isCompleted = doc["isCompleted"] as? Boolean ?: false
                        val createdAt = (doc["createdAt"] as? Number)?.toLong() ?: syncTime

                        // Remote numeric task IDs are installation-local. Stable identity is
                        // recovered from the payload or stable remote document ID, never the number.
                        val matchingTaskCount = dao.getOperationTaskCountByGlobalId(remoteTaskGlobalId)
                        if (matchingTaskCount > 1) {
                            android.util.Log.e("CloudSyncWorker", "Skipping remote task with duplicate taskGlobalId '$remoteTaskGlobalId'.")
                            continue
                        }
                        val localTaskByGlobalId = dao.getOperationTaskByGlobalId(remoteTaskGlobalId)
                        if (localTaskByGlobalId != null && localTaskByGlobalId.branchId != docBranchId) {
                            android.util.Log.e("CloudSyncWorker", "Skipping remote task with cross-branch taskGlobalId collision '$remoteTaskGlobalId'.")
                            continue
                        }
                        val localTask = localTaskByGlobalId
                        val pendingTaskOutbox = localTask?.let { local ->
                            dao.getPendingOutboxRecords(0L).any {
                                it.branchId == local.branchId &&
                                    it.entityType == "TASK" &&
                                    it.entityId == local.id.toString()
                            }
                        } ?: false

                        val preservedOriginatingUid = (doc["originatingUserUid"] as? String)?.takeIf { it.isNotBlank() }
                            ?: localTask?.originatingUserUid
                            ?: ""
                        if (preservedOriginatingUid.isBlank()) {
                            continue
                        }

                        val remoteAssignedToName = doc["assignedToName"] as? String
                        val remoteAssignedToUid = (doc["assignedToUid"] as? String)?.takeIf { it.isNotBlank() }
                            ?: if (remoteAssignedToName == localTask?.assignedToName) localTask?.assignedToUid else null

                        val remoteInventoryItemGlobalId = (doc["inventoryItemGlobalId"] as? String)
                            ?.takeIf { it.isNotBlank() }
                            ?: localTask?.inventoryItemGlobalId?.takeIf { it.isNotBlank() }
                            ?: resolveLegacyLowStockInventoryItem(
                                taskType = taskType,
                                title = title,
                                description = description,
                                branchId = docBranchId,
                                inventoryItems = branchInventoryForTaskResolution
                            )?.globalId
                        val remoteInventoryItem = when {
                            !remoteInventoryItemGlobalId.isNullOrBlank() -> {
                                val matches = dao.getInventoryItemCountByGlobalIdAndBranch(remoteInventoryItemGlobalId, docBranchId)
                                if (matches == 1) dao.getInventoryItemByGlobalIdAndBranch(remoteInventoryItemGlobalId, docBranchId)
                                else {
                                    if (matches > 1) android.util.Log.e("CloudSyncWorker", "Remote task $id has ambiguous inventory identity '$remoteInventoryItemGlobalId' in branch '$docBranchId' ($matches rows); retaining no local item link.")
                                    null
                                }
                            }
                            // Only preserve a numeric link from an already-matched local task.
                            // A remote payload's inventoryItemId belongs to the sender's Room DB.
                            else -> localTask?.inventoryItemId?.let { dao.getInventoryItemByIdAndBranch(it, docBranchId) }
                        }
                        // Never use a sender device's numeric inventory ID to create a local link.
                        // A stable identity that has not arrived yet remains unresolved until a later sync.
                        val resolvedInventoryItemId = remoteInventoryItem?.id
                        val remoteInventoryBatchGlobalId = (doc["inventoryBatchGlobalId"] as? String)
                            ?.takeIf { it.isNotBlank() }
                            ?: localTask?.inventoryBatchGlobalId?.takeIf { it.isNotBlank() }
                        val resolvedInventoryBatchId = if (!remoteInventoryBatchGlobalId.isNullOrBlank()) {
                            dao.getBatchByBranchAndGlobalId(docBranchId, remoteInventoryBatchGlobalId)?.id
                        } else {
                            // Preserve only an existing local task's local batch reference; never
                            // interpret the sender's numeric inventoryBatchId as this device's key.
                            localTask?.inventoryBatchId?.let { localBatchId ->
                                dao.getBatchById(localBatchId)?.takeIf { it.branchId == docBranchId }?.id
                            }
                        }

                        val remoteTask = com.example.data.OperationTask(
                            id = localTask?.id ?: 0,
                            taskGlobalId = remoteTaskGlobalId,
                            title = title,
                            description = description,
                            urgency = urgency,
                            category = category,
                            isCompleted = isCompleted,
                            createdAt = createdAt,
                            branchId = docBranchId,
                            originatingUserUid = preservedOriginatingUid,
                            assignedToName = remoteAssignedToName,
                            assignedToUid = remoteAssignedToUid,
                            verifiedBy = doc["verifiedBy"] as? String,
                            verificationNotes = doc["verificationNotes"] as? String,
                            verifiedCountedQuantity = (doc["verifiedCountedQuantity"] as? Number)?.toInt(),
                            verifiedSystemQuantity = (doc["verifiedSystemQuantity"] as? Number)?.toInt(),
                            verifiedStockVariance = (doc["verifiedStockVariance"] as? Number)?.toInt(),
                            verifiedBatchCountsJson = (doc["verifiedBatchCountsJson"] as? String)?.takeIf { it.isNotBlank() },
                            verificationChannel = doc["verificationChannel"] as? String,
                            verificationCustomerName = doc["verificationCustomerName"] as? String,
                            verifiedAt = (doc["verifiedAt"] as? Number)?.toLong(),
                            isApproved = doc["isApproved"] as? Boolean ?: false,
                            approvedBy = doc["approvedBy"] as? String,
                            approvedAt = (doc["approvedAt"] as? Number)?.toLong(),
                            approvalNotes = doc["approvalNotes"] as? String,
                            inventoryItemId = resolvedInventoryItemId,
                            inventoryItemGlobalId = remoteInventoryItemGlobalId,
                            taskType = taskType,
                            dueTimestamp = (doc["dueTimestamp"] as? Number)?.toLong(),
                            inventoryBatchId = resolvedInventoryBatchId,
                            inventoryBatchGlobalId = remoteInventoryBatchGlobalId,
                            patientGlobalId = (doc["patientGlobalId"] as? String)?.trim()?.takeIf { it.isNotBlank() },
                            patientId = (doc["patientGlobalId"] as? String)?.trim()?.takeIf { it.isNotBlank() }?.let { patientGlobalId ->
                                // Resolve through the local branch-membership join. A canonical
                                // customer may originate in another branch but be shared here.
                                dao.getCustomersForBranchDirect(docBranchId)
                                    .filter { it.globalId == patientGlobalId }
                                    .singleOrNull()
                                    ?.id
                            }
                        )

                        if (localTask == null) {
                            // Reset ID so Room allocates this installation's local primary key.
                            dao.insertOperationTask(remoteTask.copy(id = 0))
                        } else {
                            // Never allow remote stale open state to overwrite an already-completed local task
                            if (localTask.isCompleted && !isCompleted) {
                                continue
                            }
                            // Never allow remote stale unapproved state to overwrite an already-approved local task
                            if (localTask.isApproved && !remoteTask.isApproved) {
                                continue
                            }
                            if (pendingTaskOutbox) {
                                continue
                            }

                            val remoteVerifiedAt = remoteTask.verifiedAt ?: 0L
                            val localVerifiedAt = localTask.verifiedAt ?: 0L
                            val remoteApprovedAt = remoteTask.approvedAt ?: 0L
                            val localApprovedAt = localTask.approvedAt ?: 0L

                            val remoteIsNewerOrAdvanced = when {
                                remoteTask.isApproved && !localTask.isApproved -> true
                                remoteTask.isCompleted && !localTask.isCompleted -> true
                                remoteApprovedAt > localApprovedAt -> true
                                remoteVerifiedAt > localVerifiedAt -> true
                                !localTask.isCompleted && (remoteAssignedToName != localTask.assignedToName) -> true
                                remoteTask.inventoryItemGlobalId != localTask.inventoryItemGlobalId -> true
                                remoteTask.patientGlobalId != localTask.patientGlobalId -> true
                                remoteTask.patientId != localTask.patientId -> true
                                remoteTask.verifiedBatchCountsJson != localTask.verifiedBatchCountsJson -> true
                                remoteTask.inventoryItemId != localTask.inventoryItemId -> true
                                else -> false
                            }

                            if (remoteIsNewerOrAdvanced) {
                                val mergedTask = remoteTask.copy(
                                    isCompleted = remoteTask.isCompleted || localTask.isCompleted,
                                    isApproved = remoteTask.isApproved || localTask.isApproved,
                                    originatingUserUid = preservedOriginatingUid,
                                    inventoryItemId = if (!remoteTask.inventoryItemGlobalId.isNullOrBlank()) remoteTask.inventoryItemId else remoteTask.inventoryItemId ?: localTask.inventoryItemId,
                                    inventoryItemGlobalId = remoteTask.inventoryItemGlobalId ?: localTask.inventoryItemGlobalId,
                                    inventoryBatchId = remoteTask.inventoryBatchId ?: localTask.inventoryBatchId,
                                    inventoryBatchGlobalId = remoteTask.inventoryBatchGlobalId ?: localTask.inventoryBatchGlobalId,
                                    patientGlobalId = remoteTask.patientGlobalId ?: localTask.patientGlobalId,
                                    patientId = remoteTask.patientId ?: localTask.patientId,
                                    assignedToUid = remoteAssignedToUid
                                )
                                dao.insertOperationTask(mergedTask)
                            }
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    throw e
                }

    }

    private suspend fun enqueueLegacyLedgerRowsForSync(dao: com.example.data.PharmacyDao, branchId: String, userUid: String) {
        require(branchId.isNotBlank() && userUid.isNotBlank()) { "Ledger sync requires authenticated branch and user" }
        for (row in dao.getInventoryLedgerEntriesForBranchDirect(branchId)) {
            val globalId = row.globalId.trim()
            if (globalId.isBlank() || row.branchId != branchId) continue
            val sameIdentity = dao.getLedgerEntriesByGlobalId(globalId)
            if (sameIdentity.size != 1) {
                android.util.Log.e("CloudSyncWorker", "Skipping ambiguous ledger globalId " + globalId)
                continue
            }
            val payload = org.json.JSONObject().apply {
                put("globalId", globalId); put("inventoryItemId", row.inventoryItemId)
                put("itemName", row.itemName); put("batchNumber", row.batchNumber)
                put("transactionType", row.transactionType); put("debitAccount", row.debitAccount)
                put("creditAccount", row.creditAccount); put("quantity", row.quantity)
                put("unitPrice", row.unitPrice); put("totalValue", row.totalValue)
                put("referenceId", row.referenceId); put("actorName", row.actorName)
                put("notes", row.notes); put("timestamp", row.timestamp)
                put("branchId", row.branchId); put("originatingUserUid", userUid)
            }
            dao.enqueueLedgerOutboxIfAbsent(globalId, com.example.data.sync.SyncOutboxRecord(
                branchId = branchId, entityType = "LEDGER_ENTRY", entityId = globalId,
                operationType = "UPSERT", payloadJson = payload.toString(),
                clientTransactionId = "ledger:" + globalId, originatingUserUid = userUid
            ))
        }
    }

    private suspend fun syncBranchLedgerEntries(dao: com.example.data.PharmacyDao, repository: PharmacyRepository, branchId: String) {
        require(branchId.isNotBlank()) { "Cannot sync ledger without authorized branch" }
        val remoteRows = repository.getRemoteDocumentsWhereEquals("branch_inventory_ledger_entries", "branchId", branchId)
            .getOrElse { error -> throw IllegalStateException("Ledger download failed for branch " + branchId, error) }
        for (doc in remoteRows) {
            val globalId = (doc["globalId"] as? String)?.trim().orEmpty()
            val remoteBranch = (doc["branchId"] as? String)?.trim().orEmpty()
            if (globalId.isBlank() || remoteBranch != branchId) continue
            val docId = (doc["firestoreDocumentId"] as? String)
                ?: (doc["documentId"] as? String)
                ?: (doc["id"] as? String)
            if (docId != null && docId != globalId) continue
            val transactionType = (doc["transactionType"] as? String)?.takeIf { it.isNotBlank() } ?: continue
            val debit = (doc["debitAccount"] as? String)?.takeIf { it.isNotBlank() } ?: continue
            val credit = (doc["creditAccount"] as? String)?.takeIf { it.isNotBlank() } ?: continue
            val quantity = (doc["quantity"] as? Number)?.toInt() ?: continue
            val totalValue = (doc["totalValue"] as? Number)?.toDouble() ?: continue
            val timestamp = (doc["timestamp"] as? Number)?.toLong() ?: continue
            dao.upsertSynchronizedLedgerEntry(com.example.data.InventoryLedgerEntry(
                id = 0, globalId = globalId,
                inventoryItemId = (doc["inventoryItemId"] as? Number)?.toInt() ?: 0,
                itemName = (doc["itemName"] as? String).orEmpty(), batchNumber = (doc["batchNumber"] as? String).orEmpty(),
                transactionType = transactionType, debitAccount = debit, creditAccount = credit, quantity = quantity,
                unitPrice = (doc["unitPrice"] as? Number)?.toDouble() ?: 0.0, totalValue = totalValue,
                referenceId = (doc["referenceId"] as? String).orEmpty(), actorName = (doc["actorName"] as? String) ?: "Pharmacist",
                notes = (doc["notes"] as? String).orEmpty(), timestamp = timestamp, syncStatus = "SYNCED", branchId = remoteBranch
            ))
        }
    }

    private suspend fun syncBranchSalesAndReceipts(
        dao: com.example.data.PharmacyDao,
        repository: PharmacyRepository,
        branchId: String,
        syncTime: Long
    ) {
                // ==========================================
                // 6. Bi-directional Receipt Sync (Remote Ingestion)
                // ==========================================
                try {
                    val remoteReceiptDocs = repository.getRemoteDocumentsWhereEquals("branch_receipts", "branchId", branchId).getOrThrow()
                    for (doc in remoteReceiptDocs) {
                        val docBranchId = doc["branchId"] as? String
                        if (docBranchId.isNullOrBlank() || docBranchId != branchId) continue
                        val id = (doc["id"] as? Number)?.toInt()
                            ?: (doc["id"] as? String)?.toIntOrNull()
                            ?: continue
                        val timestamp = (doc["timestamp"] as? Number)?.toLong() ?: syncTime
                        val customerName = doc["customerName"] as? String ?: ""
                        val totalAmount = (doc["totalAmount"] as? Number)?.toDouble() ?: 0.0
                        val imageFileName = doc["imageFileName"] as? String ?: ""
                        val isInvoice = doc["isInvoice"] as? Boolean ?: false
                        val paymentStatus = doc["paymentStatus"] as? String ?: "Paid"
                        val orderId = doc["orderId"] as? String ?: ""

                        val localReceipts = dao.getAllReceipts().firstOrNull() ?: emptyList()
                        val localReceipt = localReceipts.find { it.id == id }
                        if (localReceipt == null) {
                            val newLocalReceipt = com.example.data.Receipt(
                                id = id,
                                timestamp = timestamp,
                                customerName = customerName,
                                totalAmount = totalAmount,
                                imageFileName = imageFileName,
                                isInvoice = isInvoice,
                                paymentStatus = paymentStatus,
                                orderId = orderId,
                                branchId = docBranchId,
                                originatingUserUid = doc["originatingUserUid"] as? String ?: ""
                            )
                            dao.insertReceipt(newLocalReceipt)
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    throw e
                }

                // ==========================================
                // 7. Bi-directional Sale Transaction Sync (Remote Ingestion)
                // ==========================================
                try {
                    val remoteSaleDocs = repository.getRemoteDocumentsWhereEquals("branch_sale_transactions", "branchId", branchId).getOrThrow()
                    for (doc in remoteSaleDocs) {
                        val docBranchId = doc["branchId"] as? String
                        if (docBranchId.isNullOrBlank() || docBranchId != branchId) continue
                        val clientTransactionId = doc["clientTransactionId"] as? String ?: continue
                        if (clientTransactionId.isBlank()) continue

                        val existingTx = dao.getSaleTransactionByClientTransactionId(clientTransactionId)
                        if (existingTx == null) {
                            val newSaleTx = com.example.data.SaleTransaction(
                                id = 0,
                                clientTransactionId = clientTransactionId,
                                branchId = docBranchId,
                                customerId = (doc["customerId"] as? Number)?.toInt(),
                                customerNameSnapshot = doc["customerNameSnapshot"] as? String ?: "",
                                createdAt = (doc["createdAt"] as? Number)?.toLong() ?: syncTime,
                                completedAt = (doc["completedAt"] as? Number)?.toLong() ?: syncTime,
                                subtotal = (doc["subtotal"] as? Number)?.toDouble() ?: 0.0,
                                discountTotal = (doc["discountTotal"] as? Number)?.toDouble() ?: 0.0,
                                deliveryFee = (doc["deliveryFee"] as? Number)?.toDouble() ?: 0.0,
                                taxTotal = (doc["taxTotal"] as? Number)?.toDouble() ?: 0.0,
                                grandTotal = (doc["grandTotal"] as? Number)?.toDouble() ?: 0.0,
                                paymentMethod = doc["paymentMethod"] as? String ?: "Cash",
                                paymentStatus = doc["paymentStatus"] as? String ?: "Paid",
                                status = doc["status"] as? String ?: "COMPLETED",
                                overrideReason = doc["overrideReason"] as? String,
                                prescribingDoctor = doc["prescribingDoctor"] as? String,
                                prescriptionRef = doc["prescriptionRef"] as? String,
                                originatingUserUid = doc["originatingUserUid"] as? String ?: "",
                                version = (doc["version"] as? Number)?.toLong() ?: 1L
                            )
                            dao.insertSaleTransaction(newSaleTx)
                        }
                    }

                    // Phase 27.14: Ingest branch_payments (Strict Fail-Closed Validation)
                    val remotePaymentDocs = repository.getRemoteDocumentsWhereEquals("branch_payments", "branchId", branchId).getOrThrow()
                    for (doc in remotePaymentDocs) {
                        val docBranchId = doc["branchId"] as? String
                        if (docBranchId.isNullOrBlank() || docBranchId != branchId) {
                            android.util.Log.w("CloudSyncWorker", "Skipping payment doc: invalid or mismatched branchId '$docBranchId' (expected '$branchId')")
                            continue
                        }
                        val paymentGlobalId = doc["paymentGlobalId"] as? String
                        if (paymentGlobalId.isNullOrBlank()) {
                            android.util.Log.w("CloudSyncWorker", "Skipping payment doc: missing or blank paymentGlobalId")
                            continue
                        }
                        val clientTransactionId = doc["clientTransactionId"] as? String
                        if (clientTransactionId.isNullOrBlank()) {
                            android.util.Log.w("CloudSyncWorker", "Skipping payment $paymentGlobalId: missing or blank clientTransactionId")
                            continue
                        }
                        val originatingUserUid = doc["originatingUserUid"] as? String
                        if (originatingUserUid.isNullOrBlank()) {
                            android.util.Log.w("CloudSyncWorker", "Skipping payment $paymentGlobalId: missing or blank originatingUserUid")
                            continue
                        }
                        val amount = (doc["amount"] as? Number)?.toDouble()
                        if (amount == null || amount <= 0.0) {
                            android.util.Log.w("CloudSyncWorker", "Skipping payment $paymentGlobalId: invalid or non-positive amount ($amount)")
                            continue
                        }
                        val transactionType = doc["transactionType"] as? String
                        if (transactionType.isNullOrBlank() || transactionType !in listOf("PAYMENT", "CREDIT_SETTLEMENT", "ADJUSTMENT", "REFUND")) {
                            android.util.Log.w("CloudSyncWorker", "Skipping payment $paymentGlobalId: missing or invalid transactionType '$transactionType'")
                            continue
                        }
                        val paymentMethod = doc["paymentMethod"] as? String
                        if (paymentMethod.isNullOrBlank()) {
                            android.util.Log.w("CloudSyncWorker", "Skipping payment $paymentGlobalId: missing or blank paymentMethod")
                            continue
                        }
                        val timestamp = (doc["timestamp"] as? Number)?.toLong()
                        if (timestamp == null || timestamp <= 0L) {
                            android.util.Log.w("CloudSyncWorker", "Skipping payment $paymentGlobalId: missing or invalid timestamp ($timestamp)")
                            continue
                        }
                        val version = (doc["version"] as? Number)?.toLong() ?: 1L

                        // Validate against local parent sale if present
                        val localSale = dao.getSaleTransactionByClientTransactionId(clientTransactionId)
                        if (localSale != null && localSale.branchId != docBranchId) {
                            android.util.Log.w("CloudSyncWorker", "Skipping payment $paymentGlobalId: sale branchId (${localSale.branchId}) does not match payment branchId ($docBranchId)")
                            continue
                        }

                        val existingPayment = dao.getPaymentTransactionByGlobalId(paymentGlobalId)
                        if (existingPayment == null) {
                            val newPayment = com.example.data.PaymentTransaction(
                                id = 0,
                                paymentGlobalId = paymentGlobalId,
                                clientTransactionId = clientTransactionId,
                                branchId = docBranchId,
                                customerId = (doc["customerId"] as? Number)?.toInt(),
                                customerNameSnapshot = doc["customerNameSnapshot"] as? String ?: "",
                                amount = amount,
                                paymentMethod = paymentMethod,
                                transactionType = transactionType,
                                timestamp = timestamp,
                                notes = doc["notes"] as? String ?: "",
                                originatingUserUid = originatingUserUid,
                                version = version
                            )
                            dao.insertPaymentTransaction(newPayment)
                            dao.reconcilePaymentSequence(clientTransactionId, docBranchId, paymentGlobalId)
                        } else {
                            // Validate immutable fields for conflict detection
                            val isConflict = existingPayment.branchId != docBranchId ||
                                    existingPayment.clientTransactionId != clientTransactionId ||
                                    kotlin.math.abs(existingPayment.amount - amount) > 0.001 ||
                                    existingPayment.transactionType != transactionType ||
                                    existingPayment.paymentMethod != paymentMethod ||
                                    existingPayment.originatingUserUid != originatingUserUid
                            if (isConflict) {
                                android.util.Log.w("CloudSyncWorker", "Conflict detected for paymentGlobalId $paymentGlobalId; skipping overwrite to preserve immutable ledger")
                            }
                        }
                    }
                } catch (e: Exception) {
                    logFirestoreSyncDiagnostic("syncBranchSalesAndReceipts", branchId, null, e)
                    throw e
                }
    }

    private suspend fun syncBranchProcurement(
        dao: com.example.data.PharmacyDao,
        repository: PharmacyRepository,
        branchId: String,
        syncTime: Long
    ) {
        try {
            // Phase 27.16: Ingest suppliers (tenant-isolated, version-aware).
            val remoteSupplierDocs = repository.getRemoteDocumentsWhereEquals(
                "suppliers",
                "branchId",
                branchId
            ).getOrElse { error ->
                android.util.Log.w(
                    "CloudSyncWorker",
                    "Supplier down-sync failed for branch $branchId; aborting reconciliation so incomplete procurement data is not marked synchronized.",
                    error
                )
                throw error
            }
            for (doc in remoteSupplierDocs) {
                val parsedSupplier = SupplierMapper.fromMap(doc) ?: continue
                if (parsedSupplier.branchId != branchId) continue

                val existing = dao.getSupplierByGlobalId(parsedSupplier.globalId)
                if (existing == null) {
                    dao.insertSupplier(parsedSupplier.copy(id = 0))
                } else if (
                    parsedSupplier.version > existing.version &&
                    parsedSupplier.branchId == existing.branchId
                ) {
                    dao.updateSupplier(
                        parsedSupplier.copy(
                            id = existing.id,
                            createdAt = existing.createdAt
                        )
                    )
                }
            }

                    // Phase 27.16: Ingest branch_purchase_orders (Strict Non-Inventory Creating)
                    val remotePoDocs = repository.getRemoteDocumentsWhereEquals("branch_purchase_orders", "branchId", branchId).getOrThrow()
                    for (doc in remotePoDocs) {
                        val docBranchId = doc["branchId"] as? String
                        if (docBranchId.isNullOrBlank() || docBranchId != branchId) continue
                        val poGlobalId = doc["poGlobalId"] as? String ?: continue
                        val clientTxId = doc["clientTransactionId"] as? String ?: continue
                        val originatingUserUid = doc["originatingUserUid"] as? String ?: continue
                        val status = doc["status"] as? String ?: com.example.data.PurchaseOrder.STATUS_DRAFT
                        if (status !in com.example.data.PurchaseOrder.VALID_STATUSES) continue
                        val version = (doc["version"] as? Number)?.toLong() ?: 1L

                        val existing = dao.getPurchaseOrderByGlobalId(poGlobalId)
                        if (existing == null) {
                            val newPo = com.example.data.PurchaseOrder(
                                id = 0,
                                poGlobalId = poGlobalId,
                                clientTransactionId = clientTxId,
                                poNumber = doc["poNumber"] as? String ?: "PO-${System.currentTimeMillis() % 10000}",
                                branchId = docBranchId,
                                supplierId = (doc["supplierId"] as? Number)?.toLong() ?: 0L,
                                supplierNameSnapshot = doc["supplierNameSnapshot"] as? String ?: "",
                                status = status,
                                orderDate = (doc["orderDate"] as? Number)?.toLong() ?: syncTime,
                                expectedDeliveryDate = (doc["expectedDeliveryDate"] as? Number)?.toLong() ?: 0L,
                                approvedAt = (doc["approvedAt"] as? Number)?.toLong(),
                                approvedByUserUid = doc["approvedByUserUid"] as? String,
                                totalCost = (doc["totalCost"] as? Number)?.toDouble() ?: 0.0,
                                notes = doc["notes"] as? String ?: "",
                                createdAt = (doc["createdAt"] as? Number)?.toLong() ?: syncTime,
                                updatedAt = (doc["updatedAt"] as? Number)?.toLong() ?: syncTime,
                                originatingUserUid = originatingUserUid,
                                version = version
                            )
                            dao.insertPurchaseOrder(newPo)
                        } else if (version > existing.version) {
                            dao.updatePurchaseOrder(
                                existing.copy(
                                    status = status,
                                    totalCost = (doc["totalCost"] as? Number)?.toDouble() ?: existing.totalCost,
                                    notes = doc["notes"] as? String ?: existing.notes,
                                    approvedAt = (doc["approvedAt"] as? Number)?.toLong() ?: existing.approvedAt,
                                    approvedByUserUid = doc["approvedByUserUid"] as? String ?: existing.approvedByUserUid,
                                    updatedAt = (doc["updatedAt"] as? Number)?.toLong() ?: syncTime,
                                    version = version
                                )
                            )
                        }
                    }

                    // Phase 27.16: Ingest branch_purchase_order_lines
                    val remoteLineDocs = repository.getRemoteDocumentsWhereEquals("branch_purchase_order_lines", "branchId", branchId).getOrThrow()
                    for (doc in remoteLineDocs) {
                        val docBranchId = doc["branchId"] as? String
                        if (docBranchId.isNullOrBlank() || docBranchId != branchId) continue
                        val lineGlobalId = doc["lineGlobalId"] as? String ?: continue
                        val poGlobalId = doc["poGlobalId"] as? String ?: continue
                        val clientTxId = doc["clientTransactionId"] as? String ?: continue
                        val originatingUserUid = doc["originatingUserUid"] as? String ?: continue
                        val qtyOrdered = (doc["quantityOrdered"] as? Number)?.toInt() ?: 0
                        val unitCost = (doc["unitCost"] as? Number)?.toDouble() ?: 0.0
                        if (qtyOrdered <= 0 || unitCost <= 0.0) continue
                        val version = (doc["version"] as? Number)?.toLong() ?: 1L

                        val parentPo = dao.getPurchaseOrderByGlobalId(poGlobalId)
                        val parentPoId = parentPo?.id ?: 0L

                        val existing = dao.getPurchaseOrderLineByGlobalId(lineGlobalId)
                        if (existing == null) {
                            val newLine = com.example.data.PurchaseOrderLine(
                                id = 0,
                                lineGlobalId = lineGlobalId,
                                poId = parentPoId,
                                poGlobalId = poGlobalId,
                                clientTransactionId = clientTxId,
                                branchId = docBranchId,
                                inventoryItemId = (doc["inventoryItemId"] as? Number)?.toLong() ?: 0L,
                                productNameSnapshot = doc["productNameSnapshot"] as? String ?: "",
                                dosageSnapshot = doc["dosageSnapshot"] as? String ?: "",
                                quantityOrdered = qtyOrdered,
                                quantityReceived = (doc["quantityReceived"] as? Number)?.toInt() ?: 0,
                                unitCost = unitCost,
                                totalCost = (doc["totalCost"] as? Number)?.toDouble() ?: (qtyOrdered * unitCost),
                                status = doc["status"] as? String ?: com.example.data.PurchaseOrderLine.STATUS_PENDING,
                                createdAt = (doc["createdAt"] as? Number)?.toLong() ?: syncTime,
                                updatedAt = (doc["updatedAt"] as? Number)?.toLong() ?: syncTime,
                                originatingUserUid = originatingUserUid,
                                version = version
                            )
                            dao.insertPurchaseOrderLine(newLine)
                        } else if (version > existing.version) {
                            dao.updatePurchaseOrderLine(
                                existing.copy(
                                    poId = if (existing.poId == 0L) parentPoId else existing.poId,
                                    quantityReceived = (doc["quantityReceived"] as? Number)?.toInt() ?: existing.quantityReceived,
                                    status = doc["status"] as? String ?: existing.status,
                                    updatedAt = (doc["updatedAt"] as? Number)?.toLong() ?: syncTime,
                                    version = version
                                )
                            )
                        }
                    }

                    // Phase 27.16: Ingest branch_purchase_receipts
                    val remoteReceiptDocs = repository.getRemoteDocumentsWhereEquals("branch_purchase_receipts", "branchId", branchId).getOrThrow()
                    for (doc in remoteReceiptDocs) {
                        val docBranchId = doc["branchId"] as? String
                        if (docBranchId.isNullOrBlank() || docBranchId != branchId) continue
                        val receiptGlobalId = doc["receiptGlobalId"] as? String ?: continue
                        val clientTxId = doc["clientTransactionId"] as? String ?: continue
                        val originatingUserUid = doc["originatingUserUid"] as? String ?: continue
                        val batchNumber = doc["batchNumber"] as? String ?: continue
                        val expiryDate = (doc["expiryDate"] as? Number)?.toLong() ?: continue
                        val qtyReceived = (doc["quantityReceived"] as? Number)?.toInt() ?: 0
                        val unitCost = (doc["unitCost"] as? Number)?.toDouble() ?: 0.0
                        if (batchNumber.isBlank() || expiryDate <= 0L || qtyReceived <= 0 || unitCost <= 0.0) continue

                        val existing = dao.getPurchaseReceiptByGlobalId(receiptGlobalId)
                        if (existing == null) {
                            val newReceipt = com.example.data.PurchaseReceiptRecord(
                                id = 0,
                                receiptGlobalId = receiptGlobalId,
                                clientTransactionId = clientTxId,
                                poId = (doc["poId"] as? Number)?.toLong() ?: 0L,
                                poLineId = (doc["poLineId"] as? Number)?.toLong() ?: 0L,
                                branchId = docBranchId,
                                inventoryItemId = (doc["inventoryItemId"] as? Number)?.toLong() ?: 0L,
                                inventoryBatchId = (doc["inventoryBatchId"] as? Number)?.toLong() ?: 0L,
                                inventoryBatchGlobalId = doc["inventoryBatchGlobalId"] as? String ?: "",
                                batchNumber = batchNumber,
                                expiryDate = expiryDate,
                                quantityReceived = qtyReceived,
                                unitCost = unitCost,
                                totalCost = (doc["totalCost"] as? Number)?.toDouble() ?: (qtyReceived * unitCost),
                                supplierInvoiceNumber = doc["supplierInvoiceNumber"] as? String ?: "",
                                receivedAt = (doc["receivedAt"] as? Number)?.toLong() ?: syncTime,
                                originatingUserUid = originatingUserUid,
                                version = (doc["version"] as? Number)?.toLong() ?: 1L
                            )
                            dao.insertPurchaseReceiptRecord(newReceipt)
                        }
                    }
                } catch (e: Exception) {
                    logFirestoreSyncDiagnostic("syncBranchProcurement", branchId, null, e)
                    throw e
                }

    }

    private fun logFirestoreSyncDiagnostic(
        operation: String,
        branchId: String?,
        userUid: String?,
        error: Throwable
    ) {
        var current: Throwable? = error
        var firestoreEx: com.google.firebase.firestore.FirebaseFirestoreException? = null
        while (current != null) {
            if (current is com.google.firebase.firestore.FirebaseFirestoreException) {
                firestoreEx = current
                break
            }
            current = current.cause
        }
        val tag = "CloudSyncWorker"
        if (firestoreEx?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
            android.util.Log.e(
                tag,
                "PERMISSION_DENIED during $operation (branchId=${branchId ?: "<none>"}, authenticated=${!userUid.isNullOrBlank()}): ${firestoreEx.message}",
                firestoreEx
            )
        } else if (firestoreEx != null) {
            android.util.Log.w(
                tag,
                "Firestore error [${firestoreEx.code}] during $operation (branchId=${branchId ?: "<none>"}): ${firestoreEx.message}",
                firestoreEx
            )
        } else {
            android.util.Log.w(
                tag,
                "Sync failure during $operation (branchId=${branchId ?: "<none>"}): ${error.message}",
                error
            )
        }
    }

}

/**
 * Returns true only when the remote inventory document is explicitly a batch or
 * carries a legacy batch identity that cannot be confused with an InventoryItem.
 *
 * A product-level InventoryItem may legitimately carry a batchNumber, so
 * batchNumber alone is never a discriminator.
 */
internal fun isRemoteInventoryBatchDocument(
    doc: Map<String, Any?>,
    branchId: String
): Boolean {
    if ((doc["entityType"] as? String) == "INVENTORY_BATCH") return true

    val legacyInventoryItemId = (doc["inventoryItemId"] as? Number)?.toInt()
    if (legacyInventoryItemId == null || legacyInventoryItemId <= 0) return false

    val parentGlobalId = (doc["inventoryItemGlobalId"] as? String)
        ?.takeIf { it.isNotBlank() }
    val firestoreDocumentId = (doc["firestoreDocumentId"] as? String)
        ?.takeIf { it.isNotBlank() }

    return parentGlobalId != null ||
        firestoreDocumentId?.startsWith("${branchId}_batch_") == true
}

/**
 * Resolves the domain task id from a remote payload without ever using the
 * Firestore document id as a substitute for that domain identity.
 */
internal fun resolveRemoteOperationTaskId(doc: Map<String, Any?>): Int? {
    val rawId = doc["id"]
    return when (rawId) {
        is Number -> rawId.toInt()
        is String -> rawId.toIntOrNull()
        else -> null
    } ?: when (val legacyId = doc["taskId"]) {
        is Number -> legacyId.toInt()
        is String -> legacyId.toIntOrNull()
        else -> null
    }
}

/**
 * Repairs a legacy low-stock task's missing distributed inventory identity only when
 * its own text uniquely identifies one item in the same branch. Never infer identity
 * from a sender device's numeric Room ID; ambiguous or weak matches remain unresolved.
 */
internal fun resolveLegacyLowStockInventoryItem(
    taskType: String?,
    title: String,
    description: String,
    branchId: String,
    inventoryItems: List<com.example.data.InventoryItem>
): com.example.data.InventoryItem? {
    val isLowStockTask = taskType == "LOW_STOCK_VERIFICATION" ||
        title.contains("low stock", ignoreCase = true) ||
        title.contains("inventory verification", ignoreCase = true)
    if (!isLowStockTask || branchId.isBlank()) return null

    val taskText = "$title $description"
    val candidates = inventoryItems.filter { item ->
        item.branchId == branchId &&
            item.globalId.isNotBlank() &&
            item.name.isNotBlank() &&
            taskText.contains(item.name, ignoreCase = true) &&
            (item.dosage.isBlank() || taskText.contains(item.dosage, ignoreCase = true)) &&
            (item.unitForm.isBlank() || taskText.contains(item.unitForm, ignoreCase = true))
    }
    return candidates.singleOrNull()
}

/**
 * Resolves duplicate remote product documents conservatively.
 *
 * The newest timestamp wins. A legacy document key is only a tie-breaker when
 * timestamps are equal; it must never override a newer copy. If equally recent
 * copies disagree on inventory-affecting fields, the identity is omitted from
 * hydration rather than guessing which stock/price is correct. This does not
 * delete remote duplicates; cloud cleanup needs a separate audited operation.
 */
internal fun resolveCanonicalProductDocuments(
    rawProductDocs: List<Map<String, Any>>,
    branchId: String
): List<Map<String, Any>> {
    val inventoryAffectingFields = listOf(
        "name", "dosage", "stockQuantity", "minRequiredStock", "category", "price",
        "expiryDate", "batchNumber", "supplier", "unitForm", "lastSoldDate", "isActive"
    )

    return rawProductDocs
        .groupBy { doc ->
            val globalId = (doc["globalId"] as? String).orEmpty()
            if (globalId.isNotBlank()) {
                "global:" + branchId + ":" + globalId
            } else {
                "document:" + (doc["firestoreDocumentId"] ?: doc["remoteDocumentId"] ?: doc["id"])
            }
        }
        .values
        .mapNotNull { duplicates ->
            if (duplicates.size == 1) {
                duplicates.single()
            } else {
                val latestTimestamp = duplicates.maxOf { doc ->
                    (doc["lastUpdated"] as? Number)?.toLong() ?: 0L
                }
                val latestCopies = duplicates.filter { doc ->
                    ((doc["lastUpdated"] as? Number)?.toLong() ?: 0L) == latestTimestamp
                }
                val signatures = latestCopies.map { doc ->
                    inventoryAffectingFields.map { field -> doc[field] }
                }.distinct()

                if (signatures.size > 1) {
                    runCatching {
                        android.util.Log.w(
                            "CloudSyncWorker",
                            "Skipping ambiguous duplicate inventory identity in branch " + branchId +
                                ": " + latestCopies.size +
                                " equally recent documents disagree on inventory fields."
                        )
                    }
                    null
                } else {
                    val canonical = latestCopies.maxByOrNull { doc ->
                        val numericId = (doc["inventoryItemId"] as? Number)?.toInt()
                            ?: (doc["legacyInventoryItemId"] as? Number)?.toInt()
                            ?: (doc["id"] as? Number)?.toInt()
                        val expectedId = numericId?.let { id -> branchId + "_" + id }
                        val actualId = (doc["firestoreDocumentId"] as? String)
                            ?: (doc["remoteDocumentId"] as? String)
                        val legacyKeyRank = if (expectedId != null && actualId == expectedId) 1 else 0
                        legacyKeyRank.toString().padStart(2, '0') + ":" +
                            (actualId ?: doc["id"]?.toString().orEmpty())
                    } ?: latestCopies.first()
                    runCatching {
                        android.util.Log.w(
                            "CloudSyncWorker",
                            "Found " + duplicates.size +
                                " remote inventory documents for one stable identity in branch " + branchId +
                                "; hydrating the newest unambiguous copy. Remote duplicates were not deleted."
                        )
                    }
                    canonical
                }
            }
        }
}
