package com.example.ui.operations

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CarefluxTheme
import com.google.firebase.Timestamp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Branch-scoped customer order inbox and prescription document review surface.
 * Prescription decisions are delegated to the trusted Consumer API. Order
 * acceptance, stock reservation and POS conversion remain deliberately absent.
 */
@Composable
fun CustomerOrdersInboxView(
    orders: List<Map<String, Any>>,
    isBranchAssigned: Boolean,
    errorMessage: String? = null,
    prescriptionReviews: List<com.example.data.CarefluxPharmacyPrescriptionApi.Review> = emptyList(),
    prescriptionReviewsLoading: Boolean = false,
    prescriptionReviewError: String? = null,
    prescriptionDecisionResult: com.example.data.CarefluxPharmacyPrescriptionApi.Decision? = null,
    canReviewPrescriptions: Boolean = true,
    onRefreshPrescriptionReviews: () -> Unit = {},
    onOpenPrescriptionDocument: (String) -> Unit = {},
    onDecidePrescriptionReview: (String, String, String) -> Unit = { _, _, _ -> },
    onDismissPrescriptionDecision: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    val sortedOrders = remember(orders) {
        orders.sortedByDescending { timestampMillis(it["createdAt"]) }
    }
    val sortedReviews = remember(prescriptionReviews) {
        prescriptionReviews.sortedByDescending { it.submittedAt.orEmpty() }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = "Customer orders",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = CarefluxTheme.colors.onSurface
            )
            Text(
                text = if (canReviewPrescriptions) "Branch-routed customer requests and prescription reviews. Review decisions are recorded by the trusted Careflux service." else "Branch-routed customer order requests for this pharmacy.",
                style = MaterialTheme.typography.bodySmall,
                color = CarefluxTheme.colors.onSurfaceVariant
            )
        }

        if (!isBranchAssigned) {
            InboxMessage(
                title = "Branch identity unavailable",
                message = "Select an authorised branch before viewing customer requests."
            )
        } else {
            if (canReviewPrescriptions) {
                if (!prescriptionReviewError.isNullOrBlank()) {
                    InboxMessage(title = "Prescription review unavailable", message = prescriptionReviewError)
                }
                if (prescriptionReviewsLoading) {
                    Text("Refreshing prescription reviews…", style = MaterialTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurfaceVariant)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Prescription reviews", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = CarefluxTheme.colors.onSurface)
                    TextButton(onClick = onRefreshPrescriptionReviews) { Text("Refresh") }
                }
                if (sortedReviews.isEmpty() && !prescriptionReviewsLoading && prescriptionReviewError.isNullOrBlank()) {
                    Text("No prescription reviews waiting for this branch.", style = MaterialTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurfaceVariant)
                }
            }
            if (!errorMessage.isNullOrBlank()) {
                InboxMessage(title = "Customer order inbox unavailable", message = errorMessage)
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (canReviewPrescriptions) {
                    items(sortedReviews, key = { "prescription-${it.id}" }) { review ->
                        PrescriptionReviewCard(
                            review = review,
                            onOpenDocument = onOpenPrescriptionDocument,
                            onDecide = onDecidePrescriptionReview
                        )
                    }
                }
                if (sortedOrders.isNotEmpty()) {
                    item {
                        Text("Customer order requests", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = CarefluxTheme.colors.onSurface, modifier = Modifier.padding(top = 8.dp))
                    }
                }
                items(sortedOrders, key = { it["id"]?.toString().orEmpty() }) { order ->
                    CustomerOrderInboxCard(order = order)
                }
                if (sortedOrders.isEmpty()) {
                    item {
                        InboxMessage(
                            title = "No incoming customer orders",
                            message = "New customer requests routed to this branch will appear here."
                        )
                    }
                }
            }
        }
    }

    if (canReviewPrescriptions && prescriptionDecisionResult?.verificationCode != null) {
        AlertDialog(
            onDismissRequest = onDismissPrescriptionDecision,
            title = { Text("Prescription approved") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Give this eight-digit verification code to ${prescriptionDecisionResult.customerDisplayName}${prescriptionDecisionResult.customerPhone.takeIf { it.isNotBlank() }?.let { " at $it" } ?: ""}. It expires at ${prescriptionDecisionResult.expiresAt ?: "the stated expiry"}.")
                    Text(
                        text = prescriptionDecisionResult.verificationCode,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = CarefluxTheme.colors.primary
                    )
                    Text("The code is single-use and is bound to this customer, branch and medicine selection.")
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        clipboard.setText(AnnotatedString(prescriptionDecisionResult.verificationCode.orEmpty()))
                    }) { Text("Copy code") }
                    TextButton(onClick = onDismissPrescriptionDecision) { Text("Done") }
                }
            }
        )
    }
}

