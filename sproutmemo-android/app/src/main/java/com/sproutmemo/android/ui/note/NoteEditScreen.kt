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
fun NoteEditScreen(
    viewModel: NoteEditViewModel,
    onNoteUpdated: () -> Unit,
    onCancel: () -> Unit,
    onRegisterBackHandler: ((() -> Unit)?) -> Unit
) {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val submitState by viewModel.submitState.collectAsState()
    val graceProgress by viewModel.graceProgress.collectAsState()
    val hasRestoredEditDraft by viewModel.hasRestoredEditDraft.collectAsState()

    var showSaveConfirmDialog by remember { mutableStateOf(false) }
    var showExitConfirmDialog by remember { mutableStateOf(false) }
    var showRestoreServerDialog by remember { mutableStateOf(false) }
    var conflictMessage by remember { mutableStateOf<String?>(null) }

    val handleBackPress = remember {
        { showExitConfirmDialog = true }
    }

    BackHandler(enabled = true, onBack = handleBackPress)

    DisposableEffect(Unit) {
        onRegisterBackHandler(handleBackPress)
        onDispose { onRegisterBackHandler(null) }
    }

    LaunchedEffect(submitState) {
        when (val state = submitState) {
            is CreateNoteState.Success -> {
                SproutToastController.success("习题笔记修改成功！")
                viewModel.clearSubmitState()
                onNoteUpdated()
            }
            is CreateNoteState.HandedOff -> {
                val msg = if (state.isWaitingWifi) {
                    "已存入队列，连接 Wi-Fi 后自动上传视频"
                } else {
                    "已转入后台同步，稍后自动更新"
                }
                SproutToastController.info(msg)
                viewModel.clearSubmitState()
                onNoteUpdated()
            }
            is CreateNoteState.Conflict -> {
                conflictMessage = state.message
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
            handoffLabel = "转后台继续上传",
            onHandoffToBackground = { viewModel.requestManualHandoff() }
        )
    }

    NoteFormContent(
        viewModel = viewModel,
        submitButtonText = "保存修改",
        onCancel = handleBackPress,
        onSubmitClick = {
            val roleErr = viewModel.validateNoteElementsError()
            if (roleErr != null) {
                SproutToastController.warning(roleErr)
            } else {
                showSaveConfirmDialog = true
            }
        },
        draftBannerContent = if (hasRestoredEditDraft) {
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
                            text = "已恢复未保存的编辑草稿",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary
                        )
                    }
                    Text(
                        text = "还原原版",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.neonBlue,
                        modifier = Modifier
                            .clickable { showRestoreServerDialog = true }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        } else null
    )

    if (showRestoreServerDialog) {
        Dialog(onDismissRequest = { showRestoreServerDialog = false }) {
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.cardBg),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.padding(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("还原原版确认", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("确定放弃本地编辑草稿，并重新加载服务器原版内容吗？", fontSize = 14.sp, color = colors.textSecondary)
                    Spacer(modifier = Modifier.height(18.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(
                            onClick = { showRestoreServerDialog = false },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textPrimary)
                        ) {
                            Text("取消")
                        }
                        Button(
                            onClick = {
                                showRestoreServerDialog = false
                                viewModel.discardDraftAndReloadFromServer()
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.neonBlue)
                        ) {
                            Text("确认还原", color = Color.White)
                        }
                    }
                }
            }
        }
    }

    if (showSaveConfirmDialog) {
        Dialog(onDismissRequest = { showSaveConfirmDialog = false }) {
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.cardBg),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.padding(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("保存确认", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("确认保存对该习题的修改吗？", fontSize = 14.sp, color = colors.textSecondary)
                    Spacer(modifier = Modifier.height(20.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(
                            onClick = { showSaveConfirmDialog = false },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textPrimary)
                        ) {
                            Text("取消")
                        }
                        Button(
                            onClick = {
                                showSaveConfirmDialog = false
                                viewModel.submitNote()
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.neonBlue)
                        ) {
                            Text("确认", color = Color.White)
                        }
                    }
                }
            }
        }
    }

    if (showExitConfirmDialog) {
        Dialog(onDismissRequest = { showExitConfirmDialog = false }) {
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.cardBg),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.padding(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("退出确认", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("您有未保存的修改，请选择：", fontSize = 14.sp, color = colors.textSecondary)
                    Spacer(modifier = Modifier.height(20.dp))
                    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                showExitConfirmDialog = false
                                viewModel.submitNote()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.neonBlue)
                        ) {
                            Text("保存修改并退出", color = Color.White)
                        }
                        OutlinedButton(
                            onClick = {
                                showExitConfirmDialog = false
                                viewModel.flushDraftNow()
                                onCancel()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.neonBlue),
                            border = BorderStroke(1.dp, colors.neonBlue)
                        ) {
                            Text("保留草稿并离开", color = colors.neonBlue)
                        }
                        OutlinedButton(
                            onClick = {
                                showExitConfirmDialog = false
                                viewModel.clearDraft(suppressFutureSaves = true)
                                onCancel()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.neonRed),
                            border = BorderStroke(1.dp, colors.neonRed)
                        ) {
                            Text("放弃修改并退出", color = colors.neonRed)
                        }
                        TextButton(
                            onClick = { showExitConfirmDialog = false },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("继续编辑", color = colors.textSecondary)
                        }
                    }
                }
            }
        }
    }

    val activeConflict = conflictMessage
    if (activeConflict != null) {
        Dialog(onDismissRequest = {
            conflictMessage = null
            viewModel.clearSubmitState()
        }) {
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.cardBg),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.padding(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("版本冲突提示", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(activeConflict, fontSize = 14.sp, color = colors.textSecondary)
                    Spacer(modifier = Modifier.height(18.dp))
                    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                conflictMessage = null
                                viewModel.submitNote(force = true)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.neonBlue)
                        ) {
                            Text("强制覆盖保存", color = Color.White)
                        }
                        OutlinedButton(
                            onClick = {
                                conflictMessage = null
                                viewModel.clearSubmitState()
                                viewModel.discardDraftAndReloadFromServer()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.neonRed),
                            border = BorderStroke(1.dp, colors.neonRed)
                        ) {
                            Text("放弃草稿，加载服务器最新版", color = colors.neonRed)
                        }
                        TextButton(
                            onClick = {
                                conflictMessage = null
                                viewModel.clearSubmitState()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("取消（返回继续编辑）", color = colors.textSecondary)
                        }
                    }
                }
            }
        }
    }
}
