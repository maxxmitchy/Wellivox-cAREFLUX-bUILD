package com.example.data

import android.util.Log
import com.example.data.ai.AIContextBuilder
import com.example.data.ai.AIDeterministicValidator
import com.example.data.ai.AIEvidenceContext
import com.example.data.ai.AIPrivacyBoundary
import com.example.data.ai.AINearExpiryBriefingContext
import com.example.data.ai.AIProposal
import com.example.data.ai.AIProvider
import com.example.data.ai.AIProviderResult
import com.example.data.ai.AIReviewStatus
import com.example.data.ai.AITaskType
import com.example.data.ai.AIValidationStatus
import com.example.data.ai.ClinicalBriefingProposalData
import com.example.data.ai.EvidenceCompleteness
import com.example.data.ai.EvidenceReference
import com.example.data.ai.GeminiAIProvider
import com.example.data.ai.NearExpiryBriefingPayload
import com.example.data.ai.ValidationResult
import com.example.ui.CarouselResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Reconstructed Careflux AI Engine.
 * Implements strict boundary coordination:
 * Authoritative Data -> Context Builder -> Privacy Boundary -> Provider -> Deterministic Validator -> Proposal.
 */
object CarefluxAIEngine {

    // Pluggable provider (defaults to Gemini in production; injectable MockAIProvider in tests)
    var currentProvider: AIProvider = GeminiAIProvider()

    // Multi-tenant branch-isolated cache with fingerprint verification
    data class AICacheKey(
        val branchId: Int,
        val taskType: AITaskType,
        val contextFingerprint: String
    )

    private data class CachedInsights(
        val timestamp: Long,
        val response: AIResponse
    )

    private val branchInsightsCache = ConcurrentHashMap<AICacheKey, CachedInsights>()
    private val proposalCache = ConcurrentHashMap<AICacheKey, AIProposal<*>>()
    private const val CACHE_TTL_MS = 120_000L // 2 minutes

    /**
     * Clears all cached insights and proposals across branches.
     */
    fun clearCache() {
        branchInsightsCache.clear()
        proposalCache.clear()
    }

    /**
     * Clears cache for a specific branch.
     */
    fun clearBranchCache(branchId: Int) {
        val keysToRemove = branchInsightsCache.keys().toList().filter { it.branchId == branchId }
        keysToRemove.forEach { branchInsightsCache.remove(it) }
        val proposalKeysToRemove = proposalCache.keys().toList().filter { it.branchId == branchId }
        proposalKeysToRemove.forEach { proposalCache.remove(it) }
    }

    /**
     * Generates operational insights through the strict privacy & validation pipeline.
     */
    suspend fun generateInsights(
        apiKey: String,
        inventory: List<InventoryItem>,
        customers: List<Customer>,
        medications: List<CustomerMedication>,
        prescriptions: List<DailyPrescriptionVolume>,
        branchId: Int = 1,
        forceRefresh: Boolean = false
    ): AIResponse? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()

        // 1. Enforce branch isolation at context boundary (Fail-Closed)
        val branchValidation = AIDeterministicValidator.validateBranchIsolation(branchId, inventory, customers)
        if (branchValidation is ValidationResult.Invalid) {
            Log.w("CarefluxAIEngine", "Branch isolation check failed: ${branchValidation.reason}")
            return@withContext null
        }

        // 2. Build Privacy Boundaries (Pseudonym Map & Opaque Item Map)
        val pseudonymMap = AIPrivacyBoundary.createPseudonymMap(customers)
        val itemOpaqueMap = AIPrivacyBoundary.createInventoryOpaqueMap(inventory)

        // 3. Build Minimal Typed Context (Local computations performed first)
        val context = AIContextBuilder.buildOperationalContext(
            branchId = branchId,
            inventory = inventory,
            customers = customers,
            medications = medications,
            prescriptions = prescriptions,
            pseudonymMap = pseudonymMap,
            itemOpaqueMap = itemOpaqueMap,
            nowMs = now
        )

        // 4. Check branch-isolated, fingerprint-aware cache
        val cacheKey = AICacheKey(branchId, AITaskType.OPERATIONAL_INSIGHTS, context.contextFingerprint)
        if (!forceRefresh) {
            val cached = branchInsightsCache[cacheKey]
            if (cached != null && (now - cached.timestamp) < CACHE_TTL_MS) {
                Log.d("CarefluxAIEngine", "Returning branch $branchId cached insights matching context fingerprint.")
                return@withContext cached.response
            }
        }

        // 5. Invoke Provider Gateway
        val providerResult = currentProvider.generateOperationalInsights(context, apiKey)

        val rawResponse = when (providerResult) {
            is AIProviderResult.Success -> providerResult.data
            is AIProviderResult.Fallback -> providerResult.data
            is AIProviderResult.Error -> {
                Log.w("CarefluxAIEngine", "AI Provider error [${providerResult.code}]: ${providerResult.message}. Using deterministic fallback.")
                getFallbackHeuristicResponse(inventory, customers)
            }
        }

        // 6. Deterministic Validation
        val validationResult = AIDeterministicValidator.validateOperationalInsights(
            rawResponse = rawResponse,
            branchId = branchId,
            inventory = inventory,
            customers = customers,
            pseudonymMap = pseudonymMap
        )

        val validatedResponse = when (validationResult) {
            is ValidationResult.Valid -> validationResult.validatedData
            is ValidationResult.Invalid -> {
                Log.w("CarefluxAIEngine", "AI output failed validation: ${validationResult.reason}. Using deterministic fallback.")
                getFallbackHeuristicResponse(inventory, customers)
            }
        }

