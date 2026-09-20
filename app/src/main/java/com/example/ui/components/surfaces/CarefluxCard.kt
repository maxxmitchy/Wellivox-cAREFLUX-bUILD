package com.example.ui.components.surfaces

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
 * Standard operational card for Careflux surfaces.
 */
@Composable
fun CarefluxCard(
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Unspecified,
    borderColor: Color = Color.Unspecified,
    onClick: (() -> Unit)? = null,
    testTag: String = "careflux_card",
    contentPadding: PaddingValues? = null,
    content: @Composable () -> Unit
) {
    val actualContainerColor = if (containerColor != Color.Unspecified) containerColor else CarefluxTheme.colors.surface
    val actualBorderColor = if (borderColor != Color.Unspecified) borderColor else CarefluxTheme.colors.outline
    val actualContentPadding = contentPadding ?: PaddingValues(CarefluxTheme.spacing.cardPadding)

    Card(
        modifier = if (onClick != null) {
            modifier
                .fillMaxWidth()
                .clickable { onClick() }
                .testTag(testTag)
        } else {
            modifier
                .fillMaxWidth()
                .testTag(testTag)
        },
        shape = CarefluxTheme.shapes.card,
        colors = CardDefaults.cardColors(containerColor = actualContainerColor),
        border = BorderStroke(1.dp, actualBorderColor)
    ) {
        Box(modifier = Modifier.padding(actualContentPadding)) {
            content()
        }
    }
}

/**
 * Operational metric / KPI display card.
 */
@Composable
fun CarefluxStatCard(
    title: String,
    value: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    tintColor: Color = Color.Unspecified,
    containerColor: Color = Color.Unspecified,
    borderColor: Color = Color.Unspecified,
    subtext: String? = null,
    onClick: (() -> Unit)? = null,
    testTag: String = "careflux_stat_card"
) {
    val actualTintColor = if (tintColor != Color.Unspecified) tintColor else CarefluxTheme.colors.primary
    val actualContainerColor = if (containerColor != Color.Unspecified) containerColor else CarefluxTheme.colors.surface
    val actualBorderColor = if (borderColor != Color.Unspecified) borderColor else CarefluxTheme.colors.outline

    CarefluxCard(
        modifier = modifier,
        containerColor = actualContainerColor,
        borderColor = actualBorderColor,
        onClick = onClick,
        testTag = testTag
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(actualTintColor.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = actualTintColor,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = value,
                style = CarefluxTheme.typography.kpiNumber,
                color = CarefluxTheme.colors.onSurface
            )
            Text(
                text = title.uppercase(),
                style = CarefluxTheme.typography.metadata,
                color = CarefluxTheme.colors.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold,
                fontSize = 9.sp,
                letterSpacing = 0.5.sp
            )
            if (subtext != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtext,
                    style = CarefluxTheme.typography.helperText,
                    color = tintColor,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

/**
 * Section Header for operational screens and queues.
 */
@Composable
fun CarefluxSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    count: Int? = null,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    testTag: String = "careflux_section_header"
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .testTag(testTag)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = CarefluxTheme.typography.sectionTitle,
                color = CarefluxTheme.colors.onSurface
            )
            if (count != null) {
                Spacer(modifier = Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .background(CarefluxTheme.colors.secondaryContainer, shape = CarefluxTheme.shapes.badge)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = count.toString(),
                        style = CarefluxTheme.typography.metadata,
                        fontWeight = FontWeight.SemiBold,
                        color = CarefluxTheme.colors.onSecondaryContainer
                    )
                }
            }
        }

        if (actionLabel != null && onActionClick != null) {
            Text(
                text = actionLabel,
                style = CarefluxTheme.typography.buttonLabel,
                color = CarefluxTheme.colors.primary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clickable { onActionClick() }
                    .padding(4.dp)
                    .testTag("${testTag}_action")
            )
        }
    }
}
