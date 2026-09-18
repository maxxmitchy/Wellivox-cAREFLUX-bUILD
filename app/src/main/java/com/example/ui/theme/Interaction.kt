package com.example.ui.theme

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.ui.unit.dp

/**
 * Careflux interaction primitive for custom tappable surfaces.
 *
 * Material components already expose accessibility semantics and touch targets.
 * Use this only when a custom surface is made interactive with Modifier.clickable.
 */
fun Modifier.carefluxTappable(
    role: Role = Role.Button
): Modifier = this
    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
    .semantics { this.role = role }
