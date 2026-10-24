package com.example.ui

import android.widget.Toast
import java.text.NumberFormat
import java.util.Locale
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.Customer
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import com.example.data.InventoryItem
import com.example.data.RescueListing
import com.example.domain.rescue.RescueEligibilityEngine
import com.example.ui.theme.*
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun RescueMarketplaceScreen(viewModel: PharmacyViewModel) {
    val listings by viewModel.rescueListings.collectAsStateWithLifecycle()
    val rescueCustody by viewModel.activeRescueCustody.collectAsStateWithLifecycle()
    val inventory by viewModel.inventoryItems.collectAsStateWithLifecycle()
    val inventoryBatches by viewModel.inventoryBatches.collectAsStateWithLifecycle()
    val customers by viewModel.customers.collectAsStateWithLifecycle()
    val medicationSales by viewModel.medicationSales.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var selectedSection by remember { mutableStateOf(0) } // 0 = Deals Feed, 1 = My Rescued stock, 2 = List Near-expiry
    var simulatedTimelineHour by remember { mutableStateOf(48) } // 0, 24, or 48. Default is 48 is open public pool
    var isSimControlExpanded by remember { mutableStateOf(false) } // Collapsible for maximizing deals scroll area
    
    // Verified Pharmacy Network search & filter states
    var networkSearchQuery by remember { mutableStateOf("") }
    var networkFilterType by remember { mutableStateOf("All") } // All, wholesalers and retailers
    var networkFilterState by remember { mutableStateOf("All") } // All or any state in the directory
    var isNetworkStateMenuExpanded by remember { mutableStateOf(false) }
    var showAddContactDialog by remember { mutableStateOf(false) }
    var infoDialogContent by remember { mutableStateOf<Pair<String, String>?>(null) }

    val sharedPrefs = remember { context.getSharedPreferences("verified_network_prefs", android.content.Context.MODE_PRIVATE) }
    
    // Check if initialized
    val isInitialized = remember { sharedPrefs.getBoolean("is_initialized_v2", false) }
    var pharmaciesJson by remember {
        mutableStateOf(
            if (!isInitialized) {
                // To keep backward compatibility and integrate custom contacts if any already existed:
                val existingCustomJson = sharedPrefs.getString("custom_contacts", "[]") ?: "[]"
                val existingCustom = try {
                    Json.decodeFromString<List<VerifiedPharmacy>>(existingCustomJson)
                } catch(e: Exception) {
                    emptyList<VerifiedPharmacy>()
                }
                val initialList = staticPharmacies + existingCustom
                val json = Json.encodeToString(initialList)
                sharedPrefs.edit()
                    .putString("all_pharmacies_v2", json)
                    .putBoolean("is_initialized_v2", true)
                    .apply()
                json
            } else {
                sharedPrefs.getString("all_pharmacies_v2", null) ?: "[]"
            }
        )
    }
    
    val pharmaciesList = remember(pharmaciesJson) {
        try {
            Json.decodeFromString<List<VerifiedPharmacy>>(pharmaciesJson)
        } catch(e: Exception) {
            staticPharmacies
        }
    }

    var contactToEdit by remember { mutableStateOf<VerifiedPharmacy?>(null) }
    var contactToDelete by remember { mutableStateOf<VerifiedPharmacy?>(null) }

    // Stock Query Broadcaster state. Fields remain blank until the pharmacist supplies real request data.
    var showBroadcasterDialog by remember { mutableStateOf(false) }
    var broadcastProduct by remember { mutableStateOf("") }
    var broadcastAddress by remember { mutableStateOf("") }
    var broadcastState by remember { mutableStateOf("") }
    var broadcastLga by remember { mutableStateOf("") }
    var broadcastResponses by remember { mutableStateOf(mapOf<String, String>()) } // Key: phone, Value: "Pending" | "Yes" | "No"
    
    // Posting form states
    var selectedItemForPost by remember { mutableStateOf<InventoryItem?>(null) }
    var postQtyString by remember { mutableStateOf("") }
    var rescuePriceString by remember { mutableStateOf("") }
    var commissionString by remember { mutableStateOf("15.0") }
    var durationDaysString by remember { mutableStateOf("45") }
    var isPostingDropdownExpanded by remember { mutableStateOf(false) }
    var isPublishingOffer by remember { mutableStateOf(false) }

    // Selling / checkout dialog state
    var custodyToSell by remember { mutableStateOf<com.example.data.RescueCustody?>(null) }
    var quantityToSellString by remember { mutableStateOf("") }
    var selectedCustomerForRescueSale by remember { mutableStateOf<Customer?>(null) }
    var isCustomerDropdownExpanded by remember { mutableStateOf(false) }
    var claimToReceive by remember { mutableStateOf<RescueListing?>(null) }

    val currentDeviceId = viewModel.deviceId

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 960.dp)
                .align(Alignment.TopCenter)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
        // Compact workspace heading: keep the task navigation close to the top.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Rescue Marketplace",
                    style = CarefluxTheme.typography.screenTitle,
                    fontWeight = FontWeight.SemiBold,
                    color = CarefluxTheme.colors.primary
                )
            }
        }

        // Separate, equal-width tabs with deliberate horizontal breathing room.
        val sections = listOf(
            "Feed" to 0,
            "My Stock" to 1,
            "List Stock" to 2,
            "Network" to 3
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            sections.forEach { (label, section) ->
                val selected = selectedSection == section
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .heightIn(min = CarefluxTheme.spacing.minTouchTarget)
                        .clickable(
                            role = Role.Tab,
                            onClickLabel = label,
                            onClick = { selectedSection = section }
                        )
                        .testTag("rescue_tab_${section}"),
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) TealPrimary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        if (selected) 1.dp else 0.7.dp,
                        if (selected) TealPrimary.copy(alpha = 0.75f)
                        else MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)
                    )
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 2.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            label,
                            style = CarefluxTheme.typography.buttonLabel,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            color = if (selected) TealPrimary else MaterialTheme.colorScheme.onSurface,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                        )
                    }
                }
            }
        }


        when (selectedSection) {
            0 -> {
                val currentLga = viewModel.getPharmacyLga()
                val currentState = viewModel.getPharmacyState()
                val feedDeals = listings.filter {
                    it.ownerDeviceId != currentDeviceId &&
                        RescueEligibilityEngine.evaluate(it).eligible
                }
                val visibleFeedDeals = feedDeals
                    .filter { deal ->
                        RescueMatchingEngine.isVisible(
                            listing = deal,
                            currentLga = currentLga,
                            currentState = currentState,
                            medicationSales = medicationSales,
                            simulatedTimelineHour = simulatedTimelineHour
                        )
                    }
                    .sortedWith(
                        compareByDescending<RescueListing> {
                            RescueMatchingEngine.evaluate(
                                it,
                                currentLga,
                                currentState,
                                medicationSales
                            ).score
                        }.thenBy { it.expiryDate }
                    )

                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("rescue_feed_header"),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        RescueSectionHeader(
                            eyebrow = "",
                            title = "Find stock to rescue",
                            subtitle = ""
                        )
                        OutlinedButton(
                            onClick = { showBroadcasterDialog = true },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("proximity_broadcaster_fab"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.65f)),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp)
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Request stock", fontWeight = FontWeight.Medium, color = TealPrimary)
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("rescue_feed_reach_control")
                            .clickable(
                                role = Role.Button,
                                onClickLabel = if (isSimControlExpanded) "Collapse matching range" else "Choose matching range"
                            ) { isSimControlExpanded = !isSimControlExpanded },
                        color = Color.Transparent
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Spacer(modifier = Modifier.weight(1f))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        when (simulatedTimelineHour) {
                                            0 -> "Local"
                                            24 -> "Regional"
                                            else -> "All network"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TealPrimary,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Icon(
                                        if (isSimControlExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            if (isSimControlExpanded) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        "Start nearby, then widen the search to more pharmacies.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        listOf(0, 24, 48).forEach { hour ->
                                            val selected = simulatedTimelineHour == hour
                                            FilterChip(
                                                selected = selected,
                                                onClick = { simulatedTimelineHour = hour },
                                                label = {
                                                    Text(
                                                        when (hour) {
                                                            0 -> "Local"
                                                            24 -> "Regional"
                                                            else -> "All network"
                                                        },
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                    Text(
                                        "$currentLga, $currentState",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Available now", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                            if (visibleFeedDeals.isNotEmpty()) {
                                Text(
                                    "${visibleFeedDeals.size} opportunities",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (visibleFeedDeals.isNotEmpty()) {
                            Text(
                                "Matched to your network",
                                style = MaterialTheme.typography.labelSmall,
                                color = TealPrimary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    if (visibleFeedDeals.isEmpty()) {
                        RescueEmptyState(
                            modifier = Modifier.heightIn(min = 220.dp),
                            icon = Icons.Filled.SearchOff,
                            title = "Nothing to rescue yet",
                            message = "Try Regional or All network, or use Request stock above to contact partner pharmacies."
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 8.dp)
                        ) {
                            items(visibleFeedDeals) { deal ->
                                RescueOpportunityRow(
                                    deal = deal,
                                    currentLga = currentLga,
                                    currentState = currentState,
                                    medicationSales = medicationSales,
                                    onRescue = {
                                        viewModel.acceptRescueListing(deal) { _, msg ->
                                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            1 -> {
                val pendingClaims = listings.filter {
                    it.claimantUid == viewModel.getCurrentUserUid() && it.status == "Accepted" && it.quantity > 0
                }
                val custodyItems = rescueCustody.filter { it.quantityRemaining > 0 && it.status == "IN_CUSTODY" }

                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    RescueSectionHeader(
                        eyebrow = "",
                        title = "Rescued Stock",
                        subtitle = "",
                        actionLabel = "Find stock",
                        actionAsButton = true,
                        actionTestTag = "my_stock_find_stock",
                        onAction = { selectedSection = 0 }
                    )

                    if (pendingClaims.isEmpty() && custodyItems.isEmpty()) {
                        RescueEmptyState(
                            modifier = Modifier.heightIn(min = 220.dp),
                            icon = Icons.Filled.Inventory2,
                            title = "Your custody is empty",
                            message = "Claimed and received rescue stock will appear here.",
                            actionLabel = "Browse opportunities",
                            onAction = { selectedSection = 0 }
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 8.dp)
                        ) {
                            if (pendingClaims.isNotEmpty()) {
                                item {
                                    Text("AWAITING HANDOFF", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                items(pendingClaims) { claim ->
                                    RescueClaimRow(
                                        listing = claim,
                                        onReceive = {
                                            claimToReceive = claim
                                        }
                                    )
                                }
                            }
                            if (custodyItems.isNotEmpty()) {
                                item {
                                    Text("IN CUSTODY", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                items(custodyItems) { custody ->
                                    RescuedStockRow(
                                        item = custody,
                                        onSell = {
                                            custodyToSell = custody
                                            quantityToSellString = "1"
                                            selectedCustomerForRescueSale = null
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            2 -> {
                val currentOwnerUid = viewModel.getCurrentUserUid()
                val currentOwnerBranchId = viewModel.getActiveBranchId()
                fun availableBatchFor(item: InventoryItem) = inventoryBatches.firstOrNull { batch ->
                    batch.inventoryItemId == item.id &&
                        batch.branchId == currentOwnerBranchId &&
                        batch.batchNumber.trim() == item.batchNumber.trim() &&
                        batch.expiryDate == item.expiryDate &&
                        batch.status == com.example.data.BatchStatus.ACTIVE &&
                        batch.stockQuantity > 0 &&
                        batch.globalId.isNotBlank()
                }
                val eligibleInventory = inventory.filter { item ->
                    RescueEligibilityEngine.evaluateInventory(item).eligible &&
                        availableBatchFor(item) != null
                }
                val myOffers = listings.filter {
                    it.ownerUid == currentOwnerUid && it.branchId == currentOwnerBranchId
                }
                val selectedBatchForPost = selectedItemForPost?.let { selected -> availableBatchFor(selected) }
                var recoveryEvents by remember { mutableStateOf<Map<String, List<Map<String, Any>>>>(emptyMap()) }
                var settledSaleEvents by remember { mutableStateOf<Set<String>>(emptySet()) }
                var isRecoveryExpanded by remember { mutableStateOf(false) }

                LaunchedEffect(myOffers.map { it.firestoreId to it.status to it.quantity }) {
                    val events = mutableMapOf<String, List<Map<String, Any>>>()
                    val settled = mutableSetOf<String>()
                    myOffers.filter { it.status == "Sold" || it.profitShareAmount > 0.0 }.forEach { offer ->
                        viewModel.getRescueSaleEventsForListing(offer.firestoreId)
                            .onSuccess { rows ->
                                events[offer.firestoreId] = rows
                                rows.forEach { row ->
                                    val eventId = row["id"] as? String ?: ""
                                    if (eventId.isNotBlank()) {
                                        viewModel.getRescueSettlementAllocation(eventId)
                                            .onSuccess { allocation ->
                                                if (allocation != null) settled.add(eventId)
                                            }
                                    }
                                }
                            }
                    }
                    recoveryEvents = events
                    settledSaleEvents = settled
                }


                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Offer stock for rescue",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Medium
                        )
                        IconButton(
                            onClick = {
                                infoDialogContent = "About rescue offers" to
                                    "Choose an eligible physical batch, review the quantity, expiry and price, then publish the offer. Only the selected batch quantity can be listed."
                            },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(Icons.Filled.Info, contentDescription = "About rescue offers", tint = TealPrimary)
                        }
                    }

                    if (recoveryEvents.isNotEmpty()) {
                        val recoveryEventCount = recoveryEvents.values.sumOf { it.size }
                        val unsettledRecoveryCount = recoveryEvents.values.sumOf { events ->
                            events.count { event ->
                                val eventId = event["id"] as? String ?: ""
                                eventId.isNotBlank() && eventId !in settledSaleEvents
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Button) {
                                    isRecoveryExpanded = !isRecoveryExpanded
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Filled.AccountBalanceWallet, contentDescription = null)
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Recovery and settlement", fontWeight = FontWeight.Medium)
                                Text(
                                    if (unsettledRecoveryCount > 0)
                                        "$unsettledRecoveryCount sale(s) awaiting settlement"
                                    else
                                        "$recoveryEventCount sale event(s) recorded",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                if (isRecoveryExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = if (isRecoveryExpanded) "Collapse recovery details" else "Expand recovery details"
                            )
                        }
                        if (isRecoveryExpanded) {
                            RescueFormSection(
                                title = "Recovery",
                                helper = "Recorded sales can be settled once; settlement is tied to the immutable sale event."
                            ) {
                                recoveryEvents.entries.forEach { (listingId, events) ->
                                    events.forEach { event ->
                                        val eventId = event["id"] as? String ?: ""
                                        val quantity = (event["quantity"] as? Number)?.toInt() ?: 0
                                        val revenue = (event["saleRevenue"] as? Number)?.toDouble() ?: 0.0
                                        val share = (event["rescuerShare"] as? Number)?.toDouble() ?: 0.0
                                        val settled = eventId in settledSaleEvents
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    quantity.toString() + " units • " + formatRescuePrice(revenue),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium
                                                )
                                                Text(
                                                    if (settled) "Settled" else "Recovery due: " + formatRescuePrice(share),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = if (settled) MaterialTheme.colorScheme.onSurfaceVariant else TealPrimary
                                                )
                                            }
                                            if (!settled && eventId.isNotBlank()) {
                                                OutlinedButton(
                                                    onClick = {
                                                        viewModel.settleRescueSale(
                                                            listingId = listingId,
                                                            saleEventId = eventId,
                                                            settlementId = "SETTLEMENT_" + eventId
                                                        ) { ok, msg ->
                                                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                                            if (ok) settledSaleEvents = settledSaleEvents + eventId
                                                        }
                                                    },
                                                    modifier = Modifier.heightIn(min = 44.dp),
                                                    shape = RoundedCornerShape(9.dp)
                                                ) {
                                                    Text("Settle")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    RescueFormSection(
                        title = "1 of 3 · Select batch",
                        helper = "Choose eligible stock. Next, review the offer before listing it."
                    ) {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { isPostingDropdownExpanded = true },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (selectedItemForPost != null) TealPrimary.copy(alpha = 0.55f)
                                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.30f)
                                )
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        horizontalAlignment = Alignment.Start
                                    ) {
                                        Text(
                                            selectedItemForPost?.name ?: if (eligibleInventory.isEmpty()) "No eligible stock available" else "Select an inventory item",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            fontWeight = if (selectedItemForPost != null) FontWeight.Medium else FontWeight.Normal,
                                            color = if (selectedItemForPost != null) MaterialTheme.colorScheme.onSurface
                                            else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        selectedItemForPost?.let {
                                            Text(
                                                "Batch ${it.batchNumber} • ${selectedBatchForPost?.stockQuantity ?: 0} units",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                "Expires ${SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(it.expiryDate))} • ${it.brand}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Icon(Icons.Filled.ExpandMore, contentDescription = "Select inventory item")
                                }
                            }
                            DropdownMenu(
                                expanded = isPostingDropdownExpanded,
                                onDismissRequest = { isPostingDropdownExpanded = false }
                            ) {
                                eligibleInventory.forEach { invItem ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(invItem.name, fontWeight = FontWeight.Medium)
                                                Text(
                                                    "${availableBatchFor(invItem)?.stockQuantity ?: 0} units • ${invItem.brand}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    "Batch ${invItem.batchNumber} • Expires ${SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(invItem.expiryDate))}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        },
                                        onClick = {
                                            selectedItemForPost = invItem
                                            isPostingDropdownExpanded = false
                                            postQtyString = "1"
                                            rescuePriceString = (invItem.price * 0.7).toString()
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (selectedItemForPost != null) {
                        val maxQty = selectedBatchForPost?.stockQuantity ?: 0
                        val matches = viewModel.calculateRedistributionOpportunities(
                            selectedItemForPost!!.name,
                            selectedItemForPost!!.category
                        )

                        RescueFormSection(
                            title = "2 of 3 · Review offer",
                            helper = "Confirm quantity, rescue price and commercial terms before publishing."
                        ) {
                            OutlinedTextField(
                                value = postQtyString,
                                onValueChange = { postQtyString = it },
                                label = { Text("Quantity") },
                                supportingText = { Text("Available in this batch: ${maxQty} units.") },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                    imeAction = ImeAction.Next
                                ),
                                singleLine = true,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = rescuePriceString,
                                onValueChange = { rescuePriceString = it },
                                label = { Text("Rescue price per unit") },
                                supportingText = { Text("Suggested: 30% below current stock price") },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Decimal,
                                    imeAction = ImeAction.Next
                                ),
                                singleLine = true,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedTextField(
                                    value = commissionString,
                                    onValueChange = { commissionString = it },
                                    label = { Text("Rescuer share %") },
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Decimal,
                                        imeAction = ImeAction.Next
                                    ),
                                    singleLine = true,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = durationDaysString,
                                    onValueChange = { durationDaysString = it },
                                    label = { Text("Listing days") },
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                        imeAction = ImeAction.Done
                                    ),
                                    singleLine = true,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        RescueRoutingPreview(matches = matches)

                        Button(
                            onClick = {
                                val qtyVal = postQtyString.toIntOrNull() ?: 0
                                val priceVal = rescuePriceString.toDoubleOrNull() ?: 0.0
                                val commVal = commissionString.toDoubleOrNull()
                                val daysVal = durationDaysString.toIntOrNull()

                                if (commVal == null) {
                                    Toast.makeText(context, "Enter a valid rescuer share percentage.", Toast.LENGTH_LONG).show()
                                    return@Button
                                }
                                if (daysVal == null) {
                                    Toast.makeText(context, "Enter a valid listing duration in days.", Toast.LENGTH_LONG).show()
                                    return@Button
                                }

                                val inventoryEligibility = RescueEligibilityEngine.evaluateInventory(selectedItemForPost!!)
                                if (!inventoryEligibility.eligible) {
                                    Toast.makeText(context, "This batch is not currently eligible for Rescue.", Toast.LENGTH_LONG).show()
                                    return@Button
                                }
                                if (qtyVal <= 0 || qtyVal > maxQty) {
                                    Toast.makeText(context, "Invalid quantity offered.", Toast.LENGTH_LONG).show()
                                    return@Button
                                }
                                if (!priceVal.isFinite() || priceVal <= 0.0) {
                                    Toast.makeText(context, "Invalid rescue price.", Toast.LENGTH_LONG).show()
                                    return@Button
                                }
                                if (commVal !in 0.0..100.0) {
                                    Toast.makeText(context, "Rescuer share must be between 0 and 100%.", Toast.LENGTH_LONG).show()
                                    return@Button
                                }
                                if (daysVal <= 0) {
                                    Toast.makeText(context, "Listing duration must be greater than 0 days.", Toast.LENGTH_LONG).show()
                                    return@Button
                                }

                                val selectedBatchGlobalId = selectedBatchForPost?.globalId.orEmpty()
                                if (selectedBatchGlobalId.isBlank()) {
                                    Toast.makeText(context, "This physical batch has no global identity. Refresh inventory before listing it.", Toast.LENGTH_LONG).show()
                                    return@Button
                                }
                                val isDuplicate = listings.any {
                                    val samePhysicalBatch = it.inventoryBatchGlobalId.isNotBlank() &&
                                        it.inventoryBatchGlobalId == selectedBatchGlobalId
                                    val legacySameBatch = it.inventoryBatchGlobalId.isBlank() &&
                                        it.productName.equals(selectedItemForPost!!.name, ignoreCase = true) &&
                                        it.batchNumber.equals(selectedItemForPost!!.batchNumber, ignoreCase = true) &&
                                        it.ownerUid == currentOwnerUid &&
                                        it.branchId == currentOwnerBranchId
                                    (samePhysicalBatch || legacySameBatch) &&
                                        (it.status == "Available" || it.status == "Accepted")
                                }
                                if (isDuplicate) {
                                    Toast.makeText(
                                        context,
                                        "This product batch is already active in the rescue pool.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                    return@Button
                                }

                                isPublishingOffer = true
                                viewModel.createRescueListing(
                                    inv = selectedItemForPost!!,
                                    qty = qtyVal,
                                    price = priceVal,
                                    commPercentage = commVal,
                                    durationDays = daysVal
                                ) { success, message ->
                                    isPublishingOffer = false
                                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                                    if (success) {
                                        selectedItemForPost = null
                                        selectedSection = 0
                                    }
                                }
                            },
                            enabled = !isPublishingOffer,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = TealPrimary,
                                contentColor = Color.Black
                            )
                        ) {
                            if (isPublishingOffer) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.Black
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Publishing offer…", fontWeight = FontWeight.Medium)
                            } else {
                                Text("3 of 3 · Publish rescue offer", fontWeight = FontWeight.Medium)
                            }
                        }
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f),
                        modifier = Modifier.padding(vertical = 2.dp)
                    )

                    RescueSectionHeader(
                        eyebrow = "",
                        title = "Your rescue listings",
                        subtitle = ""
                    )

                    if (myOffers.isEmpty()) {
                        RescueEmptyState(
                            modifier = Modifier.fillMaxWidth(),
                            icon = Icons.Filled.Outbox,
                            title = "No offers yet",
                            message = "Select a batch above to create your first rescue offer."
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            myOffers.forEach { offer ->
                                RescueOfferRow(
                                    offer = offer,
                                    onRetract = {
                                        viewModel.retractRescueListing(offer) { _, message ->
                                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            3 -> {
                val allPharmacies = pharmaciesList
                val filteredPharmacies = remember(
                    allPharmacies,
                    networkSearchQuery,
                    networkFilterType,
                    networkFilterState
                ) {
                    allPharmacies.filter { ph ->
                        val matchesType = when (networkFilterType) {
                            "All" -> true
                            "Wholesalers" -> ph.category.contains("Wholesaler", ignoreCase = true)
                            "Retailers" -> ph.category.contains("Retailer", ignoreCase = true) ||
                                ph.category.contains("Node", ignoreCase = true)
                            else -> true
                        }
                        val matchesState = networkFilterState == "All" ||
                            ph.state.equals(networkFilterState, ignoreCase = true)
                        val matchesSearch = networkSearchQuery.isBlank() ||
                            ph.name.contains(networkSearchQuery, ignoreCase = true) ||
                            ph.address.contains(networkSearchQuery, ignoreCase = true) ||
                            ph.lga.contains(networkSearchQuery, ignoreCase = true) ||
                            ph.phone.contains(networkSearchQuery)
                        matchesType && matchesState && matchesSearch
                    }
                }
                val dynamicStates = remember(pharmaciesList) {
                    val defaultStates = listOf(
                        "Lagos", "Abuja", "Rivers", "Enugu",
                        "Anambra", "Cross River", "Imo", "Akwa Ibom"
                    )
                    val actualStates = pharmaciesList.map { it.state.trim() }.filter { it.isNotBlank() }
                    listOf("All") + (defaultStates + actualStates)
                        .distinct()
                        .sortedBy { it.lowercase() }
                }

                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Find a pharmacy node",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Medium
                        )
                        IconButton(
                            onClick = {
                                infoDialogContent = "About the network" to
                                    "Search pharmacy partners by name, location or phone. Filter by partner type or state, then use the available contact actions to coordinate sourcing, rescue and handoff."
                            },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(Icons.Filled.Info, contentDescription = "About the pharmacy network", tint = TealPrimary)
                        }
                        TextButton(
                            onClick = { showAddContactDialog = true },
                            modifier = Modifier.heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                        ) { Text("Add contact", color = TealPrimary, fontWeight = FontWeight.Medium) }
                    }

                    OutlinedTextField(
                        value = networkSearchQuery,
                        onValueChange = { networkSearchQuery = it },
                        placeholder = { Text("Search pharmacy, LGA, address or phone", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        trailingIcon = {
                            if (networkSearchQuery.isNotEmpty()) {
                                IconButton(onClick = { networkSearchQuery = "" }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Clear search")
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    )

                    // Keep partner type visible and make the complete state list discoverable
                    // without requiring the pharmacist to horizontally hunt for a chip.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf("All", "Wholesalers", "Retailers").forEach { type ->
                                FilterChip(
                                    selected = networkFilterType == type,
                                    onClick = { networkFilterType = type },
                                    label = { Text(type, maxLines = 1) }
                                )
                            }
                        }
                        Box {
                            FilterChip(
                                selected = networkFilterState != "All",
                                onClick = { isNetworkStateMenuExpanded = true },
                                label = {
                                    Text(
                                        if (networkFilterState == "All") "All states"
                                        else networkFilterState,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                trailingIcon = {
                                    Icon(
                                        if (isNetworkStateMenuExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            )
                            DropdownMenu(
                                expanded = isNetworkStateMenuExpanded,
                                onDismissRequest = { isNetworkStateMenuExpanded = false }
                            ) {
                                dynamicStates.forEach { stateName ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(if (stateName == "All") "All states" else stateName)
                                        },
                                        onClick = {
                                            networkFilterState = stateName
                                            isNetworkStateMenuExpanded = false
                                        },
                                        leadingIcon = {
                                            if (networkFilterState == stateName) {
                                                Icon(Icons.Filled.Check, contentDescription = null)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Network directory", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                            Text(
                                "${filteredPharmacies.size} of ${allPharmacies.size} nodes",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                    }

                    if (filteredPharmacies.isEmpty()) {
                        RescueEmptyState(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Filled.Storefront,
                            title = "No nodes found",
                            message = "Try a different search term, state or partner type."
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(bottom = 8.dp)
                        ) {
                            items(filteredPharmacies) { ph ->
                                RescueNetworkRow(
                                    pharmacy = ph,
                                    context = context,
                                    onEdit = { contactToEdit = ph },
                                    onDelete = { contactToDelete = ph }
                                )
                            }
                        }
                    }
                }
            }
        }

                    // MODAL DIALOG CONTAINER FOR PROXIMITY BROADCASTER
                    if (showBroadcasterDialog) {
                        Dialog(
                            onDismissRequest = { showBroadcasterDialog = false },
                            properties = DialogProperties(usePlatformDefaultWidth = false)
                        ) {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth(0.95f)
                                    .fillMaxHeight(0.92f)
                                    .padding(16.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (AppThemeManager.isDark) Color(0xFF1E293B) else Color.White
                                ),
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.2f))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    // Header
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Hub,
                                                contentDescription = null,
                                                tint = TealPrimary,
                                                modifier = Modifier.size(22.dp)
                                            )
                                            Column {
                                                Text(
                                                    text = "LGA Proximity Stock Broadcaster",
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    color = if (AppThemeManager.isDark) Color.White else Color(0xFF0F172A)
                                                )
                                                Text(
                                                    text = "Query & route inquiries outward by proximity tiers",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = SlateTextMedium
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = { showBroadcasterDialog = false },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "Close",
                                                tint = SlateTextMedium,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }

                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))

                                    // Content Scroll State
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .verticalScroll(rememberScrollState()),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Text(
                                            text = "Enter requested medication and customer delivery address below. The system automatically partitions and ranks cooperative network nodes into Proximity Escalation Tiers.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = SlateTextMedium,
                                            lineHeight = 15.sp
                                        )

                                        // 1. INPUT FIELDS (Proper spacing, responsive layout, no hardcoded heights)
                                        OutlinedTextField(
                                            value = broadcastProduct,
                                            onValueChange = { broadcastProduct = it },
                                            label = { Text("Product Requested") },
                                            placeholder = { Text("e.g., Maxi Vision Eye Supplements") },
                                            singleLine = true,
                                            shape = RoundedCornerShape(8.dp),
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedBorderColor = TealPrimary,
                                                unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                                            ),
                                            modifier = Modifier.fillMaxWidth()
                                        )

                                        OutlinedTextField(
                                            value = broadcastAddress,
                                            onValueChange = { broadcastAddress = it },
                                            label = { Text("Customer Delivery Address") },
                                            placeholder = { Text("e.g., Road 1 Ikeja") },
                                            singleLine = true,
                                            shape = RoundedCornerShape(8.dp),
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedBorderColor = TealPrimary,
                                                unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                                            ),
                                            modifier = Modifier.fillMaxWidth()
                                        )

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedTextField(
                                                value = broadcastLga,
                                                onValueChange = { broadcastLga = it },
                                                label = { Text("Target LGA") },
                                                placeholder = { Text("e.g., Ikeja") },
                                                singleLine = true,
                                                shape = RoundedCornerShape(8.dp),
                                                colors = OutlinedTextFieldDefaults.colors(
                                                    focusedBorderColor = TealPrimary,
                                                    unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                                                ),
                                                modifier = Modifier.weight(1f)
                                            )

                                            OutlinedTextField(
                                                value = broadcastState,
                                                onValueChange = { broadcastState = it },
                                                label = { Text("Target State") },
                                                placeholder = { Text("e.g., Lagos") },
                                                singleLine = true,
                                                shape = RoundedCornerShape(8.dp),
                                                colors = OutlinedTextFieldDefaults.colors(
                                                    focusedBorderColor = TealPrimary,
                                                    unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                                                ),
                                                modifier = Modifier.weight(1f)
                                            )
                                        }

                                        Spacer(modifier = Modifier.height(4.dp))

                                        // Proximity Escalation Tiers Computation
                                        val tier1Local = remember(pharmaciesList, broadcastState, broadcastLga) {
                                            pharmaciesList.filter { 
                                                it.state.trim().equals(broadcastState.trim(), ignoreCase = true) && 
                                                it.lga.trim().equals(broadcastLga.trim(), ignoreCase = true)
                                            }
                                        }
                                        val tier2State = remember(pharmaciesList, broadcastState, broadcastLga) {
                                            pharmaciesList.filter { 
                                                it.state.trim().equals(broadcastState.trim(), ignoreCase = true) && 
                                                !it.lga.trim().equals(broadcastLga.trim(), ignoreCase = true)
                                            }
                                        }
                                        val tier3National = remember(pharmaciesList, broadcastState) {
                                            pharmaciesList.filter { 
                                                !it.state.trim().equals(broadcastState.trim(), ignoreCase = true)
                                            }
                                        }

                                        Text(
                                            text = "PROXIMITY ESCALATION TIERS",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = TealPrimary
                                        )

                                        var selectedTierTab by remember { mutableStateOf(1) } // 1 = Local, 2 = State, 3 = National

                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(TealBackground, RoundedCornerShape(6.dp))
                                                .padding(2.dp),
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            listOf(
                                                Triple(1, "Tier 1: Local LGA (${tier1Local.size})", TealPrimary),
                                                Triple(2, "Tier 2: State (${tier2State.size})", Color(0xFFFF9800)),
                                                Triple(3, "Tier 3: National (${tier3National.size})", Color.LightGray)
                                            ).forEach { (tierNum, label, accentColor) ->
                                                val isSelected = selectedTierTab == tierNum
                                                Box(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .clip(RoundedCornerShape(4.dp))
                                                        .background(if (isSelected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                                                        .clickable { selectedTierTab = tierNum }
                                                        .padding(vertical = 8.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = label,
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        color = if (isSelected) accentColor else SlateTextMedium
                                                    )
                                                }
                                            }
                                        }

                                        val activeTierNodes = when (selectedTierTab) {
                                            1 -> tier1Local
                                            2 -> tier2State
                                            else -> tier3National
                                        }

                                        if (activeTierNodes.isEmpty()) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(20.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = "No cooperative nodes registered in this proximity tier.",
                                                    fontSize = 11.sp,
                                                    color = SlateTextMedium
                                                )
                                            }
                                        } else {
                                            Column(
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                activeTierNodes.forEach { ph ->
                                                    val responseStatus = broadcastResponses[ph.phone] ?: "Pending"
                                                    val cardBorderColor = when (responseStatus) {
                                                        "Yes" -> Color(0xFF4CAF50)
                                                        "No" -> Color(0xFFF44336).copy(alpha = 0.4f)
                                                        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.1f)
                                                    }
                                                    val cardBg = when (responseStatus) {
                                                        "Yes" -> Color(0xFF4CAF50).copy(alpha = 0.08f)
                                                        "No" -> Color(0xFFF44336).copy(alpha = 0.02f)
                                                        else -> if (AppThemeManager.isDark) Color(0xFF334155) else Color(0xFFF1F5F9)
                                                    }

                                                    Card(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        shape = RoundedCornerShape(8.dp),
                                                        colors = CardDefaults.cardColors(containerColor = cardBg),
                                                        border = BorderStroke(1.dp, cardBorderColor)
                                                    ) {
                                                        Column(
                                                            modifier = Modifier.padding(8.dp),
                                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                                        ) {
                                                            Row(
                                                                modifier = Modifier.fillMaxWidth(),
                                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                                verticalAlignment = Alignment.CenterVertically
                                                            ) {
                                                                Column(modifier = Modifier.weight(1f)) {
                                                                    Row(
                                                                        verticalAlignment = Alignment.CenterVertically,
                                                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                                    ) {
                                                                        Text(
                                                                            text = ph.name,
                                                                            fontSize = 12.sp,
                                                                            fontWeight = FontWeight.Medium,
                                                                            color = if (AppThemeManager.isDark) Color.White else Color(0xFF0F172A)
                                                                        )
                                                                        if (responseStatus == "Yes") {
                                                                            Surface(
                                                                                color = Color(0xFF4CAF50).copy(alpha = 0.15f),
                                                                                shape = RoundedCornerShape(4.dp)
                                                                            ) {
                                                                                Text(
                                                                                    text = "STOCK CONFIRMED",
                                                                                    fontSize = 8.sp,
                                                                                    fontWeight = FontWeight.Medium,
                                                                                    color = Color(0xFF4CAF50),
                                                                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                                                                )
                                                                            }
                                                                        }
                                                                    }
                                                                    Text(
                                                                        text = "${ph.lga}, ${ph.state} • ${ph.phone}",
                                                                        fontSize = 10.sp,
                                                                        color = SlateTextMedium
                                                                    )
                                                                }

                                                                IconButton(
                                                                    onClick = {
                                                                        try {
                                                                            val rawPhone = ph.phone.replace(" ", "").replace("-", "").replace("(", "").replace(")", "")
                                                                            val cleanPhone = if (rawPhone.startsWith("0")) {
                                                                                "234" + rawPhone.substring(1)
                                                                            } else if (rawPhone.startsWith("+")) {
                                                                                rawPhone.substring(1)
                                                                            } else {
                                                                                rawPhone
                                                                            }
                                                                            val textMessage = "Hello ${ph.name}! Do you have *${broadcastProduct}* in stock? We have a client at *${broadcastAddress}* asking for it. Please reply YES or NO. Thank you!"
                                                                            val encodedText = java.net.URLEncoder.encode(textMessage, "UTF-8")
                                                                            val intent = android.content.Intent(
                                                                                android.content.Intent.ACTION_VIEW,
                                                                                android.net.Uri.parse("https://api.whatsapp.com/send?phone=$cleanPhone&text=$encodedText")
                                                                            )
                                                                            context.startActivity(intent)
                                                                        } catch (e: Exception) {
                                                                            Toast.makeText(context, "Could not open WhatsApp.", Toast.LENGTH_SHORT).show()
                                                                        }
                                                                    },
                                                                    modifier = Modifier.size(28.dp)
                                                                ) {
                                                                    Icon(
                                                                        imageVector = Icons.Filled.Chat,
                                                                        contentDescription = "WhatsApp Query",
                                                                        tint = Color(0xFF25D366),
                                                                        modifier = Modifier.size(16.dp)
                                                                    )
                                                                }
                                                            }

                                                            // Response Status Selector
                                                            Row(
                                                                modifier = Modifier.fillMaxWidth(),
                                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                                verticalAlignment = Alignment.CenterVertically
                                                            ) {
                                                                Text(text = "Response Status:", fontSize = 9.sp, color = SlateTextMedium)
                                                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                                    listOf(
                                                                        "Pending" to Color.Gray,
                                                                        "Yes" to Color(0xFF4CAF50),
                                                                        "No" to Color(0xFFF44336)
                                                                    ).forEach { (status, color) ->
                                                                        val isCurrent = responseStatus == status
                                                                        Surface(
                                                                            color = if (isCurrent) color.copy(alpha = 0.2f) else Color.Transparent,
                                                                            border = BorderStroke(1.dp, if (isCurrent) color else MaterialTheme.colorScheme.outline.copy(alpha = 0.1f)),
                                                                            shape = RoundedCornerShape(4.dp),
                                                                            modifier = Modifier
                                                                                .clickable {
                                                                                    val updatedResponses = broadcastResponses.toMutableMap()
                                                                                    updatedResponses[ph.phone] = status
                                                                                    broadcastResponses = updatedResponses
                                                                                }
                                                                        ) {
                                                                            Text(
                                                                                text = status,
                                                                                fontSize = 8.sp,
                                                                                fontWeight = FontWeight.Medium,
                                                                                color = if (isCurrent) color else SlateTextMedium,
                                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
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

                                        Spacer(modifier = Modifier.height(4.dp))

                                        // Strategy recommendation text
                                        Card(
                                            colors = CardDefaults.cardColors(containerColor = TealBackground),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(8.dp),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(Icons.Filled.Lightbulb, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(14.dp))
                                                Text(
                                                    text = "ESCALATION TIP: Open chats for Tier 1 first. If all reply NO or fail to reply in 5 mins, select Tier 2 tab above to query other Lagos State nodes, followed by Tier 3.",
                                                    fontSize = 8.sp,
                                                    lineHeight = 10.sp,
                                                    color = SlateTextMedium,
                                                    modifier = Modifier.weight(1f)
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

    // Checkout / Sell rescued stock dialog
    if (custodyToSell != null) {
        val activeCustody = custodyToSell!!
        val maxAvailable = activeCustody.quantityRemaining

        AlertDialog(
            onDismissRequest = { custodyToSell = null },
            title = { Text("Record Rescue Sale", fontWeight = FontWeight.Medium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("Liquidation Product: ${activeCustody.productName}")
                    Text("Available custody: $maxAvailable units")

                    OutlinedTextField(
                        value = quantityToSellString,
                        onValueChange = { quantityToSellString = it },
                        label = { Text("Quantity Sold") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Customer demographic mapping dropdown
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { isCustomerDropdownExpanded = true },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(selectedCustomerForRescueSale?.name ?: "Assign Customer (Demographics)")
                                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                            }
                        }
                        DropdownMenu(
                            expanded = isCustomerDropdownExpanded,
                            onDismissRequest = { isCustomerDropdownExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Walk-in Guest Patient") },
                                onClick = {
                                    selectedCustomerForRescueSale = null
                                    isCustomerDropdownExpanded = false
                                }
                            )
                            customers.forEach { cust ->
                                DropdownMenuItem(
                                    text = { Text("${cust.name} — ${cust.gender} (${cust.age} yrs)") },
                                    onClick = {
                                        selectedCustomerForRescueSale = cust
                                        isCustomerDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    // Profit Splits Details
                    val qtyInput = quantityToSellString.toIntOrNull() ?: 1
                    val actualQty = qtyInput.coerceIn(1, maxAvailable)
                    val rev = activeCustody.rescueSaleUnitPrice * actualQty
                    val resCo = rev * (activeCustody.rescueCommissionPercentage / 100.0)
                    val ownRe = rev - resCo

                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Total Revenue: ${formatRescuePrice(rev)}", fontWeight = FontWeight.Medium)
                            Text("Your Commission: ${formatRescuePrice(resCo)} (${activeCustody.rescueCommissionPercentage}%)")
                            Text("Owner Remittance Split: ${formatRescuePrice(ownRe)}")
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val qtySold = quantityToSellString.toIntOrNull() ?: 0
                        if (qtySold <= 0 || qtySold > maxAvailable) {
                            Toast.makeText(context, "Invalid quantity value input.", Toast.LENGTH_LONG).show()
                            return@Button
                        }
                        activeCustody?.let { custody ->
                            viewModel.sellRescueCustody(
                                custody = custody,
                                qtyToSell = qtySold,
                                customer = selectedCustomerForRescueSale
                            ) { success, msg ->
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                if (success) {
                                    custodyToSell = null
                                }
                            }
                        } ?: Toast.makeText(context, "Rescue custody is no longer available.", Toast.LENGTH_LONG).show()
                    },
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = TealPrimary, contentColor = Color.Black)
                ) {
                    Text("Complete Rescue Sale", fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(onClick = { custodyToSell = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    claimToReceive?.let { claim ->
        AlertDialog(
            onDismissRequest = { claimToReceive = null },
            title = { Text("Confirm physical receipt") },
            text = {
                Text("Confirm that ${claim.quantity} units of ${claim.productName} (batch ${claim.batchNumber}) have physically arrived and been checked before adding them to saleable custody.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.receiveRescueStock(claim) { success, msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            if (success) {
                                claimToReceive = null
                            }
                        }
                    }
                ) { Text("Confirm receipt") }
            },
            dismissButton = {
                TextButton(onClick = { claimToReceive = null }) { Text("Not received yet") }
            }
        )
    }

    LaunchedEffect(infoDialogContent) {
        if (infoDialogContent != null) {
            delay(5_000)
            infoDialogContent = null
        }
    }

    infoDialogContent?.let { (title, message) ->
        AlertDialog(
            onDismissRequest = { infoDialogContent = null },
            title = { Text(title) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { infoDialogContent = null }) { Text("Got it") }
            }
        )
    }

    if (showAddContactDialog) {
        var nameInput by remember { mutableStateOf("") }
        var phoneInput by remember { mutableStateOf("") }
        var addressInput by remember { mutableStateOf("") }
        var categoryInput by remember { mutableStateOf("Independent Retailer") } // "Independent Wholesaler", "Independent Retailer", or "Medplus Chain Node"
        var stateInput by remember { mutableStateOf("Lagos") }
        var lgaInput by remember { mutableStateOf("") }
        var isCategoryDropdownExpanded by remember { mutableStateOf(false) }
        var isStateDropdownExpanded by remember { mutableStateOf(false) }

        val defaultStates = listOf("Lagos", "Abuja", "Rivers", "Enugu", "Anambra", "Cross River", "Imo", "Akwa Ibom")
        var isCustomState by remember { mutableStateOf(false) }
        var customStateInput by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showAddContactDialog = false },
            title = { Text("Add Cooperative Node Contact", fontWeight = FontWeight.Medium) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = { Text("Node Name") },
                        placeholder = { Text("e.g., St. Catherine Pharmacy") },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("add_contact_name_input")
                    )

                    OutlinedTextField(
                        value = phoneInput,
                        onValueChange = { phoneInput = it },
                        label = { Text("Phone Number") },
                        placeholder = { Text("e.g., 0803 123 4567") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("add_contact_phone_input")
                    )

                    OutlinedTextField(
                        value = addressInput,
                        onValueChange = { addressInput = it },
                        label = { Text("Full Address") },
                        placeholder = { Text("e.g., 12 Townhall Street, Ikeja") },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("add_contact_address_input")
                    )

                    // Category Selector Dropdown
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text("Category", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
                        Spacer(modifier = Modifier.height(4.dp))
                        Box(modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { isCategoryDropdownExpanded = true },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(categoryInput)
                                    Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                                }
                            }
                            DropdownMenu(
                                expanded = isCategoryDropdownExpanded,
                                onDismissRequest = { isCategoryDropdownExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Independent Wholesaler") },
                                    onClick = {
                                        categoryInput = "Independent Wholesaler"
                                        isCategoryDropdownExpanded = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Independent Retailer") },
                                    onClick = {
                                        categoryInput = "Independent Retailer"
                                        isCategoryDropdownExpanded = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Medplus Chain Node") },
                                    onClick = {
                                        categoryInput = "Medplus Chain Node"
                                        isCategoryDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    // State Selector Dropdown
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text("State", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
                        Spacer(modifier = Modifier.height(4.dp))
                        Box(modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { isStateDropdownExpanded = true },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(if (isCustomState) "Other (Custom State)..." else stateInput)
                                    Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                                }
                            }
                            DropdownMenu(
                                expanded = isStateDropdownExpanded,
                                onDismissRequest = { isStateDropdownExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Other (Custom State)...") },
                                    onClick = {
                                        isCustomState = true
                                        isStateDropdownExpanded = false
                                    }
                                )
                                defaultStates.forEach { stateName ->
                                    DropdownMenuItem(
                                        text = { Text(stateName) },
                                        onClick = {
                                            stateInput = stateName
                                            isCustomState = false
                                            isStateDropdownExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (isCustomState) {
                        OutlinedTextField(
                            value = customStateInput,
                            onValueChange = { customStateInput = it },
                            label = { Text("Custom State Name") },
                            placeholder = { Text("e.g., Oyo") },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().testTag("add_contact_custom_state_input")
                        )
                    }

                    OutlinedTextField(
                        value = lgaInput,
                        onValueChange = { lgaInput = it },
                        label = { Text("Local Government Area (LGA)") },
                        placeholder = { Text("e.g., Ikeja") },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("add_contact_lga_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val finalState = if (isCustomState) customStateInput.trim() else stateInput
                        if (nameInput.isBlank() || phoneInput.isBlank() || addressInput.isBlank() || lgaInput.isBlank() || finalState.isBlank()) {
                            Toast.makeText(context, "Please fill in all fields.", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        
                        val newContact = VerifiedPharmacy(
                            name = nameInput.trim(),
                            phone = phoneInput.trim(),
                            address = addressInput.trim(),
                            category = categoryInput,
                            state = finalState,
                            lga = lgaInput.trim()
                        )

                        // Save using local helper
                        val updatedList = pharmaciesList + newContact
                        try {
                            val json = Json.encodeToString(updatedList)
                            sharedPrefs.edit().putString("all_pharmacies_v2", json).apply()
                            pharmaciesJson = json
                            Toast.makeText(context, "Node added to network directory!", Toast.LENGTH_SHORT).show()
                            showAddContactDialog = false
                        } catch(e: Exception) {
                            Toast.makeText(context, "Error saving contact: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    },
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = TealPrimary, contentColor = Color.Black),
                    modifier = Modifier.testTag("add_contact_confirm_button")
                ) {
                    Text("Add Node", fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showAddContactDialog = false },
                    modifier = Modifier.testTag("add_contact_cancel_button")
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    if (contactToEdit != null) {
        val original = contactToEdit!!
        var nameInput by remember { mutableStateOf(original.name) }
        var phoneInput by remember { mutableStateOf(original.phone) }
        var addressInput by remember { mutableStateOf(original.address) }
        var categoryInput by remember { mutableStateOf(original.category) }
        var stateInput by remember { mutableStateOf(original.state) }
        var lgaInput by remember { mutableStateOf(original.lga) }
        var isCategoryDropdownExpanded by remember { mutableStateOf(false) }
        var isStateDropdownExpanded by remember { mutableStateOf(false) }

        val defaultStates = listOf("Lagos", "Abuja", "Rivers", "Enugu", "Anambra", "Cross River", "Imo", "Akwa Ibom")
        var isCustomState by remember { mutableStateOf(!defaultStates.contains(original.state)) }
        var customStateInput by remember { mutableStateOf(if (!defaultStates.contains(original.state)) original.state else "") }

        AlertDialog(
            onDismissRequest = { contactToEdit = null },
            title = { Text("Edit Cooperative Node Contact", fontWeight = FontWeight.Medium) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = { Text("Node Name") },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("edit_contact_name_input")
                    )

                    OutlinedTextField(
                        value = phoneInput,
                        onValueChange = { phoneInput = it },
                        label = { Text("Phone Number") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("edit_contact_phone_input")
                    )

                    OutlinedTextField(
                        value = addressInput,
                        onValueChange = { addressInput = it },
                        label = { Text("Full Address") },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("edit_contact_address_input")
                    )

                    // Category Selector Dropdown
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text("Category", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
                        Spacer(modifier = Modifier.height(4.dp))
                        Box(modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { isCategoryDropdownExpanded = true },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(categoryInput)
                                    Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                                }
                            }
                            DropdownMenu(
                                expanded = isCategoryDropdownExpanded,
                                onDismissRequest = { isCategoryDropdownExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Independent Wholesaler") },
                                    onClick = {
                                        categoryInput = "Independent Wholesaler"
                                        isCategoryDropdownExpanded = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Independent Retailer") },
                                    onClick = {
                                        categoryInput = "Independent Retailer"
                                        isCategoryDropdownExpanded = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Medplus Chain Node") },
                                    onClick = {
                                        categoryInput = "Medplus Chain Node"
                                        isCategoryDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    // State Selector Dropdown
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text("State", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
                        Spacer(modifier = Modifier.height(4.dp))
                        Box(modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { isStateDropdownExpanded = true },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(if (isCustomState) "Other (Custom State)..." else stateInput)
                                    Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                                }
                            }
                            DropdownMenu(
                                expanded = isStateDropdownExpanded,
                                onDismissRequest = { isStateDropdownExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Other (Custom State)...") },
                                    onClick = {
                                        isCustomState = true
                                        isStateDropdownExpanded = false
                                    }
                                )
                                defaultStates.forEach { stateName ->
                                    DropdownMenuItem(
                                        text = { Text(stateName) },
                                        onClick = {
                                            stateInput = stateName
                                            isCustomState = false
                                            isStateDropdownExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (isCustomState) {
                        OutlinedTextField(
                            value = customStateInput,
                            onValueChange = { customStateInput = it },
                            label = { Text("Custom State Name") },
                            placeholder = { Text("e.g., Oyo") },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().testTag("edit_contact_custom_state_input")
                        )
                    }

                    OutlinedTextField(
                        value = lgaInput,
                        onValueChange = { lgaInput = it },
                        label = { Text("Local Government Area (LGA)") },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("edit_contact_lga_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val finalState = if (isCustomState) customStateInput.trim() else stateInput
                        if (nameInput.isBlank() || phoneInput.isBlank() || addressInput.isBlank() || lgaInput.isBlank() || finalState.isBlank()) {
                            Toast.makeText(context, "Please fill in all fields.", Toast.LENGTH_SHORT).show()
                            return@Button
                        }

                        val editedContact = VerifiedPharmacy(
                            name = nameInput.trim(),
                            phone = phoneInput.trim(),
                            address = addressInput.trim(),
                            category = categoryInput,
                            state = finalState,
                            lga = lgaInput.trim()
                        )

                        val updatedList = pharmaciesList.map {
                            if (it.name == original.name && it.phone == original.phone) {
                                editedContact
                            } else {
                                it
                            }
                        }
                        try {
                            val json = Json.encodeToString(updatedList)
                            sharedPrefs.edit().putString("all_pharmacies_v2", json).apply()
                            pharmaciesJson = json
                            Toast.makeText(context, "Node updated successfully!", Toast.LENGTH_SHORT).show()
                            contactToEdit = null
                        } catch(e: Exception) {
                            Toast.makeText(context, "Error saving changes: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    },
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = TealPrimary, contentColor = Color.Black),
                    modifier = Modifier.testTag("edit_contact_confirm_button")
                ) {
                    Text("Save Changes", fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { contactToEdit = null },
                    modifier = Modifier.testTag("edit_contact_cancel_button")
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    if (contactToDelete != null) {
        val target = contactToDelete!!
        AlertDialog(
            onDismissRequest = { contactToDelete = null },
            title = { Text("Delete Network Entry?", fontWeight = FontWeight.Medium) },
            text = { Text("Are you sure you want to remove ${target.name} from the directory? This action cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = {
                        val updatedList = pharmaciesList.filterNot { it.name == target.name && it.phone == target.phone }
                        try {
                            val json = Json.encodeToString(updatedList)
                            sharedPrefs.edit().putString("all_pharmacies_v2", json).apply()
                            pharmaciesJson = json
                            Toast.makeText(context, "Node removed from directory.", Toast.LENGTH_SHORT).show()
                            contactToDelete = null
                        } catch(e: Exception) {
                            Toast.makeText(context, "Error deleting: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = Color.White),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.testTag("delete_contact_confirm_button")
                ) {
                    Text("Delete", fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { contactToDelete = null },
                    modifier = Modifier.testTag("delete_contact_cancel_button")
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}



@Composable
private fun RescueOverviewStrip(
    opportunities: Int,
    custody: Int,
    nearExpiry: Int
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        RescueOverviewMetric(
            modifier = Modifier.weight(1f),
            value = opportunities.toString(),
            label = "Opportunities",
            icon = Icons.Filled.Search
        )
        RescueOverviewMetric(
            modifier = Modifier.weight(1f),
            value = custody.toString(),
            label = "In custody",
            icon = Icons.Filled.Inventory2
        )
        RescueOverviewMetric(
            modifier = Modifier.weight(1f),
            value = nearExpiry.toString(),
            label = "Near expiry",
            icon = Icons.Filled.Schedule
        )
    }
}

@Composable
private fun RescueOverviewMetric(
    modifier: Modifier,
    value: String,
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.09f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = TealPrimary,
                modifier = Modifier.size(18.dp)
            )
            Column {
                Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun RescueSectionHeader(
    eyebrow: String,
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    actionTestTag: String? = null,
    actionAsButton: Boolean = false,
    onAction: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (eyebrow.isNotBlank()) {
                Text(eyebrow, style = MaterialTheme.typography.labelSmall, color = TealPrimary, fontWeight = FontWeight.Medium, letterSpacing = 0.7.sp)
            }
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Medium, maxLines = 2)
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 16.sp)
            }
        }
        if (actionLabel != null && onAction != null) {
            if (actionAsButton) {
                OutlinedButton(
                    onClick = onAction,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .then(if (actionTestTag != null) Modifier.testTag(actionTestTag) else Modifier),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.7f)),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(actionLabel, fontWeight = FontWeight.Medium, color = TealPrimary)
                }
            } else {
                TextButton(
                    onClick = onAction,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .then(if (actionTestTag != null) Modifier.testTag(actionTestTag) else Modifier),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Text(actionLabel, fontWeight = FontWeight.Medium, color = TealPrimary)
                }
            }
        }
    }
}

@Composable
private fun RescueEmptyState(
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.10f))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f))
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                lineHeight = 17.sp,
                modifier = Modifier.widthIn(max = 440.dp)
            )
            if (actionLabel != null && onAction != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Button(
                    onClick = onAction,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(9.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = TealPrimary, contentColor = Color.Black)
                ) {
                    Text(actionLabel, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun RescueFormSection(
    title: String,
    helper: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
            Text(helper, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        content()
    }
}

@Composable
private fun RescueOpportunityRow(
    deal: RescueListing,
    currentLga: String,
    currentState: String,
    medicationSales: List<com.example.data.MedicationSale>,
    onRescue: () -> Unit
) {
    val daysRemaining = if (deal.expiryDate > 0L) {
        ((deal.expiryDate - System.currentTimeMillis()) / (1000 * 60 * 60 * 24)).toInt()
    } else null
    val salesQty = medicationSales.asSequence()
        .filter { it.productName.equals(deal.productName, ignoreCase = true) }
        .sumOf { it.quantitySold }
    val isLocal = deal.ownerLga.isNotBlank() && deal.ownerLga.equals(currentLga, ignoreCase = true)
    val isStateMatch = deal.ownerState.isNotBlank() && deal.ownerState.equals(currentState, ignoreCase = true)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(11.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.11f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(deal.productName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "Batch " + deal.batchNumber.ifBlank { "—" } + " • " + deal.quantity + " units",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(formatRescuePrice(deal.sellingPrice), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, color = TealPrimary)
                    Text("per unit", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    when {
                        daysRemaining == null -> "Expiry date not set"
                        daysRemaining <= 0 -> "Expired"
                        daysRemaining == 1 -> "1 day left"
                        else -> daysRemaining.toString() + " days left"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (daysRemaining != null && daysRemaining <= 15) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium
                )
                when {
                    isLocal -> Text("Same LGA", style = MaterialTheme.typography.labelMedium, color = TealPrimary, fontWeight = FontWeight.Medium)
                    isStateMatch -> Text("Same state", style = MaterialTheme.typography.labelMedium, color = TealPrimary, fontWeight = FontWeight.Medium)
                    salesQty > 0 -> Text("Demand signal", style = MaterialTheme.typography.labelMedium, color = TealPrimary, fontWeight = FontWeight.Medium)
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    deal.ownerDeviceModel.ifBlank { "Network pharmacy" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 10.dp)
                )
                Button(
                    onClick = onRescue,
                    modifier = Modifier.heightIn(min = 44.dp),
                    shape = RoundedCornerShape(9.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = TealPrimary, contentColor = Color.Black),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text("Rescue", fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun RescueClaimRow(listing: RescueListing, onReceive: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(11.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.11f))
    ) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(listing.productName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Text("${listing.quantity} units • batch ${listing.batchNumber}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Awaiting physical handoff", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(onClick = onReceive, modifier = Modifier.heightIn(min = 44.dp), shape = RoundedCornerShape(9.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TealPrimary, contentColor = Color.Black),
                contentPadding = PaddingValues(horizontal = 13.dp, vertical = 7.dp)) {
                Text("Receive", fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun RescuedStockRow(item: com.example.data.RescueCustody, onSell: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(11.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.22f))
    ) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(item.productName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Text(
                    "Custody " + item.quantityRemaining + " units • batch " + item.batchNumber,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Source: " + item.sourceBranchId + " • received " + SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(item.receivedAt)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Button(
                onClick = onSell,
                modifier = Modifier.heightIn(min = 44.dp),
                shape = RoundedCornerShape(9.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TealPrimary, contentColor = Color.Black),
                contentPadding = PaddingValues(horizontal = 13.dp, vertical = 7.dp)
            ) {
                Text("Record sale", fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun RescueOfferRow(offer: RescueListing, onRetract: () -> Unit) {
    var menuExpanded by remember { mutableStateOf(false) }
    val statusLabel = when (offer.status) {
        "Available" -> "Active"
        "Accepted" -> "Awaiting handoff"
        "Sold" -> "Sold"
        "Expired" -> "Expired"
        else -> offer.status
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(11.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.11f))
    ) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(offer.productName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Text(
                    offer.quantity.toString() + " units • " + formatRescuePrice(offer.sellingPrice) + " • " + offer.commissionPercentage + "% rescuer share",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (offer.status == "Accepted") {
                    Text(
                        "Claimed by " + offer.acceptedByDeviceModel.ifBlank { "reseller node" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(statusLabel, style = MaterialTheme.typography.labelMedium, color = if (offer.status == "Available") TealPrimary else MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
            if (offer.status == "Available" || offer.status == "Accepted") {
                Box {
                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.testTag("retract_offer_menu_" + offer.id)) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Offer actions")
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text("Retract offer") },
                            onClick = { menuExpanded = false; onRetract() },
                            leadingIcon = { Icon(Icons.Filled.RemoveCircleOutline, contentDescription = null) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RescueRoutingPreview(matches: List<PharmacyViewModel.RedistributionMatch>) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(11.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.10f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("Routing preview", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                    Text(
                        if (matches.isEmpty()) "No partner matches are currently synced." else matches.size.toString() + " partner matches",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(Icons.Filled.Route, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(18.dp))
            }
            matches.take(3).forEach { match ->
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(match.pharmacyName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            match.lga + ", " + match.state + " • " + (match.reasons.firstOrNull() ?: "Network match"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(match.score.toString(), style = MaterialTheme.typography.labelLarge, color = TealPrimary, fontWeight = FontWeight.Medium)
                }
            }
            if (matches.size > 3) {
                Text(
                    "+" + (matches.size - 3) + " more matches",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun RescueNetworkRow(
    pharmacy: VerifiedPharmacy,
    context: android.content.Context,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    fun dial() {
        try {
            context.startActivity(android.content.Intent(android.content.Intent.ACTION_DIAL, android.net.Uri.parse("tel:" + pharmacy.phone)))
        } catch (_: Exception) {
            Toast.makeText(context, "Could not open dialer.", Toast.LENGTH_SHORT).show()
        }
    }

    fun whatsapp() {
        try {
            val raw = pharmacy.phone.filter { it.isDigit() || it == '+' }
            val clean = when {
                raw.startsWith("0") -> "234" + raw.drop(1)
                raw.startsWith("+") -> raw.drop(1)
                else -> raw
            }
            context.startActivity(
                android.content.Intent(
                    android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://api.whatsapp.com/send?phone=" + clean)
                )
            )
        } catch (_: Exception) {
            Toast.makeText(context, "Could not open WhatsApp.", Toast.LENGTH_SHORT).show()
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.10f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(pharmacy.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        pharmacy.lga + ", " + pharmacy.state,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    if (pharmacy.category.contains("Wholesaler", ignoreCase = true)) "Wholesaler" else "Retailer",
                    style = MaterialTheme.typography.labelSmall,
                    color = TealPrimary,
                    fontWeight = FontWeight.Medium
                )
                Box {
                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Node actions")
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text("Edit contact") },
                            onClick = { menuExpanded = false; onEdit() },
                            leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) }
                        )
                        DropdownMenuItem(
                            text = { Text("Remove contact") },
                            onClick = { menuExpanded = false; onDelete() },
                            leadingIcon = { Icon(Icons.Filled.DeleteOutline, contentDescription = null) }
                        )
                    }
                }
            }
            Text(pharmacy.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(pharmacy.phone, style = MaterialTheme.typography.labelMedium, color = TealPrimary, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    IconButton(onClick = ::dial, modifier = Modifier.size(48.dp).testTag("call_node_" + pharmacy.phone)) {
                        Icon(Icons.Filled.Phone, contentDescription = "Call " + pharmacy.name, tint = TealPrimary)
                    }
                    IconButton(onClick = ::whatsapp, modifier = Modifier.size(48.dp).testTag("whatsapp_node_" + pharmacy.phone)) {
                        Icon(Icons.Filled.Chat, contentDescription = "WhatsApp " + pharmacy.name, tint = TealPrimary)
                    }
                }
            }
        }
    }
}

// Static pharmacies list moved to StaticPharmacies.kt for performance and clean architecture

internal fun formatRescuePrice(price: Double): String {
    val format = NumberFormat.getCurrencyInstance(Locale("en", "NG"))
    format.maximumFractionDigits = 0
    return format.format(price).replace("NGN", "₦").replace("NG", "₦").replace("¤", "₦")
}
