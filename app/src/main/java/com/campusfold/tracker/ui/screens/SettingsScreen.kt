package com.campusfold.tracker.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.campusfold.tracker.CampusFoldApplication
import com.campusfold.tracker.R
import com.campusfold.tracker.data.model.ListenerDiagnosticEvent
import com.campusfold.tracker.data.pref.AppPreferences
import com.campusfold.tracker.service.GmailNotificationListenerService
import com.campusfold.tracker.statement.StatementImportSummary
import com.campusfold.tracker.ui.BackupRestorePromptState
import com.campusfold.tracker.ui.StatementImportUiState
import com.campusfold.tracker.ui.TransactionViewModel
import com.campusfold.tracker.ui.components.FoldCard
import com.campusfold.tracker.ui.components.StatusPill
import com.campusfold.tracker.ui.sheets.StatementImportDialog
import com.campusfold.tracker.ui.sheets.SyncFromDateDialog
import com.campusfold.tracker.ui.theme.*
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class SettingsSubScreen {
    SYNC_DATA,
    BACKUP,
    RULES,
    REVIEW_QUEUE,
    CATEGORIES_VENDORS,
    DIAGNOSTICS
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: TransactionViewModel,
    onNavigateToAccounts: () -> Unit,
    onOpenAiCoach: () -> Unit
) {
    var subScreen by remember { mutableStateOf<SettingsSubScreen?>(null) }

    when (subScreen) {
        SettingsSubScreen.SYNC_DATA -> {
            SyncAndDataSubScreen(
                viewModel = viewModel,
                onBack = { subScreen = null }
            )
        }
        SettingsSubScreen.BACKUP -> {
            BackupSubScreen(
                viewModel = viewModel,
                onBack = { subScreen = null }
            )
        }
        SettingsSubScreen.RULES -> {
            RulesScreen(
                viewModel = viewModel,
                onNavigateBack = { subScreen = null }
            )
        }
        SettingsSubScreen.REVIEW_QUEUE -> {
            VendorsCategoriesScreen(
                viewModel = viewModel,
                initialTab = 1,
                onBack = { subScreen = null }
            )
        }
        SettingsSubScreen.CATEGORIES_VENDORS -> {
            VendorsCategoriesScreen(
                viewModel = viewModel,
                initialTab = 3,
                onBack = { subScreen = null }
            )
        }
        SettingsSubScreen.DIAGNOSTICS -> {
            DiagnosticsScreen(
                onDismiss = { subScreen = null }
            )
        }
        null -> {
            MainSettingsContent(
                viewModel = viewModel,
                onNavigateToAccounts = onNavigateToAccounts,
                onOpenAiCoach = onOpenAiCoach,
                onOpenSubScreen = { subScreen = it }
            )
        }
    }
}

