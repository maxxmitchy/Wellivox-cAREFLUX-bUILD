package com.example.ui

import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.tasks.await
import com.google.firebase.storage.FirebaseStorage
import org.json.JSONObject

@Composable
fun LaboratoryResultsPanel(
    patient: Customer,
    branchId: String,
    actorUid: String,
    repository: PharmacyRepository,
    modifier: Modifier = Modifier
) {
    val reports by repository.observeLaboratoryReports(branchId, patient.id).collectAsState(initial = emptyList())
    var showEditor by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<LaboratoryReport?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Laboratory results", fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = Color(0xFFEFF7FC))
                Text(if (reports.isEmpty()) "No reports yet" else "${reports.size} ${if (reports.size == 1) "report" else "reports"}", fontSize = 10.sp, color = Color(0xFF8DA2B2))
            }
            TextButton(
                onClick = { showEditor = true },
                modifier = Modifier.heightIn(min = 34.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF7DE9F2))
            ) { Text("＋ Add report", fontSize = 10.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) }
        }
        // This panel is embedded in the vertically scrollable patient detail sheet.
        // Keep report rows non-lazy so no nested vertical scroll container is measured
        // with unbounded height by the sheet's scroll parent.
        if (reports.isEmpty()) {
            Row(
                Modifier.fillMaxWidth().background(Color(0xFF0A1825), RoundedCornerShape(13.dp))
                    .border(1.dp, Color(0xFF142B3D), RoundedCornerShape(13.dp)).padding(12.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(Modifier.size(32.dp).background(Color(0xFF102C3B), RoundedCornerShape(10.dp)), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    Text("⌁", color = Color(0xFF6BDCEA), fontSize = 16.sp)
                }
                Column(Modifier.weight(1f)) {
                    Text("No laboratory reports", fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = Color(0xFFEAF4FA))
                    Text("Reports added for this patient will appear here.", fontSize = 10.sp, color = Color(0xFF8DA2B2), modifier = Modifier.padding(top = 3.dp))
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                reports.forEach { report ->
                    Column(
                        Modifier.fillMaxWidth().background(Color(0xFF0B1A28), RoundedCornerShape(13.dp))
                            .border(1.dp, Color(0xFF1A3447), RoundedCornerShape(13.dp)).padding(12.dp)
                    ) {
                        Text(report.reportType.ifBlank { "Laboratory report" }, fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = Color(0xFFEAF4FA))
                        Text(report.laboratoryName.ifBlank { "Laboratory not specified" }, fontSize = 10.sp, color = Color(0xFF8DA2B2), modifier = Modifier.padding(top = 3.dp))
                        Text("Status: ${report.status.replace('_', ' ')}", fontSize = 10.sp, color = Color(0xFFBDCBD4), modifier = Modifier.padding(top = 4.dp))
                        if (report.accessionNumber.isNotBlank()) Text("Accession: ${report.accessionNumber}", fontSize = 10.sp, color = Color(0xFF8DA2B2))
                        TextButton(onClick = { selected = report }, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 3.dp)) { Text("View report", fontSize = 10.sp, color = Color(0xFF7DE9F2)) }
                    }
                }
            }
        }
    }
    if (showEditor) LabReportEditor(patient, branchId, actorUid, repository) { showEditor = false }
    selected?.let { report ->
        val results by repository.observeLaboratoryResults(branchId, report.globalId).collectAsState(initial = emptyList())
        val auditEvents by repository.observeLaboratoryAuditEvents(branchId, report.globalId).collectAsState(initial = emptyList())
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(report.reportType.ifBlank { "Laboratory report" }) },
            text = { Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) { Text("Status: ${report.status}"); Text("Source: ${if (report.sourceDocumentUri.startsWith("laboratory-reports/")) "Secure cloud copy available" else report.sourceDocumentUri.ifBlank { "Not supplied" }}"); if (report.sourceDocumentUri.startsWith("laboratory-reports/")) TextButton(onClick = { scope.launch { runCatching { FirebaseStorage.getInstance().reference.child(report.sourceDocumentUri).downloadUrl.await() }.onSuccess { url -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url)) }.onFailure { Toast.makeText(context, "Could not open source document.", Toast.LENGTH_SHORT).show() } }.onFailure { Toast.makeText(context, "Original source is unavailable or access was denied.", Toast.LENGTH_LONG).show() } } }) { Text("Open original source") }; if (report.sourceDocumentSha256.isNotBlank()) Text("Source SHA-256: ${report.sourceDocumentSha256}", style = MaterialTheme.typography.bodySmall); Text("Results", style = MaterialTheme.typography.titleSmall); if (results.isEmpty()) Text("No structured results saved."); results.forEach { Text("${it.analyte}: ${it.originalValue} ${it.unit} — ref: ${it.referenceRange}") }; Divider(); Text("Audit history", style = MaterialTheme.typography.titleSmall); if (auditEvents.isEmpty()) Text("No audit events recorded."); auditEvents.forEach { Text("${it.action} · ${it.actorUid} · ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it.occurredAt))}", style = MaterialTheme.typography.bodySmall) } } },
            confirmButton = {
                Row {
                    if (report.status == LaboratoryReport.STATUS_DRAFT && actorUid.isNotBlank()) {
                        TextButton(onClick = {
                            scope.launch {
                                runCatching {
                                    repository.submitLaboratoryReportForVerification(
                                        branchId, report.globalId, actorUid,
                                        "Submitted for independent source-document verification",
                                        reportOutbox(report.copy(
                                            status = LaboratoryReport.STATUS_PENDING_VERIFICATION,
                                            updatedAt = System.currentTimeMillis(),
                                            version = report.version + 1
                                        ), actorUid),
                                        auditOutbox(report, actorUid, "SUBMITTED_FOR_VERIFICATION")
                                    )
                                }.onFailure { /* The draft remains available for retry. */ }
                                selected = null
                            }
                        }) { Text("Submit") }
                    }
                    if (report.status == LaboratoryReport.STATUS_PENDING_VERIFICATION &&
                        actorUid.isNotBlank() && actorUid != report.originatingUserUid) {
                        TextButton(onClick = {
                            scope.launch {
                                runCatching {
                                    val now = System.currentTimeMillis()
                                    repository.verifyLaboratoryReport(
                                        branchId, report.globalId, actorUid,
                                        "Independently checked against original source",
                                        reportOutbox(report.copy(
                                            status = LaboratoryReport.STATUS_VERIFIED,
                                            verifiedByUid = actorUid,
                                            verifiedAt = now,
                                            updatedAt = now,
                                            version = report.version + 1
                                        ), actorUid),
                                        auditOutbox(report, actorUid, "VERIFIED")
                                    )
                                }.onFailure { /* Keep the report available for retry. */ }
                                selected = null
                            }
                        }) { Text("Verify") }
                    }
                    TextButton(onClick = { selected = null }) { Text("Close") }
                }
            }
        )
    }
}

