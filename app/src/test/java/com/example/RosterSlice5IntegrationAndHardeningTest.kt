package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.auth.AuthRepository
import com.example.data.auth.AuthUser
import com.example.data.device.DeviceRepository
import com.example.ui.PharmacyViewModel
import kotlinx.coroutines.delay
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
class RosterSlice5IntegrationAndHardeningTest {

    private lateinit var app: Application
    private lateinit var db: PharmacyDatabase
    private lateinit var repository: PharmacyRepository
    private lateinit var dao: PharmacyDao
    private lateinit var remote: RecordingRemoteDataSource

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        AuthRepository.clearTestOverrides()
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
        // Install the deterministic remote fake before constructing the repository;
        // the constructor captures its data source, so setting the global afterward
        // leaves this repository bound to the real Firebase adapter.
        remote = RecordingRemoteDataSource()
        PharmacyRepository.setTestRemoteDataSource(remote)
        repository = PharmacyRepository(dao)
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
        app.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    // 1. Branch Access Revocation & Drift
    @Test
    fun testBranchAccessRevocationRemovesLocalAccessAndFallsBackCleanly() = runBlocking {
        val user = repository.getOrCreateLocalUser(
            globalId = "user_revoked",
            fullName = "Revocation Test Pharmacist",
            role = "Pharmacist"
        )
        // User starts with access to Branch 1 and Branch 2
        repository.ensureUserBranchAccess(user.id, "BRANCH_1", isPrimary = true)
        repository.ensureUserBranchAccess(user.id, "BRANCH_2", isPrimary = false)

        assertTrue(repository.isUserAuthorizedForBranch("user_revoked", "BRANCH_1"))
        assertTrue(repository.isUserAuthorizedForBranch("user_revoked", "BRANCH_2"))

        // The ViewModel reconciles Room membership against remote membership.
        // Seed the fake remote with the same authoritative approvals so the test
        // exercises branch-1 revocation, not accidental deletion from an empty fake.
        remote.remoteBranchAccess["user_revoked"] = mutableMapOf(
            "BRANCH_1" to mutableMapOf<String, Any>(
                "branchId" to "BRANCH_1",
                "uid" to "user_revoked",
                "isApproved" to true,
                "isPrimary" to true
            ),
            "BRANCH_2" to mutableMapOf<String, Any>(
                "branchId" to "BRANCH_2",
                "uid" to "user_revoked",
                "isApproved" to true,
                "isPrimary" to false
            )
        )
        // Model the authoritative remote revocation before ViewModel startup.
        // If branch 1 remains in the fake during startup reconciliation, an
        // in-flight stale snapshot can restore the membership after local deletion.
        remote.remoteBranchAccess["user_revoked"]?.remove("BRANCH_1")
        AuthRepository.setTestCurrentUser(
            AuthUser("user_revoked", "revoked@careflux.internal", "Revocation Test Pharmacist", true)
        )

        val viewModel = PharmacyViewModel(app)
        // This test verifies revocation, not the asynchronous happy-path branch
        // switch. Establish the already-authorized starting session explicitly so
        // Firebase startup/profile hydration cannot race the local revocation setup.
        viewModel.setActiveBranchIdForTesting("BRANCH_1")
        assertEquals("BRANCH_1", viewModel.getActiveBranchId())

        // Remove the local grant after the remote source has revoked it.
        repository.deleteUserBranchAccess(user.id, "BRANCH_1")
        assertFalse(repository.isUserAuthorizedForBranch("user_revoked", "BRANCH_1"))
        assertTrue(repository.isUserAuthorizedForBranch("user_revoked", "BRANCH_2"))

        // The still-authorized secondary branch should become the active fallback.
        for (i in 0 until 40) {
            ShadowLooper.idleMainLooper()
            delay(25)
            if (viewModel.getActiveBranchId() == "BRANCH_2") break
        }
        assertEquals("BRANCH_2", viewModel.getActiveBranchId())

        // Attempting to switch to revoked branch fails closed
        var switchSuccess: Boolean? = null
        var switchMsg: String? = null
        viewModel.switchActiveBranch("BRANCH_1", "Branch 1") { success, msg ->
            switchSuccess = success
            switchMsg = msg
        }
        for (i in 0 until 20) {
            ShadowLooper.idleMainLooper()
            delay(50)
            if (switchSuccess != null) break
        }

        assertFalse("Switching to a revoked branch must fail closed", switchSuccess ?: true)
        assertTrue(
            "Revoked membership must be rejected as unauthorized, not merely by terminal pinning",
            switchMsg?.contains("Unauthorized", ignoreCase = true) == true
        )
        assertEquals("BRANCH_2", viewModel.getActiveBranchId())
    }

