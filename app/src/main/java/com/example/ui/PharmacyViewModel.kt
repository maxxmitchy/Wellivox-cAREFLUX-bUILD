package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.example.BuildConfig
import com.example.data.*
import com.example.domain.rescue.RescueHandoffCoordinator
import com.example.data.triage.*
import com.example.ui.components.operations.isInventoryWorkflowTask
import com.example.ui.components.operations.requiresVerification
import com.example.ui.components.operations.OperationTaskState
import com.example.ui.components.operations.resolveEffectiveState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import com.squareup.moshi.Types
import java.text.SimpleDateFormat
import java.util.*

data class CartItem(
    val inventoryItem: InventoryItem,
    var quantity: Int,
    var needsRefill: Boolean = true
)

data class CsvProductImportItem(
    val csvId: Int = 0,
    val name: String = "",
    val brand: String = "",
    val dosage: String = "",
    val category: String = "",
    val stockQuantity: Int = 0,
    val threshold: Int = 10,
    val price: Double = 0.0,
    val expiryDate: Long = 0L,
    val batchNumber: String = "",
    val supplier: String = "",
    val unitForm: String = ""
)

data class CsvProductDiscrepancy(
    val csvItem: CsvProductImportItem,
    val existingItem: InventoryItem
)

enum class CsvDiscrepancyAction {
    REPLACE,
    UPDATE_ADD_QTY,
    SKIP,
    REPLACE_ALL,
    UPDATE_ADD_QTY_ALL,
    SKIP_ALL
}

data class CsvImportSessionState(
    val discrepancies: List<CsvProductDiscrepancy> = emptyList(),
    val newItemsToImportDirectly: List<CsvProductImportItem> = emptyList(),
    val currentIndex: Int = 0,
    val replacedCount: Int = 0,
    val addedCount: Int = 0,
    val skippedCount: Int = 0,
    val directImportedCount: Int = 0,
    val isFinished: Boolean = false
)

data class WhatsAppTemplate(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val message: String
)

class PharmacyViewModel(application: Application) : AndroidViewModel(application) {

    val repository: PharmacyRepository = PharmacyRepository(PharmacyDatabase.getDatabase(application).pharmacyDao())
    val authRepository: com.example.data.auth.AuthRepository = com.example.data.auth.AuthRepository()
    val deviceRepository: com.example.data.device.DeviceRepository = com.example.data.device.DeviceRepository(application)
    private val prefs = application.getSharedPreferences("app_settings", Context.MODE_PRIVATE)

    // Remove any legacy personal Gemini credential previously stored on this device.
    init {
        prefs.edit().remove("custom_api_key").apply()
    }

    private var isFirstTaskSyncDone = false

    private val _areNotificationsEnabled = kotlinx.coroutines.flow.MutableStateFlow(prefs.getBoolean("notifications_enabled", true))
    val areNotificationsEnabled: StateFlow<Boolean> = _areNotificationsEnabled.asStateFlow()

    fun getNotificationsEnabled(): Boolean {
        return prefs.getBoolean("notifications_enabled", true)
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("notifications_enabled", enabled).apply()
        _areNotificationsEnabled.value = enabled
    }

    fun getNotificationPref(key: String, default: Boolean = true): Boolean {
        return prefs.getBoolean(key, default)
    }

    fun setNotificationPref(key: String, enabled: Boolean) {
        prefs.edit().putBoolean(key, enabled).apply()
    }

    private val _isProfileLoading = kotlinx.coroutines.flow.MutableStateFlow(prefs.getString("cached_branch_id", null) == null)
    val isProfileLoading: StateFlow<Boolean> = _isProfileLoading.asStateFlow()

    fun showLocalNotification(
        title: String,
        content: String,
        targetTab: String = "operations",
        targetSubTab: String? = "task_queue",
        targetTaskId: Long? = null,
        targetCustomerName: String? = null,
        urgency: com.example.util.NotificationUrgency = com.example.util.NotificationUrgency.STANDARD,
        targetRole: String? = null,
        targetBranchId: String? = null,
        dedupKey: String? = null
    ) {
        if (!getNotificationsEnabled()) return
        try {
            val context = getApplication<Application>().applicationContext
            com.example.util.SmartNotificationDispatcher.dispatchNotification(
                context = context,
                title = title,
                content = content,
                urgency = urgency,
                targetRole = targetRole,
                targetBranchId = targetBranchId,
                targetTab = targetTab,
                targetSubTab = targetSubTab,
                targetTaskId = targetTaskId,
                targetCustomerName = targetCustomerName,
                dedupKey = dedupKey
            )
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /** System-managed Gemini credential. Personal/user-supplied API keys are not supported. */
    fun getApiKey(): String = com.example.BuildConfig.GEMINI_API_KEY

    private val _isNdpaPledgeSigned = kotlinx.coroutines.flow.MutableStateFlow(prefs.getBoolean("ndpa_pledge_signed", false))
    val isNdpaPledgeSigned: StateFlow<Boolean> = _isNdpaPledgeSigned.asStateFlow()

    private val _activeHighlightTaskId = kotlinx.coroutines.flow.MutableStateFlow<Long?>(null)
    val activeHighlightTaskId: StateFlow<Long?> = _activeHighlightTaskId.asStateFlow()

    fun setHighlightTaskId(id: Long?) {
        _activeHighlightTaskId.value = id
    }

    fun clearHighlightTaskId() {
        _activeHighlightTaskId.value = null
    }

    fun signNdpaPledge(adminName: String) {
        prefs.edit().putBoolean("ndpa_pledge_signed", true).apply()
        _isNdpaPledgeSigned.value = true
        logAdminAction(
            admin = adminName,
            action = "SIGN_NDPA_COMPLIANCE_PLEDGE",
            nodeId = deviceId,
            nodeModel = android.os.Build.MODEL,
            reason = "Pharmacist $adminName signed the official Data Processing Agreement (DPA) and Nigeria Data Protection Act (NDPA) compliance pledge."
        )
    }

    private val _customTemplates = kotlinx.coroutines.flow.MutableStateFlow<List<WhatsAppTemplate>>(emptyList())

    val customTemplates: StateFlow<List<WhatsAppTemplate>> = _customTemplates.asStateFlow()

    // --- Communication & Messaging Workspace ---
    private val _communicationDrafts = kotlinx.coroutines.flow.MutableStateFlow<List<com.example.data.communication.CommunicationDraftItem>>(emptyList())
    val communicationDrafts: StateFlow<List<com.example.data.communication.CommunicationDraftItem>> = _communicationDrafts.asStateFlow()

    private val _communicationWorkspaceStep = kotlinx.coroutines.flow.MutableStateFlow(com.example.data.communication.CommunicationLifecycleStep.IDENTIFY)
    val communicationWorkspaceStep: StateFlow<com.example.data.communication.CommunicationLifecycleStep> = _communicationWorkspaceStep.asStateFlow()

    private val _activeCommunicationDraft = kotlinx.coroutines.flow.MutableStateFlow<com.example.data.communication.CommunicationDraftItem?>(null)
    val activeCommunicationDraft: StateFlow<com.example.data.communication.CommunicationDraftItem?> = _activeCommunicationDraft.asStateFlow()

    private val _communicationFilterStatus = kotlinx.coroutines.flow.MutableStateFlow("ALL")
    val communicationFilterStatus: StateFlow<String> = _communicationFilterStatus.asStateFlow()

    private val _communicationSearchQuery = kotlinx.coroutines.flow.MutableStateFlow("")
    val communicationSearchQuery: StateFlow<String> = _communicationSearchQuery.asStateFlow()

    private val _aiInsightsResponse = kotlinx.coroutines.flow.MutableStateFlow<com.example.data.AIResponse?>(null)
    val aiInsightsResponse: kotlinx.coroutines.flow.StateFlow<com.example.data.AIResponse?> = _aiInsightsResponse.asStateFlow()

    fun setAiInsightsResponse(response: com.example.data.AIResponse?) {
        _aiInsightsResponse.value = response
    }


    // --- POS Cart State ---
    private val _cart = kotlinx.coroutines.flow.MutableStateFlow<List<CartItem>>(emptyList())
    val cart: StateFlow<List<CartItem>> = _cart.asStateFlow()

    private val _deliveryFeeString = kotlinx.coroutines.flow.MutableStateFlow("")
    val deliveryFeeString: StateFlow<String> = _deliveryFeeString.asStateFlow()
    
    fun setDeliveryFee(fee: String) {
        _deliveryFeeString.value = fee
    }

    fun addToCart(item: InventoryItem, quantity: Int) {
        if (quantity <= 0) return
        _cart.value = _cart.value.let { currentCart ->
            val existing = currentCart.find { it.inventoryItem.id == item.id }
            if (existing != null) {
                currentCart.map { if (it.inventoryItem.id == item.id) it.copy(quantity = it.quantity + quantity) else it }
            } else {
                currentCart + CartItem(item, quantity)
            }
        }
    }

    fun updateCartItemQuantity(itemId: Int, quantity: Int) {
        val currentCart = _cart.value
        currentCart.find { it.inventoryItem.id == itemId } ?: return
        if (quantity <= 0) {
            removeFromCart(itemId)
            return
        }
        _cart.value = _cart.value.map { if (it.inventoryItem.id == itemId) it.copy(quantity = quantity) else it }
    }

    fun updateCartItemNeedsRefill(itemId: Int, needsRefill: Boolean) {
        _cart.value = _cart.value.map { if (it.inventoryItem.id == itemId) it.copy(needsRefill = needsRefill) else it }
    }

    fun removeFromCart(itemId: Int) {
        val currentCart = _cart.value
        _cart.value = currentCart.filter { it.inventoryItem.id != itemId }
    }

    fun clearCart() {
        _cart.value = emptyList()
        _deliveryFeeString.value = ""
    }

    fun clearCartAndRestoreStock() {
        clearCart()
    }

    // Streams of data from room database
    val activePostDispatchConfirm = kotlinx.coroutines.flow.MutableStateFlow<PostDispatchConfirmData?>(null)
    val activePostDispatchConfirmAlert = kotlinx.coroutines.flow.MutableStateFlow<com.example.data.CustomerAlert?>(null)

    val operationTasks: StateFlow<List<OperationTask>>
    val receipts: StateFlow<List<Receipt>>
    val inventoryItems: StateFlow<List<InventoryItem>>
    val lowStockItems: StateFlow<List<InventoryItem>>
    val reconciled14DaysRatio: StateFlow<Float>
    val unreconciled14DaysCount: StateFlow<Int>
    val overdueReconciliationItems: StateFlow<List<InventoryItem>>
    val prescriptionVolumes: StateFlow<List<DailyPrescriptionVolume>>
    val customerAlerts: StateFlow<List<CustomerAlert>>
    
    val customers: StateFlow<List<Customer>>
    val customerMedications: StateFlow<List<CustomerMedication>>
    val clinicalInterventions: StateFlow<List<ClinicalIntervention>>
    val triageConditions: StateFlow<List<TriageCondition>>
    val medicationSales: StateFlow<List<MedicationSale>>
    val rescueListings: StateFlow<List<RescueListing>>
    val rescueCustody: StateFlow<List<RescueCustody>>
    val activeRescueCustody: StateFlow<List<RescueCustody>>
    val adminAuditLogs: StateFlow<List<AdminAuditLog>>
    val inventoryBatches: StateFlow<List<com.example.data.InventoryBatch>>
    val smsLogs: StateFlow<List<com.example.data.OutboundSmsLog>>
    val expiryAlertClaims: StateFlow<List<com.example.data.ExpiryAlertClaim>>
    val organization: StateFlow<Organization?>
    val allUsers: StateFlow<List<User>>
    val inventoryLedgerEntries: StateFlow<List<com.example.data.InventoryLedgerEntry>>
    val saleTransactions: StateFlow<List<SaleTransaction>>
    val paymentTransactions: StateFlow<List<com.example.data.PaymentTransaction>>
    val suppliers: StateFlow<List<Supplier>>
    val purchaseOrders: StateFlow<List<PurchaseOrder>>
    val purchaseReceipts: StateFlow<List<PurchaseReceiptRecord>>
    val outboxRecords: StateFlow<List<com.example.data.sync.SyncOutboxRecord>>

    sealed class ExternalLookupStatus {
        object Idle : ExternalLookupStatus()
        data class InProgress(val phone: String) : ExternalLookupStatus()
        data class Found(val count: Int, val patientName: String) : ExternalLookupStatus()
        data class Unavailable(val reason: String) : ExternalLookupStatus()
        data class NotFound(val phone: String) : ExternalLookupStatus()
    }

    private val _externalLookupState = kotlinx.coroutines.flow.MutableStateFlow<ExternalLookupStatus>(ExternalLookupStatus.Idle)
    val externalLookupState: StateFlow<ExternalLookupStatus> = _externalLookupState.asStateFlow()
    fun resetExternalLookupState() { _externalLookupState.value = ExternalLookupStatus.Idle }

    sealed class PatientMutationState {
        object Idle : PatientMutationState()
        data class InProgress(val action: String) : PatientMutationState()
        data class Success(val message: String) : PatientMutationState()
        data class Failure(val error: String) : PatientMutationState()
    }

    private val _patientMutationState = kotlinx.coroutines.flow.MutableStateFlow<PatientMutationState>(PatientMutationState.Idle)
    val patientMutationState: StateFlow<PatientMutationState> = _patientMutationState.asStateFlow()
    fun clearPatientMutationState() { _patientMutationState.value = PatientMutationState.Idle }
    
    private val _lastFailedSmsLog = kotlinx.coroutines.flow.MutableStateFlow<com.example.data.OutboundSmsLog?>(null)
    val lastFailedSmsLog: StateFlow<com.example.data.OutboundSmsLog?> = _lastFailedSmsLog.asStateFlow()
    private val _branchTransfers = kotlinx.coroutines.flow.MutableStateFlow<List<Map<String, Any>>>(emptyList())
    val branchTransfers: StateFlow<List<Map<String, Any>>> = _branchTransfers.asStateFlow()

    private val _claimingTaskIds = kotlinx.coroutines.flow.MutableStateFlow<Set<Int>>(emptySet())
    val claimingTaskIds: StateFlow<Set<Int>> = _claimingTaskIds.asStateFlow()

    private val _claimingAlertItemIds = kotlinx.coroutines.flow.MutableStateFlow<Set<Int>>(emptySet())
    val claimingAlertItemIds: StateFlow<Set<Int>> = _claimingAlertItemIds.asStateFlow()

    // --- Dynamic Feature Flags State ---
    val deviceId: String
    private val _isAiContentEnabled = kotlinx.coroutines.flow.MutableStateFlow(true)
    val isAiContentEnabled: StateFlow<Boolean> = _isAiContentEnabled.asStateFlow()

    private val _isCarefluxAiEnabled = kotlinx.coroutines.flow.MutableStateFlow(true)
    val isCarefluxAiEnabled: StateFlow<Boolean> = _isCarefluxAiEnabled.asStateFlow()

    private val _isClinicalEnabled = kotlinx.coroutines.flow.MutableStateFlow(true)
    val isClinicalEnabled: StateFlow<Boolean> = _isClinicalEnabled.asStateFlow()

    private val _isMessagingEnabled = kotlinx.coroutines.flow.MutableStateFlow(true)
    val isMessagingEnabled: StateFlow<Boolean> = _isMessagingEnabled.asStateFlow()

    private val _isTriageEnabled = kotlinx.coroutines.flow.MutableStateFlow(true)
    val isTriageEnabled: StateFlow<Boolean> = _isTriageEnabled.asStateFlow()

    private val _isMarketplaceEnabled = kotlinx.coroutines.flow.MutableStateFlow(true)
    val isMarketplaceEnabled: StateFlow<Boolean> = _isMarketplaceEnabled.asStateFlow()

    private val _isProcurementEnabled = kotlinx.coroutines.flow.MutableStateFlow(true)
    val isProcurementEnabled: StateFlow<Boolean> = _isProcurementEnabled.asStateFlow()

    private val _isSuspended = kotlinx.coroutines.flow.MutableStateFlow(prefs.getBoolean("user_suspended", false))
    val isSuspended: StateFlow<Boolean> = _isSuspended.asStateFlow()

    private val _isInventoryLoading = kotlinx.coroutines.flow.MutableStateFlow(true)
    val isInventoryLoading: StateFlow<Boolean> = _isInventoryLoading.asStateFlow()

    // --- Branch Multi-User & Real-time Integration Engine ---
    private var userProfileJob: kotlinx.coroutines.Job? = null
    private var userBranchAccessJob: kotlinx.coroutines.Job? = null
    private val activeSyncJobs = mutableListOf<kotlinx.coroutines.Job>()
    private var activeSyncBranchId: String? = null

    private val _currentPharmacistBranchId = kotlinx.coroutines.flow.MutableStateFlow<String?>(prefs.getString("cached_branch_id", null))
    val currentPharmacistBranchId: StateFlow<String?> = _currentPharmacistBranchId.asStateFlow()

    val branchGenerationToken = java.util.concurrent.atomic.AtomicInteger(0)

    fun getActiveBranchId(): String {
        return _currentPharmacistBranchId.value?.takeIf { it.isNotBlank() }
            ?: prefs.getString("cached_branch_id", null)?.takeIf { it.isNotBlank() }
            ?: ""
    }

    fun getCurrentUserUid(): String {
        return authRepository.getCurrentUser()?.uid?.takeIf { it.isNotBlank() }
            ?: prefs.getString("cached_uid", null)?.takeIf { it.isNotBlank() }
            ?: ""
    }

    suspend fun isUserAuthorizedForBranch(branchId: String): Boolean {
        val uid = getCurrentUserUid()
        if (uid.isBlank() || branchId.isBlank()) return false
        return repository.isUserAuthorizedForBranch(uid, branchId)
    }

    fun startObservingAuthorizedBranches() {
        authorizedBranchesJob?.cancel()
        val uid = getCurrentUserUid()
        if (uid.isBlank()) {
            _authorizedBranches.value = emptyList()
            return
        }
        authorizedBranchesJob = viewModelScope.launch {
            repository.getUserBranchAccessByGlobalId(uid)
                .combine(_allBranches) { accessList, branches ->
                    accessList.map { access ->
                        val remoteBranch = branches.firstOrNull {
                            val bId = it["id"] as? String ?: it["code"] as? String ?: ""
                            bId == access.branchId
                        }
                        if (remoteBranch != null) {
                            remoteBranch + mapOf("isPrimary" to access.isPrimary, "authorized" to true)
                        } else {
                            mapOf(
                                "id" to access.branchId,
                                "code" to access.branchId,
                                "name" to if (access.branchId == _currentPharmacistBranchId.value) {
                                    _currentPharmacistBranchName.value ?: "Branch ${access.branchId}"
                                } else {
                                    "Branch ${access.branchId}"
                                },
                                "lga" to "",
                                "state" to "",
                                "isPrimary" to access.isPrimary,
                                "authorized" to true
                            )
                        }
                    }
                }
                .catch { e -> android.util.Log.w("PharmacyViewModel", "observeAuthorizedBranches failed: ${e.localizedMessage}") }
                .collect { list ->
                    _authorizedBranches.value = list
                    val currentActive = _currentPharmacistBranchId.value
                    if (!currentActive.isNullOrBlank() && !isCurrentUserSystemAdmin()) {
                        val isStillAuthorized = list.any {
                            val id = it["id"] as? String ?: it["code"] as? String ?: ""
                            id == currentActive
                        }
                        if (!isStillAuthorized) {
                            val nextBranch = list.firstOrNull {
                                val bId = it["id"] as? String ?: it["code"] as? String ?: ""
                                (it["isPrimary"] == true || list.size == 1) && deviceRepository.isTerminalBranchValid(bId)
                            } ?: list.firstOrNull {
                                val bId = it["id"] as? String ?: it["code"] as? String ?: ""
                                deviceRepository.isTerminalBranchValid(bId)
                            }
                            if (nextBranch != null) {
                                val nextId = nextBranch["id"] as? String ?: nextBranch["code"] as? String ?: ""
                                val nextName = nextBranch["name"] as? String ?: "Careflux Rx"
                                switchActiveBranch(nextId, nextName)
                            } else {
                                fallbackToUnconfiguredBranch("Branch membership revoked or restricted by terminal pin")
                            }
                        }
                    }
                }
        }
    }

    private val _isSystemAdmin = kotlinx.coroutines.flow.MutableStateFlow<Boolean>(false)
    val isSystemAdmin: StateFlow<Boolean> = _isSystemAdmin.asStateFlow()

    private val _currentPharmacistRole = kotlinx.coroutines.flow.MutableStateFlow<String?>(prefs.getString("cached_role", "Pharmacist"))
    val currentPharmacistRole: StateFlow<String?> = _currentPharmacistRole.asStateFlow()

    private val _currentPharmacistName = kotlinx.coroutines.flow.MutableStateFlow<String?>(prefs.getString("cached_name", "Staff Pharmacist"))
    val currentPharmacistName: StateFlow<String?> = _currentPharmacistName.asStateFlow()

    private val _currentPharmacistBranchName = kotlinx.coroutines.flow.MutableStateFlow<String?>(prefs.getString("cached_branch_name", "Careflux Branch"))
    val currentPharmacistBranchName: StateFlow<String?> = _currentPharmacistBranchName.asStateFlow()

    private val _currentPharmacistPhone = kotlinx.coroutines.flow.MutableStateFlow<String?>(prefs.getString("cached_phone", "+2348000000000"))
    val currentPharmacistPhone: StateFlow<String?> = _currentPharmacistPhone.asStateFlow()

    // Realtime staff list in the same branch
    private val _branchStaffList = kotlinx.coroutines.flow.MutableStateFlow<List<Map<String, Any>>>(emptyList())
    val branchStaffList: StateFlow<List<Map<String, Any>>> = _branchStaffList.asStateFlow()

    // Authoritative Branch Access State Flow
    private var authorizedBranchesJob: kotlinx.coroutines.Job? = null
    private val _authorizedBranches = kotlinx.coroutines.flow.MutableStateFlow<List<Map<String, Any>>>(emptyList())
    val authorizedBranches: StateFlow<List<Map<String, Any>>> = _authorizedBranches.asStateFlow()

    // Sync and Connection Monitor State Flows
    private val _syncState = kotlinx.coroutines.flow.MutableStateFlow<SyncState>(SyncState.Synced)
    val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    private val _lastSyncedTime = kotlinx.coroutines.flow.MutableStateFlow<Long>(System.currentTimeMillis())
    val lastSyncedTime: StateFlow<Long> = _lastSyncedTime.asStateFlow()

    private val _isOnline = kotlinx.coroutines.flow.MutableStateFlow(true)
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _csvImportSession = kotlinx.coroutines.flow.MutableStateFlow<CsvImportSessionState?>(null)
    val csvImportSession: StateFlow<CsvImportSessionState?> = _csvImportSession.asStateFlow()

    fun prepareCsvProductImport(parsedItems: List<CsvProductImportItem>) {
        viewModelScope.launch {
            val currentInventory = repository.allInventoryItems.firstOrNull() ?: inventoryItems.value
            val discrepancies = mutableListOf<CsvProductDiscrepancy>()
            val newItems = mutableListOf<CsvProductImportItem>()

            for (parsedItem in parsedItems) {
                val trimmedName = parsedItem.name.trim()
                if (trimmedName.isBlank()) continue

                // 1. Check by CSV ID match if csvId > 0
                val matchById = if (parsedItem.csvId > 0) currentInventory.find { it.id == parsedItem.csvId } else null
                
                // 2. Check by Name + Dosage match
                val matchByNameDosage = currentInventory.find { 
                    it.name.trim().equals(trimmedName, ignoreCase = true) && 
                    (parsedItem.dosage.isBlank() || parsedItem.dosage.equals("N/A", ignoreCase = true) || it.dosage.trim().equals(parsedItem.dosage.trim(), ignoreCase = true))
                }

                // 3. Check by Name match
                val matchByName = currentInventory.find { 
                    it.name.trim().equals(trimmedName, ignoreCase = true) 
                }

                val existingMatch = matchById ?: matchByNameDosage ?: matchByName

                if (existingMatch != null) {
                    discrepancies.add(CsvProductDiscrepancy(parsedItem, existingMatch))
                } else {
                    newItems.add(parsedItem)
                }
            }

            // Import non-discrepancy items directly
            var directCount = 0
            for (newItem in newItems) {
                addOrUpdateInventory(
                    name = newItem.name,
                    dosage = newItem.dosage,
                    currentStock = newItem.stockQuantity,
                    minStock = newItem.threshold,
                    category = newItem.category.ifBlank { "General" },
                    price = newItem.price,
                    expiryDate = newItem.expiryDate,
                    batchNumber = newItem.batchNumber,
                    supplier = newItem.supplier,
                    unitForm = newItem.unitForm,
                    brand = newItem.brand,
                    reason = "CSV Direct Import"
                )
                directCount++
            }

            if (discrepancies.isEmpty()) {
                _csvImportSession.value = null
                Toast.makeText(getApplication(), "Successfully imported $directCount new products into inventory.", Toast.LENGTH_LONG).show()
            } else {
                _csvImportSession.value = CsvImportSessionState(
                    discrepancies = discrepancies,
                    newItemsToImportDirectly = newItems,
                    currentIndex = 0,
                    directImportedCount = directCount
                )
            }
        }
    }

    fun resolveCsvDiscrepancy(action: CsvDiscrepancyAction) {
        val session = _csvImportSession.value ?: return
        val discrepancies = session.discrepancies
        val idx = session.currentIndex

        viewModelScope.launch {
            var currentReplaced = session.replacedCount
            var currentAdded = session.addedCount
            var currentSkipped = session.skippedCount

            when (action) {
                CsvDiscrepancyAction.REPLACE -> {
                    if (idx in discrepancies.indices) {
                        val disc = discrepancies[idx]
                        applyReplaceCsvItem(disc)
                        currentReplaced++
                    }
                    val nextIdx = idx + 1
                    if (nextIdx >= discrepancies.size) {
                        finishCsvImportSession(session.copy(replacedCount = currentReplaced, addedCount = currentAdded, skippedCount = currentSkipped, isFinished = true))
                    } else {
                        _csvImportSession.value = session.copy(currentIndex = nextIdx, replacedCount = currentReplaced, addedCount = currentAdded, skippedCount = currentSkipped)
                    }
                }
                CsvDiscrepancyAction.UPDATE_ADD_QTY -> {
                    if (idx in discrepancies.indices) {
                        val disc = discrepancies[idx]
                        applyAddQuantityCsvItem(disc)
                        currentAdded++
                    }
                    val nextIdx = idx + 1
                    if (nextIdx >= discrepancies.size) {
                        finishCsvImportSession(session.copy(replacedCount = currentReplaced, addedCount = currentAdded, skippedCount = currentSkipped, isFinished = true))
                    } else {
                        _csvImportSession.value = session.copy(currentIndex = nextIdx, replacedCount = currentReplaced, addedCount = currentAdded, skippedCount = currentSkipped)
                    }
                }
                CsvDiscrepancyAction.SKIP -> {
                    currentSkipped++
                    val nextIdx = idx + 1
                    if (nextIdx >= discrepancies.size) {
                        finishCsvImportSession(session.copy(replacedCount = currentReplaced, addedCount = currentAdded, skippedCount = currentSkipped, isFinished = true))
                    } else {
                        _csvImportSession.value = session.copy(currentIndex = nextIdx, replacedCount = currentReplaced, addedCount = currentAdded, skippedCount = currentSkipped)
                    }
                }
                CsvDiscrepancyAction.REPLACE_ALL -> {
                    for (i in idx until discrepancies.size) {
                        applyReplaceCsvItem(discrepancies[i])
                        currentReplaced++
                    }
                    finishCsvImportSession(session.copy(replacedCount = currentReplaced, addedCount = currentAdded, skippedCount = currentSkipped, isFinished = true))
                }
                CsvDiscrepancyAction.UPDATE_ADD_QTY_ALL -> {
                    for (i in idx until discrepancies.size) {
                        applyAddQuantityCsvItem(discrepancies[i])
                        currentAdded++
                    }
                    finishCsvImportSession(session.copy(replacedCount = currentReplaced, addedCount = currentAdded, skippedCount = currentSkipped, isFinished = true))
                }
                CsvDiscrepancyAction.SKIP_ALL -> {
                    val remaining = discrepancies.size - idx
                    currentSkipped += remaining
                    finishCsvImportSession(session.copy(replacedCount = currentReplaced, addedCount = currentAdded, skippedCount = currentSkipped, isFinished = true))
                }
            }
        }
    }

    private fun applyReplaceCsvItem(disc: CsvProductDiscrepancy) {
        val csv = disc.csvItem
        val existing = disc.existingItem
        addOrUpdateInventory(
            id = existing.id,
            name = csv.name.ifBlank { existing.name },
            dosage = csv.dosage.ifBlank { existing.dosage },
            currentStock = csv.stockQuantity,
            minStock = if (csv.threshold > 0) csv.threshold else existing.minRequiredStock,
            category = csv.category.ifBlank { existing.category },
            price = if (csv.price > 0) csv.price else existing.price,
            expiryDate = if (csv.expiryDate > 0) csv.expiryDate else existing.expiryDate,
            batchNumber = csv.batchNumber.ifBlank { existing.batchNumber },
            supplier = csv.supplier.ifBlank { existing.supplier },
            unitForm = csv.unitForm.ifBlank { existing.unitForm },
            brand = csv.brand.ifBlank { existing.brand },
            reason = "CSV Import - Replaced Item"
        )
    }

    private fun applyAddQuantityCsvItem(disc: CsvProductDiscrepancy) {
        val csv = disc.csvItem
        val existing = disc.existingItem
        val combinedQty = existing.stockQuantity + csv.stockQuantity
        addOrUpdateInventory(
            id = existing.id,
            name = existing.name,
            dosage = if (existing.dosage.isNotBlank() && existing.dosage != "N/A") existing.dosage else csv.dosage,
            currentStock = combinedQty,
            minStock = if (csv.threshold > 0) csv.threshold else existing.minRequiredStock,
            category = existing.category.ifBlank { csv.category },
            price = if (csv.price > 0) csv.price else existing.price,
            expiryDate = if (csv.expiryDate > 0) csv.expiryDate else existing.expiryDate,
            batchNumber = csv.batchNumber.ifBlank { existing.batchNumber },
            supplier = csv.supplier.ifBlank { existing.supplier },
            unitForm = csv.unitForm.ifBlank { existing.unitForm },
            brand = csv.brand.ifBlank { existing.brand },
            reason = "CSV Import - Added Stock (+${csv.stockQuantity})"
        )
    }

    private fun finishCsvImportSession(finalState: CsvImportSessionState) {
        _csvImportSession.value = null
        val msg = "CSV Import Completed!\nNew Added: ${finalState.directImportedCount} | Replaced: ${finalState.replacedCount} | Quantities Added: ${finalState.addedCount} | Skipped: ${finalState.skippedCount}"
        Toast.makeText(getApplication(), msg, Toast.LENGTH_LONG).show()
    }

    fun dismissCsvImportSession() {
        _csvImportSession.value = null
    }

    fun generateUniqueId(): Int {
        return java.util.UUID.randomUUID().hashCode() and 0x7FFFFFFF
    }

    fun fallbackToUnconfiguredBranch(reason: String = "Not Configured") {
        _currentPharmacistBranchId.value = ""
        _currentPharmacistBranchName.value = "Not Configured"
        prefs.edit()
            .remove("cached_branch_id")
            .remove("cached_branch_name")
            .apply()
        _branchStaffList.value = emptyList()

        val jobsToCancel = activeSyncJobs.toList()
        activeSyncJobs.clear()
        jobsToCancel.forEach { job ->
            try {
                job.cancel()
            } catch (e: Exception) {
                // ignore
            }
        }
        activeSyncBranchId = null
        logAuditTrail("BRANCH_UNCONFIGURED", "Active branch reset to unconfigured: $reason")
    }

    fun handleUserLoggedOut() {
        try {
            userProfileJob?.cancel()
            userBranchAccessJob?.cancel()
            authorizedBranchesJob?.cancel()

            val jobsToCancel = activeSyncJobs.toList()
            activeSyncJobs.clear()
            jobsToCancel.forEach { job ->
                try {
                    job.cancel()
                } catch (e: Exception) {
                    // ignore
                }
            }

            _currentPharmacistBranchId.value = ""
            _currentPharmacistBranchName.value = "Not Configured"
            _currentPharmacistRole.value = null
            _currentPharmacistName.value = null
            _currentPharmacistPhone.value = null
            _isSystemAdmin.value = false
            _authorizedBranches.value = emptyList()
            _branchStaffList.value = emptyList()
            activeSyncBranchId = null

            prefs.edit()
                .remove("cached_uid")
                .remove("cached_branch_id")
                .remove("cached_branch_name")
                .remove("cached_role")
                .remove("cached_name")
                .remove("cached_phone")
                .remove("cached_is_system_admin")
                .remove("cached_pharmacist_name")
                .remove("cached_user_name")
                .apply()

            logAuditTrail("USER_LOGOUT", "User session cleared from memory and persistent storage")
        } catch (e: Exception) {
            android.util.Log.w("PharmacyViewModel", "Error clearing local session state on logout: ${e.localizedMessage}")
        }

        viewModelScope.launch {
            try {
                deviceRepository.handleUserLoggedOut()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun isCurrentUserAdmin(): Boolean {
        val role = _currentPharmacistRole.value?.lowercase()?.trim() ?: ""
        return isCurrentUserSystemAdmin() || role == "branch manager" || role == "manager" || role.contains("manager")
    }

    fun isCurrentUserSystemAdmin(): Boolean {
        return _isSystemAdmin.value
    }

    @androidx.annotation.VisibleForTesting(otherwise = androidx.annotation.VisibleForTesting.NONE)
    fun setIsCurrentUserSystemAdmin(isSystemAdmin: Boolean) {
        _isSystemAdmin.value = isSystemAdmin
    }

    // --- Cooperative Location Preferences & Matching Engine ---
    fun getPharmacyName(): String {
        return prefs.getString("pharmacy_name", "Community Pharmacy") ?: "Community Pharmacy"
    }
    fun setPharmacyName(name: String) {
        prefs.edit().putString("pharmacy_name", name.trim()).apply()
        saveOrUpdateDeviceConfig()
    }

    fun getPharmacyState(): String {
        return prefs.getString("pharmacy_state", "Lagos") ?: "Lagos"
    }
    fun setPharmacyState(state: String) {
        prefs.edit().putString("pharmacy_state", state.trim()).apply()
        saveOrUpdateDeviceConfig()
    }

    fun getPharmacyLga(): String {
        return prefs.getString("pharmacy_lga", "Ikeja") ?: "Ikeja"
    }
    fun setPharmacyLga(lga: String) {
        prefs.edit().putString("pharmacy_lga", lga.trim()).apply()
        saveOrUpdateDeviceConfig()
    }

    private val _registeredNodes = kotlinx.coroutines.flow.MutableStateFlow<List<Map<String, Any>>>(emptyList())
    val registeredNodes: StateFlow<List<Map<String, Any>>> = _registeredNodes.asStateFlow()
    val allPharmacists: StateFlow<List<Map<String, Any>>> = _registeredNodes.asStateFlow()

    private val _allDeviceConfigs = kotlinx.coroutines.flow.MutableStateFlow<List<Map<String, Any>>>(emptyList())
    val deviceConfigs: StateFlow<List<Map<String, Any>>> = _allDeviceConfigs.asStateFlow()

    private val _keyRequests = kotlinx.coroutines.flow.MutableStateFlow<List<Map<String, Any>>>(emptyList())
    val keyRequests: StateFlow<List<Map<String, Any>>> = _keyRequests.asStateFlow()

    private val _allBranches = kotlinx.coroutines.flow.MutableStateFlow<List<Map<String, Any>>>(emptyList())
    val allBranches: StateFlow<List<Map<String, Any>>> = _allBranches.asStateFlow()

    private val _branchesLoading = kotlinx.coroutines.flow.MutableStateFlow(true)
    val isBranchesLoading: StateFlow<Boolean> = _branchesLoading.asStateFlow()

    private val _branchesError = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val branchesError: StateFlow<String?> = _branchesError.asStateFlow()

    val pharmacyDirectoryState: StateFlow<PharmacyDirectoryUiState> = kotlinx.coroutines.flow.combine(
        _allBranches,
        _registeredNodes,
        _branchesLoading,
        _branchesError
    ) { branches, pharmacists, isLoading, error ->
        when {
            isLoading -> PharmacyDirectoryUiState.Loading
            error != null -> PharmacyDirectoryUiState.Error(error)
            else -> {
                val result = PharmacyDirectoryBuilder.buildEntries(branches, pharmacists)
                PharmacyDirectoryUiState.Success(result)
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = kotlinx.coroutines.flow.SharingStarted.Eagerly,
        initialValue = PharmacyDirectoryUiState.Loading
    )

    // Global analytics states
    private val _globalAnalyticsCustomers = kotlinx.coroutines.flow.MutableStateFlow<List<Map<String, Any>>>(emptyList())
    val globalAnalyticsCustomers: StateFlow<List<Map<String, Any>>> = _globalAnalyticsCustomers.asStateFlow()

    private val _globalAnalyticsMedications = kotlinx.coroutines.flow.MutableStateFlow<List<Map<String, Any>>>(emptyList())
    val globalAnalyticsMedications: StateFlow<List<Map<String, Any>>> = _globalAnalyticsMedications.asStateFlow()

    private val _isLoadingGlobalAnalytics = kotlinx.coroutines.flow.MutableStateFlow(false)
    val isLoadingGlobalAnalytics: StateFlow<Boolean> = _isLoadingGlobalAnalytics.asStateFlow()

    private val _globalAnalyticsError = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val globalAnalyticsError: StateFlow<String?> = _globalAnalyticsError.asStateFlow()

    private var branchesObservationJob: kotlinx.coroutines.Job? = null

    fun startObservingBranches() {
        branchesObservationJob?.cancel()
        _branchesLoading.value = true
        _branchesError.value = null
        branchesObservationJob = viewModelScope.launch {
            repository.observeAllBranches()
                .catch { e ->
                    android.util.Log.w("PharmacyViewModel", "observeAllBranches failed: ${e.localizedMessage}")
                    _branchesError.value = e.localizedMessage ?: "Unable to load pharmacy registry"
                    _branchesLoading.value = false
                }
                .collect { list ->
                    _allBranches.value = list
                    _branchesLoading.value = false
                    _branchesError.value = null
                }
        }
    }

    fun refreshBranches() {
        startObservingBranches()
    }

    fun loadGlobalAnalytics() {
        viewModelScope.launch {
            _isLoadingGlobalAnalytics.value = true
            _globalAnalyticsError.value = null
            try {
                val custRes = repository.getAllRemoteDocuments("customers")
                if (custRes.isSuccess) {
                    _globalAnalyticsCustomers.value = custRes.getOrDefault(emptyList())
                } else {
                    _globalAnalyticsError.value = custRes.exceptionOrNull()?.localizedMessage ?: "Failed to load global customers"
                }

                val medRes = repository.getAllRemoteDocuments("customer_medications")
                if (medRes.isSuccess) {
                    _globalAnalyticsMedications.value = medRes.getOrDefault(emptyList())
                } else {
                    _globalAnalyticsError.value = medRes.exceptionOrNull()?.localizedMessage ?: "Failed to load global medications"
                }
            } catch (e: Exception) {
                _globalAnalyticsError.value = e.localizedMessage ?: "Failed to load global analytics"
            } finally {
                _isLoadingGlobalAnalytics.value = false
            }
        }
    }

    private val _canonicalProductCatalog = kotlinx.coroutines.flow.MutableStateFlow<List<com.example.data.CanonicalProduct>>(emptyList())
    val canonicalProductCatalog: StateFlow<List<com.example.data.CanonicalProduct>> = _canonicalProductCatalog.asStateFlow()

    val defaultCanonicalProducts = listOf(
        com.example.data.CanonicalProduct(id = "CP-001", name = "Aldomet", dosage = "250mg", category = "Antihypertensive", unitForm = "Tablet", brand = "Aspen", defaultPrice = 2000.0, nafdacRegNumber = "A4-0123"),
        com.example.data.CanonicalProduct(id = "CP-002", name = "Amartem Soft Gel", dosage = "20/120mg", category = "Antimalarial", unitForm = "Capsule", brand = "Fidson", defaultPrice = 1500.0, nafdacRegNumber = "04-2391"),
        com.example.data.CanonicalProduct(id = "CP-003", name = "Glucophage", dosage = "500mg", category = "Antidiabetic", unitForm = "Tablet", brand = "Merck", defaultPrice = 1200.0, nafdacRegNumber = "04-5112"),
        com.example.data.CanonicalProduct(id = "CP-004", name = "Ventolin Inhaler", dosage = "100mcg", category = "Bronchodilator", unitForm = "Inhaler", brand = "GSK", defaultPrice = 3500.0, nafdacRegNumber = "04-0988"),
        com.example.data.CanonicalProduct(id = "CP-005", name = "Panadol Optizorb", dosage = "500mg", category = "Analgesic", unitForm = "Tablet", brand = "Panadol", defaultPrice = 800.0, nafdacRegNumber = "A4-8821"),
        com.example.data.CanonicalProduct(id = "CP-006", name = "Co-Diovan", dosage = "80/12.5mg", category = "Antihypertensive", unitForm = "Tablet", brand = "Novartis", defaultPrice = 6500.0, nafdacRegNumber = "04-1029"),
        com.example.data.CanonicalProduct(id = "CP-007", name = "Augmentin", dosage = "625mg", category = "Antibiotic", unitForm = "Tablet", brand = "GSK", defaultPrice = 5000.0, nafdacRegNumber = "04-4410"),
        com.example.data.CanonicalProduct(id = "CP-008", name = "Lipitor", dosage = "20mg", category = "Lipid-lowering agent", unitForm = "Tablet", brand = "Pfizer", defaultPrice = 4800.0, nafdacRegNumber = "04-3321"),
        com.example.data.CanonicalProduct(id = "CP-009", name = "Gaviscon Double Action", dosage = "150ml", category = "Antacid", unitForm = "Suspension", brand = "Reckitt", defaultPrice = 2400.0, nafdacRegNumber = "04-9011"),
        com.example.data.CanonicalProduct(id = "CP-010", name = "Claritin (Loratadine)", dosage = "10mg", category = "Antihistamine", unitForm = "Tablet", brand = "Bayer", defaultPrice = 1000.0, nafdacRegNumber = "04-1188"),
        com.example.data.CanonicalProduct(id = "CP-011", name = "Amlodipine", dosage = "5mg", category = "Antihypertensive", unitForm = "Tablet", brand = "Pfizer", defaultPrice = 1200.0, nafdacRegNumber = "04-5011"),
        com.example.data.CanonicalProduct(id = "CP-012", name = "Metformin XR", dosage = "1000mg", category = "Antidiabetic", unitForm = "Tablet", brand = "Sanofi", defaultPrice = 2200.0, nafdacRegNumber = "04-7723"),
        com.example.data.CanonicalProduct(id = "CP-013", name = "Omeprazole", dosage = "20mg", category = "Gastrointestinal", unitForm = "Capsule", brand = "AstraZeneca", defaultPrice = 1500.0, nafdacRegNumber = "04-3019"),
        com.example.data.CanonicalProduct(id = "CP-014", name = "Ciprofloxacin", dosage = "500mg", category = "Antibiotic", unitForm = "Tablet", brand = "Bayer", defaultPrice = 1800.0, nafdacRegNumber = "04-8832"),
        com.example.data.CanonicalProduct(id = "CP-015", name = "Paracetamol Extra", dosage = "500mg/65mg", category = "Analgesic", unitForm = "Tablet", brand = "Emzor", defaultPrice = 600.0, nafdacRegNumber = "A4-1002"),
        com.example.data.CanonicalProduct(id = "CP-016", name = "Ibuprofen Softgels", dosage = "400mg", category = "Analgesic", unitForm = "Capsule", brand = "May & Baker", defaultPrice = 900.0, nafdacRegNumber = "A4-2091"),
        com.example.data.CanonicalProduct(id = "CP-017", name = "Azithromycin", dosage = "500mg", category = "Antibiotic", unitForm = "Tablet", brand = "Pfizer", defaultPrice = 3200.0, nafdacRegNumber = "04-6102"),
        com.example.data.CanonicalProduct(id = "CP-018", name = "Coartem", dosage = "80/480mg", category = "Antimalarial", unitForm = "Tablet", brand = "Novartis", defaultPrice = 2800.0, nafdacRegNumber = "04-9912"),
        com.example.data.CanonicalProduct(id = "CP-019", name = "Lonart-DS", dosage = "80/480mg", category = "Antimalarial", unitForm = "Tablet", brand = "Bliss GVS", defaultPrice = 2500.0, nafdacRegNumber = "04-7781"),
        com.example.data.CanonicalProduct(id = "CP-020", name = "Salbutamol Syrup", dosage = "2mg/5ml", category = "Bronchodilator", unitForm = "Syrup", brand = "GSK", defaultPrice = 1100.0, nafdacRegNumber = "04-1044"),
        com.example.data.CanonicalProduct(id = "CP-021", name = "Zinc Sulfate Tablets", dosage = "20mg", category = "Vitamins/Supplements", unitForm = "Tablet", brand = "Fidson", defaultPrice = 700.0, nafdacRegNumber = "A4-3320"),
        com.example.data.CanonicalProduct(id = "CP-022", name = "ORS Sachet", dosage = "20.5g", category = "Gastrointestinal", unitForm = "Powder", brand = "Emzor", defaultPrice = 300.0, nafdacRegNumber = "A4-0012"),
        com.example.data.CanonicalProduct(id = "CP-023", name = "Vitamin C Effervescent", dosage = "1000mg", category = "Vitamins/Supplements", unitForm = "Tablet", brand = "Redoxon", defaultPrice = 1800.0, nafdacRegNumber = "04-8811"),
        com.example.data.CanonicalProduct(id = "CP-024", name = "Losartan Potassium", dosage = "50mg", category = "Antihypertensive", unitForm = "Tablet", brand = "Merck", defaultPrice = 2100.0, nafdacRegNumber = "04-6620"),
        com.example.data.CanonicalProduct(id = "CP-025", name = "Atorvastatin", dosage = "10mg", category = "Lipid-lowering agent", unitForm = "Tablet", brand = "Pfizer", defaultPrice = 3000.0, nafdacRegNumber = "04-4421"),
        com.example.data.CanonicalProduct(id = "CP-026", name = "Metoprolol Succinate", dosage = "50mg", category = "Antihypertensive", unitForm = "Tablet", brand = "AstraZeneca", defaultPrice = 3400.0, nafdacRegNumber = "04-1299"),
        com.example.data.CanonicalProduct(id = "CP-027", name = "Levofloxacin", dosage = "500mg", category = "Antibiotic", unitForm = "Tablet", brand = "Sanofi", defaultPrice = 3800.0, nafdacRegNumber = "04-8120"),
        com.example.data.CanonicalProduct(id = "CP-028", name = "Diclofenac Sodium SR", dosage = "100mg", category = "Analgesic", unitForm = "Tablet", brand = "Novartis", defaultPrice = 1400.0, nafdacRegNumber = "04-2201"),
        com.example.data.CanonicalProduct(id = "CP-029", name = "Prednisolone", dosage = "5mg", category = "Corticosteroid", unitForm = "Tablet", brand = "Pfizer", defaultPrice = 950.0, nafdacRegNumber = "04-3310"),
        com.example.data.CanonicalProduct(id = "CP-030", name = "Cetirizine Hydrochloride", dosage = "10mg", category = "Antihistamine", unitForm = "Tablet", brand = "UCB", defaultPrice = 1100.0, nafdacRegNumber = "04-7700")
    )

    data class RedistributionMatch(
        val nodeId: String,
        val pharmacyName: String,
        val deviceModel: String,
        val lga: String,
        val state: String,
        val score: Int,
        val reasons: List<String>,
        val classMatch: Boolean,
        val locMatch: Boolean,
        val escalationTier: Int
    )

    fun calculateRedistributionOpportunities(productName: String, category: String): List<RedistributionMatch> {
        val currentLga = getPharmacyLga()
        val currentState = getPharmacyState()
        val allNodes = registeredNodes.value
        val allSales = medicationSales.value

        return allNodes.filter { (it["deviceId"] as? String ?: it["id"] as? String ?: "") != deviceId }.map { node ->
            val nodeDeviceId = node["deviceId"] as? String ?: node["id"] as? String ?: ""
            val nodeName = node["displayName"] as? String ?: node["pharmacyName"] as? String ?: "Cooperative Pharmacy"
            val nodeModel = node["deviceModel"] as? String ?: "Network Node"
            
            // Locate based on registered stats OR inferred from their historical sales
            val nodeLga = (node["lga"] as? String)?.takeIf { it.isNotBlank() }
                ?: allSales.filter { it.pharmacyNode == nodeModel }.groupBy { it.patientLga }
                    .maxByOrNull { it.value.size }?.key ?: "Ikeja"
                    
            val nodeState = (node["state"] as? String)?.takeIf { it.isNotBlank() }
                ?: allSales.filter { it.pharmacyNode == nodeModel }.groupBy { it.patientState }
                    .maxByOrNull { it.value.size }?.key ?: "Lagos"

            val reasons = mutableListOf<String>()
            var score = 0

            // 1. Geography Proximity (Max 40 pts)
            if (nodeLga.equals(currentLga, ignoreCase = true)) {
                score += 40
                reasons.add("Situated in the same LGA ($currentLga)")
            } else if (nodeState.equals(currentState, ignoreCase = true)) {
                score += 15
                reasons.add("Situated in the same Regional State ($currentState)")
            }

            // 2. High Demand Probability (Max 30 pts)
            val nodeSalesOfCategory = allSales.filter { it.pharmacyNode == nodeModel && it.category.equals(category, ignoreCase = true) }
            val nodeSalesOfProduct = allSales.filter { it.pharmacyNode == nodeModel && it.productName.equals(productName, ignoreCase = true) }

            val categorySalesQty = nodeSalesOfCategory.sumOf { it.quantitySold }
            val productSalesQty = nodeSalesOfProduct.sumOf { it.quantitySold }

            if (productSalesQty > 0) {
                score += 30
                reasons.add("Proven SKU demand: sold $productSalesQty units of '$productName' recently")
            } else if (categorySalesQty > 0) {
                score += 20
                reasons.add("Strong class affinity: sold $categorySalesQty units under '$category' category")
            }

            // 3. Step-wise Escalation Classification
            val tier = when {
                score >= 60 -> 1 // High demand + proximate (Targeted Priority-1)
                score >= 30 -> 2 // Moderate demand or proximate (Priority-2)
                else -> 3        // Open general pool (Priority-3)
            }

            RedistributionMatch(
                nodeId = nodeDeviceId,
                pharmacyName = nodeName,
                deviceModel = nodeModel,
                lga = nodeLga,
                state = nodeState,
                score = score,
                reasons = reasons,
                classMatch = categorySalesQty > 0 || productSalesQty > 0,
                locMatch = nodeLga.equals(currentLga, ignoreCase = true),
                escalationTier = tier
            )
        }.sortedByDescending { it.score }
    }

    init {
        deviceId = deviceRepository.getDeviceId()
        deviceRepository.retrieveInitialToken(viewModelScope)

        val cachedBId = prefs.getString("cached_branch_id", null)
        val cachedUid = prefs.getString("cached_uid", null)?.takeIf { it.isNotBlank() }
        val authUser = authRepository.getCurrentUser()
        val authUid = authUser?.uid?.takeIf { it.isNotBlank() }

        // Fail-closed UID consistency check across restarts:
        if (authUid != null && cachedUid != null && authUid != cachedUid) {
            android.util.Log.w(
                "PharmacyViewModel",
                "UID mismatch on startup: authUid '$authUid' differs from cachedUid '$cachedUid'. Invalidating stale cached session."
            )
            fallbackToUnconfiguredBranch("Session UID mismatch on startup")
            prefs.edit()
                .remove("cached_uid")
                .remove("cached_branch_id")
                .remove("cached_branch_name")
                .remove("cached_role")
                .remove("cached_name")
                .remove("cached_phone")
                .remove("cached_is_system_admin")
                .remove("cached_pharmacist_name")
                .remove("cached_user_name")
                .apply()
        }

        if (authUser != null) {
            handleUserAuthenticated(authUser)
        }

        val startupUid = getCurrentUserUid()
        if (!cachedBId.isNullOrEmpty() && startupUid.isNotBlank()) {
            viewModelScope.launch {
                val isAuthorized = repository.isUserAuthorizedForBranch(startupUid, cachedBId) || isCurrentUserSystemAdmin()
                val isTerminalValid = deviceRepository.isTerminalBranchValid(cachedBId)
                if (isAuthorized && isTerminalValid) {
                    setupBranchRealtimeSync(cachedBId)
                } else {
                    fallbackToUnconfiguredBranch("Stored branch session invalid or unauthorized on startup")
                }
            }
        } else if (!cachedBId.isNullOrEmpty() && startupUid.isBlank()) {
            fallbackToUnconfiguredBranch("No active authenticated session on startup")
        }
        viewModelScope.launch {
            kotlinx.coroutines.delay(1500)
            _isProfileLoading.value = false
        }

        // Connection Monitoring Network Callback
        try {
            val connectivityManager = application.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            _isOnline.value = isNetworkAvailable(application)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                connectivityManager.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: android.net.Network) {
                        val online = isNetworkAvailable(application)
                        _isOnline.value = online
                        if (online) {
                            triggerImmediateSync()
                            viewModelScope.launch {
                                try {
                                    deviceRepository.syncPendingRegistration()
                                } catch (e: Exception) {
                                    // Fail-safe
                                }
                            }
                        }
                    }
                    override fun onLost(network: android.net.Network) {
                        _isOnline.value = isNetworkAvailable(application)
                    }
                })
            } else {
                val networkRequest = android.net.NetworkRequest.Builder()
                    .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                connectivityManager.registerNetworkCallback(networkRequest, object : android.net.ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: android.net.Network) {
                        val online = isNetworkAvailable(application)
                        _isOnline.value = online
                        if (online) {
                            triggerImmediateSync()
                            viewModelScope.launch {
                                try {
                                    deviceRepository.syncPendingRegistration()
                                } catch (e: Exception) {
                                    // Fail-safe
                                }
                            }
                        }
                    }
                    override fun onLost(network: android.net.Network) {
                        _isOnline.value = isNetworkAvailable(application)
                    }
                })
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // Start repository flows for dynamic feature flags, nodes, requests, branches, and canonical products
        viewModelScope.launch {
            repository.observeDeviceConfig(deviceId)
                .catch { e -> android.util.Log.w("PharmacyViewModel", "observeDeviceConfig failed: ${e.localizedMessage}") }
                .collect { map ->
                    if (map != null) {
                        val aiContent = map["aiContentEnabled"] as? Boolean ?: true
                        val carefluxAi = map["carefluxAiEnabled"] as? Boolean ?: true
                        val suspended = map["isSuspended"] as? Boolean ?: false
                        _isAiContentEnabled.value = aiContent
                        _isCarefluxAiEnabled.value = carefluxAi
                        _isSuspended.value = suspended
                        prefs.edit().putBoolean("user_suspended", suspended).apply()

                    }
                }
        }

        viewModelScope.launch {
            repository.observeAllPharmacists()
                .catch { e -> android.util.Log.w("PharmacyViewModel", "observeAllPharmacists failed: ${e.localizedMessage}") }
                .collect { list ->
                    _registeredNodes.value = list
                }
        }

        viewModelScope.launch {
            repository.observeDeviceConfigs()
                .catch { e -> android.util.Log.w("PharmacyViewModel", "observeDeviceConfigs failed: ${e.localizedMessage}") }
                .collect { list ->
                    _allDeviceConfigs.value = list
                }
        }

        viewModelScope.launch {
            repository.observeKeyCreationRequests()
                .catch { e -> android.util.Log.w("PharmacyViewModel", "observeKeyCreationRequests failed: ${e.localizedMessage}") }
                .collect { list ->
                    _keyRequests.value = list
                }
        }

        startObservingBranches()
        startObservingAuthorizedBranches()

        _canonicalProductCatalog.value = defaultCanonicalProducts
        viewModelScope.launch {
            repository.observeCanonicalProducts()
                .catch { e -> android.util.Log.w("PharmacyViewModel", "observeCanonicalProducts failed: ${e.localizedMessage}") }
                .collect { list ->
                    val remoteList = list.mapNotNull { itemMap ->
                        try {
                            val name = itemMap["name"] as? String ?: ""
                            val dosage = itemMap["dosage"] as? String ?: ""
                            if (name.isBlank()) return@mapNotNull null
                            com.example.data.CanonicalProduct(
                                id = itemMap["id"] as? String ?: "",
                                name = name,
                                dosage = dosage,
                                category = itemMap["category"] as? String ?: "General",
                                unitForm = itemMap["unitForm"] as? String ?: "Tablet",
                                brand = itemMap["brand"] as? String ?: "Generic",
                                defaultPrice = (itemMap["defaultPrice"] as? Number)?.toDouble() ?: 0.0,
                                minStockThreshold = (itemMap["minStockThreshold"] as? Number)?.toInt() ?: 10,
                                defaultSupplier = itemMap["defaultSupplier"] as? String ?: "Standard Wholesaler",
                                isCustomAdded = itemMap["isCustomAdded"] as? Boolean ?: true,
                                addedAt = (itemMap["addedAt"] as? Number)?.toLong() ?: System.currentTimeMillis()
                            )
                        } catch (ex: Exception) {
                            null
                        }
                    }

                    val merged = defaultCanonicalProducts.toMutableList()
                    remoteList.forEach { remoteItem ->
                        val existingIndex = merged.indexOfFirst {
                            it.name.equals(remoteItem.name, ignoreCase = true) &&
                            it.dosage.equals(remoteItem.dosage, ignoreCase = true)
                        }
                        if (existingIndex >= 0) {
                            merged[existingIndex] = remoteItem
                        } else {
                            merged.add(0, remoteItem)
                        }
                    }
                    _canonicalProductCatalog.value = merged
                }
        }

        loadTemplates()
        loadCommunicationDrafts()

        viewModelScope.launch {
            repository.allInventoryItems.collect {
                _isInventoryLoading.value = false
            }
        }

        triageConditions = repository.allTriageConditions.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        receipts = @OptIn(ExperimentalCoroutinesApi::class) _currentPharmacistBranchId.flatMapLatest { branch ->
            val b = branch ?: ""
            if (b.isBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.getReceiptsForBranch(b)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        operationTasks = @OptIn(ExperimentalCoroutinesApi::class) _currentPharmacistBranchId.flatMapLatest { branch ->
            val b = branch ?: ""
            if (b.isBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.getOperationTasksForBranch(b)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        inventoryItems = @OptIn(ExperimentalCoroutinesApi::class) _currentPharmacistBranchId.flatMapLatest { branch ->
            val b = branch ?: ""
            if (b.isBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.getInventoryForBranch(b)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        lowStockItems = @OptIn(ExperimentalCoroutinesApi::class) _currentPharmacistBranchId.flatMapLatest { branch ->
            val b = branch ?: ""
            if (b.isBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.getLowStockItemsForBranch(b)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        val cutoff14Days = System.currentTimeMillis() - (14L * 24 * 60 * 60 * 1000L)
        reconciled14DaysRatio = inventoryItems.map { items ->
            if (items.isEmpty()) 1.0f
            else {
                val cutoff = System.currentTimeMillis() - (14L * 24 * 60 * 60 * 1000L)
                val reconciled = items.count { it.lastReconciledAt >= cutoff }
                reconciled.toFloat() / items.size.toFloat()
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1.0f)

        unreconciled14DaysCount = inventoryItems.map { items ->
            val cutoff = System.currentTimeMillis() - (14L * 24 * 60 * 60 * 1000L)
            items.count { it.lastReconciledAt < cutoff }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

        overdueReconciliationItems = inventoryItems.map { items ->
            val cutoff = System.currentTimeMillis() - (14L * 24 * 60 * 60 * 1000L)
            items.filter { it.lastReconciledAt < cutoff }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        prescriptionVolumes = repository.allPrescriptionVolumes.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        customerAlerts = repository.allCustomerAlerts.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        customers = @OptIn(ExperimentalCoroutinesApi::class) _currentPharmacistBranchId.flatMapLatest { branch ->
            val b = branch ?: ""
            if (b.isBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.getCustomersForBranch(b)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        customerMedications = @OptIn(ExperimentalCoroutinesApi::class) _currentPharmacistBranchId.flatMapLatest { branch ->
            val b = branch ?: ""
            if (b.isBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.getCustomerMedicationsForBranch(b)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        clinicalInterventions = @OptIn(ExperimentalCoroutinesApi::class) _currentPharmacistBranchId.flatMapLatest { branch ->
            val b = branch ?: ""
            if (b.isBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.getClinicalInterventionsForBranch(b)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        medicationSales = @OptIn(ExperimentalCoroutinesApi::class) _currentPharmacistBranchId.flatMapLatest { branch ->
            val b = branch ?: ""
            if (b.isBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.getMedicationSalesForBranch(b)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        rescueCustody = _currentPharmacistBranchId.flatMapLatest { branch ->
            if (branch.isNullOrBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.observeRescueCustody(branch)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        activeRescueCustody = _currentPharmacistBranchId.flatMapLatest { branch ->
            if (branch.isNullOrBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.observeActiveRescueCustody(branch)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        rescueListings = repository.allRescueListings.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        adminAuditLogs = repository.allAdminAuditLogs.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        inventoryBatches = repository.allInventoryBatches.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        smsLogs = repository.allSmsLogs.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        expiryAlertClaims = repository.allExpiryAlertClaims.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        organization = repository.organization.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = null
        )

        allUsers = repository.allUsers.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        inventoryLedgerEntries = @OptIn(ExperimentalCoroutinesApi::class) _currentPharmacistBranchId.flatMapLatest { branch ->
            val b = branch ?: ""
            if (b.isBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.getInventoryLedgerEntriesForBranch(b)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        saleTransactions = @OptIn(ExperimentalCoroutinesApi::class) _currentPharmacistBranchId.flatMapLatest { branch ->
            val b = branch ?: ""
            if (b.isBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.getSaleTransactionsForBranch(b)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        paymentTransactions = @OptIn(ExperimentalCoroutinesApi::class) _currentPharmacistBranchId.flatMapLatest { branch ->
            val b = branch ?: ""
            if (b.isBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.getPaymentsForBranch(b)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        suppliers = @OptIn(ExperimentalCoroutinesApi::class) _currentPharmacistBranchId.flatMapLatest { branch ->
            val b = branch ?: ""
            if (b.isBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.getSuppliersByBranch(b)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        purchaseOrders = @OptIn(ExperimentalCoroutinesApi::class) _currentPharmacistBranchId.flatMapLatest { branch ->
            val b = branch ?: ""
            if (b.isBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.getPurchaseOrdersByBranch(b)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        purchaseReceipts = @OptIn(ExperimentalCoroutinesApi::class) _currentPharmacistBranchId.flatMapLatest { branch ->
            val b = branch ?: ""
            if (b.isBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.getPurchaseReceiptsByBranch(b)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        outboxRecords = @OptIn(ExperimentalCoroutinesApi::class) _currentPharmacistBranchId.flatMapLatest { branch ->
            val b = branch ?: ""
            if (b.isBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.getOutboxRecordsForBranch(b)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        // Real-time synchronization via repository flows
        viewModelScope.launch {
            repository.observeExpiryRescueListings()
                .catch { e -> android.util.Log.w("PharmacyViewModel", "observeExpiryRescueListings failed: ${e.localizedMessage}") }
                .collect { list ->
                try {
                    val activeFirestoreIds = list.mapNotNull { it["firestoreId"] as? String }.toSet()
                    
                    // Step 1: Prune local listings that are retracted/removed
                    val localListings = rescueListings.value
                    for (local in localListings) {
                        if (local.firestoreId.isNotEmpty() && !activeFirestoreIds.contains(local.firestoreId)) {
                            if (System.currentTimeMillis() - local.listedAt > 30000L) {
                                repository.deleteRescueListingByFirestoreId(local.firestoreId)
                            }
                        }
                    }

                    // Step 2: Insert or update newly fetched/updated documents
                    for (itemMap in list) {
                        val remoteId = itemMap["firestoreId"] as? String ?: itemMap["id"] as? String ?: continue
                        val name = itemMap["productName"] as? String ?: ""
                        val batch = itemMap["batchNumber"] as? String ?: ""
                        val qty = (itemMap["quantity"] as? Number)?.toInt() ?: 0
                        val expDate = (itemMap["expiryDate"] as? Number)?.toLong() ?: 0L
                        val price = (itemMap["sellingPrice"] as? Number)?.toDouble() ?: 0.0
                        val comm = (itemMap["commissionPercentage"] as? Number)?.toDouble() ?: 10.0
                        val dur = (itemMap["rescueDurationDays"] as? Number)?.toInt() ?: 30
                        val origNode = itemMap["ownerDeviceId"] as? String ?: ""
                        val origNodeModel = itemMap["ownerDeviceModel"] as? String ?: ""
                        val listedAtTime = (itemMap["listedAt"] as? Number)?.toLong() ?: System.currentTimeMillis()
                        val statusStr = itemMap["status"] as? String ?: "Available"
                        val acceptedNode = itemMap["acceptedByDeviceId"] as? String ?: ""
                        val acceptedNodeModel = itemMap["acceptedByDeviceModel"] as? String ?: ""
                        val acceptedAtTime = (itemMap["acceptedAt"] as? Number)?.toLong() ?: 0L
                        val soldAtTime = (itemMap["soldAt"] as? Number)?.toLong() ?: 0L
                        val profitVal = (itemMap["profitShareAmount"] as? Number)?.toDouble() ?: 0.0

                        val matched = repository.getRescueListingByFirestoreId(remoteId)
                        val idToUse = matched?.id ?: 0
                        val lga = itemMap["ownerLga"] as? String ?: ""
                        val state = itemMap["ownerState"] as? String ?: ""

                        repository.insertRescueListing(
                            RescueListing(
                                id = idToUse,
                                firestoreId = remoteId,
                                productName = name,
                                batchNumber = batch,
                                quantity = qty,
                                expiryDate = expDate,
                                sellingPrice = price,
                                commissionPercentage = comm,
                                rescueDurationDays = dur,
                                ownerDeviceId = origNode,
                                ownerDeviceModel = origNodeModel,
                                listedAt = listedAtTime,
                                status = statusStr,
                                acceptedByDeviceId = acceptedNode,
                                acceptedByDeviceModel = acceptedNodeModel,
                                acceptedAt = acceptedAtTime,
                                soldAt = soldAtTime,
                                profitShareAmount = profitVal,
                                ownerLga = lga,
                                ownerState = state
                            )
                        )
                    }
                } catch (error: Exception) {
                    error.printStackTrace()
                }
            }
        }

        viewModelScope.launch {
            repository.observeAdminAuditLogs()
                .catch { e -> android.util.Log.w("PharmacyViewModel", "observeAdminAuditLogs failed: ${e.localizedMessage}") }
                .collect { list ->
                for (data in list) {
                    val act = data["actionPerformed"] as? String ?: ""
                    val admin = data["adminName"] as? String ?: ""
                    val timestampVal = (data["timestamp"] as? Number)?.toLong() ?: System.currentTimeMillis()
                    val affected = data["affectedNodeId"] as? String ?: ""
                    val affectedModel = data["affectedNodeModel"] as? String ?: ""
                    val res = data["reason"] as? String ?: ""

                    val matches = adminAuditLogs.value.any { it.actionPerformed == act && it.timestamp == timestampVal }
                    if (!matches) {
                        repository.insertAdminAuditLog(
                            AdminAuditLog(
                                adminName = admin,
                                actionPerformed = act,
                                timestamp = timestampVal,
                                affectedNodeId = affected,
                                affectedNodeModel = affectedModel,
                                reason = res
                            )
                        )
                    }
                }
            }
        }

        // Seed baseline product registry if database is launched empty
        viewModelScope.launch {
            repository.allInventoryItems.collect { items ->
                if (items.isEmpty()) {
                    seedDatabase()
                }
            }
        }
        viewModelScope.launch {
            repository.allTriageConditions.collect { conds ->
                if (conds.isEmpty()) {
                    seedTriageDatabase()
                }
            }
        }

        // Auto-refresh automated operational & expiry verification tasks on startup
        viewModelScope.launch {
            kotlinx.coroutines.delay(1500)
            dispatchAutomatedVerificationTasks()
        }
    }

    private suspend fun seedTriageDatabase() {
        val defaultConditions = listOf(
            TriageCondition(
                conditionName = "Urinary Tract Infection (UTI)",
                alternativeNames = "Cystitis, Water Infection",
                category = "Urology",
                briefDescription = "Gram-negative bacterial invasion of the lower urinary tract, extremely common in adult females.",
                keySymptoms = "Dysuria, increased frequency, urgency, suprapubic pain, cloudy/foul-smelling urine.",
                questionsJson = """[{"question":"How long have you felt this burning pain or urgency?","required":true,"isRedFlag":false},{"question":"Do you have lower back pain, flank pain, or fever/chills?","required":true,"isRedFlag":true},{"question":"Is there any visible blood in your urine?","required":true,"isRedFlag":true},{"question":"Are you currently pregnant or could you be?","required":true,"isRedFlag":true},{"question":"Have you experienced vaginal discharge or itching?","required":true,"isRedFlag":false}]""",
                referralCriteria = "Flank pain, fever, pregnancy, male patients, hematuria, pediatric patients, recurrent infections (>2 in 6 months).",
                severityAssessment = "Mild dysuria without systemic symptoms is low risk. Systemic symptoms (fever, chills), pregnancy, male gender, or child patient points to high risk requiring immediate GP or ER referral.",
                recommendedOtcs = "Sodium Citrate / Potassium Citrate sachets (symptomatic relief), Cranberry extract, fluid intake. Paracetamol/Ibuprofen for pain.",
                prescriptionOptions = "Nitrofurantoin 100mg Modified Release (twice daily for 3 days), Trimethoprim 200mg (twice daily for 3 days) as per local microbiology guidelines.",
                counsellingPoints = "Complete the entire antibiotic course if prescribed. Drink 2-3 liters of water. Avoid acidic/caffeinated drinks to prevent bladder irritation.",
                lifestyleAdvice = "Wipe front to back. Empty bladder post-coitus. Avoid scented products or bubble baths.",
                followUpTimeline = "48-72 hours. If symptoms worsen or fail to start resolving within 48 hours of starting treatment, consult GP.",
                whatsappTemplate = "Hello [Patient Name],\n\nBased on our discussion, I would like to understand your symptoms better.\n\nPlease reply with:\n1. How long have the symptoms been present?\n2. Do you have lower back/flank pain or fever?\n3. Is there blood in your urine?\n4. Are you pregnant?\n5. Do you have vaginal discharge or itching?\n\nYour answers will help us guide you appropriately.\n\nRegards,\nCareflux Pharmacist",
                isFavorite = true,
                usageCount = 0,
                lastEditedBy = "System",
                lastUpdated = System.currentTimeMillis()
            ),
            TriageCondition(
                conditionName = "Gastroesophageal Reflux Disease (GERD)",
                alternativeNames = "Heartburn, Acid Reflux, Indigestion",
                category = "Gastroenterology",
                briefDescription = "Retrograde flow of stomach acid into the esophagus, irritating the esophageal lining.",
                keySymptoms = "Heartburn (retrosternal burning), acid regurgitation, dysphagia, chest pain.",
                questionsJson = """[{"question":"Do you experience a burning sensation in your chest, especially after eating or when lying down?","required":true,"isRedFlag":false},{"question":"Do you have difficulty swallowing or pain when swallowing?","required":true,"isRedFlag":true},{"question":"Have you experienced unexplained weight loss or blood in vomit/stool?","required":true,"isRedFlag":true},{"question":"Do you experience persistent coughing, hoarseness, or wheezing?","required":true,"isRedFlag":false}]""",
                referralCriteria = "Dysphagia, odynophagia, unexplained weight loss, hematemesis, black tarry stools (melena), chest pain radiating to arm/jaw, symptoms lasting >4 weeks without relief.",
                severityAssessment = "Intermittent/mild symptoms are manageable OTC. Daily/severe symptoms, especially with red flags (difficulty swallowing, weight loss), represent high risk needing diagnostic evaluation.",
                recommendedOtcs = "Antacids (Gaviscon, Mylanta) for immediate relief; H2 Receptor Antagonists (Famotidine) or PPIs (Omeprazole, Esomeprazole) for acid suppression.",
                prescriptionOptions = "High dose PPIs (Lansoprazole 30mg), H2RAs, or prokinetics as prescribed by a GP.",
                counsellingPoints = "Take PPIs 30-60 minutes before the first meal of the day. Avoid taking antacids within 2 hours of other medications as they can reduce absorption.",
                lifestyleAdvice = "Eat smaller, more frequent meals. Avoid lying down for at least 3 hours after eating. Elevate the head of your bed by 6-8 inches. Limit trigger foods (fatty/spicy, chocolate, caffeine, citrus, alcohol).",
                followUpTimeline = "2 weeks. If OTC treatments do not resolve symptoms, or if symptoms recur when stopping medication, refer to a GP.",
                whatsappTemplate = "Hello [Patient Name],\n\nBased on our discussion, I would like to understand your symptoms better.\n\nPlease reply with:\n1. How long have you had these reflux/heartburn symptoms?\n2. Do you experience difficulty or pain when swallowing?\n3. Have you had any unexplained weight loss or blood in vomit/stool?\n4. Do you experience persistent coughing or hoarseness?\n\nYour answers will help us guide you appropriately.\n\nRegards,\nCareflux Pharmacist",
                isFavorite = false,
                usageCount = 0,
                lastEditedBy = "System",
                lastUpdated = System.currentTimeMillis()
            )
        )
        for (cond in defaultConditions) {
            repository.insertTriageCondition(cond)
        }
    }

    private suspend fun seedDatabase() {
        // Database is left empty by default to allow the user to start from a clean slate.
        // AI insights will generate naturally based on the data the user imports/creates.
    }

    // --- Actions ---

    fun insertAndSyncInventoryItem(item: InventoryItem) {
        viewModelScope.launch {
            saveAndSyncInventoryItemDirectly(item)
        }
    }

    private suspend fun saveAndSyncInventoryItemDirectly(item: InventoryItem): Int {
        val now = System.currentTimeMillis()
        val itemBranchId: String
        val itemUserUid: String
        if (item.id == 0) {
            itemBranchId = item.branchId.ifBlank { getActiveBranchId() }
            itemUserUid = item.originatingUserUid.ifBlank { getCurrentUserUid() }
            if (itemBranchId.isBlank() || itemUserUid.isBlank()) {
                android.util.Log.e("PharmacyViewModel", "Cannot create inventory item: missing lineage. Failing closed.")
                return 0
            }
            // Tenant authorization verification: non-admins cannot create items for arbitrary external branches
            val activeBranch = getActiveBranchId()
            if (!isCurrentUserAdmin() && activeBranch.isNotBlank() && itemBranchId != activeBranch) {
                android.util.Log.e("PharmacyViewModel", "Tenant authorization breach attempt: User in branch $activeBranch tried creating inventory in branch $itemBranchId. Failing closed.")
                return 0
            }
        } else {
            if (item.branchId.isBlank() || item.originatingUserUid.isBlank()) {
                android.util.Log.e("PharmacyViewModel", "Cannot update inventory item ${item.id}: missing lineage. Failing closed.")
                return 0
            }
            itemBranchId = item.branchId
            itemUserUid = item.originatingUserUid
        }
        val updated = item.copy(
            lastUpdated = now,
            branchId = itemBranchId,
            originatingUserUid = itemUserUid
        )
        val map = mapOf(
            "id" to updated.id,
            "name" to updated.name,
            "dosage" to updated.dosage,
            "stockQuantity" to updated.stockQuantity,
            "minRequiredStock" to updated.minRequiredStock,
            "category" to updated.category,
            "price" to updated.price,
            "expiryDate" to updated.expiryDate,
            "batchNumber" to updated.batchNumber,
            "supplier" to updated.supplier,
            "unitForm" to updated.unitForm,
            "lastSoldDate" to updated.lastSoldDate,
            "totalSoldQuantity" to updated.totalSoldQuantity,
            "brand" to updated.brand,
            "salesStrategy" to updated.salesStrategy,
            "lastUpdated" to updated.lastUpdated,
            "lastReconciledAt" to updated.lastReconciledAt,
            "branchId" to itemBranchId,
            "originatingUserUid" to itemUserUid,
            "imageUri" to (updated.imageUri ?: "")
        )
        val outboxRecord = com.example.data.sync.SyncOutboxRecord(
            branchId = itemBranchId,
            entityType = "INVENTORY",
            entityId = if (updated.id != 0) updated.id.toString() else "0",
            operationType = "UPSERT",
            payloadJson = org.json.JSONObject(map).toString(),
            originatingUserUid = itemUserUid
        )
        val finalId = if (updated.id == 0) {
            repository.insertInventoryItemAndOutbox(updated, outboxRecord).toInt()
        } else {
            repository.updateInventoryItemAndOutbox(updated, outboxRecord)
            updated.id
        }
        val finalItem = updated.copy(id = finalId)
        syncEntityToFirestore("branch_inventory", finalItem.id.toString(), map)
        return finalItem.id
    }

    fun recordDoubleEntryLedger(
        itemId: Int,
        itemName: String,
        batchNumber: String = "",
        transactionType: String,
        debitAccount: String,
        creditAccount: String,
        quantity: Int,
        unitPrice: Double = 0.0,
        totalValue: Double = 0.0,
        referenceId: String = "",
        notes: String = ""
    ) {
        viewModelScope.launch {
            val actor = _currentPharmacistName.value ?: "Pharmacist"
            val absQty = kotlin.math.abs(quantity)
            val computedValue = if (totalValue > 0.0) totalValue else (absQty * unitPrice)
            val entry = com.example.data.InventoryLedgerEntry(
                inventoryItemId = itemId,
                itemName = itemName,
                batchNumber = batchNumber,
                transactionType = transactionType,
                debitAccount = debitAccount,
                creditAccount = creditAccount,
                quantity = absQty,
                unitPrice = unitPrice,
                totalValue = computedValue,
                referenceId = referenceId,
                actorName = actor,
                notes = notes,
                timestamp = System.currentTimeMillis()
            )
            repository.insertInventoryLedgerEntry(entry)
        }
    }

    fun addCustomCanonicalProduct(
        name: String,
        dosage: String,
        category: String,
        unitForm: String = "Tablet",
        brand: String = "Generic",
        defaultPrice: Double = 0.0,
        minStockThreshold: Int = 10,
        supplier: String = "Standard Wholesaler",
        initialQty: Int = 20,
        batchNumber: String = "",
        onFinished: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val cleanName = name.trim()
        val cleanDosage = dosage.trim()
        val cleanCategory = category.trim().ifBlank { "General" }
        val newId = "CP-CUSTOM-${System.currentTimeMillis()}"

        val newCanonicalProduct = com.example.data.CanonicalProduct(
            id = newId,
            name = cleanName,
            dosage = cleanDosage,
            category = cleanCategory,
            unitForm = unitForm.ifBlank { "Tablet" },
            brand = brand.ifBlank { "Generic" },
            defaultPrice = defaultPrice,
            minStockThreshold = minStockThreshold,
            defaultSupplier = supplier.ifBlank { "Standard Wholesaler" },
            isCustomAdded = true,
            addedAt = System.currentTimeMillis()
        )

        // 1. Add to local memory flow
        val currentList = _canonicalProductCatalog.value.toMutableList()
        val existingIdx = currentList.indexOfFirst {
            it.name.equals(cleanName, ignoreCase = true) && it.dosage.equals(cleanDosage, ignoreCase = true)
        }
        if (existingIdx >= 0) {
            currentList[existingIdx] = newCanonicalProduct
        } else {
            currentList.add(0, newCanonicalProduct)
        }
        _canonicalProductCatalog.value = currentList

        // 2. Sync to remote master collection "canonical_products"
        viewModelScope.launch {
            val productMap = mapOf(
                "id" to newId,
                "name" to cleanName,
                "dosage" to cleanDosage,
                "category" to cleanCategory,
                "unitForm" to unitForm,
                "brand" to brand,
                "defaultPrice" to defaultPrice,
                "minStockThreshold" to minStockThreshold,
                "defaultSupplier" to supplier,
                "isCustomAdded" to true,
                "addedAt" to System.currentTimeMillis()
            )
            repository.upsertRemoteDocument("canonical_products", newId, productMap)
        }

        // 3. Immediately insert into active branch inventory
        addOrUpdateInventory(
            name = cleanName,
            dosage = cleanDosage,
            currentStock = initialQty,
            minStock = minStockThreshold,
            category = cleanCategory,
            price = defaultPrice,
            unitForm = unitForm,
            brand = brand,
            supplier = supplier,
            batchNumber = batchNumber.ifBlank { "BAT-${(10000..99999).random()}" },
            reason = "Custom Product Creation & Catalog Registration"
        )

        logAdminAction(
            admin = _currentPharmacistName.value ?: "Pharmacist",
            action = "ADD_CUSTOM_CANONICAL_PRODUCT",
            nodeId = deviceId,
            nodeModel = android.os.Build.MODEL,
            reason = "Added custom product '$cleanName $cleanDosage' to Universal Canonical Product Catalog and Active Branch Inventory."
        )

        onFinished(true, "Successfully added '$cleanName' to Universal Catalog & Branch Inventory!")
    }

    fun addProductsFromCanonicalCatalog(
        selectedItems: List<Triple<com.example.data.CanonicalProduct, Int, Double>>,
        defaultBatchNumber: String = "",
        defaultSupplier: String = "",
        onFinished: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        if (selectedItems.isEmpty()) {
            onFinished(false, "No items selected to import.")
            return
        }

        var addedCount = 0
        selectedItems.forEach { (canonProduct, qty, priceOverride) ->
            val itemPrice = if (priceOverride > 0.0) priceOverride else canonProduct.defaultPrice
            val batch = defaultBatchNumber.ifBlank { "BAT-${(10000..99999).random()}" }
            val supp = defaultSupplier.ifBlank { canonProduct.defaultSupplier }

            addOrUpdateInventory(
                name = canonProduct.name,
                dosage = canonProduct.dosage,
                currentStock = qty,
                minStock = canonProduct.minStockThreshold,
                category = canonProduct.category,
                price = itemPrice,
                unitForm = canonProduct.unitForm,
                brand = canonProduct.brand,
                supplier = supp,
                batchNumber = batch,
                reason = "Import from Universal Canonical Catalog"
            )
            addedCount++
        }

        logAdminAction(
            admin = _currentPharmacistName.value ?: "Pharmacist",
            action = "IMPORT_CANONICAL_CATALOG",
            nodeId = deviceId,
            nodeModel = android.os.Build.MODEL,
            reason = "Imported $addedCount product(s) from Universal Canonical Catalog into active branch inventory."
        )

        onFinished(true, "Successfully added $addedCount product(s) to your branch inventory!")
    }

    fun addOrUpdateInventory(
        name: String,
        dosage: String,
        currentStock: Int,
        minStock: Int,
        category: String,
        price: Double = 0.0,
        id: Int = 0,
        updateStockStats: Boolean = false,
        addedQty: Int = 0,
        expiryDate: Long? = null,
        batchNumber: String = "",
        supplier: String = "",
        imageUri: String? = null,
        unitForm: String = "",
        brand: String = "",
        reason: String = "Manual Adjustment",
        isFastMoving: Boolean? = null
    ) {
        viewModelScope.launch {
            var actualId = id
            var previousExisting: com.example.data.InventoryItem? = null
            
            val currentBranchId = getActiveBranchId()
            if (actualId == 0) {
                // Find all existing items with the same name within the active branch
                val existingItems = repository.getInventoryItemsByName(name.trim()).filter { it.branchId == currentBranchId }
                
                // Strictly match dosage, unitForm, and batchNumber to treat each variant as an individual entity
                previousExisting = existingItems.find { 
                    it.dosage.trim().equals(dosage.trim(), ignoreCase = true) &&
                    (unitForm.isBlank() || it.unitForm.trim().equals(unitForm.trim(), ignoreCase = true)) &&
                    it.batchNumber.trim().equals(batchNumber.trim(), ignoreCase = true)
                }

                if (previousExisting != null) {
                    actualId = previousExisting.id
                }
            } else {
                previousExisting = repository.getInventoryItemById(actualId)
            }

            val oldQty = previousExisting?.stockQuantity ?: 0
            val delta = currentStock - oldQty

            val itemExpiry = expiryDate ?: previousExisting?.expiryDate ?: 0L
            val itemBatch = batchNumber.ifBlank { previousExisting?.batchNumber ?: "" }
            val itemSupplier = supplier.ifBlank { previousExisting?.supplier ?: "" }
            val itemUnitForm = unitForm.ifBlank { previousExisting?.unitForm ?: "" }
            val itemBrand = brand.ifBlank { previousExisting?.brand ?: "" }
            val itemLastSold = if (updateStockStats) System.currentTimeMillis() else previousExisting?.lastSoldDate ?: 0L
            val itemSoldQty = (previousExisting?.totalSoldQuantity ?: 0) + (if (updateStockStats) addedQty else 0)
            val finalImageUri = imageUri ?: previousExisting?.imageUri
            val finalFastMoving = isFastMoving ?: previousExisting?.isFastMoving ?: false

            val itemBranchId: String
            val itemUserUid: String
            if (previousExisting != null) {
                if (previousExisting.branchId.isBlank() || previousExisting.originatingUserUid.isBlank()) {
                    android.util.Log.e("PharmacyViewModel", "Cannot update inventory item ${previousExisting.id}: missing tenant lineage. Failing closed.")
                    return@launch
                }
                itemBranchId = previousExisting.branchId
                itemUserUid = previousExisting.originatingUserUid
            } else {
                itemBranchId = getActiveBranchId()
                itemUserUid = getCurrentUserUid()
                if (itemBranchId.isBlank() || itemUserUid.isBlank()) {
                    android.util.Log.e("PharmacyViewModel", "Cannot create inventory item: missing lineage. Failing closed.")
                    return@launch
                }
                val activeBranch = getActiveBranchId()
                if (!isCurrentUserAdmin() && activeBranch.isNotBlank() && itemBranchId != activeBranch) {
                    android.util.Log.e("PharmacyViewModel", "Tenant authorization breach attempt: User in branch $activeBranch tried creating inventory in branch $itemBranchId. Failing closed.")
                    return@launch
                }
            }
            val currentBranchName = _currentPharmacistBranchName.value ?: "Careflux"
            val now = System.currentTimeMillis()

            val isManager = _currentPharmacistRole.value == "Branch Manager" || isCurrentUserAdmin()
            val userName = _currentPharmacistName.value ?: "Staff Pharmacist"
            val userRole = _currentPharmacistRole.value ?: "Pharmacist"
            val finalReason = if (previousExisting == null) "Initial Stock Intake" else reason

            var finalSavedId = actualId

            if (previousExisting == null && actualId == 0) {
                // Creating a brand new InventoryItem
                val newItem = com.example.data.InventoryItem(
                    id = 0,
                    name = name.trim(),
                    dosage = dosage.trim(),
                    stockQuantity = currentStock,
                    minRequiredStock = minStock,
                    category = category.trim(),
                    price = price,
                    expiryDate = itemExpiry,
                    batchNumber = itemBatch,
                    supplier = itemSupplier,
                    unitForm = itemUnitForm,
                    lastSoldDate = itemLastSold,
                    totalSoldQuantity = itemSoldQty,
                    imageUri = finalImageUri,
                    brand = itemBrand,
                    isFastMoving = finalFastMoving,
                    branchId = itemBranchId,
                    originatingUserUid = itemUserUid,
                    lastUpdated = now
                )

                if (currentStock > 0) {
                    val initialBatch = com.example.data.InventoryBatch(
                        id = 0,
                        inventoryItemId = 0,
                        batchNumber = itemBatch.ifBlank { "LOT-${System.currentTimeMillis() % 100000}" },
                        stockQuantity = currentStock,
                        expiryDate = itemExpiry,
                        price = price,
                        costPrice = 0.0,
                        receivedAt = now,
                        status = com.example.data.BatchStatus.ACTIVE
                    )
                    val ledgerEntry = com.example.data.InventoryLedgerEntry(
                        inventoryItemId = 0,
                        itemName = newItem.name,
                        batchNumber = initialBatch.batchNumber,
                        transactionType = "STOCK_INTAKE",
                        debitAccount = "BRANCH:$currentBranchName",
                        creditAccount = if (newItem.supplier.isNotBlank()) "SUPPLIER:${newItem.supplier}" else "SUPPLIER:Acquisitions",
                        quantity = currentStock,
                        unitPrice = price,
                        totalValue = currentStock * price,
                        referenceId = "INTAKE_${System.currentTimeMillis()}",
                        actorName = userName,
                        notes = finalReason,
                        timestamp = now
                    )
                    val map = mapOf(
                        "id" to 0,
                        "name" to newItem.name,
                        "dosage" to newItem.dosage,
                        "stockQuantity" to newItem.stockQuantity,
                        "minRequiredStock" to newItem.minRequiredStock,
                        "category" to newItem.category,
                        "price" to newItem.price,
                        "expiryDate" to newItem.expiryDate,
                        "batchNumber" to initialBatch.batchNumber,
                        "supplier" to newItem.supplier,
                        "unitForm" to newItem.unitForm,
                        "lastSoldDate" to newItem.lastSoldDate,
                        "totalSoldQuantity" to newItem.totalSoldQuantity,
                        "brand" to newItem.brand,
                        "salesStrategy" to newItem.salesStrategy,
                        "lastUpdated" to newItem.lastUpdated,
                        "branchId" to itemBranchId,
                        "originatingUserUid" to itemUserUid,
                        "imageUri" to (newItem.imageUri ?: "")
                    )
                    val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                        branchId = itemBranchId,
                        entityType = "INVENTORY",
                        entityId = "0",
                        operationType = "UPSERT",
                        payloadJson = org.json.JSONObject(map).toString(),
                        originatingUserUid = itemUserUid
                    )
                    finalSavedId = repository.executeInitialStockIntakeTransaction(newItem, initialBatch, ledgerEntry, outboxRecord).toInt()
                    syncEntityToFirestore("branch_inventory", finalSavedId.toString(), map + ("id" to finalSavedId))
                } else {
                    finalSavedId = saveAndSyncInventoryItemDirectly(newItem)
                }
            } else {
                // Updating an existing InventoryItem
                if (delta == 0 || updateStockStats) {
                    // Metadata update or sale stats update (checkout decrements are handled via executeCheckoutTransaction)
                    val updatedItem = previousExisting!!.copy(
                        name = name.trim(),
                        dosage = dosage.trim(),
                        stockQuantity = currentStock,
                        minRequiredStock = minStock,
                        category = category.trim(),
                        price = price,
                        expiryDate = itemExpiry,
                        batchNumber = itemBatch,
                        supplier = itemSupplier,
                        unitForm = itemUnitForm,
                        lastSoldDate = itemLastSold,
                        totalSoldQuantity = itemSoldQty,
                        imageUri = finalImageUri,
                        brand = itemBrand,
                        isFastMoving = finalFastMoving,
                        lastUpdated = now
                    )
                    finalSavedId = saveAndSyncInventoryItemDirectly(updatedItem)
                } else {
                    // Physical stock quantity changed on existing item
                    val existingBatches = repository.getBatchesForItemAndBranchDirect(actualId, itemBranchId)
                    val activeBatches = existingBatches.filter { it.status == com.example.data.BatchStatus.ACTIVE }
                    
                    val targetBatch: com.example.data.InventoryBatch
                    if (itemBatch.isNotBlank()) {
                        val matching = activeBatches.filter { it.batchNumber == itemBatch }
                        if (matching.size == 1) {
                            val matched = matching[0]
                            val newQty = matched.stockQuantity + delta
                            if (newQty < 0) {
                                android.widget.Toast.makeText(getApplication(), "Adjustment failed: Batch stock cannot be negative ($newQty)", android.widget.Toast.LENGTH_LONG).show()
                                return@launch
                            }
                            targetBatch = matched.copy(stockQuantity = newQty)
                        } else if (matching.size > 1) {
                            android.util.Log.e("PharmacyViewModel", "Stock adjustment failed closed: ambiguous batchNumber ($itemBatch) with multiple matching active lots.")
                            android.widget.Toast.makeText(getApplication(), "Multiple lots match batch number. Exact batch selection required.", android.widget.Toast.LENGTH_LONG).show()
                            return@launch
                        } else {
                            android.util.Log.e("PharmacyViewModel", "Stock adjustment failed closed: no matching active batch for $itemBatch.")
                            android.widget.Toast.makeText(getApplication(), "Stock adjustment requires specifying an existing matching batch.", android.widget.Toast.LENGTH_LONG).show()
                            return@launch
                        }
                    } else {
                        // Strict Authority: Missing or ambiguous batch target fails closed
                        android.util.Log.e("PharmacyViewModel", "Stock adjustment failed closed: explicit batch matching required.")
                        android.widget.Toast.makeText(getApplication(), "Stock adjustment requires specifying an existing matching batch.", android.widget.Toast.LENGTH_LONG).show()
                        return@launch
                    }

                    val otherBatches = activeBatches.filter { it.id != targetBatch.id }
                    val newTotalStock = targetBatch.stockQuantity + otherBatches.sumOf { it.stockQuantity }
                    val updatedItem = previousExisting!!.copy(
                        name = name.trim(),
                        dosage = dosage.trim(),
                        stockQuantity = newTotalStock,
                        minRequiredStock = minStock,
                        category = category.trim(),
                        price = price,
                        expiryDate = itemExpiry,
                        batchNumber = itemBatch,
                        supplier = itemSupplier,
                        unitForm = itemUnitForm,
                        lastSoldDate = itemLastSold,
                        totalSoldQuantity = itemSoldQty,
                        imageUri = finalImageUri,
                        brand = itemBrand,
                        isFastMoving = finalFastMoving,
                        lastUpdated = now
                    )

                    val ledgerEntry = com.example.data.InventoryLedgerEntry(
                        inventoryItemId = actualId,
                        itemName = updatedItem.name,
                        batchNumber = targetBatch.batchNumber,
                        transactionType = if (delta > 0) "STOCK_INTAKE" else "STOCK_ADJUSTMENT",
                        debitAccount = if (delta > 0) "BRANCH:$currentBranchName" else "ADJUSTMENT:$finalReason",
                        creditAccount = if (delta > 0) (if (updatedItem.supplier.isNotBlank()) "SUPPLIER:${updatedItem.supplier}" else "SUPPLIER:Acquisitions") else "BRANCH:$currentBranchName",
                        quantity = kotlin.math.abs(delta),
                        unitPrice = price,
                        totalValue = kotlin.math.abs(delta) * price,
                        referenceId = "ADJ_${actualId}_${System.currentTimeMillis()}",
                        actorName = userName,
                        notes = finalReason,
                        timestamp = now
                    )

                    val map = mapOf(
                        "id" to updatedItem.id,
                        "name" to updatedItem.name,
                        "dosage" to updatedItem.dosage,
                        "stockQuantity" to updatedItem.stockQuantity,
                        "minRequiredStock" to updatedItem.minRequiredStock,
                        "category" to updatedItem.category,
                        "price" to updatedItem.price,
                        "expiryDate" to updatedItem.expiryDate,
                        "batchNumber" to updatedItem.batchNumber,
                        "supplier" to updatedItem.supplier,
                        "unitForm" to updatedItem.unitForm,
                        "lastSoldDate" to updatedItem.lastSoldDate,
                        "totalSoldQuantity" to updatedItem.totalSoldQuantity,
                        "brand" to updatedItem.brand,
                        "salesStrategy" to updatedItem.salesStrategy,
                        "lastUpdated" to updatedItem.lastUpdated,
                        "branchId" to itemBranchId,
                        "originatingUserUid" to itemUserUid,
                        "imageUri" to (updatedItem.imageUri ?: "")
                    )
                    val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                        branchId = itemBranchId,
                        entityType = "INVENTORY",
                        entityId = updatedItem.id.toString(),
                        operationType = "UPSERT",
                        payloadJson = org.json.JSONObject(map).toString(),
                        originatingUserUid = itemUserUid
                    )

                    repository.executeInventoryBatchMutationTransaction(updatedItem, listOf(targetBatch), ledgerEntry, outboxRecord)
                    syncEntityToFirestore("branch_inventory", updatedItem.id.toString(), map)
                    finalSavedId = updatedItem.id
                }
            }

            // Log stock adjustments for manual audits (exclude checkout reductions)
            if (delta != 0 && !updateStockStats) {
                val auditMap = hashMapOf(
                    "branchId" to itemBranchId,
                    "uid" to itemUserUid,
                    "displayName" to userName,
                    "role" to userRole,
                    "action" to "STOCK_ADJUSTMENT",
                    "timestamp" to now,
                    "details" to if (previousExisting == null) 
                        "Registered new medication '$name' with initial stock of $currentStock units."
                    else
                        "Adjusted stock of $name ($dosage) from $oldQty to $currentStock (change: ${if (delta > 0) "+$delta" else delta})",
                    "affectedId" to finalSavedId.toString(),
                    "medicationId" to finalSavedId,
                    "medicationName" to name,
                    "previousQty" to oldQty,
                    "newQty" to currentStock,
                    "adjustment" to delta,
                    "reason" to finalReason,
                    "verified" to isManager,
                    "verifiedBy" to if (isManager) "$userName ($userRole)" else "",
                    "verifiedAt" to if (isManager) now else 0L
                )

                try {
                    repository.addRemoteDocument("branch_audit_logs", auditMap)
                    repository.insertAdminAuditLog(
                        com.example.data.AdminAuditLog(
                            adminName = "$userName ($userRole)",
                            actionPerformed = "STOCK_ADJUSTMENT",
                            timestamp = now,
                            affectedNodeId = finalSavedId.toString(),
                            affectedNodeModel = "Branch: ${_currentPharmacistBranchName.value ?: "Careflux"}",
                            reason = "Stock adjusted from $oldQty to $currentStock (change: ${if (delta > 0) "+$delta" else delta}). Reason: $finalReason"
                        )
                    )
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    fun deleteInventory(item: InventoryItem, reason: String = "Discontinued / Removed") {
        viewModelScope.launch {
            if (item.branchId.isBlank() || item.originatingUserUid.isBlank()) {
                android.util.Log.e("PharmacyViewModel", "Cannot delete inventory item ${item.id}: missing lineage. Failing closed.")
                return@launch
            }
            val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                branchId = item.branchId,
                entityType = "INVENTORY",
                entityId = item.id.toString(),
                operationType = "DELETE",
                payloadJson = "{}",
                originatingUserUid = item.originatingUserUid
            )
            repository.deleteInventoryItemAndOutbox(item, outboxRecord)

            val isManager = _currentPharmacistRole.value == "Branch Manager" || isCurrentUserAdmin()
            val userName = _currentPharmacistName.value ?: "Staff Pharmacist"
            val userRole = _currentPharmacistRole.value ?: "Pharmacist"
            val userUid = authRepository.getCurrentUser()?.uid ?: item.originatingUserUid
            val branchId = item.branchId
            
            val auditMap = hashMapOf(
                "branchId" to branchId,
                "uid" to userUid,
                "displayName" to userName,
                "role" to userRole,
                "action" to "STOCK_ADJUSTMENT",
                "timestamp" to System.currentTimeMillis(),
                "details" to "Permanently DELETED medication '${item.name}' (${item.dosage}) from stock. (Previous stock was ${item.stockQuantity} units)",
                "affectedId" to item.id.toString(),
                "medicationId" to item.id,
                "medicationName" to item.name,
                "previousQty" to item.stockQuantity,
                "newQty" to 0,
                "adjustment" to -item.stockQuantity,
                "reason" to "DELETION: $reason",
                "verified" to isManager,
                "verifiedBy" to if (isManager) "$userName ($userRole)" else "",
                "verifiedAt" to if (isManager) System.currentTimeMillis() else 0L
            )
            
            try {
                repository.addRemoteDocument("branch_audit_logs", auditMap)
                
                repository.insertAdminAuditLog(
                    com.example.data.AdminAuditLog(
                        adminName = "$userName ($userRole)",
                        actionPerformed = "STOCK_DELETION",
                        timestamp = System.currentTimeMillis(),
                        affectedNodeId = item.id.toString(),
                        affectedNodeModel = "Branch: ${_currentPharmacistBranchName.value ?: "Careflux"}",
                        reason = "Permanently deleted medication '${item.name}' with ${item.stockQuantity} remaining stock. Justification: $reason"
                    )
                )
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun clearFailedSmsLog() {
        _lastFailedSmsLog.value = null
    }

    fun recalculateItemStockFromBatches(itemId: Int) = viewModelScope.launch {
        recalculateItemStockFromBatchesSuspend(itemId)
    }

    suspend fun recalculateItemStockFromBatchesSuspend(itemId: Int) {
        try {
            val item = repository.getInventoryItemById(itemId) ?: return
            if (item.branchId.isBlank() || item.originatingUserUid.isBlank()) {
                android.util.Log.e("PharmacyViewModel", "Cannot recalculate item $itemId: missing tenant lineage. Failing closed.")
                return
            }
            val activeBatches = repository.getActiveBatchesForItemAndBranchDirect(itemId, item.branchId)
            val now = System.currentTimeMillis()
            if (activeBatches.isEmpty() && item.stockQuantity > 0) {
                android.util.Log.e("PharmacyViewModel", "Integrity violation: Item $itemId claims stockQuantity=${item.stockQuantity} but has 0 active batches in branch ${item.branchId}.")
            }

            val totalStock = activeBatches.sumOf { it.stockQuantity }
            val validBatches = activeBatches.filter { it.expiryDate > now }
            val closestExpiry = validBatches.minOfOrNull { it.expiryDate }
                ?: activeBatches.minOfOrNull { it.expiryDate }
                ?: item.expiryDate

            val updatedItem = item.copy(
                stockQuantity = totalStock,
                expiryDate = closestExpiry,
                lastUpdated = System.currentTimeMillis()
            )
            saveAndSyncInventoryItemDirectly(updatedItem)

            val map = mapOf(
                "id" to updatedItem.id,
                "name" to updatedItem.name,
                "dosage" to updatedItem.dosage,
                "stockQuantity" to updatedItem.stockQuantity,
                "minRequiredStock" to updatedItem.minRequiredStock,
                "category" to updatedItem.category,
                "price" to updatedItem.price,
                "expiryDate" to updatedItem.expiryDate,
                "lastUpdated" to updatedItem.lastUpdated,
                "branchId" to updatedItem.branchId,
                "originatingUserUid" to updatedItem.originatingUserUid
            )
            syncEntityToFirestore("branch_inventory", updatedItem.id.toString(), map)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    suspend fun analyzeBatchStockDiscrepancies(): List<BatchReconciliationReport> {
        val items = repository.allInventoryItems.first()
        val allBatches = repository.allInventoryBatches.first()
        val batchesByItem = allBatches.groupBy { it.inventoryItemId }

        return items.map { item ->
            val batches = (batchesByItem[item.id] ?: emptyList()).filter { 
                item.branchId.isNotBlank() && it.branchId == item.branchId 
            }
            val activeBatches = batches.filter { it.status == com.example.data.BatchStatus.ACTIVE }
            val totalBatchStock = activeBatches.sumOf { it.stockQuantity }
            val hasInvalidBatch = batches.any { it.stockQuantity < 0 || it.inventoryItemId != item.id || it.branchId != item.branchId }

            val status = when {
                hasInvalidBatch -> BatchStockDiscrepancyStatus.INVALID_BATCH
                batches.isEmpty() -> if (item.stockQuantity == 0) BatchStockDiscrepancyStatus.MATCH else BatchStockDiscrepancyStatus.NO_BATCHES
                item.stockQuantity == totalBatchStock -> BatchStockDiscrepancyStatus.MATCH
                item.stockQuantity > totalBatchStock -> BatchStockDiscrepancyStatus.ITEM_GT_BATCHES
                else -> BatchStockDiscrepancyStatus.BATCHES_GT_ITEM
            }

            BatchReconciliationReport(
                itemId = item.id,
                itemName = "${item.name} ${item.dosage}".trim(),
                branchId = item.branchId,
                itemStock = item.stockQuantity,
                totalBatchStock = totalBatchStock,
                activeBatchesCount = activeBatches.size,
                status = status,
                discrepancy = item.stockQuantity - totalBatchStock
            )
        }
    }

    suspend fun migrateLegacyInventoryBatches(): Pair<Int, Int> {
        val items = repository.allInventoryItems.first()
        var createdCount = 0
        var verifiedCount = 0

        for (item in items) {
            val existingBatches = repository.getBatchesForItemAndBranchDirect(item.id, item.branchId)
            if (existingBatches.isEmpty() && item.stockQuantity > 0) {
                val legacyBatchNumber = if (item.batchNumber.isNotBlank() && item.batchNumber != "N/A" && item.batchNumber != "None") {
                    item.batchNumber
                } else {
                    "MIGRATED-LEGACY-${item.id}"
                }
                val now = System.currentTimeMillis()
                val migrationBatch = com.example.data.InventoryBatch(
                    inventoryItemId = item.id,
                    batchNumber = legacyBatchNumber,
                    stockQuantity = item.stockQuantity,
                    expiryDate = if (item.expiryDate > 0) item.expiryDate else 0L,
                    price = item.price,
                    costPrice = 0.0,
                    receivedAt = if (item.lastUpdated > 0) item.lastUpdated else now,
                    branchId = item.branchId,
                    version = 1L,
                    updatedAt = now,
                    originatingUserUid = item.originatingUserUid,
                    globalId = java.util.UUID.randomUUID().toString(),
                    status = com.example.data.BatchStatus.ACTIVE
                )
                val outbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = item.branchId,
                    entityType = "INVENTORY_BATCH",
                    entityId = migrationBatch.globalId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(mapOf(
                        "inventoryItemId" to migrationBatch.inventoryItemId,
                        "batchNumber" to migrationBatch.batchNumber,
                        "stockQuantity" to migrationBatch.stockQuantity,
                        "expiryDate" to migrationBatch.expiryDate,
                        "price" to migrationBatch.price,
                        "costPrice" to migrationBatch.costPrice,
                        "receivedAt" to migrationBatch.receivedAt,
                        "branchId" to migrationBatch.branchId,
                        "version" to migrationBatch.version,
                        "updatedAt" to migrationBatch.updatedAt,
                        "originatingUserUid" to migrationBatch.originatingUserUid,
                        "globalId" to migrationBatch.globalId,
                        "status" to migrationBatch.status
                    )).toString(),
                    originatingUserUid = item.originatingUserUid
                )
                repository.insertInventoryBatchAndOutbox(migrationBatch, outbox)
                createdCount++
            } else {
                verifiedCount++
            }
        }
        return Pair(createdCount, verifiedCount)
    }

    fun deduplicateLocalInventory() {
        viewModelScope.launch {
            try {
                val allItems = repository.allInventoryItems.first()
                val groups = allItems.groupBy { 
                    "${it.name.trim().lowercase()}_${it.dosage.trim().lowercase()}_${it.unitForm.trim().lowercase()}_${it.batchNumber.trim().lowercase()}" 
                }
                for ((_, group) in groups) {
                    if (group.size > 1) {
                        val sorted = group.sortedByDescending { it.lastUpdated }
                        val keep = sorted.first()
                        val toDelete = sorted.drop(1)
                        for (item in toDelete) {
                            repository.deleteInventoryItem(item)
                            deleteEntityFromFirestore("branch_inventory", item.id.toString())
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun updateStockLevel(
        item: InventoryItem,
        newQuantity: Int,
        reason: String = "Quick stock increment (+10)",
        targetBatchId: Int? = null,
        targetBatchGlobalId: String? = null,
        onComplete: ((Boolean, String) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val oldQty = item.stockQuantity
            val delta = newQuantity - oldQty
            val now = System.currentTimeMillis()
            if (delta != 0) {
                if (item.branchId.isBlank() || item.originatingUserUid.isBlank()) {
                    android.util.Log.e("PharmacyViewModel", "updateStockLevel failed closed: missing lineage on item ${item.id}")
                    withContext(Dispatchers.Main) {
                        onComplete?.invoke(false, "Stock update failed closed: missing branch or user lineage")
                    }
                    return@launch
                }
                val itemBranchId = item.branchId
                val itemUserUid = item.originatingUserUid
                val currentBranchName = _currentPharmacistBranchName.value ?: "Careflux"
                val batches = repository.getBatchesForItemAndBranchDirect(item.id, itemBranchId)
                val activeBatches = batches.filter { it.status == com.example.data.BatchStatus.ACTIVE }

                if (targetBatchId != null && targetBatchId > 0 && !targetBatchGlobalId.isNullOrBlank()) {
                    val byId = activeBatches.find { it.id == targetBatchId }
                    val byGlobal = activeBatches.find { it.globalId == targetBatchGlobalId }
                    if (byId == null || byGlobal == null || byId.id != byGlobal.id) {
                        android.util.Log.e("PharmacyViewModel", "updateStockLevel failed closed: conflicting batch ID ($targetBatchId) and global ID ($targetBatchGlobalId)")
                        android.widget.Toast.makeText(getApplication(), "Conflicting batch identification", android.widget.Toast.LENGTH_LONG).show()
                        withContext(Dispatchers.Main) {
                            onComplete?.invoke(false, "Conflicting batch identification")
                        }
                        return@launch
                    }
                }

                val targetBatch: com.example.data.InventoryBatch? = when {
                    targetBatchId != null && targetBatchId > 0 -> activeBatches.find { it.id == targetBatchId }
                    !targetBatchGlobalId.isNullOrBlank() -> activeBatches.find { it.globalId == targetBatchGlobalId }
                    else -> null
                }

                if (targetBatch == null) {
                    android.util.Log.e("PharmacyViewModel", "updateStockLevel failed closed: deterministic batch resolution required for item ${item.id}")
                    android.widget.Toast.makeText(getApplication(), "Stock adjustment requires selecting a specific matching batch.", android.widget.Toast.LENGTH_LONG).show()
                    withContext(Dispatchers.Main) {
                        onComplete?.invoke(false, "Stock adjustment requires selecting a specific matching batch.")
                    }
                    return@launch
                }

                val newQty = targetBatch.stockQuantity + delta
                if (newQty < 0) {
                    android.widget.Toast.makeText(getApplication(), "Adjustment failed: Batch stock cannot be negative ($newQty)", android.widget.Toast.LENGTH_LONG).show()
                    withContext(Dispatchers.Main) {
                        onComplete?.invoke(false, "Adjustment failed: Batch stock cannot be negative ($newQty)")
                    }
                    return@launch
                }
                val mutatedBatch = targetBatch.copy(stockQuantity = newQty)

                val otherBatches = activeBatches.filter { it.id != mutatedBatch.id }
                val newRollUp = mutatedBatch.stockQuantity + otherBatches.sumOf { it.stockQuantity }
                val updatedItem = item.copy(stockQuantity = newRollUp, lastReconciledAt = now, lastUpdated = now)

                val ledgerEntry = com.example.data.InventoryLedgerEntry(
                    inventoryItemId = item.id,
                    itemName = item.name,
                    batchNumber = mutatedBatch.batchNumber,
                    transactionType = "STOCK_ADJUSTMENT",
                    debitAccount = if (delta > 0) "BRANCH:$currentBranchName" else "ADJUSTMENT:$reason",
                    creditAccount = if (delta > 0) "SUPPLIER:QuickIncrement" else "BRANCH:$currentBranchName",
                    quantity = kotlin.math.abs(delta),
                    unitPrice = item.price,
                    totalValue = kotlin.math.abs(delta) * item.price,
                    referenceId = "ADJ_${item.id}_$now",
                    actorName = _currentPharmacistName.value ?: "Pharmacist",
                    notes = reason,
                    timestamp = now
                )

                val map = mapOf(
                    "id" to updatedItem.id,
                    "name" to updatedItem.name,
                    "dosage" to updatedItem.dosage,
                    "stockQuantity" to updatedItem.stockQuantity,
                    "minRequiredStock" to updatedItem.minRequiredStock,
                    "category" to updatedItem.category,
                    "price" to updatedItem.price,
                    "expiryDate" to updatedItem.expiryDate,
                    "batchNumber" to updatedItem.batchNumber,
                    "supplier" to updatedItem.supplier,
                    "unitForm" to updatedItem.unitForm,
                    "lastSoldDate" to updatedItem.lastSoldDate,
                    "totalSoldQuantity" to updatedItem.totalSoldQuantity,
                    "brand" to updatedItem.brand,
                    "salesStrategy" to updatedItem.salesStrategy,
                    "lastUpdated" to updatedItem.lastUpdated,
                    "lastReconciledAt" to updatedItem.lastReconciledAt,
                    "branchId" to itemBranchId,
                    "originatingUserUid" to itemUserUid,
                    "imageUri" to (updatedItem.imageUri ?: "")
                )
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = itemBranchId,
                    entityType = "INVENTORY",
                    entityId = updatedItem.id.toString(),
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(map).toString(),
                    originatingUserUid = itemUserUid
                )

                try {
                    repository.executeInventoryBatchMutationTransaction(updatedItem, listOf(mutatedBatch), ledgerEntry, outboxRecord)
                } catch (e: Exception) {
                    android.util.Log.e("PharmacyViewModel", "updateStockLevel transaction failed: ${e.message}", e)
                    withContext(Dispatchers.Main) {
                        onComplete?.invoke(false, "Stock update failed: ${e.localizedMessage}")
                    }
                    return@launch
                }
                syncEntityToFirestore("branch_inventory", updatedItem.id.toString(), map)
                
                val isManager = _currentPharmacistRole.value == "Branch Manager" || isCurrentUserAdmin()
                val userName = _currentPharmacistName.value ?: "Staff Pharmacist"
                val userRole = _currentPharmacistRole.value ?: "Pharmacist"
                val userUid = authRepository.getCurrentUser()?.uid ?: itemUserUid
                val branchId = itemBranchId
                
                val auditMap = hashMapOf(
                    "branchId" to branchId,
                    "uid" to userUid,
                    "displayName" to userName,
                    "role" to userRole,
                    "action" to "STOCK_ADJUSTMENT",
                    "timestamp" to now,
                    "details" to "Adjusted stock of ${item.name} (${item.dosage}) from $oldQty to $newQuantity (change: ${if (delta > 0) "+$delta" else delta})",
                    "affectedId" to item.id.toString(),
                    "medicationId" to item.id,
                    "medicationName" to item.name,
                    "previousQty" to oldQty,
                    "newQty" to newQuantity,
                    "adjustment" to delta,
                    "reason" to reason,
                    "verified" to isManager,
                    "verifiedBy" to if (isManager) "$userName ($userRole)" else "",
                    "verifiedAt" to if (isManager) now else 0L
                )
                
                try {
                    viewModelScope.launch(Dispatchers.IO) {
                        try {
                            repository.addRemoteDocument("branch_audit_logs", auditMap)
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                    }
                    repository.insertAdminAuditLog(
                        com.example.data.AdminAuditLog(
                            adminName = "$userName ($userRole)",
                            actionPerformed = "STOCK_ADJUSTMENT",
                            timestamp = now,
                            affectedNodeId = item.id.toString(),
                            affectedNodeModel = "Branch: ${_currentPharmacistBranchName.value ?: "Careflux"}",
                            reason = "Stock adjusted from $oldQty to $newQuantity (change: ${if (delta > 0) "+$delta" else delta}). Reason: $reason"
                        )
                    )
                } catch (e: Exception) {
                    e.printStackTrace()
                }
                withContext(Dispatchers.Main) {
                    onComplete?.invoke(true, "Stock updated successfully")
                }
            } else {
                withContext(Dispatchers.Main) {
                    onComplete?.invoke(true, "No change in quantity")
                }
            }
        }
    }

    fun receiveStockBatch(
        item: InventoryItem,
        quantity: Int,
        batchNumber: String,
        expiryDate: Long = 0L,
        supplier: String = "",
        costPrice: Double = 0.0,
        price: Double = item.price,
        notes: String = "Stock Intake",
        onComplete: ((Boolean, String) -> Unit)? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (quantity <= 0) {
                    withContext(Dispatchers.Main) {
                        onComplete?.invoke(false, "Received quantity must be greater than zero.")
                    }
                    return@launch
                }
                val activeBranch = getActiveBranchId()
                val itemBranchId = item.branchId.ifBlank { activeBranch }
                val currentUserUid = getCurrentUserUid()
                val effectiveUserUid = item.originatingUserUid.ifBlank { currentUserUid }

                if (itemBranchId.isBlank() || effectiveUserUid.isBlank()) {
                    withContext(Dispatchers.Main) {
                        onComplete?.invoke(false, "Stock intake failed closed: missing authoritative branch or user lineage.")
                    }
                    return@launch
                }
                val currentBranchName = _currentPharmacistBranchName.value?.takeIf { it.isNotBlank() } ?: itemBranchId
                val userName = _currentPharmacistName.value?.takeIf { it.isNotBlank() }
                    ?: authRepository.getCurrentUser()?.displayName?.takeIf { it.isNotBlank() }
                    ?: effectiveUserUid
                val now = System.currentTimeMillis()

                val existingBatches = repository.getBatchesForItemAndBranchDirect(item.id, itemBranchId)
                val activeBatches = existingBatches.filter { it.status == com.example.data.BatchStatus.ACTIVE }
                val cleanBatchNum = batchNumber.trim().ifBlank { "LOT-${now % 100000}" }
                val existingBatch = activeBatches.find { 
                    it.batchNumber.equals(cleanBatchNum, ignoreCase = true) 
                }

                val batchToPersist: com.example.data.InventoryBatch
                if (existingBatch != null) {
                    batchToPersist = existingBatch.copy(
                        stockQuantity = existingBatch.stockQuantity + quantity,
                        expiryDate = if (expiryDate > 0) expiryDate else existingBatch.expiryDate,
                        supplier = supplier.ifBlank { existingBatch.supplier },
                        costPrice = if (costPrice > 0) costPrice else existingBatch.costPrice,
                        price = if (price > 0) price else existingBatch.price,
                        updatedAt = now,
                        branchId = itemBranchId,
                        originatingUserUid = effectiveUserUid
                    )
                } else {
                    val initialBatchQty = if (activeBatches.isEmpty() && item.stockQuantity > 0) {
                        item.stockQuantity + quantity
                    } else {
                        quantity
                    }
                    batchToPersist = com.example.data.InventoryBatch(
                        id = 0,
                        inventoryItemId = item.id,
                        batchNumber = cleanBatchNum,
                        stockQuantity = initialBatchQty,
                        expiryDate = expiryDate,
                        supplier = supplier.ifBlank { item.supplier },
                        costPrice = costPrice,
                        price = price,
                        status = com.example.data.BatchStatus.ACTIVE,
                        receivedAt = now,
                        branchId = itemBranchId,
                        originatingUserUid = effectiveUserUid,
                        globalId = java.util.UUID.randomUUID().toString()
                    )
                }

                val otherBatches = activeBatches.filter { it.id != batchToPersist.id }
                val newTotalStock = batchToPersist.stockQuantity + otherBatches.sumOf { it.stockQuantity }

                val updatedItem = item.copy(
                    stockQuantity = newTotalStock,
                    batchNumber = cleanBatchNum,
                    expiryDate = if (expiryDate > 0) expiryDate else item.expiryDate,
                    supplier = supplier.ifBlank { item.supplier },
                    price = if (price > 0) price else item.price,
                    branchId = itemBranchId,
                    originatingUserUid = effectiveUserUid,
                    lastUpdated = now
                )

                val ledgerEntry = com.example.data.InventoryLedgerEntry(
                    inventoryItemId = item.id,
                    itemName = item.name,
                    batchNumber = cleanBatchNum,
                    transactionType = "STOCK_INTAKE",
                    debitAccount = "BRANCH:$currentBranchName",
                    creditAccount = if (supplier.isNotBlank()) "SUPPLIER:$supplier" else (if (item.supplier.isNotBlank()) "SUPPLIER:${item.supplier}" else "SUPPLIER:Acquisitions"),
                    quantity = quantity,
                    unitPrice = price,
                    totalValue = quantity * price,
                    referenceId = "INTAKE_${item.id}_${now}",
                    actorName = userName,
                    notes = notes,
                    timestamp = now,
                    branchId = itemBranchId
                )

                val map = mapOf(
                    "id" to updatedItem.id,
                    "name" to updatedItem.name,
                    "dosage" to updatedItem.dosage,
                    "stockQuantity" to updatedItem.stockQuantity,
                    "minRequiredStock" to updatedItem.minRequiredStock,
                    "category" to updatedItem.category,
                    "price" to updatedItem.price,
                    "expiryDate" to updatedItem.expiryDate,
                    "batchNumber" to updatedItem.batchNumber,
                    "supplier" to updatedItem.supplier,
                    "unitForm" to updatedItem.unitForm,
                    "lastSoldDate" to updatedItem.lastSoldDate,
                    "totalSoldQuantity" to updatedItem.totalSoldQuantity,
                    "brand" to updatedItem.brand,
                    "salesStrategy" to updatedItem.salesStrategy,
                    "lastUpdated" to updatedItem.lastUpdated,
                    "branchId" to itemBranchId,
                    "originatingUserUid" to effectiveUserUid,
                    "imageUri" to (updatedItem.imageUri ?: "")
                )

                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = itemBranchId,
                    entityType = "INVENTORY",
                    entityId = updatedItem.id.toString(),
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(map).toString(),
                    originatingUserUid = effectiveUserUid
                )

                repository.executeInventoryBatchMutationTransaction(updatedItem, listOf(batchToPersist), ledgerEntry, outboxRecord)
                syncEntityToFirestore("branch_inventory", updatedItem.id.toString(), map)

                logAuditTrail("STOCK_INTAKE", "Received $quantity units for ${item.name} (${item.dosage}) Batch: $cleanBatchNum. Total stock: $newTotalStock")
                withContext(Dispatchers.Main) {
                    onComplete?.invoke(true, "Successfully received $quantity units for ${item.name} (Batch $cleanBatchNum)")
                }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    onComplete?.invoke(false, "Stock intake failed: ${e.localizedMessage}")
                }
            }
        }
    }

    fun reconcileItemStock(
        item: InventoryItem,
        verifiedQuantity: Int,
        reason: String = "14-Day Rolling Cycle Count Verification",
        targetBatchId: Int? = null,
        targetBatchGlobalId: String? = null
    ) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val oldQty = item.stockQuantity
            val delta = verifiedQuantity - oldQty
            if (item.branchId.isBlank() || item.originatingUserUid.isBlank()) {
                android.util.Log.e("PharmacyViewModel", "reconcileItemStock failed closed: missing lineage on item ${item.id}")
                return@launch
            }
            val itemBranchId = item.branchId
            val itemUserUid = item.originatingUserUid
            val currentBranchName = _currentPharmacistBranchName.value ?: "Careflux"
            val userName = _currentPharmacistName.value ?: "Staff Pharmacist"
            val userRole = _currentPharmacistRole.value ?: "Pharmacist"
            val userUid = authRepository.getCurrentUser()?.uid ?: itemUserUid
            val branchId = item.branchId

            val batches = repository.getBatchesForItemAndBranchDirect(item.id, branchId)
            val activeBatches = batches.filter { it.status == com.example.data.BatchStatus.ACTIVE }

            if (delta == 0) {
                val totalBatchStock = activeBatches.sumOf { it.stockQuantity }
                if (totalBatchStock == verifiedQuantity) {
                    val updated = item.copy(lastReconciledAt = now, lastUpdated = now)
                    saveAndSyncInventoryItemDirectly(updated)
                    
                    val auditMap = hashMapOf(
                        "branchId" to branchId,
                        "uid" to userUid,
                        "displayName" to userName,
                        "role" to userRole,
                        "action" to "CYCLE_COUNT_RECONCILIATION",
                        "timestamp" to now,
                        "details" to "Reconciled stock for ${item.name} (${item.dosage}) verified matching at $verifiedQuantity. Reason: $reason",
                        "affectedId" to item.id.toString(),
                        "medicationId" to item.id,
                        "previousQty" to oldQty,
                        "newQty" to verifiedQuantity,
                        "verifiedBy" to "$userName ($userRole)"
                    )
                    try {
                        repository.addRemoteDocument("branch_audit_logs", auditMap)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                    logAuditTrail(
                        action = "CYCLE_COUNT",
                        details = "Physical count reconciled for ${item.name} (${item.dosage}): verified at $verifiedQuantity. Reason: $reason",
                        affectedId = item.id.toString()
                    )
                    return@launch
                }
            }

            if (targetBatchId != null && targetBatchId > 0 && !targetBatchGlobalId.isNullOrBlank()) {
                val byId = activeBatches.find { it.id == targetBatchId }
                val byGlobal = activeBatches.find { it.globalId == targetBatchGlobalId }
                if (byId == null || byGlobal == null || byId.id != byGlobal.id) {
                    android.util.Log.e("PharmacyViewModel", "reconcileItemStock failed closed: conflicting batch ID ($targetBatchId) and global ID ($targetBatchGlobalId)")
                    android.widget.Toast.makeText(getApplication(), "Conflicting batch identification", android.widget.Toast.LENGTH_LONG).show()
                    return@launch
                }
            }

            val targetBatch: com.example.data.InventoryBatch? = when {
                targetBatchId != null && targetBatchId > 0 -> activeBatches.find { it.id == targetBatchId }
                !targetBatchGlobalId.isNullOrBlank() -> activeBatches.find { it.globalId == targetBatchGlobalId }
                else -> null
            }

            if (targetBatch == null) {
                android.util.Log.e("PharmacyViewModel", "reconcileItemStock failed closed: explicit batch identity required for item ${item.id}")
                android.widget.Toast.makeText(getApplication(), "Reconciliation requires selecting a specific matching batch lot.", android.widget.Toast.LENGTH_LONG).show()
                return@launch
            }

            val newBatchQty = targetBatch.stockQuantity + delta
            if (newBatchQty < 0) {
                android.widget.Toast.makeText(getApplication(), "Reconciliation failed: Batch stock cannot be negative ($newBatchQty)", android.widget.Toast.LENGTH_LONG).show()
                return@launch
            }
            val mutatedBatch = targetBatch.copy(stockQuantity = newBatchQty)
            val otherBatches = activeBatches.filter { it.id != mutatedBatch.id }
            val newTotalStock = otherBatches.sumOf { it.stockQuantity } + mutatedBatch.stockQuantity

            val updated = item.copy(
                stockQuantity = newTotalStock,
                lastReconciledAt = now,
                lastUpdated = now
            )
            val ledgerEntry = com.example.data.InventoryLedgerEntry(
                inventoryItemId = item.id,
                itemName = item.name,
                batchNumber = mutatedBatch.batchNumber,
                transactionType = if (delta >= 0) "RECONCILIATION_GAIN" else "RECONCILIATION_LOSS",
                debitAccount = if (delta >= 0) "BRANCH:$currentBranchName" else "EXPENSE:Reconciliation_Discrepancy",
                creditAccount = if (delta >= 0) "SYSTEM:Reconciliation_Surplus" else "BRANCH:$currentBranchName",
                quantity = kotlin.math.abs(delta),
                unitPrice = item.price,
                totalValue = kotlin.math.abs(delta) * item.price,
                referenceId = "RECON_${item.id}_$now",
                actorName = userName,
                notes = reason,
                timestamp = now
            )
            val map = mapOf(
                "id" to updated.id,
                "name" to updated.name,
                "dosage" to updated.dosage,
                "stockQuantity" to updated.stockQuantity,
                "minRequiredStock" to updated.minRequiredStock,
                "category" to updated.category,
                "price" to updated.price,
                "expiryDate" to updated.expiryDate,
                "batchNumber" to updated.batchNumber,
                "supplier" to updated.supplier,
                "unitForm" to updated.unitForm,
                "lastSoldDate" to updated.lastSoldDate,
                "totalSoldQuantity" to updated.totalSoldQuantity,
                "brand" to updated.brand,
                "salesStrategy" to updated.salesStrategy,
                "lastUpdated" to updated.lastUpdated,
                "lastReconciledAt" to updated.lastReconciledAt,
                "branchId" to itemBranchId,
                "originatingUserUid" to itemUserUid,
                "imageUri" to (updated.imageUri ?: "")
            )
            val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                branchId = itemBranchId,
                entityType = "INVENTORY",
                entityId = updated.id.toString(),
                operationType = "UPSERT",
                payloadJson = org.json.JSONObject(map).toString(),
                originatingUserUid = itemUserUid
            )
            repository.executeInventoryBatchMutationTransaction(updated, listOf(mutatedBatch), ledgerEntry, outboxRecord)
            syncEntityToFirestore("branch_inventory", updated.id.toString(), map)

            val auditMap = hashMapOf(
                "branchId" to branchId,
                "uid" to userUid,
                "displayName" to userName,
                "role" to userRole,
                "action" to "CYCLE_COUNT_RECONCILIATION",
                "timestamp" to now,
                "details" to "Reconciled stock for ${item.name} (${item.dosage}) from $oldQty to $verifiedQuantity. Discrepancy: ${if (delta > 0) "+$delta" else delta}. Reason: $reason",
                "affectedId" to item.id.toString(),
                "medicationId" to item.id,
                "previousQty" to oldQty,
                "newQty" to verifiedQuantity,
                "verifiedBy" to "$userName ($userRole)"
            )

            try {
                repository.addRemoteDocument("branch_audit_logs", auditMap)
            } catch (e: Exception) {
                e.printStackTrace()
            }

            logAuditTrail(
                action = "CYCLE_COUNT",
                details = "Physical count reconciled for ${item.name} (${item.dosage}): $oldQty -> $verifiedQuantity. Reason: $reason",
                affectedId = item.id.toString()
            )
        }
    }

    fun verifyStockAdjustment(logId: String) {
        val userName = _currentPharmacistName.value ?: "Staff Pharmacist"
        val userRole = _currentPharmacistRole.value ?: "Pharmacist"
        viewModelScope.launch {
            try {
                repository.upsertRemoteDocument(
                    "branch_audit_logs",
                    logId,
                    mapOf(
                        "verified" to true,
                        "verifiedBy" to "$userName ($userRole)",
                        "verifiedAt" to System.currentTimeMillis()
                    )
                )
                logAuditTrail("VERIFY_STOCK_ADJUSTMENT", "Approved/Verified stock adjustment with log ID: $logId")
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun updateInventorySalesStrategy(item: InventoryItem, strategy: String) {
        viewModelScope.launch {
            saveAndSyncInventoryItemDirectly(item.copy(salesStrategy = strategy, lastUpdated = System.currentTimeMillis()))
        }
    }

    fun logPrescriptionVolume(date: String, volume: Int, notes: String, imageUri: String? = null) {
        viewModelScope.launch {
            repository.insertPrescriptionVolume(DailyPrescriptionVolume(date, volume, notes, imageUri))
        }
    }

    fun deletePrescriptionVolume(log: DailyPrescriptionVolume) {
        viewModelScope.launch {
            repository.deletePrescriptionVolume(log)
        }
    }

    fun addCustomerAlert(name: String, phone: String, medication: String, type: String, scheduledTime: String) {
        viewModelScope.launch {
            val alert = CustomerAlert(
                customerName = name.trim(),
                phoneNumber = phone.trim(),
                medicationName = medication.trim(),
                alertType = type,
                status = "Pending",
                scheduledTime = scheduledTime
            )
            repository.insertCustomerAlert(alert)
        }
    }

    fun markAlertAsSent(alert: CustomerAlert) {
        viewModelScope.launch {
            repository.updateCustomerAlert(alert.copy(status = "Sent"))
        }
    }

    fun deleteCustomerAlert(alert: CustomerAlert) {
        viewModelScope.launch {
            repository.deleteCustomerAlert(alert)
        }
    }

    fun generatePatientFirstAutomaticAlerts() {
        viewModelScope.launch {
            val allCustomers = customers.value
            val allMeds = customerMedications.value
            val lowStock = lowStockItems.value
            val currentAlerts = customerAlerts.value

            if (allCustomers.isEmpty()) return@launch

            // 1. STOCK SHORTAGE -> AFFECTED CUSTOMERS
            lowStock.forEach { stockItem ->
                val affectedMeds = allMeds.filter { it.inventoryItemId == stockItem.id }

                affectedMeds.forEach { med ->
                    val customer = allCustomers.find { it.id == med.customerId }
                    if (customer != null) {
                        val alreadyHasAlert = currentAlerts.any {
                            it.customerName.equals(customer.name, ignoreCase = true) &&
                            it.status == "Pending" &&
                            it.alertType == "Stock Shortage Warning" &&
                            it.medicationName.contains(stockItem.name, ignoreCase = true)
                        }

                        if (!alreadyHasAlert) {
                            val alert = CustomerAlert(
                                customerName = customer.name,
                                phoneNumber = customer.phoneNumber,
                                medicationName = "Stock Low: ${stockItem.name} (${med.customDosage})",
                                alertType = "Stock Shortage Warning",
                                status = "Pending",
                                scheduledTime = "Immediate Outreach",
                                timestamp = System.currentTimeMillis()
                            )
                            repository.insertCustomerAlert(alert)
                        }
                    }
                }
            }

            // 2. SILENT RADAR SCAN (Inactivity Scan)
            val thresholdTime = System.currentTimeMillis() - (30L * 24 * 60 * 60 * 1000) // 30 days
            allCustomers.forEach { customer ->
                val customerMedsList = allMeds.filter { it.customerId == customer.id }
                
                val lastActivityTime = if (customerMedsList.isEmpty()) {
                    0L
                } else {
                    customerMedsList.maxOfOrNull { it.nextRefillDate - (it.cycleDays * 24L * 60 * 60 * 1000) } ?: 0L
                }

                val isSilent = customerMedsList.isEmpty() || lastActivityTime < thresholdTime

                if (isSilent) {
                    val alreadyHasRadarAlert = currentAlerts.any {
                        it.customerName.equals(customer.name, ignoreCase = true) &&
                        it.status == "Pending" &&
                        it.alertType == "Silent Radar"
                    }

                    if (!alreadyHasRadarAlert) {
                        val alert = CustomerAlert(
                            customerName = customer.name,
                            phoneNumber = customer.phoneNumber,
                            medicationName = "Inactivity Radar: No recent contact/refills.",
                            alertType = "Silent Radar",
                            status = "Pending",
                            scheduledTime = "Schedule Check-in",
                            timestamp = System.currentTimeMillis()
                        )
                        repository.insertCustomerAlert(alert)
                    }
                }
            }

            // 3. PRIORITY PRESCRIPTION REFILL SCAN
            val nowMs = System.currentTimeMillis()
            val sevenDaysOutMs = nowMs + (7L * 24 * 60 * 60 * 1000)
            val windowLabel = com.example.util.RefillNotificationSchedule.getWindowBadgeLabel(nowMs)

            allMeds.forEach { med ->
                val customer = allCustomers.find { it.id == med.customerId && it.name.isNotBlank() }
                if (customer == null) {
                    // Delete orphaned medication not assigned to any valid customer
                    repository.deleteCustomerMedication(med)
                } else if (med.cycleDays > 0 && med.nextRefillDate <= sevenDaysOutMs) {
                    val alreadyHasRefillAlert = currentAlerts.any {
                        it.customerName.equals(customer.name, ignoreCase = true) &&
                        it.status == "Pending" &&
                        it.medicationName.contains(med.medicationName, ignoreCase = true) &&
                        (it.alertType == "Refill Reminder" || it.alertType == "Priority Refill Alert")
                    }

                    if (!alreadyHasRefillAlert) {
                        val alertMsg = com.example.util.RefillNotificationSchedule.formatRefillMessage(
                            patientName = customer.name,
                            medicationName = med.medicationName,
                            dosage = med.customDosage,
                            phone = customer.phoneNumber
                        )
                        val alert = CustomerAlert(
                            customerName = customer.name,
                            phoneNumber = customer.phoneNumber,
                            medicationName = alertMsg,
                            alertType = "Priority Refill Alert",
                            status = "Pending",
                            scheduledTime = windowLabel,
                            timestamp = nowMs
                        )
                        repository.insertCustomerAlert(alert)
                    }
                }
            }
        }
    }

    // --- Smart Note-Alert Parsing & Validation Engine ---
    fun validateCustomerNotes(notes: String): Pair<Boolean, String?> {
        val trimmed = notes.trim()
        if (trimmed.isBlank()) {
            return Pair(true, null)
        }

        // Check for action words suggesting uncompleted or pending work
        val keywords = listOf("call", "contact", "follow up", "remind", "alert", "refill", "message", "notify", "reach out", "check on")
        val hasActionKeyword = keywords.any { trimmed.contains(it, ignoreCase = true) }

        if (!hasActionKeyword) {
            return Pair(true, null) // Safe note
        }

        // If there is an action keyword, there MUST be a future date
        val parsedTime = parseFutureDateFromText(trimmed)
        if (parsedTime == null) {
            return Pair(
                false,
                "Your note suggests an active follow-up action (contains keywords like 'call' or 'follow up') but does not specify a valid future date or duration (e.g. '8th of july 2026' or 'in 5 days'). Please specify a valid future date or remove the action keywords."
            )
        }

        if (parsedTime <= System.currentTimeMillis()) {
            return Pair(
                false,
                "The follow-up date specified in your note is in the past or today. Active follow-ups must be set for a future date."
            )
        }

        return Pair(true, null)
    }

    fun parseFutureDateFromText(text: String): Long? {
        val trimmed = text.trim()
        
        // 1. Check for "in X days" pattern
        val daysRegex = Regex("""(?i)(?:call|contact|follow up|remind|alert|refill|message|notify|check on)\s+(?:this\s+)?(?:customer|patient|her|him|them|me)?\s*(?:again)?\s*in\s+(\d+)\s+days?""")
        val daysMatch = daysRegex.find(trimmed)
        if (daysMatch != null) {
            val days = daysMatch.groupValues[1].toInt()
            val calendar = java.util.Calendar.getInstance()
            calendar.add(java.util.Calendar.DAY_OF_YEAR, days)
            // Set to 9 AM
            calendar.set(java.util.Calendar.HOUR_OF_DAY, 9)
            calendar.set(java.util.Calendar.MINUTE, 0)
            calendar.set(java.util.Calendar.SECOND, 0)
            return calendar.timeInMillis
        }

        // 2. Check for date patterns (e.g. "8th of july 2026", "july 8, 2026")
        val monthNames = "january|february|march|april|may|june|july|august|september|october|november|december|jan|feb|mar|apr|jun|jul|aug|sep|oct|nov|dec"
        val dateRegex1 = Regex("""(?i)(?:on\s+)?(\d{1,2})(?:st|nd|rd|th)?\s+(?:of\s+)?($monthNames)\s+(\d{4})""")
        val dateRegex2 = Regex("""(?i)(?:on\s+)?($monthNames)\s+(\d{1,2})(?:st|nd|rd|th)?(?:,\s*|\s+)(\d{4})""")
        val dateRegex3 = Regex("""(\d{4})[-/](\d{1,2})[-/](\d{1,2})""")
        val dateRegex4 = Regex("""(\d{1,2})[-/](\d{1,2})[-/](\d{4})""")

        val match1 = dateRegex1.find(trimmed)
        val match2 = dateRegex2.find(trimmed)
        val match3 = dateRegex3.find(trimmed)
        val match4 = dateRegex4.find(trimmed)

        var parsedDate: java.util.Date? = null
        if (match1 != null) {
            val day = match1.groupValues[1].toInt()
            val monthStr = match1.groupValues[2].lowercase()
            val year = match1.groupValues[3].toInt()
            parsedDate = parseDateParts(day, monthStr, year)
        } else if (match2 != null) {
            val monthStr = match2.groupValues[1].lowercase()
            val day = match2.groupValues[2].toInt()
            val year = match2.groupValues[3].toInt()
            parsedDate = parseDateParts(day, monthStr, year)
        } else if (match3 != null) {
            val year = match3.groupValues[1].toInt()
            val month = match3.groupValues[2].toInt() - 1
            val day = match3.groupValues[3].toInt()
            val cal = java.util.Calendar.getInstance()
            cal.set(year, month, day, 9, 0, 0)
            parsedDate = cal.time
        } else if (match4 != null) {
            val p1 = match4.groupValues[1].toInt()
            val p2 = match4.groupValues[2].toInt()
            val year = match4.groupValues[3].toInt()
            val month = if (p2 <= 12) p2 - 1 else p1 - 1
            val day = if (p2 <= 12) p1 else p2
            val cal = java.util.Calendar.getInstance()
            cal.set(year, month, day, 9, 0, 0)
            parsedDate = cal.time
        }

        return parsedDate?.time
    }

    private fun parseDateParts(day: Int, monthStr: String, year: Int): java.util.Date? {
        val monthMap = mapOf(
            "jan" to 0, "january" to 0,
            "feb" to 1, "february" to 1,
            "mar" to 2, "march" to 2,
            "apr" to 3, "april" to 3,
            "may" to 4,
            "jun" to 5, "june" to 5,
            "jul" to 6, "july" to 6,
            "aug" to 7, "august" to 7,
            "sep" to 8, "september" to 8,
            "oct" to 9, "october" to 9,
            "nov" to 10, "november" to 10,
            "dec" to 11, "december" to 11
        )
        val month = monthMap[monthStr.take(3)] ?: return null
        val cal = java.util.Calendar.getInstance()
        cal.set(year, month, day, 9, 0, 0)
        return cal.time
    }

    fun parseCustomerNotesForAlerts(customer: Customer) {
        val notes = customer.notes.trim()
        if (notes.isBlank()) return

        val parsedTime = parseFutureDateFromText(notes)
        if (parsedTime != null && parsedTime > System.currentTimeMillis()) {
            viewModelScope.launch {
                // Ensure no duplicate active alert for the same customer and same note prefix
                val notePrefix = "Note Alert: ${notes.take(30)}"
                val existing = customerAlerts.value.any {
                    it.customerName.equals(customer.name, ignoreCase = true) &&
                    it.alertType == "Call Follow-up" &&
                    it.status == "Pending" &&
                    it.medicationName.startsWith(notePrefix)
                }
                if (!existing) {
                    val sdf = java.text.SimpleDateFormat("MMM dd, yyyy", java.util.Locale.getDefault())
                    val scheduledTimeStr = sdf.format(java.util.Date(parsedTime))
                    val alert = CustomerAlert(
                        customerName = customer.name,
                        phoneNumber = customer.phoneNumber,
                        medicationName = "Note Alert: ${notes.take(50)}...",
                        alertType = "Call Follow-up",
                        status = "Pending",
                        scheduledTime = scheduledTimeStr,
                        timestamp = parsedTime
                    )
                    repository.insertCustomerAlert(alert)
                    
                    // Log audit action
                    repository.insertAdminAuditLog(
                        AdminAuditLog(
                            adminName = "Automated Completion Handler",
                            actionPerformed = "AUTO_CREATE_NOTE_ALERT",
                            reason = "Automatically scheduled follow-up alert for ${customer.name} on $scheduledTimeStr based on customer notes analysis.",
                            affectedNodeId = customer.id.toString(),
                            affectedNodeModel = "Customer"
                        )
                    )
                }
            }
        }
    }

    // --- Automated Completion Handler ---
    fun completeCustomerAlertAndLog(alert: CustomerAlert, userNotes: String?, onComplete: (Boolean, String?) -> Unit) {
        viewModelScope.launch {
            val customer = customers.value.find { 
                it.name.equals(alert.customerName, ignoreCase = true) || 
                it.phoneNumber == alert.phoneNumber 
            }

            if (userNotes != null && customer != null) {
                val (isValid, errorMsg) = validateCustomerNotes(userNotes)
                if (!isValid) {
                    onComplete(false, errorMsg)
                    return@launch
                }
                // Update customer notes
                val updatedCustomer = com.example.ui.PatientIntelligenceParser.appendTextNote(
                    customer = customer,
                    medications = emptyList(),
                    noteText = userNotes.trim()
                )
                if (updatedCustomer.branchId.isBlank() || updatedCustomer.originatingUserUid.isBlank()) {
                    android.util.Log.e("PharmacyViewModel", "Cannot update customer ${updatedCustomer.id}: missing lineage. Failing closed.")
                    onComplete(false, "Customer lineage missing")
                    return@launch
                }
                val custMap = mapOf(
                    "id" to updatedCustomer.id,
                    "name" to updatedCustomer.name,
                    "phoneNumber" to updatedCustomer.phoneNumber,
                    "email" to updatedCustomer.email,
                    "notes" to updatedCustomer.notes,
                    "loyaltyPoints" to updatedCustomer.loyaltyPoints,
                    "refillStreak" to updatedCustomer.refillStreak,
                    "dateAdded" to updatedCustomer.dateAdded,
                    "age" to updatedCustomer.age,
                    "gender" to updatedCustomer.gender,
                    "state" to updatedCustomer.state,
                    "lga" to updatedCustomer.lga,
                    "city" to updatedCustomer.city,
                    "branchId" to updatedCustomer.branchId,
                    "originatingUserUid" to updatedCustomer.originatingUserUid
                )
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = updatedCustomer.branchId,
                    entityType = "CUSTOMER",
                    entityId = updatedCustomer.id.toString(),
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(custMap).toString(),
                    originatingUserUid = updatedCustomer.originatingUserUid
                )
                repository.updateCustomerAndOutbox(updatedCustomer, outboxRecord)
                syncCustomerToBranch(updatedCustomer)
                
                // Re-scan newly saved notes in case user specified a NEW future follow-up!
                parseCustomerNotesForAlerts(updatedCustomer)
            }

            // Update alert status to completed / sent
            repository.updateCustomerAlert(alert.copy(status = "Sent"))

            // Log administrative compliance event
            repository.insertAdminAuditLog(
                AdminAuditLog(
                    adminName = "Automated Completion Handler",
                    actionPerformed = "RESOLVE_ALERT_NOTIF",
                    reason = "Successfully marked follow-up alert of ${alert.customerName} as completed. Outcome Note: ${userNotes ?: "N/A"}",
                    affectedNodeId = alert.id.toString(),
                    affectedNodeModel = "CustomerAlert"
                )
            )

            // Log corresponding clinical intervention
            if (customer != null) {
                repository.insertClinicalIntervention(
                    ClinicalIntervention(
                        customerId = customer.id,
                        presentation = "Resolved pending alert: '${alert.medicationName}'",
                        testResults = "Follow-up complete via phone/care note update",
                        recommendation = "Marked care follow-up alert as resolved. Patient care notes updated.",
                        currentStatus = "Feeling Better",
                        dateAdded = System.currentTimeMillis(),
                        branchId = getActiveBranchId(),
                        originatingUserUid = getCurrentUserUid()
                    )
                )
            }

            triggerImmediateSync()
            onComplete(true, null)
        }
    }

    // --- Operation Tasks Actions ---
    fun addOperationTask(
        title: String, 
        description: String, 
        urgency: String, 
        category: String,
        assignedToName: String? = null,
        assignedToUid: String? = null,
        inventoryItemId: Int? = null,
        taskType: String? = null,
        dueTimestamp: Long? = null,
        inventoryBatchId: Int? = null,
        inventoryBatchGlobalId: String? = null
    ) {
        viewModelScope.launch {
            val localId = (100000..999999).random()
            val branchId = getActiveBranchId()
            val userUid = getCurrentUserUid()
            if (branchId.isBlank() || userUid.isBlank()) {
                android.util.Log.e("PharmacyViewModel", "Cannot add task: missing branch lineage or user UID. Failing closed.")
                return@launch
            }
            if (inventoryItemId != null && inventoryItemId > 0) {
                val item = repository.getInventoryItemById(inventoryItemId)
                if (item == null || item.branchId.isBlank() || item.branchId != branchId) {
                    android.util.Log.e("PharmacyViewModel", "Cannot add task: item $inventoryItemId does not belong to branch '$branchId' or not found. Failing closed.")
                    return@launch
                }
                if (inventoryBatchId != null && inventoryBatchId > 0) {
                    val batch = repository.getBatchById(inventoryBatchId)
                    if (batch == null || batch.inventoryItemId != inventoryItemId || batch.branchId.isBlank() || batch.branchId != branchId) {
                        android.util.Log.e("PharmacyViewModel", "Cannot add task: batch $inventoryBatchId does not belong to item $inventoryItemId or branch '$branchId'. Failing closed.")
                        return@launch
                    }
                }
                if (!inventoryBatchGlobalId.isNullOrBlank()) {
                    val batch = repository.getBatchByGlobalId(inventoryBatchGlobalId)
                    if (batch == null || batch.inventoryItemId != inventoryItemId || batch.branchId.isBlank() || batch.branchId != branchId) {
                        android.util.Log.e("PharmacyViewModel", "Cannot add task: batch globalId $inventoryBatchGlobalId does not belong to item $inventoryItemId or branch '$branchId'. Failing closed.")
                        return@launch
                    }
                }
            }
            val effectiveTaskType = taskType ?: if (category == "Stock Transfer") "STOCK_TRANSFER" else "GENERAL"

            // Idempotency: suppress duplicate active tasks for the same item and task type
            if (inventoryItemId != null && inventoryItemId > 0 && effectiveTaskType !in listOf("GENERAL", "LEGACY_UNRESOLVED")) {
                val existingBranchTasks = repository.getOperationTasksForBranch(branchId).first()
                val isDuplicate = existingBranchTasks.any {
                    !it.isCompleted && it.inventoryItemId == inventoryItemId && it.taskType == effectiveTaskType &&
                    (inventoryBatchId == null || it.inventoryBatchId == inventoryBatchId) &&
                    (inventoryBatchGlobalId.isNullOrBlank() || it.inventoryBatchGlobalId == inventoryBatchGlobalId)
                }
                if (isDuplicate) {
                    android.util.Log.w("PharmacyViewModel", "Active task already exists for item $inventoryItemId ($effectiveTaskType) in branch $branchId. Suppressing duplicate creation.")
                    return@launch
                }
            }
            val task = OperationTask(
                id = localId, 
                title = title, 
                description = description, 
                urgency = urgency, 
                category = category, 
                isCompleted = false,
                assignedToName = assignedToName,
                assignedToUid = assignedToUid,
                branchId = branchId,
                originatingUserUid = userUid,
                inventoryItemId = inventoryItemId,
                taskType = effectiveTaskType,
                dueTimestamp = dueTimestamp,
                inventoryBatchId = inventoryBatchId,
                inventoryBatchGlobalId = inventoryBatchGlobalId
            )
            val map = mapOf(
                "id" to localId,
                "title" to title,
                "description" to description,
                "urgency" to urgency,
                "category" to category,
                "isCompleted" to false,
                "createdAt" to task.createdAt,
                "branchId" to branchId,
                "originatingUserUid" to userUid,
                "assignedToName" to (assignedToName ?: ""),
                "assignedToUid" to (assignedToUid ?: ""),
                "inventoryItemId" to (inventoryItemId ?: 0),
                "taskType" to effectiveTaskType,
                "dueTimestamp" to (dueTimestamp ?: 0L),
                "inventoryBatchId" to (inventoryBatchId ?: 0),
                "inventoryBatchGlobalId" to (inventoryBatchGlobalId ?: "")
            )
            val outbox = com.example.data.sync.SyncOutboxRecord(
                branchId = branchId,
                entityType = "TASK",
                entityId = localId.toString(),
                operationType = "UPSERT",
                payloadJson = org.json.JSONObject(map).toString(),
                originatingUserUid = userUid
            )
            val inserted = repository.insertOperationTaskIfUniqueAndOutbox(task, outbox)
            if (!inserted) {
                android.util.Log.w("PharmacyViewModel", "Active task already exists for item $inventoryItemId ($effectiveTaskType) in branch $branchId. Suppressed duplicate creation.")
                return@launch
            }
            
            if (!assignedToName.isNullOrBlank() && assignedToName != "All Staff") {
                showLocalNotification(
                    title = com.example.util.RefillNotificationSchedule.formatTaskAssignedTitle(title),
                    content = com.example.util.RefillNotificationSchedule.formatTaskAssignedMessage(_currentPharmacistName.value ?: "Manager", title),
                    targetTab = "operations",
                    targetSubTab = "task_queue",
                    targetTaskId = task.id.toLong()
                )
            }
            
            syncEntityToFirestore("branch_operation_tasks", localId.toString(), map)
            logAuditTrail(
                action = "DELEGATE_TASK",
                details = "Delegated task '$title' to ${assignedToName ?: "Staff"} inside category '$category' ($urgency urgency level).",
                affectedId = localId.toString()
            )
        }
    }

    private suspend fun updateOperationTaskAndOutboxHelper(task: OperationTask) {
        if (task.branchId.isBlank() || task.originatingUserUid.isBlank()) {
            android.util.Log.e("PharmacyViewModel", "Cannot update task ${task.id}: missing lineage. Failing closed.")
            return
        }
        val map: Map<String, Any> = mapOf(
            "id" to task.id,
            "title" to task.title,
            "description" to task.description,
            "urgency" to task.urgency,
            "category" to task.category,
            "isCompleted" to task.isCompleted,
            "createdAt" to task.createdAt,
            "branchId" to task.branchId,
            "originatingUserUid" to task.originatingUserUid,
            "assignedToName" to (task.assignedToName ?: ""),
            "assignedToUid" to (task.assignedToUid ?: ""),
            "verifiedBy" to (task.verifiedBy ?: ""),
            "verificationNotes" to (task.verificationNotes ?: ""),
            "verificationChannel" to (task.verificationChannel ?: ""),
            "verificationCustomerName" to (task.verificationCustomerName ?: ""),
            "verifiedAt" to (task.verifiedAt ?: 0L),
            "isApproved" to task.isApproved,
            "approvedBy" to (task.approvedBy ?: ""),
            "approvedAt" to (task.approvedAt ?: 0L),
            "approvalNotes" to (task.approvalNotes ?: ""),
            "inventoryItemId" to (task.inventoryItemId ?: 0),
            "taskType" to (task.taskType ?: ""),
            "dueTimestamp" to (task.dueTimestamp ?: 0L),
            "inventoryBatchId" to (task.inventoryBatchId ?: 0),
            "inventoryBatchGlobalId" to (task.inventoryBatchGlobalId ?: "")
        )
        val outbox = com.example.data.sync.SyncOutboxRecord(
            branchId = task.branchId,
            entityType = "TASK",
            entityId = task.id.toString(),
            operationType = "UPSERT",
            payloadJson = org.json.JSONObject(map).toString(),
            originatingUserUid = task.originatingUserUid
        )
        repository.updateOperationTaskAndOutbox(task, outbox)
    }

    fun verifiablyCompleteOperationTask(
        task: OperationTask,
        notes: String,
        channel: String,
        patientName: String,
        countedQuantity: Int? = null,
        onFinished: (Boolean, String) -> Unit
    ) {
        val activeBranch = getActiveBranchId()
        if (activeBranch.isBlank() || task.branchId.isBlank() || task.branchId != activeBranch) {
            onFinished(false, "Cannot complete task: cross-branch or missing branch lineage. Failing closed.")
            return
        }

        val effectiveState = task.resolveEffectiveState()
        if (effectiveState == OperationTaskState.LEGACY_UNRESOLVED || task.taskType == "LEGACY_UNRESOLVED") {
            onFinished(false, "Cannot complete task: legacy unresolved task requires branch migration first. Failing closed.")
            return
        }
        if (task.isCompleted) {
            onFinished(true, "Task compliance check passed.")
            return
        }
        if (task.requiresVerification && notes.trim().isBlank()) {
            onFinished(false, "Cannot complete task: verification notes are required.")
            return
        }

        viewModelScope.launch {
            val updaterName = _currentPharmacistName.value ?: "Staff Pharmacist"
            val now = System.currentTimeMillis()
            val updated = task.copy(
                isCompleted = true,
                verifiedBy = updaterName,
                verificationNotes = notes.trim(),
                verificationChannel = channel,
                verificationCustomerName = patientName.trim(),
                verifiedAt = now
            )

            var taskCommittedInRecon = false
            // If task is inventory-controlled, canonical inventory action/reconciliation MUST happen first and succeed!
            if (task.isInventoryWorkflowTask) {
                if (task.taskType == "QUARANTINE_ACTION") {
                    val userUid = getCurrentUserUid()
                    val targetItemId = task.inventoryItemId ?: 0
                    if (targetItemId <= 0) {
                        onFinished(false, "Task missing linked inventoryItemId.")
                        return@launch
                    }
                    try {
                        val success = repository.executeQuarantineTaskAuthoritativeTransaction(
                            taskId = task.id,
                            targetItemId = targetItemId,
                            branchId = task.branchId,
                            actorName = updaterName,
                            actorUid = userUid,
                            targetBatchId = task.inventoryBatchId,
                            targetBatchGlobalId = task.inventoryBatchGlobalId,
                            verificationNotes = notes.trim(),
                            verificationChannel = channel
                        )
                        if (!success) {
                            onFinished(false, "Quarantine action was not executed. Task not completed.")
                            return@launch
                        }
                        taskCommittedInRecon = true
                    } catch (e: Exception) {
                        val err = e.message ?: "Quarantine transaction failed. Task not completed."
                        android.util.Log.e("PharmacyViewModel", "verifiablyCompleteOperationTask quarantine failed closed: $err")
                        onFinished(false, err)
                        return@launch
                    }
                    if (_activeHighlightTaskId.value == task.id.toLong()) {
                        _activeHighlightTaskId.value = null
                    }
                    onFinished(true, "Batch successfully moved to Quarantine and task completed.")
                    return@launch
                } else {
                    val reconResult = executeTaskInventoryReconciliation(task, countedQuantity, taskToUpdate = updated)
                    if (!reconResult.isSuccess) {
                        val err = reconResult.errorMessage ?: "Inventory reconciliation failed. Task not completed."
                        android.util.Log.e("PharmacyViewModel", "verifiablyCompleteOperationTask failed closed: $err")
                        onFinished(false, err)
                        return@launch
                    }
                    taskCommittedInRecon = true
                }
            }

            // 1. Instantly update Room database state and Outbox for the task ONLY after inventory mutation succeeds
            try {
                if (!taskCommittedInRecon) {
                    updateOperationTaskAndOutboxHelper(updated)
                }
                if (_activeHighlightTaskId.value == task.id.toLong()) {
                    _activeHighlightTaskId.value = null
                }

                // 2. Notify UI of success
                onFinished(true, "Task compliance check passed.")
            } catch (e: Throwable) {
                android.util.Log.e("PharmacyViewModel", "Error updating task outbox state", e)
                onFinished(false, "Error: ${e.message}")
            }

            // 3. Asynchronously sync task state to Firestore and log audit trail
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    val branchId = _currentPharmacistBranchId.value
                    if (!branchId.isNullOrBlank()) {
                        val map: Map<String, Any> = mapOf(
                            "id" to updated.id,
                            "title" to updated.title,
                            "description" to updated.description,
                            "urgency" to updated.urgency,
                            "category" to updated.category,
                            "isCompleted" to updated.isCompleted,
                            "createdAt" to updated.createdAt,
                            "branchId" to branchId,
                            "assignedToName" to (updated.assignedToName ?: ""),
                            "assignedToUid" to (updated.assignedToUid ?: ""),
                            "verifiedBy" to (updated.verifiedBy ?: ""),
                            "verificationNotes" to (updated.verificationNotes ?: ""),
                            "verificationChannel" to (updated.verificationChannel ?: ""),
                            "verificationCustomerName" to (updated.verificationCustomerName ?: ""),
                            "verifiedAt" to (updated.verifiedAt ?: 0L),
                            "isApproved" to updated.isApproved,
                            "approvedBy" to (updated.approvedBy ?: ""),
                            "approvedAt" to (updated.approvedAt ?: 0L),
                            "approvalNotes" to (updated.approvalNotes ?: ""),
                            "inventoryItemId" to (updated.inventoryItemId ?: 0),
                            "inventoryBatchId" to (updated.inventoryBatchId ?: 0),
                            "inventoryBatchGlobalId" to (updated.inventoryBatchGlobalId ?: ""),
                            "taskType" to (updated.taskType ?: ""),
                            "dueTimestamp" to (updated.dueTimestamp ?: 0L)
                        )
                        syncEntityToFirestore("branch_operation_tasks", updated.id.toString(), map)
                        logAuditTrail(
                            action = "TASK_VERIFIED_COMPLETE",
                            details = "Task '${updated.title}' verified by $updaterName. Channel: $channel, Note: ${notes.take(40)}...",
                            affectedId = updated.id.toString()
                        )
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    fun executeQuarantineTask(
        task: OperationTask,
        targetBatchId: Int? = null,
        targetBatchGlobalId: String? = null,
        verificationNotes: String? = null,
        onFinished: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch {
            try {
                val activeBranch = getActiveBranchId()
                if (activeBranch.isBlank() || task.branchId != activeBranch) {
                    onFinished(false, "Cannot quarantine stock: cross-branch or missing branch lineage. Failing closed.")
                    return@launch
                }
                val userUid = getCurrentUserUid()
                val staffName = _currentPharmacistName.value ?: "Staff Pharmacist"
                val targetItemId = task.inventoryItemId ?: 0
                if (targetItemId <= 0) {
                    onFinished(false, "Task missing linked inventoryItemId.")
                    return@launch
                }
                val success = repository.executeQuarantineTaskAuthoritativeTransaction(
                    taskId = task.id,
                    targetItemId = targetItemId,
                    branchId = task.branchId,
                    actorName = staffName,
                    actorUid = userUid,
                    targetBatchId = targetBatchId ?: task.inventoryBatchId,
                    targetBatchGlobalId = targetBatchGlobalId ?: task.inventoryBatchGlobalId,
                    verificationNotes = verificationNotes ?: "Quarantined physical batch via operational task.",
                    verificationChannel = "OPERATIONS_DISPOSITION"
                )
                if (success) {
                    onFinished(true, "Batch successfully moved to Quarantine.")
                } else {
                    onFinished(false, "Quarantine action was not executed (task may already be completed).")
                }
            } catch (e: Exception) {
                android.util.Log.e("PharmacyViewModel", "executeQuarantineTask failed: ${e.message}", e)
                onFinished(false, e.message ?: "Failed to execute quarantine task")
            }
        }
    }

    fun approveOperationTask(
        task: OperationTask,
        notes: String,
        onFinished: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val isManager = _currentPharmacistRole.value == "Branch Manager" || isCurrentUserAdmin()
        if (!isManager) {
            onFinished(false, "Cannot approve task: supervisor role required. Failing closed.")
            return
        }
        val activeBranch = getActiveBranchId()
        if (activeBranch.isBlank() || task.branchId.isBlank() || task.branchId != activeBranch) {
            onFinished(false, "Cannot approve task: cross-branch or missing branch lineage. Failing closed.")
            return
        }
        val effectiveState = task.resolveEffectiveState()
        if (effectiveState == OperationTaskState.RESOLVED && task.isApproved) {
            onFinished(true, "Task is already approved.")
            return
        }
        if (effectiveState == OperationTaskState.LEGACY_UNRESOLVED) {
            onFinished(false, "Cannot approve task: legacy unresolved task requires branch migration first. Failing closed.")
            return
        }
        if (task.isInventoryWorkflowTask && !task.isCompleted) {
            onFinished(false, "Cannot approve task: inventory-workflow task must be completed and verified via its authoritative inventory action first.")
            return
        }
        if (task.requiresVerification && (task.verifiedBy.isNullOrBlank() || (task.verifiedAt ?: 0L) <= 0L)) {
            onFinished(false, "Cannot approve task: required verification has not been completed.")
            return
        }
        viewModelScope.launch {
            try {
                val existing = repository.getOperationTaskById(task.id) ?: task
                val managerName = _currentPharmacistName.value ?: "Branch Manager"
                val updated = existing.copy(
                    isCompleted = true,
                    isApproved = true,
                    approvedBy = managerName,
                    approvedAt = System.currentTimeMillis(),
                    approvalNotes = notes.trim()
                )
                updateOperationTaskAndOutboxHelper(updated)
                logAuditTrail(
                    action = "TASK_APPROVED_BY_MANAGER",
                    details = "Task '${updated.title}' approved by $managerName. Review notes: ${notes.take(40)}...",
                    affectedId = updated.id.toString()
                )
                onFinished(true, "Task approved and finalized by manager.")
            } catch (e: Exception) {
                e.printStackTrace()
                onFinished(false, e.message ?: "Failed to approve task")
            }
        }
    }

    fun rejectOperationTaskApproval(
        task: OperationTask,
        rejectionReason: String,
        onFinished: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val isManager = _currentPharmacistRole.value == "Branch Manager" || isCurrentUserAdmin()
        if (!isManager) {
            onFinished(false, "Cannot reject task: supervisor role required. Failing closed.")
            return
        }
        val activeBranch = getActiveBranchId()
        if (activeBranch.isBlank() || task.branchId.isBlank() || task.branchId != activeBranch) {
            onFinished(false, "Cannot reject task: cross-branch or missing branch lineage. Failing closed.")
            return
        }
        if (rejectionReason.trim().isBlank()) {
            onFinished(false, "Cannot reject task: rejection reason is required.")
            return
        }
        val effectiveState = task.resolveEffectiveState()
        if (effectiveState == OperationTaskState.LEGACY_UNRESOLVED) {
            onFinished(false, "Cannot reject task: legacy unresolved task cannot be rejected. Failing closed.")
            return
        }
        viewModelScope.launch {
            val existing = repository.getOperationTaskById(task.id) ?: task
            val effectiveState = existing.resolveEffectiveState()
            if (effectiveState == OperationTaskState.LEGACY_UNRESOLVED) {
                onFinished(false, "Cannot reject task: legacy unresolved task cannot be rejected. Failing closed.")
                return@launch
            }
            val managerName = _currentPharmacistName.value ?: "Branch Manager"
            val updated = existing.copy(
                isApproved = false,
                isCompleted = false,
                approvedBy = null,
                approvedAt = null,
                approvalNotes = "REJECTED: ${rejectionReason.trim()}"
            )
            updateOperationTaskAndOutboxHelper(updated)
            logAuditTrail(
                action = "TASK_APPROVAL_REJECTED",
                details = "Task '${updated.title}' approval rejected by $managerName. Reason: ${rejectionReason.trim()}",
                affectedId = updated.id.toString()
            )
            onFinished(true, "Task approval rejected and returned for correction.")
        }
    }

    fun claimOperationTask(task: OperationTask, staffName: String) {
        _claimingTaskIds.update { it + task.id }
        viewModelScope.launch {
            try {
                val activeBranch = getActiveBranchId()
                if (activeBranch.isBlank() || task.branchId.isBlank() || task.branchId != activeBranch) {
                    android.widget.Toast.makeText(getApplication(), "Cannot claim task: cross-branch or missing branch lineage. Failing closed.", android.widget.Toast.LENGTH_SHORT).show()
                    return@launch
                }
                if (staffName.isBlank()) {
                    android.widget.Toast.makeText(getApplication(), "Cannot claim task: staff name is required.", android.widget.Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val existing = repository.getOperationTaskById(task.id) ?: task
                val effectiveState = existing.resolveEffectiveState()
                if (effectiveState != OperationTaskState.UNASSIGNED) {
                    android.widget.Toast.makeText(getApplication(), "Cannot claim task: task is not in UNASSIGNED state ($effectiveState). Failing closed.", android.widget.Toast.LENGTH_SHORT).show()
                    return@launch
                }

                var updatedDesc = existing.description
                if (existing.taskType == "EXPIRY_AUDIT" && existing.inventoryItemId != null) {
                    val matchedItem = repository.getInventoryItemById(existing.inventoryItemId)
                    if (matchedItem != null) {
                        val now = System.currentTimeMillis()
                        val sdf = java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.getDefault())
                        val batch = matchedItem.batchNumber.ifBlank { "N/A" }
                        val dateStr = if (matchedItem.expiryDate > 0) sdf.format(java.util.Date(matchedItem.expiryDate)) else "Soon"
                        val daysLeft = if (matchedItem.expiryDate > 0) ((matchedItem.expiryDate - now) / (1000L * 60 * 60 * 24)).toInt() else 0
                        
                        val smartDesc = when {
                            matchedItem.expiryDate <= 0 -> "Batch $batch expiring soon. Perform physical count & apply FEFO markdown."
                            daysLeft < 0 -> {
                                val absDays = Math.abs(daysLeft)
                                "EXPIRED $absDays day${if (absDays == 1) "" else "s"} ago on $dateStr (Batch $batch). Immediately quarantine stock or record disposal write-off."
                            }
                            daysLeft == 0 -> "EXPIRES TODAY ($dateStr, Batch $batch). Move to quarantine or apply clearance discount immediately."
                            else -> "Expires in $daysLeft day${if (daysLeft == 1) "" else "s"} on $dateStr (Batch $batch). Perform physical count & apply FEFO markdown."
                        }

                        if (updatedDesc.startsWith("Assignee:")) {
                            val assigneePrefix = updatedDesc.substringBefore(" | instructions: ")
                            updatedDesc = "$assigneePrefix | instructions: $smartDesc"
                        } else {
                            updatedDesc = smartDesc
                        }
                    }
                }

                val currentUid = authRepository.getCurrentUser()?.uid ?: ""
                val updated = existing.copy(
                    assignedToName = staffName,
                    assignedToUid = if (!existing.assignedToUid.isNullOrBlank()) existing.assignedToUid else currentUid,
                    description = updatedDesc
                )
                updateOperationTaskAndOutboxHelper(updated)
                if (_activeHighlightTaskId.value == task.id.toLong()) {
                    _activeHighlightTaskId.value = null
                }
                
                val branchId = _currentPharmacistBranchId.value
                if (!branchId.isNullOrBlank()) {
                    val map: Map<String, Any> = mapOf(
                        "id" to updated.id,
                        "title" to updated.title,
                        "description" to updated.description,
                        "urgency" to updated.urgency,
                        "category" to updated.category,
                        "isCompleted" to updated.isCompleted,
                        "createdAt" to updated.createdAt,
                        "branchId" to branchId,
                        "assignedToName" to (updated.assignedToName ?: ""),
                        "assignedToUid" to (updated.assignedToUid ?: ""),
                        "inventoryItemId" to (updated.inventoryItemId ?: 0),
                        "taskType" to (updated.taskType ?: ""),
                        "dueTimestamp" to (updated.dueTimestamp ?: 0L)
                    )
                    syncEntityToFirestore("branch_operation_tasks", updated.id.toString(), map)
                    logAuditTrail(
                        action = "CLAIM_TASK",
                        details = "Pharmacist $staffName claimed responsibility for task '${updated.title}'.",
                        affectedId = updated.id.toString()
                    )
                }
                android.widget.Toast.makeText(getApplication(), "Task claimed successfully by $staffName", android.widget.Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                android.widget.Toast.makeText(getApplication(), "Error claiming task: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
            } finally {
                _claimingTaskIds.update { it - task.id }
            }
        }
    }

    fun unclaimOperationTask(task: OperationTask) {
        viewModelScope.launch {
            try {
                val activeBranch = getActiveBranchId()
                if (activeBranch.isBlank() || task.branchId.isBlank() || task.branchId != activeBranch) {
                    return@launch
                }
                val existing = repository.getOperationTaskById(task.id) ?: task
                val effectiveState = existing.resolveEffectiveState()
                if (effectiveState != OperationTaskState.ASSIGNED) {
                    android.util.Log.w("PharmacyViewModel", "Cannot unclaim task ${task.id}: task is not in ASSIGNED state ($effectiveState). Failing closed.")
                    return@launch
                }
                val updated = existing.copy(assignedToName = null, assignedToUid = null)
                updateOperationTaskAndOutboxHelper(updated)
                logAuditTrail(
                    action = "UNCLAIM_TASK",
                    details = "Task '${updated.title}' returned to unassigned queue.",
                    affectedId = updated.id.toString()
                )
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun reassignOperationTask(
        task: OperationTask,
        newAssigneeName: String,
        newAssigneeUid: String = "",
        onFinished: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val activeBranch = getActiveBranchId()
        if (activeBranch.isBlank() || task.branchId.isBlank() || task.branchId != activeBranch) {
            onFinished(false, "Cannot reassign task: cross-branch or missing branch lineage. Failing closed.")
            return
        }
        if (newAssigneeName.isBlank()) {
            onFinished(false, "Cannot reassign task: assignee name is required.")
            return
        }
        val effectiveState = task.resolveEffectiveState()
        if (task.isCompleted ||
            effectiveState == OperationTaskState.RESOLVED ||
            effectiveState == OperationTaskState.COMPLETED_PENDING_APPROVAL ||
            effectiveState == OperationTaskState.LEGACY_UNRESOLVED) {
            onFinished(false, "Cannot reassign task: task is in non-reassignable state ($effectiveState). Failing closed.")
            return
        }
        viewModelScope.launch {
            try {
                val existing = repository.getOperationTaskById(task.id) ?: task
                val updated = existing.copy(
                    assignedToName = newAssigneeName,
                    assignedToUid = newAssigneeUid.ifBlank { null }
                )
                updateOperationTaskAndOutboxHelper(updated)
                logAuditTrail(
                    action = "REASSIGN_TASK",
                    details = "Task '${updated.title}' reassigned to $newAssigneeName.",
                    affectedId = updated.id.toString()
                )
                onFinished(true, "Task reassigned to $newAssigneeName.")
            } catch (e: Exception) {
                e.printStackTrace()
                onFinished(false, "Error reassigning task: ${e.message}")
            }
        }
    }

    fun escalateOperationTask(
        task: OperationTask,
        onFinished: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val activeBranch = getActiveBranchId()
        if (activeBranch.isBlank() || task.branchId.isBlank() || task.branchId != activeBranch) {
            onFinished(false, "Cannot escalate task: cross-branch or missing branch lineage. Failing closed.")
            return
        }
        val effectiveState = task.resolveEffectiveState()
        if (task.isCompleted ||
            effectiveState == OperationTaskState.RESOLVED ||
            effectiveState == OperationTaskState.COMPLETED_PENDING_APPROVAL ||
            effectiveState == OperationTaskState.LEGACY_UNRESOLVED) {
            onFinished(false, "Cannot escalate a completed, pending approval, or legacy unresolved task.")
            return
        }
        val currentUrgency = task.urgency.uppercase()
        if (currentUrgency == "CRITICAL") {
            onFinished(false, "Task is already at maximum urgency (Critical).")
            return
        }
        val newUrgency = when (currentUrgency) {
            "LOW" -> "Medium"
            "MEDIUM", "NORMAL" -> "High"
            "HIGH" -> "Critical"
            else -> "Critical"
        }
        val updated = task.copy(urgency = newUrgency)
        viewModelScope.launch {
            try {
                updateOperationTaskAndOutboxHelper(updated)
                logAuditTrail(
                    action = "ESCALATE_TASK",
                    details = "Task '${task.title}' urgency escalated from ${task.urgency} to $newUrgency.",
                    affectedId = task.id.toString()
                )
                onFinished(true, "Task urgency escalated to $newUrgency.")
            } catch (e: Exception) {
                onFinished(false, "Error escalating task: ${e.message}")
            }
        }
    }

    fun escalateOverdueTasks(currentTimeMillis: Long = System.currentTimeMillis()) {
        viewModelScope.launch {
            try {
                val activeBranch = getActiveBranchId()
                if (activeBranch.isBlank()) {
                    android.util.Log.w("PharmacyViewModel", "escalateOverdueTasks: Missing active branch context. Failing closed.")
                    return@launch
                }
                val currentTasks = repository.getOperationTasksForBranch(activeBranch).first()
                val overdueTasks = currentTasks.filter { task ->
                    val due = task.dueTimestamp ?: 0L
                    due in 1 until currentTimeMillis && !task.isCompleted
                }
                for (task in overdueTasks) {
                    if (task.urgency.equals("Low", ignoreCase = true) || task.urgency.equals("Medium", ignoreCase = true)) {
                        val escalated = task.copy(urgency = "High")
                        updateOperationTaskAndOutboxHelper(escalated)
                        logAuditTrail(
                            action = "ESCALATE_OVERDUE_TASK",
                            details = "Task '${task.title}' escalated to High urgency due to passing deadline.",
                            affectedId = task.id.toString()
                        )
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun dispatchAutomatedVerificationTasks(onFinished: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val activeBranch = getActiveBranchId()
            val currentTasks = if (activeBranch.isBlank()) repository.allOperationTasks.first() else repository.getOperationTasksForBranch(activeBranch).first()
            val items = if (activeBranch.isBlank()) repository.allInventoryItems.first() else repository.getInventoryForBranch(activeBranch).first()
            val now = System.currentTimeMillis()
            val sdf = java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.getDefault())
            val ninetyDaysMs = 90L * 24 * 60 * 60 * 1000L
            val cutoff7Days = now - (7L * 24 * 60 * 60 * 1000L)
            val cutoff14Days = now - (14L * 24 * 60 * 60 * 1000L)

            val activeTasks = currentTasks.filter { !it.isCompleted }

            var dispatchedCount = 0

            // 1. Low stock automatic verification tasks (with 7-day grace window check)
            items.filter { it.stockQuantity <= it.minRequiredStock }.forEach { item ->
                val variantDetails = listOfNotNull(
                    item.dosage.ifBlank { null },
                    item.unitForm.ifBlank { null }
                ).joinToString(" • ")
                val variantSuffix = if (variantDetails.isNotBlank()) " ($variantDetails)" else ""
                val itemTag = "[Item #${item.id}]"

                val hasActiveTask = activeTasks.any { task ->
                    task.inventoryItemId == item.id && task.taskType == "LOW_STOCK_VERIFICATION"
                }
                val recentTaskCompleted = currentTasks.any { task ->
                    task.isCompleted &&
                    task.inventoryItemId == item.id &&
                    task.taskType == "LOW_STOCK_VERIFICATION" &&
                    ((task.verifiedAt ?: task.createdAt) >= cutoff7Days)
                }
                val recentlyReconciled = item.lastReconciledAt >= cutoff7Days

                if (!hasActiveTask && !recentTaskCompleted && !recentlyReconciled) {
                    addOperationTask(
                        title = "Inventory Verification: ${item.name}$variantSuffix $itemTag",
                        description = "Stock low (${item.stockQuantity} remaining, min ${item.minRequiredStock}). Verify shelf count & reconcile discrepancies for ${item.name}${if (item.dosage.isNotBlank()) " (${item.dosage})" else ""}${if (item.unitForm.isNotBlank()) " [${item.unitForm}]" else ""} [Item ID: ${item.id}].",
                        urgency = "High",
                        category = "Clinical Intelligence",
                        assignedToName = null,
                        inventoryItemId = item.id,
                        taskType = "LOW_STOCK_VERIFICATION",
                        dueTimestamp = now + (3L * 24 * 60 * 60 * 1000L)
                    )
                    dispatchedCount++
                }
            }

            // 2. Comprehensive sweep & refresh for active EXPIRY_AUDIT tasks in DB
            activeTasks.filter { it.taskType == "EXPIRY_AUDIT" && it.inventoryItemId != null }.forEach { task ->
                val matchedItem = items.find { it.id == task.inventoryItemId }
                if (matchedItem != null) {
                    val batch = matchedItem.batchNumber.ifBlank { "N/A" }
                    val dateStr = if (matchedItem.expiryDate > 0) sdf.format(java.util.Date(matchedItem.expiryDate)) else "Soon"
                    val daysLeft = if (matchedItem.expiryDate > 0) ((matchedItem.expiryDate - now) / (1000L * 60 * 60 * 24)).toInt() else 0
                    
                    val smartDesc = when {
                        matchedItem.expiryDate <= 0 -> "Batch $batch expiring soon. Perform physical count & apply FEFO markdown for ${matchedItem.name} (${matchedItem.dosage}) [Item ID: ${matchedItem.id}]."
                        daysLeft < 0 -> {
                            val absDays = Math.abs(daysLeft)
                            "EXPIRED $absDays day${if (absDays == 1) "" else "s"} ago on $dateStr (Batch $batch). Immediately quarantine stock or record disposal write-off for ${matchedItem.name} (${matchedItem.dosage}) [Item ID: ${matchedItem.id}]."
                        }
                        daysLeft == 0 -> "EXPIRES TODAY ($dateStr, Batch $batch). Move to quarantine or apply clearance discount immediately for ${matchedItem.name} (${matchedItem.dosage}) [Item ID: ${matchedItem.id}]."
                        else -> "Expires in $daysLeft day${if (daysLeft == 1) "" else "s"} on $dateStr (Batch $batch). Perform physical count & apply FEFO markdown for ${matchedItem.name} (${matchedItem.dosage}) [Item ID: ${matchedItem.id}]."
                    }
                    val urgencyStr = if (daysLeft <= 7) "High" else "Medium"

                    val targetDesc = if (task.description.startsWith("Assignee:")) {
                        val assigneePrefix = task.description.substringBefore(" | instructions: ")
                        "$assigneePrefix | instructions: $smartDesc"
                    } else {
                        smartDesc
                    }

                    if (task.description != targetDesc || task.urgency != urgencyStr) {
                        updateOperationTaskAndOutboxHelper(task.copy(description = targetDesc, urgency = urgencyStr))
                    }
                }
            }

            // 3. Near-expiry & expired automatic audit tasks (with 7-day grace window check)
            items.filter { (it.expiryDate in 1L..(now + ninetyDaysMs) || (it.expiryDate > 0 && it.expiryDate < now)) && it.stockQuantity > 0 }.forEach { item ->
                val variantDetails = listOfNotNull(
                    item.dosage.ifBlank { null },
                    item.unitForm.ifBlank { null }
                ).joinToString(" • ")
                val variantSuffix = if (variantDetails.isNotBlank()) " ($variantDetails)" else ""
                val itemTag = "[Item #${item.id}]"

                val hasActiveTask = activeTasks.any { task ->
                    task.inventoryItemId == item.id && task.taskType == "EXPIRY_AUDIT"
                }
                val recentTaskCompleted = currentTasks.any { task ->
                    task.isCompleted &&
                    task.inventoryItemId == item.id &&
                    task.taskType == "EXPIRY_AUDIT" &&
                    ((task.verifiedAt ?: task.createdAt) >= cutoff7Days)
                }
                val recentlyReconciled = item.lastReconciledAt >= cutoff7Days

                if (!hasActiveTask && !recentTaskCompleted && !recentlyReconciled) {
                    val batch = item.batchNumber.ifBlank { "N/A" }
                    val dateStr = if (item.expiryDate > 0) sdf.format(java.util.Date(item.expiryDate)) else "Soon"
                    val daysLeft = if (item.expiryDate > 0) ((item.expiryDate - now) / (1000L * 60 * 60 * 24)).toInt() else 0
                    
                    val desc = when {
                        item.expiryDate <= 0 -> "Batch $batch expiring soon. Perform physical count & apply FEFO markdown for ${item.name}${if (item.dosage.isNotBlank()) " (${item.dosage})" else ""} [Item ID: ${item.id}]."
                        daysLeft < 0 -> {
                            val absDays = Math.abs(daysLeft)
                            "EXPIRED $absDays day${if (absDays == 1) "" else "s"} ago on $dateStr (Batch $batch). Immediately quarantine stock or record disposal write-off for ${item.name}${if (item.dosage.isNotBlank()) " (${item.dosage})" else ""} [Item ID: ${item.id}]."
                        }
                        daysLeft == 0 -> "EXPIRES TODAY ($dateStr, Batch $batch). Move to quarantine or apply clearance discount immediately for ${item.name}${if (item.dosage.isNotBlank()) " (${item.dosage})" else ""} [Item ID: ${item.id}]."
                        else -> "Expires in $daysLeft day${if (daysLeft == 1) "" else "s"} on $dateStr (Batch $batch). Perform physical count & apply FEFO markdown for ${item.name}${if (item.dosage.isNotBlank()) " (${item.dosage})" else ""} [Item ID: ${item.id}]."
                    }
                    val urgencyStr = if (daysLeft <= 7) "High" else "Medium"
                    val branchBatches = repository.getBatchesForItemAndBranchDirect(item.id, item.branchId)
                    val targetExpiringBatch = branchBatches.filter { it.status == com.example.data.BatchStatus.ACTIVE && it.stockQuantity > 0 && (it.expiryDate in 1L..(now + ninetyDaysMs) || (it.expiryDate > 0 && it.expiryDate < now)) }
                        .minByOrNull { it.expiryDate }
                        ?: branchBatches.firstOrNull { it.status == com.example.data.BatchStatus.ACTIVE && it.batchNumber == item.batchNumber }

                    addOperationTask(
                        title = "Expiry Shelf Audit: ${item.name}$variantSuffix $itemTag",
                        description = desc,
                        urgency = urgencyStr,
                        category = "Revenue & Retention",
                        assignedToName = null,
                        inventoryItemId = item.id,
                        taskType = "EXPIRY_AUDIT",
                        dueTimestamp = if (item.expiryDate > 0) item.expiryDate else now + (30L * 24 * 60 * 60 * 1000L),
                        inventoryBatchId = targetExpiringBatch?.id,
                        inventoryBatchGlobalId = targetExpiringBatch?.globalId
                    )
                    dispatchedCount++
                }
            }

            // 4. Rolling Cycle Count automatic tasks (7-day for fast-moving, 14-day for standard items)
            val reconciledCount = items.count { item ->
                val cutoff = if (item.isFastMoving) cutoff7Days else cutoff14Days
                item.lastReconciledAt >= cutoff
            }
            val overdueItems = items.filter { item ->
                val cutoff = if (item.isFastMoving) cutoff7Days else cutoff14Days
                item.lastReconciledAt < cutoff && item.stockQuantity > 0
            }
            val cycleRatio = if (items.isNotEmpty()) reconciledCount.toFloat() / items.size.toFloat() else 1.0f
            val cycleRatioPctFormatted = String.format(java.util.Locale.US, "%.1f", cycleRatio * 100)

            if (cycleRatio < 0.80f) {
                // Synchronize live compliance stats on any existing active cycle count tasks
                currentTasks.filter { !it.isCompleted && it.taskType == "CYCLE_COUNT" }.forEach { activeTask ->
                    val updatedDesc = activeTask.description.replace(
                        Regex("Rolling (?:14-day|7-day) cycle count compliance \\([^)]+\\)"),
                        "Rolling cycle count compliance ($reconciledCount/${items.size} reconciled, $cycleRatioPctFormatted%)"
                    )
                    if (updatedDesc != activeTask.description) {
                        val updatedTask = activeTask.copy(description = updatedDesc)
                        updateOperationTaskAndOutboxHelper(updatedTask)
                        val branchId = _currentPharmacistBranchId.value
                        if (!branchId.isNullOrBlank()) {
                            syncEntityToFirestore("branch_operation_tasks", updatedTask.id.toString(), mapOf(
                                "id" to updatedTask.id,
                                "description" to updatedTask.description,
                                "branchId" to branchId,
                                "inventoryItemId" to (updatedTask.inventoryItemId ?: 0),
                                "taskType" to (updatedTask.taskType ?: ""),
                                "dueTimestamp" to (updatedTask.dueTimestamp ?: 0L)
                            ))
                        }
                    }
                }

                overdueItems.take(5).forEach { item ->
                    val variantDetails = listOfNotNull(
                        item.dosage.ifBlank { null },
                        item.unitForm.ifBlank { null }
                    ).joinToString(" • ")
                    val variantSuffix = if (variantDetails.isNotBlank()) " ($variantDetails)" else ""
                    val itemTag = "[Item #${item.id}]"
                    val cyclePrefix = if (item.isFastMoving) "7-Day High-Velocity Cycle Count:" else "14-Day Cycle Count:"
                    val cutoffForTask = if (item.isFastMoving) cutoff7Days else cutoff14Days

                    val hasActiveTask = activeTasks.any { task ->
                        task.inventoryItemId == item.id && task.taskType == "CYCLE_COUNT"
                    }
                    val recentTaskCompleted = currentTasks.any { task ->
                        task.isCompleted &&
                        task.inventoryItemId == item.id &&
                        task.taskType == "CYCLE_COUNT" &&
                        ((task.verifiedAt ?: task.createdAt) >= cutoffForTask)
                    }
                    val recentlyReconciled = item.lastReconciledAt >= cutoffForTask

                    if (!hasActiveTask && !recentTaskCompleted && !recentlyReconciled) {
                        val lastRecStr = if (item.lastReconciledAt > 0) sdf.format(java.util.Date(item.lastReconciledAt)) else "Never"
                        val cycleLabel = if (item.isFastMoving) "7-day high-velocity" else "14-day"
                        addOperationTask(
                            title = "$cyclePrefix ${item.name}$variantSuffix $itemTag",
                            description = "Rolling $cycleLabel cycle count compliance ($reconciledCount/${items.size} reconciled, $cycleRatioPctFormatted%). Last counted: $lastRecStr. Verify physical shelf count of ${item.name}${if (item.dosage.isNotBlank()) " (${item.dosage})" else ""}${if (item.unitForm.isNotBlank()) " • ${item.unitForm}" else ""} [Item ID: ${item.id}].",
                            urgency = if (item.isFastMoving) "High" else "Medium",
                            category = "Clinical Intelligence",
                            assignedToName = null,
                            inventoryItemId = item.id,
                            taskType = "CYCLE_COUNT",
                            dueTimestamp = if (item.isFastMoving) now + (7L * 24 * 60 * 60 * 1000L) else now + (14L * 24 * 60 * 60 * 1000L)
                        )
                        dispatchedCount++
                    }
                }
            }
            onFinished(dispatchedCount)
        }
    }

    fun toggleOperationTask(task: OperationTask) {
        viewModelScope.launch {
            val activeBranch = getActiveBranchId()
            if (activeBranch.isBlank() || task.branchId.isBlank() || task.branchId != activeBranch) {
                android.util.Log.w("PharmacyViewModel", "Cannot toggle task ${task.id}: missing or cross-branch lineage. Failing closed.")
                return@launch
            }
            val existing = repository.getOperationTaskById(task.id) ?: task
            if (existing.resolveEffectiveState() == OperationTaskState.LEGACY_UNRESOLVED) {
                android.util.Log.w("PharmacyViewModel", "Cannot toggle task ${existing.id}: legacy unresolved task cannot be resolved via simple toggle.")
                return@launch
            }
            if (!existing.isCompleted) {
                if (existing.taskType == "LEGACY_UNRESOLVED") {
                    android.util.Log.w("PharmacyViewModel", "Cannot complete task ${existing.id}: legacy unresolved task cannot be resolved via simple toggle.")
                    return@launch
                }
                if (existing.isInventoryWorkflowTask) {
                    android.util.Log.w("PharmacyViewModel", "Cannot complete task ${existing.id}: inventory-workflow task requires authoritative inventory action and verification.")
                    return@launch
                }
                if (existing.requiresVerification && (existing.verifiedBy.isNullOrBlank() || (existing.verifiedAt ?: 0L) <= 0L)) {
                    android.util.Log.w("PharmacyViewModel", "Cannot complete task ${existing.id}: task requires formal verification.")
                    return@launch
                }
            }
            val newCompleted = !existing.isCompleted
            val updated = existing.copy(
                isCompleted = newCompleted,
                isApproved = if (!newCompleted) false else existing.isApproved,
                approvedBy = if (!newCompleted) null else existing.approvedBy,
                approvedAt = if (!newCompleted) null else existing.approvedAt
            )
            updateOperationTaskAndOutboxHelper(updated)
            if (updated.isCompleted) {
                syncTaskCompletionWithInventoryReconciliation(updated)
            }
            logAuditTrail(
                action = "TASK_STATE_CHANGE",
                details = "Task '${updated.title}' completion updated to $newCompleted.",
                affectedId = updated.id.toString()
            )
        }
    }

    fun deleteOperationTask(task: OperationTask) {
        viewModelScope.launch {
            val isManager = _currentPharmacistRole.value == "Branch Manager" || isCurrentUserAdmin()
            if (!isManager) {
                android.util.Log.w("PharmacyViewModel", "Cannot delete task ${task.id}: supervisor role required. Failing closed.")
                return@launch
            }
            val activeBranch = getActiveBranchId()
            if (activeBranch.isBlank() || task.branchId.isBlank() || task.branchId != activeBranch || task.originatingUserUid.isBlank()) {
                android.util.Log.e("PharmacyViewModel", "Cannot delete task ${task.id}: missing lineage or cross-branch lineage. Failing closed.")
                return@launch
            }
            val existing = repository.getOperationTaskById(task.id)
            if (existing == null) {
                android.util.Log.w("PharmacyViewModel", "Cannot delete task ${task.id}: task not found.")
                return@launch
            }
            val outbox = com.example.data.sync.SyncOutboxRecord(
                branchId = task.branchId,
                entityType = "TASK",
                entityId = task.id.toString(),
                operationType = "DELETE",
                payloadJson = "{}",
                originatingUserUid = task.originatingUserUid
            )
            repository.deleteOperationTaskAndOutbox(task, outbox)
            logAuditTrail(
                action = "DELETE_TASK",
                details = "Deleted task '${task.title}'",
                affectedId = task.id.toString()
            )
        }
    }

    suspend fun executeTaskInventoryReconciliation(
        task: OperationTask,
        countedQuantity: Int? = null,
        taskToUpdate: OperationTask? = null
    ): com.example.ui.components.operations.TaskInventoryReconciliationResult {
        // Direct fail-closed check: task must have an authoritative inventoryItemId and not be unresolved
        val targetItemId = task.inventoryItemId
        if (targetItemId == null || task.taskType == "LEGACY_UNRESOLVED") {
            val msg = "Task ${task.id} is not an authoritative inventory-linked task (inventoryItemId=null, taskType=${task.taskType}). Failing closed without inventory mutation."
            android.util.Log.w("PharmacyViewModel", msg)
            return com.example.ui.components.operations.TaskInventoryReconciliationResult(false, msg)
        }

        val item = repository.getInventoryItemById(targetItemId)
        if (item == null) {
            val msg = "Inventory reconciliation failed: Item $targetItemId not found in database. Failing closed."
            android.util.Log.e("PharmacyViewModel", msg)
            return com.example.ui.components.operations.TaskInventoryReconciliationResult(false, msg)
        }

        // Branch Isolation verification - Authoritative reconciliation invariant
        if (task.branchId.isBlank() || item.branchId.isBlank() || task.branchId != item.branchId) {
            val msg = "Branch lineage breach: Task branch '${task.branchId}' does not match item branch '${item.branchId}' or branch is blank. Failing closed."
            android.util.Log.e("PharmacyViewModel", msg)
            return com.example.ui.components.operations.TaskInventoryReconciliationResult(false, msg)
        }

        val reconRefId = "TASK_RECON_${task.id}_${item.id}"
        val existingLedger = repository.getLedgerEntryByReferenceId(reconRefId)
        if (existingLedger != null) {
            // Already reconciled for this task! Return success without duplicating ledger or delta.
            if (taskToUpdate != null) {
                updateOperationTaskAndOutboxHelper(taskToUpdate)
            }
            return com.example.ui.components.operations.TaskInventoryReconciliationResult(true)
        }

        val now = System.currentTimeMillis()
        val taskTime = if ((task.verifiedAt ?: 0L) > 0L) task.verifiedAt!! else now

        if (countedQuantity != null) {
            if (countedQuantity < 0) {
                val msg = "Counted physical stock cannot be negative ($countedQuantity). Failing closed."
                android.util.Log.e("PharmacyViewModel", msg)
                return com.example.ui.components.operations.TaskInventoryReconciliationResult(false, msg)
            }
            val delta = countedQuantity - item.stockQuantity
            val batches = repository.getBatchesForItemAndBranchDirect(item.id, item.branchId)
            val activeBatches = batches.filter { it.status == com.example.data.BatchStatus.ACTIVE }
            val currentBranchName = _currentPharmacistBranchName.value ?: "Careflux"
            val itemBranchId = item.branchId
            val itemUserUid = item.originatingUserUid

            if (task.inventoryBatchId != null && task.inventoryBatchId > 0 && !task.inventoryBatchGlobalId.isNullOrBlank()) {
                val byId = activeBatches.find { it.id == task.inventoryBatchId }
                val byGlobal = activeBatches.find { it.globalId == task.inventoryBatchGlobalId }
                if (byId == null || byGlobal == null || byId.id != byGlobal.id) {
                    val msg = "resolveDiscrepancy failed closed: conflicting batch ID (${task.inventoryBatchId}) and global ID (${task.inventoryBatchGlobalId})"
                    android.util.Log.e("PharmacyViewModel", msg)
                    return com.example.ui.components.operations.TaskInventoryReconciliationResult(false, msg)
                }
            }

            val targetBatch: com.example.data.InventoryBatch? = when {
                task.inventoryBatchId != null && task.inventoryBatchId > 0 -> activeBatches.find { it.id == task.inventoryBatchId }
                !task.inventoryBatchGlobalId.isNullOrBlank() -> activeBatches.find { it.globalId == task.inventoryBatchGlobalId }
                activeBatches.size == 1 -> activeBatches[0]
                item.batchNumber.isNotBlank() && item.batchNumber != "N/A" && item.batchNumber != "None" -> {
                    val matching = activeBatches.filter { it.batchNumber == item.batchNumber }
                    if (matching.size == 1) {
                        matching[0]
                    } else if (matching.size > 1) {
                        val msg = "resolveDiscrepancy failed closed: ambiguous batchNumber (${item.batchNumber}) with multiple active lots."
                        android.util.Log.e("PharmacyViewModel", msg)
                        return com.example.ui.components.operations.TaskInventoryReconciliationResult(false, msg)
                    } else {
                        null
                    }
                }
                else -> null
            }

            if (targetBatch == null) {
                val totalBatchStock = activeBatches.sumOf { it.stockQuantity }
                if (totalBatchStock == countedQuantity) {
                    val updated = item.copy(lastReconciledAt = taskTime, lastUpdated = now)
                    saveAndSyncInventoryItemDirectly(updated)
                    if (taskToUpdate != null) {
                        updateOperationTaskAndOutboxHelper(taskToUpdate)
                    }
                } else {
                    val msg = "resolveDiscrepancy failed closed: explicit batch identity required to mutate physical stock for task ${task.id}"
                    android.util.Log.e("PharmacyViewModel", msg)
                    return com.example.ui.components.operations.TaskInventoryReconciliationResult(false, msg)
                }
            } else {
                val newBatchQty = targetBatch.stockQuantity + delta
                if (newBatchQty < 0) {
                    val msg = "resolveDiscrepancy failed closed: resulting batch stock negative ($newBatchQty)"
                    android.util.Log.e("PharmacyViewModel", msg)
                    return com.example.ui.components.operations.TaskInventoryReconciliationResult(false, msg)
                }
                val mutatedBatch = targetBatch.copy(stockQuantity = newBatchQty)
                val otherBatches = activeBatches.filter { it.id != mutatedBatch.id }
                val newTotalStock = otherBatches.sumOf { it.stockQuantity } + mutatedBatch.stockQuantity

                val updated = item.copy(stockQuantity = newTotalStock, lastReconciledAt = taskTime, lastUpdated = now)
                val ledgerEntry = com.example.data.InventoryLedgerEntry(
                    inventoryItemId = item.id,
                    itemName = item.name,
                    batchNumber = mutatedBatch.batchNumber,
                    transactionType = if (delta >= 0) "RECONCILIATION_GAIN" else "RECONCILIATION_LOSS",
                    debitAccount = if (delta >= 0) "BRANCH:$currentBranchName" else "EXPENSE:TaskReconciliation",
                    creditAccount = if (delta >= 0) "SYSTEM:TaskReconciliationSurplus" else "BRANCH:$currentBranchName",
                    quantity = kotlin.math.abs(delta),
                    unitPrice = item.price,
                    totalValue = kotlin.math.abs(delta) * item.price,
                    referenceId = reconRefId,
                    actorName = task.verifiedBy ?: "Pharmacist",
                    notes = "Audit count from task '${task.title}'",
                    timestamp = now,
                    branchId = itemBranchId
                )
                val map = mapOf(
                    "id" to updated.id,
                    "name" to updated.name,
                    "dosage" to updated.dosage,
                    "stockQuantity" to updated.stockQuantity,
                    "minRequiredStock" to updated.minRequiredStock,
                    "category" to updated.category,
                    "price" to updated.price,
                    "expiryDate" to updated.expiryDate,
                    "batchNumber" to updated.batchNumber,
                    "supplier" to updated.supplier,
                    "unitForm" to updated.unitForm,
                    "lastSoldDate" to updated.lastSoldDate,
                    "totalSoldQuantity" to updated.totalSoldQuantity,
                    "brand" to updated.brand,
                    "salesStrategy" to updated.salesStrategy,
                    "lastUpdated" to updated.lastUpdated,
                    "lastReconciledAt" to updated.lastReconciledAt,
                    "branchId" to itemBranchId,
                    "originatingUserUid" to itemUserUid,
                    "imageUri" to (updated.imageUri ?: "")
                )
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = itemBranchId,
                    entityType = "INVENTORY",
                    entityId = updated.id.toString(),
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(map).toString(),
                    originatingUserUid = itemUserUid,
                    clientTransactionId = reconRefId
                )

                val taskOutboxRecord = if (taskToUpdate != null) {
                    val taskMap: Map<String, Any> = mapOf(
                        "id" to taskToUpdate.id,
                        "title" to taskToUpdate.title,
                        "description" to taskToUpdate.description,
                        "urgency" to taskToUpdate.urgency,
                        "category" to taskToUpdate.category,
                        "isCompleted" to true,
                        "assignedToName" to (taskToUpdate.assignedToName ?: ""),
                        "assignedToUid" to (taskToUpdate.assignedToUid ?: ""),
                        "branchId" to taskToUpdate.branchId,
                        "originatingUserUid" to taskToUpdate.originatingUserUid,
                        "inventoryItemId" to (taskToUpdate.inventoryItemId ?: 0),
                        "taskType" to (taskToUpdate.taskType ?: ""),
                        "dueTimestamp" to (taskToUpdate.dueTimestamp ?: 0L),
                        "verifiedBy" to (taskToUpdate.verifiedBy ?: ""),
                        "verifiedAt" to (taskToUpdate.verifiedAt ?: now),
                        "verificationNotes" to (taskToUpdate.verificationNotes ?: ""),
                        "verificationChannel" to (taskToUpdate.verificationChannel ?: ""),
                        "verificationCustomerName" to (taskToUpdate.verificationCustomerName ?: ""),
                        "inventoryBatchId" to (taskToUpdate.inventoryBatchId ?: 0),
                        "inventoryBatchGlobalId" to (taskToUpdate.inventoryBatchGlobalId ?: "")
                    )
                    com.example.data.sync.SyncOutboxRecord(
                        branchId = taskToUpdate.branchId,
                        entityType = "TASK",
                        entityId = taskToUpdate.id.toString(),
                        operationType = "UPSERT",
                        payloadJson = org.json.JSONObject(taskMap).toString(),
                        originatingUserUid = taskToUpdate.originatingUserUid,
                        clientTransactionId = "${reconRefId}_TASK"
                    )
                } else null

                repository.executeInventoryBatchMutationTransaction(
                    updatedItem = updated,
                    updatedBatches = listOf(mutatedBatch),
                    ledgerEntry = ledgerEntry,
                    outboxRecord = outboxRecord,
                    taskToUpdate = taskToUpdate,
                    taskOutboxRecord = taskOutboxRecord
                )
                syncEntityToFirestore("branch_inventory", updated.id.toString(), map)
            }

            logAuditTrail(
                action = "STOCK_ADJUSTMENT",
                details = "Audit count updated stock of ${item.name} (${item.dosage}${if (item.unitForm.isNotBlank()) " • ${item.unitForm}" else ""}) [Item #${item.id}] from ${item.stockQuantity} to $countedQuantity via audit task '${task.title}'",
                affectedId = item.id.toString()
            )
        } else {
            val updated = item.copy(lastReconciledAt = taskTime, lastUpdated = now)
            saveAndSyncInventoryItemDirectly(updated)
            if (taskToUpdate != null) {
                updateOperationTaskAndOutboxHelper(taskToUpdate)
            }
        }
        return com.example.ui.components.operations.TaskInventoryReconciliationResult(true)
    }

    private suspend fun syncTaskCompletionWithInventoryReconciliation(task: OperationTask, countedQuantity: Int? = null) {
        if (!task.isCompleted) return
        executeTaskInventoryReconciliation(task, countedQuantity)
    }

    suspend fun migrateLegacyOperationTasks(): Pair<Int, Int> {
        val allTasks = repository.allOperationTasks.first()
        val items = repository.allInventoryItems.first()
        val itemsById = items.associateBy { it.id }

        val itemIdRegex = Regex("""\[(?:Item\s*#|Item\s*ID:\s*|#)(\d+)\]|(?:Item\s*#|Item\s*ID:\s*)(\d+)""", RegexOption.IGNORE_CASE)

        var resolvedCount = 0
        var unresolvedCount = 0

        for (task in allTasks) {
            if (task.taskType == null || (task.inventoryItemId == null && task.taskType != "GENERAL" && task.taskType != "LEGACY_UNRESOLVED" && task.taskType != "STOCK_TRANSFER")) {
                if (task.category == "Stock Transfer" || task.title.contains("STOCK TRANSFER", ignoreCase = true)) {
                    val updated = task.copy(taskType = "STOCK_TRANSFER")
                    repository.updateOperationTask(updated)
                    resolvedCount++
                } else {
                    val combinedText = "${task.title} ${task.description}"
                    val match = itemIdRegex.find(combinedText)
                    val candidateId = match?.let { (it.groupValues[1].ifEmpty { it.groupValues[2] }).toIntOrNull() }

                    if (candidateId != null && itemsById.containsKey(candidateId)) {
                        val item = itemsById[candidateId]!!
                        if (task.branchId.isNotBlank() && item.branchId.isNotBlank() && task.branchId == item.branchId) {
                            val inferredType = when {
                                task.title.contains("Expiry", ignoreCase = true) || task.category.contains("Expiry", ignoreCase = true) -> "EXPIRY_AUDIT"
                                task.title.contains("Cycle Count", ignoreCase = true) -> "CYCLE_COUNT"
                                task.title.contains("Verification", ignoreCase = true) || task.title.contains("Low stock", ignoreCase = true) -> "LOW_STOCK_VERIFICATION"
                                else -> "GENERAL"
                            }
                            val inferredDue = when (inferredType) {
                                "EXPIRY_AUDIT" -> if (item.expiryDate > 0) item.expiryDate else null
                                "CYCLE_COUNT" -> task.createdAt + (if (item.isFastMoving) 7L else 14L) * 24 * 60 * 60 * 1000L
                                "LOW_STOCK_VERIFICATION" -> task.createdAt + 3L * 24 * 60 * 60 * 1000L
                                else -> null
                            }
                            val updated = task.copy(
                                inventoryItemId = candidateId,
                                taskType = inferredType,
                                dueTimestamp = inferredDue
                            )
                            repository.updateOperationTask(updated)
                            resolvedCount++
                        } else {
                            val updated = task.copy(taskType = "LEGACY_UNRESOLVED", inventoryItemId = null)
                            repository.updateOperationTask(updated)
                            unresolvedCount++
                        }
                    } else if (task.title.contains("Expiry", ignoreCase = true) || task.title.contains("Cycle Count", ignoreCase = true) || task.title.contains("Inventory Verification", ignoreCase = true) || task.title.contains("Low stock", ignoreCase = true)) {
                        val updated = task.copy(taskType = "LEGACY_UNRESOLVED", inventoryItemId = null)
                        repository.updateOperationTask(updated)
                        unresolvedCount++
                    } else {
                        val updated = task.copy(taskType = "GENERAL", inventoryItemId = null)
                        repository.updateOperationTask(updated)
                        resolvedCount++
                    }
                }
            }
        }
        return Pair(resolvedCount, unresolvedCount)
    }

    // --- Receipt Actions ---
    fun addReceipt(
        customerName: String,
        totalAmount: Double,
        imageFileName: String,
        isInvoice: Boolean = false,
        paymentStatus: String = "Paid",
        clientTransactionId: String? = null
    ) {
        viewModelScope.launch {
            val branchId = getActiveBranchId()
            val userUid = getCurrentUserUid()
            val receipt = Receipt(
                customerName = customerName,
                totalAmount = totalAmount,
                imageFileName = imageFileName,
                isInvoice = isInvoice,
                paymentStatus = paymentStatus,
                branchId = branchId,
                originatingUserUid = userUid,
                clientTransactionId = clientTransactionId ?: ""
            )
            val map = mapOf(
                "customerName" to customerName,
                "totalAmount" to totalAmount,
                "imageFileName" to imageFileName,
                "isInvoice" to isInvoice,
                "paymentStatus" to paymentStatus,
                "timestamp" to receipt.timestamp,
                "branchId" to branchId,
                "originatingUserUid" to userUid,
                "clientTransactionId" to (clientTransactionId ?: "")
            )
            val outbox = com.example.data.sync.SyncOutboxRecord(
                branchId = branchId,
                entityType = "RECEIPT",
                entityId = (clientTransactionId ?: receipt.timestamp.toString()),
                operationType = "UPSERT",
                payloadJson = org.json.JSONObject(map).toString(),
                clientTransactionId = (clientTransactionId ?: ""),
                originatingUserUid = userUid
            )
            repository.insertReceiptAndOutbox(receipt, outbox)
        }
    }

    suspend fun updateReceiptSync(receipt: Receipt) {
        if (receipt.branchId.isBlank() || receipt.originatingUserUid.isBlank()) {
            android.util.Log.w("PharmacyViewModel", "Cannot update receipt ${receipt.id}: missing immutable branchId or originatingUserUid lineage.")
            return
        }

        val normalizedStatus = com.example.data.PaymentStatus.normalize(receipt.paymentStatus)
        val updatedReceipt = receipt.copy(paymentStatus = normalizedStatus)

        val map = mapOf(
            "id" to updatedReceipt.id,
            "customerName" to updatedReceipt.customerName,
            "totalAmount" to updatedReceipt.totalAmount,
            "imageFileName" to updatedReceipt.imageFileName,
            "isInvoice" to updatedReceipt.isInvoice,
            "paymentStatus" to updatedReceipt.paymentStatus,
            "timestamp" to updatedReceipt.timestamp,
            "branchId" to updatedReceipt.branchId,
            "originatingUserUid" to updatedReceipt.originatingUserUid,
            "clientTransactionId" to (updatedReceipt.clientTransactionId ?: "")
        )
        val outbox = com.example.data.sync.SyncOutboxRecord(
            branchId = updatedReceipt.branchId,
            entityType = "RECEIPT",
            entityId = updatedReceipt.id.toString(),
            operationType = "UPSERT",
            payloadJson = org.json.JSONObject(map).toString(),
            clientTransactionId = updatedReceipt.clientTransactionId ?: "",
            originatingUserUid = updatedReceipt.originatingUserUid
        )

        // Reconcile authoritative SaleTransaction if linked
        val clientTxId = updatedReceipt.clientTransactionId
        if (!clientTxId.isNullOrBlank()) {
            val saleTx = repository.getSaleTransactionByClientTransactionId(clientTxId)
            if (saleTx != null) {
                val updatedSaleTx = if (saleTx.paymentStatus != normalizedStatus) {
                    saleTx.copy(paymentStatus = normalizedStatus)
                } else {
                    saleTx
                }
                val txMap = mapOf(
                    "clientTransactionId" to updatedSaleTx.clientTransactionId,
                    "branchId" to updatedSaleTx.branchId,
                    "customerId" to (updatedSaleTx.customerId ?: 0),
                    "customerNameSnapshot" to updatedSaleTx.customerNameSnapshot,
                    "createdAt" to updatedSaleTx.createdAt,
                    "completedAt" to updatedSaleTx.completedAt,
                    "subtotal" to updatedSaleTx.subtotal,
                    "discountTotal" to updatedSaleTx.discountTotal,
                    "deliveryFee" to updatedSaleTx.deliveryFee,
                    "taxTotal" to updatedSaleTx.taxTotal,
                    "grandTotal" to updatedSaleTx.grandTotal,
                    "paymentMethod" to updatedSaleTx.paymentMethod,
                    "paymentStatus" to updatedSaleTx.paymentStatus,
                    "status" to updatedSaleTx.status,
                    "overrideReason" to (updatedSaleTx.overrideReason ?: ""),
                    "prescribingDoctor" to (updatedSaleTx.prescribingDoctor ?: ""),
                    "prescriptionRef" to (updatedSaleTx.prescriptionRef ?: ""),
                    "originatingUserUid" to updatedSaleTx.originatingUserUid
                )
                val saleOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = updatedSaleTx.branchId,
                    entityType = "SALE_TRANSACTION",
                    entityId = clientTxId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(txMap).toString(),
                    clientTransactionId = clientTxId,
                    originatingUserUid = updatedSaleTx.originatingUserUid
                )

                repository.executeInvoiceSettlementTransaction(
                    receipt = updatedReceipt,
                    saleTransaction = updatedSaleTx,
                    payment = null,
                    outboxRecords = listOf(outbox, saleOutbox)
                )
            } else {
                repository.updateReceiptAndOutbox(updatedReceipt, outbox)
            }
        } else {
            repository.updateReceiptAndOutbox(updatedReceipt, outbox)
        }
    }

    fun updateReceipt(receipt: Receipt) {
        viewModelScope.launch {
            updateReceiptSync(receipt)
        }
    }

    fun deleteReceipt(receipt: Receipt) {
        viewModelScope.launch {
            if (receipt.branchId.isBlank() || receipt.originatingUserUid.isBlank()) {
                android.util.Log.e("PharmacyViewModel", "Cannot delete receipt ${receipt.id}: missing lineage. Failing closed.")
                return@launch
            }
            val outbox = com.example.data.sync.SyncOutboxRecord(
                branchId = receipt.branchId,
                entityType = "RECEIPT",
                entityId = receipt.id.toString(),
                operationType = "DELETE",
                payloadJson = "{}",
                originatingUserUid = receipt.originatingUserUid
            )
            repository.deleteReceiptAndOutbox(receipt, outbox)
        }
    }

    // --- Customer Actions ---
    fun triggerImmediateSync() {
        generatePatientFirstAutomaticAlerts()
        try {
            _syncState.value = SyncState.Syncing
            val currentTime = System.currentTimeMillis()
            
            val currentUser = authRepository.getCurrentUser()
            val currentBranchId = _currentPharmacistBranchId.value
            
            viewModelScope.launch {
                try {
                    // Perform ping with a 3-second timeout to handle high latency / offline queuing
                    kotlinx.coroutines.withTimeoutOrNull(3000) {
                        try {
                            val devModel = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
                            val payload = mutableMapOf<String, Any>(
                                "deviceId" to deviceId,
                                "deviceModel" to devModel,
                                "aiContentEnabled" to true,
                                "carefluxAiEnabled" to true,
                                "lastActive" to currentTime
                            )
                            if (currentUser != null) {
                                payload["ownerUid"] = currentUser.uid
                                payload["ownerEmail"] = currentUser.email.orEmpty()
                                payload["ownerName"] = (currentUser.displayName ?: currentUser.email?.substringBefore("@") ?: "Staff Pharmacist")
                            }
                            if (!currentBranchId.isNullOrBlank()) {
                                payload["branchId"] = currentBranchId
                            }
                            repository.upsertRemoteDocument("device_configs", deviceId, payload)
                        } catch (e: Exception) {
                            // ignore and proceed
                        }
                    }
                    _syncState.value = SyncState.Synced
                    _lastSyncedTime.value = currentTime
                } catch (e: Exception) {
                    _syncState.value = SyncState.Synced
                }
            }

            val syncRequest = androidx.work.OneTimeWorkRequestBuilder<com.example.work.CloudSyncWorker>().build()
            androidx.work.WorkManager.getInstance(getApplication()).enqueueUniqueWork(
                "cloud_sync_immediate",
                androidx.work.ExistingWorkPolicy.KEEP,
                syncRequest
            )
        } catch (e: Exception) {
            e.printStackTrace()
            _syncState.value = SyncState.Error(e.localizedMessage ?: "Sync Error")
        }
    }

    fun isCustomerPhoneUnique(phone: String, excludeId: Int = 0): Boolean {
        val normalizedNew = phone.replace(Regex("[^+\\d]"), "")
        if (normalizedNew.isEmpty()) return true
        return customers.value.none { 
            it.id != excludeId && it.phoneNumber.replace(Regex("[^+\\d]"), "").equals(normalizedNew, ignoreCase = true)
        }
    }

    fun checkAndAutoSyncExternalPatientByPhone(phone: String, onSyncComplete: () -> Unit = {}) {
        val cleanPhone = phone.trim().replace("[^0-9]".toRegex(), "")
        if (cleanPhone.length < 10) {
            _externalLookupState.value = ExternalLookupStatus.Idle
            return
        }

        viewModelScope.launch {
            // Check if already exists locally
            val localCust = customers.value.find { 
                it.phoneNumber.trim().replace("[^0-9]".toRegex(), "") == cleanPhone 
            }
            if (localCust != null) {
                // Already exists locally, no need to sync externally
                _externalLookupState.value = ExternalLookupStatus.Idle
                return@launch
            }

            _externalLookupState.value = ExternalLookupStatus.InProgress(phone.trim())

            try {
                val qRes = repository.getRemoteDocumentsWhereEquals("customers", "phoneNumber", phone.trim())
                if (qRes.isFailure) {
                    _externalLookupState.value = ExternalLookupStatus.Unavailable("External registry lookup unavailable. Working offline.")
                    return@launch
                }
                val results = (qRes.getOrNull() ?: emptyList()).filter {
                    (it["syncedFromDevice"] as? String) != deviceId
                }

                if (results.isNotEmpty()) {
                    val targetCust = results.first()
                    val name = targetCust["name"] as? String ?: "Unknown Patient"
                    val pPhone = targetCust["phoneNumber"] as? String ?: phone
                    val email = targetCust["email"] as? String ?: ""
                    val notes = (targetCust["notes"] as? String ?: "") + " [Auto-imported from global registry]"
                    val age = (targetCust["age"] as? Long ?: 0L).toInt()
                    val gender = targetCust["gender"] as? String ?: ""
                    val state = targetCust["state"] as? String ?: ""
                    val lga = targetCust["lga"] as? String ?: ""
                    val city = targetCust["city"] as? String ?: ""

                    val activeBranch = getActiveBranchId()
                    val userUid = getCurrentUserUid()

                    val newCust = com.example.data.Customer(
                        name = name,
                        phoneNumber = pPhone,
                        email = email,
                        notes = notes,
                        age = age,
                        gender = gender,
                        state = state,
                        lga = lga,
                        city = city,
                        consentPrescriptionTracking = true,
                        consentSmsRefills = false,
                        consentCloudSync = true,
                        consentChannel = "Auto Handshake",
                        consentLastUpdated = System.currentTimeMillis(),
                        branchId = activeBranch,
                        originatingUserUid = userUid
                    )
                    val custMap = mapOf(
                        "name" to newCust.name,
                        "phoneNumber" to newCust.phoneNumber,
                        "email" to newCust.email,
                        "notes" to newCust.notes,
                        "age" to newCust.age,
                        "gender" to newCust.gender,
                        "state" to newCust.state,
                        "lga" to newCust.lga,
                        "city" to newCust.city,
                        "consentPrescriptionTracking" to newCust.consentPrescriptionTracking,
                        "consentSmsRefills" to newCust.consentSmsRefills,
                        "consentCloudSync" to newCust.consentCloudSync,
                        "consentChannel" to newCust.consentChannel,
                        "consentLastUpdated" to newCust.consentLastUpdated,
                        "branchId" to activeBranch,
                        "originatingUserUid" to userUid
                    )
                    val custOutbox = com.example.data.sync.SyncOutboxRecord(
                        branchId = activeBranch,
                        entityType = "CUSTOMER",
                        entityId = "0",
                        operationType = "UPSERT",
                        payloadJson = org.json.JSONObject(custMap).toString(),
                        originatingUserUid = userUid
                    )
                    val insertedId = repository.insertCustomerAndOutbox(newCust, custOutbox)
                    val resolvedLocalId = insertedId.toInt()

                    val targetId = targetCust["id"] as? String ?: ""

                    // Sync medications
                    val medRes = repository.getRemoteDocumentsWhereEquals("customer_medications", "globalCustomerDocId", targetId)
                    medRes.getOrNull()?.forEach { doc ->
                        val mName = doc["medicationName"] as? String ?: ""
                        val mDosage = doc["customDosage"] as? String ?: ""
                        val mCost = (doc["cost"] as? Number)?.toDouble() ?: 0.0
                        val mCycle = (doc["cycleDays"] as? Number)?.toInt() ?: 30
                        val mNext = (doc["nextRefillDate"] as? Number)?.toLong() ?: System.currentTimeMillis()

                        val newMed = com.example.data.CustomerMedication(
                            customerId = resolvedLocalId,
                            inventoryItemId = 0,
                            medicationName = mName,
                            customDosage = mDosage,
                            cost = mCost,
                            cycleDays = mCycle,
                            nextRefillDate = mNext,
                            branchId = activeBranch,
                            originatingUserUid = userUid
                        )
                        val medMap = mapOf(
                            "customerId" to newMed.customerId,
                            "inventoryItemId" to newMed.inventoryItemId,
                            "medicationName" to newMed.medicationName,
                            "customDosage" to newMed.customDosage,
                            "cost" to newMed.cost,
                            "cycleDays" to newMed.cycleDays,
                            "nextRefillDate" to newMed.nextRefillDate,
                            "branchId" to activeBranch,
                            "originatingUserUid" to userUid
                        )
                        val medOutbox = com.example.data.sync.SyncOutboxRecord(
                            branchId = activeBranch,
                            entityType = "CUSTOMER_MEDICATION",
                            entityId = "0",
                            operationType = "UPSERT",
                            payloadJson = org.json.JSONObject(medMap).toString(),
                            originatingUserUid = userUid
                        )
                        repository.insertCustomerMedicationAndOutbox(newMed, medOutbox)
                    }

                    // Sync interventions
                    val intRes = repository.getRemoteDocumentsWhereEquals("interventions", "globalCustomerDocId", targetId)
                    intRes.getOrNull()?.forEach { doc2 ->
                        val pres = doc2["presentation"] as? String ?: ""
                        val tRes = doc2["testResults"] as? String ?: ""
                        val rec = doc2["recommendation"] as? String ?: ""

                        val newInt = com.example.data.ClinicalIntervention(
                            customerId = resolvedLocalId,
                            presentation = pres,
                            testResults = tRes,
                            recommendation = rec,
                            currentStatus = doc2["currentStatus"] as? String ?: "Pending",
                            followUpDay3Sent = doc2["followUpDay3Sent"] as? Boolean ?: false,
                            followUpDay7Sent = doc2["followUpDay7Sent"] as? Boolean ?: false,
                            followUpDay14Sent = doc2["followUpDay14Sent"] as? Boolean ?: false,
                            dateAdded = (doc2["dateAdded"] as? Number)?.toLong() ?: System.currentTimeMillis(),
                            branchId = activeBranch,
                            originatingUserUid = userUid
                        )
                        val intMap = mapOf(
                            "customerId" to newInt.customerId,
                            "presentation" to newInt.presentation,
                            "testResults" to newInt.testResults,
                            "recommendation" to newInt.recommendation,
                            "currentStatus" to newInt.currentStatus,
                            "branchId" to activeBranch,
                            "originatingUserUid" to userUid
                        )
                        val intOutbox = com.example.data.sync.SyncOutboxRecord(
                            branchId = activeBranch,
                            entityType = "INTERVENTION",
                            entityId = "0",
                            operationType = "UPSERT",
                            payloadJson = org.json.JSONObject(intMap).toString(),
                            originatingUserUid = userUid
                        )
                        repository.insertClinicalInterventionAndOutbox(newInt, intOutbox)
                    }

                    _externalLookupState.value = ExternalLookupStatus.Found(results.size, name)
                    android.widget.Toast.makeText(
                        getApplication(),
                        "Global Network Registry Sync complete! Patient '$name' history successfully imported.",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    onSyncComplete()
                } else {
                    _externalLookupState.value = ExternalLookupStatus.NotFound(phone.trim())
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _externalLookupState.value = ExternalLookupStatus.Unavailable("External registry lookup unavailable. Working offline.")
            }
        }
    }

    fun addCustomer(
        name: String,
        phone: String,
        email: String = "",
        notes: String = "",
        age: Int = 0,
        gender: String = "",
        state: String = "",
        lga: String = "",
        city: String = "",
        consentPrescriptionTracking: Boolean = true,
        consentSmsRefills: Boolean = false,
        consentWhatsApp: Boolean = false,
        consentCloudSync: Boolean = false,
        consentChannel: String = "Verbal Consent",
        onComplete: ((Boolean, String) -> Unit)? = null
    ) {
        viewModelScope.launch {
            _patientMutationState.value = PatientMutationState.InProgress("Registering patient...")
            if (name.trim().isBlank()) {
                val err = "Error: Patient name cannot be blank."
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
                return@launch
            }
            if (phone.trim().isBlank()) {
                val err = "Error: Patient phone number cannot be blank."
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
                return@launch
            }
            if (!isCustomerPhoneUnique(phone)) {
                val err = "Error: A customer with phone number '$phone' already exists!"
                android.widget.Toast.makeText(
                    getApplication(),
                    err,
                    android.widget.Toast.LENGTH_LONG
                ).show()
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
                return@launch
            }
            val activeBranch = getActiveBranchId()
            val userUid = getCurrentUserUid()
            if (activeBranch.isBlank() || userUid.isBlank()) {
                val err = "Authorization failure: missing active branch lineage."
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
                return@launch
            }
            try {
                val newCust = Customer(
                    name = name.trim(),
                    phoneNumber = phone.trim(),
                    email = email.trim(),
                    notes = notes.trim(),
                    age = age,
                    gender = gender,
                    state = state.trim(),
                    lga = lga.trim(),
                    city = city.trim(),
                    consentPrescriptionTracking = consentPrescriptionTracking,
                    consentSmsRefills = consentSmsRefills,
                    consentWhatsApp = consentWhatsApp,
                    consentCloudSync = consentCloudSync,
                    consentChannel = consentChannel,
                    consentLastUpdated = System.currentTimeMillis(),
                    branchId = activeBranch,
                    originatingUserUid = userUid
                )
                val custMap = mapOf(
                    "name" to newCust.name,
                    "phoneNumber" to newCust.phoneNumber,
                    "email" to newCust.email,
                    "notes" to newCust.notes,
                    "age" to newCust.age,
                    "gender" to newCust.gender,
                    "state" to newCust.state,
                    "lga" to newCust.lga,
                    "city" to newCust.city,
                    "consentPrescriptionTracking" to newCust.consentPrescriptionTracking,
                    "consentSmsRefills" to newCust.consentSmsRefills,
                    "consentWhatsApp" to newCust.consentWhatsApp,
                    "consentCloudSync" to newCust.consentCloudSync,
                    "consentChannel" to newCust.consentChannel,
                    "consentLastUpdated" to newCust.consentLastUpdated,
                    "branchId" to newCust.branchId,
                    "originatingUserUid" to newCust.originatingUserUid
                )
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = newCust.branchId,
                    entityType = "CUSTOMER",
                    entityId = "0",
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(custMap).toString(),
                    originatingUserUid = newCust.originatingUserUid
                )
                val insertedId = repository.insertCustomerAndOutbox(newCust, outboxRecord)
                val finalCust = newCust.copy(id = insertedId.toInt())
                _patientMutationState.value = PatientMutationState.Success("Patient registered successfully.")
                onComplete?.invoke(true, "Patient registered successfully.")

                parseCustomerNotesForAlerts(finalCust)
                syncCustomerToBranch(finalCust)
                triggerImmediateSync()
            } catch (e: Exception) {
                val err = "Failed to register patient: ${e.message ?: "Unknown error"}"
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
            }
        }
    }

    fun updateCustomer(customer: Customer, onComplete: ((Boolean, String) -> Unit)? = null) {
        viewModelScope.launch { 
            _patientMutationState.value = PatientMutationState.InProgress("Updating patient profile...")
            if (customer.name.trim().isBlank()) {
                val err = "Patient name cannot be blank."
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
                return@launch
            }
            if (!isCustomerPhoneUnique(customer.phoneNumber, customer.id)) {
                val msg = "Error: Another customer is already registered with phone number '${customer.phoneNumber}'!"
                android.widget.Toast.makeText(
                    getApplication(),
                    msg,
                    android.widget.Toast.LENGTH_LONG
                ).show()
                _patientMutationState.value = PatientMutationState.Failure(msg)
                onComplete?.invoke(false, msg)
                return@launch
            }
            if (customer.branchId.isBlank() || customer.originatingUserUid.isBlank()) {
                val err = "Cannot update record missing branch lineage"
                android.util.Log.w("PharmacyViewModel", "Cannot update customer ${customer.id}: missing immutable branchId or originatingUserUid lineage.")
                android.widget.Toast.makeText(getApplication(), err, android.widget.Toast.LENGTH_LONG).show()
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
                return@launch
            }
            try {
                val custBranchId = customer.branchId
                val userUid = customer.originatingUserUid
                val custMap = mapOf(
                    "id" to customer.id,
                    "name" to customer.name,
                    "phoneNumber" to customer.phoneNumber,
                    "email" to customer.email,
                    "notes" to customer.notes,
                    "age" to customer.age,
                    "gender" to customer.gender,
                    "state" to customer.state,
                    "lga" to customer.lga,
                    "city" to customer.city,
                    "consentPrescriptionTracking" to customer.consentPrescriptionTracking,
                    "consentSmsRefills" to customer.consentSmsRefills,
                    "consentWhatsApp" to customer.consentWhatsApp,
                    "consentCloudSync" to customer.consentCloudSync,
                    "consentChannel" to customer.consentChannel,
                    "consentLastUpdated" to customer.consentLastUpdated,
                    "branchId" to custBranchId,
                    "originatingUserUid" to userUid
                )
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = custBranchId,
                    entityType = "CUSTOMER",
                    entityId = customer.id.toString(),
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(custMap).toString(),
                    originatingUserUid = userUid
                )
                repository.updateCustomerAndOutbox(customer, outboxRecord) 
                _patientMutationState.value = PatientMutationState.Success("Patient updated successfully.")
                onComplete?.invoke(true, "Patient updated successfully.")

                parseCustomerNotesForAlerts(customer)
                syncCustomerToBranch(customer)
                triggerImmediateSync()
            } catch (e: Exception) {
                val err = "Failed to update patient: ${e.message ?: "Unknown error"}"
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
            }
        }
    }
    
    fun deleteCustomer(customer: Customer, onComplete: ((Boolean, String) -> Unit)? = null) {
        viewModelScope.launch { 
            _patientMutationState.value = PatientMutationState.InProgress("Deleting patient...")
            if (customer.branchId.isBlank() || customer.originatingUserUid.isBlank()) {
                val err = "Cannot delete customer ${customer.id}: missing lineage. Failing closed."
                android.util.Log.e("PharmacyViewModel", err)
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
                return@launch
            }
            try {
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = customer.branchId,
                    entityType = "CUSTOMER",
                    entityId = customer.id.toString(),
                    operationType = "DELETE",
                    payloadJson = "{}",
                    originatingUserUid = customer.originatingUserUid
                )
                repository.deleteCustomerAndOutbox(customer, outboxRecord)
                // Cleanup orphans since no ForeignKeys cascade
                customerMedications.value.filter { it.customerId == customer.id }.forEach { med ->
                    if (med.branchId.isNotBlank() && med.originatingUserUid.isNotBlank()) {
                        val medOutbox = com.example.data.sync.SyncOutboxRecord(
                            branchId = med.branchId,
                            entityType = "CUSTOMER_MEDICATION",
                            entityId = med.id.toString(),
                            operationType = "DELETE",
                            payloadJson = "{}",
                            originatingUserUid = med.originatingUserUid
                        )
                        repository.deleteCustomerMedicationAndOutbox(med, medOutbox)
                    }
                }
                clinicalInterventions.value.filter { it.customerId == customer.id }.forEach { inter ->
                    if (inter.branchId.isNotBlank() && inter.originatingUserUid.isNotBlank()) {
                        val interOutbox = com.example.data.sync.SyncOutboxRecord(
                            branchId = inter.branchId,
                            entityType = "INTERVENTION",
                            entityId = inter.id.toString(),
                            operationType = "DELETE",
                            payloadJson = "{}",
                            originatingUserUid = inter.originatingUserUid
                        )
                        repository.deleteClinicalInterventionAndOutbox(inter, interOutbox)
                    }
                }
                _patientMutationState.value = PatientMutationState.Success("Patient deleted successfully.")
                onComplete?.invoke(true, "Patient deleted successfully.")
                triggerImmediateSync()
            } catch (e: Exception) {
                val err = "Failed to delete patient: ${e.message ?: "Unknown error"}"
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
            }
        }
    }
    
    fun addCustomerMedication(
        customerId: Int,
        invItemId: Int,
        medName: String,
        customDosage: String,
        cost: Double,
        cycleDays: Int,
        nextRefill: Long,
        dateAdded: Long = System.currentTimeMillis(),
        onComplete: ((Boolean, String) -> Unit)? = null
    ) {
        viewModelScope.launch {
            _patientMutationState.value = PatientMutationState.InProgress("Adding medication to patient profile...")
            if (medName.trim().isBlank()) {
                val err = "Medication name cannot be blank."
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
                return@launch
            }
            if (customerId <= 0) {
                val err = "Invalid patient ID for medication."
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
                return@launch
            }
            val medBranchId = getActiveBranchId()
            val userUid = getCurrentUserUid()
            if (medBranchId.isBlank() || userUid.isBlank()) {
                val err = "Authorization failure: missing branch lineage."
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
                return@launch
            }
            try {
                var finalName = medName.trim()
                if (invItemId > 0) {
                    val invItem = inventoryItems.value.find { it.id == invItemId }
                    if (invItem != null) {
                        val stockDosage = invItem.dosage.trim()
                        if (stockDosage.isNotBlank() && !stockDosage.equals("N/A", ignoreCase = true) && !finalName.contains(stockDosage, ignoreCase = true)) {
                            finalName = "$finalName $stockDosage"
                        }
                    }
                }
                val med = CustomerMedication(
                    customerId = customerId,
                    inventoryItemId = invItemId,
                    medicationName = finalName,
                    customDosage = customDosage,
                    cost = cost,
                    cycleDays = cycleDays,
                    nextRefillDate = nextRefill,
                    dateAdded = dateAdded,
                    branchId = medBranchId,
                    originatingUserUid = userUid
                )
                val medMap = mapOf(
                    "customerId" to med.customerId,
                    "inventoryItemId" to med.inventoryItemId,
                    "medicationName" to med.medicationName,
                    "customDosage" to med.customDosage,
                    "cost" to med.cost,
                    "cycleDays" to med.cycleDays,
                    "nextRefillDate" to med.nextRefillDate,
                    "branchId" to medBranchId,
                    "originatingUserUid" to userUid
                )
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = medBranchId,
                    entityType = "CUSTOMER_MEDICATION",
                    entityId = "0",
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(medMap).toString(),
                    originatingUserUid = userUid
                )
                val insertedId = repository.insertCustomerMedicationAndOutbox(med, outboxRecord)
                syncCustomerMedicationToBranch(med.copy(id = insertedId.toInt()))
                _patientMutationState.value = PatientMutationState.Success("Medication added successfully.")
                onComplete?.invoke(true, "Medication added successfully.")
                triggerImmediateSync()
            } catch (e: Exception) {
                val err = "Failed to add medication: ${e.message ?: "Unknown error"}"
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
            }
        }
    }
    
    fun updateCustomerMedication(
        med: CustomerMedication,
        onComplete: ((Boolean, String) -> Unit)? = null
    ) {
        viewModelScope.launch { 
            _patientMutationState.value = PatientMutationState.InProgress("Updating medication...")
            if (med.branchId.isBlank() || med.originatingUserUid.isBlank()) {
                val err = "Cannot update medication ${med.id}: missing branch lineage."
                android.util.Log.w("PharmacyViewModel", err)
                android.widget.Toast.makeText(getApplication(), "Cannot update record missing branch lineage", android.widget.Toast.LENGTH_LONG).show()
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
                return@launch
            }
            try {
                val medBranchId = med.branchId
                val userUid = med.originatingUserUid
                val medMap = mapOf(
                    "id" to med.id,
                    "customerId" to med.customerId,
                    "inventoryItemId" to med.inventoryItemId,
                    "medicationName" to med.medicationName,
                    "customDosage" to med.customDosage,
                    "cost" to med.cost,
                    "cycleDays" to med.cycleDays,
                    "nextRefillDate" to med.nextRefillDate,
                    "branchId" to medBranchId,
                    "originatingUserUid" to userUid
                )
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = medBranchId,
                    entityType = "CUSTOMER_MEDICATION",
                    entityId = med.id.toString(),
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(medMap).toString(),
                    originatingUserUid = userUid
                )
                repository.updateCustomerMedicationAndOutbox(med, outboxRecord) 
                syncCustomerMedicationToBranch(med)
                _patientMutationState.value = PatientMutationState.Success("Medication updated successfully.")
                onComplete?.invoke(true, "Medication updated successfully.")
                triggerImmediateSync()
            } catch (e: Exception) {
                val err = "Failed to update medication: ${e.message ?: "Unknown error"}"
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
            }
        }
    }

    fun deleteCustomerMedication(
        med: CustomerMedication,
        onComplete: ((Boolean, String) -> Unit)? = null
    ) {
        viewModelScope.launch { 
            _patientMutationState.value = PatientMutationState.InProgress("Removing medication...")
            if (med.branchId.isBlank() || med.originatingUserUid.isBlank()) {
                val err = "Cannot delete medication ${med.id}: missing lineage. Failing closed."
                android.util.Log.e("PharmacyViewModel", err)
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
                return@launch
            }
            try {
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = med.branchId,
                    entityType = "CUSTOMER_MEDICATION",
                    entityId = med.id.toString(),
                    operationType = "DELETE",
                    payloadJson = "{}",
                    originatingUserUid = med.originatingUserUid
                )
                repository.deleteCustomerMedicationAndOutbox(med, outboxRecord)
                _patientMutationState.value = PatientMutationState.Success("Medication removed successfully.")
                onComplete?.invoke(true, "Medication removed successfully.")
                triggerImmediateSync()
            } catch (e: Exception) {
                val err = "Failed to delete medication: ${e.message ?: "Unknown error"}"
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
            }
        }
    }

    // --- Clinical Intervention Actions ---
    fun addClinicalIntervention(
        customerId: Int,
        presentation: String,
        testResults: String,
        recommendation: String,
        onComplete: ((Boolean, String) -> Unit)? = null
    ) {
        viewModelScope.launch {
            _patientMutationState.value = PatientMutationState.InProgress("Documenting clinical intervention...")
            if (presentation.trim().isBlank()) {
                val err = "Error: Clinical presentation cannot be blank."
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
                return@launch
            }
            if (customerId <= 0) {
                val err = "Error: Invalid patient ID for intervention."
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
                return@launch
            }
            val interBranchId = getActiveBranchId()
            val userUid = getCurrentUserUid()
            if (interBranchId.isBlank() || userUid.isBlank()) {
                val err = "Authorization failure: missing branch lineage."
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
                return@launch
            }
            try {
                val inter = ClinicalIntervention(
                    customerId = customerId,
                    presentation = presentation.trim(),
                    testResults = testResults.trim(),
                    recommendation = recommendation.trim(),
                    branchId = interBranchId,
                    originatingUserUid = userUid
                )
                val interMap = mapOf(
                    "customerId" to inter.customerId,
                    "presentation" to inter.presentation,
                    "testResults" to inter.testResults,
                    "recommendation" to inter.recommendation,
                    "currentStatus" to inter.currentStatus,
                    "branchId" to interBranchId,
                    "originatingUserUid" to userUid
                )
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = interBranchId,
                    entityType = "INTERVENTION",
                    entityId = "0",
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(interMap).toString(),
                    originatingUserUid = userUid
                )
                val insertedId = repository.insertClinicalInterventionAndOutbox(inter, outboxRecord)
                val finalInter = inter.copy(id = insertedId.toInt())
                syncClinicalInterventionToBranch(finalInter)

                // Automate follow-up reminders for Day 3, 7, and 14
                val customer = repository.getCustomerById(customerId)
                if (customer != null) {
                    val sdf = java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.getDefault())
                    val nowL = System.currentTimeMillis()
                    
                    val day3 = nowL + (3L * 24 * 60 * 60 * 1000)
                    val day7 = nowL + (7L * 24 * 60 * 60 * 1000)
                    val day14 = nowL + (14L * 24 * 60 * 60 * 1000)

                    val alert3 = CustomerAlert(
                        customerName = customer.name,
                        phoneNumber = customer.phoneNumber,
                        medicationName = "Clinical Follow-up (Day 3)",
                        alertType = "Check-in",
                        status = "Pending",
                        scheduledTime = sdf.format(java.util.Date(day3))
                    )
                    val alert7 = CustomerAlert(
                        customerName = customer.name,
                        phoneNumber = customer.phoneNumber,
                        medicationName = "Clinical Follow-up (Day 7)",
                        alertType = "Check-in",
                        status = "Pending",
                        scheduledTime = sdf.format(java.util.Date(day7))
                    )
                    val alert14 = CustomerAlert(
                        customerName = customer.name,
                        phoneNumber = customer.phoneNumber,
                        medicationName = "Clinical Follow-up (Day 14)",
                        alertType = "Check-in",
                        status = "Pending",
                        scheduledTime = sdf.format(java.util.Date(day14))
                    )

                    repository.insertCustomerAlert(alert3)
                    repository.insertCustomerAlert(alert7)
                    repository.insertCustomerAlert(alert14)
                }

                _patientMutationState.value = PatientMutationState.Success("Clinical intervention documented successfully.")
                onComplete?.invoke(true, "Clinical intervention documented successfully.")
                triggerImmediateSync()
            } catch (e: Exception) {
                val err = "Failed to document clinical intervention: ${e.message ?: "Unknown error"}"
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
            }
        }
    }

    fun updateClinicalInterventionStatus(
        intervention: ClinicalIntervention,
        newStatus: String,
        onComplete: ((Boolean, String) -> Unit)? = null
    ) {
        viewModelScope.launch {
            _patientMutationState.value = PatientMutationState.InProgress("Updating intervention status...")
            if (intervention.branchId.isBlank() || intervention.originatingUserUid.isBlank()) {
                val err = "Cannot update intervention ${intervention.id}: missing immutable branchId or originatingUserUid lineage."
                android.util.Log.w("PharmacyViewModel", err)
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
                return@launch
            }
            try {
                val updated = intervention.copy(currentStatus = newStatus)
                val interMap = mapOf(
                    "id" to updated.id,
                    "customerId" to updated.customerId,
                    "presentation" to updated.presentation,
                    "testResults" to updated.testResults,
                    "recommendation" to updated.recommendation,
                    "currentStatus" to updated.currentStatus,
                    "branchId" to updated.branchId,
                    "originatingUserUid" to updated.originatingUserUid
                )
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = updated.branchId,
                    entityType = "INTERVENTION",
                    entityId = updated.id.toString(),
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(interMap).toString(),
                    originatingUserUid = updated.originatingUserUid
                )
                repository.updateClinicalInterventionAndOutbox(updated, outboxRecord)
                syncClinicalInterventionToBranch(updated)
                _patientMutationState.value = PatientMutationState.Success("Intervention status updated.")
                onComplete?.invoke(true, "Intervention status updated.")
                triggerImmediateSync()
            } catch (e: Exception) {
                val err = "Failed to update intervention: ${e.message ?: "Unknown error"}"
                _patientMutationState.value = PatientMutationState.Failure(err)
                onComplete?.invoke(false, err)
            }
        }
    }

    fun saveTriageToDossier(
        customerName: String,
        customerPhone: String,
        customerId: Int?, // if null, create new customer
        conditionName: String,
        checkedSymptoms: String,
        recommendedMed: String,
        followUpDays: Int,
        onFinished: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val finalCustomerId: Int
                val activeBranch = getActiveBranchId()
                val userUid = getCurrentUserUid()

                if (customerId == null || customerId == 0) {
                    // Create new customer
                    val finalPhone = customerPhone.trim()
                    val normalizedNew = finalPhone.replace(Regex("[^+\\d]"), "")
                    val existingCust = customers.value.find { 
                        it.phoneNumber.replace(Regex("[^+\\d]"), "").equals(normalizedNew, ignoreCase = true)
                    }
                    if (existingCust != null) {
                        finalCustomerId = existingCust.id
                    } else {
                        val newCust = Customer(
                            name = customerName.trim(),
                            phoneNumber = finalPhone,
                            email = "",
                            notes = "Triage Patient: $conditionName",
                            age = 0,
                            gender = "",
                            state = "",
                            lga = "",
                            city = "",
                            consentPrescriptionTracking = true,
                            consentSmsRefills = true, // Opt-in for triage follow-ups
                            consentCloudSync = true,
                            consentChannel = "Verbal Consent",
                            consentLastUpdated = System.currentTimeMillis(),
                            branchId = activeBranch,
                            originatingUserUid = userUid
                        )
                        val custMap = mapOf(
                            "name" to newCust.name,
                            "phoneNumber" to newCust.phoneNumber,
                            "email" to newCust.email,
                            "notes" to newCust.notes,
                            "age" to newCust.age,
                            "gender" to newCust.gender,
                            "state" to newCust.state,
                            "lga" to newCust.lga,
                            "city" to newCust.city,
                            "consentPrescriptionTracking" to newCust.consentPrescriptionTracking,
                            "consentSmsRefills" to newCust.consentSmsRefills,
                            "consentCloudSync" to newCust.consentCloudSync,
                            "consentChannel" to newCust.consentChannel,
                            "consentLastUpdated" to newCust.consentLastUpdated,
                            "branchId" to activeBranch,
                            "originatingUserUid" to userUid
                        )
                        val custOutbox = com.example.data.sync.SyncOutboxRecord(
                            branchId = activeBranch,
                            entityType = "CUSTOMER",
                            entityId = "0",
                            operationType = "UPSERT",
                            payloadJson = org.json.JSONObject(custMap).toString(),
                            originatingUserUid = userUid
                        )
                        val insertedId = repository.insertCustomerAndOutbox(newCust, custOutbox).toInt()
                        finalCustomerId = insertedId
                        syncCustomerToBranch(newCust.copy(id = insertedId))
                    }
                } else {
                    finalCustomerId = customerId
                }

                // Create Clinical Intervention
                val inter = ClinicalIntervention(
                    customerId = finalCustomerId,
                    presentation = "Triage: $conditionName",
                    testResults = checkedSymptoms,
                    recommendation = "Recommended Care Plan: $recommendedMed. Follow-up scheduled in $followUpDays days.",
                    branchId = activeBranch,
                    originatingUserUid = userUid
                )
                val interMap = mapOf(
                    "customerId" to inter.customerId,
                    "presentation" to inter.presentation,
                    "testResults" to inter.testResults,
                    "recommendation" to inter.recommendation,
                    "currentStatus" to inter.currentStatus,
                    "branchId" to activeBranch,
                    "originatingUserUid" to userUid
                )
                val interOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = activeBranch,
                    entityType = "INTERVENTION",
                    entityId = "0",
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(interMap).toString(),
                    originatingUserUid = userUid
                )
                val insertedInterId = repository.insertClinicalInterventionAndOutbox(inter, interOutbox).toInt()
                syncClinicalInterventionToBranch(inter.copy(id = insertedInterId))

                // Create Customer Medication (Follow-up Schedule)
                if (recommendedMed.isNotBlank()) {
                    val nextRefill = System.currentTimeMillis() + (followUpDays * 24L * 60 * 60 * 1000)
                    val med = CustomerMedication(
                        customerId = finalCustomerId,
                        inventoryItemId = 0,
                        medicationName = recommendedMed,
                        customDosage = "As directed by pharmacist",
                        cost = 0.0,
                        cycleDays = followUpDays,
                        nextRefillDate = nextRefill,
                        branchId = activeBranch,
                        originatingUserUid = userUid
                    )
                    val medMap = mapOf(
                        "customerId" to med.customerId,
                        "inventoryItemId" to med.inventoryItemId,
                        "medicationName" to med.medicationName,
                        "customDosage" to med.customDosage,
                        "cost" to med.cost,
                        "cycleDays" to med.cycleDays,
                        "nextRefillDate" to med.nextRefillDate,
                        "branchId" to activeBranch,
                        "originatingUserUid" to userUid
                    )
                    val medOutbox = com.example.data.sync.SyncOutboxRecord(
                        branchId = activeBranch,
                        entityType = "CUSTOMER_MEDICATION",
                        entityId = "0",
                        operationType = "UPSERT",
                        payloadJson = org.json.JSONObject(medMap).toString(),
                        originatingUserUid = userUid
                    )
                    val insertedMedId = repository.insertCustomerMedicationAndOutbox(med, medOutbox).toInt()
                    syncCustomerMedicationToBranch(med.copy(id = insertedMedId))
                }

                // Also automate follow-up alerts
                val customer = repository.getCustomerById(finalCustomerId)
                if (customer != null) {
                    val sdf = java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.getDefault())
                    val followUpTime = System.currentTimeMillis() + (followUpDays * 24L * 60 * 60 * 1000)
                    val alert = CustomerAlert(
                        customerName = customer.name,
                        phoneNumber = customer.phoneNumber,
                        medicationName = "Clinical Follow-up ($conditionName)",
                        alertType = "Check-in",
                        status = "Pending",
                        scheduledTime = sdf.format(java.util.Date(followUpTime))
                    )
                    repository.insertCustomerAlert(alert)
                }

                triggerImmediateSync()
                onFinished(true, "Successfully saved triage outcome and scheduled follow-up for $customerName!")
            } catch (e: Exception) {
                e.printStackTrace()
                onFinished(false, "Failed to save dossier: ${e.localizedMessage}")
            }
        }
    }

    suspend fun getOrCreateCustomerForTriage(
        customerName: String,
        customerPhone: String,
        conditionName: String
    ): Customer {
        val activeBranch = getActiveBranchId()
        val userUid = getCurrentUserUid()
        val finalPhone = customerPhone.trim()
        val normalizedNew = finalPhone.replace(Regex("[^+\\d]"), "")

        val existingCust = customers.value.find {
            it.phoneNumber.replace(Regex("[^+\\d]"), "").equals(normalizedNew, ignoreCase = true)
        }
        if (existingCust != null && existingCust.id > 0) {
            val existingBranch = repository.getCustomerBranchDirect(existingCust.id, activeBranch)
            if (existingBranch == null) {
                val customerBranch = CustomerBranch(
                    customerId = existingCust.id,
                    branchId = activeBranch,
                    originatingUserUid = getCurrentUserUid()
                )
                repository.insertCustomerBranch(customerBranch)
            }
            return existingCust
        }

        val newCust = Customer(
            name = customerName.trim(),
            phoneNumber = finalPhone,
            email = "",
            notes = "Triage Patient: $conditionName",
            age = 0,
            gender = "",
            state = "",
            lga = "",
            city = "",
            consentPrescriptionTracking = true,
            consentSmsRefills = true,
            consentCloudSync = true,
            consentChannel = "Verbal Consent",
            consentLastUpdated = System.currentTimeMillis(),
            branchId = activeBranch,
            originatingUserUid = userUid
        )
        val custMap = mapOf(
            "name" to newCust.name,
            "phoneNumber" to newCust.phoneNumber,
            "email" to newCust.email,
            "notes" to newCust.notes,
            "age" to newCust.age,
            "gender" to newCust.gender,
            "state" to newCust.state,
            "lga" to newCust.lga,
            "city" to newCust.city,
            "consentPrescriptionTracking" to newCust.consentPrescriptionTracking,
            "consentSmsRefills" to newCust.consentSmsRefills,
            "consentCloudSync" to newCust.consentCloudSync,
            "consentChannel" to newCust.consentChannel,
            "consentLastUpdated" to newCust.consentLastUpdated,
            "branchId" to activeBranch,
            "originatingUserUid" to userUid
        )
        val custOutbox = com.example.data.sync.SyncOutboxRecord(
            branchId = activeBranch,
            entityType = "CUSTOMER",
            entityId = "0",
            operationType = "UPSERT",
            payloadJson = org.json.JSONObject(custMap).toString(),
            originatingUserUid = userUid
        )
        val insertedId = repository.insertCustomerAndOutbox(newCust, custOutbox).toInt()
        val persistedCust = newCust.copy(id = insertedId)

        val existingBranch = repository.getCustomerBranchDirect(insertedId, activeBranch)
        if (existingBranch == null) {
            val customerBranch = CustomerBranch(
                customerId = insertedId,
                branchId = activeBranch,
                originatingUserUid = getCurrentUserUid()
            )
            repository.insertCustomerBranch(customerBranch)
        }

        syncCustomerToBranch(persistedCust)
        return persistedCust
    }

    fun persistTriageEncounter(
        encounter: TriageEncounter,
        customerName: String,
        conditionName: String,
        checkedSymptoms: String,
        recommendedMed: String,
        followUpDays: Int,
        onFinished: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val activeBranch = getActiveBranchId()
                val userUid = getCurrentUserUid()

                val patientId = encounter.patientId ?: throw IllegalArgumentException("Valid patient ID is required")
                if (patientId <= 0) throw IllegalArgumentException("Valid patient ID is required")

                // 1. Verify and ensure Customer exists and CustomerBranch exists for branch isolation
                val customer = repository.getCustomerById(patientId)
                    ?: throw IllegalStateException("Patient ID $patientId does not exist in local database")
                val existingBranch = repository.getCustomerBranchDirect(patientId, activeBranch)
                if (existingBranch == null) {
                    val customerBranch = CustomerBranch(
                        customerId = patientId,
                        branchId = activeBranch,
                        originatingUserUid = userUid
                    )
                    repository.insertCustomerBranch(customerBranch)
                }

                // 2. Validate encounter contract
                if (!encounter.isValid()) {
                    val errors = encounter.validationErrors().joinToString(", ")
                    onFinished(false, "Encounter validation failed: $errors")
                    return@launch
                }

                // 3. Persist canonical TriageEncounter record via transaction + outbox
                val clientTxId = if (encounter.clientTransactionId.isNotBlank()) {
                    encounter.clientTransactionId
                } else {
                    "triage_tx_${encounter.encounterId}_${System.currentTimeMillis()}"
                }
                val encounterPayloadMap = mapOf(
                    "encounterId" to encounter.encounterId,
                    "patientId" to encounter.patientId,
                    "branchId" to activeBranch,
                    "pharmacistUid" to userUid,
                    "protocolId" to encounter.protocolId,
                    "protocolVersion" to encounter.protocolVersion,
                    "protocolLastModifiedTimestamp" to encounter.protocolLastModifiedTimestamp,
                    "startedAt" to encounter.startedAt,
                    "completedAt" to (encounter.completedAt ?: System.currentTimeMillis()),
                    "disposition" to encounter.disposition?.name,
                    "redFlagTriggered" to encounter.redFlagTriggered,
                    "findingsJson" to encounter.findingsJson,
                    "pharmacistNotes" to encounter.pharmacistNotes,
                    "clientTransactionId" to clientTxId,
                    "dateAdded" to (if (encounter.dateAdded > 0) encounter.dateAdded else System.currentTimeMillis()),
                    "syncStatus" to "LOCAL_QUEUED"
                )
                val encounterOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = activeBranch,
                    entityType = "TRIAGE_ENCOUNTER",
                    entityId = encounter.encounterId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(encounterPayloadMap).toString(),
                    originatingUserUid = userUid,
                    clientTransactionId = clientTxId
                )
                repository.executeTriageEncounterTransaction(
                    encounter = encounter.copy(
                        branchId = activeBranch,
                        pharmacistUid = userUid,
                        clientTransactionId = clientTxId,
                        syncStatus = "LOCAL_QUEUED"
                    ),
                    branchId = activeBranch,
                    userUid = userUid,
                    clientTransactionId = clientTxId,
                    outboxRecord = encounterOutbox
                )

                // 4. Dossier persistence (ClinicalIntervention, CustomerMedication, CustomerAlert)
                val inter = ClinicalIntervention(
                    customerId = patientId,
                    presentation = "Triage: $conditionName",
                    testResults = checkedSymptoms,
                    recommendation = "Disposition: ${encounter.disposition?.label ?: "Clinical Review"}. Recommended Care: ${recommendedMed.ifBlank { "Standard care plan" }}. Follow-up in $followUpDays days.",
                    branchId = activeBranch,
                    originatingUserUid = userUid
                )
                val interMap = mapOf(
                    "customerId" to inter.customerId,
                    "presentation" to inter.presentation,
                    "testResults" to inter.testResults,
                    "recommendation" to inter.recommendation,
                    "currentStatus" to inter.currentStatus,
                    "branchId" to activeBranch,
                    "originatingUserUid" to userUid
                )
                val interOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = activeBranch,
                    entityType = "INTERVENTION",
                    entityId = "0",
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(interMap).toString(),
                    originatingUserUid = userUid
                )
                val insertedInterId = repository.insertClinicalInterventionAndOutbox(inter, interOutbox).toInt()
                syncClinicalInterventionToBranch(inter.copy(id = insertedInterId))

                if (recommendedMed.isNotBlank()) {
                    val nextRefill = System.currentTimeMillis() + (followUpDays * 24L * 60 * 60 * 1000)
                    val med = CustomerMedication(
                        customerId = patientId,
                        inventoryItemId = 0,
                        medicationName = recommendedMed,
                        customDosage = "As directed by pharmacist",
                        cost = 0.0,
                        cycleDays = followUpDays,
                        nextRefillDate = nextRefill,
                        branchId = activeBranch,
                        originatingUserUid = userUid
                    )
                    val medMap = mapOf(
                        "customerId" to med.customerId,
                        "inventoryItemId" to med.inventoryItemId,
                        "medicationName" to med.medicationName,
                        "customDosage" to med.customDosage,
                        "cost" to med.cost,
                        "cycleDays" to med.cycleDays,
                        "nextRefillDate" to med.nextRefillDate,
                        "branchId" to activeBranch,
                        "originatingUserUid" to userUid
                    )
                    val medOutbox = com.example.data.sync.SyncOutboxRecord(
                        branchId = activeBranch,
                        entityType = "CUSTOMER_MEDICATION",
                        entityId = "0",
                        operationType = "UPSERT",
                        payloadJson = org.json.JSONObject(medMap).toString(),
                        originatingUserUid = userUid
                    )
                    val insertedMedId = repository.insertCustomerMedicationAndOutbox(med, medOutbox).toInt()
                    syncCustomerMedicationToBranch(med.copy(id = insertedMedId))
                }

                val sdf = java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.getDefault())
                val followUpTime = System.currentTimeMillis() + (followUpDays * 24L * 60 * 60 * 1000)
                val alert = CustomerAlert(
                    customerName = customer.name,
                    phoneNumber = customer.phoneNumber,
                    medicationName = "Clinical Triage Follow-up ($conditionName)",
                    alertType = "Check-in",
                    status = "Pending",
                    scheduledTime = sdf.format(java.util.Date(followUpTime))
                )
                repository.insertCustomerAlert(alert)

                triggerImmediateSync()
                onFinished(true, "Triage encounter and clinical assessment saved locally and queued for branch synchronization.")
            } catch (e: Exception) {
                e.printStackTrace()
                onFinished(false, "Failed to persist encounter: ${e.localizedMessage}")
            }
        }
    }

    fun generateAndSendFollowUp(intervention: ClinicalIntervention, customer: Customer, context: Context) {
        viewModelScope.launch {
            // First we notify the user we are generating the message
            withContext(Dispatchers.Main) {
                Toast.makeText(context, "Drafting automated follow-up via Gemini...", Toast.LENGTH_SHORT).show()
            }

            try {
                val apiKey = getApiKey()
                
                val instruction = "You are a professional, empathetic pharmacist assistant. Draft a short, warm, and professional WhatsApp follow-up message to a patient. Just output the message itself without any preamble."
                
                val promptText = """
                The patient's name is ${customer.name}.
                Symptom/Presentation: ${intervention.presentation}.
                Recommendations given: ${intervention.recommendation}.
                Test Result (if any): ${intervention.testResults}.
                Check in on them to see how their symptoms are doing and if the recommendation is helping.
                """.trimIndent()
                
                val request = GenerateContentRequest(
                    systemInstruction = Content(listOf(Part(instruction))),
                    contents = listOf(Content(listOf(Part(promptText))))
                )
                
                val response = RetrofitClient.service.generateContent(apiKey, request)
                val generatedMsg = response.candidates.firstOrNull()?.content?.parts?.firstOrNull()?.text ?: "Could not generate message at this time."
                
                // Switch back to Main for starting intent
                withContext(Dispatchers.Main) {
                    val encodedMsg = Uri.encode(generatedMsg.trim())
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        data = Uri.parse("https://api.whatsapp.com/send?phone=${customer.phoneNumber}&text=$encodedMsg")
                    }
                    try {
                        context.startActivity(intent)
                        // Wait, don't update status until successful?
                        // Let's assume after drafting, they might be feeling better or we update status manually in the UI
                    } catch (e: Exception) {
                        Toast.makeText(context, "WhatsApp not installed.", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (e is retrofit2.HttpException && e.code() == 429) {
                        val fallbackMsg = "Hi ${customer.name}, checking in regarding your ${intervention.presentation}. Let me know if you need any further assistance!"
                        val encodedMsg = Uri.encode(fallbackMsg)
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            data = Uri.parse("https://api.whatsapp.com/send?phone=${customer.phoneNumber}&text=$encodedMsg")
                        }
                        try {
                            context.startActivity(intent)
                        } catch (ex: Exception) {
                            Toast.makeText(context, "WhatsApp not installed.", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        Toast.makeText(context, "Error drafting: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun loadTemplates() {
        val json = prefs.getString("templates", "[]") ?: "[]"
        val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
        val type = Types.newParameterizedType(List::class.java, WhatsAppTemplate::class.java)
        val adapter = moshi.adapter<List<WhatsAppTemplate>>(type)
        try {
            val templates = adapter.fromJson(json) ?: emptyList()
            _customTemplates.value = templates
        } catch (e: Exception) {
            _customTemplates.value = emptyList()
        }
    }

    private fun saveTemplates(templates: List<WhatsAppTemplate>) {
        val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
        val type = Types.newParameterizedType(List::class.java, WhatsAppTemplate::class.java)
        val adapter = moshi.adapter<List<WhatsAppTemplate>>(type)
        prefs.edit().putString("templates", adapter.toJson(templates)).apply()
        _customTemplates.value = templates
    }

    fun addWhatsAppTemplate(title: String, message: String) {
        val current = _customTemplates.value.toMutableList()
        current.add(WhatsAppTemplate(title = title, message = message))
        saveTemplates(current)
    }

    fun deleteWhatsAppTemplate(template: WhatsAppTemplate) {
        val current = _customTemplates.value.toMutableList()
        current.remove(template)
        saveTemplates(current)
    }

    // --- Communication & Messaging Workspace Operations ---

    fun canNavigateToStep(targetStep: com.example.data.communication.CommunicationLifecycleStep): Boolean {
        val currentDraft = _activeCommunicationDraft.value
        return when (targetStep) {
            com.example.data.communication.CommunicationLifecycleStep.IDENTIFY -> true
            com.example.data.communication.CommunicationLifecycleStep.REVIEW -> {
                currentDraft != null && (currentDraft.customerName.isNotBlank() || currentDraft.phoneNumber.isNotBlank() || currentDraft.customerId != null)
            }
            com.example.data.communication.CommunicationLifecycleStep.COMPOSE -> {
                currentDraft != null && currentDraft.phoneNumber.isNotBlank()
            }
            com.example.data.communication.CommunicationLifecycleStep.APPROVE -> {
                currentDraft != null && currentDraft.phoneNumber.isNotBlank() && currentDraft.messageContent.isNotBlank()
            }
            com.example.data.communication.CommunicationLifecycleStep.SEND -> {
                currentDraft != null && currentDraft.status == com.example.data.communication.CommunicationStatus.APPROVED && !currentDraft.approvalId.isNullOrBlank()
            }
            com.example.data.communication.CommunicationLifecycleStep.VERIFY -> {
                currentDraft != null && currentDraft.status in listOf(
                    com.example.data.communication.CommunicationStatus.SENT,
                    com.example.data.communication.CommunicationStatus.DELIVERED,
                    com.example.data.communication.CommunicationStatus.OFFLINE_PENDING,
                    com.example.data.communication.CommunicationStatus.FAILED,
                    com.example.data.communication.CommunicationStatus.QUEUED,
                    com.example.data.communication.CommunicationStatus.SENDING
                )
            }
            com.example.data.communication.CommunicationLifecycleStep.AUDIT -> true
        }
    }

    fun getStepPrerequisiteWarning(targetStep: com.example.data.communication.CommunicationLifecycleStep): String? {
        val currentDraft = _activeCommunicationDraft.value
        return when (targetStep) {
            com.example.data.communication.CommunicationLifecycleStep.REVIEW -> {
                if (currentDraft == null || (currentDraft.customerName.isBlank() && currentDraft.phoneNumber.isBlank())) {
                    "Please identify a recipient before reviewing."
                } else null
            }
            com.example.data.communication.CommunicationLifecycleStep.COMPOSE -> {
                if (currentDraft == null || currentDraft.phoneNumber.isBlank()) {
                    "Recipient details required before composing."
                } else null
            }
            com.example.data.communication.CommunicationLifecycleStep.APPROVE -> {
                if (currentDraft == null || currentDraft.messageContent.isBlank() || currentDraft.phoneNumber.isBlank()) {
                    "Message content and recipient phone number required before requesting approval."
                } else null
            }
            com.example.data.communication.CommunicationLifecycleStep.SEND -> {
                if (currentDraft == null || currentDraft.status != com.example.data.communication.CommunicationStatus.APPROVED || currentDraft.approvalId.isNullOrBlank()) {
                    "Message must be clinically signed and approved before proceeding to dispatch."
                } else null
            }
            com.example.data.communication.CommunicationLifecycleStep.VERIFY -> {
                if (currentDraft == null || currentDraft.status !in listOf(
                        com.example.data.communication.CommunicationStatus.SENT,
                        com.example.data.communication.CommunicationStatus.DELIVERED,
                        com.example.data.communication.CommunicationStatus.OFFLINE_PENDING,
                        com.example.data.communication.CommunicationStatus.FAILED,
                        com.example.data.communication.CommunicationStatus.QUEUED,
                        com.example.data.communication.CommunicationStatus.SENDING
                    )) {
                    "Verification is only available after dispatch is initiated."
                } else null
            }
            else -> null
        }
    }

    fun setCommunicationWorkspaceStep(step: com.example.data.communication.CommunicationLifecycleStep): Boolean {
        if (!canNavigateToStep(step)) {
            return false
        }
        _communicationWorkspaceStep.value = step
        return true
    }

    fun setActiveCommunicationDraft(draft: com.example.data.communication.CommunicationDraftItem?) {
        _activeCommunicationDraft.value = draft
    }

    fun setCommunicationFilterStatus(status: String) {
        _communicationFilterStatus.value = status
    }

    fun setCommunicationSearchQuery(query: String) {
        _communicationSearchQuery.value = query
    }

    fun loadCommunicationDrafts() {
        try {
            val jsonString = prefs.getString("cached_communication_drafts_v1", "[]") ?: "[]"
            val array = org.json.JSONArray(jsonString)
            val list = mutableListOf<com.example.data.communication.CommunicationDraftItem>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                list.add(
                    com.example.data.communication.CommunicationDraftItem(
                        id = obj.optString("id"),
                        clientTransactionId = obj.optString("clientTransactionId"),
                        globalId = obj.optString("globalId"),
                        branchId = obj.optString("branchId"),
                        originatingUserUid = obj.optString("originatingUserUid"),
                        customerId = if (obj.has("customerId") && !obj.isNull("customerId")) obj.getInt("customerId") else null,
                        customerName = obj.optString("customerName"),
                        phoneNumber = obj.optString("phoneNumber"),
                        channel = obj.optString("channel", "SMS"),
                        messageType = obj.optString("messageType", "Refill Due"),
                        messageContent = obj.optString("messageContent"),
                        templateContentSid = if (obj.has("templateContentSid")) obj.optString("templateContentSid").takeIf { it.isNotBlank() } else null,
                        templateVariablesJson = if (obj.has("templateVariablesJson")) obj.optString("templateVariablesJson").takeIf { it.isNotBlank() } else null,
                        status = try {
                            com.example.data.communication.CommunicationStatus.valueOf(obj.optString("status", "DRAFT"))
                        } catch (e: Exception) {
                            com.example.data.communication.CommunicationStatus.DRAFT
                        },
                        approvalId = if (obj.has("approvalId")) obj.optString("approvalId").takeIf { it.isNotBlank() } else null,
                        approvalNotes = if (obj.has("approvalNotes")) obj.optString("approvalNotes").takeIf { it.isNotBlank() } else null,
                        approvedByUid = if (obj.has("approvedByUid")) obj.optString("approvedByUid").takeIf { it.isNotBlank() } else null,
                        approvedByName = if (obj.has("approvedByName")) obj.optString("approvedByName").takeIf { it.isNotBlank() } else null,
                        approvedAt = if (obj.has("approvedAt")) obj.optLong("approvedAt").takeIf { it > 0 } else null,
                        providerMessageId = if (obj.has("providerMessageId")) obj.optString("providerMessageId").takeIf { it.isNotBlank() } else null,
                        errorMessage = if (obj.has("errorMessage")) obj.optString("errorMessage").takeIf { it.isNotBlank() } else null,
                        isRetryable = obj.optBoolean("isRetryable", false),
                        costEstimate = obj.optString("costEstimate", "Carrier Standard Rate"),
                        outboundSmsLogId = if (obj.has("outboundSmsLogId") && !obj.isNull("outboundSmsLogId")) obj.getInt("outboundSmsLogId") else null,
                        associatedAlertId = if (obj.has("associatedAlertId") && !obj.isNull("associatedAlertId")) obj.getInt("associatedAlertId") else null,
                        createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                        updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
            }
            _communicationDrafts.value = list
        } catch (e: Exception) {
            e.printStackTrace()
            _communicationDrafts.value = emptyList()
        }
    }

    private fun saveCommunicationDrafts(drafts: List<com.example.data.communication.CommunicationDraftItem>) {
        try {
            val array = org.json.JSONArray()
            drafts.forEach { draft ->
                val obj = org.json.JSONObject().apply {
                    put("id", draft.id)
                    put("clientTransactionId", draft.clientTransactionId)
                    put("globalId", draft.globalId)
                    put("branchId", draft.branchId)
                    put("originatingUserUid", draft.originatingUserUid)
                    draft.customerId?.let { put("customerId", it) }
                    put("customerName", draft.customerName)
                    put("phoneNumber", draft.phoneNumber)
                    put("channel", draft.channel)
                    put("messageType", draft.messageType)
                    put("messageContent", draft.messageContent)
                    draft.templateContentSid?.let { put("templateContentSid", it) }
                    draft.templateVariablesJson?.let { put("templateVariablesJson", it) }
                    put("status", draft.status.name)
                    draft.approvalId?.let { put("approvalId", it) }
                    draft.approvalNotes?.let { put("approvalNotes", it) }
                    draft.approvedByUid?.let { put("approvedByUid", it) }
                    draft.approvedByName?.let { put("approvedByName", it) }
                    draft.approvedAt?.let { put("approvedAt", it) }
                    draft.providerMessageId?.let { put("providerMessageId", it) }
                    draft.errorMessage?.let { put("errorMessage", it) }
                    put("isRetryable", draft.isRetryable)
                    put("costEstimate", draft.costEstimate)
                    draft.outboundSmsLogId?.let { put("outboundSmsLogId", it) }
                    draft.associatedAlertId?.let { put("associatedAlertId", it) }
                    put("createdAt", draft.createdAt)
                    put("updatedAt", draft.updatedAt)
                }
                array.put(obj)
            }
            prefs.edit().putString("cached_communication_drafts_v1", array.toString()).apply()
            _communicationDrafts.value = drafts
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun startNewCommunication(
        customer: com.example.data.Customer? = null,
        alert: com.example.data.CustomerAlert? = null,
        template: com.example.data.communication.ClinicalTemplatePreset? = null,
        onIdentityError: ((String) -> Unit)? = null
    ): Boolean {
        val branch = getActiveBranchId()
        val userUid = getCurrentUserUid()

        if (branch.isBlank()) {
            val err = "Active branch context is missing. Select an active branch before initiating communication."
            onIdentityError?.invoke(err)
            return false
        }
        if (userUid.isBlank()) {
            val err = "Authenticated user identity is missing. Please sign in to initiate communication."
            onIdentityError?.invoke(err)
            return false
        }

        val customerName = customer?.name ?: alert?.customerName ?: ""
        val phone = customer?.phoneNumber ?: alert?.phoneNumber ?: ""
        val initialChannel = template?.channelRecommended ?: "SMS"
        val messageType = alert?.alertType ?: template?.category ?: "Refill Due"

        val initialContent = if (template != null) {
            template.templateText
                .replace("{NAME}", customerName.ifBlank { "Patient" })
                .replace("{MED}", alert?.medicationName ?: "your medication")
                .replace("{BRANCH}", branch)
        } else if (alert != null) {
            "Hello $customerName, regarding your prescription for ${alert.medicationName} at Careflux Pharmacy ($branch): please contact our pharmacist team."
        } else {
            ""
        }

        val newDraft = com.example.data.communication.CommunicationDraftItem(
            branchId = branch,
            originatingUserUid = userUid,
            customerId = customer?.id,
            customerName = customerName,
            phoneNumber = phone,
            channel = initialChannel,
            messageType = messageType,
            messageContent = initialContent,
            associatedAlertId = alert?.id,
            status = com.example.data.communication.CommunicationStatus.DRAFT
        )

        _activeCommunicationDraft.value = newDraft
        val nextStep = if (customer != null || alert != null) {
            com.example.data.communication.CommunicationLifecycleStep.REVIEW
        } else {
            com.example.data.communication.CommunicationLifecycleStep.IDENTIFY
        }
        _communicationWorkspaceStep.value = nextStep
        return true
    }

    fun saveCommunicationDraft(draft: com.example.data.communication.CommunicationDraftItem) {
        val currentList = _communicationDrafts.value.toMutableList()
        val index = currentList.indexOfFirst { it.id == draft.id }
        val oldDraft = if (index >= 0) currentList[index] else null

        // Invalidate APPROVED state if any approval-bound fields were modified
        val wasApproved = oldDraft?.status == com.example.data.communication.CommunicationStatus.APPROVED
        val boundFieldsChanged = oldDraft != null && (
            oldDraft.globalId != draft.globalId ||
            oldDraft.phoneNumber != draft.phoneNumber ||
            oldDraft.messageContent != draft.messageContent ||
            oldDraft.channel != draft.channel ||
            oldDraft.messageType != draft.messageType ||
            oldDraft.templateContentSid != draft.templateContentSid ||
            oldDraft.templateVariablesJson != draft.templateVariablesJson ||
            oldDraft.branchId != draft.branchId
        )

        val updatedDraft = if (wasApproved && boundFieldsChanged) {
            draft.copy(
                status = com.example.data.communication.CommunicationStatus.DRAFT,
                approvalId = null,
                approvalNotes = null,
                approvedByUid = null,
                approvedByName = null,
                approvedAt = null,
                updatedAt = System.currentTimeMillis()
            )
        } else if (draft.status == com.example.data.communication.CommunicationStatus.APPROVED && draft.approvalId.isNullOrBlank()) {
            draft.copy(
                status = com.example.data.communication.CommunicationStatus.DRAFT,
                approvalId = null,
                approvalNotes = null,
                approvedByUid = null,
                approvedByName = null,
                approvedAt = null,
                updatedAt = System.currentTimeMillis()
            )
        } else {
            draft.copy(updatedAt = System.currentTimeMillis())
        }

        if (index >= 0) {
            currentList[index] = updatedDraft
        } else {
            currentList.add(0, updatedDraft)
        }
        saveCommunicationDrafts(currentList)
        _activeCommunicationDraft.value = updatedDraft

        if (wasApproved && boundFieldsChanged && _communicationWorkspaceStep.value == com.example.data.communication.CommunicationLifecycleStep.SEND) {
            _communicationWorkspaceStep.value = com.example.data.communication.CommunicationLifecycleStep.APPROVE
        }
    }

    fun submitDraftForApproval(draftId: String, onResult: (Boolean, String) -> Unit) {
        val currentList = _communicationDrafts.value.toMutableList()
        val index = currentList.indexOfFirst { it.id == draftId }
        if (index < 0) {
            onResult(false, "Draft not found.")
            return
        }
        val draft = currentList[index]
        if (draft.messageContent.isBlank()) {
            onResult(false, "Cannot submit empty message for approval.")
            return
        }
        if (draft.phoneNumber.isBlank()) {
            onResult(false, "Cannot submit message without recipient phone number.")
            return
        }

        val updatedDraft = draft.copy(
            status = com.example.data.communication.CommunicationStatus.AWAITING_APPROVAL,
            updatedAt = System.currentTimeMillis()
        )
        currentList[index] = updatedDraft
        saveCommunicationDrafts(currentList)
        _activeCommunicationDraft.value = updatedDraft
        _communicationWorkspaceStep.value = com.example.data.communication.CommunicationLifecycleStep.APPROVE
        onResult(true, "Draft submitted for clinical approval.")
    }

    fun approveCommunication(
        draftId: String,
        notes: String,
        onResult: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            val currentList = _communicationDrafts.value.toMutableList()
            val index = currentList.indexOfFirst { it.id == draftId }
            if (index < 0) {
                onResult(false, "Draft not found.")
                return@launch
            }
            val draft = currentList[index]

            // 1. Authenticated Session Verification
            val currentUser = authRepository.getCurrentUser()
            val approverUid = currentUser?.uid ?: getCurrentUserUid()
            if (currentUser == null && approverUid.isBlank()) {
                onResult(false, "Authentication required: Active pharmacist session required to approve communication.")
                return@launch
            }

            val sessionToken = try {
                authRepository.getIdToken()
            } catch (e: Exception) {
                null
            }
            if (sessionToken.isNullOrBlank()) {
                onResult(false, "Authentication required: Valid session credential required for clinical approval.")
                return@launch
            }

            // 2. Branch Context Fail-Closed Verification
            val activeBranchId = _currentPharmacistBranchId.value?.takeIf { it.isNotBlank() } ?: ""
            if (activeBranchId.isBlank()) {
                onResult(false, "Active branch context is missing. Cannot approve without branch authorization.")
                return@launch
            }
            if (draft.branchId.isBlank()) {
                onResult(false, "Draft branch lineage is missing. Cannot approve without authoritative branch lineage.")
                return@launch
            }
            if (activeBranchId != draft.branchId) {
                onResult(false, "Inconsistent branch context: Active branch '$activeBranchId' does not match draft branch '${draft.branchId}'.")
                return@launch
            }
            val branchId = draft.branchId

            if (draft.messageContent.isBlank() || draft.phoneNumber.isBlank()) {
                onResult(false, "Draft must have valid recipient phone and message content before approval.")
                return@launch
            }

            val cleanPhone = com.example.util.TwilioMessagingManager.sanitizeE164Phone(draft.phoneNumber)
            val approverName = _currentPharmacistName.value ?: "Staff Pharmacist"

            // 2. Call Authoritative Backend Approval Endpoint
            val approvalResult = repository.requestOutboundMessageApproval(
                messageGlobalId = draft.globalId,
                branchId = branchId,
                originatingUserUid = approverUid,
                recipientPhone = cleanPhone,
                messageContent = draft.messageContent,
                channel = draft.channel,
                messageType = draft.messageType,
                templateContentSid = draft.templateContentSid,
                templateVariablesJson = draft.templateVariablesJson,
                forceOverrideQuietHours = false,
                notes = notes.trim().ifBlank { null }
            )

            when (approvalResult) {
                is com.example.transport.TransportApprovalResult.Success -> {
                    val updatedDraft = draft.copy(
                        status = com.example.data.communication.CommunicationStatus.APPROVED,
                        approvalId = approvalResult.approvalId,
                        approvalNotes = notes.trim().ifBlank { null },
                        approvedByUid = approvalResult.approvedByPharmacistUid.ifBlank { approverUid },
                        approvedByName = approverName,
                        approvedAt = approvalResult.approvedAtTimestamp,
                        updatedAt = System.currentTimeMillis()
                    )
                    currentList[index] = updatedDraft
                    saveCommunicationDrafts(currentList)
                    _activeCommunicationDraft.value = updatedDraft
                    _communicationWorkspaceStep.value = com.example.data.communication.CommunicationLifecycleStep.SEND
                    logAuditTrail(
                        "COMMUNICATION_APPROVAL",
                        "Draft approved by $approverName for patient '${draft.customerName}' (Ref: ${approvalResult.approvalId})"
                    )
                    onResult(
                        true,
                        "Message clinically approved by $approverName (Ref: ${approvalResult.approvalId}). Ready for explicit dispatch."
                    )
                }
                is com.example.transport.TransportApprovalResult.Failed -> {
                    logAuditTrail(
                        "COMMUNICATION_APPROVAL_FAILED",
                        "Approval rejected by backend: ${approvalResult.error} (${approvalResult.errorCode})"
                    )
                    onResult(false, "Clinical approval rejected: ${approvalResult.error}")
                }
            }
        }
    }

    fun dispatchCommunication(
        draftId: String,
        onResult: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            val currentList = _communicationDrafts.value.toMutableList()
            val index = currentList.indexOfFirst { it.id == draftId }
            if (index < 0) {
                onResult(false, "Draft not found.")
                return@launch
            }
            val draft = currentList[index]

            // Strict Gate: Must be explicitly APPROVED with authoritative approvalId before external send!
            if (draft.status != com.example.data.communication.CommunicationStatus.APPROVED || draft.approvalId.isNullOrBlank()) {
                onResult(false, "Message must be in APPROVED status with valid clinical approval before external dispatch.")
                return@launch
            }

            // Branch Context Fail-Closed Verification
            val activeBranchId = _currentPharmacistBranchId.value?.takeIf { it.isNotBlank() } ?: ""
            if (activeBranchId.isBlank()) {
                onResult(false, "Active branch context is missing. Select an active branch before dispatching.")
                return@launch
            }
            if (draft.branchId.isBlank()) {
                onResult(false, "Draft branch lineage is missing. Cannot dispatch without authoritative branch lineage.")
                return@launch
            }
            if (activeBranchId != draft.branchId) {
                onResult(false, "Inconsistent branch context: Active branch '$activeBranchId' does not match draft branch '${draft.branchId}'.")
                return@launch
            }
            val branchId = draft.branchId

            // Authenticated User Verification (No local/cached fallback)
            val currentUser = authRepository.getCurrentUser()
            if (currentUser == null || currentUser.uid.isBlank()) {
                onResult(false, "Authenticated user identity is missing. Please sign in to dispatch messages.")
                return@launch
            }
            if (draft.originatingUserUid.isBlank()) {
                onResult(false, "Originating user lineage is missing. Cannot dispatch without user lineage.")
                return@launch
            }
            val userUid = currentUser.uid

            val cleanPhone = com.example.util.TwilioMessagingManager.sanitizeE164Phone(draft.phoneNumber)

            // OFFLINE CHECK
            if (!_isOnline.value) {
                // When offline: Atomically queue locally in Room and Outbox. NEVER claim sent!
                val outboxPayload = org.json.JSONObject().apply {
                    put("action", "INITIATE")
                    put("globalId", draft.globalId)
                    put("clientTransactionId", draft.clientTransactionId)
                    put("branchId", branchId)
                    put("originatingUserUid", userUid)
                    put("recipientPhone", cleanPhone)
                    put("messageContent", draft.messageContent)
                    put("channel", draft.channel)
                    put("messageType", draft.messageType)
                    put("templateContentSid", draft.templateContentSid ?: "")
                    put("templateVariablesJson", draft.templateVariablesJson ?: "")
                    put("deliveryStatus", "QUEUED")
                    put("timestamp", System.currentTimeMillis())
                }

                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    entityType = "OUTBOUND_MESSAGE",
                    entityId = draft.globalId,
                    operationType = "UPSERT",
                    payloadJson = outboxPayload.toString(),
                    branchId = branchId,
                    clientTransactionId = draft.clientTransactionId,
                    originatingUserUid = userUid
                )

                val logEntity = com.example.data.OutboundSmsLog(
                    globalId = draft.globalId,
                    clientTransactionId = draft.clientTransactionId,
                    branchId = branchId,
                    originatingUserUid = userUid,
                    recipientPhone = cleanPhone,
                    messageContent = draft.messageContent,
                    deliveryStatus = "QUEUED",
                    channel = draft.channel,
                    messageType = draft.messageType,
                    templateContentSid = draft.templateContentSid,
                    templateVariablesJson = draft.templateVariablesJson,
                    timestamp = System.currentTimeMillis()
                )

                try {
                    val logId = repository.queueOutboundMessageOffline(
                        messageLog = logEntity,
                        branchId = branchId,
                        userUid = userUid,
                        clientTransactionId = draft.clientTransactionId,
                        outboxRecord = outboxRecord
                    )

                    val updatedDraft = draft.copy(
                        status = com.example.data.communication.CommunicationStatus.OFFLINE_PENDING,
                        outboundSmsLogId = logId.toInt(),
                        updatedAt = System.currentTimeMillis()
                    )
                    currentList[index] = updatedDraft
                    saveCommunicationDrafts(currentList)
                    _activeCommunicationDraft.value = updatedDraft
                    _communicationWorkspaceStep.value = com.example.data.communication.CommunicationLifecycleStep.VERIFY
                    onResult(false, "Device is offline. Message queued in Outbox for automatic transmission when connection is restored. (Never claimed as sent).")
                } catch (e: Exception) {
                    onResult(false, "Offline queueing failed: ${e.localizedMessage}")
                }
                return@launch
            }

            // ONLINE: Set status to SENDING
            val sendingDraft = draft.copy(
                status = com.example.data.communication.CommunicationStatus.SENDING,
                updatedAt = System.currentTimeMillis()
            )
            currentList[index] = sendingDraft
            saveCommunicationDrafts(currentList)
            _activeCommunicationDraft.value = sendingDraft

            val request = com.example.transport.OutboundMessageRequest(
                globalId = draft.globalId,
                clientTransactionId = draft.clientTransactionId,
                branchId = branchId,
                originatingUserUid = userUid,
                recipientPhone = cleanPhone,
                messageContent = draft.messageContent,
                channel = draft.channel,
                messageType = draft.messageType,
                templateContentSid = draft.templateContentSid,
                templateVariablesJson = draft.templateVariablesJson
            )

            try {
                val result = repository.executeOutboundMessageDispatch(request)
                when (result) {
                    is com.example.transport.TransportDispatchResult.Success -> {
                        val finalDraft = draft.copy(
                            status = com.example.data.communication.CommunicationStatus.SENT,
                            providerMessageId = result.providerMessageId,
                            updatedAt = System.currentTimeMillis()
                        )
                        currentList[index] = finalDraft
                        saveCommunicationDrafts(currentList)
                        _activeCommunicationDraft.value = finalDraft
                        _communicationWorkspaceStep.value = com.example.data.communication.CommunicationLifecycleStep.VERIFY
                        logAuditTrail("COMMUNICATION_DISPATCH", "Message sent to $cleanPhone via ${result.channel} (SID: ${result.providerMessageId})")
                        onResult(true, "Dispatched successfully via ${result.channel} (Provider Ref: ${result.providerMessageId})")
                    }
                    is com.example.transport.TransportDispatchResult.Blocked -> {
                        val finalDraft = draft.copy(
                            status = com.example.data.communication.CommunicationStatus.FAILED,
                            errorMessage = result.reason,
                            isRetryable = false,
                            updatedAt = System.currentTimeMillis()
                        )
                        currentList[index] = finalDraft
                        saveCommunicationDrafts(currentList)
                        _activeCommunicationDraft.value = finalDraft
                        _communicationWorkspaceStep.value = com.example.data.communication.CommunicationLifecycleStep.VERIFY
                        onResult(false, "Dispatch blocked: ${result.reason}")
                    }
                    is com.example.transport.TransportDispatchResult.Failed -> {
                        val finalDraft = draft.copy(
                            status = com.example.data.communication.CommunicationStatus.FAILED,
                            errorMessage = result.error,
                            isRetryable = result.isRetryable,
                            updatedAt = System.currentTimeMillis()
                        )
                        currentList[index] = finalDraft
                        saveCommunicationDrafts(currentList)
                        _activeCommunicationDraft.value = finalDraft
                        _communicationWorkspaceStep.value = com.example.data.communication.CommunicationLifecycleStep.VERIFY
                        onResult(false, "Dispatch failed: ${result.error}")
                    }
                }
            } catch (e: Exception) {
                val finalDraft = draft.copy(
                    status = com.example.data.communication.CommunicationStatus.FAILED,
                    errorMessage = e.message ?: "Unknown dispatch error",
                    isRetryable = true,
                    updatedAt = System.currentTimeMillis()
                )
                currentList[index] = finalDraft
                saveCommunicationDrafts(currentList)
                _activeCommunicationDraft.value = finalDraft
                _communicationWorkspaceStep.value = com.example.data.communication.CommunicationLifecycleStep.VERIFY
                onResult(false, "Dispatch exception: ${e.localizedMessage}")
            }
        }
    }

    fun reconcileMessageDeliveryStatus(logId: Int, onResult: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val branchId = getActiveBranchId()
                val userUid = getCurrentUserUid()
                if (branchId.isBlank() || userUid.isBlank()) {
                    onResult("Authentication required: Active branch and verified user identity must be present to reconcile status.")
                    return@launch
                }
                val result = repository.reconcileDeliveryStatus(logId, userUid, branchId)
                when (result) {
                    is com.example.transport.DeliveryStatusResult.StatusKnown -> {
                        onResult("Delivery status updated: ${result.status} (Raw: ${result.rawStatus})")
                    }
                    is com.example.transport.DeliveryStatusResult.StatusUnknown -> {
                        onResult("Status lookup unknown: ${result.reason}")
                    }
                }
            } catch (e: Exception) {
                onResult("Reconciliation error: ${e.localizedMessage}")
            }
        }
    }

    fun retryCommunicationDispatch(logId: Int, onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            try {
                val branchId = getActiveBranchId()
                val userUid = getCurrentUserUid()
                if (branchId.isBlank() || userUid.isBlank()) {
                    onResult(false, "Authentication required: Active branch and verified user identity must be present to retry dispatch.")
                    return@launch
                }
                val result = repository.retryFailedMessageDispatch(logId, userUid, branchId)
                when (result) {
                    is com.example.transport.TransportDispatchResult.Success -> {
                        onResult(true, "Retry succeeded! Dispatched via ${result.channel} (${result.providerMessageId})")
                    }
                    is com.example.transport.TransportDispatchResult.Blocked -> {
                        onResult(false, "Retry blocked: ${result.reason}")
                    }
                    is com.example.transport.TransportDispatchResult.Failed -> {
                        onResult(false, "Retry failed: ${result.error}")
                    }
                }
            } catch (e: Exception) {
                onResult(false, "Retry error: ${e.localizedMessage}")
            }
        }
    }

    fun deleteCommunicationDraft(draftId: String) {
        val currentList = _communicationDrafts.value.toMutableList()
        currentList.removeAll { it.id == draftId }
        saveCommunicationDrafts(currentList)
        if (_activeCommunicationDraft.value?.id == draftId) {
            _activeCommunicationDraft.value = null
            _communicationWorkspaceStep.value = com.example.data.communication.CommunicationLifecycleStep.AUDIT
        }
    }

    // Testing and verification helpers for Communication Workspace
    fun setOnlineForTesting(online: Boolean) {
        _isOnline.value = online
    }

    fun setCommunicationWorkspaceStepForTesting(step: com.example.data.communication.CommunicationLifecycleStep) {
        _communicationWorkspaceStep.value = step
    }

    fun setActiveBranchIdForTesting(branchId: String) {
        _currentPharmacistBranchId.value = branchId
        prefs.edit().putString("cached_branch_id", branchId).apply()
    }

    fun setCurrentPharmacistNameForTesting(name: String) {
        _currentPharmacistName.value = name
        prefs.edit().putString("cached_pharmacist_name", name).apply()
    }

    fun setCurrentUserUidForTesting(uid: String) {
        prefs.edit().putString("cached_uid", uid).apply()
        if (uid.isNotBlank()) {
            com.example.data.auth.AuthRepository.setTestCurrentUser(
                com.example.data.auth.AuthUser(
                    uid = uid,
                    email = "$uid@careflux.internal",
                    displayName = _currentPharmacistName.value ?: "Staff Pharmacist",
                    isEmailVerified = true
                )
            )
            com.example.data.auth.AuthRepository.setSessionTokenProvider {
                "TEST_BEARER_TOKEN_$uid"
            }
            startObservingAuthorizedBranches()
        } else {
            com.example.data.auth.AuthRepository.clearTestOverrides()
            _authorizedBranches.value = emptyList()
        }
    }

    // --- Pharmacy Triage Operations ---
    fun insertTriageCondition(condition: TriageCondition) {
        viewModelScope.launch {
            repository.insertTriageCondition(condition)
        }
    }

    fun updateTriageCondition(condition: TriageCondition) {
        viewModelScope.launch {
            repository.updateTriageCondition(condition)
        }
    }

    fun deleteTriageCondition(condition: TriageCondition) {
        viewModelScope.launch {
            repository.deleteTriageCondition(condition)
        }
    }

    fun toggleTriageFavorite(condition: TriageCondition) {
        viewModelScope.launch {
            repository.updateTriageCondition(condition.copy(
                isFavorite = !condition.isFavorite,
                lastUpdated = System.currentTimeMillis()
            ))
        }
    }

    fun incrementTriageUsage(condition: TriageCondition) {
        viewModelScope.launch {
            repository.updateTriageCondition(condition.copy(
                usageCount = condition.usageCount + 1
            ))
        }
    }

    // --- Pharmacy Triage AI Generator State ---
    sealed interface TriageAiState {
        object Idle : TriageAiState
        object Generating : TriageAiState
        data class Success(val condition: TriageCondition) : TriageAiState
        data class Error(val message: String) : TriageAiState
    }

    private val _triageAiState = kotlinx.coroutines.flow.MutableStateFlow<TriageAiState>(TriageAiState.Idle)
    val triageAiState: StateFlow<TriageAiState> = _triageAiState.asStateFlow()

    fun resetTriageAiState() {
        _triageAiState.value = TriageAiState.Idle
    }

    fun generateTriageConditionWithAI(topic: String) {
        if (topic.isBlank()) return
        _triageAiState.value = TriageAiState.Generating
        viewModelScope.launch {
            try {
                val apiKey = getApiKey()
                if (apiKey.isBlank()) {
                    _triageAiState.value = TriageAiState.Error("Gemini API key is not configured. Please supply your API key in the App Settings.")
                    return@launch
                }

                val prompt = """
                    You are an expert clinical pharmacy triage guide developer.
                    TASK: Generate a complete clinical triage protocol template for the following condition/symptoms: "$topic".
                    
                    Respond strictly in JSON format matching this schema without any markdown wrapping (no ```json):
                    {
                        "conditionName": "Condition Name",
                        "alternativeNames": "Alternative/clerical names or synonyms",
                        "category": "Medical Specialty / Category",
                        "briefDescription": "Short description of pathophysiology, prevalence, and typical clinical presentation",
                        "keySymptoms": "List main symptoms, e.g. sharp joint pain, sudden swelling",
                        "questions": [
                            {
                                "question": "Patient-facing screening question, e.g. Do you have a high fever or flank pain?",
                                "required": true,
                                "isRedFlag": true
                            },
                            {
                                "question": "Another screener question, e.g. How many days have you had these symptoms?",
                                "required": true,
                                "isRedFlag": false
                            }
                        ],
                        "referralCriteria": "Clear signs and indications of when to refer the patient to a doctor or Emergency Room",
                        "severityAssessment": "How to classify severity categories (Mild, Moderate, Severe / Urgent)",
                        "recommendedOtcs": "Common over-the-counter treatment options/doses",
                        "prescriptionOptions": "Common first-line prescription options (strictly for informational reference only)",
                        "counsellingPoints": "Crucial clinical instructions to give to the patient",
                        "lifestyleAdvice": "Non-pharmacological lifestyle recommendations",
                        "followUpTimeline": "When the patient should follow up with a professional if unresolved"
                    }
                """.trimIndent()

                val request = GenerateContentRequest(
                    contents = listOf(Content(parts = listOf(Part(text = prompt)))),
                    generationConfig = GenerationConfig(responseMimeType = "application/json")
                )
                
                val rawResponse = RetrofitClient.service.generateContent(apiKey, request)
                var rawText = rawResponse.candidates.firstOrNull()?.content?.parts?.firstOrNull()?.text ?: ""
                rawText = rawText.replace("```json", "").replace("```", "").trim()

                val moshiIn = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
                val mapAdapter = moshiIn.adapter(Map::class.java)
                val parsedMap = mapAdapter.fromJson(rawText) as? Map<*, *>
                
                if (parsedMap != null) {
                    val condName = parsedMap["conditionName"] as? String ?: topic
                    val altNames = parsedMap["alternativeNames"] as? String ?: ""
                    val cat = parsedMap["category"] as? String ?: "General"
                    val desc = parsedMap["briefDescription"] as? String ?: "No description provided."
                    val symptoms = parsedMap["keySymptoms"] as? String ?: ""
                    
                    val questionsList = parsedMap["questions"] as? List<*>
                    val triageQuestions = mutableListOf<TriageQuestion>()
                    if (questionsList != null) {
                        for (qItem in questionsList) {
                            if (qItem is Map<*, *>) {
                                val text = qItem["question"] as? String ?: ""
                                val required = qItem["required"] as? Boolean ?: true
                                val redVal = qItem["isRedFlag"] as? Boolean ?: (qItem["redFlag"] as? Boolean ?: (qItem["red_flag"] as? Boolean ?: false))
                                if (text.isNotBlank()) {
                                    triageQuestions.add(TriageQuestion(text, required, redVal))
                                }
                            }
                        }
                    }

                    val listType = Types.newParameterizedType(List::class.java, TriageQuestion::class.java)
                    val qAdapter = moshiIn.adapter<List<TriageQuestion>>(listType)
                    val questionsJsonStr = qAdapter.toJson(triageQuestions)

                    val waTemplateBuilder = StringBuilder()
                    waTemplateBuilder.append("Hello [Patient Name],\n\n")
                    waTemplateBuilder.append("Based on our discussion regarding $condName ($altNames), I would like to understand your symptoms better.\n\n")
                    waTemplateBuilder.append("Please reply with:\n")
                    triageQuestions.forEachIndexed { index, questionObj ->
                        val redTagStr = if (questionObj.isRedFlag) " (Urgent)" else ""
                        waTemplateBuilder.append("${index + 1}. ${questionObj.question}$redTagStr\n")
                    }
                    waTemplateBuilder.append("\nYour answers will help us guide you appropriately.\n\n")
                    waTemplateBuilder.append("Regards,\nCareflux Pharmacist")

                    val generatedCondition = TriageCondition(
                        conditionName = condName,
                        alternativeNames = altNames,
                        category = cat,
                        briefDescription = desc,
                        keySymptoms = symptoms,
                        questionsJson = questionsJsonStr,
                        referralCriteria = parsedMap["referralCriteria"] as? String ?: "",
                        severityAssessment = parsedMap["severityAssessment"] as? String ?: "",
                        recommendedOtcs = parsedMap["recommendedOtcs"] as? String ?: "",
                        prescriptionOptions = parsedMap["prescriptionOptions"] as? String ?: "",
                        counsellingPoints = parsedMap["counsellingPoints"] as? String ?: "",
                        lifestyleAdvice = parsedMap["lifestyleAdvice"] as? String ?: "",
                        followUpTimeline = parsedMap["followUpTimeline"] as? String ?: "",
                        whatsappTemplate = waTemplateBuilder.toString(),
                        lastEditedBy = "Careflux AI Generator",
                        lastUpdated = System.currentTimeMillis()
                    )

                    _triageAiState.value = TriageAiState.Success(generatedCondition)
                } else {
                    _triageAiState.value = TriageAiState.Error("Failed to parse the Gemini structure response.")
                }
            } catch (e: Exception) {
                val is429 = e.message?.contains("429") == true || (e is retrofit2.HttpException && e.code() == 429)
                if (is429) {
                    _triageAiState.value = TriageAiState.Error("AI Generation rate limit active (429). Please try again shortly or configure a custom API key in App Settings.")
                } else {
                    _triageAiState.value = TriageAiState.Error(e.message ?: "An unknown error occurred during AI generation.")
                }
            }
        }
    }

    suspend fun completeCheckout(
        cartItems: List<CartItem>,
        customer: Customer?,
        overrideReason: String? = null,
        prescribingDoctor: String? = null,
        prescriptionRef: String? = null,
        paymentMethod: String = "Cash",
        paymentStatus: String = com.example.data.PaymentStatus.PAID,
        isInvoice: Boolean = false,
        discountTotal: Double = 0.0,
        taxTotal: Double = 0.0
    ): Result<SaleTransaction> {
        if (cartItems.isEmpty()) return Result.failure(Exception("Cart is empty"))

        return try {
            val activeBranchId = getActiveBranchId()
            if (activeBranchId.isBlank()) {
                return Result.failure(Exception("Active branch is not set"))
            }
            val userUid = getCurrentUserUid()
            val branchName = _currentPharmacistBranchName.value ?: "Careflux"
            val now = System.currentTimeMillis()
            val clientTxId = "SALE_${activeBranchId}_${now}_${java.util.UUID.randomUUID().toString().take(8)}"

            val saleLinesWithAllocations = mutableListOf<Pair<SaleLineItem, List<SaleLineBatchAllocation>>>()
            val updatedBatchesMap = mutableMapOf<Int, InventoryBatch>()
            val ledgerEntries = mutableListOf<InventoryLedgerEntry>()
            val outboxRecords = mutableListOf<com.example.data.sync.SyncOutboxRecord>()

            var calculatedSubtotal = 0.0

            for (cartItem in cartItems) {
                val inv = repository.getInventoryItemById(cartItem.inventoryItem.id)
                    ?: return Result.failure(Exception("Item '${cartItem.inventoryItem.name}' not found in inventory"))

                if (inv.price != cartItem.inventoryItem.price) {
                    return Result.failure(Exception("Price changed for '${inv.name}' (Was: ${cartItem.inventoryItem.price}, Now: ${inv.price}). Please update cart."))
                }

                val batches = repository.getBatchesForItemAndBranch(inv.id, activeBranchId).first()
                val activeBatches = batches.filter { 
                    it.status == BatchStatus.ACTIVE && 
                    it.expiryDate > now && 
                    it.stockQuantity > 0 
                }

                val sortedBatches = activeBatches.sortedWith(compareBy({ it.expiryDate }, { it.id }))
                val availableBatchStock = sortedBatches.sumOf { it.stockQuantity }

                if (availableBatchStock < cartItem.quantity) {
                    return Result.failure(Exception("Insufficient active unexpired batch stock for '${inv.name}'. Requested: ${cartItem.quantity}, Available: $availableBatchStock"))
                }

                var remainingToDeduct = cartItem.quantity
                val lineAllocations = mutableListOf<SaleLineBatchAllocation>()

                for (b in sortedBatches) {
                    if (remainingToDeduct <= 0) break
                    if (b.globalId.isBlank()) {
                        return Result.failure(Exception("Batch ${b.id} for item '${inv.name}' has invalid/blank globalId. Commerce identity validation failed."))
                    }
                    if (b.branchId != activeBranchId) {
                        return Result.failure(Exception("Batch ${b.id} branchId (${b.branchId}) does not match active branch ($activeBranchId)"))
                    }
                    val currentBatch = updatedBatchesMap[b.id] ?: b
                    if (currentBatch.stockQuantity <= 0) continue

                    val qtyFromBatch = minOf(remainingToDeduct, currentBatch.stockQuantity)
                    val newBatchQty = currentBatch.stockQuantity - qtyFromBatch
                    updatedBatchesMap[b.id] = currentBatch.copy(stockQuantity = newBatchQty)

                    lineAllocations.add(
                        SaleLineBatchAllocation(
                            inventoryItemId = inv.id,
                            inventoryBatchId = b.id,
                            batchGlobalId = b.globalId,
                            batchNumberSnapshot = b.batchNumber,
                            quantity = qtyFromBatch,
                            unitCost = b.costPrice,
                            branchId = activeBranchId
                        )
                    )
                    remainingToDeduct -= qtyFromBatch
                }

                if (remainingToDeduct > 0) {
                    return Result.failure(Exception("Failed to allocate batch stock for '${inv.name}'"))
                }

                val lineTotal = inv.price * cartItem.quantity
                calculatedSubtotal += lineTotal
                val avgUnitCost = if (lineAllocations.isNotEmpty()) {
                    lineAllocations.sumOf { it.unitCost * it.quantity } / cartItem.quantity
                } else 0.0

                val saleLine = SaleLineItem(
                    inventoryItemId = inv.id,
                    productNameSnapshot = inv.name,
                    quantity = cartItem.quantity,
                    unitPrice = inv.price,
                    unitCost = avgUnitCost,
                    discount = 0.0,
                    lineTotal = lineTotal,
                    branchId = activeBranchId
                )
                saleLinesWithAllocations.add(Pair(saleLine, lineAllocations))

                ledgerEntries.add(
                    InventoryLedgerEntry(
                        inventoryItemId = inv.id,
                        itemName = inv.name,
                        batchNumber = lineAllocations.firstOrNull()?.batchNumberSnapshot ?: inv.batchNumber,
                        transactionType = "SALE",
                        debitAccount = "CUSTOMER:${customer?.name ?: "Walk-in Patient"}",
                        creditAccount = "BRANCH:$branchName",
                        quantity = cartItem.quantity,
                        unitPrice = inv.price,
                        totalValue = lineTotal,
                        referenceId = clientTxId,
                        notes = "POS Sale for ${customer?.name ?: "Walk-in Patient"}",
                        actorName = _currentPharmacistName.value ?: "Pharmacist",
                        branchId = activeBranchId,
                        timestamp = now
                    )
                )

                // Line item outbox record
                val lineMap = mapOf(
                    "clientTransactionId" to clientTxId,
                    "inventoryItemId" to inv.id,
                    "productNameSnapshot" to inv.name,
                    "quantity" to cartItem.quantity,
                    "unitPrice" to inv.price,
                    "unitCost" to avgUnitCost,
                    "discount" to 0.0,
                    "lineTotal" to lineTotal,
                    "branchId" to activeBranchId
                )
                outboxRecords.add(
                    com.example.data.sync.SyncOutboxRecord(
                        branchId = activeBranchId,
                        entityType = "SALE_LINE_ITEM",
                        entityId = "${clientTxId}_${inv.id}",
                        operationType = "UPSERT",
                        payloadJson = org.json.JSONObject(lineMap).toString(),
                        clientTransactionId = clientTxId,
                        originatingUserUid = userUid
                    )
                )
            }

            val deliveryFee = _deliveryFeeString.value.toDoubleOrNull() ?: 0.0
            val grandTotal = calculatedSubtotal - discountTotal + deliveryFee + taxTotal

            val resolvedPaymentStatus = if (paymentStatus.equals(com.example.data.PaymentStatus.CANCELLED, true)) {
                com.example.data.PaymentStatus.CANCELLED
            } else if (isInvoice) {
                com.example.data.PaymentStatus.PENDING_INVOICE
            } else {
                com.example.data.PaymentStatus.normalize(paymentStatus)
            }

            val saleTransaction = SaleTransaction(
                clientTransactionId = clientTxId,
                branchId = activeBranchId,
                customerId = customer?.id,
                customerNameSnapshot = customer?.name ?: "Walk-in Patient",
                createdAt = now,
                completedAt = now,
                subtotal = calculatedSubtotal,
                discountTotal = discountTotal,
                deliveryFee = deliveryFee,
                taxTotal = taxTotal,
                grandTotal = grandTotal,
                paymentMethod = paymentMethod,
                paymentStatus = resolvedPaymentStatus,
                status = "COMPLETED",
                overrideReason = overrideReason,
                prescribingDoctor = prescribingDoctor,
                prescriptionRef = prescriptionRef,
                originatingUserUid = userUid
            )

            val txMap = mapOf(
                "clientTransactionId" to saleTransaction.clientTransactionId,
                "branchId" to saleTransaction.branchId,
                "customerId" to (saleTransaction.customerId ?: 0),
                "customerNameSnapshot" to saleTransaction.customerNameSnapshot,
                "createdAt" to saleTransaction.createdAt,
                "completedAt" to saleTransaction.completedAt,
                "subtotal" to saleTransaction.subtotal,
                "discountTotal" to saleTransaction.discountTotal,
                "deliveryFee" to saleTransaction.deliveryFee,
                "taxTotal" to saleTransaction.taxTotal,
                "grandTotal" to saleTransaction.grandTotal,
                "paymentMethod" to saleTransaction.paymentMethod,
                "paymentStatus" to saleTransaction.paymentStatus,
                "status" to saleTransaction.status,
                "overrideReason" to (saleTransaction.overrideReason ?: ""),
                "prescribingDoctor" to (saleTransaction.prescribingDoctor ?: ""),
                "prescriptionRef" to (saleTransaction.prescriptionRef ?: ""),
                "originatingUserUid" to saleTransaction.originatingUserUid
            )
            outboxRecords.add(
                com.example.data.sync.SyncOutboxRecord(
                    branchId = activeBranchId,
                    entityType = "SALE_TRANSACTION",
                    entityId = clientTxId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(txMap).toString(),
                    clientTransactionId = clientTxId,
                    originatingUserUid = userUid
                )
            )

            // Initial payment if transaction is paid upfront
            val initialPayment = if (resolvedPaymentStatus == com.example.data.PaymentStatus.PAID) {
                val paymentGlobalId = "PAY_${activeBranchId}_${clientTxId}_INIT"
                val payment = com.example.data.PaymentTransaction(
                    paymentGlobalId = paymentGlobalId,
                    clientTransactionId = clientTxId,
                    branchId = activeBranchId,
                    customerId = customer?.id,
                    customerNameSnapshot = customer?.name ?: "Walk-in Patient",
                    amount = grandTotal,
                    paymentMethod = paymentMethod,
                    transactionType = "PAYMENT",
                    timestamp = now,
                    notes = "POS Checkout Payment",
                    originatingUserUid = userUid
                )
                val paymentMap = mapOf(
                    "paymentGlobalId" to payment.paymentGlobalId,
                    "clientTransactionId" to payment.clientTransactionId,
                    "branchId" to payment.branchId,
                    "customerId" to (payment.customerId ?: 0),
                    "customerNameSnapshot" to payment.customerNameSnapshot,
                    "amount" to payment.amount,
                    "paymentMethod" to payment.paymentMethod,
                    "transactionType" to payment.transactionType,
                    "timestamp" to payment.timestamp,
                    "notes" to payment.notes,
                    "originatingUserUid" to payment.originatingUserUid,
                    "version" to payment.version
                )
                outboxRecords.add(
                    com.example.data.sync.SyncOutboxRecord(
                        branchId = activeBranchId,
                        entityType = "PAYMENT",
                        entityId = paymentGlobalId,
                        operationType = "UPSERT",
                        payloadJson = org.json.JSONObject(paymentMap).toString(),
                        clientTransactionId = clientTxId,
                        originatingUserUid = userUid
                    )
                )
                payment
            } else {
                null
            }

            // Execute the single authoritative atomic transaction in Room
            repository.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTransaction,
                saleLinesWithAllocations = saleLinesWithAllocations,
                updatedBatches = updatedBatchesMap.values.toList(),
                ledgerEntries = ledgerEntries,
                outboxRecords = outboxRecords,
                initialPayment = initialPayment
            )

            // IPC Broadcast for savings app integration
            for (cartItem in cartItems) {
                sendSaleIPCBroadcast(
                    context = getApplication(),
                    customerName = customer?.name,
                    amount = cartItem.inventoryItem.price * cartItem.quantity,
                    productName = cartItem.inventoryItem.name,
                    quantity = cartItem.quantity
                )
            }

            // Clinical Audit Logging for Overrides or Prescriptions
            if (!overrideReason.isNullOrBlank() || !prescribingDoctor.isNullOrBlank() || !prescriptionRef.isNullOrBlank()) {
                val auditMsg = StringBuilder("Clinical sale tracing [Tx: $clientTxId]:")
                if (!overrideReason.isNullOrBlank()) auditMsg.append(" [Override: $overrideReason]")
                if (!prescribingDoctor.isNullOrBlank()) auditMsg.append(" [Doctor: $prescribingDoctor]")
                if (!prescriptionRef.isNullOrBlank()) auditMsg.append(" [RxRef: $prescriptionRef]")
                logAuditTrail(
                    action = "POS_CLINICAL_SALE",
                    details = auditMsg.toString(),
                    affectedId = clientTxId
                )
            }

            Result.success(saleTransaction)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun sendSaleIPCBroadcast(
        context: Context,
        customerName: String?,
        amount: Double,
        productName: String,
        quantity: Int
    ) {
        val intent = Intent("com.example.savingsapp.ACTION_UPDATE_TARGET_GOAL").apply {
            // CRITICAL: Explicitly targets the Savings App's dynamic package ID in AI Studio
            setClassName(
                "com.aistudio.ubasave.pqwzvx", 
                "com.example.savingsapp.receivers.SaleReceiver"
            )
            
            // Populate transaction data payload
            putExtra("key_customer_name", customerName ?: "Walk-in Customer")
            putExtra("key_sale_amount", amount)
            putExtra("key_product_name", productName)
            putExtra("key_quantity_sold", quantity)
            putExtra("key_timestamp", System.currentTimeMillis())
            
            // Ensure background/closed apps can successfully wake up and register this
            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
        }
        
        context.sendBroadcast(intent)
    }

    fun createRescueListing(inv: InventoryItem, qty: Int, price: Double, commPercentage: Double, durationDays: Int) {
        viewModelScope.launch {
            val actorUid = getCurrentUserUid()
            val branchId = getActiveBranchId()
            val ownerDeviceId = deviceId
            val deviceModel = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
            val now = System.currentTimeMillis()
            try {
                val validation = com.example.domain.rescue.RescueSecurityValidator.validateCreate(
                    inventory = inv, actorUid = actorUid, ownerDeviceId = ownerDeviceId,
                    quantity = qty, price = price, commissionPercentage = commPercentage,
                    durationDays = durationDays, now = now
                )
                require(validation.valid) { "Rescue listing rejected: ${validation.failure}" }
                require(branchId.isNotBlank() && isUserAuthorizedForBranch(branchId)) { "Unauthorized Rescue branch" }
                val sourceBatch = repository.getBatchesForItemAndBranchDirect(inv.id, branchId).firstOrNull {
                    it.batchNumber.trim() == inv.batchNumber.trim() &&
                        it.status == com.example.data.BatchStatus.ACTIVE &&
                        it.stockQuantity >= qty && it.expiryDate == inv.expiryDate && it.globalId.isNotBlank()
                } ?: throw IllegalStateException("Eligible physical batch not found")
                val firestoreId = "rescue_" + java.util.UUID.randomUUID().toString()
                val data = mapOf<String, Any?>(
                    "firestoreId" to firestoreId, "productName" to inv.name.trim(),
                    "batchNumber" to sourceBatch.batchNumber.trim(), "inventoryItemId" to inv.id,
                    "inventoryItemGlobalId" to inv.globalId, "inventoryBatchId" to sourceBatch.id,
                    "inventoryBatchGlobalId" to sourceBatch.globalId, "quantity" to qty,
                    "expiryDate" to sourceBatch.expiryDate, "sellingPrice" to price,
                    "commissionPercentage" to commPercentage, "rescueDurationDays" to durationDays,
                    "ownerDeviceId" to ownerDeviceId, "ownerDeviceModel" to deviceModel,
                    "ownerUid" to actorUid, "branchId" to branchId, "listedAt" to now, "createdAt" to now,
                    "status" to "Available", "acceptedByDeviceId" to "", "acceptedByDeviceModel" to "",
                    "acceptedAt" to 0L, "claimantUid" to "", "claimantBranchId" to "", "claimedAt" to 0L,
                    "soldAt" to 0L, "profitShareAmount" to 0.0,
                    "ownerLga" to getPharmacyLga(), "ownerState" to getPharmacyState()
                )
                val remote = repository.upsertRemoteDocument("expiry_rescue_listings", firestoreId, data)
                require(remote.isSuccess) { "Rescue listing publication failed" }
                repository.insertRescueListing(RescueListing(
                    firestoreId = firestoreId, productName = inv.name.trim(), batchNumber = sourceBatch.batchNumber.trim(),
                    inventoryItemId = inv.id, inventoryItemGlobalId = inv.globalId, inventoryBatchId = sourceBatch.id,
                    inventoryBatchGlobalId = sourceBatch.globalId, quantity = qty, expiryDate = sourceBatch.expiryDate,
                    sellingPrice = price, commissionPercentage = commPercentage, rescueDurationDays = durationDays,
                    ownerDeviceId = ownerDeviceId, ownerDeviceModel = deviceModel, ownerUid = actorUid,
                    branchId = branchId, listedAt = now, status = "Available",
                    ownerLga = getPharmacyLga(), ownerState = getPharmacyState()
                ))
            } catch (e: Exception) {
                android.util.Log.w("PharmacyViewModel", "Rescue listing failed", e)
            }
        }
    }

    fun retractRescueListing(listing: RescueListing) {
        viewModelScope.launch {
            if (listing.firestoreId.isEmpty()) return@launch
            try {
                // Firestore is authoritative for marketplace publication state.
                // Never delete the local listing first: if the remote mutation
                // fails, doing so creates a false local retraction and can hide
                // a listing that is still claimable by another pharmacy.
                val remoteResult = repository.deleteRemoteDocument(
                    "expiry_rescue_listings",
                    listing.firestoreId
                )
                remoteResult.fold(
                    onSuccess = {
                        // Only remove the local projection after the authoritative
                        // remote delete succeeds. A retry is safe if the worker/UI
                        // is interrupted after the remote delete.
                        repository.deleteRescueListingByFirestoreId(listing.firestoreId)
                    },
                    onFailure = { error ->
                        android.util.Log.w(
                            "PharmacyViewModel",
                            "Rescue listing retraction rejected; local listing retained",
                            error
                        )
                    }
                )
            } catch (e: Exception) {
                android.util.Log.w(
                    "PharmacyViewModel",
                    "Rescue listing retraction failed; local listing retained",
                    e
                )
            }
        }
    }

    fun acceptRescueListing(listing: RescueListing, onFinished: (Boolean, String) -> Unit = { _, _ -> }) {
        viewModelScope.launch {
            val deviceModel = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
            if (listing.firestoreId.isEmpty()) {
                onFinished(false, "Invalid listing document reference.")
                return@launch
            }

            try {
                val result = repository.claimRescueListing(listing.firestoreId, getCurrentUserUid(), getActiveBranchId(), deviceId, deviceModel)
                result.fold(
                    onSuccess = { success ->
                        if (success) {
                            val matched = repository.getRescueListingByFirestoreId(listing.firestoreId)
                            if (matched != null) {
                                repository.insertRescueListing(
                                    matched.copy(
                                        status = "Accepted",
                                        acceptedByDeviceId = deviceId,
                                        acceptedByDeviceModel = deviceModel,
                                        acceptedAt = System.currentTimeMillis()
                                    )
                                )
                            }
                            onFinished(true, "Rescue listing secured successfully!")
                        } else {
                            val matched = repository.getRescueListingByFirestoreId(listing.firestoreId)
                            if (matched != null) {
                                repository.insertRescueListing(
                                    matched.copy(
                                        status = "Claimed_Other"
                                    )
                                )
                            }
                            onFinished(false, "Transaction failed: This medicine listing was already claimed by another pharmacy.")
                        }
                    },
                    onFailure = { e ->
                        onFinished(false, "Network error: ${e.localizedMessage ?: "Could not verify claim status."}")
                    }
                )
            } catch (e: Exception) {
                e.printStackTrace()
                onFinished(false, "Network error: ${e.localizedMessage ?: "Could not verify claim status."}")
            }
        }
    }

    fun receiveRescueStock(listing: RescueListing, onFinished: (Boolean, String) -> Unit = { _, _ -> }) {
        viewModelScope.launch {
            try {
                val actorUid = getCurrentUserUid()
                val branchId = getActiveBranchId()
                val result = RescueHandoffCoordinator(repository).receive(listing, actorUid, branchId)
                when (result) {
                    is RescueHandoffCoordinator.Result.Received -> {
                        val remote = repository.recordRescueHandoffAtomic(
                            listingId = listing.firestoreId,
                            transferId = result.transferId,
                            claimantUid = actorUid,
                            claimantBranchId = branchId,
                            sourceBranchId = listing.branchId,
                            sourceInventoryItemId = listing.inventoryItemId,
                            sourceBatchGlobalId = listing.inventoryBatchGlobalId,
                            destinationBranchId = branchId,
                            destinationInventoryItemId = result.custody.inventoryItemId,
                            quantity = listing.quantity
                        )
                        if (remote.isSuccess && remote.getOrNull() == true) {
                            repository.pharmacyDao.getOutboxRecordByClientTxId(result.transferId)?.let { outbox ->
                                repository.pharmacyDao.updateOutboxRecord(
                                    outbox.copy(
                                        status = "SYNCED",
                                        lastAttemptAt = System.currentTimeMillis(),
                                        errorMessage = null
                                    )
                                )
                            }
                            repository.insertRescueListing(
                                listing.copy(status = "In custody")
                            )
                            onFinished(true, "Stock received into custody.")
                        } else {
                            onFinished(false, "Stock was received locally; remote handoff confirmation is pending.")
                        }
                    }
                    is RescueHandoffCoordinator.Result.AlreadyReceived -> {
                        val custody = result.custody
                        val remote = repository.recordRescueHandoffAtomic(
                            listingId = listing.firestoreId,
                            transferId = custody.clientTransactionId,
                            claimantUid = actorUid,
                            claimantBranchId = branchId,
                            sourceBranchId = custody.sourceBranchId,
                            sourceInventoryItemId = listing.inventoryItemId,
                            sourceBatchGlobalId = custody.inventoryBatchGlobalId,
                            destinationBranchId = branchId,
                            destinationInventoryItemId = custody.inventoryItemId,
                            quantity = custody.quantityReceived
                        )
                        if (remote.isSuccess && remote.getOrNull() == true) {
                            repository.pharmacyDao.getOutboxRecordByClientTxId(custody.clientTransactionId)?.let { outbox ->
                                repository.pharmacyDao.updateOutboxRecord(
                                    outbox.copy(
                                        status = "SYNCED",
                                        lastAttemptAt = System.currentTimeMillis(),
                                        errorMessage = null
                                    )
                                )
                            }
                            repository.insertRescueListing(listing.copy(status = "In custody"))
                            onFinished(true, "Stock is already in custody.")
                        } else {
                            onFinished(false, "Stock is in local custody; remote handoff confirmation is still pending.")
                        }
                    }
                                    }
            } catch (e: Exception) {
                onFinished(false, e.localizedMessage ?: "Could not receive Rescue stock.")
            }
        }
    }

    fun sellRescueCustody(custody: RescueCustody, qtyToSell: Int, customer: Customer?, onFinished: (Boolean, String) -> Unit = { _, _ -> }) {
        viewModelScope.launch {
            try {
                val branchId = getActiveBranchId()
                val actorUid = getCurrentUserUid()
                require(branchId.isNotBlank() && actorUid.isNotBlank()) { "Authenticated branch context is required" }
                require(custody.recipientBranchId == branchId && custody.claimantUid == actorUid) { "Rescue custody does not belong to this user/branch" }
                require(custody.status == "IN_CUSTODY" && qtyToSell > 0 && qtyToSell <= custody.quantityRemaining) { "Invalid Rescue custody sale" }
                val item = repository.getInventoryItemById(custody.inventoryItemId) ?: throw IllegalStateException("Rescued inventory item is missing")
                require(item.branchId == branchId) { "Rescued inventory branch mismatch" }
                val batch = repository.getBatchByIdAndBranchDirect(custody.inventoryBatchId, branchId) ?: throw IllegalStateException("Rescued inventory batch is missing")
                require(batch.globalId == custody.inventoryBatchGlobalId) { "Rescued batch identity mismatch" }
                require(batch.stockQuantity >= qtyToSell && batch.expiryDate > System.currentTimeMillis()) { "Rescued stock is unavailable or expired" }
                val now = System.currentTimeMillis()
                val unitPrice = custody.rescueSaleUnitPrice
                require(unitPrice > 0.0) { "Rescue custody has no valid agreed sale price" }
                val revenue = unitPrice * qtyToSell
                val txId = "RESCUE_SALE_"+branchId+"_"+now+"_"+UUID.randomUUID().toString().take(8)
                val sale = MedicationSale(
                    productName = custody.productName, brand = "Rescued stock", genericName = custody.productName,
                    category = "Rescue Marketplace", quantitySold = qtyToSell, dateSold = now,
                    pharmacyNode = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
                    patientAge = customer?.age ?: 0, patientGender = customer?.gender ?: "",
                    patientState = customer?.state ?: "", patientLga = customer?.lga ?: "", patientCity = customer?.city ?: "",
                    salePrice = revenue, batchNumber = custody.batchNumber, clientTransactionId = txId, branchId = branchId
                )
                val updatedQty = custody.quantityRemaining - qtyToSell
                val updatedCustody = custody.copy(quantityRemaining = updatedQty, status = if (updatedQty == 0) "SOLD" else "IN_CUSTODY", updatedAt = now)
                val updatedBatchQty = batch.stockQuantity - qtyToSell
                val updatedBatch = batch.copy(stockQuantity = updatedBatchQty, status = if (updatedBatchQty == 0) com.example.data.BatchStatus.DEPLETED else batch.status, version = batch.version + 1L, updatedAt = now)
                val activeTotal = repository.getBatchesForItemAndBranchDirect(item.id, branchId).filter { it.status == com.example.data.BatchStatus.ACTIVE && it.id != batch.id }.sumOf { it.stockQuantity } + updatedBatchQty
                val updatedItem = item.copy(stockQuantity = activeTotal, totalSoldQuantity = item.totalSoldQuantity + qtyToSell, lastSoldDate = now, lastUpdated = now)
                val outbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId, entityType = "SALE", entityId = txId, operationType = "SALE_SYNC",
                    payloadJson = org.json.JSONObject(mapOf(
                        "productName" to sale.productName,
                        "quantitySold" to sale.quantitySold,
                        "dateSold" to sale.dateSold,
                        "salePrice" to sale.salePrice,
                        "batchNumber" to sale.batchNumber,
                        "clientTransactionId" to txId,
                        "branchId" to branchId,
                        "originatingUserUid" to actorUid,
                        // Explicitly mark the sibling generic outbox as Rescue.
                        // CloudSyncWorker must route this sale through the dedicated
                        // atomic RESCUE_SALE transaction instead of generic upsert.
                        "rescueSale" to true,
                        "rescueSaleEventId" to txId,
                        "rescueListingId" to custody.firestoreListingId
                    )).toString(),
                    clientTransactionId = txId, originatingUserUid = actorUid
                )
                val rescueConfirmationOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "RESCUE_SALE",
                    entityId = custody.firestoreListingId,
                    operationType = "RESCUE_SALE_CONFIRM",
                    payloadJson = org.json.JSONObject(mapOf(
                        "listingId" to custody.firestoreListingId,
                        "saleTransactionId" to txId,
                        "claimantUid" to actorUid,
                        "claimantBranchId" to branchId,
                        "quantity" to qtyToSell,
                        // The atomic remote transaction consumes from the
                        // current destination batch. These expectations therefore refer
                        // to the pre-sale remote state, not the post-sale local snapshot.
                        "expectedBatchVersion" to batch.version,
                        "expectedBatchStock" to batch.stockQuantity
                    )).toString(),
                    clientTransactionId = "$txId:RESCUE",
                    originatingUserUid = actorUid
                )
                repository.recordRescueCustodySaleTransaction(custody, updatedCustody, batch, updatedBatch, item, updatedItem, sale, outbox, rescueConfirmationOutbox)
                // Do not pre-write the post-sale inventory to Firestore here.
                // recordRescueSale is the authoritative atomic transaction and must
                // consume the pre-sale remote batch exactly once while creating the
                // Rescue event and canonical medication sale. Pre-writing updated
                // stock would either race that transaction or cause a double decrement.
                val remote = repository.recordRescueSale(
                    custody.firestoreListingId, txId, actorUid, branchId, qtyToSell,
                    batch.version, batch.stockQuantity
                )
                onFinished(
                    true,
                    if (remote.isSuccess && remote.getOrNull() == true)
                        "Rescue sale recorded."
                    else
                        "Sale recorded locally; Rescue confirmation is pending."
                )
            } catch (e: Exception) {
                onFinished(false, e.localizedMessage ?: "Could not record Rescue sale.")
            }
        }
    }

    suspend fun getRescueSaleEventsForListing(listingId: String): Result<List<Map<String, Any>>> =
        repository.getRemoteDocumentsWhereEquals("rescue_sale_events", "listingId", listingId)

    suspend fun getRescueSettlementAllocation(saleEventId: String): Result<Map<String, Any>?> =
        repository.getRemoteDocument("rescue_settlement_allocations", saleEventId)

    fun settleRescueSale(
        listingId: String,
        saleEventId: String,
        settlementId: String,
        onFinished: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch {
            try {
                val sourceBranchId = getActiveBranchId()
                val actorUid = getCurrentUserUid()
                require(sourceBranchId.isNotBlank() && actorUid.isNotBlank()) { "Authenticated source branch context is required" }
                require(listingId.isNotBlank() && saleEventId.isNotBlank() && settlementId.isNotBlank()) {
                    "Complete Rescue settlement identity is required"
                }

                val outbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = sourceBranchId,
                    entityType = "RESCUE_SETTLEMENT",
                    entityId = settlementId,
                    operationType = "RESCUE_SETTLEMENT_CONFIRM",
                    payloadJson = org.json.JSONObject(mapOf(
                        "settlementId" to settlementId,
                        "listingId" to listingId,
                        "saleEventId" to saleEventId,
                        "actorUid" to actorUid,
                        "sourceBranchId" to sourceBranchId
                    )).toString(),
                    clientTransactionId = settlementId,
                    originatingUserUid = actorUid
                )
                repository.insertRescueAuthoritativeOutboxIfAbsent(outbox)

                val remote = repository.recordRescueSettlementAtomic(
                    settlementId = settlementId,
                    listingId = listingId,
                    saleEventId = saleEventId,
                    actorUid = actorUid,
                    sourceBranchId = sourceBranchId
                )
                if (remote.isSuccess && remote.getOrNull() == true) {
                    repository.getRescueSettlementOutbox(settlementId)?.let { queued ->
                        repository.updateOutboxRecord(
                            queued.copy(
                                status = "SYNCED",
                                lastAttemptAt = System.currentTimeMillis(),
                                errorMessage = null
                            )
                        )
                    }
                }
                onFinished(
                    remote.isSuccess && remote.getOrNull() == true,
                    if (remote.isSuccess && remote.getOrNull() == true)
                        "Rescue settlement committed."
                    else
                        "Settlement queued locally; remote confirmation is pending."
                )
            } catch (e: Exception) {
                onFinished(false, e.localizedMessage ?: "Could not create Rescue settlement.")
            }
        }
    }

    fun logAdminAction(admin: String, action: String, nodeId: String, nodeModel: String, reason: String) {
        viewModelScope.launch {
            recordAdminAction(admin, action, nodeId, nodeModel, reason)
        }
    }

    fun updateNodeStatus(
        nodeId: String,
        action: String,
        reason: String,
        onFinished: ((Boolean, String) -> Unit)? = null
    ) {
        val cleanNodeId = nodeId.trim()
        if (cleanNodeId.isEmpty()) {
            onFinished?.invoke(false, "Node ID cannot be empty.")
            return
        }

        val authUser = authRepository.getCurrentUser()
        val isSystemAdmin = isCurrentUserSystemAdmin()

        if (!isSystemAdmin || authUser == null) {
            val errorMsg = "Unauthorized: Only System Administrators can modify node status."
            onFinished?.invoke(false, errorMsg)
            return
        }

        val resolvedVal = when (action) {
            "SUSPEND" -> true
            "REACTIVATE" -> false
            else -> false
        }

        val adminActor = authUser.displayName?.takeIf { it.isNotBlank() }
            ?: authUser.email?.takeIf { it.isNotBlank() }
            ?: authUser.uid

        viewModelScope.launch {
            try {
                val updateResult = repository.updateNodeStatus(cleanNodeId, resolvedVal, reason)
                if (updateResult.isFailure) {
                    onFinished?.invoke(false, updateResult.exceptionOrNull()?.localizedMessage ?: "Failed to update node status.")
                    return@launch
                }

                val auditResult = recordAdminAction(
                    admin = adminActor,
                    action = if (resolvedVal) "SUSPEND_NODE" else "REACTIVATE_NODE",
                    nodeId = cleanNodeId,
                    nodeModel = "Device $cleanNodeId",
                    reason = reason
                )
                if (auditResult.isSuccess) {
                    onFinished?.invoke(true, "Node status updated successfully.")
                } else {
                    onFinished?.invoke(false, auditResult.exceptionOrNull()?.localizedMessage ?: "Failed to complete audit log.")
                }
            } catch (e: Exception) {
                e.printStackTrace()
                onFinished?.invoke(false, e.localizedMessage ?: "Failed to update node status.")
            }
        }
    }

    fun forceSyncNode(
        nodeId: String,
        modelName: String,
        onFinished: (Boolean, String) -> Unit
    ) {
        val cleanNodeId = nodeId.trim()
        if (cleanNodeId.isEmpty()) {
            onFinished(false, "Node ID cannot be empty.")
            return
        }

        val authUser = authRepository.getCurrentUser()
        val isSystemAdmin = isCurrentUserSystemAdmin()

        if (!isSystemAdmin || authUser == null) {
            onFinished(false, "Unauthorized: Only System Administrators can force node sync.")
            return
        }

        val adminActor = authUser.displayName?.takeIf { it.isNotBlank() }
            ?: authUser.email?.takeIf { it.isNotBlank() }
            ?: authUser.uid

        val currentTime = System.currentTimeMillis()
        viewModelScope.launch {
            try {
                val payload = mapOf(
                    "deviceId" to cleanNodeId,
                    "deviceModel" to modelName,
                    "aiContentEnabled" to true,
                    "carefluxAiEnabled" to true,
                    "lastActive" to currentTime
                )
                val result = repository.upsertRemoteDocument("device_configs", cleanNodeId, payload)
                if (result.isFailure) {
                    onFinished(false, result.exceptionOrNull()?.localizedMessage ?: "Failed to force sync node.")
                    return@launch
                }

                val auditResult = recordAdminAction(
                    admin = adminActor,
                    action = "FORCE_SYNC_NODE",
                    nodeId = cleanNodeId,
                    nodeModel = modelName,
                    reason = "Manual Admin Force Sync"
                )

                if (auditResult.isSuccess) {
                    val sdf = java.text.SimpleDateFormat("MMMM d, yyyy, h:mm:ss a", java.util.Locale.getDefault()).apply {
                        timeZone = java.util.TimeZone.getTimeZone("Africa/Lagos")
                    }
                    val dateString = sdf.format(java.util.Date(currentTime))
                    onFinished(true, "Node sync forced: $dateString")
                } else {
                    onFinished(false, auditResult.exceptionOrNull()?.localizedMessage ?: "Failed to complete audit log.")
                }
            } catch (e: Exception) {
                e.printStackTrace()
                onFinished(false, e.localizedMessage ?: "Failed to force sync node.")
            }
        }
    }

    fun toggleCarefluxAi(
        nodeId: String,
        modelName: String,
        newAiVal: Boolean,
        onFinished: (Boolean, String) -> Unit
    ) {
        val cleanNodeId = nodeId.trim()
        if (cleanNodeId.isEmpty()) {
            onFinished(false, "Node ID cannot be empty.")
            return
        }

        val authUser = authRepository.getCurrentUser()
        val isSystemAdmin = isCurrentUserSystemAdmin()

        if (!isSystemAdmin || authUser == null) {
            onFinished(false, "Unauthorized: Only System Administrators can toggle AI support.")
            return
        }

        val adminActor = authUser.displayName?.takeIf { it.isNotBlank() }
            ?: authUser.email?.takeIf { it.isNotBlank() }
            ?: authUser.uid

        viewModelScope.launch {
            try {
                val toggleResult = repository.toggleCarefluxAi(cleanNodeId, newAiVal)
                if (toggleResult.isFailure) {
                    onFinished(false, toggleResult.exceptionOrNull()?.localizedMessage ?: "Failed to toggle Careflux AI.")
                    return@launch
                }

                val auditResult = recordAdminAction(
                    admin = adminActor,
                    action = if (newAiVal) "ENABLE_AI_SUPPORT" else "DISABLE_AI_SUPPORT",
                    nodeId = cleanNodeId,
                    nodeModel = modelName,
                    reason = "Manual Admin Configuration override"
                )
                if (auditResult.isSuccess) {
                    onFinished(true, if (newAiVal) "Careflux AI enabled for node." else "Careflux AI muted for node.")
                } else {
                    onFinished(false, auditResult.exceptionOrNull()?.localizedMessage ?: "Failed to complete audit log.")
                }
            } catch (e: Exception) {
                e.printStackTrace()
                onFinished(false, e.localizedMessage ?: "Failed to toggle Careflux AI.")
            }
        }
    }

    fun saveOrUpdateDeviceConfig() {
        viewModelScope.launch {
            try {
                val user = authRepository.getCurrentUser()
                val activeBranchId = _currentPharmacistBranchId.value
                val persistedBranchId = deviceRepository.getDeviceBranchId()
                val effectiveBranchId = persistedBranchId ?: activeBranchId

                if (persistedBranchId == null && !activeBranchId.isNullOrBlank()) {
                    deviceRepository.setDeviceBranchId(activeBranchId)
                }

                val deviceModel = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"

                val dataMap = hashMapOf<String, Any>(
                    "deviceId" to deviceId,
                    "deviceModel" to deviceModel,
                    "aiContentEnabled" to true,
                    "carefluxAiEnabled" to true,
                    "lastActive" to System.currentTimeMillis(),
                    "pharmacyName" to getPharmacyName(),
                    "lga" to getPharmacyLga(),
                    "state" to getPharmacyState()
                )
                if (!effectiveBranchId.isNullOrBlank()) {
                    dataMap["branchId"] = effectiveBranchId
                }
                if (user != null) {
                    dataMap["ownerEmail"] = user.email.orEmpty()
                    dataMap["ownerName"] = user.displayName.orEmpty()
                    dataMap["ownerUid"] = user.uid

                    try {
                        repository.upsertRemoteDocument(
                            "registered_pharmacists",
                            user.uid,
                            mapOf(
                                "uid" to user.uid,
                                "email" to user.email.orEmpty(),
                                "displayName" to (user.displayName ?: user.email?.substringBefore("@") ?: "Staff Pharmacist"),
                                "pharmacyName" to getPharmacyName(),
                                "lga" to getPharmacyLga(),
                                "state" to getPharmacyState()
                            )
                        )
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }

                repository.upsertRemoteDocument("device_configs", deviceId, dataMap)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun clearAllData() = viewModelScope.launch {
        repository.clearAllData()
        prefs.edit()
            .remove("cached_branch_id")
            .remove("cached_role")
            .remove("cached_user_name")
            .apply()
    }

    // --- Production Twilio Multi-Channel Messaging Gateway ---
    suspend fun sendTwilioMessage(
        phone: String,
        messageContent: String,
        messageType: String = "General",
        medicationIdOrKey: String = "general",
        forceOverrideQuietHours: Boolean = false,
        templateContentSid: String? = null
    ): com.example.util.TwilioMessagingManager.DispatchResult {
        val branchId = getActiveBranchId()
        val userUid = getCurrentUserUid()
        if (branchId.isBlank() || userUid.isBlank()) {
            return com.example.util.TwilioMessagingManager.DispatchResult.Failed(
                "Authentication required: Active branch context and verified user identity must be present."
            )
        }
        return com.example.util.TwilioMessagingManager.dispatchMessage(
            context = getApplication(),
            dao = com.example.data.PharmacyDatabase.getDatabase(getApplication()).pharmacyDao(),
            rawPhone = phone,
            messageContent = messageContent,
            messageType = messageType,
            medicationIdOrKey = medicationIdOrKey,
            forceOverrideQuietHours = forceOverrideQuietHours,
            templateContentSid = templateContentSid,
            branchId = branchId,
            userUid = userUid
        )
    }

    suspend fun sendTwilioRefillReminder(
        patientName: String,
        phone: String,
        medicationName: String,
        dateStr: String,
        cost: Double,
        medicationId: Long = 0L,
        forceSend: Boolean = false
    ): com.example.util.TwilioMessagingManager.DispatchResult {
        val formattedCost = "%,.2f".format(cost)
        val message = "CareFlux Refill Notice:\nHello $patientName, your medication $medicationName is due for refill on $dateStr (Est. Cost: ₦$formattedCost). Stay consistent with your therapy! Reply or visit CareFlux Pharmacy to confirm."
        return sendTwilioMessage(
            phone = phone,
            messageContent = message,
            messageType = "Refill Reminder",
            medicationIdOrKey = medicationId.toString(),
            forceOverrideQuietHours = forceSend,
            templateContentSid = com.example.data.TwilioConstants.TEMPLATE_REFILL_SID
        )
    }

    suspend fun sendTwilioWelfareCheck(
        patientName: String,
        phone: String,
        wellnessQuestion: String
    ): com.example.util.TwilioMessagingManager.DispatchResult {
        val message = "CareFlux Health Check:\nHello $patientName, CareFlux Pharmacy checking up on your recovery! $wellnessQuestion Reply if you need any clinical guidance."
        return sendTwilioMessage(
            phone = phone,
            messageContent = message,
            messageType = "Welfare Check",
            medicationIdOrKey = "welfare_${System.currentTimeMillis()}"
        )
    }

    suspend fun sendTwilioDispenseConfirmation(
        patientName: String,
        phone: String,
        itemsSummary: String,
        amount: Double
    ): com.example.util.TwilioMessagingManager.DispatchResult {
        val formattedAmount = "%,.2f".format(amount)
        val message = "CareFlux Receipt Alert:\nDear $patientName, your prescription ($itemsSummary) was successfully dispensed. Total: ₦$formattedAmount. Thank you for choosing CareFlux Pharmacy!"
        return sendTwilioMessage(
            phone = phone,
            messageContent = message,
            messageType = "Dispense Receipt",
            medicationIdOrKey = "receipt_${System.currentTimeMillis()}",
            forceOverrideQuietHours = true // Immediate transactional receipt
        )
    }

    fun insertCustomSmsLog(log: com.example.data.OutboundSmsLog) {
        viewModelScope.launch {
            repository.insertSmsLog(log)
        }
    }

    fun clearAllSmsLogs() {
        viewModelScope.launch {
            repository.clearSmsLogs()
        }
    }

    fun submitKeyRequest() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val requestData = hashMapOf(
                    "deviceId" to deviceId,
                    "pharmacyName" to getPharmacyName(),
                    "lga" to getPharmacyLga(),
                    "state" to getPharmacyState(),
                    "requestedAt" to System.currentTimeMillis(),
                    "status" to "PENDING",
                    "geminiKey" to ""
                )
                repository.upsertRemoteDocument("key_creation_requests", deviceId, requestData)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun approveKeyRequest(targetDeviceId: String, gemini: String) {
        val authUser = authRepository.getCurrentUser()
        val isSystemAdmin = isCurrentUserSystemAdmin()
        if (!isSystemAdmin || authUser == null) {
            return
        }
        val adminActor = authUser.displayName?.takeIf { it.isNotBlank() }
            ?: authUser.email?.takeIf { it.isNotBlank() }
            ?: authUser.uid

        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val res1 = repository.upsertRemoteDocument(
                    "key_creation_requests",
                    targetDeviceId,
                    mapOf(
                        "status" to "APPROVED",
                        "geminiKey" to gemini
                    )
                )
                
                val res2 = repository.upsertRemoteDocument(
                    "device_configs",
                    targetDeviceId,
                    mapOf(
                        "customGeminiApiKey" to gemini
                    )
                )
                
                if (res1.isSuccess && res2.isSuccess) {
                    val logId = java.util.UUID.randomUUID().toString()
                    repository.upsertRemoteDocument(
                        "admin_audit_logs",
                        logId,
                        mapOf(
                            "id" to logId,
                            "adminName" to adminActor,
                            "action" to "APPROVE_KEYS",
                            "affectedNodeId" to targetDeviceId,
                            "affectedNodeModel" to "Personal Keys Issued",
                            "reason" to "Custom API Keys request approved and provisioned.",
                            "timestamp" to System.currentTimeMillis()
                        )
                    )
                    repository.insertAdminAuditLog(
                        AdminAuditLog(
                            adminName = adminActor,
                            actionPerformed = "APPROVE_KEYS",
                            timestamp = System.currentTimeMillis(),
                            affectedNodeId = targetDeviceId,
                            affectedNodeModel = "Personal Keys Issued",
                            reason = "Custom API Keys request approved and provisioned."
                        )
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun rejectKeyRequest(targetDeviceId: String, rationale: String) {
        val authUser = authRepository.getCurrentUser()
        val isSystemAdmin = isCurrentUserSystemAdmin()
        if (!isSystemAdmin || authUser == null) {
            return
        }
        val adminActor = authUser.displayName?.takeIf { it.isNotBlank() }
            ?: authUser.email?.takeIf { it.isNotBlank() }
            ?: authUser.uid

        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val res = repository.upsertRemoteDocument(
                    "key_creation_requests",
                    targetDeviceId,
                    mapOf("status" to "REJECTED")
                )
                if (res.isSuccess) {
                    val logId = java.util.UUID.randomUUID().toString()
                    repository.upsertRemoteDocument(
                        "admin_audit_logs",
                        logId,
                        mapOf(
                            "id" to logId,
                            "adminName" to adminActor,
                            "action" to "REJECT_KEYS",
                            "affectedNodeId" to targetDeviceId,
                            "affectedNodeModel" to "Personal Keys Denied",
                            "reason" to "Keys request rejected: $rationale",
                            "timestamp" to System.currentTimeMillis()
                        )
                    )
                    repository.insertAdminAuditLog(
                        AdminAuditLog(
                            adminName = adminActor,
                            actionPerformed = "REJECT_KEYS",
                            timestamp = System.currentTimeMillis(),
                            affectedNodeId = targetDeviceId,
                            affectedNodeModel = "Personal Keys Denied",
                            reason = "Keys request rejected: $rationale"
                        )
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun seedSimulationNodesAndSales() {
        viewModelScope.launch {
            try {
                val nodes = listOf(
                    mapOf(
                        "uid" to "sim_node_1",
                        "deviceId" to "sim_device_1",
                        "displayName" to "CitiCare Kosofe Pharmacy",
                        "pharmacyName" to "CitiCare Kosofe Pharmacy",
                        "deviceModel" to "Infinix Note 30",
                        "lga" to "Kosofe",
                        "state" to "Lagos",
                        "registeredAt" to System.currentTimeMillis()
                    ),
                    mapOf(
                        "uid" to "sim_node_2",
                        "deviceId" to "sim_device_2",
                        "displayName" to "Careflux Ikeja Central",
                        "pharmacyName" to "Careflux Ikeja Central",
                        "deviceModel" to "TECNO Camon 20",
                        "lga" to "Ikeja",
                        "state" to "Lagos",
                        "registeredAt" to System.currentTimeMillis()
                    ),
                    mapOf(
                        "uid" to "sim_node_3",
                        "deviceId" to "sim_device_3",
                        "displayName" to "Surulere Co-op Health",
                        "pharmacyName" to "Surulere Co-op Health",
                        "deviceModel" to "Xiaomi Redmi Note 12",
                        "lga" to "Surulere",
                        "state" to "Lagos",
                        "registeredAt" to System.currentTimeMillis()
                    )
                )

                for (node in nodes) {
                    repository.upsertRemoteDocument("registered_pharmacists", node["uid"].toString(), node)
                }

                // 2. Seed Related Medication Sales to showcase demand probability matching
                val sales = listOf(
                    // Sales for Ikeja node (high SKU demand for 'Coartem' / Antimalarials)
                    mapOf(
                        "productName" to "Coartem 80/480",
                        "brand" to "Novartis",
                        "genericName" to "Artemether/Lumefantrine",
                        "category" to "Antimalarials",
                        "quantitySold" to 45,
                        "dateSold" to System.currentTimeMillis() - 86400000L * 3, // 3 days ago
                        "pharmacyNode" to "TECNO Camon 20", // Matches Node 2
                        "patientState" to "Lagos",
                        "patientLga" to "Ikeja",
                        "salePrice" to 112500.0
                    ),
                    // Sales for Kosofe node (moderate class affinity for 'Antimalarials' in Kosofe)
                    mapOf(
                        "productName" to "Amatem Softgel",
                        "brand" to "Elbe",
                        "genericName" to "Artemether/Lumefantrine",
                        "category" to "Antimalarials",
                        "quantitySold" to 22,
                        "dateSold" to System.currentTimeMillis() - 86400000L * 5,
                        "pharmacyNode" to "Infinix Note 30", // Matches Node 1
                        "patientState" to "Lagos",
                        "patientLga" to "Kosofe",
                        "salePrice" to 44000.0
                    )
                )

                val seedBranchId = _currentPharmacistBranchId.value ?: ""
                for ((idx, sale) in sales.withIndex()) {
                    val dateSold = sale["dateSold"] as? Long ?: System.currentTimeMillis()
                    val clientTxId = "SALE_SEED_${seedBranchId}_${dateSold}_$idx"
                    val mutableSale = sale.toMutableMap()
                    mutableSale["branchId"] = seedBranchId
                    mutableSale["clientTransactionId"] = clientTxId
                    repository.upsertRemoteDocument("medication_sales", clientTxId, mutableSale)
                }

                android.util.Log.d("PharmacyViewModel", "Simulated cooperative nodes and sales successfully seeded!")

            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    // --- Branch Realtime Synchronization, Security & Auditing Logic ---
    
    fun handleUserAuthenticated(user: com.example.data.auth.AuthUser) {
        try {
            userProfileJob?.cancel()
            userBranchAccessJob?.cancel()

            // 1. Remote -> Local branch access reconciliation
            userBranchAccessJob = viewModelScope.launch {
                try {
                    val remoteAccessResult = repository.getUserBranchAccessRemote(user.uid)
                    if (remoteAccessResult.isSuccess) {
                        val list = remoteAccessResult.getOrNull() ?: emptyList()
                        if (list.isNotEmpty()) {
                            val localUser = repository.getOrCreateLocalUser(
                                globalId = user.uid,
                                fullName = user.displayName ?: "Staff Pharmacist",
                                role = "Pharmacist"
                            )
                            val remoteBranchIds = list.mapNotNull { (it["branchId"] as? String)?.trim() }.filter { it.isNotBlank() }.toSet()
                            if (remoteBranchIds.isNotEmpty()) {
                                val currentLocalAccess = repository.getUserBranchAccessDirect(localUser.id)
                                for (access in currentLocalAccess) {
                                    if (access.branchId !in remoteBranchIds) {
                                        repository.deleteUserBranchAccess(localUser.id, access.branchId)
                                    }
                                }
                            }
                            for (item in list) {
                                val bId = (item["branchId"] as? String)?.trim() ?: ""
                                if (bId.isNotBlank()) {
                                    val isPrimary = item["isPrimary"] as? Boolean ?: false
                                    repository.ensureUserBranchAccess(localUser.id, bId, isPrimary = isPrimary)
                                }
                            }
                            startObservingAuthorizedBranches()
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.w("PharmacyViewModel", "One-shot branch access reconciliation error: ${e.localizedMessage}")
                }

                repository.observeUserBranchAccessRemote(user.uid)
                    .catch { e -> android.util.Log.w("PharmacyViewModel", "observeUserBranchAccessRemote failed: ${e.localizedMessage}") }
                    .collect { remoteList ->
                        val localUser = repository.getOrCreateLocalUser(
                            globalId = user.uid,
                            fullName = user.displayName ?: "Staff Pharmacist",
                            role = "Pharmacist"
                        )
                        val remoteBranchIds = remoteList.mapNotNull { (it["branchId"] as? String)?.trim() }.filter { it.isNotBlank() }.toSet()
                        val currentLocalAccess = repository.getUserBranchAccessDirect(localUser.id)
                        var accessChanged = false
                        for (access in currentLocalAccess) {
                            if (access.branchId !in remoteBranchIds) {
                                repository.deleteUserBranchAccess(localUser.id, access.branchId)
                                accessChanged = true
                            }
                        }
                        for (item in remoteList) {
                            val bId = (item["branchId"] as? String)?.trim() ?: ""
                            if (bId.isNotBlank()) {
                                val isPrimary = item["isPrimary"] as? Boolean ?: false
                                val existing = repository.getUserBranchAccessForBranch(localUser.id, bId)
                                if (existing == null || existing.isPrimary != isPrimary) {
                                    repository.ensureUserBranchAccess(localUser.id, bId, isPrimary = isPrimary)
                                    accessChanged = true
                                }
                            }
                        }
                        if (accessChanged || _authorizedBranches.value.isEmpty()) {
                            startObservingAuthorizedBranches()
                        }
                    }
            }

            userProfileJob = viewModelScope.launch {
                repository.observePharmacist(user.uid)
                    .catch { e ->
                        android.util.Log.w("PharmacyViewModel", "observePharmacist failed: ${e.localizedMessage}")
                        _isSystemAdmin.value = false
                    }
                    .collect { snapshot ->
                    try {
                        if (snapshot != null) {
                            val bId = snapshot["branchId"] as? String ?: ""
                            val activeBId = snapshot["activeBranchId"] as? String ?: bId
                            val bName = snapshot["branchName"] as? String ?: "Careflux Rx"
                            val activeBName = snapshot["activeBranchName"] as? String ?: bName
                            val role = snapshot["role"] as? String ?: "Pharmacist"
                            val isApproved = snapshot["isApproved"] as? Boolean ?: true
                            val isSuspended = snapshot["isSuspended"] as? Boolean ?: false
                            val isSysAdmin = snapshot["isSystemAdmin"] as? Boolean ?: false
                            _isSystemAdmin.value = isSysAdmin
                            val effectiveActive = isApproved && !isSuspended
                            val displayName = snapshot["displayName"] as? String ?: user.displayName ?: "Staff Pharmacist"
                            val phoneNumber = snapshot["phoneNumber"] as? String ?: "+2348000000000"

                            val effectiveRole = if (effectiveActive) role else "Inactive"
                            _currentPharmacistRole.value = effectiveRole
                            _currentPharmacistName.value = displayName
                            _currentPharmacistPhone.value = phoneNumber
                            _isProfileLoading.value = false

                            viewModelScope.launch {
                                try {
                                    // 1. Ensure local User in Room
                                    val localUser = repository.getOrCreateLocalUser(
                                        globalId = user.uid,
                                        fullName = displayName,
                                        phoneNumber = phoneNumber,
                                        role = role
                                    )
                                    if (localUser.isActive != effectiveActive || localUser.role != role) {
                                        repository.updateLocalUser(localUser.copy(isActive = effectiveActive, role = role, updatedAt = System.currentTimeMillis()))
                                    }

                                    // 2. Compatibility path for single-branch user: seed UserBranchAccess if bId is present
                                    if (bId.isNotBlank()) {
                                        repository.ensureUserBranchAccess(
                                            userId = localUser.id,
                                            branchId = bId,
                                            isPrimary = true
                                        )
                                        // Background migrate legacy single-branch to remote branch_access subcollection if missing
                                        launch {
                                            try {
                                                repository.saveUserBranchAccessRemote(
                                                    uid = user.uid,
                                                    branchId = bId,
                                                    data = mapOf(
                                                        "branchId" to bId,
                                                        "uid" to user.uid,
                                                        "email" to user.email.orEmpty(),
                                                        "displayName" to displayName,
                                                        "phoneNumber" to phoneNumber,
                                                        "role" to role,
                                                        "isApproved" to true,
                                                        "isPrimary" to true,
                                                        "grantedAt" to System.currentTimeMillis(),
                                                        "grantedBy" to user.uid
                                                    )
                                                )
                                            } catch (e: Exception) {
                                                // Non-blocking
                                            }
                                        }
                                    }

                                    // Start observing authorized branches for user
                                    startObservingAuthorizedBranches()

                                    // Determine active branch: preserve current if authorized; otherwise activeBId or bId
                                    val currentActive = _currentPharmacistBranchId.value
                                    val resolvedBranchId: String
                                    val resolvedBranchName: String
                                    if (!currentActive.isNullOrBlank() && repository.isUserAuthorizedForBranch(user.uid, currentActive)) {
                                        resolvedBranchId = currentActive
                                        resolvedBranchName = _currentPharmacistBranchName.value ?: bName
                                    } else if (activeBId.isNotBlank() && repository.isUserAuthorizedForBranch(user.uid, activeBId)) {
                                        resolvedBranchId = activeBId
                                        resolvedBranchName = activeBName
                                    } else if (bId.isNotBlank() && repository.isUserAuthorizedForBranch(user.uid, bId)) {
                                        resolvedBranchId = bId
                                        resolvedBranchName = bName
                                    } else {
                                        val firstAuth = repository.getUserBranchAccessByGlobalIdDirect(user.uid).firstOrNull()
                                        if (firstAuth != null) {
                                            resolvedBranchId = firstAuth.branchId
                                            resolvedBranchName = "Branch ${firstAuth.branchId}"
                                        } else {
                                            resolvedBranchId = ""
                                            resolvedBranchName = "Not Configured"
                                        }
                                    }

                                    // Terminal Pinning Enforcement:
                                    val pinnedBranch = deviceRepository.getDeviceBranchId()
                                    val isPinned = deviceRepository.isPinnedBranch()
                                    val finalBranchId: String
                                    val finalBranchName: String

                                    if (isPinned && !pinnedBranch.isNullOrBlank()) {
                                        val isUserAuthorizedForPinned = repository.isUserAuthorizedForBranch(user.uid, pinnedBranch) || isCurrentUserSystemAdmin()
                                        if (!isUserAuthorizedForPinned) {
                                            android.util.Log.w(
                                                "PharmacyViewModel",
                                                "Terminal branch mismatch: Terminal pinned to '$pinnedBranch' but user '${user.uid}' is not authorized. Blocking session."
                                            )
                                            fallbackToUnconfiguredBranch("Terminal is bound to branch '$pinnedBranch', but user is not authorized for this branch.")
                                            _isProfileLoading.value = false
                                            return@launch
                                        } else {
                                            finalBranchId = pinnedBranch
                                            finalBranchName = if (resolvedBranchId == pinnedBranch) resolvedBranchName else "Branch $pinnedBranch"
                                        }
                                    } else {
                                        finalBranchId = resolvedBranchId
                                        finalBranchName = resolvedBranchName
                                    }

                                    if (finalBranchId.isBlank()) {
                                        fallbackToUnconfiguredBranch("No authorized branch available")
                                        _isProfileLoading.value = false
                                        return@launch
                                    }

                                    _currentPharmacistBranchId.value = finalBranchId
                                    _currentPharmacistBranchName.value = finalBranchName

                                    prefs.edit()
                                        .putString("cached_uid", user.uid)
                                        .putString("cached_branch_id", finalBranchId)
                                        .putString("cached_branch_name", finalBranchName)
                                        .putString("cached_role", effectiveRole)
                                        .putString("cached_name", displayName)
                                        .putString("cached_phone", phoneNumber)
                                        .apply()

                                    // Register active device & FCM token binding
                                    launch {
                                        try {
                                            deviceRepository.handleUserAuthenticated(user.uid, role, finalBranchId)
                                        } catch (e: Exception) {
                                            // Fail-safe
                                        }
                                    }

                                    if (finalBranchId.isNotEmpty() && finalBranchId != activeSyncBranchId) {
                                        activeSyncBranchId = finalBranchId
                                        setupBranchRealtimeSync(finalBranchId)
                                        triggerImmediateSync()
                                    }
                                } catch (e: Exception) {
                                    android.util.Log.w("PharmacyViewModel", "Error in profile background reconciliation: ${e.localizedMessage}")
                                }
                            }
                        } else {
                            _isSystemAdmin.value = false
                            _isProfileLoading.value = false
                            _currentPharmacistRole.value = "Inactive"
                            fallbackToUnconfiguredBranch("Pharmacist profile document not found")
                        }
                    } catch (e: Exception) {
                        android.util.Log.w("PharmacyViewModel", "Error processing pharmacist profile snapshot: ${e.localizedMessage}")
                    }
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("PharmacyViewModel", "Error in handleUserAuthenticated: ${e.localizedMessage}")
        }
    }

    suspend fun getNodeSyncedData(nodeId: String): Triple<List<Map<String, Any>>, List<Map<String, Any>>, List<Map<String, Any>>> {
        val custRes = repository.getRemoteDocumentsWhereEquals("customers", "syncedFromDevice", nodeId)
        val medRes = repository.getRemoteDocumentsWhereEquals("customer_medications", "syncedFromDevice", nodeId)
        val intRes = repository.getRemoteDocumentsWhereEquals("interventions", "syncedFromDevice", nodeId)
        return Triple(
            custRes.getOrDefault(emptyList()),
            medRes.getOrDefault(emptyList()),
            intRes.getOrDefault(emptyList())
        )
    }

    private fun setupBranchRealtimeSync(userBranchId: String) {
        try {
            val currentGen = branchGenerationToken.get()
            // Run self-healing local deduplication immediately on sync setup
            deduplicateLocalInventory()

            // Step 1: Remove existing listen channels to prevent leakages
            activeSyncJobs.forEach { it.cancel() }
            activeSyncJobs.clear()

            if (userBranchId.isBlank()) {
                _branchStaffList.value = emptyList()
                return
            }

            // Job 0: Sync Branch Feature Toggles and Settings in realtime
            val job0 = viewModelScope.launch {
                repository.observeBranchSettings(userBranchId)
                    .catch { e -> android.util.Log.w("PharmacyViewModel", "observeBranchSettings failed: ${e.localizedMessage}") }
                    .collect { snapshot ->
                        if (branchGenerationToken.get() != currentGen || _currentPharmacistBranchId.value != userBranchId) {
                            android.util.Log.d("PharmacyViewModel", "Stale generation ($currentGen vs ${branchGenerationToken.get()}), ignoring observeBranchSettings")
                            return@collect
                        }
                        if (snapshot != null) {
                            _isAiContentEnabled.value = snapshot["aiContentEnabled"] as? Boolean ?: true
                            _isCarefluxAiEnabled.value = snapshot["carefluxAiEnabled"] as? Boolean ?: true
                            _isClinicalEnabled.value = snapshot["clinicalEnabled"] as? Boolean ?: true
                            _isMessagingEnabled.value = snapshot["messagingEnabled"] as? Boolean ?: true
                            _isTriageEnabled.value = snapshot["triageEnabled"] as? Boolean ?: true
                            _isMarketplaceEnabled.value = snapshot["marketplaceEnabled"] as? Boolean ?: true
                            _isProcurementEnabled.value = snapshot["procurementEnabled"] as? Boolean ?: true
                        }
                    }
            }
            activeSyncJobs.add(job0)

            // Job 1: Sync staff members in the same branch in realtime (for Manager view)
            val job1 = viewModelScope.launch {
                val uid = getCurrentUserUid()
                if (uid.isNotBlank()) {
                    val authorized = repository.isUserAuthorizedForBranch(uid, userBranchId)
                    if (!authorized) {
                        android.util.Log.w("PharmacyViewModel", "Refusing to observe staff for unauthorized branch $userBranchId")
                        if (branchGenerationToken.get() == currentGen) {
                            _branchStaffList.value = emptyList()
                        }
                        return@launch
                    }
                }
                repository.observeStaffMembers(userBranchId)
                    .catch { e -> android.util.Log.w("PharmacyViewModel", "observeStaffMembers failed: ${e.localizedMessage}") }
                    .collect { list ->
                        if (branchGenerationToken.get() != currentGen || _currentPharmacistBranchId.value != userBranchId) {
                            android.util.Log.d("PharmacyViewModel", "Stale generation ($currentGen vs ${branchGenerationToken.get()}), ignoring observeStaffMembers")
                            return@collect
                        }
                        _branchStaffList.value = list
                    }
            }
            activeSyncJobs.add(job1)

            // Job 2: Real-time Branch Stock Coordination
            val job2 = viewModelScope.launch {
                repository.observeBranchInventory(userBranchId)
                    .catch { e -> android.util.Log.w("PharmacyViewModel", "observeBranchInventory failed: ${e.localizedMessage}") }
                    .collect { rawList ->
                        if (branchGenerationToken.get() != currentGen) {
                            android.util.Log.d("PharmacyViewModel", "Stale generation ($currentGen vs ${branchGenerationToken.get()}), ignoring observeBranchInventory")
                            return@collect
                        }
                    try {
                        val remoteItems = rawList.mapNotNull { data ->
                            val docBranchId = data["branchId"] as? String
                            if (docBranchId.isNullOrBlank() || docBranchId != userBranchId) return@mapNotNull null
                            val id = (data["id"] as? Number)?.toInt() ?: return@mapNotNull null
                            if (id == 0) return@mapNotNull null // Ignore corrupt ID 0 items

                            val name = data["name"] as? String ?: ""
                            val dosage = data["dosage"] as? String ?: ""
                            val stockQuantity = (data["stockQuantity"] as? Number)?.toInt() ?: 0
                            val minRequiredStock = (data["minRequiredStock"] as? Number)?.toInt() ?: 0
                            val category = data["category"] as? String ?: ""
                            val price = (data["price"] as? Number)?.toDouble() ?: 0.0
                            val expiryDate = (data["expiryDate"] as? Number)?.toLong() ?: 0L
                            val batchNumber = data["batchNumber"] as? String ?: ""
                            val supplier = data["supplier"] as? String ?: ""
                            val unitForm = data["unitForm"] as? String ?: ""
                            val lastSoldDate = (data["lastSoldDate"] as? Number)?.toLong() ?: 0L
                            val totalSoldQuantity = (data["totalSoldQuantity"] as? Number)?.toInt() ?: 0
                            val imageUri = data["imageUri"] as? String
                            val brand = data["brand"] as? String ?: ""
                            val salesStrategy = data["salesStrategy"] as? String ?: ""
                            val lastUpdated = (data["lastUpdated"] as? Number)?.toLong() ?: 0L
                            val lastReconciledAt = (data["lastReconciledAt"] as? Number)?.toLong() ?: 0L

                            com.example.data.InventoryItem(
                                id = id,
                                name = name,
                                dosage = dosage,
                                stockQuantity = stockQuantity,
                                minRequiredStock = minRequiredStock,
                                category = category,
                                price = price,
                                expiryDate = expiryDate,
                                batchNumber = batchNumber,
                                supplier = supplier,
                                unitForm = unitForm,
                                lastSoldDate = lastSoldDate,
                                totalSoldQuantity = totalSoldQuantity,
                                imageUri = imageUri,
                                brand = brand,
                                salesStrategy = salesStrategy,
                                lastUpdated = lastUpdated,
                                lastReconciledAt = lastReconciledAt,
                                branchId = docBranchId,
                                originatingUserUid = data["originatingUserUid"] as? String ?: ""
                            )
                        }

                        var needsDeduplicate = false
                        remoteItems.forEach { remote ->
                            val local = repository.getInventoryItemById(remote.id)
                            if (local == null || remote.lastUpdated > local.lastUpdated) {
                                repository.insertInventoryItem(remote)
                                if (local == null) {
                                    needsDeduplicate = true
                                }
                            }
                        }
                        if (needsDeduplicate) {
                            deduplicateLocalInventory()
                        }
                    } catch (ex: Exception) {
                        ex.printStackTrace()
                    }
                }
            }
            activeSyncJobs.add(job2)

            // Job 3: Realtime Branch Customers Sync
            val job3 = viewModelScope.launch {
                repository.observeBranchCustomers(userBranchId).collect { rawList ->
                    if (branchGenerationToken.get() != currentGen) {
                        android.util.Log.d("PharmacyViewModel", "Stale generation ($currentGen vs ${branchGenerationToken.get()}), ignoring observeBranchCustomers")
                        return@collect
                    }
                    try {
                        val remoteList = rawList.mapNotNull { data ->
                            val docBranchId = data["branchId"] as? String
                            if (docBranchId.isNullOrBlank() || docBranchId != userBranchId) return@mapNotNull null
                            val id = (data["id"] as? Number)?.toInt() ?: return@mapNotNull null
                            val name = data["name"] as? String ?: ""
                            val phoneNumber = data["phoneNumber"] as? String ?: ""
                            val email = data["email"] as? String ?: ""
                            val notes = data["notes"] as? String ?: ""
                            val loyaltyPoints = (data["loyaltyPoints"] as? Number)?.toInt() ?: 0
                            val refillStreak = (data["refillStreak"] as? Number)?.toInt() ?: 0
                            val dateAdded = (data["dateAdded"] as? Number)?.toLong() ?: 0L
                            val age = (data["age"] as? Number)?.toInt() ?: 0
                            val gender = data["gender"] as? String ?: ""
                            val state = data["state"] as? String ?: ""
                            val lga = data["lga"] as? String ?: ""
                            val city = data["city"] as? String ?: ""
                            val consentPrescriptionTracking = data["consentPrescriptionTracking"] as? Boolean ?: true
                            val consentSmsRefills = data["consentSmsRefills"] as? Boolean ?: false
                            val consentWhatsApp = data["consentWhatsApp"] as? Boolean ?: false
                            val consentCloudSync = data["consentCloudSync"] as? Boolean ?: false
                            val consentChannel = data["consentChannel"] as? String ?: "Verbal Consent"
                            val consentLastUpdated = (data["consentLastUpdated"] as? Number)?.toLong()
                                ?: System.currentTimeMillis()

                            com.example.data.Customer(
                                id = id,
                                name = name,
                                phoneNumber = phoneNumber,
                                email = email,
                                notes = notes,
                                loyaltyPoints = loyaltyPoints,
                                refillStreak = refillStreak,
                                dateAdded = if (dateAdded > 0L) dateAdded else System.currentTimeMillis(),
                                age = age,
                                gender = gender,
                                state = state,
                                lga = lga,
                                city = city,
                                consentPrescriptionTracking = consentPrescriptionTracking,
                                consentSmsRefills = consentSmsRefills,
                                consentWhatsApp = consentWhatsApp,
                                consentCloudSync = consentCloudSync,
                                consentChannel = consentChannel,
                                consentLastUpdated = consentLastUpdated,
                                branchId = docBranchId,
                                originatingUserUid = data["originatingUserUid"] as? String ?: ""
                            )
                        }
                        remoteList.forEach { remote ->
                            val local = repository.getCustomerById(remote.id)
                            if (local == null || remote.dateAdded >= local.dateAdded) {
                                repository.insertCustomer(remote)
                            }
                        }
                    } catch (ex: Exception) {
                        ex.printStackTrace()
                    }
                }
            }
            activeSyncJobs.add(job3)

            // Job 3b: Realtime Branch Customer Medications Sync
            val job3b = viewModelScope.launch {
                repository.observeBranchCustomerMedications(userBranchId).collect { rawList ->
                    if (branchGenerationToken.get() != currentGen) {
                        android.util.Log.d("PharmacyViewModel", "Stale generation ($currentGen vs ${branchGenerationToken.get()}), ignoring observeBranchCustomerMedications")
                        return@collect
                    }
                    try {
                        rawList.forEach { data ->
                            val docBranchId = data["branchId"] as? String
                            if (docBranchId.isNullOrBlank() || docBranchId != userBranchId) return@forEach
                            val id = (data["id"] as? Number)?.toInt() ?: return@forEach
                            val customerId = (data["customerId"] as? Number)?.toInt() ?: return@forEach
                            val inventoryItemId = (data["inventoryItemId"] as? Number)?.toInt() ?: 0
                            val medicationName = data["medicationName"] as? String ?: ""
                            val customDosage = data["customDosage"] as? String ?: ""
                            val cost = (data["cost"] as? Number)?.toDouble() ?: 0.0
                            val cycleDays = (data["cycleDays"] as? Number)?.toInt() ?: 30
                            val nextRefillDate = (data["nextRefillDate"] as? Number)?.toLong() ?: 0L

                            val remoteMed = com.example.data.CustomerMedication(
                                id = id,
                                customerId = customerId,
                                inventoryItemId = inventoryItemId,
                                medicationName = medicationName,
                                customDosage = customDosage,
                                cost = cost,
                                cycleDays = cycleDays,
                                nextRefillDate = if (nextRefillDate > 0L) nextRefillDate else System.currentTimeMillis(),
                                branchId = docBranchId,
                                originatingUserUid = data["originatingUserUid"] as? String ?: ""
                            )
                            repository.insertCustomerMedication(remoteMed)
                        }
                    } catch (ex: Exception) {
                        ex.printStackTrace()
                    }
                }
            }
            activeSyncJobs.add(job3b)

            // Job 3c: Realtime Branch Clinical Interventions Sync
            val job3c = viewModelScope.launch {
                repository.observeBranchInterventions(userBranchId).collect { rawList ->
                    if (branchGenerationToken.get() != currentGen) {
                        android.util.Log.d("PharmacyViewModel", "Stale generation ($currentGen vs ${branchGenerationToken.get()}), ignoring observeBranchInterventions")
                        return@collect
                    }
                    try {
                        rawList.forEach { data ->
                            val docBranchId = data["branchId"] as? String
                            if (docBranchId.isNullOrBlank() || docBranchId != userBranchId) return@forEach
                            val id = (data["id"] as? Number)?.toInt() ?: return@forEach
                            val customerId = (data["customerId"] as? Number)?.toInt() ?: return@forEach
                            val presentation = data["presentation"] as? String ?: ""
                            val testResults = data["testResults"] as? String ?: ""
                            val recommendation = data["recommendation"] as? String ?: ""
                            val currentStatus = data["currentStatus"] as? String ?: "Pending"
                            val followUpDay3Sent = data["followUpDay3Sent"] as? Boolean ?: false
                            val followUpDay7Sent = data["followUpDay7Sent"] as? Boolean ?: false
                            val followUpDay14Sent = data["followUpDay14Sent"] as? Boolean ?: false
                            val dateAdded = (data["dateAdded"] as? Number)?.toLong() ?: 0L

                            repository.insertClinicalIntervention(
                                com.example.data.ClinicalIntervention(
                                    id = id,
                                    customerId = customerId,
                                    presentation = presentation,
                                    testResults = testResults,
                                    recommendation = recommendation,
                                    currentStatus = currentStatus,
                                    followUpDay3Sent = followUpDay3Sent,
                                    followUpDay7Sent = followUpDay7Sent,
                                    followUpDay14Sent = followUpDay14Sent,
                                    dateAdded = if (dateAdded > 0L) dateAdded else System.currentTimeMillis(),
                                    branchId = docBranchId,
                                    originatingUserUid = data["originatingUserUid"] as? String ?: ""
                                )
                            )
                        }
                    } catch (ex: Exception) {
                        ex.printStackTrace()
                    }
                }
            }
            activeSyncJobs.add(job3c)

            // Job 4: Realtime Branch Operations Tasks
            val job4 = viewModelScope.launch {
                repository.observeBranchOperationTasks(userBranchId).collect { rawList ->
                    if (branchGenerationToken.get() != currentGen) {
                        android.util.Log.d("PharmacyViewModel", "Stale generation ($currentGen vs ${branchGenerationToken.get()}), ignoring observeBranchOperationTasks")
                        return@collect
                    }
                    try {
                        val remoteList = rawList.mapNotNull { data ->
                            val id = (data["id"] as? Number)?.toInt() ?: return@mapNotNull null
                            val title = data["title"] as? String ?: ""
                            val description = data["description"] as? String ?: ""
                            val urgency = data["urgency"] as? String ?: "Medium"
                            val category = data["category"] as? String ?: "Manual"
                            val isCompleted = data["isCompleted"] as? Boolean ?: false
                            val createdAt = (data["createdAt"] as? Number)?.toLong() ?: 0L

                            val verifiedBy = data["verifiedBy"] as? String
                            val verificationNotes = data["verificationNotes"] as? String
                            val verificationChannel = data["verificationChannel"] as? String
                            val verificationCustomerName = data["verificationCustomerName"] as? String
                            val verifiedAtNum = data["verifiedAt"] as? Number
                            val verifiedAt = if (verifiedAtNum != null && verifiedAtNum.toLong() != 0L) verifiedAtNum.toLong() else null

                            val isApproved = data["isApproved"] as? Boolean ?: false
                            val approvedBy = data["approvedBy"] as? String
                            val approvedAtNum = data["approvedAt"] as? Number
                            val approvedAt = if (approvedAtNum != null && approvedAtNum.toLong() != 0L) approvedAtNum.toLong() else null
                            val approvalNotes = data["approvalNotes"] as? String

                            val assignedToName = data["assignedToName"] as? String
                            val assignedToUid = data["assignedToUid"] as? String

                            com.example.data.OperationTask(
                                id = id,
                                title = title,
                                description = description,
                                urgency = urgency,
                                category = category,
                                isCompleted = isCompleted,
                                createdAt = if (createdAt > 0L) createdAt else System.currentTimeMillis(),
                                verifiedBy = if (verifiedBy.isNullOrEmpty()) null else verifiedBy,
                                verificationNotes = if (verificationNotes.isNullOrEmpty()) null else verificationNotes,
                                verificationChannel = if (verificationChannel.isNullOrEmpty()) null else verificationChannel,
                                verificationCustomerName = if (verificationCustomerName.isNullOrEmpty()) null else verificationCustomerName,
                                verifiedAt = verifiedAt,
                                isApproved = isApproved,
                                approvedBy = if (approvedBy.isNullOrEmpty()) null else approvedBy,
                                approvedAt = approvedAt,
                                approvalNotes = if (approvalNotes.isNullOrEmpty()) null else approvalNotes,
                                assignedToName = if (assignedToName.isNullOrEmpty()) null else assignedToName,
                                assignedToUid = if (assignedToUid.isNullOrEmpty()) null else assignedToUid,
                                branchId = data["branchId"] as? String ?: userBranchId,
                                originatingUserUid = data["originatingUserUid"] as? String ?: "",
                                inventoryItemId = (data["inventoryItemId"] as? Number)?.toInt(),
                                taskType = data["taskType"] as? String,
                                dueTimestamp = (data["dueTimestamp"] as? Number)?.toLong(),
                                inventoryBatchId = (data["inventoryBatchId"] as? Number)?.toInt(),
                                inventoryBatchGlobalId = data["inventoryBatchGlobalId"] as? String
                            )
                        }

                        val currentUid = authRepository.getCurrentUser()?.uid
                        val isManager = _currentPharmacistRole.value == "Branch Manager" || isCurrentUserAdmin()

                        remoteList.forEach { remote ->
                            val local = repository.getOperationTaskById(remote.id)

                            if (isFirstTaskSyncDone) {
                                // 1. Notify pharmacist if task is assigned to them
                                if (remote.assignedToUid == currentUid && remote.assignedToUid?.isNotEmpty() == true) {
                                    if (local == null) {
                                        showLocalNotification(
                                            title = "New Task Assigned",
                                            content = "You have been assigned a new task: ${remote.title}.",
                                            targetTab = "operations",
                                            targetSubTab = "task_queue",
                                            targetTaskId = remote.id.toLong()
                                        )
                                    } else if (local.assignedToUid != remote.assignedToUid) {
                                        showLocalNotification(
                                            title = "Task Reassigned to You",
                                            content = "Task '${remote.title}' is now assigned to you.",
                                            targetTab = "operations",
                                            targetSubTab = "task_queue",
                                            targetTaskId = remote.id.toLong()
                                        )
                                    }
                                }

                                // 2. Notify manager if a task is completed
                                if (isManager) {
                                    if (remote.isCompleted && (local == null || !local.isCompleted)) {
                                        showLocalNotification(
                                            title = "Task Completed by Staff",
                                            content = "Task '${remote.title}' has been marked completed by ${remote.verifiedBy ?: "staff"}.",
                                            targetTab = "operations",
                                            targetSubTab = "task_queue",
                                            targetTaskId = remote.id.toLong()
                                        )
                                    }
                                }

                                // 3. Notify manager/staff about new incoming Stock Transfer or unassigned manager task
                                if (local == null) {
                                    if (remote.category == "Stock Transfer") {
                                        showLocalNotification(
                                            title = "Incoming Stock Transfer",
                                            content = remote.description,
                                            targetTab = "operations",
                                            targetSubTab = "task_queue",
                                            targetTaskId = remote.id.toLong()
                                        )
                                    } else if (isManager && remote.assignedToName == "Branch Manager" && remote.assignedToUid.isNullOrEmpty()) {
                                        showLocalNotification(
                                            title = "New Manager Task",
                                            content = "A new task requires your attention: ${remote.title}.",
                                            targetTab = "operations",
                                            targetSubTab = "task_queue",
                                            targetTaskId = remote.id.toLong()
                                        )
                                    }
                                }
                            }

                            if (local != null && local.isCompleted && !remote.isCompleted) {
                                // Task is already completed locally, but remote Firestore has stale uncompleted status.
                                // Preserve local completed state and push back to Firestore.
                                val taskMap = mapOf(
                                    "id" to local.id,
                                    "title" to local.title,
                                    "description" to local.description,
                                    "urgency" to local.urgency,
                                    "category" to local.category,
                                    "isCompleted" to true,
                                    "createdAt" to local.createdAt,
                                    "branchId" to userBranchId,
                                    "assignedToName" to (local.assignedToName ?: ""),
                                    "assignedToUid" to (local.assignedToUid ?: ""),
                                    "verifiedBy" to (local.verifiedBy ?: ""),
                                    "verificationNotes" to (local.verificationNotes ?: ""),
                                    "verificationChannel" to (local.verificationChannel ?: ""),
                                    "verificationCustomerName" to (local.verificationCustomerName ?: ""),
                                    "verifiedAt" to (local.verifiedAt ?: 0L),
                                    "isApproved" to local.isApproved,
                                    "approvedBy" to (local.approvedBy ?: ""),
                                    "approvedAt" to (local.approvedAt ?: 0L),
                                    "approvalNotes" to (local.approvalNotes ?: "")
                                )
                                syncEntityToFirestore("branch_operation_tasks", local.id.toString(), taskMap)
                            } else {
                                repository.insertOperationTask(remote)
                            }
                        }
                        isFirstTaskSyncDone = true
                    } catch (ex: Exception) {
                        ex.printStackTrace()
                    }
                }
            }
            activeSyncJobs.add(job4)

            // Job 5: Realtime Branch Receipts Sync
            val job5 = viewModelScope.launch {
                repository.observeBranchReceipts(userBranchId).collect { rawList ->
                    if (branchGenerationToken.get() != currentGen) {
                        android.util.Log.d("PharmacyViewModel", "Stale generation ($currentGen vs ${branchGenerationToken.get()}), ignoring observeBranchReceipts")
                        return@collect
                    }
                    try {
                        rawList.forEach { data ->
                            val id = (data["id"] as? Number)?.toInt() ?: return@forEach
                            val timestamp = (data["timestamp"] as? Number)?.toLong() ?: 0L
                            val customerName = data["customerName"] as? String ?: ""
                            val totalAmount = (data["totalAmount"] as? Number)?.toDouble() ?: 0.0
                            val imageFileName = data["imageFileName"] as? String ?: ""
                            val isInvoice = data["isInvoice"] as? Boolean ?: false
                            val paymentStatus = data["paymentStatus"] as? String ?: "Paid"
                            val orderId = data["orderId"] as? String ?: ""

                            repository.insertReceipt(
                                com.example.data.Receipt(
                                    id = id,
                                    timestamp = if (timestamp > 0L) timestamp else System.currentTimeMillis(),
                                    customerName = customerName,
                                    totalAmount = totalAmount,
                                    imageFileName = imageFileName,
                                    isInvoice = isInvoice,
                                    paymentStatus = paymentStatus,
                                    orderId = orderId,
                                    branchId = data["branchId"] as? String ?: userBranchId,
                                    originatingUserUid = data["originatingUserUid"] as? String ?: ""
                                )
                            )
                        }
                    } catch (ex: Exception) {
                        ex.printStackTrace()
                    }
                }
            }
            activeSyncJobs.add(job5)

            // Job 6: Realtime Branch Audit Logs Sync (Role-Based Partitioning)
            val isManagerOrAdmin = _currentPharmacistRole.value == "Branch Manager" || isCurrentUserAdmin()
            val auditBranch = if (isManagerOrAdmin) "" else userBranchId
            val job6 = viewModelScope.launch {
                repository.observeBranchAuditLogs(auditBranch).collect { logs ->
                    if (branchGenerationToken.get() != currentGen) {
                        android.util.Log.d("PharmacyViewModel", "Stale generation ($currentGen vs ${branchGenerationToken.get()}), ignoring observeBranchAuditLogs")
                        return@collect
                    }
                    _branchTransfers.value = logs
                }
            }
            activeSyncJobs.add(job6)

            // Job 7: Realtime Branch Medication Sales Sync (Tenant-Isolated)
            val salesBranch = if (isCurrentUserAdmin()) "" else userBranchId
            val job7 = viewModelScope.launch {
                repository.observeMedicationSales(salesBranch)
                    .catch { e -> android.util.Log.w("PharmacyViewModel", "observeMedicationSales failed: ${e.localizedMessage}") }
                    .collect { list ->
                        if (branchGenerationToken.get() != currentGen) {
                            android.util.Log.d("PharmacyViewModel", "Stale generation ($currentGen vs ${branchGenerationToken.get()}), ignoring observeMedicationSales")
                            return@collect
                        }
                        for (data in list) {
                            val name = data["productName"] as? String ?: ""
                            val brand = data["brand"] as? String ?: ""
                            val gen = data["genericName"] as? String ?: ""
                            val cat = data["category"] as? String ?: ""
                            val qty = (data["quantitySold"] as? Number)?.toInt() ?: 0
                            val dSold = (data["dateSold"] as? Number)?.toLong() ?: System.currentTimeMillis()
                            val node = data["pharmacyNode"] as? String ?: ""
                            val age = (data["patientAge"] as? Number)?.toInt() ?: 0
                            val genGender = data["patientGender"] as? String ?: ""
                            val st = data["patientState"] as? String ?: ""
                            val lgaName = data["patientLga"] as? String ?: ""
                            val city = data["patientCity"] as? String ?: ""
                            val price = (data["salePrice"] as? Number)?.toDouble() ?: 0.0
                            val batchNum = data["batchNumber"] as? String ?: ""

                            val matches = medicationSales.value.any { it.productName == name && it.dateSold == dSold && it.quantitySold == qty }
                            if (!matches) {
                                repository.insertMedicationSale(
                                    MedicationSale(
                                        productName = name,
                                        brand = brand,
                                        genericName = gen,
                                        category = cat,
                                        quantitySold = qty,
                                        dateSold = dSold,
                                        pharmacyNode = node,
                                        patientAge = age,
                                        patientGender = genGender,
                                        patientState = st,
                                        patientLga = lgaName,
                                        patientCity = city,
                                        salePrice = price,
                                        batchNumber = batchNum,
                                        clientTransactionId = data["clientTransactionId"] as? String ?: "",
                                        branchId = data["branchId"] as? String ?: userBranchId,
                                        originatingUserUid = data["originatingUserUid"] as? String ?: ""
                                    )
                                )
                            }
                        }
                    }
            }
            activeSyncJobs.add(job7)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private var pendingSyncCount = java.util.concurrent.atomic.AtomicInteger(0)
    private var syncStateJob: kotlinx.coroutines.Job? = null

    fun syncEntityToFirestore(collectionName: String, docId: String, dataMap: Map<String, Any?>) {
        // No-op: Local mutations write to Room + sync_outbox. CloudSyncWorker drains outbox authoritatively.
    }

    private fun syncCustomerToBranch(customer: com.example.data.Customer) {
        // No-op: Handled via insertCustomerAndOutbox
    }

    private fun syncCustomerMedicationToBranch(med: com.example.data.CustomerMedication) {
        // No-op: Handled via insertCustomerMedicationAndOutbox
    }

    private fun syncClinicalInterventionToBranch(inter: com.example.data.ClinicalIntervention) {
        // No-op: Handled via insertClinicalInterventionAndOutbox
    }

    fun deleteEntityFromFirestore(collectionName: String, docId: String) {
        val branchId = _currentPharmacistBranchId.value ?: return
        viewModelScope.launch {
            try {
                repository.deleteRemoteDocument(collectionName, "${branchId}_$docId")
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun logAuditTrail(action: String, details: String, affectedId: String = "") {
        val branchId = _currentPharmacistBranchId.value ?: "Self"
        val userName = _currentPharmacistName.value ?: "Staff Pharmacist"
        val userRole = _currentPharmacistRole.value ?: "Pharmacist"
        val userUid = authRepository.getCurrentUser()?.uid ?: "LocalNode"
        
        viewModelScope.launch {
            try {
                val auditMap = hashMapOf<String, Any?>(
                    "branchId" to branchId,
                    "uid" to userUid,
                    "displayName" to userName,
                    "role" to userRole,
                    "action" to action,
                    "timestamp" to System.currentTimeMillis(),
                    "details" to details,
                    "affectedId" to affectedId
                )
                repository.addRemoteDocument("branch_audit_logs", auditMap)
                
                repository.insertAdminAuditLog(
                    com.example.data.AdminAuditLog(
                        adminName = "$userName ($userRole)",
                        actionPerformed = action,
                        timestamp = System.currentTimeMillis(),
                        affectedNodeId = affectedId,
                        affectedNodeModel = "Branch: ${_currentPharmacistBranchName.value ?: "Careflux"}",
                        reason = details
                    )
                )
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    // --- Branch Stock Control & Compliance Core Actions ---

    fun performBranchTransfer(item: com.example.data.InventoryItem, quantity: Int, destinationBranch: String, reason: String) {
        viewModelScope.launch {
            if (item.branchId.isBlank() || item.originatingUserUid.isBlank()) {
                android.util.Log.e("PharmacyViewModel", "performBranchTransfer failed closed: missing lineage on item ${item.id}")
                return@launch
            }
            if (item.stockQuantity < quantity) {
                android.widget.Toast.makeText(getApplication(), "Transfer Failed: Insufficient stock available", android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }
            val now = System.currentTimeMillis()
            val itemBranchId = item.branchId
            val itemUserUid = item.originatingUserUid
            val currentBranchName = _currentPharmacistBranchName.value ?: "Careflux"

            val batches = repository.getBatchesForItemAndBranchDirect(item.id, itemBranchId)
            val activeBatches = batches.filter { it.status == com.example.data.BatchStatus.ACTIVE }
            if (activeBatches.isEmpty()) {
                android.util.Log.e("PharmacyViewModel", "performBranchTransfer failed closed: no active batches found for item ${item.id}")
                android.widget.Toast.makeText(getApplication(), "Transfer Failed: No active batch records found", android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }

            var remainingToDeduct = quantity
            val updatedBatches = mutableListOf<com.example.data.InventoryBatch>()
            val sortedBatches = activeBatches.sortedWith(compareBy({ it.expiryDate }, { it.id }))
            for (batch in sortedBatches) {
                if (remainingToDeduct <= 0) break
                if (batch.stockQuantity <= 0) continue
                val deductFromThis = minOf(batch.stockQuantity, remainingToDeduct)
                updatedBatches.add(batch.copy(stockQuantity = batch.stockQuantity - deductFromThis))
                remainingToDeduct -= deductFromThis
            }
            if (remainingToDeduct > 0) {
                android.widget.Toast.makeText(getApplication(), "Transfer Failed: Batch stock mismatch", android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }

            val mutatedIds = updatedBatches.map { it.id }.toSet()
            val untouchedBatches = activeBatches.filter { it.id !in mutatedIds }
            val newTotalStock = untouchedBatches.sumOf { it.stockQuantity } + updatedBatches.sumOf { it.stockQuantity }
            val updated = item.copy(stockQuantity = newTotalStock, lastUpdated = now)
            val ledgerEntry = com.example.data.InventoryLedgerEntry(
                inventoryItemId = item.id,
                itemName = item.name,
                batchNumber = item.batchNumber,
                transactionType = "BRANCH_TRANSFER",
                debitAccount = "BRANCH:$destinationBranch",
                creditAccount = "BRANCH:$currentBranchName",
                quantity = quantity,
                unitPrice = item.price,
                totalValue = quantity * item.price,
                referenceId = "TRANSFER_${item.id}_$now",
                actorName = "Pharmacist",
                notes = "Branch transfer to $destinationBranch. Reason: $reason",
                timestamp = now
            )

            val map = mapOf(
                "id" to updated.id,
                "name" to updated.name,
                "dosage" to updated.dosage,
                "stockQuantity" to updated.stockQuantity,
                "minRequiredStock" to updated.minRequiredStock,
                "category" to updated.category,
                "price" to updated.price,
                "expiryDate" to updated.expiryDate,
                "batchNumber" to updated.batchNumber,
                "supplier" to updated.supplier,
                "unitForm" to updated.unitForm,
                "lastSoldDate" to updated.lastSoldDate,
                "totalSoldQuantity" to updated.totalSoldQuantity,
                "brand" to updated.brand,
                "salesStrategy" to updated.salesStrategy,
                "lastUpdated" to updated.lastUpdated,
                "branchId" to itemBranchId,
                "originatingUserUid" to itemUserUid,
                "imageUri" to (updated.imageUri ?: "")
            )
            val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                branchId = itemBranchId,
                entityType = "INVENTORY",
                entityId = updated.id.toString(),
                operationType = "UPSERT",
                payloadJson = org.json.JSONObject(map).toString(),
                originatingUserUid = itemUserUid
            )

            repository.executeInventoryBatchMutationTransaction(updated, updatedBatches, ledgerEntry, outboxRecord)
            syncEntityToFirestore("branch_inventory", updated.id.toString(), map)

            logAuditTrail(
                action = "TRANSFER",
                details = "Transferred $quantity units of ${item.name} (${item.dosage}) to branch: '$destinationBranch'. Reason: $reason",
                affectedId = item.id.toString()
            )

            // Automate double-ended Task insertion with structured transfer payload
            val payload = com.example.util.StockTransferPayload(
                sourceGlobalId = item.globalId,
                sourceItemId = item.id,
                name = item.name,
                dosage = item.dosage,
                unitForm = item.unitForm,
                brand = item.brand,
                category = item.category,
                batchNumber = item.batchNumber,
                expiryDate = item.expiryDate,
                price = item.price,
                quantity = quantity,
                fromBranch = currentBranchName,
                destinationBranch = destinationBranch.trim(),
                reason = reason
            )

            try {
                val transferTaskId = (100000..999999).random()
                val transferTaskMap = mapOf(
                    "id" to transferTaskId,
                    "title" to "INCOMING STOCK TRANSFER",
                    "description" to payload.encodeToTaskDescription(),
                    "urgency" to "High",
                    "category" to "Stock Transfer",
                    "isCompleted" to false,
                    "createdAt" to System.currentTimeMillis(),
                    "branchId" to destinationBranch.trim(),
                    "assignedToName" to "Branch Manager",
                    "assignedToUid" to "",
                    "isApproved" to false,
                    "approvedBy" to "",
                    "approvedAt" to 0L,
                    "approvalNotes" to "",
                    "taskType" to "STOCK_TRANSFER"
                )
                repository.upsertRemoteDocument("branch_operation_tasks", transferTaskId.toString(), transferTaskMap)

                val taskOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = destinationBranch.trim(),
                    entityType = "TASK",
                    entityId = transferTaskId.toString(),
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(transferTaskMap).toString(),
                    originatingUserUid = getCurrentUserUid()
                )
                repository.insertOperationTaskAndOutbox(
                    com.example.data.OperationTask(
                        id = transferTaskId,
                        title = "INCOMING STOCK TRANSFER",
                        description = payload.encodeToTaskDescription(),
                        urgency = "High",
                        category = "Stock Transfer",
                        isCompleted = false,
                        createdAt = System.currentTimeMillis(),
                        branchId = destinationBranch.trim(),
                        assignedToName = "Branch Manager",
                        taskType = "STOCK_TRANSFER"
                    ),
                    taskOutbox
                )
            } catch (e: Exception) {
                e.printStackTrace()
            }

            android.widget.Toast.makeText(getApplication(), "Stock Transfer registered, logged, and transit task created", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun verifyAndReceiveStockTransfer(
        task: OperationTask,
        notes: String,
        onFinished: (Boolean, String) -> Unit
    ) {
        val updaterName = _currentPharmacistName.value ?: "Staff Pharmacist"
        val currentBranch = _currentPharmacistBranchId.value ?: _currentPharmacistBranchName.value ?: ""
        
        // Tenant boundary check: ensure user has rights to receive tasks for this branch
        if (task.branchId.isNotBlank() && currentBranch.isNotBlank() &&
            !task.branchId.equals(currentBranch, ignoreCase = true) &&
            !isCurrentUserAdmin()
        ) {
            onFinished(false, "Unauthorized: You do not have permission to receive stock for ${task.branchId}.")
            return
        }

        if (task.isCompleted) {
            onFinished(false, "Transfer task has already been processed and finalized.")
            return
        }

        // Decode and validate structured transfer payload
        val payload = com.example.util.StockTransferPayload.decodeFromDescription(task.description)
        if (payload == null || payload.quantity <= 0 || payload.name.isBlank()) {
            onFinished(false, "Invalid or unresolvable stock transfer payload.")
            return
        }

        if (currentBranch.isBlank()) {
            onFinished(false, "No active branch selected for stock transfer reception.")
            return
        }

        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val branchItems = repository.allInventoryItems.first().filter { 
                    it.branchId.isNotBlank() && it.branchId.equals(currentBranch, ignoreCase = true)
                }

                val sameNameAndDosage = branchItems.filter {
                    it.name.trim().equals(payload.name.trim(), ignoreCase = true) &&
                    it.dosage.trim().equals(payload.dosage.trim(), ignoreCase = true)
                }

                // Deterministic resolution: match exact variant identity
                val matchedItem = com.example.util.StockTransferPayload.resolveMatchingInventoryItem(branchItems, payload)
                
                if (matchedItem == null && sameNameAndDosage.isNotEmpty()) {
                    // There were candidates matching name & dosage, but resolution failed due to ambiguity (tie) or attribute conflict.
                    // Strict Invariant: FAIL CLOSED.
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        onFinished(false, "Transfer receiving failed: Ambiguous or conflicting variant identity at destination branch.")
                    }
                    return@launch
                }

                val destinationItemId: Int
                val finalUpdatedItem: com.example.data.InventoryItem
                val now = System.currentTimeMillis()
                val itemBranchId = currentBranch.ifBlank { getActiveBranchId() }
                val itemUserUid = getCurrentUserUid()
                
                val updatedTask = task.copy(
                    isCompleted = true,
                    isApproved = true,
                    verifiedBy = updaterName,
                    verifiedAt = now,
                    verificationNotes = "Received and verified successfully. Notes: $notes",
                    verificationChannel = "Transfer Sync",
                    verificationCustomerName = "Source: ${payload.fromBranch}",
                    approvedBy = updaterName,
                    approvedAt = now,
                    approvalNotes = "Confirmed receipt of ${payload.quantity} units of ${payload.name} (${payload.dosage})."
                )

                if (matchedItem != null) {
                    val updatedQty = matchedItem.stockQuantity + payload.quantity
                    finalUpdatedItem = matchedItem.copy(
                        stockQuantity = updatedQty,
                        lastUpdated = now
                    )
                    destinationItemId = finalUpdatedItem.id

                    val batches = repository.getBatchesForItemAndBranch(destinationItemId, itemBranchId).firstOrNull() ?: emptyList()
                    val batchResult = com.example.util.StockTransferPayload.resolveDestinationBatch(batches, destinationItemId, payload)

                    if (batchResult.hasConflict) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                            onFinished(false, "Transfer receiving failed: ${batchResult.conflictReason}")
                        }
                        return@launch
                    }

                    val targetBatch = if (batchResult.matchedBatch != null) {
                        val existingBatch = batchResult.matchedBatch
                        existingBatch.copy(
                            stockQuantity = existingBatch.stockQuantity + payload.quantity,
                            expiryDate = if (payload.expiryDate > 0L) payload.expiryDate else existingBatch.expiryDate
                        )
                    } else {
                        com.example.data.InventoryBatch(
                            id = 0,
                            inventoryItemId = destinationItemId,
                            batchNumber = if (payload.batchNumber.isNotBlank()) payload.batchNumber else "TX-RECEIVED",
                            stockQuantity = payload.quantity,
                            expiryDate = if (payload.expiryDate > 0L) payload.expiryDate else (now + (365L * 24L * 60L * 60L * 1000L)),
                            price = if (payload.price > 0.0) payload.price else finalUpdatedItem.price,
                            costPrice = 0.0,
                            receivedAt = now,
                            status = com.example.data.BatchStatus.ACTIVE
                        )
                    }

                    val ledgerEntry = com.example.data.InventoryLedgerEntry(
                        inventoryItemId = destinationItemId,
                        itemName = finalUpdatedItem.name,
                        batchNumber = targetBatch.batchNumber,
                        transactionType = "TRANSFER_RECEIPT",
                        debitAccount = "BRANCH:$currentBranch",
                        creditAccount = "BRANCH:${payload.fromBranch}",
                        quantity = payload.quantity,
                        unitPrice = finalUpdatedItem.price,
                        totalValue = payload.quantity * finalUpdatedItem.price,
                        referenceId = "RECEIPT_${destinationItemId}_${task.id}_$now",
                        actorName = updaterName,
                        notes = "Stock transfer receipt of ${payload.quantity} units from ${payload.fromBranch}. Notes: $notes",
                        timestamp = now
                    )

                    val itemMap = mapOf(
                        "id" to finalUpdatedItem.id,
                        "name" to finalUpdatedItem.name,
                        "dosage" to finalUpdatedItem.dosage,
                        "stockQuantity" to finalUpdatedItem.stockQuantity,
                        "minRequiredStock" to finalUpdatedItem.minRequiredStock,
                        "category" to finalUpdatedItem.category,
                        "price" to finalUpdatedItem.price,
                        "expiryDate" to finalUpdatedItem.expiryDate,
                        "batchNumber" to finalUpdatedItem.batchNumber,
                        "supplier" to finalUpdatedItem.supplier,
                        "unitForm" to finalUpdatedItem.unitForm,
                        "lastSoldDate" to finalUpdatedItem.lastSoldDate,
                        "totalSoldQuantity" to finalUpdatedItem.totalSoldQuantity,
                        "brand" to finalUpdatedItem.brand,
                        "salesStrategy" to finalUpdatedItem.salesStrategy,
                        "lastUpdated" to finalUpdatedItem.lastUpdated,
                        "branchId" to itemBranchId,
                        "originatingUserUid" to itemUserUid,
                        "imageUri" to (finalUpdatedItem.imageUri ?: "")
                    )
                    val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                        branchId = itemBranchId,
                        entityType = "INVENTORY",
                        entityId = finalUpdatedItem.id.toString(),
                        operationType = "UPSERT",
                        payloadJson = org.json.JSONObject(itemMap).toString(),
                        originatingUserUid = itemUserUid
                    )

                    repository.executeInventoryBatchMutationTransaction(
                        finalUpdatedItem,
                        listOf(targetBatch),
                        ledgerEntry,
                        outboxRecord,
                        taskToUpdate = updatedTask
                    )
                    syncEntityToFirestore("branch_inventory", finalUpdatedItem.id.toString(), itemMap)
                } else {
                    val newItem = com.example.data.InventoryItem(
                        id = 0,
                        name = payload.name,
                        dosage = payload.dosage,
                        unitForm = if (payload.unitForm.isNotBlank()) payload.unitForm else "Tablet",
                        brand = if (payload.brand.isNotBlank()) payload.brand else "Standard",
                        category = if (payload.category.isNotBlank()) payload.category else "General",
                        price = if (payload.price > 0.0) payload.price else 0.0,
                        stockQuantity = payload.quantity,
                        minRequiredStock = 5,
                        batchNumber = if (payload.batchNumber.isNotBlank()) payload.batchNumber else "TX-${now % 10000}",
                        expiryDate = if (payload.expiryDate > 0L) payload.expiryDate else (now + (365L * 24L * 60L * 60L * 1000L)),
                        supplier = if (payload.fromBranch.isNotBlank()) payload.fromBranch else "Branch Transfer",
                        branchId = itemBranchId,
                        globalId = if (payload.sourceGlobalId.isNotBlank()) payload.sourceGlobalId else java.util.UUID.randomUUID().toString(),
                        lastUpdated = now,
                        originatingUserUid = itemUserUid
                    )

                    val initialBatch = com.example.data.InventoryBatch(
                        id = 0,
                        inventoryItemId = 0,
                        batchNumber = if (payload.batchNumber.isNotBlank()) payload.batchNumber else "TX-RECEIVED",
                        stockQuantity = payload.quantity,
                        expiryDate = if (payload.expiryDate > 0L) payload.expiryDate else (now + (365L * 24L * 60L * 60L * 1000L)),
                        price = newItem.price,
                        costPrice = 0.0,
                        receivedAt = now,
                        status = com.example.data.BatchStatus.ACTIVE
                    )

                    val ledgerEntry = com.example.data.InventoryLedgerEntry(
                        inventoryItemId = 0,
                        itemName = newItem.name,
                        batchNumber = initialBatch.batchNumber,
                        transactionType = "TRANSFER_RECEIPT",
                        debitAccount = "BRANCH:$currentBranch",
                        creditAccount = "BRANCH:${payload.fromBranch}",
                        quantity = payload.quantity,
                        unitPrice = newItem.price,
                        totalValue = payload.quantity * newItem.price,
                        referenceId = "RECEIPT_NEW_${task.id}_$now",
                        actorName = updaterName,
                        notes = "Stock transfer receipt of ${payload.quantity} units from ${payload.fromBranch}. Notes: $notes",
                        timestamp = now
                    )

                    val itemMap = mapOf(
                        "name" to newItem.name,
                        "dosage" to newItem.dosage,
                        "stockQuantity" to newItem.stockQuantity,
                        "minRequiredStock" to newItem.minRequiredStock,
                        "category" to newItem.category,
                        "price" to newItem.price,
                        "expiryDate" to newItem.expiryDate,
                        "batchNumber" to newItem.batchNumber,
                        "supplier" to newItem.supplier,
                        "unitForm" to newItem.unitForm,
                        "lastSoldDate" to newItem.lastSoldDate,
                        "totalSoldQuantity" to newItem.totalSoldQuantity,
                        "brand" to newItem.brand,
                        "salesStrategy" to newItem.salesStrategy,
                        "lastUpdated" to newItem.lastUpdated,
                        "branchId" to itemBranchId,
                        "originatingUserUid" to itemUserUid,
                        "imageUri" to (newItem.imageUri ?: "")
                    )
                    val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                        branchId = itemBranchId,
                        entityType = "INVENTORY",
                        entityId = "0",
                        operationType = "UPSERT",
                        payloadJson = org.json.JSONObject(itemMap).toString(),
                        originatingUserUid = itemUserUid
                    )

                    val insertedId = repository.executeInitialStockIntakeTransaction(newItem, initialBatch, ledgerEntry, outboxRecord).toInt()
                    destinationItemId = insertedId
                    finalUpdatedItem = newItem.copy(id = destinationItemId)

                    val taskMap = mapOf(
                        "id" to updatedTask.id,
                        "title" to updatedTask.title,
                        "description" to updatedTask.description,
                        "urgency" to updatedTask.urgency,
                        "category" to updatedTask.category,
                        "isCompleted" to updatedTask.isCompleted,
                        "createdAt" to updatedTask.createdAt,
                        "branchId" to currentBranch,
                        "assignedToName" to (updatedTask.assignedToName ?: ""),
                        "assignedToUid" to (updatedTask.assignedToUid ?: ""),
                        "verifiedBy" to (updatedTask.verifiedBy ?: ""),
                        "verificationNotes" to (updatedTask.verificationNotes ?: ""),
                        "verificationChannel" to (updatedTask.verificationChannel ?: ""),
                        "verificationCustomerName" to (updatedTask.verificationCustomerName ?: ""),
                        "verifiedAt" to (updatedTask.verifiedAt ?: 0L),
                        "isApproved" to updatedTask.isApproved,
                        "approvedBy" to (updatedTask.approvedBy ?: ""),
                        "approvedAt" to (updatedTask.approvedAt ?: 0L),
                        "approvalNotes" to (updatedTask.approvalNotes ?: "")
                    )
                    val taskOutbox = com.example.data.sync.SyncOutboxRecord(
                        branchId = itemBranchId,
                        entityType = "TASK",
                        entityId = updatedTask.id.toString(),
                        operationType = "UPSERT",
                        payloadJson = org.json.JSONObject(taskMap).toString(),
                        originatingUserUid = itemUserUid
                    )
                    repository.updateOperationTaskAndOutbox(updatedTask, taskOutbox)
                    syncEntityToFirestore("branch_inventory", destinationItemId.toString(), itemMap.plus("id" to destinationItemId))
                }
                
                if (currentBranch.isNotEmpty()) {
                    val taskMap = mapOf(
                        "id" to updatedTask.id,
                        "title" to updatedTask.title,
                        "description" to updatedTask.description,
                        "urgency" to updatedTask.urgency,
                        "category" to updatedTask.category,
                        "isCompleted" to updatedTask.isCompleted,
                        "createdAt" to updatedTask.createdAt,
                        "branchId" to currentBranch,
                        "assignedToName" to (updatedTask.assignedToName ?: ""),
                        "assignedToUid" to (updatedTask.assignedToUid ?: ""),
                        "verifiedBy" to (updatedTask.verifiedBy ?: ""),
                        "verificationNotes" to (updatedTask.verificationNotes ?: ""),
                        "verificationChannel" to (updatedTask.verificationChannel ?: ""),
                        "verificationCustomerName" to (updatedTask.verificationCustomerName ?: ""),
                        "verifiedAt" to (updatedTask.verifiedAt ?: 0L),
                        "isApproved" to updatedTask.isApproved,
                        "approvedBy" to (updatedTask.approvedBy ?: ""),
                        "approvedAt" to (updatedTask.approvedAt ?: 0L),
                        "approvalNotes" to (updatedTask.approvalNotes ?: "")
                    )
                    syncEntityToFirestore("branch_operation_tasks", updatedTask.id.toString(), taskMap)
                }
                
                logAuditTrail(
                    action = "TRANSFER_RECEIVED",
                    details = "Successfully verified and received stock transfer of ${payload.quantity} units of ${finalUpdatedItem.name} (${finalUpdatedItem.dosage} • ${finalUpdatedItem.unitForm}, Batch: ${payload.batchNumber}). Notes: $notes",
                    affectedId = destinationItemId.toString()
                )

                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    onFinished(true, "Successfully received stock and finalized transfer.")
                }
            } catch (e: Exception) {
                e.printStackTrace()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    onFinished(false, "Error receiving stock transfer: ${e.message}")
                }
            }
        }
    }

    fun performBulkBranchTransfer(transfers: List<Pair<com.example.data.InventoryItem, Int>>, destinationBranch: String, reason: String) {
        viewModelScope.launch {
            var successCount = 0
            var failCount = 0
            val stringBuilder = StringBuilder()
            val currentBranchName = _currentPharmacistBranchName.value ?: "Careflux"
            val now = System.currentTimeMillis()
            
            transfers.forEach { (item, quantity) ->
                if (item.branchId.isBlank() || item.originatingUserUid.isBlank()) {
                    failCount++
                    stringBuilder.append("• ${item.name}: Missing branch/user lineage\n")
                    return@forEach
                }
                if (item.stockQuantity < quantity) {
                    failCount++
                    stringBuilder.append("• ${item.name}: Insufficient stock\n")
                    return@forEach
                }
                
                val itemBranchId = item.branchId
                val itemUserUid = item.originatingUserUid

                val batches = repository.getBatchesForItemAndBranchDirect(item.id, itemBranchId)
                val activeBatches = batches.filter { it.status == com.example.data.BatchStatus.ACTIVE }
                if (activeBatches.isEmpty()) {
                    failCount++
                    stringBuilder.append("• ${item.name}: No active batches found\n")
                    return@forEach
                }

                val updatedBatches = mutableListOf<com.example.data.InventoryBatch>()
                var remainingToDeduct = quantity
                val sortedBatches = activeBatches.sortedWith(compareBy({ it.expiryDate }, { it.id }))
                for (batch in sortedBatches) {
                    if (remainingToDeduct <= 0) break
                    if (batch.stockQuantity <= 0) continue
                    val deductFromThis = minOf(batch.stockQuantity, remainingToDeduct)
                    updatedBatches.add(batch.copy(stockQuantity = batch.stockQuantity - deductFromThis))
                    remainingToDeduct -= deductFromThis
                }
                if (remainingToDeduct > 0) {
                    failCount++
                    stringBuilder.append("• ${item.name}: Batch stock mismatch\n")
                    return@forEach
                }

                val mutatedIds = updatedBatches.map { it.id }.toSet()
                val untouchedBatches = activeBatches.filter { it.id !in mutatedIds }
                val newTotalStock = untouchedBatches.sumOf { it.stockQuantity } + updatedBatches.sumOf { it.stockQuantity }
                val updated = item.copy(stockQuantity = newTotalStock, lastUpdated = now)
                val ledgerEntry = com.example.data.InventoryLedgerEntry(
                    inventoryItemId = item.id,
                    itemName = item.name,
                    batchNumber = item.batchNumber,
                    transactionType = "BRANCH_TRANSFER",
                    debitAccount = "BRANCH:$destinationBranch",
                    creditAccount = "BRANCH:$currentBranchName",
                    quantity = quantity,
                    unitPrice = item.price,
                    totalValue = quantity * item.price,
                    referenceId = "BULK_TX_${item.id}_$now",
                    actorName = "Pharmacist",
                    notes = "Bulk transfer to $destinationBranch. Reason: $reason",
                    timestamp = now
                )

                val map = mapOf(
                    "id" to updated.id,
                    "name" to updated.name,
                    "dosage" to updated.dosage,
                    "stockQuantity" to updated.stockQuantity,
                    "minRequiredStock" to updated.minRequiredStock,
                    "category" to updated.category,
                    "price" to updated.price,
                    "expiryDate" to updated.expiryDate,
                    "batchNumber" to updated.batchNumber,
                    "supplier" to updated.supplier,
                    "unitForm" to updated.unitForm,
                    "lastSoldDate" to updated.lastSoldDate,
                    "totalSoldQuantity" to updated.totalSoldQuantity,
                    "brand" to updated.brand,
                    "salesStrategy" to updated.salesStrategy,
                    "lastUpdated" to updated.lastUpdated,
                    "branchId" to itemBranchId,
                    "originatingUserUid" to itemUserUid,
                    "imageUri" to (updated.imageUri ?: "")
                )
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = itemBranchId,
                    entityType = "INVENTORY",
                    entityId = updated.id.toString(),
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(map).toString(),
                    originatingUserUid = itemUserUid
                )

                try {
                    repository.executeInventoryBatchMutationTransaction(updated, updatedBatches, ledgerEntry, outboxRecord)
                    syncEntityToFirestore("branch_inventory", updated.id.toString(), map)
                } catch (e: Exception) {
                    failCount++
                    stringBuilder.append("• ${item.name}: ${e.message}\n")
                    return@forEach
                }

                // Automate double-ended Task insertion with structured transfer payload
                val payload = com.example.util.StockTransferPayload(
                    sourceGlobalId = item.globalId,
                    sourceItemId = item.id,
                    name = item.name,
                    dosage = item.dosage,
                    unitForm = item.unitForm,
                    brand = item.brand,
                    category = item.category,
                    batchNumber = item.batchNumber,
                    expiryDate = item.expiryDate,
                    price = item.price,
                    quantity = quantity,
                    fromBranch = currentBranchName,
                    destinationBranch = destinationBranch.trim(),
                    reason = reason
                )

                try {
                    val transferTaskId = (100000..999999).random()
                    val transferTaskMap = mapOf(
                        "id" to transferTaskId,
                        "title" to "INCOMING STOCK TRANSFER",
                        "description" to payload.encodeToTaskDescription(),
                        "urgency" to "High",
                        "category" to "Stock Transfer",
                        "isCompleted" to false,
                        "createdAt" to System.currentTimeMillis(),
                        "branchId" to destinationBranch.trim(),
                        "assignedToName" to "Branch Manager",
                        "assignedToUid" to "",
                        "isApproved" to false,
                        "approvedBy" to "",
                        "approvedAt" to 0L,
                        "approvalNotes" to "",
                        "taskType" to "STOCK_TRANSFER"
                    )
                    repository.upsertRemoteDocument("branch_operation_tasks", transferTaskId.toString(), transferTaskMap)

                    val taskOutbox = com.example.data.sync.SyncOutboxRecord(
                        branchId = destinationBranch.trim(),
                        entityType = "TASK",
                        entityId = transferTaskId.toString(),
                        operationType = "UPSERT",
                        payloadJson = org.json.JSONObject(transferTaskMap).toString(),
                        originatingUserUid = getCurrentUserUid()
                    )
                    repository.insertOperationTaskAndOutbox(
                        com.example.data.OperationTask(
                            id = transferTaskId,
                            title = "INCOMING STOCK TRANSFER",
                            description = payload.encodeToTaskDescription(),
                            urgency = "High",
                            category = "Stock Transfer",
                            isCompleted = false,
                            createdAt = System.currentTimeMillis(),
                            branchId = destinationBranch.trim(),
                            assignedToName = "Branch Manager",
                            taskType = "STOCK_TRANSFER"
                        ),
                        taskOutbox
                    )
                } catch (e: Exception) {
                    e.printStackTrace()
                }

                successCount++
            }
            
            val message = if (failCount == 0) {
                "Bulk transfer of $successCount items completed successfully!"
            } else {
                "Bulk transfer completed: $successCount successful, $failCount failed.\n$stringBuilder"
            }
            android.widget.Toast.makeText(getApplication(), message, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    fun performReturn(
        item: com.example.data.InventoryItem,
        quantity: Int,
        customerName: String,
        reason: String,
        targetBatchId: Int? = null,
        targetBatchGlobalId: String? = null
    ) {
        viewModelScope.launch {
            if (item.branchId.isBlank() || item.originatingUserUid.isBlank()) {
                android.util.Log.e("PharmacyViewModel", "performReturn failed closed: missing lineage on item ${item.id}")
                return@launch
            }
            val now = System.currentTimeMillis()
            val itemBranchId = item.branchId
            val itemUserUid = item.originatingUserUid
            val currentBranchName = _currentPharmacistBranchName.value ?: "Careflux"

            val batches = repository.getBatchesForItemAndBranchDirect(item.id, itemBranchId)
            val activeBatches = batches.filter { it.status == com.example.data.BatchStatus.ACTIVE }

            if (targetBatchId != null && targetBatchId > 0 && !targetBatchGlobalId.isNullOrBlank()) {
                val byId = activeBatches.find { it.id == targetBatchId }
                val byGlobal = activeBatches.find { it.globalId == targetBatchGlobalId }
                if (byId == null || byGlobal == null || byId.id != byGlobal.id) {
                    android.util.Log.e("PharmacyViewModel", "performReturn failed closed: conflicting batch ID ($targetBatchId) and global ID ($targetBatchGlobalId)")
                    android.widget.Toast.makeText(getApplication(), "Conflicting batch identification", android.widget.Toast.LENGTH_LONG).show()
                    return@launch
                }
            }

            val targetBatch: com.example.data.InventoryBatch? = when {
                targetBatchId != null && targetBatchId > 0 -> activeBatches.find { it.id == targetBatchId }
                !targetBatchGlobalId.isNullOrBlank() -> activeBatches.find { it.globalId == targetBatchGlobalId }
                item.batchNumber.isNotBlank() -> {
                    val matching = activeBatches.filter { it.batchNumber.equals(item.batchNumber, ignoreCase = true) }
                    if (matching.size == 1) {
                        matching[0]
                    } else if (matching.size > 1) {
                        android.util.Log.e("PharmacyViewModel", "performReturn failed closed: ambiguous batchNumber (${item.batchNumber}) with multiple active lots.")
                        null
                    } else {
                        null
                    }
                }
                else -> null
            }

            if (targetBatch == null) {
                android.util.Log.e("PharmacyViewModel", "performReturn failed closed: explicit batch identification required for item ${item.id}")
                android.widget.Toast.makeText(getApplication(), "Return requires specific batch identification", android.widget.Toast.LENGTH_LONG).show()
                return@launch
            }

            val mutatedBatch = targetBatch.copy(stockQuantity = targetBatch.stockQuantity + quantity)
            val otherBatches = activeBatches.filter { it.id != mutatedBatch.id }
            val newTotalStock = otherBatches.sumOf { it.stockQuantity } + mutatedBatch.stockQuantity

            val updated = item.copy(stockQuantity = newTotalStock, lastUpdated = now)
            val ledgerEntry = com.example.data.InventoryLedgerEntry(
                inventoryItemId = item.id,
                itemName = item.name,
                batchNumber = mutatedBatch.batchNumber,
                transactionType = "RETURN",
                debitAccount = "BRANCH:$currentBranchName",
                creditAccount = "CUSTOMER:${customerName.ifBlank { "Patient" }}",
                quantity = quantity,
                unitPrice = item.price,
                totalValue = quantity * item.price,
                referenceId = "RETURN_${item.id}_$now",
                actorName = "Pharmacist",
                notes = "Customer return: $reason",
                timestamp = now
            )
            
            val map = mapOf(
                "id" to updated.id,
                "name" to updated.name,
                "dosage" to updated.dosage,
                "stockQuantity" to updated.stockQuantity,
                "minRequiredStock" to updated.minRequiredStock,
                "category" to updated.category,
                "price" to updated.price,
                "expiryDate" to updated.expiryDate,
                "batchNumber" to updated.batchNumber,
                "supplier" to updated.supplier,
                "unitForm" to updated.unitForm,
                "lastSoldDate" to updated.lastSoldDate,
                "totalSoldQuantity" to updated.totalSoldQuantity,
                "brand" to updated.brand,
                "salesStrategy" to updated.salesStrategy,
                "lastUpdated" to updated.lastUpdated,
                "branchId" to itemBranchId,
                "originatingUserUid" to itemUserUid,
                "imageUri" to (updated.imageUri ?: "")
            )
            val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                branchId = itemBranchId,
                entityType = "INVENTORY",
                entityId = updated.id.toString(),
                operationType = "UPSERT",
                payloadJson = org.json.JSONObject(map).toString(),
                originatingUserUid = itemUserUid
            )

            repository.executeInventoryBatchMutationTransaction(updated, listOf(mutatedBatch), ledgerEntry, outboxRecord)
            syncEntityToFirestore("branch_inventory", updated.id.toString(), map)

            logAuditTrail(
                action = "RETURN",
                details = "Customer '$customerName' returned $quantity units of ${item.name} (${item.dosage}). Reason: $reason. Restored to inventory.",
                affectedId = item.id.toString()
            )
            android.widget.Toast.makeText(getApplication(), "Product return logged. Stock restored.", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun performExpiryWriteOff(item: com.example.data.InventoryItem, quantity: Int, reason: String) {
        viewModelScope.launch {
            if (item.branchId.isBlank() || item.originatingUserUid.isBlank()) {
                android.util.Log.e("PharmacyViewModel", "performExpiryWriteOff failed closed: missing lineage on item ${item.id}")
                return@launch
            }
            if (item.stockQuantity < quantity) {
                android.widget.Toast.makeText(getApplication(), "Write-off Failed: Insufficient stock", android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }
            val now = System.currentTimeMillis()
            val itemBranchId = item.branchId
            val itemUserUid = item.originatingUserUid
            val currentBranchName = _currentPharmacistBranchName.value ?: "Careflux"

            val batches = repository.getBatchesForItemAndBranchDirect(item.id, itemBranchId)
            val activeBatches = batches.filter { it.status == com.example.data.BatchStatus.ACTIVE }
            if (activeBatches.isEmpty()) {
                android.util.Log.e("PharmacyViewModel", "performExpiryWriteOff failed closed: no active batches found for item ${item.id}")
                android.widget.Toast.makeText(getApplication(), "Write-off Failed: No active batch records found", android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }

            var remainingToDeduct = quantity
            val updatedBatches = mutableListOf<com.example.data.InventoryBatch>()
            val sorted = activeBatches.sortedWith(compareBy({ it.expiryDate }, { it.id }))
            for (batch in sorted) {
                if (remainingToDeduct <= 0) break
                if (batch.stockQuantity <= 0) continue
                val deductFromThis = minOf(batch.stockQuantity, remainingToDeduct)
                updatedBatches.add(batch.copy(stockQuantity = batch.stockQuantity - deductFromThis))
                remainingToDeduct -= deductFromThis
            }
            if (remainingToDeduct > 0) {
                android.widget.Toast.makeText(getApplication(), "Write-off Failed: Batch stock mismatch", android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }

            val mutatedIds = updatedBatches.map { it.id }.toSet()
            val untouchedBatches = activeBatches.filter { it.id !in mutatedIds }
            val newTotalStock = untouchedBatches.sumOf { it.stockQuantity } + updatedBatches.sumOf { it.stockQuantity }

            val updated = item.copy(stockQuantity = newTotalStock, lastUpdated = now)
            val ledgerEntry = com.example.data.InventoryLedgerEntry(
                inventoryItemId = item.id,
                itemName = item.name,
                batchNumber = item.batchNumber,
                transactionType = "WRITE_OFF",
                debitAccount = "EXPENSE:ExpiryWriteOff",
                creditAccount = "BRANCH:$currentBranchName",
                quantity = quantity,
                unitPrice = item.price,
                totalValue = quantity * item.price,
                referenceId = "WRITEOFF_${item.id}_$now",
                actorName = "Pharmacist",
                notes = "Expiry/Damaged write-off: $reason",
                timestamp = now
            )
            
            val map = mapOf(
                "id" to updated.id,
                "name" to updated.name,
                "dosage" to updated.dosage,
                "stockQuantity" to updated.stockQuantity,
                "minRequiredStock" to updated.minRequiredStock,
                "category" to updated.category,
                "price" to updated.price,
                "expiryDate" to updated.expiryDate,
                "batchNumber" to updated.batchNumber,
                "supplier" to updated.supplier,
                "unitForm" to updated.unitForm,
                "lastSoldDate" to updated.lastSoldDate,
                "totalSoldQuantity" to updated.totalSoldQuantity,
                "brand" to updated.brand,
                "salesStrategy" to updated.salesStrategy,
                "lastUpdated" to updated.lastUpdated,
                "branchId" to itemBranchId,
                "originatingUserUid" to itemUserUid,
                "imageUri" to (updated.imageUri ?: "")
            )
            val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                branchId = itemBranchId,
                entityType = "INVENTORY",
                entityId = updated.id.toString(),
                operationType = "UPSERT",
                payloadJson = org.json.JSONObject(map).toString(),
                originatingUserUid = itemUserUid
            )

            repository.executeInventoryBatchMutationTransaction(updated, updatedBatches, ledgerEntry, outboxRecord)
            syncEntityToFirestore("branch_inventory", updated.id.toString(), map)

            logAuditTrail(
                action = "EXPIRY_WRITE_OFF",
                details = "Wrote-off $quantity units of ${item.name} (${item.dosage}) as expired/damaged. Reason: $reason.",
                affectedId = item.id.toString()
            )
            android.widget.Toast.makeText(getApplication(), "Expired inventory successfully written off & logged", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun claimExpiryAlert(item: com.example.data.InventoryItem, staffName: String) {
        viewModelScope.launch {
            val currentClaim = repository.allExpiryAlertClaims.first().find { it.inventoryItemId == item.id }
            val newClaim = com.example.data.ExpiryAlertClaim(
                inventoryItemId = item.id,
                medicationName = item.name,
                batchNumber = item.batchNumber,
                expiryDate = item.expiryDate,
                claimedByStaffName = staffName,
                claimTimestamp = System.currentTimeMillis(),
                status = "CLAIMED",
                actionTaken = currentClaim?.actionTaken ?: "",
                actionDetails = currentClaim?.actionDetails ?: "",
                actionTimestamp = currentClaim?.actionTimestamp ?: 0L
            )
            repository.insertExpiryAlertClaim(newClaim)
            logAuditTrail(
                action = "CLAIM_EXPIRY_ALERT",
                details = "Pharmacist $staffName claimed responsibility to act on expiring batch ${item.batchNumber.ifBlank { "N/A" }} of ${item.name}.",
                affectedId = item.id.toString()
            )
            android.widget.Toast.makeText(getApplication(), "Expiry alert claimed by $staffName", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun resolveExpiryAlert(item: com.example.data.InventoryItem, staffName: String, actionTaken: String, actionDetails: String) {
        viewModelScope.launch {
            if (actionTaken == "PRICE_DISCOUNT") {
                val newPrice = (item.price * 0.80).coerceAtLeast(0.0)
                val updatedItem = item.copy(
                    price = newPrice,
                    salesStrategy = "20% Near-Expiry Markdown Applied",
                    lastUpdated = System.currentTimeMillis()
                )
                saveAndSyncInventoryItemDirectly(updatedItem)
                val map = mapOf(
                    "id" to updatedItem.id,
                    "name" to updatedItem.name,
                    "dosage" to updatedItem.dosage,
                    "stockQuantity" to updatedItem.stockQuantity,
                    "minRequiredStock" to updatedItem.minRequiredStock,
                    "category" to updatedItem.category,
                    "price" to updatedItem.price,
                    "expiryDate" to updatedItem.expiryDate,
                    "batchNumber" to updatedItem.batchNumber,
                    "supplier" to updatedItem.supplier,
                    "unitForm" to updatedItem.unitForm,
                    "lastSoldDate" to updatedItem.lastSoldDate,
                    "totalSoldQuantity" to updatedItem.totalSoldQuantity,
                    "brand" to updatedItem.brand,
                    "salesStrategy" to updatedItem.salesStrategy,
                    "lastUpdated" to updatedItem.lastUpdated
                )
                syncEntityToFirestore("branch_inventory", updatedItem.id.toString(), map)
            } else if (actionTaken == "RESCUE_MARKETPLACE") {
                val discountedPrice = (item.price * 0.80).coerceAtLeast(0.0)
                createRescueListing(item, item.stockQuantity, discountedPrice, 10.0, 14)
            }

            val claim = com.example.data.ExpiryAlertClaim(
                inventoryItemId = item.id,
                medicationName = item.name,
                batchNumber = item.batchNumber,
                expiryDate = item.expiryDate,
                claimedByStaffName = staffName,
                claimTimestamp = System.currentTimeMillis(),
                status = "RESOLVED",
                actionTaken = actionTaken,
                actionDetails = actionDetails,
                actionTimestamp = System.currentTimeMillis()
            )
            repository.insertExpiryAlertClaim(claim)
            logAuditTrail(
                action = "RESOLVE_EXPIRY_ALERT",
                details = "Pharmacist $staffName resolved expiring batch ${item.batchNumber.ifBlank { "N/A" }} of ${item.name}. Action: $actionTaken ($actionDetails).",
                affectedId = item.id.toString()
            )
            android.widget.Toast.makeText(getApplication(), "Expiry alert marked as resolved by $staffName", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    // Role-Based Team Management - Allowed only for Branch Managers and Admins
    fun updateStaffRoleOrApproval(
        staffUid: String,
        newRole: String,
        isApproved: Boolean,
        staffEmail: String? = null,
        onFinished: ((Boolean, String) -> Unit)? = null,
        auditAction: String = "CONFIGURE_STAFF_ROLE"
    ) {
        val currentAuthUser = authRepository.getCurrentUser()
        if (currentAuthUser == null) {
            val msg = "Authentication required."
            android.widget.Toast.makeText(getApplication(), msg, android.widget.Toast.LENGTH_SHORT).show()
            onFinished?.invoke(false, msg)
            return
        }

        val operatorUid = currentAuthUser.uid
        val operatorEmail = currentAuthUser.email
        val isSystemAdmin = isCurrentUserSystemAdmin()
        val currentRole = _currentPharmacistRole.value ?: ""
        val isBranchManager = currentRole == "Branch Manager"
        val activeBranchId = _currentPharmacistBranchId.value ?: ""

        // 1. Authorization: Only Branch Managers or System Admins can configure staff
        if (!isSystemAdmin && (!isBranchManager || activeBranchId.isBlank())) {
            val msg = "Access Denied: Only Branch Managers can configure staff roles"
            android.widget.Toast.makeText(getApplication(), msg, android.widget.Toast.LENGTH_SHORT).show()
            onFinished?.invoke(false, msg)
            return
        }

        // 2. Prevent Self Privilege Escalation: A user cannot modify their own role or approve/reactivate themselves unless System Admin
        val isSelf = operatorUid == staffUid || (!operatorEmail.isNullOrBlank() && !staffEmail.isNullOrBlank() && operatorEmail.equals(staffEmail, ignoreCase = true))
        if (!isSystemAdmin && isSelf) {
            val msg = "Access Denied: You cannot modify your own role or authorization status."
            android.widget.Toast.makeText(getApplication(), msg, android.widget.Toast.LENGTH_SHORT).show()
            onFinished?.invoke(false, msg)
            return
        }

        // 3. Role Integrity: Validate allowed staff roles
        val allowedStaffRoles = setOf("Pharmacist", "Intern Pharmacist", "Technician", "Cashier")
        val isElevatingToManagerOrAdmin = newRole == "Branch Manager" || newRole.contains("Admin", ignoreCase = true)
        if (isElevatingToManagerOrAdmin && !isSystemAdmin) {
            val msg = "Access Denied: Only administrators can appoint Branch Managers."
            android.widget.Toast.makeText(getApplication(), msg, android.widget.Toast.LENGTH_SHORT).show()
            onFinished?.invoke(false, msg)
            return
        }
        if (newRole !in allowedStaffRoles && !(isSystemAdmin && (newRole == "Branch Manager" || newRole == "Admin"))) {
            val msg = "Invalid staff role: $newRole"
            android.widget.Toast.makeText(getApplication(), msg, android.widget.Toast.LENGTH_SHORT).show()
            onFinished?.invoke(false, msg)
            return
        }

        // 4. Protect existing Branch Managers: A branch manager cannot modify/demote/deactivate another Branch Manager
        val targetExistingMember = _branchStaffList.value.find { member ->
            val mUid = member["uid"]?.toString() ?: member["id"]?.toString() ?: ""
            val mEmail = member["email"]?.toString()
            mUid == staffUid || (!staffEmail.isNullOrBlank() && mEmail.equals(staffEmail, ignoreCase = true))
        }
        val targetExistingRole = targetExistingMember?.get("role")?.toString()
        if (!isSystemAdmin && targetExistingRole == "Branch Manager") {
            val msg = "Access Denied: Cannot modify another Branch Manager."
            android.widget.Toast.makeText(getApplication(), msg, android.widget.Toast.LENGTH_SHORT).show()
            onFinished?.invoke(false, msg)
            return
        }

        // 5. Cross-Branch Protection: Target must belong to the active branch
        if (!isSystemAdmin && targetExistingMember == null && activeBranchId.isNotBlank()) {
            val msg = "Access Denied: Staff member does not belong to the active branch."
            android.widget.Toast.makeText(getApplication(), msg, android.widget.Toast.LENGTH_SHORT).show()
            onFinished?.invoke(false, msg)
            return
        }

        viewModelScope.launch {
            try {
                // Authoritative remote mutation first
                val result = repository.updateStaffCredentials(staffUid, staffEmail, newRole, isApproved, activeBranchId)
                if (result.isFailure) {
                    val msg = result.exceptionOrNull()?.message ?: "Failed to update staff configuration"
                    android.widget.Toast.makeText(getApplication(), msg, android.widget.Toast.LENGTH_SHORT).show()
                    onFinished?.invoke(false, msg)
                    return@launch
                }

                // If currently logged-in user was modified, update active authorization immediately
                if (isSelf) {
                    if (!isApproved) {
                        _currentPharmacistRole.value = "Inactive"
                        prefs.edit().putString("cached_role", "Inactive").apply()
                    } else {
                        _currentPharmacistRole.value = newRole
                        prefs.edit().putString("cached_role", newRole).apply()
                    }
                }

                // Update in-memory roster for active branch
                val targetEmail = staffEmail?.ifBlank { null } ?: if (staffUid.contains("@")) staffUid else null
                _branchStaffList.value = _branchStaffList.value.map { member ->
                    val mUid = member["uid"]?.toString() ?: member["id"]?.toString() ?: ""
                    val mEmail = member["email"]?.toString()
                    val matches = mUid == staffUid ||
                            (!targetEmail.isNullOrBlank() && mEmail.equals(targetEmail, ignoreCase = true))
                    if (matches) {
                        member.toMutableMap().apply {
                            this["role"] = newRole
                            this["isApproved"] = isApproved
                        }
                    } else {
                        member
                    }
                }

                logAuditTrail(
                    action = auditAction,
                    details = if (auditAction == "APPROVE_BRANCH_JOIN_REQUEST") {
                        "Approved branch enrollment request for staff $staffUid ($targetEmail) in branch $activeBranchId: Role=$newRole"
                    } else {
                        "Updated permissions for staff $staffUid ($targetEmail) in branch $activeBranchId: Role=$newRole, Approved=$isApproved"
                    },
                    affectedId = staffUid
                )
                android.widget.Toast.makeText(getApplication(), "Staff credentials configured successfully", android.widget.Toast.LENGTH_SHORT).show()
                onFinished?.invoke(true, "Success")
            } catch (e: Exception) {
                android.util.Log.e("PharmacyViewModel", "Failed to update staff credentials: ${e.message}")
                val msg = "Failed to update staff configuration: ${e.message}"
                android.widget.Toast.makeText(getApplication(), msg, android.widget.Toast.LENGTH_SHORT).show()
                onFinished?.invoke(false, msg)
            }
        }
    }

    /** Explicit manager action for a pending branch enrollment request. */
    fun approveBranchJoinRequest(
        staffUid: String,
        requestedRole: String,
        staffEmail: String? = null,
        onFinished: ((Boolean, String) -> Unit)? = null
    ) {
        updateStaffRoleOrApproval(
            staffUid = staffUid,
            newRole = requestedRole,
            isApproved = true,
            staffEmail = staffEmail,
            onFinished = onFinished,
            auditAction = "APPROVE_BRANCH_JOIN_REQUEST"
        )
    }

    // --- Ad-hoc Profile Branch Enrollment and Setup ---
    fun joinBranch(branchCode: String, role: String = "Pharmacist", onFinished: (Boolean, String) -> Unit) {
        val user = authRepository.getCurrentUser()
        if (user == null) {
            onFinished(false, "Authentication Error: No active user session.")
            return
        }

        val cleanCode = branchCode.trim().uppercase()
        if (cleanCode.isBlank()) {
            onFinished(false, "Please enter a non-empty Branch Code.")
            return
        }

        val deviceModelStr = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"

        viewModelScope.launch {
            val result = repository.joinBranch(
                uid = user.uid,
                email = user.email.orEmpty(),
                displayName = user.displayName ?: user.email?.substringBefore("@") ?: "Staff Pharmacist",
                phoneNumber = _currentPharmacistPhone.value?.ifBlank { "+2348000000000" } ?: "+2348000000000",
                branchCode = cleanCode,
                deviceId = deviceId,
                deviceModel = deviceModelStr,
                requestedRole = role
            )

            result.fold(
                onSuccess = { (branchName, returnedRole) ->
                    // A successful join call means the request was accepted by Firestore,
                    // not that membership was approved. Read the authoritative access
                    // record before changing the active branch or local authorization.
                    val accessResult = repository.getUserBranchAccessRemote(user.uid)
                    val access = accessResult.getOrNull()
                        ?.firstOrNull { (it["branchId"] as? String)?.trim()?.equals(cleanCode, ignoreCase = true) == true }

                    val approved = access?.get("isApproved") as? Boolean ?: false

                    if (!approved) {
                        onFinished(
                            true,
                            "Join request submitted for $branchName ($cleanCode) as $returnedRole. A Branch Manager must approve access before this terminal can enter the branch."
                        )
                        return@fold
                    }

                    val approvedRole = access?.get("role") as? String ?: returnedRole
                    val localUser = repository.getOrCreateLocalUser(
                        globalId = user.uid,
                        fullName = user.displayName ?: user.email?.substringBefore("@") ?: "Staff Pharmacist",
                        phoneNumber = _currentPharmacistPhone.value.orEmpty(),
                        role = approvedRole
                    )

                    repository.ensureUserBranchAccess(
                        localUser.id,
                        cleanCode,
                        isPrimary = access?.get("isPrimary") as? Boolean ?: false
                    )
                    startObservingAuthorizedBranches()

                    _currentPharmacistBranchId.value = cleanCode
                    _currentPharmacistBranchName.value = branchName
                    _currentPharmacistRole.value = approvedRole

                    prefs.edit()
                        .putString("cached_branch_id", cleanCode)
                        .putString("cached_branch_name", branchName)
                        .putString("cached_role", approvedRole)
                        .apply()

                    _branchStaffList.value = emptyList()
                    branchGenerationToken.incrementAndGet()
                    setupBranchRealtimeSync(cleanCode)

                    onFinished(true, "Access confirmed for $branchName ($cleanCode) as $approvedRole.")
                    logAuditTrail("JOIN_BRANCH", "Access confirmed for branch '$branchName' ($cleanCode) as $approvedRole.")
                },
                onFailure = { e ->
                    onFinished(false, e.localizedMessage ?: "Failed to submit branch join request.")
                }
            )
        }
    }

    fun registerBranch(name: String, lga: String, state: String, onFinished: (Boolean, String) -> Unit) {
        val user = authRepository.getCurrentUser()
        if (user == null) {
            onFinished(false, "Authentication Error: No active user session.")
            return
        }
        val cleanName = name.trim()
        val cleanLga = lga.trim().ifBlank { "Ikeja" }
        val cleanState = state.trim().ifBlank { "Lagos" }

        if (cleanName.isBlank()) {
            onFinished(false, "Please enter a non-empty Branch Name.")
            return
        }

        val deviceModelStr = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
        viewModelScope.launch {
            val result = repository.registerBranch(
                uid = user.uid,
                email = user.email.orEmpty(),
                displayName = user.displayName ?: user.email?.substringBefore("@") ?: "Staff Pharmacist",
                phoneNumber = _currentPharmacistPhone.value?.ifBlank { "+2348000000000" } ?: "+2348000000000",
                name = cleanName,
                lga = cleanLga,
                state = cleanState,
                deviceId = deviceId,
                deviceModel = deviceModelStr
            )
            result.fold(
                onSuccess = { randomCode ->
                    val localUser = repository.getOrCreateLocalUser(
                        globalId = user.uid,
                        fullName = user.displayName ?: user.email?.substringBefore("@") ?: "Staff Pharmacist",
                        phoneNumber = _currentPharmacistPhone.value?.ifBlank { "+2348000000000" } ?: "+2348000000000",
                        role = "Branch Manager"
                    )
                    repository.ensureUserBranchAccess(localUser.id, randomCode, isPrimary = false)
                    startObservingAuthorizedBranches()

                    _currentPharmacistBranchId.value = randomCode
                    _currentPharmacistBranchName.value = cleanName
                    _currentPharmacistRole.value = "Branch Manager"
                    prefs.edit()
                        .putString("cached_branch_id", randomCode)
                        .putString("cached_branch_name", cleanName)
                        .putString("cached_role", "Branch Manager")
                        .apply()
                    _branchStaffList.value = emptyList()
                    branchGenerationToken.incrementAndGet()
                    setupBranchRealtimeSync(randomCode)
                    onFinished(true, "Branch registered successfully! Store Code: $randomCode")
                    logAuditTrail("CREATE_BRANCH", "Created branch '$cleanName' and self-assigned as Branch Manager under $randomCode")
                },
                onFailure = { e ->
                    onFinished(false, e.localizedMessage ?: "Failed to register branch.")
                }
            )
        }
    }

    fun deleteBranch(branchId: String, onFinished: (Boolean, String) -> Unit) {
        val user = authRepository.getCurrentUser()
        if (user == null) {
            onFinished(false, "Authentication required.")
            return
        }
        viewModelScope.launch {
            val result = repository.deleteBranch(user.uid, branchId)
            result.fold(
                onSuccess = {
                    logAuditTrail("DELETE_BRANCH", "Deleted branch $branchId from director")
                    if (_currentPharmacistBranchId.value == branchId) {
                        val remaining = _authorizedBranches.value.filter {
                            val id = it["id"] as? String ?: it["code"] as? String
                            id != branchId
                        }
                        val next = remaining.firstOrNull { it["isPrimary"] == true } ?: remaining.firstOrNull()
                        if (next != null) {
                            val nextId = next["id"] as? String ?: next["code"] as? String ?: ""
                            val nextName = next["name"] as? String ?: "Careflux Rx"
                            switchActiveBranch(nextId, nextName)
                        } else {
                            _currentPharmacistBranchId.value = ""
                            _currentPharmacistBranchName.value = "Not Configured"
                        }
                    }
                    onFinished(true, "Branch deleted successfully.")
                },
                onFailure = { e ->
                    onFinished(false, "Failed to delete branch: ${e.localizedMessage}")
                }
            )
        }
    }

    fun deleteDeviceConfig(nodeId: String, onFinished: (Boolean, String) -> Unit) {
        val user = authRepository.getCurrentUser()
        if (user == null) {
            onFinished(false, "Authentication required.")
            return
        }
        val cleanNodeId = nodeId.trim()
        if (cleanNodeId.isBlank()) {
            onFinished(false, "Device ID cannot be blank.")
            return
        }

        val isSystemAdmin = isCurrentUserSystemAdmin()
        val currentRole = _currentPharmacistRole.value ?: ""
        val isBranchManager = currentRole == "Branch Manager"

        if (!isSystemAdmin && !isBranchManager) {
            onFinished(false, "Access Denied: Only Branch Managers or Admins can remove terminals.")
            return
        }

        viewModelScope.launch {
            if (cleanNodeId == deviceId) {
                deviceRepository.clearDeviceRegistration(clearDeviceUuid = false)
            }
            val result = repository.deleteDeviceNode(cleanNodeId)
            result.fold(
                onSuccess = {
                    logAuditTrail("DELETE_NODE", "Deleted device node $cleanNodeId from registry")
                    onFinished(true, "Device node deleted successfully.")
                },
                onFailure = { e ->
                    onFinished(false, "Failed to delete node: ${e.localizedMessage}")
                }
            )
        }
    }

    fun appointManager(branchId: String, branchName: String, pharmacistUid: String, pharmacistName: String, pharmacistEmail: String, onFinished: (Boolean, String) -> Unit) {
        val currentUser = authRepository.getCurrentUser()
        if (currentUser == null) {
            onFinished(false, "Authentication required.")
            return
        }
        viewModelScope.launch {
            val result = repository.appointManager(currentUser.uid, branchId, branchName, pharmacistUid, pharmacistName, pharmacistEmail)
            result.fold(
                onSuccess = {
                    logAuditTrail("APPOINT_MANAGER", "Appointed $pharmacistName as Manager of $branchName ($branchId)")
                    if (currentUser.uid == pharmacistUid) {
                        _currentPharmacistBranchId.value = branchId
                        _currentPharmacistBranchName.value = branchName
                        _currentPharmacistRole.value = "Branch Manager"
                    }
                    onFinished(true, "Successfully appointed $pharmacistName as Manager of $branchName!")
                },
                onFailure = { e ->
                    if (e is SecurityException || e is IllegalArgumentException) {
                        onFinished(false, e.localizedMessage ?: "Unauthorized: Could not appoint manager.")
                        return@fold
                    }
                    try {
                        val payload = mapOf(
                            "pharmacistUid" to pharmacistUid,
                            "branchId" to branchId,
                            "branchName" to branchName,
                            "pharmacistName" to pharmacistName,
                            "pharmacistEmail" to pharmacistEmail
                        )
                        val outbox = com.example.data.sync.SyncOutboxRecord(
                            branchId = branchId,
                            entityType = "ROSTER_APPOINT_MANAGER",
                            entityId = pharmacistUid,
                            operationType = "UPSERT",
                            payloadJson = org.json.JSONObject(payload).toString(),
                            originatingUserUid = currentUser.uid
                        )
                        repository.insertOutboxRecord(outbox)
                        logAuditTrail("APPOINT_MANAGER_QUEUED", "Offline: queued manager appointment for $pharmacistName to $branchId")
                        if (currentUser.uid == pharmacistUid) {
                            _currentPharmacistBranchId.value = branchId
                            _currentPharmacistBranchName.value = branchName
                            _currentPharmacistRole.value = "Branch Manager"
                        }
                        onFinished(true, "Appointed $pharmacistName as Manager (offline queued for sync)")
                    } catch (queueErr: Exception) {
                        onFinished(false, "Failed to appoint manager: ${e.localizedMessage}")
                    }
                }
            )
        }
    }

    fun switchActiveBranch(branchId: String, branchName: String, onFinished: ((Boolean, String) -> Unit)? = null) {
        val cleanBranchId = branchId.trim()
        if (cleanBranchId.isBlank()) {
            fallbackToUnconfiguredBranch(branchName.ifBlank { "Not Configured" })
            onFinished?.invoke(true, "Switched active branch to unconfigured")
            return
        }

        viewModelScope.launch {
            val userUid = getCurrentUserUid()
            if (userUid.isBlank()) {
                onFinished?.invoke(false, "Authentication required to switch branch")
                return@launch
            }

            // Authoritative authorization check against UserBranchAccess model
            val isAuthorized = repository.isUserAuthorizedForBranch(userUid, cleanBranchId) || isCurrentUserSystemAdmin()
            if (!isAuthorized) {
                onFinished?.invoke(false, "Unauthorized: You do not have access to branch $cleanBranchId")
                return@launch
            }

            // Terminal restriction check
            if (!deviceRepository.isTerminalBranchValid(cleanBranchId)) {
                val ownerBranch = deviceRepository.getDeviceBranchId()
                onFinished?.invoke(false, "Terminal restricted: Device is pinned to branch '$ownerBranch' and cannot operate in branch '$cleanBranchId'")
                return@launch
            }

            // Target branch is authorized! Safely switch active context
            _currentPharmacistBranchId.value = cleanBranchId
            _currentPharmacistBranchName.value = branchName

            prefs.edit()
                .putString("cached_branch_id", cleanBranchId)
                .putString("cached_branch_name", branchName)
                .apply()

            // Scope 4: Clear stale roster immediately upon branch switch
            _branchStaffList.value = emptyList()

            val gen = branchGenerationToken.incrementAndGet()
            try {
                // Cancel active listeners deterministically before switching branch sync scope
                val jobsToCancel = activeSyncJobs.toList()
                activeSyncJobs.clear()
                jobsToCancel.forEach { job ->
                    try {
                        job.cancelAndJoin()
                    } catch (e: Exception) {
                        // ignore cancellation exceptions
                    }
                }
                // Do NOT wipe local Room data — offline mutations across branches are preserved safely in Room
            } catch (e: Exception) {
                android.util.Log.w("PharmacyViewModel", "Listener cancellation on branch switch failed: ${e.localizedMessage}")
            }

            setupBranchRealtimeSync(cleanBranchId)
            triggerImmediateSync()

            val user = authRepository.getCurrentUser()
            if (user != null) {
                val result = repository.switchActiveBranch(user.uid, cleanBranchId, branchName)
                result.fold(
                    onSuccess = {
                        logAuditTrail("SWITCH_BRANCH", "User switched active branch context to '$branchName' ($cleanBranchId)")
                        try {
                            deviceRepository.updateBranchAssociation(cleanBranchId)
                        } catch (e: Exception) {
                            android.util.Log.w("PharmacyViewModel", "Device branch association sync failed: ${e.localizedMessage}")
                        }
                        onFinished?.invoke(true, "Switched active branch to $branchName")
                    },
                    onFailure = { e ->
                        logAuditTrail("SWITCH_BRANCH_LOCAL", "Switched active branch locally to '$branchName' (remote sync pending: ${e.localizedMessage})")
                        onFinished?.invoke(true, "Switched active branch locally to $branchName")
                    }
                )
            } else {
                logAuditTrail("SWITCH_BRANCH_LOCAL", "Switched active branch context to '$branchName' ($cleanBranchId)")
                onFinished?.invoke(true, "Switched active branch to $branchName")
            }
        }
    }

    fun updateBranchDetails(branchId: String, newName: String, newLga: String, newState: String, onFinished: (Boolean, String) -> Unit) {
        val user = authRepository.getCurrentUser()
        if (user == null) {
            onFinished(false, "Authentication required.")
            return
        }
        viewModelScope.launch {
            val result = repository.updateBranchDetails(user.uid, branchId, newName, newLga, newState)
            result.fold(
                onSuccess = {
                    logAuditTrail("UPDATE_BRANCH", "Updated details of branch $branchId to Name: $newName, LGA: $newLga, State: $newState")
                    onFinished(true, "Branch details updated successfully.")
                },
                onFailure = { e ->
                    try {
                        val payload = mapOf(
                            "branchId" to branchId,
                            "newName" to newName,
                            "newLga" to newLga,
                            "newState" to newState
                        )
                        val outbox = com.example.data.sync.SyncOutboxRecord(
                            branchId = branchId,
                            entityType = "ROSTER_UPDATE_BRANCH",
                            entityId = branchId,
                            operationType = "UPSERT",
                            payloadJson = org.json.JSONObject(payload).toString(),
                            originatingUserUid = user.uid
                        )
                        repository.insertOutboxRecord(outbox)
                        logAuditTrail("UPDATE_BRANCH_QUEUED", "Offline: queued branch details update for $branchId")
                        onFinished(true, "Branch details updated locally (queued for sync).")
                    } catch (queueErr: Exception) {
                        onFinished(false, "Failed to update branch details: ${e.localizedMessage}")
                    }
                }
            )
        }
    }

    fun updateBranchFeatures(branchId: String, features: Map<String, Boolean>, onFinished: (Boolean, String) -> Unit) {
        val user = authRepository.getCurrentUser()
        if (user == null) {
            onFinished(false, "Authentication required.")
            return
        }
        if (branchId.isBlank()) {
            onFinished(false, "Branch ID cannot be empty.")
            return
        }
        viewModelScope.launch {
            val result = repository.updateBranchFeatures(user.uid, branchId, features)
            result.fold(
                onSuccess = {
                    logAuditTrail("UPDATE_BRANCH_FEATURES", "Updated feature toggles of branch $branchId: $features")
                    
                    val currentList = _allBranches.value.toMutableList()
                    val idx = currentList.indexOfFirst { (it["id"] as? String) == branchId || (it["code"] as? String) == branchId }
                    if (idx >= 0) {
                        val updatedBranch = currentList[idx].toMutableMap()
                        features.forEach { (k, v) -> updatedBranch[k] = v }
                        currentList[idx] = updatedBranch
                        _allBranches.value = currentList
                    }
                    
                    onFinished(true, "Branch features updated successfully.")
                },
                onFailure = { e ->
                    onFinished(false, "Failed to update branch features: ${e.localizedMessage}")
                }
            )
        }
    }

    fun deletePharmacist(pharmacistUid: String, pharmacistName: String, branchId: String?, role: String?, onFinished: (Boolean, String) -> Unit) {
        val user = authRepository.getCurrentUser()
        if (user == null) {
            onFinished(false, "Authentication required.")
            return
        }

        val operatorUid = user.uid
        val isSystemAdmin = isCurrentUserSystemAdmin()
        val currentRole = _currentPharmacistRole.value ?: ""
        val isBranchManager = currentRole == "Branch Manager"
        val activeBranchId = _currentPharmacistBranchId.value ?: ""

        // 1. Authorization: Only Branch Managers or System Admins can remove staff
        if (!isSystemAdmin && (!isBranchManager || activeBranchId.isBlank())) {
            onFinished(false, "Access Denied: Only Branch Managers can remove staff.")
            return
        }

        // 2. Prevent self-deletion
        if (!isSystemAdmin && operatorUid == pharmacistUid) {
            onFinished(false, "Access Denied: You cannot delete your own account.")
            return
        }

        // 3. Protect Branch Managers from deletion by non-admins
        if (!isSystemAdmin && role == "Branch Manager") {
            onFinished(false, "Access Denied: Cannot delete Branch Manager accounts.")
            return
        }

        // 4. Cross-Branch Protection
        val targetBranchId = branchId ?: activeBranchId
        if (!isSystemAdmin && targetBranchId != activeBranchId) {
            onFinished(false, "Access Denied: Cross-branch staff removal is prohibited.")
            return
        }

        viewModelScope.launch {
            val result = repository.deletePharmacist(pharmacistUid, targetBranchId, role)
            result.fold(
                onSuccess = {
                    logAuditTrail("DELETE_PHARMACIST", "Deleted pharmacist account: $pharmacistName ($pharmacistUid) from branch $targetBranchId")
                    _branchStaffList.value = _branchStaffList.value.filter {
                        val mUid = it["uid"]?.toString() ?: it["id"]?.toString() ?: ""
                        mUid != pharmacistUid
                    }
                    onFinished(true, "Staff removed successfully.")
                },
                onFailure = { e ->
                    try {
                        val payload = mapOf(
                            "pharmacistUid" to pharmacistUid,
                            "branchId" to targetBranchId,
                            "role" to (role ?: "Pharmacist")
                        )
                        val outbox = com.example.data.sync.SyncOutboxRecord(
                            branchId = targetBranchId,
                            entityType = "ROSTER_REMOVE_STAFF",
                            entityId = pharmacistUid,
                            operationType = "DELETE",
                            payloadJson = org.json.JSONObject(payload).toString(),
                            originatingUserUid = operatorUid
                        )
                        repository.insertOutboxRecord(outbox)
                        logAuditTrail("DELETE_PHARMACIST_QUEUED", "Offline: queued staff removal for $pharmacistName ($pharmacistUid) from branch $targetBranchId")
                        _branchStaffList.value = _branchStaffList.value.filter {
                            val mUid = it["uid"]?.toString() ?: it["id"]?.toString() ?: ""
                            mUid != pharmacistUid
                        }
                        onFinished(true, "Staff removed locally (queued for sync).")
                    } catch (queueErr: Exception) {
                        onFinished(false, "Failed to remove staff: ${e.localizedMessage}")
                    }
                }
            )
        }
    }

    fun updatePharmacistProfile(newName: String, newPhone: String, onFinished: (Boolean, String) -> Unit) {
        val user = authRepository.getCurrentUser()
        if (user == null) {
            onFinished(false, "Authentication required.")
            return
        }
        val cleanName = newName.trim()
        val cleanPhone = newPhone.trim().replace(Regex("[^+\\d]"), "")
        if (cleanName.isBlank()) {
            onFinished(false, "Full Name cannot be empty.")
            return
        }
        if (cleanPhone.isBlank()) {
            onFinished(false, "Phone Number cannot be empty.")
            return
        }

        _currentPharmacistName.value = cleanName
        _currentPharmacistPhone.value = cleanPhone

        viewModelScope.launch {
            try {
                authRepository.updateDisplayName(cleanName)
            } catch (e: Exception) {
                android.util.Log.e("PharmacyViewModel", "Auth profile display name update failed", e)
            }

            val updateData = mapOf(
                "displayName" to cleanName,
                "phoneNumber" to cleanPhone
            )
            val result = repository.upsertRemoteDocument("registered_pharmacists", user.uid, updateData)
            result.fold(
                onSuccess = {
                    onFinished(true, "Profile updated successfully.")
                    logAuditTrail("UPDATE_PROFILE", "User updated profile name to '$cleanName' and phone to '$cleanPhone'.")
                },
                onFailure = { e ->
                    onFinished(false, "Failed to update profile: ${e.localizedMessage}")
                }
            )
        }
    }

    sealed class SyncState {
        object Synced : SyncState()
        object Syncing : SyncState()
        data class Error(val message: String) : SyncState()
    }

    private fun isNetworkAvailable(context: Context): Boolean {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val activeNetwork = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
        return capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun initializeBranchWorkspaceData(onFinished: (Boolean, String) -> Unit) {
        val user = authRepository.getCurrentUser()
        val bId = _currentPharmacistBranchId.value
        if (user == null || bId.isNullOrBlank()) {
            onFinished(false, "Authentication or Branch registration required before initializing baseline reference datasets.")
            return
        }

        viewModelScope.launch {
            try {
                // 1. Clear existing local database tables to avoid duplicates and ensure a pristine experience
                repository.clearAllData()

                val now = System.currentTimeMillis()

                // 2. Populate 10 realistic medicines (with batch, alert levels, pricing, suppliers, etc.)
                val medicines = listOf(
                    com.example.data.InventoryItem(
                        id = generateUniqueId(),
                        name = "Aldomet",
                        dosage = "250mg",
                        stockQuantity = 23,
                        minRequiredStock = 11,
                        category = "Antihypertensive",
                        price = 2000.0,
                        expiryDate = now + (365L * 24 * 60 * 60 * 1000), // 1 year expiry
                        batchNumber = "ALD-0982-A",
                        supplier = "Aspen Port Elizabeth",
                        unitForm = "Tablet",
                        brand = "Aspen",
                        salesStrategy = "FIFO",
                        lastUpdated = now
                    ),
                    com.example.data.InventoryItem(
                        id = generateUniqueId(),
                        name = "Amartem Soft Gel",
                        dosage = "20/120mg",
                        stockQuantity = 45,
                        minRequiredStock = 10,
                        category = "Antimalarial",
                        price = 1500.0,
                        expiryDate = now + (240L * 24 * 60 * 60 * 1000), // 8 months
                        batchNumber = "AMT-7741-K",
                        supplier = "Fidson Healthcare PLC",
                        unitForm = "Capsule",
                        brand = "Fidson",
                        salesStrategy = "FEFO",
                        lastUpdated = now
                    ),
                    com.example.data.InventoryItem(
                        id = generateUniqueId(),
                        name = "Glucophage",
                        dosage = "500mg",
                        stockQuantity = 5, // Alert state!
                        minRequiredStock = 15,
                        category = "Antidiabetic",
                        price = 1200.0,
                        expiryDate = now + (180L * 24 * 60 * 60 * 1000),
                        batchNumber = "GLU-1029-B",
                        supplier = "Merck Group",
                        unitForm = "Tablet",
                        brand = "Merck",
                        salesStrategy = "FEFO",
                        lastUpdated = now
                    ),
                    com.example.data.InventoryItem(
                        id = generateUniqueId(),
                        name = "Ventolin Inhaler",
                        dosage = "100mcg",
                        stockQuantity = 18,
                        minRequiredStock = 8,
                        category = "Bronchodilator",
                        price = 3500.0,
                        expiryDate = now + (500L * 24 * 60 * 60 * 1000),
                        batchNumber = "VEN-8832-I",
                        supplier = "GlaxoSmithKline (GSK)",
                        unitForm = "Inhaler",
                        brand = "GSK",
                        salesStrategy = "FIFO",
                        lastUpdated = now
                    ),
                    com.example.data.InventoryItem(
                        id = generateUniqueId(),
                        name = "Panadol Optizorb",
                        dosage = "500mg",
                        stockQuantity = 120,
                        minRequiredStock = 20,
                        category = "Analgesic",
                        price = 800.0,
                        expiryDate = now + (720L * 24 * 60 * 60 * 1000),
                        batchNumber = "PAN-5011-L",
                        supplier = "GSK Nigeria",
                        unitForm = "Tablet",
                        brand = "Panadol",
                        salesStrategy = "FEFO",
                        lastUpdated = now
                    ),
                    com.example.data.InventoryItem(
                        id = generateUniqueId(),
                        name = "Co-Diovan",
                        dosage = "80/12.5mg",
                        stockQuantity = 2, // Alert state!
                        minRequiredStock = 10,
                        category = "Antihypertensive",
                        price = 6500.0,
                        expiryDate = now + (120L * 24 * 60 * 60 * 1000),
                        batchNumber = "COD-4491-X",
                        supplier = "Novartis Pharmaceuticals",
                        unitForm = "Tablet",
                        brand = "Novartis",
                        salesStrategy = "FIFO",
                        lastUpdated = now
                    ),
                    com.example.data.InventoryItem(
                        id = generateUniqueId(),
                        name = "Augmentin",
                        dosage = "625mg",
                        stockQuantity = 15,
                        minRequiredStock = 10,
                        category = "Antibiotic",
                        price = 5000.0,
                        expiryDate = now + (300L * 24 * 60 * 60 * 1000),
                        batchNumber = "AUG-2321-Y",
                        supplier = "GSK Commercial",
                        unitForm = "Tablet",
                        brand = "GSK",
                        salesStrategy = "FIFO",
                        lastUpdated = now
                    ),
                    com.example.data.InventoryItem(
                        id = generateUniqueId(),
                        name = "Lipitor",
                        dosage = "20mg",
                        stockQuantity = 30,
                        minRequiredStock = 10,
                        category = "Lipid-lowering agent",
                        price = 4800.0,
                        expiryDate = now + (450L * 24 * 60 * 60 * 1000),
                        batchNumber = "LIP-5521-Z",
                        supplier = "Pfizer Specialty",
                        unitForm = "Tablet",
                        brand = "Pfizer",
                        salesStrategy = "FEFO",
                        lastUpdated = now
                    ),
                    com.example.data.InventoryItem(
                        id = generateUniqueId(),
                        name = "Gaviscon Double Action",
                        dosage = "150ml",
                        stockQuantity = 8,
                        minRequiredStock = 5,
                        category = "Antacid",
                        price = 2400.0,
                        expiryDate = now + (90L * 24 * 60 * 60 * 1000), // Expiring soon!
                        batchNumber = "GAV-9032-M",
                        supplier = "Reckitt Benckiser",
                        unitForm = "Suspension",
                        brand = "Reckitt",
                        salesStrategy = "FEFO",
                        lastUpdated = now
                    ),
                    com.example.data.InventoryItem(
                        id = generateUniqueId(),
                        name = "Claritin (Loratadine)",
                        dosage = "10mg",
                        stockQuantity = 50,
                        minRequiredStock = 15,
                        category = "Antihistamine",
                        price = 1000.0,
                        expiryDate = now + (600L * 24 * 60 * 60 * 1000),
                        batchNumber = "CLA-1120-N",
                        supplier = "Bayer Healthcare",
                        unitForm = "Tablet",
                        brand = "Bayer",
                        salesStrategy = "FIFO",
                        lastUpdated = now
                    )
                )

                for (med in medicines) {
                    val batches = mutableListOf<com.example.data.InventoryBatch>()
                    val firstBatch = com.example.data.InventoryBatch(
                        inventoryItemId = med.id,
                        batchNumber = med.batchNumber,
                        stockQuantity = med.stockQuantity,
                        expiryDate = med.expiryDate,
                        price = med.price,
                        supplier = med.supplier,
                        status = com.example.data.BatchStatus.ACTIVE
                    )
                    batches.add(firstBatch)

                    // Also inject some expired batches to demonstrate the proactive blocking mechanism
                    if (med.name == "Aldomet") {
                        val expiredBatch = com.example.data.InventoryBatch(
                            inventoryItemId = med.id,
                            batchNumber = "ALD-EXPIRED-TEST",
                            stockQuantity = 15,
                            expiryDate = now - (30L * 24 * 60 * 60 * 1000), // Expired 30 days ago!
                            price = med.price,
                            supplier = med.supplier,
                            status = com.example.data.BatchStatus.EXPIRED
                        )
                        batches.add(expiredBatch)
                    } else if (med.name == "Gaviscon Double Action") {
                        val expiredBatch = com.example.data.InventoryBatch(
                            inventoryItemId = med.id,
                            batchNumber = "GAV-EXPIRED-TEST",
                            stockQuantity = 8,
                            expiryDate = now - (15L * 24 * 60 * 60 * 1000), // Expired 15 days ago!
                            price = med.price,
                            supplier = med.supplier,
                            status = com.example.data.BatchStatus.EXPIRED
                        )
                        batches.add(expiredBatch)
                    }

                    val totalRollup = batches.filter { it.status == com.example.data.BatchStatus.ACTIVE }.sumOf { it.stockQuantity }
                    val seededMed = med.copy(stockQuantity = totalRollup)
                    repository.insertInventoryItem(seededMed)
                    batches.forEach { repository.insertInventoryBatch(it) }

                    val ledgerEntry = com.example.data.InventoryLedgerEntry(
                        inventoryItemId = med.id,
                        itemName = med.name,
                        batchNumber = med.batchNumber,
                        transactionType = "INITIAL_STOCK",
                        debitAccount = "BRANCH:Careflux",
                        creditAccount = "SYSTEM:InitialSeed",
                        quantity = totalRollup,
                        unitPrice = med.price,
                        totalValue = totalRollup * med.price,
                        referenceId = "SEED_${med.id}_$now",
                        actorName = "System",
                        notes = "Initial seed data intake",
                        timestamp = now
                    )
                    repository.insertInventoryLedgerEntry(ledgerEntry)
                }

                // 3. Populate 5 customers (Chinedu, Fatima, Olumide, Amina, Emeka)
                val customerList = listOf(
                    com.example.data.Customer(
                        id = generateUniqueId(),
                        name = "Chinedu Okafor",
                        phoneNumber = "+2348031234567",
                        email = "chinedu.okafor@gmail.com",
                        notes = "Chronic hypertensive patient. Highly compliant.",
                        loyaltyPoints = 120,
                        refillStreak = 4,
                        dateAdded = now - (60L * 24 * 60 * 60 * 1000),
                        age = 42,
                        gender = "Male",
                        state = "Lagos",
                        lga = "Ikeja",
                        city = "Ikeja"
                    ),
                    com.example.data.Customer(
                        id = generateUniqueId(),
                        name = "Fatima Yusuf",
                        phoneNumber = "+2348057654321",
                        email = "fatima.y@yahoo.com",
                        notes = "First trimester prenatal customer. Responsive.",
                        loyaltyPoints = 30,
                        refillStreak = 1,
                        dateAdded = now - (15L * 24 * 60 * 60 * 1000),
                        age = 29,
                        gender = "Female",
                        state = "FCT",
                        lga = "Abuja Municipal",
                        city = "Garki"
                    ),
                    com.example.data.Customer(
                        id = generateUniqueId(),
                        name = "Olumide Adebayo",
                        phoneNumber = "+2348029876543",
                        email = "olumide.adebayo@outlook.com",
                        notes = "Type 2 Diabetic. Requires support on lifestyle adjustments.",
                        loyaltyPoints = 85,
                        refillStreak = 3,
                        dateAdded = now - (45L * 24 * 60 * 60 * 1000),
                        age = 55,
                        gender = "Male",
                        state = "Oyo",
                        lga = "Ibadan North",
                        city = "Ibadan"
                    ),
                    com.example.data.Customer(
                        id = generateUniqueId(),
                        name = "Amina Bello",
                        phoneNumber = "+2348091112223",
                        email = "amina.b@gmail.com",
                        notes = "Moderate persistent asthmatic. Uses salbutamol inhaler.",
                        loyaltyPoints = 50,
                        refillStreak = 2,
                        dateAdded = now - (30L * 24 * 60 * 60 * 1000),
                        age = 34,
                        gender = "Female",
                        state = "Kano",
                        lga = "Kano Municipal",
                        city = "Kano"
                    ),
                    com.example.data.Customer(
                        id = generateUniqueId(),
                        name = "Emeka Nwachukwu",
                        phoneNumber = "+2348123456789",
                        email = "emeka.n@careflux.com",
                        notes = "Elderly cardiac patient. Needs monthly delivery service.",
                        loyaltyPoints = 210,
                        refillStreak = 6,
                        dateAdded = now - (90L * 24 * 60 * 60 * 1000),
                        age = 61,
                        gender = "Male",
                        state = "Enugu",
                        lga = "Enugu North",
                        city = "Enugu"
                    )
                )

                for (cust in customerList) {
                    repository.insertCustomer(cust)
                    val custMap = mapOf(
                        "id" to cust.id,
                        "name" to cust.name,
                        "phoneNumber" to cust.phoneNumber,
                        "email" to cust.email,
                        "notes" to cust.notes,
                        "loyaltyPoints" to cust.loyaltyPoints,
                        "refillStreak" to cust.refillStreak,
                        "dateAdded" to cust.dateAdded,
                        "age" to cust.age,
                        "gender" to cust.gender,
                        "state" to cust.state,
                        "lga" to cust.lga,
                        "city" to cust.city
                    )
                    syncEntityToFirestore("branch_customers", cust.id.toString(), custMap)
                }

                // 4. Link Medications and active Clinical Interventions to the customers
                val chinedu = customerList[0]
                val fatima = customerList[1]
                val olumide = customerList[2]
                val amina = customerList[3]
                val emeka = customerList[4]

                val medAldomet = medicines[0]
                val medGlucophage = medicines[2]
                val medCoDiovan = medicines[5]

                // Insert Customer Medications
                val custMeds = listOf(
                    com.example.data.CustomerMedication(
                        id = generateUniqueId(),
                        customerId = chinedu.id,
                        inventoryItemId = medAldomet.id,
                        medicationName = "${medAldomet.name} ${medAldomet.dosage}",
                        customDosage = "Take 1 tablet twice daily",
                        cost = 2000.0,
                        cycleDays = 30,
                        nextRefillDate = now + (10L * 24 * 60 * 60 * 1000),
                        dateAdded = now - (20L * 24 * 60 * 60 * 1000)
                    ),
                    com.example.data.CustomerMedication(
                        id = generateUniqueId(),
                        customerId = olumide.id,
                        inventoryItemId = medGlucophage.id,
                        medicationName = "${medGlucophage.name} ${medGlucophage.dosage}",
                        customDosage = "Take 1 tablet with meals twice daily",
                        cost = 1200.0,
                        cycleDays = 30,
                        nextRefillDate = now + (5L * 24 * 60 * 60 * 1000),
                        dateAdded = now - (25L * 24 * 60 * 60 * 1000)
                    ),
                    com.example.data.CustomerMedication(
                        id = generateUniqueId(),
                        customerId = emeka.id,
                        inventoryItemId = medCoDiovan.id,
                        medicationName = "${medCoDiovan.name} ${medCoDiovan.dosage}",
                        customDosage = "Take 1 tablet daily in the morning",
                        cost = 6500.0,
                        cycleDays = 30,
                        nextRefillDate = now + (2L * 24 * 60 * 60 * 1000),
                        dateAdded = now - (28L * 24 * 60 * 60 * 1000)
                    )
                )

                for (med in custMeds) {
                    repository.insertCustomerMedication(med)
                    val medMap = mapOf(
                        "id" to med.id,
                        "customerId" to med.customerId,
                        "inventoryItemId" to med.inventoryItemId,
                        "medicationName" to med.medicationName,
                        "customDosage" to med.customDosage,
                        "cost" to med.cost,
                        "cycleDays" to med.cycleDays,
                        "nextRefillDate" to med.nextRefillDate
                    )
                    syncEntityToFirestore("branch_customer_medications", med.id.toString(), medMap)
                }

                // Insert Clinical Interventions
                val interventions = listOf(
                    com.example.data.ClinicalIntervention(
                        id = generateUniqueId(),
                        customerId = chinedu.id,
                        presentation = "Patient complaining of mild fatigue and swelling in lower extremities (ankles) since starting Aldomet.",
                        testResults = "BP: 145/95 mmHg, HR: 72 bpm. Mild bilateral ankle edema noticed.",
                        recommendation = "Consulted prescribing physician to consider reducing dosage or adding low-dose thiazide. Advised sodium restriction and elevation of legs.",
                        currentStatus = "In Progress",
                        followUpDay3Sent = true,
                        followUpDay7Sent = false,
                        followUpDay14Sent = false,
                        dateAdded = now - (3L * 24 * 60 * 60 * 1000)
                    ),
                    com.example.data.ClinicalIntervention(
                        id = generateUniqueId(),
                        customerId = fatima.id,
                        presentation = "Unexplained mild urticarial skin rash developed after starting a new prenatal multivitamin.",
                        testResults = "No fever, localized rash on trunk. Normal vitals.",
                        recommendation = "Advised temporary cessation of multivitamin. Recommended cetirizine 10mg daily for rash and referral to gynecologist for pregnancy-safe alternatives.",
                        currentStatus = "Completed",
                        followUpDay3Sent = true,
                        followUpDay7Sent = true,
                        followUpDay14Sent = false,
                        dateAdded = now - (10L * 24 * 60 * 60 * 1000)
                    )
                )

                for (inter in interventions) {
                    repository.insertClinicalIntervention(inter)
                    val interMap = mapOf(
                        "id" to inter.id,
                        "customerId" to inter.customerId,
                        "presentation" to inter.presentation,
                        "testResults" to inter.testResults,
                        "recommendation" to inter.recommendation,
                        "currentStatus" to inter.currentStatus,
                        "followUpDay3Sent" to inter.followUpDay3Sent,
                        "followUpDay7Sent" to inter.followUpDay7Sent,
                        "followUpDay14Sent" to inter.followUpDay14Sent,
                        "dateAdded" to inter.dateAdded
                    )
                    syncEntityToFirestore("branch_interventions", inter.id.toString(), interMap)
                }

                // 5. Populate 10 medication sales and receipts over the past 7 days (to instantly hydrate analytics charts)
                val baseTime = now - (7L * 24 * 60 * 60 * 1000)
                val salesData = listOf(
                    com.example.data.MedicationSale(
                        id = generateUniqueId(),
                        productName = "Aldomet",
                        brand = "Aspen",
                        genericName = "Methyldopa",
                        category = "Antihypertensive",
                        quantitySold = 2,
                        dateSold = baseTime + (1L * 24 * 60 * 60 * 1000),
                        salePrice = 4000.0,
                        batchNumber = "ALD-0982-A",
                        patientAge = 42,
                        patientGender = "Male",
                        patientState = "Lagos",
                        patientLga = "Ikeja"
                    ),
                    com.example.data.MedicationSale(
                        id = generateUniqueId(),
                        productName = "Amartem Soft Gel",
                        brand = "Fidson",
                        genericName = "Artemether/Lumefantrine",
                        category = "Antimalarial",
                        quantitySold = 1,
                        dateSold = baseTime + (2L * 24 * 60 * 60 * 1000),
                        salePrice = 1500.0,
                        batchNumber = "AMT-7741-K",
                        patientAge = 25,
                        patientGender = "Female",
                        patientState = "Lagos",
                        patientLga = "Ikeja"
                    ),
                    com.example.data.MedicationSale(
                        id = generateUniqueId(),
                        productName = "Panadol Optizorb",
                        brand = "Panadol",
                        genericName = "Paracetamol",
                        category = "Analgesic",
                        quantitySold = 5,
                        dateSold = baseTime + (3L * 24 * 60 * 60 * 1000),
                        salePrice = 4000.0,
                        batchNumber = "PAN-5011-L",
                        patientAge = 35,
                        patientGender = "Male",
                        patientState = "Lagos",
                        patientLga = "Ikeja"
                    ),
                    com.example.data.MedicationSale(
                        id = generateUniqueId(),
                        productName = "Ventolin Inhaler",
                        brand = "GSK",
                        genericName = "Salbutamol",
                        category = "Bronchodilator",
                        quantitySold = 1,
                        dateSold = baseTime + (4L * 24 * 60 * 60 * 1000),
                        salePrice = 3500.0,
                        batchNumber = "VEN-8832-I",
                        patientAge = 14,
                        patientGender = "Female",
                        patientState = "Lagos",
                        patientLga = "Ikeja"
                    ),
                    com.example.data.MedicationSale(
                        id = generateUniqueId(),
                        productName = "Augmentin",
                        brand = "GSK",
                        genericName = "Amoxicillin/Clavulanate",
                        category = "Antibiotic",
                        quantitySold = 1,
                        dateSold = baseTime + (5L * 24 * 60 * 60 * 1000),
                        salePrice = 5000.0,
                        batchNumber = "AUG-2321-Y",
                        patientAge = 29,
                        patientGender = "Female",
                        patientState = "Lagos",
                        patientLga = "Ikeja"
                    ),
                    com.example.data.MedicationSale(
                        id = generateUniqueId(),
                        productName = "Lipitor",
                        brand = "Pfizer",
                        genericName = "Atorvastatin",
                        category = "Lipid-lowering agent",
                        quantitySold = 2,
                        dateSold = baseTime + (5L * 24 * 60 * 60 * 1000) + (12 * 60 * 60 * 1000),
                        salePrice = 9600.0,
                        batchNumber = "LIP-5521-Z",
                        patientAge = 58,
                        patientGender = "Male",
                        patientState = "Lagos",
                        patientLga = "Ikeja"
                    ),
                    com.example.data.MedicationSale(
                        id = generateUniqueId(),
                        productName = "Gaviscon Double Action",
                        brand = "Reckitt",
                        genericName = "Sodium Alginate",
                        category = "Antacid",
                        quantitySold = 2,
                        dateSold = baseTime + (6L * 24 * 60 * 60 * 1000),
                        salePrice = 4800.0,
                        batchNumber = "GAV-9032-M",
                        patientAge = 40,
                        patientGender = "Male",
                        patientState = "Lagos",
                        patientLga = "Ikeja"
                    ),
                    com.example.data.MedicationSale(
                        id = generateUniqueId(),
                        productName = "Claritin (Loratadine)",
                        brand = "Bayer",
                        genericName = "Loratadine",
                        category = "Antihistamine",
                        quantitySold = 3,
                        dateSold = baseTime + (6L * 24 * 60 * 60 * 1000) + (10 * 60 * 60 * 1000),
                        salePrice = 3000.0,
                        batchNumber = "CLA-1120-N",
                        patientAge = 31,
                        patientGender = "Female",
                        patientState = "Lagos",
                        patientLga = "Ikeja"
                    ),
                    com.example.data.MedicationSale(
                        id = generateUniqueId(),
                        productName = "Co-Diovan",
                        brand = "Novartis",
                        genericName = "Valsartan/HCTZ",
                        category = "Antihypertensive",
                        quantitySold = 1,
                        dateSold = now - (12 * 60 * 60 * 1000), // Today
                        salePrice = 6500.0,
                        batchNumber = "COD-4491-X",
                        patientAge = 65,
                        patientGender = "Male",
                        patientState = "Lagos",
                        patientLga = "Ikeja"
                    ),
                    com.example.data.MedicationSale(
                        id = generateUniqueId(),
                        productName = "Panadol Optizorb",
                        brand = "Panadol",
                        genericName = "Paracetamol",
                        category = "Analgesic",
                        quantitySold = 4,
                        dateSold = now - (4 * 60 * 60 * 1000), // Today
                        salePrice = 3200.0,
                        batchNumber = "PAN-5011-L",
                        patientAge = 22,
                        patientGender = "Female",
                        patientState = "Lagos",
                        patientLga = "Ikeja"
                    )
                )

                for (sale in salesData) {
                    repository.insertMedicationSale(sale)
                }

                // Insert 5 historical matching receipts
                val receiptsData = listOf(
                    com.example.data.Receipt(
                        id = generateUniqueId(),
                        timestamp = baseTime + (1L * 24 * 60 * 60 * 1000),
                        customerName = chinedu.name,
                        totalAmount = 4000.0,
                        imageFileName = "receipt_aldomet.pdf",
                        isInvoice = false,
                        paymentStatus = "Paid"
                    ),
                    com.example.data.Receipt(
                        id = generateUniqueId(),
                        timestamp = baseTime + (3L * 24 * 60 * 60 * 1000),
                        customerName = "Walk-in Patient",
                        totalAmount = 4000.0,
                        imageFileName = "receipt_panadol.pdf",
                        isInvoice = false,
                        paymentStatus = "Paid"
                    ),
                    com.example.data.Receipt(
                        id = generateUniqueId(),
                        timestamp = baseTime + (5L * 24 * 60 * 60 * 1000),
                        customerName = "Walk-in Patient",
                        totalAmount = 14600.0,
                        imageFileName = "receipt_multi.pdf",
                        isInvoice = false,
                        paymentStatus = "Paid"
                    ),
                    com.example.data.Receipt(
                        id = generateUniqueId(),
                        timestamp = baseTime + (6L * 24 * 60 * 60 * 1000),
                        customerName = amina.name,
                        totalAmount = 7800.0,
                        imageFileName = "receipt_amina.pdf",
                        isInvoice = false,
                        paymentStatus = "Paid"
                    ),
                    com.example.data.Receipt(
                        id = generateUniqueId(),
                        timestamp = now - (4 * 60 * 60 * 1000),
                        customerName = emeka.name,
                        totalAmount = 9700.0,
                        imageFileName = "invoice_emeka.pdf",
                        isInvoice = true,
                        paymentStatus = "Pending"
                    )
                )

                for (rec in receiptsData) {
                    repository.insertReceipt(rec)
                }

                // 6. Populate 5 realistic daily prescription volume entries (for analytics graphs)
                val volumesData = listOf(
                    com.example.data.DailyPrescriptionVolume(dateString = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(now - 4L * 24 * 60 * 60 * 1000)), volume = 45, notes = "Standard weekday patient intake"),
                    com.example.data.DailyPrescriptionVolume(dateString = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(now - 3L * 24 * 60 * 60 * 1000)), volume = 38, notes = "Heavy rain afternoon, lower walk-ins"),
                    com.example.data.DailyPrescriptionVolume(dateString = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(now - 2L * 24 * 60 * 60 * 1000)), volume = 52, notes = "Cooperative medical screening outreach"),
                    com.example.data.DailyPrescriptionVolume(dateString = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(now - 1L * 24 * 60 * 60 * 1000)), volume = 41, notes = "Midweek refills peak"),
                    com.example.data.DailyPrescriptionVolume(dateString = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(now)), volume = 48, notes = "Today's current logged prescriptions")
                )

                for (vol in volumesData) {
                    repository.insertPrescriptionVolume(vol)
                }

                // 7. Populate 5 operational tasks (with assignees and due states)
                val tasksData = listOf(
                    com.example.data.OperationTask(
                        id = generateUniqueId(),
                        title = "Verify Cold Chain Fridge Temperature",
                        description = "Check insulin and vaccine storage temperature logs. Ensure refrigerator remains strictly between 2°C and 8°C. Document reading in physical logbook.",
                        urgency = "High",
                        category = "Manual",
                        isCompleted = false,
                        assignedToName = "Staff Pharmacist"
                    ),
                    com.example.data.OperationTask(
                        id = generateUniqueId(),
                        title = "Audit Controlled Substances Ledger",
                        description = "Perform physical balance reconciliation for Class A prescription medications (Morphine, Fentanyl, Diazepam). Reconcile with digital prescription counts and register books.",
                        urgency = "High",
                        category = "Manual",
                        isCompleted = false,
                        assignedToName = "Branch Manager"
                    ),
                    com.example.data.OperationTask(
                        id = generateUniqueId(),
                        title = "Contact Chinedu Okafor for Refill Schedule",
                        description = "Patient Chinedu is due for Aldomet 250mg refill in 10 days. Reach out to confirm patient status, compliance, and schedule delivery.",
                        urgency = "Medium",
                        category = "Patient Follow-up",
                        isCompleted = false,
                        assignedToName = "Staff Pharmacist"
                    ),
                    com.example.data.OperationTask(
                        id = generateUniqueId(),
                        title = "Prepare quarterly PCN compliance file",
                        description = "Ensure all pharmacist licenses, premises permits, and waste disposal logs are correctly sorted and indexed for the upcoming Pharmacists Council of Nigeria (PCN) inspection.",
                        urgency = "Medium",
                        category = "Manual",
                        isCompleted = false,
                        assignedToName = "Branch Manager"
                    ),
                    com.example.data.OperationTask(
                        id = generateUniqueId(),
                        title = "Restock low-stock Glucophage 500mg",
                        description = "Glucophage inventory has fallen to 5 tablets, which is well below the minimum alert safety threshold of 15. Create procurement draft.",
                        urgency = "High",
                        category = "AI Insight",
                        isCompleted = false,
                        assignedToName = "Staff Pharmacist"
                    )
                )

                for (task in tasksData) {
                    repository.insertOperationTask(task)
                    val taskMap = mapOf(
                        "id" to task.id,
                        "title" to task.title,
                        "description" to task.description,
                        "urgency" to task.urgency,
                        "category" to task.category,
                        "isCompleted" to task.isCompleted,
                        "assignedToName" to task.assignedToName
                    )
                    syncEntityToFirestore("branch_operation_tasks", task.id.toString(), taskMap)
                }

                // Log a nice audit trail
                logAuditTrail("WORKSPACE_INITIALIZE", "Initialized baseline reference datasets and standard medicine catalog for branch operations.")

                onFinished(true, "Branch workspace successfully initialized with standard product catalog, client profiles, historical logs, and task baselines!")
            } catch (e: Exception) {
                e.printStackTrace()
                onFinished(false, "Workspace initialization failed: ${e.localizedMessage}")
            }
        }
    }

    // ==========================================
    // PHASE 27.16: PROCUREMENT VIEWMODEL OPERATIONS
    // ==========================================

    fun getPurchaseOrderLinesFlow(poId: Long): Flow<List<PurchaseOrderLine>> =
        repository.getPurchaseOrderLinesByPoIdFlow(poId)

    fun getPurchaseOrderFlow(poId: Long): Flow<PurchaseOrder?> =
        repository.getPurchaseOrderByIdFlow(poId)

    companion object {
        val AUTHORIZED_PROCUREMENT_ROLES = setOf(
            "pharmacist",
            "branch manager",
            "manager",
            "admin",
            "superadmin",
            "systemadmin",
            "system administrator"
        )

        fun isRoleAuthorizedForProcurement(role: String?): Boolean {
            val normalized = role?.trim()?.lowercase() ?: return false
            if (normalized.isBlank()) return false
            return normalized in AUTHORIZED_PROCUREMENT_ROLES
        }
    }

    fun isCurrentUserAuthorizedForProcurement(): Boolean {
        return isRoleAuthorizedForProcurement(_currentPharmacistRole.value)
    }

    fun canCurrentUserApprovePo(): Boolean = isCurrentUserAuthorizedForProcurement()
    fun canCurrentUserDispatchPo(): Boolean = isCurrentUserAuthorizedForProcurement()
    fun canCurrentUserClosePo(): Boolean = isCurrentUserAuthorizedForProcurement()
    fun canCurrentUserCancelPo(): Boolean = isCurrentUserAuthorizedForProcurement()
    fun canCurrentUserManageSuppliers(): Boolean = isCurrentUserAuthorizedForProcurement()

    fun setCurrentPharmacistRole(role: String?) {
        _currentPharmacistRole.value = role
    }

    fun createSupplier(
        name: String,
        contactPerson: String = "",
        email: String = "",
        phone: String = "",
        address: String = "",
        paymentTerms: String = "Net 30",
        leadTimeDays: Int = 3,
        onResult: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val branchId = getActiveBranchId()
                val userUid = getCurrentUserUid()
                if (branchId.isBlank() || userUid.isBlank()) {
                    onResult(false, "Tenant lineage missing: cannot create supplier without active branch and user.")
                    return@launch
                }
                if (!canCurrentUserManageSuppliers()) {
                    val role = _currentPharmacistRole.value?.trim() ?: "Unknown"
                    onResult(false, "Unauthorized: Role '$role' is not authorized to register suppliers.")
                    return@launch
                }
                if (name.trim().isBlank()) {
                    onResult(false, "Supplier name cannot be blank.")
                    return@launch
                }
                if (leadTimeDays <= 0) {
                    onResult(false, "Lead time must be greater than zero.")
                    return@launch
                }

                val existingSuppliers = repository.getSuppliersByBranchDirect(branchId)
                if (existingSuppliers.any { it.name.equals(name.trim(), ignoreCase = true) }) {
                    onResult(false, "A supplier with the name '${name.trim()}' already exists in this branch.")
                    return@launch
                }

                val now = System.currentTimeMillis()
                val globalId = java.util.UUID.randomUUID().toString()
                val supplier = Supplier(
                    id = 0,
                    globalId = globalId,
                    branchId = branchId,
                    name = name.trim(),
                    contactPerson = contactPerson.trim(),
                    email = email.trim(),
                    phone = phone.trim(),
                    address = address.trim(),
                    paymentTerms = paymentTerms.trim(),
                    leadTimeDays = leadTimeDays,
                    isActive = true,
                    createdAt = now,
                    updatedAt = now,
                    originatingUserUid = userUid,
                    version = 1L
                )

                val payloadMap = mapOf(
                    "globalId" to globalId,
                    "branchId" to branchId,
                    "name" to supplier.name,
                    "contactPerson" to supplier.contactPerson,
                    "email" to supplier.email,
                    "phone" to supplier.phone,
                    "address" to supplier.address,
                    "paymentTerms" to supplier.paymentTerms,
                    "leadTimeDays" to supplier.leadTimeDays,
                    "isActive" to supplier.isActive,
                    "createdAt" to now,
                    "updatedAt" to now,
                    "originatingUserUid" to userUid,
                    "version" to 1L
                )
                val outbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "SUPPLIER",
                    entityId = globalId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(payloadMap).toString(),
                    originatingUserUid = userUid
                )
                repository.executeSupplierCreationTransaction(supplier, outbox)

                logAuditTrail("SUPPLIER_CREATE", "Registered vendor '${supplier.name}' with terms '${supplier.paymentTerms}'.")
                onResult(true, "Supplier '${supplier.name}' created successfully.")
            } catch (e: Exception) {
                e.printStackTrace()
                onResult(false, "Failed to create supplier: ${e.localizedMessage}")
            }
        }
    }

    fun updateSupplier(
        supplierId: Long,
        name: String,
        contactPerson: String = "",
        email: String = "",
        phone: String = "",
        address: String = "",
        paymentTerms: String = "Net 30",
        leadTimeDays: Int = 3,
        expectedVersion: Long? = null,
        onResult: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val branchId = getActiveBranchId()
                val userUid = getCurrentUserUid()
                if (branchId.isBlank() || userUid.isBlank()) {
                    onResult(false, "Tenant lineage missing: cannot edit supplier without active branch and user.")
                    return@launch
                }
                if (!canCurrentUserManageSuppliers()) {
                    val role = _currentPharmacistRole.value?.trim() ?: "Unknown"
                    onResult(false, "Unauthorized: Role '$role' is not authorized to edit suppliers.")
                    return@launch
                }
                if (name.trim().isBlank()) {
                    onResult(false, "Supplier name cannot be blank.")
                    return@launch
                }
                if (leadTimeDays <= 0) {
                    onResult(false, "Lead time must be greater than zero.")
                    return@launch
                }

                val existing = repository.getSupplierById(supplierId)
                if (existing == null) {
                    onResult(false, "Supplier not found: ID $supplierId")
                    return@launch
                }
                if (existing.branchId != branchId) {
                    onResult(false, "Cross-branch supplier edit rejected: supplier belongs to branch '${existing.branchId}'.")
                    return@launch
                }

                val branchSuppliers = repository.getSuppliersByBranchDirect(branchId)
                if (branchSuppliers.any { it.id != supplierId && it.name.equals(name.trim(), ignoreCase = true) }) {
                    onResult(false, "Another supplier with the name '${name.trim()}' already exists in this branch.")
                    return@launch
                }

                val targetVersion = expectedVersion ?: existing.version
                val now = System.currentTimeMillis()
                val newVersion = targetVersion + 1L

                val payloadMap = mapOf(
                    "globalId" to existing.globalId,
                    "branchId" to existing.branchId,
                    "name" to name.trim(),
                    "contactPerson" to contactPerson.trim(),
                    "email" to email.trim(),
                    "phone" to phone.trim(),
                    "address" to address.trim(),
                    "paymentTerms" to paymentTerms.trim(),
                    "leadTimeDays" to leadTimeDays,
                    "isActive" to existing.isActive,
                    "createdAt" to existing.createdAt,
                    "updatedAt" to now,
                    "originatingUserUid" to existing.originatingUserUid,
                    "version" to newVersion
                )
                val outbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "SUPPLIER",
                    entityId = existing.globalId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(payloadMap).toString(),
                    originatingUserUid = userUid
                )

                repository.executeSupplierProfileUpdateTransaction(
                    supplierId = supplierId,
                    branchId = branchId,
                    expectedVersion = targetVersion,
                    name = name.trim(),
                    contactPerson = contactPerson.trim(),
                    email = email.trim(),
                    phone = phone.trim(),
                    address = address.trim(),
                    paymentTerms = paymentTerms.trim(),
                    leadTimeDays = leadTimeDays,
                    now = now,
                    outboxRecord = outbox
                )

                logAuditTrail("SUPPLIER_UPDATE", "Updated vendor profile for '${name.trim()}' (v$newVersion).")
                onResult(true, "Supplier '${name.trim()}' updated successfully.")
            } catch (e: IllegalStateException) {
                onResult(false, "Conflict: ${e.localizedMessage}")
            } catch (e: Exception) {
                e.printStackTrace()
                onResult(false, "Failed to update supplier: ${e.localizedMessage}")
            }
        }
    }

    fun deactivateSupplier(
        supplierId: Long,
        expectedVersion: Long? = null,
        onResult: (Boolean, String) -> Unit
    ) {
        setSupplierActiveStatus(supplierId, false, expectedVersion, onResult)
    }

    fun reactivateSupplier(
        supplierId: Long,
        expectedVersion: Long? = null,
        onResult: (Boolean, String) -> Unit
    ) {
        setSupplierActiveStatus(supplierId, true, expectedVersion, onResult)
    }

    private fun setSupplierActiveStatus(
        supplierId: Long,
        isActive: Boolean,
        expectedVersion: Long? = null,
        onResult: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val branchId = getActiveBranchId()
                val userUid = getCurrentUserUid()
                if (branchId.isBlank() || userUid.isBlank()) {
                    onResult(false, "Tenant lineage missing: cannot modify supplier without active branch and user.")
                    return@launch
                }
                if (!canCurrentUserManageSuppliers()) {
                    val role = _currentPharmacistRole.value?.trim() ?: "Unknown"
                    onResult(false, "Unauthorized: Role '$role' is not authorized to modify supplier status.")
                    return@launch
                }

                val existing = repository.getSupplierById(supplierId)
                if (existing == null) {
                    onResult(false, "Supplier not found: ID $supplierId")
                    return@launch
                }
                if (existing.branchId != branchId) {
                    onResult(false, "Cross-branch supplier status change rejected.")
                    return@launch
                }
                if (existing.isActive == isActive) {
                    val statusText = if (isActive) "active" else "inactive"
                    onResult(true, "Supplier '${existing.name}' is already $statusText.")
                    return@launch
                }

                val targetVersion = expectedVersion ?: existing.version
                val now = System.currentTimeMillis()
                val newVersion = targetVersion + 1L

                val payloadMap = mapOf(
                    "globalId" to existing.globalId,
                    "branchId" to existing.branchId,
                    "name" to existing.name,
                    "contactPerson" to existing.contactPerson,
                    "email" to existing.email,
                    "phone" to existing.phone,
                    "address" to existing.address,
                    "paymentTerms" to existing.paymentTerms,
                    "leadTimeDays" to existing.leadTimeDays,
                    "isActive" to isActive,
                    "createdAt" to existing.createdAt,
                    "updatedAt" to now,
                    "originatingUserUid" to existing.originatingUserUid,
                    "version" to newVersion
                )
                val outbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "SUPPLIER",
                    entityId = existing.globalId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(payloadMap).toString(),
                    originatingUserUid = userUid
                )

                repository.executeSupplierStatusTransaction(
                    supplierId = supplierId,
                    branchId = branchId,
                    expectedVersion = targetVersion,
                    isActive = isActive,
                    now = now,
                    outboxRecord = outbox
                )

                val actionName = if (isActive) "SUPPLIER_REACTIVATE" else "SUPPLIER_DEACTIVATE"
                val actionLabel = if (isActive) "reactivated" else "deactivated"
                logAuditTrail(actionName, "${if (isActive) "Reactivated" else "Deactivated"} vendor '${existing.name}'.")
                onResult(true, "Supplier '${existing.name}' $actionLabel successfully.")
            } catch (e: IllegalStateException) {
                onResult(false, "Conflict: ${e.localizedMessage}")
            } catch (e: Exception) {
                e.printStackTrace()
                onResult(false, "Failed to update supplier status: ${e.localizedMessage}")
            }
        }
    }

    fun deleteSupplier(
        supplierId: Long,
        onResult: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val branchId = getActiveBranchId()
                val userUid = getCurrentUserUid()
                if (branchId.isBlank() || userUid.isBlank()) {
                    onResult(false, "Tenant lineage missing: cannot delete supplier without active branch and user.")
                    return@launch
                }
                if (!canCurrentUserManageSuppliers()) {
                    val role = _currentPharmacistRole.value?.trim() ?: "Unknown"
                    onResult(false, "Unauthorized: Role '$role' is not authorized to delete suppliers.")
                    return@launch
                }

                val existing = repository.getSupplierById(supplierId)
                if (existing == null) {
                    onResult(false, "Supplier not found: ID $supplierId")
                    return@launch
                }
                if (existing.branchId != branchId) {
                    onResult(false, "Cross-branch supplier deletion rejected.")
                    return@launch
                }

                val poCount = repository.getPurchaseOrderCountBySupplier(branchId, supplierId)
                if (poCount > 0) {
                    onResult(false, "Cannot delete supplier '${existing.name}' with $poCount linked purchase order(s). Deactivate the supplier instead to preserve audit history.")
                    return@launch
                }

                val outbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "SUPPLIER",
                    entityId = existing.globalId,
                    operationType = "DELETE",
                    payloadJson = org.json.JSONObject(mapOf(
                        "globalId" to existing.globalId,
                        "branchId" to existing.branchId,
                        "name" to existing.name,
                        "deletedAt" to System.currentTimeMillis()
                    )).toString(),
                    originatingUserUid = userUid
                )

                repository.executeSupplierSafeDeletionTransaction(
                    supplierId = supplierId,
                    branchId = branchId,
                    userUid = userUid,
                    outboxRecord = outbox
                )

                logAuditTrail("SUPPLIER_DELETE", "Deleted vendor record '${existing.name}' (0 linked POs).")
                onResult(true, "Supplier '${existing.name}' deleted successfully.")
            } catch (e: Exception) {
                e.printStackTrace()
                onResult(false, "Failed to delete supplier: ${e.localizedMessage}")
            }
        }
    }

    fun createPurchaseOrder(
        supplierId: Long,
        supplierName: String,
        expectedDeliveryDate: Long = 0L,
        notes: String = "",
        lineItems: List<Triple<Long, Int, Double>>, // inventoryItemId, quantityOrdered, unitCost
        onResult: (Boolean, String, Long?) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val branchId = getActiveBranchId()
                val userUid = getCurrentUserUid()
                if (branchId.isBlank() || userUid.isBlank()) {
                    onResult(false, "Tenant lineage missing: cannot create purchase order.", null)
                    return@launch
                }
                if (lineItems.isEmpty()) {
                    onResult(false, "A purchase order must have at least one line item.", null)
                    return@launch
                }

                if (supplierId > 0L) {
                    val supplier = repository.getSupplierById(supplierId)
                    if (supplier != null) {
                        if (supplier.branchId != branchId) {
                            onResult(false, "Cross-branch purchase order rejected: Supplier belongs to branch '${supplier.branchId}'.", null)
                            return@launch
                        }
                        if (!supplier.isActive) {
                            onResult(false, "Cannot create purchase order: Supplier '${supplier.name}' is inactive.", null)
                            return@launch
                        }
                    }
                }

                val now = System.currentTimeMillis()
                val poGlobalId = java.util.UUID.randomUUID().toString()
                val clientTxId = "TX-PO-${System.currentTimeMillis()}-${java.util.UUID.randomUUID().toString().take(6)}"
                val poNumber = "PO-${(System.currentTimeMillis() % 100000).toString().padStart(5, '0')}"

                var totalPoCost = 0.0
                val poLines = mutableListOf<PurchaseOrderLine>()
                val outboxRecords = mutableListOf<com.example.data.sync.SyncOutboxRecord>()

                for (triple in lineItems) {
                    val (itemId, qty, cost) = triple
                    if (qty <= 0 || cost <= 0.0) {
                        onResult(false, "Invalid quantity ($qty) or unit cost ($cost) on line item.", null)
                        return@launch
                    }
                    val item = repository.getInventoryItemById(itemId.toInt())
                        ?: throw IllegalArgumentException("Inventory item $itemId not found")
                    if (item.branchId != branchId) {
                        throw IllegalArgumentException("Branch mismatch on inventory item $itemId")
                    }

                    val lineCost = qty * cost
                    totalPoCost += lineCost
                    val lineGlobalId = java.util.UUID.randomUUID().toString()

                    val line = PurchaseOrderLine(
                        id = 0,
                        lineGlobalId = lineGlobalId,
                        poId = 0L,
                        poGlobalId = poGlobalId,
                        clientTransactionId = clientTxId,
                        branchId = branchId,
                        inventoryItemId = itemId,
                        productNameSnapshot = item.name,
                        dosageSnapshot = item.dosage,
                        quantityOrdered = qty,
                        quantityReceived = 0,
                        unitCost = cost,
                        totalCost = lineCost,
                        status = PurchaseOrderLine.STATUS_PENDING,
                        createdAt = now,
                        updatedAt = now,
                        originatingUserUid = userUid,
                        version = 1L
                    )
                    poLines.add(line)

                    val linePayload = mapOf(
                        "lineGlobalId" to lineGlobalId,
                        "poGlobalId" to poGlobalId,
                        "clientTransactionId" to clientTxId,
                        "branchId" to branchId,
                        "inventoryItemId" to itemId,
                        "productNameSnapshot" to item.name,
                        "dosageSnapshot" to item.dosage,
                        "quantityOrdered" to qty,
                        "quantityReceived" to 0,
                        "unitCost" to cost,
                        "totalCost" to lineCost,
                        "status" to PurchaseOrderLine.STATUS_PENDING,
                        "createdAt" to now,
                        "updatedAt" to now,
                        "originatingUserUid" to userUid,
                        "version" to 1L
                    )
                    outboxRecords.add(
                        com.example.data.sync.SyncOutboxRecord(
                            branchId = branchId,
                            entityType = "PURCHASE_ORDER_LINE",
                            entityId = lineGlobalId,
                            operationType = "UPSERT",
                            payloadJson = org.json.JSONObject(linePayload).toString(),
                            clientTransactionId = clientTxId,
                            originatingUserUid = userUid
                        )
                    )
                }

                val po = PurchaseOrder(
                    id = 0,
                    poGlobalId = poGlobalId,
                    clientTransactionId = clientTxId,
                    poNumber = poNumber,
                    branchId = branchId,
                    supplierId = supplierId,
                    supplierNameSnapshot = supplierName.trim(),
                    status = PurchaseOrder.STATUS_DRAFT,
                    orderDate = now,
                    expectedDeliveryDate = expectedDeliveryDate,
                    totalCost = totalPoCost,
                    notes = notes.trim(),
                    createdAt = now,
                    updatedAt = now,
                    originatingUserUid = userUid,
                    version = 1L
                )

                val poPayload = mapOf(
                    "poGlobalId" to poGlobalId,
                    "clientTransactionId" to clientTxId,
                    "poNumber" to poNumber,
                    "branchId" to branchId,
                    "supplierId" to supplierId,
                    "supplierNameSnapshot" to supplierName.trim(),
                    "status" to PurchaseOrder.STATUS_DRAFT,
                    "orderDate" to now,
                    "expectedDeliveryDate" to expectedDeliveryDate,
                    "totalCost" to totalPoCost,
                    "notes" to notes.trim(),
                    "createdAt" to now,
                    "updatedAt" to now,
                    "originatingUserUid" to userUid,
                    "version" to 1L
                )
                outboxRecords.add(
                    com.example.data.sync.SyncOutboxRecord(
                        branchId = branchId,
                        entityType = "PURCHASE_ORDER",
                        entityId = poGlobalId,
                        operationType = "UPSERT",
                        payloadJson = org.json.JSONObject(poPayload).toString(),
                        clientTransactionId = clientTxId,
                        originatingUserUid = userUid
                    )
                )

                val poId = repository.executePurchaseOrderCreationTransaction(po, poLines, outboxRecords)
                logAuditTrail("PO_CREATE", "Drafted Purchase Order #$poNumber with ${poLines.size} items totaling ₦$totalPoCost for $supplierName.")
                onResult(true, "Purchase Order #$poNumber created successfully.", poId)
            } catch (e: Exception) {
                e.printStackTrace()
                onResult(false, "Failed to create Purchase Order: ${e.localizedMessage}", null)
            }
        }
    }

    fun submitPurchaseOrder(poId: Long, onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            try {
                val branchId = getActiveBranchId()
                val userUid = getCurrentUserUid()
                if (branchId.isBlank() || userUid.isBlank()) {
                    onResult(false, "Tenant lineage missing.")
                    return@launch
                }

                val po = repository.getPurchaseOrderById(poId)
                    ?: throw IllegalArgumentException("Purchase Order $poId not found")
                if (po.branchId != branchId) {
                    throw IllegalArgumentException("Branch mismatch on Purchase Order $poId")
                }

                val now = System.currentTimeMillis()
                val poPayload = mapOf(
                    "poGlobalId" to po.poGlobalId,
                    "status" to PurchaseOrder.STATUS_SUBMITTED,
                    "updatedAt" to now,
                    "version" to po.version + 1L
                )
                val outbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "PURCHASE_ORDER",
                    entityId = po.poGlobalId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(poPayload).toString(),
                    clientTransactionId = po.clientTransactionId,
                    originatingUserUid = userUid
                )

                repository.executePurchaseOrderStatusTransitionTransaction(
                    poId = poId,
                    newStatus = PurchaseOrder.STATUS_SUBMITTED,
                    branchId = branchId,
                    userUid = userUid,
                    outboxRecord = outbox,
                    expectedVersion = po.version
                )

                logAuditTrail("PO_SUBMIT", "Submitted Purchase Order #${po.poNumber} for vendor '${po.supplierNameSnapshot}'.")
                onResult(true, "Purchase Order #${po.poNumber} submitted for approval.")
            } catch (e: Exception) {
                e.printStackTrace()
                onResult(false, "Submission failed: ${e.localizedMessage}")
            }
        }
    }

    fun approvePurchaseOrder(poId: Long, onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            try {
                val branchId = getActiveBranchId()
                val userUid = getCurrentUserUid()
                if (branchId.isBlank() || userUid.isBlank()) {
                    onResult(false, "Tenant lineage missing.")
                    return@launch
                }

                if (!canCurrentUserApprovePo()) {
                    val role = _currentPharmacistRole.value?.trim() ?: "Unknown"
                    onResult(false, "Unauthorized: Role '$role' is not authorized to approve purchase orders.")
                    return@launch
                }

                val po = repository.getPurchaseOrderById(poId)
                    ?: throw IllegalArgumentException("Purchase Order $poId not found")
                if (po.branchId != branchId) {
                    throw IllegalArgumentException("Branch mismatch on Purchase Order $poId")
                }

                val now = System.currentTimeMillis()
                val poPayload = mapOf(
                    "poGlobalId" to po.poGlobalId,
                    "status" to PurchaseOrder.STATUS_APPROVED,
                    "approvedAt" to now,
                    "approvedByUserUid" to userUid,
                    "updatedAt" to now,
                    "version" to po.version + 1L
                )
                val outbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "PURCHASE_ORDER",
                    entityId = po.poGlobalId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(poPayload).toString(),
                    clientTransactionId = po.clientTransactionId,
                    originatingUserUid = userUid
                )

                repository.executePurchaseOrderStatusTransitionTransaction(
                    poId = poId,
                    newStatus = PurchaseOrder.STATUS_APPROVED,
                    branchId = branchId,
                    userUid = userUid,
                    outboxRecord = outbox,
                    expectedVersion = po.version
                )

                logAuditTrail("PO_APPROVE", "Approved Purchase Order #${po.poNumber} for vendor '${po.supplierNameSnapshot}'.")
                onResult(true, "Purchase Order #${po.poNumber} approved.")
            } catch (e: Exception) {
                e.printStackTrace()
                onResult(false, "Approval failed: ${e.localizedMessage}")
            }
        }
    }

    fun orderPurchaseOrder(poId: Long, onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            try {
                val branchId = getActiveBranchId()
                val userUid = getCurrentUserUid()
                if (branchId.isBlank() || userUid.isBlank()) {
                    onResult(false, "Tenant lineage missing.")
                    return@launch
                }

                if (!canCurrentUserDispatchPo()) {
                    val role = _currentPharmacistRole.value?.trim() ?: "Unknown"
                    onResult(false, "Unauthorized: Role '$role' is not authorized to dispatch purchase orders.")
                    return@launch
                }

                val po = repository.getPurchaseOrderById(poId)
                    ?: throw IllegalArgumentException("Purchase Order $poId not found")
                if (po.branchId != branchId) {
                    throw IllegalArgumentException("Branch mismatch on Purchase Order $poId")
                }

                val now = System.currentTimeMillis()
                val poPayload = mapOf(
                    "poGlobalId" to po.poGlobalId,
                    "status" to PurchaseOrder.STATUS_ORDERED,
                    "updatedAt" to now,
                    "version" to po.version + 1L
                )
                val outbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "PURCHASE_ORDER",
                    entityId = po.poGlobalId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(poPayload).toString(),
                    clientTransactionId = po.clientTransactionId,
                    originatingUserUid = userUid
                )

                repository.executePurchaseOrderStatusTransitionTransaction(
                    poId = poId,
                    newStatus = PurchaseOrder.STATUS_ORDERED,
                    branchId = branchId,
                    userUid = userUid,
                    outboxRecord = outbox,
                    expectedVersion = po.version
                )

                logAuditTrail("PO_DISPATCH", "Dispatched Purchase Order #${po.poNumber} to vendor '${po.supplierNameSnapshot}'.")
                onResult(true, "Purchase Order #${po.poNumber} dispatched to vendor.")
            } catch (e: Exception) {
                e.printStackTrace()
                onResult(false, "Dispatch failed: ${e.localizedMessage}")
            }
        }
    }

    fun closePurchaseOrder(poId: Long, onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            try {
                val branchId = getActiveBranchId()
                val userUid = getCurrentUserUid()
                if (branchId.isBlank() || userUid.isBlank()) {
                    onResult(false, "Tenant lineage missing.")
                    return@launch
                }

                if (!canCurrentUserClosePo()) {
                    val role = _currentPharmacistRole.value?.trim() ?: "Unknown"
                    onResult(false, "Unauthorized: Role '$role' is not authorized to close purchase orders.")
                    return@launch
                }

                val po = repository.getPurchaseOrderById(poId)
                    ?: throw IllegalArgumentException("Purchase Order $poId not found")
                if (po.branchId != branchId) {
                    throw IllegalArgumentException("Branch mismatch on Purchase Order $poId")
                }

                val now = System.currentTimeMillis()
                val poPayload = mapOf(
                    "poGlobalId" to po.poGlobalId,
                    "status" to PurchaseOrder.STATUS_CLOSED,
                    "updatedAt" to now,
                    "version" to po.version + 1L
                )
                val outbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "PURCHASE_ORDER",
                    entityId = po.poGlobalId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(poPayload).toString(),
                    clientTransactionId = po.clientTransactionId,
                    originatingUserUid = userUid
                )

                repository.executePurchaseOrderStatusTransitionTransaction(
                    poId = poId,
                    newStatus = PurchaseOrder.STATUS_CLOSED,
                    branchId = branchId,
                    userUid = userUid,
                    outboxRecord = outbox,
                    expectedVersion = po.version
                )

                logAuditTrail("PO_CLOSE", "Closed Purchase Order #${po.poNumber}.")
                onResult(true, "Purchase Order #${po.poNumber} closed.")
            } catch (e: Exception) {
                e.printStackTrace()
                onResult(false, "Failed to close purchase order: ${e.localizedMessage}")
            }
        }
    }

    fun cancelPurchaseOrder(poId: Long, reason: String = "", onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            try {
                val branchId = getActiveBranchId()
                val userUid = getCurrentUserUid()
                if (branchId.isBlank() || userUid.isBlank()) {
                    onResult(false, "Tenant lineage missing.")
                    return@launch
                }
                if (!canCurrentUserCancelPo()) {
                    val role = _currentPharmacistRole.value?.trim() ?: "Unknown"
                    onResult(false, "Unauthorized: Role '$role' is not authorized to cancel purchase orders.")
                    return@launch
                }
                if (reason.trim().isBlank()) {
                    onResult(false, "A reason is required to cancel a purchase order.")
                    return@launch
                }

                val po = repository.getPurchaseOrderById(poId)
                    ?: throw IllegalArgumentException("Purchase Order $poId not found")
                if (po.branchId != branchId) {
                    throw IllegalArgumentException("Branch mismatch on Purchase Order $poId")
                }

                val now = System.currentTimeMillis()
                val updatedNotes = if (po.notes.isNotBlank()) "${po.notes} [Cancelled: ${reason.trim()}]" else "[Cancelled: ${reason.trim()}]"
                val poPayload = mapOf(
                    "poGlobalId" to po.poGlobalId,
                    "status" to PurchaseOrder.STATUS_CANCELLED,
                    "notes" to updatedNotes,
                    "updatedAt" to now,
                    "version" to po.version + 1L
                )
                val outbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "PURCHASE_ORDER",
                    entityId = po.poGlobalId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(poPayload).toString(),
                    clientTransactionId = po.clientTransactionId,
                    originatingUserUid = userUid
                )

                repository.executePurchaseOrderStatusTransitionTransaction(
                    poId = poId,
                    newStatus = PurchaseOrder.STATUS_CANCELLED,
                    branchId = branchId,
                    userUid = userUid,
                    outboxRecord = outbox,
                    expectedVersion = po.version,
                    notes = updatedNotes
                )

                logAuditTrail("PO_CANCEL", "Cancelled Purchase Order #${po.poNumber}. Reason: ${reason.trim()}")
                onResult(true, "Purchase Order #${po.poNumber} cancelled.")
            } catch (e: Exception) {
                e.printStackTrace()
                onResult(false, "Cancellation failed: ${e.localizedMessage}")
            }
        }
    }

    fun receiveGoodsReceipt(
        poId: Long,
        poLineId: Long,
        quantityReceived: Int,
        batchNumber: String,
        expiryDate: Long,
        unitCost: Double,
        supplierInvoiceNumber: String = "",
        onResult: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val branchId = getActiveBranchId()
                val userUid = getCurrentUserUid()
                if (branchId.isBlank() || userUid.isBlank()) {
                    onResult(false, "Tenant lineage missing: cannot receive goods.")
                    return@launch
                }
                if (quantityReceived <= 0) {
                    onResult(false, "Received quantity must be greater than zero.")
                    return@launch
                }
                if (batchNumber.trim().isBlank()) {
                    onResult(false, "A valid batch number is required for receiving goods.")
                    return@launch
                }
                if (expiryDate <= System.currentTimeMillis()) {
                    onResult(false, "Expiry date must be in the future.")
                    return@launch
                }
                if (unitCost <= 0.0) {
                    onResult(false, "Unit cost must be greater than zero.")
                    return@launch
                }

                val po = repository.getPurchaseOrderById(poId)
                    ?: throw IllegalArgumentException("Purchase Order $poId not found")
                val line = repository.getPurchaseOrderLineById(poLineId)
                    ?: throw IllegalArgumentException("Purchase Order Line $poLineId not found")

                if (po.status != PurchaseOrder.STATUS_ORDERED && po.status != PurchaseOrder.STATUS_PARTIALLY_RECEIVED) {
                    onResult(false, "Cannot receive goods for purchase order in status ${po.status}. Order must be dispatched/ordered first.")
                    return@launch
                }

                val outstanding = line.quantityOrdered - line.quantityReceived
                if (outstanding <= 0 || line.status == PurchaseOrderLine.STATUS_RECEIVED) {
                    onResult(false, "Cannot receive against line: item is already fully received.")
                    return@launch
                }
                if (quantityReceived > outstanding) {
                    onResult(false, "Received quantity ($quantityReceived) cannot exceed outstanding quantity ($outstanding).")
                    return@launch
                }

                val clientTxId = "TX-RCV-${System.currentTimeMillis()}-${java.util.UUID.randomUUID().toString().take(6)}"
                val receiptGlobalId = java.util.UUID.randomUUID().toString()

                val receiptId = repository.executeGoodsReceiptTransaction(
                    poId = poId,
                    poLineId = poLineId,
                    branchId = branchId,
                    quantityReceived = quantityReceived,
                    batchNumber = batchNumber.trim(),
                    expiryDate = expiryDate,
                    unitCost = unitCost,
                    supplierInvoiceNumber = supplierInvoiceNumber.trim(),
                    clientTransactionId = clientTxId,
                    receiptGlobalId = receiptGlobalId,
                    userUid = userUid,
                    expectedPoVersion = po.version,
                    expectedLineVersion = line.version
                )

                logAuditTrail("GOODS_RECEIPT", "Received $quantityReceived units of ${line.productNameSnapshot} (Batch: ${batchNumber.trim()}) against PO #${po.poNumber}.")
                onResult(true, "Successfully received $quantityReceived units into inventory.")
            } catch (e: Exception) {
                e.printStackTrace()
                onResult(false, "Goods receipt failed: ${e.localizedMessage}")
            }
        }
    }

    fun getPurchaseReceiptsForPo(poId: Long): Flow<List<PurchaseReceiptRecord>> {
        return repository.getPurchaseReceiptsByPoIdFlow(poId)
    }

    fun returnGoodsToSupplier(
        batchId: Long,
        returnQuantity: Int,
        supplierName: String,
        reason: String,
        onResult: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val branchId = getActiveBranchId()
                val userUid = getCurrentUserUid()
                if (branchId.isBlank() || userUid.isBlank()) {
                    onResult(false, "Tenant lineage missing: cannot process supplier return.")
                    return@launch
                }
                if (returnQuantity <= 0) {
                    onResult(false, "Return quantity must be greater than zero.")
                    return@launch
                }

                val clientTxId = "TX-RET-${System.currentTimeMillis()}-${java.util.UUID.randomUUID().toString().take(6)}"
                val now = System.currentTimeMillis()
                val returnPayload = mapOf(
                    "clientTransactionId" to clientTxId,
                    "batchId" to batchId,
                    "branchId" to branchId,
                    "returnQuantity" to returnQuantity,
                    "supplierName" to supplierName.trim(),
                    "reason" to reason.trim(),
                    "timestamp" to now,
                    "originatingUserUid" to userUid
                )
                val outbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "SUPPLIER_RETURN",
                    entityId = clientTxId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(returnPayload).toString(),
                    clientTransactionId = clientTxId,
                    originatingUserUid = userUid
                )

                repository.executeSupplierReturnTransaction(
                    batchId = batchId,
                    branchId = branchId,
                    returnQuantity = returnQuantity,
                    supplierName = supplierName.trim(),
                    reason = reason.trim(),
                    clientTransactionId = clientTxId,
                    userUid = userUid,
                    outboxRecord = outbox
                )

                logAuditTrail("SUPPLIER_RETURN", "Returned $returnQuantity units to vendor '$supplierName'. Reason: $reason")
                onResult(true, "Supplier return processed successfully.")
            } catch (e: Exception) {
                e.printStackTrace()
                onResult(false, "Supplier return failed: ${e.localizedMessage}")
            }
        }
    }

    fun setApiKey(key: String) {
        val prefs = getApplication<Application>().getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
        prefs.edit().putString("custom_api_key", key.trim()).apply()
    }

    class Factory(private val application: Application) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(PharmacyViewModel::class.java)) {
                @Suppress("UNCHECKED_CAST")
                return PharmacyViewModel(application) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class")
        }
    }
}

data class PostDispatchConfirmData(
    val customer: com.example.data.Customer,
    val medication: com.example.data.CustomerMedication
)
