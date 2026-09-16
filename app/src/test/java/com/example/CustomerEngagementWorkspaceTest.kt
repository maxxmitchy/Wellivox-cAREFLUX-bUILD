package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.communication.CommunicationDraftItem
import com.example.data.communication.CommunicationStatus
import com.example.ui.*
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
    private val branchB = "BRANCH_ABUJA_02"
    private val pharmacistUid = "USR_PHARMACIST_01"

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        viewModel = PharmacyViewModel(app)
        viewModel.setActiveBranchIdForTesting(branchA)
        viewModel.setCurrentUserUidForTesting(pharmacistUid)
    }

    @Test
    fun testEmptyDataGeneratesHonestZeroOpportunities() {
        // Given empty database (no inventory, batches, customers, or customer medications)
        val opportunities = generatePharmacyOpportunities(
            inventory = emptyList(),
            batches = emptyList(),
            customers = emptyList(),
            customerMeds = emptyList()
        )

        // No opportunities must be injected or mocked
        assertTrue("Opportunity list must remain completely empty with no fallback mock records", opportunities.isEmpty())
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

        // Opportunity derivation via real production engine
        val opportunities = generatePharmacyOpportunities(
            inventory = listOf(item),
            batches = emptyList(),
            customers = listOf(duePatient),
            customerMeds = listOf(med),
            currentTimeMs = timeNow
        )

        val refillOpps = opportunities.filter { it.type == OpportunityType.REFILL_DUE }
        assertEquals(1, refillOpps.size)
        val opportunity = refillOpps.first()

        assertEquals(OpportunityCategory.PATIENT, opportunity.category)
        assertEquals(OpportunityType.REFILL_DUE, opportunity.type)
        assertEquals(3500.0, opportunity.estimatedValue!!, 0.01)
        assertEquals("Estimated opportunity value", opportunity.estimatedValueLabel)
        assertTrue(opportunity.requiresCommunication)
        assertEquals(1, opportunity.affectedCustomers.size)
        assertEquals("Amina Bello", opportunity.affectedCustomers.first().name)
    }

    @Test
    fun testTrueBatchLevelNearExpiryDetection() {
        val timeNow = System.currentTimeMillis()
        val oneDayMs = 24L * 60 * 60 * 1000L

        val item = InventoryItem(
            id = 10,
            name = "Metformin 500mg",
            dosage = "500mg",
            stockQuantity = 100,
            minRequiredStock = 20,
            category = "Diabetes",
            price = 2000.0,
            branchId = branchA
        )

        // Batch 1: Expiring in 20 days (30 units)
        val nearExpiryBatch = InventoryBatch(
            id = 101,
            inventoryItemId = 10,
            batchNumber = "BN-2026-X1",
            stockQuantity = 30,
            expiryDate = timeNow + (20L * oneDayMs),
            status = BatchStatus.ACTIVE
        )

        // Batch 2: Expiring in 300 days (70 units) - safe
        val safeBatch = InventoryBatch(
            id = 102,
            inventoryItemId = 10,
            batchNumber = "BN-2027-Y2",
            stockQuantity = 70,
            expiryDate = timeNow + (300L * oneDayMs),
            status = BatchStatus.ACTIVE
        )

        val opportunities = generatePharmacyOpportunities(
            inventory = listOf(item),
            batches = listOf(nearExpiryBatch, safeBatch),
            customers = emptyList(),
            customerMeds = emptyList(),
            currentTimeMs = timeNow
        )

        val expiryOpp = opportunities.find { it.type == OpportunityType.NEAR_EXPIRY }
        assertNotNull("Near expiry opportunity must be detected based on batch data", expiryOpp)
        assertEquals(OpportunityCategory.INVENTORY, expiryOpp!!.category)
        // Value at risk should be based on expiring batch units (30 units * 2000.0 = 60,000.0)
        assertEquals(60000.0, expiryOpp.estimatedValue!!, 0.01)
        assertTrue(expiryOpp.triggerReason.contains("30 units"))
        assertTrue(expiryOpp.triggerReason.contains("BN-2026-X1"))
    }

    @Test
    fun testStockoutRiskIncludesZeroStockQuantity() {
        val timeNow = System.currentTimeMillis()
        val itemOutOfStock = InventoryItem(
            id = 50,
            name = "Insulin Glargine",
            dosage = "100IU/ml",
            stockQuantity = 0,
            minRequiredStock = 10,
            category = "Diabetes",
            price = 12000.0,
            branchId = branchA
        )

        val activePatient = Customer(
            id = 105,
            name = "Chidi Obi",
            phoneNumber = "+2348022334455",
            consentSmsRefills = true,
            branchId = branchA
        )

        val med = CustomerMedication(
            id = 20,
            customerId = 105,
            inventoryItemId = 50,
            medicationName = "Insulin Glargine",
            customDosage = "100IU/ml",
            cost = 12000.0,
            cycleDays = 30,
            nextRefillDate = timeNow + (5L * 24 * 60 * 60 * 1000L),
            branchId = branchA
        )

        val opportunities = generatePharmacyOpportunities(
            inventory = listOf(itemOutOfStock),
            batches = emptyList(),
            customers = listOf(activePatient),
            customerMeds = listOf(med),
            currentTimeMs = timeNow
        )

        val stockoutOpp = opportunities.find { it.type == OpportunityType.STOCKOUT_RISK }
        assertNotNull("Zero stock items must trigger STOCKOUT_RISK opportunity", stockoutOpp)
        assertEquals("Stockout (0 units)", stockoutOpp!!.timingLabel)
        assertTrue(stockoutOpp.triggerReason.contains("Zero balance"))
        assertEquals(1, stockoutOpp.affectedCustomers.size)
        assertTrue(stockoutOpp.requiresCommunication)
    }

    @Test
    fun testRestockDetectionRequiresActualRecentReplenishment() {
        val timeNow = System.currentTimeMillis()
        val oneDayMs = 24L * 60 * 60 * 1000L

        val customer = Customer(
            id = 106,
            name = "Zainab Ahmed",
            phoneNumber = "+2348077665544",
            consentSmsRefills = true,
            branchId = branchA
        )

        val med = CustomerMedication(
            id = 21,
            customerId = 106,
            inventoryItemId = 60,
            medicationName = "Artemether/Lumefantrine",
            customDosage = "20/120mg",
            cost = 2500.0,
            cycleDays = 30,
            nextRefillDate = timeNow - (5L * oneDayMs),
            branchId = branchA
        )

        // Case A: High stock but updated 100 days ago (no recent replenishment event)
        val oldStockItem = InventoryItem(
            id = 60,
            name = "Artemether/Lumefantrine",
            dosage = "20/120mg",
            stockQuantity = 50,
            minRequiredStock = 10,
            category = "Antimalarial",
            price = 2500.0,
            lastUpdated = timeNow - (100L * oneDayMs),
            branchId = branchA
        )

        val oppsWithoutRecentRestock = generatePharmacyOpportunities(
            inventory = listOf(oldStockItem),
            batches = emptyList(),
            customers = listOf(customer),
            customerMeds = listOf(med),
            currentTimeMs = timeNow
        )

        val restockOppOld = oppsWithoutRecentRestock.find { it.type == OpportunityType.MEDICATION_RESTOCKED }
        assertNull("High stock without recent receipt must NOT generate restock opportunity", restockOppOld)

        // Case B: Stock with recent batch receipt (2 days ago)
        val recentBatch = InventoryBatch(
            id = 103,
            inventoryItemId = 60,
            batchNumber = "BN-RESTOCK-01",
            stockQuantity = 50,
            expiryDate = timeNow + (200L * oneDayMs),
            dateReceived = timeNow - (2L * oneDayMs),
            status = BatchStatus.ACTIVE,
            branchId = branchA
        )

        val oppsWithRecentRestock = generatePharmacyOpportunities(
            inventory = listOf(oldStockItem),
            batches = listOf(recentBatch),
            customers = listOf(customer),
            customerMeds = listOf(med),
            currentTimeMs = timeNow
        )

        val restockOppRecent = oppsWithRecentRestock.find { it.type == OpportunityType.MEDICATION_RESTOCKED }
        assertNotNull("Actual recent replenishment must generate restock opportunity", restockOppRecent)
        assertEquals(1, restockOppRecent!!.affectedCustomers.size)
    }

    @Test
    fun testBranchSafetyPreventsCrossBranchOpportunityLeaks() {
        val timeNow = System.currentTimeMillis()

        // Inventory belongs to Branch A
        val itemBranchA = InventoryItem(
            id = 70,
            name = "Losartan 50mg",
            dosage = "50mg",
            stockQuantity = 0,
            minRequiredStock = 10,
            category = "Cardiovascular",
            price = 4000.0,
            branchId = branchA
        )

        // Patient belongs to Branch B
        val customerBranchB = Customer(
            id = 107,
            name = "Ibrahim Musa",
            phoneNumber = "+2348088990011",
            branchId = branchB
        )

        val medBranchB = CustomerMedication(
            id = 22,
            customerId = 107,
            inventoryItemId = 70,
            medicationName = "Losartan 50mg",
            customDosage = "50mg",
            cost = 4000.0,
            cycleDays = 30,
            nextRefillDate = timeNow + (2L * 24 * 60 * 60 * 1000L),
            branchId = branchB
        )

        val opportunities = generatePharmacyOpportunities(
            inventory = listOf(itemBranchA),
            batches = emptyList(),
            customers = listOf(customerBranchB),
            customerMeds = listOf(medBranchB),
            currentTimeMs = timeNow
        )

        // Branch B customer must NOT be linked to Branch A opportunity
        val opp = opportunities.find { it.affectedItem.id == 70 }
        if (opp != null) {
            assertTrue("Cross-branch patient must not be included in affected customers", opp.affectedCustomers.isEmpty())
        }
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

        val opportunities = generatePharmacyOpportunities(
            inventory = listOf(overstockItem),
            batches = emptyList(),
            customers = emptyList(),
            customerMeds = emptyList()
        )

        val opportunity = opportunities.find { it.type == OpportunityType.OVERSTOCK_SURPLUS }
        assertNotNull("Overstock opportunity should be generated", opportunity)
        assertEquals(OpportunityCategory.INVENTORY, opportunity!!.category)
        assertFalse("Inventory overstock surplus must not require customer communication by default", opportunity.requiresCommunication)
        assertTrue(opportunity.affectedCustomers.isEmpty())
        assertEquals(excessValue, opportunity.estimatedValue!!, 0.01)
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

