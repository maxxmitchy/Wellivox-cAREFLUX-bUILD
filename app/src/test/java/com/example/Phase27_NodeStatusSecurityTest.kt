package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.auth.AuthRepository
import com.example.data.auth.AuthUser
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
class Phase27_NodeStatusSecurityTest {

    private lateinit var app: Application
    private lateinit var db: PharmacyDatabase
    private lateinit var repository: PharmacyRepository
    private lateinit var dao: PharmacyDao
    private lateinit var recordingRemote: RecordingRemoteDataSource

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
        recordingRemote = RecordingRemoteDataSource()
        PharmacyRepository.setTestRemoteDataSource(recordingRemote)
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
    fun testUnauthorizedUserCannotUpdateNodeStatus() = runBlocking {
        // Setup a standard cashier user
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = "cashier_101",
                email = "cashier@careflux.internal",
                displayName = "Cashier John",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        viewModel.setCurrentPharmacistRole("Cashier")

        var callbackSuccess: Boolean? = null
        var callbackMessage: String? = null

        viewModel.updateNodeStatus("node_test_1", "SUSPEND", "Security Policy Violation") { success, msg ->
            callbackSuccess = success
            callbackMessage = msg
        }

        for (i in 0 until 10) {
            ShadowLooper.idleMainLooper()
            delay(50)
            if (callbackSuccess != null) break
        }

        // Must fail closed immediately
        assertEquals(false, callbackSuccess)
        assertTrue(callbackMessage?.contains("Unauthorized", ignoreCase = true) == true)

        // Verify that NO remote mutations were dispatched to device_configs or registered_pharmacists
        val remoteDocWrites = recordingRemote.callLog.filter { it.contains("upsertDocument") || it.contains("addDocument") }
        assertTrue("No remote mutations should have occurred: $remoteDocWrites", remoteDocWrites.isEmpty())

        // Verify that NO audit logs were inserted
        val auditLogs = dao.getAllAdminAuditLogs().first()
        assertTrue("No audit logs should have been persisted", auditLogs.isEmpty())
    }

    @Test
    fun testAuthorizedSystemAdminCanUpdateNodeStatusWithAuthoritativeIdentity() = runBlocking {
        // Setup authenticated System Administrator
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = "admin_super_999",
                email = "admin.emeka@careflux.internal",
                displayName = "Emeka Okonkwo",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        viewModel.setCurrentPharmacistRole("SuperAdmin")
        viewModel.setIsCurrentUserSystemAdmin(true)

        var callbackSuccess: Boolean? = null
        var callbackMessage: String? = null

        viewModel.updateNodeStatus("node_test_2", "SUSPEND", "Terminal Decommissioning") { success, msg ->
            callbackSuccess = success
            callbackMessage = msg
        }

        for (i in 0 until 20) {
            ShadowLooper.idleMainLooper()
            delay(50)
            if (callbackSuccess != null) break
        }

        assertEquals(true, callbackSuccess)

        // Verify audit log has the authoritative user's identity, NOT a hard-coded/fabricated string
        val auditLogs = dao.getAllAdminAuditLogs().first()
        assertEquals(1, auditLogs.size)
        val log = auditLogs.first()
        assertEquals("Emeka Okonkwo", log.adminName)
        assertFalse(log.adminName.contains("Chinedu (Admin)"))
        assertEquals("SUSPEND_NODE", log.actionPerformed)
        assertEquals("node_test_2", log.affectedNodeId)
        assertEquals("Terminal Decommissioning", log.reason)
    }

    @Test
    fun testReactivateNodeStatusBySystemAdminUsesEmailWhenDisplayNameBlank() = runBlocking {
        // Setup admin without display name
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = "admin_uid_777",
                email = "system.admin.ops@careflux.internal",
                displayName = "",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        viewModel.setIsCurrentUserSystemAdmin(true)

        var callbackSuccess: Boolean? = null
        var callbackMessage: String? = null

        viewModel.updateNodeStatus("node_test_3", "REACTIVATE", "Terminal Re-approval") { success, msg ->
            callbackSuccess = success
            callbackMessage = msg
        }

        for (i in 0 until 20) {
            ShadowLooper.idleMainLooper()
            delay(50)
            if (callbackSuccess != null) break
        }

        assertEquals(true, callbackSuccess)

        val auditLogs = dao.getAllAdminAuditLogs().first()
        assertEquals(1, auditLogs.size)
        val log = auditLogs.first()
        assertEquals("system.admin.ops@careflux.internal", log.adminName)
        assertEquals("REACTIVATE_NODE", log.actionPerformed)
        assertEquals("node_test_3", log.affectedNodeId)
    }

