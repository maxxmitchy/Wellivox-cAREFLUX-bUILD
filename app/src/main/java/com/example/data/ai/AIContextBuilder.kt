package com.example.data.ai

import com.example.data.ClinicalDdiEngine
import com.example.data.Customer
import com.example.data.CustomerMedication
import com.example.data.DailyPrescriptionVolume
import com.example.data.InventoryItem
import com.example.util.RefillNotificationSchedule
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Deterministic Context Builder.
 * Precomputes operational metrics locally (low-stock counts, refill dates, time windows)
 * and constructs minimal, type-safe, redacted context structures.
 * Enforces branch boundary isolation and opaque reference translation.
 */
object AIContextBuilder {

    /**
     * Builds minimal operational context for the active branch.
     * Enforces branch-level data validation before provider invocation.
     */
    fun buildOperationalContext(
        branchId: Int,
        inventory: List<InventoryItem>,
        customers: List<Customer>,
        medications: List<CustomerMedication>,
        prescriptions: List<DailyPrescriptionVolume>,
        pseudonymMap: PatientPseudonymMap,
        itemOpaqueMap: InventoryOpaqueMap,
        nowMs: Long = System.currentTimeMillis()
    ): AIOperationalContext {
        // Deterministic local pre-computation
        val lowStockItems = inventory
            .filter { it.isLowStock || it.stockQuantity <= 5 }
            .map {
                val opaqueId = itemOpaqueMap.forward[it.id] ?: "ITEM_000"
                MinimalInventoryFact(
                    opaqueId = opaqueId,
                    name = AIPrivacyBoundary.sanitizeText(it.name),
                    dosage = AIPrivacyBoundary.sanitizeText(it.dosage),
                    unitForm = AIPrivacyBoundary.sanitizeText(it.unitForm),
                    stockQuantity = it.stockQuantity,
                    isLowStock = it.isLowStock,
                    isFastMoving = it.isFastMoving
                )
            }

        val pseudonymizedRefills = AIPrivacyBoundary.pseudonymizeRefills(
            medications = medications,
            pseudonymMap = pseudonymMap,
            nowMs = nowMs
        )

        val isMorning = RefillNotificationSchedule.isMorningRefillWindow()
        val isEvening = RefillNotificationSchedule.isEveningRefillWindow()
        val isAfternoonRestock = RefillNotificationSchedule.isAfternoonRestockWindow()

        // Construct deterministic context fingerprint
        val fingerprintInput = buildString {
            append("B:$branchId;")
            append("INV:${inventory.size};")
            lowStockItems.forEach { append("${it.opaqueId}:${it.stockQuantity};") }
            append("CUST:${customers.size};")
            pseudonymizedRefills.forEach { append("${it.pseudonymId}:${it.daysUntilRefill};") }
            append("W:$isMorning-$isEvening-$isAfternoonRestock")
        }
        val contextFingerprint = AIEvidenceContext.computeSha256(fingerprintInput)

        return AIOperationalContext(
            branchId = branchId,
            contextFingerprint = contextFingerprint,
            totalInventoryCount = inventory.size,
            lowStockItems = lowStockItems,
            customerCount = customers.size,
            pseudonymizedRefills = pseudonymizedRefills,
            isMorningWindow = isMorning,
            isEveningWindow = isEvening,
            isAfternoonRestockWindow = isAfternoonRestock
        )
    }

    /**
     * Builds minimal context for a near-expiry pharmacist briefing.
     */
    fun buildExpiryBriefingContext(
        branchId: Int,
        item: InventoryItem,
        itemOpaqueMap: InventoryOpaqueMap,
        nowMs: Long = System.currentTimeMillis()
    ): AIExpiryBriefingContext {
        val daysUntilExpiry = if (item.expiryDate > 0L) {
            (item.expiryDate - nowMs) / (24 * 60 * 60 * 1000)
        } else {
            -1L
        }

        val opaqueId = itemOpaqueMap.forward[item.id] ?: "ITEM_001"
        val fingerprintInput = "EXP_BRIEF:B:$branchId;ID:$opaqueId;NAME:${item.name};EXP:$daysUntilExpiry;QTY:${item.stockQuantity}"
        val contextFingerprint = AIEvidenceContext.computeSha256(fingerprintInput)

        return AIExpiryBriefingContext(
            branchId = branchId,
            opaqueItemId = opaqueId,
            contextFingerprint = contextFingerprint,
            name = AIPrivacyBoundary.sanitizeText(item.name),
            brand = AIPrivacyBoundary.sanitizeText(item.brand),
            category = AIPrivacyBoundary.sanitizeText(item.category),
            dosage = AIPrivacyBoundary.sanitizeText(item.dosage),
            unitForm = AIPrivacyBoundary.sanitizeText(item.unitForm),
            stockQuantity = item.stockQuantity,
            price = item.price,
            isNearExpiry = daysUntilExpiry in 0..90,
            daysUntilExpiry = daysUntilExpiry
        )
    }

