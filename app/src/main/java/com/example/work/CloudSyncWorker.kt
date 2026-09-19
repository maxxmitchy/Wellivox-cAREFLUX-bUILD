package com.example.work

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.data.PharmacyDatabase
import com.example.data.PharmacyRepository
import com.example.data.device.DeviceRepository
import org.json.JSONObject

class CloudSyncWorker(
    appContext: Context, 
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        return try {
            val database = PharmacyDatabase.getDatabase(applicationContext)
            val dao = database.pharmacyDao()
            val repository = PharmacyRepository(dao)
            val deviceRepository = DeviceRepository(applicationContext)
            
            // Flush any pending device registration
            try {
                deviceRepository.syncPendingRegistration()
            } catch (e: Exception) {
                // Non-fatal
            }
            
            val syncTime = System.currentTimeMillis()
            
            // Fetch current authenticated user's branchId via Repository
            val currentUserUid = repository.getCurrentUserUid()
                ?: try {
                    applicationContext.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                        .getString("cached_uid", null)?.takeIf { it.isNotBlank() }
                } catch (e: Exception) {
                    null
                }

            var branchId: String? = null
            if (currentUserUid != null) {
                try {
                    branchId = repository.getPharmacistBranchId(currentUserUid)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
            if (branchId.isNullOrBlank()) {
                branchId = try {
                    applicationContext.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                        .getString("cached_branch_id", null)?.takeIf { it.isNotBlank() }
                } catch (e: Exception) {
                    null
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

            // 1. Rescue Projection Reconciliation
            reconcileRescueProjections(dao, repository, currentUserUid)
            reconcileRescueCustody(dao, repository, branchId)

            // 2. Reconcile duplicate outbox records
            CloudSyncOutbox.reconcileAuthoritativeDuplicates(dao)

            // 3. Process Pending Outbox Queue
            CloudSyncOutbox.processPendingOutbox(
                dao = dao,
                repository = repository,
                currentUserUid = currentUserUid,
                branchId = branchId,
                isSystemAdmin = isSystemAdmin,
                isPinned = isPinned,
                pinnedBranch = pinnedBranch
            )

            // 4. Ingest remote data if authorized
            val isUserAuthorized = if (currentUserUid.isNullOrBlank() || branchId.isNullOrBlank()) {
                false
            } else {
                isSystemAdmin || try {
                    repository.isUserAuthorizedForBranch(currentUserUid, branchId)
                } catch (e: Exception) {
                    false
                }
            }
            val isTerminalBranchValid = !isPinned || pinnedBranch.isNullOrBlank() || pinnedBranch == branchId || isSystemAdmin

            if (!branchId.isNullOrBlank() && currentUserUid != null && isUserAuthorized && isTerminalBranchValid) {
                CloudSyncIngestion.ingestRemoteData(dao, repository, branchId, syncTime)
            }
            
            Result.success()
        } catch (e: Exception) {
            Log.e("CloudSyncWorker", "Error executing CloudSyncWorker", e)
            Result.retry()
        }
    }

    private suspend fun reconcileRescueProjections(
        dao: com.example.data.PharmacyDao,
        repository: PharmacyRepository,
        currentUserUid: String?
    ) {
        try {
            if (currentUserUid != null) {
                val blockedRescueProjections = dao.getBlockedRescueHandoffInventoryOutboxes()
                for (record in blockedRescueProjections) {
                    try {
                        val payload = JSONObject(record.payloadJson)
                        val transferId = payload.optString("rescueHandoffTransferId")
                        val listingId = payload.optString("rescueHandoffListingId")
                        val sourceBatchGlobalId = payload.optString("rescueHandoffSourceBatchGlobalId")
                        if (transferId.isBlank() || listingId.isBlank() || sourceBatchGlobalId.isBlank()) continue

                        val remoteEvent = repository.getRemoteDocument("rescue_transfer_events", transferId).getOrNull() ?: continue
                        val remoteTransferId = (remoteEvent["transferId"] as? String).orEmpty()
                        val remoteListingId = (remoteEvent["listingId"] as? String).orEmpty()
                        val remoteBatchId = (remoteEvent["sourceBatchGlobalId"] as? String).orEmpty()
                        val remoteSourceBranchId = (remoteEvent["sourceBranchId"] as? String).orEmpty()
                        val remoteDestinationBranchId = (remoteEvent["destinationBranchId"] as? String).orEmpty()
                        val remoteClaimantUid = (remoteEvent["claimantUid"] as? String).orEmpty()
                        val remoteQuantity = (remoteEvent["quantity"] as? Number)?.toInt() ?: -1

                        val remoteListing = repository.getRemoteDocument("expiry_rescue_listings", listingId).getOrNull()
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
                        Log.w("CloudSyncWorker", "Rescue handoff projection reconciliation skipped for outbox ${record.id}", e)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("CloudSyncWorker", "Rescue projection reconciliation failed", e)
        }
    }

    private suspend fun reconcileRescueCustody(
        dao: com.example.data.PharmacyDao,
        repository: PharmacyRepository,
        branchId: String?
    ) {
        try {
            if (!branchId.isNullOrBlank()) {
                val localCustody = dao.getRescueCustodyForBranchDirect(branchId)
                for (custody in localCustody) {
                    if (custody.firestoreListingId.isBlank()) continue
                    try {
                        val remoteListing = repository.getRemoteDocument("expiry_rescue_listings", custody.firestoreListingId).getOrNull() ?: continue
                        val remoteClaimant = (remoteListing["claimantUid"] as? String).orEmpty()
                        val remoteBranch = (remoteListing["claimantBranchId"] as? String).orEmpty()
                        val remoteQty = (remoteListing["quantity"] as? Number)?.toInt() ?: continue
                        val remoteStatus = (remoteListing["status"] as? String).orEmpty()
                        if (remoteClaimant != custody.claimantUid || remoteBranch != custody.recipientBranchId) continue
                        if (remoteQty < 0 || remoteQty > custody.quantityReceived) continue

                        val expectedStatus = when {
                            remoteStatus.equals("Sold", ignoreCase = true) && remoteQty == 0 -> "SOLD"
                            remoteStatus.equals("In custody", ignoreCase = true) &&
                                custody.status != "SOLD" &&
                                remoteQty <= custody.quantityRemaining -> "IN_CUSTODY"
                            else -> null
                        }
                        if (expectedStatus != null && (custody.quantityRemaining != remoteQty || custody.status != expectedStatus)) {
                            dao.updateRescueCustody(
                                custody.copy(
                                    quantityRemaining = remoteQty,
                                    status = expectedStatus,
                                    updatedAt = System.currentTimeMillis()
                                )
                            )
                        }
                    } catch (e: Exception) {
                        Log.w("CloudSyncWorker", "Rescue custody reconciliation skipped for listing ${custody.firestoreListingId}", e)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("CloudSyncWorker", "Rescue custody reconciliation failed", e)
        }
    }
}
