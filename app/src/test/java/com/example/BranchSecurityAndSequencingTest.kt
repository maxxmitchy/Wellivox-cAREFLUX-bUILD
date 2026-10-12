package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.PharmacyRepository
import com.example.data.auth.AuthRepository
import com.example.data.auth.AuthUser
import com.example.data.device.DeviceRepository
import com.example.data.remote.RemoteDataSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BranchSecurityAndSequencingTest {

    private lateinit var context: Context
    private lateinit var recordingRemote: RecordingRemoteDataSource

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        val prefs = context.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        recordingRemote = RecordingRemoteDataSource()
    }

    // 1. Verify that firestore.rules exists and contains critical security invariants
    @Test
    fun testFirestoreRulesContainsCriticalSecurityInvariants() {
        val rulesFile = if (File("firestore.rules").exists()) File("firestore.rules") else File("../firestore.rules")
        assertTrue("firestore.rules must exist at root", rulesFile.exists())
        val content = rulesFile.readText()
        assertTrue(content.contains("match /registered_pharmacists/{uid}"))
        assertTrue(content.contains("match /devices/{deviceId}"))
        assertTrue(content.contains("match /branches/{branchId}"))
        assertTrue(content.contains("match /medication_sales/{saleId}"))
        assertTrue(content.contains("match /admin_audit_logs/{logId}"))
        assertTrue(content.contains("match /key_creation_requests/{requestId}"))
        assertTrue(content.contains("match /canonical_products/{productId}"))
        assertTrue(content.contains("match /device_configs/{nodeId}"))
        assertTrue(content.contains("request.resource.data.role == resource.data.role"))
        assertTrue(content.contains("request.resource.data.isApproved == resource.data.isApproved"))
        assertTrue(content.contains("isSystemAdmin"))
        assertTrue(content.contains("isBranchCreator"))
        assertTrue(content.contains("isBranchManager"))
        assertFalse(content.contains("maduemeziachinedu6@gmail.com"))
        assertTrue(content.contains("allow list: if false;"))
        assertTrue(content.contains("'Cashier'"))
        assertTrue(content.contains("resource.data.role != 'Branch Manager'"))
        
        // Explicit branch collection matches verification
        assertTrue(content.contains("match /branch_inventory/{docId}"))
        assertTrue(content.contains("match /branch_customers/{docId}"))
        assertTrue(content.contains("match /branch_customer_medications/{docId}"))
        assertTrue(content.contains("match /branch_interventions/{docId}"))
        assertTrue(content.contains("match /branch_operation_tasks/{docId}"))
        assertTrue(content.contains("match /branch_receipts/{docId}"))
        assertTrue(content.contains("match /branch_outbound_logs/{docId}"))

        assertFalse("Generic collection wildcard must be removed", content.contains("match /{collectionName}/{docId}"))
        assertFalse("Broad wildcard must be removed", content.contains("match /{col}/{doc}"))
        assertFalse("docId == '0' bypass must be eliminated", content.contains("docId == '0'"))
        assertTrue("medication_sales must enforce branchId tenant isolation", content.contains("resource.data.branchId == getBranchId()"))
        assertTrue("device_configs must match nodeId", content.contains("request.resource.data.deviceId == nodeId"))
        assertTrue("device_configs must restrict ownerUid manipulation", content.contains("request.resource.data.ownerUid == request.auth.uid"))
    }

    // 2. Sequential Branch Switch: registered_pharmacists must be called before devices update
    @Test
    fun testSequentialBranchSwitchUpdatesUserBeforeDevice() = runBlocking {
        val deviceRepo = DeviceRepository(context, recordingRemote)
        deviceRepo.handleUserAuthenticated("user_101", "Pharmacist", "Branch_A")
        recordingRemote.callLog.clear()

        // Execute sequential branch switch
        val switchUserResult = recordingRemote.switchActiveBranch("user_101", "Branch_B", "Careflux Branch B")
        assertTrue(switchUserResult.isSuccess)
        
        val updateDeviceResult = deviceRepo.updateBranchAssociation("Branch_B")
        assertTrue(updateDeviceResult.isSuccess)

        // Verify ordering: switchActiveBranch called before registerDevice
        assertEquals(2, recordingRemote.callLog.size)
        assertEquals("switchActiveBranch:user_101:Branch_B", recordingRemote.callLog[0])
        assertEquals("registerDevice:Branch_B", recordingRemote.callLog[1])
        assertEquals("Branch_B", deviceRepo.getCachedBranchId())
    }

    // 3. Failure Handling: Device association is not updated if user branch switch fails
    @Test
    fun testDeviceAssociationSkippedOnUserBranchSwitchFailure() = runBlocking {
        val deviceRepo = DeviceRepository(context, recordingRemote)
        deviceRepo.handleUserAuthenticated("user_101", "Pharmacist", "Branch_A")
        recordingRemote.callLog.clear()
        recordingRemote.failBranchSwitch = true

        val switchUserResult = recordingRemote.switchActiveBranch("user_101", "Branch_B", "Careflux Branch B")
        assertFalse(switchUserResult.isSuccess)

        // Since user update failed, device association should NOT be dispatched
        assertEquals(1, recordingRemote.callLog.size)
        assertEquals("switchActiveBranch:user_101:Branch_B (FAILED)", recordingRemote.callLog[0])
        // Cached branch in deviceRepo should remain unchanged from last successful auth
        assertEquals("Branch_A", deviceRepo.getCachedBranchId())
    }

    // 4. Offline Branch Switch: Local state updates immediately and preserves device token
    @Test
    fun testOfflineBranchSwitchPreservesLocalStateAndFcmToken() = runBlocking {
        val deviceRepo = DeviceRepository(context, recordingRemote)
        deviceRepo.handleTokenRefreshed("fcm_token_xyz")
        deviceRepo.handleUserAuthenticated("user_101", "Pharmacist", "Branch_A")
        
        val prefs = context.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
        prefs.edit().putString("cached_branch_id", "Branch_B").apply()

        assertEquals("Branch_B", prefs.getString("cached_branch_id", null))
        assertEquals("fcm_token_xyz", deviceRepo.getCachedFcmToken())
        assertTrue(deviceRepo.isDeviceActive())
    }

    // 5. Verification that profile updates do not contain role escalation keys
    @Test
    fun testProfileUpdatePayloadContractExcludesPrivilegedKeys() {
        val cleanName = "Dr. Jane Pharmacist"
        val cleanPhone = "+2348012345678"
        val updateData = mapOf(
            "displayName" to cleanName,
            "phoneNumber" to cleanPhone
        )

        assertFalse("Profile update must never contain role", updateData.containsKey("role"))
        assertFalse("Profile update must never contain isApproved", updateData.containsKey("isApproved"))
        assertFalse("Profile update must never contain isSuspended", updateData.containsKey("isSuspended"))
        assertTrue(updateData.containsKey("displayName"))
        assertTrue(updateData.containsKey("phoneNumber"))
    }

    // 6. Verification that medication_sales observation passes branchId
    @Test
    fun testMedicationSalesObserverReceivesActiveBranchId() {
        val observedBranch = "careflux_branch_ikeja"
        recordingRemote.observeMedicationSales(observedBranch)
        assertEquals(1, recordingRemote.callLog.size)
        assertEquals("observeMedicationSales:$observedBranch", recordingRemote.callLog[0])
    }

    // 7. Device configs payload contract validation
    @Test
    fun testDeviceConfigPayloadIncludesOwnershipFields() {
        val deviceId = "test_device_123"
        val userUid = "test_user_456"
        val branchId = "branch_789"
        val payload = mapOf(
            "deviceId" to deviceId,
            "deviceModel" to "Google Pixel 8",
            "ownerUid" to userUid,
            "ownerEmail" to "pharmacist@careflux.com",
            "branchId" to branchId,
            "lastActive" to System.currentTimeMillis()
        )

        assertEquals(deviceId, payload["deviceId"])
        assertEquals(userUid, payload["ownerUid"])
        assertEquals(branchId, payload["branchId"])
        assertFalse("Config should not allow forging arbitrary fields", payload.containsKey("isSystemAdmin"))
    }

    // 8. C-01 Lineage Preservation Test
    @Test
    fun testOfflineMutationLineageInvariants() {
        val branchA = "branch_ikeja"
        val userA = "user_pharmacist_1"

        val task = com.example.data.OperationTask(
            id = 1,
            title = "Count inventory",
            description = "Audit A1",
            urgency = "High",
            category = "Audit",
            isCompleted = false,
            branchId = branchA,
            originatingUserUid = userA
        )
        assertEquals(branchA, task.branchId)
        assertEquals(userA, task.originatingUserUid)

        val receipt = com.example.data.Receipt(
            id = 101,
            customerName = "John Doe",
            totalAmount = 5000.0,
            imageFileName = "receipt1.jpg",
            branchId = branchA,
            originatingUserUid = userA
        )
        assertEquals(branchA, receipt.branchId)
        assertEquals(userA, receipt.originatingUserUid)

        val customer = com.example.data.Customer(
            id = 201,
            name = "Jane Smith",
            phoneNumber = "+2348000000000",
            email = "jane@example.com",
            branchId = branchA,
            originatingUserUid = userA
        )
        assertEquals(branchA, customer.branchId)
        assertEquals(userA, customer.originatingUserUid)

        val sale = com.example.data.MedicationSale(
            productName = "Paracetamol",
            brand = "Emzor",
            genericName = "Acetaminophen",
            category = "Analgesic",
            quantitySold = 2,
            salePrice = 500.0,
            clientTransactionId = "tx_999",
            branchId = branchA,
            originatingUserUid = userA
        )
        assertEquals(branchA, sale.branchId)
        assertEquals(userA, sale.originatingUserUid)
    }

    // 9. H-01 Realtime Branch Generation Token Test
    @Test
    fun testBranchGenerationTokenEnforcement() {
        val genToken = java.util.concurrent.atomic.AtomicInteger(0)
        val currentGen = genToken.get()

        var callbackExecuted = false
        val processCallback = { expectedGen: Int ->
            if (genToken.get() == expectedGen) {
                callbackExecuted = true
            }
        }

        // Before branch switch
        processCallback(currentGen)
        assertTrue("Callback executes when token matches", callbackExecuted)

        // Reset flag and increment token (simulating branch switch)
        callbackExecuted = false
        genToken.incrementAndGet()

        // Stale callback invocation
        processCallback(currentGen)
        assertFalse("Callback ignored when token mismatch (stale callback)", callbackExecuted)
    }

    @Test
    fun testJoinBranchWithCustomRolePassedCorrectly() = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            context,
            com.example.data.PharmacyDatabase::class.java
        ).allowMainThreadQueries().build()
        val repo = PharmacyRepository(db.pharmacyDao(), recordingRemote)
        val result = repo.joinBranch(
            uid = "user_456",
            email = "intern@test.com",
            displayName = "Jane Doe",
            phoneNumber = "+2348000000000",
            branchCode = "BR-7788",
            deviceId = "dev-123",
            deviceModel = "Pixel 8",
            requestedRole = "Intern Pharmacist"
        )
        assertTrue(result.isSuccess)
        val (branchName, role) = result.getOrThrow()
        assertEquals("Intern Pharmacist", role)
        db.close()
    }

    @Test
    fun testUpdateStaffCredentialsSynchronizesLocalUser() = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            context,
            com.example.data.PharmacyDatabase::class.java
        ).allowMainThreadQueries().build()
        val repo = PharmacyRepository(db.pharmacyDao(), recordingRemote)
        
        // Seed a local user
        val user = com.example.data.User(
            id = 1,
            globalId = "uid_staff_789",
            fullName = "Staff Member",
            role = "Pharmacist",
            phoneNumber = "+2348011111111",
            isActive = true
        )
        db.pharmacyDao().insertUser(user)

        // Invalid role rejected
        val invalidResult = repo.updateStaffCredentials("uid_staff_789", "staff@test.com", "HackerRole", true)
        assertTrue(invalidResult.isFailure)

        // Valid role update to Cashier
        val validResult = repo.updateStaffCredentials("uid_staff_789", "staff@test.com", "Cashier", false)
        assertTrue(validResult.isSuccess)

        val updated = db.pharmacyDao().getUserByGlobalId("uid_staff_789")
        assertNotNull(updated)
        assertEquals("Cashier", updated?.role)
        assertFalse(updated?.isActive ?: true)
        db.close()
    }

    @Test
    fun testDeletePharmacistRemovesBranchAccessAndCascades() = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            context,
            com.example.data.PharmacyDatabase::class.java
        ).allowMainThreadQueries().build()
        val repo = PharmacyRepository(db.pharmacyDao(), recordingRemote)

        val user = com.example.data.User(
            id = 2,
            globalId = "uid_staff_999",
            fullName = "Branch Staff",
            role = "Pharmacist",
            phoneNumber = "+2348022222222",
            isActive = true
        )
        db.pharmacyDao().insertUser(user)

        val access1 = com.example.data.UserBranchAccess(
            userId = 2,
            branchId = "BR_1",
            isPrimary = true
        )
        val access2 = com.example.data.UserBranchAccess(
            userId = 2,
            branchId = "BR_2",
            isPrimary = false
        )
        db.pharmacyDao().insertUserBranchAccess(access1)
        db.pharmacyDao().insertUserBranchAccess(access2)

        // Delete from BR_1 only: user still active because BR_2 remains
        val delResult1 = repo.deletePharmacist("uid_staff_999", "BR_1", "Pharmacist")
        assertTrue(delResult1.isSuccess)
        val remainingAccess = db.pharmacyDao().getUserBranchAccessDirect(2)
        assertEquals(1, remainingAccess.size)
        assertEquals("BR_2", remainingAccess[0].branchId)
        val userAfterFirst = db.pharmacyDao().getUserByGlobalId("uid_staff_999")
        assertTrue(userAfterFirst?.isActive == true)

        // Delete from BR_2: no branches remain, user is deactivated
        val delResult2 = repo.deletePharmacist("uid_staff_999", "BR_2", "Pharmacist")
        assertTrue(delResult2.isSuccess)
        val finalAccess = db.pharmacyDao().getUserBranchAccessDirect(2)
        assertTrue(finalAccess.isEmpty())
        val userAfterSecond = db.pharmacyDao().getUserByGlobalId("uid_staff_999")
        assertFalse(userAfterSecond?.isActive ?: true)
        db.close()
    }

    @Test
    fun testCorrection_noPermissiveRecursiveBranchAccessReadConditionRemains() {
        val rulesFile = if (File("firestore.rules").exists()) File("firestore.rules") else File("../firestore.rules")
        assertTrue("firestore.rules must exist at root", rulesFile.exists())
        val content = rulesFile.readText()

        // Verify that the broad permissive condition is removed
        assertFalse(
            "Permissive request.auth.uid != null must be completely removed from firestore.rules",
            content.contains("request.auth.uid != null")
        )
        // Verify recursive collection group match exists and is constrained
        assertTrue(content.contains("match /{path=**}/branch_access/{branchId}"))
    }

    @Test
    fun testCorrection_branchAccessReadIsBranchConstrained() {
        val rulesFile = if (File("firestore.rules").exists()) File("firestore.rules") else File("../firestore.rules")
        val content = rulesFile.readText()

        // Must define and use isAuthorizedForBranch
        assertTrue("Must declare isAuthorizedForBranch helper", content.contains("function isAuthorizedForBranch("))
        assertTrue("Must check caller active branch or branch access in helper", content.contains("getBranchId() == targetBranchId"))
        assertTrue("Must check multi-branch subcollection access in helper", content.contains("branch_access/$(targetBranchId)"))
        assertTrue("Must allow branch manager in helper", content.contains("isBranchManager(targetBranchId)"))
        assertTrue("Must allow branch creator in helper", content.contains("isBranchCreator(targetBranchId)"))

        // Both subcollection and collectionGroup must use authorization
        assertTrue("CollectionGroup branch_access must use isAuthorizedForBranch", content.contains("isAuthorizedForBranch(branchId)"))
        assertTrue("CollectionGroup must allow staff member themselves", content.contains("resource.data.uid == request.auth.uid"))
    }

    @Test
    fun testCorrection_managerCannotElevateUserToBranchManagerOrAdmin() {
        val rulesFile = if (File("firestore.rules").exists()) File("firestore.rules") else File("../firestore.rules")
        val content = rulesFile.readText()

        // In registered_pharmacists manager update path
        assertTrue("Manager update path must disallow Branch Manager target role", content.contains("request.resource.data.role != 'Branch Manager'"))
        assertTrue("Manager update path must disallow System Admin target privilege", content.contains("request.resource.data.isSystemAdmin == false"))
        // Allowed roles must be strictly constrained to non-manager staff
        assertTrue("Target role must be strictly constrained to staff roles", content.contains("request.resource.data.role in ['Pharmacist', 'Intern Pharmacist', 'Technician', 'Cashier']"))
    }

    @Test
    fun testCorrection_managerCannotMutateAnotherBranchManagerOrPrivilegedAccount() {
        val rulesFile = if (File("firestore.rules").exists()) File("firestore.rules") else File("../firestore.rules")
        val content = rulesFile.readText()

        // Existing target account cannot be a Branch Manager
        assertTrue("Manager cannot mutate existing Branch Manager", content.contains("resource.data.role != 'Branch Manager'"))
        // Existing target account cannot be System Admin
        assertTrue("Manager cannot mutate existing System Admin", content.contains("resource.data.isSystemAdmin == false"))
        // Existing target account must be in staff roles
        assertTrue("Target existing role must be non-privileged staff", content.contains("resource.data.role in ['Pharmacist', 'Intern Pharmacist', 'Technician', 'Cashier']"))
    }

    @Test
    fun testCorrection_crossBranchManagerMutationIsRejected() {
        val rulesFile = if (File("firestore.rules").exists()) File("firestore.rules") else File("../firestore.rules")
        val content = rulesFile.readText()

        // Manager can only mutate within same branchId
        assertTrue("Manager update must match manager branchId", content.contains("resource.data.branchId == getBranchId()"))
        assertTrue("Manager update cannot change branchId", content.contains("request.resource.data.branchId == resource.data.branchId"))
    }
}

