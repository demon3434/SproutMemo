package com.sproutmemo.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.sproutmemo.android.data.sync.CellularPendingInfo
import com.sproutmemo.android.ui.theme.LocalAppColors

internal fun formatSyncBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024f * 1024f)
    return if (mb >= 10f) "${mb.toInt()} MB" else "%.1f MB".format(mb.coerceAtLeast(0.1f))
}

/**
 * 移动网络（4G/5G）手动触发包含待上传视频的云同步时的自定义暖纸确认弹窗。
 */
@Composable
fun CellularVideoUploadConfirmDialog(
    info: CellularPendingInfo,
    onConfirmCellular: () -> Unit,
    onSyncNonVideoOnly: () -> Unit,
    onOpenQueue: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val colors = LocalAppColors.current
    val sizeText = formatSyncBytes(info.videoTotalBytes)

    Dialog(onDismissRequest = onDismiss) {
        StationeryCard(
            containerColor = colors.cardBg,
            borderColor = colors.neonAmber,
            edgeColor = colors.neonAmber,
            cornerRadius = 18.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StationeryIcon(name = "cloud-alert", size = 20.dp, tint = colors.neonAmber)
                    Text(
                        text = "当前处于移动网络",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.neonAmber.copy(alpha = 0.10f), RoundedCornerShape(10.dp))
                        .border(1.dp, colors.neonAmber.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                        .padding(12.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "待同步队列中包含 ${info.videoCount} 个视频附件（约 $sizeText），当前已开启「仅 Wi-Fi 自动上传视频」。",
                            fontSize = 13.5.sp,
                            color = colors.textPrimary,
                            lineHeight = 19.sp
                        )
                        if (info.nonVideoCount > 0) {
                            Text(
                                text = "另有 ${info.nonVideoCount} 条文本/图片/状态修改可在移动网络下先同步。",
                                fontSize = 12.5.sp,
                                color = colors.textSecondary,
                                lineHeight = 18.sp
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onConfirmCellular,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.neonBlue,
                            contentColor = Color.White
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("仍使用流量上传（约 $sizeText）", fontWeight = FontWeight.Bold)
                    }

                    if (info.nonVideoCount > 0) {
                        OutlinedButton(
                            onClick = onSyncNonVideoOnly,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, colors.neonGreen),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("仅同步其它内容", color = colors.neonGreen, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("取消（等待 Wi-Fi）", color = colors.textSecondary)
                    }

                    if (onOpenQueue != null) {
                        TextButton(
                            onClick = onOpenQueue,
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        ) {
                            Text("查看同步队列明细", fontSize = 12.5.sp, color = colors.neonBlue)
                        }
                    }
                }
            }
        }
    }
}

