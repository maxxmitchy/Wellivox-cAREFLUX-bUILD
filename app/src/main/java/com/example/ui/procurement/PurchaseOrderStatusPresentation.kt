package com.example.ui.procurement

import androidx.compose.ui.graphics.Color
import com.example.data.PurchaseOrder
import com.example.ui.theme.CarefluxTheme
import androidx.compose.runtime.Composable

/**
 * Human-readable display label and semantic presentation mapping for PurchaseOrder status.
 */
object PurchaseOrderStatusPresentation {

    fun toDisplayLabel(status: String): String = when (status) {
        PurchaseOrder.STATUS_DRAFT -> "Draft"
        PurchaseOrder.STATUS_SUBMITTED -> "Submitted"
        PurchaseOrder.STATUS_APPROVED -> "Approved"
        PurchaseOrder.STATUS_ORDERED -> "Ordered"
        PurchaseOrder.STATUS_PARTIALLY_RECEIVED -> "Partially Received"
        PurchaseOrder.STATUS_RECEIVED -> "Received"
        PurchaseOrder.STATUS_CLOSED -> "Closed"
        PurchaseOrder.STATUS_CANCELLED -> "Cancelled"
        else -> status.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
    }

    @Composable
    fun getContainerColor(status: String): Color = when (status) {
        PurchaseOrder.STATUS_DRAFT -> CarefluxTheme.colors.secondaryContainer
        PurchaseOrder.STATUS_SUBMITTED -> CarefluxTheme.colors.primaryContainer
        PurchaseOrder.STATUS_APPROVED -> CarefluxTheme.colors.primaryContainer
        PurchaseOrder.STATUS_ORDERED -> CarefluxTheme.colors.syncPendingUploadContainer
        PurchaseOrder.STATUS_PARTIALLY_RECEIVED -> CarefluxTheme.colors.syncPendingUploadContainer
        PurchaseOrder.STATUS_RECEIVED -> CarefluxTheme.colors.syncSyncedContainer
        PurchaseOrder.STATUS_CLOSED -> CarefluxTheme.colors.secondaryContainer
        PurchaseOrder.STATUS_CANCELLED -> CarefluxTheme.colors.errorContainer
        else -> CarefluxTheme.colors.surfaceVariant
    }

    @Composable
    fun getContentColor(status: String): Color = when (status) {
        PurchaseOrder.STATUS_DRAFT -> CarefluxTheme.colors.onSecondaryContainer
        PurchaseOrder.STATUS_SUBMITTED -> CarefluxTheme.colors.onPrimaryContainer
        PurchaseOrder.STATUS_APPROVED -> CarefluxTheme.colors.onPrimaryContainer
        PurchaseOrder.STATUS_ORDERED -> CarefluxTheme.colors.syncPendingUpload
        PurchaseOrder.STATUS_PARTIALLY_RECEIVED -> CarefluxTheme.colors.syncPendingUpload
        PurchaseOrder.STATUS_RECEIVED -> CarefluxTheme.colors.syncSynced
        PurchaseOrder.STATUS_CLOSED -> CarefluxTheme.colors.onSecondaryContainer
        PurchaseOrder.STATUS_CANCELLED -> CarefluxTheme.colors.error
        else -> CarefluxTheme.colors.onSurfaceVariant
    }
}

enum class ProcurementEntitySyncState(val label: String) {
    PENDING("Pending"),
    SYNCING("Syncing"),
    FAILED("Sync Failed"),
    SYNCED("Synced")
}

object ProcurementSyncPresentation {
    fun resolveSupplierSyncState(
        supplierGlobalId: String,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord>
    ): ProcurementEntitySyncState {
        val relevant = outboxRecords.filter { it.entityType == "SUPPLIER" && it.entityId == supplierGlobalId }
        if (relevant.any { it.status == "FAILED" }) return ProcurementEntitySyncState.FAILED
        if (relevant.any { it.status == "IN_PROGRESS" }) return ProcurementEntitySyncState.SYNCING
        if (relevant.any { it.status == "PENDING" }) return ProcurementEntitySyncState.PENDING
        return ProcurementEntitySyncState.SYNCED
    }

    fun resolvePoSyncState(
        poGlobalId: String,
        clientTxId: String,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord>
    ): ProcurementEntitySyncState {
        val relevant = outboxRecords.filter {
            (it.entityType == "PURCHASE_ORDER" || it.entityType == "PURCHASE_ORDER_LINE" || it.entityType == "PURCHASE_RECEIPT") &&
            (it.entityId == poGlobalId || it.clientTransactionId == clientTxId || it.entityId == clientTxId)
        }
        if (relevant.any { it.status == "FAILED" }) return ProcurementEntitySyncState.FAILED
        if (relevant.any { it.status == "IN_PROGRESS" }) return ProcurementEntitySyncState.SYNCING
        if (relevant.any { it.status == "PENDING" }) return ProcurementEntitySyncState.PENDING
        return ProcurementEntitySyncState.SYNCED
    }

    @Composable
    fun getContainerColor(state: ProcurementEntitySyncState): Color = when (state) {
        ProcurementEntitySyncState.PENDING -> CarefluxTheme.colors.syncPendingUploadContainer
        ProcurementEntitySyncState.SYNCING -> CarefluxTheme.colors.syncSyncingContainer
        ProcurementEntitySyncState.FAILED -> CarefluxTheme.colors.syncErrorContainer
        ProcurementEntitySyncState.SYNCED -> CarefluxTheme.colors.syncSyncedContainer
    }

    @Composable
    fun getContentColor(state: ProcurementEntitySyncState): Color = when (state) {
        ProcurementEntitySyncState.PENDING -> CarefluxTheme.colors.syncPendingUpload
        ProcurementEntitySyncState.SYNCING -> CarefluxTheme.colors.syncSyncing
        ProcurementEntitySyncState.FAILED -> CarefluxTheme.colors.syncError
        ProcurementEntitySyncState.SYNCED -> CarefluxTheme.colors.syncSynced
    }
}
