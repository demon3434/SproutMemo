package com.sproutmemo.android.ui.components

import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproutmemo.android.data.remote.model.AttachmentRoleDto
import com.sproutmemo.android.ui.theme.LocalAppColors

/**
 * 音频附件独立分区：展示已添加音频列表并在区内直接提供导入与实时录音操作。
 */
@Composable
internal fun MediaAudioSection(
    audios: List<Pair<Int, LocalMediaItem>>,
    attachmentRoles: List<AttachmentRoleDto>,
    isRecording: Boolean,
    onCycleMediaRole: ((Int) -> Unit)?,
    onRemoveItem: (Int) -> Unit,
    onUpdateMediaName: (Int, String) -> Unit,
    onMoveItem: (type: String, groupIndex: Int, direction: Int) -> Unit,
    onReorderAudio: (fromGroupIndex: Int, toGroupIndex: Int) -> Unit = { _, _ -> },
    onAddAudioClick: () -> Unit,
    onToggleRecording: () -> Unit
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val dragState = rememberMediaDragReorderState(audios.size)

    var playingAudioUri by remember { mutableStateOf<Uri?>(null) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = if (audios.isNotEmpty() && attachmentRoles.isNotEmpty()) {
                "🎵 音频附件 (${audios.size}/6) · 点击左侧角标切换题/答"
            } else {
                "🎵 音频附件 (${audios.size}/6)"
            },
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = colors.textPrimary,
            modifier = Modifier.padding(bottom = 6.dp)
        )

        audios.forEachIndexed { groupIndex, (absIndex, media) ->
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = colors.cardBg),
                border = BorderStroke(1.dp, colors.textSecondary.copy(alpha = 0.15f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .mediaDragReorderItem(
                        key = media.localKey,
                        groupIndex = groupIndex,
                        state = dragState,
                        haptic = haptic,
                        highlightColor = colors.neonBlue,
                        onReorder = onReorderAudio
                    )
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val isPlaying = playingAudioUri == media.uri
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.darkBg)
                            .clickable {
                                if (isPlaying) {
                                    mediaPlayer?.stop()
                                    mediaPlayer?.release()
                                    mediaPlayer = null
                                    playingAudioUri = null
                                } else {
                                    try {
                                        mediaPlayer?.stop()
                                        mediaPlayer?.release()
                                        mediaPlayer = MediaPlayer().apply {
                                            if (media.uri.scheme == "file") {
                                                setDataSource(media.uri.path ?: "")
                                            } else {
                                                setDataSource(context, media.uri)
                                            }
                                            prepare()
                                            start()
                                            setOnCompletionListener {
                                                playingAudioUri = null
                                            }
                                        }
                                        playingAudioUri = media.uri
                                    } catch (e: Exception) {
                                        SproutToastController.error("音频播放失败: ${e.message}")
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (isPlaying) "⏹" else "▶",
                            color = colors.neonBlue,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val sizeBytes = remember(media) { getUriSize(context, media) }
                            Row(
                                modifier = Modifier.weight(1f).padding(end = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                val role = findRoleById(attachmentRoles, media.roleId)
                                if (role != null) {
                                    AttachmentRoleBadge(
                                        role = role,
                                        compact = true,
                                        onClick = if (onCycleMediaRole != null && attachmentRoles.isNotEmpty()) {
                                            { onCycleMediaRole(absIndex) }
                                        } else null
                                    )
                                }
                                Text(
                                    text = "音频录音 (${formatSize(sizeBytes)})",
                                    fontSize = 13.sp,
                                    color = colors.textSecondary,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { onMoveItem("audio", groupIndex, -1) },
                                    enabled = groupIndex > 0,
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Text(
                                        "↑",
                                        fontSize = 14.sp,
                                        color = if (groupIndex > 0) colors.neonBlue else colors.textSecondary.copy(alpha = 0.3f)
                                    )
                                }
                                IconButton(
                                    onClick = { onMoveItem("audio", groupIndex, 1) },
                                    enabled = groupIndex < audios.size - 1,
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Text(
                                        "↓",
                                        fontSize = 14.sp,
                                        color = if (groupIndex < audios.size - 1) colors.neonBlue else colors.textSecondary.copy(alpha = 0.3f)
                                    )
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                IconButton(
                                    onClick = { onRemoveItem(absIndex) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    StationeryIcon(name = "trash", size = 15.dp, tint = colors.neonRed)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        MediaTitleField(
                            value = media.name,
                            onValueChange = { onUpdateMediaName(absIndex, it) },
                            placeholder = "输入备注/名称..."
                        )
                    }
                }
            }
        }

        if (audios.isNotEmpty() && (isRecording || audios.size < 6)) {
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (isRecording) {
            GlassMediaButton(
                icon = "close",
                text = "停止录音",
                glowColor = colors.neonRed,
                textColor = colors.neonRed,
                secondaryColor = colors.textSecondary,
                isLight = true,
                enabled = true,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                onClick = onToggleRecording
            )
        } else if (audios.size < 6) {
            MediaAddBannerButton(
                label = "添加音频",
                accentColor = colors.neonBlue,
                onClick = onAddAudioClick
            )
        }
    }
}

