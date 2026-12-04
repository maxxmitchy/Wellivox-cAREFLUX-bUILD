package com.example

import com.example.data.Customer
import com.example.data.CustomerMedication
import com.example.ui.PatientIntelligenceParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PatientIntelligenceParserSafetyTest {
    @Test
    fun patientNameNeverSeedsClinicalDiagnosesOrSensitiveStatus() {
        listOf("Uzoma Example", "Celestine Example", "Ordinary Patient").forEachIndexed { index, name ->
            val profile = PatientIntelligenceParser.parse(
                Customer(name = name, phoneNumber = "0800000000$index"),
                emptyList()
            )

            assertTrue(profile.diagnoses.isEmpty())
            assertTrue(profile.activeProblems.isEmpty())
            assertTrue(profile.clinicalAlerts.isEmpty())
            assertTrue(profile.labTimeline.hemoglobin.isEmpty())
            assertTrue(profile.labTimeline.platelets.isEmpty())
            assertTrue(profile.vitalSignsTimeline.isEmpty())
            assertEquals("Not assessed", profile.hivDetails.status)
            assertEquals("Not recorded", profile.dialysisDetails.frequency)
            assertEquals("Not recorded", profile.baseline.dialysis)
            assertEquals("Not recorded", profile.baseline.residualUrine)
        }
    }

    @Test
    fun medicationNamesDoNotBecomeDiagnosesOrClinicalAlerts() {
        val medication = CustomerMedication(
            customerId = 1,
            inventoryItemId = 0,
            medicationName = "Metformin",
            customDosage = "500 mg",
            cost = 0.0,
            cycleDays = 30,
            nextRefillDate = 0L,
            dateAdded = 1_700_000_000_000L
        )

        val profile = PatientIntelligenceParser.parse(
            Customer(name = "Patient With Medication", phoneNumber = "08000000000"),
            listOf(medication)
        )

        assertTrue(profile.diagnoses.isEmpty())
        assertTrue(profile.activeProblems.isEmpty())
        assertTrue(profile.clinicalAlerts.isEmpty())
        assertEquals(1, profile.medicationTimeline.size)
        assertTrue(profile.medicationTimeline.single().event.contains("Recorded medication: Metformin"))
    }
}