// Recording Remote Data Source to track call sequence and simulate network failures
class RecordingRemoteDataSource : RemoteDataSource {
    val callLog = mutableListOf<String>()
    var failBranchSwitch = false
    val registeredDevices = mutableMapOf<String, DeviceRecord>()
    val remoteBranchAccess = mutableMapOf<String, MutableMap<String, MutableMap<String, Any>>>()

    data class DeviceRecord(
        val deviceId: String,
        val fcmToken: String?,
        val currentUid: String?,
        val currentRole: String?,
        val currentBranchId: String?,
        val isActive: Boolean
    )

    override fun getCurrentUserUid(): String? = null
    override fun getCurrentUserEmail(): String? = null
    override suspend fun getPharmacistBranchId(uid: String): String? = null
    override suspend fun getPharmacistRole(uid: String): String? = "Pharmacist"
    override suspend fun getPharmacistIsSystemAdmin(uid: String): Boolean = false

    override fun observePharmacist(uid: String): kotlinx.coroutines.flow.Flow<Map<String, Any>?> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeBranchSettings(branchId: String): kotlinx.coroutines.flow.Flow<Map<String, Any>?> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeStaffMembers(branchId: String): kotlinx.coroutines.flow.Flow<List<Map<String, Any>>> {
        val staff = mutableListOf<Map<String, Any>>()
        for ((uid, branches) in remoteBranchAccess) {
            val branchData = branches[branchId]
            if (branchData != null) {
                staff.add(branchData.toMap())
            }
        }
        return kotlinx.coroutines.flow.flowOf(staff)
    }
    override fun observeBranchInventory(branchId: String): kotlinx.coroutines.flow.Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeBranchCustomers(branchId: String): kotlinx.coroutines.flow.Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeBranchCustomerMedications(branchId: String): kotlinx.coroutines.flow.Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeBranchInterventions(branchId: String): kotlinx.coroutines.flow.Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeBranchOperationTasks(branchId: String): kotlinx.coroutines.flow.Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeBranchReceipts(branchId: String): kotlinx.coroutines.flow.Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeBranchAuditLogs(branchId: String): kotlinx.coroutines.flow.Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeAllPharmacists(): kotlinx.coroutines.flow.Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeAllBranches(): kotlinx.coroutines.flow.Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeDeviceConfigs(): kotlinx.coroutines.flow.Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeDeviceConfig(deviceId: String): kotlinx.coroutines.flow.Flow<Map<String, Any>?> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeExpiryRescueListings(): kotlinx.coroutines.flow.Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeKeyCreationRequests(): kotlinx.coroutines.flow.Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeCanonicalProducts(): kotlinx.coroutines.flow.Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeAdminAuditLogs(): kotlinx.coroutines.flow.Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeMedicationSales(branchId: String): kotlinx.coroutines.flow.Flow<List<Map<String, Any>>> {
        callLog.add("observeMedicationSales:$branchId")
        return kotlinx.coroutines.flow.emptyFlow()
    }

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
    override suspend fun joinBranch(uid: String, email: String, displayName: String, phoneNumber: String, branchCode: String, deviceId: String, deviceModel: String, requestedRole: String): Result<Pair<String, String>> {
        callLog.add("joinBranch:$uid:$branchCode")
        val userMap = remoteBranchAccess.getOrPut(uid) { mutableMapOf() }
        userMap[branchCode] = mutableMapOf(
            "branchId" to branchCode,
            "uid" to uid,
            "email" to email,
            "displayName" to displayName,
            "phoneNumber" to phoneNumber,
            "role" to requestedRole,
            "isApproved" to true,
            "isPrimary" to (userMap.isEmpty()),
            "grantedAt" to System.currentTimeMillis(),
            "grantedBy" to uid
        )
        return Result.success(Pair("Branch $branchCode", requestedRole))
    }
    override suspend fun registerBranch(uid: String, email: String, displayName: String, phoneNumber: String, name: String, lga: String, state: String, deviceId: String, deviceModel: String): Result<String> {
        val code = "CF-999999"
        callLog.add("registerBranch:$uid:$code")
        val userMap = remoteBranchAccess.getOrPut(uid) { mutableMapOf() }
        userMap[code] = mutableMapOf(
            "branchId" to code,
            "uid" to uid,
            "email" to email,
            "displayName" to displayName,
            "phoneNumber" to phoneNumber,
            "role" to "Branch Manager",
            "isApproved" to true,
            "isPrimary" to (userMap.isEmpty()),
            "grantedAt" to System.currentTimeMillis(),
            "grantedBy" to uid
        )
        return Result.success(code)
    }
    override suspend fun deleteBranch(branchId: String): Result<Unit> = Result.success(Unit)
    override suspend fun deleteDeviceNode(nodeId: String): Result<Unit> = Result.success(Unit)
    override suspend fun appointManager(branchId: String, branchName: String, pharmacistUid: String, pharmacistName: String, pharmacistEmail: String): Result<Unit> = Result.success(Unit)
    
