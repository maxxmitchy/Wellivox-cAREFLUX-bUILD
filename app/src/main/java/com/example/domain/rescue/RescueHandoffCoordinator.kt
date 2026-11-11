package com.example.domain.rescue

import com.example.data.BatchStatus
import com.example.data.InventoryBatch
import com.example.data.InventoryItem
import com.example.data.InventoryLedgerEntry
import com.example.data.PharmacyRepository
import com.example.data.RescueCustody
import com.example.data.RescueListing
import com.example.data.sync.SyncOutboxRecord
import org.json.JSONObject
import java.util.UUID

/**
 * Coordinates the local half of a Rescue handoff.
 *
 * Local Room is the physical-inventory authority. The operation is deliberately
 * idempotent on firestoreId: retrying a received handoff returns the existing
 * custody record instead of moving stock twice.
 *
 * The remote listing transition is intentionally separate. A caller should
 * confirm the Firestore handoff only after this transaction commits.
 */
class RescueHandoffCoordinator(
    private val repository: PharmacyRepository
) {
    sealed class Result {
        data class Received(val custody: RescueCustody, val transferId: String) : Result()
        data class AlreadyReceived(val custody: RescueCustody) : Result()
    }

    suspend fun receive(
        listing: RescueListing,
        actorUid: String,
        recipientBranchId: String
    ): Result {
        require(actorUid.isNotBlank()) { "Authenticated actor is required" }
        require(recipientBranchId.isNotBlank()) { "Recipient branch is required" }
        require(listing.firestoreId.isNotBlank()) { "Rescue listing identity is missing" }
        require(listing.ownerUid.isNotBlank() && listing.branchId.isNotBlank()) { "Rescue owner lineage is missing" }
        require(listing.claimantUid == actorUid) { "Only the accepted claimant can receive this Rescue listing" }
        require(listing.claimantBranchId == recipientBranchId) { "Recipient branch does not match the accepted claim" }
        require(
            RescueLifecycleRules.fromPersistedStatus(listing.status) == RescueLifecycle.ACCEPTED
        ) { "Rescue listing is not awaiting handoff" }
        require(listing.quantity > 0) { "Rescue quantity must be positive" }
        require(listing.inventoryItemGlobalId.isNotBlank()) { "Rescue listing has no stable product identity" }
        require(listing.inventoryBatchGlobalId.isNotBlank()) { "Rescue listing has no stable batch identity" }

        val existingCustody = repository.getRescueCustodyByListingId(listing.firestoreId)
        if (existingCustody != null) {
            val recipientItem = repository.getInventoryItemById(existingCustody.inventoryItemId)
            val recipientBatch = repository.getBatchByIdAndBranchDirect(
                existingCustody.inventoryBatchId,
                recipientBranchId
            )
            require(
                matchesRescueHandoffReplay(
                    listing = listing,
                    custody = existingCustody,
                    actorUid = actorUid,
                    recipientBranchId = recipientBranchId,
                    recipientItem = recipientItem,
                    recipientBatch = recipientBatch
                )
            ) { "Conflicting or incomplete Rescue custody record exists for this listing" }
            // Remaining quantity may be lower after sales, but it must still
            // agree with the dedicated physical batch before replay is accepted.
            return Result.AlreadyReceived(existingCustody)
        }

        val sourceItem = repository.getInventoryItemById(listing.inventoryItemId)
            ?: throw IllegalStateException("Source inventory item is no longer available locally")
        require(sourceItem.branchId == listing.branchId) { "Source inventory branch mismatch" }
        require(sourceItem.globalId == listing.inventoryItemGlobalId) { "Source product identity no longer matches the Rescue listing" }

        val sourceBatch = repository
            .getBatchesForItemAndBranchDirect(sourceItem.id, listing.branchId)
            .firstOrNull { it.globalId == listing.inventoryBatchGlobalId }
            ?: throw IllegalStateException("Source Rescue batch is no longer available locally")

        require(sourceBatch.id == listing.inventoryBatchId) { "Source batch ID no longer matches the Rescue listing" }
        require(sourceBatch.batchNumber == listing.batchNumber) { "Source batch number no longer matches the Rescue listing" }
        require(sourceBatch.expiryDate == listing.expiryDate) { "Source batch expiry no longer matches the Rescue listing" }
        require(sourceBatch.status == BatchStatus.ACTIVE) { "Source Rescue batch is not active" }
        require(sourceBatch.stockQuantity >= listing.quantity) { "Source Rescue batch no longer has enough stock" }
        require(sourceBatch.expiryDate > System.currentTimeMillis()) { "Cannot receive expired Rescue stock" }

        // Never fabricate a product at the destination. Product identity is
        // resolved by the stable globalId and must already exist in the branch.
        val recipientItem = repository.getInventoryItemByGlobalIdAndBranch(
            listing.inventoryItemGlobalId,
            recipientBranchId
        ) ?: throw IllegalStateException(
            "The rescued product is not yet registered in the recipient pharmacy inventory"
        )

        val now = System.currentTimeMillis()
        val transferId = "rescue_transfer_${UUID.randomUUID()}"
        val sourceReferenceId = "RESCUE_HANDOFF:${listing.firestoreId}:SOURCE"
        val destinationReferenceId = "RESCUE_HANDOFF:${listing.firestoreId}:DESTINATION"

        val recipientBatch = InventoryBatch(
            id = 0,
            inventoryItemId = recipientItem.id,
            inventoryItemGlobalId = recipientItem.globalId,
            batchNumber = sourceBatch.batchNumber,
            expiryDate = sourceBatch.expiryDate,
            stockQuantity = listing.quantity,
            dateReceived = now,
            supplier = sourceBatch.supplier,
            price = listing.sellingPrice,
            costPrice = sourceBatch.costPrice,
            receivedAt = now,
            status = BatchStatus.ACTIVE,
            branchId = recipientBranchId,
            version = 1L,
            updatedAt = now,
            originatingUserUid = actorUid,
            globalId = sourceBatch.globalId
        )

        val custody = RescueCustody(
            firestoreListingId = listing.firestoreId,
            sourceBranchId = listing.branchId,
            recipientBranchId = recipientBranchId,
            ownerUid = listing.ownerUid,
            claimantUid = actorUid,
            productName = listing.productName,
            batchNumber = sourceBatch.batchNumber,
            inventoryBatchGlobalId = sourceBatch.globalId,
            inventoryItemId = recipientItem.id,
            inventoryBatchId = 0,
            quantityReceived = listing.quantity,
            quantityRemaining = listing.quantity,
            expiryDate = sourceBatch.expiryDate,
            acquisitionUnitPrice = sourceBatch.costPrice,
            rescueSaleUnitPrice = listing.sellingPrice,
            rescueCommissionPercentage = listing.commissionPercentage,
            receivedAt = now,
            status = "IN_CUSTODY",
            clientTransactionId = transferId,
            originatingUserUid = actorUid,
            updatedAt = now
        )

        val sourceLedger = InventoryLedgerEntry(
            inventoryItemId = sourceItem.id,
            itemName = sourceItem.name,
            batchNumber = sourceBatch.batchNumber,
            transactionType = "BRANCH_TRANSFER",
            quantity = -listing.quantity,
            unitPrice = sourceBatch.costPrice,
            totalValue = sourceBatch.costPrice * listing.quantity,
            debitAccount = "IN_TRANSIT:$transferId",
            creditAccount = "INVENTORY:${listing.branchId}",
            referenceId = sourceReferenceId,
            actorName = actorUid,
            notes = "Rescue handoff to branch $recipientBranchId",
            timestamp = now,
            branchId = listing.branchId
        )

        val recipientLedger = InventoryLedgerEntry(
            inventoryItemId = recipientItem.id,
            itemName = recipientItem.name,
            batchNumber = sourceBatch.batchNumber,
            transactionType = "BRANCH_TRANSFER",
            quantity = listing.quantity,
            unitPrice = sourceBatch.costPrice,
            totalValue = sourceBatch.costPrice * listing.quantity,
            debitAccount = "INVENTORY:$recipientBranchId",
            creditAccount = "IN_TRANSIT:$transferId",
            referenceId = destinationReferenceId,
            actorName = actorUid,
            notes = "Rescue handoff received from branch ${listing.branchId}",
            timestamp = now,
            branchId = recipientBranchId
        )

        val handoffConfirmationPayload = JSONObject().apply {
            put("listingId", listing.firestoreId)
            put("transferId", transferId)
            put("claimantUid", actorUid)
            put("claimantBranchId", recipientBranchId)
            put("sourceBranchId", listing.branchId)
            put("sourceInventoryItemId", sourceItem.id)
            put("sourceBatchGlobalId", sourceBatch.globalId)
            put("destinationBranchId", recipientBranchId)
            put("destinationInventoryItemId", recipientItem.id)
            put("quantity", listing.quantity)
        }.toString()

        // The atomic remote Rescue handoff owns the cloud-side inventory mutation.
        // Do not enqueue generic INVENTORY/INVENTORY_BATCH writes for the same movement:
        // those payloads can become stale and overwrite newer cloud state after a retry.
        val handoffConfirmationOutbox = SyncOutboxRecord(
            branchId = recipientBranchId,
            entityType = "RESCUE_HANDOFF",
            entityId = listing.firestoreId,
            operationType = "RESCUE_HANDOFF_CONFIRM",
            payloadJson = handoffConfirmationPayload,
            originatingUserUid = actorUid,
            clientTransactionId = transferId
        )

        val custodyResult = repository.executeRescueHandoffTransaction(
            listing = listing,
            sourceItem = sourceItem,
            sourceBatch = sourceBatch,
            recipientItem = recipientItem,
            recipientBatch = recipientBatch,
            custody = custody,
            sourceLedger = sourceLedger,
            recipientLedger = recipientLedger,
            sourceOutbox = null,
            recipientOutbox = null,
            handoffConfirmationOutbox = handoffConfirmationOutbox,
            sourceBatchOutbox = null,
            recipientBatchOutbox = null
        )

        return Result.Received(custodyResult, transferId)
    }

    private fun inventoryPayload(item: InventoryItem, branchId: String, rescueTransferId: String? = null, rescueListingId: String? = null, rescueSourceBatchGlobalId: String? = null): String =
        JSONObject().apply {
            put("id", item.id)
            put("globalId", item.globalId)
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
            put("brand", item.brand)
            put("salesStrategy", item.salesStrategy)
            put("lastSoldDate", item.lastSoldDate)
            put("totalSoldQuantity", item.totalSoldQuantity)
            put("lastUpdated", System.currentTimeMillis())
            put("branchId", branchId)
            put("originatingUserUid", item.originatingUserUid)
            put("imageUri", item.imageUri ?: "")
            rescueTransferId?.let { put("rescueHandoffTransferId", it) }
            rescueListingId?.let { put("rescueHandoffListingId", it) }
            rescueSourceBatchGlobalId?.let { put("rescueHandoffSourceBatchGlobalId", it) }
        }.toString()

    private fun batchPayload(
        batch: InventoryBatch,
        branchId: String,
        rescueTransferId: String? = null,
        rescueListingId: String? = null,
        rescueSourceBatchGlobalId: String? = null
    ): String =
        JSONObject().apply {
            put("inventoryItemId", batch.inventoryItemId)
            put("batchNumber", batch.batchNumber)
            put("stockQuantity", batch.stockQuantity)
            put("expiryDate", batch.expiryDate)
            put("price", batch.price)
            put("costPrice", batch.costPrice)
            put("receivedAt", batch.receivedAt)
            put("branchId", branchId)
            put("version", batch.version)
            put("updatedAt", batch.updatedAt)
            put("originatingUserUid", batch.originatingUserUid)
            put("globalId", batch.globalId)
            put("status", batch.status)
            rescueTransferId?.let { put("rescueHandoffTransferId", it) }
            rescueListingId?.let { put("rescueHandoffListingId", it) }
            rescueSourceBatchGlobalId?.let { put("rescueHandoffSourceBatchGlobalId", it) }
        }.toString()
}


