package com.example.data.triage

import com.example.application.triage.TriagePersistencePort
import com.example.application.triage.TriagePersistenceResult
import com.example.data.Customer
import com.example.data.CustomerAlert
import com.example.data.CustomerBranch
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
        recommendationSummary: String,
        followUpDays: Int
    ): TriagePersistenceResult {
        return try {
            val branchId = requireBranchId()
            val userUid = requireUserUid()
            require(encounter.branchId == branchId) {
                "Encounter branch does not match the active branch"
            }
            require(encounter.pharmacistUid == userUid) {
                "Encounter pharmacist does not match the authenticated pharmacist"
            }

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

            val existingIntervention = repository.getClinicalInterventionByClientTxId(clientTxId)
            if (existingIntervention == null) {
                val intervention = ClinicalIntervention(
                    clientTransactionId = clientTxId,
                    customerId = patientId,
                presentation = "Triage: $conditionName",
                testResults = checkedSymptoms,
                recommendation = "${recommendationSummary.ifBlank { "Disposition: ${encounter.disposition?.label ?: "Clinical Review"}. Standard care plan" }}. Follow-up in $followUpDays days.",
                branchId = branchId,
                    originatingUserUid = userUid
                )
                val interventionPayload = mapOf(
                    "id" to intervention.id,
                    "globalId" to intervention.globalId,
                    "clientTransactionId" to intervention.clientTransactionId,
                    "customerId" to intervention.customerId,
                    "presentation" to intervention.presentation,
                    "testResults" to intervention.testResults,
                    "recommendation" to intervention.recommendation,
                    "currentStatus" to intervention.currentStatus,
                    "followUpDay3Sent" to intervention.followUpDay3Sent,
                    "followUpDay7Sent" to intervention.followUpDay7Sent,
                    "followUpDay14Sent" to intervention.followUpDay14Sent,
                    "interventionType" to intervention.interventionType,
                    "actionTaken" to intervention.actionTaken,
                    "outcome" to intervention.outcome,
                    "dateAdded" to intervention.dateAdded,
                    "branchId" to branchId,
                    "originatingUserUid" to userUid,
                    "version" to intervention.version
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
            }

            // The completion workflow currently carries a clinical recommendation summary,
            // not a verified medication selection. Do not create a CustomerMedication record
            // from free-text clinical guidance; medication persistence belongs behind an
            // explicit medication-selection workflow with an inventory item and dosage.

            val followUpTime = System.currentTimeMillis() + (followUpDays * 24L * 60 * 60 * 1000)
            val sdf = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
            val existingAlert = repository.getCustomerAlertByClientTxId(clientTxId)
            if (existingAlert == null) {
                val followUpAlert = CustomerAlert(
                branchId = branchId,
                originatingUserUid = userUid,
                clientTransactionId = clientTxId,
                customerName = customer.name,
                phoneNumber = customer.phoneNumber,
                medicationName = "Clinical Triage Follow-up ($conditionName)",
                alertType = "Check-in",
                status = "Pending",
                scheduledTime = sdf.format(Date(followUpTime))
            )
            val alertPayload = mapOf(
                "globalId" to followUpAlert.globalId,
                "clientTransactionId" to clientTxId,
                "branchId" to branchId,
                "originatingUserUid" to userUid,
                "customerName" to followUpAlert.customerName,
                "phoneNumber" to followUpAlert.phoneNumber,
                "medicationName" to followUpAlert.medicationName,
                "alertType" to followUpAlert.alertType,
                "status" to followUpAlert.status,
                "scheduledTime" to followUpAlert.scheduledTime,
                "timestamp" to followUpAlert.timestamp,
                "version" to followUpAlert.version
            )
            val alertOutbox = SyncOutboxRecord(
                branchId = branchId,
                entityType = "CUSTOMER_ALERT",
                entityId = "0",
                operationType = "UPSERT",
                payloadJson = org.json.JSONObject(alertPayload).toString(),
                originatingUserUid = userUid,
                clientTransactionId = clientTxId
            )
                repository.insertCustomerAlertAndOutbox(followUpAlert, alertOutbox)
            }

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
