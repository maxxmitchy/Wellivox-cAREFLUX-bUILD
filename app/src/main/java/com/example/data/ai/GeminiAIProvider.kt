package com.example.data.ai

import android.util.Log
import com.example.data.AIResponse
import com.example.data.Content
import com.example.data.GenerateContentRequest
import com.example.data.GenerationConfig
import com.example.data.GoogleSearch
import com.example.data.Part
import com.example.data.RetrofitClient
import com.example.data.Tool
import com.example.ui.CarouselResponse
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.delay
import java.io.IOException

/**
 * Production Gemini AI Provider implementation.
 * Encapsulates prompt versioning, JSON schema constraints, timeout/retry bounds,
 * and error classification.
 */
class GeminiAIProvider : AIProvider {

    override val providerName: String = "Google-Gemini"

    companion object {
        const val MODEL_FLASH = "gemini-3.5-flash"
        const val MODEL_PRO = "gemini-3.1-pro-preview"

        const val PROMPT_VERSION_OPS = "CAREFLUX_OPS_V2.2"
        const val PROMPT_VERSION_EXPIRY = "CAREFLUX_EXPIRY_V2.2"
        const val PROMPT_VERSION_CAROUSEL = "CAREFLUX_CAROUSEL_V1.1"

        private const val MAX_RETRIES = 2
        private const val INITIAL_BACKOFF_MS = 500L
    }

    private val moshi = Moshi.Builder()
        .add(KotlinJsonAdapterFactory())
        .build()

    private val aiResponseAdapter = moshi.adapter(AIResponse::class.java)
    private val carouselResponseAdapter = moshi.adapter(CarouselResponse::class.java)

