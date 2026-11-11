package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class InventoryRemoteIdentityTest {

    @Test
    fun remoteDocumentIdentityUsesBranchAndStableGlobalId() {
        assertEquals(
            "CF-171047_7430dcee-ea40-4354-8072-384ef90760f4",
            inventoryRemoteDocumentId(
                "CF-171047",
                "7430dcee-ea40-4354-8072-384ef90760f4"
            )
        )
    }

    @Test
    fun differentGlobalIdsNeverShareRemoteIdentityBecauseOfLocalIdReuse() {
        val firstDeviceItem = inventoryRemoteDocumentId("CF-171047", "global-product-a")
        val secondDeviceItem = inventoryRemoteDocumentId("CF-171047", "global-product-b")

        assertNotEquals(firstDeviceItem, secondDeviceItem)
    }

    @Test
    fun sameGlobalIdHasSameRemoteIdentityAcrossDevices() {
        val deviceA = inventoryRemoteDocumentId("CF-171047", "stable-product-id")
        val deviceB = inventoryRemoteDocumentId("CF-171047", "stable-product-id")

        assertEquals(deviceA, deviceB)
    }

    @Test(expected = IllegalArgumentException::class)
    fun blankGlobalIdIsRejected() {
        inventoryRemoteDocumentId("CF-171047", "")
    }
}
