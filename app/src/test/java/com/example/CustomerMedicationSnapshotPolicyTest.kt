package com.example

import com.example.data.Customer
import com.example.data.CustomerMedication
import com.example.util.CustomerMedicationSnapshotPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomerMedicationSnapshotPolicyTest {
    @Test
    fun missingCustomerInSnapshotIsExcludedFromInsightsWithoutMutatingMedicationRecords() {
        val presentCustomer = Customer(id = 10, name = "Ada", phoneNumber = "08000000000")
        val linkedMedication = CustomerMedication(
            id = 1,
            customerId = presentCustomer.id,
            inventoryItemId = 5,
            medicationName = "Medicine A",
            customDosage = "Once daily",
            cost = 100.0,
            cycleDays = 30,
            nextRefillDate = 1_800_000_000_000L
        )
        val missingCustomerMedication = CustomerMedication(
            id = 2,
            customerId = 99,
            inventoryItemId = 6,
            medicationName = "Medicine B",
            customDosage = "Twice daily",
            cost = 200.0,
            cycleDays = 30,
            nextRefillDate = 1_800_000_000_000L
        )
        val persistedSnapshot = listOf(linkedMedication, missingCustomerMedication)

        val visible = CustomerMedicationSnapshotPolicy.visibleForCurrentSnapshot(
            medications = persistedSnapshot,
            customers = listOf(presentCustomer)
        )

        assertEquals(listOf(linkedMedication), visible)
        assertEquals("Snapshot filtering must not remove the medication from persisted data", 2, persistedSnapshot.size)
        assertTrue(persistedSnapshot.contains(missingCustomerMedication))
    }

    @Test
    fun blankNameCustomerDoesNotMakeMedicationVisibleToNotifications() {
        val medication = CustomerMedication(
            id = 3,
            customerId = 20,
            inventoryItemId = 6,
            medicationName = "Medicine C",
            customDosage = "Daily",
            cost = 100.0,
            cycleDays = 30,
            nextRefillDate = 1_800_000_000_000L
        )

        assertTrue(
            CustomerMedicationSnapshotPolicy.visibleForCurrentSnapshot(
                medications = listOf(medication),
                customers = listOf(Customer(id = 20, name = " ", phoneNumber = "08000000000"))
            ).isEmpty()
        )
    }
}
