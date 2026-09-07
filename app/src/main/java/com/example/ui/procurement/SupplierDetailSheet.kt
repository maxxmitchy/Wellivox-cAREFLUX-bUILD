package com.example.ui.procurement

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Payment
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.PurchaseOrder
import com.example.data.Supplier
import com.example.ui.components.controls.CarefluxButton
import com.example.ui.components.surfaces.CarefluxCard
import com.example.ui.theme.CarefluxTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Detailed view for an individual Supplier showing profile, contact info, payment terms, and linked purchase orders.
 */
@Composable
fun SupplierDetailSheet(
    supplier: Supplier,
    linkedPurchaseOrders: List<PurchaseOrder>,
    onBack: () -> Unit,
    onCreatePoWithSupplier: () -> Unit,
    onSelectPo: (PurchaseOrder) -> Unit,
    modifier: Modifier = Modifier
) {
    val statusLabel = if (supplier.isActive) "Active" else "Inactive"
    val statusContainer = if (supplier.isActive) CarefluxTheme.colors.syncSyncedContainer else CarefluxTheme.colors.secondaryContainer
    val statusContent = if (supplier.isActive) CarefluxTheme.colors.syncSynced else CarefluxTheme.colors.onSecondaryContainer

    val createdDateFormatted = remember(supplier.createdAt) {
        if (supplier.createdAt > 0) {
            SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()).format(Date(supplier.createdAt))
        } else "Not specified"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CarefluxTheme.colors.background)
            .testTag("supplier_detail_sheet_${supplier.id}")
    ) {
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget, minWidth = CarefluxTheme.spacing.minTouchTarget)
                    .testTag("supplier_detail_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to Suppliers",
                    tint = CarefluxTheme.colors.onSurface
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = supplier.name,
                    style = CarefluxTheme.typography.screenTitle,
                    fontWeight = FontWeight.Bold,
                    color = CarefluxTheme.colors.onSurface
                )
                Text(
                    text = "Registered Vendor • $statusLabel",
                    style = CarefluxTheme.typography.bodySmall,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }

            Box(
                modifier = Modifier
                    .clip(CarefluxTheme.shapes.badge)
                    .background(statusContainer)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .semantics {
                        contentDescription = "Vendor Status: $statusLabel"
                        liveRegion = LiveRegionMode.Polite
                    }
                    .testTag("supplier_detail_status_badge")
            ) {
                Text(
                    text = statusLabel,
                    style = CarefluxTheme.typography.caption.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    ),
                    color = statusContent
                )
            }
        }

        // Action Toolbar
        Surface(
            color = CarefluxTheme.colors.surface,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            shape = RoundedCornerShape(8.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Quick Actions",
                    style = CarefluxTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )

                CarefluxButton(
                    text = "Create Order",
                    onClick = onCreatePoWithSupplier,
                    icon = Icons.Default.Add,
                    testTag = "create_po_for_supplier_button"
                )
            }
        }

        // Body Content
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 12.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Vendor Information Card
            item {
                CarefluxCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Vendor Information",
                            style = CarefluxTheme.typography.subheading,
                            fontWeight = FontWeight.Bold,
                            color = CarefluxTheme.colors.onSurface
                        )

                        if (supplier.contactPerson.isNotBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Contact Person: ", style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurfaceVariant)
                                Text(supplier.contactPerson, style = CarefluxTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), color = CarefluxTheme.colors.onSurface)
                            }
                        }

                        if (supplier.phone.isNotBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Call, contentDescription = null, tint = CarefluxTheme.colors.onSurfaceVariant, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(supplier.phone, style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurface)
                            }
                        }

                        if (supplier.email.isNotBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Email, contentDescription = null, tint = CarefluxTheme.colors.onSurfaceVariant, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(supplier.email, style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurface)
                            }
                        }

                        if (supplier.address.isNotBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.LocationOn, contentDescription = null, tint = CarefluxTheme.colors.onSurfaceVariant, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(supplier.address, style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurface)
                            }
                        }

                        Divider(color = CarefluxTheme.colors.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Payment Terms", style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurfaceVariant)
                            Text(supplier.paymentTerms.ifBlank { "Net 30" }, style = CarefluxTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold), color = CarefluxTheme.colors.onSurface)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Standard Lead Time", style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurfaceVariant)
                            Text("${supplier.leadTimeDays} days", style = CarefluxTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold), color = CarefluxTheme.colors.onSurface)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Onboarded", style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurfaceVariant)
                            Text(createdDateFormatted, style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurface)
                        }
                    }
                }
            }

            // Linked Purchase Orders Section
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Orders for this Supplier (${linkedPurchaseOrders.size})",
                        style = CarefluxTheme.typography.headline,
                        fontWeight = FontWeight.Bold,
                        color = CarefluxTheme.colors.onSurface
                    )
                }
            }

            if (linkedPurchaseOrders.isEmpty()) {
                item {
                    CarefluxCard(modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No purchase orders logged with this vendor yet.",
                                style = CarefluxTheme.typography.bodySmall,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(linkedPurchaseOrders, key = { it.id }) { po ->
                    PurchaseOrderCard(
                        po = po,
                        onClick = { onSelectPo(po) }
                    )
                }
            }
        }
    }
}
