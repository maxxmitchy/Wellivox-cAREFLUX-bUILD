package com.example.work

import android.util.Log
import com.example.data.*
import kotlinx.coroutines.flow.firstOrNull
import java.util.UUID

internal object CloudSyncIngestion {

    suspend fun ingestRemoteData(
        dao: PharmacyDao,
        repository: PharmacyRepository,
        branchId: String,
        syncTime: Long
    ) {
        ingestCustomerAndMedications(dao, repository, branchId, syncTime)
        ingestInterventionsAndAudit(dao, repository, branchId, syncTime)
        ingestInventoryAndProcurement(dao, repository, branchId, syncTime)
        ingestSalesAndPayments(dao, repository, branchId, syncTime)
        ingestRescueAndReceipts(dao, repository, branchId, syncTime)
    }

    private suspend fun ingestCustomerAndMedications(
        dao: PharmacyDao,
        repository: PharmacyRepository,
        branchId: String,
        syncTime: Long
    ) {
        // 1. Bi-directional Customer Sync
        try {
            val remoteCustDocs = repository.getRemoteDocumentsWhereEquals("branch_customers", "branchId", branchId).getOrDefault(emptyList())
            for (doc in remoteCustDocs) {
                val docBranchId = doc["branchId"] as? String
                if (docBranchId.isNullOrBlank() || docBranchId != branchId) continue
                val id = (doc["id"] as? Number)?.toInt()
                    ?: (doc["id"] as? String)?.toIntOrNull()
                    ?: continue
                val name = doc["name"] as? String ?: ""
                val phoneNumber = doc["phoneNumber"] as? String ?: ""
                val email = doc["email"] as? String ?: ""
                val notes = doc["notes"] as? String ?: ""
                val loyaltyPoints = (doc["loyaltyPoints"] as? Number)?.toInt() ?: 0
                val refillStreak = (doc["refillStreak"] as? Number)?.toInt() ?: 0
                val dateAdded = (doc["dateAdded"] as? Number)?.toLong() ?: syncTime
                val age = (doc["age"] as? Number)?.toInt() ?: 0
                val gender = doc["gender"] as? String ?: ""
                val state = doc["state"] as? String ?: ""
                val lga = doc["lga"] as? String ?: ""
                val city = doc["city"] as? String ?: ""
                val consentPrescriptionTracking = doc["consentPrescriptionTracking"] as? Boolean ?: true
                val consentSmsRefills = doc["consentSmsRefills"] as? Boolean ?: false
                val consentCloudSync = doc["consentCloudSync"] as? Boolean ?: false
                val consentLastUpdated = (doc["consentLastUpdated"] as? Number)?.toLong() ?: dateAdded
                val consentChannel = doc["consentChannel"] as? String ?: "Verbal Consent"

                val localCust = dao.getCustomerById(id)
                if (localCust == null || consentLastUpdated >= localCust.consentLastUpdated) {
                    val newLocalCust = Customer(
                        id = id,
                        name = name,
                        phoneNumber = phoneNumber,
                        email = email,
                        notes = notes,
                        loyaltyPoints = loyaltyPoints,
                        refillStreak = refillStreak,
                        dateAdded = dateAdded,
                        age = age,
                        gender = gender,
                        state = state,
                        lga = lga,
                        city = city,
                        consentPrescriptionTracking = consentPrescriptionTracking,
                        consentSmsRefills = consentSmsRefills,
                        consentCloudSync = consentCloudSync,
                        consentLastUpdated = consentLastUpdated,
                        consentChannel = consentChannel,
                        branchId = docBranchId,
                        originatingUserUid = doc["originatingUserUid"] as? String ?: ""
                    )
                    dao.insertCustomer(newLocalCust)
                }
            }
        } catch (e: Exception) {
            Log.e("CloudSyncIngestion", "Customer ingestion error", e)
        }

        // 2. Customer Medications
        try {
            val remoteMedDocs = repository.getRemoteDocumentsWhereEquals("branch_customer_medications", "branchId", branchId).getOrDefault(emptyList())
            for (doc in remoteMedDocs) {
                val docBranchId = doc["branchId"] as? String
                if (docBranchId.isNullOrBlank() || docBranchId != branchId) continue
                val id = (doc["id"] as? Number)?.toInt() ?: continue
                val customerId = (doc["customerId"] as? Number)?.toInt() ?: continue
                val inventoryItemId = (doc["inventoryItemId"] as? Number)?.toInt() ?: 0
                val medicationName = doc["medicationName"] as? String ?: ""
                val customDosage = doc["customDosage"] as? String ?: ""
                val cost = (doc["cost"] as? Number)?.toDouble() ?: 0.0
                val cycleDays = (doc["cycleDays"] as? Number)?.toInt() ?: 30
                val nextRefillDate = (doc["nextRefillDate"] as? Number)?.toLong() ?: 0L

                val localMeds = dao.getAllCustomerMedications().firstOrNull() ?: emptyList()
                if (localMeds.none { it.id == id }) {
                    val newLocalMed = CustomerMedication(
                        id = id,
                        customerId = customerId,
                        inventoryItemId = inventoryItemId,
                        medicationName = medicationName,
                        customDosage = customDosage,
                        cost = cost,
                        cycleDays = cycleDays,
                        nextRefillDate = if (nextRefillDate > 0L) nextRefillDate else syncTime,
                        branchId = docBranchId,
                        originatingUserUid = doc["originatingUserUid"] as? String ?: ""
                    )
                    dao.insertCustomerMedication(newLocalMed)
                }
            }
        } catch (e: Exception) {
            Log.e("CloudSyncIngestion", "Customer medication ingestion error", e)
        }
    }

