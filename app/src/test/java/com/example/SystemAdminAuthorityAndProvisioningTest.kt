package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.auth.AuthRepository
import com.example.data.auth.AuthUser
import com.example.data.remote.FirestoreRemoteDataSourceImpl
import com.example.data.remote.RemoteDataSource
import com.example.ui.PharmacyViewModel
import kotlinx.coroutines.flow.MutableStateFlow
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
class SystemAdminAuthorityAndProvisioningTest {

    private lateinit var app: Application
    private lateinit var db: PharmacyDatabase
    private lateinit var repository: PharmacyRepository
    private lateinit var dao: PharmacyDao
    private lateinit var testRemote: ProfileControllableRemoteDataSource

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
        testRemote = ProfileControllableRemoteDataSource()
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
        app.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun testLegacyEmailAloneDoesNotGrantSystemAdmin() = runBlocking {
        // Legacy admin email in auth session
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = "legacy_user_1",
                email = "maduemeziachinedu6@gmail.com",
                displayName = "Legacy Email User",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        ShadowLooper.idleMainLooper()

        assertFalse(
            "Legacy email alone must NEVER grant system admin privilege",
            viewModel.isCurrentUserSystemAdmin()
        )
        assertFalse(
            "isSystemAdmin StateFlow must be false for legacy email without authoritative profile",
            viewModel.isSystemAdmin.value
        )
    }

    @Test
    fun testMaduemeziachineduEmailWithRoleStringsCannotConferSystemAdmin() = runBlocking {
        val uid = "legacy_user_maduemeziachinedu"
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = uid,
                email = "maduemeziachinedu6@gmail.com",
                displayName = "Chinedu User",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        ShadowLooper.idleMainLooper()

        // Profile has legacy role "SuperAdmin" or "Admin", but isSystemAdmin == false
        testRemote.profileFlow.value = mapOf(
            "uid" to uid,
            "email" to "maduemeziachinedu6@gmail.com",
            "displayName" to "Chinedu User",
            "role" to "SuperAdmin",
            "isSystemAdmin" to false,
            "branchId" to "B_MAIN",
            "isApproved" to true,
            "isSuspended" to false
        )
        ShadowLooper.idleMainLooper()

        assertFalse(
            "Role string 'SuperAdmin' on maduemeziachinedu6 must NOT confer System Admin if isSystemAdmin is false",
            viewModel.isCurrentUserSystemAdmin()
        )
        assertFalse(viewModel.isSystemAdmin.value)

        // Test with role "Admin"
        testRemote.profileFlow.value = mapOf(
            "uid" to uid,
            "email" to "maduemeziachinedu6@gmail.com",
            "displayName" to "Chinedu User",
            "role" to "Admin",
            "isSystemAdmin" to false,
            "branchId" to "B_MAIN",
            "isApproved" to true,
            "isSuspended" to false
        )
        ShadowLooper.idleMainLooper()

        assertFalse(
            "Role string 'Admin' on maduemeziachinedu6 must NOT confer System Admin if isSystemAdmin is false",
            viewModel.isCurrentUserSystemAdmin()
        )
        assertFalse(viewModel.isSystemAdmin.value)
    }

    @Test
    fun testAdminRoleOnlyCannotConferSystemAdmin() = runBlocking {
        val uid = "user_role_admin_only"
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = uid,
                email = "admin.role@careflux.internal",
                displayName = "Role Admin User",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        ShadowLooper.idleMainLooper()

        testRemote.profileFlow.value = mapOf(
            "uid" to uid,
            "email" to "admin.role@careflux.internal",
            "role" to "Admin",
            "isSystemAdmin" to false,
            "branchId" to "B_MAIN",
            "isApproved" to true,
            "isSuspended" to false
        )
        ShadowLooper.idleMainLooper()

        assertFalse(
            "role = 'Admin' with isSystemAdmin = false must be denied System Admin authority",
            viewModel.isCurrentUserSystemAdmin()
        )
        assertFalse(viewModel.isSystemAdmin.value)
    }

    @Test
    fun testSuperAdminRoleOnlyCannotConferSystemAdmin() = runBlocking {
        val uid = "user_role_superadmin_only"
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = uid,
                email = "superadmin.role@careflux.internal",
                displayName = "Role SuperAdmin User",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        ShadowLooper.idleMainLooper()

        testRemote.profileFlow.value = mapOf(
            "uid" to uid,
            "email" to "superadmin.role@careflux.internal",
            "role" to "SuperAdmin",
            "isSystemAdmin" to false,
            "branchId" to "B_MAIN",
            "isApproved" to true,
            "isSuspended" to false
        )
        ShadowLooper.idleMainLooper()

        assertFalse(
            "role = 'SuperAdmin' with isSystemAdmin = false must be denied System Admin authority",
            viewModel.isCurrentUserSystemAdmin()
        )
        assertFalse(viewModel.isSystemAdmin.value)
    }