/**
 * Validates that a previously persisted custody row represents this exact
 * listing handoff. Remaining quantity is intentionally excluded because sales
 * may have occurred since the original receive operation.
 */
internal fun matchesRescueHandoffReplay(
    listing: RescueListing,
    custody: RescueCustody,
    actorUid: String,
    recipientBranchId: String,
    recipientItem: InventoryItem?,
    recipientBatch: InventoryBatch?
): Boolean =
    custody.firestoreListingId == listing.firestoreId &&
        custody.sourceBranchId == listing.branchId &&
        custody.recipientBranchId == recipientBranchId &&
        custody.ownerUid == listing.ownerUid &&
        custody.claimantUid == actorUid &&
        custody.claimantUid == listing.claimantUid &&
        custody.productName == listing.productName &&
        custody.batchNumber == listing.batchNumber &&
        custody.inventoryBatchGlobalId == listing.inventoryBatchGlobalId &&
        custody.quantityReceived == listing.quantity &&
        custody.quantityRemaining in 0..custody.quantityReceived &&
        custody.expiryDate == listing.expiryDate &&
        custody.rescueSaleUnitPrice == listing.sellingPrice &&
        custody.rescueCommissionPercentage == listing.commissionPercentage &&
        recipientItem != null &&
        recipientItem.id == custody.inventoryItemId &&
        recipientItem.branchId == recipientBranchId &&
        recipientItem.globalId == listing.inventoryItemGlobalId &&
        recipientBatch != null &&
        recipientBatch.id == custody.inventoryBatchId &&
        recipientBatch.branchId == recipientBranchId &&
        recipientBatch.inventoryItemId == recipientItem.id &&
        recipientBatch.globalId == custody.inventoryBatchGlobalId &&
        recipientBatch.batchNumber == custody.batchNumber &&
        recipientBatch.expiryDate == custody.expiryDate &&
        recipientBatch.stockQuantity == custody.quantityRemaining
