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
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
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

/**
 * Low stock is a replenishment signal, but a physical verification task is only
 * meaningful when the item has actual active batch stock to count. Catalogue-only
 * rows (including zero-stock items awaiting their first receipt) must not create
 * shelf-count work. A zero aggregate with active batch stock remains eligible so
 * the mismatch between the aggregate and physical batch records can be reviewed.
 */
internal fun shouldCreatePhysicalLowStockVerification(
    stockQuantity: Int,
    hasActiveBatchStock: Boolean
): Boolean = hasActiveBatchStock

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

data class PostDispatchConfirmData(
    val customer: Customer,
    val medication: CustomerMedication
)

class PharmacyViewModel(application: Application) : AndroidViewModel(application) {

    class Factory(private val application: Application) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(PharmacyViewModel::class.java)) {
                return PharmacyViewModel(application) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class")
        }
    }

    val repository: PharmacyRepository = PharmacyRepository(PharmacyDatabase.getDatabase(application).pharmacyDao())
    val authRepository: com.example.data.auth.AuthRepository = com.example.data.auth.AuthRepository()
    val deviceRepository: com.example.data.device.DeviceRepository = com.example.data.device.DeviceRepository(application)
    private val prefs = application.getSharedPreferences("app_settings", Context.MODE_PRIVATE)

    // Remove any legacy personal Gemini credential previously stored on this device.
    init {
        prefs.edit().remove("custom_api_key").apply()
        ensurePeriodicCloudSync()
        startAutomaticOutboxSync()
        restoreActiveDispenseSessionFromLocal()
    }

    /**
     * Keep the durable outbox draining even when the user does not manually
     * trigger a sync. WorkManager enforces the platform minimum interval and
     * network constraint; the unique name prevents duplicate periodic workers.
     */
    private fun ensurePeriodicCloudSync() {
        try {
            com.example.work.CloudSyncScheduler.schedulePeriodic(getApplication<Application>())
        } catch (_: Exception) {
            android.util.Log.w("PharmacyViewModel", "Unable to schedule periodic cloud sync")
        }
    }

    /**
     * Every successful local mutation is persisted through the Room sync outbox.
     * Observe the outbox itself so no individual screen has to remember to call
     * "Sync Now". A unique WorkManager request coalesces bursts of writes.
     */
    private fun startAutomaticOutboxSync() {
        viewModelScope.launch(Dispatchers.IO) {
            repository.observePendingOutboxCount()
                .distinctUntilChanged()
                .catch { e ->
                    // Database teardown can race a final Room invalidation query in
                    // tests. Keep observer failures from escaping as uncaught coroutine
                    // exceptions; normal production database lifetime remains unchanged.
                    android.util.Log.w(
                        "PharmacyViewModel",
                        "Automatic outbox observer stopped after database flow failure: ${e.localizedMessage}"
                    )
                }
                .collect { pendingCount ->
                    if (pendingCount > 0) {
                        try {
                            com.example.work.CloudSyncScheduler.enqueueOutboxOnly(
                                getApplication<Application>()
                            )
                        } catch (e: Exception) {
                            android.util.Log.w(
                                "PharmacyViewModel",
                                "Unable to enqueue automatic cloud sync: ${e.localizedMessage}"
                            )
                        }
                    }
                }
        }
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
    private val _activeCommunicationContext = kotlinx.coroutines.flow.MutableStateFlow<CommunicationContext?>(null)
    val activeCommunicationContext: StateFlow<CommunicationContext?> = _activeCommunicationContext.asStateFlow()

    data class CommunicationContext(
        val opportunityId: String,
        val opportunityTitle: String,
        val opportunityType: String,
        val triggerReason: String,
        val recommendedAction: String
    )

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
    private val _activeDispenseSessionId = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val activeDispenseSessionId: StateFlow<String?> = _activeDispenseSessionId.asStateFlow()

    sealed interface DispenseSessionActionState {
        data object Idle : DispenseSessionActionState
        data object Loading : DispenseSessionActionState
        data class Error(val message: String) : DispenseSessionActionState
        data class Success(val sessionId: String, val action: String) : DispenseSessionActionState
    }

    private val _dispenseSessionActionState =
        kotlinx.coroutines.flow.MutableStateFlow<DispenseSessionActionState>(DispenseSessionActionState.Idle)
    val dispenseSessionActionState: StateFlow<DispenseSessionActionState> =
        _dispenseSessionActionState.asStateFlow()

    val activeDispenseSession: StateFlow<DispenseSession?> =
        _activeDispenseSessionId
            .flatMapLatest { sessionId ->
                if (sessionId.isNullOrBlank()) kotlinx.coroutines.flow.flowOf<DispenseSession?>(null)
                else kotlinx.coroutines.flow.flow {
                    emit(repository.pharmacyDao.getDispenseSession(sessionId))
                }
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val activeDispenseItems: StateFlow<List<DispenseItem>> =
        _activeDispenseSessionId
            .flatMapLatest { sessionId ->
                if (sessionId.isNullOrBlank()) kotlinx.coroutines.flow.flowOf(emptyList())
                else repository.pharmacyDao.observeDispenseItems(sessionId)
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _deliveryFeeString = kotlinx.coroutines.flow.MutableStateFlow("")
    val deliveryFeeString: StateFlow<String> = _deliveryFeeString.asStateFlow()
    
    fun setDeliveryFee(fee: String) {
        _deliveryFeeString.value = fee
    }

    private suspend fun reloadDispenseCartFromSession(sessionId: String, branchId: String): Boolean {
        val session = repository.pharmacyDao.getDispenseSessionForBranch(branchId, sessionId)
            ?: run {
                _cart.value = emptyList()
                return false
            }

        val restored = repository.pharmacyDao.observeDispenseItems(session.globalId).first()
            .filter { it.status != "REMOVED" }
            .mapNotNull { dispenseItem ->
                val inventory = repository.pharmacyDao.getInventoryItemByGlobalIdAndBranch(
                    dispenseItem.inventoryItemGlobalId, branchId
                ) ?: repository.pharmacyDao.getInventoryItemByIdAndBranch(
                    dispenseItem.inventoryItemId, branchId
                )
                inventory?.let {
                    CartItem(
                        inventoryItem = it,
                        quantity = dispenseItem.quantity,
                        needsRefill = dispenseItem.needsRefill
                    )
                }
            }
        _cart.value = restored
        return true
    }

    private fun restoreActiveDispenseSessionFromLocal() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // This method is also invoked from init before later properties such as
                // _currentPharmacistBranchId have completed initialization. Use persisted branch
                // state here and restore the persisted active session first so claimed sessions
                // survive an app restart as well as creator-owned sessions.
                val branchId = prefs.getString("cached_branch_id", null) ?: return@launch
                val uid = getCurrentUserUid()
                if (branchId.isBlank() || uid.isBlank()) return@launch

                val persistedSessionId = prefs.getString("active_dispense_session_id", null)
                val persistedSession = persistedSessionId
                    ?.takeIf { it.isNotBlank() }
                    ?.let { repository.pharmacyDao.getDispenseSessionForBranch(branchId, it) }
                    ?.takeIf { session ->
                        session.status == "ACTIVE" &&
                            (session.createdByUid == uid || session.claimedByUid == uid)
                    }

                val session = persistedSession
                    ?: repository.pharmacyDao.getActiveDispenseSessionForUser(branchId, uid)
                    ?: run {
                        prefs.edit().remove("active_dispense_session_id").apply()
                        return@launch
                    }

                _activeDispenseSessionId.value = session.globalId
                prefs.edit().putString("active_dispense_session_id", session.globalId).apply()
                reloadDispenseCartFromSession(session.globalId, branchId)
            } catch (e: Exception) {
                android.util.Log.w(
                    "PharmacyViewModel",
                    "Unable to restore local dispensing session: ${e.localizedMessage}"
                )
            }
        }
    }

    private suspend fun ensureActiveDispenseSession(): DispenseSession {
        val branchId = getActiveBranchId()
        val uid = getCurrentUserUid()
        require(branchId.isNotBlank()) { "Active branch is required to start dispensing" }
        require(uid.isNotBlank()) { "Authenticated user is required to start dispensing" }

        val activeId = _activeDispenseSessionId.value
        if (!activeId.isNullOrBlank()) {
            val existing = repository.pharmacyDao.getDispenseSessionForBranch(branchId, activeId)
            if (existing != null && existing.status == "ACTIVE") {
                when {
                    existing.createdByUid == uid -> return existing
                    existing.claimedByUid == uid -> return existing
                    !existing.claimedByUid.isNullOrBlank() ->
                        throw IllegalStateException("Dispensing session is claimed by another pharmacist")
                }
            }
        }

        val existing = repository.pharmacyDao.getActiveDispenseSessionForUser(branchId, uid)
        if (existing != null) {
            _activeDispenseSessionId.value = existing.globalId
            prefs.edit().putString("active_dispense_session_id", existing.globalId).apply()
            return existing
        }

        val now = System.currentTimeMillis()
        val session = DispenseSession(
            branchId = branchId,
            createdByUid = uid,
            createdByName = _currentPharmacistName.value.orEmpty(),
            createdAt = now,
            updatedAt = now,
            lastActivityAt = now,
            staleAt = now + 48L * 60L * 60L * 1000L
        )
        val outbox = com.example.data.sync.SyncOutboxRecord(
            branchId = branchId,
            entityType = "DISPENSE_SESSION",
            entityId = session.globalId,
            operationType = "UPSERT",
            payloadJson = DispenseWorkspaceMapper.json(DispenseWorkspaceMapper.sessionMap(session)),
            clientTransactionId = java.util.UUID.randomUUID().toString(),
            originatingUserUid = uid
        )
        val created = repository.pharmacyDao.createDispenseSessionWithOutbox(session, outbox)
        if (!created) {
            val recovered = repository.pharmacyDao.getActiveDispenseSessionForUser(branchId, uid)
            if (recovered == null) {
                throw IllegalStateException("Unable to create or recover dispensing session")
            }
            _activeDispenseSessionId.value = recovered.globalId
            prefs.edit().putString("active_dispense_session_id", recovered.globalId).apply()
            return recovered
        }
        _activeDispenseSessionId.value = session.globalId
        prefs.edit().putString("active_dispense_session_id", session.globalId).apply()
        return session
    }

    fun openDispenseSession(sessionId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val branchId = getActiveBranchId()
                val uid = getCurrentUserUid()
                require(branchId.isNotBlank()) { "Active branch is required" }
                require(uid.isNotBlank()) { "Authenticated user is required" }

                val session = repository.pharmacyDao.getDispenseSessionForBranch(branchId, sessionId)
                    ?: throw IllegalStateException("Dispensing session is no longer available")
                require(session.status == "ACTIVE") { "Dispensing session is no longer active" }
                check(session.createdByUid == uid || session.claimedByUid == uid) {
                    "Dispensing session is claimed by another pharmacist"
                }

                _activeDispenseSessionId.value = session.globalId
                prefs.edit().putString("active_dispense_session_id", session.globalId).apply()
                reloadDispenseCartFromSession(session.globalId, branchId)
                _dispenseSessionActionState.value =
                    DispenseSessionActionState.Success(session.globalId, "OPEN")
            } catch (e: Exception) {
                _dispenseSessionActionState.value =
                    DispenseSessionActionState.Error(
                        e.message?.takeIf { it.isNotBlank() }
                            ?: "Unable to open dispensing session"
                    )
                android.util.Log.w(
                    "PharmacyViewModel",
                    "Unable to open dispensing session: ${e.localizedMessage}"
                )
            }
        }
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

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val session = ensureActiveDispenseSession()
                val now = System.currentTimeMillis()
                val inventoryGlobalId = item.globalId.ifBlank {
                    "LEGACY_INVENTORY_" + session.branchId + "_" + item.id
                }
                val newItem = DispenseItem(
                    sessionId = session.globalId,
                    branchId = session.branchId,
                    inventoryItemGlobalId = inventoryGlobalId,
                    inventoryItemId = item.id,
                    productNameSnapshot = item.name,
                    dosageSnapshot = item.dosage,
                    unitFormSnapshot = item.unitForm,
                    quantity = quantity,
                    needsRefill = true,
                    addedByUid = getCurrentUserUid(),
                    addedByName = _currentPharmacistName.value.orEmpty(),
                    createdAt = now,
                    updatedAt = now
                )
                val refreshedSession = session.copy(
                    updatedAt = now,
                    lastActivityAt = now,
                    version = session.version + 1
                )
                val sessionOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = session.branchId,
                    entityType = "DISPENSE_SESSION",
                    entityId = session.globalId,
                    operationType = "UPSERT",
                    payloadJson = DispenseWorkspaceMapper.json(DispenseWorkspaceMapper.sessionMap(refreshedSession)),
                    clientTransactionId = java.util.UUID.randomUUID().toString(),
                    originatingUserUid = session.originatingUserUid
                )
                val itemOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = session.branchId,
                    entityType = "DISPENSE_ITEM",
                    entityId = newItem.globalId,
                    operationType = "UPSERT",
                    payloadJson = DispenseWorkspaceMapper.json(DispenseWorkspaceMapper.itemMap(newItem)),
                    clientTransactionId = java.util.UUID.randomUUID().toString(),
                    originatingUserUid = newItem.originatingUserUid
                )
                repository.pharmacyDao.addOrIncrementDispenseItemWithOutboxes(
                    refreshedSession,
                    newItem,
                    sessionOutbox,
                    itemOutbox
                )
            } catch (e: Exception) {
                reloadActiveDispenseCartAfterMutationFailure(e, "addition")
            }
        }
    }

    private suspend fun persistDispenseItemMutation(
        inventoryItemId: Int,
        quantity: Int? = null,
        needsRefill: Boolean? = null,
        remove: Boolean = false,
        eventType: String
    ) {
        val session = ensureActiveDispenseSession()
        val inventoryGlobalId = repository.pharmacyDao.getInventoryItemByIdAndBranch(
            inventoryItemId, session.branchId
        )?.globalId?.takeIf { it.isNotBlank() }
            ?: "LEGACY_INVENTORY_${session.branchId}_${inventoryItemId}"
        val existing = repository.pharmacyDao.getActiveDispenseItem(
            session.globalId, inventoryGlobalId
        ) ?: return

        val now = System.currentTimeMillis()
        val updatedItem = existing.copy(
            quantity = quantity ?: existing.quantity,
            needsRefill = needsRefill ?: existing.needsRefill,
            status = if (remove) "REMOVED" else existing.status,
            updatedAt = now,
            version = existing.version + 1L
        )
        require(updatedItem.quantity > 0 || remove) { "Dispense quantity must remain positive" }

        val updatedSession = session.copy(
            updatedAt = now,
            lastActivityAt = now,
            version = session.version + 1L
        )
        val actorUid = getCurrentUserUid()
        val actorName = _currentPharmacistName.value.orEmpty()
        val mutationTx = java.util.UUID.randomUUID().toString()

        val sessionOutbox = com.example.data.sync.SyncOutboxRecord(
            branchId = session.branchId,
            entityType = "DISPENSE_SESSION",
            entityId = session.globalId,
            operationType = "UPSERT",
            payloadJson = DispenseWorkspaceMapper.json(DispenseWorkspaceMapper.sessionMap(updatedSession)),
            clientTransactionId = mutationTx,
            originatingUserUid = actorUid
        )
        val itemOutbox = com.example.data.sync.SyncOutboxRecord(
            branchId = session.branchId,
            entityType = "DISPENSE_ITEM",
            entityId = updatedItem.globalId,
            operationType = "UPSERT",
            payloadJson = DispenseWorkspaceMapper.json(DispenseWorkspaceMapper.itemMap(updatedItem)),
            clientTransactionId = java.util.UUID.randomUUID().toString(),
            originatingUserUid = actorUid
        )
        val activity = DispenseActivity(
            sessionId = session.globalId,
            branchId = session.branchId,
            actorUid = actorUid,
            actorName = actorName,
            eventType = eventType,
            inventoryItemGlobalId = existing.inventoryItemGlobalId,
            quantity = updatedItem.quantity,
            createdAt = now,
            originatingUserUid = actorUid
        )
        val activityOutbox = com.example.data.sync.SyncOutboxRecord(
            branchId = session.branchId,
            entityType = "DISPENSE_ACTIVITY",
            entityId = activity.globalId,
            operationType = "UPSERT",
            payloadJson = DispenseWorkspaceMapper.json(DispenseWorkspaceMapper.activityMap(activity)),
            clientTransactionId = activity.clientTransactionId,
            originatingUserUid = actorUid
        )

        repository.pharmacyDao.updateDispenseItemAndSessionWithActivityOutboxes(
            updatedSession,
            updatedItem,
            activity,
            sessionOutbox,
            itemOutbox,
            activityOutbox
        )
    }

    private suspend fun reloadActiveDispenseCartAfterMutationFailure(
        error: Exception,
        mutation: String
    ) {
        val branchId = getActiveBranchId()
        val sessionId = _activeDispenseSessionId.value
        if (branchId.isBlank() || sessionId.isNullOrBlank()) {
            _cart.value = emptyList()
            return
        }

        runCatching {
            reloadDispenseCartFromSession(sessionId, branchId)
        }.onFailure { reloadError ->
            android.util.Log.w(
                "PharmacyViewModel",
                "Unable to reload dispensing cart after $mutation failure: ${reloadError.localizedMessage}"
            )
        }

        _dispenseSessionActionState.value = DispenseSessionActionState.Error(
            error.message?.takeIf { it.isNotBlank() }
                ?: "Dispensing $mutation was rejected; the cart was refreshed."
        )
        android.util.Log.w(
            "PharmacyViewModel",
            "Dispensing $mutation rejected; durable cart state restored: ${error.localizedMessage}"
        )
    }

    fun updateCartItemQuantity(itemId: Int, quantity: Int) {
        val current = _cart.value.find { it.inventoryItem.id == itemId } ?: return
        if (quantity <= 0) {
            removeFromCart(itemId)
            return
        }
        _cart.value = _cart.value.map {
            if (it.inventoryItem.id == itemId) it.copy(quantity = quantity) else it
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                persistDispenseItemMutation(
                    inventoryItemId = itemId,
                    quantity = quantity,
                    eventType = "ITEM_QUANTITY_UPDATED"
                )
            } catch (e: Exception) {
                reloadActiveDispenseCartAfterMutationFailure(e, "quantity")
            }
        }
    }

    fun updateCartItemNeedsRefill(itemId: Int, needsRefill: Boolean) {
        if (_cart.value.none { it.inventoryItem.id == itemId }) return
        _cart.value = _cart.value.map {
            if (it.inventoryItem.id == itemId) it.copy(needsRefill = needsRefill) else it
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                persistDispenseItemMutation(
                    inventoryItemId = itemId,
                    needsRefill = needsRefill,
                    eventType = "ITEM_REFILL_FLAG_UPDATED"
                )
            } catch (e: Exception) {
                reloadActiveDispenseCartAfterMutationFailure(e, "refill flag")
            }
        }
    }

    fun removeFromCart(itemId: Int) {
        if (_cart.value.none { it.inventoryItem.id == itemId }) return
        _cart.value = _cart.value.filter { it.inventoryItem.id != itemId }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                persistDispenseItemMutation(
                    inventoryItemId = itemId,
                    remove = true,
                    eventType = "ITEM_REMOVED"
                )
            } catch (e: Exception) {
                reloadActiveDispenseCartAfterMutationFailure(e, "removal")
            }
        }
    }

    fun clearCart() {
        val itemIds = _cart.value.map { it.inventoryItem.id }
        _cart.value = emptyList()
        _deliveryFeeString.value = ""
        viewModelScope.launch(Dispatchers.IO) {
            for (itemId in itemIds) {
                try {
                    persistDispenseItemMutation(
                        inventoryItemId = itemId,
                        remove = true,
                        eventType = "ITEM_REMOVED"
                    )
                } catch (e: Exception) {
                    reloadActiveDispenseCartAfterMutationFailure(e, "clear")
                    break
                }
            }
        }
    }

    fun clearCartAndRestoreStock() {
        clearCart()
    }

    // Streams of data from room database
    val activePostDispatchConfirm = kotlinx.coroutines.flow.MutableStateFlow<PostDispatchConfirmData?>(null)
    val activePostDispatchConfirmAlert = kotlinx.coroutines.flow.MutableStateFlow<com.example.data.CustomerAlert?>(null)

    val operationTasks: StateFlow<List<OperationTask>>
    val customerOrderInbox: StateFlow<List<Map<String, Any>>>
    private val _customerOrderInboxError = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val customerOrderInboxError: StateFlow<String?> = _customerOrderInboxError.asStateFlow()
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
    val actionableOutboxRecords: StateFlow<List<com.example.data.sync.SyncOutboxRecord>>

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
    val deviceId: String get() = deviceRepository.getDeviceId()
    private val _isCarefluxAiEnabled = kotlinx.coroutines.flow.MutableStateFlow(true)
    val isCarefluxAiEnabled: StateFlow<Boolean> = _isCarefluxAiEnabled.asStateFlow()

    private val _isClinicalEnabled = kotlinx.coroutines.flow.MutableStateFlow(true)
    val isClinicalEnabled: StateFlow<Boolean> = _isClinicalEnabled.asStateFlow()

    private val _isMessagingEnabled = kotlinx.coroutines.flow.MutableStateFlow(true)
    val isMessagingEnabled: StateFlow<Boolean> = _isMessagingEnabled.asStateFlow()

    private val _isMarketplaceEnabled = kotlinx.coroutines.flow.MutableStateFlow(false)
    val isMarketplaceEnabled: StateFlow<Boolean> = _isMarketplaceEnabled.asStateFlow()

    private val _isRescueMarketplaceEnabled = kotlinx.coroutines.flow.MutableStateFlow(false)
    val isRescueMarketplaceEnabled: StateFlow<Boolean> = _isRescueMarketplaceEnabled.asStateFlow()

    private val _activeBranchPharmacyId = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val activeBranchPharmacyId: StateFlow<String?> = _activeBranchPharmacyId.asStateFlow()

    private val _isProcurementEnabled = kotlinx.coroutines.flow.MutableStateFlow(true)
    val isProcurementEnabled: StateFlow<Boolean> = _isProcurementEnabled.asStateFlow()

    private val _isSuspended = kotlinx.coroutines.flow.MutableStateFlow(prefs.getBoolean("user_suspended", false))
    val isSuspended: StateFlow<Boolean> = _isSuspended.asStateFlow()

    private val _isInventoryLoading = kotlinx.coroutines.flow.MutableStateFlow(true)
    val isInventoryLoading: StateFlow<Boolean> = _isInventoryLoading.asStateFlow()

    // --- Branch Multi-User & Real-time Integration Engine ---
    private var userProfileJob: kotlinx.coroutines.Job? = null
    private var userBranchAccessJob: kotlinx.coroutines.Job? = null
    private var activeBranchMetadataJob: kotlinx.coroutines.Job? = null
    private val activeSyncJobs = mutableListOf<kotlinx.coroutines.Job>()
    private var activeSyncBranchId: String? = null

    private val _currentPharmacistBranchId = kotlinx.coroutines.flow.MutableStateFlow<String?>(prefs.getString("cached_branch_id", null))
    val currentPharmacistBranchId: StateFlow<String?> = _currentPharmacistBranchId.asStateFlow()

    val activeBranchDispenseSessions: StateFlow<List<DispenseSession>> =
        _currentPharmacistBranchId
            .flatMapLatest { branchId ->
                if (branchId.isNullOrBlank()) kotlinx.coroutines.flow.flowOf(emptyList())
                else repository.pharmacyDao.observeActiveDispenseSessions(branchId)
            }
            .map { sessions -> sessions.filter { it.status == "ACTIVE" } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val branchDispenseSessions: StateFlow<List<Map<String, Any>>> =
        _currentPharmacistBranchId
            .flatMapLatest { branchId ->
                if (branchId.isNullOrBlank()) kotlinx.coroutines.flow.flowOf(emptyList())
                else repository.observeBranchDispenseSessions(branchId)
            }
            .catch { e ->
                android.util.Log.w("PharmacyViewModel", "Dispense session realtime observer failed: " + e.localizedMessage)
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val branchDispenseItems: StateFlow<List<Map<String, Any>>> =
        _currentPharmacistBranchId
            .flatMapLatest { branchId ->
                if (branchId.isNullOrBlank()) kotlinx.coroutines.flow.flowOf(emptyList())
                else repository.observeBranchDispenseItems(branchId)
            }
            .catch { e ->
                android.util.Log.w("PharmacyViewModel", "Dispense item realtime observer failed: " + e.localizedMessage)
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val branchDispenseActivities: StateFlow<List<Map<String, Any>>> =
        _currentPharmacistBranchId
            .flatMapLatest { branchId ->
                if (branchId.isNullOrBlank()) kotlinx.coroutines.flow.flowOf(emptyList())
                else repository.observeBranchDispenseActivities(branchId)
            }
            .catch { e ->
                android.util.Log.w("PharmacyViewModel", "Dispense activity realtime observer failed: " + e.localizedMessage)
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val engagementRecords: StateFlow<List<EngagementRecord>> = _currentPharmacistBranchId
        .flatMapLatest { branchId ->
            if (branchId.isNullOrBlank()) kotlinx.coroutines.flow.flowOf(emptyList())
            else repository.pharmacyDao.getEngagementsForBranch(branchId)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())


    val branchGenerationToken = java.util.concurrent.atomic.AtomicInteger(0)

    fun getActiveBranchId(): String {
        return _currentPharmacistBranchId.value?.takeIf { it.isNotBlank() }
            ?: prefs.getString("cached_branch_id", null)?.takeIf { it.isNotBlank() }
            ?: ""
    }


    private val promotionApi by lazy {
        com.example.data.CarefluxPharmacyPromotionApi(authRepository = authRepository)
    }

    private data class PendingPromotionAttempt(
        val branchId: String,
        val uri: Uri,
        val fileName: String,
        val contentType: String,
        val submission: com.example.data.CarefluxPharmacyPromotionApi.PromotionSubmission,
        val ownerUid: String,
        val idempotencyKey: String = UUID.randomUUID().toString(),
        var imagePath: String? = null,
    ) {
        fun matches(
            branchId: String,
            uri: Uri,
            fileName: String,
            contentType: String,
            submission: com.example.data.CarefluxPharmacyPromotionApi.PromotionSubmission,
        ): Boolean = this.branchId == branchId && this.uri == uri &&
            this.fileName == fileName && this.contentType == contentType &&
            this.submission == submission
    }

    // Persist the exact request identity so process death cannot silently turn an
    // ambiguous submission into a new promotion. The image URI is already granted
    // persistable read access by the OpenDocument picker.
    private val promotionAttemptKey = "pending_pharmacy_promotion_attempt"
    private var pendingPromotionAttempt: PendingPromotionAttempt? = null
    private var promotionAttemptRestoreBlocked: Boolean = false

    private fun persistPendingPromotionAttempt(attempt: PendingPromotionAttempt) {
        val s = attempt.submission
        val json = org.json.JSONObject()
            .put("branchId", attempt.branchId)
            .put("uri", attempt.uri.toString())
            .put("fileName", attempt.fileName)
            .put("contentType", attempt.contentType)
            .put("ownerUid", attempt.ownerUid)
            .put("idempotencyKey", attempt.idempotencyKey)
            .put("imagePath", attempt.imagePath)
            .put("inventoryItemGlobalId", s.inventoryItemGlobalId)
            .put("type", s.type).put("headline", s.headline).put("title", s.title)
            .put("description", s.description).put("badgeLabel", s.badgeLabel)
            .put("ctaLabel", s.ctaLabel).put("theme", s.theme)
            .put("startsAt", s.startsAt).put("endsAt", s.endsAt)
            .put("priority", s.priority)
            .put("neighbourhoods", org.json.JSONArray(s.neighbourhoods))
        check(prefs.edit().putString(promotionAttemptKey, json.toString()).commit()) {
            "Could not safely save the pending promotion retry. Please try again."
        }
    }

    private fun restorePendingPromotionAttempt(branchId: String) {
        val raw = prefs.getString(promotionAttemptKey, null) ?: return
        try {
            val json = org.json.JSONObject(raw)
            val uid = getCurrentUserUid()
            if (json.optString("branchId") != branchId) return
            if (uid.isBlank()) return
            if (json.optString("ownerUid") != uid) {
                promotionAttemptRestoreBlocked = true
                _pharmacyPromotionError.value =
                    "A pending promotion belongs to another signed-in account. Sign in with the original account before retrying it."
                return
            }
            promotionAttemptRestoreBlocked = false
            val neighbourhoodsJson = json.optJSONArray("neighbourhoods") ?: org.json.JSONArray()
            val neighbourhoods = (0 until neighbourhoodsJson.length()).mapNotNull {
                neighbourhoodsJson.optString(it).takeIf(String::isNotBlank)
            }
            val submission = com.example.data.CarefluxPharmacyPromotionApi.PromotionSubmission(
                inventoryItemGlobalId = json.getString("inventoryItemGlobalId"),
                type = json.getString("type"), headline = json.getString("headline"),
                title = json.getString("title"), description = json.getString("description"),
                badgeLabel = json.getString("badgeLabel"), ctaLabel = json.getString("ctaLabel"),
                theme = json.getString("theme"), startsAt = json.getString("startsAt"),
                endsAt = json.getString("endsAt"), imagePath = "",
                priority = json.optInt("priority"), neighbourhoods = neighbourhoods
            )
            pendingPromotionAttempt = PendingPromotionAttempt(
                branchId = branchId, uri = Uri.parse(json.getString("uri")),
                fileName = json.getString("fileName"), contentType = json.getString("contentType"),
                submission = submission, ownerUid = uid,
                idempotencyKey = json.getString("idempotencyKey"),
                imagePath = json.optString("imagePath").takeIf(String::isNotBlank)
            )
        } catch (_: Exception) {
            // Corrupt state must never be converted into a fresh retry identity.
            pendingPromotionAttempt = null
            promotionAttemptRestoreBlocked = true
            _pharmacyPromotionError.value =
                "A saved promotion retry could not be restored. Check promotion history and contact support before submitting another."
        }
    }

    val hasPendingPharmacyPromotionAttempt: Boolean
        get() = pendingPromotionAttempt != null

    fun retryPendingPharmacyPromotion(onResult: (Boolean, String) -> Unit) {
        val attempt = pendingPromotionAttempt
        if (attempt == null) {
            onResult(false, "There is no saved promotion submission to retry.")
            return
        }
        submitPharmacyPromotion(
            attempt.uri, attempt.fileName, attempt.contentType, attempt.submission, onResult
        )
    }

    private val prescriptionReviewApi by lazy {
        com.example.data.CarefluxPharmacyPrescriptionApi(authRepository = authRepository)
    }
    private val _prescriptionReviewQueue = kotlinx.coroutines.flow.MutableStateFlow<List<com.example.data.CarefluxPharmacyPrescriptionApi.Review>>(emptyList())
    val prescriptionReviewQueue: StateFlow<List<com.example.data.CarefluxPharmacyPrescriptionApi.Review>> = _prescriptionReviewQueue.asStateFlow()
    private val _prescriptionReviewLoading = kotlinx.coroutines.flow.MutableStateFlow(false)
    val prescriptionReviewLoading: StateFlow<Boolean> = _prescriptionReviewLoading.asStateFlow()
    private val _prescriptionReviewError = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val prescriptionReviewError: StateFlow<String?> = _prescriptionReviewError.asStateFlow()
    private val _prescriptionDocumentUrl = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val prescriptionDocumentUrl: StateFlow<String?> = _prescriptionDocumentUrl.asStateFlow()
    private val _prescriptionDecisionResult = kotlinx.coroutines.flow.MutableStateFlow<com.example.data.CarefluxPharmacyPrescriptionApi.Decision?>(null)
    val prescriptionDecisionResult: StateFlow<com.example.data.CarefluxPharmacyPrescriptionApi.Decision?> = _prescriptionDecisionResult.asStateFlow()

    private val _pharmacyPromotionContext = kotlinx.coroutines.flow.MutableStateFlow<com.example.data.CarefluxPharmacyPromotionApi.PharmacyContext?>(null)
    val pharmacyPromotionContext: StateFlow<com.example.data.CarefluxPharmacyPromotionApi.PharmacyContext?> = _pharmacyPromotionContext.asStateFlow()

    private val _pharmacyPromotionHistory = kotlinx.coroutines.flow.MutableStateFlow<List<com.example.data.CarefluxPharmacyPromotionApi.PromotionRecord>>(emptyList())
    val pharmacyPromotionHistory: StateFlow<List<com.example.data.CarefluxPharmacyPromotionApi.PromotionRecord>> = _pharmacyPromotionHistory.asStateFlow()

    private val _pharmacyPromotionLoading = kotlinx.coroutines.flow.MutableStateFlow(false)
    val pharmacyPromotionLoading: StateFlow<Boolean> = _pharmacyPromotionLoading.asStateFlow()

    private val _pharmacyPromotionError = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val pharmacyPromotionError: StateFlow<String?> = _pharmacyPromotionError.asStateFlow()

    private val _adminPromotionQueue = kotlinx.coroutines.flow.MutableStateFlow<List<com.example.data.CarefluxPharmacyPromotionApi.ReviewPromotion>>(emptyList())
    val adminPromotionQueue: StateFlow<List<com.example.data.CarefluxPharmacyPromotionApi.ReviewPromotion>> = _adminPromotionQueue.asStateFlow()

    private val _adminPromotionLoading = kotlinx.coroutines.flow.MutableStateFlow(false)
    val adminPromotionLoading: StateFlow<Boolean> = _adminPromotionLoading.asStateFlow()

    private val _adminPromotionError = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val adminPromotionError: StateFlow<String?> = _adminPromotionError.asStateFlow()

    init {
        viewModelScope.launch {
            _currentPharmacistBranchId.collectLatest { branchId ->
                pendingPromotionAttempt = null
                _prescriptionReviewQueue.value = emptyList()
                _prescriptionReviewLoading.value = false
                _prescriptionReviewError.value = null
                _prescriptionDocumentUrl.value = null
                _prescriptionDecisionResult.value = null
                _pharmacyPromotionContext.value = null
                _pharmacyPromotionHistory.value = emptyList()
                _pharmacyPromotionError.value = null
                if (branchId.isNullOrBlank()) return@collectLatest
                restorePendingPromotionAttempt(branchId)
                loadPharmacyPromotionContext()
                loadPharmacyPromotionHistory()
            }
        }
    }

    fun loadPharmacyPromotionContext(onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        val branchId = getActiveBranchId()
        if (branchId.isBlank()) {
            _pharmacyPromotionContext.value = null
            onResult(false, "Select an authorised pharmacy branch first.")
            return
        }
        viewModelScope.launch {
            _pharmacyPromotionLoading.value = true
            _pharmacyPromotionError.value = null
            try {
                val context = withContext(Dispatchers.IO) { promotionApi.getContext(branchId) }
                if (context.branchId != branchId) throw IllegalStateException("The server returned a different active branch.")
                _pharmacyPromotionContext.value = context
                onResult(true, "")
            } catch (error: Exception) {
                _pharmacyPromotionContext.value = null
                val message = error.localizedMessage ?: "Could not load promotion permissions."
                _pharmacyPromotionError.value = message
                onResult(false, message)
            } finally {
                _pharmacyPromotionLoading.value = false
            }
        }
    }

    fun loadPrescriptionReviewQueue() {
        val branchId = getActiveBranchId()
        if (branchId.isBlank()) {
            _prescriptionReviewQueue.value = emptyList()
            _prescriptionReviewLoading.value = false
            _prescriptionReviewError.value = "Select an authorised branch to view prescription reviews."
            return
        }
        viewModelScope.launch {
            _prescriptionReviewLoading.value = true
            _prescriptionReviewError.value = null
            try {
                val reviews = withContext(Dispatchers.IO) { prescriptionReviewApi.list(branchId) }
                if (getActiveBranchId() == branchId) _prescriptionReviewQueue.value = reviews
            } catch (error: Exception) {
                if (getActiveBranchId() == branchId) {
                    _prescriptionReviewError.value = error.localizedMessage ?: "Could not load prescription reviews."
                }
            } finally {
                if (getActiveBranchId() == branchId) _prescriptionReviewLoading.value = false
            }
        }
    }

    fun openPrescriptionDocument(reviewId: String) {
        val branchId = getActiveBranchId()
        if (branchId.isBlank()) return
        viewModelScope.launch {
            try {
                val document = withContext(Dispatchers.IO) { prescriptionReviewApi.getDocument(branchId, reviewId) }
                if (getActiveBranchId() == branchId) _prescriptionDocumentUrl.value = document.url
            } catch (error: Exception) {
                _prescriptionReviewError.value = error.localizedMessage ?: "Could not open the prescription document."
            }
        }
    }

    fun clearPrescriptionDocumentUrl() {
        _prescriptionDocumentUrl.value = null
    }

    fun clearPrescriptionDecisionResult() {
        _prescriptionDecisionResult.value = null
    }

    fun decidePrescriptionReview(reviewId: String, decision: String, reason: String = "") {
        val branchId = getActiveBranchId()
        if (branchId.isBlank()) return
        viewModelScope.launch {
            _prescriptionReviewLoading.value = true
            _prescriptionReviewError.value = null
            try {
                val result = withContext(Dispatchers.IO) {
                    prescriptionReviewApi.decide(branchId, reviewId, decision, reason)
                }
                if (getActiveBranchId() == branchId) {
                    _prescriptionDecisionResult.value = result
                    loadPrescriptionReviewQueue()
                }
            } catch (error: Exception) {
                if (getActiveBranchId() == branchId) {
                    _prescriptionReviewError.value = error.localizedMessage ?: "Could not save the prescription review decision."
                }
            } finally {
                if (getActiveBranchId() == branchId) _prescriptionReviewLoading.value = false
            }
        }
    }

    fun loadPharmacyPromotionHistory() {
        val branchId = getActiveBranchId()
        if (branchId.isBlank()) return
        viewModelScope.launch {
            try {
                val items = withContext(Dispatchers.IO) { promotionApi.listOwnPromotions(branchId) }
                if (getActiveBranchId() == branchId) _pharmacyPromotionHistory.value = items
            } catch (error: Exception) {
                _pharmacyPromotionError.value = error.localizedMessage ?: "Could not load submitted promotions."
            }
        }
    }

    fun submitPharmacyPromotion(
        uri: Uri,
        fileName: String,
        contentType: String,
        submission: com.example.data.CarefluxPharmacyPromotionApi.PromotionSubmission,
        onResult: (Boolean, String) -> Unit
    ) {
        if (_pharmacyPromotionLoading.value) {
            onResult(false, "A promotion request is already in progress.")
            return
        }
        if (promotionAttemptRestoreBlocked) {
            onResult(false, "A saved promotion attempt needs reconciliation. Check promotion history before submitting another.")
            return
        }
        val branchId = getActiveBranchId()
        if (branchId.isBlank() || !isOnline.value) {
            onResult(false, if (branchId.isBlank()) "Select an authorised branch first." else "Promotion submissions require an internet connection.")
            return
        }
        if (_pharmacyPromotionContext.value?.canSubmit != true) {
            onResult(false, "Promotion submission is not authorised for this branch.")
            return
        }
        val existingAttempt = pendingPromotionAttempt
        // An unresolved retry must reach the server with its original idempotency
        // key even if the original request already consumed today's final slot.
        if (existingAttempt == null && (_pharmacyPromotionContext.value?.remaining ?: 0) <= 0) {
            onResult(false, "Your pharmacy has used all three promotion submissions for today.")
            return
        }
        if (existingAttempt != null && !existingAttempt.matches(branchId, uri, fileName, contentType, submission)) {
            onResult(false, "A previous promotion submission is still unresolved. Re-select the same image and restore the exact draft to retry it; check promotion history before starting a different submission.")
            return
        }
        val attempt = existingAttempt ?: PendingPromotionAttempt(
            branchId, uri, fileName, contentType, submission, ownerUid = getCurrentUserUid()
        ).also {
            if (it.ownerUid.isBlank()) {
                onResult(false, "Sign in again before submitting a promotion.")
                return
            }
            persistPendingPromotionAttempt(it)
            pendingPromotionAttempt = it
        }

        viewModelScope.launch {
            _pharmacyPromotionLoading.value = true
            _pharmacyPromotionError.value = null
            try {
                val path = attempt.imagePath ?: withContext(Dispatchers.IO) {
                    promotionApi.uploadBanner(branchId, uri, fileName, contentType)
                }.also {
                    attempt.imagePath = it
                    persistPendingPromotionAttempt(attempt)
                }
                val submitted = submission.copy(imagePath = path)
                val id = withContext(Dispatchers.IO) {
                    promotionApi.submit(branchId, submitted, attempt.idempotencyKey)
                }
                if (pendingPromotionAttempt === attempt) pendingPromotionAttempt = null
                val retryStateCleared = prefs.edit().remove(promotionAttemptKey).commit()
                if (!retryStateCleared) {
                    promotionAttemptRestoreBlocked = true
                    throw IllegalStateException(
                        "Promotion was submitted, but local retry state could not be cleared. Refresh promotion history before another submission."
                    )
                }
                loadPharmacyPromotionContext()
                loadPharmacyPromotionHistory()
                onResult(true, "Promotion submitted for review (reference $id).")
            } catch (error: Exception) {
                val message = error.localizedMessage ?: "Promotion submission failed."
                _pharmacyPromotionError.value = message
                onResult(false, message)
            } finally {
                _pharmacyPromotionLoading.value = false
            }
        }
    }

    fun loadAdminPromotionQueue(status: String = "pending_review") {
        if (!_isSystemAdmin.value) {
            _adminPromotionError.value = "System administrator access is required."
            return
        }
        viewModelScope.launch {
            _adminPromotionLoading.value = true
            _adminPromotionError.value = null
            try {
                _adminPromotionQueue.value = withContext(Dispatchers.IO) { promotionApi.listReviewQueue(status) }
            } catch (error: Exception) {
                _adminPromotionError.value = error.localizedMessage ?: "Could not load promotion review queue."
            } finally {
                _adminPromotionLoading.value = false
            }
        }
    }

    fun reviewPharmacyPromotion(
        promotionId: String,
        action: String,
        reason: String = "",
        onResult: (Boolean, String) -> Unit
    ) {
        if (!_isSystemAdmin.value) {
            onResult(false, "System administrator access is required.")
            return
        }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { promotionApi.review(promotionId, action, reason) }
                loadAdminPromotionQueue(if (action == "approve") "approved" else if (action == "pause") "paused" else "rejected")
                onResult(true, "Promotion review decision saved.")
            } catch (error: Exception) {
                onResult(false, error.localizedMessage ?: "Could not save promotion review decision.")
            }
        }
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

    val canOverrideDispenseSessionClaim: StateFlow<Boolean> =
        combine(_currentPharmacistRole, _isSystemAdmin) { role, isAdmin ->
            isAdmin || role?.equals("Branch Manager", ignoreCase = true) == true
        }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun clearDispenseSessionActionState() {
        _dispenseSessionActionState.value = DispenseSessionActionState.Idle
    }

    private val _currentPharmacistName = kotlinx.coroutines.flow.MutableStateFlow<String?>(prefs.getString("cached_name", "Staff Pharmacist"))
    val currentPharmacistName: StateFlow<String?> = _currentPharmacistName.asStateFlow()

    private val _currentPharmacistBranchName = kotlinx.coroutines.flow.MutableStateFlow<String?>(prefs.getString("cached_branch_name", "Careflux Branch"))
    val currentPharmacistBranchName: StateFlow<String?> = _currentPharmacistBranchName.asStateFlow()

    // Branch display metadata is keyed by the active branch ID.
    private val _currentPharmacistBranchLocation = kotlinx.coroutines.flow.MutableStateFlow(
        prefs.getString("cached_branch_location", "")?.trim().orEmpty()
    )
    val currentPharmacistBranchLocation: StateFlow<String> = _currentPharmacistBranchLocation.asStateFlow()

    private val _lastAuthDiagnostic = kotlinx.coroutines.flow.MutableStateFlow<BranchAuthDiagnostic?>(null)
    val lastAuthDiagnostic: StateFlow<BranchAuthDiagnostic?> = _lastAuthDiagnostic.asStateFlow()

    fun clearAuthDiagnostic() {
        _lastAuthDiagnostic.value = null
    }

    private val _currentPharmacistPhone = kotlinx.coroutines.flow.MutableStateFlow<String?>(prefs.getString("cached_phone", "+2348000000000"))
    val currentPharmacistPhone: StateFlow<String?> = _currentPharmacistPhone.asStateFlow()

    // Realtime staff list in the same branch
    private val _branchStaffList = kotlinx.coroutines.flow.MutableStateFlow<List<Map<String, Any>>>(emptyList())
    val branchStaffList: StateFlow<List<Map<String, Any>>> = _branchStaffList.asStateFlow()

    private val _branchStaffLoading = kotlinx.coroutines.flow.MutableStateFlow(false)
    val branchStaffLoading: StateFlow<Boolean> = _branchStaffLoading.asStateFlow()

    private val _branchStaffError = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val branchStaffError: StateFlow<String?> = _branchStaffError.asStateFlow()

    private val _isCurrentUserBranchCreator = kotlinx.coroutines.flow.MutableStateFlow(false)
    val isCurrentUserBranchCreator: StateFlow<Boolean> = _isCurrentUserBranchCreator.asStateFlow()

    // Authoritative Branch Access State Flow
    private var authorizedBranchesJob: kotlinx.coroutines.Job? = null
    private val _authorizedBranches = kotlinx.coroutines.flow.MutableStateFlow<List<Map<String, Any>>>(emptyList())
    val authorizedBranches: StateFlow<List<Map<String, Any>>> = _authorizedBranches.asStateFlow()

    // Sync and Connection Monitor State Flows
    sealed class SyncState {
        object Synced : SyncState()
        object Syncing : SyncState()
        data class Error(val message: String) : SyncState()
    }

    private val _syncState = kotlinx.coroutines.flow.MutableStateFlow<SyncState>(SyncState.Synced)
    val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    private val _lastSyncedTime = kotlinx.coroutines.flow.MutableStateFlow<Long>(
        com.example.work.CloudSyncScheduler.getLastSuccessfulSyncAt(getApplication<Application>())
    )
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
        activeBranchMetadataJob?.cancel()
        activeBranchMetadataJob = null
        _currentPharmacistBranchId.value = ""
        _currentPharmacistBranchName.value = "Not Configured"
        _currentPharmacistBranchLocation.value = ""
        prefs.edit()
            .remove("cached_branch_id")
            .remove("cached_branch_name")
            .remove("cached_branch_location")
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
            activeBranchMetadataJob?.cancel()
            activeBranchMetadataJob = null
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
            _prescriptionReviewQueue.value = emptyList()
            _prescriptionReviewLoading.value = false
            _prescriptionReviewError.value = null
            _prescriptionDocumentUrl.value = null
            _prescriptionDecisionResult.value = null
            _pharmacyPromotionContext.value = null
            _pharmacyPromotionHistory.value = emptyList()
            _pharmacyPromotionError.value = null
            _adminPromotionQueue.value = emptyList()
            _adminPromotionError.value = null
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
                .remove("practice_mode")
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

    private val _remoteCanonicalProductCatalog = kotlinx.coroutines.flow.MutableStateFlow<List<com.example.data.CanonicalProduct>>(emptyList())
    val remoteCanonicalProductCatalog: StateFlow<List<com.example.data.CanonicalProduct>> = _remoteCanonicalProductCatalog.asStateFlow()
    private val _canonicalCatalogListenerError = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val canonicalCatalogListenerError: StateFlow<String?> = _canonicalCatalogListenerError.asStateFlow()
    val activeRemoteCanonicalProductCatalog: StateFlow<List<com.example.data.CanonicalProduct>> =
        _remoteCanonicalProductCatalog
            .map { products -> products.filter { it.isActive } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun setRemoteCanonicalProductsForTesting(products: List<com.example.data.CanonicalProduct>) {
        _remoteCanonicalProductCatalog.value = products
    }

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

    private fun isNetworkAvailable(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    init {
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
                        val carefluxAi = map["carefluxAiEnabled"] as? Boolean ?: true
                        val suspended = map["isSuspended"] as? Boolean ?: false
                        _isCarefluxAiEnabled.value = carefluxAi
                        _isSuspended.value = suspended
                        prefs.edit().putBoolean("user_suspended", suspended).apply()

                    }
                }
        }

        viewModelScope.launch {
            _isSystemAdmin.collectLatest { isAdmin ->
                if (!isAdmin) {
                    _registeredNodes.value = emptyList()
                    return@collectLatest
                }

                repository.observeAllPharmacists()
                    .catch { e -> android.util.Log.w("PharmacyViewModel", "observeAllPharmacists failed: ${e.localizedMessage}") }
                    .collect { list ->
                        _registeredNodes.value = list
                    }
            }
        }

        viewModelScope.launch {
            _isSystemAdmin.collectLatest { isAdmin ->
                if (!isAdmin) {
                    _allDeviceConfigs.value = emptyList()
                    return@collectLatest
                }

                repository.observeDeviceConfigs()
                    .catch { e ->
                        android.util.Log.w(
                            "PharmacyViewModel",
                            "Admin observeDeviceConfigs failed: ${e.localizedMessage}"
                        )
                    }
                    .collect { list ->
                        _allDeviceConfigs.value = list
                    }
            }
        }

        viewModelScope.launch {
            _isSystemAdmin.collectLatest { isAdmin ->
                if (!isAdmin) {
                    _keyRequests.value = emptyList()
                    return@collectLatest
                }

                repository.observeKeyCreationRequests()
                    .catch { e -> android.util.Log.w("PharmacyViewModel", "observeKeyCreationRequests failed: ${e.localizedMessage}") }
                    .collect { list ->
                        _keyRequests.value = list
                    }
            }
        }

        startObservingBranches()
        startObservingAuthorizedBranches()

        // Reconcile the authoritative Firestore workspace snapshot into Room.
        // Local writes continue through the durable outbox; DAO version checks
        // and pending-outbox protection prevent stale remote data from clobbering
        // newer offline mutations.
        viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.flow.combine(
                branchDispenseSessions,
                branchDispenseItems,
                branchDispenseActivities
            ) { sessions, items, activities ->
                Triple(sessions, items, activities)
            }.collect { (sessions, items, activities) ->
                reconcileRemoteDispenseWorkspace(sessions, items, activities)
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            _currentPharmacistBranchId
                .collectLatest { activeBranchId ->
                    val cleanBranchId = activeBranchId?.trim().orEmpty()
                    if (cleanBranchId.isBlank()) {
                        _branchStaffList.value = emptyList()
                        _branchStaffLoading.value = false
                        _branchStaffError.value = null
                    } else {
                        _branchStaffLoading.value = true
                        _branchStaffError.value = null
                        repository.observeStaffMembers(cleanBranchId)
                            .catch { e ->
                                _branchStaffList.value = emptyList()
                                _branchStaffLoading.value = false
                                _branchStaffError.value =
                                    e.localizedMessage ?: "Unable to load branch colleagues."
                            }
                            .collect { staff ->
                                _branchStaffList.value = staff
                                _branchStaffLoading.value = false
                                _branchStaffError.value = null
                            }
                    }
                }
        }

        _canonicalProductCatalog.value = defaultCanonicalProducts
        viewModelScope.launch {
            repository.observeCanonicalProducts()
                .retryCanonicalCatalogue(
                    shouldRetry = ::isRetryableCanonicalCatalogueFailure,
                    onRetry = { cause, attempt, backoffMillis ->
                        val message = cause.localizedMessage ?: "Unable to refresh the master catalogue."
                        _canonicalCatalogListenerError.value = message
                        android.util.Log.w(
                            "PharmacyViewModel",
                            "observeCanonicalProducts failed; retrying (attempt ${attempt + 1}) after ${backoffMillis}ms: $message",
                            cause
                        )
                    }
                )
                .catch { e ->
                    val message = e.localizedMessage ?: "Unable to refresh the master catalogue."
                    _canonicalCatalogListenerError.value = message
                    android.util.Log.w("PharmacyViewModel", "observeCanonicalProducts failed: $message")
                }
                .collect { list ->
                    _canonicalCatalogListenerError.value = null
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
                                nafdacRegNumber = itemMap["nafdacRegNumber"] as? String ?: "",
                                defaultSupplier = itemMap["defaultSupplier"] as? String ?: "Standard Wholesaler",
                                isCustomAdded = itemMap["isCustomAdded"] as? Boolean ?: true,
                                addedAt = (itemMap["addedAt"] as? Number)?.toLong() ?: System.currentTimeMillis(),
                                isActive = itemMap["isActive"] as? Boolean ?: true,
                                retiredAt = (itemMap["retiredAt"] as? Number)?.toLong(),
                                retiredBy = itemMap["retiredBy"] as? String ?: "",
                                activeIngredients = (itemMap["activeIngredients"] as? List<*>)
                                    ?.mapNotNull { raw ->
                                        val map = raw as? Map<*, *> ?: return@mapNotNull null
                                        val name = map["name"]?.toString()?.trim().orEmpty()
                                        if (name.isBlank()) return@mapNotNull null
                                        CanonicalIngredient(
                                            id = map["id"]?.toString().orEmpty(),
                                            name = name,
                                            strength = map["strength"]?.toString().orEmpty(),
                                            role = map["role"]?.toString().orEmpty(),
                                            synonyms = (map["synonyms"] as? List<*>)
                                                ?.map { it.toString().trim() }
                                                ?.filter { it.isNotBlank() }
                                                ?: emptyList()
                                        )
                                    }
                                    ?: emptyList()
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
                    _remoteCanonicalProductCatalog.value = remoteList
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

        customerOrderInbox = _currentPharmacistBranchId
            .flatMapLatest { branchId ->
                _customerOrderInboxError.value = null
                if (branchId.isNullOrBlank()) kotlinx.coroutines.flow.flowOf(emptyList())
                else repository.observeBranchCustomerOrderInbox(branchId)
            }
            .catch { error ->
                android.util.Log.w("PharmacyViewModel", "Customer order inbox observer failed: ${error.localizedMessage}")
                _customerOrderInboxError.value = "Customer order requests could not be loaded. Check connectivity or branch access."
                emit(emptyList())
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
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

        smsLogs = _currentPharmacistBranchId
            .flatMapLatest { branchId ->
                if (branchId.isNullOrBlank()) kotlinx.coroutines.flow.flowOf(emptyList())
                else repository.getSmsLogsForBranch(branchId)
            }
            .stateIn(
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

        actionableOutboxRecords = @OptIn(ExperimentalCoroutinesApi::class) _currentPharmacistBranchId.flatMapLatest { branch ->
            val b = branch ?: ""
            if (b.isBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.getActionableOutboxRecordsForBranch(b)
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
            _isSystemAdmin.collectLatest { isAdmin ->
                if (!isAdmin) return@collectLatest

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
        }

        // Seed baseline product registry if database is launched empty
        viewModelScope.launch {
            repository.allInventoryItems.collect { items ->
                if (items.isEmpty()) {
                    seedDatabase()
                }
            }
        }
        // Automatic inventory-task reconciliation:
        // 1) run once after startup,
        // 2) react to inventory or batch mutations (debounced to coalesce atomic writes),
        // 3) run a foreground safety sweep every 15 minutes while this ViewModel is alive.
        startAutomaticInventoryTaskDispatch()
    }

    fun setSystemAdminAuthority(
        targetUid: String,
        targetName: String,
        enabled: Boolean,
        onFinished: (Boolean, String) -> Unit
    ) {
        val authUser = authRepository.getCurrentUser()
        if (!_isSystemAdmin.value || authUser == null) {
            onFinished(false, "Unauthorized: only an existing System Administrator can change this authority.")
            return
        }
        if (targetUid.isBlank()) {
            onFinished(false, "Target pharmacist UID is required.")
            return
        }
        if (targetUid == authUser.uid) {
            onFinished(false, "System Administrator authority cannot be changed on your own account. Use another System Administrator account.")
            return
        }

        viewModelScope.launch {
            try {
                repository.setSystemAdminAuthority(targetUid, enabled).getOrThrow()
                val adminActor = authUser.displayName?.takeIf { it.isNotBlank() }
                    ?: authUser.email?.takeIf { it.isNotBlank() }
                    ?: authUser.uid
                val audit = recordAdminAction(
                    admin = adminActor,
                    action = if (enabled) "GRANT_SYSTEM_ADMIN" else "REVOKE_SYSTEM_ADMIN",
                    nodeId = targetUid,
                    nodeModel = targetName.ifBlank { targetUid },
                    reason = if (enabled) {
                        "System Administrator authority granted by explicit Control Room action."
                    } else {
                        "System Administrator authority revoked by explicit Control Room action."
                    }
                )
                val message = if (audit.isSuccess) {
                    if (enabled) "System Administrator authority granted." else "System Administrator authority revoked."
                } else {
                    (if (enabled) "Authority granted" else "Authority revoked") +
                        ", but the audit log failed: " +
                        (audit.exceptionOrNull()?.localizedMessage ?: "unknown audit error")
                }
                onFinished(true, message)
            } catch (e: Exception) {
                onFinished(false, e.localizedMessage ?: "Unable to update System Administrator authority.")
            }
        }
    }

    fun saveCanonicalProduct(
        product: com.example.data.CanonicalProduct,
        onFinished: (Boolean, String) -> Unit
    ) {
        val authUser = authRepository.getCurrentUser()
        if (!_isSystemAdmin.value || authUser == null) {
            onFinished(false, "Unauthorized: only System Administrators can manage the Careflux Master Catalogue.")
            return
        }
        val normalizedName = product.name.trim()
        val normalizedDosage = product.dosage.trim()
        val normalizedForm = product.unitForm.trim()
        val normalizedBrand = product.brand.trim()
        if (normalizedName.isBlank() || normalizedDosage.isBlank() || normalizedForm.isBlank() || normalizedBrand.isBlank()) {
            onFinished(false, "Name, dosage, unit form and brand are required.")
            return
        }
        if (product.defaultPrice < 0.0 || product.minStockThreshold < 0) {
            onFinished(false, "Price and minimum stock threshold cannot be negative.")
            return
        }
        val duplicate = _remoteCanonicalProductCatalog.value.firstOrNull {
            it.id != product.id &&
                it.name.trim().equals(normalizedName, true) &&
                it.dosage.trim().equals(normalizedDosage, true) &&
                it.unitForm.trim().equals(normalizedForm, true) &&
                it.brand.trim().equals(normalizedBrand, true)
        }
        if (duplicate != null) {
            onFinished(false, "A catalogue product with the same name, dosage, form and brand already exists (" + duplicate.id + ").")
            return
        }
        val adminActor = authUser.displayName?.takeIf { it.isNotBlank() }
            ?: authUser.email?.takeIf { it.isNotBlank() }
            ?: authUser.uid
        val isNew = product.id.isBlank()
        val id = product.id.trim().ifBlank {
            "CP-" + java.util.UUID.randomUUID().toString().replace("-", "").take(12).uppercase()
        }
        val now = System.currentTimeMillis()
        val payload = mapOf(
            "id" to id,
            "name" to normalizedName,
            "dosage" to normalizedDosage,
            "category" to product.category.trim().ifBlank { "General" },
            "unitForm" to normalizedForm,
            "brand" to normalizedBrand,
            "defaultPrice" to product.defaultPrice,
            "minStockThreshold" to product.minStockThreshold,
            "nafdacRegNumber" to product.nafdacRegNumber.trim(),
            "defaultSupplier" to product.defaultSupplier.trim().ifBlank { "Standard Wholesaler" },
            "isCustomAdded" to product.isCustomAdded,
            "isActive" to product.isActive,
            "retiredAt" to product.retiredAt,
            "retiredBy" to product.retiredBy,
            "activeIngredients" to product.activeIngredients.map { ingredient ->
                mapOf(
                    "id" to ingredient.id,
                    "name" to ingredient.name,
                    "strength" to ingredient.strength,
                    "role" to ingredient.role,
                    "synonyms" to ingredient.synonyms
                )
            },
            "addedAt" to product.addedAt,
            "updatedAt" to now,
            "updatedBy" to adminActor
        )
        viewModelScope.launch {
            try {
                repository.upsertRemoteDocument("canonical_products", id, payload).getOrThrow()

                // Reflect the confirmed remote write immediately; the snapshot listener
                // remains authoritative and reconciles the same document by ID.
                val savedProduct = product.copy(
                    id = id,
                    name = normalizedName,
                    dosage = normalizedDosage,
                    category = product.category.trim().ifBlank { "General" },
                    unitForm = normalizedForm,
                    brand = normalizedBrand,
                    defaultSupplier = product.defaultSupplier.trim().ifBlank { "Standard Wholesaler" },
                    addedAt = if (isNew) now else product.addedAt
                )
                _remoteCanonicalProductCatalog.value =
                    (_remoteCanonicalProductCatalog.value.filterNot { it.id == id } + savedProduct)
                        .sortedBy { it.name.lowercase() }

                recordAdminAction(
                    admin = adminActor,
                    action = if (isNew) "CREATE_CANONICAL_PRODUCT" else "UPDATE_CANONICAL_PRODUCT",
                    nodeId = id,
                    nodeModel = normalizedName,
                    reason = "Master Catalogue product " + if (isNew) "created" else "updated" + " by System Administrator."
                )
                onFinished(true, if (isNew) "Catalogue product created." else "Catalogue product updated.")
            } catch (e: Exception) {
                onFinished(false, e.localizedMessage ?: "Failed to save catalogue product.")
            }
        }
    }

    fun retireCanonicalProduct(
        product: com.example.data.CanonicalProduct,
        onFinished: (Boolean, String) -> Unit
    ) {
        val authUser = authRepository.getCurrentUser()
        if (!_isSystemAdmin.value || authUser == null) {
            onFinished(false, "Unauthorized: only System Administrators can manage the Careflux Master Catalogue.")
            return
        }
        val adminActor = authUser.displayName?.takeIf { it.isNotBlank() }
            ?: authUser.email?.takeIf { it.isNotBlank() }
            ?: authUser.uid
        val retired = product.copy(isActive = false, retiredAt = System.currentTimeMillis(), retiredBy = adminActor)
        saveCanonicalProduct(retired) { success, message ->
            if (success) {
                logAdminAction(adminActor, "RETIRE_CANONICAL_PRODUCT", retired.id, retired.name, "Catalogue product retired.")
            }
            onFinished(success, if (success) "Product retired from pharmacy onboarding." else message)
        }
    }

    fun importCanonicalProductsCsv(
        csv: String,
        onFinished: (Boolean, String) -> Unit
    ) {
        val authUser = authRepository.getCurrentUser()
        if (!_isSystemAdmin.value || authUser == null) {
            onFinished(false, "Unauthorized: only System Administrators can import the Master Catalogue.")
            return
        }

        val parsed = com.example.data.CanonicalProductCsvParser.parse(csv)
        if (parsed.isFailure) {
            onFinished(false, parsed.exceptionOrNull()?.localizedMessage ?: "Invalid catalogue CSV.")
            return
        }
        val products = parsed.getOrThrow()
        if (products.isEmpty()) {
            onFinished(false, "The CSV contains no catalogue products.")
            return
        }

        val adminActor = authUser.displayName?.takeIf { it.isNotBlank() }
            ?: authUser.email?.takeIf { it.isNotBlank() }
            ?: authUser.uid

        viewModelScope.launch {
            var imported = 0
            var updated = 0
            try {
                // Read an authoritative snapshot instead of relying on the asynchronous
                // UI flow, which can still be empty immediately after opening Control Room.
                val remoteProductDocuments =
                    repository.getAllRemoteDocuments("canonical_products").getOrThrow()
                val existingRemoteDocumentIds = remoteProductDocuments
                    .mapNotNull { raw -> (raw["firestoreDocumentId"] as? String) ?: (raw["id"] as? String) }
                    .filter { it.isNotBlank() }
                    .toSet()
                val remoteProducts = remoteProductDocuments.mapNotNull { raw ->
                        val name = raw["name"] as? String ?: return@mapNotNull null
                        if (name.isBlank()) return@mapNotNull null
                        com.example.data.CanonicalProduct(
                            id = (raw["firestoreDocumentId"] as? String)
                                ?: (raw["id"] as? String).orEmpty(),
                            name = name,
                            dosage = raw["dosage"] as? String ?: "",
                            category = raw["category"] as? String ?: "General",
                            unitForm = raw["unitForm"] as? String ?: "Tablet",
                            brand = raw["brand"] as? String ?: "Generic",
                            defaultPrice = (raw["defaultPrice"] as? Number)?.toDouble() ?: 0.0,
                            minStockThreshold = (raw["minStockThreshold"] as? Number)?.toInt() ?: 10,
                            nafdacRegNumber = raw["nafdacRegNumber"] as? String ?: "",
                            defaultSupplier = raw["defaultSupplier"] as? String ?: "Standard Wholesaler",
                            isCustomAdded = raw["isCustomAdded"] as? Boolean ?: true,
                            addedAt = (raw["addedAt"] as? Number)?.toLong() ?: 0L,
                            isActive = raw["isActive"] as? Boolean ?: true,
                            retiredAt = (raw["retiredAt"] as? Number)?.toLong(),
                            retiredBy = raw["retiredBy"] as? String ?: "",
                            activeIngredients = (raw["activeIngredients"] as? List<*>)
                                ?.mapNotNull ingredientLoop@ { ingredientRaw ->
                                    val ingredient = ingredientRaw as? Map<*, *> ?: return@ingredientLoop null
                                    val ingredientName = ingredient["name"]?.toString()?.trim().orEmpty()
                                    if (ingredientName.isBlank()) return@ingredientLoop null
                                    CanonicalIngredient(
                                        id = ingredient["id"]?.toString().orEmpty(),
                                        name = ingredientName,
                                        strength = ingredient["strength"]?.toString().orEmpty(),
                                        role = ingredient["role"]?.toString().orEmpty(),
                                        synonyms = (ingredient["synonyms"] as? List<*>)
                                            ?.map { it.toString().trim() }
                                            ?.filter { it.isNotBlank() }
                                            ?: emptyList()
                                    )
                                } ?: emptyList()
                        )
                    }
                val existingById = remoteProducts.associateBy { it.id }
                val existingByIdentity = remoteProducts.groupBy(::canonicalProductIdentity)
                val incomingIds = mutableSetOf<String>()
                val incomingIdentities = mutableSetOf<String>()

                // Validate the entire file before the first remote write. Products
                // without IDs reuse an existing logical product's ID, or receive a
                // stable SHA-256 identity so retrying the same CSV is idempotent.
                val prepared = products.map { rawProduct ->
                    val identity = canonicalProductIdentity(rawProduct)
                    require(identity.split("\u001F").all { it.isNotBlank() }) {
                        "Every product must contain name, dosage, unit form and brand."
                    }
                    require(incomingIdentities.add(identity)) {
                        "Duplicate product in CSV: ${rawProduct.name} ${rawProduct.dosage} ${rawProduct.brand}."
                    }
                    val explicitId = rawProduct.id.trim()
                    val existingIdentityMatches = existingByIdentity[identity].orEmpty()
                    require(existingIdentityMatches.size <= 1) {
                        "The existing catalogue contains multiple documents for '${rawProduct.name}' " +
                            "with the same dosage, form and brand. Reconcile those document IDs before importing this row: " +
                            existingIdentityMatches.joinToString(", ") { it.id }
                    }
                    val existingIdentityMatch = existingIdentityMatches.singleOrNull()
                    val id = when {
                        explicitId.isNotBlank() -> explicitId
                        existingIdentityMatch != null -> existingIdentityMatch.id
                        else -> com.example.data.CanonicalProductCsvParser.stableIdFor(rawProduct)
                    }
                    require('/' !in id && id.isNotBlank()) {
                        "Catalogue ID '$id' is invalid; IDs must be non-empty and must not contain '/'."
                    }
                    require(incomingIds.add(id)) {
                        "Duplicate catalogue ID '$id' appears more than once in the CSV."
                    }

                    val existingWithId = existingById[id]
                    require(id !in existingRemoteDocumentIds || existingWithId != null) {
                        "Catalogue ID '$id' already belongs to an unreadable or malformed remote catalogue document. " +
                            "Inspect that document before importing; it was not overwritten."
                    }
                    require(existingWithId == null || canonicalProductIdentity(existingWithId) == identity) {
                        "Catalogue ID '$id' is already assigned to a different product (${existingWithId?.name})."
                    }
                    require(existingIdentityMatch == null || existingIdentityMatch.id == id) {
                        "Catalogue product '${rawProduct.name}' already exists with ID '${existingIdentityMatch?.id}'. Use that ID or remove the duplicate row."
                    }
                    rawProduct.copy(id = id)
                }

                val preparedPayloads = prepared.map { product ->
                    val existing = existingById[product.id]
                    val now = System.currentTimeMillis()
                    val payload: Map<String, Any?> = mapOf(
                        "id" to product.id,
                        "name" to product.name.trim(),
                        "dosage" to product.dosage.trim(),
                        "category" to product.category.trim().ifBlank { "General" },
                        "unitForm" to product.unitForm.trim().ifBlank { "Tablet" },
                        "brand" to product.brand.trim().ifBlank { "Generic" },
                        "defaultPrice" to product.defaultPrice,
                        "minStockThreshold" to product.minStockThreshold,
                        "nafdacRegNumber" to product.nafdacRegNumber.trim(),
                        "defaultSupplier" to product.defaultSupplier.trim().ifBlank { "Standard Wholesaler" },
                        "isCustomAdded" to (existing?.isCustomAdded ?: true),
                        "isActive" to product.isActive,
                        "retiredAt" to product.retiredAt,
                        "retiredBy" to product.retiredBy,
                        "activeIngredients" to product.activeIngredients.map { ingredient ->
                            mapOf(
                                "id" to ingredient.id,
                                "name" to ingredient.name,
                                "strength" to ingredient.strength,
                                "role" to ingredient.role,
                                "synonyms" to ingredient.synonyms
                            )
                        },
                        "addedAt" to if (existing?.addedAt?.takeIf { it > 0L } != null) existing.addedAt else now,
                        "updatedAt" to now,
                        "updatedBy" to adminActor
                    )
                    Triple(product, existing, payload)
                }

                // Firestore supports at most 500 writes per batch. Keep a margin
                // and commit 400 validated documents at a time. Each chunk is atomic;
                // stable IDs make retry after a later chunk failure idempotent.
                preparedPayloads.chunked(400).forEach { chunk ->
                    val writes = chunk.map { entry -> entry.first.id to entry.third }
                    repository.upsertRemoteDocumentsBatch("canonical_products", writes).getOrThrow()
                    chunk.forEach { entry ->
                        if (entry.second == null) imported++ else updated++
                    }
                }

                val audit = recordAdminAction(
                    admin = adminActor,
                    action = "BULK_IMPORT_CANONICAL_PRODUCTS",
                    nodeId = "MASTER_CATALOGUE",
                    nodeModel = "Careflux Master Catalogue",
                    reason = "$imported catalogue products imported and $updated updated from CSV."
                )
                if (audit.isFailure) {
                    onFinished(
                        true,
                        "Import completed: $imported added, $updated updated. Warning: audit record failed: " +
                            (audit.exceptionOrNull()?.localizedMessage ?: "unknown error")
                    )
                } else {
                    onFinished(true, "Import completed: $imported added, $updated updated.")
                }
            } catch (e: Exception) {
                val detail = e.localizedMessage ?: "unknown error"
                val summary = if (imported + updated > 0) {
                    "Import interrupted after $imported product(s) added and $updated updated. The completed writes are preserved; retrying the same CSV is safe. Error: $detail"
                } else {
                    "Catalogue import failed before any product was written: $detail"
                }
                onFinished(false, summary)
            }
        }
    }

    private fun canonicalProductIdentity(product: com.example.data.CanonicalProduct): String =
        listOf(product.name, product.dosage, product.unitForm, product.brand)
            .joinToString("\u001F") { it.trim().lowercase(java.util.Locale.ROOT) }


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
            if (!isCurrentUserAdmin() && (activeBranch.isBlank() || itemBranchId != activeBranch)) {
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
            "canonicalProductId" to updated.canonicalProductId,
            "salesStrategy" to updated.salesStrategy,
            "lastUpdated" to updated.lastUpdated,
            "lastReconciledAt" to updated.lastReconciledAt,
            "branchId" to itemBranchId,
            "originatingUserUid" to itemUserUid,
            "imageUri" to (updated.imageUri ?: ""),
            "prescriptionStatus" to updated.prescriptionStatus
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
        // Inventory mutations are synchronized exclusively through the durable outbox.
        // Writing directly here used a second Firestore document key (the local numeric ID,
        // or "0" for a newly inserted item) and could race the branch-scoped outbox write.
        // That dual-write path is especially unsafe for master-catalogue memberships, whose
        // Room ID is assigned only after the transaction.
        return finalId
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
            reason = "Custom Product Creation & Catalog Registration",
            canonicalProductId = newId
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

    /**
     * Creates pharmacy-product membership from the Careflux master catalogue.
     * This deliberately creates ZERO stock: physical quantity, price, batch and
     * expiry are pharmacy-specific and must be configured from actual stock.
     */
    fun importMasterCatalogueMemberships(
        products: List<com.example.data.CanonicalProduct>,
        onFinished: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        if (products.isEmpty()) {
            onFinished(false, "No catalogue products selected.")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val branchId = getActiveBranchId()
                val userUid = getCurrentUserUid()
                if (branchId.isBlank() || userUid.isBlank()) {
                    withContext(Dispatchers.Main) { onFinished(false, "Active pharmacy branch or user identity is unavailable.") }
                    return@launch
                }
                val txId = "CATALOGUE_IMPORT_${java.util.UUID.randomUUID()}"
                val items = products.map { product ->
                    com.example.data.InventoryItem(
                        name = product.name.trim(),
                        dosage = product.dosage.trim(),
                        stockQuantity = 0,
                        minRequiredStock = product.minStockThreshold,
                        category = product.category.trim().ifBlank { "General" },
                        price = 0.0,
                        expiryDate = 0L,
                        batchNumber = "",
                        supplier = product.defaultSupplier,
                        unitForm = product.unitForm,
                        brand = product.brand,
                        canonicalProductId = product.id,
                        branchId = branchId,
                        originatingUserUid = userUid,
                        syncStatus = "PENDING"
                    )
                }
                val outboxes = items.mapIndexed { index, item ->
                    val payload = mapOf(
                        "id" to 0,
                        "name" to item.name,
                        "dosage" to item.dosage,
                        "stockQuantity" to 0,
                        "minRequiredStock" to item.minRequiredStock,
                        "category" to item.category,
                        "price" to 0.0,
                        "expiryDate" to 0L,
                        "batchNumber" to "",
                        "supplier" to item.supplier,
                        "unitForm" to item.unitForm,
                        "brand" to item.brand,
                        "globalId" to item.globalId,
                        "canonicalProductId" to item.canonicalProductId,
                        "branchId" to branchId,
                        "originatingUserUid" to userUid,
                        "lastUpdated" to System.currentTimeMillis()
                    )
                    com.example.data.sync.SyncOutboxRecord(
                        branchId = branchId,
                        entityType = "INVENTORY",
                        entityId = item.globalId,
                        operationType = "UPSERT",
                        payloadJson = org.json.JSONObject(payload).toString(),
                        clientTransactionId = "${txId}-${index}",
                        originatingUserUid = userUid
                    )
                }
                val inserted = repository.importCanonicalProductsTransaction(items, outboxes)
                logAdminAction(
                    admin = _currentPharmacistName.value ?: "Pharmacist",
                    action = "IMPORT_MASTER_CATALOGUE_MEMBERSHIP",
                    nodeId = deviceId,
                    nodeModel = android.os.Build.MODEL,
                    reason = "Imported ${inserted.size} new pharmacy-product membership record(s) from the Careflux master catalogue. No stock was fabricated."
                )
                withContext(Dispatchers.Main) {
                    onFinished(true, "${inserted.size} product(s) added to your pharmacy inventory catalogue. Stock remains at zero until configured.")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onFinished(false, e.localizedMessage ?: "Failed to import the master catalogue.") }
            }
        }
    }

    fun deleteInventoryItemsBulk(
        items: List<com.example.data.InventoryItem>,
        onFinished: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        if (items.isEmpty()) {
            onFinished(false, "No products selected.")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val branchId = getActiveBranchId()
                val userUid = getCurrentUserUid()
                if (branchId.isBlank() || userUid.isBlank()) {
                    withContext(Dispatchers.Main) { onFinished(false, "Active pharmacy branch or user identity is unavailable.") }
                    return@launch
                }
                if (items.any { it.branchId != branchId }) throw IllegalArgumentException("Bulk inventory deletion cannot cross pharmacy branches.")
                val outboxes = items.map { item ->
                    com.example.data.sync.SyncOutboxRecord(
                        branchId = branchId,
                        entityType = "INVENTORY",
                        entityId = item.globalId,
                        operationType = "DELETE",
                        payloadJson = "{}",
                        clientTransactionId = "CATALOGUE_REMOVE_${java.util.UUID.randomUUID()}",
                        originatingUserUid = userUid
                    )
                }
                repository.deleteInventoryItemsBulkTransaction(items, outboxes)
                withContext(Dispatchers.Main) { onFinished(true, "${items.size} product(s) removed from this pharmacy's inventory catalogue.") }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onFinished(false, e.localizedMessage ?: "Some selected products could not be removed.") }
            }
        }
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
                reason = "Import from Universal Canonical Catalog",
                canonicalProductId = canonProduct.id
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
        isFastMoving: Boolean? = null,
        canonicalProductId: String = "",
        costPrice: Double = 0.0
    ) {
        viewModelScope.launch {
            if (!price.isFinite() || price < 0.0 || !costPrice.isFinite() || costPrice < 0.0) {
                android.widget.Toast.makeText(
                    getApplication(),
                    "Cost price and selling price must be valid non-negative amounts.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                return@launch
            }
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

            // Reconcile requested product quantity against physical, saleable batches.
            // InventoryItem.stockQuantity is a cached aggregate and may be stale after
            // interrupted/offline sync; never use it as the adjustment baseline when
            // authoritative batch records exist.
            val now = System.currentTimeMillis()
            val existingBatches = if (previousExisting != null) {
                repository.getBatchesForItemAndBranchDirect(actualId, previousExisting.branchId)
            } else {
                emptyList()
            }
            val oldQty = if (previousExisting == null) {
                0
            } else if (existingBatches.isEmpty()) {
                // Preserve legacy metadata-only behavior for catalogue rows without
                // physical batch history. A physical quantity change still fails closed below.
                previousExisting.stockQuantity
            } else {
                com.example.util.StockAdjustmentMath.saleableBatchQuantity(existingBatches, now)
            }
            val effectiveCurrentStock = com.example.util.StockAdjustmentMath.effectiveRequestedQuantity(
                requestedStockQuantity = currentStock,
                cachedAggregateQuantity = previousExisting?.stockQuantity ?: 0,
                hasBatchHistory = existingBatches.isNotEmpty(),
                saleableBatchQuantity = oldQty
            )
            val delta = effectiveCurrentStock - oldQty

            val itemExpiry = expiryDate ?: previousExisting?.expiryDate ?: 0L
            val itemBatch = batchNumber.ifBlank { previousExisting?.batchNumber ?: "" }
            val itemSupplier = supplier.ifBlank { previousExisting?.supplier ?: "" }
            val itemUnitForm = unitForm.ifBlank { previousExisting?.unitForm ?: "" }
            val itemBrand = brand.ifBlank { previousExisting?.brand ?: "" }
            val itemLastSold = if (updateStockStats) System.currentTimeMillis() else previousExisting?.lastSoldDate ?: 0L
            val itemSoldQty = (previousExisting?.totalSoldQuantity ?: 0) + (if (updateStockStats) addedQty else 0)
            val finalImageUri = imageUri ?: previousExisting?.imageUri
            val finalFastMoving = isFastMoving ?: previousExisting?.isFastMoving ?: false
            val finalCanonicalProductId = canonicalProductId.ifBlank { previousExisting?.canonicalProductId ?: "" }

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
                    canonicalProductId = finalCanonicalProductId,
                    branchId = itemBranchId,
                    originatingUserUid = itemUserUid,
                    lastUpdated = now
                )

                if (currentStock > 0) {
                    val intakeValidationError = com.example.util.StockIntakeValidation.validate(
                        batchNumber = itemBatch,
                        suppliedExpiryDate = itemExpiry,
                        existingBatchExpiryDate = null,
                        now = now
                    )
                    if (intakeValidationError != null) {
                        android.widget.Toast.makeText(
                            getApplication(),
                            intakeValidationError,
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                        return@launch
                    }
                    val initialBatch = com.example.data.InventoryBatch(
                        id = 0,
                        inventoryItemId = 0,
                        batchNumber = itemBatch,
                        stockQuantity = currentStock,
                        expiryDate = itemExpiry,
                        price = price,
                        costPrice = costPrice.coerceAtLeast(0.0),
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
                        unitPrice = costPrice.coerceAtLeast(0.0),
                        totalValue = currentStock * costPrice.coerceAtLeast(0.0),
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
                        stockQuantity = effectiveCurrentStock,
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
                        canonicalProductId = finalCanonicalProductId,
                        lastUpdated = now
                    )
                    finalSavedId = saveAndSyncInventoryItemDirectly(updatedItem)
                } else {
                    // Physical stock quantity changed on existing item
                    val saleableBatches = existingBatches.filter {
                        it.status == com.example.data.BatchStatus.ACTIVE &&
                            com.example.data.InventoryExpiryRules.isSaleable(it.expiryDate, now)
                    }
                    
                    val targetBatch: com.example.data.InventoryBatch
                    if (itemBatch.isNotBlank()) {
                        val matching = existingBatches.filter { it.batchNumber.trim().equals(itemBatch.trim(), ignoreCase = true) }
                        if (matching.size == 1) {
                            val matched = matching[0]
                            if (matched.status !in listOf(
                                    com.example.data.BatchStatus.ACTIVE,
                                    com.example.data.BatchStatus.DEPLETED
                                ) || !com.example.data.InventoryExpiryRules.isSaleable(matched.expiryDate, now)) {
                                android.widget.Toast.makeText(
                                    getApplication(),
                                    "This batch is quarantined, damaged or expired and cannot be adjusted.",
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                                return@launch
                            }
                            // The product-edit path must enforce the same receipt rules as
                            // Receive Stock. In particular, an ACTIVE-but-expired or
                            // DEPLETED-but-expired lot must never be reopened by a quantity edit.
                            if (delta > 0) {
                                val intakeValidationError = com.example.util.StockIntakeValidation.validate(
                                    batchNumber = itemBatch,
                                    suppliedExpiryDate = itemExpiry,
                                    existingBatchExpiryDate = matched.expiryDate,
                                    now = now
                                )
                                if (intakeValidationError != null) {
                                    android.widget.Toast.makeText(
                                        getApplication(),
                                        intakeValidationError,
                                        android.widget.Toast.LENGTH_LONG
                                    ).show()
                                    return@launch
                                }
                            }
                            val newQty = matched.stockQuantity + delta
                            if (newQty < 0) {
                                android.widget.Toast.makeText(getApplication(), "Adjustment failed: Batch stock cannot be negative ($newQty)", android.widget.Toast.LENGTH_LONG).show()
                                return@launch
                            }
                            targetBatch = matched.copy(
                                stockQuantity = newQty,
                                status = if (newQty > 0) com.example.data.BatchStatus.ACTIVE else com.example.data.BatchStatus.DEPLETED
                            )
                        } else if (matching.size > 1) {
                            android.util.Log.e("PharmacyViewModel", "Stock adjustment failed closed: ambiguous batchNumber ($itemBatch) with multiple matching active lots.")
                            android.widget.Toast.makeText(getApplication(), "Multiple lots match batch number. Exact batch selection required.", android.widget.Toast.LENGTH_LONG).show()
                            return@launch
                        } else if (delta > 0 && itemBatch.isNotBlank()) {
                            // Product editing is not a goods-receipt workflow. A new lot
                            // must go through Receive Stock, which captures its acquisition
                            // cost and supplier details in the receipt ledger.
                            android.widget.Toast.makeText(
                                getApplication(),
                                "This is a new batch. Use Receive Stock to record the delivery and its acquisition cost.",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                            return@launch
                        } else {
                            android.util.Log.e("PharmacyViewModel", "Stock adjustment failed closed: no matching active batch for $itemBatch.")
                            val message = if (delta > 0) {
                                "No matching batch exists. For a new delivery, enter its actual batch number and expiry date to receive stock."
                            } else {
                                "No matching active batch exists for this stock correction."
                            }
                            android.widget.Toast.makeText(getApplication(), message, android.widget.Toast.LENGTH_LONG).show()
                            return@launch
                        }
                    } else {
                        // Catalogue membership has no batch until its first goods receipt.
                        // Never turn an ordinary stock adjustment into an untracked receipt.
                        val message = if (delta > 0) {
                            "To add new stock, enter the actual batch number and expiry date."
                        } else {
                            "Stock correction requires selecting a specific existing batch."
                        }
                        android.util.Log.e("PharmacyViewModel", "Stock adjustment failed closed: explicit batch matching required.")
                        android.widget.Toast.makeText(getApplication(), message, android.widget.Toast.LENGTH_LONG).show()
                        return@launch
                    }

                    val otherBatches = saleableBatches.filter { it.id != targetBatch.id }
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
                        transactionType = "STOCK_ADJUSTMENT",
                        debitAccount = if (delta > 0) "BRANCH:$currentBranchName" else "ADJUSTMENT:$finalReason",
                        creditAccount = if (delta > 0) "ADJUSTMENT:$finalReason" else "BRANCH:$currentBranchName",
                        quantity = kotlin.math.abs(delta),
                        unitPrice = targetBatch.costPrice,
                        totalValue = kotlin.math.abs(delta) * targetBatch.costPrice,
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

            val validBatches = activeBatches.filter { InventoryExpiryRules.isSaleable(it.expiryDate, now) }
            val totalStock = validBatches.sumOf { it.stockQuantity }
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
            val activeBatches = batches.filter { it.status == com.example.data.BatchStatus.ACTIVE && InventoryExpiryRules.isSaleable(it.expiryDate, System.currentTimeMillis()) }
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

                // Resolve a selected lot by stable identity first. Local Room IDs can
                // differ after catalogue membership repair/re-import; a stale numeric ID
                // must not override a valid branch-scoped batch globalId.
                val batches = repository.getBatchesForItemAndBranchDirect(item.id, itemBranchId)
                val activeBatches = batches.filter { it.status == com.example.data.BatchStatus.ACTIVE }
                val selectedByGlobalId = targetBatchGlobalId
                    ?.takeIf { it.isNotBlank() }
                    ?.let { globalId ->
                        repository.pharmacyDao.getBatchByBranchAndGlobalId(itemBranchId, globalId)
                    }
                if (targetBatchId != null && targetBatchId > 0 && !targetBatchGlobalId.isNullOrBlank()) {
                    val byId = activeBatches.find { it.id == targetBatchId }
                    val byGlobal = selectedByGlobalId ?: activeBatches.find { it.globalId == targetBatchGlobalId }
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
                    selectedByGlobalId != null &&
                        selectedByGlobalId.status == com.example.data.BatchStatus.ACTIVE &&
                        (
                            selectedByGlobalId.inventoryItemGlobalId == item.globalId ||
                                (selectedByGlobalId.inventoryItemGlobalId.isBlank() &&
                                    selectedByGlobalId.inventoryItemId == item.id)
                        ) ->
                        selectedByGlobalId
                    !targetBatchGlobalId.isNullOrBlank() -> null // supplied stable identity must never silently fall back
                    targetBatchId != null && targetBatchId > 0 ->
                        activeBatches.find { it.id == targetBatchId }
                    else -> null
                }

                if (targetBatch == null ||
                    targetBatch.inventoryItemId != item.id ||
                    targetBatch.branchId != itemBranchId ||
                    (targetBatch.inventoryItemGlobalId.isNotBlank() &&
                        targetBatch.inventoryItemGlobalId != item.globalId) ||
                    (targetBatchId != null && targetBatchId > 0 && targetBatch.id != targetBatchId)
                ) {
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
        costPrice: Double? = null,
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
                if ((costPrice != null && (!costPrice.isFinite() || costPrice < 0.0)) || !price.isFinite() || price < 0.0) {
                    withContext(Dispatchers.Main) {
                        onComplete?.invoke(false, "Cost price and selling price must be valid non-negative amounts.")
                    }
                    return@launch
                }
                val activeBranch = getActiveBranchId()
                val itemBranchId = item.branchId.trim()
                // A stock receipt is an action in the currently selected branch.
                // Never fall back to the active branch for an unassigned item, and
                // never allow a stale detail screen to receive stock into another branch.
                if (activeBranch.isBlank() || itemBranchId.isBlank() ||
                    !itemBranchId.equals(activeBranch, ignoreCase = true)
                ) {
                    withContext(Dispatchers.Main) {
                        onComplete?.invoke(false, "Stock intake blocked: the medication does not belong to the active branch.")
                    }
                    return@launch
                }
                val persistedItem = repository.getInventoryItemByIdAndBranch(item.id, itemBranchId)
                if (persistedItem == null || persistedItem.globalId.isBlank() ||
                    persistedItem.globalId != item.globalId
                ) {
                    withContext(Dispatchers.Main) {
                        onComplete?.invoke(false, "Stock intake blocked: the medication's branch or stable identity could not be verified. Refresh inventory and retry.")
                    }
                    return@launch
                }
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
                val cleanBatchNum = batchNumber.trim()
                val matchingBatches = existingBatches.filter {
                    it.batchNumber.trim().equals(cleanBatchNum, ignoreCase = true)
                }
                if (matchingBatches.size > 1) {
                    withContext(Dispatchers.Main) {
                        onComplete?.invoke(
                            false,
                            "Multiple records use this batch number. Resolve the duplicate batch records before receiving stock."
                        )
                    }
                    return@launch
                }
                val matchingBatch = matchingBatches.singleOrNull()
                if (matchingBatch != null &&
                    matchingBatch.status !in listOf(
                        com.example.data.BatchStatus.ACTIVE,
                        com.example.data.BatchStatus.DEPLETED
                    )
                ) {
                    withContext(Dispatchers.Main) {
                        onComplete?.invoke(
                            false,
                            "This batch is quarantined, damaged or expired and cannot receive additional stock."
                        )
                    }
                    return@launch
                }
                val existingBatch = matchingBatch
                val intakeValidationError = com.example.util.StockIntakeValidation.validate(
                    batchNumber = cleanBatchNum,
                    suppliedExpiryDate = expiryDate,
                    existingBatchExpiryDate = existingBatch?.expiryDate,
                    now = now
                )
                if (intakeValidationError != null) {
                    withContext(Dispatchers.Main) {
                        onComplete?.invoke(false, intakeValidationError)
                    }
                    return@launch
                }
                val effectiveExpiryDate = if (expiryDate > 0L) expiryDate else existingBatch?.expiryDate ?: 0L

                // A receipt can have a different purchase cost from earlier deliveries
                // into the same manufacturer lot. Preserve the historical stock valuation
                // by maintaining a weighted-average batch cost, while valuing this receipt
                // in the ledger at its own incoming unit cost.
                val receiptUnitCost = costPrice ?: existingBatch?.costPrice ?: 0.0
                val batchToPersist: com.example.data.InventoryBatch
                if (existingBatch != null) {
                    val combinedQuantity = existingBatch.stockQuantity + quantity
                    val weightedBatchCost = if (costPrice != null && combinedQuantity > 0) {
                        (
                            existingBatch.costPrice * existingBatch.stockQuantity +
                                costPrice * quantity
                            ) / combinedQuantity
                    } else {
                        existingBatch.costPrice
                    }
                    batchToPersist = existingBatch.copy(
                        stockQuantity = combinedQuantity,
                        status = com.example.data.BatchStatus.ACTIVE,
                        expiryDate = effectiveExpiryDate,
                        supplier = supplier.ifBlank { existingBatch.supplier },
                        costPrice = weightedBatchCost,
                        price = if (price > 0) price else existingBatch.price,
                        updatedAt = now,
                        branchId = itemBranchId,
                        originatingUserUid = effectiveUserUid
                    )
                } else {
                    // Preserve an unbatched legacy aggregate only when no batch history exists.
                    // If historical batches exist, aggregate stock must come from active batches;
                    // carrying a stale item total into a new lot could duplicate inventory.
                    val initialBatchQty = if (existingBatches.isEmpty() && item.stockQuantity > 0) {
                        item.stockQuantity + quantity
                    } else {
                        quantity
                    }
                    batchToPersist = com.example.data.InventoryBatch(
                        id = 0,
                        inventoryItemId = item.id,
                        batchNumber = cleanBatchNum,
                        stockQuantity = initialBatchQty,
                        expiryDate = effectiveExpiryDate,
                        supplier = supplier.ifBlank { item.supplier },
                        costPrice = costPrice ?: 0.0,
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
                    expiryDate = effectiveExpiryDate,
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
                    unitPrice = receiptUnitCost,
                    totalValue = quantity * receiptUnitCost,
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
        inventoryBatchGlobalId: String? = null,
        patientGlobalId: String? = null
    ): kotlinx.coroutines.Job {
        return viewModelScope.launch {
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
            val resolvedPatient = patientGlobalId?.trim()?.takeIf { it.isNotBlank() }?.let { globalId ->
                // Resolve through the branch-membership relation, not Customer.branchId:
                // a canonical patient can be linked to multiple branches while retaining
                // one originating branch on the customer row.
                repository.getCustomersForBranchDirect(branchId)
                    .filter { it.globalId == globalId }
                    .singleOrNull()
                    ?: run {
                        android.util.Log.e("PharmacyViewModel", "Cannot add patient-linked task: patient is not uniquely available in the active branch. Failing closed.")
                        return@launch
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
            val stableTaskGlobalId = UUID.randomUUID().toString()
            val task = OperationTask(
                id = localId,
                taskGlobalId = stableTaskGlobalId,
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
                inventoryItemGlobalId = inventoryItemId?.let { itemId ->
                    repository.getInventoryItemByIdAndBranch(itemId, branchId)?.globalId?.takeIf { globalId -> globalId.isNotBlank() }
                },
                taskType = effectiveTaskType,
                dueTimestamp = dueTimestamp,
                inventoryBatchId = inventoryBatchId,
                inventoryBatchGlobalId = inventoryBatchGlobalId,
                patientId = resolvedPatient?.id,
                patientGlobalId = resolvedPatient?.globalId
            )
            val map = mapOf(
                "id" to localId,
                "taskGlobalId" to stableTaskGlobalId,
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
                "inventoryItemGlobalId" to (task.inventoryItemGlobalId ?: ""),
                "taskType" to effectiveTaskType,
                "dueTimestamp" to (dueTimestamp ?: 0L),
                "inventoryBatchId" to (inventoryBatchId ?: 0),
                "inventoryBatchGlobalId" to (inventoryBatchGlobalId ?: ""),
                "patientGlobalId" to (resolvedPatient?.globalId ?: "")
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
            
            if (!assignedToName.isNullOrBlank() &&
                !assignedToName.equals("All Staff", ignoreCase = true) &&
                !assignedToName.equals("Unassigned", ignoreCase = true)
            ) {
                showLocalNotification(
                    title = com.example.util.RefillNotificationSchedule.formatTaskAssignedTitle(title),
                    content = com.example.util.RefillNotificationSchedule.formatTaskAssignedMessage(_currentPharmacistName.value ?: "Manager", title),
                    targetTab = "operations",
                    targetSubTab = "task_queue",
                    targetTaskId = task.id.toLong()
                )
            } else {
                // Unassigned work must be visible immediately on the creating device.
                // Other branch devices receive the same task through the sync outbox and
                // the branch-scoped AIOperationsWorker alert lifecycle.
                val taskAlertUrgency = if (urgency.equals("Critical", true) || urgency.equals("High", true)) {
                    com.example.util.NotificationUrgency.CRITICAL
                } else {
                    com.example.util.NotificationUrgency.STANDARD
                }
                // Group task creation bursts so an automated sweep creating many tasks
                // does not produce one notification per row.
                val taskAlertTitle = if (taskAlertUrgency == com.example.util.NotificationUrgency.CRITICAL) {
                    "New high-priority operational work"
                } else {
                    "New operational work requires attention"
                }
                val taskAlertContent = "New unclaimed work is waiting in Operations. Open the task queue to review and claim responsibility."
                val alertBucket = System.currentTimeMillis() / (5L * 60 * 1000)
                val taskAlertDedupKey = "task_created_${branchId}_${taskAlertUrgency.name}_$alertBucket"
                com.example.util.SmartNotificationDispatcher.dispatchNotification(
                    context = getApplication(),
                    title = taskAlertTitle,
                    content = taskAlertContent,
                    urgency = taskAlertUrgency,
                    targetBranchId = branchId,
                    targetTab = "operations",
                    targetSubTab = "task_queue",
                    targetTaskId = localId.toLong(),
                    dedupKey = taskAlertDedupKey
                )
                try {
                    val notificationGlobalId = UUID.nameUUIDFromBytes(
                        "$branchId|$userUid|$taskAlertDedupKey".toByteArray(Charsets.UTF_8)
                    ).toString()
                    val notificationCreatedAt = System.currentTimeMillis()
                    val durableNotification = com.example.data.AppNotification(
                        globalId = notificationGlobalId,
                        clientTransactionId = notificationGlobalId,
                        branchId = branchId,
                        originatingUserUid = userUid,
                        recipientScope = "BRANCH",
                        recipientUid = null,
                        title = taskAlertTitle,
                        content = taskAlertContent,
                        urgency = taskAlertUrgency.name,
                        targetTab = "operations",
                        targetSubTab = "task_queue",
                        // Room task IDs are device-local. The durable inbox opens the queue;
                        // the immediate OS notification above uses this device's local task ID.
                        targetTaskId = null,
                        createdAt = notificationCreatedAt,
                        expiresAt = notificationCreatedAt + 7L * 24 * 60 * 60 * 1000
                    )
                    val notificationPayload = org.json.JSONObject(
                        mapOf(
                            "id" to 0,
                            "globalId" to notificationGlobalId,
                            "clientTransactionId" to notificationGlobalId,
                            "branchId" to branchId,
                            "originatingUserUid" to userUid,
                            "recipientScope" to "BRANCH",
                            "recipientRole" to "",
                            "recipientUid" to "",
                            "title" to taskAlertTitle,
                            "content" to taskAlertContent,
                            "urgency" to taskAlertUrgency.name,
                            "targetTab" to "operations",
                            "targetSubTab" to "task_queue",
                            "targetTaskId" to 0L,
                            "isRead" to false,
                            "isAcknowledged" to false,
                            "createdAt" to notificationCreatedAt,
                            "expiresAt" to durableNotification.expiresAt,
                            "version" to 1L
                        )
                    )
                    val notificationOutbox = com.example.data.sync.SyncOutboxRecord(
                        entityId = notificationGlobalId,
                        entityType = "APP_NOTIFICATION",
                        operationType = "UPSERT",
                        payloadJson = notificationPayload.toString(),
                        branchId = branchId,
                        originatingUserUid = userUid,
                        clientTransactionId = notificationGlobalId
                    )
                    repository.executeAppNotificationUpsertTransaction(
                        notification = durableNotification,
                        branchId = branchId,
                        userUid = userUid,
                        clientTransactionId = notificationGlobalId,
                        outboxRecord = notificationOutbox
                    )
                    val taskPrefs = getApplication<Application>()
                        .getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                    val knownUnclaimed = taskPrefs.getStringSet("ops_unclaimed_ids_$branchId", mutableSetOf<String>())
                        ?.toMutableSet() ?: mutableSetOf()
                    knownUnclaimed.add(task.taskGlobalId)
                    taskPrefs.edit().putStringSet("ops_unclaimed_ids_$branchId", knownUnclaimed).apply()
                } catch (notificationError: Exception) {
                    android.util.Log.e(
                        "PharmacyViewModel",
                        "Could not persist the task alert to the durable notification inbox: ${notificationError.message}",
                        notificationError
                    )
                }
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
        require(task.id > 0) { "Cannot update an operation task without a persisted ID" }
        require(task.branchId.isNotBlank() && task.originatingUserUid.isNotBlank()) {
            "Cannot update task ${task.id}: branch or originating-user lineage is missing"
        }
        val map: Map<String, Any> = mapOf(
            "id" to task.id,
            "taskGlobalId" to task.taskGlobalId,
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
            "verifiedCountedQuantity" to (task.verifiedCountedQuantity ?: -1),
            "verifiedSystemQuantity" to (task.verifiedSystemQuantity ?: -1),
            "verifiedStockVariance" to (task.verifiedStockVariance ?: 0),
            "verifiedBatchCountsJson" to (task.verifiedBatchCountsJson ?: ""),
            "verificationChannel" to (task.verificationChannel ?: ""),
            "verificationCustomerName" to (task.verificationCustomerName ?: ""),
            "verifiedAt" to (task.verifiedAt ?: 0L),
            "isApproved" to task.isApproved,
            "approvedBy" to (task.approvedBy ?: ""),
            "approvedAt" to (task.approvedAt ?: 0L),
            "approvalNotes" to (task.approvalNotes ?: ""),
            "inventoryItemId" to (task.inventoryItemId ?: 0),
            "inventoryItemGlobalId" to (task.inventoryItemGlobalId ?: ""),
            "taskType" to (task.taskType ?: ""),
            "dueTimestamp" to (task.dueTimestamp ?: 0L),
            "inventoryBatchId" to (task.inventoryBatchId ?: 0),
            "inventoryBatchGlobalId" to (task.inventoryBatchGlobalId ?: ""),
            "patientGlobalId" to (task.patientGlobalId ?: "")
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

    /**
     * Saves the branch's explicit replenishment choice and completes its review task.
     */
    fun resolveReplenishmentDecision(
        task: OperationTask,
        intent: String,
        notes: String,
        onFinished: (Boolean, String) -> Unit
    ) {
        val activeBranch = getActiveBranchId()
        val allowed = setOf(
            com.example.util.InventoryReplenishmentPolicy.ACTIVE,
            com.example.util.InventoryReplenishmentPolicy.DO_NOT_RESTOCK,
            com.example.util.InventoryReplenishmentPolicy.SEASONAL
        )
        if (task.taskType != "RESTOCK_DECISION" || activeBranch.isBlank() ||
            task.branchId != activeBranch || intent !in allowed
        ) {
            onFinished(false, "This replenishment decision is not valid for the active branch.")
            return
        }
        if (notes.trim().length < 5) {
            onFinished(false, "Add a short reason for this replenishment decision.")
            return
        }
        if (task.isCompleted) {
            onFinished(true, "This replenishment decision is already complete.")
            return
        }
        if (task.id <= 0 || task.originatingUserUid.isBlank() || getCurrentUserUid().isBlank()) {
            onFinished(false, "This task is missing its saved identity or user lineage. Refresh the task before retrying.")
            return
        }

        viewModelScope.launch {
            val outcome: Pair<Boolean, String> = try {
                withContext(Dispatchers.IO) {
                val item = task.inventoryItemGlobalId?.takeIf { it.isNotBlank() }?.let {
                    repository.getInventoryItemByGlobalIdAndBranch(it, task.branchId)
                } ?: task.inventoryItemId?.let {
                    repository.getInventoryItemByIdAndBranch(it, task.branchId)
                }
                if (item == null || item.branchId != task.branchId || item.globalId.isBlank()) {
                    throw IllegalStateException("The linked medication could not be found in this branch.")
                }
                if (item.originatingUserUid.isBlank()) {
                    throw IllegalStateException("The linked medication is missing its originating-user lineage. No changes were saved.")
                }
                val now = System.currentTimeMillis()
                val updatedItem = item.copy(
                    replenishmentIntent = intent,
                    lastUpdated = now
                )
                val updatedTask = task.copy(
                    isCompleted = true,
                    verifiedBy = _currentPharmacistName.value ?: "Staff Pharmacist",
                    verificationNotes = notes.trim() + " | Replenishment intent: " + intent,
                    verificationChannel = "Branch replenishment decision",
                    verifiedAt = now
                )
                val transactionId = "RESTOCK_DECISION_${task.taskGlobalId.ifBlank { task.id.toString() }}_${java.util.UUID.randomUUID()}"
                val inventoryMap: Map<String, Any> = mapOf(
                    "id" to updatedItem.id,
                    "globalId" to updatedItem.globalId,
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
                    "canonicalProductId" to updatedItem.canonicalProductId,
                    "salesStrategy" to updatedItem.salesStrategy,
                    "lastUpdated" to updatedItem.lastUpdated,
                    "lastReconciledAt" to updatedItem.lastReconciledAt,
                    "lastPriceVerifiedAt" to updatedItem.lastPriceVerifiedAt,
                    "priceReviewIntervalDays" to updatedItem.priceReviewIntervalDays,
                    "replenishmentIntent" to updatedItem.replenishmentIntent,
                    "prescriptionStatus" to updatedItem.prescriptionStatus,
                    "branchId" to updatedItem.branchId,
                    "originatingUserUid" to updatedItem.originatingUserUid,
                    "imageUri" to (updatedItem.imageUri ?: "")
                )
                val inventoryOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = updatedItem.branchId,
                    entityType = "INVENTORY",
                    entityId = updatedItem.globalId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(inventoryMap).toString(),
                    clientTransactionId = transactionId,
                    originatingUserUid = updatedItem.originatingUserUid
                )
                val taskMap: Map<String, Any> = mapOf(
                    "id" to updatedTask.id,
                    "taskGlobalId" to updatedTask.taskGlobalId,
                    "title" to updatedTask.title,
                    "description" to updatedTask.description,
                    "urgency" to updatedTask.urgency,
                    "category" to updatedTask.category,
                    "isCompleted" to updatedTask.isCompleted,
                    "createdAt" to updatedTask.createdAt,
                    "branchId" to updatedTask.branchId,
                    "originatingUserUid" to updatedTask.originatingUserUid,
                    "assignedToName" to (updatedTask.assignedToName ?: ""),
                    "assignedToUid" to (updatedTask.assignedToUid ?: ""),
                    "verifiedBy" to (updatedTask.verifiedBy ?: ""),
                    "verificationNotes" to (updatedTask.verificationNotes ?: ""),
                    "verifiedCountedQuantity" to (updatedTask.verifiedCountedQuantity ?: -1),
                    "verifiedSystemQuantity" to (updatedTask.verifiedSystemQuantity ?: -1),
                    "verifiedStockVariance" to (updatedTask.verifiedStockVariance ?: 0),
                    "verificationChannel" to (updatedTask.verificationChannel ?: ""),
                    "verificationCustomerName" to (updatedTask.verificationCustomerName ?: ""),
                    "verifiedAt" to (updatedTask.verifiedAt ?: 0L),
                    "isApproved" to updatedTask.isApproved,
                    "approvedBy" to (updatedTask.approvedBy ?: ""),
                    "approvedAt" to (updatedTask.approvedAt ?: 0L),
                    "approvalNotes" to (updatedTask.approvalNotes ?: ""),
                    "inventoryItemId" to (updatedTask.inventoryItemId ?: 0),
                    "inventoryItemGlobalId" to (updatedTask.inventoryItemGlobalId ?: ""),
                    "taskType" to (updatedTask.taskType ?: ""),
                    "dueTimestamp" to (updatedTask.dueTimestamp ?: 0L),
                    "inventoryBatchId" to (updatedTask.inventoryBatchId ?: 0),
                    "inventoryBatchGlobalId" to (updatedTask.inventoryBatchGlobalId ?: ""),
                    "patientGlobalId" to (updatedTask.patientGlobalId ?: "")
                )
                val taskOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = updatedTask.branchId,
                    entityType = "TASK",
                    entityId = updatedTask.id.toString(),
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(taskMap).toString(),
                    clientTransactionId = transactionId,
                    originatingUserUid = updatedTask.originatingUserUid
                )

                repository.resolveReplenishmentDecisionWithOutboxes(
                    updatedItem, inventoryOutbox, updatedTask, taskOutbox
                )
                true to "Branch replenishment preference saved and task completed."
                }
            } catch (error: Exception) {
                android.util.Log.e("PharmacyViewModel", "Replenishment decision failed", error)
                false to "Could not save replenishment decision: ${error.message ?: "unknown error"}"
            }
            // Keep UI callbacks on Main and outside the persistence try/catch.
            withContext(Dispatchers.Main.immediate) {
                onFinished(outcome.first, outcome.second)
            }
        }
    }

    /**
     * Confirms a branch's selling price and completes its linked price-review task.
     * Inventory price + review timestamp are persisted through the existing INVENTORY
     * outbox before the task completion is published through the TASK outbox.
     */
    fun verifyInventoryPrice(
        task: OperationTask,
        confirmedPrice: Double,
        notes: String,
        onFinished: (Boolean, String) -> Unit
    ) {
        val activeBranch = getActiveBranchId()
        if (task.taskType != "PRICE_VERIFICATION" || activeBranch.isBlank() ||
            task.branchId.isBlank() || task.branchId != activeBranch
        ) {
            onFinished(false, "Price verification is not valid for the active branch.")
            return
        }
        if (!confirmedPrice.isFinite() || confirmedPrice <= 0.0) {
            onFinished(false, "Enter a valid selling price greater than zero.")
            return
        }
        if (notes.trim().length < 5) {
            onFinished(false, "Add a short note confirming how the price was checked.")
            return
        }
        if (task.isCompleted) {
            onFinished(true, "Price verification is already complete.")
            return
        }
        if (getCurrentUserUid().isBlank()) {
            onFinished(false, "Price verification requires an authenticated user.")
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            // Inventory, task completion, and both durable outbox records must commit
            // together. Never report success when only one side of the workflow saved.
            val outcome = try {
                val item = task.inventoryItemGlobalId?.takeIf { it.isNotBlank() }?.let {
                    repository.getInventoryItemByGlobalIdAndBranch(it, task.branchId)
                } ?: task.inventoryItemId?.let {
                    repository.getInventoryItemByIdAndBranch(it, task.branchId)
                }

                if (item == null || item.branchId != task.branchId || item.globalId.isBlank() ||
                    item.originatingUserUid.isBlank() || task.originatingUserUid.isBlank()
                ) {
                    false to "The linked medication or task lineage could not be verified in this branch."
                } else {
                    val now = System.currentTimeMillis()
                    val oldPrice = item.price
                    val updatedItem = item.copy(
                        price = confirmedPrice,
                        lastUpdated = now,
                        lastPriceVerifiedAt = now,
                        priceReviewIntervalDays = item.priceReviewIntervalDays.coerceIn(30, 365)
                    )
                    val actor = _currentPharmacistName.value ?: "Staff Pharmacist"
                    val updatedTask = task.copy(
                        isCompleted = true,
                        verifiedBy = actor,
                        verificationNotes = notes.trim() +
                            " | Price: " + String.format(java.util.Locale.US, "%.2f", oldPrice) +
                            " → " + String.format(java.util.Locale.US, "%.2f", confirmedPrice),
                        verificationChannel = "Selling price confirmation",
                        verifiedAt = now
                    )
                    val clientTransactionId =
                        "PRICE_VERIFICATION_${task.taskGlobalId.ifBlank { task.id.toString() }}_${java.util.UUID.randomUUID()}"

                    val inventoryPayload: Map<String, Any> = mapOf(
                        "id" to updatedItem.id,
                        "globalId" to updatedItem.globalId,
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
                        "canonicalProductId" to updatedItem.canonicalProductId,
                        "salesStrategy" to updatedItem.salesStrategy,
                        "lastUpdated" to updatedItem.lastUpdated,
                        "lastReconciledAt" to updatedItem.lastReconciledAt,
                        "branchId" to updatedItem.branchId,
                        "originatingUserUid" to updatedItem.originatingUserUid,
                        "imageUri" to (updatedItem.imageUri ?: ""),
                        "prescriptionStatus" to updatedItem.prescriptionStatus,
                        "lastPriceVerifiedAt" to updatedItem.lastPriceVerifiedAt,
                        "priceReviewIntervalDays" to updatedItem.priceReviewIntervalDays
                    )
                    val inventoryOutbox = com.example.data.sync.SyncOutboxRecord(
                        branchId = updatedItem.branchId,
                        entityType = "INVENTORY",
                        entityId = updatedItem.id.toString(),
                        operationType = "UPSERT",
                        payloadJson = org.json.JSONObject(inventoryPayload).toString(),
                        clientTransactionId = clientTransactionId,
                        originatingUserUid = updatedItem.originatingUserUid
                    )
                    val taskPayload: Map<String, Any> = mapOf(
                        "id" to updatedTask.id,
                        "taskGlobalId" to updatedTask.taskGlobalId,
                        "title" to updatedTask.title,
                        "description" to updatedTask.description,
                        "urgency" to updatedTask.urgency,
                        "category" to updatedTask.category,
                        "isCompleted" to updatedTask.isCompleted,
                        "createdAt" to updatedTask.createdAt,
                        "branchId" to updatedTask.branchId,
                        "originatingUserUid" to updatedTask.originatingUserUid,
                        "assignedToName" to (updatedTask.assignedToName ?: ""),
                        "assignedToUid" to (updatedTask.assignedToUid ?: ""),
                        "verifiedBy" to (updatedTask.verifiedBy ?: ""),
                        "verificationNotes" to (updatedTask.verificationNotes ?: ""),
                        "verifiedCountedQuantity" to (updatedTask.verifiedCountedQuantity ?: -1),
                        "verifiedSystemQuantity" to (updatedTask.verifiedSystemQuantity ?: -1),
                        "verifiedStockVariance" to (updatedTask.verifiedStockVariance ?: 0),
                        "verificationChannel" to (updatedTask.verificationChannel ?: ""),
                        "verificationCustomerName" to (updatedTask.verificationCustomerName ?: ""),
                        "verifiedAt" to (updatedTask.verifiedAt ?: 0L),
                        "isApproved" to updatedTask.isApproved,
                        "approvedBy" to (updatedTask.approvedBy ?: ""),
                        "approvedAt" to (updatedTask.approvedAt ?: 0L),
                        "approvalNotes" to (updatedTask.approvalNotes ?: ""),
                        "inventoryItemId" to (updatedTask.inventoryItemId ?: 0),
                        "inventoryItemGlobalId" to (updatedTask.inventoryItemGlobalId ?: ""),
                        "taskType" to (updatedTask.taskType ?: ""),
                        "dueTimestamp" to (updatedTask.dueTimestamp ?: 0L),
                        "inventoryBatchId" to (updatedTask.inventoryBatchId ?: 0),
                        "inventoryBatchGlobalId" to (updatedTask.inventoryBatchGlobalId ?: ""),
                        "patientGlobalId" to (updatedTask.patientGlobalId ?: "")
                    )
                    val taskOutbox = com.example.data.sync.SyncOutboxRecord(
                        branchId = updatedTask.branchId,
                        entityType = "TASK",
                        entityId = updatedTask.id.toString(),
                        operationType = "UPSERT",
                        payloadJson = org.json.JSONObject(taskPayload).toString(),
                        clientTransactionId = clientTransactionId,
                        originatingUserUid = updatedTask.originatingUserUid
                    )

                    repository.updateInventoryPriceAndTaskWithOutboxes(
                        item = updatedItem,
                        inventoryOutbox = inventoryOutbox,
                        task = updatedTask,
                        taskOutbox = taskOutbox
                    )

                    true to if (oldPrice == confirmedPrice) {
                        "Selling price confirmed and review date updated. Synchronization queued."
                    } else {
                        "Selling price updated. Inventory and task changes queued for synchronization."
                    }
                }
            } catch (error: Exception) {
                android.util.Log.e("PharmacyViewModel", "Price verification transaction failed", error)
                false to "Price verification failed: ${error.message ?: "unknown error"}"
            }

            // Compose callbacks and Toasts must always execute on Android's main thread,
            // outside the persistence exception boundary.
            withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                onFinished(outcome.first, outcome.second)
            }
        }
    }

    fun verifiablyCompleteOperationTask(
        task: OperationTask,
        notes: String,
        channel: String,
        patientName: String,
        countedQuantity: Int? = null,
        verificationBatchId: Int? = null,
        verificationBatchGlobalId: String? = null,
        verificationBatchCountsJson: String? = null,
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
            val latestTask = repository.getOperationTaskById(task.id)
            if (latestTask == null || latestTask.branchId.isBlank() || latestTask.branchId != getActiveBranchId()) {
                onFinished(false, "Cannot complete task: latest task record is missing or outside the active branch.")
                return@launch
            }
            if (latestTask.taskType == "LEGACY_UNRESOLVED" ||
                latestTask.resolveEffectiveState() == OperationTaskState.LEGACY_UNRESOLVED) {
                onFinished(false, "Cannot complete task: latest task requires branch migration first.")
                return@launch
            }
            if (latestTask.isCompleted) {
                onFinished(false, "Task has already been completed. Refresh before retrying.")
                return@launch
            }
            if (task.hasVerificationConflictWith(latestTask)) {
                onFinished(false, "This task was reassigned or its inventory target changed while the form was open. Reopen the task and verify the latest record.")
                return@launch
            }

            // Keep the persisted task as the source of truth for task identity and
            // assignment, while explicitly carrying the evidence entered in this form.
            // The form must not pass a copied task as the identity snapshot: doing so
            // makes an intentionally selected batch look like an external reassignment.
            val taskForCompletion = latestTask.withVerificationEvidence(
                verificationBatchId = verificationBatchId,
                verificationBatchGlobalId = verificationBatchGlobalId,
                verificationBatchCountsJson = verificationBatchCountsJson
            )
            val updaterName = _currentPharmacistName.value ?: "Staff Pharmacist"
            val now = System.currentTimeMillis()
            val verificationCount = countedQuantity
            val preReconciliationStock = if (taskForCompletion.isInventoryWorkflowTask && countedQuantity != null) {
                val linkedItem = taskForCompletion.inventoryItemGlobalId?.takeIf { it.isNotBlank() }?.let {
                    repository.getInventoryItemByGlobalIdAndBranch(it, taskForCompletion.branchId)
                } ?: taskForCompletion.inventoryItemId?.let { repository.pharmacyDao.getInventoryItemById(it) }
                val validItem = linkedItem?.takeIf { it.branchId == taskForCompletion.branchId }
                if (validItem == null) {
                    null
                } else if (!taskForCompletion.inventoryBatchGlobalId.isNullOrBlank() ||
                    (taskForCompletion.inventoryBatchId ?: 0) > 0
                ) {
                    repository.getBatchesForItemAndBranchDirect(validItem.id, validItem.branchId)
                        .firstOrNull { batch ->
                            if (!taskForCompletion.inventoryBatchGlobalId.isNullOrBlank()) {
                                batch.globalId == taskForCompletion.inventoryBatchGlobalId
                            } else {
                                batch.id == taskForCompletion.inventoryBatchId
                            }
                        }?.stockQuantity
                } else {
                    validItem.stockQuantity
                }
            } else null
            val updated = taskForCompletion.copy(
                isCompleted = true,
                verifiedBy = updaterName,
                verificationNotes = notes.trim(),
                verificationChannel = channel,
                verificationCustomerName = patientName.trim(),
                verifiedAt = now,
                verifiedCountedQuantity = verificationCount,
                verifiedSystemQuantity = preReconciliationStock,
                verifiedStockVariance = if (verificationCount != null && preReconciliationStock != null) verificationCount - preReconciliationStock else null
            )

            var taskCommittedInRecon = false
            // If the task is inventory-controlled, canonical inventory action/reconciliation MUST happen first and succeed!
            if (taskForCompletion.isInventoryWorkflowTask) {
                if (taskForCompletion.taskType == "QUARANTINE_ACTION") {
                    val userUid = getCurrentUserUid()
                    val targetItemId = taskForCompletion.inventoryItemId ?: 0
                    if (targetItemId <= 0) {
                        onFinished(false, "Task missing linked inventoryItemId.")
                        return@launch
                    }
                    try {
                        val success = repository.executeQuarantineTaskAuthoritativeTransaction(
                            taskId = taskForCompletion.id,
                            targetItemId = targetItemId,
                            branchId = taskForCompletion.branchId,
                            actorName = updaterName,
                            actorUid = userUid,
                            targetBatchId = taskForCompletion.inventoryBatchId,
                            targetBatchGlobalId = taskForCompletion.inventoryBatchGlobalId,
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
                    if (_activeHighlightTaskId.value == taskForCompletion.id.toLong()) {
                        _activeHighlightTaskId.value = null
                    }
                    onFinished(true, "Batch successfully moved to Quarantine and task completed.")
                    return@launch
                } else {
                    val reconResult = executeTaskInventoryReconciliation(taskForCompletion, countedQuantity, taskToUpdate = updated)
                    if (!reconResult.isSuccess) {
                        val err = reconResult.errorMessage ?: "Inventory reconciliation failed. Task not completed."
                        android.util.Log.e("PharmacyViewModel", "verifiablyCompleteOperationTask failed closed: $err")
                        onFinished(false, err)
                        return@launch
                    }
                    taskCommittedInRecon = true
                }
            }

            // 1. Instantly update Room database state and Outbox for the taskForCompletion ONLY after inventory mutation succeeds
            try {
                if (!taskCommittedInRecon) {
                    updateOperationTaskAndOutboxHelper(updated)
                }
                if (_activeHighlightTaskId.value == taskForCompletion.id.toLong()) {
                    _activeHighlightTaskId.value = null
                }

                // 2. Notify UI of success
                onFinished(true, "Task compliance check passed.")
            } catch (e: Throwable) {
                android.util.Log.e("PharmacyViewModel", "Error updating taskForCompletion outbox state", e)
                onFinished(false, "Error: ${e.message}")
            }

            // 3. Asynchronously sync taskForCompletion state to Firestore and log audit trail
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    val branchId = _currentPharmacistBranchId.value
                    if (!branchId.isNullOrBlank()) {
                        val map: Map<String, Any> = mapOf(
                            "id" to updated.id,
                            "taskGlobalId" to updated.taskGlobalId,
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
                            "verifiedCountedQuantity" to (updated.verifiedCountedQuantity ?: -1),
                            "verifiedSystemQuantity" to (updated.verifiedSystemQuantity ?: -1),
                            "verifiedStockVariance" to (updated.verifiedStockVariance ?: 0),
                            "verifiedBatchCountsJson" to (updated.verifiedBatchCountsJson ?: ""),
                            "verificationChannel" to (updated.verificationChannel ?: ""),
                            "verificationCustomerName" to (updated.verificationCustomerName ?: ""),
                            "verifiedAt" to (updated.verifiedAt ?: 0L),
                            "isApproved" to updated.isApproved,
                            "approvedBy" to (updated.approvedBy ?: ""),
                            "approvedAt" to (updated.approvedAt ?: 0L),
                            "approvalNotes" to (updated.approvalNotes ?: ""),
                            "inventoryItemId" to (updated.inventoryItemId ?: 0),
                            "inventoryItemGlobalId" to (updated.inventoryItemGlobalId ?: ""),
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
        if (task.isInventoryWorkflowTask && task.taskType != "QUARANTINE_ACTION" && task.verifiedCountedQuantity == null) {
            onFinished(false, "Cannot approve task: the verified physical count snapshot is missing. Return the task for re-verification.")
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
                val existing = repository.getOperationTaskById(task.id)
                    ?: run { onFinished(false, "Cannot approve task: latest task record not found."); return@launch }
                if (existing.branchId.isBlank() || existing.branchId != getActiveBranchId()) {
                    onFinished(false, "Cannot approve task: latest task record is outside the active branch."); return@launch
                }
                val latestState = existing.resolveEffectiveState()
                if (latestState == OperationTaskState.LEGACY_UNRESOLVED) {
                    onFinished(false, "Cannot approve task: legacy unresolved task requires migration."); return@launch
                }
                if (existing.isApproved && latestState == OperationTaskState.RESOLVED) {
                    onFinished(true, "Task is already approved."); return@launch
                }
                if (latestState != OperationTaskState.COMPLETED_PENDING_APPROVAL) {
                    onFinished(false, "Cannot approve task: latest task is no longer awaiting supervisor approval."); return@launch
                }
                if (existing.isInventoryWorkflowTask && existing.taskType != "QUARANTINE_ACTION" && existing.verifiedCountedQuantity == null) {
                    onFinished(false, "Cannot approve task: latest verified physical count snapshot is missing."); return@launch
                }
                if (existing.requiresVerification && (existing.verifiedBy.isNullOrBlank() || (existing.verifiedAt ?: 0L) <= 0L)) {
                    onFinished(false, "Cannot approve task: latest required verification evidence is missing."); return@launch
                }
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
        if (rejectionReason.trim().length < 8) {
            onFinished(false, "Cannot reject task: provide a meaningful correction reason of at least 8 characters.")
            return
        }
        val effectiveState = task.resolveEffectiveState()
        if (effectiveState == OperationTaskState.LEGACY_UNRESOLVED) {
            onFinished(false, "Cannot reject task: legacy unresolved task cannot be rejected. Failing closed.")
            return
        }
        viewModelScope.launch {
            val existing = repository.getOperationTaskById(task.id)
                ?: run { onFinished(false, "Cannot reject task: latest task record not found."); return@launch }
            if (existing.branchId.isBlank() || existing.branchId != getActiveBranchId()) {
                onFinished(false, "Cannot reject task: latest task record is outside the active branch.")
                return@launch
            }
            val effectiveState = existing.resolveEffectiveState()
            if (effectiveState != OperationTaskState.COMPLETED_PENDING_APPROVAL) {
                onFinished(false, "Cannot reject task: latest task is no longer awaiting supervisor approval.")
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

    fun claimOperationTask(task: OperationTask, staffName: String, onFinished: (Boolean) -> Unit = {}) {
        _claimingTaskIds.update { it + task.id }
        viewModelScope.launch {
            try {
                val activeBranch = getActiveBranchId()
                if (activeBranch.isBlank() || task.branchId.isBlank() || task.branchId != activeBranch) {
                    android.widget.Toast.makeText(getApplication(), "Cannot claim task: cross-branch or missing branch lineage. Failing closed.", android.widget.Toast.LENGTH_SHORT).show()
                    onFinished(false)
                    return@launch
                }
                if (staffName.isBlank()) {
                    android.widget.Toast.makeText(getApplication(), "Cannot claim task: staff name is required.", android.widget.Toast.LENGTH_SHORT).show()
                    onFinished(false)
                    return@launch
                }
                val existing = repository.getOperationTaskById(task.id) ?: task
                val effectiveState = existing.resolveEffectiveState()
                val isActuallyUnassigned = existing.assignedToUid.isNullOrBlank() &&
                    (existing.assignedToName.isNullOrBlank() ||
                        existing.assignedToName.equals("All Staff", ignoreCase = true) ||
                        existing.assignedToName.equals("Unassigned", ignoreCase = true))
                if (!isActuallyUnassigned || existing.isCompleted ||
                    effectiveState == OperationTaskState.COMPLETED_PENDING_APPROVAL ||
                    effectiveState == OperationTaskState.RESOLVED ||
                    effectiveState == OperationTaskState.LEGACY_UNRESOLVED
                ) {
                    android.widget.Toast.makeText(
                        getApplication(),
                        "Cannot claim task: it is no longer available to claim. Refresh the task and try again.",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                    onFinished(false)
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
                        "taskGlobalId" to updated.taskGlobalId,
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
                        "inventoryItemGlobalId" to (updated.inventoryItemGlobalId ?: ""),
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
                onFinished(true)
            } catch (e: Exception) {
                android.widget.Toast.makeText(getApplication(), "Error claiming task: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
                onFinished(false)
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
                val existing = repository.getOperationTaskById(task.id)
                    ?: run { onFinished(false, "Cannot reassign task: latest task record not found."); return@launch }
                if (existing.branchId.isBlank() || existing.branchId != getActiveBranchId()) {
                    onFinished(false, "Cannot reassign task: latest task record is outside the active branch."); return@launch
                }
                val latestState = existing.resolveEffectiveState()
                if (existing.isCompleted || latestState == OperationTaskState.RESOLVED ||
                    latestState == OperationTaskState.COMPLETED_PENDING_APPROVAL ||
                    latestState == OperationTaskState.LEGACY_UNRESOLVED) {
                    onFinished(false, "Cannot reassign task: latest task state is no longer reassignable."); return@launch
                }
                val updated = existing.copy(
                    assignedToName = newAssigneeName.trim(),
                    assignedToUid = newAssigneeUid.ifBlank { null }
                )
                updateOperationTaskAndOutboxHelper(updated)
                val previousOwner = existing.assignedToName?.takeIf { it.isNotBlank() } ?: "Unassigned"
                val previousUid = existing.assignedToUid?.takeIf { it.isNotBlank() } ?: "none"
                val nextUid = newAssigneeUid.trim().ifBlank { "manual-name" }
                logAuditTrail(
                    action = "REASSIGN_TASK",
                    details = "Task '${updated.title}' reassigned from $previousOwner (UID: $previousUid) to ${updated.assignedToName} (UID: $nextUid).",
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
        viewModelScope.launch {
            try {
                val existing = repository.getOperationTaskById(task.id)
                    ?: run { onFinished(false, "Cannot escalate task: latest task record not found."); return@launch }
                if (existing.branchId.isBlank() || existing.branchId != getActiveBranchId()) {
                    onFinished(false, "Cannot escalate task: latest task record is outside the active branch."); return@launch
                }
                val latestState = existing.resolveEffectiveState()
                if (existing.isCompleted || latestState == OperationTaskState.RESOLVED ||
                    latestState == OperationTaskState.COMPLETED_PENDING_APPROVAL ||
                    latestState == OperationTaskState.LEGACY_UNRESOLVED) {
                    onFinished(false, "Cannot escalate task: latest task state is no longer eligible."); return@launch
                }
                val latestUrgency = existing.urgency.uppercase()
                if (latestUrgency == "CRITICAL") {
                    onFinished(false, "Task is already at maximum urgency (Critical)."); return@launch
                }
                val latestNextUrgency = when (latestUrgency) {
                    "LOW" -> "Medium"
                    "MEDIUM", "NORMAL" -> "High"
                    "HIGH" -> "Critical"
                    else -> { onFinished(false, "Cannot escalate task: unsupported urgency."); return@launch }
                }
                val updated = existing.copy(urgency = latestNextUrgency)
                updateOperationTaskAndOutboxHelper(updated)
                logAuditTrail(
                    action = "ESCALATE_TASK",
                    details = "Task '${existing.title}' urgency escalated from ${existing.urgency} to $latestNextUrgency.",
                    affectedId = existing.id.toString()
                )
                onFinished(true, "Task urgency escalated to $latestNextUrgency.")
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

    private fun startAutomaticInventoryTaskDispatch() {
        // Inventory observation follows the active-branch StateFlow. Switching
        // branches cancels the previous branch's Room observers immediately.
        viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(1500)
            _currentPharmacistBranchId
                .map { it?.trim().orEmpty() }
                .distinctUntilChanged()
                .flatMapLatest { branchId ->
                    if (branchId.isBlank()) {
                        kotlinx.coroutines.flow.flowOf("")
                    } else {
                        combine(
                            repository.getInventoryForBranch(branchId),
                            repository.getInventoryBatchesForBranch(branchId)
                        ) { items, batches ->
                            // Content-derived fingerprint coalesces the multiple Room
                            // invalidations emitted by one atomic inventory operation.
                            buildString {
                                items.sortedBy { it.globalId.ifBlank { it.id.toString() } }.forEach {
                                    append(it.globalId).append(':').append(it.stockQuantity).append(':')
                                        .append(it.minRequiredStock).append(':').append(it.expiryDate).append('|')
                                }
                                batches.sortedBy { it.globalId }.forEach {
                                    append(it.globalId).append(':').append(it.stockQuantity).append(':')
                                        .append(it.expiryDate).append(':').append(it.status).append('|')
                                }
                            }
                        }
                            // Keep the fingerprint in the distinct key. Mapping every
                            // emission to branchId first would suppress all later stock
                            // changes for that branch after the initial emission.
                            .map { fingerprint -> branchId to fingerprint }
                            .debounce(1200)
                            .distinctUntilChanged()
                            .map { (observedBranchId, _) -> observedBranchId }
                    }
                }
                .collect { branchId ->
                    if (branchId.isBlank()) {
                        android.util.Log.w("PharmacyViewModel", "Automatic task dispatch waiting for an active branch.")
                    } else {
                        android.util.Log.i("PharmacyViewModel", "Inventory changed; reconciling automatic operational tasks for branch $branchId.")
                        dispatchAutomatedVerificationTasks()
                    }
                }
        }

        // Independent foreground safety sweep. Resolve the branch on every pass
        // instead of retaining the branch that happened to be active at startup.
        viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(1500)
            while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                if (getActiveBranchId().isNotBlank()) {
                    dispatchAutomatedVerificationTasks()
                }
                kotlinx.coroutines.delay(15L * 60L * 1000L)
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
            val taskCreationJobs = mutableListOf<kotlinx.coroutines.Job>()

            // 0. Independent selling-price verification. This clock is updated only
            // by a successful price confirmation, never by stock reconciliation.
            // Cap each sweep to avoid flooding a branch with a first-run backlog.
            val priceReviewCandidates = items
                .filter { item ->
                    activeBranch.isNotBlank() && item.branchId == activeBranch &&
                    (item.stockQuantity > 0 || item.totalSoldQuantity > 0 || item.lastSoldDate > 0L) &&
                    com.example.util.InventoryPriceReviewPolicy.isReviewDue(
                        lastVerifiedAt = item.lastPriceVerifiedAt,
                        now = now,
                        reviewIntervalDays = item.priceReviewIntervalDays.toLong()
                    ) && activeTasks.none { task ->
                        task.taskType == "PRICE_VERIFICATION" &&
                            task.inventoryItemGlobalId == item.globalId &&
                            task.branchId == activeBranch
                    }
                }
                .sortedWith(
                    compareByDescending<com.example.data.InventoryItem> { it.stockQuantity > 0 }
                        .thenByDescending { it.totalSoldQuantity }
                        .thenBy { it.name }
                )
                .take(5)

            for (item in priceReviewCandidates) {
                val variant = listOfNotNull(
                    item.dosage.ifBlank { null },
                    item.unitForm.ifBlank { null }
                ).joinToString(" • ").let { if (it.isBlank()) "" else " ($it)" }
                taskCreationJobs += addOperationTask(
                    title = "Price Verification: ${item.name}$variant",
                    description = "Confirm the current selling price for ${item.name}$variant. Recorded price: ₦${String.format(java.util.Locale.US, "%,.2f", item.price)}. Check the actual branch selling price. If it has changed, enter and save the new price; if unchanged, explicitly confirm it. Stock verification is a separate task.",
                    urgency = "Medium",
                    category = "Price Review",
                    assignedToName = null,
                    inventoryItemId = item.id,
                    taskType = "PRICE_VERIFICATION",
                    dueTimestamp = now + (7L * 24 * 60 * 60 * 1000L)
                )
                dispatchedCount++
            }

            // 1. Replenishment decisions are separate from physical stock verification.
            // A restock task is an operational prompt only; it never creates a purchase order.
            if (activeBranch.isNotBlank()) {
                var decisionTasksQueued = 0
                for (item in items.filter { it.branchId == activeBranch }) {
                    val itemBatches = repository.getBatchesForItemAndBranchDirect(item.id, activeBranch)
                    val hasBatchRecords = itemBatches.isNotEmpty()
                    val saleableBatchQuantity = itemBatches
                        .filter {
                            it.status == com.example.data.BatchStatus.ACTIVE &&
                                com.example.data.InventoryExpiryRules.isSaleable(it.expiryDate, now)
                        }
                        .sumOf { it.stockQuantity.coerceAtLeast(0) }
                    val hasDepletedBatchHistory = itemBatches.any {
                        it.status == com.example.data.BatchStatus.DEPLETED
                    }
                    val hasStockHistory = item.stockQuantity > 0 || item.totalSoldQuantity > 0 || hasBatchRecords
                    val decision = com.example.util.InventoryReplenishmentPolicy.decide(
                        intent = item.replenishmentIntent,
                        stockQuantity = item.stockQuantity,
                        minRequiredStock = item.minRequiredStock,
                        hasStockHistory = hasStockHistory,
                        hasBatchRecords = hasBatchRecords,
                        saleableBatchQuantity = saleableBatchQuantity,
                        hasDepletedBatchHistory = hasDepletedBatchHistory || item.totalSoldQuantity > 0
                    )
                    // A completed receipt/reconciliation closes the outstanding restock
                    // action once saleable stock is safely above the branch minimum.
                    activeTasks.filter { task ->
                        val sameItem = task.inventoryItemGlobalId == item.globalId ||
                            (task.inventoryItemGlobalId.isNullOrBlank() && task.inventoryItemId == item.id)
                        val noLongerApplicable = when (task.taskType) {
                            "RESTOCK" -> decision != com.example.util.InventoryReplenishmentPolicy.Decision.RESTOCK_ELIGIBLE
                            "RESTOCK_DECISION" -> decision != com.example.util.InventoryReplenishmentPolicy.Decision.NEEDS_DECISION
                            else -> false
                        }
                        task.branchId == activeBranch && sameItem && noLongerApplicable
                    }.forEach { task ->
                        updateOperationTaskAndOutboxHelper(
                            task.copy(
                                isCompleted = true,
                                verifiedBy = "Inventory Dispatcher",
                                verificationNotes = when (decision) {
                                    com.example.util.InventoryReplenishmentPolicy.Decision.EXCLUDED ->
                                        "Automatically closed because this item is excluded from replenishment."
                                    com.example.util.InventoryReplenishmentPolicy.Decision.RESTOCK_ELIGIBLE ->
                                        "The item now has stocking history; its replenishment action supersedes the earlier decision prompt."
                                    else ->
                                        "Automatically closed because saleable stock is no longer below the branch minimum."
                                },
                                verificationChannel = "Inventory replenishment reconciliation",
                                verifiedAt = now
                            )
                        )
                    }
                    if (decision == com.example.util.InventoryReplenishmentPolicy.Decision.NOT_DUE ||
                        decision == com.example.util.InventoryReplenishmentPolicy.Decision.EXCLUDED
                    ) continue

                    val taskType = when (decision) {
                        com.example.util.InventoryReplenishmentPolicy.Decision.RESTOCK_ELIGIBLE -> "RESTOCK"
                        com.example.util.InventoryReplenishmentPolicy.Decision.NEEDS_DECISION -> "RESTOCK_DECISION"
                        else -> continue
                    }
                    if (taskType == "RESTOCK_DECISION" && decisionTasksQueued >= 5) continue
                    val itemGlobalId = item.globalId
                    val duplicate = currentTasks.any { task ->
                        task.branchId == activeBranch &&
                            (task.inventoryItemGlobalId == itemGlobalId ||
                                (task.inventoryItemGlobalId.isNullOrBlank() && task.inventoryItemId == item.id)) &&
                            task.taskType == taskType &&
                            (!task.isCompleted || (task.verifiedAt ?: task.createdAt) >= cutoff7Days)
                    }
                    if (duplicate) continue

                    val variant = listOfNotNull(
                        item.dosage.ifBlank { null },
                        item.unitForm.ifBlank { null }
                    ).joinToString(" • ").let { if (it.isBlank()) "" else " ($it)" }
                    val isDecision = taskType == "RESTOCK_DECISION"
                    taskCreationJobs += addOperationTask(
                        title = if (isDecision) "Replenishment decision: ${item.name}$variant" else "Restock: ${item.name}$variant",
                        description = if (isDecision) {
                            "This catalogue item has no confirmed stocking history and is at or below its minimum stock level. Decide whether this branch should actively replenish it, exclude it from restocking, or treat it as seasonal. No purchase order will be created automatically."
                        } else {
                            "Restock required for ${item.name}$variant. Current saleable stock: ${if (hasBatchRecords) saleableBatchQuantity else item.stockQuantity.coerceAtLeast(0)}; minimum: ${item.minRequiredStock}. Arrange replenishment through the branch's normal procurement process. Receiving stock will update the shortage."
                        },
                        urgency = if (decision == com.example.util.InventoryReplenishmentPolicy.Decision.RESTOCK_ELIGIBLE &&
                            saleableBatchQuantity == 0 && (hasBatchRecords || item.stockQuantity <= 0)
                        ) "High" else "Medium",
                        category = "Procurement",
                        assignedToName = null,
                        inventoryItemId = item.id,
                        taskType = taskType,
                        dueTimestamp = now + (if (isDecision) 7L else 3L) * 24L * 60L * 60L * 1000L
                    )
                    dispatchedCount++
                    if (isDecision) decisionTasksQueued++
                }
            }

            // 1. Low stock automatic verification tasks (with 7-day grace window check).
            // Zero-stock catalogue membership without physical batch stock is valid and
            // must not generate a shelf-count task before the first goods receipt.
            for (item in items.filter { it.stockQuantity <= it.minRequiredStock }) {
                val itemBatches = repository.getBatchesForItemAndBranchDirect(item.id, item.branchId)
                val hasPhysicalBatchStock = itemBatches.any {
                    it.status == com.example.data.BatchStatus.ACTIVE && it.stockQuantity > 0
                }
                if (!shouldCreatePhysicalLowStockVerification(item.stockQuantity, hasPhysicalBatchStock)) continue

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
                    taskCreationJobs += addOperationTask(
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

                    taskCreationJobs += addOperationTask(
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
                                "taskGlobalId" to updatedTask.taskGlobalId,
                                "title" to updatedTask.title,
                                "description" to updatedTask.description,
                                "branchId" to branchId,
                                "inventoryItemId" to (updatedTask.inventoryItemId ?: 0),
                                "inventoryItemGlobalId" to (updatedTask.inventoryItemGlobalId ?: ""),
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
                        taskCreationJobs += addOperationTask(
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
            // The callback is a completion signal, so wait for every task write/outbox
            // operation started by this sweep before exposing the final task list.
            taskCreationJobs.forEach { it.join() }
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
            if (existing.taskGlobalId.isBlank()) {
                android.util.Log.w(
                    "PharmacyViewModel",
                    "Cannot delete task ${task.id}: stable task identity is missing; refusing numeric-ID remote deletion."
                )
                return@launch
            }
            val deletePayload = mapOf(
                "id" to existing.id,
                "taskGlobalId" to existing.taskGlobalId,
                "branchId" to existing.branchId,
                "originatingUserUid" to existing.originatingUserUid
            )
            val outbox = com.example.data.sync.SyncOutboxRecord(
                branchId = task.branchId,
                entityType = "TASK",
                entityId = task.id.toString(),
                operationType = "DELETE",
                payloadJson = org.json.JSONObject(deletePayload).toString(),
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
        // Inventory workflow completion requires physical evidence. A task cannot become
        // COMPLETED_PENDING_APPROVAL merely because compliance notes were entered.
        // The authoritative inventory reconciliation must receive the physical counted
        // quantity before the task lifecycle can advance.
        if (task.isInventoryWorkflowTask && task.taskType != "QUARANTINE_ACTION" && countedQuantity == null) {
            val msg = "Inventory workflow task " + task.id + " requires an authoritative physical counted quantity before completion. Task remains incomplete."
            android.util.Log.w("PharmacyViewModel", msg)
            return com.example.ui.components.operations.TaskInventoryReconciliationResult(false, msg)
        }

        // Direct fail-closed check: task must have an authoritative inventoryItemId and not be unresolved
        val targetItemId = task.inventoryItemId
        val stableInventoryId = task.inventoryItemGlobalId?.takeIf { it.isNotBlank() }
        if ((targetItemId == null && stableInventoryId.isNullOrBlank()) || task.taskType == "LEGACY_UNRESOLVED") {
            val msg = "Task ${task.id} is not an authoritative inventory-linked task (inventoryItemId=${targetItemId ?: "null"}, inventoryItemGlobalId=${stableInventoryId ?: "null"}, taskType=${task.taskType}). Failing closed without inventory mutation."
            android.util.Log.w("PharmacyViewModel", msg)
            return com.example.ui.components.operations.TaskInventoryReconciliationResult(false, msg)
        }

        val stableIdentityCount = if (!stableInventoryId.isNullOrBlank()) {
            repository.pharmacyDao.getInventoryItemCountByGlobalIdAndBranch(stableInventoryId, task.branchId)
        } else 0
        if (!stableInventoryId.isNullOrBlank() && stableIdentityCount != 1) {
            val reason = if (stableIdentityCount == 0) "is not available" else "matches $stableIdentityCount inventory rows"
            val msg = "Inventory reconciliation failed: stable inventory item '$stableInventoryId' $reason in branch '${task.branchId}'. Resolve the duplicate or sync the correct inventory record before retrying. No stock was changed."
            android.util.Log.e("PharmacyViewModel", msg)
            return com.example.ui.components.operations.TaskInventoryReconciliationResult(false, msg)
        }
        val itemByStableId = stableInventoryId?.let {
            repository.getInventoryItemByGlobalIdAndBranch(it, task.branchId)
        }
        // inventoryItemId is a local Room key here, so read the local row first and
        // validate its branch below. A branch-scoped lookup would hide a cross-branch
        // mismatch as "missing item" instead of reporting the actual lineage breach.
        val itemByLocalId = targetItemId?.let { repository.pharmacyDao.getInventoryItemById(it) }
        if (itemByStableId != null && itemByLocalId != null && itemByStableId.id != itemByLocalId.id) {
            val msg = "Inventory reconciliation failed: task ${task.id} has conflicting inventory identities (local ID $targetItemId, stable ID '$stableInventoryId'). No stock was changed."
            android.util.Log.e("PharmacyViewModel", msg)
            return com.example.ui.components.operations.TaskInventoryReconciliationResult(false, msg)
        }
        val item = itemByStableId ?: itemByLocalId
        if (item == null) {
            val msg = "Inventory reconciliation failed: item $targetItemId is not present in branch '${task.branchId}'. Sync or repair the task's inventory link before retrying. No stock was changed."
            android.util.Log.e("PharmacyViewModel", msg)
            return com.example.ui.components.operations.TaskInventoryReconciliationResult(false, msg)
        }

        // Legacy low-stock tasks without a stable identity may use their local Room ID
        // only when the task's own item reference and medicine identity agree with the row.
        // This prevents a coincidentally reused numeric ID from reconciling another medicine.
        val isLowStockIdentityTask =
            task.taskType == "LOW_STOCK_VERIFICATION" ||
                task.title.contains("low stock", ignoreCase = true) ||
                task.title.contains("inventory verification", ignoreCase = true)
        if (stableInventoryId.isNullOrBlank() && isLowStockIdentityTask) {
            val taskText = "${task.title} ${task.description}"
            val referencedItemIds = Regex(
                """\[Item\s*#\s*(\d+)\]|\[Item ID:\s*(\d+)\]""",
                RegexOption.IGNORE_CASE
            ).findAll(taskText).mapNotNull { match ->
                (match.groupValues[1].ifBlank { match.groupValues[2] }).toIntOrNull()
            }.toList()
            val nameMatches = item.name.isNotBlank() && taskText.contains(item.name, ignoreCase = true)
            val dosageMatches = item.dosage.isBlank() || taskText.contains(item.dosage, ignoreCase = true)
            val identityMatches = referencedItemIds.isNotEmpty() &&
                referencedItemIds.all { it == item.id } && nameMatches && dosageMatches
            if (!identityMatches) {
                val msg = "Inventory reconciliation failed: legacy task ${task.id} has no stable inventory identity and its item reference does not safely match '${item.name}' (local ID ${item.id}). Repair the task link before retrying. No stock was changed."
                android.util.Log.e("PharmacyViewModel", msg)
                return com.example.ui.components.operations.TaskInventoryReconciliationResult(false, msg)
            }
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
            val batches = repository.getBatchesForItemAndBranchDirect(item.id, item.branchId)
            val activeBatches = batches.filter { it.status == com.example.data.BatchStatus.ACTIVE }

            // A task explicitly linked to a batch must never silently fall back to a
            // different batch (or to a product-total no-op) when that target is missing.
            val requestedBatch = when {
                !task.inventoryBatchGlobalId.isNullOrBlank() ->
                    activeBatches.firstOrNull { it.globalId == task.inventoryBatchGlobalId }
                task.inventoryBatchId != null && task.inventoryBatchId > 0 ->
                    activeBatches.firstOrNull { it.id == task.inventoryBatchId }
                else -> null
            }
            if ((!task.inventoryBatchGlobalId.isNullOrBlank() || (task.inventoryBatchId ?: 0) > 0) && requestedBatch == null) {
                val msg = "Inventory reconciliation failed: the task's selected batch is no longer active or does not belong to the linked item and branch. Refresh the task and verify the correct batch. No stock was changed."
                android.util.Log.e("PharmacyViewModel", msg)
                return com.example.ui.components.operations.TaskInventoryReconciliationResult(false, msg)
            }

            // A batch-specific physical count is compared with that batch's own
            // recorded quantity; product-level and multi-batch counts use item total.
            val delta = countedQuantity - (requestedBatch?.stockQuantity ?: item.stockQuantity)
            val currentBranchName = _currentPharmacistBranchName.value ?: "Careflux"
            val itemBranchId = item.branchId
            val itemUserUid = item.originatingUserUid


            val countableBatches = activeBatches.filter {
                com.example.data.InventoryExpiryRules.isSaleable(it.expiryDate, now)
            }
            val batchSnapshotJson = taskToUpdate?.verifiedBatchCountsJson
                ?.takeIf { it.isNotBlank() }
                ?: task.verifiedBatchCountsJson?.takeIf { it.isNotBlank() }

            if (task.taskType == "CYCLE_COUNT" &&
                task.inventoryBatchId == null &&
                task.inventoryBatchGlobalId.isNullOrBlank() &&
                countableBatches.size > 1
            ) {
                if (batchSnapshotJson.isNullOrBlank()) {
                    return com.example.ui.components.operations.TaskInventoryReconciliationResult(
                        false,
                        "A physical count is required for every active saleable batch. No stock was changed."
                    )
                }

                val snapshotRows = try {
                    val array = org.json.JSONArray(batchSnapshotJson)
                    (0 until array.length()).map { index ->
                        val row = array.getJSONObject(index)
                        val globalId = row.getString("batchGlobalId").trim()
                        if (globalId.isBlank()) throw IllegalArgumentException("Batch count is missing its stable batch identity.")
                        Triple(globalId, row.getInt("recordedQuantity"), row.getInt("countedQuantity"))
                    }
                } catch (e: Exception) {
                    return com.example.ui.components.operations.TaskInventoryReconciliationResult(
                        false,
                        "Batch count evidence is invalid. Reopen the task and recount each batch."
                    )
                }

                val snapshotByGlobalId = snapshotRows.associate { it.first to (it.second to it.third) }
                if (snapshotRows.size != countableBatches.size ||
                    snapshotByGlobalId.size != snapshotRows.size ||
                    snapshotByGlobalId.keys != countableBatches.map { it.globalId }.toSet()
                ) {
                    return com.example.ui.components.operations.TaskInventoryReconciliationResult(
                        false,
                        "The batch count list is incomplete or contains duplicate/unknown batches. No stock was changed."
                    )
                }

                val authoritativeBatchTotal = countableBatches.sumOf { it.stockQuantity }
                if (authoritativeBatchTotal != item.stockQuantity) {
                    return com.example.ui.components.operations.TaskInventoryReconciliationResult(
                        false,
                        "Inventory integrity check failed: product stock (${item.stockQuantity}) does not match active saleable batch stock ($authoritativeBatchTotal). Resolve the existing discrepancy before counting."
                    )
                }

                val updatedBatches = mutableListOf<com.example.data.InventoryBatch>()
                val expectedBatchStocks = mutableMapOf<String, Int>()
                val batchAuditLines = mutableListOf<String>()
                for (batch in countableBatches) {
                    if (batch.globalId.isBlank()) {
                        return com.example.ui.components.operations.TaskInventoryReconciliationResult(
                            false,
                            "Batch ${batch.batchNumber} has no stable identity. Repair batch identity before reconciliation."
                        )
                    }
                    val (recordedQuantity, physicalQuantity) = snapshotByGlobalId[batch.globalId]!!
                    if (recordedQuantity != batch.stockQuantity) {
                        return com.example.ui.components.operations.TaskInventoryReconciliationResult(
                            false,
                            "Batch ${batch.batchNumber} changed after the count screen loaded. Refresh the task and recount."
                        )
                    }
                    if (physicalQuantity < 0) {
                        return com.example.ui.components.operations.TaskInventoryReconciliationResult(
                            false,
                            "Physical quantity for batch ${batch.batchNumber} cannot be negative."
                        )
                    }
                    expectedBatchStocks[batch.globalId] = recordedQuantity
                    updatedBatches.add(batch.copy(stockQuantity = physicalQuantity))
                    batchAuditLines.add("${batch.batchNumber}: $recordedQuantity -> $physicalQuantity")
                }

                val physicalTotal = updatedBatches.sumOf { it.stockQuantity }
                if (physicalTotal != countedQuantity) {
                    return com.example.ui.components.operations.TaskInventoryReconciliationResult(
                        false,
                        "The submitted product total does not match the sum of its batch counts. Recheck the entries."
                    )
                }

                val updated = item.copy(stockQuantity = physicalTotal, lastReconciledAt = taskTime, lastUpdated = now)
                val grossBatchAdjustment = updatedBatches.sumOf { batch ->
                    kotlin.math.abs(batch.stockQuantity - expectedBatchStocks[batch.globalId]!!)
                }
                val ledgerEntry = com.example.data.InventoryLedgerEntry(
                    inventoryItemId = item.id,
                    itemName = item.name,
                    batchNumber = "MULTI_BATCH",
                    transactionType = "RECONCILIATION_ADJUSTMENT",
                    debitAccount = if (delta >= 0) "BRANCH:$currentBranchName" else "EXPENSE:TaskReconciliation",
                    creditAccount = if (delta >= 0) "SYSTEM:PhysicalCountReconciliation" else "BRANCH:$currentBranchName",
                    quantity = grossBatchAdjustment,
                    unitPrice = item.price,
                    totalValue = grossBatchAdjustment * item.price,
                    referenceId = reconRefId,
                    actorName = task.verifiedBy ?: "Pharmacist",
                    notes = "Multi-batch physical cycle count. Product total: ${item.stockQuantity} -> $physicalTotal (net variance $delta; gross batch adjustment $grossBatchAdjustment). " + batchAuditLines.joinToString("; "),
                    timestamp = now,
                    branchId = itemBranchId
                )
                val inventoryPayload = mapOf(
                    "id" to updated.id, "name" to updated.name, "dosage" to updated.dosage,
                    "stockQuantity" to updated.stockQuantity, "minRequiredStock" to updated.minRequiredStock,
                    "category" to updated.category, "price" to updated.price, "expiryDate" to updated.expiryDate,
                    "batchNumber" to updated.batchNumber, "supplier" to updated.supplier, "unitForm" to updated.unitForm,
                    "lastSoldDate" to updated.lastSoldDate, "totalSoldQuantity" to updated.totalSoldQuantity,
                    "brand" to updated.brand, "salesStrategy" to updated.salesStrategy, "lastUpdated" to updated.lastUpdated,
                    "lastReconciledAt" to updated.lastReconciledAt, "branchId" to itemBranchId,
                    "originatingUserUid" to itemUserUid, "imageUri" to (updated.imageUri ?: "")
                )
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = itemBranchId, entityType = "INVENTORY", entityId = updated.id.toString(),
                    operationType = "UPSERT", payloadJson = org.json.JSONObject(inventoryPayload).toString(),
                    originatingUserUid = itemUserUid, clientTransactionId = reconRefId
                )
                val taskOutboxRecord = taskToUpdate?.let { verifiedTask ->
                    val taskPayload = mapOf(
                        "id" to verifiedTask.id, "taskGlobalId" to verifiedTask.taskGlobalId,
                        "title" to verifiedTask.title, "description" to verifiedTask.description,
                        "urgency" to verifiedTask.urgency, "category" to verifiedTask.category,
                        "isCompleted" to true, "createdAt" to verifiedTask.createdAt,
                        "branchId" to verifiedTask.branchId,
                        "originatingUserUid" to verifiedTask.originatingUserUid,
                        "assignedToName" to (verifiedTask.assignedToName ?: ""),
                        "assignedToUid" to (verifiedTask.assignedToUid ?: ""),
                        "inventoryItemId" to (verifiedTask.inventoryItemId ?: 0),
                        "inventoryItemGlobalId" to (verifiedTask.inventoryItemGlobalId ?: ""),
                        "taskType" to (verifiedTask.taskType ?: ""),
                        "dueTimestamp" to (verifiedTask.dueTimestamp ?: 0L),
                        "inventoryBatchId" to (verifiedTask.inventoryBatchId ?: 0),
                        "inventoryBatchGlobalId" to (verifiedTask.inventoryBatchGlobalId ?: ""),
                        "patientGlobalId" to (verifiedTask.patientGlobalId ?: ""),
                        "verifiedBy" to (verifiedTask.verifiedBy ?: ""),
                        "verifiedAt" to (verifiedTask.verifiedAt ?: now),
                        "verificationNotes" to (verifiedTask.verificationNotes ?: ""),
                        "verificationChannel" to (verifiedTask.verificationChannel ?: ""),
                        "verificationCustomerName" to (verifiedTask.verificationCustomerName ?: ""),
                        "verifiedCountedQuantity" to (verifiedTask.verifiedCountedQuantity ?: -1),
                        "verifiedSystemQuantity" to (verifiedTask.verifiedSystemQuantity ?: -1),
                        "verifiedStockVariance" to (verifiedTask.verifiedStockVariance ?: 0),
                        "verifiedBatchCountsJson" to (verifiedTask.verifiedBatchCountsJson ?: ""),
                        "isApproved" to verifiedTask.isApproved,
                        "approvedBy" to (verifiedTask.approvedBy ?: ""),
                        "approvedAt" to (verifiedTask.approvedAt ?: 0L),
                        "approvalNotes" to (verifiedTask.approvalNotes ?: "")
                    )
                    com.example.data.sync.SyncOutboxRecord(
                        branchId = verifiedTask.branchId, entityType = "TASK",
                        entityId = verifiedTask.id.toString(), operationType = "UPSERT",
                        payloadJson = org.json.JSONObject(taskPayload).toString(),
                        originatingUserUid = verifiedTask.originatingUserUid,
                        clientTransactionId = "${reconRefId}_TASK"
                    )
                }

                repository.executeInventoryBatchMutationTransaction(
                    updatedItem = updated, updatedBatches = updatedBatches,
                    ledgerEntry = ledgerEntry, outboxRecord = outboxRecord,
                    taskToUpdate = taskToUpdate, taskOutboxRecord = taskOutboxRecord,
                    expectedBatchStocks = expectedBatchStocks
                )
            } else {
            // The batch global ID is device-independent; the numeric batch ID is only a local Room key.
            // Prefer the stable ID across devices and use the numeric ID only for legacy tasks.
            val targetBatch: com.example.data.InventoryBatch? = when {
                !task.inventoryBatchGlobalId.isNullOrBlank() -> activeBatches.find { it.globalId == task.inventoryBatchGlobalId }
                task.inventoryBatchId != null && task.inventoryBatchId > 0 -> activeBatches.find { it.id == task.inventoryBatchId }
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
                        "taskGlobalId" to taskToUpdate.taskGlobalId,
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
                        "inventoryItemGlobalId" to (taskToUpdate.inventoryItemGlobalId ?: ""),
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
            }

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
                                inventoryItemGlobalId = item.globalId.takeIf { it.isNotBlank() },
                                taskType = inferredType,
                                dueTimestamp = inferredDue
                            )
                            if (updated.branchId.isNotBlank() && updated.originatingUserUid.isNotBlank()) {
                                // Persist the repaired stable identity to Firestore through the durable outbox.
                                updateOperationTaskAndOutboxHelper(updated)
                            } else {
                                repository.updateOperationTask(updated)
                            }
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

            val workManager = androidx.work.WorkManager.getInstance(getApplication())
            val uniqueWorkName = com.example.work.CloudSyncScheduler.IMMEDIATE_WORK_NAME

            // KEEP is intentional: if a sync is already queued/running, tapping
            // "Sync Now" should observe that existing run rather than cancel and
            // replace an in-flight synchronization.
            com.example.work.CloudSyncScheduler.enqueueImmediate(getApplication())

            // The previous implementation marked the UI Synced immediately after
            // a best-effort device-config ping, before CloudSyncWorker had actually
            // completed. That made "Sync Now" appear to do nothing and could show
            // Synced while durable outbox work was still pending/failed.
            viewModelScope.launch {
                try {
                    while (currentCoroutineContext().isActive) {
                        val workInfos = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            workManager.getWorkInfosForUniqueWork(uniqueWorkName).get()
                        }
                        val workInfo = workInfos.firstOrNull()

                        when (workInfo?.state) {
                            androidx.work.WorkInfo.State.SUCCEEDED -> {
                                _syncState.value = SyncState.Synced
                                _lastSyncedTime.value = System.currentTimeMillis()
                                break
                            }
                            androidx.work.WorkInfo.State.FAILED -> {
                                _syncState.value = SyncState.Error(
                                    workInfo.outputData.getString("error")
                                        ?: "Synchronization failed. Please retry."
                                )
                                break
                            }
                            androidx.work.WorkInfo.State.CANCELLED -> {
                                _syncState.value = SyncState.Error(
                                    "Synchronization was cancelled. Please retry."
                                )
                                break
                            }
                            androidx.work.WorkInfo.State.RUNNING -> {
                                _syncState.value = SyncState.Syncing
                                kotlinx.coroutines.delay(250L)
                            }
                            androidx.work.WorkInfo.State.ENQUEUED,
                            androidx.work.WorkInfo.State.BLOCKED -> {
                                if (workInfo.runAttemptCount > 0) {
                                    _syncState.value = SyncState.Error(
                                        "Synchronization is waiting to retry. Local changes remain queued and will retry automatically."
                                    )
                                    break
                                }
                                kotlinx.coroutines.delay(250L)
                            }
                            null -> {
                                kotlinx.coroutines.delay(250L)
                            }
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.w(
                        "PharmacyViewModel",
                        "Unable to observe immediate sync work: ${e.localizedMessage}"
                    )
                    _syncState.value = SyncState.Error(
                        e.localizedMessage ?: "Unable to observe synchronization."
                    )
                }
            }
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
                    val clientTransactionId = "CUSTOMER_IMPORT_${java.util.UUID.randomUUID()}"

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
                        originatingUserUid = userUid,
                        clientTransactionId = clientTransactionId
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
                        "originatingUserUid" to userUid,
                        "clientTransactionId" to clientTransactionId
                    )
                    val custOutbox = com.example.data.sync.SyncOutboxRecord(
                        branchId = activeBranch,
                        entityType = "CUSTOMER",
                        entityId = "0",
                        operationType = "UPSERT",
                        payloadJson = org.json.JSONObject(custMap).toString(),
                        clientTransactionId = clientTransactionId,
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
                val clientTransactionId = "CUSTOMER_${java.util.UUID.randomUUID()}"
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
                    originatingUserUid = userUid,
                    clientTransactionId = clientTransactionId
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
                    "originatingUserUid" to newCust.originatingUserUid,
                    "clientTransactionId" to clientTransactionId
                )
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = newCust.branchId,
                    entityType = "CUSTOMER",
                    entityId = "0",
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(custMap).toString(),
                    clientTransactionId = clientTransactionId,
                    originatingUserUid = newCust.originatingUserUid
                )
                val insertedId = repository.executeCustomerUpsertTransaction(
                    customer = newCust,
                    branchId = activeBranch,
                    userUid = userUid,
                    clientTransactionId = clientTransactionId,
                    outboxRecord = outboxRecord
                )
                val finalCust = newCust.copy(id = insertedId.toInt())
                _patientMutationState.value = PatientMutationState.Success("Patient registered successfully.")
                onComplete?.invoke(true, "Patient registered successfully.")

                parseCustomerNotesForAlerts(finalCust)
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
                    payloadJson = org.json.JSONObject()
                        .put("id", customer.id)
                        .put("globalId", customer.globalId)
                        .put("branchId", customer.branchId)
                        .put("originatingUserUid", customer.originatingUserUid)
                        .put("remoteDocumentId", "${customer.branchId}_${customer.id}")
                        .toString(),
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
                val clientTransactionId = "CUSTOMER_MEDICATION_" + java.util.UUID.randomUUID()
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
                    originatingUserUid = userUid,
                    clientTransactionId = clientTransactionId
                )
                val medMap = mapOf(
                    "id" to 0,
                    "globalId" to med.globalId,
                    "customerId" to med.customerId,
                    "inventoryItemId" to med.inventoryItemId,
                    "medicationName" to med.medicationName,
                    "customDosage" to med.customDosage,
                    "cost" to med.cost,
                    "cycleDays" to med.cycleDays,
                    "nextRefillDate" to med.nextRefillDate,
                    "branchId" to medBranchId,
                    "originatingUserUid" to userUid,
                    "clientTransactionId" to clientTransactionId,
                    "version" to med.version
                )
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = medBranchId,
                    entityType = "CUSTOMER_MEDICATION",
                    entityId = med.globalId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(medMap).toString(),
                    clientTransactionId = clientTransactionId,
                    originatingUserUid = userUid
                )
                repository.executeCustomerMedicationUpsertTransaction(
                    medication = med,
                    branchId = medBranchId,
                    userUid = userUid,
                    clientTransactionId = clientTransactionId,
                    outboxRecord = outboxRecord
                )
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
                val mutationTransactionId = "CUSTOMER_MEDICATION_UPDATE_" + java.util.UUID.randomUUID()
                val medMap = mapOf(
                    "id" to med.id,
                    "globalId" to med.globalId,
                    "clientTransactionId" to med.clientTransactionId,
                    "customerId" to med.customerId,
                    "customerGlobalId" to med.customerGlobalId,
                    "inventoryItemId" to med.inventoryItemId,
                    "canonicalProductId" to med.canonicalProductId,
                    "medicationName" to med.medicationName,
                    "customDosage" to med.customDosage,
                    "cost" to med.cost,
                    "cycleDays" to med.cycleDays,
                    "nextRefillDate" to med.nextRefillDate,
                    "dateAdded" to med.dateAdded,
                    "branchId" to medBranchId,
                    "originatingUserUid" to userUid,
                    "version" to med.version
                )
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = medBranchId,
                    entityType = "CUSTOMER_MEDICATION",
                    entityId = med.globalId,
                    operationType = "UPSERT",
                    payloadJson = org.json.JSONObject(medMap).toString(),
                    clientTransactionId = mutationTransactionId,
                    originatingUserUid = userUid
                )
                repository.updateCustomerMedicationAndOutbox(med, outboxRecord)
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
                val deleteTransactionId = "CUSTOMER_MEDICATION_DELETE_" + java.util.UUID.randomUUID()
                val deletePayload = org.json.JSONObject()
                    .put("globalId", med.globalId)
                    .put("customerGlobalId", med.customerGlobalId)
                    .put("branchId", med.branchId)
                    .put("originatingUserUid", med.originatingUserUid)
                    .toString()
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = med.branchId,
                    entityType = "CUSTOMER_MEDICATION",
                    entityId = med.globalId,
                    operationType = "DELETE",
                    payloadJson = deletePayload,
                    clientTransactionId = deleteTransactionId,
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
                        templateReference = if (obj.has("templateReference")) obj.optString("templateReference").takeIf { it.isNotBlank() } else null,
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
                    draft.templateReference?.let { put("templateReference", it) }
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

    private val closedLoopEngagementStatuses = setOf(
        "IDENTIFIED", "STAGED", "AWAITING_APPROVAL", "APPROVED", "QUEUED",
        "CONTACTED", "DELIVERED", "RESPONDED", "RESOLVED", "RESCHEDULED",
        "DISMISSED", "EXPIRED", "DELIVERY_FAILED"
    )

    private val closedLoopEngagementOutcomes = setOf(
        "NONE", "REFILL_COMPLETED", "REFILL_DECLINED", "CUSTOMER_RESPONDED",
        "CUSTOMER_VISITED", "MEDICATION_COLLECTED", "STOCK_RESOLVED",
        "OPPORTUNITY_DISMISSED", "RESCHEDULED"
    )

    fun createOrStageEngagement(
        customer: com.example.data.Customer, opportunityId: String, opportunityTitle: String, opportunityType: String,
        triggerReason: String, recommendedAction: String, communicationDraftId: Int? = null,
        communicationDraftKey: String? = null, occurrenceKey: String = opportunityId
    ) {
        viewModelScope.launch {
            val branchId = _currentPharmacistBranchId.value?.takeIf { it.isNotBlank() } ?: return@launch
            val userUid = authRepository.getCurrentUser()?.uid?.takeIf { it.isNotBlank() } ?: return@launch
            val customerBranch = repository.pharmacyDao.getCustomersForBranchDirect(branchId).firstOrNull { it.id == customer.id }
                ?: return@launch
            val now = System.currentTimeMillis()
            val existing = repository.pharmacyDao.getEngagementsForBranchDirect(branchId).firstOrNull {
                it.opportunityId == opportunityId &&
                    it.customerId == customerBranch.id &&
                    it.occurrenceKey == occurrenceKey &&
                    it.status !in setOf("RESOLVED", "DISMISSED", "EXPIRED")
            }
            val record = existing?.copy(
                status = if (existing.status in setOf("IDENTIFIED", "RESCHEDULED")) "STAGED" else existing.status,
                communicationDraftId = communicationDraftId ?: existing.communicationDraftId,
                communicationDraftKey = communicationDraftKey ?: existing.communicationDraftKey,
                lastEventAt = now, updatedAt = now, version = existing.version + 1
            ) ?: EngagementRecord(
                globalId = java.util.UUID.randomUUID().toString(),
                // The occurrence key is the idempotency boundary: repeated staging of the
                // same occurrence reuses the same durable transaction, while a new occurrence gets
                // a different identity.
                clientTransactionId = "ENGAGE_" + branchId + "_" + customerBranch.id + "_" + opportunityId + "_" + occurrenceKey,
                opportunityId = opportunityId, occurrenceKey = occurrenceKey,
                opportunityType = opportunityType, title = opportunityTitle,
                triggerReason = triggerReason, recommendedAction = recommendedAction,
                customerId = customerBranch.id, customerName = customerBranch.name,
                branchId = branchId, originatingUserUid = userUid, status = "STAGED",
                communicationDraftId = communicationDraftId, communicationDraftKey = communicationDraftKey,
                createdAt = now, lastEventAt = now, updatedAt = now
            )
            persistEngagementUpdate(record)
        }
    }

    fun updateEngagementForCommunication(draftId: String, status: String, outcome: String = "NONE", outboundSmsLogId: Int? = null, notes: String = "") {
        if (status !in closedLoopEngagementStatuses || outcome !in closedLoopEngagementOutcomes) return
        viewModelScope.launch {
            val branchId = _currentPharmacistBranchId.value?.takeIf { it.isNotBlank() } ?: return@launch
            val actorUid = authRepository.getCurrentUser()?.uid?.takeIf { it.isNotBlank() } ?: return@launch
            val existing = repository.pharmacyDao.getEngagementsForBranchDirect(branchId).firstOrNull {
                it.communicationDraftKey == draftId || it.communicationDraftId == draftId.toIntOrNull()
            } ?: return@launch
            if (existing.branchId != branchId || existing.originatingUserUid.isBlank() || existing.originatingUserUid != actorUid) return@launch
            if (!isValidEngagementTransition(existing.status, status) || !isValidEngagementOutcome(status, outcome)) return@launch
            val now = System.currentTimeMillis()
            persistEngagementUpdate(existing.copy(
                status = status, outcome = outcome,
                outboundSmsLogId = outboundSmsLogId ?: existing.outboundSmsLogId,
                notes = if (notes.isBlank()) existing.notes else notes,
                lastEventAt = now, updatedAt = now, version = existing.version + 1
            ))
        }
    }

    fun updateEngagementForSmsLog(logId: Int, status: String, outcome: String = "NONE") {
        if (status !in closedLoopEngagementStatuses || outcome !in closedLoopEngagementOutcomes) return
        viewModelScope.launch {
            val branchId = _currentPharmacistBranchId.value?.takeIf { it.isNotBlank() } ?: return@launch
            val actorUid = authRepository.getCurrentUser()?.uid?.takeIf { it.isNotBlank() } ?: return@launch
            val existing = repository.pharmacyDao.getEngagementsForBranchDirect(branchId).firstOrNull {
                it.outboundSmsLogId == logId
            } ?: return@launch
            if (existing.branchId != branchId || existing.originatingUserUid != actorUid) return@launch
            if (!isValidEngagementTransition(existing.status, status) || !isValidEngagementOutcome(status, outcome)) return@launch
            val now = System.currentTimeMillis()
            persistEngagementUpdate(existing.copy(status = status, outcome = outcome, lastEventAt = now, updatedAt = now, version = existing.version + 1))
        }
    }

    fun recordEngagementOutcome(engagementId: Int, status: String, outcome: String, notes: String = "", scheduledFor: Long? = null) {
        if (status !in closedLoopEngagementStatuses || outcome !in closedLoopEngagementOutcomes) return
        if (outcome == "RESCHEDULED" && scheduledFor == null) return
        viewModelScope.launch {
            val branchId = _currentPharmacistBranchId.value?.takeIf { it.isNotBlank() } ?: return@launch
            val actorUid = authRepository.getCurrentUser()?.uid?.takeIf { it.isNotBlank() } ?: return@launch
            val existing = repository.pharmacyDao.getEngagementsForBranchDirect(branchId).firstOrNull { it.id == engagementId } ?: return@launch
            if (existing.branchId != branchId || existing.originatingUserUid.isBlank() || existing.originatingUserUid != actorUid) return@launch
            if (existing.status in setOf("RESOLVED", "DISMISSED", "EXPIRED")) return@launch
            if (!isValidEngagementTransition(existing.status, status) || !isValidEngagementOutcome(status, outcome)) return@launch
            val now = System.currentTimeMillis()
            val normalizedNote = notes.trim()
            val updatedNotes = when {
                normalizedNote.isBlank() -> existing.notes
                existing.notes.isBlank() -> normalizedNote
                existing.notes.lineSequence().any { it.trim() == normalizedNote } -> existing.notes
                else -> existing.notes.trimEnd() + "\n" + normalizedNote
            }
            persistEngagementUpdate(existing.copy(
                status = status, outcome = outcome, notes = updatedNotes,
                scheduledFor = scheduledFor ?: existing.scheduledFor,
                lastEventAt = now, updatedAt = now, version = existing.version + 1
            ))
        }
    }

    private suspend fun persistEngagementUpdate(record: EngagementRecord) {
        val payload = org.json.JSONObject().apply {
            put("id", record.id); put("globalId", record.globalId); put("clientTransactionId", record.clientTransactionId); put("opportunityId", record.opportunityId)
            put("opportunityType", record.opportunityType); put("title", record.title); put("triggerReason", record.triggerReason); put("recommendedAction", record.recommendedAction)
            put("customerId", record.customerId); put("customerName", record.customerName); put("branchId", record.branchId); put("originatingUserUid", record.originatingUserUid)
            put("status", record.status); put("outcome", record.outcome); put("communicationDraftId", record.communicationDraftId ?: 0); put("communicationDraftKey", record.communicationDraftKey ?: ""); put("outboundSmsLogId", record.outboundSmsLogId ?: 0); put("occurrenceKey", record.occurrenceKey)
            put("scheduledFor", record.scheduledFor ?: 0L); put("notes", record.notes); put("createdAt", record.createdAt); put("lastEventAt", record.lastEventAt); put("updatedAt", record.updatedAt); put("version", record.version)
        }.toString()
        repository.pharmacyDao.upsertEngagementAndOutbox(record, com.example.data.sync.SyncOutboxRecord(entityType = "ENGAGEMENT", entityId = record.globalId, operationType = "UPSERT", payloadJson = payload, branchId = record.branchId, clientTransactionId = record.clientTransactionId, originatingUserUid = record.originatingUserUid))
    }
    fun startCommunicationForOpportunity(
        customer: com.example.data.Customer,
        opportunityId: String,
        opportunityTitle: String,
        opportunityType: String,
        triggerReason: String,
        recommendedAction: String,
        template: com.example.data.communication.ClinicalTemplatePreset? = null,
        onIdentityError: ((String) -> Unit)? = null,
        occurrenceKey: String = opportunityId
    ): Boolean {
        _activeCommunicationContext.value = CommunicationContext(
            opportunityId = opportunityId,
            opportunityTitle = opportunityTitle,
            opportunityType = opportunityType,
            triggerReason = triggerReason,
            recommendedAction = recommendedAction
        )
        val started = startNewCommunication(
            customer = customer, template = template, onIdentityError = onIdentityError
        )
        if (!started) _activeCommunicationContext.value = null else createOrStageEngagement(
            customer, opportunityId, opportunityTitle, opportunityType, triggerReason, recommendedAction,
            communicationDraftKey = _activeCommunicationDraft.value?.id,
            occurrenceKey = occurrenceKey
        )
        return started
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
            oldDraft.templateReference != draft.templateReference ||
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
        viewModelScope.launch {
            val currentList = _communicationDrafts.value.toMutableList()
            val index = currentList.indexOfFirst { it.id == draftId }
            if (index < 0) {
                onResult(false, "Draft not found.")
                return@launch
            }
            val draft = currentList[index]
            if (draft.messageContent.isBlank()) {
                onResult(false, "Cannot submit empty message for approval.")
                return@launch
            }
            if (draft.phoneNumber.isBlank()) {
                onResult(false, "Cannot submit message without recipient phone number.")
                return@launch
            }

            // Client-side preflight must read authoritative Room state directly rather than
            // the lazily-started customers StateFlow. The UI may not currently be collecting
            // that flow, so customers.value can legitimately still be empty even when the
            // patient and consent record exist in Room.
            //
            // Scope the lookup to the draft's branch to preserve tenant isolation. The
            // authoritative approval endpoint remains the final security/consent boundary.
            val branchId = draft.branchId
            val branchCustomers = if (branchId.isNotBlank()) {
                repository.pharmacyDao.getCustomersForBranchDirect(branchId)
            } else {
                emptyList()
            }
            val customer = branchCustomers.firstOrNull { it.id == draft.customerId }
                ?: branchCustomers.firstOrNull {
                    draft.phoneNumber.isNotBlank() && it.phoneNumber == draft.phoneNumber
                }

            val channelHasConsent = when (draft.channel) {
                "SMS" -> customer?.consentSmsRefills == true
                "WhatsApp" -> customer?.consentWhatsApp == true
                else -> false
            }
            if (!channelHasConsent) {
                onResult(false, "Cannot submit message: no recorded consent for the selected communication channel. Update the patient's consent in the Patient profile.")
                return@launch
            }

            val updatedDraft = draft.copy(
                status = com.example.data.communication.CommunicationStatus.AWAITING_APPROVAL,
                updatedAt = System.currentTimeMillis()
            )
            currentList[index] = updatedDraft
            saveCommunicationDrafts(currentList)
            _activeCommunicationDraft.value = updatedDraft
            _communicationWorkspaceStep.value = com.example.data.communication.CommunicationLifecycleStep.APPROVE
            updateEngagementForCommunication(draft.id, "AWAITING_APPROVAL")
            onResult(true, "Draft submitted for clinical approval.")
        }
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

            val cleanPhone = com.example.util.CarefluxMessagingManager.sanitizeE164Phone(draft.phoneNumber)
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
                templateReference = draft.templateReference,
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
                    updateEngagementForCommunication(draft.id, "APPROVED")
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

            val cleanPhone = com.example.util.CarefluxMessagingManager.sanitizeE164Phone(draft.phoneNumber)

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
                    put("templateReference", draft.templateReference ?: "")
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
                    templateReference = draft.templateReference,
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
                    updateEngagementForCommunication(draft.id, "QUEUED", "NONE", logId.toInt())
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
                templateReference = draft.templateReference,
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
                        updateEngagementForCommunication(draft.id, "CONTACTED", "NONE")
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
                        updateEngagementForCommunication(draft.id, "DELIVERY_FAILED", "NONE", notes = result.reason)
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
                        updateEngagementForCommunication(draft.id, "DELIVERY_FAILED", "NONE", notes = result.error)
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
                updateEngagementForCommunication(draft.id, "DELIVERY_FAILED", "NONE", notes = e.localizedMessage ?: "Dispatch exception")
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
                        val normalized = result.status.uppercase()
                        val engagementStatus = when {
                            normalized.contains("FAIL") || normalized.contains("UNDELIVER") -> "DELIVERY_FAILED"
                            normalized.contains("DELIVER") -> "DELIVERED"
                            normalized.contains("SENT") -> "CONTACTED"
                            else -> "CONTACTED"
                        }
                        updateEngagementForSmsLog(logId, engagementStatus)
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
                        updateEngagementForSmsLog(logId, "CONTACTED")
                        onResult(true, "Retry succeeded! Dispatched via ${result.channel} (${result.providerMessageId})")
                    }
                    is com.example.transport.TransportDispatchResult.Blocked -> {
                        onResult(false, "Retry blocked: ${result.reason}")
                    }
                    is com.example.transport.TransportDispatchResult.Failed -> {
                        updateEngagementForSmsLog(logId, "DELIVERY_FAILED", "NONE")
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
        // An empty test branch must represent an actually unconfigured session.
        // Leaving the prior cached value would make getActiveBranchId() fall back
        // to that old branch and invalidate fail-closed branch-isolation tests.
        prefs.edit().apply {
            if (branchId.isBlank()) remove("cached_branch_id")
            else putString("cached_branch_id", branchId)
        }.apply()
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

    fun setCurrentPharmacistRole(role: String?) {
        _currentPharmacistRole.value = role
        prefs.edit().putString("cached_role", role).apply()
    }

    fun setCurrentPharmacistRoleForTesting(role: String?) {
        setCurrentPharmacistRole(role)
    }

    fun isCurrentUserAuthorizedForProcurement(): Boolean {
        if (isCurrentUserAdmin()) return true
        return isRoleAuthorizedForProcurement(_currentPharmacistRole.value)
    }

    fun canCurrentUserApprovePo(): Boolean = isCurrentUserAuthorizedForProcurement()
    fun canCurrentUserDispatchPo(): Boolean = isCurrentUserAuthorizedForProcurement()
    fun canCurrentUserClosePo(): Boolean = isCurrentUserAuthorizedForProcurement()
    fun canCurrentUserCancelPo(): Boolean = isCurrentUserAuthorizedForProcurement()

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
                    InventoryExpiryRules.isSaleable(it.expiryDate, now) && 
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

    fun createRescueListing(
        inv: InventoryItem,
        qty: Int,
        price: Double,
        commPercentage: Double,
        durationDays: Int,
        onFinished: (Boolean, String) -> Unit = { _, _ -> }
    ) {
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
                // Deterministic key makes every device contend on the same physical-batch reservation.
                val reservationId = sourceBatch.globalId
                require('/' !in reservationId) { "Physical batch identity is not a valid reservation key." }
                val remote = repository.publishRescueListingAtomically(
                    reservationId, firestoreId, sourceBatch.globalId, actorUid, branchId, data, now
                )
                require(remote.isSuccess) { remote.exceptionOrNull()?.localizedMessage ?: "Rescue listing publication failed" }
                repository.insertRescueListing(RescueListing(
                    firestoreId = firestoreId, productName = inv.name.trim(), batchNumber = sourceBatch.batchNumber.trim(),
                    inventoryItemId = inv.id, inventoryItemGlobalId = inv.globalId, inventoryBatchId = sourceBatch.id,
                    inventoryBatchGlobalId = sourceBatch.globalId, quantity = qty, expiryDate = sourceBatch.expiryDate,
                    sellingPrice = price, commissionPercentage = commPercentage, rescueDurationDays = durationDays,
                    ownerDeviceId = ownerDeviceId, ownerDeviceModel = deviceModel, ownerUid = actorUid,
                    branchId = branchId, listedAt = now, status = "Available",
                    ownerLga = getPharmacyLga(), ownerState = getPharmacyState()
                ))
                onFinished(true, "Rescue offer published.")
            } catch (e: Exception) {
                android.util.Log.w("PharmacyViewModel", "Rescue listing failed", e)
                onFinished(false, e.localizedMessage ?: "Could not publish this Rescue offer. Check your connection and stock, then try again.")
            }
        }
    }

    fun retractRescueListing(
        listing: RescueListing,
        onFinished: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch {
            val actorUid = getCurrentUserUid()
            val branchId = getActiveBranchId()
            if (listing.firestoreId.isBlank() || actorUid.isBlank() || branchId.isBlank()) {
                onFinished(false, "Cannot retract this offer without a valid listing and branch session.")
                return@launch
            }

            try {
                // Retraction is an auditable state transition, never a destructive delete.
                // Fail closed on branch, actor, ownership, and lifecycle invariants so an
                // offline/stale client cannot erase or retract another pharmacy's listing.
                if (!isUserAuthorizedForBranch(branchId)) {
                    onFinished(false, "You are not authorized to manage offers for this branch.")
                    return@launch
                }
                if (listing.branchId.isBlank() || listing.branchId != branchId) {
                    onFinished(false, "This offer belongs to a different branch.")
                    return@launch
                }
                if (listing.ownerUid.isBlank() || listing.ownerUid != actorUid) {
                    onFinished(false, "Only the offer owner can retract this listing.")
                    return@launch
                }
                if (listing.ownerDeviceId != deviceId || !listing.status.equals("Available", ignoreCase = true)) {
                    onFinished(false, "Only an available offer created on this device can be retracted.")
                    return@launch
                }

                val now = System.currentTimeMillis()
                val result = repository.updateRemoteDocumentFields(
                    "expiry_rescue_listings",
                    listing.firestoreId,
                    mapOf(
                        "status" to "Retracted",
                        "retractedAt" to now
                    )
                )
                result.fold(
                    onSuccess = {
                        // Local projection is removed only after the authoritative remote
                        // state transition succeeds.
                        repository.deleteRescueListingByFirestoreId(listing.firestoreId)
                        onFinished(true, "Rescue offer retracted.")
                    },
                    onFailure = { error ->
                        android.util.Log.w(
                            "PharmacyViewModel",
                            "Rescue retraction rejected; local listing retained",
                            error
                        )
                        onFinished(false, error.localizedMessage ?: "Could not retract the offer. Check your connection and try again.")
                    }
                )
            } catch (e: Exception) {
                android.util.Log.e("PharmacyViewModel", "Rescue retraction failed", e)
                onFinished(false, e.localizedMessage ?: "Could not retract the offer.")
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

    private suspend fun recordAdminAction(
        admin: String,
        action: String,
        nodeId: String,
        nodeModel: String,
        reason: String
    ): Result<Unit> {
        return try {
            val actorUid = repository.getCurrentUserUid()?.takeIf { it.isNotBlank() }
                ?: authRepository.getCurrentUser()?.uid?.takeIf { it.isNotBlank() }
                ?: return Result.failure(IllegalStateException("Authenticated actor is required for admin audit logging"))
            val now = System.currentTimeMillis()
            val payload = mapOf(
                "actorUid" to actorUid,
                "admin" to admin,
                "action" to action,
                "nodeId" to nodeId,
                "nodeModel" to nodeModel,
                "reason" to reason,
                "timestamp" to now
            )
            val remoteAuditResult = repository.upsertRemoteDocument(
                "admin_audit_logs",
                java.util.UUID.randomUUID().toString(),
                payload
            )
            // Preserve the local audit trail even if the remote write fails, then
            // surface the remote failure to callers instead of falsely reporting audit success.
            repository.insertAdminAuditLog(
                AdminAuditLog(
                    adminName = admin,
                    actionPerformed = action,
                    timestamp = now,
                    affectedNodeId = nodeId,
                    affectedNodeModel = nodeModel,
                    reason = reason
                )
            )
            remoteAuditResult.getOrThrow()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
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

    fun clearAllData() = viewModelScope.launch(Dispatchers.IO) {
        val authenticatedUid = authRepository.getCurrentUser()?.uid?.trim().orEmpty()
        if (authenticatedUid.isBlank() || !isCurrentUserSystemAdmin()) {
            android.util.Log.w(
                "PharmacyViewModel",
                "Blocked database wipe: a live authenticated system-admin session is required."
            )
            return@launch
        }

        val remoteWipe = repository.wipeAllFirestoreData()
        if (remoteWipe.isFailure) {
            android.util.Log.e(
                "PharmacyViewModel",
                "Remote database wipe failed; local operational data was preserved.",
                remoteWipe.exceptionOrNull()
            )
            return@launch
        }

        try {
            repository.clearAllData()
            prefs.edit()
                .remove("cached_branch_id")
                .remove("cached_role")
                .remove("cached_user_name")
                .apply()
        } catch (e: Exception) {
            android.util.Log.e("PharmacyViewModel", "Local database wipe failed: ${e.message}", e)
        }
    }

    // --- Provider-neutral Multi-Channel Messaging Gateway ---
    suspend fun sendMessage(
        phone: String,
        messageContent: String,
        messageType: String = "General",
        medicationIdOrKey: String = "general",
        forceOverrideQuietHours: Boolean = false,
        templateReference: String? = null
    ): com.example.util.CarefluxMessagingManager.DispatchResult {
        val branchId = getActiveBranchId()
        val userUid = getCurrentUserUid()
        if (branchId.isBlank() || userUid.isBlank()) {
            return com.example.util.CarefluxMessagingManager.DispatchResult.Failed(
                "Authentication required: Active branch context and verified user identity must be present."
            )
        }
        return com.example.util.CarefluxMessagingManager.dispatchMessage(
            context = getApplication(),
            dao = com.example.data.PharmacyDatabase.getDatabase(getApplication()).pharmacyDao(),
            rawPhone = phone,
            messageContent = messageContent,
            messageType = messageType,
            medicationIdOrKey = medicationIdOrKey,
            forceOverrideQuietHours = forceOverrideQuietHours,
            templateReference = templateReference,
            branchId = branchId,
            userUid = userUid
        )
    }

    suspend fun sendRefillReminder(
        patientName: String,
        phone: String,
        medicationName: String,
        dateStr: String,
        cost: Double,
        medicationId: Long = 0L,
        forceSend: Boolean = false
    ): com.example.util.CarefluxMessagingManager.DispatchResult {
        val formattedCost = "%,.2f".format(cost)
        val message = "CareFlux Refill Notice:\nHello $patientName, your medication $medicationName is due for refill on $dateStr (Est. Cost: ₦$formattedCost). Stay consistent with your therapy! Reply or visit CareFlux Pharmacy to confirm."
        return sendMessage(
            phone = phone,
            messageContent = message,
            messageType = "Refill Reminder",
            medicationIdOrKey = medicationId.toString(),
            forceOverrideQuietHours = forceSend,
            templateReference = null
        )
    }

    suspend fun sendWelfareCheck(
        patientName: String,
        phone: String,
        wellnessQuestion: String
    ): com.example.util.CarefluxMessagingManager.DispatchResult {
        val message = "CareFlux Health Check:\nHello $patientName, CareFlux Pharmacy checking up on your recovery! $wellnessQuestion Reply if you need any clinical guidance."
        return sendMessage(
            phone = phone,
            messageContent = message,
            messageType = "Welfare Check",
            medicationIdOrKey = "welfare_${System.currentTimeMillis()}"
        )
    }

    suspend fun sendDispenseConfirmation(
        patientName: String,
        phone: String,
        itemsSummary: String,
        amount: Double
    ): com.example.util.CarefluxMessagingManager.DispatchResult {
        val formattedAmount = "%,.2f".format(amount)
        val message = "CareFlux Receipt Alert:\nDear $patientName, your prescription ($itemsSummary) was successfully dispensed. Total: ₦$formattedAmount. Thank you for choosing CareFlux Pharmacy!"
        return sendMessage(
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
            val branchId = getActiveBranchId()
            if (branchId.isNotBlank()) {
                repository.clearSmsLogsForBranch(branchId)
            }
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
                            val remoteBranchIds = list
                                .filter { it["isApproved"] as? Boolean ?: false }
                                .mapNotNull { (it["branchId"] as? String)?.trim() }
                                .filter { it.isNotBlank() }
                                .toSet()
                            val currentLocalAccess = repository.getUserBranchAccessDirect(localUser.id)
                            for (access in currentLocalAccess) {
                                if (access.branchId !in remoteBranchIds) {
                                    repository.deleteUserBranchAccess(localUser.id, access.branchId)
                                }
                            }
                            for (item in list.filter { it["isApproved"] as? Boolean ?: false }) {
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
                        val remoteBranchIds = remoteList
                            .filter { it["isApproved"] as? Boolean ?: false }
                            .mapNotNull { (it["branchId"] as? String)?.trim() }
                            .filter { it.isNotBlank() }
                            .toSet()
                        val currentLocalAccess = repository.getUserBranchAccessDirect(localUser.id)
                        var accessChanged = false
                        for (access in currentLocalAccess) {
                            if (access.branchId !in remoteBranchIds) {
                                repository.deleteUserBranchAccess(localUser.id, access.branchId)
                                accessChanged = true
                            }
                        }
                        for (item in remoteList.filter { it["isApproved"] as? Boolean ?: false }) {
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
                            val storedDisplayName = (snapshot["displayName"] as? String)?.trim().orEmpty()
                            val authDisplayName = user.displayName?.trim().orEmpty()
                            val registrationPrefs = getApplication<Application>()
                                .getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
                            val pendingDisplayName = if (
                                registrationPrefs.getString("pending_display_name_uid", null) == user.uid
                            ) {
                                registrationPrefs.getString("pending_display_name", null)?.trim().orEmpty()
                            } else {
                                ""
                            }
                            fun isGenericDisplayName(value: String): Boolean =
                                value.isBlank() ||
                                    value.equals("Staff Pharmacist", ignoreCase = true) ||
                                    value.equals("Staff Member", ignoreCase = true) ||
                                    value.equals("Operational Pharmacist", ignoreCase = true) ||
                                    value.equals("Branch Manager", ignoreCase = true)
                            val recoveredName = sequenceOf(authDisplayName, pendingDisplayName)
                                .firstOrNull { it.isNotBlank() && !isGenericDisplayName(it) }
                            val displayName = when {
                                !isGenericDisplayName(storedDisplayName) -> storedDisplayName
                                !recoveredName.isNullOrBlank() -> recoveredName
                                else -> user.email?.substringBefore("@")
                                    ?.replace('.', ' ')?.replace('_', ' ')?.replace('-', ' ')
                                    ?.trim()?.ifBlank { "Staff Member" } ?: "Staff Member"
                            }
                            if (isGenericDisplayName(storedDisplayName) && !recoveredName.isNullOrBlank()) {
                                // Repair this user's legacy placeholder from the verified Auth profile.
                                // Only update the signed-in user's own document; never infer another user's name.
                                viewModelScope.launch(Dispatchers.IO) {
                                    runCatching {
                                        repository.updateRemoteDocumentFields(
                                            "registered_pharmacists",
                                            user.uid,
                                            mapOf("displayName" to recoveredName)
                                        ).getOrThrow()
                                    }.onFailure { error ->
                                        android.util.Log.w(
                                            "PharmacyViewModel",
                                            "Could not repair generic display name for current user: ${error.localizedMessage}"
                                        )
                                    }
                                }
                            }
                            val phoneNumber = snapshot["phoneNumber"] as? String ?: "+2348000000000"

                            // Emit the minimum authorization context needed to distinguish a profile-state
                            // denial from a branch-membership mismatch. Do not log profile PII or credentials.
                            android.util.Log.i(
                                "PharmacyViewModel",
                                "Tenant auth state: approved=" + isApproved +
                                    ", suspended=" + isSuspended +
                                    ", rootBranch=" + (if (bId.isBlank()) "<blank>" else bId) +
                                    ", activeBranch=" + (if (activeBId.isBlank()) "<blank>" else activeBId) +
                                    ", systemAdmin=" + isSysAdmin
                            )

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
                                        // Do not create an approved remote membership from the legacy local profile.
                                        // Membership grants must come from the branch approval flow; this write is
                                        // rejected by tenant rules for ordinary staff and creates noisy permission errors.
                                    }

                                    // Start observing authorized branches for user
                                    startObservingAuthorizedBranches()

                                    // Repair legacy/desynchronised root profiles from the approved branch_access
                                    // membership before resolving the active branch. Firestore security rules use
                                    // the root activeBranchId as the effective tenant context, so merely having an
                                    // approved branch_access document is not enough for branch-scoped reads/writes.
                                    var resolvedRemoteActiveId = activeBId
                                    var resolvedRemoteActiveName = activeBName

                                    if (resolvedRemoteActiveId.isBlank()) {
                                        try {
                                            val approvedAccess = repository.getUserBranchAccessRemote(user.uid)
                                                .getOrNull()
                                                ?.filter { it["isApproved"] as? Boolean ?: false }
                                                .orEmpty()

                                            val primaryAccess = approvedAccess.firstOrNull {
                                                it["isPrimary"] as? Boolean ?: false
                                            } ?: approvedAccess.firstOrNull()

                                            val accessBranchId = (primaryAccess?.get("branchId") as? String)
                                                ?.trim()
                                                ?.takeIf { it.isNotBlank() }

                                            if (accessBranchId != null) {
                                                val accessBranchName = (primaryAccess?.get("branchName") as? String)
                                                    ?.trim()
                                                    ?.takeIf { it.isNotBlank() }
                                                    ?: (repository.getRemoteDocument("branches", accessBranchId)
                                                        .getOrNull()
                                                        ?.get("name") as? String)
                                                    ?: "Branch " + accessBranchId

                                                val repairResult = repository.switchActiveBranch(
                                                    user.uid,
                                                    accessBranchId,
                                                    accessBranchName
                                                )

                                                if (repairResult.isSuccess) {
                                                    resolvedRemoteActiveId = accessBranchId
                                                    resolvedRemoteActiveName = accessBranchName
                                                    android.util.Log.i(
                                                        "PharmacyViewModel",
                                                        "Repaired missing root active branch for " + user.uid +
                                                            " to " + accessBranchId + " from approved branch_access"
                                                    )
                                                } else {
                                                    android.util.Log.w(
                                                        "PharmacyViewModel",
                                                        "Unable to persist repaired active branch for " + user.uid +
                                                            ": " + repairResult.exceptionOrNull()?.localizedMessage
                                                    )
                                                }
                                            }
                                        } catch (e: Exception) {
                                            android.util.Log.w(
                                                "PharmacyViewModel",
                                                "Root active-branch repair failed: " + e.localizedMessage
                                            )
                                        }
                                    }

                                    // Resolve branch context against remote authorization state, not Room alone.
                                    // Room can retain revoked/stale memberships; Firestore rules use the root profile,
                                    // approved branch_access, or the branch's manager/creator identity.
                                    val remoteApprovedAccess = repository.getUserBranchAccessRemote(user.uid)
                                        .getOrNull()
                                        ?.filter { it["isApproved"] as? Boolean ?: false }
                                        .orEmpty()
                                    val remoteApprovedBranchIds = remoteApprovedAccess
                                        .mapNotNull { (it["branchId"] as? String)?.trim() }
                                        .filter { it.isNotBlank() }
                                        .toSet()

                                    suspend fun isBranchAuthorizedByRemoteState(candidateBranchId: String): Boolean {
                                        if (candidateBranchId.isBlank()) return false
                                        if (isCurrentUserSystemAdmin()) return true
                                        // Firestore branch-scoped access requires an approved, non-suspended profile.
                                        // A branch_access record alone must not resolve a tenant for an inactive profile.
                                        if (!effectiveActive) return false
                                        if (candidateBranchId == bId && bId.isNotBlank()) return true
                                        if (candidateBranchId in remoteApprovedBranchIds) return true

                                        val branch = repository.getRemoteDocument("branches", candidateBranchId).getOrNull()
                                            ?: return false
                                        val createdBy = (branch["createdBy"] as? String)?.trim()
                                        val managerId = (branch["managerId"] as? String)?.trim()
                                        return createdBy == user.uid || managerId == user.uid
                                    }

                                    val currentActive = _currentPharmacistBranchId.value?.trim().orEmpty()
                                    val candidates = linkedSetOf(
                                        currentActive,
                                        resolvedRemoteActiveId.trim(),
                                        bId.trim(),
                                        remoteApprovedAccess.firstOrNull {
                                            it["isPrimary"] as? Boolean ?: false
                                        }?.get("branchId")?.toString()?.trim().orEmpty(),
                                        remoteApprovedAccess.firstOrNull()
                                            ?.get("branchId")?.toString()?.trim().orEmpty()
                                    ).filter { it.isNotBlank() }

                                    var resolvedBranchId = ""
                                    var resolvedBranchName = "Not Configured"
                                    for (candidate in candidates) {
                                        if (isBranchAuthorizedByRemoteState(candidate)) {
                                            resolvedBranchId = candidate
                                            resolvedBranchName = when (candidate) {
                                                currentActive -> _currentPharmacistBranchName.value ?: bName
                                                resolvedRemoteActiveId -> resolvedRemoteActiveName
                                                bId -> bName
                                                else -> (remoteApprovedAccess.firstOrNull {
                                                    (it["branchId"] as? String)?.trim() == candidate
                                                }?.get("branchName") as? String)
                                                    ?.takeIf { it.isNotBlank() }
                                                    ?: (repository.getRemoteDocument("branches", candidate).getOrNull()
                                                        ?.get("name") as? String)
                                                        ?.takeIf { it.isNotBlank() }
                                                    ?: "Branch $candidate"
                                            }
                                            break
                                        }
                                    }

                                    if (resolvedBranchId.isBlank()) {
                                        android.util.Log.w(
                                            "PharmacyViewModel",
                                            "No remotely authorized branch resolved for user ${user.uid}; cached/local branch memberships were not trusted."
                                        )
                                    } else if (resolvedBranchId != activeBId) {
                                        // Keep the profile's activeBranchId aligned with the branch used by queries;
                                        // otherwise Firestore rules may correctly fall back to the root branch.
                                        val branchSync = repository.switchActiveBranch(
                                            user.uid,
                                            resolvedBranchId,
                                            resolvedBranchName
                                        )
                                        if (branchSync.isFailure) {
                                            android.util.Log.w(
                                                "PharmacyViewModel",
                                                "Unable to align remote active branch to ${resolvedBranchId}: ${branchSync.exceptionOrNull()?.localizedMessage}"
                                            )
                                        } else {
                                            resolvedRemoteActiveId = resolvedBranchId
                                            resolvedRemoteActiveName = resolvedBranchName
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

                                    // Branch ID is the identity boundary. Resolve display metadata
                                    // from branches/{branchId}; cached names must not cross branch boundaries.
                                    val finalBranchDoc = repository.getRemoteDocument("branches", finalBranchId).getOrNull()
                                    val cachedDisplayBranchId = prefs.getString("cached_branch_id", null)?.trim().orEmpty()
                                    val authoritativeFinalBranchName =
                                        (finalBranchDoc?.get("name") as? String)?.trim()
                                            ?.takeIf { it.isNotBlank() }
                                            ?: finalBranchName.takeIf { cachedDisplayBranchId == finalBranchId }
                                            ?: "Branch " + finalBranchId
                                    val authoritativeFinalBranchLocation =
                                        extractBranchLocation(finalBranchDoc).ifBlank {
                                            prefs.getString("cached_branch_location", "")
                                                ?.trim()
                                                .orEmpty()
                                                .takeIf { cachedDisplayBranchId == finalBranchId }
                                                .orEmpty()
                                        }

                                    _currentPharmacistBranchId.value = finalBranchId
                                    _currentPharmacistBranchName.value = authoritativeFinalBranchName
                                    _currentPharmacistBranchLocation.value = authoritativeFinalBranchLocation
                                    observeActiveBranchDisplayMetadata(finalBranchId)

                                    prefs.edit()
                                        .putString("cached_uid", user.uid)
                                        .putString("cached_branch_id", finalBranchId)
                                        .putString("cached_branch_name", authoritativeFinalBranchName)
                                        .putString("cached_branch_location", authoritativeFinalBranchLocation)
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
                                        if (!com.example.work.CloudSyncScheduler.hasCompletedInitialReconciliation(
                                                getApplication<Application>(),
                                                finalBranchId
                                            )
                                        ) {
                                            // Cold install / new branch only: hydrate the local Room cache.
                                            // Existing installations render cached Room data immediately;
                                            // their remote catch-up remains periodic or user-requested.
                                            triggerImmediateSync()
                                        }
                                    }
                                } catch (e: Exception) {
                                    android.util.Log.e("PharmacyViewModel", "Error initializing local user: ${e.localizedMessage}")
                                }
                            }
                        } else {
                            // No authoritative profile means no privileged authority.
                            // Clear cached admin state before falling back to the
                            // unconfigured branch state.
                            _isSystemAdmin.value = false
                            _currentPharmacistRole.value = "Inactive"
                            fallbackToUnconfiguredBranch("Pharmacist snapshot does not exist")
                            _isProfileLoading.value = false
                        }
                    } catch (e: Exception) {
                        android.util.Log.e("PharmacyViewModel", "Error processing pharmacist snapshot: ${e.localizedMessage}")
                        _isProfileLoading.value = false
                    }
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("PharmacyViewModel", "handleUserAuthenticated error: ${e.localizedMessage}")
        }
    }

    // --- Missing Helper & Workspace Integration Methods ---
    fun setApiKey(key: String) {
        prefs.edit().putString("gemini_api_key", key.trim()).apply()
    }

    fun wipeAllDatabaseAndRestart(context: Context, onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val authenticatedUid = authRepository.getCurrentUser()?.uid?.trim().orEmpty()
            if (authenticatedUid.isBlank() || !isCurrentUserSystemAdmin()) {
                withContext(Dispatchers.Main) {
                    onResult(false, "Unauthorized: a live authenticated system-admin session is required.")
                }
                return@launch
            }

            try {
                repository.clearAllData()
                prefs.edit().clear().apply()
                getApplication<Application>()
                    .getSharedPreferences("careflux_sync_state", Context.MODE_PRIVATE)
                    .edit()
                    .clear()
                    .apply()
                withContext(Dispatchers.Main) {
                    onResult(true, "Local database successfully wiped and reset.")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onResult(false, "Failed to wipe database: ${e.localizedMessage}")
                }
            }
        }
    }

    fun performBranchTransfer(item: InventoryItem, quantity: Int, destinationBranch: String, reason: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val updated = item.copy(
                    stockQuantity = (item.stockQuantity - quantity).coerceAtLeast(0),
                    lastUpdated = System.currentTimeMillis()
                )
                val itemBranchId = item.branchId.ifBlank { _currentPharmacistBranchId.value ?: "" }
                val itemUserUid = getCurrentUserUid()
                val map = mapOf<String, Any>(
                    "id" to updated.id,
                    "name" to updated.name,
                    "brand" to updated.brand,
                    "category" to updated.category,
                    "price" to updated.price,
                    "stockQuantity" to updated.stockQuantity,
                    "minRequiredStock" to updated.minRequiredStock,
                    "expiryDate" to updated.expiryDate,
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
                repository.updateInventoryItemAndOutbox(updated, outboxRecord)
                recordDoubleEntryLedger(
                    itemId = item.id,
                    itemName = item.name,
                    batchNumber = item.batchNumber,
                    transactionType = "BRANCH_TRANSFER",
                    debitAccount = "TRANSIT_INVENTORY",
                    creditAccount = "STORE_INVENTORY",
                    quantity = quantity,
                    unitPrice = item.price,
                    referenceId = destinationBranch,
                    notes = reason
                )
            } catch (e: Exception) {
                android.util.Log.e("PharmacyViewModel", "performBranchTransfer failed: ${e.localizedMessage}")
            }
        }
    }

    fun performBulkBranchTransfer(items: List<Pair<InventoryItem, Int>>, destinationBranch: String, reason: String) {
        for ((item, qty) in items) {
            performBranchTransfer(item, qty, destinationBranch, reason)
        }
    }

    fun performReturn(
        item: InventoryItem,
        qty: Int = 0,
        customerName: String = "",
        reason: String = "",
        quantity: Int = qty,
        targetBatchId: Int? = null,
        targetBatchGlobalId: String? = null
    ) {
        val effectiveQty = if (quantity != 0) quantity else qty
        viewModelScope.launch(Dispatchers.IO) {
            try {
                require(effectiveQty > 0) { "Return quantity must be greater than zero." }
                val now = System.currentTimeMillis()
                val itemBranchId = item.branchId.ifBlank { _currentPharmacistBranchId.value ?: "" }
                val itemUserUid = getCurrentUserUid()
                require(itemBranchId.isNotBlank()) { "An active branch is required to process a customer return." }
                require(itemUserUid.isNotBlank()) { "An authenticated user is required to process a customer return." }

                val targetBatch: com.example.data.InventoryBatch? = if (targetBatchId != null && targetBatchId > 0) {
                    repository.getBatchById(targetBatchId)
                } else if (!targetBatchGlobalId.isNullOrBlank()) {
                    repository.getBatchByGlobalId(targetBatchGlobalId)
                } else {
                    null
                }

                // Returned stock must be assigned to a known, saleable batch. Do not
                // increase parent stock without a batch expiry and traceable identity.
                requireNotNull(targetBatch) {
                    "Select the original sale batch before accepting this return. Unassigned returns cannot be added to saleable stock."
                }
                require(targetBatch.inventoryItemId == item.id) {
                    "The selected return batch does not belong to this inventory item."
                }
                require(targetBatch.branchId == itemBranchId) {
                    "The selected return batch belongs to a different branch."
                }
                require(
                    targetBatch.status == com.example.data.BatchStatus.ACTIVE ||
                        targetBatch.status == com.example.data.BatchStatus.DEPLETED
                ) {
                    "The selected batch is not eligible for a customer return. Quarantined, expired or damaged stock cannot be restored."
                }
                require(com.example.data.InventoryExpiryRules.isSaleable(targetBatch.expiryDate, now)) {
                    "The selected batch is expired and cannot be restored to saleable stock."
                }

                val mutatedBatch = targetBatch.copy(
                    stockQuantity = targetBatch.stockQuantity + effectiveQty,
                    status = com.example.data.BatchStatus.ACTIVE,
                    updatedAt = now,
                    originatingUserUid = itemUserUid
                )
                val allBatches = repository.getBatchesForItemAndBranchDirect(item.id, itemBranchId)
                val newRollUp = allBatches.sumOf {
                    if (it.id == mutatedBatch.id) mutatedBatch.stockQuantity else it.stockQuantity
                }.coerceAtLeast(0)
                val updatedItem = item.copy(
                    branchId = itemBranchId,
                    stockQuantity = newRollUp,
                    lastUpdated = now
                )
                val transactionId = java.util.UUID.randomUUID().toString()
                val ledgerEntry = com.example.data.InventoryLedgerEntry(
                    inventoryItemId = item.id,
                    itemName = item.name,
                    batchNumber = mutatedBatch.batchNumber,
                    transactionType = "RETURN",
                    debitAccount = "STORE_INVENTORY",
                    creditAccount = "CUSTOMER_RETURNS",
                    quantity = effectiveQty,
                    unitPrice = item.price,
                    totalValue = effectiveQty * item.price,
                    referenceId = "CUSTOMER_RETURN_$transactionId",
                    actorName = _currentPharmacistName.value ?: "Pharmacist",
                    notes = listOf(customerName, reason).filter { it.isNotBlank() }.joinToString(" — "),
                    branchId = itemBranchId,
                    timestamp = now
                )
                val payload = mapOf<String, Any>(
                    "id" to updatedItem.id,
                    "name" to updatedItem.name,
                    "brand" to updatedItem.brand,
                    "category" to updatedItem.category,
                    "price" to updatedItem.price,
                    "stockQuantity" to updatedItem.stockQuantity,
                    "minRequiredStock" to updatedItem.minRequiredStock,
                    "expiryDate" to updatedItem.expiryDate,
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
                    payloadJson = org.json.JSONObject(payload).toString(),
                    originatingUserUid = itemUserUid,
                    clientTransactionId = transactionId
                )
                repository.executeInventoryBatchMutationTransaction(
                    updatedItem,
                    listOf(mutatedBatch),
                    ledgerEntry,
                    outboxRecord
                )
            } catch (e: Exception) {
                android.util.Log.e("PharmacyViewModel", "performReturn failed: ${e.localizedMessage}", e)
            }
        }
    }

    fun performExpiryWriteOff(item: InventoryItem, qty: Int, reason: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                require(qty > 0) { "Expiry write-off quantity must be greater than zero." }
                val now = System.currentTimeMillis()
                val itemBranchId = item.branchId.ifBlank { _currentPharmacistBranchId.value ?: "" }
                val itemUserUid = getCurrentUserUid()
                require(itemBranchId.isNotBlank()) { "An active branch is required for an expiry write-off." }
                require(itemUserUid.isNotBlank()) { "An authenticated user is required for an expiry write-off." }

                val expiredBatches = repository.getBatchesForItemAndBranchDirect(item.id, itemBranchId)
                    .filter {
                        it.stockQuantity > 0 &&
                            (it.status == com.example.data.BatchStatus.EXPIRED ||
                                (it.status == com.example.data.BatchStatus.ACTIVE &&
                                    !com.example.data.InventoryExpiryRules.isSaleable(it.expiryDate, now)))
                    }
                    .sortedBy { it.expiryDate }
                val expiredAvailable = expiredBatches.sumOf { it.stockQuantity }
                require(expiredAvailable >= qty) {
                    "Insufficient expired batch stock. Expired stock available: $expiredAvailable; requested write-off: $qty."
                }

                var remaining = qty
                val mutatedBatches = expiredBatches.mapNotNull { batch ->
                    if (remaining <= 0) return@mapNotNull null
                    val deduction = minOf(batch.stockQuantity, remaining)
                    remaining -= deduction
                    batch.copy(
                        stockQuantity = batch.stockQuantity - deduction,
                        status = com.example.data.BatchStatus.EXPIRED,
                        updatedAt = now,
                        originatingUserUid = itemUserUid
                    )
                }
                check(remaining == 0) { "Could not allocate the full expiry write-off across expired batches." }

                val transactionId = java.util.UUID.randomUUID().toString()
                val updated = item.copy(
                    branchId = itemBranchId,
                    stockQuantity = (item.stockQuantity - qty).coerceAtLeast(0),
                    lastUpdated = now
                )
                val payload = mapOf<String, Any>(
                    "id" to updated.id,
                    "name" to updated.name,
                    "brand" to updated.brand,
                    "category" to updated.category,
                    "price" to updated.price,
                    "stockQuantity" to updated.stockQuantity,
                    "minRequiredStock" to updated.minRequiredStock,
                    "expiryDate" to updated.expiryDate,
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
                    payloadJson = org.json.JSONObject(payload).toString(),
                    originatingUserUid = itemUserUid,
                    clientTransactionId = transactionId
                )
                val ledgerEntry = com.example.data.InventoryLedgerEntry(
                    inventoryItemId = item.id,
                    itemName = item.name,
                    batchNumber = mutatedBatches.joinToString(", ") { it.batchNumber },
                    transactionType = "EXPIRY_WRITEOFF",
                    debitAccount = "EXPIRY_EXPENSE",
                    creditAccount = "STORE_INVENTORY",
                    quantity = qty,
                    unitPrice = item.price,
                    totalValue = qty * item.price,
                    referenceId = "EXPIRY_WRITEOFF_$transactionId",
                    actorName = _currentPharmacistName.value ?: "Pharmacist",
                    notes = reason,
                    branchId = itemBranchId,
                    timestamp = now
                )
                repository.executeInventoryBatchMutationTransaction(
                    updated,
                    mutatedBatches,
                    ledgerEntry,
                    outboxRecord
                )
            } catch (e: Exception) {
                android.util.Log.e("PharmacyViewModel", "performExpiryWriteOff failed: ${e.localizedMessage}", e)
            }
        }
    }

    fun logAuditTrail(action: String, details: String, affectedId: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val log = AdminAuditLog(
                    adminName = _currentPharmacistName.value ?: "system",
                    actionPerformed = action,
                    reason = details,
                    timestamp = System.currentTimeMillis(),
                    affectedNodeId = affectedId
                )
                repository.insertAdminAuditLog(log)
            } catch (e: Exception) {
                android.util.Log.e("PharmacyViewModel", "logAuditTrail error: ${e.localizedMessage}")
            }
        }
    }

    fun claimDispenseSession(sessionId: String): kotlinx.coroutines.Job =
        viewModelScope.launch(Dispatchers.IO) {
            _dispenseSessionActionState.value = DispenseSessionActionState.Loading
            try {
                val branchId = getActiveBranchId()
                val uid = getCurrentUserUid()
                val name = _currentPharmacistName.value.orEmpty()
                require(branchId.isNotBlank()) { "Active branch is required to claim a dispensing session" }
                require(uid.isNotBlank()) { "Authenticated user is required to claim a dispensing session" }
                val current = repository.pharmacyDao.getDispenseSessionForBranch(branchId, sessionId)
                    ?: throw IllegalStateException("Dispensing session not found in active branch")
                require(current.status == "ACTIVE") { "Only active dispensing sessions can be claimed" }
                if (current.claimedByUid == uid) {
                    _activeDispenseSessionId.value = sessionId
                    prefs.edit().putString("active_dispense_session_id", sessionId).apply()
                    _dispenseSessionActionState.value = DispenseSessionActionState.Success(sessionId, "CLAIM")
                    return@launch
                }
                require(current.claimedByUid.isNullOrBlank()) {
                    "Dispensing session is already claimed by another pharmacist"
                }
                val sessionTx = java.util.UUID.randomUUID().toString()
                val activityTx = java.util.UUID.randomUUID().toString()
                val activity = DispenseActivity(
                    sessionId = sessionId, branchId = branchId, actorUid = uid, actorName = name,
                    eventType = "SESSION_CLAIMED", createdAt = System.currentTimeMillis(),
                    clientTransactionId = activityTx, originatingUserUid = uid
                )
                val sessionOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId, entityType = "DISPENSE_SESSION", entityId = sessionId,
                    operationType = "UPSERT",
                    payloadJson = DispenseWorkspaceMapper.json(DispenseWorkspaceMapper.sessionMap(current)),
                    clientTransactionId = sessionTx, originatingUserUid = uid
                )
                val activityOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId, entityType = "DISPENSE_ACTIVITY", entityId = activity.globalId,
                    operationType = "UPSERT",
                    payloadJson = DispenseWorkspaceMapper.json(DispenseWorkspaceMapper.activityMap(activity)),
                    clientTransactionId = activityTx, originatingUserUid = uid
                )
                repository.claimDispenseSessionWithOutboxes(
                    sessionId, branchId, uid, name, sessionOutbox, activity, activityOutbox
                )
                _activeDispenseSessionId.value = sessionId
                prefs.edit().putString("active_dispense_session_id", sessionId).apply()
                reloadDispenseCartFromSession(sessionId, branchId)
                _dispenseSessionActionState.value = DispenseSessionActionState.Success(sessionId, "CLAIM")
            } catch (e: Exception) {
                _dispenseSessionActionState.value = DispenseSessionActionState.Error(
                    e.message?.takeIf { it.isNotBlank() } ?: "Unable to claim dispensing session"
                )
                android.util.Log.w("PharmacyViewModel", "Unable to claim dispensing session $sessionId: ${e.localizedMessage}")
            }
        }

    fun releaseDispenseSession(sessionId: String): kotlinx.coroutines.Job =
        viewModelScope.launch(Dispatchers.IO) {
            _dispenseSessionActionState.value = DispenseSessionActionState.Loading
            try {
                val branchId = getActiveBranchId()
                val uid = getCurrentUserUid()
                val name = _currentPharmacistName.value.orEmpty()
                require(branchId.isNotBlank()) { "Active branch is required to release a dispensing session" }
                require(uid.isNotBlank()) { "Authenticated user is required to release a dispensing session" }
                val current = repository.pharmacyDao.getDispenseSessionForBranch(branchId, sessionId)
                    ?: throw IllegalStateException("Dispensing session not found in active branch")
                val currentClaimant = current.claimedByUid
                if (currentClaimant.isNullOrBlank()) {
                    _dispenseSessionActionState.value = DispenseSessionActionState.Success(sessionId, "RELEASE")
                    return@launch
                }
                val allowManagerOverride = _currentPharmacistRole.value?.equals("Branch Manager", ignoreCase = true) == true ||
                    isCurrentUserAdmin()
                require(currentClaimant == uid || allowManagerOverride) {
                    "Only the current claimant or an authorized branch manager can release this dispensing session"
                }
                val sessionTx = java.util.UUID.randomUUID().toString()
                val activityTx = java.util.UUID.randomUUID().toString()
                val activity = DispenseActivity(
                    sessionId = sessionId, branchId = branchId, actorUid = uid, actorName = name,
                    eventType = "SESSION_RELEASED", createdAt = System.currentTimeMillis(),
                    clientTransactionId = activityTx, originatingUserUid = uid
                )
                val sessionOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId, entityType = "DISPENSE_SESSION", entityId = sessionId,
                    operationType = "UPSERT",
                    payloadJson = DispenseWorkspaceMapper.json(DispenseWorkspaceMapper.sessionMap(current)),
                    clientTransactionId = sessionTx, originatingUserUid = uid
                )
                val activityOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId, entityType = "DISPENSE_ACTIVITY", entityId = activity.globalId,
                    operationType = "UPSERT",
                    payloadJson = DispenseWorkspaceMapper.json(DispenseWorkspaceMapper.activityMap(activity)),
                    clientTransactionId = activityTx, originatingUserUid = uid
                )
                repository.releaseDispenseSessionWithOutboxes(
                    sessionId, branchId, uid, allowManagerOverride, sessionOutbox, activity, activityOutbox
                )
                if (_activeDispenseSessionId.value == sessionId) {
                    _activeDispenseSessionId.value = null
                    _cart.value = emptyList()
                    prefs.edit().remove("active_dispense_session_id").apply()
                }
                _dispenseSessionActionState.value = DispenseSessionActionState.Success(sessionId, "RELEASE")
            } catch (e: Exception) {
                _dispenseSessionActionState.value = DispenseSessionActionState.Error(
                    e.message?.takeIf { it.isNotBlank() } ?: "Unable to release dispensing session"
                )
                android.util.Log.w("PharmacyViewModel", "Unable to release dispensing session $sessionId: ${e.localizedMessage}")
            }
        }

    fun endDispenseSession(sessionId: String): kotlinx.coroutines.Job =
        viewModelScope.launch(Dispatchers.IO) {
            _dispenseSessionActionState.value = DispenseSessionActionState.Loading
            try {
                val branchId = getActiveBranchId()
                val uid = getCurrentUserUid()
                val name = _currentPharmacistName.value.orEmpty()
                require(branchId.isNotBlank() && uid.isNotBlank()) { "An active branch and authenticated user are required" }
                val current = repository.pharmacyDao.getDispenseSessionForBranch(branchId, sessionId)
                    ?: throw IllegalStateException("Dispensing session not found in active branch")
                val managerOverride = _currentPharmacistRole.value?.equals("Branch Manager", true) == true || isCurrentUserAdmin()
                require(current.createdByUid == uid || current.claimedByUid == uid || managerOverride) {
                    "Only the session creator, current pharmacist, or an authorised branch manager can end this session"
                }
                val now = System.currentTimeMillis()
                val sessionTx = java.util.UUID.randomUUID().toString()
                val activityTx = java.util.UUID.randomUUID().toString()
                val activity = DispenseActivity(
                    sessionId = sessionId, branchId = branchId, actorUid = uid, actorName = name,
                    eventType = "SESSION_CANCELLED", createdAt = now,
                    clientTransactionId = activityTx, originatingUserUid = uid
                )
                val sessionOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId, entityType = "DISPENSE_SESSION", entityId = sessionId,
                    operationType = "UPSERT",
                    payloadJson = DispenseWorkspaceMapper.json(DispenseWorkspaceMapper.sessionMap(current)),
                    clientTransactionId = sessionTx, originatingUserUid = uid
                )
                val activityOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId, entityType = "DISPENSE_ACTIVITY", entityId = activity.globalId,
                    operationType = "UPSERT",
                    payloadJson = DispenseWorkspaceMapper.json(DispenseWorkspaceMapper.activityMap(activity)),
                    clientTransactionId = activityTx, originatingUserUid = uid
                )
                repository.cancelDispenseSessionWithOutboxes(
                    sessionId, branchId, uid, managerOverride, sessionOutbox, activity, activityOutbox
                )
                if (_activeDispenseSessionId.value == sessionId) {
                    _activeDispenseSessionId.value = null
                    _cart.value = emptyList()
                    prefs.edit().remove("active_dispense_session_id").apply()
                }
                _dispenseSessionActionState.value = DispenseSessionActionState.Success(sessionId, "CANCEL")
            } catch (e: Exception) {
                _dispenseSessionActionState.value = PharmacyViewModel.DispenseSessionActionState.Error(
                    e.message?.takeIf { it.isNotBlank() } ?: "Unable to end dispensing session"
                )
                android.util.Log.w("PharmacyViewModel", "Unable to end dispensing session $sessionId: ${e.localizedMessage}")
            }
        }

    private suspend fun reconcileRemoteDispenseWorkspace(
        sessionMaps: List<Map<String, Any>>,
        itemMaps: List<Map<String, Any>>,
        activityMaps: List<Map<String, Any>>
    ) {
        val branchId = _currentPharmacistBranchId.value?.takeIf { it.isNotBlank() } ?: return

        sessionMaps.forEach { payload ->
            DispenseWorkspaceMapper.sessionFromMap(payload)
                ?.takeIf { it.branchId == branchId }
                ?.let { session ->
                    runCatching { repository.ingestRemoteDispenseSession(session) }
                        .onFailure { error ->
                            android.util.Log.w(
                                "PharmacyViewModel",
                                "Remote dispense session reconciliation skipped: ${error.localizedMessage}"
                            )
                        }
                }
        }

        itemMaps.forEach { payload ->
            DispenseWorkspaceMapper.itemFromMap(payload)
                ?.takeIf { it.branchId == branchId }
                ?.let { item ->
                    runCatching { repository.ingestRemoteDispenseItem(item) }
                        .onFailure { error ->
                            android.util.Log.w(
                                "PharmacyViewModel",
                                "Remote dispense item reconciliation skipped: ${error.localizedMessage}"
                            )
                        }
                }
        }

        activityMaps.forEach { payload ->
            DispenseWorkspaceMapper.activityFromMap(payload)
                ?.takeIf { it.branchId == branchId }
                ?.let { activity ->
                    runCatching { repository.ingestRemoteDispenseActivity(activity) }
                        .onFailure { error ->
                            android.util.Log.w(
                                "PharmacyViewModel",
                                "Remote dispense activity reconciliation skipped: ${error.localizedMessage}"
                            )
                        }
                }
        }
    }

    fun setupBranchRealtimeSync(branchId: String) {
        if (branchId.isNotBlank()) {
            _currentPharmacistBranchId.value = branchId
            restoreActiveDispenseSessionFromLocal()
        }
    }

    fun syncEntityToFirestore(collection: String, docId: String, data: Map<String, Any>) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (collection == "branch_operation_tasks") {
                    val taskGlobalId = (data["taskGlobalId"] as? String)?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException(
                            "Task sync requires taskGlobalId; numeric Room IDs are installation-local."
                        )
                    val branchId = (data["branchId"] as? String)?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException("Task sync requires branchId.")
                    val stableDocId = "${branchId}_${taskGlobalId}"
                    repository.upsertRemoteDocument(
                        "branch_operation_tasks",
                        stableDocId,
                        data + ("remoteDocumentId" to stableDocId)
                    )
                } else if (collection == "branch_inventory") {
                    val localId = (data["inventoryItemId"] as? Number)?.toInt()
                        ?: (data["id"] as? Number)?.toInt()
                        ?: docId.toIntOrNull()
                    val localItem = localId?.let { repository.getInventoryItemById(it) }
                    val enrichedData = if (localItem != null) {
                        data + mapOf(
                            "id" to localItem.id,
                            "inventoryItemId" to localItem.id,
                            "globalId" to localItem.globalId,
                            "remoteDocumentId" to "${localItem.branchId}_${localItem.id}",
                            "branchId" to localItem.branchId,
                            "originatingUserUid" to localItem.originatingUserUid
                        )
                    } else {
                        data
                    }
                    val stableDocId = (enrichedData["remoteDocumentId"] as? String)
                        ?.takeIf { it.isNotBlank() }
                        ?: docId
                    repository.upsertRemoteDocument("branch_inventory", stableDocId, enrichedData)
                } else {
                    repository.upsertRemoteDocument(collection, docId, data)
                }
            } catch (e: Exception) {
                android.util.Log.e("PharmacyViewModel", "syncEntityToFirestore failed: ${e.localizedMessage}")
            }
        }
    }

    fun deleteEntityFromFirestore(collection: String, docId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                repository.deleteRemoteDocument(collection, docId)
            } catch (e: Exception) {
                android.util.Log.e("PharmacyViewModel", "deleteEntityFromFirestore failed: ${e.localizedMessage}")
            }
        }
    }

    fun syncCustomerToBranch(customer: Customer, branchId: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            val targetBranch = branchId.ifBlank { _currentPharmacistBranchId.value ?: customer.branchId }
            val userUid = getCurrentUserUid()
            val clientTxId = java.util.UUID.randomUUID().toString()
            val payload = mapOf(
                "id" to customer.id,
                "globalId" to customer.globalId,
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
                "branchId" to targetBranch,
                "originatingUserUid" to userUid,
                "clientTransactionId" to clientTxId
            )
            val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                branchId = targetBranch,
                entityType = "CUSTOMER",
                entityId = customer.id.toString(),
                operationType = "UPSERT",
                payloadJson = org.json.JSONObject(payload).toString(),
                clientTransactionId = clientTxId,
                originatingUserUid = userUid
            )
            repository.executeCustomerUpsertTransaction(customer, targetBranch, userUid, clientTxId, outboxRecord)
        }
    }

    fun syncCustomerMedicationToBranch(medication: CustomerMedication, branchId: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            val targetBranch = branchId.ifBlank { _currentPharmacistBranchId.value ?: medication.branchId }
            val userUid = getCurrentUserUid()
            if (
                targetBranch.isBlank() ||
                targetBranch != medication.branchId ||
                userUid.isBlank() ||
                userUid != medication.originatingUserUid ||
                medication.globalId.isBlank()
            ) {
                android.util.Log.w(
                    "PharmacyViewModel",
                    "Medication sync blocked: branch, actor, or stable medication identity mismatch"
                )
                return@launch
            }

            val mutationTransactionId = "CUSTOMER_MEDICATION_SYNC_" + java.util.UUID.randomUUID()
            val payload = mapOf(
                "id" to medication.id,
                "globalId" to medication.globalId,
                "clientTransactionId" to medication.clientTransactionId,
                "customerId" to medication.customerId,
                "customerGlobalId" to medication.customerGlobalId,
                "inventoryItemId" to medication.inventoryItemId,
                "canonicalProductId" to medication.canonicalProductId,
                "medicationName" to medication.medicationName,
                "customDosage" to medication.customDosage,
                "cost" to medication.cost,
                "cycleDays" to medication.cycleDays,
                "nextRefillDate" to medication.nextRefillDate,
                "dateAdded" to medication.dateAdded,
                "branchId" to medication.branchId,
                "originatingUserUid" to medication.originatingUserUid,
                "version" to medication.version
            )
            val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                branchId = targetBranch,
                entityType = "CUSTOMER_MEDICATION",
                entityId = medication.globalId,
                operationType = "UPSERT",
                payloadJson = org.json.JSONObject(payload).toString(),
                clientTransactionId = mutationTransactionId,
                originatingUserUid = userUid
            )
            repository.updateCustomerMedicationAndOutbox(medication, outboxRecord)
            triggerImmediateSync()
        }
    }

    fun syncClinicalInterventionToBranch(intervention: ClinicalIntervention, branchId: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            val targetBranch = branchId.ifBlank { _currentPharmacistBranchId.value ?: intervention.branchId }
            val userUid = getCurrentUserUid()
            val clientTxId = java.util.UUID.randomUUID().toString()
            val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                branchId = targetBranch,
                entityType = "CLINICAL_INTERVENTION",
                entityId = intervention.globalId,
                operationType = "UPSERT",
                payloadJson = "{}",
                clientTransactionId = clientTxId,
                originatingUserUid = userUid
            )
            repository.executeClinicalInterventionTransaction(intervention, targetBranch, userUid, clientTxId, outboxRecord)
        }
    }

    fun getCurrentUserEmail(): String? {
        return authRepository.getCurrentUser()?.email
            ?: prefs.getString("cached_email", null)?.takeIf { it.isNotBlank() }
    }

    fun getDeviceModel(): String {
        return android.os.Build.MODEL
    }

    suspend fun getNodeSyncedData(nodeId: String): Triple<List<Map<String, Any>>, List<Map<String, Any>>, List<Map<String, Any>>> {
        return withContext(Dispatchers.IO) {
            val customers = repository.getCustomersForBranchDirect(nodeId).map { c ->
                mapOf<String, Any>(
                    "id" to c.id,
                    "globalId" to c.globalId,
                    "branchId" to c.branchId,
                    "fullName" to c.name,
                    "phoneNumber" to c.phoneNumber,
                    "dateAdded" to c.dateAdded
                )
            }
            val meds = repository.getCustomerMedicationsByBranchDirect(nodeId).map { m ->
                mapOf<String, Any>(
                    "id" to m.id,
                    "globalId" to m.globalId,
                    "branchId" to m.branchId,
                    "customerId" to m.customerId,
                    "medicationName" to m.medicationName,
                    "customDosage" to m.customDosage,
                    "cost" to m.cost,
                    "cycleDays" to m.cycleDays,
                    "nextRefillDate" to m.nextRefillDate
                )
            }
            val ints = repository.getClinicalInterventionsByBranchDirect(nodeId).map { i ->
                mapOf<String, Any>(
                    "id" to i.id,
                    "globalId" to i.globalId,
                    "branchId" to i.branchId,
                    "customerId" to i.customerId,
                    "presentation" to i.presentation,
                    "testResults" to i.testResults,
                    "recommendation" to i.recommendation,
                    "currentStatus" to i.currentStatus,
                    "dateAdded" to i.dateAdded
                )
            }
            Triple(customers, meds, ints)
        }
    }

    fun updateBranchFeatures(branchId: String, features: Map<String, Boolean>, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        viewModelScope.launch(Dispatchers.IO) {
            val callerUid = getCurrentUserUid()
            val result = repository.updateBranchFeatures(callerUid, branchId, features)
            withContext(Dispatchers.Main) {
                result.fold(
                    onSuccess = { onResult(true, "Branch features updated successfully.") },
                    onFailure = { onResult(false, it.localizedMessage ?: "Failed to update branch features.") }
                )
            }
        }
    }

    fun deleteBranch(branchId: String, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        viewModelScope.launch(Dispatchers.IO) {
            val callerUid = getCurrentUserUid()
            val result = repository.deleteBranch(callerUid, branchId)
            withContext(Dispatchers.Main) {
                result.fold(
                    onSuccess = { onResult(true, "Branch deleted successfully.") },
                    onFailure = { onResult(false, it.localizedMessage ?: "Failed to delete branch.") }
                )
            }
        }
    }

    fun renameActiveBranch(
        name: String,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val cleanName = name.trim()
        val cleanBranchId = getActiveBranchId().trim()
        if (cleanName.isBlank()) {
            onResult(false, "Pharmacy name cannot be blank.")
            return
        }
        if (cleanBranchId.isBlank()) {
            onResult(false, "No active pharmacy branch is configured.")
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            val branchDoc = repository.getRemoteDocument("branches", cleanBranchId).getOrNull()
            val existingLga = sequenceOf(
                branchDoc?.get("lga") as? String,
                branchDoc?.get("city") as? String,
                branchDoc?.get("location") as? String
            ).map { it?.trim().orEmpty() }.firstOrNull { it.isNotBlank() }.orEmpty()
            val existingState = (branchDoc?.get("state") as? String)?.trim().orEmpty()

            val result = repository.updateBranchDetails(
                getCurrentUserUid(),
                cleanBranchId,
                cleanName,
                existingLga,
                existingState
            )

            withContext(Dispatchers.Main) {
                result.fold(
                    onSuccess = {
                        _currentPharmacistBranchName.value = cleanName
                        prefs.edit()
                            .putString("cached_branch_id", cleanBranchId)
                            .putString("cached_branch_name", cleanName)
                            .apply()
                        onResult(true, "Pharmacy name updated successfully.")
                    },
                    onFailure = {
                        onResult(false, it.localizedMessage ?: "Failed to update pharmacy name.")
                    }
                )
            }
        }
    }

    fun updateBranchDetails(
        branchId: String,
        name: String,
        state: String = "",
        lga: String = "",
        address: String = "",
        phone: String = "",
        email: String = "",
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val callerUid = getCurrentUserUid()
            val result = repository.updateBranchDetails(callerUid, branchId, name, lga, state)
            withContext(Dispatchers.Main) {
                result.fold(
                    onSuccess = { onResult(true, "Branch details updated successfully.") },
                    onFailure = { onResult(false, it.localizedMessage ?: "Failed to update branch details.") }
                )
            }
        }
    }

    fun appointManager(
        branchId: String,
        branchName: String = "",
        userUid: String = "",
        userName: String = "",
        userEmail: String = "",
        pharmacistUid: String = "",
        pharmacistName: String = "",
        pharmacistEmail: String = "",
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val effectiveUid = if (userUid.isNotBlank()) userUid else pharmacistUid
        val effectiveName = if (userName.isNotBlank()) userName else pharmacistName
        val effectiveEmail = if (userEmail.isNotBlank()) userEmail else pharmacistEmail
        viewModelScope.launch(Dispatchers.IO) {
            val callerUid = getCurrentUserUid()
            val result = repository.appointManager(callerUid, branchId, branchName, effectiveUid, effectiveName, effectiveEmail)
            withContext(Dispatchers.Main) {
                result.fold(
                    onSuccess = { onResult(true, "Manager appointed successfully.") },
                    onFailure = { onResult(false, it.localizedMessage ?: "Failed to appoint manager.") }
                )
            }
        }
    }

    fun deletePharmacist(
        userUid: String? = "",
        userName: String? = "",
        userEmail: String? = "",
        branchId: String? = "",
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val targetUid = userUid ?: ""
            if (targetUid.isBlank()) {
                withContext(Dispatchers.Main) { onResult(false, "Pharmacist UID cannot be empty.") }
                return@launch
            }
            val result = repository.deletePharmacist(targetUid, branchId, null)
            withContext(Dispatchers.Main) {
                result.fold(
                    onSuccess = { onResult(true, "Pharmacist removed successfully.") },
                    onFailure = { onResult(false, it.localizedMessage ?: "Failed to remove pharmacist.") }
                )
            }
        }
    }

    fun updateStaffRoleOrApproval(
        userUid: String? = "",
        role: String = "",
        isApproved: Boolean = true,
        userEmail: String? = "",
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val targetUid = userUid ?: ""
            if (targetUid.isBlank()) {
                withContext(Dispatchers.Main) { onResult(false, "User UID cannot be empty.") }
                return@launch
            }
            val targetRole = if (role.isBlank()) "Pharmacist" else role
            val activeBranch = _currentPharmacistBranchId.value
            val result = repository.updateStaffCredentials(targetUid, userEmail, targetRole, isApproved, activeBranch)
            withContext(Dispatchers.Main) {
                result.fold(
                    onSuccess = { onResult(true, "Staff role updated successfully.") },
                    onFailure = { onResult(false, it.localizedMessage ?: "Failed to update staff credentials.") }
                )
            }
        }
    }

    fun deleteDeviceConfig(deviceId: String, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = repository.deleteDeviceNode(deviceId)
            withContext(Dispatchers.Main) {
                result.fold(
                    onSuccess = { onResult(true, "Device configuration removed.") },
                    onFailure = { onResult(false, it.localizedMessage ?: "Failed to delete device config.") }
                )
            }
        }
    }

    fun claimExpiryAlert(alertId: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val currentAlerts = customerAlerts.value
            val alert = currentAlerts.find { it.id == alertId }
            if (alert != null) {
                val updated = alert.copy(status = "Sent")
                repository.insertCustomerAlert(updated)
            }
        }
    }

    fun claimExpiryAlert(item: InventoryItem, staffName: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            val actor = staffName.ifBlank { _currentPharmacistName.value ?: "Pharmacist" }
            val claim = ExpiryAlertClaim(
                inventoryItemId = item.id,
                medicationName = item.name,
                batchNumber = item.batchNumber,
                expiryDate = item.expiryDate,
                claimedByStaffName = actor,
                claimTimestamp = System.currentTimeMillis(),
                status = "CLAIMED"
            )
            repository.insertExpiryAlertClaim(claim)
        }
    }

    fun resolveExpiryAlert(alertId: Int) {
        claimExpiryAlert(alertId)
    }

    fun resolveExpiryAlert(item: InventoryItem, staffName: String = "", actionType: String = "", notes: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            val actor = staffName.ifBlank { _currentPharmacistName.value ?: "Pharmacist" }
            val claim = ExpiryAlertClaim(
                inventoryItemId = item.id,
                medicationName = item.name,
                batchNumber = item.batchNumber,
                expiryDate = item.expiryDate,
                claimedByStaffName = actor,
                claimTimestamp = System.currentTimeMillis(),
                status = "RESOLVED",
                actionTaken = actionType,
                actionDetails = notes,
                actionTimestamp = System.currentTimeMillis()
            )
            repository.insertExpiryAlertClaim(claim)
        }
    }

    fun joinBranch(
        branchCode: String,
        requestedRole: String = "Pharmacist",
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val uid = getCurrentUserUid()
            val email = getCurrentUserEmail() ?: ""
            val authName = authRepository.getCurrentUser()?.displayName?.trim().orEmpty()
            val registrationPrefs = getApplication<Application>()
                .getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
            val pendingName = if (
                registrationPrefs.getString("pending_display_name_uid", null) == uid
            ) {
                registrationPrefs.getString("pending_display_name", null)?.trim().orEmpty()
            } else {
                ""
            }
            val cachedName = _currentPharmacistName.value?.trim().orEmpty()
            val name = sequenceOf(authName, pendingName, cachedName)
                .firstOrNull { it.isNotBlank() && !it.equals("Staff Pharmacist", true) && !it.equals("Staff Member", true) }
                ?: email.substringBefore("@").replace('.', ' ').replace('_', ' ').replace('-', ' ').trim()
                    .ifBlank { "Staff Member" }
            val phone = _currentPharmacistPhone.value ?: ""
            val currentDeviceId = deviceId
            val deviceModel = getDeviceModel()
            val cleanBranchCode = branchCode.trim().uppercase()
            val cleanRequestedRole = requestedRole.trim().ifBlank { "Pharmacist" }
            val result = repository.joinBranch(
                uid = uid,
                email = email,
                displayName = name,
                phoneNumber = phone,
                branchCode = cleanBranchCode,
                deviceId = currentDeviceId,
                deviceModel = deviceModel,
                requestedRole = cleanRequestedRole
            )
            withContext(Dispatchers.Main) {
                result.fold(
                    onSuccess = { outcome ->
                        when (outcome.status) {
                            com.example.data.remote.BranchJoinStatus.ALREADY_MEMBER -> {
                                // Persist the selected tenant before telling the wizard it can advance.
                                // Previously this only changed in-memory state and launched metadata sync
                                // asynchronously; MainActivity could still observe a blank active branch and
                                // reopen the setup wizard on the first attempt.
                                switchActiveBranch(cleanBranchCode, outcome.branchName) { switched, message ->
                                    if (switched) {
                                        onResult(true, "Joined branch " + outcome.branchName + " successfully.")
                                    } else {
                                        onResult(
                                            false,
                                            "Your membership is recognized, but the active branch could not be saved: " + message
                                        )
                                    }
                                }
                            }
                            com.example.data.remote.BranchJoinStatus.REQUEST_ALREADY_PENDING -> {
                                // A pending request is not an active branch session. Keep the caller on the
                                // branch-entry flow instead of navigating into a tenant the user cannot access.
                                onResult(false, "A join request for " + outcome.branchName + " is already pending approval.")
                            }
                            com.example.data.remote.BranchJoinStatus.REQUEST_SUBMITTED -> {
                                // Request submission must not be reported as successful entry into the pharmacy.
                                onResult(false, "Join request submitted for branch " + outcome.branchName + ". Pending approval.")
                            }
                        }
                    },
                    onFailure = { onResult(false, it.localizedMessage ?: "Failed to join branch.") }
                )
            }
        }
    }

    fun registerBranch(
        name: String,
        state: String = "",
        lga: String = "",
        address: String = "",
        phone: String = "",
        email: String = "",
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val uid = getCurrentUserUid()
            val userEmail = getCurrentUserEmail() ?: email
            val displayName = _currentPharmacistName.value ?: "Branch Manager"
            val userPhone = _currentPharmacistPhone.value ?: phone
            val currentDeviceId = deviceId
            val deviceModel = getDeviceModel()
            val result = repository.registerBranch(uid, userEmail, displayName, userPhone, name, lga, state, currentDeviceId, deviceModel)
            withContext(Dispatchers.Main) {
                result.fold(
                    onSuccess = { branchCode ->
                        _currentPharmacistBranchId.value = branchCode
                        onResult(true, "Branch $name registered successfully with code $branchCode.")
                    },
                    onFailure = { onResult(false, it.localizedMessage ?: "Failed to register branch.") }
                )
            }
        }
    }

    fun createBranch(
        name: String,
        state: String = "",
        lga: String = "",
        address: String = "",
        phone: String = "",
        email: String = "",
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        registerBranch(name, state, lga, address, phone, email, onResult)
    }

    fun approveBranchJoinRequest(
        userUid: String? = "",
        branchId: String? = "",
        userName: String? = "",
        requestedRole: String = "Pharmacist",
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val targetUid = userUid ?: ""
            val targetBranch = if (branchId.isNullOrBlank()) _currentPharmacistBranchId.value ?: "" else branchId
            if (targetUid.isBlank()) {
                withContext(Dispatchers.Main) { onResult(false, "User UID cannot be empty.") }
                return@launch
            }
            if (targetBranch.isBlank()) {
                withContext(Dispatchers.Main) { onResult(false, "Active branch is missing; cannot approve join request.") }
                return@launch
            }
            val result = repository.updateStaffCredentials(targetUid, null, requestedRole, true, targetBranch)
            withContext(Dispatchers.Main) {
                result.fold(
                    onSuccess = { onResult(true, "Request approved.") },
                    onFailure = { onResult(false, it.localizedMessage ?: "Failed to approve join request.") }
                )
            }
        }
    }

    fun updatePharmacistProfile(name: String, phone: String, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        _currentPharmacistName.value = name
        _currentPharmacistPhone.value = phone
        prefs.edit().putString("pharmacist_name", name).putString("pharmacist_phone", phone).apply()
        onResult(true, "Profile updated.")
    }

    fun switchActiveBranch(branchId: String, branchName: String = "", onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        viewModelScope.launch(Dispatchers.IO) {
            val uid = getCurrentUserUid()
            val cleanBranchId = branchId.trim()
            val pinnedBranchId = deviceRepository.getDeviceBranchId()?.trim().orEmpty()
            if (deviceRepository.isPinnedBranch() &&
                pinnedBranchId.isNotBlank() &&
                cleanBranchId != pinnedBranchId
            ) {
                withContext(Dispatchers.Main) {
                    onResult(
                        false,
                        "Terminal restricted: this device is pinned to branch $pinnedBranchId."
                    )
                }
                return@launch
            }
            val branchDoc = repository.getRemoteDocument("branches", cleanBranchId).getOrNull()
            val authoritativeName = (branchDoc?.get("name") as? String)?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: branchName.trim()

            val result = repository.switchActiveBranch(uid, cleanBranchId, authoritativeName)
            withContext(Dispatchers.Main) {
                result.fold(
                    onSuccess = {
                        _lastAuthDiagnostic.value = null
                        // Invalidate branch-scoped UI state before exposing the new tenant context.
                        branchGenerationToken.incrementAndGet()
                        _branchStaffList.value = emptyList()

                        _currentPharmacistBranchId.value = cleanBranchId
                        _currentPharmacistBranchName.value = authoritativeName.ifBlank { "Branch " + cleanBranchId }
                        _currentPharmacistBranchLocation.value = extractBranchLocation(branchDoc)
                        observeActiveBranchDisplayMetadata(cleanBranchId)
                        prefs.edit()
                            .putString("active_branch_id", cleanBranchId)
                            .putString("cached_branch_id", cleanBranchId)
                            .putString("cached_branch_name", _currentPharmacistBranchName.value)
                            .putString("cached_branch_location", _currentPharmacistBranchLocation.value)
                            .apply()
                        onResult(true, "Switched active branch to " + cleanBranchId + ".")
                    },
                    onFailure = { error ->
                        val origMsg = error.localizedMessage ?: "Failed to switch active branch."
                        viewModelScope.launch(Dispatchers.IO) {
                            val diagnostic = try {
                                compileAuthDiagnostic(
                                    failedOperation = "switchActiveBranch (registered_pharmacists update)",
                                    targetBranchId = cleanBranchId,
                                    originalError = origMsg
                                )
                            } catch (diagEx: Exception) {
                                BranchAuthDiagnostic(
                                    operation = "switchActiveBranch (registered_pharmacists update)",
                                    profileApproved = null,
                                    profileSuspended = null,
                                    rootBranchMatch = false,
                                    membershipExists = false,
                                    membershipApproved = null,
                                    membershipBranchMatch = false,
                                    originalError = origMsg,
                                    diagnosticError = diagEx.localizedMessage
                                )
                            }
                            withContext(Dispatchers.Main) {
                                _lastAuthDiagnostic.value = diagnostic
                                onResult(false, diagnostic.toDisplaySummary())
                            }
                        }
                    }
                )
            }
        }
    }

    internal suspend fun compileAuthDiagnostic(
        failedOperation: String,
        targetBranchId: String,
        originalError: String
    ): BranchAuthDiagnostic {
        val uid = getCurrentUserUid()
        val cleanBranchId = targetBranchId.trim().uppercase()
        var profileReadStatus = if (uid.isBlank()) "not attempted (no authenticated UID)" else "success"
        val profileResult = if (uid.isNotBlank()) {
            try {
                repository.getRemoteDocument("registered_pharmacists", uid).also { result ->
                    if (result.isFailure) {
                        profileReadStatus = safeDiagnosticReadStatus(result.exceptionOrNull())
                    } else if (result.getOrNull() == null) {
                        profileReadStatus = "not found"
                    }
                }
            } catch (e: Exception) {
                profileReadStatus = safeDiagnosticReadStatus(e)
                null
            }
        } else null
        val profileDoc = profileResult?.getOrNull()

        val profileApproved = profileDoc?.get("isApproved") as? Boolean
        val profileSuspended = profileDoc?.get("isSuspended") as? Boolean
        val rootBranchId = (profileDoc?.get("branchId") as? String)?.trim()?.uppercase()
        val rootBranchMatch = !rootBranchId.isNullOrBlank() && rootBranchId == cleanBranchId

        var membershipReadStatus = if (uid.isBlank()) "not attempted (no authenticated UID)" else "success"
        val branchAccessList = if (uid.isNotBlank()) {
            try {
                val result = repository.getUserBranchAccessRemote(uid)
                if (result.isFailure) membershipReadStatus = safeDiagnosticReadStatus(result.exceptionOrNull())
                result.getOrNull().orEmpty()
            } catch (e: Exception) {
                membershipReadStatus = safeDiagnosticReadStatus(e)
                emptyList()
            }
        } else emptyList()

        val membershipDoc = branchAccessList.firstOrNull {
            val bId = (it["branchId"] as? String)?.trim()?.uppercase()
            val docId = (it["id"] as? String)?.trim()?.uppercase()
            bId == cleanBranchId || docId == cleanBranchId
        }

        val membershipExists = membershipDoc != null
        val membershipApproved = membershipDoc?.get("isApproved") as? Boolean
        val memBranchId = (membershipDoc?.get("branchId") as? String)?.trim()?.uppercase()
            ?: (membershipDoc?.get("id") as? String)?.trim()?.uppercase()
        val membershipBranchMatch = !memBranchId.isNullOrBlank() && memBranchId == cleanBranchId

        return BranchAuthDiagnostic(
            operation = failedOperation,
            profileApproved = profileApproved,
            profileSuspended = profileSuspended,
            rootBranchMatch = rootBranchMatch,
            membershipExists = membershipExists,
            membershipApproved = membershipApproved,
            membershipBranchMatch = membershipBranchMatch,
            originalError = originalError,
            diagnosticError = listOf(
                if (profileReadStatus != "success") "profile read: $profileReadStatus" else null,
                if (membershipReadStatus != "success") "membership read: $membershipReadStatus" else null
            ).filterNotNull().joinToString("; ").ifBlank { null },
            profileReadStatus = profileReadStatus,
            membershipReadStatus = membershipReadStatus
        )
    }

    private fun safeDiagnosticReadStatus(error: Throwable?): String {
        val message = error?.message.orEmpty().uppercase()
        return when {
            "PERMISSION_DENIED" in message || "INSUFFICIENT PERMISSIONS" in message -> "denied"
            "UNAVAILABLE" in message || "TIMEOUT" in message -> "unavailable"
            "UNAUTHENTICATED" in message -> "unauthenticated"
            else -> "failed"
        }
    }

    private fun extractBranchLocation(branch: Map<String, Any>?): String {
        if (branch == null) return ""
        return sequenceOf(
            branch["city"] as? String,
            branch["lga"] as? String,
            branch["location"] as? String
        ).map { it?.trim().orEmpty() }
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
    }

    /**
     * The branch document is the authoritative source for the pharmacy/branch display name.
     * registered_pharmacists.activeBranchName and local SharedPreferences are compatibility
     * caches only. Observe branches/{activeBranchId} so remote renames are reflected immediately
     * and a stale cached name cannot remain visible after Firestore supplies the branch.
     */
    /**
     * Explicitly opts the active branch in/out of the customer marketplace.
     * Authorization is rechecked against the canonical branch document before writing;
     * Firestore rules independently enforce creator/manager/admin authority.
     */
    fun setActiveBranchMarketplacePublication(enabled: Boolean, onFinished: (Boolean, String) -> Unit = { _, _ -> }) {
        val branchId = _currentPharmacistBranchId.value?.trim().orEmpty()
        val actorUid = getCurrentUserUid().trim()
        if (branchId.isBlank() || actorUid.isBlank()) {
            onFinished(false, "An authenticated active branch is required.")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!repository.isUserAuthorizedForBranchAdmin(actorUid, branchId)) {
                    withContext(Dispatchers.Main) { onFinished(false, "Only this branch's manager, creator, or a System Administrator can change publication.") }
                    return@launch
                }
                val branch = repository.getRemoteDocument("branches", branchId).getOrElse {
                    withContext(Dispatchers.Main) { onFinished(false, "Unable to verify the branch record: ${it.localizedMessage}") }
                    return@launch
                } ?: run {
                    withContext(Dispatchers.Main) { onFinished(false, "The active branch record could not be found.") }
                    return@launch
                }
                if (enabled && !com.example.data.canBranchOptIntoMarketplace(branch)) {
                    withContext(Dispatchers.Main) {
                        onFinished(false, "Complete the pharmacy identity, active branch name, city, and state before publishing.")
                    }
                    return@launch
                }
                val result = repository.updateRemoteDocumentFields(
                    "branches",
                    branchId,
                    mapOf(
                        "marketplaceEnabled" to enabled,
                        "marketplaceUpdatedAt" to System.currentTimeMillis(),
                        "marketplaceUpdatedBy" to actorUid
                    )
                )
                withContext(Dispatchers.Main) {
                    if (result.isSuccess) {
                        _isMarketplaceEnabled.value = enabled
                        onFinished(true, if (enabled) "Branch publication preference saved. Listings appear only when eligible stock is available." else "Branch removed from the customer marketplace.")
                    } else {
                        onFinished(false, "Could not save publication preference: ${result.exceptionOrNull()?.localizedMessage ?: "Unknown error"}")
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onFinished(false, "Could not update marketplace publication: ${e.localizedMessage ?: "Unknown error"}")
                }
            }
        }
    }

    fun linkLegacyBranchIdentity(onFinished: (Boolean, String) -> Unit = { _, _ -> }) {
        val branchId = _currentPharmacistBranchId.value?.trim().orEmpty()
        val branchName = _currentPharmacistBranchName.value?.trim().orEmpty()
        val actorUid = getCurrentUserUid().trim()
        if (branchId.isBlank() || actorUid.isBlank()) {
            onFinished(false, "An authenticated active branch is required.")
            return
        }
        if (!_isCurrentUserBranchCreator.value) {
            onFinished(false, "Only the original branch creator can establish pharmacy identity.")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val result = repository.linkLegacyBranchToOwnedPharmacy(actorUid, branchId, branchName)
            withContext(Dispatchers.Main) {
                result.fold(
                    onSuccess = { pharmacyId ->
                        _activeBranchPharmacyId.value = pharmacyId
                        onFinished(true, "Pharmacy workspace linked successfully.")
                    },
                    onFailure = { error -> onFinished(false, error.localizedMessage ?: "Could not link pharmacy identity.") }
                )
            }
        }
    }

    private fun observeActiveBranchDisplayMetadata(branchId: String) {
        activeBranchMetadataJob?.cancel()
        activeBranchMetadataJob = null

        val cleanBranchId = branchId.trim()
        _isMarketplaceEnabled.value = false
        _isRescueMarketplaceEnabled.value = false
        _activeBranchPharmacyId.value = null
        _isCurrentUserBranchCreator.value = false
        if (cleanBranchId.isBlank()) {
            _currentPharmacistBranchName.value = "Not Configured"
            _currentPharmacistBranchLocation.value = ""
            _isCurrentUserBranchCreator.value = false
            _isMarketplaceEnabled.value = false
            _isRescueMarketplaceEnabled.value = false
            _activeBranchPharmacyId.value = null
            return
        }

        activeBranchMetadataJob = viewModelScope.launch(Dispatchers.IO) {
            repository.observeBranchSettings(cleanBranchId)
                .catch {
                    android.util.Log.w(
                        "PharmacyViewModel",
                        "Active branch metadata observer failed for branch " + cleanBranchId
                    )
                }
                .collect { branch ->
                    withContext(Dispatchers.Main) {
                        if (branch == null) {
                            // Never fall back to another branch's cached name.
                            _currentPharmacistBranchName.value = "Branch " + cleanBranchId
                            _currentPharmacistBranchLocation.value = ""
                            _isMarketplaceEnabled.value = false
                            _isRescueMarketplaceEnabled.value = false
                            _activeBranchPharmacyId.value = null
                            return@withContext
                        }

                        val remoteName = (branch["name"] as? String)
                            ?.trim()
                            ?.takeIf { it.isNotBlank() }
                        val remoteLocation = extractBranchLocation(branch)
                        // Marketplace publication is a persisted branch-level setting.
                        // Never infer it from the local UI default or a pharmacist feature flag.
                        _isMarketplaceEnabled.value = com.example.data.isBranchMarketplacePublished(branch)
                        _isRescueMarketplaceEnabled.value = com.example.data.isBranchRescueMarketplaceEnabled(branch)
                        _activeBranchPharmacyId.value = (branch["pharmacyId"] as? String)?.trim()?.takeIf { it.isNotBlank() }
                        _isCurrentUserBranchCreator.value =
                            (branch["createdBy"] as? String)?.trim() == getCurrentUserUid()

                        _currentPharmacistBranchName.value =
                            remoteName ?: "Branch " + cleanBranchId
                        _currentPharmacistBranchLocation.value = remoteLocation

                        // Cache only metadata read from this exact branch ID.
                        prefs.edit()
                            .putString("cached_branch_id", cleanBranchId)
                            .putString("cached_branch_name", _currentPharmacistBranchName.value)
                            .putString("cached_branch_location", remoteLocation)
                            .apply()
                    }
                }
        }
    }

    private suspend fun syncActiveBranchDisplayMetadata(branchId: String, fallbackName: String = "") {
        val cleanId = branchId.trim()
        if (cleanId.isBlank()) return
        val branchDoc = repository.getRemoteDocument("branches", cleanId).getOrNull()
        val resolvedName = (branchDoc?.get("name") as? String)?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: fallbackName.trim().takeIf { it.isNotBlank() }
            ?: "Branch " + cleanId
        val resolvedLocation = extractBranchLocation(branchDoc)
        val marketplaceEnabled = com.example.data.isBranchMarketplacePublished(branchDoc)
        val rescueMarketplaceEnabled = com.example.data.isBranchRescueMarketplaceEnabled(branchDoc)
        val pharmacyId = (branchDoc?.get("pharmacyId") as? String)?.trim()?.takeIf { it.isNotBlank() }
        val isBranchCreator = (branchDoc?.get("createdBy") as? String)?.trim() == getCurrentUserUid()

        withContext(Dispatchers.Main) {
            _isMarketplaceEnabled.value = marketplaceEnabled
            _isRescueMarketplaceEnabled.value = rescueMarketplaceEnabled
            _activeBranchPharmacyId.value = pharmacyId
            _isCurrentUserBranchCreator.value = isBranchCreator
            _currentPharmacistBranchId.value = cleanId
            _currentPharmacistBranchName.value = resolvedName
            _currentPharmacistBranchLocation.value = resolvedLocation
            prefs.edit()
                .putString("cached_branch_id", cleanId)
                .putString("cached_branch_name", resolvedName)
                .putString("cached_branch_location", resolvedLocation)
                .apply()
        }
    }

    fun verifyAndReceiveStockTransfer(
        task: OperationTask,
        notes: String,
        receivedQuantity: Int? = null,
        onFinished: (Boolean, String) -> Unit
    ) {
        val updaterName = _currentPharmacistName.value ?: "Staff Pharmacist"
        val currentBranch = getActiveBranchId()
        val actorUid = getCurrentUserUid()

        if (currentBranch.isBlank() || task.branchId.isBlank() || !task.branchId.equals(currentBranch, ignoreCase = true)) {
            onFinished(false, "Cannot receive stock: cross-branch or missing branch lineage. Failing closed.")
            return
        }
        if (task.isCompleted) {
            onFinished(true, "Stock receipt task is already completed.")
            return
        }

        val payload = com.example.util.StockTransferPayload.decodeFromDescription(task.description)
        if (payload == null || payload.quantity <= 0 || payload.name.isBlank() || payload.batchNumber.isBlank() || payload.expiryDate <= 0L) {
            onFinished(false, "Invalid stock receipt payload: item, quantity, batch, and expiry identity are required.")
            return
        }
        if (receivedQuantity == null || receivedQuantity <= 0) {
            onFinished(false, "A positive received quantity is required.")
            return
        }
        if (receivedQuantity != payload.quantity) {
            onFinished(false, "Received quantity ($receivedQuantity) does not match the transfer quantity (${payload.quantity}). Partial or over-receipt is not supported by this task.")
            return
        }

        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val branchItems = repository.allInventoryItems.first().filter {
                    it.branchId.equals(currentBranch, ignoreCase = true)
                }
                val sameNameAndDosage = branchItems.filter {
                    it.name.trim().equals(payload.name.trim(), ignoreCase = true) &&
                        it.dosage.trim().equals(payload.dosage.trim(), ignoreCase = true)
                }
                val matchedItem = com.example.util.StockTransferPayload.resolveMatchingInventoryItem(branchItems, payload)

                if (matchedItem == null) {
                    val reason = if (sameNameAndDosage.isEmpty()) {
                        "No authoritative destination inventory item matches the transfer identity."
                    } else {
                        "Destination inventory identity is ambiguous or conflicts with the authoritative source identity."
                    }
                    withContext(kotlinx.coroutines.Dispatchers.Main) {
                        onFinished(false, "Stock receipt blocked: $reason")
                    }
                    return@launch
                }
                if (matchedItem.globalId.isBlank()) {
                    withContext(kotlinx.coroutines.Dispatchers.Main) {
                        onFinished(false, "Stock receipt blocked: destination inventory item has no stable global identity.")
                    }
                    return@launch
                }

                val batches = repository.getBatchesForItem(matchedItem.id).firstOrNull()
                    ?.filter { it.branchId.equals(currentBranch, ignoreCase = true) }
                    ?: emptyList()
                val existingBatch = batches.firstOrNull {
                    it.batchNumber.trim().equals(payload.batchNumber.trim(), ignoreCase = true)
                }

                if (existingBatch != null && existingBatch.expiryDate > 0L &&
                    kotlin.math.abs(existingBatch.expiryDate - payload.expiryDate) > (24L * 60L * 60L * 1000L)
                ) {
                    withContext(kotlinx.coroutines.Dispatchers.Main) {
                        onFinished(false, "Stock receipt blocked: batch '${payload.batchNumber}' has conflicting expiry metadata.")
                    }
                    return@launch
                }

                val receiptRef = "TRANSFER_RECEIPT_TASK_${task.id}"
                val now = System.currentTimeMillis()
                val unitPrice = if (payload.price > 0.0) payload.price else matchedItem.price
                val targetBatch = if (existingBatch != null) {
                    existingBatch.copy(
                        stockQuantity = existingBatch.stockQuantity + payload.quantity,
                        expiryDate = payload.expiryDate,
                        price = unitPrice,
                        updatedAt = now
                    )
                } else {
                    com.example.data.InventoryBatch(
                        id = 0,
                        inventoryItemId = matchedItem.id,
                        inventoryItemGlobalId = matchedItem.globalId,
                        batchNumber = payload.batchNumber,
                        stockQuantity = payload.quantity,
                        expiryDate = payload.expiryDate,
                        price = unitPrice,
                        supplier = payload.fromBranch,
                        receivedAt = now,
                        dateReceived = now,
                        status = com.example.data.BatchStatus.ACTIVE,
                        branchId = currentBranch,
                        originatingUserUid = actorUid,
                        globalId = ""
                    )
                }

                val updatedTask = task.copy(
                    isCompleted = true,
                    isApproved = true,
                    verifiedBy = updaterName,
                    verifiedAt = now,
                    verificationNotes = notes.trim(),
                    verificationChannel = "TRANSFER_RECEIPT",
                    verificationCustomerName = "Source: ${payload.fromBranch}",
                    approvedBy = updaterName,
                    approvedAt = now,
                    approvalNotes = "Confirmed receipt of ${payload.quantity} units of ${payload.name} (${payload.dosage}), Batch ${payload.batchNumber}."
                )
                val taskMap = mapOf(
                    "id" to updatedTask.id, "taskGlobalId" to updatedTask.taskGlobalId, "title" to updatedTask.title, "description" to updatedTask.description,
                    "urgency" to updatedTask.urgency, "category" to updatedTask.category,
                    "isCompleted" to updatedTask.isCompleted, "createdAt" to updatedTask.createdAt,
                    "branchId" to currentBranch, "assignedToName" to (updatedTask.assignedToName ?: ""),
                    "assignedToUid" to (updatedTask.assignedToUid ?: ""), "verifiedBy" to (updatedTask.verifiedBy ?: ""),
                    "verificationNotes" to (updatedTask.verificationNotes ?: ""),
                    "verificationChannel" to (updatedTask.verificationChannel ?: ""),
                    "verificationCustomerName" to (updatedTask.verificationCustomerName ?: ""),
                    "verifiedAt" to (updatedTask.verifiedAt ?: 0L), "isApproved" to updatedTask.isApproved,
                    "approvedBy" to (updatedTask.approvedBy ?: ""), "approvedAt" to (updatedTask.approvedAt ?: 0L),
                    "approvalNotes" to (updatedTask.approvalNotes ?: ""), "inventoryItemId" to (updatedTask.inventoryItemId ?: 0),
                    "inventoryItemGlobalId" to (updatedTask.inventoryItemGlobalId ?: ""), "taskType" to (updatedTask.taskType ?: ""), "dueTimestamp" to (updatedTask.dueTimestamp ?: 0L),
                    "inventoryBatchId" to (updatedTask.inventoryBatchId ?: 0), "inventoryBatchGlobalId" to (updatedTask.inventoryBatchGlobalId ?: "")
                )
                val taskOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = currentBranch, entityType = "TASK", entityId = updatedTask.id.toString(),
                    operationType = "UPSERT", payloadJson = org.json.JSONObject(taskMap).toString(),
                    clientTransactionId = receiptRef, originatingUserUid = actorUid
                )
                val inventoryMap = mapOf(
                    "id" to matchedItem.id, "globalId" to matchedItem.globalId,
                    "name" to matchedItem.name, "dosage" to matchedItem.dosage,
                    "stockQuantity" to (matchedItem.stockQuantity + payload.quantity),
                    "minRequiredStock" to matchedItem.minRequiredStock, "category" to matchedItem.category,
                    "price" to matchedItem.price, "expiryDate" to matchedItem.expiryDate,
                    "batchNumber" to matchedItem.batchNumber, "supplier" to matchedItem.supplier,
                    "unitForm" to matchedItem.unitForm, "brand" to matchedItem.brand,
                    "lastUpdated" to now, "branchId" to currentBranch,
                    "originatingUserUid" to actorUid, "imageUri" to (matchedItem.imageUri ?: "")
                )
                val inventoryOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = currentBranch, entityType = "INVENTORY", entityId = matchedItem.id.toString(),
                    operationType = "UPSERT", payloadJson = org.json.JSONObject(inventoryMap).toString(),
                    clientTransactionId = receiptRef, originatingUserUid = actorUid
                )
                val ledger = com.example.data.InventoryLedgerEntry(
                    inventoryItemId = matchedItem.id, itemName = matchedItem.name,
                    batchNumber = payload.batchNumber, transactionType = "TRANSFER_RECEIPT",
                    debitAccount = "BRANCH:$currentBranch",
                    creditAccount = "BRANCH:${payload.fromBranch.ifBlank { "SOURCE_BRANCH" }}",
                    quantity = payload.quantity, unitPrice = unitPrice, totalValue = payload.quantity * unitPrice,
                    referenceId = receiptRef, actorName = updaterName,
                    notes = "Stock transfer receipt from ${payload.fromBranch}. ${notes.trim()}",
                    timestamp = now, branchId = currentBranch
                )

                repository.executeInventoryBatchMutationTransaction(
                    updatedItem = matchedItem.copy(
                        lastUpdated = now,
                        originatingUserUid = if (matchedItem.originatingUserUid.isBlank()) actorUid else matchedItem.originatingUserUid
                    ),
                    updatedBatches = listOf(targetBatch),
                    ledgerEntry = ledger,
                    outboxRecord = inventoryOutbox,
                    taskToUpdate = updatedTask,
                    taskOutboxRecord = taskOutbox
                )

                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    onFinished(true, "Stock received, inventory reconciled, and transfer task completed.")
                }
            } catch (e: Exception) {
                android.util.Log.e("PharmacyViewModel", "verifyAndReceiveStockTransfer failed closed: ${e.message}", e)
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    onFinished(false, e.message ?: "Stock receipt transaction failed.")
                }
            }
        }
    }

    fun createPurchaseOrder(po: PurchaseOrder, lines: List<PurchaseOrderLine>, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val userUid = getCurrentUserUid()
                val branchId = po.branchId.ifBlank { _currentPharmacistBranchId.value ?: "" }
                val clientTxId = java.util.UUID.randomUUID().toString()
                val poOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "PURCHASE_ORDER",
                    entityId = po.poGlobalId,
                    operationType = "UPSERT",
                    payloadJson = "{}",
                    clientTransactionId = clientTxId,
                    originatingUserUid = userUid
                )
                val poId = repository.executePurchaseOrderCreationTransaction(po, lines, listOf(poOutbox))
                withContext(Dispatchers.Main) { onResult(true, "Purchase order created successfully.") }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onResult(false, e.localizedMessage ?: "Failed to create PO") }
            }
        }
    }

    fun createPurchaseOrder(
        supplierId: Long = 0L,
        supplierName: String = "",
        expectedDeliveryDate: Long = 0L,
        notes: String = "",
        lineItems: List<Any> = emptyList(),
        onResult: (Boolean, String, Long) -> Unit = { _, _, _ -> }
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val userUid = getCurrentUserUid()
                val branchId = _currentPharmacistBranchId.value ?: ""
                val supplier = repository.getSupplierById(supplierId)
                if (supplier != null && !supplier.isActive) {
                    withContext(Dispatchers.Main) {
                        onResult(false, "Cannot create purchase order for inactive supplier: $supplierName", 0L)
                    }
                    return@launch
                }
                val clientTxId = java.util.UUID.randomUUID().toString()
                val poGlobalId = "po_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(6)}"
                val poNumber = "PO-${System.currentTimeMillis().toString().takeLast(6)}"
                
                val parsedLines = mutableListOf<PurchaseOrderLine>()
                var calculatedTotal = 0.0

                lineItems.forEach { item ->
                    if (item is Triple<*, *, *>) {
                        val invItemId = (item.first as? Number)?.toLong() ?: 0L
                        val qty = (item.second as? Number)?.toInt() ?: 0
                        val cost = (item.third as? Number)?.toDouble() ?: 0.0
                        val invItem = repository.getInventoryItemById(invItemId.toInt())
                        val lineGlobalId = "line_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(6)}"
                        val lineTotal = qty * cost
                        calculatedTotal += lineTotal
                        parsedLines.add(
                            PurchaseOrderLine(
                                lineGlobalId = lineGlobalId,
                                poId = 0L,
                                poGlobalId = poGlobalId,
                                clientTransactionId = clientTxId,
                                branchId = branchId,
                                inventoryItemId = invItemId,
                                productNameSnapshot = invItem?.name ?: "Product $invItemId",
                                dosageSnapshot = invItem?.dosage ?: "",
                                quantityOrdered = qty,
                                unitCost = cost,
                                totalCost = lineTotal,
                                originatingUserUid = userUid
                            )
                        )
                    }
                }

                val po = PurchaseOrder(
                    poGlobalId = poGlobalId,
                    clientTransactionId = clientTxId,
                    poNumber = poNumber,
                    branchId = branchId,
                    supplierId = supplierId,
                    supplierNameSnapshot = supplierName.ifBlank { supplier?.name ?: "Supplier $supplierId" },
                    expectedDeliveryDate = expectedDeliveryDate,
                    totalCost = calculatedTotal,
                    notes = notes,
                    originatingUserUid = userUid
                )

                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "PURCHASE_ORDER",
                    entityId = poGlobalId,
                    operationType = "UPSERT",
                    payloadJson = "{}",
                    clientTransactionId = clientTxId,
                    originatingUserUid = userUid
                )

                val newPoId = repository.executePurchaseOrderCreationTransaction(po, parsedLines, listOf(outboxRecord))
                withContext(Dispatchers.Main) {
                    onResult(true, "Purchase order created successfully.", newPoId)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onResult(false, e.localizedMessage ?: "Failed to create PO", 0L)
                }
            }
        }
    }

    fun createSupplier(supplier: Supplier, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!isCurrentUserAuthorizedForProcurement()) {
                    withContext(Dispatchers.Main) { onResult(false, "User is not authorized for procurement operations.") }
                    return@launch
                }
                val userUid = getCurrentUserUid()
                val activeBranchId = getActiveBranchId()
                val branchId = supplier.branchId.ifBlank { activeBranchId }
                require(branchId == activeBranchId) { "Cross-branch supplier creation is not allowed." }
                val clientTxId = java.util.UUID.randomUUID().toString()
                val updatedSupplier = supplier.copy(branchId = branchId, originatingUserUid = userUid)
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "SUPPLIER",
                    entityId = updatedSupplier.globalId,
                    operationType = "UPSERT",
                    payloadJson = SupplierMapper.toJson(updatedSupplier),
                    clientTransactionId = clientTxId,
                    originatingUserUid = userUid
                )
                repository.executeSupplierCreationTransaction(updatedSupplier, outboxRecord)
                withContext(Dispatchers.Main) { onResult(true, "Supplier created successfully.") }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onResult(false, e.localizedMessage ?: "Failed to create supplier") }
            }
        }
    }

    fun createSupplier(
        name: String,
        contactPerson: String = "",
        email: String = "",
        phone: String = "",
        address: String = "",
        paymentTerms: String = "",
        leadTimeDays: Int = 1,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        // Use the same active-branch resolver as the mutation path so cached
        // branch context remains usable during startup/offline operation.
        val branchId = getActiveBranchId()
        val userUid = getCurrentUserUid()
        val s = Supplier(
            globalId = java.util.UUID.randomUUID().toString(),
            branchId = branchId,
            originatingUserUid = userUid,
            name = name,
            contactPerson = contactPerson,
            email = email,
            phone = phone,
            address = address,
            paymentTerms = paymentTerms,
            leadTimeDays = leadTimeDays
        )
        createSupplier(s, onResult)
    }

    fun addInventoryItemToDraftPurchaseOrder(
        poId: Long,
        inventoryItemId: Long,
        quantity: Int,
        unitCost: Double,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                require(quantity > 0) { "Quantity must be greater than zero." }
                require(unitCost >= 0.0 && unitCost.isFinite()) { "Enter a valid unit cost." }
                if (!isCurrentUserAuthorizedForProcurement()) {
                    withContext(Dispatchers.Main) {
                        onResult(false, "User is not authorized for procurement operations.")
                    }
                    return@launch
                }
                val branchId = getActiveBranchId()
                require(branchId.isNotBlank()) { "Select an active branch before editing an order." }
                val userUid = getCurrentUserUid()
                val po = repository.getPurchaseOrderById(poId)
                    ?: throw IllegalArgumentException("Purchase order not found.")
                require(po.branchId == branchId && po.status == PurchaseOrder.STATUS_DRAFT) {
                    "Only an active-branch draft can be edited."
                }
                val item = repository.getInventoryItemById(inventoryItemId.toInt())
                    ?: throw IllegalArgumentException("Inventory item not found.")
                require(item.branchId == branchId) { "Inventory item belongs to another branch." }

                val now = System.currentTimeMillis()
                val transactionId = UUID.randomUUID().toString()
                val existingLine = repository.getPurchaseOrderLinesByPoId(po.id)
                    .firstOrNull { it.inventoryItemId == inventoryItemId && it.status != PurchaseOrderLine.STATUS_CANCELLED }
                val nextQuantity = (existingLine?.quantityOrdered ?: 0) + quantity
                val nextLineTotal = nextQuantity * unitCost
                val line = PurchaseOrderLine(
                    id = existingLine?.id ?: 0L,
                    lineGlobalId = existingLine?.lineGlobalId ?: "line_${UUID.randomUUID()}",
                    poId = po.id,
                    poGlobalId = po.poGlobalId,
                    clientTransactionId = transactionId,
                    branchId = branchId,
                    inventoryItemId = inventoryItemId,
                    productNameSnapshot = item.name,
                    dosageSnapshot = item.dosage,
                    quantityOrdered = nextQuantity,
                    quantityReceived = existingLine?.quantityReceived ?: 0,
                    unitCost = unitCost,
                    totalCost = nextLineTotal,
                    status = existingLine?.status ?: PurchaseOrderLine.STATUS_PENDING,
                    createdAt = existingLine?.createdAt ?: now,
                    updatedAt = now,
                    originatingUserUid = userUid,
                    version = (existingLine?.version ?: 0L) + 1L
                )
                val updatedPo = po.copy(
                    totalCost = po.totalCost + line.totalCost - (existingLine?.totalCost ?: 0.0),
                    updatedAt = now,
                    version = po.version + 1
                )
                val linePayload = org.json.JSONObject(
                    mapOf(
                        "lineGlobalId" to line.lineGlobalId,
                        "poId" to po.id,
                        "poGlobalId" to po.poGlobalId,
                        "branchId" to branchId,
                        "inventoryItemId" to item.id,
                        "productNameSnapshot" to item.name,
                        "dosageSnapshot" to item.dosage,
                        "id" to line.id,
                        "quantityOrdered" to line.quantityOrdered,
                        "quantityReceived" to line.quantityReceived,
                        "unitCost" to unitCost,
                        "totalCost" to line.totalCost,
                        "status" to line.status,
                        "createdAt" to line.createdAt,
                        "updatedAt" to now,
                        "originatingUserUid" to userUid,
                        "version" to line.version
                    )
                ).toString()
                val lineOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "PURCHASE_ORDER_LINE",
                    entityId = line.lineGlobalId,
                    operationType = "UPSERT",
                    payloadJson = linePayload,
                    clientTransactionId = transactionId,
                    originatingUserUid = userUid
                )
                val poPayload = org.json.JSONObject(
                    mapOf(
                        "id" to updatedPo.id,
                        "poGlobalId" to updatedPo.poGlobalId,
                        "clientTransactionId" to updatedPo.clientTransactionId,
                        "poNumber" to updatedPo.poNumber,
                        "branchId" to branchId,
                        "supplierId" to updatedPo.supplierId,
                        "supplierNameSnapshot" to updatedPo.supplierNameSnapshot,
                        "status" to updatedPo.status,
                        "orderDate" to updatedPo.orderDate,
                        "expectedDeliveryDate" to updatedPo.expectedDeliveryDate,
                        "totalCost" to updatedPo.totalCost,
                        "notes" to updatedPo.notes,
                        "createdAt" to updatedPo.createdAt,
                        "updatedAt" to updatedPo.updatedAt,
                        "originatingUserUid" to updatedPo.originatingUserUid,
                        "version" to updatedPo.version
                    )
                ).toString()
                val poOutbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "PURCHASE_ORDER",
                    entityId = updatedPo.poGlobalId,
                    operationType = "UPSERT",
                    payloadJson = poPayload,
                    clientTransactionId = transactionId,
                    originatingUserUid = userUid
                )
                repository.executeAddLineToDraftPurchaseOrder(
                    poId = po.id,
                    expectedVersion = po.version,
                    branchId = branchId,
                    line = line,
                    updatedPo = updatedPo,
                    outboxRecords = listOf(lineOutbox, poOutbox)
                )
                withContext(Dispatchers.Main) {
                    onResult(true, "${item.name} added to ${po.poNumber}.")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onResult(false, e.localizedMessage ?: "Unable to add item to draft.")
                }
            }
        }
    }

    fun getPurchaseOrderFlow(poId: Long): Flow<PurchaseOrder?> = repository.getPurchaseOrderByIdFlow(poId)

    fun getPurchaseOrderLinesFlow(poId: Long): Flow<List<PurchaseOrderLine>> = repository.getPurchaseOrderLinesByPoIdFlow(poId)

    fun getPurchaseReceiptsForPo(poId: Long): Flow<List<PurchaseReceiptRecord>> = repository.getPurchaseReceiptsByPoIdFlow(poId)

    fun submitPurchaseOrder(poId: Long, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        transitionPoStatus(poId, PurchaseOrder.STATUS_SUBMITTED, "submitted", onResult)
    }

    fun approvePurchaseOrder(poId: Long, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        transitionPoStatus(poId, PurchaseOrder.STATUS_APPROVED, "approved", onResult)
    }

    fun orderPurchaseOrder(poId: Long, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        transitionPoStatus(poId, PurchaseOrder.STATUS_ORDERED, "ordered", onResult)
    }

    fun closePurchaseOrder(poId: Long, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        transitionPoStatus(poId, PurchaseOrder.STATUS_CLOSED, "closed", onResult)
    }

    fun cancelPurchaseOrder(poId: Long, reason: String = "", onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        transitionPoStatus(poId, PurchaseOrder.STATUS_CANCELLED, "cancelled", onResult, notes = reason)
    }

    private fun transitionPoStatus(
        poId: Long,
        targetStatus: String,
        statusLabel: String,
        onResult: (Boolean, String) -> Unit,
        notes: String? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!isCurrentUserAuthorizedForProcurement()) {
                    withContext(Dispatchers.Main) { onResult(false, "User is not authorized for procurement operations.") }
                    return@launch
                }
                val userUid = getCurrentUserUid()
                val po = repository.getPurchaseOrderById(poId)
                if (po == null) {
                    withContext(Dispatchers.Main) { onResult(false, "Purchase Order $poId not found.") }
                    return@launch
                }
                if (!po.canTransitionTo(targetStatus)) {
                    withContext(Dispatchers.Main) { onResult(false, "Cannot transition PO from ${po.status} to $targetStatus.") }
                    return@launch
                }
                val branchId = po.branchId
                val clientTxId = java.util.UUID.randomUUID().toString()
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "PURCHASE_ORDER",
                    entityId = po.poGlobalId,
                    operationType = "UPSERT",
                    payloadJson = "{}",
                    clientTransactionId = clientTxId,
                    originatingUserUid = userUid
                )
                repository.executePurchaseOrderStatusTransitionTransaction(
                    poId = poId,
                    newStatus = targetStatus,
                    branchId = branchId,
                    userUid = userUid,
                    outboxRecord = outboxRecord,
                    expectedVersion = po.version,
                    notes = notes
                )
                withContext(Dispatchers.Main) { onResult(true, "Purchase order $statusLabel successfully.") }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onResult(false, e.localizedMessage ?: "Failed to update PO status") }
            }
        }
    }

    fun receiveGoodsReceipt(
        poId: Long,
        poLineId: Long = 0L,
        quantityReceived: Int = 0,
        batchNumber: String = "",
        expiryDate: Long = 0L,
        unitCost: Double = 0.0,
        invoiceNumber: String = "",
        supplierInvoiceNumber: String = "",
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!unitCost.isFinite() || unitCost <= 0.0) {
                    withContext(Dispatchers.Main) {
                        onResult(false, "Unit cost must be greater than zero.")
                    }
                    return@launch
                }
                val userUid = getCurrentUserUid()
                val po = repository.getPurchaseOrderById(poId)
                if (po == null) {
                    withContext(Dispatchers.Main) { onResult(false, "Purchase Order $poId not found.") }
                    return@launch
                }
                val branchId = po.branchId
                val clientTxId = java.util.UUID.randomUUID().toString()
                val receiptGlobalId = "rcpt_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(6)}"
                val invNumber = supplierInvoiceNumber.ifBlank { invoiceNumber }
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "PURCHASE_RECEIPT",
                    entityId = receiptGlobalId,
                    operationType = "UPSERT",
                    payloadJson = "{}",
                    clientTransactionId = clientTxId,
                    originatingUserUid = userUid
                )
                repository.executeGoodsReceiptTransaction(
                    poId = poId,
                    poLineId = poLineId,
                    branchId = branchId,
                    quantityReceived = quantityReceived,
                    batchNumber = batchNumber,
                    expiryDate = expiryDate,
                    unitCost = unitCost,
                    supplierInvoiceNumber = invNumber,
                    clientTransactionId = clientTxId,
                    receiptGlobalId = receiptGlobalId,
                    userUid = userUid,
                    outboxRecords = listOf(outboxRecord)
                )
                withContext(Dispatchers.Main) { onResult(true, "Goods received successfully.") }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onResult(false, e.localizedMessage ?: "Failed to record goods receipt") }
            }
        }
    }

    fun recordGoodsReceipt(
        poId: Long,
        poLineId: Long = 0L,
        quantityReceived: Int = 0,
        batchNumber: String = "",
        expiryDate: Long = 0L,
        unitCost: Double = 0.0,
        invoiceNumber: String = "",
        supplierInvoiceNumber: String = "",
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        receiveGoodsReceipt(
            poId = poId,
            poLineId = poLineId,
            quantityReceived = quantityReceived,
            batchNumber = batchNumber,
            expiryDate = expiryDate,
            unitCost = unitCost,
            invoiceNumber = invoiceNumber,
            supplierInvoiceNumber = supplierInvoiceNumber,
            onResult = onResult
        )
    }

    fun updateSupplier(supplier: Supplier, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        updateSupplierProfile(
            supplierId = supplier.id,
            name = supplier.name,
            contactPerson = supplier.contactPerson,
            email = supplier.email,
            phone = supplier.phone,
            address = supplier.address,
            paymentTerms = supplier.paymentTerms,
            leadTimeDays = supplier.leadTimeDays,
            expectedVersion = supplier.version,
            onResult = onResult
        )
    }

    fun updateSupplier(
        supplierId: Long = 0L,
        name: String = "",
        contactPerson: String = "",
        email: String = "",
        phone: String = "",
        address: String = "",
        paymentTerms: String = "",
        leadTimeDays: Int = 1,
        expectedVersion: Long = 0L,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        updateSupplierProfile(supplierId, name, contactPerson, email, phone, address, paymentTerms, leadTimeDays, expectedVersion, onResult)
    }

    fun updateSupplierProfile(
        supplierId: Long = 0L,
        name: String = "",
        contactPerson: String = "",
        email: String = "",
        phone: String = "",
        address: String = "",
        paymentTerms: String = "",
        leadTimeDays: Int = 1,
        expectedVersion: Long = 0L,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!isCurrentUserAuthorizedForProcurement()) {
                    withContext(Dispatchers.Main) { onResult(false, "User is not authorized for procurement operations.") }
                    return@launch
                }
                val userUid = getCurrentUserUid()
                val activeBranchId = getActiveBranchId()
                val supplier = repository.getSupplierById(supplierId)
                if (supplier == null) {
                    withContext(Dispatchers.Main) { onResult(false, "Supplier $supplierId not found.") }
                    return@launch
                }
                val branchId = supplier.branchId
                require(branchId == activeBranchId) { "Cross-branch supplier mutation is not allowed." }
                val clientTxId = java.util.UUID.randomUUID().toString()
                val now = System.currentTimeMillis()
                val expectedVersionToUse = if (expectedVersion > 0) expectedVersion else supplier.version
                val updatedSupplier = supplier.copy(
                    name = name.ifBlank { supplier.name },
                    contactPerson = contactPerson.ifBlank { supplier.contactPerson },
                    email = email.ifBlank { supplier.email },
                    phone = phone.ifBlank { supplier.phone },
                    address = address.ifBlank { supplier.address },
                    paymentTerms = paymentTerms.ifBlank { supplier.paymentTerms },
                    leadTimeDays = if (leadTimeDays > 0) leadTimeDays else supplier.leadTimeDays,
                    updatedAt = now,
                    version = expectedVersionToUse + 1L
                )
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "SUPPLIER",
                    entityId = supplier.globalId,
                    operationType = "UPSERT",
                    payloadJson = SupplierMapper.toJson(updatedSupplier),
                    clientTransactionId = clientTxId,
                    originatingUserUid = userUid
                )
                repository.executeSupplierProfileUpdateTransaction(
                    supplierId = supplierId,
                    branchId = branchId,
                    expectedVersion = expectedVersionToUse,
                    name = updatedSupplier.name,
                    contactPerson = updatedSupplier.contactPerson,
                    email = updatedSupplier.email,
                    phone = updatedSupplier.phone,
                    address = updatedSupplier.address,
                    paymentTerms = updatedSupplier.paymentTerms,
                    leadTimeDays = updatedSupplier.leadTimeDays,
                    now = now,
                    outboxRecord = outboxRecord
                )
                withContext(Dispatchers.Main) { onResult(true, "Supplier profile updated successfully.") }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onResult(false, e.localizedMessage ?: "Failed to update supplier profile") }
            }
        }
    }
    fun updateSupplierActiveStatus(
        supplierId: Long = 0L,
        isActive: Boolean = true,
        expectedVersion: Long = 0L,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!isCurrentUserAuthorizedForProcurement()) {
                    withContext(Dispatchers.Main) { onResult(false, "User is not authorized for procurement operations.") }
                    return@launch
                }
                val userUid = getCurrentUserUid()
                val activeBranchId = getActiveBranchId()
                val supplier = repository.getSupplierById(supplierId)
                if (supplier == null) {
                    withContext(Dispatchers.Main) { onResult(false, "Supplier $supplierId not found.") }
                    return@launch
                }
                val branchId = supplier.branchId
                require(branchId == activeBranchId) { "Cross-branch supplier mutation is not allowed." }
                val clientTxId = java.util.UUID.randomUUID().toString()
                val now = System.currentTimeMillis()
                val expectedVersionToUse = if (expectedVersion > 0) expectedVersion else supplier.version
                val updatedSupplier = supplier.copy(
                    isActive = isActive,
                    updatedAt = now,
                    version = expectedVersionToUse + 1L
                )
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "SUPPLIER",
                    entityId = supplier.globalId,
                    operationType = "UPSERT",
                    payloadJson = SupplierMapper.toJson(updatedSupplier),
                    clientTransactionId = clientTxId,
                    originatingUserUid = userUid
                )
                repository.executeSupplierStatusTransaction(
                    supplierId = supplierId,
                    branchId = branchId,
                    expectedVersion = expectedVersionToUse,
                    isActive = isActive,
                    now = now,
                    outboxRecord = outboxRecord
                )
                val statusText = if (isActive) "reactivated" else "deactivated"
                withContext(Dispatchers.Main) { onResult(true, "Supplier $statusText successfully.") }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onResult(false, e.localizedMessage ?: "Failed to update supplier status") }
            }
        }
    }
    fun deactivateSupplier(supplierId: Long = 0L, expectedVersion: Long = 0L, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        updateSupplierActiveStatus(supplierId, false, expectedVersion, onResult)
    }

    fun reactivateSupplier(supplierId: Long = 0L, expectedVersion: Long = 0L, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        updateSupplierActiveStatus(supplierId, true, expectedVersion, onResult)
    }

    fun deleteSupplier(supplierId: Long, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        deleteSupplierSafe(supplierId, 1L, onResult)
    }

    fun deleteSupplierSafe(
        supplierId: Long = 0L,
        expectedVersion: Long = 1L,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!isCurrentUserAuthorizedForProcurement()) {
                    withContext(Dispatchers.Main) { onResult(false, "User is not authorized for procurement operations.") }
                    return@launch
                }
                val userUid = getCurrentUserUid()
                val activeBranchId = getActiveBranchId()
                val supplier = repository.getSupplierById(supplierId)
                if (supplier == null) {
                    withContext(Dispatchers.Main) { onResult(false, "Supplier $supplierId not found.") }
                    return@launch
                }
                val branchId = supplier.branchId
                require(branchId == activeBranchId) { "Cross-branch supplier deletion is not allowed." }
                val clientTxId = java.util.UUID.randomUUID().toString()
                val outboxRecord = com.example.data.sync.SyncOutboxRecord(
                    branchId = branchId,
                    entityType = "SUPPLIER",
                    entityId = supplier.globalId,
                    operationType = "DELETE",
                    payloadJson = "{}",
                    clientTransactionId = clientTxId,
                    originatingUserUid = userUid
                )
                repository.executeSupplierSafeDeletionTransaction(
                    supplierId = supplierId,
                    branchId = branchId,
                    userUid = userUid,
                    outboxRecord = outboxRecord
                )
                withContext(Dispatchers.Main) { onResult(true, "Supplier deleted successfully.") }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onResult(false, e.localizedMessage ?: "Failed to delete supplier") }
            }
        }
    }

    companion object {
        @JvmStatic
        fun isRoleAuthorizedForProcurement(role: String?): Boolean {
            val r = role?.trim()?.lowercase() ?: return false
            if (r.isBlank()) return false
            return r in setOf(
                "pharmacist",
                "staff pharmacist",
                "branch manager",
                "manager",
                "admin",
                "superadmin",
                "systemadmin",
                "system administrator"
            )
        }
    }
}