        // 7. Local Re-hydration of Pseudonyms (Strictly on device, only for registered PT_XXX tokens)
        val rehydratedMessages = validatedResponse.suggestedWhatsAppMessages.map { msg ->
            val rehydratedTo = AIPrivacyBoundary.rehydrateText(msg.to, customers, pseudonymMap)
            val rehydratedBody = AIPrivacyBoundary.rehydrateText(msg.message, customers, pseudonymMap)
            WhatsAppMessage(to = rehydratedTo, message = rehydratedBody)
        }

        val rehydratedFollowUps = validatedResponse.patientFollowUps.map { task ->
            val rehydratedTitle = AIPrivacyBoundary.rehydrateText(task.title, customers, pseudonymMap)
            val rehydratedDesc = AIPrivacyBoundary.rehydrateText(task.description, customers, pseudonymMap)
            AITask(title = rehydratedTitle, description = rehydratedDesc, urgency = task.urgency)
        }

        val finalResponse = validatedResponse.copy(
            suggestedWhatsAppMessages = rehydratedMessages,
            patientFollowUps = rehydratedFollowUps
        )

        // Cache final response per branch and fingerprint
        branchInsightsCache[cacheKey] = CachedInsights(timestamp = now, response = finalResponse)
        return@withContext finalResponse
    }

    /**
     * Generates a formal AI Proposal envelope for operational insights.
     */
    suspend fun generateInsightsProposal(
        apiKey: String,
        inventory: List<InventoryItem>,
        customers: List<Customer>,
        medications: List<CustomerMedication>,
        prescriptions: List<DailyPrescriptionVolume>,
        branchId: Int = 1
    ): AIProposal<AIResponse> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val proposalId = "PROP_OPS_${UUID.randomUUID()}"

        // 1. Enforce branch isolation at context boundary (Fail-Closed)
        val branchValidation = AIDeterministicValidator.validateBranchIsolation(branchId, inventory, customers)
        if (branchValidation is ValidationResult.Invalid) {
            Log.w("CarefluxAIEngine", "Branch isolation check failed: ${branchValidation.reason}")
            return@withContext AIProposal(
                proposalId = proposalId,
                taskType = AITaskType.OPERATIONAL_INSIGHTS,
                modelProvider = "BranchSecurityBoundary",
                modelVersion = "fail-closed",
                promptVersion = "N/A",
                branchId = branchId,
                createdAt = now,
                contextFingerprint = "INVALID_BRANCH_CONTEXT",
                evidenceReferences = emptyList(),
                payload = AIResponse(
                    highPriorityTasks = emptyList(),
                    inventoryAlerts = emptyList(),
                    patientFollowUps = emptyList(),
                    businessOpportunities = emptyList(),
                    riskAlerts = emptyList(),
                    staffPerformanceGoals = emptyList(),
                    suggestedWhatsAppMessages = emptyList()
                ),
                confidence = null,
                validationStatus = AIValidationStatus.REJECTED,
                evidenceCompleteness = EvidenceCompleteness.INSUFFICIENT_EVIDENCE,
                rejectionReason = "BRANCH_ISOLATION_FAILURE: ${branchValidation.reason}",
                reviewStatus = AIReviewStatus.PENDING_REVIEW
            )
        }

        val pseudonymMap = AIPrivacyBoundary.createPseudonymMap(customers)
        val itemOpaqueMap = AIPrivacyBoundary.createInventoryOpaqueMap(inventory)

        val context = AIContextBuilder.buildOperationalContext(
            branchId = branchId,
            inventory = inventory,
            customers = customers,
            medications = medications,
            prescriptions = prescriptions,
            pseudonymMap = pseudonymMap,
            itemOpaqueMap = itemOpaqueMap,
            nowMs = now
        )

        val verifiedEvidence = AIEvidenceContext.buildOperationalEvidence(
            branchId = branchId,
            inventory = inventory,
            pseudonymMap = pseudonymMap,
            itemOpaqueMap = itemOpaqueMap
        )

        val result = currentProvider.generateOperationalInsights(context, apiKey)

        when (result) {
            is AIProviderResult.Success -> {
                val validation = AIDeterministicValidator.validateOperationalInsights(
                    rawResponse = result.data,
                    branchId = branchId,
                    inventory = inventory,
                    customers = customers,
                    pseudonymMap = pseudonymMap
                )

                AIProposal(
                    proposalId = proposalId,
                    taskType = AITaskType.OPERATIONAL_INSIGHTS,
                    modelProvider = currentProvider.providerName,
                    modelVersion = result.model,
                    promptVersion = result.promptVersion,
                    branchId = branchId,
                    createdAt = now,
                    contextFingerprint = context.contextFingerprint,
                    evidenceReferences = verifiedEvidence,
                    payload = if (validation is ValidationResult.Valid) validation.validatedData else result.data,
                    confidence = null, // DEFECT 6: Nullable, not hardcoded
                    validationStatus = if (validation is ValidationResult.Valid) AIValidationStatus.VALIDATED else AIValidationStatus.REJECTED,
                    evidenceCompleteness = EvidenceCompleteness.COMPLETE,
                    rejectionReason = if (validation is ValidationResult.Invalid) validation.reason else null,
                    reviewStatus = AIReviewStatus.PENDING_REVIEW
                )
            }
            is AIProviderResult.Fallback -> {
                AIProposal(
                    proposalId = proposalId,
                    taskType = AITaskType.OPERATIONAL_INSIGHTS,
                    modelProvider = "OfflineHeuristic",
                    modelVersion = result.model,
                    promptVersion = "HEURISTIC_V1",
                    branchId = branchId,
                    createdAt = now,
                    contextFingerprint = context.contextFingerprint,
                    evidenceReferences = verifiedEvidence,
                    payload = result.data,
                    confidence = null,
                    validationStatus = AIValidationStatus.VALIDATED,
                    evidenceCompleteness = EvidenceCompleteness.COMPLETE,
                    reviewStatus = AIReviewStatus.PENDING_REVIEW
                )
            }
            is AIProviderResult.Error -> {
                val fallbackData = getFallbackHeuristicResponse(inventory, customers)
                AIProposal(
                    proposalId = proposalId,
                    taskType = AITaskType.OPERATIONAL_INSIGHTS,
                    modelProvider = "OfflineHeuristic",
                    modelVersion = "fallback",
                    promptVersion = "HEURISTIC_V1",
                    branchId = branchId,
                    createdAt = now,
                    contextFingerprint = context.contextFingerprint,
                    evidenceReferences = verifiedEvidence,
                    payload = fallbackData,
                    confidence = null,
                    validationStatus = AIValidationStatus.VALIDATED,
                    evidenceCompleteness = EvidenceCompleteness.PARTIAL,
                    rejectionReason = result.message,
                    reviewStatus = AIReviewStatus.PENDING_REVIEW
                )
            }
        }
    }

    /**
     * Generates a near-expiry pharmacist briefing.
     */
    suspend fun generateExpiryStrategy(
        apiKey: String,
        item: InventoryItem,
        branchId: Int = 1
    ): String = withContext(Dispatchers.IO) {
        // 1. Enforce branch isolation (Fail-Closed)
        val branchValidation = AIDeterministicValidator.validateBranchIsolation(branchId, listOf(item), emptyList())
        if (branchValidation is ValidationResult.Invalid) {
            Log.w("CarefluxAIEngine", "Branch isolation check failed: ${branchValidation.reason}")
            return@withContext "Error: Cross-branch inventory entity rejected."
        }

        val itemOpaqueMap = AIPrivacyBoundary.createInventoryOpaqueMap(listOf(item))

        // 1. Build context
        val context = AIContextBuilder.buildExpiryBriefingContext(
            branchId = branchId,
            item = item,
            itemOpaqueMap = itemOpaqueMap
        )

        // 2. Check evidence sufficiency
        val evidenceEval = AIEvidenceContext.evaluateBriefingEvidence(context, item)
        if (!evidenceEval.isSufficient) {
            Log.w("CarefluxAIEngine", "Insufficient evidence for item ${item.name}. Missing: ${evidenceEval.missingEvidence}")
            return@withContext getFallbackExpiryStrategy(item)
        }

        // 3. Invoke provider
        val providerResult = currentProvider.generateExpiryBriefing(context, apiKey)

        val rawText = when (providerResult) {
            is AIProviderResult.Success -> providerResult.data
            is AIProviderResult.Fallback -> providerResult.data
            is AIProviderResult.Error -> {
                Log.w("CarefluxAIEngine", "Expiry briefing provider error: ${providerResult.message}")
                getFallbackExpiryStrategy(item)
            }
        }

        // 4. Deterministic validation (Clinical safety check)
        val validation = AIDeterministicValidator.validateClinicalBriefing(rawText, item)
        when (validation) {
            is ValidationResult.Valid -> validation.validatedData
            is ValidationResult.Invalid -> {
                Log.w("CarefluxAIEngine", "Briefing failed clinical validation: ${validation.reason}")
                getFallbackExpiryStrategy(item)
            }
        }
    }

    /**
     * Generates a strongly typed clinical briefing proposal envelope.
     */
    suspend fun generateClinicalBriefingProposal(
        apiKey: String,
        item: InventoryItem,
        branchId: Int = 1
    ): AIProposal<ClinicalBriefingProposalData> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val proposalId = "PROP_CLIN_${UUID.randomUUID()}"

        // 1. Enforce branch isolation (Fail-Closed)
        val branchValidation = AIDeterministicValidator.validateBranchIsolation(branchId, listOf(item), emptyList())
        if (branchValidation is ValidationResult.Invalid) {
            Log.w("CarefluxAIEngine", "Branch isolation check failed: ${branchValidation.reason}")
            return@withContext AIProposal(
                proposalId = proposalId,
                taskType = AITaskType.PHARMACIST_BRIEFING,
                modelProvider = "BranchSecurityBoundary",
                modelVersion = "fail-closed",
                promptVersion = "N/A",
                branchId = branchId,
                createdAt = now,
                contextFingerprint = "INVALID_BRANCH_CONTEXT",
                evidenceReferences = emptyList(),
                payload = ClinicalBriefingProposalData(
                    productName = item.name,
                    brandName = item.brand,
                    markdownPresentation = "Branch validation failed: ${branchValidation.reason}",
                    evidenceReferences = emptyList()
                ),
                confidence = null,
                validationStatus = AIValidationStatus.REJECTED,
                evidenceCompleteness = EvidenceCompleteness.INSUFFICIENT_EVIDENCE,
                rejectionReason = "BRANCH_ISOLATION_FAILURE: ${branchValidation.reason}",
                reviewStatus = AIReviewStatus.PENDING_REVIEW
            )
        }

        val itemOpaqueMap = AIPrivacyBoundary.createInventoryOpaqueMap(listOf(item))
        val context = AIContextBuilder.buildExpiryBriefingContext(branchId, item, itemOpaqueMap, now)
        val evidenceEval = AIEvidenceContext.evaluateBriefingEvidence(context, item)
        val verifiedEvidence = listOfNotNull(evidenceEval.evidenceReference)

        val providerResult = currentProvider.generateStructuredClinicalBriefing(context, apiKey)

        when (providerResult) {
            is AIProviderResult.Success -> {
                val validation = AIDeterministicValidator.validateClinicalBriefingClaims(providerResult.data, item)
                AIProposal(
                    proposalId = proposalId,
                    taskType = AITaskType.PHARMACIST_BRIEFING,
                    modelProvider = currentProvider.providerName,
                    modelVersion = providerResult.model,
                    promptVersion = providerResult.promptVersion,
                    branchId = branchId,
                    createdAt = now,
                    contextFingerprint = context.contextFingerprint,
                    evidenceReferences = verifiedEvidence,
                    payload = if (validation is ValidationResult.Valid) validation.validatedData else providerResult.data,
                    confidence = null,
                    validationStatus = if (validation is ValidationResult.Valid) AIValidationStatus.VALIDATED else AIValidationStatus.REJECTED,
                    evidenceCompleteness = if (evidenceEval.isSufficient) EvidenceCompleteness.COMPLETE else EvidenceCompleteness.INSUFFICIENT_EVIDENCE,
                    rejectionReason = if (validation is ValidationResult.Invalid) validation.reason else null,
                    reviewStatus = AIReviewStatus.PENDING_REVIEW
                )
            }
            is AIProviderResult.Fallback -> {
                AIProposal(
                    proposalId = proposalId,
                    taskType = AITaskType.PHARMACIST_BRIEFING,
                    modelProvider = "OfflineHeuristic",
                    modelVersion = providerResult.model,
                    promptVersion = "HEURISTIC_V1",
                    branchId = branchId,
                    createdAt = now,
                    contextFingerprint = context.contextFingerprint,
                    evidenceReferences = verifiedEvidence,
                    payload = providerResult.data,
                    confidence = null,
                    validationStatus = AIValidationStatus.VALIDATED,
                    evidenceCompleteness = EvidenceCompleteness.COMPLETE,
                    reviewStatus = AIReviewStatus.PENDING_REVIEW
                )
            }
            is AIProviderResult.Error -> {
                val fallbackData = ClinicalBriefingProposalData(
                    productName = item.name,
                    brandName = item.brand,
                    markdownPresentation = getFallbackExpiryStrategy(item),
                    evidenceReferences = verifiedEvidence.map { it.evidenceId }
                )
                AIProposal(
                    proposalId = proposalId,
                    taskType = AITaskType.PHARMACIST_BRIEFING,
                    modelProvider = "OfflineHeuristic",
                    modelVersion = "fallback",
                    promptVersion = "HEURISTIC_V1",
                    branchId = branchId,
                    createdAt = now,
                    contextFingerprint = context.contextFingerprint,
                    evidenceReferences = verifiedEvidence,
                    payload = fallbackData,
                    confidence = null,
                    validationStatus = AIValidationStatus.VALIDATED,
                    evidenceCompleteness = EvidenceCompleteness.PARTIAL,
                    rejectionReason = providerResult.message,
                    reviewStatus = AIReviewStatus.PENDING_REVIEW
                )
            }
        }
    }

    fun getFallbackHeuristicResponse(inventory: List<InventoryItem>, customers: List<Customer>): AIResponse {
        val lowStock = inventory.filter { it.isLowStock || it.stockQuantity <= 5 }
        val alerts = lowStock.map { AITask(it.name + " is running low", "Qty: ${it.stockQuantity}", "High") }

        return AIResponse(
            highPriorityTasks = listOf(AITask("Review Restocks", "There are ${lowStock.size} low stock items.", "High")),
            inventoryAlerts = alerts.ifEmpty { listOf(AITask("Stock levels OK", "All main items have adequate inventory.", "Low")) },
            patientFollowUps = customers.take(3).map { AITask("Follow up with ${it.name}", "Check up on recent refill.", "Medium") },
            businessOpportunities = listOf(Opportunity("Promote BP Monitor", "Increase sales by offering BP checks.")),
            riskAlerts = emptyList(),
            staffPerformanceGoals = listOf(Goal("Complete 10 follow-ups", "Target: 10")),
            suggestedWhatsAppMessages = listOf(WhatsAppMessage("All Patients", "Hello from Careflux! Please remember to check your meds."))
        )
    }

    fun getFallbackExpiryStrategy(item: InventoryItem): String {
        val nameLower = (item.name + " " + item.brand).lowercase()
        val priceStr = "₦%,.2f".format(item.price)

        // 1. DAFLON / DIOSMIN / VESSEL SUPPORT
        if (nameLower.contains("daflon") || nameLower.contains("diosmin") || nameLower.contains("hesperidin")) {
            return """
                # PRODUCT SNAPSHOT
                - **Brand Name**: Daflon 500mg
                - **Generic Ingredients**: Micronized Purified Flavonoid Fraction (MPFF) 500mg: Diosmin 450mg (90%), Hesperidin 50mg (10%)
                - **Pharmacological Class**: Phlebotonic / Venotonic and Vascular Protecting Flavonoid
                - **Main Clinical Uses**: Chronic Venous Insufficiency (CVI) services and Acute/Chronic Hemorrhoidal Attacks
                - **Adult Dosage**: For Varicose Veins/CVI: 2 tablets daily with food. For Acute Hemorrhoids: 6 tablets daily for 4 days, then 4 daily for 3 days.
                - **Pediatric Dosage**: Not typical for pediatric use.
                - **Duration of Use**: 2 to 3 months for CVI; 7-day course for acute piles.
                - **Important Counselling Points**: Take with meals; elevate legs; walk regularly.
                - **Major Contraindications**: Hypersensitivity; breastfeeding.

                # QUICK PHARMACIST EDUCATION
                Daflon increases venous tone, reduces venous capacity, and decreases capillary hyperpermeability.

                # READY-TO-USE COUNSELLING SCRIPT
                - **Pharmacist**: "Daflon 500mg ($priceStr) repairs internal blood vessels to stop swelling and prevent future bleeding."
                
                # CLINICAL CAUTIONS
                - Never promote for pregnant or lactating mothers without obstetrician endorsement.
            """.trimIndent()
        }

        // 2. AMINO PEP FORTE
        if (nameLower.contains("amino pep") || nameLower.contains("aminopep") || nameLower.contains("forte")) {
            return """
                # PRODUCT SNAPSHOT
                - **Brand Name**: Amino Pep Forte
                - **Generic Ingredients**: Essential Free-Form Amino Acids, Iron, Zinc, B-Complex, Vitamin C
                - **Pharmacological Class**: Essential Amino Acids and Restorative Multivitamin
                - **Main Clinical Uses**: Convalescence after malaria, surgery, prolonged fatigue, poor appetite.
                - **Adult Dosage**: 10–15 mL two times daily after meals.
                - **Pediatric Dosage**: Children 6–12 years: 5 mL two times daily.
                - **Duration of Use**: 2 to 4 weeks.
                - **Important Counselling Points**: Take after meals; shake bottle well; dark stools are harmless due to iron.
                - **Major Contraindications**: Iron storage disorders, hemochromatosis.

                # QUICK PHARMACIST EDUCATION
                Free-form crystalline amino acids absorb rapidly to rebuild protein, hemoglobin, and vital enzymes.

                # READY-TO-USE COUNSELLING SCRIPT
                - **Pharmacist**: "Amino Pep Forte ($priceStr) supplies 8 essential free amino acids that go straight into the blood to restore energy."
                
                # CLINICAL CAUTIONS
                - Do not administer in massive quantities to patients with chronic liver or renal failure.
            """.trimIndent()
        }

        // 3. BASELINE GENERAL MEDICINE FALLBACK
        return """
            # PRODUCT SNAPSHOT
            - **Brand Name**: ${item.brand.ifEmpty { "Generic Brand" }}
            - **Generic Ingredients**: Active therapeutic components for ${item.category} (Dosage: ${item.dosage})
            - **Pharmacological Class**: ${item.category} Specific Agent
            - **Main Clinical Uses**: Treatment of conditions indicated under ${item.category}
            - **Adult Dosage**: ${item.dosage} taken according to therapeutic protocols
            - **Pediatric Dosage**: Consult primary care pediatrician
            - **Duration of Use**: 5 to 10 days depending on presentation
            - **Important Counselling Points**: Take with water; complete full course; store in cool dry place.
            - **Major Contraindications**: Known hypersensitivity.

            # QUICK PHARMACIST EDUCATION
            ${item.name} supplies therapeutic support for ${item.category}. Deplete stock (Qty: ${item.stockQuantity}) using FEFO.

            # READY-TO-USE COUNSELLING SCRIPT
            - **Pharmacist**: "Recommending ${item.name} ($priceStr) to support your recovery regimen."
            
            # CLINICAL CAUTIONS
            - Screen carefully for allergies and contraindications before dispensing.
        """.trimIndent()
    }

    /**
     * Generates a formal AI Proposal envelope for Near-Expiry Pharmacist Clinical Briefing & Refill Draft Assistant.
     * Enforces branch isolation, PII pseudonymization, deterministic local metric calculation,
     * evidence provenance tracking, deterministic clinical safety screening, and non-authoritative review state.
     */
    @Suppress("UNCHECKED_CAST")
    suspend fun generateNearExpiryBriefingProposal(
        apiKey: String,
        item: InventoryItem,
        customers: List<Customer>,
        medications: List<CustomerMedication>,
        branchId: Int = 1,
        forceRefresh: Boolean = false
    ): AIProposal<NearExpiryBriefingPayload> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()

        // 1. Enforce branch isolation (Fail-Closed)
        val branchValidation = AIDeterministicValidator.validateBranchIsolation(branchId, listOf(item), customers)
        if (branchValidation is ValidationResult.Invalid) {
            Log.w("CarefluxAIEngine", "Branch isolation check failed: ${branchValidation.reason}")
            val proposalId = "PROP_NEAR_EXP_${UUID.randomUUID()}"
            val rejectedPayload = NearExpiryBriefingPayload(
                productName = item.name,
                brandName = item.brand,
                batchNumber = item.batchNumber,
                daysUntilExpiry = 0,
                expiryDateFormatted = "BRANCH_VALIDATION_FAILED",
                stockQuantity = 0,
                estimatedLossValue = 0.0,
                refillCandidateCount = 0,
                refillCandidates = emptyList(),
                ddiStatus = "BRANCH_ISOLATION_FAILURE",
                contraindications = emptyList(),
                interactionClaims = emptyList(),
                counsellingPoints = emptyList(),
                followUpQuestions = emptyList(),
                evidenceReferences = emptyList(),
                evidenceGaps = listOf("CROSS_BRANCH_CONTAMINATION: ${branchValidation.reason}"),
                patientMessageDraft = "",
                markdownPresentation = "Branch validation failed: ${branchValidation.reason}",
                isAiGenerated = false
            )
            return@withContext AIProposal(
                proposalId = proposalId,
                taskType = AITaskType.PHARMACIST_BRIEFING,
                modelProvider = "BranchSecurityBoundary",
                modelVersion = "fail-closed",
                promptVersion = "N/A",
                branchId = branchId,
                createdAt = now,
                contextFingerprint = "INVALID_BRANCH_CONTEXT",
                evidenceReferences = emptyList(),
                payload = rejectedPayload,
                confidence = null,
                validationStatus = AIValidationStatus.REJECTED,
                evidenceCompleteness = EvidenceCompleteness.INSUFFICIENT_EVIDENCE,
                rejectionReason = "BRANCH_ISOLATION_FAILURE: ${branchValidation.reason}",
                reviewStatus = AIReviewStatus.PENDING_REVIEW
            )
        }

        // 2. Build privacy pseudonym maps
        val pseudonymMap = AIPrivacyBoundary.createPseudonymMap(customers)
        val itemOpaqueMap = AIPrivacyBoundary.createInventoryOpaqueMap(listOf(item))

        // 3. Build minimal typed context (evaluates local inventory metrics, refills, and local DDI profile)
        val context = AIContextBuilder.buildNearExpiryRefillContext(
            branchId = branchId,
            item = item,
            customers = customers,
            medications = medications,
            pseudonymMap = pseudonymMap,
            itemOpaqueMap = itemOpaqueMap,
            nowMs = now
        )

        // 4. Build verified evidence provenance
        val (verifiedEvidence, evidenceGaps) = AIEvidenceContext.buildNearExpiryEvidence(context, item)

        // 5. Check branch-isolated, fingerprint-aware cache
        val cacheKey = AICacheKey(branchId, AITaskType.PHARMACIST_BRIEFING, context.contextFingerprint)
        if (!forceRefresh) {
            val cached = proposalCache[cacheKey] as? AIProposal<NearExpiryBriefingPayload>
            if (cached != null) {
                Log.d("CarefluxAIEngine", "Returning cached Near-Expiry Briefing Proposal matching fingerprint.")
                return@withContext cached
            }
        }

        val proposalId = "PROP_NEAR_EXP_${UUID.randomUUID()}"

        // 6. Invoke provider gateway
        val providerResult = currentProvider.generateNearExpiryRefillBriefing(context, apiKey)

        val proposal: AIProposal<NearExpiryBriefingPayload> = when (providerResult) {
            is AIProviderResult.Success -> {
                val payloadWithEvidence = providerResult.data.copy(
                    evidenceReferences = verifiedEvidence.map { it.evidenceId },
                    evidenceGaps = evidenceGaps
                )
                val validation = AIDeterministicValidator.validateNearExpiryBriefingProposal(
                    proposalData = payloadWithEvidence,
                    item = item,
                    customers = customers,
                    pseudonymMap = pseudonymMap,
                    verifiedEvidence = verifiedEvidence,
                    branchId = branchId
                )

                AIProposal(
                    proposalId = proposalId,
                    taskType = AITaskType.PHARMACIST_BRIEFING,
                    modelProvider = currentProvider.providerName,
                    modelVersion = providerResult.model,
                    promptVersion = providerResult.promptVersion,
                    branchId = branchId,
                    createdAt = now,
                    contextFingerprint = context.contextFingerprint,
                    evidenceReferences = verifiedEvidence,
                    payload = if (validation is ValidationResult.Valid) validation.validatedData else payloadWithEvidence,
                    confidence = null,
                    validationStatus = if (validation is ValidationResult.Valid) AIValidationStatus.VALIDATED else AIValidationStatus.REJECTED,
                    evidenceCompleteness = if (evidenceGaps.isEmpty()) EvidenceCompleteness.COMPLETE else EvidenceCompleteness.PARTIAL,
                    rejectionReason = if (validation is ValidationResult.Invalid) validation.reason else null,
                    reviewStatus = AIReviewStatus.PENDING_REVIEW
                )
            }
            is AIProviderResult.Fallback -> {
                AIProposal(
                    proposalId = proposalId,
                    taskType = AITaskType.PHARMACIST_BRIEFING,
                    modelProvider = "OfflineHeuristic",
                    modelVersion = providerResult.model,
                    promptVersion = "HEURISTIC_V1",
                    branchId = branchId,
                    createdAt = now,
                    contextFingerprint = context.contextFingerprint,
                    evidenceReferences = verifiedEvidence,
                    payload = providerResult.data,
                    confidence = null,
                    validationStatus = AIValidationStatus.VALIDATED,
                    evidenceCompleteness = if (evidenceGaps.isEmpty()) EvidenceCompleteness.COMPLETE else EvidenceCompleteness.PARTIAL,
                    reviewStatus = AIReviewStatus.PENDING_REVIEW
                )
            }
            is AIProviderResult.Error -> {
                Log.w("CarefluxAIEngine", "Provider error [${providerResult.code}]: ${providerResult.message}. Using deterministic fallback.")
                val fallbackPayload = getFallbackNearExpiryBriefingPayload(item, context, verifiedEvidence, evidenceGaps)
                AIProposal(
                    proposalId = proposalId,
                    taskType = AITaskType.PHARMACIST_BRIEFING,
                    modelProvider = "OfflineHeuristic",
                    modelVersion = "DeterministicFallback",
                    promptVersion = "HEURISTIC_V1",
                    branchId = branchId,
                    createdAt = now,
                    contextFingerprint = context.contextFingerprint,
                    evidenceReferences = verifiedEvidence,
                    payload = fallbackPayload,
                    confidence = null,
                    validationStatus = AIValidationStatus.VALIDATED,
                    evidenceCompleteness = if (evidenceGaps.isEmpty()) EvidenceCompleteness.COMPLETE else EvidenceCompleteness.PARTIAL,
                    rejectionReason = providerResult.message,
                    reviewStatus = AIReviewStatus.PENDING_REVIEW
                )
            }
        }

        // Cache proposal
        proposalCache[cacheKey] = proposal
        return@withContext proposal
    }

    /**
     * Constructs a safe, evidence-grounded deterministic fallback payload when AI provider is unavailable or fails.
     */
    fun getFallbackNearExpiryBriefingPayload(
        item: InventoryItem,
        context: AINearExpiryBriefingContext,
        verifiedEvidence: List<EvidenceReference>,
        evidenceGaps: List<String>
    ): NearExpiryBriefingPayload {
        val lossValue = context.stockQuantity * context.price
        val draftMsg = if (context.refillCandidates.isNotEmpty()) {
            "Hello from Careflux Pharmacy! This is a reminder that your medication (${item.name}) may be due for a refill soon. Please visit us to discuss your prescription with our pharmacist."
        } else {
            ""
        }

        return NearExpiryBriefingPayload(
            productName = item.name,
            brandName = item.brand,
            batchNumber = context.batchNumber,
            daysUntilExpiry = context.daysUntilExpiry,
            expiryDateFormatted = context.expiryDateFormatted,
            stockQuantity = item.stockQuantity,
            estimatedLossValue = lossValue,
            refillCandidateCount = context.refillCandidates.size,
            refillCandidates = context.refillCandidates,
            ddiStatus = context.ddiStatus,
            contraindications = context.knownContraindications.ifEmpty { listOf("Known hypersensitivity") },
            interactionClaims = emptyList(),
            counsellingPoints = listOf(
                "Verify standard therapeutic dosing (${item.dosage}) and compliance.",
                "Ensure proper storage away from heat and direct sunlight.",
                "Reinforce completion of treatment duration."
            ),
            followUpQuestions = listOf(
                "Are you experiencing any side effects from your treatment?",
                "Do you have remaining doses to last until your next consultation?"
            ),
            evidenceReferences = verifiedEvidence.map { it.evidenceId },
            evidenceGaps = evidenceGaps,
            patientMessageDraft = draftMsg,
            markdownPresentation = getFallbackExpiryStrategy(item),
            isAiGenerated = false
        )
    }

    /**
     * Generates a formal AI Proposal envelope for educational carousel generation.
     * Integrates context building, deterministic inventory evidence, provider dispatch, deterministic validation, and lifecycle metadata.
     */
    suspend fun generateCarouselProposal(
        apiKey: String,
        items: List<InventoryItem>,
        theme: String,
        branchId: Int = 1
    ): AIProposal<CarouselResponse> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val proposalId = "PROP_CAROUSEL_${UUID.randomUUID()}"

        // 1. Enforce branch isolation at context boundary (Fail-Closed)
        val branchValidation = AIDeterministicValidator.validateBranchIsolation(branchId, items, emptyList())
        if (branchValidation is ValidationResult.Invalid) {
            Log.w("CarefluxAIEngine", "Branch isolation check failed for carousel: ${branchValidation.reason}")
            return@withContext AIProposal(
                proposalId = proposalId,
                taskType = AITaskType.HEALTH_CAROUSEL,
                modelProvider = "BranchSecurityBoundary",
                modelVersion = "fail-closed",
                promptVersion = "N/A",
                branchId = branchId,
                createdAt = now,
                contextFingerprint = "INVALID_BRANCH_CONTEXT",
                evidenceReferences = emptyList(),
                payload = CarouselResponse(
                    topicTitle = "Security Error",
                    caption = "Cross-branch inventory leak rejected.",
                    slides = emptyList()
                ),
                confidence = null,
                validationStatus = AIValidationStatus.REJECTED,
                evidenceCompleteness = EvidenceCompleteness.INSUFFICIENT_EVIDENCE,
                rejectionReason = "BRANCH_ISOLATION_FAILURE: ${branchValidation.reason}",
                reviewStatus = AIReviewStatus.PENDING_REVIEW
            )
        }

        if (items.isEmpty()) {
            return@withContext AIProposal(
                proposalId = proposalId,
                taskType = AITaskType.HEALTH_CAROUSEL,
                modelProvider = "InputValidation",
                modelVersion = "fail-closed",
                promptVersion = "N/A",
                branchId = branchId,
                createdAt = now,
                contextFingerprint = "EMPTY_ITEMS",
                evidenceReferences = emptyList(),
                payload = CarouselResponse(
                    topicTitle = "No Products",
                    caption = "No products selected or available.",
                    slides = emptyList()
                ),
                confidence = null,
                validationStatus = AIValidationStatus.REJECTED,
                evidenceCompleteness = EvidenceCompleteness.INSUFFICIENT_EVIDENCE,
                rejectionReason = "No products selected or available.",
                reviewStatus = AIReviewStatus.PENDING_REVIEW
            )
        }

        // 2. Build privacy-safe inventory context
        val itemOpaqueMap = AIPrivacyBoundary.createInventoryOpaqueMap(items)
        val availableProducts = items.map { "${it.name} (${it.category})" }
        val prompt = """
            You are an expert AI Content Engine for a healthcare app called CareFlux.
            We have the following products in our inventory: ${availableProducts.joinToString(", ")}.
            
            TASK: Create an engaging, highly-shareable educational social-media carousel post (5 to 6 slides).
            First, select a single compelling health/wellness topic that heavily relates to the provided inventory.
            Then, generate the slides for that topic.
            Prioritize education over promotion (80% education, 20% product mention).
            Mention products ONLY in the final slides when naturally relevant to the topic.
            The tone should be professional, empathetic, and easy to understand.
            
            Respond strictly in JSON format matching this schema without any markdown wrapping (no ```json):
            {
                "topicTitle": "Topic title",
                "caption": "Short caption for the post with hashtags",
                "slides": [
                    {
                        "slideNumber": 1,
                        "heading": "Slide heading",
                        "text": "Slide subtext or paragraph",
                        "keyPoints": ["list", "of", "key points"],
                        "recommendedProducts": ["Product Name 1", "Product Name 2"]
                    }
                ]
            }
                
            NOTE: For recommendedProducts, only list actual inventory items, and only do this on the last slide if relevant.
        """.trimIndent()

        val contextFingerprint = AIEvidenceContext.computeSha256("BRANCH_$branchId|THEME_$theme|ITEMS_${items.map { it.id }.sorted().joinToString(",")}")
        
        val verifiedEvidence = items.map { item ->
            val opaqueId = itemOpaqueMap.forward[item.id] ?: "ITEM_${item.id}"
            val itemContent = "${item.id}|${item.name}|${item.category}|${item.stockQuantity}"
            val hash = AIEvidenceContext.computeSha256(itemContent)
            EvidenceReference(
                evidenceId = "EVID_CAROUSEL_${opaqueId}_${hash.take(8)}",
                sourceType = "LOCAL_INVENTORY",
                sourceRecordId = opaqueId,
                contentHash = hash,
                branchId = branchId
            )
        }

        val providerResult = currentProvider.generateCarousel(
            prompt = prompt,
            theme = theme,
            apiKey = apiKey
        )

        when (providerResult) {
            is AIProviderResult.Success -> {
                val validation = AIDeterministicValidator.validateHealthCarouselProposal(
                    rawResponse = providerResult.data,
                    branchId = branchId,
                    availableInventory = items
                )
                AIProposal(
                    proposalId = proposalId,
                    taskType = AITaskType.HEALTH_CAROUSEL,
                    modelProvider = currentProvider.providerName,
                    modelVersion = providerResult.model,
                    promptVersion = providerResult.promptVersion,
                    branchId = branchId,
                    createdAt = now,
                    contextFingerprint = contextFingerprint,
                    evidenceReferences = verifiedEvidence,
                    payload = if (validation is ValidationResult.Valid) validation.validatedData else providerResult.data,
                    confidence = null,
                    validationStatus = if (validation is ValidationResult.Valid) AIValidationStatus.VALIDATED else AIValidationStatus.REJECTED,
                    evidenceCompleteness = EvidenceCompleteness.COMPLETE,
                    rejectionReason = if (validation is ValidationResult.Invalid) validation.reason else null,
                    reviewStatus = AIReviewStatus.PENDING_REVIEW
                )
            }
            is AIProviderResult.Fallback -> {
                val validation = AIDeterministicValidator.validateHealthCarouselProposal(
                    rawResponse = providerResult.data,
                    branchId = branchId,
                    availableInventory = items
                )
                AIProposal(
                    proposalId = proposalId,
                    taskType = AITaskType.HEALTH_CAROUSEL,
                    modelProvider = "OfflineHeuristic",
                    modelVersion = providerResult.model,
                    promptVersion = "HEURISTIC_V1",
                    branchId = branchId,
                    createdAt = now,
                    contextFingerprint = contextFingerprint,
                    evidenceReferences = verifiedEvidence,
                    payload = if (validation is ValidationResult.Valid) validation.validatedData else providerResult.data,
                    confidence = null,
                    validationStatus = if (validation is ValidationResult.Valid) AIValidationStatus.VALIDATED else AIValidationStatus.REJECTED,
                    evidenceCompleteness = EvidenceCompleteness.COMPLETE,
                    rejectionReason = if (validation is ValidationResult.Invalid) validation.reason else null,
                    reviewStatus = AIReviewStatus.PENDING_REVIEW
                )
            }
            is AIProviderResult.Error -> {
                AIProposal(
                    proposalId = proposalId,
                    taskType = AITaskType.HEALTH_CAROUSEL,
                    modelProvider = currentProvider.providerName,
                    modelVersion = "error",
                    promptVersion = "N/A",
                    branchId = branchId,
                    createdAt = now,
                    contextFingerprint = contextFingerprint,
                    evidenceReferences = verifiedEvidence,
                    payload = CarouselResponse(
                        topicTitle = "Error",
                        caption = providerResult.message,
                        slides = emptyList()
                    ),
                    confidence = null,
                    validationStatus = AIValidationStatus.REJECTED,
                    evidenceCompleteness = EvidenceCompleteness.INSUFFICIENT_EVIDENCE,
                    rejectionReason = if (providerResult.code == "RATE_LIMITED_429" || providerResult.code.contains("429")) "GEMINI_429_RATE_LIMIT" else providerResult.message,
                    reviewStatus = AIReviewStatus.PENDING_REVIEW
                )
            }
        }
    }
}
