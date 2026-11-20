package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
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
        assertTrue(content.contains("""providers.environmentVariable("GOOGLE_API_KEY")"""))
        val taskFile = File(projectRoot, "buildSrc/src/main/java/com/careflux/build/PrepareDebugFirebaseConfigTask.java")
        assertTrue("Firebase preparation task must exist", taskFile.exists())
        val taskContent = taskFile.readText()
        assertTrue(taskContent.contains("Firebase configuration invalid"))
        assertTrue(taskContent.contains("was not supplied"))
        assertTrue(taskContent.contains("getGoogleApiKeyEnvironment()"))
    }

    @Test
    fun buildConfigPinsFirebaseProjectAndAndroidApplication() {
        val taskFile = File(projectRoot, "buildSrc/src/main/java/com/careflux/build/PrepareDebugFirebaseConfigTask.java")
        assertTrue("Firebase preparation task must exist", taskFile.exists())
        val content = taskFile.readText()
        assertTrue("Project ID must be pinned", content.contains("gen-lang-client-0437874007"))
        assertTrue("Mobile SDK App ID must be pinned", content.contains("1:214615316254:android:629c3a20ba99e292a19b0f"))
        assertTrue("CAREflux package must be pinned", content.contains("com.aistudio.pharmacytracker.kbnywx"))
    }

    @Test
    fun productionSigningSecurityRemainsFailClosed() {
        val content = File(projectRoot, "app/build.gradle.kts").readText()
        assertTrue(content.contains("signingConfig = signingConfigs.getByName(\"release\")"))
        assertTrue(content.contains("Production release build failed closed"))
        assertFalse(content.contains("signingConfig = signingConfigs.findByName(\"debugConfig\") ?: signingConfigs.getByName(\"debug\")"))
    }

    @Test
    fun trackedGoogleServicesContainsNoRealApiKey() {
        // google-services.json is intentionally generated at build time from developer-local
        // or CI configuration. A generated file may contain a non-empty placeholder key for
        // unit tests; only a committed file would constitute a tracked secret.
        val trackingCheck = ProcessBuilder(
            "git", "ls-files", "--error-unmatch", "app/google-services.json"
        ).directory(projectRoot).redirectErrorStream(true).start()
        trackingCheck.inputStream.bufferedReader().use { it.readText() }
        val isTracked = trackingCheck.waitFor() == 0
        if (!isTracked) return

        val googleServices = File(projectRoot, "app/google-services.json")
        assertTrue("Tracked app/google-services.json must exist", googleServices.exists())
        val content = googleServices.readText()
        assertFalse("Tracked app/google-services.json must not contain real AIza keys", content.contains("AIza"))
        val match = Regex("\"current_key\"\\s*:\\s*\"([^\"]*)\"").find(content)
        assertTrue("current_key entry must exist in app/google-services.json", match != null)
        assertEquals("current_key in tracked app/google-services.json must be empty", "", match!!.groupValues[1])
    }
    @Test
    fun debugGoogleServicesIsIgnoredByGit() {
        val gitignore = File(projectRoot, ".gitignore")
        assertTrue(".gitignore must exist", gitignore.exists())
        val gitignoreContent = gitignore.readText()
        assertTrue(
            "debug google-services.json must be in .gitignore",
            gitignoreContent.contains("app/src/debug/google-services.json")
        )
        assertTrue(
            ".env must be in .gitignore",
            gitignoreContent.contains(".env")
        )
    }

    @Test
    fun envExampleCommunicatesTemplateVsDeveloperLocalConfiguration() {
        val envExample = File(projectRoot, ".env.example")
        assertTrue(".env.example must exist", envExample.exists())
        val content = envExample.readText()
        assertTrue("Must state .env.example is template", content.contains(".env.example = template"))
        assertTrue("Must state .env is developer-local secret", content.contains(".env         = developer-local"))
        assertTrue("Must instruct cp .env.example .env", content.contains("cp .env.example .env"))
        assertFalse("Must not contain real AIza key", content.contains("AIza"))
    }

    @Test
    fun secretsPluginPropertiesMechanismConfiguredForEnv() {
        val buildFile = File(projectRoot, "app/build.gradle.kts")
        val content = buildFile.readText()
        assertTrue("propertiesFileName must be .env", content.contains("propertiesFileName = \".env\""))
        assertTrue("defaultPropertiesFileName must be .env.example", content.contains("defaultPropertiesFileName = \".env.example\""))
        assertTrue("Secrets plugin is configured", content.contains("secrets {"))
        assertTrue("Firebase properties are loaded by the dedicated preparation task", File(projectRoot, "buildSrc/src/main/java/com/careflux/build/PrepareDebugFirebaseConfigTask.java").exists())
    }
}