@Composable
private fun LabReportEditor(
    patient: Customer,
    branchId: String,
    actorUid: String,
    repository: PharmacyRepository,
    onDismiss: () -> Unit
) {
    var lab by remember { mutableStateOf("") }
    var type by remember { mutableStateOf("") }
    var accession by remember { mutableStateOf("") }
    var specimen by remember { mutableStateOf("") }
    var sourceUri by remember { mutableStateOf("") }
    val context = LocalContext.current
    val documentPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            sourceUri = uri.toString()
        }
    }
    var sourceText by remember { mutableStateOf("") }
    var showCsvImport by remember { mutableStateOf(false) }
    var csvText by remember { mutableStateOf("") }
    var extracting by remember { mutableStateOf(false) }
    var extractionMessage by remember { mutableStateOf<String?>(null) }
    var analytes by remember { mutableStateOf(listOf(LabAnalyteDraft())) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add laboratory report") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Patient: ${patient.name}", style = MaterialTheme.typography.labelMedium)
                OutlinedTextField(lab, { lab = it }, label = { Text("Laboratory") }, singleLine = true)
                OutlinedTextField(type, { type = it }, label = { Text("Report type (FBC, EUCR, MCS…)") }, singleLine = true)
                OutlinedTextField(accession, { accession = it }, label = { Text("Accession number") }, singleLine = true)
                OutlinedTextField(specimen, { specimen = it }, label = { Text("Specimen") }, singleLine = true)
                OutlinedTextField(sourceUri, { sourceUri = it }, label = { Text("Original PDF/image URI") }, singleLine = true)
                OutlinedButton(onClick = { documentPicker.launch(arrayOf(
                    "application/pdf", "image/*", "text/*", "text/csv",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                )) }) { Text("Choose original report") }
                Text("Supported: PDF/scanned PDF, images, CSV/TXT, XLSX, DOCX and PPTX. Convert legacy XLS/DOC/PPT files before importing.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                Text("Original retained as the reference. Check all imported values before saving.", style = MaterialTheme.typography.bodySmall)
                Text("Only paste report text into an AI service approved for patient data. Remove patient identifiers first.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                OutlinedButton(
                    enabled = sourceUri.isNotBlank() && !extracting,
                    onClick = {
                        extracting = true
                        extractionMessage = null
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    LaboratoryDocumentImporter.extract(context, android.net.Uri.parse(sourceUri))
                                }
                            }.onSuccess { extracted ->
                                sourceText = extracted.text
                                if (extracted.format == "CSV/Text" || extracted.format == "XLSX") {
                                    val rows = parseLaboratoryCsv(extracted.text)
                                    if (rows.isNotEmpty()) analytes = rows
                                }
                                extractionMessage = "${extracted.format}: text extracted. Review the transcription and every result against the original. " + extracted.warnings.joinToString(" ")
                            }.onFailure { e ->
                                extractionMessage = e.message ?: "Could not extract this document."
                            }
                            extracting = false
                        }
                    }
                ) { Text(if (extracting) "Extracting…" else "Extract text for review") }
                extractionMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showCsvImport = true }) { Text("Paste / import CSV") }
                    OutlinedButton(onClick = {
                        val prompt = buildLaboratoryExtractionPrompt(type)
                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Careflux lab extraction prompt", prompt))
                        Toast.makeText(context, "AI extraction prompt copied", Toast.LENGTH_SHORT).show()
                    }) { Text("Copy AI prompt") }
                }
                OutlinedTextField(sourceText, { sourceText = it }, label = { Text("Source report text") }, minLines = 2)
                Divider()
                Text("Analytes / results")
                analytes.forEachIndexed { index, row ->
                    Text("Result ${index + 1}", style = MaterialTheme.typography.labelMedium)
                    OutlinedTextField(row.name, { value -> analytes = analytes.toMutableList().also { it[index] = row.copy(name = value) } }, label = { Text("Test / analyte") }, singleLine = true)
                    OutlinedTextField(row.value, { value -> analytes = analytes.toMutableList().also { it[index] = row.copy(value = value) } }, label = { Text("Result exactly as printed") }, singleLine = true)
                    OutlinedTextField(row.unit, { value -> analytes = analytes.toMutableList().also { it[index] = row.copy(unit = value) } }, label = { Text("Unit") }, singleLine = true)
                    OutlinedTextField(row.range, { value -> analytes = analytes.toMutableList().also { it[index] = row.copy(range = value) } }, label = { Text("Reference interval") }, singleLine = true)
                    OutlinedTextField(row.flag, { value -> analytes = analytes.toMutableList().also { it[index] = row.copy(flag = value) } }, label = { Text("Original lab flag (optional)") }, singleLine = true)
                    if (analytes.size > 1) TextButton(onClick = { analytes = analytes.filterIndexed { rowIndex, _ -> rowIndex != index } }) { Text("Remove result") }
                    Divider()
                }
                OutlinedButton(onClick = { analytes = analytes + LabAnalyteDraft() }) { Text("Add another analyte") }
                Text("Saved reports remain drafts until independently verified against the original source.", style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(enabled = !saving, onClick = {
                if (!branchId.matches(Regex("[A-Za-z0-9_-]{1,128}")) || actorUid.isBlank() || type.isBlank() || analytes.isEmpty() || analytes.any { it.name.isBlank() || it.value.isBlank() } || patient.globalId.isBlank()) {
                    error = "A valid active branch, signed-in actor, report type, analyte and result are required."
                } else {
                    saving = true
                    scope.launch {
                        var uploadedSourcePath = ""
                        runCatching {
                            val now = System.currentTimeMillis()
                            val reportId = java.util.UUID.randomUUID().toString()
                            val sourceHash = withContext(Dispatchers.IO) { sha256ForUri(context, sourceUri) }
                            require(sourceUri.isBlank() || sourceHash.isNotBlank()) { "Could not calculate the source document integrity hash. Re-select the original file and retry." }
                            val storedSourceUri = if (sourceUri.isBlank()) {
                                ""
                            } else {
                                val source = android.net.Uri.parse(sourceUri)
                                require(source.scheme == "content" || source.scheme == "file") {
                                    "Choose the original document again before saving so it can be stored securely."
                                }
                                val storagePath = "laboratory-reports/$branchId/$reportId/source"
                                uploadedSourcePath = storagePath
                                val resolvedMime = context.contentResolver.getType(source)
                                val displayName = context.contentResolver.query(
                                    source, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null
                                )?.use { cursor ->
                                    if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
                                }.orEmpty()
                                val extension = displayName.substringAfterLast('.', "").lowercase()
                                val inferredMime = when (extension) {
                                    "pdf" -> "application/pdf"
                                    "csv" -> "text/csv"
                                    "txt" -> "text/plain"
                                    "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                                    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                                    "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                                    "png" -> "image/png"
                                    "jpg", "jpeg" -> "image/jpeg"
                                    "webp" -> "image/webp"
                                    "bmp" -> "image/bmp"
                                    else -> null
                                }
                                val sourceMime = resolvedMime?.takeIf { it.isNotBlank() } ?: inferredMime
                                    ?: error("The original file type could not be identified. Re-select a supported PDF, image, CSV/TXT, XLSX, DOCX or PPTX file.")
                                val metadata = com.google.firebase.storage.StorageMetadata.Builder()
                                    .setContentType(sourceMime)
                                    .build()
                                val input = context.contentResolver.openInputStream(source)
                                    ?: error("Could not reopen original source")
                                input.use { stream ->
                                    FirebaseStorage.getInstance().reference.child(storagePath)
                                        .putStream(stream, metadata)
                                        .await()
                                }
                                storagePath
                            }
                            val report = LaboratoryReport(
                                globalId = reportId,
                                customerId = patient.id, customerGlobalId = patient.globalId,
                                branchId = branchId, originatingUserUid = actorUid,
                                laboratoryName = lab.trim(), reportType = type.trim(),
                                accessionNumber = accession.trim(), specimenType = specimen.trim(),
                                reportedAt = now, sourceDocumentUri = storedSourceUri,
                                sourceDocumentSha256 = sourceHash,
                                sourceText = sourceText.trim()
                            )
                            val results = analytes.map { row ->
                                LaboratoryResult(
                                    reportGlobalId = report.globalId, customerId = patient.id,
                                    customerGlobalId = patient.globalId, branchId = branchId,
                                    analyte = row.name.trim(), originalValue = row.value.trim(),
                                    numericValue = row.value.trim().toDoubleOrNull(), unit = row.unit.trim(),
                                    referenceRange = row.range.trim(), originalFlag = row.flag.trim(),
                                    specimen = specimen.trim()
                                )
                            }
                            val audit = LaboratoryAuditEvent(
                                reportGlobalId = report.globalId, customerId = patient.id,
                                branchId = branchId, actorUid = actorUid, action = "DRAFT_CREATED"
                            )
                            repository.createLaboratoryDraft(
                                report, results, audit,
                                reportOutbox(report, actorUid), results.map { resultOutbox(it, actorUid) },
                                auditOutbox(report, actorUid, "DRAFT_CREATED")
                            )
                            // Duplicate accession/transaction IDs may be treated as idempotent
                            // success by the DAO without inserting this newly generated report.
                            // Confirm our UUID exists before treating the upload as committed.
                            require(repository.getLaboratoryReport(branchId, reportId) != null) {
                                "A report with this accession number or transaction ID already exists. Review the existing report before importing again."
                            }
                        }.onSuccess {
                            onDismiss()
                        }.onFailure {
                            if (uploadedSourcePath.isNotBlank()) {
                                runCatching {
                                    FirebaseStorage.getInstance().reference.child(uploadedSourcePath).delete().await()
                                }
                            }
                            error = it.message ?: "Could not save draft."
                            saving = false
                        }
                    }
                }
            }) { Text(if (saving) "Saving…" else "Save draft") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
    if (showCsvImport) {
        AlertDialog(
            onDismissRequest = { showCsvImport = false },
            title = { Text("Import results from CSV") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Columns: Test, Result, Unit, Reference range, Flag. A header row is optional.")
                    OutlinedTextField(
                        value = csvText, onValueChange = { csvText = it },
                        label = { Text("Paste CSV") }, minLines = 5, maxLines = 10,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val rows = parseLaboratoryCsv(csvText)
                    if (rows.isEmpty()) error = "No usable rows. Each row needs a test name and result."
                    else {
                        analytes = rows
                        showCsvImport = false
                        error = "Imported ${rows.size} row(s). Review every value against the original report."
                    }
                }) { Text("Load rows for review") }
            },
            dismissButton = { TextButton(onClick = { showCsvImport = false }) { Text("Cancel") } }
        )
    }
}