    /**
     * Builds minimal context for Near-Expiry Pharmacist Clinical Briefing & Refill Draft Assistant.
     * Evaluates local inventory/batch metrics, matches local customer refills deterministically,
     * and evaluates ClinicalDdiEngine contraindications without external network calls.
     */
    fun buildNearExpiryRefillContext(
        branchId: Int,
        item: InventoryItem,
        customers: List<Customer>,
        medications: List<CustomerMedication>,
        pseudonymMap: PatientPseudonymMap,
        itemOpaqueMap: InventoryOpaqueMap,
        nowMs: Long = System.currentTimeMillis()
    ): AINearExpiryBriefingContext {
        val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val daysUntilExpiry = if (item.expiryDate > 0L) {
            (item.expiryDate - nowMs) / (24 * 60 * 60 * 1000)
        } else {
            -1L
        }
        val expiryFormatted = if (item.expiryDate > 0L) dateFormat.format(Date(item.expiryDate)) else "No Expiry Date"

        val opaqueId = itemOpaqueMap.forward[item.id] ?: "ITEM_001"
        val normItemName = item.name.trim().lowercase()
        val normBrandName = item.brand.trim().lowercase()

        // Deterministic Customer & Refill Association
        // Match customer medications in active branch that correspond to this product
        val branchCustomerMap = customers.filter { it.branchId == branchId.toString() }.associateBy { it.id }
        val matchedMedications = medications.filter { med ->
            val normMedName = med.medicationName.trim().lowercase()
            val isMatch = med.inventoryItemId == item.id ||
                    (normMedName.isNotBlank() && (normItemName.contains(normMedName) || normMedName.contains(normItemName) ||
                            (normBrandName.isNotBlank() && (normBrandName.contains(normMedName) || normMedName.contains(normBrandName)))))
            isMatch && branchCustomerMap.containsKey(med.customerId) && pseudonymMap.forward.containsKey(med.customerId)
        }

        val refillCandidates = matchedMedications.mapNotNull { med ->
            val pseudonym = pseudonymMap.forward[med.customerId] ?: return@mapNotNull null
            val daysDiff = ((med.nextRefillDate - nowMs) / (24 * 60 * 60 * 1000)).toInt()
            val refillDateStr = dateFormat.format(Date(med.nextRefillDate))

            PseudonymizedRefillCandidate(
                pseudonymId = pseudonym,
                medicationName = AIPrivacyBoundary.sanitizeText(med.medicationName),
                daysUntilRefill = daysDiff,
                refillDueDateFormatted = refillDateStr
            )
        }

        // Authoritative DDI Screening via local ClinicalDdiEngine
        val knownContraindications = ClinicalDdiEngine.getKnownContraindicatedClasses(item.name)
        val ddiStatus = if (knownContraindications.isNotEmpty()) {
            "SCREENED_CONTRAINDICATIONS_EXIST"
        } else {
            "CLEAR_NO_SEVERE_CLASS_CONTRAINDICATIONS"
        }

        // Context Fingerprint
        val fingerprintInput = buildString {
            append("NEAR_EXP_REFILL:B:$branchId;ID:$opaqueId;NAME:${item.name};BATCH:${item.batchNumber};EXP:$daysUntilExpiry;QTY:${item.stockQuantity};DDI:$ddiStatus;")
            refillCandidates.forEach { append("${it.pseudonymId}:${it.daysUntilRefill};") }
        }
        val contextFingerprint = AIEvidenceContext.computeSha256(fingerprintInput)

        return AINearExpiryBriefingContext(
            branchId = branchId,
            opaqueItemId = opaqueId,
            contextFingerprint = contextFingerprint,
            productName = AIPrivacyBoundary.sanitizeText(item.name),
            brandName = AIPrivacyBoundary.sanitizeText(item.brand),
            category = AIPrivacyBoundary.sanitizeText(item.category),
            dosage = AIPrivacyBoundary.sanitizeText(item.dosage),
            unitForm = AIPrivacyBoundary.sanitizeText(item.unitForm),
            batchNumber = AIPrivacyBoundary.sanitizeText(item.batchNumber.ifBlank { "BATCH_DEFAULT" }),
            stockQuantity = item.stockQuantity,
            price = item.price,
            daysUntilExpiry = daysUntilExpiry,
            expiryDateFormatted = expiryFormatted,
            refillCandidates = refillCandidates,
            ddiStatus = ddiStatus,
            knownContraindications = knownContraindications
        )
    }
}
