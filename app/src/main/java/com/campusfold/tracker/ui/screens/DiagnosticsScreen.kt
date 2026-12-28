package com.campusfold.tracker.ui.screens

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.campusfold.tracker.CampusFoldApplication
import com.campusfold.tracker.R
import com.campusfold.tracker.ai.AiDiagnostics
import com.campusfold.tracker.ai.AiModelCatalog
import com.campusfold.tracker.ai.DiagnosticEvent
import com.campusfold.tracker.ai.LocalAiManager
import com.campusfold.tracker.ai.AiModelStatus
import com.campusfold.tracker.data.pref.AppPreferences
import com.campusfold.tracker.ui.components.FoldCard
import com.campusfold.tracker.ui.components.StatusPill
import com.campusfold.tracker.ui.theme.*
import com.campusfold.tracker.util.DetailedIngestionLog
import com.campusfold.tracker.util.IngestionLogEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val events by AiDiagnostics.eventsFlow.collectAsStateWithLifecycle()
    val crashTrace by AiDiagnostics.lastCrashTrace.collectAsStateWithLifecycle()
    val modelStatus by LocalAiManager.modelStatus.collectAsStateWithLifecycle()
    val reversedEvents = remember(events) { events.reversed() }

    val ingestionEntries by DetailedIngestionLog.recentEntriesFlow.collectAsStateWithLifecycle()
    val ingestionStats by DetailedIngestionLog.statsFlow.collectAsStateWithLifecycle()
    val appPrefs = remember(context) {
        CampusFoldApplication.containerOrNull(context)?.preferences ?: AppPreferences(context)
    }
    val detailedDebugLoggingEnabled by appPrefs.detailedDebugLoggingEnabled.collectAsStateWithLifecycle(initialValue = false)
    val detailedDebugLoggingExpiresAt by appPrefs.detailedDebugLoggingExpiresAt.collectAsStateWithLifecycle(initialValue = 0L)
    var showIngestionPreview by remember { mutableStateOf(false) }
    var ingestionActionNote by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    val ingestionTimeFmt = remember { SimpleDateFormat("dd MMM, HH:mm:ss", Locale.ROOT) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            DetailedIngestionLog.ensureLoaded(context)
        }
    }

    val exportIngestionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    val count = withContext(Dispatchers.IO) {
                        DetailedIngestionLog.exportToUri(context, uri)
                    }
                    ingestionActionNote = "Exported $count log entr${if (count == 1) "y" else "ies"}." to false
                } catch (e: Exception) {
                    ingestionActionNote = "Export failed: ${e.message ?: "unknown error"}" to true
                }
            }
        }
    }

    val memInfo = remember { AiModelCatalog.getMemoryInfo(context) }
    val totalRamMb = memInfo.totalMem / (1024 * 1024)
    val availRamMb = memInfo.availMem / (1024 * 1024)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "DIAGNOSTICS & LOGS",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                        Text(
                            text = "AI Engine Health",
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.semantics { heading() }
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurface)
                    }
                },
                actions = {
                    IconButton(onClick = { AiDiagnostics.shareLog(context) }) {
                        Icon(Icons.Default.Share, contentDescription = "Share Log", tint = MaterialTheme.colorScheme.secondary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Uncaught Crash Alert Card (if any previous crash was captured)
            if (!crashTrace.isNullOrBlank()) {
                item {
                    FoldCard(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.4f)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.BugReport, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Crash Captured From Previous Launch",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                                TextButton(
                                    onClick = { AiDiagnostics.clearCrashTrace() },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Text("Dismiss", color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f), fontSize = 11.sp)
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 140.dp)
                                    .verticalScroll(rememberScrollState())
                                    .background(MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                                    .padding(8.dp)
                            ) {
                                Text(
                                    text = crashTrace ?: "",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            // 2. System Hardware & Engine State Card
            item {
                FoldCard(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    borderColor = Color.Transparent
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "SYSTEM HARDWARE & MEMORY",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = CampusFoldColors.textMuted,
                            modifier = Modifier.semantics { heading() }
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Available RAM", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                            Text(
                                text = "$availRamMb MB / $totalRamMb MB",
                                fontWeight = FontWeight.Bold,
                                color = if (memInfo.lowMemory) MaterialTheme.colorScheme.error else CampusFoldColors.income,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("AI Process State", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                            val (statusText, statusColor) = when (modelStatus) {
                                is AiModelStatus.Ready -> Pair("READY (Active)", CampusFoldColors.income)
                                is AiModelStatus.Loading -> Pair("LOADING...", CampusFoldColors.warn)
                                is AiModelStatus.Stopped -> Pair("STOPPED", MaterialTheme.colorScheme.error)
                                is AiModelStatus.Error -> Pair("ERROR", MaterialTheme.colorScheme.error)
                                else -> Pair("NOT LOADED", CampusFoldColors.textMuted)
                            }
                            Text(
                                text = statusText,
                                fontWeight = FontWeight.Bold,
                                color = statusColor,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Recommended Model", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                            val rec = AiModelCatalog.recommendModel(context)
                            Text(
                                text = rec?.displayName ?: "None (Insufficient RAM)",
                                fontWeight = FontWeight.Bold,
                                color = if (rec != null) MaterialTheme.colorScheme.secondary else CampusFoldColors.warn,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            // 2.5 Ingestion & Notification Debug Log Card
            item {
                FoldCard(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    borderColor = Color.Transparent
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "INGESTION & NOTIFICATION LOG",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.semantics { heading() }
                            )
                            Text(
                                text = "${ingestionStats.entryCount} entr${if (ingestionStats.entryCount == 1) "y" else "ies"} · ${formatLogBytes(ingestionStats.sizeBytes)}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = CampusFoldColors.textMuted
                            )
                        }

                        Text(
                            text = stringResource(R.string.diagnostic_logging_summary),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 15.sp
                        )

                        if (detailedDebugLoggingEnabled) {
                            val expiryStatusText = if (detailedDebugLoggingExpiresAt > 0L) {
                                "Detailed logging active · ${formatRemainingDebugTime(detailedDebugLoggingExpiresAt)}"
                            } else {
                                "Detailed logging active · 24h auto-expiry"
                            }
                            Text(
                                text = expiryStatusText,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CampusFoldColors.income
                            )
                        }

                        IngestionLogActionRow(
                            hasEntries = ingestionStats.entryCount > 0 || ingestionEntries.isNotEmpty(),
                            onExport = {
                                exportIngestionLauncher.launch(suggestedIngestionLogFilename())
                            },
                            onShare = {
                                scope.launch {
                                    try {
                                        val report = withContext(Dispatchers.IO) {
                                            DetailedIngestionLog.buildShareableReport(context)
                                        }
                                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_SUBJECT, "CampusFold Ingestion Debug Log")
                                            putExtra(Intent.EXTRA_TEXT, report)
                                        }
                                        val chooser = Intent.createChooser(sendIntent, "Share Ingestion Log")
                                        if (context !is Activity) {
                                            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        context.startActivity(chooser)
                                    } catch (e: Exception) {
                                        ingestionActionNote = "Share failed: ${e.message ?: "unknown error"}" to true
                                    }
                                }
                            },
                            onClear = {
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            DetailedIngestionLog.clear(context)
                                        }
                                        ingestionActionNote = "Ingestion log cleared." to false
                                    } catch (e: Exception) {
                                        ingestionActionNote = "Clear failed: ${e.message ?: "unknown error"}" to true
                                    }
                                }
                            }
                        )

                        ingestionActionNote?.let { (note, isError) ->
                            Text(
                                text = note,
                                fontSize = 11.sp,
                                color = if (isError) MaterialTheme.colorScheme.error else CampusFoldColors.income
                            )
                        }

                        val previewStateDesc = stringResource(
                            if (showIngestionPreview) R.string.state_expanded else R.string.state_collapsed
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .semantics { stateDescription = previewStateDesc }
                                .clickable { showIngestionPreview = !showIngestionPreview }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                if (showIngestionPreview) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Preview Latest Entries (${ingestionEntries.size})",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (showIngestionPreview) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (ingestionEntries.isEmpty()) {
                                    Text(
                                        text = "No ingestion log entries recorded yet.",
                                        fontSize = 11.sp,
                                        color = CampusFoldColors.textMuted,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                } else {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        val preview = ingestionEntries.take(20)
                                        preview.forEachIndexed { idx, entry ->
                                            DetailedLogPreviewRow(entry = entry, timeFormatter = ingestionTimeFmt)
                                            if (idx < preview.lastIndex) {
                                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), thickness = 0.5.dp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Action Buttons (Share Log / Clear Log)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { AiDiagnostics.shareLog(context) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.secondary,
                            contentColor = MaterialTheme.colorScheme.onSecondary
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 40.dp)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Share Log", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }

                    OutlinedButton(
                        onClick = { AiDiagnostics.clearEvents() },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 40.dp)
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Clear Events", fontSize = 12.sp)
                    }
                }
            }

            // 4. Header for Events List
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "LAST 50 DIAGNOSTIC EVENTS (${events.size})",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = CampusFoldColors.textMuted,
                        modifier = Modifier.semantics { heading() }
                    )
                }
            }

            if (events.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("No events recorded yet", color = CampusFoldColors.textMuted, fontSize = 13.sp)
                    }
                }
            } else {
                items(reversedEvents, key = { "${it.timestamp}_${it.type}_${it.message.hashCode()}" }) { event ->
                    DiagnosticEventItem(event)
                }
            }
        }
    }
}

