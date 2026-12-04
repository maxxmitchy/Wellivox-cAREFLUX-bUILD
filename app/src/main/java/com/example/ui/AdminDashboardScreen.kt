package com.example.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AdminAuditLog
import com.example.ui.theme.*
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.ui.text.font.FontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminDashboardScreen(viewModel: PharmacyViewModel) {
    val isSystemAdmin by viewModel.isSystemAdmin.collectAsStateWithLifecycle()
    if (!isSystemAdmin) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(CarefluxTheme.colors.background)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                shape = CarefluxTheme.shapes.cardHighlighted,
                modifier = Modifier.fillMaxWidth().padding(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = "Access Denied",
                        tint = CarefluxTheme.colors.error,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Access Restricted",
                        style = CarefluxTheme.typography.screenTitle,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurface
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "You do not have System Administrator authority to access the Control Room.",
                        style = CarefluxTheme.typography.body,
                        color = CarefluxTheme.colors.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
        return
    }

    val auditLogs by viewModel.adminAuditLogs.collectAsStateWithLifecycle()
    val allBranches by viewModel.allBranches.collectAsStateWithLifecycle()
    val directoryState by viewModel.pharmacyDirectoryState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // Local override state for instant, offline-resilient UI reactive feedback and sync fallback
    var localIsSuspendedOverrides by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var localCarefluxAiOverrides by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var localBranchManagerOverrides by remember { mutableStateOf<Map<String, Map<String, String>>>(emptyMap()) }
    var localPharmacistRoleOverrides by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var localPharmacistBranchOverrides by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    var selectedSubTab by remember { mutableStateOf(0) }
    val pharmacistsList by viewModel.allPharmacists.collectAsStateWithLifecycle()
    val deviceConfigsList by viewModel.deviceConfigs.collectAsStateWithLifecycle()
    val isLoadingNodes = false

    // Global LGA/Disease Analytics States from ViewModel
    val globalCustomersForAnalytics by viewModel.globalAnalyticsCustomers.collectAsStateWithLifecycle()
    val globalMedsForAnalytics by viewModel.globalAnalyticsMedications.collectAsStateWithLifecycle()
    val isLoadingAnalytics by viewModel.isLoadingGlobalAnalytics.collectAsStateWithLifecycle()

    // Truthful analytics query: Filter real cloud-consented patients from active (non-suspended) nodes
    val resolvedAnalyticsCustomers = remember(globalCustomersForAnalytics, deviceConfigsList, localIsSuspendedOverrides) {
        globalCustomersForAnalytics.filter { c ->
            val isConsented = (c["consentCloudSync"] as? Boolean) == true
            val idStr = c["id"] as? String ?: ""
            val cDeviceId = c["deviceId"] as? String ?: ""

            val matchingDevice = deviceConfigsList.find { d ->
                val dId = d["id"] as? String ?: ""
                dId.isNotEmpty() && (idStr.startsWith(dId) || cDeviceId == dId)
            }
            val dId = matchingDevice?.get("id") as? String ?: ""
            val isDeviceSuspended = if (dId.isNotEmpty() && localIsSuspendedOverrides.containsKey(dId)) {
                localIsSuspendedOverrides[dId] == true
            } else {
                matchingDevice?.let { (it["isSuspended"] as? Boolean) == true } ?: false
            }
            
            isConsented && !isDeviceSuspended
        }
    }

    val resolvedAnalyticsMeds = remember(globalMedsForAnalytics, resolvedAnalyticsCustomers) {
        val activeCustIds = resolvedAnalyticsCustomers.map { it["id"] as? String ?: "" }.toSet()
        globalMedsForAnalytics.filter { m ->
            val custId = m["customerId"] as? String ?: ""
            activeCustIds.contains(custId)
        }
    }

    // Live query observer of global patients registries routed through ViewModel
    LaunchedEffect(selectedSubTab) {
        if (selectedSubTab == 3 || selectedSubTab == 0) {
            viewModel.loadGlobalAnalytics()
        }
    }

    // States for clicking / details deep dive of a selected node
    var selectedNodeForDetail by remember { mutableStateOf<Map<String, Any>?>(null) }
    var syncedCustomers by remember { mutableStateOf<List<Map<String, Any>>>(emptyList()) }
    var syncedMeds by remember { mutableStateOf<List<Map<String, Any>>>(emptyList()) }
    var syncedInterventions by remember { mutableStateOf<List<Map<String, Any>>>(emptyList()) }
    var isLoadingNodeDetail by remember { mutableStateOf(false) }
    var nodeDetailError by remember { mutableStateOf<String?>(null) }
    var selectedDetailTab by remember { mutableStateOf(0) } // 0 = Customers & Database, 1 = Demographics

    // Compliance / suspend dialog state
    var nodeToSuspend by remember { mutableStateOf<Map<String, Any>?>(null) }
    var suspendReason by remember { mutableStateOf("") }
    var actionType by remember { mutableStateOf("SUSPEND") } // SUSPEND or REACTIVATE

    var showDeleteNodeDialog by remember { mutableStateOf(false) }
    var nodeToDelete by remember { mutableStateOf<Map<String, Any>?>(null) }

    val scope = rememberCoroutineScope()
    val authRepository = remember { com.example.data.auth.AuthRepository() }
    val currentAuthUser = remember { authRepository.getCurrentUser() }
    val currentDeviceId = viewModel.deviceId
    val isCurrentSuspended by viewModel.isSuspended.collectAsStateWithLifecycle()
    val isCurrentCarefluxAiEnabled by viewModel.isCarefluxAiEnabled.collectAsStateWithLifecycle()

    LaunchedEffect(selectedNodeForDetail) {
        val node = selectedNodeForDetail
        if (node != null) {
            val nodeId = node["id"] as? String ?: ""
            val isCurrentNode = (nodeId == currentDeviceId)
            if (isCurrentNode) {
                // Fallback to local Room databases
                syncedCustomers = viewModel.customers.value.map {
                    mapOf(
                        "id" to it.id.toString(),
                        "name" to it.name,
                        "phoneNumber" to it.phoneNumber,
                        "email" to it.email,
                        "notes" to it.notes,
                        "loyaltyPoints" to it.loyaltyPoints,
                        "refillStreak" to it.refillStreak,
                        "dateAdded" to it.dateAdded,
                        "age" to it.age,
                        "gender" to it.gender,
                        "state" to it.state,
                        "lga" to it.lga,
                        "city" to it.city
                    )
                }
                syncedMeds = viewModel.customerMedications.value.map {
                    mapOf(
                        "id" to it.id.toString(),
                        "customerId" to it.customerId.toString(),
                        "inventoryItemId" to it.inventoryItemId,
                        "medicationName" to it.medicationName,
                        "customDosage" to it.customDosage,
                        "cost" to it.cost,
                        "cycleDays" to it.cycleDays,
                        "nextRefillDate" to it.nextRefillDate
                    )
                }
                syncedInterventions = viewModel.clinicalInterventions.value.map {
                    mapOf(
                        "id" to it.id.toString(),
                        "customerId" to it.customerId.toString(),
                        "presentation" to it.presentation,
                        "testResults" to it.testResults,
                        "recommendation" to it.recommendation,
                        "currentStatus" to it.currentStatus,
                        "followUpDay3Sent" to it.followUpDay3Sent,
                        "followUpDay7Sent" to it.followUpDay7Sent,
                        "followUpDay14Sent" to it.followUpDay14Sent,
                        "dateAdded" to it.dateAdded
                    )
                }
            } else {
                syncedCustomers = emptyList()
                syncedMeds = emptyList()
                syncedInterventions = emptyList()
                nodeDetailError = null
                isLoadingNodeDetail = true
                try {
                    val (custs, meds, ints) = viewModel.getNodeSyncedData(nodeId)
                    syncedCustomers = custs.map { d ->
                        val map = d.toMutableMap()
                        map["id"] = map["id"]?.toString() ?: ""
                        map
                    }
                    syncedMeds = meds.map { d ->
                        val map = d.toMutableMap()
                        map["id"] = map["id"]?.toString() ?: ""
                        map["customerId"] = map["customerId"]?.toString() ?: ""
                        map
                    }
                    syncedInterventions = ints.map { d ->
                        val map = d.toMutableMap()
                        map["id"] = map["id"]?.toString() ?: ""
                        map["customerId"] = map["customerId"]?.toString() ?: ""
                        map
                    }
                    isLoadingNodeDetail = false
                } catch (e: Exception) {
                    isLoadingNodeDetail = false
                    nodeDetailError = e.localizedMessage ?: "Failed to connect to node data service"
                }
            }
        }
    }

    val nodesList = remember(
        pharmacistsList, 
        deviceConfigsList, 
        currentDeviceId, 
        isCurrentSuspended, 

        isCurrentCarefluxAiEnabled, 
        currentAuthUser,
        localIsSuspendedOverrides,
        localCarefluxAiOverrides
    ) {
        val mergedList = mutableListOf<Map<String, Any>>()
        
        // 1. Process all pharmacists from listeners
        pharmacistsList.forEach { pharmacist ->
            val uid = pharmacist["uid"] as? String ?: ""
            val email = pharmacist["email"] as? String ?: ""
            val displayName = pharmacist["displayName"] as? String ?: "Registered User"
            val pDeviceId = pharmacist["deviceId"] as? String ?: ""
            val pDeviceModel = pharmacist["deviceModel"] as? String ?: "Network Node"
            val registeredAt = pharmacist["registeredAt"] as? Long ?: 0L
            
            // Find corresponding device config (either matched by deviceId, or matched by ownerUid/email)
            val matchingConfig = deviceConfigsList.firstOrNull { 
                val dId = it["deviceId"] as? String ?: ""
                val dUid = it["ownerUid"] as? String ?: ""
                val dEmail = it["ownerEmail"] as? String ?: ""
                (dId.isNotEmpty() && dId == pDeviceId) || 
                (dUid.isNotEmpty() && dUid == uid) ||
                (dEmail.isNotEmpty() && dEmail.equals(email, ignoreCase = true))
            }
            
            val nodeMap = mutableMapOf<String, Any>()
            val resolvedNodeId = if (pDeviceId.isNotEmpty() && pDeviceId != "Unknown") pDeviceId else uid
            nodeMap["id"] = resolvedNodeId
            nodeMap["deviceModel"] = pDeviceModel
            nodeMap["ownerEmail"] = email
            nodeMap["ownerName"] = displayName
            nodeMap["ownerUid"] = uid
            nodeMap["lastActive"] = matchingConfig?.get("lastActive") ?: registeredAt
            
            val baseSuspended = matchingConfig?.get("isSuspended") as? Boolean ?: (pharmacist["isSuspended"] as? Boolean ?: false)
            nodeMap["isSuspended"] = localIsSuspendedOverrides[resolvedNodeId] ?: baseSuspended
            
            
            val baseCarefluxAi = matchingConfig?.get("carefluxAiEnabled") as? Boolean ?: (pharmacist["carefluxAiEnabled"] as? Boolean ?: true)
            nodeMap["carefluxAiEnabled"] = localCarefluxAiOverrides[resolvedNodeId] ?: baseCarefluxAi
            nodeMap["isRegisteredUser"] = true
            
            mergedList.add(nodeMap)
        }
        
        // 2. Add device_configs that are not captured by any pharmacist
        deviceConfigsList.forEach { config ->
            val dId = config["deviceId"] as? String ?: ""
            val dUid = config["ownerUid"] as? String ?: ""
            val dEmail = config["ownerEmail"] as? String ?: ""
            
            val alreadyProcessed = mergedList.any { pharmacist ->
                val pUid = pharmacist["ownerUid"] as? String ?: ""
                val pDeviceId = pharmacist["id"] as? String ?: ""
                val pEmail = pharmacist["ownerEmail"] as? String ?: ""
                (dId.isNotEmpty() && dId == pDeviceId) ||
                (dUid.isNotEmpty() && dUid == pUid) ||
                (dEmail.isNotEmpty() && dEmail.equals(pEmail, ignoreCase = true))
            }
            
            if (!alreadyProcessed) {
                val nodeMap = mutableMapOf<String, Any>()
                val resolvedNodeId = dId.ifEmpty { config["id"] as? String ?: "" }
                nodeMap["id"] = resolvedNodeId
                nodeMap["deviceModel"] = config["deviceModel"] as? String ?: "Unregistered Node"
                nodeMap["ownerEmail"] = dEmail
                nodeMap["ownerName"] = config["ownerName"] as? String ?: ""
                nodeMap["ownerUid"] = dUid
                nodeMap["lastActive"] = config["lastActive"] as? Long ?: 0L
                
                val baseSuspended = config["isSuspended"] as? Boolean ?: false
                nodeMap["isSuspended"] = localIsSuspendedOverrides[resolvedNodeId] ?: baseSuspended
                
                
                val baseCarefluxAi = config["carefluxAiEnabled"] as? Boolean ?: true
                nodeMap["carefluxAiEnabled"] = localCarefluxAiOverrides[resolvedNodeId] ?: baseCarefluxAi
                nodeMap["isRegisteredUser"] = false
                
                mergedList.add(nodeMap)
            }
        }

        mergedList
    }

    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.3f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "alpha"
    )

    val isCatalogueSubTab = selectedSubTab == 6 && selectedNodeForDetail == null
    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (isCatalogueSubTab) Modifier else Modifier.verticalScroll(rememberScrollState())
            )
            .padding(horizontal = 16.dp, vertical = if (isCatalogueSubTab) 8.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(if (isCatalogueSubTab) 8.dp else 12.dp)
    ) {
        // Control Room hierarchy: identity → status → attention → network → activity.
        if (selectedNodeForDetail == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "Overview" to Icons.Filled.Dashboard,
                    "Network" to Icons.Filled.Dns,
                    "Branches" to Icons.Filled.Store,
                    "Analytics" to Icons.Filled.Analytics,
                    "Admin Activity" to Icons.Filled.HistoryToggleOff,
                    "NDPA" to Icons.Filled.Security,
                    "Master Catalogue" to Icons.Filled.Inventory2,
                    "Promotions" to Icons.Filled.Campaign
                ).forEachIndexed { idx, pair ->
                    val isSelected = selectedSubTab == idx
                    Surface(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 92.dp, minHeight = CarefluxTheme.spacing.minTouchTarget)
                            .clickable { selectedSubTab = idx },
                        shape = CarefluxTheme.shapes.button,
                        color = if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.surface,
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.outlineVariant
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = pair.second,
                                contentDescription = pair.first,
                                tint = if (isSelected) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = pair.first,
                                style = CarefluxTheme.typography.buttonLabel,
                                color = if (isSelected) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        if (selectedSubTab == 0) {
            val suspendedNodes = nodesList.filter { it["isSuspended"] as? Boolean ?: false }
            val branchesWithoutManagers = allBranches.filter { (it["managerId"] as? String).isNullOrBlank() }
            val activeCount = nodesList.count { !(it["isSuspended"] as? Boolean ?: false) }
            val hasAttention = suspendedNodes.isNotEmpty() || branchesWithoutManagers.isNotEmpty()

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                    shape = CarefluxTheme.shapes.cardHighlighted
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(42.dp),
                            shape = CarefluxTheme.shapes.card,
                            color = CarefluxTheme.colors.primary.copy(alpha = 0.12f)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Filled.AdminPanelSettings,
                                    contentDescription = null,
                                    tint = CarefluxTheme.colors.primary
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "System Administration",
                                style = CarefluxTheme.typography.screenTitle,
                                color = CarefluxTheme.colors.onSurface
                            )
                            Text(
                                text = "Control Room • System-wide governance",
                                style = CarefluxTheme.typography.body,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                        }
                        Surface(
                            shape = CarefluxTheme.shapes.chipPill,
                            color = CarefluxTheme.colors.successContainer
                        ) {
                            Text(
                                text = "SYSTEM ADMIN",
                                style = CarefluxTheme.typography.taskStatus,
                                color = CarefluxTheme.colors.onSuccessContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                Text(
                    text = "System Status",
                    style = CarefluxTheme.typography.sectionTitle,
                    color = CarefluxTheme.colors.onSurface
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        Triple(Icons.Filled.Dns, nodesList.size.toString(), "Registered nodes"),
                        Triple(Icons.Filled.CheckCircle, activeCount.toString(), "Active nodes"),
                        Triple(Icons.Filled.Shield, suspendedNodes.size.toString(), "Compliance holds"),
                        Triple(Icons.Filled.Store, branchesWithoutManagers.size.toString(), "Unassigned branches")
                    ).forEach { (icon, value, label) ->
                        Card(
                            modifier = Modifier.weight(1f),
                            colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                            border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                            shape = CarefluxTheme.shapes.card
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(icon, contentDescription = null, tint = CarefluxTheme.colors.primary, modifier = Modifier.size(18.dp))
                                Text(value, style = CarefluxTheme.typography.kpiNumber, color = CarefluxTheme.colors.onSurface)
                                Text(label, style = CarefluxTheme.typography.caption, color = CarefluxTheme.colors.onSurfaceVariant, maxLines = 2)
                            }
                        }
                    }
                }

                Text(
                    text = "Requires Attention",
                    style = CarefluxTheme.typography.sectionTitle,
                    color = CarefluxTheme.colors.onSurface
                )

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (hasAttention) CarefluxTheme.colors.errorContainer.copy(alpha = 0.35f) else CarefluxTheme.colors.surface
                    ),
                    border = BorderStroke(
                        1.dp,
                        if (hasAttention) CarefluxTheme.colors.errorBorder else CarefluxTheme.colors.outlineVariant
                    ),
                    shape = CarefluxTheme.shapes.card
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (!hasAttention) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = CarefluxTheme.colors.success, modifier = Modifier.size(20.dp))
                                Text("No current administrative exceptions detected.", style = CarefluxTheme.typography.body, color = CarefluxTheme.colors.onSurface)
                            }
                        } else {
                            if (suspendedNodes.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Filled.Warning, contentDescription = null, tint = CarefluxTheme.colors.error, modifier = Modifier.size(20.dp))
                                    Text(
                                        suspendedNodes.size.toString() + " node" + (if (suspendedNodes.size == 1) "" else "s") + " under compliance hold",
                                        style = CarefluxTheme.typography.body,
                                        color = CarefluxTheme.colors.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(onClick = { selectedSubTab = 1 }) { Text("Review") }
                                }
                            }
                            if (branchesWithoutManagers.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Filled.Store, contentDescription = null, tint = CarefluxTheme.colors.warning, modifier = Modifier.size(20.dp))
                                    Text(
                                        branchesWithoutManagers.size.toString() + " branch" + (if (branchesWithoutManagers.size == 1) "" else "es") + " without an appointed manager",
                                        style = CarefluxTheme.typography.body,
                                        color = CarefluxTheme.colors.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(onClick = { selectedSubTab = 2 }) { Text("Review") }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Card(
                        modifier = Modifier.weight(1f),
                        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                        shape = CarefluxTheme.shapes.card
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Network", style = CarefluxTheme.typography.sectionTitle, color = CarefluxTheme.colors.onSurface)
                            Text("Registered nodes and network configuration.", style = CarefluxTheme.typography.caption, color = CarefluxTheme.colors.onSurfaceVariant)
                            TextButton(onClick = { selectedSubTab = 1 }, contentPadding = PaddingValues(0.dp)) { Text("Open network") }
                        }
                    }
                    Card(
                        modifier = Modifier.weight(1f),
                        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                        shape = CarefluxTheme.shapes.card
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Admin Activity", style = CarefluxTheme.typography.sectionTitle, color = CarefluxTheme.colors.onSurface)
                            Text(
                                auditLogs.size.toString() + " audited event" + (if (auditLogs.size == 1) "" else "s") + " available.",
                                style = CarefluxTheme.typography.caption,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                            TextButton(onClick = { selectedSubTab = 4 }, contentPadding = PaddingValues(0.dp)) { Text("Open audit trail") }
                        }
                    }
                }
            }
        } else if (selectedSubTab == 1) {
            if (selectedNodeForDetail != null) {
                val node = selectedNodeForDetail!!
                val nodeId = node["id"] as? String ?: ""
                val modelName = node["deviceModel"] as? String ?: "Network Node"
                val isSuspended = node["isSuspended"] as? Boolean ?: false

                // Sub-Dashboard Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.08f))
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = { selectedNodeForDetail = null },
                        colors = IconButtonDefaults.iconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                    ) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back to directory", tint = TealPrimary)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = modelName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            color = TealPrimary
                        )
                        Text(
                            text = "Inspecting Node: $nodeId",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Inner segments for database vs diagnostics
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(
                        "Database & Patients" to Icons.Filled.Dns,
                        "Cohort Demographics" to Icons.Filled.Analytics
                    ).forEachIndexed { idx, pair ->
                        val isSelected = selectedDetailTab == idx
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) TealPrimary else Color.Transparent)
                                .clickable { selectedDetailTab = idx }
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = pair.second,
                                contentDescription = null,
                                tint = if (isSelected) CarefluxTheme.colors.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = pair.first,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (isSelected) CarefluxTheme.colors.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (isLoadingNodeDetail) {
                    Box(modifier = Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = TealPrimary)
                    }
                } else {
                    if (selectedDetailTab == 0) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Synced Patient Directory",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = TealPrimary.copy(alpha = 0.15f))
                                ) {
                                    Text(
                                        text = "${syncedCustomers.size} Profiles",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = TealPrimary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            if (nodeDetailError != null) {
                                Card(
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.15f)),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.2f))
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(Icons.Filled.Warning, contentDescription = null, tint = com.example.ui.theme.WarningRed, modifier = Modifier.size(32.dp))
                                        Text("Node Data Unavailable", fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.error)
                                        Text(nodeDetailError ?: "Unable to fetch remote records", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                                    }
                                }
                            } else if (syncedCustomers.isEmpty()) {
                                // Custom Design Empty State
                                Card(
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f)),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 40.dp, horizontal = 24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(16.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(64.dp)
                                                .clip(androidx.compose.foundation.shape.CircleShape)
                                                .background(TealPrimary.copy(alpha = 0.1f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.CloudOff,
                                                contentDescription = null,
                                                tint = TealPrimary,
                                                modifier = Modifier.size(32.dp)
                                            )
                                        }
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = "No Synced Records",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = "No patient profiles or prescription ledgers have been uploaded from this node yet.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                textAlign = TextAlign.Center,
                                                lineHeight = 16.sp
                                            )
                                        }
                                    }
                                }
                            } else {
                                syncedCustomers.forEach { cust ->
                                    val cId = cust["id"]?.toString() ?: ""
                                    val cName = cust["name"] as? String ?: "Anonymous"
                                    val cPhone = cust["phoneNumber"] as? String ?: ""
                                    val cEmail = cust["email"] as? String ?: ""
                                    val cNotes = cust["notes"] as? String ?: ""
                                    val cLoyalty = (cust["loyaltyPoints"] as? Number)?.toInt() ?: 0
                                    val cAge = (cust["age"] as? Number)?.toInt()
                                    val cGender = cust["gender"] as? String ?: ""
                                    val cState = cust["state"] as? String ?: ""
                                    val cLga = cust["lga"] as? String ?: ""
                                    val cCity = cust["city"] as? String ?: ""

                                    val medsForCust = syncedMeds.filter { it["customerId"]?.toString() == cId || it["globalCustomerDocId"]?.toString() == "${nodeId}_$cId" }
                                    val interventionsForCust = syncedInterventions.filter { it["customerId"]?.toString() == cId || it["globalCustomerDocId"]?.toString() == "${nodeId}_$cId" }

                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(16.dp),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                                    ) {
                                        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                                            // Colored side indicator strip
                                            Box(
                                                modifier = Modifier
                                                    .width(4.dp)
                                                    .fillMaxHeight()
                                                    .background(TealPrimary)
                                            )

                                            Column(
                                                modifier = Modifier.padding(16.dp),
                                                verticalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.Top
                                                ) {
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = cName,
                                                            style = MaterialTheme.typography.titleMedium,
                                                            fontWeight = FontWeight.Medium,
                                                            color = TealPrimary
                                                        )
                                                        Spacer(modifier = Modifier.height(2.dp))
                                                        val ageDisplay = if (cAge != null) "$cAge" else "N/A"
                                                        Text(
                                                            text = "Phone: $cPhone | Age: $ageDisplay | Gender: $cGender",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                    Card(
                                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                                                    ) {
                                                        Text(
                                                            text = "Loyalty: $cLoyalty Pts",
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }

                                                val locStr = listOf(cCity, cLga, cState).filter { it.isNotBlank() }.joinToString(", ")
                                                if (locStr.isNotEmpty()) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        Icon(Icons.Filled.Place, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(14.dp))
                                                        Text(
                                                            text = locStr,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            fontWeight = FontWeight.Medium
                                                        )
                                                    }
                                                }

                                                if (cNotes.isNotEmpty()) {
                                                    Column(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clip(RoundedCornerShape(6.dp))
                                                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f))
                                                            .padding(8.dp)
                                                    ) {
                                                        Text(
                                                            text = "Notes: $cNotes",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                }

                                                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))

                                                Text(
                                                    text = "Active Prescriptions (${medsForCust.size})",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                if (medsForCust.isEmpty()) {
                                                    Text(
                                                        text = "• No formulations synced on active profiles.",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                } else {
                                                    medsForCust.forEach { med ->
                                                        val mName = med["medicationName"] as? String ?: ""
                                                        val mDosage = med["customDosage"] as? String ?: ""
                                                        val mCost = (med["cost"] as? Number)?.toDouble() ?: 0.0
                                                        val mNextRefill = (med["nextRefillDate"] as? Number)?.toLong() ?: 0L
                                                        val nextRefillStr = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(mNextRefill))
                                                        
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                        ) {
                                                            Icon(Icons.Filled.RadioButtonChecked, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(8.dp))
                                                            Text(
                                                                text = "$mName ($mDosage) - Cost: ₦$mCost | Next Refill: $nextRefillStr",
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.onSurface
                                                            )
                                                        }
                                                    }
                                                }

                                                if (interventionsForCust.isNotEmpty()) {
                                                    Spacer(modifier = Modifier.height(4.dp))
                                                    Text(
                                                        text = "Clinical Interventions (${interventionsForCust.size})",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.Medium,
                                                        color = MaterialTheme.colorScheme.secondary
                                                    )
                                                    interventionsForCust.forEach { interv ->
                                                        val pres = interv["presentation"] as? String ?: ""
                                                        val rec = interv["recommendation"] as? String ?: ""
                                                        val status = interv["currentStatus"] as? String ?: "Active"
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                                            verticalAlignment = Alignment.Top,
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                        ) {
                                                            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(10.dp).padding(top = 2.dp))
                                                            Text(
                                                                text = "$pres - Rec: $rec | Status: $status",
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        // Cohort Insights tab
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            if (syncedCustomers.isEmpty()) {
                                Card(
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f)),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
                                ) {
                                    Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                        Text(
                                            text = "No analytics compiled. Sync patient profiles to unlock demographic statistics.",
                                            textAlign = TextAlign.Center,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            } else {
                                // Age distribution card
                                Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(16.dp),
                                            verticalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Filled.BarChart, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    text = "Medication Cohort Distribution (Age Group)",
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                            
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))

                                            val allAges = syncedCustomers.map { (it["age"] as? Number)?.toInt() ?: 0 }
                                            val recordedAges = allAges.filter { it > 0 }
                                            val unrecordedCount = allAges.count { it <= 0 }
                                            val categories = listOf(
                                                "1–12" to recordedAges.count { it in 1..12 },
                                                "13–19" to recordedAges.count { it in 13..19 },
                                                "20–35" to recordedAges.count { it in 20..35 },
                                                "36–50" to recordedAges.count { it in 36..50 },
                                                "51–65" to recordedAges.count { it in 51..65 },
                                                "65+" to recordedAges.count { it > 65 },
                                                "Unspecified" to unrecordedCount
                                            ).filter { it.second > 0 || it.first != "Unspecified" }
                                            val maxAgeCount = categories.maxOfOrNull { it.second } ?: 1
                                            
                                            categories.forEach { (label, count) ->
                                                val pct = if (maxAgeCount > 0) count.toFloat() / maxAgeCount else 0.0f
                                                Column(modifier = Modifier.fillMaxWidth()) {
                                                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                                        Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                                        Text("$count Patients", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = TealPrimary)
                                                    }
                                                    Spacer(modifier = Modifier.height(6.dp))
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(8.dp)
                                                            .clip(RoundedCornerShape(4.dp))
                                                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxHeight()
                                                                .fillMaxWidth(pct)
                                                                .clip(RoundedCornerShape(4.dp))
                                                                .background(TealPrimary)
                                                        )
                                                    }
                                                }
                                                Spacer(modifier = Modifier.height(4.dp))
                                            }
                                        }
                                    }

                                    // Gender distribution card
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(16.dp),
                                            verticalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Filled.People, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    text = "Gender Cohorts Registered",
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }

                                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))

                                            val genders = syncedCustomers.map { (it["gender"] as? String)?.trim().orEmpty() }
                                            val recordedGenders = genders.filter { it.isNotBlank() }
                                            val unrecordedGenderCount = genders.count { it.isBlank() }
                                            val entries = listOf(
                                                "Male" to recordedGenders.count { it.equals("Male", ignoreCase = true) },
                                                "Female" to recordedGenders.count { it.equals("Female", ignoreCase = true) },
                                                "Other" to recordedGenders.count { !it.equals("Male", ignoreCase = true) && !it.equals("Female", ignoreCase = true) },
                                                "Unspecified" to unrecordedGenderCount
                                            ).filter { it.second > 0 || it.first != "Unspecified" }
                                            val maxVal = entries.maxOfOrNull { it.second } ?: 1
                                            entries.forEach { (label, count) ->
                                                val score = if (maxVal > 0) count.toFloat() / maxVal else 0f
                                                Column {
                                                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                                        Text(label, style = MaterialTheme.typography.bodyMedium)
                                                        Text("$count Patients", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.secondary)
                                                    }
                                                    Spacer(modifier = Modifier.height(6.dp))
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(8.dp)
                                                            .clip(RoundedCornerShape(4.dp))
                                                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxHeight()
                                                                .fillMaxWidth(score)
                                                                .clip(RoundedCornerShape(4.dp))
                                                                .background(MaterialTheme.colorScheme.secondary)
                                                        )
                                                    }
                                                }
                                                Spacer(modifier = Modifier.height(4.dp))
                                            }
                                        }
                                    }

                                    // Geographic coverage
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(16.dp),
                                            verticalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Filled.Public, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    text = "Geographic Footprint",
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }

                                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))

                                            val states = syncedCustomers.map { it["state"] as? String ?: "" }.filter { it.isNotBlank() }
                                            val statesBreakdown = states.groupBy { it }.map { it.key to it.value.size }.sortedByDescending { it.second }
                                            
                                            Text(
                                                text = "States Breakdown",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Medium,
                                                color = TealPrimary
                                            )
                                            if (statesBreakdown.isEmpty()) {
                                                Text("• No synchronized records containing state specifications.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            } else {
                                                statesBreakdown.forEach { (st, count) ->
                                                    Row(
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                                                    ) {
                                                        Text("📍 $st", style = MaterialTheme.typography.bodyMedium)
                                                        Text("$count Patients", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                                    }
                                                }
                                            }
                                            
                                            Spacer(modifier = Modifier.height(6.dp))
                                            
                                            val cities = syncedCustomers.map { it["city"] as? String ?: "" }.filter { it.isNotBlank() }
                                            val citiesBreakdown = cities.groupBy { it }.map { it.key to it.value.size }.sortedByDescending { it.second }
                                            
                                            Text(
                                                text = "Cities Representative Count",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Medium,
                                                color = TealPrimary
                                            )
                                            if (citiesBreakdown.isEmpty()) {
                                                Text("• No synchronized records containing city specifications.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            } else {
                                                citiesBreakdown.forEach { (city, count) ->
                                                    Row(
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                                                    ) {
                                                        Text("🏢 $city", style = MaterialTheme.typography.bodyMedium)
                                                        Text("$count Patients", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
            } else {
                // Main Nodes List Tab
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Cooperative Node Directory",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Text(
                            text = "${nodesList.size} Devices",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                if (isLoadingNodes) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(color = TealPrimary)
                            Text("Auditing Node Configurations...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else if (nodesList.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                        Text("No connected pharmacy devices discovered.")
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        nodesList.forEach { node ->
                            val isSuspended = node["isSuspended"] as? Boolean ?: false
                            val nodeId = node["id"] as? String ?: ""
                            val modelName = node["deviceModel"] as? String ?: "Generic Node"
                            val lastActiveTime = node["lastActive"] as? Long ?: 0L
                            val carefluxAi = node["carefluxAiEnabled"] as? Boolean ?: true
                            // Redesigned Node Card: 12-Year Designer Signature Left Border Strip
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedNodeForDetail = node },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (isSuspended) MaterialTheme.colorScheme.error.copy(alpha = 0.3f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)
                                ),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (isSuspended) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.05f) else MaterialTheme.colorScheme.surface
                                )
                            ) {
                                Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                                    // Colored vertical indicator
                                    Box(
                                        modifier = Modifier
                                            .width(4.dp)
                                            .fillMaxHeight()
                                            .background(if (isSuspended) com.example.ui.theme.WarningRed else TealPrimary)
                                    )

                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        // Top Row with Device Icon and Soft glow Badge
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                modifier = Modifier.weight(1f),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                // Icon Wrapper
                                                val deviceIcon = if (modelName.contains("samsung", ignoreCase = true)) {
                                                    Icons.Filled.Smartphone
                                                } else if (modelName.contains("emulator", ignoreCase = true) || modelName.contains("simulated", ignoreCase = true)) {
                                                    Icons.Filled.DeveloperMode
                                                } else {
                                                    Icons.Filled.Router
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .size(30.dp)
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .background(if (isSuspended) com.example.ui.theme.WarningRed.copy(alpha = 0.12f) else TealPrimary.copy(alpha = 0.12f)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = deviceIcon,
                                                        contentDescription = null,
                                                        tint = if (isSuspended) com.example.ui.theme.WarningRed else TealPrimary,
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                }

                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = modelName,
                                                        style = MaterialTheme.typography.titleSmall,
                                                        fontWeight = FontWeight.Medium,
                                                        color = if (isSuspended) com.example.ui.theme.WarningRedTitle else MaterialTheme.colorScheme.onSurface,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = "ID: ${if (nodeId.length > 12) nodeId.take(12) + "..." else nodeId}",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        fontSize = 11.sp,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }

                                            Spacer(modifier = Modifier.width(8.dp))

                                            // Breathing Dot Status Badge (Horizontal pill)
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(if (isSuspended) com.example.ui.theme.WarningRedContainerSoft else com.example.ui.theme.OKGreenContainer)
                                                    .padding(horizontal = 6.dp, vertical = 3.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(5.dp)
                                                        .clip(androidx.compose.foundation.shape.CircleShape)
                                                        .background(if (isSuspended) com.example.ui.theme.WarningRed else com.example.ui.theme.OKGreen)
                                                )
                                                Text(
                                                    text = if (isSuspended) "SUSPENDED" else "ACTIVE",
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = if (isSuspended) com.example.ui.theme.WarningRed else com.example.ui.theme.OKGreenText
                                                )
                                            }
                                        }

                                        // Affiliated User Box
                                        val ownerEmail = node["ownerEmail"] as? String ?: ""
                                        val ownerName = node["ownerName"] as? String ?: ""
                                        if (ownerName.isNotEmpty() || ownerEmail.isNotEmpty()) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f))
                                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Person,
                                                    contentDescription = null,
                                                    tint = TealPrimary,
                                                    modifier = Modifier.size(12.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                val disp = if (ownerName.isNotEmpty() && ownerEmail.isNotEmpty()) "$ownerName ($ownerEmail)" else ownerName.ifEmpty { ownerEmail }
                                                Text(
                                                    text = "Affiliation: $disp",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }

                                        // AI status and sync status details row
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(11.dp))
                                                    Text("AI Optimization", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                                Spacer(modifier = Modifier.height(1.dp))
                                                Text(if (carefluxAi) "Active & Running" else "Muted", fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                                    Icon(Icons.Filled.Sync, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(11.dp))
                                                    Text("Last Synced", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                                Spacer(modifier = Modifier.height(1.dp))
                                                val dateStr = if (lastActiveTime > 0) {
                                                    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).apply {
                                                        timeZone = TimeZone.getTimeZone("Africa/Lagos")
                                                    }.format(Date(lastActiveTime))
                                                } else "Never"
                                                Text(dateStr, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                            }
                                        }

                                        // Database inspection button guide
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                            horizontalArrangement = Arrangement.End,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Inspect Node Database & Patients ",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = TealPrimary
                                            )
                                            Icon(
                                                imageVector = Icons.Filled.ArrowForward,
                                                contentDescription = null,
                                                tint = TealPrimary,
                                                modifier = Modifier.size(11.dp)
                                            )
                                        }

                                        // Node action buttons (Clean capsules with glowing touch points)
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            if (isSuspended) {
                                                Button(
                                                    onClick = {
                                                        actionType = "REACTIVATE"
                                                        suspendReason = ""
                                                        nodeToSuspend = node
                                                    },
                                                    colors = ButtonDefaults.buttonColors(containerColor = TealPrimary),
                                                    modifier = Modifier.weight(1f).height(32.dp),
                                                    contentPadding = PaddingValues(0.dp),
                                                    shape = RoundedCornerShape(6.dp)
                                                ) {
                                                    Icon(Icons.Filled.Check, contentDescription = null, tint = CarefluxTheme.colors.onPrimary, modifier = Modifier.size(12.dp))
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Activate Access", color = CarefluxTheme.colors.onPrimary, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                                                }
                                            } else {
                                                OutlinedButton(
                                                    onClick = {
                                                        actionType = "SUSPEND"
                                                        suspendReason = ""
                                                        nodeToSuspend = node
                                                    },
                                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = com.example.ui.theme.WarningRed),
                                                    border = BorderStroke(1.dp, com.example.ui.theme.WarningRed.copy(alpha = 0.5f)),
                                                    modifier = Modifier.weight(1f).height(32.dp),
                                                    contentPadding = PaddingValues(0.dp),
                                                    shape = RoundedCornerShape(6.dp)
                                                ) {
                                                    Icon(Icons.Filled.Block, contentDescription = null, tint = com.example.ui.theme.WarningRed, modifier = Modifier.size(12.dp))
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Suspend Node", fontSize = 10.sp, fontWeight = FontWeight.Medium)
                                                }
                                            }

                                            OutlinedButton(
                                                onClick = {
                                                    viewModel.forceSyncNode(nodeId, modelName) { success, msg ->
                                                        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                                                    }
                                                },
                                                border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.5f)),
                                                modifier = Modifier.weight(1f).height(32.dp),
                                                contentPadding = PaddingValues(0.dp),
                                                shape = RoundedCornerShape(6.dp),
                                                colors = ButtonDefaults.outlinedButtonColors(contentColor = TealPrimary)
                                            ) {
                                                Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(12.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Force Sync", fontSize = 10.sp, fontWeight = FontWeight.Medium)
                                            }

                                            OutlinedButton(
                                                onClick = {
                                                    val newAiVal = !carefluxAi
                                                    viewModel.toggleCarefluxAi(nodeId, modelName, newAiVal) { success, msg ->
                                                        if (success) {
                                                            localCarefluxAiOverrides = localCarefluxAiOverrides + (nodeId to newAiVal)
                                                        }
                                                        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                                                    }
                                                },
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)),
                                                modifier = Modifier.weight(1f).height(32.dp),
                                                contentPadding = PaddingValues(0.dp),
                                                shape = RoundedCornerShape(6.dp),
                                                colors = ButtonDefaults.outlinedButtonColors(contentColor = if (carefluxAi) TealPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                                            ) {
                                                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(12.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(if (carefluxAi) "Mute AI" else "Unmute AI", fontSize = 10.sp, fontWeight = FontWeight.Medium)
                                            }

                                            OutlinedButton(
                                                onClick = {
                                                    nodeToDelete = node
                                                    showDeleteNodeDialog = true
                                                },
                                                colors = ButtonDefaults.outlinedButtonColors(contentColor = com.example.ui.theme.WarningRed),
                                                border = BorderStroke(1.dp, com.example.ui.theme.WarningRed.copy(alpha = 0.5f)),
                                                modifier = Modifier.height(32.dp).width(44.dp),
                                                contentPadding = PaddingValues(0.dp),
                                                shape = RoundedCornerShape(6.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Delete,
                                                    contentDescription = "Delete Node",
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else if (selectedSubTab == 2) {
            // --- Pharmacies / Branches Control Deck ---
            var searchQuery by remember { mutableStateOf("") }
            var showDeleteDialog by remember { mutableStateOf(false) }
            var selectedBranchForDelete by remember { mutableStateOf<Map<String, Any>?>(null) }

            var showEditDialog by remember { mutableStateOf(false) }
            var selectedBranchForEdit by remember { mutableStateOf<Map<String, Any>?>(null) }
            var editBranchName by remember { mutableStateOf("") }
            var editBranchLga by remember { mutableStateOf("") }
            var editBranchState by remember { mutableStateOf("") }

            var showManagerDialog by remember { mutableStateOf(false) }
            var selectedBranchForManager by remember { mutableStateOf<Map<String, Any>?>(null) }
            var managerSearchQuery by remember { mutableStateOf("") }

            var showFeaturesDialog by remember { mutableStateOf(false) }
            var selectedBranchForFeatures by remember { mutableStateOf<Map<String, Any>?>(null) }

            var expandedBranchStaffId by remember { mutableStateOf<String?>(null) }
            var showDeletePharmacistDialog by remember { mutableStateOf(false) }
            var selectedPharmacistForDelete by remember { mutableStateOf<Map<String, Any>?>(null) }
            var showEditStaffRoleDialog by remember { mutableStateOf(false) }
            var selectedStaffForRoleEdit by remember { mutableStateOf<Map<String, Any>?>(null) }

            val directoryResult = (directoryState as? PharmacyDirectoryUiState.Success)?.result
            val allEntries = directoryResult?.entries ?: emptyList()
            val orphanedBranchIds = directoryResult?.orphanedBranchIds ?: emptySet()
            val filteredEntries = remember(allEntries, searchQuery) {
                if (searchQuery.isBlank()) {
                    allEntries
                } else {
                    allEntries.filter { entry ->
                        entry.name.contains(searchQuery, ignoreCase = true) ||
                        entry.branchId.contains(searchQuery, ignoreCase = true) ||
                        entry.lga.contains(searchQuery, ignoreCase = true) ||
                        entry.state.contains(searchQuery, ignoreCase = true)
                    }
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Registered Pharmacy Directory",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Card(
                        colors = CardDefaults.cardColors(containerColor = TealPrimary.copy(alpha = 0.15f))
                    ) {
                        val headerBadgeText = when (directoryState) {
                            is PharmacyDirectoryUiState.Loading -> "Loading…"
                            is PharmacyDirectoryUiState.Error -> "Error"
                            is PharmacyDirectoryUiState.Success -> "${allEntries.size} registered"
                        }
                        Text(
                            text = headerBadgeText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = TealPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                if (orphanedBranchIds.isNotEmpty()) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.15f)
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.25f)),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Info,
                                contentDescription = "Data integrity notice",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Data integrity notice: ${orphanedBranchIds.size} staff record(s) reference branch IDs that are not currently present in the registered pharmacy directory.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search by name, code, LGA, or state...", fontSize = 14.sp) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                    singleLine = true,
                    shape = RoundedCornerShape(8.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f),
                        focusedBorderColor = TealPrimary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)
                    ),
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Filled.Clear, contentDescription = "Clear search", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                )

                when (val state = directoryState) {
                    is PharmacyDirectoryUiState.Loading -> {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.12f)),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 40.dp, horizontal = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = TealPrimary,
                                    modifier = Modifier.size(36.dp),
                                    strokeWidth = 3.dp
                                )
                                Text(
                                    text = "Loading registered pharmacies…",
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                    is PharmacyDirectoryUiState.Error -> {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.15f)),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.2f))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 36.dp, horizontal = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(40.dp)
                                )
                                Text(
                                    text = "Unable to load pharmacy registry.",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    textAlign = TextAlign.Center
                                )
                                Text(
                                    text = "Check the connection and try again.",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Button(
                                    onClick = { viewModel.refreshBranches() },
                                    colors = ButtonDefaults.buttonColors(containerColor = TealPrimary),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Retry", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    is PharmacyDirectoryUiState.Success -> {
                        if (allEntries.isEmpty()) {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.12f)),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 40.dp, horizontal = 24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Storefront,
                                        contentDescription = null,
                                        tint = TealPrimary,
                                        modifier = Modifier.size(48.dp)
                                    )
                                    Text(
                                        text = "No registered pharmacies are currently available.",
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        } else if (filteredEntries.isEmpty()) {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.12f)),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 40.dp, horizontal = 24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.SearchOff,
                                        contentDescription = null,
                                        tint = TealPrimary,
                                        modifier = Modifier.size(48.dp)
                                    )
                                    Text(
                                        text = "No registered branches found matching your search.",
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        } else {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                filteredEntries.forEach { entry ->
                                    val branch = entry.rawBranchData
                                    val bId = entry.branchId
                                    val bName = entry.name
                                    val bLga = entry.lga
                                    val bState = entry.state
                                    val bCreatedAt = entry.createdAt ?: 0L
                                    val bCreatedBy = branch["createdBy"] as? String ?: ""
                                    
                                    val creationDateStr = if (bCreatedAt > 0L) {
                                        SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()).format(Date(bCreatedAt))
                                    } else "Not available"

                                    // Team members count
                                    val staffCount = if (entry.staffMembers.isNotEmpty()) entry.staffMembers.size else pharmacistsList.count { (it["branchId"] as? String) == bId }

                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(10.dp),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                                    ) {
                                        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                                            // Visual color highlight indicator
                                            Box(
                                                modifier = Modifier
                                                    .width(4.dp)
                                                    .fillMaxHeight()
                                                    .background(TealPrimary)
                                            )

                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(12.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.Top
                                                ) {
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                        ) {
                                                            Text(
                                                                text = bName,
                                                                style = MaterialTheme.typography.titleMedium,
                                                                fontWeight = FontWeight.Medium,
                                                                color = TealPrimary,
                                                                fontSize = 15.sp
                                                            )
                                                        }
                                                        Spacer(modifier = Modifier.height(1.dp))
                                                        Text(
                                                            text = "Established: $creationDateStr",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            fontSize = 11.sp
                                                        )
                                                    }

                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        // Copyable Terminal Code pill
                                                        Card(
                                                            colors = CardDefaults.cardColors(
                                                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                                                            ),
                                                            border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.3f)),
                                                            modifier = Modifier.clickable {
                                                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                                val clip = ClipData.newPlainText("Pharmacy Code", bId)
                                                                clipboard.setPrimaryClip(clip)
                                                                Toast.makeText(context, "Code '$bId' copied!", Toast.LENGTH_SHORT).show()
                                                            }
                                                        ) {
                                                            Row(
                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                            ) {
                                                                Text(
                                                                    text = bId,
                                                                    fontSize = 10.sp,
                                                                    fontWeight = FontWeight.Medium,
                                                                    fontFamily = FontFamily.Monospace,
                                                                    color = MaterialTheme.colorScheme.onSurface
                                                                )
                                                                Icon(
                                                                    imageVector = Icons.Filled.ContentCopy,
                                                                    contentDescription = "Copy code",
                                                                    tint = TealPrimary,
                                                                    modifier = Modifier.size(10.dp)
                                                                )
                                                            }
                                                        }

                                                        // Feature Toggles button
                                                        IconButton(
                                                            onClick = {
                                                                selectedBranchForFeatures = branch
                                                                showFeaturesDialog = true
                                                             },
                                                             modifier = Modifier.size(24.dp)
                                                         ) {
                                                             Icon(
                                                                 imageVector = Icons.Filled.ToggleOn,
                                                                 contentDescription = "Feature Toggles",
                                                                 tint = TealPrimary,
                                                                 modifier = Modifier.size(18.dp)
                                                             )
                                                         }

                                                        // Edit button
                                                        IconButton(
                                                            onClick = {
                                                                selectedBranchForEdit = branch
                                                                editBranchName = if (bName != "Not available") bName else ""
                                                                editBranchLga = if (bLga != "Not available") bLga else ""
                                                                editBranchState = if (bState != "Not available") bState else ""
                                                                showEditDialog = true
                                                            },
                                                            modifier = Modifier.size(24.dp)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Filled.Edit,
                                                                contentDescription = "Edit Branch",
                                                                tint = MaterialTheme.colorScheme.primary,
                                                                modifier = Modifier.size(16.dp)
                                                            )
                                                        }

                                                        // Delete button
                                                        IconButton(
                                                            onClick = {
                                                                selectedBranchForDelete = branch
                                                                showDeleteDialog = true
                                                            },
                                                            modifier = Modifier.size(24.dp)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Filled.Delete,
                                                                contentDescription = "Delete Branch",
                                                                tint = MaterialTheme.colorScheme.error,
                                                                modifier = Modifier.size(16.dp)
                                                            )
                                                        }
                                                    }
                                                }

                                                // Location & Team members row
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        Icon(Icons.Filled.Place, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(12.dp))
                                                        val locationText = if (bLga != "Not available" || bState != "Not available") {
                                                            "$bLga, $bState"
                                                        } else {
                                                            "Location: Not available"
                                                        }
                                                        Text(
                                                            text = locationText,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            fontSize = 11.sp
                                                        )
                                                    }

                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(6.dp))
                                                            .background(TealPrimary.copy(alpha = 0.08f))
                                                            .clickable { expandedBranchStaffId = if (expandedBranchStaffId == bId) null else bId }
                                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Filled.Group,
                                                            contentDescription = null,
                                                            tint = TealPrimary,
                                                            modifier = Modifier.size(10.dp)
                                                        )
                                                        Text(
                                                            text = "$staffCount ${if (staffCount == 1) "member" else "members"}",
                                                            fontSize = 9.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            color = TealPrimary
                                                        )
                                                        Icon(
                                                            imageVector = if (expandedBranchStaffId == bId) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                                                            contentDescription = null,
                                                            tint = TealPrimary,
                                                            modifier = Modifier.size(12.dp)
                                                        )
                                                    }
                                                }

                                                // Manager section
                                                HorizontalDivider(
                                                    modifier = Modifier.padding(vertical = 2.dp),
                                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
                                                )

                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    val managerOverride = localBranchManagerOverrides[bId]
                                                    val mName = managerOverride?.get("managerName") ?: entry.managerName ?: branch["managerName"] as? String ?: pharmacistsList.find { (it["branchId"] as? String) == bId && (localPharmacistRoleOverrides[it["id"] as? String ?: ""] ?: it["role"]) == "Branch Manager" }?.let { it["displayName"] as? String } ?: ""
                                                    val mEmail = managerOverride?.get("managerEmail") ?: entry.managerEmail ?: branch["managerEmail"] as? String ?: pharmacistsList.find { (it["branchId"] as? String) == bId && (localPharmacistRoleOverrides[it["id"] as? String ?: ""] ?: it["role"]) == "Branch Manager" }?.let { it["email"] as? String } ?: ""
                                                    
                                                    if (mName.isNotBlank()) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                            modifier = Modifier.weight(1f)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Filled.Shield,
                                                                contentDescription = "Manager",
                                                                tint = TealPrimary,
                                                                modifier = Modifier.size(13.dp)
                                                            )
                                                            Column {
                                                                Text(
                                                                    text = "Mgr: $mName",
                                                                    fontSize = 11.sp,
                                                                    fontWeight = FontWeight.Medium,
                                                                    color = MaterialTheme.colorScheme.onSurface
                                                                )
                                                                if (mEmail.isNotBlank()) {
                                                                    Text(
                                                                        text = mEmail,
                                                                        fontSize = 9.sp,
                                                                        color = SlateTextMedium
                                                                    )
                                                                }
                                                            }
                                                        }
                                                        
                                                        TextButton(
                                                            onClick = {
                                                                selectedBranchForManager = branch
                                                                managerSearchQuery = ""
                                                                showManagerDialog = true
                                                            },
                                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                                            modifier = Modifier.height(24.dp)
                                                        ) {
                                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                                                Icon(Icons.Filled.SwapHoriz, contentDescription = null, modifier = Modifier.size(11.dp), tint = TealPrimary)
                                                                Text("Reassign", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = TealPrimary)
                                                            }
                                                        }
                                                    } else {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                            modifier = Modifier.weight(1f)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Filled.Shield,
                                                                contentDescription = "No Manager",
                                                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                                                modifier = Modifier.size(13.dp)
                                                            )
                                                            Text(
                                                                text = "No Manager Appointed",
                                                                fontSize = 11.sp,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                        
                                                        TextButton(
                                                            onClick = {
                                                                selectedBranchForManager = branch
                                                                managerSearchQuery = ""
                                                                showManagerDialog = true
                                                            },
                                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                                            modifier = Modifier.height(24.dp)
                                                        ) {
                                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                                                Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(11.dp), tint = TealPrimary)
                                                                Text("Appoint", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = TealPrimary)
                                                            }
                                                        }
                                                    }
                                                }

                                                if (expandedBranchStaffId == bId) {
                                                    val branchStaff = if (entry.staffMembers.isNotEmpty()) {
                                                        entry.staffMembers
                                                    } else {
                                                        pharmacistsList.filter { 
                                                            val staffId = it["id"] as? String ?: ""
                                                            (localPharmacistBranchOverrides[staffId] != null && localPharmacistBranchOverrides[staffId] == bName) || 
                                                            (localPharmacistBranchOverrides[staffId] == null && (it["branchId"] as? String) == bId)
                                                        }
                                                    }
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(top = 8.dp)
                                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.1f))
                                                    .padding(8.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = "Registered Staff Members (${branchStaff.size})",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.Medium,
                                                    color = TealPrimary
                                                )
                                                if (branchStaff.isEmpty()) {
                                                    Text("No pharmacists registered in this branch.", fontSize = 10.sp, color = SlateTextMedium)
                                                } else {
                                                    branchStaff.forEach { staff ->
                                                        val staffName = staff["displayName"] as? String ?: "Unknown Name"
                                                        val staffEmail = staff["email"] as? String ?: "No email"
                                                        val staffRole = localPharmacistRoleOverrides[staff["id"] as? String ?: ""] ?: staff["role"] as? String ?: "Pharmacist"
                                                        val staffUid = staff["id"] as? String ?: ""
                                                        
                                                        Row(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .clip(RoundedCornerShape(6.dp))
                                                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.5f))
                                                                .padding(horizontal = 8.dp, vertical = 6.dp),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Column(modifier = Modifier.weight(1f)) {
                                                                Text(staffName, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                                                Text("$staffEmail • $staffRole", fontSize = 10.sp, color = SlateTextMedium)
                                                            }
                                                            Row(
                                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                                verticalAlignment = Alignment.CenterVertically
                                                            ) {
                                                                IconButton(
                                                                    onClick = {
                                                                        selectedStaffForRoleEdit = staff
                                                                        showEditStaffRoleDialog = true
                                                                    },
                                                                    modifier = Modifier.size(24.dp)
                                                                ) {
                                                                    Icon(
                                                                        imageVector = Icons.Filled.Settings,
                                                                        contentDescription = "Edit Role",
                                                                        tint = TealPrimary,
                                                                        modifier = Modifier.size(16.dp)
                                                                    )
                                                                }
                                                                IconButton(
                                                                    onClick = {
                                                                        selectedPharmacistForDelete = staff
                                                                        showDeletePharmacistDialog = true
                                                                    },
                                                                    modifier = Modifier.size(24.dp)
                                                                ) {
                                                                    Icon(
                                                                        imageVector = Icons.Filled.Delete,
                                                                        contentDescription = "Delete Pharmacist",
                                                                        tint = MaterialTheme.colorScheme.error,
                                                                        modifier = Modifier.size(16.dp)
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

                val unassignedStaff = pharmacistsList.filter { 
                    val staffId = it["id"] as? String ?: ""
                    (localPharmacistBranchOverrides[staffId] == null && (it["branchId"] as? String).isNullOrBlank()) || 
                    (localPharmacistBranchOverrides[staffId] != null && localPharmacistBranchOverrides[staffId]!!.isBlank())
                }
                if (unassignedStaff.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Unassigned / Pending Pharmacists (${unassignedStaff.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        color = TealPrimary
                    )
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            unassignedStaff.forEach { staff ->
                                val staffName = staff["displayName"] as? String ?: "Unknown Name"
                                val staffEmail = staff["email"] as? String ?: "No email"
                                val staffRole = localPharmacistRoleOverrides[staff["id"] as? String ?: ""] ?: staff["role"] as? String ?: "Pharmacist"
                                val staffUid = staff["id"] as? String ?: ""
                                
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f))
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(staffName, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                        Text("$staffEmail • $staffRole", fontSize = 10.sp, color = SlateTextMedium)
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        IconButton(
                                            onClick = {
                                                selectedStaffForRoleEdit = staff
                                                showEditStaffRoleDialog = true
                                            },
                                            modifier = Modifier.size(24.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Settings,
                                                contentDescription = "Edit Role",
                                                tint = TealPrimary,
                                                modifier = Modifier.size(16.dp)
                                        )
                                    }
                                        IconButton(
                                            onClick = {
                                                selectedPharmacistForDelete = staff
                                                showDeletePharmacistDialog = true
                                            },
                                            modifier = Modifier.size(24.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Delete,
                                                contentDescription = "Delete Pharmacist",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    }
                                }
                            }
                        }
                    }
                }

                if (showFeaturesDialog && selectedBranchForFeatures != null) {
                    val bId = (selectedBranchForFeatures!!["id"] as? String)?.ifBlank { null }
                        ?: (selectedBranchForFeatures!!["code"] as? String)?.ifBlank { null }
                        ?: (selectedBranchForFeatures!!["branchId"] as? String) ?: ""
                    val bName = selectedBranchForFeatures!!["name"] as? String ?: "this branch"
                    
                    var fCarefluxAi by remember(selectedBranchForFeatures) { mutableStateOf(selectedBranchForFeatures!!["carefluxAiEnabled"] as? Boolean ?: true) }
                    var fClinical by remember(selectedBranchForFeatures) { mutableStateOf(selectedBranchForFeatures!!["clinicalEnabled"] as? Boolean ?: true) }
                    var fMessaging by remember(selectedBranchForFeatures) { mutableStateOf(selectedBranchForFeatures!!["messagingEnabled"] as? Boolean ?: true) }
                    var fRescueMarketplace by remember(selectedBranchForFeatures) { mutableStateOf(selectedBranchForFeatures!!["rescueMarketplaceEnabled"] as? Boolean ?: false) }
                    var fProcurement by remember(selectedBranchForFeatures) { mutableStateOf(selectedBranchForFeatures!!["procurementEnabled"] as? Boolean ?: true) }
                    
                    var isSaving by remember { mutableStateOf(false) }

                    AlertDialog(
                        onDismissRequest = {
                            if (!isSaving) {
                                showFeaturesDialog = false
                                selectedBranchForFeatures = null
                            }
                        },
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Filled.ToggleOn, contentDescription = null, tint = TealPrimary)
                                Text("Feature Controls: $bName", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                            }
                        },
                        text = {
                            Column(
                                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Text(
                                    text = "Enable or disable specific features for this pharmacy location dynamically. Connected devices will synchronize instantly.",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))

                                // Helper Switch Row
                                @Composable
                                fun FeatureSwitchRow(
                                    title: String,
                                    description: String,
                                    checked: Boolean,
                                    onCheckedChange: (Boolean) -> Unit
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { onCheckedChange(!checked) }
                                            .padding(vertical = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                            Text(description, fontSize = 10.sp, color = SlateTextMedium, lineHeight = 12.sp)
                                        }
                                        Switch(
                                            checked = checked,
                                            onCheckedChange = onCheckedChange,
                                            colors = SwitchDefaults.colors(
                                                checkedThumbColor = TealPrimary,
                                                checkedTrackColor = TealPrimary.copy(alpha = 0.4f)
                                            )
                                        )
                                    }
                                }

                                FeatureSwitchRow(
                                    title = "Careflux AI Assistant",
                                    description = "Enables the local AI tasks companion and general medical intelligence chat.",
                                    checked = fCarefluxAi,
                                    onCheckedChange = { fCarefluxAi = it }
                                )

                                FeatureSwitchRow(
                                    title = "Clinical Decision Support (DDI Checks)",
                                    description = "Enables automatic DDI warnings, clinical audits, and intervention logging.",
                                    checked = fClinical,
                                    onCheckedChange = { fClinical = it }
                                )

                                FeatureSwitchRow(
                                    title = "Customer Engagement & WhatsApp",
                                    description = "Enables welfare checks, automated refill alerts, and WhatsApp messaging.",
                                    checked = fMessaging,
                                    onCheckedChange = { fMessaging = it }
                                )

                                FeatureSwitchRow(
                                    title = "Expiry Rescue Marketplace",
                                    description = "Enables internal inter-pharmacy stock rescue. This does not publish stock to customers.",
                                    checked = fRescueMarketplace,
                                    onCheckedChange = { fRescueMarketplace = it }
                                )

                                FeatureSwitchRow(
                                    title = "Procurement & Stock Transfers",
                                    description = "Enables wholesale procurement requests and branch-to-branch stock transfers.",
                                    checked = fProcurement,
                                    onCheckedChange = { fProcurement = it }
                                )
                            }
                        },
                        confirmButton = {
                            Button(
                                enabled = !isSaving,
                                onClick = {
                                    isSaving = true
                                    val features = mapOf(
                                        "carefluxAiEnabled" to fCarefluxAi,
                                        "clinicalEnabled" to fClinical,
                                        "messagingEnabled" to fMessaging,
                                        "rescueMarketplaceEnabled" to fRescueMarketplace,
                                        "procurementEnabled" to fProcurement
                                    )
                                    viewModel.updateBranchFeatures(bId, features) { success, msg ->
                                        isSaving = false
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        if (success) {
                                            showFeaturesDialog = false
                                            selectedBranchForFeatures = null
                                        }
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = TealPrimary)
                            ) {
                                if (isSaving) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = CarefluxTheme.colors.onPrimary, strokeWidth = 2.dp)
                                } else {
                                    Text("Apply Changes", color = CarefluxTheme.colors.onPrimary, fontWeight = FontWeight.Medium)
                                }
                            }
                        },
                        dismissButton = {
                            TextButton(
                                enabled = !isSaving,
                                onClick = {
                                    showFeaturesDialog = false
                                    selectedBranchForFeatures = null
                                }
                            ) {
                                Text("Cancel")
                            }
                        }
                    )
                }

                if (showDeleteDialog && selectedBranchForDelete != null) {
                    val bId = selectedBranchForDelete!!["id"] as? String ?: ""
                    val bName = selectedBranchForDelete!!["name"] as? String ?: "this branch"
                    AlertDialog(
                        onDismissRequest = {
                            showDeleteDialog = false
                            selectedBranchForDelete = null
                        },
                        title = { Text("Delete Branch") },
                        text = { Text("Are you sure you want to delete '$bName' ($bId)? This will delete the branch and remove any linked pharmacists from this branch.") },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    viewModel.deleteBranch(bId) { success, msg ->
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        showDeleteDialog = false
                                        selectedBranchForDelete = null
                                    }
                                }
                            ) {
                                Text("Delete", color = MaterialTheme.colorScheme.error)
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = {
                                    showDeleteDialog = false
                                    selectedBranchForDelete = null
                                }
                            ) {
                                Text("Cancel")
                            }
                        }
                    )
                }

                if (showEditDialog && selectedBranchForEdit != null) {
                    val bId = selectedBranchForEdit!!["id"] as? String ?: ""
                    AlertDialog(
                        onDismissRequest = {
                            showEditDialog = false
                            selectedBranchForEdit = null
                        },
                        title = { Text("Edit Branch Details", fontWeight = FontWeight.Medium) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    value = editBranchName,
                                    onValueChange = { editBranchName = it },
                                    label = { Text("Branch Name") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    shape = RoundedCornerShape(8.dp)
                                )
                                OutlinedTextField(
                                    value = editBranchLga,
                                    onValueChange = { editBranchLga = it },
                                    label = { Text("LGA") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    shape = RoundedCornerShape(8.dp)
                                )
                                OutlinedTextField(
                                    value = editBranchState,
                                    onValueChange = { editBranchState = it },
                                    label = { Text("State") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    shape = RoundedCornerShape(8.dp)
                                )
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    if (editBranchName.isBlank() || editBranchLga.isBlank() || editBranchState.isBlank()) {
                                        Toast.makeText(context, "All fields are required.", Toast.LENGTH_SHORT).show()
                                        return@Button
                                    }
                                    viewModel.updateBranchDetails(bId, editBranchName, editBranchLga, editBranchState) { success, msg ->
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        showEditDialog = false
                                        selectedBranchForEdit = null
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = TealPrimary, contentColor = CarefluxTheme.colors.onPrimary)
                            ) {
                                Text("Save Changes", fontWeight = FontWeight.Medium)
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = {
                                    showEditDialog = false
                                    selectedBranchForEdit = null
                                }
                            ) {
                                Text("Cancel")
                            }
                        }
                    )
                }

                if (showManagerDialog && selectedBranchForManager != null) {
                    val bId = selectedBranchForManager!!["id"] as? String ?: ""
                    val bName = selectedBranchForManager!!["name"] as? String ?: "this branch"
                    val filteredPharmacists = pharmacistsList.filter { pharmacist ->
                        val pName = pharmacist["displayName"] as? String ?: ""
                        val pEmail = pharmacist["email"] as? String ?: ""
                        pName.contains(managerSearchQuery, ignoreCase = true) || pEmail.contains(managerSearchQuery, ignoreCase = true)
                    }

                    AlertDialog(
                        onDismissRequest = {
                            showManagerDialog = false
                            selectedBranchForManager = null
                        },
                        title = { Text("Appoint Manager", fontWeight = FontWeight.Medium) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                Text("Assign a Branch Manager for '$bName' ($bId):", fontSize = 13.sp)
                                
                                OutlinedTextField(
                                    value = managerSearchQuery,
                                    onValueChange = { managerSearchQuery = it },
                                    placeholder = { Text("Filter staff name or email...") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    shape = RoundedCornerShape(8.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = TealPrimary,
                                        unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                                    )
                                )

                                Box(modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
                                    if (filteredPharmacists.isEmpty()) {
                                        Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                            Text("No matching pharmacists found.", fontSize = 12.sp, color = SlateTextMedium)
                                        }
                                    } else {
                                        LazyColumn(
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            items(filteredPharmacists) { pharmacist ->
                                                val pUid = pharmacist["id"] as? String ?: ""
                                                val pName = pharmacist["displayName"] as? String ?: "Unknown"
                                                val pEmail = pharmacist["email"] as? String ?: ""
                                                val pRole = localPharmacistRoleOverrides[pUid] ?: pharmacist["role"] as? String ?: "Pharmacist"
                                                val pBranch = localPharmacistBranchOverrides[pUid] ?: pharmacist["branchName"] as? String ?: "No Branch"

                                                Card(
                                                    colors = CardDefaults.cardColors(
                                                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f)
                                                    ),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable {
                                                            // Dismiss dialog
                                                            showManagerDialog = false
                                                            selectedBranchForManager = null

                                                            // Trigger ViewModel write
                                                            viewModel.appointManager(bId, bName, pUid, pName, pEmail) { success, msg ->
                                                                if (success) {
                                                                    localBranchManagerOverrides = localBranchManagerOverrides + (bId to mapOf(
                                                                        "managerId" to pUid,
                                                                        "managerName" to pName,
                                                                        "managerEmail" to pEmail
                                                                    ))
                                                                    localPharmacistRoleOverrides = localPharmacistRoleOverrides + (pUid to "Branch Manager")
                                                                    localPharmacistBranchOverrides = localPharmacistBranchOverrides + (pUid to bName)
                                                                    
                                                                    // Demote any other managers in this same branch
                                                                    pharmacistsList.forEach { p ->
                                                                        val otherUid = p["id"] as? String ?: ""
                                                                        if (otherUid != pUid && (p["branchId"] as? String) == bId) {
                                                                            val currentRole = localPharmacistRoleOverrides[otherUid] ?: p["role"] as? String ?: ""
                                                                            if (currentRole == "Branch Manager") {
                                                                                localPharmacistRoleOverrides = localPharmacistRoleOverrides + (otherUid to "Pharmacist")
                                                                            }
                                                                        }
                                                                    }
                                                                }
                                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                            }
                                                        }
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(10.dp),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(pName, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                                            Text("$pEmail • $pRole", fontSize = 10.sp, color = SlateTextMedium)
                                                            Text("Branch: $pBranch", fontSize = 10.sp, color = TealPrimary, fontWeight = FontWeight.Medium)
                                                        }
                                                        Icon(
                                                            imageVector = Icons.Filled.ArrowForward,
                                                            contentDescription = "Select",
                                                            tint = TealPrimary,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {},
                        dismissButton = {
                            TextButton(
                                onClick = {
                                    showManagerDialog = false
                                    selectedBranchForManager = null
                                }
                            ) {
                                Text("Cancel")
                            }
                        }
                    )
                }

                if (showDeletePharmacistDialog && selectedPharmacistForDelete != null) {
                    val pUid = selectedPharmacistForDelete!!["id"] as? String ?: ""
                    val pName = selectedPharmacistForDelete!!["displayName"] as? String ?: "this pharmacist"
                    val pBranchId = selectedPharmacistForDelete!!["branchId"] as? String
                    val pRole = selectedPharmacistForDelete!!["role"] as? String

                    AlertDialog(
                        onDismissRequest = {
                            showDeletePharmacistDialog = false
                            selectedPharmacistForDelete = null
                        },
                        title = { Text("Delete Pharmacist Account", fontWeight = FontWeight.Medium) },
                        text = {
                            Text("Are you sure you want to permanently delete the pharmacist account for '$pName'? This action is irreversible and they will lose all access.")
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    viewModel.deletePharmacist(pUid, pName, pBranchId, pRole) { success, msg ->
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        showDeletePharmacistDialog = false
                                        selectedPharmacistForDelete = null
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = CarefluxTheme.colors.onError)
                            ) {
                                Text("Delete", fontWeight = FontWeight.Medium)
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = {
                                    showDeletePharmacistDialog = false
                                    selectedPharmacistForDelete = null
                                }
                            ) {
                                Text("Cancel")
                            }
                        }
                    )
                }

                if (showEditStaffRoleDialog && selectedStaffForRoleEdit != null) {
                    val pUid = selectedStaffForRoleEdit!!["id"] as? String ?: selectedStaffForRoleEdit!!["uid"] as? String ?: ""
                    val pEmail = selectedStaffForRoleEdit!!["email"] as? String ?: ""
                    val pName = selectedStaffForRoleEdit!!["displayName"] as? String ?: "this pharmacist"
                    val currentRoleInDoc = selectedStaffForRoleEdit!!["role"] as? String ?: "Pharmacist"
                    val isApprovedInDoc = selectedStaffForRoleEdit!!["isApproved"] as? Boolean ?: true
                    val isSystemAdminInDoc = selectedStaffForRoleEdit!!["isSystemAdmin"] as? Boolean ?: false
                    val supportedStaffRoles = listOf("Pharmacist", "Branch Manager", "Intern Pharmacist", "Technician", "Cashier")

                    var selectedRole by remember {
                        mutableStateOf(localPharmacistRoleOverrides[pUid] ?: currentRoleInDoc)
                    }
                    val displayStaffRoles = (supportedStaffRoles + currentRoleInDoc.takeIf { it !in supportedStaffRoles })
                        .filterNotNull()
                        .distinct()
                    var isApproved by remember { mutableStateOf(isApprovedInDoc) }
                    var isTargetSystemAdmin by remember { mutableStateOf(isSystemAdminInDoc) }

                    AlertDialog(
                        onDismissRequest = {
                            showEditStaffRoleDialog = false
                            selectedStaffForRoleEdit = null
                        },
                        title = { Text("Configure Pharmacist Settings", fontWeight = FontWeight.Medium) },
                        text = {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                            ) {
                                Text("Edit system role and access permission for '$pName'.", fontSize = 13.sp, color = SlateTextMedium)

                                // Role Dropdown / Selector
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Role Assignment", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = TealPrimary)
                                    displayStaffRoles.forEach { role ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { selectedRole = role }
                                                .padding(vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            RadioButton(
                                                selected = (selectedRole == role),
                                                onClick = { selectedRole = role },
                                                colors = RadioButtonDefaults.colors(selectedColor = TealPrimary)
                                            )
                                            Text(
                                                if (role in supportedStaffRoles) role else "$role (legacy role; not System Admin)",
                                                fontSize = 14.sp
                                            )
                                        }
                                    }
                                }

                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("System Administrator", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                        Text(
                                            "Grants Control Room authority. This is audited and is independent of the staff role.",
                                            fontSize = 11.sp,
                                            color = SlateTextMedium
                                        )
                                    }
                                    Switch(
                                        checked = isTargetSystemAdmin,
                                        onCheckedChange = { isTargetSystemAdmin = it },
                                        colors = SwitchDefaults.colors(checkedThumbColor = TealPrimary)
                                    )
                                }

                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))

                                // Access Permission Toggle
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Workspace Access Approved", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                        Text("If turned off, this staff member will be locked out.", fontSize = 11.sp, color = SlateTextMedium)
                                    }
                                    Switch(
                                        checked = isApproved,
                                        onCheckedChange = { isApproved = it },
                                        colors = SwitchDefaults.colors(checkedThumbColor = TealPrimary)
                                    )
                                }
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    val roleChanged = selectedRole != currentRoleInDoc
                                    val approvalChanged = isApproved != isApprovedInDoc
                                    val authorityChanged = isTargetSystemAdmin != isSystemAdminInDoc

                                    fun applyAuthorityChange() {
                                        if (authorityChanged) {
                                            viewModel.setSystemAdminAuthority(
                                                targetUid = pUid,
                                                targetName = pName,
                                                enabled = isTargetSystemAdmin
                                            ) { _, authorityMessage ->
                                                Toast.makeText(context, authorityMessage, Toast.LENGTH_LONG).show()
                                            }
                                        } else {
                                            Toast.makeText(context, "Settings saved.", Toast.LENGTH_SHORT).show()
                                        }
                                    }

                                    if (!roleChanged && !approvalChanged) {
                                        if (authorityChanged) {
                                            applyAuthorityChange()
                                        } else {
                                            Toast.makeText(context, "No changes to save.", Toast.LENGTH_SHORT).show()
                                        }
                                    } else if (selectedRole !in supportedStaffRoles) {
                                        Toast.makeText(
                                            context,
                                            "Select a supported staff role before changing staff role/access settings.",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    } else {
                                        viewModel.updateStaffRoleOrApproval(pUid, selectedRole, isApproved, pEmail) { success, msg ->
                                            if (!success) {
                                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                            } else {
                                                localPharmacistRoleOverrides = localPharmacistRoleOverrides + (pUid to selectedRole)
                                                if (authorityChanged) applyAuthorityChange()
                                                else Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                    showEditStaffRoleDialog = false
                                    selectedStaffForRoleEdit = null
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = TealPrimary)
                            ) {
                                Text("Save Settings", color = CarefluxTheme.colors.onPrimary, fontWeight = FontWeight.Medium)
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = {
                                    showEditStaffRoleDialog = false
                                    selectedStaffForRoleEdit = null
                                }
                            ) {
                                Text("Cancel")
                            }
                        }
                    )
                }
            }
        } else if (selectedSubTab == 3) {
            // --- LGA Disease Distribution Analytics Block ---
            var selectedLgaFilter by remember { mutableStateOf("All LGAs") }
            var selectedCategoryFilter by remember { mutableStateOf("All Diseases") }
            
            // Extract unique LGAs dynamically
            val lgasList = remember(resolvedAnalyticsCustomers) {
                val found = resolvedAnalyticsCustomers.mapNotNull { it["lga"] as? String }.filter { it.isNotBlank() }.distinct().sorted()
                listOf("All LGAs") + found
            }
            
            // Compile list of disease categories as filter chips
            val categoryChips = listOf("All Diseases", "Antimalarial", "Antibiotic", "Antihypertensive", "Antidiabetic", "Bronchodilator", "Analgesic")
            
            // Execute dynamic data aggregation
            val filteredAnalyticsCustomers = remember(resolvedAnalyticsCustomers, resolvedAnalyticsMeds, selectedLgaFilter, selectedCategoryFilter) {
                resolvedAnalyticsCustomers.filter { c ->
                    val matchesLga = selectedLgaFilter == "All LGAs" || (c["lga"] as? String ?: "").equals(selectedLgaFilter, ignoreCase = true)
                    val matchesCategory = if (selectedCategoryFilter == "All Diseases") {
                        true
                    } else {
                        val custCategory = c["category"] as? String ?: ""
                        custCategory.equals(selectedCategoryFilter, ignoreCase = true) || resolvedAnalyticsMeds.any { m ->
                            (m["customerId"] as? String ?: "") == (c["id"] as? String ?: "") && 
                            (m["category"] as? String ?: "").equals(selectedCategoryFilter, ignoreCase = true)
                        }
                    }
                    matchesLga && matchesCategory
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Interactive Header Card
                Card(
                    colors = CardDefaults.cardColors(containerColor = TealSurface),
                    border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.25f)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Filled.DynamicFeed, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(24.dp))
                            Text(
                                text = "LGA Disease Prevalence Map",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Medium,
                                color = TealTertiary
                            )
                        }
                        Text(
                            text = "Aggregates real-time geo-demographics (States, LGAs, Cities) with prescription flows to compile public health endemic maps and forecast outbreak indices dynamically.",
                            fontSize = 12.5.sp,
                            color = SlateTextMedium,
                            lineHeight = 17.sp
                        )
                    }
                }

                // Filters Panel Row
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Global Filters Portfolio",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        letterSpacing = 0.5.sp
                    )
                    
                    // LGA Selector Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Focus Area (LGA):",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        
                        // Custom dropdown or scrollable chips for LGAs
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        ) {
                            val activeLgaIndex = lgasList.indexOf(selectedLgaFilter)
                            lgasList.take(4).forEach { lga ->
                                val active = selectedLgaFilter == lga
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (active) TealPrimary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                                        .clickable { selectedLgaFilter = lga }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = lga,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (active) CarefluxTheme.colors.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                    
                    // Category Chips Horizontal Scroll
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                    ) {
                        categoryChips.take(4).forEach { cat ->
                            val active = selectedCategoryFilter == cat
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (active) TealPrimary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f))
                                    .clickable { selectedCategoryFilter = cat }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = cat.replace("Antimalarial", "Malaria").replace("Antihypertensive", "Hypertension").replace("Antidiabetic", "Diabetes").replace("Bronchodilator", "Asthma"),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (active) CarefluxTheme.colors.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Interactive Primary KPI Grid
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // KPI 1: Active Caseload
                    Card(
                        modifier = Modifier.weight(1f),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Active Caseload", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = "${filteredAnalyticsCustomers.size}",
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Medium,
                                color = TealPrimary
                            )
                            Text("Geo-linked index", fontSize = 9.sp, color = SlateTextMedium)
                        }
                    }

                    // KPI 2: Vulnerable Cohort
                    Card(
                        modifier = Modifier.weight(1.3f),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Vulnerability Bracket", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val ages = filteredAnalyticsCustomers.mapNotNull { (it["age"] as? Number)?.toInt() }
                            val meanAge = if (ages.isNotEmpty()) ages.average().toInt() else null
                            val groupLabel = when {
                                meanAge == null -> "No Age Data"
                                meanAge < 12 -> "Pediatric"
                                meanAge < 30 -> "Young Adult"
                                meanAge < 60 -> "Mature Adult"
                                else -> "Geriatric"
                            }
                            Text(
                                text = if (meanAge != null) "$groupLabel ($meanAge y/o)" else "No age data",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = TealTertiary,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                            Text("Aggregate mean age", fontSize = 9.sp, color = SlateTextMedium)
                        }
                    }

                    // KPI 3: Outbreak Risk Alert Level
                    Card(
                        modifier = Modifier.weight(1f),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Endemic Risk", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val density = filteredAnalyticsCustomers.size
                            val (lbl, colorBg, colorText) = when {
                                density > 35 -> Triple("EPIDEMIC", com.example.ui.theme.WarningRed.copy(alpha = 0.15f), com.example.ui.theme.WarningRed)
                                density > 15 -> Triple("ELEVATED", CarefluxTheme.colors.warning.copy(alpha = 0.15f), CarefluxTheme.colors.warning)
                                else -> Triple("STABLE", TealPrimary.copy(alpha = 0.15f), TealPrimary)
                            }
                            Card(
                                colors = CardDefaults.cardColors(containerColor = colorBg),
                                modifier = Modifier.padding(vertical = 2.dp)
                            ) {
                                Text(
                                    text = lbl,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colorText,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            Text("Density density score", fontSize = 9.sp, color = SlateTextMedium)
                        }
                    }
                }

                // Graph 1: Disease Prevalence Progression bars
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "Disease Categories Distribution Proportions",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        
                        val categoryTallies = remember(filteredAnalyticsCustomers, resolvedAnalyticsMeds) {
                            val map = mutableMapOf<String, Int>()
                            filteredAnalyticsCustomers.forEach { c ->
                                val cat = c["category"] as? String ?: "Uncategorized"
                                map[cat] = (map[cat] ?: 0) + 1
                            }
                            map.toList().sortedByDescending { it.second }
                        }
                        
                        val totalTally = categoryTallies.sumOf { it.second }.coerceAtLeast(1)
                        
                        categoryTallies.forEach { (cat, count) ->
                            val dispName = cat.replace("Antimalarial", "Malaria Outbreak").replace("Antibiotic", "Typhoid/Bacterial").replace("Antihypertensive", "Hypertension").replace("Antidiabetic", "Diabetes Type II").replace("Bronchodilator", "Asthma").replace("Analgesic", "Arthritis / Pain")
                            val ratio = count.toFloat() / totalTally.toFloat()
                            val barColor = when (cat) {
                                "Antimalarial" -> TealPrimary
                                "Antibiotic" -> CarefluxTheme.colors.info
                                "Antihypertensive" -> com.example.ui.theme.WarningRed
                                "Antidiabetic" -> CarefluxTheme.colors.warning
                                "Bronchodilator" -> CarefluxTheme.colors.clinicalReview
                                else -> CarefluxTheme.colors.onSurfaceVariant
                            }
                            
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(text = dispName, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                                    Text(text = "$count cases (${(ratio * 100).toInt()}%)", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = TealPrimary)
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(10.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(ratio)
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(barColor)
                                    )
                                }
                            }
                        }
                    }
                }

                // Graph 2: Age Bracket Demographics Breakdown
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "Vulnerable Age Brackets Distribution",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        
                        val brackets = remember(filteredAnalyticsCustomers) {
                            var ped = 0
                            var young = 0
                            var mat = 0
                            var ger = 0
                            filteredAnalyticsCustomers.forEach { c ->
                                val age = (c["age"] as? Number)?.toInt()
                                if (age != null) {
                                    when {
                                        age < 12 -> ped++
                                        age <= 25 -> young++
                                        age <= 55 -> mat++
                                        else -> ger++
                                    }
                                }
                            }
                            listOf(
                                "Pediatric (Age < 12)" to ped,
                                "Adolescents (Age 12 - 25)" to young,
                                "Adults (Age 26 - 55)" to mat,
                                "Geriatrics (Age 55+)" to ger
                            )
                        }
                        val maxBracketVal = brackets.maxOf { it.second }.coerceAtLeast(1)
                        val totalBracketSum = brackets.sumOf { it.second }.coerceAtLeast(1)
                        
                        brackets.forEach { (label, count) ->
                            val proportionFraction = count.toFloat() / maxBracketVal.toFloat()
                            val dispFraction = count.toFloat() / totalBracketSum.toFloat()
                            
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = label, 
                                    fontSize = 11.sp, 
                                    modifier = Modifier.width(135.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(18.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(proportionFraction)
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(TealSecondary)
                                    ) {
                                        Text(
                                            text = "$count pt (${(dispFraction*100).toInt()}%)",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = TealTertiary,
                                            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 6.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Row: Gender split proportions
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Gender Splits Quotient",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        
                        val (females, males) = remember(filteredAnalyticsCustomers) {
                            val f = filteredAnalyticsCustomers.count { (it["gender"] as? String)?.equals("Female", ignoreCase = true) == true }
                            val m = filteredAnalyticsCustomers.count { (it["gender"] as? String)?.equals("Male", ignoreCase = true) == true }
                            f to m
                        }
                        val totalG = (females + males).coerceAtLeast(1)
                        val femaleRatio = if (females + males > 0) females.toFloat() / totalG.toFloat() else 0.5f
                        
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Females: $females (${(femaleRatio * 100).toInt()}%)", fontSize = 11.sp, color = CarefluxTheme.colors.clinicalReview, fontWeight = FontWeight.Medium)
                            Text("Males: $males (${((1f - femaleRatio) * 100).toInt()}%)", fontSize = 11.sp, color = CarefluxTheme.colors.info, fontWeight = FontWeight.Medium)
                        }
                        
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(14.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(CarefluxTheme.colors.info) // blue background fills male
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(femaleRatio)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(CarefluxTheme.colors.clinicalReview) // pink bar fills female
                            )
                        }
                    }
                }
            }
        } else if (selectedSubTab == 4) {
            // --- AUDIT TRAIL GOVERNANCE CONSOLE ---
            var auditSearchQuery by remember { mutableStateOf("") }
            var selectedActionCategory by remember { mutableStateOf("ALL") }

            val actionCategories = listOf(
                "ALL" to "All Actions",
                "SUSPEND" to "Suspensions",
                "SYNC" to "Node Sync",
                "ROLE" to "Role / Staff",
                "AI" to "AI Toggles",
                "BRANCH" to "Branches"
            )

            val filteredAuditLogs = remember(auditLogs, auditSearchQuery, selectedActionCategory) {
                auditLogs.filter { log ->
                    val matchesCategory = when (selectedActionCategory) {
                        "ALL" -> true
                        "SUSPEND" -> log.actionPerformed.contains("SUSPEND", ignoreCase = true) || log.actionPerformed.contains("REACTIVATE", ignoreCase = true)
                        "SYNC" -> log.actionPerformed.contains("SYNC", ignoreCase = true)
                        "ROLE" -> log.actionPerformed.contains("ROLE", ignoreCase = true) || log.actionPerformed.contains("STAFF", ignoreCase = true) || log.actionPerformed.contains("MANAGER", ignoreCase = true)
                        "AI" -> log.actionPerformed.contains("AI", ignoreCase = true)
                        "BRANCH" -> log.actionPerformed.contains("BRANCH", ignoreCase = true)
                        else -> true
                    }
                    val query = auditSearchQuery.trim()
                    val matchesQuery = if (query.isBlank()) true else {
                        log.actionPerformed.contains(query, ignoreCase = true) ||
                        log.adminName.contains(query, ignoreCase = true) ||
                        log.affectedNodeId.contains(query, ignoreCase = true) ||
                        log.affectedNodeModel.contains(query, ignoreCase = true) ||
                        log.reason.contains(query, ignoreCase = true)
                    }
                    matchesCategory && matchesQuery
                }.sortedByDescending { it.timestamp }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header Deck
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Security & Governance Audit Trail",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Administrative audit trail of recorded modifications",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = TealPrimary.copy(alpha = 0.12f))
                    ) {
                        Text(
                            text = "${filteredAuditLogs.size} Events",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = TealPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                // Search Bar
                OutlinedTextField(
                    value = auditSearchQuery,
                    onValueChange = { auditSearchQuery = it },
                    placeholder = { Text("Search by admin actor, action, node ID, or rationale...", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.12f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.12f),
                        focusedBorderColor = TealPrimary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)
                    ),
                    trailingIcon = {
                        if (auditSearchQuery.isNotEmpty()) {
                            IconButton(onClick = { auditSearchQuery = "" }, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Filled.Clear, contentDescription = "Clear search", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                )

                // Action Filter Chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    actionCategories.forEach { (catKey, catLabel) ->
                        val isSelected = selectedActionCategory == catKey
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedActionCategory = catKey },
                            label = { Text(catLabel, fontSize = 11.sp, fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TealPrimary,
                                selectedLabelColor = CarefluxTheme.colors.onPrimary
                            )
                        )
                    }
                }

                if (filteredAuditLogs.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Filled.ShieldMoon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(32.dp))
                            Text(
                                text = if (auditLogs.isEmpty()) "No administrative modifications logged yet." else "No audit events match the current filter criteria.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        filteredAuditLogs.forEach { log ->
                            val isCritical = log.actionPerformed.contains("SUSPEND") || log.actionPerformed.contains("DISABLE") || log.actionPerformed.contains("DELETE")
                            val isSuccess = log.actionPerformed.contains("ENABLE") || log.actionPerformed.contains("REACTIVATE") || log.actionPerformed.contains("APPOINT")
                            val actionColor = when {
                                isCritical -> com.example.ui.theme.WarningRed
                                isSuccess -> com.example.ui.theme.OKGreen
                                else -> TealPrimary
                            }
                            val originColorContainer = when {
                                isCritical -> com.example.ui.theme.WarningRedContainerSoft
                                isSuccess -> com.example.ui.theme.OKGreen.copy(alpha = 0.12f)
                                else -> TealPrimary.copy(alpha = 0.08f)
                            }

                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.weight(1f, fill = false)
                                        ) {
                                            Icon(
                                                imageVector = if (isCritical) Icons.Filled.Lock else Icons.Filled.Gavel,
                                                contentDescription = null,
                                                tint = actionColor,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            
                                            // Colored Action tag badge
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(originColorContainer)
                                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                                            ) {
                                                Text(
                                                    text = log.actionPerformed,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = actionColor,
                                                    letterSpacing = 0.5.sp
                                                )
                                            }
                                        }
                                        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(log.timestamp))
                                        Text(
                                            text = dateStr,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Target Identity",
                                                fontSize = 9.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = "${log.affectedNodeModel.ifBlank { "System Record" }} (${if (log.affectedNodeId.length > 14) log.affectedNodeId.take(14) + "..." else log.affectedNodeId})",
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Admin Signature",
                                                fontSize = 9.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = log.adminName.ifBlank { "System Admin" },
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Medium,
                                                color = TealPrimary
                                            )
                                        }
                                    }

                                    // Information box for compliance reason
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f))
                                            .padding(10.dp),
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Info,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(14.dp).padding(top = 1.dp)
                                        )
                                        Text(
                                            text = "Rationale: ${log.reason.ifBlank { "Standard administrative operation execution." }}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            lineHeight = 15.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else if (selectedSubTab == 7) {
            // --- LIVE PHARMACY PROMOTION REVIEW ---
            val items by viewModel.adminPromotionQueue.collectAsStateWithLifecycle()
            val loading by viewModel.adminPromotionLoading.collectAsStateWithLifecycle()
            val error by viewModel.adminPromotionError.collectAsStateWithLifecycle()
            var selectedStatus by remember { mutableStateOf("pending_review") }
            var reasonByPromotion by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
            var actionBusy by remember { mutableStateOf<String?>(null) }

            LaunchedEffect(selectedStatus) { viewModel.loadAdminPromotionQueue(selectedStatus) }
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Pharmacy promotion review", style = CarefluxTheme.typography.screenTitle, color = CarefluxTheme.colors.onSurface)
                Text("Review sponsored pharmacy promotions before they appear to customers. The server enforces reviewer permissions and approval rules.",
                    style = CarefluxTheme.typography.bodySecondary, color = CarefluxTheme.colors.onSurfaceVariant)
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("pending_review", "approved", "rejected", "paused").forEach { status ->
                        FilterChip(selected = selectedStatus == status, onClick = { selectedStatus = status },
                            label = { Text(status.replace('_', ' ').replaceFirstChar { it.uppercase() }) })
                    }
                }
                if (!error.isNullOrBlank()) Text(error.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                if (!loading && items.isEmpty()) {
                    Text("No promotions in this queue.", style = MaterialTheme.typography.bodyMedium, color = CarefluxTheme.colors.onSurfaceVariant)
                }
                items.forEach { item ->
                    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant), shape = CarefluxTheme.shapes.card) {
                        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(item.title, style = CarefluxTheme.typography.cardTitle, color = CarefluxTheme.colors.onSurface)
                            Text(item.headline, style = CarefluxTheme.typography.bodySecondary, color = CarefluxTheme.colors.onSurfaceVariant)
                            Text("Pharmacy: ${item.pharmacyId}  •  Branch: ${item.branchId}", style = CarefluxTheme.typography.metadata, color = CarefluxTheme.colors.onSurfaceVariant)
                            Text("Branch item: ${item.inventoryItemGlobalId}  •  Status: ${item.status}", style = CarefluxTheme.typography.metadata, color = CarefluxTheme.colors.onSurfaceVariant)
                            if (item.imageUrl.isNotBlank()) {
                                TextButton(onClick = {
                                    runCatching { android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(item.imageUrl)) }
                                        .onSuccess { context.startActivity(it) }
                                        .onFailure { Toast.makeText(context, "Unable to open banner image.", Toast.LENGTH_SHORT).show() }
                                }) { Text("View banner image") }
                            }
                            if (selectedStatus == "pending_review") {
                                OutlinedTextField(value = reasonByPromotion[item.id].orEmpty(),
                                    onValueChange = { reasonByPromotion = reasonByPromotion + (item.id to it.take(500)) },
                                    label = { Text("Reason (required for rejection)") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(enabled = actionBusy == null, onClick = {
                                        actionBusy = item.id
                                        viewModel.reviewPharmacyPromotion(item.id, "approve") { ok, message ->
                                            actionBusy = null
                                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                                            if (ok) viewModel.loadAdminPromotionQueue(selectedStatus)
                                        }
                                    }, modifier = Modifier.weight(1f)) { Text("Approve") }
                                    OutlinedButton(enabled = actionBusy == null && reasonByPromotion[item.id].orEmpty().isNotBlank(), onClick = {
                                        actionBusy = item.id
                                        viewModel.reviewPharmacyPromotion(item.id, "reject", reasonByPromotion[item.id].orEmpty()) { ok, message ->
                                            actionBusy = null
                                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                                            if (ok) viewModel.loadAdminPromotionQueue(selectedStatus)
                                        }
                                    }, modifier = Modifier.weight(1f)) { Text("Reject") }
                                }
                            } else if (selectedStatus == "approved") {
                                OutlinedButton(enabled = actionBusy == null && reasonByPromotion[item.id].orEmpty().isNotBlank(), onClick = {
                                    actionBusy = item.id
                                    viewModel.reviewPharmacyPromotion(item.id, "pause", reasonByPromotion[item.id].orEmpty()) { ok, message ->
                                        actionBusy = null
                                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                                        if (ok) viewModel.loadAdminPromotionQueue(selectedStatus)
                                    }
                                }, modifier = Modifier.fillMaxWidth()) { Text("Pause promotion") }
                                OutlinedTextField(value = reasonByPromotion[item.id].orEmpty(),
                                    onValueChange = { reasonByPromotion = reasonByPromotion + (item.id to it.take(500)) },
                                    label = { Text("Pause reason") }, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
        } else if (selectedSubTab == 6) {
            // --- MASTER CATALOGUE: SYSTEM ADMIN AUTHORITY ---
            MasterCatalogueAdminView(viewModel, modifier = Modifier.weight(1f))
        } else if (selectedSubTab == 5) {
            // --- NDPA PRIVACY POLICY & COMPLIANCE PLEDGE TAB ---
            val isPledgeSigned by viewModel.isNdpaPledgeSigned.collectAsStateWithLifecycle()
            var showPledgeDialog by remember { mutableStateOf(false) }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Header Panel
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = if (isPledgeSigned) TealSurface else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.15f)),
                    border = BorderStroke(
                        1.dp,
                        if (isPledgeSigned) TealPrimary.copy(alpha = 0.4f) else MaterialTheme.colorScheme.error.copy(alpha = 0.4f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(
                                imageVector = if (isPledgeSigned) Icons.Filled.VerifiedUser else Icons.Filled.PrivacyTip,
                                contentDescription = null,
                                tint = if (isPledgeSigned) OKGreen else MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(24.dp)
                            )
                            Text(
                                text = if (isPledgeSigned) "Nigeria Data Protection Act (NDPA) - ACTIVE" else "NDPA Data processing pledge required",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = if (isPledgeSigned) TealTertiary else MaterialTheme.colorScheme.error
                            )
                        }

                        Text(
                            text = if (isPledgeSigned) {
                                "Under the Nigeria Data Protection Act (NDPA) 2023, this node is registered as a lawful clinical processor of customer records, WhatsApp prescriptions, and multi-node cloud syncing. Security profiles and consent audits are logged."
                            } else {
                                "Your node is currently operating in offline-first processing mode. To activate care-network cloud synchronizations and secure messaging, the head pharmacist must sign and execute the Data Processing Agreement (DPA) and compliance pledge."
                            },
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (!isPledgeSigned) {
                            Button(
                                onClick = { showPledgeDialog = true },
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.align(Alignment.End)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Filled.Assignment, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text("Sign NDPA Compliance Pledge", fontWeight = FontWeight.Medium, fontSize = 11.sp)
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SuggestionChip(
                                    onClick = {},
                                    label = { Text("Regulatory Status: COMPLIANT", fontSize = 9.sp, fontWeight = FontWeight.Medium, color = OKGreen) },
                                    colors = SuggestionChipDefaults.suggestionChipColors(containerColor = OKGreen.copy(alpha = 0.1f)),
                                    border = BorderStroke(0.5.dp, OKGreen.copy(alpha = 0.4f)),
                                    modifier = Modifier.height(24.dp)
                                )
                                Text(
                                    text = "Audit trail verified ✔",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = OKGreen
                                )
                            }
                        }
                    }
                }

                // Privacy Policy and Legal Overview Block
                Text(
                    text = "Regulatory Overview (NDPA 2023)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = TealTertiary,
                    modifier = Modifier.padding(top = 4.dp)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = SlateBackgroundLight),
                        border = BorderStroke(1.dp, SlateBorderLight),
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Section 26: Consent", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = TealTertiary)
                            Text("Lawful basis of processing requires clear, explicit, affirmative consent from data subjects for medical tracking.", fontSize = 9.sp, lineHeight = 12.sp, color = SlateTextMedium)
                        }
                    }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = SlateBackgroundLight),
                        border = BorderStroke(1.dp, SlateBorderLight),
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Section 34: Rights", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = TealTertiary)
                            Text("Patients hold the right to access, export, rectify, and delete their medical and demographic data instantly.", fontSize = 9.sp, lineHeight = 12.sp, color = SlateTextMedium)
                        }
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = SlateBackgroundLight),
                    border = BorderStroke(1.dp, SlateBorderLight),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Section 39: Security Measures", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = TealTertiary)
                        Text("Provides strict guidelines on encryption, role-based database locking, multi-branch network access, and logs tracking of administrative changes to prevent malicious data leaks.", fontSize = 9.sp, lineHeight = 12.sp, color = SlateTextMedium)
                    }
                }

                // Official Privacy Policy Block
                Text(
                    text = "Careflux Official Patient Data Privacy Policy",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = TealTertiary
                )

                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, SlateBorderLight),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "CAREFLUX CLINICAL NETWORK PRIVACY POLICY\nEffective Date: June 2026\nVersion 1.2 (NDPA Standardized)",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = TealTertiary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Text(
                            text = "1. DATA MINIMIZATION & COLLECTION LIMITS\nWe only collect demographic data (Name, Age, WhatsApp Number, LGA/City) and active clinical prescriptions necessary to provide pharmaceutical dispensing, check severe drug interactions, and alert patients on dynamic medication refills.",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Text(
                            text = "2. CONSENT BY THE DATA SUBJECT\nNo record is uploaded to Firestore or searched in the Global Care Node Registry without explicit opt-in. Patients can select Verbal, OTP-verified, or Written consent channels upon registration or profile updates.",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Text(
                            text = "3. SECURE PROCESSING GUARANTEES\nAll patient data saved in the SQLite/Room database is encrypted. Syncing with care-nodes is secured via SSL with dynamic cryptographic access keys. Administrative changes (such as node suspensions or API access token changes) are logged permanently.",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Text(
                            text = "4. PATIENT CONTROL & AUDITING\nPatients have full rights to request deletion or modification of their clinical records. Pharmacists can update, deactivate, or export these files. Any deletion is immediately recorded in the global node network logs.",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Text(
                            text = "5. COOPERATING DATA PROCESSORS\nBy signing the compliance pledge, the processing pharmacist agrees to handle medical records solely in compliance with the Nigeria Data Protection Act. Negligent disclosure of medical history constitutes a material breach.",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Executive Pledge Signature Dialog
            if (showPledgeDialog) {
                var typedName by remember { mutableStateOf("") }
                var checkbox1 by remember { mutableStateOf(false) }
                var checkbox2 by remember { mutableStateOf(false) }
                var checkbox3 by remember { mutableStateOf(false) }
                var checkbox4 by remember { mutableStateOf(false) }
                var formError by remember { mutableStateOf(false) }

                AlertDialog(
                    onDismissRequest = { showPledgeDialog = false },
                    title = {
                        Text(
                            text = "Execute Data Processing Pledge",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium
                        )
                    },
                    text = {
                        Column(
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Please review the Data Processing Agreement (DPA) stipulations and pledge compliance under penalty of administrative de-registration.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            // Pledge 1
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = checkbox1, onCheckedChange = { checkbox1 = it })
                                Text("I pledge to only register patients who provide explicit, documented consent under Section 26.", fontSize = 10.sp, lineHeight = 12.sp, modifier = Modifier.weight(1f))
                            }
                            // Pledge 2
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = checkbox2, onCheckedChange = { checkbox2 = it })
                                Text("I agree to only trigger WhatsApp/SMS messages to patients who authorized message alerting.", fontSize = 10.sp, lineHeight = 12.sp, modifier = Modifier.weight(1f))
                            }
                            // Pledge 3
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = checkbox3, onCheckedChange = { checkbox3 = it })
                                Text("I commit to maintaining database confidentiality, locking access keys, and recording audits.", fontSize = 10.sp, lineHeight = 12.sp, modifier = Modifier.weight(1f))
                            }
                            // Pledge 4
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = checkbox4, onCheckedChange = { checkbox4 = it })
                                Text("I acknowledge that Careflux is a secure processor, and data leaks will be reported within 72 hrs.", fontSize = 10.sp, lineHeight = 12.sp, modifier = Modifier.weight(1f))
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            OutlinedTextField(
                                value = typedName,
                                onValueChange = { typedName = it; formError = false },
                                label = { Text("Sign Full Pharmacist Name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (formError) {
                                Text("Please sign your name and accept all compliance pledge boxes to continue.", color = Color.Red, fontSize = 9.sp)
                            }
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                if (typedName.isBlank() || !checkbox1 || !checkbox2 || !checkbox3 || !checkbox4) {
                                    formError = true
                                } else {
                                    viewModel.signNdpaPledge(typedName)
                                    showPledgeDialog = false
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = TealPrimary),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Sign & Execute DPA", color = CarefluxTheme.colors.onPrimary, fontWeight = FontWeight.Medium)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showPledgeDialog = false }) {
                            Text("Cancel")
                        }
                    }
                )
            }
        }
    }

    // Dialogue confirmation overlay
    if (nodeToSuspend != null) {
        val targetNode = nodeToSuspend!!
        val model = targetNode["deviceModel"] as? String ?: "Unknown"
        val nId = targetNode["id"] as? String ?: ""

        AlertDialog(
            onDismissRequest = { nodeToSuspend = null },
            title = {
                Text(
                    text = if (actionType == "SUSPEND") "Suspend Node Access" else "Reactivate Node Access",
                    fontWeight = FontWeight.Medium,
                    letterSpacing = (-0.5).sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Are you sure you want to alter network compliance and authorization levels for node '$model'?",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedTextField(
                        value = suspendReason,
                        onValueChange = { suspendReason = it },
                        placeholder = { Text("Reason (e.g. outstanding audit, unverified pharmacist login, subscription overdue...)") },
                        label = { Text("Compliance Reason / Rationale") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(115.dp),
                        singleLine = false,
                        shape = RoundedCornerShape(10.dp)
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val isSuspendVal = (actionType == "SUSPEND")
                        val targetAction = if (isSuspendVal) "SUSPEND" else "REACTIVATE"
                        viewModel.updateNodeStatus(nId, targetAction, suspendReason) { success, msg ->
                            if (success) {
                                localIsSuspendedOverrides = localIsSuspendedOverrides + (nId to isSuspendVal)
                                android.widget.Toast.makeText(context, "Node status updated: $targetAction", android.widget.Toast.LENGTH_SHORT).show()
                            } else {
                                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                        nodeToSuspend = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (actionType == "SUSPEND") MaterialTheme.colorScheme.error else TealPrimary,
                        contentColor = if (actionType == "SUSPEND") MaterialTheme.colorScheme.onError else CarefluxTheme.colors.onPrimary
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Confirm Action", fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(onClick = { nodeToSuspend = null }) {
                    Text("Cancel", fontWeight = FontWeight.Medium)
                }
            }
        )
    }

    if (showDeleteNodeDialog && nodeToDelete != null) {
        val targetNode = nodeToDelete!!
        val model = targetNode["deviceModel"] as? String ?: "Unknown Node"
        val nId = targetNode["id"] as? String ?: ""

        AlertDialog(
            onDismissRequest = {
                showDeleteNodeDialog = false
                nodeToDelete = null
            },
            title = {
                Text(
                    text = "Delete Node Configuration",
                    fontWeight = FontWeight.Medium,
                    letterSpacing = (-0.5).sp
                )
            },
            text = {
                Text(
                    text = "Are you sure you want to delete '$model' ($nId) from the network? This action is irreversible and will remove its configuration and sync registry from Firestore.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteDeviceConfig(nId) { success, msg ->
                            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                            if (success) {
                                showDeleteNodeDialog = false
                                nodeToDelete = null
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Delete", fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showDeleteNodeDialog = false
                        nodeToDelete = null
                    }
                ) {
                    Text("Cancel", fontWeight = FontWeight.Medium)
                }
            }
        )
    }
}
