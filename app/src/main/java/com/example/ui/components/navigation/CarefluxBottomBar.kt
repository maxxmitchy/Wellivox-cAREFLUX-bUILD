package com.example.ui.components.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assignment
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Inventory
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PeopleAlt
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material3.Badge
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CarefluxTheme

enum class CarefluxNavTab(val tabId: String, val title: String, val icon: ImageVector) {
    HOME("home", "Home", Icons.Filled.Home),
    DISPENSE("cart", "Dispense", Icons.Filled.PointOfSale),
    STOCK("inventory", "Stock", Icons.Filled.Inventory),
    OPERATIONS("operations", "Operations", Icons.Filled.Assignment),
    PATIENTS("customers", "Patients", Icons.Filled.PeopleAlt),
    MORE("more", "More", Icons.Filled.MoreHoriz)
}

/**
 * Level 1 Daily Operations Bottom Navigation Bar.
 * Strictly respects system navigation bar insets and 48dp minimum touch targets.
 */
@Composable
fun CarefluxBottomBar(
    activeTab: String,
    onTabSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    cartItemCount: Int = 0,
    pendingTasksCount: Int = 0,
    testTag: String = "careflux_bottom_bar"
) {
    Surface(
        color = CarefluxTheme.colors.surface,
        shadowElevation = 8.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            HorizontalDivider(
                color = CarefluxTheme.colors.outline,
                thickness = 0.5.dp
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CarefluxNavTab.values().forEach { navItem ->
                    val isActive = when (navItem) {
                        CarefluxNavTab.HOME -> activeTab == "home"
                        CarefluxNavTab.DISPENSE -> activeTab == "cart"
                        CarefluxNavTab.STOCK -> activeTab == "inventory"
                        CarefluxNavTab.OPERATIONS -> activeTab == "operations"
                        CarefluxNavTab.PATIENTS -> activeTab == "customers"
                        CarefluxNavTab.MORE -> activeTab !in listOf("home", "cart", "inventory", "operations", "customers")
                    }

                    val badgeCount = when (navItem) {
                        CarefluxNavTab.DISPENSE -> cartItemCount
                        CarefluxNavTab.OPERATIONS -> pendingTasksCount
                        CarefluxNavTab.MORE -> 0
                        else -> 0
                    }

                    CarefluxBottomTabItem(
                        title = navItem.title,
                        icon = navItem.icon,
                        isActive = isActive,
                        badgeCount = badgeCount,
                        onClick = { onTabSelected(navItem.tabId) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("${testTag}_${navItem.tabId}")
                    )
                }
            }
        }
    }
}

@Composable
private fun CarefluxBottomTabItem(
    title: String,
    icon: ImageVector,
    isActive: Boolean,
    badgeCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeColor = CarefluxTheme.colors.primary
    val inactiveColor = CarefluxTheme.colors.onSurfaceVariant.copy(alpha = 0.8f)

    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Tab) { onClick() }
            .semantics {
                role = Role.Tab
                stateDescription = if (isActive) "Selected" else "Not selected"
            }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isActive) activeColor else inactiveColor,
                modifier = Modifier.size(22.dp)
            )

            if (badgeCount > 0) {
                Badge(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 10.dp, y = (-4).dp),
                    containerColor = if (isActive) CarefluxTheme.colors.error else CarefluxTheme.colors.error.copy(alpha = 0.85f),
                    contentColor = Color.White
                ) {
                    Text(
                        text = if (badgeCount > 99) "99+" else badgeCount.toString(),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        Text(
            text = title,
            fontSize = 11.sp,
            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
            color = if (isActive) activeColor else inactiveColor
        )
    }
}
