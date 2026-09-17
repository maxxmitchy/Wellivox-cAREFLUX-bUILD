package com.example.ui.components.status

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CarefluxTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ConnectivityMode {
    SYNCED,
    SYNCING,
    OFFLINE,
    SYNC_DELAYED,
    SYNC_ERROR,
    PENDING_UPLOAD
}

data class ConnectivityState(
    val mode: ConnectivityMode = ConnectivityMode.SYNCED,
    val pendingCount: Int = 0,
    val failedCount: Int = 0,
    val lastSyncedTime: Long = 0L,
    val errorMessage: String? = null
)

/**
 * Single source of truth for presentation-level connectivity state.
 * Ordering is intentional: offline and explicit sync failures take precedence
 * over queued work, while queued work prevents a false "Synced" state.
 */
fun resolveConnectivityMode(
    isOnline: Boolean,
    isSyncing: Boolean,
    hasSyncError: Boolean,
    pendingCount: Int,
    failedCount: Int = 0
): ConnectivityMode = when {
    !isOnline -> ConnectivityMode.OFFLINE
    hasSyncError || failedCount > 0 -> ConnectivityMode.SYNC_ERROR
    isSyncing -> ConnectivityMode.SYNCING
    pendingCount > 0 -> ConnectivityMode.PENDING_UPLOAD
    else -> ConnectivityMode.SYNCED
}

@Composable
fun ConnectivityBadge(
    state: ConnectivityState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "connectivity_badge"
) {
    val (dotColor, containerColor, label) = when (state.mode) {
        ConnectivityMode.SYNCED -> Triple(CarefluxTheme.colors.syncSynced, CarefluxTheme.colors.syncSyncedContainer, "Synced")
        ConnectivityMode.SYNCING -> Triple(CarefluxTheme.colors.syncSyncing, CarefluxTheme.colors.syncSyncingContainer, "Syncing...")
        ConnectivityMode.OFFLINE -> Triple(CarefluxTheme.colors.syncOffline, CarefluxTheme.colors.syncOfflineContainer, if (state.pendingCount > 0) "Offline (${state.pendingCount})" else "Offline")
        ConnectivityMode.SYNC_DELAYED -> Triple(CarefluxTheme.colors.syncDelayed, CarefluxTheme.colors.syncDelayedContainer, "Sync Delayed")
        ConnectivityMode.SYNC_ERROR -> Triple(CarefluxTheme.colors.syncError, CarefluxTheme.colors.syncErrorContainer, if (state.failedCount > 0) "${state.failedCount} Failed" else "Sync Error")
        ConnectivityMode.PENDING_UPLOAD -> Triple(CarefluxTheme.colors.syncPendingUpload, CarefluxTheme.colors.syncPendingUploadContainer, "${state.pendingCount} Queued")
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(CarefluxTheme.shapes.badge)
            .background(containerColor)
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag(testTag)
            .semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        if (state.mode == ConnectivityMode.SYNCING) {
            CircularProgressIndicator(strokeWidth = 1.5.dp, color = dotColor, modifier = Modifier.size(10.dp))
        } else {
            Box(modifier = Modifier.size(7.dp).background(dotColor, CircleShape))
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = dotColor)
    }
}

/**
 * Contextual sync state for the current workspace. Copy deliberately describes
 * durable local preservation without claiming that unrelated operations were
 * changed by this component.
 */
@Composable
fun ConnectivityBanner(
    state: ConnectivityState,
    onRetryClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "connectivity_banner"
) {
    AnimatedVisibility(visible = state.mode != ConnectivityMode.SYNCED) {
        val (bannerColor, borderColor, title, description, icon) = when (state.mode) {
            ConnectivityMode.OFFLINE -> Quint(
                CarefluxTheme.colors.warningContainer,
                CarefluxTheme.colors.warningBorder,
                "Offline — changes will sync when connection returns",
                if (state.pendingCount > 0) "${state.pendingCount} changes saved safely on this device. They will synchronize automatically when connection returns."
                else "Changes made on this device remain in local storage and will synchronize when connectivity returns.",
                Icons.Filled.CloudOff
            )
            ConnectivityMode.SYNC_DELAYED -> Quint(
                CarefluxTheme.colors.warningContainer,
                CarefluxTheme.colors.warningBorder,
                "Sync delayed",
                "The network is responding slowly. Your local changes remain available while synchronization catches up.",
                Icons.Filled.CloudQueue
            )
            ConnectivityMode.SYNC_ERROR -> Quint(
                CarefluxTheme.colors.errorContainer,
                CarefluxTheme.colors.errorBorder,
                "Sync needs attention",
                state.errorMessage?.takeIf { it.isNotBlank() }
                    ?: if (state.failedCount > 0) "${state.failedCount} changes could not be synchronized. Sync will retry automatically, or you can retry now."
                    else "Cloud synchronization failed. Your local changes remain preserved. Retry when ready.",
                Icons.Filled.ErrorOutline
            )
            ConnectivityMode.PENDING_UPLOAD -> Quint(
                CarefluxTheme.colors.infoContainer,
                CarefluxTheme.colors.infoBorder,
                if (state.pendingCount == 1) "1 change waiting to sync" else "${state.pendingCount} changes waiting to sync",
                "Saved on this device. Changes will synchronize automatically in the background.",
                Icons.Filled.CloudQueue
            )
            ConnectivityMode.SYNCING -> Quint(
                CarefluxTheme.colors.infoContainer,
                CarefluxTheme.colors.infoBorder,
                "Syncing…",
                "Local changes are synchronizing with the central record. Keep working; the local copy remains available.",
                Icons.Filled.Sync
            )
            ConnectivityMode.SYNCED -> Quint(
                CarefluxTheme.colors.successContainer,
                CarefluxTheme.colors.successBorder,
                "All changes synced",
                "Local changes are confirmed synchronized.",
                Icons.Filled.CheckCircle
            )
        }

        val lastSyncLabel = state.lastSyncedTime.takeIf { it > 0L }?.let {
            SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(it))
        }

        Box(
            modifier = modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(bannerColor)
                .border(1.dp, borderColor, RoundedCornerShape(8.dp))
                .padding(12.dp)
                .testTag(testTag)
                .semantics { liveRegion = LiveRegionMode.Polite }
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(imageVector = icon, contentDescription = null, tint = borderColor, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = title, style = CarefluxTheme.typography.cardTitle, color = CarefluxTheme.colors.onSurface)
                    Text(text = description, style = CarefluxTheme.typography.bodySecondary, color = CarefluxTheme.colors.onSurfaceVariant)
                    if (lastSyncLabel != null) {
                        Spacer(modifier = Modifier.width(1.dp))
                        Text(text = "Last confirmed sync: $lastSyncLabel", style = CarefluxTheme.typography.metadata, color = CarefluxTheme.colors.onSurfaceVariant)
                    }
                }
                if (state.mode == ConnectivityMode.SYNC_ERROR || state.mode == ConnectivityMode.OFFLINE || state.mode == ConnectivityMode.PENDING_UPLOAD) {
                    Spacer(modifier = Modifier.width(8.dp))
                    TextButton(
                        onClick = onRetryClick,
                        modifier = Modifier
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("${testTag}_retry")
                    ) {
                        Icon(imageVector = Icons.Filled.Refresh, contentDescription = "Retry synchronization", modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = if (state.mode == ConnectivityMode.PENDING_UPLOAD) "Sync Now" else "Retry", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

private data class Quint<A, B, C, D, E>(val first: A, val second: B, val third: C, val fourth: D, val fifth: E)
