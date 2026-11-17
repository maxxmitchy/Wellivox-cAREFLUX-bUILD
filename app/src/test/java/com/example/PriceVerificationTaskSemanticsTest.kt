package com.example

import com.example.data.OperationTask
import com.example.ui.components.operations.isInventoryWorkflowTask
import com.example.ui.components.operations.requiresVerification
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PriceVerificationTaskSemanticsTest {
    @Test
    fun priceReviewRequiresVerificationWithoutEnteringStockReconciliationWorkflow() {
        val task = OperationTask(
            title = "Price Verification: Paracetamol 500mg",
            description = "Confirm branch selling price.",
            urgency = "Medium",
            category = "Price Review",
            branchId = "branch-a",
            inventoryItemId = 7,
            inventoryItemGlobalId = "inventory-7",
            taskType = "PRICE_VERIFICATION"
        )

        assertTrue(task.requiresVerification)
        assertFalse(task.isInventoryWorkflowTask)
    }
}
