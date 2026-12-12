package com.sproutmemo.android.ui.settings

import com.sproutmemo.android.ui.components.SproutToastController
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproutmemo.android.stt.SproutSttHolder
import com.sproutmemo.android.stt.SttDownloadUiEvent
import com.sproutmemo.android.stt.SttModelDownloadHelper
import com.sproutmemo.android.stt.SttModelItemUi
import com.sproutmemo.android.stt.SttModelManager
import com.sproutmemo.android.ui.components.StationeryCard
import com.sproutmemo.android.ui.components.StationeryIcon
import com.sproutmemo.android.ui.components.gridPaper
import com.sproutmemo.android.ui.theme.LocalAppColors
import kotlinx.coroutines.launch

@Composable
fun VoiceSttSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val coroutineScope = rememberCoroutineScope()
    val sttModelManager = remember(context) { SproutSttHolder.getModelManager(context) }
    val uiState by sttModelManager.uiState.collectAsState()

    var pendingDeleteModel by remember { mutableStateOf<SttModelItemUi?>(null) }
    var pendingExtranetDownload by remember { mutableStateOf<Pair<SttModelItemUi, Boolean>?>(null) }

    LaunchedEffect(Unit) {
        sttModelManager.reloadLocalState()
        sttModelManager.refreshServerStatus()
    }

    LaunchedEffect(sttModelManager) {
        sttModelManager.downloadEvents.collect { evt ->
            when (evt) {
                is SttDownloadUiEvent.Completed -> {
                    val tip = if (evt.isUpdate) "${evt.modelName} 已更新至最新版本！" else "${evt.modelName} 下载并启用成功！"
                    SproutToastController.success(tip)
                }
                is SttDownloadUiEvent.Cancelled -> {
                    SproutToastController.info("已取消下载并清理临时缓存文件")
                }
                is SttDownloadUiEvent.Failed -> {
                    SproutToastController.error("下载失败: ${evt.reason}")
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .gridPaper(colors.darkBg, colors.rule)
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)
        ) {
            StationeryIcon(name = "mic", size = 20.dp, tint = colors.neonBlue)
            Text("语音输入设置", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
        }

        // 1. Global Enable / Disable Card
        StationeryCard(cornerRadius = 14.dp, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "启用端侧语音输入",
                            color = colors.textPrimary,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "关闭后将隐藏录题、来源、搜索与习题册页面的语音灵动岛，并立即释放模型内存",
                            color = colors.textSecondary,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Switch(
                        checked = uiState.isFeatureEnabled,
                        onCheckedChange = { enabled ->
                            coroutineScope.launch {
                                sttModelManager.setFeatureEnabled(enabled)
                                val tip = if (enabled) "已开启语音输入" else "已关闭语音输入并释放模型内存"
                                SproutToastController.info(tip)
                            }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = colors.neonBlue
                        )
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "当前生效引擎: ${sttModelManager.getCurrentEngineDisplayName()}",
                        color = if (uiState.isFeatureEnabled) colors.neonGreen else colors.textSecondary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        enabled = !uiState.isRefreshingStatus,
                        onClick = {
                            coroutineScope.launch {
                                sttModelManager.refreshServerStatus()
                                SproutToastController.success("已刷新服务器模型目录状态")
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (uiState.isRefreshingStatus) "刷新中..." else "↻ 刷新状态",
                            color = colors.neonBlue,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }

        if (!uiState.isFeatureEnabled) {
            return@Column
        }

        // 2. Local Offline Models Section
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "手机本地离线模型（极速 · 断网可用）",
                color = colors.neonBlue,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (uiState.models.any { !it.availableOnServer && it.serverStatus != "downloading" }) {
                TextButton(
                    onClick = {
                        coroutineScope.launch {
                            sttModelManager.triggerServerModelSync()
                                .onSuccess { msg -> SproutToastController.success(msg) }
                                .onFailure { e -> SproutToastController.error("同步触发失败: ${e.message}") }
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                ) {
                    Text("通知服务器拉取", color = colors.neonBlue, fontSize = 12.sp, maxLines = 1, softWrap = false)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val diskText = SttModelDownloadHelper.formatStorageSize(uiState.totalLocalDiskBytes)
            Text(
                text = "本地模型占用: $diskText",
                color = colors.textSecondary,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f)
            )
            if (uiState.downloadingModelId == null) {
                TextButton(
                    onClick = {
                        coroutineScope.launch {
                            val freed = sttModelManager.cleanupResidualsIfIdle()
                            sttModelManager.reloadLocalState()
                            val msg = if (freed > 0L) {
                                "已清理 ${SttModelDownloadHelper.formatStorageSize(freed)} 未完成的残留临时文件"
                            } else {
                                "检查完毕，手机本地无任何残留临时文件"
                            }
                            SproutToastController.info(msg)
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                ) {
                    Text("🧹 检查残留", color = colors.neonBlue, fontSize = 12.sp, maxLines = 1, softWrap = false)
                }
            }
        }

        uiState.models.forEach { model ->
            LocalSttModelItemCard(
                model = model,
                isActive = uiState.effectiveEngineId == model.id,
                isDownloadingThis = uiState.downloadingModelId == model.id,
                anyModelDownloading = uiState.downloadingModelId != null,
                downloadProgress = uiState.downloadProgress,
                downloadStageText = uiState.downloadStageText,
                onActivate = {
                    coroutineScope.launch {
                        sttModelManager.selectEngine(model.id)
                        SproutToastController.success("已启用本地模型：${model.name}")
                    }
                },
                onStartDownload = { isUpdate ->
                    if (sttModelManager.isCurrentIntranet()) {
                        sttModelManager.startModelDownload(model, isUpdate = isUpdate)
                    } else {
                        pendingExtranetDownload = model to isUpdate
                    }
                },
                onCancelDownload = { sttModelManager.cancelCurrentDownload() },
                onRequestDelete = { pendingDeleteModel = model }
            )
        }

        // 3. System Built-in Fallback Card
        Text(
            text = "系统免下载托底",
            color = colors.neonBlue,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )

        val isSysSupported = uiState.isSystemSttSupported
        val isSysActive = isSysSupported && uiState.effectiveEngineId == SttModelManager.ENGINE_SYSTEM
        StationeryCard(
            borderColor = if (isSysActive) colors.neonGreen else colors.edge,
            cornerRadius = 14.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Android 系统自带语音识别",
                        color = if (isSysSupported) colors.textPrimary else colors.textSecondary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    VoiceSttStatusTag(
                        text = if (isSysSupported) "免下载" else "系统不支持",
                        color = if (isSysSupported) colors.neonBlue else colors.textSecondary
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (isSysSupported) {
                        "调用手机系统内置语音服务，免下载模型；识别精度与离线支持取决于手机厂商实现"
                    } else {
                        "检测到当前手机系统未内置兼容的原生语音服务（部分定制系统已精简），请下载上方离线模型使用"
                    },
                    color = colors.textSecondary,
                    fontSize = 12.5.sp
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    enabled = isSysSupported && !isSysActive && uiState.downloadingModelId == null,
                    onClick = {
                        coroutineScope.launch {
                            sttModelManager.selectEngine(SttModelManager.ENGINE_SYSTEM)
                            SproutToastController.success("已切换为系统自带语音识别")
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isSysActive) colors.neonGreen.copy(alpha = 0.25f) else colors.neonBlue
                    ),
                    modifier = Modifier.fillMaxWidth().height(40.dp)
                ) {
                    val sysBtnText = when {
                        !isSysSupported -> "当前手机系统不支持此服务"
                        isSysActive -> "✓ 当前启用中"
                        else -> "切换使用系统自带语音"
                    }
                    Text(
                        text = sysBtnText,
                        color = if (isSysActive) colors.neonGreen else Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }

    pendingDeleteModel?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteModel = null },
            containerColor = colors.cardBg,
            title = { Text("清理本地语音模型缓存", color = colors.textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                val mb = (target.localSizeBytes / (1024 * 1024)).coerceAtLeast(1)
                Text(
                    "确定从手机删除「${target.name}」（约 $mb MB）吗？删除后可随时重新从服务器下载。",
                    color = colors.textSecondary,
                    fontSize = 13.5.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val toDelete = target
                    pendingDeleteModel = null
                    coroutineScope.launch {
                        sttModelManager.deleteLocalModel(toDelete.id)
                        SproutToastController.info("已清理 ${toDelete.name} 本地缓存")
                    }
                }) {
                    Text("确认清理", color = colors.neonRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteModel = null }) {
                    Text("取消", color = colors.textSecondary)
                }
            }
        )
    }

    pendingExtranetDownload?.let { (target, isUpdate) ->
        AlertDialog(
            onDismissRequest = { pendingExtranetDownload = null },
            containerColor = colors.cardBg,
            title = { Text("当前处于非内网环境", color = colors.textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                val sizeMb = target.approxSizeMb.coerceAtLeast(1)
                Text(
                    "检测到当前未使用家庭局域网直连，离线模型「${target.name}」体积约 $sizeMb MB，外网下载速度较慢且可能消耗移动流量，建议回家连入局域网后下载。是否仍要立即下载？",
                    color = colors.textSecondary,
                    fontSize = 13.5.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val toDownload = target
                    val updateFlag = isUpdate
                    pendingExtranetDownload = null
                    sttModelManager.startModelDownload(toDownload, isUpdate = updateFlag)
                }) {
                    Text("继续下载", color = colors.neonAmber, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingExtranetDownload = null }) {
                    Text("取消", color = colors.textSecondary)
                }
            }
        )
    }
}

