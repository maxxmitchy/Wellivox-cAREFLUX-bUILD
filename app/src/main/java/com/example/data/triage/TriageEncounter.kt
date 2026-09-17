package com.example.data.triage

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.data.TriageQuestion

enum class TriageDisposition(val label: String, val description: String) {
    SELF_CARE_COUNSELLING("Self-Care Counselling", "Advice and over-the-counter care suitable for home management"),
    PHARMACIST_INTERVENTION("Pharmacist Intervention", "Direct clinical action, medication adjustment, or pharmacist consultation"),
    REFERRAL("Referral", "Non-emergency clinical referral to general physician or specialist"),
    EMERGENCY_ESCALATION("Emergency Escalation", "Immediate escalation to emergency department or urgent medical care"),
    FOLLOW_UP_REQUIRED("Follow-Up Required", "Scheduled clinical follow-up required to monitor symptom progression")
}

enum class TriageAnswer {
    YES,
    NO,
    UNCERTAIN
}

data class StructuredFinding(
    val question: String,
    val answer: TriageAnswer,
    val isRedFlag: Boolean = false,
    val isUncertain: Boolean = false,
    val detail: String = question
)

@Entity(
    tableName = "triage_encounters",
    indices = [
        Index(value = ["patientId"]),
        Index(value = ["branchId"]),
        Index(value = ["clientTransactionId"])
    ]
)
data class TriageEncounter(
    @PrimaryKey val encounterId: String,
    val patientId: Int?,
    val branchId: String,
    val pharmacistUid: String,
    val protocolId: Int,
    val protocolVersion: Long = 1L,
    val protocolLastModifiedTimestamp: Long = 0L,
    val startedAt: Long,
    val completedAt: Long? = null,
    val disposition: TriageDisposition? = null,
    val redFlagTriggered: Boolean = false,
    val findingsJson: String = "",
    val pharmacistNotes: String = "",
    val clientTransactionId: String = "",
    val dateAdded: Long = System.currentTimeMillis(),
    val syncStatus: String = "LOCAL_QUEUED"
)

fun TriageEncounter.validationErrors(): List<String> {
    val errors = mutableListOf<String>()
    if (encounterId.isBlank()) {
        errors.add("Encounter ID is required")
    }
    if (patientId == null || patientId <= 0) {
        errors.add("Valid patient ID is required")
    }
    if (branchId.isBlank()) {
        errors.add("Branch ID is required")
    }
    if (pharmacistUid.isBlank()) {
        errors.add("Pharmacist UID is required")
    }
    if (protocolId <= 0) {
        errors.add("Protocol ID is required")
    }
    if (protocolVersion <= 0L) {
        errors.add("Protocol version must be greater than 0")
    }
    if (startedAt <= 0L) {
        errors.add("Valid start timestamp is required")
    }
    if (completedAt != null && completedAt < startedAt) {
        errors.add("Completion timestamp cannot precede start timestamp")
    }
    if (completedAt != null && disposition == null) {
        errors.add("Completed encounter requires a disposition")
    }
    return errors
}

fun TriageEncounter.isValid(): Boolean = validationErrors().isEmpty()

data class TriageEvaluationResult(
    val redFlagTriggered: Boolean,
    val triggeredRedFlags: List<TriageQuestion>,
    val uncertainQuestions: List<TriageQuestion>,
    val unansweredRequiredQuestions: List<TriageQuestion>,
    val canCompleteEncounter: Boolean,
    val findings: List<StructuredFinding>
)

object DeterministicTriageEvaluator {
    fun evaluate(
        questions: List<TriageQuestion>,
        answers: Map<Int, TriageAnswer>
    ): TriageEvaluationResult {
        val triggeredRedFlags = mutableListOf<TriageQuestion>()
        val uncertainQuestions = mutableListOf<TriageQuestion>()
        val unansweredRequired = mutableListOf<TriageQuestion>()
        val findings = mutableListOf<StructuredFinding>()

        questions.forEachIndexed { index, q ->
            val ans = answers[index]
            if (ans == null) {
                if (q.required) {
                    unansweredRequired.add(q)
                }
            } else {
                when (ans) {
                    TriageAnswer.YES -> {
                        if (q.isRedFlag) {
                            triggeredRedFlags.add(q)
                            findings.add(
                                StructuredFinding(
                                    question = q.question,
                                    answer = ans,
                                    isRedFlag = true,
                                    isUncertain = false,
                                    detail = q.question
                                )
                            )
                        } else {
                            findings.add(
                                StructuredFinding(
                                    question = q.question,
                                    answer = ans,
                                    isRedFlag = false,
                                    isUncertain = false,
                                    detail = q.question
                                )
                            )
                        }
                    }
                    TriageAnswer.NO -> {
                        findings.add(
                            StructuredFinding(
                                question = q.question,
                                answer = ans,
                                isRedFlag = false,
                                isUncertain = false,
                                detail = q.question
                            )
                        )
                    }
                    TriageAnswer.UNCERTAIN -> {
                        if (q.isRedFlag) {
                            uncertainQuestions.add(q)
                        }
                        findings.add(
                            StructuredFinding(
                                question = q.question,
                                answer = ans,
                                isRedFlag = q.isRedFlag,
                                isUncertain = true,
                                detail = q.question
                            )
                        )
                    }
                }
            }
        }

        return TriageEvaluationResult(
            redFlagTriggered = triggeredRedFlags.isNotEmpty(),
            triggeredRedFlags = triggeredRedFlags,
            uncertainQuestions = uncertainQuestions,
            unansweredRequiredQuestions = unansweredRequired,
            canCompleteEncounter = unansweredRequired.isEmpty(),
            findings = findings
        )
    }
}