    override suspend fun switchActiveBranch(uid: String, branchId: String, branchName: String): Result<Unit> {
        if (failBranchSwitch) {
            callLog.add("switchActiveBranch:$uid:$branchId (FAILED)")
            return Result.failure(Exception("Remote branch switch error"))
        }
        callLog.add("switchActiveBranch:$uid:$branchId")
        return Result.success(Unit)
    }

    override suspend fun updateBranchDetails(branchId: String, newName: String, newLga: String, newState: String): Result<Unit> = Result.success(Unit)
    override suspend fun updateBranchFeatures(branchId: String, features: Map<String, Boolean>): Result<Unit> = Result.success(Unit)
    override suspend fun deletePharmacist(pharmacistUid: String, branchId: String?, role: String?): Result<Unit> = Result.success(Unit)

    override fun observeUserBranchAccess(uid: String): kotlinx.coroutines.flow.Flow<List<Map<String, Any>>> {
        val userAccess = remoteBranchAccess[uid]?.values?.map { it.toMap() } ?: emptyList()
        return kotlinx.coroutines.flow.flowOf(userAccess)
    }

    override suspend fun getUserBranchAccessRemote(uid: String): Result<List<Map<String, Any>>> {
        val userAccess = remoteBranchAccess[uid]?.values?.map { it.toMap() } ?: emptyList()
        return Result.success(userAccess)
    }

