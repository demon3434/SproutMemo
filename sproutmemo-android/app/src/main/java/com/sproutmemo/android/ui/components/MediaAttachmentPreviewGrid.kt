package com.sproutmemo.android.ui.components

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.sproutmemo.android.data.remote.model.AttachmentRoleDto
import com.sproutmemo.android.ui.theme.LocalAppColors

import java.util.UUID

data class LocalMediaItem(
    val uri: Uri,
    val type: String, // "image", "audio", "video"
    val rotation: Float = 0f,
    val name: String = "",
    val compressedUri: Uri? = null,
    val id: String? = null,
    val size: Long = 0L,
    val roleId: Int? = null,
    val localKey: String = UUID.randomUUID().toString(),
    val originalUri: Uri? = null,
    val isReplacedRemote: Boolean = false,
    val remoteStoragePath: String? = null
)

@Composable
fun MediaAttachmentPreviewGrid(
    items: List<LocalMediaItem>,
    attachmentRoles: List<AttachmentRoleDto> = emptyList(),
    isRecording: Boolean = false,
    onCycleMediaRole: ((Int) -> Unit)? = null,
    onRemoveItem: (Int) -> Unit,
    onEditImage: (Int) -> Unit,
    onRotateImage: (Int) -> Unit = {},
    onUpdateMediaName: (Int, String) -> Unit,
    onMoveItem: (type: String, groupIndex: Int, direction: Int) -> Unit,
    onReorderItem: (type: String, fromGroupIndex: Int, toGroupIndex: Int) -> Unit = { _, _, _ -> },
    onAddImageClick: () -> Unit = {},
    onAddVideoClick: () -> Unit = {},
    onAddAudioClick: () -> Unit = {},
    onToggleRecording: () -> Unit = {}
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    val indexedItems = remember(items) { items.mapIndexed { index, item -> index to item } }
    val images = remember(indexedItems) { indexedItems.filter { it.second.type == "image" } }
    val videos = remember(indexedItems) { indexedItems.filter { it.second.type == "video" } }
    val audios = remember(indexedItems) { indexedItems.filter { it.second.type == "audio" } }
    val imageDragState = rememberMediaDragReorderState(images.size)
    val videoDragState = rememberMediaDragReorderState(videos.size)

    var showVideoDialog by remember { mutableStateOf(false) }
    var videoUri by remember { mutableStateOf<Uri?>(null) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Image Attachments Section
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = if (images.isNotEmpty()) {
                    "📸 图片附件 (${images.size}/9) · 点击左上角标切换题/答，长按拖拽排序"
                } else {
                    "📸 图片附件 (0/9)"
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                modifier = Modifier.padding(bottom = 6.dp)
            )

            val imageSlots: List<Pair<Int, LocalMediaItem>?> = remember(images) {
                if (images.size < 9) images + listOf<Pair<Int, LocalMediaItem>?>(null) else images
            }
            imageSlots.chunked(3).forEach { chunk ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    chunk.forEach { slot ->
                        if (slot == null) {
                            MediaAddSlotCard(
                                label = "添加图片",
                                accentColor = colors.neonBlue,
                                onClick = onAddImageClick,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            val (absIndex, media) = slot
                            val groupIndex = images.indexOfFirst { it.first == absIndex }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .mediaDragReorderItem(
                                        key = media.localKey,
                                        groupIndex = groupIndex,
                                        state = imageDragState,
                                        haptic = haptic,
                                        highlightColor = colors.neonBlue
                                    ) { from, to -> onReorderItem("image", from, to) },
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(colors.darkBg)
                                        .border(1.dp, colors.textSecondary.copy(alpha = 0.15f), RoundedCornerShape(8.dp))
                                        .clickable { onEditImage(absIndex) }
                                ) {
                                    AsyncImage(
                                        model = media.uri,
                                        contentDescription = "Preview",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer {
                                                rotationZ = media.rotation
                                            }
                                    )

                                    val role = findRoleById(attachmentRoles, media.roleId)
                                    if (role != null) {
                                        AttachmentRoleBadge(
                                            role = role,
                                            compact = true,
                                            onClick = if (onCycleMediaRole != null && attachmentRoles.isNotEmpty()) {
                                                { onCycleMediaRole(absIndex) }
                                            } else null,
                                            modifier = Modifier.align(Alignment.TopStart).padding(4.dp)
                                        )
                                    }

                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .size(22.dp)
                                            .background(Color.Black.copy(alpha = 0.65f), CircleShape)
                                            .clickable { onRemoveItem(absIndex) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("×", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    }

                                    val sizeBytes = remember(media) { getUriSize(context, media) }
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(topStart = 8.dp))
                                            .padding(horizontal = 4.dp, vertical = 2.dp)
                                    ) {
                                        Text(formatSize(sizeBytes), color = Color.White, fontSize = 13.5.sp)
                                    }
                                }

                                Spacer(modifier = Modifier.height(4.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(
                                        onClick = { onMoveItem("image", groupIndex, -1) },
                                        enabled = groupIndex > 0,
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Text("←", fontSize = 14.sp, color = if (groupIndex > 0) colors.neonBlue else colors.textSecondary.copy(alpha = 0.3f))
                                    }
                                    IconButton(
                                        onClick = { onMoveItem("image", groupIndex, 1) },
                                        enabled = groupIndex < images.size - 1,
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Text("→", fontSize = 14.sp, color = if (groupIndex < images.size - 1) colors.neonBlue else colors.textSecondary.copy(alpha = 0.3f))
                                    }
                                }

                                Spacer(modifier = Modifier.height(4.dp))

                                MediaTitleField(
                                    value = media.name,
                                    onValueChange = { onUpdateMediaName(absIndex, it) },
                                    placeholder = "名称/备注"
                                )
                            }
                        }
                    }

                    val remaining = 3 - chunk.size
                    repeat(remaining) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        // 2. Video Attachments Section
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = if (videos.isNotEmpty() && attachmentRoles.isNotEmpty()) {
                    "🎥 视频附件 (${videos.size}/3) · 点击左上角标切换题/答"
                } else {
                    "🎥 视频附件 (${videos.size}/3)"
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                modifier = Modifier.padding(bottom = 6.dp)
            )

            val videoSlots: List<Pair<Int, LocalMediaItem>?> = remember(videos) {
                if (videos.size < 3) videos + listOf<Pair<Int, LocalMediaItem>?>(null) else videos
            }
            videoSlots.chunked(3).forEach { chunk ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    chunk.forEach { slot ->
                        if (slot == null) {
                            MediaAddSlotCard(
                                label = "添加视频",
                                accentColor = colors.neonBlue,
                                onClick = onAddVideoClick,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            val (absIndex, media) = slot
                            val groupIndex = videos.indexOfFirst { it.first == absIndex }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .mediaDragReorderItem(
                                        key = media.localKey,
                                        groupIndex = groupIndex,
                                        state = videoDragState,
                                        haptic = haptic,
                                        highlightColor = colors.neonBlue
                                    ) { from, to -> onReorderItem("video", from, to) },
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color.Black)
                                        .border(1.dp, colors.textSecondary.copy(alpha = 0.15f), RoundedCornerShape(8.dp))
                                ) {
                                    val thumbnail = rememberVideoThumbnail(media.uri, context)
                                    if (thumbnail != null) {
                                        Image(
                                            bitmap = thumbnail,
                                            contentDescription = "Video Preview",
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop
                                        )
                                    }

                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .size(36.dp)
                                            .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                                            .clickable {
                                                videoUri = media.uri
                                                showVideoDialog = true
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("▶", color = colors.neonBlue, fontSize = 16.sp)
                                    }

                                    val role = findRoleById(attachmentRoles, media.roleId)
                                    if (role != null) {
                                        AttachmentRoleBadge(
                                            role = role,
                                            compact = true,
                                            onClick = if (onCycleMediaRole != null && attachmentRoles.isNotEmpty()) {
                                                { onCycleMediaRole(absIndex) }
                                            } else null,
                                            modifier = Modifier.align(Alignment.TopStart).padding(4.dp)
                                        )
                                    }

                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .size(22.dp)
                                            .background(Color.Black.copy(alpha = 0.6f), CircleShape)
                                            .clickable { onRemoveItem(absIndex) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("×", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    }

                                    val sizeBytes = remember(media) { getUriSize(context, media) }
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(topStart = 8.dp))
                                            .padding(horizontal = 4.dp, vertical = 2.dp)
                                    ) {
                                        Text(formatSize(sizeBytes), color = Color.White, fontSize = 13.5.sp)
                                    }
                                }

                                Spacer(modifier = Modifier.height(4.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(
                                        onClick = { onMoveItem("video", groupIndex, -1) },
                                        enabled = groupIndex > 0,
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Text("←", fontSize = 14.sp, color = if (groupIndex > 0) colors.neonBlue else colors.textSecondary.copy(alpha = 0.3f))
                                    }
                                    IconButton(
                                        onClick = { onMoveItem("video", groupIndex, 1) },
                                        enabled = groupIndex < videos.size - 1,
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Text("→", fontSize = 14.sp, color = if (groupIndex < videos.size - 1) colors.neonBlue else colors.textSecondary.copy(alpha = 0.3f))
                                    }
                                }

                                Spacer(modifier = Modifier.height(4.dp))

                                MediaTitleField(
                                    value = media.name,
                                    onValueChange = { onUpdateMediaName(absIndex, it) },
                                    placeholder = "名称/备注"
                                )
                            }
                        }
                    }

                    val remaining = 3 - chunk.size
                    repeat(remaining) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        // 3. Audio Attachments Section
        MediaAudioSection(
            audios = audios,
            attachmentRoles = attachmentRoles,
            isRecording = isRecording,
            onCycleMediaRole = onCycleMediaRole,
            onRemoveItem = onRemoveItem,
            onUpdateMediaName = onUpdateMediaName,
            onMoveItem = onMoveItem,
            onReorderAudio = { from, to -> onReorderItem("audio", from, to) },
            onAddAudioClick = onAddAudioClick,
            onToggleRecording = onToggleRecording
        )
    }

    if (showVideoDialog && videoUri != null) {
        CachedVideoPlayerDialog(
            videoUri = videoUri!!,
            context = context,
            onDismiss = { showVideoDialog = false }
        )
    }
}

