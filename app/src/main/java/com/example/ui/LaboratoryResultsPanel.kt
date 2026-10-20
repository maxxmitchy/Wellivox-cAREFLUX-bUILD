package com.example.ui

import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
import kotlinx.coroutines.launch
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
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text("Laboratory results", style = MaterialTheme.typography.titleMedium)
                Text("${reports.size} report(s)", style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = { showEditor = true }) { Text("Add report") }
        }
        if (reports.isEmpty()) Text("No laboratory reports recorded.")
        // This panel is also rendered inside the vertically scrollable patient detail sheet.
        // Bound the nested lazy list so Compose never measures it with infinite max height.
        LazyColumn(
            modifier = Modifier.heightIn(max = 320.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(reports, key = { it.globalId }) { report ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(report.reportType.ifBlank { "Laboratory report" }, style = MaterialTheme.typography.titleSmall)
                        Text(report.laboratoryName.ifBlank { "Laboratory not specified" })
                        Text("Status: ${report.status.replace('_', ' ')}")
                        if (report.accessionNumber.isNotBlank()) Text("Accession: ${report.accessionNumber}")
                        TextButton(onClick = { selected = report }) { Text("View report") }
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
            text = { Column { Text("Status: ${report.status}"); Text("Source: ${report.sourceDocumentUri.ifBlank { "Not supplied" }}"); results.forEach { Text("${it.analyte}: ${it.originalValue} ${it.unit} — ref: ${it.referenceRange}") }; Divider(); Text("Audit history", style = MaterialTheme.typography.titleSmall); auditEvents.forEach { Text("${it.action} · ${it.actorUid} · ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it.occurredAt))}", style = MaterialTheme.typography.bodySmall) } } },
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
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    var csvInput by remember { mutableStateOf("") }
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
            val displayName = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            }.getOrNull().orEmpty().ifBlank { uri.lastPathSegment.orEmpty() }
            importing = true
            error = null
            scope.launch {
                runCatching {
                    LaboratoryReportImporter.import(context.contentResolver, uri, displayName)
                }.onSuccess { imported ->
                    sourceText = imported.text
                    if (imported.values.isNotEmpty()) {
                        analytes = imported.values.map { LabAnalyteDraft(it.name, it.value, it.unit, it.range, it.flag) }
                    } else {
                        error = "The file was read, but no analyte table was recognized. Review the extracted text and enter or paste the results manually."
                    }
                    imported.text.lineSequence().forEach { line ->
                        val match = Regex("^\\s*(laboratory|lab name|report type|test type|accession(?: number)?|specimen)\\s*[:\\t]\\s*(.+)$", RegexOption.IGNORE_CASE).find(line)
                        if (match != null) {
                            val value = match.groupValues[2].trim()
                            when (match.groupValues[1].lowercase()) {
                                "laboratory", "lab name" -> if (lab.isBlank()) lab = value
                                "report type", "test type" -> if (type.isBlank()) type = value
                                "accession", "accession number" -> if (accession.isBlank()) accession = value
                                "specimen" -> if (specimen.isBlank()) specimen = value
                            }
                        }
                    }
                }.onFailure { error = it.message ?: "Could not extract this file." }
                importing = false
            }
        }
    }
    var sourceText by remember { mutableStateOf("") }
    var analytes by remember { mutableStateOf(listOf(LabAnalyteDraft())) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add laboratory report") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Patient: ${patient.name}", style = MaterialTheme.typography.labelMedium)
                OutlinedTextField(lab, { lab = it }, label = { Text("Laboratory") }, singleLine = true)
                OutlinedTextField(type, { type = it }, label = { Text("Report type (FBC, EUCR, MCS…)") }, singleLine = true)
                OutlinedTextField(accession, { accession = it }, label = { Text("Accession number") }, singleLine = true)
                OutlinedTextField(specimen, { specimen = it }, label = { Text("Specimen") }, singleLine = true)
                OutlinedTextField(sourceUri, { sourceUri = it }, label = { Text("Original report file reference") }, singleLine = true)
                OutlinedButton(enabled = !importing, onClick = {
                    documentPicker.launch(arrayOf("*/*"))
                }) {
                    Text(if (importing) "Extracting report…" else "Choose report file (PDF, image, Office, CSV)")
                }
                Text("Files are processed on this device. Extracted values must be checked against the original report.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = {
                    val prompt = """Convert the laboratory report I provide into CSV only, with exactly these columns:
Test,Result,Unit,Reference Interval,Flag
Rules:
- Copy each test name and result exactly as printed. Do not diagnose, interpret, normalize, calculate, or invent values.
- Preserve units, reference intervals and abnormal flags exactly when present.
- Leave unavailable fields empty. Do not include patient names, dates of birth, phone numbers or other personal identifiers.
- Quote CSV fields containing commas, quotation marks or line breaks; escape an internal quotation mark by doubling it.
- Return only the CSV header and rows, with no Markdown fences or explanation.
If a value is unreadable or ambiguous, leave it blank rather than guessing."""
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Laboratory report to CSV prompt", prompt))
                    error = "Prompt copied. Paste it into your AI assistant with the report, then paste the resulting CSV below."
                }) { Text("Copy AI-to-CSV prompt") }
                OutlinedTextField(
                    csvInput, { csvInput = it },
                    label = { Text("Paste CSV / tab-separated results") },
                    placeholder = { Text("Test,Result,Unit,Reference Interval,Flag") },
                    minLines = 3
                )
                OutlinedButton(onClick = {
                    runCatching { LaboratoryReportImporter.fromDelimited(csvInput) }
                        .onSuccess { imported ->
                            sourceText = imported.text
                            if (imported.values.isEmpty()) {
                                error = "CSV text was read, but no recognizable Test and Result columns were found. Use the required header or enter results manually."
                            } else {
                                analytes = imported.values.map { LabAnalyteDraft(it.name, it.value, it.unit, it.range, it.flag) }
                                error = "Loaded ${imported.values.size} result(s) into this draft for review. Nothing has been saved yet."
                            }
                        }.onFailure { error = it.message ?: "Could not parse the pasted CSV." }
                }) { Text("Parse CSV into draft") }
                OutlinedTextField(sourceText, { sourceText = it }, label = { Text("Extracted source report text (editable)") }, minLines = 2)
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
                if (branchId.isBlank() || actorUid.isBlank() || type.isBlank() || analytes.isEmpty() || analytes.any { it.name.isBlank() || it.value.isBlank() } || patient.globalId.isBlank()) {
                    error = "Active branch, signed-in actor, report type, analyte and result are required."
                } else {
                    saving = true
                    scope.launch {
                        runCatching {
                            val now = System.currentTimeMillis()
                            val report = LaboratoryReport(
                                customerId = patient.id, customerGlobalId = patient.globalId,
                                branchId = branchId, originatingUserUid = actorUid,
                                laboratoryName = lab.trim(), reportType = type.trim(),
                                accessionNumber = accession.trim(), specimenType = specimen.trim(),
                                reportedAt = now, sourceDocumentUri = sourceUri.trim(),
                                sourceDocumentSha256 = sha256ForUri(context, sourceUri),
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
                        }.onSuccess { onDismiss() }.onFailure {
                            error = it.message ?: "Could not save draft."
                            saving = false
                        }
                    }
                }
            }) { Text(if (saving) "Saving…" else "Save draft") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

private data class LabAnalyteDraft(val name: String = "", val value: String = "", val unit: String = "", val range: String = "", val flag: String = "")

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
    return runCatching {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        context.contentResolver.openInputStream(android.net.Uri.parse(rawUri))?.use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        } ?: return ""
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrDefault("")
}

