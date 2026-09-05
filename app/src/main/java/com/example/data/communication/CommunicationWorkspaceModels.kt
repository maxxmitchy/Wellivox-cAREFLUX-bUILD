package com.example.data.communication

import java.util.UUID

/**
 * Authoritative statuses for the Pharmacist Communication & Messaging Workspace.
 * Each status has distinct clinical, audit, and delivery semantics.
 */
enum class CommunicationStatus(val displayName: String, val description: String) {
    DRAFT(
        displayName = "Draft",
        description = "Composed but not submitted or approved for clinical dispatch."
    ),
    AWAITING_APPROVAL(
        displayName = "Awaiting approval",
        description = "Submitted for clinical verification and pharmacist sign-off."
    ),
    APPROVED(
        displayName = "Approved",
        description = "Clinically verified and authorized by pharmacist. Ready for explicit dispatch."
    ),
    QUEUED(
        displayName = "Queued",
        description = "Durable entry recorded in local outbox/log, queued for transmission."
    ),
    SENDING(
        displayName = "Sending",
        description = "Actively communicating with trusted messaging gateway."
    ),
    SENT(
        displayName = "Sent",
        description = "Confirmed successfully dispatched by provider/gateway."
    ),
    DELIVERED(
        displayName = "Delivered",
        description = "Confirmed delivered to patient device by telecommunications carrier."
    ),
    FAILED(
        displayName = "Failed",
        description = "Dispatch attempt rejected or failed by network/provider."
    ),
    OFFLINE_PENDING(
        displayName = "Offline / Sync pending",
        description = "Device offline. Persisted durably in Outbox; never claimed as sent."
    )
}

/**
 * Stepped Lifecycle for the Communication Workspace:
 * IDENTIFY → REVIEW → COMPOSE → APPROVE → SEND → VERIFY → AUDIT
 */
enum class CommunicationLifecycleStep(val stepNumber: Int, val title: String) {
    IDENTIFY(1, "Identify"),
    REVIEW(2, "Review"),
    COMPOSE(3, "Compose"),
    APPROVE(4, "Approve"),
    SEND(5, "Send"),
    VERIFY(6, "Verify"),
    AUDIT(7, "Audit")
}

/**
 * In-memory / persisted draft & approval tracking item for the Communication Workspace.
 */
data class CommunicationDraftItem(
    val id: String = UUID.randomUUID().toString(),
    val clientTransactionId: String = "TX_COMM_${UUID.randomUUID().toString().take(12)}",
    val globalId: String = "MSG_COMM_${UUID.randomUUID().toString().take(12)}",
    val branchId: String = "",
    val originatingUserUid: String = "",
    val customerId: Int? = null,
    val customerName: String = "",
    val phoneNumber: String = "",
    val channel: String = "SMS", // "SMS" or "WhatsApp"
    val messageType: String = "Refill Due", // "Refill Due", "Daily Remind", "Ready for Pickup", "Clinical Follow-up", "Stock Shortage", "General"
    val messageContent: String = "",
    val templateContentSid: String? = null,
    val templateVariablesJson: String? = null,
    val status: CommunicationStatus = CommunicationStatus.DRAFT,
    val approvalNotes: String? = null,
    val approvedByUid: String? = null,
    val approvedByName: String? = null,
    val approvedAt: Long? = null,
    val providerMessageId: String? = null,
    val errorMessage: String? = null,
    val isRetryable: Boolean = false,
    val costEstimate: String = "$0.0075",
    val outboundSmsLogId: Int? = null,
    val associatedAlertId: Int? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * Standard Clinical Templates for Community Pharmacy Patient Engagement.
 */
data class ClinicalTemplatePreset(
    val id: String,
    val title: String,
    val category: String,
    val channelRecommended: String,
    val templateText: String,
    val description: String
) {
    companion object {
        val PRESETS = listOf(
            ClinicalTemplatePreset(
                id = "tmpl_refill_ready",
                title = "Prescription Ready for Pickup",
                category = "Ready for Pickup",
                channelRecommended = "SMS",
                templateText = "Hello {NAME}, your prescription for {MED} is verified and ready for pickup at Careflux Pharmacy ({BRANCH}). Please bring your valid ID or prescription slip.",
                description = "Notifies patient that dispensing and pharmacist verification are complete."
            ),
            ClinicalTemplatePreset(
                id = "tmpl_refill_due",
                title = "Maintenance Refill Due Reminder",
                category = "Refill Due",
                channelRecommended = "SMS",
                templateText = "Hello {NAME}, your maintenance supply of {MED} at Careflux Pharmacy is due for refill in the next 3 days. Reply YES or call us to reserve your doses.",
                description = "Proactive adherence prompt for chronic disease maintenance medications."
            ),
            ClinicalTemplatePreset(
                id = "tmpl_adherence_check",
                title = "Medication Adherence Check-in",
                category = "Daily Remind",
                channelRecommended = "WhatsApp",
                templateText = "Hi {NAME}, this is Careflux Pharmacy checking in on your experience with {MED}. Remember to take your dose as directed. Reply if you have questions on side effects or administration.",
                description = "Follow-up touchpoint for newly initiated pharmacotherapy."
            ),
            ClinicalTemplatePreset(
                id = "tmpl_welfare_followup",
                title = "Post-Consultation Welfare Follow-Up",
                category = "Clinical Follow-up",
                channelRecommended = "WhatsApp",
                templateText = "Hello {NAME}, your Careflux clinical team is following up after your consultation today. Please monitor your symptom progression and reach out if your condition does not improve.",
                description = "Clinical continuity of care following pharmacy triage or MTM session."
            ),
            ClinicalTemplatePreset(
                id = "tmpl_stock_replenished",
                title = "Medication Stock Shortage Update",
                category = "Stock Shortage",
                channelRecommended = "SMS",
                templateText = "Hello {NAME}, great news! The medication {MED}, previously in shortage, has now been replenished at Careflux ({BRANCH}). We have reserved your requested allocation.",
                description = "Resolution notification for patients impacted by drug supply shortages."
            ),
            ClinicalTemplatePreset(
                id = "tmpl_general_care",
                title = "General Clinical Care Advisory",
                category = "General",
                channelRecommended = "SMS",
                templateText = "Hello {NAME}, this is an important health update from Careflux Pharmacy ({BRANCH}). Please contact our pharmacist desk at your earliest convenience regarding your care regimen.",
                description = "Discreet clinical notice prompting direct patient dialogue."
            )
        )
    }
}
