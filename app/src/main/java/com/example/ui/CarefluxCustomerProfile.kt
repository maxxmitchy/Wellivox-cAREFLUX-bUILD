package com.example.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.Customer
import com.example.data.CustomerMedication
import com.example.ui.components.surfaces.CarefluxCard
import com.example.ui.theme.CarefluxTheme
import java.text.SimpleDateFormat
import java.util.*

data class CustomerTimelineEvent(
    val timestamp: Long,
    val title: String,
    val detail: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector
)

@Composable
fun CarefluxCustomerProfile(
    customer: Customer,
    medications: List<CustomerMedication>,
    timeline: List<CustomerTimelineEvent>,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null
) {
    val dateFormat = SimpleDateFormat("dd MMM yyyy", Locale.getDefault())

    Column(
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("CUSTOMER PROFILE", style = CarefluxTheme.typography.taskStatus, color = CarefluxTheme.colors.primary, fontWeight = FontWeight.Medium)
                Text(customer.name.ifBlank { "Unnamed customer" }, style = CarefluxTheme.typography.screenTitle, color = CarefluxTheme.colors.onSurface, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(customer.phoneNumber.takeIf { it.isNotBlank() }, customer.email.takeIf { it.isNotBlank() }).joinToString(" • "),
                    style = CarefluxTheme.typography.bodySecondary,
                    color = CarefluxTheme.colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (onClose != null) IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "Close customer profile") }
        }

        CarefluxCard(testTag = "customer_profile_identity") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("CARE CONTEXT", style = CarefluxTheme.typography.sectionTitle, fontWeight = FontWeight.Medium)
                ProfileRow("Age", if (customer.age > 0) "${customer.age}" else "Not recorded")
                ProfileRow("Gender", customer.gender.ifBlank { "Not recorded" })
                ProfileRow("Location", listOf(customer.city, customer.lga, customer.state).filter { it.isNotBlank() }.joinToString(", ").ifBlank { "Not recorded" })
                ProfileRow("Allergies", customer.allergies.ifBlank { "None recorded" })
                ProfileRow("Notes", customer.notes.ifBlank { "No care notes recorded" })
            }
        }

        CarefluxCard(testTag = "customer_profile_engagement") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ENGAGEMENT CONTEXT", style = CarefluxTheme.typography.sectionTitle, fontWeight = FontWeight.Medium)
                ProfileRow("Last interaction", dateFormat.format(Date(customer.lastInteractionAt)))
                ProfileRow("Refill streak", "${customer.refillStreak}")
                ProfileRow("Loyalty points", "${customer.loyaltyPoints}")
                Text("COMMUNICATION CONSENT", style = CarefluxTheme.typography.metadata, color = CarefluxTheme.colors.onSurfaceVariant, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ConsentStatus("SMS", customer.consentSmsRefills)
                    ConsentStatus("WhatsApp", customer.consentWhatsApp)
                }
            }
        }

        CarefluxCard(testTag = "customer_profile_medications") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ACTIVE CARE CONTEXT", style = CarefluxTheme.typography.sectionTitle, fontWeight = FontWeight.Medium)
                if (medications.isEmpty()) {
                    Text("No medication profile entries are recorded for this customer.", style = CarefluxTheme.typography.bodySecondary, color = CarefluxTheme.colors.onSurfaceVariant)
                } else {
                    medications.forEach { medication ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(medication.medicationName, style = CarefluxTheme.typography.bodySecondary, fontWeight = FontWeight.Medium)
                            Text(
                                "${medication.customDosage} • ${medication.cycleDays}-day cycle • next refill ${dateFormat.format(Date(medication.nextRefillDate))}",
                                style = CarefluxTheme.typography.metadata,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        CarefluxCard(testTag = "customer_profile_timeline") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("ENGAGEMENT TIMELINE", style = CarefluxTheme.typography.sectionTitle, fontWeight = FontWeight.Medium)
                if (timeline.isEmpty()) {
                    Text("No engagement events recorded yet.", style = CarefluxTheme.typography.bodySecondary, color = CarefluxTheme.colors.onSurfaceVariant)
                } else {
                    timeline.sortedByDescending { it.timestamp }.forEachIndexed { index, event ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                            Icon(event.icon, contentDescription = null, tint = CarefluxTheme.colors.primary, modifier = Modifier.size(18.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(event.title, style = CarefluxTheme.typography.body, fontWeight = FontWeight.Medium)
                                Text(event.detail, style = CarefluxTheme.typography.metadata, color = CarefluxTheme.colors.onSurfaceVariant)
                                Text(dateFormat.format(Date(event.timestamp)), style = CarefluxTheme.typography.metadata, color = CarefluxTheme.colors.onSurfaceVariant)
                            }
                        }
                        if (index < timeline.lastIndex) HorizontalDivider(color = CarefluxTheme.colors.outlineVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = CarefluxTheme.typography.metadata, color = CarefluxTheme.colors.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(value, style = CarefluxTheme.typography.bodySecondary, color = CarefluxTheme.colors.onSurface, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ConsentStatus(label: String, enabled: Boolean) {
    AssistChip(
        onClick = {},
        enabled = false,
        label = { Text(if (enabled) "${label} enabled" else "${label} not granted") },
        leadingIcon = { Icon(if (enabled) Icons.Default.CheckCircle else Icons.Default.Block, contentDescription = null) }
    )
}