    override suspend fun generateOperationalInsights(
        context: AIOperationalContext,
        apiKey: String
    ): AIProviderResult<AIResponse> {
        if (apiKey.isBlank() || apiKey == "YOUR_GEMINI_API_KEY") {
            return AIProviderResult.Error(
                code = "API_KEY_MISSING",
                message = "Gemini API key is blank or unconfigured.",
                isRetryable = false
            )
        }

        val stateSummary = buildString {
            appendLine("[BRANCH CONTEXT ID: ${context.branchId}]")
            appendLine("Total Inventory Items: ${context.totalInventoryCount}")
            appendLine("Low Stock Items Count: ${context.lowStockItems.size}")
            appendLine("Customer Count: ${context.customerCount}")
            appendLine("Active Refills Count: ${context.pseudonymizedRefills.size}")
            appendLine()
            appendLine("[AUTHORITATIVE LOW-STOCK FACTS]")
            context.lowStockItems.forEach {
                appendLine("- Item #${it.id}: ${it.name} [${it.dosage} • ${it.unitForm}] (Qty: ${it.stockQuantity})${if (it.isFastMoving) " [FAST-MOVING]" else ""}")
            }
            appendLine()
            appendLine("[PSEUDONYMIZED REFILL FACTS]")
            context.pseudonymizedRefills.forEach {
                appendLine("- Patient ${it.pseudonymId} takes ${it.medicationName} (Refill due in ${it.daysUntilRefill} days, Date: ${it.refillDueDateFormatted})")
            }
        }

        val priorityNotice = when {
            context.isMorningWindow -> "\nPRIORITY: Current time is Morning Peak Refill Window. Prioritize chronic refill follow-ups."
            context.isEveningWindow -> "\nPRIORITY: Current time is Evening Peak Refill Window. Prioritize evening refill reminders."
            context.isAfternoonRestockWindow -> "\nPRIORITY: Current time is Afternoon Restock Cutoff Window. Prioritize low-stock procurement."
            else -> ""
        }

        val prompt = """
            You are the operational intelligence assistant for Careflux Pharmacy.
            Generate actionable tasks, reminders, inventory alerts, and patient follow-up suggestions based strictly on the provided facts.
            
            STRICT CONSTRAINTS:
            1. DO NOT HALLUCINATE PATIENTS: Only reference patient pseudonym IDs present in the input (e.g. PT_001).
            2. DO NOT HALLUCINATE MEDICATIONS: Only reference medication names provided in the facts.
            3. DO NOT INVENT ARBITRARY SYSTEM EMERGENCIES.$priorityNotice
            
            $stateSummary
            
            Return strictly a JSON object matching this schema:
            {
              "highPriorityTasks": [ {"title": "string", "description": "string", "urgency": "High|Medium"} ],
              "inventoryAlerts": [ {"title": "string", "description": "string", "urgency": "string"} ],
              "patientFollowUps": [ {"title": "string", "description": "string", "urgency": "string"} ],
              "businessOpportunities": [ {"recommendation": "string", "potentialImpact": "string"} ],
              "riskAlerts": [ {"title": "string", "severity": "High|Medium|Low", "details": "string"} ],
              "staffPerformanceGoals": [ {"goal": "string", "target": "string"} ],
              "suggestedWhatsAppMessages": [ {"to": "Patient Pseudonym ID", "message": "string"} ]
            }
        """.trimIndent()

        val request = GenerateContentRequest(
            contents = listOf(Content(parts = listOf(Part(text = prompt)))),
            generationConfig = GenerationConfig(responseMimeType = "application/json")
        )

        val startTime = System.currentTimeMillis()
        var currentBackoff = INITIAL_BACKOFF_MS

        for (attempt in 0..MAX_RETRIES) {
            try {
                val response = RetrofitClient.service.generateContent(apiKey, request)
                val latency = System.currentTimeMillis() - startTime
                val rawText = response.candidates.firstOrNull()?.content?.parts?.firstOrNull()?.text ?: ""
                val cleanJson = rawText.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                val parsed = aiResponseAdapter.fromJson(cleanJson)

                return if (parsed != null) {
                    AIProviderResult.Success(
                        data = parsed,
                        model = MODEL_FLASH,
                        promptVersion = PROMPT_VERSION_OPS,
                        latencyMs = latency,
                        evidenceReferences = listOf("BRANCH_${context.branchId}_OPS")
                    )
                } else {
                    AIProviderResult.Error(
                        code = "MALFORMED_JSON",
                        message = "Failed to parse JSON response into AIResponse schema.",
                        isRetryable = false
                    )
                }
            } catch (e: Exception) {
                val is429 = e.message?.contains("429") == true || (e is retrofit2.HttpException && e.code() == 429)
                val isIo = e is IOException
                if ((is429 || isIo) && attempt < MAX_RETRIES) {
                    delay(currentBackoff)
                    currentBackoff *= 2
                    continue
                }
                return AIProviderResult.Error(
                    code = if (is429) "RATE_LIMITED_429" else "HTTP_ERROR",
                    message = e.message ?: "Unknown network error",
                    isRetryable = is429 || isIo
                )
            }
        }

        return AIProviderResult.Error(
            code = "RETRY_EXHAUSTED",
            message = "Max retries exhausted.",
            isRetryable = true
        )
    }

