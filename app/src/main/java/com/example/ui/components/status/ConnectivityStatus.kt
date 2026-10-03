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

private data class Quint<A, B, C, D, E>(val first: A, val second: B, val third: C, val fourth: D, val fifth: E)
