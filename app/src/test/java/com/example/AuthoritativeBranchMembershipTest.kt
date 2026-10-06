package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.auth.AuthRepository
import com.example.data.auth.AuthUser
import com.example.ui.PharmacyViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AuthoritativeBranchMembershipTest {

    private lateinit var app: Application
    private lateinit var db: PharmacyDatabase
    private lateinit var repository: PharmacyRepository
    private lateinit var dao: PharmacyDao
    private lateinit var testRemote: RecordingRemoteDataSource

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit().clear().commit()
        app.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()

        val inMemoryDb = androidx.room.Room.inMemoryDatabaseBuilder(app, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        PharmacyDatabase.setTestInstance(inMemoryDb)
        db = inMemoryDb
        dao = db.pharmacyDao()
        repository = PharmacyRepository(dao)
        testRemote = RecordingRemoteDataSource()
        PharmacyRepository.setTestRemoteDataSource(testRemote)
    }

    @After
    fun tearDown() {
        AuthRepository.clearTestOverrides()
        PharmacyRepository.setTestRemoteDataSource(null)
        PharmacyDatabase.setTestInstance(null)
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
        app.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun testBranchMembershipDecoupledFromActiveBranchContext() = runBlocking {
        // User with globalId "user_alpha"
        val user = repository.getOrCreateLocalUser(
            globalId = "user_alpha",
            fullName = "Alpha Pharmacist",
            role = "Pharmacist"
        )

        // Grant authoritative membership to Branch 101 and Branch 102
        repository.ensureUserBranchAccess(user.id, "BRANCH_101", isPrimary = true)
        repository.ensureUserBranchAccess(user.id, "BRANCH_102", isPrimary = false)

        // Authoritative verification: membership is authoritative
        assertTrue("User must be authorized for BRANCH_101", repository.isUserAuthorizedForBranch("user_alpha", "BRANCH_101"))
        assertTrue("User must be authorized for BRANCH_102", repository.isUserAuthorizedForBranch("user_alpha", "BRANCH_102"))
        assertFalse("User must NOT be authorized for unassigned BRANCH_999", repository.isUserAuthorizedForBranch("user_alpha", "BRANCH_999"))

        // Active context switch in remote
        val recordingRemote = RecordingRemoteDataSource()
        val switchRes = recordingRemote.switchActiveBranch("user_alpha", "BRANCH_102", "Branch 102")
        assertTrue(switchRes.isSuccess)
        assertEquals("switchActiveBranch:user_alpha:BRANCH_102", recordingRemote.callLog.first())

        // Authoritative memberships in Room must remain intact
        val memberships = repository.getUserBranchAccessDirect(user.id)
        assertEquals(2, memberships.size)
        assertTrue(memberships.any { it.branchId == "BRANCH_101" })
        assertTrue(memberships.any { it.branchId == "BRANCH_102" })
    }

    @Test
    fun testFailClosedAuthorizationOnUnauthorizedBranchSwitch() = runBlocking {
        val user = repository.getOrCreateLocalUser(
            globalId = "user_beta",
            fullName = "Beta Pharmacist",
            role = "Pharmacist"
        )
        // User only authorized for BRANCH_A
        repository.ensureUserBranchAccess(user.id, "BRANCH_A", isPrimary = true)

        AuthRepository.setTestCurrentUser(
            AuthUser("user_beta", "beta@careflux.internal", "Beta Pharmacist", true)
        )
        seedApprovedRemoteAccess("user_beta", "BRANCH_A")

        val viewModel = PharmacyViewModel(app)

        // Switch to authorized BRANCH_A
        var initSuccess: Boolean? = null
        viewModel.switchActiveBranch("BRANCH_A", "Branch A") { success, _ ->
            initSuccess = success
        }
        for (i in 0 until 20) {
            ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            if (viewModel.getActiveBranchId() == "BRANCH_A") break
        }
        assertEquals("BRANCH_A", viewModel.getActiveBranchId())

        // Attempt to switch to unauthorized BRANCH_X
        var callbackSuccess: Boolean? = null
        var callbackMessage: String? = null
        viewModel.switchActiveBranch("BRANCH_X", "Unauthorized Branch") { success, msg ->
            callbackSuccess = success
            callbackMessage = msg
        }
        for (i in 0 until 20) {
            ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            if (callbackSuccess != null) break
        }

        // Must fail closed: switch rejected, active branch remains BRANCH_A
        assertEquals(false, callbackSuccess)
        assertTrue(callbackMessage?.contains("Unauthorized", ignoreCase = true) == true)
        assertEquals("BRANCH_A", viewModel.getActiveBranchId())
    }

    @Test
    fun testRealtimeStaffIsolationAndGenerationTokenIntegrity() = runBlocking {
        val user = repository.getOrCreateLocalUser(
            globalId = "user_gamma",
            fullName = "Gamma Manager",
            role = "Branch Manager"
        )
        repository.ensureUserBranchAccess(user.id, "BRANCH_ONE", isPrimary = true)
        repository.ensureUserBranchAccess(user.id, "BRANCH_TWO", isPrimary = false)

        AuthRepository.setTestCurrentUser(
            AuthUser("user_gamma", "gamma@careflux.internal", "Gamma Manager", true)
        )
        seedApprovedRemoteAccess("user_gamma", "BRANCH_ONE", "BRANCH_TWO")

        val viewModel = PharmacyViewModel(app)
        val initialGen = viewModel.branchGenerationToken.get()

        // Switch to BRANCH_TWO
        viewModel.switchActiveBranch("BRANCH_TWO", "Branch Two")
        for (i in 0 until 20) {
            ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            if (viewModel.getActiveBranchId() == "BRANCH_TWO") break
        }

        val newGen = viewModel.branchGenerationToken.get()
        assertTrue("Generation token must increment on branch switch", newGen > initialGen)
        assertEquals("BRANCH_TWO", viewModel.getActiveBranchId())

        // Verify staff list reflects BRANCH_TWO staff isolation
        val staffList = viewModel.branchStaffList.value
        assertTrue(staffList.all { (it["branchId"] as? String) == "BRANCH_TWO" || (it["branchId"] as? String).isNullOrBlank() })
    }

    private fun seedApprovedRemoteAccess(uid: String, vararg branchIds: String) {
        val userMap = testRemote.remoteBranchAccess.getOrPut(uid) { mutableMapOf() }
        branchIds.forEachIndexed { index, branchId ->
            userMap[branchId] = mutableMapOf(
                "branchId" to branchId,
                "uid" to uid,
                "role" to "Pharmacist",
                "isApproved" to true,
                "isPrimary" to (index == 0),
                "grantedAt" to System.currentTimeMillis()
            )
        }
    }

    @Test
    fun testSingleBranchUserSeedingCompatibility() = runBlocking {
        val authUser = AuthUser("user_legacy", "legacy@careflux.internal", "Legacy Pharmacist", true)
        AuthRepository.setTestCurrentUser(authUser)

        val viewModel = PharmacyViewModel(app)

        val localUser = repository.getOrCreateLocalUser(
            globalId = "user_legacy",
            fullName = "Legacy Pharmacist",
            role = "Pharmacist"
        )
        repository.ensureUserBranchAccess(localUser.id, "LEGACY_BRANCH", isPrimary = true)

        val accessList = repository.getUserBranchAccessDirect(localUser.id)
        assertEquals(1, accessList.size)
        assertEquals("LEGACY_BRANCH", accessList.first().branchId)
        assertTrue(accessList.first().isPrimary)

        // Verify user is authorized for their legacy branch
        assertTrue(repository.isUserAuthorizedForBranch("user_legacy", "LEGACY_BRANCH"))
    }
}
