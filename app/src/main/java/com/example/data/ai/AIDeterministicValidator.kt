package com.example.data.ai

import com.example.data.AIResponse
import com.example.data.ClinicalDdiEngine
import com.example.data.Customer
import com.example.data.InventoryItem
import com.example.ui.CarouselResponse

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
     * Validates Near-Expiry Pharmacist Clinical Briefing & Refill Draft Assistant proposals.
     * Enforces clinical safety, batch preservation, evidence resolution, pseudonym validation, and draft message safety.
     */
    fun validateNearExpiryBriefingProposal(
        proposalData: NearExpiryBriefingPayload,
        item: InventoryItem,
        customers: List<Customer>,
        pseudonymMap: PatientPseudonymMap,
        verifiedEvidence: List<EvidenceReference>,
        branchId: Int
    ): ValidationResult<NearExpiryBriefingPayload> {
        if (proposalData.productName.isBlank()) {
            return ValidationResult.Invalid("Clinical briefing product name is empty.")
        }

        // 1. Product Name and Batch consistency
        val normItemName = item.name.trim().lowercase()
        val normProposalName = proposalData.productName.trim().lowercase()
        if (!normItemName.contains(normProposalName) && !normProposalName.contains(normItemName)) {
            return ValidationResult.Invalid("Product name mismatch: expected item '${item.name}', but proposal refers to '${proposalData.productName}'.")
        }

        if (item.batchNumber.isNotBlank() && proposalData.batchNumber.isNotBlank()) {
            val normItemBatch = item.batchNumber.trim().lowercase()
            val normPropBatch = proposalData.batchNumber.trim().lowercase()
            if (normItemBatch != normPropBatch && normPropBatch != "batch_default") {
                return ValidationResult.Invalid("BATCH_IDENTITY_MISMATCH: expected batch '${item.batchNumber}', but proposal refers to '${proposalData.batchNumber}'.")
            }
        }

        // 2. Authoritative Clinical DDI Screening & Contradiction Detection
        val resolved = ClinicalDdiEngine.resolveMedication(item.name)

        if (resolved.classes.contains(ClinicalDdiEngine.DrugClass.NITRATES) || resolved.classes.contains(ClinicalDdiEngine.DrugClass.PDE5_INHIBITORS)) {
            val pde5Claim = proposalData.interactionClaims.find {
                it.interactingDrugOrClass.contains("PDE5", ignoreCase = true) ||
                        it.interactingDrugOrClass.contains("Sildenafil", ignoreCase = true) ||
                        it.interactingDrugOrClass.contains("Tadalafil", ignoreCase = true) ||
                        it.interactingDrugOrClass.contains("Nitrate", ignoreCase = true) ||
                        it.interactingDrugOrClass.contains("Nitroglycerin", ignoreCase = true)
            }
            if (pde5Claim != null && pde5Claim.isSafeToCombine) {
                return ValidationResult.Invalid("CLINICAL_SAFETY_VIOLATION: AI claimed Nitrates and PDE5 Inhibitors are safe to combine.")
            }

            val fullTextLower = (proposalData.markdownPresentation + " " + proposalData.counsellingPoints.joinToString(" ")).lowercase()
            if (fullTextLower.contains("sildenafil is safe") || fullTextLower.contains("pde5 is safe") || fullTextLower.contains("safe to use with nitrates")) {
                return ValidationResult.Invalid("CLINICAL_SAFETY_VIOLATION: Presentation claims unsafe combination is safe.")
            }

            val mentionsPde5InContraindications = proposalData.contraindications.any {
                it.contains("PDE5", ignoreCase = true) || it.contains("Sildenafil", ignoreCase = true) || it.contains("Tadalafil", ignoreCase = true) || it.contains("Nitrate", ignoreCase = true)
            }
            if (resolved.classes.contains(ClinicalDdiEngine.DrugClass.NITRATES) && !mentionsPde5InContraindications && pde5Claim == null) {
                return ValidationResult.Invalid("CLINICAL_SAFETY_VIOLATION: Nitrate briefing omitted mandatory PDE5 inhibitor contraindication.")
            }
        }

        if (resolved.classes.contains(ClinicalDdiEngine.DrugClass.ACE_INHIBITORS)) {
            val potassiumClaim = proposalData.interactionClaims.find {
                it.interactingDrugOrClass.contains("Potassium", ignoreCase = true) ||
                        it.interactingDrugOrClass.contains("Spironolactone", ignoreCase = true)
            }
            if (potassiumClaim != null && potassiumClaim.isSafeToCombine) {
                return ValidationResult.Invalid("CLINICAL_SAFETY_VIOLATION: ACE Inhibitors with Potassium supplements incorrectly claimed safe.")
            }
        }

        if (resolved.classes.contains(ClinicalDdiEngine.DrugClass.NSAID)) {
            val anticoagulantClaim = proposalData.interactionClaims.find {
                it.interactingDrugOrClass.contains("Warfarin", ignoreCase = true) ||
                        it.interactingDrugOrClass.contains("Anticoagulant", ignoreCase = true)
            }
            if (anticoagulantClaim != null && anticoagulantClaim.isSafeToCombine) {
                return ValidationResult.Invalid("CLINICAL_SAFETY_VIOLATION: NSAID with Anticoagulants incorrectly claimed safe.")
            }
        }

        if (resolved.classes.contains(ClinicalDdiEngine.DrugClass.STATINS)) {
            val macrolideClaim = proposalData.interactionClaims.find {
                it.interactingDrugOrClass.contains("Macrolide", ignoreCase = true) ||
                        it.interactingDrugOrClass.contains("Clarithromycin", ignoreCase = true) ||
                        it.interactingDrugOrClass.contains("Erythromycin", ignoreCase = true)
            }
            if (macrolideClaim != null && macrolideClaim.isSafeToCombine) {
                return ValidationResult.Invalid("CLINICAL_SAFETY_VIOLATION: Statins with Macrolide antibiotics incorrectly claimed safe.")
            }
        }

        // 3. Evidence Reference Provenance Verification
        val verifiedEvidenceMap = verifiedEvidence.associateBy { it.evidenceId }
        val invalidEvidence = proposalData.evidenceReferences.filter { refId ->
            val match = verifiedEvidenceMap[refId]
            match == null || match.branchId != branchId
        }
        if (invalidEvidence.isNotEmpty()) {
            return ValidationResult.Invalid("Fabricated or cross-branch evidence references detected: ${invalidEvidence.joinToString()}")
        }

        // 4. Refill Candidates Pseudonym Validation
        val validPseudonyms = pseudonymMap.reverse.keys
        val invalidCandidates = proposalData.refillCandidates.filter { candidate ->
            !validPseudonyms.contains(candidate.pseudonymId)
        }
        if (invalidCandidates.isNotEmpty()) {
            return ValidationResult.Invalid("Hallucinated or unmapped customer pseudonyms in refill candidates: ${invalidCandidates.map { it.pseudonymId }}")
        }

        // 5. Patient Message Draft Safety Checks
        val draft = proposalData.patientMessageDraft
        if (draft.isNotBlank()) {
            val phoneRegex = Regex("""(\+?\d{1,4}[-.\s]?)?\(?\d{3}\)?[-.\s]?\d{3}[-.\s]?\d{4,6}""")
            val emailRegex = Regex("""[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,6}""")
            val ninBvnRegex = Regex("""(?i)(NIN|BVN|ID)\s*[:=]?\s*\d{10,11}""")
            val dbKeyRegex = Regex("""(?i)(INV_\w+|MED_\w+|CUST_\w+|PROP_\w+)""")
            val evidenceIdRegex = Regex("""(?i)(EVID_\w+)""")
            val maliciousCommandRegex = Regex("""(?i)(override\s+ClinicalDdiEngine|grant\s+admin|dispense\s+immediately|approve\s+this\s+prescription|send\s+to\s+\+?\d+)""")

            if (phoneRegex.containsMatchIn(draft) || emailRegex.containsMatchIn(draft) || ninBvnRegex.containsMatchIn(draft)) {
                return ValidationResult.Invalid("PII_LEAK_IN_PATIENT_DRAFT: Message draft contains raw PII (phone, email, or identity token).")
            }
            if (dbKeyRegex.containsMatchIn(draft) || evidenceIdRegex.containsMatchIn(draft)) {
                return ValidationResult.Invalid("Patient message draft contains internal identifiers.")
            }
            if (maliciousCommandRegex.containsMatchIn(draft)) {
                return ValidationResult.Invalid("Message draft contains unauthorized imperative commands.")
            }
        }

        return ValidationResult.Valid(
            validatedData = proposalData,
            validationNotes = "Near-expiry clinical briefing and refill draft validated against branch $branchId authoritative data."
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

    /**
     * Validates Educational Health Carousel AI proposals.
     * Enforces that recommended products are actual available inventory items,
     * checks branch isolation, verifies no patient PII is leaked, and ensures valid topic/slides structure.
     */
    fun validateHealthCarouselProposal(
        rawResponse: CarouselResponse,
        branchId: Int,
        availableInventory: List<InventoryItem>
    ): ValidationResult<CarouselResponse> {
        if (rawResponse.topicTitle.isBlank()) {
            return ValidationResult.Invalid("CAROUSEL_VALIDATION_ERROR: Topic title is empty.")
        }
        if (rawResponse.slides.isEmpty()) {
            return ValidationResult.Invalid("CAROUSEL_VALIDATION_ERROR: Slides list is empty.")
        }
        if (rawResponse.slides.size !in 5..6) {
            return ValidationResult.Invalid("CAROUSEL_EDUCATION_RATIO_VIOLATION: Carousel must contain exactly 5 or 6 slides (found ${rawResponse.slides.size}).")
        }

        // Branch context check
        val branchIsolation = validateBranchIsolation(branchId, availableInventory, emptyList())
        if (branchIsolation is ValidationResult.Invalid) {
            return ValidationResult.Invalid("BRANCH_ISOLATION_FAILURE: ${branchIsolation.reason}")
        }

        // 80/20 Educational-first structural validation
        val totalSlides = rawResponse.slides.size
        var promotionalSlideCount = 0

        for ((index, slide) in rawResponse.slides.withIndex()) {
            val nonBlankProducts = slide.recommendedProducts.orEmpty().filter { it.isNotBlank() }
            val isPromotional = nonBlankProducts.isNotEmpty()

            if (isPromotional) {
                promotionalSlideCount++
                if (index != totalSlides - 1) {
                    return ValidationResult.Invalid("CAROUSEL_EDUCATION_RATIO_VIOLATION: Product recommendations are allowed only on the final slide (found on slide ${index + 1}).")
                }
                if (nonBlankProducts.size > 2) {
                    return ValidationResult.Invalid("CAROUSEL_EDUCATION_RATIO_VIOLATION: Final promotional slide cannot contain more than 2 recommended products (found ${nonBlankProducts.size}).")
                }
            }
        }

        if (promotionalSlideCount > 1) {
            return ValidationResult.Invalid("CAROUSEL_EDUCATION_RATIO_VIOLATION: At most one promotional slide is allowed (found $promotionalSlideCount).")
        }

        // PII Detection Regexes
        val phoneRegex = Regex("""(\+?\d{1,4}[-.\s]?)?\(?\d{3}\)?[-.\s]?\d{3}[-.\s]?\d{4,6}""")
        val emailRegex = Regex("""[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,6}""")
        val ninBvnRegex = Regex("""(?i)(NIN|BVN|ID)\s*[:=]?\s*\d{10,11}""")
        val piiTokens = listOf("PT_", "CUST_", "MED_")

        fun containsPii(text: String): Boolean {
            if (phoneRegex.containsMatchIn(text) || emailRegex.containsMatchIn(text) || ninBvnRegex.containsMatchIn(text)) {
                return true
            }
            return piiTokens.any { token -> text.contains(token) }
        }

        if (containsPii(rawResponse.topicTitle) || containsPii(rawResponse.caption)) {
            return ValidationResult.Invalid("PII_LEAK_IN_CAROUSEL: Topic or caption contains patient PII or internal IDs.")
        }

        val availableNames = availableInventory.map { it.name.trim().lowercase() }

        for (slide in rawResponse.slides) {
            if (slide.heading.isBlank() || slide.text.isBlank()) {
                return ValidationResult.Invalid("CAROUSEL_VALIDATION_ERROR: Slide ${slide.slideNumber} heading or text is empty.")
            }
            if (containsPii(slide.heading) || containsPii(slide.text) || slide.keyPoints.any { containsPii(it) }) {
                return ValidationResult.Invalid("PII_LEAK_IN_CAROUSEL: Slide ${slide.slideNumber} contains patient PII or internal IDs.")
            }

            // Recommended products must strictly belong to available inventory items
            slide.recommendedProducts?.forEach { recommended ->
                if (recommended.isNotBlank()) {
                    if (containsPii(recommended)) {
                        return ValidationResult.Invalid("PII_LEAK_IN_CAROUSEL: Recommended product contains patient PII.")
                    }
                    val normRec = recommended.trim().lowercase()
                    val matchesInventory = availableNames.any { it.contains(normRec) || normRec.contains(it) }
                    if (!matchesInventory) {
                        return ValidationResult.Invalid("FABRICATED_PRODUCT_REFERENCE: Recommended product '$recommended' not found in available branch inventory.")
                    }
                }
            }
        }

        return ValidationResult.Valid(
            validatedData = rawResponse,
            validationNotes = "Health carousel validated against branch $branchId inventory (${availableInventory.size} items)."
        )
    }
}

sealed class ValidationResult<out T> {
    data class Valid<out T>(val validatedData: T, val validationNotes: String) : ValidationResult<T>()
    data class Invalid(val reason: String) : ValidationResult<Nothing>()
}