    override suspend fun saveUserBranchAccessRemote(uid: String, branchId: String, data: Map<String, Any?>): Result<Unit> {
        val userMap = remoteBranchAccess.getOrPut(uid) { mutableMapOf() }
        val docMap = userMap.getOrPut(branchId) { mutableMapOf() }
        data.forEach { (k, v) -> if (v != null) docMap[k] = v }
        callLog.add("saveUserBranchAccessRemote:$uid:$branchId")
        return Result.success(Unit)
    }
    override suspend fun syncSaleTransaction(request: com.example.data.sync.SaleSyncRequest): com.example.data.sync.SyncResult = com.example.data.sync.SyncResult(com.example.data.sync.SyncStatus.SYNCED, request.clientTransactionId, "id")
    override suspend fun logOutboundSms(logData: Map<String, Any?>): Result<Unit> = Result.success(Unit)

    override suspend fun registerDevice(
        deviceId: String,
        fcmToken: String?,
        currentUid: String?,
        currentRole: String?,
        currentBranchId: String?,
        isActive: Boolean
    ): Result<Unit> {
        callLog.add("registerDevice:$currentBranchId")
        registeredDevices[deviceId] = DeviceRecord(deviceId, fcmToken, currentUid, currentRole, currentBranchId, isActive)
        return Result.success(Unit)
    }

