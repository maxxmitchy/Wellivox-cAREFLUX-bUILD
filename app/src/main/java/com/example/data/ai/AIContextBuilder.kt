package com.example.data.ai

import com.example.data.Customer
import com.example.data.CustomerMedication
import com.example.data.DailyPrescriptionVolume
import com.example.data.InventoryItem
import com.example.util.RefillNotificationSchedule

/**
 * Deterministic Context Builder.
 * Precomputes operational metrics locally (low-stock counts, refill dates, time windows)
 * and constructs minimal, type-safe, redacted context structures.
 */
object AIContextBuilder {

    /**
     * Builds minimal operational context for the active branch.
     */
    fun buildOperationalContext(
        branchId: Int,
        inventory: List<InventoryItem>,
        customers: List<Customer>,
        medications: List<CustomerMedication>,
        prescriptions: List<DailyPrescriptionVolume>,
        pseudonymMap: PatientPseudonymMap,
        nowMs: Long = System.currentTimeMillis()
    ): AIOperationalContext {
        // Perform deterministic calculations locally
        val lowStockItems = inventory
            .filter { it.isLowStock || it.stockQuantity <= 5 }
            .map {
                MinimalInventoryFact(
                    id = it.id,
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

        return AIOperationalContext(
            branchId = branchId,
            totalInventoryCount = inventory.size,
            lowStockItems = lowStockItems,
            customerCount = customers.size,
            pseudonymizedRefills = pseudonymizedRefills,
            isMorningWindow = RefillNotificationSchedule.isMorningRefillWindow(),
            isEveningWindow = RefillNotificationSchedule.isEveningRefillWindow(),
            isAfternoonRestockWindow = RefillNotificationSchedule.isAfternoonRestockWindow()
        )
    }

    /**
     * Builds minimal context for a near-expiry pharmacist briefing.
     */
    fun buildExpiryBriefingContext(
        branchId: Int,
        item: InventoryItem,
        nowMs: Long = System.currentTimeMillis()
    ): AIExpiryBriefingContext {
        val daysUntilExpiry = if (item.expiryDate > 0L) {
            (item.expiryDate - nowMs) / (24 * 60 * 60 * 1000)
        } else {
            -1L
        }

        return AIExpiryBriefingContext(
            branchId = branchId,
            itemId = item.id,
            itemGlobalId = item.globalId,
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
}
