package com.example.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * Careflux shape tokens for consistent geometry across operational surfaces.
 */
@Immutable
data class CarefluxShapes(
    val card: Shape = RoundedCornerShape(12.dp),
    val cardHighlighted: Shape = RoundedCornerShape(16.dp),
    val button: Shape = RoundedCornerShape(8.dp),
    val buttonPill: Shape = RoundedCornerShape(20.dp),
    val inputField: Shape = RoundedCornerShape(8.dp),
    val chip: Shape = RoundedCornerShape(8.dp),
    val chipPill: Shape = RoundedCornerShape(16.dp),
    val dialog: Shape = RoundedCornerShape(16.dp),
    val bottomSheet: Shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    val badge: Shape = RoundedCornerShape(6.dp),
    val circle: Shape = CircleShape,
    val sm: Shape = RoundedCornerShape(8.dp),
    val md: Shape = RoundedCornerShape(12.dp),
    val lg: Shape = RoundedCornerShape(16.dp)
)

val LocalCarefluxShapes = staticCompositionLocalOf { CarefluxShapes() }
