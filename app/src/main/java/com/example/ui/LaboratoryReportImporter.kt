package com.example.ui

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class ImportedLabValue(
    val name: String,
    val value: String,
    val unit: String = "",
    val range: String = "",
    val flag: String = ""
)

internal data class ImportedLabDocument(
    val text: String,
    val values: List<ImportedLabValue>
)

/**
 * Local-only import. Text is extracted from office containers directly; PDFs and images use
 * on-device ML Kit OCR. Nothing is uploaded to a third-party extraction service.
 */
internal object LaboratoryReportImporter {
    private const val MAX_DOCUMENT_BYTES = 40 * 1024 * 1024
    private const val MAX_PDF_PAGES = 80

    suspend fun import(context: Context, uri: Uri, displayName: String): ImportedLabDocument {
        val resolver = context.contentResolver
        val extension = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (extension) {
            "csv" -> readBytes(resolver, uri).decodeToString().let(::fromDelimited)
            "xlsx" -> readBytes(resolver, uri).let { fromXlsx(it) }
            "docx" -> readBytes(resolver, uri).let { fromDocx(it) }
            "pptx" -> readBytes(resolver, uri).let { fromPptx(it) }
            "pdf" -> importPdf(context, resolver, uri)
            "jpg", "jpeg", "png" -> importImage(resolver, uri)
            // Legacy binary Office formats need a binary Office parser. Do not pretend that
            // accepting a picker URI means their contents have been extracted.
            "xls", "doc", "ppt" -> throw IllegalArgumentException(
                "This is a legacy .$extension Office file. Open it in Excel, Word or PowerPoint and save/export it as .xlsx, .docx or .pptx, then import that copy. The original file reference will remain attached."
            )
            else -> throw IllegalArgumentException("Unsupported file type. Choose PDF, JPG, PNG, CSV, XLSX, DOCX or PPTX.")
        }
    }

    fun fromDelimited(raw: String): ImportedLabDocument {
        val normalized = raw.removePrefix("\uFEFF").trim()
        require(normalized.isNotBlank()) { "The pasted CSV is empty." }
        val firstLine = normalized.lineSequence().firstOrNull().orEmpty()
        val tabCount = firstLine.count { it == '\t' }
        val commaCount = firstLine.count { it == ',' }
        val delimiter = if (tabCount > commaCount) '\t' else ','
        val rows = parseDelimitedRows(normalized, delimiter)
        val text = rows.joinToString("\n") { it.joinToString("\t") }
        val values = mapRowsToLabValues(rows)
        return ImportedLabDocument(text, values)
    }

