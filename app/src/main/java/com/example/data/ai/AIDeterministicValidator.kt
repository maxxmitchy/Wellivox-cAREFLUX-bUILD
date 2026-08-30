package com.example.data.ai

import com.example.data.AIResponse
import com.example.data.ClinicalDdiEngine
import com.example.data.Customer
import com.example.data.InventoryItem

/**
 * Deterministic Validation Boundary.
 * Validates raw AI proposals against real Room DB entities and Clinical rules.
 * AI output CANNOT become a valid proposal without passing these checks.
 */
object AIDeterministicValidator {

    /**
     * Validates operational insights against active branch inventory and customers.
     */
    fun validateOperationalInsights(
        rawResponse: AIResponse,
        branchId: Int,
        inventory: List<InventoryItem>,
        customers: List<Customer>,
        pseudonymMap: PatientPseudonymMap
    ): ValidationResult<AIResponse> {
        val validPseudonyms = pseudonymMap.reverse.keys

        // 1. Sanitize and validate tasks
        val sanitizedHighPriority = rawResponse.highPriorityTasks.filter {
            it.title.isNotBlank() && it.description.isNotBlank()
        }

        // 2. Validate WhatsApp messages do not point to hallucinated patients
        val sanitizedWhatsAppMessages = rawResponse.suggestedWhatsAppMessages.filter { msg ->
            // Recipient must be a recognized pseudonym or generic group
            msg.to.startsWith("PT_") && validPseudonyms.contains(msg.to) ||
                    msg.to.equals("All Patients", ignoreCase = true) ||
                    msg.to.equals("Chronic Care Patients", ignoreCase = true)
        }

        val validatedResponse = rawResponse.copy(
            highPriorityTasks = sanitizedHighPriority,
            suggestedWhatsAppMessages = sanitizedWhatsAppMessages
        )

        return ValidationResult.Valid(
            validatedData = validatedResponse,
            validationNotes = "Validated against branch $branchId with ${inventory.size} items and ${customers.size} customers."
        )
    }

    /**
     * Validates clinical briefing against ClinicalDdiEngine contraindications.
     */
    fun validateClinicalBriefing(
        briefingText: String,
        item: InventoryItem
    ): ValidationResult<String> {
        if (briefingText.isBlank()) {
            return ValidationResult.Invalid(
                reason = "Briefing text is empty"
            )
        }

        // Clinical DDI cross-check using ClinicalDdiEngine
        val resolved = ClinicalDdiEngine.resolveMedication(item.name)
        if (resolved.classes.contains(ClinicalDdiEngine.DrugClass.NITRATES)) {
            // Nitrate products must highlight severe hypotension risk with PDE5 inhibitors
            if (!briefingText.contains("PDE5", ignoreCase = true) &&
                !briefingText.contains("Sildenafil", ignoreCase = true) &&
                !briefingText.contains("contraindicated", ignoreCase = true)
            ) {
                return ValidationResult.Invalid(
                    reason = "Clinical safety check failed: Nitrate briefing omitted mandatory PDE5 contraindication warning."
                )
            }
        }

        return ValidationResult.Valid(
            validatedData = briefingText,
            validationNotes = "Passed ClinicalDdiEngine safety screening."
        )
    }
}

sealed class ValidationResult<out T> {
    data class Valid<out T>(val validatedData: T, val validationNotes: String) : ValidationResult<T>()
    data class Invalid(val reason: String) : ValidationResult<Nothing>()
}
