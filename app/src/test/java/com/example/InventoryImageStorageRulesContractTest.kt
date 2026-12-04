package com.example

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class InventoryImageStorageRulesContractTest {
    @Test
    fun firebaseRulesMatchClientImageTypesAndEnforceTheUploadBoundary() {
        val rulesCandidates = listOf(File("storage.rules"), File("../storage.rules"))
        val sourceCandidates = listOf(
            File("src/main/java/com/example/work/InventoryImageStorage.kt"),
            File("app/src/main/java/com/example/work/InventoryImageStorage.kt"),
            File("../app/src/main/java/com/example/work/InventoryImageStorage.kt")
        )
        val rulesFile = rulesCandidates.firstOrNull { it.exists() }
            ?: error("storage.rules was not found")
        val sourceFile = sourceCandidates.firstOrNull { it.exists() }
            ?: error("InventoryImageStorage.kt was not found")
        val rules = rulesFile.readText()
        val source = sourceFile.readText()

        listOf("image/jpeg", "image/png", "image/webp", "image/gif").forEach { type ->
            assertTrue("Storage rules must allow $type", rules.contains(type))
            assertTrue("Client validation must allow $type", source.contains(type))
        }
        assertFalse("Storage rules must not allow arbitrary image MIME types", rules.contains("contentType.matches('image/.*')"))
        assertTrue(rules.contains("request.resource.size < 10 * 1024 * 1024"))
        assertTrue(source.contains("9L * 1024L * 1024L"))
    }
}
