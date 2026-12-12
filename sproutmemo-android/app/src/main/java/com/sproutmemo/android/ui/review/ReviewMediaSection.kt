package com.sproutmemo.android.ui.review

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.sproutmemo.android.data.remote.ApiClient
import com.sproutmemo.android.data.remote.model.AttachmentDto
import com.sproutmemo.android.data.remote.model.AttachmentRoleDto
import com.sproutmemo.android.ui.components.AttachmentRoleBadge
import com.sproutmemo.android.ui.components.AudioPlayerTile
import com.sproutmemo.android.ui.components.NoteAttachmentRotator
import com.sproutmemo.android.ui.components.StationeryIcon
import com.sproutmemo.android.ui.components.findRoleById
import com.sproutmemo.android.ui.note.rememberVideoThumbnail
import com.sproutmemo.android.ui.theme.LocalAppColors

@Suppress("UNUSED_PARAMETER")
@Composable
fun ReviewMediaSection(
    attachments: List<AttachmentDto>,
    roles: List<AttachmentRoleDto> = emptyList(),
    showRoleBadge: Boolean = false,
    imageHeight: Dp = 240.dp,
    videoHeight: Dp = 160.dp,
    onOpenScopedImages: (imageUrls: List<String>, attachmentIds: List<String>, initialIndex: Int) -> Unit,
    onOpenVideo: (String) -> Unit
) {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val tokenManager = remember(context) { ApiClient.getTokenManager(context) }
    val activeServerUrl by tokenManager.activeServerUrlFlow.collectAsState()

    val images = remember(attachments) {
        attachments.filter { it.file_type?.equals("IMAGE", ignoreCase = true) == true }
    }
    val videos = remember(attachments) {
        attachments.filter { it.file_type?.equals("VIDEO", ignoreCase = true) == true }
    }
    val audios = remember(attachments) {
        attachments.filter { it.file_type?.equals("AUDIO", ignoreCase = true) == true }
    }

    val scopedImageUrls = remember(images, activeServerUrl) {
        images.map { ApiClient.buildFullAttachmentUrl(activeServerUrl, it.storage_path) }
    }
    val scopedImageIds = remember(images) {
        images.map { it.id }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 1. 图片附件（3列九宫格）
        if (images.isNotEmpty()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "📸 图片附件 (${images.size})",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
                images.mapIndexed { idx, attach -> idx to attach }.chunked(3).forEach { chunk ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        chunk.forEach { (idx, attach) ->
                            val fullUrl = scopedImageUrls[idx]
                            val role = findRoleById(roles, attach.role_id, attach.role)
                            val label = attach.title?.takeIf { it.isNotBlank() } ?: attach.original_name.orEmpty()
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(colors.darkBg)
                                        .border(1.dp, colors.textSecondary.copy(alpha = 0.15f), RoundedCornerShape(8.dp))
                                        .clickable { onOpenScopedImages(scopedImageUrls, scopedImageIds, idx) }
                                ) {
                                    val optDeg = NoteAttachmentRotator.optimisticRotations[attach.id] ?: 0f
                                    AsyncImage(
                                        model = fullUrl,
                                        contentDescription = label.ifBlank { "Attachment Image" },
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer { rotationZ = optDeg },
                                        contentScale = ContentScale.Crop
                                    )
                                    if (showRoleBadge && role != null) {
                                        AttachmentRoleBadge(
                                            role = role,
                                            compact = true,
                                            modifier = Modifier.align(Alignment.TopStart).padding(4.dp)
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(topStart = 8.dp))
                                            .padding(horizontal = 5.dp, vertical = 3.dp)
                                    ) {
                                        StationeryIcon(name = "search", size = 12.dp, tint = Color.White)
                                    }
                                }
                                if (label.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = label,
                                        fontSize = 12.sp,
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        repeat(3 - chunk.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // 2. 视频附件（3列九宫格）
        if (videos.isNotEmpty()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "🎥 视频附件 (${videos.size})",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
                videos.chunked(3).forEach { chunk ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        chunk.forEach { attach ->
                            val fullUrl = ApiClient.buildFullAttachmentUrl(activeServerUrl, attach.storage_path)
                            val role = findRoleById(roles, attach.role_id, attach.role)
                            val label = attach.title?.takeIf { it.isNotBlank() } ?: attach.original_name ?: "播放视频"
                            val thumbnail = rememberVideoThumbnail(fullUrl, context)
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color.Black)
                                        .border(1.dp, colors.textSecondary.copy(alpha = 0.15f), RoundedCornerShape(8.dp))
                                        .clickable { onOpenVideo(fullUrl) }
                                ) {
                                    if (thumbnail != null) {
                                        Image(
                                            bitmap = thumbnail,
                                            contentDescription = label,
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .size(36.dp)
                                            .background(Color.Black.copy(alpha = 0.55f), CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("▶", color = colors.neonBlue, fontSize = 16.sp)
                                    }
                                    if (showRoleBadge && role != null) {
                                        AttachmentRoleBadge(
                                            role = role,
                                            compact = true,
                                            modifier = Modifier.align(Alignment.TopStart).padding(4.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = label,
                                    fontSize = 12.sp,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        repeat(3 - chunk.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // 3. 音频附件（列表）
        if (audios.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "🎵 音频附件 (${audios.size})",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                audios.forEach { attach ->
                    val fullUrl = ApiClient.buildFullAttachmentUrl(activeServerUrl, attach.storage_path)
                    val role = findRoleById(roles, attach.role_id, attach.role)
                    AudioPlayerTile(
                        audioUrl = fullUrl,
                        title = attach.title?.takeIf { it.isNotBlank() } ?: attach.original_name ?: "音频文件",
                        role = if (showRoleBadge) role else null
                    )
                }
            }
        }
    }
}
