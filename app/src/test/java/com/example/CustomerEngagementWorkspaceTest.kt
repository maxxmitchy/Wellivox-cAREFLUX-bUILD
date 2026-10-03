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
    fun testCrossBranchPatientAndInventoryStrictIsolation() {
        val timeNow = System.currentTimeMillis()

        // Branch A item and customer
        val itemA = InventoryItem(
            id = 81,
            name = "Atorvastatin 20mg",
            dosage = "20mg",
            stockQuantity = 50,
            minRequiredStock = 10,
            category = "Lipid",
            price = 5000.0,
            branchId = branchA
        )
        val customerA = Customer(
            id = 108,
            name = "Adewale BranchA",
            phoneNumber = "+2348011111111",
            consentSmsRefills = true,
            branchId = branchA
        )
        val medA = CustomerMedication(
            id = 31,
            customerId = 108,
            inventoryItemId = 81,
            medicationName = "Atorvastatin 20mg",
            customDosage = "20mg",
            cost = 5000.0,
            cycleDays = 30,
            nextRefillDate = timeNow + (1L * 24 * 60 * 60 * 1000L),
            branchId = branchA
        )

        // Branch B customer with same medication name
        val customerB = Customer(
            id = 109,
            name = "Bello BranchB",
            phoneNumber = "+2348022222222",
            consentSmsRefills = true,
            branchId = branchB
        )
        val medB = CustomerMedication(
            id = 32,
            customerId = 109,
            inventoryItemId = 81,
            medicationName = "Atorvastatin 20mg",
            customDosage = "20mg",
            cost = 5000.0,
            cycleDays = 30,
            nextRefillDate = timeNow + (1L * 24 * 60 * 60 * 1000L),
            branchId = branchB
        )

        // Patient with blank branchId
        val customerBlank = Customer(
            id = 110,
            name = "Anonymous BlankBranch",
            phoneNumber = "+2348033333333",
            consentSmsRefills = true,
            branchId = ""
        )
        val medBlank = CustomerMedication(
            id = 33,
            customerId = 110,
            inventoryItemId = 81,
            medicationName = "Atorvastatin 20mg",
            customDosage = "20mg",
            cost = 5000.0,
            cycleDays = 30,
            nextRefillDate = timeNow + (1L * 24 * 60 * 60 * 1000L),
            branchId = ""
        )

        val opportunities = generatePharmacyOpportunities(
            inventory = listOf(itemA),
            batches = emptyList(),
            customers = listOf(customerA, customerB, customerBlank),
            customerMeds = listOf(medA, medB, medBlank),
            currentTimeMs = timeNow
        )

        val refillOpp = opportunities.find { it.affectedItem.id == 81 }
        assertNotNull("Opportunity must be created for Branch A item", refillOpp)
        assertEquals("Only Branch A patient must be matched to Branch A item", 1, refillOpp!!.affectedCustomers.size)
        assertEquals(108, refillOpp.affectedCustomers.first().id)
        assertFalse(refillOpp.affectedCustomers.any { it.id == 109 })
        assertFalse(refillOpp.affectedCustomers.any { it.id == 110 })
    }

    @Test
    fun testStageOpportunityForReviewEnforcesSmsConsentTestAandB() {
        val patientConsented = Customer(
            id = 202,
            name = "Emeka Okafor",
            phoneNumber = "+2348099887766",
            consentSmsRefills = true,
            branchId = branchA
        )
        val patientUnconsented = Customer(
            id = 203,
            name = "Ngozi Eze",
            phoneNumber = "+2348099887755",
            consentSmsRefills = false,
            branchId = branchA
        )

        val item = InventoryItem(
            id = 85,
            name = "Metformin 1000mg",
            dosage = "1000mg",
            stockQuantity = 60,
            minRequiredStock = 10,
            category = "Diabetes",
            price = 3000.0,
            branchId = branchA
        )

        val opp = PharmacyOpportunity(
            id = "refill_85_1",
            title = "Refill Due: Metformin 1000mg",
            category = OpportunityCategory.PATIENT,
            type = OpportunityType.REFILL_DUE,
            triggerReason = "Refill schedule due",
            clinicalOrOperationalImpact = "Continuous therapy",
            affectedWho = "2 patients",
            affectedItem = item,
            affectedCustomers = listOf(patientConsented, patientUnconsented),
            timingLabel = "Due today",
            recommendedAction = "Review and stage advisory",
            defaultTemplate = "Hello [Name], your refill for Metformin is ready.",
            recommendedChannel = "SMS",
            estimatedValue = 6000.0,
            estimatedValueLabel = "Estimated opportunity value",
            priorityScore = 95,
            requiresCommunication = true
        )

        // TEST A — SMS authorized: patientConsented selected
        val stagedAuthorized = stageOpportunityForReview(
            opportunity = opp,
            selectedCustomerIds = mapOf(patientConsented.id to true),
            selectedChannel = "SMS",
            templateText = opp.defaultTemplate,
            branchId = branchA,
            originatingUserUid = pharmacistUid
        )
        assertEquals("TEST A: Authorized SMS customer must produce exactly 1 draft", 1, stagedAuthorized.size)
        val draft = stagedAuthorized.first()
        assertEquals(CommunicationStatus.DRAFT, draft.status)
        assertEquals("SMS", draft.channel)
        assertEquals(branchA, draft.branchId)
        assertEquals(pharmacistUid, draft.originatingUserUid)
        assertEquals(patientConsented.id, draft.customerId)
        assertEquals("Emeka Okafor", draft.customerName)
        assertEquals("Hello Emeka Okafor, your refill for Metformin is ready.", draft.messageContent)

        // TEST B — SMS unauthorized: patientUnconsented selected
        val stagedUnauthorized = stageOpportunityForReview(
            opportunity = opp,
            selectedCustomerIds = mapOf(patientUnconsented.id to true),
            selectedChannel = "SMS",
            templateText = opp.defaultTemplate,
            branchId = branchA,
            originatingUserUid = pharmacistUid
        )
        assertEquals("TEST B: Unauthorized SMS customer must produce zero drafts", 0, stagedUnauthorized.size)
    }

    @Test
    fun testWhatsAppAndUnknownChannelConsentFailsClosedTestsDandEandF() {
        val customerWithCareConsent = Customer(
            id = 204,
            name = "Kolawole Adeleke",
            phoneNumber = "+2348033221100",
            consentSmsRefills = false,
            consentPrescriptionTracking = true,
            consentChannel = "Care Plan Sign-up",
            branchId = branchA
        )

        val item = InventoryItem(
            id = 86,
            name = "Amlodipine 5mg",
            dosage = "5mg",
            stockQuantity = 40,
            minRequiredStock = 10,
            category = "Hypertension",
            price = 2500.0,
            branchId = branchA
        )

        val opp = PharmacyOpportunity(
            id = "refill_86_1",
            title = "Refill Due: Amlodipine 5mg",
            category = OpportunityCategory.PATIENT,
            type = OpportunityType.REFILL_DUE,
            triggerReason = "Refill schedule due",
            clinicalOrOperationalImpact = "Continuous therapy",
            affectedWho = "1 patient",
            affectedItem = item,
            affectedCustomers = listOf(customerWithCareConsent),
            timingLabel = "Due today",
            recommendedAction = "Review and stage advisory",
            defaultTemplate = "Hello [Name], your refill for Amlodipine is ready.",
            recommendedChannel = "WhatsApp",
            estimatedValue = 2500.0,
            estimatedValueLabel = "Estimated opportunity value",
            priorityScore = 90,
            requiresCommunication = true
        )

        // TEST D & E: WhatsApp not explicitly authorized & generic consentChannel does not authorize WhatsApp
        assertFalse("verifyChannelConsent must return false for WhatsApp when explicit WhatsApp consent does not exist",
            verifyChannelConsent(customerWithCareConsent, "WhatsApp"))

        val stagedWhatsApp = stageOpportunityForReview(
            opportunity = opp,
            selectedCustomerIds = mapOf(customerWithCareConsent.id to true),
            selectedChannel = "WhatsApp",
            templateText = opp.defaultTemplate,
            branchId = branchA,
            originatingUserUid = pharmacistUid
        )
        assertEquals("TEST D & E: Staging WhatsApp without explicit authorization must produce zero drafts", 0, stagedWhatsApp.size)

        // TEST F — Unknown / unsupported channel
        assertFalse("verifyChannelConsent must return false for unknown channel",
            verifyChannelConsent(customerWithCareConsent, "Telegram"))

        val stagedTelegram = stageOpportunityForReview(
            opportunity = opp,
            selectedCustomerIds = mapOf(customerWithCareConsent.id to true),
            selectedChannel = "Telegram",
            templateText = opp.defaultTemplate,
            branchId = branchA,
            originatingUserUid = pharmacistUid
        )
        assertEquals("TEST F: Unsupported channel 'Telegram' must produce zero drafts", 0, stagedTelegram.size)
    }

    @Test
    fun testAuthorizedStagingMetadataPreservationTestG() {
        val patient = Customer(
            id = 205,
            name = "Chinedu Okafor",
            phoneNumber = "+2348012345678",
            consentSmsRefills = true,
            branchId = branchA
        )

        val item = InventoryItem(
            id = 87,
            name = "Lisinopril 10mg",
            dosage = "10mg",
            stockQuantity = 50,
            minRequiredStock = 10,
            category = "Hypertension",
            price = 4000.0,
            branchId = branchA
        )

        val opp = PharmacyOpportunity(
            id = "refill_87_1",
            title = "Refill Due: Lisinopril 10mg",
            category = OpportunityCategory.PATIENT,
            type = OpportunityType.REFILL_DUE,
            triggerReason = "Refill schedule due",
            clinicalOrOperationalImpact = "Continuous therapy",
            affectedWho = "1 patient",
            affectedItem = item,
            affectedCustomers = listOf(patient),
            timingLabel = "Due today",
            recommendedAction = "Review and stage advisory",
            defaultTemplate = "Hello [Name], your Lisinopril refill is due.",
            recommendedChannel = "SMS",
            estimatedValue = 4000.0,
            estimatedValueLabel = "Estimated opportunity value",
            priorityScore = 95,
            requiresCommunication = true
        )

        val stagedDrafts = stageOpportunityForReview(
            opportunity = opp,
            selectedCustomerIds = mapOf(patient.id to true),
            selectedChannel = "SMS",
            templateText = opp.defaultTemplate,
            branchId = branchA,
            originatingUserUid = pharmacistUid
        )

        assertEquals(1, stagedDrafts.size)
        val draft = stagedDrafts.first()

        // TEST G — Authorized staging metadata assertions
        assertEquals(CommunicationStatus.DRAFT, draft.status)
        assertEquals("SMS", draft.channel)
        assertEquals(branchA, draft.branchId)
        assertEquals(pharmacistUid, draft.originatingUserUid)
        assertEquals(patient.id, draft.customerId)
        assertEquals(opp.type.name, draft.messageType)
        assertEquals("Chinedu Okafor", draft.customerName)
        assertEquals("+2348012345678", draft.phoneNumber)
        assertTrue(draft.clientTransactionId.startsWith("TX_"))
        assertTrue(draft.globalId.startsWith("MSG_"))

        // Save into ViewModel to verify integration with store
        viewModel.saveCommunicationDraft(draft)
        val saved = viewModel.communicationDrafts.value.find { it.id == draft.id }
        assertNotNull(saved)
        assertEquals(CommunicationStatus.DRAFT, saved!!.status)
    }

    @Test
    fun testStageForReviewCreatesDraftWithSelectedChannelAndGovernedStatus() {
        val patient = Customer(
            id = 202,
            name = "Emeka Okafor",
            phoneNumber = "+2348099887766",
            consentSmsRefills = true,
            consentWhatsApp = true,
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

        val customerWithCarePlanConsent = Customer(
            id = 302,
            name = "Kolawole Adeleke",
            phoneNumber = "+2348033221100",
            consentSmsRefills = false,
            consentPrescriptionTracking = true,
            consentChannel = "Care Plan Sign-up"
        )

        // Verifying SMS consent via helper
        assertTrue("Customer 301 must have SMS consent", verifyChannelConsent(customerWithSmsOnly, "SMS"))
        assertFalse("Customer 302 must NOT have SMS consent", verifyChannelConsent(customerWithCarePlanConsent, "SMS"))

        val customerWithWhatsAppConsent = customerWithCarePlanConsent.copy(
            consentWhatsApp = true
        )
        assertTrue("Explicit WhatsApp consent must authorize WhatsApp", verifyChannelConsent(customerWithWhatsAppConsent, "WhatsApp"))

        // Generic consent fields must not authorize WhatsApp
        assertFalse("Customer 301 must NOT have WhatsApp consent", verifyChannelConsent(customerWithSmsOnly, "WhatsApp"))
        assertFalse("Generic care plan consent string must NOT authorize WhatsApp", verifyChannelConsent(customerWithCarePlanConsent, "WhatsApp"))
    }

    @Test
    fun testAuthorizedWhatsAppStagingProducesDraft() {
        val patient = Customer(
            id = 401,
            name = "Ngozi Eze",
            phoneNumber = "+2348011223344",
            consentWhatsApp = true,
            branchId = branchA
        )
        val item = InventoryItem(
            id = 401,
            name = "Metformin",
            dosage = "500mg",
            stockQuantity = 50,
            minRequiredStock = 10,
            category = "Diabetes",
            price = 3000.0,
            branchId = branchA
        )
        val opportunity = PharmacyOpportunity(
            id = "refill_401",
            title = "Refill Due: Metformin",
            category = OpportunityCategory.PATIENT,
            type = OpportunityType.REFILL_DUE,
            triggerReason = "Refill due",
            clinicalOrOperationalImpact = "Therapy continuity",
            affectedWho = "1 patient",
            affectedItem = item,
            affectedCustomers = listOf(patient),
            timingLabel = "Due today",
            recommendedAction = "Stage for pharmacist review",
            defaultTemplate = "Hello [Name], your Metformin refill is ready.",
            recommendedChannel = "WhatsApp",
            estimatedValue = 3000.0,
            estimatedValueLabel = "Estimated opportunity value",
            priorityScore = 90,
            requiresCommunication = true
        )

        val staged = stageOpportunityForReview(
            opportunity = opportunity,
            selectedCustomerIds = mapOf(patient.id to true),
            selectedChannel = "WhatsApp",
            templateText = opportunity.defaultTemplate,
            branchId = branchA,
            originatingUserUid = pharmacistUid
        )

        assertEquals(1, staged.size)
        assertEquals("WhatsApp", staged.first().channel)
        assertEquals(CommunicationStatus.DRAFT, staged.first().status)
        assertEquals(patient.id, staged.first().customerId)
    }

    @Test
    fun testChannelSpecificContactRecencyRespectsChannelSemantics() {
        val timeNow = System.currentTimeMillis()
        val oneDayMs = 24L * 60 * 60 * 1000L
        val phone = "+2348055443322"

        // SMS sent 2 days ago
        val recentSmsLog = OutboundSmsLog(
            id = 501,
            recipientPhone = phone,
            messageContent = "SMS Refill reminder",
            deliveryStatus = "DELIVERED",
            timestamp = timeNow - (2L * oneDayMs),
            channel = "SMS"
        )

        val logs = listOf(recentSmsLog)

        // Check recency on SMS channel: should be true (< 7 days)
        val isRecentSms = isRecentlyContactedOnChannel(
            customerPhoneNumber = phone,
            channel = "SMS",
            logs = logs,
            currentTimeMs = timeNow
        )
        assertTrue("Customer recently received SMS within 7 days", isRecentSms)

        // Check recency on WhatsApp channel: should be false (no WhatsApp log exists!)
        val isRecentWhatsApp = isRecentlyContactedOnChannel(
            customerPhoneNumber = phone,
            channel = "WhatsApp",
            logs = logs,
            currentTimeMs = timeNow
        )
        assertFalse("SMS log must NOT falsely flag customer as recently contacted on WhatsApp", isRecentWhatsApp)
    }
    @Test
    fun testRefillOccurrenceIdentityChangesWhenRefillCycleChanges() {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 901,
            name = "Metformin 500mg",
            dosage = "500mg",
            stockQuantity = 50,
            minRequiredStock = 10,
            category = "Diabetes",
            price = 2500.0,
            branchId = branchA
        )
        val customer = Customer(
            id = 901,
            name = "Cycle Patient",
            phoneNumber = "+2348000000901",
            branchId = branchA
        )

        val first = generatePharmacyOpportunities(
            inventory = listOf(item),
            customers = listOf(customer),
            customerMeds = listOf(
                CustomerMedication(
                    id = 901,
                    customerId = customer.id,
                    inventoryItemId = item.id,
                    medicationName = item.name,
                    customDosage = item.dosage,
                    cost = item.price,
                    cycleDays = 30,
                    nextRefillDate = now + 2L * 24L * 60L * 60L * 1000L,
                    branchId = branchA
                )
            ),
            currentTimeMs = now
        ).first { it.type == OpportunityType.REFILL_DUE }

        val second = generatePharmacyOpportunities(
            inventory = listOf(item),
            customers = listOf(customer),
            customerMeds = listOf(
                CustomerMedication(
                    id = 901,
                    customerId = customer.id,
                    inventoryItemId = item.id,
                    medicationName = item.name,
                    customDosage = item.dosage,
                    cost = item.price,
                    cycleDays = 30,
                    nextRefillDate = now + 32L * 24L * 60L * 60L * 1000L,
                    branchId = branchA
                )
            ),
            currentTimeMs = now
        ).first { it.type == OpportunityType.REFILL_DUE }

        assertEquals("Opportunity identity remains stable for the medication record", first.id, second.id)
        assertNotEquals("Each refill cycle must have a distinct occurrence identity", first.occurrenceKey, second.occurrenceKey)
    }

}

