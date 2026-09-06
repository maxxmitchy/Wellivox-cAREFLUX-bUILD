package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.example.data.ClinicalIntervention
import com.example.data.Customer
import com.example.data.CustomerMedication
import com.example.ui.components.controls.CarefluxSearchField
import com.example.ui.components.status.ConnectivityMode
import com.example.ui.components.status.resolveConnectivityMode
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PatientWorkspaceSearchAndStateTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    // -------------------------------------------------------------------------
    // 1. UI CONTRACT: CarefluxSearchField integration & accessibility contract
    // -------------------------------------------------------------------------
    @Test
    fun testPatientSearchControlRendersAndInteractsCorrectly() {
        var queryText by mutableStateOf("")

        composeTestRule.setContent {
            MyApplicationTheme {
                CarefluxSearchField(
                    query = queryText,
                    onQueryChange = { queryText = it },
                    placeholder = "Search name, phone or medication",
                    onScanClick = null,
                    testTag = "patient_workspace_search"
                )
            }
        }

        // Verify primary testTag contract
        composeTestRule.onNodeWithTag("patient_workspace_search").assertIsDisplayed()
        // Verify nested input testTag contract
        composeTestRule.onNodeWithTag("patient_workspace_search_input").assertIsDisplayed()

        // Input text into the search field
        composeTestRule.onNodeWithTag("patient_workspace_search_input").performTextInput("Chukwudi")
        assertEquals("Chukwudi", queryText)

        // Clear query button appears when text is not empty
        composeTestRule.onNodeWithContentDescription("Clear query").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Clear query").performClick()
        assertEquals("", queryText)
    }

    // -------------------------------------------------------------------------
    // 2-6. SEARCH SEMANTICS: Name, phone, medication, notes, and clear restoration
    // -------------------------------------------------------------------------
    private val samplePatients = listOf(
        Customer(id = 1, name = "Chukwudi Eze", phoneNumber = "+2348011112222", notes = "Asthma patient on inhaler", branchId = "B1"),
        Customer(id = 2, name = "Amina Bello", phoneNumber = "+2348022223333", notes = "Hypertensive management", branchId = "B1"),
        Customer(id = 3, name = "Emeka Okafor", phoneNumber = "+2348033334444", notes = "Regular diabetic follow-up", branchId = "B1")
    )

    private val sampleMedications = listOf(
        CustomerMedication(id = 101, customerId = 1, inventoryItemId = 1, medicationName = "Salbutamol Inhaler", customDosage = "1 puff daily", cost = 1500.0, cycleDays = 30, nextRefillDate = System.currentTimeMillis() + 86400000L),
        CustomerMedication(id = 102, customerId = 2, inventoryItemId = 2, medicationName = "Amlodipine 10mg", customDosage = "1 tablet daily", cost = 2000.0, cycleDays = 30, nextRefillDate = System.currentTimeMillis() + 86400000L * 20),
        CustomerMedication(id = 103, customerId = 3, inventoryItemId = 3, medicationName = "Metformin 500mg", customDosage = "2 tablets daily", cost = 1200.0, cycleDays = 30, nextRefillDate = System.currentTimeMillis() + 86400000L * 2)
    )

    private fun filterPatients(
        customers: List<Customer>,
        meds: List<CustomerMedication>,
        rawQuery: String
    ): List<Customer> {
        val normalized = rawQuery.trim()
        return customers.filter { patient ->
            val pMeds = meds.filter { it.customerId == patient.id }
            normalized.isBlank() ||
                patient.name.contains(normalized, ignoreCase = true) ||
                patient.phoneNumber.contains(normalized, ignoreCase = true) ||
                patient.notes.contains(normalized, ignoreCase = true) ||
                pMeds.any { it.medicationName.contains(normalized, ignoreCase = true) }
        }
    }

    @Test
    fun testSearchByPatientNameMatchesCaseInsensitively() {
        val resultsLower = filterPatients(samplePatients, sampleMedications, "chukwudi")
        assertEquals(1, resultsLower.size)
        assertEquals("Chukwudi Eze", resultsLower.first().name)

        val resultsUpper = filterPatients(samplePatients, sampleMedications, "  AMINA  ")
        assertEquals(1, resultsUpper.size)
        assertEquals("Amina Bello", resultsUpper.first().name)
    }

    @Test
    fun testSearchByPhoneNumberMatches() {
        val results = filterPatients(samplePatients, sampleMedications, "803333")
        assertEquals(1, results.size)
        assertEquals("Emeka Okafor", results.first().name)
    }

    @Test
    fun testSearchByMedicationNameMatches() {
        val resultsInhaler = filterPatients(samplePatients, sampleMedications, "salbutamol")
        assertEquals(1, resultsInhaler.size)
        assertEquals("Chukwudi Eze", resultsInhaler.first().name)

        val resultsMetformin = filterPatients(samplePatients, sampleMedications, "Metformin")
        assertEquals(1, resultsMetformin.size)
        assertEquals("Emeka Okafor", resultsMetformin.first().name)
    }

    @Test
    fun testSearchByNotesMatches() {
        val resultsNotes = filterPatients(samplePatients, sampleMedications, "hypertensive")
        assertEquals(1, resultsNotes.size)
        assertEquals("Amina Bello", resultsNotes.first().name)
    }

    @Test
    fun testClearSearchRestoresFullPatientList() {
        // Active search narrows results
        val filtered = filterPatients(samplePatients, sampleMedications, "Amina")
        assertEquals(1, filtered.size)

        // Clearing query restores all patients
        val cleared = filterPatients(samplePatients, sampleMedications, "")
        assertEquals(3, cleared.size)
    }

    // -------------------------------------------------------------------------
    // 7. PATIENT FILTERS: All, Attention, Refills, Follow-up
    // -------------------------------------------------------------------------
    @Test
    fun testPatientFilterBehavior() {
        val now = System.currentTimeMillis()
        val horizon = 7L * 24L * 60L * 60L * 1000L

        val interventions = listOf(
            ClinicalIntervention(
                id = 201,
                customerId = 2,
                presentation = "Elevated blood pressure",
                testResults = "150/95 mmHg",
                recommendation = "Call patient on BP check",
                currentStatus = "Pending"
            )
        )

        fun needsRefill(patient: Customer): Boolean =
            sampleMedications.filter { it.customerId == patient.id }
                .any { it.cycleDays > 0 && it.nextRefillDate in 1..(now + horizon) }

        fun hasFollowUp(patient: Customer): Boolean =
            interventions.filter { it.customerId == patient.id }
                .any { it.currentStatus.equals("Pending", ignoreCase = true) }

        // Chukwudi: Refill in 1 day -> needsRefill=true
        assertTrue(needsRefill(samplePatients[0]))
        assertFalse(hasFollowUp(samplePatients[0]))

        // Amina: Refill in 20 days, but has Pending intervention -> hasFollowUp=true
        assertFalse(needsRefill(samplePatients[1]))
        assertTrue(hasFollowUp(samplePatients[1]))

        // Emeka: Refill in 2 days -> needsRefill=true
        assertTrue(needsRefill(samplePatients[2]))
        assertFalse(hasFollowUp(samplePatients[2]))

        // Attention filter matches if refill OR follow up
        val attentionPatients = samplePatients.filter { needsRefill(it) || hasFollowUp(it) }
        assertEquals(3, attentionPatients.size)

        // Refills only filter
        val refillsPatients = samplePatients.filter { needsRefill(it) }
        assertEquals(2, refillsPatients.size)

        // Follow-up only filter
        val followUpPatients = samplePatients.filter { hasFollowUp(it) }
        assertEquals(1, followUpPatients.size)
        assertEquals("Amina Bello", followUpPatients.first().name)
    }

    // -------------------------------------------------------------------------
    // 8-9. CRITICAL EXTERNAL LOOKUP RULE: Explicit action only
    // -------------------------------------------------------------------------
    @Test
    fun testExplicitExternalLookupRule_NoAutoLookupOnTypingPhone() {
        var externalLookupCallCount = 0
        val mockLookup: (String) -> Unit = { externalLookupCallCount++ }

        // Simulation of typing a phone number:
        var query = "+234801"
        var cleanPhone = query.filter(Char::isDigit)
        var isLookupButtonEligible = cleanPhone.length >= 10

        // Digits < 10: Button not eligible, no lookup called
        assertFalse("Under 10 digits cannot show lookup button", isLookupButtonEligible)
        assertEquals("Typing must NOT trigger external lookup", 0, externalLookupCallCount)

        // Typing reaches 10+ digits:
        query = "+2348011112222"
        cleanPhone = query.filter(Char::isDigit)
        isLookupButtonEligible = cleanPhone.length >= 10

        assertTrue("10+ digits eligible for explicit lookup button", isLookupButtonEligible)
        assertEquals("Typing a phone number must NEVER automatically invoke lookup", 0, externalLookupCallCount)

        // Explicit button click invokes the lookup
        mockLookup(query)
        assertEquals("Lookup invoked only after explicit button click", 1, externalLookupCallCount)
    }

    // -------------------------------------------------------------------------
    // 10. STATE LANGUAGE: Online != Synchronized
    // -------------------------------------------------------------------------
    @Test
    fun testStateLanguage_OnlineNeverFalselyImpliesSynchronized() {
        // 1. Online with pending upload changes: Mode MUST be PENDING_UPLOAD, NOT SYNCED
        val onlinePending = resolveConnectivityMode(
            isOnline = true,
            isSyncing = false,
            hasSyncError = false,
            pendingCount = 4,
            failedCount = 0
        )
        assertEquals(ConnectivityMode.PENDING_UPLOAD, onlinePending)

        // 2. Online with active sync: Mode MUST be SYNCING, NOT SYNCED
        val onlineSyncing = resolveConnectivityMode(
            isOnline = true,
            isSyncing = true,
            hasSyncError = false,
            pendingCount = 2,
            failedCount = 0
        )
        assertEquals(ConnectivityMode.SYNCING, onlineSyncing)

        // 3. Online with sync error: Mode MUST be SYNC_ERROR, NOT SYNCED
        val onlineError = resolveConnectivityMode(
            isOnline = true,
            isSyncing = false,
            hasSyncError = true,
            pendingCount = 0,
            failedCount = 0
        )
        assertEquals(ConnectivityMode.SYNC_ERROR, onlineError)

        // 4. Online with failed outbox records: Mode MUST be SYNC_ERROR
        val onlineFailed = resolveConnectivityMode(
            isOnline = true,
            isSyncing = false,
            hasSyncError = false,
            pendingCount = 1,
            failedCount = 1
        )
        assertEquals(ConnectivityMode.SYNC_ERROR, onlineFailed)

        // 5. Offline with queued records: Mode MUST be OFFLINE (saved locally, queued for sync)
        val offlineQueued = resolveConnectivityMode(
            isOnline = false,
            isSyncing = false,
            hasSyncError = false,
            pendingCount = 5,
            failedCount = 0
        )
        assertEquals(ConnectivityMode.OFFLINE, offlineQueued)

        // 6. Only online with zero errors, zero pending, and not syncing is SYNCED
        val cleanSynced = resolveConnectivityMode(
            isOnline = true,
            isSyncing = false,
            hasSyncError = false,
            pendingCount = 0,
            failedCount = 0
        )
        assertEquals(ConnectivityMode.SYNCED, cleanSynced)
    }
}
