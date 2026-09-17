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
import com.example.data.remote.FirestoreRemoteDataSourceImpl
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
    val auditLogs by viewModel.adminAuditLogs.collectAsStateWithLifecycle()
    val allBranches by viewModel.allBranches.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // Local override state for instant, offline-resilient UI reactive feedback and sync fallback
    var localIsSuspendedOverrides by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var localCarefluxAiOverrides by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var localBranchManagerOverrides by remember { mutableStateOf<Map<String, Map<String, String>>>(emptyMap()) }
    var localPharmacistRoleOverrides by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var localPharmacistBranchOverrides by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    var selectedSubTab by remember { mutableStateOf(0) } // 0 = Nodes, 1 = Pharmacies, 2 = LGA Analytics, 3 = Audit Trail, 4 = NDPA Compliance
    var pharmacistsList by remember { mutableStateOf<List<Map<String, Any>>>(emptyList()) }
    var deviceConfigsList by remember { mutableStateOf<List<Map<String, Any>>>(emptyList()) }
    var isLoadingNodes by remember { mutableStateOf(true) }

    // Global LGA/Disease Analytics States
    var globalCustomersForAnalytics by remember { mutableStateOf<List<Map<String, Any>>>(emptyList()) }
    var globalMedsForAnalytics by remember { mutableStateOf<List<Map<String, Any>>>(emptyList()) }
    var isLoadingAnalytics by remember { mutableStateOf(false) }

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

    // Live query observer of global patients registries
    LaunchedEffect(selectedSubTab) {
        if (selectedSubTab == 3 || selectedSubTab == 0) {
            isLoadingAnalytics = true
            try {
                val remote = FirestoreRemoteDataSourceImpl()
                val custRes = remote.getAllDocuments("customers")
                if (custRes.isSuccess) {
                    globalCustomersForAnalytics = custRes.getOrDefault(emptyList())
                }
                val medRes = remote.getAllDocuments("customer_medications")
                if (medRes.isSuccess) {
                    globalMedsForAnalytics = medRes.getOrDefault(emptyList())
                }
                isLoadingAnalytics = false
            } catch (e: Exception) {
                isLoadingAnalytics = false
                e.printStackTrace()
            }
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
    val remoteDataSource = remember { com.example.data.remote.FirestoreRemoteDataSourceImpl() }
    val currentAuthUser = remember { authRepository.getCurrentUser() }
    val currentDeviceId = viewModel.deviceId
    val isCurrentSuspended by viewModel.isSuspended.collectAsStateWithLifecycle()
    val isCurrentAiContentEnabled by viewModel.isAiContentEnabled.collectAsStateWithLifecycle()
    val isCurrentCarefluxAiEnabled by viewModel.isCarefluxAiEnabled.collectAsStateWithLifecycle()

    // 1. Fetch dynamic nodes list from RemoteDataSource
    LaunchedEffect(Unit) {
        scope.launch {
            remoteDataSource.observeAllPharmacists().collect { list ->
                pharmacistsList = list
            }
        }
        scope.launch {
            remoteDataSource.observeDeviceConfigs().collect { list ->
                deviceConfigsList = list
                isLoadingNodes = false
            }
        }
    }

    // 2. Specific single-document fallback listeners
    LaunchedEffect(currentAuthUser, currentDeviceId) {
        if (currentAuthUser != null) {
            scope.launch {
                remoteDataSource.observePharmacist(currentAuthUser.uid).collect { profileData ->
                    if (profileData != null) {
                        val currentList = pharmacistsList.toMutableList()
                        val idx = currentList.indexOfFirst { it["id"] == profileData["id"] || it["uid"] == currentAuthUser.uid }
                        if (idx >= 0) {
                            currentList[idx] = profileData
                        } else {
                            currentList.add(profileData)
                        }
                        pharmacistsList = currentList
                    }
                }
            }
            scope.launch {
                remoteDataSource.observeDeviceConfig(currentDeviceId).collect { nodeData ->
                    if (nodeData != null) {
                        val currentList = deviceConfigsList.toMutableList()
                        val idx = currentList.indexOfFirst { it["id"] == nodeData["id"] || it["deviceId"] == currentDeviceId }
                        if (idx >= 0) {
                            currentList[idx] = nodeData
                        } else {
                            currentList.add(nodeData)
                        }
                        deviceConfigsList = currentList
                        isLoadingNodes = false
                    }
                }
            }
        }
    }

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
                    val remote = FirestoreRemoteDataSourceImpl()
                    val custRes = remote.getDocumentsWhereEquals("customers", "syncedFromDevice", nodeId)
                    if (custRes.isSuccess) {
                        syncedCustomers = custRes.getOrDefault(emptyList()).map { d ->
                            val map = d.toMutableMap()
                            map["id"] = map["id"]?.toString() ?: ""
                            map
                        }
                    } else {
                        nodeDetailError = custRes.exceptionOrNull()?.localizedMessage ?: "Failed to retrieve node customer records"
                    }
                    val medRes = remote.getDocumentsWhereEquals("customer_medications", "syncedFromDevice", nodeId)
                    if (medRes.isSuccess) {
                        syncedMeds = medRes.getOrDefault(emptyList()).map { d ->
                            val map = d.toMutableMap()
                            map["id"] = map["id"]?.toString() ?: ""
                            map["customerId"] = map["customerId"]?.toString() ?: ""
                            map
                        }
                    }
                    val intRes = remote.getDocumentsWhereEquals("interventions", "syncedFromDevice", nodeId)
                    if (intRes.isSuccess) {
                        syncedInterventions = intRes.getOrDefault(emptyList()).map { d ->
                            val map = d.toMutableMap()
                            map["id"] = map["id"]?.toString() ?: ""
                            map["customerId"] = map["customerId"]?.toString() ?: ""
                            map
                        }
                    }
                    isLoadingNodeDetail = false
                } catch (e: Exception) {
                    isLoadingNodeDetail = false
                    nodeDetailError = e.localizedMessage ?: "Failed to connect to node data service"
                    e.printStackTrace()
                }
            }
        }
    }

    val nodesList = remember(
        pharmacistsList, 
        deviceConfigsList, 
        currentDeviceId, 
        isCurrentSuspended, 
        isCurrentAiContentEnabled, 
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
            
            nodeMap["aiContentEnabled"] = matchingConfig?.get("aiContentEnabled") as? Boolean ?: (pharmacist["aiContentEnabled"] as? Boolean ?: true)
            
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
                
                nodeMap["aiContentEnabled"] = config["aiContentEnabled"] as? Boolean ?: true
                
                val baseCarefluxAi = config["carefluxAiEnabled"] as? Boolean ?: true
                nodeMap["carefluxAiEnabled"] = localCarefluxAiOverrides[resolvedNodeId] ?: baseCarefluxAi
                nodeMap["isRegisteredUser"] = false
                
                mergedList.add(nodeMap)
            }
        }

        // 3. Robust Fallback: Always guarantee that the caller's active device (this simulated node) appears in directory
        val hasCurrent = mergedList.any { 
            val id = it["id"] as? String ?: ""
            val uid = it["ownerUid"] as? String ?: ""
            id == currentDeviceId || (currentAuthUser != null && uid == currentAuthUser.uid)
        }
        if (!hasCurrent) {
            val nodeMap = mutableMapOf<String, Any>()
            nodeMap["id"] = currentDeviceId
            
            var modelName = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
            modelName = modelName.replace("google", "Google")
                .replace("Google Google", "Google")
                .trim()
            if (modelName.isBlank() || modelName.equals("unknown unknown", ignoreCase = true)) {
                modelName = "Simulated Android Device (CPU Node)"
            }
            
            nodeMap["deviceModel"] = modelName
            nodeMap["ownerEmail"] = currentAuthUser?.email ?: "maduemeziachinedu6@gmail.com"
            nodeMap["ownerName"] = currentAuthUser?.displayName ?: "Madueke Chinedu"
            nodeMap["ownerUid"] = currentAuthUser?.uid ?: ""
            nodeMap["lastActive"] = System.currentTimeMillis()
            nodeMap["isSuspended"] = localIsSuspendedOverrides[currentDeviceId] ?: isCurrentSuspended
            nodeMap["aiContentEnabled"] = isCurrentAiContentEnabled
            nodeMap["carefluxAiEnabled"] = localCarefluxAiOverrides[currentDeviceId] ?: isCurrentCarefluxAiEnabled
            nodeMap["isRegisteredUser"] = true
            mergedList.add(nodeMap)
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Hero Header (Redesigned Slate-Vibe backdrop)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f))
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Control Room",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.5).sp,
                    color = TealPrimary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Administrative Console & Network Overlord • Wellivox Group",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Active Pulse Network KPI metrics overview (Saves screen estate and gives real-time dashboard vibes)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.12f)),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Metric 1: Total Nodes
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Dns,
                        contentDescription = null,
                        tint = TealPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${nodesList.size}",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Total Nodes",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Metric 2: Active Nodes (pulsing indicator)
                val activeCount = nodesList.count { !(it["isSuspended"] as? Boolean ?: false) }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.height(18.dp)) {
                        Box(
                            modifier = Modifier
                                .size(14.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(com.example.ui.theme.OKGreen.copy(alpha = pulseAlpha * 0.35f))
                        )
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(com.example.ui.theme.OKGreen)
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "$activeCount",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Black,
                        color = com.example.ui.theme.OKGreenText
                    )
                    Text(
                        text = "Active & secure",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Metric 3: Critical holds
                val suspendedCount = nodesList.count { it["isSuspended"] as? Boolean ?: false }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Shield,
                        contentDescription = null,
                        tint = if (suspendedCount > 0) com.example.ui.theme.WarningRed else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "$suspendedCount",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Black,
                        color = if (suspendedCount > 0) com.example.ui.theme.WarningRed else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Compliance holds",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Sub-navigation tabs (Segmented Style - Icon + Label for command-center clarity)
        if (selectedNodeForDetail == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(
                    "Overview" to Icons.Filled.Dashboard,
                    "Nodes" to Icons.Filled.Dns,
                    "Pharmacies" to Icons.Filled.Store,
                    "Analytics" to Icons.Filled.Analytics,
                    "Audit" to Icons.Filled.HistoryToggleOff,
                    "NDPA" to Icons.Filled.Security
                ).forEachIndexed { idx, pair ->
                    val isSelected = selectedSubTab == idx
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) TealPrimary else Color.Transparent)
                            .clickable { selectedSubTab = idx }
                            .padding(vertical = 8.dp, horizontal = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = pair.second,
                                contentDescription = pair.first,
                                tint = if (isSelected) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = pair.first,
                                fontSize = 9.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        if (selectedSubTab == 0) {
            // --- Control Room Landing / Executive Overview ---
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Command Center Status Banner
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.3f)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(androidx.compose.foundation.shape.CircleShape)
                                        .background(com.example.ui.theme.OKGreen)
                                )
                                Text(
                                    text = "System Operational",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = com.example.ui.theme.OKGreenText
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                            ) {
                                Text(
                                    text = "Local Node: ${currentDeviceId.take(8)}",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        Text(
                            text = "Admin Control Room Overview",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Real-time governance console for multi-branch operations, fleet synchronization, and clinical compliance.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 16.sp
                        )
                    }
                }

                // Operational Attention & Alerts Section
                val suspendedNodes = nodesList.filter { it["isSuspended"] as? Boolean ?: false }
                val branchesWithoutManagers = allBranches.filter { (it["managerId"] as? String).isNullOrBlank() }
                val hasAlerts = suspendedNodes.isNotEmpty() || branchesWithoutManagers.isNotEmpty()

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (hasAlerts) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.1f)
                        else com.example.ui.theme.OKGreen.copy(alpha = 0.08f)
                    ),
                    border = BorderStroke(
                        1.dp,
                        if (hasAlerts) MaterialTheme.colorScheme.error.copy(alpha = 0.25f)
                        else com.example.ui.theme.OKGreen.copy(alpha = 0.25f)
                    ),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(
                                imageVector = if (hasAlerts) Icons.Filled.Warning else Icons.Filled.CheckCircle,
                                contentDescription = null,
                                tint = if (hasAlerts) com.example.ui.theme.WarningRed else com.example.ui.theme.OKGreen,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = if (hasAlerts) "Attention & Operational Alerts" else "Fleet Health Status",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = if (hasAlerts) MaterialTheme.colorScheme.error else com.example.ui.theme.OKGreenText
                            )
                        }

                        if (!hasAlerts) {
                            Text(
                                text = "All network nodes and pharmacy branches are operational with zero active compliance locks.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            if (suspendedNodes.isNotEmpty()) {
                                Text(
                                    text = "${suspendedNodes.size} node(s) currently under administrative compliance hold:",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.error
                                )
                                suspendedNodes.forEach { node ->
                                    val nId = node["id"] as? String ?: ""
                                    val nModel = node["deviceModel"] as? String ?: "Device Node"
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surface)
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column {
                                            Text(nModel, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                            Text("ID: $nId", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                selectedSubTab = 1
                                                selectedNodeForDetail = node
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            modifier = Modifier.height(30.dp)
                                        ) {
                                            Text("Inspect", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }

                            if (branchesWithoutManagers.isNotEmpty()) {
                                Text(
                                    text = "${branchesWithoutManagers.size} pharmacy branch(es) without appointed manager:",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = com.example.ui.theme.WarningRed
                                )
                                branchesWithoutManagers.take(3).forEach { branch ->
                                    val bName = branch["name"] as? String ?: "Pharmacy Branch"
                                    val bLga = branch["lga"] as? String ?: ""
                                    val bState = branch["state"] as? String ?: ""
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surface)
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column {
                                            Text(bName, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                            Text("$bLga, $bState", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        OutlinedButton(
                                            onClick = { selectedSubTab = 2 },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            modifier = Modifier.height(30.dp)
                                        ) {
                                            Text("Appoint", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Recent Activity / Governance Feed
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Recent Administrative Activity",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (auditLogs.isNotEmpty()) {
                                TextButton(
                                    onClick = { selectedSubTab = 4 },
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Text("View All", fontSize = 11.sp, color = TealPrimary, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        if (auditLogs.isEmpty()) {
                            Text(
                                text = "No administrative events logged yet. All actions are audited in real time.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            val sdf = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
                            auditLogs.take(5).forEach { log ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.1f))
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Surface(
                                        color = TealPrimary.copy(alpha = 0.15f),
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = sdf.format(Date(log.timestamp)),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = TealPrimary,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(
                                                text = log.actionPerformed,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = "by ${log.adminName}",
                                                fontSize = 10.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        val target = log.affectedNodeModel ?: log.affectedNodeId ?: ""
                                        if (target.isNotBlank()) {
                                            Text(
                                                text = "Target: $target${if (log.reason.isNotBlank()) " • ${log.reason}" else ""}",
                                                fontSize = 10.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Quick Navigation Command Shortcuts
                Text(
                    text = "Operational Command Shortcuts",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { selectedSubTab = 1 },
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f)),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Filled.Dns, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(20.dp))
                            Text("Node Fleet", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            Text("Configure hardware nodes & sync", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                        }
                    }
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { selectedSubTab = 2 },
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f)),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Filled.Store, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(20.dp))
                            Text("Pharmacies", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            Text("Branches & staff governance", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { selectedSubTab = 3 },
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f)),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Filled.Analytics, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(20.dp))
                            Text("Analytics", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            Text("LGA epidemiology distributions", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                        }
                    }
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { selectedSubTab = 4 },
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f)),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Filled.HistoryToggleOff, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(20.dp))
                            Text("Audit Trail", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            Text("Full security mutation logs", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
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
                            fontWeight = FontWeight.Bold,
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
                                tint = if (isSelected) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = pair.first,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant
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
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = TealPrimary.copy(alpha = 0.15f))
                                ) {
                                    Text(
                                        text = "${syncedCustomers.size} Profiles",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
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
                                        Text("Node Data Unavailable", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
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
                                                fontWeight = FontWeight.Bold,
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
                                    val cAge = (cust["age"] as? Number)?.toInt() ?: 30
                                    val cGender = cust["gender"] as? String ?: "Male"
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
                                                            fontWeight = FontWeight.Bold,
                                                            color = TealPrimary
                                                        )
                                                        Spacer(modifier = Modifier.height(2.dp))
                                                        Text(
                                                            text = "Phone: $cPhone | Age: $cAge | Gender: $cGender",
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
                                                            fontWeight = FontWeight.Bold,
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
                                                            fontWeight = FontWeight.SemiBold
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
                                                    fontWeight = FontWeight.Bold,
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
                                                        fontWeight = FontWeight.Bold,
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
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                            
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))

                                            val ages = syncedCustomers.map { (it["age"] as? Number)?.toInt() ?: 30 }
                                            val categories = listOf(
                                                "0–12" to ages.count { it in 0..12 },
                                                "13–19" to ages.count { it in 13..19 },
                                                "20–35" to ages.count { it in 20..35 },
                                                "36–50" to ages.count { it in 36..50 },
                                                "51–65" to ages.count { it in 51..65 },
                                                "65+" to ages.count { it > 65 }
                                            )
                                            val maxAgeCount = categories.maxOfOrNull { it.second } ?: 1
                                            
                                            categories.forEach { (label, count) ->
                                                val pct = if (maxAgeCount > 0) count.toFloat() / maxAgeCount else 0.0f
                                                Column(modifier = Modifier.fillMaxWidth()) {
                                                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                                        Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                                        Text("$count Patients", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = TealPrimary)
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
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }

                                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))

                                            val genders = syncedCustomers.map { it["gender"] as? String ?: "Male" }
                                            val entries = listOf(
                                                "Male" to genders.count { it.equals("Male", ignoreCase = true) },
                                                "Female" to genders.count { it.equals("Female", ignoreCase = true) },
                                                "Other" to genders.count { !it.equals("Male", ignoreCase = true) && !it.equals("Female", ignoreCase = true) }
                                            )
                                            val maxVal = entries.maxOfOrNull { it.second } ?: 1
                                            entries.forEach { (label, count) ->
                                                val score = if (maxVal > 0) count.toFloat() / maxVal else 0f
                                                Column {
                                                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                                        Text(label, style = MaterialTheme.typography.bodyMedium)
                                                        Text("$count Patients", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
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
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }

                                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))

                                            val states = syncedCustomers.map { it["state"] as? String ?: "" }.filter { it.isNotBlank() }
                                            val statesBreakdown = states.groupBy { it }.map { it.key to it.value.size }.sortedByDescending { it.second }
                                            
                                            Text(
                                                text = "States Breakdown",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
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
                                                        Text("$count Patients", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                                                    }
                                                }
                                            }
                                            
                                            Spacer(modifier = Modifier.height(6.dp))
                                            
                                            val cities = syncedCustomers.map { it["city"] as? String ?: "" }.filter { it.isNotBlank() }
                                            val citiesBreakdown = cities.groupBy { it }.map { it.key to it.value.size }.sortedByDescending { it.second }
                                            
                                            Text(
                                                text = "Cities Representative Count",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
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
                                                        Text("$count Patients", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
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
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Text(
                            text = "${nodesList.size} Devices",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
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
                            val aiEnabled = node["aiContentEnabled"] as? Boolean ?: true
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
                                                        fontWeight = FontWeight.Bold,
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
                                                    fontWeight = FontWeight.Bold,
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
                                                    fontWeight = FontWeight.SemiBold,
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
                                                Text(if (carefluxAi) "Active & Running" else "Muted", fontSize = 11.sp, fontWeight = FontWeight.Bold)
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
                                                Text(dateStr, fontSize = 11.sp, fontWeight = FontWeight.Bold)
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
                                                fontWeight = FontWeight.Bold,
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
                                                    Icon(Icons.Filled.Check, contentDescription = null, tint = Color.Black, modifier = Modifier.size(12.dp))
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Activate Access", color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold)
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
                                                    Text("Suspend Node", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                                }
                                            }

                                            OutlinedButton(
                                                onClick = {
                                                    val currentTime = System.currentTimeMillis()
                                                    scope.launch {
                                                        remoteDataSource.upsertDocument("device_configs", nodeId, mapOf(
                                                            "deviceId" to nodeId,
                                                            "deviceModel" to modelName,
                                                            "aiContentEnabled" to true,
                                                            "carefluxAiEnabled" to true,
                                                            "lastActive" to currentTime
                                                        ))
                                                        val sdf = java.text.SimpleDateFormat("MMMM d, yyyy, h:mm:ss a", java.util.Locale.getDefault()).apply {
                                                            timeZone = java.util.TimeZone.getTimeZone("Africa/Lagos")
                                                        }
                                                        val dateString = sdf.format(java.util.Date(currentTime))
                                                        android.widget.Toast.makeText(context, "Node sync forced: $dateString", android.widget.Toast.LENGTH_SHORT).show()
                                                        val adminActor = currentAuthUser?.displayName?.takeIf { it.isNotBlank() }
                                                            ?: currentAuthUser?.email?.takeIf { it.isNotBlank() }
                                                            ?: currentAuthUser?.uid?.takeIf { it.isNotBlank() }
                                                            ?: "Admin"
                                                        viewModel.logAdminAction(
                                                            admin = adminActor,
                                                            action = "FORCE_SYNC_NODE",
                                                            nodeId = nodeId,
                                                            nodeModel = modelName,
                                                            reason = "Manual Admin Force Sync"
                                                        )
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
                                                Text("Force Sync", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            }

                                            OutlinedButton(
                                                onClick = {
                                                    val newAiVal = !carefluxAi
                                                    localCarefluxAiOverrides = localCarefluxAiOverrides + (nodeId to newAiVal)
                                                    
                                                    val remote = FirestoreRemoteDataSourceImpl()
                                                    val scope = kotlinx.coroutines.MainScope()
                                                    scope.launch {
                                                        remote.upsertDocument("device_configs", nodeId, mapOf("carefluxAiEnabled" to newAiVal))
                                                        remote.upsertDocument("registered_pharmacists", nodeId, mapOf("carefluxAiEnabled" to newAiVal))
                                                        val pharmacistByDevice = remote.getDocumentsWhereEquals("registered_pharmacists", "deviceId", nodeId)
                                                        if (pharmacistByDevice.isSuccess) {
                                                            pharmacistByDevice.getOrNull()?.forEach { pharmacistDoc ->
                                                                val pId = pharmacistDoc["id"] as? String
                                                                if (!pId.isNullOrBlank()) {
                                                                    remote.upsertDocument("registered_pharmacists", pId, mapOf("carefluxAiEnabled" to newAiVal))
                                                                }
                                                            }
                                                        }
                                                    }
 
                                                    val adminActor = currentAuthUser?.displayName?.takeIf { it.isNotBlank() }
                                                        ?: currentAuthUser?.email?.takeIf { it.isNotBlank() }
                                                        ?: currentAuthUser?.uid?.takeIf { it.isNotBlank() }
                                                        ?: "Admin"
                                                    viewModel.logAdminAction(
                                                        admin = adminActor,
                                                        action = if (newAiVal) "ENABLE_AI_SUPPORT" else "DISABLE_AI_SUPPORT",
                                                        nodeId = nodeId,
                                                        nodeModel = modelName,
                                                        reason = "Manual Admin Configuration override"
                                                    )
                                                },
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)),
                                                modifier = Modifier.weight(1f).height(32.dp),
                                                contentPadding = PaddingValues(0.dp),
                                                shape = RoundedCornerShape(6.dp),
                                                colors = ButtonDefaults.outlinedButtonColors(contentColor = if (carefluxAi) TealPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                                            ) {
                                                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(12.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(if (carefluxAi) "Mute AI" else "Unmute AI", fontSize = 10.sp, fontWeight = FontWeight.Bold)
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

            val filteredBranches = remember(allBranches, searchQuery) {
                if (searchQuery.isBlank()) {
                    allBranches
                } else {
                    allBranches.filter { branch ->
                        val bName = branch["name"] as? String ?: ""
                        val bId = branch["id"] as? String ?: ""
                        val bLga = branch["lga"] as? String ?: ""
                        val bState = branch["state"] as? String ?: ""
                        bName.contains(searchQuery, ignoreCase = true) ||
                        bId.contains(searchQuery, ignoreCase = true) ||
                        bLga.contains(searchQuery, ignoreCase = true) ||
                        bState.contains(searchQuery, ignoreCase = true)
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
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Card(
                        colors = CardDefaults.cardColors(containerColor = TealPrimary.copy(alpha = 0.15f))
                    ) {
                        Text(
                            text = "${allBranches.size} registered",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = TealPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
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

                if (filteredBranches.isEmpty()) {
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
                        filteredBranches.forEach { branch ->
                            val bId = branch["id"] as? String ?: "Unknown Code"
                            val bName = branch["name"] as? String ?: "Unnamed Pharmacy"
                            val bLga = branch["lga"] as? String ?: "Ikeja"
                            val bState = branch["state"] as? String ?: "Lagos"
                            val bCreatedAt = branch["createdAt"] as? Long ?: 0L
                            val bCreatedBy = branch["createdBy"] as? String ?: ""
                            
                            val creationDateStr = if (bCreatedAt > 0L) {
                                SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()).format(Date(bCreatedAt))
                            } else "Legendary Node"

                            // Team members count
                            val staffCount = pharmacistsList.count { (it["branchId"] as? String) == bId }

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
                                                Text(
                                                    text = bName,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = TealPrimary,
                                                    fontSize = 15.sp
                                                )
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
                                                            fontWeight = FontWeight.Bold,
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
                                                        editBranchName = bName
                                                        editBranchLga = bLga
                                                        editBranchState = bState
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
                                                Text(
                                                    text = "$bLga, $bState",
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
                                                    fontWeight = FontWeight.Bold,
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
                                            val mName = managerOverride?.get("managerName") ?: branch["managerName"] as? String ?: pharmacistsList.find { (it["branchId"] as? String) == bId && (localPharmacistRoleOverrides[it["id"] as? String ?: ""] ?: it["role"]) == "Branch Manager" }?.let { it["displayName"] as? String } ?: ""
                                            val mEmail = managerOverride?.get("managerEmail") ?: branch["managerEmail"] as? String ?: pharmacistsList.find { (it["branchId"] as? String) == bId && (localPharmacistRoleOverrides[it["id"] as? String ?: ""] ?: it["role"]) == "Branch Manager" }?.let { it["email"] as? String } ?: ""
                                            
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
                                                            fontWeight = FontWeight.Bold,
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
                                                        Text("Reassign", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = TealPrimary)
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
                                                        Text("Appoint", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = TealPrimary)
                                                    }
                                                }
                                            }
                                        }

                                        if (expandedBranchStaffId == bId) {
                                            val branchStaff = pharmacistsList.filter { 
                                                val staffId = it["id"] as? String ?: ""
                                                (localPharmacistBranchOverrides[staffId] != null && localPharmacistBranchOverrides[staffId] == bName) || 
                                                (localPharmacistBranchOverrides[staffId] == null && (it["branchId"] as? String) == bId)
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
                                                    fontWeight = FontWeight.Bold,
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
                                                                Text(staffName, fontSize = 12.sp, fontWeight = FontWeight.Bold)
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
                        fontWeight = FontWeight.Bold,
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
                                        Text(staffName, fontSize = 12.sp, fontWeight = FontWeight.Bold)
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
                    
                    var fAiContent by remember(selectedBranchForFeatures) { mutableStateOf(selectedBranchForFeatures!!["aiContentEnabled"] as? Boolean ?: true) }
                    var fCarefluxAi by remember(selectedBranchForFeatures) { mutableStateOf(selectedBranchForFeatures!!["carefluxAiEnabled"] as? Boolean ?: true) }
                    var fClinical by remember(selectedBranchForFeatures) { mutableStateOf(selectedBranchForFeatures!!["clinicalEnabled"] as? Boolean ?: true) }
                    var fMessaging by remember(selectedBranchForFeatures) { mutableStateOf(selectedBranchForFeatures!!["messagingEnabled"] as? Boolean ?: true) }
                    var fTriage by remember(selectedBranchForFeatures) { mutableStateOf(selectedBranchForFeatures!!["triageEnabled"] as? Boolean ?: true) }
                    var fMarketplace by remember(selectedBranchForFeatures) { mutableStateOf(selectedBranchForFeatures!!["marketplaceEnabled"] as? Boolean ?: true) }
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
                                Text("Feature Controls: $bName", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
                                            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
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
                                    title = "AI Content Engine",
                                    description = "Enables campaign & outreach messaging powered by the Gemini AI Engine.",
                                    checked = fAiContent,
                                    onCheckedChange = { fAiContent = it }
                                )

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
                                    title = "Pharmacy Triage Dashboard",
                                    description = "Enables digital triage logs and emergency clinical routing.",
                                    checked = fTriage,
                                    onCheckedChange = { fTriage = it }
                                )

                                FeatureSwitchRow(
                                    title = "Expiry Rescue Marketplace",
                                    description = "Enables inter-pharmacy stock rescue sharing and marketplace swaps.",
                                    checked = fMarketplace,
                                    onCheckedChange = { fMarketplace = it }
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
                                        "aiContentEnabled" to fAiContent,
                                        "carefluxAiEnabled" to fCarefluxAi,
                                        "clinicalEnabled" to fClinical,
                                        "messagingEnabled" to fMessaging,
                                        "triageEnabled" to fTriage,
                                        "marketplaceEnabled" to fMarketplace,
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
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.Black, strokeWidth = 2.dp)
                                } else {
                                    Text("Apply Changes", color = Color.Black, fontWeight = FontWeight.Bold)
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
                        title = { Text("Edit Branch Details", fontWeight = FontWeight.Bold) },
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
                                colors = ButtonDefaults.buttonColors(containerColor = TealPrimary, contentColor = Color.Black)
                            ) {
                                Text("Save Changes", fontWeight = FontWeight.Bold)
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
                        title = { Text("Appoint Manager", fontWeight = FontWeight.Bold) },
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
                                                            // 1. Optimistic UI updates
                                                            localBranchManagerOverrides = localBranchManagerOverrides + (bId to mapOf(
                                                                "managerId" to pUid,
                                                                "managerName" to pName,
                                                                "managerEmail" to pEmail
                                                            ))
                                                            localPharmacistRoleOverrides = localPharmacistRoleOverrides + (pUid to "Branch Manager")
                                                            localPharmacistBranchOverrides = localPharmacistBranchOverrides + (pUid to bName)
                                                            
                                                            // Demote any other managers in this same branch optimistically
                                                            pharmacistsList.forEach { p ->
                                                                val otherUid = p["id"] as? String ?: ""
                                                                if (otherUid != pUid && (p["branchId"] as? String) == bId) {
                                                                    val currentRole = localPharmacistRoleOverrides[otherUid] ?: p["role"] as? String ?: ""
                                                                    if (currentRole == "Branch Manager") {
                                                                        localPharmacistRoleOverrides = localPharmacistRoleOverrides + (otherUid to "Pharmacist")
                                                                    }
                                                                }
                                                            }

                                                            // Dismiss immediately for instantaneous UX response
                                                            showManagerDialog = false
                                                            selectedBranchForManager = null

                                                            // Trigger Firebase write in background
                                                            viewModel.appointManager(bId, bName, pUid, pName, pEmail) { success, msg ->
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
                                                            Text(pName, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                            Text("$pEmail • $pRole", fontSize = 10.sp, color = SlateTextMedium)
                                                            Text("Branch: $pBranch", fontSize = 10.sp, color = TealPrimary, fontWeight = FontWeight.SemiBold)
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
                        title = { Text("Delete Pharmacist Account", fontWeight = FontWeight.Bold) },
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
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = Color.White)
                            ) {
                                Text("Delete", fontWeight = FontWeight.Bold)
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

                    var selectedRole by remember { mutableStateOf(localPharmacistRoleOverrides[pUid] ?: currentRoleInDoc) }
                    var isApproved by remember { mutableStateOf(isApprovedInDoc) }

                    AlertDialog(
                        onDismissRequest = {
                            showEditStaffRoleDialog = false
                            selectedStaffForRoleEdit = null
                        },
                        title = { Text("Configure Pharmacist Settings", fontWeight = FontWeight.Bold) },
                        text = {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                            ) {
                                Text("Edit system role and access permission for '$pName'.", fontSize = 13.sp, color = SlateTextMedium)

                                // Role Dropdown / Selector
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Role Assignment", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TealPrimary)
                                    val roles = listOf("Pharmacist", "Branch Manager", "Admin", "Intern Pharmacist", "Technician")
                                    roles.forEach { role ->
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
                                            Text(role, fontSize = 14.sp)
                                        }
                                    }
                                }

                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))

                                // Access Permission Toggle
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Workspace Access Approved", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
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
                                    // 1. Optimistic UI update so the change reflects instantly on screen
                                    localPharmacistRoleOverrides = localPharmacistRoleOverrides + (pUid to selectedRole)
                                    
                                    // 2. Perform write to Firestore in background
                                    viewModel.updateStaffRoleOrApproval(pUid, selectedRole, isApproved, pEmail)
                                    Toast.makeText(context, "Role updated to $selectedRole successfully", Toast.LENGTH_SHORT).show()
                                    
                                    showEditStaffRoleDialog = false
                                    selectedStaffForRoleEdit = null
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = TealPrimary)
                            ) {
                                Text("Save Settings", color = Color.Black, fontWeight = FontWeight.Bold)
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
            
            var aiAdvisorReport by remember { mutableStateOf<String?>(null) }
            var isGeneratingReport by remember { mutableStateOf(false) }
            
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
                                fontWeight = FontWeight.Bold,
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
                        fontWeight = FontWeight.Bold,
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
                            fontWeight = FontWeight.SemiBold,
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
                                        fontWeight = FontWeight.Bold,
                                        color = if (active) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant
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
                                    fontWeight = FontWeight.Bold,
                                    color = if (active) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant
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
                                fontWeight = FontWeight.Black,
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
                            val ages = filteredAnalyticsCustomers.mapNotNull { it["age"] as? Int }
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
                                fontWeight = FontWeight.Bold,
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
                                density > 15 -> Triple("ELEVATED", Color(0xFFFF9800).copy(alpha = 0.15f), Color(0xFFFF9800))
                                else -> Triple("STABLE", TealPrimary.copy(alpha = 0.15f), TealPrimary)
                            }
                            Card(
                                colors = CardDefaults.cardColors(containerColor = colorBg),
                                modifier = Modifier.padding(vertical = 2.dp)
                            ) {
                                Text(
                                    text = lbl,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Black,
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
                            fontWeight = FontWeight.Bold,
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
                                "Antibiotic" -> Color(0xFF03A9F4)
                                "Antihypertensive" -> com.example.ui.theme.WarningRed
                                "Antidiabetic" -> Color(0xFFFF9800)
                                "Bronchodilator" -> Color(0xFF9C27B0)
                                else -> Color(0xFF9E9E9E)
                            }
                            
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(text = dispName, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                    Text(text = "$count cases (${(ratio * 100).toInt()}%)", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = TealPrimary)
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
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        
                        val brackets = remember(filteredAnalyticsCustomers) {
                            var ped = 0
                            var young = 0
                            var mat = 0
                            var ger = 0
                            filteredAnalyticsCustomers.forEach { c ->
                                val age = (c["age"] as? Int) ?: ((c["age"] as? Long)?.toInt() ?: 30)
                                when {
                                    age < 12 -> ped++
                                    age <= 25 -> young++
                                    age <= 55 -> mat++
                                    else -> ger++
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
                                            fontWeight = FontWeight.Bold,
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
                            fontWeight = FontWeight.Bold,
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
                            Text("Females: $females (${(femaleRatio * 100).toInt()}%)", fontSize = 11.sp, color = Color(0xFFE91E63), fontWeight = FontWeight.Bold)
                            Text("Males: $males (${((1f - femaleRatio) * 100).toInt()}%)", fontSize = 11.sp, color = Color(0xFF2196F3), fontWeight = FontWeight.Bold)
                        }
                        
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(14.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(Color(0xFF2196F3)) // blue background fills male
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(femaleRatio)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(Color(0xFFE91E63)) // pink bar fills female
                            )
                        }
                    }
                }

                // Section 3: Gemini Public Health Advisory Agent
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.25f))
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(20.dp))
                            Text(
                                text = "Careflux Public Health AI Director",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = TealPrimary
                            )
                        }
                        
                        Text(
                            text = "Leverage Google Gemini to evaluate localized disease patterns, project demand and direct immunization/sterilization campaigns back to local clinical nodes dynamically.",
                            fontSize = 11.5.sp,
                            color = SlateTextMedium,
                            lineHeight = 16.sp
                        )
                        
                        if (aiAdvisorReport != null) {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f)),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(
                                        text = "PUBLIC HEALTH INTERVENTION ADVISORY:",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = TealPrimary,
                                        letterSpacing = 0.5.sp
                                    )
                                    Text(
                                        text = aiAdvisorReport!!,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        lineHeight = 16.sp
                                    )
                                }
                            }
                        }
                        
                        Button(
                            onClick = {
                                isGeneratingReport = true
                            },
                            enabled = !isGeneratingReport,
                            colors = ButtonDefaults.buttonColors(containerColor = TealPrimary, contentColor = Color.Black),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            if (isGeneratingReport) {
                                CircularProgressIndicator(color = Color.Black, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Generate LGA Action Advisory", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                
                // Gemini Generation Async Work
                LaunchedEffect(isGeneratingReport) {
                    if (isGeneratingReport) {
                        try {
                            val apiKey = viewModel.getApiKey()
                            val prompt = """
                                You are Careflux Public Health AI Director, an expert epidemiologist and administrative health officer.
                                Analyze the following real-time geo-demographic disease distribution from our network nodes in Lagos State:
                                - Selector Focus LGA: $selectedLgaFilter
                                - Focus Disease Profile: $selectedCategoryFilter
                                - Filtered Active Caseload: ${filteredAnalyticsCustomers.size} cases
                                - Total Network Active Database Size: ${resolvedAnalyticsCustomers.size} patients
                                - Selected Cohort Demographics:
                                  * Females: ${filteredAnalyticsCustomers.count { (it["gender"] as? String)?.equals("Female", ignoreCase = true) == true }}
                                  * Males: ${filteredAnalyticsCustomers.count { (it["gender"] as? String)?.equals("Male", ignoreCase = true) == true }}
                                  * Average Age: ${if (filteredAnalyticsCustomers.isNotEmpty()) filteredAnalyticsCustomers.map { ((it["age"] as? Int) ?: 30) }.average().toInt() else "N/A"} years
                                
                                Provide a concise, professional public health advisory report formatted in beautiful, clear Markdown. Use bullet points and appropriate titles. Avoid generic filler text.
                                Your report MUST include:
                                1. **Endemic Assessment**: Evaluate the threat level (Mild, Moderate, Endemic Alarm!) for $selectedLgaFilter regarding $selectedCategoryFilter and identify are there outbreaks.
                                2. **Immediate Administrative Action Plan**: Actionable steps for clinical pharmacist nodes in $selectedLgaFilter (such as standardizing dosage guidance, initiating patient-facing counseling alerts via SMS/WhatsApp).
                                3. **Supply-Chain Optimization**: Recommendations for inventories (e.g., stockpile weeks, diagnostic kit levels).
                                4. **Public Health Campaign Strategy**: Suggested informational topics or targeted messaging for local community leaders in $selectedLgaFilter.
                            """.trimIndent()
                            
                            if (apiKey.isBlank() || apiKey == "YOUR_GEMINI_API_KEY") {
                                aiAdvisorReport = """
                                    ### Public Health Advisory: $selectedLgaFilter Focus
                                    
                                    **Offline Simulation Report** (Gemini connection is ready for secure deployment):
                                    1. **Endemic Assessment**: Elevated outbreak risks for **$selectedCategoryFilter** have been isolated in **$selectedLgaFilter**. Indicators detect localized household clusters.
                                    2. **Tactical Action Plan**: Instruct all Node pharmacies in $selectedLgaFilter to counsel cohorts on strict therapeutic adherence and verify patient consent handshake records.
                                    3. **Inventory Reallocation**: Augment current inventories of associated medication classes by **40%** to buffer against current supply-chain cycles.
                                    4. **Campaign Strategy**: Initiate educational WhatsApp bulletins regarding vectors, lifestyle modifications, and early indicator screenings.
                                """.trimIndent()
                                isGeneratingReport = false
                            } else {
                                val request = com.example.data.GenerateContentRequest(
                                    contents = listOf(com.example.data.Content(parts = listOf(com.example.data.Part(text = prompt))))
                                )
                                val rawResponse = com.example.data.RetrofitClient.service.generateContent(apiKey, request)
                                val outText = rawResponse.candidates.firstOrNull()?.content?.parts?.firstOrNull()?.text ?: "No advisory generated."
                                aiAdvisorReport = outText
                                isGeneratingReport = false
                            }
                        } catch (e: Exception) {
                            e.printStackTrace()
                            aiAdvisorReport = "Error generating public health plan: ${e.localizedMessage}"
                            isGeneratingReport = false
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
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Immutable audit log of all administrative modifications",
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
                            fontWeight = FontWeight.Bold,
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
                            label = { Text(catLabel, fontSize = 11.sp, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TealPrimary,
                                selectedLabelColor = Color.Black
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
                                                    fontWeight = FontWeight.Bold,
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
                                                fontWeight = FontWeight.Bold,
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
                                                fontWeight = FontWeight.SemiBold,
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
                                fontWeight = FontWeight.Bold,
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
                                    Text("Sign NDPA Compliance Pledge", fontWeight = FontWeight.Bold, fontSize = 11.sp)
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
                                    label = { Text("Regulatory Status: COMPLIANT", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = OKGreen) },
                                    colors = SuggestionChipDefaults.suggestionChipColors(containerColor = OKGreen.copy(alpha = 0.1f)),
                                    border = BorderStroke(0.5.dp, OKGreen.copy(alpha = 0.4f)),
                                    modifier = Modifier.height(24.dp)
                                )
                                Text(
                                    text = "Audit trail verified ✔",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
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
                    fontWeight = FontWeight.Bold,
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
                            Text("Section 26: Consent", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = TealTertiary)
                            Text("Lawful basis of processing requires clear, explicit, affirmative consent from data subjects for medical tracking.", fontSize = 9.sp, lineHeight = 12.sp, color = SlateTextMedium)
                        }
                    }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = SlateBackgroundLight),
                        border = BorderStroke(1.dp, SlateBorderLight),
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Section 34: Rights", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = TealTertiary)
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
                        Text("Section 39: Security Measures", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = TealTertiary)
                        Text("Provides strict guidelines on encryption, role-based database locking, multi-branch network access, and logs tracking of administrative changes to prevent malicious data leaks.", fontSize = 9.sp, lineHeight = 12.sp, color = SlateTextMedium)
                    }
                }

                // Official Privacy Policy Block
                Text(
                    text = "Careflux Official Patient Data Privacy Policy",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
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
                            fontWeight = FontWeight.Black,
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
                            fontWeight = FontWeight.Bold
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
                            Text("Sign & Execute DPA", color = Color.Black, fontWeight = FontWeight.Bold)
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
                    fontWeight = FontWeight.Black,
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
                        localIsSuspendedOverrides = localIsSuspendedOverrides + (nId to isSuspendVal)
                        
                        if (isSuspendVal) {
                            viewModel.updateNodeStatus(nId, "SUSPEND", suspendReason)
                        } else {
                            viewModel.updateNodeStatus(nId, "REACTIVATE", suspendReason)
                        }
                        nodeToSuspend = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (actionType == "SUSPEND") MaterialTheme.colorScheme.error else TealPrimary,
                        contentColor = if (actionType == "SUSPEND") MaterialTheme.colorScheme.onError else Color.Black
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Confirm Action", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { nodeToSuspend = null }) {
                    Text("Cancel", fontWeight = FontWeight.Bold)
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
                    fontWeight = FontWeight.Black,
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
                    Text("Delete", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showDeleteNodeDialog = false
                        nodeToDelete = null
                    }
                ) {
                    Text("Cancel", fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}
