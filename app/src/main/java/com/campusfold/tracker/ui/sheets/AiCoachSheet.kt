package com.campusfold.tracker.ui.sheets

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.campusfold.tracker.ai.AiModelCatalog
import com.campusfold.tracker.ai.AiModelStatus
import com.campusfold.tracker.ai.LocalAiManager
import com.campusfold.tracker.ui.TransactionViewModel
import com.campusfold.tracker.ui.components.FoldCard
import com.campusfold.tracker.ui.screens.DiagnosticsScreen
import com.campusfold.tracker.ui.theme.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiCoachSheet(
    viewModel: TransactionViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var showDiagnosticsScreen by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        LocalAiManager.ensureEngineBound()
    }

    val modelStatus by LocalAiManager.modelStatus.collectAsStateWithLifecycle()
    val chatMessages by LocalAiManager.chatMessages.collectAsStateWithLifecycle()
    val isGenerating by LocalAiManager.isGenerating.collectAsStateWithLifecycle()
    val isFallbackEnabled by LocalAiManager.isAiFallbackEnabled.collectAsStateWithLifecycle()

    val trueSpend by viewModel.currentMonthTotalTrueSpend.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val categorySpending by viewModel.categorySpending.collectAsStateWithLifecycle()
    val allTransactions by viewModel.allTransactions.collectAsStateWithLifecycle()
    val personsWithBalances by viewModel.personsWithBalances.collectAsStateWithLifecycle()

    var inputPrompt by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    val memInfo = remember { AiModelCatalog.getMemoryInfo(context) }
    val recommendedModel = remember { AiModelCatalog.recommendModel(context) }
    val canRunQwen15 = remember { AiModelCatalog.canDeviceRun(memInfo, AiModelCatalog.QWEN_1_5B) }
    val canRunGemma = remember { AiModelCatalog.canDeviceRun(memInfo, AiModelCatalog.GEMMA3_1B) }

    // File picker launcher for loading .litertlm model files
    val modelPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val cursor = context.contentResolver.query(uri, null, null, null, null)
            val displayName = cursor?.use {
                if (it.moveToFirst()) {
                    val nameIndex = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (nameIndex != -1) it.getString(nameIndex) else "local_model.litertlm"
                } else "local_model.litertlm"
            } ?: "local_model.litertlm"

            coroutineScope.launch {
                LocalAiManager.loadModelFromUri(context, uri, displayName)
            }
        }
    }

    if (showDiagnosticsScreen) {
        DiagnosticsScreen(onDismiss = { showDiagnosticsScreen = false })
        return
    }

    LaunchedEffect(chatMessages.size) {
        if (chatMessages.isNotEmpty()) {
            listState.animateScrollToItem(chatMessages.size - 1)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outlineVariant)
        },
        modifier = Modifier.fillMaxHeight(0.92f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            // Header Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.tertiaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = "AI Coach",
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "On-device AI",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                        Text(
                            text = "AI financial coach",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 17.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { showDiagnosticsScreen = true },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.BugReport,
                            contentDescription = "Diagnostics",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Model Status & Selector Banner
            FoldCard(
                cornerRadius = 20.dp,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                borderColor = when (modelStatus) {
                    is AiModelStatus.Ready -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                    is AiModelStatus.Loading -> CampusFoldColors.warn.copy(alpha = 0.45f)
                    is AiModelStatus.Stopped -> MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                    is AiModelStatus.Error -> MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                    else -> Color.Transparent
                }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Top Section: Full-width title and subtitle
                    Column(modifier = Modifier.fillMaxWidth()) {
                        when (val status = modelStatus) {
                            is AiModelStatus.Ready -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(CampusFoldColors.income)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Model ready: ${status.modelName}",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = CampusFoldColors.income
                                    )
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "Offline LiteRT-LM inference active (isolated :ai process)",
                                    fontSize = 11.sp,
                                    color = CampusFoldColors.textMuted
                                )
                            }
                            is AiModelStatus.Stopped -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Default.Warning,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "AI engine stopped",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "The AI process exited (${status.reason}). The app kept running safely.",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Button(
                                    onClick = {
                                        coroutineScope.launch {
                                            LocalAiManager.retry(context)
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.height(36.dp)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Retry", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            is AiModelStatus.Loading -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = CampusFoldColors.warn
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = status.message,
                                        fontSize = 12.sp,
                                        color = CampusFoldColors.warn,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                if (status.progressPercent > 0) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    LinearProgressIndicator(
                                        progress = { status.progressPercent / 100f },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(RoundedCornerShape(3.dp)),
                                        color = CampusFoldColors.warn,
                                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                                    )
                                }
                            }
                            is AiModelStatus.Error -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Default.ErrorOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Model error: ${status.message}",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.error,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            else -> {
                                Text(
                                    text = "No local model loaded",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CampusFoldColors.warn
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                val recText = recommendedModel?.displayName ?: "None (insufficient RAM)"
                                Text(
                                    text = "Uses rule-based analysis until a model is loaded. Recommended: $recText",
                                    fontSize = 11.sp,
                                    color = CampusFoldColors.textMuted
                                )
                            }
                        }
                    }

                    // Middle Section: Model Download & File Picker Buttons
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (modelStatus !is AiModelStatus.Ready) {
                            // Option 1: Qwen 2.5 (1.5B) - Recommended Default (if RAM sufficient)
                            if (canRunQwen15) {
                                Button(
                                    onClick = {
                                        coroutineScope.launch {
                                            LocalAiManager.downloadModel(context, AiModelCatalog.QWEN_1_5B)
                                        }
                                    },
                                    enabled = modelStatus !is AiModelStatus.Loading,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(40.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp)
                                ) {
                                    Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Download Qwen 2.5 (1.5B, recommended)",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }

                            // Option 2: Gemma 3 (1B IT) - Gated on HF Browser Download
                            if (canRunGemma) {
                                Button(
                                    onClick = {
                                        val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(AiModelCatalog.GEMMA3_1B.hfWebUrl))
                                        context.startActivity(browserIntent)
                                    },
                                    enabled = modelStatus !is AiModelStatus.Loading,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(40.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp)
                                ) {
                                    Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Import Gemma 3 (1B, gated on HF)",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        Button(
                            onClick = {
                                modelPickerLauncher.launch(arrayOf("*/*", "application/octet-stream"))
                            },
                            enabled = modelStatus !is AiModelStatus.Loading,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (modelStatus is AiModelStatus.Ready) {
                                    MaterialTheme.colorScheme.surfaceContainerHighest
                                } else {
                                    MaterialTheme.colorScheme.tertiaryContainer
                                },
                                contentColor = if (modelStatus is AiModelStatus.Ready) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                }
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(40.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp)
                        ) {
                            Icon(
                                imageVector = if (modelStatus is AiModelStatus.Ready) Icons.Default.SwapHoriz else Icons.Default.FolderOpen,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (modelStatus is AiModelStatus.Ready) "Change model (.litertlm)" else "Select local .litertlm file",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }

                    // Bottom Section: Unstructured SMS AI Fallback Toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Unstructured SMS/email AI fallback",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Switch(
                            checked = isFallbackEnabled,
                            onCheckedChange = { LocalAiManager.setAiFallbackEnabled(context, it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.onTertiary,
                                checkedTrackColor = MaterialTheme.colorScheme.tertiary,
                                uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                            )
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Quick Prompt Chips
            val quickPrompts = listOf(
                "Where can I cut spending this week?",
                "Who owes me the most money?",
                "Can I afford dinner out tonight?",
                "Analyze chai & beverage leaks"
            )

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(quickPrompts) { promptText ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                            .clickable {
                                executePrompt(
                                    promptText,
                                    trueSpend,
                                    categories.map { cat ->
                                        val spent = categorySpending.find { it.categoryId == cat.id }?.totalSpent ?: 0.0
                                        cat.name to spent
                                    },
                                    allTransactions.groupBy { it.friendlyVendorName }
                                        .map { (v, txs) -> v to txs.sumOf { it.myActualShare } }
                                        .sortedByDescending { it.second }
                                        .take(5),
                                    personsWithBalances.filter { it.totalOwedToMe > 0 }
                                        .map { it.name to it.totalOwedToMe },
                                    viewModel.totalCreditCardAvailable,
                                    coroutineScope
                                )
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = promptText,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Chat Messages Stream
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(chatMessages) { msg ->
                    val isAi = msg.sender == "AI"
                    val bubbleShape = RoundedCornerShape(
                        topStart = 16.dp,
                        topEnd = 16.dp,
                        bottomStart = if (isAi) 4.dp else 16.dp,
                        bottomEnd = if (isAi) 16.dp else 4.dp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (isAi) Arrangement.Start else Arrangement.End
                    ) {
                        Box(
                            modifier = Modifier
                                .widthIn(max = 300.dp)
                                .clip(bubbleShape)
                                .background(
                                    if (isAi) MaterialTheme.colorScheme.surfaceContainerHigh
                                    else MaterialTheme.colorScheme.tertiaryContainer
                                )
                                .padding(12.dp)
                        ) {
                            Text(
                                text = msg.content,
                                fontSize = 13.sp,
                                color = if (isAi) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onTertiaryContainer,
                                lineHeight = 19.sp
                            )
                        }
                    }
                }

                if (isGenerating) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Analyzing...",
                                fontSize = 12.sp,
                                color = CampusFoldColors.textMuted
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Bottom Prompt Input Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = inputPrompt,
                    onValueChange = { inputPrompt = it },
                    placeholder = {
                        Text(
                            "Ask your AI coach...",
                            fontSize = 13.sp,
                            color = CampusFoldColors.textMuted
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp),
                    shape = RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        focusedBorderColor = MaterialTheme.colorScheme.tertiary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (inputPrompt.isNotBlank() && !isGenerating) {
                                val text = inputPrompt
                                inputPrompt = ""
                                executePrompt(
                                    text,
                                    trueSpend,
                                    categories.map { cat ->
                                        val spent = categorySpending.find { it.categoryId == cat.id }?.totalSpent ?: 0.0
                                        cat.name to spent
                                    },
                                    allTransactions.groupBy { it.friendlyVendorName }
                                        .map { (v, txs) -> v to txs.sumOf { it.myActualShare } }
                                        .sortedByDescending { it.second }
                                        .take(5),
                                    personsWithBalances.filter { it.totalOwedToMe > 0 }
                                        .map { it.name to it.totalOwedToMe },
                                    viewModel.totalCreditCardAvailable,
                                    coroutineScope
                                )
                            }
                        }
                    ),
                    singleLine = true
                )

                Spacer(modifier = Modifier.width(8.dp))

                IconButton(
                    onClick = {
                        if (inputPrompt.isNotBlank() && !isGenerating) {
                            val text = inputPrompt
                            inputPrompt = ""
                            executePrompt(
                                text,
                                trueSpend,
                                categories.map { cat ->
                                    val spent = categorySpending.find { it.categoryId == cat.id }?.totalSpent ?: 0.0
                                    cat.name to spent
                                },
                                allTransactions.groupBy { it.friendlyVendorName }
                                    .map { (v, txs) -> v to txs.sumOf { it.myActualShare } }
                                    .sortedByDescending { it.second }
                                    .take(5),
                                personsWithBalances.filter { it.totalOwedToMe > 0 }
                                    .map { it.name to it.totalOwedToMe },
                                viewModel.totalCreditCardAvailable,
                                coroutineScope
                            )
                        }
                    },
                    enabled = inputPrompt.isNotBlank() && !isGenerating,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(
                            if (inputPrompt.isNotBlank() && !isGenerating) MaterialTheme.colorScheme.tertiary
                            else MaterialTheme.colorScheme.surfaceContainerHighest
                        )
                        .size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Send,
                        contentDescription = "Send",
                        tint = if (inputPrompt.isNotBlank() && !isGenerating) MaterialTheme.colorScheme.onTertiary else CampusFoldColors.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

private fun executePrompt(
    query: String,
    trueSpend: Double,
    categoryBreakdown: List<Pair<String, Double>>,
    topVendors: List<Pair<String, Double>>,
    unsettledFriends: List<Pair<String, Double>>,
    creditLimit: Double,
    scope: kotlinx.coroutines.CoroutineScope
) {
    scope.launch {
        LocalAiManager.askAiCoach(
            userQuery = query,
            currentMonthSpend = trueSpend,
            categoryBreakdown = categoryBreakdown,
            topVendors = topVendors,
            creditLimit = creditLimit,
            unsettledFriends = unsettledFriends
        )
    }
}
