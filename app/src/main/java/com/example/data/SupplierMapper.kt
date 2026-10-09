package com.example.data

import org.json.JSONObject

/**
 * Serialization contract for Supplier synchronization between Room and Firestore.
 */
object SupplierMapper {
    fun toMap(supplier: Supplier): Map<String, Any> = mapOf(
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

    fun toJson(supplier: Supplier): String {
        val json = JSONObject()
        toMap(supplier).forEach { (key, value) -> json.put(key, value) }
        return json.toString()
    }

    fun fromMap(map: Map<String, Any?>): Supplier? = runCatching {
        fun string(key: String, fallback: String = ""): String =
            map[key]?.toString()?.takeIf { it != "null" } ?: fallback

        fun long(key: String, fallback: Long): Long =
            when (val value = map[key]) {
                is Number -> value.toLong()
                is String -> value.toLongOrNull() ?: fallback
                else -> fallback
            }

        fun int(key: String, fallback: Int): Int =
            when (val value = map[key]) {
                is Number -> value.toInt()
                is String -> value.toIntOrNull() ?: fallback
                else -> fallback
            }

        fun bool(key: String, fallback: Boolean): Boolean =
            when (val value = map[key]) {
                is Boolean -> value
                is String -> value.toBooleanStrictOrNull() ?: fallback
                else -> fallback
            }

        val globalId = string("globalId").ifBlank { string("id") }
        val branchId = string("branchId")
        val name = string("name")
        val originatingUserUid = string("originatingUserUid")
        if (globalId.isBlank() || branchId.isBlank() || name.isBlank() || originatingUserUid.isBlank()) {
            return null
        }

        Supplier(
            id = long("id", 0L),
            globalId = globalId,
            branchId = branchId,
            name = name,
            contactPerson = string("contactPerson"),
            email = string("email"),
            phone = string("phone"),
            address = string("address"),
            paymentTerms = string("paymentTerms", "Net 30"),
            leadTimeDays = int("leadTimeDays", 3),
            isActive = bool("isActive", true),
            createdAt = long("createdAt", System.currentTimeMillis()),
            updatedAt = long("updatedAt", System.currentTimeMillis()),
            originatingUserUid = originatingUserUid,
            version = long("version", 1L)
        )
    }.getOrNull()
}
