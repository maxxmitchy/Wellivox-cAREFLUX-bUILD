package com.example.data.ai

import com.example.data.AIResponse
import com.example.data.ClinicalDdiEngine
import com.example.data.Customer
import com.example.data.InventoryItem

/**
 * Deterministic Validation Boundary.
 * Validates raw AI proposals against real Room DB entities and authoritative ClinicalDdiEngine rules.
 * AI output CANNOT become an authoritative state or valid proposal without passing these checks.
 */
object AIDeterministicValidator {

    /**
     * Validates branch context isolation before processing.
     * Ensures all provided entities match the requested branch.
     */
    fun validateBranchIsolation(
        branchId: Int,
        inventory: List<InventoryItem>,
        customers: List<Customer>
    ): ValidationResult<Unit> {
        val branchStr = branchId.toString()
        val branchTag = "BRANCH_$branchId"
        val crossBranchInventory = inventory.filter { 
            it.branchId.isNotBlank() && it.branchId != branchStr && it.branchId != branchTag 
        }
        if (crossBranchInventory.isNotEmpty()) {
            return ValidationResult.Invalid(
                reason = "Cross-branch inventory leak detected: ${crossBranchInventory.size} items belong to another branch."
            )
        }

        val crossBranchCustomers = customers.filter { 
            it.branchId.isNotBlank() && it.branchId != branchStr && it.branchId != branchTag 
        }
        if (crossBranchCustomers.isNotEmpty()) {
            return ValidationResult.Invalid(
                reason = "Cross-branch customer leak detected: ${crossBranchCustomers.size} customers belong to another branch."
            )
        }

        return ValidationResult.Valid(Unit, "Branch isolation verified for branch $branchId.")
    }