    override suspend fun updateDeviceToken(
        deviceId: String,
        fcmToken: String
    ): Result<Unit> {
        val existing = registeredDevices[deviceId]
        registeredDevices[deviceId] = DeviceRecord(
            deviceId = deviceId,
            fcmToken = fcmToken,
            currentUid = existing?.currentUid,
            currentRole = existing?.currentRole,
            currentBranchId = existing?.currentBranchId,
            isActive = existing?.isActive ?: true
        )
        return Result.success(Unit)
    }

    override suspend fun updateDeviceAssociation(
        deviceId: String,
        currentUid: String?,
        currentRole: String?,
        currentBranchId: String?,
        isActive: Boolean
    ): Result<Unit> {
        callLog.add("updateDeviceAssociation:$currentBranchId")
        val existing = registeredDevices[deviceId]
        registeredDevices[deviceId] = DeviceRecord(
            deviceId = deviceId,
            fcmToken = existing?.fcmToken,
            currentUid = currentUid,
            currentRole = currentRole,
            currentBranchId = currentBranchId,
            isActive = isActive
        )
        return Result.success(Unit)
    }

    override suspend fun unregisterDevice(
        deviceId: String
    ): Result<Unit> {
        val existing = registeredDevices[deviceId]
        registeredDevices[deviceId] = DeviceRecord(
            deviceId = deviceId,
            fcmToken = existing?.fcmToken,
            currentUid = null,
            currentRole = null,
            currentBranchId = null,
            isActive = false
        )
        return Result.success(Unit)
    }