    @Test
    fun testSystemAdminRoleStringOnlyCannotConferSystemAdmin() = runBlocking {
        val uid = "user_role_systemadmin_string_only"
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = uid,
                email = "systemadmin.role@careflux.internal",
                displayName = "Role SystemAdmin String User",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        ShadowLooper.idleMainLooper()

        testRemote.profileFlow.value = mapOf(
            "uid" to uid,
            "email" to "systemadmin.role@careflux.internal",
            "role" to "SystemAdmin",
            "isSystemAdmin" to false,
            "branchId" to "B_MAIN",
            "isApproved" to true,
            "isSuspended" to false
        )
        ShadowLooper.idleMainLooper()

        assertFalse(
            "role = 'SystemAdmin' string with isSystemAdmin = false must be denied System Admin authority",
            viewModel.isCurrentUserSystemAdmin()
        )
        assertFalse(viewModel.isSystemAdmin.value)
    }

    @Test
    fun testBranchManagerRoleCannotConferSystemAdmin() = runBlocking {
        val uid = "user_branch_manager_only"
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = uid,
                email = "branch.manager@careflux.internal",
                displayName = "Branch Manager User",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        ShadowLooper.idleMainLooper()

        testRemote.profileFlow.value = mapOf(
            "uid" to uid,
            "email" to "branch.manager@careflux.internal",
            "role" to "Branch Manager",
            "isSystemAdmin" to false,
            "branchId" to "B_BRANCH_1",
            "isApproved" to true,
            "isSuspended" to false
        )
        ShadowLooper.idleMainLooper()

        assertFalse(
            "role = 'Branch Manager' must NOT be treated as System Admin",
            viewModel.isCurrentUserSystemAdmin()
        )
        assertFalse(viewModel.isSystemAdmin.value)
    }

