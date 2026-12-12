package com.sproutmemo.android.ui.note

import com.sproutmemo.android.ui.components.SproutToastController
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.sproutmemo.android.ui.components.StationeryIcon
import com.sproutmemo.android.ui.theme.LocalAppColors

@Composable
fun NoteCreateScreen(
    viewModel: NoteCreateViewModel,
    onNoteCreated: () -> Unit
) {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val submitState by viewModel.submitState.collectAsState()
    val graceProgress by viewModel.graceProgress.collectAsState()
    val editingOutboxTaskId by viewModel.editingOutboxTaskId.collectAsState()
    val hasDraftContent by viewModel.hasDraftContent.collectAsState()
    val restoredFromDraft by viewModel.restoredFromDraft.collectAsState()

    var showDiscardDraftDialog by remember { mutableStateOf(false) }
    var showLeaveDraftDialog by remember { mutableStateOf(false) }

    BackHandler(enabled = hasDraftContent && submitState !is CreateNoteState.Submitting) {
        showLeaveDraftDialog = true
    }

    LaunchedEffect(submitState) {
        when (val state = submitState) {
            is CreateNoteState.Success -> {
                SproutToastController.success("习题笔记录入成功！")
                viewModel.resetState()
                onNoteCreated()
            }
            is CreateNoteState.HandedOff -> {
                val msg = if (state.isWaitingWifi) {
                    "已存入队列，连接 Wi-Fi 后自动上传视频"
                } else {
                    "已转入后台同步，可继续录入下一题"
                }
                SproutToastController.info(msg)
                val wasEditingOutbox = !editingOutboxTaskId.isNullOrBlank()
                viewModel.resetState()
                if (wasEditingOutbox) {
                    onNoteCreated()
                }
            }
            is CreateNoteState.Error -> {
                SproutToastController.error(state.message)
                viewModel.clearSubmitState()
            }
            else -> {}
        }
    }

    if (submitState is CreateNoteState.Submitting) {
        OutboxSubmitProgressDialog(
            progress = graceProgress,
            handoffLabel = "转后台继续录",
            onHandoffToBackground = { viewModel.requestManualHandoff() }
        )
    }

    NoteFormContent(
        viewModel = viewModel,
        submitButtonText = "保存并录入习题",
        onSubmitClick = {
            val err = viewModel.validateNoteElementsError()
            if (err != null) {
                SproutToastController.warning(err)
            } else {
                viewModel.submitNote()
            }
        },
        onCancel = {
            if (hasDraftContent) {
                showLeaveDraftDialog = true
            } else {
                onNoteCreated()
            }
        },
        draftBannerContent = if (hasDraftContent) {
            {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.paper3, RoundedCornerShape(12.dp))
                        .border(1.dp, colors.neonAmber.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        StationeryIcon(name = "pen", size = 15.dp, tint = colors.neonAmber)
                        Text(
                            text = if (restoredFromDraft) "已自动恢复上次未提交草稿" else "已自动保存录入草稿",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary
                        )
                    }
                    Text(
                        text = "清空草稿",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.neonRed,
                        modifier = Modifier
                            .clickable { showDiscardDraftDialog = true }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        } else null
    )

    if (showDiscardDraftDialog) {
        Dialog(onDismissRequest = { showDiscardDraftDialog = false }) {
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.cardBg),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.padding(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "清空草稿",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "确定要清空当前已录入的文字和附件草稿吗？此操作不可撤销。",
                        fontSize = 14.sp,
                        color = colors.textSecondary
                    )
                    Spacer(modifier = Modifier.height(18.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showDiscardDraftDialog = false },
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, colors.edge),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textPrimary)
                        ) {
                            Text("取消")
                        }
                        Button(
                            onClick = {
                                showDiscardDraftDialog = false
                                viewModel.discardDraftAndReset()
                                SproutToastController.info("草稿已清空")
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.neonRed)
                        ) {
                            Text("确认清空", color = Color.White)
                        }
                    }
                }
            }
        }
    }

    if (showLeaveDraftDialog) {
        Dialog(onDismissRequest = { showLeaveDraftDialog = false }) {
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.cardBg),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.padding(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "离开录入页",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "当前有未提交的内容，请选择：",
                        fontSize = 14.sp,
                        color = colors.textSecondary
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                showLeaveDraftDialog = false
                                viewModel.flushDraftNow()
                                onNoteCreated()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.neonBlue)
                        ) {
                            Text("保留草稿并离开", color = Color.White)
                        }
                        OutlinedButton(
                            onClick = {
                                showLeaveDraftDialog = false
                                viewModel.discardDraftAndReset()
                                onNoteCreated()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.neonRed),
                            border = BorderStroke(1.dp, colors.neonRed)
                        ) {
                            Text("清空草稿并离开", color = colors.neonRed)
                        }
                        TextButton(
                            onClick = { showLeaveDraftDialog = false },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("继续录入", color = colors.textSecondary)
                        }
                    }
                }
            }
        }
    }
}
