package com.example

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FirebaseConfigurationSecurityTest {
    private val projectRoot: File by lazy {
        var dir: File? = File(".").canonicalFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
        dir ?: File(".")
    }

    @Test
    fun buildConfigHasNoHardcodedFirebaseApiKeyOrEmptyKeyFallback() {
        val buildFile = File(projectRoot, "app/build.gradle.kts")
        assertTrue(buildFile.exists())
        val content = buildFile.readText()
        assertFalse("No hardcoded Google/Firebase API key may exist", content.contains("AIza"))
        assertFalse("Build must not silently assign an empty Firebase API key", Regex("\\\"current_key\\\"\\s*:\\s*\\\"\\s*\\\"").containsMatchIn(content))
        assertTrue(content.contains("System.getenv(\"GOOGLE_API_KEY\")"))
        assertTrue(content.contains("Firebase configuration invalid"))
        assertTrue(content.contains("was not supplied"))
    }

    @Test
    fun buildConfigPinsFirebaseProjectAndAndroidApplication() {
        val content = File(projectRoot, "app/build.gradle.kts").readText()
        assertTrue(content.contains("gen-lang-client-0437874007"))
        assertTrue(content.contains("1:214615316254:android:629c3a20ba99e292a19b0f"))
        assertTrue(content.contains("com.aistudio.pharmacytracker.kbnywx"))
    }

    @Test
    fun productionSigningSecurityRemainsFailClosed() {
        val content = File(projectRoot, "app/build.gradle.kts").readText()
        assertTrue(content.contains("signingConfig = signingConfigs.getByName(\"release\")"))
        assertTrue(content.contains("Production release build failed closed"))
        assertFalse(content.contains("signingConfig = signingConfigs.findByName(\"debugConfig\") ?: signingConfigs.getByName(\"debug\")"))
    }
}