    @Test
    fun testDeviceIdentityOrConfigCannotConferSystemAdmin() = runBlocking {
        val uid = "standard_pharmacist_device_spoof"
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = uid,
                email = "pharmacist@careflux.internal",
                displayName = "Standard Pharmacist",
                isEmailVerified = true
            )
        )

        // Inject master device configurations into preferences or device state
        val prefs = app.getSharedPreferences("careflux_device_config", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("device_role", "MasterAdminDevice")
            .putBoolean("is_admin_node", true)
            .commit()

        val viewModel = PharmacyViewModel(app)
        ShadowLooper.idleMainLooper()

        testRemote.profileFlow.value = mapOf(
            "uid" to uid,
            "email" to "pharmacist@careflux.internal",
            "role" to "Pharmacist",
            "isSystemAdmin" to false,
            "branchId" to "B_MAIN",
            "isApproved" to true,
            "isSuspended" to false
        )
        ShadowLooper.idleMainLooper()

        assertFalse(
            "Device-based configuration or hardware identity must NOT elevate user to System Admin",
            viewModel.isCurrentUserSystemAdmin()
        )
        assertFalse(viewModel.isSystemAdmin.value)
    }

    @Test
    fun testSystemAdminCannotBePersistedOrSpoofedViaSharedPreferences() = runBlocking {
        // Attempt to spoof system admin privilege by inserting cached flag into SharedPreferences
        val prefs = app.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("cached_is_system_admin", true).commit()

        val appPrefs = app.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        appPrefs.edit().putBoolean("cached_is_system_admin", true).commit()

        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = "attacker_uid",
                email = "attacker@malicious.internal",
                displayName = "Attacker User",
                isEmailVerified = true
            )
        )

        // Initialize ViewModel after tampering with SharedPreferences
        val viewModel = PharmacyViewModel(app)
        ShadowLooper.idleMainLooper()

        assertFalse(
            "System Admin authority must NOT be read from SharedPreferences",
            viewModel.isCurrentUserSystemAdmin()
        )
        assertFalse(
            "isSystemAdmin StateFlow must remain false despite SharedPreferences spoofing",
            viewModel.isSystemAdmin.value
        )
    }

    @Test
    fun testSystemAdminGrantedAuthoritativelyViaProfileStream() = runBlocking {
        val adminUid = "authoritative_admin_uid"
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = adminUid,
                email = "verified.admin@careflux.internal",
                displayName = "Verified Admin",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        ShadowLooper.idleMainLooper()

        // Prior to authoritative profile load, must be false
        assertFalse(viewModel.isCurrentUserSystemAdmin())

        // Remote profile stream emits authoritative isSystemAdmin == true
        testRemote.profileFlow.value = mapOf(
            "uid" to adminUid,
            "email" to "verified.admin@careflux.internal",
            "displayName" to "Verified Admin",
            "isSystemAdmin" to true,
            "role" to "Admin",
            "branchId" to "B_MAIN",
            "isApproved" to true,
            "isSuspended" to false
        )

        ShadowLooper.idleMainLooper()

        assertTrue(
            "User must be recognized as System Admin when authoritative remote profile has isSystemAdmin == true",
            viewModel.isCurrentUserSystemAdmin()
        )
        assertTrue(
            "isSystemAdmin StateFlow must reflect true",
            viewModel.isSystemAdmin.value
        )
    }

    @Test
    fun testSystemAdminRevokedWhenProfileHasIsSystemAdminFalse() = runBlocking {
        val adminUid = "revocable_admin_uid"
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = adminUid,
                email = "admin.demoted@careflux.internal",
                displayName = "Demoted Admin",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        ShadowLooper.idleMainLooper()

        // Start as System Admin
        testRemote.profileFlow.value = mapOf(
            "uid" to adminUid,
            "isSystemAdmin" to true,
            "role" to "Admin",
            "branchId" to "B_MAIN",
            "isApproved" to true,
            "isSuspended" to false
        )
        ShadowLooper.idleMainLooper()
        assertTrue(viewModel.isCurrentUserSystemAdmin())

        // Remote profile stream emits isSystemAdmin == false (demotion)
        testRemote.profileFlow.value = mapOf(
            "uid" to adminUid,
            "isSystemAdmin" to false,
            "role" to "Pharmacist",
            "branchId" to "B_MAIN",
            "isApproved" to true,
            "isSuspended" to false
        )
        ShadowLooper.idleMainLooper()

        assertFalse(
            "System Admin privilege must be immediately revoked when authoritative profile sets isSystemAdmin == false",
            viewModel.isCurrentUserSystemAdmin()
        )
        assertFalse(viewModel.isSystemAdmin.value)
    }

    @Test
    fun testSystemAdminRevokedWhenProfileSnapshotIsMissing() = runBlocking {
        val adminUid = "deleted_admin_uid"
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = adminUid,
                email = "deleted.admin@careflux.internal",
                displayName = "Deleted Admin",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        ShadowLooper.idleMainLooper()

        // Start as System Admin
        testRemote.profileFlow.value = mapOf(
            "uid" to adminUid,
            "isSystemAdmin" to true,
            "role" to "Admin",
            "branchId" to "B_MAIN",
            "isApproved" to true,
            "isSuspended" to false
        )
        ShadowLooper.idleMainLooper()
        assertTrue(viewModel.isCurrentUserSystemAdmin())

        // Document deleted or missing in remote Firestore
        testRemote.profileFlow.value = null
        ShadowLooper.idleMainLooper()

        assertFalse(
            "System Admin privilege must be revoked when profile document snapshot is null",
            viewModel.isCurrentUserSystemAdmin()
        )
        assertFalse(viewModel.isSystemAdmin.value)
    }

    @Test
    fun testSystemAdminClearedOnLogout() = runBlocking {
        val adminUid = "logout_admin_uid"
        AuthRepository.setTestCurrentUser(
            AuthUser(
                uid = adminUid,
                email = "logout.admin@careflux.internal",
                displayName = "Logout Admin",
                isEmailVerified = true
            )
        )

        val viewModel = PharmacyViewModel(app)
        ShadowLooper.idleMainLooper()

        testRemote.profileFlow.value = mapOf(
            "uid" to adminUid,
            "isSystemAdmin" to true,
            "role" to "Admin",
            "branchId" to "B_MAIN",
            "isApproved" to true,
            "isSuspended" to false
        )
        ShadowLooper.idleMainLooper()
        assertTrue(viewModel.isCurrentUserSystemAdmin())

        // Execute logout
        viewModel.handleUserLoggedOut()
        ShadowLooper.idleMainLooper()

        assertFalse(
            "System Admin privilege must be reset to false on logout",
            viewModel.isCurrentUserSystemAdmin()
        )
        assertFalse(viewModel.isSystemAdmin.value)

        // Verify SharedPreferences has no cached admin state
        val prefs = app.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
        assertFalse(
            "cached_is_system_admin must not remain in SharedPreferences after logout",
            prefs.contains("cached_is_system_admin")
        )
    }

    @Test
    fun testNewlyProvisionedBranchReceivesIntendedFeatureFlagDefaults() {
        val branchMap = FirestoreRemoteDataSourceImpl.buildInitialBranchMap(
            finalBranchCode = "CF-100200",
            pharmacyId = "pharmacy_test_100200",
            cleanName = "Careflux Test Pharmacy",
            cleanLga = "Ikeja",
            cleanState = "Lagos",
            uid = "new_manager_uid",
            displayName = "New Manager",
            email = "new.manager@careflux.org"
        )

        // Must NOT blindly enable all seven flags
        assertEquals("aiContentEnabled must default to false", false, branchMap["aiContentEnabled"])
        assertEquals("carefluxAiEnabled must default to false", false, branchMap["carefluxAiEnabled"])
        assertEquals("clinicalEnabled must default to false", false, branchMap["clinicalEnabled"])
        assertEquals("messagingEnabled must default to false", false, branchMap["messagingEnabled"])
        assertEquals("triageEnabled must default to false", false, branchMap["triageEnabled"])
        assertEquals("marketplaceEnabled must default to false", false, branchMap["marketplaceEnabled"])
        assertEquals("procurementEnabled must default to false", false, branchMap["procurementEnabled"])

        // Metadata and active status must be preserved
        assertEquals("CF-100200", branchMap["id"])
        assertEquals("pharmacy_test_100200", branchMap["pharmacyId"])
        assertEquals("Careflux Test Pharmacy", branchMap["name"])
        assertEquals(true, branchMap["isActive"])
        assertEquals("new_manager_uid", branchMap["createdBy"])
        assertEquals("new_manager_uid", branchMap["managerId"])
    }
}

