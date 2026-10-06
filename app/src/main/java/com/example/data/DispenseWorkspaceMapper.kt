package com.example.data

import org.json.JSONObject

/**
 * Single serialization contract for the durable dispensing workspace.
 * Firestore and the local outbox use the same field names.
 */
object DispenseWorkspaceMapper {

    fun sessionMap(value: DispenseSession): Map<String, Any?> = mapOf(
        "globalId" to value.globalId,
        "branchId" to value.branchId,
        "customerId" to value.customerId,
        "customerNameSnapshot" to value.customerNameSnapshot,
        "status" to value.status,
        "createdByUid" to value.createdByUid,
        "createdByName" to value.createdByName,
        "claimedByUid" to value.claimedByUid,
        "claimedByName" to value.claimedByName,
        "createdAt" to value.createdAt,
        "updatedAt" to value.updatedAt,
        "lastActivityAt" to value.lastActivityAt,
        "staleAt" to value.staleAt,
        "completedAt" to value.completedAt,
        "cancelledAt" to value.cancelledAt,
        "version" to value.version,
        "clientTransactionId" to value.clientTransactionId,
        "originatingUserUid" to value.originatingUserUid
    )

    fun itemMap(value: DispenseItem): Map<String, Any?> = mapOf(
        "globalId" to value.globalId,
        "sessionId" to value.sessionId,
        "branchId" to value.branchId,
        "inventoryItemGlobalId" to value.inventoryItemGlobalId,
        "inventoryItemId" to value.inventoryItemId,
        "productNameSnapshot" to value.productNameSnapshot,
        "dosageSnapshot" to value.dosageSnapshot,
        "unitFormSnapshot" to value.unitFormSnapshot,
        "quantity" to value.quantity,
        "needsRefill" to value.needsRefill,
        "status" to value.status,
        "addedByUid" to value.addedByUid,
        "addedByName" to value.addedByName,
        "createdAt" to value.createdAt,
        "updatedAt" to value.updatedAt,
        "version" to value.version,
        "clientTransactionId" to value.clientTransactionId,
        "originatingUserUid" to value.originatingUserUid
    )

    fun activityMap(value: DispenseActivity): Map<String, Any?> = mapOf(
        "globalId" to value.globalId,
        "sessionId" to value.sessionId,
        "branchId" to value.branchId,
        "actorUid" to value.actorUid,
        "actorName" to value.actorName,
        "eventType" to value.eventType,
        "inventoryItemGlobalId" to value.inventoryItemGlobalId,
        "quantity" to value.quantity,
        "createdAt" to value.createdAt,
        "clientTransactionId" to value.clientTransactionId,
        "originatingUserUid" to value.originatingUserUid
    )

    fun json(map: Map<String, Any?>): String = JSONObject(map).toString()
}
