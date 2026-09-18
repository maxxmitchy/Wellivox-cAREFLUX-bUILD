package com.example

import com.example.domain.rescue.RescueSettlement
import com.example.domain.rescue.RescueSettlementRules
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RescueSettlementRulesTest {
    private fun settlement(
        id: String = "settlement-1",
        saleEventId: String = "sale-1",
        amount: Double = 180.0
    ) = RescueSettlement(
        settlementId = id,
        listingId = "listing-1",
        ownerUid = "owner-1",
        sourceBranchId = "branch-source",
        saleEventId = saleEventId,
        grossSaleRevenue = 2000.0,
        rescuerShare = 180.0,
        settlementAmount = amount,
        actorUid = "admin-1",
        createdAt = 1L
    )

    @Test
    fun settlement_requires_sale_event_lineage_and_exact_amount() {
        assertTrue(RescueSettlementRules.canCommit(settlement()))
        assertFalse(RescueSettlementRules.canCommit(settlement(saleEventId = "")))
        assertFalse(RescueSettlementRules.canCommit(settlement(amount = 120.0)))
    }

    @Test
    fun replay_requires_same_settlement_identity_and_amounts() {
        val original = settlement()
        assertTrue(RescueSettlementRules.isReplay(original, original))
        assertFalse(RescueSettlementRules.isReplay(original, settlement(amount = 120.0)))
        assertFalse(RescueSettlementRules.isReplay(original, settlement(id = "settlement-different")))
        assertFalse(RescueSettlementRules.isReplay(original, settlement(saleEventId = "sale-2")))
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
    @Test
    fun committed_settlement_cannot_be_reused_with_changed_economics() {
        val original = settlement()
        val changed = original.copy(
            grossSaleRevenue = 2500.0,
            rescuerShare = 225.0,
            settlementAmount = 225.0
        )
        assertFalse(RescueSettlementRules.isReplay(original, changed))
    }

    @Test
    fun settlement_transition_is_one_way() {
        assertTrue(
            RescueSettlementRules.canTransition(
                RescueSettlement.Status.PENDING,
                RescueSettlement.Status.COMMITTED
            )
        )
        assertFalse(
            RescueSettlementRules.canTransition(
                RescueSettlement.Status.COMMITTED,
                RescueSettlement.Status.PENDING
            )
        )
        assertFalse(
            RescueSettlementRules.canTransition(
                RescueSettlement.Status.COMMITTED,
                RescueSettlement.Status.FAILED
            )
        )
    }

}