// Minimal RemoteDataSource mock with controllable profileFlow for testing
class ProfileControllableRemoteDataSource : RemoteDataSource {
    val profileFlow = MutableStateFlow<Map<String, Any>?>(null)

    override fun observePharmacist(uid: String) = profileFlow
    override fun getCurrentUserUid(): String? = null
    override fun getCurrentUserEmail(): String? = null
    override suspend fun getPharmacistBranchId(uid: String): String? = null
    override suspend fun getPharmacistRole(uid: String): String? = "Pharmacist"
    override suspend fun getPharmacistIsSystemAdmin(uid: String): Boolean = profileFlow.value?.get("isSystemAdmin") as? Boolean ?: false
    override fun observeBranchSettings(branchId: String) = kotlinx.coroutines.flow.emptyFlow<Map<String, Any>?>()
    override fun observeStaffMembers(branchId: String) = kotlinx.coroutines.flow.emptyFlow<List<Map<String, Any>>>()
    override fun observeBranchInventory(branchId: String) = kotlinx.coroutines.flow.emptyFlow<List<Map<String, Any>>>()
    override fun observeBranchCustomers(branchId: String) = kotlinx.coroutines.flow.emptyFlow<List<Map<String, Any>>>()
    override fun observeBranchCustomerMedications(branchId: String) = kotlinx.coroutines.flow.emptyFlow<List<Map<String, Any>>>()
    override fun observeBranchInterventions(branchId: String) = kotlinx.coroutines.flow.emptyFlow<List<Map<String, Any>>>()
    override fun observeBranchOperationTasks(branchId: String) = kotlinx.coroutines.flow.emptyFlow<List<Map<String, Any>>>()
    override fun observeBranchReceipts(branchId: String) = kotlinx.coroutines.flow.emptyFlow<List<Map<String, Any>>>()
    override fun observeBranchAuditLogs(branchId: String) = kotlinx.coroutines.flow.emptyFlow<List<Map<String, Any>>>()
    override fun observeAllPharmacists() = kotlinx.coroutines.flow.emptyFlow<List<Map<String, Any>>>()
    override fun observeAllBranches() = kotlinx.coroutines.flow.emptyFlow<List<Map<String, Any>>>()
    override fun observeDeviceConfigs() = kotlinx.coroutines.flow.emptyFlow<List<Map<String, Any>>>()
    override fun observeDeviceConfig(deviceId: String) = kotlinx.coroutines.flow.emptyFlow<Map<String, Any>?>()
    override fun observeExpiryRescueListings() = kotlinx.coroutines.flow.emptyFlow<List<Map<String, Any>>>()
    override fun observeKeyCreationRequests() = kotlinx.coroutines.flow.emptyFlow<List<Map<String, Any>>>()
    override fun observeCanonicalProducts() = kotlinx.coroutines.flow.emptyFlow<List<Map<String, Any>>>()
    override fun observeAdminAuditLogs() = kotlinx.coroutines.flow.emptyFlow<List<Map<String, Any>>>()
    override fun observeMedicationSales(branchId: String) = kotlinx.coroutines.flow.emptyFlow<List<Map<String, Any>>>()

