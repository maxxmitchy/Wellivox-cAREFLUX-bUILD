package com.example

import com.example.data.OperationTask
import com.example.ui.components.operations.isInventoryWorkflowTask
import com.example.ui.components.operations.requiresVerification
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InventoryReplenishmentTaskSemanticsTest {
    private fun task(type: String) = OperationTask(
        title = "Replenishment task",
        description = "Branch replenishment action.",
        urgency = "Medium",
        category = "Procurement",
        branchId = "branch-a",
        inventoryItemId = 7,
        inventoryItemGlobalId = "inventory-7",
        taskType = type
    )

    @Test
    fun staffDecisionRequiresVerificationButDoesNotEnterStockReconciliation() {
        val decision = task("RESTOCK_DECISION")
        assertTrue(decision.requiresVerification)
        assertFalse(decision.isInventoryWorkflowTask)
    }

    @Test
    fun restockActionRemainsAnOperationalProcurementTask() {
        val restock = task("RESTOCK")
        assertFalse(restock.requiresVerification)
        assertFalse(restock.isInventoryWorkflowTask)
    }
}
