package com.sproutmemo.android.ui.review

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproutmemo.android.data.remote.ApiClient
import com.sproutmemo.android.data.remote.SessionMetadataRepository
import com.sproutmemo.android.data.remote.model.AttachmentRoleDto
import com.sproutmemo.android.data.remote.model.NoteDto
import com.sproutmemo.android.ui.components.NoteImageLightboxDialog
import com.sproutmemo.android.ui.components.StarRatingStickerBar
import com.sproutmemo.android.ui.components.StationeryCard
import com.sproutmemo.android.ui.components.StationeryIcon
import com.sproutmemo.android.ui.components.StationeryLinedNoteBox
import com.sproutmemo.android.ui.components.VideoPlayerDialog
import com.sproutmemo.android.ui.components.gridPaper
import com.sproutmemo.android.ui.components.partitionNoteByRole
import com.sproutmemo.android.ui.theme.LocalAppColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotePreviewScreen(
    noteId: String,
    userRole: String,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    var note by remember { mutableStateOf<NoteDto?>(null) }
    var attachmentRoles by remember { mutableStateOf<List<AttachmentRoleDto>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(noteId) {
        loading = true
        try {
            val service = ApiClient.getService(context)
            attachmentRoles = SessionMetadataRepository.getAttachmentRoles(service) ?: emptyList()

            val res = service.getNoteDetail(noteId)
            if (res.isSuccessful && res.body()?.code == 200) {
                note = res.body()?.data
            } else {
                errorMsg = res.errorBody()?.string() ?: res.body()?.msg ?: "加载失败"
            }
        } catch (e: Exception) {
            e.printStackTrace()
            errorMsg = e.localizedMessage ?: "加载异常"
        } finally {
            loading = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("题目预览", fontWeight = FontWeight.Bold, color = colors.textPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = "返回",
                            tint = colors.textPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.cardBg)
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .gridPaper(colors.darkBg, colors.rule)
                .padding(innerPadding)
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    color = colors.neonBlue
                )
            } else if (errorMsg != null) {
                Text(
                    text = errorMsg ?: "",
                    color = Color.Red,
                    fontSize = 14.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
            } else note?.let { currentNote ->
                val partitioned = remember(currentNote.id, currentNote.attachments, currentNote.answer_text, attachmentRoles) {
                    partitionNoteByRole(currentNote, attachmentRoles)
                }
                val revealedRoleIds = remember(currentNote.id) { mutableStateMapOf<Int, Boolean>() }
                val scrollState = rememberScrollState()
                val coroutineScope = rememberCoroutineScope()
                val collapseScrollMarginPx = with(LocalDensity.current) { 24.dp.roundToPx() }
                var viewportHeightPx by remember { mutableIntStateOf(0) }
                val envelopeBounds = remember(currentNote.id) { mutableStateMapOf<Int, EnvelopeVerticalBounds>() }
                LaunchedEffect(currentNote.id) { scrollState.scrollTo(0) }
                val floatingCollapseState by rememberFloatingCollapseState(
                    spoilerGroups = partitioned.spoilerGroups,
                    revealedRoleIds = revealedRoleIds,
                    envelopeBounds = envelopeBounds,
                    scrollState = scrollState,
                    viewportHeightPx = viewportHeightPx
                )

                var showLightbox by remember { mutableStateOf(false) }
                var lightboxUrls by remember { mutableStateOf<List<String>>(emptyList()) }
                var lightboxAttachmentIds by remember { mutableStateOf<List<String>>(emptyList()) }
                var lightboxIndex by remember { mutableStateOf(0) }
                var activeVideoUrl by remember { mutableStateOf<String?>(null) }

                val onOpenScopedImages: (List<String>, List<String>, Int) -> Unit = { urls, ids, index ->
                    lightboxUrls = urls
                    lightboxAttachmentIds = ids
                    lightboxIndex = index
                    showLightbox = true
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                        .onSizeChanged { viewportHeightPx = it.height }
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Header Card
                    StationeryCard(
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "${currentNote.subject_name ?: "未知学科"} · ${currentNote.semester_name ?: ""}",
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            val sourceText = if (currentNote.source_type == "BOOK") {
                                "习题册: 《${currentNote.question_source_name ?: "—"}》 -> ${currentNote.unit_name ?: "未设置单元"} -> P.${currentNote.page_number ?: "—"}"
                            } else {
                                val category = currentNote.paper_category_name?.takeIf { it.isNotBlank() } ?: "日常作业/练习"
                                "试卷/其它: $category -> 《${currentNote.source_paper_name ?: currentNote.question_source_name ?: "—"}》 -> ${currentNote.unit_name ?: "未设置单元"}"
                            }
                            Text(
                                text = sourceText,
                                fontSize = 13.sp,
                                color = colors.textSecondary
                            )
                        }
                    }

                    // Attributes Card (Difficulty, Mastery, Review Pool status)
                    StationeryCard(
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // Difficulty
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "难度星级",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.neonBlue,
                                    modifier = Modifier.width(80.dp)
                                )
                                StarRatingStickerBar(
                                    stars = currentNote.difficulty_stars.toInt(),
                                    onStarsChange = null,
                                    starSize = 20.dp
                                )
                            }

                            // Mastery Level
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "掌握程度",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.neonBlue,
                                    modifier = Modifier.width(80.dp)
                                )
                                val (masteryIcon, masteryLabel, masteryColor) = when (currentNote.mastery_level) {
                                    "CLUELESS" -> Triple("mastery-clueless", "完全不会", colors.neonRed)
                                    "PARTIAL" -> Triple("mastery-partial", "一知半解", colors.neonAmber)
                                    else -> Triple("mastery-mastered", "熟练掌握", colors.neonGreen)
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier
                                        .background(colors.paper2, shape = RoundedCornerShape(8.dp))
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    StationeryIcon(name = masteryIcon, size = 14.dp, tint = masteryColor)
                                    Text(
                                        text = masteryLabel,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.textPrimary
                                    )
                                }
                            }

                            // Review Pool Switch (Read-only representation)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "纳入复习题库",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.neonBlue
                                )
                                Switch(
                                    checked = currentNote.in_review_pool,
                                    onCheckedChange = null,
                                    enabled = false,
                                    colors = SwitchDefaults.colors(
                                        disabledCheckedThumbColor = colors.neonBlue,
                                        disabledCheckedTrackColor = colors.neonBlue.copy(alpha = 0.3f)
                                    )
                                )
                            }
                        }
                    }

                    // Auxiliary Text Card
                    StationeryCard(
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                        ) {
                            Text(
                                text = "题目正文",
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.neonBlue
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            StationeryLinedNoteBox(text = currentNote.auxiliary_text)
                        }
                    }

                    if (partitioned.nonSpoilerAttachments.isNotEmpty()) {
                        DetailSection("题目多媒体附件 (${partitioned.nonSpoilerAttachments.size})", colors.neonBlue) {
                            ReviewMediaSection(
                                attachments = partitioned.nonSpoilerAttachments,
                                roles = attachmentRoles,
                                showRoleBadge = partitioned.spoilerGroups.isNotEmpty(),
                                imageHeight = 240.dp,
                                videoHeight = 160.dp,
                                onOpenScopedImages = onOpenScopedImages,
                                onOpenVideo = { activeVideoUrl = it }
                            )
                        }
                    }

                    partitioned.spoilerGroups.forEach { group ->
                        val isRevealed = revealedRoleIds[group.role.id] == true
                        ReviewAnswerEnvelope(
                            group = group,
                            allRoles = attachmentRoles,
                            expanded = isRevealed,
                            imageHeight = 240.dp,
                            videoHeight = 160.dp,
                            onToggle = { revealedRoleIds[group.role.id] = !isRevealed },
                            onCollapseFromBottom = {
                                collapseEnvelopesWithSmoothScroll(
                                    roleIdsToCollapse = listOf(group.role.id),
                                    revealedRoleIds = revealedRoleIds,
                                    envelopeBounds = envelopeBounds,
                                    scrollState = scrollState,
                                    coroutineScope = coroutineScope,
                                    topMarginPx = collapseScrollMarginPx
                                )
                            },
                            onOpenScopedImages = onOpenScopedImages,
                            onOpenVideo = { activeVideoUrl = it },
                            modifier = Modifier.onGloballyPositioned { coords ->
                                val top = coords.positionInParent().y.toInt()
                                envelopeBounds[group.role.id] = EnvelopeVerticalBounds(top, top + coords.size.height)
                            }
                        )
                    }
                }

                FloatingAnswerCollapsePill(
                    state = floatingCollapseState,
                    onClick = { target ->
                        collapseEnvelopesWithSmoothScroll(
                            roleIdsToCollapse = target.expandedGroupIds,
                            revealedRoleIds = revealedRoleIds,
                            envelopeBounds = envelopeBounds,
                            scrollState = scrollState,
                            coroutineScope = coroutineScope,
                            topMarginPx = collapseScrollMarginPx
                        )
                    },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 16.dp)
                )

                if (showLightbox && lightboxUrls.isNotEmpty()) {
                    NoteImageLightboxDialog(
                        imageUrls = lightboxUrls,
                        initialIndex = lightboxIndex,
                        noteId = currentNote.id,
                        attachmentIds = lightboxAttachmentIds,
                        onNoteUpdated = { updated -> note = updated },
                        onDismiss = { showLightbox = false }
                    )
                }

                activeVideoUrl?.let { url ->
                    VideoPlayerDialog(
                        videoUrl = url,
                        onDismiss = { activeVideoUrl = null }
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailSection(
    title: String,
    titleColor: Color,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = titleColor)
        content()
    }
}
