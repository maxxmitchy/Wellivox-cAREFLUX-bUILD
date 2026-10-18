package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.InventoryItem
import com.example.data.PharmacyDatabase
import com.example.ui.PharmacyViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Phase27_5ArchitectureVerificationTest {

    private lateinit var context: Context
    private lateinit var db: PharmacyDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        com.example.data.auth.AuthRepository.clearTestOverrides()
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()

        val inMemoryDb = androidx.room.Room.inMemoryDatabaseBuilder(context, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        PharmacyDatabase.setTestInstance(inMemoryDb)
        db = inMemoryDb
        com.example.data.PharmacyRepository.setTestRemoteDataSource(null)
    }

    @After
    fun tearDown() {
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        PharmacyDatabase.setTestInstance(null)
        com.example.data.PharmacyRepository.setTestRemoteDataSource(null)
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
    }

    private suspend fun awaitInventoryItem(
        dao: com.example.data.PharmacyDao,
        branchId: String,
        expectedName: String,
        timeoutMs: Long = 3000L
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            val items = dao.getInventoryForBranch(branchId).first()
            if (items.any { it.name == expectedName }) return
            delay(25L)
        }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
    }

    private suspend fun seedAuthorizedPharmacist(uid: String, branchId: String) {
        val repository = com.example.data.PharmacyRepository(db.pharmacyDao())
        val localUser = repository.getOrCreateLocalUser(
            globalId = uid,
            fullName = "Test Pharmacist",
            role = "Pharmacist"
        )
        repository.ensureUserBranchAccess(
            userId = localUser.id,
            branchId = branchId,
            isPrimary = true
        )
        com.example.data.auth.AuthRepository.setTestCurrentUser(
            com.example.data.auth.AuthUser(
                uid = uid,
                email = "$uid@careflux.internal",
                displayName = "Test Pharmacist",
                isEmailVerified = true
            )
        )
        com.example.data.auth.AuthRepository.setSessionTokenProvider { "TEST_BEARER_TOKEN_$uid" }
    }

    @Test
    fun testExistingInventoryItemMissingLineageFailsClosed() = runBlocking {
        val dao = db.pharmacyDao()
        val existing = InventoryItem(
            id = 501,
            name = "Paracetamol 500mg",
            dosage = "500mg",
            stockQuantity = 100,
            minRequiredStock = 20,
            category = "Analgesic",
            branchId = "BRANCH_ALPHA",
            originatingUserUid = "USER_ORIGIN"
        )
        dao.insertInventoryItem(existing)
        val corruptedUpdate = existing.copy(stockQuantity = 80, branchId = "", originatingUserUid = "")
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("cached_branch_id", "BRANCH_ALPHA")
            .putString("cached_role", "Pharmacist")
            .putString("cached_uid", "USER_ORIGIN")
            .apply()
        val vm = PharmacyViewModel(ApplicationProvider.getApplicationContext())
        vm.insertAndSyncInventoryItem(corruptedUpdate)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        val currentItem = dao.getInventoryItemById(501)
        assertNotNull(currentItem)
        assertEquals(100, currentItem?.stockQuantity)
        assertEquals("BRANCH_ALPHA", currentItem?.branchId)
    }

    @Test
    fun testCrossBranchTenantCreationByNonAdminFailsClosed() = runBlocking {
        val dao = db.pharmacyDao()
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("cached_branch_id", "BRANCH_A")
            .putString("cached_role", "Pharmacist")
            .putString("cached_uid", "USER_1")
            .commit()
        seedAuthorizedPharmacist(uid = "USER_1", branchId = "BRANCH_A")
        val vm = PharmacyViewModel(ApplicationProvider.getApplicationContext())
        vm.setCurrentUserUidForTesting("USER_1")
        vm.setCurrentPharmacistRoleForTesting("Pharmacist")
        vm.setActiveBranchIdForTesting("BRANCH_A")
        val newItemForOtherBranch = InventoryItem(
            id = 0,
            name = "Ibuprofen 400mg",
            dosage = "400mg",
            stockQuantity = 50,
            minRequiredStock = 10,
            category = "NSAID",
            branchId = "BRANCH_B",
            originatingUserUid = "USER_1"
        )
        vm.insertAndSyncInventoryItem(newItemForOtherBranch)
        repeat(10) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            delay(20L)
        }
        val itemsInBranchB = dao.getInventoryForBranch("BRANCH_B").first()
        assertTrue("Creation across tenant boundary by non-admin must fail closed", itemsInBranchB.isEmpty())
    }

    @Test
    fun testAtomicRoomMutationAndOutboxCreationForInventory() = runBlocking {
        val dao = db.pharmacyDao()
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("cached_branch_id", "BRANCH_A")
            .putString("cached_role", "Pharmacist")
            .putString("cached_uid", "USER_100")
            .commit()
        seedAuthorizedPharmacist(uid = "USER_100", branchId = "BRANCH_A")
        val vm = PharmacyViewModel(ApplicationProvider.getApplicationContext())
        vm.setCurrentUserUidForTesting("USER_100")
        vm.setCurrentPharmacistRoleForTesting("Pharmacist")
        vm.setActiveBranchIdForTesting("BRANCH_A")
        val newItem = InventoryItem(
            id = 0,
            name = "Amoxicillin 250mg",
            dosage = "250mg",
            stockQuantity = 30,
            minRequiredStock = 5,
            category = "Antibiotics",
            branchId = "BRANCH_A",
            originatingUserUid = "USER_100"
        )
        vm.insertAndSyncInventoryItem(newItem)
        awaitInventoryItem(dao, "BRANCH_A", "Amoxicillin 250mg")
        val matchingItems = dao.getInventoryForBranch("BRANCH_A").first()
            .filter { it.name == "Amoxicillin 250mg" }
        assertEquals(1, matchingItems.size)
        val created = matchingItems.single()
        assertEquals("Amoxicillin 250mg", created.name)
        // Other ViewModel observers may enqueue unrelated work during startup.
        // Verify the durable record for this exact inventory mutation rather than
        // assuming the entire branch outbox contains no other records.
        val outboxRecords = dao.getOutboxRecordsForBranch("BRANCH_A").first()
        val outbox = outboxRecords.singleOrNull {
            it.entityType == "INVENTORY" &&
                it.entityId == created.globalId &&
                it.branchId == "BRANCH_A" &&
                it.originatingUserUid == "USER_100"
        }
        assertNotNull("Inventory mutation must persist its own outbox record", outbox)
        assertEquals("PENDING", outbox!!.status)
        assertEquals("BRANCH_A", outbox.branchId)
        assertEquals("USER_100", outbox.originatingUserUid)
    }
}
