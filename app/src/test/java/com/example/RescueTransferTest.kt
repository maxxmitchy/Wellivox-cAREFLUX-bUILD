package com.example

import com.example.domain.rescue.RescueTransfer
import com.example.domain.rescue.RescueTransferRules
import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class RescueTransferTest {
    @Test
    fun transferMustDistinguishInitiationFromPhysicalReceipt() {
        assertTrue(RescueTransferRules.canTransition(RescueTransfer.Status.INITIATED, RescueTransfer.Status.IN_TRANSIT))
        assertTrue(RescueTransferRules.canTransition(RescueTransfer.Status.IN_TRANSIT, RescueTransfer.Status.RECEIVED))
        assertFalse(RescueTransferRules.canTransition(RescueTransfer.Status.RECEIVED, RescueTransfer.Status.INITIATED))
    }

    @Test
    fun terminalTransferStatesCannotTransition() {
        assertFalse(RescueTransferRules.canTransition(RescueTransfer.Status.FAILED, RescueTransfer.Status.RECEIVED))
        assertFalse(RescueTransferRules.canTransition(RescueTransfer.Status.CANCELLED, RescueTransfer.Status.IN_TRANSIT))
    }
}