    private fun parseDelimitedRows(input: String, delimiter: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < input.length) {
            val c = input[i]
            when {
                c == '"' && quoted && i + 1 < input.length && input[i + 1] == '"' -> {
                    cell.append('"'); i++
                }
                c == '"' -> quoted = !quoted
                c == delimiter && !quoted -> { row.add(cell.toString().trim()); cell.setLength(0) }
                (c == '\n' || c == '\r') && !quoted -> {
                    if (c == '\r' && i + 1 < input.length && input[i + 1] == '\n') i++
                    row.add(cell.toString().trim()); cell.setLength(0)
                    if (row.any { it.isNotBlank() }) rows.add(row)
                    row = mutableListOf()
                }
                else -> cell.append(c)
            }
            i++
        }
        row.add(cell.toString().trim())
        if (row.any { it.isNotBlank() }) rows.add(row)
        require(!quoted) { "The CSV has an unmatched quotation mark. Correct it and paste again." }
        require(rows.isNotEmpty()) { "No rows were found in the pasted content." }
        return rows
    }

    private fun mapRowsToLabValues(rows: List<List<String>>): List<ImportedLabValue> {
        val headerIndex = rows.indexOfFirst { row ->
            val h = row.map(::normalHeader)
            h.any { it in setOf("test", "analyte", "testname", "parameter", "investigation") } &&
                h.any { it in setOf("result", "value", "resultvalue", "observedvalue") }
        }
        if (headerIndex < 0) return emptyList()
        val headers = rows[headerIndex].map(::normalHeader)
        fun index(vararg names: String) = headers.indexOfFirst { it in names }
        val nameAt = index("test", "analyte", "testname", "parameter", "investigation")
        val valueAt = index("result", "value", "resultvalue", "observedvalue")
        val unitAt = index("unit", "units")
        val rangeAt = index("referenceinterval", "referencerange", "normalrange", "reference")
        val flagAt = index("flag", "labflag", "abnormalflag")
        return rows.drop(headerIndex + 1).mapNotNull { row ->
            val name = row.getOrNull(nameAt).orEmpty().trim()
            val value = row.getOrNull(valueAt).orEmpty().trim()
            if (name.isBlank() || value.isBlank()) null else ImportedLabValue(
                name = name, value = value,
                unit = row.getOrNull(unitAt).orEmpty().trim(),
                range = row.getOrNull(rangeAt).orEmpty().trim(),
                flag = row.getOrNull(flagAt).orEmpty().trim()
            )
        }
    }

    private fun normalHeader(value: String) = value.lowercase(Locale.ROOT)
        .replace(Regex("[^a-z0-9]"), "")

    private fun fromXlsx(bytes: ByteArray): ImportedLabDocument {
        val entries = unzipXml(bytes)
        val shared = entries["xl/sharedStrings.xml"]?.let { xml ->
            elements(xml, "si").map { si -> descendantsText(si, "t") }
        }.orEmpty()
        val sheetNames = entries.keys.filter { it.matches(Regex("xl/worksheets/sheet[0-9]+\\.xml")) }
            .sortedBy { it.substringAfter("sheet").substringBefore(".").toIntOrNull() ?: Int.MAX_VALUE }
        require(sheetNames.isNotEmpty()) { "No readable worksheet was found in this Excel file." }
        val rows = sheetNames.flatMap { name ->
            elements(entries.getValue(name), "row").map { row ->
                elements(row, "c").map { cell ->
                    val type = cell.getAttribute("t")
                    val raw = descendantsText(cell, "v")
                    if (type == "s") shared.getOrNull(raw.toIntOrNull() ?: -1).orEmpty() else raw
                }
            }.filter { row -> row.any { it.isNotBlank() } }
        }
        return fromRows(rows)
    }

    private fun fromDocx(bytes: ByteArray): ImportedLabDocument {
        val xml = unzipXml(bytes)["word/document.xml"]
            ?: throw IllegalArgumentException("The Word document has no readable document body.")
        val document = parseXml(xml)
        val body = document.getElementsByTagNameNS("*", "body").item(0) as? Element
            ?: throw IllegalArgumentException("The Word document body is empty.")
        val lines = mutableListOf<String>()
        fun walk(node: org.w3c.dom.Node) {
            if (node is Element && node.localName == "p") {
                val line = descendantsText(node, "t").trim()
                if (line.isNotBlank()) lines.add(line)
                return
            }
            val children = node.childNodes
            for (i in 0 until children.length) walk(children.item(i))
        }
        walk(body)
        val text = lines.joinToString("\n")
        return fromText(text)
    }

    private fun fromPptx(bytes: ByteArray): ImportedLabDocument {
        val entries = unzipXml(bytes)
        val slides = entries.keys.filter { it.matches(Regex("ppt/slides/slide[0-9]+\\.xml")) }
            .sortedBy { it.substringAfter("slide").substringBefore(".").toIntOrNull() ?: Int.MAX_VALUE }
        val text = slides.mapNotNull { name ->
            val xml = entries[name] ?: return@mapNotNull null
            elements(xml, "p").map { paragraph -> descendantsText(paragraph, "t") }
                .filter { it.isNotBlank() }.joinToString(" ")
        }.filter { it.isNotBlank() }.joinToString("\n")
        require(text.isNotBlank()) { "No readable slide text was found in this PowerPoint file." }
        return fromText(text)
    }

    private fun fromRows(rows: List<List<String>>): ImportedLabDocument {
        val text = rows.joinToString("\n") { it.joinToString("\t") }
        return ImportedLabDocument(text, mapRowsToLabValues(rows))
    }

    private fun fromText(text: String): ImportedLabDocument =
        ImportedLabDocument(text, mapRowsToLabValues(text.lineSequence().filter { it.isNotBlank() }
            .map { it.split('\t').ifEmpty { listOf(it) } }.toList()))

    private fun unzipXml(bytes: ByteArray): Map<String, String> {
        val result = linkedMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory && entry.name.endsWith(".xml") &&
                    (entry.name.startsWith("xl/") || entry.name.startsWith("word/") || entry.name.startsWith("ppt/"))) {
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break
                        if (out.size() + count > MAX_DOCUMENT_BYTES) throw IllegalArgumentException("The Office document is too large to import safely.")
                        out.write(buffer, 0, count)
                    }
                    result[entry.name] = out.toString(Charsets.UTF_8.name())
                }
                zip.closeEntry()
            }
        }
        return result
    }

    private fun parseXml(xml: String): org.w3c.dom.Document {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        return factory.newDocumentBuilder().parse(InputSource(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8))))
    }

    private fun elements(xml: String, tag: String): List<Element> {
        val document = parseXml(xml)
        val nodes = document.getElementsByTagNameNS("*", tag)
        return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
    }

    private fun elements(parent: Element, tag: String): List<Element> {
        val nodes = parent.getElementsByTagNameNS("*", tag)
        return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
    }

    private fun descendantsText(parent: Element, tag: String): String =
        elements(parent, tag).joinToString("") { it.textContent.orEmpty() }

    private fun readBytes(resolver: ContentResolver, uri: Uri): ByteArray {
        val input = resolver.openInputStream(uri) ?: throw IllegalArgumentException("Could not open the selected file.")
        input.use {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                if (out.size() + count > MAX_DOCUMENT_BYTES) throw IllegalArgumentException("The selected file exceeds the 40 MB import limit.")
                out.write(buffer, 0, count)
            }
            return out.toByteArray()
        }
    }

    private suspend fun importImage(resolver: ContentResolver, uri: Uri): ImportedLabDocument {
        val bitmap = resolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it) }
            ?: throw IllegalArgumentException("Could not read this image.")
        return try { fromText(recognize(bitmap)) } finally { bitmap.recycle() }
    }

    private suspend fun importPdf(context: Context, resolver: ContentResolver, uri: Uri): ImportedLabDocument {
        // Prefer selectable PDF text; scanned/image-only PDFs fall back to rendered-page OCR.
        val extractedText = runCatching {
            PDFBoxResourceLoader.init(context)
            resolver.openInputStream(uri)?.use { input ->
                PDDocument.load(input).use { document -> PDFTextStripper().getText(document).trim() }
            }.orEmpty()
        }.getOrDefault("")
        if (extractedText.isNotBlank()) return fromText(extractedText)
        val descriptor: ParcelFileDescriptor = resolver.openFileDescriptor(uri, "r")
            ?: throw IllegalArgumentException("Could not open this PDF.")
        descriptor.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                require(renderer.pageCount in 1..MAX_PDF_PAGES) { "PDF must contain between 1 and $MAX_PDF_PAGES pages." }
                val output = StringBuilder()
                for (pageIndex in 0 until renderer.pageCount) {
                    renderer.openPage(pageIndex).use { page ->
                        val scale = minOf(2f, 1800f / maxOf(page.width, page.height).toFloat())
                        val bitmap = Bitmap.createBitmap(
                            (page.width * scale).toInt().coerceAtLeast(1),
                            (page.height * scale).toInt().coerceAtLeast(1),
                            Bitmap.Config.ARGB_8888
                        )
                        try {
                            val matrix = Matrix().apply { postScale(scale, scale) }
                            page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            output.append(recognize(bitmap)).append('\n')
                        } finally { bitmap.recycle() }
                    }
                }
                val text = output.toString().trim()
                require(text.isNotBlank()) { "No readable text was detected. Try a clearer scan or paste CSV." }
                return fromText(text)
            }
        }
    }

    private suspend fun recognize(bitmap: Bitmap): String {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            suspendCancellableCoroutine { continuation ->
                recognizer.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { result ->
                        if (continuation.isActive) continuation.resume(result.text)
                    }
                    .addOnFailureListener { error ->
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
            }
        } finally { recognizer.close() }
    }
}