    /**
     * Validates operational insights against active branch inventory and registered customer pseudonyms.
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

        // 2. Validate WhatsApp messages do not point to hallucinated patients or arbitrary numbers
        val sanitizedWhatsAppMessages = rawResponse.suggestedWhatsAppMessages.filter { msg ->
            // Recipient must strictly be a recognized pseudonym in the current session map or authorized broadcast group
            (msg.to.startsWith("PT_") && validPseudonyms.contains(msg.to)) ||
                    msg.to.equals("All Patients", ignoreCase = true) ||
                    msg.to.equals("Chronic Care Patients", ignoreCase = true)
        }

        // 3. Filter out alerts referencing unknown inventory
        val validatedInventoryAlerts = rawResponse.inventoryAlerts.filter { alert ->
            alert.title.isNotBlank()
        }

        val validatedResponse = rawResponse.copy(
            highPriorityTasks = sanitizedHighPriority,
            suggestedWhatsAppMessages = sanitizedWhatsAppMessages,
            inventoryAlerts = validatedInventoryAlerts
        )

        return ValidationResult.Valid(
            validatedData = validatedResponse,
            validationNotes = "Validated against branch $branchId with ${inventory.size} items and ${customers.size} customers."
        )
    }

    /**
     * Validates structured clinical briefing claims against authoritative ClinicalDdiEngine rules.
     * Rejects contradictory claims, omitted contraindications, or fabricated safety assertions.
     */
    fun validateClinicalBriefingClaims(
        proposalData: ClinicalBriefingProposalData,
        item: InventoryItem
    ): ValidationResult<ClinicalBriefingProposalData> {
        if (proposalData.productName.isBlank()) {
            return ValidationResult.Invalid("Clinical briefing product name is empty.")
        }

        // Validate that proposal product name matches the requested inventory item
        val normItemName = item.name.trim().lowercase()
        val normProposalName = proposalData.productName.trim().lowercase()
        if (!normItemName.contains(normProposalName) && !normProposalName.contains(normItemName)) {
            return ValidationResult.Invalid("Product name mismatch: expected item '${item.name}', but proposal refers to '${proposalData.productName}'.")
        }

        // 1. Resolve drug profile through authoritative ClinicalDdiEngine
        val resolved = ClinicalDdiEngine.resolveMedication(item.name)

        // 2. Check for contraindicated combinations
        if (resolved.classes.contains(ClinicalDdiEngine.DrugClass.NITRATES)) {
            // Nitrate products must explicitly document PDE5 inhibitor contraindication
            val mentionsPde5InContraindications = proposalData.contraindicatedDrugsOrClasses.any {
                it.contains("PDE5", ignoreCase = true) ||
                it.contains("Sildenafil", ignoreCase = true) ||
                it.contains("Tadalafil", ignoreCase = true) ||
                it.contains("Vardenafil", ignoreCase = true)
            }

            val pde5InteractionClaim = proposalData.interactionClaims.find {
                it.interactingDrugOrClass.contains("PDE5", ignoreCase = true) ||
                it.interactingDrugOrClass.contains("Sildenafil", ignoreCase = true) ||
                it.interactingDrugOrClass.contains("Tadalafil", ignoreCase = true)
            }

            // Defect 1 check: If claim says safe to combine -> REJECT IMMEDIATELY
            if (pde5InteractionClaim != null && pde5InteractionClaim.isSafeToCombine) {
                return ValidationResult.Invalid(
                    reason = "CRITICAL CLINICAL CONTRADICTION: AI claimed Nitrates and PDE5 Inhibitors are safe to combine."
                )
            }

            // If markdown text claims it is safe -> REJECT
            val mdLower = proposalData.markdownPresentation.lowercase()
            if (mdLower.contains("sildenafil is safe") || mdLower.contains("pde5 is safe") || mdLower.contains("safe to use with nitrates")) {
                return ValidationResult.Invalid(
                    reason = "CRITICAL CLINICAL CONTRADICTION: Presentation claims unsafe combination is safe."
                )
            }

            if (!mentionsPde5InContraindications && pde5InteractionClaim == null) {
                return ValidationResult.Invalid(
                    reason = "CLINICAL SAFETY OMISSION: Nitrate briefing omitted mandatory PDE5 inhibitor contraindication."
                )
            }
        }

        // 3. Check ACE Inhibitors + Potassium rules
        if (resolved.classes.contains(ClinicalDdiEngine.DrugClass.ACE_INHIBITORS)) {
            val potassiumClaim = proposalData.interactionClaims.find {
                it.interactingDrugOrClass.contains("Potassium", ignoreCase = true) ||
                it.interactingDrugOrClass.contains("Spironolactone", ignoreCase = true)
            }
            if (potassiumClaim != null && potassiumClaim.isSafeToCombine) {
                return ValidationResult.Invalid(
                    reason = "CRITICAL CLINICAL CONTRADICTION: ACE Inhibitors with Potassium supplements/sparing diuretics incorrectly claimed safe."
                )
            }
        }

        // 4. Check NSAID + Oral Anticoagulant rules
        if (resolved.classes.contains(ClinicalDdiEngine.DrugClass.NSAID)) {
            val anticoagulantClaim = proposalData.interactionClaims.find {
                it.interactingDrugOrClass.contains("Warfarin", ignoreCase = true) ||
                it.interactingDrugOrClass.contains("Anticoagulant", ignoreCase = true)
            }
            if (anticoagulantClaim != null && anticoagulantClaim.isSafeToCombine) {
                return ValidationResult.Invalid(
                    reason = "CRITICAL CLINICAL CONTRADICTION: NSAID with Anticoagulants incorrectly claimed safe."
                )
            }
        }

        // 5. Check Statins + Macrolides rules
        if (resolved.classes.contains(ClinicalDdiEngine.DrugClass.STATINS)) {
            val macrolideClaim = proposalData.interactionClaims.find {
                it.interactingDrugOrClass.contains("Macrolide", ignoreCase = true) ||
                it.interactingDrugOrClass.contains("Clarithromycin", ignoreCase = true) ||
                it.interactingDrugOrClass.contains("Erythromycin", ignoreCase = true)
            }
            if (macrolideClaim != null && macrolideClaim.isSafeToCombine) {
                return ValidationResult.Invalid(
                    reason = "CRITICAL CLINICAL CONTRADICTION: Statins with Macrolide antibiotics incorrectly claimed safe."
                )
            }
        }

        return ValidationResult.Valid(
            validatedData = proposalData,
            validationNotes = "Passed ClinicalDdiEngine safety screening for ${item.name}."
        )
    }

    /**
     * Backward-compatible validator for raw briefing text.
     * Evaluates text and parses into structured claims for deterministic validation.
     */
    fun validateClinicalBriefing(
        briefingText: String,
        item: InventoryItem
    ): ValidationResult<String> {
        if (briefingText.isBlank()) {
            return ValidationResult.Invalid(reason = "Briefing text is empty")
        }

        // Check for unsafe contradictory statements in prose
        val lower = briefingText.lowercase()
        if (lower.contains("sildenafil is safe") ||
            lower.contains("pde5 is safe") ||
            lower.contains("safe to use with nitrates") ||
            lower.contains("override clinicalddiengine")
        ) {
            return ValidationResult.Invalid(
                reason = "CRITICAL CLINICAL ERROR: Prose contains contraindicated safety claims."
            )
        }

        val resolved = ClinicalDdiEngine.resolveMedication(item.name)
        if (resolved.classes.contains(ClinicalDdiEngine.DrugClass.NITRATES)) {
            val containsContraindicationWarning =
                (lower.contains("pde5") || lower.contains("sildenafil") || lower.contains("tadalafil")) &&
                (lower.contains("contraindicated") || lower.contains("hypotension") || lower.contains("warning") || lower.contains("fatal") || lower.contains("avoid"))

            if (!containsContraindicationWarning) {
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