@Composable
private fun MainSettingsContent(
    viewModel: TransactionViewModel,
    onNavigateToAccounts: () -> Unit,
    onOpenAiCoach: () -> Unit,
    onOpenSubScreen: (SettingsSubScreen) -> Unit
) {
    val isSyncing by viewModel.isSyncing.collectAsStateWithLifecycle()
    val allRules by viewModel.allRules.collectAsStateWithLifecycle()
    val pendingReviewItems by viewModel.pendingReviewItems.collectAsStateWithLifecycle()
    val autoUseBankBalances by viewModel.autoUseBankBalances.collectAsStateWithLifecycle()
    val userName by viewModel.userName.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val dynamicColor by viewModel.dynamicColor.collectAsStateWithLifecycle()
    val seedColorHex by viewModel.seedColorHex.collectAsStateWithLifecycle()
    val normalizedThemeMode = themeMode.trim().uppercase(Locale.ROOT)
    val supportsDynamicColor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val dynamicColorActive = dynamicColor && supportsDynamicColor

    var showEditNameDialog by remember { mutableStateOf(false) }
    var showClearTxConfirmDialog by remember { mutableStateOf(false) }
    var showResetAllConfirmDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 100.dp)
    ) {
        // Top Header
        item {
            Column {
                Text(
                    text = "CAMPUS FOLD",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = CampusFoldColors.textMuted
                )
                Text(
                    text = "Settings & Preferences",
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() }
                )
            }
        }

        // 1. Sync & Data Card
        item {
            FoldCard(
                modifier = Modifier.clickable { onOpenSubScreen(SettingsSubScreen.SYNC_DATA) }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.secondaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.SyncAlt, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(20.dp))
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Sync & Data",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Gmail notification listener, SMS, bank senders",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isSyncing) {
                            StatusPill(
                                text = "Syncing",
                                bgColor = MaterialTheme.colorScheme.secondaryContainer,
                                textColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                fontSize = 10.sp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = CampusFoldColors.textMuted)
                    }
                }
            }
        }

        // 2. Backup & Restore Card
        item {
            FoldCard(
                modifier = Modifier.clickable { onOpenSubScreen(SettingsSubScreen.BACKUP) }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Backup, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Backup & Restore",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Encrypted or plaintext JSON backup",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = CampusFoldColors.textMuted)
                }
            }
        }

        // 3. Organize & Automation Card
        item {
            FoldCard {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "ORGANIZATION & AUTOMATION",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = CampusFoldColors.textMuted,
                        modifier = Modifier.semantics { heading() }
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    // Categories & Vendors
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenSubScreen(SettingsSubScreen.CATEGORIES_VENDORS) }
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Category, contentDescription = null, tint = CampusFoldColors.warn, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Categories & Vendors", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = CampusFoldColors.textMuted)
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))

                    // Review Queue
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenSubScreen(SettingsSubScreen.REVIEW_QUEUE) }
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.RateReview, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Review Queue", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (pendingReviewItems.isNotEmpty()) {
                                StatusPill(
                                    text = "${pendingReviewItems.size} pending",
                                    bgColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    textColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                    fontSize = 10.sp
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = CampusFoldColors.textMuted)
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))

                    // Rules Management
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenSubScreen(SettingsSubScreen.RULES) }
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Rule, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Automation Rules", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusPill(
                                text = "${allRules.size} rules",
                                bgColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                textColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = CampusFoldColors.textMuted)
                        }
                    }
                }
            }
        }

        // 4. Accounts Card
        item {
            FoldCard {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "ACCOUNTS & BALANCES",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = CampusFoldColors.textMuted,
                        modifier = Modifier.semantics { heading() }
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onNavigateToAccounts() }
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.AccountBalance, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Manage Bank Accounts & Cards", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = CampusFoldColors.textMuted)
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Auto-use bank-reported balances", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                "Automatically anchor derived balance to latest balance stated in SMS / Email",
                                fontSize = 11.sp,
                                color = CampusFoldColors.textMuted
                            )
                        }
                        Switch(
                            checked = autoUseBankBalances,
                            onCheckedChange = { viewModel.setAutoUseBankBalances(it) }
                        )
                    }
                }
            }
        }

        // 5. AI Assistant & Coach Card
        item {
            FoldCard {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "AI ASSISTANT & HEALTH",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = CampusFoldColors.textMuted,
                        modifier = Modifier.semantics { heading() }
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenAiCoach() }
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Psychology, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("AI Financial Coach", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = CampusFoldColors.textMuted)
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenSubScreen(SettingsSubScreen.DIAGNOSTICS) }
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.BugReport, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("AI Diagnostics & Logs", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = CampusFoldColors.textMuted)
                    }
                }
            }
        }

        // 6. Appearance & Profile Card
        item {
            FoldCard {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "APPEARANCE & PROFILE",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = CampusFoldColors.textMuted,
                        modifier = Modifier.semantics { heading() }
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    // Display Name
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showEditNameDialog = true }
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Display name", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                if (userName.isNotBlank()) userName else "Not set (optional)",
                                fontSize = 12.sp,
                                color = if (userName.isNotBlank()) MaterialTheme.colorScheme.primary else CampusFoldColors.textMuted
                            )
                        }
                        Icon(Icons.Default.Edit, contentDescription = null, tint = CampusFoldColors.textMuted, modifier = Modifier.size(16.dp))
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))

                    // Theme mode: System, Dark, Light
                    Text("Theme mode", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val themeOptions = listOf(
                            "SYSTEM" to "System",
                            "DARK" to "Dark",
                            "LIGHT" to "Light"
                        )
                        themeOptions.forEach { (value, label) ->
                            val isSelected = normalizedThemeMode == value
                            FilterChip(
                                selected = isSelected,
                                onClick = { viewModel.setThemeMode(value) },
                                label = { Text(label, fontSize = 12.sp, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = isSelected,
                                    borderColor = MaterialTheme.colorScheme.outlineVariant,
                                    selectedBorderColor = Color.Transparent
                                )
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))

                    // Dynamic colors
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Dynamic colors", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                "Follows your wallpaper on Android 12+. Uses the seed color below on older versions.",
                                fontSize = 11.sp,
                                color = CampusFoldColors.textMuted,
                                lineHeight = 15.sp
                            )
                        }
                        Switch(
                            checked = dynamicColor,
                            onCheckedChange = { viewModel.setDynamicColor(it) }
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))

                    // Seed color swatches (8 presets, >=48dp touch targets)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Seed color", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                        if (dynamicColorActive) {
                            Text(
                                "Wallpaper active",
                                fontSize = 11.sp,
                                color = CampusFoldColors.textMuted
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))

                    val activePresetHex = seedColorHex.trim().uppercase(Locale.ROOT)
                    val firstRow = SEED_COLOR_PRESETS.take(4)
                    val secondRow = SEED_COLOR_PRESETS.drop(4)
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(firstRow, secondRow).forEach { rowPresets ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                rowPresets.forEach { preset ->
                                    val swatchColor = parseHexColor(preset.hex)
                                    val isSelected = activePresetHex == preset.hex.uppercase(Locale.ROOT)
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .semantics {
                                                contentDescription = preset.name
                                                role = Role.RadioButton
                                                selected = isSelected && !dynamicColorActive
                                            }
                                            .clickable(
                                                enabled = !dynamicColorActive,
                                                role = Role.RadioButton
                                            ) {
                                                viewModel.setSeedColorHex(preset.hex)
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .then(
                                                    if (isSelected) {
                                                        Modifier.border(
                                                            2.dp,
                                                            if (dynamicColorActive) MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.onSurface,
                                                            CircleShape
                                                        )
                                                    } else Modifier
                                                )
                                                .padding(if (isSelected) 3.dp else 0.dp)
                                                .clip(CircleShape)
                                                .background(if (dynamicColorActive) swatchColor.copy(alpha = 0.42f) else swatchColor),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (isSelected && !dynamicColorActive) {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = null,
                                                    tint = if (contrastRatio(Color.White, swatchColor) >= contrastRatio(Color.Black, swatchColor)) Color.White else Color.Black,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (dynamicColorActive) {
                        Text(
                            text = "Turn off Dynamic colors to pick a custom seed palette.",
                            fontSize = 11.sp,
                            color = CampusFoldColors.textMuted
                        )
                    } else {
                        val activeName = SEED_COLOR_PRESETS.firstOrNull { it.hex.equals(activePresetHex, ignoreCase = true) }?.name ?: "Emerald"
                        Text(
                            text = "Selected: $activeName",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // 7. Danger Zone Card
        item {
            FoldCard(
                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "DANGER ZONE",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.semantics { heading() }
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Data reset operations cannot be undone without a backup file.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showClearTxConfirmDialog = true },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Clear Txns", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }

                        Button(
                            onClick = { showResetAllConfirmDialog = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Reset All", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }

    // Edit Display Name Dialog
    if (showEditNameDialog) {
        var tempName by remember { mutableStateOf(userName) }
        AlertDialog(
            onDismissRequest = { showEditNameDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Display name", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface) },
            text = {
                OutlinedTextField(
                    value = tempName,
                    onValueChange = { tempName = it },
                    label = { Text("Your name (optional)", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.setUserName(tempName)
                        showEditNameDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditNameDialog = false }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }

    // Clear Transactions Only Confirm Dialog (requires typing "DELETE")
    if (showClearTxConfirmDialog) {
        var inputConfirm by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showClearTxConfirmDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Clear Transactions Only?", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.destructive_clear_transactions_warning),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Type DELETE to confirm:",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = CampusFoldColors.warn
                    )
                    OutlinedTextField(
                        value = inputConfirm,
                        onValueChange = { inputConfirm = it },
                        placeholder = { Text("DELETE") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearTransactionsOnly()
                        showClearTxConfirmDialog = false
                    },
                    enabled = inputConfirm.trim() == "DELETE",
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Delete Transactions")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearTxConfirmDialog = false }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }

    // Reset Everything Confirm Dialog (requires typing "DELETE")
    if (showResetAllConfirmDialog) {
        var inputConfirm by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showResetAllConfirmDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Reset Entire App to Defaults?", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.destructive_reset_app_warning),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Type DELETE to confirm total wipe:",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = CampusFoldColors.warn
                    )
                    OutlinedTextField(
                        value = inputConfirm,
                        onValueChange = { inputConfirm = it },
                        placeholder = { Text("DELETE") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.resetEverything()
                        showResetAllConfirmDialog = false
                    },
                    enabled = inputConfirm.trim() == "DELETE",
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Total Wipe & Reset")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetAllConfirmDialog = false }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }
}

/**
 * Sync & Data Pushed Sub-Screen
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SyncAndDataSubScreen(
    viewModel: TransactionViewModel,
    onBack: () -> Unit
) {
    BackHandler { onBack() }

    val scope = rememberCoroutineScope()
    val isGmailNotifEnabled by viewModel.isGmailNotificationEnabled.collectAsStateWithLifecycle()
    val isGmailListenerConnected by viewModel.isGmailListenerConnected.collectAsStateWithLifecycle()
    val listenerDiagnostics by viewModel.listenerDiagnostics.collectAsStateWithLifecycle()
    val detailedDebugLoggingEnabled by viewModel.detailedDebugLoggingEnabled.collectAsStateWithLifecycle()
    val detailedLogEntries by viewModel.detailedLogEntries.collectAsStateWithLifecycle()
    val detailedLogStats by viewModel.detailedLogStats.collectAsStateWithLifecycle()
    val statementImportState by viewModel.statementImportState.collectAsStateWithLifecycle()
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val syncGmailOnOpen by viewModel.syncGmailOnOpen.collectAsStateWithLifecycle()
    val scanAllSenders by viewModel.scanAllSenders.collectAsStateWithLifecycle()
    val customBankSenders by viewModel.customBankSenders.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isSyncing.collectAsStateWithLifecycle()
    val isGmailSyncing by viewModel.isGmailSyncing.collectAsStateWithLifecycle()
    val isScanningSms by viewModel.isSyncing.collectAsStateWithLifecycle()
    val smsScanStatus by viewModel.smsScanStatus.collectAsStateWithLifecycle()
    val gmailLastSync by viewModel.gmailLastSyncTimestamp.collectAsStateWithLifecycle()
    val smsLastSync by viewModel.lastSmsSyncTimestamp.collectAsStateWithLifecycle()
    val syncStats by viewModel.gmailSyncStats.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val appPrefs = remember(context) {
        CampusFoldApplication.containerOrNull(context)?.preferences ?: AppPreferences(context)
    }
    val detailedDebugLoggingExpiresAt by appPrefs.detailedDebugLoggingExpiresAt.collectAsStateWithLifecycle(initialValue = 0L)
    var newSenderInput by remember { mutableStateOf("") }
    var showSmsDateDialog by remember { mutableStateOf(false) }
    var pendingSmsAction by remember { mutableStateOf<String?>(null) }
    var showDiagnosticsExpanded by remember { mutableStateOf(false) }
    var showDetailedLogPreview by remember { mutableStateOf(false) }
    var lastImportSummary by remember { mutableStateOf<StatementImportSummary?>(null) }

    LaunchedEffect(Unit) {
        viewModel.ensureDetailedLogsLoaded()
    }

    val detailedLogExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.exportDetailedLogs(uri)
        }
    }

    val smsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingSmsAction
        pendingSmsAction = null
        if (granted) {
            when (action) {
                "DIALOG" -> showSmsDateDialog = true
                "SYNC_NOW" -> viewModel.rescanSms()
            }
        } else {
            viewModel.reportStatusMessage("READ_SMS permission denied. Grant SMS access in App Settings to sync SMS.")
        }
    }

    fun requestSmsPermissionThen(action: String) {
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_SMS
        ) == PackageManager.PERMISSION_GRANTED
        if (hasPermission) {
            when (action) {
                "DIALOG" -> showSmsDateDialog = true
                "SYNC_NOW" -> viewModel.rescanSms()
            }
        } else {
            pendingSmsAction = action
            smsPermissionLauncher.launch(Manifest.permission.READ_SMS)
        }
    }

    LaunchedEffect(statementImportState) {
        val state = statementImportState
        if (state is StatementImportUiState.Completed) {
            lastImportSummary = state.summary
        }
    }

    val statementFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.loadBankStatement(uri)
        }
    }

    val dateFormatter = remember { SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()) }
    val diagTimeFormatter = remember { SimpleDateFormat("dd MMM, HH:mm:ss", Locale.getDefault()) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 100.dp)
    ) {
        // Subscreen Top Bar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(22.dp))
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = "SETTINGS / SYNC",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        text = "Sync & Data Management",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.semantics { heading() }
                    )
                }
            }
        }

        // Section 1: Gmail Notification Listener
        item {
            val listenerStatusColor = when {
                isGmailNotifEnabled && isGmailListenerConnected -> CampusFoldColors.income
                else -> CampusFoldColors.warn
            }
            val listenerStatusTitle = when {
                isGmailNotifEnabled && isGmailListenerConnected -> "Connected (Live)"
                isGmailNotifEnabled -> "Enabled — Reconnecting"
                else -> "Permission Needed"
            }

            FoldCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "GMAIL NOTIFICATION LISTENER",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = CampusFoldColors.textMuted
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(listenerStatusColor)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = listenerStatusTitle,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isGmailNotifEnabled) listenerStatusColor else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = when {
                                    isGmailNotifEnabled && isGmailListenerConnected ->
                                        "Reads bank alert notifications from Gmail locally on your device. No Google login required."
                                    isGmailNotifEnabled ->
                                        "Access is granted; Android is rebinding the listener service. Tap Refresh Status or toggle access if stuck."
                                    else ->
                                        "Reads bank alert notifications from the Gmail app locally on your device. No Google login required."
                                },
                                fontSize = 11.sp,
                                color = CampusFoldColors.textMuted
                            )
                        }
                    }

                    if (!isGmailNotifEnabled) {
                        Surface(
                            color = CampusFoldColors.warnContainer,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Android 13–15: If the toggle is greyed out, open App Info → ⋮ → Allow restricted settings first.",
                                fontSize = 11.sp,
                                color = CampusFoldColors.onWarnContainer,
                                lineHeight = 15.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.refreshGmailNotificationStatus() },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Refresh Status", fontSize = 11.sp, maxLines = 1)
                        }

                        Button(
                            onClick = { viewModel.openGmailNotificationSettings(context) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1.2f)
                        ) {
                            Text(
                                if (isGmailNotifEnabled) "Notification Settings" else "Grant Access",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = { viewModel.scanActiveGmailNotifications() },
                        enabled = isGmailNotifEnabled,
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (isGmailNotifEnabled) MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = null,
                            tint = if (isGmailNotifEnabled) MaterialTheme.colorScheme.secondary else CampusFoldColors.textMuted,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            "Scan Active",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isGmailNotifEnabled) MaterialTheme.colorScheme.secondary else CampusFoldColors.textMuted
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)

                    // Collapsible Recent Listener Activity (last 15 redacted events)
                    val listenerDiagStateDesc = stringResource(
                        if (showDiagnosticsExpanded) R.string.state_expanded else R.string.state_collapsed
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .semantics { stateDescription = listenerDiagStateDesc }
                            .clickable { showDiagnosticsExpanded = !showDiagnosticsExpanded }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                if (showDiagnosticsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Recent Listener Activity (${listenerDiagnostics.size})",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (listenerDiagnostics.isNotEmpty()) {
                            TextButton(
                                onClick = { viewModel.clearListenerDiagnostics() },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.heightIn(min = 36.dp)
                            ) {
                                Text("Clear", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }

                    if (showDiagnosticsExpanded) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (listenerDiagnostics.isEmpty()) {
                                Text(
                                    text = "No recent Gmail notification events recorded yet.",
                                    fontSize = 11.sp,
                                    color = CampusFoldColors.textMuted,
                                    modifier = Modifier.padding(12.dp)
                                )
                            } else {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listenerDiagnostics.take(15).forEachIndexed { idx, event ->
                                        ListenerDiagnosticRow(
                                            event = event,
                                            formatter = diagTimeFormatter
                                        )
                                        if (idx < listenerDiagnostics.take(15).lastIndex) {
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

        // Section 2: Sync Toggles
        item {
            FoldCard {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "SYNC BEHAVIOR",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = CampusFoldColors.textMuted
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Sync on app open", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                            Text("Silently fetch new bank messages when app opens", fontSize = 11.sp, color = CampusFoldColors.textMuted)
                        }
                        Switch(
                            checked = syncGmailOnOpen,
                            onCheckedChange = { viewModel.setSyncGmailOnOpen(it) }
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Scan all senders (Relaxed filter)", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                            Text("Scan messages even if sender does not match official bank domains", fontSize = 11.sp, color = CampusFoldColors.textMuted)
                        }
                        Switch(
                            checked = scanAllSenders,
                            onCheckedChange = { viewModel.setScanAllSenders(it) }
                        )
                    }
                }
            }
        }

        // Section 3: Bank Email Senders List
        item {
            FoldCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "BANK EMAIL SENDERS",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = CampusFoldColors.textMuted
                    )
                    Text(
                        text = "Standard RBI domains (.bank.in, .fin.in) and official addresses are matched automatically. Add custom bank sender emails below:",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // Chips of senders
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        customBankSenders.forEach { sender ->
                            InputChip(
                                selected = false,
                                onClick = {},
                                modifier = Modifier.heightIn(min = 48.dp),
                                label = { Text(sender, fontSize = 11.sp) },
                                trailingIcon = {
                                    IconButton(
                                        onClick = { viewModel.removeCustomBankSender(sender) },
                                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = "Remove $sender",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                },
                                colors = InputChipDefaults.inputChipColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                    labelColor = MaterialTheme.colorScheme.secondary,
                                    trailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            )
                        }
                    }

                    // Add new sender row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = newSenderInput,
                            onValueChange = { newSenderInput = it },
                            placeholder = { Text("e.g. alerts@mybank.com", fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MaterialTheme.colorScheme.secondary,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                            )
                        )
                        Button(
                            onClick = {
                                if (newSenderInput.isNotBlank()) {
                                    viewModel.addCustomBankSender(newSenderInput.trim())
                                    newSenderInput = ""
                                }
                            },
                            enabled = newSenderInput.isNotBlank(),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondary,
                                contentColor = MaterialTheme.colorScheme.onSecondary,
                                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        ) {
                            Text("+ Add")
                        }
                    }
                }
            }
        }

        // Section 4: Gmail Sync Triggers
        item {
            FoldCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "GMAIL SYNC EXECUTION",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = CampusFoldColors.textMuted
                    )

                    val gmailStatusText = if (gmailLastSync > 0L) {
                        "Last synced: ${dateFormatter.format(Date(gmailLastSync))}"
                    } else "Never synced"
                    Text(gmailStatusText, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    // Last Sync Panel
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "LAST SYNC METRICS",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = CampusFoldColors.textMuted
                                )
                                if (syncStats != null) {
                                    Text(
                                        text = if (syncStats?.lastError == null) "COMPLETED" else "FAILED",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (syncStats?.lastError == null) CampusFoldColors.income else MaterialTheme.colorScheme.error
                                    )
                                }
                            }

                            if (syncStats != null) {
                                val s = syncStats!!
                                val attemptTimeText = if (s.timestamp > 0L) dateFormatter.format(Date(s.timestamp)) else "N/A"
                                val successTimeText = if (s.lastSuccessTimestamp > 0L) {
                                    dateFormatter.format(Date(s.lastSuccessTimestamp))
                                } else if (gmailLastSync > 0L) {
                                    dateFormatter.format(Date(gmailLastSync))
                                } else "Never"

                                Text("Last attempt: $attemptTimeText (${s.source}) · ${if (s.lastError == null) "Success" else "Failed"}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface)
                                Text("Last successful sync: $successTimeText", fontSize = 11.sp, color = CampusFoldColors.income)

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("Fetched", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text("${s.emailsFetched}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
                                    }
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("Filtered", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text("${s.filteredOut}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
                                    }
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("Parsed", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text("${s.parsed}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = CampusFoldColors.income, style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
                                    }
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("Review", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text("${s.sentToReview}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = CampusFoldColors.warn, style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
                                    }
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("Saved", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text("${s.saved}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary, style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
                                    }
                                }

                                if (!s.lastError.isNullOrBlank()) {
                                    val errorMessage = if (s.source.equals("NOTIFICATION", ignoreCase = true)) {
                                        "Last error: Listener error — check notification access or recent activity above."
                                    } else {
                                        "Last error: Sync failed — check permissions or network."
                                    }
                                    Text(
                                        text = errorMessage,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.error,
                                        fontWeight = FontWeight.Medium
                                    )
                                } else {
                                    Text(
                                        text = "Last error: None",
                                        fontSize = 11.sp,
                                        color = CampusFoldColors.textMuted
                                    )
                                }
                            } else {
                                Text(
                                    text = "No sync has been recorded yet.",
                                    fontSize = 11.sp,
                                    color = CampusFoldColors.textMuted
                                )
                            }
                        }
                    }

                    Button(
                        onClick = { viewModel.openGmailNotificationSettings(context) },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.secondary,
                            contentColor = MaterialTheme.colorScheme.onSecondary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (isGmailNotifEnabled) "Manage Notification Access" else "Enable Notification Access",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Section 4.5: Bank Statement Import
        item {
            FoldCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "BANK STATEMENT IMPORT",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = CampusFoldColors.textMuted
                    )
                    Text(
                        text = "Import bank/card spreadsheets (CSV, TSV, XLSX) or PDFs (Axis Bank, GPay, PhonePe, Paytm, Slice, ICICI — including password-protected). Processed 100% on-device.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 17.sp
                    )

                    lastImportSummary?.let { summary ->
                        Surface(
                            color = CampusFoldColors.incomeContainer,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = CampusFoldColors.onIncomeContainer,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = buildString {
                                        append("Last import: ${summary.importedCount} new")
                                        if (summary.enrichedCount > 0) append(", ${summary.enrichedCount} enriched")
                                        if (summary.skippedCount > 0) append(", ${summary.skippedCount} skipped")
                                        if (summary.balanceUpdated) append(" · balance updated")
                                    },
                                    fontSize = 11.sp,
                                    color = CampusFoldColors.onIncomeContainer,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    Button(
                        onClick = {
                            statementFileLauncher.launch(
                                arrayOf(
                                    "application/pdf",
                                    "text/csv",
                                    "text/comma-separated-values",
                                    "text/tab-separated-values",
                                    "text/plain",
                                    "*/*"
                                )
                            )
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Import Statement (CSV / XLSX / PDF)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Section 5: SMS Sync Triggers
        item {
            FoldCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "SMS SYNC EXECUTION",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = CampusFoldColors.textMuted
                    )

                    val smsStatusText = if (smsLastSync > 0L) {
                        "Last scanned: ${dateFormatter.format(Date(smsLastSync))}"
                    } else "Never scanned"
                    Text(smsStatusText, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    if (!smsScanStatus.isNullOrBlank()) {
                        val statusText = smsScanStatus!!
                        val isSmsError = statusText.contains("denied", ignoreCase = true) ||
                            statusText.contains("Unable to read", ignoreCase = true) ||
                            statusText.contains("failed", ignoreCase = true)
                        val statusColor = when {
                            isSmsError -> MaterialTheme.colorScheme.error
                            isScanningSms -> MaterialTheme.colorScheme.secondary
                            statusText.contains("done", ignoreCase = true) -> CampusFoldColors.income
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Text(
                            text = statusText,
                            fontSize = 11.sp,
                            color = statusColor,
                            lineHeight = 15.sp
                        )
                        if (isSmsError) {
                            TextButton(
                                onClick = { detailedLogExportLauncher.launch(suggestedIngestionLogFilename()) },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                                modifier = Modifier.heightIn(min = 36.dp)
                            ) {
                                Icon(
                                    Icons.Default.FileDownload,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Export debug log",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { requestSmsPermissionThen("DIALOG") },
                            enabled = !isScanningSms,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Sync SMS from date", fontSize = 11.sp)
                        }

                        Button(
                            onClick = { requestSmsPermissionThen("SYNC_NOW") },
                            enabled = !isScanningSms,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (isScanningSms) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    color = MaterialTheme.colorScheme.secondary,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Text(if (isScanningSms) "Scanning..." else "Sync Now", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Section 6: Detailed Ingestion Debug Log
        item {
            FoldCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "DETAILED INGESTION LOG",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = CampusFoldColors.textMuted,
                        modifier = Modifier.semantics { heading() }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp)
                        ) {
                            Text("Detailed Debug Logging", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = stringResource(R.string.diagnostic_logging_summary),
                                fontSize = 11.sp,
                                color = CampusFoldColors.textMuted,
                                lineHeight = 15.sp
                            )
                        }
                        Switch(
                            checked = detailedDebugLoggingEnabled,
                            onCheckedChange = { viewModel.setDetailedDebugLoggingEnabled(it) }
                        )
                    }

                    if (detailedDebugLoggingEnabled) {
                        val expiryStatusText = if (detailedDebugLoggingExpiresAt > 0L) {
                            "Active · ${formatRemainingDebugTime(detailedDebugLoggingExpiresAt)}"
                        } else {
                            "Active · 24h auto-expiry"
                        }
                        Text(
                            text = expiryStatusText,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CampusFoldColors.income
                        )
                    }

                    Text(
                        text = "${detailedLogStats.entryCount} entr${if (detailedLogStats.entryCount == 1) "y" else "ies"} · ${formatLogBytes(detailedLogStats.sizeBytes)} (max 500 / 5 MB)",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    IngestionLogActionRow(
                        hasEntries = detailedLogStats.entryCount > 0 || detailedLogEntries.isNotEmpty(),
                        onExport = {
                            detailedLogExportLauncher.launch(suggestedIngestionLogFilename())
                        },
                        onShare = { viewModel.shareDetailedLogs(context) },
                        onClear = { viewModel.clearDetailedLogs() }
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)

                    val detailedPreviewStateDesc = stringResource(
                        if (showDetailedLogPreview) R.string.state_expanded else R.string.state_collapsed
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .semantics { stateDescription = detailedPreviewStateDesc }
                            .clickable { showDetailedLogPreview = !showDetailedLogPreview }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                if (showDetailedLogPreview) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Preview Latest Entries (${detailedLogEntries.size})",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (showDetailedLogPreview) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (detailedLogEntries.isEmpty()) {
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
                                    val preview = detailedLogEntries.take(25)
                                    preview.forEachIndexed { idx, entry ->
                                        DetailedLogPreviewRow(entry = entry, timeFormatter = diagTimeFormatter)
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
    }

    if (showSmsDateDialog) {
        SyncFromDateDialog(
            isScanning = isScanningSms,
            onDismiss = { showSmsDateDialog = false },
            onConfirmSync = { startDateMillis, forceRescan ->
                viewModel.scanInboxFromDate(startDateMillis, forceRescan = forceRescan)
                showSmsDateDialog = false
            }
        )
    }

    if (statementImportState !is StatementImportUiState.Idle) {
        StatementImportDialog(
            state = statementImportState,
            accounts = accounts,
            onSubmitPassword = { password -> viewModel.submitStatementPassword(password) },
            onAccountSelected = { accountId -> viewModel.recomputeStatementDuplicates(accountId) },
            onConfirmColumnMapping = { mapping, remember ->
                viewModel.confirmStatementColumnMapping(mapping, remember)
            },
            onConfirmImport = { selectedRows, targetAccountId, createAccountHint, updateClosingBalance ->
                viewModel.importStatementRows(
                    selectedRows = selectedRows,
                    targetAccountId = targetAccountId,
                    createAccountHint = createAccountHint,
                    updateClosingBalance = updateClosingBalance
                )
            },
            onExportDebugLog = {
                detailedLogExportLauncher.launch(suggestedIngestionLogFilename())
            },
            onDismiss = { viewModel.dismissStatementImport() }
        )
    }
}

@Composable
private fun ListenerDiagnosticRow(
    event: ListenerDiagnosticEvent,
    formatter: SimpleDateFormat
) {
    val (bgColor, textColor, label) = when (event.outcome) {
        GmailNotificationListenerService.OUTCOME_IMPORTED -> Triple(CampusFoldColors.incomeContainer, CampusFoldColors.onIncomeContainer, "IMPORTED")
        GmailNotificationListenerService.OUTCOME_ENRICHED -> Triple(CampusFoldColors.transferContainer, CampusFoldColors.onTransferContainer, "ENRICHED")
        GmailNotificationListenerService.OUTCOME_DUPLICATE -> Triple(CampusFoldColors.ccBillContainer, CampusFoldColors.onCcBillContainer, "DUPLICATE")
        GmailNotificationListenerService.OUTCOME_REDACTED -> Triple(CampusFoldColors.warnContainer, CampusFoldColors.onWarnContainer, "REDACTED")
        GmailNotificationListenerService.OUTCOME_UNPARSED -> Triple(CampusFoldColors.warnContainer, CampusFoldColors.onWarnContainer, "UNPARSED")
        GmailNotificationListenerService.OUTCOME_ERROR -> Triple(CampusFoldColors.expenseContainer, CampusFoldColors.onExpenseContainer, "ERROR")
        GmailNotificationListenerService.OUTCOME_FILTERED_SENDER -> Triple(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurfaceVariant, "SENDER")
        GmailNotificationListenerService.OUTCOME_FILTERED_SUBJECT -> Triple(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurfaceVariant, "FILTERED")
        else -> Triple(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurfaceVariant, event.outcome.take(10))
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = formatter.format(Date(event.timestamp)),
            fontFamily = FontFamily.Monospace,
            fontSize = 9.sp,
            color = CampusFoldColors.textMuted
        )
        StatusPill(
            text = label,
            bgColor = bgColor,
            textColor = textColor,
            fontSize = 9.sp
        )
        Text(
            text = event.detail.ifBlank { "—" },
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * Backup & Restore Sub-Screen
 */
@Composable
fun BackupSubScreen(
    viewModel: TransactionViewModel,
    onBack: () -> Unit
) {
    BackHandler { onBack() }
    val context = LocalContext.current
    val backupRestorePrompt by viewModel.backupRestorePrompt.collectAsStateWithLifecycle()
    var showExportConfigDialog by remember { mutableStateOf(false) }
    var pendingExportPassphrase by remember { mutableStateOf<String?>(null) }
    var pendingExportIncludeRawSms by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        val passphrase = pendingExportPassphrase
        val includeRawSms = pendingExportIncludeRawSms
        pendingExportPassphrase = null
        pendingExportIncludeRawSms = false
        if (uri != null) {
            viewModel.exportBackup(
                context = context,
                uri = uri,
                passphrase = passphrase,
                includeRawSms = includeRawSms
            )
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.prepareImportBackup(context, uri)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 100.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(22.dp))
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = "SETTINGS / BACKUP",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Backup & Restore",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.semantics { heading() }
                    )
                }
            }
        }

        item {
            FoldCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "ENCRYPTED & JSON BACKUP",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = CampusFoldColors.textMuted,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text = stringResource(R.string.backup_export_summary),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 17.sp
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(R.string.privacy_local_data_summary),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 16.sp,
                            modifier = Modifier.padding(12.dp)
                        )
                    }

                    Button(
                        onClick = { showExportConfigDialog = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Export Backup", fontWeight = FontWeight.Bold)
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    OutlinedButton(
                        onClick = {
                            importLauncher.launch(arrayOf("application/json", "*/*"))
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Restore from Backup", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    if (showExportConfigDialog) {
        BackupExportConfigDialog(
            onDismiss = { showExportConfigDialog = false },
            onConfirmExport = { passphrase, includeRawSms ->
                showExportConfigDialog = false
                pendingExportPassphrase = passphrase
                pendingExportIncludeRawSms = includeRawSms
                val timeStamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date())
                exportLauncher.launch("CampusFold_Backup_$timeStamp.json")
            }
        )
    }

    BackupRestorePromptDialogs(
        state = backupRestorePrompt,
        onConfirmPlaintext = { uri ->
            viewModel.importBackup(context, uri, passphrase = null)
        },
        onSubmitPassphrase = { uri, passphrase ->
            viewModel.importBackup(context, uri, passphrase = passphrase)
        },
        onDismiss = { viewModel.dismissBackupRestorePrompt() }
    )
}

internal fun formatRemainingDebugTime(expiresAtMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    val remainingMs = (expiresAtMs - nowMs).coerceAtLeast(0L)
    if (remainingMs == 0L) return "Expired (purging on next check)"
    val totalMinutes = remainingMs / 60_000L
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    val timeText = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(expiresAtMs))
    return when {
        hours > 0L -> "expires in ${hours}h ${minutes}m (auto-off $timeText)"
        minutes > 0L -> "expires in ${minutes}m (auto-off $timeText)"
        else -> "expires in <1m (auto-off $timeText)"
    }
}

@Composable
internal fun BackupExportConfigDialog(
    onDismiss: () -> Unit,
    onConfirmExport: (passphrase: String?, includeRawSms: Boolean) -> Unit
) {
    var useEncryption by remember { mutableStateOf(true) }
    var passphrase by remember { mutableStateOf("") }
    var showPassphrase by remember { mutableStateOf(false) }
    var includeRawSms by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { passphrase = "" }
    }

    AlertDialog(
        onDismissRequest = {
            passphrase = ""
            onDismiss()
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = "Export Backup",
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.backup_export_summary),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 17.sp
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = "Encrypt with passphrase",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Recommended (AES-256-GCM)",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Switch(
                        checked = useEncryption,
                        onCheckedChange = { useEncryption = it }
                    )
                }

                if (useEncryption) {
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("Backup passphrase", fontSize = 12.sp) },
                        singleLine = true,
                        visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { showPassphrase = !showPassphrase }) {
                                Icon(
                                    imageVector = if (showPassphrase) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showPassphrase) "Hide passphrase" else "Show passphrase",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    )
                    if (passphrase.isBlank()) {
                        Text(
                            text = "Enter a passphrase to encrypt this backup, or turn encryption off for plaintext JSON.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Surface(
                        color = CampusFoldColors.warnContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = null,
                                tint = CampusFoldColors.onWarnContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.backup_plaintext_warning),
                                fontSize = 11.sp,
                                color = CampusFoldColors.onWarnContainer,
                                lineHeight = 15.sp
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = "Include raw SMS text",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Off by default to keep raw bank messages out of backup files.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = includeRawSms,
                        onCheckedChange = { includeRawSms = it }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val chosenPass = if (useEncryption) passphrase else null
                    passphrase = ""
                    showPassphrase = false
                    onConfirmExport(chosenPass, includeRawSms)
                },
                enabled = !useEncryption || passphrase.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Text("Choose File & Export", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    passphrase = ""
                    onDismiss()
                }
            ) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}

@Composable
internal fun BackupRestorePromptDialogs(
    state: BackupRestorePromptState,
    onConfirmPlaintext: (Uri) -> Unit,
    onSubmitPassphrase: (Uri, String) -> Unit,
    onDismiss: () -> Unit
) {
    when (state) {
        is BackupRestorePromptState.Hidden -> Unit
        is BackupRestorePromptState.ConfirmPlaintext -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                title = {
                    Text(
                        text = "Confirm Backup Restore",
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                },
                text = {
                    Text(
                        text = "This will restore transactions, split items, accounts, categories, and rules from the selected plaintext JSON backup file. Existing records will be merged safely.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 17.sp
                    )
                },
                confirmButton = {
                    Button(
                        onClick = { onConfirmPlaintext(state.uri) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Text("Restore Now", fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            )
        }
        is BackupRestorePromptState.NeedsPassphrase -> {
            var passphrase by remember(state.uri) { mutableStateOf("") }
            var showPassphrase by remember(state.uri) { mutableStateOf(false) }

            DisposableEffect(state.uri) {
                onDispose { passphrase = "" }
            }

            AlertDialog(
                onDismissRequest = {
                    passphrase = ""
                    onDismiss()
                },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                title = {
                    Text(
                        text = "Encrypted Backup",
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Enter the passphrase used to encrypt this backup file.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = passphrase,
                            onValueChange = { passphrase = it },
                            label = { Text("Passphrase", fontSize = 12.sp) },
                            singleLine = true,
                            isError = !state.errorMessage.isNullOrBlank(),
                            visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                IconButton(onClick = { showPassphrase = !showPassphrase }) {
                                    Icon(
                                        imageVector = if (showPassphrase) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (showPassphrase) "Hide passphrase" else "Show passphrase",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        )
                        if (!state.errorMessage.isNullOrBlank()) {
                            Text(
                                text = state.errorMessage,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val submitted = passphrase
                            passphrase = ""
                            showPassphrase = false
                            onSubmitPassphrase(state.uri, submitted)
                        },
                        enabled = passphrase.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Text("Decrypt & Restore", fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            passphrase = ""
                            onDismiss()
                        }
                    ) {
                        Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            )
        }
        is BackupRestorePromptState.Importing -> {
            AlertDialog(
                onDismissRequest = {},
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                title = {
                    Text(
                        text = "Restoring Backup",
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                },
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.5.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Decrypting and importing backup...",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {}
            )
        }
    }
}
