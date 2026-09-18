package com.example

import com.example.domain.rescue.RescueSettlement
import com.example.domain.rescue.RescueSettlementRules
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RescueSettlementRulesTest {
    private fun settlement(
        id: String = "settlement-1",
        events: List<String> = listOf("sale-1", "sale-2"),
        amount: Double = 180.0
    ) = RescueSettlement(
        settlementId = id,
        listingId = "listing-1",
        ownerUid = "owner-1",
        sourceBranchId = "branch-source",
        saleEventIds = events,
        grossSaleRevenue = 2000.0,
        rescuerShare = 180.0,
        settlementAmount = amount,
        actorUid = "admin-1",
        createdAt = 1L
    )

    @Test
    fun settlement_requires_unique_sale_event_lineage() {
        assertTrue(RescueSettlementRules.canCommit(settlement()))
        assertFalse(
            RescueSettlementRules.canCommit(
                settlement(events = listOf("sale-1", "sale-1"))
            )
        )
    }

    @Test
    fun replay_requires_same_settlement_identity_and_amounts() {
        val original = settlement()
        assertTrue(RescueSettlementRules.isReplay(original, original))
        assertFalse(
            RescueSettlementRules.isReplay(
                original,
                settlement(amount = 120.0)
            )
        )
        assertFalse(
            RescueSettlementRules.isReplay(
                original,
                settlement(id = "settlement-different")
            )
        )
    }

    @Test
    fun committed_settlement_is_terminal() {
        assertFalse(
            RescueSettlementRules.canTransition(
                RescueSettlement.Status.COMMITTED,
                RescueSettlement.Status.PENDING
            )
        )
        assertFalse(
            RescueSettlementRules.canTransition(
                RescueSettlement.Status.COMMITTED,
                RescueSettlement.Status.COMMITTED
            )
        )
    }
}
