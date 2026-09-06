from pathlib import Path
import os

ROOT = Path(os.environ.get("GITHUB_WORKSPACE", "."))

def edit(path, replacements):
    p = ROOT / path
    text = p.read_text()
    for old, new in replacements:
        if old not in text:
            raise SystemExit(f"Expected text not found in {path}: {old[:160]!r}")
        if text.count(old) != 1:
            raise SystemExit(f"Expected exactly one match in {path}, found {text.count(old)}")
        text = text.replace(old, new)
    p.write_text(text)

edit("app/src/main/java/com/example/MainActivity.kt", [
    ("viewModel = viewModel,\n                        onNavigateToTab = {", "viewModel = viewModel,\n                        connectivityStateOverride = connectivityState,\n                        onNavigateToTab = {"),
    ('onNavigateBack = { activeTab = "dashboard" }', 'onNavigateBack = { activeTab = "home" }'),
])

edit("app/src/main/java/com/example/ui/home/PharmacyHomeScreen.kt", [
    ("    isDarkTheme: Boolean = false,\n    includeScaffold: Boolean = false,", "    isDarkTheme: Boolean = false,\n    /** Canonical shell connectivity state supplied by MainActivity. */\n    connectivityStateOverride: ConnectivityState? = null,\n    includeScaffold: Boolean = false,"),
    ("    val connectivityState = remember(isOnline, syncState, lastSyncedTime) {", "    // The application shell owns the authoritative connectivity contract.\n    // Keep the legacy fallback only for standalone callers/tests.\n    val connectivityState = connectivityStateOverride ?: remember(isOnline, syncState, lastSyncedTime) {"),
])

edit("app/src/main/java/com/example/ui/communication/CommunicationWorkspaceScreen.kt", [
    ('    val currentBranch = viewModel.getActiveBranchId().ifBlank { "Main Branch" }', '    val currentBranchName by viewModel.currentPharmacistBranchName.collectAsState()'),
    ('text = "Branch: $currentBranch",', 'text = "Branch: ${currentBranchName?.takeIf { it.isNotBlank() } ?: "Location unavailable"}",'),
    ('                    .background(if (isOnline) Color(0xFF10B981) else Color(0xFFF59E0B))', '                    .background(MaterialTheme.colorScheme.primary)'),
    ('text = if (isOnline) "Live Gateway Ready" else "Offline / Outbox Mode",', 'text = "Use the global connectivity indicator above for sync truth",'),
    ('color = if (isOnline) Color(0xFF059669) else Color(0xFFD97706),', 'color = MaterialTheme.colorScheme.onSurfaceVariant,'),
])

# Remove Communication's nested application Scaffold while retaining its focused workspace header.
p = ROOT / "app/src/main/java/com/example/ui/communication/CommunicationWorkspaceScreen.kt"
text = p.read_text()
scaffold_start = text.index("    Scaffold(\n")
content_start = text.index("    ) { innerPadding ->\n        Column(\n            modifier = Modifier\n                .fillMaxSize()\n                .padding(innerPadding)\n        ) {", scaffold_start)
header = '''    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Workspace-level header only. The application shell owns the global
            // Careflux TopBar, bottom navigation, connectivity state, and branch context.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier.testTag("comm_workspace_back_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Communication Workspace",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Branch: ${currentBranchName?.takeIf { it.isNotBlank() } ?: "Location unavailable"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = {
                        viewModel.startNewCommunication()
                        activeTabMode = 0
                    },
                    modifier = Modifier.testTag("comm_workspace_new_message_btn")
                ) {
                    Icon(Icons.Default.AddComment, contentDescription = "New Message")
                }
            }
'''
marker = "    ) { innerPadding ->\n        Column(\n            modifier = Modifier\n                .fillMaxSize()\n                .padding(innerPadding)\n        ) {"
text = text[:scaffold_start] + header + text[content_start + len(marker):]
closing = "            }\n        }\n    }\n\n    // Detail Dialog for Audit Log"
if text.count(closing) != 1:
    raise SystemExit(f"Expected communication closing marker exactly once, found {text.count(closing)}")
text = text.replace(closing, "            }\n        }\n        SnackbarHost(\n            hostState = snackbarHostState,\n            modifier = Modifier\n                .align(Alignment.BottomCenter)\n                .padding(16.dp)\n        )\n    }\n\n    // Detail Dialog for Audit Log", 1)
p.write_text(text)
