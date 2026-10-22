package com.example

import com.example.data.OutboundSmsLog
import com.example.data.communication.CommunicationDraftItem
import com.example.data.communication.CommunicationStatus
import com.example.ui.communication.withLatestDeliveryStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CommunicationDraftStatusProjectionTest {
    private fun draft(status: CommunicationStatus = CommunicationStatus.OFFLINE_PENDING) =
        CommunicationDraftItem(
            id = "draft-1",
            clientTransactionId = "tx-1",
            globalId = "msg-1",
            branchId = "branch-1",
            originatingUserUid = "user-1",
            phoneNumber = "+2348033333333",
            messageContent = "Your prescription is ready.",
            status = status,
            errorMessage = "Previous temporary error",
            isRetryable = true
        )

    private fun log(
        status: String,
        clientTransactionId: String = "tx-1",
        error: String? = null,
        providerMessageId: String? = null
    ) = OutboundSmsLog(
        id = 41,
        globalId = "msg-1",
        clientTransactionId = clientTransactionId,
        branchId = "branch-1",
        originatingUserUid = "user-1",
        recipientPhone = "+2348033333333",
        messageContent = "Your prescription is ready.",
        deliveryStatus = status,
        errorMessage = error,
        providerMessageId = providerMessageId
    )

    @Test
    fun offlineQueueRemainsNotSentUntilDeliveryLogAdvances() {
        val projected = draft().withLatestDeliveryStatus(listOf(log("QUEUED")))
        assertEquals(CommunicationStatus.OFFLINE_PENDING, projected.status)
        assertEquals(41, projected.outboundSmsLogId ?: -1)
        assertFalse(projected.isRetryable)
        assertTrue(projected.errorMessage == null)
    }

    @Test
    fun sentLogUpdatesStaleOfflineDraftAndClearsOldError() {
        val projected = draft().withLatestDeliveryStatus(
            listOf(log("SENT", providerMessageId = "provider-123"))
        )
        assertEquals(CommunicationStatus.SENT, projected.status)
        assertEquals("provider-123", projected.providerMessageId)
        assertEquals(41, projected.outboundSmsLogId)
        assertEquals(null, projected.errorMessage)
        assertFalse(projected.isRetryable)
    }

    @Test
    fun deliveredLogIsNotConfusedWithSentStatus() {
        val projected = draft().withLatestDeliveryStatus(listOf(log("DELIVERED")))
        assertEquals(CommunicationStatus.DELIVERED, projected.status)
    }

    @Test
    fun transientFailureIsActionableAndPreservesError() {
        val projected = draft().withLatestDeliveryStatus(
            listOf(log("TRANSIENT_FAILED", error = "Temporary gateway timeout"))
        )
        assertEquals(CommunicationStatus.FAILED, projected.status)
        assertEquals("Temporary gateway timeout", projected.errorMessage)
        assertTrue(projected.isRetryable)
    }

    @Test
    fun mismatchedTransactionDoesNotOverrideDraftStatus() {
        val original = draft()
        val projected = original.withLatestDeliveryStatus(listOf(log("SENT", clientTransactionId = "other-tx")))
        assertSame(original, projected)
        assertEquals(CommunicationStatus.OFFLINE_PENDING, projected.status)

        val wrongBranch = original.withLatestDeliveryStatus(listOf(log("SENT").copy(branchId = "branch-other")))
        assertSame(original, wrongBranch)
    }

    @Test
    fun readyToSendDraftReflectsQueuedLogAfterDispatchWasStarted() {
        val projected = draft(CommunicationStatus.APPROVED).withLatestDeliveryStatus(listOf(log("QUEUED")))
        assertEquals(CommunicationStatus.QUEUED, projected.status)
    }
}