@Composable
private fun PrescriptionReviewCard(
    review: com.example.data.CarefluxPharmacyPrescriptionApi.Review,
    onOpenDocument: (String) -> Unit,
    onDecide: (String, String, String) -> Unit,
) {
    var rejectionReason by remember(review.id) { mutableStateOf("") }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Prescription · ${review.id.take(8).uppercase()}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = CarefluxTheme.colors.onSurface)
                Surface(shape = RoundedCornerShape(6.dp), color = CarefluxTheme.colors.primary.copy(alpha = 0.10f)) {
                    Text(review.status.replace('_', ' ').uppercase(), modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp), fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = CarefluxTheme.colors.primary)
                }
            }
            Text(
                text = review.customerDisplayName + if (review.customerPhone.isNotBlank()) " · ${review.customerPhone}" else "",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = CarefluxTheme.colors.onSurfaceVariant
            )
            review.products.forEach { product ->
                Text("${product.productName} · Qty ${product.quantity}", style = MaterialTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurface)
            }
            Text("The document is private. Open access is temporary and branch-authorised.", fontSize = 10.sp, color = CarefluxTheme.colors.onSurfaceVariant)
            OutlinedButton(onClick = { onOpenDocument(review.id) }, modifier = Modifier.fillMaxWidth()) {
                Text("View prescription document")
            }
            if (review.status == "pending_review") {
                OutlinedTextField(
                    value = rejectionReason,
                    onValueChange = { rejectionReason = it.take(500) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Reason if rejecting") },
                    minLines = 2,
                    maxLines = 3
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onDecide(review.id, "approve", "") }, modifier = Modifier.weight(1f)) {
                        Text("Approve")
                    }
                    OutlinedButton(
                        onClick = { onDecide(review.id, "reject", rejectionReason.trim()) },
                        enabled = rejectionReason.trim().isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) { Text("Reject") }
                }
            } else if (review.status == "approved") {
                Button(onClick = { onDecide(review.id, "approve", "") }, modifier = Modifier.fillMaxWidth()) {
                    Text("Issue a replacement code")
                }
            }
        }
    }
}

@Composable
private fun CustomerOrderInboxCard(order: Map<String, Any>) {
    val reference = order["customerReference"]?.toString()
        ?.takeIf { it.isNotBlank() }
        ?: order["customerOrderId"]?.toString()?.take(12)
        ?: order["id"]?.toString()?.take(12)
        ?: "Customer request"
    val customerName = order["customerDisplayName"]?.toString()
        ?.takeIf { it.isNotBlank() }
        ?: "Customer"
    val status = order["status"]?.toString()?.lowercase() ?: "pending_acceptance"
    val fulfilment = order["fulfilmentMethod"]?.toString()?.lowercase() ?: "pickup"
    val lines = (order["lines"] as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()
    val created = formatTimestamp(order["createdAt"])

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = reference,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CarefluxTheme.colors.onSurface
                    )
                    Text(
                        text = customerName,
                        style = MaterialTheme.typography.bodySmall,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = CarefluxTheme.colors.primary.copy(alpha = 0.10f)
                ) {
                    Text(
                        text = status.replace('_', ' ').uppercase(),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CarefluxTheme.colors.primary
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (fulfilment == "pickup") "PHARMACY PICKUP" else fulfilment.uppercase(),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
                if (created.isNotBlank()) {
                    Text(
                        text = created,
                        fontSize = 9.sp,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
            }

            if (lines.isNotEmpty()) {
                androidx.compose.material3.HorizontalDivider(color = CarefluxTheme.colors.outlineVariant)
                lines.forEach { line ->
                    val product = line["productNameSnapshot"]?.toString()
                        ?: line["productName"]?.toString()
                        ?: "Product"
                    val quantity = (line["quantity"] as? Number)?.toInt()
                        ?: (line["requestedQuantity"] as? Number)?.toInt()
                        ?: 0
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = product,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Text(
                            text = "× $quantity",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InboxMessage(title: String, message: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = CarefluxTheme.colors.surface,
        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.ShoppingCart,
                contentDescription = null,
                tint = CarefluxTheme.colors.primary
            )
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = CarefluxTheme.colors.onSurface
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }
        }
    }
}

private fun timestampMillis(value: Any?): Long = when (value) {
    is Timestamp -> value.toDate().time
    is Number -> value.toLong()
    else -> 0L
}

private fun formatTimestamp(value: Any?): String {
    val millis = timestampMillis(value)
    if (millis <= 0L) return ""
    return SimpleDateFormat("dd MMM · h:mm a", Locale.getDefault()).format(Date(millis))
}