internal fun parseLaboratoryCsv(raw: String): List<LabAnalyteDraft> {
    // Parse character-by-character so commas and newlines inside quoted cells are preserved.
    // Doubled quotes inside a quoted cell represent one literal quote.
    val records = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val cell = StringBuilder()
    var quoted = false
    var malformed = false
    var i = 0
    while (i < raw.length) {
        val ch = raw[i]
        when {
            ch == '"' && quoted && i + 1 < raw.length && raw[i + 1] == '"' -> {
                cell.append('"'); i++
            }
            ch == '"' -> quoted = !quoted
            ch == ',' && !quoted -> {
                row += cell.toString().trim()
                cell.setLength(0)
            }
            (ch == '\n' || ch == '\r') && !quoted -> {
                if (ch == '\r' && i + 1 < raw.length && raw[i + 1] == '\n') i++
                row += cell.toString().trim()
                if (row.any { it.isNotBlank() }) records += row
                row = mutableListOf()
                cell.setLength(0)
            }
            else -> cell.append(ch)
        }
        i++
    }
    if (quoted) malformed = true
    if (malformed) return emptyList()
    row += cell.toString().trim()
    if (row.any { it.isNotBlank() }) records += row
    val data = records.dropWhile { record ->
        record.firstOrNull().orEmpty().trim().trim('"').lowercase() in
            setOf("test", "analyte", "name", "parameter")
    }
    return data.mapNotNull { cells ->
        if (cells.size < 2 || cells[0].isBlank() || cells[1].isBlank()) null
        else LabAnalyteDraft(
            cells[0], cells[1], cells.getOrElse(2) { "" },
            cells.getOrElse(3) { "" }, cells.getOrElse(4) { "" }
        )
    }
}

