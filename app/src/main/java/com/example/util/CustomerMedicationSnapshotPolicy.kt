package com.example.util

import com.example.data.Customer
import com.example.data.CustomerMedication

/**
 * Filters medications for snapshot-based notifications without mutating persisted data.
 *
 * A missing customer in a single branch snapshot is not sufficient evidence to delete
 * a medication record. Any durable deletion must go through an explicitly authorized
 * Room transaction and its sync outbox.
 */
object CustomerMedicationSnapshotPolicy {
    fun visibleForCurrentSnapshot(
        medications: List<CustomerMedication>,
        customers: List<Customer>
    ): List<CustomerMedication> {
        val validCustomerIds = customers
            .filter { it.name.isNotBlank() }
            .mapTo(mutableSetOf()) { it.id }
        return medications.filter { it.customerId in validCustomerIds }
    }
}
