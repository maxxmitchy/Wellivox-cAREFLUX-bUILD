package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import org.xml.sax.InputSource
import javax.xml.parsers.DocumentBuilderFactory

internal data class LaboratoryDocumentExtraction(val text: String, val format: String, val warnings: List<String> = emptyList())

/** Best-effort on-device transcription only; callers must present output for human review. */
internal object LaboratoryDocumentImporter {
    private const val MAX_SOURCE_BYTES = 25 * 1024 * 1024

    /** Reads at most limit + 1 bytes so oversized/zip-bomb inputs are rejected before unbounded allocation. */
    private fun readLimited(input: java.io.InputStream, limit: Int): ByteArray {
        require(limit >= 0) { "Import size limit exceeded." }
        val output = java.io.ByteArrayOutputStream(minOf(limit, 64 * 1024))
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= limit) { "Selected file exceeds the safe import size limit." }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun validateSourceSize(resolver: android.content.ContentResolver, uri: Uri) {
        val reportedSize = runCatching {
            resolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null }
        }.getOrNull()
        if (reportedSize != null) {
            require(reportedSize >= 0 && reportedSize <= MAX_SOURCE_BYTES.toLong()) {
                "Selected file exceeds the safe 25 MB import limit."
            }
        } else {
            resolver.openInputStream(uri)?.use { readLimited(it, MAX_SOURCE_BYTES) }
                ?: throw IllegalArgumentException("The selected file could not be opened.")
        }
    }

    fun extract(context: Context, uri: Uri): LaboratoryDocumentExtraction {
        val resolver = context.contentResolver
        validateSourceSize(resolver, uri)
        val mime = resolver.getType(uri).orEmpty().lowercase()
        val name = runCatching {
            resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else "" }.orEmpty()
        }.getOrDefault("")
        val ext = name.substringAfterLast('.', "").lowercase()
        val result = when {
            ext == "csv" || ext == "txt" || mime.startsWith("text/") ->
                LaboratoryDocumentExtraction(resolver.openInputStream(uri)?.use { input -> readLimited(input, MAX_SOURCE_BYTES).toString(Charsets.UTF_8) }.orEmpty(), "CSV/Text")
            ext == "pdf" || mime == "application/pdf" -> extractPdf(context, uri)
            mime.startsWith("image/") || ext in setOf("png", "jpg", "jpeg", "webp", "bmp") ->
                ocrImage(context, uri)
            ext in setOf("xlsx", "docx", "pptx") ->
                LaboratoryDocumentExtraction(extractOfficeXml(resolver.openInputStream(uri)?.use { readLimited(it, MAX_SOURCE_BYTES) } ?: byteArrayOf(), ext), ext.uppercase())
            ext in setOf("xls", "doc", "ppt") ->
                LaboratoryDocumentExtraction(extractLegacyOffice(
                    resolver.openInputStream(uri)?.use { readLimited(it, MAX_SOURCE_BYTES) } ?: byteArrayOf(), ext
                ), ext.uppercase(), listOf("Legacy Office extraction is best-effort; compare every value with the original document."))
            else -> throw IllegalArgumentException("Supported formats: PDF, image, CSV, XLSX, DOCX and PPTX.")
        }
        require(result.text.isNotBlank()) { "No readable text found. Try a clearer scan or enter results manually." }
        return result
    }

    private fun extractPdf(context: Context, uri: Uri): LaboratoryDocumentExtraction {
        val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IllegalArgumentException("The PDF could not be opened.")
        descriptor.use { pfd ->
            PdfRenderer(pfd).use { pdf ->
                require(pdf.pageCount in 1..80) { "PDF must contain between 1 and 80 pages." }
                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                try {
                    val output = StringBuilder()
                    for (index in 0 until pdf.pageCount) {
                        pdf.openPage(index).use { page ->
                            // Cap rendered pixels: a small PDF can declare extreme page dimensions.
                            val maxPixels = 12_000_000L
                            val requestedScale = (1800f / page.width).coerceAtMost(3f)
                            val pixelBoundScale = kotlin.math.sqrt(maxPixels.toDouble() / (page.width.toDouble() * page.height.toDouble())).toFloat()
                            val scale = minOf(requestedScale, pixelBoundScale)
                            val bitmapWidth = (page.width * scale).toInt().coerceAtLeast(1)
                            val bitmapHeight = (page.height * scale).toInt().coerceAtLeast(1)
                            require(bitmapWidth.toLong() * bitmapHeight.toLong() <= maxPixels) { "PDF page dimensions are too large to render safely." }
                            val bitmap = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888)
                            bitmap.eraseColor(Color.WHITE)
                            try {
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val text = Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0))).text
                                output.append("\n--- Page ").append(index + 1).append(" ---\n").append(text).append('\n')
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }
                    return LaboratoryDocumentExtraction(output.toString().trim(), "PDF OCR", listOf("OCR can misread values; compare all results with the original."))
                } finally { recognizer.close() }
            }
        }
    }

    private fun ocrImage(context: Context, uri: Uri): LaboratoryDocumentExtraction {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            ?: throw IllegalArgumentException("The selected image could not be opened.")
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "The selected image is invalid." }
        val maxPixels = 12_000_000L
        var sample = 1
        while ((bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > maxPixels) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IllegalArgumentException("The selected image could not be decoded.")
        try {
            require(bitmap.width.toLong() * bitmap.height.toLong() <= maxPixels) {
                "The selected image dimensions are too large to process safely."
            }
            return ocr(context, InputImage.fromBitmap(bitmap, 0), "Image OCR")
        } finally {
            bitmap.recycle()
        }
    }
    private fun ocr(context: Context, image: InputImage, format: String): LaboratoryDocumentExtraction {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            LaboratoryDocumentExtraction(Tasks.await(recognizer.process(image)).text, format, listOf("OCR can misread values; compare all results with the original."))
        } finally { recognizer.close() }
    }

    private fun extractLegacyOffice(bytes: ByteArray, ext: String): String {
        require(bytes.isNotEmpty()) { "Selected document is empty or unavailable." }
        require(bytes.size <= MAX_SOURCE_BYTES) { "Office file exceeds the 25 MB import limit." }
        val text = when (ext) {
            "xls" -> org.apache.poi.hssf.extractor.ExcelExtractor(
                org.apache.poi.hssf.usermodel.HSSFWorkbook(ByteArrayInputStream(bytes))
            ).use { it.text }
            "doc" -> org.apache.poi.hwpf.extractor.WordExtractor(
                org.apache.poi.hwpf.HWPFDocument(ByteArrayInputStream(bytes))
            ).use { it.text }
            "ppt" -> org.apache.poi.hslf.usermodel.HSLFSlideShow(ByteArrayInputStream(bytes)).use { show ->
                show.slides.joinToString("\\n") { slide ->
                    slide.shapes.filterIsInstance<org.apache.poi.hslf.usermodel.HSLFTextShape>()
                        .joinToString("\\n") { shape -> shape.text.orEmpty() }
                }
            }
            else -> throw IllegalArgumentException("Unsupported legacy Office format: .$ext")
        }
        require(text.length <= 1_000_000) { "Extracted Office text is too large to review safely." }
        return text
    }
    private fun extractOfficeXml(bytes: ByteArray, ext: String): String {
        require(bytes.isNotEmpty()) { "Selected document is empty or unavailable." }
        require(bytes.size <= 25 * 1024 * 1024) { "Office file exceeds the 25 MB import limit." }
        val entries = linkedMapOf<String, ByteArray>()
        var totalExpandedBytes = 0
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory && entry.name.endsWith(".xml")) {
                    val remainingTotal = 20 * 1024 * 1024 - totalExpandedBytes
                    require(remainingTotal > 0) {
                        "Office file contains too much expanded XML and cannot be imported safely."
                    }
                    val content = readLimited(zip, minOf(8 * 1024 * 1024, remainingTotal))
                    totalExpandedBytes += content.size
                    entries[entry.name] = content
                }
                zip.closeEntry()
            }
        }
        fun xmlText(path: String): String {
            val raw = entries[path]?.toString(Charsets.UTF_8) ?: return ""
            val factory = DocumentBuilderFactory.newInstance()
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            return factory.newDocumentBuilder().parse(InputSource(java.io.StringReader(raw))).documentElement.textContent.orEmpty()
        }
        return when (ext) {
            "docx" -> xmlText("word/document.xml")
            "pptx" -> entries.keys.filter { it.matches(Regex("ppt/slides/slide[0-9]+\\.xml")) }.sorted().joinToString("\n") { xmlText(it) }
            "xlsx" -> {
                val shared = entries["xl/sharedStrings.xml"]?.toString(Charsets.UTF_8)?.let { raw ->
                    Regex("<si(?:\\s[^>]*)?>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(raw).map { m ->
                        Regex("<t(?:\\s[^>]*)?>(.*?)</t>", RegexOption.DOT_MATCHES_ALL)
                            .findAll(m.groupValues[1]).joinToString("") { unescape(it.groupValues[1]) }
                    }.toList()
                }.orEmpty()
                val sheets = entries.keys.filter {
                    it.matches(Regex("xl/worksheets/sheet[0-9]+\\.xml"))
                }.sortedBy { it.substringAfter("sheet").substringBefore(".").toIntOrNull() ?: Int.MAX_VALUE }
                require(sheets.isNotEmpty()) { "No readable worksheet was found in this XLSX." }
                sheets.joinToString("\n") { sheetPath ->
                    val sheet = entries[sheetPath]?.toString(Charsets.UTF_8).orEmpty()
                    fun columnIndex(reference: String): Int {
                        val letters = reference.takeWhile { it.isLetter() }
                        var index = 0
                        for (letter in letters) index = index * 26 + (letter.uppercaseChar() - 'A' + 1)
                        return (index - 1).coerceAtLeast(0)
                    }
                    val rows = Regex("<row(?:\\s[^>]*)?>(.*?)</row>", RegexOption.DOT_MATCHES_ALL)
                        .findAll(sheet).map { row ->
                            val values = sortedMapOf<Int, String>()
                            Regex("<c([^>]*)>(.*?)</c>", RegexOption.DOT_MATCHES_ALL)
                                .findAll(row.groupValues[1]).forEach { cell ->
                                    val attrs = cell.groupValues[1]
                                    val body = cell.groupValues[2]
                                    val ref = Regex("\\br=\"([A-Z]+)[0-9]+\"").find(attrs)?.groupValues?.get(1)
                                    val col = ref?.let(::columnIndex) ?: values.size
                                    val value = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL)
                                        .find(body)?.groupValues?.get(1).orEmpty()
                                    val resolved = when {
                                        attrs.contains("t=\"s\"") ->
                                            shared.getOrNull(value.toIntOrNull() ?: -1).orEmpty()
                                        attrs.contains("t=\"inlineStr\"") ->
                                            Regex("<t(?:\\s[^>]*)?>(.*?)</t>", RegexOption.DOT_MATCHES_ALL)
                                                .find(body)?.groupValues?.get(1)?.let(::unescape).orEmpty()
                                        attrs.contains("t=\"str\"") -> unescape(value)
                                        else -> Regex("<t(?:\\s[^>]*)?>(.*?)</t>", RegexOption.DOT_MATCHES_ALL)
                                            .find(body)?.groupValues?.get(1)?.let(::unescape) ?: unescape(value)
                                    }
                                    values[col] = resolved
                                }
                            if (values.isEmpty()) "" else (0..values.lastKey()).joinToString(", ") { values[it].orEmpty() }
                        }.filter(String::isNotEmpty).toList()
                    rows.joinToString("\n")
                }
            }
            else -> ""
        }.trim()
    }

    private fun unescape(s: String) = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
}