private fun buildLaboratoryExtractionPrompt(reportType: String) = """
You are assisting with transcription of a laboratory report for CAREflux.
Do not include or infer patient identifiers.
Report type: $reportType
Extract only values explicitly present in the source. Do not diagnose, infer missing values, convert units, or invent reference ranges. Preserve result text, units, reference intervals and flags exactly. Leave missing fields blank.
Return CSV columns: Test,Result,Unit,Reference range,Flag
SOURCE TEXT:
[PASTE DE-IDENTIFIED REPORT TEXT HERE]
This is an unverified transcription. Staff must compare every row against the original before saving or verification.
""".trimIndent()

internal data class LabAnalyteDraft(val name: String = "", val value: String = "", val unit: String = "", val range: String = "", val flag: String = "")

private fun reportOutbox(report: LaboratoryReport, actor: String) = SyncOutboxRecord(
    branchId = report.branchId, entityType = "LABORATORY_REPORT", entityId = report.globalId,
    operationType = "UPSERT", clientTransactionId = report.clientTransactionId, originatingUserUid = actor,
    payloadJson = JSONObject().apply {
        put("globalId", report.globalId); put("clientTransactionId", report.clientTransactionId)
        put("customerId", report.customerId); put("customerGlobalId", report.customerGlobalId)
        put("branchId", report.branchId); put("originatingUserUid", report.originatingUserUid)
        put("laboratoryName", report.laboratoryName); put("reportType", report.reportType)
        put("accessionNumber", report.accessionNumber); put("specimenType", report.specimenType)
        put("collectedAt", report.collectedAt); put("reportedAt", report.reportedAt); put("sourceDocumentUri", report.sourceDocumentUri)
        put("sourceDocumentSha256", report.sourceDocumentSha256); put("sourceText", report.sourceText)
        put("status", report.status); put("verifiedByUid", report.verifiedByUid); put("verifiedAt", report.verifiedAt); put("amendmentOfGlobalId", report.amendmentOfGlobalId); put("createdAt", report.createdAt); put("updatedAt", report.updatedAt); put("version", report.version)
    }.toString()
)

