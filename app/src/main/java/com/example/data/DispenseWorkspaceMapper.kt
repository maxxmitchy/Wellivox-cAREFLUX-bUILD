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

    private fun JSONObject.stringOrEmpty(key: String): String = optString(key, "")
    private fun JSONObject.stringOrNull(key: String): String? =
        if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotBlank() } else null
    private fun JSONObject.longOrZero(key: String): Long {
        val value = opt(key)
        return when (value) {
            is Number -> value.toLong()
            is com.google.firebase.Timestamp -> value.toDate().time
            else -> value?.toString()?.toLongOrNull() ?: 0L
        }
    }
    private fun JSONObject.intOrZero(key: String): Int = optInt(key, 0)
    private fun JSONObject.booleanOrFalse(key: String): Boolean = optBoolean(key, false)

    fun sessionFromMap(value: Map<String, Any?>): DispenseSession? = runCatching {
        val o = JSONObject(value)
        val globalId = o.stringOrEmpty("globalId").ifBlank { o.stringOrEmpty("id") }
        val branchId = o.stringOrEmpty("branchId")
        val createdByUid = o.stringOrEmpty("createdByUid")
        if (globalId.isBlank() || branchId.isBlank() || createdByUid.isBlank()) return null
        DispenseSession(
            globalId = globalId,
            branchId = branchId,
            customerId = if (o.has("customerId") && !o.isNull("customerId")) o.optInt("customerId") else null,
            customerNameSnapshot = o.stringOrEmpty("customerNameSnapshot"),
            status = o.stringOrEmpty("status").ifBlank { "ACTIVE" },
            createdByUid = createdByUid,
            createdByName = o.stringOrEmpty("createdByName"),
            claimedByUid = o.stringOrNull("claimedByUid"),
            claimedByName = o.stringOrNull("claimedByName"),
            createdAt = o.longOrZero("createdAt"),
            updatedAt = o.longOrZero("updatedAt"),
            lastActivityAt = o.longOrZero("lastActivityAt"),
            staleAt = o.longOrZero("staleAt"),
            completedAt = if (o.has("completedAt") && !o.isNull("completedAt")) o.optLong("completedAt") else null,
            cancelledAt = if (o.has("cancelledAt") && !o.isNull("cancelledAt")) o.optLong("cancelledAt") else null,
            version = o.optLong("version", 1L),
            clientTransactionId = o.stringOrEmpty("clientTransactionId"),
            originatingUserUid = o.stringOrEmpty("originatingUserUid").ifBlank { createdByUid }
        )
    }.getOrNull()

    fun itemFromMap(value: Map<String, Any?>): DispenseItem? = runCatching {
        val o = JSONObject(value)
        val globalId = o.stringOrEmpty("globalId").ifBlank { o.stringOrEmpty("id") }
        val sessionId = o.stringOrEmpty("sessionId")
        val branchId = o.stringOrEmpty("branchId")
        val addedByUid = o.stringOrEmpty("addedByUid")
        if (globalId.isBlank() || sessionId.isBlank() || branchId.isBlank() || addedByUid.isBlank()) return null
        DispenseItem(
            globalId = globalId,
            sessionId = sessionId,
            branchId = branchId,
            inventoryItemGlobalId = o.stringOrEmpty("inventoryItemGlobalId"),
            inventoryItemId = o.optInt("inventoryItemId"),
            productNameSnapshot = o.stringOrEmpty("productNameSnapshot"),
            dosageSnapshot = o.stringOrEmpty("dosageSnapshot"),
            unitFormSnapshot = o.stringOrEmpty("unitFormSnapshot"),
            quantity = o.intOrZero("quantity"),
            needsRefill = o.booleanOrFalse("needsRefill"),
            status = o.stringOrEmpty("status").ifBlank { "ACTIVE" },
            addedByUid = addedByUid,
            addedByName = o.stringOrEmpty("addedByName"),
            createdAt = o.longOrZero("createdAt"),
            updatedAt = o.longOrZero("updatedAt"),
            version = o.optLong("version", 1L),
            clientTransactionId = o.stringOrEmpty("clientTransactionId"),
            originatingUserUid = o.stringOrEmpty("originatingUserUid").ifBlank { addedByUid }
        )
    }.getOrNull()

    fun activityFromMap(value: Map<String, Any?>): DispenseActivity? = runCatching {
        val o = JSONObject(value)
        val globalId = o.stringOrEmpty("globalId").ifBlank { o.stringOrEmpty("id") }
        val sessionId = o.stringOrEmpty("sessionId")
        val branchId = o.stringOrEmpty("branchId")
        val actorUid = o.stringOrEmpty("actorUid")
        if (globalId.isBlank() || sessionId.isBlank() || branchId.isBlank() || actorUid.isBlank()) return null
        DispenseActivity(
            globalId = globalId,
            sessionId = sessionId,
            branchId = branchId,
            actorUid = actorUid,
            actorName = o.stringOrEmpty("actorName"),
            eventType = o.stringOrEmpty("eventType"),
            inventoryItemGlobalId = o.stringOrNull("inventoryItemGlobalId"),
            quantity = if (o.has("quantity") && !o.isNull("quantity")) o.optInt("quantity") else null,
            createdAt = o.longOrZero("createdAt"),
            clientTransactionId = o.stringOrEmpty("clientTransactionId"),
            originatingUserUid = o.stringOrEmpty("originatingUserUid").ifBlank { actorUid }
        )
    }.getOrNull()
}
