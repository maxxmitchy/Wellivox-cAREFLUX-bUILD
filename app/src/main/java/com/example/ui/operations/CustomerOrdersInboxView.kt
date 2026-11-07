package com.example.ui.operations

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CarefluxTheme
import com.google.firebase.Timestamp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Read-only branch intake surface for customer orders created by the trusted
 * customer API. Acceptance, stock reservation and POS conversion are deliberately
 * absent until their authorised workflow is implemented.
 */
@Composable
fun CustomerOrdersInboxView(
    orders: List<Map<String, Any>>,
    isBranchAssigned: Boolean,
    errorMessage: String? = null,
    modifier: Modifier = Modifier
) {
    val sortedOrders = remember(orders) {
        orders.sortedByDescending { timestampMillis(it["createdAt"]) }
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
                text = "Incoming requests for this branch. Review only; dispensing and payment remain in the existing POS workflow.",
                style = MaterialTheme.typography.bodySmall,
                color = CarefluxTheme.colors.onSurfaceVariant
            )
        }

        when {
            !isBranchAssigned -> InboxMessage(
                title = "Branch identity unavailable",
                message = "Select an authorised branch before viewing customer order requests."
            )
            !errorMessage.isNullOrBlank() -> InboxMessage(
                title = "Customer order inbox unavailable",
                message = errorMessage
            )
            sortedOrders.isEmpty() -> InboxMessage(
                title = "No incoming customer orders",
                message = "New customer requests routed to this branch will appear here."
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(sortedOrders, key = { it["id"]?.toString().orEmpty() }) { order ->
                    CustomerOrderInboxCard(order = order)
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
                imageVector = Icons.Default.ShoppingBag,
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
