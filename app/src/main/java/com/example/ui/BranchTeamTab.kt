package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.theme.AppThemeManager
import com.example.ui.theme.TealPrimary
import com.example.ui.theme.TealSecondary
import com.example.ui.theme.TealTertiary

/**
 * Branch & Team Management:
 * Pure staff roster, terminal credentials, node profile, and role authorization.
 * (Operational task queues, cold-chain checks, and compliance audits have been
 * extracted to the dedicated first-class Operations Workspace).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BranchTeamTab(
    viewModel: com.example.ui.PharmacyViewModel,
    initialSubTab: String? = null,
    highlightTaskId: Long? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isProfileLoading by viewModel.isProfileLoading.collectAsStateWithLifecycle()
    val branchId by viewModel.currentPharmacistBranchId.collectAsStateWithLifecycle()
    val branchName by viewModel.currentPharmacistBranchName.collectAsStateWithLifecycle()
    val currentRole by viewModel.currentPharmacistRole.collectAsStateWithLifecycle()
    val currentName by viewModel.currentPharmacistName.collectAsStateWithLifecycle()
    val currentPhone by viewModel.currentPharmacistPhone.collectAsStateWithLifecycle()
    val staffList by viewModel.branchStaffList.collectAsStateWithLifecycle()
    val authorizedBranches by viewModel.authorizedBranches.collectAsStateWithLifecycle()

    var showRoleDialogForStaff by remember { mutableStateOf<Map<String, Any>?>(null) }
    var showEditProfileDialog by remember { mutableStateOf(false) }
    var showSwitchBranchDialog by remember { mutableStateOf(false) }

    val clipboardManager = remember {
        context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    }

    val listState = androidx.compose.foundation.lazy.rememberLazyListState()

    // Smooth loading state to avoid flickering before profile/branch sync completes
    if (isProfileLoading) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                CircularProgressIndicator(
                    color = TealPrimary,
                    modifier = Modifier.size(42.dp),
                    strokeWidth = 3.dp
                )
                Text(
                    text = "Verifying Terminal Node Credentials...",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Synchronizing branch profile state with Careflux network",
                    fontSize = 11.sp,
                    color = AppThemeManager.slateTextMedium,
                    textAlign = TextAlign.Center
                )
            }
        }
    } else if (branchId.isNullOrBlank()) {
        // --- Branch Enrollment & INITIALIZATION Wizard ---
        var enrollmentTab by remember { mutableStateOf(0) } // 0 = Join Exist, 1 = Register New

        Scaffold(
            contentWindowInsets = WindowInsets(0.dp),
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "Branch Enrollment Protocol",
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Initialize or enroll into an authorized Careflux terminal node",
                                fontSize = 11.sp,
                                color = AppThemeManager.slateTextMedium
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = AppThemeManager.slateBackgroundLight
                    )
                )
            },
            containerColor = AppThemeManager.background
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(top = 16.dp, bottom = 16.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Modern Choice segment selector
                TabRow(
                    selectedTabIndex = enrollmentTab,
                    containerColor = AppThemeManager.secondary,
                    contentColor = TealPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, AppThemeManager.slateBorderLight, RoundedCornerShape(12.dp))
                ) {
                    Tab(
                        selected = enrollmentTab == 0,
                        onClick = { enrollmentTab = 0 },
                        text = {
                            Text(
                                text = "Join Existing Branch",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (enrollmentTab == 0) TealPrimary else AppThemeManager.slateTextMedium
                            )
                        }
                    )
                    Tab(
                        selected = enrollmentTab == 1,
                        onClick = { enrollmentTab = 1 },
                        text = {
                            Text(
                                text = "Register New Branch Node",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (enrollmentTab == 1) TealPrimary else AppThemeManager.slateTextMedium
                            )
                        }
                    )
                }

                if (enrollmentTab == 0) {
                    // Option A: Join Existing Store
                    Card(
                        colors = CardDefaults.cardColors(containerColor = AppThemeManager.surface),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, AppThemeManager.slateBorderLight)
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text(
                                text = "Connect Terminal with Branch Code",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )

                            var inputBranchCode by remember { mutableStateOf("") }
                            var selectedRole by remember { mutableStateOf("Pharmacist") }
                            var isJoining by remember { mutableStateOf(false) }

                            OutlinedTextField(
                                value = inputBranchCode,
                                onValueChange = { inputBranchCode = it.uppercase() },
                                label = { Text("6-Character Branch Code") },
                                placeholder = { Text("e.g. BR-8821") },
                                leadingIcon = { Icon(Icons.Default.Pin, contentDescription = null, tint = TealPrimary) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = TealPrimary,
                                    unfocusedBorderColor = AppThemeManager.unfocusedTextFieldBorder,
                                    focusedLabelColor = TealPrimary,
                                    focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                                )
                            )

                            Text(
                                text = "Select Operating Role Profile",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppThemeManager.slateTextMedium
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf("Pharmacist", "Technician").forEach { role ->
                                    val isSelected = selectedRole == role
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (isSelected) TealPrimary.copy(alpha = 0.15f) else Color.Transparent)
                                            .border(
                                                width = 1.dp,
                                                color = if (isSelected) TealPrimary else AppThemeManager.unfocusedTextFieldBorder.copy(alpha = 0.4f),
                                                shape = RoundedCornerShape(8.dp)
                                            )
                                            .clickable { selectedRole = role }
                                            .padding(vertical = 10.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = role,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) TealPrimary else AppThemeManager.slateTextMedium
                                        )
                                    }
                                }
                            }

                            val btnTextColor = if (AppThemeManager.isDark) Color(0xFF0B0F19) else Color.White
                            Button(
                                onClick = {
                                    if (inputBranchCode.trim().length < 3) {
                                        Toast.makeText(context, "Please enter a valid store code.", Toast.LENGTH_SHORT).show()
                                        return@Button
                                    }
                                    isJoining = true
                                    viewModel.joinBranch(inputBranchCode.trim(), selectedRole) { success: Boolean, msg: String ->
                                        isJoining = false
                                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                enabled = !isJoining,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = TealPrimary,
                                    contentColor = btnTextColor
                                )
                            ) {
                                if (isJoining) {
                                    CircularProgressIndicator(color = btnTextColor, modifier = Modifier.size(24.dp))
                                } else {
                                    Icon(Icons.Default.Link, contentDescription = null, tint = btnTextColor)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Pair Terminal to Node", color = btnTextColor, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                } else {
                    // Option B: Register New Branch
                    Card(
                        colors = CardDefaults.cardColors(containerColor = AppThemeManager.surface),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, AppThemeManager.slateBorderLight)
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text(
                                text = "Establish New Regional Pharmacy Node",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )

                            var storeName by remember { mutableStateOf("") }
                            var storeLga by remember { mutableStateOf("") }
                            var storeState by remember { mutableStateOf("") }
                            var isRegistering by remember { mutableStateOf(false) }

                            OutlinedTextField(
                                value = storeName,
                                onValueChange = { storeName = it },
                                label = { Text("Pharmacy / Store Name") },
                                leadingIcon = { Icon(Icons.Default.Storefront, contentDescription = null, tint = TealPrimary) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = TealPrimary,
                                    unfocusedBorderColor = AppThemeManager.unfocusedTextFieldBorder,
                                    focusedLabelColor = TealPrimary,
                                    focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                                )
                            )

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = storeLga,
                                    onValueChange = { storeLga = it },
                                    label = { Text("Local Gov Area (LGA)") },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = TealPrimary,
                                        unfocusedBorderColor = AppThemeManager.unfocusedTextFieldBorder,
                                        focusedLabelColor = TealPrimary,
                                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                                    )
                                )

                                OutlinedTextField(
                                    value = storeState,
                                    onValueChange = { storeState = it },
                                    label = { Text("State") },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = TealPrimary,
                                        unfocusedBorderColor = AppThemeManager.unfocusedTextFieldBorder,
                                        focusedLabelColor = TealPrimary,
                                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                                    )
                                )
                            }

                            Text(
                                text = "By initializing this terminal, you'll be assigned automatically as the designated Branch Manager for this node, allowing you to configure local member accounts, security levels, and manage staff operations.",
                                fontSize = 10.sp,
                                color = AppThemeManager.slateTextMedium
                            )

                            val btnTextColor = if (AppThemeManager.isDark) Color(0xFF0B0F19) else Color.White
                            Button(
                                onClick = {
                                    if (storeName.trim().isBlank()) {
                                        Toast.makeText(context, "Please enter a valid branch/store name.", Toast.LENGTH_SHORT).show()
                                        return@Button
                                    }
                                    isRegistering = true
                                    viewModel.registerBranch(storeName, storeLga, storeState) { success, msg ->
                                        isRegistering = false
                                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                enabled = !isRegistering,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = TealPrimary,
                                    contentColor = btnTextColor
                                )
                            ) {
                                if (isRegistering) {
                                    CircularProgressIndicator(color = btnTextColor, modifier = Modifier.size(24.dp))
                                } else {
                                    Icon(Icons.Default.AddHome, contentDescription = null, tint = btnTextColor)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Register & Activate Node", color = btnTextColor, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    } else {
        // --- LOGGED IN USER ALREADY BELONGS TO ACTIVE BRANCH ---
        Scaffold(
            contentWindowInsets = WindowInsets(0.dp),
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "Branch Control Deck",
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Manage staff synchronization, role configurations, and terminal authorizations",
                                fontSize = 10.sp,
                                color = AppThemeManager.slateTextMedium
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = AppThemeManager.slateBackgroundLight
                    )
                )
            },
            containerColor = AppThemeManager.background
        ) { innerPadding ->
            LazyColumn(
                state = listState,
                modifier = modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .testTag("branch_team_roster_view"),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Space for Top Bar offset
                item { Spacer(modifier = Modifier.height(4.dp)) }

                // --- 1. Branch Details Hero Card ---
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = AppThemeManager.surface),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, AppThemeManager.slateBorderLight)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // Row 1: Branch details + Authorization Code Pill
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(TealPrimary.copy(alpha = 0.15f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.Storefront,
                                            contentDescription = "Branch",
                                            tint = TealPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    Text(
                                        text = branchName ?: "Standard Pharmacy Branch",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                // Compact Tap-to-Copy Code Pill
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(AppThemeManager.secondary)
                                        .clickable {
                                            branchId?.let { code ->
                                                clipboardManager.setPrimaryClip(
                                                    ClipData.newPlainText("Branch Code", code)
                                                )
                                                Toast.makeText(context, "Branch Code ($code) Copied!", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = branchId ?: "N/A",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        letterSpacing = 0.5.sp
                                    )
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = "Copy code",
                                        tint = TealPrimary,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }

                            // Row 2: Logged-in Operator Info
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(TealPrimary.copy(alpha = 0.12f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AccountCircle,
                                        contentDescription = null,
                                        tint = TealPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Text(
                                    text = currentName ?: "Active Staff",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f, fill = false),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(TealPrimary.copy(alpha = 0.15f))
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = currentRole ?: "Pharmacist",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = TealPrimary,
                                        maxLines = 1
                                    )
                                }
                            }

                            // Row 3: Action Buttons (Switch Branch & Edit Profile)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = { showSwitchBranchDialog = true },
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.5f)),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = TealPrimary.copy(alpha = 0.08f),
                                        contentColor = TealPrimary
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.weight(1f).height(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.SwapHoriz,
                                        contentDescription = "Switch Branch",
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Switch Branch",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }

                                OutlinedButton(
                                    onClick = { showEditProfileDialog = true },
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.4f)),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = TealPrimary
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.weight(1f).height(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = "Edit Profile",
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Edit Profile",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                // --- 2. STAFF ROSTER & MANAGEMENT SECTION ---
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Synchronized Colleagues (${staffList.size})",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(TealPrimary.copy(alpha = 0.12f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(TealPrimary)
                            )
                            Text(
                                text = "Live",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = TealPrimary
                            )
                        }
                    }
                }

                if (staffList.isEmpty()) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = AppThemeManager.secondary.copy(alpha = 0.3f)),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(Icons.Default.PeopleOutline, contentDescription = null, tint = AppThemeManager.slateTextMedium, modifier = Modifier.size(40.dp))
                                Spacer(modifier = Modifier.height(12.dp))
                                Text("Polling registered colleagues...", fontSize = 12.sp, color = AppThemeManager.slateTextMedium)
                            }
                        }
                    }
                } else {
                    items(staffList) { staff ->
                        val uid = staff["uid"]?.toString() ?: ""
                        val dispName = staff["displayName"]?.toString() ?: "Operational Pharmacist"
                        val email = staff["email"]?.toString() ?: "staff@careflux.org"
                        val role = staff["role"]?.toString() ?: "Pharmacist"
                        val isApproved = staff["isApproved"] as? Boolean ?: true
                        val deviceModel = staff["deviceModel"]?.toString() ?: "Workspace Node"

                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (isApproved) AppThemeManager.surface else AppThemeManager.warningRedContainerSoft
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (isApproved) AppThemeManager.slateBorderLight else AppThemeManager.warningRed.copy(alpha = 0.4f)
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isApproved) MaterialTheme.colorScheme.primaryContainer
                                            else AppThemeManager.warningRedContainer
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (role == "Branch Manager") Icons.Default.Shield else Icons.Default.Person,
                                        contentDescription = null,
                                        tint = if (isApproved) MaterialTheme.colorScheme.onPrimaryContainer else AppThemeManager.warningRed,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(dispName, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(TealSecondary)
                                                .padding(horizontal = 4.dp, vertical = 1.dp)
                                        ) {
                                            Text(role, fontSize = 8.sp, fontWeight = FontWeight.Bold, color = TealTertiary)
                                        }
                                        if (!isApproved) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(AppThemeManager.warningRedContainer)
                                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                                            ) {
                                                Text("DEACTIVATED", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = AppThemeManager.warningRed)
                                            }
                                        }
                                    }
                                    Text(email, fontSize = 11.sp, color = AppThemeManager.slateTextMedium)
                                    Text("Terminal: $deviceModel", fontSize = 9.sp, color = AppThemeManager.slateTextMedium.copy(alpha = 0.8f))
                                }

                                // Manager / Admin exclusive configuration
                                val currentAuthUser = viewModel.authRepository.getCurrentUser()
                                val isOperatorAdmin = viewModel.isCurrentUserSystemAdmin()
                                val isOperatorBranchManager = currentRole == "Branch Manager"
                                val isSelf = (currentAuthUser?.uid == uid) ||
                                    (!currentAuthUser?.email.isNullOrBlank() && currentAuthUser?.email.equals(email, ignoreCase = true))
                                val canEdit = isOperatorAdmin || (isOperatorBranchManager && role != "Branch Manager" && !isSelf)

                                if (canEdit) {
                                    IconButton(
                                        onClick = { showRoleDialogForStaff = staff },
                                        modifier = Modifier.testTag("edit_staff_button_$uid")
                                    ) {
                                        Icon(Icons.Default.Settings, contentDescription = "Edit permissions", tint = TealPrimary, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                // Spacing at end
                item { Spacer(modifier = Modifier.height(24.dp)) }
            }
        }
    }

    // Interactive credential assignment bottom sheet dialog
    if (showRoleDialogForStaff != null) {
        val staff = showRoleDialogForStaff!!
        val uid = staff["uid"]?.toString() ?: staff["id"]?.toString() ?: ""
        val email = staff["email"]?.toString()
        val dispName = staff["displayName"]?.toString() ?: "Staff Member"
        var selectedRoleState by remember { mutableStateOf(staff["role"]?.toString() ?: "Pharmacist") }
        var isApprovedState by remember { mutableStateOf(staff["isApproved"] as? Boolean ?: true) }
        var showConfirmDelete by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showRoleDialogForStaff = null },
            title = {
                Text(
                    text = "Configure Staff: $dispName",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = "Fine-tune local workspace authorizations and functional permissions below:",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // Role selection options
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "DESIGNATED ROLE",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = TealPrimary
                        )
                        val roles = if (viewModel.isCurrentUserSystemAdmin()) {
                            listOf("Branch Manager", "Pharmacist", "Intern Pharmacist", "Technician", "Cashier")
                        } else {
                            listOf("Pharmacist", "Intern Pharmacist", "Technician", "Cashier")
                        }
                        roles.forEach { r ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (selectedRoleState == r) TealPrimary.copy(alpha = 0.15f)
                                        else MaterialTheme.colorScheme.surfaceVariant
                                    )
                                    .clickable { selectedRoleState = r }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                RadioButton(
                                    selected = selectedRoleState == r,
                                    onClick = { selectedRoleState = r },
                                    colors = RadioButtonDefaults.colors(selectedColor = TealPrimary)
                                )
                                Text(
                                    text = r,
                                    fontSize = 13.sp,
                                    fontWeight = if (selectedRoleState == r) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selectedRoleState == r) TealPrimary else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    // Approved active state toggle
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Authorize Terminal Access",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Allows operator to authenticate and process transactions",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = isApprovedState,
                            onCheckedChange = { isApprovedState = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = TealPrimary
                            )
                        )
                    }

                    // Staff removal from branch
                    if (showConfirmDelete) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = AppThemeManager.warningRedContainerSoft),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Remove $dispName from branch $branchName?", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppThemeManager.warningRed)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { showConfirmDelete = false },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Cancel", fontSize = 11.sp)
                                    }
                                    Button(
                                        onClick = {
                                            viewModel.deletePharmacist(uid, dispName, branchId, staff["role"]?.toString()) { success, msg ->
                                                if (success) {
                                                    showRoleDialogForStaff = null
                                                }
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = AppThemeManager.warningRed),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Confirm Remove", fontSize = 11.sp, color = Color.White)
                                    }
                                }
                            }
                        }
                    } else {
                        OutlinedButton(
                            onClick = { showConfirmDelete = true },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = AppThemeManager.warningRed),
                            border = BorderStroke(1.dp, AppThemeManager.warningRed.copy(alpha = 0.5f)),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Remove From Branch", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.updateStaffRoleOrApproval(uid, selectedRoleState, isApprovedState, email)
                        showRoleDialogForStaff = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = TealPrimary)
                ) {
                    Text("Apply Parameters", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRoleDialogForStaff = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showEditProfileDialog) {
        var tempName by remember { mutableStateOf(currentName ?: "") }
        var tempPhone by remember { mutableStateOf(currentPhone ?: "") }
        var isSaving by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { if (!isSaving) showEditProfileDialog = false },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = null,
                        tint = TealPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = "Edit Pharmacist Profile",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.padding(top = 8.dp)
                ) {
                    Text(
                        text = "Modify your system registration details. Changes will synchronize in real-time across high-security nodes and audit trails.",
                        fontSize = 11.sp,
                        color = AppThemeManager.slateTextMedium
                    )

                    // Full Name Input
                    OutlinedTextField(
                        value = tempName,
                        onValueChange = { tempName = it },
                        label = { Text("Full Name", fontSize = 12.sp) },
                        placeholder = { Text("e.g. John Doe") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = TealPrimary,
                            focusedLabelColor = TealPrimary,
                            unfocusedBorderColor = AppThemeManager.unfocusedTextFieldBorder
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Phone Number Input
                    OutlinedTextField(
                        value = tempPhone,
                        onValueChange = { tempPhone = it },
                        label = { Text("Phone Number", fontSize = 12.sp) },
                        placeholder = { Text("e.g. +2348000000000") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = TealPrimary,
                            focusedLabelColor = TealPrimary,
                            unfocusedBorderColor = AppThemeManager.unfocusedTextFieldBorder
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        isSaving = true
                        viewModel.updatePharmacistProfile(tempName, tempPhone) { success, msg ->
                            isSaving = false
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            if (success) {
                                showEditProfileDialog = false
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = TealPrimary)
                ) {
                    Text("Save Changes", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditProfileDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showSwitchBranchDialog) {
        AlertDialog(
            onDismissRequest = { showSwitchBranchDialog = false },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Storefront,
                        contentDescription = null,
                        tint = TealPrimary
                    )
                    Text("Switch Pharmacy Branch Node", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            },
            text = {
                Column(modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                    Text(
                        text = "Select an active branch. Real-time inventory, sales, delegation task boards, and audit logs will instantly adapt to your selected store node.",
                        fontSize = 12.sp,
                        color = AppThemeManager.slateTextMedium
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    if (authorizedBranches.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No authorized branches found for this account.",
                                fontSize = 12.sp,
                                color = AppThemeManager.slateTextMedium,
                                textAlign = TextAlign.Center
                            )
                        }
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(authorizedBranches) { branchMap ->
                                val bId = branchMap["id"] as? String ?: branchMap["code"] as? String ?: ""
                                val bName = branchMap["name"] as? String ?: "Pharmacy Branch"
                                val lga = branchMap["lga"] as? String ?: ""
                                val state = branchMap["state"] as? String ?: ""
                                val isCurrent = bId == branchId

                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            viewModel.switchActiveBranch(bId, bName) { _, msg ->
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            }
                                            showSwitchBranchDialog = false
                                        },
                                    shape = RoundedCornerShape(10.dp),
                                    colors = CardDefaults.cardColors(
                                        containerColor = if (isCurrent) TealPrimary.copy(alpha = 0.12f) else AppThemeManager.secondary
                                    ),
                                    border = BorderStroke(1.dp, if (isCurrent) TealPrimary else AppThemeManager.slateBorderLight)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(bName, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                            if (lga.isNotBlank() || state.isNotBlank()) {
                                                Text("$lga, $state", fontSize = 10.sp, color = AppThemeManager.slateTextMedium)
                                            }
                                            Text("Store Code: $bId", fontSize = 10.sp, color = TealPrimary, fontWeight = FontWeight.SemiBold)
                                        }
                                        if (isCurrent) {
                                            Box(
                                                modifier = Modifier
                                                    .background(TealPrimary, RoundedCornerShape(6.dp))
                                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                            ) {
                                                Text("Active Node", color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            }
                                        } else {
                                            Icon(
                                                imageVector = Icons.Default.ChevronRight,
                                                contentDescription = null,
                                                tint = AppThemeManager.slateTextMedium
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSwitchBranchDialog = false }) {
                    Text("Close", fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}
