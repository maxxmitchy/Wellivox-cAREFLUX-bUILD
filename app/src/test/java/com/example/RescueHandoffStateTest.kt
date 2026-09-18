package com.example

import com.example.domain.rescue.RescueTransfer
import com.example.domain.rescue.RescueTransferRules
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RescueHandoffStateTest {
    @Test
    fun transfer_requires_receive_before_terminal_success() {
        assertTrue(
            RescueTransferRules.canTransition(
                RescueTransfer.Status.INITIATED,
                RescueTransfer.Status.IN_TRANSIT
            )
        )
        assertTrue(
            RescueTransferRules.canTransition(
                RescueTransfer.Status.IN_TRANSIT,
                RescueTransfer.Status.RECEIVED
            )
        )
        assertFalse(
            RescueTransferRules.canTransition(
                RescueTransfer.Status.RECEIVED,
                RescueTransfer.Status.IN_TRANSIT
            )
        )
        assertFalse(
            RescueTransferRules.canTransition(
                RescueTransfer.Status.FAILED,
                RescueTransfer.Status.RECEIVED
            )
        )
    }
}
