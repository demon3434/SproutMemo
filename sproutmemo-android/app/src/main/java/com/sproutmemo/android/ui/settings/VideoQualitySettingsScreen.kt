package com.sproutmemo.android.ui.settings

import com.sproutmemo.android.ui.components.SproutToastController
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproutmemo.android.ui.components.StationeryCard
import com.sproutmemo.android.ui.components.StationeryIcon
import com.sproutmemo.android.ui.components.gridPaper
import com.sproutmemo.android.ui.theme.LocalAppColors

@Composable
fun VideoQualitySettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val currentQuality by viewModel.videoQuality.collectAsState()
    val wifiOnlyVideo by viewModel.wifiOnlyVideoUpload.collectAsState()

    val qualities = remember {
        listOf(
            Pair("360p", "极小体积 (360P) [适合简易草稿记录]"),
            Pair("480p", "标清流畅 (480P) [适合一般步骤演示]"),
            Pair("720p", "高清标准 (720P) [清晰省流最佳推荐]"),
            Pair("1080p", "超清画质 (1080P) [保留精细手写字迹]")
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .gridPaper(colors.darkBg, colors.rule)
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StationeryIcon(name = "video", size = 20.dp, tint = colors.neonBlue)
            Text(
                text = "视频上传与压缩设置",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        StationeryCard(
            borderColor = if (wifiOnlyVideo) colors.neonGreen else colors.neonAmber,
            edgeColor = if (wifiOnlyVideo) colors.neonGreen else colors.neonAmber,
            cornerRadius = 14.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "仅 Wi-Fi 自动上传视频",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "开启后移动网络下将暂停大视频后台自动上传；点击顶部云朵按钮可手动确认后继续上传。",
                        fontSize = 12.5.sp,
                        color = colors.textSecondary,
                        lineHeight = 18.sp
                    )
                }
                Switch(
                    checked = wifiOnlyVideo,
                    onCheckedChange = { enabled ->
                        viewModel.setWifiOnlyVideoUpload(enabled)
                        if (enabled) {
                            SproutToastController.info("已开启「仅 Wi-Fi 自动上传视频」")
                        } else {
                            SproutToastController.info("已关闭省流限制，移动网络下也将自动上传待传视频")
                        }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = colors.neonGreen
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        Text(
            text = "视频压缩画质",
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = colors.neonBlue,
            modifier = Modifier.padding(bottom = 6.dp)
        )

        qualities.forEach { (id, label) ->
            val isSelected = currentQuality == id
            StationeryCard(
                borderColor = if (isSelected) colors.neonBlue else colors.rule,
                edgeColor = if (isSelected) colors.neonBlue else colors.edge,
                cornerRadius = 14.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .clickable {
                        viewModel.selectVideoQuality(id)
                        SproutToastController.success("视频压缩品质已更新！")
                    }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = label,
                        color = if (isSelected) colors.neonBlue else colors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.weight(1f)
                    )
                    RadioButton(
                        selected = isSelected,
                        onClick = {
                            viewModel.selectVideoQuality(id)
                            SproutToastController.success("视频压缩品质已更新！")
                        },
                        colors = RadioButtonDefaults.colors(
                            selectedColor = colors.neonBlue,
                            unselectedColor = colors.textSecondary.copy(alpha = 0.5f)
                        )
                    )
                }
            }
        }
    }
}
