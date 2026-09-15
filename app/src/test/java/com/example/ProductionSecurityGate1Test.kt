package com.example

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Production Certification / Security Gate 1 Tests
 * Validates secrets removal, production build fail-closed integrity,
 * and google-services configuration hygiene.
 */
class ProductionSecurityGate1Test {

    private val projectRoot: File by lazy {
        // Find project root by searching upwards for settings.gradle.kts
        var dir: File? = File(".").canonicalFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        dir ?: File(".")
    }

    @Test
    fun noHardCodedGeminiOrGoogleCredentialsInBuildConfig() {
        val buildGradle = File(projectRoot, "app/build.gradle.kts")
        assertTrue("app/build.gradle.kts must exist", buildGradle.exists())
        val buildGradleContent = buildGradle.readText()

        // Verify no real Google API key pattern (AIzaSy...) exists in app/build.gradle.kts
        assertFalse(
            "app/build.gradle.kts must not contain hardcoded AIza API keys",
            buildGradleContent.contains("AIza")
        )

        val googleServices = File(projectRoot, "app/google-services.json")
        if (googleServices.exists()) {
            val gsContent = googleServices.readText()
            assertFalse(
                "app/google-services.json must not contain hardcoded AIza API keys",
                gsContent.contains("AIza")
            )
            // Verify current_key is empty string or environment placeholder
            assertTrue(
                "app/google-services.json current_key must be empty or blank in source control",
                gsContent.contains("\"current_key\": \"\"") || gsContent.contains("\"current_key\":\"\"")
            )
        }
    }

    @Test
    fun productionSigningFailsClosedWithoutDebugFallback() {
        val buildGradle = File(projectRoot, "app/build.gradle.kts")
        assertTrue("app/build.gradle.kts must exist", buildGradle.exists())
        val content = buildGradle.readText()

        // Verify release build type never falls back to debug signing
        assertFalse(
            "Release build must not fall back to debug signing",
            content.contains("signingConfig = signingConfigs.findByName(\"debugConfig\") ?: signingConfigs.getByName(\"debug\")")
        )
        assertFalse(
            "Release build must not assign debug signing config",
            content.contains("signingConfig = signingConfigs.getByName(\"debug\")")
        )

        // Verify release build type explicitly configures release signingConfig
        assertTrue(
            "Release build type must configure release signingConfig",
            content.contains("signingConfig = signingConfigs.getByName(\"release\")")
        )

        // Verify fail closed exception logic is present for missing keystore
        assertTrue(
            "Release configuration must fail closed if keystore is missing",
            content.contains("FATAL: Release keystore") && content.contains("failed closed")
        )

        // Verify fail closed exception logic is present for missing passwords
        assertTrue(
            "Release configuration must fail closed if passwords are missing",
            content.contains("Production release signing credentials") && content.contains("missing")
        )
    }

    @Test
    fun generatedCiGoogleServicesDoesNotContainFallbackSecret() {
        val buildGradle = File(projectRoot, "app/build.gradle.kts")
        val content = buildGradle.readText()

        // Verify google-services.json auto-generation uses environment only with no fallback real secret
        assertTrue(
            "google-services generator must source from System.getenv",
            content.contains("System.getenv(\"GOOGLE_API_KEY\")")
        )
        assertFalse(
            "google-services generator must not have a fallback real key string",
            content.contains("AIza")
        )
    }

    @Test
    fun debugBuildRemainsFunctionalWithDedicatedDebugSigning() {
        val buildGradle = File(projectRoot, "app/build.gradle.kts")
        val content = buildGradle.readText()

        // Verify debug signing configuration exists independently
        assertTrue(
            "debugConfig must exist for development builds",
            content.contains("create(\"debugConfig\")")
        )
        assertTrue(
            "debugConfig must point to debug.keystore",
            content.contains("debug.keystore")
        )
    }
}
