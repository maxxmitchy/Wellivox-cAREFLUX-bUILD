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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.theme.CarefluxTheme

/**
 * Branch & Team Management:
 * Pure staff roster, terminal credentials, node profile, and role authorization.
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
    val staffLoading by viewModel.branchStaffLoading.collectAsStateWithLifecycle()
    val staffError by viewModel.branchStaffError.collectAsStateWithLifecycle()
    val isCurrentUserBranchCreator by viewModel.isCurrentUserBranchCreator.collectAsStateWithLifecycle()
    val authorizedBranches by viewModel.authorizedBranches.collectAsStateWithLifecycle()
    val marketplacePublished by viewModel.isMarketplaceEnabled.collectAsStateWithLifecycle()
    val activePharmacyId by viewModel.activeBranchPharmacyId.collectAsStateWithLifecycle()

    val canEditPharmacy = viewModel.isCurrentUserSystemAdmin() ||
        currentRole.equals("Branch Manager", ignoreCase = true) ||
        isCurrentUserBranchCreator

    var showRoleDialogForStaff by remember { mutableStateOf<Map<String, Any>?>(null) }
    var showEditProfileDialog by remember { mutableStateOf(false) }
    var showEditPharmacyDialog by remember { mutableStateOf(false) }
    var showSwitchBranchDialog by remember { mutableStateOf(false) }
    var showJoinBranchDialog by remember { mutableStateOf(false) }
    var marketplacePublicationSaving by remember { mutableStateOf(false) }
    var showLinkIdentityConfirmation by remember { mutableStateOf(false) }
    var pharmacyIdentitySaving by remember { mutableStateOf(false) }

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
                    color = CarefluxTheme.colors.primary,
                    modifier = Modifier.size(42.dp),
                    strokeWidth = 3.dp
                )
                Text(
                    text = "Verifying Terminal Node Credentials...",
                    fontWeight = FontWeight.Medium,
                    style = CarefluxTheme.typography.body,
                    color = CarefluxTheme.colors.onSurface
                )
                Text(
                    text = "Synchronizing branch profile state with Careflux network",
                    style = CarefluxTheme.typography.metadata,
                    color = CarefluxTheme.colors.onSurfaceVariant,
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
                                style = CarefluxTheme.typography.cardTitle,
                                fontWeight = FontWeight.Medium,
                                color = CarefluxTheme.colors.onSurface
                            )
                            Text(
                                text = "Initialize or enroll into an authorized Careflux terminal node",
                                style = CarefluxTheme.typography.metadata,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = CarefluxTheme.colors.surface
                    )
                )
            },
            containerColor = CarefluxTheme.colors.background
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 12.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Choice segment selector
                TabRow(
                    selectedTabIndex = enrollmentTab,
                    containerColor = CarefluxTheme.colors.surfaceVariant,
                    contentColor = CarefluxTheme.colors.primary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CarefluxTheme.shapes.card)
                        .border(1.dp, CarefluxTheme.colors.outlineVariant, CarefluxTheme.shapes.card)
                ) {
                    Tab(
                        selected = enrollmentTab == 0,
                        onClick = { enrollmentTab = 0 },
                        text = {
                            Text(
                                text = "Join Existing Branch",
                                style = CarefluxTheme.typography.metadata,
                                fontWeight = FontWeight.Medium,
                                color = if (enrollmentTab == 0) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant
                            )
                        }
                    )
                    Tab(
                        selected = enrollmentTab == 1,
                        onClick = { enrollmentTab = 1 },
                        text = {
                            Text(
                                text = "Register New Branch Node",
                                style = CarefluxTheme.typography.metadata,
                                fontWeight = FontWeight.Medium,
                                color = if (enrollmentTab == 1) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant
                            )
                        }
                    )
                }

                if (enrollmentTab == 0) {
                    // Option A: Join Existing Store
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                        shape = CarefluxTheme.shapes.card,
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text(
                                text = "Connect Terminal with Branch Code",
                                style = CarefluxTheme.typography.body,
                                fontWeight = FontWeight.Medium,
                                color = CarefluxTheme.colors.onSurface
                            )

                            var inputBranchCode by remember { mutableStateOf("") }
                            var selectedRole by remember { mutableStateOf("Pharmacist") }
                            var isJoining by remember { mutableStateOf(false) }

                            OutlinedTextField(
                                value = inputBranchCode,
                                onValueChange = { inputBranchCode = it.uppercase() },
                                label = { Text("6-Character Branch Code", style = CarefluxTheme.typography.metadata) },
                                placeholder = { Text("e.g. BR-8821") },
                                leadingIcon = { Icon(Icons.Default.Pin, contentDescription = null, tint = CarefluxTheme.colors.primary) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                shape = CarefluxTheme.shapes.inputField,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = CarefluxTheme.colors.primary,
                                    unfocusedBorderColor = CarefluxTheme.colors.outlineVariant,
                                    focusedLabelColor = CarefluxTheme.colors.primary,
                                    focusedTextColor = CarefluxTheme.colors.onSurface,
                                    unfocusedTextColor = CarefluxTheme.colors.onSurface
                                )
                            )

                            Text(
                                text = "Select Operating Role Profile",
                                style = CarefluxTheme.typography.metadata,
                                fontWeight = FontWeight.Medium,
                                color = CarefluxTheme.colors.onSurfaceVariant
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
                                            .clip(CarefluxTheme.shapes.button)
                                            .background(if (isSelected) CarefluxTheme.colors.primary.copy(alpha = 0.15f) else Color.Transparent)
                                            .border(
                                                width = 1.dp,
                                                color = if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.outlineVariant,
                                                shape = CarefluxTheme.shapes.button
                                            )
                                            .clickable { selectedRole = role }
                                            .padding(vertical = 10.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = role,
                                            style = CarefluxTheme.typography.metadata,
                                            fontWeight = FontWeight.Medium,
                                            color = if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            Button(
                                onClick = {
                                    if (inputBranchCode.trim().length < 3) {
                                        Toast.makeText(context, "Please enter a valid store code.", Toast.LENGTH_SHORT).show()
                                        return@Button
                                    }
                                    isJoining = true
                                    viewModel.joinBranch(inputBranchCode.trim(), requestedRole = selectedRole) { success: Boolean, msg: String ->
                                        isJoining = false
                                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                enabled = !isJoining,
                                shape = CarefluxTheme.shapes.button,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CarefluxTheme.colors.primary,
                                    contentColor = Color.White
                                )
                            ) {
                                if (isJoining) {
                                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(24.dp))
                                } else {
                                    Icon(Icons.Default.Link, contentDescription = null, tint = Color.White)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Pair Terminal to Node", color = Color.White, style = CarefluxTheme.typography.bodySecondary, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                } else {
                    // Option B: Register New Branch
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                        shape = CarefluxTheme.shapes.card,
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text(
                                text = "Establish New Regional Pharmacy Node",
                                style = CarefluxTheme.typography.body,
                                fontWeight = FontWeight.Medium,
                                color = CarefluxTheme.colors.onSurface
                            )

                            var storeName by remember { mutableStateOf("") }
                            var storeLga by remember { mutableStateOf("") }
                            var storeState by remember { mutableStateOf("") }
                            var isRegistering by remember { mutableStateOf(false) }

                            OutlinedTextField(
                                value = storeName,
                                onValueChange = { storeName = it },
                                label = { Text("Pharmacy / Store Name", style = CarefluxTheme.typography.metadata) },
                                leadingIcon = { Icon(Icons.Default.Storefront, contentDescription = null, tint = CarefluxTheme.colors.primary) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                shape = CarefluxTheme.shapes.inputField,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = CarefluxTheme.colors.primary,
                                    unfocusedBorderColor = CarefluxTheme.colors.outlineVariant,
                                    focusedLabelColor = CarefluxTheme.colors.primary,
                                    focusedTextColor = CarefluxTheme.colors.onSurface,
                                    unfocusedTextColor = CarefluxTheme.colors.onSurface
                                )
                            )

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = storeLga,
                                    onValueChange = { storeLga = it },
                                    label = { Text("Local Gov Area (LGA)", style = CarefluxTheme.typography.metadata) },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    shape = CarefluxTheme.shapes.inputField,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = CarefluxTheme.colors.primary,
                                        unfocusedBorderColor = CarefluxTheme.colors.outlineVariant,
                                        focusedLabelColor = CarefluxTheme.colors.primary,
                                        focusedTextColor = CarefluxTheme.colors.onSurface,
                                        unfocusedTextColor = CarefluxTheme.colors.onSurface
                                    )
                                )

                                OutlinedTextField(
                                    value = storeState,
                                    onValueChange = { storeState = it },
                                    label = { Text("State", style = CarefluxTheme.typography.metadata) },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    shape = CarefluxTheme.shapes.inputField,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = CarefluxTheme.colors.primary,
                                        unfocusedBorderColor = CarefluxTheme.colors.outlineVariant,
                                        focusedLabelColor = CarefluxTheme.colors.primary,
                                        focusedTextColor = CarefluxTheme.colors.onSurface,
                                        unfocusedTextColor = CarefluxTheme.colors.onSurface
                                    )
                                )
                            }

                            Text(
                                text = "By initializing this terminal, you'll be assigned automatically as the designated Branch Manager for this node, allowing you to configure local member accounts, security levels, and manage staff operations.",
                                style = CarefluxTheme.typography.metadata,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )

                            Button(
                                onClick = {
                                    if (storeName.trim().isBlank()) {
                                        Toast.makeText(context, "Please enter a valid branch/store name.", Toast.LENGTH_SHORT).show()
                                        return@Button
                                    }
                                    if (storeLga.trim().isBlank()) {
                                        Toast.makeText(context, "Please enter the pharmacy city / LGA.", Toast.LENGTH_SHORT).show()
                                        return@Button
                                    }
                                    if (storeState.trim().isBlank()) {
                                        Toast.makeText(context, "Please enter the pharmacy state.", Toast.LENGTH_SHORT).show()
                                        return@Button
                                    }
                                    isRegistering = true
                                    // registerBranch expects (name, state, lga); the old call
                                    // reversed these two fields and persisted location incorrectly.
                                    viewModel.registerBranch(storeName, storeState, storeLga) { success, msg ->
                                        isRegistering = false
                                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                enabled = !isRegistering,
                                shape = CarefluxTheme.shapes.button,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CarefluxTheme.colors.primary,
                                    contentColor = Color.White
                                )
                            ) {
                                if (isRegistering) {
                                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(24.dp))
                                } else {
                                    Icon(Icons.Default.AddHome, contentDescription = null, tint = Color.White)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Register & Activate Node", color = Color.White, style = CarefluxTheme.typography.bodySecondary, fontWeight = FontWeight.Medium)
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
                                style = CarefluxTheme.typography.cardTitle,
                                fontWeight = FontWeight.Medium,
                                color = CarefluxTheme.colors.onSurface
                            )
                            Text(
                                text = "Manage staff synchronization, role configurations, and terminal authorizations",
                                style = CarefluxTheme.typography.metadata,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = CarefluxTheme.colors.surface
                    )
                )
            },
            containerColor = CarefluxTheme.colors.background
        ) { innerPadding ->
            LazyColumn(
                state = listState,
                modifier = modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 12.dp)
                    .testTag("branch_team_roster_view"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item { Spacer(modifier = Modifier.height(4.dp)) }

                // --- 1. Branch Details Hero Card ---
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                        shape = CarefluxTheme.shapes.card,
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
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
                                            .background(CarefluxTheme.colors.primary.copy(alpha = 0.15f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.Storefront,
                                            contentDescription = "Branch",
                                            tint = CarefluxTheme.colors.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    Text(
                                        text = branchName ?: "Standard Pharmacy Branch",
                                        style = CarefluxTheme.typography.body,
                                        fontWeight = FontWeight.Medium,
                                        color = CarefluxTheme.colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                // Compact Tap-to-Copy Code Pill
                                Row(
                                    modifier = Modifier
                                        .clip(CarefluxTheme.shapes.chip)
                                        .background(CarefluxTheme.colors.surfaceVariant)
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
                                        style = CarefluxTheme.typography.metadata,
                                        fontWeight = FontWeight.Medium,
                                        color = CarefluxTheme.colors.onSurface
                                    )
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = "Copy code",
                                        tint = CarefluxTheme.colors.primary,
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
                                        .background(CarefluxTheme.colors.primary.copy(alpha = 0.12f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AccountCircle,
                                        contentDescription = null,
                                        tint = CarefluxTheme.colors.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Text(
                                    text = currentName ?: "Active Staff",
                                    style = CarefluxTheme.typography.bodySecondary,
                                    fontWeight = FontWeight.Medium,
                                    color = CarefluxTheme.colors.onSurface,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(CarefluxTheme.shapes.badge)
                                        .background(CarefluxTheme.colors.primary.copy(alpha = 0.15f))
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = currentRole ?: "Pharmacist",
                                        style = CarefluxTheme.typography.metadata,
                                        fontWeight = FontWeight.Medium,
                                        color = CarefluxTheme.colors.primary,
                                        maxLines = 1
                                    )
                                }
                                IconButton(
                                    onClick = { showEditProfileDialog = true },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PersonOutline,
                                        contentDescription = "Edit Profile",
                                        tint = CarefluxTheme.colors.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            // Row 3: Branch actions
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = { showSwitchBranchDialog = true },
                                    shape = CarefluxTheme.shapes.button,
                                    border = BorderStroke(1.dp, CarefluxTheme.colors.primary.copy(alpha = 0.5f)),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = CarefluxTheme.colors.primary.copy(alpha = 0.08f),
                                        contentColor = CarefluxTheme.colors.primary
                                    ),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.SwapHoriz,
                                        contentDescription = "Switch Branch",
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Switch Branch",
                                        style = CarefluxTheme.typography.metadata,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1
                                    )
                                }

                                OutlinedButton(
                                    onClick = { showEditPharmacyDialog = true },
                                    enabled = canEditPharmacy,
                                    shape = CarefluxTheme.shapes.button,
                                    border = BorderStroke(
                                        1.dp,
                                        if (canEditPharmacy) CarefluxTheme.colors.primary.copy(alpha = 0.4f)
                                        else CarefluxTheme.colors.outlineVariant
                                    ),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = if (canEditPharmacy) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant
                                    ),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = "Edit Pharmacy",
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Edit Pharmacy",
                                        style = CarefluxTheme.typography.metadata,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                // --- PHARMACY IDENTITY ---
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                        shape = CarefluxTheme.shapes.card,
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Pharmacy identity",
                                style = CarefluxTheme.typography.body,
                                fontWeight = FontWeight.Medium,
                                color = CarefluxTheme.colors.onSurface
                            )
                            Text(
                                if (!activePharmacyId.isNullOrBlank()) "Workspace linked · $activePharmacyId"
                                else "This legacy branch has no linked pharmacy workspace.",
                                style = CarefluxTheme.typography.metadata,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                            if (activePharmacyId.isNullOrBlank() && isCurrentUserBranchCreator) {
                                Button(
                                    onClick = { showLinkIdentityConfirmation = true },
                                    enabled = !pharmacyIdentitySaving,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(if (pharmacyIdentitySaving) "Linking workspace…" else "Set up pharmacy identity")
                                }
                                Text(
                                    "Only the original branch creator can perform this one-time setup.",
                                    style = CarefluxTheme.typography.metadata,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                            } else if (activePharmacyId.isNullOrBlank()) {
                                Text(
                                    "Only the original branch creator can establish this permanent link. Contact the original creator if they are unavailable.",
                                    style = CarefluxTheme.typography.metadata,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // --- CUSTOMER MARKETPLACE PUBLICATION ---
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                        shape = CarefluxTheme.shapes.card,
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "Customer marketplace",
                                        style = CarefluxTheme.typography.body,
                                        fontWeight = FontWeight.Medium,
                                        color = CarefluxTheme.colors.onSurface
                                    )
                                    Text(
                                        if (marketplacePublished) "Publication preference is ON" else "This branch is not publicly listed",
                                        style = CarefluxTheme.typography.metadata,
                                        color = CarefluxTheme.colors.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = marketplacePublished,
                                    onCheckedChange = { enabled ->
                                        if (!canEditPharmacy || marketplacePublicationSaving) return@Switch
                                        marketplacePublicationSaving = true
                                        viewModel.setActiveBranchMarketplacePublication(enabled) { success, message ->
                                            marketplacePublicationSaving = false
                                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                                        }
                                    },
                                    enabled = canEditPharmacy && !marketplacePublicationSaving
                                )
                            }
                            Text(
                                "Only the branch manager, creator, or System Administrator can change this setting. Turning it on does not expose all stock: customers see only eligible, saleable batches after marketplace verification.",
                                style = CarefluxTheme.typography.metadata,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                            if (marketplacePublicationSaving) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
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
                            text = if (staffLoading) "Synchronized Colleagues" else "Synchronized Colleagues (${staffList.size})",
                            style = CarefluxTheme.typography.body,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clip(CarefluxTheme.shapes.badge)
                                .background(CarefluxTheme.colors.primary.copy(alpha = 0.12f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(CarefluxTheme.colors.primary)
                            )
                            Text(
                                text = when {
                                    staffLoading -> "Connecting"
                                    staffError != null -> "Attention"
                                    else -> "Live"
                                },
                                style = CarefluxTheme.typography.metadata,
                                fontWeight = FontWeight.Medium,
                                color = if (staffError != null) CarefluxTheme.colors.error else CarefluxTheme.colors.primary
                            )
                        }
                    }
                }

                if (staffLoading) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.5f)),
                            shape = CarefluxTheme.shapes.card,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                CircularProgressIndicator(
                                    color = CarefluxTheme.colors.primary,
                                    modifier = Modifier.size(32.dp),
                                    strokeWidth = 2.5.dp
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    "Loading registered colleagues…",
                                    style = CarefluxTheme.typography.bodySecondary,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else if (staffError != null) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.errorContainer.copy(alpha = 0.35f)),
                            shape = CarefluxTheme.shapes.card,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            border = BorderStroke(1.dp, CarefluxTheme.colors.error.copy(alpha = 0.35f))
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    Icons.Default.CloudOff,
                                    contentDescription = null,
                                    tint = CarefluxTheme.colors.error,
                                    modifier = Modifier.size(34.dp)
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    "Couldn't load colleagues",
                                    style = CarefluxTheme.typography.bodySecondary,
                                    fontWeight = FontWeight.Medium,
                                    color = CarefluxTheme.colors.onSurface
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    staffError.orEmpty(),
                                    style = CarefluxTheme.typography.metadata,
                                    color = CarefluxTheme.colors.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                } else if (staffList.isEmpty()) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.5f)),
                            shape = CarefluxTheme.shapes.card,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    Icons.Default.PeopleOutline,
                                    contentDescription = null,
                                    tint = CarefluxTheme.colors.onSurfaceVariant,
                                    modifier = Modifier.size(40.dp)
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    "No colleagues yet",
                                    style = CarefluxTheme.typography.bodySecondary,
                                    fontWeight = FontWeight.Medium,
                                    color = CarefluxTheme.colors.onSurface
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    "Staff members who join or are approved for this branch will appear here.",
                                    style = CarefluxTheme.typography.metadata,
                                    color = CarefluxTheme.colors.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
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
                                containerColor = if (isApproved) CarefluxTheme.colors.surface else CarefluxTheme.colors.errorContainer
                            ),
                            shape = CarefluxTheme.shapes.card,
                            modifier = Modifier.fillMaxWidth(),
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (isApproved) CarefluxTheme.colors.outlineVariant else CarefluxTheme.colors.error.copy(alpha = 0.4f)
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
                                            if (isApproved) CarefluxTheme.colors.primary.copy(alpha = 0.12f)
                                            else CarefluxTheme.colors.error.copy(alpha = 0.15f)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (role == "Branch Manager") Icons.Default.Shield else Icons.Default.Person,
                                        contentDescription = null,
                                        tint = if (isApproved) CarefluxTheme.colors.primary else CarefluxTheme.colors.error,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(dispName, style = CarefluxTheme.typography.bodySecondary, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.onSurface)
                                        Box(
                                            modifier = Modifier
                                                .clip(CarefluxTheme.shapes.badge)
                                                .background(CarefluxTheme.colors.surfaceVariant)
                                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                        ) {
                                            Text(role, style = CarefluxTheme.typography.metadata, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.primary)
                                        }
                                        if (!isApproved) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(CarefluxTheme.shapes.badge)
                                                    .background(CarefluxTheme.colors.error.copy(alpha = 0.15f))
                                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                                            ) {
                                                Text(
    if (staff["requestStatus"]?.toString() == "PENDING") "PENDING APPROVAL" else "DEACTIVATED",
    style = CarefluxTheme.typography.metadata,
    fontWeight = FontWeight.Medium,
    color = if (staff["requestStatus"]?.toString() == "PENDING") CarefluxTheme.colors.primary else CarefluxTheme.colors.error
)
                                            }
                                        }
                                    }
                                    Text(email, style = CarefluxTheme.typography.metadata, color = CarefluxTheme.colors.onSurfaceVariant)
                                    Text("Terminal: $deviceModel", style = CarefluxTheme.typography.metadata, color = CarefluxTheme.colors.onSurfaceVariant.copy(alpha = 0.8f))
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
                                        Icon(Icons.Default.Settings, contentDescription = "Edit permissions", tint = CarefluxTheme.colors.primary, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                item { Spacer(modifier = Modifier.height(12.dp)) }
            }
        }
    }

    // Interactive credential assignment bottom sheet dialog
    if (showRoleDialogForStaff != null) {
        val staff = showRoleDialogForStaff!!
        val uid = staff["uid"]?.toString() ?: staff["id"]?.toString() ?: ""
        val email = staff["email"]?.toString()
        val dispName = staff["displayName"]?.toString() ?: "Staff Member"
        val isPendingJoinRequest = staff["requestStatus"]?.toString() == "PENDING"
        var selectedRoleState by remember { mutableStateOf(staff["role"]?.toString() ?: "Pharmacist") }
        var isApprovedState by remember { mutableStateOf(staff["isApproved"] as? Boolean ?: true) }
        var showConfirmDelete by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showRoleDialogForStaff = null },
            title = {
                Text(
                    text = if (isPendingJoinRequest) "Approve Join Request: $dispName" else "Configure Staff: $dispName",
                    style = CarefluxTheme.typography.cardTitle,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.onSurface
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = if (isPendingJoinRequest) "Review this branch enrollment request. Approval grants the requester authoritative access to this branch and activates the terminal for this node." else "Fine-tune local workspace authorizations and functional permissions below:",
                        style = CarefluxTheme.typography.bodySecondary,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )

                    // Role selection options
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "DESIGNATED ROLE",
                            style = CarefluxTheme.typography.metadata,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.primary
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
                                    .clip(CarefluxTheme.shapes.button)
                                    .background(
                                        if (selectedRoleState == r) CarefluxTheme.colors.primary.copy(alpha = 0.15f)
                                        else CarefluxTheme.colors.surfaceVariant
                                    )
                                    .clickable { selectedRoleState = r }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                RadioButton(
                                    selected = selectedRoleState == r,
                                    onClick = { selectedRoleState = r },
                                    colors = RadioButtonDefaults.colors(selectedColor = CarefluxTheme.colors.primary)
                                )
                                Text(
                                    text = r,
                                    style = CarefluxTheme.typography.bodySecondary,
                                    fontWeight = if (selectedRoleState == r) FontWeight.Medium else FontWeight.Normal,
                                    color = if (selectedRoleState == r) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurface
                                )
                            }
                        }
                    }

                    // Approved active state toggle
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CarefluxTheme.shapes.button)
                            .background(CarefluxTheme.colors.surfaceVariant)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Authorize Terminal Access",
                                style = CarefluxTheme.typography.bodySecondary,
                                fontWeight = FontWeight.Medium,
                                color = CarefluxTheme.colors.onSurface
                            )
                            Text(
                                text = "Allows operator to authenticate and process transactions",
                                style = CarefluxTheme.typography.metadata,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = isApprovedState,
                            onCheckedChange = { isApprovedState = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = CarefluxTheme.colors.primary
                            )
                        )
                    }

                    // Staff removal from branch
                    if (showConfirmDelete) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.errorContainer),
                            shape = CarefluxTheme.shapes.card,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Remove $dispName from branch $branchName?", style = CarefluxTheme.typography.bodySecondary, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.error)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { showConfirmDelete = false },
                                        shape = CarefluxTheme.shapes.button,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Cancel", style = CarefluxTheme.typography.metadata)
                                    }
                                    Button(
                                        onClick = {
                                            viewModel.deletePharmacist(uid, dispName, branchId, staff["role"]?.toString()) { success, msg ->
                                                if (success) {
                                                    showRoleDialogForStaff = null
                                                }
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = CarefluxTheme.colors.error),
                                        shape = CarefluxTheme.shapes.button,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Confirm Remove", style = CarefluxTheme.typography.metadata, color = Color.White)
                                    }
                                }
                            }
                        }
                    } else {
                        OutlinedButton(
                            onClick = { showConfirmDelete = true },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = CarefluxTheme.colors.error),
                            border = BorderStroke(1.dp, CarefluxTheme.colors.error.copy(alpha = 0.5f)),
                            shape = CarefluxTheme.shapes.button,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Remove From Branch", style = CarefluxTheme.typography.bodySecondary, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (isPendingJoinRequest) {
                            viewModel.approveBranchJoinRequest(
                                userUid = uid,
                                branchId = branchId,
                                userName = email,
                                requestedRole = selectedRoleState
                            ) { success, msg ->
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                if (success) showRoleDialogForStaff = null
                            }
                        } else {
                            viewModel.updateStaffRoleOrApproval(uid, selectedRoleState, isApprovedState, email)
                        }
                        showRoleDialogForStaff = null
                    },
                    shape = CarefluxTheme.shapes.button,
                    colors = ButtonDefaults.buttonColors(containerColor = CarefluxTheme.colors.primary)
                ) {
                    Text(
                        if (isPendingJoinRequest) "Approve Join Request" else "Apply Parameters",
                        color = Color.White,
                        style = CarefluxTheme.typography.bodySecondary,
                        fontWeight = FontWeight.Medium
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showRoleDialogForStaff = null },
                    shape = CarefluxTheme.shapes.button
                ) {
                    Text("Cancel", style = CarefluxTheme.typography.bodySecondary)
                }
            }
        )
    }

    if (showEditPharmacyDialog) {
        var tempPharmacyName by remember { mutableStateOf(branchName ?: "") }
        var isSaving by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { if (!isSaving) showEditPharmacyDialog = false },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Storefront,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = "Edit Pharmacy",
                        style = CarefluxTheme.typography.cardTitle,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurface
                    )
                }
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(top = 8.dp)
                ) {
                    Text(
                        text = "This changes the authoritative pharmacy name for this branch. The branch code and branch identity will remain unchanged.",
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = tempPharmacyName,
                        onValueChange = { tempPharmacyName = it },
                        label = { Text("Pharmacy Name", style = CarefluxTheme.typography.metadata) },
                        placeholder = { Text("e.g. Lola Rx") },
                        singleLine = true,
                        enabled = !isSaving,
                        shape = CarefluxTheme.shapes.inputField,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = CarefluxTheme.colors.primary,
                            focusedLabelColor = CarefluxTheme.colors.primary,
                            unfocusedBorderColor = CarefluxTheme.colors.outlineVariant,
                            focusedTextColor = CarefluxTheme.colors.onSurface,
                            unfocusedTextColor = CarefluxTheme.colors.onSurface
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleanName = tempPharmacyName.trim()
                        if (cleanName.isBlank()) {
                            Toast.makeText(context, "Pharmacy name cannot be blank.", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        isSaving = true
                        viewModel.renameActiveBranch(cleanName) { success, msg ->
                            isSaving = false
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            if (success) showEditPharmacyDialog = false
                        }
                    },
                    enabled = !isSaving && canEditPharmacy,
                    shape = CarefluxTheme.shapes.button,
                    colors = ButtonDefaults.buttonColors(containerColor = CarefluxTheme.colors.primary)
                ) {
                    if (isSaving) {
                        CircularProgressIndicator(
                            color = Color.White,
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text(
                            "Save Changes",
                            color = Color.White,
                            style = CarefluxTheme.typography.bodySecondary,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showEditPharmacyDialog = false },
                    enabled = !isSaving,
                    shape = CarefluxTheme.shapes.button
                ) {
                    Text("Cancel", style = CarefluxTheme.typography.bodySecondary)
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
                        tint = CarefluxTheme.colors.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = "Edit Pharmacist Profile",
                        style = CarefluxTheme.typography.cardTitle,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurface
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
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )

                    // Full Name Input
                    OutlinedTextField(
                        value = tempName,
                        onValueChange = { tempName = it },
                        label = { Text("Full Name", style = CarefluxTheme.typography.metadata) },
                        placeholder = { Text("e.g. John Doe") },
                        singleLine = true,
                        shape = CarefluxTheme.shapes.inputField,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = CarefluxTheme.colors.primary,
                            focusedLabelColor = CarefluxTheme.colors.primary,
                            unfocusedBorderColor = CarefluxTheme.colors.outlineVariant
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Phone Number Input
                    OutlinedTextField(
                        value = tempPhone,
                        onValueChange = { tempPhone = it },
                        label = { Text("Phone Number", style = CarefluxTheme.typography.metadata) },
                        placeholder = { Text("e.g. +2348000000000") },
                        singleLine = true,
                        shape = CarefluxTheme.shapes.inputField,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = CarefluxTheme.colors.primary,
                            focusedLabelColor = CarefluxTheme.colors.primary,
                            unfocusedBorderColor = CarefluxTheme.colors.outlineVariant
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
                    shape = CarefluxTheme.shapes.button,
                    colors = ButtonDefaults.buttonColors(containerColor = CarefluxTheme.colors.primary)
                ) {
                    Text("Save Changes", color = Color.White, style = CarefluxTheme.typography.bodySecondary, fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showEditProfileDialog = false },
                    shape = CarefluxTheme.shapes.button
                ) {
                    Text("Cancel", style = CarefluxTheme.typography.bodySecondary)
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
                        tint = CarefluxTheme.colors.primary
                    )
                    Text("Switch Pharmacy Branch Node", style = CarefluxTheme.typography.cardTitle, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.onSurface)
                }
            },
            text = {
                Column(modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                    Text(
                        text = "Select an active branch. Real-time inventory, sales, delegation task boards, and audit logs will instantly adapt to your selected store node.",
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    if (authorizedBranches.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No authorized branches found for this account.",
                                style = CarefluxTheme.typography.bodySecondary,
                                color = CarefluxTheme.colors.onSurfaceVariant,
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
                                    shape = CarefluxTheme.shapes.card,
                                    colors = CardDefaults.cardColors(
                                        containerColor = if (isCurrent) CarefluxTheme.colors.primary.copy(alpha = 0.12f) else CarefluxTheme.colors.surfaceVariant
                                    ),
                                    border = BorderStroke(1.dp, if (isCurrent) CarefluxTheme.colors.primary else CarefluxTheme.colors.outlineVariant)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(bName, style = CarefluxTheme.typography.bodySecondary, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.onSurface)
                                            if (lga.isNotBlank() || state.isNotBlank()) {
                                                Text("$lga, $state", style = CarefluxTheme.typography.metadata, color = CarefluxTheme.colors.onSurfaceVariant)
                                            }
                                            Text("Store Code: $bId", style = CarefluxTheme.typography.metadata, color = CarefluxTheme.colors.primary, fontWeight = FontWeight.Medium)
                                        }
                                        if (isCurrent) {
                                            Box(
                                                modifier = Modifier
                                                    .background(CarefluxTheme.colors.primary, CarefluxTheme.shapes.badge)
                                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                            ) {
                                                Text("Active Node", color = Color.White, style = CarefluxTheme.typography.metadata, fontWeight = FontWeight.Medium)
                                            }
                                        } else {
                                            Icon(
                                                imageVector = Icons.Default.ChevronRight,
                                                contentDescription = null,
                                                tint = CarefluxTheme.colors.onSurfaceVariant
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            showSwitchBranchDialog = false
                            showJoinBranchDialog = true
                        },
                        shape = CarefluxTheme.shapes.button
                    ) {
                        Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Join Another Branch", style = CarefluxTheme.typography.metadata, fontWeight = FontWeight.Medium)
                    }
                    TextButton(
                        onClick = { showSwitchBranchDialog = false },
                        shape = CarefluxTheme.shapes.button
                    ) {
                        Text("Close", style = CarefluxTheme.typography.bodySecondary, fontWeight = FontWeight.Medium)
                    }
                }
            }
        )
    }

    if (showJoinBranchDialog) {
        var inputBranchCode by remember { mutableStateOf("") }
        var selectedRole by remember { mutableStateOf("Pharmacist") }
        var isJoining by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { if (!isJoining) showJoinBranchDialog = false },
            title = {
                Text(
                    "Join Another Branch",
                    style = CarefluxTheme.typography.cardTitle,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.onSurface
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        "Enter the branch code. This submits an access request; it does not self-approve membership.",
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = inputBranchCode,
                        onValueChange = { inputBranchCode = it.uppercase() },
                        label = { Text("Branch Code", style = CarefluxTheme.typography.metadata) },
                        placeholder = { Text("e.g. CF-123456") },
                        singleLine = true,
                        enabled = !isJoining,
                        modifier = Modifier.fillMaxWidth(),
                        shape = CarefluxTheme.shapes.inputField
                    )
                    Text(
                        "Operating Role",
                        style = CarefluxTheme.typography.metadata,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("Pharmacist", "Technician").forEach { role ->
                            val selected = selectedRole == role
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CarefluxTheme.shapes.button)
                                    .background(
                                        if (selected) CarefluxTheme.colors.primary.copy(alpha = 0.12f)
                                        else Color.Transparent
                                    )
                                    .border(
                                        1.dp,
                                        if (selected) CarefluxTheme.colors.primary else CarefluxTheme.colors.outlineVariant,
                                        CarefluxTheme.shapes.button
                                    )
                                    .clickable(enabled = !isJoining) { selectedRole = role }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    role,
                                    style = CarefluxTheme.typography.metadata,
                                    fontWeight = FontWeight.Medium,
                                    color = if (selected) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (inputBranchCode.trim().length < 3) {
                            Toast.makeText(context, "Please enter a valid branch code.", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        isJoining = true
                        viewModel.joinBranch(inputBranchCode.trim(), selectedRole) { _, msg ->
                            isJoining = false
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            showJoinBranchDialog = false
                        }
                    },
                    enabled = !isJoining,
                    shape = CarefluxTheme.shapes.button,
                    colors = ButtonDefaults.buttonColors(containerColor = CarefluxTheme.colors.primary)
                ) {
                    if (isJoining) {
                        CircularProgressIndicator(
                            color = Color.White,
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text("Submit Request", color = Color.White, fontWeight = FontWeight.Medium)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showJoinBranchDialog = false },
                    enabled = !isJoining,
                    shape = CarefluxTheme.shapes.button
                ) {
                    Text("Cancel", style = CarefluxTheme.typography.bodySecondary)
                }
            }
        )
    }

    if (showLinkIdentityConfirmation) {
        AlertDialog(
            onDismissRequest = { if (!pharmacyIdentitySaving) showLinkIdentityConfirmation = false },
            title = { Text("Establish pharmacy identity") },
            text = {
                Text(
                    "This creates a pharmacy workspace and permanently links it to the current branch. " +
                        "It does not change staff membership, active branch selection, inventory, batches, ledger entries, or Rescue records. " +
                        "The link cannot be changed through normal branch settings."
                )
            },
            confirmButton = {
                Button(
                    enabled = !pharmacyIdentitySaving,
                    onClick = {
                        pharmacyIdentitySaving = true
                        viewModel.linkLegacyBranchIdentity { success, message ->
                            pharmacyIdentitySaving = false
                            showLinkIdentityConfirmation = false
                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                        }
                    }
                ) {
                    if (pharmacyIdentitySaving) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Text("Confirm one-time link")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !pharmacyIdentitySaving,
                    onClick = { showLinkIdentityConfirmation = false }
                ) { Text("Cancel") }
            }
        )
    }

}
