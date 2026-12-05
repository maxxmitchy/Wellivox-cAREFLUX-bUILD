package com.example.ui.components.operations

import com.example.data.OperationTask
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskCardSupportTest {

    @Test
    fun explicitTaskTitleIsPreserved() {
        val task = OperationTask(
            title = "Verify amoxicillin stock",
            description = "",
            urgency = "HIGH",
            category = "Inventory",
            taskType = "CYCLE_COUNT"
        )

        assertEquals("Verify amoxicillin stock", resolveTaskDisplayTitle(task))
    }

    @Test
    fun coldChainTaskGetsSpecificFallbackTitleWhenLegacyTitleIsBlank() {
        val task = OperationTask(
            title = "",
            description = "",
            urgency = "HIGH",
            category = "Manual",
            taskType = "COLD_CHAIN"
        )

        assertEquals("Review refrigerator temperature", resolveTaskDisplayTitle(task))
    }

    @Test
    fun patientFollowUpUsesKnownPatientNameInFallbackTitle() {
        val task = OperationTask(
            title = "",
            description = "",
            urgency = "MEDIUM",
            category = "Patient care",
            taskType = "PATIENT_FOLLOW_UP",
            verificationCustomerName = "Ada"
        )

        assertEquals("Follow up with Ada", resolveTaskDisplayTitle(task))
    }

    @Test
    fun unknownLegacyTaskStillHasNonEmptyTitle() {
        val task = OperationTask(
            title = "",
            description = "",
            urgency = "LOW",
            category = "Manual",
            taskType = null
        )

        assertEquals("Operational task", resolveTaskDisplayTitle(task))
    }
    @Test
    fun restockTaskUsesAddToOrderActionLabel() {
        val task = OperationTask(
            title = "Restock Camosunate",
            description = "",
            urgency = "MEDIUM",
            category = "Procurement",
            taskType = "RESTOCK"
        )

        assertEquals(
            "Add to order",
            resolvePrimaryActionLabel(
                task = task,
                canClaim = false,
                isTaskBeingClaimed = false,
                isManagerReview = false
            )
        )
    }

    @Test
    fun restockDecisionTaskUsesAddToOrderActionLabel() {
        val task = OperationTask(
            title = "Review replenishment",
            description = "",
            urgency = "MEDIUM",
            category = "Procurement",
            taskType = "RESTOCK_DECISION"
        )

        assertEquals(
            "Add to order",
            resolvePrimaryActionLabel(
                task = task,
                canClaim = false,
                isTaskBeingClaimed = false,
                isManagerReview = false
            )
        )
    }

}