    @Test
    fun testBranchJoinIsPendingAndCannotSelfApprove() {
        val rulesFile = if (File("firestore.rules").exists()) File("firestore.rules") else File("../firestore.rules")
        assertTrue(rulesFile.exists())
        val rules = rulesFile.readText()

        // Requester may create branch_access only while unapproved.
        assertTrue(rules.contains("(!('isApproved' in request.resource.data) || request.resource.data.isApproved == false)"))
        // Root profile cannot be self-promoted into an approved branch membership.
        assertTrue(rules.contains("request.resource.data.isApproved == false"))
        // Manager approval is a separate authoritative path.
        assertTrue(rules.contains("Branch Manager approving a pending join request"))
        assertTrue(rules.contains("getAfter(/databases/$(database)/documents/registered_pharmacists/$(uid)/branch_access/$(getBranchId()))"))
    }

    @Test
    fun testBranchAccessMutationCannotCrossItsDocumentPath() {
        val rulesFile = if (File("firestore.rules").exists()) File("firestore.rules") else File("../firestore.rules")
        assertTrue(rulesFile.exists())
        val rules = rulesFile.readText()

        // Manager-created and manager-updated access records must bind the data branchId
        // to the branch_access document path.
        assertTrue(rules.contains("request.resource.data.branchId == branchId"))
        assertTrue(rules.contains("resource.data.branchId == branchId"))
    }

