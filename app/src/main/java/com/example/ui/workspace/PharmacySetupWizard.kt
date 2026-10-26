package com.example.ui.workspace

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AddBusiness
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.auth.AuthUser
import com.example.ui.PharmacyViewModel
import com.example.ui.components.controls.CarefluxButton
import com.example.ui.components.controls.CarefluxSecondaryButton
import com.example.ui.components.operations.BannerType
import com.example.ui.components.operations.CarefluxBanner
import com.example.ui.theme.CarefluxTheme

enum class WizardStage {
    CHOOSE_PATH,
    JOIN_BRANCH,
    REGISTER_BRANCH,
    READY_CONFIRMATION
}

/**
 * Pharmacy Setup Wizard.
 * Intercepts any authenticated user who has no active branch/workspace association.
 * Guides them through:
 * 1. Choice: Join existing pharmacy via Code OR Register a new pharmacy
 * 2. Role selection and location details (Nigerian LGA and State defaults)
 * 3. Activation confirmation ("Workspace Ready") displaying generated or joined branch code
 * 4. Transition into Careflux Operations.
 */
@Composable
fun PharmacySetupWizard(
    currentUser: AuthUser,
    viewModel: PharmacyViewModel,
    onWorkspaceReady: (branchId: String, branchName: String) -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    var stage by remember { mutableStateOf(WizardStage.CHOOSE_PATH) }
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Join, 1 = Register

    // Join Branch State
    var branchCodeInput by remember { mutableStateOf("") }
    var selectedRole by remember { mutableStateOf("Pharmacist") } // "Pharmacist", "Intern Pharmacist", "Pharmacy Technician"

    // Register Branch State
    var branchNameInput by remember { mutableStateOf("") }
    // Do not pre-populate a location with a real LGA. A false default can become
    // persisted branch metadata and later appear as the branch's actual location.
    var lgaInput by remember { mutableStateOf("") }
    var stateInput by remember { mutableStateOf("Lagos") }

    // Completed info for confirmation screen
    var confirmedBranchId by remember { mutableStateOf("") }
    var confirmedBranchName by remember { mutableStateOf("") }
    var confirmedRole by remember { mutableStateOf("") }

    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var codeCopied by remember { mutableStateOf(false) }
    val authDiagnostic by viewModel.lastAuthDiagnostic.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(CarefluxTheme.colors.background)
            .padding(horizontal = CarefluxTheme.spacing.md)
            .verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = CarefluxTheme.spacing.sm, bottom = CarefluxTheme.spacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            // Quiet brand header: keep identity and account exit separate from the task.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = CarefluxTheme.spacing.xl),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(CarefluxTheme.colors.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Storefront,
                            contentDescription = null,
                            tint = CarefluxTheme.colors.primary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "CARE",
                        style = CarefluxTheme.typography.sectionTitle,
                        fontWeight = FontWeight.Bold,
                        color = CarefluxTheme.colors.onBackground
                    )
                    Text(
                        text = "FLUX",
                        style = CarefluxTheme.typography.sectionTitle,
                        fontWeight = FontWeight.Bold,
                        color = CarefluxTheme.colors.primary
                    )
                }

                TextButton(
                    onClick = onSignOut,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("wizard_sign_out_button")
                ) {
                    Text(
                        text = "Sign out",
                        style = CarefluxTheme.typography.buttonLabel,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = CarefluxTheme.spacing.lg),
                verticalArrangement = Arrangement.spacedBy(CarefluxTheme.spacing.xs)
            ) {
                Text(
                    text = "WORKSPACE SETUP",
                    style = CarefluxTheme.typography.metadata,
                    fontWeight = FontWeight.SemiBold,
                    color = CarefluxTheme.colors.primary,
                    letterSpacing = 1.4.sp
                )
                Text(
                    text = "Connect your pharmacy",
                    style = CarefluxTheme.typography.screenTitle,
                    color = CarefluxTheme.colors.onBackground
                )
                val pharmacistDisplayName = currentUser.displayName?.takeIf { it.isNotBlank() }
                    ?: currentUser.email?.substringBefore("@")
                    ?: "Practitioner"
                Text(
                    text = "Welcome, $pharmacistDisplayName. Join your team’s branch or set up a new pharmacy workspace.",
                    style = CarefluxTheme.typography.bodySecondary,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }

            if (!errorMessage.isNullOrBlank()) {
                CarefluxBanner(
                    message = errorMessage!!,
                    type = BannerType.ERROR,
                    onDismiss = {
                        errorMessage = null
                        viewModel.clearAuthDiagnostic()
                    },
                    modifier = Modifier.padding(bottom = CarefluxTheme.spacing.md),
                    testTag = "wizard_error_banner"
                )

                if (authDiagnostic != null) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = CarefluxTheme.spacing.md)
                            .testTag("wizard_auth_diagnostic_card"),
                        shape = CarefluxTheme.shapes.sm,
                        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surfaceVariant),
                        border = BorderStroke(1.dp, CarefluxTheme.colors.outline)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(CarefluxTheme.spacing.md)
                        ) {
                            Text(
                                text = "AUTHORIZATION DIAGNOSTIC",
                                style = CarefluxTheme.typography.metadata,
                                fontWeight = FontWeight.Bold,
                                color = CarefluxTheme.colors.primary,
                                modifier = Modifier.testTag("diagnostic_title")
                            )
                            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xs))
                            Text(
                                text = "Operation: " + authDiagnostic!!.operation,
                                style = CarefluxTheme.typography.metadata,
                                color = CarefluxTheme.colors.onSurfaceVariant,
                                modifier = Modifier.testTag("diagnostic_failed_operation")
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Profile: read=" + authDiagnostic!!.profileReadStatus +
                                    ", isApproved=" + (authDiagnostic!!.profileApproved ?: "unknown/missing field") +
                                    ", isSuspended=" + (authDiagnostic!!.profileSuspended ?: "unknown/missing field"),
                                style = CarefluxTheme.typography.metadata,
                                color = CarefluxTheme.colors.onSurfaceVariant,
                                modifier = Modifier.testTag("diagnostic_profile_status")
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Root Branch Match: " +
                                    (if (authDiagnostic!!.profileReadStatus == "success") authDiagnostic!!.rootBranchMatch else "unknown"),
                                style = CarefluxTheme.typography.metadata,
                                color = CarefluxTheme.colors.onSurfaceVariant,
                                modifier = Modifier.testTag("diagnostic_root_branch_match")
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Membership: read=" + authDiagnostic!!.membershipReadStatus +
                                    ", exists=" + (if (authDiagnostic!!.membershipReadStatus == "success") authDiagnostic!!.membershipExists else "unknown") +
                                    ", isApproved=" + (authDiagnostic!!.membershipApproved ?: "unknown/missing field"),
                                style = CarefluxTheme.typography.metadata,
                                color = CarefluxTheme.colors.onSurfaceVariant,
                                modifier = Modifier.testTag("diagnostic_membership_status")
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Membership Branch Match: " +
                                    (if (authDiagnostic!!.membershipReadStatus == "success") authDiagnostic!!.membershipBranchMatch else "unknown"),
                                style = CarefluxTheme.typography.metadata,
                                color = CarefluxTheme.colors.onSurfaceVariant,
                                modifier = Modifier.testTag("diagnostic_membership_branch_match")
                            )
                        }
                    }
                }
            }

            AnimatedContent(
                targetState = stage,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "wizard_stage_transition"
            ) { currentStage ->
                when (currentStage) {
                    WizardStage.CHOOSE_PATH, WizardStage.JOIN_BRANCH, WizardStage.REGISTER_BRANCH -> {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("wizard_card"),
                            shape = CarefluxTheme.shapes.lg,
                            colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                            border = BorderStroke(1.dp, CarefluxTheme.colors.outline)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(CarefluxTheme.spacing.md)
                            ) {
                                // Mode Selector Tabs
                                TabRow(
                                    selectedTabIndex = selectedTab,
                                    containerColor = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.72f),
                                    contentColor = CarefluxTheme.colors.primary,
                                    divider = {},
                                    indicator = {},
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                ) {
                                    Tab(
                                        selected = selectedTab == 0,
                                        onClick = {
                                            selectedTab = 0
                                            errorMessage = null
                                            stage = WizardStage.JOIN_BRANCH
                                        },
                                        text = {
                                            Text(
                                                text = "Join Existing Branch",
                                                style = CarefluxTheme.typography.buttonLabel,
                                                fontWeight = if (selectedTab == 0) FontWeight.Medium else FontWeight.Normal,
                                                color = if (selectedTab == 0) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant
                                            )
                                        },
                                        modifier = Modifier.testTag("tab_join_branch")
                                    )
                                    Tab(
                                        selected = selectedTab == 1,
                                        onClick = {
                                            selectedTab = 1
                                            errorMessage = null
                                            stage = WizardStage.REGISTER_BRANCH
                                        },
                                        text = {
                                            Text(
                                                text = "Register New Branch",
                                                style = CarefluxTheme.typography.buttonLabel,
                                                fontWeight = if (selectedTab == 1) FontWeight.Medium else FontWeight.Normal,
                                                color = if (selectedTab == 1) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant
                                            )
                                        },
                                        modifier = Modifier.testTag("tab_register_branch")
                                    )
                                }

                                Spacer(modifier = Modifier.height(CarefluxTheme.spacing.lg))

                                if (selectedTab == 0) {
                                    // JOIN BRANCH VIA CODE
                                    Text(
                                        text = "ENTER AUTHORIZED BRANCH CODE",
                                        style = CarefluxTheme.typography.metadata,
                                        fontWeight = FontWeight.Medium,
                                        color = CarefluxTheme.colors.primary
                                    )
                                    Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xs))
                                    Text(
                                        text = "Ask your pharmacy manager for your store's code (e.g., CF-123456).",
                                        style = CarefluxTheme.typography.bodySecondary,
                                        color = CarefluxTheme.colors.onSurfaceVariant
                                    )

                                    Spacer(modifier = Modifier.height(CarefluxTheme.spacing.md))

                                    OutlinedTextField(
                                        value = branchCodeInput,
                                        onValueChange = {
                                            branchCodeInput = it.trim().uppercase()
                                            errorMessage = null
                                        },
                                        label = { Text("Branch Code") },
                                        placeholder = { Text("CF-XXXXXX") },
                                        leadingIcon = {
                                            Icon(Icons.Default.QrCode, contentDescription = "Branch Code", tint = CarefluxTheme.colors.primary)
                                        },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                                        shape = CarefluxTheme.shapes.sm,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("wizard_branch_code_field"),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = CarefluxTheme.colors.primary,
                                            unfocusedBorderColor = CarefluxTheme.colors.outline
                                        )
                                    )

                                    Spacer(modifier = Modifier.height(CarefluxTheme.spacing.md))

                                    Text(
                                        text = "Select Your Role:",
                                        style = CarefluxTheme.typography.cardTitle,
                                        color = CarefluxTheme.colors.onSurface
                                    )
                                    Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xs))

                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .selectableGroup(),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        val roles = listOf(
                                            "Pharmacist" to "Licensed pharmacy professional",
                                            "Intern Pharmacist" to "Pharmacy intern",
                                            "Technician" to "Pharmacy support staff"
                                        )
                                        roles.forEach { (role, description) ->
                                            val isSelected = selectedRole == role
                                            val roleTag = "role_selector_${role.replace(" ", "_").lowercase()}"
                                            Surface(
                                                selected = isSelected,
                                                onClick = { selectedRole = role },
                                                shape = RoundedCornerShape(12.dp),
                                                color = if (isSelected) CarefluxTheme.colors.primaryContainer.copy(alpha = 0.82f) else CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.55f),
                                                border = BorderStroke(
                                                    width = 1.dp,
                                                    color = if (isSelected) CarefluxTheme.colors.primary.copy(alpha = 0.8f) else CarefluxTheme.colors.outline.copy(alpha = 0.45f)
                                                ),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .defaultMinSize(minHeight = 60.dp)
                                                    .testTag(roleTag)
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        imageVector = when (role) {
                                                            "Pharmacist" -> Icons.Default.VerifiedUser
                                                            "Intern Pharmacist" -> Icons.Default.GroupAdd
                                                            else -> Icons.Default.Storefront
                                                        },
                                                        contentDescription = null,
                                                        tint = if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant,
                                                        modifier = Modifier.size(22.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(12.dp))
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = role,
                                                            style = CarefluxTheme.typography.cardTitle,
                                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                                            color = CarefluxTheme.colors.onSurface
                                                        )
                                                        Text(
                                                            text = description,
                                                            style = CarefluxTheme.typography.metadata,
                                                            color = CarefluxTheme.colors.onSurfaceVariant
                                                        )
                                                    }
                                                    if (isSelected) {
                                                        Icon(
                                                            imageVector = Icons.Default.CheckCircle,
                                                            contentDescription = "Selected",
                                                            tint = CarefluxTheme.colors.primary,
                                                            modifier = Modifier.size(21.dp)
                                                        )
                                                    } else {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(20.dp)
                                                                .clip(CircleShape)
                                                                .background(CarefluxTheme.colors.outline.copy(alpha = 0.28f))
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xl))

                                    CarefluxButton(
                                        text = "Authorize & Join Workspace",
                                        icon = Icons.Default.GroupAdd,
                                        onClick = {
                                            val cleanCode = branchCodeInput.trim().uppercase()
                                            if (cleanCode.isBlank()) {
                                                errorMessage = "Please enter a valid branch code."
                                                return@CarefluxButton
                                            }
                                            isLoading = true
                                            errorMessage = null

                                            viewModel.joinBranch(cleanCode, selectedRole) { success, msg ->
                                                isLoading = false
                                                if (success) {
                                                    confirmedBranchId = cleanCode
                                                    confirmedBranchName = viewModel.currentPharmacistBranchName.value ?: ""
                                                    confirmedRole = viewModel.currentPharmacistRole.value ?: selectedRole
                                                    stage = WizardStage.READY_CONFIRMATION
                                                } else {
                                                    errorMessage = msg
                                                }
                                            }
                                        },
                                        isLoading = isLoading,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("wizard_join_action_button")
                                    )
                                } else {
                                    // REGISTER NEW BRANCH
                                    Text(
                                        text = "NEW PHARMACY REGISTRATION",
                                        style = CarefluxTheme.typography.metadata,
                                        fontWeight = FontWeight.Medium,
                                        color = CarefluxTheme.colors.primary
                                    )
                                    Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xs))
                                    Text(
                                        text = "Register this node as a new corporate branch. You will be designated Branch Manager.",
                                        style = CarefluxTheme.typography.bodySecondary,
                                        color = CarefluxTheme.colors.onSurfaceVariant
                                    )

                                    Spacer(modifier = Modifier.height(CarefluxTheme.spacing.md))

                                    OutlinedTextField(
                                        value = branchNameInput,
                                        onValueChange = {
                                            branchNameInput = it
                                            errorMessage = null
                                        },
                                        label = { Text("Pharmacy / Facility Name") },
                                        placeholder = { Text("e.g., Wellivox Pharmacy HQ") },
                                        leadingIcon = {
                                            Icon(Icons.Default.Storefront, contentDescription = "Pharmacy Name", tint = CarefluxTheme.colors.primary)
                                        },
                                        singleLine = true,
                                        shape = CarefluxTheme.shapes.sm,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("wizard_branch_name_field"),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = CarefluxTheme.colors.primary,
                                            unfocusedBorderColor = CarefluxTheme.colors.outline
                                        )
                                    )

                                    Spacer(modifier = Modifier.height(CarefluxTheme.spacing.sm))

                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedTextField(
                                            value = lgaInput,
                                            onValueChange = { lgaInput = it },
                                            label = { Text("LGA") },
                                            placeholder = { Text("e.g., Lekki") },
                                            leadingIcon = {
                                                Icon(Icons.Default.LocationOn, contentDescription = "City / LGA", tint = CarefluxTheme.colors.onSurfaceVariant)
                                            },
                                            singleLine = true,
                                            shape = CarefluxTheme.shapes.sm,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("wizard_branch_lga_field"),
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedBorderColor = CarefluxTheme.colors.primary,
                                                unfocusedBorderColor = CarefluxTheme.colors.outline
                                            )
                                        )

                                        OutlinedTextField(
                                            value = stateInput,
                                            onValueChange = { stateInput = it },
                                            label = { Text("State") },
                                            placeholder = { Text("Lagos") },
                                            singleLine = true,
                                            shape = CarefluxTheme.shapes.sm,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("wizard_branch_state_field"),
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedBorderColor = CarefluxTheme.colors.primary,
                                                unfocusedBorderColor = CarefluxTheme.colors.outline
                                            )
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(CarefluxTheme.spacing.md))

                                    // Manager role badge
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.primaryContainer),
                                        shape = CarefluxTheme.shapes.sm,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.VerifiedUser,
                                                contentDescription = null,
                                                tint = CarefluxTheme.colors.primary
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Column {
                                                Text(
                                                    text = "Designated Role: Branch Manager",
                                                    style = CarefluxTheme.typography.cardTitle,
                                                    fontWeight = FontWeight.Medium,
                                                    color = CarefluxTheme.colors.onPrimaryContainer
                                                )
                                                Text(
                                                    text = "You will have administrator privileges to manage staff, inventory, and operations for this branch.",
                                                    style = CarefluxTheme.typography.metadata,
                                                    color = CarefluxTheme.colors.onPrimaryContainer.copy(alpha = 0.8f)
                                                )
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xl))

                                    CarefluxButton(
                                        text = "Register & Activate Pharmacy",
                                        icon = Icons.Default.AddBusiness,
                                        onClick = {
                                            val cleanName = branchNameInput.trim()
                                            if (cleanName.isBlank()) {
                                                errorMessage = "Please enter your pharmacy name."
                                                return@CarefluxButton
                                            }
                                            if (lgaInput.isBlank()) {
                                                errorMessage = "Please enter the pharmacy city / LGA."
                                                return@CarefluxButton
                                            }
                                            if (stateInput.isBlank()) {
                                                errorMessage = "Please enter the pharmacy state."
                                                return@CarefluxButton
                                            }
                                            isLoading = true
                                            errorMessage = null

                                            viewModel.registerBranch(cleanName, stateInput, lgaInput) { success, msg ->
                                                isLoading = false
                                                if (success) {
                                                    val generatedCode = viewModel.getActiveBranchId()
                                                    confirmedBranchId = generatedCode
                                                    confirmedBranchName = cleanName
                                                    confirmedRole = "Branch Manager"
                                                    stage = WizardStage.READY_CONFIRMATION
                                                } else {
                                                    errorMessage = msg
                                                }
                                            }
                                        },
                                        isLoading = isLoading,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("wizard_register_action_button")
                                    )
                                }
                            }
                        }
                    }

                    WizardStage.READY_CONFIRMATION -> {
                        // WORKSPACE READY SCREEN
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("workspace_ready_card"),
                            shape = CarefluxTheme.shapes.lg,
                            colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                            border = BorderStroke(1.dp, CarefluxTheme.colors.outline)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(CarefluxTheme.spacing.xl),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(72.dp)
                                        .clip(CircleShape)
                                        .background(CarefluxTheme.colors.successContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Workspace Ready",
                                        tint = CarefluxTheme.colors.success,
                                        modifier = Modifier.size(44.dp)
                                    )
                                }

                                Spacer(modifier = Modifier.height(CarefluxTheme.spacing.md))

                                Text(
                                    text = "Workspace Ready!",
                                    style = CarefluxTheme.typography.screenTitle,
                                    fontSize = 24.sp,
                                    color = CarefluxTheme.colors.onSurface
                                )

                                Spacer(modifier = Modifier.height(4.dp))

                                Text(
                                    text = confirmedBranchName.ifBlank { "Careflux Pharmacy" },
                                    style = CarefluxTheme.typography.sectionTitle,
                                    color = CarefluxTheme.colors.primary
                                )

                                Spacer(modifier = Modifier.height(CarefluxTheme.spacing.lg))

                                // Branch Code Highlight
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surfaceVariant),
                                    shape = CarefluxTheme.shapes.md,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(16.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = "AUTHORIZED BRANCH CODE",
                                            style = CarefluxTheme.typography.metadata,
                                            fontWeight = FontWeight.Medium,
                                            color = CarefluxTheme.colors.onSurfaceVariant
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = confirmedBranchId.ifBlank { viewModel.getActiveBranchId() },
                                            style = CarefluxTheme.typography.branchCode,
                                            color = CarefluxTheme.colors.primary
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = "Share this code with your team to let them join this branch.",
                                            style = CarefluxTheme.typography.metadata,
                                            color = CarefluxTheme.colors.onSurfaceVariant,
                                            textAlign = TextAlign.Center
                                        )

                                        val displayBranchCode = confirmedBranchId.ifBlank { viewModel.getActiveBranchId() }
                                        Spacer(modifier = Modifier.height(12.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            CarefluxSecondaryButton(
                                                text = if (codeCopied) "Copied!" else "Copy Code",
                                                icon = Icons.Default.ContentCopy,
                                                onClick = {
                                                    clipboardManager.setText(AnnotatedString(displayBranchCode))
                                                    codeCopied = true
                                                },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("copy_branch_code_button")
                                            )
                                            CarefluxSecondaryButton(
                                                text = "Share Code",
                                                icon = Icons.Default.Share,
                                                onClick = {
                                                    val sendIntent = Intent().apply {
                                                        action = Intent.ACTION_SEND
                                                        putExtra(Intent.EXTRA_TEXT, "Join our pharmacy on Careflux with branch code: $displayBranchCode")
                                                        type = "text/plain"
                                                    }
                                                    val shareIntent = Intent.createChooser(sendIntent, "Share Branch Code")
                                                    context.startActivity(shareIntent)
                                                },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("share_branch_code_button")
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(CarefluxTheme.spacing.md))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Your Role:",
                                        style = CarefluxTheme.typography.bodySecondary,
                                        color = CarefluxTheme.colors.onSurfaceVariant
                                    )
                                    Text(
                                        text = confirmedRole.ifBlank { viewModel.currentPharmacistRole.value ?: "Pharmacist" },
                                        style = CarefluxTheme.typography.bodySecondary,
                                        fontWeight = FontWeight.Medium,
                                        color = CarefluxTheme.colors.onSurface
                                    )
                                }

                                Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xl))

                                CarefluxButton(
                                    text = "Enter Pharmacy Operations",
                                    icon = Icons.AutoMirrored.Filled.ArrowForward,
                                    onClick = {
                                        val finalBranchId = confirmedBranchId.ifBlank { viewModel.getActiveBranchId() }
                                        val finalBranchName = confirmedBranchName.ifBlank { viewModel.currentPharmacistBranchName.value ?: "Careflux Branch" }
                                        onWorkspaceReady(finalBranchId, finalBranchName)
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("enter_operations_button")
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
