package com.sproutmemo.android.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproutmemo.android.appupdate.AppUpdateDownloadHelper
import com.sproutmemo.android.appupdate.AppUpdateDownloadState
import com.sproutmemo.android.appupdate.SproutAppUpdateHolder
import com.sproutmemo.android.ui.components.StationeryCard
import com.sproutmemo.android.ui.components.StationeryIcon
import com.sproutmemo.android.ui.theme.LocalAppColors

/**
 * 设置页「检查应用更新」入口卡片（独立拆分保持 SettingsScreen.kt 精简）。
 */
@Composable
fun SettingsAppUpdateCard() {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val manager = remember(context) { SproutAppUpdateHolder.getManager(context) }
    val state by manager.uiState.collectAsState()
    val dl = state.downloadState

    val subtitle = when {
        state.isChecking -> "正在检查服务端最新版本…"
        dl is AppUpdateDownloadState.Downloading -> {
            val pct = (dl.progress * 100f).toInt().coerceIn(0, 100)
            val speed = AppUpdateDownloadHelper.formatSpeed(dl.speedBytesPerSec)
            if (speed.isNotEmpty()) "后台下载中 $pct% · $speed（点击查看）" else "后台下载中 $pct%（点击查看）"
        }
        dl is AppUpdateDownloadState.Verifying -> "正在校验安装包完整性（点击查看）"
        dl is AppUpdateDownloadState.PausedForResume -> "下载已暂停，点击从断点继续"
        dl is AppUpdateDownloadState.ReadyToInstall && state.hasUpdate ->
            "新版本 v${state.latestRelease?.versionName} 已就绪，点击立即安装"
        state.hasUpdate && state.latestRelease != null ->
            "当前 v${state.currentVersionName} · 发现新版本 v${state.latestRelease?.versionName}"
        else -> "当前版本: v${state.currentVersionName} (Build ${state.currentVersionCode})"
    }

    val subtitleColor = when {
        dl is AppUpdateDownloadState.ReadyToInstall && state.hasUpdate -> colors.neonGreen
        state.hasUpdate -> colors.neonAmber
        else -> colors.textSecondary
    }

    StationeryCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { manager.checkManually() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StationeryIcon(name = "smartphone", size = 18.dp, tint = colors.neonBlue)
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = "检查应用更新",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = subtitle,
                        fontSize = 13.sp,
                        color = subtitleColor
                    )
                }
            }

            if (state.isChecking) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = colors.neonBlue
                )
            } else if (state.hasUpdate) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(
                            if (dl is AppUpdateDownloadState.ReadyToInstall) colors.neonGreen else colors.neonAmber
                        )
                )
            }
        }
    }
}