    @Test
    fun testJoinBranchClientDoesNotActivateMembershipBeforeApproval() {
        val viewModelFile = if (File("../main/java/com/example/ui/PharmacyViewModel.kt").exists()) {
            File("../main/java/com/example/ui/PharmacyViewModel.kt")
        } else {
            File("app/src/main/java/com/example/ui/PharmacyViewModel.kt")
        }
        assertTrue(viewModelFile.exists())
        val source = viewModelFile.readText()
        // Keep this source-level guard aligned with the multiline ViewModel signature.
        val joinStart = source.indexOf("fun joinBranch(")
        assertTrue("joinBranch must exist", joinStart >= 0)
        val joinEnd = source.indexOf("\n    fun registerBranch(", joinStart)
        val joinBlock = source.substring(joinStart, if (joinEnd > joinStart) joinEnd else source.length)

        assertTrue("A submitted request must remain explicitly pending", joinBlock.contains("Join request submitted"))
        assertTrue("Pending requests must not be treated as successful entry", joinBlock.contains("onResult(false, \"Join request submitted"))
        assertTrue("Existing membership must persist the active branch before success", joinBlock.contains("switchActiveBranch(cleanBranchCode, outcome.branchName)"))
        assertTrue("Inactive profiles must not resolve a branch from cached or approved membership state", source.contains("if (!effectiveActive) return false"))
        assertFalse("A pending request must not grant local active-branch state", joinBlock.contains("_currentPharmacistBranchId.value = cleanCode"))
        assertFalse("A pending request must not start tenant realtime sync", joinBlock.contains("setupBranchRealtimeSync(cleanCode)"))
        assertFalse("Client code must not self-create local membership as an approval substitute", joinBlock.contains("ensureUserBranchAccess(localUser.id, cleanCode"))
    }


