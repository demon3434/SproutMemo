package com.sproutmemo.android.ui.settings

import android.app.Application
import android.content.Context
import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sproutmemo.android.data.local.NoteDraftStore
import com.sproutmemo.android.data.local.UnsyncedDraftSummary
import com.sproutmemo.android.data.remote.ApiClient
import com.sproutmemo.android.data.remote.DiagnosticLogger
import com.sproutmemo.android.data.remote.DualEndpointProbeDecision
import com.sproutmemo.android.data.remote.model.*
import com.sproutmemo.android.ui.components.StationeryCard
import com.sproutmemo.android.ui.components.StationeryIcon
import com.sproutmemo.android.ui.components.UnsyncedDraftLogoutDialog
import com.sproutmemo.android.ui.components.gridPaper
import com.sproutmemo.android.ui.theme.ThemeList
import com.sproutmemo.android.ui.theme.LocalAppColors
import com.sproutmemo.android.stt.SproutSttHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onLogout: () -> Unit,
    onRegisterBackHandler: ((() -> Unit)?) -> Unit = {},
    onConfirmServerSwitchReset: (
        intraUrl: String,
        extraUrl: String,
        preferredUrl: String,
        serverId: String?,
        resolvedDecision: DualEndpointProbeDecision.ResolvedServer?
    ) -> Unit = { _, _, _, _, _ -> }
) {
    val user by viewModel.currentUser.collectAsState()
    val statusMessage by viewModel.statusMessage.collectAsState()
    val currentThemeId by viewModel.themeId.collectAsState()
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showDebugLogs by remember { mutableStateOf(false) }
    var showThemeSettings by remember { mutableStateOf(false) }
    var showVideoQuality by remember { mutableStateOf(false) }
    var showChangePassword by remember { mutableStateOf(false) }
    var showServerConfig by remember { mutableStateOf(false) }
    var showVoiceSttSettings by remember { mutableStateOf(false) }
    var pendingLogoutDraftSummary by remember { mutableStateOf<UnsyncedDraftSummary?>(null) }

    val subPageBackHandler = remember(showDebugLogs, showVideoQuality, showChangePassword, showServerConfig, showThemeSettings, showVoiceSttSettings) {
        if (showDebugLogs || showVideoQuality || showChangePassword || showServerConfig || showThemeSettings || showVoiceSttSettings) {
            {
                showDebugLogs = false
                showVideoQuality = false
                showChangePassword = false
                showServerConfig = false
                showThemeSettings = false
                showVoiceSttSettings = false
            }
        } else {
            null
        }
    }

    LaunchedEffect(subPageBackHandler) {
        onRegisterBackHandler(subPageBackHandler)
    }

    BackHandler(enabled = subPageBackHandler != null) {
        subPageBackHandler?.invoke()
    }

    if (showDebugLogs) {
        DebugLogView(onBack = { showDebugLogs = false })
        return
    }

    if (showThemeSettings) {
        ThemeSettingsScreen(viewModel = viewModel, onBack = { showThemeSettings = false })
        return
    }

    if (showVideoQuality) {
        VideoQualitySettingsScreen(viewModel = viewModel, onBack = { showVideoQuality = false })
        return
    }

    if (showChangePassword) {
        ChangePasswordScreen(viewModel = viewModel, onBack = { showChangePassword = false })
        return
    }

    if (showServerConfig) {
        ServerConfigScreen(
            onBack = { showServerConfig = false },
            onConfirmServerSwitchReset = { intra, extra, pref, sid, decision ->
                showServerConfig = false
                onConfirmServerSwitchReset(intra, extra, pref, sid, decision)
            }
        )
        return
    }

    if (showVoiceSttSettings) {
        VoiceSttSettingsScreen(onBack = { showVoiceSttSettings = false })
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .gridPaper(colors.darkBg, colors.rule)
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StationeryIcon(name = "settings", size = 22.dp, tint = colors.neonBlue)
            Text("个人设置与安全", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
        }
        Spacer(modifier = Modifier.height(16.dp))

        // 1. Current logged in account info
        StationeryCard(
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StationeryIcon(name = "user", size = 16.dp, tint = colors.neonBlue)
                    Text("当前登录账号信息", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("账号：${user?.username ?: "-"}", fontSize = 13.sp, color = colors.textPrimary)
                Text("姓名：${user?.nickname ?: user?.username ?: "-"}", fontSize = 13.sp, color = colors.textPrimary)
                Text("角色：${user?.role ?: "-"}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colors.neonGreen)
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 2. Change password
        StationeryCard(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showChangePassword = true }
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StationeryIcon(name = "key", size = 18.dp, tint = colors.neonBlue)
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text("修改密码", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                    Text("简化流程，快速重置您的登录密码", fontSize = 13.sp, color = colors.textSecondary)
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 3. Configure server address
        StationeryCard(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showServerConfig = true }
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StationeryIcon(name = "link", size = 18.dp, tint = colors.neonBlue)
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text("配置服务地址", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                    Text("设置并测试内网与外网连接基准", fontSize = 13.sp, color = colors.textSecondary)
                }
            }
        }

        if (user?.role == "STUDENT") {
            Spacer(modifier = Modifier.height(12.dp))

            // 4. Video upload compression (Student only)
            StationeryCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showVideoQuality = true }
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val activeQuality = when (viewModel.videoQuality.collectAsState().value) {
                        "360p" -> "极小体积 (360P)"
                        "480p" -> "标清流畅 (480P)"
                        "720p" -> "高清标准 (720P)"
                        "1080p" -> "超清画质 (1080P)"
                        else -> "高清标准 (720P)"
                    }
                    val wifiOnlyVideo by viewModel.wifiOnlyVideoUpload.collectAsState()
                    StationeryIcon(name = "video", size = 18.dp, tint = colors.neonBlue)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text("视频上传与压缩设置", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                        Text(
                            text = "当前品质: $activeQuality · ${if (wifiOnlyVideo) "仅 Wi-Fi 自动上传" else "允许流量上传"}",
                            fontSize = 13.sp,
                            color = colors.textSecondary
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 4b. Voice input & offline STT model settings
        val sttContext = LocalContext.current
        val sttModelManager = remember(sttContext) { SproutSttHolder.getModelManager(sttContext) }
        val sttState by sttModelManager.uiState.collectAsState()
        StationeryCard(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showVoiceSttSettings = true }
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StationeryIcon(name = "mic", size = 18.dp, tint = colors.neonBlue)
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text("语音输入设置", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                    val sttSubtitle = if (sttState.isFeatureEnabled) {
                        "当前引擎: ${sttModelManager.getCurrentEngineDisplayName()}"
                    } else {
                        "已关闭"
                    }
                    Text(sttSubtitle, fontSize = 13.sp, color = colors.textSecondary)
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 5. Personalized theme color scheme
        StationeryCard(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showThemeSettings = true }
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StationeryIcon(name = "palette", size = 18.dp, tint = colors.neonBlue)
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    val activeThemeName = ThemeList.find { it.id == currentThemeId }?.name ?: "默认"
                    Text("个性化主题配色", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                    Text("当前方案: $activeThemeName", fontSize = 13.sp, color = colors.textSecondary)
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 5b. Check app self-update
        SettingsAppUpdateCard()

        Spacer(modifier = Modifier.height(12.dp))

        // 6. System Diagnostics (Always Last!)
        StationeryCard(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showDebugLogs = true }
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StationeryIcon(name = "file", size = 18.dp, tint = colors.neonBlue)
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text("系统诊断日志", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                    Text("查看调试、网络和附件加载状态", fontSize = 13.sp, color = colors.textSecondary)
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        OutlinedButton(
            onClick = {
                scope.launch {
                    val summary = withContext(Dispatchers.IO) {
                        NoteDraftStore.summarizeAllUnsyncedWork(context)
                    }
                    pendingLogoutDraftSummary = summary
                }
            },
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.neonRed)
        ) {
            StationeryIcon(name = "logout", size = 16.dp, tint = colors.neonRed)
            Spacer(modifier = Modifier.width(6.dp))
            Text("退出登录", fontWeight = FontWeight.Bold)
        }
    }

    if (statusMessage != null) {
        AlertDialog(
            onDismissRequest = { viewModel.statusMessage.value = null },
            confirmButton = { TextButton(onClick = { viewModel.statusMessage.value = null }) { Text("确定") } },
            text = { Text(statusMessage ?: "") }
        )
    }

    pendingLogoutDraftSummary?.let { summary ->
        UnsyncedDraftLogoutDialog(
            draftSummary = summary,
            onConfirm = {
                pendingLogoutDraftSummary = null
                onLogout()
            },
            onDismiss = { pendingLogoutDraftSummary = null }
        )
    }
}

