package com.sproutmemo.android.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproutmemo.android.stt.SttModelItemUi
import com.sproutmemo.android.ui.components.StationeryCard
import com.sproutmemo.android.ui.theme.LocalAppColors

@Composable
internal fun VoiceSttStatusTag(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.5f))
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
internal fun LocalSttModelItemCard(
    model: SttModelItemUi,
    isActive: Boolean,
    isDownloadingThis: Boolean,
    anyModelDownloading: Boolean,
    downloadProgress: Float,
    downloadStageText: String,
    onActivate: () -> Unit,
    onStartDownload: (isUpdate: Boolean) -> Unit,
    onCancelDownload: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val colors = LocalAppColors.current
    val sizeDesc = when {
        model.localSizeBytes > 0 -> "${model.localSizeBytes / (1024 * 1024)} MB · 已下载至手机本地"
        model.serverSizeBytes > 0 -> "${model.serverSizeBytes / (1024 * 1024)} MB · 可从服务器下载"
        model.serverStatus == "downloading" -> "约 ${model.approxSizeMb} MB · 服务器正在缓存 (${model.serverDownloadProgress}%)"
        model.serverStatus == "failed" -> "约 ${model.approxSizeMb} MB · 服务器拉取失败，可点击通知拉取"
        else -> "约 ${model.approxSizeMb} MB · 待服务器缓存模型包"
    }

    StationeryCard(
        borderColor = if (isActive) colors.neonGreen else colors.edge,
        cornerRadius = 14.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = model.name,
                    color = colors.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                if (model.hasUpdate) {
                    VoiceSttStatusTag(text = "有新版本", color = colors.neonAmber)
                    Spacer(modifier = Modifier.width(6.dp))
                }
                VoiceSttStatusTag(
                    text = model.badge.ifBlank { "离线中文" },
                    color = if (model.recommended) colors.neonAmber else colors.neonBlue
                )
            }

            if (model.description.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = model.description,
                    color = colors.textSecondary,
                    fontSize = 12.5.sp
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = sizeDesc,
                color = if (model.isDownloadedLocally) colors.neonGreen else colors.textSecondary,
                fontSize = 11.5.sp,
                fontWeight = if (model.isDownloadedLocally) FontWeight.SemiBold else FontWeight.Normal
            )

            if (isDownloadingThis) {
                Spacer(modifier = Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = downloadProgress.coerceIn(0f, 1f),
                    color = colors.neonBlue,
                    trackColor = colors.textSecondary.copy(alpha = 0.2f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$downloadStageText (${(downloadProgress * 100).toInt()}%)",
                        color = colors.neonBlue,
                        fontSize = 11.5.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = colors.neonRed.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, colors.neonRed.copy(alpha = 0.8f)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onCancelDownload() }
                    ) {
                        Text(
                            text = "✕ 取消",
                            color = colors.neonRed,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                }
            } else {
                Spacer(modifier = Modifier.height(12.dp))
                if (model.isDownloadedLocally) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            enabled = !isActive && !anyModelDownloading,
                            onClick = onActivate,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isActive) colors.neonGreen.copy(alpha = 0.25f) else colors.neonBlue
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                        ) {
                            Text(
                                text = if (isActive) "✓ 当前启用中" else "切换启用",
                                color = if (isActive) colors.neonGreen else Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (model.hasUpdate) {
                            Button(
                                enabled = !anyModelDownloading,
                                onClick = { onStartDownload(true) },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = colors.neonAmber),
                                modifier = Modifier.height(40.dp)
                            ) {
                                Text("⬆ 更新", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        OutlinedButton(
                            enabled = !anyModelDownloading,
                            onClick = onRequestDelete,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, colors.neonRed.copy(alpha = 0.7f)),
                            modifier = Modifier.height(40.dp)
                        ) {
                            Text("清理缓存", color = colors.neonRed, fontSize = 12.sp)
                        }
                    }
                } else {
                    Button(
                        enabled = model.availableOnServer && !anyModelDownloading,
                        onClick = { onStartDownload(false) },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.neonBlue),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                    ) {
                        val btnLabel = when {
                            model.availableOnServer -> "⬇ 从服务器下载并启用"
                            model.serverStatus == "downloading" -> "服务器正在缓存 (${model.serverDownloadProgress}%)..."
                            else -> "服务器暂未就绪该模型"
                        }
                        Text(btnLabel, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

