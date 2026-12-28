package com.sproutmemo.android.ui.navigation

import android.app.Activity
import android.app.Application
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.sproutmemo.android.data.remote.ApiClient
import com.sproutmemo.android.data.remote.SessionManager
import com.sproutmemo.android.data.remote.SessionMetadataRepository
import com.sproutmemo.android.data.sync.CellularPendingInfo
import com.sproutmemo.android.data.sync.CloudSyncStage
import com.sproutmemo.android.data.sync.NoteSyncManager
import com.sproutmemo.android.data.sync.OutboxOperationType
import com.sproutmemo.android.ui.auth.AuthState
import com.sproutmemo.android.ui.auth.AuthViewModel
import com.sproutmemo.android.ui.auth.LoginScreen
import com.sproutmemo.android.ui.book.BookManageScreen
import com.sproutmemo.android.ui.book.BookManageViewModel
import com.sproutmemo.android.ui.components.AppUpdateRouteSuppressionEffect
import com.sproutmemo.android.ui.components.AppUpdateSessionSuppressionEffect
import com.sproutmemo.android.ui.components.CloudSyncOverlayHost
import com.sproutmemo.android.ui.components.SessionExpiredDialog
import com.sproutmemo.android.ui.components.SessionResetLoadingOverlay
import com.sproutmemo.android.ui.components.SproutToastController
import com.sproutmemo.android.ui.dashboard.DashboardScreen
import com.sproutmemo.android.ui.dashboard.DashboardViewModel
import com.sproutmemo.android.ui.note.NoteCreateScreen
import com.sproutmemo.android.ui.note.NoteCreateViewModel
import com.sproutmemo.android.ui.note.NoteEditScreen
import com.sproutmemo.android.ui.note.NoteEditViewModel
import com.sproutmemo.android.ui.note.NoteListScreen
import com.sproutmemo.android.ui.note.NoteListViewModel
import com.sproutmemo.android.ui.parent.ChildrenManageScreen
import com.sproutmemo.android.ui.parent.ChildrenManageViewModel
import com.sproutmemo.android.ui.review.DailyReviewScreen
import com.sproutmemo.android.ui.review.DrawReviewScreen
import com.sproutmemo.android.ui.review.NotePreviewScreen
import com.sproutmemo.android.ui.review.ReviewHistoryScreen
import com.sproutmemo.android.ui.review.ReviewPracticeScreen
import com.sproutmemo.android.ui.review.ReviewViewModel
import com.sproutmemo.android.ui.settings.SettingsScreen
import com.sproutmemo.android.ui.settings.SettingsViewModel
import com.sproutmemo.android.ui.shell.AppShell
import com.sproutmemo.android.ui.shell.Screen
import kotlinx.coroutines.launch

internal fun buildSessionViewModelKey(sessionKey: String, slot: String): String = "$sessionKey:$slot"

internal class SessionViewModelStoreOwner(
    override val defaultViewModelProviderFactory: ViewModelProvider.Factory,
    override val defaultViewModelCreationExtras: CreationExtras = CreationExtras.Empty
) : ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
    constructor(application: Application) : this(
        defaultViewModelProviderFactory = ViewModelProvider.AndroidViewModelFactory.getInstance(application),
        defaultViewModelCreationExtras = MutableCreationExtras().apply {
            set(ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY, application)
        }
    )

    override val viewModelStore = ViewModelStore()

    fun clear() {
        viewModelStore.clear()
    }
}

