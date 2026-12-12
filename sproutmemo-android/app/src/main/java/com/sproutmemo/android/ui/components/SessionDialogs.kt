package com.sproutmemo.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sproutmemo.android.data.local.UnsyncedDraftSummary
import com.sproutmemo.android.ui.theme.LocalAppColors

@Composable
private fun SessionDialogFrame(
    iconName: String,
    accentColor: Color,
    title: String,
    dismissOnBackPress: Boolean = true,
    dismissOnClickOutside: Boolean = true,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalAppColors.current
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            dismissOnBackPress = dismissOnBackPress,
            dismissOnClickOutside = dismissOnClickOutside
        )
    ) {
        StationeryCard(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp),
            cornerRadius = 20.dp
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(accentColor.copy(alpha = 0.14f))
                            .border(1.dp, accentColor.copy(alpha = 0.35f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        StationeryIcon(name = iconName, size = 18.dp, tint = accentColor)
                    }
                    Text(
                        text = title,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                }
                content()
            }
        }
    }
}

@Composable
private fun UnsyncedDraftWarningBox(draftSummary: UnsyncedDraftSummary) {
    if (!draftSummary.hasUnsyncedDrafts) return
    val colors = LocalAppColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.neonAmber.copy(alpha = 0.12f))
            .border(1.dp, colors.neonAmber.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = "检测到本地尚有未同步的错题数据：",
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = colors.textPrimary
        )
        draftSummary.formatBulletLines().forEach { line ->
            Text(
                text = line,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.neonAmber
            )
        }
        Text(
            text = "确认继续将彻底清空上述本地草稿、待同步队列与当前账号会话。",
            fontSize = 12.sp,
            color = colors.textSecondary
        )
    }
}