    // 2. Terminal Pinning Enforcement
    @Test
    fun testTerminalPinningPreventsCrossBranchOperation() = runBlocking {
        val user = repository.getOrCreateLocalUser(
            globalId = "user_terminal_test",
            fullName = "Terminal Test User",
            role = "Pharmacist"
        )
        // User has access to BRANCH_HQ and BRANCH_AIRPORT
        repository.ensureUserBranchAccess(user.id, "BRANCH_HQ", isPrimary = true)
        repository.ensureUserBranchAccess(user.id, "BRANCH_AIRPORT", isPrimary = false)

        AuthRepository.setTestCurrentUser(
            AuthUser("user_terminal_test", "terminal@careflux.internal", "Terminal Test User", true)
        )

        // Device is physically pinned to BRANCH_HQ
        val devicePrefs = app.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
        devicePrefs.edit()
            .putString("device_owner_branch_id", "BRANCH_HQ")
            .putBoolean("device_owner_branch_pinned", true)
            .putBoolean("is_pinned_branch", true)
            .commit()

        val fakeRemote = FakeDeviceRemoteDataSource()
        val deviceRepo = DeviceRepository(app, fakeRemote)
        assertTrue("Device must be recognized as pinned", deviceRepo.isPinnedBranch())
        assertEquals("BRANCH_HQ", deviceRepo.getDeviceBranchId())
        assertTrue("BRANCH_HQ must be valid for terminal", deviceRepo.isTerminalBranchValid("BRANCH_HQ"))
        assertFalse("BRANCH_AIRPORT must be invalid for terminal pinned to BRANCH_HQ", deviceRepo.isTerminalBranchValid("BRANCH_AIRPORT"))

        val viewModel = PharmacyViewModel(app)

        // Attempt to switch active branch to BRANCH_AIRPORT on this pinned device
        var switchSuccess: Boolean? = null
        var switchMsg: String? = null
        viewModel.switchActiveBranch("BRANCH_AIRPORT", "Branch Airport") { success, msg ->
            switchSuccess = success
            switchMsg = msg
        }
        for (i in 0 until 20) {
            ShadowLooper.idleMainLooper()
            delay(50)
            if (switchSuccess != null) break
        }

        // Must fail closed: switch blocked due to terminal pin
        assertFalse(switchSuccess ?: true)
        assertTrue(switchMsg?.contains("Terminal restricted", ignoreCase = true) == true)
        // Device pin remains BRANCH_HQ
        assertEquals("BRANCH_HQ", deviceRepo.getDeviceBranchId())
        assertTrue(deviceRepo.isPinnedBranch())
    }

