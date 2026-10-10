package com.example

import com.example.data.Supplier
import com.example.data.SupplierMapper
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class SupplierMapperTest {
    @Test
    fun serializesAllSupplierFieldsRequiredByRemoteSync() {
        val supplier = Supplier(
            id = 42L,
            globalId = "SUPPLIER-GLOBAL-42",
            branchId = "BRANCH_A",
            name = "Lagos Wholesalers",
            contactPerson = "A. Contact",
            email = "sales@example.test",
            phone = "+2348000000000",
            address = "Ikeja",
            paymentTerms = "Net 14",
            leadTimeDays = 5,
            isActive = false,
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_001_000L,
            originatingUserUid = "pharmacist-a",
            version = 3L
        )

        val map = SupplierMapper.toMap(supplier)
        assertEquals("SUPPLIER-GLOBAL-42", map["globalId"])
        assertEquals("BRANCH_A", map["branchId"])
        assertEquals("pharmacist-a", map["originatingUserUid"])
        assertEquals(false, map["isActive"])
        assertEquals(3L, map["version"])
        assertFalse("Device-local Room IDs are not part of Firestore identity", map.containsKey("id"))

        val json = JSONObject(SupplierMapper.toJson(supplier))
        assertEquals("SUPPLIER-GLOBAL-42", json.getString("globalId"))
        assertEquals("Lagos Wholesalers", json.getString("name"))
        assertEquals(3L, json.getLong("version"))
    }

    @Test
    fun mapsRemoteSupplierWithoutRequiringDeviceLocalPrimaryKey() {
        val remote = mapOf<String, Any?>(
            "globalId" to "SUPPLIER-GLOBAL-42",
            "branchId" to "BRANCH_A",
            "name" to "Lagos Wholesalers",
            "contactPerson" to "",
            "email" to "",
            "phone" to "",
            "address" to "",
            "paymentTerms" to "Net 30",
            "leadTimeDays" to 3,
            "isActive" to true,
            "createdAt" to 1000L,
            "updatedAt" to 2000L,
            "originatingUserUid" to "pharmacist-a",
            "version" to 1L
        )
        val parsed = SupplierMapper.fromMap(remote)
        assertNotNull(parsed)
        assertEquals("SUPPLIER-GLOBAL-42", parsed!!.globalId)
        assertEquals(0L, parsed.id)
        assertEquals("BRANCH_A", parsed.branchId)
    }

    @Test
    fun rejectsSupplierPayloadMissingTenantOrCreatorLineage() {
        assertNull(
            SupplierMapper.fromMap(
                mapOf("globalId" to "supplier", "name" to "Missing branch", "originatingUserUid" to "user")
            )
        )
        assertNull(
            SupplierMapper.fromMap(
                mapOf("globalId" to "supplier", "branchId" to "BRANCH_A", "name" to "Missing creator")
            )
        )
    }
}