    private suspend fun ingestInterventionsAndAudit(
        dao: PharmacyDao,
        repository: PharmacyRepository,
        branchId: String,
        syncTime: Long
    ) {
        // 3. Clinical Interventions
        try {
            val remoteIntDocs = repository.getRemoteDocumentsWhereEquals("branch_interventions", "branchId", branchId).getOrDefault(emptyList())
            for (doc in remoteIntDocs) {
                val docBranchId = doc["branchId"] as? String
                if (docBranchId.isNullOrBlank() || docBranchId != branchId) continue
                val globalId = doc["globalId"] as? String ?: UUID.randomUUID().toString()
                val customerId = (doc["customerId"] as? Number)?.toInt() ?: continue
                val presentation = doc["presentation"] as? String ?: ""
                val testResults = doc["testResults"] as? String ?: ""
                val recommendation = doc["recommendation"] as? String ?: ""
                val currentStatus = doc["currentStatus"] as? String ?: "Pending"
                val followUpDay3Sent = doc["followUpDay3Sent"] as? Boolean ?: false
                val followUpDay7Sent = doc["followUpDay7Sent"] as? Boolean ?: false
                val followUpDay14Sent = doc["followUpDay14Sent"] as? Boolean ?: false
                val dateAdded = (doc["dateAdded"] as? Number)?.toLong() ?: syncTime

                val localInt = dao.getClinicalInterventionByGlobalId(globalId)
                if (localInt == null || dateAdded >= localInt.dateAdded) {
                    val newLocalInt = ClinicalIntervention(
                        id = localInt?.id ?: 0,
                        globalId = globalId,
                        clientTransactionId = doc["clientTransactionId"] as? String ?: "",
                        customerId = customerId,
                        presentation = presentation,
                        testResults = testResults,
                        recommendation = recommendation,
                        currentStatus = currentStatus,
                        followUpDay3Sent = followUpDay3Sent,
                        followUpDay7Sent = followUpDay7Sent,
                        followUpDay14Sent = followUpDay14Sent,
                        dateAdded = dateAdded,
                        branchId = docBranchId,
                        originatingUserUid = doc["originatingUserUid"] as? String ?: ""
                    )
                    if (localInt == null) {
                        dao.insertClinicalIntervention(newLocalInt)
                    } else {
                        dao.updateClinicalIntervention(newLocalInt)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("CloudSyncIngestion", "Interventions ingestion error", e)
        }

        // 4. Admin Audit Logs
        try {
            val remoteAuditDocs = repository.getRemoteDocumentsWhereEquals("branch_audit_trail", "branchId", branchId).getOrDefault(emptyList())
            for (doc in remoteAuditDocs) {
                val adminName = doc["adminName"] as? String ?: ""
                val actionPerformed = doc["actionPerformed"] as? String ?: continue
                val timestamp = (doc["timestamp"] as? Number)?.toLong() ?: syncTime
                val affectedNodeId = doc["affectedNodeId"] as? String ?: ""
                val affectedNodeModel = doc["affectedNodeModel"] as? String ?: ""
                val reason = doc["reason"] as? String ?: ""

                val newAudit = AdminAuditLog(
                    adminName = adminName,
                    actionPerformed = actionPerformed,
                    timestamp = timestamp,
                    affectedNodeId = affectedNodeId,
                    affectedNodeModel = affectedNodeModel,
                    reason = reason
                )
                dao.insertAdminAuditLog(newAudit)
            }
        } catch (e: Exception) {
            Log.e("CloudSyncIngestion", "Audit log ingestion error", e)
        }
    }

    private suspend fun ingestInventoryAndProcurement(
        dao: PharmacyDao,
        repository: PharmacyRepository,
        branchId: String,
        syncTime: Long
    ) {
        // 5. Suppliers
        try {
            val remoteSuppliers = repository.getRemoteDocumentsWhereEquals("suppliers", "branchId", branchId).getOrDefault(emptyList())
            for (doc in remoteSuppliers) {
                val docBranchId = doc["branchId"] as? String
                if (docBranchId.isNullOrBlank() || docBranchId != branchId) continue
                val globalId = doc["globalId"] as? String ?: continue
                val name = doc["name"] as? String ?: continue
                val contactPerson = doc["contactPerson"] as? String ?: ""
                val phone = doc["phone"] as? String ?: ""
                val email = doc["email"] as? String ?: ""
                val address = doc["address"] as? String ?: ""
                val paymentTerms = doc["paymentTerms"] as? String ?: "Net 30"
                val leadTimeDays = (doc["leadTimeDays"] as? Number)?.toInt() ?: 3

                val existing = dao.getSupplierByGlobalId(globalId)
                if (existing == null) {
                    val newSup = Supplier(
                        id = 0,
                        globalId = globalId,
                        branchId = docBranchId,
                        name = name,
                        contactPerson = contactPerson,
                        email = email,
                        phone = phone,
                        address = address,
                        paymentTerms = paymentTerms,
                        leadTimeDays = leadTimeDays,
                        originatingUserUid = doc["originatingUserUid"] as? String ?: ""
                    )
                    dao.insertSupplier(newSup)
                }
            }
        } catch (e: Exception) {
            Log.e("CloudSyncIngestion", "Suppliers ingestion error", e)
        }
    }

    private suspend fun ingestSalesAndPayments(
        dao: PharmacyDao,
        repository: PharmacyRepository,
        branchId: String,
        syncTime: Long
    ) {
        // 6. Medication Sales
        try {
            val remoteSaleDocs = repository.getRemoteDocumentsWhereEquals("medication_sales", "branchId", branchId).getOrDefault(emptyList())
            for (doc in remoteSaleDocs) {
                val docBranchId = doc["branchId"] as? String
                if (docBranchId.isNullOrBlank() || docBranchId != branchId) continue
                val clientTxId = doc["clientTransactionId"] as? String ?: continue
                val productName = doc["productName"] as? String ?: ""
                val brand = doc["brand"] as? String ?: ""
                val genericName = doc["genericName"] as? String ?: ""
                val category = doc["category"] as? String ?: ""
                val quantitySold = (doc["quantitySold"] as? Number)?.toInt() ?: 0
                val dateSold = (doc["dateSold"] as? Number)?.toLong() ?: syncTime
                val pharmacyNode = doc["pharmacyNode"] as? String ?: ""
                val salePrice = (doc["salePrice"] as? Number)?.toDouble() ?: 0.0
                val batchNumber = doc["batchNumber"] as? String ?: ""

                val localSale = dao.getMedicationSaleByClientTransactionId(clientTxId)
                if (localSale == null) {
                    val newSale = MedicationSale(
                        productName = productName,
                        brand = brand,
                        genericName = genericName,
                        category = category,
                        quantitySold = quantitySold,
                        dateSold = dateSold,
                        pharmacyNode = pharmacyNode,
                        salePrice = salePrice,
                        batchNumber = batchNumber,
                        clientTransactionId = clientTxId,
                        branchId = docBranchId,
                        originatingUserUid = doc["originatingUserUid"] as? String ?: ""
                    )
                    dao.insertMedicationSale(newSale)
                }
            }
        } catch (e: Exception) {
            Log.e("CloudSyncIngestion", "Medication sales ingestion error", e)
        }
    }

    private suspend fun ingestRescueAndReceipts(
        dao: PharmacyDao,
        repository: PharmacyRepository,
        branchId: String,
        syncTime: Long
    ) {
        // 7. Purchase Receipts
        try {
            val remoteReceiptDocs = repository.getRemoteDocumentsWhereEquals("branch_purchase_receipts", "branchId", branchId).getOrDefault(emptyList())
            for (doc in remoteReceiptDocs) {
                val docBranchId = doc["branchId"] as? String
                if (docBranchId.isNullOrBlank() || docBranchId != branchId) continue
                val receiptGlobalId = doc["receiptGlobalId"] as? String ?: continue
                val clientTxId = doc["clientTransactionId"] as? String ?: continue
                val originatingUserUid = doc["originatingUserUid"] as? String ?: continue
                val batchNumber = doc["batchNumber"] as? String ?: continue
                val expiryDate = (doc["expiryDate"] as? Number)?.toLong() ?: continue
                val qtyReceived = (doc["quantityReceived"] as? Number)?.toInt() ?: 0
                val unitCost = (doc["unitCost"] as? Number)?.toDouble() ?: 0.0
                if (batchNumber.isBlank() || expiryDate <= 0L || qtyReceived <= 0 || unitCost <= 0.0) continue

                val existing = dao.getPurchaseReceiptByGlobalId(receiptGlobalId)
                if (existing == null) {
                    val newReceipt = PurchaseReceiptRecord(
                        id = 0,
                        receiptGlobalId = receiptGlobalId,
                        clientTransactionId = clientTxId,
                        poId = (doc["poId"] as? Number)?.toLong() ?: 0L,
                        poLineId = (doc["poLineId"] as? Number)?.toLong() ?: 0L,
                        branchId = docBranchId,
                        inventoryItemId = (doc["inventoryItemId"] as? Number)?.toLong() ?: 0L,
                        inventoryBatchId = (doc["inventoryBatchId"] as? Number)?.toLong() ?: 0L,
                        inventoryBatchGlobalId = doc["inventoryBatchGlobalId"] as? String ?: "",
                        batchNumber = batchNumber,
                        expiryDate = expiryDate,
                        quantityReceived = qtyReceived,
                        unitCost = unitCost,
                        totalCost = (doc["totalCost"] as? Number)?.toDouble() ?: (qtyReceived * unitCost),
                        supplierInvoiceNumber = doc["supplierInvoiceNumber"] as? String ?: "",
                        receivedAt = (doc["receivedAt"] as? Number)?.toLong() ?: syncTime,
                        originatingUserUid = originatingUserUid,
                        version = (doc["version"] as? Number)?.toLong() ?: 1L
                    )
                    dao.insertPurchaseReceiptRecord(newReceipt)
                }
            }
        } catch (e: Exception) {
            Log.e("CloudSyncIngestion", "Purchase receipts ingestion error", e)
        }
    }
}