@Composable
fun SessionExpiredDialog(
    usernameHint: String?,
    onConfirmReLogin: () -> Unit
) {
    val colors = LocalAppColors.current
    SessionDialogFrame(
        iconName = "lock",
        accentColor = colors.neonAmber,
        title = "登录会话已过期",
        dismissOnBackPress = false,
        dismissOnClickOutside = false,
        onDismissRequest = {}
    ) {
        val accountTip = if (!usernameHint.isNullOrBlank()) {
            "当前账号（$usernameHint）的登录凭证已失效，可能因为令牌过期、修改密码或切换了服务器。"
        } else {
            "当前登录凭证已失效，请重新登录以继续同步错题与复习记录。"
        }
        Text(text = accountTip, fontSize = 13.5.sp, color = colors.textSecondary, lineHeight = 19.sp)
        Text(
            text = "您本地未同步的错题草稿、待上传队列与离线语音模型已安全保留；重新登录原账号即可零丢失继续同步。",
            fontSize = 12.5.sp,
            color = colors.neonGreen,
            fontWeight = FontWeight.Medium,
            lineHeight = 18.sp
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.End
        ) {
            Button(
                onClick = onConfirmReLogin,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.neonBlue,
                    contentColor = Color.White
                )
            ) {
                Text("重新登录", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun UnsyncedDraftLogoutDialog(
    draftSummary: UnsyncedDraftSummary,
    title: String = "确认退出登录",
    subtitle: String? = null,
    confirmText: String = if (draftSummary.hasUnsyncedDrafts) "清空本地数据并退出" else "确认退出",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalAppColors.current
    val accent = if (draftSummary.hasUnsyncedDrafts) colors.neonAmber else colors.neonRed
    SessionDialogFrame(
        iconName = "logout",
        accentColor = accent,
        title = title,
        onDismissRequest = onDismiss
    ) {
        if (!subtitle.isNullOrBlank()) {
            Text(text = subtitle, fontSize = 13.5.sp, color = colors.textSecondary, lineHeight = 19.sp)
        } else if (!draftSummary.hasUnsyncedDrafts) {
            Text(
                text = "退出将清理当前账号令牌与临时媒体缓存，服务器地址与离线语音模型会保留。",
                fontSize = 13.5.sp,
                color = colors.textSecondary,
                lineHeight = 19.sp
            )
        }
        UnsyncedDraftWarningBox(draftSummary)
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)
        ) {
            OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(12.dp)) {
                Text("取消", color = colors.textSecondary)
            }
            Button(
                onClick = onConfirm,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.neonRed,
                    contentColor = Color.White
                )
            ) {
                Text(confirmText, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun LoginSessionConflictDialog(
    previousUsername: String,
    isServerChanged: Boolean,
    isUserChanged: Boolean,
    draftSummary: UnsyncedDraftSummary,
    onConfirmResetAndLogin: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalAppColors.current
    val reason = when {
        isServerChanged && isUserChanged ->
            "检测到服务器实例与账号均已变更（原账号：$previousUsername）。"
        isServerChanged ->
            "检测到目标服务器实例已发生变化（原登录账号：$previousUsername）。"
        else ->
            "检测到即将切换为新账号登录（原保留会话账号：$previousUsername）。"
    }
    SessionDialogFrame(
        iconName = "user",
        accentColor = colors.neonAmber,
        title = "切换会话数据隔离提醒",
        onDismissRequest = onDismiss
    ) {
        Text(
            text = "$reason 为防止不同账号或不同服务器间发生数据污染，继续登录前需要先彻底清空上一会话缓存。",
            fontSize = 13.5.sp,
            color = colors.textSecondary,
            lineHeight = 19.sp
        )
        UnsyncedDraftWarningBox(draftSummary)
        Text(
            text = "已下载的离线语音模型 (stt_models) 与服务器地址配置将保留。",
            fontSize = 12.sp,
            color = colors.textSecondary
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)
        ) {
            OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(12.dp)) {
                Text("返回", color = colors.textSecondary)
            }
            Button(
                onClick = onConfirmResetAndLogin,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.neonRed,
                    contentColor = Color.White
                )
            ) {
                Text("清空旧数据并登录", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun ServerEndpointsMismatchDialog(
    intranetUrl: String,
    intranetServerId: String?,
    extranetUrl: String,
    extranetServerId: String?,
    onDismiss: () -> Unit
) {
    val colors = LocalAppColors.current
    SessionDialogFrame(
        iconName = "link",
        accentColor = colors.neonRed,
        title = "内外网服务器不一致",
        onDismissRequest = onDismiss
    ) {
        Text(
            text = "已拦截保存：当前配置的内网地址与外网地址指向了两个不同的 SproutMemo 服务端实例，混用会导致同步错乱或数据被拒。",
            fontSize = 13.5.sp,
            color = colors.textSecondary,
            lineHeight = 19.sp
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.paper2)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "内网：$intranetUrl\n实例指纹：${intranetServerId ?: "未返回 (旧版服务)"}",
                fontSize = 12.sp,
                color = colors.textPrimary
            )
            HorizontalDivider(color = colors.rule)
            Text(
                text = "外网：$extranetUrl\n实例指纹：${extranetServerId ?: "未返回 (旧版服务)"}",
                fontSize = 12.sp,
                color = colors.textPrimary
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.End
        ) {
            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.neonBlue,
                    contentColor = Color.White
                )
            ) {
                Text("返回修改", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun ServerSwitchConfirmDialog(
    draftSummary: UnsyncedDraftSummary,
    targetUrl: String,
    onConfirmSwitch: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalAppColors.current
    SessionDialogFrame(
        iconName = "settings",
        accentColor = colors.neonAmber,
        title = "确认切换服务器",
        onDismissRequest = onDismiss
    ) {
        Text(
            text = "新配置的服务器（$targetUrl）与当前已登录服务器属于不同实例。确认切换将退出当前登录，并彻底清理旧服务器的账号会话、媒体与图片缓存。",
            fontSize = 13.5.sp,
            color = colors.textSecondary,
            lineHeight = 19.sp
        )
        UnsyncedDraftWarningBox(draftSummary)
        Text(
            text = "注：已下载的离线语音模型会继续保留在设备中。",
            fontSize = 12.sp,
            color = colors.neonGreen,
            fontWeight = FontWeight.Medium
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)
        ) {
            OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(12.dp)) {
                Text("取消", color = colors.textSecondary)
            }
            Button(
                onClick = onConfirmSwitch,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.neonRed,
                    contentColor = Color.White
                )
            ) {
                Text("确认切换服务器", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun ServerFingerprintUnknownDialog(
    isUnreachable: Boolean,
    draftSummary: UnsyncedDraftSummary,
    onSaveKeepSession: () -> Unit,
    onSaveAndResetSession: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalAppColors.current
    val desc = if (isUnreachable) {
        "当前无法连通新配置的服务器地址，暂无法校验服务器实例身份。"
    } else {
        "目标服务端未返回实例指纹（server_id），可能为旧版本后端服务。"
    }
    SessionDialogFrame(
        iconName = "link",
        accentColor = colors.neonAmber,
        title = "无法确认目标服务器身份",
        onDismissRequest = onDismiss
    ) {
        Text(text = desc, fontSize = 13.5.sp, color = colors.textSecondary, lineHeight = 19.sp)
        Text(
            text = "若只是同服补充备用线路可选择“仅保存地址”；若已更换为另一台服务器，建议选择“保存并清空重登”。",
            fontSize = 12.5.sp,
            color = colors.textSecondary,
            lineHeight = 18.sp
        )
        UnsyncedDraftWarningBox(draftSummary)
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onSaveKeepSession,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.neonBlue,
                    contentColor = Color.White
                )
            ) {
                Text("仅保存地址（保持当前登录）", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onSaveAndResetSession,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.neonRed)
            ) {
                Text("保存并清空重登", fontWeight = FontWeight.Bold)
            }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text("取消", color = colors.textSecondary)
            }
        }
    }
}

@Composable
fun SessionResetLoadingOverlay(
    visible: Boolean,
    message: String = "正在安全清理会话数据..."
) {
    if (!visible) return
    val colors = LocalAppColors.current
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
    ) {
        StationeryCard(cornerRadius = 18.dp) {
            Row(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.5.dp,
                    color = colors.neonBlue
                )
                Text(
                    text = message,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary
                )
            }
        }
    }
}

