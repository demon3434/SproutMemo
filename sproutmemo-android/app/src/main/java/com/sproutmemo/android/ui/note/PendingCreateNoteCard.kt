package com.sproutmemo.android.ui.note

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.sproutmemo.android.data.sync.OutboxPayloadCodec
import com.sproutmemo.android.data.sync.OutboxTask
import com.sproutmemo.android.data.sync.OutboxTaskStatus
import com.sproutmemo.android.ui.components.StationeryCard
import com.sproutmemo.android.ui.components.StationeryIcon
import com.sproutmemo.android.ui.theme.LocalAppColors
import java.io.File

@Composable
fun PendingCreateNoteCard(
    task: OutboxTask,
    onEdit: () -> Unit,
    onCancel: () -> Unit
) {
    val colors = LocalAppColors.current
    val payload = remember(task.taskId, task.payloadJson) {
        OutboxPayloadCodec.decodeCreate(task.payloadJson)
    }
    val previewImageFile = remember(task.taskId, task.mediaItems) {
        task.mediaItems
            .firstOrNull { it.fileType.equals("IMAGE", ignoreCase = true) }
            ?.localPath
            ?.let(::File)
            ?.takeIf { it.exists() }
    }

    val (badgeLabel, badgeColor) = when (task.status) {
        OutboxTaskStatus.UPLOADING,
        OutboxTaskStatus.COMMITTING -> "同步中 ${(task.progressFraction * 100).toInt()}%" to colors.neonBlue
        OutboxTaskStatus.WAITING_WIFI -> "等待 Wi-Fi 上传视频" to colors.neonAmber
        OutboxTaskStatus.FAILED_RETRYABLE -> "待重试" to colors.neonAmber
        OutboxTaskStatus.FAILED_PERMANENT,
        OutboxTaskStatus.FAILED_CONFLICT -> "同步失败" to colors.neonRed
        OutboxTaskStatus.PENDING -> "待上传" to colors.neonAmber
    }

    StationeryCard(
        containerColor = colors.cardBg,
        borderColor = badgeColor.copy(alpha = 0.65f),
        edgeColor = badgeColor,
        cornerRadius = 16.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(badgeColor.copy(alpha = 0.10f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    StationeryIcon(name = "cloud", size = 15.dp, tint = badgeColor)
                    Text(
                        text = payload?.subjectName?.ifBlank { null } ?: "本地待同步错题",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Box(
                    modifier = Modifier
                        .background(badgeColor.copy(alpha = 0.16f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = badgeLabel,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = badgeColor
                    )
                }
            }

            HorizontalDivider(color = colors.rule)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                if (previewImageFile != null) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, colors.rule, RoundedCornerShape(10.dp))
                    ) {
                        AsyncImage(
                            model = previewImageFile,
                            contentDescription = "待同步预览",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = task.displayTitle.ifBlank { "新建错题" },
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val auxPreview = payload?.auxiliaryText
                        ?.replace(Regex("<[^>]*>"), "")
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                    if (auxPreview != null) {
                        Text(
                            text = auxPreview,
                            fontSize = 12.5.sp,
                            color = colors.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else if (task.mediaItems.isNotEmpty()) {
                        Text(
                            text = "包含 ${task.mediaItems.size} 个本地附件",
                            fontSize = 12.sp,
                            color = colors.textSecondary
                        )
                    }
                    val err = task.lastError?.takeIf { it.isNotBlank() }
                    if (err != null && task.status.isAttention) {
                        Text(
                            text = err,
                            fontSize = 11.5.sp,
                            color = colors.neonRed,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (task.totalBytes > 0L && (task.status.isInFlight || task.uploadedBytes > 0L)) {
                LinearProgressIndicator(
                    progress = task.progressFraction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = badgeColor,
                    trackColor = colors.paper3
                )
                Spacer(modifier = Modifier.height(6.dp))
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.neonRed.copy(alpha = 0.6f))
                ) {
                    Text("取消", fontSize = 12.sp, color = colors.neonRed)
                }
                OutlinedButton(
                    onClick = onEdit,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.neonBlue.copy(alpha = 0.7f))
                ) {
                    Text("编辑", fontSize = 12.sp, color = colors.neonBlue)
                }
            }
        }
    }
}

