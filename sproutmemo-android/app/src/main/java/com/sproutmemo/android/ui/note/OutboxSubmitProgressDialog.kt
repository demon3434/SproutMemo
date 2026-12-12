package com.sproutmemo.android.ui.note

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sproutmemo.android.data.sync.OutboxProgressSnapshot
import com.sproutmemo.android.data.sync.OutboxTaskStatus
import com.sproutmemo.android.ui.theme.LocalAppColors

@Composable
fun OutboxSubmitProgressDialog(
    progress: OutboxProgressSnapshot?,
    handoffLabel: String = "转后台继续录",
    onHandoffToBackground: () -> Unit
) {
    val colors = LocalAppColors.current
    val snap = progress
    val statusText = when (snap?.status) {
        OutboxTaskStatus.UPLOADING -> "正在上传附件..."
        OutboxTaskStatus.COMMITTING -> "正在提交云端确认..."
        else -> "正在准备同步..."
    }

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = colors.cardBg),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = statusText,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Spacer(modifier = Modifier.height(12.dp))
                if (snap != null && snap.totalBytes > 0L) {
                    LinearProgressIndicator(
                        progress = snap.progressFraction,
                        modifier = Modifier.fillMaxWidth().height(6.dp),
                        color = colors.neonBlue,
                        trackColor = colors.paper3
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    val mbDone = "%.1f".format(snap.uploadedBytes / (1024f * 1024f))
                    val mbTotal = "%.1f".format(snap.totalBytes / (1024f * 1024f))
                    Text(
                        text = "$mbDone MB / $mbTotal MB (${(snap.progressFraction * 100).toInt()}%)",
                        fontSize = 12.sp,
                        color = colors.textSecondary
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(6.dp),
                        color = colors.neonBlue,
                        trackColor = colors.paper3
                    )
                }
                if (snap?.allowManualHandoff == true) {
                    Spacer(modifier = Modifier.height(14.dp))
                    OutlinedButton(
                        onClick = onHandoffToBackground,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(handoffLabel, color = colors.neonBlue, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

