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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CarefluxTheme

/**
 * Operational connectivity and sync lifecycle states.
 * Crucial: OFFLINE is an operational state, NOT a system failure.
 */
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
    val lastSyncedTime: Long = 0L,
    val errorMessage: String? = null
)

/**
 * Compact connectivity badge for the top bar.
 */
@Composable
fun ConnectivityBadge(
    state: ConnectivityState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "connectivity_badge"
) {
    val (dotColor, containerColor, label, icon) = when (state.mode) {
        ConnectivityMode.SYNCED -> Quad(
            CarefluxTheme.colors.syncSynced,
            CarefluxTheme.colors.syncSyncedContainer,
            "Synced",
            Icons.Filled.CheckCircle
        )
        ConnectivityMode.SYNCING -> Quad(
            CarefluxTheme.colors.syncSyncing,
            CarefluxTheme.colors.syncSyncingContainer,
            "Syncing...",
            Icons.Filled.Sync
        )
        ConnectivityMode.OFFLINE -> Quad(
            CarefluxTheme.colors.syncOffline,
            CarefluxTheme.colors.syncOfflineContainer,
            if (state.pendingCount > 0) "Offline (${state.pendingCount})" else "Offline",
            Icons.Filled.CloudOff
        )
        ConnectivityMode.SYNC_DELAYED -> Quad(
            CarefluxTheme.colors.syncDelayed,
            CarefluxTheme.colors.syncDelayedContainer,
            "Sync Delayed",
            Icons.Filled.CloudQueue
        )
        ConnectivityMode.SYNC_ERROR -> Quad(
            CarefluxTheme.colors.syncError,
            CarefluxTheme.colors.syncErrorContainer,
            "Sync Error",
            Icons.Filled.ErrorOutline
        )
        ConnectivityMode.PENDING_UPLOAD -> Quad(
            CarefluxTheme.colors.syncPendingUpload,
            CarefluxTheme.colors.syncPendingUploadContainer,
            "${state.pendingCount} Queued",
            Icons.Filled.CloudQueue
        )
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(CarefluxTheme.shapes.badge)
            .background(containerColor)
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag(testTag)
    ) {
        if (state.mode == ConnectivityMode.SYNCING) {
            CircularProgressIndicator(
                strokeWidth = 1.5.dp,
                color = dotColor,
                modifier = Modifier.size(10.dp)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(dotColor, CircleShape)
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = dotColor
        )
    }
}

/**
 * Contextual banner explaining offline safety and reassuring the operator
 * that counter transactions are securely stored locally in the durable outbox.
 */
@Composable
fun ConnectivityBanner(
    state: ConnectivityState,
    onRetryClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "connectivity_banner"
) {
    // Only show banner when not purely synced
    AnimatedVisibility(visible = state.mode != ConnectivityMode.SYNCED) {
        val (bannerColor, borderColor, title, description, icon) = when (state.mode) {
            ConnectivityMode.OFFLINE -> Quint(
                CarefluxTheme.colors.warningContainer,
                CarefluxTheme.colors.warningBorder,
                "Working in Offline Mode",
                "Local sales, inventory adjustments, and dispensing records are safely preserved in the durable outbox and will automatically synchronize when network resumes.",
                Icons.Filled.CloudOff
            )
            ConnectivityMode.SYNC_DELAYED -> Quint(
                CarefluxTheme.colors.warningContainer,
                CarefluxTheme.colors.warningBorder,
                "Sync Delayed",
                "Network latency detected. All pharmacy operations remain active and protected locally.",
                Icons.Filled.CloudQueue
            )
            ConnectivityMode.SYNC_ERROR -> Quint(
                CarefluxTheme.colors.errorContainer,
                CarefluxTheme.colors.errorBorder,
                "Cloud Sync Paused",
                state.errorMessage ?: "Cloud sync failed. Local counter operations continue without disruption. Tap to retry.",
                Icons.Filled.ErrorOutline
            )
            ConnectivityMode.PENDING_UPLOAD -> Quint(
                CarefluxTheme.colors.infoContainer,
                CarefluxTheme.colors.infoBorder,
                "${state.pendingCount} Operations Queued",
                "Transactions awaiting network acknowledgment. No action required.",
                Icons.Filled.CloudQueue
            )
            ConnectivityMode.SYNCING -> Quint(
                CarefluxTheme.colors.infoContainer,
                CarefluxTheme.colors.infoBorder,
                "Synchronizing Database...",
                "Reconciling local counter transactions with central warehouse records.",
                Icons.Filled.Sync
            )
            ConnectivityMode.SYNCED -> Quint(
                CarefluxTheme.colors.successContainer,
                CarefluxTheme.colors.successBorder,
                "Fully Synchronized",
                "Local database is in sync with cloud registry.",
                Icons.Filled.CheckCircle
            )
        }

        Box(
            modifier = modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(bannerColor)
                .border(1.dp, borderColor, RoundedCornerShape(8.dp))
                .padding(12.dp)
                .testTag(testTag)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = borderColor,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = CarefluxTheme.typography.cardTitle,
                        color = CarefluxTheme.colors.onSurface
                    )
                    Text(
                        text = description,
                        style = CarefluxTheme.typography.bodySecondary,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
                if (state.mode == ConnectivityMode.SYNC_ERROR || state.mode == ConnectivityMode.OFFLINE) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(CarefluxTheme.shapes.badge)
                            .background(CarefluxTheme.colors.surface)
                            .border(1.dp, borderColor, CarefluxTheme.shapes.badge)
                            .clickable { onRetryClick() }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("${testTag}_retry")
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = "Retry sync",
                                tint = CarefluxTheme.colors.onSurface,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Retry",
                                style = CarefluxTheme.typography.metadata,
                                fontWeight = FontWeight.Bold,
                                color = CarefluxTheme.colors.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
private data class Quint<A, B, C, D, E>(val first: A, val second: B, val third: C, val fourth: D, val fifth: E)
