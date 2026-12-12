package com.sproutmemo.android.ui.components

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproutmemo.android.data.remote.ApiClient
import com.sproutmemo.android.data.sync.CellularPendingInfo
import com.sproutmemo.android.data.sync.NoteSyncManager
import com.sproutmemo.android.data.sync.OutboxOperationType
import com.sproutmemo.android.data.sync.OutboxTask
import com.sproutmemo.android.data.sync.OutboxTaskStatus
import com.sproutmemo.android.ui.theme.LocalAppColors

@Composable
fun CloudSyncOverlayHost(
    context: Context,
    showQueueSheet: Boolean,
    pendingCellularConfirm: CellularPendingInfo?,
    onDismissQueueSheet: () -> Unit,
    onShowQueueSheet: () -> Unit,
    onDismissCellularConfirm: () -> Unit,
    onRequestCellularConfirm: (CellularPendingInfo) -> Unit,
    onEditTask: (OutboxTask) -> Unit
) {
    val tasks by NoteSyncManager.tasksFlow.collectAsState()

    if (showQueueSheet) {
        SyncQueueSheet(
            tasks = tasks,
            onDismiss = onDismissQueueSheet,
            onTriggerSyncAll = {
                val isCellular = NoteSyncManager.isCellularNetworkNow(context)
                val info = NoteSyncManager.getCellularPendingInfo(context)
                val wifiOnly = ApiClient.getTokenManager(context).isWifiOnlyVideoUploadSync()
                if (isCellular && info.hasPendingVideos && wifiOnly) {
                    onDismissQueueSheet()
                    onRequestCellularConfirm(info)
                } else {
                    NoteSyncManager.triggerManualSync(context, allowCellularVideo = !wifiOnly)
                    SproutToastController.info("已发起同步队列检查")
                }
            },
            onRetryTask = { taskId -> NoteSyncManager.retryTask(context, taskId) },
            onForceOverwrite = { taskId -> NoteSyncManager.forceOverwriteConflict(context, taskId) },
            onCancelTask = { taskId -> NoteSyncManager.cancelTask(context, taskId) },
            onEditTask = { task ->
                onDismissQueueSheet()
                onEditTask(task)
            }
        )
    }

    pendingCellularConfirm?.let { info ->
        CellularVideoUploadConfirmDialog(
            info = info,
            onConfirmCellular = {
                onDismissCellularConfirm()
                NoteSyncManager.triggerManualSync(context, allowCellularVideo = true)
                SproutToastController.info("已允许本次使用移动流量上传视频")
            },
            onSyncNonVideoOnly = {
                onDismissCellularConfirm()
                NoteSyncManager.triggerManualSync(context, allowCellularVideo = false)
                SproutToastController.info("已开始同步非视频内容，视频继续等待 Wi-Fi")
            },
            onOpenQueue = {
                onDismissCellularConfirm()
                onShowQueueSheet()
            },
            onDismiss = onDismissCellularConfirm
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncQueueSheet(
    tasks: List<OutboxTask>,
    onDismiss: () -> Unit,
    onTriggerSyncAll: () -> Unit,
    onRetryTask: (String) -> Unit,
    onForceOverwrite: (String) -> Unit,
    onCancelTask: (String) -> Unit,
    onEditTask: (OutboxTask) -> Unit
) {
    val colors = LocalAppColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.cardBg,
        contentColor = colors.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StationeryIcon(name = "cloud", size = 20.dp, tint = colors.neonBlue)
                    Column {
                        Text(
                            text = "云同步队列 (${tasks.size})",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "离线或弱网下的修改会在此安全暂存并按顺序同步",
                            fontSize = 11.5.sp,
                            color = colors.textSecondary
                        )
                    }
                }
                if (tasks.isNotEmpty()) {
                    Button(
                        onClick = onTriggerSyncAll,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.neonBlue,
                            contentColor = Color.White
                        )
                    ) {
                        Text("立即全部同步", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            HorizontalDivider(color = colors.rule)

            if (tasks.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StationeryIcon(name = "cloud-check", size = 20.dp, tint = colors.neonGreen)
                        Text("全部修改已同步到云端", fontSize = 14.sp, color = colors.textSecondary)
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(tasks, key = { it.taskId }) { task ->
                        SyncQueueTaskCard(
                            task = task,
                            onRetry = { onRetryTask(task.taskId) },
                            onForceOverwrite = { onForceOverwrite(task.taskId) },
                            onCancel = { onCancelTask(task.taskId) },
                            onEdit = { onEditTask(task) }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
private fun SyncQueueTaskCard(
    task: OutboxTask,
    onRetry: () -> Unit,
    onForceOverwrite: () -> Unit,
    onCancel: () -> Unit,
    onEdit: () -> Unit
) {
    val colors = LocalAppColors.current
    val (statusLabel, statusColor) = when (task.status) {
        OutboxTaskStatus.UPLOADING -> "上传附件 ${(task.progressFraction * 100).toInt()}%" to colors.neonBlue
        OutboxTaskStatus.COMMITTING -> "云端确认中..." to colors.neonBlue
        OutboxTaskStatus.WAITING_WIFI -> "等待 Wi-Fi 上传视频" to colors.neonAmber
        OutboxTaskStatus.FAILED_RETRYABLE -> "待重试 (${task.attemptCount}次)" to colors.neonAmber
        OutboxTaskStatus.FAILED_CONFLICT -> "云端冲突 (409)" to colors.neonRed
        OutboxTaskStatus.FAILED_PERMANENT -> "需重新编辑 (${task.httpCode ?: "异常"})" to colors.neonRed
        OutboxTaskStatus.PENDING -> "排队中" to colors.textSecondary
    }
    val opLabel = when (task.operationType) {
        OutboxOperationType.CREATE_NOTE -> "新建错题"
        OutboxOperationType.UPDATE_NOTE -> "编辑错题"
        OutboxOperationType.PATCH_NOTE_FIELDS -> "快捷修改"
        OutboxOperationType.DELETE_NOTE -> "删除错题"
        OutboxOperationType.ROTATE_ATTACHMENT -> "图片旋转"
    }

    StationeryCard(
        containerColor = colors.paper2,
        borderColor = statusColor.copy(alpha = 0.55f),
        edgeColor = statusColor,
        cornerRadius = 12.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .background(colors.neonBlue.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(opLabel, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = colors.neonBlue)
                    }
                    Text(
                        text = task.displayTitle.ifBlank { opLabel },
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Box(
                    modifier = Modifier
                        .background(statusColor.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(statusLabel, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = statusColor)
                }
            }

            if (task.totalBytes > 0L) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = task.progressFraction,
                        modifier = Modifier.fillMaxWidth().height(5.dp),
                        color = statusColor,
                        trackColor = colors.paper3
                    )
                    Text(
                        text = "${formatSyncBytes(task.uploadedBytes)} / ${formatSyncBytes(task.totalBytes)}",
                        fontSize = 11.5.sp,
                        color = colors.textSecondary
                    )
                }
            }

            if (!task.lastError.isNullOrBlank()) {
                Text(
                    text = task.lastError,
                    fontSize = 12.sp,
                    color = statusColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (task.status == OutboxTaskStatus.FAILED_CONFLICT) {
                    Button(
                        onClick = onForceOverwrite,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.neonBlue,
                            contentColor = Color.White
                        )
                    ) {
                        Text("保留我的覆盖云端", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onCancel,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.neonRed),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("放弃我的更改", fontSize = 12.sp, color = colors.neonRed)
                    }
                } else {
                    if (task.operationType == OutboxOperationType.CREATE_NOTE ||
                        task.operationType == OutboxOperationType.UPDATE_NOTE
                    ) {
                        OutlinedButton(
                            onClick = onEdit,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, colors.neonBlue),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("重新编辑", fontSize = 12.sp, color = colors.neonBlue)
                        }
                    }
                    if (!task.status.isInFlight) {
                        OutlinedButton(
                            onClick = onRetry,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("重试", fontSize = 12.sp, color = colors.textPrimary)
                        }
                    }
                    TextButton(
                        onClick = onCancel,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text("取消", fontSize = 12.sp, color = colors.neonRed)
                    }
                }
            }
        }
    }
}

