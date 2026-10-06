package com.example.ui.components.controls

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CarefluxTheme

/**
 * Standard Careflux Primary Button.
 * Enforces minimum 48dp touch target for busy pharmacy counter operations.
 */
@Composable
fun CarefluxButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLoading: Boolean = false,
    icon: ImageVector? = null,
    testTag: String = "careflux_button"
) {
    Button(
        onClick = onClick,
        enabled = enabled && !isLoading,
        shape = CarefluxTheme.shapes.button,
        colors = ButtonDefaults.buttonColors(
            containerColor = CarefluxTheme.colors.primary,
            contentColor = CarefluxTheme.colors.onPrimary,
            disabledContainerColor = CarefluxTheme.colors.secondaryContainer,
            disabledContentColor = CarefluxTheme.colors.onSurfaceVariant.copy(alpha = 0.5f)
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        modifier = modifier
            .defaultMinSize(minWidth = 80.dp, minHeight = CarefluxTheme.spacing.minTouchTarget)
            .testTag(testTag)
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                strokeWidth = 2.dp,
                color = CarefluxTheme.colors.onPrimary,
                modifier = Modifier.size(18.dp)
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = text,
                    style = CarefluxTheme.typography.buttonLabel,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

/**
 * Secondary Outlined Button for non-primary operational flows.
 */
@Composable
fun CarefluxSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    testTag: String = "careflux_secondary_button"
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = CarefluxTheme.shapes.button,
        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = CarefluxTheme.colors.onSurface,
            disabledContentColor = CarefluxTheme.colors.onSurfaceVariant.copy(alpha = 0.4f)
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        modifier = modifier
            .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
            .testTag(testTag)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = text,
                style = CarefluxTheme.typography.buttonLabel
            )
        }
    }
}

/**
 * Warning / Attention Action Button.
 * Uses the semantic warning palette rather than the global primary teal.
 */
@Composable
fun CarefluxWarningButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    testTag: String = "careflux_warning_button"
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CarefluxTheme.shapes.button,
        colors = ButtonDefaults.buttonColors(
            containerColor = CarefluxTheme.colors.warning,
            contentColor = CarefluxTheme.colors.onWarning,
            disabledContainerColor = CarefluxTheme.colors.warningContainer.copy(alpha = 0.5f),
            disabledContentColor = CarefluxTheme.colors.onWarningContainer.copy(alpha = 0.5f)
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        modifier = modifier
            .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
            .testTag(testTag)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = text,
                style = CarefluxTheme.typography.buttonLabel,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/**
 * Destructive / High-Consequence Action Button (e.g., Stock Write-Off, Void Transaction).
 */
@Composable
fun CarefluxDestructiveButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    testTag: String = "careflux_destructive_button"
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CarefluxTheme.shapes.button,
        colors = ButtonDefaults.buttonColors(
            containerColor = CarefluxTheme.colors.error,
            contentColor = CarefluxTheme.colors.onError,
            disabledContainerColor = CarefluxTheme.colors.errorContainer.copy(alpha = 0.4f),
            disabledContentColor = CarefluxTheme.colors.onErrorContainer.copy(alpha = 0.5f)
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        modifier = modifier
            .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
            .testTag(testTag)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = text,
                style = CarefluxTheme.typography.buttonLabel,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/**
 * Icon button wrapped with guaranteed 48dp touch target.
 */
@Composable
fun CarefluxIconButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    tint: Color = CarefluxTheme.colors.onSurface,
    testTag: String = "careflux_icon_button"
) {
    IconButton(
        onClick = onClick,
        modifier = modifier
            .size(CarefluxTheme.spacing.minTouchTarget)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    }
}

/**
 * Ghost / Text Button for low-emphasis operational actions.
 */
@Composable
fun CarefluxGhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    testTag: String = "careflux_ghost_button"
) {
    androidx.compose.material3.TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = CarefluxTheme.shapes.button,
        colors = ButtonDefaults.textButtonColors(
            contentColor = CarefluxTheme.colors.primary,
            disabledContentColor = CarefluxTheme.colors.onSurfaceVariant.copy(alpha = 0.4f)
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        modifier = modifier
            .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
            .testTag(testTag)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = text,
                style = CarefluxTheme.typography.buttonLabel,
                fontWeight = FontWeight.SemiBold
            )
            if (icon != null) {
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