    override suspend fun generateExpiryBriefing(
        context: AIExpiryBriefingContext,
        apiKey: String
    ): AIProviderResult<String> {
        if (apiKey.isBlank() || apiKey == "YOUR_GEMINI_API_KEY") {
            return AIProviderResult.Error(
                code = "API_KEY_MISSING",
                message = "Gemini API key is blank.",
                isRetryable = false
            )
        }

        val prompt = """
            You are an expert clinical pharmacist and professional training coordinator.
            We have a medication line in our Nigerian pharmacy that is near expiry.
            Provide an authoritative Pharmacist Intelligence Brief to educate staff on product details, clinical counselling, and FEFO depletion.
            
            Medication details:
            - Name: ${context.name} (${context.brand.ifEmpty { "Generic" }})
            - Category: ${context.category}
            - Dosage: ${context.dosage}
            - Form: ${context.unitForm.ifEmpty { "Tablet/Capsule/Syrup" }}
            - Current Stock Qty: ${context.stockQuantity} units
            - Price: ₦${"%,.2f".format(context.price)}
            
            Generate a detailed briefing in Markdown with:
            # PRODUCT SNAPSHOT
            # QUICK PHARMACIST EDUCATION
            # IDEAL CUSTOMER PROFILES
            # COUNTER TRIGGERS
            # CROSS-SELL MATRIX
            # SALES OPPORTUNITY SCORE
            # READY-TO-USE COUNSELLING SCRIPT
            # EXPIRY RECOVERY PLAN
            # CLINICAL CAUTIONS
        """.trimIndent()

        val request = GenerateContentRequest(
            contents = listOf(Content(parts = listOf(Part(text = prompt)))),
            tools = listOf(Tool(googleSearch = GoogleSearch()))
        )

        val startTime = System.currentTimeMillis()
        try {
            // Attempt Pro model first for clinical reasoning
            val response = RetrofitClient.service.generateContentPro(apiKey, request)
            val latency = System.currentTimeMillis() - startTime
            val text = response.candidates.firstOrNull()?.content?.parts?.firstOrNull()?.text
            if (!text.isNullOrBlank()) {
                return AIProviderResult.Success(
                    data = text,
                    model = MODEL_PRO,
                    promptVersion = PROMPT_VERSION_EXPIRY,
                    latencyMs = latency,
                    evidenceReferences = listOf(context.itemGlobalId)
                )
            }
        } catch (e: Exception) {
            Log.w("GeminiAIProvider", "Pro model failed, falling back to Flash", e)
        }

        // Fallback to Flash model
        try {
            val response = RetrofitClient.service.generateContent(apiKey, request)
            val latency = System.currentTimeMillis() - startTime
            val text = response.candidates.firstOrNull()?.content?.parts?.firstOrNull()?.text
            if (!text.isNullOrBlank()) {
                return AIProviderResult.Success(
                    data = text,
                    model = MODEL_FLASH,
                    promptVersion = PROMPT_VERSION_EXPIRY,
                    latencyMs = latency,
                    evidenceReferences = listOf(context.itemGlobalId)
                )
            }
            return AIProviderResult.Error(
                code = "EMPTY_RESPONSE",
                message = "Model returned empty candidates.",
                isRetryable = false
            )
        } catch (e: Exception) {
            return AIProviderResult.Error(
                code = "API_ERROR",
                message = e.message ?: "Failed to generate briefing",
                isRetryable = e is IOException
            )
        }
    }

    override suspend fun generateCarousel(
        prompt: String,
        theme: String,
        apiKey: String
    ): AIProviderResult<CarouselResponse> {
        if (apiKey.isBlank() || apiKey == "YOUR_GEMINI_API_KEY") {
            return AIProviderResult.Error(
                code = "API_KEY_MISSING",
                message = "Gemini API key is blank.",
                isRetryable = false
            )
        }

        val request = GenerateContentRequest(
            contents = listOf(Content(parts = listOf(Part(text = prompt)))),
            generationConfig = GenerationConfig(responseMimeType = "application/json")
        )

        val startTime = System.currentTimeMillis()
        try {
            val response = RetrofitClient.service.generateContent(apiKey, request)
            val latency = System.currentTimeMillis() - startTime
            val rawText = response.candidates.firstOrNull()?.content?.parts?.firstOrNull()?.text ?: ""
            val cleanJson = rawText.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val parsed = carouselResponseAdapter.fromJson(cleanJson)

            return if (parsed != null) {
                AIProviderResult.Success(
                    data = parsed,
                    model = MODEL_FLASH,
                    promptVersion = PROMPT_VERSION_CAROUSEL,
                    latencyMs = latency
                )
            } else {
                AIProviderResult.Error(
                    code = "MALFORMED_JSON",
                    message = "Failed to parse carousel JSON response",
                    isRetryable = false
                )
            }
        } catch (e: Exception) {
            return AIProviderResult.Error(
                code = "API_ERROR",
                message = e.message ?: "Failed to generate carousel",
                isRetryable = e is IOException
            )
        }
    }
}
