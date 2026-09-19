package com.example.data.triage

import com.example.application.triage.TriagePersistencePort
import com.example.application.triage.TriagePersistenceResult
import com.example.data.Customer
import com.example.data.CustomerAlert
import com.example.data.CustomerBranch
import com.example.data.CustomerMedication
import com.example.data.ClinicalIntervention
import com.example.data.PharmacyRepository
import com.example.data.sync.SyncOutboxRecord
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Repository-backed local-first persistence adapter for the triage application boundary.
 */
class TriagePersistenceAdapter(
    private val repository: PharmacyRepository,
    private val branchIdProvider: () -> String,
    private val userUidProvider: () -> String,
    private val triggerSync: () -> Unit
) : TriagePersistencePort {

    override suspend fun resolveCustomer(
        customerName: String,
        customerPhone: String,
        conditionName: String
    ): Customer {
        val branchId = requireBranchId()
        val userUid = requireUserUid()
        val finalPhone = customerPhone.trim()
        val normalizedPhone = finalPhone.replace(Regex("[^+\\d]"), "")

        val existingCustomer = repository.getCustomersForBranchDirect(branchId)
            .firstOrNull {
                it.phoneNumber.replace(Regex("[^+\\d]"), "")
                    .equals(normalizedPhone, ignoreCase = true)
            }

        if (existingCustomer != null && existingCustomer.id > 0) {
            ensureCustomerBranch(existingCustomer.id, branchId, userUid)
            return existingCustomer
        }

        val now = System.currentTimeMillis()
        val customer = Customer(
            name = customerName.trim(),
            phoneNumber = finalPhone,
            email = "",
            notes = "Triage Patient: $conditionName",
            age = 0,
            gender = "",
            state = "",
            lga = "",
            city = "",
            consentPrescriptionTracking = true,
            consentSmsRefills = true,
            consentCloudSync = true,
            consentChannel = "Verbal Consent",
            consentLastUpdated = now,
            branchId = branchId,
            originatingUserUid = userUid
        )
        val payload = mapOf(
            "name" to customer.name,
            "phoneNumber" to customer.phoneNumber,
            "email" to customer.email,
            "notes" to customer.notes,
            "age" to customer.age,
            "gender" to customer.gender,
            "state" to customer.state,
            "lga" to customer.lga,
            "city" to customer.city,
            "consentPrescriptionTracking" to customer.consentPrescriptionTracking,
            "consentSmsRefills" to customer.consentSmsRefills,
            "consentCloudSync" to customer.consentCloudSync,
            "consentChannel" to customer.consentChannel,
            "consentLastUpdated" to customer.consentLastUpdated,
            "branchId" to branchId,
            "originatingUserUid" to userUid
        )
        val outbox = SyncOutboxRecord(
            branchId = branchId,
            entityType = "CUSTOMER",
            entityId = "0",
            operationType = "UPSERT",
            payloadJson = org.json.JSONObject(payload).toString(),
            originatingUserUid = userUid
        )
        val insertedId = repository.insertCustomerAndOutbox(customer, outbox).toInt()
        val persistedCustomer = customer.copy(id = insertedId)
        ensureCustomerBranch(insertedId, branchId, userUid)
        return persistedCustomer
    }

    override suspend fun persist(
        encounter: com.example.data.triage.TriageEncounter,
        conditionName: String,
        checkedSymptoms: String,
        recommendedMed: String,
        followUpDays: Int
    ): TriagePersistenceResult {
        return try {
            val branchId = requireBranchId()
            val userUid = requireUserUid()
            val patientId = encounter.patientId
                ?: throw IllegalArgumentException("Valid patient ID is required")
            if (patientId <= 0) throw IllegalArgumentException("Valid patient ID is required")

            val customer = repository.getCustomerById(patientId)
                ?: throw IllegalStateException("Patient ID $patientId does not exist in local database")
            ensureCustomerBranch(patientId, branchId, userUid)

            require(encounter.isValid()) {
                "Encounter validation failed: ${encounter.validationErrors().joinToString(", ")}"
            }

            val clientTxId = encounter.clientTransactionId.ifBlank {
                "triage_tx_${encounter.encounterId}_${System.currentTimeMillis()}"
            }
            val encounterPayload = mapOf(
                "encounterId" to encounter.encounterId,
                "patientId" to encounter.patientId,
                "branchId" to branchId,
                "pharmacistUid" to userUid,
                "protocolId" to encounter.protocolId,
                "protocolVersion" to encounter.protocolVersion,
                "protocolLastModifiedTimestamp" to encounter.protocolLastModifiedTimestamp,
                "startedAt" to encounter.startedAt,
                "completedAt" to (encounter.completedAt ?: System.currentTimeMillis()),
                "disposition" to encounter.disposition?.name,
                "redFlagTriggered" to encounter.redFlagTriggered,
                "findingsJson" to encounter.findingsJson,
                "pharmacistNotes" to encounter.pharmacistNotes,
                "clientTransactionId" to clientTxId,
                "dateAdded" to (if (encounter.dateAdded > 0) encounter.dateAdded else System.currentTimeMillis()),
                "syncStatus" to "LOCAL_QUEUED"
            )
            val encounterOutbox = SyncOutboxRecord(
                branchId = branchId,
                entityType = "TRIAGE_ENCOUNTER",
                entityId = encounter.encounterId,
                operationType = "UPSERT",
                payloadJson = org.json.JSONObject(encounterPayload).toString(),
                originatingUserUid = userUid,
                clientTransactionId = clientTxId
            )
            repository.executeTriageEncounterTransaction(
                encounter = encounter.copy(
                    branchId = branchId,
                    pharmacistUid = userUid,
                    clientTransactionId = clientTxId,
                    syncStatus = "LOCAL_QUEUED"
                ),
                branchId = branchId,
                userUid = userUid,
                clientTransactionId = clientTxId,
                outboxRecord = encounterOutbox
            )

            val intervention = ClinicalIntervention(
                customerId = patientId,
                presentation = "Triage: $conditionName",
                testResults = checkedSymptoms,
                recommendation = "Disposition: ${encounter.disposition?.label ?: "Clinical Review"}. Recommended Care: ${recommendedMed.ifBlank { "Standard care plan" }}. Follow-up in $followUpDays days.",
                branchId = branchId,
                originatingUserUid = userUid
            )
            val interventionPayload = mapOf(
                "customerId" to intervention.customerId,
                "presentation" to intervention.presentation,
                "testResults" to intervention.testResults,
                "recommendation" to intervention.recommendation,
                "currentStatus" to intervention.currentStatus,
                "branchId" to branchId,
                "originatingUserUid" to userUid
            )
            val interventionOutbox = SyncOutboxRecord(
                branchId = branchId,
                entityType = "INTERVENTION",
                entityId = "0",
                operationType = "UPSERT",
                payloadJson = org.json.JSONObject(interventionPayload).toString(),
                originatingUserUid = userUid
            )
            repository.insertClinicalInterventionAndOutbox(intervention, interventionOutbox)

            if (recommendedMed.isNotBlank()) {
                val nextRefill = System.currentTimeMillis() + (followUpDays * 24L * 60 * 60 * 1000)
                val medication = CustomerMedication(
                    customerId = patientId,
                    inventoryItemId = 0,
                    medicationName = recommendedMed,
                    customDosage = "As directed by pharmacist",
                    cost = 0.0,
                    cycleDays = followUpDays,
                    nextRefillDate = nextRefill,
                    branchId = branchId,
                    originatingUserUid = userUid
                )
                val medicationPayload = mapOf(
                    "customerId" to medication.customerId,
                    "inventoryItemId" to medication.inventoryItemId,
                    "medicationName" to medication.medicationName,
                    "customDosage" to medication.customDosage,
                    "cost" to medication.cost,
                    "cycleDays" to medication.cycleDays,
                    "nextRefillDate" to medication.nextRefillDate,
                    "branchId" to branchId,
                    "originatingUserUid" to userUid
                )
                val medicationOutbox = SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "CUSTOMER_MEDICATION",
                    entityId = "0",
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(medicationPayload).toString(),
                    originatingUserUid = userUid
                )
                repository.insertCustomerMedicationAndOutbox(medication, medicationOutbox)
            }

            val followUpTime = System.currentTimeMillis() + (followUpDays * 24L * 60 * 60 * 1000)
            val sdf = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
            repository.insertCustomerAlert(
                CustomerAlert(
                    customerName = customer.name,
                    phoneNumber = customer.phoneNumber,
                    medicationName = "Clinical Triage Follow-up ($conditionName)",
                    alertType = "Check-in",
                    status = "Pending",
                    scheduledTime = sdf.format(Date(followUpTime))
                )
            )

            triggerSync()
            TriagePersistenceResult(
                success = true,
                message = "Triage encounter and clinical assessment saved locally and queued for branch synchronization."
            )
        } catch (e: Exception) {
            e.printStackTrace()
            TriagePersistenceResult(false, "Failed to persist encounter: ${e.localizedMessage}")
        }
    }

    private suspend fun ensureCustomerBranch(customerId: Int, branchId: String, userUid: String) {
        if (repository.getCustomerBranchDirect(customerId, branchId) == null) {
            repository.insertCustomerBranch(
                CustomerBranch(
                    customerId = customerId,
                    branchId = branchId,
                    originatingUserUid = userUid
                )
            )
        }
    }

    private fun requireBranchId(): String =
        branchIdProvider().trim().also { require(it.isNotBlank()) { "Active branch is required" } }

    private fun requireUserUid(): String =
        userUidProvider().trim().also { require(it.isNotBlank()) { "Authenticated pharmacist is required" } }
}
