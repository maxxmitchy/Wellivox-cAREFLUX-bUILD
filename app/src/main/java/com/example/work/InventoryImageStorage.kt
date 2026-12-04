package com.example.work

import android.content.Context
import android.net.Uri
import com.google.android.gms.tasks.Task
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageMetadata
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val MAX_INVENTORY_IMAGE_BYTES: Long = 12L * 1024L * 1024L

internal fun validateInventoryImageUpload(
    contentType: String?,
    sizeBytes: Long?
): Result<String> {
    val normalizedType = contentType
        ?.substringBefore(';')
        ?.trim()
        ?.lowercase()
        .orEmpty()
    val allowedTypes = setOf("image/jpeg", "image/png", "image/webp", "image/gif")
    if (normalizedType !in allowedTypes) {
        return Result.failure(IllegalArgumentException("Unsupported inventory image content type."))
    }
    if (sizeBytes != null && sizeBytes == 0L) {
        return Result.failure(IllegalArgumentException("Inventory image is empty."))
    }
    if (sizeBytes != null && sizeBytes > MAX_INVENTORY_IMAGE_BYTES) {
        return Result.failure(IllegalArgumentException("Inventory image exceeds the 12 MiB upload limit."))
    }
    return Result.success(normalizedType)
}

internal interface InventoryImageStorage {
    suspend fun uploadLocalImage(
        localUri: String,
        branchId: String,
        globalId: String
    ): Result<String>
}

internal object InventoryImageSync {
    fun isRemoteUri(uri: String?): Boolean {
        val value = uri?.trim().orEmpty()
        return value.startsWith("https://", ignoreCase = true) ||
            value.startsWith("gs://", ignoreCase = true)
    }

    fun isLocalUri(uri: String?): Boolean {
        val value = uri?.trim().orEmpty()
        return value.startsWith("file://", ignoreCase = true) ||
            value.startsWith("content://", ignoreCase = true)
    }

    fun storagePath(branchId: String, globalId: String): String {
        require(branchId.isNotBlank()) { "Inventory image branchId is required" }
        require(globalId.isNotBlank()) { "Inventory image globalId is required" }
        require('/' !in branchId && '/' !in globalId) {
            "Inventory image identity must not contain '/'"
        }
        return "inventory-images/$branchId/$globalId"
    }

    suspend fun normalizeInventoryPayloadImage(
        payload: MutableMap<String, Any?>,
        branchId: String,
        globalId: String,
        storage: InventoryImageStorage
    ): Result<Unit> {
        val imageUri = (payload["imageUri"] as? String)?.trim().orEmpty()
        if (imageUri.isBlank() || isRemoteUri(imageUri)) return Result.success(Unit)
        if (!isLocalUri(imageUri)) {
            return Result.failure(IllegalArgumentException("Unsupported inventory image URI scheme: $imageUri"))
        }
        return storage.uploadLocalImage(imageUri, branchId, globalId).fold(
            onSuccess = { remoteUri ->
                payload["imageUri"] = remoteUri
                Result.success(Unit)
            },
            onFailure = { error -> Result.failure(error) }
        )
    }
}

internal class FirebaseInventoryImageStorage(
    private val context: Context
) : InventoryImageStorage {
    override suspend fun uploadLocalImage(
        localUri: String,
        branchId: String,
        globalId: String
    ): Result<String> = runCatching {
        val uri = Uri.parse(localUri)
        val reference = FirebaseStorage.getInstance()
            .reference
            .child(InventoryImageSync.storagePath(branchId, globalId))
        val detectedContentType = context.contentResolver.getType(uri) ?: "image/jpeg"
        val sizeBytes = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
            descriptor.length.takeIf { it >= 0L }
        }
        val contentType = validateInventoryImageUpload(detectedContentType, sizeBytes).getOrThrow()
        val metadata = StorageMetadata.Builder().setContentType(contentType).build()
        reference.putFile(uri, metadata).awaitTask()
        reference.downloadUrl.awaitTask().toString()
    }

    private suspend fun <T> Task<T>.awaitTask(): T =
        suspendCancellableCoroutine { continuation ->
            addOnSuccessListener { value ->
                if (continuation.isActive) continuation.resume(value)
            }
            addOnFailureListener { error ->
                if (continuation.isActive) continuation.resumeWithException(error)
            }
            addOnCanceledListener {
                if (continuation.isActive) continuation.cancel()
            }
        }
}
