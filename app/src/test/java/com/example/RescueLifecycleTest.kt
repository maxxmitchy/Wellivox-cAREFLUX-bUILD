package com.example

import com.example.domain.rescue.RescueLifecycle
import com.example.domain.rescue.RescueLifecycleRules
import com.example.domain.rescue.RescueSaleReplayRules
import com.example.domain.rescue.RescueSaleReplayState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RescueLifecycleTest {

    @Test
    fun persisted_statuses_round_trip_to_canonical_lifecycle() {
        val expected = mapOf(
            RescueLifecycle.LISTED to "Available",
            RescueLifecycle.MATCHED to "Matched",
            RescueLifecycle.ACCEPTED to "Accepted",
            RescueLifecycle.IN_HANDOFF to "In handoff",
            RescueLifecycle.IN_CUSTODY to "In custody",
            RescueLifecycle.RESCUED_STOCK to "Rescued stock",
            RescueLifecycle.RESOLD to "Sold",
            RescueLifecycle.SALE_RECORDED to "Sale recorded",
            RescueLifecycle.VALUE_RECOVERED to "Value recovered",
            RescueLifecycle.SETTLED to "Settled",
            RescueLifecycle.EXPIRED to "Expired",
            RescueLifecycle.RETRACTED to "Retracted",
            RescueLifecycle.REJECTED to "Rejected",
            RescueLifecycle.CANCELLED to "Cancelled",
            RescueLifecycle.TRANSFER_FAILED to "Transfer failed"
        )
        expected.forEach { (lifecycle, persisted) ->
            assertEquals(lifecycle, RescueLifecycleRules.fromPersistedStatus(persisted))
            assertEquals(persisted, RescueLifecycleRules.toPersistedStatus(lifecycle))
        }
    }

    @Test
    fun accepted_listing_can_explicitly_enter_awaiting_handoff_before_custody() {
        assertTrue(RescueLifecycleRules.requireValidTransition("Accepted", "In handoff"))
        assertTrue(RescueLifecycleRules.requireValidTransition("In handoff", "In custody"))
        assertFalse(RescueLifecycleRules.requireValidTransition("In handoff", "Available"))
    }

    @Test
    fun actual_remote_listing_transitions_are_allowed() {
        assertTrue(RescueLifecycleRules.requireValidTransition("Available", "Matched"))
        assertTrue(RescueLifecycleRules.requireValidTransition("Matched", "Accepted"))
        assertTrue(RescueLifecycleRules.requireValidTransition("Accepted", "In custody"))
        assertTrue(RescueLifecycleRules.requireValidTransition("In custody", "Rescued stock"))
        assertTrue(RescueLifecycleRules.requireValidTransition("Rescued stock", "Sold"))
        assertTrue(RescueLifecycleRules.requireValidTransition("Available", "Retracted"))
        assertTrue(RescueLifecycleRules.requireValidTransition("Available", "Expired"))
    }

    @Test
    fun terminal_listing_states_cannot_transition() {
        listOf("Sold", "Retracted", "Expired", "Rejected", "Cancelled", "Settled").forEach { terminal ->
            assertFalse(
                RescueLifecycleRules.requireValidTransition(terminal, "Available")
            )
        }
    }

    @Test
    fun unknown_persisted_status_fails_closed() {
        assertEquals(null, RescueLifecycleRules.fromPersistedStatus("Claimed_Other"))
        assertFalse(RescueLifecycleRules.requireValidTransition("Claimed_Other", "Accepted"))
        assertFalse(RescueLifecycleRules.requireValidTransition("Available", "Claimed_Other"))
    }

    @Test
    fun lifecycle_does_not_allow_sale_to_reopen_listing() {
        assertFalse(RescueLifecycleRules.requireValidTransition("Sold", "In custody"))
        assertFalse(RescueLifecycleRules.requireValidTransition("Sold", "Available"))
    }

    @Test
    fun rescueSaleReplay_allowsLaterSales_to_reduceListingQuantity() {
        val replay = RescueSaleReplayState(
            listingExists = true,
            listingClaimantUid = "claimant-1",
            listingClaimantBranchId = "branch-1",
            listingStatus = "In custody",
            listingQuantity = 2L,
            saleEventExists = true,
            saleEventListingId = "listing-1",
            saleEventClaimantUid = "claimant-1",
            saleEventBranchId = "branch-1",
            saleEventQuantity = 3L,
            saleEventRemainingQuantity = 3L
        )

        assertTrue(
            RescueSaleReplayRules.isComplete(
                replay,
                listingId = "listing-1",
                claimantUid = "claimant-1",
                claimantBranchId = "branch-1",
                quantity = 3
            )
        )
    }

    @Test
    fun rescueSaleReplay_rejectsQuantityGreaterThanAuthoritativeEventRemaining() {
        val replay = RescueSaleReplayState(
            listingExists = true,
            listingClaimantUid = "claimant-1",
            listingClaimantBranchId = "branch-1",
            listingStatus = "In custody",
            listingQuantity = 4L,
            saleEventExists = true,
            saleEventListingId = "listing-1",
            saleEventClaimantUid = "claimant-1",
            saleEventBranchId = "branch-1",
            saleEventQuantity = 3L,
            saleEventRemainingQuantity = 3L
        )

        assertFalse(
            RescueSaleReplayRules.isComplete(
                replay,
                listingId = "listing-1",
                claimantUid = "claimant-1",
                claimantBranchId = "branch-1",
                quantity = 3
            )
        )
    }
}
