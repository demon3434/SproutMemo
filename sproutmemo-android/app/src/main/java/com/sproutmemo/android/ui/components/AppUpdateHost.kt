package com.sproutmemo.android.ui.components

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.sproutmemo.android.appupdate.AppUpdateDownloadState
import com.sproutmemo.android.appupdate.AppUpdateInstaller
import com.sproutmemo.android.appupdate.AppUpdateManager
import com.sproutmemo.android.appupdate.AppUpdateUiEvent
import com.sproutmemo.android.appupdate.SproutAppUpdateHolder
import java.io.File

private const val SUPPRESS_SESSION_RESET = "session_reset"
private const val SUPPRESS_SESSION_EXPIRED = "session_expired"
private const val SUPPRESS_IMMERSIVE_ROUTE = "immersive_route"

/**
 * 在 AppNavigation 中同步全局会话重置 / 登录失效遮罩状态至更新勿扰闸门。
 */
@Composable
fun AppUpdateSessionSuppressionEffect(
    isResettingSession: Boolean,
    showSessionExpiredDialog: Boolean
) {
    val context = LocalContext.current
    val manager = remember(context) { SproutAppUpdateHolder.getManager(context) }
    LaunchedEffect(isResettingSession) {
        manager.setOverlaySuppressed(SUPPRESS_SESSION_RESET, isResettingSession)
    }
    LaunchedEffect(showSessionExpiredDialog) {
        manager.setOverlaySuppressed(SUPPRESS_SESSION_EXPIRED, showSessionExpiredDialog)
    }
}

/**
 * 在 AppNavigation 中同步沉浸式答题/录题/编辑路由状态至更新勿扰闸门。
 */
@Composable
fun AppUpdateRouteSuppressionEffect(isImmersiveRoute: Boolean) {
    val context = LocalContext.current
    val manager = remember(context) { SproutAppUpdateHolder.getManager(context) }
    LaunchedEffect(isImmersiveRoute) {
        manager.setOverlaySuppressed(SUPPRESS_IMMERSIVE_ROUTE, isImmersiveRoute)
    }
    DisposableEffect(Unit) {
        onDispose {
            manager.setOverlaySuppressed(SUPPRESS_IMMERSIVE_ROUTE, false)
        }
    }
}

/**
 * 全局应用自更新宿主组件（挂载于 MainActivity 根布局）：
 * - 仅在非勿扰安全页展示更新弹窗与唤起安装器；
 * - 下载期间保持屏幕常亮，托管未知来源安装权限回调；
 * - 统一经由 SproutToastController 输出气泡提示。
 */
@Composable
fun AppUpdateHost(appUpdateManager: AppUpdateManager) {
    val context = LocalContext.current
    val uiState by appUpdateManager.uiState.collectAsState()
    val isSafeOverlay by appUpdateManager.isSafeOverlayVisible.collectAsState()
    val latestIsSafeOverlay by rememberUpdatedState(isSafeOverlay)

    val keepScreenOn = uiState.showDialog && isSafeOverlay &&
        (uiState.downloadState is AppUpdateDownloadState.Downloading ||
            uiState.downloadState is AppUpdateDownloadState.Verifying)
    DisposableEffect(keepScreenOn, context) {
        val window = (context as? Activity)?.window
        if (keepScreenOn && window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            if (keepScreenOn && window != null) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    var pendingInstallFile by remember { mutableStateOf<File?>(null) }
    var showPermissionGuideDialog by remember { mutableStateOf(false) }

    fun launchInstaller(apkFile: File) {
        AppUpdateInstaller.launchApkInstaller(context, apkFile).onFailure { err ->
            SproutToastController.error("无法打开系统安装器：${err.message ?: "请检查文件权限"}")
        }
    }

    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        val file = pendingInstallFile
        pendingInstallFile = null
        if (file != null && file.isFile && AppUpdateInstaller.canRequestPackageInstalls(context)) {
            launchInstaller(file)
        } else if (file != null) {
            SproutToastController.warning("未授予安装权限，可再次点击「立即安装」开启")
        }
    }

    fun requestInstallWithPermissionGuard(apkFile: File) {
        if (!AppUpdateInstaller.canRequestPackageInstalls(context)) {
            pendingInstallFile = apkFile
            showPermissionGuideDialog = true
            return
        }
        launchInstaller(apkFile)
    }

    LaunchedEffect(appUpdateManager) {
        appUpdateManager.events.collect { event ->
            when (event) {
                is AppUpdateUiEvent.ShowToast -> {
                    if (event.isError) SproutToastController.error(event.message)
                    else SproutToastController.info(event.message)
                }
                is AppUpdateUiEvent.TriggerInstall -> {
                    if (latestIsSafeOverlay) {
                        requestInstallWithPermissionGuard(event.apkFile)
                    } else {
                        appUpdateManager.reopenDialog()
                    }
                }
            }
        }
    }

    if (uiState.showDialog && isSafeOverlay) {
        AppUpdateDialog(
            uiState = uiState,
            onStartDownload = { appUpdateManager.startDownload() },
            onCancelDownload = { appUpdateManager.cancelDownload() },
            onMinimizeToBackground = { appUpdateManager.minimizeDownloadToBackground() },
            onInstallReady = {
                val ready = uiState.downloadState as? AppUpdateDownloadState.ReadyToInstall
                if (ready != null) {
                    requestInstallWithPermissionGuard(ready.apkFile)
                }
            },
            onDismissSession = { appUpdateManager.dismissForCurrentSession() }
        )
    }

    if (showPermissionGuideDialog && isSafeOverlay) {
        UnknownSourcesPermissionDialog(
            onGoSettings = {
                showPermissionGuideDialog = false
                val intent = AppUpdateInstaller.createUnknownSourcesIntent(context)
                runCatching {
                    unknownSourcesLauncher.launch(intent)
                }.onFailure {
                    SproutToastController.error("无法打开系统安装权限设置页")
                }
            },
            onDismiss = {
                showPermissionGuideDialog = false
                pendingInstallFile = null
            }
        )
    }
}

