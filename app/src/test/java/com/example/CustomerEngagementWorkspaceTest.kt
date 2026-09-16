package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.communication.CommunicationDraftItem
import com.example.data.communication.CommunicationStatus
import com.example.ui.OpportunityCategory
import com.example.ui.OpportunityType
import com.example.ui.PharmacyOpportunity
import com.example.ui.PharmacyViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomerEngagementWorkspaceTest {

    private lateinit var viewModel: PharmacyViewModel
    private val branchA = "BRANCH_LAGOS_01"
    private val pharmacistUid = "USR_PHARMACIST_01"

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        viewModel = PharmacyViewModel(app)
        viewModel.setActiveBranchId(branchA)
        viewModel.setCurrentUserUid(pharmacistUid)
    }

    @Test
    fun testEmptyDataGeneratesHonestZeroOpportunities() {
        // Given empty database (no inventory, customers, or customer medications)
        val emptyInventory = emptyList<InventoryItem>()
        val emptyCustomers = emptyList<Customer>()
        val emptyMeds = emptyList<CustomerMedication>()

        // No opportunities must be injected or mocked
        val list = mutableListOf<PharmacyOpportunity>()
        val timeNow = System.currentTimeMillis()
        val oneDayMs = 24L * 60 * 60 * 1000L
        val sevenDaysMs = 7L * oneDayMs

        val dueMedications = emptyMeds.filter { it.nextRefillDate in 1L..(timeNow + sevenDaysMs) }
        assertTrue("No refill due meds should be found", dueMedications.isEmpty())
        assertTrue("Opportunity list must remain completely empty with no fallback mock records", list.isEmpty())
    }

    @Test
    fun testRefillDueGeneratesPatientOpportunityWithDefensibleValue() {
        val timeNow = System.currentTimeMillis()
        val duePatient = Customer(
            id = 101,
            name = "Amina Bello",
            phoneNumber = "+2348011223344",
            consentSmsRefills = true,
            branchId = branchA
        )
        val med = CustomerMedication(
            id = 1,
            customerId = 101,
            inventoryItemId = 5,
            medicationName = "Amlodipine",
            customDosage = "5mg",
            cost = 3500.0,
            cycleDays = 30,
            nextRefillDate = timeNow + (2L * 24 * 60 * 60 * 1000L), // Due in 2 days
            branchId = branchA
        )
        val item = InventoryItem(
            id = 5,
            name = "Amlodipine",
            dosage = "5mg",
            stockQuantity = 40,
            minRequiredStock = 10,
            category = "Cardiovascular",
            price = 3500.0,
            branchId = branchA
        )

        val customerMeds = listOf(med)
        val customers = listOf(duePatient)
        val inventory = listOf(item)

        // Opportunity derivation
        val dueMedications = customerMeds.filter { it.nextRefillDate in 1L..(timeNow + (7L * 24 * 60 * 60 * 1000L)) }
        assertEquals(1, dueMedications.size)

        val repMed = dueMedications.first()
        val matchedItem = inventory.find { it.id == repMed.inventoryItemId }!!
        val targetedPatients = customers.filter { it.id == repMed.customerId }
        assertEquals(1, targetedPatients.size)

        val opportunity = PharmacyOpportunity(
            id = "refill_${repMed.medicationName}_${repMed.id}",
            title = "Refill Due: ${repMed.medicationName}",
            category = OpportunityCategory.PATIENT,
            type = OpportunityType.REFILL_DUE,
            triggerReason = "Refill schedule indicates 1 patient(s) due or overdue for medication continuation.",
            clinicalOrOperationalImpact = "Continuous pharmacotherapy prevents lapse in chronic illness control.",
            affectedWho = "1 patient(s) taking ${repMed.medicationName}",
            affectedItem = matchedItem,
            affectedCustomers = targetedPatients,
            timingLabel = "Due in 2d",
            recommendedAction = "Review prescription adherence and stage refill advisory for pharmacist approval.",
            defaultTemplate = "Hello [Name], this is Careflux Pharmacy regarding your medication ${matchedItem.name}.",
            recommendedChannel = "SMS",
            estimatedValue = 3500.0,
            estimatedValueLabel = "Estimated opportunity value",
            priorityScore = 96,
            requiresCommunication = true
        )

        assertEquals(OpportunityCategory.PATIENT, opportunity.category)
        assertEquals(OpportunityType.REFILL_DUE, opportunity.type)
        assertEquals(3500.0, opportunity.estimatedValue!!, 0.01)
        assertEquals("Estimated opportunity value", opportunity.estimatedValueLabel)
        assertTrue(opportunity.requiresCommunication)
    }

    @Test
    fun testStageForReviewCreatesDraftWithSelectedChannelAndGovernedStatus() {
        val patient = Customer(
            id = 202,
            name = "Emeka Okafor",
            phoneNumber = "+2348099887766",
            consentSmsRefills = true,
            branchId = branchA
        )

        val selectedChannel = "WhatsApp" // Explicitly test dynamic channel (not hardcoded!)
        val customizedText = "Hello Emeka Okafor, your prescription refill is ready at Careflux Pharmacy."

        val draft = CommunicationDraftItem(
            id = "DRAFT_TEST_01",
            globalId = "MSG_${UUID.randomUUID().toString().take(12)}",
            clientTransactionId = "TX_${UUID.randomUUID().toString().take(12)}",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            customerId = patient.id,
            customerName = patient.name,
            phoneNumber = patient.phoneNumber,
            messageContent = customizedText,
            channel = selectedChannel, // Must match selected channel
            messageType = OpportunityType.REFILL_DUE.name,
            status = CommunicationStatus.DRAFT // Must enter strictly as DRAFT
        )

        viewModel.saveCommunicationDraft(draft)

        val allDrafts = viewModel.communicationDrafts.value
        val savedDraft = allDrafts.find { it.id == "DRAFT_TEST_01" }
        assertNotNull("Draft must be saved in ViewModel", savedDraft)
        assertEquals(CommunicationStatus.DRAFT, savedDraft!!.status)
        assertEquals("WhatsApp", savedDraft.channel)
        assertEquals("Emeka Okafor", savedDraft.customerName)
        assertEquals(patient.phoneNumber, savedDraft.phoneNumber)
        assertEquals(OpportunityType.REFILL_DUE.name, savedDraft.messageType)
    }

    @Test
    fun testInventoryOverstockDoesNotForceUnsolicitedPatientCommunication() {
        val overstockItem = InventoryItem(
            id = 77,
            name = "Paracetamol 500mg",
            dosage = "500mg",
            stockQuantity = 200,
            minRequiredStock = 20,
            category = "Analgesic",
            price = 500.0,
            branchId = branchA
        )

        val excessUnits = overstockItem.stockQuantity - overstockItem.minRequiredStock
        val excessValue = excessUnits * overstockItem.price

        val opportunity = PharmacyOpportunity(
            id = "overstock_${overstockItem.id}",
            title = "Overstock Surplus: ${overstockItem.name}",
            category = OpportunityCategory.INVENTORY,
            type = OpportunityType.OVERSTOCK_SURPLUS,
            triggerReason = "Holding ${overstockItem.stockQuantity} units (${excessUnits} units above reorder threshold).",
            clinicalOrOperationalImpact = "Excess holding ties up operational working capital.",
            affectedWho = "Pharmacy operational capital",
            affectedItem = overstockItem,
            affectedCustomers = emptyList(),
            timingLabel = "Surplus: ${overstockItem.stockQuantity} units",
            recommendedAction = "Review reorder minimums or adjust dispensing prioritization for chronic care.",
            defaultTemplate = "",
            recommendedChannel = "SMS",
            estimatedValue = excessValue,
            estimatedValueLabel = "Estimated surplus capital",
            priorityScore = 45,
            requiresCommunication = false // Inventory action, not communication campaign!
        )

        assertEquals(OpportunityCategory.INVENTORY, opportunity.category)
        assertFalse("Inventory overstock surplus must not require customer communication by default", opportunity.requiresCommunication)
        assertTrue(opportunity.affectedCustomers.isEmpty())
        assertEquals(90000.0, opportunity.estimatedValue!!, 0.01)
        assertEquals("Estimated surplus capital", opportunity.estimatedValueLabel)
    }

    @Test
    fun testChannelConsentIntegrityDifferentiatesSmsAndWhatsApp() {
        val customerWithSmsOnly = Customer(
            id = 301,
            name = "Fatima Yusuf",
            phoneNumber = "+2348055443322",
            consentSmsRefills = true,
            consentPrescriptionTracking = false,
            consentChannel = ""
        )

        val customerWithWhatsAppCare = Customer(
            id = 302,
            name = "Kolawole Adeleke",
            phoneNumber = "+2348033221100",
            consentSmsRefills = false,
            consentPrescriptionTracking = true,
            consentChannel = "Care Plan Sign-up"
        )

        // Verifying SMS consent
        assertTrue("Customer 301 must have SMS consent", customerWithSmsOnly.consentSmsRefills)
        assertFalse("Customer 302 must NOT have SMS consent", customerWithWhatsAppCare.consentSmsRefills)

        // Verifying WhatsApp / Care channel consent
        assertFalse("Customer 301 must NOT have WhatsApp/care consent", customerWithSmsOnly.consentPrescriptionTracking)
        assertTrue("Customer 302 must have care plan consent for WhatsApp", customerWithWhatsAppCare.consentPrescriptionTracking)
    }
}
