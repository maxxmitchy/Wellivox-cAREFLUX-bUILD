package com.example.data

import android.util.Log
import com.example.data.ai.AIContextBuilder
import com.example.data.ai.AIDeterministicValidator
import com.example.data.ai.AIEvidenceContext
import com.example.data.ai.AIPrivacyBoundary
import com.example.data.ai.AIProposal
import com.example.data.ai.AIProvider
import com.example.data.ai.AIProviderResult
import com.example.data.ai.AIReviewStatus
import com.example.data.ai.AITaskType
import com.example.data.ai.AIValidationStatus
import com.example.data.ai.GeminiAIProvider
import com.example.data.ai.ValidationResult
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

    // Multi-tenant branch-isolated cache
    private data class CachedInsights(
        val timestamp: Long,
        val response: AIResponse
    )

    private val branchInsightsCache = ConcurrentHashMap<Int, CachedInsights>()
    private const val CACHE_TTL_MS = 120_000L // 2 minutes

    /**
     * Clears all cached insights across branches.
     */
    fun clearCache() {
        branchInsightsCache.clear()
    }

    /**
     * Clears cache for a specific branch.
     */
    fun clearBranchCache(branchId: Int) {
        branchInsightsCache.remove(branchId)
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

        // 1. Check branch-isolated cache
        if (!forceRefresh) {
            val cached = branchInsightsCache[branchId]
            if (cached != null && (now - cached.timestamp) < CACHE_TTL_MS) {
                Log.d("CarefluxAIEngine", "Returning branch $branchId cached insights.")
                return@withContext cached.response
            }
        }

        // 2. Build Privacy Boundary (Pseudonym Map)
        val pseudonymMap = AIPrivacyBoundary.createPseudonymMap(customers)

        // 3. Build Minimal Typed Context (Local computations performed first)
        val context = AIContextBuilder.buildOperationalContext(
            branchId = branchId,
            inventory = inventory,
            customers = customers,
            medications = medications,
            prescriptions = prescriptions,
            pseudonymMap = pseudonymMap,
            nowMs = now
        )

        // 4. Invoke Provider Gateway
        val providerResult = currentProvider.generateOperationalInsights(context, apiKey)

        val rawResponse = when (providerResult) {
            is AIProviderResult.Success -> providerResult.data
            is AIProviderResult.Fallback -> providerResult.data
            is AIProviderResult.Error -> {
                Log.w("CarefluxAIEngine", "AI Provider error [${providerResult.code}]: ${providerResult.message}. Using deterministic fallback.")
                getFallbackHeuristicResponse(inventory, customers)
            }
        }

        // 5. Deterministic Validation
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

        // 6. Local Re-hydration of Pseudonyms (Strictly on device)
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

        // Cache final response per branch
        branchInsightsCache[branchId] = CachedInsights(timestamp = now, response = finalResponse)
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
        val pseudonymMap = AIPrivacyBoundary.createPseudonymMap(customers)
        val context = AIContextBuilder.buildOperationalContext(
            branchId = branchId,
            inventory = inventory,
            customers = customers,
            medications = medications,
            prescriptions = prescriptions,
            pseudonymMap = pseudonymMap,
            nowMs = now
        )

        val result = currentProvider.generateOperationalInsights(context, apiKey)
        val proposalId = "PROP_OPS_${UUID.randomUUID()}"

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
                    evidenceReferences = result.evidenceReferences,
                    payload = if (validation is ValidationResult.Valid) validation.validatedData else result.data,
                    confidence = 0.95f,
                    validationStatus = if (validation is ValidationResult.Valid) AIValidationStatus.VALIDATED else AIValidationStatus.REJECTED,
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
                    evidenceReferences = listOf("LOCAL_INVENTORY_COUNT_${inventory.size}"),
                    payload = result.data,
                    confidence = 1.0f,
                    validationStatus = AIValidationStatus.VALIDATED,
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
                    evidenceReferences = listOf("ERROR_FALLBACK_${result.code}"),
                    payload = fallbackData,
                    confidence = 0.5f,
                    validationStatus = AIValidationStatus.VALIDATED,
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
        // 1. Build context
        val context = AIContextBuilder.buildExpiryBriefingContext(
            branchId = branchId,
            item = item
        )

        // 2. Check evidence sufficiency
        val evidenceEval = AIEvidenceContext.evaluateBriefingEvidence(context)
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
}
