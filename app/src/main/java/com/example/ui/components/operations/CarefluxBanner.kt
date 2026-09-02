package com.example.ui.components.operations

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.CarefluxTheme

enum class BannerType {
    INFO,
    SUCCESS,
    WARNING,
    ERROR
}

/**
 * Standard Careflux Operational & Feedback Banner.
 * Delivers persistent, accessible, color-safe status messages across auth and operations.
 */
@Composable
fun CarefluxBanner(
    message: String,
    type: BannerType,
    modifier: Modifier = Modifier,
    title: String? = null,
    onDismiss: (() -> Unit)? = null,
    testTag: String = "careflux_banner"
) {
    AnimatedVisibility(
        visible = message.isNotBlank(),
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        val (containerColor, borderColor, contentColor, icon) = when (type) {
            BannerType.INFO -> CarefluxBannerVisuals(
                container = CarefluxTheme.colors.infoContainer,
                border = CarefluxTheme.colors.infoBorder,
                content = CarefluxTheme.colors.onInfoContainer,
                icon = Icons.Default.Info
            )
            BannerType.SUCCESS -> CarefluxBannerVisuals(
                container = CarefluxTheme.colors.successContainer,
                border = CarefluxTheme.colors.successBorder,
                content = CarefluxTheme.colors.onSuccessContainer,
                icon = Icons.Default.CheckCircle
            )
            BannerType.WARNING -> CarefluxBannerVisuals(
                container = CarefluxTheme.colors.warningContainer,
                border = CarefluxTheme.colors.warningBorder,
                content = CarefluxTheme.colors.onWarningContainer,
                icon = Icons.Default.Warning
            )
            BannerType.ERROR -> CarefluxBannerVisuals(
                container = CarefluxTheme.colors.errorContainer,
                border = CarefluxTheme.colors.errorBorder,
                content = CarefluxTheme.colors.onErrorContainer,
                icon = Icons.Default.Error
            )
        }

        Card(
            shape = CarefluxTheme.shapes.card,
            colors = CardDefaults.cardColors(containerColor = containerColor),
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier
                            .size(20.dp)
                            .padding(top = 2.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        if (title != null) {
                            Text(
                                text = title,
                                style = CarefluxTheme.typography.cardTitle,
                                fontWeight = FontWeight.Bold,
                                color = contentColor
                            )
                        }
                        Text(
                            text = message,
                            style = CarefluxTheme.typography.body,
                            color = contentColor
                        )
                    }
                }

                if (onDismiss != null) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(28.dp)
                            .testTag("careflux_banner_dismiss")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Dismiss notification",
                            tint = contentColor,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

private data class CarefluxBannerVisuals(
    val container: Color,
    val border: Color,
    val content: Color,
    val icon: ImageVector
)
