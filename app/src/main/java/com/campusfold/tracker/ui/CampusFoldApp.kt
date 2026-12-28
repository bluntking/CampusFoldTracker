package com.campusfold.tracker.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.campusfold.tracker.data.entity.*
import com.campusfold.tracker.ui.components.FloatingPillBottomBar
import com.campusfold.tracker.ui.screens.AccountsScreen
import com.campusfold.tracker.ui.screens.AnalyticsScreen
import com.campusfold.tracker.ui.screens.DiagnosticsScreen
import com.campusfold.tracker.ui.screens.HomeScreen
import com.campusfold.tracker.ui.screens.SettingsScreen
import com.campusfold.tracker.ui.screens.SplitsScreen
import com.campusfold.tracker.ui.screens.TransactionsScreen
import com.campusfold.tracker.ui.screens.onboarding.OnboardingScreen
import com.campusfold.tracker.ui.sheets.AddTransactionSheet
import com.campusfold.tracker.ui.sheets.AiCoachSheet
import com.campusfold.tracker.ui.theme.*

enum class AppNavScreen {
    HOME,
    ANALYTICS,
    SPLITS,
    SETTINGS
}

sealed class PushedScreen {
    data class Transactions(val categoryId: Long? = null, val vendorName: String? = null, val accountId: Long? = null) : PushedScreen()
    object Accounts : PushedScreen()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CampusFoldApp(
    viewModel: TransactionViewModel,
    hasSmsPermission: Boolean,
    onRequestPermissions: () -> Unit
) {
    val hasCompletedOnboarding by viewModel.hasCompletedOnboarding.collectAsStateWithLifecycle()

    // ── Onboarding Gate ────────────────────────────────────────────────────────
    if (!hasCompletedOnboarding) {
        OnboardingScreen(
            viewModel = viewModel,
            onOnboardingComplete = {
                // Setting completed state enters main app
            }
        )
        return
    }

    // ── Main App Shell Navigation ─────────────────────────────────────────────
    var currentScreen by remember { mutableStateOf(AppNavScreen.HOME) }
    var pushedScreen by remember { mutableStateOf<PushedScreen?>(null) }

    var showAddTransactionSheet by remember { mutableStateOf(false) }
    var preselectFriendPaid by remember { mutableStateOf(false) }
    var showAiCoachSheet by remember { mutableStateOf(false) }
    var showDiagnosticsScreen by remember { mutableStateOf(false) }
    var isBottomBarVisible by remember { mutableStateOf(true) }

    if (showDiagnosticsScreen) {
        BackHandler {
            showDiagnosticsScreen = false
            showAiCoachSheet = true
        }
        DiagnosticsScreen(
            onDismiss = {
                showDiagnosticsScreen = false
                showAiCoachSheet = true
            }
        )
        return
    }

    LaunchedEffect(currentScreen, pushedScreen) {
        isBottomBarVisible = true
    }

    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(statusMessage) {
        statusMessage?.let { msg ->
            if (msg.contains("Deleted", ignoreCase = true)) {
                val res = snackbarHostState.showSnackbar(
                    message = msg,
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Short
                )
                if (res == SnackbarResult.ActionPerformed) {
                    viewModel.undoLastDelete()
                }
            } else {
                snackbarHostState.showSnackbar(msg)
            }
            viewModel.clearStatusMessage()
        }
    }

    // Handle system back on pushed screens
    BackHandler(enabled = pushedScreen != null) {
        pushedScreen = null
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = {
            SnackbarHost(snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    actionColor = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(12.dp)
                )
            }
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            // Main content area with smooth pushed/tab transitions
            AnimatedContent(
                targetState = pushedScreen,
                transitionSpec = {
                    if (targetState != null) {
                        (slideInHorizontally(tween(240)) { it / 4 } + fadeIn(tween(220))) togetherWith
                            (fadeOut(tween(140)) + scaleOut(targetScale = 0.97f, animationSpec = tween(180)))
                    } else {
                        (fadeIn(tween(200)) + scaleIn(initialScale = 0.97f, animationSpec = tween(220))) togetherWith
                            (slideOutHorizontally(tween(200)) { it / 4 } + fadeOut(tween(150)))
                    }
                },
                label = "PushedScreenTransition"
            ) { activePushed ->
            if (activePushed != null) {
                when (activePushed) {
                    is PushedScreen.Transactions -> {
                        TransactionsScreen(
                            viewModel = viewModel,
                            onBack = { pushedScreen = null },
                            initialCategoryFilter = activePushed.categoryId,
                            initialVendorFilter = activePushed.vendorName,
                            initialAccountFilter = activePushed.accountId,
                            onScrollVisibilityChange = { isBottomBarVisible = it }
                        )
                    }
                    is PushedScreen.Accounts -> {
                        AccountsScreen(
                            viewModel = viewModel,
                            onBack = { pushedScreen = null },
                            onAccountClick = { accId ->
                                pushedScreen = PushedScreen.Transactions(accountId = accId)
                            }
                        )
                    }
                }
            } else {
                AnimatedContent(
                    targetState = currentScreen,
                    transitionSpec = {
                        val forward = targetState.ordinal >= initialState.ordinal
                        val slideOffset = if (forward) 48 else -48
                        (slideInHorizontally(tween(240)) { slideOffset } +
                            scaleIn(initialScale = 0.97f, animationSpec = tween(240)) +
                            fadeIn(tween(200))) togetherWith
                            (fadeOut(tween(120)) + scaleOut(targetScale = 0.98f, animationSpec = tween(140)))
                    },
                    label = "ScreenSwitch"
                ) { targetScreen ->
                    when (targetScreen) {
                        AppNavScreen.HOME -> {
                            HomeScreen(
                                viewModel = viewModel,
                                onOpenAiCoach = { showAiCoachSheet = true },
                                onNavigateToTransactions = { pushedScreen = PushedScreen.Transactions() },
                                onNavigateToAccounts = { pushedScreen = PushedScreen.Accounts },
                                onNavigateToAccountTransactions = { accId ->
                                    pushedScreen = PushedScreen.Transactions(accountId = accId)
                                },
                                onNavigateToSplits = { currentScreen = AppNavScreen.SPLITS },
                                onNavigateToSettingsReview = { currentScreen = AppNavScreen.SETTINGS }
                            )
                        }

                        AppNavScreen.ANALYTICS -> {
                            AnalyticsScreen(
                                viewModel = viewModel,
                                onNavigateToTransactions = { filterType, filterValue ->
                                    if (filterType == "CATEGORY") {
                                        val parts = filterValue.split(":")
                                        val rawCatId = parts.getOrNull(0)
                                        val catId = if (rawCatId.equals("uncategorized", ignoreCase = true)) null else rawCatId?.toLongOrNull()
                                        pushedScreen = PushedScreen.Transactions(categoryId = catId, vendorName = null)
                                    } else {
                                        pushedScreen = PushedScreen.Transactions(categoryId = null, vendorName = filterValue)
                                    }
                                }
                            )
                        }

                        AppNavScreen.SPLITS -> {
                            SplitsScreen(
                                viewModel = viewModel,
                                onAddFriendPaidExpense = {
                                    preselectFriendPaid = true
                                    showAddTransactionSheet = true
                                }
                            )
                        }

                        AppNavScreen.SETTINGS -> {
                            SettingsScreen(
                                viewModel = viewModel,
                                onNavigateToAccounts = { pushedScreen = PushedScreen.Accounts },
                                onOpenAiCoach = { showAiCoachSheet = true }
                            )
                        }
                    }
                }
            }
            }

            // Floating Pill-Shaped Bottom Navigation Bar (visible across all screens, responsive on transactions scroll)
            AnimatedVisibility(
                visible = if (pushedScreen is PushedScreen.Transactions) isBottomBarVisible else true,
                enter = slideInVertically(initialOffsetY = { it * 2 }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { it * 2 }) + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                FloatingPillBottomBar(
                    currentScreen = currentScreen,
                    onNavigate = { screen ->
                        pushedScreen = null
                        currentScreen = screen
                    },
                    onAddTransaction = {
                        preselectFriendPaid = false
                        showAddTransactionSheet = true
                    },
                    isPushedScreenActive = pushedScreen != null
                )
            }
        }
    }

    // AI Coach Bottom Sheet (opened from Home header or Settings)
    if (showAiCoachSheet) {
        AiCoachSheet(
            viewModel = viewModel,
            onDismiss = { showAiCoachSheet = false },
            onOpenDiagnostics = {
                showAiCoachSheet = false
                showDiagnosticsScreen = true
            }
        )
    }

    // Full-height Add Transaction Sheet (Expense, Income, Card Bill, Transfer, Friend Paid)
    if (showAddTransactionSheet) {
        AddTransactionSheet(
            viewModel = viewModel,
            preselectFriendPaid = preselectFriendPaid,
            onDismiss = {
                showAddTransactionSheet = false
                preselectFriendPaid = false
            }
        )
    }
}