@Composable
fun DiagnosticEventItem(event: DiagnosticEvent) {
    val (badgeBg, badgeTextColor) = when (event.type) {
        "LOAD_OK", "DOWNLOAD_OK" -> Pair(CampusFoldColors.incomeContainer, CampusFoldColors.onIncomeContainer)
        "LOAD_FAIL", "DOWNLOAD_FAIL", "ENGINE_DIED", "UNCAUGHT_EXCEPTION", "CRASH_GUARD" -> Pair(CampusFoldColors.expenseContainer, CampusFoldColors.onExpenseContainer)
        "LOAD_START", "DOWNLOAD_START" -> Pair(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
        "RAM_CHECK", "CLEANUP" -> Pair(CampusFoldColors.warnContainer, CampusFoldColors.onWarnContainer)
        else -> Pair(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurfaceVariant)
    }

    FoldCard(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        borderColor = Color.Transparent
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(badgeBg)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = event.type,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = badgeTextColor
                    )
                }

                Text(
                    text = event.formattedTime(),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = CampusFoldColors.textMuted
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = event.message,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (!event.details.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = event.details,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = CampusFoldColors.textMuted
                )
            }
        }
    }
}

internal fun formatLogBytes(bytes: Long): String {
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0))
    }
}

internal fun suggestedIngestionLogFilename(): String {
    val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.ROOT).format(Date())
    return "campusfold_ingestion_log_$stamp.jsonl"
}

