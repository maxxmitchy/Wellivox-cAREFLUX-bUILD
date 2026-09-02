package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Careflux 8dp-derived spacing scale and accessibility dimensions.
 * Strictly adheres to 48dp minimum touch target size.
 */
@Immutable
data class CarefluxSpacing(
    val none: Dp = 0.dp,
    val xxs: Dp = 2.dp,
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 12.dp,
    val lg: Dp = 16.dp,
    val xl: Dp = 20.dp,
    val xxl: Dp = 24.dp,
    val xxxl: Dp = 32.dp,
    val cardPadding: Dp = 12.dp,
    val screenPadding: Dp = 16.dp,
    val minTouchTarget: Dp = 48.dp
)

val LocalCarefluxSpacing = staticCompositionLocalOf { CarefluxSpacing() }