private fun resultOutbox(result: LaboratoryResult, actor: String) = SyncOutboxRecord(
    branchId = result.branchId, entityType = "LABORATORY_RESULT", entityId = result.globalId,
    operationType = "UPSERT", originatingUserUid = actor,
    payloadJson = JSONObject().apply {
        put("globalId", result.globalId); put("reportGlobalId", result.reportGlobalId)
        put("customerId", result.customerId); put("customerGlobalId", result.customerGlobalId); put("branchId", result.branchId)
        put("analyte", result.analyte); put("originalValue", result.originalValue)
        put("numericValue", result.numericValue); put("unit", result.unit)
        put("referenceRange", result.referenceRange); put("originalFlag", result.originalFlag)
        put("specimen", result.specimen); put("method", result.method); put("notes", result.notes); put("createdAt", result.createdAt)
    }.toString()
)
private fun auditOutbox(report: LaboratoryReport, actor: String, action: String) = SyncOutboxRecord(
    branchId = report.branchId,
    entityType = "LABORATORY_AUDIT",
    entityId = "${report.globalId}_${action}_${System.currentTimeMillis()}",
    operationType = "UPSERT",
    originatingUserUid = actor,
    payloadJson = JSONObject().apply {
        put("reportGlobalId", report.globalId)
        put("customerId", report.customerId)
        put("branchId", report.branchId)
        put("actorUid", actor)
        put("action", action)
    }.toString()
)

private fun sha256ForUri(context: android.content.Context, rawUri: String): String {
    if (rawUri.isBlank()) return ""
    val uri = android.net.Uri.parse(rawUri)
    val maxBytes = 25L * 1024L * 1024L
    val reportedSize = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)
        ?.use { cursor -> if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null }
    require(reportedSize == null || (reportedSize >= 0 && reportedSize <= maxBytes)) {
        "Original report exceeds the 25 MB limit."
    }
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    var total = 0L
    context.contentResolver.openInputStream(uri)?.use { input ->
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= maxBytes) { "Original report exceeds the 25 MB limit." }
            digest.update(buffer, 0, count)
        }
    } ?: error("Could not open the selected source document.")
    return digest.digest().joinToString("") { "%02x".format(it) }
}
