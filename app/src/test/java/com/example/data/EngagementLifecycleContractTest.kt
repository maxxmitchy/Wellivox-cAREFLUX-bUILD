package com.example.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngagementLifecycleContractTest {

    @Test
    fun lifecycle_allows_expected_forward_paths() {
        assertTrue(isValidEngagementTransition("IDENTIFIED", "STAGED"))
        assertTrue(isValidEngagementTransition("STAGED", "AWAITING_APPROVAL"))
        assertTrue(isValidEngagementTransition("AWAITING_APPROVAL", "APPROVED"))
        assertTrue(isValidEngagementTransition("APPROVED", "QUEUED"))
        assertTrue(isValidEngagementTransition("QUEUED", "CONTACTED"))
        assertTrue(isValidEngagementTransition("CONTACTED", "DELIVERED"))
        assertTrue(isValidEngagementTransition("DELIVERED", "RESPONDED"))
        assertTrue(isValidEngagementTransition("RESPONDED", "RESOLVED"))
        assertTrue(isValidEngagementTransition("DELIVERY_FAILED", "QUEUED"))
        assertTrue(isValidEngagementTransition("DELIVERY_FAILED", "DELIVERED"))
        assertTrue(isValidEngagementTransition("RESCHEDULED", "STAGED"))
    }

    @Test
    fun lifecycle_rejects_illegal_reversal_and_terminal_mutation() {
        assertFalse(isValidEngagementTransition("IDENTIFIED", "CONTACTED"))
        assertFalse(isValidEngagementTransition("DELIVERED", "STAGED"))
        assertFalse(isValidEngagementTransition("RESOLVED", "CONTACTED"))
        assertFalse(isValidEngagementTransition("DISMISSED", "RESOLVED"))
        assertFalse(isValidEngagementTransition("EXPIRED", "STAGED"))
    }

    @Test
    fun lifecycle_accepts_idempotent_same_status_but_terminal_policy_is_enforced_by_mutation_layer() {
        assertTrue(isValidEngagementTransition("CONTACTED", "CONTACTED"))
        assertTrue(isValidEngagementTransition("RESOLVED", "RESOLVED"))
    }

    @Test
    fun manualContactIsAValidAuditableLifecycleEventWithoutClaimingRefillCompletion() {
        assertTrue(isValidEngagementTransition("STAGED", "CONTACTED"))
        assertTrue(isValidEngagementTransition("APPROVED", "CONTACTED"))
        assertTrue(isValidEngagementTransition("QUEUED", "CONTACTED"))
        assertTrue(isValidEngagementOutcome("CONTACTED", "NONE"))
        assertFalse(isValidEngagementOutcome("CONTACTED", "REFILL_COMPLETED"))
        assertFalse(isValidEngagementTransition("RESOLVED", "CONTACTED"))
    }

    @Test
    fun outcome_contract_is_status_specific() {
        assertTrue(isValidEngagementOutcome("RESPONDED", "CUSTOMER_RESPONDED"))
        assertTrue(isValidEngagementOutcome("RESPONDED", "CUSTOMER_VISITED"))
        assertTrue(isValidEngagementOutcome("RESPONDED", "REFILL_DECLINED"))
        assertTrue(isValidEngagementOutcome("RESOLVED", "REFILL_COMPLETED"))
        assertTrue(isValidEngagementOutcome("RESOLVED", "MEDICATION_COLLECTED"))
        assertTrue(isValidEngagementOutcome("RESOLVED", "STOCK_RESOLVED"))
        assertTrue(isValidEngagementOutcome("DISMISSED", "OPPORTUNITY_DISMISSED"))
        assertFalse(isValidEngagementOutcome("RESOLVED", "REFILL_DECLINED"))
        assertFalse(isValidEngagementOutcome("CONTACTED", "CUSTOMER_RESPONDED"))
    }

    @Test
    fun uiOutcomeActionsOnlyEnableWhenTheDomainTransitionIsLegal() {
        assertTrue(isValidEngagementTransition("STAGED", "RESPONDED"))
        assertTrue(isValidEngagementTransition("CONTACTED", "RESOLVED"))
        assertTrue(isValidEngagementTransition("DELIVERED", "RESCHEDULED"))
        assertTrue(isValidEngagementTransition("IDENTIFIED", "DISMISSED"))

        assertFalse(isValidEngagementTransition("IDENTIFIED", "RESPONDED"))
        assertFalse(isValidEngagementTransition("RESOLVED", "RESPONDED"))
        assertFalse(isValidEngagementTransition("DISMISSED", "RESOLVED"))
    }
}