    // 3. Complete Session Cleanliness on Logout
    @Test
    fun testSessionCleanlinessOnLogoutPreservesTerminalPin() = runBlocking {
        val user = repository.getOrCreateLocalUser(
            globalId = "user_logout_test",
            fullName = "Logout Pharmacist",
            role = "Pharmacist"
        )
        repository.ensureUserBranchAccess(user.id, "BRANCH_PINNED", isPrimary = true)

        AuthRepository.setTestCurrentUser(
            AuthUser("user_logout_test", "logout@careflux.internal", "Logout Pharmacist", true)
        )

        val devicePrefs = app.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
        devicePrefs.edit()
            .putString("device_owner_branch_id", "BRANCH_PINNED")
            .putBoolean("device_owner_branch_pinned", true)
            .putBoolean("is_pinned_branch", true)
            .commit()

        val viewModel = PharmacyViewModel(app)
        // Set up the authenticated branch session synchronously; this scenario
        // exercises logout cleanup and terminal-pin preservation, not branch switching.
        viewModel.setActiveBranchIdForTesting("BRANCH_PINNED")
        assertEquals("BRANCH_PINNED", viewModel.getActiveBranchId())

        // Execute logout
        viewModel.handleUserLoggedOut()
        // Session state clears synchronously in the ViewModel; DeviceRepository clears its
        // cached device session asynchronously, while the pinned owner branch must remain.
        for (i in 0 until 40) {
            ShadowLooper.idleMainLooper()
            delay(25)
            if (devicePrefs.getString("cached_uid", null) == null &&
                !devicePrefs.getBoolean("is_device_active", false)) break
        }
        ShadowLooper.idleMainLooper()

        // User session in ViewModel and prefs must be cleared
        assertEquals("", viewModel.getActiveBranchId())
        assertEquals("Not Configured", viewModel.currentPharmacistBranchName.value)
        assertNull(viewModel.currentPharmacistRole.value)
        assertTrue(viewModel.branchStaffList.value.isEmpty())

        val appSettings = app.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        assertNull(appSettings.getString("cached_branch_id", null))

        // But terminal pin in careflux_prefs must remain intact
        assertEquals("BRANCH_PINNED", devicePrefs.getString("device_owner_branch_id", null))
        assertTrue(devicePrefs.getBoolean("device_owner_branch_pinned", false))
    }

    // 4. Outbox Lineage and Offline Roster Mutation Queueing
    @Test
    fun testDurableOutboxRosterMutationLineage() = runBlocking {
        val user = repository.getOrCreateLocalUser(
            globalId = "mgr_alpha",
            fullName = "Manager Alpha",
            role = "Branch Manager"
        )
        repository.ensureUserBranchAccess(user.id, "BRANCH_OUTBOX", isPrimary = true)

        AuthRepository.setTestCurrentUser(
            AuthUser("mgr_alpha", "mgr@careflux.internal", "Manager Alpha", true)
        )

        // Queue a roster mutation into the durable outbox
        val payload = mapOf(
            "pharmacistUid" to "staff_target_123",
            "branchId" to "BRANCH_OUTBOX",
            "role" to "Pharmacist"
        )
        val record = com.example.data.sync.SyncOutboxRecord(
            branchId = "BRANCH_OUTBOX",
            entityType = "ROSTER_REMOVE_STAFF",
            entityId = "staff_target_123",
            operationType = "DELETE",
            payloadJson = org.json.JSONObject(payload).toString(),
            originatingUserUid = "mgr_alpha"
        )

        val insertedId = repository.insertOutboxRecord(record)
        assertTrue(insertedId > 0)

        val pending = repository.getPendingOutboxRecords()
        val found = pending.find { it.id.toLong() == insertedId }
        assertNotNull(found)
        assertEquals("BRANCH_OUTBOX", found?.branchId)
        assertEquals("mgr_alpha", found?.originatingUserUid)
        assertEquals("ROSTER_REMOVE_STAFF", found?.entityType)
        assertEquals("DELETE", found?.operationType)
    }

    // 5. App Restart with Stale Branch Fails Closed
    @Test
    fun testAppRestartWithUnauthorizedCachedBranchFailsClosed() = runBlocking {
        // Prepare shared preferences with a cached branch for which user has no access
        val appSettings = app.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        appSettings.edit()
            .putString("cached_branch_id", "UNAUTHORIZED_BRANCH")
            .putString("cached_branch_name", "Unauthorized Branch")
            .commit()

        val user = repository.getOrCreateLocalUser(
            globalId = "user_restart",
            fullName = "Restart Test User",
            role = "Pharmacist"
        )
        // User only authorized for AUTHORIZED_BRANCH
        repository.ensureUserBranchAccess(user.id, "AUTHORIZED_BRANCH", isPrimary = true)

        AuthRepository.setTestCurrentUser(
            AuthUser("user_restart", "restart@careflux.internal", "Restart Test User", true)
        )

        val viewModel = PharmacyViewModel(app)
        for (i in 0 until 20) {
            ShadowLooper.idleMainLooper()
            delay(50)
            if (viewModel.getActiveBranchId().isEmpty()) break
        }

        // Must fail closed: UNAUTHORIZED_BRANCH is not trusted and falls back to unconfigured
        assertEquals("", viewModel.getActiveBranchId())
        assertEquals("Not Configured", viewModel.currentPharmacistBranchName.value)
    }
}