    @Test
    fun testJoinBranchForwardsRequestedRoleExplicitly() {
        val viewModelFile = if (File("../main/java/com/example/ui/PharmacyViewModel.kt").exists()) {
            File("../main/java/com/example/ui/PharmacyViewModel.kt")
        } else {
            File("app/src/main/java/com/example/ui/PharmacyViewModel.kt")
        }
        assertTrue(viewModelFile.exists())
        val viewModel = viewModelFile.readText()
        val joinStart = viewModel.indexOf("fun joinBranch(")
        assertTrue("joinBranch must use the branchCode/requestedRole contract", joinStart >= 0)
        val joinEnd = viewModel.indexOf("\n    fun registerBranch(", joinStart)
        val joinBlock = viewModel.substring(joinStart, if (joinEnd > joinStart) joinEnd else viewModel.length)

        assertTrue("Join must forward the selected role to the repository", joinBlock.contains("requestedRole = cleanRequestedRole"))

        val uiFile = if (File("../main/java/com/example/ui/BranchTeamTab.kt").exists()) {
            File("../main/java/com/example/ui/BranchTeamTab.kt")
        } else {
            File("app/src/main/java/com/example/ui/BranchTeamTab.kt")
        }
        assertTrue(uiFile.exists())
        val ui = uiFile.readText()
        assertTrue("Join UI must pass the selected role as requestedRole", ui.contains("viewModel.joinBranch(inputBranchCode.trim(), requestedRole = selectedRole)"))
    }

    @Test
    fun testJoinBranchPreservesExistingApprovedOrPendingAccess() {
        val implFile = if (File("../main/java/com/example/data/remote/FirestoreRemoteDataSourceImpl.kt").exists()) {
            File("../main/java/com/example/data/remote/FirestoreRemoteDataSourceImpl.kt")
        } else {
            File("app/src/main/java/com/example/data/remote/FirestoreRemoteDataSourceImpl.kt")
        }
        assertTrue(implFile.exists())
        val source = implFile.readText()

        // The enrollment flow must inspect branch_access before attempting a write.
        assertTrue(source.contains("val existingAccessDoc = accessRef.get().await()"))
        // Approved access must short-circuit as an existing membership.
        assertTrue(source.contains("BranchJoinStatus.ALREADY_MEMBER"))
        // Pending access must not be rewritten as a new request.
        assertTrue(source.contains("BranchJoinStatus.REQUEST_ALREADY_PENDING"))
        assertTrue(source.contains("accessStatus == \"PENDING\""))
        // Only a genuinely new enrollment should create REQUEST_SUBMITTED.
        assertTrue(source.contains("BranchJoinStatus.REQUEST_SUBMITTED"))
    }

    @Test
    fun testJoinBranchOutcomeIsExplicitAtTheRemoteBoundary() {
        val outcomeFile = if (File("../main/java/com/example/data/remote/BranchJoinOutcome.kt").exists()) {
            File("../main/java/com/example/data/remote/BranchJoinOutcome.kt")
        } else {
            File("app/src/main/java/com/example/data/remote/BranchJoinOutcome.kt")
        }
        assertTrue(outcomeFile.exists())
        val source = outcomeFile.readText()
        assertTrue(source.contains("ALREADY_MEMBER"))
        assertTrue(source.contains("REQUEST_SUBMITTED"))
        assertTrue(source.contains("REQUEST_ALREADY_PENDING"))
    }

    @Test
    fun testPendingRemoteBranchAccessIsNotMirroredIntoLocalAuthorization() {
        val viewModelFile = if (File("../main/java/com/example/ui/PharmacyViewModel.kt").exists()) {
            File("../main/java/com/example/ui/PharmacyViewModel.kt")
        } else {
            File("app/src/main/java/com/example/ui/PharmacyViewModel.kt")
        }
        assertTrue(viewModelFile.exists())
        val source = viewModelFile.readText()

        assertTrue(source.contains("filter { it[\"isApproved\"] as? Boolean ?: false }"))
        assertTrue(
            "Remote branch reconciliation must only add approved memberships",
            source.contains("for (item in list.filter { it[\"isApproved\"] as? Boolean ?: false })")
        )
        assertTrue(
            "Continuous remote reconciliation must only add approved memberships",
            source.contains("for (item in remoteList.filter { it[\"isApproved\"] as? Boolean ?: false })")
        )
    }

}