    @Test
    fun testUnauthorizedUserCannotForceSyncNode() = runBlocking {
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = "staff_99",
                email = "staff@careflux.internal",
                displayName = "Regular Staff",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        viewModel.setCurrentPharmacistRole("Pharmacist")

        var callbackSuccess: Boolean? = null
        var callbackMessage: String? = null

        viewModel.forceSyncNode("node_test_sync_1", "Pixel 7") { success, msg ->
            callbackSuccess = success
            callbackMessage = msg
        }

        for (i in 0 until 10) {
            ShadowLooper.idleMainLooper()
            delay(50)
            if (callbackSuccess != null) break
        }

        assertEquals(false, callbackSuccess)
        assertTrue(callbackMessage?.contains("Unauthorized", ignoreCase = true) == true)

        val auditLogs = dao.getAllAdminAuditLogs().first()
        assertTrue("No audit logs should be inserted for unauthorized force sync", auditLogs.isEmpty())
    }

    @Test
    fun testAuthorizedAdminCanForceSyncNodeWithAuthoritativeIdentity() = runBlocking {
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = "admin_super_999",
                email = "admin.emeka@careflux.internal",
                displayName = "Emeka Okonkwo",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        viewModel.setCurrentPharmacistRole("SuperAdmin")
        viewModel.setIsCurrentUserSystemAdmin(true)

        var callbackSuccess: Boolean? = null
        var callbackMessage: String? = null

        viewModel.forceSyncNode("node_test_sync_2", "Samsung S23") { success, msg ->
            callbackSuccess = success
            callbackMessage = msg
        }

        for (i in 0 until 20) {
            ShadowLooper.idleMainLooper()
            delay(50)
            if (callbackSuccess != null) break
        }

        assertEquals(true, callbackSuccess)
        assertTrue(callbackMessage?.contains("Node sync forced", ignoreCase = true) == true)

        val auditLogs = dao.getAllAdminAuditLogs().first()
        assertEquals(1, auditLogs.size)
        val log = auditLogs.first()
        assertEquals("Emeka Okonkwo", log.adminName)
        assertEquals("FORCE_SYNC_NODE", log.actionPerformed)
        assertEquals("node_test_sync_2", log.affectedNodeId)
    }

    @Test
    fun testUnauthorizedUserCannotToggleCarefluxAi() = runBlocking {
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = "technician_1",
                email = "tech@careflux.internal",
                displayName = "Tech User",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        viewModel.setCurrentPharmacistRole("Technician")

        var callbackSuccess: Boolean? = null
        var callbackMessage: String? = null

        viewModel.toggleCarefluxAi("node_test_ai_1", "Pixel 8", false) { success, msg ->
            callbackSuccess = success
            callbackMessage = msg
        }

        for (i in 0 until 10) {
            ShadowLooper.idleMainLooper()
            delay(50)
            if (callbackSuccess != null) break
        }

        assertEquals(false, callbackSuccess)
        assertTrue(callbackMessage?.contains("Unauthorized", ignoreCase = true) == true)

        val auditLogs = dao.getAllAdminAuditLogs().first()
        assertTrue("No audit logs should be inserted for unauthorized AI toggle", auditLogs.isEmpty())
    }

    @Test
    fun testAuthorizedAdminCanToggleCarefluxAiWithAuthoritativeIdentity() = runBlocking {
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = "admin_super_999",
                email = "admin.emeka@careflux.internal",
                displayName = "Emeka Okonkwo",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        viewModel.setCurrentPharmacistRole("SuperAdmin")
        viewModel.setIsCurrentUserSystemAdmin(true)

        var callbackSuccess: Boolean? = null
        var callbackMessage: String? = null

        viewModel.toggleCarefluxAi("node_test_ai_2", "Galaxy Tab", true) { success, msg ->
            callbackSuccess = success
            callbackMessage = msg
        }

        for (i in 0 until 20) {
            ShadowLooper.idleMainLooper()
            delay(50)
            if (callbackSuccess != null) break
        }

        assertEquals(true, callbackSuccess)

        val auditLogs = dao.getAllAdminAuditLogs().first()
        assertEquals(1, auditLogs.size)
        val log = auditLogs.first()
        assertEquals("Emeka Okonkwo", log.adminName)
        assertEquals("ENABLE_AI_SUPPORT", log.actionPerformed)
        assertEquals("node_test_ai_2", log.affectedNodeId)
    }

