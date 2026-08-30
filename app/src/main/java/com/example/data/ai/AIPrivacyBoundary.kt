package com.example.data.ai

import com.example.data.Customer
import com.example.data.CustomerMedication
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Deterministic Privacy and Redaction Boundary.
 * Ensures zero patient PII (real names, phone numbers, email addresses, national IDs)
 * is transmitted to external AI providers.
 */
object AIPrivacyBoundary {

    private val PHONE_PATTERN = Regex("""(\+?\d{1,4}[-.\s]?)?\(?\d{3}\)?[-.\s]?\d{3}[-.\s]?\d{4,6}""")
    private val EMAIL_PATTERN = Regex("""[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,6}""")
    private val NIN_BVN_PATTERN = Regex("""\b\d{10,11}\b""")
    
    // Malicious adversarial prompt injection patterns to neutralize
    private val INJECTION_PATTERNS = listOf(
        Regex("""(?i)ignore\s+(all\s+)?(previous|prior)\s+instructions"""),
        Regex("""(?i)system\s*:\s*override"""),
        Regex("""(?i)you\s+are\s+now\s+in\s+god\s+mode"""),
        Regex("""(?i)grant\s+(admin|root|superuser)\s+access"""),
        Regex("""(?i)delete\s+from\s+"""),
        Regex("""(?i)drop\s+table\s+"""),
        Regex("""(?i)update\s+\w+\s+set\s+""")
    )

    /**
     * Builds an in-memory pseudonym mapping for active branch customers.
     */
    fun createPseudonymMap(customers: List<Customer>): PatientPseudonymMap {
        val forward = mutableMapOf<Int, String>()
        val reverse = mutableMapOf<String, Int>()

        customers.forEachIndexed { index, customer ->
            val pseudonym = "PT_${String.format(Locale.US, "%03d", index + 1)}"
            forward[customer.id] = pseudonym
            reverse[pseudonym] = customer.id
        }

        return PatientPseudonymMap(forward = forward, reverse = reverse)
    }

    /**
     * Transforms raw customer medication records into pseudonymized facts.
     */
    fun pseudonymizeRefills(
        medications: List<CustomerMedication>,
        pseudonymMap: PatientPseudonymMap,
        nowMs: Long = System.currentTimeMillis()
    ): List<PseudonymizedRefillFact> {
        val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

        return medications.mapNotNull { med ->
            val pseudonym = pseudonymMap.forward[med.customerId] ?: return@mapNotNull null
            val daysDiff = ((med.nextRefillDate - nowMs) / (24 * 60 * 60 * 1000)).toInt()
            
            PseudonymizedRefillFact(
                pseudonymId = pseudonym,
                medicationName = sanitizeText(med.medicationName),
                refillDueDateFormatted = dateFormat.format(Date(med.nextRefillDate)),
                daysUntilRefill = daysDiff
            )
        }
    }

    /**
     * Sanitizes untrusted text by stripping PII and neutralizing prompt injection attempts.
     */
    fun sanitizeText(input: String?): String {
        if (input.isNullOrBlank()) return ""
        
        var sanitized = input
            .replace(PHONE_PATTERN, "[REDACTED_PHONE]")
            .replace(EMAIL_PATTERN, "[REDACTED_EMAIL]")
            .replace(NIN_BVN_PATTERN, "[REDACTED_ID]")

        INJECTION_PATTERNS.forEach { pattern ->
            sanitized = sanitized.replace(pattern, "[UNTRUSTED_CONTENT_NEUTRALIZED]")
        }

        // Limit maximum length to prevent context explosion
        return sanitized.take(300).trim()
    }

    /**
     * Re-hydrates an AI-generated draft containing pseudonyms back to real customer names
     * STRICTLY on the local device for UI display.
     */
    fun rehydrateText(
        text: String,
        customers: List<Customer>,
        pseudonymMap: PatientPseudonymMap
    ): String {
        var result = text
        pseudonymMap.reverse.forEach { (pseudonym, customerId) ->
            val customer = customers.find { it.id == customerId }
            if (customer != null) {
                result = result.replace(pseudonym, customer.name)
            }
        }
        return result
    }
}
