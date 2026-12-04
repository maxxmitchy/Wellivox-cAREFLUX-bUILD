package com.example

import com.example.work.MAX_INVENTORY_IMAGE_BYTES
import com.example.work.validateInventoryImageUpload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InventoryImageUploadValidationTest {
    @Test
    fun acceptsSupportedRasterImageTypesCaseInsensitively() {
        assertEquals("image/jpeg", validateInventoryImageUpload("IMAGE/JPEG", 1024L).getOrThrow())
        assertEquals("image/png", validateInventoryImageUpload("image/png; charset=binary", 1024L).getOrThrow())
        assertEquals("image/webp", validateInventoryImageUpload("image/webp", 1024L).getOrThrow())
        assertEquals("image/gif", validateInventoryImageUpload("image/gif", 1024L).getOrThrow())
    }

    @Test
    fun rejectsActiveOrUnsupportedImageFormats() {
        assertTrue(validateInventoryImageUpload("image/svg+xml", 1024L).isFailure)
        assertTrue(validateInventoryImageUpload("text/html", 1024L).isFailure)
        assertTrue(validateInventoryImageUpload(null, 1024L).isFailure)
    }

    @Test
    fun rejectsEmptyAndOversizedImages() {
        assertTrue(validateInventoryImageUpload("image/jpeg", 0L).isFailure)
        assertTrue(validateInventoryImageUpload("image/jpeg", MAX_INVENTORY_IMAGE_BYTES + 1L).isFailure)
        assertEquals("image/jpeg", validateInventoryImageUpload("image/jpeg", MAX_INVENTORY_IMAGE_BYTES).getOrThrow())
    }

    @Test
    fun allowsUnknownLengthWhenProviderCannotReportIt() {
        assertEquals("image/jpeg", validateInventoryImageUpload("image/jpeg", null).getOrThrow())
        assertEquals("image/jpeg", validateInventoryImageUpload("image/jpeg", -1L).getOrThrow())
    }
}