    @Test
    fun testUnauthorizedManagerAppointmentFailsClosed() = runBlocking {
        // Unauthenticated / unauthorized user
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = "regular_pharmacist_123",
                email = "staff@careflux.internal",
                displayName = "Staff User",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        viewModel.setCurrentPharmacistRole("Pharmacist")

        var callbackSuccess: Boolean? = null
        var callbackMessage: String? = null

        viewModel.appointManager(
            branchId = "BR_UNAUTH",
            branchName = "Unauthorized Branch",
            pharmacistUid = "target_pharma_1",
            pharmacistName = "Target Pharmacist",
            pharmacistEmail = "target@careflux.internal"
        ) { success, msg ->
            callbackSuccess = success
            callbackMessage = msg
        }

        for (i in 0 until 20) {
            ShadowLooper.idleMainLooper()
            delay(50)
            if (callbackSuccess != null) break
        }

        assertEquals(false, callbackSuccess)
        assertTrue(callbackMessage?.contains("Unauthorized", ignoreCase = true) == true)
    }

    @Test
    fun testLegacyEmailAloneCannotObtainSystemAdminAuthorization() = runBlocking {
        // User with the legacy email but without authoritative isSystemAdmin profile flag
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = "legacy_email_user_1",
                email = "maduemeziachinedu6@gmail.com",
                displayName = "Legacy Email User",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        viewModel.setCurrentPharmacistRole("Pharmacist")
        viewModel.setIsCurrentUserSystemAdmin(false)

        assertFalse("Legacy email alone must not grant system admin access", viewModel.isCurrentUserSystemAdmin())

        var callbackSuccess: Boolean? = null
        var callbackMessage: String? = null
        viewModel.updateNodeStatus("node_test_legacy_email", "SUSPEND", "Testing legacy email rejection") { success, msg ->
            callbackSuccess = success
            callbackMessage = msg
        }

        for (i in 0 until 10) {
            ShadowLooper.idleMainLooper()
            delay(50)
            if (callbackSuccess != null) break
        }

        assertEquals(false, callbackSuccess)
        assertTrue(callbackMessage?.contains("Unauthorized", ignoreCase = true) == true)
    }

    @Test
    fun testIsSystemAdminTrueRemainsAuthorized() = runBlocking {
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = "authoritative_admin_42",
                email = "system.admin@careflux.org",
                displayName = "Verified Admin",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        viewModel.setIsCurrentUserSystemAdmin(true)

        assertTrue("User with isSystemAdmin == true must be recognized as System Admin", viewModel.isCurrentUserSystemAdmin())
        assertTrue("User with isSystemAdmin == true must also be recognized by isCurrentUserAdmin()", viewModel.isCurrentUserAdmin())
    }

    @Test
    fun testBranchManagerDoesNotAutomaticallyBecomeSystemAdmin() = runBlocking {
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = "manager_user_99",
                email = "manager.ikeja@careflux.org",
                displayName = "Ikeja Manager",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        viewModel.setCurrentPharmacistRole("Branch Manager")
        viewModel.setIsCurrentUserSystemAdmin(false)

        assertFalse("Branch Manager must not automatically become System Admin", viewModel.isCurrentUserSystemAdmin())
        assertTrue("Branch Manager must be recognized by isCurrentUserAdmin()", viewModel.isCurrentUserAdmin())
    }

    @Test
    fun testOrdinaryStaffRemainUnauthorized() = runBlocking {
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = "cashier_user_77",
                email = "cashier.01@careflux.org",
                displayName = "Junior Cashier",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        viewModel.setCurrentPharmacistRole("Cashier")
        viewModel.setIsCurrentUserSystemAdmin(false)

        assertFalse("Cashier must not be System Admin", viewModel.isCurrentUserSystemAdmin())
        assertFalse("Cashier must not be Branch Admin", viewModel.isCurrentUserAdmin())
    }
}