@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
fun AppNavigation() {
    val context = LocalContext.current
    val application = remember(context) { context.applicationContext as Application }
    val activity = context as? Activity

    val windowSizeClass = if (activity != null) calculateWindowSizeClass(activity) else null
    val isTabletLandscape = windowSizeClass?.widthSizeClass == WindowWidthSizeClass.Expanded

    val authViewModel: AuthViewModel = viewModel()
    val authState by authViewModel.authState.collectAsState()
    val sessionEpoch by authViewModel.sessionEpoch.collectAsState()
    val isResettingSession by authViewModel.isResettingSession.collectAsState()
    val cachedAnchorUsername by authViewModel.cachedAnchorUsername.collectAsState()

    var showSessionExpiredDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        SessionManager.sessionExpiredEvent.collect {
            showSessionExpiredDialog = true
        }
    }

    if (showSessionExpiredDialog) {
        SessionExpiredDialog(
            usernameHint = cachedAnchorUsername ?: authViewModel.getPreFillUsername(),
            onConfirmReLogin = {
                showSessionExpiredDialog = false
                authViewModel.handleSessionExpiredConfirmed()
            }
        )
    }

    SessionResetLoadingOverlay(visible = isResettingSession)
    AppUpdateSessionSuppressionEffect(isResettingSession, showSessionExpiredDialog)

    when (val state = authState) {
        is AuthState.Success -> {
            key(sessionEpoch, state.userId, state.role) {
                val sessionStoreOwner = remember(application) { SessionViewModelStoreOwner(application) }
                DisposableEffect(sessionStoreOwner) {
                    onDispose {
                        SessionMetadataRepository.clear()
                        sessionStoreOwner.clear()
                    }
                }
                val navController = rememberNavController()

                CompositionLocalProvider(LocalViewModelStoreOwner provides sessionStoreOwner) {
                    val userRole = state.role
                    val sessionKey = "$sessionEpoch-${state.userId}-$userRole"

                    val navBackStackEntry by navController.currentBackStackEntryAsState()
                    val currentRoute = navBackStackEntry?.destination?.route ?: Screen.Dashboard.route
                    val currentScreen = remember(currentRoute) {
                        if (currentRoute.startsWith("note_create")) Screen.NoteCreate
                        else if (currentRoute.startsWith("note_edit")) Screen.NoteEdit
                        else if (currentRoute.startsWith("review_practice")) Screen.ReviewPractice
                        else when (currentRoute) {
                            Screen.Dashboard.route -> Screen.Dashboard
                            Screen.NoteCreate.route -> Screen.NoteCreate
                            Screen.NoteList.route -> Screen.NoteList
                            Screen.DailyReview.route -> Screen.DailyReview
                            Screen.DrawReview.route -> Screen.DrawReview
                            Screen.ReviewHistory.route -> Screen.ReviewHistory
                            Screen.BookManage.route -> Screen.BookManage
                            Screen.ChildrenManage.route -> Screen.ChildrenManage
                            Screen.Settings.route -> Screen.Settings
                            else -> Screen.Dashboard
                        }
                    }

                    var noteEditBackHandler by remember { mutableStateOf<(() -> Unit)?>(null) }
                    var settingsBackHandler by remember { mutableStateOf<(() -> Unit)?>(null) }
                    var showSyncQueueSheet by remember { mutableStateOf(false) }
                    var pendingCellularConfirm by remember { mutableStateOf<CellularPendingInfo?>(null) }
                    val navScope = rememberCoroutineScope()
                    val cloudState by NoteSyncManager.cloudStateFlow.collectAsState()
                    AppUpdateRouteSuppressionEffect(currentScreen in setOf(Screen.ReviewPractice, Screen.NoteCreate, Screen.NoteEdit))

                    CloudSyncOverlayHost(
                        context = context,
                        showQueueSheet = showSyncQueueSheet,
                        pendingCellularConfirm = pendingCellularConfirm,
                        onDismissQueueSheet = { showSyncQueueSheet = false },
                        onShowQueueSheet = { showSyncQueueSheet = true },
                        onDismissCellularConfirm = { pendingCellularConfirm = null },
                        onRequestCellularConfirm = { pendingCellularConfirm = it },
                        onEditTask = { task ->
                            when (task.operationType) {
                                OutboxOperationType.CREATE_NOTE -> {
                                    navController.navigate("note_create?outboxTaskId=${task.taskId}") {
                                        launchSingleTop = true
                                    }
                                }
                                OutboxOperationType.UPDATE_NOTE -> {
                                    if (task.noteId.isNotBlank()) {
                                        navController.navigate("note_edit/${task.noteId}?outboxTaskId=${task.taskId}") {
                                            launchSingleTop = true
                                        }
                                    }
                                }
                                else -> {}
                            }
                        }
                    )

                    AppShell(
                        userRole = userRole,
                        currentScreen = currentScreen,
                        onScreenSelect = { screen ->
                            if (screen == Screen.Settings) {
                                navController.navigate(screen.route) {
                                    launchSingleTop = true
                                }
                            } else {
                                navController.navigate(screen.route) {
                                    popUpTo(navController.graph.id) {
                                        inclusive = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        },
                        onLogout = {
                            SessionMetadataRepository.clear()
                            sessionStoreOwner.clear()
                            authViewModel.performActiveLogout()
                        },
                        isTabletLandscape = isTabletLandscape,
                        onBackPressed = when (currentScreen) {
                            Screen.NoteEdit -> {
                                {
                                    noteEditBackHandler?.invoke() ?: navController.popBackStack()
                                }
                            }
                            Screen.Settings -> {
                                {
                                    settingsBackHandler?.invoke() ?: navController.popBackStack()
                                }
                            }
                            Screen.ReviewHistory -> {
                                {
                                    navController.popBackStack()
                                }
                            }
                            else -> null
                        },
                        onNavigateToHistory = {
                            navController.navigate(Screen.ReviewHistory.route)
                        },
                        onCloudSyncClick = {
                            if (cloudState.stage == CloudSyncStage.IDLE) {
                                val provider = ViewModelProvider(sessionStoreOwner)
                                when (currentScreen) {
                                    Screen.Dashboard -> provider.get(buildSessionViewModelKey(sessionKey, "dashboard"), DashboardViewModel::class.java).fetchDashboardData()
                                    Screen.NoteList -> provider.get(buildSessionViewModelKey(sessionKey, "note_list"), NoteListViewModel::class.java).fetchNotes(resetPage = true)
                                    Screen.DrawReview, Screen.DailyReview, Screen.ReviewHistory -> {
                                        val rvm = provider.get(buildSessionViewModelKey(sessionKey, "review"), ReviewViewModel::class.java)
                                        rvm.checkActiveSession()
                                        rvm.loadAttachmentRoles()
                                    }
                                    Screen.BookManage -> provider.get(buildSessionViewModelKey(sessionKey, "book_manage"), BookManageViewModel::class.java).loadInitData()
                                    Screen.ChildrenManage -> provider.get(buildSessionViewModelKey(sessionKey, "children_manage"), ChildrenManageViewModel::class.java).fetchChildren()
                                    else -> {}
                                }
                                navScope.launch {
                                    SessionMetadataRepository.refreshAllInBackground(ApiClient.getService(context))
                                }
                                SproutToastController.info("已是最新，已刷新数据")
                            } else {
                                val isCellular = NoteSyncManager.isCellularNetworkNow(context)
                                val info = NoteSyncManager.getCellularPendingInfo(context)
                                val wifiOnly = ApiClient.getTokenManager(context).isWifiOnlyVideoUploadSync()
                                if (isCellular && info.hasPendingVideos && wifiOnly) {
                                    pendingCellularConfirm = info
                                } else {
                                    showSyncQueueSheet = true
                                }
                            }
                        }
                    ) {
                        NavHost(
                            navController = navController,
                            startDestination = Screen.Dashboard.route,
                            enterTransition = {
                                slideInHorizontally(animationSpec = tween(300)) { it }
                            },
                            exitTransition = {
                                slideOutHorizontally(animationSpec = tween(300)) { -it }
                            },
                            popEnterTransition = {
                                slideInHorizontally(animationSpec = tween(300)) { -it }
                            },
                            popExitTransition = {
                                slideOutHorizontally(animationSpec = tween(300)) { it }
                            }
                        ) {
                            composable(Screen.Dashboard.route) {
                                val dashboardViewModel: DashboardViewModel = viewModel(
                                    viewModelStoreOwner = sessionStoreOwner,
                                    key = buildSessionViewModelKey(sessionKey, "dashboard")
                                )
                                DashboardScreen(viewModel = dashboardViewModel)
                            }
                            composable(
                                route = "note_create?outboxTaskId={outboxTaskId}",
                                arguments = listOf(navArgument("outboxTaskId") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                })
                            ) { backStackEntry ->
                                val outboxTaskId = backStackEntry.arguments?.getString("outboxTaskId")
                                val noteCreateViewModel: NoteCreateViewModel = viewModel(
                                    viewModelStoreOwner = sessionStoreOwner,
                                    key = buildSessionViewModelKey(sessionKey, "note_create")
                                )
                                LaunchedEffect(outboxTaskId) {
                                    noteCreateViewModel.loadPendingCreateTask(outboxTaskId)
                                }
                                NoteCreateScreen(
                                    viewModel = noteCreateViewModel,
                                    onNoteCreated = {
                                        SessionMetadataRepository.markNoteListDirty()
                                        navController.navigate(Screen.NoteList.route) {
                                            popUpTo(Screen.Dashboard.route)
                                        }
                                    }
                                )
                            }
                            composable(Screen.NoteList.route) {
                                val noteListViewModel: NoteListViewModel = viewModel(
                                    viewModelStoreOwner = sessionStoreOwner,
                                    key = buildSessionViewModelKey(sessionKey, "note_list")
                                )
                                NoteListScreen(
                                    viewModel = noteListViewModel,
                                    userRole = userRole,
                                    isTabletLandscape = isTabletLandscape,
                                    onEditNote = { noteId ->
                                        navController.navigate("note_edit/$noteId")
                                    },
                                    onEditPendingCreate = { taskId ->
                                        navController.navigate("note_create?outboxTaskId=$taskId") {
                                            launchSingleTop = true
                                        }
                                    }
                                )
                            }
                            composable(
                                route = "note_edit/{noteId}?outboxTaskId={outboxTaskId}",
                                arguments = listOf(navArgument("outboxTaskId") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                })
                            ) { backStackEntry ->
                                val noteId = backStackEntry.arguments?.getString("noteId") ?: ""
                                val outboxTaskId = backStackEntry.arguments?.getString("outboxTaskId")
                                val noteEditViewModel: NoteEditViewModel = viewModel(
                                    key = "$sessionEpoch-edit-$noteId-${outboxTaskId.orEmpty()}"
                                )
                                val noteListViewModel: NoteListViewModel = viewModel(
                                    viewModelStoreOwner = sessionStoreOwner,
                                    key = buildSessionViewModelKey(sessionKey, "note_list")
                                )
                                val scope = rememberCoroutineScope()
                                val editContext = LocalContext.current
                                LaunchedEffect(noteId, outboxTaskId) {
                                    noteEditViewModel.loadNote(noteId, outboxTaskId = outboxTaskId)
                                }
                                NoteEditScreen(
                                    viewModel = noteEditViewModel,
                                    onNoteUpdated = {
                                        noteListViewModel.fetchNotes(resetPage = false)
                                        noteListViewModel.selectedNoteDetail.value?.let { currentNote ->
                                            if (currentNote.id == noteId) {
                                                scope.launch {
                                                    try {
                                                        val res = ApiClient.getService(editContext).getNoteDetail(noteId)
                                                        if (res.isSuccessful && res.body()?.code == 200) {
                                                            noteListViewModel.selectedNoteDetail.value = res.body()?.data
                                                        }
                                                    } catch (e: Exception) {
                                                        e.printStackTrace()
                                                    }
                                                }
                                            }
                                        }
                                        navController.popBackStack()
                                    },
                                    onCancel = {
                                        navController.popBackStack()
                                    },
                                    onRegisterBackHandler = { handler ->
                                        noteEditBackHandler = handler
                                    }
                                )
                            }
                            composable(Screen.DailyReview.route) {
                                val reviewViewModel: ReviewViewModel = viewModel(
                                    viewModelStoreOwner = sessionStoreOwner,
                                    key = buildSessionViewModelKey(sessionKey, "review")
                                )
                                DailyReviewScreen(
                                    viewModel = reviewViewModel,
                                    userRole = userRole
                                )
                            }
                            composable(Screen.DrawReview.route) {
                                val reviewViewModel: ReviewViewModel = viewModel(
                                    viewModelStoreOwner = sessionStoreOwner,
                                    key = buildSessionViewModelKey(sessionKey, "review")
                                )
                                DrawReviewScreen(
                                    viewModel = reviewViewModel,
                                    onStartPractice = { sessionId ->
                                        navController.navigate("review_practice/$sessionId")
                                    }
                                )
                            }
                            composable(Screen.ReviewHistory.route) {
                                val reviewViewModel: ReviewViewModel = viewModel(
                                    viewModelStoreOwner = sessionStoreOwner,
                                    key = buildSessionViewModelKey(sessionKey, "review")
                                )
                                ReviewHistoryScreen(
                                    viewModel = reviewViewModel,
                                    userRole = userRole,
                                    isTabletLandscape = isTabletLandscape,
                                    onNavigateToNote = { noteId ->
                                        navController.navigate("note_preview/$noteId")
                                    }
                                )
                            }
                            composable("review_practice/{sessionId}") { backStackEntry ->
                                val sessionId = backStackEntry.arguments?.getString("sessionId") ?: ""
                                val reviewViewModel: ReviewViewModel = viewModel(
                                    viewModelStoreOwner = sessionStoreOwner,
                                    key = buildSessionViewModelKey(sessionKey, "review")
                                )
                                ReviewPracticeScreen(
                                    viewModel = reviewViewModel,
                                    sessionId = sessionId,
                                    isTabletLandscape = isTabletLandscape,
                                    onBack = {
                                        navController.popBackStack()
                                    }
                                )
                            }
                            composable("note_preview/{noteId}") { backStackEntry ->
                                val noteId = backStackEntry.arguments?.getString("noteId") ?: ""
                                NotePreviewScreen(
                                    noteId = noteId,
                                    userRole = userRole,
                                    onBack = {
                                        navController.popBackStack()
                                    }
                                )
                            }
                            composable(Screen.BookManage.route) {
                                val bookManageViewModel: BookManageViewModel = viewModel(
                                    viewModelStoreOwner = sessionStoreOwner,
                                    key = buildSessionViewModelKey(sessionKey, "book_manage")
                                )
                                BookManageScreen(viewModel = bookManageViewModel)
                            }
                            composable(Screen.ChildrenManage.route) {
                                val childrenManageViewModel: ChildrenManageViewModel = viewModel(
                                    viewModelStoreOwner = sessionStoreOwner,
                                    key = buildSessionViewModelKey(sessionKey, "children_manage")
                                )
                                ChildrenManageScreen(viewModel = childrenManageViewModel)
                            }
                            composable(Screen.Settings.route) {
                                val settingsViewModel: SettingsViewModel = viewModel(
                                    viewModelStoreOwner = sessionStoreOwner,
                                    key = buildSessionViewModelKey(sessionKey, "settings")
                                )
                                SettingsScreen(
                                    viewModel = settingsViewModel,
                                    onLogout = {
                                        SessionMetadataRepository.clear()
                                        sessionStoreOwner.clear()
                                        authViewModel.performActiveLogout()
                                    },
                                    onRegisterBackHandler = { settingsBackHandler = it },
                                    onConfirmServerSwitchReset = { intra, extra, pref, sid, dec ->
                                        SessionMetadataRepository.clear()
                                        sessionStoreOwner.clear()
                                        authViewModel.performServerSwitchReset(intra, extra, pref, sid, dec)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        else -> {
            LoginScreen(
                viewModel = authViewModel,
                onLoginSuccess = { _ -> }
            )
        }
    }
}
