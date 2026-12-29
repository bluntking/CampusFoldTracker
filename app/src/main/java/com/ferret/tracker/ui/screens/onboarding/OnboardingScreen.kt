package com.ferret.tracker.ui.screens.onboarding

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ferret.tracker.R
import com.ferret.tracker.ai.AiModelCatalog
import com.ferret.tracker.ai.AiModelStatus
import com.ferret.tracker.ai.LocalAiManager
import com.ferret.tracker.ui.TransactionViewModel
import com.ferret.tracker.ui.components.SuggestedDuplicateCard
import com.ferret.tracker.ui.theme.*
import com.ferret.tracker.core.money.CurrencyUtils
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.NumberFormat
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen(
    viewModel: TransactionViewModel,
    onOnboardingComplete: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var currentStep by remember { mutableStateOf(OnboardingStep.WELCOME) }
    var userNameInput by remember { mutableStateOf("") }

    // Permissions State
    var hasSmsPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasNotificationPermission by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            } else true
        )
    }

    val smsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        hasSmsPermission = perms[Manifest.permission.READ_SMS] == true ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted ||
                (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    }

    // AI Model State (only Qwen 500MB offered in onboarding)
    val systemRecommendedModel = AiModelCatalog.QWEN_0_5B
    var selectedAiModel by remember { mutableStateOf(AiModelCatalog.QWEN_0_5B) }
    val availableModels = remember { listOf(AiModelCatalog.QWEN_0_5B) }
    val aiStatus by LocalAiManager.modelStatus.collectAsStateWithLifecycle()
    var isTestingAi by remember { mutableStateOf(false) }
    var aiTestResult by remember { mutableStateOf<Boolean?>(null) }
    var aiTestError by remember { mutableStateOf<String?>(null) }

    // Storage Check
    val freeStorageGb = remember {
        try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val bytesAvailable = stat.availableBlocksLong * stat.blockSizeLong
            bytesAvailable / (1024.0 * 1024.0 * 1024.0)
        } catch (_: Exception) {
            4.0
        }
    }

    // Gmail Notification Listener State
    val isGmailNotifEnabled by viewModel.isGmailNotificationEnabled.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshGmailNotificationStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var includeAiTestStep by remember { mutableStateOf(false) }

    // Scanning State
    var selectedScanMonths by remember { mutableIntStateOf(3) }
    var isScanningInbox by remember { mutableStateOf(false) }
    var sawActiveScan by remember { mutableStateOf(false) }
    var scanProgressPercent by remember { mutableIntStateOf(0) }
    var scanStatusText by remember { mutableStateOf("Ready to scan") }

    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val allTransactions by viewModel.allTransactions.collectAsStateWithLifecycle()
    val vendorMappings by viewModel.vendorMappings.collectAsStateWithLifecycle()
    val suggestedDuplicates by viewModel.suggestedDuplicates.collectAsStateWithLifecycle()
    val smsWorkInfos by viewModel.smsWorkFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    LaunchedEffect(isScanningInbox) {
        if (isScanningInbox) {
            delay(1200)
            sawActiveScan = true
        }
    }

    LaunchedEffect(isScanningInbox, smsWorkInfos, sawActiveScan) {
        if (!isScanningInbox) return@LaunchedEffect
        val info = smsWorkInfos.firstOrNull() ?: return@LaunchedEffect
        when (info.state) {
            androidx.work.WorkInfo.State.ENQUEUED -> {
                sawActiveScan = true
            }
            androidx.work.WorkInfo.State.RUNNING -> {
                sawActiveScan = true
                val read = info.progress.getInt(com.ferret.tracker.worker.SmsScanWorker.PROGRESS_READ, 0)
                val added = info.progress.getInt(com.ferret.tracker.worker.SmsScanWorker.PROGRESS_ADDED, 0)
                scanProgressPercent = 50
                scanStatusText = if (read > 0) "Scanning SMS... $read read, $added txns found" else "Scanning SMS inbox..."
            }
            androidx.work.WorkInfo.State.SUCCEEDED -> {
                if (!sawActiveScan) return@LaunchedEffect
                val read = info.outputData.getInt(com.ferret.tracker.worker.SmsScanWorker.PROGRESS_READ, 0)
                val added = info.outputData.getInt(com.ferret.tracker.worker.SmsScanWorker.PROGRESS_ADDED, 0)
                scanProgressPercent = 100
                scanStatusText = "Scan Complete! $added transactions found ($read scanned)"
                kotlinx.coroutines.delay(600)
                isScanningInbox = false
                currentStep = OnboardingStep.DISCOVERY_REVIEW
            }
            androidx.work.WorkInfo.State.FAILED, androidx.work.WorkInfo.State.CANCELLED -> {
                if (!sawActiveScan) return@LaunchedEffect
                scanProgressPercent = 100
                scanStatusText = "Scan finished"
                kotlinx.coroutines.delay(400)
                isScanningInbox = false
                currentStep = OnboardingStep.DISCOVERY_REVIEW
            }
            else -> {}
        }
    }

    val visibleSteps = remember(includeAiTestStep) {
        if (includeAiTestStep) {
            listOf(
                OnboardingStep.PERMISSIONS,
                OnboardingStep.AI_OFFER,
                OnboardingStep.AI_TEST,
                OnboardingStep.GMAIL_SETUP,
                OnboardingStep.SCAN_MESSAGES,
                OnboardingStep.DISCOVERY_REVIEW
            )
        } else {
            listOf(
                OnboardingStep.PERMISSIONS,
                OnboardingStep.AI_OFFER,
                OnboardingStep.GMAIL_SETUP,
                OnboardingStep.SCAN_MESSAGES,
                OnboardingStep.DISCOVERY_REVIEW
            )
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            if (currentStep != OnboardingStep.WELCOME && currentStep != OnboardingStep.COMPLETED) {
                val stepIndex = visibleSteps.indexOf(currentStep).coerceAtLeast(0)
                TopAppBar(
                    title = {
                        Text(
                            text = "Step ${stepIndex + 1} of ${visibleSteps.size}",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                currentStep = if (stepIndex > 0) {
                                    visibleSteps[stepIndex - 1]
                                } else {
                                    OnboardingStep.WELCOME
                                }
                            }
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            }
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 24.dp)
        ) {
            AnimatedContent(
                targetState = currentStep,
                transitionSpec = {
                    (fadeIn(animationSpec = tween(220)) + slideInHorizontally { width -> width / 2 }) togetherWith
                            (fadeOut(animationSpec = tween(180)) + slideOutHorizontally { width -> -width / 2 })
                },
                label = "OnboardingStepAnim"
            ) { step ->
                when (step) {
                    // ─────────────────────────────────────────────────────────────
                    // Step (a): WELCOME & DATA PRIVACY
                    // ─────────────────────────────────────────────────────────────
                    OnboardingStep.WELCOME -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bottom = 24.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(top = 40.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(72.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Shield,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(36.dp)
                                    )
                                }

                                Spacer(modifier = Modifier.height(24.dp))

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Image(
                                        painter = painterResource(R.drawable.ic_ferret_mark),
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = "FERRET",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                        letterSpacing = 1.2.sp
                                    )
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                Text(
                                    text = "Welcome to Ferret",
                                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onBackground,
                                    textAlign = TextAlign.Center
                                )

                                Spacer(modifier = Modifier.height(8.dp))

                                Text(
                                    text = "100% Private Expense & Balance Tracker",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    textAlign = TextAlign.Center
                                )

                                Spacer(modifier = Modifier.height(24.dp))

                                // Privacy Guarantees Card
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                    shape = RoundedCornerShape(16.dp),
                                    border = androidx.compose.foundation.BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        PrivacyBullet(
                                            icon = Icons.Default.Lock,
                                            title = "Your data stays on your phone",
                                            desc = "No external analytics, no user tracking, and no proprietary servers."
                                        )
                                        PrivacyBullet(
                                            icon = Icons.Default.CloudSync,
                                            title = "Local capture, optional model downloads",
                                            desc = stringResource(R.string.onboarding_privacy_summary)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(24.dp))

                                OutlinedTextField(
                                    value = userNameInput,
                                    onValueChange = { userNameInput = it },
                                    label = { Text("What should we call you? (Optional)") },
                                    placeholder = { Text("e.g. Alex") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            Button(
                                onClick = {
                                    if (userNameInput.isNotBlank()) {
                                        viewModel.setUserName(userNameInput.trim())
                                    }
                                    currentStep = OnboardingStep.PERMISSIONS
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                            ) {
                                Text(
                                    text = "Get Started",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                            }
                        }
                    }

                    // ─────────────────────────────────────────────────────────────
                    // Step (b): PERMISSIONS (SMS & Notifications with 1-line reasons)
                    // ─────────────────────────────────────────────────────────────
                    OnboardingStep.PERMISSIONS -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bottom = 24.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.padding(top = 16.dp)) {
                                Text(
                                    text = "Permissions",
                                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.semantics { heading() }
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Ferret needs local access to your messages to automatically log bank transactions.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                Spacer(modifier = Modifier.height(24.dp))

                                // SMS Permission Card
                                PermissionCard(
                                    icon = Icons.Default.Sms,
                                    title = "SMS Access",
                                    reason = "Reads incoming transaction SMS to track your expenses and account balances automatically.",
                                    isGranted = hasSmsPermission
                                )

                                if (!hasSmsPermission) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Button(
                                        onClick = {
                                            smsPermissionLauncher.launch(
                                                arrayOf(
                                                    Manifest.permission.READ_SMS,
                                                    Manifest.permission.RECEIVE_SMS
                                                )
                                            )
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                    ) {
                                        Text(
                                            "Grant SMS Access",
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(14.dp))

                                // Notifications Permission Card (requested separately from SMS on Android 13+)
                                PermissionCard(
                                    icon = Icons.Default.Notifications,
                                    title = "Notification Alerts (Optional)",
                                    reason = "Alerts you before you exceed monthly category budgets and notifies you of friend settlements.",
                                    isGranted = hasNotificationPermission
                                )

                                if (!hasNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    OutlinedButton(
                                        onClick = {
                                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                    ) {
                                        Text("Enable Notification Alerts")
                                    }
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedButton(
                                    onClick = { currentStep = OnboardingStep.AI_OFFER },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 50.dp)
                                ) {
                                    Text(if (hasSmsPermission) "Continue" else "Skip Permissions for Now")
                                }
                            }
                        }
                    }

                    // ─────────────────────────────────────────────────────────────
                    // Step (c): OFFER AI MODEL DOWNLOAD
                    // ─────────────────────────────────────────────────────────────
                    OnboardingStep.AI_OFFER -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bottom = 24.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.padding(top = 16.dp)) {
                                Text(
                                    text = "Local AI Engine",
                                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.semantics { heading() }
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Optional on-device AI for categorizing messy UPI transactions and answering personal finance questions. ${stringResource(R.string.onboarding_wifi_model_note)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                Spacer(modifier = Modifier.height(20.dp))

                                // Model Spec Cards (Choice of Recommended vs Light)
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    availableModels.forEach { model ->
                                        val isSelected = selectedAiModel.id == model.id
                                        val isRecommended = model.id == systemRecommendedModel.id
                                        val sizeStr = if (model.id == AiModelCatalog.QWEN_0_5B.id) "~547 MB" else "~1.5 GB"
                                        val ramReq = if (model.id == AiModelCatalog.QWEN_0_5B.id) "Requires 3 GB RAM" else "Requires 6 GB RAM"

                                        Surface(
                                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                            shape = RoundedCornerShape(16.dp),
                                            border = androidx.compose.foundation.BorderStroke(
                                                if (isSelected) 2.dp else 1.dp,
                                                if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable(role = Role.RadioButton) { selectedAiModel = model }
                                        ) {
                                            Column(modifier = Modifier.padding(14.dp)) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        RadioButton(
                                                            selected = isSelected,
                                                            onClick = null
                                                        )
                                                        Text(
                                                            text = model.displayName,
                                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                                            color = MaterialTheme.colorScheme.onSurface
                                                        )
                                                    }
                                                    if (isRecommended) {
                                                        Surface(
                                                            color = MaterialTheme.colorScheme.primaryContainer,
                                                            shape = RoundedCornerShape(8.dp)
                                                        ) {
                                                            Text(
                                                                text = "Recommended",
                                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                            )
                                                        }
                                                    }
                                                }

                                                Spacer(modifier = Modifier.height(6.dp))
                                                Text(
                                                    text = model.description,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )

                                                Spacer(modifier = Modifier.height(10.dp))
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Text("Size: $sizeStr", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.onSurface)
                                                    Text(ramReq, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                    Text("%.1f GB free".format(freeStorageGb), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                                }
                                            }
                                        }
                                    }
                                }

                                // Download Progress (if actively downloading)
                                if (aiStatus is AiModelStatus.Loading) {
                                    val dl = aiStatus as AiModelStatus.Loading
                                    Spacer(modifier = Modifier.height(16.dp))
                                    LinearProgressIndicator(
                                        progress = (dl.progressPercent / 100f).coerceIn(0f, 1f),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(8.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = dl.message,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = "${dl.progressPercent}%",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (aiStatus is AiModelStatus.Ready) {
                                    Button(
                                        onClick = {
                                            includeAiTestStep = true
                                            currentStep = OnboardingStep.AI_TEST
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(50.dp)
                                    ) {
                                        Text("Model Ready • Run Test", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
                                    }
                                } else {
                                    Button(
                                        onClick = {
                                            coroutineScope.launch {
                                                LocalAiManager.downloadModel(context, selectedAiModel)
                                            }
                                        },
                                        enabled = aiStatus !is AiModelStatus.Loading,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(50.dp)
                                    ) {
                                        Icon(Icons.Default.Download, contentDescription = null)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        val btnSize = if (selectedAiModel.id == AiModelCatalog.QWEN_0_5B.id) "~547 MB" else "~1.5 GB"
                                        Text("Download ${selectedAiModel.displayName.substringBefore(" ")} ($btnSize)", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
                                    }
                                }

                                OutlinedButton(
                                    onClick = {
                                        includeAiTestStep = false
                                        currentStep = OnboardingStep.GMAIL_SETUP
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(50.dp)
                                ) {
                                    Text("Skip, use without AI")
                                }
                            }
                        }
                    }

                    // ─────────────────────────────────────────────────────────────
                    // Step (d): TEST MODEL SAFELY (CrashLoopGuard & Graceful Bypass)
                    // ─────────────────────────────────────────────────────────────
                    OnboardingStep.AI_TEST -> {
                        LaunchedEffect(Unit) {
                            isTestingAi = true
                            try {
                                val testOk = LocalAiManager.runInferenceTest(context)
                                aiTestResult = testOk
                                if (!testOk) {
                                    aiTestError = "Inference test timed out or memory limit reached."
                                }
                            } catch (e: Exception) {
                                aiTestResult = false
                                aiTestError = e.message ?: "Failed to initialize native engine."
                            } finally {
                                isTestingAi = false
                            }
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bottom = 24.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Column(
                                modifier = Modifier
                                    .padding(top = 40.dp)
                                    .fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                if (isTestingAi) {
                                    CircularProgressIndicator(modifier = Modifier.size(56.dp))
                                    Spacer(modifier = Modifier.height(24.dp))
                                    Text(
                                        text = "Verifying Engine...",
                                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = "CrashLoopGuard is testing model memory safely in an isolated sandbox.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                } else if (aiTestResult == true) {
                                    Box(
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primaryContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(32.dp))
                                    }
                                    Spacer(modifier = Modifier.height(20.dp))
                                    Text(
                                        text = "AI Engine Ready!",
                                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = "The model loaded cleanly and passed the inference test.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(CircleShape)
                                            .background(FerretColors.warnContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.Warning, contentDescription = null, tint = FerretColors.onWarnContainer, modifier = Modifier.size(32.dp))
                                    }
                                    Spacer(modifier = Modifier.height(20.dp))
                                    Text(
                                        text = "Proceeding without AI",
                                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = "Your device had limited free RAM for local model loading. Ferret will seamlessly use high-speed regex & rule engines instead.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }

                            Button(
                                onClick = { currentStep = OnboardingStep.GMAIL_SETUP },
                                enabled = !isTestingAi,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                            ) {
                                Text("Continue", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
                            }
                        }
                    }

                    // ─────────────────────────────────────────────────────────────
                    // Step (e): OPTIONAL GMAIL CONNECTION (NotificationListenerService)
                    // ─────────────────────────────────────────────────────────────
                    OnboardingStep.GMAIL_SETUP -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bottom = 24.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.padding(top = 16.dp)) {
                                Text(
                                    text = "Connect Gmail (Optional)",
                                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.semantics { heading() }
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Capture bank debit and credit alerts locally from incoming Gmail notifications using Android Notification Access (no IMAP, no OAuth, no App Password required).",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                Spacer(modifier = Modifier.height(16.dp))

                                // Notification Listener Status Card
                                Surface(
                                    color = if (isGmailNotifEnabled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(if (isGmailNotifEnabled) MaterialTheme.colorScheme.primary else FerretColors.warn)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = if (isGmailNotifEnabled) "Notification Access Enabled" else "Permission Needed",
                                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                                color = if (isGmailNotifEnabled) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = if (isGmailNotifEnabled) {
                                                    "Listening for Gmail bank alerts in real time"
                                                } else {
                                                    "Grant Notification Access to Ferret in Android Settings"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (isGmailNotifEnabled) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = {
                                        if (isGmailNotifEnabled) {
                                            currentStep = OnboardingStep.SCAN_MESSAGES
                                        } else {
                                            viewModel.openGmailNotificationSettings(context)
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(50.dp)
                                ) {
                                    Text(
                                        text = if (isGmailNotifEnabled) "Continue" else "Enable Notification Access",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                                    )
                                }

                                if (!isGmailNotifEnabled) {
                                    OutlinedButton(
                                        onClick = { currentStep = OnboardingStep.SCAN_MESSAGES },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(50.dp)
                                    ) {
                                        Text("Skip Gmail Setup")
                                    }
                                }
                            }
                        }
                    }

                    // ─────────────────────────────────────────────────────────────
                    // Step (f): "SCAN MY MESSAGES" (1, 3, or 6 months with progress)
                    // ─────────────────────────────────────────────────────────────
                    OnboardingStep.SCAN_MESSAGES -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bottom = 24.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.padding(top = 16.dp)) {
                                Text(
                                    text = "Scan Past Messages",
                                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Choose how far back Ferret should scan to detect your bank accounts, debit cards, and expenses.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                Spacer(modifier = Modifier.height(24.dp))

                                // 3 Range Options
                                ScanRangeTile(
                                    title = "Past 1 Month",
                                    subtitle = "Quick scan for current month expenses",
                                    isSelected = selectedScanMonths == 1,
                                    onSelect = { selectedScanMonths = 1 }
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                ScanRangeTile(
                                    title = "Past 3 Months (Recommended)",
                                    subtitle = "Captures full quarterly statements and recurring vendors",
                                    isSelected = selectedScanMonths == 3,
                                    onSelect = { selectedScanMonths = 3 }
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                ScanRangeTile(
                                    title = "Past 6 Months",
                                    subtitle = "Deep history scan for all historical transactions",
                                    isSelected = selectedScanMonths == 6,
                                    onSelect = { selectedScanMonths = 6 }
                                )

                                // Live Scan Progress Card
                                if (isScanningInbox) {
                                    Spacer(modifier = Modifier.height(24.dp))
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(16.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = scanStatusText,
                                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                                Text(
                                                    text = "$scanProgressPercent%",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(8.dp))
                                            LinearProgressIndicator(
                                                progress = scanProgressPercent / 100f,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(8.dp)
                                                    .clip(RoundedCornerShape(4.dp))
                                            )
                                        }
                                    }
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = {
                                        sawActiveScan = false
                                        isScanningInbox = true
                                        scanProgressPercent = 10
                                        scanStatusText = "Scanning SMS inbox..."
                                        viewModel.scanSmsMessages(selectedScanMonths)
                                    },
                                    enabled = !isScanningInbox,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(50.dp)
                                ) {
                                    Icon(Icons.Default.Search, contentDescription = null)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(if (isScanningInbox) "Scanning Inbox..." else "Scan My Messages", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
                                }

                                OutlinedButton(
                                    onClick = { currentStep = OnboardingStep.DISCOVERY_REVIEW },
                                    enabled = !isScanningInbox,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(50.dp)
                                ) {
                                    Text("Skip Scan")
                                }
                            }
                        }
                    }

                    // ─────────────────────────────────────────────────────────────
                    // Step (g): DISCOVERY REVIEW SCREEN
                    // ─────────────────────────────────────────────────────────────
                    OnboardingStep.DISCOVERY_REVIEW -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bottom = 24.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            LazyColumn(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(top = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                item {
                                    Text(
                                        text = "Setup Summary",
                                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "Here's what Ferret discovered from your messages.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                // Metrics Summary Row
                                item {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        DiscoveryStatCard(
                                            count = accounts.size.toString(),
                                            label = "Accounts",
                                            modifier = Modifier.weight(1f)
                                        )
                                        DiscoveryStatCard(
                                            count = allTransactions.size.toString(),
                                            label = "Transactions",
                                            modifier = Modifier.weight(1f)
                                        )
                                        DiscoveryStatCard(
                                            count = vendorMappings.size.toString(),
                                            label = "Vendors",
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }

                                // Discovered Accounts List
                                if (accounts.isNotEmpty()) {
                                    item {
                                        Text(
                                            text = "DISCOVERED ACCOUNTS",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    items(accounts, key = { it.id }) { acc ->
                                        Surface(
                                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.AccountBalance,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                    Column {
                                                        Text(
                                                            text = acc.displayName.ifEmpty { acc.bankName },
                                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                                                        )
                                                        if (acc.last4.isNotBlank()) {
                                                            Text(
                                                                text = "A/c ••${acc.last4}",
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                    }
                                                }

                                                val balFormatter = remember {
                                                    NumberFormat.getCurrencyInstance(Locale("en", "IN")).apply {
                                                        maximumFractionDigits = 2
                                                    }
                                                }
                                                Text(
                                                    text = if (acc.balancePaise > 0L) balFormatter.format(CurrencyUtils.paiseToRupees(acc.balancePaise)) else "Detected",
                                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                    }
                                }

                                // Suggested Duplicates (if any found during scan)
                                if (suggestedDuplicates.isNotEmpty()) {
                                    item {
                                        Text(
                                            text = "POSSIBLE DUPLICATES TO MERGE",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    items(suggestedDuplicates, key = { "${it.accountA.id}_${it.accountB.id}" }) { pair ->
                                        SuggestedDuplicateCard(
                                            pair = pair,
                                            onMerge = { source, target ->
                                                viewModel.mergeAccounts(target.id, source.id)
                                            },
                                            onNotSame = { a, b -> viewModel.markPairNotSame(a, b) },
                                            onDismiss = { viewModel.dismissSuggestedDuplicate(pair) }
                                        )
                                    }
                                }
                            }

                            Button(
                                onClick = {
                                    viewModel.setCompletedOnboarding(true)
                                    onOnboardingComplete()
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                            ) {
                                Text(
                                    "Finish Setup & Go to Home",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                                )
                            }
                        }
                    }

                    OnboardingStep.COMPLETED -> {
                        // Handled by callback
                    }
                }
            }
        }
    }
}

@Composable
private fun PrivacyBullet(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    desc: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PermissionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    reason: String,
    isGranted: Boolean
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (isGranted) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (isGranted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (isGranted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            if (isGranted) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = "Granted",
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ScanRangeTile(
    title: String,
    subtitle: String,
    isSelected: Boolean,
    onSelect: () -> Unit
) {
    Surface(
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelect() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            RadioButton(
                selected = isSelected,
                onClick = onSelect
            )
        }
    }
}

@Composable
private fun DiscoveryStatCard(
    count: String,
    label: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 14.dp, horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = count,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