    override suspend fun getDocument(collection: String, documentId: String): Result<Map<String, Any>?> = Result.success(null)
    override suspend fun getDocumentsWhereEquals(collection: String, field: String, value: Any): Result<List<Map<String, Any>>> = Result.success(emptyList())
    override suspend fun getDocumentsWhereEqualsPreservingPayloadId(collection: String, field: String, value: Any): Result<List<Map<String, Any>>> = Result.success(emptyList())

    override suspend fun getAllDocuments(collection: String): Result<List<Map<String, Any>>> = Result.success(emptyList())
    override suspend fun upsertDocument(collection: String, documentId: String, data: Map<String, Any?>): Result<Unit> = Result.success(Unit)
    override suspend fun upsertBatchWithVersionCheck(collection: String, documentId: String, data: Map<String, Any?>, localVersion: Long): Result<Unit> = Result.success(Unit)
    override suspend fun addDocument(collection: String, data: Map<String, Any?>): Result<String> = Result.success("id_123")
    override suspend fun deleteDocument(collection: String, documentId: String): Result<Unit> = Result.success(Unit)
    override suspend fun claimRescueListing(listingId: String, deviceId: String, deviceModel: String): Result<Boolean> = Result.success(true)
    override suspend fun updateStaffCredentials(staffUid: String, staffEmail: String?, newRole: String, isApproved: Boolean): Result<Unit> = Result.success(Unit)
    override suspend fun joinBranch(uid: String, email: String, displayName: String, phoneNumber: String, branchCode: String, deviceId: String, deviceModel: String, requestedRole: String): Result<Pair<String, String>> = Result.success(Pair("Branch", requestedRole))
    override suspend fun registerBranch(uid: String, email: String, displayName: String, phoneNumber: String, name: String, lga: String, state: String, deviceId: String, deviceModel: String): Result<String> = Result.success("CF-000000")
    override suspend fun deleteBranch(branchId: String): Result<Unit> = Result.success(Unit)
    override suspend fun deleteDeviceNode(nodeId: String): Result<Unit> = Result.success(Unit)
    override suspend fun appointManager(branchId: String, branchName: String, pharmacistUid: String, pharmacistName: String, pharmacistEmail: String): Result<Unit> = Result.success(Unit)
    override suspend fun switchActiveBranch(uid: String, branchId: String, branchName: String): Result<Unit> = Result.success(Unit)
    override suspend fun saveUserBranchAccessRemote(uid: String, branchId: String, data: Map<String, Any?>): Result<Unit> = Result.success(Unit)
    override suspend fun updateBranchDetails(branchId: String, newName: String, newLga: String, newState: String): Result<Unit> = Result.success(Unit)
    override suspend fun updateBranchFeatures(branchId: String, features: Map<String, Boolean>): Result<Unit> = Result.success(Unit)
    override suspend fun deletePharmacist(pharmacistUid: String, branchId: String?, role: String?): Result<Unit> = Result.success(Unit)
    override fun observeUserBranchAccess(uid: String): kotlinx.coroutines.flow.Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    override suspend fun getUserBranchAccessRemote(uid: String): Result<List<Map<String, Any>>> = Result.success(emptyList())
    override suspend fun syncSaleTransaction(request: com.example.data.sync.SaleSyncRequest): com.example.data.sync.SyncResult = com.example.data.sync.SyncResult(com.example.data.sync.SyncStatus.SYNCED, request.clientTransactionId, "id")
    override suspend fun logOutboundSms(logData: Map<String, Any?>): Result<Unit> = Result.success(Unit)
    override suspend fun registerDevice(deviceId: String, fcmToken: String?, currentUid: String?, currentRole: String?, currentBranchId: String?, isActive: Boolean): Result<Unit> = Result.success(Unit)
    override suspend fun updateDeviceToken(deviceId: String, fcmToken: String): Result<Unit> = Result.success(Unit)
    override suspend fun updateDeviceAssociation(deviceId: String, currentUid: String?, currentRole: String?, currentBranchId: String?, isActive: Boolean): Result<Unit> = Result.success(Unit)
    override suspend fun unregisterDevice(deviceId: String): Result<Unit> = Result.success(Unit)
}
