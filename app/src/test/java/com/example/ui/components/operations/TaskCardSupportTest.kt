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

    @Test
    fun verifiedMetricUsesCalculatedVarianceInsteadOfStaleStoredValue() {
        val task = OperationTask(
            title = "Cycle count",
            description = "",
            urgency = "HIGH",
            category = "Inventory",
            taskType = "CYCLE_COUNT",
            verifiedSystemQuantity = 0,
            verifiedCountedQuantity = 4,
            verifiedStockVariance = 0
        )

        assertEquals("Net change +4", formatTaskContextMetricChip(task, null, null, 0))
    }

    @Test
    fun negativeCountSentinelIsNotShownAsPhysicalCountOrNetChange() {
        val task = OperationTask(
            title = "Cycle count",
            description = "",
            urgency = "HIGH",
            category = "Inventory",
            taskType = "CYCLE_COUNT",
            verifiedSystemQuantity = 0,
            verifiedCountedQuantity = -1,
            verifiedStockVariance = 0
        )

        assertEquals(null, formatTaskContextMetricChip(task, null, null, 0))
    }

    @Test
    fun validZeroVarianceIsPreserved() {
        val task = OperationTask(
            title = "Cycle count",
            description = "",
            urgency = "HIGH",
            category = "Inventory",
            taskType = "CYCLE_COUNT",
            verifiedSystemQuantity = 5,
            verifiedCountedQuantity = 5,
            verifiedStockVariance = 0
        )

        assertEquals("Net change 0", formatTaskContextMetricChip(task, null, null, 0))
    }

    @Test
    fun batchEvidenceVarianceIsCalculatedFromRecordedAndCountedQuantities() {
        val rows = parseVerifiedBatchEvidence(
            """[{"batchNumber":"B-01","recordedQuantity":8,"countedQuantity":5,"variance":0}]"""
        )

        assertEquals(1, rows.size)
        assertEquals(-3, rows.single().variance)
    }

    @Test
    fun batchEvidenceIgnoresNegativeSentinelRows() {
        val rows = parseVerifiedBatchEvidence(
            """[{"batchNumber":"B-01","recordedQuantity":8,"countedQuantity":-1,"variance":0}]"""
        )

        assertEquals(0, rows.size)
    }

}
