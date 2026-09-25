package com.example.ui.professional

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.auth.AuthRepository
import com.example.data.auth.AuthUser
import com.example.data.auth.PracticeMode
import com.example.data.professional.ProfessionalRegistrationRepository
import com.example.ui.components.controls.CarefluxButton
import com.example.ui.components.controls.CarefluxSecondaryButton
import com.example.ui.components.operations.BannerType
import com.example.ui.components.operations.CarefluxBanner
import com.example.ui.theme.CarefluxTheme
import kotlinx.coroutines.launch

@Composable
fun SoloPharmacistSetupScreen(
    currentUser: AuthUser,
    onSignOut: () -> Unit,
    authRepository: AuthRepository = remember { AuthRepository() },
    repository: ProfessionalRegistrationRepository = remember { ProfessionalRegistrationRepository(authRepository) },
    onVerified: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var legalName by remember { mutableStateOf(currentUser.displayName.orEmpty()) }
    var registrationNumber by remember { mutableStateOf("") }
    var registrationStatus by remember { mutableStateOf<String?>(null) }
    var showInbox by remember { mutableStateOf(false) }
    var rejectionReason by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(false) }

    if (showInbox) {
        ProfessionalInboxScreen(
            onNavigateBack = { showInbox = false },
            modifier = modifier
        )
        return
    }

    LaunchedEffect(Unit) {
        repository.getRegistration().onSuccess { response ->
            response.registration?.let {
                registrationStatus = it.status
                rejectionReason = it.rejectionReason
            }
        }
    }

    val status = registrationStatus.orEmpty()
    val submitted = status == "VERIFICATION_SUBMITTED"
    val verified = status == "VERIFIED"
    val rejected = status == "REJECTED"
    val suspended = status == "SUSPENDED"
    val revoked = status == "REVOKED"

    LaunchedEffect(verified) {
        if (verified) onVerified()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CarefluxTheme.colors.background)
            .verticalScroll(rememberScrollState())
            .padding(CarefluxTheme.spacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.Badge,
            contentDescription = null,
            tint = CarefluxTheme.colors.primary,
            modifier = Modifier.padding(bottom = 12.dp)
        )
        Text(
            text = "Solo Pharmacist Setup",
            style = CarefluxTheme.typography.screenTitle,
            color = CarefluxTheme.colors.onBackground
        )
        Spacer(modifier = Modifier.padding(4.dp))
        Text(
            text = "Careflux supports pharmacists who practice independently. No pharmacy affiliation is required.",
            style = CarefluxTheme.typography.bodySecondary,
            color = CarefluxTheme.colors.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.padding(12.dp))

        if (!errorMessage.isNullOrBlank()) {
            CarefluxBanner(
                message = errorMessage!!,
                type = BannerType.ERROR,
                onDismiss = { errorMessage = null },
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                testTag = "solo_setup_error"
            )
        }

        if (rejected && !rejectionReason.isNullOrBlank()) {
            CarefluxBanner(
                message = "Previous verification was rejected: " + rejectionReason + ". You can correct your details and resubmit.",
                type = BannerType.INFO,
                onDismiss = { rejectionReason = null },
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                testTag = "solo_setup_rejection"
            )
        }

        Card(
            modifier = Modifier.fillMaxWidth().testTag("solo_pharmacist_setup_card"),
            shape = CarefluxTheme.shapes.lg,
            colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
            border = androidx.compose.foundation.BorderStroke(1.dp, CarefluxTheme.colors.outline)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(CarefluxTheme.spacing.xl)
            ) {
                Text(
                    text = when {
                        verified -> "Verification approved"
                        submitted -> "Verification submitted"
                        suspended -> "Account suspended"
                        revoked -> "Registration revoked"
                        else -> if (rejected) "Verification rejected" else "Professional verification"
                    },
                    style = CarefluxTheme.typography.cardTitle,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.onSurface
                )
                Spacer(modifier = Modifier.padding(4.dp))

                if (verified) {
                    Text(
                        text = "Your professional verification has been approved. You can practice independently without creating or joining a pharmacy workspace.",
                        style = CarefluxTheme.typography.bodySecondary,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.padding(8.dp))
                    CarefluxButton(
                        text = "Open Professional Inbox",
                        onClick = { showInbox = true },
                        modifier = Modifier.fillMaxWidth().testTag("open_inbox_button")
                    )
                } else if (submitted) {
                    Text(
                        text = "Your pharmacist details are under review. You do not need to create a pharmacy workspace while verification is pending.",
                        style = CarefluxTheme.typography.bodySecondary,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                } else if (suspended) {
                    Text(
                        text = "Your professional registration has been suspended by the network administrator. Please contact Careflux administration or your regulatory authority.",
                        style = CarefluxTheme.typography.bodySecondary,
                        color = CarefluxTheme.colors.error
                    )
                } else if (revoked) {
                    Text(
                        text = "Your professional license registration has been revoked. Access to the Careflux professional network has been terminated.",
                        style = CarefluxTheme.typography.bodySecondary,
                        color = CarefluxTheme.colors.error
                    )
                } else {
                    OutlinedTextField(
                        value = legalName,
                        onValueChange = { legalName = it; errorMessage = null },
                        label = { Text("Legal Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("solo_legal_name_field"),
                        shape = CarefluxTheme.shapes.sm,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = CarefluxTheme.colors.primary,
                            unfocusedBorderColor = CarefluxTheme.colors.outline
                        )
                    )

                    Spacer(modifier = Modifier.padding(4.dp))

                    OutlinedTextField(
                        value = registrationNumber,
                        onValueChange = { registrationNumber = it; errorMessage = null },
                        label = { Text("Professional Registration Number") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("solo_registration_number_field"),
                        shape = CarefluxTheme.shapes.sm,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = CarefluxTheme.colors.primary,
                            unfocusedBorderColor = CarefluxTheme.colors.outline
                        )
                    )

                    Spacer(modifier = Modifier.padding(8.dp))

                    CarefluxButton(
                        text = if (rejected) "Resubmit Verification" else "Submit for Verification",
                        onClick = {
                            if (legalName.trim().isBlank()) {
                                errorMessage = "Please enter your legal name."
                                return@CarefluxButton
                            }
                            if (registrationNumber.trim().isBlank()) {
                                errorMessage = "Please enter your professional registration number."
                                return@CarefluxButton
                            }

                            scope.launch {
                                isLoading = true
                                errorMessage = null

                                repository.createProfile(
                                    currentUser.displayName?.takeIf { it.isNotBlank() } ?: legalName,
                                    practiceMode = PracticeMode.SOLO_PHARMACIST
                                ).fold(
                                    onFailure = { ex ->
                                        isLoading = false
                                        errorMessage = ex.message ?: "Could not create your professional profile."
                                    },
                                    onSuccess = { profileResponse ->
                                        if (!profileResponse.success) {
                                            isLoading = false
                                            errorMessage = profileResponse.error ?: "Could not create your professional profile."
                                        } else {
                                            repository.submitVerification(
                                                legalName = legalName,
                                                professionalRegistrationNumber = registrationNumber
                                            ).fold(
                                                onFailure = { ex ->
                                                    isLoading = false
                                                    errorMessage = ex.message ?: "Could not submit verification."
                                                },
                                                onSuccess = { response ->
                                                    isLoading = false
                                                    if (response.success) {
                                                        registrationStatus = response.registration?.status ?: "VERIFICATION_SUBMITTED"
                                                        rejectionReason = response.registration?.rejectionReason
                                                    } else {
                                                        errorMessage = response.error ?: "Verification submission was not accepted."
                                                    }
                                                }
                                            )
                                        }
                                    }
                                )
                            }
                        },
                        isLoading = isLoading,
                        modifier = Modifier.fillMaxWidth().testTag("solo_submit_verification_button")
                    )
                }

                Spacer(modifier = Modifier.padding(8.dp))

                CarefluxSecondaryButton(
                    text = "Sign Out",
                    onClick = onSignOut,
                    modifier = Modifier.fillMaxWidth().testTag("solo_sign_out_button")
                )
            }
        }
    }
}
