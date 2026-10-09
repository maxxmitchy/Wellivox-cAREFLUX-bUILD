package com.example.data

import org.json.JSONObject

/**
 * Serialization contract for Supplier synchronization between Room and Firestore.
 */
object SupplierMapper {

    fun toMap(supplier: Supplier): Map<String, Any?> = mapOf(
        "globalId" to supplier.globalId,
        "branchId" to supplier.branchId,
        "name" to supplier.name,
        "contactPerson" to supplier.contactPerson,
        "email" to supplier.email,
        "phone" to supplier.phone,
        "address" to supplier.address,
        "paymentTerms" to supplier.paymentTerms,
        "leadTimeDays" to supplier.leadTimeDays,
        "isActive" to supplier.isActive,
        "createdAt" to supplier.createdAt,
        "updatedAt" to supplier.updatedAt,
        "originatingUserUid" to supplier.originatingUserUid,
        "version" to supplier.version
    )

    fun toJson(supplier: Supplier): String = JSONObject(toMap(supplier)).toString()

    fun fromMap(map: Map<String, Any?>): Supplier? = runCatching {
        val o = JSONObject(map)
        val globalId = o.optString("globalId").ifBlank { o.optString("id") }
        val branchId = o.optString("branchId")
        val name = o.optString("name")
        val originatingUserUid = o.optString("originatingUserUid")
        if (globalId.isBlank() || branchId.isBlank() || name.isBlank() || originatingUserUid.isBlank()) {
            return null
        }
        Supplier(
            id = (o.opt("id") as? Number)?.toLong() ?: 0L,
            globalId = globalId,
            branchId = branchId,
            name = name,
            contactPerson = o.optString("contactPerson", ""),
            email = o.optString("email", ""),
            phone = o.optString("phone", ""),
            address = o.optString("address", ""),
            paymentTerms = o.optString("paymentTerms", "Net 30"),
            leadTimeDays = o.optInt("leadTimeDays", 3),
            isActive = o.optBoolean("isActive", true),
            createdAt = (o.opt("createdAt") as? Number)?.toLong() ?: System.currentTimeMillis(),
            updatedAt = (o.opt("updatedAt") as? Number)?.toLong() ?: System.currentTimeMillis(),
            originatingUserUid = originatingUserUid,
            version = (o.opt("version") as? Number)?.toLong() ?: 1L
        )
    }.getOrNull()
}
