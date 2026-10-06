package com.example.ui.components.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Nightlight
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.status.ConnectivityBadge
import com.example.ui.components.status.ConnectivityState
import com.example.ui.theme.CarefluxTheme

/**
 * Top Application Bar tailored for busy pharmacy counter operations.
 */
@Composable
fun CarefluxTopBar(
    pharmacyName: String,
    branchLocation: String,
    connectivityState: ConnectivityState,
    cartItemCount: Int,
    isDarkTheme: Boolean,
    onMenuClick: () -> Unit,
    onConnectivityClick: () -> Unit,
    onCartClick: () -> Unit,
    onThemeToggleClick: () -> Unit,
    onSettingsClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    testTag: String = "careflux_top_bar"
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            // Keep the system status-bar inset, but reduce app-owned top/bottom
            // breathing room so the shell header does not consume unnecessary height.
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag(testTag)
    ) {
        // Left: Menu Icon + Pharmacy Identity
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            IconButton(
                onClick = onMenuClick,
                modifier = Modifier
                    .size(CarefluxTheme.spacing.minTouchTarget)
                    .testTag("${testTag}_menu")
            ) {
                Icon(
                    imageVector = Icons.Filled.Menu,
                    contentDescription = "Open navigation drawer",
                    tint = CarefluxTheme.colors.onSurface
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Column {
                Text(
                    text = pharmacyName.ifBlank { "Careflux Pharmacy" },
                    style = CarefluxTheme.typography.screenTitle,
                    fontSize = 16.sp,
                    color = CarefluxTheme.colors.onSurface
                )
                if (branchLocation.isNotBlank()) {
                    Text(
                        text = branchLocation,
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
            }
        }

        // Right Actions: Connectivity Badge, Cart, Theme Toggle
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (connectivityState.failedCount > 0) {
                Surface(
                    onClick = onConnectivityClick,
                    shape = CircleShape,
                    color = CarefluxTheme.colors.errorContainer,
                    contentColor = CarefluxTheme.colors.onErrorContainer,
                    modifier = Modifier
                        .testTag("${testTag}_sync_failure_pill")
                        .semantics { role = Role.Button }
                ) {
                    Text(
                        text = "Sync ${connectivityState.failedCount}",
                        style = CarefluxTheme.typography.metadata,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            } else {
                ConnectivityBadge(
                    state = connectivityState,
                    onClick = onConnectivityClick,
                    testTag = "${testTag}_connectivity"
                )
            }

            // Cart quick button
            // Keep the outer touch target unclipped so the cart count badge can
            // sit just outside the cart circle without being visually cropped.
            Box(
                modifier = Modifier
                    .size(CarefluxTheme.spacing.minTouchTarget)
                    .clickable { onCartClick() }
                    .testTag("${testTag}_cart"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(CarefluxTheme.colors.secondaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.ShoppingCart,
                        contentDescription = if (cartItemCount > 0) "Shopping cart, $cartItemCount items" else "Shopping cart",
                        tint = CarefluxTheme.colors.onSurface,
                        modifier = Modifier.size(18.dp)
                    )
                }
                if (cartItemCount > 0) {
                    Badge(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = (-2).dp, y = 2.dp),
                        containerColor = CarefluxTheme.colors.error,
                        contentColor = Color.White
                    ) {
                        Text(
                            text = cartItemCount.toString(),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 9.sp
                        )
                    }
                }
            }

            // Theme Toggle
            Box(
                modifier = Modifier
                    .size(CarefluxTheme.spacing.minTouchTarget)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { onThemeToggleClick() }
                    .semantics { role = Role.Button }
                    .testTag("${testTag}_theme"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(CarefluxTheme.colors.secondaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isDarkTheme) Icons.Filled.WbSunny else Icons.Filled.Nightlight,
                        contentDescription = "Toggle color theme",
                        tint = CarefluxTheme.colors.onSurface,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (onSettingsClick != null) {
                Box(
                    modifier = Modifier
                        .size(CarefluxTheme.spacing.minTouchTarget)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { onSettingsClick() }
                        .semantics { role = Role.Button }
                        .testTag("${testTag}_settings"),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(CarefluxTheme.colors.secondaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = "Open App Settings",
                            tint = CarefluxTheme.colors.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
