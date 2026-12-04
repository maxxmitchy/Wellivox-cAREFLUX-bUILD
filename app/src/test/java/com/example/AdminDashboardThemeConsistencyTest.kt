package com.example

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AdminDashboardThemeConsistencyTest {
    @Test
    fun controlRoomUsesSemanticColorsForLightAndDarkThemes() {
        val candidates = listOf(
            File("src/main/java/com/example/ui/AdminDashboardScreen.kt"),
            File("app/src/main/java/com/example/ui/AdminDashboardScreen.kt"),
            File("../app/src/main/java/com/example/ui/AdminDashboardScreen.kt")
        )
        val screen = candidates.firstOrNull { it.exists() }
            ?: error("AdminDashboardScreen.kt source file was not found")
        val source = screen.readText()

        assertFalse("Control Room must not hardcode black foregrounds", source.contains("Color.Black"))
        assertFalse("Control Room must not hardcode white foregrounds", source.contains("Color.White"))
        assertFalse("Control Room must not hardcode fixed hex colors", source.contains("Color(0x"))
        assertTrue(source.contains("CarefluxTheme.colors.onPrimary"))
        assertTrue(source.contains("CarefluxTheme.colors.onError"))
        assertTrue(source.contains("CarefluxTheme.colors.clinicalReview"))
        assertTrue(source.contains("CarefluxTheme.colors.info"))
    }
}
