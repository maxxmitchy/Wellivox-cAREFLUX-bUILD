package com.example.ui

import com.example.ui.PharmacyViewModel.TriageAiState
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.Customer
import com.example.data.TriageCondition
import com.example.data.TriageQuestion
import com.example.data.triage.*
import com.example.ui.theme.*
import com.example.ui.triage.GuidedPatientAssessmentFlow
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.text.SimpleDateFormat
import java.util.*

enum class TriageMode {
    ASSESSMENT,
    LIBRARY
}

private val moshiLocal = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
private val questionsLocalAdapter = moshiLocal.adapter<List<TriageQuestion>>(
    Types.newParameterizedType(List::class.java, TriageQuestion::class.java)
)

private fun parseQuestions(questionsJson: String): List<TriageQuestion> {
    return try {
        questionsLocalAdapter.fromJson(questionsJson) ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }
}

private fun encodeQuestions(questions: List<TriageQuestion>): String {
    return try {
        questionsLocalAdapter.toJson(questions)
    } catch (e: Exception) {
        "[]"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PharmacyTriageTabContent(
    viewModel: PharmacyViewModel
) {
    val context = LocalContext.current
    val conditions by viewModel.triageConditions.collectAsStateWithLifecycle()
    val triageAiState by viewModel.triageAiState.collectAsStateWithLifecycle()
    val customers by viewModel.customers.collectAsStateWithLifecycle()

    // Mode switcher: Primary Guided Assessment vs Reference Library
    var activeMode by remember { mutableStateOf(TriageMode.ASSESSMENT) }
    var protocolForAssessment by remember { mutableStateOf<TriageCondition?>(null) }

    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("All") }

    // Dialog state controllers
    var activeConditionForDetail by remember { mutableStateOf<TriageCondition?>(null) }
    var showCreateEditDialog by remember { mutableStateOf(false) }
    var editingCondition by remember { mutableStateOf<TriageCondition?>(null) }
    var showAiGeneratorDialog by remember { mutableStateOf(false) }
    var showWhatsAppShareDialog by remember { mutableStateOf<TriageCondition?>(null) }
    var showDossierDialogFor by remember { mutableStateOf<TriageCondition?>(null) }
    var selectedSymptomsForDossier by remember { mutableStateOf("") }

    // Derive category filters dynamically
    val categories = remember(conditions) {
        listOf("All") + conditions.map { it.category }.distinct().filter { it.isNotBlank() }.sorted()
    }

    val filteredConditions = remember(conditions, searchQuery, selectedCategory) {
        conditions.filter { cond ->
            val matchesSearch = cond.conditionName.contains(searchQuery, ignoreCase = true) ||
                    cond.alternativeNames.contains(searchQuery, ignoreCase = true) ||
                    cond.keySymptoms.contains(searchQuery, ignoreCase = true) ||
                    cond.briefDescription.contains(searchQuery, ignoreCase = true) ||
                    cond.category.contains(searchQuery, ignoreCase = true)
            
            val matchesCategory = selectedCategory == "All" || cond.category.equals(selectedCategory, ignoreCase = true)
            matchesSearch && matchesCategory
        }
    }

    // Main layout
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("triage_main_container")
    ) {
        // Core Title Banner
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Text(
                    text = "Pharmacy Triage",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = TealPrimary
                )
                Text(
                    text = "Clinical Assessment Flow & Protocol Library",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateTextMedium
                )
            }
            // Quick count badge
            Surface(
                color = TealPrimary.copy(alpha = 0.12f),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = "${conditions.size} Conditions",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = TealPrimary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        // Primary vs Reference Library Mode Switcher
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp)
                .testTag("triage_mode_switcher"),
            color = SlateBackgroundLight,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, SlateBorderLight)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
            val isAssessment = activeMode == TriageMode.ASSESSMENT
            Surface(
                color = if (isAssessment) TealPrimary else Color.Transparent,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .weight(1f)
                    .clickable { activeMode = TriageMode.ASSESSMENT }
                    .height(42.dp)
                    .padding(horizontal = 8.dp)
                    .testTag("tab_patient_assessment")
            ) {
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.PersonSearch,
                        contentDescription = null,
                        tint = if (isAssessment) Color.Black else SlateTextMedium,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Patient Assessment",
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        color = if (isAssessment) Color.Black else SlateTextMedium
                    )
                }
            }

            val isLibrary = activeMode == TriageMode.LIBRARY
            Surface(
                color = if (isLibrary) TealPrimary else Color.Transparent,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .weight(1f)
                    .clickable { activeMode = TriageMode.LIBRARY }
                    .height(42.dp)
                    .padding(horizontal = 8.dp)
                    .testTag("tab_protocol_library")
            ) {
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.MenuBook,
                        contentDescription = null,
                        tint = if (isLibrary) Color.Black else SlateTextMedium,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Protocol Library (${conditions.size})",
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        color = if (isLibrary) Color.Black else SlateTextMedium
                    )
                }
            }
        }
        }

        if (activeMode == TriageMode.ASSESSMENT) {
            GuidedPatientAssessmentFlow(
                conditions = conditions,
                customers = customers,
                viewModel = viewModel,
                initialProtocol = protocolForAssessment,
                onBrowseLibrary = { activeMode = TriageMode.LIBRARY },
                onProtocolAssigned = { protocolForAssessment = null }
            )
        } else {
            // Action Buttons Grid - Sleek, compact and styled like Analytics
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
            Button(
                onClick = { 
                    editingCondition = null
                    showCreateEditDialog = true 
                },
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .testTag("create_protocol_button"),
                colors = ButtonDefaults.buttonColors(containerColor = TealPrimary, contentColor = Color.Black),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Icon(Icons.Filled.Add, contentDescription = "Manual Protocol", modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "New Protocol",
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    maxLines = 1,
                    softWrap = false
                )
            }

            Button(
                onClick = { 
                    viewModel.resetTriageAiState()
                    showAiGeneratorDialog = true 
                },
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .testTag("ai_generator_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = TealPrimary.copy(alpha = 0.12f), 
                    contentColor = TealPrimary
                ),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.4f)),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = "AI Generator", tint = TealPrimary, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Generate AI",
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        // Search Bar with custom height and compact layout (Using BasicTextField to prevent vertical clipping/tucking)
        androidx.compose.foundation.text.BasicTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.sp
            ),
            singleLine = true,
            cursorBrush = androidx.compose.ui.graphics.SolidColor(TealPrimary),
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .testTag("triage_search_input"),
            decorationBox = { innerTextField ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            color = TealSurface,
                            shape = RoundedCornerShape(10.dp)
                        )
                        .border(
                            width = 1.dp,
                            color = SlateBorderLight.copy(alpha = 0.4f),
                            shape = RoundedCornerShape(10.dp)
                        )
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = "SearchIcon",
                        tint = SlateTextMedium,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Search triage protocols...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = SlateTextMedium,
                                fontSize = 13.sp
                            )
                        }
                        innerTextField()
                    }
                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "ClearSearch",
                                tint = SlateTextMedium,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Dynamic Categories Horizontal List - Clean compact pill design
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            categories.forEach { category ->
                val isSelected = category == selectedCategory
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) TealPrimary else SlateBackgroundLight)
                        .border(
                            1.dp, 
                            if (isSelected) Color.Transparent else SlateBorderLight.copy(alpha = 0.4f), 
                            RoundedCornerShape(8.dp)
                        )
                        .clickable { selectedCategory = category }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = category,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = if (isSelected) Color.Black else SlateTextMedium,
                        fontSize = 11.5.sp
                    )
                }
            }
        }

        // Conditions Library List
        if (filteredConditions.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Filled.SearchOff,
                        contentDescription = "No conditions",
                        modifier = Modifier.size(64.dp),
                        tint = SlateTextMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "No clinical protocols found.",
                        style = MaterialTheme.typography.titleMedium,
                        color = SlateTextMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Try refining your search or create a new entry manually/using AI.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateTextMedium,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filteredConditions) { condition ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                viewModel.incrementTriageUsage(condition)
                                activeConditionForDetail = condition
                            },
                        colors = CardDefaults.cardColors(containerColor = TealSurface),
                        border = BorderStroke(
                            1.dp,
                            if (condition.isFavorite) Color(0xFFEAB308) else SlateBorderLight.copy(alpha = 0.4f)
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp)
                        ) {
                            // Row 1: Header / Title with Star and Info Icon
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CarefluxTheme.shapes.chip)
                                            .background(CarefluxTheme.colors.primary.copy(alpha = 0.1f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.MedicalServices,
                                            contentDescription = null,
                                            tint = CarefluxTheme.colors.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = condition.conditionName,
                                            style = CarefluxTheme.typography.cardTitle,
                                            fontWeight = FontWeight.Medium,
                                            color = CarefluxTheme.colors.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (condition.alternativeNames.isNotBlank()) {
                                            Text(
                                                text = "Synonyms: ${condition.alternativeNames}",
                                                style = CarefluxTheme.typography.metadata,
                                                color = CarefluxTheme.colors.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                                IconButton(
                                    onClick = { viewModel.toggleTriageFavorite(condition) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = if (condition.isFavorite) Icons.Filled.Star else Icons.Outlined.Star,
                                        contentDescription = "Favorite",
                                        tint = if (condition.isFavorite) Color(0xFFEAB308) else CarefluxTheme.colors.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(4.dp))

                            // Row 2: Description
                            Text(
                                text = condition.briefDescription,
                                style = CarefluxTheme.typography.bodySecondary,
                                color = CarefluxTheme.colors.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(bottom = 6.dp)
                            )

                            // Row 3: Tags & Metadata
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Surface(
                                        color = CarefluxTheme.colors.primary.copy(alpha = 0.08f),
                                        shape = CarefluxTheme.shapes.badge
                                    ) {
                                        Text(
                                            text = condition.category,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = CarefluxTheme.colors.primary,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    if (condition.usageCount > 0) {
                                        Surface(
                                            color = CarefluxTheme.colors.successContainer,
                                            shape = CarefluxTheme.shapes.badge
                                        ) {
                                            Text(
                                                text = "Used ${condition.usageCount}x",
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = CarefluxTheme.colors.onSuccessContainer,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                val formattedDate = remember(condition.lastUpdated) {
                                    SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(condition.lastUpdated))
                                }
                                Text(
                                    text = "Updated: $formattedDate",
                                    style = CarefluxTheme.typography.metadata,
                                    color = CarefluxTheme.colors.onSurfaceVariant,
                                    fontSize = 9.sp
                                )
                            }

                            // Row 4: Action button to initiate guided assessment directly with this protocol
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Button(
                                    onClick = {
                                        protocolForAssessment = condition
                                        activeMode = TriageMode.ASSESSMENT
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = CarefluxTheme.colors.primaryContainer,
                                        contentColor = CarefluxTheme.colors.onPrimaryContainer
                                    ),
                                    shape = CarefluxTheme.shapes.button,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    modifier = Modifier
                                        .height(28.dp)
                                        .testTag("assess_patient_button_${condition.id}")
                                ) {
                                    Icon(Icons.Filled.PersonSearch, contentDescription = null, modifier = Modifier.size(12.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Assess Patient", fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    // ==========================================
    // DIALOG 1: CLINICAL DETAIL VIEW WITH SCREENER COMPANION
    // ==========================================
    activeConditionForDetail?.let { condition ->
        AlertDialog(
            onDismissRequest = { activeConditionForDetail = null },
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
            text = {
                val questions = remember(condition.questionsJson) { parseQuestions(condition.questionsJson) }
                // Deterministic question assessment state
                var screenerAnswers by remember { mutableStateOf(mapOf<Int, TriageAnswer>()) }
                val evalResult = remember(questions, screenerAnswers) {
                    DeterministicTriageEvaluator.evaluate(questions, screenerAnswers)
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Quick Launch Guided Patient Assessment Button
                    Button(
                        onClick = {
                            protocolForAssessment = condition
                            activeConditionForDetail = null
                            activeMode = TriageMode.ASSESSMENT
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CarefluxTheme.colors.primary,
                            contentColor = CarefluxTheme.colors.onPrimary
                        ),
                        shape = CarefluxTheme.shapes.button,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .testTag("launch_assessment_from_dialog")
                    ) {
                        Icon(Icons.Filled.PersonSearch, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Launch Guided Patient Assessment with Protocol", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                    }

                    // Header Card
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = condition.conditionName,
                                        style = CarefluxTheme.typography.screenTitle,
                                        fontWeight = FontWeight.Medium,
                                        color = CarefluxTheme.colors.onSurface
                                    )
                                    if (condition.alternativeNames.isNotBlank()) {
                                        Text(
                                            text = "Alternative: ${condition.alternativeNames}",
                                            style = CarefluxTheme.typography.bodySecondary,
                                            color = CarefluxTheme.colors.onSurfaceVariant
                                        )
                                    }
                                }
                                SuggestionChip(
                                    onClick = {},
                                    label = { Text(condition.category, fontWeight = FontWeight.Medium) }
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = condition.briefDescription,
                                style = CarefluxTheme.typography.body,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                        }
                    }

                    // LIVE INTERVIEW COMPANION
                    Text(
                        "Clinical Assessment Screener",
                        fontWeight = FontWeight.Medium,
                        style = CarefluxTheme.typography.cardTitle,
                        color = CarefluxTheme.colors.onSurface
                    )

                    if (questions.isEmpty()) {
                        Text(
                            "No assessment questions set for this protocol.",
                            style = CarefluxTheme.typography.body,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    } else {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (evalResult.redFlagTriggered) {
                                    CarefluxTheme.colors.errorContainer
                                } else CarefluxTheme.colors.surface
                            ),
                            border = BorderStroke(
                                1.dp,
                                if (evalResult.redFlagTriggered) CarefluxTheme.colors.error else CarefluxTheme.colors.outlineVariant
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "Structured Screening Companion",
                                        fontWeight = FontWeight.Medium,
                                        style = CarefluxTheme.typography.cardTitle,
                                        color = if (evalResult.redFlagTriggered) CarefluxTheme.colors.onErrorContainer else CarefluxTheme.colors.onSurface
                                    )
                                    Text(
                                        "${screenerAnswers.size}/${questions.size} Answered",
                                        style = CarefluxTheme.typography.metadata,
                                        color = CarefluxTheme.colors.onSurfaceVariant
                                    )
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                
                                questions.forEachIndexed { idx, q ->
                                    val currentAns = screenerAnswers[idx]
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                            Text(
                                                text = q.question,
                                                style = CarefluxTheme.typography.body,
                                                color = CarefluxTheme.colors.onSurface
                                            )
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                modifier = Modifier.padding(top = 2.dp)
                                            ) {
                                                if (q.required) {
                                                    Surface(
                                                        color = CarefluxTheme.colors.surfaceVariant,
                                                        shape = CarefluxTheme.shapes.badge
                                                    ) {
                                                        Text(
                                                            "Required",
                                                            style = CarefluxTheme.typography.metadata,
                                                            color = CarefluxTheme.colors.onSurfaceVariant,
                                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                                if (q.isRedFlag) {
                                                    Surface(
                                                        color = CarefluxTheme.colors.errorContainer,
                                                        shape = CarefluxTheme.shapes.badge
                                                    ) {
                                                        Text(
                                                            "Red Flag / Urgent",
                                                            style = CarefluxTheme.typography.metadata,
                                                            color = CarefluxTheme.colors.error,
                                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                                            fontWeight = FontWeight.Medium
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        // YES / NO / UNCERTAIN toggle chips
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            val isYes = currentAns == TriageAnswer.YES
                                            Surface(
                                                color = if (isYes) (if (q.isRedFlag) CarefluxTheme.colors.error else CarefluxTheme.colors.primary) else CarefluxTheme.colors.surfaceSubtle,
                                                shape = CarefluxTheme.shapes.chip,
                                                border = BorderStroke(1.dp, if (isYes) Color.Transparent else CarefluxTheme.colors.outlineVariant),
                                                modifier = Modifier
                                                    .clip(CarefluxTheme.shapes.chip)
                                                    .clickable { screenerAnswers = screenerAnswers + (idx to TriageAnswer.YES) }
                                            ) {
                                                Text(
                                                    text = "YES",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = if (isYes) Color.White else CarefluxTheme.colors.onSurfaceVariant,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                                                )
                                            }

                                            val isNo = currentAns == TriageAnswer.NO
                                            Surface(
                                                color = if (isNo) CarefluxTheme.colors.onSurfaceVariant else CarefluxTheme.colors.surfaceSubtle,
                                                shape = CarefluxTheme.shapes.chip,
                                                border = BorderStroke(1.dp, if (isNo) Color.Transparent else CarefluxTheme.colors.outlineVariant),
                                                modifier = Modifier
                                                    .clip(CarefluxTheme.shapes.chip)
                                                    .clickable { screenerAnswers = screenerAnswers + (idx to TriageAnswer.NO) }
                                            ) {
                                                Text(
                                                    text = "NO",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = if (isNo) Color.White else CarefluxTheme.colors.onSurfaceVariant,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                                                )
                                            }

                                            val isUncertain = currentAns == TriageAnswer.UNCERTAIN
                                            Surface(
                                                color = if (isUncertain) Color(0xFFF59E0B) else CarefluxTheme.colors.surfaceSubtle,
                                                shape = CarefluxTheme.shapes.chip,
                                                border = BorderStroke(1.dp, if (isUncertain) Color.Transparent else CarefluxTheme.colors.outlineVariant),
                                                modifier = Modifier
                                                    .clip(CarefluxTheme.shapes.chip)
                                                    .clickable { screenerAnswers = screenerAnswers + (idx to TriageAnswer.UNCERTAIN) }
                                            ) {
                                                Text(
                                                    text = "?",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = if (isUncertain) Color.Black else CarefluxTheme.colors.onSurfaceVariant,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (idx < questions.lastIndex) {
                                        HorizontalDivider(color = CarefluxTheme.colors.outlineVariant)
                                    }
                                }

                                // Interactive warning trigger
                                AnimatedVisibility(
                                    visible = evalResult.redFlagTriggered,
                                    enter = fadeIn() + expandVertically(),
                                    exit = fadeOut() + shrinkVertically()
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .padding(top = 12.dp)
                                            .fillMaxWidth()
                                            .background(CarefluxTheme.colors.errorContainer, CarefluxTheme.shapes.card)
                                            .padding(12.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                Icons.Filled.Warning,
                                                contentDescription = "Warning",
                                                tint = CarefluxTheme.colors.error,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                "CRITICAL REFERRAL WARNING",
                                                fontWeight = FontWeight.Medium,
                                                color = CarefluxTheme.colors.onErrorContainer,
                                                style = CarefluxTheme.typography.cardTitle
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            "Patient exhibits urgent symptoms matching: ${evalResult.triggeredRedFlags.map { it.question.take(25) + "..." }.joinToString(", ")}",
                                            color = CarefluxTheme.colors.onErrorContainer,
                                            style = CarefluxTheme.typography.bodySecondary
                                        )
                                        Text(
                                            "Action: Professional pharmacist clinical disposition / ER handoff required.",
                                            color = CarefluxTheme.colors.onErrorContainer,
                                            style = CarefluxTheme.typography.bodySecondary,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }

                                AnimatedVisibility(
                                    visible = evalResult.uncertainQuestions.isNotEmpty(),
                                    enter = fadeIn() + expandVertically(),
                                    exit = fadeOut() + shrinkVertically()
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .padding(top = 8.dp)
                                            .fillMaxWidth()
                                            .background(Color(0xFFFEF3C7), RoundedCornerShape(8.dp))
                                            .padding(10.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                Icons.Filled.Help,
                                                contentDescription = "Uncertain",
                                                tint = Color(0xFFB45309),
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                "Uncertain Criteria Recorded (${evalResult.uncertainQuestions.size})",
                                                fontWeight = FontWeight.Medium,
                                                color = Color(0xFF78350F),
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                        Text(
                                            "Preserved as uncertain. Exercise clinical judgment during disposition.",
                                            color = Color(0xFF78350F),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Triage-to-Intervention Action Card (Option 4)
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                        border = BorderStroke(1.dp, CarefluxTheme.colors.primary.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.AssignmentInd, contentDescription = "Dossier", tint = CarefluxTheme.colors.primary)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    "Save Assessment & Set Follow-Up",
                                    fontWeight = FontWeight.Medium,
                                    style = CarefluxTheme.typography.cardTitle,
                                    color = CarefluxTheme.colors.onSurface
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                "Link this triage screening directly to a patient's digital dossier and schedule automated recovery follow-ups.",
                                style = CarefluxTheme.typography.bodySecondary,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = {
                                    val findingsSummary = buildString {
                                        appendLine("PROTOCOL SCREENER: ${condition.conditionName}")
                                        evalResult.findings.forEach { f ->
                                            val flag = if (f.isRedFlag) " [RED FLAG]" else ""
                                            val uncert = if (f.isUncertain) " [UNCERTAIN]" else ""
                                            appendLine("• ${f.question}: ${f.answer}$flag$uncert")
                                        }
                                        appendLine("Red Flag Triggered: ${evalResult.redFlagTriggered}")
                                    }
                                    selectedSymptomsForDossier = findingsSummary
                                    showDossierDialogFor = condition
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = CarefluxTheme.colors.primary, contentColor = CarefluxTheme.colors.onPrimary),
                                shape = CarefluxTheme.shapes.button,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Filled.FolderShared, contentDescription = "Save to Dossier")
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Save to Patient Dossier", fontWeight = FontWeight.Medium)
                            }
                        }
                    }

                    // CLINICAL GUIDANCE SECTIONS
                    ClinicalGuidelineRow(
                        title = "Key Symptoms",
                        content = condition.keySymptoms,
                        icon = Icons.Filled.List
                    )
                    ClinicalGuidelineRow(
                        title = "Referral Criteria / Red Flags",
                        content = condition.referralCriteria,
                        icon = Icons.Filled.Emergency,
                        isWarning = true
                    )
                    ClinicalGuidelineRow(
                        title = "Severity Risk Classification",
                        content = condition.severityAssessment,
                        icon = Icons.Filled.BarChart
                    )
                    ClinicalGuidelineRow(
                        title = "Recommended OTC Options",
                        content = condition.recommendedOtcs,
                        icon = Icons.Filled.MedicalServices
                    )
                    ClinicalGuidelineRow(
                        title = "Prescription Alternatives (Reference Only)",
                        content = condition.prescriptionOptions,
                        icon = Icons.Filled.ReceiptLong
                    )
                    ClinicalGuidelineRow(
                        title = "Counseling Points",
                        content = condition.counsellingPoints,
                        icon = Icons.Filled.Forum
                    )
                    ClinicalGuidelineRow(
                        title = "Lifestyle & Non-Pharmacological Advice",
                        content = condition.lifestyleAdvice,
                        icon = Icons.Filled.Spa
                    )
                    ClinicalGuidelineRow(
                        title = "Follow-up Timeline",
                        content = condition.followUpTimeline,
                        icon = Icons.Filled.Update
                    )

                    // METADATA / VERSION CONTROL
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    "Clinical Auditor Account",
                                    style = CarefluxTheme.typography.metadata,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                                Text(
                                    condition.lastEditedBy,
                                    style = CarefluxTheme.typography.bodySecondary,
                                    fontWeight = FontWeight.Medium,
                                    color = CarefluxTheme.colors.onSurface
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    "Last Auditor Sync",
                                    style = CarefluxTheme.typography.metadata,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                                Text(
                                    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(condition.lastUpdated)),
                                    style = CarefluxTheme.typography.bodySecondary,
                                    color = CarefluxTheme.colors.onSurface
                                )
                            }
                        }
                    }

                    // BOTTOM ACTIONS (WhatsApp Send, Copy, Edit, Delete)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { 
                                showWhatsAppShareDialog = condition 
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF25D366)),
                            shape = CarefluxTheme.shapes.button,
                            modifier = Modifier.weight(1.2f)
                        ) {
                            Icon(Icons.Filled.Share, contentDescription = "WhatsApp", tint = Color.White)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Share Template", color = Color.White, fontSize = 13.sp)
                        }

                        IconButton(
                            onClick = {
                                val textToCopy = "Condition: ${condition.conditionName}\n" +
                                        "Assessment Screening Questions:\n" +
                                        questions.mapIndexed { idx, q -> "${idx + 1}. ${q.question} (Required: ${q.required}, RedFlag: ${q.isRedFlag})" }.joinToString("\n")
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("Copied Triage Questions", textToCopy))
                                Toast.makeText(context, "Copied assessment to clipboard!", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier
                                .clip(CarefluxTheme.shapes.chip)
                                .background(CarefluxTheme.colors.surfaceVariant)
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy Questions", tint = CarefluxTheme.colors.primary)
                        }

                        IconButton(
                            onClick = {
                                editingCondition = condition
                                showCreateEditDialog = true
                            },
                            modifier = Modifier
                                .clip(CarefluxTheme.shapes.chip)
                                .background(CarefluxTheme.colors.surfaceVariant)
                        ) {
                            Icon(Icons.Filled.Edit, contentDescription = "Edit", tint = CarefluxTheme.colors.onSurfaceVariant)
                        }

                        IconButton(
                            onClick = {
                                viewModel.deleteTriageCondition(condition)
                                activeConditionForDetail = null
                                Toast.makeText(context, "${condition.conditionName} deleted.", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier
                                .clip(CarefluxTheme.shapes.chip)
                                .background(CarefluxTheme.colors.errorContainer)
                        ) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete", tint = CarefluxTheme.colors.error)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { activeConditionForDetail = null }) {
                    Text("Close Panel")
                }
            }
        )
    }

    // ==========================================
    // DIALOG 2: WHATSAPP SHARE CUSTOM CUSTOMER PICKER
    // ==========================================
    showWhatsAppShareDialog?.let { condition ->
        var manualPhone by remember { mutableStateOf("") }
        var manualName by remember { mutableStateOf("") }
        var selectedCustIdx by remember { mutableStateOf(-1) }
        var draftText by remember { mutableStateOf(condition.whatsappTemplate) }
        var isDropdownExpanded by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showWhatsAppShareDialog = null },
            title = { Text("Draft Patient Message", style = CarefluxTheme.typography.screenTitle) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "Send a customized screening or advice prompt directly to the patient's phone.",
                        style = CarefluxTheme.typography.bodySecondary,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )

                    // Customer Selection Dropdown
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = if (selectedCustIdx != -1) customers[selectedCustIdx].name else "Select registered patient (Optional)",
                            onValueChange = {},
                            readOnly = true,
                            modifier = Modifier.fillMaxWidth(),
                            trailingIcon = {
                                IconButton(onClick = { isDropdownExpanded = !isDropdownExpanded }) {
                                    Icon(Icons.Filled.ArrowDropDown, contentDescription = "Drop")
                                }
                            }
                        )
                        DropdownMenu(
                            expanded = isDropdownExpanded,
                            onDismissRequest = { isDropdownExpanded = false },
                            modifier = Modifier.fillMaxWidth(0.9f)
                        ) {
                            DropdownMenuItem(
                                text = { Text("Clear / Manual Input") },
                                onClick = {
                                    selectedCustIdx = -1
                                    manualPhone = ""
                                    manualName = ""
                                    draftText = condition.whatsappTemplate
                                    isDropdownExpanded = false
                                }
                            )
                            customers.forEachIndexed { index, customer ->
                                DropdownMenuItem(
                                        text = { Text("${customer.name} (${customer.phoneNumber})") },
                                        onClick = {
                                            selectedCustIdx = index
                                            manualPhone = customer.phoneNumber
                                            manualName = customer.name
                                            // Process template replacement
                                            draftText = condition.whatsappTemplate
                                                .replace("[Patient Name]", customer.name)
                                                .replace("{NAME}", customer.name)
                                            isDropdownExpanded = false
                                        }
                                    )
                            }
                        }
                    }

                    if (selectedCustIdx == -1) {
                        OutlinedTextField(
                            value = manualName,
                            onValueChange = {
                                manualName = it
                                draftText = condition.whatsappTemplate
                                    .replace("[Patient Name]", it)
                                    .replace("{NAME}", it)
                            },
                            label = { Text("Patient Name") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = manualPhone,
                            onValueChange = { manualPhone = it },
                            label = { Text("Patient Phone Number") },
                            placeholder = { Text("e.g. +1234567890") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    OutlinedTextField(
                        value = draftText,
                        onValueChange = { draftText = it },
                        label = { Text("Message Draft") },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val destinationPhone = if (selectedCustIdx != -1) customers[selectedCustIdx].phoneNumber else manualPhone
                        if (destinationPhone.isBlank()) {
                            Toast.makeText(context, "Please enter or select a phone number", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        val encodedMsg = Uri.encode(draftText)
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            data = Uri.parse("https://api.whatsapp.com/send?phone=$destinationPhone&text=$encodedMsg")
                        }
                        try {
                            context.startActivity(intent)
                            showWhatsAppShareDialog = null
                        } catch (e: Exception) {
                            Toast.makeText(context, "WhatsApp seems missing. Draft was copied.", Toast.LENGTH_SHORT).show()
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("WhatsApp message draft", draftText))
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF25D366))
                ) {
                    Text("Send on WhatsApp", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showWhatsAppShareDialog = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // ==========================================
    // DIALOG 1.5: SAVE TRIAGE TO PATIENT DOSSIER (Option 4)
    // ==========================================
    showDossierDialogFor?.let { condition ->
        var createNewPatient by remember { mutableStateOf(false) }
        var patientName by remember { mutableStateOf("") }
        var patientPhone by remember { mutableStateOf("") }
        var customerSearchQuery by remember { mutableStateOf("") }
        var selectedCustomer by remember { mutableStateOf<com.example.data.Customer?>(null) }
        var recommendedMed by remember {
            mutableStateOf(
                condition.recommendedOtcs.split(",").firstOrNull()?.trim() ?: ""
            )
        }
        var followUpDays by remember { mutableStateOf(7) } // Presets: 3, 7, 30

        val filteredCustomers = remember(customers, customerSearchQuery) {
            customers.filter {
                it.name.contains(customerSearchQuery, ignoreCase = true) ||
                it.phoneNumber.contains(customerSearchQuery)
            }
        }

        AlertDialog(
            onDismissRequest = { showDossierDialogFor = null },
            icon = { Icon(Icons.Filled.FolderShared, contentDescription = null, tint = CarefluxTheme.colors.primary, modifier = Modifier.size(36.dp)) },
            title = { Text("Save Screening to Patient Dossier", fontWeight = FontWeight.Medium, style = CarefluxTheme.typography.screenTitle) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = "Condition: ${condition.conditionName}",
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurface,
                        style = CarefluxTheme.typography.cardTitle
                    )

                    Text(
                        text = "Observed: $selectedSymptomsForDossier",
                        style = CarefluxTheme.typography.bodySecondary,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )

                    HorizontalDivider(color = CarefluxTheme.colors.outlineVariant)

                    // Selection Mode Switcher
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (createNewPatient) "🆕 Register New Patient" else "🔍 Select Registered Patient",
                            fontWeight = FontWeight.Medium,
                            style = CarefluxTheme.typography.body
                        )
                        TextButton(
                            onClick = { 
                                createNewPatient = !createNewPatient 
                                selectedCustomer = null
                            }
                        ) {
                            Text(if (createNewPatient) "Select Existing" else "Register New")
                        }
                    }

                    if (createNewPatient) {
                        OutlinedTextField(
                            value = patientName,
                            onValueChange = { patientName = it },
                            label = { Text("Patient Full Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = patientPhone,
                            onValueChange = { patientPhone = it },
                            label = { Text("Patient Phone / WhatsApp Number") },
                            placeholder = { Text("e.g. +234...") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        // Customer selection layout
                        OutlinedTextField(
                            value = customerSearchQuery,
                            onValueChange = { customerSearchQuery = it },
                            label = { Text("Search Patients") },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Card(
                            colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surfaceSubtle),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 140.dp)
                        ) {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (filteredCustomers.isEmpty()) {
                                    item {
                                        Text(
                                            "No patients found matching query",
                                            modifier = Modifier.padding(8.dp),
                                            style = CarefluxTheme.typography.bodySecondary,
                                            color = CarefluxTheme.colors.onSurfaceVariant
                                        )
                                    }
                                } else {
                                    items(filteredCustomers) { cust ->
                                        val isSel = selectedCustomer?.id == cust.id
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(CarefluxTheme.shapes.chip)
                                                .background(if (isSel) CarefluxTheme.colors.primary.copy(alpha = 0.15f) else Color.Transparent)
                                                .clickable { selectedCustomer = cust }
                                                .padding(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column {
                                                Text(cust.name, fontWeight = FontWeight.Medium, style = CarefluxTheme.typography.body)
                                                Text(cust.phoneNumber, style = CarefluxTheme.typography.metadata, color = CarefluxTheme.colors.onSurfaceVariant)
                                            }
                                            if (isSel) {
                                                Icon(Icons.Filled.Check, contentDescription = "Selected", tint = CarefluxTheme.colors.primary, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = CarefluxTheme.colors.outlineVariant)

                    // Recommended Medication
                    OutlinedTextField(
                        value = recommendedMed,
                        onValueChange = { recommendedMed = it },
                        label = { Text("Recommended Medication") },
                        placeholder = { Text("OTC option or chronic prescription") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Follow-Up Presets
                    Text(
                        "Recovery Follow-up Timeline:",
                        fontWeight = FontWeight.Medium,
                        style = CarefluxTheme.typography.body,
                        color = CarefluxTheme.colors.onSurface
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val presets = listOf(
                            3 to "3 Days (Acute)",
                            7 to "7 Days (Standard)",
                            30 to "30 Days (Chronic)"
                        )
                        presets.forEach { (days, label) ->
                            val isSel = followUpDays == days
                            FilterChip(
                                selected = isSel,
                                onClick = { followUpDays = days },
                                label = { Text(label, fontSize = 11.sp) },
                                modifier = Modifier.weight(1.0f)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val finalName = if (createNewPatient) patientName.trim() else selectedCustomer?.name ?: ""
                        val finalPhone = if (createNewPatient) patientPhone.trim() else selectedCustomer?.phoneNumber ?: ""
                        
                        if (finalName.isBlank() || finalPhone.isBlank()) {
                            Toast.makeText(context, "Please select or register a valid patient name and phone number.", Toast.LENGTH_SHORT).show()
                            return@Button
                        }

                        viewModel.saveTriageToDossier(
                            customerName = finalName,
                            customerPhone = finalPhone,
                            customerId = selectedCustomer?.id ?: 0,
                            conditionName = condition.conditionName,
                            checkedSymptoms = selectedSymptomsForDossier,
                            recommendedMed = recommendedMed,
                            followUpDays = followUpDays
                        ) { success, msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            if (success) {
                                showDossierDialogFor = null
                                activeConditionForDetail = null
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CarefluxTheme.colors.primary, contentColor = CarefluxTheme.colors.onPrimary)
                ) {
                    Text("Link & Save", fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDossierDialogFor = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // ==========================================
    // DIALOG 3: MANUAL CREATE & EDIT PROTOCOL FORM
    // ==========================================
    if (showCreateEditDialog) {
        val isEditing = editingCondition != null
        
        // Editable state values
        var formName by remember { mutableStateOf(editingCondition?.conditionName ?: "") }
        var formAltNames by remember { mutableStateOf(editingCondition?.alternativeNames ?: "") }
        var formCategory by remember { mutableStateOf(editingCondition?.category ?: "Urology") }
        var formDesc by remember { mutableStateOf(editingCondition?.briefDescription ?: "") }
        var formSymptoms by remember { mutableStateOf(editingCondition?.keySymptoms ?: "") }
        var formReferral by remember { mutableStateOf(editingCondition?.referralCriteria ?: "") }
        var formSeverity by remember { mutableStateOf(editingCondition?.severityAssessment ?: "") }
        var formOtcs by remember { mutableStateOf(editingCondition?.recommendedOtcs ?: "") }
        var formPrescription by remember { mutableStateOf(editingCondition?.prescriptionOptions ?: "") }
        var formCounselling by remember { mutableStateOf(editingCondition?.counsellingPoints ?: "") }
        var formLifestyle by remember { mutableStateOf(editingCondition?.lifestyleAdvice ?: "") }
        var formFollowUp by remember { mutableStateOf(editingCondition?.followUpTimeline ?: "") }
        var formWhatsApp by remember { mutableStateOf(editingCondition?.whatsappTemplate ?: "") }
        var formAuditor by remember { mutableStateOf("Pharmacist Sync") }

        // Structured state for Questions Editor
        var formQuestions by remember {
            mutableStateOf(
                editingCondition?.let { parseQuestions(it.questionsJson) } ?: listOf(
                    TriageQuestion("Has the patient had fever/chills?", true, true)
                )
            )
        }

        var newQuestionText by remember { mutableStateOf("") }
        var newQuestionRequired by remember { mutableStateOf(true) }
        var newQuestionRedFlag by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showCreateEditDialog = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            title = { Text(if (isEditing) "Modify Clinical Protocol" else "Create New Clinical Protocol", style = CarefluxTheme.typography.screenTitle) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Fill core medical database fields accurately to standard diagnostic safety benchmarks.", style = CarefluxTheme.typography.bodySecondary, color = CarefluxTheme.colors.onSurfaceVariant)

                    OutlinedTextField(
                        value = formName,
                        onValueChange = { formName = it },
                        label = { Text("Condition Name*") },
                        modifier = Modifier.fillMaxWidth().testTag("form_condition_name")
                    )

                    OutlinedTextField(
                        value = formAltNames,
                        onValueChange = { formAltNames = it },
                        label = { Text("Alternative Names / Synonyms") },
                        placeholder = { Text("e.g. Acid reflux, Heartburn") },
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = formCategory,
                        onValueChange = { formCategory = it },
                        label = { Text("Specialty / Category") },
                        placeholder = { Text("e.g. Urology, Dermatology, Neurology") },
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = formDesc,
                        onValueChange = { formDesc = it },
                        label = { Text("Brief Pathophysiology Description") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )

                    OutlinedTextField(
                        value = formSymptoms,
                        onValueChange = { formSymptoms = it },
                        label = { Text("Key Clinical Symptoms") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )

                    // -----------------------------
                    // DYNAMIC QUESTION BUILDER
                    // -----------------------------
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Dynamic Assessment Screeners Builder", style = CarefluxTheme.typography.cardTitle, color = CarefluxTheme.colors.onSurface, fontWeight = FontWeight.Medium)
                    
                    Surface(
                        color = CarefluxTheme.colors.surfaceVariant,
                        shape = CarefluxTheme.shapes.card,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            if (formQuestions.isEmpty()) {
                                Text("No assessment questions created. Create at least one.", style = CarefluxTheme.typography.bodySecondary, color = CarefluxTheme.colors.onSurfaceVariant)
                            } else {
                                formQuestions.forEachIndexed { index, triageQuestion ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${index + 1}. ${triageQuestion.question}",
                                                style = CarefluxTheme.typography.body,
                                                color = CarefluxTheme.colors.onSurface
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                if (triageQuestion.required) {
                                                    Text("Required", fontSize = 10.sp, color = CarefluxTheme.colors.onSurfaceVariant, fontWeight = FontWeight.Medium)
                                                }
                                                if (triageQuestion.isRedFlag) {
                                                    Text("Red Flag / Referral Trigger", fontSize = 10.sp, color = CarefluxTheme.colors.error, fontWeight = FontWeight.Medium)
                                                }
                                            }
                                        }
                                        IconButton(onClick = { formQuestions = formQuestions.filterIndexed { i, _ -> i != index } }) {
                                            Icon(Icons.Filled.Delete, contentDescription = "Delete Q", tint = CarefluxTheme.colors.error)
                                        }
                                    }
                                    if (index < formQuestions.lastIndex) {
                                        HorizontalDivider(color = CarefluxTheme.colors.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            HorizontalDivider(color = CarefluxTheme.colors.outlineVariant)
                            Spacer(modifier = Modifier.height(10.dp))

                            // Editor inputs for adding a single question
                            Text(
                                text = "Setup New Question",
                                style = CarefluxTheme.typography.cardTitle,
                                fontWeight = FontWeight.Medium,
                                color = CarefluxTheme.colors.onSurface
                            )
                            OutlinedTextField(
                                value = newQuestionText,
                                onValueChange = { newQuestionText = it },
                                placeholder = { Text("e.g. Are you vomiting blood?") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = newQuestionRequired, onCheckedChange = { newQuestionRequired = it == true })
                                    Text(
                                        text = "Required",
                                        style = CarefluxTheme.typography.bodySecondary,
                                        color = CarefluxTheme.colors.onSurfaceVariant
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = newQuestionRedFlag, onCheckedChange = { newQuestionRedFlag = it == true })
                                    Text("Red Flag Question", style = CarefluxTheme.typography.bodySecondary, color = CarefluxTheme.colors.error)
                                }
                            }
                            Button(
                                onClick = {
                                    if (newQuestionText.isNotBlank()) {
                                        formQuestions = formQuestions + TriageQuestion(
                                            question = newQuestionText.trim(),
                                            required = newQuestionRequired,
                                            isRedFlag = newQuestionRedFlag
                                        )
                                        // Reset inputs
                                        newQuestionText = ""
                                        newQuestionRequired = true
                                        newQuestionRedFlag = false
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CarefluxTheme.colors.primary,
                                    contentColor = CarefluxTheme.colors.onPrimary
                                ),
                                shape = CarefluxTheme.shapes.button,
                                modifier = Modifier.align(Alignment.End)
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = "Add", modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Insert Question", fontWeight = FontWeight.Medium)
                            }
                        }
                    }

                    OutlinedTextField(
                        value = formReferral,
                        onValueChange = { formReferral = it },
                        label = { Text("Referral Criteria / Red Flags") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )

                    OutlinedTextField(
                        value = formSeverity,
                        onValueChange = { formSeverity = it },
                        label = { Text("Severity risk grading rule book") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )

                    OutlinedTextField(
                        value = formOtcs,
                        onValueChange = { formOtcs = it },
                        label = { Text("Recommended OTC options") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )

                    OutlinedTextField(
                        value = formPrescription,
                        onValueChange = { formPrescription = it },
                        label = { Text("Prescription Alternatives (Reference Only)") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )

                    OutlinedTextField(
                        value = formCounselling,
                        onValueChange = { formCounselling = it },
                        label = { Text("Counseling notes") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )

                    OutlinedTextField(
                        value = formLifestyle,
                        onValueChange = { formLifestyle = it },
                        label = { Text("Lifestyle, non-pharmacological advice") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )

                    OutlinedTextField(
                        value = formFollowUp,
                        onValueChange = { formFollowUp = it },
                        label = { Text("Follow-up schedule timeline") },
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = formWhatsApp,
                        onValueChange = { formWhatsApp = it },
                        label = { Text("WhatsApp Template string") },
                        placeholder = { Text("Hello [Patient Name], ...") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3
                    )

                    // VERSION CONTROL AUDITOR CONTROL
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Version Audit Log Details", style = CarefluxTheme.typography.cardTitle, color = CarefluxTheme.colors.onSurface, fontWeight = FontWeight.Medium)
                    OutlinedTextField(
                        value = formAuditor,
                        onValueChange = { formAuditor = it },
                        label = { Text("Auditor / Pharmacist Name*") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (formName.isBlank()) {
                            Toast.makeText(context, "Condition name is required.", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        val formattedQuestionsStr = encodeQuestions(formQuestions)

                        val finalCondition = if (isEditing) {
                            editingCondition!!.copy(
                                conditionName = formName.trim(),
                                alternativeNames = formAltNames.trim(),
                                category = formCategory.trim(),
                                briefDescription = formDesc.trim(),
                                keySymptoms = formSymptoms.trim(),
                                questionsJson = formattedQuestionsStr,
                                referralCriteria = formReferral.trim(),
                                severityAssessment = formSeverity.trim(),
                                recommendedOtcs = formOtcs.trim(),
                                prescriptionOptions = formPrescription.trim(),
                                counsellingPoints = formCounselling.trim(),
                                lifestyleAdvice = formLifestyle.trim(),
                                followUpTimeline = formFollowUp.trim(),
                                whatsappTemplate = formWhatsApp.trim(),
                                lastEditedBy = formAuditor.trim(),
                                lastUpdated = System.currentTimeMillis()
                            )
                        } else {
                            TriageCondition(
                                conditionName = formName.trim(),
                                alternativeNames = formAltNames.trim(),
                                category = formCategory.trim(),
                                briefDescription = formDesc.trim(),
                                keySymptoms = formSymptoms.trim(),
                                questionsJson = formattedQuestionsStr,
                                referralCriteria = formReferral.trim(),
                                severityAssessment = formSeverity.trim(),
                                recommendedOtcs = formOtcs.trim(),
                                prescriptionOptions = formPrescription.trim(),
                                counsellingPoints = formCounselling.trim(),
                                lifestyleAdvice = formLifestyle.trim(),
                                followUpTimeline = formFollowUp.trim(),
                                whatsappTemplate = formWhatsApp.trim(),
                                isFavorite = false,
                                usageCount = 0,
                                lastEditedBy = formAuditor.trim(),
                                lastUpdated = System.currentTimeMillis()
                            )
                        }

                        if (isEditing) {
                            viewModel.updateTriageCondition(finalCondition)
                        } else {
                            viewModel.insertTriageCondition(finalCondition)
                        }

                        showCreateEditDialog = false
                        Toast.makeText(context, "${finalCondition.conditionName} saved to triage database.", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CarefluxTheme.colors.primary,
                        contentColor = CarefluxTheme.colors.onPrimary
                    ),
                    shape = CarefluxTheme.shapes.button
                ) {
                    Text(if (isEditing) "Update Baseline" else "Save Protocol")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateEditDialog = false }) {
                    Text("Discard Draft")
                }
            }
        )
    }

    // ==========================================
    // DIALOG 4: GEMINI AI PROTOCOL GENERATOR
    // ==========================================
    if (showAiGeneratorDialog) {
        var aiTopic by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { 
                showAiGeneratorDialog = false
                viewModel.resetTriageAiState()
            },
            title = { Text("Generate Protocol with Gemini", style = CarefluxTheme.typography.screenTitle) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Describe any medical disease, illness, or primary care compliant conditions, and our structured AI will compile a clinical-grade protocol draft.",
                        style = CarefluxTheme.typography.bodySecondary,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )

                    OutlinedTextField(
                        value = aiTopic,
                        onValueChange = { aiTopic = it },
                        modifier = Modifier.fillMaxWidth().testTag("ai_topic_field"),
                        placeholder = { Text("e.g. Acute Otitis Media, Dyspepsia, Eczema") },
                        label = { Text("Requested Condition") },
                        singleLine = true
                    )

                    // Render dynamic generation lifecycle states
                    when (val state = triageAiState) {
                        is TriageAiState.Generating -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                CircularProgressIndicator(color = CarefluxTheme.colors.primary)
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = "Analyzing literature & drafting checklist guidelines...",
                                    style = CarefluxTheme.typography.bodySecondary,
                                    color = CarefluxTheme.colors.primary,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                        is TriageAiState.Error -> {
                            Surface(
                                color = CarefluxTheme.colors.errorContainer,
                                border = BorderStroke(1.dp, CarefluxTheme.colors.error),
                                shape = CarefluxTheme.shapes.card,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = state.message,
                                    color = CarefluxTheme.colors.onErrorContainer,
                                    style = CarefluxTheme.typography.bodySecondary,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                        is TriageAiState.Success -> {
                            Surface(
                                color = CarefluxTheme.colors.successContainer,
                                border = BorderStroke(1.dp, CarefluxTheme.colors.success),
                                shape = CarefluxTheme.shapes.card,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = "Success: Created template for ${state.condition.conditionName}",
                                        fontWeight = FontWeight.Medium,
                                        color = CarefluxTheme.colors.onSuccessContainer,
                                        style = CarefluxTheme.typography.bodySecondary
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "You can review and refine all generated details in the protocol edit dialog next, then save to make it live.",
                                        color = CarefluxTheme.colors.onSuccessContainer,
                                        style = CarefluxTheme.typography.metadata
                                    )
                                }
                            }
                        }
                        TriageAiState.Idle -> { /* Do nothing */ }
                    }
                }
            },
            confirmButton = {
                val state = triageAiState
                if (state is TriageAiState.Success) {
                    Button(
                        onClick = {
                            editingCondition = state.condition
                            showAiGeneratorDialog = false
                            showCreateEditDialog = true
                            viewModel.resetTriageAiState()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CarefluxTheme.colors.primary,
                            contentColor = CarefluxTheme.colors.onPrimary
                        ),
                        shape = CarefluxTheme.shapes.button
                    ) {
                        Text("Review in Form & Save", fontWeight = FontWeight.Medium)
                    }
                } else {
                    Button(
                        onClick = {
                            if (aiTopic.isNotBlank()) {
                                viewModel.generateTriageConditionWithAI(aiTopic.trim())
                            }
                        },
                        enabled = aiTopic.isNotBlank() && state !is TriageAiState.Generating,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CarefluxTheme.colors.primary,
                            contentColor = CarefluxTheme.colors.onPrimary
                        ),
                        shape = CarefluxTheme.shapes.button
                    ) {
                        Text("Generate Draft", fontWeight = FontWeight.Medium)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { 
                        showAiGeneratorDialog = false
                        viewModel.resetTriageAiState()
                    },
                    enabled = triageAiState !is TriageAiState.Generating
                ) {
                    Text("Close")
                }
            }
        )
    }
}

// ==========================================
// LOWER-LEVEL UI SUB-COMPONENT: GUIDELINE ROW
// ==========================================
@Composable
fun ClinicalGuidelineRow(
    title: String,
    content: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isWarning: Boolean = false
) {
    if (content.isBlank()) return

    val containerColor = if (isWarning) {
        CarefluxTheme.colors.warningContainer
    } else {
        CarefluxTheme.colors.surface
    }

    val borderColor = if (isWarning) {
        CarefluxTheme.colors.warningBorder
    } else {
        CarefluxTheme.colors.outlineVariant
    }

    val iconColor = if (isWarning) {
        CarefluxTheme.colors.warning
    } else {
        CarefluxTheme.colors.primary
    }

    val titleColor = if (isWarning) {
        CarefluxTheme.colors.warning
    } else {
        CarefluxTheme.colors.onSurface
    }

    val contentColor = if (isWarning) {
        CarefluxTheme.colors.onWarningContainer
    } else {
        CarefluxTheme.colors.onSurfaceVariant
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = CarefluxTheme.shapes.card,
        colors = CardDefaults.cardColors(
            containerColor = containerColor
        ),
        border = BorderStroke(
            1.dp,
            borderColor
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = title,
                    fontWeight = FontWeight.Medium,
                    color = titleColor,
                    style = CarefluxTheme.typography.cardTitle
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = content,
                style = CarefluxTheme.typography.body,
                color = contentColor,
                lineHeight = 20.sp
            )
        }
    }
}