@Composable
internal fun ingestionStageColors(stage: String): Pair<Color, Color> {
    return when (stage.uppercase(Locale.ROOT)) {
        "IMPORTED" -> CampusFoldColors.incomeContainer to CampusFoldColors.onIncomeContainer
        "ENRICHED", "PARSED", "DEDUP" -> CampusFoldColors.transferContainer to CampusFoldColors.onTransferContainer
        "DUPLICATE", "SKIPPED_GROUP_SUMMARY" -> CampusFoldColors.ccBillContainer to CampusFoldColors.onCcBillContainer
        "UNPARSED", "IGNORED", "FILTERED" -> CampusFoldColors.warnContainer to CampusFoldColors.onWarnContainer
        "ERROR" -> CampusFoldColors.expenseContainer to CampusFoldColors.onExpenseContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
    }
}

@Composable
internal fun IngestionLogActionRow(
    hasEntries: Boolean,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onClear: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Button(
            onClick = onExport,
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary
            ),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            modifier = Modifier
                .weight(1.4f)
                .heightIn(min = 38.dp)
        ) {
            Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(15.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("Export .jsonl", fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }

        OutlinedButton(
            onClick = onShare,
            enabled = hasEntries,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(
                1.dp,
                if (hasEntries) MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            ),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            modifier = Modifier
                .weight(0.95f)
                .heightIn(min = 38.dp)
        ) {
            Icon(
                Icons.Default.Share,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = if (hasEntries) MaterialTheme.colorScheme.onSurface else CampusFoldColors.textMuted
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                "Share",
                fontSize = 11.sp,
                color = if (hasEntries) MaterialTheme.colorScheme.onSurface else CampusFoldColors.textMuted,
                maxLines = 1
            )
        }

        OutlinedButton(
            onClick = onClear,
            enabled = hasEntries,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(
                1.dp,
                if (hasEntries) MaterialTheme.colorScheme.error.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            ),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            modifier = Modifier
                .weight(0.8f)
                .heightIn(min = 38.dp)
        ) {
            Text(
                "Clear",
                fontSize = 11.sp,
                color = if (hasEntries) MaterialTheme.colorScheme.error else CampusFoldColors.textMuted,
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun DetailedLogPreviewRow(
    entry: IngestionLogEntry,
    timeFormatter: SimpleDateFormat
) {
    var expanded by remember(entry.id) { mutableStateOf(false) }
    val (stageBg, stageText) = ingestionStageColors(entry.stage)
    val shortSource = when (entry.source) {
        DetailedIngestionLog.SOURCE_GMAIL_NOTIFICATION -> "GMAIL"
        DetailedIngestionLog.SOURCE_SMS_REALTIME -> "SMS"
        DetailedIngestionLog.SOURCE_SMS_SCAN -> "SMS SCAN"
        DetailedIngestionLog.SOURCE_STATEMENT_IMPORT -> "STATEMENT"
        else -> entry.source.take(10)
    }

    val rowStateDesc = stringResource(if (expanded) R.string.state_expanded else R.string.state_collapsed)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .semantics { stateDescription = rowStateDesc }
            .clickable { expanded = !expanded }
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StatusPill(
                text = shortSource,
                bgColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                textColor = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp
            )
            StatusPill(
                text = entry.stage.replace("SKIPPED_GROUP_SUMMARY", "SKIP GRP"),
                bgColor = stageBg,
                textColor = stageText,
                fontSize = 11.sp
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = timeFormatter.format(Date(entry.timestamp)),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = CampusFoldColors.textMuted
            )
            Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = CampusFoldColors.textMuted,
                modifier = Modifier.size(16.dp)
            )
        }

        val lineSummary = buildString {
            append(entry.summary.ifBlank { entry.error ?: "No summary" })
            entry.transactionId?.let { append(" · tx#$it") }
        }
        Text(
            text = lineSummary,
            fontSize = 11.sp,
            color = if (!entry.error.isNullOrBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            maxLines = if (expanded) 4 else 1,
            overflow = TextOverflow.Ellipsis
        )

        if (expanded) {
            val formattedJson = remember(entry.id) {
                try {
                    entry.toJsonObject().toString(2)
                } catch (_: Exception) {
                    entry.toJsonLine()
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
                    .padding(8.dp)
            ) {
                Text(
                    text = formattedJson,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 15.sp
                )
            }
        }
    }
}
