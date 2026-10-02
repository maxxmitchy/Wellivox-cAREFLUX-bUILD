package com.example

import com.example.work.InventoryImageStorage
import com.example.work.InventoryImageSync
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InventoryImageSyncTest {
    private class FakeStorage(
        private val remoteUrl: String = "https://firebasestorage.googleapis.com/v0/b/test/o/inventory-images%2Fbranch-1%2Fglobal-1"
    ) : InventoryImageStorage {
        var uploadedUri: String? = null
        var uploadedBranch: String? = null
        var uploadedGlobalId: String? = null

        override suspend fun uploadLocalImage(localUri: String, branchId: String, globalId: String): Result<String> {
            uploadedUri = localUri
            uploadedBranch = branchId
            uploadedGlobalId = globalId
            return Result.success(remoteUrl)
        }
    }

    @Test
    fun remoteHttpsUri_isPreservedWithoutUpload() = runTest {
        val storage = FakeStorage()
        val payload = mutableMapOf<String, Any?>("imageUri" to "https://example.com/image.jpg")
        val result = InventoryImageSync.normalizeInventoryPayloadImage(payload, "branch-1", "global-1", storage)
        assertTrue(result.isSuccess)
        assertEquals("https://example.com/image.jpg", payload["imageUri"])
        assertEquals(null, storage.uploadedUri)
    }

    @Test
    fun localFileUri_isUploadedAndReplacedWithRemoteUrl() = runTest {
        val storage = FakeStorage()
        val localUri = "file:///data/user/0/com.example/files/img_123.jpg"
        val payload = mutableMapOf<String, Any?>("imageUri" to localUri)
        val result = InventoryImageSync.normalizeInventoryPayloadImage(payload, "branch-1", "global-1", storage)
        assertTrue(result.isSuccess)
        assertEquals(storage.remoteUrl, payload["imageUri"])
        assertEquals(localUri, storage.uploadedUri)
        assertEquals("branch-1", storage.uploadedBranch)
        assertEquals("global-1", storage.uploadedGlobalId)
    }

    @Test
    fun gsUri_isPreservedWithoutUpload() = runTest {
        val storage = FakeStorage()
        val gsUri = "gs://gen-lang-client-0437874007.firebasestorage.app/inventory-images/branch-1/global-1"
        val payload = mutableMapOf<String, Any?>("imageUri" to gsUri)
        val result = InventoryImageSync.normalizeInventoryPayloadImage(payload, "branch-1", "global-1", storage)
        assertTrue(result.isSuccess)
        assertEquals(gsUri, payload["imageUri"])
        assertEquals(null, storage.uploadedUri)
    }

    @Test
    fun unsupportedUriScheme_failsClosed() = runTest {
        val storage = FakeStorage()
        val httpUri = "http://insecure.example/image.jpg"
        val payload = mutableMapOf<String, Any?>("imageUri" to httpUri)
        val result = InventoryImageSync.normalizeInventoryPayloadImage(payload, "branch-1", "global-1", storage)
        assertTrue(result.isFailure)
        assertEquals(httpUri, payload["imageUri"])
        assertEquals(null, storage.uploadedUri)
    }

    @Test
    fun storagePath_isDeterministic() {
        assertEquals("inventory-images/branch-1/global-1", InventoryImageSync.storagePath("branch-1", "global-1"))
    }

    @Test
    fun uriClassification_isExplicit() {
        assertTrue(InventoryImageSync.isLocalUri("file:///tmp/image.jpg"))
        assertTrue(InventoryImageSync.isLocalUri("content://media/external/images/1"))
        assertFalse(InventoryImageSync.isLocalUri("https://example.com/image.jpg"))
        assertTrue(InventoryImageSync.isRemoteUri("https://example.com/image.jpg"))
        assertTrue(InventoryImageSync.isRemoteUri("gs://bucket/path"))
        assertFalse(InventoryImageSync.isRemoteUri("file:///tmp/image.jpg"))
    }
}
