package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.ui.PatientWorkspaceScreen
import com.example.ui.PharmacyViewModel
import com.example.ui.components.status.ConnectivityMode
import com.example.ui.components.status.resolveConnectivityMode
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * Production-level tests verifying UI/UX Phase B Slice 3:
 * Unified Search + Workspace State Language for Patient Workspace.
 *
 * Exercises the real composables and production state resolution directly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [34])
class PatientWorkspaceSearchAndStateTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var viewModel: PharmacyViewModel

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        database = PharmacyDatabase.getDatabase(context as Application)
        dao = database.pharmacyDao()
        runBlocking {
            dao.clearAllData()
            dao.clearSyncOutbox()
        }
        viewModel = PharmacyViewModel(context as Application)
    }

    @After
    fun tearDown() {
        runBlocking {
            dao.clearAllData()
            dao.clearSyncOutbox()
        }
    }

    @Test
    fun carefluxSearchFieldRendersWithCorrectTagsAndInputContract() {
        composeTestRule.setContent {
            MyApplicationTheme {
                PatientWorkspaceScreen(
                    customers = emptyList(),
                    customerMeds = emptyList(),
                    inventoryMeds = emptyList(),
                    clinicalInterventions = emptyList(),
                    onAddNewCustomerClick = {},
                    onEditCustomerClick = {},
                    onDeleteCustomer = {},
                    onAddPrescriptionClick = {},
                    onDeletePrescription = {},
                    onAddInterventionClick = {},
                    viewModel = viewModel,
                    context = context
                )
            }
        }
        composeTestRule.waitForIdle()

        // Canonical container testTag and nested input tag from CarefluxSearchField
        composeTestRule.onNodeWithTag("patient_workspace_search").assertExists()
        composeTestRule.onNodeWithTag("patient_workspace_search_input").assertExists()

        // Overview metrics card was removed
        composeTestRule.onNodeWithTag("patient_workspace_overview").assertDoesNotExist()
    }

    @Test
    fun userCanTypeAndClearSearchQueryInPatientWorkspace() {
        val patientA = Customer(id = 1, name = "Amara Okonkwo", phoneNumber = "08012345678", notes = "Hypertensive")
        val patientB = Customer(id = 2, name = "Chinedu Eze", phoneNumber = "07098765432", notes = "Asthmatic")

        composeTestRule.setContent {
            MyApplicationTheme {
                PatientWorkspaceScreen(
                    customers = listOf(patientA, patientB),
                    customerMeds = emptyList(),
                    inventoryMeds = emptyList(),
                    clinicalInterventions = emptyList(),
                    onAddNewCustomerClick = {},
                    onEditCustomerClick = {},
                    onDeleteCustomer = {},
                    onAddPrescriptionClick = {},
                    onDeletePrescription = {},
                    onAddInterventionClick = {},
                    viewModel = viewModel,
                    context = context
                )
            }
        }
        composeTestRule.waitForIdle()
        
        // Both displayed initially
        composeTestRule.onNodeWithTag("patient_card_1").assertExists()
        composeTestRule.onNodeWithTag("patient_card_2").assertExists()

        // Type query into search field
        composeTestRule.onNodeWithTag("patient_workspace_search_input").performTextInput("Amara")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("patient_card_1").assertExists()
        composeTestRule.onNodeWithTag("patient_card_2").assertDoesNotExist()

        // Clear query via trailing clear button provided by CarefluxSearchField
        composeTestRule.onNodeWithTag("patient_workspace_search_clear").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("patient_card_1").assertExists()
        composeTestRule.onNodeWithTag("patient_card_2").assertExists()
    }

    @Test
    fun searchesByNamePhoneMedicationAndNotesCaseInsensitively() {
        val patient1 = Customer(id = 10, name = "Folake Adebayo", phoneNumber = "08123450001", notes = "Known penicillin allergy")
        val patient2 = Customer(id = 20, name = "Emeka Nwosu", phoneNumber = "08199998888", notes = "Routine diabetic check")
        val patient3 = Customer(id = 30, name = "Zainab Bello", phoneNumber = "09055554444", notes = "No complications")

        val medForZainab = CustomerMedication(
            id = 101,
            customerId = 30,
            inventoryItemId = 501,
            medicationName = "Metformin 500mg",
            customDosage = "500mg daily",
            cost = 1500.0,
            cycleDays = 30,
            nextRefillDate = System.currentTimeMillis() + 86400000L
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                PatientWorkspaceScreen(
                    customers = listOf(patient1, patient2, patient3),
                    customerMeds = listOf(medForZainab),
                    inventoryMeds = emptyList(),
                    clinicalInterventions = emptyList(),
                    onAddNewCustomerClick = {},
                    onEditCustomerClick = {},
                    onDeleteCustomer = {},
                    onAddPrescriptionClick = {},
                    onDeletePrescription = {},
                    onAddInterventionClick = {},
                    viewModel = viewModel,
                    context = context
                )
            }
        }
        composeTestRule.waitForIdle()

        // 1. Name search (case-insensitive)
        composeTestRule.onNodeWithTag("patient_workspace_search_input").performTextInput("folake")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("patient_card_10").assertExists()
        composeTestRule.onNodeWithTag("patient_card_20").assertDoesNotExist()
        composeTestRule.onNodeWithTag("patient_card_30").assertDoesNotExist()

        // Clear
        composeTestRule.onNodeWithTag("patient_workspace_search_clear").performClick()
        composeTestRule.waitForIdle()

        // 2. Phone search
        composeTestRule.onNodeWithTag("patient_workspace_search_input").performTextInput("99998888")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("patient_card_20").assertExists()
        composeTestRule.onNodeWithTag("patient_card_10").assertDoesNotExist()
        composeTestRule.onNodeWithTag("patient_card_30").assertDoesNotExist()

        // Clear
        composeTestRule.onNodeWithTag("patient_workspace_search_clear").performClick()
        composeTestRule.waitForIdle()

        // 3. Notes search ("penicillin")
        composeTestRule.onNodeWithTag("patient_workspace_search_input").performTextInput("PENICILLIN")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("patient_card_10").assertExists()
        composeTestRule.onNodeWithTag("patient_card_20").assertDoesNotExist()
        composeTestRule.onNodeWithTag("patient_card_30").assertDoesNotExist()

        // Clear
        composeTestRule.onNodeWithTag("patient_workspace_search_clear").performClick()
        composeTestRule.waitForIdle()

        // 4. Medication name search ("Metformin")
        composeTestRule.onNodeWithTag("patient_workspace_search_input").performTextInput("metformin")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("patient_card_30").assertExists()
        composeTestRule.onNodeWithTag("patient_card_10").assertDoesNotExist()
        composeTestRule.onNodeWithTag("patient_card_20").assertDoesNotExist()
    }

    @Test
    fun filterChipsAndSearchInteractCorrectly() {
        val now = System.currentTimeMillis()
        val patientRefill = Customer(id = 1, name = "Adaora Obi", phoneNumber = "08011112222", age = 28, gender = "Male")
        val patientFollowUp = Customer(id = 2, name = "Ibrahim Musa", phoneNumber = "08033334444")
        val patientNeither = Customer(id = 3, name = "Kemi Balogun", phoneNumber = "08055556666")

        val urgentMed = CustomerMedication(
            id = 201,
            customerId = 1,
            inventoryItemId = 502,
            medicationName = "Amlodipine 5mg",
            customDosage = "5mg",
            cost = 2000.0,
            cycleDays = 30,
            nextRefillDate = now + (2L * 24L * 60L * 60L * 1000L) // within 7-day horizon
        )

        val pendingIntervention = ClinicalIntervention(
            id = 301,
            customerId = 2,
            branchId = "TEST_BRANCH",
            interventionType = "Blood Pressure Check",
            presentation = "High BP reading",
            testResults = "BP 160/100",
            recommendation = "Follow up in 3 days",
            actionTaken = "Lifestyle counseling",
            currentStatus = "Pending",
            dateAdded = now
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                PatientWorkspaceScreen(
                    customers = listOf(patientRefill, patientFollowUp, patientNeither),
                    customerMeds = listOf(urgentMed),
                    inventoryMeds = emptyList(),
                    clinicalInterventions = listOf(pendingIntervention),
                    onAddNewCustomerClick = {},
                    onEditCustomerClick = {},
                    onDeleteCustomer = {},
                    onAddPrescriptionClick = {},
                    onDeletePrescription = {},
                    onAddInterventionClick = {},
                    viewModel = viewModel,
                    context = context
                )
            }
        }
        composeTestRule.waitForIdle()

        // All 3 displayed on ALL filter; demographics are a single line and work banners are conditional.
        composeTestRule.onNodeWithTag("patient_card_1").assertExists()
        composeTestRule.onNodeWithTag("patient_card_2").assertExists()
        composeTestRule.onNodeWithTag("patient_card_3").assertExists()
        composeTestRule.onNodeWithTag("patient_filter_attention").assertDoesNotExist()
        composeTestRule.onNodeWithTag("patient_demographics_1").assertTextEquals("28 yrs · Male · 1 medication")
        composeTestRule.onNodeWithTag("patient_refill_banner_1").assertExists()
        composeTestRule.onNodeWithTag("patient_followup_banner_2").assertExists()
        composeTestRule.onNodeWithTag("patient_card_primary_action_2").assertTextContains("Start follow-up")
        composeTestRule.onNodeWithTag("patient_refill_banner_3").assertDoesNotExist()
        composeTestRule.onNodeWithTag("patient_followup_banner_3").assertDoesNotExist()

        // Filter by REFILLS
        composeTestRule.onNodeWithTag("patient_filter_refills").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("patient_refill_201").assertExists()
        composeTestRule.onNodeWithTag("patient_card_1").assertDoesNotExist()
        composeTestRule.onNodeWithTag("patient_card_2").assertDoesNotExist()
        composeTestRule.onNodeWithTag("patient_card_3").assertDoesNotExist()
        composeTestRule.onNodeWithText("Medication refills").assertExists()
        composeTestRule.onNodeWithTag("refill_status_soon").assertExists()

        // Filter by FOLLOW_UP
        composeTestRule.onNodeWithTag("patient_filter_followups").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("patient_card_2").assertExists()
        composeTestRule.onNodeWithTag("patient_card_1").assertDoesNotExist()
        composeTestRule.onNodeWithTag("patient_card_3").assertDoesNotExist()

        // Attention is intentionally removed; All remains the unified patient list.
        composeTestRule.onNodeWithTag("patient_filter_all").assertExists()

        // Search the unified list independently of the Follow-ups filter.
        composeTestRule.onNodeWithTag("patient_filter_all").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("patient_workspace_search_input").performTextInput("Adaora")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("patient_card_1").assertExists()
        composeTestRule.onNodeWithTag("patient_card_2").assertDoesNotExist()
    }

    @Test
    fun patientDetailSheetRendersApprovedSectionsAndKeepsExistingActions() {
        val patient = Customer(id = 51, name = "Mbachu Emmanuel", phoneNumber = "+234703968931", age = 28, gender = "Male")
        val medication = CustomerMedication(
            id = 501,
            customerId = 51,
            inventoryItemId = 900,
            medicationName = "Nucard (valsartan) 160 mg",
            customDosage = "1 tablet daily",
            cost = 0.0,
            cycleDays = 30,
            nextRefillDate = System.currentTimeMillis() - 9L * 86_400_000L
        )
        val intervention = ClinicalIntervention(
            id = 601,
            customerId = 51,
            branchId = "TEST_BRANCH",
            interventionType = "Blood pressure review",
            presentation = "Review blood pressure response",
            testResults = "",
            recommendation = "",
            currentStatus = "Pending",
            dateAdded = System.currentTimeMillis()
        )
        composeTestRule.setContent {
            MyApplicationTheme {
                PatientWorkspaceScreen(
                    customers = listOf(patient),
                    customerMeds = listOf(medication),
                    inventoryMeds = emptyList(),
                    clinicalInterventions = listOf(intervention),
                    onAddNewCustomerClick = {},
                    onEditCustomerClick = {},
                    onDeleteCustomer = {},
                    onAddPrescriptionClick = {},
                    onDeletePrescription = {},
                    onAddInterventionClick = {},
                    onMessagePatient = {},
                    viewModel = viewModel,
                    context = context
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("patient_open_51").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("patient_detail_sheet").assertExists()
        composeTestRule.onNodeWithTag("patient_detail_refill_status").assertExists()
        composeTestRule.onNodeWithTag("patient_detail_followup_status").assertExists()
        composeTestRule.onNodeWithTag("patient_detail_medication_count").assertTextContains("1 medication")
        composeTestRule.onNodeWithTag("patient_detail_medication_501").assertExists()
        composeTestRule.onNodeWithTag("patient_detail_record_care").assertDoesNotExist()
        composeTestRule.onNodeWithTag("patient_detail_quick_medication").assertExists()
        composeTestRule.onNodeWithTag("patient_detail_quick_record_care").assertExists()
        composeTestRule.onNodeWithTag("patient_detail_message").assertExists()
        composeTestRule.onNodeWithTag("patient_detail_edit").assertExists()
        composeTestRule.onNodeWithTag("patient_detail_delete").assertExists()
    }

    @Test
    fun refillQueueShowsOneCardPerMedicationAndViewPatientOpensExistingRecord() {
        val now = System.currentTimeMillis()
        val patient = Customer(id = 41, name = "Ngozi Eze", phoneNumber = "08040000041")
        val overdue = CustomerMedication(
            id = 401, customerId = 41, inventoryItemId = 0,
            medicationName = "Amlodipine 5mg", customDosage = "1 tablet daily",
            cost = 1000.0, cycleDays = 30, nextRefillDate = now - 86400000L
        )
        val dueToday = CustomerMedication(
            id = 402, customerId = 41, inventoryItemId = 0,
            medicationName = "Metformin 500mg", customDosage = "1 tablet twice daily",
            cost = 1500.0, cycleDays = 30, nextRefillDate = now
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                PatientWorkspaceScreen(
                    customers = listOf(patient),
                    customerMeds = listOf(overdue, dueToday),
                    inventoryMeds = emptyList(),
                    clinicalInterventions = emptyList(),
                    initialSubTab = "refills",
                    onAddNewCustomerClick = {},
                    onEditCustomerClick = {},
                    onDeleteCustomer = {},
                    onAddPrescriptionClick = {},
                    onDeletePrescription = {},
                    onAddInterventionClick = {},
                    viewModel = viewModel,
                    context = context
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("patient_refill_401").assertExists()
        composeTestRule.onNodeWithTag("patient_refill_402").assertExists()
        composeTestRule.onNodeWithTag("patient_card_41").assertDoesNotExist()
        composeTestRule.onNodeWithTag("refill_status_overdue").assertExists()
        composeTestRule.onNodeWithTag("refill_status_today").assertExists()

        composeTestRule.onNodeWithTag("refill_status_overdue").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("patient_refill_401").assertExists()
        composeTestRule.onNodeWithTag("patient_refill_402").assertDoesNotExist()

        composeTestRule.onNodeWithTag("refill_status_all").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("patient_refill_401").assertExists()
        composeTestRule.onNodeWithTag("patient_refill_402").assertExists()

        composeTestRule.onNodeWithTag("patient_refill_view_402").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("patient_detail_sheet").assertExists()
        composeTestRule.onNode(
            hasText("Ngozi Eze") and hasAnyAncestor(hasTestTag("patient_detail_sheet"))
        ).assertExists()
    }

    @Test
    fun distinguishesEmptyWorkspaceFromNoSearchResultsAndFilterNoResults() {
        // Case 1: Empty workspace (0 patients)
        composeTestRule.setContent {
            MyApplicationTheme {
                PatientWorkspaceScreen(
                    customers = emptyList(),
                    customerMeds = emptyList(),
                    inventoryMeds = emptyList(),
                    clinicalInterventions = emptyList(),
                    onAddNewCustomerClick = {},
                    onEditCustomerClick = {},
                    onDeleteCustomer = {},
                    onAddPrescriptionClick = {},
                    onDeletePrescription = {},
                    onAddInterventionClick = {},
                    viewModel = viewModel,
                    context = context
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("No patients yet").assertExists()
        composeTestRule.onNodeWithText("Add your first patient to manage medicines, refills and clinical follow-ups.").assertExists()
    }

    @Test
    fun distinguishesNoMatchingPatientsFromEmptyWorkspace() {
        val patient = Customer(id = 1, name = "Olumide Bakare", phoneNumber = "08022223333")

        composeTestRule.setContent {
            MyApplicationTheme {
                PatientWorkspaceScreen(
                    customers = listOf(patient),
                    customerMeds = emptyList(),
                    inventoryMeds = emptyList(),
                    clinicalInterventions = emptyList(),
                    onAddNewCustomerClick = {},
                    onEditCustomerClick = {},
                    onDeleteCustomer = {},
                    onAddPrescriptionClick = {},
                    onDeletePrescription = {},
                    onAddInterventionClick = {},
                    viewModel = viewModel,
                    context = context
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("patient_workspace_search_input").performTextInput("NonExistentPatientXYZ")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("No matching patients").assertExists()
        composeTestRule.onNodeWithText("Try another name, phone number or medication.").assertExists()
        composeTestRule.onNodeWithText("No patients yet").assertDoesNotExist()

        // Clear filters button works
        composeTestRule.onNodeWithText("Clear filters").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("patient_card_1").assertExists()
    }

    @Test
    fun externalLookupRemainsExplicitAndTypingPhoneAloneDoesNotTriggerLookup() {
        composeTestRule.setContent {
            MyApplicationTheme {
                PatientWorkspaceScreen(
                    customers = emptyList(),
                    customerMeds = emptyList(),
                    inventoryMeds = emptyList(),
                    clinicalInterventions = emptyList(),
                    onAddNewCustomerClick = {},
                    onEditCustomerClick = {},
                    onDeleteCustomer = {},
                    onAddPrescriptionClick = {},
                    onDeletePrescription = {},
                    onAddInterventionClick = {},
                    viewModel = viewModel,
                    context = context
                )
            }
        }
        composeTestRule.waitForIdle()

        // External lookup button not displayed with short phone or normal query
        composeTestRule.onNodeWithTag("explicit_external_lookup_button").assertDoesNotExist()

        // Type 10+ digits phone number
        composeTestRule.onNodeWithTag("patient_workspace_search_input").performTextInput("08012345678")
        composeTestRule.waitForIdle()

        // Button appears as an explicit action affordance
        composeTestRule.onNodeWithTag("explicit_external_lookup_button").assertExists()

        // ViewModel lookup state remains Idle (typing does NOT auto-invoke remote lookup)
        assertEquals(PharmacyViewModel.ExternalLookupStatus.Idle, viewModel.externalLookupState.value)
    }

    @Test
    fun truthfulConnectivityLanguageEnsuresOnlineIsNotFalselyResolvedAsSynced() {
        // 1. Online with 0 pending and no error -> SYNCED
        val stateSynced = resolveConnectivityMode(isOnline = true, isSyncing = false, hasSyncError = false, pendingCount = 0, failedCount = 0)
        assertEquals(ConnectivityMode.SYNCED, stateSynced)

        // 2. Online with pending records -> PENDING_UPLOAD (never falsely SYNCED)
        val statePending = resolveConnectivityMode(isOnline = true, isSyncing = false, hasSyncError = false, pendingCount = 3, failedCount = 0)
        assertEquals(ConnectivityMode.PENDING_UPLOAD, statePending)
        assertNotEquals(ConnectivityMode.SYNCED, statePending)

        // 3. Online with active sync -> SYNCING (never falsely SYNCED)
        val stateSyncing = resolveConnectivityMode(isOnline = true, isSyncing = true, hasSyncError = false, pendingCount = 2, failedCount = 0)
        assertEquals(ConnectivityMode.SYNCING, stateSyncing)
        assertNotEquals(ConnectivityMode.SYNCED, stateSyncing)

        // 4. Online with failed records -> SYNC_ERROR (never falsely SYNCED)
        val stateFailed = resolveConnectivityMode(isOnline = true, isSyncing = false, hasSyncError = false, pendingCount = 1, failedCount = 1)
        assertEquals(ConnectivityMode.SYNC_ERROR, stateFailed)
        assertNotEquals(ConnectivityMode.SYNCED, stateFailed)

        // 5. Offline -> OFFLINE (regardless of pending count)
        val stateOfflineWithPending = resolveConnectivityMode(isOnline = false, isSyncing = false, hasSyncError = false, pendingCount = 5, failedCount = 0)
        assertEquals(ConnectivityMode.OFFLINE, stateOfflineWithPending)
    }
}
